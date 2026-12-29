package com.equiliser.dsp.ui.components

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.defaultMinSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilterChip
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Slider
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.equiliser.dsp.audio.power.AmbientMixerState
import com.equiliser.dsp.audio.power.BikeModeState
import com.equiliser.dsp.audio.power.CarModeState
import com.equiliser.dsp.audio.power.CarRoadNoiseLevel
import com.equiliser.dsp.audio.power.EarHealthRiskLevel
import com.equiliser.dsp.audio.power.EarHealthSnapshot
import com.equiliser.dsp.audio.power.GamingFpsGameProfile
import com.equiliser.dsp.audio.power.GamingFpsModeState
import com.equiliser.dsp.model.DspConstants
import com.equiliser.dsp.ui.theme.AccentAmber
import com.equiliser.dsp.ui.theme.AccentCoralRed
import com.equiliser.dsp.ui.theme.AccentEmerald
import com.equiliser.dsp.ui.theme.AppIcons
import com.equiliser.dsp.ui.theme.LocalEquiliserTokens
import java.util.Locale
import kotlin.math.roundToInt

/**
 * PART 6 — Daily Power Modes Sheet:
 * Gaming FPS Footstep Boost & Gunshot Limiter, Bike Commute Wind-Noise HPF,
 * Ambient Focus/Sleep Sound Mixer, Safe Listening & Ear Health Tracker,
 * Floating Mini EQ Pill, 1-Tap Home Shortcuts, and Samsung Routines / Tasker Triggers.
 */
@OptIn(ExperimentalMaterial3Api::class, ExperimentalLayoutApi::class)
@Composable
fun DailyPowerModesSheet(
    gamingFpsMode: GamingFpsModeState,
    bikeMode: BikeModeState = BikeModeState(),
    ambientMixer: AmbientMixerState,
    earHealth: EarHealthSnapshot,
    floatingMiniPillEnabled: Boolean,
    canDrawOverlays: Boolean,
    externalAutomationEnabled: Boolean,
    activePresetName: String,
    onUpdateGamingFps: (Boolean, GamingFpsGameProfile, Float, Boolean, Float) -> Unit,
    onUpdateBikeMode: (Boolean, Float, Boolean, Float) -> Unit = { _, _, _, _ -> },
    onUpdateAmbientMixer: (Boolean, Float, Float, Float, Float, Boolean) -> Unit,
    onSetEarHealthLock: (Boolean, Float) -> Unit,
    onResetEarHealthToday: () -> Unit,
    onToggleFloatingMiniPill: (Boolean) -> Unit,
    onToggleExternalAutomation: (Boolean) -> Unit,
    onPinActivePresetShortcut: () -> Unit,
    onOpenCarModeSheet: () -> Unit,
    onDismiss: () -> Unit
) {
    val tokens = LocalEquiliserTokens.current
    val sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)

    ModalBottomSheet(
        onDismissRequest = onDismiss,
        sheetState = sheetState,
        containerColor = tokens.cardSurface,
        contentColor = tokens.textPrimary
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .verticalScroll(rememberScrollState())
                .padding(horizontal = 16.dp)
                .padding(bottom = 28.dp)
                .testTag("part6_daily_power_modes_sheet"),
            verticalArrangement = Arrangement.spacedBy(14.dp)
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        text = "DAILY POWER MODES & EAR HEALTH",
                        style = MaterialTheme.typography.labelSmall,
                        fontWeight = FontWeight.Bold,
                        color = tokens.accentPrimary
                    )
                    Text(
                        text = "Gaming FPS • Ambient Mixer • Safe Listening",
                        style = MaterialTheme.typography.titleMedium,
                        fontWeight = FontWeight.Bold,
                        color = tokens.textPrimary
                    )
                }
                OutlinedButton(
                    onClick = {
                        onDismiss()
                        onOpenCarModeSheet()
                    },
                    modifier = Modifier
                        .defaultMinSize(minHeight = 48.dp)
                        .testTag("power_open_car_mode_btn")
                ) {
                    Text("Car HUD")
                }
            }

            // 1. Gaming FPS Footstep Boost & Gunshot Limiter
            Surface(
                modifier = Modifier.fillMaxWidth(),
                shape = RoundedCornerShape(16.dp),
                color = tokens.elevatedSurface,
                border = BorderStroke(
                    1.dp,
                    if (gamingFpsMode.enabled) tokens.accentPrimary else tokens.borderSubtle
                )
            ) {
                Column(
                    modifier = Modifier.padding(14.dp),
                    verticalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Column(modifier = Modifier.weight(1f)) {
                            Text(
                                text = "Gaming Footstep Boost & Gunshot Limiter",
                                style = MaterialTheme.typography.titleSmall,
                                fontWeight = FontWeight.Bold,
                                color = tokens.textPrimary
                            )
                            Text(
                                text = "1.5–4 kHz tactical footsteps + 0.4 ms gunshot clamp",
                                style = MaterialTheme.typography.labelSmall,
                                color = tokens.textMuted
                            )
                        }
                        Switch(
                            checked = gamingFpsMode.enabled,
                            onCheckedChange = { enabled ->
                                onUpdateGamingFps(
                                    enabled,
                                    gamingFpsMode.profile,
                                    gamingFpsMode.footstepBoostDb,
                                    gamingFpsMode.gunshotLimiterEnabled,
                                    gamingFpsMode.gunshotThresholdDbfs
                                )
                            },
                            modifier = Modifier.testTag("gaming_fps_toggle")
                        )
                    }

                    FlowRow(
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                        verticalArrangement = Arrangement.spacedBy(4.dp)
                    ) {
                        GamingFpsGameProfile.entries.forEach { profile ->
                            FilterChip(
                                selected = gamingFpsMode.profile == profile,
                                onClick = {
                                    onUpdateGamingFps(
                                        true,
                                        profile,
                                        gamingFpsMode.footstepBoostDb,
                                        gamingFpsMode.gunshotLimiterEnabled,
                                        gamingFpsMode.gunshotThresholdDbfs
                                    )
                                },
                                label = { Text(profile.displayName) },
                                modifier = Modifier
                                    .defaultMinSize(minHeight = 48.dp)
                                    .testTag("fps_profile_${profile.name.lowercase()}")
                            )
                        }
                    }

                    Text(
                        text = String.format(
                            Locale.US,
                            "Footstep Presence Boost (1.5–4 kHz): +%.1f dB",
                            gamingFpsMode.footstepBoostDb
                        ),
                        style = MaterialTheme.typography.labelMedium,
                        color = tokens.accentPrimary
                    )
                    Slider(
                        value = gamingFpsMode.footstepBoostDb,
                        onValueChange = { v ->
                            onUpdateGamingFps(
                                gamingFpsMode.enabled,
                                gamingFpsMode.profile,
                                (v * 10f).roundToInt() / 10f,
                                gamingFpsMode.gunshotLimiterEnabled,
                                gamingFpsMode.gunshotThresholdDbfs
                            )
                        },
                        valueRange = 0f..6.5f
                    )

                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Text(
                            text = String.format(
                                Locale.US,
                                "Ultra-Fast Gunshot Limiter (%.1f dBFS)",
                                gamingFpsMode.gunshotThresholdDbfs
                            ),
                            style = MaterialTheme.typography.labelMedium,
                            color = tokens.textSecondary
                        )
                        Switch(
                            checked = gamingFpsMode.gunshotLimiterEnabled,
                            onCheckedChange = { lim ->
                                onUpdateGamingFps(
                                    gamingFpsMode.enabled,
                                    gamingFpsMode.profile,
                                    gamingFpsMode.footstepBoostDb,
                                    lim,
                                    gamingFpsMode.gunshotThresholdDbfs
                                )
                            }
                        )
                    }
                    if (gamingFpsMode.gunshotLimiterEnabled) {
                        Slider(
                            value = gamingFpsMode.gunshotThresholdDbfs,
                            onValueChange = { th ->
                                onUpdateGamingFps(
                                    gamingFpsMode.enabled,
                                    gamingFpsMode.profile,
                                    gamingFpsMode.footstepBoostDb,
                                    true,
                                    (th * 2f).roundToInt() / 2f
                                )
                            },
                            valueRange = -12f..-1f
                        )
                    }
                }
            }

            // 1b. Bike / Helmet Commute Mode (Wind-Noise HPF + Safe Ambient Ceiling)
            Surface(
                modifier = Modifier.fillMaxWidth(),
                shape = RoundedCornerShape(16.dp),
                color = tokens.elevatedSurface,
                border = BorderStroke(
                    1.dp,
                    if (bikeMode.enabled) tokens.accentPrimary else tokens.borderSubtle
                )
            ) {
                Column(
                    modifier = Modifier.padding(14.dp),
                    verticalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Column(modifier = Modifier.weight(1f)) {
                            Text(
                                text = "Bike / Helmet Commute Mode",
                                style = MaterialTheme.typography.titleSmall,
                                fontWeight = FontWeight.Bold,
                                color = tokens.textPrimary
                            )
                            Text(
                                text = "Wind-noise high-pass filter (${bikeMode.windNoiseHpfHz.roundToInt()} Hz) + helmet vocal clarity",
                                style = MaterialTheme.typography.labelSmall,
                                color = tokens.textMuted
                            )
                        }
                        Switch(
                            checked = bikeMode.enabled,
                            onCheckedChange = { en ->
                                onUpdateBikeMode(
                                    en,
                                    bikeMode.windNoiseHpfHz,
                                    bikeMode.ambientAwarenessPassThrough,
                                    bikeMode.helmetVocalBoostDb
                                )
                            },
                            modifier = Modifier.testTag("bike_mode_toggle")
                        )
                    }

                    Text(
                        text = "Wind-Noise HPF Cutoff: ${bikeMode.windNoiseHpfHz.roundToInt()} Hz",
                        style = MaterialTheme.typography.labelSmall,
                        color = tokens.accentPrimary
                    )
                    Slider(
                        value = bikeMode.windNoiseHpfHz,
                        onValueChange = { hz ->
                            onUpdateBikeMode(
                                bikeMode.enabled,
                                hz.roundToInt().toFloat(),
                                bikeMode.ambientAwarenessPassThrough,
                                bikeMode.helmetVocalBoostDb
                            )
                        },
                        valueRange = 60f..200f
                    )

                    Text(
                        text = String.format(Locale.US, "Helmet Vocal Clarity: +%.1f dB", bikeMode.helmetVocalBoostDb),
                        style = MaterialTheme.typography.labelSmall,
                        color = tokens.textSecondary
                    )
                    Slider(
                        value = bikeMode.helmetVocalBoostDb,
                        onValueChange = { v ->
                            onUpdateBikeMode(
                                bikeMode.enabled,
                                bikeMode.windNoiseHpfHz,
                                bikeMode.ambientAwarenessPassThrough,
                                (v * 10f).roundToInt() / 10f
                            )
                        },
                        valueRange = 0f..6f
                    )

                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Text(
                            text = "Ambient Traffic Awareness Ceiling (-4 dBFS)",
                            style = MaterialTheme.typography.labelSmall,
                            color = tokens.textSecondary
                        )
                        Switch(
                            checked = bikeMode.ambientAwarenessPassThrough,
                            onCheckedChange = { pass ->
                                onUpdateBikeMode(
                                    bikeMode.enabled,
                                    bikeMode.windNoiseHpfHz,
                                    pass,
                                    bikeMode.helmetVocalBoostDb
                                )
                            }
                        )
                    }
                }
            }

            // 2. Ambient Focus / Sleep Sound Mixer
            Surface(
                modifier = Modifier.fillMaxWidth(),
                shape = RoundedCornerShape(16.dp),
                color = tokens.elevatedSurface,
                border = BorderStroke(
                    1.dp,
                    if (ambientMixer.enabled) tokens.accentSecondary else tokens.borderSubtle
                )
            ) {
                Column(
                    modifier = Modifier.padding(14.dp),
                    verticalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Column(modifier = Modifier.weight(1f)) {
                            Text(
                                text = "Ambient Focus / Sleep Sound Mixer",
                                style = MaterialTheme.typography.titleSmall,
                                fontWeight = FontWeight.Bold,
                                color = tokens.textPrimary
                            )
                            Text(
                                text = "Layer procedural Rain, Brown Noise & Vinyl Crackle under music",
                                style = MaterialTheme.typography.labelSmall,
                                color = tokens.textMuted
                            )
                        }
                        Switch(
                            checked = ambientMixer.enabled,
                            onCheckedChange = { en ->
                                onUpdateAmbientMixer(
                                    en,
                                    ambientMixer.masterLevel,
                                    ambientMixer.rainLevel,
                                    ambientMixer.brownNoiseLevel,
                                    ambientMixer.vinylCrackleLevel,
                                    ambientMixer.syncWithSleepTimer
                                )
                            },
                            modifier = Modifier.testTag("ambient_mixer_toggle")
                        )
                    }

                    Text(
                        text = "Master Blend: ${(ambientMixer.masterLevel * 100f).roundToInt()}%",
                        style = MaterialTheme.typography.labelMedium,
                        color = tokens.accentSecondary
                    )
                    Slider(
                        value = ambientMixer.masterLevel,
                        onValueChange = { v ->
                            onUpdateAmbientMixer(
                                ambientMixer.enabled, v,
                                ambientMixer.rainLevel, ambientMixer.brownNoiseLevel,
                                ambientMixer.vinylCrackleLevel, ambientMixer.syncWithSleepTimer
                            )
                        },
                        valueRange = 0f..1f
                    )

                    Text(
                        text = "Soft Rain: ${(ambientMixer.rainLevel * 100f).roundToInt()}%",
                        style = MaterialTheme.typography.labelSmall,
                        color = tokens.textSecondary
                    )
                    Slider(
                        value = ambientMixer.rainLevel,
                        onValueChange = { v ->
                            onUpdateAmbientMixer(
                                ambientMixer.enabled, ambientMixer.masterLevel,
                                v, ambientMixer.brownNoiseLevel,
                                ambientMixer.vinylCrackleLevel, ambientMixer.syncWithSleepTimer
                            )
                        },
                        valueRange = 0f..1f
                    )

                    Text(
                        text = "Deep Brown Noise: ${(ambientMixer.brownNoiseLevel * 100f).roundToInt()}%",
                        style = MaterialTheme.typography.labelSmall,
                        color = tokens.textSecondary
                    )
                    Slider(
                        value = ambientMixer.brownNoiseLevel,
                        onValueChange = { v ->
                            onUpdateAmbientMixer(
                                ambientMixer.enabled, ambientMixer.masterLevel,
                                ambientMixer.rainLevel, v,
                                ambientMixer.vinylCrackleLevel, ambientMixer.syncWithSleepTimer
                            )
                        },
                        valueRange = 0f..1f
                    )

                    Text(
                        text = "Analog Vinyl Crackle: ${(ambientMixer.vinylCrackleLevel * 100f).roundToInt()}%",
                        style = MaterialTheme.typography.labelSmall,
                        color = tokens.textSecondary
                    )
                    Slider(
                        value = ambientMixer.vinylCrackleLevel,
                        onValueChange = { v ->
                            onUpdateAmbientMixer(
                                ambientMixer.enabled, ambientMixer.masterLevel,
                                ambientMixer.rainLevel, ambientMixer.brownNoiseLevel,
                                v, ambientMixer.syncWithSleepTimer
                            )
                        },
                        valueRange = 0f..1f
                    )

                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Text(
                            text = "Fade Out With Sleep Timer",
                            style = MaterialTheme.typography.labelMedium,
                            color = tokens.textSecondary
                        )
                        Switch(
                            checked = ambientMixer.syncWithSleepTimer,
                            onCheckedChange = { sync ->
                                onUpdateAmbientMixer(
                                    ambientMixer.enabled, ambientMixer.masterLevel,
                                    ambientMixer.rainLevel, ambientMixer.brownNoiseLevel,
                                    ambientMixer.vinylCrackleLevel, sync
                                )
                            }
                        )
                    }
                }
            }

            // 3. Safe Listening & Ear Health Tracker
            val riskColor = when (earHealth.riskLevel) {
                EarHealthRiskLevel.SAFE -> AccentEmerald
                EarHealthRiskLevel.MODERATE -> AccentAmber
                EarHealthRiskLevel.HIGH_FATIGUE, EarHealthRiskLevel.CRITICAL -> AccentCoralRed
            }
            Surface(
                modifier = Modifier.fillMaxWidth(),
                shape = RoundedCornerShape(16.dp),
                color = riskColor.copy(alpha = 0.10f),
                border = BorderStroke(1.dp, riskColor.copy(alpha = 0.50f))
            ) {
                Column(
                    modifier = Modifier.padding(14.dp),
                    verticalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Column(modifier = Modifier.weight(1f)) {
                            Text(
                                text = "Safe Listening & Ear Health (${earHealth.riskLevel.label})",
                                style = MaterialTheme.typography.titleSmall,
                                fontWeight = FontWeight.Bold,
                                color = riskColor
                            )
                            Text(
                                text = String.format(
                                    Locale.US,
                                    "Est. %.0f dB(A) • Daily WHO Dose %.1f%% • High-SPL %.0f min",
                                    earHealth.estimatedSplDbA,
                                    earHealth.dailyNoiseDosePercent,
                                    earHealth.highExposureMinutes
                                ),
                                style = MaterialTheme.typography.labelSmall,
                                color = tokens.textSecondary
                            )
                        }
                        TextButton(
                            onClick = onResetEarHealthToday,
                            modifier = Modifier.defaultMinSize(minHeight = 48.dp)
                        ) {
                            Text("Reset", color = riskColor)
                        }
                    }

                    LinearProgressIndicator(
                        progress = { (earHealth.dailyNoiseDosePercent / 100f).coerceIn(0f, 1f) },
                        modifier = Modifier.fillMaxWidth().height(8.dp),
                        color = riskColor,
                        trackColor = tokens.borderSubtle
                    )

                    Text(
                        text = earHealth.warningBanner ?: "WHO/NIOSH 85 dB(A) 8-hour safe exposure budget active.",
                        style = MaterialTheme.typography.labelSmall,
                        color = tokens.textSecondary
                    )

                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Text(
                            text = String.format(
                                Locale.US,
                                "Max-dB Safety Lock (Cap Boost at +%.1f dB)",
                                earHealth.maxAllowedBoostDb
                            ),
                            style = MaterialTheme.typography.labelMedium,
                            color = tokens.textPrimary
                        )
                        Switch(
                            checked = earHealth.maxDbSafetyLockEnabled,
                            onCheckedChange = { lock ->
                                onSetEarHealthLock(lock, earHealth.maxAllowedBoostDb)
                            },
                            modifier = Modifier.testTag("ear_health_safety_lock_toggle")
                        )
                    }
                    if (earHealth.maxDbSafetyLockEnabled) {
                        Slider(
                            value = earHealth.maxAllowedBoostDb,
                            onValueChange = { cap ->
                                onSetEarHealthLock(true, (cap * 2f).roundToInt() / 2f)
                            },
                            valueRange = 0f..DspConstants.SAFE_VOLUME_BOOST_THRESHOLD_DB
                        )
                    }
                }
            }

            // 4. Floating Mini EQ Pill + 1-Tap Shortcuts + Samsung Routines / Tasker
            Surface(
                modifier = Modifier.fillMaxWidth(),
                shape = RoundedCornerShape(16.dp),
                color = tokens.elevatedSurface,
                border = BorderStroke(1.dp, tokens.borderSubtle)
            ) {
                Column(
                    modifier = Modifier.padding(14.dp),
                    verticalArrangement = Arrangement.spacedBy(10.dp)
                ) {
                    Text(
                        text = "FLOATING MINI PILL • SHORTCUTS • TASKER",
                        style = MaterialTheme.typography.labelSmall,
                        fontWeight = FontWeight.Bold,
                        color = tokens.accentPrimary
                    )

                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Column(modifier = Modifier.weight(1f)) {
                            Text(
                                text = "Floating Mini EQ Pill (Side Edge)",
                                style = MaterialTheme.typography.bodyMedium,
                                fontWeight = FontWeight.SemiBold,
                                color = tokens.textPrimary
                            )
                            Text(
                                text = if (canDrawOverlays) {
                                    "Quick preset, bass, AI & boost HUD over Spotify/YouTube/Games"
                                } else {
                                    "Requires 'Display over other apps' permission"
                                },
                                style = MaterialTheme.typography.labelSmall,
                                color = tokens.textMuted
                            )
                        }
                        Switch(
                            checked = floatingMiniPillEnabled,
                            onCheckedChange = onToggleFloatingMiniPill,
                            modifier = Modifier.testTag("floating_mini_pill_toggle")
                        )
                    }

                    HorizontalDivider(color = tokens.borderSubtle)

                    Button(
                        onClick = onPinActivePresetShortcut,
                        modifier = Modifier
                            .fillMaxWidth()
                            .defaultMinSize(minHeight = 48.dp)
                            .testTag("pin_preset_shortcut_btn")
                    ) {
                        Icon(AppIcons.Add, contentDescription = null, modifier = Modifier.size(18.dp))
                        Spacer(Modifier.width(6.dp))
                        Text("Pin 1-Tap Home Shortcut: $activePresetName")
                    }

                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Column(modifier = Modifier.weight(1f)) {
                            Text(
                                text = "Samsung Routines / Tasker Triggers",
                                style = MaterialTheme.typography.bodyMedium,
                                fontWeight = FontWeight.SemiBold,
                                color = tokens.textPrimary
                            )
                            Text(
                                text = "Accepts com.equiliser.dsp.action.SET_PRESET / SET_GAMING_FPS / SET_CAR_MODE & eqpro://action/...",
                                style = MaterialTheme.typography.labelSmall,
                                color = tokens.textMuted
                            )
                        }
                        Switch(
                            checked = externalAutomationEnabled,
                            onCheckedChange = onToggleExternalAutomation,
                            modifier = Modifier.testTag("tasker_automation_toggle")
                        )
                    }
                }
            }
        }
    }
}

/**
 * Driving-friendly large-button Car / Road-Noise Mode HUD (all primary buttons >= 56.dp).
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun CarDrivingModeSheet(
    dspEnabled: Boolean,
    activePresetName: String,
    bassBoostPercent: Float,
    carMode: CarModeState,
    onToggleDsp: () -> Unit,
    onPreviousPreset: () -> Unit,
    onNextPreset: () -> Unit,
    onAdjustBassDelta: (Float) -> Unit,
    onUpdateCarMode: (Boolean, CarRoadNoiseLevel, Boolean, Boolean) -> Unit,
    onDismiss: () -> Unit
) {
    val tokens = LocalEquiliserTokens.current
    val sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)

    ModalBottomSheet(
        onDismissRequest = onDismiss,
        sheetState = sheetState,
        containerColor = tokens.cardSurface,
        contentColor = tokens.textPrimary
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .verticalScroll(rememberScrollState())
                .padding(horizontal = 18.dp)
                .padding(bottom = 30.dp)
                .testTag("part6_car_driving_mode_sheet"),
            verticalArrangement = Arrangement.spacedBy(14.dp)
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        text = "CAR / ROAD-NOISE DRIVING HUD",
                        style = MaterialTheme.typography.labelSmall,
                        fontWeight = FontWeight.Bold,
                        color = tokens.accentPrimary
                    )
                    Text(
                        text = activePresetName,
                        style = MaterialTheme.typography.headlineSmall,
                        fontWeight = FontWeight.Bold,
                        color = tokens.textPrimary
                    )
                }
                Switch(
                    checked = carMode.enabled,
                    onCheckedChange = { en ->
                        onUpdateCarMode(
                            en,
                            carMode.roadNoiseLevel,
                            carMode.autoActivateOnCarBluetooth,
                            carMode.cabinPunchEnabled
                        )
                    },
                    modifier = Modifier.testTag("car_mode_master_toggle")
                )
            }

            // Oversized Driving Controls (>= 60.dp tall for eyes-free reach)
            Button(
                onClick = onToggleDsp,
                modifier = Modifier
                    .fillMaxWidth()
                    .height(64.dp)
                    .testTag("car_hud_power_btn"),
                colors = ButtonDefaults.buttonColors(
                    containerColor = if (dspEnabled) tokens.accentPrimary else tokens.elevatedSurface,
                    contentColor = if (dspEnabled && !tokens.isLight) Color.Black else tokens.textPrimary
                ),
                shape = RoundedCornerShape(16.dp)
            ) {
                Icon(AppIcons.PowerSettingsNew, contentDescription = "Toggle DSP", modifier = Modifier.size(24.dp))
                Spacer(Modifier.width(8.dp))
                Text(
                    text = if (dspEnabled) "DSP ACTIVE — TAP TO BYPASS" else "DSP BYPASSED — TAP TO ENABLE",
                    style = MaterialTheme.typography.titleMedium,
                    fontWeight = FontWeight.Bold
                )
            }

            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(12.dp)
            ) {
                OutlinedButton(
                    onClick = onPreviousPreset,
                    modifier = Modifier
                        .weight(1f)
                        .height(60.dp)
                        .testTag("car_hud_prev_preset_btn"),
                    shape = RoundedCornerShape(16.dp)
                ) {
                    Text("Prev Preset", style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.Bold)
                }
                OutlinedButton(
                    onClick = onNextPreset,
                    modifier = Modifier
                        .weight(1f)
                        .height(60.dp)
                        .testTag("car_hud_next_preset_btn"),
                    shape = RoundedCornerShape(16.dp)
                ) {
                    Text("Next Preset", style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.Bold)
                }
            }

            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(12.dp)
            ) {
                OutlinedButton(
                    onClick = { onAdjustBassDelta(-10f) },
                    modifier = Modifier
                        .weight(1f)
                        .height(60.dp)
                        .testTag("car_hud_bass_down_btn"),
                    shape = RoundedCornerShape(16.dp)
                ) {
                    Text("Bass -10%", style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.Bold)
                }
                Button(
                    onClick = { onAdjustBassDelta(10f) },
                    modifier = Modifier
                        .weight(1f)
                        .height(60.dp)
                        .testTag("car_hud_bass_up_btn"),
                    shape = RoundedCornerShape(16.dp)
                ) {
                    Text(
                        "Bass +10% (${bassBoostPercent.roundToInt()}%)",
                        style = MaterialTheme.typography.titleSmall,
                        fontWeight = FontWeight.Bold
                    )
                }
            }

            Text(
                text = "Road-Noise Compensation Profile",
                style = MaterialTheme.typography.labelMedium,
                fontWeight = FontWeight.Bold,
                color = tokens.textSecondary
            )
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                CarRoadNoiseLevel.entries.forEach { level ->
                    val selected = carMode.roadNoiseLevel == level
                    Button(
                        onClick = {
                            onUpdateCarMode(
                                true,
                                level,
                                carMode.autoActivateOnCarBluetooth,
                                carMode.cabinPunchEnabled
                            )
                        },
                        modifier = Modifier
                            .weight(1f)
                            .height(56.dp)
                            .testTag("car_road_noise_${level.name.lowercase()}"),
                        colors = ButtonDefaults.buttonColors(
                            containerColor = if (selected) tokens.accentSecondary else tokens.elevatedSurface,
                            contentColor = if (selected && !tokens.isLight) Color.Black else tokens.textPrimary
                        ),
                        shape = RoundedCornerShape(14.dp)
                    ) {
                        Text(level.displayName.substringBefore(" "), fontWeight = FontWeight.Bold)
                    }
                }
            }

            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        text = "Auto-Activate on Car Bluetooth",
                        style = MaterialTheme.typography.bodyMedium,
                        fontWeight = FontWeight.SemiBold,
                        color = tokens.textPrimary
                    )
                    Text(
                        text = "Detects CarPlay/Android Auto/Car Head-Unit BT automatically",
                        style = MaterialTheme.typography.labelSmall,
                        color = tokens.textMuted
                    )
                }
                Switch(
                    checked = carMode.autoActivateOnCarBluetooth,
                    onCheckedChange = { auto ->
                        onUpdateCarMode(
                            carMode.enabled,
                            carMode.roadNoiseLevel,
                            auto,
                            carMode.cabinPunchEnabled
                        )
                    }
                )
            }
        }
    }
}
