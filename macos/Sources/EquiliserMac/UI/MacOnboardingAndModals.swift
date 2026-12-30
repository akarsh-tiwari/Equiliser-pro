import AppKit
import EquiliserCore
import SwiftUI

@MainActor
private final class OnboardingWizardState: ObservableObject {
    @Published var step: Int = 0
}

/// 3-Step Interactive First-Install Onboarding Modal with live 60/120Hz Spline EQ auditioning,
/// instant Hindi / English switcher, and 1-click System Audio Tap & Menu Bar setup.
public struct MacInteractiveOnboardingSheet: View {
    @ObservedObject public var store: EquiliserStore
    public let tokens: MacThemeTokens
    @StateObject private var wizard = OnboardingWizardState()

    public init(store: EquiliserStore, tokens: MacThemeTokens) {
        self.store = store
        self.tokens = tokens
    }

    public var body: some View {
        VStack(alignment: .leading, spacing: 16) {
            HStack {
                HStack(spacing: 8) {
                    ForEach(0..<3, id: \.self) { idx in
                        Capsule()
                            .fill(idx <= wizard.step ? tokens.accentPrimary : tokens.borderSubtle)
                            .frame(width: idx == wizard.step ? 38 : 18, height: 6)
                            .animation(.spring(response: 0.28, dampingFraction: 0.80), value: wizard.step)
                    }
                }
                Spacer()

                // Instant English / Hindi Switcher
                HStack(spacing: 4) {
                    ForEach(AppLanguage.allCases) { lang in
                        let sel = store.config.appLanguage == lang
                        Button {
                            store.setAppLanguage(lang)
                        } label: {
                            Text(lang.shortBadge)
                                .font(.system(size: 11, weight: .bold))
                                .padding(.horizontal, 9)
                                .padding(.vertical, 4)
                                .background(Capsule().fill(sel ? tokens.accentPrimary.opacity(0.24) : tokens.elevatedSurface))
                                .foregroundStyle(sel ? tokens.accentPrimary : tokens.textSecondary)
                        }
                        .buttonStyle(.plain)
                    }
                }

                Button(store.tr("ob_skip")) {
                    store.finishInteractiveOnboarding()
                }
                .buttonStyle(.plain)
                .font(.system(size: 11.5, weight: .semibold))
                .foregroundStyle(.secondary)
            }

            Group {
                if wizard.step == 0 {
                    step1Content
                        .transition(.asymmetric(insertion: .move(edge: .trailing).combined(with: .opacity), removal: .opacity))
                } else if wizard.step == 1 {
                    step2InteractiveSoundTest
                        .transition(.asymmetric(insertion: .move(edge: .trailing).combined(with: .opacity), removal: .opacity))
                } else {
                    step3AutomationAndPermissions
                        .transition(.asymmetric(insertion: .move(edge: .trailing).combined(with: .opacity), removal: .opacity))
                }
            }
            .frame(minHeight: 280)

            Divider()

            HStack {
                if wizard.step > 0 {
                    Button(store.tr("ob_back")) {
                        withAnimation(.spring(response: 0.30, dampingFraction: 0.84)) {
                            wizard.step -= 1
                        }
                    }
                }

                Spacer()

                if wizard.step < 2 {
                    Button {
                        withAnimation(.spring(response: 0.30, dampingFraction: 0.84)) {
                            wizard.step += 1
                        }
                    } label: {
                        Label(store.tr("ob_next"), systemImage: "arrow.right")
                            .font(.system(size: 12.5, weight: .bold))
                            .padding(.horizontal, 12)
                    }
                    .buttonStyle(.borderedProminent)
                    .tint(tokens.accentPrimary)
                } else {
                    Button {
                        store.finishInteractiveOnboarding()
                    } label: {
                        Label(store.tr("ob_finish"), systemImage: "checkmark.seal.fill")
                            .font(.system(size: 12.5, weight: .bold))
                            .padding(.horizontal, 14)
                    }
                    .buttonStyle(.borderedProminent)
                    .tint(tokens.accentSecondary)
                    .keyboardShortcut(.defaultAction)
                }
            }
        }
        .padding(22)
        .frame(width: 640)
    }

    private var step1Content: some View {
        VStack(alignment: .leading, spacing: 12) {
            Text(store.tr("ob_step1_badge"))
                .font(.system(size: 10.5, weight: .heavy, design: .rounded))
                .foregroundStyle(tokens.accentPrimary)
            Text(store.tr("ob_step1_title"))
                .font(.system(size: 20, weight: .heavy, design: .rounded))
            Text(store.tr("ob_step1_desc"))
                .font(.system(size: 12.5))
                .foregroundStyle(.secondary)
                .fixedSize(horizontal: false, vertical: true)

            LazyVGrid(columns: [GridItem(.flexible()), GridItem(.flexible())], spacing: 10) {
                onboardingFeatureTile(icon: "waveform.path.ecg", title: "64-Bit vDSP + 650ms Ramps", subtitle: "Click-free sample-accurate biquad transitions across 26 studio, genre and speaker presets.")
                onboardingFeatureTile(icon: "headphones", title: "825+ AutoEq Headphone Profiles", subtitle: "Sony XM5/XM4, AirPods Pro 2/3, Buds2 Pro, Momentum 4, boAt & Bluetooth Auto-Preset.")
                onboardingFeatureTile(icon: "phone.wave.2.fill", title: "Per-App EQ & Auto Call Clarity", subtitle: "Bind presets to Spotify/Safari/VLC & auto-boost 1–4 kHz speech in Zoom & FaceTime.")
                onboardingFeatureTile(icon: "music.mic", title: "Karaoke, Sleep Timer & .eqpro", subtitle: "300 Hz–3.5 kHz Vocal Remover, 15s fade-out Sleep Timer & cross-platform .eqpro share.")
            }
            .padding(.top, 4)
        }
    }

    private var step2InteractiveSoundTest: some View {
        VStack(alignment: .leading, spacing: 12) {
            Text(store.tr("ob_step2_badge"))
                .font(.system(size: 10.5, weight: .heavy, design: .rounded))
                .foregroundStyle(tokens.accentSecondary)
            Text(store.tr("ob_step2_title"))
                .font(.system(size: 19, weight: .heavy, design: .rounded))
            Text(store.tr("ob_step2_desc"))
                .font(.system(size: 12))
                .foregroundStyle(.secondary)

            HStack(spacing: 8) {
                ForEach([
                    ("studio_flat", "Flat 0 dB", "equal.circle"),
                    ("sub_bass_cannon_808", "808 Sub-Bass", "speaker.wave.3.fill"),
                    ("bollywood_hindi_vocals", "Bollywood", "music.quarternote.3"),
                    ("rock_metal_clarity", "Rock Crunch", "guitars.fill")
                ], id: \.0) { item in
                    let isSel = store.config.activePresetId == item.0
                    Button {
                        store.auditionPresetInOnboarding(item.0)
                    } label: {
                        HStack(spacing: 6) {
                            Image(systemName: item.2)
                            Text(item.1)
                                .font(.system(size: 11.5, weight: isSel ? .bold : .medium))
                        }
                        .frame(maxWidth: .infinity)
                        .padding(.vertical, 8)
                        .background(
                            RoundedRectangle(cornerRadius: 10, style: .continuous)
                                .fill(isSel ? tokens.accentPrimary.opacity(0.22) : tokens.elevatedSurface)
                                .overlay(
                                    RoundedRectangle(cornerRadius: 10, style: .continuous)
                                        .strokeBorder(isSel ? tokens.accentPrimary : tokens.borderSubtle, lineWidth: 1)
                                )
                        )
                    }
                    .buttonStyle(.plain)
                }
            }

            MacFrequencyResponseGraphView(
                bands: store.displayBands,
                bassBoostPercent: store.config.bassBoostPercent,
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

            HStack {
                Button {
                    store.toggleOnboardingTestSample()
                } label: {
                    Label(
                        store.isPlayingOnboardingSample ? store.tr("ob_stop_sample") : store.tr("ob_play_sample"),
                        systemImage: store.isPlayingOnboardingSample ? "stop.circle.fill" : "play.circle.fill"
                    )
                    .font(.system(size: 12, weight: .bold))
                }
                .buttonStyle(.borderedProminent)
                .tint(store.isPlayingOnboardingSample ? .orange : tokens.accentPrimary)

                Spacer()
                Text("Equiliser Pro • \(DspConstants.aboutVersionDisplay)")
                    .font(.system(size: 11, weight: .semibold, design: .monospaced))
                    .foregroundStyle(.secondary)
            }
        }
    }

    private var step3AutomationAndPermissions: some View {
        VStack(alignment: .leading, spacing: 12) {
            Text(store.tr("ob_step3_badge"))
                .font(.system(size: 10.5, weight: .heavy, design: .rounded))
                .foregroundStyle(tokens.accentPrimary)
            Text(store.tr("ob_step3_title"))
                .font(.system(size: 19, weight: .heavy, design: .rounded))
            Text(store.tr("ob_step3_desc"))
                .font(.system(size: 12))
                .foregroundStyle(.secondary)
                .fixedSize(horizontal: false, vertical: true)

            VStack(alignment: .leading, spacing: 10) {
                HStack {
                    VStack(alignment: .leading, spacing: 2) {
                        Text("Driverless CoreAudio Process Tap (macOS 14.2+)")
                            .font(.system(size: 12.5, weight: .bold))
                        Text("Zero microphone permission • Zero virtual driver • System Audio Recording Only")
                            .font(.system(size: 11))
                            .foregroundStyle(.secondary)
                    }
                    Spacer()
                    Button("Open Privacy Settings") {
                        store.openSystemAudioCapturePrivacySettings()
                    }
                    .controlSize(.small)

                    if #available(macOS 14.2, *) {
                        Button(store.isSystemLoopbackActive ? "Active ✓" : "Enable Tap") {
                            if !store.isSystemLoopbackActive {
                                store.toggleSystemLoopback()
                            }
                        }
                        .buttonStyle(.borderedProminent)
                        .controlSize(.small)
                        .tint(store.isSystemLoopbackActive ? tokens.accentSecondary : tokens.accentPrimary)
                    }
                }
                .padding(10)
                .background(RoundedRectangle(cornerRadius: 10).fill(tokens.elevatedSurface))

                Toggle(store.tr("keep_in_menubar"), isOn: Binding(
                    get: { store.config.permanentBackgroundMode },
                    set: { store.setKeepAliveInMenuBar($0) }
                ))
                .font(.system(size: 12, weight: .semibold))

                Toggle(store.tr("idle_suspend_title"), isOn: Binding(
                    get: { store.config.idleAutoSuspendEnabled },
                    set: { store.setIdleAutoSuspendEnabled($0) }
                ))
                .font(.system(size: 12, weight: .semibold))

                Toggle(store.tr("bt_auto_toggle"), isOn: Binding(
                    get: { store.config.bluetoothAutoPresetEnabled },
                    set: { store.setBluetoothAutoPresetEnabled($0) }
                ))
                .font(.system(size: 12, weight: .semibold))

                Toggle(store.tr("launch_at_login"), isOn: Binding(
                    get: { store.config.launchAtLogin },
                    set: { store.setLaunchAtLogin($0) }
                ))
                .font(.system(size: 12))
            }
        }
    }

    private func onboardingFeatureTile(icon: String, title: String, subtitle: String) -> some View {
        HStack(alignment: .top, spacing: 10) {
            Image(systemName: icon)
                .font(.system(size: 16, weight: .bold))
                .foregroundStyle(tokens.accentPrimary)
                .frame(width: 26, height: 26)
            VStack(alignment: .leading, spacing: 2) {
                Text(title)
                    .font(.system(size: 12, weight: .bold))
                Text(subtitle)
                    .font(.system(size: 10.5))
                    .foregroundStyle(.secondary)
                    .fixedSize(horizontal: false, vertical: true)
            }
        }
        .padding(10)
        .frame(maxWidth: .infinity, alignment: .leading)
        .background(
            RoundedRectangle(cornerRadius: 12, style: .continuous)
                .fill(tokens.elevatedSurface)
        )
    }
}

/// One-time "What's New in Equiliser Pro v1.1.5" modal shown on update (and accessible anytime from About).
public struct MacWhatsNewVersion3Sheet: View {
    @ObservedObject public var store: EquiliserStore
    public let tokens: MacThemeTokens

    public init(store: EquiliserStore, tokens: MacThemeTokens) {
        self.store = store
        self.tokens = tokens
    }

    public var body: some View {
        VStack(alignment: .leading, spacing: 14) {
            HStack {
                VStack(alignment: .leading, spacing: 4) {
                    Text(store.tr("wn_badge"))
                        .font(.system(size: 10.5, weight: .heavy, design: .rounded))
                        .padding(.horizontal, 8)
                        .padding(.vertical, 3)
                        .background(Capsule().fill(tokens.accentPrimary.opacity(0.20)))
                        .foregroundStyle(tokens.accentPrimary)
                    Text(store.tr("wn_title"))
                        .font(.system(size: 19, weight: .heavy, design: .rounded))
                    Text(store.tr("wn_subtitle"))
                        .font(.system(size: 12))
                        .foregroundStyle(.secondary)
                        .fixedSize(horizontal: false, vertical: true)
                }
                Spacer()
                Button {
                    store.dismissWhatsNewModal()
                } label: {
                    Image(systemName: "xmark.circle.fill")
                        .font(.system(size: 19))
                        .foregroundStyle(.secondary)
                }
                .buttonStyle(.plain)
            }

            ScrollView {
                VStack(alignment: .leading, spacing: 10) {
                    whatsNewRow(icon: "menubar.rectangle", title: store.tr("wn_1_title"), desc: store.tr("wn_1_desc"))
                    whatsNewRow(icon: "sparkles", title: store.tr("wn_2_title"), desc: store.tr("wn_2_desc"))
                    whatsNewRow(icon: "headphones", title: store.tr("wn_3_title"), desc: store.tr("wn_3_desc"))
                    whatsNewRow(icon: "phone.wave.2.fill", title: store.tr("wn_4_title"), desc: store.tr("wn_4_desc"))
                    whatsNewRow(icon: "music.mic", title: store.tr("wn_5_title"), desc: store.tr("wn_5_desc"))
                    whatsNewRow(icon: "character.bubble.fill", title: store.tr("wn_6_title"), desc: store.tr("wn_6_desc"))
                }
            }
            .frame(maxHeight: 330)

            Divider()

            HStack {
                Text("Equiliser Pro • \(DspConstants.aboutVersionDisplay)")
                    .font(.system(size: 11, weight: .bold, design: .monospaced))
                    .foregroundStyle(.secondary)
                Spacer()
                Button {
                    store.dismissWhatsNewModal()
                } label: {
                    Label(store.tr("wn_cta"), systemImage: "checkmark.circle.fill")
                        .font(.system(size: 12.5, weight: .bold))
                        .padding(.horizontal, 12)
                }
                .buttonStyle(.borderedProminent)
                .tint(tokens.accentPrimary)
                .keyboardShortcut(.defaultAction)
            }
        }
        .padding(22)
        .frame(width: 620)
    }

    private func whatsNewRow(icon: String, title: String, desc: String) -> some View {
        HStack(alignment: .top, spacing: 12) {
            Image(systemName: icon)
                .font(.system(size: 15, weight: .bold))
                .foregroundStyle(tokens.accentSecondary)
                .frame(width: 28, height: 28)
                .background(Circle().fill(tokens.accentSecondary.opacity(0.16)))
            VStack(alignment: .leading, spacing: 2) {
                Text(title)
                    .font(.system(size: 12.5, weight: .bold))
                Text(desc)
                    .font(.system(size: 11.5))
                    .foregroundStyle(.secondary)
                    .fixedSize(horizontal: false, vertical: true)
            }
        }
        .padding(10)
        .frame(maxWidth: .infinity, alignment: .leading)
        .background(RoundedRectangle(cornerRadius: 12, style: .continuous).fill(tokens.elevatedSurface))
    }
}

/// Non-intrusive rating & feedback banner displayed after 3 days & 5+ sessions.
public struct MacDelayedRatingBannerView: View {
    @ObservedObject public var store: EquiliserStore
    public let tokens: MacThemeTokens

    public init(store: EquiliserStore, tokens: MacThemeTokens) {
        self.store = store
        self.tokens = tokens
    }

    public var body: some View {
        HStack(spacing: 12) {
            Image(systemName: "star.bubble.fill")
                .font(.system(size: 20))
                .foregroundStyle(tokens.accentSecondary)
            VStack(alignment: .leading, spacing: 2) {
                Text(store.tr("rate_title"))
                    .font(.system(size: 12.5, weight: .bold))
                    .foregroundStyle(tokens.textPrimary)
                Text(store.tr("rate_body"))
                    .font(.system(size: 11))
                    .foregroundStyle(tokens.textSecondary)
            }
            Spacer()
            Button(store.tr("rate_now")) {
                store.submitPositiveRatingOrFeedback()
            }
            .buttonStyle(.borderedProminent)
            .controlSize(.small)
            .tint(tokens.accentSecondary)

            Button(store.tr("rate_later")) {
                store.snoozeRatingBanner()
            }
            .controlSize(.small)

            Button(store.tr("rate_never")) {
                store.dismissRatingBannerPermanently()
            }
            .buttonStyle(.plain)
            .font(.system(size: 11))
            .foregroundStyle(tokens.textSecondary)
        }
        .padding(12)
        .background(
            RoundedRectangle(cornerRadius: 14, style: .continuous)
                .fill(tokens.accentSecondary.opacity(0.14))
                .overlay(
                    RoundedRectangle(cornerRadius: 14, style: .continuous)
                        .strokeBorder(tokens.accentSecondary.opacity(0.45), lineWidth: 1)
                )
        )
    }
}
