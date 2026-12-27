import Accelerate
import AppKit
import AudioToolbox
import AVFoundation
import CoreAudio
import CoreBluetooth
import Foundation

/// Apple Silicon AVAudioEngine graph combining 10-band parametric EQ with kAudioUnitSubType_DynamicsProcessor,
/// 650ms smooth click-free EQ crossfading, 15-minute Smart Idle Auto-Suspend, and CoreAudio/Bluetooth route detection.
public final class M4AudioDspEngine: NSObject, ObservableObject, CBCentralManagerDelegate, @unchecked Sendable {
    @Published public private(set) var spectrumLevels: [Float] = Array(repeating: 0, count: 16)
    @Published public private(set) var activeOutputDevice: String = "MacBook Air M4 Speakers"
    @Published public private(set) var activeRouteKind: MenuBarOutputRouteKind = .builtInSpeakers
    @Published public private(set) var engineRunning: Bool = false
    @Published public private(set) var isIdleSuspended: Bool = false

    public var onRouteChanged: (@Sendable (String, MenuBarOutputRouteKind) -> Void)?
    public var onActiveAppsUpdated: (@Sendable ([String], Bool) -> Void)?

    private let engine = AVAudioEngine()
    private let eqNode = AVAudioUnitEQ(numberOfBands: 11)
    private let dynamicsNode = AVAudioUnitEffect(
        audioComponentDescription: AudioComponentDescription(
            componentType: kAudioUnitType_Effect,
            componentSubType: kAudioUnitSubType_DynamicsProcessor,
            componentManufacturer: kAudioUnitManufacturer_Apple,
            componentFlags: 0,
            componentFlagsMask: 0
        )
    )

    private var cbCentral: CBCentralManager?
    private var routeListenerBlock: AudioObjectPropertyListenerBlock?
    private var processListenerBlock: AudioObjectPropertyListenerBlock?
    private var tapInstalled = false
    private var popoverVisible = false
    private var orbitTimer: Timer?
    private var crossfadeTimer: Timer?
    private var idleTimer: Timer?
    private var orbitPhase: Double = 0.0
    private var sleepFadeMultiplier: Float = 1.0
    private var lastAudioActivityUptime: TimeInterval = ProcessInfo.processInfo.systemUptime
    private var currentBandGains: [Float] = Array(repeating: 0.0, count: 10)
    private var currentGlobalGain: Float = 0.0
    private var crossfadeStep: Int = 0
    private var cachedConfig: MenuBarConfig = MenuBarConfig()

    public override init() {
        super.init()
        setupAudioGraph()
        refreshDefaultOutputDeviceName()
        registerCoreAudioListeners()
        if CBCentralManager.authorization == .allowedAlways {
            cbCentral = CBCentralManager(delegate: self, queue: .main, options: [CBCentralManagerOptionShowPowerAlertKey: false])
        }
        startIdleAutoSuspendMonitor()
    }

    deinit {
        crossfadeTimer?.invalidate()
        orbitTimer?.invalidate()
        idleTimer?.invalidate()
    }

    public func centralManagerDidUpdateState(_ central: CBCentralManager) {
        refreshDefaultOutputDeviceName()
    }

    private func setupAudioGraph() {
        engine.attach(eqNode)
        engine.attach(dynamicsNode)

        let format = engine.outputNode.inputFormat(forBus: 0)
        engine.connect(engine.mainMixerNode, to: eqNode, format: format)
        engine.connect(eqNode, to: dynamicsNode, format: format)
        engine.connect(dynamicsNode, to: engine.outputNode, format: format)

        let highPassBand = eqNode.bands[0]
        highPassBand.filterType = .highPass
        highPassBand.frequency = 20
        highPassBand.bypass = true

        for (index, freq) in MenuBarDspConstants.isoFrequencies.enumerated() where index + 1 < eqNode.bands.count {
            let band = eqNode.bands[index + 1]
            band.filterType = .parametric
            band.frequency = Float(freq)
            band.bandwidth = Float(qToOctaveBandwidth(MenuBarDspConstants.defaultQ))
            band.gain = 0.0
            band.bypass = false
        }

        configureDynamicsUnit(limiterEnabled: true, callClarityActive: false)
    }

    public func setSleepFadeMultiplier(_ multiplier: Double) {
        sleepFadeMultiplier = Float(min(max(multiplier, 0.0), 1.0))
        engine.mainMixerNode.outputVolume = sleepFadeMultiplier
    }

    public func applyConfig(_ config: MenuBarConfig, forceCallClarity: Bool = false) {
        cachedConfig = config
        let isCallMode = forceCallClarity || config.callClarityMode == .alwaysOn
        let activeBands = isCallMode
            ? (SharedPresets.findById("call_voice_clarity")?.bands ?? config.bands)
            : config.bands

        let autoEqGains = SharedPresets.findAutoEq(config.autoEqProfileId)?.gains ?? Array(repeating: 0.0, count: 10)
        let callHighPassHz = isCallMode ? (SharedPresets.findById("call_voice_clarity")?.highPassHz ?? 100.0) : nil
        let speakerHighPassHz = callHighPassHz ?? config.highPassHz ?? SharedPresets.findById(config.activePresetId)?.highPassHz
        let boostDb = (!isCallMode && config.volumeBoostPercent > 100.5) ? (20.0 * log10(config.volumeBoostPercent / 100.0)) : 0.0
        let targetPreamp = config.dspEnabled ? Float((isCallMode ? 0.5 : config.effectivePreampDb()) + boostDb) : 0.0
        eqNode.bypass = !config.dspEnabled

        let bassBoostExtraDb = (config.bassBoostPercent / 100.0) * 6.0
        let karaokeAttenDb = (config.karaokeEnabled && !isCallMode) ? -(config.karaokeStrengthPercent / 100.0) * 11.5 : 0.0

        var targetGains = [Float](repeating: 0.0, count: 10)
        for (idx, cfgBand) in activeBands.enumerated() where idx < eqNode.bands.count {
            let auBand = eqNode.bands[idx + 1]
            let subBassLift = (idx <= 1 && !isCallMode) ? (bassBoostExtraDb * (idx == 0 ? 1.0 : 0.65)) : 0.0
            // 300 Hz – 3.5 kHz Vocal Remover attenuation across 500 Hz, 1 kHz, 2 kHz, 4 kHz bands
            let vocalCut = (idx >= 3 && idx <= 7) ? (idx == 3 || idx == 7 ? karaokeAttenDb * 0.55 : karaokeAttenDb) : 0.0
            let calDb = idx < autoEqGains.count ? autoEqGains[idx] : 0.0
            auBand.frequency = Float(cfgBand.frequencyHz)
            auBand.bandwidth = Float(qToOctaveBandwidth(cfgBand.qFactor))
            targetGains[idx] = config.dspEnabled && cfgBand.enabled
                ? Float(max(-15.0, min(15.0, cfgBand.gainDb + subBassLift + calDb + vocalCut)))
                : 0.0
            auBand.bypass = !config.dspEnabled || !cfgBand.enabled
        }
        let highPassBand = eqNode.bands[0]
        highPassBand.filterType = .highPass
        highPassBand.frequency = Float(max(speakerHighPassHz ?? 20.0, 20.0))
        highPassBand.bypass = !config.dspEnabled || (speakerHighPassHz ?? 0.0) <= 20.0

        // Smooth 650ms click-free EQ curve crossfade.
        crossfadeEqParameters(toGains: targetGains, toPreamp: targetPreamp)

        configureDynamicsUnit(limiterEnabled: config.dspEnabled && (config.limiterEnabled || config.mbcEnabled), callClarityActive: isCallMode)

        if config.dspEnabled && !isIdleSuspended {
            startEngineIfNeeded()
        } else if !config.dspEnabled {
            stopEngineIdle()
        }

        reconcileOrbitTimer(enabled: config.dspEnabled && config.orbit3dEnabled && !isCallMode, speedHz: config.orbit3dSpeedHz, depthPercent: config.orbit3dDepthPercent)
    }

    private func crossfadeEqParameters(toGains targetGains: [Float], toPreamp targetPreamp: Float) {
        crossfadeTimer?.invalidate()
        let startGains = currentBandGains
        let startPreamp = currentGlobalGain
        let totalSteps = 65
        let stepInterval = MenuBarDspConstants.crossfadeDurationSec / Double(totalSteps)
        crossfadeStep = 0

        crossfadeTimer = Timer.scheduledTimer(withTimeInterval: stepInterval, repeats: true) { [weak self] timer in
            guard let self = self else {
                timer.invalidate()
                return
            }
            self.crossfadeStep += 1
            let currentStep = self.crossfadeStep
            let progress = Float(min(Double(currentStep) / Double(totalSteps), 1.0))
            let smooth = 0.5 - 0.5 * cosf(Float.pi * progress)

            let interpPreamp = startPreamp + (targetPreamp - startPreamp) * smooth
            self.eqNode.globalGain = interpPreamp
            self.currentGlobalGain = interpPreamp

            for idx in 0..<min(10, self.eqNode.bands.count) {
                let g = startGains[idx] + (targetGains[idx] - startGains[idx]) * smooth
                self.eqNode.bands[idx + 1].gain = g
                self.currentBandGains[idx] = g
            }

            if currentStep >= totalSteps {
                timer.invalidate()
            }
        }
    }

    // MARK: - 15-Minute Smart Idle Auto-Suspend & Instant Audio Wake

    private func startIdleAutoSuspendMonitor() {
        idleTimer?.invalidate()
        idleTimer = Timer.scheduledTimer(withTimeInterval: 5.0, repeats: true) { [weak self] _ in
            self?.evaluateIdleSuspendAndProcesses()
        }
        idleTimer?.tolerance = 1.5
    }

    private func evaluateIdleSuspendAndProcesses() {
        let (runningBundles, callDetected) = queryActiveCoreAudioProcesses()
        DispatchQueue.main.async {
            self.onActiveAppsUpdated?(runningBundles, callDetected)
        }

        if !runningBundles.isEmpty && isIdleSuspended && cachedConfig.dspEnabled {
            isIdleSuspended = false
            startEngineIfNeeded()
        }

        guard cachedConfig.dspEnabled && cachedConfig.idleAutoSuspendEnabled else { return }
        let thresholdSec = Double(max(1, cachedConfig.idleAutoSuspendMinutes)) * 60.0 // Default 15 min (900s)
        let silentSec = ProcessInfo.processInfo.systemUptime - lastAudioActivityUptime
        if silentSec >= thresholdSec && !isIdleSuspended {
            isIdleSuspended = true
            stopEngineIdle()
        }
    }

    private func queryActiveCoreAudioProcesses() -> ([String], Bool) {
        guard #available(macOS 14.2, *) else { return ([], false) }
        var addr = AudioObjectPropertyAddress(
            mSelector: kAudioHardwarePropertyProcessObjectList,
            mScope: kAudioObjectPropertyScopeGlobal,
            mElement: kAudioObjectPropertyElementMain
        )
        var size: UInt32 = 0
        guard AudioObjectGetPropertyDataSize(AudioObjectID(kAudioObjectSystemObject), &addr, 0, nil, &size) == noErr,
              size > 0 else { return ([], false) }

        let count = Int(size) / MemoryLayout<AudioObjectID>.size
        var ids = [AudioObjectID](repeating: 0, count: count)
        guard AudioObjectGetPropertyData(AudioObjectID(kAudioObjectSystemObject), &addr, 0, nil, &size, &ids) == noErr else {
            return ([], false)
        }

        let ownPid = ProcessInfo.processInfo.processIdentifier
        let callSet: Set<String> = [
            "us.zoom.xos", "com.apple.FaceTime", "com.microsoft.teams", "com.microsoft.teams2",
            "com.cisco.webexmeetingsapp", "com.hnc.Discord", "com.skype.skype"
        ]
        var activeBundles: [String] = []
        var callActive = false

        for objId in ids where objId != AudioObjectID(kAudioObjectUnknown) {
            var pid: pid_t = 0
            var pidSize = UInt32(MemoryLayout<pid_t>.size)
            var pidAddr = AudioObjectPropertyAddress(mSelector: kAudioProcessPropertyPID, mScope: kAudioObjectPropertyScopeGlobal, mElement: kAudioObjectPropertyElementMain)
            guard AudioObjectGetPropertyData(objId, &pidAddr, 0, nil, &pidSize, &pid) == noErr, pid != ownPid else { continue }

            var outRun: UInt32 = 0
            var runSize = UInt32(MemoryLayout<UInt32>.size)
            var outAddr = AudioObjectPropertyAddress(mSelector: kAudioProcessPropertyIsRunningOutput, mScope: kAudioObjectPropertyScopeGlobal, mElement: kAudioObjectPropertyElementMain)
            AudioObjectGetPropertyData(objId, &outAddr, 0, nil, &runSize, &outRun)

            var inRun: UInt32 = 0
            var inAddr = AudioObjectPropertyAddress(mSelector: kAudioProcessPropertyIsRunningInput, mScope: kAudioObjectPropertyScopeGlobal, mElement: kAudioObjectPropertyElementMain)
            AudioObjectGetPropertyData(objId, &inAddr, 0, nil, &runSize, &inRun)

            guard outRun != 0 || inRun != 0 else { continue }
            let bundle = NSRunningApplication(processIdentifier: pid)?.bundleIdentifier ?? ""
            if !bundle.isEmpty && outRun != 0 {
                activeBundles.append(bundle)
            }
            if (callSet.contains(bundle) && (outRun != 0 || inRun != 0)) || (outRun != 0 && inRun != 0) {
                callActive = true
            }
        }
        return (activeBundles, callActive)
    }

    private func registerCoreAudioListeners() {
        var routeAddr = AudioObjectPropertyAddress(
            mSelector: kAudioHardwarePropertyDefaultOutputDevice,
            mScope: kAudioObjectPropertyScopeGlobal,
            mElement: kAudioObjectPropertyElementMain
        )
        let rBlock: AudioObjectPropertyListenerBlock = { [weak self] _, _ in
            self?.refreshDefaultOutputDeviceName()
        }
        routeListenerBlock = rBlock
        AudioObjectAddPropertyListenerBlock(AudioObjectID(kAudioObjectSystemObject), &routeAddr, DispatchQueue.main, rBlock)

        if #available(macOS 14.2, *) {
            var procAddr = AudioObjectPropertyAddress(
                mSelector: kAudioHardwarePropertyProcessObjectList,
                mScope: kAudioObjectPropertyScopeGlobal,
                mElement: kAudioObjectPropertyElementMain
            )
            let pBlock: AudioObjectPropertyListenerBlock = { [weak self] _, _ in
                self?.evaluateIdleSuspendAndProcesses()
            }
            processListenerBlock = pBlock
            AudioObjectAddPropertyListenerBlock(AudioObjectID(kAudioObjectSystemObject), &procAddr, DispatchQueue.main, pBlock)
        }
    }

    private func reconcileOrbitTimer(enabled: Bool, speedHz: Double, depthPercent: Double) {
        orbitTimer?.invalidate()
        orbitTimer = nil
        if !enabled {
            engine.mainMixerNode.pan = 0.0
            return
        }
        let step = 2.0 * Double.pi * min(max(speedHz, 0.05), 0.50) * 0.04
        let depth = Float(min(max(depthPercent, 15.0), 100.0) / 100.0)
        orbitTimer = Timer.scheduledTimer(withTimeInterval: 0.04, repeats: true) { [weak self] _ in
            guard let self = self else { return }
            self.orbitPhase += step
            if self.orbitPhase >= 2.0 * Double.pi { self.orbitPhase -= 2.0 * Double.pi }
            self.engine.mainMixerNode.pan = Float(sin(self.orbitPhase)) * depth
        }
    }

    private func configureDynamicsUnit(limiterEnabled: Bool, callClarityActive: Bool) {
        let au = dynamicsNode.audioUnit
        let threshold: Float32 = callClarityActive ? -14.0 : -1.5
        let headroom: Float32 = callClarityActive ? 6.0 : 1.0
        let attackSec: Float32 = 0.005
        let releaseSec: Float32 = 0.120

        AudioUnitSetParameter(au, 0, kAudioUnitScope_Global, 0, threshold, 0)
        AudioUnitSetParameter(au, 1, kAudioUnitScope_Global, 0, headroom, 0)
        AudioUnitSetParameter(au, 4, kAudioUnitScope_Global, 0, attackSec, 0)
        AudioUnitSetParameter(au, 5, kAudioUnitScope_Global, 0, releaseSec, 0)
        dynamicsNode.bypass = !limiterEnabled && !callClarityActive
    }

    public func setPopoverVisible(_ visible: Bool, dspEnabled: Bool) {
        popoverVisible = visible
        if visible && dspEnabled {
            isIdleSuspended = false
            startEngineIfNeeded()
            installMeterTapIfNeeded()
        } else if !dspEnabled {
            DispatchQueue.main.async {
                self.spectrumLevels = Array(repeating: 0, count: 16)
            }
        }
    }

    private func startEngineIfNeeded() {
        guard !engine.isRunning else { return }
        do {
            try engine.start()
            installMeterTapIfNeeded()
            DispatchQueue.main.async {
                self.engineRunning = true
            }
        } catch {
            DispatchQueue.main.async {
                self.engineRunning = false
            }
        }
    }

    private func stopEngineIdle() {
        removeMeterTap()
        if engine.isRunning {
            engine.pause()
        }
        DispatchQueue.main.async {
            self.engineRunning = false
            self.spectrumLevels = Array(repeating: 0, count: 16)
        }
    }

    private func installMeterTapIfNeeded() {
        guard !tapInstalled else { return }
        let format = engine.mainMixerNode.outputFormat(forBus: 0)
        guard format.channelCount > 0 else { return }

        engine.mainMixerNode.installTap(onBus: 0, bufferSize: 512, format: format) { [weak self] buffer, _ in
            guard let self = self,
                  let channelData = buffer.floatChannelData?[0] else { return }
            let frameLength = Int(buffer.frameLength)
            guard frameLength >= 16 else { return }

            var rms: Float = 0.0
            vDSP_rmsqv(channelData, 1, &rms, vDSP_Length(frameLength))
            if rms > 0.001 {
                self.lastAudioActivityUptime = ProcessInfo.processInfo.systemUptime
            }

            let stride = max(1, frameLength / 16)
            var bins = [Float](repeating: 0, count: 16)
            for i in 0..<16 {
                let offset = min(i * stride, frameLength - 1)
                let sliceLen = min(stride, frameLength - offset)
                var sliceMean: Float = 0.0
                vDSP_meamgv(channelData.advanced(by: offset), 1, &sliceMean, vDSP_Length(sliceLen))
                bins[i] = min(1.0, max(0.02, sliceMean * 4.5 + rms * 1.4))
            }

            if self.popoverVisible {
                DispatchQueue.main.async {
                    guard self.popoverVisible else { return }
                    self.spectrumLevels = bins
                }
            }
        }
        tapInstalled = true
    }

    private func removeMeterTap() {
        guard tapInstalled else { return }
        engine.mainMixerNode.removeTap(onBus: 0)
        tapInstalled = false
    }

    public func refreshDefaultOutputDeviceName() {
        var deviceId = AudioObjectID(kAudioObjectUnknown)
        var size = UInt32(MemoryLayout<AudioObjectID>.size)
        var address = AudioObjectPropertyAddress(
            mSelector: kAudioHardwarePropertyDefaultOutputDevice,
            mScope: kAudioObjectPropertyScopeGlobal,
            mElement: kAudioObjectPropertyElementMain
        )

        let status = AudioObjectGetPropertyData(AudioObjectID(kAudioObjectSystemObject), &address, 0, nil, &size, &deviceId)
        guard status == noErr, deviceId != kAudioObjectUnknown else {
            return
        }

        var transport: UInt32 = 0
        var tSize = UInt32(MemoryLayout<UInt32>.size)
        var tAddr = AudioObjectPropertyAddress(
            mSelector: kAudioDevicePropertyTransportType,
            mScope: kAudioObjectPropertyScopeGlobal,
            mElement: kAudioObjectPropertyElementMain
        )
        AudioObjectGetPropertyData(deviceId, &tAddr, 0, nil, &tSize, &transport)

        var nameRef: Unmanaged<CFString>?
        var nameSize = UInt32(MemoryLayout<CFString?>.size)
        var nameAddress = AudioObjectPropertyAddress(
            mSelector: kAudioObjectPropertyName,
            mScope: kAudioObjectPropertyScopeGlobal,
            mElement: kAudioObjectPropertyElementMain
        )

        let nameStatus = withUnsafeMutablePointer(to: &nameRef) { ptr in
            AudioObjectGetPropertyData(deviceId, &nameAddress, 0, nil, &nameSize, ptr)
        }
        if nameStatus == noErr, let cfName = nameRef?.takeRetainedValue() {
            let resolved = cfName as String
            let lower = resolved.lowercased()
            let route: MenuBarOutputRouteKind
            if transport == kAudioDeviceTransportTypeBluetooth ||
                transport == kAudioDeviceTransportTypeBluetoothLE ||
                lower.contains("airpods") || lower.contains("sony") || lower.contains("buds") ||
                lower.contains("sennheiser") || lower.contains("boat") || lower.contains("nothing") || lower.contains("oneplus") {
                route = .bluetoothHeadphones
            } else if transport == kAudioDeviceTransportTypeUSB || transport == kAudioDeviceTransportTypeThunderbolt || lower.contains("dac") {
                route = .usbDac
            } else if lower.contains("headphone") {
                route = .wiredHeadphones
            } else {
                route = .builtInSpeakers
            }
            DispatchQueue.main.async {
                let changed = (self.activeOutputDevice != resolved || self.activeRouteKind != route)
                self.activeOutputDevice = resolved
                self.activeRouteKind = route
                if changed {
                    self.onRouteChanged?(resolved, route)
                }
            }
        }
    }

    public static func evaluateResponseDb(
        hz: Double,
        bands: [MenuBarBand],
        bassBoostPercent: Double,
        autoEqProfileId: String? = nil
    ) -> Double {
        let fs = 48000.0
        var totalDb = 0.0
        for b in bands where b.enabled {
            if abs(b.gainDb) > 0.001 {
                totalDb += peakingGainDb(hz: hz, f0: b.frequencyHz, gainDb: b.gainDb, q: b.qFactor, fs: fs)
            }
        }
        if let autoProfile = SharedPresets.findAutoEq(autoEqProfileId) {
            for (idx, g) in autoProfile.gains.enumerated() where idx < MenuBarDspConstants.isoFrequencies.count && abs(g) > 0.01 {
                totalDb += peakingGainDb(hz: hz, f0: MenuBarDspConstants.isoFrequencies[idx], gainDb: g, q: MenuBarDspConstants.defaultQ, fs: fs)
            }
        }
        let bassDb = (bassBoostPercent / 100.0) * 7.5
        if bassDb > 0.05 {
            totalDb += lowShelfGainDb(hz: hz, f0: 85.0, gainDb: bassDb, fs: fs)
        }
        return totalDb
    }

    private static func peakingGainDb(hz: Double, f0: Double, gainDb: Double, q: Double, fs: Double) -> Double {
        let a = pow(10.0, gainDb / 40.0)
        let w0 = 2.0 * Double.pi * f0 / fs
        let alpha = sin(w0) / (2.0 * q)
        let cosW0 = cos(w0)
        let b0 = 1.0 + alpha * a
        let b1 = -2.0 * cosW0
        let b2 = 1.0 - alpha * a
        let a0 = 1.0 + alpha / a
        let a1 = -2.0 * cosW0
        let a2 = 1.0 - alpha / a
        return biquadMagnitudeDb(hz: hz, fs: fs, b0: b0 / a0, b1: b1 / a0, b2: b2 / a0, a1: a1 / a0, a2: a2 / a0)
    }

    private static func lowShelfGainDb(hz: Double, f0: Double, gainDb: Double, fs: Double) -> Double {
        let a = pow(10.0, gainDb / 40.0)
        let w0 = 2.0 * Double.pi * f0 / fs
        let cosW0 = cos(w0)
        let sinW0 = sin(w0)
        let twoSqrtAAlpha = 2.0 * sqrt(a) * (sinW0 / sqrt(2.0))
        let b0 = a * ((a + 1.0) - (a - 1.0) * cosW0 + twoSqrtAAlpha)
        let b1 = 2.0 * a * ((a - 1.0) - (a + 1.0) * cosW0)
        let b2 = a * ((a + 1.0) - (a - 1.0) * cosW0 - twoSqrtAAlpha)
        let a0 = (a + 1.0) + (a - 1.0) * cosW0 + twoSqrtAAlpha
        let a1 = -2.0 * ((a - 1.0) + (a + 1.0) * cosW0)
        let a2 = (a + 1.0) + (a - 1.0) * cosW0 - twoSqrtAAlpha
        return biquadMagnitudeDb(hz: hz, fs: fs, b0: b0 / a0, b1: b1 / a0, b2: b2 / a0, a1: a1 / a0, a2: a2 / a0)
    }

    private static func biquadMagnitudeDb(hz: Double, fs: Double, b0: Double, b1: Double, b2: Double, a1: Double, a2: Double) -> Double {
        let w = 2.0 * Double.pi * hz / fs
        let cos1 = cos(w)
        let cos2 = cos(2.0 * w)
        let sin1 = sin(w)
        let sin2 = sin(2.0 * w)
        let numRe = b0 + b1 * cos1 + b2 * cos2
        let numIm = -b1 * sin1 - b2 * sin2
        let denRe = 1.0 + a1 * cos1 + a2 * cos2
        let denIm = -a1 * sin1 - a2 * sin2
        let magSq = (numRe * numRe + numIm * numIm) / max(1e-18, denRe * denRe + denIm * denIm)
        return 10.0 * log10(max(1e-18, magSq))
    }

    private func qToOctaveBandwidth(_ q: Double) -> Double {
        let clamped = max(0.3, q)
        let inner = (2.0 * clamped * clamped + 1.0) / (2.0 * clamped * clamped)
        let root = sqrt(pow(inner, 2.0) - 1.0)
        return max(0.25, log2(inner + root))
    }
}
