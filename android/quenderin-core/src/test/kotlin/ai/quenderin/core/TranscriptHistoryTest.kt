package ai.quenderin.core

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

class TranscriptHistoryTest {
    @Test
    fun newestTranscriptComesFirst() {
        val history = TranscriptHistory()
            .record("first", 1_000)
            .record("second", 2_000)
        assertEquals(listOf("second", "first"), history.entries.map { it.text })
        assertEquals("second", history.lastText)
    }

    @Test
    fun capsAtTwentyAndMovesDuplicatesToTheTop() {
        var history = TranscriptHistory()
        repeat(TranscriptHistory.LIMIT + 5) { history = history.record("entry $it", it.toLong()) }
        assertEquals(TranscriptHistory.LIMIT, history.entries.size)
        assertEquals("entry ${TranscriptHistory.LIMIT + 4}", history.entries.first().text)
        assertEquals("entry 5", history.entries.last().text)

        history = history.record("entry 9", 99_000)
        assertEquals("entry 9", history.entries.first().text)
        assertEquals(1, history.entries.count { it.text == "entry 9" })
    }

    @Test
    fun emptyAndDisabledTranscriptsAreNotRecorded() {
        val empty = TranscriptHistory().record("   ", 1)
        assertTrue(empty.entries.isEmpty())

        val kept = TranscriptHistory().record("kept", 1).setEnabled(false)
        val ignored = kept.record("ignored", 2)
        assertEquals(listOf("kept"), ignored.entries.map { it.text })
        assertEquals(listOf("new", "kept"), kept.setEnabled(true).record("new", 3).entries.map { it.text })
    }

    @Test
    fun clearKeepsTheEnabledSetting() {
        val history = TranscriptHistory().record("hello", 1).clear()
        assertTrue(history.entries.isEmpty())
        assertTrue(history.enabled)
        assertNull(history.lastText)
    }

    @Test
    fun codecRoundTripsAndToleratesCorruptData() {
        val history = TranscriptHistory().record("one", 1).record("two", 2).setEnabled(false)
        val decoded = TranscriptHistoryCodec.decode(TranscriptHistoryCodec.encode(history))
        assertEquals(history, decoded)

        val corrupt = TranscriptHistoryCodec.decode("{not json")
        assertTrue(corrupt.enabled)
        assertTrue(corrupt.entries.isEmpty())
        assertEquals(TranscriptHistory(), TranscriptHistoryCodec.decode(null))
    }

    @Test
    fun codecDropsBlankEntriesAndCapsTheList() {
        val raw = buildString {
            append("{\"enabled\":true,\"entries\":[")
            append((0 until TranscriptHistory.LIMIT + 2).joinToString(",") {
                "{\"text\":\"entry $it\",\"createdAtMillis\":$it}"
            })
            append(",{\"text\":\"   \",\"createdAtMillis\":1}]}")
        }
        val decoded = TranscriptHistoryCodec.decode(raw)
        assertEquals(TranscriptHistory.LIMIT, decoded.entries.size)
        assertFalse(decoded.entries.any { it.text.isBlank() })
    }
}
