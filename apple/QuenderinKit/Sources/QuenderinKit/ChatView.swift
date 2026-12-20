#if canImport(SwiftUI)
import SwiftUI
import UniformTypeIdentifiers

/// The chat screen. Themed message bubbles with speaker-side tails, a pill composer with a circular
/// send button, a typing indicator, and an empty state — the SwiftUI twin of Android's redesigned
/// `ChatScreen`, built on the shared `QuenderinPalette` / `BubbleShape` tokens. Tokens land in the
/// assistant bubble live as they stream.
@MainActor
public struct ChatView: View {
    @ObservedObject private var model: ChatModel
    @ObservedObject private var settings = AppSettings.shared
    @ObservedObject private var automatic = AutomaticModelPreferences.shared
    @ObservedObject private var composer: ChatComposerState
    @State private var suggestionDismissed = false
    /// The last sent message when it read as a computer task — drives the "Run it with the
    /// Agent" handoff bar above the composer (see `ActionIntent`). Cleared on tap or dismiss.
    @State private var agentSuggestion: String?
    @State private var showAttachPicker = false
    @State private var showThisChat = false
    @State private var showModelPicker = false
    /// Streaming auto-follows ONLY while true. Bool + hysteresis only — never continuous
    /// CGFloat scroll metrics (those force a full body rebuild every wheel tick).
    @State private var nearBottom = true
    /// Global-space bottom edge of the chat viewport and top of the end-of-transcript sentinel (iOS)
    /// — see `ViewportBottomKey` / `BottomEdgeKey`; `updateNearBottom()` compares them.
    @State private var viewportBottomY: CGFloat = 0
    @State private var sentinelTopY: CGFloat = .infinity

    /// How far BELOW the visible bottom the end of the transcript sits (≤ 0 = on screen).
    /// Hysteresis: enter near < 80, leave far > 220 (no flip-flop at the edge). No verdict until
    /// both measurements exist.
    @MainActor private func updateNearBottom() {
        guard viewportBottomY > 0, sentinelTopY.isFinite else { return }
        let below = sentinelTopY - viewportBottomY
        let isNear = nearBottom ? (below < 220) : (below < 80)
        if isNear != nearBottom { nearBottom = isNear }
    }
    /// Throttle stream-follow scrollTo so token-by-token follow doesn't fight the wheel.
    @State private var lastStreamFollowAt = Date.distantPast
    @Environment(\.scenePhase) private var scenePhase
    @Environment(\.colorScheme) private var scheme
    @Environment(\.accessibilityReduceMotion) private var reduceMotion
    @FocusState private var composerFocused: Bool

    /// The loaded model + a switch action — when provided, the router can suggest a better
    /// installed model for a NEW chat's first message (a tappable chip, never a silent swap).
    private let activeModel: ModelEntry?
    private let onSwitchModel: ((ModelEntry) -> Void)?
    /// When set, this conversation's appearance overrides (ChatPrefsStore) beat the globals.
    private let conversationID: String?
    /// Gated vision-in-chat dependencies (unused while `FeatureFlags.visionInChat` is `false`).
    private let visionEngine: any VisionInferencePort
    private let visionInstaller: VisionModelInstaller
    private let visionBudget: @Sendable () -> ImageResourceBudget
    private let suspendForSpecialist: @Sendable () async throws -> SpecialistInferenceLease
    @State private var installedVisionModel: VisionModelDescriptor?
    @State private var pendingImageURL: URL?
    @State private var pendingImageLabel: String?
    @State private var visionBusy = false
    @State private var visionTask: Task<Void, Never>?
    @ObservedObject private var chatPrefs = ChatPrefsStore.shared
    /// Hold-to-talk dictation. Idle until the mic is pressed; nothing is captured on appear.
    @StateObject private var voice = VoiceDictationController()
    @State private var showVoiceSetup = false

    public init(
        model: ChatModel,
        activeModel: ModelEntry? = nil,
        onSwitchModel: ((ModelEntry) -> Void)? = nil,
        conversationID: String? = nil,
        visionEngine: any VisionInferencePort = NativeVisionEngine(),
        visionInstaller: VisionModelInstaller = VisionModelInstaller(),
        visionBudget: @escaping @Sendable () -> ImageResourceBudget = { .current() },
        suspendForSpecialist: @escaping @Sendable () async throws -> SpecialistInferenceLease = {
            throw VisionWorkflowError.invalid("The app has not supplied exclusive specialist engine coordination.")
        }
    ) {
        self.model = model
        self.composer = model.composer
        self.activeModel = activeModel
        self.onSwitchModel = onSwitchModel
        self.conversationID = conversationID
        self.visionEngine = visionEngine
        self.visionInstaller = visionInstaller
        self.visionBudget = visionBudget
        self.suspendForSpecialist = suspendForSpecialist
    }

    private var visionInChatEnabled: Bool {
        FeatureFlags.visionInChatAvailable(
            flag: FeatureFlags.visionInChat,
            runtimeAvailable: visionEngine.visionAvailable,
            modelInstalled: installedVisionModel != nil
        )
    }

    /// This chat's font: per-conversation override where present, the Settings default otherwise.
    private var effectiveChatFont: Font {
        guard let id = conversationID else { return settings.chatFont }
        let style = chatPrefs.fontStyle(for: id).flatMap(AppSettings.ChatFontStyle.init(rawValue:))
            ?? settings.chatFontStyle
        let size = chatPrefs.fontSize(for: id).flatMap(AppSettings.ChatFontSize.init(rawValue:))
            ?? settings.chatFontSize
        return .system(size: size.points, design: style.design)
    }

    /// Router suggestion for the drafted FIRST message: only in an empty chat, only when the
    /// pick differs from the loaded model, and only from what's actually installed.
    private var routeSuggestion: (decision: RouteDecision, entry: ModelEntry)? {
        guard settings.suggestBestModel, !automatic.enabled, !suggestionDismissed,
              let active = activeModel, onSwitchModel != nil,
              model.messages.isEmpty, composer.draft.trimmingCharacters(in: .whitespaces).count >= 12 else { return nil }
        let installed = ModelManager(
            storage: OnboardingModel.defaultModelStorage(),
            activeModelID: active.id
        ).installed().map(\.model)
        guard installed.count > 1,
              let decision = ModelRouter.route(prompt: composer.draft, installed: installed),
              decision.modelID != active.id,
              let entry = installed.first(where: { $0.id == decision.modelID }) else { return nil }
        return (decision, entry)
    }

    // Mirrors the Send button's .disabled guard so Return-to-send adds no new behavior.
    private func send() {
        suggestionDismissed = false
        let prompt = composer.draft.trimmingCharacters(in: .whitespaces)
        let hasPendingImage = visionInChatEnabled && pendingImageURL != nil && installedVisionModel != nil
        // Documents alone are a legitimate send ("summarize this file" with no extra words).
        guard !prompt.isEmpty || !composer.pendingDocuments.isEmpty || hasPendingImage,
              !model.isGenerating, !visionBusy else { return }
        composerFocused = true   // Return-to-send must not drop keyboard focus mid-conversation

        if hasPendingImage {
            sendVision(prompt: prompt)
            return
        }

        let documents = composer.pendingDocuments

        // Computer task → educate + handoff button. Do NOT call the model (it only produces
        // "I cannot fulfill…" walls). Code owns the path so the user always gets a real CTA.
        if ActionIntent.looksLikeComputerTask(prompt) {
            composer.pendingDocuments = []; composer.attachmentNotice = nil; composer.draft = ""
            agentSuggestion = prompt
            model.recordGuidedTurn(userText: prompt, documents: documents,
                                   assistantText: ActionIntent.localizedGuidedReply())
            return
        }
        agentSuggestion = nil
        let submittedDraft = composer.draft
        Task {
            await model.send(
                prompt,
                documents: documents,
                model: activeModel,
                thinkingMode: settings.thinkingMode,
                replyAsJSON: settings.replyAsJSON,
                onAccepted: {
                    if composer.draft == submittedDraft { composer.draft = "" }
                    if composer.pendingDocuments == documents { composer.pendingDocuments = [] }
                    composer.attachmentNotice = nil
                }
            )
        }
    }

    /// Gated still-image route (never active while `FeatureFlags.visionInChat` is `false`).
    /// Respects the vision memory gate and the exclusive specialist lease before appending the reply.
    private func sendVision(prompt: String) {
        guard visionInChatEnabled, let imageURL = pendingImageURL, let descriptor = installedVisionModel else { return }
        let question = prompt.isEmpty ? "Describe this image." : prompt
        let imageLabel = pendingImageLabel ?? imageURL.lastPathComponent
        let submittedDraft = composer.draft
        composer.draft = ""
        composer.attachmentNotice = nil
        pendingImageURL = nil
        pendingImageLabel = nil
        visionBusy = true
        visionTask = Task {
            defer {
                visionBusy = false
                visionTask = nil
                try? FileManager.default.removeItem(at: imageURL)
            }
            do {
                let lease = try await suspendForSpecialist()
                let answerResult: Result<String, Error>
                do {
                    try Task.checkCancellation()
                    let files = try await visionInstaller.verify(descriptor, budget: visionBudget())
                    try Task.checkCancellation()
                    let fresh = visionBudget()
                    try VisionModelInstaller.checkResources(
                        descriptor,
                        memory: fresh.availableMemoryBytes,
                        disk: fresh.freeDiskBytes
                    )
                    answerResult = .success(try await visionEngine.answer(
                        model: descriptor,
                        modelURL: files.modelURL,
                        projectorURL: files.projectorURL,
                        imageURL: imageURL,
                        prompt: question,
                        availableMemoryBytes: fresh.availableMemoryBytes
                    ))
                } catch {
                    answerResult = .failure(error)
                }
                do {
                    try await Task.detached { try await lease.resume() }.value
                } catch {
                    throw VisionWorkflowError.invalid(
                        "Vision stopped, but the previous text model could not be restored. Retry text-model setup. \(String(error.localizedDescription.prefix(512)))"
                    )
                }
                let reply = try answerResult.get()
                try Task.checkCancellation()
                let trimmedReply = reply.trimmingCharacters(in: .whitespacesAndNewlines)
                guard !trimmedReply.isEmpty else {
                    throw VisionWorkflowError.invalid("The vision runtime did not return a complete answer.")
                }
                model.recordGuidedTurn(
                    userText: "[\(imageLabel)] \(question)",
                    assistantText: trimmedReply
                )
            } catch is CancellationError {
                if composer.draft.isEmpty { composer.draft = submittedDraft }
                composer.attachmentNotice = "Vision request cancelled."
            } catch {
                if composer.draft.isEmpty { composer.draft = submittedDraft }
                composer.attachmentNotice = String(error.localizedDescription.prefix(512))
            }
        }
    }

    private func cancelVision() {
        visionTask?.cancel()
        visionEngine.cancel()
    }

    private func clearPendingImage() {
        if let old = pendingImageURL {
            try? FileManager.default.removeItem(at: old)
        }
        pendingImageURL = nil
        pendingImageLabel = nil
    }

    private func refreshInstalledVisionModel() async {
        guard FeatureFlags.visionInChat, visionEngine.visionAvailable else { return }
        for descriptor in VisionModels.all {
            if await visionInstaller.hasComponents(descriptor) {
                installedVisionModel = descriptor
                return
            }
        }
        installedVisionModel = nil
    }

    /// Latest computer-task handoff target — O(n) once per body, not O(n²) per bubble.
    private var latestHandoff: (assistantID: UUID, goal: String)? {
        let msgs = model.messages
        guard msgs.count >= 2 else { return nil }
        for i in stride(from: msgs.count - 1, through: 1, by: -1) {
            guard msgs[i].role == .assistant, msgs[i - 1].role == .user else { continue }
            let goal = msgs[i - 1].text
            if ActionIntent.looksLikeComputerTask(goal) {
                return (msgs[i].id, goal)
            }
        }
        return nil
    }

    private func runWithAgent(_ goal: String) {
        agentSuggestion = nil
        AgentHandoff.shared.send(goal)
    }

    private func regenerate(from prompt: String, documents: [AttachedDocument]) {
        guard !model.isGenerating, !visionBusy else { return }
        agentSuggestion = nil
        Task {
            await model.send(
                prompt,
                documents: documents,
                model: activeModel,
                thinkingMode: settings.thinkingMode,
                replyAsJSON: settings.replyAsJSON
            )
        }
    }

    /// Short display name for compact Grok-style pills ("Muse Glimmer 1.5 30B (Experimental…)" → "Muse Glimmer 1.5 30B").
    private var compactModelName: String {
        guard let label = activeModel?.label else { return "Quenderin" }
        if let open = label.range(of: " ("), label.hasSuffix(")") {
            return String(label[..<open.lowerBound])
        }
        return label
    }

    public var body: some View {
        let p = QuenderinPalette.of(scheme)
        VStack(spacing: 0) {
            if let error = model.preparationError {
                Text(error).font(.caption).foregroundStyle(.secondary).padding(8)
            }
            if automatic.enabled {
                Text(model.automaticSelectionStatus ?? "Automatic · selects installed, verified models before a new chat's first reply; estimated until observed locally")
                    .font(.caption2).foregroundStyle(.secondary).padding(6)
            }
            // NO GeometryReader around ScrollView — that fights content size and makes wheel
            // scroll rubber-band, jump, and lag. nearBottom comes from AppKit (macOS) or a
            // cheap bottom sentinel (iOS) with hysteresis only.
            ScrollViewReader { proxy in
                ScrollView {
                    if model.messages.isEmpty, !model.isGenerating {
                        EmptyChatState(
                            palette: p,
                            activeModel: activeModel,
                            onThisChat: activeModel != nil ? { showThisChat = true } : nil,
                            onChooseModel: onSwitchModel != nil ? { showModelPicker = true } : nil,
                            onStarter: { starter in
                                // Prompts that end with ":\n\n" want the user to paste — fill draft.
                                // Complete prompts send immediately so first-run is one tap.
                                // Starters are already locale-resolved via ChatStarters.offlineChat(locale:).
                                if starter.prompt.hasSuffix(":\n\n") || starter.prompt.hasSuffix(":\n") {
                                    composer.draft = starter.prompt
                                    composerFocused = true
                                } else {
                                    composer.draft = starter.prompt
                                    send()
                                }
                            }
                        )
                        .frame(maxWidth: .infinity, minHeight: 360)
                    } else {
                        // macOS: plain VStack (LazyVStack remeasure jank). iOS: lazy for memory.
                        transcriptStack(spacing: max(18, settings.messageDensity.spacing + 8)) {
                            DayDivider(text: String(localized: "Today"), palette: p)
                            ForEach(Array(model.messages.enumerated()), id: \.element.id) { index, message in
                                // The just-appended assistant message is EMPTY until the first
                                // token lands; rendering it would stack an "…" row on top of
                                // the typing/thinking indicator below.
                                let isStreamingThisMessage = model.isGenerating && index == model.messages.count - 1 && message.role == .assistant
                                if !(message.role == .assistant && message.text.isEmpty && (message.thinking?.isEmpty ?? true) && model.isGenerating) {
                                    let prevUser = index > 0 && model.messages[index - 1].role == .user
                                        ? model.messages[index - 1]
                                        : nil
                                    ChatBubble(
                                        message: message,
                                        palette: p,
                                        activeModel: activeModel,
                                        accent: settings.bubbleAccent.colors(dark: scheme == .dark),
                                        isStreaming: isStreamingThisMessage,
                                        canRegenerate: !model.isGenerating && !visionBusy && prevUser != nil,
                                        onRegenerate: prevUser.map { userMsg in
                                            { regenerate(from: userMsg.text, documents: userMsg.documents) }
                                        }
                                    )
                                    .id(message.id)
                                    // New turns spring in; streaming (text mutation) never re-triggers.
                                    .transition(.asymmetric(
                                        insertion: .move(edge: .bottom).combined(with: .opacity),
                                        removal: .opacity))
                                }
                                if let handoff = latestHandoff, handoff.assistantID == message.id {
                                    AgentHandoffCard(goal: handoff.goal, palette: p, compact: true) {
                                        runWithAgent(handoff.goal)
                                    }
                                    .id("handoff-\(message.id)")
                                }
                            }
                            // Only while NOTHING visible has streamed yet — shows live "Thinking · Ns"
                            // during Muse `to=self` or `<think>` reasoning, "Loading prompt" during
                            // prefill, and "Writing" once tokens start.
                            if model.isGenerating, model.messages.last?.text.isEmpty != false, model.messages.last?.thinking?.isEmpty != false {
                                TypingBubble(
                                    palette: p,
                                    phase: model.generationPhase,
                                    isThinking: model.isThinking,
                                    activeModelID: activeModel?.id
                                )
                                .frame(maxWidth: .infinity, alignment: .leading)
                                .id("typing")
                            }
                        }
                        .padding(.horizontal, 18)
                        .padding(.vertical, 16)
                        .environment(\.font, effectiveChatFont)
                        .frame(maxWidth: 760)
                        .frame(maxWidth: .infinity)
                        // Drives the message insertion transition; keyed on count so token
                        // streaming (text mutation) doesn't animate. Nil under Reduce Motion.
                        .animation(reduceMotion ? nil : .spring(response: 0.42, dampingFraction: 0.82),
                                   value: model.messages.count)
                    }
                    // Bottom anchor + (macOS) AppKit near-bottom probe MUST live inside the
                    // scroll content so enclosingScrollView is non-nil.
                    Color.clear
                        .frame(height: 1)
                        .id("bottom")
                        #if os(macOS)
                        .background(MacNearBottomObserver { isNear in
                            if isNear != nearBottom { nearBottom = isNear }
                        })
                        #endif
                    #if !os(macOS)
                    // iOS: layout-driven sentinel (no AppKit clip view).
                    GeometryReader { geo in
                        Color.clear.preference(
                            key: BottomEdgeKey.self,
                            value: geo.frame(in: .global).minY
                        )
                    }
                    .frame(height: 1)
                    #endif
                }
                #if !os(macOS)
                // The viewport's bottom edge, so "near bottom" is measured against where the user
                // can SEE, not against the scroll view's top. Measured from the top (the old
                // "chatScroll" minY < 80/220), a two-bubble chat that fits entirely on screen — and
                // even the EMPTY starter state — counted as "far" (sentinel ~330 pt down), so the
                // jump-to-latest arrow sat on a screen with nothing to scroll (2026-09-05 tap-through).
                .background(GeometryReader { geo in
                    Color.clear.preference(key: ViewportBottomKey.self, value: geo.frame(in: .global).maxY)
                })
                // Both preferences feed ONE evaluation: the viewport's edge can arrive AFTER the
                // sentinel's first report, and a verdict computed against an unknown (0) viewport
                // would stick at "far" until the user scrolled. The iOS 18 SDK makes these closures
                // `@Sendable`, so the main-actor `@State` writes hop back onto the main actor.
                .onPreferenceChange(ViewportBottomKey.self) { maxY in
                    Task { @MainActor in viewportBottomY = maxY; updateNearBottom() }
                }
                .onPreferenceChange(BottomEdgeKey.self) { topY in
                    Task { @MainActor in sentinelTopY = topY; updateNearBottom() }
                }
                #endif
                .onAppear {
                    proxy.scrollTo("bottom", anchor: .bottom)
                    nearBottom = true
                }
                .onChange(of: model.messages.count) { _ in
                    // New message only — never animate (fights the wheel).
                    proxy.scrollTo("bottom", anchor: .bottom)
                    nearBottom = true
                }
                // Stream follow: throttled + only while near bottom (user scrolled up = leave them).
                .onChange(of: model.messages.last?.text) { _ in
                    guard nearBottom, model.isGenerating else { return }
                    let now = Date()
                    guard now.timeIntervalSince(lastStreamFollowAt) >= 0.18 else { return }
                    lastStreamFollowAt = now
                    proxy.scrollTo("bottom", anchor: .bottom)
                }
                .onChange(of: model.messages.last?.thinking) { _ in
                    guard nearBottom, model.isGenerating else { return }
                    let now = Date()
                    guard now.timeIntervalSince(lastStreamFollowAt) >= 0.18 else { return }
                    lastStreamFollowAt = now
                    proxy.scrollTo("bottom", anchor: .bottom)
                }
                .onChange(of: model.isGenerating) { generating in
                    if generating {
                        proxy.scrollTo("bottom", anchor: .bottom)
                        nearBottom = true
                    }
                }
                .overlay(alignment: .bottomTrailing) {
                    if !nearBottom {
                        Button {
                            proxy.scrollTo("bottom", anchor: .bottom)
                            nearBottom = true
                        } label: {
                            Image(systemName: "arrow.down")
                                .font(.system(size: 14, weight: .semibold))
                                .foregroundStyle(p.onSurface)
                                .frame(width: 34, height: 34)
                        }
                        .buttonStyle(.plain)
                        .background(p.surface.opacity(0.92), in: Circle())
                        .overlay(Circle().strokeBorder(p.onSurfaceVariant.opacity(0.15), lineWidth: 1))
                        .padding(.trailing, 16)
                        .padding(.bottom, 10)
                        .help(String(localized: "Jump to the latest message"))
                        .accessibilityLabel(String(localized: "Jump to latest"))
                    }
                }
            }

            if let suggestion = routeSuggestion {
                RouteSuggestionChip(
                    decision: suggestion.decision,
                    entry: suggestion.entry,
                    palette: p,
                    onSwitch: { onSwitchModel?(suggestion.entry) },
                    onDismiss: { suggestionDismissed = true }
                )
                .frame(maxWidth: 760)
            }

            if !DefaultInferenceEngine.isReal {
                // Honest: this build is UI-only until llama.cpp is linked (xcframework / QUENDERIN_LLAMA_DIR).
                Text("Demo mode — replies are canned until this build links a real on-device model engine.")
                    .font(.caption2.weight(.semibold))
                    .foregroundStyle(.orange)
                    .multilineTextAlignment(.center)
                    .frame(maxWidth: .infinity)
                    .padding(.horizontal)
                    .accessibilityLabel(String(localized: "Demo mode. Replies are canned until a real on-device engine is linked."))
            }

            // Sticky handoff above the composer (mirrors the in-transcript card) so the CTA
            // stays visible while scrolling history.
            if let suggestion = agentSuggestion {
                AgentHandoffCard(goal: suggestion, palette: p, compact: false,
                                 onRun: { runWithAgent(suggestion) },
                                 onDismiss: { agentSuggestion = nil })
                    .padding(.horizontal, 12)
                    .frame(maxWidth: 760)
                    .frame(maxWidth: .infinity)
            }

            composer(palette: p)
                .frame(maxWidth: 760)     // same centered column as the transcript on wide panes
                .frame(maxWidth: .infinity)

            Text(SupportContact.aiDisclaimer)
                .font(.caption2)
                .foregroundStyle(p.onSurfaceVariant.opacity(0.75))
                .multilineTextAlignment(.center)
                .frame(maxWidth: .infinity)
                .padding(.horizontal, 16)
                .padding(.bottom, 6)
        }
        .background(p.background)
        .quenderinDarkCanvas()
        .sheet(isPresented: $showModelPicker) {
            NavigationStack {
                ModelPickerView.forThisDevice(currentModelID: activeModel?.id) { picked in
                    showModelPicker = false
                    onSwitchModel?(picked)
                }
                .navigationTitle(String(localized: "Choose a model"))
                .toolbar {
                    ToolbarItem(placement: .confirmationAction) {
                        Button(String(localized: "Done")) { showModelPicker = false }
                    }
                }
            }
            #if os(macOS)
            .frame(minWidth: 520, minHeight: 600)
            #endif
            .quenderinSheetWindowCanvas()
        }
        .sheet(isPresented: $showThisChat) {
            if let activeModel {
                NavigationStack {
                    ScrollView {
                        OnDeviceJobCard(
                            conversationID: conversationID ?? "new",
                            chatModel: activeModel,
                            guidanceNotes: model.guidance.noteCount(),
                            skillCount: SkillMemoryStore.shared.count(),
                            onSelectChat: { onSwitchModel?($0) }
                        )
                        .padding(20)
                    }
                    .navigationTitle(OnDeviceCopy.title)
                    .toolbar { ToolbarItem(placement: .confirmationAction) { Button("Done") { showThisChat = false } } }
                }
                .quenderinSheetWindowCanvas()
            }
        }
        .onAppear {
            syncJobSeat()
            voice.specialistLeaseProvider = suspendForSpecialist
            SpeechModelRuntime.shared.leaseProvider = suspendForSpecialist
        }
        .onChange(of: model.isGenerating) { generating in
            // A reply starting (Send, agent handoff, or a queued message) ends any live capture
            // instead of leaving a microphone open behind a disabled composer.
            if generating { voice.cancel() }
        }
        .onChange(of: visionBusy) { busy in
            if busy { voice.cancel() }
        }
        .onDisappear { voice.cancel() }
        .onChange(of: scenePhase) { phase in
            if phase == .background || (phase == .inactive && voice.phase.isRecording) {
                voice.cancel()
            }
        }
        .onChange(of: voice.phase.isRecording) { recording in
            if recording && scenePhase != .active { voice.cancel() }
        }
        .onChange(of: voice.needsSpeechModel) { needsModel in
            if needsModel { showVoiceSetup = true }
        }
        .sheet(isPresented: $showVoiceSetup) { VoiceSetupSheet() }
        .onChange(of: conversationID) { _ in
            voice.cancel()
            syncJobSeat()
        }
        .task { await refreshInstalledVisionModel() }
        .onDisappear { cancelVision(); clearPendingImage() }
        .quenderinDarkChrome()
        .toolbar {
            #if os(iOS)
            ToolbarItemGroup(placement: .keyboard) {
                Spacer()
                Button("Done") { composerFocused = false }
                    .accessibilityIdentifier("chat-dismiss-keyboard")
            }
            #endif
            if activeModel != nil, !model.messages.isEmpty {
                ToolbarItem(placement: .automatic) {
                    Button { showThisChat = true } label: {
                        Image(systemName: "slider.horizontal.3")
                            .accessibilityLabel(OnDeviceCopy.title)
                    }
                    .help(OnDeviceCopy.title)
                }
            }
            if !model.messages.isEmpty {
                ToolbarItem(placement: .primaryAction) {
                    ShareLink(item: ConversationExporter.markdown(model.messages),
                              subject: Text("Quenderin conversation"),
                              message: Text("Exported from Quenderin (on-device)")) {
                        Image(systemName: "square.and.arrow.up")
                            .accessibilityLabel(String(localized: "Share conversation"))
                    }
                }
            }
        }
    }

    /// The transcript container: eager on macOS (smooth wheel scrolling), lazy on iOS (memory).
    @ViewBuilder
    private func transcriptStack<Content: View>(spacing: CGFloat, @ViewBuilder content: () -> Content) -> some View {
        #if os(macOS)
        VStack(spacing: spacing) { content() }
        #else
        LazyVStack(spacing: spacing) { content() }
        #endif
    }

    @ViewBuilder
    private func composer(palette p: QuenderinPalette) -> some View {
        VStack(spacing: 6) {
            // Queued attachments + any rejection notice — visible BEFORE sending, removable.
            let hasImageChip = visionInChatEnabled && pendingImageURL != nil
            if !composer.pendingDocuments.isEmpty || hasImageChip || composer.attachmentNotice != nil {
                ScrollView(.horizontal, showsIndicators: false) {
                    HStack(spacing: 6) {
                        if hasImageChip, let imageLabel = pendingImageLabel {
                            HStack(spacing: 4) {
                                Image(systemName: "photo").font(.caption2)
                                Text(imageLabel).font(.caption)
                                Button {
                                    clearPendingImage()
                                } label: {
                                    Image(systemName: "xmark.circle.fill").font(.caption2)
                                }
                                .buttonStyle(.plain)
                                .accessibilityLabel("Remove \(imageLabel)")
                            }
                            .foregroundStyle(p.onSurfaceVariant)
                            .padding(.horizontal, 10)
                            .padding(.vertical, 5)
                            .background(p.surface, in: Capsule())
                        }
                        ForEach(composer.pendingDocuments, id: \.name) { doc in
                            HStack(spacing: 4) {
                                Image(systemName: "doc.text").font(.caption2)
                                Text(doc.name).font(.caption)
                                Button {
                                    composer.pendingDocuments.removeAll { $0.name == doc.name }
                                } label: {
                                    Image(systemName: "xmark.circle.fill").font(.caption2)
                                }
                                .buttonStyle(.plain)
                                .accessibilityLabel("Remove \(doc.name)")
                            }
                            .foregroundStyle(p.onSurfaceVariant)
                            .padding(.horizontal, 10)
                            .padding(.vertical, 5)
                            .background(p.surface, in: Capsule())
                        }
                        if let notice = composer.attachmentNotice {
                            Text(notice).font(.caption).foregroundStyle(.orange)
                        }
                    }
                    .padding(.horizontal, 6)
                }
            }
            // Token-cap mid-sentence → one-tap Continue (KNOWN_FAILURE_MODES). Geometry-stable:
            // only appears when lastHitTokenCap is set; no layout shift on other replies.
            if model.lastHitTokenCap && !model.isGenerating {
                Button {
                    Task {
                        await model.continueLast(
                            model: activeModel,
                            thinkingMode: settings.thinkingMode,
                            replyAsJSON: settings.replyAsJSON
                        )
                    }
                } label: {
                    Label(String(localized: "Continue"), systemImage: "arrow.forward.circle")
                        .font(.caption.weight(.semibold))
                        .foregroundStyle(p.primary)
                        .padding(.horizontal, 12)
                        .padding(.vertical, 6)
                        .background(p.primary.opacity(0.12), in: Capsule())
                }
                .buttonStyle(.plain)
                .accessibilityLabel(String(localized: "Continue generating from where the reply stopped"))
                .frame(maxWidth: .infinity, alignment: .leading)
                .padding(.horizontal, 6)
            }
            if voice.isActive {
                VoiceComposerStatus(voice: voice, palette: p, onSetup: { showVoiceSetup = true })
            }
            composerRow(palette: p)
        }
        .padding(.horizontal, 10)
        .padding(.vertical, 10)
        // Extraction happens HERE, at attach time — what the model will see is fixed now, and a
        // binary/oversized file is refused with a visible reason instead of mangled silently.
        // Only what DocumentTextExtractor can actually ingest — text (any UTF-8 kind: .txt, .md,
        // source, .json…) and PDF. The picker greys out everything else, so users aren't offered
        // images just to be refused after the fact; the extractor stays as the backstop for
        // encoding/scanned-PDF/oversize edge cases the type system can't see.
        // Images allowed so users get an honest vision-not-yet rejection instead of a hidden picker.
        .fileImporter(isPresented: $showAttachPicker, allowedContentTypes: [.text, .pdf, .image], allowsMultipleSelection: true) { result in
            guard case .success(let urls) = result else { return }
            for url in urls {
                let scoped = url.startAccessingSecurityScopedResource()
                defer { if scoped { url.stopAccessingSecurityScopedResource() } }
                if visionInChatEnabled,
                   let type = UTType(filenameExtension: url.pathExtension),
                   type.conforms(to: .image) {
                    let folder = VisionModelInstaller.defaultDirectory.appendingPathComponent("chat-selected", isDirectory: true)
                    do {
                        let copied = try VisionSelectedImage.copy(url, into: folder)
                        clearPendingImage()
                        pendingImageURL = copied
                        pendingImageLabel = String(url.lastPathComponent.prefix(200))
                        composer.attachmentNotice = nil
                    } catch {
                        composer.attachmentNotice = error.localizedDescription
                    }
                    continue
                }
                switch DocumentTextExtractor.extract(name: url.lastPathComponent, url: url) {
                case .document(let doc): composer.pendingDocuments.append(doc)
                case .rejected(let reason): composer.attachmentNotice = reason
                }
            }
        }
    }

    @ViewBuilder
    private func composerRow(palette p: QuenderinPalette) -> some View {
        let isBusy = model.isGenerating || visionBusy
        let voiceConversationKey = model.conversationKey
        let thinkingOn = settings.thinkingMode == .show && !settings.replyAsJSON
        let canSend = (!composer.draft.trimmingCharacters(in: .whitespaces).isEmpty
                       || !composer.pendingDocuments.isEmpty
                       || (visionInChatEnabled && pendingImageURL != nil)) && !isBusy

        // Grok-style unified floating pill composer: full-width input above an integrated
        // control bar (Attach · Think toggle · Model pill · Voice · circular Send/Stop).
        VStack(alignment: .leading, spacing: 6) {
            TextField(String(localized: "Message"), text: $composer.draft)
                .textFieldStyle(.plain)
                .foregroundStyle(p.onSurface)
                .submitLabel(.send)
                .onSubmit { send() }
                .focused($composerFocused)
                // A chat you just opened (or created with ⌘N) is for TYPING — put the caret there
                // instead of making the user click the field first.
                .onAppear { composerFocused = true }
                .padding(.horizontal, 16)
                .padding(.top, 12)
                .padding(.bottom, 4)

            HStack(spacing: 6) {
                Button {
                    showAttachPicker = true
                } label: {
                    Image(systemName: "plus")
                        .font(.system(size: 16, weight: .medium))
                        .foregroundStyle(p.onSurfaceVariant)
                        .frame(width: 34, height: 34)
                        .background(p.onSurfaceVariant.opacity(0.08), in: Circle())
                }
                .buttonStyle(.plain)
                .disabled(isBusy)
                .help(visionInChatEnabled
                      ? String(localized: "Attach a text, PDF, or still image")
                      : String(localized: "Attach a text, PDF, or image (images: vision not available yet)"))
                .accessibilityLabel(String(localized: "Attach a file"))

                // Grok-style Think toggle: toggles step-by-step reasoning (including Muse Glimmer 1.5
                // `to=self` thought process) directly from the composer.
                Button {
                    settings.thinkingMode = thinkingOn ? .off : .show
                } label: {
                    HStack(spacing: 4) {
                        Image(systemName: "sparkles")
                            .font(.system(size: 12, weight: .semibold))
                        Text(String(localized: "Think"))
                            .font(.caption.weight(.semibold))
                    }
                    .foregroundStyle(thinkingOn ? p.primary : p.onSurfaceVariant)
                    .padding(.horizontal, 10)
                    .padding(.vertical, 7)
                    .background(
                        Capsule(style: .continuous)
                            .fill(thinkingOn ? p.primary.opacity(0.15) : p.onSurfaceVariant.opacity(0.08))
                    )
                    .overlay(
                        Capsule(style: .continuous)
                            .strokeBorder(thinkingOn ? p.primary.opacity(0.55) : .clear, lineWidth: 1)
                    )
                }
                .buttonStyle(.plain)
                .disabled(isBusy || settings.replyAsJSON)
                .help(thinkingOn
                      ? String(localized: "Thinking is on — tap to switch to fast replies")
                      : String(localized: "Show step-by-step reasoning before answering"))
                .accessibilityLabel(thinkingOn ? String(localized: "Think mode on") : String(localized: "Think mode off"))

                if activeModel != nil, onSwitchModel != nil {
                    Button {
                        showModelPicker = true
                    } label: {
                        HStack(spacing: 4) {
                            Text(compactModelName)
                                .font(.caption.weight(.medium))
                                .lineLimit(1)
                            Image(systemName: "chevron.down")
                                .font(.system(size: 9, weight: .semibold))
                        }
                        .foregroundStyle(p.onSurfaceVariant)
                        .padding(.horizontal, 10)
                        .padding(.vertical, 7)
                        .background(p.onSurfaceVariant.opacity(0.08), in: Capsule(style: .continuous))
                    }
                    .buttonStyle(.plain)
                    .disabled(isBusy)
                    .help(String(localized: "Switch local model"))
                    .accessibilityLabel(String(localized: "Switch model: \(compactModelName)"))
                }

                Spacer(minLength: 4)

                VoiceComposerMic(
                    voice: voice,
                    palette: p,
                    disabled: isBusy,
                    onTranscript: { text in
                        guard model.conversationKey == voiceConversationKey, !model.isGenerating, !visionBusy else { return }
                        composer.draft = VoiceDraft.append(composer.draft, text)
                        TranscriptHistoryStore.shared.record(text)
                        composerFocused = true
                    },
                    onSetup: { showVoiceSetup = true }
                )

                Button {
                    if visionBusy { cancelVision() } else if model.isGenerating { model.stopGenerating() } else { send() }
                } label: {
                    Image(systemName: isBusy ? "stop.fill" : "arrow.up")
                        .font(.system(size: isBusy ? 14 : 17, weight: .semibold))
                        .foregroundStyle(.white)
                        .frame(width: 38, height: 38)
                        .background(p.primary.opacity(canSend || isBusy ? 1 : 0.35), in: Circle())
                }
                .buttonStyle(.plain)
                // Sendable state is signalled by COLOUR only (primary → 35% opacity) — never geometry.
                .disabled(!canSend && !isBusy)
                .help(isBusy ? String(localized: "Stop generating") : String(localized: "Send message"))
                .accessibilityLabel(isBusy ? String(localized: "Stop generating") : String(localized: "Send message"))
            }
            .padding(.horizontal, 10)
            .padding(.bottom, 8)
        }
        .background(p.surface, in: RoundedRectangle(cornerRadius: 24, style: .continuous))
        .overlay(
            RoundedRectangle(cornerRadius: 24, style: .continuous)
                .strokeBorder(p.onSurfaceVariant.opacity(0.18), lineWidth: 1)
        )
    }

    /// The checker and photo seats follow this conversation even after the card leaves the screen.
    /// Selecting them does not load a file. Look and Listen load an installed photo or speech file.
    private func syncJobSeat() {
        let roles = JobStore.loadBook().roles(conversationID: conversationID ?? "new", chatFallback: activeModel?.id ?? "chat")
        RoleSeat.shared.selectChecker(modelID: roles.checkerModelID)
        if !RoleSeat.shared.perceptionState().open {
            RoleSeat.shared.setPerception(modelID: roles.perceptionModelID, open: false, perceive: nil)
        }
    }
}

private struct ChatBubble: View {
    let message: ChatMessage
    let palette: QuenderinPalette
    var activeModel: ModelEntry? = nil
    /// The user-bubble color preset (Appearance → Message bubbles).
    var accent: (bubble: Color, text: Color, timestamp: Color)? = nil
    var isStreaming: Bool = false
    var canRegenerate: Bool = false
    var onRegenerate: (() -> Void)? = nil
    @State private var thinkingExpanded = false
    @State private var copied = false
    @Environment(\.openURL) private var openURL

    /// User prompt pill max width (assistant replies span the full editorial column).
    static var userPillMaxWidth: CGFloat {
        #if os(macOS)
        return 460
        #else
        return 300
        #endif
    }

    var body: some View {
        let mine = message.role == .user
        let shown = mine ? message.text : (message.isFlagged ? SupportContact.flaggedOutputNotice : ActionIntent.displayAssistantText(message.text))
        let accessibleBody = shown.isEmpty
            ? (mine && !message.documents.isEmpty ? "" : "…")
            : (mine ? shown : markdownPresentedText(shown))
        let accessibleText = (message.documents.map(\.name) + [accessibleBody])
            .filter { !$0.isEmpty }.joined(separator: "\n\n")

        if mine {
            // Grok-style right-aligned rounded pill for the user's message.
            VStack(alignment: .leading, spacing: 4) {
                if !message.documents.isEmpty {
                    HStack(spacing: 5) {
                        ForEach(message.documents, id: \.name) { doc in
                            Label(doc.name, systemImage: "doc.text")
                                .font(.caption2)
                                .foregroundStyle(accent?.timestamp ?? palette.userTimestamp)
                                .lineLimit(1)
                        }
                    }
                }
                if !message.text.isEmpty || message.documents.isEmpty {
                    Text(message.text.isEmpty ? "…" : message.text)
                        .foregroundStyle(accent?.text ?? palette.onUserBubble)
                        .textSelection(.enabled)
                }
            }
            .padding(.horizontal, 16)
            .padding(.vertical, 10)
            .background(
                accent?.bubble ?? palette.userBubble,
                in: RoundedRectangle(cornerRadius: 20, style: .continuous)
            )
            .frame(maxWidth: Self.userPillMaxWidth, alignment: .trailing)
            .frame(maxWidth: .infinity, alignment: .trailing)
            .accessibilityElement(children: .combine)
            .accessibilityLabel(Text(verbatim: accessibleText))
            .accessibilityIdentifier("chat-message-\(message.role.rawValue)-\(message.id.uuidString)")
            .contextMenu {
                if !message.text.isEmpty {
                    Button { copyToPasteboard(message.text) } label: {
                        Label(String(localized: "Copy"), systemImage: "doc.on.doc")
                    }
                }
            }
        } else {
            // Grok-style full-width editorial assistant response directly on the canvas.
            VStack(alignment: .leading, spacing: 8) {
                HStack(spacing: 7) {
                    ModelAvatar(size: 22, modelID: activeModel?.id)
                    Text(activeModel?.label ?? "Quenderin")
                        .font(.caption.weight(.semibold))
                        .foregroundStyle(palette.onSurfaceVariant)
                        .lineLimit(1)
                }

                if !message.isFlagged, let thinking = message.thinking, !thinking.isEmpty {
                    VStack(alignment: .leading, spacing: 8) {
                        Button {
                            withAnimation(.easeInOut(duration: 0.18)) {
                                thinkingExpanded.toggle()
                            }
                        } label: {
                            HStack(spacing: 6) {
                                Image(systemName: "sparkles")
                                    .font(.caption2.weight(.semibold))
                                    .foregroundStyle(palette.primary)
                                Text(thinkingExpanded ? String(localized: "Hide thought process") : String(localized: "Thought process"))
                                    .font(.caption.weight(.medium))
                                    .foregroundStyle(palette.onSurfaceVariant)
                                Image(systemName: thinkingExpanded ? "chevron.up" : "chevron.down")
                                    .font(.system(size: 10, weight: .semibold))
                                    .foregroundStyle(palette.onSurfaceVariant)
                            }
                            .padding(.horizontal, 11)
                            .padding(.vertical, 6)
                            .background(palette.surfaceVariant.opacity(0.65), in: Capsule(style: .continuous))
                            .overlay(
                                Capsule(style: .continuous)
                                    .strokeBorder(palette.onSurfaceVariant.opacity(0.14), lineWidth: 1)
                            )
                        }
                        .buttonStyle(.plain)

                        if thinkingExpanded {
                            Text(thinking)
                                .font(.callout)
                                .foregroundStyle(palette.onSurfaceVariant)
                                .textSelection(.enabled)
                                .frame(maxWidth: .infinity, alignment: .leading)
                                .padding(12)
                                .background(palette.surfaceVariant.opacity(0.45), in: RoundedRectangle(cornerRadius: 12, style: .continuous))
                                .overlay(
                                    RoundedRectangle(cornerRadius: 12, style: .continuous)
                                        .strokeBorder(palette.onSurfaceVariant.opacity(0.12), lineWidth: 1)
                                )
                        }
                    }
                }

                Group {
                    if message.text.isEmpty && (message.thinking?.isEmpty ?? true) {
                        Text("…").foregroundStyle(palette.onSurfaceVariant)
                    } else if !message.text.isEmpty || message.isFlagged {
                        MarkdownText(text: shown, color: palette.onSurface, showsCodeCopyButton: true)
                            .lineSpacing(3)
                            .textSelection(.enabled)
                    }
                }
                .frame(maxWidth: .infinity, alignment: .leading)
                .accessibilityElement(children: .combine)
                .accessibilityLabel(Text(verbatim: accessibleText))
                .accessibilityIdentifier("chat-message-\(message.role.rawValue)-\(message.id.uuidString)")

                if !isStreaming, !message.text.isEmpty, !message.isFlagged {
                    HStack(spacing: 14) {
                        Button {
                            copyToPasteboard(shown)
                            copied = true
                            Task { @MainActor in
                                try? await Task.sleep(for: .seconds(1.5))
                                copied = false
                            }
                        } label: {
                            Label(copied ? String(localized: "Copied") : String(localized: "Copy"),
                                  systemImage: copied ? "checkmark" : "doc.on.doc")
                                .font(.caption)
                                .foregroundStyle(copied ? palette.primary : palette.onSurfaceVariant)
                        }
                        .buttonStyle(.plain)
                        .accessibilityLabel(String(localized: "Copy"))

                        if canRegenerate, let onRegenerate {
                            Button(action: onRegenerate) {
                                Label(String(localized: "Regenerate"), systemImage: "arrow.clockwise")
                                    .font(.caption)
                                    .foregroundStyle(palette.onSurfaceVariant)
                            }
                            .buttonStyle(.plain)
                            .accessibilityLabel(String(localized: "Regenerate reply"))
                        }

                        ShareLink(item: shown) {
                            Label(String(localized: "Share"), systemImage: "square.and.arrow.up")
                                .font(.caption)
                                .foregroundStyle(palette.onSurfaceVariant)
                        }
                        .buttonStyle(.plain)
                        .accessibilityLabel(String(localized: "Share reply"))

                        Button {
                            if let url = SupportContact.reportMailto(reportedText: message.text, context: "chat") {
                                openURL(url)
                            }
                        } label: {
                            Label(String(localized: "Report"), systemImage: "flag")
                                .font(.caption)
                                .foregroundStyle(palette.onSurfaceVariant)
                        }
                        .buttonStyle(.plain)
                        .accessibilityLabel(String(localized: "Report response"))
                    }
                    .padding(.top, 2)
                }
            }
            .frame(maxWidth: .infinity, alignment: .leading)
            .contextMenu {
                if !message.text.isEmpty {
                    Button { copyToPasteboard(message.text) } label: {
                        Label(String(localized: "Copy"), systemImage: "doc.on.doc")
                    }
                }
                if !message.text.isEmpty {
                    Button {
                        if let url = SupportContact.reportMailto(reportedText: message.text, context: "chat") {
                            openURL(url)
                        }
                    } label: {
                        Label(String(localized: "Report response"), systemImage: "flag")
                    }
                }
            }
        }
    }
}

/// The router's pick, offered — never imposed: "coding question → Qwen2.5 Coder · Switch".
/// Appears above the composer while drafting the FIRST message of a chat; one tap switches
/// the model (the draft survives), the ✕ dismisses it for this message.
private struct RouteSuggestionChip: View {
    let decision: RouteDecision
    let entry: ModelEntry
    let palette: QuenderinPalette
    let onSwitch: () -> Void
    let onDismiss: () -> Void

    var body: some View {
        HStack(spacing: 8) {
            ModelAvatar(size: 22, modelID: entry.id)
            Text(decision.reason)
                .font(.caption)
                .foregroundStyle(palette.onSurfaceVariant)
                .lineLimit(1)
            Spacer(minLength: 8)
            Button(String(localized: "Switch")) { onSwitch() }
                .buttonStyle(.borderless)
                .font(.caption.weight(.semibold))
                .foregroundStyle(palette.primary)
            Button { onDismiss() } label: {
                Image(systemName: "xmark")
                    .font(.caption2)
                    .foregroundStyle(palette.onSurfaceVariant)
            }
            .buttonStyle(.plain)
            .accessibilityLabel(String(localized: "Dismiss suggestion"))
        }
        .padding(.horizontal, 12)
        .padding(.vertical, 7)
        .glassChrome(in: Capsule())
        .padding(.horizontal, 10)
        .padding(.bottom, 2)
        .accessibilityElement(children: .combine)
    }
}

/// Chat→Agent handoff — quiet inline chip, not a billboard CTA. Still a real control that
/// switches to Agent and runs the goal; just modest so the transcript stays readable.
private struct AgentHandoffCard: View {
    let goal: String
    let palette: QuenderinPalette
    var compact: Bool = false
    let onRun: () -> Void
    var onDismiss: (() -> Void)? = nil

    var body: some View {
        // Hug content — never stretch full row width (looked like a broken progress bar).
        HStack(alignment: .center, spacing: 6) {
            Image(systemName: "sparkles")
                .font(.caption2)
                .foregroundStyle(palette.primary)
            if !compact {
                Text("Chat can’t run this —")  // LocalizedStringKey → catalog
                    .font(.caption)
                    .foregroundStyle(palette.onSurfaceVariant)
            }
            Button(action: onRun) {
                // Both compact and expanded use the same catalog key (handoff title is localizable).
                Text(String(localized: String.LocalizationValue(ActionIntent.handoffButtonTitle)))
                    .font(.caption.weight(.medium))
                    .foregroundStyle(palette.primary)
            }
            .buttonStyle(.plain)
            .accessibilityLabel(String(localized: String.LocalizationValue(ActionIntent.handoffButtonTitle)))
            .accessibilityHint(String(localized: "Switches to the Agent and runs this request"))
            .help(goal)
            if let onDismiss {
                Button(action: onDismiss) {
                    Image(systemName: "xmark")
                        .font(.caption2.weight(.medium))
                        .foregroundStyle(palette.onSurfaceVariant.opacity(0.7))
                }
                .buttonStyle(.plain)
                .accessibilityLabel(String(localized: "Dismiss"))
            }
        }
        .padding(.horizontal, 10)
        .padding(.vertical, 5)
        .background(
            Capsule(style: .continuous)
                .fill(palette.surfaceVariant.opacity(0.55))
                .overlay(
                    Capsule(style: .continuous)
                        .strokeBorder(palette.onSurfaceVariant.opacity(0.12), lineWidth: 1)
                )
        )
        .fixedSize(horizontal: true, vertical: true)
        .frame(maxWidth: .infinity, alignment: .leading)
        .accessibilityElement(children: .contain)
    }
}

#if os(macOS)
/// nearBottom from AppKit clip bounds — reports a **Bool** with hysteresis, never a CGFloat.
/// Calling SwiftUI on every wheel pixel was the scroll-jank root cause.
private struct MacNearBottomObserver: NSViewRepresentable {
    let onNearBottomChange: (Bool) -> Void

    func makeCoordinator() -> Coordinator { Coordinator(onNearBottomChange: onNearBottomChange) }

    @MainActor
    final class Coordinator: NSObject {
        var onNearBottomChange: (Bool) -> Void
        weak var clipView: NSClipView?
        var observing = false
        var isNear = true

        init(onNearBottomChange: @escaping (Bool) -> Void) {
            self.onNearBottomChange = onNearBottomChange
        }

        @objc func boundsDidChange(_ note: Notification) {
            guard let clip = clipView else { return }
            // document bottom relative to visible rect.
            let distance = clip.documentRect.height - clip.bounds.maxY
            // Hysteresis: must go past far band to leave near, past near band to re-enter.
            let next: Bool
            if isNear {
                next = distance < 180   // leave near only after scrolling well up
            } else {
                next = distance < 48    // re-enter only when really at the tail
            }
            guard next != isNear else { return }
            isNear = next
            onNearBottomChange(next)
        }

        deinit {
            NotificationCenter.default.removeObserver(self)
        }
    }

    func makeNSView(context: Context) -> NSView {
        let view = NSView()
        context.coordinator.onNearBottomChange = onNearBottomChange
        DispatchQueue.main.async { [weak view] in
            guard let view, !context.coordinator.observing,
                  let scroll = view.enclosingScrollView else { return }
            let clip = scroll.contentView
            clip.postsBoundsChangedNotifications = true
            context.coordinator.clipView = clip
            context.coordinator.observing = true
            NotificationCenter.default.addObserver(
                context.coordinator,
                selector: #selector(Coordinator.boundsDidChange(_:)),
                name: NSView.boundsDidChangeNotification,
                object: clip
            )
        }
        return view
    }

    func updateNSView(_ nsView: NSView, context: Context) {
        context.coordinator.onNearBottomChange = onNearBottomChange
    }
}
#endif

#if !os(macOS)
/// iOS only — bottom sentinel preference (macOS uses MacNearBottomObserver).
private struct BottomEdgeKey: PreferenceKey {
    static let defaultValue: CGFloat = .infinity
    static func reduce(value: inout CGFloat, nextValue: () -> CGFloat) { value = nextValue() }
}
/// Global-space maxY of the chat ScrollView's frame (its visible bottom edge).
private struct ViewportBottomKey: PreferenceKey {
    static let defaultValue: CGFloat = 0
    static func reduce(value: inout CGFloat, nextValue: () -> CGFloat) { value = nextValue() }
}
#endif

/// Borderless Grok-style live status indicator directly on the canvas — shows "Thinking · Ns"
/// during Muse `to=self` or `<think>` reasoning, "Loading prompt · Ns" during prefill, and
/// "Writing · Ns" once answer tokens start.
private struct TypingBubble: View {
    let palette: QuenderinPalette
    var phase: GenerationPhase = .loadingPrompt
    var isThinking: Bool = false
    var activeModelID: String? = nil
    @State private var pulsePhase = 0.0
    @State private var startedAt = Date()

    var body: some View {
        HStack(spacing: 10) {
            ModelAvatar(size: 22, modelID: activeModelID)
            Circle()
                .fill(palette.primary)
                .frame(width: 8, height: 8)
                .opacity(0.35 + 0.65 * pulsePhase)
            TimelineView(.periodic(from: .now, by: 1)) { context in
                let secs = max(0, Int(context.date.timeIntervalSince(startedAt)))
                let base: String = {
                    if isThinking { return String(localized: "Thinking") }
                    switch phase {
                    case .writing: return String(localized: "Writing")
                    case .loadingPrompt, .idle: return String(localized: "Loading prompt")
                    }
                }()
                Text(secs < 1 ? "\(base)…" : "\(base) · \(secs)s")
                    .font(.caption.weight(.medium))
                    .foregroundStyle(palette.onSurfaceVariant)
                    .monospacedDigit()
            }
        }
        .padding(.vertical, 6)
        .onAppear {
            startedAt = Date()
            withAnimation(.easeInOut(duration: 0.7).repeatForever(autoreverses: true)) { pulsePhase = 1 }
        }
        .accessibilityElement(children: .combine)
        .accessibilityLabel(
            isThinking
                ? String(localized: "Thinking through the reply")
                : (phase == .writing
                    ? String(localized: "Writing a reply")
                    : String(localized: "Loading prompt, generating a reply"))
        )
    }
}

private struct DayDivider: View {
    let text: String
    let palette: QuenderinPalette
    var body: some View {
        Text(text)
            .font(.caption2)
            .foregroundStyle(palette.onDayDivider)
            .padding(.horizontal, 12)
            .padding(.vertical, 4)
            .glassChrome(in: Capsule())
            .frame(maxWidth: .infinity)
    }
}

private struct EmptyChatState: View {
    let palette: QuenderinPalette
    var activeModel: ModelEntry? = nil
    var onThisChat: (() -> Void)? = nil
    var onChooseModel: (() -> Void)? = nil
    var onStarter: ((ChatStarter) -> Void)? = nil

    /// True when the loaded model's quantization is graded "Low" — the honest heads-up
    /// belongs BEFORE the first disappointing answer, not buried in the profile sheet.
    private var isLowQualityModel: Bool {
        guard let activeModel else { return false }
        return Quantization.info(id: activeModel.quantization)?.quality == "Low"
    }

    var body: some View {
        VStack(spacing: 16) {
            ModelAvatar(size: 58, modelID: activeModel?.id)
            VStack(spacing: 6) {
                if let label = activeModel?.label {
                    Text("Ask \(label)")
                        .font(.title2.weight(.semibold))
                        .foregroundStyle(palette.onSurface)
                        .multilineTextAlignment(.center)
                } else {
                    Text("Ask Quenderin anything")
                        .font(.title2.weight(.semibold))
                        .foregroundStyle(palette.onSurface)
                        .multilineTextAlignment(.center)
                }
                Text("This chat runs on your \(deviceNoun). Its messages are processed locally.")
                    .font(.subheadline)
                    .foregroundStyle(palette.onSurfaceVariant)
                    .multilineTextAlignment(.center)
                    .frame(maxWidth: 320)
            }
            if isLowQualityModel {
                Text("You're on the lightest model — quick, but it simplifies and sometimes rambles. For anything that matters, pick a bigger one in the Model library.")
                    .font(.footnote)
                    .foregroundStyle(palette.onSurfaceVariant)
                    .multilineTextAlignment(.center)
                    .padding(.horizontal, 14)
                    .padding(.vertical, 8)
                    .background(palette.surfaceVariant.opacity(0.6), in: RoundedRectangle(cornerRadius: 12, style: .continuous))
                    .frame(maxWidth: 360)
            }
            // Starters turn a blank chat into a one-tap first success.
            if let onStarter {
                VStack(alignment: .leading, spacing: 10) {
                    Text("Try one")
                        .font(.caption.weight(.semibold))
                        .foregroundStyle(palette.onSurfaceVariant)
                        .frame(maxWidth: .infinity, alignment: .leading)
                    LazyVGrid(
                        columns: [GridItem(.adaptive(minimum: 155), spacing: 10)],
                        alignment: .leading,
                        spacing: 10
                    ) {
                        ForEach(ChatStarters.offlineChat()) { starter in
                            Button {
                                onStarter(starter)
                            } label: {
                                Text(starter.title)
                                    .font(.subheadline.weight(.medium))
                                    .foregroundStyle(palette.onSurface)
                                    .frame(maxWidth: .infinity, alignment: .leading)
                                    .padding(.horizontal, 14)
                                    .padding(.vertical, 12)
                                    .background(palette.surfaceVariant.opacity(0.65), in: RoundedRectangle(cornerRadius: 16, style: .continuous))
                                    .overlay(
                                        RoundedRectangle(cornerRadius: 16, style: .continuous)
                                            .strokeBorder(palette.onSurfaceVariant.opacity(0.14), lineWidth: 1)
                                    )
                            }
                            .buttonStyle(.plain)
                            .accessibilityLabel(String(localized: "Try: \(starter.title)"))
                            .accessibilityHint(starter.prompt)
                        }
                    }
                }
                .frame(maxWidth: 440)
                .padding(.top, 4)
            }
            HStack(spacing: 8) {
                if let onThisChat {
                    Button(action: onThisChat) {
                        Text(OnDeviceCopy.title)
                            .font(.caption.weight(.medium))
                            .foregroundStyle(palette.onSurfaceVariant)
                            .padding(.horizontal, 14)
                            .padding(.vertical, 7)
                            .background(palette.surfaceVariant.opacity(0.55), in: Capsule(style: .continuous))
                            .overlay(
                                Capsule(style: .continuous)
                                    .strokeBorder(palette.onSurfaceVariant.opacity(0.14), lineWidth: 1)
                            )
                    }
                    .buttonStyle(.plain)
                    .accessibilityHint("Choose the chat, checker, and photo models, or run a checkup")
                }
                if let onChooseModel {
                    Button(action: onChooseModel) {
                        HStack(spacing: 4) {
                            Image(systemName: "sparkles")
                                .font(.caption2)
                            Text(String(localized: "Models & Muse"))
                                .font(.caption.weight(.medium))
                        }
                        .foregroundStyle(palette.primary)
                        .padding(.horizontal, 14)
                        .padding(.vertical, 7)
                        .background(palette.primary.opacity(0.10), in: Capsule(style: .continuous))
                        .overlay(
                            Capsule(style: .continuous)
                                .strokeBorder(palette.primary.opacity(0.25), lineWidth: 1)
                        )
                    }
                    .buttonStyle(.plain)
                }
            }
            .padding(.top, 4)
        }
        .padding(.horizontal, 24)
        .padding(.vertical, 32)
    }
}
#endif
