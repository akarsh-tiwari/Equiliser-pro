import Combine
import CryptoKit
import Foundation

/// Persisted cache and notification preferences for GitHub Release update checks.
public struct MacUpdateCacheState: Codable, Equatable, Sendable {
    public var etag: String?
    public var cachedJson: String?
    public var cachedSha256Sums: String?
    public var lastCheckTimestamp: TimeInterval
    public var lastNotifiedVersion: String?
    public var notifyOnNewUpdates: Bool
    public var includePrerelease: Bool

    public init(
        etag: String? = nil,
        cachedJson: String? = nil,
        cachedSha256Sums: String? = nil,
        lastCheckTimestamp: TimeInterval = 0,
        lastNotifiedVersion: String? = nil,
        notifyOnNewUpdates: Bool = true,
        includePrerelease: Bool = false
    ) {
        self.etag = etag
        self.cachedJson = cachedJson
        self.cachedSha256Sums = cachedSha256Sums
        self.lastCheckTimestamp = lastCheckTimestamp
        self.lastNotifiedVersion = lastNotifiedVersion
        self.notifyOnNewUpdates = notifyOnNewUpdates
        self.includePrerelease = includePrerelease
    }
}

/// Minimal HTTP response used by injectable fetcher for unit testing ETag / 304 flows.
public struct MacUpdateHttpResponse: Equatable, Sendable {
    public let statusCode: Int
    public let body: Data
    public let etag: String?

    public init(statusCode: Int, body: Data, etag: String? = nil) {
        self.statusCode = statusCode
        self.body = body
        self.etag = etag
    }
}

/// Result of a cached conditional GitHub Release check.
public struct MacCachedUpdateCheckOutcome: Equatable, Sendable {
    public let result: MacUpdateCheckResult
    public let updatedCache: MacUpdateCacheState
    public let usedCache: Bool
    public let skippedAsPrereleaseOrDraft: Bool

    public init(
        result: MacUpdateCheckResult,
        updatedCache: MacUpdateCacheState,
        usedCache: Bool,
        skippedAsPrereleaseOrDraft: Bool
    ) {
        self.result = result
        self.updatedCache = updatedCache
        self.usedCache = usedCache
        self.skippedAsPrereleaseOrDraft = skippedAsPrereleaseOrDraft
    }
}

/// Immutable release check result produced by `MacSparkleUpdaterController`.
public struct MacUpdateCheckResult: Equatable, Sendable {
    public let currentVersion: String
    public let latestVersion: String
    public let isUpdateAvailable: Bool
    public let releaseNotes: String
    public let downloadUrl: URL?
    public let releasePageUrl: URL?
    public let expectedSha256: String?
    public let isPrerelease: Bool
    public let isDraft: Bool
    public let usedSparkleFramework: Bool

    public init(
        currentVersion: String,
        latestVersion: String,
        isUpdateAvailable: Bool,
        releaseNotes: String,
        downloadUrl: URL?,
        expectedSha256: String?,
        usedSparkleFramework: Bool,
        releasePageUrl: URL? = nil,
        isPrerelease: Bool = false,
        isDraft: Bool = false
    ) {
        self.currentVersion = currentVersion
        self.latestVersion = latestVersion
        self.isUpdateAvailable = isUpdateAvailable
        self.releaseNotes = releaseNotes
        self.downloadUrl = downloadUrl
        self.releasePageUrl = releasePageUrl ?? downloadUrl
        self.expectedSha256 = expectedSha256
        self.isPrerelease = isPrerelease
        self.isDraft = isDraft
        self.usedSparkleFramework = usedSparkleFramework
    }
}

/// Pure, Sendable version comparison, conditional ETag parsing, Sparkle appcast XML generation,
/// notification deduplication, and SHA256 verification utilities.
public enum MacSparkleReleaseVerifier: Sendable {
    public static let periodicIntervalSeconds: TimeInterval = 24 * 3600
    public static let defaultAppcastUrlString =
        "https://github.com/akarsh-tiwari/Equiliser-pro/releases/latest/download/appcast.xml"
    public static let defaultGithubReleasesApiUrlString =
        "https://api.github.com/repos/akarsh-tiwari/Equiliser-pro/releases/latest"
    public static let defaultReleasesPageUrlString =
        "https://github.com/akarsh-tiwari/Equiliser-pro/releases"

    /// Resolves installed app version from Info.plist (`CFBundleShortVersionString`), falling back to `DspConstants.appMarketingVersion`.
    public static func currentBundleVersion() -> String {
        if let shortVer = Bundle.main.infoDictionary?["CFBundleShortVersionString"] as? String {
            let trimmed = shortVer.trimmingCharacters(in: .whitespacesAndNewlines)
            if !trimmed.isEmpty {
                return trimmed
            }
        }
        return DspConstants.appMarketingVersion
    }

    /// Semantic version comparator returning `true` when `candidate` is strictly newer than `current`.
    public static func isNewerVersion(candidate: String, than current: String) -> Bool {
        let lhs = parseSemver(candidate)
        let rhs = parseSemver(current)
        for idx in 0..<3 {
            if lhs[idx] != rhs[idx] {
                return lhs[idx] > rhs[idx]
            }
        }
        return false
    }

    public static func normalizeVersion(_ raw: String) -> String {
        let cleaned = raw
            .trimmingCharacters(in: .whitespacesAndNewlines)
            .replacingOccurrences(of: "^[vV]", with: "", options: .regularExpression)
            .components(separatedBy: CharacterSet(charactersIn: "-+"))
            .first ?? "0.0.0"
        return cleaned.isEmpty ? "0.0.0" : cleaned
    }

    public static func parseSemver(_ raw: String) -> [Int] {
        let cleaned = normalizeVersion(raw)
        let parts = cleaned.split(separator: ".").prefix(3).map { Int($0) ?? 0 }
        return [
            parts.count > 0 ? parts[0] : 0,
            parts.count > 1 ? parts[1] : 0,
            parts.count > 2 ? parts[2] : 0
        ]
    }

    public static func sha256Hex(data: Data) -> String {
        let digest = SHA256.hash(data: data)
        return digest.map { String(format: "%02x", $0) }.joined()
    }

    public static func verifySha256(data: Data, expectedHex: String) -> Bool {
        let normalized = expectedHex.trimmingCharacters(in: .whitespacesAndNewlines).lowercased()
        guard normalized.count == 64 else { return false }
        return sha256Hex(data: data) == normalized
    }

    /// Parses a `SHA256SUMS.txt` file and returns the 64-char hex digest matching `artifactName`.
    public static func extractChecksum(from sumsText: String, artifactName: String) -> String? {
        for rawLine in sumsText.split(whereSeparator: \.isNewline) {
            let line = rawLine.trimmingCharacters(in: .whitespaces)
            guard !line.isEmpty else { continue }
            let tokens = line.split(whereSeparator: { $0 == " " || $0 == "\t" })
            guard tokens.count >= 2 else { continue }
            let hash = String(tokens[0]).lowercased()
            let file = String(tokens[1]).replacingOccurrences(of: "*", with: "")
            if hash.count == 64 && (file == artifactName || file.hasSuffix("/" + artifactName)) {
                return hash
            }
        }
        return nil
    }

    /// Summarizes release notes into 1–2 concise lines suitable for native notifications.
    public static func summarizeReleaseNotes(_ rawNotes: String, maxChars: Int = 140) -> String {
        let lines = rawNotes
            .components(separatedBy: .newlines)
            .map { line -> String in
                var trimmed = line.trimmingCharacters(in: .whitespacesAndNewlines)
                while trimmed.hasPrefix("#") || trimmed.hasPrefix("-") || trimmed.hasPrefix("*") {
                    trimmed = String(trimmed.dropFirst()).trimmingCharacters(in: .whitespaces)
                }
                return trimmed
            }
            .filter { !$0.isEmpty }
        if lines.isEmpty {
            return "A new Equiliser Pro update is available on GitHub."
        }
        let joined = lines.prefix(2).joined(separator: " • ")
        if joined.count > maxChars {
            let endIdx = joined.index(joined.startIndex, offsetBy: max(0, maxChars - 1))
            return String(joined[..<endIdx]).trimmingCharacters(in: .whitespaces) + "…"
        }
        return joined
    }

    /// Parses GitHub release JSON, skipping `draft` / `prerelease` unless `includePrerelease` is enabled.
    public static func parseReleaseJson(
        data: Data,
        currentVersion: String,
        includePrerelease: Bool = false,
        sha256SumsText: String? = nil
    ) -> (result: MacUpdateCheckResult?, dmgName: String?, sumsUrl: URL?, skipped: Bool) {
        guard let json = try? JSONSerialization.jsonObject(with: data) as? [String: Any] else {
            return (nil, nil, nil, false)
        }
        let isDraft = (json["draft"] as? Bool) ?? false
        let isPrerelease = (json["prerelease"] as? Bool) ?? false
        if isDraft || (isPrerelease && !includePrerelease) {
            return (nil, nil, nil, true)
        }

        let tagName = (json["tag_name"] as? String) ?? currentVersion
        let cleanLatest = normalizeVersion(tagName)
        let notes = (json["body"] as? String) ?? ""
        let pageUrlStr = (json["html_url"] as? String) ?? defaultReleasesPageUrlString
        let assets = (json["assets"] as? [[String: Any]]) ?? []

        let dmgAsset = assets.first { asset in
            let name = ((asset["name"] as? String) ?? "").lowercased()
            return name.hasSuffix("-macos.dmg") || name.hasSuffix(".dmg")
        }
        let dmgUrlStr = (dmgAsset?["browser_download_url"] as? String) ?? pageUrlStr
        let dmgName = (dmgAsset?["name"] as? String) ?? "Equiliser-Pro-v\(cleanLatest)-macOS.dmg"

        let sumsAsset = assets.first { (($0["name"] as? String) ?? "") == "SHA256SUMS.txt" }
        let sumsUrl = (sumsAsset?["browser_download_url"] as? String).flatMap(URL.init(string:))

        let expectedSha = sha256SumsText.flatMap {
            extractChecksum(from: $0, artifactName: dmgName)
        }

        let result = MacUpdateCheckResult(
            currentVersion: currentVersion,
            latestVersion: cleanLatest,
            isUpdateAvailable: isNewerVersion(candidate: cleanLatest, than: currentVersion),
            releaseNotes: notes,
            downloadUrl: URL(string: dmgUrlStr),
            expectedSha256: expectedSha,
            usedSparkleFramework: false,
            releasePageUrl: URL(string: pageUrlStr),
            isPrerelease: isPrerelease,
            isDraft: isDraft
        )
        return (result, dmgName, sumsUrl, false)
    }

    /// Returns `true` only when notifications are enabled, an update is strictly newer,
    /// not draft/prerelease-blocked, and not already notified for this version.
    public static func shouldNotifyForRelease(
        result: MacUpdateCheckResult,
        cache: MacUpdateCacheState
    ) -> Bool {
        guard cache.notifyOnNewUpdates else { return false }
        guard result.isUpdateAvailable else { return false }
        if result.isDraft || (result.isPrerelease && !cache.includePrerelease) {
            return false
        }
        let latest = normalizeVersion(result.latestVersion)
        let lastNotified = cache.lastNotifiedVersion.map { normalizeVersion($0) }
        return lastNotified != latest
    }

    public static func markReleaseNotified(version: String, cache: inout MacUpdateCacheState) {
        cache.lastNotifiedVersion = normalizeVersion(version)
    }

    /// Performs a conditional GitHub Release check using `ETag` / `If-None-Match` and throttle interval.
    public static func checkLatestReleaseWithCache(
        currentVersion: String,
        cache: MacUpdateCacheState,
        nowTimestamp: TimeInterval = Date().timeIntervalSince1970,
        throttleInterval: TimeInterval = periodicIntervalSeconds,
        fetcher: @Sendable (_ url: URL, _ headers: [String: String]) async throws -> MacUpdateHttpResponse
    ) async -> MacCachedUpdateCheckOutcome {
        var nextCache = cache
        let isThrottled = throttleInterval > 0 &&
            cache.lastCheckTimestamp > 0 &&
            (nowTimestamp - cache.lastCheckTimestamp) < throttleInterval &&
            cache.cachedJson != nil

        if isThrottled, let cachedJson = cache.cachedJson, let cachedData = cachedJson.data(using: .utf8) {
            let parsed = parseReleaseJson(
                data: cachedData,
                currentVersion: currentVersion,
                includePrerelease: cache.includePrerelease,
                sha256SumsText: cache.cachedSha256Sums
            )
            if parsed.skipped {
                let fallback = MacUpdateCheckResult(
                    currentVersion: currentVersion,
                    latestVersion: currentVersion,
                    isUpdateAvailable: false,
                    releaseNotes: "Latest release is a draft or prerelease and was skipped.",
                    downloadUrl: URL(string: defaultReleasesPageUrlString),
                    expectedSha256: nil,
                    usedSparkleFramework: false
                )
                return MacCachedUpdateCheckOutcome(
                    result: fallback,
                    updatedCache: nextCache,
                    usedCache: true,
                    skippedAsPrereleaseOrDraft: true
                )
            }
            if let res = parsed.result {
                return MacCachedUpdateCheckOutcome(
                    result: res,
                    updatedCache: nextCache,
                    usedCache: true,
                    skippedAsPrereleaseOrDraft: false
                )
            }
        }

        guard let apiUrl = URL(string: defaultGithubReleasesApiUrlString) else {
            let fallback = MacUpdateCheckResult(
                currentVersion: currentVersion,
                latestVersion: currentVersion,
                isUpdateAvailable: false,
                releaseNotes: "Invalid update endpoint URL.",
                downloadUrl: URL(string: defaultReleasesPageUrlString),
                expectedSha256: nil,
                usedSparkleFramework: false
            )
            return MacCachedUpdateCheckOutcome(
                result: fallback,
                updatedCache: nextCache,
                usedCache: false,
                skippedAsPrereleaseOrDraft: false
            )
        }

        var headers: [String: String] = [
            "Accept": "application/vnd.github+json",
            "User-Agent": "EquiliserPro-macOS/\(normalizeVersion(currentVersion))"
        ]
        if let etag = cache.etag, !etag.isEmpty {
            headers["If-None-Match"] = etag
        }

        do {
            let response = try await fetcher(apiUrl, headers)
            if response.statusCode == 304,
               let cachedJson = cache.cachedJson,
               let cachedData = cachedJson.data(using: .utf8) {
                nextCache.lastCheckTimestamp = nowTimestamp
                if let newEtag = response.etag, !newEtag.isEmpty {
                    nextCache.etag = newEtag
                }
                let parsed = parseReleaseJson(
                    data: cachedData,
                    currentVersion: currentVersion,
                    includePrerelease: cache.includePrerelease,
                    sha256SumsText: cache.cachedSha256Sums
                )
                if let res = parsed.result {
                    return MacCachedUpdateCheckOutcome(
                        result: res,
                        updatedCache: nextCache,
                        usedCache: true,
                        skippedAsPrereleaseOrDraft: false
                    )
                }
                return MacCachedUpdateCheckOutcome(
                    result: MacUpdateCheckResult(
                        currentVersion: currentVersion,
                        latestVersion: currentVersion,
                        isUpdateAvailable: false,
                        releaseNotes: "No newer stable release found.",
                        downloadUrl: URL(string: defaultReleasesPageUrlString),
                        expectedSha256: nil,
                        usedSparkleFramework: false
                    ),
                    updatedCache: nextCache,
                    usedCache: true,
                    skippedAsPrereleaseOrDraft: parsed.skipped
                )
            }

            guard (200...299).contains(response.statusCode) else {
                throw URLError(.badServerResponse)
            }

            nextCache.lastCheckTimestamp = nowTimestamp
            if let newEtag = response.etag, !newEtag.isEmpty {
                nextCache.etag = newEtag
            }
            nextCache.cachedJson = String(data: response.body, encoding: .utf8)

            var parsed = parseReleaseJson(
                data: response.body,
                currentVersion: currentVersion,
                includePrerelease: cache.includePrerelease,
                sha256SumsText: nil
            )
            if parsed.skipped {
                nextCache.cachedSha256Sums = nil
                return MacCachedUpdateCheckOutcome(
                    result: MacUpdateCheckResult(
                        currentVersion: currentVersion,
                        latestVersion: currentVersion,
                        isUpdateAvailable: false,
                        releaseNotes: "Latest release is a draft or prerelease and was skipped.",
                        downloadUrl: URL(string: defaultReleasesPageUrlString),
                        expectedSha256: nil,
                        usedSparkleFramework: false
                    ),
                    updatedCache: nextCache,
                    usedCache: false,
                    skippedAsPrereleaseOrDraft: true
                )
            }

            var sumsText: String? = nil
            if let sumsUrl = parsed.sumsUrl {
                if let sumsResp = try? await fetcher(sumsUrl, [
                    "Accept": "text/plain",
                    "User-Agent": "EquiliserPro-macOS/\(normalizeVersion(currentVersion))"
                ]), (200...299).contains(sumsResp.statusCode) {
                    sumsText = String(data: sumsResp.body, encoding: .utf8)
                    nextCache.cachedSha256Sums = sumsText
                    parsed = parseReleaseJson(
                        data: response.body,
                        currentVersion: currentVersion,
                        includePrerelease: cache.includePrerelease,
                        sha256SumsText: sumsText
                    )
                }
            } else {
                nextCache.cachedSha256Sums = nil
            }

            if let res = parsed.result {
                return MacCachedUpdateCheckOutcome(
                    result: res,
                    updatedCache: nextCache,
                    usedCache: false,
                    skippedAsPrereleaseOrDraft: false
                )
            }
            throw URLError(.cannotParseResponse)
        } catch {
            let fallback = MacUpdateCheckResult(
                currentVersion: currentVersion,
                latestVersion: currentVersion,
                isUpdateAvailable: false,
                releaseNotes: "Update check unavailable offline: \(error.localizedDescription)",
                downloadUrl: URL(string: defaultReleasesPageUrlString),
                expectedSha256: nil,
                usedSparkleFramework: false
            )
            return MacCachedUpdateCheckOutcome(
                result: fallback,
                updatedCache: nextCache,
                usedCache: false,
                skippedAsPrereleaseOrDraft: false
            )
        }
    }

    private static func xmlEscape(_ raw: String) -> String {
        raw.replacingOccurrences(of: "&", with: "&amp;")
            .replacingOccurrences(of: "<", with: "&lt;")
            .replacingOccurrences(of: ">", with: "&gt;")
            .replacingOccurrences(of: "\"", with: "&quot;")
            .replacingOccurrences(of: "'", with: "&apos;")
    }

    private static func currentRfc2822UtcDate() -> String {
        let formatter = DateFormatter()
        formatter.locale = Locale(identifier: "en_US_POSIX")
        formatter.timeZone = TimeZone(secondsFromGMT: 0)
        formatter.dateFormat = "EEE, dd MMM yyyy HH:mm:ss Z"
        return formatter.string(from: Date())
    }

    /// Generates a Sparkle 2 compatible `appcast.xml` feed entry for automated macOS updates.
    public static func generateSparkleAppcastXml(
        version: String,
        buildNumber: String,
        dmgDownloadUrl: String,
        dmgByteLength: Int,
        edSignature: String? = nil,
        sha256Hex: String? = nil,
        pubDateRfc2822: String? = nil
    ) -> String {
        let effectiveDate = pubDateRfc2822 ?? currentRfc2822UtcDate()
        let edAttr = edSignature.map { " sparkle:edSignature=\"\(xmlEscape($0))\"" } ?? ""
        var lines: [String] = [
            "<?xml version=\"1.0\" encoding=\"utf-8\"?>",
            "<rss version=\"2.0\" xmlns:sparkle=\"http://www.andymatuschak.org/xml-namespaces/sparkle\" xmlns:dc=\"http://purl.org/dc/elements/1.1/\">",
            "  <channel>",
            "    <title>Equiliser Pro for macOS</title>",
            "    <link>\(defaultReleasesPageUrlString)</link>",
            "    <description>Equiliser Pro macOS Apple Silicon updates</description>",
            "    <language>en</language>",
            "    <item>",
            "      <title>Equiliser Pro v\(xmlEscape(version))</title>",
            "      <pubDate>\(xmlEscape(effectiveDate))</pubDate>",
            "      <sparkle:version>\(xmlEscape(buildNumber))</sparkle:version>",
            "      <sparkle:shortVersionString>\(xmlEscape(version))</sparkle:shortVersionString>",
            "      <sparkle:minimumSystemVersion>14.2</sparkle:minimumSystemVersion>"
        ]
        if let sha = sha256Hex {
            lines.append("      <!-- SHA256: \(xmlEscape(sha)) -->")
        }
        lines.append("      <enclosure url=\"\(xmlEscape(dmgDownloadUrl))\" length=\"\(dmgByteLength)\" type=\"application/octet-stream\"\(edAttr) />")
        lines.append("    </item>")
        lines.append("  </channel>")
        lines.append("</rss>")
        return lines.joined(separator: "\n")
    }
}

/// Swift 6 `@MainActor` Sparkle 2 + Conditional GitHub Releases Auto-Updater Controller.
@MainActor
public final class MacSparkleUpdaterController: ObservableObject {
    @Published public private(set) var isChecking: Bool = false
    @Published public private(set) var lastResult: MacUpdateCheckResult?
    @Published public private(set) var lastError: String?
    @Published public private(set) var sparkleFrameworkLoaded: Bool = false
    @Published public private(set) var cacheState: MacUpdateCacheState

    private var sparkleControllerObject: NSObject?
    private let session: URLSession
    private let userDefaults: UserDefaults
    private let cacheKey: String

    public init(
        session: URLSession = .shared,
        userDefaults: UserDefaults = .standard,
        cacheKey: String = "equiliser_mac_update_cache_v1"
    ) {
        self.session = session
        self.userDefaults = userDefaults
        self.cacheKey = cacheKey
        if let data = userDefaults.data(forKey: cacheKey),
           let decoded = try? JSONDecoder().decode(MacUpdateCacheState.self, from: data) {
            self.cacheState = decoded
        } else {
            self.cacheState = MacUpdateCacheState()
        }
        self.sparkleFrameworkLoaded = Self.tryInitializeEmbeddedSparkle(storingInto: &sparkleControllerObject)
    }

    private func persistCache() {
        if let data = try? JSONEncoder().encode(cacheState) {
            userDefaults.set(data, forKey: cacheKey)
        }
    }

    public func setNotifyOnNewUpdates(_ enabled: Bool) {
        cacheState.notifyOnNewUpdates = enabled
        persistCache()
    }

    public func setIncludePrerelease(_ enabled: Bool) {
        cacheState.includePrerelease = enabled
        persistCache()
    }

    public func markVersionNotified(_ version: String) {
        var next = cacheState
        MacSparkleReleaseVerifier.markReleaseNotified(version: version, cache: &next)
        cacheState = next
        persistCache()
    }

    private static func tryInitializeEmbeddedSparkle(storingInto slot: inout NSObject?) -> Bool {
        if let frameworksUrl = Bundle.main.privateFrameworksURL {
            let sparkleBundleUrl = frameworksUrl.appendingPathComponent("Sparkle.framework")
            if FileManager.default.fileExists(atPath: sparkleBundleUrl.path),
               let bundle = Bundle(url: sparkleBundleUrl) {
                bundle.load()
            }
        }
        guard let cls = NSClassFromString("SPUStandardUpdaterController") as? NSObject.Type else {
            return false
        }
        let initSel = NSSelectorFromString("initWithStartingUpdater:updaterDelegate:userDriverDelegate:")
        let instance = cls.init()
        if instance.responds(to: initSel) {
            slot = instance
            return true
        }
        return false
    }

    public func checkForUpdates(
        currentVersion: String = MacSparkleReleaseVerifier.currentBundleVersion(),
        throttleInterval: TimeInterval = 0,
        openSparkleIfPresent: Bool = true
    ) async -> MacUpdateCheckResult {
        if openSparkleIfPresent, let sparkleObj = sparkleControllerObject {
            let sel = NSSelectorFromString("checkForUpdates:")
            if sparkleObj.responds(to: sel) {
                _ = sparkleObj.perform(sel, with: nil)
                let res = MacUpdateCheckResult(
                    currentVersion: currentVersion,
                    latestVersion: currentVersion,
                    isUpdateAvailable: false,
                    releaseNotes: "Sparkle updater dialog opened.",
                    downloadUrl: URL(string: MacSparkleReleaseVerifier.defaultAppcastUrlString),
                    expectedSha256: nil,
                    usedSparkleFramework: true
                )
                lastResult = res
                return res
            }
        }

        isChecking = true
        lastError = nil
        defer { isChecking = false }

        let urlSession = session
        let outcome = await MacSparkleReleaseVerifier.checkLatestReleaseWithCache(
            currentVersion: currentVersion,
            cache: cacheState,
            throttleInterval: throttleInterval
        ) { url, headers in
            var req = URLRequest(url: url)
            for (k, v) in headers {
                req.setValue(v, forHTTPHeaderField: k)
            }
            req.timeoutInterval = 12.0
            let (data, response) = try await urlSession.data(for: req)
            let http = response as? HTTPURLResponse
            let code = http?.statusCode ?? 0
            let etag = http?.value(forHTTPHeaderField: "ETag")
            return MacUpdateHttpResponse(statusCode: code, body: data, etag: etag)
        }

        cacheState = outcome.updatedCache
        persistCache()
        lastResult = outcome.result
        if outcome.result.releaseNotes.hasPrefix("Update check unavailable offline:") {
            lastError = outcome.result.releaseNotes
        }
        return outcome.result
    }
}
