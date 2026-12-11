import XCTest
@testable import QuenderinKit

final class TranscriptHistoryTests: XCTestCase {
    func testNewestTranscriptComesFirst() {
        var history = TranscriptHistory()
        let now = Date(timeIntervalSince1970: 1_000)
        XCTAssertTrue(history.record("first", at: now))
        XCTAssertTrue(history.record("second", at: now.addingTimeInterval(1)))
        XCTAssertEqual(history.entries.map(\.text), ["second", "first"])
        XCTAssertEqual(history.lastText, "second")
    }

    func testCapsAtTwentyAndMovesDuplicatesToTheTop() {
        var history = TranscriptHistory()
        for index in 0..<(TranscriptHistory.limit + 5) {
            history.record("entry \(index)")
        }
        XCTAssertEqual(history.entries.count, TranscriptHistory.limit)
        XCTAssertEqual(history.entries.first?.text, "entry \(TranscriptHistory.limit + 4)")
        XCTAssertEqual(history.entries.last?.text, "entry 5")

        history.record("entry 9")
        XCTAssertEqual(history.entries.first?.text, "entry 9")
        XCTAssertEqual(history.entries.filter { $0.text == "entry 9" }.count, 1)
    }

    func testEmptyAndDisabledTranscriptsAreNotRecorded() {
        var history = TranscriptHistory()
        XCTAssertFalse(history.record("   "))
        XCTAssertTrue(history.entries.isEmpty)
        history.record("kept")
        history.setEnabled(false)
        XCTAssertFalse(history.record("ignored"))
        XCTAssertEqual(history.entries.map(\.text), ["kept"])
        history.setEnabled(true)
        XCTAssertTrue(history.record("new"))
        XCTAssertEqual(history.entries.map(\.text), ["new", "kept"])
    }

    func testClearKeepsTheSetting() {
        var history = TranscriptHistory()
        history.record("hello")
        history.clear()
        XCTAssertTrue(history.entries.isEmpty)
        XCTAssertTrue(history.enabled)
    }

    @MainActor
    func testStorePersistsAndReloadsFromDisk() throws {
        let directory = FileManager.default.temporaryDirectory
            .appendingPathComponent("quenderin-history-\(UUID().uuidString)", isDirectory: true)
        defer { try? FileManager.default.removeItem(at: directory) }
        let file = directory.appendingPathComponent("history.json")

        let store = TranscriptHistoryStore(fileURL: file)
        store.record("persisted words")
        XCTAssertTrue(FileManager.default.fileExists(atPath: file.path))

        let reloaded = TranscriptHistoryStore(fileURL: file)
        XCTAssertEqual(reloaded.lastText, "persisted words")

        reloaded.clear()
        XCTAssertEqual(TranscriptHistoryStore(fileURL: file).entries, [])
    }

    @MainActor
    func testTurningTheStoreOffStopsRecordingButKeepsExistingTextUntilClear() throws {
        let file = FileManager.default.temporaryDirectory
            .appendingPathComponent("quenderin-history-off-\(UUID().uuidString).json")
        defer { try? FileManager.default.removeItem(at: file) }
        let store = TranscriptHistoryStore(fileURL: file)
        store.record("private words")
        store.setEnabled(false)
        store.record("ignored")
        XCTAssertFalse(store.enabled)
        XCTAssertEqual(store.lastText, "private words")
        let reloaded = TranscriptHistoryStore(fileURL: file)
        XCTAssertFalse(reloaded.enabled)
        XCTAssertEqual(reloaded.lastText, "private words")
        reloaded.clear()
        XCTAssertNil(TranscriptHistoryStore(fileURL: file).lastText)
    }

    @MainActor
    func testCorruptFileStartsEmpty() throws {
        let file = FileManager.default.temporaryDirectory
            .appendingPathComponent("quenderin-history-corrupt-\(UUID().uuidString).json")
        defer { try? FileManager.default.removeItem(at: file) }
        try Data("{not json".utf8).write(to: file)
        let store = TranscriptHistoryStore(fileURL: file)
        XCTAssertTrue(store.entries.isEmpty)
        XCTAssertTrue(store.enabled)
    }
}
