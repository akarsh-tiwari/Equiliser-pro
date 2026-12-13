import Foundation

public enum MacAutoEqParser {

    private struct FreqPoint {
        let freqHz: Double
        let gainDb: Double
    }

    private struct ApoFilter {
        let type: String
        let fc: Double
        let gainDb: Double
        let q: Double
    }

    public static func parseAutoEqText(_ rawText: String, suggestedName: String = "AutoEQ Import") throws -> EqPreset {
        let trimmed = rawText.trimmingCharacters(in: .whitespacesAndNewlines)
        guard !trimmed.isEmpty else {
            throw NSError(domain: "EquiliserAutoEQ", code: 1, userInfo: [NSLocalizedDescriptionKey: "Empty AutoEQ text"])
        }

        let lines = trimmed
            .components(separatedBy: .newlines)
            .map { $0.trimmingCharacters(in: .whitespaces) }
            .filter { !$0.isEmpty && !$0.hasPrefix("#") }

        if let graphicLine = lines.first(where: { $0.lowercased().hasPrefix("graphiceq:") }) {
            let parts = graphicLine.split(separator: ":", maxSplits: 1)
            let payload = parts.count > 1 ? String(parts[1]) : ""
            let points = parseFreqPairs(payload)
            guard points.count >= 3 else {
                throw NSError(domain: "EquiliserAutoEQ", code: 2, userInfo: [NSLocalizedDescriptionKey: "GraphicEQ requires at least 3 frequency-gain pairs"])
            }
            return buildPresetFromPoints(points, suggestedName: suggestedName)
        }

        let filterPattern = try NSRegularExpression(
            pattern: #"Filter\s+\d+\s*:\s*ON\s+(PK|PEQ|LSC|LS|HSC|HS)\s+Fc\s+([0-9.]+)\s*Hz\s+Gain\s+([+-]?[0-9.]+)\s*dB(?:\s+(?:Q|BW\s+Oct)\s+([0-9.]+))?"#,
            options: [.caseInsensitive]
        )
        let preampPattern = try NSRegularExpression(
            pattern: #"Preamp\s*:\s*([+-]?[0-9.]+)\s*dB"#,
            options: [.caseInsensitive]
        )

        var filters: [ApoFilter] = []
        var explicitPreamp: Double = 0.0

        for line in lines {
            let nsRange = NSRange(line.startIndex..<line.endIndex, in: line)
            if let pm = preampPattern.firstMatch(in: line, range: nsRange),
               let r = Range(pm.range(at: 1), in: line),
               let val = Double(line[r]) {
                explicitPreamp = val
            }
            if let fm = filterPattern.firstMatch(in: line, range: nsRange),
               let tRange = Range(fm.range(at: 1), in: line),
               let fcRange = Range(fm.range(at: 2), in: line),
               let gRange = Range(fm.range(at: 3), in: line),
               let fc = Double(line[fcRange]),
               let gain = Double(line[gRange]) {
                var qVal = 0.707
                if fm.range(at: 4).location != NSNotFound,
                   let qRange = Range(fm.range(at: 4), in: line),
                   let parsedQ = Double(line[qRange]) {
                    qVal = parsedQ
                }
                filters.append(ApoFilter(type: line[tRange].uppercased(), fc: fc, gainDb: gain, q: qVal))
            }
        }

        if !filters.isEmpty {
            return buildPresetFromApo(filters, explicitPreamp: explicitPreamp, suggestedName: suggestedName)
        }

        let fallback = parseFreqPairs(trimmed)
        if fallback.count >= 5 {
            return buildPresetFromPoints(fallback, suggestedName: suggestedName)
        }

        throw NSError(
            domain: "EquiliserAutoEQ",
            code: 3,
            userInfo: [NSLocalizedDescriptionKey: "Unrecognized AutoEQ format. Expected 'GraphicEQ:' or Parametric APO Filter lines."]
        )
    }

    public static func exportGraphicEqText(_ preset: EqPreset) -> String {
        let joined = preset.bands.map { band in
            String(format: "%d %.1f", Int(band.frequencyHz), band.gainDb)
        }.joined(separator: "; ")
        return "GraphicEQ: \(joined)\n"
    }

    private static func parseFreqPairs(_ payload: String) -> [FreqPoint] {
        var byFreq: [Double: Double] = [:]
        let segments = payload.components(separatedBy: CharacterSet(charactersIn: ";\n"))
        for seg in segments {
            let tokens = seg
                .trimmingCharacters(in: .whitespacesAndNewlines)
                .components(separatedBy: CharacterSet(charactersIn: " \t,"))
                .filter { !$0.isEmpty }
            guard tokens.count >= 2,
                  let freq = Double(tokens[0]),
                  let gain = Double(tokens[1]),
                  (10.0...24000.0).contains(freq),
                  (-40.0...40.0).contains(gain) else { continue }
            byFreq[freq] = gain
        }
        return byFreq.map { FreqPoint(freqHz: $0.key, gainDb: $0.value) }.sorted { $0.freqHz < $1.freqHz }
    }

    private static func buildPresetFromPoints(_ points: [FreqPoint], suggestedName: String) -> EqPreset {
        let maxG = points.map(\.gainDb).max() ?? 0.0
        let minG = points.map(\.gainDb).min() ?? 0.0
        let offset: Double
        if maxG <= 0.2 && minG < -6.0 {
            let mids = points.filter { (100.0...6000.0).contains($0.freqHz) }
            let avg = mids.isEmpty ? (maxG + minG) / 2.0 : mids.map(\.gainDb).reduce(0, +) / Double(mids.count)
            offset = -avg
        } else {
            offset = 0.0
        }

        let bands = DspConstants.isoFrequencies.enumerated().map { idx, freq in
            let raw = interpolateLog(points, targetHz: freq) + offset
            let clamped = (min(max(raw, -12.0), 12.0) * 10.0).rounded() / 10.0
            return EqBandConfig(
                index: idx,
                frequencyHz: freq,
                gainDb: clamped,
                qFactor: points.count > 20 ? 1.41 : 1.35,
                enabled: true
            )
        }

        let cleanName = suggestedName.replacingOccurrences(of: ".txt", with: "").trimmingCharacters(in: .whitespaces)
        return EqPreset(
            id: "custom_" + String(UUID().uuidString.prefix(8)).lowercased(),
            name: cleanName.isEmpty ? "AutoEQ Import" : cleanName,
            subtitle: "Imported from \(points.count)-band AutoEQ GraphicEQ profile",
            category: "Imported",
            isBuiltIn: false,
            bands: bands,
            stageMode: .POST_EQ_ONLY
        )
    }

    private static func buildPresetFromApo(_ filters: [ApoFilter], explicitPreamp: Double, suggestedName: String) -> EqPreset {
        let bands = DspConstants.isoFrequencies.enumerated().map { idx, freq in
            let sumDb = filters.reduce(0.0) { $0 + evaluateApoFilterDb($1, evalHz: freq) }
            let nearestPeak = filters
                .filter { $0.type == "PK" || $0.type == "PEQ" }
                .min { abs(log($0.fc) - log(freq)) < abs(log($1.fc) - log(freq)) }
            let tunedQ: Double
            if let np = nearestPeak, abs(log(np.fc / freq)) < 0.25 {
                tunedQ = min(max(np.q, DspConstants.minQFactor), DspConstants.maxQFactor)
            } else {
                tunedQ = DspConstants.defaultQFactor
            }
            return EqBandConfig(
                index: idx,
                frequencyHz: freq,
                gainDb: (min(max(sumDb, -12.0), 12.0) * 10.0).rounded() / 10.0,
                qFactor: (tunedQ * 100.0).rounded() / 100.0,
                enabled: true
            )
        }

        let cleanName = suggestedName.replacingOccurrences(of: ".txt", with: "").trimmingCharacters(in: .whitespaces)
        return EqPreset(
            id: "custom_" + String(UUID().uuidString.prefix(8)).lowercased(),
            name: cleanName.isEmpty ? "AutoEQ Parametric" : cleanName,
            subtitle: "Imported from \(filters.count)-filter Parametric AutoEQ profile",
            category: "Imported",
            isBuiltIn: false,
            bands: bands,
            preampDb: explicitPreamp < 0 ? 0.0 : min(max(explicitPreamp, -15.0), 15.0),
            stageMode: .POST_EQ_ONLY
        )
    }

    private static func interpolateLog(_ points: [FreqPoint], targetHz: Double) -> Double {
        guard let first = points.first, let last = points.last else { return 0.0 }
        if targetHz <= first.freqHz { return first.gainDb }
        if targetHz >= last.freqHz { return last.gainDb }
        let targetLn = log(targetHz)
        for i in 0..<(points.count - 1) {
            let l = points[i]
            let r = points[i + 1]
            if targetHz >= l.freqHz && targetHz <= r.freqHz {
                let span = max(log(r.freqHz) - log(l.freqHz), 1e-9)
                let t = min(max((targetLn - log(l.freqHz)) / span, 0.0), 1.0)
                return l.gainDb + t * (r.gainDb - l.gainDb)
            }
        }
        return 0.0
    }

    private static func evaluateApoFilterDb(_ filter: ApoFilter, evalHz: Double) -> Double {
        if abs(filter.gainDb) < 0.01 { return 0.0 }
        let fs = 48000.0
        let a = pow(10.0, filter.gainDb / 40.0)
        let w0 = 2.0 * Double.pi * min(max(filter.fc, 20.0), 20000.0) / fs
        let cosW0 = cos(w0)
        let sinW0 = sin(w0)
        let q = min(max(filter.q, 0.2), 10.0)
        let alpha = sinW0 / (2.0 * q)

        let b0: Double, b1: Double, b2: Double, a0: Double, a1: Double, a2: Double
        if filter.type == "LSC" || filter.type == "LS" {
            let twoSqrt = 2.0 * sqrt(a) * alpha
            b0 = a * ((a + 1.0) - (a - 1.0) * cosW0 + twoSqrt)
            b1 = 2.0 * a * ((a - 1.0) - (a + 1.0) * cosW0)
            b2 = a * ((a + 1.0) - (a - 1.0) * cosW0 - twoSqrt)
            a0 = (a + 1.0) + (a - 1.0) * cosW0 + twoSqrt
            a1 = -2.0 * ((a - 1.0) + (a + 1.0) * cosW0)
            a2 = (a + 1.0) + (a - 1.0) * cosW0 - twoSqrt
        } else if filter.type == "HSC" || filter.type == "HS" {
            let twoSqrt = 2.0 * sqrt(a) * alpha
            b0 = a * ((a + 1.0) + (a - 1.0) * cosW0 + twoSqrt)
            b1 = -2.0 * a * ((a - 1.0) + (a + 1.0) * cosW0)
            b2 = a * ((a + 1.0) + (a - 1.0) * cosW0 - twoSqrt)
            a0 = (a + 1.0) - (a - 1.0) * cosW0 + twoSqrt
            a1 = 2.0 * ((a - 1.0) - (a + 1.0) * cosW0)
            a2 = (a + 1.0) - (a - 1.0) * cosW0 - twoSqrt
        } else {
            b0 = 1.0 + alpha * a
            b1 = -2.0 * cosW0
            b2 = 1.0 - alpha * a
            a0 = 1.0 + alpha / a
            a1 = -2.0 * cosW0
            a2 = 1.0 - alpha / a
        }

        let w = 2.0 * Double.pi * min(max(evalHz, 20.0), 20000.0) / fs
        let cosW = cos(w)
        let sinW = sin(w)
        let cos2W = cos(2.0 * w)
        let sin2W = sin(2.0 * w)
        let numRe = b0 + b1 * cosW + b2 * cos2W
        let numIm = -(b1 * sinW + b2 * sin2W)
        let denRe = a0 + a1 * cosW + a2 * cos2W
        let denIm = -(a1 * sinW + a2 * sin2W)
        let magSq = max((numRe * numRe + numIm * numIm) / max(denRe * denRe + denIm * denIm, 1e-18), 1e-18)
        return 10.0 * log10(magSq)
    }
}
