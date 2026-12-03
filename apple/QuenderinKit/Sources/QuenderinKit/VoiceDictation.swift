import Foundation
import Combine

// MARK: - Public vocabulary

/// Microphone permission as the UI needs to describe it. `.unavailable` means this build
/// cannot capture audio at all (no AVFoundation slice), not that the user said no.
public enum VoiceDictationPermission: String, Sendable, Equatable {
    case notDetermined
    case granted
    case denied
    case restricted
    case unavailable
}

/// Failures are sentences first: every case has copy the composer can show verbatim.
public enum VoiceDictationError: LocalizedError, Sendable, Equatable {
    case permissionDenied(String)
    case noMicrophone
    case recordingFailed(String)
    case noSpeech
    case noModel
    case engineUnavailable(String)
    case transcriptionFailed(String)
    case cancelled

    public var errorDescription: String? {
        switch self {
        case .permissionDenied(let message): return message
        case .noMicrophone: return VoiceDictationCopy.noMicrophone
        case .recordingFailed(let message): return message
        case .noSpeech: return VoiceDictationCopy.noSpeech
        case .noModel: return VoiceDictationCopy.noModel
        case .engineUnavailable(let message): return message
        case .transcriptionFailed(let message): return message
        case .cancelled: return nil
        }
    }
}

public enum VoiceDictationCopy {
    /// Matches the desktop's two-minute hold cap.
    public static let maxSeconds = 120
    /// Warn this many seconds before the automatic stop.
    public static let warnSeconds = 110

    public static let hold = "Hold to talk"
    public static let holdHint = "Hold to record. Release to transcribe on this device."
    public static let requesting = "Allow microphone access, then hold to talk."
    public static let recording = "Recording… release to transcribe."
    public static let transcribing = "Transcribing on this device…"
    public static let noSpeech = "No speech detected. Try speaking closer to the microphone."
    public static let noMicrophone = "No microphone found. Connect one or check the input in system sound settings."
    public static let noModel = "Voice needs a speech model. On Apple devices, on-device Apple Speech is used when available. Otherwise add a local speech model."

    public static var permissionDenied: String {
        #if os(macOS)
        return "Allow Quenderin under System Settings → Privacy & Security → Microphone, then reopen the app."
        #else
        return "Allow microphone access in Settings → Quenderin → Microphone, then try again."
        #endif
    }

    public static var permissionRestricted: String {
        "Microphone access is restricted on this device. Change it in system settings or ask the device owner."
    }

    public static var unavailable: String {
        "Microphone recording is unavailable in this build."
    }

    public static func permissionMessage(_ permission: VoiceDictationPermission) -> String? {
        switch permission {
        case .granted, .notDetermined: return nil
        case .denied: return permissionDenied
        case .restricted: return permissionRestricted
        case .unavailable: return unavailable
        }
    }

    public static func nearLimitWarning(_ elapsedSeconds: Int) -> String? {
        guard elapsedSeconds >= warnSeconds, elapsedSeconds < maxSeconds else { return nil }
        let remaining = maxSeconds - elapsedSeconds
        return remaining == 1
            ? "1 second left before the recording stops."
            : "\(remaining) seconds left before the recording stops."
    }

    /// "0:07" — stable width keeps the composer from jumping every second.
    public static func elapsedLabel(_ seconds: Int) -> String {
        let safe = max(0, seconds)
        return String(format: "%d:%02d", safe / 60, safe % 60)
    }
}

// MARK: - Hybrid hold/tap gesture

/// What the composer should do with the recorder after a gesture event. Mirrors the
/// desktop `DictationGesture` and Android `VoiceGesture` so all clients share one rule.
public enum VoiceGestureAction: Equatable, Sendable {
    case start, stop, keep, none, cancel
}

/// Press starts recording. A release before the hold threshold continues in tap-to-stop
/// mode; a longer hold stops on release. Assistive activation always toggles.
public struct VoiceGestureMachine: Equatable, Sendable {
    public enum State: Equatable, Sendable {
        case idle, armed, toggled
    }

    /// Handy's default `hold_threshold_ms`.
    public static let defaultHoldThresholdMs = 300

    public let holdThresholdMs: Int
    public private(set) var state: State = .idle
    private var pressedAtMs: Int64?

    public init(holdThresholdMs: Int = VoiceGestureMachine.defaultHoldThresholdMs) {
        self.holdThresholdMs = max(0, holdThresholdMs)
    }

    public var isRecording: Bool { state != .idle }
    public var isHandsFree: Bool { state == .toggled }

    public mutating func press(atMs now: Int64) -> VoiceGestureAction {
        switch state {
        case .toggled:
            reset()
            return .stop
        case .armed:
            return .none
        case .idle:
            state = .armed
            pressedAtMs = now
            return .start
        }
    }

    public mutating func release(atMs now: Int64) -> VoiceGestureAction {
        guard state == .armed, let pressed = pressedAtMs else { return .none }
        let held = now - pressed >= Int64(holdThresholdMs)
        pressedAtMs = nil
        if held {
            state = .idle
            return .stop
        }
        state = .toggled
        return .keep
    }

    /// VoiceOver activation, or Return/Space on the focused control.
    public mutating func toggle() -> VoiceGestureAction {
        guard state != .idle else {
            state = .toggled
            return .start
        }
        reset()
        return .stop
    }

    /// A permission prompt opened before capture began; the existing Android behaviour
    /// continues in tap-to-stop mode when the grant arrives.
    public mutating func permissionDeferred() -> VoiceGestureAction {
        guard state == .armed else { return .none }
        pressedAtMs = nil
        state = .toggled
        return .keep
    }

    @discardableResult
    public mutating func cancel() -> VoiceGestureAction {
        reset()
        return .cancel
    }

    public mutating func reset() {
        state = .idle
        pressedAtMs = nil
    }
}

// MARK: - Draft append (parity with the desktop's appendTranscript)

public enum VoiceDraft {
    /// Appends a transcript to a draft without clobbering it. Identical to the desktop rule:
    /// trim the end of the draft, trim the transcript, join with one space.
    public static func append(_ draft: String, _ transcript: String) -> String {
        let spoken = transcript.trimmingCharacters(in: .whitespacesAndNewlines)
        guard !spoken.isEmpty else { return draft }
        guard !draft.trimmingCharacters(in: .whitespacesAndNewlines).isEmpty else { return spoken }
        var end = draft
        while let last = end.last, last.isWhitespace { end.removeLast() }
        return end + " " + spoken
    }
}

// MARK: - WAV (16 kHz mono PCM16)

/// A tiny, deterministic WAV writer. The system recorder already writes WAV to disk; this
/// header builder is the shared contract for tests and for any raw-PCM capture added later.
public enum VoiceWav {
    public static let defaultSampleRate = 16_000
    public static let defaultChannels = 1
    public static let defaultBitsPerSample = 16

    public static func header(
        sampleCount: Int,
        sampleRate: Int = defaultSampleRate,
        channels: Int = defaultChannels,
        bitsPerSample: Int = defaultBitsPerSample
    ) -> Data {
        let safeSamples = max(0, sampleCount)
        let bytesPerFrame = max(1, channels * bitsPerSample / 8)
        let dataBytes = safeSamples * bytesPerFrame
        let blockAlign = UInt16(clamping: bytesPerFrame)
        let byteRate = UInt32(clamping: sampleRate * bytesPerFrame)
        var data = Data()
        data.append(contentsOf: Array("RIFF".utf8))
        appendUInt32(UInt32(clamping: 36 + dataBytes), to: &data)
        data.append(contentsOf: Array("WAVE".utf8))
        data.append(contentsOf: Array("fmt ".utf8))
        appendUInt32(16, to: &data)                       // PCM fmt chunk size
        appendUInt16(1, to: &data)                        // PCM
        appendUInt16(UInt16(clamping: channels), to: &data)
        appendUInt32(UInt32(clamping: sampleRate), to: &data)
        appendUInt32(byteRate, to: &data)
        appendUInt16(blockAlign, to: &data)
        appendUInt16(UInt16(clamping: bitsPerSample), to: &data)
        data.append(contentsOf: Array("data".utf8))
        appendUInt32(UInt32(clamping: dataBytes), to: &data)
        return data
    }

    public static func encode(
        pcm16: [Int16],
        sampleRate: Int = defaultSampleRate,
        channels: Int = defaultChannels
    ) -> Data {
        var data = header(sampleCount: pcm16.count, sampleRate: sampleRate, channels: channels)
        data.reserveCapacity(data.count + pcm16.count * 2)
        for sample in pcm16 {
            appendUInt16(UInt16(bitPattern: sample), to: &data)
        }
        return data
    }

    private static func appendUInt16(_ value: UInt16, to data: inout Data) {
        var little = value.littleEndian
        withUnsafeBytes(of: &little) { data.append(contentsOf: $0) }
    }

    private static func appendUInt32(_ value: UInt32, to data: inout Data) {
        var little = value.littleEndian
        withUnsafeBytes(of: &little) { data.append(contentsOf: $0) }
    }
}

// MARK: - Installed Hex speech models

public struct VoiceInstalledSpeechModel: Sendable, Equatable, Identifiable {
    public let model: SpeechModel
    public let fileURL: URL

    public var id: String { model.id }

    public var sizeLabel: String {
        ByteCountFormatter.string(fromByteCount: model.bytes ?? 0, countStyle: .file)
    }

    public init(model: SpeechModel, fileURL: URL) {
        self.model = model
        self.fileURL = fileURL
    }
}

public enum VoiceSpeechModels {
    /// A model is "installed" for routing when its catalog file exists at the exact expected
    /// byte count. The engine performs the full SHA-256 check immediately before transcription.
    public static func installed(
        in directory: URL = SpeechModelInstaller.defaultDirectory,
        catalog: SpeechModelCatalog,
        language: String? = nil
    ) -> [VoiceInstalledSpeechModel] {
        let code = normalized(language)
        let runnable = catalog.models.filter { model in
            guard !model.isOnDeviceFramework, model.localFilename != nil, model.bytes != nil else { return false }
            guard let code else { return true }
            return model.languages.contains("*") || model.languages.map({ $0.lowercased() }).contains(code)
        }
        let ordered: [SpeechModel]
        if let code {
            ordered = runnable.filter { $0.languages.map({ $0.lowercased() }).contains(code) }
                + runnable.filter { $0.languages.contains("*") }
        } else {
            ordered = runnable
        }
        return ordered.compactMap { model in
            guard let filename = model.localFilename,
                  let expectedBytes = model.bytes else { return nil }
            let url = directory.appendingPathComponent(filename)
            guard let values = try? url.resourceValues(forKeys: [.isRegularFileKey, .isSymbolicLinkKey, .fileSizeKey]),
                  values.isRegularFile == true, values.isSymbolicLink != true,
                  Int64(values.fileSize ?? -1) == expectedBytes else { return nil }
            return VoiceInstalledSpeechModel(model: model, fileURL: url)
        }
    }

    public static func recommended(language: String? = nil, catalog: SpeechModelCatalog) -> SpeechModel? {
        let code = normalized(language)
        let runnable = catalog.models.filter { !$0.isOnDeviceFramework }
        guard let code else { return runnable.first }
        let named = runnable.filter { model in
            let languages = model.languages.map { $0.lowercased() }
            return languages.contains(code) && !languages.contains("*")
        }
        // A model that lists only this language beats one that merely includes it.
        // English stays on the first English-only Parakeet; Russian stays on GigaAM.
        if let dedicated = named.first(where: { $0.languages.count == 1 }) {
            return dedicated
        }
        // No single-language model: use the lowest published word-error rate.
        // French then selects Cohere (1.27) rather than the earlier Parakeet v3 (1.94).
        let ranked = named.enumerated().compactMap { offset, model -> (Int, Double, SpeechModel)? in
            guard let rate = model.wordErrorRate else { return nil }
            return (offset, rate, model)
        }.min { lhs, rhs in
            lhs.1 == rhs.1 ? lhs.0 < rhs.0 : lhs.1 < rhs.1
        }
        if let ranked { return ranked.2 }
        return named.first ?? runnable.first { $0.languages.contains("*") } ?? runnable.first
    }

    private static func normalized(_ language: String?) -> String? {
        language?.split(whereSeparator: { $0 == "-" || $0 == "_" }).first.map { String($0).lowercased() }
    }
}

// MARK: - Routes

public enum VoiceTranscriptionRoute: Sendable, Equatable {
    case appleSpeech(language: String)
    case localModel(SpeechModel, directory: URL)

    public var label: String {
        switch self {
        case .appleSpeech: return "Apple Speech"
        case .localModel(let model, _): return model.label
        }
    }
}

@MainActor
public protocol VoiceRouteResolving: AnyObject {
    func resolve() async -> VoiceTranscriptionRoute?
    /// A second chance when the preferred route fails at transcription time (for example the
    /// system recognizer has no assets for this language). Never loops.
    func fallback(after route: VoiceTranscriptionRoute) async -> VoiceTranscriptionRoute?
}

@MainActor
public protocol VoiceTranscribing: AnyObject {
    func prepare(_ route: VoiceTranscriptionRoute) async throws
    func transcribe(wavURL: URL, route: VoiceTranscriptionRoute) async throws -> String
}

public extension VoiceTranscribing {
    func prepare(_ route: VoiceTranscriptionRoute) async throws {}
}

@MainActor
public protocol VoiceAudioCapturing: AnyObject {
    func authorization() async -> VoiceDictationPermission
    /// Starts writing a private 16 kHz mono WAV and returns its location.
    func start() throws -> URL
    /// Stops, finalizes the WAV, and returns its location.
    func stop() throws -> URL
    /// Stops and deletes any in-flight file.
    func discard()
}

// MARK: - Route resolution

public enum AppleSpeechAvailability {
    /// True when the system recognizer can run fully on this device for the current language.
    /// It deliberately does not prompt: authorization is requested only after a mic gesture.
    public static var isOnDeviceAvailable: Bool {
        #if canImport(Speech)
        guard let speech = AppleSpeechSupport.recognizer(language: Locale.current.identifier) else { return false }
        return speech.supportsOnDeviceRecognition
        #else
        return false
        #endif
    }
}

@MainActor
public final class SystemVoiceRouteResolver: VoiceRouteResolving {
    private let directory: URL
    private let catalog: SpeechModelCatalog?
    private let appleAvailable: Bool?

    public init(
        directory: URL = SpeechModelInstaller.defaultDirectory,
        catalog: SpeechModelCatalog? = try? SpeechModelCatalog.bundled(),
        appleAvailable: Bool? = nil
    ) {
        self.directory = directory
        self.catalog = catalog
        self.appleAvailable = appleAvailable
    }

    public func resolve() async -> VoiceTranscriptionRoute? {
        if appleAvailable ?? AppleSpeechAvailability.isOnDeviceAvailable {
            return .appleSpeech(language: Locale.current.identifier)
        }
        return localRoute()
    }

    public func fallback(after route: VoiceTranscriptionRoute) async -> VoiceTranscriptionRoute? {
        guard case .appleSpeech = route else { return nil }
        return localRoute()
    }

    private func localRoute() -> VoiceTranscriptionRoute? {
        guard let catalog else { return nil }
        let language = Locale.current.language.languageCode?.identifier ?? "en"
        let installed = VoiceSpeechModels.installed(in: directory, catalog: catalog, language: language).first
            ?? VoiceSpeechModels.installed(in: directory, catalog: catalog).first
        guard let installed else { return nil }
        return .localModel(installed.model, directory: directory)
    }
}

// MARK: - Transcription backends

@MainActor
public final class HexVoiceTranscriber: VoiceTranscribing {
    private let engine: NativeSpeechEngine

    public init(engine: NativeSpeechEngine = NativeSpeechEngine()) {
        self.engine = engine
    }

    public func prepare(_ route: VoiceTranscriptionRoute) async throws {
        guard engine.available else {
            throw VoiceDictationError.engineUnavailable(
                "This build does not include the local speech engine. Update the app or use Apple Speech."
            )
        }
    }

    public func transcribe(wavURL: URL, route: VoiceTranscriptionRoute) async throws -> String {
        guard case .localModel(let model, let directory) = route else {
            throw VoiceDictationError.engineUnavailable("This route is not a local speech model.")
        }
        try await prepare(route)
        let request = SpeechTranscriptionRequest(
            model: model,
            directory: directory,
            wavURL: wavURL,
            language: model.languages.count == 1 && model.languages.first != "*" ? model.languages.first : nil,
            threads: 4
        )
        do {
            let result = try await engine.transcribe(request)
            return result.text
        } catch is CancellationError {
            throw VoiceDictationError.cancelled
        } catch {
            throw VoiceDictationError.transcriptionFailed(error.localizedDescription)
        }
    }
}

@MainActor
public final class DefaultVoiceTranscriber: VoiceTranscribing {
    private let apple: AppleSpeechTranscriber?
    private let hex: HexVoiceTranscriber

    public init(apple: AppleSpeechTranscriber? = AppleSpeechTranscriber(), hex: HexVoiceTranscriber = HexVoiceTranscriber()) {
        self.apple = apple
        self.hex = hex
    }

    public func prepare(_ route: VoiceTranscriptionRoute) async throws {
        switch route {
        case .appleSpeech:
            guard let apple else {
                throw VoiceDictationError.engineUnavailable("This build does not include Apple Speech.")
            }
            try await apple.prepare(route)
        case .localModel:
            try await hex.prepare(route)
        }
    }

    public func transcribe(wavURL: URL, route: VoiceTranscriptionRoute) async throws -> String {
        switch route {
        case .appleSpeech:
            guard let apple else {
                throw VoiceDictationError.engineUnavailable("This build does not include Apple Speech.")
            }
            return try await apple.transcribe(wavURL: wavURL, route: route)
        case .localModel:
            return try await hex.transcribe(wavURL: wavURL, route: route)
        }
    }
}

// MARK: - Controller

/// One gesture → one transcript. Main-actor bound because every observable field drives SwiftUI.
/// Capture, routing and transcription are injected so unit tests never open a microphone.
@MainActor
public final class VoiceDictationController: ObservableObject {
    public enum Phase: Equatable {
        case idle
        case requestingPermission
        case recording
        case transcribing
        case failed(String)

        public var isRecording: Bool { self == .recording }
        public var isBusy: Bool { self == .requestingPermission || self == .transcribing }
        public var isFailed: Bool {
            if case .failed = self { return true }
            return false
        }
    }

    @Published public private(set) var phase: Phase = .idle
    @Published public private(set) var permission: VoiceDictationPermission = .notDetermined
    @Published public private(set) var elapsedSeconds = 0
    @Published public private(set) var lastError: String?
    @Published public private(set) var needsSpeechModel = false
    @Published public private(set) var routeLabel: String?

    private let capture: any VoiceAudioCapturing
    private let resolver: any VoiceRouteResolving
    private let transcriber: any VoiceTranscribing
    private let fileManager: FileManager
    /// Supplied by ChatView. Loading the local speech model goes through the same exclusive
    /// lease as the chat LLM, so dictation never fights a generation for memory.
    public var specialistLeaseProvider: (@Sendable () async throws -> SpecialistInferenceLease)?
    private var specialistLease: SpecialistInferenceLease?
    private var usesLocalRuntime = false
    private var activeRoute: VoiceTranscriptionRoute?
    private var activeFile: URL?
    private var startedAt: ContinuousClock.Instant?
    private var ticker: Task<Void, Never>?
    private var transcription: Task<String, Error>?
    /// Incremented by cancel/dismiss so a late permission or route callback cannot start a
    /// recording the user already abandoned (release while the system prompt was open).
    private var attempt = 0

    public init(
        capture: (any VoiceAudioCapturing)? = nil,
        resolver: (any VoiceRouteResolving)? = nil,
        transcriber: (any VoiceTranscribing)? = nil,
        fileManager: FileManager = .default
    ) {
        self.capture = capture ?? SystemVoiceAudioCapture()
        self.resolver = resolver ?? SystemVoiceRouteResolver()
        self.transcriber = transcriber ?? DefaultVoiceTranscriber()
        self.fileManager = fileManager
    }

    public var isActive: Bool {
        phase != .idle || lastError != nil
    }

    public var nearLimitWarning: String? {
        guard phase == .recording else { return nil }
        return VoiceDictationCopy.nearLimitWarning(elapsedSeconds)
    }

    public var statusText: String? {
        switch phase {
        case .idle: return lastError
        case .requestingPermission: return VoiceDictationCopy.requesting
        case .recording:
            let base = "\(VoiceDictationCopy.elapsedLabel(elapsedSeconds)) · recording"
            return nearLimitWarning.map { "\(base) — \($0)" } ?? base
        case .transcribing: return VoiceDictationCopy.transcribing
        case .failed(let message): return message
        }
    }

    /// Starts a gesture. Safe to call repeatedly; only the first call while idle does work.
    public func begin(onAutoStop: (@MainActor (String) -> Void)? = nil) async {
        switch phase {
        case .idle, .failed: break
        default: return
        }
        lastError = nil
        needsSpeechModel = false
        elapsedSeconds = 0
        phase = .requestingPermission
        attempt += 1
        let token = attempt

        // Resolve first: no model means the setup path, without a pointless microphone prompt.
        guard var route = await resolver.resolve() else {
            guard token == attempt else { return }
            needsSpeechModel = true
            lastError = VoiceDictationCopy.noModel
            phase = .failed(VoiceDictationCopy.noModel)
            return
        }
        guard token == attempt else { return }

        let authorization = await capture.authorization()
        guard token == attempt, phase == .requestingPermission else { return }
        permission = authorization
        if let message = VoiceDictationCopy.permissionMessage(permission) {
            phase = .idle
            lastError = message
            return
        }

        if case .localModel = route {
            do {
                try await acquireSpecialistLeaseIfNeeded()
            } catch {
                guard token == attempt else { return }
                fail(error)
                return
            }
            guard token == attempt else {
                await releaseSpeechUse()
                return
            }
            beginLocalRuntime()
        }

        do {
            try await transcriber.prepare(route)
        } catch {
            guard token == attempt else {
                await releaseSpeechUse()
                return
            }
            let fallback = await resolver.fallback(after: route)
            guard token == attempt else {
                await releaseSpeechUse()
                return
            }
            guard let fallback else {
                if case .appleSpeech = route { needsSpeechModel = true }
                await releaseSpeechUse()
                fail(error)
                return
            }
            if case .localModel = fallback {
                do { try await acquireSpecialistLeaseIfNeeded() } catch {
                    guard token == attempt else {
                        await releaseSpeechUse()
                        return
                    }
                    await releaseSpeechUse()
                    fail(error)
                    return
                }
                beginLocalRuntime()
            }
            do {
                try await transcriber.prepare(fallback)
            } catch {
                guard token == attempt else {
                    await releaseSpeechUse()
                    return
                }
                await releaseSpeechUse()
                fail(error)
                return
            }
            route = fallback
        }
        guard token == attempt else {
            await releaseSpeechUse()
            return
        }
        activeRoute = route
        routeLabel = route.label
        do {
            let file = try capture.start()
            activeFile = file
            startedAt = ContinuousClock.now
            phase = .recording
            startTicker(onAutoStop: onAutoStop)
        } catch {
            await releaseSpeechUse()
            fail(error)
        }
    }

    /// Finishes a gesture and returns the transcript (nil for "nothing to append").
    @discardableResult
    public func finish() async -> String? {
        switch phase {
        case .recording: break
        case .requestingPermission:
            cancel()
            return nil
        default:
            return nil
        }

        stopTicker()
        phase = .transcribing
        let token = attempt
        defer {
            if token == attempt {
                activeRoute = nil
                startedAt = nil
                transcription = nil
            }
        }

        do {
            let file = try capture.stop()
            activeFile = file
            guard let route = activeRoute else {
                throw VoiceDictationError.engineUnavailable("The speech route was lost. Try again.")
            }
            let work = Task { try await self.transcribe(file: file, route: route, token: token) }
            transcription = work
            let raw = try await work.value
            guard token == attempt else {
                removeFile(file)
                await releaseSpeechUse()
                return nil
            }
            removeFile(file)
            let text = raw.trimmingCharacters(in: .whitespacesAndNewlines)
            guard !text.isEmpty else {
                await releaseSpeechUse()
                phase = .idle
                lastError = VoiceDictationCopy.noSpeech
                return nil
            }
            await releaseSpeechUse()
            phase = .idle
            lastError = nil
            return text
        } catch {
            guard token == attempt else { return nil }
            await releaseSpeechUse()
            if error is CancellationError || (error as? VoiceDictationError) == .cancelled {
                cancel()
                return nil
            }
            if let activeFile { removeFile(activeFile) }
            fail(error)
            return nil
        }
    }

    public func cancel() {
        attempt += 1
        if usesLocalRuntime {
            SpeechModelRuntime.shared.endUse()
            usesLocalRuntime = false
        }
        let lease = specialistLease
        specialistLease = nil
        if let lease { Task { try? await lease.resume() } }
        stopTicker()
        transcription?.cancel()
        transcription = nil
        capture.discard()
        if let activeFile { removeFile(activeFile) }
        activeFile = nil
        activeRoute = nil
        startedAt = nil
        elapsedSeconds = 0
        phase = .idle
        lastError = nil
        needsSpeechModel = false
    }

    /// Clears a failure note without touching any live capture.
    public func dismissError() {
        if case .failed = phase { phase = .idle }
        lastError = nil
        needsSpeechModel = false
    }

    // MARK: Private

    private func acquireSpecialistLeaseIfNeeded() async throws {
        guard specialistLease == nil, let provider = specialistLeaseProvider else { return }
        specialistLease = try await provider()
    }

    private func beginLocalRuntime() {
        guard !usesLocalRuntime else { return }
        usesLocalRuntime = true
        SpeechModelRuntime.shared.beginUse()
    }

    private func releaseSpeechUse() async {
        if usesLocalRuntime {
            SpeechModelRuntime.shared.endUse()
            usesLocalRuntime = false
        }
        if let lease = specialistLease {
            specialistLease = nil
            try? await lease.resume()
        }
    }

    private func transcribe(file: URL, route: VoiceTranscriptionRoute, token: Int) async throws -> String {
        try Task.checkCancellation()
        do {
            return try await transcriber.transcribe(wavURL: file, route: route)
        } catch {
            // One fallback only: Apple Speech can be unavailable for a locale even when its
            // recognizer exists. A local model is the next best route.
            guard !Task.isCancelled, !(error is CancellationError),
                  let fallback = await resolver.fallback(after: route), token == attempt else { throw error }
            try Task.checkCancellation()
            if case .localModel = fallback {
                try await acquireSpecialistLeaseIfNeeded()
                beginLocalRuntime()
            }
            activeRoute = fallback
            routeLabel = fallback.label
            return try await transcriber.transcribe(wavURL: file, route: fallback)
        }
    }

    private func fail(_ error: Error) {
        stopTicker()
        let message: String
        if let localized = error as? LocalizedError, let description = localized.errorDescription {
            message = description
        } else {
            message = error.localizedDescription
        }
        lastError = message
        phase = .failed(message)
    }

    private func removeFile(_ url: URL) {
        try? fileManager.removeItem(at: url)
        if activeFile == url { activeFile = nil }
    }

    private func startTicker(onAutoStop: (@MainActor (String) -> Void)?) {
        stopTicker()
        let token = attempt
        ticker = Task { @MainActor [weak self] in
            while !Task.isCancelled {
                try? await Task.sleep(nanoseconds: 250_000_000)
                guard !Task.isCancelled, let self else { return }
                if self.tick() {
                    Task { @MainActor in
                        guard token == self.attempt else { return }
                        if let text = await self.finish() { onAutoStop?(text) }
                    }
                    return
                }
            }
        }
    }

    private func stopTicker() {
        ticker?.cancel()
        ticker = nil
    }

    private func tick() -> Bool {
        guard phase == .recording, let startedAt else { return false }
        let seconds = max(0, Int(startedAt.duration(to: .now).components.seconds))
        if seconds != elapsedSeconds { elapsedSeconds = seconds }
        return seconds >= VoiceDictationCopy.maxSeconds
    }
}

// MARK: - System capture (AVFoundation)

#if canImport(AVFoundation)
import AVFoundation

@MainActor
public final class SystemVoiceAudioCapture: VoiceAudioCapturing {
    private var recorder: AVAudioRecorder?
    private var fileURL: URL?
    private var ownsAudioSession = false

    public init() {}

    public func authorization() async -> VoiceDictationPermission {
        #if os(macOS)
        switch AVCaptureDevice.authorizationStatus(for: .audio) {
        case .authorized: return .granted
        case .denied: return .denied
        case .restricted: return .restricted
        case .notDetermined:
            let granted = await withCheckedContinuation { continuation in
                AVCaptureDevice.requestAccess(for: .audio) { continuation.resume(returning: $0) }
            }
            return granted ? .granted : .denied
        @unknown default: return .unavailable
        }
        #else
        if #available(iOS 17.0, *) {
            switch AVAudioApplication.shared.recordPermission {
            case .granted: return .granted
            case .denied: return .denied
            case .undetermined:
                let granted = await withCheckedContinuation { continuation in
                    AVAudioApplication.requestRecordPermission { continuation.resume(returning: $0) }
                }
                return granted ? .granted : .denied
            @unknown default: return .unavailable
            }
        } else {
            let session = AVAudioSession.sharedInstance()
            switch session.recordPermission {
            case .granted: return .granted
            case .denied: return .denied
            case .undetermined:
                let granted = await withCheckedContinuation { continuation in
                    session.requestRecordPermission { continuation.resume(returning: $0) }
                }
                return granted ? .granted : .denied
            @unknown default: return .unavailable
            }
        }
        #endif
    }

    public func start() throws -> URL {
        let directory = FileManager.default.temporaryDirectory
            .appendingPathComponent("quenderin-voice", isDirectory: true)
        try FileManager.default.createDirectory(at: directory, withIntermediateDirectories: true,
                                                attributes: [.posixPermissions: 0o700])
        let url = directory.appendingPathComponent("dictation-\(UUID().uuidString).wav")

        #if os(iOS)
        let session = AVAudioSession.sharedInstance()
        do {
            try session.setCategory(.record, mode: .measurement)
            try session.setActive(true)
            ownsAudioSession = true
        } catch {
            throw VoiceDictationError.recordingFailed("Could not open the microphone for recording.")
        }
        #endif

        let settings: [String: Any] = [
            AVFormatIDKey: Int(kAudioFormatLinearPCM),
            AVSampleRateKey: VoiceWav.defaultSampleRate,
            AVNumberOfChannelsKey: VoiceWav.defaultChannels,
            AVLinearPCMBitDepthKey: VoiceWav.defaultBitsPerSample,
            AVLinearPCMIsFloatKey: false,
            AVLinearPCMIsBigEndianKey: false,
        ]

        do {
            let recorder = try AVAudioRecorder(url: url, settings: settings)
            guard recorder.prepareToRecord(),
                  recorder.record(forDuration: TimeInterval(VoiceDictationCopy.maxSeconds)) else {
                throw VoiceDictationError.recordingFailed("Could not start recording. Close other apps using the microphone and try again.")
            }
            self.recorder = recorder
            self.fileURL = url
            return url
        } catch {
            try? FileManager.default.removeItem(at: url)
            deactivateSession()
            throw (error as? VoiceDictationError) ?? .noMicrophone
        }
    }

    public func stop() throws -> URL {
        guard let recorder, let url = fileURL else {
            throw VoiceDictationError.recordingFailed("No recording is in progress.")
        }
        recorder.stop()
        self.recorder = nil
        fileURL = nil
        deactivateSession()
        return url
    }

    public func discard() {
        recorder?.stop()
        recorder = nil
        if let fileURL {
            try? FileManager.default.removeItem(at: fileURL)
        }
        fileURL = nil
        deactivateSession()
    }

    private func deactivateSession() {
        #if os(iOS)
        if ownsAudioSession {
            try? AVAudioSession.sharedInstance().setActive(false, options: [.notifyOthersOnDeactivation])
            ownsAudioSession = false
        }
        #endif
    }
}
#else

/// Linux / unsupported slice: compile-safe, fails closed, never records.
@MainActor
public final class SystemVoiceAudioCapture: VoiceAudioCapturing {
    public init() {}
    public func authorization() async -> VoiceDictationPermission { .unavailable }
    public func start() throws -> URL { throw VoiceDictationError.engineUnavailable(VoiceDictationCopy.unavailable) }
    public func stop() throws -> URL { throw VoiceDictationError.engineUnavailable(VoiceDictationCopy.unavailable) }
    public func discard() {}
}
#endif

// MARK: - Apple Speech framework adapter

#if canImport(Speech)
import Speech

public enum AppleSpeechSupport {
    static func recognizer(language: String) -> SFSpeechRecognizer? {
        guard SFSpeechRecognizer.authorizationStatus() != .denied,
              SFSpeechRecognizer.authorizationStatus() != .restricted else { return nil }
        return SFSpeechRecognizer(locale: Locale(identifier: language))
    }
}

/// Real on-device Speech.framework transcription. `requiresOnDeviceRecognition` keeps audio and
/// results local; if the OS has no on-device assets for the locale the call throws and the
/// controller falls back to an installed Hex model.
@MainActor
public final class AppleSpeechTranscriber: VoiceTranscribing {
    public init() {}

    public func transcribe(wavURL: URL, route: VoiceTranscriptionRoute) async throws -> String {
        guard case .appleSpeech(let language) = route else {
            throw VoiceDictationError.engineUnavailable("This route is not Apple Speech.")
        }
        try Task.checkCancellation()
        try Self.checkAuthorization(SFSpeechRecognizer.authorizationStatus())
        guard let recognizer = SFSpeechRecognizer(locale: Locale(identifier: language)),
              recognizer.supportsOnDeviceRecognition else {
            throw VoiceDictationError.engineUnavailable(
                "On-device Apple Speech is not available for this language. Use a downloaded speech model."
            )
        }
        let request = SFSpeechURLRecognitionRequest(url: wavURL)
        request.requiresOnDeviceRecognition = true
        request.shouldReportPartialResults = false
        request.taskHint = .dictation
        if #available(iOS 16.0, macOS 13.0, *) {
            request.addsPunctuation = true
        }

        let recognition = VoiceRecognition()
        return try await withTaskCancellationHandler {
            try await withCheckedThrowingContinuation { continuation in
                recognition.start(continuation, recognizer: recognizer, request: request)
            }
        } onCancel: {
            recognition.cancel()
        }
    }

    public func prepare(_ route: VoiceTranscriptionRoute) async throws {
        try Self.checkAuthorization(await Self.requestAuthorization())
    }

    private static func checkAuthorization(_ status: SFSpeechRecognizerAuthorizationStatus) throws {
        guard status == .authorized else {
            throw VoiceDictationError.permissionDenied(
                "Allow Speech Recognition for Quenderin in system settings, or download a speech model."
            )
        }
    }

    private static func requestAuthorization() async -> SFSpeechRecognizerAuthorizationStatus {
        let current = SFSpeechRecognizer.authorizationStatus()
        guard current == .notDetermined else { return current }
        return await withCheckedContinuation { (continuation: CheckedContinuation<SFSpeechRecognizerAuthorizationStatus, Never>) in
            SFSpeechRecognizer.requestAuthorization { status in
                continuation.resume(returning: status)
            }
        }
    }
}

private final class VoiceRecognition: @unchecked Sendable {
    private let lock = NSLock()
    private var finished = false
    private var continuation: CheckedContinuation<String, Error>?
    private var task: SFSpeechRecognitionTask?

    func start(_ continuation: CheckedContinuation<String, Error>,
               recognizer: SFSpeechRecognizer, request: SFSpeechRecognitionRequest) {
        let canStart = lock.withLock {
            guard !finished else { return false }
            self.continuation = continuation
            return true
        }
        guard canStart else {
            continuation.resume(throwing: CancellationError())
            return
        }
        let task = recognizer.recognitionTask(with: request) { result, error in
            if let error { self.complete(.failure(error)) }
            else if let result, result.isFinal { self.complete(.success(result.bestTranscription.formattedString)) }
        }
        let shouldCancel = lock.withLock {
            guard !finished else { return true }
            self.task = task
            return false
        }
        if shouldCancel { task.cancel() }
    }

    func cancel() { complete(.failure(CancellationError()), cancelTask: true) }

    private func complete(_ result: Result<String, Error>, cancelTask: Bool = false) {
        let (continuation, task) = lock.withLock {
            finished = true
            defer { self.continuation = nil; self.task = nil }
            return (self.continuation, self.task)
        }
        if cancelTask { task?.cancel() }
        continuation?.resume(with: result)
    }
}

#else

@MainActor
public final class AppleSpeechTranscriber: VoiceTranscribing {
    public init() {}
    public func transcribe(wavURL: URL, route: VoiceTranscriptionRoute) async throws -> String {
        throw VoiceDictationError.engineUnavailable("This build does not include Apple Speech.")
    }
}
#endif
