import XCTest
@testable import QuenderinKit

final class VoiceDictationTests: XCTestCase {
    private var directory: URL!

    override func setUpWithError() throws {
        try super.setUpWithError()
        directory = FileManager.default.temporaryDirectory
            .appendingPathComponent("quenderin-voice-tests-\(UUID().uuidString)", isDirectory: true)
        try FileManager.default.createDirectory(at: directory, withIntermediateDirectories: true)
    }

    override func tearDownWithError() throws {
        if let directory { try? FileManager.default.removeItem(at: directory) }
        try super.tearDownWithError()
    }

    // MARK: Fixtures

    private func speechModel(
        id: String = "parakeet_unified_en",
        bytes: Int64 = 8,
        languages: [String] = ["en"]
    ) -> SpeechModel {
        SpeechModel(
            id: id,
            label: "Parakeet Unified English",
            engine: "transcribe.cpp",
            architecture: "parakeet",
            variant: "tdt-0.6b",
            repo: "handy-computer/parakeet-unified-en-0.6b-gguf",
            revision: String(repeating: "a", count: 40),
            filename: "\(id).gguf",
            localFilename: "\(id).gguf",
            bytes: bytes,
            sha256: String(repeating: "b", count: 64),
            languages: languages,
            acceptsLanguageHint: true,
            supportsLanguageDetection: false,
            streams: true,
            vocabularyUse: "bias",
            realtime: "~163x",
            wordErrorRate: 1.6,
            license: "CC-BY-4.0",
            access: "public"
        )
    }

    private func catalog(models: [SpeechModel]) -> SpeechModelCatalog {
        SpeechModelCatalog(
            version: 1,
            status: "test",
            vad: SpeechVadModel(
                id: "silero_vad_v6_2",
                label: "Silero VAD",
                repo: "handy-computer/silero-vad-v6.2-gguf",
                revision: String(repeating: "c", count: 40),
                filename: "silero.gguf",
                localFilename: "silero.gguf",
                bytes: 8,
                sha256: String(repeating: "d", count: 64),
                architecture: "silero_vad",
                variant: "v6.2",
                license: "MIT",
                access: "public"
            ),
            models: models
        )
    }

    @MainActor
    private final class FakeCapture: VoiceAudioCapturing {
        var permission: VoiceDictationPermission = .granted
        var startError: Error?
        var started = 0
        var stopped = 0
        var discarded = 0
        let url: URL

        init(url: URL) { self.url = url }

        func authorization() async -> VoiceDictationPermission { permission }

        func start() throws -> URL {
            started += 1
            if let startError { throw startError }
            try Data("RIFF".utf8).write(to: url)
            return url
        }

        func stop() throws -> URL {
            stopped += 1
            return url
        }

        func discard() {
            discarded += 1
            try? FileManager.default.removeItem(at: url)
        }
    }

    @MainActor
    private final class FakeResolver: VoiceRouteResolving {
        var route: VoiceTranscriptionRoute?
        var fallbackRoute: VoiceTranscriptionRoute?
        private(set) var resolveCalls = 0

        func resolve() async -> VoiceTranscriptionRoute? {
            resolveCalls += 1
            return route
        }

        func fallback(after route: VoiceTranscriptionRoute) async -> VoiceTranscriptionRoute? {
            fallbackRoute
        }
    }

    @MainActor
    private final class FakeTranscriber: VoiceTranscribing {
        var result = "hello"
        var failure: Error?
        var failureOnlyFor: VoiceTranscriptionRoute?
        var preparationFailure: Error?
        private(set) var prepared: [VoiceTranscriptionRoute] = []
        private(set) var calls: [VoiceTranscriptionRoute] = []

        func prepare(_ route: VoiceTranscriptionRoute) async throws {
            prepared.append(route)
            if let preparationFailure { throw preparationFailure }
        }

        func transcribe(wavURL: URL, route: VoiceTranscriptionRoute) async throws -> String {
            calls.append(route)
            if let failure, failureOnlyFor == nil || failureOnlyFor == route {
                throw failure
            }
            return result
        }
    }

    @MainActor
    private func makeController(
        capture: FakeCapture,
        resolver: FakeResolver,
        transcriber: FakeTranscriber
    ) -> VoiceDictationController {
        VoiceDictationController(capture: capture, resolver: resolver, transcriber: transcriber)
    }

    // MARK: Draft

    @MainActor
    func testAppendKeepsDraftAndJoinsWithOneSpace() {
        XCTAssertEqual(VoiceDraft.append("", "  hello  "), "hello")
        XCTAssertEqual(VoiceDraft.append("Draft", "hello"), "Draft hello")
        XCTAssertEqual(VoiceDraft.append("Draft\n", "hello"), "Draft hello")
        XCTAssertEqual(VoiceDraft.append("   ", "hello"), "hello")
        XCTAssertEqual(VoiceDraft.append("Draft", "   "), "Draft")
        XCTAssertEqual(VoiceDraft.append("Line one\nLine two", "three"), "Line one\nLine two three")
    }

    // MARK: WAV

    @MainActor
    func testWavHeaderIsSixteenKilohertzMonoPcm16() {
        let data = VoiceWav.header(sampleCount: 16_000)
        XCTAssertEqual(data.count, 44)
        XCTAssertEqual(text(data, 0, 4), "RIFF")
        XCTAssertEqual(u32(data, 4), 36 + 32_000)
        XCTAssertEqual(text(data, 8, 4), "WAVE")
        XCTAssertEqual(text(data, 12, 4), "fmt ")
        XCTAssertEqual(u32(data, 16), 16)
        XCTAssertEqual(u16(data, 20), 1)
        XCTAssertEqual(u16(data, 22), 1)
        XCTAssertEqual(u32(data, 24), 16_000)
        XCTAssertEqual(u32(data, 28), 32_000)
        XCTAssertEqual(u16(data, 32), 2)
        XCTAssertEqual(u16(data, 34), 16)
        XCTAssertEqual(text(data, 36, 4), "data")
        XCTAssertEqual(u32(data, 40), 32_000)
    }

    @MainActor
    func testWavEncodeWritesLittleEndianSamplesAfterTheHeader() {
        let data = VoiceWav.encode(pcm16: [0, 1, -1])
        XCTAssertEqual(data.count, 44 + 6)
        XCTAssertEqual(u16(data, 40), 6)
        XCTAssertEqual(u16(data, 44), 0)
        XCTAssertEqual(u16(data, 46), 1)
        XCTAssertEqual(u16(data, 48), 0xFFFF)
    }

    // MARK: Permission copy

    @MainActor
    func testPermissionCopyNamesThePlatformSettings() {
        #if os(macOS)
        XCTAssertTrue(VoiceDictationCopy.permissionDenied.contains("System Settings"))
        XCTAssertTrue(VoiceDictationCopy.permissionDenied.contains("Microphone"))
        #else
        XCTAssertTrue(VoiceDictationCopy.permissionDenied.contains("Settings"))
        XCTAssertTrue(VoiceDictationCopy.permissionDenied.contains("Microphone"))
        #endif
        XCTAssertNil(VoiceDictationCopy.permissionMessage(.granted))
        XCTAssertEqual(VoiceDictationCopy.permissionMessage(.denied), VoiceDictationCopy.permissionDenied)
        XCTAssertEqual(VoiceDictationCopy.permissionMessage(.restricted), VoiceDictationCopy.permissionRestricted)
    }

    @MainActor
    func testNearLimitWarningStartsTenSecondsBeforeTheCap() {
        XCTAssertNil(VoiceDictationCopy.nearLimitWarning(0))
        XCTAssertNil(VoiceDictationCopy.nearLimitWarning(109))
        XCTAssertEqual(VoiceDictationCopy.nearLimitWarning(110), "10 seconds left before the recording stops.")
        XCTAssertEqual(VoiceDictationCopy.nearLimitWarning(119), "1 second left before the recording stops.")
        XCTAssertNil(VoiceDictationCopy.nearLimitWarning(120))
        XCTAssertEqual(VoiceDictationCopy.elapsedLabel(0), "0:00")
        XCTAssertEqual(VoiceDictationCopy.elapsedLabel(7), "0:07")
        XCTAssertEqual(VoiceDictationCopy.elapsedLabel(125), "2:05")
    }

    // MARK: State machine

    @MainActor
    func testDeniedPermissionNeverStartsTheMicrophone() async {
        let capture = FakeCapture(url: directory.appendingPathComponent("a.wav"))
        capture.permission = .denied
        let resolver = FakeResolver()
        resolver.route = .appleSpeech(language: "en")
        let controller = makeController(capture: capture, resolver: resolver, transcriber: FakeTranscriber())

        await controller.begin()

        XCTAssertEqual(capture.started, 0)
        XCTAssertEqual(controller.phase, .idle)
        XCTAssertEqual(controller.lastError, VoiceDictationCopy.permissionDenied)
        XCTAssertFalse(controller.needsSpeechModel)
    }

    @MainActor
    func testNoRouteExplainsTheSetupStepAndDoesNotRecord() async {
        let capture = FakeCapture(url: directory.appendingPathComponent("a.wav"))
        let resolver = FakeResolver()
        let controller = makeController(capture: capture, resolver: resolver, transcriber: FakeTranscriber())

        await controller.begin()

        XCTAssertEqual(capture.started, 0)
        XCTAssertTrue(controller.needsSpeechModel)
        XCTAssertEqual(controller.lastError, VoiceDictationCopy.noModel)
        XCTAssertEqual(controller.phase, .failed(VoiceDictationCopy.noModel))
    }

    @MainActor
    func testRecordingTranscribesTrimsAndDeletesThePrivateFile() async {
        let file = directory.appendingPathComponent("dictation.wav")
        let capture = FakeCapture(url: file)
        let resolver = FakeResolver()
        resolver.route = .appleSpeech(language: "en")
        let transcriber = FakeTranscriber()
        transcriber.result = "  hello from the mic  "
        let controller = makeController(capture: capture, resolver: resolver, transcriber: transcriber)

        await controller.begin()
        XCTAssertEqual(controller.phase, .recording)
        XCTAssertEqual(controller.routeLabel, "Apple Speech")
        let text = await controller.finish()

        XCTAssertEqual(text, "hello from the mic")
        XCTAssertEqual(controller.phase, .idle)
        XCTAssertNil(controller.lastError)
        XCTAssertEqual(capture.stopped, 1)
        XCTAssertFalse(FileManager.default.fileExists(atPath: file.path))
        XCTAssertEqual(transcriber.calls.count, 1)
    }

    @MainActor
    func testEmptyTranscriptIsAnInlineErrorNotADraft() async {
        let file = directory.appendingPathComponent("dictation.wav")
        let capture = FakeCapture(url: file)
        let resolver = FakeResolver()
        resolver.route = .appleSpeech(language: "en")
        let transcriber = FakeTranscriber()
        transcriber.result = "   \n"
        let controller = makeController(capture: capture, resolver: resolver, transcriber: transcriber)

        await controller.begin()
        let text = await controller.finish()

        XCTAssertNil(text)
        XCTAssertEqual(controller.phase, .idle)
        XCTAssertEqual(controller.lastError, VoiceDictationCopy.noSpeech)
        XCTAssertFalse(FileManager.default.fileExists(atPath: file.path))
    }

    @MainActor
    func testCancelDiscardsCaptureAndRemovesTheFile() async {
        let file = directory.appendingPathComponent("dictation.wav")
        let capture = FakeCapture(url: file)
        let resolver = FakeResolver()
        resolver.route = .appleSpeech(language: "en")
        let controller = makeController(capture: capture, resolver: resolver, transcriber: FakeTranscriber())

        await controller.begin()
        XCTAssertTrue(FileManager.default.fileExists(atPath: file.path))
        controller.cancel()

        XCTAssertEqual(controller.phase, .idle)
        XCTAssertEqual(capture.discarded, 1)
        XCTAssertFalse(FileManager.default.fileExists(atPath: file.path))
    }

    @MainActor
    func testFinishWithoutBeginIsANoOp() async {
        let capture = FakeCapture(url: directory.appendingPathComponent("a.wav"))
        let resolver = FakeResolver()
        resolver.route = .appleSpeech(language: "en")
        let controller = makeController(capture: capture, resolver: resolver, transcriber: FakeTranscriber())

        let text = await controller.finish()

        XCTAssertNil(text)
        XCTAssertEqual(controller.phase, .idle)
        XCTAssertEqual(capture.stopped, 0)
    }

    @MainActor
    func testAppleFailureFallsBackToTheInstalledModelExactlyOnce() async {
        let file = directory.appendingPathComponent("dictation.wav")
        let capture = FakeCapture(url: file)
        let resolver = FakeResolver()
        let apple = VoiceTranscriptionRoute.appleSpeech(language: "en")
        let local = VoiceTranscriptionRoute.localModel(speechModel(), directory: directory)
        resolver.route = apple
        resolver.fallbackRoute = local
        let transcriber = FakeTranscriber()
        transcriber.failure = VoiceDictationError.engineUnavailable("no on-device assets")
        transcriber.failureOnlyFor = apple
        transcriber.result = "fallback text"
        let controller = makeController(capture: capture, resolver: resolver, transcriber: transcriber)

        await controller.begin()
        let text = await controller.finish()

        XCTAssertEqual(text, "fallback text")
        XCTAssertEqual(transcriber.calls, [apple, local])
        XCTAssertEqual(controller.routeLabel, "Parakeet Unified English")
    }

    @MainActor
    func testUnavailableAppleAndLocalBackendsNeverStartCapture() async {
        let capture = FakeCapture(url: directory.appendingPathComponent("dictation.wav"))
        let resolver = FakeResolver()
        let apple = VoiceTranscriptionRoute.appleSpeech(language: "en")
        let local = VoiceTranscriptionRoute.localModel(speechModel(), directory: directory)
        resolver.route = apple
        resolver.fallbackRoute = local
        let transcriber = FakeTranscriber()
        transcriber.preparationFailure = VoiceDictationError.engineUnavailable("engine unavailable")
        let controller = makeController(capture: capture, resolver: resolver, transcriber: transcriber)

        await controller.begin()

        XCTAssertEqual(transcriber.prepared, [apple, local])
        XCTAssertEqual(capture.started, 0)
        XCTAssertEqual(controller.phase, .failed("engine unavailable"))
    }

    @MainActor
    func testStartFailureIsReportedAndLeavesNoLiveCapture() async {
        let capture = FakeCapture(url: directory.appendingPathComponent("a.wav"))
        capture.startError = VoiceDictationError.noMicrophone
        let resolver = FakeResolver()
        resolver.route = .appleSpeech(language: "en")
        let controller = makeController(capture: capture, resolver: resolver, transcriber: FakeTranscriber())

        await controller.begin()

        XCTAssertEqual(controller.phase, .failed(VoiceDictationCopy.noMicrophone))
        XCTAssertEqual(controller.lastError, VoiceDictationCopy.noMicrophone)
    }

    private actor LeaseCounter {
        var acquisitions = 0
        var resumptions = 0
        func acquired() { acquisitions += 1 }
        func resumed() { resumptions += 1 }
        func counts() -> [Int] { [acquisitions, resumptions] }
    }

    @MainActor
    func testSpecialistLeaseIsTakenOnlyDuringLocalTranscriptionAndAlwaysResumed() async {
        let counter = LeaseCounter()
        let file = directory.appendingPathComponent("dictation.wav")
        let capture = FakeCapture(url: file)
        let resolver = FakeResolver()
        resolver.route = .localModel(speechModel(), directory: directory)
        let transcriber = FakeTranscriber()
        transcriber.result = "local words"
        let controller = makeController(capture: capture, resolver: resolver, transcriber: transcriber)
        controller.specialistLeaseProvider = {
            await counter.acquired()
            return SpecialistInferenceLease { await counter.resumed() }
        }

        await controller.begin()
        var counts = await counter.counts()
        XCTAssertEqual(counts, [0, 0])

        let text = await controller.finish()
        XCTAssertEqual(text, "local words")
        counts = await counter.counts()
        XCTAssertEqual(counts, [1, 1])

        transcriber.failure = VoiceDictationError.transcriptionFailed("boom")
        await controller.begin()
        let failed = await controller.finish()
        XCTAssertNil(failed)
        counts = await counter.counts()
        XCTAssertEqual(counts, [2, 2])
        _ = SpeechModelRuntime.shared.unloadNow()
    }

    @MainActor
    func testAppleSpeechNeverAcquiresSpecialistLease() async {
        let counter = LeaseCounter()
        let file = directory.appendingPathComponent("dictation.wav")
        let capture = FakeCapture(url: file)
        let resolver = FakeResolver()
        resolver.route = .appleSpeech(language: "en")
        let controller = makeController(capture: capture, resolver: resolver, transcriber: FakeTranscriber())
        controller.specialistLeaseProvider = {
            await counter.acquired()
            return SpecialistInferenceLease { await counter.resumed() }
        }

        await controller.begin()
        let text = await controller.finish()
        XCTAssertEqual(text, "hello")
        let counts = await counter.counts()
        XCTAssertEqual(counts, [0, 0])
    }

    // MARK: Hybrid gesture

    @MainActor
    func testQuickTapKeepsRecordingAndNextPressStops() {
        var gesture = VoiceGestureMachine()
        XCTAssertEqual(gesture.press(atMs: 1_000), .start)
        XCTAssertEqual(gesture.release(atMs: 1_000 + Int64(VoiceGestureMachine.defaultHoldThresholdMs) - 1), .keep)
        XCTAssertTrue(gesture.isRecording)
        XCTAssertTrue(gesture.isHandsFree)
        XCTAssertEqual(gesture.press(atMs: 5_000), .stop)
        XCTAssertFalse(gesture.isRecording)
    }

    @MainActor
    func testHeldReleaseStops() {
        var gesture = VoiceGestureMachine()
        XCTAssertEqual(gesture.press(atMs: 2_000), .start)
        XCTAssertEqual(gesture.release(atMs: 2_000 + Int64(VoiceGestureMachine.defaultHoldThresholdMs)), .stop)
        XCTAssertFalse(gesture.isRecording)
    }

    @MainActor
    func testGestureThresholdIsConfigurable() {
        var gesture = VoiceGestureMachine(holdThresholdMs: 80)
        XCTAssertEqual(gesture.press(atMs: 0), .start)
        XCTAssertEqual(gesture.release(atMs: 79), .keep)
        gesture.reset()
        XCTAssertEqual(gesture.press(atMs: 0), .start)
        XCTAssertEqual(gesture.release(atMs: 80), .stop)
    }

    @MainActor
    func testAssistiveActivationToggles() {
        var gesture = VoiceGestureMachine()
        XCTAssertEqual(gesture.toggle(), .start)
        XCTAssertTrue(gesture.isHandsFree)
        XCTAssertEqual(gesture.toggle(), .stop)
        XCTAssertFalse(gesture.isRecording)
        XCTAssertEqual(gesture.cancel(), .cancel)
    }

    @MainActor
    func testPermissionDeferralContinuesInTapToStopModeAndIgnoresTheRelease() {
        var gesture = VoiceGestureMachine()
        _ = gesture.press(atMs: 0)
        XCTAssertEqual(gesture.permissionDeferred(), .keep)
        XCTAssertEqual(gesture.release(atMs: 10), .none)
        XCTAssertTrue(gesture.isRecording)
        XCTAssertEqual(gesture.toggle(), .stop)
    }

    @MainActor
    func testQuickReleaseBeforeCaptureKeepsRecordingButHeldReleaseDoesNot() {
        var gesture = VoiceGestureMachine()
        _ = gesture.press(atMs: 0)
        XCTAssertEqual(gesture.release(atMs: 40), .keep)
        XCTAssertTrue(gesture.isRecording)

        gesture.reset()
        _ = gesture.press(atMs: 0)
        XCTAssertEqual(gesture.release(atMs: 500), .stop)
        XCTAssertFalse(gesture.isRecording)
    }

    // MARK: Speech model idle unload

    @MainActor
    func testIdleTimerUnloadsAfterTheSelectedTimeout() {
        var state = SpeechModelLifecycleState(timeout: .twoMinutes)
        XCTAssertEqual(state.beginUse(now: 0), .needsLoad)
        XCTAssertEqual(state.endUse(now: 10), .scheduled(120))
        XCTAssertEqual(state.timerFired(now: 129), .none)
        XCTAssertTrue(state.isLoaded)
        XCTAssertEqual(state.timerFired(now: 130), .unloaded)
        XCTAssertFalse(state.isLoaded)
    }

    @MainActor
    func testNewDictationResetsTheIdleTimer() {
        var state = SpeechModelLifecycleState(timeout: .fiveMinutes)
        _ = state.beginUse(now: 0)
        _ = state.endUse(now: 1)
        _ = state.beginUse(now: 100)
        XCTAssertEqual(state.endUse(now: 101), .scheduled(300))
        XCTAssertEqual(state.timerFired(now: 400), .none)
        XCTAssertEqual(state.timerFired(now: 401), .unloaded)
    }

    @MainActor
    func testUnloadIsDeferredWhileATranscriptionIsInUse() {
        var state = SpeechModelLifecycleState(timeout: .fiveMinutes)
        _ = state.beginUse(now: 0)
        XCTAssertEqual(state.unloadNow(), .deferred)
        XCTAssertTrue(state.isLoaded)
        XCTAssertEqual(state.endUse(now: 1), .unloaded)
        XCTAssertFalse(state.isLoaded)
    }

    @MainActor
    func testImmediatelyUnloadsAtTheEndOfUse() {
        var state = SpeechModelLifecycleState(timeout: .immediately)
        _ = state.beginUse(now: 0)
        XCTAssertEqual(state.endUse(now: 1), .unloaded)
        XCTAssertFalse(state.isLoaded)
    }

    @MainActor
    func testNeverKeepsTheModelLoaded() {
        var state = SpeechModelLifecycleState(timeout: .never)
        _ = state.beginUse(now: 0)
        XCTAssertEqual(state.endUse(now: 1), .none)
        XCTAssertTrue(state.isLoaded)
        XCTAssertEqual(state.timerFired(now: 10_000), .none)
    }

    @MainActor
    func testIdleTimerThatFiresDuringUseDefersUntilTheEnd() {
        var state = SpeechModelLifecycleState(timeout: .twoMinutes)
        _ = state.beginUse(now: 0)
        _ = state.endUse(now: 1)
        _ = state.beginUse(now: 50)
        XCTAssertEqual(state.timerFired(now: 200), .none)
        XCTAssertTrue(state.pendingUnload)
        XCTAssertEqual(state.endUse(now: 201), .unloaded)
    }

    // MARK: Catalog and routing

    @MainActor
    func testRecommendedModelPrefersAnExactLanguageOverWildcard() throws {
        let catalog = try SpeechModelCatalog.bundled()
        XCTAssertEqual(VoiceSpeechModels.recommended(language: "en", catalog: catalog)?.id, "parakeet_unified_en")
        XCTAssertEqual(VoiceSpeechModels.recommended(language: "ru", catalog: catalog)?.id, "gigaam_v3")
        XCTAssertEqual(VoiceSpeechModels.recommended(language: "fr", catalog: catalog)?.id, "cohere_transcribe")
    }

    @MainActor
    func testInstalledModelsRequireTheExactCatalogByteCount() throws {
        let model = speechModel(bytes: 8)
        let catalog = catalog(models: [model])
        try Data(repeating: 1, count: 8).write(to: directory.appendingPathComponent("\(model.id).gguf"))
        XCTAssertEqual(VoiceSpeechModels.installed(in: directory, catalog: catalog).map(\.id), [model.id])

        try Data(repeating: 1, count: 7).write(to: directory.appendingPathComponent("\(model.id).gguf"))
        XCTAssertTrue(VoiceSpeechModels.installed(in: directory, catalog: catalog).isEmpty)
    }

    @MainActor
    func testResolverPrefersAppleSpeechWithoutTouchingInstalledModels() async {
        let model = speechModel(bytes: 8)
        try? Data(repeating: 1, count: 8).write(to: directory.appendingPathComponent("\(model.id).gguf"))
        let resolver = SystemVoiceRouteResolver(
            directory: directory,
            catalog: catalog(models: [model]),
            appleAvailable: true
        )
        let route = await resolver.resolve()
        guard let route, case .appleSpeech = route else {
            return XCTFail("Expected Apple Speech, got \(String(describing: route))")
        }
    }

    @MainActor
    func testResolverFallsBackToAnInstalledHexModelWhenAppleSpeechIsUnavailable() async {
        let model = speechModel(bytes: 8)
        try? Data(repeating: 1, count: 8).write(to: directory.appendingPathComponent("\(model.id).gguf"))
        let resolver = SystemVoiceRouteResolver(
            directory: directory,
            catalog: catalog(models: [model]),
            appleAvailable: false
        )
        let route = await resolver.resolve()
        guard let route, case .localModel(let picked, _) = route else {
            return XCTFail("Expected a local model, got \(String(describing: route))")
        }
        XCTAssertEqual(picked.id, model.id)
    }

    @MainActor
    func testAppleSpeechModelIsNeverOfferedAsARunnablePhoneModel() throws {
        let catalog = try SpeechModelCatalog.bundled()
        let installed = VoiceSpeechModels.installed(in: directory, catalog: catalog)
        XCTAssertFalse(installed.contains { $0.model.id == "apple_speech" })
        XCTAssertNotEqual(VoiceSpeechModels.recommended(language: "en", catalog: catalog)?.engine, "apple_speech")
    }

    // MARK: Helpers

    private func text(_ data: Data, _ offset: Int, _ count: Int) -> String {
        String(decoding: data[data.startIndex + offset ..< data.startIndex + offset + count], as: UTF8.self)
    }

    private func u16(_ data: Data, _ offset: Int) -> UInt16 {
        let start = data.startIndex + offset
        return UInt16(data[start]) | UInt16(data[start + 1]) << 8
    }

    private func u32(_ data: Data, _ offset: Int) -> UInt32 {
        let start = data.startIndex + offset
        return UInt32(data[start])
            | UInt32(data[start + 1]) << 8
            | UInt32(data[start + 2]) << 16
            | UInt32(data[start + 3]) << 24
    }
}
