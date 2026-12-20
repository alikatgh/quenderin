import Foundation
import Combine

/// A document the user attached to a chat message — name for display, extracted text for the
/// model. Extraction happens AT ATTACH TIME (strict UTF-8, size-capped) so what the model sees
/// is fixed when the message is sent, even if the file changes later. Twin of Kotlin
/// `AttachedDocument` (Milestone 1, roadmap Stage 2 "documents in chat").
public struct AttachedDocument: Sendable, Equatable, Codable {
    public let name: String
    public let text: String

    public init(name: String, text: String) {
        self.name = name
        self.text = text
    }
}

public struct ChatMessage: Sendable, Identifiable, Equatable {
    public enum Role: String, Sendable { case user, assistant }
    public let id: UUID
    public let role: Role
    public var text: String
    /// Documents attached to this (user) message. The transcript shows chips + the typed text;
    /// `engineText` is what the model gets.
    public var documents: [AttachedDocument]
    /// Optional reasoning chain extracted from `<think>…</think>` when Thinking is set to `.show`.
    /// Nil for user messages, `.off`, `.hide`, and older saved transcripts.
    public var thinking: String?
    var thinkingReviewed = false

    public init(id: UUID = UUID(), role: Role, text: String, documents: [AttachedDocument] = [], thinking: String? = nil) {
        self.id = id
        self.role = role
        self.text = text
        self.documents = documents
        self.thinking = thinking
    }

    /// The text the ENGINE sees: attached documents first (clearly labeled), then the typed
    /// message. Kept out of `text` so bubbles/persistence previews stay readable, but composed
    /// into every windowed history pass — follow-up questions still have the document in context.
    ///
    /// The frame must ASSERT the text is readable: chat-tuned small models are trained to say
    /// "I can't open attachments", and a bare label + a low-content question ("?") reliably
    /// triggers that refusal even with the document right there in context (live find, 0.2.0(4):
    /// attach a PDF, send "?" → "I can't view or process attached files"). An explicit
    /// capability statement + end markers defeat the reflex, and an empty/punctuation-only
    /// question falls back to a concrete task so the model always has something to do.
    public var engineText: String {
        guard !documents.isEmpty else { return text }
        let docs = documents.map { doc in
            "The user attached the file \"\(doc.name)\". Its full extracted text is included "
            + "between the markers below — you can read it directly; use it to answer.\n"
            + "--- BEGIN \"\(doc.name)\" ---\n\(doc.text)\n--- END \"\(doc.name)\" ---"
        }.joined(separator: "\n\n")
        let ask = text.trimmingCharacters(in: .whitespacesAndNewlines)
        let hasRealAsk = ask.contains(where: { $0.isLetter || $0.isNumber })
        let question = hasRealAsk ? text : "Briefly summarize the attached file."
        return "\(docs)\n\n\(question)"
    }
}

public extension ChatMessage {
    /// True when this is an assistant message whose text trips `SafetyBlocklist` — the chat UI
    /// surfaces a non-blocking warning (`SupportContact.flaggedOutputNotice`) rather than
    /// suppressing it, the on-device "minimize risk" safeguard for the Generative-AI policies.
    /// User messages are never flagged. Kept in parity with Android `ChatMessage.isFlagged`.
    var isFlagged: Bool { role == .assistant && SafetyBlocklist.isBlocked(text) }
}

/// Where generation is in its lifecycle — drives honest UI during long prefill.
public enum GenerationPhase: String, Sendable, Equatable {
    case idle
    /// Engine is processing the prompt (no tokens yet) — can take seconds on phones.
    case loadingPrompt
    /// First token has arrived; the reply is streaming.
    case writing
}

/// Composer lifetime follows the conversation owner, including view removal during a manual handoff.
@MainActor
public final class ChatComposerState: ObservableObject {
    @Published public var draft = ""
    @Published public var pendingDocuments: [AttachedDocument] = []
    @Published public var attachmentNotice: String?
    public init() {}
    struct Snapshot {
        var draft = ""
        var documents: [AttachedDocument] = []
        var notice: String?
        var isEmpty: Bool { draft.isEmpty && documents.isEmpty && notice == nil }
    }
    func snapshot() -> Snapshot { Snapshot(draft: draft, documents: pendingDocuments, notice: attachmentNotice) }
    func restore(_ snapshot: Snapshot) {
        draft = snapshot.draft; pendingDocuments = snapshot.documents; attachmentNotice = snapshot.notice
    }
}

/// Resolved chat request (system prompt with active named guidance, budget-windowed history, and
/// effective generation options) shared between preparation and generation so both evaluate the
/// exact same request for any candidate model and context window.
public struct ChatPreparedRequest: Sendable, Equatable {
    public let system: String
    public let history: [ChatMessage]
    public let options: GenerationOptions

    public init(system: String, history: [ChatMessage], options: GenerationOptions) {
        self.system = system
        self.history = history
        self.options = options
    }
}

/// A generation-independent guard and ephemeral pending history. No content enters performance storage.
public struct ChatPreparationContext: Sendable {
    public let history: [ChatMessage]
    public let options: GenerationOptions?
    public let resolveOptionsForModel: (@Sendable (ModelEntry?) -> GenerationOptions)?
    public let resolveRequestForModel: (@MainActor @Sendable (ModelEntry?, Int?) -> ChatPreparedRequest)?
    public let isCurrent: @MainActor @Sendable () -> Bool
    public init(
        history: [ChatMessage] = [],
        options: GenerationOptions? = nil,
        resolveOptionsForModel: (@Sendable (ModelEntry?) -> GenerationOptions)? = nil,
        resolveRequestForModel: (@MainActor @Sendable (ModelEntry?, Int?) -> ChatPreparedRequest)? = nil,
        isCurrent: @escaping @MainActor @Sendable () -> Bool
    ) {
        self.history = history
        self.options = options
        self.resolveOptionsForModel = resolveOptionsForModel
        self.resolveRequestForModel = resolveRequestForModel
        self.isCurrent = isCurrent
    }

    /// Resolves effective generation options (thinking mode, JSON grammar, tier budget) for `model`,
    /// guaranteeing preparation evaluates the same configuration that generation will execute.
    public func options(for model: ModelEntry?) -> GenerationOptions? {
        resolveOptionsForModel?(model) ?? options
    }
}

/// Drives a chat conversation against any `InferenceEngine`, appending tokens to
/// the in-flight assistant message as they stream in. Runs on the mock engine
/// today; swaps to `LlamaEngine` with no change.
@MainActor
public final class ChatModel: ObservableObject {
    public let composer = ChatComposerState()
    /// false=new/guided-only; true=accepted ordinary inference; nil=legacy history with unknown provenance.
    public private(set) var hasOrdinaryInference: Bool? = false
    @Published public private(set) var messages: [ChatMessage] = []
    @Published public private(set) var isGenerating = false
    /// Prefill vs decode — UI shows "Loading prompt…" until the first token, then "Writing…".
    @Published public private(set) var generationPhase: GenerationPhase = .idle
    /// True while a reasoning model (including Muse Glimmer 1.5 `to=self`) is streaming private
    /// thought tokens before the visible answer starts. Drives the live "Thinking · Ns" indicator.
    @Published public private(set) var isThinking = false
    /// True when the engine positively observed a token-budget stop (not Stop, not EOG).
    /// The chat UI surfaces a "Continue" chip so a mid-sentence cut is recoverable
    /// (KNOWN_FAILURE_MODES). Cleared on the next send / reset / restore.
    @Published public private(set) var lastHitTokenCap = false

    /// Set by `stopGenerating()`; checked per token so a stop lands within one token.
    private var stopRequested = false
    private var conversationRevision: UInt64 = 0

    /// The assistant message owned by the send that is still streaming, or nil when the transcript
    /// has no unsettled turn. While it is set, `completedMessages` excludes it and
    /// `abandonInFlightTurn` removes it, so a partial reply the user navigated away from is never
    /// persisted as a finished turn. Cleared by a normal settle, by `reset`/`restore`, and by
    /// abandonment. An explicit Stop keeps it (the partial becomes the user's answer).
    private var inFlightAssistantID: UUID?

    /// True once the user explicitly stopped the current reply. An explicitly stopped partial is a
    /// finished answer: it stays in the transcript and is persistable even while the stream unwinds.
    public var didRequestStop: Bool { stopRequested }

    /// Monotonic count of transcript edits and removals (not appends). The
    /// coordinator saves again when a settle changed the text without changing the message count.
    public private(set) var transcriptRevision: UInt64 = 0

    /// Stop the current reply where it is — the streamed partial stays in the transcript
    /// (stopping is a decision about YOUR time, not a failure; no error styling), and it remains
    /// persistable: `completedMessages` includes it once `stopRequested` is set.
    ///
    /// Transcript ownership is retained until the send settles the text accepted BEFORE the Stop
    /// exactly once; a concurrent `send` is a no-op meanwhile. An engine may ignore
    /// `requestCancel` — nothing here promises a cancellation latency, and the turn stays busy
    /// until the engine actually returns.
    public func stopGenerating() {
        conversationRevision &+= 1   // active AND idle: reject queued/prepared admissions
        guard isGenerating, !stopRequested else { return }
        stopRequested = true
        engine.requestCancel()
    }

    /// Messages that belong to SETTLED turns — the only transcript a caller may persist. While a
    /// reply streams, its assistant message is excluded; an explicit Stop makes the accepted partial
    /// persistable immediately (ownership is retained only to settle its text). Twin of Kotlin
    /// `ChatModel.completedMessages`.
    public func completedMessages() -> [ChatMessage] {
        guard let pending = inFlightAssistantID, !stopRequested else { return messages }
        return messages.filter { $0.id != pending }
    }

    /// Atomic persistence snapshot: the completed transcript AND the text revision it reflects.
    /// Reading them separately could record a revision newer than the saved text, so a count-only
    /// check would never save the corrected text. Twin of Kotlin `ChatModel.persistSnapshot`.
    public func persistSnapshot() -> ([ChatMessage], UInt64) {
        (completedMessages(), transcriptRevision)
    }

    /// Abandon the unsettled turn (Back, new chat, open another conversation): stop the decode and
    /// REMOVE the partial assistant message, so it is neither shown as an answer nor persisted later
    /// when the stream settles. Explicit Stop is different — `stopGenerating` keeps the partial.
    /// Twin of Kotlin `ChatModel.invalidatePreparedTurns`.
    public func abandonInFlightTurn() {
        stopRequested = true          // also invalidates a prepared-but-unstarted turn
        engine.requestCancel()
        guard let pending = inFlightAssistantID else { return }
        inFlightAssistantID = nil
        if let index = messages.firstIndex(where: { $0.id == pending }) {
            messages.remove(at: index)
            transcriptRevision &+= 1   // replace an interim durable Stop partial on navigation
        }
    }

    /// Extend the previous reply after a token-cap stop. Sends a short continue cue so the model
    /// picks up mid-thought. No-op when `lastHitTokenCap` is false.
    ///
    /// - Parameter model: the model that produced the reply being continued — forwarded to
    ///   `send()` so the continuation uses the SAME tier (system prompt + token budget) as the
    ///   turn it's extending, instead of `send()`'s `model: nil` default (which resolves to
    ///   `.small` regardless of what actually generated the original reply).
    public func continueLast(
        options: GenerationOptions = .init(),
        model: ModelEntry? = nil,
        thinkingMode: ThinkingMode? = nil,
        replyAsJSON: Bool = false
    ) async {
        guard lastHitTokenCap, !isGenerating else { return }
        await send(
            ChatUserFacing.continueCue(),
            options: options,
            model: model,
            thinkingMode: thinkingMode,
            replyAsJSON: replyAsJSON
        )
    }

    @Published public private(set) var automaticSelectionStatus: String?
    @Published public private(set) var preparationError: String?
    private let admitTurn: (@MainActor () throws -> Void)?
    private let prepareFirstTurn: (@MainActor (String, ModelEntry?, ChatPreparationContext) async throws -> (ModelEntry?, String?))?
    var prepareRestoredModel: (@MainActor (ModelEntry?, ChatPreparationContext) async throws -> ModelEntry?)?
    var didAcceptModel: (@MainActor (ModelEntry?, Bool) -> Void)?
    var didRecordGuidedTurn: (@MainActor () -> Void)?
    private let engine: InferenceEngine
    private let context: ConversationContext
    /// Shared by every chat unless a test supplies its own registry.
    public var writers = ConversationWriter.shared
    /// When set, only one live reply may write this conversation.
    public var conversationKey: String?
    public let guidance = GuidanceNotebook()

    public init(engine: InferenceEngine, context: ConversationContext = .init(),
                admitTurn: (@MainActor () throws -> Void)? = nil,
                prepareFirstTurn: (@MainActor (String, ModelEntry?, ChatPreparationContext) async throws -> (ModelEntry?, String?))? = nil) {
        self.admitTurn = admitTurn
        self.prepareFirstTurn = prepareFirstTurn
        self.engine = engine
        self.context = context
    }

    /// Record a user turn + a fixed assistant reply without calling the model. Used when chat
    /// detects a computer task (`ActionIntent`) so the user gets education + a handoff button
    /// instead of a generated "I cannot fulfill that request" wall.
    public func recordGuidedTurn(userText: String, documents: [AttachedDocument] = [],
                                 assistantText: String) {
        let trimmed = userText.trimmingCharacters(in: .whitespacesAndNewlines)
        guard !trimmed.isEmpty || !documents.isEmpty, !isGenerating else { return }
        messages.append(ChatMessage(role: .user, text: trimmed, documents: documents))
        messages.append(ChatMessage(role: .assistant, text: assistantText))
        didRecordGuidedTurn?()
    }

    /// Send a prompt and stream the reply. No-ops on empty input (unless documents are
    /// attached — "summarize this file" with no extra words is a legitimate send) or while a
    /// previous generation is still running.
    ///
    /// - Parameter model: when set, applies [ChatTier] maxTokens + system-prompt suffix for that
    ///   model's size class (1B stays short; 7B+ gets full budget).
    public func send(
        _ prompt: String,
        documents: [AttachedDocument] = [],
        options: GenerationOptions? = nil,
        model: ModelEntry? = nil,
        thinkingMode: ThinkingMode? = nil,
        replyAsJSON: Bool = false,
        onAccepted: (() -> Void)? = nil
    ) async {
        let trimmed = prompt.trimmingCharacters(in: .whitespacesAndNewlines)
        guard !trimmed.isEmpty || !documents.isEmpty, !isGenerating else { return }

        let writerPermit: WriterPermit?
        if let key = conversationKey?.trimmingCharacters(in: .whitespacesAndNewlines), !key.isEmpty {
            switch writers.claim(conversationId: key, writerId: UUID().uuidString,
                                 nowMs: Int64(Date().timeIntervalSince1970 * 1000), ttlMs: 120_000) {
            case .granted(let permit):
                writerPermit = permit
            case .busy(_, let message):
                preparationError = message
                return
            }
        } else {
            writerPermit = nil
        }
        defer {
            if let writerPermit {
                _ = writers.release(writerPermit, nowMs: Int64(Date().timeIntervalSince1970 * 1000))
            }
        }

        isGenerating = true
        generationPhase = .loadingPrompt
        isThinking = false
        stopRequested = false
        defer {
            isGenerating = false
            generationPhase = .idle
            isThinking = false
        }

        let turnRevision = conversationRevision
        preparationError = nil
        var selectedModel = model
        let pendingHistory = (messages + [ChatMessage(role: .user, text: trimmed, documents: documents)]).map { message in
            guard !message.documents.isEmpty else { return message }
            return ChatMessage(id: message.id, role: message.role, text: message.engineText)
        }
        let resolveForModel: @Sendable (ModelEntry?) -> GenerationOptions = { candidate in
            Self.resolveGenerationOptions(
                base: options,
                model: candidate,
                thinkingMode: thinkingMode,
                replyAsJSON: replyAsJSON
            )
        }
        let resolveRequestForModel: @MainActor @Sendable (ModelEntry?, Int?) -> ChatPreparedRequest = { [guidance, context] candidate, contextTokensOverride in
            let tier = ChatTier.of(model: candidate)
            let resolvedOptions = resolveForModel(candidate)
            let systemPrompt = NamedGuidance.append(
                tier.systemPrompt,
                rendered: guidance.render(modelLabel: candidate?.label ?? "")
            )
            let budgetContext = ConversationContext(
                systemPrompt: systemPrompt,
                contextTokens: context.contextTokens,
                reservedForResponse: context.reservedForResponse
            )
            let windowed = budgetContext.windowedHistory(pendingHistory, contextTokensOverride: contextTokensOverride)
            return ChatPreparedRequest(system: systemPrompt, history: windowed, options: resolvedOptions)
        }
        let preparedOptions = resolveForModel(selectedModel)
        let preparation = ChatPreparationContext(
            history: pendingHistory,
            options: preparedOptions,
            resolveOptionsForModel: resolveForModel,
            resolveRequestForModel: resolveRequestForModel
        ) { self.conversationRevision == turnRevision && !self.stopRequested }
        var automaticSelected = false
        do {
            try admitTurn?()
            if !messages.isEmpty, let prepareRestoredModel {
                selectedModel = try await prepareRestoredModel(model, preparation)
                if let selectedModel { automaticSelectionStatus = "\(selectedModel.label) · selected local model" }
            }
            if hasOrdinaryInference == false, let prepareFirstTurn {
                let prepared = try await prepareFirstTurn(ChatMessage(role: .user, text: trimmed, documents: documents).engineText, selectedModel, preparation)
                selectedModel = prepared.0
                automaticSelectionStatus = prepared.1
                automaticSelected = prepared.1 != nil
            }
            guard preparation.isCurrent(), !Task.isCancelled else { return }
        } catch {
            guard conversationRevision == turnRevision else { return }
            preparationError = error is CancellationError
                ? "Model selection changed. Your message and attachments are kept; send again when ready."
                : "The selected model is unavailable. Your message and attachments are kept. " + OnboardingModel.describe(error)
            return
        }

        // The engine's REAL loaded `n_ctx` (often 512–2048 on phones), so the history trim below
        // matches the actual native window instead of the configured 4096 (Q-167 — Android had this,
        // iOS didn't; twin-drift audit). Awaited BEFORE any transcript mutation and only AFTER
        // `isGenerating` is set: every await yields the main actor, and a reentrant send must not
        // slip past the guard (the @MainActor+await journal pattern).
        let realContextTokens = await engine.loadedContextTokens()

        guard !stopRequested, !Task.isCancelled, conversationRevision == turnRevision else { return }
        do { try admitTurn?() }
        catch {
            preparationError = "The local model is still being prepared. Your message and attachments are kept. " + OnboardingModel.describe(error)
            return
        }
        let finalRequest = resolveRequestForModel(selectedModel, realContextTokens)
        var resolvedOptions = finalRequest.options
        resolvedOptions.collectPerformance = true
        let systemPrompt = finalRequest.system
        let windowed = finalRequest.history
        let activeThinkingMode = resolvedOptions.thinkingMode
        var splitter: ThinkingSplitter?
        if activeThinkingMode.allowsThinking {
            let startsInsideThinking = await engine.chatPromptStartsInsideThinking(
                system: systemPrompt, history: windowed, options: resolvedOptions
            )
            splitter = ThinkingSplitter(startsInsideThinking: startsInsideThinking)
        }
        guard preparation.isCurrent(), !Task.isCancelled else { return }
        let stream: AsyncThrowingStream<String, Error>
        do {
            // Starting the stream is the coordinator's atomic admission point.
            stream = try await engine.generateChat(system: systemPrompt, history: windowed, options: resolvedOptions)
        } catch SpecialistCoordinationError.busy {
            guard preparation.isCurrent(), !Task.isCancelled else { return }
            preparationError = "The local model is busy. Your message and attachments are kept. Try again shortly."
            return
        } catch {
            guard preparation.isCurrent(), !Task.isCancelled, !(error is CancellationError) else { return }
            preparationError = "Your message and attachments are kept. " + OnboardingModel.describe(error)
            return
        }
        guard preparation.isCurrent(), !Task.isCancelled else {
            engine.requestCancel()
            let abandon = Task {
                do {
                    for try await _ in stream { break }
                } catch {}
            }
            abandon.cancel()
            await abandon.value
            return
        }
        lastHitTokenCap = false
        hasOrdinaryInference = true
        didAcceptModel?(selectedModel, automaticSelected)
        onAccepted?()
        messages.append(ChatMessage(role: .user, text: trimmed, documents: documents))
        var assistant = ChatMessage(role: .assistant, text: "")
        messages.append(assistant)
        let assistantID = assistant.id   // track by id, NOT a captured index — `messages` can be mutated
        inFlightAssistantID = assistantID

        var tokenCount = 0
        var hitDegeneration = false
        var heldByShape = false
        var thinkingBuffer = ""
        func flushSplitterTail() {
            guard !heldByShape, var activeSplitter = splitter else { return }
            let tail = activeSplitter.finish()
            splitter = activeSplitter
            if !tail.thinking.isEmpty { thinkingBuffer += tail.thinking }
            if !tail.answer.isEmpty { assistant.text += tail.answer }
        }
        func settleReply() async -> Bool {
            guard !heldByShape else { return true }
            flushSplitterTail()
            let text = DegenerationGuard.collapseRepeatedParagraphs(assistant.text)
            let thinking = activeThinkingMode == .show && !thinkingBuffer.isEmpty ? thinkingBuffer : nil
            let checked = await OutputCheck.finishChatReply(text, thinking: thinking)
            guard inFlightAssistantID == assistantID else { return true }
            assistant.text = checked.verdict.text
            assistant.thinking = checked.thinking
            assistant.thinkingReviewed = checked.thinking != nil
            return checked.verdict.held
        }
        // Pace transcript writes to display frames (~30 Hz): every write is a full list diff plus a
        // Markdown re-parse of the reply, and at 80 tok/s that — not the engine — is the stall users
        // see. The first piece always lands; the settle write below always lands (StreamFlushGate).
        var flushGate = StreamFlushGate()
        func discardCancelledAssistant() {
            inFlightAssistantID = nil
            if let index = messages.firstIndex(where: { $0.id == assistantID }) {
                messages.remove(at: index)
                transcriptRevision &+= 1
            }
        }
        do {
            for try await token in stream {
                // Dropping the iterator on break terminates the stream (the engine's
                // onTermination stops decoding), so Stop also stops the compute.
                if stopRequested { break }
                // Degeneration guard: if the tail is verbatim-looping despite the sampler's
                // repetition penalty, stop paying for tokens — the collapse below cleans up.
                tokenCount += 1
                if tokenCount == 1 { generationPhase = .writing }
                if tokenCount % 32 == 0 {
                    let degenSample = assistant.text.isEmpty ? thinkingBuffer : assistant.text
                    if DegenerationGuard.looksDegenerate(degenSample) {
                        hitDegeneration = true
                        break
                    }
                }
                if var activeSplitter = splitter {
                    let delta = activeSplitter.feed(token)
                    splitter = activeSplitter
                    if !delta.thinking.isEmpty {
                        thinkingBuffer += delta.thinking
                        if assistant.text.isEmpty, !isThinking { isThinking = true }
                    }
                    if !delta.answer.isEmpty {
                        assistant.text += delta.answer
                        if isThinking { isThinking = false }
                    }
                } else {
                    assistant.text += token
                }
                // `send` is @MainActor, but every `await` above yields the actor — so `reset()`
                // (clear) or `restore()` (open history) can mutate `messages` mid-stream. Look the
                // message up by id each token: a captured index would crash (out of range) or write
                // to the wrong message. If it's gone, the user moved on — stop streaming into it.
                guard let i = messages.firstIndex(where: { $0.id == assistantID }) else { return }
                // The word list is a full scan. Run it when a frame is due, not on every token,
                // or a short burst spills across frames and the transcript writes once per token.
                guard flushGate.shouldFlush() else { continue }
                let shaped = OutputCheck.shape(assistant.text, kind: .reply)
                if shaped.held {
                    assistant.text = shaped.text
                    heldByShape = true
                }
                let checkerSelected = RoleSeat.shared.hasChecker
                if checkerSelected, !shaped.held { continue }
                if messages[i].text != assistant.text || messages[i].thinking != assistant.thinking {
                    messages[i] = assistant
                    transcriptRevision &+= 1
                }
                if shaped.held { break }
            }
        } catch {
            // A stale A must not write or clear a newer B's ownership.
            guard inFlightAssistantID == assistantID else { return }
            if stopRequested {
                // Explicit Stop: the accepted pre-Stop text is the answer, even when the engine
                // reports cancellation by throwing. Collapse and write it; no warning/notice/cap.
                _ = await settleReply()
                guard inFlightAssistantID == assistantID else { return }
                if let i = messages.firstIndex(where: { $0.id == assistantID }),
                   messages[i].text != assistant.text || messages[i].thinking != assistant.thinking {
                    messages[i] = assistant
                    transcriptRevision &+= 1
                }
                inFlightAssistantID = nil
                return
            }
            if error is CancellationError || Task.isCancelled {
                // External cancellation is not an answer: drop the owned partial and clear its
                // ownership so it can never enter the next turn's history or become durable.
                discardCancelledAssistant()
                return
            }
            assistant.text = "⚠️ " + OnboardingModel.describe(error)
            if let i = messages.firstIndex(where: { $0.id == assistantID }), messages[i].text != assistant.text {
                messages[i] = assistant
                transcriptRevision &+= 1
            }
            inFlightAssistantID = nil   // the error notice is the settled answer for this turn
            return
        }
        guard inFlightAssistantID == assistantID else { return }
        // A continuation-backed stream can finish next() with nil on task cancellation instead
        // of throwing. Explicit Stop still owns and settles its accepted pre-Stop text.
        if Task.isCancelled, !stopRequested {
            discardCancelledAssistant()
            return
        }
        let capStatus = if !stopRequested, !hitDegeneration {
            await engine.chatCapStatus()
        } else {
            ChatCapStatus.unknown
        }
        // Reading engine status yields the actor: navigation can abandon this assistant, or Stop
        // can retain it for settlement. Recheck ownership and suppression after that await.
        guard inFlightAssistantID == assistantID else { return }
        if Task.isCancelled, !stopRequested {
            discardCancelledAssistant()
            return
        }
        // Settle: flush any held-back thinking/tag suffix, collapse exact-duplicate paragraph runs,
        // and never leave a silently EMPTY bubble — an engine that produced zero tokens gets an honest notice.
        let held = await settleReply()
        guard inFlightAssistantID == assistantID else { return }
        if Task.isCancelled, !stopRequested {
            discardCancelledAssistant()
            return
        }
        if !stopRequested, assistant.thinking == nil,
           assistant.text.trimmingCharacters(in: .whitespacesAndNewlines).isEmpty {
            assistant.text = ChatUserFacing.emptyReply()
        }
        lastHitTokenCap = capStatus == .hit && !stopRequested && !hitDegeneration && !held
        if let i = messages.firstIndex(where: { $0.id == assistantID }) {
            if messages[i].text != assistant.text || messages[i].thinking != assistant.thinking {
                messages[i] = assistant
                transcriptRevision &+= 1
            }
            inFlightAssistantID = nil   // normal settle: this turn is a finished answer
        }
    }

    private nonisolated static func resolveGenerationOptions(
        base: GenerationOptions?,
        model: ModelEntry?,
        thinkingMode: ThinkingMode?,
        replyAsJSON: Bool
    ) -> GenerationOptions {
        let tier = ChatTier.of(model: model)
        var resolved = base ?? tier.chatOptions
        if let thinkingMode {
            resolved.thinkingMode = thinkingMode
        }
        let grammarSupported = model.map {
            !ModelRuntimeSupport.isBeam($0) && !ModelRuntimeSupport.isJais($0) && !ModelRuntimeSupport.isMuse($0)
        } ?? true
        if !grammarSupported {
            resolved.gbnfGrammar = nil
        } else if replyAsJSON, resolved.gbnfGrammar == nil {
            resolved.gbnfGrammar = JSONOutputGrammar.anyJSONObject
        }
        if resolved.gbnfGrammar != nil {
            resolved.thinkingMode = .off
        }
        return resolved
    }

    func invalidatePendingPreparation() { conversationRevision &+= 1 }

    /// Clear the conversation.
    public func reset() {
        hasOrdinaryInference = false
        conversationRevision &+= 1
        preparationError = nil; automaticSelectionStatus = nil
        // Q-322: cancel any in-flight decode BEFORE wiping its target array — otherwise the streaming
        // loop keeps appending tokens into a transcript that's just been replaced (cross-chat bleed).
        if isGenerating { engine.requestCancel() }
        lastHitTokenCap = false
        isThinking = false
        inFlightAssistantID = nil
        messages.removeAll()
    }

    /// Replace the transcript with a previously persisted conversation (see `ConversationStore`),
    /// so a chat picks up exactly where it left off after a relaunch.
    public func restore(_ saved: [ChatMessage], hasOrdinaryInference: Bool? = nil) {
        self.hasOrdinaryInference = hasOrdinaryInference
        conversationRevision &+= 1
        preparationError = nil; automaticSelectionStatus = nil
        engine.requestCancel()   // Q-323: same — stop the decode before swapping the transcript out
        lastHitTokenCap = false
        isThinking = false
        inFlightAssistantID = nil
        messages = saved
    }
}
