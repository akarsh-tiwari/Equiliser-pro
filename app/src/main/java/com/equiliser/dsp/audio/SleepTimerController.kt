package com.equiliser.dsp.audio

import android.app.AlarmManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.os.CountDownTimer
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import com.equiliser.dsp.model.DspConstants
import com.equiliser.dsp.receiver.InternalAlarmReceiver
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import java.util.Locale
import kotlin.math.ceil
import kotlin.math.max

data class SleepTimerState(
    val isActive: Boolean = false,
    val totalDurationMs: Long = 0L,
    val remainingMs: Long = 0L,
    val isFadingOut: Boolean = false,
    val currentFadeDb: Float = 0.0f
) {
    fun formattedRemaining(): String {
        if (!isActive || remainingMs <= 0L) return "Off"
        val totalSeconds = ceil(remainingMs / 1000.0).toLong().coerceAtLeast(0L)
        val hours = totalSeconds / 3600L
        val mins = (totalSeconds % 3600L) / 60L
        val secs = totalSeconds % 60L
        return if (hours > 0L) {
            String.format(Locale.US, "%d:%02d:%02d", hours, mins, secs)
        } else {
            String.format(Locale.US, "%02d:%02d", mins, secs)
        }
    }
}

/**
 * Precision `CountDownTimer` + Doze-resilient `AlarmManager` Sleep Timer:
 * Smoothly attenuates DSP preamp gain down to -42.0 dB across the final 15 seconds,
 * then turns off Equiliser Pro DSP cleanly when time expires.
 */
class SleepTimerController(
    context: Context,
    private val onFadeGainChanged: (Float) -> Unit,
    private val onTimerExpired: () -> Unit
) {
    companion object {
        private const val ALARM_REQUEST_CODE = 4190
        private const val MAX_FADE_ATTENUATION_DB = -42.0f
        private const val TICK_INTERVAL_MS = 250L
    }

    private val appContext = context.applicationContext
    private val mainHandler = Handler(Looper.getMainLooper())
    private var activeTimer: CountDownTimer? = null
    private var targetEndElapsedMs: Long = 0L

    private val _stateFlow = MutableStateFlow(SleepTimerState())
    val stateFlow: StateFlow<SleepTimerState> = _stateFlow.asStateFlow()

    fun startMinutes(minutes: Int) {
        val clampedMin = minutes.coerceIn(1, 720)
        startDurationMs(clampedMin * 60_000L)
    }

    fun startDurationMs(durationMs: Long) {
        val safeDuration = durationMs.coerceIn(5_000L, 720L * 60_000L)
        mainHandler.post {
            cancelInternal(resetGain = true)
            targetEndElapsedMs = SystemClock.elapsedRealtime() + safeDuration
            _stateFlow.value = SleepTimerState(
                isActive = true,
                totalDurationMs = safeDuration,
                remainingMs = safeDuration,
                isFadingOut = safeDuration <= DspConstants.SLEEP_TIMER_FADE_MS,
                currentFadeDb = 0.0f
            )
            scheduleDozeBackupAlarm(targetEndElapsedMs)

            val timer = object : CountDownTimer(safeDuration, TICK_INTERVAL_MS) {
                override fun onTick(millisUntilFinished: Long) {
                    val actualRemaining = max(0L, targetEndElapsedMs - SystemClock.elapsedRealtime())
                    if (actualRemaining <= 0L) {
                        completeTimerInternal()
                        return
                    }
                    if (actualRemaining <= DspConstants.SLEEP_TIMER_FADE_MS) {
                        val progress = (1f - (actualRemaining.toFloat() / DspConstants.SLEEP_TIMER_FADE_MS.toFloat()))
                            .coerceIn(0f, 1f)
                        val curve = progress * 0.60f + (progress * progress) * 0.40f
                        val fadeDb = MAX_FADE_ATTENUATION_DB * curve
                        onFadeGainChanged(fadeDb)
                        _stateFlow.value = SleepTimerState(
                            isActive = true,
                            totalDurationMs = safeDuration,
                            remainingMs = actualRemaining,
                            isFadingOut = true,
                            currentFadeDb = fadeDb
                        )
                    } else {
                        val prevSec = _stateFlow.value.remainingMs / 1000L
                        val curSec = actualRemaining / 1000L
                        if (curSec != prevSec || _stateFlow.value.isFadingOut) {
                            if (_stateFlow.value.currentFadeDb != 0f) {
                                onFadeGainChanged(0f)
                            }
                            _stateFlow.value = SleepTimerState(
                                isActive = true,
                                totalDurationMs = safeDuration,
                                remainingMs = actualRemaining,
                                isFadingOut = false,
                                currentFadeDb = 0.0f
                            )
                        }
                    }
                }

                override fun onFinish() {
                    completeTimerInternal()
                }
            }
            activeTimer = timer.start()
        }
    }

    fun extendMinutes(extraMinutes: Int = 5) {
        val addMs = extraMinutes.coerceIn(1, 180) * 60_000L
        val current = _stateFlow.value
        val nextDuration = if (current.isActive) {
            (current.remainingMs + addMs).coerceAtMost(720L * 60_000L)
        } else {
            addMs
        }
        startDurationMs(nextDuration)
    }

    fun cancel() {
        mainHandler.post {
            cancelInternal(resetGain = true)
        }
    }

    fun onBackupAlarmFired() {
        mainHandler.post {
            if (_stateFlow.value.isActive) {
                completeTimerInternal()
            }
        }
    }

    private fun completeTimerInternal() {
        cancelInternal(resetGain = false)
        onFadeGainChanged(0.0f)
        onTimerExpired()
    }

    private fun cancelInternal(resetGain: Boolean) {
        activeTimer?.cancel()
        activeTimer = null
        targetEndElapsedMs = 0L
        cancelDozeBackupAlarm()
        val wasFading = _stateFlow.value.currentFadeDb != 0.0f
        _stateFlow.value = SleepTimerState()
        if (resetGain && wasFading) {
            onFadeGainChanged(0.0f)
        }
    }

    private fun buildBackupAlarmPendingIntent(): PendingIntent {
        val intent = Intent(appContext, InternalAlarmReceiver::class.java).apply {
            action = InternalAlarmReceiver.ACTION_SLEEP_TIMER_EXPIRED
        }
        return PendingIntent.getBroadcast(
            appContext,
            ALARM_REQUEST_CODE,
            intent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )
    }

    private fun scheduleDozeBackupAlarm(triggerAtElapsedMs: Long) {
        runCatching {
            val am = appContext.getSystemService(Context.ALARM_SERVICE) as? AlarmManager ?: return
            am.setAndAllowWhileIdle(
                AlarmManager.ELAPSED_REALTIME_WAKEUP,
                triggerAtElapsedMs + 1000L,
                buildBackupAlarmPendingIntent()
            )
        }
    }

    private fun cancelDozeBackupAlarm() {
        runCatching {
            val am = appContext.getSystemService(Context.ALARM_SERVICE) as? AlarmManager ?: return
            am.cancel(buildBackupAlarmPendingIntent())
        }
    }
}
