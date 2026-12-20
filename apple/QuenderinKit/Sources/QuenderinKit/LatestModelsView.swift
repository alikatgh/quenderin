#if canImport(SwiftUI)
import SwiftUI

@MainActor
final class LatestModelsController: ObservableObject {
    static let shared = LatestModelsController()
    @Published private(set) var snapshot: ModelReleaseSnapshot?
    @Published private(set) var refreshing = false
    private let repository: ModelReleaseRepository?

    init() {
        let data = Bundle.module.url(forResource: "model-releases", withExtension: "json")
            .flatMap { try? Data(contentsOf: $0) }
        let root = FileManager.default.urls(for: .applicationSupportDirectory, in: .userDomainMask).first
        if let data, let root {
            repository = try? ModelReleaseRepository(
                cacheURL: root.appendingPathComponent("Quenderin/model-releases.json"), bundledData: data)
            if let feed = try? ModelReleaseFeed.decode(data) {
                snapshot = ModelReleaseSnapshot(feed: feed, saved: true, refreshFailed: false)
            }
        } else { repository = nil }
    }

    func refresh(force: Bool = false) async {
        guard !refreshing, let repository else { return }
        refreshing = true
        defer { refreshing = false }
        snapshot = await repository.current()
        snapshot = await repository.refresh(force: force)
    }
}

/// Shared by the Mac library and the Mac/iPhone picker. Unknown releases can be explored;
/// only hash-matched shipped entries expose the existing, device-gated install action.
struct LatestModelsView: View {
    @ObservedObject private var controller = LatestModelsController.shared
    @Environment(\.colorScheme) private var scheme
    let onSelect: (ModelEntry) -> Void
    @State private var maxGB = 3
    @State private var showAll = false

    var body: some View {
        let p = QuenderinPalette.of(scheme)
        VStack(alignment: .leading, spacing: 10) {
            HStack {
                Text("Latest model releases").font(.headline).foregroundStyle(p.onSurface)
                    .accessibilityAddTraits(.isHeader)
                Spacer()
                Button {
                    Task { await controller.refresh(force: true) }
                } label: {
                    Label("Refresh", systemImage: "arrow.clockwise")
                }
                .buttonStyle(.bordered).controlSize(.small).disabled(controller.refreshing)
            }
            Text("Explore new GGUFs. File size is a download estimate; new architectures need compatibility checks before becoming a recommendation.")
                .font(.caption).foregroundStyle(p.onSurfaceVariant)
                .fixedSize(horizontal: false, vertical: true)
            Picker("Maximum download", selection: $maxGB) {
                Text("≤ 3 GB").tag(3)
                Text("≤ 6 GB").tag(6)
                Text("All sizes").tag(24)
            }
            .pickerStyle(.segmented)
            if let snapshot = controller.snapshot {
                HStack(spacing: 6) {
                    if controller.refreshing { ProgressView().controlSize(.small) }
                    Text(status(snapshot))
                        .font(.caption2).foregroundStyle(p.onSurfaceVariant)
                }
                let filtered = snapshot.feed.models.filter { $0.downloadGB <= Double(maxGB) }
                let shown = showAll ? filtered : Array(filtered.prefix(3))
                if filtered.isEmpty {
                    Text("No releases within this download size. Try a larger limit.")
                        .font(.caption).foregroundStyle(p.onSurfaceVariant)
                }
                ForEach(shown) { release in
                    releaseRow(release, palette: p)
                }
                if filtered.count > 3 {
                    Button { showAll.toggle() } label: {
                        if showAll { Text("Show fewer") }
                        else { Text("Show all \(filtered.count) releases") }
                    }.font(.callout)
                }
            } else {
                Text("The release list is unavailable. Your installed and built-in models remain available.")
                    .font(.caption).foregroundStyle(p.onSurfaceVariant)
            }
            if let glimmer = ModelCatalog.entry(id: "muse-glimmer-1.5-30b") {
                let fit = fitness(glimmer)
                let supported = ModelRuntimeSupport.supports(glimmer)
                VStack(alignment: .leading, spacing: 5) {
                    HStack(spacing: 6) {
                        Text("Muse Glimmer 1.5 · 30B")
                            .font(.callout.weight(.semibold))
                            .foregroundStyle(p.onSurface)
                        Text("Apache 2.0")
                            .font(.caption2.weight(.medium))
                            .foregroundStyle(p.primary)
                            .padding(.horizontal, 6)
                            .padding(.vertical, 2)
                            .background(p.primary.opacity(0.12), in: Capsule())
                    }
                    Text("\(glimmer.sizeLabel) · Q4_K_M · single GGUF. Meta’s dense 30B local reasoning model — enable Think in chat to inspect its reasoning step-by-step. Still-image vision projector is also available in Vision.")
                        .font(.caption).foregroundStyle(p.onSurfaceVariant)
                        .fixedSize(horizontal: false, vertical: true)
                    Text(supported ? fit.message : ModelRuntimeSupport.unavailableReason(for: glimmer))
                        .font(.caption2).foregroundStyle(supported && fit.canLoad ? p.statusText : .orange)
                        .fixedSize(horizontal: false, vertical: true)
                    HStack(spacing: 10) {
                        Button("Choose Muse Glimmer 1.5") { onSelect(glimmer) }
                            .buttonStyle(.borderedProminent).tint(p.primary).controlSize(.small)
                            .disabled(!supported || !fit.canLoad)
                        Link("Meta release notes ↗", destination: URL(string: "https://research.meta.ai/blog/muse-glimmer-1-5")!)
                            .font(.caption).foregroundStyle(p.primary)
                    }
                }
                .padding(12)
                .frame(maxWidth: .infinity, alignment: .leading)
                .background(p.surface, in: RoundedRectangle(cornerRadius: 12))
                .overlay(RoundedRectangle(cornerRadius: 12).strokeBorder(p.primary.opacity(0.28), lineWidth: 1))
                .padding(.top, 6)
            }
            if let muse = ModelCatalog.entry(id: "muse-spark-open-q2-k") {
                let fit = fitness(muse)
                let supported = ModelRuntimeSupport.supports(muse)
                VStack(alignment: .leading, spacing: 5) {
                    Text(muse.label).font(.callout.weight(.semibold)).foregroundStyle(p.onSurface)
                    Text("\(muse.sizeLabel) across \(muse.artifacts?.count ?? 0) files. Experimental local support; 42B active parameters do not describe its storage or memory requirements.")
                        .font(.caption).foregroundStyle(p.onSurfaceVariant)
                        .fixedSize(horizontal: false, vertical: true)
                    Text(supported ? fit.message : ModelRuntimeSupport.museUnavailableMessage)
                        .font(.caption2).foregroundStyle(supported && fit.canLoad ? p.statusText : .orange)
                        .fixedSize(horizontal: false, vertical: true)
                    Button("Choose \(muse.label)") { onSelect(muse) }
                        .buttonStyle(.bordered).controlSize(.small).disabled(!supported || !fit.canLoad)
                    Link("Muse Spark setup and license ↗", destination: URL(string: "https://dev.meta.ai/docs/muse-spark-open")!)
                        .font(.caption).foregroundStyle(p.primary)
                }.padding(.top, 8)
            }
        }
        .padding(14)
        .background(p.surfaceVariant.opacity(0.4), in: RoundedRectangle(cornerRadius: 14))
        .overlay(RoundedRectangle(cornerRadius: 14).strokeBorder(p.onSurfaceVariant.opacity(0.15), lineWidth: 1))
        .task { await controller.refresh() }
    }

    private func status(_ snapshot: ModelReleaseSnapshot) -> String {
        let date = ModelReleaseFeed.date(snapshot.feed.checkedAt)
            .map { $0.formatted(date: .abbreviated, time: .shortened) } ?? snapshot.feed.checkedAt
        let source = snapshot.saved ? String(localized: "Saved snapshot") : String(localized: "Checked online")
        let partial = snapshot.feed.partial ? String(localized: " · partial results") : ""
        let failure = snapshot.refreshFailed ? String(localized: " · refresh unavailable") : ""
        return "\(source) · \(date)\(partial)\(failure)"
    }

    @ViewBuilder
    private func releaseRow(_ release: ModelRelease, palette p: QuenderinPalette) -> some View {
        VStack(alignment: .leading, spacing: 5) {
            Text(release.name).font(.callout.weight(.semibold)).foregroundStyle(p.onSurface)
                .fixedSize(horizontal: false, vertical: true)
            let date = ModelReleaseFeed.date(release.createdAt)
                .map { $0.formatted(date: .abbreviated, time: .omitted) } ?? String(release.createdAt.prefix(10))
            Text("\(release.downloadGB, specifier: "%.1f") GB · \(release.quantization) · released \(date)")
                .font(.caption.monospacedDigit()).foregroundStyle(p.onSurfaceVariant)
            if let entry = release.catalogEntry() {
                let fitness = fitness(entry)
                let supported = ModelRuntimeSupport.supports(entry)
                Text(LocalizedStringKey(!supported ? (ModelRuntimeSupport.isMuse(entry) ? "Requires a compatible Muse runtime" : "Requires a compatible Prism runtime") : fitness.canLoad ? "Available in this app · estimated memory fit" : "Available in this app · too large for this device"))
                    .font(.caption2).foregroundStyle(supported && fitness.canLoad ? p.statusText : .orange)
                Button("Choose \(entry.label)") { onSelect(entry) }
                    .buttonStyle(.bordered).controlSize(.small).disabled(!supported || !fitness.canLoad)
            } else {
                Text("Compatibility not tested in this app")
                    .font(.caption2).foregroundStyle(p.onSurfaceVariant)
            }
            Link("Model card and license ↗", destination: release.sourceURL)
                .font(.caption).foregroundStyle(p.primary)
        }
        .frame(maxWidth: .infinity, alignment: .leading)
        .padding(.vertical, 8)
    }

    private func fitness(_ model: ModelEntry) -> MemoryCheckResult {
        #if os(iOS)
        IPhoneModelSelector.fitness(of: model, for: DeviceProfiler.current())
        #else
        MemoryFitness.check(for: model)
        #endif
    }
}
#endif
