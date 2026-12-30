import AppKit
import EquiliserCore
import SwiftUI

/// Native macOS Sonoma / Sequoia `NSVisualEffectView` Liquid-Glass Vibrancy Backdrop.
public struct SafariVibrancyBackground: NSViewRepresentable {
    public var material: NSVisualEffectView.Material
    public var blendingMode: NSVisualEffectView.BlendingMode

    public init(
        material: NSVisualEffectView.Material = .underWindowBackground,
        blendingMode: NSVisualEffectView.BlendingMode = .behindWindow
    ) {
        self.material = material
        self.blendingMode = blendingMode
    }

    public func makeNSView(context: Context) -> NSVisualEffectView {
        let view = NSVisualEffectView()
        view.material = material
        view.blendingMode = blendingMode
        view.state = .active
        return view
    }

    public func updateNSView(_ nsView: NSVisualEffectView, context: Context) {
        nsView.material = material
        nsView.blendingMode = blendingMode
    }
}

@MainActor
private final class SafariMainUiState: ObservableObject {
    @Published var presetSearch: String = ""
    @Published var selectedCategory: String = "All"
    @Published var newPresetName: String = ""
    @Published var newPresetSubtitle: String = "Custom Apple Silicon 10-band curve"
    @Published var editingCustomPresetId: String? = nil
    @Published var editPresetName: String = ""
    @Published var editPresetSubtitle: String = ""
    @Published var autoEqSearch: String = ""
    @Published var autoEqCategory: String = "All"
    @Published var customSleepMinutesText: String = "45"
    @Published var shareCodeInput: String = ""
    @Published var communitySubmitName: String = ""
    @Published var communitySubmitAuthor: String = "@MacAudiophile"
    @Published var showSavePopover: Bool = false
    @Published var showEditSheet: Bool = false
}

public struct SafariTranslucentMainView: View {
    @ObservedObject public var store: EquiliserStore
    @StateObject private var uiState = SafariMainUiState()
    @StateObject private var studioHudVm = MacStudioHudViewModel()

    private let categories = [
        "All", "★ Favorites", "Genres", "Gaming & Podcast", "Audiophile", "Signature", "Apple Silicon", "Bass & Club", "Cinema & Spatial", "Voice & Calls", "Custom"
    ]

    public init(store: EquiliserStore) {
        self.store = store
    }

    private var filteredPresets: [EqPreset] {
        store.allPresets.filter { preset in
            let matchesCategory: Bool = {
                if uiState.selectedCategory == "All" { return true }
                if uiState.selectedCategory == "★ Favorites" {
                    return store.config.favoritePresetIds.contains(preset.id)
                }
                if uiState.selectedCategory == "Custom" { return !preset.isBuiltIn }
                return preset.category == uiState.selectedCategory
            }()
            let matchesQuery = uiState.presetSearch.trimmingCharacters(in: .whitespaces).isEmpty ||
                preset.name.localizedCaseInsensitiveContains(uiState.presetSearch) ||
                preset.subtitle.localizedCaseInsensitiveContains(uiState.presetSearch)
            return matchesCategory && matchesQuery
        }
    }

    private func showSection(for tabs: [StudioWorkspaceTab]) -> Bool {
        store.workspaceTab == .home || tabs.contains(store.workspaceTab)
    }

    public var body: some View {
        let tokens = store.themeTokens
        ZStack {
            if tokens.isFrostedGlass {
                SafariVibrancyBackground(material: .underWindowBackground, blendingMode: .behindWindow)
                    .ignoresSafeArea()
            } else {
                LinearGradient(
                    colors: [tokens.bgTop, tokens.bgBottom],
                    startPoint: .top,
                    endPoint: .bottom
                )
                .ignoresSafeArea()
            }

            NavigationSplitView {
                presetSidebar(tokens: tokens)
                    .navigationSplitViewColumnWidth(min: 255, ideal: 280, max: 335)
            } detail: {
                ScrollView {
                    VStack(spacing: 14) {
                        safariUnifiedHeaderBar(tokens: tokens)
                        MacFourTabStudioDeckView(store: store, hudVm: studioHudVm, tokens: tokens)
                        animatedWorkspaceTabsBar(tokens: tokens)
                        outputPresetsSection(tokens: tokens)

                        if store.showRatingBanner {
                            MacDelayedRatingBannerView(store: store, tokens: tokens)
                                .transition(.move(edge: .top).combined(with: .opacity))
                        }

                        if let banner = store.bannerMessage {
                            statusBanner(banner, tokens: tokens)
                                .transition(.opacity)
                        }

                        if showSection(for: [.presets]) {
                            quickControlsAndSleepTimerCard(tokens: tokens)
                                .transition(.opacity.combined(with: .move(edge: .bottom)))

                            MacFrequencyResponseGraphView(
                                bands: store.displayBands,
                                bassBoostPercent: store.isCallClarityActive ? 0.0 : store.config.bassBoostPercent,
                                autoEqProfileId: store.config.autoEqProfileId,
                                effectivePreampDb: store.effectivePreampDb,
                                netPeakDb: store.netPeakDb,
                                limiterEnabled: store.config.limiterEnabled,
                                dspEnabled: store.config.dspEnabled,
                                selectedBandIndex: store.selectedBandIndex,
                                tokens: tokens,
                                headerTitle: store.tr("header_freq_response"),
                                onSelectBand: { store.selectedBandIndex = $0 }
                            )
                            .transition(.opacity.combined(with: .move(edge: .bottom)))

                            parametricChannelStripSection(tokens: tokens)
                                .transition(.opacity.combined(with: .move(edge: .bottom)))
                        }

                        if store.workspaceTab == .home || store.workspaceTab == .settings {
                            backgroundThemeSection(tokens: tokens)
                            visualizerAndAuditionDeck(tokens: tokens)
                        }

                        if showSection(for: [.speakers]) {
                            autoEq50AndBluetoothSection(tokens: tokens)
                                .transition(.opacity.combined(with: .move(edge: .bottom)))
                        }

                        if showSection(for: [.perApp]) {
                            perAppEqAndCallClaritySection(tokens: tokens)
                                .transition(.opacity.combined(with: .move(edge: .bottom)))
                        }

                        if showSection(for: [.settings]) {
                            dynamicsKaraokeBoosterAndLifecycleGrid(tokens: tokens)
                                .transition(.opacity.combined(with: .move(edge: .bottom)))
                        }

                        if showSection(for: [.presets]) {
                            communityPresetsAndShareHubCard(tokens: tokens)
                                .transition(.opacity.combined(with: .move(edge: .bottom)))
                        }

                        languageAndAboutVersion3Card(tokens: tokens)
                    }
                    .padding(18)
                    .animation(.spring(response: 0.30, dampingFraction: 0.84), value: store.workspaceTab)
                }
            }

            if store.config.edgeLightingEnabled {
                IsolatedEdgeGlowBorderView(
                    config: store.config,
                    visualizerModel: store.visualizerModel,
                    cornerRadius: 12
                )
                .ignoresSafeArea()
            }
        }
        .tint(tokens.accentPrimary)
        .preferredColorScheme(tokens.isLight ? .light : .dark)
        .sheet(isPresented: $store.showOnboardingModal) {
            MacInteractiveOnboardingSheet(store: store, tokens: tokens)
        }
        .sheet(isPresented: $store.showWhatsNewModal) {
            MacWhatsNewVersion3Sheet(store: store, tokens: tokens)
        }
        .sheet(isPresented: $store.showSetupGuideSheet) {
            MacSetupGuidelinesSheet(store: store, tokens: tokens)
        }
        .sheet(isPresented: $uiState.showEditSheet) {
            editCustomPresetModal(tokens: tokens)
        }
        .alert(store.tr("volume_warning_title"), isPresented: $store.showVolumeBoostWarningAlert) {
            Button(store.tr("volume_warning_accept"), role: .none) {
                store.acceptVolumeBoostWarning()
            }
            Button(store.tr("btn_cancel"), role: .cancel) {
                store.cancelVolumeBoostWarning()
            }
        } message: {
            Text(store.tr("volume_warning_body"))
        }
    }

    // MARK: - Left Preset Sidebar (23 Built-in + Custom Save/Edit/Delete + .eqpro Share + JSON Backup)

    private func presetSidebar(tokens: MacThemeTokens) -> some View {
        VStack(alignment: .leading, spacing: 10) {
            HStack {
                Image(systemName: "cpu")
                    .foregroundStyle(tokens.accentPrimary)
                Text("\(store.tr("sidebar_presets_title")) (\(store.allPresets.count))")
                    .font(.system(size: 13, weight: .bold, design: .rounded))
                    .foregroundStyle(tokens.textPrimary)
                Spacer()
                Button {
                    uiState.newPresetName = (store.activePreset?.name ?? "Studio Curve") + " Custom"
                    uiState.newPresetSubtitle = "Custom Apple Silicon 10-band curve"
                    uiState.showSavePopover = true
                } label: {
                    Image(systemName: "plus.circle.fill")
                        .foregroundStyle(tokens.accentSecondary)
                }
                .buttonStyle(.plain)
                .popover(isPresented: $uiState.showSavePopover) {
                    VStack(alignment: .leading, spacing: 10) {
                        Text(store.tr("save_custom_preset"))
                            .font(.headline)
                        TextField(store.tr("preset_name_placeholder"), text: $uiState.newPresetName)
                            .textFieldStyle(.roundedBorder)
                            .frame(width: 240)
                        TextField(store.tr("preset_subtitle_placeholder"), text: $uiState.newPresetSubtitle)
                            .textFieldStyle(.roundedBorder)
                            .frame(width: 240)
                        HStack {
                            Spacer()
                            Button(store.tr("btn_cancel")) { uiState.showSavePopover = false }
                            Button(store.tr("btn_save")) {
                                store.saveCustomPreset(name: uiState.newPresetName, subtitle: uiState.newPresetSubtitle)
                                uiState.showSavePopover = false
                            }
                            .buttonStyle(.borderedProminent)
                        }
                    }
                    .padding(14)
                }
            }
            .padding(.horizontal, 12)
            .padding(.top, 10)

            TextField(store.tr("search_presets_hint"), text: $uiState.presetSearch)
                .textFieldStyle(.roundedBorder)
                .padding(.horizontal, 12)

            Toggle(isOn: Binding(
                get: { store.config.autoGenrePresetMode },
                set: { store.setAutoGenrePresetMode($0) }
            )) {
                VStack(alignment: .leading, spacing: 1) {
                    Text(store.tr("smart_auto_title"))
                        .font(.system(size: 11.5, weight: .bold))
                        .foregroundStyle(store.config.autoGenrePresetMode ? tokens.accentPrimary : tokens.textPrimary)
                    Text(store.config.autoGenrePresetMode ? store.adaptiveModeLabel : store.tr("smart_auto_sub"))
                        .font(.system(size: 10))
                        .foregroundStyle(tokens.textSecondary)
                        .lineLimit(1)
                }
            }
            .toggleStyle(.switch)
            .controlSize(.small)
            .padding(.horizontal, 12)

            ScrollView(.horizontal, showsIndicators: false) {
                HStack(spacing: 6) {
                    ForEach(categories, id: \.self) { cat in
                        Button {
                            withAnimation(.spring(response: 0.25, dampingFraction: 0.82)) {
                                uiState.selectedCategory = cat
                            }
                        } label: {
                            Text(cat)
                                .font(.system(size: 11, weight: uiState.selectedCategory == cat ? .bold : .medium))
                                .padding(.horizontal, 9)
                                .padding(.vertical, 4)
                                .background(
                                    Capsule().fill(uiState.selectedCategory == cat ? tokens.accentPrimary.opacity(0.24) : tokens.elevatedSurface)
                                )
                                .foregroundStyle(uiState.selectedCategory == cat ? tokens.accentPrimary : tokens.textSecondary)
                        }
                        .buttonStyle(.plain)
                    }
                }
                .padding(.horizontal, 12)
            }

            List(filteredPresets) { preset in
                let isSelected = preset.id == store.config.activePresetId
                let isFav = store.config.favoritePresetIds.contains(preset.id)
                HStack(alignment: .top, spacing: 7) {
                    Button {
                        store.selectPreset(preset.id)
                    } label: {
                        HStack(alignment: .top, spacing: 8) {
                            Circle()
                                .fill(isSelected ? tokens.accentSecondary : tokens.borderSubtle)
                                .frame(width: 7, height: 7)
                                .padding(.top, 5)
                            VStack(alignment: .leading, spacing: 2) {
                                Text(preset.name)
                                    .font(.system(size: 12.2, weight: isSelected ? .bold : .medium))
                                    .foregroundStyle(isSelected ? tokens.accentPrimary : tokens.textPrimary)
                                Text(preset.subtitle)
                                    .font(.system(size: 10.2))
                                    .foregroundStyle(tokens.textSecondary)
                                    .lineLimit(2)
                            }
                            Spacer(minLength: 2)
                        }
                    }
                    .buttonStyle(.plain)

                    HStack(spacing: 5) {
                        Button {
                            store.toggleFavoritePreset(preset.id)
                        } label: {
                            Image(systemName: isFav ? "star.fill" : "star")
                                .font(.system(size: 10.5))
                                .foregroundStyle(isFav ? .yellow : tokens.textSecondary)
                        }
                        .buttonStyle(.plain)

                        Button {
                            store.exportCurrentPresetAsEqProPanel(preset)
                        } label: {
                            Image(systemName: "square.and.arrow.up")
                                .font(.system(size: 10.5))
                                .foregroundStyle(tokens.textSecondary)
                        }
                        .buttonStyle(.plain)
                        .help("Export .eqpro")

                        if !preset.isBuiltIn {
                            Button {
                                uiState.editingCustomPresetId = preset.id
                                uiState.editPresetName = preset.name
                                uiState.editPresetSubtitle = preset.subtitle
                                uiState.showEditSheet = true
                            } label: {
                                Image(systemName: "pencil")
                                    .font(.system(size: 10.5))
                                    .foregroundStyle(tokens.accentPrimary)
                            }
                            .buttonStyle(.plain)
                            .help(store.tr("edit_custom_preset"))

                            Button {
                                store.deleteCustomPreset(preset.id)
                            } label: {
                                Image(systemName: "trash")
                                    .font(.system(size: 10.5))
                                    .foregroundStyle(.red.opacity(0.85))
                            }
                            .buttonStyle(.plain)
                        }
                    }
                    .padding(.top, 2)
                }
                .padding(.vertical, 2)
            }
            .listStyle(.sidebar)

            Divider()

            VStack(spacing: 6) {
                HStack(spacing: 6) {
                    Button {
                        store.importPresetOrBackupFilePanel()
                    } label: {
                        Label(store.tr("btn_import_eqpro"), systemImage: "waveform.badge.plus")
                            .font(.system(size: 10.5, weight: .semibold))
                            .frame(maxWidth: .infinity)
                    }
                    .controlSize(.small)

                    Button {
                        store.exportCurrentPresetAsEqProPanel()
                    } label: {
                        Label(store.tr("btn_export_eqpro"), systemImage: "square.and.arrow.up")
                            .font(.system(size: 10.5, weight: .semibold))
                            .frame(maxWidth: .infinity)
                    }
                    .controlSize(.small)
                }

                HStack(spacing: 6) {
                    Button {
                        store.exportCrossPlatformBackupPanel()
                    } label: {
                        Label(store.tr("btn_backup_json"), systemImage: "externaldrive.badge.checkmark")
                            .font(.system(size: 10.5))
                            .frame(maxWidth: .infinity)
                    }
                    .controlSize(.small)

                    Button {
                        store.importCrossPlatformBackupPanel()
                    } label: {
                        Label(store.tr("btn_restore_json"), systemImage: "arrow.triangle.2.circlepath")
                            .font(.system(size: 10.5))
                            .frame(maxWidth: .infinity)
                    }
                    .controlSize(.small)
                }
            }
            .padding(10)
        }
    }

    private func editCustomPresetModal(tokens: MacThemeTokens) -> some View {
        VStack(alignment: .leading, spacing: 12) {
            Text(store.tr("edit_custom_preset"))
                .font(.system(size: 16, weight: .bold, design: .rounded))
            TextField(store.tr("preset_name_placeholder"), text: $uiState.editPresetName)
                .textFieldStyle(.roundedBorder)
            TextField(store.tr("preset_subtitle_placeholder"), text: $uiState.editPresetSubtitle)
                .textFieldStyle(.roundedBorder)
            Text("Saves the updated title, notes, and active 10-band curve, bass boost & preamp settings.")
                .font(.system(size: 11))
                .foregroundStyle(.secondary)
            HStack {
                Spacer()
                Button(store.tr("btn_cancel")) {
                    uiState.showEditSheet = false
                }
                Button(store.tr("btn_update")) {
                    if let id = uiState.editingCustomPresetId {
                        store.updateCustomPreset(
                            id: id,
                            newName: uiState.editPresetName,
                            newSubtitle: uiState.editPresetSubtitle,
                            overwriteWithCurrentCurve: true
                        )
                    }
                    uiState.showEditSheet = false
                }
                .buttonStyle(.borderedProminent)
                .tint(tokens.accentPrimary)
            }
        }
        .padding(18)
        .frame(width: 360)
    }

    // MARK: - Top Unified Header Bar & Animated Workspace Tabs

    private func safariUnifiedHeaderBar(tokens: MacThemeTokens) -> some View {
        HStack(spacing: 12) {
            VStack(alignment: .leading, spacing: 4) {
                HStack(spacing: 7) {
                    Text("Equiliser Pro")
                        .font(.system(size: 18, weight: .heavy, design: .rounded))
                        .foregroundStyle(tokens.textPrimary)
                        .lineLimit(1)
                        .fixedSize(horizontal: true, vertical: false)

                    Text(DspConstants.aboutVersionDisplay)
                        .font(.system(size: 10, weight: .bold, design: .rounded))
                        .lineLimit(1)
                        .fixedSize(horizontal: true, vertical: false)
                        .padding(.horizontal, 7)
                        .padding(.vertical, 2.5)
                        .background(Capsule().fill(tokens.accentPrimary.opacity(0.18)))
                        .foregroundStyle(tokens.accentPrimary)

                    statusBadge(
                        text: store.config.dspEnabled ? "• DSP ACTIVE" : store.tr("status_bypassed"),
                        color: store.config.dspEnabled ? tokens.accentSecondary : tokens.textSecondary
                    )
                    statusBadge(
                        text: "Volume Guard [SAFE]",
                        color: tokens.accentPrimary
                    )

                    if store.isCallClarityActive {
                        statusBadge(text: store.tr("status_call_clarity"), color: .mint)
                    }
                    if store.config.karaokeEnabled {
                        statusBadge(text: store.tr("status_karaoke"), color: .pink)
                    }
                    if store.isBluetoothAutoPresetActive {
                        statusBadge(text: store.tr("status_bt_auto"), color: .cyan)
                    }
                    if store.config.volumeBoostPercent > 100.5 {
                        statusBadge(text: "\(store.tr("status_boost_active")) \(Int(store.config.volumeBoostPercent))%", color: .orange)
                    }
                    statusBadge(
                        text: store.isAutoIdleSleeping ? store.tr("status_auto_suspend") : (store.isAppNapActive ? store.tr("status_app_nap") : store.tr("status_live_stream")),
                        color: tokens.accentPrimary
                    )
                }

                HStack(spacing: 10) {
                    Label(
                        "\(store.connectedOutput.deviceName) (\(store.connectedOutput.profile.displayName)) • \(Int(store.connectedOutput.sampleRateHz / 1000)) kHz",
                        systemImage: outputIconName(store.connectedOutput.profile)
                    )
                    .font(.system(size: 11.5, weight: .medium))
                    .foregroundStyle(tokens.accentPrimary)

                    if let perApp = store.activePerAppProfileBanner {
                        Text("• \(store.tr("status_per_app")): \(perApp)")
                            .font(.system(size: 11.5, weight: .semibold))
                            .foregroundStyle(tokens.accentSecondary)
                    } else if store.config.autoGenrePresetMode {
                        Text("• \(store.adaptiveModeLabel)")
                            .font(.system(size: 11.5, weight: .semibold))
                            .foregroundStyle(tokens.accentSecondary)
                    } else if let preset = store.activePreset {
                        Text("• \(preset.name)\(store.config.isModifiedFromPreset ? " • Edited" : "")")
                            .font(.system(size: 11.5))
                            .foregroundStyle(tokens.textSecondary)
                    }
                }
            }

            Spacer()

            // Instant In-App Language Switcher (EN | हिंदी)
            Button {
                store.toggleAppLanguage()
            } label: {
                HStack(spacing: 4) {
                    Image(systemName: "globe")
                        .font(.system(size: 11, weight: .semibold))
                    Text(store.config.appLanguage == .english ? "EN | हिंदी" : "हिंदी | EN")
                        .font(.system(size: 11, weight: .bold))
                }
                .foregroundStyle(tokens.accentPrimary)
                .padding(.horizontal, 9)
                .padding(.vertical, 6)
                .background(Capsule().fill(tokens.elevatedSurface))
                .overlay(Capsule().strokeBorder(tokens.borderSubtle, lineWidth: 1))
            }
            .buttonStyle(.plain)
            .help(store.tr("app_language"))

            if #available(macOS 14.2, *) {
                Button {
                    store.toggleSystemLoopback()
                } label: {
                    Label(
                        store.isSystemLoopbackActive ? store.tr("system_dsp_on") : store.tr("start_system_dsp"),
                        systemImage: store.isSystemLoopbackActive ? "waveform.circle.fill" : "waveform.path.ecg"
                    )
                    .font(.system(size: 11.5, weight: .bold))
                    .foregroundStyle(tokens.textPrimary)
                    .padding(.horizontal, 11)
                    .padding(.vertical, 6)
                    .background(
                        Capsule().fill(store.isSystemLoopbackActive ? tokens.accentSecondary.opacity(0.28) : tokens.accentPrimary.opacity(0.20))
                    )
                    .overlay(
                        Capsule().strokeBorder(
                            store.isSystemLoopbackActive ? tokens.accentSecondary : tokens.accentPrimary.opacity(0.6),
                            lineWidth: 1
                        )
                    )
                }
                .buttonStyle(.plain)
            }

            Button {
                store.openSetupGuide()
            } label: {
                Label(store.tr("quick_guide"), systemImage: "questionmark.circle")
                    .font(.system(size: 11.5, weight: .semibold))
                    .foregroundStyle(tokens.textSecondary)
                    .padding(.horizontal, 9)
                    .padding(.vertical, 6)
                    .background(Capsule().fill(tokens.elevatedSurface))
            }
            .buttonStyle(.plain)

            Button {
                store.setDspEnabled(!store.config.dspEnabled)
            } label: {
                Label(store.config.dspEnabled ? store.tr("dsp_on") : store.tr("dsp_off"), systemImage: "power")
                    .font(.system(size: 12, weight: .bold))
                    .foregroundStyle(tokens.textPrimary)
                    .padding(.horizontal, 12)
                    .padding(.vertical, 6)
                    .background(
                        Capsule().fill(store.config.dspEnabled ? tokens.accentPrimary.opacity(0.25) : tokens.elevatedSurface)
                    )
            }
            .buttonStyle(.plain)
        }
        .padding(14)
        .background(cardContainer(tokens: tokens))
    }

    private func statusBadge(text: String, color: Color) -> some View {
        Text(text)
            .font(.system(size: 9.5, weight: .bold, design: .rounded))
            .padding(.horizontal, 7)
            .padding(.vertical, 2.5)
            .background(Capsule().fill(color.opacity(0.18)))
            .foregroundStyle(color)
            .shadow(color: color.opacity(0.35), radius: 5)
    }

    private func outputPresetsSection(tokens: MacThemeTokens) -> some View {
        HStack(spacing: 8) {
            Label("OUTPUT PRESETS", systemImage: "hifispeaker.2.fill")
                .font(.system(size: 10, weight: .heavy, design: .rounded))
                .foregroundStyle(tokens.textSecondary)
                .padding(.trailing, 3)

            outputPresetChip(
                title: "Speaker",
                icon: "hifispeaker.2.fill",
                selected: store.config.activePresetId == "speaker_unified",
                tokens: tokens
            ) { store.selectPreset("speaker_unified") }
            outputPresetChip(
                title: "Home Theater",
                icon: "tv",
                selected: store.config.activePresetId == "speaker_home_theater",
                tokens: tokens
            ) { store.selectPreset("speaker_home_theater") }
            outputPresetChip(
                title: "Party Speaker",
                icon: "speaker.wave.3.fill",
                selected: store.config.activePresetId == "speaker_party",
                tokens: tokens
            ) { store.selectPreset("speaker_party") }
            outputPresetChip(
                title: "Small Speaker",
                icon: "hifispeaker.fill",
                selected: store.config.activePresetId == "speaker_small_clarity",
                tokens: tokens
            ) { store.selectPreset("speaker_small_clarity") }
            outputPresetChip(
                title: "AutoEq Headphones",
                icon: "headphones",
                selected: store.workspaceTab == .speakers,
                tokens: tokens
            ) { store.workspaceTab = .speakers }
            outputPresetChip(
                title: "Bluetooth Device",
                icon: "dot.radiowaves.left.and.right",
                selected: store.workspaceTab == .speakers && store.connectedOutput.profile == .BLUETOOTH,
                tokens: tokens
            ) { store.workspaceTab = .speakers }
        }
        .padding(10)
        .background(cardContainer(tokens: tokens))
    }

    private func outputPresetChip(
        title: String,
        icon: String,
        selected: Bool,
        tokens: MacThemeTokens,
        action: @escaping () -> Void
    ) -> some View {
        Button(action: action) {
            Label(title, systemImage: icon)
                .font(.system(size: 10.5, weight: selected ? .bold : .semibold))
                .lineLimit(1)
                .minimumScaleFactor(0.82)
                .frame(maxWidth: .infinity)
                .padding(.horizontal, 7)
                .padding(.vertical, 7)
                .background(
                    RoundedRectangle(cornerRadius: 9, style: .continuous)
                        .fill(selected ? tokens.accentPrimary.opacity(0.20) : tokens.elevatedSurface.opacity(0.70))
                )
                .overlay(
                    RoundedRectangle(cornerRadius: 9, style: .continuous)
                        .strokeBorder(selected ? tokens.accentPrimary.opacity(0.75) : tokens.borderSubtle, lineWidth: 1)
                )
                .foregroundStyle(selected ? tokens.accentPrimary : tokens.textPrimary)
        }
        .buttonStyle(.plain)
    }

    private func animatedWorkspaceTabsBar(tokens: MacThemeTokens) -> some View {
        HStack(spacing: 8) {
            ForEach(StudioWorkspaceTab.allCases) { tab in
                let selected = store.workspaceTab == tab
                Button {
                    withAnimation(.spring(response: 0.28, dampingFraction: 0.80)) {
                        store.workspaceTab = tab
                    }
                } label: {
                    HStack(spacing: 6) {
                        Image(systemName: tab.iconName)
                            .font(.system(size: 11, weight: .bold))
                        Text(tab.localizedTitle(store.config.appLanguage))
                            .font(.system(size: 11.5, weight: selected ? .bold : .medium))
                    }
                    .frame(maxWidth: .infinity)
                    .padding(.vertical, 7)
                    .background(
                        RoundedRectangle(cornerRadius: 10, style: .continuous)
                            .fill(selected ? tokens.accentPrimary.opacity(0.22) : tokens.elevatedSurface)
                            .overlay(
                                RoundedRectangle(cornerRadius: 10, style: .continuous)
                                    .strokeBorder(selected ? tokens.accentPrimary : tokens.borderSubtle, lineWidth: selected ? 1.4 : 1)
                            )
                    )
                    .foregroundStyle(selected ? tokens.accentPrimary : tokens.textSecondary)
                }
                .buttonStyle(.plain)
            }
        }
        .padding(8)
        .background(cardContainer(tokens: tokens))
    }

    // MARK: - Home Direct Quick Bass Boost, Preamp Gain & Sleep Timer Card

    private func quickControlsAndSleepTimerCard(tokens: MacThemeTokens) -> some View {
        VStack(alignment: .leading, spacing: 12) {
            // v1.1.1 On-Device AI Adaptive EQ Live Card
            HStack(spacing: 12) {
                Image(systemName: "sparkles")
                    .font(.system(size: 15, weight: .bold))
                    .foregroundStyle(store.aiAdaptiveEnabled ? tokens.accentPrimary : tokens.textSecondary)
                VStack(alignment: .leading, spacing: 2) {
                    HStack(spacing: 6) {
                        Text("AI Adaptive EQ (v1.1.1)")
                            .font(.system(size: 12.5, weight: .bold, design: .rounded))
                            .foregroundStyle(tokens.textPrimary)
                            .lineLimit(1)
                        Text(store.aiAdaptiveEnabled ? "ACTIVE" : "OFF")
                            .font(.system(size: 9, weight: .heavy, design: .rounded))
                            .padding(.horizontal, 6)
                            .padding(.vertical, 2)
                            .background(Capsule().fill((store.aiAdaptiveEnabled ? tokens.accentSecondary : tokens.textSecondary).opacity(0.18)))
                            .foregroundStyle(store.aiAdaptiveEnabled ? tokens.accentSecondary : tokens.textSecondary)
                    }
                    Text(store.aiAdaptiveEnabled
                         ? "\(store.aiDetectedClass.displayName) • Confidence \(Int(store.aiConfidence * 100))% • 3.0s debounce"
                         : "8-genre Accelerate vDSP feature extractor + per-genre EQ personalization")
                        .font(.system(size: 10.5))
                        .foregroundStyle(tokens.textSecondary)
                        .lineLimit(1)
                }
                Spacer()
                if store.aiAdaptiveEnabled {
                    Button("Reset AI") {
                        store.resetAiPersonalization()
                    }
                    .buttonStyle(.bordered)
                    .controlSize(.small)
                }
                Toggle("", isOn: Binding(
                    get: { store.aiAdaptiveEnabled },
                    set: { store.toggleAiAdaptiveEq($0) }
                ))
                .labelsHidden()
                .toggleStyle(.switch)
                .tint(tokens.accentPrimary)
            }
            .padding(10)
            .background(
                RoundedRectangle(cornerRadius: 10, style: .continuous)
                    .fill(store.aiAdaptiveEnabled ? tokens.accentPrimary.opacity(0.10) : tokens.elevatedSurface.opacity(0.7))
                    .overlay(
                        RoundedRectangle(cornerRadius: 10, style: .continuous)
                            .strokeBorder(store.aiAdaptiveEnabled ? tokens.accentPrimary.opacity(0.45) : tokens.borderSubtle, lineWidth: 1)
                    )
            )

            HStack {
                Label(store.tr("header_quick_controls"), systemImage: "bolt.horizontal.circle.fill")
                    .font(.system(size: 11, weight: .bold, design: .rounded))
                    .foregroundStyle(tokens.textSecondary)
                Spacer()
                if store.sleepRemainingSeconds > 0 {
                    HStack(spacing: 6) {
                        Image(systemName: "moon.zzz.fill")
                            .foregroundStyle(store.isSleepFadingOut ? .orange : tokens.accentSecondary)
                        Text(store.isSleepFadingOut ? "\(store.tr("sleep_fading")) (\(store.sleepFormattedRemaining))" : "\(store.tr("sleep_timer")): \(store.sleepFormattedRemaining)")
                            .font(.system(size: 11, weight: .bold, design: .monospaced))
                            .foregroundStyle(store.isSleepFadingOut ? .orange : tokens.accentSecondary)
                    }
                    .padding(.horizontal, 9)
                    .padding(.vertical, 3)
                    .background(Capsule().fill(tokens.accentSecondary.opacity(0.16)))
                }
            }

            HStack(alignment: .top, spacing: 18) {
                // Direct Bass Boost Quick Slider
                VStack(alignment: .leading, spacing: 5) {
                    HStack {
                        Text(store.tr("bass_boost"))
                            .font(.system(size: 12.5, weight: .bold))
                            .foregroundStyle(tokens.textPrimary)
                        Spacer()
                        Text("\(Int(store.config.bassBoostPercent))%")
                            .font(.system(size: 12, weight: .bold, design: .monospaced))
                            .foregroundStyle(tokens.accentPrimary)
                    }
                    Slider(
                        value: Binding(get: { store.config.bassBoostPercent }, set: { store.setBassBoost($0) }),
                        in: 0...100
                    )
                    Text(store.tr("bass_boost_sub"))
                        .font(.system(size: 10.5))
                        .foregroundStyle(tokens.textSecondary)
                }
                .frame(maxWidth: .infinity)

                // Direct Preamp Gain Quick Slider
                VStack(alignment: .leading, spacing: 5) {
                    HStack {
                        Text(store.tr("preamp_gain"))
                            .font(.system(size: 12.5, weight: .bold))
                            .foregroundStyle(tokens.textPrimary)
                        Spacer()
                        Toggle(store.tr("auto_preamp_short"), isOn: Binding(
                            get: { store.config.autoPreamp },
                            set: { store.setAutoPreamp($0) }
                        ))
                        .toggleStyle(.checkbox)
                        .font(.system(size: 10.5, weight: .semibold))
                        Text(String(format: "%+.1f dB", store.effectivePreampDb))
                            .font(.system(size: 12, weight: .bold, design: .monospaced))
                            .foregroundStyle(tokens.accentSecondary)
                    }
                    Slider(
                        value: Binding(get: { store.config.preampDb }, set: { store.setPreampDb($0) }),
                        in: DspConstants.minPreampDb...DspConstants.maxPreampDb
                    )
                    Text(String(format: "Manual %+.1f dB • Net Peak %+.1f dB", store.config.preampDb, store.netPeakDb))
                        .font(.system(size: 10.5, design: .monospaced))
                        .foregroundStyle(tokens.textSecondary)
                }
                .frame(maxWidth: .infinity)

                // Sleep Timer (15 / 30 / 60 / Custom min + 15s fade-out)
                VStack(alignment: .leading, spacing: 6) {
                    HStack {
                        Label(store.tr("sleep_timer"), systemImage: "moon.stars.fill")
                            .font(.system(size: 12, weight: .bold))
                            .foregroundStyle(tokens.textPrimary)
                        Spacer()
                        Text(store.sleepFormattedRemaining)
                            .font(.system(size: 11.5, weight: .bold, design: .monospaced))
                            .foregroundStyle(store.sleepRemainingSeconds > 0 ? tokens.accentSecondary : tokens.textSecondary)
                    }

                    HStack(spacing: 5) {
                        ForEach([15, 30, 60], id: \.self) { mins in
                            Button("\(mins)m") {
                                store.startSleepTimer(minutes: mins)
                            }
                            .controlSize(.small)
                        }

                        TextField("Min", text: $uiState.customSleepMinutesText)
                            .textFieldStyle(.roundedBorder)
                            .frame(width: 46)
                            .font(.system(size: 11, design: .monospaced))

                        Button(store.tr("sleep_start")) {
                            let mins = Int(uiState.customSleepMinutesText.trimmingCharacters(in: .whitespaces)) ?? 45
                            store.startSleepTimer(minutes: mins)
                        }
                        .controlSize(.small)

                        if store.sleepRemainingSeconds > 0 {
                            Button(store.tr("sleep_extend_5m")) {
                                store.extendSleepTimerFiveMinutes()
                            }
                            .controlSize(.small)

                            Button(store.tr("sleep_cancel")) {
                                store.cancelSleepTimer()
                            }
                            .controlSize(.small)
                            .foregroundStyle(.red)
                        }
                    }
                }
                .frame(width: 320)
            }
        }
        .padding(14)
        .background(cardContainer(tokens: tokens))
    }

    // MARK: - 10-Band Parametric Equalizer Strip (60/120Hz Spring Sliders)

    private func parametricChannelStripSection(tokens: MacThemeTokens) -> some View {
        VStack(alignment: .leading, spacing: 10) {
            HStack {
                Label(store.tr("header_10_band"), systemImage: "slider.vertical.3")
                    .font(.system(size: 11, weight: .bold, design: .rounded))
                    .foregroundStyle(tokens.textSecondary)
                Spacer()
                if store.selectedBandIndex < store.config.bands.count {
                    let selBand = store.config.bands[store.selectedBandIndex]
                    HStack(spacing: 8) {
                        Text("\(DspConstants.isoFullLabels[selBand.index]) Q-Factor: \(String(format: "%.2f", selBand.qFactor))")
                            .font(.system(size: 11, weight: .semibold, design: .monospaced))
                            .foregroundStyle(tokens.accentSecondary)
                        Slider(
                            value: Binding(
                                get: { selBand.qFactor },
                                set: { store.updateBandQ(index: selBand.index, qFactor: $0) }
                            ),
                            in: DspConstants.minQFactor...DspConstants.maxQFactor
                        )
                        .frame(width: 120)
                    }
                }
                Button(store.tr("btn_reset_flat")) {
                    store.resetFlat()
                }
                .controlSize(.small)
            }

            HStack(alignment: .center, spacing: 10) {
                HStack(spacing: 4) {
                    RotaryKnobView(
                        title: "BASS BOOST",
                        value: Binding(get: { store.config.bassBoostPercent }, set: { store.setBassBoost($0) }),
                        range: 0...100,
                        valueText: "\(Int(store.config.bassBoostPercent))%",
                        tokens: tokens
                    )
                    RotaryKnobView(
                        title: "PREAMP",
                        value: Binding(get: { store.config.preampDb }, set: { store.setPreampDb($0) }),
                        range: DspConstants.minPreampDb...DspConstants.maxPreampDb,
                        valueText: String(format: "%+.1f dB", store.effectivePreampDb),
                        tokens: tokens
                    )
                    RotaryKnobView(
                        title: "SPATIAL DEPTH",
                        value: Binding(get: { store.config.virtualizerPercent }, set: { store.setVirtualizer($0) }),
                        range: 0...100,
                        valueText: "\(Int(store.config.virtualizerPercent))%",
                        tokens: tokens
                    )
                }
                .fixedSize(horizontal: true, vertical: false)

                Rectangle()
                    .fill(tokens.borderSubtle)
                    .frame(width: 1, height: 164)

                HStack(spacing: 8) {
                ForEach(store.displayBands) { band in
                    let isSelected = band.index == store.selectedBandIndex
                    VStack(spacing: 6) {
                        Text(String(format: "%+.1f", band.gainDb))
                            .font(.system(size: 10.5, weight: .bold, design: .monospaced))
                            .foregroundStyle(isSelected ? tokens.accentPrimary : tokens.textSecondary)

                        GeometryReader { geo in
                            let h = geo.size.height
                            let midY = h * 0.5
                            let norm = CGFloat((band.gainDb - DspConstants.minBandGainDb) / (DspConstants.maxBandGainDb - DspConstants.minBandGainDb))
                            let thumbY = (1.0 - norm) * (h - 16) + 8

                            ZStack {
                                Capsule()
                                    .fill(tokens.borderSubtle)
                                    .frame(width: 6)

                                Capsule()
                                    .fill(isSelected ? tokens.accentPrimary : tokens.accentSecondary.opacity(0.8))
                                    .frame(width: 6, height: max(2, abs(thumbY - midY)))
                                    .position(x: geo.size.width * 0.5, y: (thumbY + midY) * 0.5)

                                Rectangle()
                                    .fill(tokens.textSecondary.opacity(0.35))
                                    .frame(width: 14, height: 1)

                                Circle()
                                    .fill(isSelected ? tokens.accentPrimary : tokens.accentSecondary)
                                    .frame(width: isSelected ? 16 : 14, height: isSelected ? 16 : 14)
                                    .shadow(color: tokens.accentPrimary.opacity(0.5), radius: isSelected ? 5 : 1)
                                    .position(x: geo.size.width * 0.5, y: thumbY)
                            }
                            .animation(.spring(response: 0.22, dampingFraction: 0.82), value: band.gainDb)
                            .contentShape(Rectangle())
                            .gesture(
                                DragGesture(minimumDistance: 0)
                                    .onChanged { value in
                                        let clampedY = min(max(value.location.y, 8), h - 8)
                                        let ratio = 1.0 - Double((clampedY - 8) / max(h - 16, 1))
                                        let db = DspConstants.minBandGainDb + ratio * (DspConstants.maxBandGainDb - DspConstants.minBandGainDb)
                                        store.updateBandGain(index: band.index, gainDb: db)
                                    }
                            )
                        }
                        .frame(height: 150)

                        Text(DspConstants.isoShortLabels[band.index])
                            .font(.system(size: 10.5, weight: isSelected ? .bold : .medium))
                            .foregroundStyle(isSelected ? tokens.textPrimary : tokens.textSecondary)
                    }
                    .frame(maxWidth: .infinity)
                    .padding(.vertical, 8)
                    .background(
                        RoundedRectangle(cornerRadius: 12, style: .continuous)
                            .fill(isSelected ? tokens.accentPrimary.opacity(0.14) : tokens.elevatedSurface.opacity(0.5))
                    )
                    .onTapGesture {
                        withAnimation(.spring(response: 0.24, dampingFraction: 0.82)) {
                            store.selectedBandIndex = band.index
                        }
                    }
                    }
                }
            }
        }
        .padding(14)
        .background(cardContainer(tokens: tokens))
    }

    // MARK: - 50 AutoEQ Headphone Profiles + Bluetooth Auto-Preset Section

    private func autoEq50AndBluetoothSection(tokens: MacThemeTokens) -> some View {
        HStack(alignment: .top, spacing: 14) {
            VStack(alignment: .leading, spacing: 10) {
                HStack {
                    Label("\(store.tr("header_autoeq")) (\(AutoEqDatabase.profiles.count))", systemImage: "headphones")
                        .font(.system(size: 11, weight: .bold, design: .rounded))
                        .foregroundStyle(tokens.textSecondary)
                    Spacer()
                    if let activeId = store.config.autoEqProfileId,
                       let activeProf = AutoEqDatabase.profile(forId: activeId) {
                        Text(activeProf.displayName)
                            .font(.system(size: 11, weight: .bold))
                            .foregroundStyle(tokens.accentPrimary)
                        Button("Clear") {
                            store.selectAutoEqProfile(nil)
                        }
                        .font(.system(size: 11))
                        .buttonStyle(.borderless)
                    }
                }

                TextField(store.tr("search_autoeq_hint"), text: $uiState.autoEqSearch)
                    .textFieldStyle(.roundedBorder)
                    .font(.system(size: 11.5))

                HStack(spacing: 6) {
                    ForEach(AutoEqDatabase.categories, id: \.self) { cat in
                        let sel = uiState.autoEqCategory == cat
                        Button {
                            withAnimation(.spring(response: 0.24, dampingFraction: 0.82)) {
                                uiState.autoEqCategory = cat
                            }
                        } label: {
                            Text(cat)
                                .font(.system(size: 10.5, weight: sel ? .bold : .medium))
                                .padding(.horizontal, 9)
                                .padding(.vertical, 3.5)
                                .background(Capsule().fill(sel ? tokens.accentPrimary.opacity(0.22) : tokens.elevatedSurface))
                                .foregroundStyle(sel ? tokens.accentPrimary : tokens.textSecondary)
                        }
                        .buttonStyle(.plain)
                    }
                }

                let matches = AutoEqDatabase.search(uiState.autoEqSearch, category: uiState.autoEqCategory)
                ScrollView {
                    LazyVStack(alignment: .leading, spacing: 4) {
                        ForEach(matches) { profile in
                            let selected = store.config.autoEqProfileId == profile.id
                            Button {
                                store.selectAutoEqProfile(selected ? nil : profile.id)
                            } label: {
                                HStack {
                                    Text(profile.displayName)
                                        .font(.system(size: 11.5, weight: selected ? .bold : .medium))
                                        .foregroundStyle(selected ? tokens.accentPrimary : tokens.textPrimary)
                                    Spacer()
                                    Text(String(format: "Pre %+.1f dB", profile.preampDb))
                                        .font(.system(size: 10, design: .monospaced))
                                        .foregroundStyle(tokens.textSecondary)
                                    Text(profile.category)
                                        .font(.system(size: 10, weight: .semibold))
                                        .padding(.horizontal, 6)
                                        .padding(.vertical, 2)
                                        .background(Capsule().fill(tokens.elevatedSurface))
                                        .foregroundStyle(tokens.textSecondary)
                                    if selected {
                                        Image(systemName: "checkmark.circle.fill")
                                            .foregroundStyle(tokens.accentPrimary)
                                    }
                                }
                                .padding(.vertical, 4)
                                .padding(.horizontal, 8)
                                .background(
                                    RoundedRectangle(cornerRadius: 7)
                                        .fill(selected ? tokens.accentPrimary.opacity(0.16) : Color.clear)
                                )
                            }
                            .buttonStyle(.plain)
                        }
                    }
                }
                .frame(height: 185)
            }
            .frame(maxWidth: .infinity, alignment: .leading)
            .padding(14)
            .background(cardContainer(tokens: tokens))

            // Bluetooth Auto-Preset Card
            VStack(alignment: .leading, spacing: 10) {
                Label("BLUETOOTH AUTO-PRESET & ROUTE MEMORY", systemImage: "airpodspro")
                    .font(.system(size: 11, weight: .bold, design: .rounded))
                    .foregroundStyle(tokens.textSecondary)

                Toggle(store.tr("bt_auto_toggle"), isOn: Binding(
                    get: { store.config.bluetoothAutoPresetEnabled },
                    set: { store.setBluetoothAutoPresetEnabled($0) }
                ))
                .font(.system(size: 11.5, weight: .semibold))

                Toggle("Auto-Switch Profile by Output Route (\(store.connectedOutput.profile.displayName))", isOn: Binding(
                    get: { store.config.autoDeviceSwitch },
                    set: { store.setAutoDeviceSwitch($0) }
                ))
                .font(.system(size: 11.5))

                Button {
                    store.bindCurrentToConnectedBluetoothDevice()
                } label: {
                    Label(store.tr("bt_bind_current"), systemImage: "link.badge.plus")
                        .font(.system(size: 11, weight: .semibold))
                        .frame(maxWidth: .infinity)
                }
                .buttonStyle(.borderedProminent)
                .controlSize(.small)
                .tint(tokens.accentPrimary)

                Text("\(store.tr("bt_linked_devices")) (\(store.config.bluetoothPresetBindings.count))")
                    .font(.system(size: 10.5, weight: .bold))
                    .foregroundStyle(tokens.textSecondary)

                if store.config.bluetoothPresetBindings.isEmpty {
                    Text("Connect AirPods, Sony XM5/XM4, Buds2 Pro, Momentum 4, boAt, OnePlus or Nothing Ear — Equiliser Pro auto-detects recognized models or lets you bind any custom preset and reverts when disconnected.")
                        .font(.system(size: 10.5))
                        .foregroundStyle(tokens.textSecondary)
                } else {
                    ForEach(Array(store.config.bluetoothPresetBindings.values)) { binding in
                        HStack {
                            Image(systemName: "headphones")
                                .foregroundStyle(tokens.accentPrimary)
                            VStack(alignment: .leading, spacing: 1) {
                                Text(binding.deviceName)
                                    .font(.system(size: 11, weight: .semibold))
                                Text("Preset: \(binding.presetId)\(binding.autoEqProfileId != nil ? " + AutoEQ" : "")")
                                    .font(.system(size: 10))
                                    .foregroundStyle(tokens.textSecondary)
                            }
                            Spacer()
                            Button {
                                store.removeBluetoothBinding(key: binding.deviceKey)
                            } label: {
                                Image(systemName: "xmark.circle")
                                    .foregroundStyle(tokens.textSecondary)
                            }
                            .buttonStyle(.plain)
                        }
                        .padding(6)
                        .background(RoundedRectangle(cornerRadius: 8).fill(tokens.elevatedSurface))
                    }
                }
            }
            .frame(width: 340, alignment: .leading)
            .padding(14)
            .background(cardContainer(tokens: tokens))
        }
    }

    // MARK: - Per-App EQ Profiles & Auto Call Clarity Section

    private func perAppEqAndCallClaritySection(tokens: MacThemeTokens) -> some View {
        VStack(alignment: .leading, spacing: 12) {
            HStack {
                Label(store.tr("header_per_app"), systemImage: "app.connected.to.app.below.fill")
                    .font(.system(size: 11, weight: .bold, design: .rounded))
                    .foregroundStyle(tokens.textSecondary)
                Spacer()
                Button {
                    store.refreshAudioProcesses()
                } label: {
                    Label("Refresh Apps", systemImage: "arrow.clockwise")
                        .font(.system(size: 11))
                }
                .buttonStyle(.borderless)
            }

            // Auto Call Clarity Bar
            HStack(spacing: 12) {
                Image(systemName: store.isCallClarityActive ? "phone.wave.2.fill" : "phone.badge.waveform.fill")
                    .font(.system(size: 18))
                    .foregroundStyle(store.isCallClarityActive ? tokens.accentSecondary : tokens.accentPrimary)
                VStack(alignment: .leading, spacing: 2) {
                    Text(store.tr("call_clarity_title"))
                        .font(.system(size: 12.5, weight: .bold))
                    Text(store.tr("call_clarity_sub"))
                        .font(.system(size: 10.5))
                        .foregroundStyle(tokens.textSecondary)
                }
                Spacer()
                Picker("", selection: Binding(
                    get: { store.config.callClarityMode },
                    set: { store.setCallClarityMode($0) }
                )) {
                    ForEach(MacCallClarityMode.allCases) { mode in
                        Text(mode.title(store.config.appLanguage)).tag(mode)
                    }
                }
                .labelsHidden()
                .frame(width: 260)
            }
            .padding(10)
            .background(RoundedRectangle(cornerRadius: 12).fill(tokens.elevatedSurface))

            // Quick App Preset Bindings (Spotify, Apple Music, Safari, Chrome, VLC, Zoom, FaceTime, Teams, Discord, Podcasts)
            HStack {
                Text(store.tr("per_app_quick_bind"))
                    .font(.system(size: 11, weight: .bold))
                    .foregroundStyle(tokens.textSecondary)
                Spacer()
                Toggle("Auto-Apply Bound App EQ", isOn: Binding(
                    get: { store.config.perAppAutoProfileSwitch },
                    set: { store.setPerAppAutoProfileSwitch($0) }
                ))
                .font(.system(size: 11, weight: .semibold))
                .controlSize(.small)
            }

            LazyVGrid(columns: [GridItem(.flexible()), GridItem(.flexible())], spacing: 8) {
                ForEach(KnownMacAppCatalogItem.popularApps) { app in
                    let boundId = store.config.perAppRules[app.bundleId]?.eqPresetId
                    HStack(spacing: 8) {
                        Image(systemName: app.sfSymbol)
                            .foregroundStyle(boundId != nil ? tokens.accentPrimary : tokens.textSecondary)
                            .frame(width: 18)
                        Text(app.displayName)
                            .font(.system(size: 11.5, weight: .semibold))
                            .lineLimit(1)
                        Spacer()
                        Picker("", selection: Binding(
                            get: { boundId ?? "__global__" },
                            set: { val in
                                store.updatePerAppRule(
                                    bundleId: app.bundleId,
                                    displayName: app.displayName,
                                    eqPresetId: .some(val == "__global__" ? nil : val)
                                )
                            }
                        )) {
                            Text("Global EQ").tag("__global__")
                            ForEach(store.allPresets) { preset in
                                Text(preset.name).tag(preset.id)
                            }
                        }
                        .labelsHidden()
                        .frame(width: 155)
                    }
                    .padding(.horizontal, 10)
                    .padding(.vertical, 6)
                    .background(RoundedRectangle(cornerRadius: 9).fill(tokens.elevatedSurface.opacity(0.75)))
                }
            }

            // Live Running CoreAudio Processes Mixer (Volume 0–200%, Mute, Device Routing, Per-App EQ)
            if !store.activeAudioProcesses.isEmpty {
                Divider()
                Text("LIVE ACTIVE COREAUDIO PROCESSES (\(store.activeAudioProcesses.count))")
                    .font(.system(size: 10.5, weight: .bold))
                    .foregroundStyle(tokens.textSecondary)

                ForEach(store.activeAudioProcesses.prefix(8)) { proc in
                    let rule = store.config.perAppRules[proc.bundleId] ?? PerAppAudioRule(key: proc.bundleId, displayName: proc.name)
                    HStack(spacing: 8) {
                        if let icon = NSRunningApplication(processIdentifier: proc.pid)?.icon {
                            Image(nsImage: icon)
                                .resizable()
                                .frame(width: 19, height: 19)
                                .cornerRadius(4)
                        } else {
                            Image(systemName: "app.fill")
                                .frame(width: 19, height: 19)
                        }

                        Text(proc.name)
                            .font(.system(size: 11.5, weight: .medium))
                            .lineLimit(1)
                            .frame(width: 105, alignment: .leading)

                        Button {
                            store.updatePerAppRule(
                                bundleId: proc.bundleId,
                                displayName: proc.name,
                                isMuted: !rule.isMuted
                            )
                        } label: {
                            Image(systemName: rule.isMuted ? "speaker.slash.fill" : "speaker.wave.2.fill")
                                .foregroundStyle(rule.isMuted ? .red : tokens.accentPrimary)
                        }
                        .buttonStyle(.borderless)

                        Slider(
                            value: Binding(
                                get: { rule.volumeMultiplier * 100.0 },
                                set: { val in
                                    store.updatePerAppRule(
                                        bundleId: proc.bundleId,
                                        displayName: proc.name,
                                        volumeMultiplier: val / 100.0
                                    )
                                }
                            ),
                            in: 0...200
                        )
                        Text("\(Int(rule.volumeMultiplier * 100))%")
                            .font(.system(size: 10, design: .monospaced))
                            .frame(width: 36, alignment: .trailing)

                        Picker("", selection: Binding(
                            get: { rule.outputDeviceUID ?? "__default__" },
                            set: { val in
                                store.updatePerAppRule(
                                    bundleId: proc.bundleId,
                                    displayName: proc.name,
                                    outputDeviceUID: .some(val == "__default__" ? nil : val)
                                )
                            }
                        )) {
                            Text("Default Out").tag("__default__")
                            ForEach(store.physicalOutputOptions, id: \.uid) { opt in
                                Text(opt.name).tag(opt.uid)
                            }
                        }
                        .labelsHidden()
                        .frame(width: 110)

                        Picker("", selection: Binding(
                            get: { rule.eqPresetId ?? "__global__" },
                            set: { val in
                                store.updatePerAppRule(
                                    bundleId: proc.bundleId,
                                    displayName: proc.name,
                                    eqPresetId: .some(val == "__global__" ? nil : val)
                                )
                            }
                        )) {
                            Text("Global EQ").tag("__global__")
                            ForEach(store.allPresets) { preset in
                                Text(preset.name).tag(preset.id)
                            }
                        }
                        .labelsHidden()
                        .frame(width: 125)

                        Toggle("Bypass", isOn: Binding(
                            get: { rule.bypassEq },
                            set: { val in
                                store.updatePerAppRule(
                                    bundleId: proc.bundleId,
                                    displayName: proc.name,
                                    bypassEq: val
                                )
                            }
                        ))
                        .toggleStyle(.checkbox)
                        .font(.system(size: 10))
                    }
                }
            }
        }
        .padding(14)
        .background(cardContainer(tokens: tokens))
    }

    // MARK: - Karaoke Vocal Remover, Safe Volume Booster, Spatial & Menu Bar Persistence Grid

    private func dynamicsKaraokeBoosterAndLifecycleGrid(tokens: MacThemeTokens) -> some View {
        HStack(alignment: .top, spacing: 14) {
            VStack(alignment: .leading, spacing: 10) {
                Label(store.tr("header_dynamics_spatial"), systemImage: "music.mic")
                    .font(.system(size: 11, weight: .bold, design: .rounded))
                    .foregroundStyle(tokens.textSecondary)

                // Karaoke / Vocal Remover (300 Hz – 3.5 kHz Mid Cut)
                VStack(alignment: .leading, spacing: 6) {
                    Toggle(store.tr("karaoke_title"), isOn: Binding(
                        get: { store.config.karaokeEnabled },
                        set: { store.setKaraokeEnabled($0) }
                    ))
                    .font(.system(size: 12, weight: .bold))
                    Text(store.tr("karaoke_sub"))
                        .font(.system(size: 10.5))
                        .foregroundStyle(tokens.textSecondary)

                    if store.config.karaokeEnabled {
                        HStack {
                            Text(store.tr("karaoke_depth"))
                                .font(.system(size: 11))
                            Spacer()
                            Text("\(Int(store.config.karaokeVocalCutPercent))%")
                                .font(.system(size: 11, weight: .bold, design: .monospaced))
                                .foregroundStyle(tokens.accentPrimary)
                        }
                        Slider(
                            value: Binding(
                                get: { store.config.karaokeVocalCutPercent },
                                set: { store.setKaraokeVocalCutPercent($0) }
                            ),
                            in: 20...100
                        )
                    }
                }
                .padding(10)
                .background(RoundedRectangle(cornerRadius: 10).fill(tokens.elevatedSurface))

                // Volume Booster with Safe Limiter + Warning
                VStack(alignment: .leading, spacing: 6) {
                    HStack {
                        Label(store.tr("volume_booster_title"), systemImage: "speaker.wave.3.fill")
                            .font(.system(size: 12, weight: .bold))
                        Spacer()
                        Text("\(Int(store.config.volumeBoostPercent))%")
                            .font(.system(size: 11.5, weight: .bold, design: .monospaced))
                            .foregroundStyle(store.config.volumeBoostPercent > 100.5 ? .orange : tokens.accentSecondary)
                    }
                    Slider(
                        value: Binding(
                            get: { store.config.volumeBoostPercent },
                            set: { store.requestVolumeBoost($0) }
                        ),
                        in: 100...200
                    )
                    HStack {
                        Text(store.tr("volume_booster_sub"))
                            .font(.system(size: 10.5))
                            .foregroundStyle(tokens.textSecondary)
                        Spacer()
                        if store.config.volumeBoostPercent > 100.5 {
                            Text("SAFE LIMITER LOCKED")
                                .font(.system(size: 9.5, weight: .bold, design: .monospaced))
                                .foregroundStyle(.orange)
                        }
                    }
                }
                .padding(10)
                .background(RoundedRectangle(cornerRadius: 10).fill(tokens.elevatedSurface))

                Divider()

                Toggle("3D Binaural Virtual Surround (HRTF + Room)", isOn: Binding(
                    get: { store.config.binaural3dEnabled },
                    set: { store.setBinaural3dEnabled($0) }
                ))
                .font(.system(size: 12, weight: .medium))

                if store.config.binaural3dEnabled {
                    HStack {
                        Text("Surround Intensity")
                            .font(.system(size: 11))
                        Spacer()
                        Text("\(Int(store.config.binauralSurroundIntensityPercent))%")
                            .font(.system(size: 11, design: .monospaced))
                            .foregroundStyle(tokens.accentPrimary)
                    }
                    Slider(
                        value: Binding(get: { store.config.binauralSurroundIntensityPercent }, set: { store.setBinauralSurroundIntensity($0) }),
                        in: 0...100
                    )

                    HStack {
                        Text("Room Size")
                            .font(.system(size: 11))
                        Spacer()
                        Text("\(Int(store.config.binauralRoomSizePercent))%")
                            .font(.system(size: 11, design: .monospaced))
                            .foregroundStyle(tokens.accentPrimary)
                    }
                    Slider(
                        value: Binding(get: { store.config.binauralRoomSizePercent }, set: { store.setBinauralRoomSize($0) }),
                        in: 0...100
                    )
                }

                HStack {
                    Text("Mid/Side Holographic Soundstage")
                        .font(.system(size: 11.5))
                    Spacer()
                    Text("\(Int(store.config.virtualizerPercent))%")
                        .font(.system(size: 11, weight: .semibold, design: .monospaced))
                        .foregroundStyle(tokens.accentSecondary)
                }
                Slider(
                    value: Binding(get: { store.config.virtualizerPercent }, set: { store.setVirtualizer($0) }),
                    in: 0...100
                )

                Toggle("8D / 3D Ear-to-Ear Orbit Audio", isOn: Binding(
                    get: { store.config.orbit3dEnabled },
                    set: { store.setOrbit3dEnabled($0) }
                ))
                .font(.system(size: 12))

                HStack {
                    Text("Psychoacoustic Sub-Bass Punch")
                        .font(.system(size: 11))
                    Spacer()
                    Text("\(Int(store.config.subBassPunchPercent))%")
                        .font(.system(size: 11, weight: .bold, design: .monospaced))
                        .foregroundStyle(tokens.accentPrimary)
                }
                Slider(
                    value: Binding(get: { store.config.subBassPunchPercent }, set: { store.setSubBassPunch($0) }),
                    in: 0...100
                )

                HStack {
                    Text("Fidelity Exciter (>4 kHz Air)")
                        .font(.system(size: 11))
                    Spacer()
                    Text("\(Int(store.config.fidelityEnhancerPercent))%")
                        .font(.system(size: 11, weight: .bold, design: .monospaced))
                        .foregroundStyle(tokens.accentSecondary)
                }
                Slider(
                    value: Binding(get: { store.config.fidelityEnhancerPercent }, set: { store.setFidelityEnhancer($0) }),
                    in: 0...100
                )

                Toggle("Night Mode (Dialogue Compressor)", isOn: Binding(
                    get: { store.config.nightModeEnabled },
                    set: { store.setNightModeEnabled($0) }
                ))
                .font(.system(size: 12))

                Toggle("Soft-Knee Multi-Band Dynamic Glue", isOn: Binding(
                    get: { store.config.mbcEnabled },
                    set: { store.setMbcEnabled($0) }
                ))
                .font(.system(size: 12))

                Toggle("True-Peak Volume Guard (-0.5 dBFS)", isOn: Binding(
                    get: { store.config.limiterEnabled },
                    set: { store.setLimiterEnabled($0) }
                ))
                .font(.system(size: 12))
            }
            .frame(maxWidth: .infinity, alignment: .leading)
            .padding(14)
            .background(cardContainer(tokens: tokens))

            // Right card: Menu Bar Persistence, 15-Minute Smart Idle Auto-Suspend & Edge Glow
            VStack(alignment: .leading, spacing: 10) {
                Label(store.tr("header_menubar_lifecycle"), systemImage: "menubar.rectangle")
                    .font(.system(size: 11, weight: .bold, design: .rounded))
                    .foregroundStyle(tokens.textSecondary)

                Toggle(store.tr("keep_in_menubar"), isOn: Binding(
                    get: { store.config.permanentBackgroundMode },
                    set: { store.setKeepAliveInMenuBar($0) }
                ))
                .font(.system(size: 12, weight: .semibold))

                Toggle(store.tr("launch_at_login"), isOn: Binding(
                    get: { store.config.launchAtLogin },
                    set: { store.setLaunchAtLogin($0) }
                ))
                .font(.system(size: 12, weight: .semibold))

                VStack(alignment: .leading, spacing: 5) {
                    Toggle(store.tr("idle_suspend_title"), isOn: Binding(
                        get: { store.config.idleAutoSuspendEnabled },
                        set: { store.setIdleAutoSuspendEnabled($0) }
                    ))
                    .font(.system(size: 12, weight: .semibold))

                    Text(store.tr("idle_suspend_sub"))
                        .font(.system(size: 10.5))
                        .foregroundStyle(tokens.textSecondary)

                    if store.config.idleAutoSuspendEnabled {
                        HStack(spacing: 6) {
                            Text("Silence Timeout:")
                                .font(.system(size: 11))
                                .foregroundStyle(tokens.textSecondary)
                            ForEach([5, 15, 30, 60], id: \.self) { mins in
                                let sel = store.config.idleAutoSuspendMinutes == mins
                                Button("\(mins) min") {
                                    store.setIdleAutoSuspendMinutes(mins)
                                }
                                .buttonStyle(.plain)
                                .font(.system(size: 10.5, weight: sel ? .bold : .medium))
                                .padding(.horizontal, 8)
                                .padding(.vertical, 3)
                                .background(Capsule().fill(sel ? tokens.accentSecondary.opacity(0.24) : tokens.cardSurface))
                                .foregroundStyle(sel ? tokens.accentSecondary : tokens.textSecondary)
                            }
                        }
                    }
                }
                .padding(10)
                .background(RoundedRectangle(cornerRadius: 10).fill(tokens.elevatedSurface))

                Divider()

                Toggle("Reactive 4-Sided Window Edge Glow", isOn: Binding(
                    get: { store.config.edgeLightingEnabled },
                    set: { store.setEdgeLightingEnabled($0) }
                ))
                .font(.system(size: 12, weight: .medium))

                Toggle("Full-Screen Notched Bezel Glow (Auto-Hides on Pause)", isOn: Binding(
                    get: { store.config.edgeOverlayOverOtherApps },
                    set: { store.setEdgeBezelOverlay($0) }
                ))
                .font(.system(size: 12))

                Picker("Trigger", selection: Binding(
                    get: { store.config.edgeTriggerMode },
                    set: { store.setEdgeTriggerMode($0) }
                )) {
                    ForEach(EdgeTriggerMode.allCases) { m in
                        Text(m.shortLabel).tag(m)
                    }
                }
                .pickerStyle(.segmented)

                Picker("Edge Theme", selection: Binding(
                    get: { store.config.edgeColorTheme },
                    set: { store.setEdgeColorTheme($0) }
                )) {
                    ForEach(EdgeColorTheme.allCases) { t in
                        Text(t.title).tag(t)
                    }
                }

                Divider()

                Toggle("Global Hotkeys (Bypass • 3D • Night Mode • Presets)", isOn: Binding(
                    get: { store.config.globalHotkeys.enabled },
                    set: { store.setGlobalHotkeysEnabled($0) }
                ))
                .font(.system(size: 12, weight: .medium))

                if store.config.globalHotkeys.enabled {
                    Text("Bypass: \(store.config.globalHotkeys.toggleBypass)  •  3D: \(store.config.globalHotkeys.toggleSurround)  •  Night: \(store.config.globalHotkeys.toggleNightMode)  •  Preset: \(store.config.globalHotkeys.cyclePreset)")
                        .font(.system(size: 10, design: .monospaced))
                        .foregroundStyle(tokens.textSecondary)
                }
            }
            .frame(maxWidth: .infinity, alignment: .leading)
            .padding(14)
            .background(cardContainer(tokens: tokens))
        }
    }

    // MARK: - Community Presets Hub & .eqpro Share / Import Card

    private func communityPresetsAndShareHubCard(tokens: MacThemeTokens) -> some View {
        VStack(alignment: .leading, spacing: 12) {
            HStack {
                Label(store.tr("header_community"), systemImage: "person.3.sequence.fill")
                    .font(.system(size: 11, weight: .bold, design: .rounded))
                    .foregroundStyle(tokens.textSecondary)
                Text(store.isCommunityFromLiveNetwork ? "LIVE SYNCED" : "OFFLINE CACHE READY")
                    .font(.system(size: 9.5, weight: .bold, design: .monospaced))
                    .padding(.horizontal, 7)
                    .padding(.vertical, 2)
                    .background(Capsule().fill(tokens.accentSecondary.opacity(0.18)))
                    .foregroundStyle(tokens.accentSecondary)
                Spacer()
                Button {
                    store.copyCurrentPresetShareLink()
                } label: {
                    Label(store.tr("btn_copy_eqpro_link"), systemImage: "link")
                        .font(.system(size: 11, weight: .semibold))
                }
                .controlSize(.small)

                Button {
                    store.copyCommunitySubmissionJson(
                        name: uiState.communitySubmitName.isEmpty ? (store.activePreset?.name ?? "My Mac Studio Curve") : uiState.communitySubmitName,
                        author: uiState.communitySubmitAuthor
                    )
                } label: {
                    Label(store.tr("community_submit"), systemImage: "doc.on.doc")
                        .font(.system(size: 11))
                }
                .controlSize(.small)

                Button {
                    store.refreshCommunityPresets()
                } label: {
                    Label(store.tr("community_refresh"), systemImage: "arrow.clockwise")
                        .font(.system(size: 11))
                }
                .controlSize(.small)
            }

            // Paste eqpro:// deep-link or AutoEQ GraphicEQ text
            HStack(spacing: 8) {
                TextField(store.tr("share_code_placeholder"), text: $uiState.shareCodeInput)
                    .textFieldStyle(.roundedBorder)
                    .font(.system(size: 11.5))
                Button(store.tr("btn_import_code")) {
                    store.importFromShareCodeText(uiState.shareCodeInput)
                    uiState.shareCodeInput = ""
                }
                .buttonStyle(.borderedProminent)
                .controlSize(.small)
                .disabled(uiState.shareCodeInput.trimmingCharacters(in: .whitespacesAndNewlines).isEmpty)
            }

            ScrollView(.horizontal, showsIndicators: false) {
                HStack(spacing: 10) {
                    ForEach(store.communityPresets) { item in
                        VStack(alignment: .leading, spacing: 6) {
                            HStack {
                                Text(item.name)
                                    .font(.system(size: 12, weight: .bold))
                                    .lineLimit(1)
                                Spacer()
                                Text(item.author)
                                    .font(.system(size: 10.5, weight: .semibold))
                                    .foregroundStyle(tokens.accentPrimary)
                            }
                            Text(item.description)
                                .font(.system(size: 10.5))
                                .foregroundStyle(tokens.textSecondary)
                                .lineLimit(2)
                                .frame(height: 28, alignment: .topLeading)

                            HStack(spacing: 6) {
                                Button {
                                    store.upvoteCommunityPreset(item.id)
                                } label: {
                                    Label("\(item.upvotes)", systemImage: item.isUpvotedByUser ? "hand.thumbsup.fill" : "hand.thumbsup")
                                        .font(.system(size: 10.5, weight: .semibold))
                                        .foregroundStyle(item.isUpvotedByUser ? tokens.accentPrimary : tokens.textSecondary)
                                }
                                .buttonStyle(.plain)

                                Text("• \(item.downloads) saves")
                                    .font(.system(size: 10))
                                    .foregroundStyle(tokens.textSecondary)

                                Spacer()

                                Button(store.tr("community_apply")) {
                                    store.applyCommunityPreset(item, saveToCustom: false)
                                }
                                .controlSize(.mini)

                                Button(store.tr("community_save")) {
                                    store.applyCommunityPreset(item, saveToCustom: true)
                                }
                                .buttonStyle(.borderedProminent)
                                .controlSize(.mini)
                            }
                        }
                        .padding(10)
                        .frame(width: 265)
                        .background(
                            RoundedRectangle(cornerRadius: 12, style: .continuous)
                                .fill(tokens.elevatedSurface)
                                .overlay(
                                    RoundedRectangle(cornerRadius: 12, style: .continuous)
                                        .strokeBorder(tokens.borderSubtle, lineWidth: 1)
                                )
                        )
                    }
                }
            }
        }
        .padding(14)
        .background(cardContainer(tokens: tokens))
    }

    // MARK: - Language Switcher & About Equiliser Pro v1.1.1 Card

    private func languageAndAboutVersion3Card(tokens: MacThemeTokens) -> some View {
        HStack(spacing: 14) {
            VStack(alignment: .leading, spacing: 4) {
                Label(store.tr("header_about"), systemImage: "info.circle.fill")
                    .font(.system(size: 11, weight: .bold, design: .rounded))
                    .foregroundStyle(tokens.textSecondary)
                HStack(spacing: 8) {
                    Text("Equiliser Pro — \(DspConstants.aboutVersionDisplay)")
                        .font(.system(size: 13.5, weight: .heavy, design: .rounded))
                        .foregroundStyle(tokens.textPrimary)
                    Text("CoreAudio Tap + HAL Driver + AUv3 • Opt-In Calibration • 100% On-Device RAM")
                        .font(.system(size: 11))
                        .foregroundStyle(tokens.textSecondary)
                }
            }

            Spacer()

            Picker(store.tr("app_language"), selection: Binding(
                get: { store.config.appLanguage },
                set: { store.setAppLanguage($0) }
            )) {
                ForEach(AppLanguage.allCases) { lang in
                    Text(lang.displayLabel).tag(lang)
                }
            }
            .pickerStyle(.segmented)
            .labelsHidden()
            .frame(width: 195)

            Toggle("Notify on New Updates", isOn: Binding(
                get: { store.notifyOnNewUpdates },
                set: { store.setNotifyOnNewUpdates($0) }
            ))
            .toggleStyle(.checkbox)
            .font(.system(size: 11))

            Button {
                if store.hasPendingUpdate {
                    store.openPendingUpdateDownload()
                } else {
                    store.checkForUpdatesViaSparkle()
                }
            } label: {
                HStack(spacing: 4) {
                    if store.hasPendingUpdate {
                        Circle()
                            .fill(Color.orange)
                            .frame(width: 6, height: 6)
                    }
                    Label(store.updateStatusSummary ?? "Check Updates", systemImage: "arrow.triangle.2.circlepath")
                        .font(.system(size: 11.5, weight: .semibold))
                }
            }
            .controlSize(.small)

            Button {
                store.showWhatsNewModal = true
            } label: {
                Label(store.tr("btn_whats_new"), systemImage: "sparkles")
                    .font(.system(size: 11.5, weight: .semibold))
            }
            .controlSize(.small)

            Button {
                store.showOnboardingModal = true
            } label: {
                Label(store.tr("btn_onboarding"), systemImage: "wand.and.stars")
                    .font(.system(size: 11.5))
            }
            .controlSize(.small)

            Button {
                store.showRatingBanner = true
            } label: {
                Text(store.tr("btn_rate_feedback"))
                    .font(.system(size: 11.5, weight: .semibold))
            }
            .controlSize(.small)
        }
        .padding(14)
        .background(cardContainer(tokens: tokens))
    }

    // MARK: - Themes, Visualizer & Banner Helpers

    private func backgroundThemeSection(tokens: MacThemeTokens) -> some View {
        VStack(alignment: .leading, spacing: 10) {
            HStack {
                Label(store.tr("header_themes"), systemImage: "paintpalette.fill")
                    .font(.system(size: 11, weight: .bold, design: .rounded))
                    .foregroundStyle(tokens.textSecondary)
                Spacer()
                Text(store.config.backgroundTheme.title)
                    .font(.system(size: 11, weight: .bold))
                    .foregroundStyle(tokens.accentPrimary)
            }

            HStack(spacing: 8) {
                ForEach(AppBackgroundTheme.allCases) { theme in
                    let isSel = theme == store.config.backgroundTheme
                    Button {
                        store.setBackgroundTheme(theme)
                    } label: {
                        HStack(spacing: 6) {
                            themePreviewDot(for: theme, customPrimary: store.config.customBackgroundPrimaryArgb, customAccent: store.config.customThemeAccentArgb)
                            Text(theme.shortLabel)
                                .font(.system(size: 11, weight: isSel ? .bold : .medium))
                                .foregroundStyle(isSel ? tokens.accentPrimary : tokens.textPrimary)
                                .lineLimit(1)
                        }
                        .frame(maxWidth: .infinity)
                        .padding(.horizontal, 8)
                        .padding(.vertical, 7)
                        .background(
                            RoundedRectangle(cornerRadius: 10, style: .continuous)
                                .fill(isSel ? tokens.accentPrimary.opacity(0.18) : tokens.elevatedSurface)
                                .overlay(
                                    RoundedRectangle(cornerRadius: 10, style: .continuous)
                                        .strokeBorder(isSel ? tokens.accentPrimary : tokens.borderSubtle, lineWidth: isSel ? 1.5 : 1)
                                )
                        )
                    }
                    .buttonStyle(.plain)
                }
            }

            if store.config.backgroundTheme == .CUSTOM_GRADIENT {
                HStack(spacing: 14) {
                    Toggle("Solid Mode", isOn: Binding(
                        get: { store.config.customBackgroundSolidOnly },
                        set: { store.setCustomBackgroundSolidOnly($0) }
                    ))
                    .font(.system(size: 11.5, weight: .medium))
                    .controlSize(.small)

                    ColorPicker("Top / Solid", selection: Binding(
                        get: { MacThemeTokens.argbToColor(store.config.customBackgroundPrimaryArgb) },
                        set: { store.setCustomBackgroundPrimary($0) }
                    ))
                    .font(.system(size: 11.5))

                    if !store.config.customBackgroundSolidOnly {
                        ColorPicker("Gradient Bottom", selection: Binding(
                            get: { MacThemeTokens.argbToColor(store.config.customBackgroundSecondaryArgb) },
                            set: { store.setCustomBackgroundSecondary($0) }
                        ))
                        .font(.system(size: 11.5))
                    }

                    ColorPicker("Accent Color", selection: Binding(
                        get: { MacThemeTokens.argbToColor(store.config.customThemeAccentArgb) },
                        set: { store.setCustomThemeAccent($0) }
                    ))
                    .font(.system(size: 11.5))

                    Spacer()
                }
                .padding(.top, 2)
            }
        }
        .padding(14)
        .background(cardContainer(tokens: tokens))
    }

    private func themePreviewDot(for theme: AppBackgroundTheme, customPrimary: Int64, customAccent: Int64) -> some View {
        let colors: (Color, Color) = {
            switch theme {
            case .STUDIO_OBSIDIAN: return (Color(red: 0.035, green: 0.043, blue: 0.059), Color(red: 1.0, green: 0.478, blue: 0.184))
            case .AMOLED_PITCH_BLACK: return (Color(red: 0.086, green: 0.086, blue: 0.094), Color(red: 1.0, green: 0.333, blue: 0.133))
            case .FROSTED_TRANSLUCENT_GLASS: return (Color(red: 0.14, green: 0.25, blue: 0.38), .mint)
            case .MIDNIGHT_CYBERPUNK_NEON: return (Color(red: 0.14, green: 0.04, blue: 0.25), .pink)
            case .WARM_STUDIO_AMBER: return (Color(red: 0.15, green: 0.09, blue: 0.04), .orange)
            case .MINIMALIST_LIGHT_SILVER: return (.white, .blue)
            case .CUSTOM_GRADIENT: return (MacThemeTokens.argbToColor(customPrimary), MacThemeTokens.argbToColor(customAccent))
            }
        }()
        return ZStack {
            Circle().fill(colors.0).frame(width: 14, height: 14)
            Circle().strokeBorder(colors.1, lineWidth: 2).frame(width: 14, height: 14)
        }
    }

    private func statusBanner(_ message: String, tokens: MacThemeTokens) -> some View {
        HStack(spacing: 10) {
            Image(systemName: "sparkles")
                .foregroundStyle(tokens.accentSecondary)
            Text(message)
                .font(.system(size: 12, weight: .medium))
                .foregroundStyle(tokens.textPrimary)
            Spacer()
            if store.setupGuideHighlightPermission || message.localizedCaseInsensitiveContains("Audio Recording") {
                Button {
                    store.openSystemAudioCapturePrivacySettings()
                } label: {
                    Label("Open Setting", systemImage: "arrow.up.forward.app")
                        .font(.system(size: 11, weight: .semibold))
                }
                .buttonStyle(.borderedProminent)
                .controlSize(.small)
                .tint(tokens.accentPrimary)
            }
            Button(store.tr("btn_close")) {
                store.bannerMessage = nil
            }
            .buttonStyle(.plain)
            .font(.system(size: 11))
            .foregroundStyle(tokens.textSecondary)
        }
        .padding(.horizontal, 12)
        .padding(.vertical, 8)
        .background(
            RoundedRectangle(cornerRadius: 10, style: .continuous)
                .fill(tokens.accentPrimary.opacity(0.16))
        )
    }

    private func visualizerAndAuditionDeck(tokens: MacThemeTokens) -> some View {
        VStack(alignment: .leading, spacing: 10) {
            HStack {
                Label(store.tr("header_visualizer"), systemImage: "waveform.circle.fill")
                    .font(.system(size: 11, weight: .bold, design: .rounded))
                    .foregroundStyle(tokens.textSecondary)
                Spacer()

                Picker("Mode", selection: Binding(
                    get: { store.config.visualizerStyle },
                    set: { store.setVisualizerStyle($0) }
                )) {
                    ForEach(VisualizerStyle.allCases) { mode in
                        Text(mode.shortLabel).tag(mode)
                    }
                }
                .pickerStyle(.menu)
                .frame(width: 135)

                Picker("Palette", selection: Binding(
                    get: { store.config.visualizerPalette },
                    set: { store.setVisualizerPalette($0) }
                )) {
                    ForEach(VisualizerPalette.allCases) { pal in
                        Text(pal.title).tag(pal)
                    }
                }
                .pickerStyle(.menu)
                .frame(width: 175)
            }

            if store.config.visualizerEnabled {
                IsolatedLiveVisualizerView(
                    visualizerModel: store.visualizerModel,
                    style: store.config.visualizerStyle,
                    palette: store.config.visualizerPalette,
                    tokens: tokens
                )
            }

            HStack(spacing: 10) {
                Button {
                    store.openReferenceAudioFilePanel()
                } label: {
                    Label(store.tr("open_audio_file"), systemImage: "music.note.list")
                }

                if store.loadedTrackTitle != nil {
                    Button {
                        store.toggleReferencePlayback()
                    } label: {
                        Label(
                            store.isPlayingReferenceFile ? "Pause (\(store.loadedTrackTitle ?? ""))" : "Play (\(store.loadedTrackTitle ?? ""))",
                            systemImage: store.isPlayingReferenceFile ? "pause.fill" : "play.fill"
                        )
                    }
                }

                if #available(macOS 14.2, *) {
                    Button {
                        store.toggleSystemLoopback()
                    } label: {
                        Label(
                            store.isSystemLoopbackActive ? store.tr("stop_system_dsp") : store.tr("start_system_dsp"),
                            systemImage: "waveform.path.ecg"
                        )
                    }
                    .buttonStyle(.borderedProminent)
                    .tint(store.isSystemLoopbackActive ? tokens.accentSecondary : tokens.accentPrimary)
                }

                Spacer()

                Text("Equiliser Pro • \(DspConstants.aboutVersionDisplay)")
                    .font(.system(size: 11, weight: .semibold, design: .monospaced))
                    .foregroundStyle(tokens.textSecondary)
            }
        }
        .padding(14)
        .background(cardContainer(tokens: tokens))
    }

    private func cardContainer(tokens: MacThemeTokens) -> some View {
        RoundedRectangle(cornerRadius: 16, style: .continuous)
            .fill(tokens.cardSurface)
            .overlay(
                RoundedRectangle(cornerRadius: 16, style: .continuous)
                    .strokeBorder(tokens.borderSubtle, lineWidth: 1)
            )
    }

    private func outputIconName(_ profile: MacOutputProfile) -> String {
        switch profile {
        case .SPEAKER: return "laptopcomputer"
        case .WIRED_HEADPHONES: return "headphones"
        case .BLUETOOTH: return "airpodspro"
        case .USB_DAC: return "cable.connector"
        }
    }
}

private struct IsolatedLiveVisualizerView: View {
    @ObservedObject var visualizerModel: VisualizerModel
    let style: VisualizerStyle
    let palette: VisualizerPalette
    let tokens: MacThemeTokens

    var body: some View {
        MacLiveVisualizerView(
            frame: visualizerModel.frame,
            style: style,
            palette: palette,
            tokens: tokens
        )
    }
}

private struct IsolatedEdgeGlowBorderView: View {
    let config: PersistedDspConfig
    @ObservedObject var visualizerModel: VisualizerModel
    let cornerRadius: CGFloat

    var body: some View {
        MacEdgeGlowBorderView(
            config: config,
            frame: visualizerModel.frame,
            cornerRadius: cornerRadius
        )
    }
}

private struct RotaryKnobView: View {
    let title: String
    @Binding var value: Double
    let range: ClosedRange<Double>
    let valueText: String
    let tokens: MacThemeTokens

    @StateObject private var dragState = RotaryKnobDragState()

    private var normalizedValue: Double {
        min(max((value - range.lowerBound) / (range.upperBound - range.lowerBound), 0.0), 1.0)
    }

    var body: some View {
        VStack(spacing: 4) {
            ZStack {
                Circle()
                    .fill(tokens.cardSurface)
                    .overlay(Circle().strokeBorder(tokens.borderSubtle, lineWidth: 1))

                ForEach(0..<13, id: \.self) { tick in
                    Capsule()
                        .fill(tick <= Int(normalizedValue * 12.0) ? tokens.accentPrimary : tokens.borderSubtle)
                        .frame(width: 2, height: tick.isMultiple(of: 3) ? 7 : 4)
                        .offset(y: -37)
                        .rotationEffect(.degrees(-135.0 + Double(tick) * 270.0 / 12.0))
                }

                Circle()
                    .trim(from: 0.125, to: 0.875)
                    .stroke(tokens.borderSubtle.opacity(0.9), style: StrokeStyle(lineWidth: 5, lineCap: .round))
                    .rotationEffect(.degrees(90))
                Circle()
                    .trim(from: 0.125, to: 0.125 + 0.75 * normalizedValue)
                    .stroke(tokens.accentPrimary, style: StrokeStyle(lineWidth: 5, lineCap: .round))
                    .rotationEffect(.degrees(90))
                    .shadow(color: tokens.accentPrimary.opacity(0.8), radius: 5)

                Text(valueText)
                    .font(.system(size: 10, weight: .heavy, design: .monospaced))
                    .foregroundStyle(tokens.textPrimary)
                    .lineLimit(1)
                    .minimumScaleFactor(0.72)
                    .padding(.horizontal, 7)
            }
            .frame(width: 82, height: 82)
            .contentShape(Circle())
            .gesture(
                DragGesture(minimumDistance: 0)
                    .onChanged { gesture in
                        if !dragState.isDragging {
                            dragState.dragOrigin = value
                            dragState.isDragging = true
                        }
                        let span = range.upperBound - range.lowerBound
                        value = min(max(dragState.dragOrigin - Double(gesture.translation.height) * span / 150.0, range.lowerBound), range.upperBound)
                    }
                    .onEnded { _ in
                        dragState.isDragging = false
                    }
            )
            .accessibilityElement()
            .accessibilityLabel(title)
            .accessibilityValue(valueText)

            Text(title)
                .font(.system(size: 8, weight: .heavy, design: .rounded))
                .foregroundStyle(tokens.textSecondary)
                .lineLimit(1)
                .minimumScaleFactor(0.8)
        }
        .frame(width: 96)
    }
}

@MainActor
private final class RotaryKnobDragState: ObservableObject {
    @Published var dragOrigin: Double = 0.0
    @Published var isDragging = false
}

@MainActor
private final class GuideTabState: ObservableObject {
    @Published var selectedTab: Int = 0
}

private struct MacSetupGuidelinesSheet: View {
    @ObservedObject var store: EquiliserStore
    let tokens: MacThemeTokens
    @StateObject private var tabState = GuideTabState()

    var body: some View {
        VStack(alignment: .leading, spacing: 14) {
            HStack {
                Image(systemName: "waveform.badge.magnifyingglass")
                    .font(.system(size: 22))
                    .foregroundStyle(tokens.accentPrimary)
                VStack(alignment: .leading, spacing: 2) {
                    Text("Equiliser Pro — \(DspConstants.aboutVersionDisplay) Quick Guide & Privacy")
                        .font(.system(size: 17, weight: .bold, design: .rounded))
                    Text("macOS 14.2+ Driverless CoreAudio Process Tap • Zero Virtual Drivers • 100% On-Device RAM")
                        .font(.system(size: 11.5))
                        .foregroundStyle(.secondary)
                }

                Spacer()
                Button {
                    store.completeOnboarding()
                } label: {
                    Image(systemName: "xmark.circle.fill")
                        .font(.system(size: 18))
                        .foregroundStyle(.secondary)
                }
                .buttonStyle(.plain)
            }

            Picker("Quick Guide Tab", selection: $tabState.selectedTab) {
                Text("Start System DSP & Privacy").tag(0)
                Text("v1.1.1 Feature Tour").tag(1)
            }
            .pickerStyle(.segmented)

            if store.setupGuideHighlightPermission {
                HStack(alignment: .top, spacing: 10) {
                    Image(systemName: "exclamationmark.triangle.fill")
                        .foregroundStyle(.orange)
                    VStack(alignment: .leading, spacing: 6) {
                        Text("System Audio Recording Permission Needed")
                            .font(.system(size: 12.5, weight: .bold))
                        Text("Enable 'System Audio Recording Only' in Privacy & Security, then click Relaunch App if Equiliser Pro was already running.")
                            .font(.system(size: 11.5))
                            .foregroundStyle(.secondary)
                        HStack(spacing: 8) {
                            Button {
                                store.openSystemAudioCapturePrivacySettings()
                            } label: {
                                Label("Open System Audio Recording Setting", systemImage: "arrow.up.forward.app")
                                    .font(.system(size: 11.5, weight: .semibold))
                            }
                            .buttonStyle(.borderedProminent)
                            .controlSize(.small)
                            .tint(.orange)

                            Button {
                                store.relaunchAppToApplyPermissions()
                            } label: {
                                Label("Relaunch App", systemImage: "arrow.clockwise")
                                    .font(.system(size: 11.5, weight: .semibold))
                            }
                            .buttonStyle(.bordered)
                            .controlSize(.small)
                        }
                    }
                }
                .padding(10)
                .background(RoundedRectangle(cornerRadius: 10).fill(Color.orange.opacity(0.14)))
            }

            if tabState.selectedTab == 0 {
                VStack(alignment: .leading, spacing: 10) {
                    guideStep(
                        num: "1",
                        title: "Click \"Start System DSP\" & Choose \"Allow\"",
                        detail: "When macOS prompts for System Audio Recording access, click Allow. Zero microphone permission is ever requested."
                    )
                    guideStep(
                        num: "2",
                        title: "Menu Bar Persistence & 15-Minute Battery Auto-Suspend",
                        detail: "Closing the Studio window hides the Dock icon while keeping DSP active in the Menu Bar. After 15 minutes of silence, CoreAudio DSP suspends to 0.0% CPU and wakes instantly when audio resumes."
                    )
                    guideStep(
                        num: "3",
                        title: "100% On-Device Privacy Guarantee",
                        detail: "Equiliser Pro omits NSMicrophoneUsageDescription, never records audio to disk, and transmits zero audio telemetry."
                    )
                }
            } else {
                ScrollView {
                    VStack(alignment: .leading, spacing: 9) {
                        guideStep(num: "1", title: "Smart Auto Mode + 4.0s Stability + 650ms EQ Ramp", detail: "Adapts EQ curves across active apps, song genres and output routes only after 4.0 seconds of stable classification (>= 0.72 confidence).")
                        guideStep(num: "2", title: "825+ AutoEq Headphone Profiles + Bluetooth Auto-Preset", detail: "Instant search & category filters for 825+ headphones/TWS with automatic preset switch on Bluetooth connect and revert on disconnect.")
                        guideStep(num: "3", title: "Per-App EQ & Auto Call Clarity", detail: "Bind presets to Spotify, Apple Music, Safari, Chrome, VLC & auto-boost 1–4 kHz speech during Zoom, FaceTime, Meet & Teams calls.")
                        guideStep(num: "4", title: "Karaoke Vocal Remover, Safe Volume Booster, Sleep Timer & .eqpro", detail: "300 Hz–3.5 kHz center vocal remover, 200% Safe Limiter booster, 15s fade-out Sleep Timer, Community Hub & .eqpro share.")
                    }
                }
                .frame(maxHeight: 260)
            }

            Divider()

            HStack(spacing: 10) {
                Button {
                    store.openSystemAudioCapturePrivacySettings()
                } label: {
                    Label("Open Audio Recording Setting", systemImage: "lock.shield")
                }

                Button {
                    store.showSetupGuideSheet = false
                    store.showOnboardingModal = true
                } label: {
                    Label(store.tr("btn_onboarding"), systemImage: "wand.and.stars")
                }

                Spacer()

                Button(store.tr("btn_got_it")) {
                    store.completeOnboarding()
                }
                .buttonStyle(.borderedProminent)
                .keyboardShortcut(.defaultAction)
            }
        }
        .padding(20)
        .frame(width: 610)
    }

    private func guideStep(num: String, title: String, detail: String) -> some View {
        HStack(alignment: .top, spacing: 10) {
            Text(num)
                .font(.system(size: 11, weight: .heavy, design: .rounded))
                .frame(width: 22, height: 22)
                .background(Circle().fill(tokens.accentPrimary.opacity(0.22)))
                .foregroundStyle(tokens.accentPrimary)
            VStack(alignment: .leading, spacing: 2) {
                Text(title)
                    .font(.system(size: 12.5, weight: .semibold))
                Text(detail)
                    .font(.system(size: 11))
                    .foregroundStyle(.secondary)
                    .fixedSize(horizontal: false, vertical: true)
            }
        }
    }
}
