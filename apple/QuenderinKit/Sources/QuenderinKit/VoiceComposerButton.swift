#if canImport(SwiftUI)
import SwiftUI
#if os(macOS)
import AppKit
#elseif canImport(UIKit)
import UIKit
#endif

/// The composer mic. Press and hold to record, release to transcribe; VoiceOver activation
/// toggles recording so the control never requires a precise drag.
@MainActor
struct VoiceComposerMic: View {
    @ObservedObject var voice: VoiceDictationController
    let palette: QuenderinPalette
    let disabled: Bool
    let onTranscript: @MainActor (String) -> Void
    let onSetup: @MainActor () -> Void

    @GestureState private var holding = false
    @State private var pressing = false
    @State private var gesture = VoiceGestureMachine()

    var body: some View {
        icon
            .frame(width: 34, height: 34)
            .contentShape(Circle())
            .opacity(disabled ? 0.45 : 1)
            .gesture(pressGesture)
            .accessibilityElement(children: .ignore)
            .accessibilityAddTraits(.isButton)
            .accessibilityLabel(accessibilityLabel)
            .accessibilityValue(voice.statusText ?? "")
            .accessibilityHint(VoiceDictationCopy.holdHint)
            .accessibilityAction { toggle() }
            .onChange(of: holding) { isHolding in
                guard !isHolding else { return }
                Task { @MainActor in
                    // A cancelled gesture resets GestureState without calling onEnded.
                    if pressing && !holding {
                        pressing = false
                        if gesture.isRecording {
                            gesture.cancel()
                            voice.cancel()
                        }
                    }
                }
            }
            .onChange(of: voice.phase.isRecording) { recording in
                // The two-minute cap and a remote cancel both end capture without a release.
                if !recording && !voice.phase.isBusy {
                    gesture.reset()
                    pressing = false
                }
            }
    }

    @ViewBuilder
    private var icon: some View {
        let recording = voice.phase.isRecording
        ZStack {
            if recording {
                Circle().fill(.red)
            } else {
                Color.clear.glassChrome(in: Circle())
            }
            switch voice.phase {
            case .transcribing:
                ProgressView()
                    .controlSize(.small)
                    .tint(palette.primary)
            case .recording:
                Image(systemName: "stop.fill")
                    .font(.system(size: 12, weight: .bold))
                    .foregroundStyle(.white)
            case .idle, .requestingPermission, .failed:
                Image(systemName: voice.permission == .denied || voice.permission == .restricted ? "mic.slash" : "mic")
                    .font(.system(size: 16, weight: .medium))
                    .foregroundStyle(palette.onSurfaceVariant)
            }
        }
    }

    private var pressGesture: some Gesture {
        DragGesture(minimumDistance: 0)
            .updating($holding) { _, isHolding, _ in isHolding = true }
            .onChanged { _ in
                guard !disabled, !pressing else { return }
                pressing = true
                switch gesture.press(atMs: nowMs()) {
                case .start: beginRecording()
                case .stop: finishAndAppend()
                default: break
                }
            }
            .onEnded { _ in
                guard pressing else { return }
                pressing = false
                switch gesture.release(atMs: nowMs()) {
                case .stop: finishAndAppend()
                case .keep: break // recorded less than the hold threshold: continue hands-free
                default: break
                }
            }
    }

    private var accessibilityLabel: String {
        switch voice.phase {
        case .recording: return "Stop recording"
        case .transcribing: return "Transcribing"
        case .requestingPermission: return "Allow microphone access"
        case .failed: return "Try voice dictation again"
        case .idle: return VoiceDictationCopy.hold
        }
    }

    private func toggle() {
        guard !disabled else { return }
        switch gesture.toggle() {
        case .start: beginRecording()
        case .stop: finishAndAppend()
        default: break
        }
    }

    private func beginRecording() {
        guard !disabled else { return }
        Task {
            await voice.begin(onAutoStop: { text in
                gesture.reset()
                onTranscript(text)
            })
            if voice.needsSpeechModel { onSetup() }
            // A push-to-talk release can land before the microphone permission or model
            // preparation finishes. Do not keep a capture the user already ended.
            if !gesture.isRecording {
                if voice.phase.isRecording || voice.phase.isBusy { voice.cancel() }
            } else if !voice.phase.isRecording && !voice.phase.isBusy {
                gesture.reset()
            }
        }
    }

    private func finishAndAppend() {
        Task {
            if let text = await voice.finish() {
                onTranscript(text)
            }
        }
    }

    private func nowMs() -> Int64 {
        Int64(Date().timeIntervalSince1970 * 1000)
    }
}

/// One compact line above the composer: elapsed time, transcription, or the reason nothing
/// happened. Errors stay inline so the mic never silently does nothing.
@MainActor
struct VoiceComposerStatus: View {
    @ObservedObject var voice: VoiceDictationController
    let palette: QuenderinPalette

    let onSetup: () -> Void

    var body: some View {
        if let message = voice.statusText, !message.isEmpty {
            HStack(spacing: 6) {
                if voice.phase.isBusy {
                    ProgressView().controlSize(.mini)
                } else if case .failed = voice.phase {
                    Image(systemName: "exclamationmark.circle.fill")
                }
                Text(message)
                    .font(.caption)
                    .foregroundStyle(palette.onSurfaceVariant)
                    .fixedSize(horizontal: false, vertical: true)
                if voice.needsSpeechModel {
                    Button("Voice setup", action: onSetup)
                        .font(.caption.weight(.semibold))
                        .buttonStyle(.plain)
                        .foregroundStyle(palette.primary)
                }
                if voice.lastError != nil, !voice.needsSpeechModel {
                    Button {
                        voice.dismissError()
                    } label: {
                        Image(systemName: "xmark.circle.fill")
                    }
                    .buttonStyle(.plain)
                    .foregroundStyle(palette.onSurfaceVariant)
                    .accessibilityLabel("Dismiss voice message")
                }
                Spacer(minLength: 0)
            }
            .padding(.horizontal, 6)
        }
    }
}

/// Shared setup for composer dictation and Settings.
@MainActor
struct VoiceSetupSheet: View {
    @Environment(\.dismiss) private var dismiss
    @Environment(\.colorScheme) private var scheme
    @State private var installed: [VoiceInstalledSpeechModel] = []
    @State private var recommended: SpeechModel?
    @State private var loadError: String?
    @State private var operationError: String?
    @State private var progress: Double?
    @State private var operation: Task<Void, Never>?
    @State private var network = LiveNetworkMonitor()
    @ObservedObject private var settings = AppSettings.shared
    @ObservedObject private var transcripts = TranscriptHistoryStore.shared
    @ObservedObject private var modelRuntime = SpeechModelRuntime.shared
    @State private var copyNotice: String?
    private let installer = VoiceModelInstaller()
    private let engineAvailable = NativeSpeechEngine().available

    var body: some View {
        let p = QuenderinPalette.of(scheme)
        NavigationStack {
            ScrollView {
                VStack(alignment: .leading, spacing: 18) {
                    Text("Talk instead of typing")
                        .font(.title2.weight(.semibold))
                        .foregroundStyle(p.onSurface)
                    Text("Hold the mic in the chat composer, speak, and release. The transcript is added to your message on this device. Nothing is sent until you tap Send.")
                        .font(.callout)
                        .foregroundStyle(p.onSurfaceVariant)
                        .fixedSize(horizontal: false, vertical: true)

                    systemCard(p)
                    localCard(p)
                    memoryCard(p)
                    historyCard(p)

                    Text("Speech stays on this device. Quenderin does not upload recordings.")
                        .font(.footnote)
                        .foregroundStyle(p.onSurfaceVariant)
                        .fixedSize(horizontal: false, vertical: true)
                }
                .padding(20)
                .frame(maxWidth: 560, alignment: .leading)
            }
            .background(p.background)
            .navigationTitle("Voice")
            .toolbar {
                ToolbarItem(placement: .confirmationAction) {
                    Button("Done") { dismiss() }
                }
            }
        }
        #if os(macOS)
        .frame(minWidth: 440, minHeight: 540)
        #endif
        .onAppear(perform: load)
        .onDisappear { operation?.cancel() }
    }

    @ViewBuilder
    private func systemCard(_ p: QuenderinPalette) -> some View {
        VStack(alignment: .leading, spacing: 6) {
            Label("Apple Speech", systemImage: "apple.logo")
                .font(.headline)
                .foregroundStyle(p.onSurface)
            if AppleSpeechAvailability.isOnDeviceAvailable {
                Label("Ready on this device — no download.", systemImage: "checkmark.circle.fill")
                    .font(.callout)
                    .foregroundStyle(p.status)
                Text("Uses the system's on-device speech recognition for your language.")
                    .font(.footnote)
                    .foregroundStyle(p.onSurfaceVariant)
            } else {
                Label("Not available for this language right now.", systemImage: "exclamationmark.circle")
                    .font(.callout)
                    .foregroundStyle(.orange)
                Text("Check Speech Recognition permissions and on-device dictation availability in Settings.")
                    .font(.footnote)
                    .foregroundStyle(p.onSurfaceVariant)
            }
        }
        .padding(14)
        .frame(maxWidth: .infinity, alignment: .leading)
        .background(p.surfaceVariant, in: RoundedRectangle(cornerRadius: 12))
    }

    @ViewBuilder
    private func localCard(_ p: QuenderinPalette) -> some View {
        VStack(alignment: .leading, spacing: 8) {
            Label("Local speech model", systemImage: "waveform")
                .font(.headline)
                .foregroundStyle(p.onSurface)
            if let loadError {
                Text(loadError)
                    .font(.footnote)
                    .foregroundStyle(.orange)
            }
            ForEach(installed) { item in
                Label(item.model.label, systemImage: "checkmark.circle.fill")
                    .font(.callout)
                Text(item.sizeLabel)
                    .font(.footnote)
                    .foregroundStyle(p.onSurfaceVariant)
                Button("Remove model", role: .destructive) { remove(item.model) }
                    .disabled(operation != nil)
            }
            if let recommended, !installed.contains(where: { $0.id == recommended.id }) || progress != nil {
                Text(recommended.label)
                    .font(.callout.weight(.medium))
                Text("\(ByteCountFormatter.string(fromByteCount: recommended.bytes ?? 0, countStyle: .file)) · \(recommended.license)")
                    .font(.footnote)
                    .foregroundStyle(p.onSurfaceVariant)
                if let progress {
                    ProgressView(value: progress) {
                        if progress >= 1 {
                            Text("Verifying speech model…")
                        } else {
                            Text("Downloading speech model…")
                        }
                    } currentValueLabel: {
                        if progress < 1 { Text(progress, format: .percent.precision(.fractionLength(0))) }
                    }
                    Button("Cancel download") { operation?.cancel() }
                } else {
                    Button(operationError == nil ? "Get a speech model" : "Retry") { install(recommended) }
                        .buttonStyle(.borderedProminent)
                        .disabled(operation != nil || !engineAvailable)
                }
            }
            if !engineAvailable {
                Text("This build does not include the local speech engine.")
                    .font(.footnote)
                    .foregroundStyle(p.onSurfaceVariant)
            }
            if let operationError {
                Text(operationError)
                    .font(.footnote)
                    .foregroundStyle(.orange)
            }
        }
        .padding(14)
        .frame(maxWidth: .infinity, alignment: .leading)
        .background(p.surfaceVariant, in: RoundedRectangle(cornerRadius: 12))
    }

    @ViewBuilder
    private func memoryCard(_ p: QuenderinPalette) -> some View {
        VStack(alignment: .leading, spacing: 8) {
            Label("Speech model memory", systemImage: "memorychip")
                .font(.headline)
                .foregroundStyle(p.onSurface)
            Picker("Unload model", selection: Binding(
                get: { modelRuntime.timeout },
                set: { modelRuntime.setTimeout($0) }
            )) {
                ForEach(SpeechUnloadTimeout.allCases) { timeout in
                    Text(timeout.label).tag(timeout)
                }
            }
            .font(.callout)
            Text(modelRuntime.isLoaded
                 ? "The local speech model is loaded. It unloads automatically after the selected idle time."
                 : "No local speech model is loaded right now.")
                .font(.footnote)
                .foregroundStyle(p.onSurfaceVariant)
            Button("Unload model") { voidUnload() }
                .disabled(!modelRuntime.isLoaded)
                .font(.callout)
        }
        .padding(14)
        .frame(maxWidth: .infinity, alignment: .leading)
        .background(p.surfaceVariant, in: RoundedRectangle(cornerRadius: 12))
    }

    private func voidUnload() {
        Task {
            guard modelRuntime.inUse == 0 else {
                _ = modelRuntime.unloadNow()
                return
            }
            // Chat inference is the only other model owner; unload through the same lease.
            let lease: SpecialistInferenceLease?
            if let provider = modelRuntime.leaseProvider {
                lease = try? await provider()
            } else {
                lease = nil
            }
            _ = modelRuntime.unloadNow()
            if let lease {
                await Task.detached { try? await lease.resume() }.value
            }
        }
    }

    @ViewBuilder
    private func historyCard(_ p: QuenderinPalette) -> some View {
        VStack(alignment: .leading, spacing: 8) {
            Label("Recent transcripts", systemImage: "clock.arrow.circlepath")
                .font(.headline)
                .foregroundStyle(p.onSurface)
            Toggle("Keep recent transcripts", isOn: Binding(
                get: { transcripts.enabled },
                set: { transcripts.setEnabled($0); copyNotice = nil }
            ))
            .font(.callout)
            Text(transcripts.enabled
                 ? "\(transcripts.entries.count) kept on this device · newest first · up to 20."
                 : "History is off. Dictation still works; transcripts are not kept.")
                .font(.footnote)
                .foregroundStyle(p.onSurfaceVariant)
            HStack(spacing: 12) {
                Button("Copy last transcript") { copyLastTranscript() }
                    .disabled(transcripts.lastText == nil)
                if !transcripts.entries.isEmpty {
                    Button("Clear history", role: .destructive) {
                        transcripts.clear()
                        copyNotice = "Transcript history cleared."
                    }
                }
            }
            .font(.callout)
            if let copyNotice {
                Text(copyNotice)
                    .font(.footnote)
                    .foregroundStyle(p.onSurfaceVariant)
            }
        }
        .padding(14)
        .frame(maxWidth: .infinity, alignment: .leading)
        .background(p.surfaceVariant, in: RoundedRectangle(cornerRadius: 12))
    }

    private func copyLastTranscript() {
        guard let text = transcripts.lastText else { return }
        #if os(macOS)
        NSPasteboard.general.clearContents()
        _ = NSPasteboard.general.setString(text, forType: .string)
        #elseif canImport(UIKit)
        UIPasteboard.general.string = text
        #endif
        copyNotice = "Copied the last transcript."
    }

    private func install(_ model: SpeechModel) {
        guard operation == nil else { return }
        operationError = nil
        progress = 0
        let policy = settings.downloadPolicy
        let status = network.status
        operation = Task {
            defer { progress = nil; operation = nil }
            do {
                for try await event in installer.install(model, policy: policy, network: status) {
                    switch event {
                    case .progress(let fraction): progress = fraction
                    case .finished: load()
                    }
                }
            } catch {
                if !Task.isCancelled { operationError = error.localizedDescription }
            }
        }
    }

    private func remove(_ model: SpeechModel) {
        guard operation == nil else { return }
        operationError = nil
        operation = Task {
            defer { operation = nil }
            do {
                try await installer.remove(model)
                load()
            } catch {
                if !Task.isCancelled { operationError = error.localizedDescription }
            }
        }
    }

    private func load() {
        do {
            let catalog = try SpeechModelCatalog.bundled()
            installed = VoiceSpeechModels.installed(in: installer.directory, catalog: catalog)
            recommended = VoiceSpeechModels.recommended(language: "en", catalog: catalog)
            loadError = nil
        } catch {
            loadError = error.localizedDescription
        }
    }
}
#endif
