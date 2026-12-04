#if canImport(SwiftUI)
import SwiftUI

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
                        voice.cancel()
                    }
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
                Task {
                    guard pressing else { return }
                    await voice.begin(onAutoStop: onTranscript)
                    if voice.needsSpeechModel { onSetup() }
                }
            }
            .onEnded { _ in
                guard pressing else { return }
                pressing = false
                Task {
                    if let text = await voice.finish() {
                        onTranscript(text)
                    }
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
        Task {
            if voice.phase.isRecording {
                if let text = await voice.finish() { onTranscript(text) }
                return
            }
            if voice.phase == .idle || voice.phase.isFailed {
                await voice.begin(onAutoStop: onTranscript)
                if voice.needsSpeechModel { onSetup() }
            }
        }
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
