package ai.quenderin.core

/** Incremental Muse wire parser. Prompt ends in `<|start|>assistant`, so generation starts with a
 * recipient header. Only `to=user` (or omitted recipient) emits visible answer text. When
 * [includeThinking] is true (ThinkingMode.SHOW), `to=self` is wrapped in `<think>…</think>` for
 * ChatModel's ThinkingSplitter. Commentary and tools never reach chat UI; malformed framing fails
 * closed through the token cap. */
internal class MuseOutputFilter(
    private val emit: (String) -> Unit,
    private val includeThinking: Boolean = false,
) {
    constructor(emit: (String) -> Unit) : this(emit, false)
    private enum class Channel { HIDDEN, USER, THINKING }
    private enum class State { HEADER, BODY, NEXT_ASSISTANT, DONE, FAILED }
    private var state = State.HEADER
    private val pending = StringBuilder()
    private var channel = Channel.HIDDEN
    private var thinkingOpen = false
    private val header = Regex("^\\s*(?:to=(user|self|commentary))?\\s*$")

    fun accept(piece: String) {
        if (state == State.DONE || state == State.FAILED) return
        // Native calls deliver token pieces, but bound even a malicious oversized callback.
        for (chunk in piece.chunked(256)) {
            pending.append(chunk)
            drain()
            if (state == State.DONE || state == State.FAILED) { pending.setLength(0); return }
        }
    }

    fun finish() {
        // A partial control delimiter/header must not escape on token-cap/cancel. Plain final
        // text has already streamed; the only retained body text can be a `<` prefix.
        closeThinkingIfNeeded()
        pending.setLength(0)
        state = State.DONE
    }

    private fun fail() { pending.setLength(0); state = State.FAILED }

    private fun emitBody(chunk: String) {
        if (chunk.isEmpty()) return
        when (channel) {
            Channel.HIDDEN -> Unit
            Channel.USER -> {
                closeThinkingIfNeeded()
                emit(chunk)
            }
            Channel.THINKING -> {
                if (!thinkingOpen) {
                    emit("<think>")
                    thinkingOpen = true
                }
                emit(chunk)
            }
        }
    }

    private fun closeThinkingIfNeeded() {
        if (!thinkingOpen) return
        thinkingOpen = false
        emit("</think>")
    }

    private fun drain() {
        while (pending.isNotEmpty()) {
            when (state) {
                State.HEADER -> {
                    val end = pending.indexOf("<|message|>")
                    if (end < 0) { if (pending.length > 512) fail(); return }
                    val match = header.matchEntire(pending.substring(0, end))
                    if (match == null || end > 512) { fail(); return }
                    channel = when (match.groupValues[1]) {
                        "", "user" -> Channel.USER
                        "self" -> if (includeThinking) Channel.THINKING else Channel.HIDDEN
                        else -> Channel.HIDDEN
                    }
                    pending.delete(0, end + "<|message|>".length)
                    state = State.BODY
                }
                State.BODY -> {
                    val start = pending.indexOf("<|")
                    if (start < 0) {
                        val keep = if (pending.last() == '<') 1 else 0
                        val count = pending.length - keep
                        if (count > 0) emitBody(pending.substring(0, count))
                        pending.delete(0, count)
                        return
                    }
                    if (start > 0) {
                        emitBody(pending.substring(0, start))
                        pending.delete(0, start)
                    }
                    val end = pending.indexOf("|>")
                    if (end < 0) { if (pending.length > 128) fail(); return }
                    val token = pending.substring(0, end + 2)
                    pending.delete(0, end + 2)
                    when (token) {
                        "<|eom|>" -> {
                            closeThinkingIfNeeded()
                            state = State.NEXT_ASSISTANT
                        }
                        "<|eot|>" -> {
                            closeThinkingIfNeeded()
                            state = State.DONE
                            pending.setLength(0)
                            return
                        }
                        else -> { fail(); return }
                    }
                }
                State.NEXT_ASSISTANT -> {
                    val expected = "<|start|>assistant"
                    if (pending.length < expected.length) {
                        if (!expected.startsWith(pending.toString())) fail()
                        return
                    }
                    if (!pending.startsWith(expected)) { fail(); return }
                    pending.delete(0, expected.length)
                    state = State.HEADER
                }
                State.DONE, State.FAILED -> { pending.setLength(0); return }
            }
        }
    }

    companion object {
        fun finalText(wire: String, includeThinking: Boolean = false): String = buildString {
            val filter = MuseOutputFilter({ append(it) }, includeThinking = includeThinking)
            filter.accept(wire)
            filter.finish()
        }
    }
}
