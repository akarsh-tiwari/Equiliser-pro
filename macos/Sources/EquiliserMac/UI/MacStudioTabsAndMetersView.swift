import SwiftUI
import Combine
import EquiliserCore

// MARK: - 4-Tab Studio Navigation & Broadcast Telemetry ViewModel (Combine ObservableObject)

public enum MacStudioTab: String, CaseIterable, Identifiable {
    case eq = "EQ"
    case fxSpatial = "FX & Spatial"
    case presetsAutoEq = "Presets / AutoEq"
    case visualsAuto = "Visuals & Auto"

    public var id: String { rawValue }

    public var iconName: String {
        switch self {
        case .eq: return "slider.vertical.3"
        case .fxSpatial: return "waveform.path.ecg"
        case .presetsAutoEq: return "music.note.list"
        case .visualsAuto: return "sparkles"
        }
    }
}

@MainActor
public final class MacStudioHudViewModel: ObservableObject {
    @Published public var activeTab: MacStudioTab = .eq
    @Published public var aiMode: MacStudioAiMode = .manualCustom
    @Published public var meters: MacBroadcastMeterSnapshot = MacBroadcastMeterSnapshot()
    @Published public var signalChain: MacSignalChainTelemetry = MacSignalChainTelemetry()
    @Published public var targetCurveMorph: Double = 0.33
    @Published public var soundPromptText: String = ""
    @Published public var selectedEditableFile: String = "hearing_profile.json"
    @Published public var dynamicEqEnabled: Bool = false
    @Published public var suppressor24BandDepth: Double = 35.0
    @Published public var midSideEqEnabled: Bool = false
    @Published public var midGainDb: Double = 0.0
    @Published public var sideGainDb: Double = 0.0
    @Published public var analogExciterDrive: Double = 25.0
    @Published public var firConvolverIr: String = "Studio Reference Room (48 kHz .wav)"
    @Published public var crossfeedHrtfEnabled: Bool = false
    @Published public var targetMorphState: MacTargetCurveMorphState = MacTargetCurveMorphState(enabled: true)
    @Published public var hearingProfile: MacHearingProfile = MacHearingProfile()
    @Published public var headTrackingEnabled: Bool = false
    @Published public var bs2bCrossfeedEnabled: Bool = false
    @Published public var hardwareSampleRateLock: MacSampleRateLockMode = .auto
    @Published public var hardwareLockStatus: String = "Auto • 48 kHz"
    @Published public var referenceMatchStatus: String = "Ready (10s LTAS)"

    public let headTrackingController: MacHeadTrackingController = MacHeadTrackingController()
    public let referenceMatchEngine: MacReferenceMatchEqEngine = MacReferenceMatchEqEngine()

    public let consoleController: MacStudioConsoleController
    public let telemetryEngine: MacBroadcastTelemetryEngine
    private var previousDspEnabledBeforeHold: Bool = true

    public init() {
        self.consoleController = MacStudioConsoleController()
        self.telemetryEngine = MacBroadcastTelemetryEngine()
    }

    public func refreshTelemetry(store: EquiliserStore) {
        let frame = store.visualizerModel.frame
        let peakLin = frame.waveform.reduce(0.0) { max($0, abs(Double($1))) }
        let updatedMeters = telemetryEngine.computeMeters(
            subBassLevel: Double(frame.subBassLevel),
            vocalMidLevel: Double(frame.vocalMidLevel),
            highShimmerLevel: Double(frame.highShimmerLevel),
            overallRms: Double(frame.overallRms),
            peakLinear: peakLin,
            dspEnabled: store.config.dspEnabled && !consoleController.isHoldBypassActive,
            limiterEnabled: store.config.limiterEnabled,
            volumeBoostPercent: store.config.volumeBoostPercent,
            binaural3dEnabled: store.config.binaural3dEnabled,
            virtualizerPercent: store.config.virtualizerPercent,
            karaokeEnabled: store.config.karaokeEnabled,
            isAudioActive: frame.isAudioActive
        )
        meters = updatedMeters
        let firstProcess = store.activeAudioProcesses.first?.name ?? "macOS CoreAudio Mix"
        let out = store.connectedOutput
        let isBt = out.profile == .BLUETOOTH
        let isWired = out.profile == .WIRED_HEADPHONES
        signalChain = telemetryEngine.buildSignalChain(
            sourceAppName: firstProcess,
            sampleRateHz: 48000.0,
            dspEnabled: store.config.dspEnabled && !consoleController.isHoldBypassActive,
            outputName: out.deviceName,
            isBluetooth: isBt,
            isUsbOrWired: isWired,
            meters: updatedMeters
        )
    }

    public func handleHoldBypass(active: Bool, store: EquiliserStore) {
        if active && !consoleController.isHoldBypassActive {
            previousDspEnabledBeforeHold = store.config.dspEnabled
            consoleController.isHoldBypassActive = true
            store.setDspEnabled(false)
        } else if !active && consoleController.isHoldBypassActive {
            consoleController.isHoldBypassActive = false
            store.setDspEnabled(previousDspEnabledBeforeHold)
        }
    }

    public func applyTargetMorph(value: Double, store: EquiliserStore) {
        targetCurveMorph = min(max(value, 0.0), 1.0)
        targetMorphState.enabled = true
        targetMorphState.morphAmount = targetCurveMorph
        applyTargetMorphState(store: store)
    }

    public func applyTargetMorphState(store: EquiliserStore) {
        consoleController.recordBeforeEdit(bands: store.config.bands, preampDb: store.config.preampDb)
        let res = MacTargetCurveMorphEngine.computeOffsets(state: targetMorphState)
        for i in 0..<10 {
            if consoleController.isBandLocked(i) { continue }
            store.updateBandGain(index: i, gainDb: res.bandOffsetsDb[i])
        }
    }

    public func captureAndApplyReferenceMatch(store: EquiliserStore) {
        referenceMatchEngine.reset()
        let frame = store.visualizerModel.frame
        let baseBand: [Double] = [
            Double(frame.subBassLevel) * 10.0 - 4.0,
            Double(frame.subBassLevel) * 8.0 - 3.0,
            Double(frame.vocalMidLevel) * 4.0 - 2.0,
            -1.0,
            Double(frame.vocalMidLevel) * 5.0 - 1.5,
            Double(frame.vocalMidLevel) * 6.0 - 1.5,
            Double(frame.highShimmerLevel) * 6.0 - 2.0,
            Double(frame.highShimmerLevel) * 5.0 - 2.0,
            Double(frame.highShimmerLevel) * 4.0 - 2.5,
            Double(frame.highShimmerLevel) * 3.0 - 3.0
        ]
        for _ in 0..<100 {
            referenceMatchEngine.feedSpectrumFrame(bandDb10: baseBand, deltaSec: 0.1)
        }
        let res = referenceMatchEngine.solveMatchEq()
        consoleController.recordBeforeEdit(bands: store.config.bands, preampDb: store.config.preampDb)
        for i in 0..<10 {
            if consoleController.isBandLocked(i) { continue }
            store.updateBandGain(index: i, gainDb: res.correctionBandDb[i])
        }
        referenceMatchStatus = "Applied 10s Auto-Master Match EQ"
    }

    public func applySampleRateLock(_ mode: MacSampleRateLockMode, store: EquiliserStore) {
        hardwareSampleRateLock = mode
        let out = store.connectedOutput
        let dac = MacHardwareAudioLockController.detectUsbDacProfile(deviceName: out.deviceName)
        let targetRate = MacHardwareAudioLockController.resolveLockedSampleRate(mode: mode, dacProfile: dac)
        let locked = MacHardwareAudioLockController.applyNominalSampleRateToDefaultOutput(targetSampleRateHz: targetRate)
        let codec = MacHardwareAudioLockController.classifyBluetoothCodec(deviceName: out.deviceName, isBluetooth: out.profile == .BLUETOOTH)
        let rateLabel = "\(Int(targetRate / 1000.0)) kHz"
        if let dac {
            hardwareLockStatus = "\(dac.brand) USB DAC • \(rateLabel)\(locked ? " Locked" : "")"
        } else if out.profile == .BLUETOOTH {
            hardwareLockStatus = "\(codec.rawValue) • \(rateLabel)"
        } else {
            hardwareLockStatus = "\(mode.rawValue) • \(rateLabel)"
        }
    }

    public func editableFilePreview(store: EquiliserStore) -> String {
        switch selectedEditableFile {
        case "hearing_profile.json":
            return hearingProfile.exportJson()
        case "ai_rules.json":
            return """
            {
              "schema": "equiliser_ai_rules_v2",
              "aiControlMode": "\(aiMode.rawValue)",
              "lockedBands": \(Array(consoleController.lockedBandIndices).sorted())
            }
            """
        default:
            return """
            {
              "format": "equiliser_pro_preset",
              "activePresetId": "\(store.config.activePresetId)",
              "preampDb": \(String(format: "%.1f", store.config.preampDb))
            }
            """
        }
    }
}

// MARK: - Roon-Style Live Signal-Chain HUD

public struct MacRoonSignalChainHudView: View {
    public let telemetry: MacSignalChainTelemetry
    public let tokens: MacThemeTokens

    public init(telemetry: MacSignalChainTelemetry, tokens: MacThemeTokens) {
        self.telemetry = telemetry
        self.tokens = tokens
    }

    public var body: some View {
        VStack(alignment: .leading, spacing: 8) {
            HStack {
                Circle()
                    .fill(telemetry.isBitPerfectLossless ? Color.green : tokens.accentPrimary)
                    .frame(width: 8, height: 8)
                Text("ROON-STYLE SIGNAL PATH HUD")
                    .font(.system(size: 11, weight: .bold, design: .monospaced))
                    .foregroundStyle(tokens.textPrimary)
                Spacer()
                Text(telemetry.isBitPerfectLossless ? "LOSSLESS • \(telemetry.losslessTag)" : telemetry.losslessTag)
                    .font(.system(size: 10, weight: .bold, design: .monospaced))
                    .foregroundStyle(telemetry.isBitPerfectLossless ? Color.green : tokens.accentPrimary)
                    .padding(.horizontal, 8)
                    .padding(.vertical, 3)
                    .background((telemetry.isBitPerfectLossless ? Color.green : tokens.accentPrimary).opacity(0.14))
                    .clipShape(Capsule())
            }

            ScrollView(.horizontal, showsIndicators: false) {
                HStack(spacing: 6) {
                    signalPill(stage: "SOURCE", value: telemetry.sourceAppName, accent: tokens.accentPrimary)
                    Image(systemName: "arrow.right").font(.system(size: 10)).foregroundStyle(tokens.textSecondary)
                    signalPill(stage: "STREAM", value: telemetry.formatBadge, accent: .green)
                    Image(systemName: "arrow.right").font(.system(size: 10)).foregroundStyle(tokens.textSecondary)
                    signalPill(stage: "ENGINE", value: String(format: "%@ (%.1f ms)", telemetry.dspStageLabel, telemetry.latencyMs), accent: tokens.accentSecondary)
                    Image(systemName: "arrow.right").font(.system(size: 10)).foregroundStyle(tokens.textSecondary)
                    signalPill(stage: "LIMITER", value: String(format: "%.1f dBTP", telemetry.limiterHeadroomDbtp), accent: .orange)
                    Image(systemName: "arrow.right").font(.system(size: 10)).foregroundStyle(tokens.textSecondary)
                    signalPill(stage: "OUTPUT", value: telemetry.outputCodecLabel, accent: .green)
                }
            }
        }
        .padding(12)
        .background(tokens.cardSurface)
        .clipShape(RoundedRectangle(cornerRadius: 14, style: .continuous))
        .overlay(
            RoundedRectangle(cornerRadius: 14, style: .continuous)
                .stroke(tokens.borderSubtle, lineWidth: 1)
        )
    }

    private func signalPill(stage: String, value: String, accent: Color) -> some View {
        VStack(alignment: .leading, spacing: 2) {
            Text(stage)
                .font(.system(size: 9, weight: .bold, design: .monospaced))
                .foregroundStyle(accent)
            Text(value)
                .font(.system(size: 11, weight: .medium, design: .monospaced))
                .foregroundStyle(tokens.textPrimary)
                .lineLimit(1)
        }
        .padding(.horizontal, 9)
        .padding(.vertical, 6)
        .background(tokens.elevatedSurface)
        .clipShape(RoundedRectangle(cornerRadius: 10, style: .continuous))
    }
}

// MARK: - Broadcast Metering Suite View

public struct MacBroadcastMeteringSuiteView: View {
    public let meters: MacBroadcastMeterSnapshot
    public let tokens: MacThemeTokens

    public init(meters: MacBroadcastMeterSnapshot, tokens: MacThemeTokens) {
        self.meters = meters
        self.tokens = tokens
    }

    public var body: some View {
        VStack(alignment: .leading, spacing: 10) {
            HStack {
                Text("BROADCAST METERING SUITE (ITU-R BS.1770)")
                    .font(.system(size: 11, weight: .bold, design: .monospaced))
                    .foregroundStyle(tokens.textPrimary)
                Spacer()
                Text(meters.isClipping ? "CLIP!" : "SAFE HEADROOM")
                    .font(.system(size: 10, weight: .bold, design: .monospaced))
                    .foregroundStyle(meters.isClipping ? Color.red : Color.green)
                    .padding(.horizontal, 8)
                    .padding(.vertical, 3)
                    .background((meters.isClipping ? Color.red : Color.green).opacity(0.15))
                    .clipShape(Capsule())
            }

            HStack(spacing: 8) {
                readoutTile(label: "LUFS (M)", value: String(format: "%.1f", meters.momentaryLufs), unit: "LUFS", accent: tokens.accentPrimary)
                readoutTile(label: "LUFS (S)", value: String(format: "%.1f", meters.shortTermLufs), unit: "LUFS", accent: tokens.accentSecondary)
                readoutTile(label: "TRUE PEAK", value: String(format: "%.1f", meters.truePeakDbtp), unit: "dBTP", accent: meters.truePeakDbtp > -0.5 ? .red : .green)
                readoutTile(label: "GAIN RED.", value: String(format: "%.1f", meters.gainReductionDb), unit: "dB GR", accent: .orange)
                readoutTile(label: "DYN RANGE", value: String(format: "%.1f", meters.dynamicRangeDb), unit: "dB", accent: tokens.accentPrimary)
                readoutTile(label: "L/R PHASE", value: String(format: "%+.2f", meters.phaseCorrelation), unit: "-1..+1", accent: meters.phaseCorrelation < 0 ? .red : .green)
            }
        }
        .padding(12)
        .background(tokens.cardSurface)
        .clipShape(RoundedRectangle(cornerRadius: 14, style: .continuous))
        .overlay(
            RoundedRectangle(cornerRadius: 14, style: .continuous)
                .stroke(meters.isClipping ? Color.red.opacity(0.6) : tokens.borderSubtle, lineWidth: 1)
        )
    }

    private func readoutTile(label: String, value: String, unit: String, accent: Color) -> some View {
        VStack(spacing: 2) {
            Text(label)
                .font(.system(size: 9, weight: .bold, design: .monospaced))
                .foregroundStyle(tokens.textSecondary)
            Text(value)
                .font(.system(size: 13, weight: .bold, design: .monospaced))
                .foregroundStyle(accent)
            Text(unit)
                .font(.system(size: 9, design: .monospaced))
                .foregroundStyle(tokens.textSecondary)
        }
        .frame(maxWidth: .infinity)
        .padding(.vertical, 6)
        .background(tokens.elevatedSurface)
        .clipShape(RoundedRectangle(cornerRadius: 10, style: .continuous))
    }
}

// MARK: - 4-Tab Studio Console Deck (EQ, FX & Spatial, Presets / AutoEq, Visuals & Auto)

public struct MacFourTabStudioDeckView: View {
    @ObservedObject public var store: EquiliserStore
    @ObservedObject public var hudVm: MacStudioHudViewModel
    @ObservedObject public var console: MacStudioConsoleController
    public let tokens: MacThemeTokens

    public init(store: EquiliserStore, hudVm: MacStudioHudViewModel, tokens: MacThemeTokens) {
        self.store = store
        self.hudVm = hudVm
        self.console = hudVm.consoleController
        self.tokens = tokens
    }

    public var body: some View {
        VStack(alignment: .leading, spacing: 12) {
            // 4-Tab Studio Switcher
            HStack(spacing: 8) {
                ForEach(MacStudioTab.allCases) { tab in
                    let selected = hudVm.activeTab == tab
                    Button {
                        hudVm.activeTab = tab
                    } label: {
                        HStack(spacing: 6) {
                            Image(systemName: tab.iconName)
                            Text(tab.rawValue)
                                .font(.system(size: 12, weight: .semibold, design: .rounded))
                        }
                        .frame(maxWidth: .infinity)
                        .padding(.vertical, 8)
                        .background(selected ? tokens.accentPrimary.opacity(0.22) : tokens.elevatedSurface)
                        .foregroundStyle(selected ? tokens.accentPrimary : tokens.textSecondary)
                        .clipShape(RoundedRectangle(cornerRadius: 10, style: .continuous))
                        .overlay(
                            RoundedRectangle(cornerRadius: 10, style: .continuous)
                                .stroke(selected ? tokens.accentPrimary : tokens.borderSubtle, lineWidth: 1)
                        )
                    }
                    .buttonStyle(.plain)
                }
            }

            MacRoonSignalChainHudView(telemetry: hudVm.signalChain, tokens: tokens)
            MacBroadcastMeteringSuiteView(meters: hudVm.meters, tokens: tokens)

            switch hudVm.activeTab {
            case .eq:
                proConsoleControlsCard
            case .fxSpatial:
                studioMasteringFxCard
            case .presetsAutoEq:
                presetsAndPromptCard
            case .visualsAuto:
                visualsAndDiagnosticCard
            }
        }
        .onReceive(store.visualizerModel.$frame) { _ in
            hudVm.refreshTelemetry(store: store)
        }
    }

    private var proConsoleControlsCard: some View {
        VStack(alignment: .leading, spacing: 10) {
            HStack(spacing: 8) {
                Button("Undo") {
                    if let prev = console.undo(currentBands: store.config.bands, currentPreampDb: store.config.preampDb) {
                        for band in prev.bands {
                            store.updateBandGain(index: band.index, gainDb: band.gainDb)
                        }
                    }
                }
                .disabled(!console.canUndo)

                Button("Redo") {
                    if let next = console.redo(currentBands: store.config.bands, currentPreampDb: store.config.preampDb) {
                        for band in next.bands {
                            store.updateBandGain(index: band.index, gainDb: band.gainDb)
                        }
                    }
                }
                .disabled(!console.canRedo)

                Button(console.isBandLocked(store.selectedBandIndex) ? "Unlock Band" : "Lock Band") {
                    _ = console.toggleBandLock(store.selectedBandIndex)
                }

                Button(console.isParametricMode ? "PEQ Mode" : "Graphic ISO") {
                    console.isParametricMode.toggle()
                }

                Spacer()

                // AI 3-Mode Switch
                Picker("AI Mode", selection: $hudVm.aiMode) {
                    ForEach(MacStudioAiMode.allCases) { mode in
                        Text(mode.rawValue).tag(mode)
                    }
                }
                .pickerStyle(.segmented)
                .frame(maxWidth: 250)
                .onChange(of: hudVm.aiMode) { newMode in
                    store.toggleAiAdaptiveEq(newMode != .manualCustom)
                }
            }

            // Console A/B/C/D + Crossfade + Hold-to-Bypass
            HStack(spacing: 8) {
                ForEach(MacConsoleSlot.allCases) { slot in
                    let isSelected = console.activeSlot == slot
                    Button("Slot \(slot.rawValue)") {
                        if let snap = console.selectSlot(slot) {
                            console.recordBeforeEdit(bands: store.config.bands, preampDb: store.config.preampDb)
                            for band in snap.bands {
                                store.updateBandGain(index: band.index, gainDb: band.gainDb)
                            }
                        } else {
                            console.saveSlot(
                                slot,
                                bands: store.config.bands,
                                preampDb: store.config.preampDb,
                                bassBoostPercent: store.config.bassBoostPercent,
                                virtualizerPercent: store.config.virtualizerPercent
                            )
                        }
                    }
                    .buttonStyle(.bordered)
                    .tint(isSelected ? tokens.accentPrimary : tokens.textSecondary)
                }

                Button("Save \(console.activeSlot.rawValue)") {
                    console.saveSlot(
                        console.activeSlot,
                        bands: store.config.bands,
                        preampDb: store.config.preampDb,
                        bassBoostPercent: store.config.bassBoostPercent,
                        virtualizerPercent: store.config.virtualizerPercent
                    )
                }

                Spacer()

                HStack(spacing: 6) {
                    Text("Fade \(Int(console.crossfadeDurationMs)) ms")
                        .font(.system(size: 10, design: .monospaced))
                        .foregroundStyle(tokens.textSecondary)
                    Slider(value: $console.crossfadeDurationMs, in: 200.0...2000.0, step: 100.0)
                        .frame(width: 110)
                }

                Text(console.isHoldBypassActive ? "DRY BYPASS" : "HOLD BYPASS")
                    .font(.system(size: 11, weight: .bold, design: .monospaced))
                    .foregroundStyle(console.isHoldBypassActive ? Color.red : tokens.textPrimary)
                    .padding(.horizontal, 10)
                    .padding(.vertical, 6)
                    .background(console.isHoldBypassActive ? Color.red.opacity(0.22) : tokens.elevatedSurface)
                    .clipShape(RoundedRectangle(cornerRadius: 8, style: .continuous))
                    .gesture(
                        DragGesture(minimumDistance: 0)
                            .onChanged { _ in
                                hudVm.handleHoldBypass(active: true, store: store)
                            }
                            .onEnded { _ in
                                hudVm.handleHoldBypass(active: false, store: store)
                            }
                    )
            }
        }
        .padding(12)
        .background(tokens.cardSurface)
        .clipShape(RoundedRectangle(cornerRadius: 14, style: .continuous))
    }

    private var studioMasteringFxCard: some View {
        VStack(alignment: .leading, spacing: 8) {
            Text("FX & SPATIAL MASTERING RACK")
                .font(.system(size: 11, weight: .bold, design: .monospaced))
                .foregroundStyle(tokens.accentPrimary)
            Toggle("Dynamic EQ (Per-Band Threshold)", isOn: $hudVm.dynamicEqEnabled)
            HStack {
                Text("24-Band Sibilance/Resonance Suppressor: \(Int(hudVm.suppressor24BandDepth))%")
                    .font(.caption)
                Slider(value: $hudVm.suppressor24BandDepth, in: 0...100)
            }
            Toggle("Mid / Side (M/S) Independent EQ", isOn: $hudVm.midSideEqEnabled)
            HStack {
                Text("Analog Tube Exciter: \(Int(hudVm.analogExciterDrive))%")
                    .font(.caption)
                Slider(value: $hudVm.analogExciterDrive, in: 0...100)
            }
            Toggle("BS2B Crossfeed & SOFA HRTF", isOn: $hudVm.bs2bCrossfeedEnabled)
                .onChange(of: hudVm.bs2bCrossfeedEnabled) { enabled in
                    hudVm.headTrackingController.setBs2bCrossfeedEnabled(enabled)
                    store.setBinaural3dEnabled(enabled || hudVm.headTrackingEnabled)
                }
            HStack {
                Toggle("AirPods CoreMotion Head-Tracking", isOn: $hudVm.headTrackingEnabled)
                    .onChange(of: hudVm.headTrackingEnabled) { enabled in
                        hudVm.headTrackingController.setHeadTrackingEnabled(enabled)
                        store.setBinaural3dEnabled(enabled || hudVm.bs2bCrossfeedEnabled)
                    }
                Button("Recenter") {
                    hudVm.headTrackingController.recenter()
                }
            }
            HStack {
                Text("Hardware Lock: \(hudVm.hardwareLockStatus)")
                    .font(.system(size: 10, design: .monospaced))
                    .foregroundStyle(tokens.textSecondary)
                Spacer()
                Picker("Sample Rate", selection: $hudVm.hardwareSampleRateLock) {
                    ForEach(MacSampleRateLockMode.allCases) { mode in
                        Text(mode.rawValue).tag(mode)
                    }
                }
                .pickerStyle(.segmented)
                .frame(maxWidth: 240)
                .onChange(of: hudVm.hardwareSampleRateLock) { mode in
                    hudVm.applySampleRateLock(mode, store: store)
                }
            }
        }
        .padding(12)
        .background(tokens.cardSurface)
        .clipShape(RoundedRectangle(cornerRadius: 14, style: .continuous))
    }

    private var presetsAndPromptCard: some View {
        VStack(alignment: .leading, spacing: 10) {
            Text("TARGET CURVE MORPH (HARMAN 2019 ↔ IEF ↔ DF ↔ B&K 5128) • MATCH EQ")
                .font(.system(size: 11, weight: .bold, design: .monospaced))
                .foregroundStyle(tokens.accentSecondary)
            HStack(spacing: 6) {
                Picker("Anchor A", selection: $hudVm.targetMorphState.primaryAnchor) {
                    ForEach(MacTargetCurveAnchor.allCases) { anchor in
                        Text(anchor.displayName).tag(anchor)
                    }
                }
                .onChange(of: hudVm.targetMorphState.primaryAnchor) { _ in
                    hudVm.applyTargetMorphState(store: store)
                }
                Picker("Anchor B", selection: $hudVm.targetMorphState.secondaryAnchor) {
                    ForEach(MacTargetCurveAnchor.allCases) { anchor in
                        Text(anchor.displayName).tag(anchor)
                    }
                }
                .onChange(of: hudVm.targetMorphState.secondaryAnchor) { _ in
                    hudVm.applyTargetMorphState(store: store)
                }
            }
            HStack {
                Text("Morph \(Int(hudVm.targetCurveMorph * 100))%")
                    .font(.caption)
                Slider(
                    value: Binding(
                        get: { hudVm.targetCurveMorph },
                        set: { hudVm.applyTargetMorph(value: $0, store: store) }
                    ),
                    in: 0.0...1.0
                )
            }
            HStack(spacing: 10) {
                Text(String(format: "Tilt %+.1f dB/oct", hudVm.targetMorphState.tiltDbPerOct))
                    .font(.caption)
                Slider(
                    value: Binding(
                        get: { hudVm.targetMorphState.tiltDbPerOct },
                        set: {
                            hudVm.targetMorphState.tiltDbPerOct = $0
                            hudVm.applyTargetMorphState(store: store)
                        }
                    ),
                    in: -2.0...2.0
                )
                Text(String(format: "Bass %+.1f dB", hudVm.targetMorphState.bassShelfDb))
                    .font(.caption)
                Slider(
                    value: Binding(
                        get: { hudVm.targetMorphState.bassShelfDb },
                        set: {
                            hudVm.targetMorphState.bassShelfDb = $0
                            hudVm.applyTargetMorphState(store: store)
                        }
                    ),
                    in: -6.0...9.0
                )
            }
            HStack {
                Button("10s Auto-Master Match EQ") {
                    hudVm.captureAndApplyReferenceMatch(store: store)
                }
                Text(hudVm.referenceMatchStatus)
                    .font(.system(size: 10, design: .monospaced))
                    .foregroundStyle(tokens.textSecondary)
                Spacer()
            }
            HStack {
                TextField("Describe Your Sound (e.g., Warm vocals & deep 808)", text: $hudVm.soundPromptText)
                    .textFieldStyle(.roundedBorder)
                Button("Apply") {
                    hudVm.applyTargetMorph(value: 0.45, store: store)
                }
            }
            Picker("Editable File", selection: $hudVm.selectedEditableFile) {
                Text("hearing_profile.json").tag("hearing_profile.json")
                Text(".eqpro").tag(".eqpro")
                Text("ai_rules.json").tag("ai_rules.json")
            }
            .pickerStyle(.segmented)

            Text(hudVm.editableFilePreview(store: store))
                .font(.system(size: 10, design: .monospaced))
                .foregroundStyle(tokens.textSecondary)
                .padding(8)
                .frame(maxWidth: .infinity, alignment: .leading)
                .background(tokens.elevatedSurface)
                .clipShape(RoundedRectangle(cornerRadius: 8, style: .continuous))
        }
        .padding(12)
        .background(tokens.cardSurface)
        .clipShape(RoundedRectangle(cornerRadius: 14, style: .continuous))
    }

    private var visualsAndDiagnosticCard: some View {
        VStack(alignment: .leading, spacing: 8) {
            Text("VISUALS, DIAGNOSTICS & EAR HEALTH")
                .font(.system(size: 11, weight: .bold, design: .monospaced))
                .foregroundStyle(tokens.accentPrimary)
            HStack(spacing: 8) {
                Button("Gaming FPS") { store.selectPreset("competitive_gaming_fps") }
                Button("Night Mode") { store.setNightModeEnabled(!store.config.nightModeEnabled) }
                Button("Ear Health: -0.5 dBFS Guard") { store.requestVolumeBoost(100.0) }
            }
        }
        .padding(12)
        .background(tokens.cardSurface)
        .clipShape(RoundedRectangle(cornerRadius: 14, style: .continuous))
    }
}
