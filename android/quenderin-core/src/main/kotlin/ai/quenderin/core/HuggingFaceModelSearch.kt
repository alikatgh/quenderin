package ai.quenderin.core

import java.io.ByteArrayOutputStream
import java.io.File
import java.io.IOException
import java.net.HttpURLConnection
import java.net.URI
import java.util.Locale
import kotlin.math.floor

/**
 * Open model discovery over the Hugging Face Hub — the Kotlin twin of Apple
 * `HuggingFaceModelSearch.swift`.
 *
 * The shipped [ModelCatalog] is a curated, SHA-pinned, compatibility-tested set. This
 * lets a user search the wider Hub for ANY GGUF their hardware can run, honestly
 * labelled as a community upload (not Quenderin-vetted) and still integrity-checkable
 * against HF's own per-file sha256. The network lives behind [ModelSearchProviding] so
 * the parse/URL/label logic is unit-tested without a live call.
 */

/** A model repo that matched a search. */
data class HFModelHit(
    val id: String,                 // "bartowski/Meta-Llama-3.1-8B-Instruct-GGUF"
    val downloads: Long,
    /** An official gated repo (Meta/Google) needs HF license acceptance. */
    val gated: Boolean,
    val likes: Long = 0,
    /** Hub tags (e.g. "text-generation", "gguf", "conversational") for filters/blurbs. */
    val tags: List<String> = emptyList(),
    val pipelineTag: String? = null,
) {
    val owner: String get() = id.split('/').firstOrNull { it.isNotEmpty() } ?: ""
    val shortName: String get() = id.split('/').lastOrNull { it.isNotEmpty() } ?: id
    val hubUrl: String get() = HuggingFaceCatalog.hubUrl(id)
    val estimatedParamsB: Double get() = HuggingFaceCatalog.estimatedParams(id)

    /**
     * One-line, honest description for the inline detail panel (no network card fetch).
     * The exact community label is shared by every surface.
     */
    val detailBlurb: String
        get() {
            val parts = mutableListOf<String>()
            val params = estimatedParamsB
            if (params > 0) {
                val rendered = if (params == floor(params)) params.toInt().toString()
                    else String.format(Locale.ROOT, "%.1f", params)
                parts += "~${rendered}B-class"
            }
            val pipe = pipelineTag
            if (!pipe.isNullOrEmpty()) {
                parts += pipe.replace('-', ' ')
            } else if (tags.any { it.lowercase().contains("instruct") || it.lowercase().contains("chat") }) {
                parts += "instruct / chat"
            }
            parts += HuggingFaceCatalog.COMMUNITY_LABEL
            if (gated) parts += HuggingFaceCatalog.GATED_LABEL
            return parts.joinToString(" · ")
        }
}

/** One downloadable GGUF quantization inside a repo. */
data class HFQuant(
    val repo: String,
    val filename: String,
    val sizeBytes: Long,
    /** HF LFS oid — keeps the download verifiable, like the pinned catalog. */
    val sha256: String?,
) {
    val id: String get() = "$repo/$filename"
    val sizeGB: Double get() = sizeBytes / 1_073_741_824.0
    val quant: String get() = HuggingFaceCatalog.quantLabel(filename)

    /** Percent-encoded resolve URL; null when the repo/filename fails validation. */
    val downloadUrl: String? get() = HuggingFaceCatalog.downloadUrl(repo, filename)
}

/**
 * The seam — a live HF client in production, a canned one in tests. Synchronous
 * because quenderin-core is plain JVM; callers run it on an IO dispatcher/worker.
 */
interface ModelSearchProviding {
    fun search(query: String): List<HFModelHit>
    fun quants(repo: String): List<HFQuant>
}

object HuggingFaceCatalog {
    const val COMMUNITY_LABEL = "community GGUF (not Quenderin-vetted)"
    const val GATED_LABEL = "license gate on Hugging Face"

    const val SEARCH_ENDPOINT = "https://huggingface.co/api/models"
    const val HUB_ENDPOINT = "https://huggingface.co"

    private const val SEARCH_LIMIT = 25
    private const val MAX_LOCAL_FILENAME_BYTES = 200
    private const val UNRESERVED_CHARS = "ABCDEFGHIJKLMNOPQRSTUVWXYZabcdefghijklmnopqrstuvwxyz0123456789-._~"
    private const val PATH_EXTRA_CHARS = "!\$&'()*+,;=:@"
    private const val HEX = "0123456789ABCDEF"

    /** Spec validation: exactly `owner/name`, both starting URL-safe. */
    private val REPO_PATTERN = Regex("""^[A-Za-z0-9][\w.-]*/[\w.-]+$""")
    private val SPLIT_GGUF = Regex("""-\d{5}-of-\d{5}\.gguf$""", RegexOption.IGNORE_CASE)
    private val QUANT_TAG = Regex("""(IQ|Q)\d+(_[A-Z0-9]+)*""", RegexOption.IGNORE_CASE)
    private val EXPLICIT_PARAMS = Regex("""(\d+(?:\.\d+)?)\s*b\b""")
    private val MOE_SHAPE = Regex("""(\d+(?:\.\d+)?)b-a(\d+(?:\.\d+)?)b\b""")

    /** Last `<n>B` token wins so "Llama-3.2-1B" reads as 1B, not 3.2B. */
    private val KNOWN_ALIASES = listOf(
        // Mistral
        "mistral-large" to 123.0,
        "mistral-small" to 22.0,
        "mistral-nemo" to 12.0,
        "mistral-7b" to 7.0,
        "mixtral-8x22b" to 141.0,
        "mixtral-8x7b" to 47.0,
        "mixtral" to 47.0,
        // Phi
        "phi-4" to 14.0,
        "phi-3.5-mini" to 3.8,
        "phi-3-mini" to 3.8,
        "phi-3-medium" to 14.0,
        "phi-3-small" to 7.0,
        "phi-2" to 2.7,
        // Gemma
        "gemma-2-27b" to 27.0,
        "gemma-2-9b" to 9.0,
        "gemma-2-2b" to 2.0,
        "gemma-7b" to 7.0,
        "gemma-2b" to 2.0,
        // Qwen codenames without N B
        "qwen2.5-72b" to 72.0,
        "qwen2.5-32b" to 32.0,
        "qwen2.5-14b" to 14.0,
        "qwen2.5-7b" to 7.0,
        "qwen2.5-3b" to 3.0,
        "qwen2.5-1.5b" to 1.5,
        "qwen2.5-0.5b" to 0.5,
        // DeepSeek
        "deepseek-r1-distill-qwen-32b" to 32.0,
        "deepseek-r1-distill-qwen-14b" to 14.0,
        "deepseek-r1-distill-qwen-7b" to 7.0,
        "deepseek-r1-distill-llama-70b" to 70.0,
        "deepseek-r1-distill-llama-8b" to 8.0,
    )

    /** Parse the quant tag (Q4_K_M, IQ3_XS, Q8_0…) from a filename; "GGUF" if none. */
    fun quantLabel(filename: String): String =
        QUANT_TAG.find(filename)?.value?.uppercase() ?: "GGUF"

    /**
     * Rough params-in-billions from a repo/file name. Order:
     * 1) MoE `<total>B-A<active>B` (total wins — never the active count),
     * 2) explicit `<n>B` tokens (last wins — version numbers like 3.2 come first),
     * 3) well-known family codenames (Mistral-Large has no "123B" in the slug),
     * 4) fallback 7 so fitness stays conservative rather than "unknown = free".
     */
    fun estimatedParams(name: String): Double {
        val lower = name.lowercase()
        detectMoE(lower)?.let { return it.total }
        paramsFromExplicitBToken(lower)?.let { return it }
        paramsFromKnownAlias(lower)?.let { return it }
        return 7.0
    }

    /**
     * A collision-safe, filesystem-legal local filename for an HF quant:
     * `owner/Repo-GGUF` + `m-Q4_K_M.gguf` → `owner_Repo-GGUF__m-Q4_K_M.gguf`.
     * Keeps the `.gguf` extension and bounds the whole component under 200 UTF-8
     * bytes so a long repo/filename can't overrun the OS's 255-byte name limit.
     */
    fun safeLocalFilename(repo: String, filename: String): String {
        val slug = buildString {
            repo.forEach { c -> append(if (c.isLetterOrDigit() || c == '-' || c == '.') c else '_') }
        }
        val combined = slug.take(100) + "__" + filename
        if (combined.toByteArray(Charsets.UTF_8).size <= MAX_LOCAL_FILENAME_BYTES) return combined

        val dot = filename.lastIndexOf('.')
        val extension = if (dot > 0 && dot < filename.length - 1) filename.substring(dot + 1) else ""
        val suffix = if (extension.isEmpty()) "" else ".$extension"
        val suffixBytes = suffix.toByteArray(Charsets.UTF_8).size
        var head = combined
        while (head.isNotEmpty() &&
            head.toByteArray(Charsets.UTF_8).size + suffixBytes > MAX_LOCAL_FILENAME_BYTES
        ) {
            head = dropLastCodePoint(head)
        }
        return head + suffix
    }

    // --- Pure JSON parsers (testable without a network call) --------------------

    fun parseSearch(json: String): List<HFModelHit> {
        val root = JsonMini.parse(json) as? JsonValue.Arr ?: return emptyList()
        return root.items.mapNotNull { row ->
            val model = row as? JsonValue.Obj ?: return@mapNotNull null
            val id = model.string("id") ?: return@mapNotNull null
            val tags = (model.fields["tags"] as? JsonValue.Arr)?.items
                ?.mapNotNull { (it as? JsonValue.Str)?.text }
                ?: emptyList()
            HFModelHit(
                id = id,
                downloads = model.long("downloads") ?: 0L,
                gated = isGated(model.fields["gated"]),
                likes = model.long("likes") ?: 0L,
                tags = tags,
                pipelineTag = model.string("pipeline_tag"),
            )
        }
    }

    fun parseSearch(bytes: ByteArray): List<HFModelHit> = parseSearch(bytes.toString(Charsets.UTF_8))

    fun parseQuants(repo: String, json: String): List<HFQuant> {
        val root = JsonMini.parse(json) as? JsonValue.Obj ?: return emptyList()
        val siblings = root.fields["siblings"] as? JsonValue.Arr ?: return emptyList()
        return siblings.items.mapNotNull { row ->
            val sibling = row as? JsonValue.Obj ?: return@mapNotNull null
            val name = sibling.string("rfilename") ?: return@mapNotNull null
            if (!name.lowercase().endsWith(".gguf") || SPLIT_GGUF.containsMatchIn(name)) {
                return@mapNotNull null
            }
            val lfs = sibling.fields["lfs"] as? JsonValue.Obj
            HFQuant(
                repo = repo,
                filename = name,
                sizeBytes = lfs?.long("size") ?: sibling.long("size") ?: 0L,
                sha256 = lfs?.string("oid"),
            )
        }
    }

    fun parseQuants(repo: String, bytes: ByteArray): List<HFQuant> =
        parseQuants(repo, bytes.toString(Charsets.UTF_8))

    // --- Validation + URL builders ---------------------------------------------

    fun isValidRepo(repo: String): Boolean = REPO_PATTERN.matches(repo)

    fun isValidFilename(filename: String): Boolean =
        filename.isNotEmpty() &&
            filename.endsWith(".gguf", ignoreCase = true) &&
            !filename.contains('/') &&
            !filename.contains('\\') &&
            !filename.contains("..") &&
            filename.none { it == '\n' || it == '\r' || it == '\u0000' }

    /** `GET /api/models?search=<q>&filter=gguf&sort=downloads&direction=-1&limit=25`. */
    fun searchUrl(query: String): String =
        "$SEARCH_ENDPOINT?search=${percentEncodeQuery(query)}&filter=gguf&sort=downloads&direction=-1&limit=$SEARCH_LIMIT"

    fun quantsUrl(repo: String): String? =
        if (isValidRepo(repo)) "$SEARCH_ENDPOINT/$repo?blobs=true" else null

    fun hubUrl(id: String): String = "$HUB_ENDPOINT/$id"

    /**
     * `https://huggingface.co/<repo>/resolve/main/<encoded>?download=true`.
     * The filename is percent-encoded byte-wise so a space/`#`/non-ASCII name is
     * still downloadable; the repo charset is HF-restricted to URL-safe characters.
     */
    fun downloadUrl(repo: String, filename: String): String? {
        if (!isValidRepo(repo) || !isValidFilename(filename)) return null
        return "$HUB_ENDPOINT/$repo/resolve/main/${percentEncodePath(filename)}?download=true"
    }

    /** Percent-encode every byte outside the RFC 3986 pchar set. */
    fun percentEncodePath(value: String): String = percentEncode(value, PATH_EXTRA_CHARS)

    /** Query components keep only unreserved characters (` ` → `%20`). */
    fun percentEncodeQuery(value: String): String = percentEncode(value, "")

    private fun percentEncode(value: String, extraAllowed: String): String {
        val out = StringBuilder()
        val bytes = value.toByteArray(Charsets.UTF_8)
        for (byte in bytes) {
            val code = byte.toInt() and 0xff
            val char = code.toChar()
            if (UNRESERVED_CHARS.indexOf(char) >= 0 || extraAllowed.indexOf(char) >= 0) {
                out.append(char)
            } else {
                out.append('%').append(HEX[code ushr 4]).append(HEX[code and 0x0f])
            }
        }
        return out.toString()
    }

    // --- Internals --------------------------------------------------------------

    private data class MoEParams(val total: Double, val active: Double)

    private fun detectMoE(lower: String): MoEParams? {
        val match = MOE_SHAPE.find(lower) ?: return null
        val total = match.groupValues[1].toDoubleOrNull() ?: return null
        val active = match.groupValues[2].toDoubleOrNull() ?: return null
        return if (active > 0 && active < total) MoEParams(total, active) else null
    }

    private fun paramsFromExplicitBToken(lower: String): Double? =
        EXPLICIT_PARAMS.findAll(lower).lastOrNull()?.groupValues?.get(1)?.toDoubleOrNull()

    private fun paramsFromKnownAlias(lower: String): Double? {
        for ((needle, params) in KNOWN_ALIASES) {
            if (lower.contains(needle)) return params
        }
        return null
    }

    /** HF returns `gated` as `false`, `"auto"`, or `"manual"`; anything truthy/non-empty is gated. */
    private fun isGated(value: JsonValue?): Boolean = when (value) {
        is JsonValue.Bool -> value.value
        is JsonValue.Str -> value.text.isNotEmpty() && !value.text.equals("false", ignoreCase = true)
        else -> false
    }

    private fun JsonValue.Obj.string(key: String): String? = (fields[key] as? JsonValue.Str)?.text

    private fun JsonValue.Obj.long(key: String): Long? {
        val number = fields[key] as? JsonValue.Num ?: return null
        return number.text.toLongOrNull() ?: number.text.toDoubleOrNull()?.toLong()
    }

    private fun dropLastCodePoint(value: String): String {
        if (value.isEmpty()) return value
        val end = value.length
        val drop = if (end >= 2 && value[end - 1].isLowSurrogate() && value[end - 2].isHighSurrogate()) 2 else 1
        return value.substring(0, end - drop)
    }
}

/**
 * Minimal live client. Read-only public Hub endpoints — no token, no user data sent.
 * Parses with the in-tree [JsonMini], so no Android/org.json dependency is needed.
 */
class HuggingFaceApi(
    private val connectTimeoutMs: Int = 15_000,
    private val readTimeoutMs: Int = 15_000,
) : ModelSearchProviding {

    override fun search(query: String): List<HFModelHit> =
        HuggingFaceCatalog.parseSearch(get(HuggingFaceCatalog.searchUrl(query)))

    override fun quants(repo: String): List<HFQuant> {
        val url = HuggingFaceCatalog.quantsUrl(repo)
            ?: throw IllegalArgumentException("Invalid Hugging Face repository")
        return HuggingFaceCatalog.parseQuants(repo, get(url))
    }

    private fun get(url: String): ByteArray {
        val connection = URI(url).toURL().openConnection() as HttpURLConnection
        try {
            connection.instanceFollowRedirects = true
            connection.connectTimeout = connectTimeoutMs
            connection.readTimeout = readTimeoutMs
            connection.requestMethod = "GET"
            connection.setRequestProperty("Accept", "application/json")
            connection.setRequestProperty("User-Agent", USER_AGENT)
            val code = connection.responseCode
            if (code !in 200..299) throw IOException("Hugging Face returned HTTP $code")
            return connection.inputStream.use { input ->
                val out = ByteArrayOutputStream()
                val buffer = ByteArray(16 * 1024)
                var total = 0
                while (true) {
                    val read = input.read(buffer)
                    if (read < 0) break
                    total += read
                    if (total > MAX_RESPONSE_BYTES) throw IOException("Hugging Face response is too large")
                    out.write(buffer, 0, read)
                }
                out.toByteArray()
            }
        } finally {
            connection.disconnect()
        }
    }

    private companion object {
        const val USER_AGENT = "Quenderin/1.0 (Android)"
        const val MAX_RESPONSE_BYTES = 8 * 1024 * 1024
    }
}

/**
 * Pre-activation gate for a downloaded community GGUF: magic, exact size, and (when
 * HF supplied an LFS oid) the whole-file SHA-256. [ModelIntegrity] already owns the
 * magic check and the streaming digest; this adds the exact-size contract and a single
 * result the download/activation path can act on.
 *
 * A failed result means the caller must delete the partial file, show the error and
 * never activate it. Callers must pass the HF-reported size; 0/unknown fails closed.
 */
data class GGUFIntegrityResult(
    val valid: Boolean,
    val magicValid: Boolean,
    val sizeValid: Boolean,
    /** null when HF did not provide a sha256 (magic + exact size are still required). */
    val sha256Valid: Boolean?,
    val actualBytes: Long,
    val actualSha256: String?,
    val failure: String?,
)

object GGUFIntegrity {
    const val MAGIC = "GGUF"

    /** Streaming verification for the real multi-GB file (constant memory). */
    fun verify(file: File, expectedBytes: Long, expectedSha256: String?): GGUFIntegrityResult {
        if (!file.isFile) {
            return GGUFIntegrityResult(false, false, false, null, 0L, null, "missing file")
        }
        val actualBytes = file.length()
        val magicValid = hasMagic(file)
        val sizeValid = expectedBytes > 0 && actualBytes == expectedBytes
        if (!magicValid || !sizeValid) {
            return GGUFIntegrityResult(
                valid = false,
                magicValid = magicValid,
                sizeValid = sizeValid,
                sha256Valid = null,
                actualBytes = actualBytes,
                actualSha256 = null,
                failure = if (!magicValid) "not a GGUF file" else "size mismatch",
            )
        }
        val expected = expectedSha256?.trim()?.takeIf { it.isNotEmpty() }
            ?: return GGUFIntegrityResult(true, true, true, null, actualBytes, null, null)
        val actual = try {
            ModelIntegrity.sha256Hex(file)
        } catch (_: Exception) {
            return GGUFIntegrityResult(false, true, true, false, actualBytes, null, "checksum unreadable")
        }
        val matches = actual.equals(expected, ignoreCase = true)
        return GGUFIntegrityResult(
            valid = matches,
            magicValid = true,
            sizeValid = true,
            sha256Valid = matches,
            actualBytes = actualBytes,
            actualSha256 = actual,
            failure = if (matches) null else "sha256 mismatch",
        )
    }

    /** In-memory variant for tests and small fixtures. */
    fun verify(bytes: ByteArray, expectedBytes: Long, expectedSha256: String?): GGUFIntegrityResult {
        val actualBytes = bytes.size.toLong()
        val magicValid = ModelIntegrity.hasGGUFMagic(bytes)
        val sizeValid = expectedBytes > 0 && actualBytes == expectedBytes
        if (!magicValid || !sizeValid) {
            return GGUFIntegrityResult(
                valid = false,
                magicValid = magicValid,
                sizeValid = sizeValid,
                sha256Valid = null,
                actualBytes = actualBytes,
                actualSha256 = null,
                failure = if (!magicValid) "not a GGUF file" else "size mismatch",
            )
        }
        val expected = expectedSha256?.trim()?.takeIf { it.isNotEmpty() }
            ?: return GGUFIntegrityResult(true, true, true, null, actualBytes, null, null)
        val actual = ModelIntegrity.sha256Hex(bytes)
        val matches = actual.equals(expected, ignoreCase = true)
        return GGUFIntegrityResult(
            valid = matches,
            magicValid = true,
            sizeValid = true,
            sha256Valid = matches,
            actualBytes = actualBytes,
            actualSha256 = actual,
            failure = if (matches) null else "sha256 mismatch",
        )
    }

    private fun hasMagic(file: File): Boolean = try {
        file.inputStream().use { input ->
            val head = ByteArray(4)
            var read = 0
            while (read < 4) {
                val count = input.read(head, read, 4 - read)
                if (count <= 0) break
                read += count
            }
            read == 4 && ModelIntegrity.hasGGUFMagic(head)
        }
    } catch (_: Exception) {
        false
    }
}
