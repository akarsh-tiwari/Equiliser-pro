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
    @Published public var targetCurveMorph: Double = 0.0
    @Published public var soundPromptText: String = ""
    @Published public var selectedEditableFile: String = "hearing_profile.json"
    @Published public var editableHearingJson: String = ""
    @Published public var editableEqProJson: String = ""
    @Published public var editableAiRulesJson: String = ""
    @Published public var hearingJsonError: String? = nil
    @Published public var hearingJsonStatus: String? = nil
    @Published public var qrImportText: String = ""
    @Published public var cloudPassphrase: String = ""
    @Published public var cloudEnvelopeText: String = ""
    @Published public var cloudStatusText: String = "AES-256-GCM • PBKDF2-HMAC-SHA256 (120k)"
    @Published public var dynamicEqEnabled: Bool = false
    @Published public var suppressor24BandDepth: Double = 35.0
    @Published public var midSideEqEnabled: Bool = false
    @Published public var midGainDb: Double = 0.0
    @Published public var sideGainDb: Double = 0.0
    @Published public var analogExciterDrive: Double = 25.0
    @Published public var firConvolverIr: String = "Off (Bypass)"
    @Published public var crossfeedHrtfEnabled: Bool = false
    @Published public var targetMorphState: MacTargetCurveMorphState = MacTargetCurveMorphState(enabled: false)
    @Published public var targetMorphUnityTrimDb: Double = 0.0
    @Published public var hearingProfile: MacHearingProfile = MacHearingProfile(enabled: false)
    @Published public var headTrackingEnabled: Bool = false
    @Published public var bs2bCrossfeedEnabled: Bool = false
    @Published public var hardwareSampleRateLock: MacSampleRateLockMode = .auto
    @Published public var hogModeEnabled: Bool = false
    @Published public var hardwareLockStatus: String = "Auto • CoreAudio"
    @Published public var referenceMatchStatus: String = "Ready (10s LTAS)"
    @Published public var isCapturingReferenceMatch: Bool = false
    @Published public var referenceMatchProgress: Double = 0.0
    @Published public var lastReferenceMatchResult: MacReferenceMatchEqResult? = nil
    @Published public var diagnosticBassRattleHz: Double = 45.0

    public let headTrackingController: MacHeadTrackingController = MacHeadTrackingController()
    public let referenceMatchEngine: MacReferenceMatchEqEngine = MacReferenceMatchEqEngine()
    public let calibrationRunner: MacCalibrationAudioRunner = MacCalibrationAudioRunner()

    public let consoleController: MacStudioConsoleController
    public let telemetryEngine: MacBroadcastTelemetryEngine
    private var previousDspEnabledBeforeHold: Bool = true
    private var referenceMatchTask: Task<Void, Never>? = nil
    private var isPoseCallbackBound: Bool = false

    public init() {
        self.consoleController = MacStudioConsoleController()
        self.telemetryEngine = MacBroadcastTelemetryEngine()
        self.editableHearingJson = self.hearingProfile.exportJson()
    }

    public func bindHardwareCallbacksIfNeeded(store: EquiliserStore) {
        guard !isPoseCallbackBound else { return }
        isPoseCallbackBound = true
        headTrackingController.onPoseChanged = { [weak store] pose in
            store?.setHeadTrackingPose(pose)
        }
        hogModeEnabled = MacHardwareAudioLockController.isHogModeActiveOnDefaultOutput()
        let fx = store.config.studioSpatialFx
        dynamicEqEnabled = fx.dynamicEqEnabled
        suppressor24BandDepth = fx.suppressor24BandDepthPercent
        midSideEqEnabled = fx.midSideEqEnabled
        midGainDb = fx.midGainDb
        sideGainDb = fx.sideGainDb
        analogExciterDrive = fx.analogExciterDrivePercent
        firConvolverIr = fx.firConvolverIrName
        bs2bCrossfeedEnabled = fx.bs2bCrossfeedEnabled
        crossfeedHrtfEnabled = fx.hrtfEnabled
        editableEqProJson = store.exportEditableEqProJson()
        editableAiRulesJson = store.exportEditableAiRulesJson()
    }

    public func refreshTelemetry(store: EquiliserStore) {
        bindHardwareCallbacksIfNeeded(store: store)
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
            binaural3dEnabled: store.config.binaural3dEnabled || headTrackingEnabled || bs2bCrossfeedEnabled,
            virtualizerPercent: store.config.virtualizerPercent,
            karaokeEnabled: store.config.karaokeEnabled,
            isAudioActive: frame.isAudioActive
        )
        meters = updatedMeters
        let firstProcess = store.activeAudioProcesses.first?.name ?? "macOS CoreAudio Mix"
        let out = store.connectedOutput
        let isBt = out.profile == .BLUETOOTH
        let isWired = out.profile == .WIRED_HEADPHONES
        let liveSampleRateHz = store.activeHardwareSampleRateHz()
        signalChain = telemetryEngine.buildSignalChain(
            sourceAppName: firstProcess,
            sampleRateHz: liveSampleRateHz,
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

    /// Applies Target Curve Morphing as a dedicated unity-trimmed DSP calibration stage
    /// without overwriting the user's 10-band EQ sliders.
    public func applyTargetMorph(value: Double, store: EquiliserStore) {
        targetCurveMorph = min(max(value, 0.0), 1.0)
        targetMorphState.enabled = true
        targetMorphState.morphAmount = targetCurveMorph
        applyTargetMorphState(store: store)
    }

    public func applyTargetMorphState(store: EquiliserStore) {
        let res = MacTargetCurveMorphEngine.computeOffsets(state: targetMorphState)
        targetMorphUnityTrimDb = res.unityPreampTrimDb
        store.setTargetCurveMorphState(targetMorphState)
    }

    public func resetTargetMorph(store: EquiliserStore) {
        targetCurveMorph = 0.0
        targetMorphState = MacTargetCurveMorphState(enabled: false)
        targetMorphUnityTrimDb = 0.0
        store.setTargetCurveMorphState(targetMorphState)
    }

    /// Runs a real 10-second LTAS spectrum capture (50 x 200 ms) with live progress and cancel support.
    public func startReferenceMatchCapture(store: EquiliserStore) {
        cancelReferenceMatchCapture()
        referenceMatchEngine.reset()
        isCapturingReferenceMatch = true
        referenceMatchProgress = 0.0
        lastReferenceMatchResult = nil
        referenceMatchStatus = "Capturing 10s Reference LTAS (0.0s / 10.0s)..."

        referenceMatchTask = Task { @MainActor [weak self, weak store] in
            guard let self, let store else { return }
            let totalSteps = 50
            let stepSec = 0.2
            for step in 1...totalSteps {
                try? await Task.sleep(nanoseconds: 200_000_000)
                if Task.isCancelled { return }
                let frame = store.visualizerModel.frame
                let bandDb10 = Self.extractIso10Db(from: frame)
                self.referenceMatchEngine.feedSpectrumFrame(bandDb10: bandDb10, deltaSec: stepSec)
                self.referenceMatchProgress = Double(step) / Double(totalSteps)
                self.referenceMatchStatus = String(
                    format: "Capturing Reference LTAS (%.1fs / 10.0s)...",
                    self.referenceMatchEngine.capturedSeconds
                )
            }
            if Task.isCancelled { return }
            let result = self.referenceMatchEngine.solveMatchEq()
            self.lastReferenceMatchResult = result
            self.isCapturingReferenceMatch = false
            self.referenceMatchProgress = 1.0
            self.referenceMatchStatus = "Captured 10.0s LTAS (\(result.frameCount) frames) — Ready to Apply"
        }
    }

    public func cancelReferenceMatchCapture() {
        referenceMatchTask?.cancel()
        referenceMatchTask = nil
        if isCapturingReferenceMatch {
            isCapturingReferenceMatch = false
            referenceMatchProgress = 0.0
            referenceMatchStatus = "Capture cancelled"
        }
    }

    public func applyLastReferenceMatch(store: EquiliserStore) {
        guard let res = lastReferenceMatchResult else { return }
        consoleController.recordBeforeEdit(bands: store.config.bands, preampDb: store.config.preampDb)
        store.applyCorrectiveBandDeltas(
            res.correctionBandDb,
            lockedIndices: consoleController.lockedBandIndices,
            sourceLabel: "10s Auto-Master Match EQ"
        )
        referenceMatchStatus = "Applied 10s Auto-Master Match EQ"
    }

    private static func extractIso10Db(from frame: VisualizerFrame) -> [Double] {
        let bins = frame.spectrum
        if frame.isAudioActive && bins.count >= 10 {
            let groupSize = max(1, bins.count / 10)
            return (0..<10).map { bandIdx in
                let start = min(bins.count - 1, bandIdx * groupSize)
                let end = min(bins.count, start + groupSize)
                var sum = 0.0
                for j in start..<end { sum += Double(bins[j]) }
                let avg = sum / Double(max(1, end - start))
                return min(max(20.0 * log10(max(1e-4, avg)), -60.0), 6.0)
            }
        }
        // Safe deterministic spectral fallback when playback is silent/idle.
        let sub = max(0.08, Double(frame.subBassLevel))
        let mid = max(0.08, Double(frame.vocalMidLevel))
        let hi = max(0.06, Double(frame.highShimmerLevel))
        return [
            sub * 10.0 - 16.0,
            sub * 8.0 - 15.0,
            mid * 4.0 - 14.0,
            -14.0,
            mid * 5.0 - 13.5,
            mid * 6.0 - 13.5,
            hi * 6.0 - 14.0,
            hi * 5.0 - 14.5,
            hi * 4.0 - 15.5,
            hi * 3.0 - 16.5
        ]
    }

    public func applySoundPrompt(store: EquiliserStore) {
        let trimmed = soundPromptText.trimmingCharacters(in: .whitespacesAndNewlines)
        guard !trimmed.isEmpty else { return }
        let deltas = MacStudioAiModules.synthesizeSoundPrompt(trimmed)
        consoleController.recordBeforeEdit(bands: store.config.bands, preampDb: store.config.preampDb)
        store.applyCorrectiveBandDeltas(
            deltas,
            lockedIndices: consoleController.lockedBandIndices,
            sourceLabel: "Sound Prompt EQ"
        )
    }

    public func applyHearingProfile(_ profile: MacHearingProfile, store: EquiliserStore) {
        hearingProfile = profile
        editableHearingJson = profile.exportJson()
        hearingJsonError = nil
        hearingJsonStatus = "L/R Hearing Profile active (strength \(Int(profile.compensationStrength * 100))%)"
        store.setHearingProfile(profile)
    }

    public func validateAndApplyEditableHearingJson(store: EquiliserStore) {
        guard let decoded = MacHearingProfile.importJson(editableHearingJson) else {
            hearingJsonError = "Invalid hearing_profile.json — requires valid JSON with 10 finite dB HL numbers per ear."
            hearingJsonStatus = nil
            return
        }
        applyHearingProfile(decoded, store: store)
        hearingJsonStatus = "Validated & applied hearing_profile.json to L/R DSP channels"
    }

    public func reloadEditableHearingJson() {
        editableHearingJson = hearingProfile.exportJson()
        hearingJsonError = nil
        hearingJsonStatus = "Reloaded active hearing_profile.json"
    }

    public func applySampleRateLock(_ mode: MacSampleRateLockMode, store: EquiliserStore) {
        hardwareSampleRateLock = mode
        let out = store.connectedOutput
        let dac = MacHardwareAudioLockController.detectUsbDacProfile(deviceName: out.deviceName)
        let targetRate = MacHardwareAudioLockController.resolveLockedSampleRate(mode: mode, dacProfile: dac)
        let locked = MacHardwareAudioLockController.applyNominalSampleRateToDefaultOutput(targetSampleRateHz: targetRate)
        let actualRate = MacHardwareAudioLockController.currentDefaultOutputNominalSampleRateHz()
        let codec = MacHardwareAudioLockController.classifyBluetoothCodec(deviceName: out.deviceName, isBluetooth: out.profile == .BLUETOOTH)
        let rateLabel = String(format: "%.1f kHz", actualRate / 1000.0)
        let hogTag = hogModeEnabled ? " • Hog Mode" : ""
        if let dac {
            hardwareLockStatus = "\(dac.brand) USB DAC • \(rateLabel)\(locked ? " Locked" : "")\(hogTag)"
        } else if out.profile == .BLUETOOTH {
            hardwareLockStatus = "\(codec.rawValue) • \(rateLabel)\(hogTag)"
        } else {
            hardwareLockStatus = "\(mode.rawValue) • \(rateLabel)\(hogTag)"
        }
    }

    public func setHogModeEnabled(_ enabled: Bool, store: EquiliserStore) {
        let applied = MacHardwareAudioLockController.setHogModeOnDefaultOutput(enabled: enabled)
        hogModeEnabled = enabled ? applied : false
        let actualRate = MacHardwareAudioLockController.currentDefaultOutputNominalSampleRateHz()
        let rateLabel = String(format: "%.1f kHz", actualRate / 1000.0)
        if enabled && !applied {
            hardwareLockStatus = "Hog Mode unavailable on current device • \(rateLabel)"
        } else {
            hardwareLockStatus = hogModeEnabled
                ? "CoreAudio Hog Mode Active (Bit-Perfect) • \(rateLabel)"
                : "Shared Mixer • \(rateLabel)"
        }
    }

    public func validateAndApplySelectedFile(store: EquiliserStore) {
        switch selectedEditableFile {
        case "hearing_profile.json":
            validateAndApplyEditableHearingJson(store: store)
        case "ai_rules.json":
            switch store.importEditableAiRulesJson(editableAiRulesJson) {
            case .success(let msg):
                hearingJsonError = nil
                hearingJsonStatus = msg
            case .failure(let err):
                hearingJsonError = "Invalid ai_rules.json: \(err.localizedDescription)"
                hearingJsonStatus = nil
            }
        default:
            switch store.importEditableEqProJson(editableEqProJson) {
            case .success(let msg):
                hearingJsonError = nil
                hearingJsonStatus = msg
            case .failure(let err):
                hearingJsonError = "Invalid .eqpro JSON: \(err.localizedDescription)"
                hearingJsonStatus = nil
            }
        }
    }

    public func reloadSelectedEditableFile(store: EquiliserStore) {
        hearingJsonError = nil
        switch selectedEditableFile {
        case "hearing_profile.json":
            reloadEditableHearingJson()
        case "ai_rules.json":
            editableAiRulesJson = store.exportEditableAiRulesJson()
            hearingJsonStatus = "Reloaded active ai_rules.json"
        default:
            editableEqProJson = store.exportEditableEqProJson()
            hearingJsonStatus = "Reloaded active .eqpro preset"
        }
    }

    public func editableFilePreview(store: EquiliserStore) -> String {
        switch selectedEditableFile {
        case "hearing_profile.json":
            return hearingProfile.exportJson()
        case "ai_rules.json":
            return store.exportEditableAiRulesJson()
        default:
            return store.exportEditableEqProJson()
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
    @ObservedObject public var headTracking: MacHeadTrackingController
    @ObservedObject public var calibrationRunner: MacCalibrationAudioRunner
    public let tokens: MacThemeTokens

    public init(store: EquiliserStore, hudVm: MacStudioHudViewModel, tokens: MacThemeTokens) {
        self.store = store
        self.hudVm = hudVm
        self.console = hudVm.consoleController
        self.headTracking = hudVm.headTrackingController
        self.calibrationRunner = hudVm.calibrationRunner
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

                // AI 3-Mode Switch (Strict Manual / Autonomous / Hybrid Isolation)
                Picker("AI Mode", selection: $hudVm.aiMode) {
                    ForEach(MacStudioAiMode.allCases) { mode in
                        Text(mode.rawValue).tag(mode)
                    }
                }
                .pickerStyle(.segmented)
                .frame(maxWidth: 250)
                .onChange(of: hudVm.aiMode) { _, newMode in
                    switch newMode {
                    case .manualCustom:
                        store.setAiControlMode(.manualCustom)
                    case .autonomousAi:
                        store.setAiControlMode(.autonomousAiAutopilot)
                    case .hybridGuided:
                        store.setAiControlMode(.hybridGuidedAi)
                    }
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
        let fx = store.config.studioSpatialFx
        let irOptions = ["Off (Bypass)", "Studio Booth", "Studio Hall", "Warm Tube", "Living Room"]
        return VStack(alignment: .leading, spacing: 8) {
            HStack {
                Text("FX & SPATIAL MASTERING RACK")
                    .font(.system(size: 11, weight: .bold, design: .monospaced))
                    .foregroundStyle(tokens.accentPrimary)
                Spacer()
                Toggle("CoreDSP C++20 v2", isOn: Binding(
                    get: { store.config.useCoreDspV2 },
                    set: { store.setUseCoreDspV2($0) }
                ))
                .toggleStyle(.switch)
                .controlSize(.small)
            }

            Toggle("Dynamic EQ (Per-Band Threshold)", isOn: Binding(
                get: { fx.dynamicEqEnabled },
                set: { enabled in
                    hudVm.dynamicEqEnabled = enabled
                    store.updateStudioSpatialFx { $0.dynamicEqEnabled = enabled }
                }
            ))
            HStack {
                Toggle("24-Band Sibilance Suppressor", isOn: Binding(
                    get: { fx.suppressor24BandEnabled },
                    set: { enabled in store.updateStudioSpatialFx { $0.suppressor24BandEnabled = enabled } }
                ))
                Text("\(Int(fx.suppressor24BandDepthPercent))%")
                    .font(.caption)
                Slider(value: Binding(
                    get: { fx.suppressor24BandDepthPercent },
                    set: { val in
                        hudVm.suppressor24BandDepth = val
                        store.updateStudioSpatialFx {
                            $0.suppressor24BandDepthPercent = val
                            if val > 0.5 { $0.suppressor24BandEnabled = true }
                        }
                    }
                ), in: 0...100)
            }

            Toggle("Mid / Side (M/S) Independent EQ", isOn: Binding(
                get: { fx.midSideEqEnabled },
                set: { enabled in
                    hudVm.midSideEqEnabled = enabled
                    store.updateStudioSpatialFx { $0.midSideEqEnabled = enabled }
                }
            ))
            if fx.midSideEqEnabled {
                HStack(spacing: 12) {
                    Text(String(format: "Mid %+.1f dB", fx.midGainDb)).font(.caption)
                    Slider(value: Binding(
                        get: { fx.midGainDb },
                        set: { val in
                            hudVm.midGainDb = val
                            store.updateStudioSpatialFx { $0.midGainDb = val }
                        }
                    ), in: -6.0...6.0)
                    Text(String(format: "Side %+.1f dB", fx.sideGainDb)).font(.caption)
                    Slider(value: Binding(
                        get: { fx.sideGainDb },
                        set: { val in
                            hudVm.sideGainDb = val
                            store.updateStudioSpatialFx { $0.sideGainDb = val }
                        }
                    ), in: -6.0...6.0)
                }
            }

            HStack {
                Toggle("Analog Tube Exciter", isOn: Binding(
                    get: { fx.analogExciterEnabled },
                    set: { enabled in store.updateStudioSpatialFx { $0.analogExciterEnabled = enabled } }
                ))
                Text("\(Int(fx.analogExciterDrivePercent))%").font(.caption)
                Slider(value: Binding(
                    get: { fx.analogExciterDrivePercent },
                    set: { val in
                        hudVm.analogExciterDrive = val
                        store.updateStudioSpatialFx {
                            $0.analogExciterDrivePercent = val
                            if val > 0.5 { $0.analogExciterEnabled = true }
                        }
                    }
                ), in: 0...100)
            }

            HStack(spacing: 8) {
                Toggle("FIR Convolver IR", isOn: Binding(
                    get: { fx.firConvolverEnabled },
                    set: { enabled in
                        store.updateStudioSpatialFx {
                            $0.firConvolverEnabled = enabled
                            if enabled && $0.firConvolverIrName.lowercased().hasPrefix("off") {
                                $0.firConvolverIrName = "Studio Booth"
                            }
                        }
                    }
                ))
                Picker("IR Profile", selection: Binding(
                    get: { irOptions.contains(fx.firConvolverIrName) ? fx.firConvolverIrName : "Off (Bypass)" },
                    set: { ir in
                        hudVm.firConvolverIr = ir
                        store.updateStudioSpatialFx {
                            $0.firConvolverIrName = ir
                            $0.firConvolverEnabled = !ir.lowercased().hasPrefix("off")
                        }
                    }
                )) {
                    ForEach(irOptions, id: \.self) { ir in
                        Text(ir).tag(ir)
                    }
                }
                .frame(maxWidth: 160)
                Text("Wet \(Int(fx.firConvolverWetPercent))%").font(.caption)
                Slider(value: Binding(
                    get: { fx.firConvolverWetPercent },
                    set: { val in store.updateStudioSpatialFx { $0.firConvolverWetPercent = val } }
                ), in: 0...100)
                .frame(maxWidth: 110)
            }

            Toggle("BS2B Crossfeed & SOFA HRTF", isOn: Binding(
                get: { fx.bs2bCrossfeedEnabled || hudVm.bs2bCrossfeedEnabled },
                set: { enabled in
                    hudVm.bindHardwareCallbacksIfNeeded(store: store)
                    hudVm.bs2bCrossfeedEnabled = enabled
                    headTracking.setBs2bCrossfeedEnabled(enabled)
                    store.setHeadTrackingPose(headTracking.pose)
                    store.updateStudioSpatialFx {
                        $0.bs2bCrossfeedEnabled = enabled
                        $0.hrtfEnabled = enabled || hudVm.headTrackingEnabled
                    }
                }
            ))
            HStack {
                Toggle("AirPods CoreMotion Head-Tracking", isOn: $hudVm.headTrackingEnabled)
                    .onChange(of: hudVm.headTrackingEnabled) { _, enabled in
                        hudVm.bindHardwareCallbacksIfNeeded(store: store)
                        headTracking.setHeadTrackingEnabled(enabled)
                        store.setHeadTrackingPose(headTracking.pose)
                        store.updateStudioSpatialFx { $0.hrtfEnabled = enabled || fx.bs2bCrossfeedEnabled }
                    }
                Button("Recenter") {
                    headTracking.recenter()
                    store.setHeadTrackingPose(headTracking.pose)
                }
                Spacer()
                Text(String(format: "%@ • Yaw %+.0f° Pitch %+.0f°", headTracking.pose.sourceLabel, headTracking.pose.yawDeg, headTracking.pose.pitchDeg))
                    .font(.system(size: 10, design: .monospaced))
                    .foregroundStyle(tokens.textSecondary)
            }
            Toggle("CoreAudio Hog Mode (Direct DAC Bit-Perfect Bypass)", isOn: Binding(
                get: { hudVm.hogModeEnabled },
                set: { hudVm.setHogModeEnabled($0, store: store) }
            ))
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
                .onChange(of: hudVm.hardwareSampleRateLock) { _, mode in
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
            HStack {
                Text("TARGET CURVE MORPH (UNITY-TRIMMED DSP STAGE) • MATCH EQ")
                    .font(.system(size: 11, weight: .bold, design: .monospaced))
                    .foregroundStyle(tokens.accentSecondary)
                Spacer()
                Text(String(format: "Unity Trim: %+.2f dB", hudVm.targetMorphUnityTrimDb))
                    .font(.system(size: 10, design: .monospaced))
                    .foregroundStyle(tokens.textSecondary)
                Toggle("Enable", isOn: Binding(
                    get: { hudVm.targetMorphState.enabled },
                    set: {
                        hudVm.targetMorphState.enabled = $0
                        hudVm.applyTargetMorphState(store: store)
                    }
                ))
                .labelsHidden()
                Button("Reset") {
                    hudVm.resetTargetMorph(store: store)
                }
            }
            HStack(spacing: 6) {
                Picker("Anchor A", selection: $hudVm.targetMorphState.primaryAnchor) {
                    ForEach(MacTargetCurveAnchor.allCases) { anchor in
                        Text(anchor.displayName).tag(anchor)
                    }
                }
                .onChange(of: hudVm.targetMorphState.primaryAnchor) { _, _ in
                    hudVm.targetMorphState.enabled = true
                    hudVm.applyTargetMorphState(store: store)
                }
                Picker("Anchor B", selection: $hudVm.targetMorphState.secondaryAnchor) {
                    ForEach(MacTargetCurveAnchor.allCases) { anchor in
                        Text(anchor.displayName).tag(anchor)
                    }
                }
                .onChange(of: hudVm.targetMorphState.secondaryAnchor) { _, _ in
                    hudVm.targetMorphState.enabled = true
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
                            hudVm.targetMorphState.enabled = true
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
                            hudVm.targetMorphState.enabled = true
                            hudVm.targetMorphState.bassShelfDb = $0
                            hudVm.applyTargetMorphState(store: store)
                        }
                    ),
                    in: -6.0...9.0
                )
            }

            // Real 10-second Reference Track Match EQ Capture
            HStack(spacing: 8) {
                if hudVm.isCapturingReferenceMatch {
                    Button("Cancel Capture") {
                        hudVm.cancelReferenceMatchCapture()
                    }
                    ProgressView(value: hudVm.referenceMatchProgress)
                        .frame(width: 110)
                } else {
                    Button("Start 10s Reference Match EQ") {
                        hudVm.startReferenceMatchCapture(store: store)
                    }
                }
                if hudVm.lastReferenceMatchResult != nil && !hudVm.isCapturingReferenceMatch {
                    Button("Apply Match EQ") {
                        hudVm.applyLastReferenceMatch(store: store)
                    }
                    .buttonStyle(.borderedProminent)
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
                    hudVm.applySoundPrompt(store: store)
                }
            }

            Divider()

            // 60-Second L/R Audiogram Test Wizard
            VStack(alignment: .leading, spacing: 6) {
                HStack {
                    Text("60s L/R EAR AUDIOGRAM TEST")
                        .font(.system(size: 11, weight: .bold, design: .monospaced))
                        .foregroundStyle(tokens.accentPrimary)
                    Spacer()
                    Text(calibrationRunner.audiogramStatus)
                        .font(.system(size: 10, design: .monospaced))
                        .foregroundStyle(tokens.textSecondary)
                }
                if calibrationRunner.isAudiogramActive {
                    HStack(spacing: 8) {
                        Text("\(calibrationRunner.audiogramCurrentEarLabel) • \(Int(calibrationRunner.audiogramCurrentFreqHz)) Hz • \(Int(calibrationRunner.audiogramCurrentLevelDbHl)) dB HL")
                            .font(.caption)
                        Slider(value: $calibrationRunner.audiogramCurrentLevelDbHl, in: 0.0...65.0, step: 5.0)
                        Button("Replay Tone") {
                            calibrationRunner.playCurrentAudiogramTone()
                        }
                        Button("Confirm & Next") {
                            if let finished = calibrationRunner.confirmAudiogramStep(
                                compensationStrength: hudVm.hearingProfile.compensationStrength
                            ) {
                                hudVm.applyHearingProfile(finished, store: store)
                            }
                        }
                        .buttonStyle(.borderedProminent)
                        Button("Cancel") {
                            calibrationRunner.cancelAudiogram()
                        }
                    }
                } else {
                    HStack(spacing: 8) {
                        Button("Start 60s L/R Audiogram") {
                            calibrationRunner.startAudiogramWizard()
                        }
                        Toggle("L/R Compensation Active", isOn: Binding(
                            get: { hudVm.hearingProfile.enabled },
                            set: { enabled in
                                var next = hudVm.hearingProfile
                                next.enabled = enabled
                                hudVm.applyHearingProfile(next, store: store)
                            }
                        ))
                    }
                }
            }

            // Editable Studio Profile Files (Live Editable hearing_profile.json, .eqpro, ai_rules.json)
            Picker("Editable File", selection: $hudVm.selectedEditableFile) {
                Text("hearing_profile.json").tag("hearing_profile.json")
                Text(".eqpro").tag(".eqpro")
                Text("ai_rules.json").tag("ai_rules.json")
            }
            .pickerStyle(.segmented)
            .onChange(of: hudVm.selectedEditableFile) { _, _ in
                hudVm.reloadSelectedEditableFile(store: store)
            }

            TextEditor(text: Binding(
                get: {
                    switch hudVm.selectedEditableFile {
                    case "hearing_profile.json": return hudVm.editableHearingJson
                    case "ai_rules.json": return hudVm.editableAiRulesJson
                    default: return hudVm.editableEqProJson
                    }
                },
                set: { updated in
                    switch hudVm.selectedEditableFile {
                    case "hearing_profile.json": hudVm.editableHearingJson = updated
                    case "ai_rules.json": hudVm.editableAiRulesJson = updated
                    default: hudVm.editableEqProJson = updated
                    }
                }
            ))
            .font(.system(size: 10, design: .monospaced))
            .frame(minHeight: 110, maxHeight: 160)
            .padding(6)
            .background(tokens.elevatedSurface)
            .clipShape(RoundedRectangle(cornerRadius: 8, style: .continuous))

            if let err = hudVm.hearingJsonError {
                Text(err)
                    .font(.system(size: 10, design: .monospaced))
                    .foregroundStyle(Color.red)
            } else if let ok = hudVm.hearingJsonStatus {
                Text(ok)
                    .font(.system(size: 10, design: .monospaced))
                    .foregroundStyle(Color.green)
            }
            HStack(spacing: 8) {
                Button("Validate & Apply \(hudVm.selectedEditableFile)") {
                    hudVm.validateAndApplySelectedFile(store: store)
                }
                .buttonStyle(.borderedProminent)
                Button("Reload") {
                    hudVm.reloadSelectedEditableFile(store: store)
                }
                Spacer()
            }
        }
        .padding(12)
        .background(tokens.cardSurface)
        .clipShape(RoundedRectangle(cornerRadius: 14, style: .continuous))
    }

    private var visualsAndDiagnosticCard: some View {
        VStack(alignment: .leading, spacing: 10) {
            Text("VISUALS, DIAGNOSTICS & OPT-IN ACOUSTIC CALIBRATION")
                .font(.system(size: 11, weight: .bold, design: .monospaced))
                .foregroundStyle(tokens.accentPrimary)
            HStack(spacing: 8) {
                Button("Gaming FPS") { store.selectPreset("competitive_gaming_fps") }
                Button("Night Mode") { store.setNightModeEnabled(!store.config.nightModeEnabled) }
                Button("Ear Health: -0.5 dBFS Guard") { store.requestVolumeBoost(100.0) }
            }

            Divider()

            // Opt-In 5-Second Mic-Assisted Speaker / Room / Ear-Seal Calibration
            VStack(alignment: .leading, spacing: 6) {
                HStack {
                    Text("OPT-IN 5s MIC ACOUSTIC CALIBRATION")
                        .font(.system(size: 10, weight: .bold, design: .monospaced))
                        .foregroundStyle(tokens.accentSecondary)
                    Spacer()
                    Picker("Mode", selection: $calibrationRunner.calibrationMode) {
                        Text("Speaker").tag(MacAcousticCalibrationMode.speakerResonance)
                        Text("Room").tag(MacAcousticCalibrationMode.roomModes)
                        Text("Ear-Seal").tag(MacAcousticCalibrationMode.earSealCheck)
                    }
                    .pickerStyle(.segmented)
                    .frame(maxWidth: 220)
                }
                HStack(spacing: 8) {
                    if calibrationRunner.isCalibrating {
                        Button("Cancel 5s Sweep") {
                            calibrationRunner.cancelMicCalibration()
                        }
                        ProgressView(value: calibrationRunner.calibrationProgress)
                            .frame(width: 110)
                    } else {
                        Button("Start 5s Calibration Sweep") {
                            calibrationRunner.startOptInMicCalibration(mode: calibrationRunner.calibrationMode)
                        }
                    }
                    if let res = calibrationRunner.lastCalibrationResult, !calibrationRunner.isCalibrating {
                        Button("Apply Corrective PEQ") {
                            console.recordBeforeEdit(bands: store.config.bands, preampDb: store.config.preampDb)
                            store.applyCorrectiveBandDeltas(
                                res.correctivePeqDb,
                                lockedIndices: console.lockedBandIndices,
                                sourceLabel: "5s Acoustic Calibration PEQ"
                            )
                        }
                        .buttonStyle(.borderedProminent)
                    }
                    Text(calibrationRunner.calibrationStatus)
                        .font(.system(size: 10, design: .monospaced))
                        .foregroundStyle(tokens.textSecondary)
                }
            }

            Divider()

            // Headphone & Speaker Diagnostic Suite (Real Audio Playback)
            VStack(alignment: .leading, spacing: 6) {
                HStack {
                    Text("HEADPHONE & SPEAKER DIAGNOSTIC SUITE")
                        .font(.system(size: 10, weight: .bold, design: .monospaced))
                        .foregroundStyle(tokens.accentPrimary)
                    Spacer()
                    Text(calibrationRunner.activeDiagnosticLabel)
                        .font(.system(size: 10, design: .monospaced))
                        .foregroundStyle(calibrationRunner.isPlayingDiagnostic ? tokens.accentPrimary : tokens.textSecondary)
                }
                HStack(spacing: 6) {
                    Button("20–20k Sweep") { calibrationRunner.playLogSineSweep() }
                    Button("L Only") { calibrationRunner.playPhaseCheck(.leftOnly) }
                    Button("R Only") { calibrationRunner.playPhaseCheck(.rightOnly) }
                    Button("0° Mono") { calibrationRunner.playPhaseCheck(.inPhaseMono) }
                    Button("180° Phase") { calibrationRunner.playPhaseCheck(.outOfPhase180) }
                    Button("Stop") { calibrationRunner.stopPlayback() }
                        .disabled(!calibrationRunner.isPlayingDiagnostic)
                }
                HStack(spacing: 8) {
                    Text("Bass Rattle \(Int(hudVm.diagnosticBassRattleHz)) Hz")
                        .font(.caption)
                    Slider(value: $hudVm.diagnosticBassRattleHz, in: 20.0...100.0, step: 5.0)
                        .frame(maxWidth: 130)
                    Button("Play Bass") { calibrationRunner.playBassRattle(freqHz: hudVm.diagnosticBassRattleHz) }
                    Button("Pink") { calibrationRunner.playDiagnosticNoise(.pink) }
                    Button("White") { calibrationRunner.playDiagnosticNoise(.white) }
                    Button("Brown") { calibrationRunner.playDiagnosticNoise(.brown) }
                }
            }

            Divider()

            // Part 6 Daily Power Modes (Gaming FPS, Car / Metro, Bike Wind-Cut)
            VStack(alignment: .leading, spacing: 6) {
                Text(store.tr("power_modes_header"))
                    .font(.system(size: 10, weight: .bold, design: .monospaced))
                    .foregroundStyle(tokens.accentPrimary)
                HStack(spacing: 12) {
                    Toggle("Gaming FPS", isOn: Binding(
                        get: { store.config.gamingFpsMode.enabled },
                        set: { enabled in store.updateGamingFpsMode { $0.enabled = enabled } }
                    ))
                    Picker("FPS Profile", selection: Binding(
                        get: { store.config.gamingFpsMode.profile },
                        set: { p in store.updateGamingFpsMode { $0.profile = p } }
                    )) {
                        ForEach(MacGamingFpsProfile.allCases, id: \.self) { prof in
                            Text(prof.displayName).tag(prof)
                        }
                    }
                    .frame(maxWidth: 165)
                    Toggle("Gunshot Limiter", isOn: Binding(
                        get: { store.config.gamingFpsMode.gunshotLimiterEnabled },
                        set: { enabled in store.updateGamingFpsMode { $0.gunshotLimiterEnabled = enabled } }
                    ))
                }
                HStack(spacing: 12) {
                    Toggle("Car / Metro Mode", isOn: Binding(
                        get: { store.config.carMode.enabled },
                        set: { enabled in store.updateCarMode { $0.enabled = enabled } }
                    ))
                    Picker("Road Noise", selection: Binding(
                        get: { store.config.carMode.roadNoiseLevel },
                        set: { lvl in store.updateCarMode { $0.roadNoiseLevel = lvl } }
                    )) {
                        ForEach(MacCarRoadNoiseLevel.allCases, id: \.self) { lvl in
                            Text(lvl.displayName).tag(lvl)
                        }
                    }
                    .frame(maxWidth: 165)
                }
                HStack(spacing: 12) {
                    Toggle(store.tr("bike_mode_title"), isOn: Binding(
                        get: { store.config.bikeMode.enabled },
                        set: { enabled in store.updateBikeMode { $0.enabled = enabled } }
                    ))
                    Text("Wind HPF \(Int(store.config.bikeMode.windNoiseHpfHz)) Hz")
                        .font(.caption)
                    Slider(value: Binding(
                        get: { store.config.bikeMode.windNoiseHpfHz },
                        set: { hz in store.updateBikeMode { $0.windNoiseHpfHz = hz } }
                    ), in: 75.0...160.0, step: 5.0)
                    .frame(maxWidth: 140)
                }
            }

            Divider()

            // Ambient Focus & Sleep Mixer (Lock-Free Synthesis) + Ear Health WHO 85 dB(A) Guard
            VStack(alignment: .leading, spacing: 6) {
                HStack {
                    Text(store.tr("ambient_mixer_header"))
                        .font(.system(size: 10, weight: .bold, design: .monospaced))
                        .foregroundStyle(tokens.accentSecondary)
                    Spacer()
                    Toggle("Enable", isOn: Binding(
                        get: { store.config.ambientMixer.enabled },
                        set: { enabled in store.updateAmbientMixer { $0.enabled = enabled } }
                    ))
                    .labelsHidden()
                }
                HStack(spacing: 10) {
                    Text("Master \(Int(store.config.ambientMixer.masterLevel * 100))%").font(.caption)
                    Slider(value: Binding(
                        get: { store.config.ambientMixer.masterLevel },
                        set: { v in store.updateAmbientMixer { $0.masterLevel = v } }
                    ), in: 0...1)
                    Text("Rain \(Int(store.config.ambientMixer.rainLevel * 100))%").font(.caption)
                    Slider(value: Binding(
                        get: { store.config.ambientMixer.rainLevel },
                        set: { v in store.updateAmbientMixer { $0.rainLevel = v } }
                    ), in: 0...1)
                    Text("Brown \(Int(store.config.ambientMixer.brownNoiseLevel * 100))%").font(.caption)
                    Slider(value: Binding(
                        get: { store.config.ambientMixer.brownNoiseLevel },
                        set: { v in store.updateAmbientMixer { $0.brownNoiseLevel = v } }
                    ), in: 0...1)
                    Text("Vinyl \(Int(store.config.ambientMixer.vinylCrackleLevel * 100))%").font(.caption)
                    Slider(value: Binding(
                        get: { store.config.ambientMixer.vinylCrackleLevel },
                        set: { v in store.updateAmbientMixer { $0.vinylCrackleLevel = v } }
                    ), in: 0...1)
                }
                HStack(spacing: 10) {
                    Text(String(format: "EAR HEALTH: %.1f dB(A) • Dose %.1f%% • %@", store.earHealthSplDbA, store.earHealthDailyDosePercent, store.earHealthRisk.rawValue))
                        .font(.system(size: 10, weight: .bold, design: .monospaced))
                        .foregroundStyle(store.earHealthRisk == .safe ? Color.green : Color.orange)
                    Spacer()
                    Toggle("Max-dB Lock (\(Int(store.config.earHealthMaxBoostDb)) dB)", isOn: Binding(
                        get: { store.config.earHealthMaxDbLockEnabled },
                        set: { locked in store.setEarHealthSafetyLock(enabled: locked, maxBoostDb: store.config.earHealthMaxBoostDb) }
                    ))
                    Button("Reset Dose") { store.resetEarHealthDailyDose() }
                }
            }

            Divider()

            // Part 6 Ecosystem Sync: QR Presets, LAN Remote PIN, Watch Party Clock, AES-256-GCM Cloud Backup
            VStack(alignment: .leading, spacing: 6) {
                Text(store.tr("ecosystem_sync_header"))
                    .font(.system(size: 10, weight: .bold, design: .monospaced))
                    .foregroundStyle(tokens.accentPrimary)
                HStack(spacing: 8) {
                    Button("Copy QR Preset (EQQR2)") {
                        hudVm.qrImportText = store.exportCurrentPresetQrCode()
                    }
                    TextField("Paste EQQR2:... code", text: $hudVm.qrImportText)
                        .textFieldStyle(.roundedBorder)
                    Button("Import QR") {
                        _ = store.importPresetFromQrCode(hudVm.qrImportText)
                    }
                }
                HStack(spacing: 10) {
                    Text("LAN Remote PIN: \(store.lanPairingPin) (port \(MacLanStudioProtocol.defaultPort))")
                        .font(.system(size: 10, design: .monospaced))
                    Button("Rotate PIN") { store.rotateLanPairingPin() }
                    Spacer()
                    Text("Watch Party UDP:\(MacWatchPartyProtocol.defaultUdpPort) • Offset \(store.watchPartyClockSync.offsetUs)us • RTT \(store.watchPartyClockSync.rttUs)us")
                        .font(.system(size: 10, design: .monospaced))
                        .foregroundStyle(tokens.textSecondary)
                }
                HStack(spacing: 8) {
                    SecureField("AES-256 Passphrase (6+ chars)", text: $hudVm.cloudPassphrase)
                        .textFieldStyle(.roundedBorder)
                        .frame(maxWidth: 210)
                    Button("Encrypt Backup") {
                        switch store.encryptConfigForCloud(passphrase: hudVm.cloudPassphrase) {
                        case .success(let env):
                            hudVm.cloudEnvelopeText = env
                            hudVm.cloudStatusText = "Encrypted EQSYNC2 envelope copied"
                        case .failure(let err):
                            hudVm.cloudStatusText = err.localizedDescription
                        }
                    }
                    Button("Decrypt & Restore") {
                        switch store.decryptAndRestoreCloudEnvelope(hudVm.cloudEnvelopeText, passphrase: hudVm.cloudPassphrase) {
                        case .success(let msg): hudVm.cloudStatusText = msg
                        case .failure(let err): hudVm.cloudStatusText = err.localizedDescription
                        }
                    }
                    Text(hudVm.cloudStatusText)
                        .font(.system(size: 10, design: .monospaced))
                        .foregroundStyle(tokens.textSecondary)
                        .lineLimit(1)
                }
                TextField("EQSYNC2 encrypted envelope JSON", text: $hudVm.cloudEnvelopeText)
                    .textFieldStyle(.roundedBorder)
                    .font(.system(size: 10, design: .monospaced))
            }
        }
        .padding(12)
        .background(tokens.cardSurface)
        .clipShape(RoundedRectangle(cornerRadius: 14, style: .continuous))
    }
}
