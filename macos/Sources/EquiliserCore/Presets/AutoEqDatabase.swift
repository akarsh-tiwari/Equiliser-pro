import Foundation

/// Built-in 500+ AutoEQ Headphone Calibration database (Harman-target 10-band ISO curves).
/// Applied in series before creative EQ so paired headphones/earbuds achieve studio-neutral response.
public enum AutoEqDatabase {

    public static let categories: [String] = [
        "All", "TWS", "Over-Ear", "IEM", "In-Ear", "Neckband", "Gaming"
    ]

    private static let stopTokens: Set<String> = [
        "pro", "buds", "air", "ear", "tws", "anc", "gen", "wireless", "bluetooth",
        "headphones", "headset", "earbuds", "audio", "the", "plus", "max", "mini",
        "edition", "le", "usb", "usbc", "lightning", "ohm", "series", "stereo"
    ]

    public static let profiles: [AutoEqHeadphoneProfile] = AutoEqCatalogData.loadAll()

    public static var allProfiles: [AutoEqHeadphoneProfile] { profiles }

    public static func suggest(forDeviceName rawName: String?) -> AutoEqHeadphoneProfile? {
        suggestForDeviceName(rawName)
    }

    public static let brands: [String] = {
        Array(Set(profiles.map { $0.brand })).sorted()
    }()

    private static let byId: [String: AutoEqHeadphoneProfile] = {
        Dictionary(uniqueKeysWithValues: profiles.map { ($0.id, $0) })
    }()

    public static func profile(forId id: String?) -> AutoEqHeadphoneProfile? {
        guard let id = id, !id.isEmpty else { return nil }
        return byId[id]
    }

    public static func search(_ query: String, category: String = "All") -> [AutoEqHeadphoneProfile] {
        let trimmed = query.trimmingCharacters(in: .whitespacesAndNewlines).lowercased()
        let tokens = trimmed.isEmpty ? [] : trimmed.split(separator: " ").map(String.init)
        return profiles.filter { profile in
            let matchesCategory = (category == "All") || (profile.category.caseInsensitiveCompare(category) == .orderedSame)
            guard matchesCategory else { return false }
            if tokens.isEmpty { return true }
            let haystack = "\(profile.brand) \(profile.model) \(profile.category)".lowercased()
            return tokens.allSatisfy { haystack.contains($0) }
        }
    }

    public static func suggestForDeviceName(_ rawName: String?) -> AutoEqHeadphoneProfile? {
        guard let rawName = rawName else { return nil }
        var cleaned = rawName.trimmingCharacters(in: .whitespacesAndNewlines)
        if cleaned.lowercased().hasPrefix("le-") || cleaned.lowercased().hasPrefix("le_") {
            cleaned = String(cleaned.dropFirst(3))
        }
        cleaned = stripPossessivePrefix(cleaned)
        let cleanKey = normalizeKey(cleaned)
        guard cleanKey.count >= 3 else { return nil }

        let lower = cleaned.lowercased()
        let inputTokens = tokenize(lower)

        var bestProfile: AutoEqHeadphoneProfile? = nil
        var bestScore = 0

        for profile in profiles {
            let brandKey = normalizeKey(profile.brand)
            let baseModel = profile.model
                .components(separatedBy: "(").first?
                .components(separatedBy: "/").first ?? profile.model
            let modelKey = normalizeKey(baseModel)
            let fullKey = brandKey + modelKey

            var score = 0
            if cleanKey == fullKey || cleanKey == modelKey {
                score = 120
            } else if fullKey.count >= 6 && cleanKey.contains(fullKey) {
                score = 95 + min(fullKey.count, 20)
            } else if modelKey.count >= 5 && cleanKey.contains(modelKey) {
                score = 75 + min(modelKey.count, 18) + (cleanKey.contains(brandKey) ? 20 : 0)
            } else if cleanKey.count >= 6 && modelKey.contains(cleanKey) {
                score = 60
            }

            if score == 0 {
                let brandMatched = lower.contains(profile.brand.lowercased()) ||
                    (brandKey.count >= 4 && cleanKey.contains(brandKey))
                if brandMatched {
                    let modelTokens = tokenize(profile.model.lowercased())
                    let distinctive = modelTokens.filter { $0.count >= 2 && !stopTokens.contains($0) }
                    let hits = distinctive.filter { tok in
                        inputTokens.contains(tok) || (tok.count >= 4 && lower.contains(tok))
                    }.count
                    if hits > 0 {
                        score = 35 + hits * 18 + (hits == distinctive.count ? 20 : 0)
                    }
                }
            }

            if score > bestScore {
                bestScore = score
                bestProfile = profile
            }
        }

        if let matched = bestProfile, bestScore >= 45 {
            return matched
        }

        if lower.contains("airpods pro") {
            return lower.contains("3") ? profile(forId: "apple_airpods_pro_3") : profile(forId: "apple_airpods_pro_2")
        }
        if lower.contains("airpods max") { return profile(forId: "apple_airpods_max") }
        if lower.contains("airpods") { return profile(forId: "apple_airpods_4") }
        if lower.contains("1000xm5") || lower.contains("xm5") {
            return lower.contains("wf") ? profile(forId: "sony_wf1000xm5") : profile(forId: "sony_wh1000xm5")
        }
        if lower.contains("1000xm4") || lower.contains("xm4") {
            return lower.contains("wf") ? profile(forId: "sony_wf1000xm4") : profile(forId: "sony_wh1000xm4")
        }
        if lower.contains("buds2 pro") { return profile(forId: "samsung_buds2_pro") }
        if lower.contains("buds3 pro") { return profile(forId: "samsung_buds3_pro") }
        if lower.contains("momentum 4") { return profile(forId: "sennheiser_momentum_4") }
        if lower.contains("hd 560") || lower.contains("hd560") { return profile(forId: "sennheiser_hd560s") }
        if lower.contains("m50x") { return profile(forId: "ath_m50x") }
        if lower.contains("nothing") { return profile(forId: "nothing_ear_2024") }
        if lower.contains("oneplus") { return profile(forId: "oneplus_buds_pro_2") }
        if lower.contains("boat") || lower.contains("airdopes") || lower.contains("rockerz") {
            return lower.contains("rockerz") ? profile(forId: "boat_rockerz_450") : profile(forId: "boat_nirvana_ion")
        }
        return bestScore >= 35 ? bestProfile : nil
    }

    public static func toEqPreset(_ profile: AutoEqHeadphoneProfile) -> EqPreset {
        let bands = DspConstants.isoFrequencies.enumerated().map { idx, hz in
            EqBandConfig(
                index: idx,
                frequencyHz: hz,
                gainDb: idx < profile.bandGainsDb.count ? profile.bandGainsDb[idx] : 0.0,
                qFactor: idx < profile.bandQs.count ? profile.bandQs[idx] : DspConstants.defaultQFactor,
                enabled: true
            ).clamped()
        }
        return EqPreset(
            id: "autoeq_\(profile.id)",
            name: "\(profile.displayName) (AutoEQ)",
            subtitle: "Harman-target \(profile.category) calibration curve",
            category: "Custom",
            isBuiltIn: false,
            bands: bands,
            preampDb: profile.preampDb,
            autoPreamp: true,
            bassBoostPercent: 0,
            virtualizerPercent: 0,
            limiterEnabled: true,
            stageMode: .POST_EQ_ONLY
        )
    }

    private static func stripPossessivePrefix(_ raw: String) -> String {
        let range = NSRange(raw.startIndex..., in: raw)
        if let regex = try? NSRegularExpression(pattern: "^[A-Za-z0-9]+['’]s\\s+", options: []) {
            let stripped = regex.stringByReplacingMatches(in: raw, options: [], range: range, withTemplate: "")
            return stripped.trimmingCharacters(in: .whitespacesAndNewlines)
        }
        return raw
    }

    private static func tokenize(_ raw: String) -> Set<String> {
        let normalized = normalizeRomanTokens(raw.lowercased())
        let parts = normalized.unicodeScalars.split { !CharacterSet.alphanumerics.contains($0) }
        return Set(parts.map { String(String.UnicodeScalarView($0)) }.filter { !$0.isEmpty })
    }

    private static func normalizeRomanTokens(_ lower: String) -> String {
        let parts = lower.unicodeScalars.split { !CharacterSet.alphanumerics.contains($0) }
        let mapped = parts.map { slice -> String in
            let token = String(String.UnicodeScalarView(slice))
            switch token {
            case "ii": return "2"
            case "iii": return "3"
            case "iv": return "4"
            default: return token
            }
        }
        return mapped.joined(separator: " ")
    }

    private static func normalizeKey(_ raw: String) -> String {
        normalizeRomanTokens(raw.lowercased()).filter { $0.isLetter || $0.isNumber }
    }
}
