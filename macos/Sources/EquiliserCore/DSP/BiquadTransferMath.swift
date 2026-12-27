import Foundation

public enum BiquadTransferMath {

    public struct NormalizedSection: Equatable, Sendable {
        public let b0: Double
        public let b1: Double
        public let b2: Double
        public let a1: Double
        public let a2: Double

        public init(b0: Double, b1: Double, b2: Double, a1: Double, a2: Double) {
            self.b0 = b0
            self.b1 = b1
            self.b2 = b2
            self.a1 = a1
            self.a2 = a2
        }

        public static let identity = NormalizedSection(b0: 1.0, b1: 0.0, b2: 0.0, a1: 0.0, a2: 0.0)
    }

    public static func peakingSection(
        centerHz: Double,
        gainDb: Double,
        qFactor: Double,
        sampleRate: Double
    ) -> NormalizedSection {
        guard abs(gainDb) >= 0.005 else { return .identity }
        let fs = max(sampleRate, 8000.0)
        let fc = min(max(centerHz, 16.0), fs * 0.46)
        let q = min(max(qFactor, 0.35), 6.0)
        let a = pow(10.0, gainDb / 40.0)
        let w0 = 2.0 * Double.pi * fc / fs
        let cosW0 = cos(w0)
        let alpha = sin(w0) / (2.0 * q)

        let b0 = 1.0 + alpha * a
        let b1 = -2.0 * cosW0
        let b2 = 1.0 - alpha * a
        let a0 = 1.0 + alpha / a
        let a1 = -2.0 * cosW0
        let a2 = 1.0 - alpha / a

        return NormalizedSection(
            b0: b0 / a0,
            b1: b1 / a0,
            b2: b2 / a0,
            a1: a1 / a0,
            a2: a2 / a0
        )
    }

    public static func highPassSection(
        cutoffHz: Double,
        qFactor: Double = 0.7071067811865476,
        sampleRate: Double
    ) -> NormalizedSection {
        let fs = max(sampleRate, 8000.0)
        let fc = min(max(cutoffHz, 20.0), fs * 0.40)
        let q = min(max(qFactor, 0.35), 2.0)
        let w0 = 2.0 * Double.pi * fc / fs
        let cosW0 = cos(w0)
        let alpha = sin(w0) / (2.0 * q)
        let a0 = 1.0 + alpha

        return NormalizedSection(
            b0: ((1.0 + cosW0) * 0.5) / a0,
            b1: (-(1.0 + cosW0)) / a0,
            b2: ((1.0 + cosW0) * 0.5) / a0,
            a1: (-2.0 * cosW0) / a0,
            a2: (1.0 - alpha) / a0
        )
    }

    public static func volumeGuardTargetGain(forPeak peak: Double) -> Double {
        guard peak > 0.0 else { return 1.0 }
        let levelDb = 20.0 * log10(peak)
        let thresholdDb = DspConstants.limiterThresholdDbfs
        let ceilingDb = DspConstants.limiterCeilingDbfs
        let kneeWidthDb = ceilingDb - thresholdDb
        let hardCeilingGain = pow(10.0, ceilingDb / 20.0) / peak
        guard levelDb > thresholdDb else { return min(1.0, hardCeilingGain) }

        let position = min(max((levelDb - thresholdDb) / kneeWidthDb, 0.0), 1.0)
        let blend = position * position * (3.0 - 2.0 * position)
        let compressedDb = thresholdDb + (levelDb - thresholdDb) * 0.25
        let softGain = pow(10.0, (compressedDb * blend + levelDb * (1.0 - blend) - levelDb) / 20.0)
        return min(softGain, hardCeilingGain)
    }

    public static func fourPointTruePeak(
        previous: Double,
        current: Double,
        next: Double,
        afterNext: Double
    ) -> Double {
        var peak = max(abs(current), abs(next))
        peak = max(peak, abs(cubicInterpolate(previous, current, next, afterNext, at: 0.25)))
        peak = max(peak, abs(cubicInterpolate(previous, current, next, afterNext, at: 0.5)))
        peak = max(peak, abs(cubicInterpolate(previous, current, next, afterNext, at: 0.75)))
        return peak
    }

    private static func cubicInterpolate(
        _ previous: Double,
        _ current: Double,
        _ next: Double,
        _ afterNext: Double,
        at t: Double
    ) -> Double {
        let t1 = t + 1.0
        let t2 = t - 1.0
        let t3 = t - 2.0
        return previous * (-t * t2 * t3 / 6.0) +
            current * (t1 * t2 * t3 / 2.0) +
            next * (-t1 * t * t3 / 2.0) +
            afterNext * (t1 * t * t2 / 6.0)
    }

    public static func subBassShelfSection(
        bassBoostPercent: Double,
        sampleRate: Double
    ) -> NormalizedSection {
        let shelfDb = (min(max(bassBoostPercent, 0.0), 100.0) / 100.0) * 9.0
        guard shelfDb >= 0.02 else { return .identity }
        let fs = max(sampleRate, 8000.0)
        let fc = 85.0
        let q = 0.72
        let a = pow(10.0, shelfDb / 40.0)
        let w0 = 2.0 * Double.pi * fc / fs
        let cosW0 = cos(w0)
        let alpha = sin(w0) / (2.0 * q)
        let twoSqrt = 2.0 * sqrt(a) * alpha

        let b0 = a * ((a + 1.0) - (a - 1.0) * cosW0 + twoSqrt)
        let b1 = 2.0 * a * ((a - 1.0) - (a + 1.0) * cosW0)
        let b2 = a * ((a + 1.0) - (a - 1.0) * cosW0 - twoSqrt)
        let a0 = (a + 1.0) + (a - 1.0) * cosW0 + twoSqrt
        let a1 = -2.0 * ((a - 1.0) + (a + 1.0) * cosW0)
        let a2 = (a + 1.0) + (a - 1.0) * cosW0 - twoSqrt

        return NormalizedSection(
            b0: b0 / a0,
            b1: b1 / a0,
            b2: b2 / a0,
            a1: a1 / a0,
            a2: a2 / a0
        )
    }

    public static func karaokeMidVocalCutSections(
        suppressionPercent: Double,
        sampleRate: Double
    ) -> (lowMid: NormalizedSection, highMid: NormalizedSection) {
        let depth = min(max(suppressionPercent, 0.0), 100.0) / 100.0
        guard depth > 0.01 else { return (.identity, .identity) }
        let lowMid = peakingSection(
            centerHz: 620.0,
            gainDb: -20.0 * depth,
            qFactor: 0.62,
            sampleRate: sampleRate
        )
        let highMid = peakingSection(
            centerHz: 2050.0,
            gainDb: -23.0 * depth,
            qFactor: 0.64,
            sampleRate: sampleRate
        )
        return (lowMid, highMid)
    }

    public static func sectionMagnitudeDb(_ s: NormalizedSection, freqHz: Double, sampleRate: Double) -> Double {
        let w = 2.0 * Double.pi * min(max(freqHz, 16.0), sampleRate * 0.48) / sampleRate
        let c1 = cos(w)
        let s1 = sin(w)
        let c2 = cos(2.0 * w)
        let s2 = sin(2.0 * w)

        let numRe = s.b0 + s.b1 * c1 + s.b2 * c2
        let numIm = -(s.b1 * s1 + s.b2 * s2)
        let denRe = 1.0 + s.a1 * c1 + s.a2 * c2
        let denIm = -(s.a1 * s1 + s.a2 * s2)

        let magSq = max((numRe * numRe + numIm * numIm) / max(denRe * denRe + denIm * denIm, 1e-18), 1e-18)
        return 10.0 * log10(magSq)
    }

    public static func compositeResponseCurve(
        bands: [EqBandConfig],
        bassBoostPercent: Double,
        sampleRate: Double = 48000.0,
        pointCount: Int = 200,
        autoEqProfileId: String? = nil
    ) -> [(freqHz: Double, gainDb: Double)] {
        let shelf = subBassShelfSection(bassBoostPercent: bassBoostPercent, sampleRate: sampleRate)
        let peaks = bands.filter(\.enabled).map {
            peakingSection(centerHz: $0.frequencyHz, gainDb: $0.gainDb, qFactor: $0.qFactor, sampleRate: sampleRate)
        }
        let autoProfile = AutoEqDatabase.profile(forId: autoEqProfileId)
        let autoPeaks: [NormalizedSection] = autoProfile?.bandGainsDb.enumerated().map { idx, gain in
            let qVal = idx < (autoProfile?.bandQs.count ?? 0) ? (autoProfile?.bandQs[idx] ?? DspConstants.defaultQFactor) : DspConstants.defaultQFactor
            return peakingSection(
                centerHz: DspConstants.isoFrequencies[idx],
                gainDb: gain,
                qFactor: qVal,
                sampleRate: sampleRate
            )
        } ?? []
        let lnMin = log(20.0)
        let lnMax = log(20000.0)

        return (0..<pointCount).map { idx in
            let t = Double(idx) / Double(max(pointCount - 1, 1))
            let f = exp(lnMin + t * (lnMax - lnMin))
            var total = sectionMagnitudeDb(shelf, freqHz: f, sampleRate: sampleRate)
            for ap in autoPeaks {
                total += sectionMagnitudeDb(ap, freqHz: f, sampleRate: sampleRate)
            }
            for p in peaks {
                total += sectionMagnitudeDb(p, freqHz: f, sampleRate: sampleRate)
            }
            return (f, total)
        }
    }

    public static func maxPositivePeakDb(
        bands: [EqBandConfig],
        bassBoostPercent: Double,
        autoEqProfileId: String? = nil
    ) -> Double {
        let curve = compositeResponseCurve(
            bands: bands,
            bassBoostPercent: bassBoostPercent,
            pointCount: 160,
            autoEqProfileId: autoEqProfileId
        )
        return max(0.0, curve.map(\.gainDb).max() ?? 0.0)
    }

    public static func rmsLoudnessCompensationDb(
        bands: [EqBandConfig],
        bassBoostPercent: Double,
        autoEqProfileId: String? = nil,
        sampleRate: Double = 48000.0
    ) -> Double {
        let curve = compositeResponseCurve(
            bands: bands,
            bassBoostPercent: bassBoostPercent,
            sampleRate: sampleRate,
            pointCount: 48,
            autoEqProfileId: autoEqProfileId
        )
        guard !curve.isEmpty else { return 0.0 }
        var energySum = 0.0
        var weightSum = 0.0
        for pt in curve {
            let weight: Double
            if pt.freqHz < 80.0 {
                weight = 0.55
            } else if pt.freqHz < 250.0 {
                weight = 0.85
            } else if pt.freqHz <= 6000.0 {
                weight = 1.25
            } else {
                weight = 0.75
            }
            energySum += weight * pow(10.0, pt.gainDb / 10.0)
            weightSum += weight
        }
        let avgEnergy = max(energySum / max(weightSum, 1e-6), 1e-6)
        let rmsDeltaDb = 10.0 * log10(avgEnergy)
        return min(max(-rmsDeltaDb * 0.45, -1.8), 3.0)
    }

    public static func effectivePreampDb(
        manualPreampDb: Double,
        autoPreamp: Bool,
        bands: [EqBandConfig],
        bassBoostPercent: Double,
        autoEqProfileId: String? = nil
    ) -> Double {
        let clampedManual = min(max(manualPreampDb, DspConstants.minPreampDb), DspConstants.maxPreampDb)
        guard autoPreamp else { return clampedManual }
        let peak = maxPositivePeakDb(bands: bands, bassBoostPercent: bassBoostPercent, autoEqProfileId: autoEqProfileId)
        let rmsComp = rmsLoudnessCompensationDb(
            bands: bands,
            bassBoostPercent: bassBoostPercent,
            autoEqProfileId: autoEqProfileId
        )
        let peakHeadroom = peak > 6.0 ? -min((peak - 6.0) * 0.45, 3.0) : 0.0
        let autoEqTrim = max(min((AutoEqDatabase.profile(forId: autoEqProfileId)?.preampDb ?? 0.0) * 0.12, 0.0), -0.6)
        let unityAdjust = min(rmsComp, peakHeadroom)
        let balancedDb = clampedManual + unityAdjust + autoEqTrim
        return min(max(balancedDb, -15.0), DspConstants.maxPreampDb)
    }
}
