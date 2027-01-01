import AppKit
import AVFoundation
import Combine
import EquiliserCore
import Foundation
import ServiceManagement
import SwiftUI
import UniformTypeIdentifiers
import UserNotifications

public struct MacThemeTokens {
    public let theme: AppBackgroundTheme
    public let bgTop: Color
    public let bgBottom: Color
    public let cardSurface: Color
    public let elevatedSurface: Color
    public let borderSubtle: Color
    public let accentPrimary: Color
    public let accentSecondary: Color
    public let textPrimary: Color
    public let textSecondary: Color
    public let isLight: Bool
    public let isFrostedGlass: Bool

    public static func argbToColor(_ argb: Int64) -> Color {
        let r = Double((argb >> 16) & 0xFF) / 255.0
        let g = Double((argb >> 8) & 0xFF) / 255.0
        let b = Double(argb & 0xFF) / 255.0
        return Color(red: r, green: g, blue: b)
    }

    public static func colorToArgb(_ color: Color) -> Int64 {
        let ns = NSColor(color).usingColorSpace(.sRGB) ?? NSColor.cyan
        let r = Int64(round(min(max(ns.redComponent, 0), 1) * 255.0))
        let g = Int64(round(min(max(ns.greenComponent, 0), 1) * 255.0))
        let b = Int64(round(min(max(ns.blueComponent, 0), 1) * 255.0))
        return 0xFF000000 | (r << 16) | (g << 8) | b
    }

    public static func resolve(_ config: PersistedDspConfig) -> MacThemeTokens {
        switch config.backgroundTheme {
        case .STUDIO_OBSIDIAN:
            return MacThemeTokens(
                theme: .STUDIO_OBSIDIAN,
                bgTop: Color(red: 0.035, green: 0.043, blue: 0.059),
                bgBottom: Color(red: 0.035, green: 0.043, blue: 0.059),
                cardSurface: Color(red: 0.071, green: 0.086, blue: 0.122),
                elevatedSurface: Color(red: 0.098, green: 0.122, blue: 0.173),
                borderSubtle: Color(red: 0.137, green: 0.169, blue: 0.227),
                accentPrimary: Color(red: 1.0, green: 0.478, blue: 0.184),
                accentSecondary: Color(red: 0.078, green: 0.722, blue: 0.651),
                textPrimary: Color(red: 0.945, green: 0.961, blue: 0.976),
                textSecondary: Color(red: 0.620, green: 0.678, blue: 0.761),
                isLight: false,
                isFrostedGlass: false
            )
        case .AMOLED_PITCH_BLACK:
            return MacThemeTokens(
                theme: .AMOLED_PITCH_BLACK,
                bgTop: Color(red: 0.086, green: 0.086, blue: 0.094),
                bgBottom: Color(red: 0.086, green: 0.086, blue: 0.094),
                cardSurface: Color(red: 0.118, green: 0.118, blue: 0.129),
                elevatedSurface: Color(red: 0.165, green: 0.165, blue: 0.184),
                borderSubtle: Color(red: 0.210, green: 0.210, blue: 0.235),
                accentPrimary: Color(red: 1.0, green: 0.333, blue: 0.133),
                accentSecondary: Color(red: 1.0, green: 0.45, blue: 0.24),
                textPrimary: .white,
                textSecondary: Color.white.opacity(0.68),
                isLight: false,
                isFrostedGlass: false
            )
        case .FROSTED_TRANSLUCENT_GLASS:
            return MacThemeTokens(
                theme: .FROSTED_TRANSLUCENT_GLASS,
                bgTop: Color.clear,
                bgBottom: Color.clear,
                cardSurface: Color.white.opacity(0.05),
                elevatedSurface: Color.white.opacity(0.085),
                borderSubtle: Color.white.opacity(0.13),
                accentPrimary: Color(red: 0.22, green: 0.83, blue: 1.0),
                accentSecondary: Color(red: 0.36, green: 0.90, blue: 0.69),
                textPrimary: .white,
                textSecondary: Color.white.opacity(0.72),
                isLight: false,
                isFrostedGlass: true
            )
        case .MIDNIGHT_CYBERPUNK_NEON:
            return MacThemeTokens(
                theme: .MIDNIGHT_CYBERPUNK_NEON,
                bgTop: Color(red: 0.043, green: 0.020, blue: 0.094),
                bgBottom: Color(red: 0.118, green: 0.031, blue: 0.212),
                cardSurface: Color(red: 0.082, green: 0.047, blue: 0.157).opacity(0.90),
                elevatedSurface: Color(red: 0.130, green: 0.075, blue: 0.235),
                borderSubtle: Color(red: 0.48, green: 0.22, blue: 0.80).opacity(0.45),
                accentPrimary: Color(red: 1.0, green: 0.18, blue: 0.58),
                accentSecondary: Color(red: 0.0, green: 0.94, blue: 1.0),
                textPrimary: Color(red: 0.98, green: 0.95, blue: 1.0),
                textSecondary: Color(red: 0.78, green: 0.68, blue: 0.92),
                isLight: false,
                isFrostedGlass: false
            )
        case .WARM_STUDIO_AMBER:
            return MacThemeTokens(
                theme: .WARM_STUDIO_AMBER,
                bgTop: Color(red: 0.071, green: 0.047, blue: 0.024),
                bgBottom: Color(red: 0.118, green: 0.075, blue: 0.039),
                cardSurface: Color(red: 0.110, green: 0.078, blue: 0.047),
                elevatedSurface: Color(red: 0.157, green: 0.110, blue: 0.067),
                borderSubtle: Color(red: 0.55, green: 0.36, blue: 0.18).opacity(0.42),
                accentPrimary: Color(red: 1.0, green: 0.70, blue: 0.0),
                accentSecondary: Color(red: 1.0, green: 0.43, blue: 0.25),
                textPrimary: Color(red: 1.0, green: 0.96, blue: 0.90),
                textSecondary: Color(red: 0.80, green: 0.70, blue: 0.58),
                isLight: false,
                isFrostedGlass: false
            )
        case .MINIMALIST_LIGHT_SILVER:
            return MacThemeTokens(
                theme: .MINIMALIST_LIGHT_SILVER,
                bgTop: Color(red: 0.949, green: 0.961, blue: 0.976),
                bgBottom: Color(red: 0.894, green: 0.922, blue: 0.953),
                cardSurface: Color.white.opacity(0.90),
                elevatedSurface: Color(red: 0.92, green: 0.945, blue: 0.975),
                borderSubtle: Color(red: 0.74, green: 0.80, blue: 0.87),
                accentPrimary: Color(red: 0.0, green: 0.40, blue: 0.90),
                accentSecondary: Color(red: 0.0, green: 0.60, blue: 0.41),
                textPrimary: Color(red: 0.07, green: 0.11, blue: 0.16),
                textSecondary: Color(red: 0.26, green: 0.33, blue: 0.42),
                isLight: true,
                isFrostedGlass: false
            )
        case .CUSTOM_GRADIENT:
            let topC = argbToColor(config.customBackgroundPrimaryArgb)
            let botC = config.customBackgroundSolidOnly ? topC : argbToColor(config.customBackgroundSecondaryArgb)
            let accC = argbToColor(config.customThemeAccentArgb)
            let r = Double((config.customBackgroundPrimaryArgb >> 16) & 0xFF) / 255.0
            let g = Double((config.customBackgroundPrimaryArgb >> 8) & 0xFF) / 255.0
            let b = Double(config.customBackgroundPrimaryArgb & 0xFF) / 255.0
            let lum = 0.2126 * r + 0.7152 * g + 0.0722 * b
            let light = lum > 0.52
            let nsAcc = NSColor(accC).usingColorSpace(.sRGB) ?? NSColor.cyan
            let compHue = fmod(nsAcc.hueComponent + 0.10, 1.0)
            let secNs = NSColor(hue: compHue, saturation: max(nsAcc.saturationComponent, 0.55), brightness: max(nsAcc.brightnessComponent, 0.82), alpha: 1.0)
            return MacThemeTokens(
                theme: .CUSTOM_GRADIENT,
                bgTop: topC,
                bgBottom: botC,
                cardSurface: light ? Color.white.opacity(0.84) : Color.white.opacity(0.065),
                elevatedSurface: light ? Color.black.opacity(0.05) : Color.white.opacity(0.11),
                borderSubtle: accC.opacity(light ? 0.32 : 0.35),
                accentPrimary: accC,
                accentSecondary: Color(secNs),
                textPrimary: light ? Color(red: 0.07, green: 0.11, blue: 0.16) : .white,
                textSecondary: light ? Color(red: 0.26, green: 0.33, blue: 0.42) : Color.white.opacity(0.72),
                isLight: light,
                isFrostedGlass: false
            )
        }
    }
}

/// Isolated ObservableObject for visualizer and edge-glow telemetry updates.
@MainActor
public final class VisualizerModel: ObservableObject {
    @Published public var frame: VisualizerFrame = VisualizerFrame()
}

private struct CurveRevertSnapshot: Equatable {
    let activePresetId: String
    let isModifiedFromPreset: Bool
    let bands: [EqBandConfig]
    let preampDb: Double
    let autoPreamp: Bool
    let bassBoostPercent: Double
    let virtualizerPercent: Double
    let speakerHighPassHz: Double
    let autoEqProfileId: String?
    let nightModeEnabled: Bool
}

@MainActor
public final class EquiliserStore: ObservableObject {

    @Published public private(set) var config: PersistedDspConfig
    @Published public private(set) var connectedOutput: ConnectedMacOutput = ConnectedMacOutput()
    public let visualizerModel = VisualizerModel()
    @Published public var selectedBandIndex: Int = 1
    @Published public var workspaceTab: StudioWorkspaceTab = .home
    @Published public var bannerMessage: String?
    @Published public private(set) var isPlayingReferenceFile: Bool = false
    @Published public private(set) var isPlayingOnboardingSample: Bool = false
    @Published public private(set) var isSystemLoopbackActive: Bool = false
    @Published public private(set) var isAutoIdleSleeping: Bool = false
    @Published public private(set) var isSilenceGateSleeping: Bool = false
    @Published public private(set) var isAppNapActive: Bool = true
    @Published public private(set) var loadedTrackTitle: String?
    @Published public private(set) var availableDevices: [AudioDeviceDescriptor] = []
    @Published public private(set) var activeAudioProcesses: [AudioAppProcessInfo] = []
    @Published public private(set) var physicalOutputOptions: [(uid: String, name: String)] = []
    @Published public private(set) var adaptiveModeLabel: String = "Studio Reference Baseline"

    // Automation & Live Context Status
    @Published public private(set) var isCallClarityActive: Bool = false
    @Published public private(set) var activeCallAppName: String? = nil
    @Published public private(set) var isBluetoothAutoPresetActive: Bool = false
    @Published public private(set) var activePerAppProfileBanner: String? = nil

    // Sleep Timer State (15 / 30 / 60 / Custom min with 15s smooth fade-out)
    @Published public private(set) var sleepRemainingSeconds: Int = 0
    @Published public private(set) var sleepTotalSeconds: Int = 0
    @Published public private(set) var isSleepFadingOut: Bool = false

    // Community Presets Hub State
    @Published public private(set) var communityPresets: [CommunityPresetItem] = []
    @Published public private(set) var isCommunityFromLiveNetwork: Bool = false
    @Published public private(set) var communityUpdatedAt: String = "2026-12-08"

    // Modals & Engagement Prompts
    @Published public var showSetupGuideSheet: Bool = false
    @Published public var setupGuideHighlightPermission: Bool = false
    @Published public var showOnboardingModal: Bool = false
    @Published public var showWhatsNewModal: Bool = false
    @Published public var aiAdaptiveEnabled: Bool = UserDefaults.standard.bool(forKey: "equiliser_mac_ai_adaptive_enabled_v103")
    @Published public var aiDetectedClass: MacAudioContentClass = .vocalsBollywood
    @Published public var aiConfidence: Double = 0.0
    public let aiClassifier = MacAiAudioClassifier()
    public let audioFeatureExtractor = MacAudioFeatureExtractor()
    public let aiPersonalizationEngine = MacAdaptivePersonalizationEngine()
    public let backgroundAiCoordinator = MacBackgroundAiCoordinator()
    public let neuralV2Engine = MacLiteRtV2NeuralEngine()
    public let zeroFeelMorpher = MacZeroFeelAutoPilotMorpher()
    public let aiProfileStore = MacAiProfileIsolationStore()
    public let trackSmartMemory = MacTrackSmartMemory()

    @Published public private(set) var earHealthSplDbA: Double = 62.0
    @Published public private(set) var earHealthDailyDosePercent: Double = 0.0
    @Published public private(set) var earHealthRisk: MacEarHealthRiskLevel = .safe
    @Published public private(set) var lanPairingPin: String = MacLanStudioProtocol.generateSixDigitPin()
    @Published public private(set) var lastQrExportCode: String = ""
    @Published public private(set) var watchPartyClockSync: MacWatchPartyClockSync = MacWatchPartyClockSync(offsetUs: 0, rttUs: 0)
    @Published public private(set) var lastEncryptedCloudEnvelope: String = ""
    @Published public private(set) var neuralV2StatusSummary: String = "Manual Custom • AI Standby"

    public func setAiControlMode(_ mode: MacAiControlMode) {
        aiProfileStore.setMode(mode)
        if mode == .manualCustom {
            let currentGains = config.bands.map(\.gainDb)
            aiProfileStore.saveManualPreset(
                MacEqProPresetFile(
                    id: config.activePresetId,
                    name: activePreset?.name ?? "Custom",
                    bandsDb: currentGains,
                    preampDb: config.preampDb,
                    lockedAgainstAi: true
                )
            )
            audioEngine.clearAdaptiveBandOffsets()
            zeroFeelMorpher.reset()
            aiAdaptiveEnabled = false
            neuralV2StatusSummary = "Manual Custom • Locked Against AI"
        } else {
            aiAdaptiveEnabled = true
            neuralV2StatusSummary = mode == .autonomousAiAutopilot
                ? "Autonomous AI Auto-Pilot (\(neuralV2Engine.backend.displayLabel))"
                : "Hybrid Guided AI (\(neuralV2Engine.backend.displayLabel))"
        }
        UserDefaults.standard.set(aiAdaptiveEnabled, forKey: "equiliser_mac_ai_adaptive_enabled_v103")
        persistAndSync { cfg in
            cfg.aiControlMode = mode
            cfg.autoGenrePresetMode = (mode != .manualCustom)
        }
    }

    public func toggleAiAdaptiveEq(_ enabled: Bool) {
        aiAdaptiveEnabled = enabled
        UserDefaults.standard.set(enabled, forKey: "equiliser_mac_ai_adaptive_enabled_v103")
        if !enabled {
            aiClassifier.reset()
            zeroFeelMorpher.reset()
            audioEngine.clearAdaptiveBandOffsets()
            aiProfileStore.setMode(.manualCustom)
            aiConfidence = 0.0
            neuralV2StatusSummary = "Manual Custom • AI Standby"
            persistAndSync { cfg in
                cfg.aiControlMode = .manualCustom
                cfg.autoGenrePresetMode = false
            }
        } else {
            let nextMode: MacAiControlMode = config.aiControlMode == .manualCustom ? .hybridGuidedAi : config.aiControlMode
            aiProfileStore.setMode(nextMode)
            neuralV2StatusSummary = "\(nextMode.rawValue) • \(neuralV2Engine.backend.displayLabel)"
            persistAndSync { cfg in
                cfg.aiControlMode = nextMode
                cfg.autoGenrePresetMode = true
            }
        }
        bannerMessage = enabled
            ? "AI Adaptive EQ ON — LiteRT v2 Multi-Head + 8-genre 3.0s debounce active"
            : "AI Adaptive EQ OFF"
    }

    public func resetAiPersonalization() {
        aiPersonalizationEngine.resetAll()
        aiClassifier.reset()
        zeroFeelMorpher.reset()
        audioEngine.clearAdaptiveBandOffsets()
        aiConfidence = 0.0
        bannerMessage = "AI personalization offsets reset to flat defaults"
    }
    @Published public var showRatingBanner: Bool = false
    @Published public var showVolumeBoostWarningAlert: Bool = false

    private var pendingVolumeBoostPercent: Double = 100.0
    private var preBluetoothSnapshot: CurveRevertSnapshot? = nil
    private var prePerAppSnapshot: CurveRevertSnapshot? = nil
    private var currentForegroundBoundAppId: String? = nil
    private var callReleaseCounter: Int = 0

    private var audioEngine: CoreAudioSystemEngine!
    private let hotkeyManager = GlobalHotkeyManager()
    private let hotkeyHudController = MacGlobalHotkeyHudController()
    private let communityService = MacCommunityPresetService()
    public let engagementManager = MacEngagementManager()
    public let sparkleUpdater = MacSparkleUpdaterController()
    @Published public private(set) var updateStatusSummary: String? = nil
    @Published public private(set) var hasPendingUpdate: Bool = false
    @Published public private(set) var pendingUpdateResult: MacUpdateCheckResult? = nil
    @Published public var notifyOnNewUpdates: Bool = true
    private var updateActivityScheduler: NSBackgroundActivityScheduler? = nil

    public func setNotifyOnNewUpdates(_ enabled: Bool) {
        notifyOnNewUpdates = enabled
        sparkleUpdater.setNotifyOnNewUpdates(enabled)
        if enabled {
            startBackgroundUpdateScheduler()
            requestUpdateNotificationPermissionIfNeeded()
        } else {
            updateActivityScheduler?.invalidate()
            updateActivityScheduler = nil
        }
    }

    private func requestUpdateNotificationPermissionIfNeeded() {
        guard Bundle.main.bundleIdentifier != nil else { return }
        UNUserNotificationCenter.current().getNotificationSettings { settings in
            if settings.authorizationStatus == .notDetermined {
                UNUserNotificationCenter.current().requestAuthorization(options: [.alert, .sound]) { _, _ in }
            }
        }
    }

    private func postMacUpdateNotificationIfAllowed(result: MacUpdateCheckResult) {
        guard MacSparkleReleaseVerifier.shouldNotifyForRelease(result: result, cache: sparkleUpdater.cacheState) else {
            return
        }
        guard Bundle.main.bundleIdentifier != nil else { return }
        let latestVersion = result.latestVersion
        let releaseSummary = MacSparkleReleaseVerifier.summarizeReleaseNotes(result.releaseNotes)
        let downloadUrlString = result.downloadUrl?.absoluteString
        let center = UNUserNotificationCenter.current()
        center.getNotificationSettings { [weak self] settings in
            guard settings.authorizationStatus == .authorized || settings.authorizationStatus == .provisional else {
                return
            }
            let content = UNMutableNotificationContent()
            content.title = "Equiliser Pro v\(latestVersion) Available"
            content.body = releaseSummary
            content.sound = .default
            if let urlStr = downloadUrlString {
                content.userInfo = ["downloadUrl": urlStr]
            }
            let req = UNNotificationRequest(
                identifier: "equiliser_update_\(latestVersion)",
                content: content,
                trigger: nil
            )
            center.add(req) { error in
                guard error == nil else { return }
                Task { @MainActor [weak self] in
                    self?.sparkleUpdater.markVersionNotified(latestVersion)
                }
            }
        }
    }

    private func startBackgroundUpdateScheduler() {
        guard notifyOnNewUpdates else { return }
        guard updateActivityScheduler == nil else { return }
        let scheduler = NSBackgroundActivityScheduler(identifier: "com.equiliser.dsp.mac.updatecheck")
        scheduler.repeats = true
        scheduler.interval = MacSparkleReleaseVerifier.periodicIntervalSeconds
        scheduler.tolerance = 3600
        scheduler.qualityOfService = .utility
        scheduler.schedule { [weak self] completion in
            Task { @MainActor in
                guard let self = self else {
                    completion(.finished)
                    return
                }
                if !self.isDisplayAwake || !self.notifyOnNewUpdates {
                    completion(.deferred)
                    return
                }
                let res = await self.sparkleUpdater.checkForUpdates(
                    currentVersion: MacSparkleReleaseVerifier.currentBundleVersion(),
                    throttleInterval: MacSparkleReleaseVerifier.periodicIntervalSeconds,
                    openSparkleIfPresent: false
                )
                if res.isUpdateAvailable {
                    self.hasPendingUpdate = true
                    self.pendingUpdateResult = res
                    self.updateStatusSummary = "v\(res.latestVersion) available"
                    self.postMacUpdateNotificationIfAllowed(result: res)
                }
                completion(.finished)
            }
        }
        updateActivityScheduler = scheduler
    }

    public func openPendingUpdateDownload() {
        if let res = pendingUpdateResult, let url = res.downloadUrl ?? res.releasePageUrl {
            NSWorkspace.shared.open(url)
            hasPendingUpdate = false
        } else {
            checkForUpdatesViaSparkle()
        }
    }

    public func checkForUpdatesViaSparkle() {
        bannerMessage = "Checking for Equiliser Pro macOS updates..."
        Task { @MainActor in
            let res = await sparkleUpdater.checkForUpdates(
                currentVersion: MacSparkleReleaseVerifier.currentBundleVersion(),
                throttleInterval: 0,
                openSparkleIfPresent: true
            )
            if res.usedSparkleFramework {
                updateStatusSummary = "Sparkle updater active"
                bannerMessage = "Sparkle auto-updater checked feed"
            } else if res.isUpdateAvailable {
                hasPendingUpdate = true
                pendingUpdateResult = res
                updateStatusSummary = "v\(res.latestVersion) available"
                let shaNote = res.expectedSha256.map { " • SHA256: \($0.prefix(12))…" } ?? ""
                bannerMessage = "Update v\(res.latestVersion) available\(shaNote)"
                if let url = res.downloadUrl ?? res.releasePageUrl {
                    NSWorkspace.shared.open(url)
                }
            } else {
                hasPendingUpdate = false
                pendingUpdateResult = nil
                updateStatusSummary = "Up to date (v\(res.currentVersion))"
                bannerMessage = "Equiliser Pro v\(res.currentVersion) is up to date"
            }
        }
    }

    private var displayTimer: Timer?
    private var automationMonitorTimer: Timer?
    private var sleepTimer: Timer?
    private var sleepEndDate: Date? = nil
    private var currentTimerMode: Int = 0
    private var isDisplayAwake: Bool = true
    private var isMenuBarPopoverVisible: Bool = false
    private let configFileURL: URL

    private var autoEmaSub: Float = 0.20
    private var autoEmaMidBass: Float = 0.20
    private var autoEmaVocal: Float = 0.22
    private var autoEmaPresence: Float = 0.20
    private var autoEmaAir: Float = 0.18
    private var autoEmaRms: Float = 0.30
    private var autoEmaCrest: Float = 0.30
    private var autoEmaCentroid: Float = 0.45
    private var autoInitialized: Bool = false
    private var autoTickCounter: Int = 0
    private var silentLoopbackFrameCount: Int = 0
    private var pendingAutoPresetId: String?
    private var pendingAutoPresetVotes: Int = 0
    private var pendingAutoPresetSince: TimeInterval?

    public var themeTokens: MacThemeTokens {
        MacThemeTokens.resolve(config)
    }

    public func tr(_ key: String) -> String {
        MacL10n.tr(key, language: config.appLanguage)
    }

    public var allPresets: [EqPreset] {
        MacBuiltInPresets.all + config.customPresets
    }

    public var activePreset: EqPreset? {
        if isCallClarityActive {
            return MacBuiltInPresets.findById("call_voice_clarity")
        }
        return MacBuiltInPresets.findById(config.activePresetId)
            ?? config.customPresets.first { $0.id == config.activePresetId }
    }

    public var displayBands: [EqBandConfig] {
        if isCallClarityActive, let callPreset = MacBuiltInPresets.findById("call_voice_clarity") {
            return callPreset.bands
        }
        return config.bands
    }

    public var effectivePreampDb: Double {
        BiquadTransferMath.effectivePreampDb(
            manualPreampDb: config.preampDb,
            autoPreamp: config.autoPreamp,
            bands: displayBands,
            bassBoostPercent: isCallClarityActive ? 0.0 : config.bassBoostPercent,
            autoEqProfileId: config.autoEqProfileId
        )
    }

    public var maxBoostDb: Double {
        BiquadTransferMath.maxPositivePeakDb(
            bands: displayBands,
            bassBoostPercent: isCallClarityActive ? 0.0 : config.bassBoostPercent,
            autoEqProfileId: config.autoEqProfileId
        )
    }

    public var netPeakDb: Double {
        effectivePreampDb + maxBoostDb
    }

    public var sleepFormattedRemaining: String {
        guard sleepRemainingSeconds > 0 else { return tr("sleep_off") }
        let hrs = sleepRemainingSeconds / 3600
        let mins = (sleepRemainingSeconds % 3600) / 60
        let secs = sleepRemainingSeconds % 60
        if hrs > 0 {
            return String(format: "%d:%02d:%02d", hrs, mins, secs)
        }
        return String(format: "%02d:%02d", mins, secs)
    }

    public init() {
        let appSupport = FileManager.default.urls(for: .applicationSupportDirectory, in: .userDomainMask).first
            ?? URL(fileURLWithPath: NSHomeDirectory()).appendingPathComponent("Library/Application Support")
        let folder = appSupport.appendingPathComponent("EquiliserDSP", isDirectory: true)
        try? FileManager.default.createDirectory(at: folder, withIntermediateDirectories: true)
        self.configFileURL = folder.appendingPathComponent("config_v3.json")
        let v23URL = folder.appendingPathComponent("config_v2_3.json")
        let v22URL = folder.appendingPathComponent("config_v2_2.json")

        if let data = try? Data(contentsOf: configFileURL),
           let decoded = try? JSONDecoder().decode(PersistedDspConfig.self, from: data) {
            self.config = Self.sanitized(decoded)
        } else if let v23Data = try? Data(contentsOf: v23URL),
                  var migrated = try? JSONDecoder().decode(PersistedDspConfig.self, from: v23Data) {
            migrated.permanentBackgroundMode = true
            migrated.idleAutoSuspendMinutes = 15
            self.config = Self.sanitized(migrated)
        } else if let v22Data = try? Data(contentsOf: v22URL),
                  var migrated = try? JSONDecoder().decode(PersistedDspConfig.self, from: v22Data) {
            migrated.permanentBackgroundMode = true
            migrated.idleAutoSuspendMinutes = 15
            self.config = Self.sanitized(migrated)
        } else {
            let m4Preset = MacBuiltInPresets.findById("m4_air_speakers_master") ?? MacBuiltInPresets.all[0]
            self.config = PersistedDspConfig(
                activePresetId: m4Preset.id,
                bands: m4Preset.bands,
                preampDb: m4Preset.preampDb,
                autoPreamp: m4Preset.autoPreamp,
                bassBoostPercent: m4Preset.bassBoostPercent,
                virtualizerPercent: m4Preset.virtualizerPercent,
                limiterEnabled: m4Preset.limiterEnabled,
                stageMode: m4Preset.stageMode
            )
        }

        if #available(macOS 13.0, *) {
            if SMAppService.mainApp.status == .enabled {
                self.config.launchAtLogin = true
            }
        }

        _ = engagementManager.recordSessionLaunch()
        let initialCommunity = communityService.loadCachedOrBundled()
        self.communityPresets = initialCommunity.presets
        self.communityUpdatedAt = initialCommunity.updatedAt

        self.audioEngine = CoreAudioSystemEngine { [weak self] newOutput in
            Task { @MainActor in
                self?.handleOutputRouteChange(newOutput)
            }
        }
        self.audioEngine.onIdleSleepChanged = { [weak self] sleeping in
            Task { @MainActor in
                guard let self = self else { return }
                self.isAutoIdleSleeping = sleeping
                if sleeping {
                    self.isAppNapActive = true
                    self.isSilenceGateSleeping = true
                    self.visualizerModel.frame = VisualizerFrame()
                }
                self.reconcileDisplayTimer()
                self.reconcileAutomationMonitor()
            }
        }
        self.audioEngine.onAudioProcessesChanged = { [weak self] in
            Task { @MainActor in
                guard let self = self else { return }
                self.activeAudioProcesses = self.audioEngine.listActiveAudioProcesses()
                self.evaluateCallClarityAndPerAppProfiles()
                self.reconcileAutomationMonitor()
                self.reconcileDisplayTimer()
            }
        }
        self.audioEngine.onTapHealthFailure = { [weak self] message in
            Task { @MainActor in
                guard let self = self else { return }
                self.isSystemLoopbackActive = false
                self.setupGuideHighlightPermission = true
                self.showSetupGuideSheet = true
                self.reconcileDisplayTimer()
                self.bannerMessage = message
            }
        }
        self.audioEngine.onAudioCapturePermissionRequired = { [weak self] in
            Task { @MainActor in
                guard let self = self else { return }
                self.bannerMessage = "DSP waiting for live audio — if Mac sound is silent, enable 'System Audio Recording Only' & relaunch Equiliser Pro."
            }
        }
        self.audioEngine.onActiveAudioSignalConfirmed = { [weak self] in
            Task { @MainActor in
                guard let self = self else { return }
                self.setupGuideHighlightPermission = false
                if let msg = self.bannerMessage, msg.localizedCaseInsensitiveContains("Audio Recording") {
                    self.bannerMessage = "Driverless CoreAudio Process Tap Active (Live Signal Flowing)"
                }
            }
        }

        let currentOut = audioEngine.inspectCurrentOutput()
        self.connectedOutput = currentOut
        self.availableDevices = audioEngine.listAudioDevices()
        self.physicalOutputOptions = audioEngine.listPhysicalOutputDevices()
        self.activeAudioProcesses = audioEngine.listActiveAudioProcesses()
        if config.autoGenrePresetMode {
            self.adaptiveModeLabel = "Auto • Listening..."
        }
        syncEffectiveEngineParameters()
        registerHotkeys()
        self.notifyOnNewUpdates = sparkleUpdater.cacheState.notifyOnNewUpdates
        startAutomationMonitor()
        reconcileDisplayTimer()
        refreshCommunityPresets()
        startBackgroundUpdateScheduler()
        if self.notifyOnNewUpdates {
            requestUpdateNotificationPermissionIfNeeded()
        }

        // First-install onboarding vs What's New vs Delayed 3d/5-session Rating.
        Task { @MainActor [weak self] in
            try? await Task.sleep(nanoseconds: 350_000_000)
            guard let self = self else { return }
            if !self.config.hasCompletedOnboarding {
                self.showOnboardingModal = true
            } else if self.engagementManager.shouldShowWhatsNewForVersion3(hasCompletedOnboarding: true) {
                self.showWhatsNewModal = true
            } else if self.engagementManager.shouldShowRatingPrompt(hasCompletedOnboarding: true) {
                self.showRatingBanner = true
            }
        }
    }

    private static func sanitized(_ raw: PersistedDspConfig) -> PersistedDspConfig {
        var copy = raw
        if copy.bands.count != 10 {
            copy.bands = PersistedDspConfig.defaultFlatBands()
        } else {
            copy.bands = copy.bands.enumerated().map { idx, b in
                var item = b
                item.index = idx
                return item.clamped()
            }
        }
        copy.activePresetId = MacBuiltInPresets.resolveCanonicalId(copy.activePresetId)
        copy.idleAutoSuspendMinutes = min(max(copy.idleAutoSuspendMinutes, 1), 120)
        copy.visualizerSensitivity = min(max(copy.visualizerSensitivity, 0.4), 2.5)
        copy.visualizerSmoothing = min(max(copy.visualizerSmoothing, 0.15), 0.85)
        copy.edgeThicknessDp = min(max(copy.edgeThicknessDp, 1.5), 14.0)
        copy.edgeGlowBlurDp = min(max(copy.edgeGlowBlurDp, 0.0), 24.0)
        copy.edgeOpacity = min(max(copy.edgeOpacity, 0.15), 1.0)
        copy.edgeSpeed = min(max(copy.edgeSpeed, 0.3), 2.5)
        copy.binauralRoomSizePercent = min(max(copy.binauralRoomSizePercent, 0.0), 100.0)
        copy.binauralSurroundIntensityPercent = min(max(copy.binauralSurroundIntensityPercent, 0.0), 100.0)
        copy.subBassPunchPercent = min(max(copy.subBassPunchPercent, 0.0), 100.0)
        copy.fidelityEnhancerPercent = min(max(copy.fidelityEnhancerPercent, 0.0), 100.0)
        copy.karaokeVocalCutPercent = min(max(copy.karaokeVocalCutPercent, 0.0), 100.0)
        copy.volumeBoostPercent = min(max(copy.volumeBoostPercent, 100.0), 200.0)
        copy.speakerHighPassHz = min(max(copy.speakerHighPassHz, 0.0), 200.0)
        if copy.volumeBoostPercent > 100.5 {
            copy.limiterEnabled = true
        }
        var cleanedRules: [String: PerAppAudioRule] = [:]
        for (k, var rule) in copy.perAppRules {
            if let uid = rule.outputDeviceUID, uid.hasPrefix("com.equiliser.dsp.mac.tap.") {
                rule.outputDeviceUID = nil
            }
            let hasOverride = rule.isMuted ||
                abs(rule.volumeMultiplier - 1.0) > 0.02 ||
                rule.outputDeviceUID != nil ||
                rule.eqPresetId != nil ||
                rule.bypassEq
            if hasOverride {
                cleanedRules[k] = rule
            }
        }
        copy.perAppRules = cleanedRules
        return copy
    }

    private func buildEngineConfig(from base: PersistedDspConfig) -> PersistedDspConfig {
        var effective = base
        let selectedPreset = MacBuiltInPresets.findById(base.activePresetId)
            ?? base.customPresets.first(where: { $0.id == base.activePresetId })
        effective.speakerHighPassHz = base.speakerHighPassHz > 0.0 ? base.speakerHighPassHz : (selectedPreset?.highPassHz ?? 0.0)
        if isCallClarityActive, let callPreset = MacBuiltInPresets.findById("call_voice_clarity") {
            effective.bands = callPreset.bands
            effective.preampDb = callPreset.preampDb
            effective.bassBoostPercent = 0.0
            effective.virtualizerPercent = 0.0
            effective.speakerHighPassHz = callPreset.highPassHz
            effective.karaokeEnabled = false
            effective.orbit3dEnabled = false
            effective.mbcEnabled = true
            effective.volumeBoostPercent = 100.0
            effective.nightModeEnabled = true
            effective.limiterEnabled = true
            effective.stageMode = .PRE_EQ_ONLY
        }
        return effective
    }

    private func syncEffectiveEngineParameters() {
        audioEngine.syncParameters(buildEngineConfig(from: config))
    }

    private func persistAndSync(_ mutate: (inout PersistedDspConfig) -> Void) {
        var next = config
        mutate(&next)
        next = Self.sanitized(next)
        let devKey = connectedOutput.deviceName
        if !devKey.isEmpty && !connectedOutput.isVirtualLoopback && !isBluetoothAutoPresetActive {
            next.deviceProfileMemory[devKey] = DeviceAudioMemory(
                deviceKey: devKey,
                activePresetId: next.activePresetId,
                bands: next.bands,
                preampDb: next.preampDb,
                autoPreamp: next.autoPreamp,
                bassBoostPercent: next.bassBoostPercent,
                virtualizerPercent: next.virtualizerPercent,
                autoEqProfileId: next.autoEqProfileId,
                binaural3dEnabled: next.binaural3dEnabled,
                binauralRoomSizePercent: next.binauralRoomSizePercent,
                binauralSurroundIntensityPercent: next.binauralSurroundIntensityPercent,
                subBassPunchPercent: next.subBassPunchPercent,
                fidelityEnhancerPercent: next.fidelityEnhancerPercent,
                nightModeEnabled: next.nightModeEnabled,
                orbit3dEnabled: next.orbit3dEnabled
            )
        }
        guard next != config else { return }
        config = next
        syncEffectiveEngineParameters()
        reconcileDisplayTimer()
        writeConfigToDisk(next)
    }

    private func writeConfigToDisk(_ cfg: PersistedDspConfig) {
        let encoder = JSONEncoder()
        encoder.outputFormatting = [.prettyPrinted, .sortedKeys]
        if let encoded = try? encoder.encode(cfg) {
            try? encoded.write(to: configFileURL, options: .atomic)
        }
    }

    // MARK: - Background Automation Monitor (Call Clarity & Per-App EQ)

    private func startAutomationMonitor() {
        reconcileAutomationMonitor()
    }

    private func reconcileAutomationMonitor() {
        let hasVisibleStudio = isDisplayAwake && NSApp.windows.contains {
            $0.isVisible && !$0.isMiniaturized && $0.canBecomeMain && $0.occlusionState.contains(.visible)
        }
        let hasVisibleUi = hasVisibleStudio || isMenuBarPopoverVisible
        let hasActiveOutputProcess = activeAudioProcesses.contains(where: \.isRunningOutput)
        let shouldPollAutomation = config.dspEnabled &&
            !isAutoIdleSleeping &&
            (hasVisibleUi || hasActiveOutputProcess || isPlayingReferenceFile || isCallClarityActive)

        guard shouldPollAutomation else {
            automationMonitorTimer?.invalidate()
            automationMonitorTimer = nil
            return
        }

        if automationMonitorTimer != nil { return }
        let timer = Timer.scheduledTimer(withTimeInterval: 1.8, repeats: true) { [weak self] _ in
            Task { @MainActor in
                self?.evaluateCallClarityAndPerAppProfiles()
            }
        }
        timer.tolerance = 0.6
        automationMonitorTimer = timer
    }

    private func evaluateCallClarityAndPerAppProfiles() {
        guard config.dspEnabled else {
            if isCallClarityActive {
                isCallClarityActive = false
                activeCallAppName = nil
                syncEffectiveEngineParameters()
            }
            return
        }

        let procs = audioEngine.listActiveAudioProcesses()
        if procs != activeAudioProcesses {
            activeAudioProcesses = procs
        }

        // 1. Auto Call Clarity (Zoom, FaceTime, Meet, Teams, Discord, VoIP)
        let shouldForceCall = config.callClarityMode == .alwaysOn
        let detectedCallProc = (config.callClarityMode == .autoVoip)
            ? audioEngine.detectActiveCallProcess(from: procs)
            : nil

        if shouldForceCall || detectedCallProc != nil {
            callReleaseCounter = 0
            let nextApp = detectedCallProc?.name ?? (shouldForceCall ? "Voice Boost" : "Call")
            if !isCallClarityActive || activeCallAppName != nextApp {
                withAnimation(.spring(response: 0.30, dampingFraction: 0.82)) {
                    isCallClarityActive = true
                    activeCallAppName = nextApp
                }
                syncEffectiveEngineParameters()
                bannerMessage = "Call Clarity ON (\(nextApp)) — 1–4 kHz Speech Boost • 650ms ramp"
            }
            return
        } else if isCallClarityActive {
            callReleaseCounter += 1
            if callReleaseCounter >= 2 || config.callClarityMode == .off {
                callReleaseCounter = 0
                withAnimation(.spring(response: 0.30, dampingFraction: 0.82)) {
                    isCallClarityActive = false
                    activeCallAppName = nil
                }
                syncEffectiveEngineParameters()
                bannerMessage = "Call ended — restored '\(activePreset?.name ?? "Music EQ")' over 650ms ramp"
            }
            return
        }

        // 2. Per-App EQ Auto-Profile Switching (Spotify, Apple Music, Safari, Chrome, VLC, etc.)
        if config.perAppAutoProfileSwitch {
            let frontBundle = NSWorkspace.shared.frontmostApplication?.bundleIdentifier
            let playingBound = procs.filter { proc in
                proc.isRunningOutput && config.perAppRules[proc.bundleId]?.eqPresetId != nil
            }
            let chosenProc = playingBound.first(where: { $0.bundleId == frontBundle }) ?? playingBound.first

            if let proc = chosenProc,
               let presetId = config.perAppRules[proc.bundleId]?.eqPresetId,
               let targetPreset = MacBuiltInPresets.findById(presetId) ?? config.customPresets.first(where: { $0.id == presetId }) {
                activePerAppProfileBanner = "\(proc.name) • \(targetPreset.name)"
                if currentForegroundBoundAppId != proc.bundleId {
                    if prePerAppSnapshot == nil {
                        prePerAppSnapshot = captureCurrentSnapshot()
                    }
                    currentForegroundBoundAppId = proc.bundleId
                    if config.activePresetId != targetPreset.id {
                        applyPresetCurveInternal(targetPreset, disableAutoMode: false)
                        bannerMessage = "Per-App EQ: '\(targetPreset.name)' for \(proc.name)"
                    }
                }
            } else if currentForegroundBoundAppId != nil {
                currentForegroundBoundAppId = nil
                activePerAppProfileBanner = nil
                if let snap = prePerAppSnapshot {
                    prePerAppSnapshot = nil
                    restoreSnapshot(snap)
                }
            }
        } else {
            activePerAppProfileBanner = nil
        }

        // 3. E-Core QOS_CLASS_BACKGROUND AI Adaptive EQ + LiteRT v2 Multi-Head + Ear Health Dose
        let isHeadphones = connectedOutput.profile == .WIRED_HEADPHONES || connectedOutput.profile == .BLUETOOTH || connectedOutput.profile == .USB_DAC
        let boostDb = max(0.0, (config.volumeBoostPercent - 100.0) / 10.0)
        let rmsNorm = min(max(Double(visualizerModel.frame.overallRms) * 1.45, 0.0), 1.0)
        let estimatedSpl = MacEarHealthMath.estimateSplDbA(
            volumeFraction: visualizerModel.frame.isAudioActive ? max(0.25, rmsNorm) : 0.0,
            volumeBoostDb: boostDb,
            preampDb: config.preampDb,
            isHeadphones: isHeadphones
        )
        earHealthSplDbA = estimatedSpl
        if visualizerModel.frame.isAudioActive {
            earHealthDailyDosePercent = min(150.0, earHealthDailyDosePercent + MacEarHealthMath.computeDoseIncrementPercent(splDbA: estimatedSpl, deltaSeconds: 1.8))
        }
        earHealthRisk = MacEarHealthMath.classifyRisk(dailyDosePercent: earHealthDailyDosePercent, estimatedSplDbA: estimatedSpl)

        if (aiAdaptiveEnabled || config.aiControlMode != .manualCustom) && !isSilenceGateSleeping {
            let activeIds = procs
                .filter { $0.isRunningOutput }
                .map { "\($0.bundleId):\($0.pid)" }
                .sorted()
                .joined(separator: "|")
            let streamSig = loadedTrackTitle.map { "file:\($0)" } ?? activeIds
            let isAudioActive = audioEngine.kernel.isAudioCurrentlyActive()
            let sampleRate = connectedOutput.sampleRateHz > 0 ? connectedOutput.sampleRateHz : 48_000.0
            let kernelRef = audioEngine.kernel
            if isAudioActive {
                let pcm = kernelRef.copyLatestPreEqSamples(count: 512)
                let feats = audioFeatureExtractor.extract(samples: pcm, sampleRate: sampleRate)
                let prediction = neuralV2Engine.predict(features: feats)
                let antiMask = MacStudioAiModules.computeMultiInstrumentAntiMasking(properties: prediction.properties)
                let candidate = (0..<10).map { i in prediction.dspDeltas.peqBandDeltasDb[i] + antiMask[i] }
                let resolved = aiProfileStore.resolveEffectiveBands(aiCandidateDb: candidate, manualPresetId: config.activePresetId)
                let morphed = zeroFeelMorpher.morph(targetBandsDb: resolved, timestampSec: ProcessInfo.processInfo.systemUptime)
                audioEngine.applyAdaptiveBandOffsets(morphed, baseConfig: buildEngineConfig(from: config))
                neuralV2StatusSummary = "\(config.aiControlMode.rawValue) • Vocal \(Int(prediction.properties.vocalDensity * 100))% • Sub \(Int(prediction.properties.subBassEnergy * 100))%"
            }
            backgroundAiCoordinator.evaluateOnStreamChange(
                streamSignature: streamSig,
                isAudioActive: isAudioActive,
                isVoiceCallActive: isCallClarityActive,
                sampleRate: sampleRate,
                sampleProvider: {
                    kernelRef.copyLatestPreEqSamples(count: 512)
                },
                completion: { [weak self] result in
                    Task { @MainActor in
                        guard let self = self, self.aiAdaptiveEnabled else { return }
                        self.aiDetectedClass = result.contentClass
                        self.aiConfidence = result.confidence
                        if result.shouldSwitchPreset,
                           self.config.aiControlMode != .manualCustom,
                           let matched = MacBuiltInPresets.findById(result.recommendedPresetId) {
                            self.applyAutoDetectedPreset(matched)
                        }
                    }
                }
            )
        }
    }

    private func captureCurrentSnapshot() -> CurveRevertSnapshot {
        CurveRevertSnapshot(
            activePresetId: config.activePresetId,
            isModifiedFromPreset: config.isModifiedFromPreset,
            bands: config.bands,
            preampDb: config.preampDb,
            autoPreamp: config.autoPreamp,
            bassBoostPercent: config.bassBoostPercent,
            virtualizerPercent: config.virtualizerPercent,
            speakerHighPassHz: config.speakerHighPassHz,
            autoEqProfileId: config.autoEqProfileId,
            nightModeEnabled: config.nightModeEnabled
        )
    }

    private func restoreSnapshot(_ snap: CurveRevertSnapshot) {
        withAnimation(.spring(response: 0.30, dampingFraction: 0.82)) {
            persistAndSync { cfg in
                cfg.activePresetId = snap.activePresetId
                cfg.isModifiedFromPreset = snap.isModifiedFromPreset
                cfg.bands = snap.bands
                cfg.preampDb = snap.preampDb
                cfg.autoPreamp = snap.autoPreamp
                cfg.bassBoostPercent = snap.bassBoostPercent
                cfg.virtualizerPercent = snap.virtualizerPercent
                cfg.speakerHighPassHz = snap.speakerHighPassHz
                cfg.autoEqProfileId = snap.autoEqProfileId
                cfg.nightModeEnabled = snap.nightModeEnabled
            }
        }
    }

    private func applyPresetCurveInternal(_ preset: EqPreset, disableAutoMode: Bool) {
        withAnimation(.spring(response: 0.30, dampingFraction: 0.82)) {
            persistAndSync { cfg in
                cfg.activePresetId = preset.id
                if disableAutoMode {
                    cfg.autoGenrePresetMode = false
                }
                cfg.isModifiedFromPreset = false
                cfg.bands = preset.bands.map { $0.clamped() }
                cfg.preampDb = preset.preampDb
                cfg.autoPreamp = preset.autoPreamp
                cfg.bassBoostPercent = preset.bassBoostPercent
                cfg.virtualizerPercent = preset.virtualizerPercent
                cfg.speakerHighPassHz = preset.highPassHz
                cfg.mbcEnabled = preset.mbcEnabled
                cfg.volumeBoostPercent = min(max(preset.volumeBoostPercent, 100.0), 200.0)
                cfg.subBassPunchPercent = preset.subBassPunchPercent
                cfg.fidelityEnhancerPercent = preset.fidelityEnhancerPercent
                cfg.limiterEnabled = preset.limiterEnabled || cfg.volumeBoostPercent > 100.5
                cfg.stageMode = preset.stageMode
            }
        }
    }

    // MARK: - Bluetooth Auto-Preset & Output Route Handling

    private func normalizeBluetoothKey(_ output: ConnectedMacOutput) -> String {
        let uid = output.deviceUID.trimmingCharacters(in: .whitespacesAndNewlines)
        if !uid.isEmpty && uid != "BuiltInSpeakerDevice" {
            return uid
        }
        return output.deviceName.lowercased().filter { $0.isLetter || $0.isNumber }
    }

    private func handleOutputRouteChange(_ output: ConnectedMacOutput) {
        let previousOutput = connectedOutput
        connectedOutput = output
        availableDevices = audioEngine.listAudioDevices()
        physicalOutputOptions = audioEngine.listPhysicalOutputDevices()
        guard !output.isVirtualLoopback else { return }

        let routeChanged = previousOutput.deviceName != output.deviceName || previousOutput.profile != output.profile
        guard routeChanged else { return }

        // 1. Bluetooth Headphones Connected -> Apply Linked Bluetooth Preset & AutoEQ
        if output.profile == .BLUETOOTH && config.bluetoothAutoPresetEnabled {
            if previousOutput.profile != .BLUETOOTH {
                preBluetoothSnapshot = captureCurrentSnapshot()
            }
            let btKey = normalizeBluetoothKey(output)
            let nameKey = output.deviceName.lowercased().filter { $0.isLetter || $0.isNumber }
            if let binding = config.bluetoothPresetBindings[btKey] ?? config.bluetoothPresetBindings[nameKey] {
                isBluetoothAutoPresetActive = true
                if let preset = MacBuiltInPresets.findById(binding.presetId)
                    ?? config.customPresets.first(where: { $0.id == binding.presetId }) {
                    withAnimation(.spring(response: 0.30, dampingFraction: 0.82)) {
                        persistAndSync { cfg in
                            cfg.activePresetId = preset.id
                            cfg.bands = preset.bands.map { $0.clamped() }
                            cfg.preampDb = preset.preampDb
                            cfg.autoPreamp = preset.autoPreamp
                            cfg.bassBoostPercent = preset.bassBoostPercent
                            cfg.virtualizerPercent = preset.virtualizerPercent
                            cfg.speakerHighPassHz = preset.highPassHz
                            cfg.mbcEnabled = preset.mbcEnabled
                            cfg.volumeBoostPercent = min(max(preset.volumeBoostPercent, 100.0), 200.0)
                            cfg.subBassPunchPercent = preset.subBassPunchPercent
                            cfg.fidelityEnhancerPercent = preset.fidelityEnhancerPercent
                            cfg.autoEqProfileId = binding.autoEqProfileId
                            cfg.isModifiedFromPreset = false
                        }
                    }
                    bannerMessage = "Bluetooth Auto-Preset: '\(preset.name)' applied for \(output.deviceName)"
                    return
                }
            }

            // Auto-match from 50-profile AutoEqDatabase if headphone model is recognized
            if let suggestedAutoEq = AutoEqDatabase.suggestForDeviceName(output.deviceName) {
                isBluetoothAutoPresetActive = true
                let btPresetId = config.devicePresetMap[MacOutputProfile.BLUETOOTH.rawValue] ?? "harman_ie_tws"
                let btPreset = MacBuiltInPresets.findById(btPresetId) ?? MacBuiltInPresets.all[0]
                withAnimation(.spring(response: 0.30, dampingFraction: 0.82)) {
                    persistAndSync { cfg in
                        cfg.autoEqProfileId = suggestedAutoEq.id
                        cfg.activePresetId = btPreset.id
                        cfg.bands = btPreset.bands
                        cfg.bassBoostPercent = btPreset.bassBoostPercent
                        cfg.virtualizerPercent = btPreset.virtualizerPercent
                        cfg.speakerHighPassHz = btPreset.highPassHz
                        cfg.mbcEnabled = btPreset.mbcEnabled
                        cfg.volumeBoostPercent = min(max(btPreset.volumeBoostPercent, 100.0), 200.0)
                        cfg.subBassPunchPercent = btPreset.subBassPunchPercent
                        cfg.fidelityEnhancerPercent = btPreset.fidelityEnhancerPercent
                        cfg.isModifiedFromPreset = false
                    }
                }
                bannerMessage = "Bluetooth Auto-Calibrated: \(suggestedAutoEq.displayName) + \(btPreset.name)"
                return
            }
        }

        // 2. Bluetooth Headphones Disconnected -> Revert to Pre-Bluetooth Curve
        if previousOutput.profile == .BLUETOOTH && output.profile != .BLUETOOTH {
            isBluetoothAutoPresetActive = false
            if let snap = preBluetoothSnapshot {
                preBluetoothSnapshot = nil
                restoreSnapshot(snap)
                bannerMessage = "Bluetooth disconnected — reverted to '\(activePreset?.name ?? "Speaker Profile")'"
                return
            }
        }

        if config.autoGenrePresetMode {
            resetAdaptiveToStudioBaseline()
            return
        }
        guard config.autoDeviceSwitch else { return }

        if let memory = config.deviceProfileMemory[output.deviceName] {
            withAnimation(.spring(response: 0.30, dampingFraction: 0.82)) {
                persistAndSync { cfg in
                    cfg.activePresetId = memory.activePresetId
                    cfg.bands = memory.bands
                    cfg.preampDb = memory.preampDb
                    cfg.autoPreamp = memory.autoPreamp
                    cfg.bassBoostPercent = memory.bassBoostPercent
                    cfg.virtualizerPercent = memory.virtualizerPercent
                    cfg.speakerHighPassHz = MacBuiltInPresets.findById(memory.activePresetId)?.highPassHz ?? 0.0
                    cfg.autoEqProfileId = memory.autoEqProfileId
                    cfg.binaural3dEnabled = memory.binaural3dEnabled
                    cfg.binauralRoomSizePercent = memory.binauralRoomSizePercent
                    cfg.binauralSurroundIntensityPercent = memory.binauralSurroundIntensityPercent
                    cfg.subBassPunchPercent = memory.subBassPunchPercent
                    cfg.fidelityEnhancerPercent = memory.fidelityEnhancerPercent
                    cfg.nightModeEnabled = memory.nightModeEnabled
                    cfg.orbit3dEnabled = memory.orbit3dEnabled
                }
            }
            bannerMessage = "Restored saved profile for \(output.deviceName)"
            return
        }

        persistAndSync { cfg in
            cfg.autoEqProfileId = nil
        }
        let targetId = config.devicePresetMap[output.profile.rawValue] ?? output.profile.defaultPresetId
        selectPreset(targetId)
        bannerMessage = "Switched to '\(activePreset?.name ?? targetId)' for \(output.deviceName)"
    }

    public func setBluetoothAutoPresetEnabled(_ enabled: Bool) {
        persistAndSync { $0.bluetoothAutoPresetEnabled = enabled }
    }

    public func bindCurrentToConnectedBluetoothDevice() {
        let key = normalizeBluetoothKey(connectedOutput)
        let devName = connectedOutput.profile == .BLUETOOTH ? connectedOutput.deviceName : "\(connectedOutput.deviceName) (BT)"
        let binding = BluetoothDeviceBinding(
            deviceKey: key,
            deviceName: devName,
            presetId: config.activePresetId,
            autoEqProfileId: config.autoEqProfileId
        )
        persistAndSync { cfg in
            cfg.bluetoothPresetBindings[key] = binding
            cfg.bluetoothAutoPresetEnabled = true
        }
        if connectedOutput.profile == .BLUETOOTH {
            isBluetoothAutoPresetActive = true
        }
        bannerMessage = "Linked '\(activePreset?.name ?? config.activePresetId)' to \(devName)"
    }

    public func removeBluetoothBinding(key: String) {
        persistAndSync { cfg in
            cfg.bluetoothPresetBindings.removeValue(forKey: key)
        }
    }

    // MARK: - Sleep Timer (15 / 30 / 60 / Custom Min + 15s Smooth Fade-Out)

    public func startSleepTimer(minutes: Int) {
        let clampedMin = min(max(minutes, 1), 720)
        let totalSec = clampedMin * 60
        sleepTimer?.invalidate()
        sleepTotalSeconds = totalSec
        sleepRemainingSeconds = totalSec
        isSleepFadingOut = false
        sleepEndDate = Date().addingTimeInterval(TimeInterval(totalSec))
        audioEngine.setSleepFadeMultiplier(1.0)

        sleepTimer = Timer.scheduledTimer(withTimeInterval: 0.5, repeats: true) { [weak self] _ in
            Task { @MainActor in
                self?.handleSleepTimerTick()
            }
        }
        bannerMessage = "Sleep Timer started (\(clampedMin) min • 15s smooth fade-out)"
    }

    public func extendSleepTimerFiveMinutes() {
        guard let currentEnd = sleepEndDate else {
            startSleepTimer(minutes: 15)
            return
        }
        let nextEnd = currentEnd.addingTimeInterval(5 * 60)
        sleepEndDate = nextEnd
        sleepTotalSeconds += 5 * 60
        isSleepFadingOut = false
        audioEngine.setSleepFadeMultiplier(1.0)
        handleSleepTimerTick()
    }

    public func cancelSleepTimer() {
        sleepTimer?.invalidate()
        sleepTimer = nil
        sleepEndDate = nil
        sleepRemainingSeconds = 0
        sleepTotalSeconds = 0
        isSleepFadingOut = false
        audioEngine.setSleepFadeMultiplier(1.0)
        bannerMessage = "Sleep Timer cancelled"
    }

    private func handleSleepTimerTick() {
        guard let end = sleepEndDate else {
            cancelSleepTimer()
            return
        }
        let remExact = end.timeIntervalSinceNow
        if remExact <= 0.05 {
            sleepTimer?.invalidate()
            sleepTimer = nil
            sleepEndDate = nil
            sleepRemainingSeconds = 0
            sleepTotalSeconds = 0
            isSleepFadingOut = false
            if isPlayingReferenceFile {
                audioEngine.stopPlayback()
                isPlayingReferenceFile = false
            }
            setDspEnabled(false)
            audioEngine.setSleepFadeMultiplier(1.0)
            bannerMessage = "Sleep Timer finished — DSP faded out smoothly over 15s"
            return
        }

        sleepRemainingSeconds = Int(ceil(remExact))
        if remExact <= DspConstants.sleepFadeOutDurationSec {
            isSleepFadingOut = true
            let fadeGain = min(max(remExact / DspConstants.sleepFadeOutDurationSec, 0.0), 1.0)
            audioEngine.setSleepFadeMultiplier(fadeGain)
        } else {
            isSleepFadingOut = false
            audioEngine.setSleepFadeMultiplier(1.0)
        }
    }

    // MARK: - Karaoke Vocal Remover & Safe Volume Booster

    public func setKaraokeEnabled(_ enabled: Bool) {
        withAnimation(.spring(response: 0.28, dampingFraction: 0.82)) {
            persistAndSync { $0.karaokeEnabled = enabled }
        }
        bannerMessage = enabled
            ? "Karaoke / Vocal Remover ON (300 Hz – 3.5 kHz center vocals attenuated)"
            : "Karaoke / Vocal Remover OFF"
    }

    public func setKaraokeVocalCutPercent(_ percent: Double) {
        persistAndSync { $0.karaokeVocalCutPercent = min(max(percent, 0.0), 100.0) }
    }

    public func requestVolumeBoost(_ percent: Double) {
        let maxPercent = config.earHealthMaxDbLockEnabled
            ? 100.0 + min(max(config.earHealthMaxBoostDb, 0.0), 10.0) * 10.0
            : 200.0
        let clamped = min(max(percent, 100.0), maxPercent)
        if clamped > 100.5 && !config.volumeBoostWarningAccepted {
            pendingVolumeBoostPercent = clamped
            showVolumeBoostWarningAlert = true
            return
        }
        persistAndSync { cfg in
            cfg.volumeBoostPercent = clamped
            if clamped > 100.5 {
                cfg.limiterEnabled = true
            }
        }
        if config.earHealthMaxDbLockEnabled && percent > maxPercent + 0.1 {
            bannerMessage = "Ear Health Safety Lock capped boost at \(Int(maxPercent))%"
        }
    }

    public func acceptVolumeBoostWarning() {
        showVolumeBoostWarningAlert = false
        let maxPercent = config.earHealthMaxDbLockEnabled
            ? 100.0 + min(max(config.earHealthMaxBoostDb, 0.0), 10.0) * 10.0
            : 200.0
        let target = min(max(pendingVolumeBoostPercent, 115.0), maxPercent)
        persistAndSync { cfg in
            cfg.volumeBoostWarningAccepted = true
            cfg.volumeBoostPercent = target
            cfg.limiterEnabled = true
        }
        bannerMessage = "Safe Volume Booster active (-0.5 dBFS True-Peak Volume Guard engaged)"
    }

    public func cancelVolumeBoostWarning() {
        showVolumeBoostWarningAlert = false
        pendingVolumeBoostPercent = 100.0
    }

    // MARK: - Display & Smart Auto Scheduler

    public func setDisplayAwake(_ awake: Bool) {
        guard isDisplayAwake != awake else { return }
        isDisplayAwake = awake
        if !awake {
            visualizerModel.frame = VisualizerFrame()
        }
        reconcileDisplayTimer()
        reconcileAutomationMonitor()
    }

    public func setMenuBarPopoverVisible(_ visible: Bool) {
        guard isMenuBarPopoverVisible != visible else { return }
        isMenuBarPopoverVisible = visible
        reconcileDisplayTimer()
        reconcileAutomationMonitor()
    }

    public func refreshUiActivityState() {
        reconcileDisplayTimer()
        reconcileAutomationMonitor()
    }

    private func reconcileDisplayTimer() {
        let audioSourceRunning = isPlayingReferenceFile || (isSystemLoopbackActive && !isAutoIdleSleeping)
        let hasVisibleWindow = isDisplayAwake && NSApp.windows.contains {
            $0.isVisible && !$0.isMiniaturized && $0.canBecomeMain && $0.occlusionState.contains(.visible)
        }
        let needsVisualUi = isDisplayAwake && (
            (hasVisibleWindow && (config.visualizerEnabled || config.edgeLightingEnabled)) ||
            (config.edgeLightingEnabled && config.edgeOverlayOverOtherApps)
        )
        let needsAutoAdaptive = config.dspEnabled && config.autoGenrePresetMode && !aiAdaptiveEnabled
        let silenceSleeping = audioEngine.isSilenceGateSleeping
        if isSilenceGateSleeping != silenceSleeping {
            isSilenceGateSleeping = silenceSleeping
        }

        // 100% suspension of SwiftUI visualizer/telemetry timers when popover & studio window
        // are closed (and edge overlay is off) or when audio is silence-gated / idle.
        let needAnyTimer = audioSourceRunning && (needsVisualUi || needsAutoAdaptive) && (!silenceSleeping || hasVisibleWindow || isMenuBarPopoverVisible)

        guard needAnyTimer else {
            stopDisplayTimer()
            silentLoopbackFrameCount = 0
            autoTickCounter = 0
            visualizerModel.frame = VisualizerFrame()
            isAppNapActive = !audioSourceRunning || silenceSleeping
            audioEngine.enforceStrictAppNapWhenSilent(isAudioSignalActive: audioSourceRunning && !silenceSleeping)
            return
        }

        let audioNow = audioEngine.kernel.isAudioCurrentlyActive() && !silenceSleeping
        let desiredMode: Int
        if !audioNow && silentLoopbackFrameCount > 15 {
            desiredMode = 3
        } else if needsVisualUi {
            desiredMode = 1
        } else {
            desiredMode = 2
        }

        if desiredMode == currentTimerMode && displayTimer != nil {
            return
        }

        displayTimer?.invalidate()
        displayTimer = nil
        currentTimerMode = desiredMode

        let interval: TimeInterval
        let tolerance: TimeInterval
        switch desiredMode {
        case 1:
            interval = 1.0 / 15.0
            tolerance = 0.02
        case 2:
            interval = 1.0
            tolerance = 0.35
        default:
            interval = 2.0
            tolerance = 0.75
        }

        let timer = Timer.scheduledTimer(withTimeInterval: interval, repeats: true) { [weak self] _ in
            Task { @MainActor in
                self?.handleSchedulerTick()
            }
        }
        timer.tolerance = tolerance
        displayTimer = timer
    }

    private func stopDisplayTimer() {
        displayTimer?.invalidate()
        displayTimer = nil
        currentTimerMode = 0
    }

    private func handleSchedulerTick() {
        let hasVisibleWindow = isDisplayAwake && NSApp.windows.contains {
            $0.isVisible && !$0.isMiniaturized && $0.canBecomeMain && $0.occlusionState.contains(.visible)
        }
        let needsUiFrame = isDisplayAwake && (
            (hasVisibleWindow && (config.visualizerEnabled || config.edgeLightingEnabled)) ||
            (config.edgeLightingEnabled && config.edgeOverlayOverOtherApps)
        )
        let needsAutoAdaptive = config.dspEnabled && config.autoGenrePresetMode && !isCallClarityActive

        if currentTimerMode == 3 {
            if audioEngine.kernel.isAudioCurrentlyActive() {
                silentLoopbackFrameCount = 0
                isAppNapActive = false
                reconcileDisplayTimer()
            }
            return
        }

        autoTickCounter &+= 1
        let silenceSleeping = audioEngine.isSilenceGateSleeping
        if isSilenceGateSleeping != silenceSleeping {
            isSilenceGateSleeping = silenceSleeping
        }
        var isActiveAudio = !silenceSleeping && audioEngine.kernel.isAudioCurrentlyActive()

        if needsUiFrame && isActiveAudio {
            let snap = audioEngine.kernel.snapshotVisualizerFrame()
            isActiveAudio = snap.isAudioActive
            if isActiveAudio {
                visualizerModel.frame = snap
            }
        } else if needsUiFrame && silentLoopbackFrameCount == 0 {
            visualizerModel.frame = VisualizerFrame()
        }

        let shouldRunAutoStep = needsAutoAdaptive && (currentTimerMode == 2 || autoTickCounter % 12 == 0)
        if shouldRunAutoStep {
            if isActiveAudio {
                let preFeatures = audioEngine.kernel.snapshotPreEqFeatures()
                evaluateAutoAdaptiveEq(from: preFeatures)
            } else {
                relaxAdaptiveTowardStudioBaseline()
            }
        }

        if !isActiveAudio {
            silentLoopbackFrameCount += 1
            if silentLoopbackFrameCount > 20 || silenceSleeping {
                if !isAppNapActive {
                    isAppNapActive = true
                    visualizerModel.frame = VisualizerFrame()
                    audioEngine.enforceStrictAppNapWhenSilent(isAudioSignalActive: false)
                }
                reconcileDisplayTimer()
                reconcileAutomationMonitor()
            }
        } else {
            silentLoopbackFrameCount = 0
            if isAppNapActive {
                isAppNapActive = false
                audioEngine.enforceStrictAppNapWhenSilent(isAudioSignalActive: true)
            }
            let expectedMode = needsUiFrame ? 1 : 2
            if currentTimerMode != expectedMode {
                reconcileDisplayTimer()
            }
        }
    }

    // MARK: - Enhanced Smart Auto Mode (Active App + Output Device + 10-Genre Spectral Classifier)

    public func setAutoGenrePresetMode(_ enabled: Bool) {
        autoInitialized = false
        pendingAutoPresetId = nil
        pendingAutoPresetVotes = 0
        pendingAutoPresetSince = nil
        audioEngine.clearAdaptiveBandOffsets()
        persistAndSync { $0.autoGenrePresetMode = enabled }
        if enabled {
            adaptiveModeLabel = "Auto • \(connectedOutput.profile.displayName)"
            let features = audioEngine.kernel.snapshotPreEqFeatures()
            if features.isActive {
                evaluateAutoAdaptiveEq(from: features)
            }
        } else {
            adaptiveModeLabel = activePreset?.name ?? "Manual Preset"
        }
        bannerMessage = enabled
            ? "Smart Auto Mode ON — 4.0-second stability check, then a 650ms EQ ramp"
            : "Smart Auto Mode OFF — locked to selected preset"
    }

    private func resetAdaptiveToStudioBaseline() {
        autoInitialized = false
        pendingAutoPresetId = nil
        pendingAutoPresetVotes = 0
        pendingAutoPresetSince = nil
        adaptiveModeLabel = config.autoGenrePresetMode
            ? "Auto • \(connectedOutput.profile.displayName)"
            : (activePreset?.name ?? "Manual")
    }

    private func relaxAdaptiveTowardStudioBaseline() {
        if config.autoGenrePresetMode && pendingAutoPresetId == nil {
            let currentName = activePreset?.name ?? "Auto"
            let nextLabel = "Standby (\(currentName) • \(connectedOutput.profile.displayName))"
            if adaptiveModeLabel != nextLabel {
                adaptiveModeLabel = nextLabel
            }
        }
    }

    private func evaluateAutoAdaptiveEq(from features: PreEqAudioFeatures) {
        guard features.isActive, !isCallClarityActive else {
            pendingAutoPresetId = nil
            pendingAutoPresetVotes = 0
            pendingAutoPresetSince = nil
            relaxAdaptiveTowardStudioBaseline()
            return
        }

        if !autoInitialized {
            autoEmaSub = features.sub
            autoEmaMidBass = features.midBass
            autoEmaVocal = features.vocal
            autoEmaPresence = features.presence
            autoEmaAir = features.air
            autoEmaRms = features.rms
            autoEmaCrest = features.crest
            autoEmaCentroid = features.centroid
            autoInitialized = true
        } else {
            let a: Float = 0.36
            autoEmaSub += a * (features.sub - autoEmaSub)
            autoEmaMidBass += a * (features.midBass - autoEmaMidBass)
            autoEmaVocal += a * (features.vocal - autoEmaVocal)
            autoEmaPresence += a * (features.presence - autoEmaPresence)
            autoEmaAir += a * (features.air - autoEmaAir)
            autoEmaRms += a * (features.rms - autoEmaRms)
            autoEmaCrest += a * (features.crest - autoEmaCrest)
            autoEmaCentroid += a * (features.centroid - autoEmaCentroid)
        }

        let targetId = classifySongAndContextPresetId()
        guard let matchedPreset = MacBuiltInPresets.findById(targetId) else { return }

        if matchedPreset.id == config.activePresetId {
            pendingAutoPresetId = nil
            pendingAutoPresetVotes = 0
            pendingAutoPresetSince = nil
            let expectedLabel = "Auto • \(matchedPreset.name) (\(connectedOutput.profile.displayName))"
            if adaptiveModeLabel != expectedLabel {
                adaptiveModeLabel = expectedLabel
            }
            return
        }

        if pendingAutoPresetId == matchedPreset.id {
            pendingAutoPresetVotes += 1
        } else {
            pendingAutoPresetId = matchedPreset.id
            pendingAutoPresetVotes = 1
            pendingAutoPresetSince = ProcessInfo.processInfo.systemUptime
        }

        let requiredVotes = (adaptiveModeLabel.contains("Listening") || adaptiveModeLabel.contains("Standby")) ? 1 : 2
        let stableFor = ProcessInfo.processInfo.systemUptime - (pendingAutoPresetSince ?? ProcessInfo.processInfo.systemUptime)
        if pendingAutoPresetVotes >= requiredVotes, stableFor >= DspConstants.smartAutoStabilityDurationSec {
            pendingAutoPresetId = nil
            pendingAutoPresetVotes = 0
            pendingAutoPresetSince = nil
            applyAutoDetectedPreset(matchedPreset)
        }
    }

    private func classifySongAndContextPresetId() -> String {
        // 1. Active audio app context awareness (Video/Cinema, Podcasts, Gaming)
        let playingApps = activeAudioProcesses.filter(\.isRunningOutput)
        for app in playingApps {
            let bid = app.bundleId.lowercased()
            let nm = app.name.lowercased()
            if bid.contains("vlc") || bid.contains("quicktime") || bid.contains("apple.tv") || bid.contains("iina") {
                return "dolby_cinema_pro"
            }
            if bid.contains("podcasts") || bid.contains("audible") || bid.contains("overcast") {
                return "podcast_clear_speech"
            }
            if bid.contains("steam") || bid.contains("riotgames") || bid.contains("blizzard") || nm.contains("game") {
                return "competitive_gaming_fps"
            }
        }

        // 2. Spectral 10-genre prototype classifier + output device bias
        let sub = Double(autoEmaSub)
        let mid = Double(autoEmaMidBass)
        let voc = Double(autoEmaVocal)
        let pre = Double(autoEmaPresence)
        let air = Double(autoEmaAir)
        let rms = Double(autoEmaRms)
        let crest = Double(autoEmaCrest)

        let prototypes: [(id: String, target: (Double, Double, Double, Double, Double, Double, Double))] = [
            ("hip_hop_808_boom",          (0.40, 0.23, 0.16, 0.12, 0.09, 0.56, 0.56)),
            ("sub_bass_cannon_808",       (0.48, 0.24, 0.11, 0.09, 0.08, 0.55, 0.54)),
            ("punchy_club_edm",           (0.32, 0.20, 0.14, 0.16, 0.18, 0.60, 0.50)),
            ("pop_modern_radio",          (0.22, 0.20, 0.25, 0.19, 0.14, 0.52, 0.44)),
            ("rock_metal_clarity",        (0.11, 0.22, 0.20, 0.30, 0.17, 0.62, 0.48)),
            ("podcast_clear_speech",      (0.05, 0.14, 0.54, 0.22, 0.05, 0.35, 0.32)),
            ("classical_orchestral_hall", (0.09, 0.16, 0.25, 0.23, 0.27, 0.32, 0.38)),
            ("acoustic_ghazal_unplugged", (0.06, 0.15, 0.26, 0.24, 0.29, 0.34, 0.30)),
            ("bollywood_hindi_vocals",    (0.14, 0.18, 0.30, 0.25, 0.13, 0.48, 0.36)),
            ("lofi_chill_fletcher",       (0.20, 0.34, 0.28, 0.12, 0.06, 0.22, 0.24)),
            ("dolby_cinema_pro",          (0.23, 0.18, 0.22, 0.19, 0.18, 0.45, 0.42))
        ]

        var scores: [(id: String, score: Double)] = []
        scores.reserveCapacity(prototypes.count)
        for entry in prototypes {
            let t = entry.target
            let subDelta = sub - t.0
            let midDelta = mid - t.1
            let vocalDelta = voc - t.2
            let presenceDelta = pre - t.3
            let airDelta = air - t.4
            let rmsDelta = rms - t.5
            let crestDelta = crest - t.6
            let distance =
                2.2 * subDelta * subDelta +
                1.4 * midDelta * midDelta +
                1.8 * vocalDelta * vocalDelta +
                1.8 * presenceDelta * presenceDelta +
                1.6 * airDelta * airDelta +
                0.35 * rmsDelta * rmsDelta +
                0.35 * crestDelta * crestDelta
            scores.append((entry.id, -distance))
        }

        // Device-route acoustic awareness (protect Built-in Speakers from extreme 32 Hz excursion)
        if connectedOutput.profile == .SPEAKER {
            if let idx = scores.firstIndex(where: { $0.id == "sub_bass_cannon_808" }) {
                scores[idx].score -= 0.015
            }
        } else if connectedOutput.profile == .USB_DAC {
            if let idx = scores.firstIndex(where: { $0.id == "classical_orchestral_hall" }) {
                scores[idx].score += 0.003
            }
        }

        if let curIdx = scores.firstIndex(where: { $0.id == config.activePresetId }) {
            scores[curIdx].score += 0.004
        }

        return scores.max(by: { $0.score < $1.score })?.id ?? connectedOutput.profile.defaultPresetId
    }

    private func applyAutoDetectedPreset(_ preset: EqPreset) {
        withAnimation(.spring(response: 0.32, dampingFraction: 0.84)) {
            var next = config
            next.activePresetId = preset.id
            next.autoGenrePresetMode = true
            next.isModifiedFromPreset = false
            next.bands = preset.bands.map { $0.clamped() }
            next.preampDb = preset.preampDb
            next.autoPreamp = preset.autoPreamp
            next.bassBoostPercent = connectedOutput.profile == .SPEAKER ? min(preset.bassBoostPercent, 24.0) : preset.bassBoostPercent
            next.virtualizerPercent = preset.virtualizerPercent
            next.speakerHighPassHz = preset.highPassHz
            next.limiterEnabled = true
            next.stageMode = preset.stageMode
            self.config = next
            self.adaptiveModeLabel = "Auto • \(preset.name) (\(connectedOutput.profile.displayName))"
            self.syncEffectiveEngineParameters()
            self.writeConfigToDisk(next)
        }
    }

    // MARK: - User Actions, Hotkeys, Presets & Localization

    public func setAppLanguage(_ lang: AppLanguage) {
        withAnimation(.easeInOut(duration: 0.18)) {
            persistAndSync { $0.appLanguage = lang }
        }
    }

    public func toggleAppLanguage() {
        setAppLanguage(config.appLanguage == .english ? .hindi : .english)
    }

    public func setCallClarityMode(_ mode: MacCallClarityMode) {
        persistAndSync { $0.callClarityMode = mode }
        evaluateCallClarityAndPerAppProfiles()
    }

    public func setPerAppAutoProfileSwitch(_ enabled: Bool) {
        persistAndSync { $0.perAppAutoProfileSwitch = enabled }
        evaluateCallClarityAndPerAppProfiles()
    }

    public func setIdleAutoSuspendEnabled(_ enabled: Bool) {
        persistAndSync { $0.idleAutoSuspendEnabled = enabled }
    }

    public func setIdleAutoSuspendMinutes(_ minutes: Int) {
        persistAndSync { $0.idleAutoSuspendMinutes = min(max(minutes, 1), 120) }
    }

    private func registerHotkeys() {
        hotkeyManager.register(bindings: config.globalHotkeys) { [weak self] action in
            Task { @MainActor in
                guard let self = self else { return }
                switch action {
                case .toggleBypass:
                    self.setDspEnabled(!self.config.dspEnabled)
                    self.bannerMessage = self.config.dspEnabled ? "Equiliser Pro DSP Enabled" : "Equiliser Pro Bypassed"
                case .toggleSurround:
                    self.setBinaural3dEnabled(!self.config.binaural3dEnabled)
                    self.bannerMessage = self.config.binaural3dEnabled ? "3D Binaural Surround ON" : "3D Binaural Surround OFF"
                case .toggleNightMode:
                    self.setNightModeEnabled(!self.config.nightModeEnabled)
                    self.bannerMessage = self.config.nightModeEnabled ? "Night Mode ON (Dialogue Boost)" : "Night Mode OFF"
                case .cyclePreset:
                    self.cycleNextPreset()
                case .toggleHud:
                    self.toggleGlobalHotkeyHud()
                }
            }
        }
    }

    public func toggleGlobalHotkeyHud() {
        let presetName = allPresets.first(where: { $0.id == config.activePresetId })?.name ?? "Studio Reference"
        let actions = MacGlobalHotkeyHudController.HudActions(
            onCyclePreset: { [weak self] in
                Task { @MainActor in self?.cycleNextPreset() }
            },
            onAdjustBass: { [weak self] delta in
                Task { @MainActor in
                    guard let self = self else { return }
                    let next = min(max(self.config.bassBoostPercent + delta, 0.0), 100.0)
                    self.setBassBoost(next)
                }
            },
            onToggleAiAdaptive: { [weak self] in
                Task { @MainActor in
                    guard let self = self else { return }
                    self.toggleAiAdaptiveEq(!self.aiAdaptiveEnabled)
                }
            },
            onAdjustVolumeBoost: { [weak self] delta in
                Task { @MainActor in
                    guard let self = self else { return }
                    let next = min(max(self.config.volumeBoostPercent + delta, 100.0), 200.0)
                    self.requestVolumeBoost(next)
                }
            },
            onToggleDsp: { [weak self] in
                Task { @MainActor in
                    guard let self = self else { return }
                    self.setDspEnabled(!self.config.dspEnabled)
                }
            }
        )
        hotkeyHudController.toggleHud(
            presetName: presetName,
            bassPercent: config.bassBoostPercent,
            aiEnabled: aiAdaptiveEnabled,
            volumeBoostPercent: config.volumeBoostPercent,
            dspEnabled: config.dspEnabled,
            actions: actions
        )
    }

    public func setGlobalHotkeysEnabled(_ enabled: Bool) {
        persistAndSync { $0.globalHotkeys.enabled = enabled }
        registerHotkeys()
    }

    public func cycleNextPreset() {
        let presets = allPresets
        guard !presets.isEmpty else { return }
        let idx = presets.firstIndex(where: { $0.id == config.activePresetId }) ?? -1
        let next = presets[(idx + 1) % presets.count]
        selectPreset(next.id)
        bannerMessage = "Preset: \(next.name)"
    }

    public func setBinaural3dEnabled(_ enabled: Bool) {
        persistAndSync { $0.binaural3dEnabled = enabled }
    }

    public func setBinauralRoomSize(_ percent: Double) {
        persistAndSync { $0.binauralRoomSizePercent = percent }
    }

    public func setBinauralSurroundIntensity(_ percent: Double) {
        persistAndSync { $0.binauralSurroundIntensityPercent = percent }
    }

    public func setSubBassPunch(_ percent: Double) {
        persistAndSync { $0.subBassPunchPercent = percent }
    }

    public func setFidelityEnhancer(_ percent: Double) {
        persistAndSync { $0.fidelityEnhancerPercent = percent }
    }

    public func setNightModeEnabled(_ enabled: Bool) {
        persistAndSync { $0.nightModeEnabled = enabled }
    }

    public func selectAutoEqProfile(_ id: String?) {
        withAnimation(.spring(response: 0.28, dampingFraction: 0.82)) {
            persistAndSync { $0.autoEqProfileId = id }
        }
        if let profile = AutoEqDatabase.profile(forId: id) {
            bannerMessage = "AutoEQ Calibration: \(profile.displayName) (650ms ramp)"
        } else {
            bannerMessage = "AutoEQ Headphone Calibration Off"
        }
    }

    public func refreshAudioProcesses() {
        activeAudioProcesses = audioEngine.listActiveAudioProcesses()
        physicalOutputOptions = audioEngine.listPhysicalOutputDevices()
        evaluateCallClarityAndPerAppProfiles()
    }

    public func updatePerAppRule(
        bundleId: String,
        displayName: String,
        volumeMultiplier: Double? = nil,
        isMuted: Bool? = nil,
        outputDeviceUID: String?? = nil,
        eqPresetId: String?? = nil,
        bypassEq: Bool? = nil
    ) {
        persistAndSync { cfg in
            var rule = cfg.perAppRules[bundleId] ?? PerAppAudioRule(key: bundleId, displayName: displayName)
            rule.displayName = displayName
            if let v = volumeMultiplier { rule.volumeMultiplier = min(max(v, 0.0), 2.0) }
            if let m = isMuted { rule.isMuted = m }
            if let out = outputDeviceUID { rule.outputDeviceUID = out }
            if let eq = eqPresetId { rule.eqPresetId = eq }
            if let by = bypassEq { rule.bypassEq = by }
            cfg.perAppRules[bundleId] = rule
        }
        evaluateCallClarityAndPerAppProfiles()
    }

    public func setDspEnabled(_ enabled: Bool) {
        withAnimation(.spring(response: 0.25, dampingFraction: 0.82)) {
            persistAndSync { $0.dspEnabled = enabled }
        }
    }

    public func setKeepAliveInMenuBar(_ enabled: Bool) {
        guard config.permanentBackgroundMode != enabled else { return }
        persistAndSync { $0.permanentBackgroundMode = enabled }
        if !enabled {
            NSApp.setActivationPolicy(.regular)
        }
        bannerMessage = enabled
            ? "Menu Bar Persistence ON (closing window hides Dock icon & keeps DSP active)"
            : "Auto-Quit on Window Close ON"
    }

    public func setLaunchAtLogin(_ enabled: Bool) {
        if #available(macOS 13.0, *) {
            do {
                if enabled {
                    try SMAppService.mainApp.register()
                } else {
                    try SMAppService.mainApp.unregister()
                }
                let registered = SMAppService.mainApp.status == .enabled
                persistAndSync { $0.launchAtLogin = registered }
                bannerMessage = registered
                    ? "Launch at Login enabled via SMAppService.mainApp"
                    : "Launch at Login disabled"
            } catch {
                let actual = SMAppService.mainApp.status == .enabled
                persistAndSync { $0.launchAtLogin = actual }
                bannerMessage = "Launch at Login failed (move app to /Applications and retry): \(error.localizedDescription)"
            }
        }
    }

    public func setBackgroundTheme(_ theme: AppBackgroundTheme) {
        withAnimation(.easeInOut(duration: 0.22)) {
            persistAndSync { $0.backgroundTheme = theme }
        }
    }

    public func setCustomBackgroundPrimary(_ color: Color) {
        let argb = MacThemeTokens.colorToArgb(color)
        persistAndSync {
            $0.backgroundTheme = .CUSTOM_GRADIENT
            $0.customBackgroundPrimaryArgb = argb
        }
    }

    public func setCustomBackgroundSecondary(_ color: Color) {
        let argb = MacThemeTokens.colorToArgb(color)
        persistAndSync {
            $0.backgroundTheme = .CUSTOM_GRADIENT
            $0.customBackgroundSecondaryArgb = argb
            $0.customBackgroundSolidOnly = false
        }
    }

    public func setCustomBackgroundSolidOnly(_ solidOnly: Bool) {
        persistAndSync {
            $0.backgroundTheme = .CUSTOM_GRADIENT
            $0.customBackgroundSolidOnly = solidOnly
        }
    }

    public func setCustomThemeAccent(_ color: Color) {
        let argb = MacThemeTokens.colorToArgb(color)
        persistAndSync {
            $0.backgroundTheme = .CUSTOM_GRADIENT
            $0.customThemeAccentArgb = argb
        }
    }

    public func selectPreset(_ id: String) {
        let canonical = MacBuiltInPresets.resolveCanonicalId(id)
        guard let preset = MacBuiltInPresets.findById(canonical)
                ?? config.customPresets.first(where: { $0.id == canonical }) else { return }
        audioEngine.clearAdaptiveBandOffsets()
        withAnimation(.spring(response: 0.30, dampingFraction: 0.82)) {
            persistAndSync { cfg in
                cfg.activePresetId = preset.id
                cfg.autoGenrePresetMode = false
                cfg.isModifiedFromPreset = false
                cfg.bands = preset.bands.map { $0.clamped() }
                cfg.preampDb = preset.preampDb
                cfg.autoPreamp = preset.autoPreamp
                cfg.bassBoostPercent = preset.bassBoostPercent
                cfg.virtualizerPercent = preset.virtualizerPercent
                cfg.speakerHighPassHz = preset.highPassHz
                cfg.mbcEnabled = preset.mbcEnabled
                cfg.volumeBoostPercent = min(max(preset.volumeBoostPercent, 100.0), 200.0)
                cfg.subBassPunchPercent = preset.subBassPunchPercent
                cfg.fidelityEnhancerPercent = preset.fidelityEnhancerPercent
                cfg.limiterEnabled = preset.limiterEnabled || cfg.volumeBoostPercent > 100.5
                cfg.stageMode = preset.stageMode
                cfg.devicePresetMap[connectedOutput.profile.rawValue] = preset.id
            }
        }
    }

    public func toggleFavoritePreset(_ id: String) {
        persistAndSync { cfg in
            if let idx = cfg.favoritePresetIds.firstIndex(of: id) {
                cfg.favoritePresetIds.remove(at: idx)
            } else {
                cfg.favoritePresetIds.append(id)
            }
        }
    }

    public func updateBandGain(index: Int, gainDb: Double) {
        selectedBandIndex = min(max(index, 0), 9)
        if config.autoGenrePresetMode {
            audioEngine.clearAdaptiveBandOffsets()
        }
        persistAndSync { cfg in
            guard index < cfg.bands.count else { return }
            cfg.autoGenrePresetMode = false
            cfg.bands[index].gainDb = gainDb
            cfg.bands[index] = cfg.bands[index].clamped()
            cfg.isModifiedFromPreset = true
        }
    }

    public func updateBandQ(index: Int, qFactor: Double) {
        selectedBandIndex = min(max(index, 0), 9)
        persistAndSync { cfg in
            guard index < cfg.bands.count else { return }
            cfg.bands[index].qFactor = qFactor
            cfg.bands[index] = cfg.bands[index].clamped()
            cfg.isModifiedFromPreset = true
        }
    }

    public func resetFlat() {
        withAnimation(.spring(response: 0.30, dampingFraction: 0.82)) {
            persistAndSync { cfg in
                cfg.bands = PersistedDspConfig.defaultFlatBands()
                cfg.isModifiedFromPreset = true
            }
        }
        bannerMessage = "All 10 bands reset to 0.0 dB flat (650ms ramp)"
    }

    public func setPreampDb(_ db: Double) {
        persistAndSync {
            $0.preampDb = db
            $0.isModifiedFromPreset = true
        }
    }

    public func setAutoPreamp(_ enabled: Bool) {
        persistAndSync { $0.autoPreamp = enabled }
    }

    public func setLimiterEnabled(_ enabled: Bool) {
        persistAndSync { cfg in
            cfg.limiterEnabled = enabled || cfg.volumeBoostPercent > 100.5
        }
    }

    public func setMbcEnabled(_ enabled: Bool) {
        persistAndSync { $0.mbcEnabled = enabled }
    }

    public func setBassBoost(_ percent: Double) {
        persistAndSync {
            $0.bassBoostPercent = min(max(percent, 0.0), 100.0)
            $0.isModifiedFromPreset = true
        }
    }

    public func setVirtualizer(_ percent: Double) {
        persistAndSync {
            $0.virtualizerPercent = min(max(percent, 0.0), 100.0)
            $0.isModifiedFromPreset = true
        }
    }

    public func setOrbit3dEnabled(_ enabled: Bool) {
        persistAndSync { $0.orbit3dEnabled = enabled }
        bannerMessage = enabled ? "8D / 3D Ear-to-Ear Orbit Audio ON" : "8D / 3D Orbit Audio OFF"
    }

    public func setOrbit3dSpeedHz(_ speedHz: Double) {
        persistAndSync { $0.orbit3dSpeedHz = min(max(speedHz, 0.05), 0.50) }
    }

    public func setOrbit3dDepthPercent(_ depth: Double) {
        persistAndSync { $0.orbit3dDepthPercent = min(max(depth, 15.0), 100.0) }
    }

    public func setStereoBalance(_ balance: Double) {
        persistAndSync { $0.stereoBalance = min(max(balance, -100.0), 100.0) }
    }

    public func setAutoDeviceSwitch(_ enabled: Bool) {
        persistAndSync { $0.autoDeviceSwitch = enabled }
    }

    public func setVisualizerEnabled(_ enabled: Bool) {
        persistAndSync { $0.visualizerEnabled = enabled }
    }

    public func setVisualizerStyle(_ style: VisualizerStyle) {
        persistAndSync { $0.visualizerStyle = style }
    }

    public func setVisualizerPalette(_ palette: VisualizerPalette) {
        persistAndSync { $0.visualizerPalette = palette }
    }

    public func setVisualizerSensitivity(_ value: Double) {
        persistAndSync { $0.visualizerSensitivity = value }
    }

    public func setEdgeLightingEnabled(_ enabled: Bool) {
        persistAndSync { $0.edgeLightingEnabled = enabled }
    }

    public func setEdgeBezelOverlay(_ enabled: Bool) {
        persistAndSync {
            if enabled { $0.edgeLightingEnabled = true }
            $0.edgeOverlayOverOtherApps = enabled
        }
    }

    public func setEdgeTriggerMode(_ mode: EdgeTriggerMode) {
        persistAndSync { $0.edgeTriggerMode = mode }
    }

    public func setEdgeColorTheme(_ theme: EdgeColorTheme) {
        persistAndSync {
            $0.edgeColorTheme = theme
            if !$0.edgeLightingEnabled {
                $0.edgeLightingEnabled = true
            }
        }
    }

    public func setEdgeCustomColor(_ color: Color) {
        let argb = MacThemeTokens.colorToArgb(color)
        persistAndSync {
            $0.edgeCustomColorArgb = argb
            $0.edgeColorTheme = .CUSTOM
            $0.edgeLightingEnabled = true
        }
    }

    public func setEdgeCustomColorArgb(_ argb: Int64) {
        persistAndSync {
            $0.edgeCustomColorArgb = argb
            $0.edgeColorTheme = .CUSTOM
            $0.edgeLightingEnabled = true
        }
    }

    public func setEdgeThickness(_ dp: Double) {
        persistAndSync { $0.edgeThicknessDp = min(max(dp, 2.0), 16.0) }
    }

    public func setEdgeOpacity(_ opacity: Double) {
        persistAndSync { $0.edgeOpacity = min(max(opacity, 0.20), 1.0) }
    }

    public func setEdgeSpeed(_ speed: Double) {
        persistAndSync { $0.edgeSpeed = min(max(speed, 0.30), 2.50) }
    }

    // MARK: - Custom Presets Save / Edit / Delete

    public func saveCustomPreset(name: String, subtitle: String = "Custom Apple Silicon 10-band curve") {
        let clean = name.trimmingCharacters(in: .whitespacesAndNewlines)
        let finalName = clean.isEmpty ? "M4 Custom Profile" : clean
        let cleanSub = subtitle.trimmingCharacters(in: .whitespacesAndNewlines)
        let id = "custom_" + String(UUID().uuidString.prefix(8)).lowercased()
        let preset = EqPreset(
            id: id,
            name: finalName,
            subtitle: cleanSub.isEmpty ? "Custom Apple Silicon 10-band curve" : cleanSub,
            category: "Custom",
            isBuiltIn: false,
            bands: config.bands,
            preampDb: config.preampDb,
            autoPreamp: config.autoPreamp,
            bassBoostPercent: config.bassBoostPercent,
            virtualizerPercent: config.virtualizerPercent,
            limiterEnabled: config.limiterEnabled,
            mbcEnabled: config.mbcEnabled,
            volumeBoostPercent: config.volumeBoostPercent,
            subBassPunchPercent: config.subBassPunchPercent,
            fidelityEnhancerPercent: config.fidelityEnhancerPercent,
            stageMode: config.stageMode,
            highPassHz: config.speakerHighPassHz
        )
        persistAndSync { cfg in
            cfg.customPresets.append(preset)
            cfg.activePresetId = preset.id
            cfg.isModifiedFromPreset = false
            cfg.devicePresetMap[connectedOutput.profile.rawValue] = preset.id
        }
        bannerMessage = "Saved custom preset '\(finalName)'"
    }

    public func updateCustomPreset(
        id: String,
        newName: String,
        newSubtitle: String,
        overwriteWithCurrentCurve: Bool = true
    ) {
        let cleanName = newName.trimmingCharacters(in: .whitespacesAndNewlines)
        let cleanSub = newSubtitle.trimmingCharacters(in: .whitespacesAndNewlines)
        persistAndSync { cfg in
            guard let idx = cfg.customPresets.firstIndex(where: { $0.id == id }) else { return }
            if !cleanName.isEmpty {
                cfg.customPresets[idx].name = cleanName
            }
            if !cleanSub.isEmpty {
                cfg.customPresets[idx].subtitle = cleanSub
            }
            if overwriteWithCurrentCurve {
                cfg.customPresets[idx].bands = cfg.bands
                cfg.customPresets[idx].preampDb = cfg.preampDb
                cfg.customPresets[idx].autoPreamp = cfg.autoPreamp
                cfg.customPresets[idx].bassBoostPercent = cfg.bassBoostPercent
                cfg.customPresets[idx].virtualizerPercent = cfg.virtualizerPercent
                cfg.customPresets[idx].limiterEnabled = cfg.limiterEnabled
                cfg.customPresets[idx].mbcEnabled = cfg.mbcEnabled
                cfg.customPresets[idx].volumeBoostPercent = cfg.volumeBoostPercent
                cfg.customPresets[idx].subBassPunchPercent = cfg.subBassPunchPercent
                cfg.customPresets[idx].fidelityEnhancerPercent = cfg.fidelityEnhancerPercent
                cfg.customPresets[idx].highPassHz = cfg.speakerHighPassHz
                cfg.customPresets[idx].stageMode = cfg.stageMode
                if cfg.activePresetId == id {
                    cfg.isModifiedFromPreset = false
                }
            }
        }
        bannerMessage = "Updated custom preset '\(cleanName.isEmpty ? id : cleanName)'"
    }

    public func deleteCustomPreset(_ id: String) {
        persistAndSync { cfg in
            cfg.customPresets.removeAll { $0.id == id }
            cfg.favoritePresetIds.removeAll { $0 == id }
            if cfg.activePresetId == id {
                cfg.activePresetId = "m4_air_speakers_master"
                if let fallback = MacBuiltInPresets.findById("m4_air_speakers_master") {
                    cfg.bands = fallback.bands
                }
            }
        }
    }

    // MARK: - Community Presets Hub

    public func refreshCommunityPresets() {
        communityService.refreshFromRemote { [weak self] items, isLive, updatedAt in
            Task { @MainActor in
                guard let self = self else { return }
                self.communityPresets = items
                self.isCommunityFromLiveNetwork = isLive
                self.communityUpdatedAt = updatedAt
            }
        }
    }

    public func upvoteCommunityPreset(_ id: String) {
        communityPresets = communityService.toggleUpvote(presetId: id, current: communityPresets)
    }

    public func applyCommunityPreset(_ item: CommunityPresetItem, saveToCustom: Bool) {
        communityPresets = communityService.incrementDownload(presetId: item.id, current: communityPresets)
        let preset = communityService.toEqPreset(item)
        withAnimation(.spring(response: 0.30, dampingFraction: 0.82)) {
            persistAndSync { cfg in
                if saveToCustom {
                    cfg.customPresets.append(preset)
                    cfg.activePresetId = preset.id
                }
                cfg.autoGenrePresetMode = false
                cfg.bands = preset.bands
                cfg.preampDb = preset.preampDb
                cfg.autoPreamp = preset.autoPreamp
                cfg.bassBoostPercent = preset.bassBoostPercent
                cfg.virtualizerPercent = preset.virtualizerPercent
                cfg.isModifiedFromPreset = !saveToCustom
            }
        }
        bannerMessage = saveToCustom
            ? "Saved & applied community preset '\(item.name)'"
            : "Applied community preset '\(item.name)'"
    }

    public func copyCommunitySubmissionJson(name: String, author: String) {
        let json = communityService.encodeSubmissionJson(name: name, author: author, config: config)
        NSPasteboard.general.clearContents()
        NSPasteboard.general.setString(json, forType: .string)
        bannerMessage = "Copied Community Preset submission JSON to clipboard"
    }

    // MARK: - .eqpro Share / Export-Import & Full JSON Backup/Restore

    public func currentExportablePreset() -> EqPreset {
        if let active = activePreset, !config.isModifiedFromPreset {
            return active
        }
        return EqPreset(
            id: "custom_live",
            name: (activePreset?.name ?? "Studio Curve") + " (Custom)",
            subtitle: "Exported from Equiliser Pro for macOS — v1.1.9",
            category: "Custom",
            isBuiltIn: false,
            bands: config.bands,
            preampDb: config.preampDb,
            autoPreamp: config.autoPreamp,
            bassBoostPercent: config.bassBoostPercent,
            virtualizerPercent: config.virtualizerPercent,
            limiterEnabled: config.limiterEnabled,
            mbcEnabled: config.mbcEnabled,
            volumeBoostPercent: config.volumeBoostPercent,
            subBassPunchPercent: config.subBassPunchPercent,
            fidelityEnhancerPercent: config.fidelityEnhancerPercent,
            stageMode: config.stageMode,
            highPassHz: config.speakerHighPassHz
        )
    }

    public func exportCurrentPresetAsEqProPanel(_ explicitPreset: EqPreset? = nil) {
        let target = explicitPreset ?? currentExportablePreset()
        let panel = NSSavePanel()
        panel.title = "Export Equiliser Pro Preset (.eqpro)"
        panel.nameFieldStringValue = MacPresetShareService.sanitizeFileName(target.name, ext: ".eqpro")
        panel.allowedContentTypes = [UTType(filenameExtension: "eqpro") ?? .json, .json]
        if panel.runModal() == .OK, let url = panel.url {
            do {
                let data = try MacPresetShareService.encodePresetToEqProData(target)
                try data.write(to: url, options: .atomic)
                bannerMessage = "Exported '\(target.name)' to \(url.lastPathComponent)"
            } catch {
                bannerMessage = "Export failed: \(error.localizedDescription)"
            }
        }
    }

    public func copyCurrentPresetShareLink(_ explicitPreset: EqPreset? = nil) {
        let target = explicitPreset ?? currentExportablePreset()
        let link = MacPresetShareService.encodePresetToDeepLink(target)
        NSPasteboard.general.clearContents()
        NSPasteboard.general.setString(link, forType: .string)
        bannerMessage = "Copied eqpro:// share link for '\(target.name)' to clipboard"
    }

    public func importPresetOrBackupFilePanel() {
        let panel = NSOpenPanel()
        panel.title = "Import .eqpro Preset, AutoEQ (.txt), or Full JSON Backup"
        var types: [UTType] = [.json, .plainText, .text, .data]
        if let eqType = UTType(filenameExtension: "eqpro") {
            types.insert(eqType, at: 0)
        }
        panel.allowedContentTypes = types
        panel.allowsMultipleSelection = false
        if panel.runModal() == .OK, let url = panel.url {
            handleIncomingOpenURL(url)
        }
    }

    public func importFromShareCodeText(_ rawCode: String) {
        do {
            let result = try MacPresetShareService.parseIncomingPayload(rawCode, nameHint: "Shared Preset")
            applyImportedResult(result)
        } catch {
            bannerMessage = "Import failed: \(error.localizedDescription)"
        }
    }

    public func handleIncomingOpenURL(_ url: URL) {
        if url.scheme?.lowercased() == "eqpro" {
            importFromShareCodeText(url.absoluteString)
            return
        }
        do {
            let rawText = try String(contentsOf: url, encoding: .utf8)
            let hint = url.deletingPathExtension().lastPathComponent
            let result = try MacPresetShareService.parseIncomingPayload(rawText, nameHint: hint)
            applyImportedResult(result)
        } catch {
            bannerMessage = "Import error: \(error.localizedDescription)"
        }
    }

    private func applyImportedResult(_ result: MacIncomingImportResult) {
        switch result {
        case .singlePreset(let preset):
            withAnimation(.spring(response: 0.30, dampingFraction: 0.82)) {
                persistAndSync { cfg in
                    cfg.customPresets.append(preset)
                    cfg.activePresetId = preset.id
                    cfg.bands = preset.bands
                    cfg.preampDb = preset.preampDb
                    cfg.autoPreamp = preset.autoPreamp
                    cfg.bassBoostPercent = preset.bassBoostPercent
                    cfg.virtualizerPercent = preset.virtualizerPercent
                    cfg.isModifiedFromPreset = false
                }
            }
            bannerMessage = "Imported & applied preset '\(preset.name)'"

        case .fullBackup(let payload):
            withAnimation(.spring(response: 0.30, dampingFraction: 0.82)) {
                persistAndSync { cfg in
                    let existingIds = Set(cfg.customPresets.map(\.id))
                    let fresh = payload.customPresets.filter { !existingIds.contains($0.id) }
                    if let importedCfg = payload.currentConfig {
                        cfg = Self.sanitized(importedCfg)
                    }
                    if let bt = payload.bluetoothBindings {
                        for (k, v) in bt { cfg.bluetoothPresetBindings[k] = v }
                    }
                    if let apps = payload.perAppProfiles {
                        for (k, v) in apps { cfg.perAppRules[k] = v }
                    }
                    if let favs = payload.favoritePresetIds, !favs.isEmpty {
                        cfg.favoritePresetIds = favs
                    }
                    cfg.customPresets.append(contentsOf: fresh)
                }
            }
            bannerMessage = "Restored full JSON backup (\(payload.customPresets.count) custom preset(s))"
        }
    }

    public func importAutoEqFilePanel() {
        importPresetOrBackupFilePanel()
    }

    public func exportCrossPlatformBackupPanel() {
        let panel = NSSavePanel()
        panel.title = "Export Full Equiliser Pro JSON Backup (v1.1.9)"
        panel.nameFieldStringValue = "equiliser_pro_v3_full_backup.json"
        panel.allowedContentTypes = [.json]
        if panel.runModal() == .OK, let url = panel.url {
            let payload = EquiliserBackupPayload(
                version: 3,
                activePresetId: config.activePresetId,
                autoDeviceSwitch: config.autoDeviceSwitch,
                autoGenrePresetMode: config.autoGenrePresetMode,
                devicePresetMap: config.devicePresetMap,
                customPresets: config.customPresets,
                bluetoothBindings: config.bluetoothPresetBindings,
                perAppProfiles: config.perAppRules,
                favoritePresetIds: config.favoritePresetIds,
                currentConfig: config
            )
            let encoder = JSONEncoder()
            encoder.outputFormatting = [.prettyPrinted, .sortedKeys]
            if let data = try? encoder.encode(payload) {
                try? data.write(to: url, options: .atomic)
                bannerMessage = "Full JSON backup saved (presets, Bluetooth & per-app rules included)"
            }
        }
    }

    public func importCrossPlatformBackupPanel() {
        importPresetOrBackupFilePanel()
    }

    // MARK: - Onboarding, What's New & Rating Actions

    public func toggleOnboardingTestSample() {
        if isPlayingOnboardingSample {
            audioEngine.stopOnboardingTestSample()
            isPlayingOnboardingSample = false
        } else {
            isPlayingOnboardingSample = true
            audioEngine.playOnboardingTestSample(config: buildEngineConfig(from: config)) { [weak self] in
                Task { @MainActor in
                    self?.isPlayingOnboardingSample = false
                }
            }
        }
    }

    public func auditionPresetInOnboarding(_ presetId: String) {
        selectPreset(presetId)
        isPlayingOnboardingSample = true
        audioEngine.playOnboardingTestSample(config: buildEngineConfig(from: config)) { [weak self] in
            Task { @MainActor in
                self?.isPlayingOnboardingSample = false
            }
        }
    }

    public func finishInteractiveOnboarding() {
        audioEngine.stopOnboardingTestSample()
        isPlayingOnboardingSample = false
        showOnboardingModal = false
        showSetupGuideSheet = false
        setupGuideHighlightPermission = false
        engagementManager.markWhatsNewSeen()
        if !config.hasCompletedOnboarding {
            persistAndSync { $0.hasCompletedOnboarding = true }
        }
    }

    public func dismissWhatsNewModal() {
        showWhatsNewModal = false
        engagementManager.markWhatsNewSeen()
    }

    public func submitPositiveRatingOrFeedback() {
        showRatingBanner = false
        engagementManager.markRatingDoneOrDismissed()
        if let url = URL(string: "https://github.com/akarsh-tiwari/Equiliser-pro/releases") {
            NSWorkspace.shared.open(url)
        }
        bannerMessage = "Thank you for supporting Equiliser Pro v1.1.9!"
    }

    public func snoozeRatingBanner() {
        showRatingBanner = false
        engagementManager.snoozeRatingPrompt()
    }

    public func dismissRatingBannerPermanently() {
        showRatingBanner = false
        engagementManager.markRatingDoneOrDismissed()
    }

    // MARK: - Audio File Audition & System Loopback

    public func openReferenceAudioFilePanel() {
        let panel = NSOpenPanel()
        panel.title = "Open Hi-Res Audio Track (FLAC / ALAC / WAV / MP3 / M4A)"
        panel.allowedContentTypes = [.audio]
        panel.allowsMultipleSelection = false
        if panel.runModal() == .OK, let url = panel.url {
            do {
                try audioEngine.loadAndPlayAudioFile(url: url, config: buildEngineConfig(from: config))
                isPlayingReferenceFile = audioEngine.isPlayingFile
                loadedTrackTitle = audioEngine.loadedTrackName
                reconcileDisplayTimer()
            } catch {
                bannerMessage = "Playback error: \(error.localizedDescription)"
            }
        }
    }

    public func toggleReferencePlayback() {
        audioEngine.togglePlayPause()
        isPlayingReferenceFile = audioEngine.isPlayingFile
        reconcileDisplayTimer()
    }

    public func toggleSystemLoopback() {
        let next = !isSystemLoopbackActive
        if next {
            guard #available(macOS 14.2, *) else {
                bannerMessage = "Requires macOS 14.2 Sonoma or newer for driverless audio processing"
                return
            }
        }
        do {
            try audioEngine.setSystemLoopbackEnabled(next, config: buildEngineConfig(from: config))
            isSystemLoopbackActive = audioEngine.isLoopbackRunning
            reconcileDisplayTimer()
            if next {
                setupGuideHighlightPermission = false
                bannerMessage = "Driverless CoreAudio Process Tap Active (Zero Mic • 64-bit vDSP • 15m Auto-Suspend)"
                refreshAudioProcesses()
            } else {
                bannerMessage = "System Audio DSP Stopped"
            }
        } catch {
            isSystemLoopbackActive = audioEngine.isLoopbackRunning
            setupGuideHighlightPermission = true
            showSetupGuideSheet = true
            bannerMessage = error.localizedDescription
        }
    }

    public func relaunchAppToApplyPermissions() {
        let bundleURL = Bundle.main.bundleURL
        let cfg = NSWorkspace.OpenConfiguration()
        cfg.createsNewApplicationInstance = true
        NSWorkspace.shared.openApplication(at: bundleURL, configuration: cfg) { _, _ in
            Task { @MainActor in
                try? await Task.sleep(nanoseconds: 150_000_000)
                NSApp.terminate(nil)
            }
        }
    }

    public func openSetupGuide(highlightPermission: Bool = false) {
        setupGuideHighlightPermission = highlightPermission
        showSetupGuideSheet = true
    }

    public func completeOnboarding() {
        finishInteractiveOnboarding()
    }

    public func openSystemAudioCapturePrivacySettings() {
        if #available(macOS 14.2, *) {
            audioEngine.probeSystemAudioCapturePermissionEntry()
        }
        let urls = [
            "x-apple.systempreferences:com.apple.preference.security?Privacy_AudioCapture",
            "x-apple.systempreferences:com.apple.settings.PrivacySecurity.extension?Privacy_AudioCapture",
            "x-apple.systempreferences:com.apple.preference.security?Privacy_ScreenCapture",
            "x-apple.systempreferences:com.apple.preference.security"
        ]
        for raw in urls {
            if let url = URL(string: raw), NSWorkspace.shared.open(url) {
                Task { @MainActor in
                    try? await Task.sleep(nanoseconds: 250_000_000)
                    if let settingsApp = NSRunningApplication.runningApplications(
                        withBundleIdentifier: "com.apple.systempreferences"
                    ).first {
                        if #available(macOS 14.0, *) {
                            settingsApp.activate()
                        } else {
                            settingsApp.activate(options: .activateIgnoringOtherApps)
                        }
                    }
                }
                return
            }
        }
    }

    // MARK: - Part 5 Calibration, Per-Ear Audiogram, Spatial Pose & Hardware Sample-Rate Query

    public func setTargetCurveMorphState(_ state: MacTargetCurveMorphState) {
        audioEngine.updateCalibrationState(targetMorph: state)
    }

    public func setHearingProfile(_ profile: MacHearingProfile) {
        audioEngine.updateCalibrationState(hearingProfile: profile)
    }

    public func setHeadTrackingPose(_ pose: MacHeadTrackingPose) {
        audioEngine.updateCalibrationState(headTrackingPose: pose)
    }

    public func applyCorrectiveBandDeltas(_ deltasDb: [Double], lockedIndices: Set<Int> = [], sourceLabel: String) {
        guard deltasDb.count >= 10 else { return }
        persistAndSync { cfg in
            for i in 0..<min(10, cfg.bands.count) {
                if lockedIndices.contains(i) { continue }
                let updated = min(max(cfg.bands[i].gainDb + deltasDb[i], -12.0), 12.0)
                cfg.bands[i].gainDb = (updated * 10.0).rounded() / 10.0
            }
            cfg.isModifiedFromPreset = true
        }
        bannerMessage = "Applied \(sourceLabel)"
    }

    public func activeHardwareSampleRateHz() -> Double {
        let rate = audioEngine.activeHardwareSampleRateHz()
        return rate > 8000.0 ? rate : (connectedOutput.sampleRateHz > 8000.0 ? connectedOutput.sampleRateHz : 48000.0)
    }

    // MARK: - Reversible Studio FX, CoreDSP v2, Daily Power Modes & Part 6 Ecosystem

    public func updateStudioSpatialFx(_ mutate: (inout MacStudioSpatialFxState) -> Void) {
        persistAndSync { cfg in
            mutate(&cfg.studioSpatialFx)
        }
    }

    public func setUseCoreDspV2(_ enabled: Bool) {
        persistAndSync { cfg in
            cfg.useCoreDspV2 = enabled
        }
        bannerMessage = enabled
            ? "CoreDSP C++20 v2 bridge requested (\(audioEngine.coreDspBridge.coreVersion))"
            : "Accelerate vDSP M-Series kernel active"
    }

    public func updateGamingFpsMode(_ mutate: (inout MacGamingFpsState) -> Void) {
        persistAndSync { cfg in
            mutate(&cfg.gamingFpsMode)
        }
    }

    public func updateCarMode(_ mutate: (inout MacCarModeState) -> Void) {
        persistAndSync { cfg in
            mutate(&cfg.carMode)
        }
    }

    public func updateBikeMode(_ mutate: (inout MacBikeModeState) -> Void) {
        persistAndSync { cfg in
            mutate(&cfg.bikeMode)
        }
    }

    public func updateAmbientMixer(_ mutate: (inout MacAmbientMixerState) -> Void) {
        persistAndSync { cfg in
            mutate(&cfg.ambientMixer)
        }
    }

    public func setEarHealthSafetyLock(enabled: Bool, maxBoostDb: Double) {
        let clampedMax = min(max(maxBoostDb, 0.0), 10.0)
        persistAndSync { cfg in
            cfg.earHealthMaxDbLockEnabled = enabled
            cfg.earHealthMaxBoostDb = clampedMax
            if enabled {
                let currentBoostDb = max(0.0, (cfg.volumeBoostPercent - 100.0) / 10.0)
                let enforcedDb = MacEarHealthMath.enforceSafetyLock(
                    requestedBoostDb: currentBoostDb,
                    lockEnabled: true,
                    maxAllowedBoostDb: clampedMax
                )
                cfg.volumeBoostPercent = 100.0 + enforcedDb * 10.0
            }
        }
    }

    public func resetEarHealthDailyDose() {
        earHealthDailyDosePercent = 0.0
        earHealthRisk = MacEarHealthMath.classifyRisk(dailyDosePercent: 0.0, estimatedSplDbA: earHealthSplDbA)
    }

    public func rotateLanPairingPin() {
        lanPairingPin = MacLanStudioProtocol.generateSixDigitPin()
        bannerMessage = "LAN Remote Pairing PIN rotated: \(lanPairingPin)"
    }

    public func exportCurrentPresetQrCode() -> String {
        let gains = config.bands.map(\.gainDb)
        let encoded = (try? MacQrEqProCodec.encodePresetToQrString(
            name: activePreset?.name ?? "Equiliser Pro Curve",
            subtitle: activePreset?.subtitle ?? "macOS Studio EQ",
            gainsDb: gains,
            preampDb: config.preampDb,
            bassBoostPercent: config.bassBoostPercent,
            virtualizerPercent: config.virtualizerPercent,
            autoEqProfileId: config.autoEqProfileId
        )) ?? ""
        lastQrExportCode = encoded
        if !encoded.isEmpty {
            NSPasteboard.general.clearContents()
            NSPasteboard.general.setString(encoded, forType: .string)
            bannerMessage = "Copied EQQR2 preset code to clipboard"
        }
        return encoded
    }

    @discardableResult
    public func importPresetFromQrCode(_ qrString: String) -> Bool {
        guard let payload = try? MacQrEqProCodec.decodeQrString(qrString) else {
            bannerMessage = "Invalid EQQR2 code or CRC32 checksum mismatch"
            return false
        }
        persistAndSync { cfg in
            for i in 0..<min(10, min(cfg.bands.count, payload.g.count)) {
                cfg.bands[i].gainDb = Double(payload.g[i]) / 10.0
            }
            cfg.preampDb = Double(payload.p) / 10.0
            cfg.bassBoostPercent = Double(payload.b)
            cfg.virtualizerPercent = Double(payload.r)
            cfg.autoEqProfileId = payload.a
            cfg.isModifiedFromPreset = true
        }
        bannerMessage = "Imported QR preset '\(payload.n)'"
        return true
    }

    public func updateWatchPartyClockSample(t1: Int64, t2: Int64, t3: Int64, t4: Int64) {
        watchPartyClockSync = MacWatchPartyProtocol.computeClockSync(t1: t1, t2: t2, t3: t3, t4: t4)
    }

    public func encryptConfigForCloud(passphrase: String) -> Result<String, Error> {
        let encoder = JSONEncoder()
        encoder.outputFormatting = [.sortedKeys]
        do {
            let plainData = try encoder.encode(config)
            let plainJson = String(decoding: plainData, as: UTF8.self)
            let envelope = try MacEncryptedCloudCrypto.encryptToEnvelopeJson(
                plaintext: plainJson,
                passphrase: passphrase,
                deviceName: Host.current().localizedName ?? "Mac"
            )
            lastEncryptedCloudEnvelope = envelope
            NSPasteboard.general.clearContents()
            NSPasteboard.general.setString(envelope, forType: .string)
            bannerMessage = "Encrypted AES-256-GCM cloud sync envelope copied"
            return .success(envelope)
        } catch {
            bannerMessage = "Cloud encrypt failed: \(error.localizedDescription)"
            return .failure(error)
        }
    }

    public func decryptAndRestoreCloudEnvelope(_ envelopeJson: String, passphrase: String) -> Result<String, Error> {
        do {
            let plain = try MacEncryptedCloudCrypto.decryptEnvelopeJson(envelopeJson, passphrase: passphrase)
            let decoded = try JSONDecoder().decode(PersistedDspConfig.self, from: Data(plain.utf8))
            let clean = Self.sanitized(decoded)
            config = clean
            syncEffectiveEngineParameters()
            writeConfigToDisk(clean)
            bannerMessage = "Restored encrypted AES-256-GCM cloud profile"
            return .success("Restored profile (\(clean.activePresetId))")
        } catch {
            bannerMessage = "Cloud decrypt failed: \(error.localizedDescription)"
            return .failure(error)
        }
    }

    public func exportEditableAiRulesJson() -> String {
        let encoder = JSONEncoder()
        encoder.outputFormatting = [.prettyPrinted, .sortedKeys]
        if let data = try? encoder.encode(aiProfileStore.aiRules) {
            return String(decoding: data, as: UTF8.self)
        }
        return "{}"
    }

    public func importEditableAiRulesJson(_ json: String) -> Result<String, Error> {
        do {
            let rules = try JSONDecoder().decode(MacAiRulesProfile.self, from: Data(json.utf8))
            aiProfileStore.setAiRules(rules)
            bannerMessage = "Validated & applied ai_rules.json"
            return .success("Applied ai_rules.json (vocalPriority \(Int(rules.vocalPriority * 100))%)")
        } catch {
            return .failure(error)
        }
    }

    public func exportEditableEqProJson() -> String {
        let file = MacEqProPresetFile(
            id: config.activePresetId,
            name: activePreset?.name ?? "Custom",
            bandsDb: config.bands.map(\.gainDb),
            preampDb: config.preampDb,
            lockedAgainstAi: config.aiControlMode == .manualCustom
        )
        let encoder = JSONEncoder()
        encoder.outputFormatting = [.prettyPrinted, .sortedKeys]
        if let data = try? encoder.encode(file) {
            return String(decoding: data, as: UTF8.self)
        }
        return "{}"
    }

    public func importEditableEqProJson(_ json: String) -> Result<String, Error> {
        do {
            let file = try JSONDecoder().decode(MacEqProPresetFile.self, from: Data(json.utf8))
            aiProfileStore.saveManualPreset(file)
            persistAndSync { cfg in
                for i in 0..<min(10, min(cfg.bands.count, file.bandsDb.count)) {
                    cfg.bands[i].gainDb = min(max(file.bandsDb[i], -12.0), 12.0)
                }
                cfg.preampDb = min(max(file.preampDb, DspConstants.minPreampDb), DspConstants.maxPreampDb)
                cfg.isModifiedFromPreset = true
            }
            bannerMessage = "Validated & applied .eqpro preset '\(file.name)'"
            return .success("Applied .eqpro preset '\(file.name)'")
        } catch {
            return .failure(error)
        }
    }

    public func shutdownForTermination() {
        updateActivityScheduler?.invalidate()
        updateActivityScheduler = nil
        displayTimer?.invalidate()
        displayTimer = nil
        automationMonitorTimer?.invalidate()
        automationMonitorTimer = nil
        sleepTimer?.invalidate()
        sleepTimer = nil
        audioEngine.shutdownAll()
    }
}
