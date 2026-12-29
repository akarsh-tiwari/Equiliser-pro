import EquiliserCore
import Foundation
import XCTest

final class Part6EcosystemTests: XCTestCase {

    func testGamingFpsFootstepBoostAndGunshotLimiter() {
        let gaming = MacGamingFpsState(
            enabled: true,
            profile: .bgmi,
            footstepBoostDb: 4.5,
            gunshotLimiterEnabled: true,
            gunshotThresholdDbfs: -6.0
        )
        let mod = MacDailyPowerModesEngine.computeModifier(gaming: gaming, car: MacCarModeState())
        XCTAssertTrue(mod.gunshotLimiterActive)
        XCTAssertEqual(mod.limiterThresholdDbfs, -6.0, accuracy: 0.01)
        XCTAssertLessThan(mod.limiterAttackMs, 1.0)
        // 2 kHz & 4 kHz footstep bands boosted significantly
        XCTAssertGreaterThan(mod.bandOffsetsDb[6], 3.0)
        XCTAssertGreaterThan(mod.bandOffsetsDb[7], 3.5)
        // Gunshot suppression suppresses peaks above threshold
        let suppression = MacDailyPowerModesEngine.computeGunshotSuppressionDb(
            inputPeakDbfs: -0.5,
            thresholdDbfs: -6.0
        )
        XCTAssertLessThan(suppression, -4.0)
    }

    func testCarBluetoothDetectionExcludesEarbuds() {
        XCTAssertTrue(MacDailyPowerModesEngine.isCarBluetoothName("Honda HandsFreeLink"))
        XCTAssertTrue(MacDailyPowerModesEngine.isCarBluetoothName("Maruti Suzuki CarKit"))
        XCTAssertFalse(MacDailyPowerModesEngine.isCarBluetoothName("Apple AirPods Pro 2"))
        XCTAssertFalse(MacDailyPowerModesEngine.isCarBluetoothName("Sony WH-1000XM5"))
    }

    func testAmbientSynthProducesNonSilentFiniteStereo() {
        var synth = MacAmbientSynthState()
        var left = [Float](repeating: 0, count: 256)
        var right = [Float](repeating: 0, count: 256)
        let cfg = MacAmbientMixerState(enabled: true, masterLevel: 0.6, rainLevel: 0.7, brownNoiseLevel: 0.5, vinylCrackleLevel: 0.3)
        left.withUnsafeMutableBufferPointer { lBuf in
            right.withUnsafeMutableBufferPointer { rBuf in
                synth.synthesizeStereo(left: lBuf, right: rBuf, frameCount: 256, config: cfg, fadeMultiplier: 1.0)
            }
        }
        let energy = left.reduce(0.0) { $0 + Double(abs($1)) }
        XCTAssertGreaterThan(energy, 0.01)
        XCTAssertTrue(left.allSatisfy { $0.isFinite && abs($0) <= 1.0 })
        XCTAssertTrue(right.allSatisfy { $0.isFinite && abs($0) <= 1.0 })
    }

    func testEarHealthWhoNioshDoseAndSafetyLock() {
        let dose85 = MacEarHealthMath.computeDoseIncrementPercent(splDbA: 85.0, deltaSeconds: 28800.0)
        XCTAssertEqual(dose85, 100.0, accuracy: 0.5)
        let dose88 = MacEarHealthMath.computeDoseIncrementPercent(splDbA: 88.0, deltaSeconds: 14400.0)
        XCTAssertEqual(dose88, 100.0, accuracy: 0.5)
        XCTAssertEqual(MacEarHealthMath.enforceSafetyLock(requestedBoostDb: 9.0, lockEnabled: true, maxAllowedBoostDb: 4.0), 4.0)
        XCTAssertEqual(MacEarHealthMath.classifyRisk(dailyDosePercent: 105.0, estimatedSplDbA: 82.0), .limitExceeded)
    }

    func testLanStudioRfc6455AcceptAndHmacPinVerification() {
        let generatedPin = MacLanStudioProtocol.generateSixDigitPin()
        XCTAssertEqual(generatedPin.count, 6)
        XCTAssertTrue(generatedPin.allSatisfy(\.isNumber))
        let accept = MacLanStudioProtocol.computeWebSocketAcceptKey("dGhlIHNhbXBsZSBub25jZQ==")
        XCTAssertEqual(accept, "s3pPLMBiTxaQ9kYGzzhZRbK+xOo=")
        let proof = MacLanStudioProtocol.computeAuthProof(pin: "482910", nonce: "nonce_xyz")
        XCTAssertTrue(MacLanStudioProtocol.verifyAuthProof(pin: "482910", nonce: "nonce_xyz", candidateHex: proof))
        XCTAssertFalse(MacLanStudioProtocol.verifyAuthProof(pin: "000000", nonce: "nonce_xyz", candidateHex: proof))
        XCTAssertTrue(MacLanStudioProtocol.isLocalLanHost("192.168.1.42"))
        XCTAssertFalse(MacLanStudioProtocol.isLocalLanHost("8.8.8.8"))
    }

    func testQrEqProRoundTripAndCrcRejection() throws {
        let qr = try MacQrEqProCodec.encodePresetToQrString(
            name: "BGMI Footsteps Pro",
            subtitle: "Crisp 2k-4k",
            gainsDb: [-2.0, -1.0, 0.0, 0.5, 1.0, 2.0, 4.0, 4.5, 1.5, 0.5],
            preampDb: -1.5,
            bassBoostPercent: 15.0,
            virtualizerPercent: 35.0,
            autoEqProfileId: "sony_wh1000xm5"
        )
        XCTAssertTrue(qr.hasPrefix("EQQR2:"))
        let decoded = try MacQrEqProCodec.decodeQrString(qr)
        XCTAssertEqual(decoded.n, "BGMI Footsteps Pro")
        XCTAssertEqual(decoded.g, [-20, -10, 0, 5, 10, 20, 40, 45, 15, 5])
        XCTAssertEqual(decoded.a, "sony_wh1000xm5")

        // Corrupt last hex char and verify CRC-32 rejection
        let corrupted = String(qr.dropLast()) + (qr.last == "a" ? "b" : "a")
        XCTAssertThrowsError(try MacQrEqProCodec.decodeQrString(corrupted))
    }

    func testWatchPartyClockSyncAndEncryptedCloudSyncRoundTrip() throws {
        let sync = MacWatchPartyProtocol.computeClockSync(t1: 1000, t2: 2050, t3: 2060, t4: 1110)
        XCTAssertEqual(sync.rttUs, 100)
        XCTAssertEqual(sync.offsetUs, 1000)

        let secretJson = #"{"activePresetId":"studio_reference","version":2}"#
        let envelope = try MacEncryptedCloudCrypto.encryptToEnvelopeJson(
            plaintext: secretJson,
            passphrase: "studio-master-passphrase"
        )
        let decrypted = try MacEncryptedCloudCrypto.decryptEnvelopeJson(
            envelope,
            passphrase: "studio-master-passphrase"
        )
        XCTAssertEqual(decrypted, secretJson)
        XCTAssertThrowsError(try MacEncryptedCloudCrypto.decryptEnvelopeJson(envelope, passphrase: "wrong-passphrase"))
        XCTAssertTrue(MacEncryptedCloudCrypto.validateSecureHttpsEndpoint("https://api.github.com/gists"))
        XCTAssertFalse(MacEncryptedCloudCrypto.validateSecureHttpsEndpoint("http://api.github.com/gists"))
        XCTAssertFalse(MacEncryptedCloudCrypto.validateSecureHttpsEndpoint("https://192.168.1.5/sync"))
    }

    func testBikeModeAndMetroTransitAndStudioFxPersistence() throws {
        let bike = MacBikeModeState(enabled: true, windNoiseHpfHz: 120.0, ambientAwarenessPassThrough: true, helmetVocalBoostDb: 3.0)
        let bikeMod = MacDailyPowerModesEngine.computeModifier(gaming: MacGamingFpsState(), car: MacCarModeState(), bike: bike)
        XCTAssertEqual(bikeMod.highPassOverrideHz, 120.0)
        XCTAssertLessThan(bikeMod.bandOffsetsDb[0], -3.0)
        XCTAssertGreaterThan(bikeMod.bandOffsetsDb[6], 2.0)

        let metro = MacCarModeState(enabled: true, roadNoiseLevel: .metroTransit)
        let metroMod = MacDailyPowerModesEngine.computeModifier(gaming: MacGamingFpsState(), car: metro)
        XCTAssertEqual(metroMod.highPassOverrideHz, 78.0)

        var cfg = PersistedDspConfig()
        cfg.backgroundTheme = .STUDIO_OBSIDIAN
        cfg.studioSpatialFx = MacStudioSpatialFxState(
            dynamicEqEnabled: true,
            suppressor24BandEnabled: true,
            suppressor24BandDepthPercent: 60.0,
            midSideEqEnabled: true,
            midGainDb: 1.5,
            sideGainDb: 2.0,
            analogExciterEnabled: true,
            analogExciterDrivePercent: 40.0,
            firConvolverEnabled: true,
            firConvolverIrName: "Studio Hall",
            firConvolverWetPercent: 35.0
        )
        cfg.bikeMode = bike
        let data = try JSONEncoder().encode(cfg)
        let decoded = try JSONDecoder().decode(PersistedDspConfig.self, from: data)
        XCTAssertEqual(decoded.backgroundTheme, .STUDIO_OBSIDIAN)
        XCTAssertEqual(decoded.studioSpatialFx, cfg.studioSpatialFx)
        XCTAssertEqual(decoded.bikeMode, bike)
    }
}

