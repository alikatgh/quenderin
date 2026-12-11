import Darwin
import Foundation

public struct VoiceModelInstaller: Sendable {
    public typealias Download = @Sendable (URL, URL, Int64, Bool) -> AsyncThrowingStream<DownloadEvent, Error>

    public let directory: URL
    private let coordinator: DownloadCoordinator
    private let availableBytes: @Sendable (URL) -> Int64
    private let download: Download

    public init(
        directory: URL = SpeechModelInstaller.defaultDirectory,
        coordinator: DownloadCoordinator = .shared,
        availableBytes: @escaping @Sendable (URL) -> Int64 = { DiskSpace.availableBytes(at: $0) },
        download: Download? = nil
    ) {
        self.directory = directory
        self.coordinator = coordinator
        self.availableBytes = availableBytes
        self.download = download ?? { url, destination, bytes, allowsCellular in
            ImageComponentDownloader.stream(from: url, to: destination, bytes: bytes,
                                            allowsCellularAccess: allowsCellular)
        }
    }

    public func install(_ model: SpeechModel, policy: DownloadPolicy,
                        network: NetworkStatus) -> AsyncThrowingStream<DownloadEvent, Error> {
        AsyncThrowingStream(bufferingPolicy: .bufferingNewest(1)) { continuation in
            let task = Task.detached(priority: .utility) {
                do {
                    let file = try self.destination(for: model)
                    try await self.withClaim(file) {
                        try await self.install(model, to: file, policy: policy, network: network) {
                            continuation.yield(.progress($0))
                        }
                    }
                    continuation.yield(.finished(file))
                    continuation.finish()
                } catch {
                    continuation.finish(throwing: error)
                }
            }
            continuation.onTermination = { @Sendable _ in task.cancel() }
        }
    }

    public func remove(_ model: SpeechModel) async throws {
        let file = try destination(for: model)
        try await withClaim(file) {
            try SpeechModelFileUse.change(file) {
                try FileManager.default.removeItem(at: file)
            }
        }
    }

    private func destination(for model: SpeechModel) throws -> URL {
        try model.validate()
        guard !model.isOnDeviceFramework, let filename = model.localFilename,
              directory.resolvingSymlinksInPath().standardizedFileURL == directory.standardizedFileURL else {
            throw SpeechEngineError.invalid("Invalid local speech model location.")
        }
        return directory.appendingPathComponent(filename)
    }

    private func withClaim(_ file: URL, operation: () async throws -> Void) async throws {
        guard await coordinator.claim(file.path) else {
            throw SpeechEngineError.invalid("This speech model is already being installed or removed.")
        }
        do {
            try Task.checkCancellation()
            try await operation()
        } catch {
            await coordinator.release(file.path)
            throw error
        }
        await coordinator.release(file.path)
    }

    private func install(_ model: SpeechModel, to file: URL, policy: DownloadPolicy, network: NetworkStatus,
                         progress: (Double) -> Void) async throws {
        guard model.access == "public", let url = model.downloadURL,
              let bytes = model.bytes, let digest = model.sha256 else {
            throw SpeechEngineError.invalid("This speech model is not available for download.")
        }
        let files = FileManager.default
        if files.fileExists(atPath: file.path) {
            do {
                try SpeechModelInstaller.verifyFile(at: file, expectedBytes: bytes, expectedSha256: digest, label: model.label)
                return
            } catch is SpeechEngineError {
                // Keep the existing file in place until a verified replacement is ready.
            }
        }
        if let reason = policy.reason(for: network) { throw SpeechEngineError.invalid(reason) }
        try files.createDirectory(at: directory, withIntermediateDirectories: true)
        #if os(iOS)
        var excludedDirectory = directory
        var resources = URLResourceValues()
        resources.isExcludedFromBackup = true
        try excludedDirectory.setResourceValues(resources)
        #endif
        let stagingRoot = directory.appendingPathComponent(".speech-\(model.id.prefix(100))-\(digest).partial", isDirectory: true)
        if files.fileExists(atPath: stagingRoot.path) {
            try files.removeItem(at: stagingRoot)
        }
        let storage = DiskSpace.check(label: model.label, downloadBytes: bytes,
                                      availableBytes: availableBytes(directory))
        guard storage.hasRoom else { throw SpeechEngineError.invalid(storage.message) }

        // A fresh child path prevents a cancelled URLSession callback from writing into a retry's
        // staging file. The model-specific parent lets a retry recover disk space after a crash.
        let staging = stagingRoot.appendingPathComponent(UUID().uuidString, isDirectory: true)
        defer { try? files.removeItem(at: stagingRoot) }
        try files.createDirectory(at: staging, withIntermediateDirectories: true)
        let partial = staging.appendingPathComponent("model.partial")
        var transferFinished = false
        for try await event in download(url, partial, bytes, policy == .wifiOrCellular) {
            switch event {
            case .progress(let fraction): progress(fraction)
            case .finished: transferFinished = true
            }
        }
        try Task.checkCancellation()
        guard transferFinished else { throw SpeechEngineError.invalid("The speech model download ended early.") }
        progress(1)
        try SpeechModelInstaller.verifyFile(at: partial, expectedBytes: bytes, expectedSha256: digest, label: model.label)
        try SpeechModelFileUse.change(file) {
            try Task.checkCancellation()
            // The staging directory and final file share a volume. Rename can replace an old
            // file in a single operation, including when the old file failed verification.
            guard rename(partial.path, file.path) == 0 else {
                throw SpeechEngineError.invalid("Could not install the verified speech model.")
            }
        }
    }
}

/// Coordinates file changes with native verification, model loading and transcription.
enum SpeechModelFileUse {
    private final class Usage: @unchecked Sendable {
        let lock = NSLock()
        var readers: [String: Int] = [:]
    }

    private static let usage = Usage()

    static func reading<T>(_ file: URL, operation: () throws -> T) rethrows -> T {
        let key = file.standardizedFileURL.path
        usage.lock.withLock { usage.readers[key, default: 0] += 1 }
        defer {
            usage.lock.withLock {
                if let count = usage.readers[key], count > 1 { usage.readers[key] = count - 1 }
                else { usage.readers.removeValue(forKey: key) }
            }
        }
        return try operation()
    }

    static func change(_ file: URL, operation: () throws -> Void) throws {
        try usage.lock.withLock {
            guard usage.readers[file.standardizedFileURL.path] == nil else {
                throw SpeechEngineError.invalid("This speech model is in use. Try again after transcription finishes.")
            }
            try operation()
        }
    }
}
