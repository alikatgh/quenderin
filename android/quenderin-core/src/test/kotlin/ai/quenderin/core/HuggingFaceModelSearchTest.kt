package ai.quenderin.core

import java.io.File
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

/**
 * JUnit/kotlin.test twin of Apple `HuggingFaceModelSearchTests`: parse the Hugging Face
 * API shape, resolve quants to sizes, label community uploads, and gate a downloaded
 * GGUF — all without a live call (canned JSON, no network).
 */
class HuggingFaceModelSearchTest {

    @Test fun parseSearchExtractsIdDownloadsAndGating() {
        val json = """
        [
          {"id":"bartowski/Meta-Llama-3.1-8B-Instruct-GGUF","downloads":271546,"gated":false,"likes":12,"tags":["gguf","text-generation"],"pipeline_tag":"text-generation"},
          {"id":"meta-llama/Llama-3.1-8B-Instruct","downloads":9000000,"gated":"manual"}
        ]
        """.trimIndent()
        val hits = HuggingFaceCatalog.parseSearch(json)
        assertEquals(2, hits.size)
        assertEquals("bartowski/Meta-Llama-3.1-8B-Instruct-GGUF", hits[0].id)
        assertEquals(271546L, hits[0].downloads)
        assertFalse(hits[0].gated, "a community re-quant is ungated → downloadable without a token")
        assertTrue(hits[1].gated, "an official gated repo needs HF license acceptance")
        assertEquals(12L, hits[0].likes)
        assertEquals("text-generation", hits[0].pipelineTag)
        assertTrue(hits[0].detailBlurb.contains("community GGUF"))
        assertEquals("https://huggingface.co/bartowski/Meta-Llama-3.1-8B-Instruct-GGUF", hits[0].hubUrl)
        assertEquals("bartowski", hits[0].owner)
        assertEquals("Meta-Llama-3.1-8B-Instruct-GGUF", hits[0].shortName)
    }

    @Test fun parseSearchRejectsMalformedJsonAndRowsWithoutIds() {
        assertTrue(HuggingFaceCatalog.parseSearch("not json").isEmpty())
        assertTrue(HuggingFaceCatalog.parseSearch("""{"id":"not-an-array"}""").isEmpty())
        val hits = HuggingFaceCatalog.parseSearch("""[{"downloads":1},{"id":"a/Valid-GGUF","downloads":2}]""")
        assertEquals(listOf("a/Valid-GGUF"), hits.map { it.id })
    }

    @Test fun gatedParsingAcceptsBooleansAndHubStrings() {
        val json = """
        [
          {"id":"a/X","gated":true},
          {"id":"b/X","gated":"manual"},
          {"id":"c/X","gated":"auto"},
          {"id":"d/X","gated":false},
          {"id":"e/X","gated":"false"},
          {"id":"f/X","gated":""},
          {"id":"g/X"}
        ]
        """.trimIndent()
        assertEquals(
            listOf(true, true, true, false, false, false, false),
            HuggingFaceCatalog.parseSearch(json).map { it.gated },
        )
    }

    @Test fun parseQuantsKeepsOnlyGgufWithSizeAndSha() {
        val json = """
        {"siblings":[
          {"rfilename":"README.md","size":1200},
          {"rfilename":"Model-Q4_K_M.gguf","size":10,"lfs":{"oid":"abc123","size":4700000000}},
          {"rfilename":"Model-IQ3_XS.gguf","lfs":{"oid":"def456","size":3500000000}}
        ]}
        """.trimIndent()
        val quants = HuggingFaceCatalog.parseQuants("acme/Model-GGUF", json)
        assertEquals(2, quants.size, "the README is dropped; only .gguf files remain")
        assertEquals("Model-Q4_K_M.gguf", quants[0].filename)
        assertEquals(4700000000L, quants[0].sizeBytes, "LFS size wins over the tiny pointer 'size'")
        assertEquals("abc123", quants[0].sha256, "the LFS oid is the verifiable sha256")
        assertEquals("Q4_K_M", quants[0].quant)
        assertEquals("IQ3_XS", quants[1].quant)
        assertEquals("acme/Model-GGUF/Model-Q4_K_M.gguf", quants[0].id)
        assertEquals(
            "https://huggingface.co/acme/Model-GGUF/resolve/main/Model-Q4_K_M.gguf?download=true",
            quants[0].downloadUrl,
        )
    }

    @Test fun parseQuantsSkipsSplitShards() {
        val json = """
        {"siblings":[
          {"rfilename":"Model-Q4_K_M-00001-of-00002.gguf","size":10,"lfs":{"oid":"a","size":1000}},
          {"rfilename":"Model-Q4_K_M.gguf","size":10,"lfs":{"oid":"b","size":2000}}
        ]}
        """.trimIndent()
        val quants = HuggingFaceCatalog.parseQuants("acme/Split-GGUF", json)
        assertEquals(listOf("Model-Q4_K_M.gguf"), quants.map { it.filename })
    }

    /** A filename with a URL-invalid character (a space) must still yield a valid, encoded URL. */
    @Test fun downloadUrlPercentEncodesTheFilename() {
        val quant = HFQuant("acme/Model-GGUF", "model (v2)-Q4_K_M.gguf", 1L, null)
        val url = assertNotNull(quant.downloadUrl)
        assertTrue(url.contains("%20"), "the space must be percent-encoded")
        assertTrue(url.endsWith("?download=true"))
        assertEquals(
            "https://huggingface.co/acme/Model-GGUF/resolve/main/model%20(v2)-Q4_K_M.gguf?download=true",
            url,
        )
    }

    @Test fun quantLabelFallsBackWhenNoTagPresent() {
        assertEquals("Q8_0", HuggingFaceCatalog.quantLabel("foo.Q8_0.gguf"))
        assertEquals("IQ4_NL", HuggingFaceCatalog.quantLabel("foo-iq4_nl.gguf"))
        assertEquals("GGUF", HuggingFaceCatalog.quantLabel("plain-model.gguf"))
    }

    @Test fun estimatedParamsPicksTheSizeNotTheVersion() {
        assertEquals(8.0, HuggingFaceCatalog.estimatedParams("Meta-Llama-3.1-8B-Instruct"), 0.001)
        assertEquals(1.0, HuggingFaceCatalog.estimatedParams("Llama-3.2-1B-Instruct"), 0.001)
        assertEquals(7.0, HuggingFaceCatalog.estimatedParams("Qwen2.5-Coder-7B"), 0.001)
        assertEquals(7.0, HuggingFaceCatalog.estimatedParams("some-mystery-model"), 0.001, "sane fallback")
    }

    @Test fun estimatedParamsKnowsFamilyCodenames() {
        assertEquals(123.0, HuggingFaceCatalog.estimatedParams("MaziyarPanahi/Mistral-Large-Instruct-2411-GGUF"), 0.1)
        assertEquals(22.0, HuggingFaceCatalog.estimatedParams("MaziyarPanahi/Mistral-Small-Instruct-2409-GGUF"), 0.1)
        assertEquals(12.0, HuggingFaceCatalog.estimatedParams("MaziyarPanahi/Mistral-Nemo-Instruct-2407-GGUF"), 0.1)
        assertEquals(7.0, HuggingFaceCatalog.estimatedParams("TheBloke/Mistral-7B-Instruct-v0.2-GGUF"), 0.1)
        assertEquals(3.8, HuggingFaceCatalog.estimatedParams("someone/Phi-3-mini-4k-instruct-GGUF"), 0.1)
    }

    /** In "35B-A3B" the last-token rule would read the ACTIVE count (3), not the size class (35). */
    @Test fun estimatedParamsUsesTotalForMoe() {
        assertEquals(35.0, HuggingFaceCatalog.estimatedParams("Qwen3.6-35B-A3B-GGUF"), 0.001)
        assertEquals(47.0, HuggingFaceCatalog.estimatedParams("Mixtral-Instruct-GGUF"), 0.001)
    }

    @Test fun safeLocalFilenameNamespacesRepoAndKeepsExtension() {
        assertEquals(
            "owner_Repo-GGUF__m-Q4_K_M.gguf",
            HuggingFaceCatalog.safeLocalFilename("owner/Repo-GGUF", "m-Q4_K_M.gguf"),
        )
        assertEquals(
            "owner_Repo_GGUF__m.gguf",
            HuggingFaceCatalog.safeLocalFilename("owner/Repo?GGUF", "m.gguf"),
        )
    }

    @Test fun safeLocalFilenameBoundsBytesAndKeepsExtension() {
        val local = HuggingFaceCatalog.safeLocalFilename("a".repeat(300), "m".repeat(300) + ".gguf")
        assertTrue(local.toByteArray(Charsets.UTF_8).size <= 200)
        assertTrue(local.endsWith(".gguf"))
        assertTrue(local.startsWith("a".repeat(100) + "__"))
    }

    @Test fun repoAndFilenameValidationRejectsTraversalAndWrongTypes() {
        assertTrue(HuggingFaceCatalog.isValidRepo("bartowski/Meta-Llama-3.1-8B-Instruct-GGUF"))
        assertTrue(HuggingFaceCatalog.isValidRepo("a/b"))
        assertFalse(HuggingFaceCatalog.isValidRepo("bartowski"))
        assertFalse(HuggingFaceCatalog.isValidRepo("owner/"))
        assertFalse(HuggingFaceCatalog.isValidRepo("owner/Model/extra"))
        assertFalse(HuggingFaceCatalog.isValidRepo("-owner/model"))
        assertFalse(HuggingFaceCatalog.isValidRepo("owner/model name"))

        assertTrue(HuggingFaceCatalog.isValidFilename("Model-Q4_K_M.gguf"))
        assertTrue(HuggingFaceCatalog.isValidFilename("Model-Q4_K_M.GGUF"))
        assertFalse(HuggingFaceCatalog.isValidFilename("model.safetensors"))
        assertFalse(HuggingFaceCatalog.isValidFilename("../evil.gguf"))
        assertFalse(HuggingFaceCatalog.isValidFilename("dir/evil.gguf"))
        assertFalse(HuggingFaceCatalog.isValidFilename("evil.gguf\n"))

        assertNull(HuggingFaceCatalog.downloadUrl("bad repo", "m.gguf"))
        assertNull(HuggingFaceCatalog.downloadUrl("a/b", "../m.gguf"))
    }

    @Test fun detailBlurbUsesTheExactCommunityAndGatedLabels() {
        val hit = HFModelHit(
            id = "bartowski/Meta-Llama-3.1-8B-Instruct-GGUF",
            downloads = 1L,
            gated = false,
            pipelineTag = "text-generation",
        )
        assertEquals(
            "~8B-class · text generation · community GGUF (not Quenderin-vetted)",
            hit.detailBlurb,
        )
        assertEquals(
            "~8B-class · text generation · community GGUF (not Quenderin-vetted) · license gate on Hugging Face",
            hit.copy(gated = true).detailBlurb,
        )
        val chat = HFModelHit("acme/Mystery-7B-GGUF", 1L, false, tags = listOf("conversational", "instruct"))
        assertEquals(
            "~7B-class · instruct / chat · community GGUF (not Quenderin-vetted)",
            chat.detailBlurb,
        )
    }

    @Test fun urlBuildersMatchTheHubApi() {
        assertEquals(
            "https://huggingface.co/api/models?search=llama%203&filter=gguf&sort=downloads&direction=-1&limit=25",
            HuggingFaceCatalog.searchUrl("llama 3"),
        )
        assertEquals(
            "https://huggingface.co/api/models/acme/Model-GGUF?blobs=true",
            HuggingFaceCatalog.quantsUrl("acme/Model-GGUF"),
        )
        assertNull(HuggingFaceCatalog.quantsUrl("bad repo"))
    }

    @Test fun ggufIntegrityRequiresMagicExactSizeAndSha256() {
        val payload = ModelIntegrity.GGUF_MAGIC + ByteArray(12) { it.toByte() }
        val sha = ModelIntegrity.sha256Hex(payload)

        val good = GGUFIntegrity.verify(payload, payload.size.toLong(), sha)
        assertTrue(good.valid)
        assertTrue(good.magicValid)
        assertTrue(good.sizeValid)
        assertTrue(good.sha256Valid == true)
        assertNull(good.failure)

        // Null sha means HF didn't provide one: magic + exact size still pass.
        val noSha = GGUFIntegrity.verify(payload, payload.size.toLong(), null)
        assertTrue(noSha.valid)
        assertNull(noSha.sha256Valid)

        val badMagic = payload.copyOf().also { it[0] = 0x4E.toByte() }
        val badMagicResult = GGUFIntegrity.verify(badMagic, payload.size.toLong(), sha)
        assertFalse(badMagicResult.valid)
        assertFalse(badMagicResult.magicValid)
        assertTrue(badMagicResult.sizeValid)

        val badSize = GGUFIntegrity.verify(payload, payload.size.toLong() + 1, sha)
        assertFalse(badSize.valid)
        assertTrue(badSize.magicValid)
        assertFalse(badSize.sizeValid)
        assertNull(badSize.sha256Valid)

        val badSha = GGUFIntegrity.verify(payload, payload.size.toLong(), "0".repeat(64))
        assertFalse(badSha.valid)
        assertTrue(badSha.sha256Valid == false)
        assertEquals("sha256 mismatch", badSha.failure)
    }

    @Test fun ggufIntegrityStreamsARealFileAndRejectsMissingOrTruncated() {
        val payload = ModelIntegrity.GGUF_MAGIC + ByteArray(64) { (it % 7).toByte() }
        val sha = ModelIntegrity.sha256Hex(payload)
        val file = File.createTempFile("quenderin-gguf-", ".gguf")
        try {
            file.writeBytes(payload)
            val good = GGUFIntegrity.verify(file, payload.size.toLong(), sha)
            assertTrue(good.valid)
            assertEquals(payload.size.toLong(), good.actualBytes)
            assertEquals(sha, good.actualSha256)

            val truncated = GGUFIntegrity.verify(file, payload.size.toLong() + 1, sha)
            assertFalse(truncated.valid)
            assertFalse(truncated.sizeValid)
            assertEquals("size mismatch", truncated.failure)

            val badSha = GGUFIntegrity.verify(file, payload.size.toLong(), "f".repeat(64))
            assertFalse(badSha.valid)
            assertTrue(badSha.sha256Valid == false)
        } finally {
            file.delete()
        }

        val missing = File(System.getProperty("java.io.tmpdir"), "quenderin-missing-${System.nanoTime()}.gguf")
        val missingResult = GGUFIntegrity.verify(missing, 4L, null)
        assertFalse(missingResult.valid)
        assertEquals("missing file", missingResult.failure)
    }

    @Test fun liveClientNeedsNoNetworkForItsUrlContract() {
        // The client itself is exercised only through pure URL builders; no socket is opened.
        assertEquals("https://huggingface.co/a/b", HuggingFaceCatalog.hubUrl("a/b"))
        assertEquals("GGUF", GGUFIntegrity.MAGIC)
    }
}
