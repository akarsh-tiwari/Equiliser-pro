import AppKit
import Combine
import Foundation
import ServiceManagement
import SwiftUI
import UniformTypeIdentifiers

public struct MenuBarCommunityItem: Codable, Identifiable {
    public let id: String
    public let name: String
    public let author: String
    public let bands: [Double]
    public let bassBoostPercent: Double
    public let preampDb: Double
}

@MainActor
public final class MenuBarViewModel: ObservableObject {
    @Published public var config: MenuBarConfig {
        didSet {
            persistConfig()
            dspEngine.applyConfig(config, forceCallClarity: isAutoCallActive)
        }
    }

    @Published public var activeTab: MenuBarPopoverTab = .eq
    @Published public var launchAtLogin: Bool = false
    @Published public var statusBanner: String? = nil
    @Published public var isAutoCallActive: Bool = false
    @Published public var sleepRemainingSec: Int = 0
    @Published public var isSleepFading: Bool = false
    @Published public var showOnboarding: Bool = false
    @Published public var showWhatsNewV3: Bool = false
    @Published public var showRatingPrompt: Bool = false
    @Published public var showVolumeWarning: Bool = false

    public let dspEngine: M4AudioDspEngine
    public let communityItems: [MenuBarCommunityItem] = [
        MenuBarCommunityItem(id: "comm_bollywood_concert", name: "Bollywood Dolby Concert", author: "@AaravAudio", bands: [3.5, 4.2, 2.0, -0.5, 0.8, 2.2, 3.4, 2.8, 2.0, 2.5], bassBoostPercent: 28, preampDb: -2.0),
        MenuBarCommunityItem(id: "comm_sub_earthquake", name: "808 Sub-Bass Earthquake", author: "@BassHeadIN", bands: [6.8, 5.5, 2.6, -1.2, -0.6, 0.5, 1.8, 2.4, 2.0, 1.5], bassBoostPercent: 62, preampDb: -3.5),
        MenuBarCommunityItem(id: "comm_bgmi_footsteps", name: "Competitive FPS Footstep Radar", author: "@ClutchFPS", bands: [-3.0, -2.5, -1.5, 0.0, 1.0, 2.4, 4.8, 5.2, 3.8, 1.8], bassBoostPercent: 0, preampDb: -2.0),
        MenuBarCommunityItem(id: "comm_harman_velvet", name: "Audiophile Harman Velvet", author: "@StudioMaster", bands: [2.2, 2.6, 1.2, -0.6, 0.0, 0.8, 1.6, 2.0, 1.4, 2.2], bassBoostPercent: 12, preampDb: -1.5),
        MenuBarCommunityItem(id: "comm_lofi_midnight", name: "Midnight Lo-Fi Vinyl Study", author: "@RainyBeats", bands: [2.5, 3.2, 2.4, 1.2, 0.4, -0.5, -1.4, -2.2, -3.0, -3.5], bassBoostPercent: 20, preampDb: -1.0)
    ]

    private let defaultsKey = "com.equiliser.pro.menubar.config.v3"
    private let legacyDefaultsKey = "com.equiliser.pro.menubar.config.v1"
    private var cancellables = Set<AnyCancellable>()
    private var preBluetoothPresetId: String? = nil
    private var prePerAppPresetId: String? = nil
    private var pendingBoostPercent: Double = 100.0
    private var sleepTimer: Timer?
    private var sleepEndDate: Date? = nil
    private var autoCandidateId: String? = nil
    private var autoStreak: Int = 0
    private var autoCandidateSince: TimeInterval?

    public init() {
        let engine = M4AudioDspEngine()
        self.dspEngine = engine

        if let data = UserDefaults.standard.data(forKey: defaultsKey),
           let decoded = try? JSONDecoder().decode(MenuBarConfig.self, from: data) {
            self.config = decoded
        } else if let legacy = UserDefaults.standard.data(forKey: legacyDefaultsKey),
                  let migrated = try? JSONDecoder().decode(MenuBarConfig.self, from: legacy) {
            self.config = migrated
        } else {
            var initial = MenuBarConfig()
            if let m4 = SharedPresets.findById("m4_air_speakers_master") {
                initial.activePresetId = m4.id
                initial.bands = m4.bands
                initial.bassBoostPercent = m4.bassBoostPercent
                initial.preampDb = m4.preampDb
            }
            self.config = initial
        }

        self.launchAtLogin = (SMAppService.mainApp.status == .enabled)
        engine.applyConfig(config)

        engine.onRouteChanged = { [weak self] deviceName, routeKind in
            Task { @MainActor in
                self?.handleRouteChange(deviceName: deviceName, routeKind: routeKind)
            }
        }
        engine.onActiveAppsUpdated = { [weak self] activeBundles, callDetected in
            Task { @MainActor in
                self?.handleActiveAppsAndCall(activeBundles: activeBundles, callDetected: callDetected)
            }
        }

        engine.$spectrumLevels
            .receive(on: RunLoop.main)
            .sink { [weak self] levels in
                self?.evaluateAutoPreset(levels: levels)
            }
            .store(in: &cancellables)

        evaluateVersion3Engagement()
    }

    private func evaluateVersion3Engagement() {
        let nowMs = Int64(Date().timeIntervalSince1970 * 1000)
        let firstKey = "com.equiliser.pro.menubar.first_install_ms"
        let sessionsKey = "com.equiliser.pro.menubar.session_count"
        let seenVerKey = "com.equiliser.pro.menubar.last_seen_ver"
        let ratedKey = "com.equiliser.pro.menubar.rated"

        let first = UserDefaults.standard.object(forKey: firstKey) as? Int64 ?? 0
        if first <= 0 {
            UserDefaults.standard.set(nowMs, forKey: firstKey)
        }
        let sessions = UserDefaults.standard.integer(forKey: sessionsKey) + 1
        UserDefaults.standard.set(sessions, forKey: sessionsKey)

        if !config.hasCompletedOnboarding {
            showOnboarding = true
            UserDefaults.standard.set(MenuBarDspConstants.projectVersion, forKey: seenVerKey)
            return
        }
        let lastSeen = UserDefaults.standard.integer(forKey: seenVerKey)
        if lastSeen < MenuBarDspConstants.projectVersion {
            showWhatsNewV3 = true
            UserDefaults.standard.set(MenuBarDspConstants.projectVersion, forKey: seenVerKey)
            return
        }
        let installMs = first > 0 ? first : nowMs
        if !UserDefaults.standard.bool(forKey: ratedKey) &&
            (nowMs - installMs) >= (3 * 86_400_000) &&
            sessions >= 5 {
            showRatingPrompt = true
        }
    }

    public func completeOnboarding() {
        showOnboarding = false
        config.hasCompletedOnboarding = true
    }

    public func dismissRating(permanently: Bool) {
        showRatingPrompt = false
        if permanently {
            UserDefaults.standard.set(true, forKey: "com.equiliser.pro.menubar.rated")
        }
    }

    public var allPresets: [MenuBarPreset] {
        SharedPresets.all + config.customPresets
    }

    public var activePreset: MenuBarPreset? {
        if isAutoCallActive {
            return SharedPresets.findById("call_voice_clarity")
        }
        return allPresets.first { $0.id == config.activePresetId }
    }

    public func toggleLanguage() {
        withAnimation(.easeInOut(duration: 0.18)) {
            config.language = (config.language == .english) ? .hindi : .english
        }
    }

    public func setPopoverVisible(_ visible: Bool) {
        dspEngine.refreshDefaultOutputDeviceName()
        dspEngine.setPopoverVisible(visible, dspEnabled: config.dspEnabled)
    }

    public func selectPreset(id: String) {
        guard let preset = SharedPresets.findById(id) ?? config.customPresets.first(where: { $0.id == id }) else { return }
        withAnimation(.spring(response: 0.28, dampingFraction: 0.82)) {
            config.autoGenrePresetMode = false
            config.activePresetId = preset.id
            config.bands = preset.bands
            config.preampDb = preset.preampDb
            config.autoPreamp = preset.autoPreamp
            config.highPassHz = preset.highPassHz
            config.bassBoostPercent = preset.bassBoostPercent
            config.virtualizerPercent = preset.virtualizerPercent
            config.mbcEnabled = preset.mbcEnabled
            config.volumeBoostPercent = min(max(preset.volumeBoostPercent, 100.0), 200.0)
            config.limiterEnabled = preset.limiterEnabled || config.volumeBoostPercent > 100.5
            config.isModifiedFromPreset = false
            statusBanner = "Preset: \(preset.name) (650ms smooth transition)"
        }
    }

    // MARK: - Bluetooth Auto-Preset & Per-App / Call Clarity

    private func handleRouteChange(deviceName: String, routeKind: MenuBarOutputRouteKind) {
        guard config.bluetoothAutoPresetEnabled else { return }
        if routeKind == .bluetoothHeadphones {
            if preBluetoothPresetId == nil {
                preBluetoothPresetId = config.activePresetId
            }
            if let boundId = config.bluetoothDevicePresets[deviceName] {
                selectPreset(id: boundId)
                statusBanner = "BT Auto-Preset: \(deviceName)"
            }
        } else if let prevId = preBluetoothPresetId {
            preBluetoothPresetId = nil
            selectPreset(id: prevId)
            statusBanner = "Bluetooth disconnected — reverted preset"
        }
    }

    public func bindCurrentPresetToBluetooth() {
        let dev = dspEngine.activeOutputDevice
        config.bluetoothDevicePresets[dev] = config.activePresetId
        statusBanner = "Bound '\(activePreset?.name ?? config.activePresetId)' to \(dev)"
    }

    private func handleActiveAppsAndCall(activeBundles: [String], callDetected: Bool) {
        let shouldCall = (config.callClarityMode == .alwaysOn) || (config.callClarityMode == .autoVoip && callDetected)
        if shouldCall != isAutoCallActive {
            withAnimation(.spring(response: 0.28, dampingFraction: 0.82)) {
                isAutoCallActive = shouldCall
            }
            dspEngine.applyConfig(config, forceCallClarity: shouldCall)
            statusBanner = shouldCall ? "Auto Call Clarity ON (1–4 kHz Speech Boost)" : "Call ended — restored music EQ"
            return
        }

        if let matchedApp = activeBundles.first(where: { config.perAppPresetMap[$0] != nil }),
           let pid = config.perAppPresetMap[matchedApp] {
            if prePerAppPresetId == nil && config.activePresetId != pid {
                prePerAppPresetId = config.activePresetId
                selectPreset(id: pid)
            }
        } else if let prev = prePerAppPresetId {
            prePerAppPresetId = nil
            selectPreset(id: prev)
        }
    }

    // MARK: - Custom Preset Save / Edit / Delete

    public func saveCustomPreset(name: String) {
        let clean = name.trimmingCharacters(in: .whitespacesAndNewlines)
        let title = clean.isEmpty ? "Custom Studio Curve" : clean
        let preset = MenuBarPreset(
            id: "custom_" + String(UUID().uuidString.prefix(8)).lowercased(),
            name: title,
            subtitle: "Saved in Equiliser Pro v1.0.2",
            category: "Custom",
            isBuiltIn: false,
            bands: config.bands,
            preampDb: config.preampDb,
            autoPreamp: config.autoPreamp,
            bassBoostPercent: config.bassBoostPercent,
            virtualizerPercent: config.virtualizerPercent,
            limiterEnabled: config.limiterEnabled,
            mbcEnabled: config.mbcEnabled,
            volumeBoostPercent: config.volumeBoostPercent,
            stageMode: "DUAL_PRE_POST",
            highPassHz: config.highPassHz
        )
        config.customPresets.append(preset)
        config.activePresetId = preset.id
        config.isModifiedFromPreset = false
        statusBanner = "Saved custom preset '\(title)'"
    }

    public func updateCustomPreset(id: String, newName: String) {
        guard let idx = config.customPresets.firstIndex(where: { $0.id == id }) else { return }
        let clean = newName.trimmingCharacters(in: .whitespacesAndNewlines)
        if !clean.isEmpty {
            config.customPresets[idx].name = clean
        }
        config.customPresets[idx].bands = config.bands
        config.customPresets[idx].preampDb = config.preampDb
        config.customPresets[idx].autoPreamp = config.autoPreamp
        config.customPresets[idx].bassBoostPercent = config.bassBoostPercent
        config.customPresets[idx].virtualizerPercent = config.virtualizerPercent
        config.customPresets[idx].mbcEnabled = config.mbcEnabled
        config.customPresets[idx].volumeBoostPercent = config.volumeBoostPercent
        config.customPresets[idx].highPassHz = config.highPassHz
        config.isModifiedFromPreset = false
        statusBanner = "Updated custom preset"
    }

    public func deleteCustomPreset(id: String) {
        config.customPresets.removeAll { $0.id == id }
        if config.activePresetId == id {
            selectPreset(id: "m4_air_speakers_master")
        }
    }

    // MARK: - Sleep Timer (15/30/60/Custom min + 15s Fade-Out) & Safe Volume Booster

    public func startSleepTimer(minutes: Int) {
        let mins = min(max(minutes, 1), 720)
        sleepTimer?.invalidate()
        let total = mins * 60
        sleepRemainingSec = total
        isSleepFading = false
        sleepEndDate = Date().addingTimeInterval(TimeInterval(total))
        dspEngine.setSleepFadeMultiplier(1.0)
        sleepTimer = Timer.scheduledTimer(withTimeInterval: 0.5, repeats: true) { [weak self] _ in
            Task { @MainActor in self?.tickSleepTimer() }
        }
        statusBanner = "Sleep Timer: \(mins)m (15s fade-out)"
    }

    public func cancelSleepTimer() {
        sleepTimer?.invalidate()
        sleepTimer = nil
        sleepEndDate = nil
        sleepRemainingSec = 0
        isSleepFading = false
        dspEngine.setSleepFadeMultiplier(1.0)
    }

    private func tickSleepTimer() {
        guard let end = sleepEndDate else { return }
        let rem = end.timeIntervalSinceNow
        if rem <= 0.05 {
            cancelSleepTimer()
            config.dspEnabled = false
            dspEngine.setSleepFadeMultiplier(1.0)
            statusBanner = "Sleep Timer finished — DSP paused"
            return
        }
        sleepRemainingSec = Int(ceil(rem))
        if rem <= MenuBarDspConstants.sleepFadeOutSec {
            isSleepFading = true
            dspEngine.setSleepFadeMultiplier(rem / MenuBarDspConstants.sleepFadeOutSec)
        }
    }

    public func requestVolumeBoost(_ percent: Double) {
        let clamped = min(max(percent, 100.0), 200.0)
        if clamped > 100.5 && !config.volumeBoostWarningAccepted {
            pendingBoostPercent = clamped
            showVolumeWarning = true
            return
        }
        config.volumeBoostPercent = clamped
        if clamped > 100.5 { config.limiterEnabled = true }
    }

    public func confirmVolumeWarning() {
        showVolumeWarning = false
        config.volumeBoostWarningAccepted = true
        config.volumeBoostPercent = max(pendingBoostPercent, 115.0)
        config.limiterEnabled = true
    }

    // MARK: - Smart Auto Mode

    public func toggleAutoGenreMode() {
        config.autoGenrePresetMode.toggle()
        autoCandidateId = nil
        autoStreak = 0
        autoCandidateSince = nil
        statusBanner = config.autoGenrePresetMode
            ? "Smart Auto Mode ON (\(dspEngine.activeRouteKind.rawValue))"
            : "Smart Auto Mode OFF"
    }

    private func evaluateAutoPreset(levels: [Float]) {
        guard config.dspEnabled, config.autoGenrePresetMode, !isAutoCallActive, levels.count >= 16 else { return }
        var lin = [Float](repeating: 0, count: 16)
        var peak: Float = 0
        for i in 0..<16 {
            let v = min(max(levels[i], 0), 1)
            if v > peak { peak = v }
            lin[i] = max(0, powf(10.0, (v * 34.0) / 20.0) - 1.0) / 420.0
        }
        guard peak >= 0.06 else { return }

        let sub = sqrtf((lin[0] + lin[1] + lin[2]) / 3.0)
        let midBass = sqrtf((lin[3] + lin[4] + lin[5]) / 3.0)
        let vocal = sqrtf((lin[6] + lin[7] + lin[8] + lin[9] + lin[10]) / 5.0)
        let pres = sqrtf((lin[11] + lin[12] + lin[13]) / 3.0)
        let air = sqrtf((lin[14] + lin[15]) / 2.0)
        let total = sub + midBass + vocal + pres + air
        guard total > 0.005 else { return }

        let rSub = sub / total
        let rMid = midBass / total
        let rVoc = vocal / total
        let rPres = pres / total
        let rAir = air / total
        let rms = peak * 0.55

        let prototypes: [(String, Float, Float, Float, Float, Float, Float)] = [
            ("podcast_clear_speech",      0.10, 0.16, 0.42, 0.21, 0.11, 0.22),
            ("hip_hop_808_boom",          0.34, 0.24, 0.18, 0.13, 0.11, 0.34),
            ("punchy_club_edm",           0.29, 0.23, 0.16, 0.14, 0.18, 0.36),
            ("pop_modern_radio",          0.22, 0.21, 0.25, 0.18, 0.14, 0.30),
            ("rock_metal_clarity",        0.17, 0.23, 0.21, 0.23, 0.16, 0.33),
            ("classical_orchestral_hall", 0.12, 0.17, 0.26, 0.21, 0.24, 0.22),
            ("bollywood_hindi_vocals",    0.21, 0.22, 0.30, 0.15, 0.12, 0.29),
            ("competitive_gaming_fps",    0.11, 0.15, 0.23, 0.28, 0.23, 0.26),
            ("harman_over_ear_2018",      0.21, 0.21, 0.24, 0.18, 0.16, 0.26)
        ]

        var detected = "harman_over_ear_2018"
        var bestDist = Float.greatestFiniteMagnitude
        for (pid, pS, pM, pV, pP, pA, pL) in prototypes {
            let dS = (rSub - pS) * 2.4
            let dM = (rMid - pM) * 1.9
            let dV = (rVoc - pV) * 2.3
            let dP = (rPres - pP) * 2.1
            let dA = (rAir - pA) * 2.1
            let dL = (rms - pL) * 0.7
            let dist = dS * dS + dM * dM + dV * dV + dP * dP + dA * dA + dL * dL
            if dist < bestDist {
                bestDist = dist
                detected = pid
            }
        }

        guard detected != config.activePresetId else {
            autoCandidateId = nil
            autoStreak = 0
            autoCandidateSince = nil
            return
        }
        if detected == autoCandidateId {
            autoStreak += 1
        } else {
            autoCandidateId = detected
            autoStreak = 1
            autoCandidateSince = ProcessInfo.processInfo.systemUptime
        }
        guard autoStreak >= 10 else { return }
        let stableFor = ProcessInfo.processInfo.systemUptime - (autoCandidateSince ?? ProcessInfo.processInfo.systemUptime)
        guard stableFor >= MenuBarDspConstants.smartAutoStabilityDurationSec,
              let preset = SharedPresets.findById(detected) else { return }
        autoCandidateId = nil
        autoStreak = 0
        autoCandidateSince = nil
        withAnimation(.spring(response: 0.28, dampingFraction: 0.82)) {
            config.activePresetId = preset.id
            config.bands = preset.bands
            config.preampDb = preset.preampDb
            config.autoPreamp = preset.autoPreamp
            config.highPassHz = preset.highPassHz
            config.bassBoostPercent = preset.bassBoostPercent
            config.isModifiedFromPreset = false
            statusBanner = "Auto: \(preset.name)"
        }
    }

    public func updateBandGain(index: Int, gainDb: Double) {
        guard index >= 0 && index < config.bands.count else { return }
        let clamped = max(MenuBarDspConstants.minGainDb, min(MenuBarDspConstants.maxGainDb, gainDb))
        config.bands[index].gainDb = (clamped * 10).rounded() / 10.0
        config.isModifiedFromPreset = true
    }

    public func resetFlat() {
        withAnimation(.spring(response: 0.28, dampingFraction: 0.82)) {
            config.bands = MenuBarConfig.flatBands()
            config.preampDb = 0.0
            config.bassBoostPercent = 0.0
            config.activePresetId = "studio_flat"
            config.isModifiedFromPreset = false
            statusBanner = "Reset all 10 bands to 0.0 dB flat"
        }
    }

    public func toggleLaunchAtLogin(_ enabled: Bool) {
        do {
            if enabled {
                if SMAppService.mainApp.status != .enabled {
                    try SMAppService.mainApp.register()
                }
            } else {
                try SMAppService.mainApp.unregister()
            }
            launchAtLogin = (SMAppService.mainApp.status == .enabled)
            statusBanner = launchAtLogin ? "Launch at Login enabled" : "Launch at Login disabled"
        } catch {
            launchAtLogin = (SMAppService.mainApp.status == .enabled)
            statusBanner = "Login item requires .app bundle in /Applications"
        }
    }

    // MARK: - .eqpro Share & Full JSON Backup/Restore

    public func exportEqProPreset() {
        let current = activePreset ?? MenuBarPreset(
            id: "custom_live",
            name: "Equiliser Pro Curve",
            subtitle: "Exported from Equiliser Pro v1.0.2",
            category: "Custom",
            isBuiltIn: false,
            bands: config.bands,
            preampDb: config.preampDb,
            autoPreamp: config.autoPreamp,
            bassBoostPercent: config.bassBoostPercent,
            virtualizerPercent: config.virtualizerPercent,
            limiterEnabled: config.limiterEnabled,
            mbcEnabled: config.mbcEnabled,
            volumeBoostPercent: config.volumeBoostPercent,
            stageMode: "DUAL_PRE_POST",
            highPassHz: config.highPassHz
        )
        let panel = NSSavePanel()
        panel.allowedContentTypes = [UTType(filenameExtension: "eqpro") ?? .json, .json]
        panel.nameFieldStringValue = "\(current.name.replacingOccurrences(of: " ", with: "_")).eqpro"
        if panel.runModal() == .OK, let url = panel.url {
            let payload = MenuBarEqProSharePayload(
                exportedAtEpochMs: Int64(Date().timeIntervalSince1970 * 1000),
                preset: current
            )
            let enc = JSONEncoder()
            enc.outputFormatting = [.prettyPrinted, .sortedKeys]
            if let data = try? enc.encode(payload) {
                try? data.write(to: url, options: Data.WritingOptions.atomic)
                statusBanner = "Exported .eqpro preset"
            }
        }
    }

    public func exportJsonPresetBackup() {
        let panel = NSSavePanel()
        panel.allowedContentTypes = [.json]
        panel.nameFieldStringValue = "equiliser_pro_v3_backup.json"
        if panel.runModal() == .OK, let url = panel.url {
            let payload = CrossPlatformBackupPayload(
                version: 3,
                exportedAtEpochMs: Int64(Date().timeIntervalSince1970 * 1000),
                activePresetId: config.activePresetId,
                autoDeviceSwitch: config.bluetoothAutoPresetEnabled,
                customPresets: config.customPresets,
                bluetoothDevicePresets: config.bluetoothDevicePresets,
                perAppPresetMap: config.perAppPresetMap
            )
            let encoder = JSONEncoder()
            encoder.outputFormatting = [.prettyPrinted, .sortedKeys]
            if let encoded = try? encoder.encode(payload) {
                try? encoded.write(to: url, options: .atomic)
                statusBanner = "Exported v1.0.2 JSON backup"
            }
        }
    }

    public func importJsonPresetBackup() {
        let panel = NSOpenPanel()
        var types: [UTType] = [.json, .data]
        if let eqp = UTType(filenameExtension: "eqpro") { types.insert(eqp, at: 0) }
        panel.allowedContentTypes = types
        panel.allowsMultipleSelection = false
        if panel.runModal() == .OK, let url = panel.url,
           let data = try? Data(contentsOf: url) {
            if let eqPro = try? JSONDecoder().decode(MenuBarEqProSharePayload.self, from: data) {
                var imported = eqPro.preset
                imported.isBuiltIn = false
                config.customPresets.append(imported)
                selectPreset(id: imported.id)
                statusBanner = "Imported .eqpro '\(imported.name)'"
                return
            }
            if let decoded = try? JSONDecoder().decode(CrossPlatformBackupPayload.self, from: data) {
                let existing = Set(config.customPresets.map(\.id))
                let added = decoded.customPresets.filter { !existing.contains($0.id) }
                config.customPresets.append(contentsOf: added)
                if let bt = decoded.bluetoothDevicePresets {
                    config.bluetoothDevicePresets.merge(bt) { _, new in new }
                }
                if let apps = decoded.perAppPresetMap {
                    config.perAppPresetMap.merge(apps) { _, new in new }
                }
                statusBanner = "Restored \(added.count) custom preset(s)"
            }
        }
    }

    public func applyCommunityItem(_ item: MenuBarCommunityItem) {
        let bands = MenuBarDspConstants.isoFrequencies.enumerated().map { idx, hz in
            MenuBarBand(index: idx, frequencyHz: hz, gainDb: idx < item.bands.count ? item.bands[idx] : 0.0)
        }
        withAnimation(.spring(response: 0.28, dampingFraction: 0.82)) {
            config.bands = bands
            config.bassBoostPercent = item.bassBoostPercent
            config.preampDb = item.preampDb
            config.highPassHz = nil
            config.isModifiedFromPreset = true
            statusBanner = "Community: \(item.name)"
        }
    }

    private func persistConfig() {
        if let data = try? JSONEncoder().encode(config) {
            UserDefaults.standard.set(data, forKey: defaultsKey)
        }
    }
}
