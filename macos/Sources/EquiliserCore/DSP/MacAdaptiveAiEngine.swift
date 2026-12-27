import Accelerate
import Foundation
import os

// MARK: - On-Device AI Adaptive EQ, Feature Extraction & E-Core Background Throttling (macOS)

public enum MacAudioContentClass: String, Codable, CaseIterable, Identifiable, Sendable {
    case musicEdmBass = "music_edm_bass"
    case vocalsBollywood = "vocals_bollywood"
    case rockMetal = "rock_metal"
    case classicalAcoustic = "classical_acoustic"
    case podcastSpeech = "podcast_speech"
    case gamingSpatial = "gaming_spatial"
    case movieCinema = "movie_cinema"
    case voiceCallVoip = "voice_call_voip"

    public var id: String { rawValue }

    public var displayName: String {
        switch self {
        case .musicEdmBass: return "EDM / Sub-Bass"
        case .vocalsBollywood: return "Bollywood / Vocals"
        case .rockMetal: return "Rock / Metal"
        case .classicalAcoustic: return "Classical / Acoustic"
        case .podcastSpeech: return "Podcast / Speech"
        case .gamingSpatial: return "Gaming / Spatial"
        case .movieCinema: return "Movie / Cinema"
        case .voiceCallVoip: return "Voice Call / VoIP"
        }
    }

    public var recommendedPresetId: String {
        switch self {
        case .musicEdmBass: return "sub_bass_cannon_808"
        case .vocalsBollywood: return "bollywood_hindi_vocals"
        case .rockMetal: return "rock_metal_clarity"
        case .classicalAcoustic: return "acoustic_classical"
        case .podcastSpeech: return "podcast_audiobook"
        case .gamingSpatial: return "gaming_fps_footsteps"
        case .movieCinema: return "cinema_theater_3d"
        case .voiceCallVoip: return "auto_call_clarity"
        }
    }
}

/// Extracted acoustic feature vector from live CoreAudio PCM frames.
public struct MacAcousticFeatures: Equatable, Sendable {
    public let rmsDb: Double
    public let peakDb: Double
    public let crestFactorDb: Double
    public let subBassRatio: Double
    public let bassRatio: Double
    public let lowMidRatio: Double
    public let vocalMidRatio: Double
    public let highMidRatio: Double
    public let brillianceRatio: Double
    public let spectralCentroidHz: Double
    public let spectralFlux: Double
    public let zeroCrossingRate: Double

    public init(
        rmsDb: Double,
        peakDb: Double,
        crestFactorDb: Double,
        subBassRatio: Double,
        bassRatio: Double,
        lowMidRatio: Double,
        vocalMidRatio: Double,
        highMidRatio: Double,
        brillianceRatio: Double,
        spectralCentroidHz: Double,
        spectralFlux: Double,
        zeroCrossingRate: Double
    ) {
        self.rmsDb = rmsDb
        self.peakDb = peakDb
        self.crestFactorDb = crestFactorDb
        self.subBassRatio = subBassRatio
        self.bassRatio = bassRatio
        self.lowMidRatio = lowMidRatio
        self.vocalMidRatio = vocalMidRatio
        self.highMidRatio = highMidRatio
        self.brillianceRatio = brillianceRatio
        self.spectralCentroidHz = spectralCentroidHz
        self.spectralFlux = spectralFlux
        self.zeroCrossingRate = zeroCrossingRate
    }

    public static let silence = MacAcousticFeatures(
        rmsDb: -90.0,
        peakDb: -90.0,
        crestFactorDb: 0.0,
        subBassRatio: 0.0,
        bassRatio: 0.0,
        lowMidRatio: 0.0,
        vocalMidRatio: 0.0,
        highMidRatio: 0.0,
        brillianceRatio: 0.0,
        spectralCentroidHz: 0.0,
        spectralFlux: 0.0,
        zeroCrossingRate: 0.0
    )
}

/// Extracts real-PCM acoustic features using Accelerate vDSP with pre-allocated FFT setup & buffers.
public final class MacAudioFeatureExtractor: @unchecked Sendable {
    private static let fftSize = 512
    private static let halfSize = fftSize / 2
    private static let log2n = vDSP_Length(9)

    private let fftSetup: FFTSetup?
    private var hannWindow = [Float](repeating: 0.0, count: fftSize)
    private var windowed = [Float](repeating: 0.0, count: fftSize)
    private var realp = [Float](repeating: 0.0, count: halfSize)
    private var imagp = [Float](repeating: 0.0, count: halfSize)
    private var magnitudes = [Float](repeating: 0.0, count: halfSize)
    private var previousSpectrum = [Float](repeating: 0.0, count: halfSize)
    private var hasPreviousSpectrum = false

    public init() {
        self.fftSetup = vDSP_create_fftsetup(Self.log2n, FFTRadix(kFFTRadix2))
        vDSP_hann_window(&hannWindow, vDSP_Length(Self.fftSize), Int32(vDSP_HANN_NORM))
    }

    deinit {
        if let setup = fftSetup {
            vDSP_destroy_fftsetup(setup)
        }
    }

    public func extract(samples: [Float], sampleRate: Double = 48_000.0) -> MacAcousticFeatures {
        let count = samples.count
        guard count >= 64, let setup = fftSetup else { return .silence }

        var meanSquare: Float = 0.0
        var maxAbs: Float = 0.0
        vDSP_measqv(samples, 1, &meanSquare, vDSP_Length(count))
        vDSP_maxmgv(samples, 1, &maxAbs, vDSP_Length(count))

        let rms = sqrt(Double(max(meanSquare, 1e-12)))
        let rmsDb = max(-90.0, 20.0 * log10(rms))
        let peakDb = max(-90.0, 20.0 * log10(Double(max(maxAbs, 1e-12))))
        let crestFactorDb = max(0.0, peakDb - rmsDb)

        var zeroCrossings = 0
        for i in 1..<count {
            if (samples[i - 1] >= 0 && samples[i] < 0) || (samples[i - 1] < 0 && samples[i] >= 0) {
                zeroCrossings += 1
            }
        }
        let zcr = Double(zeroCrossings) / Double(count - 1)

        let copyCount = min(count, Self.fftSize)
        for i in 0..<copyCount {
            windowed[i] = samples[i] * hannWindow[i]
        }
        if copyCount < Self.fftSize {
            for i in copyCount..<Self.fftSize {
                windowed[i] = 0.0
            }
        }

        let half = Self.halfSize
        realp.withUnsafeMutableBufferPointer { rBuf in
            imagp.withUnsafeMutableBufferPointer { iBuf in
                var split = DSPSplitComplex(realp: rBuf.baseAddress!, imagp: iBuf.baseAddress!)
                windowed.withUnsafeBytes { raw in
                    if let ptr = raw.bindMemory(to: DSPComplex.self).baseAddress {
                        vDSP_ctoz(ptr, 2, &split, 1, vDSP_Length(half))
                    }
                }
                vDSP_fft_zrip(setup, &split, 1, Self.log2n, FFTDirection(kFFTDirection_Forward))
                vDSP_zvmags(&split, 1, &magnitudes, 1, vDSP_Length(half))
            }
        }

        var totalEnergy: Double = 1e-12
        var weightedFreqSum: Double = 0.0
        var subBass = 0.0, bass = 0.0, lowMid = 0.0, vocalMid = 0.0, highMid = 0.0, brilliance = 0.0
        let binHz = sampleRate / Double(Self.fftSize)

        for i in 1..<half {
            let e = Double(magnitudes[i])
            let freq = Double(i) * binHz
            totalEnergy += e
            weightedFreqSum += e * freq
            if freq < 65.0 { subBass += e }
            else if freq < 200.0 { bass += e }
            else if freq < 500.0 { lowMid += e }
            else if freq < 2_500.0 { vocalMid += e }
            else if freq < 6_000.0 { highMid += e }
            else { brilliance += e }
        }

        var flux = 0.0
        if hasPreviousSpectrum {
            for i in 0..<half {
                let diff = Double(magnitudes[i] - previousSpectrum[i])
                if diff > 0 { flux += diff }
            }
            flux = flux / totalEnergy
        }
        for i in 0..<half {
            previousSpectrum[i] = magnitudes[i]
        }
        hasPreviousSpectrum = true

        return MacAcousticFeatures(
            rmsDb: rmsDb,
            peakDb: peakDb,
            crestFactorDb: crestFactorDb,
            subBassRatio: subBass / totalEnergy,
            bassRatio: bass / totalEnergy,
            lowMidRatio: lowMid / totalEnergy,
            vocalMidRatio: vocalMid / totalEnergy,
            highMidRatio: highMid / totalEnergy,
            brillianceRatio: brilliance / totalEnergy,
            spectralCentroidHz: weightedFreqSum / totalEnergy,
            spectralFlux: min(max(flux, 0.0), 4.0),
            zeroCrossingRate: zcr
        )
    }
}

public struct MacAiClassificationResult: Equatable, Sendable {
    public let contentClass: MacAudioContentClass
    public let confidence: Double
    public let recommendedPresetId: String
    public let shouldSwitchPreset: Bool

    public init(
        contentClass: MacAudioContentClass,
        confidence: Double,
        recommendedPresetId: String,
        shouldSwitchPreset: Bool
    ) {
        self.contentClass = contentClass
        self.confidence = confidence
        self.recommendedPresetId = recommendedPresetId
        self.shouldSwitchPreset = shouldSwitchPreset
    }
}

/// On-device AI Adaptive Classifier with 3.0s stability debounce.
public final class MacAiAudioClassifier: @unchecked Sendable {
    public static let stabilityDebounceSeconds: TimeInterval = 3.0
    public static let confidenceThreshold: Double = 0.68

    private var candidateClass: MacAudioContentClass?
    private var candidateStartTime: TimeInterval = 0.0
    private var committedClass: MacAudioContentClass = .vocalsBollywood

    public init() {}

    public func classify(
        features: MacAcousticFeatures,
        isVoiceCallActive: Bool = false,
        timestamp: TimeInterval = Date().timeIntervalSinceReferenceDate
    ) -> MacAiClassificationResult {
        if isVoiceCallActive {
            committedClass = .voiceCallVoip
            return MacAiClassificationResult(
                contentClass: .voiceCallVoip,
                confidence: 0.99,
                recommendedPresetId: MacAudioContentClass.voiceCallVoip.recommendedPresetId,
                shouldSwitchPreset: true
            )
        }

        guard features.rmsDb > -60.0 else {
            return MacAiClassificationResult(
                contentClass: committedClass,
                confidence: 0.0,
                recommendedPresetId: committedClass.recommendedPresetId,
                shouldSwitchPreset: false
            )
        }

        var logits: [MacAudioContentClass: Double] = [
            .musicEdmBass: (features.subBassRatio * 4.2 + features.bassRatio * 3.1 + features.spectralFlux * 0.9) - max(0, features.crestFactorDb - 14.0) * 0.08,
            .vocalsBollywood: features.vocalMidRatio * 3.6 + features.bassRatio * 1.1 + features.brillianceRatio * 0.8,
            .rockMetal: features.highMidRatio * 3.2 + features.bassRatio * 1.8 + features.spectralFlux * 1.3 + (1.0 - min(1.0, features.crestFactorDb / 18.0)) * 0.9,
            .classicalAcoustic: max(0.0, features.crestFactorDb - 9.0) * 0.22 + features.lowMidRatio * 2.4 + features.brillianceRatio * 1.4,
            .podcastSpeech: features.vocalMidRatio * 4.4 + (1.0 - min(1.0, features.subBassRatio * 5.0)) * 0.9 + (features.zeroCrossingRate < 0.14 ? 0.45 : 0.0),
            .gamingSpatial: features.spectralFlux * 1.6 + features.brillianceRatio * 2.6 + features.highMidRatio * 1.9,
            .movieCinema: features.subBassRatio * 2.9 + max(0.0, features.crestFactorDb - 10.0) * 0.2 + features.vocalMidRatio * 1.5,
            .voiceCallVoip: features.vocalMidRatio * 3.1 - (features.subBassRatio + features.brillianceRatio) * 1.8
        ]

        let maxLogit = logits.values.max() ?? 0.0
        var expSum = 0.0
        for (k, v) in logits {
            let e = exp((v - maxLogit) * 1.35)
            logits[k] = e
            expSum += e
        }

        let best = logits.max(by: { $0.value < $1.value })
        let topClass = best?.key ?? .vocalsBollywood
        let confidence = (best?.value ?? 0.0) / max(expSum, 1e-9)

        var shouldSwitch = false
        if confidence >= Self.confidenceThreshold && topClass != committedClass {
            if candidateClass == topClass {
                if (timestamp - candidateStartTime) >= Self.stabilityDebounceSeconds {
                    committedClass = topClass
                    shouldSwitch = true
                    candidateClass = nil
                }
            } else {
                candidateClass = topClass
                candidateStartTime = timestamp
            }
        } else {
            candidateClass = nil
        }

        return MacAiClassificationResult(
            contentClass: committedClass,
            confidence: confidence,
            recommendedPresetId: committedClass.recommendedPresetId,
            shouldSwitchPreset: shouldSwitch
        )
    }

    public func reset() {
        candidateClass = nil
        candidateStartTime = 0.0
    }
}

/// Throttles on-device AI inference onto Apple Silicon Efficiency cores (`QOS_CLASS_BACKGROUND`)
/// and executes ONLY when active audio is playing and the stream/track signature changes.
public final class MacBackgroundAiCoordinator: @unchecked Sendable {
    public let backgroundQueue: DispatchQueue
    private let extractor = MacAudioFeatureExtractor()
    private let classifier = MacAiAudioClassifier()
    private let stateLock: UnsafeMutablePointer<os_unfair_lock>

    private var lastStreamSignature: String = ""
    private var lastInferenceTimestamp: TimeInterval = 0.0
    public private(set) var executedInferenceCount: Int = 0

    public init() {
        // Explicit QOS_CLASS_BACKGROUND dispatch queue so macOS schedules AI inference on E-cores.
        self.backgroundQueue = DispatchQueue(
            label: "com.equiliser.dsp.mac.ai.background",
            qos: DispatchQoS(
                qosClass: DispatchQoS.QoSClass(rawValue: QOS_CLASS_BACKGROUND) ?? .background,
                relativePriority: 0
            )
        )
        self.stateLock = UnsafeMutablePointer<os_unfair_lock>.allocate(capacity: 1)
        self.stateLock.initialize(to: os_unfair_lock())
    }

    deinit {
        stateLock.deallocate()
    }

    public func reset() {
        os_unfair_lock_lock(stateLock)
        lastStreamSignature = ""
        lastInferenceTimestamp = 0.0
        classifier.reset()
        os_unfair_lock_unlock(stateLock)
    }

    /// Determines synchronously whether a new background inference pass should be dispatched.
    /// Returns `false` whenever audio is silent/idle or the active stream/track has not changed.
    public func shouldRunInference(
        streamSignature: String,
        isAudioActive: Bool,
        force: Bool = false
    ) -> Bool {
        guard isAudioActive else { return false }
        os_unfair_lock_lock(stateLock)
        defer { os_unfair_lock_unlock(stateLock) }
        if force { return true }
        return !streamSignature.isEmpty && streamSignature != lastStreamSignature
    }

    /// Dispatches AI classification strictly on `QOS_CLASS_BACKGROUND` only when an active
    /// stream or track change occurs. Never runs during silence.
    @discardableResult
    public func evaluateOnStreamChange(
        streamSignature: String,
        isAudioActive: Bool,
        isVoiceCallActive: Bool = false,
        sampleRate: Double = 48_000.0,
        force: Bool = false,
        timestamp: TimeInterval = Date().timeIntervalSinceReferenceDate,
        sampleProvider: @escaping @Sendable () -> [Float],
        completion: @escaping @Sendable (MacAiClassificationResult) -> Void
    ) -> Bool {
        guard shouldRunInference(streamSignature: streamSignature, isAudioActive: isAudioActive, force: force) else {
            return false
        }

        os_unfair_lock_lock(stateLock)
        lastStreamSignature = streamSignature
        lastInferenceTimestamp = timestamp
        os_unfair_lock_unlock(stateLock)

        backgroundQueue.async { [weak self] in
            guard let self = self else { return }
            let samples = sampleProvider()
            let features = self.extractor.extract(samples: samples, sampleRate: sampleRate)
            let result = self.classifier.classify(
                features: features,
                isVoiceCallActive: isVoiceCallActive,
                timestamp: timestamp
            )
            os_unfair_lock_lock(self.stateLock)
            self.executedInferenceCount += 1
            os_unfair_lock_unlock(self.stateLock)
            completion(result)
        }
        return true
    }
}

/// Persists on-device user EQ preference offsets per detected AI content class.
public final class MacAdaptivePersonalizationEngine: @unchecked Sendable {
    private static let storageKey = "equiliser_mac_ai_personalization_v103"
    private var learnedOffsets: [String: [Double]] = [:]

    public init() {
        load()
    }

    public func recordAdjustment(for contentClass: MacAudioContentClass, deltasDb: [Double]) {
        guard deltasDb.count == 10 else { return }
        let existing = learnedOffsets[contentClass.rawValue] ?? Array(repeating: 0.0, count: 10)
        let alpha = 0.18
        let updated = zip(existing, deltasDb).map { prev, delta in
            min(max(prev * (1.0 - alpha) + delta * alpha, -4.5), 4.5)
        }
        learnedOffsets[contentClass.rawValue] = updated
        save()
    }

    public func offsetCurve(for contentClass: MacAudioContentClass) -> [Double] {
        return learnedOffsets[contentClass.rawValue] ?? Array(repeating: 0.0, count: 10)
    }

    public func resetAll() {
        learnedOffsets.removeAll()
        UserDefaults.standard.removeObject(forKey: Self.storageKey)
    }

    private func load() {
        guard let data = UserDefaults.standard.data(forKey: Self.storageKey),
              let decoded = try? JSONDecoder().decode([String: [Double]].self, from: data) else {
            return
        }
        learnedOffsets = decoded
    }

    private func save() {
        if let data = try? JSONEncoder().encode(learnedOffsets) {
            UserDefaults.standard.set(data, forKey: Self.storageKey)
        }
    }
}

/// Smoothly blends base preset EQ curve with AI personalization offsets and headroom safety.
public enum MacAdaptiveCurveBlender {
    public static let maxBandGainDb: Double = 12.0
    public static let limiterCeilingDbfs: Double = -0.5

    public static func blend(
        baseGainsDb: [Double],
        learnedOffsetDb: [Double],
        strength: Double = 0.65
    ) -> [Double] {
        let clampedStrength = min(max(strength, 0.0), 1.0)
        return zip(baseGainsDb, learnedOffsetDb).map { base, offset in
            min(max(base + offset * clampedStrength, -maxBandGainDb), maxBandGainDb)
        }
    }

    public static func computeUnityPreampDb(for gainsDb: [Double]) -> Double {
        let maxBoost = gainsDb.max() ?? 0.0
        guard maxBoost > 0.0 else { return 0.0 }
        return max(-12.0, -(maxBoost + abs(limiterCeilingDbfs) * 0.5))
    }
}
