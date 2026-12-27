import Foundation
import Accelerate

// MARK: - v1.0.3 On-Device AI Adaptive EQ, Feature Extraction & Personalization (macOS)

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

/// Extracts real-PCM acoustic features using Accelerate vDSP.
public final class MacAudioFeatureExtractor: @unchecked Sendable {
    private var previousSpectrum: [Float] = []

    public init() {}

    public func extract(samples: [Float], sampleRate: Double = 48_000.0) -> MacAcousticFeatures {
        let count = samples.count
        guard count >= 64 else { return .silence }

        var meanSquare: Float = 0.0
        var maxAbs: Float = 0.0
        vDSP_measqv(samples, 1, &meanSquare, vDSP_Length(count))
        vDSP_maxmgv(samples, 1, &maxAbs, vDSP_Length(count))

        let rms = sqrt(Double(max(meanSquare, 1e-12)))
        let rmsDb = max(-90.0, 20.0 * log10(rms))
        let peakDb = max(-90.0, 20.0 * log10(Double(max(maxAbs, 1e-12))))
        let crestFactorDb = max(0.0, peakDb - rmsDb)

        // Zero-crossing rate
        var zeroCrossings = 0
        for i in 1..<count {
            if (samples[i - 1] >= 0 && samples[i] < 0) || (samples[i - 1] < 0 && samples[i] >= 0) {
                zeroCrossings += 1
            }
        }
        let zcr = Double(zeroCrossings) / Double(count - 1)

        // 1024-point (or power-of-2) magnitude spectrum for band energy ratios
        let fftSize = 512
        let half = fftSize / 2
        var magnitudes = [Float](repeating: 0.0, count: half)
        var windowed = [Float](repeating: 0.0, count: fftSize)
        var window = [Float](repeating: 0.0, count: fftSize)
        vDSP_hann_window(&window, vDSP_Length(fftSize), Int32(vDSP_HANN_NORM))

        let copyCount = min(count, fftSize)
        for i in 0..<copyCount {
            windowed[i] = samples[i] * window[i]
        }

        let log2n = vDSP_Length(log2(Double(fftSize)))
        guard let fftSetup = vDSP_create_fftsetup(log2n, FFTRadix(kFFTRadix2)) else {
            return .silence
        }
        defer { vDSP_destroy_fftsetup(fftSetup) }

        var realp = [Float](repeating: 0.0, count: half)
        var imagp = [Float](repeating: 0.0, count: half)
        realp.withUnsafeMutableBufferPointer { rBuf in
            imagp.withUnsafeMutableBufferPointer { iBuf in
                var split = DSPSplitComplex(realp: rBuf.baseAddress!, imagp: iBuf.baseAddress!)
                windowed.withUnsafeBytes { raw in
                    raw.bindMemory(to: DSPComplex.self).baseAddress.map { ptr in
                        vDSP_ctoz(ptr, 2, &split, 1, vDSP_Length(half))
                    }
                }
                vDSP_fft_zrip(fftSetup, &split, 1, log2n, FFTDirection(kFFTDirection_Forward))
                vDSP_zvmags(&split, 1, &magnitudes, 1, vDSP_Length(half))
            }
        }

        var totalEnergy: Double = 1e-12
        var weightedFreqSum: Double = 0.0
        var subBass = 0.0, bass = 0.0, lowMid = 0.0, vocalMid = 0.0, highMid = 0.0, brilliance = 0.0
        let binHz = sampleRate / Double(fftSize)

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
        if previousSpectrum.count == half {
            for i in 0..<half {
                let diff = Double(magnitudes[i] - previousSpectrum[i])
                if diff > 0 { flux += diff }
            }
            flux = flux / totalEnergy
        }
        previousSpectrum = magnitudes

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
}

/// On-device v1.0.3 AI Adaptive Classifier with 3.0s stability debounce.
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

        // Compute normalized logits across all 8 acoustic classes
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
