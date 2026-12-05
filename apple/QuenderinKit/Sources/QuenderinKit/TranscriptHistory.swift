import Foundation
import Combine

/// Small, local dictation history. Newest first, capped at 20 entries (the same default
/// as Handy's history limit). Audio is never stored — only the finished text.
public struct TranscriptHistoryEntry: Codable, Equatable, Sendable {
    public let text: String
    public let createdAt: Date

    public init(text: String, createdAt: Date) {
        self.text = text
        self.createdAt = createdAt
    }
}

public struct TranscriptHistory: Codable, Equatable, Sendable {
    public static let limit = 20

    public private(set) var enabled: Bool
    public private(set) var entries: [TranscriptHistoryEntry]

    public init(enabled: Bool = true, entries: [TranscriptHistoryEntry] = []) {
        self.enabled = enabled
        self.entries = Array(entries.filter { !$0.text.trimmingCharacters(in: .whitespacesAndNewlines).isEmpty }
            .prefix(Self.limit))
    }

    public var lastText: String? { entries.first?.text }

    /// Repeating a phrase moves it to the top instead of filling the cap with duplicates.
    @discardableResult
    public mutating func record(_ transcript: String, at date: Date = Date()) -> Bool {
        let text = transcript.trimmingCharacters(in: .whitespacesAndNewlines)
        guard enabled, !text.isEmpty else { return false }
        entries.removeAll { $0.text == text }
        entries.insert(TranscriptHistoryEntry(text: text, createdAt: date), at: 0)
        if entries.count > Self.limit { entries.removeLast(entries.count - Self.limit) }
        return true
    }

    public mutating func clear() { entries = [] }
    public mutating func setEnabled(_ enabled: Bool) { self.enabled = enabled }
    public mutating func remove(at index: Int) {
        guard entries.indices.contains(index) else { return }
        entries.remove(at: index)
    }
}

/// Persists the history as JSON under Application Support/Quenderin. Small enough that
/// synchronous writes are fine and keep the Settings toggle immediate.
@MainActor
public final class TranscriptHistoryStore: ObservableObject {
    public static let shared = TranscriptHistoryStore()

    @Published public private(set) var history: TranscriptHistory
    private let fileURL: URL

    public var lastText: String? { history.lastText }
    public var entries: [TranscriptHistoryEntry] { history.entries }
    public var enabled: Bool { history.enabled }

    public init(fileURL: URL = TranscriptHistoryStore.defaultFileURL) {
        self.fileURL = fileURL
        self.history = Self.load(from: fileURL)
    }

    public static var defaultFileURL: URL {
        let base = (try? FileManager.default.url(for: .applicationSupportDirectory,
                                                in: .userDomainMask,
                                                appropriateFor: nil,
                                                create: true))
            ?? FileManager.default.temporaryDirectory
        return base.appendingPathComponent("Quenderin", isDirectory: true)
            .appendingPathComponent("transcript-history.json")
    }

    public func record(_ transcript: String, at date: Date = Date()) {
        guard history.record(transcript, at: date) else { return }
        save()
    }

    public func clear() {
        history.clear()
        save()
    }

    public func setEnabled(_ enabled: Bool) {
        guard enabled != history.enabled else { return }
        history.setEnabled(enabled)
        save()
    }

    public func remove(at offsets: IndexSet) {
        for index in offsets.sorted(by: >) { history.remove(at: index) }
        save()
    }

    private func save() {
        do {
            try FileManager.default.createDirectory(at: fileURL.deletingLastPathComponent(),
                                                    withIntermediateDirectories: true)
            let data = try JSONEncoder().encode(history)
            try data.write(to: fileURL, options: .atomic)
        } catch {
            // The in-memory history still works when Application Support is read-only.
        }
    }

    private static func load(from fileURL: URL) -> TranscriptHistory {
        guard let data = try? Data(contentsOf: fileURL),
              let decoded = try? JSONDecoder().decode(TranscriptHistory.self, from: data) else {
            return TranscriptHistory()
        }
        return decoded
    }
}
