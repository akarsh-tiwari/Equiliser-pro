import Combine
import CoreAudio
import Foundation
#if canImport(CoreMotion)
import CoreMotion
#endif

// MARK: - 5. AirPods CoreMotion Head-Tracked Spatial Audio (SOFA HRTF + BS2B Crossfeed)

public struct MacHeadTrackingPose: Equatable, Sendable {
    public var enabled: Bool
    public var airPodsMotionAvailable: Bool
    public var bs2bCrossfeedEnabled: Bool
    public var yawDeg: Double
    public var pitchDeg: Double
    public var rollDeg: Double
    public var sourceLabel: String

    public init(
        enabled: Bool = false,
        airPodsMotionAvailable: Bool = false,
        bs2bCrossfeedEnabled: Bool = false,
        yawDeg: Double = 0.0,
        pitchDeg: Double = 0.0,
        rollDeg: Double = 0.0,
        sourceLabel: String = "CoreMotion Idle"
    ) {
        self.enabled = enabled
        self.airPodsMotionAvailable = airPodsMotionAvailable
        self.bs2bCrossfeedEnabled = bs2bCrossfeedEnabled
        self.yawDeg = yawDeg
        self.pitchDeg = pitchDeg
        self.rollDeg = rollDeg
        self.sourceLabel = sourceLabel
    }
}

@MainActor
public final class MacHeadTrackingController: ObservableObject {
    @Published public private(set) var pose: MacHeadTrackingPose = MacHeadTrackingPose()
    public var onPoseChanged: ((MacHeadTrackingPose) -> Void)?

    private var refYawRad: Double = 0.0
    private var refPitchRad: Double = 0.0
    private var refRollRad: Double = 0.0
    private var lastRawYawRad: Double = 0.0
    private var lastRawPitchRad: Double = 0.0
    private var lastRawRollRad: Double = 0.0

    #if canImport(CoreMotion)
    private var headphoneMotionManager: AnyObject?
    #endif

    public init() {
        #if canImport(CoreMotion)
        if #available(macOS 14.0, *) {
            let mgr = CMHeadphoneMotionManager()
            self.headphoneMotionManager = mgr
            self.pose.airPodsMotionAvailable = mgr.isDeviceMotionAvailable
        }
        #endif
    }

    public func setHeadTrackingEnabled(_ enabled: Bool) {
        pose.enabled = enabled
        #if canImport(CoreMotion)
        if #available(macOS 14.0, *), let mgr = headphoneMotionManager as? CMHeadphoneMotionManager {
            pose.airPodsMotionAvailable = mgr.isDeviceMotionAvailable
            if enabled && mgr.isDeviceMotionAvailable {
                pose.sourceLabel = "AirPods CoreMotion IMU"
                mgr.startDeviceMotionUpdates(to: .main) { [weak self] motion, _ in
                    guard let att = motion?.attitude else { return }
                    let yaw = att.yaw
                    let pitch = att.pitch
                    let roll = att.roll
                    Task { @MainActor [weak self] in
                        self?.updateRawAttitude(yawRad: yaw, pitchRad: pitch, rollRad: roll)
                    }
                }
            } else {
                mgr.stopDeviceMotionUpdates()
                pose.sourceLabel = enabled ? "SOFA HRTF Static" : "CoreMotion Idle"
            }
        }
        #else
        pose.sourceLabel = enabled ? "SOFA HRTF Static" : "CoreMotion Idle"
        #endif
        onPoseChanged?(pose)
    }

    public func setBs2bCrossfeedEnabled(_ enabled: Bool) {
        pose.bs2bCrossfeedEnabled = enabled
        onPoseChanged?(pose)
    }

    public func recenter() {
        refYawRad = lastRawYawRad
        refPitchRad = lastRawPitchRad
        refRollRad = lastRawRollRad
        pose.yawDeg = 0.0
        pose.pitchDeg = 0.0
        pose.rollDeg = 0.0
        onPoseChanged?(pose)
    }

    public func updateRawAttitude(yawRad: Double, pitchRad: Double, rollRad: Double) {
        lastRawYawRad = yawRad
        lastRawPitchRad = pitchRad
        lastRawRollRad = rollRad
        pose.yawDeg = min(max((yawRad - refYawRad) * 180.0 / Double.pi, -90.0), 90.0)
        pose.pitchDeg = min(max((pitchRad - refPitchRad) * 180.0 / Double.pi, -60.0), 60.0)
        pose.rollDeg = min(max((rollRad - refRollRad) * 180.0 / Double.pi, -45.0), 45.0)
        onPoseChanged?(pose)
    }

    public nonisolated static func computeHrtfChannelOffsetsDb(
        freqHz: Double,
        azimuthDeg: Double,
        elevationDeg: Double,
        headTrackingEnabled: Bool,
        bs2bCrossfeedEnabled: Bool
    ) -> (leftDb: Double, rightDb: Double) {
        var left = 0.0
        var right = 0.0
        let f = max(20.0, freqHz)

        if headTrackingEnabled {
            let azRad = min(max(azimuthDeg, -90.0), 90.0) * Double.pi / 180.0
            let shadowWeight = 1.0 / (1.0 + pow(700.0 / f, 1.8))
            let ildHalfDb = sin(azRad) * 3.6 * shadowWeight
            left -= ildHalfDb
            right += ildHalfDb

            let elFactor = min(max(elevationDeg / 60.0, -1.0), 1.0)
            let pinnaWindow = exp(-pow((log2(f / 6500.0)) / 0.85, 2.0))
            let pinnaDb = elFactor * 2.2 * pinnaWindow
            left += pinnaDb
            right += pinnaDb
        }

        if bs2bCrossfeedEnabled {
            let lowWeight = 1.0 / (1.0 + pow(f / 700.0, 2.0))
            let bs2bWarmth = 1.4 * lowWeight
            let hfRelax = -0.7 * (1.0 - lowWeight)
            left += bs2bWarmth + hfRelax
            right += bs2bWarmth + hfRelax
        }

        return (min(max(left, -6.0), 6.0), min(max(right, -6.0), 6.0))
    }
}

// MARK: - 6. Bluetooth Codec & Direct USB-C DAC Hardware Sample-Rate Lock (CoreAudio)

public enum MacBluetoothCodecKind: String, CaseIterable, Sendable {
    case ldac990 = "LDAC 990 kbps"
    case aptxLossless = "aptX Lossless"
    case aptxAdaptive = "aptX Adaptive"
    case aac = "AAC 256 kbps"
    case sbc = "SBC 328 kbps"
    case none = "Wired / Direct"
}

public enum MacSampleRateLockMode: String, CaseIterable, Identifiable, Sendable {
    case auto = "AUTO"
    case sr48k = "48 kHz"
    case sr96k = "96 kHz"
    case sr192k = "192 kHz"

    public var id: String { rawValue }

    public var targetSampleRateHz: Double? {
        switch self {
        case .auto: return nil
        case .sr48k: return 48000.0
        case .sr96k: return 96000.0
        case .sr192k: return 192000.0
        }
    }
}

public struct MacUsbDacProfile: Equatable, Sendable {
    public let brand: String
    public let model: String
    public let maxSampleRateHz: Double
    public let supportsHogMode: Bool
    public let recommendedPresetId: String

    public init(
        brand: String,
        model: String,
        maxSampleRateHz: Double,
        supportsHogMode: Bool,
        recommendedPresetId: String
    ) {
        self.brand = brand
        self.model = model
        self.maxSampleRateHz = maxSampleRateHz
        self.supportsHogMode = supportsHogMode
        self.recommendedPresetId = recommendedPresetId
    }
}

public struct MacHardwareAudioLockState: Equatable, Sendable {
    public var deviceName: String
    public var bluetoothCodec: MacBluetoothCodecKind
    public var usbDacProfile: MacUsbDacProfile?
    public var sampleRateLockMode: MacSampleRateLockMode
    public var activeSampleRateHz: Double
    public var mixerBypassRequested: Bool
    public var mixerBypassActive: Bool

    public init(
        deviceName: String = "CoreAudio Default Output",
        bluetoothCodec: MacBluetoothCodecKind = .none,
        usbDacProfile: MacUsbDacProfile? = nil,
        sampleRateLockMode: MacSampleRateLockMode = .auto,
        activeSampleRateHz: Double = 48000.0,
        mixerBypassRequested: Bool = false,
        mixerBypassActive: Bool = false
    ) {
        self.deviceName = deviceName
        self.bluetoothCodec = bluetoothCodec
        self.usbDacProfile = usbDacProfile
        self.sampleRateLockMode = sampleRateLockMode
        self.activeSampleRateHz = activeSampleRateHz
        self.mixerBypassRequested = mixerBypassRequested
        self.mixerBypassActive = mixerBypassActive
    }
}

public enum MacHardwareAudioLockController {
    public static func detectUsbDacProfile(deviceName: String, maxSampleRateHz: Double = 192000.0) -> MacUsbDacProfile? {
        let lower = deviceName.lowercased()
        if lower.contains("fiio") || lower.contains("btr") || lower.contains("ka1") || lower.contains("ka3") || lower.contains("ka5") || lower.contains("ka13") {
            return MacUsbDacProfile(brand: "FiiO", model: deviceName, maxSampleRateHz: max(maxSampleRateHz, 192000.0), supportsHogMode: true, recommendedPresetId: "crinacle_ief_sub")
        }
        if lower.contains("moondrop") || lower.contains("dawn") || lower.contains("moonriver") {
            return MacUsbDacProfile(brand: "Moondrop", model: deviceName, maxSampleRateHz: max(maxSampleRateHz, 192000.0), supportsHogMode: true, recommendedPresetId: "harman_ie_tws")
        }
        if lower.contains("apple") && (lower.contains("usb-c") || lower.contains("dongle") || lower.contains("headphone adapter")) {
            return MacUsbDacProfile(brand: "Apple", model: "Apple USB-C Audio Dongle", maxSampleRateHz: 48000.0, supportsHogMode: true, recommendedPresetId: "harman_over_ear_2018")
        }
        if lower.contains("qudelix") || lower.contains("ibasso") || lower.contains("chord") || lower.contains("ifi") || lower.contains("dragonfly") || lower.contains("usb dac") {
            return MacUsbDacProfile(brand: "External DAC", model: deviceName, maxSampleRateHz: max(maxSampleRateHz, 192000.0), supportsHogMode: true, recommendedPresetId: "crinacle_ief_sub")
        }
        return nil
    }

    public static func classifyBluetoothCodec(deviceName: String, isBluetooth: Bool) -> MacBluetoothCodecKind {
        guard isBluetooth else { return .none }
        let lower = deviceName.lowercased()
        if lower.contains("ldac") || lower.contains("wh-1000") || lower.contains("wf-1000") {
            return .ldac990
        }
        if lower.contains("aptx lossless") || lower.contains("lossless") {
            return .aptxLossless
        }
        if lower.contains("aptx") || lower.contains("momentum") || lower.contains("b&w") {
            return .aptxAdaptive
        }
        if lower.contains("airpods") || lower.contains("beats") || lower.contains("aac") {
            return .aac
        }
        return .sbc
    }

    public static func resolveLockedSampleRate(
        mode: MacSampleRateLockMode,
        supportedRatesHz: [Double] = [44100.0, 48000.0, 96000.0, 192000.0],
        dacProfile: MacUsbDacProfile? = nil
    ) -> Double {
        let cap = dacProfile?.maxSampleRateHz ?? 192000.0
        let valid = supportedRatesHz.filter { $0 <= cap }.sorted()
        guard let target = mode.targetSampleRateHz else {
            return valid.last ?? 48000.0
        }
        if valid.contains(target) { return target }
        return valid.last(where: { $0 <= target }) ?? 48000.0
    }

    public static func currentDefaultOutputDeviceId() -> AudioDeviceID? {
        var deviceId = AudioObjectID(kAudioObjectUnknown)
        var size = UInt32(MemoryLayout<AudioObjectID>.size)
        var addr = AudioObjectPropertyAddress(
            mSelector: kAudioHardwarePropertyDefaultOutputDevice,
            mScope: kAudioObjectPropertyScopeGlobal,
            mElement: kAudioObjectPropertyElementMain
        )
        let status = AudioObjectGetPropertyData(
            AudioObjectID(kAudioObjectSystemObject),
            &addr,
            0,
            nil,
            &size,
            &deviceId
        )
        guard status == noErr, deviceId != kAudioObjectUnknown else { return nil }
        return deviceId
    }

    public static func currentDefaultOutputNominalSampleRateHz() -> Double {
        guard let deviceId = currentDefaultOutputDeviceId() else { return 48000.0 }
        var rate: Float64 = 48000.0
        var size = UInt32(MemoryLayout<Float64>.size)
        var rateAddr = AudioObjectPropertyAddress(
            mSelector: kAudioDevicePropertyNominalSampleRate,
            mScope: kAudioObjectPropertyScopeGlobal,
            mElement: kAudioObjectPropertyElementMain
        )
        let status = AudioObjectGetPropertyData(
            deviceId,
            &rateAddr,
            0,
            nil,
            &size,
            &rate
        )
        return (status == noErr && rate > 8000.0) ? rate : 48000.0
    }

    public static func applyNominalSampleRateToDefaultOutput(targetSampleRateHz: Double) -> Bool {
        guard let deviceId = currentDefaultOutputDeviceId() else { return false }
        var rate = targetSampleRateHz
        var rateAddr = AudioObjectPropertyAddress(
            mSelector: kAudioDevicePropertyNominalSampleRate,
            mScope: kAudioObjectPropertyScopeGlobal,
            mElement: kAudioObjectPropertyElementMain
        )
        let setStatus = AudioObjectSetPropertyData(
            deviceId,
            &rateAddr,
            0,
            nil,
            UInt32(MemoryLayout<Float64>.size),
            &rate
        )
        return setStatus == noErr
    }

    /// Acquires or releases CoreAudio Hog Mode (`kAudioDevicePropertyHogMode`) on the active output DAC
    /// for exclusive bit-perfect mixer bypass.
    public static func setHogModeOnDefaultOutput(enabled: Bool) -> Bool {
        guard let deviceId = currentDefaultOutputDeviceId() else { return false }
        var hogPid: pid_t = enabled ? getpid() : pid_t(-1)
        var hogAddr = AudioObjectPropertyAddress(
            mSelector: kAudioDevicePropertyHogMode,
            mScope: kAudioObjectPropertyScopeGlobal,
            mElement: kAudioObjectPropertyElementMain
        )
        guard AudioObjectHasProperty(deviceId, &hogAddr) else { return false }
        let setStatus = AudioObjectSetPropertyData(
            deviceId,
            &hogAddr,
            0,
            nil,
            UInt32(MemoryLayout<pid_t>.size),
            &hogPid
        )
        return setStatus == noErr
    }

    public static func isHogModeActiveOnDefaultOutput() -> Bool {
        guard let deviceId = currentDefaultOutputDeviceId() else { return false }
        var hogPid: pid_t = -1
        var size = UInt32(MemoryLayout<pid_t>.size)
        var hogAddr = AudioObjectPropertyAddress(
            mSelector: kAudioDevicePropertyHogMode,
            mScope: kAudioObjectPropertyScopeGlobal,
            mElement: kAudioObjectPropertyElementMain
        )
        guard AudioObjectHasProperty(deviceId, &hogAddr) else { return false }
        let status = AudioObjectGetPropertyData(
            deviceId,
            &hogAddr,
            0,
            nil,
            &size,
            &hogPid
        )
        return status == noErr && hogPid == getpid()
    }
}
