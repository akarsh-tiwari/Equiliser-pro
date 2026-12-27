import Accelerate
import EquiliserCore
import Foundation
import XCTest

final class ZeroBatteryEngineTests: XCTestCase {

    func testSilenceGateEntersSleepAfter500msAndWakesInstantly() {
        let sampleRate = 48_000.0
        let frameCount = 512
        let gate = SilenceGateStateMachine(
            thresholdDbfs: DspConstants.silenceGateThresholdDbfs,
            holdDurationSec: DspConstants.silenceGateHoldSec
        )

        var activeL = [Float](repeating: 0.0, count: frameCount)
        var activeR = [Float](repeating: 0.0, count: frameCount)
        for i in 0..<frameCount {
            let s = Float(0.1 * sin(2.0 * Double.pi * 440.0 * Double(i) / sampleRate)) // ~ -20 dBFS
            activeL[i] = s
            activeR[i] = s
        }

        // Active audio keeps gate awake
        let activeResult = activeL.withUnsafeBufferPointer { lBuf in
            activeR.withUnsafeBufferPointer { rBuf in
                gate.evaluate(left: lBuf.baseAddress!, right: rBuf.baseAddress!, frameCount: frameCount, sampleRate: sampleRate)
            }
        }
        XCTAssertTrue(activeResult)
        XCTAssertFalse(gate.isSleeping)
        XCTAssertGreaterThan(gate.lastRmsDbfs, -30.0)

        // Sub-threshold (-96 dBFS) audio stays awake for < 500 ms (46 * 512 = 23,552 < 24,000 frames)
        let silentAmp = powf(10.0, -96.0 / 20.0)
        var quietL = [Float](repeating: silentAmp, count: frameCount)
        var quietR = [Float](repeating: -silentAmp, count: frameCount)

        for _ in 0..<46 {
            let awake = quietL.withUnsafeBufferPointer { lBuf in
                quietR.withUnsafeBufferPointer { rBuf in
                    gate.evaluate(left: lBuf.baseAddress!, right: rBuf.baseAddress!, frameCount: frameCount, sampleRate: sampleRate)
                }
            }
            XCTAssertTrue(awake)
            XCTAssertFalse(gate.isSleeping)
        }

        // 47th silent buffer crosses 24,000 frames (~500 ms) -> enters zero-copy bypass/sleep
        let sleepingEval = quietL.withUnsafeBufferPointer { lBuf in
            quietR.withUnsafeBufferPointer { rBuf in
                gate.evaluate(left: lBuf.baseAddress!, right: rBuf.baseAddress!, frameCount: frameCount, sampleRate: sampleRate)
            }
        }
        XCTAssertFalse(sleepingEval)
        XCTAssertTrue(gate.isSleeping)
        XCTAssertEqual(gate.sleepTransitionCount, 1)

        // First non-silent buffer wakes instantaneously
        let wakeStart = DispatchTime.now().uptimeNanoseconds
        let wakeEval = activeL.withUnsafeBufferPointer { lBuf in
            activeR.withUnsafeBufferPointer { rBuf in
                gate.evaluate(left: lBuf.baseAddress!, right: rBuf.baseAddress!, frameCount: frameCount, sampleRate: sampleRate)
            }
        }
        let wakeElapsedNs = DispatchTime.now().uptimeNanoseconds - wakeStart
        XCTAssertTrue(wakeEval)
        XCTAssertFalse(gate.isSleeping)
        XCTAssertEqual(gate.wakeTransitionCount, 1)
        // Generous upper bound for CI runners while confirming immediate single-buffer wake.
        XCTAssertLessThan(Double(wakeElapsedNs) / 1_000_000.0, 10.0)
    }

    func testAccelerateDspKernelSilenceBypassAndDeq22Karaoke() {
        let sampleRate = 48_000.0
        let frameCount = 512
        let kernel = AccelerateDspKernel(sampleRate: sampleRate)

        var cfg = PersistedDspConfig()
        cfg.dspEnabled = true
        cfg.karaokeEnabled = true
        cfg.karaokeVocalCutPercent = 85.0
        cfg.bands[5].gainDb = 4.5
        kernel.updateConfig(cfg, sampleRate: sampleRate)

        var left = [Float](repeating: 0.0, count: frameCount)
        var right = [Float](repeating: 0.0, count: frameCount)
        for i in 0..<frameCount {
            let tone = Float(0.25 * sin(2.0 * Double.pi * 1000.0 * Double(i) / sampleRate))
            left[i] = tone
            right[i] = tone
        }

        left.withUnsafeMutableBufferPointer { lBuf in
            right.withUnsafeMutableBufferPointer { rBuf in
                kernel.processStereoInPlace(left: lBuf.baseAddress!, right: rBuf.baseAddress!, frameCount: frameCount)
            }
        }

        XCTAssertFalse(kernel.isSilenceGateSleeping)
        XCTAssertTrue(left.allSatisfy { $0.isFinite })
        XCTAssertTrue(right.allSatisfy { $0.isFinite })

        // Feed > 500 ms of digital silence (50 * 512 = 25,600 frames).
        // Zero buffers before each in-place call so prior IIR/limiter tails are never fed back as input.
        var silentL = [Float](repeating: 0.0, count: frameCount)
        var silentR = [Float](repeating: 0.0, count: frameCount)
        for _ in 0..<50 {
            for i in 0..<frameCount {
                silentL[i] = 0.0
                silentR[i] = 0.0
            }
            silentL.withUnsafeMutableBufferPointer { lBuf in
                silentR.withUnsafeMutableBufferPointer { rBuf in
                    kernel.processStereoInPlace(left: lBuf.baseAddress!, right: rBuf.baseAddress!, frameCount: frameCount)
                }
            }
        }
        XCTAssertTrue(kernel.isSilenceGateSleeping)

        // Feed one active buffer -> wakes immediately
        for i in 0..<frameCount {
            let tone = Float(0.2 * sin(2.0 * Double.pi * 440.0 * Double(i) / sampleRate))
            left[i] = tone
            right[i] = tone
        }
        left.withUnsafeMutableBufferPointer { lBuf in
            right.withUnsafeMutableBufferPointer { rBuf in
                kernel.processStereoInPlace(left: lBuf.baseAddress!, right: rBuf.baseAddress!, frameCount: frameCount)
            }
        }
        XCTAssertFalse(kernel.isSilenceGateSleeping)
    }

    func testLockFreeSpscAudioRingBufferFifoAndWrapAround() {
        let ring = LockFreeSpscAudioRingBuffer(capacityPowerOfTwo: 256)
        for i in 0..<128 {
            ring.push(sample: Float(i))
        }

        var popped = [Float](repeating: -1.0, count: 128)
        let readCount = popped.withUnsafeMutableBufferPointer { buf in
            ring.pop(into: buf.baseAddress!, maxCount: 128)
        }
        XCTAssertEqual(readCount, 128)
        for i in 0..<128 {
            XCTAssertEqual(popped[i], Float(i), accuracy: 1e-6)
        }

        // Push 2,000 samples to force multiple wrap-arounds and verify copyLatest window
        for i in 0..<2000 {
            ring.push(sample: Float(i))
        }
        var latest = [Float](repeating: 0.0, count: 64)
        latest.withUnsafeMutableBufferPointer { buf in
            ring.copyLatest(into: buf.baseAddress!, count: 64)
        }
        for i in 0..<64 {
            XCTAssertEqual(latest[i], Float(2000 - 64 + i), accuracy: 1e-6)
        }
    }

    func testRouteSwitchDebouncerCollapsesRapidBurstsAndSettlesAfter50ms() {
        let debouncer = RouteSwitchDebouncer(debounceSec: DspConstants.routeSwitchDebounceSec)
        debouncer.reset(committedUID: "BuiltInSpeakerDevice")

        let t0: TimeInterval = 100.000
        let gen1 = debouncer.recordEvent(deviceUID: "WiredHeadphones", at: t0)
        let gen2 = debouncer.recordEvent(deviceUID: "AirPods-HFP", at: t0 + 0.015)
        let gen3 = debouncer.recordEvent(deviceUID: "AirPods-A2DP", at: t0 + 0.032)

        // Superseded generations must never fire even after 50 ms
        XCTAssertNil(debouncer.consumeIfSettled(generation: gen1, at: t0 + 0.060))
        XCTAssertNil(debouncer.consumeIfSettled(generation: gen2, at: t0 + 0.075))

        // Latest generation before 50 ms window expires (38 ms elapsed) must still wait
        XCTAssertNil(debouncer.consumeIfSettled(generation: gen3, at: t0 + 0.070))

        // Latest generation once >= 50 ms has elapsed settles cleanly to final route
        let settled = debouncer.consumeIfSettled(generation: gen3, at: t0 + 0.083)
        XCTAssertEqual(settled, "AirPods-A2DP")
        XCTAssertEqual(debouncer.currentCommittedUID, "AirPods-A2DP")

        // Redundant event for the already-committed route is suppressed unless forced
        let genDup = debouncer.recordEvent(deviceUID: "AirPods-A2DP", at: t0 + 0.200)
        XCTAssertNil(debouncer.consumeIfSettled(generation: genDup, at: t0 + 0.260, force: false))

        let genForced = debouncer.recordEvent(deviceUID: "AirPods-A2DP", at: t0 + 0.300)
        XCTAssertEqual(debouncer.consumeIfSettled(generation: genForced, at: t0 + 0.360, force: true), "AirPods-A2DP")
    }

    func testVDSPDeq22BiquadSectionContinuityAcrossBuffers() {
        let filter = VDSPDeq22BiquadSection(maxFrames: 512)
        let section = BiquadTransferMath.peakingSection(centerHz: 1000.0, gainDb: 6.0, qFactor: 1.4, sampleRate: 48_000.0)
        filter.update(section: section)

        var buffer = [Float](repeating: 0.0, count: 512)
        for chunk in 0..<4 {
            for i in 0..<512 {
                let sampleIndex = chunk * 512 + i
                buffer[i] = Float(0.2 * sin(2.0 * Double.pi * 1000.0 * Double(sampleIndex) / 48_000.0))
            }
            buffer.withUnsafeMutableBufferPointer { ptr in
                filter.processInPlace(ptr.baseAddress!, count: 512)
            }
            XCTAssertTrue(buffer.allSatisfy { $0.isFinite })
        }

        // Steady-state 1 kHz peak gain of +6 dB (~2x amplitude -> ~0.4 peak)
        var peak: Float = 0.0
        vDSP_maxmgv(buffer, 1, &peak, vDSP_Length(buffer.count))
        XCTAssertGreaterThan(peak, 0.32)
        XCTAssertLessThan(peak, 0.50)
    }

    func testBackgroundAiCoordinatorSkipsSilenceAndUnchangedStreams() {
        let coordinator = MacBackgroundAiCoordinator()

        // Must never run while silent
        XCTAssertFalse(coordinator.shouldRunInference(streamSignature: "com.spotify.client:101", isAudioActive: false))

        let sampleData: [Float] = (0..<512).map { i in
            Float(0.25 * sin(2.0 * Double.pi * 100.0 * Double(i) / 48_000.0))
        }

        let firstExp = expectation(description: "First stream inference runs on QOS_CLASS_BACKGROUND")
        let dispatched1 = coordinator.evaluateOnStreamChange(
            streamSignature: "com.spotify.client:101",
            isAudioActive: true,
            sampleRate: 48_000.0,
            sampleProvider: { sampleData },
            completion: { result in
                XCTAssertFalse(result.recommendedPresetId.isEmpty)
                firstExp.fulfill()
            }
        )
        XCTAssertTrue(dispatched1)
        wait(for: [firstExp], timeout: 3.0)
        XCTAssertEqual(coordinator.executedInferenceCount, 1)

        // Same stream signature -> throttled (0 background wakeups)
        let dispatchedSame = coordinator.evaluateOnStreamChange(
            streamSignature: "com.spotify.client:101",
            isAudioActive: true,
            sampleRate: 48_000.0,
            sampleProvider: { sampleData },
            completion: { _ in
                XCTFail("Unchanged stream must not re-trigger background AI inference")
            }
        )
        XCTAssertFalse(dispatchedSame)

        // New stream signature -> triggers once
        let secondExp = expectation(description: "New stream triggers background inference")
        let dispatched2 = coordinator.evaluateOnStreamChange(
            streamSignature: "org.videolan.vlc:202",
            isAudioActive: true,
            sampleRate: 48_000.0,
            sampleProvider: { sampleData },
            completion: { _ in
                secondExp.fulfill()
            }
        )
        XCTAssertTrue(dispatched2)
        wait(for: [secondExp], timeout: 3.0)
        XCTAssertEqual(coordinator.executedInferenceCount, 2)
    }

    func testMacLiteRtV2MultiHeadZeroFeelMorpherAndStrictProfileIsolation() {
        let engine = MacLiteRtV2NeuralEngine(backend: MacNeuralAcceleratorBackend.detectPreferred(isAppleSilicon: true, hasCoreAiAne: true))
        XCTAssertEqual(engine.backend, .appleNeuralEngineCoreAi)

        let features = MacAcousticFeatures(
            rmsDb: -16.0,
            peakDb: -4.0,
            crestFactorDb: 12.0,
            subBassRatio: 0.38,
            bassRatio: 0.30,
            lowMidRatio: 0.14,
            vocalMidRatio: 0.56,
            highMidRatio: 0.36,
            brillianceRatio: 0.28,
            spectralCentroidHz: 1850.0,
            spectralFlux: 0.65,
            zeroCrossingRate: 0.12
        )
        let pred = engine.predict(features: features)
        XCTAssertTrue(pred.qosClassBackground)
        XCTAssertEqual(pred.dspDeltas.peqBandDeltasDb.count, 10)
        XCTAssertTrue(pred.properties.vocalDensity >= 0.0 && pred.properties.vocalDensity <= 1.0)

        // Zero-Feel slew-rate morpher prevents jumps
        let morpher = MacZeroFeelAutoPilotMorpher(maxSlewDbPerSec: 1.5)
        let _ = morpher.morph(targetBandsDb: Array(repeating: 0.0, count: 10), timestampSec: 1.0)
        let step = morpher.morph(targetBandsDb: Array(repeating: 8.0, count: 10), timestampSec: 1.2)
        for v in step {
            XCTAssertLessThanOrEqual(abs(v), 0.31)
            XCTAssertGreaterThan(v, 0.0)
        }

        // Strict 3-Mode Isolation
        let store = MacAiProfileIsolationStore()
        store.saveManualPreset(MacEqProPresetFile(id: "studio", name: "Studio", bandsDb: [3.0, 2.0, 0.0, 0.0, 0.0, 1.0, 1.0, 0.0, -1.0, 0.0]))
        store.setAiRules(MacAiRulesProfile(vocalPriority: 0.7, tightBass: true, maxBassBoostDb: 3.0, zeroHarshTreble: true, maxTrebleCeilingDb: 1.0))

        let aiCandidate = Array(repeating: 6.5, count: 10)
        store.setMode(.manualCustom)
        XCTAssertEqual(store.resolveEffectiveBands(aiCandidateDb: aiCandidate, manualPresetId: "studio")[0], 3.0, accuracy: 0.01)

        store.setMode(.hybridGuidedAi)
        let hybrid = store.resolveEffectiveBands(aiCandidateDb: aiCandidate, manualPresetId: "studio")
        XCTAssertLessThanOrEqual(hybrid[0], 3.01)
        XCTAssertLessThanOrEqual(hybrid[8], 1.01)

        // Sound Prompt, RAM-only Noise Compensation & Track 100ms Smart Memory
        let promptBands = MacStudioAiModules.synthesizeSoundPrompt("warm bollywood vocals, tight tabla bass, zero harsh treble")
        XCTAssertGreaterThan(promptBands[6], promptBands[8])

        let loudSamples = (0..<512).map { i in Float(0.25 * sin(Double(i) * 0.08)) }
        XCTAssertEqual(MacStudioAiModules.computeRamOnlyNoiseCompensation(transientSamples: loudSamples, optInEnabled: false)[0], 0.0, accuracy: 0.001)
        XCTAssertGreaterThan(MacStudioAiModules.computeRamOnlyNoiseCompensation(transientSamples: loudSamples, optInEnabled: true)[0], 1.0)

        let memory = MacTrackSmartMemory(crossfadeDurationMs: 100.0)
        memory.remember(title: "TrackA", artist: "ArtistA", album: "AlbumA", bandsDb: [0, 0, 0, 0, 0, 0, 4.0, 0, 0, 0])
        let recalled = memory.recall(title: "OtherTrack", artist: "ArtistA", album: "AlbumA")
        XCTAssertNotNil(recalled)
        let mid = memory.crossfade(from: Array(repeating: 0.0, count: 10), to: recalled!, elapsedMs: 50.0)
        XCTAssertEqual(mid[6], 2.0, accuracy: 0.05)
    }

    func testBroadcastTelemetryAndStudioConsole() {
        let telemetry = MacBroadcastTelemetryEngine()
        let meters = telemetry.computeMeters(
            subBassLevel: 0.50,
            vocalMidLevel: 0.55,
            highShimmerLevel: 0.30,
            overallRms: 0.45,
            peakLinear: 0.92,
            dspEnabled: true,
            limiterEnabled: true,
            volumeBoostPercent: 145.0,
            binaural3dEnabled: true,
            virtualizerPercent: 30.0,
            karaokeEnabled: false,
            isAudioActive: true
        )
        XCTAssertTrue(meters.isActive)
        XCTAssertGreaterThanOrEqual(meters.momentaryLufs, -60.0)
        XCTAssertLessThanOrEqual(meters.gainReductionDb, 0.0)
        XCTAssertGreaterThanOrEqual(meters.phaseCorrelation, -1.0)
        XCTAssertLessThanOrEqual(meters.phaseCorrelation, 1.0)

        let chain = telemetry.buildSignalChain(
            sourceAppName: "Apple Music",
            sampleRateHz: 96000.0,
            dspEnabled: true,
            outputName: "USB-C Studio DAC",
            isBluetooth: false,
            isUsbOrWired: true,
            meters: meters
        )
        XCTAssertTrue(chain.isBitPerfectLossless)
        XCTAssertTrue(chain.formatBadge.contains("96 kHz"))

        let console = MacStudioConsoleController()
        let flat = DspConstants.isoFrequencies.enumerated().map { EqBandConfig(index: $0.offset, frequencyHz: $0.element, gainDb: 0.0) }
        let boosted = flat.map { $0.index == 0 ? EqBandConfig(index: 0, frequencyHz: 32.0, gainDb: 6.0) : $0 }

        console.recordBeforeEdit(bands: flat, preampDb: 0.0)
        XCTAssertTrue(console.canUndo)
        let undone = console.undo(currentBands: boosted, currentPreampDb: -2.0)
        XCTAssertEqual(undone?.bands[0].gainDb ?? -99.0, 0.0, accuracy: 0.01)
        XCTAssertTrue(console.canRedo)

        XCTAssertTrue(console.toggleBandLock(2))
        XCTAssertTrue(console.isBandLocked(2))

        console.saveSlot(.a, bands: flat, preampDb: 0.0, bassBoostPercent: 0.0, virtualizerPercent: 0.0)
        console.saveSlot(.b, bands: boosted, preampDb: -3.0, bassBoostPercent: 40.0, virtualizerPercent: 20.0)
        let snapA = console.slots[.a]!
        let snapB = console.slots[.b]!
        let mid = MacStudioConsoleController.interpolate(from: snapA, to: snapB, fraction: 0.5)
        XCTAssertEqual(mid.bands[0].gainDb, 3.0, accuracy: 0.05)
        XCTAssertEqual(mid.preampDb, -1.5, accuracy: 0.05)
    }

    func testPart5HeadphoneCalibrationSpatialAndHardwareLock() {
        // 1. 500+ AutoEQ models + BT Auto-Suggest
        XCTAssertGreaterThanOrEqual(AutoEqDatabase.allProfiles.count, 500)
        XCTAssertEqual(AutoEqDatabase.suggest(forDeviceName: "WH-1000XM5")?.id, "sony_wh1000xm5")
        XCTAssertEqual(AutoEqDatabase.suggest(forDeviceName: "Aarav's AirPods Pro 2")?.id, "apple_airpods_pro_2")
        XCTAssertEqual(AutoEqDatabase.suggest(forDeviceName: "boAt Nirvana Ion")?.id, "boat_nirvana_ion")
        XCTAssertEqual(AutoEqDatabase.suggest(forDeviceName: "Moondrop Chu 2")?.id, "moondrop_chu_2")

        // 2. Unified Cross-Platform Target Curve Morphing + Tilt + Bass Shelf + 10s Reference Match EQ
        let morph = MacTargetCurveMorphEngine.computeOffsets(
            state: MacTargetCurveMorphState(
                enabled: true,
                primaryAnchor: .harman2019,
                secondaryAnchor: .bk5128,
                morphAmount: 0.5,
                tiltDbPerOct: 1.0,
                bassShelfDb: 4.0
            )
        )
        XCTAssertEqual(morph.bandOffsetsDb.count, 10)
        // Cross-platform golden vector: Harman<->B&K5128 @ 50%, tilt +1.0 dB/oct, bass shelf +4.0 dB
        XCTAssertEqual(morph.bandOffsetsDb[0], 1.74, accuracy: 0.02)
        XCTAssertEqual(morph.bandOffsetsDb[9], 5.30, accuracy: 0.02)
        XCTAssertLessThanOrEqual(morph.unityPreampTrimDb, 0.0)

        let neutralBass = MacTargetCurveMorphEngine.computeOffsets(
            state: MacTargetCurveMorphState(
                enabled: true,
                primaryAnchor: .harman2019,
                secondaryAnchor: .bk5128,
                morphAmount: 0.5,
                tiltDbPerOct: 0.0,
                bassShelfDb: 4.5
            )
        )
        XCTAssertGreaterThan(neutralBass.bandOffsetsDb[0], 7.0)

        // Verify 4-anchor linear morphPosition parity with dual-anchor mode
        let posIef = MacTargetCurveMorphEngine.computeOffsets(
            state: MacTargetCurveMorphState(enabled: true, morphPosition: 1.0 / 3.0)
        )
        let dualIef = MacTargetCurveMorphEngine.computeOffsets(
            state: MacTargetCurveMorphState(enabled: true, primaryAnchor: .iefNeutral, secondaryAnchor: .iefNeutral, morphAmount: 0.0)
        )
        XCTAssertEqual(posIef.bandOffsetsDb, dualIef.bandOffsetsDb)

        let matchEngine = MacReferenceMatchEqEngine()
        for _ in 0..<100 {
            matchEngine.feedSpectrumFrame(bandDb10: [-6, -8, -12, -14, -14, -14, -15, -16, -18, -20], deltaSec: 0.1)
        }
        let matchRes = matchEngine.solveMatchEq()
        XCTAssertEqual(matchRes.correctionBandDb.count, 10)
        XCTAssertEqual(matchRes.capturedSeconds, 10.0, accuracy: 0.01)

        // 3. 60s Audiogram L/R Profile, JSON roundtrip, & unified compatibility with MacAiProfileIsolationStore
        let hearing = MacHearingProfile.from6BandThresholds(
            left6DbHl: [5, 5, 10, 20, 40, 50],
            right6DbHl: [5, 5, 5, 5, 5, 5]
        )
        let (leftComp, rightComp) = hearing.computePerEarCompensationDb()
        XCTAssertGreaterThan(leftComp[7], rightComp[7] + 1.0)
        XCTAssertEqual(hearing.averageCompensationDb().count, 10)
        let roundtrip = MacHearingProfile.importJson(hearing.exportJson())
        XCTAssertEqual(roundtrip?.leftEarThresholdsDbHl.count, 10)
        XCTAssertNil(MacHearingProfile.importJson("{ \"invalid\": true }"))

        // 3b. Verify AccelerateDspKernel applies per-channel L/R audiogram + HRTF without modifying user EQ sliders
        let calKernel = AccelerateDspKernel(sampleRate: 48_000.0)
        var flatCfg = PersistedDspConfig()
        flatCfg.dspEnabled = true
        flatCfg.limiterEnabled = false
        calKernel.updateConfig(flatCfg, sampleRate: 48_000.0)
        calKernel.updateCalibrationState(
            targetMorph: MacTargetCurveMorphState(enabled: true, primaryAnchor: .harman2019, secondaryAnchor: .harman2019),
            hearingProfile: hearing,
            headTrackingPose: MacHeadTrackingPose(enabled: true, bs2bCrossfeedEnabled: false, yawDeg: 45.0, pitchDeg: 0.0)
        )
        let calFrames = 1024
        // AccelerateDspKernel uses a click-free 0.650 s (31,200-frame @ 48 kHz) raised-cosine crossfade
        // when calibration state changes; run 36 blocks (36,864 frames = 768 ms) to measure settled steady state.
        let settleBlocks = 36
        var calL = [Float](repeating: 0.0, count: calFrames)
        var calR = [Float](repeating: 0.0, count: calFrames)
        for block in 0..<settleBlocks {
            let baseFrame = block * calFrames
            for i in 0..<calFrames {
                let s = Float(0.2 * sin(2.0 * Double.pi * 4000.0 * Double(baseFrame + i) / 48_000.0))
                calL[i] = s
                calR[i] = s
            }
            calL.withUnsafeMutableBufferPointer { lBuf in
                calR.withUnsafeMutableBufferPointer { rBuf in
                    calKernel.processStereoInPlace(left: lBuf.baseAddress!, right: rBuf.baseAddress!, frameCount: calFrames)
                }
            }
        }
        var rmsL: Float = 0.0
        var rmsR: Float = 0.0
        vDSP_rmsqv(calL, 1, &rmsL, vDSP_Length(calFrames))
        vDSP_rmsqv(calR, 1, &rmsR, vDSP_Length(calFrames))
        XCTAssertNotEqual(rmsL, rmsR, accuracy: 0.002)

        // 4. Acoustic Sweep & Diagnostics
        let sweep = MacAcousticSweepAnalyzer.generateLogSineSweep(durationSec: 0.5, sampleRate: 48000.0)
        let cal = MacAcousticSweepAnalyzer.analyzeCapturedSweep(pcm: sweep, sampleRate: 48000.0, mode: .speakerResonance)
        XCTAssertEqual(cal.correctivePeqDb.count, 10)
        let phase = MacAudioDiagnosticSynthesizer.synthesizePhaseCheck(mode: .outOfPhase180, durationSec: 0.05)
        XCTAssertEqual(phase.left[100], -phase.right[100], accuracy: 1e-5)
        let pink = MacAudioDiagnosticSynthesizer.synthesizeNoise(color: .pink, frameCount: 512)
        XCTAssertEqual(pink.count, 512)

        // 5. AirPods CoreMotion Head-Tracking HRTF + BS2B & CoreAudio DAC Lock
        let (hrtfL, hrtfR) = MacHeadTrackingController.computeHrtfChannelOffsetsDb(
            freqHz: 4000.0,
            azimuthDeg: 45.0,
            elevationDeg: 15.0,
            headTrackingEnabled: true,
            bs2bCrossfeedEnabled: true
        )
        XCTAssertNotEqual(hrtfL, hrtfR)

        let fiio = MacHardwareAudioLockController.detectUsbDacProfile(deviceName: "FiiO KA13 USB DAC")
        XCTAssertEqual(fiio?.brand, "FiiO")
        XCTAssertEqual(
            MacHardwareAudioLockController.resolveLockedSampleRate(mode: .sr192k, dacProfile: fiio),
            192000.0,
            accuracy: 0.1
        )
        XCTAssertEqual(
            MacHardwareAudioLockController.classifyBluetoothCodec(deviceName: "Sony WH-1000XM5", isBluetooth: true),
            .ldac990
        )
    }
}


