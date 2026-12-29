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
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Slider
import androidx.compose.material3.SliderDefaults
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.SwitchDefaults
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.equiliser.dsp.audio.calibration.SampleRateLockMode
import com.equiliser.dsp.audio.dsp.spatial.StudioSpatialFxState
import com.equiliser.dsp.ui.components.DynamicsAndSpatialSection
import com.equiliser.dsp.ui.theme.AccentAmber
import com.equiliser.dsp.ui.theme.AccentEmerald
import com.equiliser.dsp.ui.theme.LocalEquiliserTokens
import com.equiliser.dsp.viewmodel.EquiliserUiState
import com.equiliser.dsp.viewmodel.EquiliserViewModel
import java.util.Locale

private val BUILTIN_FIR_IMPULSES = listOf(
    "Studio Reference Room (48 kHz .wav)",
    "Abbey Mastering Hall (96 kHz .wav)",
    "Warm Tube Tape Console (48 kHz .wav)",
    "Nearfield Monitor Crossfeed (48 kHz .wav)"
)

@Composable
fun FxSpatialTab(
    state: EquiliserUiState,
    spatialFx: StudioSpatialFxState,
    context: Context,
    viewModel: EquiliserViewModel,
    view: View,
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
    onOpenDiagnosticSuite: () -> Unit = {},
    isSimpleMode: Boolean = false,
    onSwitchToProMode: () -> Unit = {},
    modifier: Modifier = Modifier
) {
    val tokens = LocalEquiliserTokens.current
    val headTracking by viewModel.headTrackingState.collectAsStateWithLifecycle()
    val hwLock by viewModel.hardwareAudioLockState.collectAsStateWithLifecycle()

    Column(
        modifier = modifier
            .fillMaxWidth()
            .testTag("tab_fx_spatial_root"),
        verticalArrangement = Arrangement.spacedBy(12.dp)
    ) {
        if (isSimpleMode) {
            Surface(
                modifier = Modifier
                    .fillMaxWidth()
                    .testTag("simple_fx_essentials_card"),
                shape = RoundedCornerShape(18.dp),
                color = tokens.cardSurface,
                border = BorderStroke(1.dp, tokens.borderSubtle)
            ) {
                Column(
                    modifier = Modifier.padding(14.dp),
                    verticalArrangement = Arrangement.spacedBy(12.dp)
                ) {
                    Text(
                        text = "EVERYDAY SOUND ENHANCEMENTS",
                        style = MaterialTheme.typography.labelSmall,
                        fontWeight = FontWeight.Bold,
                        color = tokens.accentPrimary
                    )

                    // Bass Boost
                    Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.SpaceBetween
                        ) {
                            Text(
                                text = "Bass Boost",
                                style = MaterialTheme.typography.labelMedium,
                                fontWeight = FontWeight.SemiBold,
                                color = tokens.textPrimary
                            )
                            Text(
                                text = "${state.config.bassBoostPercent.toInt()}%",
                                style = MaterialTheme.typography.labelSmall.copy(fontFamily = FontFamily.Monospace),
                                color = tokens.accentPrimary
                            )
                        }
                        Slider(
                            value = state.config.bassBoostPercent,
                            onValueChange = { viewModel.setBassBoostPercent(it) },
                            valueRange = 0f..100f,
                            modifier = Modifier.testTag("simple_bass_boost_slider"),
                            colors = SliderDefaults.colors(
                                thumbColor = tokens.accentPrimary,
                                activeTrackColor = tokens.accentPrimary
                            )
                        )
                    }

                    // Virtualizer / Spatial
                    val virtOn = state.config.virtualizerPercent > 1f
                    FxToggleRow(
                        title = "Virtualizer / Spatial Widener",
                        subtitle = if (virtOn) "${state.config.virtualizerPercent.toInt()}% soundstage width" else "Wider stereo staging for headphones & speakers",
                        checked = virtOn,
                        tag = "simple_virtualizer_switch",
                        onCheckedChange = { enable ->
                            viewModel.playUiTap(view)
                            viewModel.setVirtualizerPercent(if (enable) 50f else 0f)
                        }
                    )
                    if (virtOn) {
                        Slider(
                            value = state.config.virtualizerPercent,
                            onValueChange = { viewModel.setVirtualizerPercent(it) },
                            valueRange = 0f..100f,
                            modifier = Modifier.testTag("simple_virtualizer_slider"),
                            colors = SliderDefaults.colors(
                                thumbColor = tokens.accentSecondary,
                                activeTrackColor = tokens.accentSecondary
                            )
                        )
                    }

                    // Loudness / Night Mode
                    FxToggleRow(
                        title = "Loudness / Night Mode",
                        subtitle = "Soft-knee dialogue lift with gentle peak control for late listening",
                        checked = state.config.nightModeEnabled,
                        tag = "simple_night_mode_switch",
                        onCheckedChange = { enable ->
                            viewModel.playUiTap(view)
                            viewModel.setNightModeEnabled(enable)
                        }
                    )

                    // Simple 3D Spatial toggle
                    val spatial3dOn = state.config.binaural3dEnabled
                    FxToggleRow(
                        title = "3D Spatial Audio",
                        subtitle = "Natural HRTF binaural room depth with unity-gain safety",
                        checked = spatial3dOn,
                        tag = "simple_spatial_3d_switch",
                        onCheckedChange = { enable ->
                            viewModel.playUiTap(view)
                            viewModel.setBinaural3dEnabled(enable)
                        }
                    )

                    OutlinedButton(
                        onClick = {
                            viewModel.playUiTap(view)
                            onSwitchToProMode()
                        },
                        modifier = Modifier
                            .fillMaxWidth()
                            .defaultMinSize(minHeight = 48.dp)
                            .testTag("fx_switch_to_pro_btn")
                    ) {
                        Text(
                            "Switch to Pro Mode (Dynamic EQ, Mid/Side, Convolver IR)",
                            style = MaterialTheme.typography.labelSmall
                        )
                    }
                }
            }
            return@Column
        }
        // 1. Head-Tracked Spatial Audio (Android 13+ Spatializer + Earbud IMU / Gyro + SOFA HRTF + BS2B)
        Surface(
            modifier = Modifier
                .fillMaxWidth()
                .testTag("head_tracking_spatial_card"),
            shape = RoundedCornerShape(18.dp),
            color = tokens.cardSurface,
            border = BorderStroke(1.dp, tokens.accentSecondary.copy(alpha = 0.34f))
        ) {
            Column(
                modifier = Modifier.padding(14.dp),
                verticalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                Text(
                    text = "HEAD-TRACKED SPATIAL AUDIO (HRTF + IMU)",
                    style = MaterialTheme.typography.labelSmall,
                    fontWeight = FontWeight.Bold,
                    color = tokens.accentSecondary,
                    letterSpacing = 0.7.sp
                )
                FxToggleRow(
                    title = "Head-Tracking Spatializer (IMU / Gyro)",
                    subtitle = if (headTracking.enabled) {
                        "${headTracking.trackingSourceLabel} • Yaw ${String.format(Locale.US, "%+.0f°", headTracking.azimuthDeg)} / Pitch ${String.format(Locale.US, "%+.0f°", headTracking.elevationDeg)}"
                    } else if (headTracking.earbudHeadTrackerAvailable) {
                        "Android 13+ Spatializer & Earbud Head-Tracker Ready"
                    } else {
                        "SOFA HRTF + Phone Gyroscope / Earbud IMU Tracking"
                    },
                    checked = headTracking.enabled,
                    tag = "head_tracking_enable_switch",
                    onCheckedChange = { enabled ->
                        viewModel.playUiTap(view)
                        viewModel.setHeadTrackingEnabled(enabled)
                    }
                )
                FxToggleRow(
                    title = "BS2B Natural Crossfeed (700 Hz)",
                    subtitle = "Reduces headphone fatigue with natural nearfield speaker imaging",
                    checked = headTracking.bs2bCrossfeedEnabled,
                    tag = "bs2b_crossfeed_switch",
                    onCheckedChange = { enabled ->
                        viewModel.playUiTap(view)
                        viewModel.setBs2bCrossfeedEnabled(enabled)
                    }
                )
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    OutlinedButton(
                        onClick = {
                            viewModel.playUiTap(view)
                            viewModel.recenterHeadTracking()
                        },
                        enabled = headTracking.enabled,
                        modifier = Modifier
                            .weight(1f)
                            .defaultMinSize(minHeight = 48.dp)
                            .testTag("recenter_head_tracking_btn")
                    ) {
                        Text("Recenter Stage")
                    }
                    Button(
                        onClick = {
                            viewModel.playUiTap(view)
                            onOpenDiagnosticSuite()
                        },
                        modifier = Modifier
                            .weight(1f)
                            .defaultMinSize(minHeight = 48.dp)
                            .testTag("open_diagnostic_suite_btn"),
                        colors = ButtonDefaults.buttonColors(containerColor = tokens.accentPrimary)
                    ) {
                        Text("Diagnostics", fontWeight = FontWeight.Bold)
                    }
                }
            }
        }

        // 2. Bluetooth Codec & Direct USB-C DAC Hardware Bypass Lock
        Surface(
            modifier = Modifier
                .fillMaxWidth()
                .testTag("hardware_audio_lock_card"),
            shape = RoundedCornerShape(18.dp),
            color = tokens.cardSurface,
            border = BorderStroke(1.dp, AccentEmerald.copy(alpha = 0.34f))
        ) {
            Column(
                modifier = Modifier.padding(14.dp),
                verticalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Column(modifier = Modifier.weight(1f)) {
                        Text(
                            text = "BT CODEC & DIRECT USB-C DAC LOCK",
                            style = MaterialTheme.typography.labelSmall,
                            fontWeight = FontWeight.Bold,
                            color = AccentEmerald,
                            letterSpacing = 0.7.sp
                        )
                        Text(
                            text = hwLock.statusBadge,
                            style = MaterialTheme.typography.titleSmall,
                            fontWeight = FontWeight.Bold,
                            color = tokens.textPrimary
                        )
                        Text(
                            text = hwLock.detailNote,
                            style = MaterialTheme.typography.labelSmall,
                            color = tokens.textSecondary
                        )
                    }
                }

                // Sample-Rate Lock Chips (Auto / 48 / 96 / 192 kHz)
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(6.dp)
                ) {
                    SampleRateLockMode.entries.forEach { mode ->
                        val selected = hwLock.requestedSampleRateLock == mode
                        Surface(
                            onClick = {
                                viewModel.playUiTap(view)
                                viewModel.setHardwareSampleRateLock(mode)
                            },
                            modifier = Modifier
                                .weight(1f)
                                .defaultMinSize(minHeight = 48.dp)
                                .testTag("hw_sr_lock_${mode.name.lowercase()}"),
                            shape = RoundedCornerShape(10.dp),
                            color = if (selected) AccentEmerald.copy(alpha = 0.22f) else tokens.elevatedSurface,
                            border = BorderStroke(1.dp, if (selected) AccentEmerald else tokens.borderSubtle)
                        ) {
                            Column(
                                modifier = Modifier.padding(vertical = 12.dp, horizontal = 4.dp),
                                horizontalAlignment = Alignment.CenterHorizontally
                            ) {
                                Text(
                                    text = mode.label,
                                    style = MaterialTheme.typography.labelSmall,
                                    fontFamily = FontFamily.Monospace,
                                    fontWeight = FontWeight.Bold,
                                    color = if (selected) AccentEmerald else tokens.textSecondary
                                )
                            }
                        }
                    }
                }

                FxToggleRow(
                    title = "Direct USB-C DAC Bit-Perfect Mixer Bypass",
                    subtitle = if (hwLock.usbBitPerfectBypassActive) {
                        "Android 14+ Bit-Perfect USB Audio Mixer Bypass ACTIVE"
                    } else {
                        "Bypasses Android resampler on FiiO, Moondrop & Apple USB-C DACs"
                    },
                    checked = hwLock.usbBitPerfectBypassRequested,
                    tag = "usb_bit_perfect_switch",
                    onCheckedChange = { enabled ->
                        viewModel.playUiTap(view)
                        viewModel.setUsbBitPerfectBypass(enabled)
                    }
                )

                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    OutlinedButton(
                        onClick = {
                            viewModel.playUiTap(view)
                            viewModel.applyHardwareRecommendedProfile()
                        },
                        enabled = hwLock.isUsbDacConnected || hwLock.isBluetoothConnected,
                        modifier = Modifier
                            .weight(1f)
                            .defaultMinSize(minHeight = 48.dp)
                            .testTag("apply_hw_profile_btn")
                    ) {
                        Text("Apply Hardware Profile")
                    }
                    OutlinedButton(
                        onClick = {
                            viewModel.playUiTap(view)
                            viewModel.refreshHardwareAudioLock()
                        },
                        modifier = Modifier
                            .defaultMinSize(minHeight = 48.dp)
                            .testTag("refresh_hw_lock_btn")
                    ) {
                        Text("Scan")
                    }
                }
            }
        }

        // Studio Mastering FX Rack (Dynamic EQ, 24-Band Suppressor, M/S EQ, Analog Exciter, FIR Convolver, Crossfeed/HRTF)
        StudioMasteringFxRackCard(
            fx = spatialFx,
            onUpdateFx = { transform ->
                viewModel.updateStudioSpatialFx(transform)
            },
            onUiTap = { viewModel.playUiTap(view) }
        )

        // Core Dynamics & Spatial Engine Controls (Sub-Harmonic Bass, Multiband Comp, Volume Guard, Orbit 3D, Binaural, Karaoke)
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
            showAudioFx = true,
            showSystem = false
        )
    }
}

@Composable
private fun StudioMasteringFxRackCard(
    fx: StudioSpatialFxState,
    onUpdateFx: ((StudioSpatialFxState) -> StudioSpatialFxState) -> Unit,
    onUiTap: () -> Unit
) {
    val tokens = LocalEquiliserTokens.current

    Surface(
        modifier = Modifier
            .fillMaxWidth()
            .testTag("studio_mastering_fx_rack"),
        shape = RoundedCornerShape(16.dp),
        color = tokens.cardSurface,
        border = BorderStroke(1.dp, tokens.borderSubtle)
    ) {
        Column(
            modifier = Modifier.padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            Text(
                text = "64-BIT STUDIO MASTERING FX & SPATIAL RACK",
                style = MaterialTheme.typography.labelSmall,
                fontWeight = FontWeight.Bold,
                color = tokens.accentPrimary,
                letterSpacing = 0.7.sp
            )

            // 1. Dynamic EQ + 24-Band Sibilance/Resonance Suppressor
            FxToggleRow(
                title = "Dynamic EQ (Per-Band Threshold)",
                subtitle = String.format(Locale.US, "Threshold %.1f dBFS • Auto attack/release", fx.dynamicEqThresholdDb),
                checked = fx.dynamicEqEnabled,
                tag = "fx_dynamic_eq_switch",
                onCheckedChange = { enabled ->
                    onUiTap()
                    onUpdateFx { it.copy(dynamicEqEnabled = enabled) }
                }
            )
            if (fx.dynamicEqEnabled) {
                Slider(
                    value = fx.dynamicEqThresholdDb,
                    onValueChange = { v -> onUpdateFx { it.copy(dynamicEqThresholdDb = v) } },
                    valueRange = -36f..-4f,
                    colors = SliderDefaults.colors(thumbColor = tokens.accentPrimary, activeTrackColor = tokens.accentPrimary),
                    modifier = Modifier.testTag("fx_dynamic_eq_threshold_slider")
                )
            }

            FxToggleRow(
                title = "24-Band Sibilance & Resonance Suppressor",
                subtitle = String.format(Locale.US, "De-harsh 3–8 kHz & 80 Hz boom • %.0f%% depth", fx.suppressor24BandDepthPercent),
                checked = fx.suppressor24BandEnabled,
                tag = "fx_suppressor_24band_switch",
                onCheckedChange = { enabled ->
                    onUiTap()
                    onUpdateFx { it.copy(suppressor24BandEnabled = enabled) }
                }
            )
            if (fx.suppressor24BandEnabled) {
                Slider(
                    value = fx.suppressor24BandDepthPercent,
                    onValueChange = { v -> onUpdateFx { it.copy(suppressor24BandDepthPercent = v) } },
                    valueRange = 0f..100f,
                    colors = SliderDefaults.colors(thumbColor = AccentAmber, activeTrackColor = AccentAmber),
                    modifier = Modifier.testTag("fx_suppressor_depth_slider")
                )
            }

            // 2. Mid / Side Independent EQ
            FxToggleRow(
                title = "Mid / Side (M/S) Independent EQ",
                subtitle = String.format(Locale.US, "Mid %+.1f dB (Vocals/Kick) • Side %+.1f dB (Width)", fx.midGainDb, fx.sideGainDb),
                checked = fx.midSideEqEnabled,
                tag = "fx_mid_side_switch",
                onCheckedChange = { enabled ->
                    onUiTap()
                    onUpdateFx { it.copy(midSideEqEnabled = enabled) }
                }
            )
            if (fx.midSideEqEnabled) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(12.dp)
                ) {
                    Column(modifier = Modifier.weight(1f)) {
                        Text(
                            text = String.format(Locale.US, "Mid: %+.1f dB", fx.midGainDb),
                            style = MaterialTheme.typography.labelSmall,
                            fontFamily = FontFamily.Monospace,
                            color = tokens.textSecondary
                        )
                        Slider(
                            value = fx.midGainDb,
                            onValueChange = { v -> onUpdateFx { it.copy(midGainDb = v) } },
                            valueRange = -6f..6f
                        )
                    }
                    Column(modifier = Modifier.weight(1f)) {
                        Text(
                            text = String.format(Locale.US, "Side: %+.1f dB", fx.sideGainDb),
                            style = MaterialTheme.typography.labelSmall,
                            fontFamily = FontFamily.Monospace,
                            color = tokens.textSecondary
                        )
                        Slider(
                            value = fx.sideGainDb,
                            onValueChange = { v -> onUpdateFx { it.copy(sideGainDb = v) } },
                            valueRange = -6f..6f
                        )
                    }
                }
            }

            // 3. Analog Exciter (Even/Odd Tube Harmonics)
            FxToggleRow(
                title = "Analog Tube & Tape Exciter",
                subtitle = String.format(Locale.US, "2nd/3rd-order harmonic warmth • %.0f%% drive", fx.analogExciterDrivePercent),
                checked = fx.analogExciterEnabled,
                tag = "fx_analog_exciter_switch",
                onCheckedChange = { enabled ->
                    onUiTap()
                    onUpdateFx { it.copy(analogExciterEnabled = enabled) }
                }
            )
            if (fx.analogExciterEnabled) {
                Slider(
                    value = fx.analogExciterDrivePercent,
                    onValueChange = { v -> onUpdateFx { it.copy(analogExciterDrivePercent = v) } },
                    valueRange = 0f..100f,
                    colors = SliderDefaults.colors(thumbColor = tokens.accentSecondary, activeTrackColor = tokens.accentSecondary)
                )
            }

            // 4. FIR Convolver (.wav IR loader)
            FxToggleRow(
                title = "FIR Convolver (.wav Impulse Engine)",
                subtitle = fx.firConvolverIrName,
                checked = fx.firConvolverEnabled,
                tag = "fx_fir_convolver_switch",
                onCheckedChange = { enabled ->
                    onUiTap()
                    onUpdateFx { it.copy(firConvolverEnabled = enabled) }
                }
            )
            if (fx.firConvolverEnabled) {
                Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    BUILTIN_FIR_IMPULSES.forEachIndexed { idx, irName ->
                        val active = fx.firConvolverIrName == irName
                        Surface(
                            onClick = {
                                onUiTap()
                                onUpdateFx { it.copy(firConvolverIrName = irName) }
                            },
                            modifier = Modifier
                                .fillMaxWidth()
                                .defaultMinSize(minHeight = 48.dp)
                                .testTag("fir_ir_option_$idx"),
                            shape = RoundedCornerShape(12.dp),
                            color = if (active) AccentEmerald.copy(alpha = 0.16f) else tokens.elevatedSurface,
                            border = BorderStroke(1.dp, if (active) AccentEmerald else tokens.borderSubtle)
                        ) {
                            Row(
                                modifier = Modifier.padding(horizontal = 12.dp, vertical = 12.dp),
                                horizontalArrangement = Arrangement.SpaceBetween,
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                Text(
                                    text = irName,
                                    style = MaterialTheme.typography.labelSmall,
                                    color = if (active) AccentEmerald else tokens.textPrimary,
                                    fontWeight = if (active) FontWeight.Bold else FontWeight.Normal
                                )
                                if (active) {
                                    Text(
                                        text = "ACTIVE IR",
                                        style = MaterialTheme.typography.labelSmall,
                                        color = AccentEmerald,
                                        fontWeight = FontWeight.Bold,
                                        fontSize = 10.sp
                                    )
                                }
                            }
                        }
                    }
                }
            }

            // 5. Crossfeed & Headphone HRTF
            FxToggleRow(
                title = "Meier Crossfeed & HRTF Stage",
                subtitle = String.format(Locale.US, "Out-of-head speaker imaging • %.0f%% blend", fx.crossfeedStrengthPercent),
                checked = fx.crossfeedEnabled || fx.hrtfEnabled,
                tag = "fx_crossfeed_hrtf_switch",
                onCheckedChange = { enabled ->
                    onUiTap()
                    onUpdateFx { it.copy(crossfeedEnabled = enabled, hrtfEnabled = enabled) }
                }
            )
            if (fx.crossfeedEnabled || fx.hrtfEnabled) {
                Slider(
                    value = fx.crossfeedStrengthPercent,
                    onValueChange = { v -> onUpdateFx { it.copy(crossfeedStrengthPercent = v) } },
                    valueRange = 0f..100f
                )
            }
        }
    }
}

@Composable
private fun FxToggleRow(
    title: String,
    subtitle: String,
    checked: Boolean,
    tag: String,
    onCheckedChange: (Boolean) -> Unit
) {
    val tokens = LocalEquiliserTokens.current
    Row(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.SpaceBetween,
        verticalAlignment = Alignment.CenterVertically
    ) {
        Column(modifier = Modifier.weight(1f).padding(end = 10.dp)) {
            Text(
                text = title,
                style = MaterialTheme.typography.labelMedium,
                fontWeight = FontWeight.SemiBold,
                color = if (checked) tokens.accentPrimary else tokens.textPrimary
            )
            Text(
                text = subtitle,
                style = MaterialTheme.typography.labelSmall,
                color = tokens.textSecondary
            )
        }
        Switch(
            checked = checked,
            onCheckedChange = onCheckedChange,
            modifier = Modifier.testTag(tag),
            colors = SwitchDefaults.colors(
                checkedThumbColor = if (tokens.isLight) Color.White else Color.Black,
                checkedTrackColor = tokens.accentPrimary,
                uncheckedThumbColor = tokens.textSecondary,
                uncheckedTrackColor = tokens.elevatedSurface
            )
        )
    }
}
