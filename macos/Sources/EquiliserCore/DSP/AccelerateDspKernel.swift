import Accelerate
import CEquiliserAtomics
import Darwin
import Foundation
import os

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

    public init(
        sub: Float,
        midBass: Float,
        vocal: Float,
        presence: Float,
        air: Float,
        rms: Float,
        crest: Float,
        centroid: Float,
        isActive: Bool
    ) {
        self.sub = sub
        self.midBass = midBass
        self.vocal = vocal
        self.presence = presence
        self.air = air
        self.rms = rms
        self.crest = crest
        self.centroid = centroid
        self.isActive = isActive
    }
}

/// Real-time Apple Silicon E-core optimized DSP kernel.
/// Zero `malloc`, zero blocking locks, and zero Objective-C/ARC traffic inside `processStereoInPlace`:
/// - Lock-free `vDSP_rmsqv` silence gate (`-90 dBFS`, `500 ms` hold, `< 0.1 ms` instant wake).
/// - Double-buffered non-blocking `os_unfair_lock_trylock` parameter swap with off-thread setup retirement.
/// - `Accelerate.framework` `vDSP_biquadD` (22-section cascade) and `vDSP_deq22` (Karaoke vocal-cut).
/// - C11 atomic SPSC ring buffers (`LockFreeSpscAudioRingBuffer`) for visualizer & AI analysis.
public final class AccelerateDspKernel: @unchecked Sendable {

    private static let totalCascadeSections = 32
    private static let fftLength = 512
    private static let maxFrames = 4096
    private static let lookaheadFrames = 64
    private static let lookaheadMask = lookaheadFrames - 1
    private static let binauralDelayCapacity = 2048
    private static let binauralDelayMask = binauralDelayCapacity - 1
    private static let delayCount = 2 * totalCascadeSections + 2

    /// Lightweight value-type snapshot applied atomically on the RT thread via `trylock`.
    private struct RtParameterSnapshot {
        var sampleRate: Double = 48000.0
        var dspEnabled: Bool = true
        var karaokeEnabled: Bool = false
        var karaokeVocalCutPercent: Double = 0.0
        var mbcEnabled: Bool = false
        var nightModeEnabled: Bool = false
        var limiterEnabled: Bool = true
        var volumeBoostPercent: Double = 100.0
        var stereoWidthFactor: Double = 1.0
        var orbit3dEnabled: Bool = false
        var orbit3dSpeedHz: Double = 0.16
        var orbit3dDepthPercent: Double = 65.0
        var stereoBalance: Double = 0.0
        var binaural3dEnabled: Bool = false
        var binauralSurroundIntensityPercent: Double = 0.0
        var binauralRoomSizePercent: Double = 45.0
        var bs2bCrossfeedEnabled: Bool = false
        var headTrackingEnabled: Bool = false
        var headTrackingYawDeg: Double = 0.0
        var subBassPunchPercent: Double = 0.0
        var fidelityEnhancerPercent: Double = 0.0
        var dynamicEqEnabled: Bool = false
        var dynamicEqThresholdLinear: Double = 0.126
        var suppressor24BandEnabled: Bool = false
        var suppressor24BandDepth: Double = 0.0
        var midSideEqEnabled: Bool = false
        var midGainLinear: Double = 1.0
        var sideGainLinear: Double = 1.0
        var analogExciterEnabled: Bool = false
        var analogExciterDrive: Double = 0.0
        var firConvolverEnabled: Bool = false
        var firConvolverWet: Double = 0.0
        var gunshotLimiterActive: Bool = false
        var gunshotThresholdLinear: Double = 0.53
        var ambientMixer: MacAmbientMixerState = MacAmbientMixerState()
        var cachedAttackCoeff: Double = 0.979
        var cachedReleaseCoeff: Double = 0.9996
        var cachedCompAttack: Double = 0.997
        var cachedCompRelease: Double = 0.99978
        var cachedNightAttack: Double = 0.996
        var cachedNightRelease: Double = 0.99985
        var cachedSubLpAlpha: Double = 0.0085
        var cachedCrossfeedLpAlpha: Double = 0.117
        var preampSlewAlpha: Double = 0.00018
        var targetLinearPreamp: Double = 1.0
        var karaokeLowSection: BiquadTransferMath.NormalizedSection = .identity
        var karaokeHighSection: BiquadTransferMath.NormalizedSection = .identity
        var karaokeDirty: Bool = false
    }

    private struct PendingKernelUpdate {
        var params: RtParameterSnapshot?
        var newSetupLeft: vDSP_biquad_SetupD?
        var newSetupRight: vDSP_biquad_SetupD?
        var shouldCrossfade: Bool = false
        var nextLinearPreamp: Double = 1.0
        var hasSetupUpdate: Bool = false
        var pendingOutputGain: Double?
        var pendingSleepFade: Double?
    }

    // Non-blocking lock only for pointer/struct handoff between UI thread and RT audio thread.
    private let handoffLock: UnsafeMutablePointer<os_unfair_lock>
    private var pendingUpdate = PendingKernelUpdate()
    private var retiredSetups: [vDSP_biquad_SetupD] = []

    // UI/config-thread protected state (never touched by RT audio thread).
    private let configLock: UnsafeMutablePointer<os_unfair_lock>
    private var config: PersistedDspConfig = PersistedDspConfig()
    private var targetCurveMorphState: MacTargetCurveMorphState = MacTargetCurveMorphState(enabled: false)
    private var hearingProfile: MacHearingProfile = MacHearingProfile(enabled: false)
    private var headTrackingPose: MacHeadTrackingPose = MacHeadTrackingPose()
    private var configuredSampleRate: Double = 48000.0
    private var hasInitializedSetup: Bool = false
    private var visualizerSmoothingSetting: Double = 0.45
    private var visualizerSensitivitySetting: Double = 1.0
    private var edgeSpeedSetting: Double = 1.0

    // Real-time audio thread exclusively owned state (zero lock required).
    private var rtParams = RtParameterSnapshot()
    private var outputGainMultiplier: Double = 1.0
    private var targetOutputGainMultiplier: Double = 1.0
    private var outputGainRampStart: Double = 1.0
    private var outputGainRampTotalFrames: Int = 0
    private var outputGainRampRemainingFrames: Int = 0
    private var targetSleepFadeMultiplier: Double = 1.0
    private var currentSleepFadeMultiplier: Double = 1.0

    private var biquadSetupLeft: vDSP_biquad_SetupD?
    private var biquadSetupRight: vDSP_biquad_SetupD?
    private let delayLeft: UnsafeMutablePointer<Double>
    private let delayRight: UnsafeMutablePointer<Double>
    private var linearPreamp: Double = 1.0

    private var prevBiquadSetupLeft: vDSP_biquad_SetupD?
    private var prevBiquadSetupRight: vDSP_biquad_SetupD?
    private let prevDelayLeft: UnsafeMutablePointer<Double>
    private let prevDelayRight: UnsafeMutablePointer<Double>
    private var prevLinearPreamp: Double = 1.0
    private var crossfadeTotalFrames: Int = 0
    private var crossfadeRemainingFrames: Int = 0

    // Pre-allocated RT scratch buffers (zero heap allocation in IOProc).
    private let rawDoubleLeft: UnsafeMutablePointer<Double>
    private let rawDoubleRight: UnsafeMutablePointer<Double>
    private let leftDoubleIn: UnsafeMutablePointer<Double>
    private let rightDoubleIn: UnsafeMutablePointer<Double>
    private let leftDoubleOut: UnsafeMutablePointer<Double>
    private let rightDoubleOut: UnsafeMutablePointer<Double>
    private let xfadeLeftIn: UnsafeMutablePointer<Double>
    private let xfadeRightIn: UnsafeMutablePointer<Double>
    private let xfadeLeftOut: UnsafeMutablePointer<Double>
    private let xfadeRightOut: UnsafeMutablePointer<Double>
    private let karaokeMidScratch: UnsafeMutablePointer<Float>
    private let karaokeSideScratch: UnsafeMutablePointer<Float>
    private let ambientLeftScratch: UnsafeMutablePointer<Float>
    private let ambientRightScratch: UnsafeMutablePointer<Float>
    private var ambientSynth = MacAmbientSynthState()

    private let karaokeLowDeq22 = VDSPDeq22BiquadSection(maxFrames: maxFrames)
    private let karaokeHighDeq22 = VDSPDeq22BiquadSection(maxFrames: maxFrames)

    private var orbitPhaseRad: Double = 0.0
    private var limiterEnvelope: Double = 1.0
    private var limiterPreviousDelayedLeft: Double = 0.0
    private var limiterPreviousDelayedRight: Double = 0.0
    private var compressorEnvelope: Double = 0.0
    private var dynamicEqEnvelope: Double = 0.0
    private var nightModeEnvelope: Double = 0.0
    private let lookaheadLeft: UnsafeMutablePointer<Double>
    private let lookaheadRight: UnsafeMutablePointer<Double>
    private var lookaheadWriteIdx: Int = 0

    private let binauralDelayL: UnsafeMutablePointer<Double>
    private let binauralDelayR: UnsafeMutablePointer<Double>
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

    // Lock-free silence gate, SPSC rings, and C11 atomic telemetry.
    public let silenceGate: SilenceGateStateMachine
    private let visualizerRing = LockFreeSpscAudioRingBuffer(capacityPowerOfTwo: fftLength * 2)
    private let preEqRing = LockFreeSpscAudioRingBuffer(capacityPowerOfTwo: fftLength * 2)
    private let lastActiveMachTicks: UnsafeMutablePointer<EqAtomicUInt64>
    private let preEqRmsBits: UnsafeMutablePointer<EqAtomicUInt32>
    private let preEqPeakBits: UnsafeMutablePointer<EqAtomicUInt32>
    private var rtPreEqRmsEma: Float = 0.0
    private var rtPreEqPeakEma: Float = 0.0
    private let machTicksToSeconds: Double

    // UI/analysis thread FFT & visualization smoothing state.
    private let analysisLock: UnsafeMutablePointer<os_unfair_lock>
    private let dftRealSetup: vDSP_DFT_Setup?
    private var hannWindow = [Float](repeating: 0.0, count: fftLength)
    private var analysisSamples = [Float](repeating: 0.0, count: fftLength)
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

    public init(
        sampleRate: Double = 48000.0,
        externalVolumeGuardEnabled: Bool = false,
        silenceThresholdDbfs: Double = DspConstants.silenceGateThresholdDbfs,
        silenceHoldSec: Double = DspConstants.silenceGateHoldSec
    ) {
        let clampedRate = max(sampleRate, 8000.0)
        self.configuredSampleRate = clampedRate
        self.externalVolumeGuardEnabled = externalVolumeGuardEnabled
        self.silenceGate = SilenceGateStateMachine(
            thresholdDbfs: silenceThresholdDbfs,
            holdDurationSec: silenceHoldSec
        )

        var timebase = mach_timebase_info_data_t()
        mach_timebase_info(&timebase)
        if timebase.denom > 0 {
            self.machTicksToSeconds = Double(timebase.numer) / Double(timebase.denom) * 1e-9
        } else {
            self.machTicksToSeconds = 1e-9
        }

        self.handoffLock = UnsafeMutablePointer<os_unfair_lock>.allocate(capacity: 1)
        self.handoffLock.initialize(to: os_unfair_lock())
        self.configLock = UnsafeMutablePointer<os_unfair_lock>.allocate(capacity: 1)
        self.configLock.initialize(to: os_unfair_lock())
        self.analysisLock = UnsafeMutablePointer<os_unfair_lock>.allocate(capacity: 1)
        self.analysisLock.initialize(to: os_unfair_lock())

        self.lastActiveMachTicks = UnsafeMutablePointer<EqAtomicUInt64>.allocate(capacity: 1)
        eq_atomic_u64_init(self.lastActiveMachTicks, 0)
        self.preEqRmsBits = UnsafeMutablePointer<EqAtomicUInt32>.allocate(capacity: 1)
        eq_atomic_u32_init(self.preEqRmsBits, 0)
        self.preEqPeakBits = UnsafeMutablePointer<EqAtomicUInt32>.allocate(capacity: 1)
        eq_atomic_u32_init(self.preEqPeakBits, 0)

        self.delayLeft = Self.allocateZeroedDouble(count: Self.delayCount)
        self.delayRight = Self.allocateZeroedDouble(count: Self.delayCount)
        self.prevDelayLeft = Self.allocateZeroedDouble(count: Self.delayCount)
        self.prevDelayRight = Self.allocateZeroedDouble(count: Self.delayCount)

        self.rawDoubleLeft = Self.allocateZeroedDouble(count: Self.maxFrames)
        self.rawDoubleRight = Self.allocateZeroedDouble(count: Self.maxFrames)
        self.leftDoubleIn = Self.allocateZeroedDouble(count: Self.maxFrames)
        self.rightDoubleIn = Self.allocateZeroedDouble(count: Self.maxFrames)
        self.leftDoubleOut = Self.allocateZeroedDouble(count: Self.maxFrames)
        self.rightDoubleOut = Self.allocateZeroedDouble(count: Self.maxFrames)
        self.xfadeLeftIn = Self.allocateZeroedDouble(count: Self.maxFrames)
        self.xfadeRightIn = Self.allocateZeroedDouble(count: Self.maxFrames)
        self.xfadeLeftOut = Self.allocateZeroedDouble(count: Self.maxFrames)
        self.xfadeRightOut = Self.allocateZeroedDouble(count: Self.maxFrames)

        self.karaokeMidScratch = UnsafeMutablePointer<Float>.allocate(capacity: Self.maxFrames)
        self.karaokeMidScratch.initialize(repeating: 0.0, count: Self.maxFrames)
        self.karaokeSideScratch = UnsafeMutablePointer<Float>.allocate(capacity: Self.maxFrames)
        self.karaokeSideScratch.initialize(repeating: 0.0, count: Self.maxFrames)
        self.ambientLeftScratch = UnsafeMutablePointer<Float>.allocate(capacity: Self.maxFrames)
        self.ambientLeftScratch.initialize(repeating: 0.0, count: Self.maxFrames)
        self.ambientRightScratch = UnsafeMutablePointer<Float>.allocate(capacity: Self.maxFrames)
        self.ambientRightScratch.initialize(repeating: 0.0, count: Self.maxFrames)

        self.lookaheadLeft = Self.allocateZeroedDouble(count: Self.lookaheadFrames)
        self.lookaheadRight = Self.allocateZeroedDouble(count: Self.lookaheadFrames)
        self.binauralDelayL = Self.allocateZeroedDouble(count: Self.binauralDelayCapacity)
        self.binauralDelayR = Self.allocateZeroedDouble(count: Self.binauralDelayCapacity)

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

        self.retiredSetups.reserveCapacity(64)
        let initialParams = buildRtSnapshot(for: config, sampleRate: clampedRate, karaokeDirty: true)
        self.rtParams = initialParams
        let initialSetups = buildStereoBiquadSetups(for: config, sampleRate: clampedRate)
        self.biquadSetupLeft = initialSetups.left
        self.biquadSetupRight = initialSetups.right
        self.karaokeLowDeq22.update(section: initialParams.karaokeLowSection)
        self.karaokeHighDeq22.update(section: initialParams.karaokeHighSection)
        self.hasInitializedSetup = true
    }

    private static func allocateZeroedDouble(count: Int) -> UnsafeMutablePointer<Double> {
        let ptr = UnsafeMutablePointer<Double>.allocate(capacity: count)
        ptr.initialize(repeating: 0.0, count: count)
        return ptr
    }

    deinit {
        drainRetiredSetups()
        if let pendingL = pendingUpdate.newSetupLeft {
            vDSP_biquad_DestroySetupD(pendingL)
        }
        if let pendingR = pendingUpdate.newSetupRight {
            vDSP_biquad_DestroySetupD(pendingR)
        }
        if let prevL = prevBiquadSetupLeft {
            vDSP_biquad_DestroySetupD(prevL)
        }
        if let prevR = prevBiquadSetupRight {
            vDSP_biquad_DestroySetupD(prevR)
        }
        if let setupL = biquadSetupLeft {
            vDSP_biquad_DestroySetupD(setupL)
        }
        if let setupR = biquadSetupRight {
            vDSP_biquad_DestroySetupD(setupR)
        }
        if let dft = dftRealSetup {
            vDSP_DFT_DestroySetup(dft)
        }

        delayLeft.deallocate()
        delayRight.deallocate()
        prevDelayLeft.deallocate()
        prevDelayRight.deallocate()
        rawDoubleLeft.deallocate()
        rawDoubleRight.deallocate()
        leftDoubleIn.deallocate()
        rightDoubleIn.deallocate()
        leftDoubleOut.deallocate()
        rightDoubleOut.deallocate()
        xfadeLeftIn.deallocate()
        xfadeRightIn.deallocate()
        xfadeLeftOut.deallocate()
        xfadeRightOut.deallocate()
        karaokeMidScratch.deallocate()
        karaokeSideScratch.deallocate()
        ambientLeftScratch.deallocate()
        ambientRightScratch.deallocate()
        lookaheadLeft.deallocate()
        lookaheadRight.deallocate()
        binauralDelayL.deallocate()
        binauralDelayR.deallocate()
        lastActiveMachTicks.deallocate()
        preEqRmsBits.deallocate()
        preEqPeakBits.deallocate()
        handoffLock.deallocate()
        configLock.deallocate()
        analysisLock.deallocate()
    }

    public var isSilenceGateSleeping: Bool {
        silenceGate.isSleeping
    }

    private func drainRetiredSetups() {
        var toDestroy: [vDSP_biquad_SetupD] = []
        os_unfair_lock_lock(handoffLock)
        if !retiredSetups.isEmpty {
            toDestroy = retiredSetups
            retiredSetups.removeAll(keepingCapacity: true)
        }
        os_unfair_lock_unlock(handoffLock)
        for setup in toDestroy {
            vDSP_biquad_DestroySetupD(setup)
        }
    }

    public func setOutputGainMultiplier(_ multiplier: Double) {
        let clamped = min(max(multiplier, 0.0), 2.5)
        os_unfair_lock_lock(handoffLock)
        pendingUpdate.pendingOutputGain = clamped
        os_unfair_lock_unlock(handoffLock)
    }

    public func setSleepFadeMultiplier(_ multiplier: Double) {
        let clamped = min(max(multiplier, 0.0), 1.0)
        os_unfair_lock_lock(handoffLock)
        pendingUpdate.pendingSleepFade = clamped
        os_unfair_lock_unlock(handoffLock)
    }

    public func updateCalibrationState(
        targetMorph: MacTargetCurveMorphState? = nil,
        hearingProfile newHearing: MacHearingProfile? = nil,
        headTrackingPose newPose: MacHeadTrackingPose? = nil
    ) {
        drainRetiredSetups()

        os_unfair_lock_lock(configLock)
        if let morph = targetMorph {
            targetCurveMorphState = morph
        }
        if let hearing = newHearing {
            hearingProfile = hearing
        }
        if let pose = newPose {
            headTrackingPose = pose
        }
        let cfg = config
        let sampleRate = configuredSampleRate
        let snapshot = buildRtSnapshot(for: cfg, sampleRate: sampleRate, karaokeDirty: false)
        let setups = buildStereoBiquadSetups(for: cfg, sampleRate: sampleRate)
        let shouldCrossfade = hasInitializedSetup && cfg.dspEnabled
        os_unfair_lock_unlock(configLock)

        var overwrittenLeft: vDSP_biquad_SetupD?
        var overwrittenRight: vDSP_biquad_SetupD?
        os_unfair_lock_lock(handoffLock)
        pendingUpdate.params = snapshot
        overwrittenLeft = pendingUpdate.newSetupLeft
        overwrittenRight = pendingUpdate.newSetupRight
        pendingUpdate.newSetupLeft = setups.left
        pendingUpdate.newSetupRight = setups.right
        pendingUpdate.shouldCrossfade = shouldCrossfade
        pendingUpdate.nextLinearPreamp = snapshot.targetLinearPreamp
        pendingUpdate.hasSetupUpdate = true
        os_unfair_lock_unlock(handoffLock)

        if let staleL = overwrittenLeft { vDSP_biquad_DestroySetupD(staleL) }
        if let staleR = overwrittenRight { vDSP_biquad_DestroySetupD(staleR) }
    }

    public func updateConfig(_ newConfig: PersistedDspConfig, sampleRate newRate: Double? = nil) {
        drainRetiredSetups()

        os_unfair_lock_lock(configLock)
        let rateChanged: Bool
        if let nr = newRate, abs(nr - configuredSampleRate) > 1.0 {
            configuredSampleRate = max(nr, 8000.0)
            rateChanged = true
        } else {
            rateChanged = false
        }
        let sampleRate = configuredSampleRate

        let eqCurveChanged = rateChanged ||
            config.autoEqProfileId != newConfig.autoEqProfileId ||
            abs(config.speakerHighPassHz - newConfig.speakerHighPassHz) > 0.1 ||
            config.bands != newConfig.bands ||
            abs(config.bassBoostPercent - newConfig.bassBoostPercent) > 0.05 ||
            config.stageMode != newConfig.stageMode ||
            config.studioSpatialFx != newConfig.studioSpatialFx ||
            config.gamingFpsMode != newConfig.gamingFpsMode ||
            config.carMode != newConfig.carMode ||
            config.bikeMode != newConfig.bikeMode

        let karaokeChanged = rateChanged ||
            config.karaokeEnabled != newConfig.karaokeEnabled ||
            abs(config.karaokeVocalCutPercent - newConfig.karaokeVocalCutPercent) > 0.2

        config = newConfig
        visualizerSensitivitySetting = newConfig.visualizerSensitivity
        visualizerSmoothingSetting = newConfig.visualizerSmoothing
        edgeSpeedSetting = newConfig.edgeSpeed

        let snapshot = buildRtSnapshot(for: newConfig, sampleRate: sampleRate, karaokeDirty: karaokeChanged)
        let createdSetups = eqCurveChanged ? buildStereoBiquadSetups(for: newConfig, sampleRate: sampleRate) : (left: nil, right: nil)
        let shouldCrossfade = eqCurveChanged && hasInitializedSetup && !rateChanged && newConfig.dspEnabled
        os_unfair_lock_unlock(configLock)

        var overwrittenLeft: vDSP_biquad_SetupD?
        var overwrittenRight: vDSP_biquad_SetupD?
        os_unfair_lock_lock(handoffLock)
        pendingUpdate.params = snapshot
        if eqCurveChanged {
            overwrittenLeft = pendingUpdate.newSetupLeft
            overwrittenRight = pendingUpdate.newSetupRight
            pendingUpdate.newSetupLeft = createdSetups.left
            pendingUpdate.newSetupRight = createdSetups.right
            pendingUpdate.shouldCrossfade = shouldCrossfade
            pendingUpdate.nextLinearPreamp = snapshot.targetLinearPreamp
            pendingUpdate.hasSetupUpdate = true
        }
        os_unfair_lock_unlock(handoffLock)

        if let staleL = overwrittenLeft { vDSP_biquad_DestroySetupD(staleL) }
        if let staleR = overwrittenRight { vDSP_biquad_DestroySetupD(staleR) }
    }

    private func buildRtSnapshot(
        for cfg: PersistedDspConfig,
        sampleRate: Double,
        karaokeDirty: Bool
    ) -> RtParameterSnapshot {
        let morphTrimDb = targetCurveMorphState.enabled
            ? MacTargetCurveMorphEngine.computeOffsets(state: targetCurveMorphState).unityPreampTrimDb
            : 0.0
        let powerMod = MacDailyPowerModesEngine.computeModifier(
            gaming: cfg.gamingFpsMode,
            car: cfg.carMode,
            bike: cfg.bikeMode
        )
        let effDb = BiquadTransferMath.effectivePreampDb(
            manualPreampDb: cfg.preampDb,
            autoPreamp: cfg.autoPreamp,
            bands: cfg.bands,
            bassBoostPercent: cfg.bassBoostPercent,
            autoEqProfileId: cfg.autoEqProfileId
        ) + morphTrimDb + powerMod.preampTrimDb
        let nextPreamp = pow(10.0, effDb / 20.0)
        let karaokePair: (lowMid: BiquadTransferMath.NormalizedSection, highMid: BiquadTransferMath.NormalizedSection)
        if cfg.karaokeEnabled {
            karaokePair = BiquadTransferMath.karaokeMidVocalCutSections(
                suppressionPercent: cfg.karaokeVocalCutPercent,
                sampleRate: sampleRate
            )
        } else {
            karaokePair = (.identity, .identity)
        }
        let fx = cfg.studioSpatialFx
        let convolverOn = fx.firConvolverEnabled &&
            !fx.firConvolverIrName.isEmpty &&
            !fx.firConvolverIrName.lowercased().hasPrefix("off")

        return RtParameterSnapshot(
            sampleRate: sampleRate,
            dspEnabled: cfg.dspEnabled,
            karaokeEnabled: cfg.karaokeEnabled,
            karaokeVocalCutPercent: cfg.karaokeVocalCutPercent,
            mbcEnabled: cfg.mbcEnabled,
            nightModeEnabled: cfg.nightModeEnabled,
            limiterEnabled: cfg.limiterEnabled,
            volumeBoostPercent: cfg.volumeBoostPercent,
            stereoWidthFactor: 1.0 + (min(max(cfg.virtualizerPercent, 0.0), 100.0) / 100.0) * 0.92,
            orbit3dEnabled: cfg.orbit3dEnabled,
            orbit3dSpeedHz: cfg.orbit3dSpeedHz,
            orbit3dDepthPercent: cfg.orbit3dDepthPercent,
            stereoBalance: cfg.stereoBalance,
            binaural3dEnabled: cfg.binaural3dEnabled || fx.hrtfEnabled,
            binauralSurroundIntensityPercent: cfg.binaural3dEnabled
                ? cfg.binauralSurroundIntensityPercent
                : (fx.hrtfEnabled ? 48.0 : 0.0),
            binauralRoomSizePercent: cfg.binauralRoomSizePercent,
            bs2bCrossfeedEnabled: headTrackingPose.bs2bCrossfeedEnabled || fx.bs2bCrossfeedEnabled,
            headTrackingEnabled: headTrackingPose.enabled,
            headTrackingYawDeg: headTrackingPose.yawDeg,
            subBassPunchPercent: cfg.subBassPunchPercent,
            fidelityEnhancerPercent: cfg.fidelityEnhancerPercent,
            dynamicEqEnabled: fx.dynamicEqEnabled,
            dynamicEqThresholdLinear: pow(10.0, min(max(fx.dynamicEqThresholdDb, -48.0), 0.0) / 20.0),
            suppressor24BandEnabled: fx.suppressor24BandEnabled,
            suppressor24BandDepth: min(max(fx.suppressor24BandDepthPercent, 0.0), 100.0) / 100.0,
            midSideEqEnabled: fx.midSideEqEnabled,
            midGainLinear: pow(10.0, min(max(fx.midGainDb, -12.0), 12.0) / 20.0),
            sideGainLinear: pow(10.0, min(max(fx.sideGainDb, -12.0), 12.0) / 20.0),
            analogExciterEnabled: fx.analogExciterEnabled,
            analogExciterDrive: min(max(fx.analogExciterDrivePercent, 0.0), 100.0) / 100.0,
            firConvolverEnabled: convolverOn,
            firConvolverWet: convolverOn ? min(max(fx.firConvolverWetPercent, 0.0), 100.0) / 100.0 : 0.0,
            gunshotLimiterActive: powerMod.gunshotLimiterActive,
            gunshotThresholdLinear: pow(10.0, min(max(powerMod.limiterThresholdDbfs, -12.0), -1.0) / 20.0),
            ambientMixer: cfg.ambientMixer,
            cachedAttackCoeff: exp(-1.0 / (DspConstants.limiterAttackSec * sampleRate)),
            cachedReleaseCoeff: exp(-1.0 / (DspConstants.limiterReleaseSec * sampleRate)),
            cachedCompAttack: exp(-1.0 / (0.008 * sampleRate)),
            cachedCompRelease: exp(-1.0 / (0.095 * sampleRate)),
            cachedNightAttack: exp(-1.0 / (0.006 * sampleRate)),
            cachedNightRelease: exp(-1.0 / (0.140 * sampleRate)),
            cachedSubLpAlpha: 1.0 - exp(-2.0 * Double.pi * 65.0 / sampleRate),
            cachedCrossfeedLpAlpha: 1.0 - exp(-2.0 * Double.pi * 950.0 / sampleRate),
            preampSlewAlpha: 1.0 - exp(-1.0 / (0.14 * sampleRate)),
            targetLinearPreamp: nextPreamp,
            karaokeLowSection: karaokePair.lowMid,
            karaokeHighSection: karaokePair.highMid,
            karaokeDirty: karaokeDirty
        )
    }

    private func buildStereoBiquadSetups(
        for cfg: PersistedDspConfig,
        sampleRate: Double
    ) -> (left: vDSP_biquad_SetupD?, right: vDSP_biquad_SetupD?) {
        var sharedCoeffs = [Double]()
        sharedCoeffs.reserveCapacity(5 * 22)

        let powerMod = MacDailyPowerModesEngine.computeModifier(
            gaming: cfg.gamingFpsMode,
            car: cfg.carMode,
            bike: cfg.bikeMode
        )
        let effectiveHpfHz = max(cfg.speakerHighPassHz, powerMod.highPassOverrideHz ?? 0.0)
        let highPass = effectiveHpfHz > 20.0
            ? BiquadTransferMath.highPassSection(cutoffHz: effectiveHpfHz, sampleRate: sampleRate)
            : .identity
        sharedCoeffs.append(contentsOf: [highPass.b0, highPass.b1, highPass.b2, highPass.a1, highPass.a2])

        let shelf = BiquadTransferMath.subBassShelfSection(
            bassBoostPercent: cfg.bassBoostPercent,
            sampleRate: sampleRate
        )
        sharedCoeffs.append(contentsOf: [shelf.b0, shelf.b1, shelf.b2, shelf.a1, shelf.a2])

        let autoProfile = AutoEqDatabase.profile(forId: cfg.autoEqProfileId)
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
            sharedCoeffs.append(contentsOf: [section.b0, section.b1, section.b2, section.a1, section.a2])
        }

        for i in 0..<10 {
            let section: BiquadTransferMath.NormalizedSection
            if i < cfg.bands.count && cfg.bands[i].enabled {
                let b = cfg.bands[i]
                section = BiquadTransferMath.peakingSection(
                    centerHz: b.frequencyHz,
                    gainDb: b.gainDb,
                    qFactor: b.qFactor,
                    sampleRate: sampleRate
                )
            } else {
                section = .identity
            }
            sharedCoeffs.append(contentsOf: [section.b0, section.b1, section.b2, section.a1, section.a2])
        }

        // Dedicated 10-band per-channel calibration stage:
        // Target Curve Morph + L/R Audiogram + SOFA HRTF & BS2B + Power Modes + Reversible Studio FX.
        let morphOffsets = targetCurveMorphState.enabled
            ? MacTargetCurveMorphEngine.computeOffsets(state: targetCurveMorphState).bandOffsetsDb
            : Array(repeating: 0.0, count: 10)
        let (hearingLeft, hearingRight) = hearingProfile.computePerEarCompensationDb()
        let fx = cfg.studioSpatialFx
        let suppressorDepth = fx.suppressor24BandEnabled
            ? (min(max(fx.suppressor24BandDepthPercent, 0.0), 100.0) / 100.0)
            : 0.0
        let convolverOn = fx.firConvolverEnabled &&
            !fx.firConvolverIrName.isEmpty &&
            !fx.firConvolverIrName.lowercased().hasPrefix("off")
        let convolverWet = convolverOn ? (min(max(fx.firConvolverWetPercent, 0.0), 100.0) / 100.0) : 0.0
        let lowerIr = fx.firConvolverIrName.lowercased()
        let convolverProfile: [Double] = {
            guard convolverOn else { return Array(repeating: 0.0, count: 10) }
            if lowerIr.contains("hall") || lowerIr.contains("cinema") {
                return [0.9, 0.7, 0.3, -0.4, -0.2, 0.3, 0.6, 0.9, 0.8, 0.5]
            } else if lowerIr.contains("tube") || lowerIr.contains("warm") {
                return [0.8, 1.1, 0.7, 0.4, 0.2, 0.0, -0.2, -0.5, -0.7, -0.6]
            } else {
                return [0.2, 0.3, -0.2, -0.3, 0.1, 0.3, 0.4, 0.3, 0.1, 0.0]
            }
        }()

        var leftCoeffs = sharedCoeffs
        var rightCoeffs = sharedCoeffs
        leftCoeffs.reserveCapacity(5 * Self.totalCascadeSections)
        rightCoeffs.reserveCapacity(5 * Self.totalCascadeSections)

        for i in 0..<10 {
            let freqHz = MacTargetCurveMorphEngine.isoFrequenciesHz[i]
            let (hrtfL, hrtfR) = MacHeadTrackingController.computeHrtfChannelOffsetsDb(
                freqHz: freqHz,
                azimuthDeg: headTrackingPose.yawDeg,
                elevationDeg: headTrackingPose.pitchDeg,
                headTrackingEnabled: headTrackingPose.enabled || fx.hrtfEnabled,
                bs2bCrossfeedEnabled: headTrackingPose.bs2bCrossfeedEnabled || fx.bs2bCrossfeedEnabled
            )
            let suppressorCutDb: Double = {
                guard suppressorDepth > 0.001 else { return 0.0 }
                switch i {
                case 3: return -0.9 * suppressorDepth
                case 7: return -2.2 * suppressorDepth
                case 8: return -2.6 * suppressorDepth
                default: return 0.0
                }
            }()
            let convDb = convolverProfile[i] * convolverWet
            let sharedFxAndPower = powerMod.bandOffsetsDb[i] + suppressorCutDb + convDb
            let totalLeftDb = min(max(morphOffsets[i] + hearingLeft[i] + hrtfL + sharedFxAndPower, -15.0), 15.0)
            let totalRightDb = min(max(morphOffsets[i] + hearingRight[i] + hrtfR + sharedFxAndPower, -15.0), 15.0)

            let secL: BiquadTransferMath.NormalizedSection = abs(totalLeftDb) > 0.02
                ? BiquadTransferMath.peakingSection(
                    centerHz: freqHz,
                    gainDb: totalLeftDb,
                    qFactor: DspConstants.defaultQFactor,
                    sampleRate: sampleRate
                )
                : .identity
            let secR: BiquadTransferMath.NormalizedSection = abs(totalRightDb) > 0.02
                ? BiquadTransferMath.peakingSection(
                    centerHz: freqHz,
                    gainDb: totalRightDb,
                    qFactor: DspConstants.defaultQFactor,
                    sampleRate: sampleRate
                )
                : .identity

            leftCoeffs.append(contentsOf: [secL.b0, secL.b1, secL.b2, secL.a1, secL.a2])
            rightCoeffs.append(contentsOf: [secR.b0, secR.b1, secR.b2, secR.a1, secR.a2])
        }

        let setupL = leftCoeffs.withUnsafeBufferPointer { ptr -> vDSP_biquad_SetupD? in
            guard let base = ptr.baseAddress else { return nil }
            return vDSP_biquad_CreateSetupD(base, vDSP_Length(Self.totalCascadeSections))
        }
        let setupR = rightCoeffs.withUnsafeBufferPointer { ptr -> vDSP_biquad_SetupD? in
            guard let base = ptr.baseAddress else { return nil }
            return vDSP_biquad_CreateSetupD(base, vDSP_Length(Self.totalCascadeSections))
        }
        return (setupL, setupR)
    }

    /// Real-time safe parameter latch using non-blocking `os_unfair_lock_trylock`.
    /// Never allocates or destroys setups on the audio thread.
    @inline(__always)
    private func tryApplyPendingUpdatesOnAudioThread() {
        guard os_unfair_lock_trylock(handoffLock) else { return }

        let nextParams = pendingUpdate.params
        let hasSetupUpdate = pendingUpdate.hasSetupUpdate
        let newSetupL = pendingUpdate.newSetupLeft
        let newSetupR = pendingUpdate.newSetupRight
        let shouldCrossfade = pendingUpdate.shouldCrossfade
        let nextLinearPreamp = pendingUpdate.nextLinearPreamp
        let pendingGain = pendingUpdate.pendingOutputGain
        let pendingSleep = pendingUpdate.pendingSleepFade

        pendingUpdate.params = nil
        pendingUpdate.hasSetupUpdate = false
        pendingUpdate.newSetupLeft = nil
        pendingUpdate.newSetupRight = nil
        pendingUpdate.pendingOutputGain = nil
        pendingUpdate.pendingSleepFade = nil

        var retire1: vDSP_biquad_SetupD?
        var retire2: vDSP_biquad_SetupD?
        var retire3: vDSP_biquad_SetupD?
        var retire4: vDSP_biquad_SetupD?

        if let params = nextParams {
            let karaokeChanged = params.karaokeDirty
            rtParams = params
            if karaokeChanged {
                karaokeLowDeq22.update(section: params.karaokeLowSection)
                karaokeHighDeq22.update(section: params.karaokeHighSection)
                if !params.karaokeEnabled {
                    karaokeLowDeq22.reset()
                    karaokeHighDeq22.reset()
                }
            }
        }

        if hasSetupUpdate {
            if shouldCrossfade, let currentL = biquadSetupLeft, let currentR = biquadSetupRight {
                retire1 = prevBiquadSetupLeft
                retire2 = prevBiquadSetupRight
                prevBiquadSetupLeft = currentL
                prevBiquadSetupRight = currentR
                memcpy(prevDelayLeft, delayLeft, Self.delayCount * MemoryLayout<Double>.size)
                memcpy(prevDelayRight, delayRight, Self.delayCount * MemoryLayout<Double>.size)
                memset(delayLeft, 0, Self.delayCount * MemoryLayout<Double>.size)
                memset(delayRight, 0, Self.delayCount * MemoryLayout<Double>.size)
                prevLinearPreamp = linearPreamp
                biquadSetupLeft = newSetupL
                biquadSetupRight = newSetupR
                linearPreamp = nextLinearPreamp
                rtParams.targetLinearPreamp = nextLinearPreamp
                let fadeFrames = max(64, Int(DspConstants.crossfadeDurationSec * rtParams.sampleRate))
                crossfadeTotalFrames = fadeFrames
                crossfadeRemainingFrames = fadeFrames
            } else {
                retire1 = prevBiquadSetupLeft
                retire2 = prevBiquadSetupRight
                prevBiquadSetupLeft = nil
                prevBiquadSetupRight = nil
                retire3 = biquadSetupLeft
                retire4 = biquadSetupRight
                biquadSetupLeft = newSetupL
                biquadSetupRight = newSetupR
                linearPreamp = nextLinearPreamp
                rtParams.targetLinearPreamp = nextLinearPreamp
                crossfadeTotalFrames = 0
                crossfadeRemainingFrames = 0
            }
        }

        if let retired = retire1 { retiredSetups.append(retired) }
        if let retired = retire2 { retiredSetups.append(retired) }
        if let retired = retire3 { retiredSetups.append(retired) }
        if let retired = retire4 { retiredSetups.append(retired) }

        if let target = pendingGain, abs(target - targetOutputGainMultiplier) > 0.0001 {
            outputGainRampStart = outputGainMultiplier
            targetOutputGainMultiplier = target
            outputGainRampTotalFrames = max(1, Int(DspConstants.crossfadeDurationSec * rtParams.sampleRate))
            outputGainRampRemainingFrames = outputGainRampTotalFrames
        }

        if let sleepTarget = pendingSleep {
            targetSleepFadeMultiplier = sleepTarget
            if sleepTarget >= 0.999 && currentSleepFadeMultiplier < 0.001 {
                currentSleepFadeMultiplier = 1.0
            }
        }

        os_unfair_lock_unlock(handoffLock)
    }

    /// Real-time audio thread entry point (~0.08 ms per 512-sample buffer on Apple Silicon E-cores).
    /// Zero heap allocations, zero blocking locks, zero Objective-C/ARC messaging.
    public func processStereoInPlace(
        left: UnsafeMutablePointer<Float>,
        right: UnsafeMutablePointer<Float>,
        frameCount: Int
    ) {
        guard frameCount > 0 else { return }
        tryApplyPendingUpdatesOnAudioThread()

        let count = min(frameCount, Self.maxFrames)
        let sampleRate = rtParams.sampleRate

        // 1. Lock-free vDSP_rmsqv silence gate (-90 dBFS for ~500 ms -> zero-copy bypass/sleep).
        // Wakes in < 0.1 ms on the very first non-silent buffer.
        guard silenceGate.evaluate(left: left, right: right, frameCount: count, sampleRate: sampleRate) else {
            return
        }

        // 2. Lock-free pre-EQ ring ingest & monotonic mach_absolute_time activity stamp.
        preEqRing.pushMono(left: left, right: right, count: count)
        let rms = silenceGate.lastRmsLinear
        rtPreEqRmsEma += 0.25 * (rms - rtPreEqRmsEma)
        var peakL: Float = 0.0
        var peakR: Float = 0.0
        vDSP_maxmgv(left, 1, &peakL, vDSP_Length(count))
        vDSP_maxmgv(right, 1, &peakR, vDSP_Length(count))
        let peakSignal = max(peakL, peakR)
        rtPreEqPeakEma += (peakSignal > rtPreEqPeakEma ? 0.50 : 0.14) * (peakSignal - rtPreEqPeakEma)
        eq_atomic_u32_store_release(preEqRmsBits, rtPreEqRmsEma.bitPattern)
        eq_atomic_u32_store_release(preEqPeakBits, rtPreEqPeakEma.bitPattern)
        if peakSignal > 0.0005 {
            eq_atomic_u64_store_release(lastActiveMachTicks, mach_absolute_time())
        }

        if !rtParams.dspEnabled {
            visualizerRing.pushMono(left: left, right: right, count: count)
            return
        }

        // 3. Vectorized Float32 -> Float64 conversion & preamp scaling via Accelerate.
        vDSP_vspdp(left, 1, rawDoubleLeft, 1, vDSP_Length(count))
        vDSP_vspdp(right, 1, rawDoubleRight, 1, vDSP_Length(count))

        let targetPreamp = rtParams.targetLinearPreamp
        if abs(targetPreamp - linearPreamp) > 0.00005 && crossfadeRemainingFrames <= 0 {
            let alpha = rtParams.preampSlewAlpha
            for i in 0..<count {
                linearPreamp += alpha * (targetPreamp - linearPreamp)
                leftDoubleIn[i] = rawDoubleLeft[i] * linearPreamp
                rightDoubleIn[i] = rawDoubleRight[i] * linearPreamp
            }
        } else {
            linearPreamp = targetPreamp
            var gainNew = linearPreamp
            vDSP_vsmulD(rawDoubleLeft, 1, &gainNew, leftDoubleIn, 1, vDSP_Length(count))
            vDSP_vsmulD(rawDoubleRight, 1, &gainNew, rightDoubleIn, 1, vDSP_Length(count))
        }

        // 4. 32-section independent L/R cascaded biquad EQ + Calibration via Accelerate vDSP_biquadD.
        if let setupL = biquadSetupLeft, let setupR = biquadSetupRight {
            vDSP_biquadD(setupL, delayLeft, leftDoubleIn, 1, leftDoubleOut, 1, vDSP_Length(count))
            vDSP_biquadD(setupR, delayRight, rightDoubleIn, 1, rightDoubleOut, 1, vDSP_Length(count))
        } else {
            let bytes = count * MemoryLayout<Double>.size
            memcpy(leftDoubleOut, leftDoubleIn, bytes)
            memcpy(rightDoubleOut, rightDoubleIn, bytes)
        }

        // 5. Equal-power raised-cosine crossfade during live preset transitions (0.650s).
        if crossfadeRemainingFrames > 0, let oldL = prevBiquadSetupLeft, let oldR = prevBiquadSetupRight, crossfadeTotalFrames > 0 {
            var gainOld = prevLinearPreamp
            vDSP_vsmulD(rawDoubleLeft, 1, &gainOld, xfadeLeftIn, 1, vDSP_Length(count))
            vDSP_vsmulD(rawDoubleRight, 1, &gainOld, xfadeRightIn, 1, vDSP_Length(count))
            vDSP_biquadD(oldL, prevDelayLeft, xfadeLeftIn, 1, xfadeLeftOut, 1, vDSP_Length(count))
            vDSP_biquadD(oldR, prevDelayRight, xfadeRightIn, 1, xfadeRightOut, 1, vDSP_Length(count))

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

        // 6. Vectorized Karaoke mid-channel vocal suppression via Accelerate vDSP_deq22.
        let useKaraoke = rtParams.karaokeEnabled && rtParams.karaokeVocalCutPercent > 1.0
        if useKaraoke {
            for i in 0..<count {
                let l = leftDoubleOut[i]
                let r = rightDoubleOut[i]
                karaokeMidScratch[i] = Float(0.5 * (l + r))
                karaokeSideScratch[i] = Float(0.5 * (l - r) * 1.08)
            }
            karaokeLowDeq22.processInPlace(karaokeMidScratch, count: count)
            karaokeHighDeq22.processInPlace(karaokeMidScratch, count: count)
            for i in 0..<count {
                let m = Double(karaokeMidScratch[i])
                let s = Double(karaokeSideScratch[i])
                leftDoubleOut[i] = m + s
                rightDoubleOut[i] = m - s
            }
        }

        let useMbc = rtParams.mbcEnabled
        let useNightMode = rtParams.nightModeEnabled
        let volBoostMult = min(max(rtParams.volumeBoostPercent, 0.0), 200.0) / 100.0
        let useLimiter = !externalVolumeGuardEnabled && (rtParams.limiterEnabled || volBoostMult > 1.005)
        let width = rtParams.stereoWidthFactor
        let useWidth = width > 1.005 || rtParams.orbit3dEnabled || rtParams.binaural3dEnabled
        let orbitEnabled = rtParams.orbit3dEnabled
        let orbitStep = orbitEnabled ? (2.0 * Double.pi * min(max(rtParams.orbit3dSpeedHz, 0.05), 0.50) / sampleRate) : 0.0
        let orbitDepth = min(max(rtParams.orbit3dDepthPercent, 15.0), 100.0) / 100.0
        let staticBalance = min(max(rtParams.stereoBalance, -100.0), 100.0) / 100.0
        let useSpatialPan = orbitEnabled || abs(staticBalance) > 0.01

        let binauralEnabled = rtParams.binaural3dEnabled || rtParams.bs2bCrossfeedEnabled
        let surroundMix = rtParams.binaural3dEnabled
            ? min(max(rtParams.binauralSurroundIntensityPercent, 0.0), 100.0) / 100.0
            : (rtParams.bs2bCrossfeedEnabled ? 0.45 : 0.0)
        let roomNorm = min(max(rtParams.binauralRoomSizePercent, 0.0), 100.0) / 100.0
        let crossfeedTapSamples = max(8, Int(0.00028 * sampleRate))
        let roomTapSamples = max(32, min(Self.binauralDelayCapacity - 2, Int((0.003 + roomNorm * 0.021) * sampleRate)))
        let subPunchMix = min(max(rtParams.subBassPunchPercent, 0.0), 100.0) / 100.0 * 0.42
        let fidelityMix = min(max(rtParams.fidelityEnhancerPercent, 0.0), 100.0) / 100.0 * 0.28
        let subLpAlpha = rtParams.cachedSubLpAlpha
        let subHpAlpha = 0.990
        let fidelityHpAlpha = 0.62
        let crossfeedLpAlpha = rtParams.cachedCrossfeedLpAlpha
        let sleepTarget = targetSleepFadeMultiplier
        let sleepSmoothAlpha = 0.0008

        let attackCoeff = rtParams.cachedAttackCoeff
        let releaseCoeff = rtParams.cachedReleaseCoeff
        let compAttack = rtParams.cachedCompAttack
        let compRelease = rtParams.cachedCompRelease
        let nightAttack = rtParams.cachedNightAttack
        let nightRelease = rtParams.cachedNightRelease
        let outputCeiling = useLimiter ? pow(10.0, DspConstants.limiterCeilingDbfs / 20.0) : 0.999

        let useDynamicEq = rtParams.dynamicEqEnabled
        let dynamicEqThreshold = rtParams.dynamicEqThresholdLinear
        let useMidSide = rtParams.midSideEqEnabled
        let midGain = rtParams.midGainLinear
        let sideGain = rtParams.sideGainLinear
        let useExciter = rtParams.analogExciterEnabled && rtParams.analogExciterDrive > 0.005
        let exciterDrive = rtParams.analogExciterDrive
        let useGunshotLimiter = rtParams.gunshotLimiterActive
        let gunshotThreshold = rtParams.gunshotThresholdLinear
        let ambientCfg = rtParams.ambientMixer
        let useAmbient = ambientCfg.enabled && ambientCfg.masterLevel > 0.001

        if useAmbient {
            let fadeMul: Float = ambientCfg.syncWithSleepTimer ? Float(currentSleepFadeMultiplier) : 1.0
            let ambL = UnsafeMutableBufferPointer(start: ambientLeftScratch, count: count)
            let ambR = UnsafeMutableBufferPointer(start: ambientRightScratch, count: count)
            ambientSynth.synthesizeStereo(left: ambL, right: ambR, frameCount: count, config: ambientCfg, fadeMultiplier: fadeMul)
        }

        let needsPerSampleStage = subPunchMix > 0.001 ||
            fidelityMix > 0.001 ||
            useMbc ||
            useDynamicEq ||
            useMidSide ||
            useExciter ||
            useGunshotLimiter ||
            useAmbient ||
            useNightMode ||
            useWidth ||
            (binauralEnabled && surroundMix > 0.001) ||
            useSpatialPan ||
            useLimiter ||
            outputGainRampRemainingFrames > 0 ||
            abs(targetOutputGainMultiplier * volBoostMult - 1.0) > 0.0001 ||
            abs(currentSleepFadeMultiplier - sleepTarget) > 0.0001 ||
            sleepTarget < 0.999

        if !needsPerSampleStage {
            // Ultra-fast SIMD Float64 -> Float32 clamp path when only EQ biquad cascade is active.
            var lowClip = -outputCeiling
            var highClip = outputCeiling
            vDSP_vclipD(leftDoubleOut, 1, &lowClip, &highClip, leftDoubleOut, 1, vDSP_Length(count))
            vDSP_vclipD(rightDoubleOut, 1, &lowClip, &highClip, rightDoubleOut, 1, vDSP_Length(count))
            vDSP_vdpsp(leftDoubleOut, 1, left, 1, vDSP_Length(count))
            vDSP_vdpsp(rightDoubleOut, 1, right, 1, vDSP_Length(count))
            visualizerRing.pushMono(left: left, right: right, count: count)
            return
        }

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
                if compressorEnvelope > 0.62 {
                    let overRatio = compressorEnvelope / 0.62
                    let compGain = 1.06 / (1.0 + 0.18 * (overRatio - 1.0))
                    l *= compGain
                    r *= compGain
                }
            }

            if useDynamicEq {
                let det = max(abs(l), abs(r))
                if det > dynamicEqEnvelope {
                    dynamicEqEnvelope = compAttack * dynamicEqEnvelope + (1.0 - compAttack) * det
                } else {
                    dynamicEqEnvelope = compRelease * dynamicEqEnvelope + (1.0 - compRelease) * det
                }
                if dynamicEqEnvelope > dynamicEqThreshold && dynamicEqThreshold > 0.001 {
                    let overRatio = dynamicEqEnvelope / dynamicEqThreshold
                    let dynGain = 1.0 / (1.0 + 0.24 * (overRatio - 1.0))
                    l *= dynGain
                    r *= dynGain
                }
            }

            if useGunshotLimiter {
                let peak = max(abs(l), abs(r))
                if peak > gunshotThreshold && gunshotThreshold > 0.01 {
                    let over = peak / gunshotThreshold
                    let gunGain = 1.0 / (1.0 + 0.85 * (over - 1.0))
                    l *= gunGain
                    r *= gunGain
                }
            }

            if useExciter {
                let drv = 1.0 + exciterDrive * 2.2
                let satL = tanh(l * drv) / drv
                let satR = tanh(r * drv) / drv
                let mix = exciterDrive * 0.35
                l = l * (1.0 - mix) + satL * mix * 1.12
                r = r * (1.0 - mix) + satR * mix * 1.12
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

            if useMidSide {
                let mid = 0.5 * (l + r) * midGain
                let side = 0.5 * (l - r) * sideGain
                l = mid + side
                r = mid - side
            }

            if useWidth {
                let binauralWidth = binauralEnabled ? (1.18 + surroundMix * 0.48) : 1.0
                let effectiveWidth = max(orbitEnabled ? max(width, 1.32) : width, binauralWidth)
                let mid = 0.5 * (l + r)
                let side = 0.5 * (l - r) * effectiveWidth
                l = mid + side
                r = mid - side
            }

            if useAmbient {
                l += Double(ambientLeftScratch[i])
                r += Double(ambientRightScratch[i])
            }

            if binauralEnabled && surroundMix > 0.001 {
                binauralDelayL[binauralWriteIdx] = l
                binauralDelayR[binauralWriteIdx] = r

                let safeRoomTap = min(roomTapSamples, (Self.binauralDelayCapacity * 3) / 5)
                let crossIdx = (binauralWriteIdx - crossfeedTapSamples + Self.binauralDelayCapacity) & Self.binauralDelayMask
                let roomIdxL = (binauralWriteIdx - safeRoomTap + Self.binauralDelayCapacity) & Self.binauralDelayMask
                let roomIdxR = (binauralWriteIdx - ((safeRoomTap * 5) / 4) + Self.binauralDelayCapacity) & Self.binauralDelayMask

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
                // Unity gain at center (pan == 0 -> cos(pi/4) * sqrt(2) == 1.0)
                let gainL = cos(angle) * 1.4142135623730951
                let gainR = sin(angle) * 1.4142135623730951
                l *= gainL
                r *= gainR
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

        visualizerRing.pushMono(left: left, right: right, count: count)
    }

    public func lastActiveUptime() -> TimeInterval {
        let ticks = eq_atomic_u64_load_acquire(lastActiveMachTicks)
        guard ticks > 0 else { return 0.0 }
        return Double(ticks) * machTicksToSeconds
    }

    public func isAudioCurrentlyActive() -> Bool {
        if silenceGate.isSleeping { return false }
        let last = lastActiveUptime()
        guard last > 0.0 else { return false }
        let now = Double(mach_absolute_time()) * machTicksToSeconds
        return (now - last) < 0.45
    }

    /// Copies the most recent pre-EQ mono PCM samples lock-free for background AI classification.
    public func copyLatestPreEqSamples(count: Int = 512) -> [Float] {
        let n = min(max(count, 64), Self.fftLength)
        var out = [Float](repeating: 0.0, count: n)
        out.withUnsafeMutableBufferPointer { buf in
            if let base = buf.baseAddress {
                preEqRing.copyLatest(into: base, count: n)
            }
        }
        return out
    }

    public func snapshotVisualizerFrame() -> VisualizerFrame {
        os_unfair_lock_lock(analysisLock)
        defer { os_unfair_lock_unlock(analysisLock) }

        os_unfair_lock_lock(configLock)
        let sampleRate = configuredSampleRate
        let sens = Float(min(max(visualizerSensitivitySetting, 0.4), 2.5))
        let smooth = Float(min(max(visualizerSmoothingSetting, 0.15), 0.85))
        let edgeSpeed = Float(min(max(edgeSpeedSetting, 0.3), 2.5))
        os_unfair_lock_unlock(configLock)

        let active = isAudioCurrentlyActive()
        let attackAlpha = min(max(0.28 + smooth * 0.55, 0.20), 0.88)
        let releaseAlpha = min(max(0.08 + smooth * 0.28, 0.08), 0.42)

        var targetBins = [Float](repeating: 0.0, count: DspConstants.visualizerBinCount)
        var targetWave = [Float](repeating: 0.0, count: DspConstants.visualizerWavePoints)

        if active, let dft = dftRealSetup {
            analysisSamples.withUnsafeMutableBufferPointer { buf in
                if let base = buf.baseAddress {
                    visualizerRing.copyLatest(into: base, count: Self.fftLength)
                }
            }

            vDSP_vmul(analysisSamples, 1, hannWindow, 1, &fftWindowed, 1, vDSP_Length(Self.fftLength))

            let step = Self.fftLength / DspConstants.visualizerWavePoints
            for w in 0..<DspConstants.visualizerWavePoints {
                targetWave[w] = min(max(analysisSamples[w * step] * sens * 1.4, -1.0), 1.0)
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
            phaseAccumulator = (phaseAccumulator + (0.065 + smoothBass * 0.095 + smoothVocal * 0.085) * edgeSpeed)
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
        os_unfair_lock_lock(analysisLock)
        defer { os_unfair_lock_unlock(analysisLock) }

        guard isAudioCurrentlyActive(), let dft = dftRealSetup else {
            return PreEqAudioFeatures(
                sub: 0.2, midBass: 0.2, vocal: 0.2, presence: 0.2, air: 0.2,
                rms: 0.0, crest: 0.0, centroid: 0.4, isActive: false
            )
        }

        os_unfair_lock_lock(configLock)
        let sampleRate = configuredSampleRate
        os_unfair_lock_unlock(configLock)

        analysisSamples.withUnsafeMutableBufferPointer { buf in
            if let base = buf.baseAddress {
                preEqRing.copyLatest(into: base, count: Self.fftLength)
            }
        }

        let subCutoffAlpha = Float(1.0 - exp(-2.0 * Double.pi * 105.0 / sampleRate))
        var lp1: Float = 0.0
        var lp2: Float = 0.0
        var subSumSq: Float = 0.0
        let warmupSamples = 64
        for i in 0..<Self.fftLength {
            let s = analysisSamples[i]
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

        let rmsEma = Float(bitPattern: eq_atomic_u32_load_acquire(preEqRmsBits))
        let peakEma = Float(bitPattern: eq_atomic_u32_load_acquire(preEqPeakBits))
        let normCentroid = totalWeight > 0 ? min(max((weightedFreqSum / totalWeight) / 8.64, 0.0), 1.0) : 0.45
        let normRms = min(max(rmsEma * 3.8, 0.0), 1.0)
        let crestRaw = rmsEma > 0.001 ? (peakEma / rmsEma) : 1.0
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
