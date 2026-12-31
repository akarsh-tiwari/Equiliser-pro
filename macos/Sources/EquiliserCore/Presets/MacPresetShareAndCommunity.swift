import AppKit
import Foundation
import UniformTypeIdentifiers

public enum MacIncomingImportResult: Sendable {
    case singlePreset(EqPreset)
    case fullBackup(EquiliserBackupPayload)
}

/// Cross-platform `.eqpro` single-preset encoder/decoder, deep-link share helper (`eqpro://preset?data=...`),
/// and full JSON backup encoder/decoder compatible with Android & Safari.
public enum MacPresetShareService {

    public static var eqProUTType: UTType {
        UTType(exportedAs: "com.equiliser.pro.preset", conformingTo: .json)
    }

    public static func sanitizeFileName(_ raw: String, ext: String = ".eqpro") -> String {
        let allowed = raw.trimmingCharacters(in: .whitespacesAndNewlines)
            .replacingOccurrences(of: #"[^A-Za-z0-9._ -]"#, with: "", options: .regularExpression)
            .replacingOccurrences(of: #"\s+"#, with: "_", options: .regularExpression)
        let base = allowed.isEmpty ? "Equiliser_Preset" : String(allowed.prefix(48))
        return base.lowercased().hasSuffix(ext.lowercased()) ? base : (base + ext)
    }

    public static func encodePresetToEqProData(_ preset: EqPreset) throws -> Data {
        var copy = preset
        copy.isBuiltIn = false
        copy.category = "Custom"
        let payload = EquiliserPresetSharePayload(preset: copy)
        let encoder = JSONEncoder()
        encoder.outputFormatting = [.prettyPrinted, .sortedKeys]
        return try encoder.encode(payload)
    }

    public static func encodePresetToDeepLink(_ preset: EqPreset) -> String {
        var copy = preset
        copy.isBuiltIn = false
        copy.category = "Custom"
        let payload = EquiliserPresetSharePayload(preset: copy)
        guard let compactData = try? JSONEncoder().encode(payload) else { return "" }
        let b64 = compactData.base64EncodedString()
            .replacingOccurrences(of: "+", with: "-")
            .replacingOccurrences(of: "/", with: "_")
            .replacingOccurrences(of: "=", with: "")
        return "eqpro://preset?data=\(b64)"
    }

    public static func parseIncomingPayload(_ rawInput: String, nameHint: String = "Imported Preset") throws -> MacIncomingImportResult {
        let trimmed = rawInput.trimmingCharacters(in: .whitespacesAndNewlines)
        guard !trimmed.isEmpty else {
            throw NSError(domain: "EquiliserShare", code: 1, userInfo: [NSLocalizedDescriptionKey: "Empty .eqpro or share code"])
        }

        if let b64 = extractBase64Token(from: trimmed),
           let decodedJson = decodeBase64Url(b64),
           decodedJson.trimmingCharacters(in: .whitespacesAndNewlines).hasPrefix("{") {
            return try parseJsonPayload(decodedJson, nameHint: nameHint)
        }

        if trimmed.hasPrefix("{") {
            return try parseJsonPayload(trimmed, nameHint: nameHint)
        }

        let autoEqPreset = try MacAutoEqParser.parseAutoEqText(trimmed, suggestedName: nameHint)
        return .singlePreset(sanitizeImportedPreset(autoEqPreset, fallbackName: nameHint))
    }

    private static func parseJsonPayload(_ jsonText: String, nameHint: String) throws -> MacIncomingImportResult {
        guard let data = jsonText.data(using: .utf8),
              let dict = try? JSONSerialization.jsonObject(with: data) as? [String: Any] else {
            throw NSError(domain: "EquiliserShare", code: 2, userInfo: [NSLocalizedDescriptionKey: "Malformed JSON in preset file"])
        }

        let decoder = JSONDecoder()
        if dict["preset"] != nil,
           let wrapper = try? decoder.decode(EquiliserPresetSharePayload.self, from: data) {
            return .singlePreset(sanitizeImportedPreset(wrapper.preset, fallbackName: nameHint))
        }
        if dict["customPresets"] != nil || dict["currentConfig"] != nil || dict["bluetoothBindings"] != nil,
           let backup = try? decoder.decode(EquiliserBackupPayload.self, from: data) {
            return .fullBackup(backup)
        }
        if dict["bands"] != nil,
           let direct = try? decoder.decode(EqPreset.self, from: data) {
            return .singlePreset(sanitizeImportedPreset(direct, fallbackName: nameHint))
        }
        throw NSError(domain: "EquiliserShare", code: 3, userInfo: [NSLocalizedDescriptionKey: "Unrecognized .eqpro or backup JSON schema"])
    }

    public static func sanitizeImportedPreset(_ raw: EqPreset, fallbackName: String = "Imported Preset") -> EqPreset {
        var cleanName = raw.name.trimmingCharacters(in: .whitespacesAndNewlines)
            .replacingOccurrences(of: ".eqpro", with: "")
            .replacingOccurrences(of: ".json", with: "")
        if cleanName.isEmpty {
            cleanName = fallbackName.replacingOccurrences(of: ".eqpro", with: "").replacingOccurrences(of: ".json", with: "")
        }
        if cleanName.isEmpty { cleanName = "Imported Preset" }

        let cleanBands: [EqBandConfig]
        if raw.bands.count == 10 {
            cleanBands = DspConstants.isoFrequencies.enumerated().map { idx, hz in
                let b = raw.bands[idx]
                return EqBandConfig(
                    index: idx,
                    frequencyHz: hz,
                    gainDb: b.gainDb,
                    qFactor: b.qFactor <= 0.1 ? DspConstants.defaultQFactor : b.qFactor,
                    enabled: b.enabled
                ).clamped()
            }
        } else {
            cleanBands = PersistedDspConfig.defaultFlatBands()
        }

        let cleanSub = raw.subtitle.trimmingCharacters(in: .whitespacesAndNewlines).isEmpty
            ? "Imported .eqpro 10-band custom DSP profile"
            : raw.subtitle

        return EqPreset(
            id: "custom_" + String(UUID().uuidString.prefix(8)).lowercased(),
            name: cleanName,
            subtitle: cleanSub,
            category: "Custom",
            isBuiltIn: false,
            bands: cleanBands,
            preampDb: min(max(raw.preampDb, DspConstants.minPreampDb), DspConstants.maxPreampDb),
            autoPreamp: raw.autoPreamp,
            bassBoostPercent: min(max(raw.bassBoostPercent, 0.0), 100.0),
            virtualizerPercent: min(max(raw.virtualizerPercent, 0.0), 100.0),
            limiterEnabled: raw.limiterEnabled,
            stageMode: raw.stageMode
        )
    }

    private static func extractBase64Token(from text: String) -> String? {
        if let range = text.range(of: #"eqpro://preset\?data=([A-Za-z0-9_-]+=*)"#, options: .regularExpression) {
            let sub = String(text[range])
            return sub.components(separatedBy: "data=").last
        }
        if let range = text.range(of: #"EQPRO1:([A-Za-z0-9_-]+=*)"#, options: .regularExpression) {
            let sub = String(text[range])
            return sub.components(separatedBy: "EQPRO1:").last
        }
        if !text.hasPrefix("{") && !text.contains(" ") && !text.contains("\n") && text.count > 32 {
            return text
        }
        return nil
    }

    private static func decodeBase64Url(_ token: String) -> String? {
        var std = token
            .replacingOccurrences(of: "-", with: "+")
            .replacingOccurrences(of: "_", with: "/")
        let rem = std.count % 4
        if rem > 0 {
            std += String(repeating: "=", count: 4 - rem)
        }
        guard let data = Data(base64Encoded: std) else { return nil }
        return String(data: data, encoding: .utf8)
    }
}

/// JSON-backed Community Presets repository with remote fetch, UserDefaults offline cache,
/// bundled 10-preset fallback, and local upvote/download engagement tracking.
public final class MacCommunityPresetService: @unchecked Sendable {

    public static let remoteFeedURL = URL(string: "https://raw.githubusercontent.com/akarsh-tiwari/Equiliser-pro/main/macos/Resources/community_presets.json")!
    private static let keyCachedJson = "com.equiliser.dsp.mac.community.cached_json"
    private static let keyUpvotedIds = "com.equiliser.dsp.mac.community.upvoted_ids"
    private static let keyExtraDownloadsPrefix = "com.equiliser.dsp.mac.community.extra_dl."

    public init() {}

    public func loadCachedOrBundled() -> (presets: [CommunityPresetItem], updatedAt: String) {
        if let raw = UserDefaults.standard.data(forKey: Self.keyCachedJson),
           let cached = try? JSONDecoder().decode(CommunityPresetsFeed.self, from: raw),
           !cached.presets.isEmpty {
            return (decorate(cached.presets), cached.updatedAt)
        }
        let bundled = readBundledFallbackFeed()
        return (decorate(bundled.presets), bundled.updatedAt)
    }

    public func refreshFromRemote(completion: @escaping @Sendable ([CommunityPresetItem], Bool, String) -> Void) {
        var req = URLRequest(url: Self.remoteFeedURL)
        req.timeoutInterval = 3.5
        req.setValue("application/json", forHTTPHeaderField: "Accept")
        URLSession.shared.dataTask(with: req) { [weak self] data, response, _ in
            guard let self = self else { return }
            if let http = response as? HTTPURLResponse,
               (200...299).contains(http.statusCode),
               let data = data,
               let feed = try? JSONDecoder().decode(CommunityPresetsFeed.self, from: data),
               !feed.presets.isEmpty {
                UserDefaults.standard.set(data, forKey: Self.keyCachedJson)
                let items = self.decorate(feed.presets)
                DispatchQueue.main.async {
                    completion(items, true, feed.updatedAt)
                }
                return
            }
            let fallback = self.loadCachedOrBundled()
            DispatchQueue.main.async {
                completion(fallback.presets, false, fallback.updatedAt)
            }
        }.resume()
    }

    public func toggleUpvote(presetId: String, current: [CommunityPresetItem]) -> [CommunityPresetItem] {
        var upvoted = Set(UserDefaults.standard.stringArray(forKey: Self.keyUpvotedIds) ?? [])
        let nowUpvoted: Bool
        if upvoted.contains(presetId) {
            upvoted.remove(presetId)
            nowUpvoted = false
        } else {
            upvoted.insert(presetId)
            nowUpvoted = true
        }
        UserDefaults.standard.set(Array(upvoted), forKey: Self.keyUpvotedIds)
        return current.map { item in
            guard item.id == presetId else { return item }
            var copy = item
            copy.upvotes = max(0, copy.upvotes + (nowUpvoted ? 1 : -1))
            copy.isUpvotedByUser = nowUpvoted
            return copy
        }
    }

    public func incrementDownload(presetId: String, current: [CommunityPresetItem]) -> [CommunityPresetItem] {
        let key = Self.keyExtraDownloadsPrefix + presetId
        let next = UserDefaults.standard.integer(forKey: key) + 1
        UserDefaults.standard.set(next, forKey: key)
        return current.map { item in
            guard item.id == presetId else { return item }
            var copy = item
            copy.downloads += 1
            return copy
        }
    }

    public func toEqPreset(_ item: CommunityPresetItem) -> EqPreset {
        let bands = DspConstants.isoFrequencies.enumerated().map { idx, hz in
            let gain = idx < item.bands.count ? item.bands[idx] : 0.0
            return EqBandConfig(index: idx, frequencyHz: hz, gainDb: gain, qFactor: DspConstants.defaultQFactor, enabled: true).clamped()
        }
        return EqPreset(
            id: "comm_" + String(UUID().uuidString.prefix(8)).lowercased(),
            name: item.name,
            subtitle: "\(item.author) • \(item.description)",
            category: "Custom",
            isBuiltIn: false,
            bands: bands,
            preampDb: min(max(item.preampDb, DspConstants.minPreampDb), DspConstants.maxPreampDb),
            autoPreamp: true,
            bassBoostPercent: min(max(item.bassBoostPercent, 0.0), 100.0),
            virtualizerPercent: min(max(item.virtualizerPercent, 0.0), 100.0),
            limiterEnabled: true,
            stageMode: .DUAL_PRE_POST
        )
    }

    public func encodeSubmissionJson(name: String, author: String, config: PersistedDspConfig) -> String {
        let cleanName = name.trimmingCharacters(in: .whitespacesAndNewlines)
        let cleanAuthor = author.trimmingCharacters(in: .whitespacesAndNewlines)
        let item = CommunityPresetItem(
            id: "comm_mac_" + String(UUID().uuidString.prefix(8)).lowercased(),
            name: cleanName.isEmpty ? "My Mac Studio Curve" : cleanName,
            author: cleanAuthor.isEmpty ? "@MacAudiophile" : cleanAuthor,
            description: "Submitted from Equiliser Pro for macOS — v1.1.7",
            tags: ["macOS", "10-Band", "vDSP"],
            upvotes: 1,
            downloads: 1,
            bands: config.bands.map(\.gainDb),
            preampDb: config.preampDb,
            bassBoostPercent: config.bassBoostPercent,
            virtualizerPercent: config.virtualizerPercent
        )
        let encoder = JSONEncoder()
        encoder.outputFormatting = [.prettyPrinted, .sortedKeys]
        guard let data = try? encoder.encode(item),
              let str = String(data: data, encoding: .utf8) else { return "{}" }
        return str
    }

    private func decorate(_ items: [CommunityPresetItem]) -> [CommunityPresetItem] {
        let upvoted = Set(UserDefaults.standard.stringArray(forKey: Self.keyUpvotedIds) ?? [])
        return items.map { item in
            var copy = item
            let isUp = upvoted.contains(item.id)
            let extraDl = UserDefaults.standard.integer(forKey: Self.keyExtraDownloadsPrefix + item.id)
            copy.upvotes += (isUp ? 1 : 0)
            copy.downloads += extraDl
            copy.isUpvotedByUser = isUp
            return copy
        }
    }

    private func readBundledFallbackFeed() -> CommunityPresetsFeed {
        if let url = Bundle.main.url(forResource: "community_presets", withExtension: "json"),
           let data = try? Data(contentsOf: url),
           let decoded = try? JSONDecoder().decode(CommunityPresetsFeed.self, from: data) {
            return decoded
        }
        return CommunityPresetsFeed(schemaVersion: 1, updatedAt: "2026-12-08", presets: Self.embeddedFallbackPresets)
    }

    public static let embeddedFallbackPresets: [CommunityPresetItem] = [
        CommunityPresetItem(id: "comm_bollywood_concert", name: "Bollywood Dolby Concert", author: "@AaravAudio", description: "Warm dhol sub-bass, forward Hindi playback vocals & airy string sparkle for headphones and TWS.", tags: ["Bollywood", "Vocals", "TWS"], upvotes: 1482, downloads: 6920, bands: [3.5, 4.2, 2.0, -0.5, 0.8, 2.2, 3.4, 2.8, 2.0, 2.5], preampDb: -2.0, bassBoostPercent: 28.0, virtualizerPercent: 35.0),
        CommunityPresetItem(id: "comm_sub_earthquake", name: "808 Sub-Bass Earthquake", author: "@BassHeadIN", description: "Deep clean 31–62 Hz rumble tuned for Hip-Hop, Trap & Punjabi beats without muddying vocals.", tags: ["Bass", "Hip-Hop", "Punjabi"], upvotes: 1245, downloads: 5840, bands: [6.8, 5.5, 2.6, -1.2, -0.6, 0.5, 1.8, 2.4, 2.0, 1.5], preampDb: -3.5, bassBoostPercent: 62.0, virtualizerPercent: 20.0),
        CommunityPresetItem(id: "comm_bgmi_footsteps", name: "Competitive FPS Footstep Radar", author: "@ClutchFPS", description: "Cuts explosion boom while spotlighting 2 kHz–8 kHz directional footsteps, reloads & gunfire.", tags: ["Gaming", "FPS", "Esports"], upvotes: 1109, downloads: 4910, bands: [-3.0, -2.5, -1.5, 0.0, 1.0, 2.4, 4.8, 5.2, 3.8, 1.8], preampDb: -2.0, bassBoostPercent: 0.0, virtualizerPercent: 58.0),
        CommunityPresetItem(id: "comm_harman_velvet", name: "Audiophile Harman Velvet", author: "@StudioMaster", description: "Reference-grade Harman target refinement with silky 16 kHz air and controlled low-mid punch.", tags: ["Audiophile", "Reference", "IEM"], upvotes: 984, downloads: 4230, bands: [2.2, 2.6, 1.2, -0.6, 0.0, 0.8, 1.6, 2.0, 1.4, 2.2], preampDb: -1.5, bassBoostPercent: 12.0, virtualizerPercent: 18.0),
        CommunityPresetItem(id: "comm_lofi_midnight", name: "Midnight Lo-Fi Vinyl Study", author: "@RainyBeats", description: "Relaxed fatigue-free highs with cozy analog mid-bass warmth for long coding and study sessions.", tags: ["Lo-Fi", "Chill", "Study"], upvotes: 876, downloads: 3690, bands: [2.5, 3.2, 2.4, 1.2, 0.4, -0.5, -1.4, -2.2, -3.0, -3.5], preampDb: -1.0, bassBoostPercent: 20.0, virtualizerPercent: 25.0),
        CommunityPresetItem(id: "comm_podcast_studio", name: "Crystal Podcast & Audiobook", author: "@VoiceCraft", description: "Eliminates room rumble and boosts speech intelligibility so voices sound crisp even at low volume.", tags: ["Podcast", "Voice", "Clear"], upvotes: 732, downloads: 3180, bands: [-4.5, -3.0, -1.2, 0.8, 2.2, 3.6, 4.0, 2.4, 0.5, -1.0], preampDb: -1.5, bassBoostPercent: 0.0, virtualizerPercent: 10.0),
        CommunityPresetItem(id: "comm_synthwave_neon", name: "Synthwave Neon Outrun", author: "@RetroPulse84", description: "Punchy analog kick, shimmering synth leads and wide stereo stage for electronic & EDM tracks.", tags: ["EDM", "Synthwave", "Wide"], upvotes: 688, downloads: 2840, bands: [4.5, 4.0, 1.5, -1.0, -0.5, 1.2, 2.8, 3.6, 4.2, 3.5], preampDb: -2.5, bassBoostPercent: 42.0, virtualizerPercent: 50.0),
        CommunityPresetItem(id: "comm_acoustic_unplugged", name: "Acoustic Guitar Unplugged", author: "@StringsLive", description: "Natural wood resonance and crisp finger-pluck detail for indie, folk & unplugged sessions.", tags: ["Acoustic", "Indie", "Live"], upvotes: 614, downloads: 2510, bands: [0.5, 1.4, 1.8, 1.0, 0.6, 1.5, 2.6, 3.2, 2.8, 2.0], preampDb: -1.5, bassBoostPercent: 8.0, virtualizerPercent: 32.0),
        CommunityPresetItem(id: "comm_cinema_imax", name: "IMAX Home Cinema Atmos", author: "@CineSound", description: "Deep theatre LFE sub-rumble paired with elevated center dialogue clarity for OTT movies.", tags: ["Movies", "Cinema", "OTT"], upvotes: 795, downloads: 3470, bands: [5.0, 4.2, 1.8, 0.0, 1.4, 2.8, 3.2, 2.4, 2.2, 2.8], preampDb: -2.5, bassBoostPercent: 38.0, virtualizerPercent: 64.0),
        CommunityPresetItem(id: "comm_anime_ost", name: "Anime OST & J-Rock Sparkle", author: "@KuroSound", description: "Energetic snare snap, soaring vocals and bright orchestral upper harmonics.", tags: ["Anime", "Rock", "Bright"], upvotes: 549, downloads: 2190, bands: [2.8, 3.2, 1.6, 0.2, 0.8, 2.0, 3.5, 4.0, 3.6, 3.0], preampDb: -2.0, bassBoostPercent: 22.0, virtualizerPercent: 40.0)
    ]
}

/// Tracks first-install timestamp, launch session count, one-time v1.1.7 What's New modal state,
/// and 3-day / 5+ session non-intrusive rating & feedback prompt eligibility.
public final class MacEngagementManager: @unchecked Sendable {

    public static let minDaysBeforeRating: Int64 = 3
    public static let minSessionsBeforeRating: Int = 5
    private static let millisPerDay: Int64 = 24 * 60 * 60 * 1000
    private static let snoozeDays: Int64 = 5

    private static let keyFirstInstallMs = "com.equiliser.dsp.mac.engagement.first_install_ms"
    private static let keySessionCount = "com.equiliser.dsp.mac.engagement.session_count"
    private static let keyLastSeenVersion = "com.equiliser.dsp.mac.engagement.last_seen_version"
    private static let keyRatingDoneOrDismissed = "com.equiliser.dsp.mac.engagement.rating_done"
    private static let keyRatingSnoozeUntilMs = "com.equiliser.dsp.mac.engagement.rating_snooze_ms"

    public init() {}

    @discardableResult
    public func recordSessionLaunch() -> Int {
        let nowMs = Int64(Date().timeIntervalSince1970 * 1000)
        let first = UserDefaults.standard.object(forKey: Self.keyFirstInstallMs) as? Int64 ?? 0
        if first <= 0 {
            UserDefaults.standard.set(nowMs, forKey: Self.keyFirstInstallMs)
        }
        let nextCount = UserDefaults.standard.integer(forKey: Self.keySessionCount) + 1
        UserDefaults.standard.set(nextCount, forKey: Self.keySessionCount)
        return nextCount
    }

    public var sessionCount: Int {
        UserDefaults.standard.integer(forKey: Self.keySessionCount)
    }

    public func shouldShowWhatsNewForVersion3(hasCompletedOnboarding: Bool) -> Bool {
        guard hasCompletedOnboarding else { return false }
        let lastSeen = UserDefaults.standard.integer(forKey: Self.keyLastSeenVersion)
        return lastSeen < DspConstants.appBuildVersion
    }

    public func markWhatsNewSeen() {
        UserDefaults.standard.set(DspConstants.appBuildVersion, forKey: Self.keyLastSeenVersion)
    }

    public func shouldShowRatingPrompt(hasCompletedOnboarding: Bool) -> Bool {
        guard hasCompletedOnboarding else { return false }
        if UserDefaults.standard.bool(forKey: Self.keyRatingDoneOrDismissed) { return false }
        let nowMs = Int64(Date().timeIntervalSince1970 * 1000)
        let snoozeUntil = UserDefaults.standard.object(forKey: Self.keyRatingSnoozeUntilMs) as? Int64 ?? 0
        if nowMs < snoozeUntil { return false }

        let firstInstall = UserDefaults.standard.object(forKey: Self.keyFirstInstallMs) as? Int64 ?? nowMs
        let elapsedMs = max(0, nowMs - firstInstall)
        let sessions = UserDefaults.standard.integer(forKey: Self.keySessionCount)
        return elapsedMs >= (Self.minDaysBeforeRating * Self.millisPerDay) && sessions >= Self.minSessionsBeforeRating
    }

    public func snoozeRatingPrompt() {
        let nowMs = Int64(Date().timeIntervalSince1970 * 1000)
        UserDefaults.standard.set(nowMs + Self.snoozeDays * Self.millisPerDay, forKey: Self.keyRatingSnoozeUntilMs)
    }

    public func markRatingDoneOrDismissed() {
        UserDefaults.standard.set(true, forKey: Self.keyRatingDoneOrDismissed)
    }
}
