import Foundation
import SwiftUI

public enum MenuBarDspConstants {
    public static let marketingVersion: String = "1.0.1"
    public static let projectVersion: Int = 4
    public static let versionDisplay: String = "v1.0.1"
    public static let crossfadeDurationSec: Double = 0.650
    public static let smartAutoStabilityDurationSec: TimeInterval = 4.0
    public static let defaultIdleAutoSuspendSec: Double = 15.0 * 60.0
    public static let sleepFadeOutSec: Double = 15.0

    public static let isoFrequencies: [Double] = [32, 64, 125, 250, 500, 1000, 2000, 4000, 8000, 16000]
    public static let isoShortLabels: [String] = ["32", "64", "125", "250", "500", "1k", "2k", "4k", "8k", "16k"]
    public static let minGainDb: Double = -12.0
    public static let maxGainDb: Double = 12.0
    public static let minQ: Double = 0.7
    public static let maxQ: Double = 4.0
    public static let defaultQ: Double = 1.2
}

public enum MenuBarLanguage: String, Codable, CaseIterable, Identifiable {
    case english = "en"
    case hindi = "hi"

    public var id: String { rawValue }
    public var badge: String { self == .english ? "EN" : "हिंदी" }
}

public enum MenuBarL10n {
    public static func tr(_ key: String, _ lang: MenuBarLanguage) -> String {
        switch (key, lang) {
        case ("title", .hindi): return "इक्वलाइज़र प्रो"
        case ("title", _): return "Equiliser Pro"
        case ("version", .hindi): return "v1.0.1 (संस्करण 1.0.1)"
        case ("version", _): return "v1.0.1"
        case ("bass_boost", .hindi): return "बेस बूस्ट"
        case ("bass_boost", _): return "Bass Boost"
        case ("preamp", .hindi): return "प्रीएम्प गेन"
        case ("preamp", _): return "Preamp Gain"
        case ("sleep", .hindi): return "स्लीप टाइमर"
        case ("sleep", _): return "Sleep Timer"
        case ("karaoke", .hindi): return "कराओके (300Hz–3.5kHz)"
        case ("karaoke", _): return "Karaoke (300Hz–3.5kHz)"
        case ("booster", .hindi): return "सेफ़ बूस्टर"
        case ("booster", _): return "Safe Booster"
        case ("autoeq", .hindi): return "50 AutoEQ और ब्लूटूथ"
        case ("autoeq", _): return "50 AutoEQ & BT"
        case ("apps", .hindi): return "प्रति-ऐप और कॉल"
        case ("apps", _): return "Per-App & Calls"
        case ("community", .hindi): return "कम्युनिटी और शेयर"
        case ("community", _): return "Community & .eqpro"
        case ("eq_tab", .hindi): return "10-बैंड EQ"
        case ("eq_tab", _): return "10-Band EQ"
        case ("whats_new", .hindi): return "Equiliser Pro — v1.0.1 में नया क्या है"
        case ("whats_new", _): return "What's New in Equiliser Pro — v1.0.1"
        case ("launch_login", .hindi): return "लॉगिन पर शुरू करें"
        case ("launch_login", _): return "Launch at Login"
        case ("quit", .hindi): return "बंद करें"
        case ("quit", _): return "Quit"
        default: return key
        }
    }
}

public enum MenuBarPopoverTab: String, CaseIterable, Identifiable {
    case eq = "EQ"
    case autoEqBt = "AUTOEQ_BT"
    case perAppCalls = "APPS_CALLS"
    case communityShare = "COMMUNITY_SHARE"

    public var id: String { rawValue }

    public func label(_ lang: MenuBarLanguage) -> String {
        switch self {
        case .eq: return MenuBarL10n.tr("eq_tab", lang)
        case .autoEqBt: return MenuBarL10n.tr("autoeq", lang)
        case .perAppCalls: return MenuBarL10n.tr("apps", lang)
        case .communityShare: return MenuBarL10n.tr("community", lang)
        }
    }
}

public enum MenuBarOutputRouteKind: String, Codable {
    case builtInSpeakers = "Built-in Speakers"
    case bluetoothHeadphones = "Bluetooth Headphones"
    case usbDac = "USB DAC"
    case wiredHeadphones = "Wired Headphones"
}

public enum MenuBarTheme: String, Codable, CaseIterable, Identifiable {
    case amoledPitchBlack = "AMOLED_PITCH_BLACK"
    case frostedTranslucentGlass = "FROSTED_TRANSLUCENT_GLASS"
    case midnightCyberpunkNeon = "MIDNIGHT_CYBERPUNK_NEON"
    case warmStudioAmber = "WARM_STUDIO_AMBER"
    case minimalistLightSilver = "MINIMALIST_LIGHT_SILVER"
    case customGradient = "CUSTOM_GRADIENT"

    public var id: String { rawValue }

    public var title: String {
        switch self {
        case .amoledPitchBlack: return "AMOLED Black"
        case .frostedTranslucentGlass: return "Frosted Glass"
        case .midnightCyberpunkNeon: return "Cyberpunk"
        case .warmStudioAmber: return "Studio Amber"
        case .minimalistLightSilver: return "Clean Silver"
        case .customGradient: return "Custom"
        }
    }

    public var accentPrimary: Color {
        switch self {
        case .amoledPitchBlack: return Color(red: 1.0, green: 0.231, blue: 0.0)
        case .frostedTranslucentGlass: return Color(red: 0.22, green: 0.83, blue: 1.0)
        case .midnightCyberpunkNeon: return Color(red: 1.0, green: 0.18, blue: 0.58)
        case .warmStudioAmber: return Color(red: 1.0, green: 0.70, blue: 0.0)
        case .minimalistLightSilver: return Color(red: 0.0, green: 0.40, blue: 0.90)
        case .customGradient: return Color(red: 0.0, green: 0.90, blue: 1.0)
        }
    }

    public var accentSecondary: Color {
        switch self {
        case .amoledPitchBlack: return Color(red: 1.0, green: 0.38, blue: 0.16)
        case .frostedTranslucentGlass: return Color(red: 0.36, green: 0.90, blue: 0.69)
        case .midnightCyberpunkNeon: return Color(red: 0.0, green: 0.94, blue: 1.0)
        case .warmStudioAmber: return Color(red: 1.0, green: 0.43, blue: 0.25)
        case .minimalistLightSilver: return Color(red: 0.0, green: 0.60, blue: 0.41)
        case .customGradient: return Color(red: 0.0, green: 0.90, blue: 0.46)
        }
    }

    public var surfaceTint: Color {
        switch self {
        case .amoledPitchBlack: return Color(red: 0.059, green: 0.059, blue: 0.067).opacity(0.98)
        case .frostedTranslucentGlass: return Color(red: 0.07, green: 0.11, blue: 0.18).opacity(0.42)
        case .midnightCyberpunkNeon: return Color(red: 0.08, green: 0.04, blue: 0.16).opacity(0.86)
        case .warmStudioAmber: return Color(red: 0.10, green: 0.07, blue: 0.04).opacity(0.90)
        case .minimalistLightSilver: return Color(red: 0.95, green: 0.97, blue: 0.99).opacity(0.88)
        case .customGradient: return Color(red: 0.06, green: 0.09, blue: 0.15).opacity(0.88)
        }
    }

    public var isLight: Bool {
        self == .minimalistLightSilver
    }
}

public enum CallClarityMode: String, Codable, CaseIterable, Identifiable {
    case off = "OFF"
    case autoVoip = "AUTO_VOIP"
    case alwaysOn = "ALWAYS_ON"

    public var id: String { rawValue }

    public var label: String {
        switch self {
        case .off: return "Music Mode"
        case .autoVoip: return "Auto Call Clarity"
        case .alwaysOn: return "Voice Boost On"
        }
    }
}

public struct MenuBarBand: Codable, Hashable, Identifiable {
    public let index: Int
    public let frequencyHz: Double
    public var gainDb: Double
    public var qFactor: Double
    public var enabled: Bool

    public var id: Int { index }

    public init(index: Int, frequencyHz: Double, gainDb: Double = 0.0, qFactor: Double = MenuBarDspConstants.defaultQ, enabled: Bool = true) {
        self.index = index
        self.frequencyHz = frequencyHz
        self.gainDb = gainDb
        self.qFactor = qFactor
        self.enabled = enabled
    }
}

public struct MenuBarPreset: Codable, Hashable, Identifiable {
    public let id: String
    public var name: String
    public var subtitle: String
    public var category: String
    public var isBuiltIn: Bool
    public var bands: [MenuBarBand]
    public var preampDb: Double
    public var autoPreamp: Bool
    public var bassBoostPercent: Double
    public var virtualizerPercent: Double
    public var limiterEnabled: Bool
    public var stageMode: String
    public var highPassHz: Double? = nil
}

public struct MenuBarAutoEqProfile: Codable, Hashable, Identifiable {
    public let id: String
    public let brand: String
    public let model: String
    public let category: String
    public let preampDb: Double
    public let gains: [Double]

    public var displayName: String { "\(brand) \(model)" }
}

public struct MenuBarConfig: Codable, Hashable {
    public var dspEnabled: Bool = true
    public var activePresetId: String = "m4_air_speakers_master"
    public var isModifiedFromPreset: Bool = false
    public var bands: [MenuBarBand] = MenuBarConfig.flatBands()
    public var preampDb: Double = 0.0
    public var autoPreamp: Bool = true
    public var highPassHz: Double? = nil
    public var bassBoostPercent: Double = 10.0
    public var limiterEnabled: Bool = true
    public var callClarityMode: CallClarityMode = .autoVoip
    public var autoGenrePresetMode: Bool = false
    public var bluetoothAutoPresetEnabled: Bool = true
    public var bluetoothDevicePresets: [String: String] = [:]
    public var perAppPresetMap: [String: String] = [:]
    public var autoEqProfileId: String? = nil
    public var karaokeEnabled: Bool = false
    public var karaokeStrengthPercent: Double = 80.0
    public var volumeBoostPercent: Double = 100.0
    public var volumeBoostWarningAccepted: Bool = false
    public var idleAutoSuspendEnabled: Bool = true
    public var idleAutoSuspendMinutes: Int = 15
    public var orbit3dEnabled: Bool = false
    public var orbit3dSpeedHz: Double = 0.14
    public var orbit3dDepthPercent: Double = 80.0
    public var theme: MenuBarTheme = .amoledPitchBlack
    public var language: MenuBarLanguage = .english
    public var hasCompletedOnboarding: Bool = false
    public var customPresets: [MenuBarPreset] = []

    public static func flatBands() -> [MenuBarBand] {
        MenuBarDspConstants.isoFrequencies.enumerated().map { idx, hz in
            MenuBarBand(index: idx, frequencyHz: hz, gainDb: 0.0, qFactor: MenuBarDspConstants.defaultQ, enabled: true)
        }
    }

    public func effectivePreampDb() -> Double {
        if !autoPreamp { return preampDb }
        let autoEqGains = SharedPresets.findAutoEq(autoEqProfileId)?.gains ?? []
        let maxBandBoost = bands.enumerated().filter { $0.element.enabled }.map { index, band in
            band.gainDb + (index < autoEqGains.count ? autoEqGains[index] : 0.0)
        }.max() ?? 0.0
        let bassDb = (bassBoostPercent / 100.0) * 7.5
        let profileTrim = SharedPresets.findAutoEq(autoEqProfileId)?.preampDb ?? 0.0
        let headroom = -max(max(maxBandBoost, bassDb), 0.0)
        return max(-24.0, min(15.0, preampDb + profileTrim + headroom))
    }
}

public struct MenuBarEqProSharePayload: Codable {
    public var format: String = "equiliser_pro_preset"
    public var version: Int = 1
    public var exportedAtEpochMs: Int64
    public var preset: MenuBarPreset
}

public struct CrossPlatformBackupPayload: Codable {
    public var version: Int = 3
    public var exportedAtEpochMs: Int64
    public var activePresetId: String
    public var autoDeviceSwitch: Bool
    public var customPresets: [MenuBarPreset]
    public var bluetoothDevicePresets: [String: String]? = nil
    public var perAppPresetMap: [String: String]? = nil
}
