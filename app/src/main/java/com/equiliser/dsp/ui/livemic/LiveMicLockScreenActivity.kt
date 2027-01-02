package com.equiliser.dsp.ui.livemic

import android.os.Bundle
import android.view.KeyEvent
import android.view.WindowManager
import androidx.activity.SystemBarStyle
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.appcompat.app.AppCompatActivity
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.equiliser.dsp.EquiliserApp
import com.equiliser.dsp.audio.mic.LiveMicPreset
import com.equiliser.dsp.audio.mic.SystemVolumeState
import com.equiliser.dsp.service.LiveMicForegroundService
import com.equiliser.dsp.ui.theme.AccentCoralRed
import com.equiliser.dsp.ui.theme.AccentEmerald
import com.equiliser.dsp.ui.theme.AppIcons
import com.equiliser.dsp.ui.theme.EquiliserTheme
import java.util.Locale

/**
 * Full-screen Lock-Screen Overlay HUD triggered when the user presses Volume Up/Down while locked
 * (or taps HUD from the persistent Live Mic notification).
 * Uses `dispatchKeyEvent` so hardware Volume Up/Down ALWAYS responds and triggers smooth spring
 * HUD animations whether controlling STREAM_MUSIC volume or Mic Trigger mode.
 */
class LiveMicLockScreenActivity : AppCompatActivity() {

    private val liveMic by lazy { (application as EquiliserApp).liveMicController }

    override fun onCreate(savedInstanceState: Bundle?) {
        setShowWhenLocked(true)
        setTurnScreenOn(true)
        window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)

        super.onCreate(savedInstanceState)

        runCatching {
            enableEdgeToEdge(
                statusBarStyle = SystemBarStyle.dark(android.graphics.Color.TRANSPARENT),
                navigationBarStyle = SystemBarStyle.dark(android.graphics.Color.TRANSPARENT)
            )
        }

        setContent {
            val micState by liveMic.state.collectAsStateWithLifecycle()
            val telemetry by liveMic.telemetry.collectAsStateWithLifecycle()
            val volumeState by liveMic.volumeState.collectAsStateWithLifecycle()
            val isOnAir = micState.isLive && !micState.isMuted

            DisposableEffect(liveMic) {
                liveMic.volumeObserver.start()
                onDispose { }
            }

            LaunchedEffect(isOnAir) {
                if (isOnAir) {
                    window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
                } else {
                    window.clearFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
                }
            }

            val actualIn = micState.routeInfo.actualInputDeviceName.ifBlank { micState.routeInfo.inputDeviceName }
            val actualOut = micState.routeInfo.actualOutputDeviceName.ifBlank { micState.routeInfo.outputDeviceName }

            EquiliserTheme {
                LockScreenHudContent(
                    isOnAir = isOnAir,
                    isLive = micState.isLive,
                    isRecording = micState.isRecording,
                    activePreset = micState.activePreset,
                    routeSummary = "Mic: $actualIn  ➜  Out: $actualOut",
                    routeVerified = micState.routeInfo.isRouteVerified,
                    safetyWarning = micState.safetyWarningActive,
                    volumeTriggerEnabled = micState.volumeTriggerEnabled,
                    volumeState = volumeState,
                    latencyMs = telemetry.latencyMs,
                    agcBoostDb = telemetry.agcBoostDb,
                    outputRms = telemetry.outputRms,
                    outputPeak = telemetry.outputPeak,
                    isSpeaking = telemetry.isHumanSpeaking,
                    spectrum16 = telemetry.spectrum16,
                    howlingDetected = telemetry.howlingDetected,
                    activeNotches = telemetry.activeNotches,
                    onVolumePercentChange = { pct ->
                        liveMic.setSystemVolumePercent(pct, showSystemUi = false)
                    },
                    onToggleVolumeMute = {
                        if (volumeState.isMuted) {
                            liveMic.volumeObserver.setVolumePercent(0.5f, showSystemUi = true)
                        } else {
                            liveMic.volumeObserver.setVolumeIndex(0, showSystemUi = true)
                        }
                    },
                    onToggleMic = {
                        if (isOnAir) {
                            liveMic.setMuted(true, triggerHaptic = true)
                        } else {
                            LiveMicForegroundService.startLiveService(this@LiveMicLockScreenActivity)
                        }
                    },
                    onSelectPreset = { liveMic.selectPreset(it) },
                    onPanicMute = { liveMic.triggerPanicMute() },
                    onStopAndDismiss = {
                        liveMic.stopLive(triggerHaptic = true)
                        LiveMicForegroundService.stopService(this@LiveMicLockScreenActivity)
                        finish()
                    },
                    onDismissOnly = { finish() }
                )
            }
        }
    }

    override fun dispatchKeyEvent(event: KeyEvent): Boolean {
        val keyCode = event.keyCode
        if (keyCode == KeyEvent.KEYCODE_VOLUME_UP || keyCode == KeyEvent.KEYCODE_VOLUME_DOWN) {
            val direction = if (keyCode == KeyEvent.KEYCODE_VOLUME_UP) 1 else -1
            if (liveMic.shouldInterceptVolumeKeys) {
                if (event.action == KeyEvent.ACTION_DOWN) {
                    liveMic.notifyVolumeKeyPulse(direction)
                    if (direction > 0) {
                        liveMic.startLive(triggerHaptic = true)
                    } else {
                        liveMic.stopLive(triggerHaptic = true)
                        LiveMicForegroundService.stopService(this)
                    }
                }
                return true
            } else {
                // Default mode: adjust STREAM_MUSIC smoothly + show system HUD + trigger spring pulse animation.
                if (event.action == KeyEvent.ACTION_DOWN) {
                    liveMic.adjustSystemVolume(direction, showSystemUi = true)
                    liveMic.notifyVolumeKeyPulse(direction)
                }
                return true
            }
        }
        return super.dispatchKeyEvent(event)
    }
}

@Composable
private fun LockScreenHudContent(
    isOnAir: Boolean,
    isLive: Boolean,
    isRecording: Boolean,
    activePreset: LiveMicPreset,
    routeSummary: String,
    routeVerified: Boolean,
    safetyWarning: Boolean,
    volumeTriggerEnabled: Boolean,
    volumeState: SystemVolumeState,
    latencyMs: Float,
    agcBoostDb: Float,
    outputRms: Float,
    outputPeak: Float,
    isSpeaking: Boolean,
    spectrum16: List<Float>,
    howlingDetected: Boolean,
    activeNotches: Int,
    onVolumePercentChange: (Float) -> Unit,
    onToggleVolumeMute: () -> Unit,
    onToggleMic: () -> Unit,
    onSelectPreset: (LiveMicPreset) -> Unit,
    onPanicMute: () -> Unit,
    onStopAndDismiss: () -> Unit,
    onDismissOnly: () -> Unit
) {
    val bgTop by animateColorAsState(
        targetValue = if (isOnAir) Color(0xFF061614) else Color(0xFF090B10),
        animationSpec = tween(350),
        label = "hudBgTop"
    )
    val bgBottom by animateColorAsState(
        targetValue = if (isOnAir) Color(0xFF030A0D) else Color(0xFF050609),
        animationSpec = tween(350),
        label = "hudBgBottom"
    )
    val accentColor by animateColorAsState(
        targetValue = if (howlingDetected) AccentCoralRed else if (isOnAir) AccentEmerald else Color(0xFF64748B),
        animationSpec = tween(250),
        label = "hudAccent"
    )

    Box(
        modifier = Modifier
            .fillMaxSize()
            .background(Brush.verticalGradient(listOf(bgTop, bgBottom)))
            .statusBarsPadding()
            .navigationBarsPadding()
            .padding(horizontal = 24.dp, vertical = 18.dp)
            .testTag("lock_screen_mic_hud")
    ) {
        Column(
            modifier = Modifier.fillMaxSize(),
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.SpaceBetween
        ) {
            Column(
                horizontalAlignment = Alignment.CenterHorizontally,
                verticalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Surface(
                        shape = RoundedCornerShape(50),
                        color = accentColor.copy(alpha = 0.16f),
                        border = BorderStroke(1.dp, accentColor.copy(alpha = 0.65f))
                    ) {
                        Row(
                            modifier = Modifier.padding(horizontal = 14.dp, vertical = 6.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(8.dp)
                        ) {
                            Box(
                                modifier = Modifier
                                    .size(9.dp)
                                    .clip(CircleShape)
                                    .background(accentColor)
                            )
                            Text(
                                text = when {
                                    howlingDetected -> "FEEDBACK DUCKED"
                                    isOnAir -> "LIVE ON AIR"
                                    else -> "MUTED"
                                },
                                style = MaterialTheme.typography.labelMedium.copy(
                                    fontWeight = FontWeight.Bold,
                                    letterSpacing = 1.2.sp
                                ),
                                color = accentColor
                            )
                        }
                    }

                    Surface(
                        modifier = Modifier
                            .size(48.dp)
                            .clip(CircleShape)
                            .clickable(onClick = onDismissOnly)
                            .testTag("lock_hud_close_btn"),
                        color = Color(0xFF151C26),
                        shape = CircleShape,
                        border = BorderStroke(1.dp, Color(0xFF283344))
                    ) {
                        Box(contentAlignment = Alignment.Center) {
                            Icon(
                                imageVector = AppIcons.Close,
                                contentDescription = "Close HUD",
                                tint = Color(0xFFD5DCE6),
                                modifier = Modifier.size(20.dp)
                            )
                        }
                    }
                }

                Surface(
                    shape = RoundedCornerShape(50),
                    color = if (routeVerified) Color(0xFF0E2924) else Color(0xFF151C26),
                    border = BorderStroke(
                        1.dp,
                        if (routeVerified) AccentEmerald.copy(alpha = 0.55f) else Color(0xFF283344)
                    )
                ) {
                    Text(
                        text = if (routeVerified) "✓ $routeSummary" else routeSummary,
                        style = MaterialTheme.typography.labelSmall.copy(fontWeight = FontWeight.Medium),
                        color = if (routeVerified) Color(0xFF99F6E4) else Color(0xFF94A3B8),
                        textAlign = TextAlign.Center,
                        maxLines = 1,
                        modifier = Modifier.padding(horizontal = 12.dp, vertical = 5.dp)
                    )
                }

                if (safetyWarning) {
                    Surface(
                        shape = RoundedCornerShape(10.dp),
                        color = Color(0xFF3A1A14),
                        border = BorderStroke(1.dp, AccentCoralRed.copy(alpha = 0.55f))
                    ) {
                        Text(
                            text = "Phone-Speaker Feedback Guard — -24 dB cap + notches active",
                            style = MaterialTheme.typography.labelSmall,
                            color = Color(0xFFFFB4AB),
                            modifier = Modifier.padding(horizontal = 12.dp, vertical = 6.dp)
                        )
                    }
                }
            }

            Column(
                horizontalAlignment = Alignment.CenterHorizontally,
                verticalArrangement = Arrangement.spacedBy(16.dp)
            ) {
                LiveMicCircularPulseVisualizer(
                    isOnAir = isOnAir,
                    isSpeaking = isSpeaking,
                    rmsLevel = outputRms,
                    peakLevel = outputPeak,
                    spectrum16 = spectrum16,
                    howlingDetected = howlingDetected,
                    activeColor = accentColor,
                    sizeDp = 248.dp,
                    onClick = onToggleMic
                )

                Row(
                    horizontalArrangement = Arrangement.spacedBy(12.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    HudMetricPill(
                        label = "LATENCY",
                        value = if (isLive) String.format(Locale.US, "%.1f ms", latencyMs) else "--"
                    )
                    HudMetricPill(
                        label = "AGC LIFT",
                        value = String.format(Locale.US, "+%.0f dB", agcBoostDb.coerceAtLeast(0f))
                    )
                    HudMetricPill(
                        label = "NOTCHES",
                        value = "$activeNotches"
                    )
                }

                if (isRecording) {
                    Text(
                        text = "● RECORDING LOCAL WAV",
                        style = MaterialTheme.typography.labelSmall.copy(
                            fontWeight = FontWeight.Bold,
                            letterSpacing = 1.sp
                        ),
                        color = AccentCoralRed
                    )
                }

                LiveMicWaveformBar(
                    isOnAir = isOnAir,
                    isSpeaking = isSpeaking,
                    spectrum16 = spectrum16,
                    activeColor = accentColor,
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(54.dp)
                )
            }

            Column(
                modifier = Modifier.fillMaxWidth(),
                verticalArrangement = Arrangement.spacedBy(12.dp),
                horizontalAlignment = Alignment.CenterHorizontally
            ) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    LiveMicPreset.entries.forEach { preset ->
                        val selected = preset == activePreset
                        Surface(
                            modifier = Modifier
                                .weight(1f)
                                .heightIn(min = 48.dp)
                                .clip(RoundedCornerShape(12.dp))
                                .clickable { onSelectPreset(preset) }
                                .testTag("lock_hud_preset_${preset.id}"),
                            shape = RoundedCornerShape(12.dp),
                            color = if (selected) accentColor.copy(alpha = 0.2f) else Color(0xFF121822),
                            border = BorderStroke(
                                1.dp,
                                if (selected) accentColor else Color(0xFF253042)
                            )
                        ) {
                            Box(contentAlignment = Alignment.Center, modifier = Modifier.padding(horizontal = 4.dp)) {
                                Text(
                                    text = preset.shortLabel,
                                    style = MaterialTheme.typography.labelSmall.copy(
                                        fontWeight = if (selected) FontWeight.Bold else FontWeight.Medium
                                    ),
                                    color = if (selected) Color.White else Color(0xFF94A3B8),
                                    maxLines = 1
                                )
                            }
                        }
                    }
                }

                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(10.dp)
                ) {
                    Button(
                        onClick = onPanicMute,
                        modifier = Modifier
                            .weight(1f)
                            .heightIn(min = 50.dp)
                            .testTag("lock_hud_panic_mute_btn"),
                        colors = ButtonDefaults.buttonColors(
                            containerColor = AccentCoralRed.copy(alpha = 0.18f),
                            contentColor = Color(0xFFFF8A80)
                        ),
                        border = BorderStroke(1.dp, AccentCoralRed.copy(alpha = 0.55f)),
                        shape = RoundedCornerShape(14.dp)
                    ) {
                        Icon(imageVector = AppIcons.MicOff, contentDescription = null, modifier = Modifier.size(18.dp))
                        Spacer(modifier = Modifier.width(6.dp))
                        Text("Panic Mute", fontWeight = FontWeight.Bold)
                    }

                    OutlinedButton(
                        onClick = onStopAndDismiss,
                        modifier = Modifier
                            .weight(1f)
                            .heightIn(min = 50.dp)
                            .testTag("lock_hud_stop_btn"),
                        border = BorderStroke(1.dp, Color(0xFF334155)),
                        shape = RoundedCornerShape(14.dp)
                    ) {
                        Icon(
                            imageVector = AppIcons.Stop,
                            contentDescription = null,
                            tint = Color(0xFFE2E8F0),
                            modifier = Modifier.size(18.dp)
                        )
                        Spacer(modifier = Modifier.width(6.dp))
                        Text("Stop Engine", color = Color(0xFFE2E8F0), fontWeight = FontWeight.SemiBold)
                    }
                }

                LiveOutputVolumeBar(
                    volumeState = volumeState,
                    onVolumePercentChange = onVolumePercentChange,
                    onToggleMute = onToggleVolumeMute,
                    title = "LOCK-SCREEN VOLUME"
                )

                Text(
                    text = if (volumeTriggerEnabled) {
                        "Hardware Trigger Active • Vol UP = ON  |  Vol DOWN = STOP"
                    } else {
                        "Hardware Vol Up/Down controls STREAM_MUSIC smoothly"
                    },
                    style = MaterialTheme.typography.labelSmall.copy(fontFamily = FontFamily.Monospace),
                    color = Color(0xFF64748B),
                    textAlign = TextAlign.Center
                )
            }
        }

        AnimatedVolumePulseOverlayPill(
            volumeState = volumeState,
            modifier = Modifier
                .align(Alignment.TopCenter)
                .padding(top = 56.dp)
        )
    }
}

@Composable
private fun HudMetricPill(label: String, value: String) {
    Surface(
        shape = RoundedCornerShape(10.dp),
        color = Color(0xFF111822),
        border = BorderStroke(1.dp, Color(0xFF222E40))
    ) {
        Column(
            modifier = Modifier.padding(horizontal = 12.dp, vertical = 6.dp),
            horizontalAlignment = Alignment.CenterHorizontally
        ) {
            Text(
                text = label,
                style = MaterialTheme.typography.labelSmall.copy(fontSize = 9.sp, letterSpacing = 0.8.sp),
                color = Color(0xFF64748B)
            )
            Text(
                text = value,
                style = MaterialTheme.typography.labelMedium.copy(
                    fontWeight = FontWeight.Bold,
                    fontFeatureSettings = "tnum"
                ),
                color = Color(0xFFF1F5F9)
            )
        }
    }
}
