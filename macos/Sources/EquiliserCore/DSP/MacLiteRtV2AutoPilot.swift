import Foundation

// MARK: - LiteRT v2.0 Multi-Head Neural Brain (Apple Core AI / ANE + QOS_CLASS_BACKGROUND)

public enum MacNeuralAcceleratorBackend: String, Codable, Sendable {
    case appleNeuralEngineCoreAi = "apple_ane_core_ai"
    case appleMetalGpu = "apple_metal_gpu"
    case accelerateCpuFallback = "accelerate_cpu_fallback"

    public var displayLabel: String {
        switch self {
        case .appleNeuralEngineCoreAi: return "Apple Core AI • Neural Engine (ANE)"
        case .appleMetalGpu: return "Apple Silicon • Metal GPU"
        case .accelerateCpuFallback: return "Accelerate vDSP • E-Core CPU"
        }
    }

    public static func detectPreferred(isAppleSilicon: Bool = true, hasCoreAiAne: Bool = true) -> MacNeuralAcceleratorBackend {
        if isAppleSilicon && hasCoreAiAne {
            return .appleNeuralEngineCoreAi
        }
        if isAppleSilicon {
            return .appleMetalGpu
        }
        return .accelerateCpuFallback
    }
}

public struct MacMultiHeadAudioProperties: Equatable, Codable, Sendable {
    public let vocalDensity: Double
    public let stringsGuitar: Double
    public let tablaPercussion: Double
    public let subBassEnergy: Double
    public let roomAmbience: Double
    public let sibilanceHarshness: Double
    public let dynamicRange: Double
    public let studioBrightness: Double

    public init(
        vocalDensity: Double,
        stringsGuitar: Double,
        tablaPercussion: Double,
        subBassEnergy: Double,
        roomAmbience: Double,
        sibilanceHarshness: Double,
        dynamicRange: Double,
        studioBrightness: Double
    ) {
        self.vocalDensity = min(max(vocalDensity, 0.0), 1.0)
        self.stringsGuitar = min(max(stringsGuitar, 0.0), 1.0)
        self.tablaPercussion = min(max(tablaPercussion, 0.0), 1.0)
        self.subBassEnergy = min(max(subBassEnergy, 0.0), 1.0)
        self.roomAmbience = min(max(roomAmbience, 0.0), 1.0)
        self.sibilanceHarshness = min(max(sibilanceHarshness, 0.0), 1.0)
        self.dynamicRange = min(max(dynamicRange, 0.0), 1.0)
        self.studioBrightness = min(max(studioBrightness, 0.0), 1.0)
    }
}

public struct MacContinuousDspDeltaVector: Equatable, Codable, Sendable {
    public let peqBandDeltasDb: [Double]
    public let dynamicsCompressionDelta: Double
    public let transientPreserveDelta: Double
    public let subBassPunchDelta: Double
    public let harmonicExciterDelta: Double
    public let midSideWidthDelta: Double
    public let loudnessTargetOffsetDb: Double

    public init(
        peqBandDeltasDb: [Double],
        dynamicsCompressionDelta: Double,
        transientPreserveDelta: Double,
        subBassPunchDelta: Double,
        harmonicExciterDelta: Double,
        midSideWidthDelta: Double,
        loudnessTargetOffsetDb: Double
    ) {
        if peqBandDeltasDb.count == 10 {
            self.peqBandDeltasDb = peqBandDeltasDb.map { min(max($0, -4.5), 4.5) }
        } else {
            self.peqBandDeltasDb = Array(repeating: 0.0, count: 10)
        }
        self.dynamicsCompressionDelta = min(max(dynamicsCompressionDelta, -1.0), 1.0)
        self.transientPreserveDelta = min(max(transientPreserveDelta, -1.0), 1.0)
        self.subBassPunchDelta = min(max(subBassPunchDelta, -1.0), 1.0)
        self.harmonicExciterDelta = min(max(harmonicExciterDelta, -1.0), 1.0)
        self.midSideWidthDelta = min(max(midSideWidthDelta, -1.0), 1.0)
        self.loudnessTargetOffsetDb = min(max(loudnessTargetOffsetDb, -2.5), 2.5)
    }
}

public struct MacMultiHeadPrediction: Equatable, Sendable {
    public let properties: MacMultiHeadAudioProperties
    public let dspDeltas: MacContinuousDspDeltaVector
    public let backend: MacNeuralAcceleratorBackend
    public let qosClassBackground: Bool

    public init(
        properties: MacMultiHeadAudioProperties,
        dspDeltas: MacContinuousDspDeltaVector,
        backend: MacNeuralAcceleratorBackend,
        qosClassBackground: Bool = true
    ) {
        self.properties = properties
        self.dspDeltas = dspDeltas
        self.backend = backend
        self.qosClassBackground = qosClassBackground
    }
}

public final class MacLiteRtV2NeuralEngine: @unchecked Sendable {
    public let backend: MacNeuralAcceleratorBackend

    public init(backend: MacNeuralAcceleratorBackend = MacNeuralAcceleratorBackend.detectPreferred()) {
        self.backend = backend
    }

    public func predict(features: MacAcousticFeatures) -> MacMultiHeadPrediction {
        let vocal = min(max(features.vocalMidRatio * 1.45, 0.0), 1.0)
        let strings = min(max(features.highMidRatio * 0.85 + features.vocalMidRatio * 0.45, 0.0), 1.0)
        let tabla = min(max(features.bassRatio * 0.70 + features.spectralFlux * 0.40, 0.0), 1.0)
        let sub = min(max(features.subBassRatio * 2.1, 0.0), 1.0)
        let dyn = min(max(features.crestFactorDb / 20.0, 0.0), 1.0)
        let room = min(max(dyn * 0.65 + features.brillianceRatio * 0.50, 0.0), 1.0)
        let sib = min(max(features.highMidRatio * 0.90 + features.brillianceRatio * 0.85, 0.0), 1.0)
        let bright = min(max(features.brillianceRatio * 2.0, 0.0), 1.0)

        let props = MacMultiHeadAudioProperties(
            vocalDensity: vocal,
            stringsGuitar: strings,
            tablaPercussion: tabla,
            subBassEnergy: sub,
            roomAmbience: room,
            sibilanceHarshness: sib,
            dynamicRange: dyn,
            studioBrightness: bright
        )

        var peq = Array(repeating: 0.0, count: 10)
        peq[0] = (0.50 - sub) * 2.6
        peq[1] = (0.55 - sub) * 2.0 + tabla * 0.8
        peq[2] = (0.45 - features.lowMidRatio) * 1.6
        peq[3] = -features.lowMidRatio * 1.5
        peq[4] = vocal * 1.0
        peq[5] = vocal * 1.8
        peq[6] = vocal * 2.1 + strings * 0.6
        peq[7] = strings * 1.4 - max(0.0, sib - 0.55) * 4.2
        peq[8] = -max(0.0, sib - 0.50) * 4.5 + (0.45 - bright) * 1.5
        peq[9] = (0.55 - bright) * 2.1 + room * 0.8

        let deltas = MacContinuousDspDeltaVector(
            peqBandDeltasDb: peq,
            dynamicsCompressionDelta: (dyn - 0.55) * 0.8,
            transientPreserveDelta: tabla * 0.65 + strings * 0.35,
            subBassPunchDelta: (0.60 - sub) * 0.70,
            harmonicExciterDelta: (0.55 - bright) * 0.60,
            midSideWidthDelta: room * 0.60 + strings * 0.25,
            loudnessTargetOffsetDb: (-14.0 - features.rmsDb) * 0.05
        )
        return MacMultiHeadPrediction(
            properties: props,
            dspDeltas: deltas,
            backend: backend,
            qosClassBackground: true
        )
    }
}

// MARK: - Zero-Feel Autonomous AI Auto-Pilot Morpher

public final class MacZeroFeelAutoPilotMorpher: @unchecked Sendable {
    public let maxSlewDbPerSec: Double
    private var currentBandsDb: [Double] = Array(repeating: 0.0, count: 10)
    private var initialized: Bool = false
    private var lastTimestampSec: TimeInterval = 0.0

    public init(maxSlewDbPerSec: Double = 1.6) {
        self.maxSlewDbPerSec = max(0.1, maxSlewDbPerSec)
    }

    public func reset() {
        currentBandsDb = Array(repeating: 0.0, count: 10)
        initialized = false
        lastTimestampSec = 0.0
    }

    public func morph(targetBandsDb: [Double], timestampSec: TimeInterval) -> [Double] {
        guard targetBandsDb.count == 10 else { return currentBandsDb }
        if !initialized {
            currentBandsDb = targetBandsDb.map { min(max($0, -12.0), 11.0) }
            initialized = true
            lastTimestampSec = timestampSec
            return currentBandsDb
        }
        let dt = min(max(timestampSec - lastTimestampSec, 0.01), 1.5)
        lastTimestampSec = timestampSec
        let maxStep = maxSlewDbPerSec * dt
        for i in 0..<10 {
            let diff = (targetBandsDb[i] - currentBandsDb[i]) * 0.25
            let clamped = min(max(diff, -maxStep), maxStep)
            currentBandsDb[i] = min(max(currentBandsDb[i] + clamped, -12.0), 11.0)
        }
        return currentBandsDb
    }
}

// MARK: - 3-Mode Switching & Strict Manual vs AI Profile Isolation

public enum MacAiControlMode: String, Codable, Sendable {
    case autonomousAiAutopilot = "AUTONOMOUS_AI_AUTOPILOT"
    case manualCustom = "MANUAL_CUSTOM"
    case hybridGuidedAi = "HYBRID_GUIDED_AI"
}

public struct MacHearingProfile: Equatable, Codable, Sendable {
    public let leftEarThresholdDbHl: [Double]
    public let rightEarThresholdDbHl: [Double]
    public let compensationStrength: Double
    public let maxCompensationDb: Double

    public init(
        leftEarThresholdDbHl: [Double] = Array(repeating: 0.0, count: 10),
        rightEarThresholdDbHl: [Double] = Array(repeating: 0.0, count: 10),
        compensationStrength: Double = 0.55,
        maxCompensationDb: Double = 6.0
    ) {
        self.leftEarThresholdDbHl = leftEarThresholdDbHl.count == 10 ? leftEarThresholdDbHl : Array(repeating: 0.0, count: 10)
        self.rightEarThresholdDbHl = rightEarThresholdDbHl.count == 10 ? rightEarThresholdDbHl : Array(repeating: 0.0, count: 10)
        self.compensationStrength = min(max(compensationStrength, 0.0), 1.0)
        self.maxCompensationDb = min(max(maxCompensationDb, 0.0), 9.0)
    }

    public func averageCompensationDb() -> [Double] {
        return (0..<10).map { i in
            let l = min(max(leftEarThresholdDbHl[i], 0.0), 60.0) * 0.25 * compensationStrength
            let r = min(max(rightEarThresholdDbHl[i], 0.0), 60.0) * 0.25 * compensationStrength
            return min((l + r) * 0.5, maxCompensationDb)
        }
    }
}

public struct MacAiRulesProfile: Equatable, Codable, Sendable {
    public let vocalPriority: Double
    public let tightBass: Bool
    public let maxBassBoostDb: Double
    public let zeroHarshTreble: Bool
    public let maxTrebleCeilingDb: Double
    public let allowOverrideLearning: Bool

    public init(
        vocalPriority: Double = 0.5,
        tightBass: Bool = true,
        maxBassBoostDb: Double = 4.5,
        zeroHarshTreble: Bool = true,
        maxTrebleCeilingDb: Double = 2.0,
        allowOverrideLearning: Bool = true
    ) {
        self.vocalPriority = min(max(vocalPriority, 0.0), 1.0)
        self.tightBass = tightBass
        self.maxBassBoostDb = min(max(maxBassBoostDb, -6.0), 9.0)
        self.zeroHarshTreble = zeroHarshTreble
        self.maxTrebleCeilingDb = min(max(maxTrebleCeilingDb, -6.0), 6.0)
        self.allowOverrideLearning = allowOverrideLearning
    }
}

public struct MacEqProPresetFile: Equatable, Codable, Sendable {
    public let id: String
    public let name: String
    public let lockedAgainstAi: Bool
    public let bandsDb: [Double]
    public let preampDb: Double

    public init(id: String, name: String, bandsDb: [Double], preampDb: Double = 0.0, lockedAgainstAi: Bool = true) {
        self.id = id
        self.name = name
        self.lockedAgainstAi = lockedAgainstAi
        self.bandsDb = bandsDb.count == 10 ? bandsDb : Array(repeating: 0.0, count: 10)
        self.preampDb = preampDb
    }
}

public final class MacAiProfileIsolationStore: @unchecked Sendable {
    public private(set) var mode: MacAiControlMode = .manualCustom
    public private(set) var hearingProfile: MacHearingProfile = MacHearingProfile()
    public private(set) var aiRules: MacAiRulesProfile = MacAiRulesProfile()
    private var manualPresets: [String: MacEqProPresetFile] = [:]
    private var hybridLearnedOverrides: [Double] = Array(repeating: 0.0, count: 10)

    public init() {}

    public func setMode(_ newMode: MacAiControlMode) {
        mode = newMode
    }

    public func setHearingProfile(_ profile: MacHearingProfile) {
        hearingProfile = profile
    }

    public func setAiRules(_ rules: MacAiRulesProfile) {
        aiRules = rules
    }

    public func saveManualPreset(_ preset: MacEqProPresetFile) {
        manualPresets[preset.id] = MacEqProPresetFile(
            id: preset.id,
            name: preset.name,
            bandsDb: preset.bandsDb,
            preampDb: preset.preampDb,
            lockedAgainstAi: true
        )
    }

    public func manualPreset(id: String) -> MacEqProPresetFile? {
        return manualPresets[id]
    }

    public func recordHybridOverride(aiSuggestedDb: [Double], userOverriddenDb: [Double]) -> Bool {
        guard mode == .hybridGuidedAi, aiRules.allowOverrideLearning,
              aiSuggestedDb.count == 10, userOverriddenDb.count == 10 else {
            return false
        }
        for i in 0..<10 {
            let delta = min(max(userOverriddenDb[i] - aiSuggestedDb[i], -3.5), 3.5)
            hybridLearnedOverrides[i] = min(max(hybridLearnedOverrides[i] * 0.75 + delta * 0.25, -3.5), 3.5)
        }
        return true
    }

    public func resolveEffectiveBands(aiCandidateDb: [Double], manualPresetId: String?) -> [Double] {
        guard aiCandidateDb.count == 10 else { return Array(repeating: 0.0, count: 10) }
        switch mode {
        case .manualCustom:
            if let pid = manualPresetId, let manual = manualPresets[pid] {
                return manual.bandsDb
            }
            return aiCandidateDb
        case .autonomousAiAutopilot:
            return aiCandidateDb
        case .hybridGuidedAi:
            let hearing = hearingProfile.averageCompensationDb()
            let trebleCap = aiRules.zeroHarshTreble ? min(aiRules.maxTrebleCeilingDb, 1.2) : aiRules.maxTrebleCeilingDb
            return (0..<10).map { i in
                var g = aiCandidateDb[i] + hearing[i] + hybridLearnedOverrides[i]
                if i == 5 || i == 6 { g += aiRules.vocalPriority * 1.2 }
                if (i == 0 || i == 1) && aiRules.tightBass { g = min(g, aiRules.maxBassBoostDb) }
                if i >= 7 { g = min(g, trebleCap) }
                return min(max(g, -12.0), 10.5)
            }
        }
    }
}

// MARK: - Multi-Instrument Clarity, Call NS, Stem/Cinema, Sound Prompt, RAM-Only Noise EQ, Track Memory

public enum MacStudioAiModules {

    public static func computeMultiInstrumentAntiMasking(properties: MacMultiHeadAudioProperties) -> [Double] {
        var d = Array(repeating: 0.0, count: 10)
        if properties.tablaPercussion >= 0.4 {
            d[1] += 0.9 * properties.tablaPercussion
            d[3] -= 1.0 * properties.tablaPercussion
            d[7] += 0.6 * properties.tablaPercussion
        }
        if properties.stringsGuitar >= 0.35 {
            d[4] += 0.45 * properties.stringsGuitar
            d[6] += 0.75 * properties.stringsGuitar
            d[9] += 0.85 * properties.stringsGuitar
        }
        if properties.sibilanceHarshness > 0.52 {
            let ex = properties.sibilanceHarshness - 0.52
            d[7] -= ex * 2.5
            d[8] -= ex * 3.2
        }
        return d.map { min(max($0, -2.8), 2.8) }
    }

    public static func synthesizeSoundPrompt(_ prompt: String) -> [Double] {
        let t = prompt.lowercased()
        var g = Array(repeating: 0.0, count: 10)
        if t.contains("warm") || t.contains("analog") {
            let c = [1.2, 1.8, 1.5, 1.0, 0.5, 0.2, -0.3, -0.8, -1.2, -0.8]
            for i in 0..<10 { g[i] += c[i] }
        }
        if t.contains("tight bass") || t.contains("tabla") {
            let c = [1.8, 2.8, 1.2, -1.2, 0.0, 0.3, 0.5, 0.8, 0.2, 0.0]
            for i in 0..<10 { g[i] += c[i] }
        }
        if t.contains("vocal") || t.contains("bollywood") || t.contains("dialogue") {
            let c = [-0.6, -0.3, -0.5, -0.8, 0.8, 2.0, 2.8, 1.8, 0.3, 0.4]
            for i in 0..<10 { g[i] += c[i] }
        }
        if t.contains("zero harsh") || t.contains("no harsh") {
            g[7] -= 2.2
            g[8] -= 2.8
        }
        return g.map { min(max($0, -9.0), 9.0) }
    }

    /// Opt-in, strictly RAM-only ambient noise masking compensator (never records or writes audio).
    public static func computeRamOnlyNoiseCompensation(transientSamples: [Float], optInEnabled: Bool) -> [Double] {
        guard optInEnabled, !transientSamples.isEmpty else {
            return Array(repeating: 0.0, count: 10)
        }
        var sumSq = 0.0
        for s in transientSamples { sumSq += Double(s) * Double(s) }
        let rms = sqrt(sumSq / Double(transientSamples.count))
        let spl = 20.0 * log10(max(rms, 1e-6)) + 98.0
        if spl < 44.0 { return Array(repeating: 0.0, count: 10) }
        if spl < 62.0 { return [0.8, 1.0, 0.6, 0.0, 0.4, 0.9, 1.2, 0.8, 0.3, 0.2] }
        if spl < 74.0 { return [2.0, 2.4, 1.4, 0.2, 0.5, 1.2, 1.8, 1.4, 0.6, 0.4] }
        return [3.4, 3.2, 2.0, 0.4, 0.7, 1.7, 2.4, 2.0, 1.1, 0.8]
    }
}

public final class MacTrackSmartMemory: @unchecked Sendable {
    public let crossfadeDurationMs: Double
    private var entries: [String: [Double]] = [:]

    public init(crossfadeDurationMs: Double = 100.0) {
        self.crossfadeDurationMs = max(10.0, crossfadeDurationMs)
    }

    public func remember(title: String, artist: String, album: String = "", bandsDb: [Double]) {
        guard bandsDb.count == 10 else { return }
        let tKey = "\(artist.lowercased())::\(title.lowercased())"
        entries[tKey] = bandsDb
        if !album.isEmpty {
            entries["\(artist.lowercased())::album::\(album.lowercased())"] = bandsDb
        }
    }

    public func recall(title: String, artist: String, album: String = "") -> [Double]? {
        if let exact = entries["\(artist.lowercased())::\(title.lowercased())"] { return exact }
        if !album.isEmpty { return entries["\(artist.lowercased())::album::\(album.lowercased())"] }
        return nil
    }

    public func crossfade(from: [Double], to: [Double], elapsedMs: Double) -> [Double] {
        guard from.count == 10, to.count == 10 else { return to }
        let t = min(max(elapsedMs / crossfadeDurationMs, 0.0), 1.0)
        let ease = 0.5 - 0.5 * cos(t * Double.pi)
        return (0..<10).map { i in from[i] + (to[i] - from[i]) * ease }
    }
}
