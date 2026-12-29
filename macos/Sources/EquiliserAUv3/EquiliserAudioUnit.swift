import AudioToolbox
import AVFoundation
import EquiliserCore
import Foundation

/// Parameter addresses exposed to DAWs (Logic Pro, GarageBand, Ableton Live, Reaper, MainStage)
/// through the AUv3 `AUParameterTree`.
public enum EquiliserAUParameterAddress: AUParameterAddress, CaseIterable, Sendable {
    case band32Hz = 0
    case band64Hz = 1
    case band125Hz = 2
    case band250Hz = 3
    case band500Hz = 4
    case band1kHz = 5
    case band2kHz = 6
    case band4kHz = 7
    case band8kHz = 8
    case band16kHz = 9
    case preampDb = 100
    case bassBoostPercent = 101
    case virtualizerPercent = 102
    case limiterEnabled = 103
    case bypass = 104

    public var identifier: String {
        switch self {
        case .band32Hz: return "band_32hz"
        case .band64Hz: return "band_64hz"
        case .band125Hz: return "band_125hz"
        case .band250Hz: return "band_250hz"
        case .band500Hz: return "band_500hz"
        case .band1kHz: return "band_1khz"
        case .band2kHz: return "band_2khz"
        case .band4kHz: return "band_4khz"
        case .band8kHz: return "band_8khz"
        case .band16kHz: return "band_16khz"
        case .preampDb: return "preamp_db"
        case .bassBoostPercent: return "bass_boost_pct"
        case .virtualizerPercent: return "virtualizer_pct"
        case .limiterEnabled: return "limiter_enabled"
        case .bypass: return "bypass"
        }
    }

    public var displayName: String {
        switch self {
        case .band32Hz: return "32 Hz"
        case .band64Hz: return "64 Hz"
        case .band125Hz: return "125 Hz"
        case .band250Hz: return "250 Hz"
        case .band500Hz: return "500 Hz"
        case .band1kHz: return "1 kHz"
        case .band2kHz: return "2 kHz"
        case .band4kHz: return "4 kHz"
        case .band8kHz: return "8 kHz"
        case .band16kHz: return "16 kHz"
        case .preampDb: return "Preamp"
        case .bassBoostPercent: return "Bass Boost"
        case .virtualizerPercent: return "Spatial Width"
        case .limiterEnabled: return "True-Peak Limiter"
        case .bypass: return "Bypass"
        }
    }
}

/// Pre-allocated, lock-free real-time render context captured by `internalRenderBlock`.
/// Avoids capturing `AUAudioUnit` (`self`) or performing any heap allocation / Obj-C messaging on the RT audio thread.
private final class EquiliserAUv3RenderContext: @unchecked Sendable {
    let kernel: AccelerateDspKernel
    let maxFrames: Int
    let scratchLeft: UnsafeMutablePointer<Float>
    let scratchRight: UnsafeMutablePointer<Float>

    init(sampleRate: Double, maxFrames: Int) {
        self.kernel = AccelerateDspKernel(sampleRate: sampleRate)
        self.maxFrames = max(512, maxFrames)
        self.scratchLeft = UnsafeMutablePointer<Float>.allocate(capacity: self.maxFrames)
        self.scratchRight = UnsafeMutablePointer<Float>.allocate(capacity: self.maxFrames)
        self.scratchLeft.initialize(repeating: 0.0, count: self.maxFrames)
        self.scratchRight.initialize(repeating: 0.0, count: self.maxFrames)
    }

    deinit {
        scratchLeft.deinitialize(count: maxFrames)
        scratchRight.deinitialize(count: maxFrames)
        scratchLeft.deallocate()
        scratchRight.deallocate()
    }

    @inline(__always)
    func processBufferList(_ abl: UnsafeMutablePointer<AudioBufferList>, frameCount: Int) {
        let count = min(frameCount, maxFrames)
        guard count > 0 else { return }
        let buffers = UnsafeMutableAudioBufferListPointer(abl)
        guard buffers.count >= 1 else { return }

        if buffers.count >= 2,
           let leftPtr = buffers[0].mData?.assumingMemoryBound(to: Float.self),
           let rightPtr = buffers[1].mData?.assumingMemoryBound(to: Float.self) {
            kernel.processStereoInPlace(left: leftPtr, right: rightPtr, frameCount: count)
            return
        }

        // Mono fallback: duplicate mono channel into scratch stereo, process, and write left channel back.
        if let monoPtr = buffers[0].mData?.assumingMemoryBound(to: Float.self) {
            scratchLeft.update(from: monoPtr, count: count)
            scratchRight.update(from: monoPtr, count: count)
            kernel.processStereoInPlace(left: scratchLeft, right: scratchRight, frameCount: count)
            monoPtr.update(from: scratchLeft, count: count)
        }
    }
}

/// Production AUv3 Audio Unit (`aufx` / `eqpr` / `EqPr`) for macOS DAW hosts and AVAudioEngine chains.
/// Wraps the real-time 64-bit Apple Accelerate `AccelerateDspKernel` with lock-free parameter snapshots.
public final class EquiliserAudioUnit: AUAudioUnit, @unchecked Sendable {

    public static let componentDescription = AudioComponentDescription(
        componentType: kAudioUnitType_Effect,
        componentSubType: FourCharCode("eqpr"),
        componentManufacturer: FourCharCode("EqPr"),
        componentFlags: 0,
        componentFlagsMask: 0
    )

    private var _inputBusses: AUAudioUnitBusArray!
    private var _outputBusses: AUAudioUnitBusArray!
    private var inputBus: AUAudioUnitBus!
    private var outputBus: AUAudioUnitBus!
    private var _parameterTree: AUParameterTree!

    private let renderContext: EquiliserAUv3RenderContext
    private var configSnapshot: PersistedDspConfig
    private var sampleRate: Double = 48_000.0
    private var inputBufferStorage: AVAudioPCMBuffer?

    public override init(
        componentDescription: AudioComponentDescription,
        options: AudioComponentInstantiationOptions = []
    ) throws {
        let initialConfig = PersistedDspConfig()
        self.configSnapshot = initialConfig
        self.renderContext = EquiliserAUv3RenderContext(sampleRate: 48_000.0, maxFrames: 4096)
        try super.init(componentDescription: componentDescription, options: options)

        guard let defaultFormat = AVAudioFormat(standardFormatWithSampleRate: 48_000.0, channels: 2) else {
            throw NSError(
                domain: "com.equiliser.dsp.auv3",
                code: -1,
                userInfo: [NSLocalizedDescriptionKey: "Unable to initialize stereo 48 kHz AUv3 bus format."]
            )
        }

        inputBus = try AUAudioUnitBus(format: defaultFormat)
        outputBus = try AUAudioUnitBus(format: defaultFormat)
        inputBus.maximumChannelCount = 2
        outputBus.maximumChannelCount = 2

        _inputBusses = AUAudioUnitBusArray(audioUnit: self, busType: .input, busses: [inputBus])
        _outputBusses = AUAudioUnitBusArray(audioUnit: self, busType: .output, busses: [outputBus])

        _parameterTree = buildParameterTree()
        maximumFramesToRender = 4096
        renderContext.kernel.updateConfig(configSnapshot, sampleRate: sampleRate)
    }

    public override var inputBusses: AUAudioUnitBusArray { _inputBusses }
    public override var outputBusses: AUAudioUnitBusArray { _outputBusses }
    public override var parameterTree: AUParameterTree? {
        get { _parameterTree }
        set {
            if let tree = newValue {
                _parameterTree = tree
            }
        }
    }

    public override var canProcessInPlace: Bool { true }
    public override var latency: TimeInterval { 64.0 / max(sampleRate, 8_000.0) }
    public override var tailTime: TimeInterval { 0.020 }

    public override func allocateRenderResources() throws {
        try super.allocateRenderResources()
        let format = outputBus.format
        sampleRate = max(format.sampleRate, 8_000.0)
        let cap = AVAudioFrameCount(max(512, Int(maximumFramesToRender)))
        inputBufferStorage = AVAudioPCMBuffer(pcmFormat: format, frameCapacity: cap)
        renderContext.kernel.updateConfig(configSnapshot, sampleRate: sampleRate)
    }

    public override func deallocateRenderResources() {
        inputBufferStorage = nil
        super.deallocateRenderResources()
    }

    /// Real-time render block: ZERO heap allocations, ZERO mutexes, ZERO Obj-C/Swift ARC calls on audio thread.
    public override var internalRenderBlock: AUInternalRenderBlock {
        let context = renderContext
        let pullBuffer = inputBufferStorage
        return { actionFlags, timestamp, frameCount, _, outputData, _, pullInputBlock in
            guard let pull = pullInputBlock else {
                return kAudioUnitErr_NoConnection
            }

            var pullFlags = AudioUnitRenderActionFlags(rawValue: 0)
            let renderTarget: UnsafeMutablePointer<AudioBufferList>
            if let storage = pullBuffer,
               outputData.pointee.mBuffers.mData == nil {
                renderTarget = storage.mutableAudioBufferList
            } else {
                renderTarget = outputData
            }

            let status = pull(&pullFlags, timestamp, frameCount, 0, renderTarget)
            guard status == noErr else { return status }

            if renderTarget != outputData {
                let srcList = UnsafeMutableAudioBufferListPointer(renderTarget)
                let dstList = UnsafeMutableAudioBufferListPointer(outputData)
                let chCount = min(srcList.count, dstList.count)
                for ch in 0..<chCount {
                    dstList[ch].mData = srcList[ch].mData
                    dstList[ch].mDataByteSize = srcList[ch].mDataByteSize
                }
            }

            if !actionFlags.pointee.contains(.unitRenderAction_OutputIsSilence) {
                context.processBufferList(outputData, frameCount: Int(frameCount))
            }
            return noErr
        }
    }

    /// Programmatically apply a full Equiliser Pro preset/config into the AUv3 DSP kernel.
    public func applyConfig(_ newConfig: PersistedDspConfig) {
        configSnapshot = newConfig
        renderContext.kernel.updateConfig(newConfig, sampleRate: sampleRate)
    }

    private func buildParameterTree() -> AUParameterTree {
        var params: [AUParameter] = []

        for idx in 0..<10 {
            if let addr = EquiliserAUParameterAddress(rawValue: AUParameterAddress(idx)) {
                let p = AUParameterTree.createParameter(
                    withIdentifier: addr.identifier,
                    name: addr.displayName,
                    address: addr.rawValue,
                    min: -15.0,
                    max: 15.0,
                    unit: .decibels,
                    unitName: "dB",
                    flags: [.flag_IsReadable, .flag_IsWritable, .flag_CanRamp],
                    valueStrings: nil,
                    dependentParameters: nil
                )
                p.value = 0.0
                params.append(p)
            }
        }

        let preamp = AUParameterTree.createParameter(
            withIdentifier: EquiliserAUParameterAddress.preampDb.identifier,
            name: EquiliserAUParameterAddress.preampDb.displayName,
            address: EquiliserAUParameterAddress.preampDb.rawValue,
            min: -12.0,
            max: 12.0,
            unit: .decibels,
            unitName: "dB",
            flags: [.flag_IsReadable, .flag_IsWritable],
            valueStrings: nil,
            dependentParameters: nil
        )
        preamp.value = 0.0
        params.append(preamp)

        let bass = AUParameterTree.createParameter(
            withIdentifier: EquiliserAUParameterAddress.bassBoostPercent.identifier,
            name: EquiliserAUParameterAddress.bassBoostPercent.displayName,
            address: EquiliserAUParameterAddress.bassBoostPercent.rawValue,
            min: 0.0,
            max: 100.0,
            unit: .percent,
            unitName: "%",
            flags: [.flag_IsReadable, .flag_IsWritable],
            valueStrings: nil,
            dependentParameters: nil
        )
        bass.value = 0.0
        params.append(bass)

        let virtualizer = AUParameterTree.createParameter(
            withIdentifier: EquiliserAUParameterAddress.virtualizerPercent.identifier,
            name: EquiliserAUParameterAddress.virtualizerPercent.displayName,
            address: EquiliserAUParameterAddress.virtualizerPercent.rawValue,
            min: 0.0,
            max: 100.0,
            unit: .percent,
            unitName: "%",
            flags: [.flag_IsReadable, .flag_IsWritable],
            valueStrings: nil,
            dependentParameters: nil
        )
        virtualizer.value = 0.0
        params.append(virtualizer)

        let limiter = AUParameterTree.createParameter(
            withIdentifier: EquiliserAUParameterAddress.limiterEnabled.identifier,
            name: EquiliserAUParameterAddress.limiterEnabled.displayName,
            address: EquiliserAUParameterAddress.limiterEnabled.rawValue,
            min: 0.0,
            max: 1.0,
            unit: .boolean,
            unitName: nil,
            flags: [.flag_IsReadable, .flag_IsWritable],
            valueStrings: nil,
            dependentParameters: nil
        )
        limiter.value = 1.0
        params.append(limiter)

        let bypass = AUParameterTree.createParameter(
            withIdentifier: EquiliserAUParameterAddress.bypass.identifier,
            name: EquiliserAUParameterAddress.bypass.displayName,
            address: EquiliserAUParameterAddress.bypass.rawValue,
            min: 0.0,
            max: 1.0,
            unit: .boolean,
            unitName: nil,
            flags: [.flag_IsReadable, .flag_IsWritable],
            valueStrings: nil,
            dependentParameters: nil
        )
        bypass.value = 0.0
        params.append(bypass)

        let tree = AUParameterTree.createTree(withChildren: params)
        tree.implementorValueObserver = { [weak self] param, value in
            guard let self else { return }
            self.handleParameterChange(address: param.address, value: value)
        }
        tree.implementorValueProvider = { [weak self] param in
            guard let self else { return 0.0 }
            return self.currentParameterValue(address: param.address)
        }
        return tree
    }

    private func handleParameterChange(address: AUParameterAddress, value: AUValue) {
        guard let key = EquiliserAUParameterAddress(rawValue: address) else { return }
        switch key {
        case .band32Hz, .band64Hz, .band125Hz, .band250Hz, .band500Hz,
             .band1kHz, .band2kHz, .band4kHz, .band8kHz, .band16kHz:
            let idx = Int(address)
            if idx >= 0 && idx < configSnapshot.bands.count {
                configSnapshot.bands[idx].gainDb = Double(max(-15.0, min(15.0, value)))
            }
        case .preampDb:
            configSnapshot.preampDb = Double(max(-12.0, min(12.0, value)))
        case .bassBoostPercent:
            configSnapshot.bassBoostPercent = Double(max(0.0, min(100.0, value)))
        case .virtualizerPercent:
            configSnapshot.virtualizerPercent = Double(max(0.0, min(100.0, value)))
        case .limiterEnabled:
            configSnapshot.limiterEnabled = value >= 0.5
        case .bypass:
            configSnapshot.dspEnabled = value < 0.5
        }
        renderContext.kernel.updateConfig(configSnapshot, sampleRate: sampleRate)
    }

    private func currentParameterValue(address: AUParameterAddress) -> AUValue {
        guard let key = EquiliserAUParameterAddress(rawValue: address) else { return 0.0 }
        switch key {
        case .band32Hz, .band64Hz, .band125Hz, .band250Hz, .band500Hz,
             .band1kHz, .band2kHz, .band4kHz, .band8kHz, .band16kHz:
            let idx = Int(address)
            return idx < configSnapshot.bands.count ? AUValue(configSnapshot.bands[idx].gainDb) : 0.0
        case .preampDb:
            return AUValue(configSnapshot.preampDb)
        case .bassBoostPercent:
            return AUValue(configSnapshot.bassBoostPercent)
        case .virtualizerPercent:
            return AUValue(configSnapshot.virtualizerPercent)
        case .limiterEnabled:
            return configSnapshot.limiterEnabled ? 1.0 : 0.0
        case .bypass:
            return configSnapshot.dspEnabled ? 0.0 : 1.0
        }
    }
}

/// Registers the Equiliser Pro AUv3 effect component in-process for local DAW / AVAudioEngine hosting.
public enum EquiliserAUv3Registry: Sendable {
    public static func registerInProcess() {
        AUAudioUnit.registerSubclass(
            EquiliserAudioUnit.self,
            as: EquiliserAudioUnit.componentDescription,
            name: "Equiliser Pro: Studio EQ",
            version: 0x0001_0100
        )
    }
}

private extension FourCharCode {
    init(_ string: String) {
        var result: FourCharCode = 0
        for byte in string.utf8.prefix(4) {
            result = (result << 8) | FourCharCode(byte)
        }
        self = result
    }
}
