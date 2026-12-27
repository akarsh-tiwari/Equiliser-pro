package com.equiliser.dsp.ui.components

import android.content.Context
import android.os.PowerManager
import android.view.View
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.FilterChip
import androidx.compose.material3.FilterChipDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Slider
import androidx.compose.material3.SliderDefaults
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.SwitchDefaults
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import com.equiliser.dsp.BuildConfig
import com.equiliser.dsp.R
import com.equiliser.dsp.model.ActiveSessionInfo
import com.equiliser.dsp.model.AppEqProfile
import com.equiliser.dsp.model.AutoEqHeadphoneProfile
import com.equiliser.dsp.model.DspConstants
import com.equiliser.dsp.preset.AutoEqDatabase
import com.equiliser.dsp.ui.theme.AccentAmber
import com.equiliser.dsp.ui.theme.AccentEmerald
import com.equiliser.dsp.ui.theme.AppIcons
import com.equiliser.dsp.ui.theme.LocalEquiliserTokens
import com.equiliser.dsp.ui.theme.SmoothExpandableSection
import java.util.Locale
import kotlin.math.roundToInt

@OptIn(ExperimentalLayoutApi::class)
@Composable
fun DynamicsAndSpatialSection(
    preampDb: Float,
    effectivePreampDb: Float,
    autoPreamp: Boolean,
    limiterEnabled: Boolean,
    mbcEnabled: Boolean,
    bassBoostPercent: Float,
    virtualizerPercent: Float,
    activeAutoEqProfile: AutoEqHeadphoneProfile?,
    binaural3dEnabled: Boolean,
    binauralRoomSizePercent: Float,
    binauralSurroundIntensityPercent: Float,
    subBassPunchPercent: Float,
    fidelityEnhancerPercent: Float,
    nightModeEnabled: Boolean,
    karaokeVocalRemoverEnabled: Boolean = false,
    karaokeStrengthPercent: Float = 85f,
    currentLanguageTag: String = "en",
    orbit3dEnabled: Boolean,
    orbit3dSpeedHz: Float,
    orbit3dDepthPercent: Float,
    stereoBalance: Float,
    attachGlobalMix: Boolean,
    permanentBackgroundMode: Boolean,
    ultraLowBatteryMode: Boolean,
    callClarityEnabled: Boolean,
    isCallActive: Boolean,
    isBatteryUnrestricted: Boolean,
    hasReadPhoneState: Boolean,
    volumeBoostDb: Float,
    smartIdleTimeoutMinutes: Int,
    isIdleAutoSuspended: Boolean,
    bluetoothAutoPresetEnabled: Boolean,
    bluetoothBindingCount: Int,
    activeBoundBluetoothKey: String?,
    perAppEqEnabled: Boolean,
    perAppBindingCount: Int,
    activePerAppOverride: AppEqProfile?,
    activeSessions: List<ActiveSessionInfo>,
    engineStatus: String,
    onOpenAutoEqPicker: () -> Unit,
    onClearAutoEq: () -> Unit,
    onBinaural3dEnabledChange: (Boolean) -> Unit,
    onBinauralRoomSizeChange: (Float) -> Unit,
    onBinauralSurroundIntensityChange: (Float) -> Unit,
    onSubBassPunchChange: (Float) -> Unit,
    onFidelityEnhancerChange: (Float) -> Unit,
    onNightModeChange: (Boolean) -> Unit,
    onKaraokeVocalRemoverChange: (Boolean) -> Unit = {},
    onKaraokeStrengthChange: (Float) -> Unit = {},
    onSelectLanguageTag: (String) -> Unit = {},
    onOpenWhatsNew: () -> Unit = {},
    onCheckForUpdates: () -> Unit = {},
    notifyOnNewUpdates: Boolean = true,
    onToggleNotifyOnNewUpdates: (Boolean) -> Unit = {},
    onRateApp: () -> Unit = {},
    onReplayOnboarding: () -> Unit = {},
    onPreampChange: (Float) -> Unit,
    onAutoPreampChange: (Boolean) -> Unit,
    onLimiterChange: (Boolean) -> Unit,
    onMbcChange: (Boolean) -> Unit,
    onVolumeBoostChange: (Float) -> Unit,
    onBassBoostChange: (Float) -> Unit,
    onVirtualizerChange: (Float) -> Unit,
    onOrbit3dEnabledChange: (Boolean) -> Unit,
    onOrbit3dSpeedChange: (Float) -> Unit,
    onOrbit3dDepthChange: (Float) -> Unit,
    onStereoBalanceChange: (Float) -> Unit,
    onAttachGlobalMixChange: (Boolean) -> Unit,
    onPermanentBackgroundChange: (Boolean) -> Unit,
    onUltraLowBatteryChange: (Boolean) -> Unit,
    onSmartIdleTimeoutChange: (Int) -> Unit,
    onCallClarityChange: (Boolean) -> Unit,
    onRequestPhoneStatePermission: () -> Unit,
    onRequestBatteryWhitelist: () -> Unit,
    onOpenOemBatteryGuide: () -> Unit,
    onOpenBluetoothRules: () -> Unit,
    onOpenPerAppRules: () -> Unit,
    onUiTap: (View?) -> Unit = {},
    showAudioFx: Boolean = true,
    showSystem: Boolean = true,
    modifier: Modifier = Modifier
) {
    val tokens = LocalEquiliserTokens.current
    val view = LocalView.current
    val context = LocalContext.current
    val lifecycleOwner = LocalLifecycleOwner.current

    fun checkBatteryUnrestricted(): Boolean {
        val pm = context.getSystemService(Context.POWER_SERVICE) as? PowerManager
        return pm?.isIgnoringBatteryOptimizations(context.packageName) == true
    }

    var liveBatteryUnrestricted by remember(context, isBatteryUnrestricted) {
        mutableStateOf(checkBatteryUnrestricted())
    }

    DisposableEffect(lifecycleOwner, context) {
        val observer = LifecycleEventObserver { _, event ->
            if (event == Lifecycle.Event.ON_RESUME) {
                liveBatteryUnrestricted = checkBatteryUnrestricted()
            }
        }
        lifecycleOwner.lifecycle.addObserver(observer)
        onDispose { lifecycleOwner.lifecycle.removeObserver(observer) }
    }

    val effectiveBatteryUnrestricted = liveBatteryUnrestricted

    Column(
        modifier = modifier.fillMaxWidth(),
        verticalArrangement = Arrangement.spacedBy(12.dp)
    ) {
        if (showAudioFx) {
        // AutoEQ Headphone Calibration Card
        Surface(
            modifier = Modifier.fillMaxWidth(),
            color = tokens.cardSurface,
            shape = RoundedCornerShape(18.dp),
            border = BorderStroke(
                1.dp,
                if (activeAutoEqProfile != null) AccentAmber.copy(alpha = 0.6f) else tokens.borderSubtle
            )
        ) {
            Column(modifier = Modifier.padding(14.dp)) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Icon(
                            imageVector = AppIcons.Headphones,
                            contentDescription = null,
                            tint = if (activeAutoEqProfile != null) AccentAmber else tokens.accentPrimary,
                            modifier = Modifier.size(18.dp)
                        )
                        Spacer(modifier = Modifier.width(6.dp))
                        Text(
                            text = stringResource(R.string.header_autoeq),
                            style = MaterialTheme.typography.labelMedium,
                            color = tokens.textPrimary,
                            fontWeight = FontWeight.Bold
                        )
                    }
                    if (activeAutoEqProfile != null) {
                        TextButton(onClick = {
                            onUiTap(view)
                            onClearAutoEq()
                        }) {
                            Text(
                                text = "Clear",
                                style = MaterialTheme.typography.labelSmall,
                                color = tokens.textSecondary
                            )
                        }
                    }
                }

                Text(
                    text = if (activeAutoEqProfile != null) {
                        "${activeAutoEqProfile.brand} ${activeAutoEqProfile.model} (${activeAutoEqProfile.category} • Preamp ${String.format(Locale.US, "%+.1f dB", activeAutoEqProfile.preampDb)})"
                    } else {
                        "Uncalibrated (Bypass) — Pick your headphone/TWS model to apply Harman-target calibration in series before user EQ"
                    },
                    style = MaterialTheme.typography.labelSmall,
                    color = if (activeAutoEqProfile != null) AccentAmber else tokens.textMuted
                )

                Spacer(modifier = Modifier.height(10.dp))

                OutlinedButton(
                    onClick = {
                        onUiTap(view)
                        onOpenAutoEqPicker()
                    },
                    modifier = Modifier.fillMaxWidth(),
                    border = BorderStroke(1.dp, tokens.accentPrimary.copy(alpha = 0.65f)),
                    shape = RoundedCornerShape(10.dp)
                ) {
                    Icon(
                        imageVector = AppIcons.Headphones,
                        contentDescription = null,
                        tint = tokens.accentPrimary,
                        modifier = Modifier.size(16.dp)
                    )
                    Spacer(modifier = Modifier.width(6.dp))
                    Text(
                        text = if (activeAutoEqProfile != null) {
                            "Change Headphone Model (${AutoEqDatabase.profiles.size} Profiles)"
                        } else {
                            "Select Headphone / Earbud Model (${AutoEqDatabase.profiles.size} Profiles)"
                        },
                        style = MaterialTheme.typography.labelMedium,
                        color = tokens.accentPrimary,
                        fontWeight = FontWeight.Bold
                    )
                }
            }
        }

        // Spatial 3D Surround, Harmonic Suite & Night Mode Card
        Surface(
            modifier = Modifier.fillMaxWidth(),
            color = tokens.cardSurface,
            shape = RoundedCornerShape(18.dp),
            border = BorderStroke(1.dp, tokens.borderSubtle)
        ) {
            Column(modifier = Modifier.padding(14.dp)) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Icon(
                        imageVector = AppIcons.GraphicEq,
                        contentDescription = null,
                        tint = tokens.accentPrimary,
                        modifier = Modifier.size(18.dp)
                    )
                    Spacer(modifier = Modifier.width(6.dp))
                    Text(
                        text = stringResource(R.string.header_spatial_suite),
                        style = MaterialTheme.typography.labelMedium,
                        color = tokens.textPrimary,
                        fontWeight = FontWeight.Bold
                    )
                }

                Spacer(modifier = Modifier.height(8.dp))

                ToggleSettingRow(
                    title = stringResource(R.string.title_binaural_3d),
                    subtitle = stringResource(R.string.subtitle_binaural_3d),
                    checked = binaural3dEnabled,
                    onCheckedChange = {
                        onUiTap(view)
                        onBinaural3dEnabledChange(it)
                    },
                    accent = tokens.accentPrimary
                )

                SmoothExpandableSection(visible = binaural3dEnabled) {
                    Column {
                        Spacer(modifier = Modifier.height(6.dp))
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.SpaceBetween
                        ) {
                            Text("Room Acoustics Size", style = MaterialTheme.typography.bodyMedium, color = tokens.textPrimary)
                            Text("${binauralRoomSizePercent.roundToInt()}%", style = MaterialTheme.typography.labelMedium, color = tokens.accentPrimary)
                        }
                        Slider(
                            value = binauralRoomSizePercent,
                            onValueChange = onBinauralRoomSizeChange,
                            valueRange = 0f..100f,
                            colors = SliderDefaults.colors(
                                thumbColor = tokens.accentPrimary,
                                activeTrackColor = tokens.accentPrimary,
                                inactiveTrackColor = tokens.borderSubtle
                            )
                        )

                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.SpaceBetween
                        ) {
                            Text("Surround Stage Intensity", style = MaterialTheme.typography.bodyMedium, color = tokens.textPrimary)
                            Text("${binauralSurroundIntensityPercent.roundToInt()}%", style = MaterialTheme.typography.labelMedium, color = tokens.accentSecondary)
                        }
                        Slider(
                            value = binauralSurroundIntensityPercent,
                            onValueChange = onBinauralSurroundIntensityChange,
                            valueRange = 0f..100f,
                            colors = SliderDefaults.colors(
                                thumbColor = tokens.accentSecondary,
                                activeTrackColor = tokens.accentSecondary,
                                inactiveTrackColor = tokens.borderSubtle
                            )
                        )
                    }
                }

                Spacer(modifier = Modifier.height(6.dp))

                ToggleSettingRow(
                    title = stringResource(R.string.title_karaoke_mode),
                    subtitle = stringResource(R.string.subtitle_karaoke_mode),
                    checked = karaokeVocalRemoverEnabled,
                    onCheckedChange = {
                        onUiTap(view)
                        onKaraokeVocalRemoverChange(it)
                    },
                    accent = AccentAmber
                )

                SmoothExpandableSection(visible = karaokeVocalRemoverEnabled) {
                    Column {
                        Spacer(modifier = Modifier.height(4.dp))
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.SpaceBetween
                        ) {
                            Text(
                                text = stringResource(R.string.label_karaoke_strength),
                                style = MaterialTheme.typography.bodyMedium,
                                color = tokens.textPrimary
                            )
                            Text(
                                text = "${karaokeStrengthPercent.roundToInt()}%",
                                style = MaterialTheme.typography.labelMedium,
                                color = AccentAmber,
                                fontWeight = FontWeight.Bold
                            )
                        }
                        Slider(
                            value = karaokeStrengthPercent,
                            onValueChange = onKaraokeStrengthChange,
                            valueRange = 10f..100f,
                            colors = SliderDefaults.colors(
                                thumbColor = AccentAmber,
                                activeTrackColor = AccentAmber,
                                inactiveTrackColor = tokens.borderSubtle
                            )
                        )
                    }
                }

                Spacer(modifier = Modifier.height(6.dp))

                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween
                ) {
                    Text("Psychoacoustic Sub-Bass Punch", style = MaterialTheme.typography.bodyMedium, color = tokens.textPrimary)
                    Text("${subBassPunchPercent.roundToInt()}%", style = MaterialTheme.typography.labelMedium, color = tokens.accentPrimary)
                }
                Slider(
                    value = subBassPunchPercent,
                    onValueChange = onSubBassPunchChange,
                    valueRange = 0f..100f,
                    colors = SliderDefaults.colors(
                        thumbColor = tokens.accentPrimary,
                        activeTrackColor = tokens.accentPrimary,
                        inactiveTrackColor = tokens.borderSubtle
                    )
                )

                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween
                ) {
                    Text("Fidelity Harmonic Exciter", style = MaterialTheme.typography.bodyMedium, color = tokens.textPrimary)
                    Text("${fidelityEnhancerPercent.roundToInt()}%", style = MaterialTheme.typography.labelMedium, color = tokens.accentSecondary)
                }
                Slider(
                    value = fidelityEnhancerPercent,
                    onValueChange = onFidelityEnhancerChange,
                    valueRange = 0f..100f,
                    colors = SliderDefaults.colors(
                        thumbColor = tokens.accentSecondary,
                        activeTrackColor = tokens.accentSecondary,
                        inactiveTrackColor = tokens.borderSubtle
                    )
                )

                Spacer(modifier = Modifier.height(6.dp))

                ToggleSettingRow(
                    title = stringResource(R.string.title_night_mode),
                    subtitle = stringResource(R.string.subtitle_night_mode),
                    checked = nightModeEnabled,
                    onCheckedChange = {
                        onUiTap(view)
                        onNightModeChange(it)
                    },
                    accent = tokens.accentSecondary
                )
            }
        }

        // Anti-Clipping Preamp, 4-Band MBC & Lookahead Limiter
        Surface(
            modifier = Modifier.fillMaxWidth(),
            color = tokens.cardSurface,
            shape = RoundedCornerShape(18.dp),
            border = BorderStroke(1.dp, tokens.borderSubtle)
        ) {
            Column(modifier = Modifier.padding(14.dp)) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Icon(
                            imageVector = AppIcons.Shield,
                            contentDescription = null,
                            tint = tokens.accentSecondary,
                            modifier = Modifier.size(18.dp)
                        )
                        Spacer(modifier = Modifier.width(6.dp))
                        Text(
                            text = "ANTI-CLIPPING PREAMP, MBC & LIMITER",
                            style = MaterialTheme.typography.labelMedium,
                            color = tokens.textPrimary,
                            fontWeight = FontWeight.Bold
                        )
                    }
                    TextButton(onClick = { onPreampChange(0f) }) {
                        Text(
                            text = "Reset 0 dB",
                            style = MaterialTheme.typography.labelSmall,
                            color = tokens.textSecondary
                        )
                    }
                }

                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Text(
                        text = String.format(Locale.US, "Manual Trim: %+.1f dB", preampDb),
                        style = MaterialTheme.typography.bodyMedium,
                        color = tokens.textSecondary
                    )
                    Text(
                        text = String.format(Locale.US, "Net Input Gain: %+.1f dB", effectivePreampDb),
                        style = MaterialTheme.typography.labelMedium,
                        color = tokens.accentSecondary,
                        fontWeight = FontWeight.Bold
                    )
                }

                Slider(
                    value = preampDb,
                    onValueChange = { raw ->
                        val snapped = ((raw * 10f).roundToInt()) / 10f
                        onPreampChange(snapped)
                    },
                    valueRange = DspConstants.MIN_PREAMP_DB..DspConstants.MAX_PREAMP_DB,
                    colors = SliderDefaults.colors(
                        thumbColor = tokens.accentSecondary,
                        activeTrackColor = tokens.accentSecondary,
                        inactiveTrackColor = tokens.borderSubtle
                    )
                )

                ToggleSettingRow(
                    title = "Auto-Preamp Headroom Compensation",
                    subtitle = "Automatically lowers input gain by maximum boosted band to prevent digital clipping",
                    checked = autoPreamp,
                    onCheckedChange = onAutoPreampChange,
                    accent = tokens.accentSecondary
                )

                Spacer(modifier = Modifier.height(8.dp))

                ToggleSettingRow(
                    title = "4-Band Studio Multi-Band Compressor",
                    subtitle = "Tightens sub-bass (< 120 Hz) transients & preserves vocal clarity across 4 stereo bands",
                    checked = mbcEnabled,
                    onCheckedChange = onMbcChange,
                    accent = tokens.accentPrimary
                )

                Spacer(modifier = Modifier.height(8.dp))

                ToggleSettingRow(
                    title = "Studio Lookahead Limiter (-0.1 dBFS)",
                    subtitle = "5 ms lookahead window • Fast 1 ms attack • Smooth 60 ms release • 10:1 ceiling",
                    checked = limiterEnabled,
                    onCheckedChange = onLimiterChange,
                    accent = tokens.accentSecondary
                )
            }
        }

        // Volume Booster (Pre-Limiter Loudness Stage + Hardware Safety Cap)
        val isAboveSafeBoost = volumeBoostDb > DspConstants.SAFE_VOLUME_BOOST_THRESHOLD_DB
        Surface(
            modifier = Modifier.fillMaxWidth(),
            color = tokens.cardSurface,
            shape = RoundedCornerShape(18.dp),
            border = BorderStroke(
                width = 1.dp,
                color = if (isAboveSafeBoost) AccentAmber.copy(alpha = 0.7f) else tokens.borderSubtle
            )
        ) {
            Column(modifier = Modifier.padding(14.dp)) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Icon(
                            imageVector = AppIcons.VolumeUp,
                            contentDescription = null,
                            tint = if (isAboveSafeBoost) AccentAmber else tokens.accentPrimary,
                            modifier = Modifier.size(18.dp)
                        )
                        Spacer(modifier = Modifier.width(6.dp))
                        Text(
                            text = "VOLUME BOOSTER (HARDWARE SAFETY CAP)",
                            style = MaterialTheme.typography.labelMedium,
                            color = tokens.textPrimary,
                            fontWeight = FontWeight.Bold
                        )
                    }
                    Text(
                        text = if (volumeBoostDb <= 0.05f) {
                            "OFF"
                        } else {
                            String.format(Locale.US, "+%.1f dB", volumeBoostDb)
                        },
                        style = MaterialTheme.typography.labelMedium,
                        color = if (isAboveSafeBoost) AccentAmber else tokens.accentPrimary,
                        fontWeight = FontWeight.Bold
                    )
                }

                Spacer(modifier = Modifier.height(4.dp))
                Text(
                    text = if (isAboveSafeBoost) {
                        "High boost active (+12.0 dB hard cap) • Mandatory -0.2 dBFS brickwall limiter & speaker excursion guard engaged"
                    } else {
                        "Clean pre-limiter loudness stage (Safe <= +6.0 dB • Hard cap +12.0 dB prevents coil & hearing clipping)"
                    },
                    style = MaterialTheme.typography.labelSmall,
                    color = if (isAboveSafeBoost) AccentAmber else tokens.textMuted
                )

                Slider(
                    value = volumeBoostDb,
                    onValueChange = { raw ->
                        val snapped = ((raw * 10f).roundToInt()) / 10f
                        onVolumeBoostChange(snapped)
                    },
                    valueRange = 0f..DspConstants.MAX_VOLUME_BOOST_DB,
                    colors = SliderDefaults.colors(
                        thumbColor = if (isAboveSafeBoost) AccentAmber else tokens.accentPrimary,
                        activeTrackColor = if (isAboveSafeBoost) AccentAmber else tokens.accentPrimary,
                        inactiveTrackColor = tokens.borderSubtle
                    )
                )

                FlowRow(
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                    verticalArrangement = Arrangement.spacedBy(4.dp)
                ) {
                    listOf(0f to "Off", 3f to "+3 dB", 6f to "+6 dB Safe", 9f to "+9 dB", 12f to "+12 dB Max").forEach { (db, lbl) ->
                        val selected = kotlin.math.abs(volumeBoostDb - db) < 0.25f
                        val isHigh = db > DspConstants.SAFE_VOLUME_BOOST_THRESHOLD_DB
                        FilterChip(
                            selected = selected,
                            onClick = {
                                onUiTap(view)
                                onVolumeBoostChange(db)
                            },
                            label = { Text(lbl, style = MaterialTheme.typography.labelSmall) },
                            colors = FilterChipDefaults.filterChipColors(
                                selectedContainerColor = (if (isHigh) AccentAmber else tokens.accentPrimary).copy(alpha = 0.20f),
                                selectedLabelColor = if (isHigh) AccentAmber else tokens.accentPrimary,
                                containerColor = tokens.elevatedSurface,
                                labelColor = tokens.textSecondary
                            )
                        )
                    }
                }
            }
        }

        // Smart Automation: Bluetooth Auto-Preset & Per-App EQ Profiles
        Surface(
            modifier = Modifier.fillMaxWidth(),
            color = tokens.cardSurface,
            shape = RoundedCornerShape(18.dp),
            border = BorderStroke(
                width = 1.dp,
                color = if (activePerAppOverride != null || activeBoundBluetoothKey != null) {
                    AccentEmerald.copy(alpha = 0.6f)
                } else {
                    tokens.borderSubtle
                }
            )
        ) {
            Column(modifier = Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Icon(
                            imageVector = AppIcons.BluetoothAudio,
                            contentDescription = null,
                            tint = tokens.accentPrimary,
                            modifier = Modifier.size(18.dp)
                        )
                        Spacer(modifier = Modifier.width(6.dp))
                        Text(
                            text = "SMART AUTOMATION: BLUETOOTH & PER-APP EQ",
                            style = MaterialTheme.typography.labelMedium,
                            color = tokens.textPrimary,
                            fontWeight = FontWeight.Bold
                        )
                    }
                }

                Text(
                    text = buildString {
                        append("Bluetooth Rules: $bluetoothBindingCount")
                        if (activeBoundBluetoothKey != null) append(" (Active)")
                        append(" • Per-App Rules: $perAppBindingCount")
                        if (activePerAppOverride != null) append(" (Live: ${activePerAppOverride.appName})")
                    },
                    style = MaterialTheme.typography.labelSmall,
                    color = if (activePerAppOverride != null || activeBoundBluetoothKey != null) AccentEmerald else tokens.textSecondary
                )

                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    OutlinedButton(
                        onClick = {
                            onUiTap(view)
                            onOpenBluetoothRules()
                        },
                        modifier = Modifier.weight(1f),
                        border = BorderStroke(
                            1.dp,
                            if (bluetoothAutoPresetEnabled) tokens.accentPrimary.copy(alpha = 0.7f) else tokens.borderSubtle
                        ),
                        shape = RoundedCornerShape(10.dp)
                    ) {
                        Icon(
                            imageVector = AppIcons.BluetoothAudio,
                            contentDescription = null,
                            tint = tokens.accentPrimary,
                            modifier = Modifier.size(15.dp)
                        )
                        Spacer(Modifier.width(5.dp))
                        Text(
                            text = "BT Auto (${bluetoothBindingCount})",
                            style = MaterialTheme.typography.labelSmall,
                            color = tokens.accentPrimary,
                            fontWeight = FontWeight.Bold
                        )
                    }

                    OutlinedButton(
                        onClick = {
                            onUiTap(view)
                            onOpenPerAppRules()
                        },
                        modifier = Modifier.weight(1f),
                        border = BorderStroke(
                            1.dp,
                            if (perAppEqEnabled) tokens.accentSecondary.copy(alpha = 0.7f) else tokens.borderSubtle
                        ),
                        shape = RoundedCornerShape(10.dp)
                    ) {
                        Icon(
                            imageVector = AppIcons.Apps,
                            contentDescription = null,
                            tint = tokens.accentSecondary,
                            modifier = Modifier.size(15.dp)
                        )
                        Spacer(Modifier.width(5.dp))
                        Text(
                            text = "Per-App (${perAppBindingCount})",
                            style = MaterialTheme.typography.labelSmall,
                            color = tokens.accentSecondary,
                            fontWeight = FontWeight.Bold
                        )
                    }
                }
            }
        }

        // Sub-Bass Shelf, Stereo Widener & 8D Orbit
        Surface(
            modifier = Modifier.fillMaxWidth(),
            color = tokens.cardSurface,
            shape = RoundedCornerShape(18.dp),
            border = BorderStroke(1.dp, tokens.borderSubtle)
        ) {
            Column(modifier = Modifier.padding(14.dp)) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Icon(
                        imageVector = AppIcons.Tune,
                        contentDescription = null,
                        tint = tokens.accentPrimary,
                        modifier = Modifier.size(18.dp)
                    )
                    Spacer(modifier = Modifier.width(6.dp))
                    Text(
                        text = "SUB-BASS SHELF, STEREO STAGE & 8D ORBIT",
                        style = MaterialTheme.typography.labelMedium,
                        color = tokens.textPrimary,
                        fontWeight = FontWeight.Bold
                    )
                }

                Spacer(modifier = Modifier.height(10.dp))

                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween
                ) {
                    Text(
                        text = "Sub-Bass Low-Shelf (< 90 Hz)",
                        style = MaterialTheme.typography.bodyMedium,
                        color = tokens.textPrimary
                    )
                    Text(
                        text = String.format(
                            Locale.US,
                            "%d%% (+%.1f dB)",
                            bassBoostPercent.roundToInt(),
                            (bassBoostPercent / 100f) * 7.5f
                        ),
                        style = MaterialTheme.typography.labelMedium,
                        color = tokens.accentPrimary
                    )
                }
                Slider(
                    value = bassBoostPercent,
                    onValueChange = onBassBoostChange,
                    valueRange = 0f..100f,
                    colors = SliderDefaults.colors(
                        thumbColor = tokens.accentPrimary,
                        activeTrackColor = tokens.accentPrimary,
                        inactiveTrackColor = tokens.borderSubtle
                    )
                )

                Spacer(modifier = Modifier.height(4.dp))

                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween
                ) {
                    Text(
                        text = "Virtualizer / Stereo Widener",
                        style = MaterialTheme.typography.bodyMedium,
                        color = tokens.textPrimary
                    )
                    Text(
                        text = "${virtualizerPercent.roundToInt()}%",
                        style = MaterialTheme.typography.labelMedium,
                        color = tokens.accentSecondary
                    )
                }
                Slider(
                    value = virtualizerPercent,
                    onValueChange = onVirtualizerChange,
                    valueRange = 0f..100f,
                    colors = SliderDefaults.colors(
                        thumbColor = tokens.accentSecondary,
                        activeTrackColor = tokens.accentSecondary,
                        inactiveTrackColor = tokens.borderSubtle
                    )
                )

                Spacer(modifier = Modifier.height(6.dp))

                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Column(modifier = Modifier.weight(1f)) {
                        Text(
                            text = "8D / 3D Ear-to-Ear Orbit Audio",
                            style = MaterialTheme.typography.bodyMedium,
                            color = if (orbit3dEnabled) tokens.accentPrimary else tokens.textPrimary,
                            fontWeight = FontWeight.SemiBold
                        )
                        Text(
                            text = "Rotates sound smoothly Left to Right on speakers, earphones & wired audio",
                            style = MaterialTheme.typography.labelSmall,
                            color = tokens.textSecondary
                        )
                    }
                    Switch(
                        checked = orbit3dEnabled,
                        onCheckedChange = {
                            onUiTap(view)
                            onOrbit3dEnabledChange(it)
                        },
                        colors = SwitchDefaults.colors(
                            checkedThumbColor = if (tokens.isLight) Color.White else Color.Black,
                            checkedTrackColor = tokens.accentPrimary,
                            uncheckedThumbColor = tokens.textSecondary,
                            uncheckedTrackColor = tokens.elevatedSurface,
                            uncheckedBorderColor = tokens.borderSubtle
                        )
                    )
                }

                if (orbit3dEnabled) {
                    Spacer(modifier = Modifier.height(6.dp))
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween
                    ) {
                        Text("3D Orbit Speed", style = MaterialTheme.typography.bodyMedium, color = tokens.textPrimary)
                        Text(
                            text = String.format(Locale.US, "%.2f Hz (%.1fs/spin)", orbit3dSpeedHz, 1f / orbit3dSpeedHz.coerceAtLeast(0.05f)),
                            style = MaterialTheme.typography.labelMedium,
                            color = tokens.accentPrimary
                        )
                    }
                    Slider(
                        value = orbit3dSpeedHz,
                        onValueChange = onOrbit3dSpeedChange,
                        valueRange = 0.05f..0.50f,
                        colors = SliderDefaults.colors(
                            thumbColor = tokens.accentPrimary,
                            activeTrackColor = tokens.accentPrimary,
                            inactiveTrackColor = tokens.borderSubtle
                        )
                    )

                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween
                    ) {
                        Text("3D Orbit Depth / Sweep", style = MaterialTheme.typography.bodyMedium, color = tokens.textPrimary)
                        Text("${orbit3dDepthPercent.roundToInt()}%", style = MaterialTheme.typography.labelMedium, color = tokens.accentSecondary)
                    }
                    Slider(
                        value = orbit3dDepthPercent,
                        onValueChange = onOrbit3dDepthChange,
                        valueRange = 15f..100f,
                        colors = SliderDefaults.colors(
                            thumbColor = tokens.accentSecondary,
                            activeTrackColor = tokens.accentSecondary,
                            inactiveTrackColor = tokens.borderSubtle
                        )
                    )
                }

                Spacer(modifier = Modifier.height(4.dp))
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween
                ) {
                    Text("L / R Ear Balance", style = MaterialTheme.typography.bodyMedium, color = tokens.textPrimary)
                    val balLabel = when {
                        stereoBalance < -2f -> "Left ${(-stereoBalance).roundToInt()}%"
                        stereoBalance > 2f -> "Right ${stereoBalance.roundToInt()}%"
                        else -> "Center"
                    }
                    Text(balLabel, style = MaterialTheme.typography.labelMedium, color = tokens.textSecondary)
                }
                Slider(
                    value = stereoBalance,
                    onValueChange = onStereoBalanceChange,
                    valueRange = -100f..100f,
                    colors = SliderDefaults.colors(
                        thumbColor = tokens.accentPrimary,
                        activeTrackColor = tokens.accentPrimary,
                        inactiveTrackColor = tokens.borderSubtle
                    )
                )
            }
        }

        }

        if (showSystem) {
        // Call Clarity & Voice Communication DSP Card
        Surface(
            modifier = Modifier.fillMaxWidth(),
            color = tokens.cardSurface,
            shape = RoundedCornerShape(18.dp),
            border = BorderStroke(
                width = 1.dp,
                color = if (isCallActive) tokens.accentSecondary else tokens.borderSubtle
            )
        ) {
            Column(modifier = Modifier.padding(14.dp)) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Icon(
                            imageVector = AppIcons.Call,
                            contentDescription = null,
                            tint = if (callClarityEnabled) tokens.accentSecondary else tokens.accentPrimary,
                            modifier = Modifier.size(18.dp)
                        )
                        Spacer(modifier = Modifier.width(6.dp))
                        Text(
                            text = "CALL CLARITY & VOICE DSP",
                            style = MaterialTheme.typography.labelMedium,
                            color = tokens.textPrimary,
                            fontWeight = FontWeight.Bold
                        )
                    }
                    Text(
                        text = when {
                            isCallActive && callClarityEnabled -> "ACTIVE IN CALL"
                            callClarityEnabled -> "ARMED • AUTO"
                            else -> "OFF"
                        },
                        style = MaterialTheme.typography.labelSmall,
                        color = if (isCallActive && callClarityEnabled) Color(0xFF00E676) else if (callClarityEnabled) tokens.accentSecondary else tokens.textMuted,
                        fontWeight = FontWeight.Bold
                    )
                }

                Spacer(modifier = Modifier.height(8.dp))

                ToggleSettingRow(
                    title = "Call Clarity & Voice Boost Mode",
                    subtitle = "Detects cellular & VoIP calls, cuts rumble <150 Hz, boosts speech 1–4 kHz with gentle MBC + limiter, and restores music preset cleanly after call",
                    checked = callClarityEnabled,
                    onCheckedChange = {
                        onUiTap(view)
                        onCallClarityChange(it)
                    },
                    accent = tokens.accentSecondary
                )

                if (callClarityEnabled && !hasReadPhoneState) {
                    Spacer(modifier = Modifier.height(8.dp))
                    OutlinedButton(
                        onClick = {
                            onUiTap(view)
                            onRequestPhoneStatePermission()
                        },
                        modifier = Modifier.fillMaxWidth(),
                        border = BorderStroke(1.dp, tokens.accentSecondary.copy(alpha = 0.6f)),
                        shape = RoundedCornerShape(10.dp)
                    ) {
                        Icon(AppIcons.Call, contentDescription = null, tint = tokens.accentSecondary, modifier = Modifier.size(15.dp))
                        Spacer(Modifier.width(6.dp))
                        Text(
                            text = "Enable Telephony Call-State Trigger (Optional)",
                            style = MaterialTheme.typography.labelSmall,
                            color = tokens.accentSecondary,
                            fontWeight = FontWeight.Bold
                        )
                    }
                }
            }
        }

        // Silent Background Persistence & Idle Suspend Card
        Surface(
            modifier = Modifier.fillMaxWidth(),
            color = tokens.cardSurface,
            shape = RoundedCornerShape(18.dp),
            border = BorderStroke(1.dp, tokens.borderSubtle)
        ) {
            Column(modifier = Modifier.padding(14.dp)) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Icon(
                            imageVector = AppIcons.VisibilityOff,
                            contentDescription = null,
                            tint = tokens.accentPrimary,
                            modifier = Modifier.size(18.dp)
                        )
                        Spacer(modifier = Modifier.width(6.dp))
                        Text(
                            text = stringResource(R.string.header_background_battery),
                            style = MaterialTheme.typography.labelMedium,
                            color = tokens.textPrimary,
                            fontWeight = FontWeight.Bold
                        )
                    }
                    Text(
                        text = when {
                            permanentBackgroundMode && ultraLowBatteryMode -> "SILENT • 0% IDLE"
                            permanentBackgroundMode -> "SILENT BG ON"
                            else -> "STOP ON SWIPE"
                        },
                        style = MaterialTheme.typography.labelSmall,
                        color = if (permanentBackgroundMode) tokens.accentSecondary else tokens.accentPrimary,
                        fontWeight = FontWeight.Bold
                    )
                }

                Spacer(modifier = Modifier.height(8.dp))

                ToggleSettingRow(
                    title = "Keep EQ Active After Closing from Recents",
                    subtitle = if (permanentBackgroundMode) {
                        "ON: Silently keeps DynamicsProcessing attached in background with 0 status bar/shade notifications"
                    } else {
                        "OFF: Removing Equiliser from Recents stops DSP engine • Zero notifications"
                    },
                    checked = permanentBackgroundMode,
                    onCheckedChange = {
                        onUiTap(view)
                        onPermanentBackgroundChange(it)
                    },
                    accent = tokens.accentSecondary
                )

                Spacer(modifier = Modifier.height(8.dp))

                ToggleSettingRow(
                    title = "Ultra-Low Battery Idle Suspend (0.0%)",
                    subtitle = "Event-driven AudioPlaybackCallback instantly suspends DSP, visualizers & edge overlays when audio pauses",
                    checked = ultraLowBatteryMode,
                    onCheckedChange = {
                        onUiTap(view)
                        onUltraLowBatteryChange(it)
                    },
                    accent = tokens.accentSecondary
                )

                Spacer(modifier = Modifier.height(8.dp))

                ToggleSettingRow(
                    title = "Global Output Mix (Session ID 0)",
                    subtitle = "Processes system media players alongside private player sessions",
                    checked = attachGlobalMix,
                    onCheckedChange = {
                        onUiTap(view)
                        onAttachGlobalMixChange(it)
                    },
                    accent = tokens.accentPrimary
                )

                Spacer(modifier = Modifier.height(10.dp))

                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Icon(
                            imageVector = AppIcons.Timer,
                            contentDescription = null,
                            tint = if (isIdleAutoSuspended) AccentAmber else tokens.accentPrimary,
                            modifier = Modifier.size(16.dp)
                        )
                        Spacer(Modifier.width(6.dp))
                        Text(
                            text = "Smart DSP Auto-Off Idle Timeout",
                            style = MaterialTheme.typography.bodyMedium,
                            color = tokens.textPrimary,
                            fontWeight = FontWeight.Medium
                        )
                    }
                    if (isIdleAutoSuspended) {
                        Text(
                            text = "AUTO-SUSPENDED",
                            style = MaterialTheme.typography.labelSmall,
                            color = AccentAmber,
                            fontWeight = FontWeight.Bold
                        )
                    }
                }
                Text(
                    text = if (smartIdleTimeoutMinutes > 0) {
                        "Suspends DSP completely after ${smartIdleTimeoutMinutes}m continuous silence; resumes instantly when audio restarts"
                    } else {
                        "Timer disabled — DSP remains continuously armed"
                    },
                    style = MaterialTheme.typography.labelSmall,
                    color = tokens.textMuted
                )
                Spacer(modifier = Modifier.height(6.dp))
                FlowRow(
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                    verticalArrangement = Arrangement.spacedBy(4.dp)
                ) {
                    DspConstants.IDLE_TIMEOUT_OPTIONS_MINUTES.forEach { mins ->
                        val selected = smartIdleTimeoutMinutes == mins
                        FilterChip(
                            selected = selected,
                            onClick = {
                                onUiTap(view)
                                onSmartIdleTimeoutChange(mins)
                            },
                            label = {
                                Text(
                                    text = if (mins == 0) "Off" else "${mins}m",
                                    style = MaterialTheme.typography.labelSmall
                                )
                            },
                            colors = FilterChipDefaults.filterChipColors(
                                selectedContainerColor = tokens.accentPrimary.copy(alpha = 0.18f),
                                selectedLabelColor = tokens.accentPrimary,
                                containerColor = tokens.elevatedSurface,
                                labelColor = tokens.textSecondary
                            )
                        )
                    }
                }

                Spacer(modifier = Modifier.height(10.dp))

                if (!effectiveBatteryUnrestricted) {
                    Surface(
                        modifier = Modifier.fillMaxWidth(),
                        color = Color(0xFF141005),
                        shape = RoundedCornerShape(12.dp),
                        border = BorderStroke(1.dp, AccentAmber.copy(alpha = 0.55f))
                    ) {
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(10.dp),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Column(modifier = Modifier.weight(1f).padding(end = 8.dp)) {
                                Text(
                                    text = "Grant Unrestricted Background Permission",
                                    style = MaterialTheme.typography.bodyMedium,
                                    color = AccentAmber,
                                    fontWeight = FontWeight.SemiBold
                                )
                                Text(
                                    text = "Prevent OEM battery savers (Moto/Xiaomi/Samsung) from killing DSP service",
                                    style = MaterialTheme.typography.labelSmall,
                                    color = Color(0xFFE0C890)
                                )
                            }
                            Button(
                                onClick = {
                                    onUiTap(view)
                                    onRequestBatteryWhitelist()
                                },
                                colors = ButtonDefaults.buttonColors(
                                    containerColor = AccentAmber,
                                    contentColor = Color.Black
                                ),
                                shape = RoundedCornerShape(8.dp)
                            ) {
                                Icon(AppIcons.Bolt, contentDescription = null, modifier = Modifier.size(14.dp))
                                Spacer(modifier = Modifier.width(3.dp))
                                Text(
                                    text = "Allow",
                                    style = MaterialTheme.typography.labelSmall,
                                    fontWeight = FontWeight.Bold
                                )
                            }
                        }
                    }

                    Spacer(modifier = Modifier.height(10.dp))
                }

                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween
                ) {
                    Text(
                        text = "ACTIVE ATTACHED AUDIO STREAMS (${activeSessions.size})",
                        style = MaterialTheme.typography.labelSmall,
                        color = tokens.textMuted
                    )
                    Text(
                        text = engineStatus,
                        style = MaterialTheme.typography.labelSmall,
                        color = tokens.accentSecondary
                    )
                }
                Spacer(modifier = Modifier.height(6.dp))

                if (activeSessions.isEmpty()) {
                    Text(
                        text = if (ultraLowBatteryMode) {
                            "Idle sleep active (0.0% DSP draw until playback starts)"
                        } else {
                            "No active DSP sessions attached right now."
                        },
                        style = MaterialTheme.typography.bodyMedium,
                        color = tokens.textMuted
                    )
                } else {
                    FlowRow(
                        horizontalArrangement = Arrangement.spacedBy(6.dp),
                        verticalArrangement = Arrangement.spacedBy(6.dp)
                    ) {
                        activeSessions.forEach { session ->
                            Box(
                                modifier = Modifier
                                    .background(
                                        color = tokens.elevatedSurface,
                                        shape = RoundedCornerShape(8.dp)
                                    )
                                    .padding(horizontal = 9.dp, vertical = 5.dp)
                            ) {
                                Text(
                                    text = if (session.isGlobalMix) {
                                        "Session 0 • System Global Mix"
                                    } else {
                                        "Session ${session.sessionId} • ${session.packageName}"
                                    },
                                    style = MaterialTheme.typography.labelSmall,
                                    color = if (session.isGlobalMix) tokens.accentPrimary else tokens.accentSecondary
                                )
                            }
                        }
                    }
                }
            }
        }

        // Language Switcher (English / हिंदी), Wear OS Bridge & About (v1.0.5) Card
        Surface(
            modifier = Modifier.fillMaxWidth(),
            color = tokens.cardSurface,
            shape = RoundedCornerShape(18.dp),
            border = BorderStroke(1.dp, tokens.borderSubtle)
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
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Icon(
                            imageVector = AppIcons.AutoAwesome,
                            contentDescription = null,
                            tint = tokens.accentPrimary,
                            modifier = Modifier.size(18.dp)
                        )
                        Spacer(modifier = Modifier.width(6.dp))
                        Text(
                            text = stringResource(R.string.header_language_about),
                            style = MaterialTheme.typography.labelMedium,
                            color = tokens.textPrimary,
                            fontWeight = FontWeight.Bold
                        )
                    }
                    Surface(
                        color = tokens.accentPrimary.copy(alpha = 0.14f),
                        shape = RoundedCornerShape(50),
                        border = BorderStroke(1.dp, tokens.accentPrimary.copy(alpha = 0.45f))
                    ) {
                        Text(
                            text = stringResource(
                                R.string.label_version_format,
                                BuildConfig.VERSION_NAME,
                                BuildConfig.VERSION_CODE
                            ),
                            style = MaterialTheme.typography.labelSmall,
                            color = tokens.accentPrimary,
                            fontWeight = FontWeight.Bold,
                            modifier = Modifier.padding(horizontal = 8.dp, vertical = 3.dp)
                        )
                    }
                }

                Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                    Text(
                        text = stringResource(R.string.title_app_language),
                        style = MaterialTheme.typography.bodyMedium,
                        color = tokens.textPrimary,
                        fontWeight = FontWeight.SemiBold
                    )
                    Text(
                        text = stringResource(R.string.subtitle_app_language),
                        style = MaterialTheme.typography.labelSmall,
                        color = tokens.textMuted
                    )
                    Spacer(modifier = Modifier.height(2.dp))
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        val isEnglish = currentLanguageTag != "hi"
                        FilterChip(
                            selected = isEnglish,
                            onClick = {
                                onUiTap(view)
                                onSelectLanguageTag("en")
                            },
                            label = {
                                Text(
                                    text = stringResource(R.string.lang_english),
                                    style = MaterialTheme.typography.labelMedium,
                                    fontWeight = FontWeight.Bold
                                )
                            },
                            modifier = Modifier.weight(1f),
                            colors = FilterChipDefaults.filterChipColors(
                                selectedContainerColor = tokens.accentPrimary.copy(alpha = 0.20f),
                                selectedLabelColor = tokens.accentPrimary,
                                containerColor = tokens.elevatedSurface,
                                labelColor = tokens.textSecondary
                            )
                        )
                        FilterChip(
                            selected = !isEnglish,
                            onClick = {
                                onUiTap(view)
                                onSelectLanguageTag("hi")
                            },
                            label = {
                                Text(
                                    text = stringResource(R.string.lang_hindi),
                                    style = MaterialTheme.typography.labelMedium,
                                    fontWeight = FontWeight.Bold
                                )
                            },
                            modifier = Modifier.weight(1f),
                            colors = FilterChipDefaults.filterChipColors(
                                selectedContainerColor = tokens.accentSecondary.copy(alpha = 0.20f),
                                selectedLabelColor = tokens.accentSecondary,
                                containerColor = tokens.elevatedSurface,
                                labelColor = tokens.textSecondary
                            )
                        )
                    }
                }

                Surface(
                    modifier = Modifier.fillMaxWidth(),
                    color = tokens.elevatedSurface,
                    shape = RoundedCornerShape(12.dp),
                    border = BorderStroke(1.dp, tokens.borderSubtle)
                ) {
                    Column(
                        modifier = Modifier.padding(10.dp),
                        verticalArrangement = Arrangement.spacedBy(4.dp)
                    ) {
                        Text(
                            text = "Equiliser Pro " + stringResource(
                                R.string.label_version_format,
                                BuildConfig.VERSION_NAME,
                                BuildConfig.VERSION_CODE
                            ),
                            style = MaterialTheme.typography.bodyMedium,
                            color = tokens.textPrimary,
                            fontWeight = FontWeight.Bold
                        )
                        Text(
                            text = stringResource(R.string.label_compat_badge),
                            style = MaterialTheme.typography.labelSmall,
                            color = AccentEmerald,
                            fontWeight = FontWeight.SemiBold
                        )
                        Text(
                            text = stringResource(R.string.label_wear_bridge),
                            style = MaterialTheme.typography.labelSmall,
                            color = tokens.textSecondary
                        )
                    }
                }

                ToggleSettingRow(
                    title = stringResource(R.string.title_notify_updates),
                    subtitle = stringResource(R.string.subtitle_notify_updates),
                    checked = notifyOnNewUpdates,
                    onCheckedChange = {
                        onUiTap(view)
                        onToggleNotifyOnNewUpdates(it)
                    },
                    accent = AccentEmerald
                )

                FlowRow(
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    verticalArrangement = Arrangement.spacedBy(6.dp)
                ) {
                    OutlinedButton(
                        onClick = {
                            onUiTap(view)
                            onOpenWhatsNew()
                        },
                        border = BorderStroke(1.dp, tokens.accentPrimary.copy(alpha = 0.65f)),
                        shape = RoundedCornerShape(10.dp)
                    ) {
                        Text(
                            text = stringResource(R.string.btn_whats_new),
                            style = MaterialTheme.typography.labelSmall,
                            color = tokens.accentPrimary,
                            fontWeight = FontWeight.Bold
                        )
                    }
                    OutlinedButton(
                        onClick = {
                            onUiTap(view)
                            onCheckForUpdates()
                        },
                        border = BorderStroke(1.dp, AccentEmerald.copy(alpha = 0.65f)),
                        shape = RoundedCornerShape(10.dp)
                    ) {
                        Icon(AppIcons.Shield, contentDescription = null, tint = AccentEmerald, modifier = Modifier.size(14.dp))
                        Spacer(Modifier.width(4.dp))
                        Text(
                            text = stringResource(R.string.btn_check_updates),
                            style = MaterialTheme.typography.labelSmall,
                            color = AccentEmerald,
                            fontWeight = FontWeight.Bold
                        )
                    }
                    OutlinedButton(
                        onClick = {
                            onUiTap(view)
                            onRateApp()
                        },
                        border = BorderStroke(1.dp, AccentAmber.copy(alpha = 0.65f)),
                        shape = RoundedCornerShape(10.dp)
                    ) {
                        Icon(AppIcons.Star, contentDescription = null, tint = AccentAmber, modifier = Modifier.size(14.dp))
                        Spacer(Modifier.width(4.dp))
                        Text(
                            text = stringResource(R.string.btn_rate_app),
                            style = MaterialTheme.typography.labelSmall,
                            color = AccentAmber,
                            fontWeight = FontWeight.Bold
                        )
                    }
                    OutlinedButton(
                        onClick = {
                            onUiTap(view)
                            onReplayOnboarding()
                        },
                        border = BorderStroke(1.dp, tokens.borderSubtle),
                        shape = RoundedCornerShape(10.dp)
                    ) {
                        Text(
                            text = stringResource(R.string.btn_replay_onboarding),
                            style = MaterialTheme.typography.labelSmall,
                            color = tokens.textSecondary
                        )
                    }
                }
            }
        }
        }
    }
}

@Composable
private fun ToggleSettingRow(
    title: String,
    subtitle: String,
    checked: Boolean,
    onCheckedChange: (Boolean) -> Unit,
    accent: Color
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
                style = MaterialTheme.typography.bodyMedium,
                color = tokens.textPrimary,
                fontWeight = FontWeight.Medium
            )
            Text(
                text = subtitle,
                style = MaterialTheme.typography.labelSmall,
                color = tokens.textMuted
            )
        }
        Switch(
            checked = checked,
            onCheckedChange = onCheckedChange,
            colors = SwitchDefaults.colors(
                checkedThumbColor = if (tokens.isLight) Color.White else Color.Black,
                checkedTrackColor = accent,
                uncheckedThumbColor = tokens.textSecondary,
                uncheckedTrackColor = tokens.elevatedSurface,
                uncheckedBorderColor = tokens.borderSubtle
            )
        )
    }
}
