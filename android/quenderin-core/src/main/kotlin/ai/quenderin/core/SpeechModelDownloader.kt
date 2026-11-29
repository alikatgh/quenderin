package ai.quenderin.core

import java.io.File
import java.io.RandomAccessFile
import java.nio.file.Files
import java.nio.file.LinkOption.NOFOLLOW_LINKS
import java.nio.file.StandardCopyOption.ATOMIC_MOVE
import java.nio.file.StandardCopyOption.REPLACE_EXISTING
import java.util.concurrent.locks.ReentrantLock
import kotlin.concurrent.withLock

/** Installs a pinned speech artifact in app-private storage, independently of chat runtimes. */
class SpeechModelDownloader(
    private val directory: File,
    private val http: HttpRangeClient = JvmHttpRangeClient(readTimeoutMs = 15_000),
    private val availableBytes: () -> Long = { directory.usableSpace },
) {
    fun install(
        model: SpeechModel,
        policy: DownloadPolicy,
        networkStatus: () -> NetworkStatus,
        isStopped: () -> Boolean = { false },
        onProgress: (ModelDownloadProgress) -> Unit = {},
    ): File = transferLock.withLock {
        val final = destination(model)
        val total = requireNotNull(model.bytes)
        val digest = requireNotNull(model.sha256)
        val url = model.downloadUrl?.takeIf { model.access == "public" }
            ?: throw DownloadException("This speech model is not available for download.")
        checkRunning(isStopped)
        if (final.isFile && final.length() == total) {
            onProgress(ModelDownloadProgress.Verifying(0, 1))
            try {
                SpeechModelFiles.verifyFile(final, total, digest, isStopped)
                return@withLock final
            } catch (_: IllegalArgumentException) {
                // An existing file stays in place until a verified replacement is ready.
            }
        }

        val partial = partialFile(model)
        require(!Files.exists(partial.toPath(), NOFOLLOW_LINKS) ||
            Files.isRegularFile(partial.toPath(), NOFOLLOW_LINKS)) { "Invalid speech model staging file." }
        val offset = partialBytes(partial, total)
        if (offset < total) {
            policy.reason(networkStatus())?.let { throw DownloadException(it) }
            Files.createDirectories(directory.toPath())
            val storage = DiskSpace.check(model.label, total - offset, availableBytes())
            if (!storage.hasRoom) throw DownloadException(storage.message)
            transfer(model, url, partial, offset, total, policy, networkStatus, isStopped, onProgress)
        }

        onProgress(ModelDownloadProgress.Verifying(0, 1))
        checkRunning(isStopped)
        try {
            SpeechModelFiles.verifyFile(partial, total, digest, isStopped)
        } catch (error: IllegalArgumentException) {
            Files.deleteIfExists(partial.toPath())
            throw DownloadException(error.message ?: "Speech model verification failed.")
        }
        SpeechModelFileUse.change(final) {
            checkRunning(isStopped)
            Files.move(partial.toPath(), final.toPath(), ATOMIC_MOVE, REPLACE_EXISTING)
        }
        final
    }

    fun retainedBytes(model: SpeechModel): Long = transferLock.withLock {
        partialBytes(partialFile(model), requireNotNull(model.bytes))
    }

    fun discardPartial(model: SpeechModel) = transferLock.withLock {
        Files.deleteIfExists(partialFile(model).toPath())
    }

    fun remove(model: SpeechModel) = transferLock.withLock {
        val file = destination(model)
        SpeechModelFileUse.change(file) { Files.deleteIfExists(file.toPath()) }
    }

    private fun transfer(
        model: SpeechModel,
        url: String,
        partial: File,
        offset: Long,
        total: Long,
        policy: DownloadPolicy,
        networkStatus: () -> NetworkStatus,
        isStopped: () -> Boolean,
        onProgress: (ModelDownloadProgress) -> Unit,
    ) {
        checkRunning(isStopped)
        http.open(url, offset).use { response ->
            checkRunning(isStopped)
            if ((response.isPartial && !response.resumed) ||
                (response.totalBytes >= 0 && response.totalBytes != total)) {
                if (offset > 0) Files.deleteIfExists(partial.toPath())
                throw DownloadException("The server returned an unexpected speech model range or size.")
            }
            val start = if (response.resumed) offset else 0L
            if (start != offset) {
                // The server ignored Range. Check the full reservation after releasing the
                // partial space that we can no longer use.
                Files.deleteIfExists(partial.toPath())
                val storage = DiskSpace.check(model.label, total, availableBytes())
                if (!storage.hasRoom) throw DownloadException(storage.message)
            }
            var written = start
            var reported = written.toDouble() / total
            onProgress(ModelDownloadProgress.Downloading(reported))
            RandomAccessFile(partial, "rw").use { output ->
                output.setLength(start)
                output.seek(start)
                var nextNetworkCheck = System.nanoTime()
                for (chunk in response.body) {
                    checkRunning(isStopped)
                    val now = System.nanoTime()
                    if (now >= nextNetworkCheck) {
                        policy.reason(networkStatus())?.let { throw DownloadException(it) }
                        nextNetworkCheck = now + 500_000_000L
                    }
                    if (chunk.size > total - written) {
                        output.setLength(0)
                        throw DownloadException("The speech model download exceeds its expected size.")
                    }
                    output.write(chunk)
                    written += chunk.size
                    val fraction = written.toDouble() / total
                    if (fraction - reported >= 0.01 || written == total) {
                        onProgress(ModelDownloadProgress.Downloading(fraction))
                        reported = fraction
                    }
                }
            }
            if (written != total) throw DownloadException("The speech model download is incomplete. Try again to resume.")
        }
    }

    private fun destination(model: SpeechModel): File {
        model.validate()
        require(!model.isOnDeviceFramework && directory.canonicalFile == directory.absoluteFile) {
            "Invalid local speech model location."
        }
        return File(directory, requireNotNull(model.localFilename))
    }

    private fun partialFile(model: SpeechModel): File {
        destination(model)
        return File(directory, ".speech-${model.id.take(100)}-${model.sha256}.partial")
    }

    private fun partialBytes(partial: File, total: Long): Long =
        if (Files.isRegularFile(partial.toPath(), NOFOLLOW_LINKS)) partial.length().takeIf { it <= total } ?: 0L else 0L

    private fun checkRunning(isStopped: () -> Boolean) {
        if (isStopped()) throw DownloadCancelledException("Speech model download stopped.")
    }

    private companion object {
        // WorkManager can start a replacement before the stopped worker has closed its file.
        val transferLock = ReentrantLock()
    }
}

/** Holds a model lease through verification, native load, and transcription. */
internal object SpeechModelFileUse {
    private val readers = mutableMapOf<String, Int>()

    fun <T> reading(file: File, operation: () -> T): T {
        val path = file.absolutePath
        synchronized(readers) { readers[path] = (readers[path] ?: 0) + 1 }
        try {
            return operation()
        } finally {
            synchronized(readers) {
                val remaining = readers.getValue(path) - 1
                if (remaining == 0) readers.remove(path) else readers[path] = remaining
            }
        }
    }

    fun <T> change(file: File, operation: () -> T): T = synchronized(readers) {
        if (readers.containsKey(file.absolutePath)) {
            throw DownloadException("This speech model is in use. Try again after transcription finishes.")
        }
        operation()
    }
}
