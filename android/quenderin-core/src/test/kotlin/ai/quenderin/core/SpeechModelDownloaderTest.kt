package ai.quenderin.core

import java.io.File
import java.nio.file.Files
import kotlin.test.Test
import kotlin.test.assertContentEquals
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class SpeechModelDownloaderTest {
    private val bytes = "synthetic speech fixture".encodeToByteArray()
    private val model = SpeechModel(
        id = "english", label = "English fixture", engine = "transcribe.cpp",
        architecture = "parakeet", variant = "fixture", repo = "fixtures/pinned",
        revision = "a".repeat(40), filename = "english.gguf", localFilename = "english.gguf",
        bytes = bytes.size.toLong(), sha256 = ModelIntegrity.sha256Hex(bytes),
        languages = listOf("en"), license = "MIT", access = "public",
    )
    private val wifi = { NetworkStatus.WIFI }

    @Test
    fun stagesAndVerifiesBeforeAtomicPublishAndReusesInstalledFileOffline() = withDirectory { root ->
        val final = file(root)
        val http = FixtureHttp(bytes)
        val downloader = downloader(root, http)
        val installed = downloader.install(model, DownloadPolicy.WIFI_ONLY, wifi) { progress ->
            assertFalse(final.exists())
            if (progress is ModelDownloadProgress.Verifying) {
                val partial = root.listFiles()!!.single()
                assertTrue(partial.name.endsWith(".partial"))
                assertContentEquals(bytes, partial.readBytes())
            }
        }
        assertEquals(final, installed)
        assertContentEquals(bytes, final.readBytes())
        assertEquals(listOf(final), root.listFiles()!!.toList())
        assertEquals(final, downloader.install(model, DownloadPolicy.WIFI_ONLY, { NetworkStatus.NONE }))
        assertEquals(listOf(0L), http.offsets)
    }

    @Test
    fun stoppedTransferResumesAtTheRetainedByteAndCancelCanDiscardIt() = withDirectory { root ->
        val http = FixtureHttp(bytes)
        val downloader = downloader(root, http)
        var stopped = false
        assertFailsWith<DownloadCancelledException> {
            downloader.install(model, DownloadPolicy.WIFI_ONLY, wifi, { stopped }) { progress ->
                if (progress is ModelDownloadProgress.Downloading && progress.fraction > 0) stopped = true
            }
        }
        assertFalse(file(root).exists())
        val offset = downloader.retainedBytes(model)
        assertTrue(offset in 1 until bytes.size.toLong())
        assertTrue(http.responseClosed)
        stopped = false
        assertContentEquals(bytes, downloader.install(model, DownloadPolicy.WIFI_ONLY, wifi).readBytes())
        assertEquals(listOf(0L, offset), http.offsets)

        downloader.remove(model)
        assertFailsWith<DownloadCancelledException> {
            downloader.install(model, DownloadPolicy.WIFI_ONLY, wifi, { stopped }) { progress ->
                if (progress is ModelDownloadProgress.Downloading && progress.fraction > 0) stopped = true
            }
        }
        downloader.discardPartial(model)
        assertTrue(root.listFiles()!!.isEmpty())
    }

    @Test
    fun checksumFailurePreservesExistingModelAndRetryCanReplaceIt() = withDirectory { root ->
        val old = ByteArray(bytes.size) { 7 }
        val final = file(root).apply { writeBytes(old) }
        val http = FixtureHttp(ByteArray(bytes.size) { 2 })
        val downloader = downloader(root, http)
        assertFailsWith<DownloadException> {
            downloader.install(model, DownloadPolicy.WIFI_ONLY, wifi)
        }
        assertContentEquals(old, final.readBytes())
        assertEquals(listOf(final), root.listFiles()!!.toList())

        http.bytes = bytes
        downloader.install(model, DownloadPolicy.WIFI_ONLY, wifi) { assertContentEquals(old, final.readBytes()) }
        assertContentEquals(bytes, final.readBytes())
    }

    @Test
    fun rejectedResumeClosesResponseAndNextAttemptStartsFresh() = withDirectory { root ->
        val http = FixtureHttp(bytes)
        val downloader = downloader(root, http)
        var stopped = false
        assertFailsWith<DownloadCancelledException> {
            downloader.install(model, DownloadPolicy.WIFI_ONLY, wifi, { stopped }) { progress ->
                if (progress is ModelDownloadProgress.Downloading && progress.fraction > 0) stopped = true
            }
        }
        val offset = downloader.retainedBytes(model)
        assertTrue(offset > 0)
        http.rejectResume = true
        assertFailsWith<DownloadException> { downloader.install(model, DownloadPolicy.WIFI_ONLY, wifi) }
        assertTrue(http.responseClosed)
        assertEquals(0L, downloader.retainedBytes(model))
        assertFalse(file(root).exists())

        assertContentEquals(bytes, downloader.install(model, DownloadPolicy.WIFI_ONLY, wifi).readBytes())
        assertEquals(listOf(0L, offset, 0L), http.offsets)
    }

    @Test
    fun wrongSizeAndPolicyOrStorageFailureNeverPublish() = withDirectory { root ->
        val http = FixtureHttp(bytes)
        val downloader = downloader(root, http)
        assertFailsWith<DownloadException> {
            downloader.install(model, DownloadPolicy.WIFI_ONLY, { NetworkStatus.CELLULAR })
        }
        assertFailsWith<DownloadException> {
            SpeechModelDownloader(root, http, { 0 }).install(model, DownloadPolicy.WIFI_ONLY, wifi)
        }
        assertTrue(http.offsets.isEmpty())
        http.bytes = bytes.copyOf(bytes.size - 1)
        assertFailsWith<DownloadException> {
            downloader.install(model, DownloadPolicy.WIFI_OR_CELLULAR, { NetworkStatus.CELLULAR })
        }
        assertEquals(listOf(0L), http.offsets)
        assertTrue(http.responseClosed)
        assertFalse(file(root).exists())
    }

    @Test
    fun removingAnInUseModelLeavesItInPlace() = withDirectory { root ->
        val downloader = downloader(root, FixtureHttp(bytes))
        val final = downloader.install(model, DownloadPolicy.WIFI_ONLY, wifi)
        SpeechModelFileUse.reading(final) {
            assertFailsWith<DownloadException> { downloader.remove(model) }
            assertTrue(final.exists())
        }
        downloader.remove(model)
        assertFalse(final.exists())
    }

    private fun downloader(root: File, http: FixtureHttp) =
        SpeechModelDownloader(root, http, { Long.MAX_VALUE })

    private fun file(root: File) = File(root, requireNotNull(model.localFilename))

    private fun withDirectory(test: (File) -> Unit) {
        val root = Files.createTempDirectory("speech-model-test-").toFile().canonicalFile
        try { test(root) } finally { root.deleteRecursively() }
    }

    private class FixtureHttp(var bytes: ByteArray) : HttpRangeClient {
        val offsets = mutableListOf<Long>()
        var responseClosed = false
        var rejectResume = false

        override fun open(url: String, offsetBytes: Long): RangeResponse {
            offsets += offsetBytes
            responseClosed = false
            val chunks = bytes.drop(offsetBytes.toInt()).chunked(4).asSequence().map { it.toByteArray() }
            return RangeResponse(
                bytes.size.toLong(), offsetBytes > 0 && !rejectResume, chunks,
                isPartial = offsetBytes > 0, onClose = { responseClosed = true },
            )
        }
    }
}
