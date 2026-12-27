import Accelerate
import Foundation

public struct PreEqAudioFeatures: Equatable, Sendable {
    public let sub: Float
    public let midBass: Float
    public let vocal: Float
    public let presence: Float
    public let air: Float
    public let rms: Float
    public let crest: Float
    public let centroid: Float
    public let isActive: Bool
}

public final class AccelerateDspKernel: @unchecked Sendable {

    private static let totalCascadeSections = 22
    private static let fftLength = 512
    private static let maxFrames = 4096
    private static let lookaheadFrames = 64
    private static let lookaheadMask = lookaheadFrames - 1
    private static let binauralDelayCapacity = 2048
    private static let binauralDelayMask = binauralDelayCapacity - 1

    private let lock = NSLock()

    private var sampleRate: Double = 48000.0
    private var config: PersistedDspConfig = PersistedDspConfig()
    private var outputGainMultiplier: Double = 1.0
    private var targetOutputGainMultiplier: Double = 1.0
    private var outputGainRampStart: Double = 1.0
    private var outputGainRampTotalFrames: Int = 0
    private var outputGainRampRemainingFrames: Int = 0
    private var targetSleepFadeMultiplier: Double = 1.0
    private var currentSleepFadeMultiplier: Double = 1.0
    private var hasInitializedSetup: Bool = false

    private var biquadSetup: vDSP_biquad_SetupD?
    private var delayLeft = [Double](repeating: 0.0, count: 2 * totalCascadeSections + 2)
    private var delayRight = [Double](repeating: 0.0, count: 2 * totalCascadeSections + 2)
    private var linearPreamp: Double = 1.0
    private var targetLinearPreamp: Double = 1.0
    private var preampSlewAlpha: Double = 0.00018

    private var prevBiquadSetup: vDSP_biquad_SetupD?
    private var prevDelayLeft = [Double](repeating: 0.0, count: 2 * totalCascadeSections + 2)
    private var prevDelayRight = [Double](repeating: 0.0, count: 2 * totalCascadeSections + 2)
    private var prevLinearPreamp: Double = 1.0
    private var crossfadeTotalFrames: Int = 0
    private var crossfadeRemainingFrames: Int = 0

    private var rawDoubleLeft = [Double](repeating: 0.0, count: maxFrames)
    private var rawDoubleRight = [Double](repeating: 0.0, count: maxFrames)
    private var leftDoubleIn = [Double](repeating: 0.0, count: maxFrames)
    private var rightDoubleIn = [Double](repeating: 0.0, count: maxFrames)
    private var leftDoubleOut = [Double](repeating: 0.0, count: maxFrames)
    private var rightDoubleOut = [Double](repeating: 0.0, count: maxFrames)
    private var xfadeLeftIn = [Double](repeating: 0.0, count: maxFrames)
    private var xfadeRightIn = [Double](repeating: 0.0, count: maxFrames)
    private var xfadeLeftOut = [Double](repeating: 0.0, count: maxFrames)
    private var xfadeRightOut = [Double](repeating: 0.0, count: maxFrames)

    private var karaokeLowSection: BiquadTransferMath.NormalizedSection = .identity
    private var karaokeHighSection: BiquadTransferMath.NormalizedSection = .identity
    private var k1Z1: Double = 0.0
    private var k1Z2: Double = 0.0
    private var k2Z1: Double = 0.0
    private var k2Z2: Double = 0.0

    private var stereoWidthFactor: Double = 1.0
    private var orbitPhaseRad: Double = 0.0
    private var limiterEnvelope: Double = 1.0
    private var limiterPreviousDelayedLeft: Double = 0.0
    private var limiterPreviousDelayedRight: Double = 0.0
    private var compressorEnvelope: Double = 0.0
    private var nightModeEnvelope: Double = 0.0
    private var lookaheadLeft = [Double](repeating: 0.0, count: lookaheadFrames)
    private var lookaheadRight = [Double](repeating: 0.0, count: lookaheadFrames)
    private var lookaheadWriteIdx: Int = 0
    private var consecutiveSilentFrames: Int = 0
    private var cachedAttackCoeff: Double = 0.979
    private var cachedReleaseCoeff: Double = 0.9996
    private var cachedCompAttack: Double = 0.997
    private var cachedCompRelease: Double = 0.99978
    private var cachedNightAttack: Double = 0.996
    private var cachedNightRelease: Double = 0.99985
    private var cachedSubLpAlpha: Double = 0.0085
    private var cachedCrossfeedLpAlpha: Double = 0.117

    private var binauralDelayL = [Double](repeating: 0.0, count: binauralDelayCapacity)
    private var binauralDelayR = [Double](repeating: 0.0, count: binauralDelayCapacity)
    private var binauralWriteIdx: Int = 0
    private var crossfeedLpL: Double = 0.0
    private var crossfeedLpR: Double = 0.0
    private var subLpL: Double = 0.0
    private var subLpR: Double = 0.0
    private var subHpPrevInL: Double = 0.0
    private var subHpPrevOutL: Double = 0.0
    private var subHpPrevInR: Double = 0.0
    private var subHpPrevOutR: Double = 0.0
    private var fidelityHpPrevInL: Double = 0.0
    private var fidelityHpPrevOutL: Double = 0.0
    private var fidelityHpPrevInR: Double = 0.0
    private var fidelityHpPrevOutR: Double = 0.0

    private let dftRealSetup: vDSP_DFT_Setup?
    private var hannWindow = [Float](repeating: 0.0, count: fftLength)
    private var monoRing = [Float](repeating: 0.0, count: fftLength)
    private var ringWriteIndex: Int = 0
    private var preEqMonoRing = [Float](repeating: 0.0, count: fftLength)
    private var preEqWriteIndex: Int = 0
    private var preEqRmsEma: Float = 0.0
    private var preEqPeakEma: Float = 0.0
    private var fftWindowed = [Float](repeating: 0.0, count: fftLength)
    private var fftImagZero = [Float](repeating: 0.0, count: fftLength)
    private var fftOutReal = [Float](repeating: 0.0, count: fftLength)
    private var fftOutImag = [Float](repeating: 0.0, count: fftLength)

    private let logBinEdges: [Double]
    private let externalVolumeGuardEnabled: Bool
    private var smoothBins = [Float](repeating: 0.0, count: DspConstants.visualizerBinCount)
    private var peakHoldBins = [Float](repeating: 0.0, count: DspConstants.visualizerBinCount)
    private var smoothWave = [Float](repeating: 0.0, count: DspConstants.visualizerWavePoints)
    private var smoothBass: Float = 0.0
    private var smoothVocal: Float = 0.0
    private var smoothHigh: Float = 0.0
    private var phaseAccumulator: Float = 0.0
    private var lastActiveAudioTimestamp: TimeInterval = 0.0

    public init(sampleRate: Double = 48000.0, externalVolumeGuardEnabled: Bool = false) {
        self.sampleRate = max(sampleRate, 8000.0)
        self.externalVolumeGuardEnabled = externalVolumeGuardEnabled
        self.dftRealSetup = vDSP_DFT_zop_CreateSetup(
            nil,
            vDSP_Length(Self.fftLength),
            .FORWARD
        )
        vDSP_hann_window(&hannWindow, vDSP_Length(Self.fftLength), Int32(vDSP_HANN_NORM))

        let lnMin = log(24.0)
        let lnMax = log(17500.0)
        self.logBinEdges = (0...DspConstants.visualizerBinCount).map { idx in
            let t = Double(idx) / Double(DspConstants.visualizerBinCount)
            return exp(lnMin + t * (lnMax - lnMin))
        }

        rebuildUnifiedCascadeLocked(enableCrossfade: false, nextLinearPreamp: 1.0)
        rebuildKaraokeCoeffsLocked()
        updateDynamicsCoeffsLocked()
        hasInitializedSetup = true
    }

    private func updateDynamicsCoeffsLocked() {
        cachedAttackCoeff = exp(-1.0 / (DspConstants.limiterAttackSec * sampleRate))
        cachedReleaseCoeff = exp(-1.0 / (DspConstants.limiterReleaseSec * sampleRate))
        cachedCompAttack = exp(-1.0 / (0.008 * sampleRate))
        cachedCompRelease = exp(-1.0 / (0.095 * sampleRate))
        cachedNightAttack = exp(-1.0 / (0.006 * sampleRate))
        cachedNightRelease = exp(-1.0 / (0.140 * sampleRate))
        cachedSubLpAlpha = 1.0 - exp(-2.0 * Double.pi * 65.0 / sampleRate)
        cachedCrossfeedLpAlpha = 1.0 - exp(-2.0 * Double.pi * 950.0 / sampleRate)
        preampSlewAlpha = 1.0 - exp(-1.0 / (0.14 * sampleRate))
    }

    deinit {
        if let prev = prevBiquadSetup {
            vDSP_biquad_DestroySetupD(prev)
        }
        if let setup = biquadSetup {
            vDSP_biquad_DestroySetupD(setup)
        }
        if let dft = dftRealSetup {
            vDSP_DFT_DestroySetup(dft)
        }
    }

    public func setOutputGainMultiplier(_ multiplier: Double) {
        lock.lock()
        let target = min(max(multiplier, 0.0), 2.5)
        if abs(target - targetOutputGainMultiplier) > 0.0001 {
            outputGainRampStart = outputGainMultiplier
            targetOutputGainMultiplier = target
            outputGainRampTotalFrames = max(1, Int(DspConstants.crossfadeDurationSec * sampleRate))
            outputGainRampRemainingFrames = outputGainRampTotalFrames
        }
        lock.unlock()
    }

    public func setSleepFadeMultiplier(_ multiplier: Double) {
        lock.lock()
        targetSleepFadeMultiplier = min(max(multiplier, 0.0), 1.0)
        if multiplier >= 0.999 && currentSleepFadeMultiplier < 0.001 {
            currentSleepFadeMultiplier = 1.0
        }
        lock.unlock()
    }

    public func updateConfig(_ newConfig: PersistedDspConfig, sampleRate newRate: Double? = nil) {
        lock.lock()
        defer { lock.unlock() }

        let rateChanged: Bool
        if let nr = newRate, abs(nr - sampleRate) > 1.0 {
            sampleRate = max(nr, 8000.0)
            rateChanged = true
        } else {
            rateChanged = false
        }
        updateDynamicsCoeffsLocked()

        let eqCurveChanged = rateChanged ||
            config.autoEqProfileId != newConfig.autoEqProfileId ||
            abs(config.speakerHighPassHz - newConfig.speakerHighPassHz) > 0.1 ||
            config.bands != newConfig.bands ||
            abs(config.bassBoostPercent - newConfig.bassBoostPercent) > 0.05 ||
            config.stageMode != newConfig.stageMode

        let karaokeChanged = rateChanged ||
            config.karaokeEnabled != newConfig.karaokeEnabled ||
            abs(config.karaokeVocalCutPercent - newConfig.karaokeVocalCutPercent) > 0.2

        config = newConfig

        let effDb = BiquadTransferMath.effectivePreampDb(
            manualPreampDb: newConfig.preampDb,
            autoPreamp: newConfig.autoPreamp,
            bands: newConfig.bands,
            bassBoostPercent: newConfig.bassBoostPercent,
            autoEqProfileId: newConfig.autoEqProfileId
        )
        let nextPreamp = pow(10.0, effDb / 20.0)
        stereoWidthFactor = 1.0 + (min(max(newConfig.virtualizerPercent, 0.0), 100.0) / 100.0) * 0.92

        if eqCurveChanged {
            let shouldCrossfade = hasInitializedSetup && !rateChanged && newConfig.dspEnabled
            rebuildUnifiedCascadeLocked(enableCrossfade: shouldCrossfade, nextLinearPreamp: nextPreamp)
        } else {
            targetLinearPreamp = nextPreamp
        }

        if karaokeChanged {
            rebuildKaraokeCoeffsLocked()
        }
    }

    private func rebuildKaraokeCoeffsLocked() {
        if config.karaokeEnabled {
            let pair = BiquadTransferMath.karaokeMidVocalCutSections(
                suppressionPercent: config.karaokeVocalCutPercent,
                sampleRate: sampleRate
            )
            karaokeLowSection = pair.lowMid
            karaokeHighSection = pair.highMid
        } else {
            karaokeLowSection = .identity
            karaokeHighSection = .identity
            k1Z1 = 0.0; k1Z2 = 0.0
            k2Z1 = 0.0; k2Z2 = 0.0
        }
    }

    private func rebuildUnifiedCascadeLocked(enableCrossfade: Bool, nextLinearPreamp: Double) {
        var flatCoeffs = [Double]()
        flatCoeffs.reserveCapacity(5 * Self.totalCascadeSections)

        let highPass = config.speakerHighPassHz > 20.0
            ? BiquadTransferMath.highPassSection(cutoffHz: config.speakerHighPassHz, sampleRate: sampleRate)
            : .identity
        flatCoeffs.append(contentsOf: [highPass.b0, highPass.b1, highPass.b2, highPass.a1, highPass.a2])

        let shelf = BiquadTransferMath.subBassShelfSection(
            bassBoostPercent: config.bassBoostPercent,
            sampleRate: sampleRate
        )
        flatCoeffs.append(contentsOf: [shelf.b0, shelf.b1, shelf.b2, shelf.a1, shelf.a2])

        let autoProfile = AutoEqDatabase.profile(forId: config.autoEqProfileId)
        for i in 0..<10 {
            let section: BiquadTransferMath.NormalizedSection
            if let profile = autoProfile, i < profile.bandGainsDb.count {
                let qVal = i < profile.bandQs.count ? profile.bandQs[i] : DspConstants.defaultQFactor
                section = BiquadTransferMath.peakingSection(
                    centerHz: DspConstants.isoFrequencies[i],
                    gainDb: profile.bandGainsDb[i],
                    qFactor: qVal,
                    sampleRate: sampleRate
                )
            } else {
                section = .identity
            }
            flatCoeffs.append(contentsOf: [section.b0, section.b1, section.b2, section.a1, section.a2])
        }

        for i in 0..<10 {
            let section: BiquadTransferMath.NormalizedSection
            if i < config.bands.count && config.bands[i].enabled {
                let b = config.bands[i]
                section = BiquadTransferMath.peakingSection(
                    centerHz: b.frequencyHz,
                    gainDb: b.gainDb,
                    qFactor: b.qFactor,
                    sampleRate: sampleRate
                )
            } else {
                section = .identity
            }
            flatCoeffs.append(contentsOf: [section.b0, section.b1, section.b2, section.a1, section.a2])
        }

        let createdSetup = flatCoeffs.withUnsafeBufferPointer { ptr -> vDSP_biquad_SetupD? in
            guard let base = ptr.baseAddress else { return nil }
            return vDSP_biquad_CreateSetupD(base, vDSP_Length(Self.totalCascadeSections))
        }

        if enableCrossfade, let currentSetup = biquadSetup {
            if let stalePrev = prevBiquadSetup {
                vDSP_biquad_DestroySetupD(stalePrev)
            }
            prevBiquadSetup = currentSetup
            for idx in 0..<delayLeft.count {
                prevDelayLeft[idx] = delayLeft[idx]
                prevDelayRight[idx] = delayRight[idx]
                delayLeft[idx] = 0.0
                delayRight[idx] = 0.0
            }
            prevLinearPreamp = linearPreamp
            biquadSetup = createdSetup
            linearPreamp = nextLinearPreamp
            targetLinearPreamp = nextLinearPreamp
            let fadeFrames = max(64, Int(DspConstants.crossfadeDurationSec * sampleRate))
            crossfadeTotalFrames = fadeFrames
            crossfadeRemainingFrames = fadeFrames
        } else {
            if let stalePrev = prevBiquadSetup {
                vDSP_biquad_DestroySetupD(stalePrev)
                prevBiquadSetup = nil
            }
            if let old = biquadSetup {
                vDSP_biquad_DestroySetupD(old)
            }
            biquadSetup = createdSetup
            linearPreamp = nextLinearPreamp
            targetLinearPreamp = nextLinearPreamp
            crossfadeTotalFrames = 0
            crossfadeRemainingFrames = 0
        }
    }

    public func processStereoInPlace(
        left: UnsafeMutablePointer<Float>,
        right: UnsafeMutablePointer<Float>,
        frameCount: Int
    ) {
        guard frameCount > 0 else { return }
        lock.lock()
        defer { lock.unlock() }

        let count = min(frameCount, Self.maxFrames)
        let cfg = config

        let inputPeak = ingestPreEqSamplesLocked(left: left, right: right, count: count)

        if inputPeak < 0.00001 {
            consecutiveSilentFrames += count
            if consecutiveSilentFrames > 8192 {
                return
            }
        } else {
            consecutiveSilentFrames = 0
        }

        if !cfg.dspEnabled {
            ingestVisualizerSamplesLocked(left: left, right: right, count: count)
            return
        }

        vDSP_vspdp(left, 1, &rawDoubleLeft, 1, vDSP_Length(count))
        vDSP_vspdp(right, 1, &rawDoubleRight, 1, vDSP_Length(count))

        if abs(targetLinearPreamp - linearPreamp) > 0.00005 && crossfadeRemainingFrames <= 0 {
            let alpha = preampSlewAlpha
            let target = targetLinearPreamp
            for i in 0..<count {
                linearPreamp += alpha * (target - linearPreamp)
                leftDoubleIn[i] = rawDoubleLeft[i] * linearPreamp
                rightDoubleIn[i] = rawDoubleRight[i] * linearPreamp
            }
        } else {
            linearPreamp = targetLinearPreamp
            var gainNew = linearPreamp
            vDSP_vsmulD(rawDoubleLeft, 1, &gainNew, &leftDoubleIn, 1, vDSP_Length(count))
            vDSP_vsmulD(rawDoubleRight, 1, &gainNew, &rightDoubleIn, 1, vDSP_Length(count))
        }

        if let setup = biquadSetup {
            vDSP_biquadD(setup, &delayLeft, leftDoubleIn, 1, &leftDoubleOut, 1, vDSP_Length(count))
            vDSP_biquadD(setup, &delayRight, rightDoubleIn, 1, &rightDoubleOut, 1, vDSP_Length(count))
        } else {
            for i in 0..<count {
                leftDoubleOut[i] = leftDoubleIn[i]
                rightDoubleOut[i] = rightDoubleIn[i]
            }
        }

        if crossfadeRemainingFrames > 0, let oldSetup = prevBiquadSetup, crossfadeTotalFrames > 0 {
            var gainOld = prevLinearPreamp
            vDSP_vsmulD(rawDoubleLeft, 1, &gainOld, &xfadeLeftIn, 1, vDSP_Length(count))
            vDSP_vsmulD(rawDoubleRight, 1, &gainOld, &xfadeRightIn, 1, vDSP_Length(count))
            vDSP_biquadD(oldSetup, &prevDelayLeft, xfadeLeftIn, 1, &xfadeLeftOut, 1, vDSP_Length(count))
            vDSP_biquadD(oldSetup, &prevDelayRight, xfadeRightIn, 1, &xfadeRightOut, 1, vDSP_Length(count))

            let invTotal = 1.0 / Double(crossfadeTotalFrames)
            for i in 0..<count where crossfadeRemainingFrames > 0 {
                let elapsed = Double(crossfadeTotalFrames - crossfadeRemainingFrames)
                let progress = min(max(elapsed * invTotal, 0.0), 1.0)
                let wNew = 0.5 - 0.5 * cos(Double.pi * progress)
                let wOld = 1.0 - wNew
                leftDoubleOut[i] = wOld * xfadeLeftOut[i] + wNew * leftDoubleOut[i]
                rightDoubleOut[i] = wOld * xfadeRightOut[i] + wNew * rightDoubleOut[i]
                crossfadeRemainingFrames -= 1
            }
            if crossfadeRemainingFrames <= 0 {
                crossfadeTotalFrames = 0
            }
        }

        let useKaraoke = cfg.karaokeEnabled && cfg.karaokeVocalCutPercent > 1.0
        let kLow = karaokeLowSection
        let kHigh = karaokeHighSection
        let useMbc = cfg.mbcEnabled
        let useNightMode = cfg.nightModeEnabled
        let volBoostMult = min(max(cfg.volumeBoostPercent, 0.0), 200.0) / 100.0
        let useLimiter = !externalVolumeGuardEnabled && (cfg.limiterEnabled || volBoostMult > 1.005)
        let width = stereoWidthFactor
        let useWidth = width > 1.005 || cfg.orbit3dEnabled || cfg.binaural3dEnabled
        let orbitEnabled = cfg.orbit3dEnabled
        let orbitStep = orbitEnabled ? (2.0 * Double.pi * min(max(cfg.orbit3dSpeedHz, 0.05), 0.50) / sampleRate) : 0.0
        let orbitDepth = min(max(cfg.orbit3dDepthPercent, 15.0), 100.0) / 100.0
        let staticBalance = min(max(cfg.stereoBalance, -100.0), 100.0) / 100.0
        let useSpatialPan = orbitEnabled || abs(staticBalance) > 0.01

        let binauralEnabled = cfg.binaural3dEnabled
        let surroundMix = min(max(cfg.binauralSurroundIntensityPercent, 0.0), 100.0) / 100.0
        let roomNorm = min(max(cfg.binauralRoomSizePercent, 0.0), 100.0) / 100.0
        let crossfeedTapSamples = max(8, Int(0.00028 * sampleRate))
        let roomTapSamples = max(32, min(Self.binauralDelayCapacity - 2, Int((0.003 + roomNorm * 0.021) * sampleRate)))
        let subPunchMix = min(max(cfg.subBassPunchPercent, 0.0), 100.0) / 100.0 * 0.42
        let fidelityMix = min(max(cfg.fidelityEnhancerPercent, 0.0), 100.0) / 100.0 * 0.28
        let subLpAlpha = cachedSubLpAlpha
        let subHpAlpha = 0.990
        let fidelityHpAlpha = 0.62
        let crossfeedLpAlpha = cachedCrossfeedLpAlpha
        let sleepTarget = targetSleepFadeMultiplier
        let sleepSmoothAlpha = 0.0008

        let attackCoeff = cachedAttackCoeff
        let releaseCoeff = cachedReleaseCoeff
        let compAttack = cachedCompAttack
        let compRelease = cachedCompRelease
        let nightAttack = cachedNightAttack
        let nightRelease = cachedNightRelease
        let outputCeiling = useLimiter ? pow(10.0, DspConstants.limiterCeilingDbfs / 20.0) : 0.999

        for i in 0..<count {
            if outputGainRampRemainingFrames > 0 {
                let elapsed = outputGainRampTotalFrames - outputGainRampRemainingFrames + 1
                let progress = min(max(Double(elapsed) / Double(outputGainRampTotalFrames), 0.0), 1.0)
                let smooth = 0.5 - 0.5 * cos(Double.pi * progress)
                outputGainMultiplier = outputGainRampStart +
                    (targetOutputGainMultiplier - outputGainRampStart) * smooth
                outputGainRampRemainingFrames -= 1
            } else {
                outputGainMultiplier = targetOutputGainMultiplier
            }

            var l = leftDoubleOut[i]
            var r = rightDoubleOut[i]

            if useKaraoke {
                let mid = 0.5 * (l + r)
                let side = 0.5 * (l - r) * 1.08
                let m1 = kLow.b0 * mid + k1Z1
                k1Z1 = kLow.b1 * mid - kLow.a1 * m1 + k1Z2
                k1Z2 = kLow.b2 * mid - kLow.a2 * m1
                let m2 = kHigh.b0 * m1 + k2Z1
                k2Z1 = kHigh.b1 * m1 - kHigh.a1 * m2 + k2Z2
                k2Z2 = kHigh.b2 * m1 - kHigh.a2 * m2

                l = m2 + side
                r = m2 - side
            }

            if subPunchMix > 0.001 {
                subLpL += subLpAlpha * (l - subLpL)
                subLpR += subLpAlpha * (r - subLpR)
                let drvL = subLpL * 2.4
                let drvR = subLpR * 2.4
                let harmL = drvL / (1.0 + abs(drvL)) + 0.25 * (drvL * drvL)
                let harmR = drvR / (1.0 + abs(drvR)) + 0.25 * (drvR * drvR)
                let hpL = subHpAlpha * (subHpPrevOutL + harmL - subHpPrevInL)
                let hpR = subHpAlpha * (subHpPrevOutR + harmR - subHpPrevInR)
                subHpPrevInL = harmL
                subHpPrevOutL = hpL
                subHpPrevInR = harmR
                subHpPrevOutR = hpR
                l += hpL * subPunchMix
                r += hpR * subPunchMix
            }

            if fidelityMix > 0.001 {
                let hiL = fidelityHpAlpha * (fidelityHpPrevOutL + l - fidelityHpPrevInL)
                let hiR = fidelityHpAlpha * (fidelityHpPrevOutR + r - fidelityHpPrevInR)
                fidelityHpPrevInL = l
                fidelityHpPrevOutL = hiL
                fidelityHpPrevInR = r
                fidelityHpPrevOutR = hiR
                let excL = hiL + 0.35 * hiL * abs(hiL)
                let excR = hiR + 0.35 * hiR * abs(hiR)
                l += excL * fidelityMix
                r += excR * fidelityMix
            }

            if useMbc {
                let det = max(abs(l), abs(r))
                if det > compressorEnvelope {
                    compressorEnvelope = compAttack * compressorEnvelope + (1.0 - compAttack) * det
                } else {
                    compressorEnvelope = compRelease * compressorEnvelope + (1.0 - compRelease) * det
                }
                // Engage transparent glue compression only above -4.15 dBFS (0.62) so normal earphone
                // listening maintains full unity-gain punch without premature attenuation.
                if compressorEnvelope > 0.62 {
                    let overRatio = compressorEnvelope / 0.62
                    let compGain = 1.06 / (1.0 + 0.18 * (overRatio - 1.0))
                    l *= compGain
                    r *= compGain
                }
            }

            if useNightMode {
                let det = max(abs(l), abs(r))
                if det > nightModeEnvelope {
                    nightModeEnvelope = nightAttack * nightModeEnvelope + (1.0 - nightAttack) * det
                } else {
                    nightModeEnvelope = nightRelease * nightModeEnvelope + (1.0 - nightRelease) * det
                }
                let threshold = 0.063
                var nightGain = 1.95
                if nightModeEnvelope > threshold {
                    let over = nightModeEnvelope / threshold
                    nightGain *= pow(over, -0.75)
                }
                l *= nightGain
                r *= nightGain
            }

            if useWidth {
                let binauralWidth = binauralEnabled ? (1.18 + surroundMix * 0.48) : 1.0
                let effectiveWidth = max(orbitEnabled ? max(width, 1.32) : width, binauralWidth)
                let mid = 0.5 * (l + r)
                let side = 0.5 * (l - r) * effectiveWidth
                l = mid + side
                r = mid - side
            }

            if binauralEnabled && surroundMix > 0.001 {
                binauralDelayL[binauralWriteIdx] = l
                binauralDelayR[binauralWriteIdx] = r

                let crossIdx = (binauralWriteIdx - crossfeedTapSamples + Self.binauralDelayCapacity) & Self.binauralDelayMask
                let roomIdxL = (binauralWriteIdx - roomTapSamples + Self.binauralDelayCapacity) & Self.binauralDelayMask
                let roomIdxR = (binauralWriteIdx - ((roomTapSamples * 5) / 4) + Self.binauralDelayCapacity) & Self.binauralDelayMask

                crossfeedLpL += crossfeedLpAlpha * (binauralDelayR[crossIdx] - crossfeedLpL)
                crossfeedLpR += crossfeedLpAlpha * (binauralDelayL[crossIdx] - crossfeedLpR)

                let earlyL = binauralDelayR[roomIdxL] * 0.16 * (0.4 + 0.6 * roomNorm)
                let earlyR = binauralDelayL[roomIdxR] * 0.16 * (0.4 + 0.6 * roomNorm)

                l += (crossfeedLpL * 0.22 + earlyL) * surroundMix
                r += (crossfeedLpR * 0.22 + earlyR) * surroundMix

                binauralWriteIdx = (binauralWriteIdx + 1) & Self.binauralDelayMask
            }

            if useSpatialPan {
                if orbitEnabled {
                    orbitPhaseRad += orbitStep
                    if orbitPhaseRad >= 2.0 * Double.pi { orbitPhaseRad -= 2.0 * Double.pi }
                }
                let pan = min(max((orbitEnabled ? sin(orbitPhaseRad) * orbitDepth : 0.0) + staticBalance, -1.0), 1.0)
                let angle = (pan + 1.0) * (Double.pi * 0.25)
                l *= cos(angle) * 1.18
                r *= sin(angle) * 1.18
            }

            currentSleepFadeMultiplier += sleepSmoothAlpha * (sleepTarget - currentSleepFadeMultiplier)
            let combinedGain = outputGainMultiplier * volBoostMult * currentSleepFadeMultiplier
            if abs(combinedGain - 1.0) > 0.0001 {
                l *= combinedGain
                r *= combinedGain
            }

            if useLimiter {
                let lookPeak = max(abs(l), abs(r))
                let targetGain = BiquadTransferMath.volumeGuardTargetGain(forPeak: lookPeak)
                if targetGain < limiterEnvelope {
                    limiterEnvelope = attackCoeff * limiterEnvelope + (1.0 - attackCoeff) * targetGain
                } else {
                    limiterEnvelope = releaseCoeff * limiterEnvelope + (1.0 - releaseCoeff) * targetGain
                }
                let delayedL = lookaheadLeft[lookaheadWriteIdx]
                let delayedR = lookaheadRight[lookaheadWriteIdx]
                let next1 = (lookaheadWriteIdx + 1) & Self.lookaheadMask
                let next2 = (lookaheadWriteIdx + 2) & Self.lookaheadMask
                let truePeakL = BiquadTransferMath.fourPointTruePeak(
                    previous: limiterPreviousDelayedLeft,
                    current: delayedL,
                    next: lookaheadLeft[next1],
                    afterNext: lookaheadLeft[next2]
                )
                let truePeakR = BiquadTransferMath.fourPointTruePeak(
                    previous: limiterPreviousDelayedRight,
                    current: delayedR,
                    next: lookaheadRight[next1],
                    afterNext: lookaheadRight[next2]
                )
                lookaheadLeft[lookaheadWriteIdx] = l
                lookaheadRight[lookaheadWriteIdx] = r
                lookaheadWriteIdx = (lookaheadWriteIdx + 1) & Self.lookaheadMask

                let outputTruePeak = max(truePeakL, truePeakR)
                let safetyGain = BiquadTransferMath.volumeGuardTargetGain(forPeak: outputTruePeak)
                let finalGain = min(limiterEnvelope, safetyGain)
                l = delayedL * finalGain
                r = delayedR * finalGain
                limiterPreviousDelayedLeft = delayedL
                limiterPreviousDelayedRight = delayedR
            }

            left[i] = Float(min(max(l, -outputCeiling), outputCeiling))
            right[i] = Float(min(max(r, -outputCeiling), outputCeiling))
        }

        ingestVisualizerSamplesLocked(left: left, right: right, count: count)
    }

    public func lastActiveUptime() -> TimeInterval {
        lock.lock()
        let ts = lastActiveAudioTimestamp
        lock.unlock()
        return ts
    }

    public func isAudioCurrentlyActive() -> Bool {
        return (ProcessInfo.processInfo.systemUptime - lastActiveUptime()) < 0.45
    }

    @discardableResult
    private func ingestPreEqSamplesLocked(
        left: UnsafePointer<Float>,
        right: UnsafePointer<Float>,
        count: Int
    ) -> Float {
        var sumSq: Float = 0.0
        var peakSignal: Float = 0.0
        for i in 0..<count {
            let mono = 0.5 * (left[i] + right[i])
            preEqMonoRing[preEqWriteIndex] = mono
            preEqWriteIndex = (preEqWriteIndex + 1) & (Self.fftLength - 1)
            sumSq += mono * mono
            let a = abs(mono)
            if a > peakSignal { peakSignal = a }
        }
        let rms = sqrtf(sumSq / Float(max(1, count)))
        preEqRmsEma += 0.25 * (rms - preEqRmsEma)
        preEqPeakEma += (peakSignal > preEqPeakEma ? 0.50 : 0.14) * (peakSignal - preEqPeakEma)
        if peakSignal > 0.0020 {
            lastActiveAudioTimestamp = ProcessInfo.processInfo.systemUptime
        }
        return peakSignal
    }

    private func ingestVisualizerSamplesLocked(
        left: UnsafePointer<Float>,
        right: UnsafePointer<Float>,
        count: Int
    ) {
        var peakSignal: Float = 0.0
        for i in 0..<count {
            let mono = 0.5 * (left[i] + right[i])
            monoRing[ringWriteIndex] = mono
            ringWriteIndex = (ringWriteIndex + 1) & (Self.fftLength - 1)
            let a = abs(mono)
            if a > peakSignal { peakSignal = a }
        }
        if peakSignal > 0.0025 {
            lastActiveAudioTimestamp = ProcessInfo.processInfo.systemUptime
        }
    }

    public func snapshotVisualizerFrame() -> VisualizerFrame {
        lock.lock()
        defer { lock.unlock() }

        let now = ProcessInfo.processInfo.systemUptime
        let active = (now - lastActiveAudioTimestamp) < 0.45
        let cfg = config
        let sens = Float(min(max(cfg.visualizerSensitivity, 0.4), 2.5))
        let smooth = Float(min(max(cfg.visualizerSmoothing, 0.15), 0.85))
        let attackAlpha = min(max(0.28 + smooth * 0.55, 0.20), 0.88)
        let releaseAlpha = min(max(0.08 + smooth * 0.28, 0.08), 0.42)

        var targetBins = [Float](repeating: 0.0, count: DspConstants.visualizerBinCount)
        var targetWave = [Float](repeating: 0.0, count: DspConstants.visualizerWavePoints)

        if active, let dft = dftRealSetup {
            for i in 0..<Self.fftLength {
                let idx = (ringWriteIndex + i) & (Self.fftLength - 1)
                fftWindowed[i] = monoRing[idx] * hannWindow[i]
            }

            let step = Self.fftLength / DspConstants.visualizerWavePoints
            for w in 0..<DspConstants.visualizerWavePoints {
                let idx = (ringWriteIndex + w * step) & (Self.fftLength - 1)
                targetWave[w] = min(max(monoRing[idx] * sens * 1.4, -1.0), 1.0)
            }

            vDSP_DFT_Execute(dft, fftWindowed, fftImagZero, &fftOutReal, &fftOutImag)

            let half = Self.fftLength / 2
            let binHz = sampleRate / Double(Self.fftLength)
            for b in 0..<DspConstants.visualizerBinCount {
                let lowHz = logBinEdges[b]
                let highHz = logBinEdges[b + 1]
                let startK = max(1, Int(lowHz / binHz))
                let endK = max(startK, min(half - 1, Int(highHz / binHz)))
                var sumMag: Float = 0.0
                var countK: Int = 0
                if startK <= endK {
                    for k in startK...endK {
                        let mag = hypot(fftOutReal[k], fftOutImag[k]) / Float(Self.fftLength)
                        sumMag += mag
                        countK += 1
                    }
                }
                let avgMag = countK > 0 ? (sumMag / Float(countK)) : 0.0
                let pinkTilt = 1.0 + (Float(b) / Float(DspConstants.visualizerBinCount)) * 1.35
                let scaled = avgMag > 0.00015
                    ? min(max((20.0 * log10(avgMag * pinkTilt * 420.0 + 1.0)) / 34.0, 0.0), 1.0)
                    : 0.0
                targetBins[b] = min(max(scaled * sens, 0.0), 1.0)
            }
        }

        for i in 0..<DspConstants.visualizerBinCount {
            let cur = smoothBins[i]
            let tgt = targetBins[i]
            let alpha = tgt > cur ? attackAlpha : releaseAlpha
            let next = cur + (tgt - cur) * alpha
            smoothBins[i] = next < 0.004 ? 0.0 : min(max(next, 0.0), 1.0)
            if smoothBins[i] >= peakHoldBins[i] {
                peakHoldBins[i] = smoothBins[i]
            } else {
                peakHoldBins[i] = max(peakHoldBins[i] - 0.014, smoothBins[i])
            }
        }

        for i in 0..<DspConstants.visualizerWavePoints {
            smoothWave[i] += (targetWave[i] - smoothWave[i]) * 0.48
            if abs(smoothWave[i]) < 0.003 { smoothWave[i] = 0.0 }
        }

        let bassAvg = smoothBins[0..<8].reduce(0, +) / 8.0
        let vocalAvg = smoothBins[15..<24].reduce(0, +) / 9.0
        let highAvg = smoothBins[24..<31].reduce(0, +) / 7.0

        let tgtBass = min(max(bassAvg * 1.22, 0.0), 1.0)
        let tgtVocal = min(max(vocalAvg * 1.18, 0.0), 1.0)
        let tgtHigh = min(max(highAvg * 1.20, 0.0), 1.0)

        smoothBass += (tgtBass - smoothBass) * (tgtBass > smoothBass ? 0.55 : 0.20)
        smoothVocal += (tgtVocal - smoothVocal) * (tgtVocal > smoothVocal ? 0.50 : 0.22)
        smoothHigh += (tgtHigh - smoothHigh) * (tgtHigh > smoothHigh ? 0.50 : 0.24)

        let rms = sqrt(smoothBass * smoothBass * 0.45 + smoothVocal * smoothVocal * 0.35 + smoothHigh * smoothHigh * 0.20)

        if active {
            let speed = Float(min(max(cfg.edgeSpeed, 0.3), 2.5))
            phaseAccumulator = (phaseAccumulator + (0.065 + smoothBass * 0.095 + smoothVocal * 0.085) * speed)
                .truncatingRemainder(dividingBy: 2.0 * Float.pi)
        }

        return VisualizerFrame(
            spectrum: smoothBins,
            peakHold: peakHoldBins,
            waveform: smoothWave,
            subBassLevel: smoothBass < 0.005 ? 0.0 : smoothBass,
            vocalMidLevel: smoothVocal < 0.005 ? 0.0 : smoothVocal,
            highShimmerLevel: smoothHigh < 0.005 ? 0.0 : smoothHigh,
            overallRms: rms < 0.005 ? 0.0 : min(max(rms, 0.0), 1.0),
            isAudioActive: active,
            phaseRad: phaseAccumulator
        )
    }

    public func snapshotPreEqFeatures() -> PreEqAudioFeatures {
        lock.lock()
        defer { lock.unlock() }

        let now = ProcessInfo.processInfo.systemUptime
        let active = (now - lastActiveAudioTimestamp) < 0.45
        guard active, let dft = dftRealSetup else {
            return PreEqAudioFeatures(
                sub: 0.2, midBass: 0.2, vocal: 0.2, presence: 0.2, air: 0.2,
                rms: 0.0, crest: 0.0, centroid: 0.4, isActive: false
            )
        }

        let subCutoffAlpha = Float(1.0 - exp(-2.0 * Double.pi * 105.0 / sampleRate))
        var lp1: Float = 0.0
        var lp2: Float = 0.0
        var subSumSq: Float = 0.0
        let warmupSamples = 64
        for i in 0..<Self.fftLength {
            let idx = (preEqWriteIndex + i) & (Self.fftLength - 1)
            let s = preEqMonoRing[idx]
            lp1 += subCutoffAlpha * (s - lp1)
            lp2 += subCutoffAlpha * (lp1 - lp2)
            if i >= warmupSamples {
                subSumSq += lp2 * lp2
            }
            fftWindowed[i] = s * hannWindow[i]
        }
        let subRms = sqrtf(subSumSq / Float(Self.fftLength - warmupSamples))

        vDSP_DFT_Execute(dft, fftWindowed, fftImagZero, &fftOutReal, &fftOutImag)

        let half = Self.fftLength / 2
        let binHz = Float(sampleRate / Double(Self.fftLength))

        var pMid: Float = 0
        var pVoc: Float = 0
        var pPre: Float = 0
        var pAir: Float = 0
        var weightedFreqSum: Float = 0
        var totalWeight: Float = 0

        for k in 1..<half {
            let freq = Float(k) * binHz
            if freq > 16000.0 { continue }
            let mag = hypot(fftOutReal[k], fftOutImag[k]) / Float(Self.fftLength)
            let power = mag * mag

            weightedFreqSum += log2f(max(freq, 40.0) / 40.0) * power
            totalWeight += power

            if freq >= 120.0 && freq < 310.0 {
                pMid += power
            } else if freq >= 310.0 && freq < 2400.0 {
                pVoc += power
            } else if freq >= 2400.0 && freq < 6000.0 {
                pPre += power
            } else if freq >= 6000.0 {
                pAir += power
            }
        }

        let bSub = subRms * 0.45
        let bMid = sqrtf(max(pMid, 0.0)) * 0.72
        let bVoc = sqrtf(max(pVoc, 0.0)) * 1.05
        let bPre = sqrtf(max(pPre, 0.0)) * 2.20
        let bAir = sqrtf(max(pAir, 0.0)) * 2.85
        let sumBands = bSub + bMid + bVoc + bPre + bAir

        guard sumBands > 0.00008 else {
            return PreEqAudioFeatures(
                sub: 0.2, midBass: 0.2, vocal: 0.2, presence: 0.2, air: 0.2,
                rms: 0.0, crest: 0.0, centroid: 0.4, isActive: false
            )
        }

        let normCentroid = totalWeight > 0 ? min(max((weightedFreqSum / totalWeight) / 8.64, 0.0), 1.0) : 0.45
        let normRms = min(max(preEqRmsEma * 3.8, 0.0), 1.0)
        let crestRaw = preEqRmsEma > 0.001 ? (preEqPeakEma / preEqRmsEma) : 1.0
        let normCrest = min(max((crestRaw - 1.4) / 4.2, 0.0), 1.0)

        return PreEqAudioFeatures(
            sub: bSub / sumBands,
            midBass: bMid / sumBands,
            vocal: bVoc / sumBands,
            presence: bPre / sumBands,
            air: bAir / sumBands,
            rms: normRms,
            crest: normCrest,
            centroid: normCentroid,
            isActive: true
        )
    }
}
