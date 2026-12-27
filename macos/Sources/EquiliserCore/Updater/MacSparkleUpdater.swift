import Combine
import CryptoKit
import Foundation

/// Immutable release check result produced by `MacSparkleUpdaterController`.
public struct MacUpdateCheckResult: Equatable, Sendable {
    public let currentVersion: String
    public let latestVersion: String
    public let isUpdateAvailable: Bool
    public let releaseNotes: String
    public let downloadUrl: URL?
    public let expectedSha256: String?
    public let usedSparkleFramework: Bool

    public init(
        currentVersion: String,
        latestVersion: String,
        isUpdateAvailable: Bool,
        releaseNotes: String,
        downloadUrl: URL?,
        expectedSha256: String?,
        usedSparkleFramework: Bool
    ) {
        self.currentVersion = currentVersion
        self.latestVersion = latestVersion
        self.isUpdateAvailable = isUpdateAvailable
        self.releaseNotes = releaseNotes
        self.downloadUrl = downloadUrl
        self.expectedSha256 = expectedSha256
        self.usedSparkleFramework = usedSparkleFramework
    }
}

/// Pure, Sendable version comparison, Sparkle appcast XML generation, and SHA256 verification utilities.
public enum MacSparkleReleaseVerifier: Sendable {
    public static let defaultAppcastUrlString =
        "https://github.com/akarsh-tiwari/Equiliser/releases/latest/download/appcast.xml"
    public static let defaultGithubReleasesApiUrlString =
        "https://api.github.com/repos/akarsh-tiwari/Equiliser/releases/latest"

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

    public static func parseSemver(_ raw: String) -> [Int] {
        let cleaned = raw
            .trimmingCharacters(in: .whitespacesAndNewlines)
            .lowercased()
            .replacingOccurrences(of: "^v", with: "", options: .regularExpression)
            .components(separatedBy: CharacterSet(charactersIn: "-+"))
            .first ?? "0.0.0"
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

    /// Generates a Sparkle 2 compatible `appcast.xml` feed entry for automated macOS updates.
    public static func generateSparkleAppcastXml(
        version: String,
        buildNumber: String,
        dmgDownloadUrl: String,
        dmgByteLength: Int,
        edSignature: String? = nil,
        sha256Hex: String? = nil,
        pubDateRfc2822: String = "Sun, 27 Dec 2026 12:00:00 +0000"
    ) -> String {
        let edAttr = edSignature.map { " sparkle:edSignature=\"\($0)\"" } ?? ""
        var lines: [String] = [
            "<?xml version=\"1.0\" encoding=\"utf-8\"?>",
            "<rss version=\"2.0\" xmlns:sparkle=\"http://www.andymatuschak.org/xml-namespaces/sparkle\" xmlns:dc=\"http://purl.org/dc/elements/1.1/\">",
            "  <channel>",
            "    <title>Equiliser Pro for macOS</title>",
            "    <link>https://github.com/akarsh-tiwari/Equiliser/releases</link>",
            "    <description>Equiliser Pro macOS Apple Silicon updates</description>",
            "    <language>en</language>",
            "    <item>",
            "      <title>Equiliser Pro v\(version)</title>",
            "      <pubDate>\(pubDateRfc2822)</pubDate>",
            "      <sparkle:version>\(buildNumber)</sparkle:version>",
            "      <sparkle:shortVersionString>\(version)</sparkle:shortVersionString>",
            "      <sparkle:minimumSystemVersion>14.0</sparkle:minimumSystemVersion>"
        ]
        if let sha = sha256Hex {
            lines.append("      <!-- SHA256: \(sha) -->")
        }
        lines.append("      <enclosure url=\"\(dmgDownloadUrl)\" length=\"\(dmgByteLength)\" type=\"application/octet-stream\"\(edAttr) />")
        lines.append("    </item>")
        lines.append("  </channel>")
        lines.append("</rss>")
        return lines.joined(separator: "\n")
    }
}

/// Swift 6 `@MainActor` Sparkle 2 Auto-Updater Controller.
/// Uses dynamic runtime binding to `SPUStandardUpdaterController` when `Sparkle.framework` is embedded
/// in notarized `.app` bundles, and falls back seamlessly to verified GitHub Releases + SHA256 checks
/// in standalone SwiftPM builds.
@MainActor
public final class MacSparkleUpdaterController: ObservableObject {
    @Published public private(set) var isChecking: Bool = false
    @Published public private(set) var lastResult: MacUpdateCheckResult?
    @Published public private(set) var lastError: String?
    @Published public private(set) var sparkleFrameworkLoaded: Bool = false

    private var sparkleControllerObject: NSObject?
    private let session: URLSession

    public init(session: URLSession = .shared) {
        self.session = session
        self.sparkleFrameworkLoaded = Self.tryInitializeEmbeddedSparkle(storingInto: &sparkleControllerObject)
    }

    private static func tryInitializeEmbeddedSparkle(storingInto slot: inout NSObject?) -> Bool {
        // If Sparkle.framework is embedded in Contents/Frameworks, bind SPUStandardUpdaterController dynamically
        // without requiring a compile-time binary XCFramework during SwiftPM CI builds.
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

    public func checkForUpdates(currentVersion: String = DspConstants.appMarketingVersion) async -> MacUpdateCheckResult {
        if let sparkleObj = sparkleControllerObject {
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

        do {
            guard let apiUrl = URL(string: MacSparkleReleaseVerifier.defaultGithubReleasesApiUrlString) else {
                throw URLError(.badURL)
            }
            var req = URLRequest(url: apiUrl)
            req.setValue("application/vnd.github+json", forHTTPHeaderField: "Accept")
            req.setValue("EquiliserPro-macOS/\(currentVersion)", forHTTPHeaderField: "User-Agent")
            req.timeoutInterval = 12.0

            let (data, response) = try await session.data(for: req)
            guard let http = response as? HTTPURLResponse, (200...299).contains(http.statusCode) else {
                throw URLError(.badServerResponse)
            }

            guard let json = try JSONSerialization.jsonObject(with: data) as? [String: Any] else {
                throw URLError(.cannotParseResponse)
            }

            let tagName = (json["tag_name"] as? String) ?? currentVersion
            let cleanLatest = tagName.hasPrefix("v") ? String(tagName.dropFirst()) : tagName
            let notes = (json["body"] as? String) ?? ""
            let assets = (json["assets"] as? [[String: Any]]) ?? []

            let dmgAsset = assets.first { asset in
                let name = ((asset["name"] as? String) ?? "").lowercased()
                return name.hasSuffix("-macos.dmg") || name.hasSuffix(".dmg")
            }
            let dmgUrlStr = (dmgAsset?["browser_download_url"] as? String)
                ?? (json["html_url"] as? String)
            let dmgName = (dmgAsset?["name"] as? String) ?? "Equiliser-Pro-v\(cleanLatest)-macOS.dmg"

            var expectedSha: String? = nil
            if let sumsAsset = assets.first(where: { (($0["name"] as? String) ?? "") == "SHA256SUMS.txt" }),
               let sumsUrlStr = sumsAsset["browser_download_url"] as? String,
               let sumsUrl = URL(string: sumsUrlStr) {
                if let (sumsData, sumsResp) = try? await session.data(from: sumsUrl),
                   let sumsHttp = sumsResp as? HTTPURLResponse,
                   (200...299).contains(sumsHttp.statusCode),
                   let sumsText = String(data: sumsData, encoding: .utf8) {
                    expectedSha = MacSparkleReleaseVerifier.extractChecksum(from: sumsText, artifactName: dmgName)
                }
            }

            let result = MacUpdateCheckResult(
                currentVersion: currentVersion,
                latestVersion: cleanLatest,
                isUpdateAvailable: MacSparkleReleaseVerifier.isNewerVersion(candidate: cleanLatest, than: currentVersion),
                releaseNotes: notes,
                downloadUrl: dmgUrlStr.flatMap(URL.init(string:)),
                expectedSha256: expectedSha,
                usedSparkleFramework: false
            )
            lastResult = result
            return result
        } catch {
            lastError = error.localizedDescription
            let fallback = MacUpdateCheckResult(
                currentVersion: currentVersion,
                latestVersion: currentVersion,
                isUpdateAvailable: false,
                releaseNotes: "Update check unavailable offline: \(error.localizedDescription)",
                downloadUrl: URL(string: "https://github.com/akarsh-tiwari/Equiliser/releases"),
                expectedSha256: nil,
                usedSparkleFramework: false
            )
            lastResult = fallback
            return fallback
        }
    }
}
