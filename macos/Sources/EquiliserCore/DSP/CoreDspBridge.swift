import Foundation
import CEquiliserCoreBridge

/// Feature-flagged Swift bridge to the shared C++20 64-bit SIMD `libequiliser_core` engine.
///
/// Defaults to `useCoreDspV2 = false` so the verified M4 Zero-Battery `AccelerateDspKernel`
/// remains the active fallback until `libequiliser_core.dylib` is explicitly enabled.
public final class CoreDspBridge {
    public struct TelemetrySnapshot: Sendable {
        public let inputRmsDbfs: Double
        public let outputRmsDbfs: Double
        public let outputTruePeakDbfs: Double
        public let momentaryLufs: Double
        public let shortTermLufs: Double
        public let integratedLufs: Double
        public let limiterGainReductionDb: Double
        public let resonanceAvgReductionDb: Double
        public let silenceGateActive: Bool
        public let latencySamples: Int32

        public init(
            inputRmsDbfs: Double,
            outputRmsDbfs: Double,
            outputTruePeakDbfs: Double,
            momentaryLufs: Double,
            shortTermLufs: Double,
            integratedLufs: Double,
            limiterGainReductionDb: Double,
            resonanceAvgReductionDb: Double,
            silenceGateActive: Bool,
            latencySamples: Int32
        ) {
            self.inputRmsDbfs = inputRmsDbfs
            self.outputRmsDbfs = outputRmsDbfs
            self.outputTruePeakDbfs = outputTruePeakDbfs
            self.momentaryLufs = momentaryLufs
            self.shortTermLufs = shortTermLufs
            self.integratedLufs = integratedLufs
            self.limiterGainReductionDb = limiterGainReductionDb
            self.resonanceAvgReductionDb = resonanceAvgReductionDb
            self.silenceGateActive = silenceGateActive
            self.latencySamples = latencySamples
        }
    }

    public var useCoreDspV2: Bool
    private var handle: OpaquePointer?

    public var isCoreLibraryLoaded: Bool {
        eq_core_bridge_is_loaded()
    }

    public var isActive: Bool {
        useCoreDspV2 && handle != nil
    }

    public var coreVersion: String {
        if let cStr = eq_core_bridge_version() {
            return String(cString: cStr)
        }
        return "fallback-accelerate"
    }

    public init(
        sampleRate: Double = 48_000.0,
        maxBlockSize: UInt32 = 512,
        useCoreDspV2: Bool = false,
        explicitDylibPath: String? = nil
    ) {
        self.useCoreDspV2 = useCoreDspV2
        let loaded: Bool
        if let path = explicitDylibPath {
            loaded = path.withCString { eq_core_bridge_load($0) }
        } else {
            loaded = eq_core_bridge_load(nil)
        }
        if loaded {
            self.handle = eq_core_bridge_create(sampleRate, maxBlockSize)
        } else {
            self.handle = nil
        }
    }

    deinit {
        if let h = handle {
            eq_core_bridge_destroy(h)
            handle = nil
        }
    }

    @discardableResult
    public func applyParameters(
        bypassed: Bool,
        preampDb: Double,
        autoPreamp: Bool,
        isoGainsDb: [Double],
        linearPhase: Bool = false,
        resonanceDepth: Double = 0.0,
        virtualBassAmount: Double = 0.0,
        excursionHpfHz: Double = 0.0,
        multibandEnabled: Bool = false,
        loudnessNormEnabled: Bool = false,
        targetLufs: Double = -14.0,
        limiterEnabled: Bool = true,
        limiterCeilingDbfs: Double = -0.5,
        autoLoudnessEnabled: Bool = false,
        listeningVolumePct: Double = 80.0,
        exciterMode: Int32 = 0,
        exciterDrive: Double = 0.0,
        exciterMix: Double = 0.0,
        bs2bEnabled: Bool = false,
        hrtfEnabled: Bool = false,
        hrtfAzimuthDeg: Double = 0.0,
        hrtfElevationDeg: Double = 0.0
    ) -> Bool {
        guard let h = handle else { return false }
        var gains10 = Array(repeating: 0.0, count: 10)
        for i in 0..<min(10, isoGainsDb.count) {
            gains10[i] = isoGainsDb[i]
        }
        let status = gains10.withUnsafeBufferPointer { buf in
            eq_core_bridge_apply_basic_params(
                h,
                bypassed,
                preampDb,
                autoPreamp,
                buf.baseAddress,
                linearPhase ? 1 : 0,
                resonanceDepth > 0.01,
                resonanceDepth,
                virtualBassAmount > 0.01,
                virtualBassAmount,
                excursionHpfHz >= 20.0,
                max(20.0, excursionHpfHz),
                multibandEnabled,
                loudnessNormEnabled,
                targetLufs,
                limiterEnabled,
                limiterCeilingDbfs,
                autoLoudnessEnabled,
                listeningVolumePct,
                exciterMode,
                exciterDrive,
                exciterMix,
                bs2bEnabled,
                hrtfEnabled,
                hrtfAzimuthDeg,
                hrtfElevationDeg
            )
        }
        return status == 0
    }

    @discardableResult
    public func applyStudioFx(
        dynamicEqEnabled: Bool,
        dynamicEqThresholdDb: Double = -18.0,
        midSideEnabled: Bool,
        midGainDb: Double = 0.0,
        sideGainDb: Double = 0.0,
        stereoWidth: Double = 1.0,
        monoBassCutoffHz: Double = 0.0,
        convolverEnabled: Bool,
        convolverWet: Double = 0.45,
        convolverGainDb: Double = 0.0
    ) -> Bool {
        guard let h = handle else { return false }
        return eq_core_bridge_apply_studio_fx(
            h,
            dynamicEqEnabled,
            dynamicEqThresholdDb,
            midSideEnabled,
            midGainDb,
            sideGainDb,
            stereoWidth,
            monoBassCutoffHz,
            convolverEnabled,
            convolverWet,
            convolverGainDb
        ) == 0
    }

    @discardableResult
    public func loadImpulseResponsePcm(left: [Float], right: [Float]) -> Bool {
        guard let h = handle else { return false }
        let count = min(left.count, right.count)
        guard count > 0 else { return false }
        return left.withUnsafeBufferPointer { lBuf in
            right.withUnsafeBufferPointer { rBuf in
                guard let lPtr = lBuf.baseAddress, let rPtr = rBuf.baseAddress else { return false }
                return eq_core_bridge_load_ir_pcm(h, lPtr, rPtr, UInt32(count)) == 0
            }
        }
    }

    @discardableResult
    public func loadHrtfImpulseResponse(left: [Float], right: [Float]) -> Bool {
        guard let h = handle else { return false }
        let count = min(left.count, right.count)
        guard count > 0 else { return false }
        return left.withUnsafeBufferPointer { lBuf in
            right.withUnsafeBufferPointer { rBuf in
                guard let lPtr = lBuf.baseAddress, let rPtr = rBuf.baseAddress else { return false }
                return eq_core_bridge_load_hrtf_ir(h, lPtr, rPtr, UInt32(count)) == 0
            }
        }
    }

    /// Real-time safe planar stereo float32 processing. Returns `false` if disabled or not loaded,
    /// allowing the caller to fall back cleanly to `AccelerateDspKernel`.
    @discardableResult
    public func processPlanar(
        left: UnsafeMutablePointer<Float>,
        right: UnsafeMutablePointer<Float>,
        frameCount: UInt32
    ) -> Bool {
        guard isActive, let h = handle else { return false }
        return eq_core_bridge_process_planar_f32(h, left, right, frameCount) == 0
    }

    public func readTelemetry() -> TelemetrySnapshot {
        guard let h = handle else {
            return TelemetrySnapshot(
                inputRmsDbfs: -120.0,
                outputRmsDbfs: -120.0,
                outputTruePeakDbfs: -120.0,
                momentaryLufs: -70.0,
                shortTermLufs: -70.0,
                integratedLufs: -70.0,
                limiterGainReductionDb: 0.0,
                resonanceAvgReductionDb: 0.0,
                silenceGateActive: false,
                latencySamples: 0
            )
        }
        var raw = EqCoreBridgeTelemetry()
        let ok = eq_core_bridge_get_telemetry(h, &raw) == 0
        guard ok else {
            return TelemetrySnapshot(
                inputRmsDbfs: -120.0,
                outputRmsDbfs: -120.0,
                outputTruePeakDbfs: -120.0,
                momentaryLufs: -70.0,
                shortTermLufs: -70.0,
                integratedLufs: -70.0,
                limiterGainReductionDb: 0.0,
                resonanceAvgReductionDb: 0.0,
                silenceGateActive: false,
                latencySamples: 0
            )
        }
        return TelemetrySnapshot(
            inputRmsDbfs: raw.input_rms_dbfs,
            outputRmsDbfs: raw.output_rms_dbfs,
            outputTruePeakDbfs: raw.output_true_peak_dbfs,
            momentaryLufs: raw.momentary_lufs,
            shortTermLufs: raw.short_term_lufs,
            integratedLufs: raw.integrated_lufs,
            limiterGainReductionDb: raw.limiter_gain_reduction_db,
            resonanceAvgReductionDb: raw.resonance_avg_reduction_db,
            silenceGateActive: raw.silence_gate_active != 0,
            latencySamples: raw.latency_samples
        )
    }

    public func reset() {
        if let h = handle {
            eq_core_bridge_reset(h)
        }
    }
}
