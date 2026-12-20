package ai.quenderin.core

enum class Role { USER, ASSISTANT }

/** Where generation is in its lifecycle — twin of iOS `GenerationPhase`. */
enum class GenerationPhase {
    IDLE,
    /** Engine processing the prompt; no tokens yet (can take seconds on phones). */
    LOADING_PROMPT,
    /** First token arrived; reply is streaming. */
    WRITING,
}

/**
 * A document the user attached to a chat message — name for display, extracted text for the
 * model. Extraction happens AT ATTACH TIME (strict UTF-8, size-capped) so what the model sees is
 * fixed when the message is sent. Twin of iOS `AttachedDocument` (Milestone 1).
 */
data class AttachedDocument(val name: String, val text: String)

data class ChatMessage(
    val role: Role,
    val text: String,
    /** Documents attached to this (user) message. UI shows chips + typed text; [engineText] is
     *  what the model gets. */
    val documents: List<AttachedDocument> = emptyList(),
    /** Stable per-message identity for UI list keys. Assigned at construction and PRESERVED by
     *  copy(), so streaming — which copies the growing assistant message every token
     *  ([ChatModel.writeAssistant]) — keeps one stable key per row (no re-animation on each token),
     *  while a future non-append mutation (delete/regenerate/trim) still identifies each surviving
     *  row correctly. Not persisted; only needs to be stable within a UI session. Twin of iOS
     *  `ChatMessage.id`, which the streaming loop already looks messages up by. */
    val id: Long = nextId(),
    /** Optional reasoning chain extracted from `<think>…</think>` when Thinking is set to [ThinkingMode.SHOW].
     *  Null for user messages, OFF, HIDE, and older saved transcripts. Twin of Swift `ChatMessage.thinking`. */
    val thinking: String? = null,
    internal val thinkingReviewed: Boolean = false,
) {
    /** The text the ENGINE sees: labeled documents first, then the typed message. Composed into
     *  every windowed history pass so follow-ups keep the document in context. Twin of iOS. */
    val engineText: String
        get() {
            if (documents.isEmpty()) return text
            val docs = documents.joinToString("\n\n") { "Attached file \"${it.name}\":\n${it.text}" }
            return "$docs\n\n$text"
        }

    companion object {
        private val idCounter = java.util.concurrent.atomic.AtomicLong(0L)
        private fun nextId(): Long = idCounter.incrementAndGet()
    }
}

/**
 * True when this is an assistant message whose text trips [SafetyBlocklist] — the chat UI surfaces
 * a non-blocking warning ([SupportContact.FLAGGED_OUTPUT_NOTICE]) rather than suppressing it, the
 * on-device "minimize risk" safeguard for the Generative-AI policies. User messages are never
 * flagged. Kept in parity with iOS `ChatMessage.isFlagged`.
 */
val ChatMessage.isFlagged: Boolean
    get() = role == Role.ASSISTANT && SafetyBlocklist.isBlocked(text)

/**
 * M2 chat brain: holds the transcript, sends a prompt to the [engine], appends the
 * reply. Dependency-free and listener-based ([onChange]) so it unit-tests on the JVM;
 * the Compose layer maps [onChange] into state and runs [send] off the main thread
 * (optionally via [LlamaEngine.complete]'s streaming overload for token-by-token UI).
 * Twin of Swift `ChatModel`.
 *
 * Concurrency contract (Android runs [send] on a background dispatcher, unlike iOS's single
 * `@MainActor`): the transcript is only ever mutated under [lock], and each streaming generation
 * carries a monotonic id ([activeGeneration]). A lifecycle op that changes the transcript from the
 * main thread — [reset]/[restore], driven by conversation switch/new/delete — first [stopGenerating]s
 * the in-flight send, which bumps the generation id and cancels the native decode. A still-running
 * (zombie) send then finds its id superseded and drops every remaining token/settle write, so tokens
 * from conversation A can never bleed into (or index out of bounds on) conversation B. `@Volatile` +
 * `synchronized(lock)` give the Compose main-thread reader a happens-before view of the writes, same
 * idiom as [AgentSession]. (Q-004/Q-168 corruption; Q-005/Q-237 stop + degeneration abort.)
 */
data class ChatTurnAdmission internal constructor(internal val revision: Long, internal val isCurrent: () -> Boolean)

class ChatModel(
    private val engine: InferenceEngine,
    var onChange: (List<ChatMessage>) -> Unit = {},
    private val context: ConversationContext = ConversationContext(),
    val guidance: GuidanceNotebook = GuidanceNotebook(),
    private val writers: ConversationWriter = ConversationWriter.shared,
) {
    /** When set, only one live reply may write this conversation. */
    var conversationKey: String? = null
    /** Shell notice when a second writer was refused. The transcript is left unchanged. */
    var preparationError: String? = null
        private set
    fun <T> withSelectedModel(expectedID: String, action: () -> T): T = engine.withLoadedModel(expectedID, action)
    fun pendingChatFits(model: ModelEntry, request: AutomaticChatRequest): Boolean = engine.pendingChatFits(model, request)
    fun captureTurnAdmission(isCurrent: () -> Boolean = { true }): ChatTurnAdmission = synchronized(lock) { ChatTurnAdmission(admissionRevision, isCurrent) }
    fun isRevisionCurrent(revision: Long): Boolean = synchronized(lock) { activeGeneration == revision }
    private val lock = Any()
    private val _messages = mutableListOf<ChatMessage>()
    val messages: List<ChatMessage> get() = synchronized(lock) { _messages.toList() }

    /**
     * Id of the assistant message owned by a send whose turn has NOT settled yet. While it is set,
     * [completedMessages] excludes it and lifecycle invalidation removes it, so a partial reply that
     * the user navigated away from can never be persisted as a finished turn. Cleared by a normal
     * settle or by [invalidatePreparedTurns]/[reset]/[restore]. An explicit [stopGenerating] keeps
     * ownership until settlement while making the streamed partial persistable.
     */
    private var inFlightAssistantId: Long? = null

    /**
     * True while an explicitly stopped send is settling the text it accepted BEFORE the Stop.
     * Ownership stays with that send (its [activeGeneration] remains valid through settlement),
     * so a concurrent [send] is a no-op and the accepted pre-Stop text is written exactly once.
     * Cleared by the settle's finally or by navigation. Engines may ignore `requestCancel`: nothing
     * here assumes a cancellation latency — the turn stays busy until the engine actually returns.
     */
    @Volatile
    private var stopRequested = false

    /**
     * Revision used ONLY by [captureTurnAdmission]/[send]. An explicit Stop bumps it for active and
     * idle stops, so an admission captured before the Stop is rejected, WITHOUT revoking the active
     * send's transcript ownership (which must survive to settle the accepted text).
     */
    private var admissionRevision: Long = 0L

    /**
     * Monotonic count of transcript edits and removals (not appends). The
     * conversation library uses it to persist a settle that changed a message without changing the
     * transcript length — the Stop settle can arrive after a persist already saved the flushed
     * prefix. Guarded by [lock].
     */
    @Volatile
    var transcriptRevision: Long = 0L
        private set

    /** Monotonic id of the generation allowed to write the transcript. A send captures its id at start;
     *  navigation/[reset]/[restore] bump this so a superseded (zombie) send stops writing. */
    @Volatile
    private var activeGeneration: Long = 0

    /** True while a [send] is streaming. Read on the main thread (Compose) to drive the Stop affordance;
     *  written under [lock]. Twin of iOS `ChatModel.isGenerating`. */
    @Volatile
    var isGenerating: Boolean = false
        private set

    /**
     * Prefill vs decode — UI shows "Loading prompt…" until the first token, then "Writing…".
     * Twin of iOS `ChatModel.generationPhase`.
     */
    @Volatile
    var generationPhase: GenerationPhase = GenerationPhase.IDLE
        private set

    /** True while reasoning tokens (`<think>` or Muse `to=self`) are streaming before the answer. */
    @Volatile
    var isThinking: Boolean = false
        private set

    /**
     * True when the last settled reply stopped because it hit the engine's token cap mid-stream
     * (not Stop, not EOG). The UI surfaces a "Continue" affordance so the user can extend the
     * answer instead of staring at a mid-sentence cut. Twin of iOS `ChatModel.lastHitTokenCap`.
     * Cleared on the next [send] / [reset] / [restore].
     */
    @Volatile
    var lastHitTokenCap: Boolean = false
        private set

    /** Optional listener for phase flips (Compose polls [generationPhase] or rebinds here). */
    var onPhaseChange: (GenerationPhase) -> Unit = {}
    /** UI dispatchers must validate the revision when consuming a queued event. */
    var onRevisionChange: ((Long, List<ChatMessage>) -> Unit)? = null
    var onRevisionPhaseChange: ((Long, GenerationPhase) -> Unit)? = null
    var onRevisionThinkingChange: ((Long, Boolean) -> Unit)? = null

    private fun publish(revision: Long, snapshot: List<ChatMessage>) {
        if (!isRevisionCurrent(revision)) return
        onChange(snapshot)
        if (isRevisionCurrent(revision)) onRevisionChange?.invoke(revision, snapshot)
    }
    private fun publishPhase(revision: Long, phase: GenerationPhase) {
        val accepted = synchronized(lock) { if (activeGeneration != revision) false else { generationPhase = phase; true } }
        if (!accepted) return
        onPhaseChange(phase)
        if (isRevisionCurrent(revision)) onRevisionPhaseChange?.invoke(revision, phase)
    }
    private fun publishThinking(revision: Long, thinking: Boolean) {
        val changed = synchronized(lock) {
            if (activeGeneration != revision || isThinking == thinking) false
            else { isThinking = thinking; true }
        }
        if (changed && isRevisionCurrent(revision)) onRevisionThinkingChange?.invoke(revision, thinking)
    }

    /**
     * Record a user turn + a fixed assistant reply without calling the model. Used when chat
     * detects a computer task ([ActionIntent]) so the user gets education + a handoff button
     * instead of a generated "I cannot fulfill that request" wall. Twin of iOS
     * `ChatModel.recordGuidedTurn`.
     */
    fun recordGuidedTurn(
        userText: String,
        documents: List<AttachedDocument> = emptyList(),
        assistantText: String,
    ) {
        val trimmed = userText.trim()
        if ((trimmed.isEmpty() && documents.isEmpty()) || isGenerating) return
        val revision: Long
        val snapshot: List<ChatMessage>
        synchronized(lock) {
            if (isGenerating) return
            revision = ++activeGeneration
            admissionRevision++
            _messages += ChatMessage(Role.USER, trimmed, documents)
            _messages += ChatMessage(Role.ASSISTANT, assistantText)
            snapshot = _messages.toList()
        }
        publish(revision, snapshot)
    }

    /**
     * Appends the user's line, runs the engine over the whole transcript streaming into a placeholder
     * assistant message, settles the final text, and returns it. Blocking; the app calls it off the main
     * thread. Throws [EngineNotLoadedException] if no model is loaded (surfaced to the UI, never
     * swallowed). No-op (returns "") if a generation is already in flight — a rapid double-send can't
     * race two writers onto the transcript.
     * [isCancelled] must be nonblocking: cancellation and explicit Stop are decided under the
     * transcript lock. Cancellation removes the unsettled assistant; Stop settles its accepted text.
     */
    @JvmOverloads
    fun send(text: String, documents: List<AttachedDocument> = emptyList(), model: ModelEntry? = null,
             admission: ChatTurnAdmission? = null, isCancelled: () -> Boolean = { false },
             onAdmitted: (() -> Unit)? = null): String {
        val trimmed = text.trim()
        // Documents alone are a legitimate send ("summarize this file" with no extra words). Twin-drift
        // fix: an empty send is a SILENT no-op (return ""), matching iOS ChatModel's `guard … else { return }`
        // — the old `require(...)` threw IllegalArgumentException, crashing the send coroutine on Android
        // while iOS ignored it, and it was inconsistent even with this file's own already-generating guard
        // (which returns "" too).
        if (trimmed.isEmpty() && documents.isEmpty()) return ""
        val tier = ChatTier.of(model)
        val systemPrompt = NamedGuidance.append(tier.systemPrompt, guidance.render(model?.label ?: ""))
        var heldPermit: WriterPermit? = null
        try {
        return sendOwned(text, documents, model, systemPrompt, admission, isCancelled, onAdmitted) { heldPermit = it }
        } finally {
            heldPermit?.let { writers.release(it, System.currentTimeMillis()) }
        }
    }

    private fun sendOwned(
        text: String,
        documents: List<AttachedDocument>,
        model: ModelEntry?,
        systemPrompt: String,
        admission: ChatTurnAdmission?,
        isCancelled: () -> Boolean,
        onAdmitted: (() -> Unit)?,
        holdPermit: (WriterPermit) -> Unit,
    ): String {
        val trimmed = text.trim()
        // Cap decode for tiny models (LlamaEngine honors chatMaxTokensOverride).
        engine.setChatTokenBudget(ChatTier.of(model).maxTokens)
        // The user line + placeholder assistant slot + this generation's id are established atomically
        // under the lock, so a concurrent reset/restore either happens fully before (this send sees the
        // new transcript) or fully after (it bumps our id and we drop our writes below), never
        // interleaved. Two emits (user, then placeholder) keep the UX where the user's bubble appears
        // immediately, then the "typing…" placeholder — the snapshots are taken inside the lock and
        // emitted outside it (a listener must never re-enter under the lock).
        val myGen: Long
        val placeholderIndex: Int
        val history: List<ChatMessage>
        val afterUser: List<ChatMessage>
        val afterPlaceholder: List<ChatMessage>
        synchronized(lock) {
            if (admission != null && (admission.revision != admissionRevision || !admission.isCurrent())) throw AutomaticSelectionChangedException()
            if (isGenerating) return ""
            val key = conversationKey?.trim().orEmpty()
            if (key.isNotEmpty()) {
                when (val claim = writers.claim(key, java.util.UUID.randomUUID().toString(), System.currentTimeMillis(), 120_000)) {
                    is WriterClaim.Busy -> {
                        preparationError = claim.message
                        return ""
                    }
                    is WriterClaim.Granted -> {
                        preparationError = null
                        holdPermit(claim.permit)
                    }
                }
            } else {
                preparationError = null
            }
            isGenerating = true
            stopRequested = false                // a fresh turn is never a stopped one
            myGen = ++activeGeneration
            admissionRevision++                  // consume the admission token: a re-used one is stale
            generationPhase = GenerationPhase.LOADING_PROMPT
            isThinking = false
            lastHitTokenCap = false
            _messages += ChatMessage(Role.USER, trimmed, documents)
            afterUser = _messages.toList()
            // History is computed BEFORE the placeholder is appended so the empty assistant turn isn't
            // included in the prompt. Passed STRUCTURED so the engine formats with the model's own chat
            // template (early-stop + higher quality). Trimmed to the engine's REAL loaded n_ctx (often
            // 512–2048 on phones), not a hardcoded 4096 that would overflow the native window (Q-167).
            // Attached documents are composed in (engineText) BEFORE windowing so the budget counts them.
            val budgetCtx = ConversationContext(
                systemPrompt = systemPrompt,
                contextTokens = context.contextTokens,
                reservedForResponse = context.reservedForResponse,
            )
            history = budgetCtx.windowedHistory(
                _messages.map { if (it.documents.isEmpty()) it else it.copy(text = it.engineText, documents = emptyList()) },
                engine.loadedContextTokens,
            )
            placeholderIndex = _messages.size
            val placeholder = ChatMessage(Role.ASSISTANT, "")
            _messages += placeholder
            inFlightAssistantId = placeholder.id
            afterPlaceholder = _messages.toList()
        }
        publishPhase(myGen, GenerationPhase.LOADING_PROMPT)
        publish(myGen, afterUser)
        publish(myGen, afterPlaceholder)
        var cancellationObserved = false
        var completionFailure: Exception? = null
        fun ownsGeneration(): Boolean = isRevisionCurrent(myGen) && (admission?.isCurrent?.invoke() != false)
        fun mayStartCompletion(): Boolean = ownsGeneration() && synchronized(lock) {
            if (myGen != activeGeneration || stopRequested) false
            else {
                cancellationObserved = cancellationObserved || isCancelled()
                !cancellationObserved
            }
        }
        try {
            onAdmitted?.invoke() // May persist index metadata; lifecycle/reset never waits on this I/O.
            val sb = StringBuilder()
            val thinkingSb = StringBuilder()
            val activeThinkingMode = if (engine.chatGrammar() != null) ThinkingMode.OFF else engine.thinkingMode()
            val startsInsideThinking = activeThinkingMode.allowsThinking &&
                engine.chatPromptStartsInsideThinking(systemPrompt, history)
            val splitter = if (activeThinkingMode.allowsThinking) {
                ThinkingSplitter(startsInsideThinking = startsInsideThinking)
            } else null
            var tokenCount = 0
            var hitDegeneration = false
            // Whether the engine invoked onToken AT ALL. The return value is the fallback only for a
            // ZERO-callback engine: an empty ("") or whitespace piece still means the engine streamed,
            // so its text settles (and a blank stream settles to the empty-reply notice, exactly as
            // iOS, where the stream is the only channel). Testing `sb.isNotEmpty()` instead would let
            // a non-streaming return overwrite an empty emission — the reviewed P2.
            var sawEmission = false
            // Pace transcript writes to display frames (~30 Hz): every write copies the list, re-parses
            // the reply's Markdown and hops to the main thread — at phone token rates that, not the
            // engine, is the jank. First piece always lands; the settle write below always lands.
            val flushGate = StreamFlushGate()
            // Stream into the placeholder so the reply appears token-by-token instead of the UI sitting
            // blank for the whole (multi-second) generation. Mirrors iOS `ChatModel`.
            val reply = try {
            if (!mayStartCompletion()) "" else engine.completeChatOwned(systemPrompt, history, ::mayStartCompletion) { piece ->
                sawEmission = true               // count the callback, not the text
                if (hitDegeneration || stopRequested) return@completeChatOwned
                // A stale send may neither append to nor cancel a newer generation.
                if (!ownsGeneration()) return@completeChatOwned
                var beganWriting = false
                var thinkingTransition: Boolean? = null
                var cancelDegeneration = false
                var cancelExternal = false
                val toFlush = synchronized(lock) {
                    // The Stop decision and buffer acceptance share one lock: every accepted piece
                    // belongs before Stop, including pieces not yet flushed to the visible transcript.
                    if (myGen != activeGeneration || stopRequested || hitDegeneration) return@synchronized null
                    if (cancellationObserved || isCancelled()) {
                        cancelExternal = !cancellationObserved
                        cancellationObserved = true
                        return@synchronized null
                    }
                    tokenCount += 1
                    beganWriting = tokenCount == 1
                    // Check BEFORE appending: exclude the piece crossing the degeneration checkpoint.
                    if (tokenCount % 32 == 0) {
                        val degenSample = if (sb.isEmpty()) thinkingSb.toString() else sb.toString()
                        if (DegenerationGuard.looksDegenerate(degenSample)) {
                            hitDegeneration = true
                            cancelDegeneration = true
                            return@synchronized null
                        }
                    }
                    if (splitter != null) {
                        val delta = splitter.feed(piece)
                        if (delta.thinking.isNotEmpty()) {
                            thinkingSb.append(delta.thinking)
                            if (sb.isEmpty() && !isThinking) thinkingTransition = true
                        }
                        if (delta.answer.isNotEmpty()) {
                            sb.append(delta.answer)
                            if (isThinking) thinkingTransition = false
                        }
                    } else {
                        sb.append(piece)
                    }
                    if (flushGate.shouldFlush()) sb.toString() else null
                }
                if (beganWriting) publishPhase(myGen, GenerationPhase.WRITING)
                thinkingTransition?.let { publishThinking(myGen, it) }
                if (cancelDegeneration || cancelExternal) engine.requestCancel()
                if (RoleSeat.checkerModelId == null) toFlush?.let { text ->
                    writeAssistant(myGen, placeholderIndex, OutputCheck.shape(text, OutputKind.REPLY).text)
                }
            }
            } catch (t: Exception) {
                if (!isRevisionCurrent(myGen)) {
                    if (t is java.util.concurrent.CancellationException) throw t
                    return ""                    // stale A: no writes, no B state changes
                }
                // Decide cancellation/error versus explicit Stop at the final transcript commit.
                completionFailure = t
                ""                                // Settle or propagate after the locked decision below.
            }
            // Settle on what the user actually saw: the streamed pieces. The engine's return value is
            // only the NON-STREAMING fallback for an unstopped turn, never a replacement
            // for an empty/blank emission (emitted A + return B settles A, as iOS does by
            // construction). Duplicate-paragraph runs are collapsed here either way.
            val (rawAnswer, settledThinking) = if (splitter != null) {
                if (sawEmission) {
                    val tail = splitter.finish()
                    if (tail.thinking.isNotEmpty()) thinkingSb.append(tail.thinking)
                    if (tail.answer.isNotEmpty()) sb.append(tail.answer)
                } else {
                    val d1 = splitter.feed(reply)
                    val d2 = splitter.finish()
                    thinkingSb.append(d1.thinking).append(d2.thinking)
                    sb.append(d1.answer).append(d2.answer)
                }
                val visibleThinking = if (activeThinkingMode == ThinkingMode.SHOW && thinkingSb.isNotEmpty()) {
                    thinkingSb.toString()
                } else null
                sb.toString() to visibleThinking
            } else {
                (if (sawEmission) sb.toString() else reply) to null
            }
            val settled = DegenerationGuard.collapseRepeatedParagraphs(rawAnswer)
            // Q-588: never leave a silently EMPTY assistant bubble — an engine that produced zero tokens gets
            // an honest notice, mirroring iOS ChatModel. An explicit Stop retains ownership only to
            // settle the accepted buffer; it must not create a notice.
            // Navigation supersedes ownership, so the atomic settlement drops stale writes.
            val stillActive = ownsGeneration()
            // Engine calls may block: read the cap outside the transcript lock, then decide and
            // commit the final text under the same lock as Stop so a late Stop suppresses notices.
            val capStatus = if (stillActive && completionFailure == null && mayStartCompletion()) {
                engine.chatCapStatus()
            } else ChatCapStatus.UNKNOWN
            // Only a positively observed budget stop offers Continue. Stop, cancellation and
            // degeneration suppress it even if the engine returned HIT before they were observed.
            var failureToThrow: Exception? = null
            val (finalText, finalSnapshot) = synchronized(lock) {
                val ownsRevision = myGen == activeGeneration
                val current = stillActive && ownsRevision
                val stopped = ownsRevision && stopRequested
                val cancelled = ownsRevision && !stopped &&
                    (completionFailure is java.util.concurrent.CancellationException || cancellationObserved || isCancelled())
                if (cancelled) {
                    failureToThrow = completionFailure as? java.util.concurrent.CancellationException
                        ?: java.util.concurrent.CancellationException("Chat generation was cancelled")
                    val pending = inFlightAssistantId
                    val index = if (pending == null) -1 else _messages.indexOfFirst { it.id == pending }
                    inFlightAssistantId = null
                    lastHitTokenCap = false
                    val snapshot = if (index >= 0 && _messages[index].role == Role.ASSISTANT) {
                        _messages.removeAt(index)
                        transcriptRevision++
                        _messages.toList()
                    } else null
                    return@synchronized "" to snapshot
                }
                if (!stopped && completionFailure != null) {
                    if (ownsRevision || completionFailure is java.util.concurrent.CancellationException) failureToThrow = completionFailure
                    val pending = inFlightAssistantId
                    val index = if (pending == null) -1 else _messages.indexOfFirst { it.id == pending }
                    if (index >= 0 && _messages[index].role == Role.ASSISTANT && _messages[index].text.isBlank()) {
                        _messages.removeAt(index)
                        transcriptRevision++
                        if (myGen == activeGeneration) inFlightAssistantId = null
                        return@synchronized "" to _messages.toList()
                    }
                    return@synchronized "" to null
                }
                val acceptedText = if (stopped && !sawEmission) "" else settled
                val acceptedThinking = if (stopped && !sawEmission) null else settledThinking
                val (checked, checkedThinking) = OutputCheck.finishChatReply(acceptedText, acceptedThinking)
                val text = if (checked.text.isBlank() && checkedThinking == null && current && !stopped) {
                    // Locale-aware notice (ru/ko/ja/zh); default EN for tests / unknown locales.
                    ChatUserFacing.emptyReply(java.util.Locale.getDefault().language)
                } else checked.text
                var snapshot: List<ChatMessage>? = null
                if (current) {
                    lastHitTokenCap = capStatus == ChatCapStatus.HIT && !hitDegeneration && !stopped && !checked.held
                    val assistant = _messages.getOrNull(placeholderIndex)
                    if (assistant != null && (assistant.text != text || assistant.thinking != checkedThinking)) {
                        _messages[placeholderIndex] = assistant.copy(text = text, thinking = checkedThinking,
                            thinkingReviewed = checkedThinking != null)
                        transcriptRevision++
                        snapshot = _messages.toList()
                    }
                }
                // Normal settle: this turn is now a finished answer. Navigation already removed
                // its message, so a superseded send changes no ownership or transcript state.
                if (myGen == activeGeneration) inFlightAssistantId = null
                text to snapshot
            }
            finalSnapshot?.let { publish(myGen, it) }
            failureToThrow?.let { throw it }
            return finalText
        } finally {
            val finished = synchronized(lock) {
                // Only this generation may release its busy/Stop state. A superseded send must not
                // clear a newer turn's Stop, nor invalidate this turn's already queued final UI event.
                if (activeGeneration == myGen) {
                    isGenerating = false
                    stopRequested = false
                    true
                } else false
            }
            if (finished) {
                publishThinking(myGen, false)
                publishPhase(myGen, GenerationPhase.IDLE)
            }
        }
    }

    /**
     * Extend the previous reply after a token-cap stop. Sends a short "continue" user turn so the
     * model picks up mid-thought. No-op when [lastHitTokenCap] is false (nothing was truncated).
     */
    fun continueLast(): String {
        if (!lastHitTokenCap || isGenerating) return ""
        return send(ChatUserFacing.continueCue(java.util.Locale.getDefault().language))
    }

    /** Write the assistant placeholder iff this generation is still the active one and the slot is still
     *  in range — under [lock] so a concurrent [reset]/[restore] can't shrink the list between the check
     *  and the write. A superseded generation (or a cleared slot) drops the write silently. */
    private fun writeAssistant(gen: Long, index: Int, textValue: String) {
        val snapshot = synchronized(lock) {
            if (gen != activeGeneration || index >= _messages.size) return@synchronized null
            // copy() (not a fresh ChatMessage) so the row keeps its stable [ChatMessage.id] across
            // every streamed token — the UI list key stays put instead of churning per token.
            val current = _messages[index]
            if (current.text == textValue) return@synchronized null   // no content change → no dirtying
            _messages[index] = current.copy(text = textValue)
            transcriptRevision++
            _messages.toList()
        }
        if (snapshot != null) publish(gen, snapshot)
    }

    /**
     * Messages that belong to SETTLED turns — the only transcript a caller may persist. While a
     * reply streams, its assistant message is excluded; an explicit Stop makes the accepted partial
     * persistable immediately (ownership is retained only to settle its text). Twin of Swift
     * `ChatModel.completedMessages`.
     */
    fun completedMessages(): List<ChatMessage> = synchronized(lock) {
        val pending = inFlightAssistantId
        if (pending == null || stopRequested) _messages.toList() else _messages.filterNot { it.id == pending }
    }

    /**
     * Atomic persistence snapshot: the completed transcript AND the text revision it reflects.
     * Reading them separately would let an in-place settle slip between the two reads and record a
     * revision newer than the saved text — a count-only check would then never save the corrected
     * text. Twin of Swift `ChatModel.persistSnapshot`.
     */
    fun persistSnapshot(): Pair<List<ChatMessage>, Long> = synchronized(lock) {
        val pending = inFlightAssistantId
        val snapshot = if (pending == null || stopRequested) _messages.toList()
        else _messages.filterNot { it.id == pending }
        snapshot to transcriptRevision
    }

    /**
     * Persistence-safe abandonment: only acts when the model still owns an unsettled turn, so a
     * plain [ConversationCoordinator.persist] between turns does not churn the generation revision
     * (which would invalidate a concurrently prepared admission). Twin of Swift
     * `ChatModel.abandonInFlightTurn` called from `ConversationCoordinator.persist`.
     */
    fun discardUnsettledTurn() {
        val owned = synchronized(lock) { !stopRequested && (isGenerating || inFlightAssistantId != null) }
        if (owned) invalidatePreparedTurns()
    }

    /**
     * Stop the in-flight reply where it is: mark the active send stopped so it drops every later
     * piece, ask the engine to interrupt its decode now, and reject queued admissions for BOTH an
     * active and an idle Stop. Transcript ownership is NOT revoked: the send settles the text it
     * accepted before the Stop exactly once and its finally closes ownership. Repeated Stop is a
     * no-op (one cancellation); an idle Stop only rejects queued admissions.
     *
     * Nothing assumes a cancellation latency. An engine may ignore `requestCancel`; the turn then
     * stays busy (a concurrent send is a no-op) until the engine actually returns. Twin of iOS
     * `ChatModel.stopGenerating`.
     */
    fun stopGenerating() {
        val active: Boolean
        synchronized(lock) {
            admissionRevision++                // every Stop rejects older queued admissions
            if (stopRequested) return           // repeated Stop: one cancellation, one settle
            active = isGenerating
            // Ownership stays with the running send: its settle must still write the text accepted
            // BEFORE this Stop exactly once. An engine may ignore requestCancel and return much
            // later; the turn stays busy (a concurrent send is a no-op) until it actually returns.
            if (active) stopRequested = true
        }
        if (active) engine.requestCancel()
    }

    /**
     * Lifecycle invalidation — new chat, open another conversation, delete, clear, Back, or a model
     * switch. Supersedes the running send AND removes the unsettled assistant message, so a reply the
     * user navigated away from is neither shown as an answer nor persisted later. Always bumps the
     * generation id so a prepared-but-unstarted turn cannot begin.
     */
    fun invalidatePreparedTurns() {
        val revision: Long
        val cancel: Boolean
        val snapshot: List<ChatMessage>?
        synchronized(lock) {
            revision = ++activeGeneration
            admissionRevision++                 // navigation also rejects queued admissions
            cancel = isGenerating
            isGenerating = false
            stopRequested = false               // navigation wins over a pending Stop settle
            val pending = inFlightAssistantId
            inFlightAssistantId = null
            // A stopped send still owns its placeholder id (ownership is retained for the settle), so
            // removing the pending id removes the accepted partial too. The late settle then finds a
            // superseded generation and writes nothing.
            val index = if (pending == null) -1 else _messages.indexOfFirst { it.id == pending }
            if (index >= 0) {
                _messages.removeAt(index)
                transcriptRevision++            // also replace an already-persisted stopped partial
            }
            snapshot = if (index >= 0) _messages.toList() else null
        }
        if (cancel) engine.requestCancel()
        publishThinking(revision, false)
        publishPhase(revision, GenerationPhase.IDLE)
        snapshot?.let { publish(revision, it) }
    }

    /** Clear the conversation. First stops any in-flight generation so a zombie send can't write into the
     *  now-empty transcript (out of bounds) or resurrect a stale reply. */
    fun reset() {
        val revision: Long
        val cancel: Boolean
        synchronized(lock) { revision = ++activeGeneration; admissionRevision++; cancel = isGenerating; isGenerating = false; stopRequested = false; lastHitTokenCap = false; inFlightAssistantId = null; _messages.clear() }
        if (cancel) engine.requestCancel()
        publishThinking(revision, false)
        publishPhase(revision, GenerationPhase.IDLE)
        publish(revision, emptyList())
    }

    /** Replace the transcript with a previously persisted conversation (see [ConversationStore]),
     *  so a chat picks up exactly where it left off after a relaunch. First stops any in-flight
     *  generation so tokens from the OUTGOING conversation can't bleed into the one being restored
     *  (the conversation-switch corruption — Q-004/Q-168). */
    fun restore(saved: List<ChatMessage>) {
        val revision: Long
        val cancel: Boolean
        synchronized(lock) {
            revision = ++activeGeneration; admissionRevision++; cancel = isGenerating; isGenerating = false
            stopRequested = false; lastHitTokenCap = false
            inFlightAssistantId = null
            _messages.clear()
            _messages.addAll(saved)
        }
        if (cancel) engine.requestCancel()
        publishThinking(revision, false)
        publishPhase(revision, GenerationPhase.IDLE)
        publish(revision, saved.toList())
    }
}
