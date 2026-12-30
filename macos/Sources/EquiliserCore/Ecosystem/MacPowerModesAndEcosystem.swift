import CommonCrypto
import Compression
import CryptoKit
import Foundation
import Security

// MARK: - Daily Power Modes (Gaming FPS & Car / Road-Noise Mode)

public enum MacGamingFpsProfile: String, CaseIterable, Codable, Sendable {
    case bgmi = "BGMI"
    case codm = "CODM"
    case tacticalFps = "TACTICAL_FPS"

    public var displayName: String {
        switch self {
        case .bgmi: return "BGMI / PUBG"
        case .codm: return "CODM / Warzone"
        case .tacticalFps: return "Tactical FPS"
        }
    }
}

public struct MacGamingFpsState: Equatable, Codable, Sendable {
    public var enabled: Bool
    public var profile: MacGamingFpsProfile
    public var footstepBoostDb: Double
    public var gunshotLimiterEnabled: Bool
    public var gunshotThresholdDbfs: Double

    public init(
        enabled: Bool = false,
        profile: MacGamingFpsProfile = .bgmi,
        footstepBoostDb: Double = 4.2,
        gunshotLimiterEnabled: Bool = true,
        gunshotThresholdDbfs: Double = -5.5
    ) {
        self.enabled = enabled
        self.profile = profile
        self.footstepBoostDb = min(max(footstepBoostDb, 0.0), 6.5)
        self.gunshotLimiterEnabled = gunshotLimiterEnabled
        self.gunshotThresholdDbfs = min(max(gunshotThresholdDbfs, -12.0), -1.0)
    }
}

public enum MacCarRoadNoiseLevel: String, CaseIterable, Codable, Sendable {
    case city = "CITY"
    case highway = "HIGHWAY"
    case openCabin = "OPEN_CABIN"
    case metroTransit = "METRO_TRANSIT"

    public var displayName: String {
        switch self {
        case .city: return "City Traffic"
        case .highway: return "Highway Cruise"
        case .openCabin: return "Open Cabin"
        case .metroTransit: return "Metro / Train"
        }
    }
}

public struct MacCarModeState: Equatable, Codable, Sendable {
    public var enabled: Bool
    public var roadNoiseLevel: MacCarRoadNoiseLevel
    public var autoActivateOnCarBluetooth: Bool
    public var cabinPunchEnabled: Bool

    public init(
        enabled: Bool = false,
        roadNoiseLevel: MacCarRoadNoiseLevel = .highway,
        autoActivateOnCarBluetooth: Bool = true,
        cabinPunchEnabled: Bool = true
    ) {
        self.enabled = enabled
        self.roadNoiseLevel = roadNoiseLevel
        self.autoActivateOnCarBluetooth = autoActivateOnCarBluetooth
        self.cabinPunchEnabled = cabinPunchEnabled
    }
}

public struct MacBikeModeState: Equatable, Codable, Sendable {
    public var enabled: Bool
    public var windNoiseHpfHz: Double
    public var ambientAwarenessPassThrough: Bool
    public var helmetVocalBoostDb: Double

    public init(
        enabled: Bool = false,
        windNoiseHpfHz: Double = 110.0,
        ambientAwarenessPassThrough: Bool = true,
        helmetVocalBoostDb: Double = 2.8
    ) {
        self.enabled = enabled
        self.windNoiseHpfHz = min(max(windNoiseHpfHz, 75.0), 160.0)
        self.ambientAwarenessPassThrough = ambientAwarenessPassThrough
        self.helmetVocalBoostDb = min(max(helmetVocalBoostDb, 0.0), 5.0)
    }
}

public struct MacPowerModeModifier: Equatable, Sendable {
    public let bandOffsetsDb: [Double]
    public let highPassOverrideHz: Double?
    public let preampTrimDb: Double
    public let gunshotLimiterActive: Bool
    public let limiterThresholdDbfs: Double
    public let limiterAttackMs: Double
    public let limiterReleaseMs: Double
    public let statusTag: String?

    public init(
        bandOffsetsDb: [Double] = Array(repeating: 0.0, count: 10),
        highPassOverrideHz: Double? = nil,
        preampTrimDb: Double = 0.0,
        gunshotLimiterActive: Bool = false,
        limiterThresholdDbfs: Double = -3.0,
        limiterAttackMs: Double = 5.0,
        limiterReleaseMs: Double = 120.0,
        statusTag: String? = nil
    ) {
        self.bandOffsetsDb = bandOffsetsDb.count == 10 ? bandOffsetsDb : Array(repeating: 0.0, count: 10)
        self.highPassOverrideHz = highPassOverrideHz
        self.preampTrimDb = preampTrimDb
        self.gunshotLimiterActive = gunshotLimiterActive
        self.limiterThresholdDbfs = limiterThresholdDbfs
        self.limiterAttackMs = limiterAttackMs
        self.limiterReleaseMs = limiterReleaseMs
        self.statusTag = statusTag
    }
}

public enum MacDailyPowerModesEngine {
    private static let carKeywords = [
        "car", "carplay", "android auto", "sync", "uconnect", "myford",
        "handsfreelink", "honda", "toyota", "hyundai", "kia", "suzuki",
        "maruti", "tata", "mahindra", "bmw", "audi", "mercedes", "volkswagen",
        "tesla", "kenwood", "pioneer", "alpine", "jvc", "head unit", "carkit"
    ]
    private static let earbudKeywords = [
        "airpods", "buds", "ear", "wh-1000", "wf-1000", "qc", "momentum",
        "headphone", "headset", "iem", "neckband", "earphone"
    ]

    public static func isCarBluetoothName(_ deviceName: String?) -> Bool {
        guard let raw = deviceName?.trimmingCharacters(in: .whitespacesAndNewlines), !raw.isEmpty else {
            return false
        }
        let lower = raw.lowercased()
        if earbudKeywords.contains(where: { lower.contains($0) }) {
            return false
        }
        return carKeywords.contains(where: { lower.contains($0) })
    }

    public static func computeModifier(
        gaming: MacGamingFpsState,
        car: MacCarModeState,
        bike: MacBikeModeState = MacBikeModeState()
    ) -> MacPowerModeModifier {
        var offsets = Array(repeating: 0.0, count: 10)
        var hpfOverride: Double? = nil
        var preampTrim = 0.0
        var gunshotActive = false
        var threshold = -3.0
        var attack = 5.0
        var release = 120.0
        var tags: [String] = []

        if gaming.enabled {
            let scale = min(max(gaming.footstepBoostDb, 0.0), 6.5) / 4.2
            let base: [Double]
            switch gaming.profile {
            case .bgmi:
                base = [-3.2, -2.0, -1.2, -0.5, 0.6, 1.4, 3.8, 4.4, 1.8, 0.4]
            case .codm:
                base = [-2.8, -1.6, -0.8, -0.4, 0.4, 1.8, 4.0, 4.6, 2.2, 0.8]
            case .tacticalFps:
                base = [-3.8, -2.4, -1.4, -0.6, 0.5, 1.5, 3.6, 4.2, 1.4, 0.0]
            }
            for i in 0..<10 {
                offsets[i] += base[i] * scale
            }
            hpfOverride = 65.0
            preampTrim -= 1.2
            if gaming.gunshotLimiterEnabled {
                gunshotActive = true
                threshold = min(max(gaming.gunshotThresholdDbfs, -12.0), -1.0)
                attack = 0.4
                release = 45.0
            }
            tags.append("FPS:\(gaming.profile.rawValue)")
        }

        if car.enabled {
            let roadScale: Double
            switch car.roadNoiseLevel {
            case .city: roadScale = 0.72
            case .highway: roadScale = 1.0
            case .openCabin: roadScale = 1.28
            case .metroTransit: roadScale = 1.18
            }
            let punch = car.cabinPunchEnabled ? 1.0 : 0.35
            let curve: [Double] = [
                -2.6 * roadScale,
                2.8 * punch * roadScale,
                2.0 * punch * roadScale,
                -1.8 * roadScale,
                0.5 * roadScale,
                2.2 * roadScale,
                3.4 * roadScale,
                3.0 * roadScale,
                1.8 * roadScale,
                0.8 * roadScale
            ]
            for i in 0..<10 {
                offsets[i] += curve[i]
            }
            let carHpf: Double
            switch car.roadNoiseLevel {
            case .city: carHpf = 42.0
            case .highway: carHpf = 52.0
            case .openCabin: carHpf = 60.0
            case .metroTransit: carHpf = 78.0
            }
            hpfOverride = max(hpfOverride ?? 0.0, carHpf)
            preampTrim -= 0.8
            tags.append("CAR:\(car.roadNoiseLevel.rawValue)")
        }

        if bike.enabled {
            let vocalScale = min(max(bike.helmetVocalBoostDb, 0.0), 5.0) / 2.8
            let awarenessLift = bike.ambientAwarenessPassThrough ? 1.0 : 0.35
            let bikeCurve: [Double] = [
                -4.8,
                -3.6,
                -1.8,
                -0.6,
                0.6 * vocalScale,
                2.2 * vocalScale,
                3.2 * vocalScale,
                2.4 * awarenessLift,
                1.4 * awarenessLift,
                0.6 * awarenessLift
            ]
            for i in 0..<10 {
                offsets[i] += bikeCurve[i]
            }
            let windHpf = min(max(bike.windNoiseHpfHz, 75.0), 160.0)
            hpfOverride = max(hpfOverride ?? 0.0, windHpf)
            preampTrim -= 0.9
            tags.append("BIKE:\(Int(windHpf))Hz")
        }

        for i in 0..<10 {
            offsets[i] = min(max(offsets[i], -6.5), 6.5)
        }
        return MacPowerModeModifier(
            bandOffsetsDb: offsets,
            highPassOverrideHz: hpfOverride,
            preampTrimDb: max(preampTrim, -4.0),
            gunshotLimiterActive: gunshotActive,
            limiterThresholdDbfs: threshold,
            limiterAttackMs: attack,
            limiterReleaseMs: release,
            statusTag: tags.isEmpty ? nil : tags.joined(separator: " • ")
        )
    }

    public static func computeGunshotSuppressionDb(
        inputPeakDbfs: Double,
        thresholdDbfs: Double,
        ratio: Double = 14.0
    ) -> Double {
        guard inputPeakDbfs > thresholdDbfs else { return 0.0 }
        let over = inputPeakDbfs - thresholdDbfs
        return -(over * (1.0 - 1.0 / max(ratio, 1.0)))
    }
}

// MARK: - Ambient Focus / Sleep Procedural Sound Mixer (Lock-Free Synthesis)

public struct MacAmbientMixerState: Equatable, Codable, Sendable {
    public var enabled: Bool
    public var masterLevel: Double
    public var rainLevel: Double
    public var brownNoiseLevel: Double
    public var vinylCrackleLevel: Double
    public var syncWithSleepTimer: Bool

    public init(
        enabled: Bool = false,
        masterLevel: Double = 0.30,
        rainLevel: Double = 0.55,
        brownNoiseLevel: Double = 0.35,
        vinylCrackleLevel: Double = 0.15,
        syncWithSleepTimer: Bool = true
    ) {
        self.enabled = enabled
        self.masterLevel = min(max(masterLevel, 0.0), 1.0)
        self.rainLevel = min(max(rainLevel, 0.0), 1.0)
        self.brownNoiseLevel = min(max(brownNoiseLevel, 0.0), 1.0)
        self.vinylCrackleLevel = min(max(vinylCrackleLevel, 0.0), 1.0)
        self.syncWithSleepTimer = syncWithSleepTimer
    }
}

public struct MacAmbientSynthState: Sendable {
    public var rngL: UInt32 = 0x12345678
    public var rngR: UInt32 = 0x87654321
    public var brownL: Float = 0.0
    public var brownR: Float = 0.0
    public var rainLpL: Float = 0.0
    public var rainLpR: Float = 0.0
    public var rainHpL: Float = 0.0
    public var rainHpR: Float = 0.0
    public var prevL: Float = 0.0
    public var prevR: Float = 0.0
    public var crackleEnvL: Float = 0.0
    public var crackleEnvR: Float = 0.0

    public init() {}

    @inline(__always)
    private static func nextWhite(_ state: inout UInt32) -> Float {
        var x = state
        x ^= x << 13
        x ^= x >> 17
        x ^= x << 5
        state = x
        return (Float(Int32(bitPattern: x)) / 2147483648.0)
    }

    /// Real-time safe stereo synthesis with zero heap allocations and zero locks.
    public mutating func synthesizeStereo(
        left: UnsafeMutableBufferPointer<Float>,
        right: UnsafeMutableBufferPointer<Float>,
        frameCount: Int,
        config: MacAmbientMixerState,
        fadeMultiplier: Float = 1.0
    ) {
        let count = min(frameCount, min(left.count, right.count))
        let master = Float(config.masterLevel) * min(max(fadeMultiplier, 0.0), 1.0) * 0.24
        if !config.enabled || master <= 0.0001 {
            for i in 0..<count {
                left[i] = 0.0
                right[i] = 0.0
            }
            return
        }
        let rainGain = Float(config.rainLevel) * 0.55
        let brownGain = Float(config.brownNoiseLevel) * 0.85
        let vinylGain = Float(config.vinylCrackleLevel) * 0.65

        for i in 0..<count {
            let wL = Self.nextWhite(&rngL)
            let wR = Self.nextWhite(&rngR)

            brownL = min(max(brownL * 0.992 + wL * 0.035, -1.0), 1.0)
            brownR = min(max(brownR * 0.992 + wR * 0.035, -1.0), 1.0)

            rainLpL += 0.22 * (wL - rainLpL)
            rainLpR += 0.22 * (wR - rainLpR)
            rainHpL = 0.96 * (rainHpL + rainLpL - prevL)
            rainHpR = 0.96 * (rainHpR + rainLpR - prevR)
            prevL = rainLpL
            prevR = rainLpR

            if abs(wL) > 0.9985 { crackleEnvL = 0.9 }
            if abs(wR) > 0.9985 { crackleEnvR = 0.9 }
            let popL = crackleEnvL * (wL >= 0 ? 1.0 : -1.0)
            let popR = crackleEnvR * (wR >= 0 ? 1.0 : -1.0)
            crackleEnvL *= 0.72
            crackleEnvR *= 0.72

            let sampleL = (rainHpL * rainGain + brownL * brownGain + popL * vinylGain) * master
            let sampleR = (rainHpR * rainGain + brownR * brownGain + popR * vinylGain) * master
            left[i] = min(max(sampleL, -0.95), 0.95)
            right[i] = min(max(sampleR, -0.95), 0.95)
        }
    }
}

// MARK: - Safe Listening & Ear Health Tracker (WHO / NIOSH 85 dB(A) 8h)

public enum MacEarHealthRiskLevel: String, Codable, Sendable {
    case safe = "SAFE"
    case moderate = "MODERATE"
    case fatigueWarning = "FATIGUE_WARNING"
    case limitExceeded = "LIMIT_EXCEEDED"
}

public enum MacEarHealthMath {
    public static func estimateSplDbA(
        volumeFraction: Double,
        volumeBoostDb: Double,
        preampDb: Double,
        isHeadphones: Bool
    ) -> Double {
        let baseRef = isHeadphones ? 96.0 : 86.0
        let v = min(max(volumeFraction, 0.0), 1.0)
        if v <= 0.01 { return 35.0 }
        let attenDb = 40.0 * log10(v)
        let extra = max(0.0, volumeBoostDb) + max(0.0, preampDb) * 0.5
        return min(max(baseRef + attenDb + extra, 35.0), 118.0)
    }

    public static func computeDoseIncrementPercent(splDbA: Double, deltaSeconds: Double) -> Double {
        guard splDbA >= 75.0, deltaSeconds > 0 else { return 0.0 }
        let allowedSeconds = 28800.0 * pow(2.0, (85.0 - splDbA) / 3.0)
        guard allowedSeconds > 1.0 else { return 100.0 }
        return (deltaSeconds / allowedSeconds) * 100.0
    }

    public static func classifyRisk(dailyDosePercent: Double, estimatedSplDbA: Double) -> MacEarHealthRiskLevel {
        if dailyDosePercent >= 100.0 || estimatedSplDbA >= 98.0 { return .limitExceeded }
        if dailyDosePercent >= 75.0 || estimatedSplDbA >= 90.0 { return .fatigueWarning }
        if dailyDosePercent >= 40.0 || estimatedSplDbA >= 84.0 { return .moderate }
        return .safe
    }

    public static func enforceSafetyLock(
        requestedBoostDb: Double,
        lockEnabled: Bool,
        maxAllowedBoostDb: Double
    ) -> Double {
        let clamped = min(max(requestedBoostDb, 0.0), 10.0)
        guard lockEnabled else { return clamped }
        return min(clamped, min(max(maxAllowedBoostDb, 0.0), 10.0))
    }
}

// MARK: - Zero-Cloud LAN Studio Remote Protocol (RFC 6455 + HMAC-SHA256)

public struct MacLanMessage: Codable, Equatable, Sendable {
    public var type: String
    public var deviceName: String?
    public var platform: String?
    public var nonce: String?
    public var authProof: String?
    public var bandIndex: Int?
    public var gainDb: Double?
    public var presetId: String?
    public var percent: Double?
    public var preampDb: Double?
    public var boostDb: Double?
    public var enabled: Bool?
    public var bandsDb: [Double]?
    public var spectrum: [Double]?
    public var backupJson: String?
    public var error: String?

    public init(
        type: String,
        deviceName: String? = nil,
        platform: String? = nil,
        nonce: String? = nil,
        authProof: String? = nil,
        bandIndex: Int? = nil,
        gainDb: Double? = nil,
        presetId: String? = nil,
        percent: Double? = nil,
        preampDb: Double? = nil,
        boostDb: Double? = nil,
        enabled: Bool? = nil,
        bandsDb: [Double]? = nil,
        spectrum: [Double]? = nil,
        backupJson: String? = nil,
        error: String? = nil
    ) {
        self.type = type
        self.deviceName = deviceName
        self.platform = platform
        self.nonce = nonce
        self.authProof = authProof
        self.bandIndex = bandIndex
        self.gainDb = gainDb
        self.presetId = presetId
        self.percent = percent
        self.preampDb = preampDb
        self.boostDb = boostDb
        self.enabled = enabled
        self.bandsDb = bandsDb
        self.spectrum = spectrum
        self.backupJson = backupJson
        self.error = error
    }
}

public enum MacLanStudioProtocol {
    public static let mdnsServiceType = "_equiliserpro._tcp."
    public static let defaultPort: UInt16 = 47891
    private static let wsMagicGuid = "258EAFA5-E914-47DA-95CA-C5AB0DC85B11"

    public static func generateSixDigitPin() -> String {
        let value = Int.random(in: 100_000...999_999)
        return String(format: "%06d", value)
    }

    public static func computeWebSocketAcceptKey(_ clientKey: String) -> String {
        let combined = Data((clientKey.trimmingCharacters(in: .whitespacesAndNewlines) + wsMagicGuid).utf8)
        let digest = Insecure.SHA1.hash(data: combined)
        return Data(digest).base64EncodedString()
    }

    public static func computeAuthProof(pin: String, nonce: String) -> String {
        let key = SymmetricKey(data: Data(pin.utf8))
        let mac = HMAC<SHA256>.authenticationCode(for: Data(nonce.utf8), using: key)
        return mac.map { String(format: "%02x", $0) }.joined()
    }

    public static func verifyAuthProof(pin: String, nonce: String, candidateHex: String?) -> Bool {
        guard let candidate = candidateHex?.lowercased(), !pin.isEmpty, !nonce.isEmpty else {
            return false
        }
        let expected = computeAuthProof(pin: pin, nonce: nonce)
        guard expected.count == candidate.count else { return false }
        var diff: UInt8 = 0
        for (a, b) in zip(expected.utf8, candidate.utf8) {
            diff |= (a ^ b)
        }
        return diff == 0
    }

    public static func isLocalLanHost(_ host: String) -> Bool {
        let h = host.trimmingCharacters(in: .whitespacesAndNewlines).lowercased()
        if h == "localhost" || h == "127.0.0.1" || h == "::1" || h.hasSuffix(".local") {
            return true
        }
        let parts = h.split(separator: ".").compactMap { Int($0) }
        guard parts.count == 4, parts.allSatisfy({ $0 >= 0 && $0 <= 255 }) else { return false }
        if parts[0] == 10 || parts[0] == 127 { return true }
        if parts[0] == 192 && parts[1] == 168 { return true }
        if parts[0] == 169 && parts[1] == 254 { return true }
        if parts[0] == 172 && (16...31).contains(parts[1]) { return true }
        return false
    }
}

// MARK: - QR Code Preset Sharing (.eqpro v2 EQQR2)

public struct MacQrPresetPayload: Codable, Equatable, Sendable {
    public var v: Int
    public var n: String
    public var s: String
    public var g: [Int]
    public var p: Int
    public var b: Int
    public var r: Int
    public var a: String?

    public init(
        v: Int = 2,
        n: String,
        s: String = "",
        g: [Int],
        p: Int = 0,
        b: Int = 0,
        r: Int = 0,
        a: String? = nil
    ) {
        self.v = v
        self.n = n
        self.s = s
        self.g = g
        self.p = p
        self.b = b
        self.r = r
        self.a = a
    }
}

public enum MacQrEqProCodec {
    public static let prefix = "EQQR2:"

    public static func crc32(_ data: Data) -> UInt32 {
        var crc: UInt32 = 0xFFFFFFFF
        for byte in data {
            crc ^= UInt32(byte)
            for _ in 0..<8 {
                let mask = UInt32(bitPattern: -Int32(crc & 1))
                crc = (crc >> 1) ^ (0xEDB88320 & mask)
            }
        }
        return ~crc
    }

    public static func encodePresetToQrString(
        name: String,
        subtitle: String = "",
        gainsDb: [Double],
        preampDb: Double = 0.0,
        bassBoostPercent: Double = 0.0,
        virtualizerPercent: Double = 0.0,
        autoEqProfileId: String? = nil
    ) throws -> String {
        let clampedGains = (0..<10).map { idx -> Int in
            let db = idx < gainsDb.count ? min(max(gainsDb[idx], -15.0), 15.0) : 0.0
            return Int((db * 10.0).rounded())
        }
        let payload = MacQrPresetPayload(
            v: 2,
            n: String(name.prefix(48)),
            s: String(subtitle.prefix(64)),
            g: clampedGains,
            p: Int((min(max(preampDb, -15.0), 15.0) * 10.0).rounded()),
            b: Int(min(max(bassBoostPercent, 0.0), 100.0).rounded()),
            r: Int(min(max(virtualizerPercent, 0.0), 100.0).rounded()),
            a: autoEqProfileId
        )
        let jsonData = try JSONEncoder().encode(payload)
        let compressed = try rawDeflate(jsonData)
        let b64 = compressed.base64EncodedString()
            .replacingOccurrences(of: "+", with: "-")
            .replacingOccurrences(of: "/", with: "_")
            .replacingOccurrences(of: "=", with: "")
        let crcHex = String(format: "%08x", crc32(compressed))
        return "\(prefix)\(b64).\(crcHex)"
    }

    public static func decodeQrString(_ raw: String) throws -> MacQrPresetPayload {
        let trimmed = raw.trimmingCharacters(in: .whitespacesAndNewlines)
        guard trimmed.hasPrefix(prefix) else {
            throw NSError(domain: "MacQrEqProCodec", code: 1, userInfo: [NSLocalizedDescriptionKey: "Missing EQQR2 prefix"])
        }
        let body = String(trimmed.dropFirst(prefix.count))
        let parts = body.split(separator: ".", maxSplits: 1)
        guard parts.count == 2 else {
            throw NSError(domain: "MacQrEqProCodec", code: 2, userInfo: [NSLocalizedDescriptionKey: "Missing CRC32 suffix"])
        }
        var b64 = String(parts[0])
            .replacingOccurrences(of: "-", with: "+")
            .replacingOccurrences(of: "_", with: "/")
        while b64.count % 4 != 0 { b64.append("=") }
        guard let compressed = Data(base64Encoded: b64) else {
            throw NSError(domain: "MacQrEqProCodec", code: 3, userInfo: [NSLocalizedDescriptionKey: "Invalid base64url payload"])
        }
        let expectedCrc = String(format: "%08x", crc32(compressed))
        guard expectedCrc == String(parts[1]).lowercased() else {
            throw NSError(domain: "MacQrEqProCodec", code: 4, userInfo: [NSLocalizedDescriptionKey: "QR checksum mismatch"])
        }
        let jsonData = try rawInflate(compressed)
        return try JSONDecoder().decode(MacQrPresetPayload.self, from: jsonData)
    }

    private static func rawDeflate(_ data: Data) throws -> Data {
        let dstCap = max(data.count + 64, 128)
        var dst = Data(count: dstCap)
        let written = dst.withUnsafeMutableBytes { dstPtr in
            data.withUnsafeBytes { srcPtr in
                compression_encode_buffer(
                    dstPtr.bindMemory(to: UInt8.self).baseAddress!,
                    dstCap,
                    srcPtr.bindMemory(to: UInt8.self).baseAddress!,
                    data.count,
                    nil,
                    COMPRESSION_ZLIB
                )
            }
        }
        guard written > 0 else {
            throw NSError(domain: "MacQrEqProCodec", code: 5, userInfo: [NSLocalizedDescriptionKey: "Deflate failed"])
        }
        return dst.prefix(written)
    }

    private static func rawInflate(_ data: Data) throws -> Data {
        let dstCap = 16_384
        var dst = Data(count: dstCap)
        let written = dst.withUnsafeMutableBytes { dstPtr in
            data.withUnsafeBytes { srcPtr in
                compression_decode_buffer(
                    dstPtr.bindMemory(to: UInt8.self).baseAddress!,
                    dstCap,
                    srcPtr.bindMemory(to: UInt8.self).baseAddress!,
                    data.count,
                    nil,
                    COMPRESSION_ZLIB
                )
            }
        }
        guard written > 0 else {
            throw NSError(domain: "MacQrEqProCodec", code: 6, userInfo: [NSLocalizedDescriptionKey: "Inflate failed"])
        }
        return dst.prefix(written)
    }
}

// MARK: - Dual-Device Silent Watch Party Protocol

public struct MacWatchPartyClockSync: Equatable, Sendable {
    public let offsetUs: Int64
    public let rttUs: Int64

    public init(offsetUs: Int64, rttUs: Int64) {
        self.offsetUs = offsetUs
        self.rttUs = rttUs
    }
}

public enum MacWatchPartyProtocol {
    public static let defaultUdpPort: UInt16 = 47892
    public static let magic: [UInt8] = [0x45, 0x51, 0x57, 0x50] // EQWP

    public static func computeClockSync(t1: Int64, t2: Int64, t3: Int64, t4: Int64) -> MacWatchPartyClockSync {
        let rtt = max(0, (t4 - t1) - (t3 - t2))
        let offset = ((t2 - t1) + (t3 - t4)) / 2
        return MacWatchPartyClockSync(offsetUs: offset, rttUs: rtt)
    }
}

// MARK: - Encrypted Cross-Platform Cloud Sync (PBKDF2-HMAC-SHA256 + AES-256-GCM)

public struct MacEncryptedCloudEnvelope: Codable, Equatable, Sendable {
    public var schema: String
    public var kdf: String
    public var iterations: Int
    public var saltB64: String
    public var ivB64: String
    public var cipherB64: String
    public var updatedAtEpochMs: Int64
    public var platform: String
    public var deviceName: String

    public init(
        schema: String = MacEncryptedCloudCrypto.schema,
        kdf: String = "PBKDF2-HMAC-SHA256",
        iterations: Int = MacEncryptedCloudCrypto.pbkdf2Iterations,
        saltB64: String,
        ivB64: String,
        cipherB64: String,
        updatedAtEpochMs: Int64,
        platform: String = "macos",
        deviceName: String = "Mac"
    ) {
        self.schema = schema
        self.kdf = kdf
        self.iterations = iterations
        self.saltB64 = saltB64
        self.ivB64 = ivB64
        self.cipherB64 = cipherB64
        self.updatedAtEpochMs = updatedAtEpochMs
        self.platform = platform
        self.deviceName = deviceName
    }
}

public enum MacEncryptedCloudCrypto {
    public static let schema = "EQSYNC2"
    public static let pbkdf2Iterations = 120_000

    public static func encryptToEnvelopeJson(
        plaintext: String,
        passphrase: String,
        deviceName: String = "Mac"
    ) throws -> String {
        guard passphrase.count >= 6 else {
            throw NSError(domain: "MacEncryptedCloudCrypto", code: 1, userInfo: [NSLocalizedDescriptionKey: "Passphrase must be at least 6 characters"])
        }
        var salt = Data(count: 16)
        let randStatus = salt.withUnsafeMutableBytes { ptr -> OSStatus in
            guard let base = ptr.baseAddress else { return errSecParam }
            return SecRandomCopyBytes(kSecRandomDefault, 16, base)
        }
        guard randStatus == errSecSuccess else {
            throw NSError(domain: "MacEncryptedCloudCrypto", code: 4, userInfo: [NSLocalizedDescriptionKey: "CSPRNG salt generation failed"])
        }
        let keyData = try derivePbkdf2Key(passphrase: passphrase, salt: salt, iterations: pbkdf2Iterations)
        let key = SymmetricKey(data: keyData)
        let nonce = AES.GCM.Nonce()
        let sealed = try AES.GCM.seal(Data(plaintext.utf8), using: key, nonce: nonce)
        var combinedCipherAndTag = Data()
        combinedCipherAndTag.append(sealed.ciphertext)
        combinedCipherAndTag.append(sealed.tag)

        let env = MacEncryptedCloudEnvelope(
            schema: schema,
            kdf: "PBKDF2-HMAC-SHA256",
            iterations: pbkdf2Iterations,
            saltB64: salt.base64EncodedString(),
            ivB64: Data(nonce).base64EncodedString(),
            cipherB64: combinedCipherAndTag.base64EncodedString(),
            updatedAtEpochMs: Int64(Date().timeIntervalSince1970 * 1000.0),
            platform: "macos",
            deviceName: deviceName
        )
        let encoded = try JSONEncoder().encode(env)
        return String(decoding: encoded, as: UTF8.self)
    }

    public static func decryptEnvelopeJson(_ envelopeJson: String, passphrase: String) throws -> String {
        let env = try JSONDecoder().decode(MacEncryptedCloudEnvelope.self, from: Data(envelopeJson.utf8))
        guard env.schema == schema,
              env.iterations >= 10_000,
              env.iterations <= 1_000_000,
              let salt = Data(base64Encoded: env.saltB64),
              let iv = Data(base64Encoded: env.ivB64),
              let cipherAndTag = Data(base64Encoded: env.cipherB64),
              cipherAndTag.count >= 16 else {
            throw NSError(domain: "MacEncryptedCloudCrypto", code: 2, userInfo: [NSLocalizedDescriptionKey: "Invalid EQSYNC2 envelope"])
        }
        let keyData = try derivePbkdf2Key(passphrase: passphrase, salt: salt, iterations: env.iterations)
        let key = SymmetricKey(data: keyData)
        let ciphertext = cipherAndTag.prefix(cipherAndTag.count - 16)
        let tag = cipherAndTag.suffix(16)
        let box = try AES.GCM.SealedBox(nonce: AES.GCM.Nonce(data: iv), ciphertext: ciphertext, tag: tag)
        let plainData = try AES.GCM.open(box, using: key)
        return String(decoding: plainData, as: UTF8.self)
    }

    public static func validateSecureHttpsEndpoint(_ urlString: String) -> Bool {
        guard let url = URL(string: urlString.trimmingCharacters(in: .whitespacesAndNewlines)),
              url.scheme?.lowercased() == "https",
              let host = url.host?.lowercased(),
              !host.isEmpty else {
            return false
        }
        return !MacLanStudioProtocol.isLocalLanHost(host)
    }

    private static func derivePbkdf2Key(passphrase: String, salt: Data, iterations: Int) throws -> Data {
        var derived = Data(count: 32)
        let passData = Data(passphrase.utf8)
        let status: Int32 = derived.withUnsafeMutableBytes { derivedBytes in
            salt.withUnsafeBytes { saltBytes in
                passData.withUnsafeBytes { passBytes in
                    CCKeyDerivationPBKDF(
                        CCPBKDFAlgorithm(kCCPBKDF2),
                        passBytes.bindMemory(to: Int8.self).baseAddress,
                        passData.count,
                        saltBytes.bindMemory(to: UInt8.self).baseAddress,
                        salt.count,
                        CCPseudoRandomAlgorithm(kCCPRFHmacAlgSHA256),
                        UInt32(max(iterations, 10_000)),
                        derivedBytes.bindMemory(to: UInt8.self).baseAddress,
                        32
                    )
                }
            }
        }
        guard status == kCCSuccess else {
            throw NSError(domain: "MacEncryptedCloudCrypto", code: 3, userInfo: [NSLocalizedDescriptionKey: "PBKDF2 derivation failed"])
        }
        return derived
    }
}
