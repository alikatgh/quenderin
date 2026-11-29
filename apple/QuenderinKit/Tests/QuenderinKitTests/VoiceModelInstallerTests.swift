import CryptoKit
import Dispatch
import XCTest
@testable import QuenderinKit

final class VoiceModelInstallerTests: XCTestCase {
    private let bytes = Data("synthetic speech fixture".utf8)

    private func fixture() throws -> (URL, SpeechModel, URL) {
        let location = FileManager.default.temporaryDirectory
            .appendingPathComponent(UUID().uuidString, isDirectory: true)
        try FileManager.default.createDirectory(at: location, withIntermediateDirectories: true)
        let directory = location.resolvingSymlinksInPath()
        addTeardownBlock { try FileManager.default.removeItem(at: directory) }
        let digest = SHA256.hash(data: bytes).map { String(format: "%02x", $0) }.joined()
        let model = SpeechModel(id: "english", label: "English fixture", engine: "transcribe.cpp",
                                architecture: "parakeet", variant: "fixture", repo: "fixtures/pinned",
                                revision: String(repeating: "a", count: 40), filename: "english.gguf",
                                localFilename: "english.gguf", bytes: Int64(bytes.count), sha256: digest,
                                languages: ["en"], acceptsLanguageHint: true, supportsLanguageDetection: false,
                                streams: false, vocabularyUse: "none", realtime: nil, wordErrorRate: nil,
                                license: "MIT", access: "public")
        return (directory, model, directory.appendingPathComponent("english.gguf"))
    }

    func testVerifyStagedBytesBeforePublishingAndReuseOffline() async throws {
        let (directory, model, final) = try fixture()
        let data = bytes
        let installer = VoiceModelInstaller(directory: directory, availableBytes: { _ in .max }) { _, partial, expected, cellular in
            XCTAssertEqual(partial.pathExtension, "partial")
            XCTAssertEqual(expected, Int64(data.count))
            XCTAssertFalse(cellular)
            return AsyncThrowingStream { continuation in
                do {
                    try data.write(to: partial)
                    XCTAssertFalse(FileManager.default.fileExists(atPath: final.path))
                    continuation.yield(.progress(0.5))
                    continuation.yield(.finished(partial))
                    continuation.finish()
                } catch { continuation.finish(throwing: error) }
            }
        }
        try await install(installer, model: model, final: final)
        XCTAssertEqual(try Data(contentsOf: final), data)
        XCTAssertEqual(try FileManager.default.contentsOfDirectory(atPath: directory.path), [final.lastPathComponent])
        try await install(installer, model: model, final: final, network: .none)
    }

    func testChecksumAndSizeFailureKeepExistingBytes() async throws {
        let (directory, model, final) = try fixture()
        let old = Data(repeating: 2, count: bytes.count)
        try old.write(to: final)
        for bad in [Data(repeating: 1, count: bytes.count), Data([1])] {
            let installer = VoiceModelInstaller(directory: directory, availableBytes: { _ in .max }) { _, partial, _, _ in
                AsyncThrowingStream { continuation in
                    do {
                        try bad.write(to: partial)
                        continuation.yield(.finished(partial))
                        continuation.finish()
                    } catch { continuation.finish(throwing: error) }
                }
            }
            do {
                try await install(installer, model: model, final: final)
                XCTFail("Invalid bytes were installed.")
            } catch {
                XCTAssertTrue(error is SpeechEngineError)
            }
            XCTAssertEqual(try Data(contentsOf: final), old)
            XCTAssertEqual(try FileManager.default.contentsOfDirectory(atPath: directory.path), [final.lastPathComponent])
        }
    }

    func testCancellationLeavesNoFinalOrPartialFile() async throws {
        let (directory, model, final) = try fixture()
        let (started, signal) = AsyncStream<Void>.makeStream()
        let coordinator = DownloadCoordinator()
        let installer = VoiceModelInstaller(directory: directory, coordinator: coordinator, availableBytes: { _ in .max }) { _, partial, _, _ in
            AsyncThrowingStream { continuation in
                continuation.onTermination = { _ in signal.finish() }
                do {
                    try Data([1]).write(to: partial)
                    signal.yield(())
                    continuation.yield(.progress(0.1))
                } catch { continuation.finish(throwing: error) }
            }
        }
        let consumer = Task {
            defer { signal.finish() }
            for try await event in installer.install(model, policy: .wifiOnly, network: .wifi) {
                if case .finished = event { XCTFail("An interrupted download was published.") }
            }
        }
        var staged = false
        for await _ in started {
            staged = true
            break
        }
        XCTAssertTrue(staged)
        consumer.cancel()
        _ = await consumer.result
        for _ in 0..<200 {
            if !(await coordinator.isClaimed(final.path)) { break }
            try await Task.sleep(for: .milliseconds(10))
        }
        XCTAssertFalse(FileManager.default.fileExists(atPath: final.path))
        XCTAssertTrue(try FileManager.default.contentsOfDirectory(atPath: directory.path).isEmpty)
    }

    func testPolicyAndSpaceBlockWithoutStartingTransport() async throws {
        let (directory, model, final) = try fixture()
        let installer = VoiceModelInstaller(directory: directory, availableBytes: { _ in 0 }) { _, _, _, _ in
            XCTFail("Policy or storage should block the download before transport.")
            return AsyncThrowingStream { $0.finish() }
        }
        for (network, message) in [(NetworkStatus.cellular, "cellular"), (.none, "internet"), (.wifi, "space")] {
            do {
                try await install(installer, model: model, final: final, network: network)
                XCTFail("Expected a preflight failure.")
            } catch {
                XCTAssertTrue(error.localizedDescription.contains(message))
            }
        }
    }

    func testRemoveRejectsAFileInUse() throws {
        let (_, _, final) = try fixture()
        try bytes.write(to: final)
        try SpeechModelFileUse.reading(final) {
            XCTAssertThrowsError(try SpeechModelFileUse.change(final) {
                try FileManager.default.removeItem(at: final)
            })
            XCTAssertTrue(FileManager.default.fileExists(atPath: final.path))
        }
        try SpeechModelFileUse.change(final) { try FileManager.default.removeItem(at: final) }
        XCTAssertFalse(FileManager.default.fileExists(atPath: final.path))
    }

    func testInstallerRemoveRejectsAFileInUse() async throws {
        let (directory, model, final) = try fixture()
        try bytes.write(to: final)
        let installer = VoiceModelInstaller(directory: directory, coordinator: DownloadCoordinator())
        let acquired = XCTestExpectation(description: "reading lease acquired")
        let released = XCTestExpectation(description: "reading lease released")
        let release = DispatchSemaphore(value: 0)
        DispatchQueue.global().async {
            SpeechModelFileUse.reading(final) {
                acquired.fulfill()
                XCTAssertEqual(release.wait(timeout: .now() + 10), .success)
            }
            released.fulfill()
        }

        guard await XCTWaiter.fulfillment(of: [acquired], timeout: 5) == .completed else {
            release.signal()
            return XCTFail("The reading lease was not acquired.")
        }
        do {
            try await installer.remove(model)
            XCTFail("Removing an in-use speech model should fail.")
        } catch SpeechEngineError.invalid(let message) {
            XCTAssertTrue(message.contains("in use"), message)
        } catch {
            XCTFail("Unexpected removal error: \(error)")
        }
        XCTAssertEqual(try Data(contentsOf: final), bytes)

        release.signal()
        guard await XCTWaiter.fulfillment(of: [released], timeout: 5) == .completed else {
            return XCTFail("The reading lease was not released.")
        }
        try await installer.remove(model)
        XCTAssertFalse(FileManager.default.fileExists(atPath: final.path))
    }

    private func install(_ installer: VoiceModelInstaller, model: SpeechModel, final: URL,
                         network: NetworkStatus = .wifi) async throws {
        var installed: URL?
        for try await event in installer.install(model, policy: .wifiOnly, network: network) {
            if case .finished(let file) = event { installed = file }
        }
        XCTAssertEqual(installed, final)
    }
}
