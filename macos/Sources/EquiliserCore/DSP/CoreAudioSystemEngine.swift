import Accelerate
import AppKit
import AVFoundation
import AudioToolbox
import CEquiliserAtomics
import CoreAudio
import CoreBluetooth
import Foundation
import os

public final class MacBluetoothRouteMonitor: NSObject, CBCentralManagerDelegate, @unchecked Sendable {
    private var centralManager: CBCentralManager?
    public var onBluetoothStateUpdated: (@Sendable () -> Void)?

    public override init() {
        super.init()
        startPassiveMonitoringIfAuthorized()
    }

    public func startPassiveMonitoringIfAuthorized() {
        guard centralManager == nil else { return }
        if CBCentralManager.authorization == .allowedAlways {
            centralManager = CBCentralManager(
                delegate: self,
                queue: .main,
                options: [CBCentralManagerOptionShowPowerAlertKey: false]
            )
        }
    }

    public func centralManagerDidUpdateState(_ central: CBCentralManager) {
        onBluetoothStateUpdated?()
    }

    public func centralManager(_ central: CBCentralManager, didConnect peripheral: CBPeripheral) {
        onBluetoothStateUpdated?()
    }

    public func centralManager(_ central: CBCentralManager, didDisconnectPeripheral peripheral: CBPeripheral, error: Error?) {
        onBluetoothStateUpdated?()
    }
}

private struct CoreAudioTruePeakLimiter {
    private var leftDelay0: Double = 0.0
    private var leftDelay1: Double = 0.0
    private var leftDelay2: Double = 0.0
    private var leftDelay3: Double = 0.0
    private var rightDelay0: Double = 0.0
    private var rightDelay1: Double = 0.0
    private var rightDelay2: Double = 0.0
    private var rightDelay3: Double = 0.0
    private var writeIndex = 0
    private var previousLeft = 0.0
    private var previousRight = 0.0
    private var envelope = 1.0
    private let attackCoefficient: Double
    private let releaseCoefficient: Double

    init(sampleRate: Double) {
        let rate = max(sampleRate, 8000.0)
        attackCoefficient = exp(-1.0 / (DspConstants.limiterAttackSec * rate))
        releaseCoefficient = exp(-1.0 / (DspConstants.limiterReleaseSec * rate))
    }

    @inline(__always)
    private func readLeft(_ idx: Int) -> Double {
        switch idx {
        case 0: return leftDelay0
        case 1: return leftDelay1
        case 2: return leftDelay2
        default: return leftDelay3
        }
    }

    @inline(__always)
    private func readRight(_ idx: Int) -> Double {
        switch idx {
        case 0: return rightDelay0
        case 1: return rightDelay1
        case 2: return rightDelay2
        default: return rightDelay3
        }
    }

    @inline(__always)
    private mutating func writeSample(_ idx: Int, left: Double, right: Double) {
        switch idx {
        case 0: leftDelay0 = left; rightDelay0 = right
        case 1: leftDelay1 = left; rightDelay1 = right
        case 2: leftDelay2 = left; rightDelay2 = right
        default: leftDelay3 = left; rightDelay3 = right
        }
    }

    mutating func process(left: UnsafeMutablePointer<Float>, right: UnsafeMutablePointer<Float>, frameCount: Int) {
        let ceiling = pow(10.0, DspConstants.limiterCeilingDbfs / 20.0)
        for frame in 0..<frameCount {
            let delayedLeft = readLeft(writeIndex)
            let delayedRight = readRight(writeIndex)
            let next1 = (writeIndex + 1) & 3
            let next2 = (writeIndex + 2) & 3
            let truePeak = max(
                BiquadTransferMath.fourPointTruePeak(
                    previous: previousLeft,
                    current: delayedLeft,
                    next: readLeft(next1),
                    afterNext: readLeft(next2)
                ),
                BiquadTransferMath.fourPointTruePeak(
                    previous: previousRight,
                    current: delayedRight,
                    next: readRight(next1),
                    afterNext: readRight(next2)
                )
            )

            let inputLeft = Double(left[frame])
            let inputRight = Double(right[frame])
            writeSample(writeIndex, left: inputLeft, right: inputRight)
            writeIndex = (writeIndex + 1) & 3

            let targetGain = BiquadTransferMath.volumeGuardTargetGain(forPeak: truePeak)
            if targetGain < envelope {
                envelope = attackCoefficient * envelope + (1.0 - attackCoefficient) * targetGain
            } else {
                envelope = releaseCoefficient * envelope + (1.0 - releaseCoefficient) * targetGain
            }
            let ceilingGain = truePeak > ceiling ? ceiling / truePeak : 1.0
            let outputGain = min(envelope, ceilingGain)
            left[frame] = Float(min(max(delayedLeft * outputGain, -ceiling), ceiling))
            right[frame] = Float(min(max(delayedRight * outputGain, -ceiling), ceiling))
            previousLeft = delayedLeft
            previousRight = delayedRight
        }
    }
}

@available(macOS 14.2, *)
private final class CoreAudioProcessTapBridge: @unchecked Sendable {
    private static let maxFrames = 4096

    let kernel: AccelerateDspKernel
    let coreDspBridge: CoreDspBridge?
    private var tapID: AudioObjectID = AudioObjectID(kAudioObjectUnknown)
    private var aggregateDeviceID: AudioDeviceID = AudioObjectID(kAudioObjectUnknown)
    private var ioProcID: AudioDeviceIOProcID?
    private var audioWorkgroup: AnyObject?

    private let scratchLeft: UnsafeMutablePointer<Float>
    private let scratchRight: UnsafeMutablePointer<Float>
    private let silenceGate = SilenceGateStateMachine(
        thresholdDbfs: DspConstants.silenceGateThresholdDbfs,
        holdDurationSec: DspConstants.silenceGateHoldSec
    )
    private var volumeGuard: CoreAudioTruePeakLimiter

    public private(set) var sampleRate: Double
    let outputDeviceId: AudioDeviceID
    let outputDeviceUID: String

    private(set) var ioCallbackCount: Int = 0
    private(set) var hasReceivedNonZeroSignal: Bool = false

    var isSilenceGateSleeping: Bool {
        silenceGate.isSleeping
    }

    init(
        outputDeviceId: AudioDeviceID,
        outputDeviceUID: String,
        excludeProcessObjectIds: [AudioObjectID],
        includeProcessObjectIds: [AudioObjectID]? = nil,
        sampleRate: Double,
        kernel: AccelerateDspKernel,
        coreDspBridge: CoreDspBridge? = nil
    ) throws {
        self.kernel = kernel
        self.coreDspBridge = coreDspBridge
        self.sampleRate = sampleRate
        self.outputDeviceId = outputDeviceId
        self.outputDeviceUID = outputDeviceUID
        self.volumeGuard = CoreAudioTruePeakLimiter(sampleRate: sampleRate)

        self.scratchLeft = UnsafeMutablePointer<Float>.allocate(capacity: Self.maxFrames)
        self.scratchRight = UnsafeMutablePointer<Float>.allocate(capacity: Self.maxFrames)
        self.scratchLeft.initialize(repeating: 0.0, count: Self.maxFrames)
        self.scratchRight.initialize(repeating: 0.0, count: Self.maxFrames)

        do {
            try setupTapAndAggregate(
                outputDeviceUID: outputDeviceUID,
                excludeProcessObjectIds: excludeProcessObjectIds,
                includeProcessObjectIds: includeProcessObjectIds
            )
        } catch {
            stopAndDispose()
            throw error
        }
    }

    deinit {
        stopAndDispose()
        scratchLeft.deallocate()
        scratchRight.deallocate()
    }

    /// Queries the real-time `AUDIO_WORKGROUP` (`kAudioDevicePropertyIOThreadOSWorkgroup`)
    /// from the aggregate device so real-time audio work cooperates with Apple Silicon scheduling.
    private func fetchAudioWorkgroup(for deviceID: AudioDeviceID) -> AnyObject? {
        var addr = AudioObjectPropertyAddress(
            mSelector: kAudioDevicePropertyIOThreadOSWorkgroup,
            mScope: kAudioObjectPropertyScopeGlobal,
            mElement: kAudioObjectPropertyElementMain
        )
        var rawWorkgroup: Unmanaged<AnyObject>?
        var size = UInt32(MemoryLayout<Unmanaged<AnyObject>?>.size)
        let status = withUnsafeMutablePointer(to: &rawWorkgroup) { ptr in
            AudioObjectGetPropertyData(deviceID, &addr, 0, nil, &size, ptr)
        }
        guard status == noErr, let retained = rawWorkgroup?.takeRetainedValue() else {
            return nil
        }
        return retained
    }

    /// Joins the CoreAudio IO thread workgroup (`AUDIO_WORKGROUP`) if a helper RT worker executes.
    func withAudioWorkgroup<T>(_ body: () -> T) -> T {
        guard let wg = audioWorkgroup else { return body() }
        let wgPtr = Unmanaged.passUnretained(wg).toOpaque()
        var token = EqWorkgroupToken()
        let joined = eq_workgroup_join(wgPtr, &token)
        defer {
            if joined == 0 {
                eq_workgroup_leave(wgPtr, &token)
            }
        }
        return body()
    }

    private func setupTapAndAggregate(
        outputDeviceUID: String,
        excludeProcessObjectIds: [AudioObjectID],
        includeProcessObjectIds: [AudioObjectID]?
    ) throws {
        let tapDesc: CATapDescription
        if let includeIds = includeProcessObjectIds, !includeIds.isEmpty {
            tapDesc = CATapDescription(stereoMixdownOfProcesses: includeIds)
            tapDesc.name = "Equiliser Per-App Audio Tap"
        } else {
            tapDesc = CATapDescription(stereoGlobalTapButExcludeProcesses: excludeProcessObjectIds)
            tapDesc.name = "Equiliser System Audio Tap"
        }
        tapDesc.isPrivate = true
        tapDesc.muteBehavior = .mutedWhenTapped

        var createdTapID = AudioObjectID(kAudioObjectUnknown)
        let tapStatus = AudioHardwareCreateProcessTap(tapDesc, &createdTapID)
        guard tapStatus == noErr, createdTapID != AudioObjectID(kAudioObjectUnknown) else {
            throw NSError(
                domain: "EquiliserCoreAudio",
                code: Int(tapStatus),
                userInfo: [NSLocalizedDescriptionKey: "CoreAudio Process Tap failed (OSStatus \(tapStatus))."]
            )
        }
        self.tapID = createdTapID

        let tapUID = tapDesc.uuid.uuidString
        let aggUID = "com.equiliser.dsp.mac.tap.\(UUID().uuidString)"
        let aggDesc: [String: Any] = [
            kAudioAggregateDeviceNameKey as String: "Equiliser DSP Tap",
            kAudioAggregateDeviceUIDKey as String: aggUID,
            kAudioAggregateDeviceIsPrivateKey as String: true,
            kAudioAggregateDeviceMainSubDeviceKey as String: outputDeviceUID,
            kAudioAggregateDeviceClockDeviceKey as String: outputDeviceUID,
            kAudioAggregateDeviceSubDeviceListKey as String: [
                [kAudioSubDeviceUIDKey as String: outputDeviceUID]
            ],
            kAudioAggregateDeviceTapListKey as String: [
                [
                    kAudioSubTapUIDKey as String: tapUID,
                    kAudioSubTapDriftCompensationKey as String: true
                ]
            ]
        ]

        var createdAggID = AudioDeviceID(kAudioObjectUnknown)
        let aggStatus = AudioHardwareCreateAggregateDevice(aggDesc as CFDictionary, &createdAggID)
        guard aggStatus == noErr, createdAggID != AudioObjectID(kAudioObjectUnknown) else {
            throw NSError(
                domain: "EquiliserCoreAudio",
                code: Int(aggStatus),
                userInfo: [NSLocalizedDescriptionKey: "Failed to create private Aggregate Device (OSStatus \(aggStatus))."]
            )
        }
        self.aggregateDeviceID = createdAggID

        var aggRate: Float64 = sampleRate
        var rateSize = UInt32(MemoryLayout<Float64>.size)
        var rateAddr = AudioObjectPropertyAddress(
            mSelector: kAudioDevicePropertyNominalSampleRate,
            mScope: kAudioObjectPropertyScopeGlobal,
            mElement: kAudioObjectPropertyElementMain
        )
        if AudioObjectGetPropertyData(createdAggID, &rateAddr, 0, nil, &rateSize, &aggRate) == noErr, aggRate > 8000.0 {
            self.sampleRate = aggRate
            self.volumeGuard = CoreAudioTruePeakLimiter(sampleRate: aggRate)
        }

        self.audioWorkgroup = fetchAudioWorkgroup(for: createdAggID)

        var createdProcID: AudioDeviceIOProcID?
        let procStatus = AudioDeviceCreateIOProcIDWithBlock(&createdProcID, createdAggID, nil) { [weak self] _, inInputData, _, outOutputData, _ in
            guard let self = self else { return }
            self.processAudioCycle(inInputData: inInputData, outOutputData: outOutputData)
        }
        guard procStatus == noErr, let procID = createdProcID else {
            throw NSError(
                domain: "EquiliserCoreAudio",
                code: Int(procStatus),
                userInfo: [NSLocalizedDescriptionKey: "Failed to attach Aggregate Device IOProc (OSStatus \(procStatus))."]
            )
        }
        self.ioProcID = procID

        let startStatus = AudioDeviceStart(createdAggID, procID)
        guard startStatus == noErr else {
            throw NSError(
                domain: "EquiliserCoreAudio",
                code: Int(startStatus),
                userInfo: [NSLocalizedDescriptionKey: "Failed to start Process Tap Aggregate Device (OSStatus \(startStatus))."]
            )
        }
    }

    /// Real-time CoreAudio IOProc callback: zero malloc, zero locks, zero Obj-C calls.
    /// Uses lock-free `vDSP_rmsqv` silence gate (-90 dBFS for 500 ms -> 0 mW zero-copy bypass).
    private func processAudioCycle(
        inInputData: UnsafePointer<AudioBufferList>,
        outOutputData: UnsafeMutablePointer<AudioBufferList>
    ) {
        ioCallbackCount &+= 1
        let inList = UnsafeMutableAudioBufferListPointer(UnsafeMutablePointer(mutating: inInputData))
        let outList = UnsafeMutableAudioBufferListPointer(outOutputData)
        guard outList.count >= 1 else { return }

        guard inList.count >= 1 else {
            zeroOutputBuffers(outList)
            return
        }

        let frames: Int
        if inList.count >= 2,
           let lData = inList[0].mData?.assumingMemoryBound(to: Float.self),
           let rData = inList[1].mData?.assumingMemoryBound(to: Float.self) {
            let count = min(Int(inList[0].mDataByteSize) / MemoryLayout<Float>.size, Self.maxFrames)
            guard count > 0 else {
                zeroOutputBuffers(outList)
                return
            }
            frames = count
            let bytes = frames * MemoryLayout<Float>.size
            memcpy(scratchLeft, lData, bytes)
            memcpy(scratchRight, rData, bytes)
        } else if let data = inList[0].mData?.assumingMemoryBound(to: Float.self) {
            let channels = max(1, Int(inList[0].mNumberChannels))
            let count = min(Int(inList[0].mDataByteSize) / (channels * MemoryLayout<Float>.size), Self.maxFrames)
            guard count > 0 else {
                zeroOutputBuffers(outList)
                return
            }
            frames = count
            if channels >= 2 {
                for i in 0..<frames {
                    scratchLeft[i] = data[i * channels]
                    scratchRight[i] = data[i * channels + 1]
                }
            } else {
                let bytes = frames * MemoryLayout<Float>.size
                memcpy(scratchLeft, data, bytes)
                memcpy(scratchRight, data, bytes)
            }
        } else {
            zeroOutputBuffers(outList)
            return
        }

        // Lock-free vDSP_rmsqv silence gate: suspends biquad DSP, sub-harmonic synth, limiter,
        // and meters after ~500 ms below -90 dBFS; wakes in < 0.1 ms on the first active buffer.
        let isSignalActive = silenceGate.evaluate(
            left: scratchLeft,
            right: scratchRight,
            frameCount: frames,
            sampleRate: sampleRate
        )
        if !isSignalActive {
            zeroOutputBuffers(outList)
            return
        }

        if silenceGate.lastRmsLinear > 0.0001 {
            hasReceivedNonZeroSignal = true
        }

        let handledByCoreV2 = coreDspBridge?.processPlanar(
            left: scratchLeft,
            right: scratchRight,
            frameCount: UInt32(frames)
        ) ?? false
        if !handledByCoreV2 {
            kernel.processStereoInPlace(left: scratchLeft, right: scratchRight, frameCount: frames)
        }
        volumeGuard.process(left: scratchLeft, right: scratchRight, frameCount: frames)

        if outList.count >= 2,
           let lOut = outList[0].mData?.assumingMemoryBound(to: Float.self),
           let rOut = outList[1].mData?.assumingMemoryBound(to: Float.self) {
            let outFrames = min(frames, Int(outList[0].mDataByteSize) / MemoryLayout<Float>.size)
            let bytes = outFrames * MemoryLayout<Float>.size
            memcpy(lOut, scratchLeft, bytes)
            memcpy(rOut, scratchRight, bytes)
        } else if let data = outList[0].mData?.assumingMemoryBound(to: Float.self) {
            let channels = max(1, Int(outList[0].mNumberChannels))
            let outFrames = min(frames, Int(outList[0].mDataByteSize) / (channels * MemoryLayout<Float>.size))
            if channels >= 2 {
                for i in 0..<outFrames {
                    data[i * channels] = scratchLeft[i]
                    data[i * channels + 1] = scratchRight[i]
                }
            } else {
                for i in 0..<outFrames {
                    data[i] = 0.5 * (scratchLeft[i] + scratchRight[i])
                }
            }
        }
    }

    private func zeroOutputBuffers(_ outList: UnsafeMutableAudioBufferListPointer) {
        for idx in 0..<outList.count {
            if let ptr = outList[idx].mData {
                memset(ptr, 0, Int(outList[idx].mDataByteSize))
            }
        }
    }

    func stopAndDispose() {
        if let procID = ioProcID, aggregateDeviceID != AudioObjectID(kAudioObjectUnknown) {
            AudioDeviceStop(aggregateDeviceID, procID)
            AudioDeviceDestroyIOProcID(aggregateDeviceID, procID)
            ioProcID = nil
        }
        if aggregateDeviceID != AudioObjectID(kAudioObjectUnknown) {
            AudioHardwareDestroyAggregateDevice(aggregateDeviceID)
            aggregateDeviceID = AudioObjectID(kAudioObjectUnknown)
        }
        if tapID != AudioObjectID(kAudioObjectUnknown) {
            AudioHardwareDestroyProcessTap(tapID)
            tapID = AudioObjectID(kAudioObjectUnknown)
        }
        audioWorkgroup = nil
    }
}

public struct AudioDeviceDescriptor: Identifiable, Equatable, Sendable {
    public let id: AudioDeviceID
    public let name: String
    public let isInput: Bool
    public let isVirtualLoopback: Bool
    public let isBluetooth: Bool

    public init(
        id: AudioDeviceID,
        name: String,
        isInput: Bool,
        isVirtualLoopback: Bool,
        isBluetooth: Bool
    ) {
        self.id = id
        self.name = name
        self.isInput = isInput
        self.isVirtualLoopback = isVirtualLoopback
        self.isBluetooth = isBluetooth
    }
}

public final class CoreAudioSystemEngine: @unchecked Sendable {

    public static let defaultAutoIdleSilenceThresholdSec: TimeInterval = DspConstants.defaultIdleAutoSuspendSec

    public let kernel = AccelerateDspKernel(sampleRate: 48000.0, externalVolumeGuardEnabled: true)
    public let coreDspBridge = CoreDspBridge(sampleRate: 48000.0, maxBlockSize: 4096, useCoreDspV2: false)
    private let auditionKernel = AccelerateDspKernel(sampleRate: 48000.0)
    public let bluetoothMonitor = MacBluetoothRouteMonitor()
    public let routeDebouncer = RouteSwitchDebouncer(debounceSec: DspConstants.routeSwitchDebounceSec)

    public var useCoreDspV2: Bool {
        get { coreDspBridge.useCoreDspV2 }
        set {
            coreDspBridge.useCoreDspV2 = newValue
            syncParameters(lastAppliedConfig)
        }
    }

    private let engine = AVAudioEngine()
    private let playerNode = AVAudioPlayerNode()
    private var auditionVolumeGuard = CoreAudioTruePeakLimiter(sampleRate: 48000.0)
    private var dspUnitNode: AVAudioUnitEQ?
    private var currentAudioFile: AVAudioFile?
    private var activityToken: NSObjectProtocol?

    private let auditionEngine = AVAudioEngine()
    private let auditionPlayer = AVAudioPlayerNode()

    public private(set) var isPlayingFile: Bool = false
    public private(set) var isPlayingAuditionSample: Bool = false
    public private(set) var isLoopbackRunning: Bool = false
    public private(set) var isUsingNativeProcessTap: Bool = false
    public private(set) var isAutoIdleSleeping: Bool = false
    public private(set) var isSystemSleeping: Bool = false
    public private(set) var loadedTrackName: String?

    public var isSilenceGateSleeping: Bool {
        if #available(macOS 14.2, *), let tap = processTapBridge as? CoreAudioProcessTapBridge {
            return tap.isSilenceGateSleeping
        }
        return kernel.isSilenceGateSleeping
    }

    public var onIdleSleepChanged: (@Sendable (Bool) -> Void)?
    public var onAudioProcessesChanged: (@Sendable () -> Void)?
    public var onTapHealthFailure: (@Sendable (String) -> Void)?
    public var onAudioCapturePermissionRequired: (@Sendable () -> Void)?
    public var onActiveAudioSignalConfirmed: (@Sendable () -> Void)?

    private var onOutputChanged: (@Sendable (ConnectedMacOutput) -> Void)?
    private var propertyListenerBlock: AudioObjectPropertyListenerBlock?
    private var devicesListListenerBlock: AudioObjectPropertyListenerBlock?
    private var sampleRateListenerBlock: AudioObjectPropertyListenerBlock?
    private var listenedSampleRateDeviceId: AudioDeviceID = AudioObjectID(kAudioObjectUnknown)
    private var processListListenerBlock: AudioObjectPropertyListenerBlock?
    private var idleWakeDeviceListenerBlock: AudioObjectPropertyListenerBlock?
    private var idleWakeDeviceId: AudioDeviceID = AudioObjectID(kAudioObjectUnknown)
    private var idleWakeProcessListeners: [AudioObjectID: AudioObjectPropertyListenerBlock] = [:]
    private var idleMonitorTimer: DispatchSourceTimer?
    private var routeDebounceWork: DispatchWorkItem?
    private var wakeRecoveryWork: DispatchWorkItem?
    private var willSleepObserver: NSObjectProtocol?
    private var didWakeObserver: NSObjectProtocol?
    private var wasLoopbackActiveBeforeSystemSleep: Bool = false
    private var tapActivationUptime: TimeInterval = 0.0
    private var zeroSignalWhilePlayingTicks: Int = 0
    private var processTapBridge: AnyObject?
    private var perAppTapBridges: [String: AnyObject] = [:]
    private var lastAppliedConfig: PersistedDspConfig = PersistedDspConfig()
    private var isMixerTapInstalled: Bool = false
    private var adaptiveOffsetsDb: [Double] = Array(repeating: 0.0, count: 10)

    public init(onOutputChanged: (@Sendable (ConnectedMacOutput) -> Void)? = nil) {
        self.onOutputChanged = onOutputChanged
        setupAudioGraph()
        setupAuditionGraph()
        routeDebouncer.reset(committedUID: currentPhysicalOutputUID())
        registerDefaultOutputDeviceListener()
        registerHardwareDevicesListListener()
        registerProcessListListener()
        registerSleepWakeNotifications()
        bluetoothMonitor.onBluetoothStateUpdated = { [weak self] in
            self?.scheduleDebouncedRouteSwitch(force: false)
        }
    }

    deinit {
        shutdownAll()
    }

    // MARK: - Sleep / Wake Resilience (Zero DarkWake / Power Nap Wake-Locks)

    private func registerSleepWakeNotifications() {
        let workspaceCenter = NSWorkspace.shared.notificationCenter
        willSleepObserver = workspaceCenter.addObserver(
            forName: NSWorkspace.willSleepNotification,
            object: nil,
            queue: .main
        ) { [weak self] _ in
            self?.handleSystemWillSleep()
        }
        didWakeObserver = workspaceCenter.addObserver(
            forName: NSWorkspace.didWakeNotification,
            object: nil,
            queue: .main
        ) { [weak self] _ in
            self?.handleSystemDidWake()
        }
    }

    private func unregisterSleepWakeNotifications() {
        let workspaceCenter = NSWorkspace.shared.notificationCenter
        if let obs = willSleepObserver {
            workspaceCenter.removeObserver(obs)
            willSleepObserver = nil
        }
        if let obs = didWakeObserver {
            workspaceCenter.removeObserver(obs)
            didWakeObserver = nil
        }
    }

    /// Cleanly tears down CoreAudio aggregate/tap devices and releases all power assertions
    /// before macOS enters sleep so DarkWake / Power Nap never holds CPU wake-locks.
    public func handleSystemWillSleep() {
        isSystemSleeping = true
        wakeRecoveryWork?.cancel()
        wakeRecoveryWork = nil
        routeDebounceWork?.cancel()
        routeDebounceWork = nil
        processListDebounceWork?.cancel()
        processListDebounceWork = nil

        wasLoopbackActiveBeforeSystemSleep = isLoopbackRunning
        stopOnboardingTestSample()
        stopIdleSilenceMonitor()
        unregisterIdleWakeListeners()
        stopActiveLoopbackBridges()
        unregisterSampleRateListener()
        if engine.isRunning {
            playerNode.pause()
            isPlayingFile = false
            removeMixerTapIfInstalled()
            engine.stop()
        }
        releaseActivityToken()
    }

    /// Cleanly re-attaches CoreAudio process tap after system wake once audio HAL settles.
    public func handleSystemDidWake() {
        isSystemSleeping = false
        wakeRecoveryWork?.cancel()
        let shouldRestore = wasLoopbackActiveBeforeSystemSleep && isLoopbackRunning
        let work = DispatchWorkItem { [weak self] in
            guard let self = self, !self.isSystemSleeping else { return }
            let output = self.inspectCurrentOutput()
            self.routeDebouncer.reset(committedUID: output.deviceUID)
            self.onOutputChanged?(output)

            guard shouldRestore, self.isLoopbackRunning else { return }
            if self.isAutoIdleSleeping {
                if self.hasAnyExternalProcessRunningOutput() {
                    self.wakeFromAutoIdleSleepIfNeeded()
                } else {
                    self.registerIdleWakeListeners()
                }
                return
            }
            if #available(macOS 14.2, *) {
                do {
                    try self.attachActiveProcessTapBridges(config: self.lastAppliedConfig)
                    self.startIdleSilenceMonitor()
                    self.beginLowLatencyActivityIfNeeded()
                } catch {
                    self.isAutoIdleSleeping = true
                    self.registerIdleWakeListeners()
                    self.onIdleSleepChanged?(true)
                }
            }
        }
        wakeRecoveryWork = work
        DispatchQueue.main.asyncAfter(deadline: .now() + 0.35, execute: work)
    }

    // MARK: - 50 ms Debounced Route-Switch Protection

    private func scheduleDebouncedRouteSwitch(force: Bool) {
        guard !isSystemSleeping else { return }
        let now = ProcessInfo.processInfo.systemUptime
        let candidateUID = currentPhysicalOutputUID() ?? inspectCurrentOutput().deviceUID
        let token = routeDebouncer.recordEvent(deviceUID: candidateUID, at: now)

        routeDebounceWork?.cancel()
        let delay = DspConstants.routeSwitchDebounceSec
        let work = DispatchWorkItem { [weak self] in
            guard let self = self, !self.isSystemSleeping else { return }
            let settledNow = ProcessInfo.processInfo.systemUptime
            if self.routeDebouncer.consumeIfSettled(generation: token, at: settledNow, force: force) != nil {
                self.rebindProcessTapIfNeeded(force: force)
            } else {
                let output = self.inspectCurrentOutput()
                if !output.isVirtualLoopback {
                    self.onOutputChanged?(output)
                }
            }
        }
        routeDebounceWork = work
        DispatchQueue.main.asyncAfter(deadline: .now() + delay, execute: work)
    }

    private func setupAudioGraph() {
        engine.attach(playerNode)
        let format = engine.mainMixerNode.outputFormat(forBus: 0)
        let sr = format.sampleRate > 0 ? format.sampleRate : 48000.0
        auditionVolumeGuard = CoreAudioTruePeakLimiter(sampleRate: sr)
        kernel.updateConfig(PersistedDspConfig(), sampleRate: sr)

        let eqNode = AVAudioUnitEQ(numberOfBands: 12)
        engine.attach(eqNode)
        self.dspUnitNode = eqNode

        engine.connect(playerNode, to: eqNode, format: nil)
        engine.connect(eqNode, to: engine.mainMixerNode, format: nil)
    }

    private func setupAuditionGraph() {
        auditionEngine.attach(auditionPlayer)
        auditionEngine.connect(auditionPlayer, to: auditionEngine.mainMixerNode, format: nil)
    }

    private func installMixerTapIfNeeded() {
        guard !isMixerTapInstalled else { return }
        engine.mainMixerNode.installTap(onBus: 0, bufferSize: 512, format: nil) { [weak self] buffer, _ in
            guard let self = self,
                  let chData = buffer.floatChannelData else { return }
            let frames = Int(buffer.frameLength)
            let left = chData[0]
            let right = buffer.format.channelCount > 1 ? chData[1] : chData[0]
            self.kernel.processStereoInPlace(left: left, right: right, frameCount: frames)
            self.auditionVolumeGuard.process(left: left, right: right, frameCount: frames)
        }
        isMixerTapInstalled = true
    }

    private func removeMixerTapIfInstalled() {
        guard isMixerTapInstalled else { return }
        engine.mainMixerNode.removeTap(onBus: 0)
        isMixerTapInstalled = false
    }

    public func setSleepFadeMultiplier(_ multiplier: Double) {
        kernel.setSleepFadeMultiplier(multiplier)
        auditionKernel.setSleepFadeMultiplier(multiplier)
        if #available(macOS 14.2, *) {
            for (_, obj) in perAppTapBridges {
                (obj as? CoreAudioProcessTapBridge)?.kernel.setSleepFadeMultiplier(multiplier)
            }
        }
    }

    public func playOnboardingTestSample(config: PersistedDspConfig, onFinished: (@Sendable () -> Void)? = nil) {
        stopOnboardingTestSample()
        let sr: Double = 48000.0
        guard let format = AVAudioFormat(standardFormatWithSampleRate: sr, channels: 2) else { return }
        let totalFrames = AVAudioFrameCount(sr * 2.5)
        guard let pcm = AVAudioPCMBuffer(pcmFormat: format, frameCapacity: totalFrames),
              let ch = pcm.floatChannelData else { return }
        pcm.frameLength = totalFrames

        let freqs: [(hz: Double, amp: Double, pan: Double)] = [
            (55.00, 0.22, 0.0),
            (110.00, 0.20, -0.15),
            (220.00, 0.14, 0.15),
            (277.18, 0.12, -0.35),
            (329.63, 0.12, 0.35),
            (440.00, 0.11, 0.0),
            (1760.0, 0.06, -0.25),
            (3520.0, 0.04, 0.25),
            (8800.0, 0.025, 0.0)
        ]

        let leftPtr = ch[0]
        let rightPtr = ch[1]
        let invSr = 1.0 / sr
        let duration = Double(totalFrames) * invSr
        for n in 0..<Int(totalFrames) {
            let t = Double(n) * invSr
            let attack = min(1.0, t / 0.08)
            let release = min(1.0, max(0.0, (duration - t) / 0.35))
            let pulse = 0.78 + 0.22 * sin(2.0 * Double.pi * 2.2 * t)
            let env = attack * release * pulse

            var sL = 0.0
            var sR = 0.0
            for comp in freqs {
                let wave = sin(2.0 * Double.pi * comp.hz * t) * comp.amp
                let angle = (comp.pan + 1.0) * (Double.pi * 0.25)
                sL += wave * cos(angle)
                sR += wave * sin(angle)
            }
            leftPtr[n] = Float(sL * env * 0.65)
            rightPtr[n] = Float(sR * env * 0.65)
        }

        auditionKernel.updateConfig(config, sampleRate: sr)
        auditionKernel.processStereoInPlace(left: leftPtr, right: rightPtr, frameCount: Int(totalFrames))

        do {
            if !auditionEngine.isRunning {
                try auditionEngine.start()
            }
            isPlayingAuditionSample = true
            auditionPlayer.scheduleBuffer(pcm, at: nil, options: .interrupts) { [weak self] in
                DispatchQueue.main.async {
                    self?.isPlayingAuditionSample = false
                    onFinished?()
                }
            }
            auditionPlayer.play()
        } catch {
            isPlayingAuditionSample = false
        }
    }

    public func stopOnboardingTestSample() {
        if auditionPlayer.isPlaying {
            auditionPlayer.stop()
        }
        if auditionEngine.isRunning {
            auditionEngine.pause()
        }
        isPlayingAuditionSample = false
    }

    private func effectiveDspConfig(for raw: PersistedDspConfig) -> PersistedDspConfig {
        var effective = raw
        let preset = MacBuiltInPresets.findById(raw.activePresetId)
            ?? raw.customPresets.first(where: { $0.id == raw.activePresetId })
        effective.speakerHighPassHz = preset?.highPassHz ?? 0.0
        if raw.autoGenrePresetMode || raw.aiControlMode != .manualCustom {
            let hasOffset = adaptiveOffsetsDb.contains { abs($0) > 0.01 }
            if hasOffset && effective.bands.count == adaptiveOffsetsDb.count {
                effective.bands = effective.bands.enumerated().map { idx, band in
                    var next = band
                    next.gainDb = min(max(band.gainDb + adaptiveOffsetsDb[idx], -12.0), 12.0)
                    return next
                }
            }
        }
        return effective
    }

    public func applyAdaptiveBandOffsets(_ offsetsDb: [Double], baseConfig: PersistedDspConfig) {
        if offsetsDb.count >= 10 {
            adaptiveOffsetsDb = Array(offsetsDb.prefix(10))
        } else {
            adaptiveOffsetsDb = Array(repeating: 0.0, count: 10)
        }
        if baseConfig.autoGenrePresetMode {
            syncParameters(baseConfig)
        }
    }

    public func clearAdaptiveBandOffsets() {
        adaptiveOffsetsDb = Array(repeating: 0.0, count: 10)
    }

    public func updateCalibrationState(
        targetMorph: MacTargetCurveMorphState? = nil,
        hearingProfile: MacHearingProfile? = nil,
        headTrackingPose: MacHeadTrackingPose? = nil
    ) {
        kernel.updateCalibrationState(
            targetMorph: targetMorph,
            hearingProfile: hearingProfile,
            headTrackingPose: headTrackingPose
        )
        auditionKernel.updateCalibrationState(
            targetMorph: targetMorph,
            hearingProfile: hearingProfile,
            headTrackingPose: headTrackingPose
        )
        if #available(macOS 14.2, *) {
            for (_, obj) in perAppTapBridges {
                (obj as? CoreAudioProcessTapBridge)?.kernel.updateCalibrationState(
                    targetMorph: targetMorph,
                    hearingProfile: hearingProfile,
                    headTrackingPose: headTrackingPose
                )
            }
        }
    }

    public func activeHardwareSampleRateHz() -> Double {
        if #available(macOS 14.2, *), let tap = processTapBridge as? CoreAudioProcessTapBridge, tap.sampleRate > 8000.0 {
            return tap.sampleRate
        }
        if let physicalId = findPhysicalOutputDevice() ?? defaultOutputDeviceId() {
            return nominalSampleRate(for: physicalId)
        }
        return MacHardwareAudioLockController.currentDefaultOutputNominalSampleRateHz()
    }

    public func syncParameters(_ rawConfig: PersistedDspConfig) {
        lastAppliedConfig = rawConfig
        let config = effectiveDspConfig(for: rawConfig)
        coreDspBridge.useCoreDspV2 = config.useCoreDspV2
        let fx = config.studioSpatialFx
        studioDynamicEqEnabled = fx.dynamicEqEnabled
        studioDynamicEqThresholdDb = fx.dynamicEqThresholdDb
        studioSuppressor24BandDepth = fx.suppressor24BandEnabled ? (fx.suppressor24BandDepthPercent / 100.0) : 0.0
        studioMidSideEqEnabled = fx.midSideEqEnabled
        studioMidGainDb = fx.midGainDb
        studioSideGainDb = fx.sideGainDb
        studioAnalogExciterDrive = fx.analogExciterEnabled ? (fx.analogExciterDrivePercent / 100.0) : 0.0
        studioFirConvolverIr = fx.firConvolverEnabled ? fx.firConvolverIrName : "Off (Bypass)"
        studioLinearPhase = fx.linearPhaseEnabled

        let sr: Double
        if #available(macOS 14.2, *), let tap = processTapBridge as? CoreAudioProcessTapBridge {
            sr = tap.sampleRate
        } else {
            let outFormat = engine.outputNode.outputFormat(forBus: 0)
            sr = outFormat.sampleRate > 0 ? outFormat.sampleRate : 48000.0
        }
        kernel.updateConfig(config, sampleRate: sr)
        auditionKernel.updateConfig(config, sampleRate: 48000.0)
        if fx.firConvolverEnabled && !fx.firConvolverIrName.lowercased().hasPrefix("off") {
            let (leftIr, rightIr) = Self.synthesizeStudioImpulseResponse(name: fx.firConvolverIrName, sampleRate: sr)
            coreDspBridge.loadImpulseResponsePcm(left: leftIr, right: rightIr)
        }
        syncCoreDspBridge(config: config)
        if isLoopbackRunning && !isAutoIdleSleeping && !isSystemSleeping {
            syncPerAppTaps(config: rawConfig)
        }

        guard let eqNode = dspUnitNode else { return }
        eqNode.bypass = !config.dspEnabled

        let effPreamp = BiquadTransferMath.effectivePreampDb(
            manualPreampDb: config.preampDb,
            autoPreamp: config.autoPreamp,
            bands: config.bands,
            bassBoostPercent: config.bassBoostPercent,
            autoEqProfileId: config.autoEqProfileId
        )
        eqNode.globalGain = Float(effPreamp)

        if eqNode.bands.count >= 12 {
            let highPassBand = eqNode.bands[0]
            highPassBand.filterType = .highPass
            highPassBand.frequency = Float(max(config.speakerHighPassHz, 20.0))
            highPassBand.bypass = config.speakerHighPassHz <= 20.0 || !config.dspEnabled

            let shelfBand = eqNode.bands[1]
            shelfBand.filterType = .lowShelf
            shelfBand.frequency = 85.0
            shelfBand.bandwidth = 1.0
            shelfBand.gain = Float((min(max(config.bassBoostPercent, 0.0), 100.0) / 100.0) * 9.0)
            shelfBand.bypass = config.bassBoostPercent < 0.5 || !config.dspEnabled

            for i in 0..<10 {
                let hwBand = eqNode.bands[i + 2]
                hwBand.filterType = .parametric
                if i < config.bands.count {
                    let b = config.bands[i]
                    hwBand.frequency = Float(b.frequencyHz)
                    let q = max(b.qFactor, 0.5)
                    let bwOct = (2.0 / log(2.0)) * asinh(1.0 / (2.0 * q))
                    hwBand.bandwidth = Float(min(max(bwOct, 0.15), 3.0))
                    hwBand.gain = Float(b.gainDb)
                    hwBand.bypass = !b.enabled || !config.dspEnabled
                } else {
                    hwBand.bypass = true
                }
            }
        }
    }

    private var studioDynamicEqEnabled: Bool = false
    private var studioDynamicEqThresholdDb: Double = -18.0
    private var studioSuppressor24BandDepth: Double = 0.0
    private var studioMidSideEqEnabled: Bool = false
    private var studioMidGainDb: Double = 0.0
    private var studioSideGainDb: Double = 0.0
    private var studioAnalogExciterDrive: Double = 0.0
    private var studioFirConvolverIr: String = "Off (Bypass)"
    private var studioLinearPhase: Bool = false

    public func updateStudioFx(
        dynamicEqEnabled: Bool,
        dynamicEqThresholdDb: Double = -18.0,
        suppressor24BandDepth: Double,
        midSideEqEnabled: Bool,
        midGainDb: Double = 0.0,
        sideGainDb: Double = 0.0,
        analogExciterDrive: Double,
        firConvolverIr: String,
        linearPhase: Bool = false
    ) {
        studioDynamicEqEnabled = dynamicEqEnabled
        studioDynamicEqThresholdDb = min(max(dynamicEqThresholdDb, -48.0), 0.0)
        studioSuppressor24BandDepth = min(max(suppressor24BandDepth, 0.0), 1.0)
        studioMidSideEqEnabled = midSideEqEnabled
        studioMidGainDb = min(max(midGainDb, -12.0), 12.0)
        studioSideGainDb = min(max(sideGainDb, -12.0), 12.0)
        studioAnalogExciterDrive = min(max(analogExciterDrive, 0.0), 1.0)
        studioFirConvolverIr = firConvolverIr
        studioLinearPhase = linearPhase

        let convolverActive = !firConvolverIr.isEmpty && !firConvolverIr.lowercased().hasPrefix("off")
        var updated = lastAppliedConfig
        updated.studioSpatialFx.dynamicEqEnabled = studioDynamicEqEnabled
        updated.studioSpatialFx.dynamicEqThresholdDb = studioDynamicEqThresholdDb
        updated.studioSpatialFx.suppressor24BandEnabled = studioSuppressor24BandDepth > 0.005
        updated.studioSpatialFx.suppressor24BandDepthPercent = studioSuppressor24BandDepth * 100.0
        updated.studioSpatialFx.midSideEqEnabled = studioMidSideEqEnabled
        updated.studioSpatialFx.midGainDb = studioMidGainDb
        updated.studioSpatialFx.sideGainDb = studioSideGainDb
        updated.studioSpatialFx.analogExciterEnabled = studioAnalogExciterDrive > 0.005
        updated.studioSpatialFx.analogExciterDrivePercent = studioAnalogExciterDrive * 100.0
        updated.studioSpatialFx.firConvolverEnabled = convolverActive
        updated.studioSpatialFx.firConvolverIrName = firConvolverIr
        updated.studioSpatialFx.linearPhaseEnabled = studioLinearPhase
        lastAppliedConfig = updated

        let eff = effectiveDspConfig(for: updated)
        kernel.updateConfig(eff, sampleRate: activeHardwareSampleRateHz())
        auditionKernel.updateConfig(eff, sampleRate: 48000.0)
        if convolverActive {
            let (leftIr, rightIr) = Self.synthesizeStudioImpulseResponse(name: firConvolverIr, sampleRate: activeHardwareSampleRateHz())
            coreDspBridge.loadImpulseResponsePcm(left: leftIr, right: rightIr)
        }

        syncCoreDspBridge(config: eff)
    }

    public static func synthesizeStudioImpulseResponse(name: String, sampleRate: Double) -> ([Float], [Float]) {
        let sr = max(sampleRate, 8000.0)
        let length = 256
        var left = Array(repeating: Float(0.0), count: length)
        var right = Array(repeating: Float(0.0), count: length)
        left[0] = 0.85
        right[0] = 0.85
        let lower = name.lowercased()
        let decayRate: Double
        let stereoSpread: Double
        if lower.contains("hall") || lower.contains("symphony") || lower.contains("cinema") {
            decayRate = 6.5
            stereoSpread = 0.22
        } else if lower.contains("studio") || lower.contains("nearfield") || lower.contains("mastering") {
            decayRate = 18.0
            stereoSpread = 0.08
        } else {
            decayRate = 12.0
            stereoSpread = 0.14
        }
        for i in 1..<length {
            let t = Double(i) / sr
            let env = exp(-t * decayRate * 22.0)
            let tapL = sin(Double(i) * 0.37) * 0.14 * env
            let tapR = cos(Double(i) * 0.41) * (0.14 + stereoSpread * 0.25) * env
            left[i] = Float(tapL)
            right[i] = Float(tapR)
        }
        return (left, right)
    }

    private func syncCoreDspBridge(config: PersistedDspConfig) {
        guard coreDspBridge.isCoreLibraryLoaded else { return }
        var gains10 = Array(repeating: 0.0, count: 10)
        for i in 0..<min(10, config.bands.count) {
            let b = config.bands[i]
            let adaptive = i < adaptiveOffsetsDb.count ? adaptiveOffsetsDb[i] : 0.0
            gains10[i] = b.enabled ? (b.gainDb + adaptive) : 0.0
        }
        let fx = config.studioSpatialFx
        let powerMod = MacDailyPowerModesEngine.computeModifier(
            gaming: config.gamingFpsMode,
            car: config.carMode,
            bike: config.bikeMode
        )
        let exciterDrive = max(studioAnalogExciterDrive, config.fidelityEnhancerPercent / 100.0)
        let exciterMode: Int32 = exciterDrive > 0.01 ? 1 : 0
        for i in 0..<10 {
            gains10[i] = min(max(gains10[i] + powerMod.bandOffsetsDb[i], -15.0), 15.0)
        }
        coreDspBridge.applyParameters(
            bypassed: !config.dspEnabled,
            preampDb: config.preampDb + powerMod.preampTrimDb,
            autoPreamp: config.autoPreamp,
            isoGainsDb: gains10,
            linearPhase: studioLinearPhase || fx.linearPhaseEnabled,
            resonanceDepth: studioSuppressor24BandDepth,
            virtualBassAmount: min(max(config.subBassPunchPercent / 100.0, 0.0), 1.0),
            excursionHpfHz: max(config.speakerHighPassHz, powerMod.highPassOverrideHz ?? 0.0),
            multibandEnabled: config.mbcEnabled,
            loudnessNormEnabled: config.volumeBoostPercent > 100.5,
            targetLufs: -14.0,
            limiterEnabled: config.limiterEnabled || powerMod.gunshotLimiterActive,
            limiterCeilingDbfs: powerMod.gunshotLimiterActive ? min(DspConstants.limiterCeilingDbfs, powerMod.limiterThresholdDbfs) : DspConstants.limiterCeilingDbfs,
            autoLoudnessEnabled: config.nightModeEnabled,
            listeningVolumePct: config.nightModeEnabled ? 25.0 : 80.0,
            exciterMode: exciterMode,
            exciterDrive: exciterDrive,
            exciterMix: exciterDrive > 0.01 ? 0.5 : 0.0,
            bs2bEnabled: config.binaural3dEnabled || fx.bs2bCrossfeedEnabled,
            hrtfEnabled: config.binaural3dEnabled || fx.hrtfEnabled,
            hrtfAzimuthDeg: 0.0,
            hrtfElevationDeg: 0.0
        )
        let convolverEnabled = fx.firConvolverEnabled && !studioFirConvolverIr.isEmpty && !studioFirConvolverIr.lowercased().hasPrefix("off")
        let stereoWidth = min(max(1.0 + (config.virtualizerPercent / 100.0) * 0.65, 0.0), 2.0)
        coreDspBridge.applyStudioFx(
            dynamicEqEnabled: studioDynamicEqEnabled || fx.dynamicEqEnabled,
            dynamicEqThresholdDb: studioDynamicEqThresholdDb,
            midSideEnabled: studioMidSideEqEnabled || fx.midSideEqEnabled,
            midGainDb: studioMidGainDb,
            sideGainDb: studioSideGainDb,
            stereoWidth: stereoWidth,
            monoBassCutoffHz: (studioMidSideEqEnabled || fx.midSideEqEnabled) ? 120.0 : 0.0,
            convolverEnabled: convolverEnabled,
            convolverWet: convolverEnabled ? (fx.firConvolverWetPercent / 100.0) : 0.0,
            convolverGainDb: 0.0
        )
    }

    public func loadAndPlayAudioFile(url: URL, config: PersistedDspConfig) throws {
        stopPlayback()
        let file = try AVAudioFile(forReading: url)
        currentAudioFile = file
        loadedTrackName = url.deletingPathExtension().lastPathComponent

        syncParameters(config)
        installMixerTapIfNeeded()
        if !engine.isRunning {
            try engine.start()
        }

        playerNode.scheduleFile(file, at: nil, completionHandler: nil)
        playerNode.play()
        isPlayingFile = true
        beginLowLatencyActivityIfNeeded()
    }

    public func togglePlayPause() {
        guard currentAudioFile != nil else { return }
        if playerNode.isPlaying {
            playerNode.pause()
            isPlayingFile = false
            removeMixerTapIfInstalled()
            endActivityIfIdle()
        } else {
            installMixerTapIfNeeded()
            if !engine.isRunning {
                try? engine.start()
            }
            playerNode.play()
            isPlayingFile = true
            beginLowLatencyActivityIfNeeded()
        }
    }

    public func stopPlayback() {
        playerNode.stop()
        isPlayingFile = false
        removeMixerTapIfInstalled()
        endActivityIfIdle()
    }

    public func setSystemLoopbackEnabled(_ enabled: Bool, config: PersistedDspConfig) throws {
        if enabled == isLoopbackRunning { return }
        lastAppliedConfig = config

        if enabled {
            guard #available(macOS 14.2, *) else {
                throw NSError(
                    domain: "EquiliserCoreAudio",
                    code: 14,
                    userInfo: [NSLocalizedDescriptionKey: "Requires macOS 14.2 Sonoma or newer for driverless audio processing"]
                )
            }

            removeMixerTapIfInstalled()
            if engine.isRunning {
                playerNode.stop()
                isPlayingFile = false
                engine.stop()
            }

            try attachActiveProcessTapBridges(config: config)
            self.isUsingNativeProcessTap = true
            self.isLoopbackRunning = true
            if isAutoIdleSleeping {
                isAutoIdleSleeping = false
                onIdleSleepChanged?(false)
            }
            startIdleSilenceMonitor()
            beginLowLatencyActivityIfNeeded()
        } else {
            stopIdleSilenceMonitor()
            unregisterIdleWakeListeners()
            stopActiveLoopbackBridges()
            unregisterSampleRateListener()
            if isAutoIdleSleeping {
                isAutoIdleSleeping = false
                onIdleSleepChanged?(false)
            }
            isLoopbackRunning = false
            isUsingNativeProcessTap = false
            endActivityIfIdle()
        }
    }

    @available(macOS 14.2, *)
    public func probeSystemAudioCapturePermissionEntry() {
        if isLoopbackRunning { return }
        var excludeIds: [AudioObjectID] = []
        if let ownObj = translateOwnPidToProcessObject() {
            excludeIds.append(ownObj)
        }
        let tapDesc = CATapDescription(stereoGlobalTapButExcludeProcesses: excludeIds)
        tapDesc.name = "Equiliser System Audio Permission Probe"
        tapDesc.isPrivate = true
        tapDesc.muteBehavior = .unmuted

        var probeTapID = AudioObjectID(kAudioObjectUnknown)
        let status = AudioHardwareCreateProcessTap(tapDesc, &probeTapID)
        if status == noErr, probeTapID != AudioObjectID(kAudioObjectUnknown) {
            AudioHardwareDestroyProcessTap(probeTapID)
        }
    }

    @available(macOS 14.2, *)
    private func attachActiveProcessTapBridges(config: PersistedDspConfig) throws {
        guard let physicalOutputId = findPhysicalOutputDevice(),
              let outputUID = deviceUID(for: physicalOutputId) else {
            throw NSError(
                domain: "EquiliserCoreAudio",
                code: 13,
                userInfo: [NSLocalizedDescriptionKey: "No physical output device (Speakers / Headphones) found."]
            )
        }

        let targetRate = nominalSampleRate(for: physicalOutputId)
        kernel.updateConfig(effectiveDspConfig(for: config), sampleRate: targetRate)

        let myProcId = translateOwnPidToProcessObject() ?? {
            engine.prepare()
            return translateOwnPidToProcessObject()
        }()

        let overriddenProcIds = resolveOverriddenProcessObjectIds(config: config)
        let excludeIds = ((myProcId.map { [$0] } ?? []) + overriddenProcIds)
            .filter { $0 != AudioObjectID(kAudioObjectUnknown) }
        let tap = try CoreAudioProcessTapBridge(
            outputDeviceId: physicalOutputId,
            outputDeviceUID: outputUID,
            excludeProcessObjectIds: excludeIds,
            sampleRate: targetRate,
            kernel: kernel,
            coreDspBridge: coreDspBridge
        )
        self.processTapBridge = tap
        self.routeDebouncer.reset(committedUID: outputUID)
        self.tapActivationUptime = ProcessInfo.processInfo.systemUptime
        self.zeroSignalWhilePlayingTicks = 0
        self.zeroSignalHintSentForCurrentTap = false
        kernel.updateConfig(effectiveDspConfig(for: config), sampleRate: tap.sampleRate)
        registerSampleRateListener(for: physicalOutputId)
        syncPerAppTaps(config: config)
        scheduleTapHealthCheck(for: tap)
    }

    @available(macOS 14.2, *)
    private func scheduleTapHealthCheck(for tap: CoreAudioProcessTapBridge) {
        DispatchQueue.main.asyncAfter(deadline: .now() + 2.5) { [weak self, weak tap] in
            guard let self = self,
                  let tap = tap,
                  self.isLoopbackRunning,
                  !self.isAutoIdleSleeping,
                  !self.isSystemSleeping,
                  (self.processTapBridge as? CoreAudioProcessTapBridge) === tap else { return }
            if tap.ioCallbackCount == 0 {
                try? self.setSystemLoopbackEnabled(false, config: self.lastAppliedConfig)
                self.onTapHealthFailure?("Audio stream callback did not start for this device. Stopped safely so system sound stays unmuted.")
            }
        }
    }

    private func latestTapActivityUptime() -> TimeInterval {
        var latest = max(tapActivationUptime, kernel.lastActiveUptime())
        if #available(macOS 14.2, *) {
            for (_, obj) in perAppTapBridges {
                if let bridge = obj as? CoreAudioProcessTapBridge {
                    latest = max(latest, bridge.kernel.lastActiveUptime())
                }
            }
        }
        return latest
    }

    private func hasAnyExternalProcessRunningOutput() -> Bool {
        guard #available(macOS 14.2, *) else { return false }
        return listActiveAudioProcesses().contains { $0.isRunningOutput }
    }

    private func configuredIdleAutoSuspendSec() -> TimeInterval {
        let mins = max(1, min(120, lastAppliedConfig.idleAutoSuspendMinutes))
        return TimeInterval(mins) * 60.0
    }

    private func startIdleSilenceMonitor() {
        stopIdleSilenceMonitor()
        guard isLoopbackRunning && !isAutoIdleSleeping && !isSystemSleeping else { return }
        let timer = DispatchSource.makeTimerSource(queue: .main)
        timer.schedule(deadline: .now() + 2.0, repeating: 2.0, leeway: .milliseconds(500))
        timer.setEventHandler { [weak self] in
            self?.evaluateAutoIdleSleepTick()
        }
        idleMonitorTimer = timer
        timer.resume()
    }

    private func stopIdleSilenceMonitor() {
        idleMonitorTimer?.cancel()
        idleMonitorTimer = nil
    }

    private var zeroSignalHintSentForCurrentTap: Bool = false

    private func evaluateAutoIdleSleepTick() {
        guard isLoopbackRunning, !isAutoIdleSleeping, !isSystemSleeping else { return }
        let externalPlaying = hasAnyExternalProcessRunningOutput()
        if #available(macOS 14.2, *),
           let bridge = processTapBridge as? CoreAudioProcessTapBridge {
            if bridge.hasReceivedNonZeroSignal {
                if zeroSignalWhilePlayingTicks > 0 || zeroSignalHintSentForCurrentTap {
                    zeroSignalWhilePlayingTicks = 0
                    zeroSignalHintSentForCurrentTap = false
                    onActiveAudioSignalConfirmed?()
                }
            } else if externalPlaying && bridge.ioCallbackCount > 40 {
                zeroSignalWhilePlayingTicks += 1
                if zeroSignalWhilePlayingTicks >= 4 && !zeroSignalHintSentForCurrentTap {
                    zeroSignalHintSentForCurrentTap = true
                    onAudioCapturePermissionRequired?()
                }
            } else {
                zeroSignalWhilePlayingTicks = 0
            }
        }
        guard lastAppliedConfig.idleAutoSuspendEnabled else { return }
        let silentSec = ProcessInfo.processInfo.systemUptime - latestTapActivityUptime()
        let thresholdSec = configuredIdleAutoSuspendSec()
        guard silentSec >= thresholdSec else { return }
        guard !externalPlaying else { return }
        enterAutoIdleSleep()
    }

    private func enterAutoIdleSleep() {
        guard isLoopbackRunning, !isAutoIdleSleeping else { return }
        stopIdleSilenceMonitor()
        stopActiveLoopbackBridges()
        unregisterSampleRateListener()
        releaseActivityToken()
        isAutoIdleSleeping = true
        registerIdleWakeListeners()
        onIdleSleepChanged?(true)
    }

    private func wakeFromAutoIdleSleepIfNeeded() {
        guard isLoopbackRunning, isAutoIdleSleeping, !isSystemSleeping else { return }
        guard hasAnyExternalProcessRunningOutput() else { return }
        unregisterIdleWakeListeners()
        isAutoIdleSleeping = false
        if #available(macOS 14.2, *) {
            do {
                try attachActiveProcessTapBridges(config: lastAppliedConfig)
                beginLowLatencyActivityIfNeeded()
                startIdleSilenceMonitor()
                onIdleSleepChanged?(false)
            } catch {
                isAutoIdleSleeping = true
                registerIdleWakeListeners()
            }
        }
    }

    private func registerIdleWakeListeners() {
        unregisterIdleWakeListeners()
        if let outId = findPhysicalOutputDevice() {
            var addr = AudioObjectPropertyAddress(
                mSelector: kAudioDevicePropertyDeviceIsRunningSomewhere,
                mScope: kAudioObjectPropertyScopeGlobal,
                mElement: kAudioObjectPropertyElementMain
            )
            let block: AudioObjectPropertyListenerBlock = { [weak self] _, _ in
                guard let self = self else { return }
                self.wakeFromAutoIdleSleepIfNeeded()
            }
            idleWakeDeviceListenerBlock = block
            idleWakeDeviceId = outId
            AudioObjectAddPropertyListenerBlock(outId, &addr, DispatchQueue.main, block)
        }
        refreshIdleProcessOutputListeners()
    }

    private func refreshIdleProcessOutputListeners() {
        guard isAutoIdleSleeping, #available(macOS 14.2, *) else { return }
        var listAddr = AudioObjectPropertyAddress(
            mSelector: kAudioHardwarePropertyProcessObjectList,
            mScope: kAudioObjectPropertyScopeGlobal,
            mElement: kAudioObjectPropertyElementMain
        )
        var size: UInt32 = 0
        guard AudioObjectGetPropertyDataSize(
            AudioObjectID(kAudioObjectSystemObject),
            &listAddr,
            0,
            nil,
            &size
        ) == noErr, size > 0 else { return }

        let count = Int(size) / MemoryLayout<AudioObjectID>.size
        var procIds = [AudioObjectID](repeating: AudioObjectID(kAudioObjectUnknown), count: count)
        guard AudioObjectGetPropertyData(
            AudioObjectID(kAudioObjectSystemObject),
            &listAddr,
            0,
            nil,
            &size,
            &procIds
        ) == noErr else { return }

        let ownPid = ProcessInfo.processInfo.processIdentifier
        var validIds = Set<AudioObjectID>()
        var runAddr = AudioObjectPropertyAddress(
            mSelector: kAudioProcessPropertyIsRunningOutput,
            mScope: kAudioObjectPropertyScopeGlobal,
            mElement: kAudioObjectPropertyElementMain
        )

        for objId in procIds where objId != AudioObjectID(kAudioObjectUnknown) {
            guard let pid = processPID(for: objId), pid != ownPid else { continue }
            validIds.insert(objId)
            if idleWakeProcessListeners[objId] == nil {
                let block: AudioObjectPropertyListenerBlock = { [weak self] _, _ in
                    guard let self = self else { return }
                    self.wakeFromAutoIdleSleepIfNeeded()
                }
                if AudioObjectAddPropertyListenerBlock(objId, &runAddr, DispatchQueue.main, block) == noErr {
                    idleWakeProcessListeners[objId] = block
                }
            }
        }

        for (objId, block) in idleWakeProcessListeners where !validIds.contains(objId) {
            AudioObjectRemovePropertyListenerBlock(objId, &runAddr, DispatchQueue.main, block)
            idleWakeProcessListeners.removeValue(forKey: objId)
        }
    }

    private func unregisterIdleWakeListeners() {
        if let block = idleWakeDeviceListenerBlock,
           idleWakeDeviceId != AudioObjectID(kAudioObjectUnknown) {
            var addr = AudioObjectPropertyAddress(
                mSelector: kAudioDevicePropertyDeviceIsRunningSomewhere,
                mScope: kAudioObjectPropertyScopeGlobal,
                mElement: kAudioObjectPropertyElementMain
            )
            AudioObjectRemovePropertyListenerBlock(idleWakeDeviceId, &addr, DispatchQueue.main, block)
        }
        idleWakeDeviceListenerBlock = nil
        idleWakeDeviceId = AudioObjectID(kAudioObjectUnknown)

        if #available(macOS 14.2, *), !idleWakeProcessListeners.isEmpty {
            var runAddr = AudioObjectPropertyAddress(
                mSelector: kAudioProcessPropertyIsRunningOutput,
                mScope: kAudioObjectPropertyScopeGlobal,
                mElement: kAudioObjectPropertyElementMain
            )
            for (objId, block) in idleWakeProcessListeners {
                AudioObjectRemovePropertyListenerBlock(objId, &runAddr, DispatchQueue.main, block)
            }
        }
        idleWakeProcessListeners.removeAll()
    }

    private func stopActiveLoopbackBridges() {
        if #available(macOS 14.2, *) {
            if let tap = processTapBridge as? CoreAudioProcessTapBridge {
                tap.stopAndDispose()
            }
            for (_, obj) in perAppTapBridges {
                (obj as? CoreAudioProcessTapBridge)?.stopAndDispose()
            }
        }
        processTapBridge = nil
        perAppTapBridges.removeAll()
    }

    public func shutdownAll() {
        routeDebounceWork?.cancel()
        routeDebounceWork = nil
        wakeRecoveryWork?.cancel()
        wakeRecoveryWork = nil
        processListDebounceWork?.cancel()
        processListDebounceWork = nil
        unregisterSleepWakeNotifications()
        stopOnboardingTestSample()
        playerNode.stop()
        isPlayingFile = false
        stopIdleSilenceMonitor()
        unregisterIdleWakeListeners()
        stopActiveLoopbackBridges()
        unregisterSampleRateListener()
        isAutoIdleSleeping = false
        isLoopbackRunning = false
        isUsingNativeProcessTap = false
        removeMixerTapIfInstalled()
        if engine.isRunning {
            engine.stop()
        }
        if auditionEngine.isRunning {
            auditionEngine.stop()
        }
        endActivityIfIdle()
        unregisterProcessListListener()
        unregisterHardwareDevicesListListener()
        unregisterDefaultOutputDeviceListener()
    }

    private func beginLowLatencyActivityIfNeeded() {
        guard !isSystemSleeping, activityToken == nil else { return }
        activityToken = ProcessInfo.processInfo.beginActivity(
            options: [.userInitiatedAllowingIdleSystemSleep, .latencyCritical],
            reason: "Equiliser Pro background CoreAudio Process Tap DSP"
        )
    }

    private func endActivityIfIdle() {
        if !isPlayingFile && !isLoopbackRunning {
            removeMixerTapIfInstalled()
            if engine.isRunning {
                engine.stop()
            }
            releaseActivityToken()
        }
    }

    public func releaseActivityToken() {
        if let token = activityToken {
            ProcessInfo.processInfo.endActivity(token)
            activityToken = nil
        }
    }

    public func enforceStrictAppNapWhenSilent(isAudioSignalActive: Bool) {
        if isSystemSleeping || (!isPlayingFile && !isLoopbackRunning) {
            endActivityIfIdle()
        } else if isAudioSignalActive && !isSilenceGateSleeping {
            beginLowLatencyActivityIfNeeded()
        } else {
            releaseActivityToken()
        }
    }

    public func inspectCurrentOutput() -> ConnectedMacOutput {
        var deviceId = AudioDeviceID(0)
        var size = UInt32(MemoryLayout<AudioDeviceID>.size)
        var address = AudioObjectPropertyAddress(
            mSelector: kAudioHardwarePropertyDefaultOutputDevice,
            mScope: kAudioObjectPropertyScopeGlobal,
            mElement: kAudioObjectPropertyElementMain
        )

        let status = AudioObjectGetPropertyData(
            AudioObjectID(kAudioObjectSystemObject),
            &address,
            0,
            nil,
            &size,
            &deviceId
        )
        guard status == noErr, deviceId != kAudioObjectUnknown else {
            return ConnectedMacOutput()
        }

        let name = deviceName(for: deviceId) ?? "MacBook Air Speakers"
        let uid = deviceUID(for: deviceId) ?? "BuiltInSpeakerDevice"
        let transport = transportType(for: deviceId)
        let sampleRate = nominalSampleRate(for: deviceId)
        let lower = name.lowercased()
        let isVirtual = transport == kAudioDeviceTransportTypeVirtual ||
            lower.contains("blackhole") ||
            lower.contains("soundflower") ||
            lower.contains("loopback")

        let profile: MacOutputProfile
        if transport == kAudioDeviceTransportTypeBluetooth ||
            transport == kAudioDeviceTransportTypeBluetoothLE ||
            lower.contains("airpods") ||
            lower.contains("sony") ||
            lower.contains("beats") ||
            lower.contains("sennheiser") ||
            lower.contains("bose") ||
            lower.contains("buds") ||
            lower.contains("nothing") ||
            lower.contains("oneplus") ||
            lower.contains("boat") ||
            lower.contains("airdopes") ||
            lower.contains("rockerz") ||
            lower.contains("jbl") {
            profile = .BLUETOOTH
        } else if transport == kAudioDeviceTransportTypeUSB ||
                    transport == kAudioDeviceTransportTypeThunderbolt ||
                    lower.contains("usb") ||
                    lower.contains("dac") {
            profile = .USB_DAC
        } else if lower.contains("headphone") || lower.contains("external") {
            profile = .WIRED_HEADPHONES
        } else {
            profile = .SPEAKER
        }

        return ConnectedMacOutput(
            profile: profile,
            deviceName: name,
            deviceUID: uid,
            sampleRateHz: sampleRate,
            isVirtualLoopback: isVirtual
        )
    }

    public func listAudioDevices() -> [AudioDeviceDescriptor] {
        var address = AudioObjectPropertyAddress(
            mSelector: kAudioHardwarePropertyDevices,
            mScope: kAudioObjectPropertyScopeGlobal,
            mElement: kAudioObjectPropertyElementMain
        )
        var dataSize: UInt32 = 0
        guard AudioObjectGetPropertyDataSize(
            AudioObjectID(kAudioObjectSystemObject),
            &address,
            0,
            nil,
            &dataSize
        ) == noErr else { return [] }

        let count = Int(dataSize) / MemoryLayout<AudioDeviceID>.size
        var ids = [AudioDeviceID](repeating: 0, count: count)
        guard AudioObjectGetPropertyData(
            AudioObjectID(kAudioObjectSystemObject),
            &address,
            0,
            nil,
            &dataSize,
            &ids
        ) == noErr else { return [] }

        return ids.compactMap { id in
            guard let name = deviceName(for: id) else { return nil }
            let hasInput = channelCount(for: id, scope: kAudioDevicePropertyScopeInput) > 0
            let transport = transportType(for: id)
            let uid = deviceUID(for: id) ?? ""
            let lower = name.lowercased()
            let isVirtual = transport == kAudioDeviceTransportTypeVirtual ||
                transport == kAudioDeviceTransportTypeAggregate ||
                uid.hasPrefix("com.equiliser.dsp.mac.tap.") ||
                lower.contains("equiliser dsp tap") ||
                lower.contains("blackhole") ||
                lower.contains("loopback")
            let isBt = transport == kAudioDeviceTransportTypeBluetooth ||
                transport == kAudioDeviceTransportTypeBluetoothLE
            return AudioDeviceDescriptor(id: id, name: name, isInput: hasInput, isVirtualLoopback: isVirtual, isBluetooth: isBt)
        }
    }

    public func isSystemMicrophoneActiveSomewhere() -> Bool {
        var inputDevId = AudioDeviceID(0)
        var size = UInt32(MemoryLayout<AudioDeviceID>.size)
        var addr = AudioObjectPropertyAddress(
            mSelector: kAudioHardwarePropertyDefaultInputDevice,
            mScope: kAudioObjectPropertyScopeGlobal,
            mElement: kAudioObjectPropertyElementMain
        )
        guard AudioObjectGetPropertyData(
            AudioObjectID(kAudioObjectSystemObject),
            &addr,
            0,
            nil,
            &size,
            &inputDevId
        ) == noErr, inputDevId != kAudioObjectUnknown else {
            return false
        }

        var running: UInt32 = 0
        var runSize = UInt32(MemoryLayout<UInt32>.size)
        var runAddr = AudioObjectPropertyAddress(
            mSelector: kAudioDevicePropertyDeviceIsRunningSomewhere,
            mScope: kAudioObjectPropertyScopeGlobal,
            mElement: kAudioObjectPropertyElementMain
        )
        let status = AudioObjectGetPropertyData(inputDevId, &runAddr, 0, nil, &runSize, &running)
        return status == noErr && running != 0
    }

    public func detectActiveCallProcess(from processes: [AudioAppProcessInfo]? = nil) -> AudioAppProcessInfo? {
        let list = processes ?? listActiveAudioProcesses()
        let micRunning = isSystemMicrophoneActiveSomewhere()

        if let dedicatedCall = list.first(where: { proc in
            KnownMacAppCatalogItem.voipCallBundleIds.contains(proc.bundleId) &&
            (proc.isRunningInput || (proc.isRunningOutput && micRunning))
        }) {
            return dedicatedCall
        }

        if let browserCall = list.first(where: { proc in
            KnownMacAppCatalogItem.browserCallBundleIds.contains(proc.bundleId) &&
            proc.isRunningOutput &&
            (proc.isRunningInput || micRunning)
        }) {
            return browserCall
        }

        if let genericFullDuplex = list.first(where: { $0.isRunningOutput && $0.isRunningInput }) {
            return genericFullDuplex
        }

        return nil
    }

    private func defaultOutputDeviceId() -> AudioDeviceID? {
        var deviceId = AudioDeviceID(0)
        var size = UInt32(MemoryLayout<AudioDeviceID>.size)
        var address = AudioObjectPropertyAddress(
            mSelector: kAudioHardwarePropertyDefaultOutputDevice,
            mScope: kAudioObjectPropertyScopeGlobal,
            mElement: kAudioObjectPropertyElementMain
        )
        let status = AudioObjectGetPropertyData(
            AudioObjectID(kAudioObjectSystemObject),
            &address,
            0,
            nil,
            &size,
            &deviceId
        )
        return (status == noErr && deviceId != kAudioObjectUnknown) ? deviceId : nil
    }

    public func listPhysicalOutputDevices() -> [(uid: String, name: String)] {
        listAudioDevices()
            .filter { !$0.isVirtualLoopback && channelCount(for: $0.id, scope: kAudioDevicePropertyScopeOutput) > 0 }
            .compactMap { dev in
                guard let uid = deviceUID(for: dev.id) else { return nil }
                return (uid: uid, name: dev.name)
            }
    }

    public func currentPhysicalOutputUID() -> String? {
        guard let id = findPhysicalOutputDevice() else { return nil }
        return deviceUID(for: id)
    }

    public func listActiveAudioProcesses() -> [AudioAppProcessInfo] {
        guard #available(macOS 14.2, *) else { return [] }
        var address = AudioObjectPropertyAddress(
            mSelector: kAudioHardwarePropertyProcessObjectList,
            mScope: kAudioObjectPropertyScopeGlobal,
            mElement: kAudioObjectPropertyElementMain
        )
        var size: UInt32 = 0
        guard AudioObjectGetPropertyDataSize(
            AudioObjectID(kAudioObjectSystemObject),
            &address,
            0,
            nil,
            &size
        ) == noErr, size > 0 else {
            return []
        }

        let count = Int(size) / MemoryLayout<AudioObjectID>.size
        var procIds = [AudioObjectID](repeating: AudioObjectID(kAudioObjectUnknown), count: count)
        guard AudioObjectGetPropertyData(
            AudioObjectID(kAudioObjectSystemObject),
            &address,
            0,
            nil,
            &size,
            &procIds
        ) == noErr else {
            return []
        }

        let ownPid = ProcessInfo.processInfo.processIdentifier
        var results: [AudioAppProcessInfo] = []
        for objId in procIds where objId != AudioObjectID(kAudioObjectUnknown) {
            guard let pid = processPID(for: objId), pid != ownPid else { continue }
            let bundleId = processBundleID(for: objId) ?? ""
            let runningOut = processIsRunningOutput(for: objId)
            let runningIn = processIsRunningInput(for: objId)
            let app = NSRunningApplication(processIdentifier: pid)
            let resolvedBundle = !bundleId.isEmpty ? bundleId : (app?.bundleIdentifier ?? "pid.\(pid)")
            let appName = app?.localizedName ?? resolvedBundle
            if runningOut || runningIn || app != nil {
                results.append(AudioAppProcessInfo(
                    id: objId,
                    pid: pid,
                    bundleId: resolvedBundle,
                    name: appName,
                    isRunningOutput: runningOut,
                    isRunningInput: runningIn
                ))
            }
        }
        return results.sorted { lhs, rhs in
            if lhs.isRunningOutput != rhs.isRunningOutput { return lhs.isRunningOutput }
            return lhs.name.localizedCaseInsensitiveCompare(rhs.name) == .orderedAscending
        }
    }

    private func processPID(for processObjectId: AudioObjectID) -> pid_t? {
        var pid: pid_t = 0
        var size = UInt32(MemoryLayout<pid_t>.size)
        var address = AudioObjectPropertyAddress(
            mSelector: kAudioProcessPropertyPID,
            mScope: kAudioObjectPropertyScopeGlobal,
            mElement: kAudioObjectPropertyElementMain
        )
        let status = AudioObjectGetPropertyData(processObjectId, &address, 0, nil, &size, &pid)
        return (status == noErr && pid > 0) ? pid : nil
    }

    private func processBundleID(for processObjectId: AudioObjectID) -> String? {
        var cfBundle: Unmanaged<CFString>?
        var size = UInt32(MemoryLayout<CFString?>.size)
        var address = AudioObjectPropertyAddress(
            mSelector: kAudioProcessPropertyBundleID,
            mScope: kAudioObjectPropertyScopeGlobal,
            mElement: kAudioObjectPropertyElementMain
        )
        let status = withUnsafeMutablePointer(to: &cfBundle) { ptr in
            AudioObjectGetPropertyData(processObjectId, &address, 0, nil, &size, ptr)
        }
        guard status == noErr, let value = cfBundle?.takeRetainedValue() else { return nil }
        return value as String
    }

    private func processIsRunningOutput(for processObjectId: AudioObjectID) -> Bool {
        var isRunning: UInt32 = 0
        var size = UInt32(MemoryLayout<UInt32>.size)
        var address = AudioObjectPropertyAddress(
            mSelector: kAudioProcessPropertyIsRunningOutput,
            mScope: kAudioObjectPropertyScopeGlobal,
            mElement: kAudioObjectPropertyElementMain
        )
        let status = AudioObjectGetPropertyData(processObjectId, &address, 0, nil, &size, &isRunning)
        return status == noErr && isRunning != 0
    }

    private func processIsRunningInput(for processObjectId: AudioObjectID) -> Bool {
        var isRunning: UInt32 = 0
        var size = UInt32(MemoryLayout<UInt32>.size)
        var address = AudioObjectPropertyAddress(
            mSelector: kAudioProcessPropertyIsRunningInput,
            mScope: kAudioObjectPropertyScopeGlobal,
            mElement: kAudioObjectPropertyElementMain
        )
        let status = AudioObjectGetPropertyData(processObjectId, &address, 0, nil, &size, &isRunning)
        return status == noErr && isRunning != 0
    }

    private func effectiveValidOutputDeviceUID(_ rawUID: String?) -> String? {
        guard let uid = rawUID,
              !uid.isEmpty,
              !uid.hasPrefix("com.equiliser.dsp.mac.tap.") else { return nil }
        return findDeviceId(forUID: uid) != nil ? uid : nil
    }

    private func resolveOverriddenProcessObjectIds(config: PersistedDspConfig) -> [AudioObjectID] {
        guard #available(macOS 14.2, *) else { return [] }
        let active = listActiveAudioProcesses()
        var ids: [AudioObjectID] = []
        for proc in active {
            if let rule = config.perAppRules[proc.bundleId] {
                let validCustomOut = effectiveValidOutputDeviceUID(rule.outputDeviceUID) != nil
                if rule.isMuted || abs(rule.volumeMultiplier - 1.0) > 0.02 || validCustomOut || rule.eqPresetId != nil || rule.bypassEq {
                    ids.append(proc.id)
                }
            }
        }
        return ids
    }

    private func syncPerAppTaps(config: PersistedDspConfig) {
        guard #available(macOS 14.2, *), isLoopbackRunning, !isAutoIdleSleeping, !isSystemSleeping else { return }
        let activeProcesses = listActiveAudioProcesses()
        var activeOverriddenKeys = Set<String>()

        for proc in activeProcesses {
            guard let rule = config.perAppRules[proc.bundleId] else { continue }
            let validCustomOut = effectiveValidOutputDeviceUID(rule.outputDeviceUID)
            let needsDedicatedTap = rule.isMuted ||
                abs(rule.volumeMultiplier - 1.0) > 0.02 ||
                validCustomOut != nil ||
                rule.eqPresetId != nil ||
                rule.bypassEq
            guard needsDedicatedTap else { continue }

            activeOverriddenKeys.insert(proc.bundleId)
            let targetUID = validCustomOut ?? currentPhysicalOutputUID()
            guard let uid = targetUID,
                  let outDevId = findDeviceId(forUID: uid) ?? findPhysicalOutputDevice() else { continue }

            var appConfig = effectiveDspConfig(for: config)
            if rule.bypassEq {
                appConfig.dspEnabled = false
            } else if let overridePresetId = rule.eqPresetId,
                      let preset = MacBuiltInPresets.findById(overridePresetId) ?? config.customPresets.first(where: { $0.id == overridePresetId }) {
                appConfig.bands = preset.bands
                appConfig.bassBoostPercent = preset.bassBoostPercent
                appConfig.virtualizerPercent = preset.virtualizerPercent
                appConfig.preampDb = preset.preampDb
            }
            let gain = rule.isMuted ? 0.0 : rule.volumeMultiplier
            let rate = nominalSampleRate(for: outDevId)

            if let existing = perAppTapBridges[proc.bundleId] as? CoreAudioProcessTapBridge,
               existing.outputDeviceUID == uid,
               abs(existing.sampleRate - rate) < 1.0 {
                existing.kernel.updateConfig(appConfig, sampleRate: rate)
                existing.kernel.setOutputGainMultiplier(gain)
            } else {
                (perAppTapBridges[proc.bundleId] as? CoreAudioProcessTapBridge)?.stopAndDispose()
                let appKernel = AccelerateDspKernel(sampleRate: rate, externalVolumeGuardEnabled: true)
                appKernel.updateConfig(appConfig, sampleRate: rate)
                appKernel.setOutputGainMultiplier(gain)
                if let bridge = try? CoreAudioProcessTapBridge(
                    outputDeviceId: outDevId,
                    outputDeviceUID: uid,
                    excludeProcessObjectIds: [],
                    includeProcessObjectIds: [proc.id],
                    sampleRate: rate,
                    kernel: appKernel
                ) {
                    perAppTapBridges[proc.bundleId] = bridge
                }
            }
        }

        for (key, obj) in perAppTapBridges where !activeOverriddenKeys.contains(key) {
            (obj as? CoreAudioProcessTapBridge)?.stopAndDispose()
            perAppTapBridges.removeValue(forKey: key)
        }
    }

    private func findDeviceId(forUID uid: String) -> AudioDeviceID? {
        listAudioDevices().first(where: { deviceUID(for: $0.id) == uid })?.id
    }

    private func isVirtualDevice(_ id: AudioDeviceID) -> Bool {
        let name = (deviceName(for: id) ?? "").lowercased()
        let uid = deviceUID(for: id) ?? ""
        let transport = transportType(for: id)
        return transport == kAudioDeviceTransportTypeVirtual ||
            transport == kAudioDeviceTransportTypeAggregate ||
            uid.hasPrefix("com.equiliser.dsp.mac.tap.") ||
            name.contains("equiliser dsp tap") ||
            name.contains("blackhole") ||
            name.contains("loopback")
    }

    private func findPhysicalOutputDevice() -> AudioDeviceID? {
        if let current = defaultOutputDeviceId(),
           !isVirtualDevice(current),
           channelCount(for: current, scope: kAudioDevicePropertyScopeOutput) > 0 {
            return current
        }
        let physicalOutputs = listAudioDevices().filter {
            !$0.isVirtualLoopback && channelCount(for: $0.id, scope: kAudioDevicePropertyScopeOutput) > 0
        }
        return physicalOutputs.first(where: {
            let lower = $0.name.lowercased()
            return !lower.contains("macbook") && !lower.contains("built-in")
        })?.id ?? physicalOutputs.first?.id
    }

    private func deviceUID(for id: AudioDeviceID) -> String? {
        var address = AudioObjectPropertyAddress(
            mSelector: kAudioDevicePropertyDeviceUID,
            mScope: kAudioObjectPropertyScopeGlobal,
            mElement: kAudioObjectPropertyElementMain
        )
        var cfUid: Unmanaged<CFString>?
        var size = UInt32(MemoryLayout<CFString?>.size)
        let err = withUnsafeMutablePointer(to: &cfUid) { ptr in
            AudioObjectGetPropertyData(id, &address, 0, nil, &size, ptr)
        }
        guard err == noErr, let value = cfUid?.takeRetainedValue() else { return nil }
        return value as String
    }

    private func translateOwnPidToProcessObject() -> AudioObjectID? {
        var pid = ProcessInfo.processInfo.processIdentifier
        var procObj = AudioObjectID(kAudioObjectUnknown)
        var size = UInt32(MemoryLayout<AudioObjectID>.size)
        var address = AudioObjectPropertyAddress(
            mSelector: kAudioHardwarePropertyTranslatePIDToProcessObject,
            mScope: kAudioObjectPropertyScopeGlobal,
            mElement: kAudioObjectPropertyElementMain
        )
        let status = AudioObjectGetPropertyData(
            AudioObjectID(kAudioObjectSystemObject),
            &address,
            UInt32(MemoryLayout<pid_t>.size),
            &pid,
            &size,
            &procObj
        )
        return (status == noErr && procObj != AudioObjectID(kAudioObjectUnknown)) ? procObj : nil
    }

    private func deviceName(for id: AudioDeviceID) -> String? {
        var address = AudioObjectPropertyAddress(
            mSelector: kAudioObjectPropertyName,
            mScope: kAudioObjectPropertyScopeGlobal,
            mElement: kAudioObjectPropertyElementMain
        )
        var cfName: Unmanaged<CFString>?
        var size = UInt32(MemoryLayout<CFString?>.size)
        let err = withUnsafeMutablePointer(to: &cfName) { ptr in
            AudioObjectGetPropertyData(id, &address, 0, nil, &size, ptr)
        }
        guard err == noErr, let value = cfName?.takeRetainedValue() else { return nil }
        return value as String
    }

    private func transportType(for id: AudioDeviceID) -> UInt32 {
        var address = AudioObjectPropertyAddress(
            mSelector: kAudioDevicePropertyTransportType,
            mScope: kAudioObjectPropertyScopeGlobal,
            mElement: kAudioObjectPropertyElementMain
        )
        var transport: UInt32 = 0
        var size = UInt32(MemoryLayout<UInt32>.size)
        AudioObjectGetPropertyData(id, &address, 0, nil, &size, &transport)
        return transport
    }

    private func nominalSampleRate(for id: AudioDeviceID) -> Double {
        var address = AudioObjectPropertyAddress(
            mSelector: kAudioDevicePropertyNominalSampleRate,
            mScope: kAudioObjectPropertyScopeGlobal,
            mElement: kAudioObjectPropertyElementMain
        )
        var rate: Float64 = 48000.0
        var size = UInt32(MemoryLayout<Float64>.size)
        AudioObjectGetPropertyData(id, &address, 0, nil, &size, &rate)
        return rate > 0 ? rate : 48000.0
    }

    private func channelCount(for id: AudioDeviceID, scope: AudioObjectPropertyScope) -> Int {
        var address = AudioObjectPropertyAddress(
            mSelector: kAudioDevicePropertyStreamConfiguration,
            mScope: scope,
            mElement: kAudioObjectPropertyElementMain
        )
        var size: UInt32 = 0
        guard AudioObjectGetPropertyDataSize(id, &address, 0, nil, &size) == noErr, size > 0 else {
            return 0
        }
        let rawPtr = UnsafeMutableRawPointer.allocate(
            byteCount: Int(size),
            alignment: MemoryLayout<AudioBufferList>.alignment
        )
        defer { rawPtr.deallocate() }
        guard AudioObjectGetPropertyData(id, &address, 0, nil, &size, rawPtr) == noErr else {
            return 0
        }
        let bufferList = UnsafeMutableAudioBufferListPointer(rawPtr.assumingMemoryBound(to: AudioBufferList.self))
        return bufferList.reduce(0) { $0 + Int($1.mNumberChannels) }
    }

    private func registerDefaultOutputDeviceListener() {
        var address = AudioObjectPropertyAddress(
            mSelector: kAudioHardwarePropertyDefaultOutputDevice,
            mScope: kAudioObjectPropertyScopeGlobal,
            mElement: kAudioObjectPropertyElementMain
        )
        let block: AudioObjectPropertyListenerBlock = { [weak self] _, _ in
            guard let self = self else { return }
            self.scheduleDebouncedRouteSwitch(force: false)
        }
        propertyListenerBlock = block
        AudioObjectAddPropertyListenerBlock(
            AudioObjectID(kAudioObjectSystemObject),
            &address,
            DispatchQueue.main,
            block
        )
    }

    private func registerHardwareDevicesListListener() {
        var address = AudioObjectPropertyAddress(
            mSelector: kAudioHardwarePropertyDevices,
            mScope: kAudioObjectPropertyScopeGlobal,
            mElement: kAudioObjectPropertyElementMain
        )
        let block: AudioObjectPropertyListenerBlock = { [weak self] _, _ in
            guard let self = self, !self.isSystemSleeping else { return }
            let output = self.inspectCurrentOutput()
            if !output.isVirtualLoopback {
                DispatchQueue.main.async {
                    self.onOutputChanged?(output)
                }
            }
        }
        devicesListListenerBlock = block
        AudioObjectAddPropertyListenerBlock(
            AudioObjectID(kAudioObjectSystemObject),
            &address,
            DispatchQueue.main,
            block
        )
    }

    private func unregisterHardwareDevicesListListener() {
        guard let block = devicesListListenerBlock else { return }
        var address = AudioObjectPropertyAddress(
            mSelector: kAudioHardwarePropertyDevices,
            mScope: kAudioObjectPropertyScopeGlobal,
            mElement: kAudioObjectPropertyElementMain
        )
        AudioObjectRemovePropertyListenerBlock(
            AudioObjectID(kAudioObjectSystemObject),
            &address,
            DispatchQueue.main,
            block
        )
        devicesListListenerBlock = nil
    }

    private func registerSampleRateListener(for deviceId: AudioDeviceID) {
        unregisterSampleRateListener()
        var address = AudioObjectPropertyAddress(
            mSelector: kAudioDevicePropertyNominalSampleRate,
            mScope: kAudioObjectPropertyScopeGlobal,
            mElement: kAudioObjectPropertyElementMain
        )
        let block: AudioObjectPropertyListenerBlock = { [weak self] _, _ in
            guard let self = self else { return }
            self.scheduleDebouncedRouteSwitch(force: true)
        }
        sampleRateListenerBlock = block
        listenedSampleRateDeviceId = deviceId
        AudioObjectAddPropertyListenerBlock(
            deviceId,
            &address,
            DispatchQueue.main,
            block
        )
    }

    private func unregisterSampleRateListener() {
        guard let block = sampleRateListenerBlock,
              listenedSampleRateDeviceId != AudioObjectID(kAudioObjectUnknown) else { return }
        var address = AudioObjectPropertyAddress(
            mSelector: kAudioDevicePropertyNominalSampleRate,
            mScope: kAudioObjectPropertyScopeGlobal,
            mElement: kAudioObjectPropertyElementMain
        )
        AudioObjectRemovePropertyListenerBlock(
            listenedSampleRateDeviceId,
            &address,
            DispatchQueue.main,
            block
        )
        sampleRateListenerBlock = nil
        listenedSampleRateDeviceId = AudioObjectID(kAudioObjectUnknown)
    }

    private var processListDebounceWork: DispatchWorkItem?

    private func registerProcessListListener() {
        guard #available(macOS 14.2, *) else { return }
        var address = AudioObjectPropertyAddress(
            mSelector: kAudioHardwarePropertyProcessObjectList,
            mScope: kAudioObjectPropertyScopeGlobal,
            mElement: kAudioObjectPropertyElementMain
        )
        let block: AudioObjectPropertyListenerBlock = { [weak self] _, _ in
            guard let self = self, !self.isSystemSleeping else { return }
            if self.isAutoIdleSleeping {
                self.refreshIdleProcessOutputListeners()
                self.wakeFromAutoIdleSleepIfNeeded()
            }
            self.processListDebounceWork?.cancel()
            let work = DispatchWorkItem { [weak self] in
                guard let self = self, !self.isSystemSleeping else { return }
                if self.isLoopbackRunning && !self.isAutoIdleSleeping {
                    self.syncPerAppTaps(config: self.lastAppliedConfig)
                }
                self.onAudioProcessesChanged?()
            }
            self.processListDebounceWork = work
            DispatchQueue.main.asyncAfter(deadline: .now() + 0.35, execute: work)
        }
        processListListenerBlock = block
        AudioObjectAddPropertyListenerBlock(
            AudioObjectID(kAudioObjectSystemObject),
            &address,
            DispatchQueue.main,
            block
        )
    }

    private func unregisterProcessListListener() {
        guard #available(macOS 14.2, *), let block = processListListenerBlock else { return }
        var address = AudioObjectPropertyAddress(
            mSelector: kAudioHardwarePropertyProcessObjectList,
            mScope: kAudioObjectPropertyScopeGlobal,
            mElement: kAudioObjectPropertyElementMain
        )
        AudioObjectRemovePropertyListenerBlock(
            AudioObjectID(kAudioObjectSystemObject),
            &address,
            DispatchQueue.main,
            block
        )
        processListListenerBlock = nil
    }

    private func rebindProcessTapIfNeeded(force: Bool) {
        guard !isSystemSleeping else { return }
        let output = inspectCurrentOutput()
        if isLoopbackRunning && isAutoIdleSleeping {
            if hasAnyExternalProcessRunningOutput() {
                wakeFromAutoIdleSleepIfNeeded()
            } else {
                registerIdleWakeListeners()
            }
            DispatchQueue.main.async {
                self.onOutputChanged?(output)
            }
            return
        }
        if #available(macOS 14.2, *),
           isLoopbackRunning,
           isUsingNativeProcessTap,
           !output.isVirtualLoopback,
           let newOutId = findPhysicalOutputDevice() ?? defaultOutputDeviceId(),
           let currentTap = processTapBridge as? CoreAudioProcessTapBridge,
           let newUID = deviceUID(for: newOutId) {
            let newRate = nominalSampleRate(for: newOutId)
            let deviceChanged = currentTap.outputDeviceId != newOutId
            let rateChanged = abs(currentTap.sampleRate - newRate) > 1.0
            if force || deviceChanged || rateChanged {
                currentTap.stopAndDispose()
                processTapBridge = nil
                kernel.updateConfig(effectiveDspConfig(for: lastAppliedConfig), sampleRate: newRate)
                let myProcId = translateOwnPidToProcessObject()
                let overridden = resolveOverriddenProcessObjectIds(config: lastAppliedConfig)
                let excludeIds = ((myProcId.map { [$0] } ?? []) + overridden)
                    .filter { $0 != AudioObjectID(kAudioObjectUnknown) }
                if let rebound = try? CoreAudioProcessTapBridge(
                    outputDeviceId: newOutId,
                    outputDeviceUID: newUID,
                    excludeProcessObjectIds: excludeIds,
                    sampleRate: newRate,
                    kernel: kernel,
                    coreDspBridge: coreDspBridge
                ) {
                    processTapBridge = rebound
                    routeDebouncer.reset(committedUID: newUID)
                    tapActivationUptime = ProcessInfo.processInfo.systemUptime
                    zeroSignalWhilePlayingTicks = 0
                    kernel.updateConfig(effectiveDspConfig(for: lastAppliedConfig), sampleRate: rebound.sampleRate)
                    registerSampleRateListener(for: newOutId)
                    syncPerAppTaps(config: lastAppliedConfig)
                    scheduleTapHealthCheck(for: rebound)
                } else {
                    isLoopbackRunning = false
                    DispatchQueue.main.async {
                        self.onTapHealthFailure?("Audio route changed and process tap could not be recreated.")
                    }
                }
            }
        }
        DispatchQueue.main.async {
            self.onOutputChanged?(output)
        }
    }

    private func unregisterDefaultOutputDeviceListener() {
        guard let block = propertyListenerBlock else { return }
        var address = AudioObjectPropertyAddress(
            mSelector: kAudioHardwarePropertyDefaultOutputDevice,
            mScope: kAudioObjectPropertyScopeGlobal,
            mElement: kAudioObjectPropertyElementMain
        )
        AudioObjectRemovePropertyListenerBlock(
            AudioObjectID(kAudioObjectSystemObject),
            &address,
            DispatchQueue.main,
            block
        )
        propertyListenerBlock = nil
    }
}
