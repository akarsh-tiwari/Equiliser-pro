import AppKit
import SwiftUI

private struct VisualEffectBackground: NSViewRepresentable {
    var material: NSVisualEffectView.Material
    var blendingMode: NSVisualEffectView.BlendingMode = .behindWindow

    func makeNSView(context: Context) -> NSVisualEffectView {
        let view = NSVisualEffectView()
        view.material = material
        view.blendingMode = blendingMode
        view.state = .active
        return view
    }

    func updateNSView(_ nsView: NSVisualEffectView, context: Context) {
        nsView.material = material
        nsView.blendingMode = blendingMode
    }
}

@MainActor
private final class PopoverLocalState: ObservableObject {
    @Published var autoEqQuery: String = ""
    @Published var autoEqCategory: String = "All"
    @Published var customPresetDraft: String = ""
    @Published var customSleepDraft: String = "25"
    @Published var onboardingStep: Int = 0
}

public struct MenuBarPopoverView: View {
    @ObservedObject var viewModel: MenuBarViewModel
    @ObservedObject var dspEngine: M4AudioDspEngine
    @StateObject private var local = PopoverLocalState()

    public init(viewModel: MenuBarViewModel) {
        self.viewModel = viewModel
        self.dspEngine = viewModel.dspEngine
    }

    public var body: some View {
        let theme = viewModel.config.theme
        let lang = viewModel.config.language
        let textPrimary = theme.isLight ? Color.black : Color.white
        let textMuted = theme.isLight ? Color.black.opacity(0.60) : Color.white.opacity(0.65)
        let cardBg = theme.isLight ? Color.black.opacity(0.05) : Color.white.opacity(0.06)

        ZStack {
            VisualEffectBackground(material: theme.isLight ? .headerView : .hudWindow)
            theme.surfaceTint

            VStack(spacing: 9) {
                headerRow(theme: theme, lang: lang, textPrimary: textPrimary, textMuted: textMuted)
                tabBar(theme: theme, lang: lang, textPrimary: textPrimary, textMuted: textMuted, cardBg: cardBg)

                if viewModel.showOnboarding {
                    onboardingCard(theme: theme, textPrimary: textPrimary, textMuted: textMuted, cardBg: cardBg)
                } else if viewModel.showWhatsNewV3 {
                    whatsNewCard(theme: theme, lang: lang, textPrimary: textPrimary, textMuted: textMuted, cardBg: cardBg)
                } else {
                    switch viewModel.activeTab {
                    case .eq:
                        presetAndCallBar(theme: theme, textPrimary: textPrimary, textMuted: textMuted, cardBg: cardBg)
                        outputPresetsRow(theme: theme, textPrimary: textPrimary, textMuted: textMuted, cardBg: cardBg)
                        frequencyResponseSplineCanvas(theme: theme, cardBg: cardBg)
                        bandSlidersRow(theme: theme, textPrimary: textPrimary, textMuted: textMuted, cardBg: cardBg)
                        quickSlidersAndToolsRow(theme: theme, lang: lang, textPrimary: textPrimary, textMuted: textMuted, cardBg: cardBg)
                    case .autoEqBt:
                        autoEqAndBluetoothTab(theme: theme, textPrimary: textPrimary, textMuted: textMuted, cardBg: cardBg)
                    case .perAppCalls:
                        perAppAndCallsTab(theme: theme, textPrimary: textPrimary, textMuted: textMuted, cardBg: cardBg)
                    case .communityShare:
                        communityAndShareTab(theme: theme, textPrimary: textPrimary, textMuted: textMuted, cardBg: cardBg)
                    }
                }

                if viewModel.showRatingPrompt {
                    HStack(spacing: 6) {
                        Text("Enjoying Equiliser Pro?")
                            .font(.system(size: 10.5, weight: .bold))
                            .foregroundColor(textPrimary)
                        Spacer()
                        Button("Rate 5★") { viewModel.dismissRating(permanently: true) }
                            .controlSize(.mini)
                        Button("Later") { viewModel.dismissRating(permanently: false) }
                            .controlSize(.mini)
                    }
                    .padding(6)
                    .background(cardBg)
                    .clipShape(RoundedRectangle(cornerRadius: 8))
                }

                footerRow(theme: theme, lang: lang, textPrimary: textPrimary, textMuted: textMuted)
            }
            .padding(13)
            .animation(.spring(response: 0.28, dampingFraction: 0.82), value: viewModel.activeTab)
        }
        .frame(width: 480, height: 660)
        .alert("High Volume Booster Safety Warning", isPresented: $viewModel.showVolumeWarning) {
            Button("Enable with -0.5 dBFS Volume Guard") { viewModel.confirmVolumeWarning() }
            Button("Cancel", role: .cancel) {}
        } message: {
            Text("Boosting above 100% increases loudness above macOS reference level. Volume Guard (-0.5 dBFS true peak) stays locked ON.")
        }
        .onAppear {
            viewModel.setPopoverVisible(true)
        }
        .onDisappear {
            viewModel.setPopoverVisible(false)
        }
    }

    @ViewBuilder
    private func headerRow(theme: MenuBarTheme, lang: MenuBarLanguage, textPrimary: Color, textMuted: Color) -> some View {
        HStack {
            VStack(alignment: .leading, spacing: 2) {
                HStack(spacing: 6) {
                    Text(MenuBarL10n.tr("title", lang))
                        .font(.system(size: 14, weight: .heavy, design: .rounded))
                        .foregroundColor(textPrimary)

                    Text(MenuBarDspConstants.versionDisplay)
                        .font(.system(size: 9.5, weight: .bold))
                        .padding(.horizontal, 6)
                        .padding(.vertical, 2)
                        .background(theme.accentPrimary.opacity(0.18))
                        .foregroundColor(theme.accentPrimary)
                        .clipShape(Capsule())

                    if viewModel.isAutoCallActive {
                        Text("CALL CLARITY")
                            .font(.system(size: 9, weight: .bold))
                            .padding(.horizontal, 5)
                            .padding(.vertical, 2)
                            .background(theme.accentSecondary.opacity(0.22))
                            .foregroundColor(theme.accentSecondary)
                            .clipShape(Capsule())
                    }
                }
                Text("\(dspEngine.activeOutputDevice) • \(dspEngine.activeRouteKind.rawValue)")
                    .font(.system(size: 10.5, weight: .medium))
                    .foregroundColor(textMuted)
                    .lineLimit(1)
                HStack(spacing: 6) {
                    statusPill(
                        viewModel.config.dspEnabled && dspEngine.engineRunning ? "• DSP ACTIVE" : "DSP OFF",
                        color: viewModel.config.dspEnabled && dspEngine.engineRunning ? theme.accentSecondary : textMuted
                    )
                    statusPill(
                        "Volume Guard [SAFE]",
                        color: theme.accentPrimary
                    )
                }
            }

            Spacer()

            Button {
                viewModel.toggleLanguage()
            } label: {
                Text(lang == .english ? "EN | हिं" : "हिं | EN")
                    .font(.system(size: 10, weight: .bold))
                    .padding(.horizontal, 7)
                    .padding(.vertical, 4)
                    .background(theme.accentPrimary.opacity(0.16))
                    .foregroundColor(theme.accentPrimary)
                    .clipShape(Capsule())
            }
            .buttonStyle(.plain)

            Button {
                viewModel.config.dspEnabled.toggle()
            } label: {
                Image(systemName: "power.circle.fill")
                    .font(.system(size: 25))
                    .foregroundColor(viewModel.config.dspEnabled ? theme.accentSecondary : textMuted)
            }
            .buttonStyle(.plain)
        }
    }

    @ViewBuilder
    private func statusPill(_ title: String, color: Color) -> some View {
        Text(title)
            .font(.system(size: 8.5, weight: .heavy, design: .rounded))
            .padding(.horizontal, 6)
            .padding(.vertical, 3)
            .background(color.opacity(0.17))
            .foregroundColor(color)
            .clipShape(Capsule())
            .shadow(color: color.opacity(0.35), radius: 4)
    }

    @ViewBuilder
    private func outputPresetsRow(theme: MenuBarTheme, textPrimary: Color, textMuted: Color, cardBg: Color) -> some View {
        VStack(alignment: .leading, spacing: 5) {
            Text("OUTPUT PRESETS")
                .font(.system(size: 8.5, weight: .heavy, design: .rounded))
                .foregroundColor(textMuted)
            ScrollView(.horizontal, showsIndicators: false) {
                HStack(spacing: 5) {
                    outputPresetChip("Speaker", icon: "hifispeaker.2.fill", selected: viewModel.config.activePresetId == "speaker_unified", theme: theme, cardBg: cardBg) {
                        viewModel.selectPreset(id: "speaker_unified")
                    }
                    outputPresetChip("Home Theater", icon: "tv", selected: viewModel.config.activePresetId == "speaker_home_theater", theme: theme, cardBg: cardBg) {
                        viewModel.selectPreset(id: "speaker_home_theater")
                    }
                    outputPresetChip("Party Speaker", icon: "speaker.wave.3.fill", selected: viewModel.config.activePresetId == "speaker_party", theme: theme, cardBg: cardBg) {
                        viewModel.selectPreset(id: "speaker_party")
                    }
                    outputPresetChip("Small Speaker", icon: "hifispeaker.fill", selected: viewModel.config.activePresetId == "speaker_small_clarity", theme: theme, cardBg: cardBg) {
                        viewModel.selectPreset(id: "speaker_small_clarity")
                    }
                    outputPresetChip("AutoEq Headphones", icon: "headphones", selected: viewModel.activeTab == .autoEqBt, theme: theme, cardBg: cardBg) {
                        viewModel.activeTab = .autoEqBt
                    }
                    outputPresetChip("Bluetooth Device", icon: "dot.radiowaves.left.and.right", selected: viewModel.activeTab == .autoEqBt && dspEngine.activeRouteKind == .bluetoothHeadphones, theme: theme, cardBg: cardBg) {
                        viewModel.activeTab = .autoEqBt
                    }
                }
            }
        }
        .padding(7)
        .background(cardBg)
        .clipShape(RoundedRectangle(cornerRadius: 9))
    }

    private func outputPresetChip(
        _ title: String,
        icon: String,
        selected: Bool,
        theme: MenuBarTheme,
        cardBg: Color,
        action: @escaping () -> Void
    ) -> some View {
        Button(action: action) {
            Label(title, systemImage: icon)
                .font(.system(size: 9, weight: selected ? .bold : .medium))
                .lineLimit(1)
                .padding(.horizontal, 7)
                .padding(.vertical, 5)
                .background(selected ? theme.accentPrimary.opacity(0.20) : cardBg)
                .foregroundColor(selected ? theme.accentPrimary : theme.isLight ? .black : .white)
                .clipShape(RoundedRectangle(cornerRadius: 7))
        }
        .buttonStyle(.plain)
    }

    @ViewBuilder
    private func tabBar(theme: MenuBarTheme, lang: MenuBarLanguage, textPrimary: Color, textMuted: Color, cardBg: Color) -> some View {
        HStack(spacing: 4) {
            ForEach(MenuBarPopoverTab.allCases) { tab in
                let sel = viewModel.activeTab == tab
                Button {
                    withAnimation(.spring(response: 0.26, dampingFraction: 0.80)) {
                        viewModel.activeTab = tab
                    }
                } label: {
                    Text(tab.label(lang))
                        .font(.system(size: 10.5, weight: sel ? .bold : .medium))
                        .frame(maxWidth: .infinity)
                        .padding(.vertical, 5)
                        .background(sel ? theme.accentPrimary.opacity(0.22) : cardBg)
                        .foregroundColor(sel ? theme.accentPrimary : textMuted)
                        .clipShape(RoundedRectangle(cornerRadius: 7))
                }
                .buttonStyle(.plain)
            }
        }
    }

    @ViewBuilder
    private func presetAndCallBar(theme: MenuBarTheme, textPrimary: Color, textMuted: Color, cardBg: Color) -> some View {
        HStack(spacing: 6) {
            Menu {
                ForEach(viewModel.allPresets) { preset in
                    Button {
                        viewModel.selectPreset(id: preset.id)
                    } label: {
                        if preset.id == viewModel.config.activePresetId {
                            Label(preset.name, systemImage: "checkmark")
                        } else {
                            Text(preset.name)
                        }
                    }
                }
            } label: {
                HStack {
                    Text(viewModel.activePreset?.name ?? "Custom EQ Curve")
                        .font(.system(size: 11.5, weight: .semibold))
                        .foregroundColor(theme.accentPrimary)
                        .lineLimit(1)
                    Spacer()
                    Image(systemName: "chevron.down")
                        .font(.system(size: 10, weight: .bold))
                        .foregroundColor(textMuted)
                }
                .padding(.horizontal, 10)
                .padding(.vertical, 6)
                .background(cardBg)
                .clipShape(RoundedRectangle(cornerRadius: 8))
            }

            Button {
                viewModel.toggleAutoGenreMode()
            } label: {
                Label("Auto", systemImage: "sparkles")
                    .font(.system(size: 10.5, weight: .semibold))
                    .foregroundColor(viewModel.config.autoGenrePresetMode ? .black : textPrimary)
                    .padding(.horizontal, 8)
                    .padding(.vertical, 5)
                    .background(viewModel.config.autoGenrePresetMode ? theme.accentPrimary : cardBg)
                    .clipShape(RoundedRectangle(cornerRadius: 8))
            }
            .buttonStyle(.plain)

            Button("Flat") {
                viewModel.resetFlat()
            }
            .buttonStyle(.bordered)
            .controlSize(.small)
        }
    }

    @ViewBuilder
    private func frequencyResponseSplineCanvas(theme: MenuBarTheme, cardBg: Color) -> some View {
        Canvas { ctx, size in
            let w = size.width
            let h = size.height
            let midY = h / 2.0

            let bins = dspEngine.spectrumLevels
            if !bins.isEmpty {
                let barW = (w - CGFloat(bins.count - 1) * 3) / CGFloat(bins.count)
                for (i, amp) in bins.enumerated() {
                    let barH = max(2.0, CGFloat(amp) * h * 0.72)
                    let x = CGFloat(i) * (barW + 3)
                    let rect = CGRect(x: x, y: h - barH, width: barW, height: barH)
                    ctx.fill(Path(roundedRect: rect, cornerRadius: 2), with: .color(theme.accentSecondary.opacity(0.22)))
                }
            }

            var zeroLine = Path()
            zeroLine.move(to: CGPoint(x: 0, y: midY))
            zeroLine.addLine(to: CGPoint(x: w, y: midY))
            ctx.stroke(zeroLine, with: .color(Color.gray.opacity(0.32)), lineWidth: 1)

            let steps = 64
            let minLog = log10(20.0)
            let maxLog = log10(20000.0)
            var pts: [CGPoint] = []
            for s in 0...steps {
                let frac = Double(s) / Double(steps)
                let hz = pow(10.0, minLog + frac * (maxLog - minLog))
                let db = M4AudioDspEngine.evaluateResponseDb(
                    hz: hz,
                    bands: viewModel.config.bands,
                    bassBoostPercent: viewModel.config.bassBoostPercent,
                    autoEqProfileId: viewModel.config.autoEqProfileId
                )
                let clampedDb = max(-14.0, min(14.0, db))
                pts.append(CGPoint(
                    x: CGFloat(frac) * w,
                    y: midY - CGFloat(clampedDb / 14.0) * (h * 0.44)
                ))
            }

            var curve = Path()
            if pts.count >= 4 {
                curve.move(to: pts[0])
                for i in 0..<(pts.count - 1) {
                    let p0 = pts[max(i - 1, 0)]
                    let p1 = pts[i]
                    let p2 = pts[i + 1]
                    let p3 = pts[min(i + 2, pts.count - 1)]
                    let c1 = CGPoint(x: p1.x + (p2.x - p0.x) / 6.0, y: p1.y + (p2.y - p0.y) / 6.0)
                    let c2 = CGPoint(x: p2.x - (p3.x - p1.x) / 6.0, y: p2.y - (p3.y - p1.y) / 6.0)
                    curve.addCurve(to: p2, control1: c1, control2: c2)
                }
            }

            ctx.stroke(
                curve,
                with: .linearGradient(
                    Gradient(colors: [theme.accentPrimary, theme.accentSecondary]),
                    startPoint: .zero,
                    endPoint: CGPoint(x: w, y: 0)
                ),
                style: StrokeStyle(lineWidth: 2.2, lineCap: .round, lineJoin: .round)
            )
        }
        .frame(height: 82)
        .padding(6)
        .background(cardBg)
        .clipShape(RoundedRectangle(cornerRadius: 12))
    }

    @ViewBuilder
    private func bandSlidersRow(theme: MenuBarTheme, textPrimary: Color, textMuted: Color, cardBg: Color) -> some View {
        HStack(spacing: 4) {
            ForEach(viewModel.config.bands) { band in
                VStack(spacing: 4) {
                    Text(String(format: "%+.0f", band.gainDb))
                        .font(.system(size: 9, weight: .bold, design: .monospaced))
                        .foregroundColor(band.gainDb >= 0 ? theme.accentPrimary : textMuted)

                    MenuBarVerticalFader(
                        value: Binding(
                            get: { band.gainDb },
                            set: { viewModel.updateBandGain(index: band.index, gainDb: $0) }
                        ),
                        accent: theme.accentPrimary
                    )
                    .frame(height: 112)

                    Text(MenuBarDspConstants.isoShortLabels[band.index])
                        .font(.system(size: 9, weight: .semibold))
                        .foregroundColor(textPrimary.opacity(0.85))
                }
                .frame(maxWidth: .infinity)
            }
        }
        .padding(.vertical, 8)
        .padding(.horizontal, 6)
        .background(cardBg)
        .clipShape(RoundedRectangle(cornerRadius: 12))
    }

    @ViewBuilder
    private func quickSlidersAndToolsRow(theme: MenuBarTheme, lang: MenuBarLanguage, textPrimary: Color, textMuted: Color, cardBg: Color) -> some View {
        VStack(spacing: 6) {
            HStack {
                Text(MenuBarL10n.tr("bass_boost", lang))
                    .font(.system(size: 10.5, weight: .semibold))
                    .foregroundColor(textPrimary)
                    .frame(width: 78, alignment: .leading)
                Slider(value: $viewModel.config.bassBoostPercent, in: 0...100)
                    .tint(theme.accentPrimary)
                Text("\(Int(viewModel.config.bassBoostPercent))%")
                    .font(.system(size: 10, design: .monospaced))
                    .foregroundColor(theme.accentPrimary)
                    .frame(width: 34, alignment: .trailing)
            }

            HStack {
                Text(MenuBarL10n.tr("preamp", lang))
                    .font(.system(size: 10.5, weight: .semibold))
                    .foregroundColor(textPrimary)
                    .frame(width: 78, alignment: .leading)
                Slider(value: $viewModel.config.preampDb, in: -15...15)
                    .tint(theme.accentSecondary)
                Text(String(format: "%+.1f", viewModel.config.effectivePreampDb()))
                    .font(.system(size: 10, design: .monospaced))
                    .foregroundColor(theme.accentSecondary)
                    .frame(width: 34, alignment: .trailing)
            }

            HStack {
                Text(MenuBarL10n.tr("booster", lang))
                    .font(.system(size: 10.5, weight: .semibold))
                    .foregroundColor(textPrimary)
                    .frame(width: 78, alignment: .leading)
                Slider(
                    value: Binding(
                        get: { viewModel.config.volumeBoostPercent },
                        set: { viewModel.requestVolumeBoost($0) }
                    ),
                    in: 100...200
                )
                Text("\(Int(viewModel.config.volumeBoostPercent))%")
                    .font(.system(size: 10, design: .monospaced))
                    .foregroundColor(viewModel.config.volumeBoostPercent > 100.5 ? .orange : textMuted)
                    .frame(width: 34, alignment: .trailing)
            }

            HStack(spacing: 8) {
                Toggle(MenuBarL10n.tr("karaoke", lang), isOn: $viewModel.config.karaokeEnabled)
                    .toggleStyle(.checkbox)
                    .font(.system(size: 10.5))
                    .foregroundColor(textPrimary)

                Spacer()

                Menu {
                    Button("15 min") { viewModel.startSleepTimer(minutes: 15) }
                    Button("30 min") { viewModel.startSleepTimer(minutes: 30) }
                    Button("60 min") { viewModel.startSleepTimer(minutes: 60) }
                    if viewModel.sleepRemainingSec > 0 {
                        Divider()
                        Button("Cancel") { viewModel.cancelSleepTimer() }
                    }
                } label: {
                    Label(
                        viewModel.sleepRemainingSec > 0 ? "\(viewModel.sleepRemainingSec / 60)m \(viewModel.sleepRemainingSec % 60)s" : MenuBarL10n.tr("sleep", lang),
                        systemImage: "moon.zzz.fill"
                    )
                    .font(.system(size: 10.5, weight: .semibold))
                }
            }
        }
        .padding(9)
        .background(cardBg)
        .clipShape(RoundedRectangle(cornerRadius: 12))
    }

    @ViewBuilder
    private func autoEqAndBluetoothTab(theme: MenuBarTheme, textPrimary: Color, textMuted: Color, cardBg: Color) -> some View {
        VStack(alignment: .leading, spacing: 8) {
            TextField("Search 50 AutoEQ (Sony XM5, AirPods Pro 2/3, Buds2 Pro, boAt…)", text: $local.autoEqQuery)
                .textFieldStyle(.roundedBorder)
                .font(.system(size: 11))

            HStack(spacing: 4) {
                ForEach(["All", "TWS", "Over-Ear", "IEM", "In-Ear", "Neckband"], id: \.self) { cat in
                    Button(cat) {
                        local.autoEqCategory = cat
                    }
                    .buttonStyle(.plain)
                    .font(.system(size: 10, weight: local.autoEqCategory == cat ? .bold : .regular))
                    .padding(.horizontal, 7)
                    .padding(.vertical, 3)
                    .background(local.autoEqCategory == cat ? theme.accentPrimary.opacity(0.22) : cardBg)
                    .foregroundColor(local.autoEqCategory == cat ? theme.accentPrimary : textMuted)
                    .clipShape(Capsule())
                }
            }

            let filtered = SharedPresets.autoEqCatalog.filter { p in
                let catOk = local.autoEqCategory == "All" || p.category == local.autoEqCategory
                let q = local.autoEqQuery.trimmingCharacters(in: .whitespaces).lowercased()
                let qOk = q.isEmpty || p.displayName.lowercased().contains(q)
                return catOk && qOk
            }

            ScrollView {
                LazyVStack(alignment: .leading, spacing: 4) {
                    ForEach(filtered) { prof in
                        let sel = viewModel.config.autoEqProfileId == prof.id
                        Button {
                            viewModel.config.autoEqProfileId = sel ? nil : prof.id
                        } label: {
                            HStack {
                                Text(prof.displayName)
                                    .font(.system(size: 11, weight: sel ? .bold : .regular))
                                    .foregroundColor(sel ? theme.accentPrimary : textPrimary)
                                Spacer()
                                Text(prof.category)
                                    .font(.system(size: 9.5))
                                    .foregroundColor(textMuted)
                            }
                            .padding(.horizontal, 8)
                            .padding(.vertical, 4)
                            .background(sel ? theme.accentPrimary.opacity(0.16) : cardBg)
                            .clipShape(RoundedRectangle(cornerRadius: 6))
                        }
                        .buttonStyle(.plain)
                    }
                }
            }
            .frame(height: 225)

            Toggle("Bluetooth Auto-Preset & Revert on Disconnect", isOn: $viewModel.config.bluetoothAutoPresetEnabled)
                .font(.system(size: 11))
                .foregroundColor(textPrimary)

            Button("Bind Current Preset to '\(dspEngine.activeOutputDevice)'") {
                viewModel.bindCurrentPresetToBluetooth()
            }
            .controlSize(.small)
        }
    }

    @ViewBuilder
    private func perAppAndCallsTab(theme: MenuBarTheme, textPrimary: Color, textMuted: Color, cardBg: Color) -> some View {
        VStack(alignment: .leading, spacing: 8) {
            Picker("Call Clarity", selection: $viewModel.config.callClarityMode) {
                ForEach(CallClarityMode.allCases) { m in
                    Text(m.label).tag(m)
                }
            }
            .font(.system(size: 11))

            Text("Per-App EQ Bindings (Spotify, Apple Music, Safari, Chrome, VLC, Zoom, FaceTime)")
                .font(.system(size: 10.5, weight: .bold))
                .foregroundColor(textMuted)

            ScrollView {
                VStack(spacing: 6) {
                    ForEach([
                        ("com.spotify.client", "Spotify"),
                        ("com.apple.Music", "Apple Music"),
                        ("com.apple.Safari", "Safari"),
                        ("com.google.Chrome", "Google Chrome"),
                        ("org.videolan.vlc", "VLC"),
                        ("us.zoom.xos", "Zoom"),
                        ("com.apple.FaceTime", "FaceTime")
                    ], id: \.0) { item in
                        HStack {
                            Text(item.1)
                                .font(.system(size: 11, weight: .semibold))
                                .foregroundColor(textPrimary)
                            Spacer()
                            Picker("", selection: Binding(
                                get: { viewModel.config.perAppPresetMap[item.0] ?? "__global__" },
                                set: { val in
                                    if val == "__global__" {
                                        viewModel.config.perAppPresetMap.removeValue(forKey: item.0)
                                    } else {
                                        viewModel.config.perAppPresetMap[item.0] = val
                                    }
                                }
                            )) {
                                Text("Global EQ").tag("__global__")
                                ForEach(viewModel.allPresets) { p in
                                    Text(p.name).tag(p.id)
                                }
                            }
                            .labelsHidden()
                            .frame(width: 190)
                        }
                        .padding(6)
                        .background(cardBg)
                        .clipShape(RoundedRectangle(cornerRadius: 8))
                    }
                }
            }
            .frame(height: 265)

            Toggle("15-Min Smart Idle Auto-Suspend (MacBook Battery Saver)", isOn: $viewModel.config.idleAutoSuspendEnabled)
                .font(.system(size: 10.5))
                .foregroundColor(textPrimary)
        }
    }

    @ViewBuilder
    private func communityAndShareTab(theme: MenuBarTheme, textPrimary: Color, textMuted: Color, cardBg: Color) -> some View {
        VStack(alignment: .leading, spacing: 8) {
            HStack {
                TextField("Custom Preset Name", text: $local.customPresetDraft)
                    .textFieldStyle(.roundedBorder)
                    .font(.system(size: 11))
                Button("Save") {
                    viewModel.saveCustomPreset(name: local.customPresetDraft)
                    local.customPresetDraft = ""
                }
                .controlSize(.small)
            }

            if !viewModel.config.customPresets.isEmpty {
                ForEach(viewModel.config.customPresets.prefix(3)) { cp in
                    HStack {
                        Text(cp.name)
                            .font(.system(size: 11, weight: .semibold))
                            .foregroundColor(textPrimary)
                        Spacer()
                        Button("Update") {
                            viewModel.updateCustomPreset(id: cp.id, newName: local.customPresetDraft.isEmpty ? cp.name : local.customPresetDraft)
                        }
                        .controlSize(.mini)
                        Button("Delete") {
                            viewModel.deleteCustomPreset(id: cp.id)
                        }
                        .controlSize(.mini)
                    }
                    .padding(5)
                    .background(cardBg)
                    .clipShape(RoundedRectangle(cornerRadius: 6))
                }
            }

            Text("Community Presets Hub")
                .font(.system(size: 10.5, weight: .bold))
                .foregroundColor(textMuted)

            ScrollView {
                VStack(spacing: 5) {
                    ForEach(viewModel.communityItems) { item in
                        HStack {
                            VStack(alignment: .leading, spacing: 1) {
                                Text(item.name)
                                    .font(.system(size: 11, weight: .bold))
                                    .foregroundColor(textPrimary)
                                Text(item.author)
                                    .font(.system(size: 9.5))
                                    .foregroundColor(theme.accentPrimary)
                            }
                            Spacer()
                            Button("Apply") {
                                viewModel.applyCommunityItem(item)
                            }
                            .controlSize(.mini)
                        }
                        .padding(6)
                        .background(cardBg)
                        .clipShape(RoundedRectangle(cornerRadius: 7))
                    }
                }
            }
            .frame(height: 155)

            HStack {
                Button("Share .eqpro") { viewModel.exportEqProPreset() }
                    .controlSize(.small)
                Button("Import .eqpro/JSON") { viewModel.importJsonPresetBackup() }
                    .controlSize(.small)
                Button("Backup JSON") { viewModel.exportJsonPresetBackup() }
                    .controlSize(.small)
            }
        }
    }

    @ViewBuilder
    private func onboardingCard(theme: MenuBarTheme, textPrimary: Color, textMuted: Color, cardBg: Color) -> some View {
        VStack(alignment: .leading, spacing: 10) {
            Text("STEP \(local.onboardingStep + 1) OF 3 • EQUILISER PRO v1.0.5")
                .font(.system(size: 10, weight: .heavy))
                .foregroundColor(theme.accentPrimary)
            if local.onboardingStep == 0 {
                Text("Welcome to Equiliser Pro v1.0.5")
                    .font(.system(size: 14, weight: .bold))
                    .foregroundColor(textPrimary)
                Text("10-band spline EQ with 650ms click-free ramps, 4.0-second Smart Auto stability, 50 AutoEq headphone profiles and True-Peak Volume Guard.")
                    .font(.system(size: 11))
                    .foregroundColor(textMuted)
            } else if local.onboardingStep == 1 {
                Text("Try Live Presets Instantly")
                    .font(.system(size: 14, weight: .bold))
                    .foregroundColor(textPrimary)
                HStack {
                    Button("Flat") { viewModel.selectPreset(id: "studio_flat") }
                    Button("Bollywood") { viewModel.selectPreset(id: "bollywood_hindi_vocals") }
                    Button("808 Bass") { viewModel.selectPreset(id: "sub_bass_cannon_808") }
                }
            } else {
                Text("Menu Bar Persistence & Smart Battery Saver")
                    .font(.system(size: 14, weight: .bold))
                    .foregroundColor(textPrimary)
                Toggle("15-Min Idle Auto-Suspend", isOn: $viewModel.config.idleAutoSuspendEnabled)
                    .foregroundColor(textPrimary)
                Toggle("Bluetooth Auto-Preset", isOn: $viewModel.config.bluetoothAutoPresetEnabled)
                    .foregroundColor(textPrimary)
            }
            HStack {
                if local.onboardingStep > 0 {
                    Button("Back") { local.onboardingStep -= 1 }
                }
                Spacer()
                if local.onboardingStep < 2 {
                    Button("Next") { local.onboardingStep += 1 }
                        .buttonStyle(.borderedProminent)
                } else {
                    Button("Start Equiliser Pro") { viewModel.completeOnboarding() }
                        .buttonStyle(.borderedProminent)
                }
            }
        }
        .padding(12)
        .background(cardBg)
        .clipShape(RoundedRectangle(cornerRadius: 12))
    }

    @ViewBuilder
    private func whatsNewCard(theme: MenuBarTheme, lang: MenuBarLanguage, textPrimary: Color, textMuted: Color, cardBg: Color) -> some View {
        VStack(alignment: .leading, spacing: 8) {
            Text(MenuBarL10n.tr("whats_new", lang))
                .font(.system(size: 13.5, weight: .heavy))
                .foregroundColor(textPrimary)
            Text("• Menu Bar DSP persistence + 15-min silence battery auto-suspend\n• 650ms click-free EQ ramps & 4.0-second Smart Auto stability\n• -0.5 dBFS true-peak Volume Guard with 5ms attack / 120ms release\n• 50 AutoEq headphone profiles + Bluetooth Auto-Preset\n• Per-App EQ, Auto Call Clarity, Karaoke, Sleep Timer & .eqpro share\n• Hindi / English UI and draggable rotary master controls")
                .font(.system(size: 10.5))
                .foregroundColor(textMuted)
            HStack {
                Spacer()
                Button("Got It") { viewModel.showWhatsNewV3 = false }
                    .buttonStyle(.borderedProminent)
                    .controlSize(.small)
            }
        }
        .padding(12)
        .background(cardBg)
        .clipShape(RoundedRectangle(cornerRadius: 12))
    }

    @ViewBuilder
    private func footerRow(theme: MenuBarTheme, lang: MenuBarLanguage, textPrimary: Color, textMuted: Color) -> some View {
        VStack(spacing: 4) {
            if let banner = viewModel.statusBanner {
                Text(banner)
                    .font(.system(size: 9.5, weight: .medium))
                    .foregroundColor(theme.accentSecondary)
                    .lineLimit(1)
            }
            HStack {
                Toggle(
                    MenuBarL10n.tr("launch_login", lang),
                    isOn: Binding(
                        get: { viewModel.launchAtLogin },
                        set: { viewModel.toggleLaunchAtLogin($0) }
                    )
                )
                .toggleStyle(.switch)
                .controlSize(.mini)
                .font(.system(size: 10.5))
                .foregroundColor(textMuted)

                Spacer()

                Button("What's New • \(MenuBarDspConstants.versionDisplay)") {
                    viewModel.showWhatsNewV3.toggle()
                }
                .buttonStyle(.borderless)
                .font(.system(size: 10, weight: .semibold))

                Button(MenuBarL10n.tr("quit", lang)) {
                    NSApplication.shared.terminate(nil)
                }
                .buttonStyle(.bordered)
                .controlSize(.small)
                .foregroundColor(.red)
            }
        }
    }
}

private struct MenuBarVerticalFader: View {
    @Binding var value: Double
    let accent: Color

    var body: some View {
        GeometryReader { geo in
            let height = geo.size.height
            let normalized = (value - MenuBarDspConstants.minGainDb) / (MenuBarDspConstants.maxGainDb - MenuBarDspConstants.minGainDb)
            let thumbY = (1.0 - max(0.0, min(1.0, normalized))) * (height - 12) + 6

            ZStack {
                Capsule()
                    .fill(Color.gray.opacity(0.28))
                    .frame(width: 4)

                Capsule()
                    .fill(accent)
                    .frame(width: 4, height: abs(thumbY - height / 2))
                    .position(x: geo.size.width / 2, y: (thumbY + height / 2) / 2)

                Circle()
                    .fill(accent)
                    .frame(width: 12, height: 12)
                    .shadow(color: accent.opacity(0.5), radius: 3)
                    .position(x: geo.size.width / 2, y: thumbY)
            }
            .animation(.spring(response: 0.22, dampingFraction: 0.82), value: value)
            .contentShape(Rectangle())
            .gesture(
                DragGesture(minimumDistance: 0)
                    .onChanged { drag in
                        let frac = 1.0 - max(0.0, min(1.0, (drag.location.y - 6) / max(1, height - 12)))
                        let db = MenuBarDspConstants.minGainDb + frac * (MenuBarDspConstants.maxGainDb - MenuBarDspConstants.minGainDb)
                        value = (db * 10).rounded() / 10.0
                    }
            )
        }
    }
}
