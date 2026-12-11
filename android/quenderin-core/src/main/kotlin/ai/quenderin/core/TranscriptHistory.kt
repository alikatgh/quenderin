package ai.quenderin.core

// ── Local transcript history ───────────────────────────────────────────────────

data class TranscriptHistoryEntry(val text: String, val createdAtMillis: Long)

/**
 * Newest first, capped at [LIMIT] entries. Audio is never stored. The Android store
 * persists this as JSON in SharedPreferences; the desktop and Apple clients keep the
 * same order and cap.
 */
data class TranscriptHistory(
    val enabled: Boolean = true,
    val entries: List<TranscriptHistoryEntry> = emptyList(),
) {
    val lastText: String? get() = entries.firstOrNull()?.text

    /** Returns the new history; a disabled or empty transcript changes nothing. */
    fun record(transcript: String, nowMillis: Long = System.currentTimeMillis()): TranscriptHistory {
        val text = transcript.trim()
        if (!enabled || text.isEmpty()) return this
        val next = listOf(TranscriptHistoryEntry(text, nowMillis)) +
            entries.filter { it.text != text }
        return copy(entries = next.take(LIMIT))
    }

    fun clear(): TranscriptHistory = copy(entries = emptyList())

    fun setEnabled(enabled: Boolean): TranscriptHistory = copy(enabled = enabled)

    companion object {
        const val LIMIT = 20
    }
}

object TranscriptHistoryCodec {
    fun encode(history: TranscriptHistory): String = JsonMini.obj(
        "enabled" to JsonValue.Bool(history.enabled),
        "entries" to JsonValue.Arr(history.entries.take(TranscriptHistory.LIMIT).map { entry ->
            JsonMini.obj(
                "text" to JsonValue.Str(entry.text),
                "createdAtMillis" to JsonValue.Num(entry.createdAtMillis.toString()),
            )
        }),
    ).write()

    fun decode(raw: String?): TranscriptHistory {
        if (raw.isNullOrBlank()) return TranscriptHistory()
        val root = JsonMini.parse(raw) as? JsonValue.Obj ?: return TranscriptHistory()
        val enabled = (root.fields["enabled"] as? JsonValue.Bool)?.value ?: true
        val entries = (root.fields["entries"] as? JsonValue.Arr)?.items.orEmpty().mapNotNull { item ->
            val obj = item as? JsonValue.Obj ?: return@mapNotNull null
            val text = (obj.fields["text"] as? JsonValue.Str)?.text?.trim().orEmpty()
            if (text.isEmpty()) return@mapNotNull null
            val createdAt = (obj.fields["createdAtMillis"] as? JsonValue.Num)?.text?.toLongOrNull() ?: 0L
            TranscriptHistoryEntry(text, createdAt)
        }.take(TranscriptHistory.LIMIT)
        return TranscriptHistory(enabled = enabled, entries = entries)
    }
}
