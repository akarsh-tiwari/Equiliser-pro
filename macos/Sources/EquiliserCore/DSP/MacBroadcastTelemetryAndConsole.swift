import Foundation
import Combine

// MARK: - Broadcast Metering & Roon-Style Signal-Chain Telemetry (EquiliserCore)

public struct MacBroadcastMeterSnapshot: Equatable, Sendable {
    public var momentaryLufs: Double
    public var shortTermLufs: Double
    public var truePeakDbtp: Double
    public var gainReductionDb: Double
    public var peakDbfs: Double
    public var isClipping: Bool
    public var dynamicRangeDb: Double
    public var phaseCorrelation: Double
    public var isActive: Bool

    public init(
        momentaryLufs: Double = -60.0,
        shortTermLufs: Double = -60.0,
        truePeakDbtp: Double = -60.0,
        gainReductionDb: Double = 0.0,
        peakDbfs: Double = -60.0,
        isClipping: Bool = false,
        dynamicRangeDb: Double = 0.0,
        phaseCorrelation: Double = 1.0,
        isActive: Bool = false
    ) {
        self.momentaryLufs = momentaryLufs
        self.shortTermLufs = shortTermLufs
        self.truePeakDbtp = truePeakDbtp
        self.gainReductionDb = gainReductionDb
        self.peakDbfs = peakDbfs
        self.isClipping = isClipping
        self.dynamicRangeDb = dynamicRangeDb
        self.phaseCorrelation = phaseCorrelation
        self.isActive = isActive
    }
}

public struct MacSignalChainTelemetry: Equatable, Sendable {
    public var sourceAppName: String
    public var formatBadge: String
    public var sampleRateKhz: Double
    public var bitDepth: Int
    public var losslessTag: String
    public var dspStageLabel: String
    public var latencyMs: Double
    public var limiterHeadroomDbtp: Double
    public var outputCodecLabel: String
    public var isBitPerfectLossless: Bool

    public init(
        sourceAppName: String = "macOS CoreAudio Mix",
        formatBadge: String = "48 kHz / 32-bit Float PCM",
        sampleRateKhz: Double = 48.0,
        bitDepth: Int = 32,
        losslessTag: String = "FLAC / PCM",
        dspStageLabel: String = "64-bit Core DSP",
        latencyMs: Double = 2.6,
        limiterHeadroomDbtp: Double = -0.5,
        outputCodecLabel: String = "Built-in Speakers",
        isBitPerfectLossless: Bool = true
    ) {
        self.sourceAppName = sourceAppName
        self.formatBadge = formatBadge
        self.sampleRateKhz = sampleRateKhz
        self.bitDepth = bitDepth
        self.losslessTag = losslessTag
        self.dspStageLabel = dspStageLabel
        self.latencyMs = latencyMs
        self.limiterHeadroomDbtp = limiterHeadroomDbtp
        self.outputCodecLabel = outputCodecLabel
        self.isBitPerfectLossless = isBitPerfectLossless
    }
}

public final class MacBroadcastTelemetryEngine {
    private var shortTermEnergyWindow: [Double] = []
    private var smoothedMomentaryLufs: Double = -60.0
    private var smoothedTruePeakDbtp: Double = -60.0
    private var smoothedGrDb: Double = 0.0
    private var smoothedPhase: Double = 1.0
    private var smoothedDrDb: Double = 0.0

    public init() {}

    public func reset() {
        shortTermEnergyWindow.removeAll(keepingCapacity: true)
        smoothedMomentaryLufs = -60.0
        smoothedTruePeakDbtp = -60.0
        smoothedGrDb = 0.0
        smoothedPhase = 1.0
        smoothedDrDb = 0.0
    }

    public func computeMeters(
        subBassLevel: Double,
        vocalMidLevel: Double,
        highShimmerLevel: Double,
        overallRms: Double,
        peakLinear: Double,
        dspEnabled: Bool,
        limiterEnabled: Bool,
        volumeBoostPercent: Double,
        binaural3dEnabled: Bool,
        virtualizerPercent: Double,
        karaokeEnabled: Bool,
        isAudioActive: Bool
    ) -> MacBroadcastMeterSnapshot {
        if !isAudioActive && overallRms < 0.002 {
            smoothedMomentaryLufs = smoothedMomentaryLufs * 0.85 + (-60.0) * 0.15
            smoothedTruePeakDbtp = smoothedTruePeakDbtp * 0.85 + (-60.0) * 0.15
            smoothedGrDb *= 0.7
            return MacBroadcastMeterSnapshot(
                momentaryLufs: smoothedMomentaryLufs,
                shortTermLufs: smoothedMomentaryLufs,
                truePeakDbtp: smoothedTruePeakDbtp,
                gainReductionDb: smoothedGrDb,
                peakDbfs: smoothedTruePeakDbtp,
                isClipping: false,
                dynamicRangeDb: 0.0,
                phaseCorrelation: 1.0,
                isActive: false
            )
        }

        let kWeightedEnergy = max(
            1e-7,
            subBassLevel * subBassLevel * 0.58 +
                vocalMidLevel * vocalMidLevel * 1.18 +
                highShimmerLevel * highShimmerLevel * 1.48 +
                overallRms * overallRms * 0.90
        )
        let momentaryRaw = min(max(-0.691 + 10.0 * log10(kWeightedEnergy), -60.0), -3.0)
        smoothedMomentaryLufs = smoothedMomentaryLufs * 0.65 + momentaryRaw * 0.35

        shortTermEnergyWindow.append(kWeightedEnergy)
        if shortTermEnergyWindow.count > 30 {
            shortTermEnergyWindow.removeFirst()
        }
        let avgEnergy = max(1e-7, shortTermEnergyWindow.reduce(0.0, +) / Double(max(1, shortTermEnergyWindow.count)))
        let shortTermLufs = min(max(-0.691 + 10.0 * log10(avgEnergy), -60.0), -3.0)

        let safePeak = min(max(max(peakLinear, overallRms * 1.38), 1e-5), 2.0)
        let boostDb = volumeBoostPercent > 100.0 ? 20.0 * log10(volumeBoostPercent / 100.0) : 0.0
        let rawPreLimitDbfs = 20.0 * log10(safePeak) + boostDb
        var grDb = 0.0
        if dspEnabled && limiterEnabled {
            let over = rawPreLimitDbfs - DspConstants.limiterCeilingDbfs
            if over > 0.0 {
                grDb = -over * 0.95
            }
        }
        smoothedGrDb = smoothedGrDb * 0.55 + min(max(grDb, -24.0), 0.0) * 0.45

        let peakDbfs = min(max(rawPreLimitDbfs + smoothedGrDb, -60.0), 0.8)
        let truePeakDbtp = min(max(peakDbfs + 0.25, -60.0), 1.2)
        smoothedTruePeakDbtp = max(truePeakDbtp, smoothedTruePeakDbtp * 0.80 + truePeakDbtp * 0.20)
        let isClipping = (!limiterEnabled && truePeakDbtp > -0.1) || truePeakDbtp > 0.1

        let rmsDbfs = min(max(20.0 * log10(max(overallRms, 1e-5)), -60.0), 0.0)
        let rawDr = min(max(peakDbfs - rmsDbfs, 1.5), 22.0)
        smoothedDrDb = smoothedDrDb * 0.78 + rawDr * 0.22

        var decorr = 0.10
        if dspEnabled {
            decorr += (min(max(virtualizerPercent, 0.0), 100.0) / 100.0) * 0.34
            if binaural3dEnabled { decorr += 0.36 }
            if karaokeEnabled { decorr += 0.85 }
        }
        let targetPhase = min(max(1.0 - decorr, -1.0), 1.0)
        smoothedPhase = smoothedPhase * 0.72 + targetPhase * 0.28

        return MacBroadcastMeterSnapshot(
            momentaryLufs: smoothedMomentaryLufs,
            shortTermLufs: shortTermLufs,
            truePeakDbtp: smoothedTruePeakDbtp,
            gainReductionDb: smoothedGrDb,
            peakDbfs: peakDbfs,
            isClipping: isClipping,
            dynamicRangeDb: smoothedDrDb,
            phaseCorrelation: smoothedPhase,
            isActive: true
        )
    }

    public func buildSignalChain(
        sourceAppName: String,
        sampleRateHz: Double,
        dspEnabled: Bool,
        outputName: String,
        isBluetooth: Bool,
        isUsbOrWired: Bool,
        meters: MacBroadcastMeterSnapshot
    ) -> MacSignalChainTelemetry {
        let khz = max(44.1, sampleRateHz / 1000.0)
        let isHiRes = khz >= 88.2 || isUsbOrWired
        let losslessTag: String
        if khz >= 176.4 {
            losslessTag = "DSD / Hi-Res FLAC"
        } else if isHiRes {
            losslessTag = "FLAC Lossless"
        } else {
            losslessTag = "PCM Float32"
        }
        let formatBadge = String(format: "%.0f kHz / 32-bit %@", khz, losslessTag)
        let latencyMs = dspEnabled ? (isBluetooth ? 6.4 : (isUsbOrWired ? 1.8 : 2.6)) : 0.0
        let outputCodec: String
        if isBluetooth {
            outputCodec = "BT AAC / aptX (\(outputName))"
        } else if isUsbOrWired {
            outputCodec = "USB-C / Hi-Fi DAC (\(outputName))"
        } else {
            outputCodec = outputName
        }
        let headroom = meters.isActive ? min(DspConstants.limiterCeilingDbfs, meters.truePeakDbtp) : DspConstants.limiterCeilingDbfs

        return MacSignalChainTelemetry(
            sourceAppName: sourceAppName.isEmpty ? "macOS CoreAudio Mix" : sourceAppName,
            formatBadge: formatBadge,
            sampleRateKhz: khz,
            bitDepth: 32,
            losslessTag: losslessTag,
            dspStageLabel: dspEnabled ? "64-bit Core DSP" : "True Bypass",
            latencyMs: latencyMs,
            limiterHeadroomDbtp: headroom,
            outputCodecLabel: outputCodec,
            isBitPerfectLossless: !isBluetooth
        )
    }
}

// MARK: - Pro Studio Console Controller (Undo/Redo, Band Lock, PEQ/Graphic, A/B/C/D Crossfade, Hold-to-Bypass)

public enum MacConsoleSlot: String, CaseIterable, Identifiable, Sendable {
    case a = "A"
    case b = "B"
    case c = "C"
    case d = "D"

    public var id: String { rawValue }
}

public enum MacStudioAiMode: String, CaseIterable, Identifiable, Sendable {
    case autoPilot = "Auto-Pilot"
    case manualCustom = "Manual"
    case hybridGuided = "Hybrid AI"

    public var id: String { rawValue }
}

public struct MacEqUndoState: Equatable, Sendable {
    public var bands: [EqBandConfig]
    public var preampDb: Double

    public init(bands: [EqBandConfig], preampDb: Double) {
        self.bands = bands
        self.preampDb = preampDb
    }
}

public struct MacConsoleSnapshot: Equatable, Sendable {
    public var slot: MacConsoleSlot
    public var label: String
    public var bands: [EqBandConfig]
    public var preampDb: Double
    public var bassBoostPercent: Double
    public var virtualizerPercent: Double
    public var isPopulated: Bool

    public init(
        slot: MacConsoleSlot,
        label: String? = nil,
        bands: [EqBandConfig] = [],
        preampDb: Double = 0.0,
        bassBoostPercent: Double = 0.0,
        virtualizerPercent: Double = 0.0,
        isPopulated: Bool = false
    ) {
        self.slot = slot
        self.label = label ?? "Slot \(slot.rawValue)"
        self.bands = bands
        self.preampDb = preampDb
        self.bassBoostPercent = bassBoostPercent
        self.virtualizerPercent = virtualizerPercent
        self.isPopulated = isPopulated
    }
}

public final class MacStudioConsoleController: ObservableObject {
    @Published public var isParametricMode: Bool
    @Published public var lockedBandIndices: Set<Int>
    @Published public var canUndo: Bool
    @Published public var canRedo: Bool
    @Published public var activeSlot: MacConsoleSlot
    @Published public var slots: [MacConsoleSlot: MacConsoleSnapshot]
    @Published public var crossfadeDurationMs: Double
    @Published public var isHoldBypassActive: Bool

    private var undoStack: [MacEqUndoState] = []
    private var redoStack: [MacEqUndoState] = []
    private let maxHistoryDepth: Int

    public init(maxHistoryDepth: Int = 64) {
        self.maxHistoryDepth = maxHistoryDepth
        self.isParametricMode = true
        self.lockedBandIndices = []
        self.canUndo = false
        self.canRedo = false
        self.activeSlot = .a
        var initialSlots: [MacConsoleSlot: MacConsoleSnapshot] = [:]
        for s in MacConsoleSlot.allCases {
            initialSlots[s] = MacConsoleSnapshot(slot: s, isPopulated: false)
        }
        self.slots = initialSlots
        self.crossfadeDurationMs = 600.0
        self.isHoldBypassActive = false
    }

    public func recordBeforeEdit(bands: [EqBandConfig], preampDb: Double) {
        let snap = MacEqUndoState(bands: bands, preampDb: preampDb)
        if let last = undoStack.last, last == snap { return }
        undoStack.append(snap)
        if undoStack.count > maxHistoryDepth {
            undoStack.removeFirst()
        }
        redoStack.removeAll(keepingCapacity: true)
        publishUndoFlags()
    }

    public func undo(currentBands: [EqBandConfig], currentPreampDb: Double) -> MacEqUndoState? {
        guard let prev = undoStack.popLast() else { return nil }
        redoStack.append(MacEqUndoState(bands: currentBands, preampDb: currentPreampDb))
        publishUndoFlags()
        return prev
    }

    public func redo(currentBands: [EqBandConfig], currentPreampDb: Double) -> MacEqUndoState? {
        guard let next = redoStack.popLast() else { return nil }
        undoStack.append(MacEqUndoState(bands: currentBands, preampDb: currentPreampDb))
        publishUndoFlags()
        return next
    }

    public func toggleBandLock(_ bandIndex: Int) -> Bool {
        let idx = min(max(bandIndex, 0), 9)
        if lockedBandIndices.contains(idx) {
            lockedBandIndices.remove(idx)
            return false
        } else {
            lockedBandIndices.insert(idx)
            return true
        }
    }

    public func isBandLocked(_ bandIndex: Int) -> Bool {
        lockedBandIndices.contains(bandIndex)
    }

    public func saveSlot(
        _ slot: MacConsoleSlot,
        bands: [EqBandConfig],
        preampDb: Double,
        bassBoostPercent: Double,
        virtualizerPercent: Double
    ) {
        slots[slot] = MacConsoleSnapshot(
            slot: slot,
            label: "Slot \(slot.rawValue)",
            bands: bands,
            preampDb: preampDb,
            bassBoostPercent: bassBoostPercent,
            virtualizerPercent: virtualizerPercent,
            isPopulated: true
        )
        activeSlot = slot
    }

    public func selectSlot(_ slot: MacConsoleSlot) -> MacConsoleSnapshot? {
        guard let snap = slots[slot], snap.isPopulated else { return nil }
        activeSlot = slot
        return snap
    }

    public static func cosineEase(_ fraction: Double) -> Double {
        let t = min(max(fraction, 0.0), 1.0)
        return 0.5 - 0.5 * cos(t * Double.pi)
    }

    public static func interpolate(
        from: MacConsoleSnapshot,
        to: MacConsoleSnapshot,
        fraction: Double
    ) -> MacConsoleSnapshot {
        let w = cosineEase(fraction)
        let count = min(from.bands.count, to.bands.count)
        var blended: [EqBandConfig] = []
        blended.reserveCapacity(count)
        for i in 0..<count {
            let a = from.bands[i]
            let b = to.bands[i]
            blended.append(
                EqBandConfig(
                    index: a.index,
                    frequencyHz: a.frequencyHz + (b.frequencyHz - a.frequencyHz) * w,
                    gainDb: a.gainDb + (b.gainDb - a.gainDb) * w,
                    qFactor: a.qFactor + (b.qFactor - a.qFactor) * w,
                    enabled: b.enabled
                ).clamped()
            )
        }
        return MacConsoleSnapshot(
            slot: to.slot,
            label: to.label,
            bands: blended,
            preampDb: from.preampDb + (to.preampDb - from.preampDb) * w,
            bassBoostPercent: from.bassBoostPercent + (to.bassBoostPercent - from.bassBoostPercent) * w,
            virtualizerPercent: from.virtualizerPercent + (to.virtualizerPercent - from.virtualizerPercent) * w,
            isPopulated: true
        )
    }

    private func publishUndoFlags() {
        canUndo = !undoStack.isEmpty
        canRedo = !redoStack.isEmpty
    }
}
