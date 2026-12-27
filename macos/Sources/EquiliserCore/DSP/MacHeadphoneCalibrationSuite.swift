import Foundation
import os

// MARK: - 1. Target Curve Morphing Engine (Sonarworks / AutoEq Pro Style)

public enum MacTargetCurveAnchor: String, CaseIterable, Identifiable, Codable, Sendable {
    case harman2019 = "HARMAN_2019"
    case iefNeutral = "IEF_NEUTRAL"
    case diffuseField = "DIFFUSE_FIELD"
    case bk5128 = "BK_5128"

    public var id: String { rawValue }

    public var displayName: String {
        switch self {
        case .harman2019: return "Harman 2019"
        case .iefNeutral: return "IEF Neutral"
        case .diffuseField: return "Diffuse Field"
        case .bk5128: return "B&K 5128"
        }
    }

    /// Unified cross-platform IEF-Neutral reference offsets across ISO 10 bands (31.25..16000 Hz).
    public var iso10OffsetsDb: [Double] {
        switch self {
        case .harman2019:
            return [3.8, 3.2, 1.4, -0.4, -0.2, 0.2, 1.4, 2.2, 1.0, 0.4]
        case .iefNeutral:
            return [0.0, 0.0, 0.0, 0.0, 0.0, 0.0, 0.0, 0.0, -0.4, -0.8]
        case .diffuseField:
            return [-1.6, -1.2, -0.6, 0.0, 0.4, 1.0, 2.2, 2.8, 1.6, 0.8]
        case .bk5128:
            return [2.2, 1.8, 0.6, -0.2, 0.0, 0.4, 0.8, 1.2, 1.6, 2.2]
        }
    }
}

public struct MacTargetCurveMorphState: Equatable, Codable, Sendable {
    public var enabled: Bool
    public var primaryAnchor: MacTargetCurveAnchor
    public var secondaryAnchor: MacTargetCurveAnchor
    public var morphAmount: Double
    /// Optional 4-anchor linear chain position (0.00 Harman -> 0.33 IEF Neutral -> 0.66 Diffuse Field -> 1.00 B&K 5128).
    /// When set, takes precedence over primaryAnchor/secondaryAnchor/morphAmount.
    public var morphPosition: Double?
    public var tiltDbPerOct: Double
    public var bassShelfDb: Double

    public init(
        enabled: Bool = false,
        primaryAnchor: MacTargetCurveAnchor = .harman2019,
        secondaryAnchor: MacTargetCurveAnchor = .iefNeutral,
        morphAmount: Double = 0.0,
        morphPosition: Double? = nil,
        tiltDbPerOct: Double = 0.0,
        bassShelfDb: Double = 0.0
    ) {
        self.enabled = enabled
        self.primaryAnchor = primaryAnchor
        self.secondaryAnchor = secondaryAnchor
        self.morphAmount = min(max(morphAmount, 0.0), 1.0)
        self.morphPosition = morphPosition.map { min(max($0, 0.0), 1.0) }
        self.tiltDbPerOct = min(max(tiltDbPerOct, -2.0), 2.0)
        self.bassShelfDb = min(max(bassShelfDb, -6.0), 9.0)
    }

    public var isAudiblyActive: Bool {
        guard enabled else { return false }
        if morphPosition != nil { return true }
        return primaryAnchor != .iefNeutral
            || secondaryAnchor != .iefNeutral
            || abs(tiltDbPerOct) > 0.02
            || abs(bassShelfDb) > 0.05
    }
}

public struct MacTargetCurveMorphResult: Equatable, Sendable {
    public let bandOffsetsDb: [Double]
    public let unityPreampTrimDb: Double
    public let peakBoostDb: Double

    public init(bandOffsetsDb: [Double], unityPreampTrimDb: Double, peakBoostDb: Double) {
        self.bandOffsetsDb = bandOffsetsDb
        self.unityPreampTrimDb = unityPreampTrimDb
        self.peakBoostDb = peakBoostDb
    }
}

public enum MacTargetCurveMorphEngine {
    public static let isoFrequenciesHz: [Double] = [
        31.25, 62.5, 125.0, 250.0, 500.0, 1000.0, 2000.0, 4000.0, 8000.0, 16000.0
    ]

    private static let anchorChain: [MacTargetCurveAnchor] = [
        .harman2019, .iefNeutral, .diffuseField, .bk5128
    ]

    public static func computeOffsets(state: MacTargetCurveMorphState) -> MacTargetCurveMorphResult {
        if !state.enabled {
            return MacTargetCurveMorphResult(
                bandOffsetsDb: Array(repeating: 0.0, count: 10),
                unityPreampTrimDb: 0.0,
                peakBoostDb: 0.0
            )
        }
        let a: [Double]
        let b: [Double]
        let frac: Double
        if let pos = state.morphPosition {
            let scaled = min(max(pos, 0.0), 1.0) * 3.0
            let idx = min(2, Int(scaled))
            frac = scaled - Double(idx)
            a = anchorChain[idx].iso10OffsetsDb
            b = anchorChain[idx + 1].iso10OffsetsDb
        } else {
            frac = min(max(state.morphAmount, 0.0), 1.0)
            a = state.primaryAnchor.iso10OffsetsDb
            b = state.secondaryAnchor.iso10OffsetsDb
        }

        let tilt = min(max(state.tiltDbPerOct, -2.0), 2.0)
        let shelf = min(max(state.bassShelfDb, -6.0), 9.0)

        var offsets = [Double](repeating: 0.0, count: 10)
        for i in 0..<10 {
            let f = isoFrequenciesHz[i]
            let morphed = a[i] + (b[i] - a[i]) * frac
            let octaves = log2(max(f, 20.0) / 1000.0)
            let tiltDb = tilt * octaves
            let shelfWeight = 1.0 / (1.0 + pow(f / 105.0, 2.2))
            let shelfDb = shelf * shelfWeight
            let raw = min(max(morphed + tiltDb + shelfDb, -12.0), 12.0)
            offsets[i] = (raw * 100.0).rounded() / 100.0
        }
        let peakBoost = ((max(0.0, offsets.max() ?? 0.0)) * 100.0).rounded() / 100.0
        let midAvg = (offsets[4] + offsets[5] + offsets[6]) / 3.0
        let rawTrim = min(0.0, max(-9.0, -max(peakBoost * 0.55, midAvg)))
        let unityTrim = (rawTrim * 100.0).rounded() / 100.0
        return MacTargetCurveMorphResult(
            bandOffsetsDb: offsets,
            unityPreampTrimDb: unityTrim,
            peakBoostDb: peakBoost
        )
    }

    public static func evaluateAtHz(_ freqHz: Double, state: MacTargetCurveMorphState) -> Double {
        if !state.enabled { return 0.0 }
        let res = computeOffsets(state: state)
        let f = min(max(freqHz, 20.0), 20000.0)
        if f <= isoFrequenciesHz[0] { return res.bandOffsetsDb[0] }
        if f >= isoFrequenciesHz[9] { return res.bandOffsetsDb[9] }
        let logF = log2(f)
        for i in 0..<9 {
            let f0 = isoFrequenciesHz[i]
            let f1 = isoFrequenciesHz[i + 1]
            if f >= f0 && f <= f1 {
                let frac = (logF - log2(f0)) / (log2(f1) - log2(f0))
                return res.bandOffsetsDb[i] + (res.bandOffsetsDb[i + 1] - res.bandOffsetsDb[i]) * frac
            }
        }
        return 0.0
    }
}

// MARK: - 2. Reference Track "Auto-Master" Match EQ (10-Second LTAS Capture + Apply)

public struct MacReferenceMatchEqResult: Equatable, Sendable {
    public let referenceBandDb: [Double]
    public let targetBandDb: [Double]
    public let correctionBandDb: [Double]
    public let capturedSeconds: Double
    public let frameCount: Int

    public init(
        referenceBandDb: [Double],
        targetBandDb: [Double],
        correctionBandDb: [Double],
        capturedSeconds: Double,
        frameCount: Int
    ) {
        self.referenceBandDb = referenceBandDb
        self.targetBandDb = targetBandDb
        self.correctionBandDb = correctionBandDb
        self.capturedSeconds = capturedSeconds
        self.frameCount = frameCount
    }
}

public final class MacReferenceMatchEqEngine: @unchecked Sendable {
    public static let captureDurationSec: Double = 10.0

    private let stateLock: UnsafeMutablePointer<os_unfair_lock>
    private var energySum = [Double](repeating: 0.0, count: 10)
    private var frameCount: Int = 0
    private var elapsedSec: Double = 0.0

    public init() {
        self.stateLock = UnsafeMutablePointer<os_unfair_lock>.allocate(capacity: 1)
        self.stateLock.initialize(to: os_unfair_lock())
    }

    deinit {
        stateLock.deallocate()
    }

    public var capturedSeconds: Double {
        os_unfair_lock_lock(stateLock)
        defer { os_unfair_lock_unlock(stateLock) }
        return elapsedSec
    }

    public var progress: Double {
        min(max(capturedSeconds / Self.captureDurationSec, 0.0), 1.0)
    }

    public func reset() {
        os_unfair_lock_lock(stateLock)
        energySum = Array(repeating: 0.0, count: 10)
        frameCount = 0
        elapsedSec = 0.0
        os_unfair_lock_unlock(stateLock)
    }

    public func feedSpectrumFrame(bandDb10: [Double], deltaSec: Double = 0.1) {
        guard bandDb10.count >= 10 else { return }
        os_unfair_lock_lock(stateLock)
        for i in 0..<10 {
            let clamped = min(max(bandDb10[i], -96.0), 12.0)
            energySum[i] += pow(10.0, clamped / 10.0)
        }
        frameCount += 1
        let nextElapsed = min(Self.captureDurationSec, elapsedSec + max(0.01, deltaSec))
        elapsedSec = (nextElapsed * 1000.0).rounded() / 1000.0
        os_unfair_lock_unlock(stateLock)
    }

    public func solveMatchEq(
        currentPlaybackDb10: [Double] = [1.0, 0.8, 0.4, 0.0, 0.0, 0.0, 0.2, 0.4, 0.0, -0.4],
        maxCorrectionDb: Double = 6.0
    ) -> MacReferenceMatchEqResult {
        os_unfair_lock_lock(stateLock)
        let localEnergy = energySum
        let localFrameCount = frameCount
        let localElapsed = elapsedSec
        os_unfair_lock_unlock(stateLock)

        let count = max(1, localFrameCount)
        let refDb: [Double] = (0..<10).map { i in
            let avgLin = max(1e-9, localEnergy[i] / Double(count))
            return 10.0 * log10(avgLin)
        }
        let targetDb: [Double] = (0..<10).map { i in
            i < currentPlaybackDb10.count ? currentPlaybackDb10[i] : 0.0
        }
        let refMean = refDb.reduce(0.0, +) / 10.0
        let targetMean = targetDb.reduce(0.0, +) / 10.0

        var rawDelta = [Double](repeating: 0.0, count: 10)
        for i in 0..<10 {
            let normRef = refDb[i] - refMean
            let normCur = targetDb[i] - targetMean
            rawDelta[i] = min(max((normRef - normCur) * 0.72, -maxCorrectionDb), maxCorrectionDb)
        }
        var smoothed = [Double](repeating: 0.0, count: 10)
        for i in 0..<10 {
            let prev = rawDelta[max(0, i - 1)]
            let cur = rawDelta[i]
            let next = rawDelta[min(9, i + 1)]
            smoothed[i] = 0.25 * prev + 0.50 * cur + 0.25 * next
        }
        let smMean = smoothed.reduce(0.0, +) / 10.0
        let zeroMean = smoothed.map { v -> Double in
            let centered = min(max(v - smMean, -maxCorrectionDb), maxCorrectionDb)
            return (centered * 10.0).rounded() / 10.0
        }
        return MacReferenceMatchEqResult(
            referenceBandDb: refDb,
            targetBandDb: targetDb,
            correctionBandDb: zeroMean,
            capturedSeconds: localElapsed,
            frameCount: localFrameCount
        )
    }
}

// MARK: - 3. 60-Second Personalized L/R Ear Audiogram Test (hearing_profile.json)

public struct MacHearingProfile: Codable, Equatable, Sendable {
    public var schema: String
    public var enabled: Bool
    public var compensationStrength: Double
    public var maxCompensationDb: Double
    public var leftEarThresholdsDbHl: [Double]
    public var rightEarThresholdsDbHl: [Double]
    public var updatedEpochMs: Int64

    /// Compatibility aliases for callers referencing singular threshold names.
    public var leftEarThresholdDbHl: [Double] { leftEarThresholdsDbHl }
    public var rightEarThresholdDbHl: [Double] { rightEarThresholdsDbHl }

    public static let audiogramTestFrequenciesHz: [Double] = [250.0, 500.0, 1000.0, 2000.0, 4000.0, 8000.0]

    private enum CodingKeys: String, CodingKey {
        case schema
        case enabled
        case compensationStrength
        case maxCompensationDb
        case leftEarThresholdsDbHl
        case rightEarThresholdsDbHl
        case updatedEpochMs
    }

    public init(
        schema: String = "equiliser_hearing_profile_v1",
        enabled: Bool = true,
        compensationStrength: Double = 0.45,
        maxCompensationDb: Double = 9.0,
        leftEarThresholdsDbHl: [Double] = Array(repeating: 0.0, count: 10),
        rightEarThresholdsDbHl: [Double] = Array(repeating: 0.0, count: 10),
        updatedEpochMs: Int64 = Int64(Date().timeIntervalSince1970 * 1000.0)
    ) {
        self.schema = schema
        self.enabled = enabled
        self.compensationStrength = min(max(compensationStrength, 0.0), 1.0)
        self.maxCompensationDb = min(max(maxCompensationDb, 0.0), 9.0)
        self.leftEarThresholdsDbHl = Self.sanitizeThresholds(leftEarThresholdsDbHl)
        self.rightEarThresholdsDbHl = Self.sanitizeThresholds(rightEarThresholdsDbHl)
        self.updatedEpochMs = updatedEpochMs
    }

    public init(
        leftEarThresholdDbHl: [Double],
        rightEarThresholdDbHl: [Double],
        compensationStrength: Double = 0.55,
        maxCompensationDb: Double = 6.0
    ) {
        self.init(
            schema: "equiliser_hearing_profile_v1",
            enabled: true,
            compensationStrength: compensationStrength,
            maxCompensationDb: maxCompensationDb,
            leftEarThresholdsDbHl: leftEarThresholdDbHl,
            rightEarThresholdsDbHl: rightEarThresholdDbHl
        )
    }

    public init(from decoder: Decoder) throws {
        let container = try decoder.container(keyedBy: CodingKeys.self)
        let decodedSchema = try container.decodeIfPresent(String.self, forKey: .schema) ?? "equiliser_hearing_profile_v1"
        let decodedEnabled = try container.decodeIfPresent(Bool.self, forKey: .enabled) ?? true
        let decodedStrength = try container.decodeIfPresent(Double.self, forKey: .compensationStrength) ?? 0.45
        let decodedMax = try container.decodeIfPresent(Double.self, forKey: .maxCompensationDb) ?? 9.0
        let decodedLeft = try container.decode([Double].self, forKey: .leftEarThresholdsDbHl)
        let decodedRight = try container.decode([Double].self, forKey: .rightEarThresholdsDbHl)
        let decodedEpoch = try container.decodeIfPresent(Int64.self, forKey: .updatedEpochMs)
            ?? Int64(Date().timeIntervalSince1970 * 1000.0)

        guard decodedLeft.count == 10, decodedRight.count == 10,
              decodedLeft.allSatisfy({ $0.isFinite }),
              decodedRight.allSatisfy({ $0.isFinite }),
              decodedStrength.isFinite, decodedMax.isFinite else {
            throw DecodingError.dataCorrupted(
                DecodingError.Context(
                    codingPath: decoder.codingPath,
                    debugDescription: "hearing_profile.json requires 10 finite dB HL values per ear."
                )
            )
        }

        self.init(
            schema: decodedSchema,
            enabled: decodedEnabled,
            compensationStrength: decodedStrength,
            maxCompensationDb: decodedMax,
            leftEarThresholdsDbHl: decodedLeft,
            rightEarThresholdsDbHl: decodedRight,
            updatedEpochMs: decodedEpoch
        )
    }

    private static func sanitizeThresholds(_ raw: [Double]) -> [Double] {
        guard raw.count == 10 else { return Array(repeating: 0.0, count: 10) }
        return raw.map { v in v.isFinite ? min(max(v, 0.0), 65.0) : 0.0 }
    }

    public static func from6BandThresholds(
        left6DbHl: [Double],
        right6DbHl: [Double],
        compensationStrength: Double = 0.45
    ) -> MacHearingProfile {
        return MacHearingProfile(
            enabled: true,
            compensationStrength: compensationStrength,
            leftEarThresholdsDbHl: interpolate6To10Iso(left6DbHl),
            rightEarThresholdsDbHl: interpolate6To10Iso(right6DbHl)
        )
    }

    public static func interpolate6To10Iso(_ thresholds6: [Double]) -> [Double] {
        let anchors = audiogramTestFrequenciesHz
        let safe6 = (0..<6).map { i in
            i < thresholds6.count ? min(max(thresholds6[i], 0.0), 65.0) : 0.0
        }
        return MacTargetCurveMorphEngine.isoFrequenciesHz.map { f in
            if f <= anchors[0] { return (safe6[0] * 0.70 * 10.0).rounded() / 10.0 }
            if f >= anchors[5] { return (safe6[5] * 0.85 * 10.0).rounded() / 10.0 }
            let logF = log2(f)
            for i in 0..<5 {
                if f >= anchors[i] && f <= anchors[i + 1] {
                    let frac = (logF - log2(anchors[i])) / (log2(anchors[i + 1]) - log2(anchors[i]))
                    let interp = safe6[i] + (safe6[i + 1] - safe6[i]) * frac
                    return (interp * 10.0).rounded() / 10.0
                }
            }
            return 0.0
        }
    }

    public func computePerEarCompensationDb() -> (leftDb: [Double], rightDb: [Double]) {
        guard enabled else {
            return (Array(repeating: 0.0, count: 10), Array(repeating: 0.0, count: 10))
        }
        let s = min(max(compensationStrength, 0.0), 1.0)
        let cap = min(max(maxCompensationDb, 0.0), 9.0)
        let left = leftEarThresholdsDbHl.map { t -> Double in
            let boost = min(max(t, 0.0), 65.0) * 0.30 * s
            return min(boost, cap)
        }
        let right = rightEarThresholdsDbHl.map { t -> Double in
            let boost = min(max(t, 0.0), 65.0) * 0.30 * s
            return min(boost, cap)
        }
        return (left, right)
    }

    public func averageCompensationDb() -> [Double] {
        let (left, right) = computePerEarCompensationDb()
        return (0..<10).map { i in
            min((left[i] + right[i]) * 0.5, maxCompensationDb)
        }
    }

    public func exportJson() -> String {
        let encoder = JSONEncoder()
        encoder.outputFormatting = [.prettyPrinted, .sortedKeys]
        guard let data = try? encoder.encode(self),
              let text = String(data: data, encoding: .utf8) else {
            return "{}"
        }
        return text
    }

    public static func importJson(_ raw: String) -> MacHearingProfile? {
        guard let data = raw.data(using: .utf8) else { return nil }
        return try? JSONDecoder().decode(MacHearingProfile.self, from: data)
    }
}

// MARK: - 4. Mic-Assisted Speaker, Room & Ear-Seal Acoustic Sweep Analyzer (Pure DSP)

public enum MacAcousticCalibrationMode: String, CaseIterable, Identifiable, Sendable {
    case speakerResonance = "SPEAKER_RESONANCE"
    case roomModes = "ROOM_MODES"
    case earSealCheck = "EAR_SEAL_CHECK"

    public var id: String { rawValue }
}

public enum MacEarSealQuality: String, Sendable {
    case optimal = "OPTIMAL"
    case minorLeak = "MINOR_LEAK"
    case poorSeal = "POOR_SEAL"
}

public struct MacAcousticCalibrationResult: Equatable, Sendable {
    public let mode: MacAcousticCalibrationMode
    public let measuredBandDb: [Double]
    public let correctivePeqDb: [Double]
    public let detectedPeakHz: Int
    public let detectedPeakExcessDb: Double
    public let earSealQuality: MacEarSealQuality?
    public let summary: String

    public init(
        mode: MacAcousticCalibrationMode,
        measuredBandDb: [Double],
        correctivePeqDb: [Double],
        detectedPeakHz: Int,
        detectedPeakExcessDb: Double,
        earSealQuality: MacEarSealQuality?,
        summary: String
    ) {
        self.mode = mode
        self.measuredBandDb = measuredBandDb
        self.correctivePeqDb = correctivePeqDb
        self.detectedPeakHz = detectedPeakHz
        self.detectedPeakExcessDb = detectedPeakExcessDb
        self.earSealQuality = earSealQuality
        self.summary = summary
    }
}

public enum MacAcousticSweepAnalyzer {
    public static func generateLogSineSweep(
        durationSec: Double = 5.0,
        startHz: Double = 20.0,
        endHz: Double = 18000.0,
        sampleRate: Double = 48000.0,
        amplitude: Double = 0.25
    ) -> [Float] {
        let total = max(1, Int(durationSec * sampleRate))
        var out = [Float](repeating: 0.0, count: total)
        let ratio = endHz / startHz
        let k = durationSec / log(ratio)
        let fade = min(total / 10, Int(0.05 * sampleRate))
        for n in 0..<total {
            let t = Double(n) / sampleRate
            let phase = 2.0 * Double.pi * startHz * k * (exp(t / k) - 1.0)
            var env = 1.0
            if n < fade {
                env = Double(n) / Double(max(1, fade))
            } else if n > total - fade {
                env = Double(total - n) / Double(max(1, fade))
            }
            out[n] = Float(sin(phase) * amplitude * env)
        }
        return out
    }

    public static func analyzeCapturedSweep(
        pcm: [Float],
        sampleRate: Double = 48000.0,
        mode: MacAcousticCalibrationMode
    ) -> MacAcousticCalibrationResult {
        let freqs = MacTargetCurveMorphEngine.isoFrequenciesHz
        var measuredDb = [Double](repeating: -60.0, count: 10)
        let n = max(1, pcm.count)

        for i in 0..<10 {
            let f = freqs[i]
            let mag = goertzelMagnitude(pcm: pcm, targetHz: f, sampleRate: sampleRate)
            measuredDb[i] = 20.0 * log10(max(1e-7, mag / Double(n)))
        }

        let midRef = (measuredDb[4] + measuredDb[5] + measuredDb[6]) / 3.0
        var relative = measuredDb.map { $0 - midRef }
        var correction = [Double](repeating: 0.0, count: 10)

        var maxPeakHz = 1000
        var maxPeakExcess = 0.0
        for i in 0..<10 {
            if relative[i] > maxPeakExcess {
                maxPeakExcess = relative[i]
                maxPeakHz = Int(freqs[i].rounded())
            }
        }

        var sealQuality: MacEarSealQuality? = nil
        switch mode {
        case .speakerResonance:
            for i in 0..<10 {
                if relative[i] > 2.5 {
                    correction[i] = max(-6.5, -(relative[i] - 1.5) * 0.72)
                } else if i >= 5 && relative[i] < -3.0 {
                    correction[i] = min(4.0, -(relative[i] + 2.0) * 0.45)
                }
            }
        case .roomModes:
            for i in 0..<10 {
                if i <= 3 && relative[i] > 2.0 {
                    correction[i] = max(-8.0, -(relative[i] - 1.0) * 0.80)
                } else if relative[i] > 3.0 {
                    correction[i] = max(-5.0, -(relative[i] - 2.0) * 0.55)
                }
            }
        case .earSealCheck:
            let subAvg = (relative[0] + relative[1]) * 0.5
            if subAvg < -8.0 {
                sealQuality = .poorSeal
                correction[0] = 5.5
                correction[1] = 4.2
                correction[2] = 1.8
            } else if subAvg < -3.5 {
                sealQuality = .minorLeak
                correction[0] = 3.0
                correction[1] = 2.0
                correction[2] = 0.8
            } else {
                sealQuality = .optimal
            }
        }

        let rounded = correction.map { (($0 * 10.0).rounded() / 10.0) }
        let summary: String
        if let q = sealQuality {
            summary = "Ear-Seal: \(q.rawValue) • Sub delta \(String(format: "%+.1f", (relative[0] + relative[1]) * 0.5)) dB"
        } else {
            summary = "\(mode.rawValue) peak @ \(maxPeakHz) Hz (\(String(format: "%+.1f", maxPeakExcess)) dB)"
        }
        return MacAcousticCalibrationResult(
            mode: mode,
            measuredBandDb: relative,
            correctivePeqDb: rounded,
            detectedPeakHz: maxPeakHz,
            detectedPeakExcessDb: maxPeakExcess,
            earSealQuality: sealQuality,
            summary: summary
        )
    }

    private static func goertzelMagnitude(pcm: [Float], targetHz: Double, sampleRate: Double) -> Double {
        let omega = 2.0 * Double.pi * targetHz / sampleRate
        let coeff = 2.0 * cos(omega)
        var sPrev = 0.0
        var sPrev2 = 0.0
        for sample in pcm {
            let s = Double(sample) + coeff * sPrev - sPrev2
            sPrev2 = sPrev
            sPrev = s
        }
        let power = sPrev2 * sPrev2 + sPrev * sPrev - coeff * sPrev * sPrev2
        return sqrt(max(0.0, power))
    }
}

// MARK: - 5. Headphone & Speaker Diagnostic Synthesizer

public enum MacDiagnosticNoiseColor: String, CaseIterable, Identifiable, Sendable {
    case pink = "PINK"
    case white = "WHITE"
    case brown = "BROWN"
    public var id: String { rawValue }
}

public enum MacPhaseCheckMode: String, CaseIterable, Identifiable, Sendable {
    case leftOnly = "LEFT_ONLY"
    case rightOnly = "RIGHT_ONLY"
    case inPhaseMono = "IN_PHASE_0_DEG"
    case outOfPhase180 = "OUT_OF_PHASE_180_DEG"
    public var id: String { rawValue }
}

public enum MacAudioDiagnosticSynthesizer {
    public static func synthesizePhaseCheck(
        mode: MacPhaseCheckMode,
        freqHz: Double = 440.0,
        durationSec: Double = 0.5,
        sampleRate: Double = 48000.0
    ) -> (left: [Float], right: [Float]) {
        let frames = max(1, Int(durationSec * sampleRate))
        var left = [Float](repeating: 0.0, count: frames)
        var right = [Float](repeating: 0.0, count: frames)
        for i in 0..<frames {
            let tone = Float(0.32 * sin(2.0 * Double.pi * freqHz * Double(i) / sampleRate))
            switch mode {
            case .leftOnly:
                left[i] = tone
                right[i] = 0.0
            case .rightOnly:
                left[i] = 0.0
                right[i] = tone
            case .inPhaseMono:
                left[i] = tone
                right[i] = tone
            case .outOfPhase180:
                left[i] = tone
                right[i] = -tone
            }
        }
        return (left, right)
    }

    public static func synthesizeBassRattleTone(
        freqHz: Double = 40.0,
        durationSec: Double = 0.5,
        sampleRate: Double = 48000.0
    ) -> [Float] {
        let clampedHz = min(max(freqHz, 20.0), 100.0)
        let frames = max(1, Int(durationSec * sampleRate))
        return (0..<frames).map { i in
            Float(0.45 * sin(2.0 * Double.pi * clampedHz * Double(i) / sampleRate))
        }
    }

    public static func synthesizeNoise(
        color: MacDiagnosticNoiseColor,
        frameCount: Int = 4096,
        seed: UInt64 = 0x5EED1234
    ) -> [Float] {
        var state = seed == 0 ? 0x123456789ABCDEF : seed
        var b0 = 0.0, b1 = 0.0, b2 = 0.0, b3 = 0.0, b4 = 0.0, b5 = 0.0, b6 = 0.0
        var brown = 0.0
        var out = [Float](repeating: 0.0, count: max(1, frameCount))
        for i in 0..<out.count {
            state ^= state << 13
            state ^= state >> 7
            state ^= state << 17
            let white = (Double(state & 0xFFFF) / 32767.5) - 1.0
            let sample: Double
            switch color {
            case .white:
                sample = white * 0.28
            case .pink:
                b0 = 0.99886 * b0 + white * 0.0555179
                b1 = 0.99332 * b1 + white * 0.0750759
                b2 = 0.96900 * b2 + white * 0.1538520
                b3 = 0.86650 * b3 + white * 0.3104856
                b4 = 0.55000 * b4 + white * 0.5329522
                b5 = -0.7616 * b5 - white * 0.0168980
                let pink = b0 + b1 + b2 + b3 + b4 + b5 + b6 + white * 0.5362
                b6 = white * 0.115926
                sample = pink * 0.06
            case .brown:
                brown = (brown + 0.02 * white) / 1.02
                sample = brown * 0.85
            }
            out[i] = Float(min(max(sample, -0.92), 0.92))
        }
        return out
    }
}
