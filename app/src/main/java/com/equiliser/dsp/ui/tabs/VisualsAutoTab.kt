package com.equiliser.dsp.ui.tabs

import android.content.Context
import android.view.View
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.defaultMinSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Button
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.layout.boundsInRoot
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.equiliser.dsp.model.DspConstants
import com.equiliser.dsp.ui.components.BackgroundThemeCard
import com.equiliser.dsp.ui.components.DynamicsAndSpatialSection
import com.equiliser.dsp.ui.components.EdgeLightingCard
import com.equiliser.dsp.ui.components.LiveVisualizerCard
import com.equiliser.dsp.ui.components.SpotlightTarget
import com.equiliser.dsp.ui.theme.AccentAmber
import com.equiliser.dsp.ui.theme.AccentEmerald
import com.equiliser.dsp.ui.theme.LocalEquiliserTokens
import com.equiliser.dsp.viewmodel.EquiliserUiState
import com.equiliser.dsp.viewmodel.EquiliserViewModel
import java.util.Locale

import androidx.compose.runtime.getValue
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.equiliser.dsp.audio.power.EarHealthRiskLevel
import com.equiliser.dsp.ui.theme.AccentCoralRed

@Composable
fun VisualsAutoTab(
    state: EquiliserUiState,
    context: Context,
    viewModel: EquiliserViewModel,
    view: View,
    onRequestRecordAudioRationale: () -> Unit,
    onRequestOverlayRationale: () -> Unit,
    onOpenEdgeCustomizerSheet: () -> Unit,
    onOpenSleepTimerSheet: () -> Unit,
    onOpenAutoEqSheet: () -> Unit,
    onOpenWhatsNew: () -> Unit,
    onLaunchInAppReview: () -> Unit,
    onReplayOnboarding: () -> Unit,
    onRequestPhoneStatePermission: () -> Unit,
    onRequestBatteryWhitelistRationale: () -> Unit = {},
    onOpenOemBatteryGuide: () -> Unit,
    onOpenBluetoothRules: () -> Unit,
    onOpenPerAppRules: () -> Unit,
    onCheckForUpdates: () -> Unit = {},
    onOpenDiagnosticSheet: () -> Unit = {},
    onOpenPowerModesSheet: () -> Unit = {},
    onOpenCarModeSheet: () -> Unit = {},
    onOpenEcosystemSyncSheet: () -> Unit = {},
    onRegisterSpotlightTarget: (SpotlightTarget, Rect) -> Unit = { _, _ -> },
    isSimpleMode: Boolean = false,
    onSwitchToProMode: () -> Unit = {},
    modifier: Modifier = Modifier
) {
    val tokens = LocalEquiliserTokens.current
    val earHealth by viewModel.earHealthState.collectAsStateWithLifecycle()
    val notifyOnNewUpdates by viewModel.notifyOnNewUpdates.collectAsStateWithLifecycle()

    Column(
        modifier = modifier
            .fillMaxWidth()
            .testTag("tab_visuals_auto_root"),
        verticalArrangement = Arrangement.spacedBy(12.dp)
    ) {
        // 1. Live FFT Visualizer
        LiveVisualizerCard(
            frameFlow = viewModel.visualizerFrame,
            enabled = state.config.dspEnabled && state.config.visualizerEnabled,
            style = state.config.visualizerStyle,
            palette = state.config.visualizerPalette,
            sensitivity = state.config.visualizerSensitivity,
            smoothing = state.config.visualizerSmoothing,
            hasRecordAudioPermission = state.permissions.hasRecordAudio,
            syntheticFallback = state.config.visualizerSyntheticFallback,
            onSyntheticFallbackChange = { viewModel.setVisualizerSyntheticFallback(it) },
            onToggleEnabled = { enabled ->
                if (enabled && !state.permissions.hasRecordAudio) {
                    onRequestRecordAudioRationale()
                }
                viewModel.setVisualizerEnabled(enabled)
            },
            onSelectStyle = { viewModel.setVisualizerStyle(it) },
            onSelectPalette = { viewModel.setVisualizerPalette(it) },
            onSensitivityChange = { viewModel.setVisualizerSensitivity(it) },
            onSmoothingChange = { viewModel.setVisualizerSmoothing(it) },
            onRequestAudioPermission = onRequestRecordAudioRationale,
            onUiTap = { viewModel.playUiTap(it) },
            modifier = Modifier.onGloballyPositioned { coords ->
                onRegisterSpotlightTarget(SpotlightTarget.VISUALS_EDGE_GLOW, coords.boundsInRoot())
            }
        )

        // 2. Reactive Edge Lighting
        EdgeLightingCard(
            enabled = state.config.edgeLightingEnabled,
            overlayOverOtherApps = state.config.edgeOverlayOverOtherApps,
            canDrawOverlays = state.permissions.canDrawOverlays,
            triggerMode = state.config.edgeTriggerMode,
            thicknessDp = state.config.edgeThicknessDp,
            glowBlurDp = state.config.edgeGlowBlurDp,
            opacity = state.config.edgeOpacity,
            speed = state.config.edgeSpeed,
            colorTheme = state.config.edgeColorTheme,
            customColorArgb = state.config.edgeCustomColorArgb,
            onToggleEnabled = { enabled ->
                if (enabled && !state.permissions.hasRecordAudio) {
                    onRequestRecordAudioRationale()
                }
                viewModel.setEdgeLightingEnabled(context, enabled)
            },
            onToggleOverlayOverOtherApps = { enabled ->
                if (enabled && !state.permissions.canDrawOverlays) {
                    onRequestOverlayRationale()
                } else {
                    if (enabled && !state.permissions.hasRecordAudio) {
                        onRequestRecordAudioRationale()
                    }
                    viewModel.setEdgeOverlayOverOtherApps(context, enabled)
                }
            },
            onRequestOverlayPermission = onRequestOverlayRationale,
            onTriggerModeChange = { viewModel.setEdgeTriggerMode(it) },
            onThicknessChange = { viewModel.setEdgeThicknessDp(it) },
            onGlowBlurChange = { viewModel.setEdgeGlowBlurDp(it) },
            onOpacityChange = { viewModel.setEdgeOpacity(it) },
            onSpeedChange = { viewModel.setEdgeSpeed(it) },
            onColorThemeChange = { viewModel.setEdgeColorTheme(it) },
            onCustomColorChange = { viewModel.setEdgeCustomColorArgb(it) },
            onOpenFullCustomizer = onOpenEdgeCustomizerSheet,
            isAudioActuallyPlaying = state.isAudioActuallyPlaying,
            onUiTap = { viewModel.playUiTap(it) }
        )

        if (isSimpleMode) {
            // Simple Mode 3: Sleep Timer + Daily Power Modes only (clutter-free)
            Surface(
                modifier = Modifier
                    .fillMaxWidth()
                    .testTag("simple_visuals_utilities_card"),
                shape = RoundedCornerShape(18.dp),
                color = tokens.cardSurface,
                border = BorderStroke(1.dp, tokens.borderSubtle)
            ) {
                Column(
                    modifier = Modifier.padding(14.dp),
                    verticalArrangement = Arrangement.spacedBy(10.dp)
                ) {
                    Text(
                        text = "SLEEP TIMER & DAILY POWER MODES",
                        style = MaterialTheme.typography.labelSmall,
                        fontWeight = FontWeight.Bold,
                        color = tokens.accentPrimary
                    )
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        Button(
                            onClick = {
                                viewModel.playUiTap(view)
                                onOpenSleepTimerSheet()
                            },
                            modifier = Modifier
                                .weight(1f)
                                .defaultMinSize(minHeight = 48.dp)
                                .testTag("simple_sleep_timer_btn")
                        ) {
                            Text(
                                if (state.sleepTimerState.isActive) {
                                    "Sleep: ${state.sleepTimerState.formattedRemaining()}"
                                } else {
                                    "Sleep Timer"
                                }
                            )
                        }
                        OutlinedButton(
                            onClick = {
                                viewModel.playUiTap(view)
                                onOpenPowerModesSheet()
                            },
                            modifier = Modifier
                                .weight(1f)
                                .defaultMinSize(minHeight = 48.dp)
                                .testTag("simple_power_modes_btn")
                        ) {
                            Text("Power Modes")
                        }
                    }
                    OutlinedButton(
                        onClick = {
                            viewModel.playUiTap(view)
                            onSwitchToProMode()
                        },
                        modifier = Modifier
                            .fillMaxWidth()
                            .defaultMinSize(minHeight = 48.dp)
                            .testTag("visuals_switch_to_pro_btn")
                    ) {
                        Text(
                            "Switch to Pro Mode (Diagnostics, LAN Studio, Sync)",
                            style = MaterialTheme.typography.labelSmall
                        )
                    }
                }
            }
            return@Column
        }

        // 3. Diagnostic Tester + Gaming / Car / Ambient Quick Modes + Ear Health
        Surface(
            modifier = Modifier
                .fillMaxWidth()
                .testTag("diagnostic_modes_ear_health_card"),
            shape = RoundedCornerShape(18.dp),
            color = tokens.cardSurface,
            border = BorderStroke(1.dp, tokens.borderSubtle)
        ) {
            Column(
                modifier = Modifier.padding(14.dp),
                verticalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                Text(
                    text = "DIAGNOSTIC TESTER • SCENE MODES • EAR HEALTH",
                    style = MaterialTheme.typography.labelSmall,
                    fontWeight = FontWeight.Bold,
                    color = tokens.accentPrimary
                )

                // Diagnostic Sweep / L-R Balance Test
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    Button(
                        onClick = {
                            viewModel.playUiTap(view)
                            onOpenDiagnosticSheet()
                        },
                        modifier = Modifier
                            .weight(1f)
                            .defaultMinSize(minHeight = 48.dp)
                            .testTag("diagnostic_test_tone_btn")
                    ) {
                        Text("Diagnostic Sweep")
                    }
                    OutlinedButton(
                        onClick = {
                            viewModel.playUiTap(view)
                            onOpenSleepTimerSheet()
                        },
                        modifier = Modifier
                            .weight(1f)
                            .defaultMinSize(minHeight = 48.dp)
                            .testTag("open_sleep_timer_btn")
                    ) {
                        Text(
                            if (state.sleepTimerState.isActive) {
                                "Sleep: ${state.sleepTimerState.formattedRemaining()}"
                            } else {
                                "Sleep Timer"
                            }
                        )
                    }
                }

                // Gaming FPS / Car Driving HUD / Ambient Focus & Power Modes
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    OutlinedButton(
                        onClick = {
                            viewModel.playUiTap(view)
                            onOpenPowerModesSheet()
                        },
                        modifier = Modifier
                            .weight(1f)
                            .defaultMinSize(minHeight = 48.dp)
                            .testTag("quick_mode_gaming_btn")
                    ) {
                        Text(if (state.config.gamingFpsMode.enabled) "FPS ON" else "FPS / Pill")
                    }
                    OutlinedButton(
                        onClick = {
                            viewModel.playUiTap(view)
                            onOpenCarModeSheet()
                        },
                        modifier = Modifier
                            .weight(1f)
                            .defaultMinSize(minHeight = 48.dp)
                            .testTag("quick_mode_car_btn")
                    ) {
                        Text(if (state.config.carMode.enabled) "Car ON" else "Car HUD")
                    }
                    OutlinedButton(
                        onClick = {
                            viewModel.playUiTap(view)
                            onOpenPowerModesSheet()
                        },
                        modifier = Modifier
                            .weight(1f)
                            .defaultMinSize(minHeight = 48.dp)
                            .testTag("quick_mode_ambient_btn")
                    ) {
                        Text(if (state.config.ambientMixer.enabled) "Ambient ON" else "Ambient")
                    }
                }

                // Cross-Platform Ecosystem & Sync (LAN Remote • Watch Party • Encrypted Cloud)
                Button(
                    onClick = {
                        viewModel.playUiTap(view)
                        onOpenEcosystemSyncSheet()
                    },
                    modifier = Modifier
                        .fillMaxWidth()
                        .defaultMinSize(minHeight = 48.dp)
                        .testTag("open_ecosystem_sync_btn")
                ) {
                    Text("LAN Remote • Watch Party • Encrypted Cloud Sync")
                }

                // Ear Health & Safe Volume Guard Summary (WHO/NIOSH Daily Dose)
                val healthColor = when (earHealth.riskLevel) {
                    EarHealthRiskLevel.SAFE -> AccentEmerald
                    EarHealthRiskLevel.MODERATE -> AccentAmber
                    EarHealthRiskLevel.HIGH_FATIGUE, EarHealthRiskLevel.CRITICAL -> AccentCoralRed
                }
                Surface(
                    onClick = {
                        viewModel.playUiTap(view)
                        onOpenPowerModesSheet()
                    },
                    shape = RoundedCornerShape(12.dp),
                    color = healthColor.copy(alpha = 0.12f),
                    border = BorderStroke(1.dp, healthColor.copy(alpha = 0.35f)),
                    modifier = Modifier
                        .fillMaxWidth()
                        .testTag("ear_health_summary_card")
                ) {
                    Row(
                        modifier = Modifier.padding(horizontal = 12.dp, vertical = 10.dp),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Column(modifier = Modifier.weight(1f)) {
                            Text(
                                text = "Ear Health • ${earHealth.riskLevel.label}",
                                style = MaterialTheme.typography.labelMedium,
                                fontWeight = FontWeight.Bold,
                                color = healthColor
                            )
                            Text(
                                text = String.format(
                                    Locale.US,
                                    "Est. %.0f dB(A) • Dose %.1f%% • Boost +%.1f dB%s",
                                    earHealth.estimatedSplDbA,
                                    earHealth.dailyNoiseDosePercent,
                                    state.config.volumeBoostDb,
                                    if (state.config.earHealthMaxDbLockEnabled) " • Max-dB Lock ON" else ""
                                ),
                                style = MaterialTheme.typography.labelSmall,
                                color = tokens.textSecondary
                            )
                        }
                    }
                }
            }
        }

        // 4. Studio Background Themes
        BackgroundThemeCard(
            activeTheme = state.config.backgroundTheme,
            customBgPrimaryArgb = state.config.customBackgroundPrimaryArgb,
            customBgSecondaryArgb = state.config.customBackgroundSecondaryArgb,
            customBgSolidOnly = state.config.customBackgroundSolidOnly,
            customAccentArgb = state.config.customThemeAccentArgb,
            onSelectTheme = {
                viewModel.playUiTap(view)
                viewModel.setBackgroundTheme(it)
            },
            onCustomBgPrimaryChange = { viewModel.setCustomBackgroundPrimary(it) },
            onCustomBgSecondaryChange = { viewModel.setCustomBackgroundSecondary(it) },
            onCustomBgSolidOnlyChange = { viewModel.setCustomBackgroundSolidOnly(it) },
            onCustomAccentChange = { viewModel.setCustomThemeAccent(it) }
        )

        // 5. Per-App EQ, Bluetooth Auto-Preset, Battery & Call Clarity System Section
        DynamicsAndSpatialSection(
            preampDb = state.config.preampDb,
            effectivePreampDb = state.effectivePreampDb,
            autoPreamp = state.config.autoPreamp,
            limiterEnabled = state.config.limiterEnabled,
            mbcEnabled = state.config.mbcEnabled,
            bassBoostPercent = state.config.bassBoostPercent,
            virtualizerPercent = state.config.virtualizerPercent,
            activeAutoEqProfile = state.activeAutoEqProfile,
            binaural3dEnabled = state.config.binaural3dEnabled,
            binauralRoomSizePercent = state.config.binauralRoomSizePercent,
            binauralSurroundIntensityPercent = state.config.binauralSurroundIntensityPercent,
            subBassPunchPercent = state.config.subBassPunchPercent,
            fidelityEnhancerPercent = state.config.fidelityEnhancerPercent,
            nightModeEnabled = state.config.nightModeEnabled,
            karaokeVocalRemoverEnabled = state.config.karaokeVocalRemoverEnabled,
            karaokeStrengthPercent = state.config.karaokeStrengthPercent,
            currentLanguageTag = viewModel.currentAppLanguageTag(),
            orbit3dEnabled = state.config.orbit3dEnabled,
            orbit3dSpeedHz = state.config.orbit3dSpeedHz,
            orbit3dDepthPercent = state.config.orbit3dDepthPercent,
            stereoBalance = state.config.stereoBalance,
            attachGlobalMix = state.config.attachGlobalMix,
            permanentBackgroundMode = state.config.permanentBackgroundMode,
            ultraLowBatteryMode = state.config.ultraLowBatteryMode,
            callClarityEnabled = state.config.callClarityEnabled,
            isCallActive = state.isCallActive,
            isBatteryUnrestricted = state.permissions.isBatteryUnrestricted,
            hasReadPhoneState = state.permissions.hasReadPhoneState,
            volumeBoostDb = state.config.volumeBoostDb,
            smartIdleTimeoutMinutes = state.config.smartIdleTimeoutMinutes,
            isIdleAutoSuspended = state.isIdleAutoSuspended,
            bluetoothAutoPresetEnabled = state.config.bluetoothAutoPresetEnabled,
            bluetoothBindingCount = state.config.bluetoothBindings.size,
            activeBoundBluetoothKey = state.config.activeBoundBluetoothKey,
            perAppEqEnabled = state.config.perAppEqEnabled,
            perAppBindingCount = state.config.perAppProfiles.size,
            activePerAppOverride = state.activePerAppOverride,
            activeSessions = state.activeSessions,
            engineStatus = state.engineStatus,
            onOpenAutoEqPicker = onOpenAutoEqSheet,
            onClearAutoEq = { viewModel.setAutoEqProfile(null) },
            onBinaural3dEnabledChange = { viewModel.setBinaural3dEnabled(it) },
            onBinauralRoomSizeChange = { viewModel.setBinauralRoomSizePercent(it) },
            onBinauralSurroundIntensityChange = { viewModel.setBinauralSurroundIntensityPercent(it) },
            onSubBassPunchChange = { viewModel.setSubBassPunchPercent(it) },
            onFidelityEnhancerChange = { viewModel.setFidelityEnhancerPercent(it) },
            onNightModeChange = { viewModel.setNightModeEnabled(it) },
            onKaraokeVocalRemoverChange = { viewModel.setKaraokeVocalRemoverEnabled(it) },
            onKaraokeStrengthChange = { viewModel.setKaraokeStrengthPercent(it) },
            onSelectLanguageTag = { tag -> viewModel.setAppLanguageTag(tag) },
            onOpenWhatsNew = onOpenWhatsNew,
            onCheckForUpdates = onCheckForUpdates,
            notifyOnNewUpdates = notifyOnNewUpdates,
            onToggleNotifyOnNewUpdates = { viewModel.setNotifyOnNewUpdates(it) },
            onRateApp = onLaunchInAppReview,
            onReplayOnboarding = onReplayOnboarding,
            onPreampChange = { viewModel.setPreampDb(it) },
            onAutoPreampChange = { viewModel.setAutoPreamp(it) },
            onLimiterChange = { viewModel.setLimiterEnabled(it) },
            onMbcChange = { viewModel.setMbcEnabled(it) },
            onVolumeBoostChange = { viewModel.setVolumeBoostDb(it) },
            onBassBoostChange = { viewModel.setBassBoostPercent(it) },
            onVirtualizerChange = { viewModel.setVirtualizerPercent(it) },
            onOrbit3dEnabledChange = { viewModel.setOrbit3dEnabled(it) },
            onOrbit3dSpeedChange = { viewModel.setOrbit3dSpeedHz(it) },
            onOrbit3dDepthChange = { viewModel.setOrbit3dDepthPercent(it) },
            onStereoBalanceChange = { viewModel.setStereoBalance(it) },
            onAttachGlobalMixChange = { viewModel.setAttachGlobalMix(it) },
            onPermanentBackgroundChange = { viewModel.setPermanentBackgroundMode(context, it) },
            onUltraLowBatteryChange = { viewModel.setUltraLowBatteryMode(it) },
            onSmartIdleTimeoutChange = { viewModel.setSmartIdleTimeoutMinutes(it) },
            onCallClarityChange = { viewModel.setCallClarityEnabled(it) },
            onRequestPhoneStatePermission = onRequestPhoneStatePermission,
            onRequestBatteryWhitelist = onRequestBatteryWhitelistRationale,
            onOpenOemBatteryGuide = onOpenOemBatteryGuide,
            onOpenBluetoothRules = onOpenBluetoothRules,
            onOpenPerAppRules = onOpenPerAppRules,
            onUiTap = { viewModel.playUiTap(it) },
            showAudioFx = false,
            showSystem = true
        )
    }
}
