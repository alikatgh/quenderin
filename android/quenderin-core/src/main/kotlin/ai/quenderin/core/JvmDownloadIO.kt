package ai.quenderin.core

import java.io.File
import java.io.RandomAccessFile
import java.net.HttpURLConnection
import java.net.URI
import java.nio.file.Files
import java.nio.file.LinkOption
import java.nio.file.attribute.FileTime

/**
 * Real [HttpRangeClient] / [FileSink] on plain JVM APIs (`HttpURLConnection`, `RandomAccessFile`)
 * — no Android dependency, so [ModelDownloadEngine] can do an actual resumable transfer that
 * compiles under `kotlinc` and runs on the JVM. The Android `:app` `WorkManager` worker
 * constructs these with the app's `filesDir`; nothing here needs the SDK.
 */

/** HTTP client that issues a `Range:` request to resume, and streams the body in chunks. */
class JvmHttpRangeClient(
    private val chunkSize: Int = 1 shl 16, // 64 KiB
    private val connectTimeoutMs: Int = 30_000,
    private val readTimeoutMs: Int = 60_000,
) : HttpRangeClient {

    override fun open(url: String, offsetBytes: Long): RangeResponse =
        openInternal(url, if (offsetBytes > 0) "bytes=$offsetBytes-" else null, expectedStart = offsetBytes)

    override val supportsBoundedRanges: Boolean get() = true

    override fun openRange(url: String, startBytes: Long, endBytes: Long): RangeResponse =
        openInternal(url, "bytes=$startBytes-$endBytes", expectedStart = startBytes)

    private fun openInternal(url: String, rangeHeader: String?, expectedStart: Long): RangeResponse {
        // Enforce the TLS contract ModelIntegrity documents: a multi-GB model must only ever be
        // fetched over HTTPS. Reject http:// / file:// / anything else BEFORE opening a connection,
        // so a stray catalog/resume URL can't stream weights in cleartext over an attacker-modifiable
        // channel (the optional SHA-256 is the only other line of defense). The choke point for every
        // transfer — fresh, resumed, and restored-from-disk — passes through here.
        val scheme = URI(url).scheme
        if (!"https".equals(scheme, ignoreCase = true)) {
            throw DownloadException("refusing non-HTTPS model URL (scheme=$scheme): $url")
        }
        val conn = (URI(url).toURL().openConnection() as HttpURLConnection).apply {
            instanceFollowRedirects = true
            connectTimeout = connectTimeoutMs
            readTimeout = readTimeoutMs
            requestMethod = "GET"
            if (rangeHeader != null) setRequestProperty("Range", rangeHeader)
        }

        val code = try {
            conn.responseCode
        } catch (error: Exception) {
            conn.disconnect()
            throw error
        }
        if (code != HttpURLConnection.HTTP_OK && code != HttpURLConnection.HTTP_PARTIAL) {
            conn.disconnect()
            throw DownloadException("HTTP $code for $url")
        }

        // A 206 alone isn't enough to trust as resumable: a non-compliant server/proxy can return
        // 206 while actually serving from byte 0, ignoring the Range header. Verify Content-Range's
        // start matches what we asked for before appending onto the existing .part file, or the
        // appended bytes end up misaligned (same class of bug already fixed on the TS/desktop twin,
        // docs/BUG_JOURNAL.md H9).
        val resumed = code == HttpURLConnection.HTTP_PARTIAL && contentRangeStartMatches(conn, expectedStart)
        val total = totalBytes(conn, resumed, expectedStart)
        val stream = try {
            conn.inputStream
        } catch (error: Exception) {
            conn.disconnect()
            throw error
        }
        var closed = false
        fun close() {
            if (closed) return
            closed = true
            try { stream.close() } finally { conn.disconnect() }
        }
        val body = sequence {
            val buffer = ByteArray(chunkSize)
            try {
                while (true) {
                    val n = stream.read(buffer)
                    if (n < 0) break
                    if (n > 0) yield(buffer.copyOf(n))
                }
            } finally {
                close()
            }
        }
        return RangeResponse(totalBytes = total, resumed = resumed, body = body,
            isPartial = code == HttpURLConnection.HTTP_PARTIAL, onClose = ::close)
    }

    /** Whether a 206's `Content-Range: bytes start-end/total` actually starts at [offsetBytes]. */
    private fun contentRangeStartMatches(conn: HttpURLConnection, offsetBytes: Long): Boolean {
        val contentRange = conn.getHeaderField("Content-Range") ?: return false
        val start = Regex("""bytes\s+(\d+)-""").find(contentRange)?.groupValues?.get(1)?.toLongOrNull()
            ?: return false
        return start == offsetBytes
    }

    /** 206 → full size is after the `/` in `Content-Range`; 200 → `Content-Length` is the full size. */
    private fun totalBytes(conn: HttpURLConnection, resumed: Boolean, offset: Long): Long {
        if (resumed) {
            val contentRange = conn.getHeaderField("Content-Range")
            val slash = contentRange?.lastIndexOf('/') ?: -1
            if (contentRange != null && slash >= 0) {
                contentRange.substring(slash + 1).trim().toLongOrNull()?.let { return it }
            }
            val len = conn.getHeaderFieldLong("Content-Length", -1)
            return if (len >= 0) offset + len else -1
        }
        return conn.getHeaderFieldLong("Content-Length", -1)
    }
}

/** Append-only file sink that resumes a `.part` file and finalizes with an atomic rename. */
class JvmFileSink : FileSink {

    override fun existingSize(path: String): Long =
        File(path).let { if (it.isFile) it.length() else 0L }

    override fun truncate(path: String) {
        File(path).delete()
    }

    override fun append(path: String, bytes: ByteArray) {
        val file = File(path)
        file.parentFile?.mkdirs()
        RandomAccessFile(file, "rw").use { raf ->
            raf.seek(raf.length())
            raf.write(bytes)
        }
    }

    override val supportsPositionedWrites: Boolean get() = true

    /** Grow the file to exactly [size] (zero-filled) so offset writes land in-bounds. */
    override fun preallocate(path: String, size: Long) {
        val file = File(path)
        file.parentFile?.mkdirs()
        RandomAccessFile(file, "rw").use { it.setLength(size) }
    }

    /** Positioned write — the parallel path writes disjoint ranges from several threads. */
    override fun writeAt(path: String, offset: Long, bytes: ByteArray) {
        RandomAccessFile(File(path), "rw").use { raf ->
            raf.seek(offset)
            raf.write(bytes)
        }
    }

    override fun head(path: String, n: Int): ByteArray {
        val file = File(path)
        if (!file.isFile) return ByteArray(0)
        RandomAccessFile(file, "r").use { raf ->
            val len = minOf(n.toLong(), raf.length()).toInt()
            val buf = ByteArray(len)
            raf.readFully(buf)
            return buf
        }
    }

    // Streamed in constant memory via the shared ModelIntegrity helper (the canonical impl).
    override fun sha256(path: String): String = sha256(path) { false }

    override fun sha256(path: String, isCancelled: () -> Boolean): String =
        VerifiedFileHashes.sha256(File(path), isCancelled)

    override fun finalize(tempPath: String, finalPath: String) {
        val temp = File(tempPath)
        val dest = File(finalPath)
        dest.parentFile?.mkdirs()
        if (dest.exists()) dest.delete()
        if (!temp.renameTo(dest)) {
            // Cross-filesystem fallback (e.g. internal storage → SD card). If the copy fails
            // midway, delete the partial dest so no half-written file is left behind a passed
            // integrity gate (C3-4).
            try {
                temp.copyTo(dest, overwrite = true)
                temp.delete()
            } catch (e: Exception) {
                runCatching { dest.delete() }
                throw e
            }
        }
    }
}

/** Process-local receipt for bytes already hashed on a background worker. Every identity field
 * is required; unsupported filesystems simply rehash. ctime/inode catches same-size replacements
 * and edits even if the old mtime is restored. No receipt survives an app restart. */
private object VerifiedFileHashes {
    private data class Identity(val path: String, val device: Any, val inode: Any, val size: Long,
                                val modified: FileTime, val changed: FileTime)
    private val receipts = object : LinkedHashMap<Identity, String>(256, 0.75f, true) {
        override fun removeEldestEntry(eldest: MutableMap.MutableEntry<Identity, String>?): Boolean = size > 256
    }

    private fun identity(file: File): Identity? = runCatching {
        val canonical = file.canonicalFile
        val attrs = Files.readAttributes(canonical.toPath(), "unix:dev,ino,size,lastModifiedTime,ctime", LinkOption.NOFOLLOW_LINKS)
        Identity(canonical.path, requireNotNull(attrs["dev"]), requireNotNull(attrs["ino"]),
            (attrs["size"] as Number).toLong(), attrs["lastModifiedTime"] as FileTime, attrs["ctime"] as FileTime)
    }.getOrNull()

    fun sha256(file: File, isCancelled: () -> Boolean): String {
        if (isCancelled()) throw DownloadCancelledException("Model verification cancelled.")
        val before = identity(file)
        if (before != null) synchronized(receipts) { receipts[before] }?.let {
            if (isCancelled()) throw DownloadCancelledException("Model verification cancelled.")
            return it
        }
        val digest = ModelIntegrity.sha256Hex(file, isCancelled)
        val after = identity(file)
        if (before != null && after != null && before != after) {
            throw ModelIntegrityException("Model file changed during verification.")
        }
        if (before != null && before == after) synchronized(receipts) { receipts[before] = digest }
        return digest
    }
}
