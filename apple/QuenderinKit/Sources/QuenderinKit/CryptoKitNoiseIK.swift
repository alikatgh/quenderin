import Foundation
#if canImport(CryptoKit)
import CryptoKit

/// Pure Apple OS CryptoKit implementation of Noise_IK_25519_ChaChaPoly_SHA256
/// for Quenderin's DSH Remote v1 secure link.
///
/// Every cryptographic primitive (X25519 key agreement, ChaCha20-Poly1305 AEAD,
/// SHA-256, HMAC-SHA256) is provided directly by Apple's operating-system
/// CryptoKit framework — zero third-party bundled cryptographic libraries.
internal enum CryptoKitNoiseRole: Sendable, Equatable {
    case initiator
    case responder
}

internal struct CryptoKitNoiseHandshakeRead: Sendable {
    let payload: Data
    let response: Data?
    let complete: Bool
}

internal enum CryptoKitNoise {
    static let protocolName = Data("Noise_IK_25519_ChaChaPoly_SHA256".utf8) // exactly 32 bytes
    static let maxMessage = 65_535
    static let tagSize = 16
    static let maxFieldBytes = 1_024
    static let maxNonce: UInt64 = UInt64.max - 1 // Noise rev 34 §5.1 forbids 2^64 - 1
    static let maximumCounter: Int64 = 9_007_199_254_740_991

    static func constantTimeEqual(_ lhs: Data, _ rhs: Data) -> Bool {
        guard lhs.count == rhs.count else { return false }
        var diff: UInt8 = 0
        for (a, b) in zip(lhs, rhs) {
            diff |= a ^ b
        }
        return diff == 0
    }

    static func isAllZero(_ data: Data) -> Bool {
        var acc: UInt8 = 0
        for byte in data { acc |= byte }
        return acc == 0
    }

    static func zeroize(_ data: inout Data) {
        guard !data.isEmpty else { return }
        data.resetBytes(in: data.startIndex..<data.endIndex)
    }

    static func derivePublicKey(privateSeed: Data) throws -> Data {
        guard privateSeed.count == 32 else { throw RemoteHarnessCryptoError.invalidKey }
        let key: Curve25519.KeyAgreement.PrivateKey
        do {
            key = try Curve25519.KeyAgreement.PrivateKey(rawRepresentation: privateSeed)
        } catch {
            throw RemoteHarnessCryptoError.invalidKey
        }
        let pub = key.publicKey.rawRepresentation
        guard pub.count == 32, !isAllZero(pub) else { throw RemoteHarnessCryptoError.invalidKey }
        return pub
    }

    static func makePrologue(connectionID: String, hostDeviceID: String, clientDeviceID: String) throws -> Data {
        for field in [connectionID, hostDeviceID, clientDeviceID] {
            guard !field.isEmpty, !field.contains("\0"), field.utf8.count <= maxFieldBytes else {
                throw RemoteHarnessCryptoError.invalidContext
            }
        }
        return Data("DSH-REMOTE\0v=1\0connection=\(connectionID)\0host=\(hostDeviceID)\0client=\(clientDeviceID)".utf8)
    }

    fileprivate static func sha256(_ chunks: Data...) -> Data {
        var hasher = SHA256()
        for chunk in chunks { hasher.update(data: chunk) }
        return Data(hasher.finalize())
    }

    fileprivate static func hmacSHA256(key: Data, data: Data) -> Data {
        let mac = HMAC<SHA256>.authenticationCode(for: data, using: SymmetricKey(data: key))
        return Data(mac)
    }

    fileprivate static func hkdf2(chainingKey: Data, inputKeyMaterial: Data) -> (Data, Data) {
        var tempKey = hmacSHA256(key: chainingKey, data: inputKeyMaterial)
        defer { zeroize(&tempKey) }
        let out1 = hmacSHA256(key: tempKey, data: Data([0x01]))
        var input2 = out1
        input2.append(0x02)
        defer { zeroize(&input2) }
        let out2 = hmacSHA256(key: tempKey, data: input2)
        return (out1, out2)
    }

    fileprivate static func dh(privateKey: Curve25519.KeyAgreement.PrivateKey, publicKeyBytes: Data) throws -> Data {
        guard publicKeyBytes.count == 32, !isAllZero(publicKeyBytes) else {
            throw RemoteHarnessCryptoError.invalidKey
        }
        let publicKey: Curve25519.KeyAgreement.PublicKey
        do {
            publicKey = try Curve25519.KeyAgreement.PublicKey(rawRepresentation: publicKeyBytes)
        } catch {
            throw RemoteHarnessCryptoError.invalidKey
        }
        let secret: SharedSecret
        do {
            secret = try privateKey.sharedSecretFromKeyAgreement(with: publicKey)
        } catch {
            throw RemoteHarnessCryptoError.invalidKey
        }
        let raw = secret.withUnsafeBytes { Data($0) }
        guard raw.count == 32, !isAllZero(raw) else {
            throw RemoteHarnessCryptoError.invalidKey
        }
        return raw
    }

    fileprivate static func makeNonce(_ counter: UInt64) throws -> ChaChaPoly.Nonce {
        guard counter <= maxNonce else { throw RemoteHarnessCryptoError.counter }
        var bytes = Data(count: 12)
        var le = counter.littleEndian
        withUnsafeBytes(of: &le) { src in
            bytes.replaceSubrange(4..<12, with: src)
        }
        do {
            return try ChaChaPoly.Nonce(data: bytes)
        } catch {
            throw RemoteHarnessCryptoError.failed
        }
    }

    fileprivate static func aeadEncrypt(key: Data, counter: UInt64, ad: Data, plaintext: Data) throws -> Data {
        let nonce = try makeNonce(counter)
        do {
            let sealed = try ChaChaPoly.seal(plaintext, using: SymmetricKey(data: key), nonce: nonce, authenticating: ad)
            var out = Data(capacity: sealed.ciphertext.count + sealed.tag.count)
            out.append(sealed.ciphertext)
            out.append(sealed.tag)
            return out
        } catch {
            throw RemoteHarnessCryptoError.failed
        }
    }

    fileprivate static func aeadDecrypt(key: Data, counter: UInt64, ad: Data, ciphertext: Data) throws -> Data {
        guard ciphertext.count >= tagSize else { throw RemoteHarnessCryptoError.invalidMessage }
        let nonce = try makeNonce(counter)
        let splitIndex = ciphertext.index(ciphertext.endIndex, offsetBy: -tagSize)
        let body = ciphertext[ciphertext.startIndex..<splitIndex]
        let tag = ciphertext[splitIndex..<ciphertext.endIndex]
        do {
            let box = try ChaChaPoly.SealedBox(nonce: nonce, ciphertext: body, tag: tag)
            return try ChaChaPoly.open(box, using: SymmetricKey(data: key), authenticating: ad)
        } catch {
            throw RemoteHarnessCryptoError.authentication
        }
    }
}

private struct CipherState {
    private var key: Data?
    private(set) var nonce: UInt64 = 0

    var hasKey: Bool { key != nil }

    mutating func initializeKey(_ newKey: Data) {
        if var old = key { CryptoKitNoise.zeroize(&old) }
        key = newKey
        nonce = 0
    }

    mutating func encryptWithAd(_ ad: Data, plaintext: Data) throws -> Data {
        guard let k = key else { return plaintext }
        guard nonce < CryptoKitNoise.maxNonce else { throw RemoteHarnessCryptoError.counter }
        let out = try CryptoKitNoise.aeadEncrypt(key: k, counter: nonce, ad: ad, plaintext: plaintext)
        nonce += 1
        return out
    }

    mutating func decryptWithAd(_ ad: Data, ciphertext: Data) throws -> Data {
        guard let k = key else { return ciphertext }
        guard nonce < CryptoKitNoise.maxNonce else { throw RemoteHarnessCryptoError.counter }
        // Only advance nonce on successful authentication (DSH contract).
        let out = try CryptoKitNoise.aeadDecrypt(key: k, counter: nonce, ad: ad, ciphertext: ciphertext)
        nonce += 1
        return out
    }

    mutating func clear() {
        if var old = key { CryptoKitNoise.zeroize(&old) }
        key = nil
        nonce = 0
    }
}

private struct SymmetricState {
    var cipher = CipherState()
    var ck: Data
    var h: Data

    init() {
        // Noise rev 34 §5.2: len(protocolName) == 32 <= HASHLEN (32), so h = protocolName directly.
        precondition(CryptoKitNoise.protocolName.count == 32)
        self.h = CryptoKitNoise.protocolName
        self.ck = CryptoKitNoise.protocolName
    }

    mutating func mixHash(_ data: Data) {
        h = CryptoKitNoise.sha256(h, data)
    }

    mutating func mixKey(_ ikm: Data) {
        let (newCK, tempK) = CryptoKitNoise.hkdf2(chainingKey: ck, inputKeyMaterial: ikm)
        CryptoKitNoise.zeroize(&ck)
        ck = newCK
        cipher.initializeKey(tempK)
    }

    mutating func encryptAndHash(_ plaintext: Data) throws -> Data {
        let ciphertext = try cipher.encryptWithAd(h, plaintext: plaintext)
        mixHash(ciphertext)
        return ciphertext
    }

    mutating func decryptAndHash(_ ciphertext: Data) throws -> Data {
        let plaintext = try cipher.decryptWithAd(h, ciphertext: ciphertext)
        mixHash(ciphertext)
        return plaintext
    }

    mutating func split() -> (CipherState, CipherState) {
        let (k1, k2) = CryptoKitNoise.hkdf2(chainingKey: ck, inputKeyMaterial: Data())
        var c1 = CipherState(); c1.initializeKey(k1)
        var c2 = CipherState(); c2.initializeKey(k2)
        clear()
        return (c1, c2)
    }

    mutating func clear() {
        cipher.clear()
        CryptoKitNoise.zeroize(&ck)
        CryptoKitNoise.zeroize(&h)
    }
}

/// Thread-safe Noise_IK_25519_ChaChaPoly_SHA256 session built exclusively on Apple CryptoKit.
internal final class CryptoKitNoiseIKSession: @unchecked Sendable {
    private enum Phase {
        case handshake(HandshakeState)
        case transport(TransportState)
        case closed
    }

    private struct HandshakeState {
        var symmetric: SymmetricState
        var localStatic: Curve25519.KeyAgreement.PrivateKey
        var localEphemeral: Curve25519.KeyAgreement.PrivateKey?
        var remoteStatic: Data?
        var remoteEphemeral: Data?
        var isMyTurn: Bool
        var fixedEphemeral: Data?

        mutating func clear() {
            symmetric.clear()
            localEphemeral = nil
            if var rs = remoteStatic { CryptoKitNoise.zeroize(&rs); remoteStatic = nil }
            if var re = remoteEphemeral { CryptoKitNoise.zeroize(&re); remoteEphemeral = nil }
            if var fe = fixedEphemeral { CryptoKitNoise.zeroize(&fe); fixedEphemeral = nil }
        }
    }

    private struct TransportState {
        var send: CipherState
        var receive: CipherState
        var sent: Int64 = 0
        var received: Int64 = 0

        mutating func clear() {
            send.clear()
            receive.clear()
        }
    }

    private let lock = NSLock()
    private let role: CryptoKitNoiseRole
    private var enrolledPeerPublicKey: Data
    private var phase: Phase

    init(
        role: CryptoKitNoiseRole,
        localPrivateKey: Data,
        enrolledRemotePublicKey: Data,
        connectionID: String,
        hostDeviceID: String,
        clientDeviceID: String,
        fixedEphemeralPrivateKey: Data? = nil
    ) throws {
        guard localPrivateKey.count == 32,
              enrolledRemotePublicKey.count == 32,
              !CryptoKitNoise.isAllZero(enrolledRemotePublicKey) else {
            throw RemoteHarnessCryptoError.invalidKey
        }
        if let fixed = fixedEphemeralPrivateKey, fixed.count != 32 {
            throw RemoteHarnessCryptoError.invalidKey
        }
        let prologue = try CryptoKitNoise.makePrologue(
            connectionID: connectionID,
            hostDeviceID: hostDeviceID,
            clientDeviceID: clientDeviceID
        )
        let localStatic: Curve25519.KeyAgreement.PrivateKey
        do {
            localStatic = try Curve25519.KeyAgreement.PrivateKey(rawRepresentation: localPrivateKey)
        } catch {
            throw RemoteHarnessCryptoError.invalidKey
        }
        // Validate remote public key representation up front.
        do {
            _ = try Curve25519.KeyAgreement.PublicKey(rawRepresentation: enrolledRemotePublicKey)
        } catch {
            throw RemoteHarnessCryptoError.invalidKey
        }

        var symmetric = SymmetricState()
        symmetric.mixHash(prologue)
        // IK pre-message: <- s (responder's static public key is mixed into h).
        let responderStaticPub = role == .initiator ? enrolledRemotePublicKey : localStatic.publicKey.rawRepresentation
        symmetric.mixHash(responderStaticPub)

        let hs = HandshakeState(
            symmetric: symmetric,
            localStatic: localStatic,
            localEphemeral: nil,
            remoteStatic: role == .initiator ? enrolledRemotePublicKey : nil,
            remoteEphemeral: nil,
            isMyTurn: role == .initiator,
            fixedEphemeral: fixedEphemeralPrivateKey
        )
        self.role = role
        self.enrolledPeerPublicKey = enrolledRemotePublicKey
        self.phase = .handshake(hs)
    }

    deinit {
        closeUnlocked()
    }

    private func closeUnlocked() {
        switch phase {
        case .handshake(var hs):
            hs.clear()
        case .transport(var tr):
            tr.clear()
        case .closed:
            break
        }
        phase = .closed
        CryptoKitNoise.zeroize(&enrolledPeerPublicKey)
    }

    private func phaseError(_ phase: Phase) -> RemoteHarnessCryptoError {
        if case .closed = phase { return .closed }
        return .invalidState
    }

    private func makeEphemeral(fixed: Data?) throws -> Curve25519.KeyAgreement.PrivateKey {
        if let fixed {
            do {
                return try Curve25519.KeyAgreement.PrivateKey(rawRepresentation: fixed)
            } catch {
                throw RemoteHarnessCryptoError.invalidKey
            }
        }
        return Curve25519.KeyAgreement.PrivateKey()
    }

    /// Initiator message 1: -> e, es, s, ss
    func initiate(payload: Data = Data()) throws -> Data {
        lock.lock()
        defer { lock.unlock() }
        guard role == .initiator else { throw RemoteHarnessCryptoError.invalidState }
        guard case .handshake(var hs) = phase else { throw phaseError(phase) }
        guard hs.isMyTurn else { throw RemoteHarnessCryptoError.invalidState }
        guard payload.count <= CryptoKitNoise.maxMessage - 96 else {
            throw RemoteHarnessCryptoError.invalidMessage
        }
        guard let rs = hs.remoteStatic else {
            closeUnlocked()
            throw RemoteHarnessCryptoError.invalidState
        }
        do {
            let e = try makeEphemeral(fixed: hs.fixedEphemeral)
            hs.localEphemeral = e
            let ePub = e.publicKey.rawRepresentation
            var out = Data(capacity: payload.count + 96)
            // e
            out.append(ePub)
            hs.symmetric.mixHash(ePub)
            // es = DH(e, rs)
            var dhES = try CryptoKitNoise.dh(privateKey: e, publicKeyBytes: rs)
            defer { CryptoKitNoise.zeroize(&dhES) }
            hs.symmetric.mixKey(dhES)
            // s
            let encS = try hs.symmetric.encryptAndHash(hs.localStatic.publicKey.rawRepresentation)
            out.append(encS)
            // ss = DH(s, rs)
            var dhSS = try CryptoKitNoise.dh(privateKey: hs.localStatic, publicKeyBytes: rs)
            defer { CryptoKitNoise.zeroize(&dhSS) }
            hs.symmetric.mixKey(dhSS)
            // payload
            let encPayload = try hs.symmetric.encryptAndHash(payload)
            out.append(encPayload)
            hs.isMyTurn = false
            phase = .handshake(hs)
            return out
        } catch let error as RemoteHarnessCryptoError {
            hs.clear()
            closeUnlocked()
            throw error
        } catch {
            hs.clear()
            closeUnlocked()
            throw RemoteHarnessCryptoError.failed
        }
    }

    /// Reads handshake message (Responder reads msg 1 and emits msg 2; Initiator reads msg 2).
    func readHandshake(
        _ message: Data,
        responsePayload: Data = Data(),
        permitNonEmptyPayloads: Bool = false
    ) throws -> CryptoKitNoiseHandshakeRead {
        lock.lock()
        defer { lock.unlock() }
        guard case .handshake(var hs) = phase else { throw phaseError(phase) }
        guard !hs.isMyTurn else { throw RemoteHarnessCryptoError.invalidState }
        if (role == .initiator && !responsePayload.isEmpty) || responsePayload.count > CryptoKitNoise.maxMessage - 48 {
            throw RemoteHarnessCryptoError.invalidMessage
        }
        let minimum = role == .responder ? 96 : 48
        guard message.count >= minimum, message.count <= CryptoKitNoise.maxMessage else {
            hs.clear()
            closeUnlocked()
            throw RemoteHarnessCryptoError.invalidMessage
        }

        do {
            let receivedPayload: Data
            let responseBytes: Data?
            if role == .responder {
                // Message 1: -> e (32), es, s (48), ss, payload (>=16)
                let re = Data(message.prefix(32))
                hs.remoteEphemeral = re
                hs.symmetric.mixHash(re)
                var dhES = try CryptoKitNoise.dh(privateKey: hs.localStatic, publicKeyBytes: re)
                defer { CryptoKitNoise.zeroize(&dhES) }
                hs.symmetric.mixKey(dhES)

                let encSStart = message.index(message.startIndex, offsetBy: 32)
                let encSEnd = message.index(encSStart, offsetBy: 48)
                let rs = try hs.symmetric.decryptAndHash(Data(message[encSStart..<encSEnd]))
                guard rs.count == 32 else { throw RemoteHarnessCryptoError.authentication }
                hs.remoteStatic = rs

                var dhSS = try CryptoKitNoise.dh(privateKey: hs.localStatic, publicKeyBytes: rs)
                defer { CryptoKitNoise.zeroize(&dhSS) }
                hs.symmetric.mixKey(dhSS)

                let encPayload = Data(message[encSEnd..<message.endIndex])
                receivedPayload = try hs.symmetric.decryptAndHash(encPayload)

                // Authenticate initiator's static key against enrolled peer before replying.
                guard CryptoKitNoise.constantTimeEqual(rs, enrolledPeerPublicKey) else {
                    throw RemoteHarnessCryptoError.authentication
                }
                if !permitNonEmptyPayloads && !receivedPayload.isEmpty {
                    throw RemoteHarnessCryptoError.invalidMessage
                }

                // Message 2: <- e, ee, se, responsePayload
                let e = try makeEphemeral(fixed: hs.fixedEphemeral)
                hs.localEphemeral = e
                let ePub = e.publicKey.rawRepresentation
                var reply = Data(capacity: responsePayload.count + 48)
                reply.append(ePub)
                hs.symmetric.mixHash(ePub)

                var dhEE = try CryptoKitNoise.dh(privateKey: e, publicKeyBytes: re)
                defer { CryptoKitNoise.zeroize(&dhEE) }
                hs.symmetric.mixKey(dhEE)

                var dhSE = try CryptoKitNoise.dh(privateKey: e, publicKeyBytes: rs)
                defer { CryptoKitNoise.zeroize(&dhSE) }
                hs.symmetric.mixKey(dhSE)

                let encResp = try hs.symmetric.encryptAndHash(responsePayload)
                reply.append(encResp)
                responseBytes = reply
            } else {
                // Initiator reads message 2: <- e (32), ee, se, payload (>=16)
                guard let localE = hs.localEphemeral,
                      let rs = hs.remoteStatic else {
                    throw RemoteHarnessCryptoError.invalidState
                }
                let re = Data(message.prefix(32))
                hs.remoteEphemeral = re
                hs.symmetric.mixHash(re)

                var dhEE = try CryptoKitNoise.dh(privateKey: localE, publicKeyBytes: re)
                defer { CryptoKitNoise.zeroize(&dhEE) }
                hs.symmetric.mixKey(dhEE)

                var dhSE = try CryptoKitNoise.dh(privateKey: hs.localStatic, publicKeyBytes: re)
                defer { CryptoKitNoise.zeroize(&dhSE) }
                hs.symmetric.mixKey(dhSE)

                let encPayloadStart = message.index(message.startIndex, offsetBy: 32)
                receivedPayload = try hs.symmetric.decryptAndHash(Data(message[encPayloadStart..<message.endIndex]))

                guard CryptoKitNoise.constantTimeEqual(rs, enrolledPeerPublicKey) else {
                    throw RemoteHarnessCryptoError.authentication
                }
                if !permitNonEmptyPayloads && !receivedPayload.isEmpty {
                    throw RemoteHarnessCryptoError.invalidMessage
                }
                responseBytes = nil
            }

            let (c1, c2) = hs.symmetric.split()
            hs.clear()
            let transport = role == .initiator
                ? TransportState(send: c1, receive: c2)
                : TransportState(send: c2, receive: c1)
            phase = .transport(transport)
            return CryptoKitNoiseHandshakeRead(payload: receivedPayload, response: responseBytes, complete: true)
        } catch let error as RemoteHarnessCryptoError {
            hs.clear()
            closeUnlocked()
            throw error
        } catch {
            hs.clear()
            closeUnlocked()
            throw RemoteHarnessCryptoError.authentication
        }
    }

    func encrypt(_ plaintext: Data) throws -> Data {
        lock.lock()
        defer { lock.unlock() }
        guard case .transport(var tr) = phase else { throw phaseError(phase) }
        guard plaintext.count <= CryptoKitNoise.maxMessage - CryptoKitNoise.tagSize else {
            throw RemoteHarnessCryptoError.invalidMessage
        }
        guard tr.sent < CryptoKitNoise.maximumCounter else {
            closeUnlocked()
            throw RemoteHarnessCryptoError.counter
        }
        let next = tr.sent + 1
        do {
            let ciphertext = try tr.send.encryptWithAd(Data(), plaintext: plaintext)
            tr.sent = next
            phase = .transport(tr)
            return ciphertext
        } catch let error as RemoteHarnessCryptoError {
            tr.clear()
            closeUnlocked()
            throw error
        } catch {
            tr.clear()
            closeUnlocked()
            throw RemoteHarnessCryptoError.failed
        }
    }

    func decrypt(_ ciphertext: Data) throws -> Data {
        lock.lock()
        defer { lock.unlock() }
        guard case .transport(var tr) = phase else { throw phaseError(phase) }
        guard ciphertext.count >= CryptoKitNoise.tagSize else {
            throw RemoteHarnessCryptoError.invalidMessage
        }
        guard ciphertext.count <= CryptoKitNoise.maxMessage else {
            throw RemoteHarnessCryptoError.invalidMessage
        }
        guard tr.received < CryptoKitNoise.maximumCounter else {
            closeUnlocked()
            throw RemoteHarnessCryptoError.counter
        }
        let next = tr.received + 1
        do {
            let plaintext = try tr.receive.decryptWithAd(Data(), ciphertext: ciphertext)
            tr.received = next
            phase = .transport(tr)
            return plaintext
        } catch RemoteHarnessCryptoError.authentication {
            // Preserve transport state and receiving counter on bad tag/replay.
            phase = .transport(tr)
            throw RemoteHarnessCryptoError.authentication
        } catch let error as RemoteHarnessCryptoError {
            tr.clear()
            closeUnlocked()
            throw error
        } catch {
            tr.clear()
            closeUnlocked()
            throw RemoteHarnessCryptoError.failed
        }
    }

    func counters() throws -> RemoteHarnessSecureCounters {
        lock.lock()
        defer { lock.unlock() }
        switch phase {
        case .handshake:
            return RemoteHarnessSecureCounters(complete: false, sending: 0, receiving: 0)
        case .transport(let tr):
            return RemoteHarnessSecureCounters(complete: true, sending: tr.sent, receiving: tr.received)
        case .closed:
            throw RemoteHarnessCryptoError.closed
        }
    }

    func shutdown() {
        lock.lock()
        defer { lock.unlock() }
        closeUnlocked()
    }
}
#endif
