import Foundation
import XCTest
@testable import QuenderinKit

#if canImport(CryptoKit)
import CryptoKit

@MainActor final class CryptoKitNoiseIKTests: XCTestCase {
    private func hex(_ string: String) -> Data {
        let chars = Array(string)
        precondition(chars.count % 2 == 0)
        var out = Data(capacity: chars.count / 2)
        for i in stride(from: 0, to: chars.count, by: 2) {
            let byte = UInt8(String(chars[i...i + 1]), radix: 16)!
            out.append(byte)
        }
        return out
    }

    private func assertCryptoError(_ expected: RemoteHarnessCryptoError, _ block: () throws -> Void) {
        do {
            try block()
            XCTFail("Expected RemoteHarnessCryptoError.\(expected)")
        } catch let error as RemoteHarnessCryptoError {
            XCTAssertEqual(error, expected)
        } catch {
            XCTFail("Unexpected error: \(error)")
        }
    }

    func testNativeBackendUsesAppleCryptoKitAndIsAlwaysAvailable() throws {
        let backend = RemoteHarnessCryptoBackends.native()
        XCTAssertTrue(backend.isAvailable)
        XCTAssertEqual(CryptoKitNoise.maximumCounter, RemoteHarnessSecureLink.maximumCounter)
        // RFC 7748 §6.1 X25519 Alice private -> public test vector.
        let alicePriv = hex("77076d0a7318a57d3c16c17251b26645df4c2f87ebc0992ab177fba51db92c2a")
        let alicePubExpected = hex("8520f0098930a754748b7ddcb43ef75a0dbf3a0d26381af4eba4a98eaa9b4e6a")
        XCTAssertEqual(try backend.publicKey(privateSeed: alicePriv), alicePubExpected)

        assertCryptoError(.invalidKey) { _ = try backend.publicKey(privateSeed: Data(repeating: 1, count: 31)) }
    }

    func testFullHandshakeAndBidirectionalTransportWithTamperAndReplayResistance() throws {
        let localSeed = hex("101112131415161718191a1b1c1d1e1f202122232425262728292a2b2c2d2e2f")
        let remoteSeed = hex("303132333435363738393a3b3c3d3e3f404142434445464748494a4b4c4d4e4f")
        let backend = RemoteHarnessCryptoBackends.native()
        let localPub = try backend.publicKey(privateSeed: localSeed)
        let remotePub = try backend.publicKey(privateSeed: remoteSeed)
        let info = try RemoteHarnessSecureConnectionInfo(
            connectionID: "conn-ck-1",
            localDeviceID: "apple-client",
            remoteDeviceID: "mac-host"
        )

        let client = try backend.initiator(privateSeed: localSeed, peerPublicKey: remotePub, info: info)
        let host = try CryptoKitNoiseIKSession(
            role: .responder,
            localPrivateKey: remoteSeed,
            enrolledRemotePublicKey: localPub,
            connectionID: info.connectionID,
            hostDeviceID: info.remoteDeviceID,
            clientDeviceID: info.localDeviceID
        )
        defer { try? client.shutdown(); host.shutdown() }

        // Production initiator must reject non-empty handshake payloads.
        assertCryptoError(.invalidMessage) { _ = try client.initiate(emptyPayload: Data([0x01])) }
        let preCounters = try client.counters()
        XCTAssertFalse(preCounters.complete)
        XCTAssertEqual(preCounters.sending, 0)
        XCTAssertEqual(preCounters.receiving, 0)

        let msg1 = try client.initiate(emptyPayload: Data())
        XCTAssertEqual(msg1.count, 96)

        let hostReply = try host.readHandshake(msg1)
        XCTAssertTrue(hostReply.complete)
        XCTAssertTrue(hostReply.payload.isEmpty)
        let msg2 = try XCTUnwrap(hostReply.response)
        XCTAssertEqual(msg2.count, 48)

        let clientDone = try client.readHandshake(msg2)
        XCTAssertTrue(clientDone.complete)
        XCTAssertTrue(clientDone.payload.isEmpty)
        XCTAssertNil(clientDone.response)

        // Client -> Host transport
        let req1 = Data("hello from Apple CryptoKit".utf8)
        let ct1 = try client.encrypt(req1)
        XCTAssertEqual(ct1.count, req1.count + 16)
        XCTAssertEqual(try host.decrypt(ct1), req1)

        // Host -> Client transport with tamper check (must not advance receive nonce)
        let resp1 = Data("hello from Noise responder".utf8)
        let ctResp1 = try host.encrypt(resp1)
        var tampered = ctResp1
        tampered[0] ^= 0xFF
        assertCryptoError(.authentication) { _ = try client.decrypt(tampered) }
        XCTAssertEqual(try client.counters().receiving, 0)

        // Valid frame still decrypts after rejected tamper
        XCTAssertEqual(try client.decrypt(ctResp1), resp1)
        let after = try client.counters()
        XCTAssertTrue(after.complete)
        XCTAssertEqual(after.sending, 1)
        XCTAssertEqual(after.receiving, 1)

        // Replay of earlier ciphertext must fail authentication without advancing nonce
        assertCryptoError(.authentication) { _ = try client.decrypt(ctResp1) }
        XCTAssertEqual(try client.counters().receiving, 1)

        // Second frame decrypts cleanly
        let resp2 = Data("second frame".utf8)
        let ctResp2 = try host.encrypt(resp2)
        XCTAssertEqual(try client.decrypt(ctResp2), resp2)
        XCTAssertEqual(try client.counters().receiving, 2)

        // Shutdown closes session idempotently
        try client.shutdown()
        try client.shutdown()
        assertCryptoError(.closed) { _ = try client.counters() }
        assertCryptoError(.closed) { _ = try client.encrypt(Data("after close".utf8)) }
    }

    func testRejectsUnenrolledPeerTamperedHandshakeAndAllZeroKeys() throws {
        let localSeed = hex("101112131415161718191a1b1c1d1e1f202122232425262728292a2b2c2d2e2f")
        let wrongSeed = hex("505152535455565758595a5b5c5d5e5f606162636465666768696a6b6c6d6e6f")
        let remoteSeed = hex("303132333435363738393a3b3c3d3e3f404142434445464748494a4b4c4d4e4f")
        let wrongPub = try CryptoKitNoise.derivePublicKey(privateSeed: wrongSeed)
        let remotePub = try CryptoKitNoise.derivePublicKey(privateSeed: remoteSeed)
        let info = try RemoteHarnessSecureConnectionInfo(
            connectionID: "conn-reject",
            localDeviceID: "apple-client",
            remoteDeviceID: "mac-host"
        )

        // All-zero remote key must be rejected
        assertCryptoError(.invalidKey) {
            _ = try RemoteHarnessCryptoBackends.native().initiator(
                privateSeed: localSeed,
                peerPublicKey: Data(repeating: 0, count: 32),
                info: info
            )
        }

        // Responder enrolled with a different initiator public key must reject msg1
        let client = try RemoteHarnessCryptoBackends.native().initiator(
            privateSeed: localSeed,
            peerPublicKey: remotePub,
            info: info
        )
        let host = try CryptoKitNoiseIKSession(
            role: .responder,
            localPrivateKey: remoteSeed,
            enrolledRemotePublicKey: wrongPub,
            connectionID: info.connectionID,
            hostDeviceID: info.remoteDeviceID,
            clientDeviceID: info.localDeviceID
        )
        let msg1 = try client.initiate(emptyPayload: Data())
        assertCryptoError(.authentication) { _ = try host.readHandshake(msg1) }
        // Session must be closed after failed handshake
        assertCryptoError(.closed) { _ = try host.counters() }
    }

    func testDeterministicHandshakeAndTransportMatchesRustSnowGoldenVector() throws {
        // Cross-verified byte-for-byte against native/remote-crypto (Rust snow 0.10.0)
        // using identical static/ephemeral keys and DSH-REMOTE v1 prologue.
        let initStatic = hex("0102030405060708090a0b0c0d0e0f101112131415161718191a1b1c1d1e1f20")
        let respStatic = hex("2122232425262728292a2b2c2d2e2f303132333435363738393a3b3c3d3e3f40")
        let initEph = hex("4142434445464748494a4b4c4d4e4f505152535455565758595a5b5c5d5e5f60")
        let respEph = hex("6162636465666768696a6b6c6d6e6f707172737475767778797a7b7c7d7e7f80")

        let initPub = try CryptoKitNoise.derivePublicKey(privateSeed: initStatic)
        let respPub = try CryptoKitNoise.derivePublicKey(privateSeed: respStatic)
        XCTAssertEqual(initPub, hex("07a37cbc142093c8b755dc1b10e86cb426374ad16aa853ed0bdfc0b2b86d1c7c"))
        XCTAssertEqual(respPub, hex("5869aff450549732cbaaed5e5df9b30a6da31cb0e5742bad5ad4a1a768f1a67b"))

        let initiator = try CryptoKitNoiseIKSession(
            role: .initiator,
            localPrivateKey: initStatic,
            enrolledRemotePublicKey: respPub,
            connectionID: "golden-conn",
            hostDeviceID: "golden-host",
            clientDeviceID: "golden-client",
            fixedEphemeralPrivateKey: initEph
        )
        let responder = try CryptoKitNoiseIKSession(
            role: .responder,
            localPrivateKey: respStatic,
            enrolledRemotePublicKey: initPub,
            connectionID: "golden-conn",
            hostDeviceID: "golden-host",
            clientDeviceID: "golden-client",
            fixedEphemeralPrivateKey: respEph
        )

        let msg1 = try initiator.initiate(payload: Data())
        XCTAssertEqual(msg1, hex("64b101b1d0be5a8704bd078f9895001fc03e8e9f9522f188dd128d9846d4846646a29af5ec4483a759c3537de9d8be0e9de3f950dcde27a868221e1ede553a69255d904bf6bffb4df032300ed3c96587d2bbfc443c028671eb1e6a5e63c655c5"))
        let reply = try responder.readHandshake(msg1)
        let msg2 = try XCTUnwrap(reply.response)
        XCTAssertEqual(msg2, hex("244fe3b963e899dd295baffce248d3530f3a9a7479ba063002680ebfe7adad496f0574931a3004210f0214acc7f853f7"))
        let done = try initiator.readHandshake(msg2)
        XCTAssertTrue(done.complete)

        let ctInit = try initiator.encrypt(Data("ping".utf8))
        XCTAssertEqual(ctInit, hex("96cb073de4ee289e47825ebdd9567cf62e8fb26b"))
        XCTAssertEqual(try responder.decrypt(ctInit), Data("ping".utf8))
        let ctResp = try responder.encrypt(Data("pong".utf8))
        XCTAssertEqual(ctResp, hex("342f43c71a29398185f99ecb410dd7850db2b6c4"))
        XCTAssertEqual(try initiator.decrypt(ctResp), Data("pong".utf8))
    }
}
#endif
