import Foundation
import os

// The `llama` module is llama.cpp compiled as a C library (via SwiftPM C target
// or a prebuilt llama.xcframework). It is NOT vendored here — see the wiring
// notes below. Until it is linked, `canImport(llama)` is false and this engine
// fails cleanly so the app keeps building against the seam (and can use the mock).
#if canImport(llama)
import llama
#endif

#if canImport(llama)
// Multiple independent engines share llama's process-wide backend registration.
final class SharedLlamaBackend: @unchecked Sendable {
    static let shared = SharedLlamaBackend()
    private let lock = NSLock()
    private var references = 0
    func acquire() { lock.lock(); defer { lock.unlock() }; if references == 0 { llama_backend_init() }; references += 1 }
    func release() { lock.lock(); defer { lock.unlock() }; precondition(references > 0); references -= 1; if references == 0 { llama_backend_free() } }
}
private final class NativeLoadCancellation {
    let cancelled: @Sendable () -> Bool
    init(_ cancelled: @escaping @Sendable () -> Bool) { self.cancelled = cancelled }
}
#endif

/// Generation-scoped cancellation ledger — the fix for the stop→resend race (audit S2). The old
/// single shared Bool had two failure modes, both user-visible: (a) a NEW generation reset the
/// flag before the still-running decode observed it, so a Stop followed quickly by a new prompt
/// let the old decode run to maxTokens (a dead Stop button + burned battery); (b) the old
/// stream's late onTermination re-set the flag and killed the WRONG (new) generation — a
/// spuriously empty reply. Each generation mints an id; cancellation marks ids up to a bound; a
/// new generation can never unmark, and a stale termination can never reach past its own id.
/// Pure + Sendable so the policy unit-tests without llama linked. Mirrors Android
/// `ChatModel.activeGeneration`.
struct GenerationCancelLedger: Sendable, Equatable {
    private(set) var current: UInt64 = 0
    private(set) var cancelledThrough: UInt64 = 0

    /// Start a new generation; returns its id.
    mutating func mint() -> UInt64 { current += 1; return current }
    /// Cancel every generation minted so far — never a future one (user Stop, model switch, unload).
    mutating func cancelAll() { cancelledThrough = current }
    /// Cancel one generation and everything before it (that generation's stream terminated).
    mutating func cancel(upTo gen: UInt64) { cancelledThrough = max(cancelledThrough, gen) }
    func isCancelled(_ gen: UInt64) -> Bool { gen <= cancelledThrough }
}

/// Real on-device inference via **llama.cpp**.
///
/// llama.cpp stays C/C++ — this actor is the *thin Swift adapter* that calls its
/// C API and conforms to ``InferenceEngine``. All the speed (Metal GPU kernels,
/// quantized matmuls) lives in the C++ library; this file only steers it. The
/// same C++ is later driven from Kotlin via JNI on Android — one engine, two
/// thin adapters.
///
/// ## Concurrency model
/// The native handles are `nonisolated(unsafe)` and guarded by `nativeLock`, so a
/// **generation runs OFF the actor's cooperative thread pool** (audit M2) on a
/// background queue, while `nativeLock` still serializes load / unload / generate —
/// a switch can't free the context mid-decode (the same use-after-free guard Android
/// gets from `synchronized`; C1/C2). `cancelState` lets `load()`/`unload()`/an explicit
/// `requestCancel()` interrupt a running generation (audit M3). The async actor methods
/// keep the lock inside synchronous helpers (manual `NSLock` is banned in async contexts).
///
/// > Important: targets the llama.cpp C API circa late-2024/2025. Pin a commit and adjust
/// > signatures if the API has drifted.
public actor LlamaEngine: InferenceEngine {
    /// Keep at least three quarters of small contexts available for the prompt.
    /// Mirrors the native Android prompt clamp.
    static func promptTokenLimit(contextTokens: Int, maxTokens: Int) -> Int {
        let reserve = min(contextTokens / 4, max(256, maxTokens))
        return contextTokens - reserve
    }

    static func promptTokens(_ tokens: [Int32], limit: Int, requiresFullPrompt: Bool) throws -> [Int32] {
        guard tokens.count > limit else { return tokens }
        if requiresFullPrompt {
            throw InferenceError.generationFailed(reason: "The full prompt exceeds the available context.")
        }
        let head = limit / 2
        return Array(tokens.prefix(head)) + Array(tokens.suffix(limit - head))
    }


    /// Perf line per generation (prefill / decode / worst inter-token gap) — docs/INFERENCE_SLO.md.
    /// Read it with `log stream --predicate 'subsystem == "org.quenderin" && category == "inference"'`.
    private static let perfLog = Logger(subsystem: "org.quenderin", category: "inference")

    private var loadedPerformance: (model: ModelEntry, artifact: String, loadMs: Double, environment: String)?
    private let performance: InferencePerformanceCallback?
    private var effectiveProfiles: [InferenceExecutionProfile] = []
    private var loaded: String?
    private var loadedMuse = false
    private var loadedMuseGlimmer = false
    private var loadedJais = false
    private var loadedBeam = false
    private var loadedSpecialist = false
    /// The `n_ctx` the loaded context was actually created with (sized from the device budget in
    /// `loadLocked`), or nil when nothing is loaded. Surfaced via `loadedContextTokens()` so the
    /// chat layer trims history to the REAL native window, not a hardcoded 4096 (Q-167 twin).
    private var loadedNCtx: Int?
    /// Device app-memory budget (GB); `n_ctx` is sized from this + the model's footprint at load so
    /// the KV cache doesn't OOM memory-tight phones (M1 + footprint-aware).
    private let deviceBudgetGB: Double
    /// User's preferred context length choice (applied on the next `load`). Default `.auto` matches
    /// existing device-budget sizing.
    private var preferredContextLength: ContextLengthChoice

    /// Completion reason for the "Continue" affordance. `capState` is a `let` lock so the
    /// nonisolated `runGeneration` can record a reason without touching actor-isolated state.
    private struct CapSnapshot: Sendable {
        var generation: UInt64 = 0
        var status: ChatCapStatus = .unknown
    }
    private let capState = OSAllocatedUnfairLock(initialState: CapSnapshot())

    /// The termination reasons the pinned loop can distinguish.
    enum CapReason: Sendable { case budget, eog, contextExhausted, decodeFailed, cancelled, unavailable }

    static func capStatus(for reason: CapReason) -> ChatCapStatus {
        switch reason {
        case .budget: return .hit
        case .eog: return .notHit
        case .contextExhausted: return .contextExhausted
        case .decodeFailed: return .decodeFailed
        case .cancelled, .unavailable: return .unknown
        }
    }

    /// Reset at every new run/load/unload and invalidate any in-flight run's status write.
    private func resetCapStatus() {
        capState.withLock {
            $0.generation &+= 1
            $0.status = .unknown
        }
    }

    #if canImport(llama)
    nonisolated(unsafe) private var model: OpaquePointer?     // llama_model *
    nonisolated(unsafe) private var context: OpaquePointer?   // llama_context *
    nonisolated(unsafe) private var vocab: OpaquePointer?     // const llama_vocab *
    nonisolated(unsafe) private var contextCancellation: Unmanaged<NativeLoadCancellation>?
    nonisolated(unsafe) private var backendInitialized = false  // llama_backend_init is once-per-process (L1)
    /// The unthrottled (P-core) thread count chosen at load — the governor's baseline for in-flight
    /// thermal re-tuning during generation. Set under `nativeLock`; read at the start of a decode.
    nonisolated(unsafe) private var loadedEnvironmentID = ""
    nonisolated(unsafe) private var loadedBaseThreads = 1
    /// The exact token sequence currently resident in the context's KV cache (prior prompt + reply).
    /// Lets a new chat turn reuse the cache and decode only the new suffix instead of re-prefilling the
    /// whole history (`KVCacheReuse`). Kept in lockstep with the KV by construction; reset on load/unload.
    nonisolated(unsafe) private var cachedTokens: [llama_token] = []
    /// Serializes every native access (load/unload/generate) so freeing can't race a decode (C1/C2).
    private let nativeLock = NSLock()
    /// Generation-scoped cancellation (S2 — see GenerationCancelLedger). A cancel marks every
    /// generation minted SO FAR; a new generation mints a fresh id it alone answers for.
    private let cancelState = OSAllocatedUnfairLock(initialState: GenerationCancelLedger())
    #endif

    public init(deviceBudgetGB: Double = 4.0, performance: InferencePerformanceCallback? = nil, contextLengthChoice: ContextLengthChoice = .auto) {
        self.performance = performance
        self.deviceBudgetGB = deviceBudgetGB
        self.preferredContextLength = contextLengthChoice
    }

    public func loadedModelID() async -> String? { loaded }

    /// The real `n_ctx` of the loaded context — an actor-property read, so it never waits on
    /// `nativeLock` (a decode in flight can't stall the chat layer asking for the window size).
    public func loadedContextTokens() async -> Int? { loadedNCtx }

    public func contextLengthChoice() async -> ContextLengthChoice { preferredContextLength }

    public func setContextLengthChoice(_ choice: ContextLengthChoice) async {
        guard preferredContextLength != choice else { return }
        preferredContextLength = choice
        // Unloaded cached execution profiles reflect the previous context-length choice;
        // drop them while retaining the currently loaded model's live receipt.
        if let loaded {
            effectiveProfiles.removeAll { $0.modelID != loaded }
        } else {
            effectiveProfiles.removeAll()
        }
    }

    public func chatPromptStartsInsideThinking(system: String, history: [ChatMessage], options: GenerationOptions) async -> Bool {
        guard loaded != nil, !loadedSpecialist, !loadedBeam, !loadedMuse, !loadedMuseGlimmer else { return false }
        let effectiveThinking: ThinkingMode = options.gbnfGrammar != nil ? .off : options.thinkingMode
        guard effectiveThinking.allowsThinking else { return false }
        #if canImport(llama)
        guard let parts = buildChatPromptParts(system: system, history: history, thinkingMode: effectiveThinking) else {
            return false
        }
        return ThinkingMode.promptEndsInsideThinking(parts.prompt, withoutAssistantPrefix: parts.withoutAssistant)
        #else
        return false
        #endif
    }

    public func chatCapStatus() async -> ChatCapStatus {
        capState.withLock { $0.status }
    }

    public func knownExecutionProfiles() async -> [InferenceExecutionProfile] { effectiveProfiles }

    public func loadedExecutionProfile(system: String, history: [ChatMessage], options: GenerationOptions) async -> InferenceExecutionProfile? {
        guard let id = loaded, let receipt = effectiveProfiles.last(where: { $0.modelID == id }) else { return nil }
        #if canImport(llama)
        let effectiveThinking: ThinkingMode = options.gbnfGrammar != nil ? .off : options.thinkingMode
        let prompt = loadedBeam ? BeamChatPrompt.build(system: system, history: history)
            : loadedMuseGlimmer ? MuseChatPrompt.buildGlimmer(system: system, history: history)
            : loadedMuse ? MuseChatPrompt.build(system: system, history: history)
            : (buildChatPrompt(system: system, history: history, thinkingMode: effectiveThinking) ?? flatTranscriptPrompt(system: system, history: history))
        let muse = loadedMuse || loadedMuseGlimmer, beam = loadedBeam, hy = loadedSpecialist
        let request = try? await ModelArtifactSet.inBackground {
            self.expectedRequestProfile(prompt: prompt, addBOS: !muse && !beam && !hy)
        }
        guard loaded == id, let request else { return nil }
        return receipt.nextRequest(cacheMode: request.0, promptTokens: request.1)
        #else
        return receipt
        #endif
    }

    #if canImport(llama)
    nonisolated private func expectedRequestProfile(prompt: String, addBOS: Bool) -> (String, Int) {
        nativeLock.lock(); defer { nativeLock.unlock() }
        let tokens = tokenize(text: prompt, addBOS: addBOS)
        let plan = KVCacheReuse.plan(cached: cachedTokens, new: tokens)
        return (plan.clearCache || plan.decodeFrom == 0 ? "cold" : "prefix", tokens.count)
    }
    #endif

    nonisolated private func plannedContextTokens(
        for entry: ModelEntry,
        specialist: Bool,
        contextLengthChoice: ContextLengthChoice,
        cacheType: KVCacheType
    ) -> Int {
        let effectiveChoice: ContextLengthChoice = specialist ? .auto : contextLengthChoice
        var contextCap: Int? = nil
        if ModelRuntimeSupport.isBonsai(entry) { contextCap = min(contextCap ?? Int.max, ModelRuntimeSupport.bonsaiMaxContextTokens) }
        if ModelRuntimeSupport.isMuse(entry) { contextCap = min(contextCap ?? Int.max, ModelRuntimeSupport.museMaxContextTokens) }
        if ModelRuntimeSupport.isBeam(entry) { contextCap = min(contextCap ?? Int.max, 4096) }
        if specialist { contextCap = min(contextCap ?? Int.max, 4096) }
        return ContextWindow.resolveForLoad(
            choice: effectiveChoice,
            appBudgetGB: deviceBudgetGB,
            modelWeightsGB: entry.ramGB,
            kvCacheType: cacheType,
            maxContextTokens: contextCap
        )
    }

    public func load(model entry: ModelEntry, at fileURL: URL) async throws {
        try await load(model: entry, at: fileURL, cancellation: nil)
    }

    public func loadCancellable(model entry: ModelEntry, at fileURL: URL) async throws {
        let cancelled = OSAllocatedUnfairLock(initialState: false)
        try await withTaskCancellationHandler {
            try await load(model: entry, at: fileURL, cancellation: { cancelled.withLock { $0 } })
        } onCancel: {
            cancelled.withLock { $0 = true }
        }
    }

    private func load(model entry: ModelEntry, at fileURL: URL, cancellation: (@Sendable () -> Bool)?) async throws {
        if cancellation?() == true { throw CancellationError() }
        resetCapStatus()
        // Before file IO, cancellation, or releasing the current working model.
        guard ModelRuntimeSupport.supports(entry) else {
            throw InferenceError.loadFailed(reason: ModelRuntimeSupport.unavailableReason(for: entry))
        }
        if ModelRuntimeSupport.requiresPrism(entry) || ModelRuntimeSupport.isMuse(entry) {
            let freeGB = ModelRuntimeSupport.isBeam(entry) ? min(deviceBudgetGB, Double(ImageResourceBudget.current().availableMemoryBytes) / 1_073_741_824) : deviceBudgetGB
            let fitness = MemoryFitness.check(model: entry, totalGB: deviceBudgetGB, freeGB: freeGB)
            guard fitness.canLoad else { throw InferenceError.loadFailed(reason: fitness.message) }
        }
        guard FileManager.default.fileExists(atPath: fileURL.path) else {
            throw InferenceError.modelFileMissing(path: fileURL.path)
        }
        #if canImport(llama)
        // Inspect actual metadata before native allocation: renamed Muse/split imports fail closed.
        let metadata = try await ModelArtifactSet.inBackground { try GGUFModelMetadata.read(from: fileURL) }
        try metadata.validateForLoad(entry)
        #endif
        // llama.cpp loads a split model through its first shard; verify every sibling first.
        try await ModelArtifactSet.inBackground { try InferencePerformanceIdentity.verifyInstalled(entry, firstFile: fileURL) }
        if cancellation?() == true { throw CancellationError() }
        let ctxChoice = preferredContextLength
        let plannedKV = KVCachePolicy.recommend(appBudgetGB: deviceBudgetGB, modelWeightsGB: entry.ramGB)
        guard plannedContextTokens(for: entry, specialist: false, contextLengthChoice: ctxChoice, cacheType: plannedKV) > 0 else {
            throw InferenceError.loadFailed(reason: "Not enough memory for a context window at this setting.")
        }
        #if canImport(llama)
        cancelState.withLock { $0.cancelAll() }   // stop any running generation before we free the context
        loadedPerformance = nil
        loaded = nil                              // nothing loaded until the new model succeeds
        loadedNCtx = nil
        if ModelRuntimeSupport.isBeam(entry) {
            let freeGB = min(deviceBudgetGB, Double(ImageResourceBudget.current().availableMemoryBytes) / 1_073_741_824)
            guard MemoryFitness.check(model: entry, totalGB: deviceBudgetGB, freeGB: freeGB).canLoad else {
                throw InferenceError.loadFailed(reason: ModelRuntimeSupport.beamUnavailableMessage)
            }
        }
        let loadStarted = ContinuousClock.now
        loadedNCtx = try loadLocked(entry: entry, path: fileURL.path, contextLengthChoice: ctxChoice, cancellation: cancellation)
        loaded = entry.id
        if let artifact = InferencePerformanceIdentity.verifiedArtifact(entry, firstFile: fileURL) {
            loadedPerformance = (entry, artifact, Self.ms(ContinuousClock.now - loadStarted), loadedEnvironmentID)
            effectiveProfiles.removeAll { $0.modelID == entry.id }
            effectiveProfiles.append(.init(modelID: entry.id, artifactSHA256: artifact, runtimeID: InferencePerformanceRuntime.id,
                backendID: InferencePerformanceIdentity.backendID, environmentID: loadedEnvironmentID, contextTokens: loadedNCtx ?? 0,
                contextLengthChoice: ctxChoice))
            if effectiveProfiles.count > 64 { effectiveProfiles.removeFirst(effectiveProfiles.count - 64) }
        }
        loadedMuse = ModelRuntimeSupport.isMuse(entry)
        loadedMuseGlimmer = ModelRuntimeSupport.isMuseGlimmer(entry)
        loadedJais = metadata.architecture == "k2-horizon" || ModelRuntimeSupport.isJais(entry)
        loadedBeam = ModelRuntimeSupport.isBeam(entry)
        loadedSpecialist = false
        #else
        throw InferenceError.loadFailed(
            reason: "llama.cpp is not linked into QuenderinKit yet. Add a `llama` module dependency (see the wiring notes in LlamaEngine.swift), or use MockInferenceEngine in the meantime."
        )
        #endif
    }

    public func unload() async {
        resetCapStatus()
        #if canImport(llama)
        cancelState.withLock { $0.cancelAll() }
        unloadLocked()
        #endif
        loaded = nil
        loadedPerformance = nil
        loadedNCtx = nil
        loadedMuse = false
        loadedMuseGlimmer = false
        loadedJais = false
        loadedBeam = false
        loadedSpecialist = false
    }

    /// Best-effort: interrupt an in-flight `generate` (e.g. a stop button). The switch path
    /// already cancels inside `load()`/`unload()`; this is for explicit user cancellation (M3).
    public nonisolated func requestCancel() {
        #if canImport(llama)
        cancelState.withLock { $0.cancelAll() }
        #endif
    }

    public func generate(prompt: String, options: GenerationOptions) async throws -> AsyncThrowingStream<String, Error> {
        resetCapStatus()
        guard loaded != nil else { throw InferenceError.modelNotLoaded }
        guard !loadedSpecialist else { throw InferenceError.generationFailed(reason: "This specialist is available only through its dedicated text workflow.") }
        guard !loadedBeam else { throw InferenceError.generationFailed(reason: "Beam supports structured text chat only; raw/agent requests are unavailable.") }
        guard !loadedJais else { throw InferenceError.generationFailed(reason: "Jais 3 currently supports structured text chat only; choose another model for agent actions.") }
        try MuseGenerationPolicy.validate(isMuse: loadedMuse || loadedMuseGlimmer, request: .raw, hasGrammar: options.gbnfGrammar != nil)
        var rawOptions = options
        rawOptions.collectPerformance = false
        return try await startGeneration(prompt: prompt, options: rawOptions)
    }

    /// Called only after the public API selected and constructed the appropriate framing.
    private func startGeneration(prompt: String, options: GenerationOptions, generationID: UInt64? = nil, deadline: ContinuousClock.Instant? = nil) async throws -> AsyncThrowingStream<String, Error> {
        resetCapStatus()
        guard !loadedBeam || options.gbnfGrammar == nil else {
            throw InferenceError.generationFailed(reason: "Beam tools and grammar decoding are unavailable.")
        }
        guard !loadedJais || options.gbnfGrammar == nil else {
            throw InferenceError.generationFailed(reason: "Jais 3 agent grammar decoding is unavailable.")
        }
        try MuseGenerationPolicy.validate(isMuse: loadedMuse || loadedMuseGlimmer, request: .chat, hasGrammar: options.gbnfGrammar != nil)
        #if canImport(llama)
        let muse = loadedMuse || loadedMuseGlimmer
        let jais = loadedJais
        let beam = loadedBeam
        let hy = loadedSpecialist
        let observation = options.collectPerformance && options.gbnfGrammar == nil && !hy ? loadedPerformance : nil
        let report = performance
        // Mint THIS generation's id — never reset a shared flag (S2): the old `= false` here
        // erased a Stop aimed at the still-running previous decode, and the old onTermination's
        // `= true` could kill the NEXT generation. With ids, a cancel reaches exactly the
        // generations minted before it.
        let myGen = generationID ?? cancelState.withLock { $0.mint() }
        capState.withLock { $0.generation = myGen }
        return AsyncThrowingStream { continuation in
            // Run the decode OFF the cooperative pool (M2) so a multi-second generation doesn't
            // pin a Swift-concurrency thread; `nativeLock` (acquired inside) keeps it safe.
            DispatchQueue.global(qos: .userInitiated).async {
                self.runGeneration(gen: myGen, prompt: prompt, options: options, muse: muse, jais: jais, beam: beam, hy: hy, deadline: deadline, observation: observation, report: report, into: continuation)
            }
            continuation.onTermination = { _ in self.cancelState.withLock { $0.cancel(upTo: myGen) } }
        }
        #else
        throw InferenceError.loadFailed(reason: "llama.cpp not linked; use MockInferenceEngine.")
        #endif
    }

    /// Chat-structured generation: format the conversation with the model's OWN chat template
    /// (from the GGUF, via `llama_chat_apply_template`) so it answers as an assistant and STOPS at
    /// its end-of-turn token — a flat "User:/Assistant:" transcript makes models ramble
    /// hallucinated turns (caught live on the macOS client). Twin of the Android JNI's
    /// `buildChatPrompt` path, including the no-think close for reasoning models.
    public func generateChat(system: String, history: [ChatMessage], options: GenerationOptions) async throws -> AsyncThrowingStream<String, Error> {
        resetCapStatus()
        guard loaded != nil else { throw InferenceError.modelNotLoaded }
        guard !loadedSpecialist else { throw InferenceError.generationFailed(reason: "This specialist requires its dedicated workflow.") }
        #if canImport(llama)
        let effectiveThinking: ThinkingMode = options.gbnfGrammar != nil ? .off : options.thinkingMode
        let prompt = loadedBeam ? BeamChatPrompt.build(system: system, history: history)
            : loadedMuseGlimmer ? MuseChatPrompt.buildGlimmer(system: system, history: history)
            : loadedMuse ? MuseChatPrompt.build(system: system, history: history)
            : (buildChatPrompt(system: system, history: history, thinkingMode: effectiveThinking)
            ?? flatTranscriptPrompt(system: system, history: history))   // model exposes no template
        return try await startGeneration(prompt: prompt, options: options)
        #else
        throw InferenceError.loadFailed(reason: "llama.cpp not linked; use MockInferenceEngine.")
        #endif
    }

    /// A genuine artifact proof is the only entry to this separate specialist engine.
    func generateHyMemory(_ request: HyMemoryInferenceRequest, externalCancellation: @escaping @Sendable () -> Bool) async throws -> AsyncThrowingStream<String, Error> {
        guard loaded == nil, ModelRuntimeSupport.supportsBonsai else { throw HyMemoryError.invalid("A separate verified Prism specialist engine is required.") }
        try request.artifact.assertCurrent()
        guard ImageResourceBudget.current().availableMemoryBytes >= HyMemory.minimumMemoryBytes else { throw HyMemoryError.invalid("Hy-Memory requires at least 32 GiB available app memory.") }
        guard request.prompt.utf8.count <= 16_384, request.prompt.hasPrefix("<｜hy_begin▁of▁sentence｜>"),
              request.prompt.components(separatedBy: "<｜hy_begin▁of▁sentence｜>").count == 2 else { throw HyMemoryError.invalid("Invalid specialist prompt.") }
        #if canImport(llama)
        let metadata = try GGUFModelMetadata.read(from: request.artifact.fileURL)
        guard metadata.architecture == "hy_v3", metadata.splitCount == 1 else { throw HyMemoryError.invalid("The specialist architecture is invalid.") }
        let gen = cancelState.withLock { $0.mint() }
        let deadline = ContinuousClock.now.advanced(by: .seconds(60))
        let cancelled: @Sendable () -> Bool = { externalCancellation() || self.cancelState.withLock { $0.isCancelled(gen) } || ContinuousClock.now >= deadline }
        guard !cancelled() else { throw InferenceError.cancelled }
        let entry = ModelEntry(id: HyMemory.modelID, label: "Hy-Memory specialist", filename: HyMemory.filename,
            ramGB: 24, sizeLabel: "18.24 GB", paramsBillions: 30, quantization: "Q4_K_M", urlString: "",
            sha256: HyMemory.sha256, downloadBytes: HyMemory.downloadBytes)
        loadedNCtx = try loadLocked(entry: entry, path: request.artifact.fileURL.path, specialist: true, cancellation: cancelled)
        guard !cancelled() else { throw InferenceError.cancelled }
        try request.artifact.assertCurrent()
        loaded = HyMemory.modelID; loadedSpecialist = true
        return try await startGeneration(prompt: request.prompt, options: .init(maxTokens: 512, temperature: 0,
            topP: 1, topK: 0, stopSequences: request.stopSequences), generationID: gen, deadline: deadline)
        #else
        throw HyMemoryError.invalid("The native Prism specialist runtime is not linked.")
        #endif
    }

    func generateGranite(_ proof: GraniteArtifactProof, messages: [GraniteMessage], externalCancellation: @escaping @Sendable () -> Bool) async throws -> AsyncThrowingStream<String, Error> {
        guard loaded == nil, ModelRuntimeSupport.supportsBonsai, ModelRuntimeSupport.supportsWeeklyText else { throw GraniteError.invalid("The verified Prism text runtime and a separate specialist engine are required.") }
        try proof.assertCurrent()
        guard ImageResourceBudget.current().availableMemoryBytes >= Granite41.requiredMemory(bytes: proof.bytes) else { throw GraniteError.invalid("Granite requires at least 32 GiB of available app memory and complete model headroom.") }
        let prompt = try Granite41.prompt(messages)
        #if canImport(llama)
        let metadata = try GGUFModelMetadata.read(from: proof.fileURL)
        guard metadata.architecture == "graniteswitch", metadata.splitCount == 1, metadata.blockCount == 40, metadata.embeddingLength == 4096 else { throw GraniteError.invalid("Invalid Granite 4.1 8B metadata.") }
        let gen = cancelState.withLock { $0.mint() }
        let deadline = ContinuousClock.now.advanced(by: .seconds(300))
        let cancelled: @Sendable () -> Bool = { externalCancellation() || self.cancelState.withLock { $0.isCancelled(gen) } || ContinuousClock.now >= deadline }
        guard !cancelled() else { throw InferenceError.cancelled }
        let entry = ModelEntry(id: "granite-switch-4.1-8b-local", label: "Granite Switch 4.1 8B (local conversion)", filename: proof.fileURL.lastPathComponent,
            ramGB: max(32, Double(proof.bytes) / 1_073_741_824), sizeLabel: "Local conversion", paramsBillions: 8, quantization: "local", urlString: "",
            sha256: proof.sha256, downloadBytes: proof.bytes)
        loadedNCtx = try loadLocked(entry: entry, path: proof.fileURL.path, specialist: true, cancellation: cancelled)
        guard !cancelled() else { throw InferenceError.cancelled }
        try proof.assertCurrent(); loaded = entry.id; loadedSpecialist = true
        return try await startGeneration(prompt: prompt, options: .init(maxTokens: 512, temperature: 0.7,
            topP: 0.95, topK: 40, stopSequences: ["<|end_of_text|>"]), generationID: gen, deadline: deadline)
        #else
        throw GraniteError.invalid("The native Prism runtime is not linked.")
        #endif
    }


    // MARK: - Real inference (compiled only when llama.cpp is linked)

    #if canImport(llama)
    /// Formats the conversation with the model's embedded chat template (Qwen ChatML, Llama-3
    /// headers, …), returning nil when the GGUF carries none (caller falls back to the flat
    /// transcript). For "thinking" models (template gates `enable_thinking`/`<think>`), an empty
    /// think block is closed right after the assistant turn so replies are direct — Android parity
    /// (default thinking OFF). Reads the model pointer under `nativeLock`.
    nonisolated private func buildChatPrompt(system: String, history: [ChatMessage], thinkingMode: ThinkingMode = .off) -> String? {
        buildChatPromptParts(system: system, history: history, thinkingMode: thinkingMode)?.prompt
    }

    nonisolated private func buildChatPromptParts(system: String, history: [ChatMessage], thinkingMode: ThinkingMode = .off) -> (prompt: String, withoutAssistant: String)? {
        nativeLock.lock()
        defer { nativeLock.unlock() }
        guard let model, let tmplC = llama_model_chat_template(model, nil) else { return nil }
        let tmpl = String(cString: tmplC)

        // llama_chat_message borrows C strings — strdup them and free after the call.
        var owned: [UnsafeMutablePointer<CChar>] = []
        defer { owned.forEach { free($0) } }
        func dup(_ s: String) -> UnsafePointer<CChar>? {
            guard let p = strdup(s) else { return nil }
            owned.append(p)
            return UnsafePointer(p)
        }
        var msgs: [llama_chat_message] = []
        if !system.isEmpty { msgs.append(llama_chat_message(role: dup("system"), content: dup(system))) }
        for m in history {
            msgs.append(llama_chat_message(role: dup(m.role == .user ? "user" : "assistant"), content: dup(m.text)))
        }
        guard !msgs.isEmpty else { return nil }

        func applyTemplate(addAssistant: Bool) -> String? {
            var capacity = msgs.reduce(512) { $0 + (($1.content.map { strlen($0) }) ?? 0) + 64 } * 2
            var buf = [CChar](repeating: 0, count: capacity)
            var n = msgs.withUnsafeBufferPointer { ptr in
                llama_chat_apply_template(tmplC, ptr.baseAddress, msgs.count, addAssistant, &buf, Int32(capacity))
            }
            if n > Int32(capacity) {   // buffer too small — grow once and retry (mirrors the JNI)
                capacity = Int(n)
                buf = [CChar](repeating: 0, count: capacity)
                n = msgs.withUnsafeBufferPointer { ptr in
                    llama_chat_apply_template(tmplC, ptr.baseAddress, msgs.count, addAssistant, &buf, Int32(capacity))
                }
            }
            guard n > 0 else { return nil }
            return String(decoding: buf.prefix(Int(n)).map { UInt8(bitPattern: $0) }, as: UTF8.self)
        }

        let withoutAssistant = applyTemplate(addAssistant: false) ?? ""
        guard var result = applyTemplate(addAssistant: true) else { return nil }

        // No-think: close an empty <think> block after the assistant turn (Qwen3's
        // enable_thinking=false behaviour); normalize whether the template already opened one
        // (including non-empty pre-opened assistant prefixes) while ignoring literal tags in
        // earlier user messages.
        if ThinkingMode.shouldCloseThinkBlock(mode: thinkingMode, template: tmpl) {
            let openUnclosed = ThinkingMode.promptEndsInsideThinking(result, withoutAssistantPrefix: withoutAssistant)
            result += openUnclosed ? "\n</think>\n\n" : "<think>\n\n</think>\n\n"
        }
        return (result, withoutAssistant)
    }

    /// The native load, under `nativeLock` (synchronous → manual lock is allowed here, unlike the
    /// async `load()`). Frees any previous model first (free-before-reassign; C1) and throws on
    /// failure, leaving `model`/`context`/`vocab` nil so the engine reports "not loaded".
    /// Returns the `n_ctx` the context was created with, for `loadedContextTokens()` (the caller
    /// stores it on the actor — this nonisolated helper can't write actor state itself).
    nonisolated private func loadLocked(entry: ModelEntry, path: String, specialist: Bool = false, contextLengthChoice: ContextLengthChoice = .auto, cancellation: (@Sendable () -> Bool)? = nil) throws -> Int {
        nativeLock.lock()
        defer { nativeLock.unlock() }

        // Size the context before freeing the previous model or allocating weights.
        let kvCacheType = KVCachePolicy.recommend(appBudgetGB: deviceBudgetGB, modelWeightsGB: entry.ramGB)
        var nctx = plannedContextTokens(for: entry, specialist: specialist, contextLengthChoice: contextLengthChoice, cacheType: kvCacheType)
        guard nctx > 0 else {
            throw InferenceError.loadFailed(reason: "Not enough memory for a context window at this setting.")
        }

        if let c = context { llama_free(c) }
        contextCancellation?.release(); contextCancellation = nil
        if let m = model { llama_model_free(m) }
        context = nil
        model = nil
        vocab = nil

        if !backendInitialized { SharedLlamaBackend.shared.acquire(); backendInitialized = true }  // once per process (L1)

        var modelParams = llama_model_default_params()
        var loadCancellation: Unmanaged<NativeLoadCancellation>?
        if let cancellation {
            let box = Unmanaged.passRetained(NativeLoadCancellation(cancellation))
            loadCancellation = box
            modelParams.progress_callback = { _, data in
                guard let data else { return false }
                return !Unmanaged<NativeLoadCancellation>.fromOpaque(data).takeUnretainedValue().cancelled()
            }
            modelParams.progress_callback_user_data = box.toOpaque()
        }
        defer { loadCancellation?.release() }
        // Metal offload only when the weights actually fit the app budget. A paged MoE
        // (file > budget, e.g. a 13 GB 35B-A3B on 16 GB) runs CPU-only so the OS page cache
        // streams the routed experts — Metal would wire the whole file into the GPU working
        // set and thrash. Real file size, not the catalog estimate (GpuOffloadPolicy docs).
        let fileSizeBytes = ModelArtifactSet.isMultipart(entry) ? (entry.downloadBytes ?? Int64.max)
            : (((try? FileManager.default.attributesOfItem(atPath: path))?[.size] as? NSNumber)?.int64Value ?? 0)
        let fileSizeGB = Double(fileSizeBytes) / 1_000_000_000.0
        // Offload plan. The expert-offload experiment (env QUENDERIN_MOE_EXPERT_CPU=1) keeps a
        // paged MoE's dense spine on Metal and streams only the routed experts from CPU/mmap
        // (llama.cpp `--cpu-moe`); OFF reproduces the historical all-or-nothing behavior.
        let isMoE = MoEShape.detect(entry.filename) != nil
        let expertOffloadEnabled = ProcessInfo.processInfo.environment["QUENDERIN_MOE_EXPERT_CPU"] == "1"
        let plan = GpuOffloadPolicy.plan(
            fileSizeGB: fileSizeGB, deviceBudgetGB: deviceBudgetGB,
            isMoE: isMoE, expertOffloadEnabled: expertOffloadEnabled)
        modelParams.n_gpu_layers = specialist ? 0 : plan.nGpuLayers
        // Expert buffer-type override — a NULL-terminated `llama_model_tensor_buft_override`
        // array (the C API behind `--cpu-moe`). The pattern string and array must outlive the
        // load call, so allocate here and release on exit (also on the throw path below).
        var expertPatternPtr: UnsafeMutablePointer<CChar>?
        var expertOverrides: UnsafeMutableBufferPointer<llama_model_tensor_buft_override>?
        if !specialist && isMoE && plan.experts == .cpu {
            expertPatternPtr = strdup(GpuOffloadPolicy.moeExpertTensorPattern)
            let buf = UnsafeMutableBufferPointer<llama_model_tensor_buft_override>.allocate(capacity: 2)
            buf[0] = llama_model_tensor_buft_override(
                pattern: UnsafePointer(expertPatternPtr), buft: ggml_backend_cpu_buffer_type())
            buf[1] = llama_model_tensor_buft_override(pattern: nil, buft: nil)   // terminator
            expertOverrides = buf
            modelParams.tensor_buft_overrides = UnsafePointer(buf.baseAddress)
        }
        defer {
            expertOverrides?.deallocate()
            if let p = expertPatternPtr { free(p) }
        }
        // Jetsam guard for this project's target class (memory-tight phones under background
        // pressure): mmap keeps the weights pageable (fast cold start, reclaimable by the OS), and
        // mlock is explicitly OFF — wiring multi-GB of weights resident is exactly what gets the app
        // jetsam-killed when the user switches to music/maps. Pin the safe default so it can't regress.
        // (For the paged-MoE path above, mmap isn't just a guard — it IS the streaming mechanism.)
        // llama.cpp HEAD replaced use_mmap/use_mlock with enum load_mode; Package.swift sets
        // QUENDERIN_LLAMA_LOAD_MODE when the linked llama.h has LLAMA_LOAD_MODE_MMAP (twin of JNI).
        #if QUENDERIN_LLAMA_LOAD_MODE
        modelParams.load_mode = LLAMA_LOAD_MODE_MMAP
        #else
        modelParams.use_mmap = true
        modelParams.use_mlock = false
        #endif

        guard let m = llama_model_load_from_file(path, modelParams) else {
            if cancellation?() == true { throw CancellationError() }
            throw InferenceError.loadFailed(reason: "llama_model_load_from_file returned null for \(entry.filename)")
        }
        if cancellation?() == true {
            llama_model_free(m)
            throw CancellationError()
        }

        var ctxParams = llama_context_default_params()
        if specialist, let box = loadCancellation {
            ctxParams.abort_callback = { data in
                guard let data else { return true }
                return Unmanaged<NativeLoadCancellation>.fromOpaque(data).takeUnretainedValue().cancelled()
            }
            ctxParams.abort_callback_data = box.toOpaque()
        }
        // Flash Attention EXPLICITLY on AUTO — llama.cpp enables it whenever the model supports it
        // (a real Metal decode win + required for quantized V-cache) and resolves to disabled, not a
        // hard failure, when it can't (ENABLED would abort context init on unsupported archs). The
        // pinned framework's default already IS auto, but that default was `false` in older
        // llama.cpp — pin the behavior instead of trusting a default that has changed before.
        // (LlamaFlashAttentionTests pins the enum contract against framework bumps.)
        ctxParams.flash_attn_type = LLAMA_FLASH_ATTN_TYPE_AUTO
        ctxParams.n_ctx = UInt32(nctx)
        // Bound the logical and physical prefill batches, as on Android. Native calls
        // can then return to the Stop check every 512 tokens, instead of 2048.
        ctxParams.n_batch = UInt32(min(PromptBatchDecoder.maximumBatchTokens, nctx))
        ctxParams.n_ubatch = ctxParams.n_batch
        // NB: in modern llama.cpp a QUANTIZED V-cache requires Flash Attention — with FA auto-on
        // this works wherever the model supports FA; the init-failure fallback below covers the
        // models where AUTO resolves to disabled. (The old "q8_0 is safe without FA" note was wrong
        // for this framework version.)
        let ggmlCacheType: ggml_type = (kvCacheType == .q8_0) ? GGML_TYPE_Q8_0 : GGML_TYPE_F16
        ctxParams.type_k = ggmlCacheType
        ctxParams.type_v = ggmlCacheType
        // Performance-core count, not all cores — E-cores slow + heat up mobile decode.
        let plannedThreads = ThreadPlanner.recommend(
            performanceCores: HardwareProbe.performanceCoreCount(),
            totalCores: ProcessInfo.processInfo.activeProcessorCount)
        let baseThreads = specialist ? min(8, plannedThreads) : plannedThreads
        loadedBaseThreads = baseThreads   // governor baseline for in-flight thermal re-tuning
        // If the device is already thermally throttling when we load, start with fewer threads
        // so a long generation stays sustainable instead of spiking heat and getting killed.
        let threads = Int32(ThermalThrottle.recommendedThreads(
            level: ThermalMonitor.currentLevel(), baseThreads: baseThreads))
        ctxParams.n_threads = threads
        ctxParams.n_threads_batch = threads

        var ctxOrNil = llama_init_from_model(m, ctxParams)
        if ctxOrNil == nil && kvCacheType == .q8_0 && cancellation?() != true {
            // A quantized V-cache needs Flash Attention; on a model where AUTO resolved to
            // disabled, init fails. Retry with f16 KV (more memory, always valid) rather than
            // failing the whole load on exactly the memory-tight devices that picked q8_0.
            // n_ctx above was sized for Q8_0's cheaper per-token cost; f16 is ~1/0.53 more
            // expensive, so recompute for .f16 or the retry roughly doubles KV memory (twin
            // of llama_jni.cpp q8→f16 shrink; Android also publishes the shrunk window via
            // nativeLoadedNCtx).
            ctxParams.type_k = GGML_TYPE_F16
            ctxParams.type_v = GGML_TYPE_F16
            nctx = plannedContextTokens(for: entry, specialist: specialist, contextLengthChoice: contextLengthChoice, cacheType: .f16)
            guard nctx > 0 else {
                llama_model_free(m)
                throw InferenceError.loadFailed(reason: "Not enough memory for an f16 context window at this setting.")
            }
            ctxParams.n_ctx = UInt32(nctx)
            ctxParams.n_batch = min(ctxParams.n_batch, UInt32(nctx))
            ctxParams.n_ubatch = ctxParams.n_batch
            ctxOrNil = llama_init_from_model(m, ctxParams)
        }
        guard let ctx = ctxOrNil else {
            llama_model_free(m)
            if cancellation?() == true { throw CancellationError() }
            throw InferenceError.loadFailed(reason: "llama_init_from_model returned null")
        }

        let newVocab = llama_model_get_vocab(m)
        if !specialist && cancellation?() != true { warmUpLocked(context: ctx, vocab: newVocab) }
        if cancellation?() == true {
            llama_free(ctx)
            llama_model_free(m)
            throw CancellationError()
        }
        loadedEnvironmentID = InferencePerformanceIdentity.environment(context: nctx,
            cacheType: ctxParams.type_k == GGML_TYPE_Q8_0 ? "q8_0" : "f16", threads: baseThreads,
            gpuLayers: modelParams.n_gpu_layers, cpuExperts: !specialist && isMoE && plan.experts == .cpu,
            batch: Int(ctxParams.n_batch))
        model = m
        context = ctx
        if specialist, let box = loadCancellation { contextCancellation = box.retain() }
        vocab = newVocab
        cachedTokens = []   // fresh context ⇒ empty KV cache
        return nctx
    }

    /// One-off warmup decode right after the context is created: a BOS(+EOS) batch pages the mmap'd
    /// weights in and compiles the Metal pipelines, then the KV is cleared so the context is exactly as
    /// fresh as before. Without it the USER's first message pays that cost inside its time-to-first-token:
    /// Gemma 3 4B Q4_K_M, Mac Metal, fresh process, cold page cache — 3.7 s to the first token; after
    /// warmup 0.14 s (docs/INFERENCE_SLO.md). Load runs at launch / model switch, so this is off the
    /// critical path; the ~100 ms it costs there is invisible.
    /// Mirrors llama.cpp's `common_init_from_params` warmup; twin of llama_generate.h `warmupContext`.
    nonisolated private func warmUpLocked(context: OpaquePointer, vocab: OpaquePointer?) {
        guard let vocab else { return }
        var tokens: [llama_token] = []
        let bos = llama_vocab_bos(vocab)
        let eos = llama_vocab_eos(vocab)
        if bos != LLAMA_TOKEN_NULL { tokens.append(bos) }
        if eos != LLAMA_TOKEN_NULL { tokens.append(eos) }
        if tokens.isEmpty { tokens.append(0) }
        _ = tokens.withUnsafeMutableBufferPointer {
            llama_decode(context, llama_batch_get_one($0.baseAddress, Int32($0.count)))
        }
        llama_memory_clear(llama_get_memory(context), true)
        llama_synchronize(context)
        llama_perf_context_reset(context)
    }

    /// The native unload, under `nativeLock` (synchronous).
    nonisolated private func unloadLocked() {
        nativeLock.lock()
        defer { nativeLock.unlock() }
        if let context { llama_free(context) }
        contextCancellation?.release(); contextCancellation = nil
        if let model { llama_model_free(model) }
        context = nil
        model = nil
        vocab = nil
        cachedTokens = []
        if backendInitialized { SharedLlamaBackend.shared.release(); backendInitialized = false }  // symmetric with the gated init (L1)
    }

    /// The whole generation loop: tokenize → decode → sample → detokenize → yield → repeat. Runs
    /// on a background queue under `nativeLock` so it can't race a load()/unload() free.
    nonisolated private func runGeneration(
        gen myGen: UInt64,
        prompt: String,
        options: GenerationOptions,
        muse: Bool,
        jais: Bool,
        beam: Bool,
        hy: Bool,
        deadline: ContinuousClock.Instant?,
        observation: (model: ModelEntry, artifact: String, loadMs: Double, environment: String)?,
        report: InferencePerformanceCallback?,
        into continuation: AsyncThrowingStream<String, Error>.Continuation
    ) {
        // This generation answers ONLY for its own id — a cancel aimed at an older run, or a
        // stale onTermination from a dead stream, can never stop it (S2).
        let cancelled = { self.cancelState.withLock { $0.isCancelled(myGen) } || (deadline.map { ContinuousClock.now >= $0 } ?? false) }
        nativeLock.lock()
        defer { nativeLock.unlock() }

        guard let context, vocab != nil else {
            continuation.finish(throwing: InferenceError.modelNotLoaded)
            return
        }

        let generationStarted = ContinuousClock.now
        // 1) Prompt → tokens.
        let rawTokens = tokenize(text: prompt, addBOS: !muse && !beam && !hy)
        guard !rawTokens.isEmpty else {
            continuation.finish(throwing: InferenceError.generationFailed(reason: "tokenizer produced no tokens"))
            return
        }
        // 1b) Clamp to the context window. llama.cpp hard-aborts the PROCESS (ggml_abort →
        // SIGABRT) when asked to decode more tokens than the KV cache can seat — a 24 KB PDF
        // attachment tokenizes well past a small n_ctx (App Review-visible crash, 0.2.0(4)).
        // Truncate middle-out: the head keeps the attachment label/lead-in, the tail keeps the
        // user's actual question (the prompt ends with it); the dropped middle is what a context
        // this size could never hold anyway. Reserve headroom so the reply has room to decode.
        let nCtx = Int(llama_n_ctx(context))
        let promptLimit = Self.promptTokenLimit(contextTokens: nCtx, maxTokens: options.maxTokens)
        let newTokens: [llama_token]
        if hy && rawTokens.count + options.maxTokens > nCtx {
            continuation.finish(throwing: InferenceError.generationFailed(reason: "Selected conversation exceeds the specialist context budget."))
            return
        }
        if beam && rawTokens.count > promptLimit {
            continuation.finish(throwing: InferenceError.generationFailed(reason: "Beam conversation exceeds the available context; start a shorter chat."))
            return
        }
        do {
            newTokens = try Self.promptTokens(rawTokens, limit: promptLimit, requiresFullPrompt: options.requiresFullPrompt)
        } catch {
            continuation.finish(throwing: error)
            return
        }

        // 2) Sampler chain from the request options (penalties → top-p → temperature → dist).
        // The repetition penalty is what keeps Q2-class small models from looping the same
        // paragraph verbatim (docs/BUG_JOURNAL.md 2026-07-03). Kotlin twin: jni sampler chain.
        let sampler = llama_sampler_chain_init(llama_sampler_chain_default_params())
        defer { llama_sampler_free(sampler) }
        // GBNF-constrained decoding (opt-in): masks every token that can't continue the grammar,
        // so e.g. an agent decision or structured JSON response CANNOT violate the grammar.
        // FIRST in the chain — top-p/temperature then renormalize over the legal set only.
        // If native grammar initialization returns NULL, fail the request explicitly instead of
        // silently continuing unconstrained and violating the requested output format.
        if let gbnf = options.gbnfGrammar {
            guard !gbnf.isEmpty, let v = vocab, let grammarSampler = llama_sampler_init_grammar(v, gbnf, "root") else {
                continuation.finish(throwing: InferenceError.generationFailed(
                    reason: "Grammar-constrained decoding could not be initialized for the requested grammar."
                ))
                return
            }
            llama_sampler_chain_add(sampler, grammarSampler)
        }
        #if QUENDERIN_LLAMA_PENALTIES_VOCAB
        llama_sampler_chain_add(sampler, llama_sampler_init_penalties(
            llama_vocab_n_tokens(vocab), Int32(options.repeatLastN), Float(options.repeatPenalty), 0, 0))
        #else
        llama_sampler_chain_add(sampler, llama_sampler_init_penalties(
            Int32(options.repeatLastN), Float(options.repeatPenalty), 0, 0))
        #endif
        // Top-k (opt-in, 0 = off) BEFORE top-p — the standard llama.cpp order, and the agent decode
        // uses it to match Qwen3's `top_k=20` recipe. It runs AFTER the grammar mask, so it only
        // trims already-legal tokens (the free `input` string's tail); it can never starve the JSON.
        if options.topK > 0 {
            llama_sampler_chain_add(sampler, llama_sampler_init_top_k(Int32(options.topK)))
        }
        llama_sampler_chain_add(sampler, llama_sampler_init_top_p(Float(options.topP), 1))
        llama_sampler_chain_add(sampler, llama_sampler_init_temp(Float(options.temperature)))
        llama_sampler_chain_add(sampler, llama_sampler_init_dist(UInt32(truncatingIfNeeded: LLAMA_DEFAULT_SEED)))

        // 3) Decode prompt, then sample one token at a time.
        //
        // `llama_batch_get_one` only BORROWS the token pointer, so the batch must be built AND
        // consumed while that storage is alive — hence withUnsafeMutableBufferPointer.
        //
        // Preserve native return codes while representing user cancellation separately.
        // Borrow each range directly from the prompt storage; no per-batch token copy.
        func decode(_ toks: inout [llama_token]) -> PromptBatchDecoder.Result {
            PromptBatchDecoder.decode(
                tokenCount: toks.count,
                batchSize: Int(llama_n_batch(context)),
                isCancelled: cancelled
            ) { range in
                toks.withUnsafeMutableBufferPointer { buffer in
                    llama_decode(context, llama_batch_get_one(
                        buffer.baseAddress!.advanced(by: range.lowerBound), Int32(range.count)))
                }
            }
        }

        // Reuse the KV cache from the prior turn: decode only the tokens NOT already cached, so
        // time-to-first-token doesn't grow with conversation length (KVCacheReuse). Beyond a pure
        // append, a front-drop (the context window slid and evicted the oldest turn) is handled by a
        // context-shift — physically evict the dropped middle and shift the survivors' positions down —
        // instead of re-prefilling the whole window every turn. Fail-safe: the reused region is always
        // token-for-token identical to the new prompt, and if the cache type can't do a partial
        // removal (e.g. SWA) we fall back to a clean full reprefill. Twin of llama_generate.h.
        let mem = llama_get_memory(context)
        let plan = KVCacheReuse.plan(cached: cachedTokens, new: newTokens)
        var reuse = plan.decodeFrom
        if plan.clearCache {
            llama_memory_clear(mem, true)
            reuse = 0
        } else if plan.evictFrom < plan.evictTo {
            // seq_rm drops the evicted middle; seq_add shifts [evictTo, ∞) down to close the gap
            // (RoPE-corrected). seq_rm returns false when partial removal isn't supported → full reprefill.
            let from = llama_pos(plan.evictFrom)
            let to = llama_pos(plan.evictTo)
            if llama_memory_seq_rm(mem, 0, from, to) {
                llama_memory_seq_add(mem, 0, to, -1, -(to - from))
            } else {
                llama_memory_clear(mem, true)
                reuse = 0
            }
        }
        // A Metal decode is synchronous: honor Stop between bounded native batches.
        // Do not use llama.cpp's abort callback as a GPU promise: upstream documents
        // that callback as CPU-only. Cancellation must clear BOTH the partial KV and
        // its mirror, including when Stop arrives just after the final batch.
        let perfT0 = ContinuousClock.now
        let initialThermal = ThermalMonitor.currentLevel()
        var stayedNominal = initialThermal == .nominal
        var toPrefill = Array(newTokens[reuse...])
        var prefillResult = decode(&toPrefill)
        if prefillResult == .decoded(1) && reuse > 0 {
            llama_memory_clear(mem, true)
            cachedTokens = []
            toPrefill = newTokens
            reuse = 0
            prefillResult = decode(&toPrefill)
        }
        switch prefillResult {
        case .cancelled:
            llama_memory_clear(mem, true)
            cachedTokens = []
            if hy { continuation.finish(throwing: SpecialistGenerationTermination.failure(cancelled: true, deadlineExpired: deadline.map { ContinuousClock.now >= $0 } ?? false)!) }
            else { continuation.finish() }
            return
        case .decoded(let code) where code != 0:
            llama_memory_clear(mem, true)
            cachedTokens = []
            continuation.finish(throwing: InferenceError.generationFailed(reason: "llama_decode failed"))
            return
        case .decoded:
            break
        }
        cachedTokens = newTokens   // the KV cache now holds exactly `newTokens`
        let perfPrefillDone = ContinuousClock.now
        let perfPrefillTok = newTokens.count - reuse
        // Smoothness (docs/INFERENCE_SLO.md): the user feels the WORST inter-token gap, not the average.
        var perfLastTok = perfPrefillDone
        var perfMaxGap: Duration = .zero
        var perfGapsOver250 = 0

        // In-flight thermal governor: as a long generation heats the SoC, shed threads so it
        // sustains instead of throttling to a crawl. Sampled every 32 tokens (the read is cheap and
        // heat moves slowly), and only re-tunes when the level actually changes (M3 thermal).
        var governor = ThermalGovernor(baseThreads: loadedBaseThreads, initialLevel: ThermalMonitor.currentLevel())
        let thermalSampleInterval = 32

        var produced = 0
        var endedByCapReason: LlamaEngine.CapReason?
        var sampledTokens = 0
        var firstTokenMs: Double?
        var fatalDecode = false
        var decoder = UTF8StreamDecoder()   // survives across tokens: split characters reassemble
        // Watches for a stop sequence (e.g. "</think>") that may span tokens; inert when none set,
        // so a plain generation is byte-for-byte unchanged. (Revives the dead stopSequences field.)
        var stopScanner = StopSequenceScanner(stops: options.stopSequences)
        var museFilter = MuseFinalChannelFilter(includeThinking: options.thinkingMode == .show && options.gbnfGrammar == nil)
        var jaisFilter = JaisFinalChannelFilter()
        var beamFilter = BeamFinalChannelFilter()
        var yieldedAnyText = false   // mirrors llama_generate.h's `out.empty()` — true once ANY non-empty
                                      // piece has been yielded, INCLUDING the current token's (checked
                                      // below only after this token's own yield, same ordering as the
                                      // C++ `out += piece` happening before the fatal check).
        while produced < options.maxTokens {
            if cancelled() { break }   // interrupted by a switch/cancel aimed at THIS generation (M3/S2)
            if produced % thermalSampleInterval == 0 {
                let level = ThermalMonitor.currentLevel()
                stayedNominal = stayedNominal && level == .nominal
                if let retuned = governor.update(level: level) { llama_set_n_threads(context, Int32(retuned), Int32(retuned)) }
            }
            let next = llama_sampler_sample(sampler, context, -1)
            if llama_vocab_is_eog(vocab, next) { endedByCapReason = .eog; break }   // end-of-generation token
            sampledTokens += 1
            if firstTokenMs == nil { firstTokenMs = Self.ms(ContinuousClock.now - generationStarted) }
            do {
                let now = ContinuousClock.now
                let gap = now - perfLastTok
                if gap > perfMaxGap { perfMaxGap = gap }
                if produced > 0, gap > .milliseconds(250) { perfGapsOver250 += 1 }   // first gap IS the prefill→token hop
                perfLastTok = now
            }

            let decodedPiece = decoder.feed(tokenToBytes(next))
            let piece = beam ? beamFilter.feed(decodedPiece) : muse ? museFilter.feed(decodedPiece) : jais ? jaisFilter.feed(decodedPiece) : decodedPiece
            if !piece.isEmpty {
                if stopScanner.isActive {
                    let (emit, stop) = stopScanner.feed(piece)
                    if !emit.isEmpty { continuation.yield(emit); yieldedAnyText = true }
                    if stop { endedByCapReason = .eog; break }   // a stop sequence completed — halt here (skip the feedback decode)
                } else {
                    continuation.yield(piece)
                    yieldedAnyText = true
                }
            }
            if beam && beamFilter.isStopped { endedByCapReason = .eog; break }
            if muse && museFilter.isStopped { endedByCapReason = .eog; break }
            if jais && jaisFilter.isStopped { endedByCapReason = .eog; break }
            produced += 1

            var one = [next]                               // feed the token back (alive during decode)
            let feedbackResult = decode(&one)
            guard case .decoded(let feedbackRC) = feedbackResult else {
                llama_memory_clear(mem, true)
                cachedTokens = []
                break
            }
            if feedbackRC != 0 {
                // Code 1 mid-stream = context filled while generating THIS reply — graceful stop,
                // not a failure (mirrors llama_generate.h:126-132); the KV is full but VALID, so
                // the mirror stays. A fatal (negative) code leaves the KV state UNKNOWN — clear
                // cache and mirror so the next turn re-prefills cleanly instead of reusing a
                // possibly-desynced prefix (audit S3). With partial output already yielded, keep
                // the text; with nothing yielded, it's a failure.
                if feedbackRC == 1 {
                    endedByCapReason = .contextExhausted
                } else {
                    fatalDecode = true
                    llama_memory_clear(mem, true)
                    cachedTokens = []
                    if !yieldedAnyText {
                        continuation.finish(throwing: InferenceError.generationFailed(reason: "llama_decode failed"))
                        return
                    }
                }
                break
            }
            cachedTokens.append(next)                       // KV (and our mirror) now also holds this reply token
        }
        if hy, let failure = SpecialistGenerationTermination.failure(cancelled: cancelled(), deadlineExpired: deadline.map { ContinuousClock.now >= $0 } ?? false) {
            continuation.finish(throwing: failure)
            return
        }
        let decodedTail = decoder.flush()
        let tail = beam ? (beamFilter.feed(decodedTail) + beamFilter.finish())
            : muse ? (museFilter.feed(decodedTail) + museFilter.finish())
            : jais ? (jaisFilter.feed(decodedTail) + jaisFilter.finish()) : decodedTail
        if stopScanner.isActive {
            if !tail.isEmpty {
                let (emit, _) = stopScanner.feed(tail)      // a stop sequence may complete on the tail
                if !emit.isEmpty { continuation.yield(emit) }
            }
            let held = stopScanner.flush()                  // no stop matched — release the held-back tail
            if !held.isEmpty { continuation.yield(held) }
        } else if !tail.isEmpty {
            continuation.yield(tail)
        }
        if (jais || beam) && !yieldedAnyText && tail.isEmpty && !cancelled() {
            continuation.finish(throwing: InferenceError.generationFailed(reason: "This model reached its generation limit before producing a final answer. Try a shorter question or a larger token budget."))
            return
        }
        let perfEnd = ContinuousClock.now
        let prefillMs = Self.ms(perfPrefillDone - perfT0)
        let decodeMs = Self.ms(perfEnd - perfPrefillDone)
        Self.perfLog.info("perf: prefill \(perfPrefillTok) tok in \(prefillMs, format: .fixed(precision: 0)) ms (\(prefillMs > 0 ? Double(perfPrefillTok) * 1000 / prefillMs : 0, format: .fixed(precision: 1)) tok/s) | decode \(produced) tok in \(decodeMs, format: .fixed(precision: 0)) ms (\(decodeMs > 0 ? Double(produced) * 1000 / decodeMs : 0, format: .fixed(precision: 1)) tok/s) | max gap \(Self.ms(perfMaxGap), format: .fixed(precision: 0)) ms, \(perfGapsOver250) gaps > 250 ms")
        // Snapshot identity belongs to this generation. Fatal partial text remains visible but never trains.
        if !cancelled(), !fatalDecode, stayedNominal, ThermalMonitor.currentLevel() == .nominal,
           let observation, let report, let firstTokenMs, sampledTokens >= 32 {
            report(InferencePerformanceSample(modelID: observation.model.id, artifactSHA256: observation.artifact,
                runtimeID: InferencePerformanceRuntime.id, backendID: InferencePerformanceIdentity.backendID,
                environmentID: observation.environment, contextTokens: nCtx, promptTokens: newTokens.count,
                prefillTokens: perfPrefillTok, decodedTokens: sampledTokens, prefillMs: prefillMs, decodeMs: decodeMs,
                firstTokenMs: firstTokenMs, maxGapMs: Self.ms(perfMaxGap), loadMs: observation.loadMs,
                cacheMode: reuse == 0 ? "cold" : "prefix", thermalState: "nominal",
                recordedAtMs: Int64(Date().timeIntervalSince1970 * 1000)))
        }
        let capReason: CapReason
        if hy { capReason = .unavailable }
        else if cancelled() { capReason = .cancelled }
        else if fatalDecode { capReason = .decodeFailed }
        else if let endedByCapReason { capReason = endedByCapReason }
        else { capReason = produced >= options.maxTokens ? .budget : .eog }
        capState.withLock {
            if $0.generation == myGen { $0.status = Self.capStatus(for: capReason) }
        }
        continuation.finish()
    }

    nonisolated private static func ms(_ d: Duration) -> Double {
        let c = d.components
        return Double(c.seconds) * 1000 + Double(c.attoseconds) / 1e15
    }

    /// Two-pass wrapper over `llama_tokenize`.
    nonisolated private func tokenize(text: String, addBOS: Bool) -> [llama_token] {
        guard let vocab else { return [] }
        guard text.utf8.count <= Int(Int32.max) else { return [] }  // a >2 GB prompt would overflow Int32 -> C UB (M2)
        let byteLen = Int32(text.utf8.count)
        let capacity = byteLen + (addBOS ? 1 : 0) + 1
        var out = [llama_token](repeating: 0, count: Int(capacity))
        let n = text.withCString { cString in
            llama_tokenize(vocab, cString, byteLen, &out, capacity, addBOS, true)
        }
        guard n >= 0 else { return [] }
        return Array(out.prefix(Int(n)))
    }

    /// Wrapper over `llama_token_to_piece` (single token → raw UTF-8 BYTES). Callers must
    /// decode through `UTF8StreamDecoder` — tokens routinely end mid-character (Cyrillic,
    /// emoji), and per-token String decoding turns the halves into "�".
    nonisolated private func tokenToBytes(_ token: llama_token) -> [UInt8] {
        guard let vocab else { return [] }
        var buffer = [CChar](repeating: 0, count: 64)
        var n = llama_token_to_piece(vocab, token, &buffer, Int32(buffer.count), 0, true)
        if n < 0 {
            // A negative return is -(required bytes): the 64-byte buffer was too small. Re-run with the
            // exact size so the piece isn't silently dropped (H1).
            buffer = [CChar](repeating: 0, count: Int(-n))
            n = llama_token_to_piece(vocab, token, &buffer, Int32(buffer.count), 0, true)
        }
        guard n > 0 else { return [] }
        return buffer.prefix(Int(n)).map { UInt8(bitPattern: $0) }
    }
    #endif
}
