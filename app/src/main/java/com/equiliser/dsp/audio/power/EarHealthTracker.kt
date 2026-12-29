package com.equiliser.dsp.audio.power

import android.content.Context
import android.media.AudioManager
import com.equiliser.dsp.model.DspConstants
import com.equiliser.dsp.model.PersistedDspConfig
import com.google.gson.annotations.SerializedName
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import kotlin.math.pow

enum class EarHealthRiskLevel(val label: String) {
    SAFE("Safe Listening Zone"),
    MODERATE("Moderate Exposure"),
    HIGH_FATIGUE("Ear Fatigue Warning — Lower Volume"),
    CRITICAL("High SPL Limit Exceeded")
}

data class EarHealthSnapshot(
    @SerializedName("dateKey") val dateKey: String = "",
    @SerializedName("totalListeningMinutes") val totalListeningMinutes: Float = 0f,
    @SerializedName("highExposureMinutes") val highExposureMinutes: Float = 0f,
    @SerializedName("continuousHighMinutes") val continuousHighMinutes: Float = 0f,
    @SerializedName("dailyNoiseDosePercent") val dailyNoiseDosePercent: Float = 0f,
    @SerializedName("estimatedSplDbA") val estimatedSplDbA: Float = 62f,
    @SerializedName("maxDbSafetyLockEnabled") val maxDbSafetyLockEnabled: Boolean = false,
    @SerializedName("maxAllowedBoostDb") val maxAllowedBoostDb: Float = 3.0f,
    @SerializedName("riskLevel") val riskLevel: EarHealthRiskLevel = EarHealthRiskLevel.SAFE,
    @SerializedName("warningBanner") val warningBanner: String? = null
)

/**
 * Tracks daily high-volume & boost exposure using WHO/NIOSH 85 dB(A) 8-hour dose math
 * (3 dB exchange rate), issues ear-fatigue warnings, and enforces optional Max-dB Safety Lock.
 */
class EarHealthTracker(context: Context) {

    companion object {
        private const val PREFS_NAME = "equiliser_ear_health_prefs"
        private const val KEY_DATE = "date_key"
        private const val KEY_TOTAL_MIN = "total_min"
        private const val KEY_HIGH_MIN = "high_min"
        private const val KEY_CONT_HIGH_MIN = "cont_high_min"
        private const val KEY_DOSE_PCT = "dose_pct"
        private const val KEY_LOCK_ENABLED = "max_db_lock_enabled"
        private const val KEY_MAX_BOOST_DB = "max_allowed_boost_db"

        fun todayDateKey(nowMs: Long = System.currentTimeMillis()): String {
            return SimpleDateFormat("yyyy-MM-dd", Locale.US).format(Date(nowMs))
        }

        /**
         * Estimates ear-canal SPL in dB(A) from normalized media volume (0..1),
         * active DSP volume boost (dB), and peak RMS energy (0..1).
         */
        fun estimateSplDbA(
            mediaVolumeFraction: Float,
            volumeBoostDb: Float,
            preampDb: Float,
            rmsLinear: Float
        ): Float {
            val vol = if (mediaVolumeFraction.isFinite()) mediaVolumeFraction.coerceIn(0f, 1f) else 0f
            val baseSpl = 48f + vol * 44f // ~48 dB at quiet, ~92 dB at 100% phone volume
            val safeBoost = if (volumeBoostDb.isFinite()) volumeBoostDb.coerceIn(0f, 12f) else 0f
            val safePreamp = if (preampDb.isFinite()) preampDb.coerceAtLeast(0f) else 0f
            val safeRms = if (rmsLinear.isFinite()) rmsLinear.coerceIn(0f, 1f) else 0f
            val boostContribution = safeBoost * 0.85f + safePreamp * 0.35f
            val rmsAdjustment = (safeRms - 0.35f) * 10f
            return (baseSpl + boostContribution + rmsAdjustment).coerceIn(40f, 112f)
        }

        /**
         * WHO / NIOSH 3 dB exchange rate: 85 dB(A) for 480 min (8h) = 100% daily dose.
         * Every +3 dB halves safe exposure time.
         */
        fun computeDoseIncrementPercent(estimatedSplDbA: Float, elapsedMinutes: Float): Float {
            if (!estimatedSplDbA.isFinite() || !elapsedMinutes.isFinite()) return 0f
            if (elapsedMinutes <= 0f || estimatedSplDbA < 75f) return 0f
            val allowedMinutes = 480.0 * 2.0.pow(((85.0 - estimatedSplDbA.toDouble()) / 3.0))
            if (!allowedMinutes.isFinite() || allowedMinutes <= 0.01) return elapsedMinutes * 100f
            return ((elapsedMinutes / allowedMinutes) * 100.0).toFloat().coerceAtLeast(0f)
        }

        fun evaluateRiskLevel(
            dailyDosePercent: Float,
            continuousHighMinutes: Float,
            estimatedSplDbA: Float
        ): Pair<EarHealthRiskLevel, String?> {
            return when {
                dailyDosePercent >= 100f || estimatedSplDbA >= 96f ->
                    EarHealthRiskLevel.CRITICAL to
                        "Daily safe listening limit reached (${dailyDosePercent.toInt()}% dose). Enable Max-dB Lock or lower volume."
                dailyDosePercent >= 70f || continuousHighMinutes >= 45f || estimatedSplDbA >= 88f ->
                    EarHealthRiskLevel.HIGH_FATIGUE to
                        "Ear fatigue caution: ${continuousHighMinutes.toInt()}m continuous high-SPL listening (${estimatedSplDbA.toInt()} dB). Take a 5-min break."
                dailyDosePercent >= 35f || estimatedSplDbA >= 80f ->
                    EarHealthRiskLevel.MODERATE to null
                else -> EarHealthRiskLevel.SAFE to null
            }
        }
    }

    private val appContext = context.applicationContext
    private val prefs = appContext.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
    private val audioManager = appContext.getSystemService(Context.AUDIO_SERVICE) as? AudioManager

    private val _snapshot = MutableStateFlow(loadPersistedSnapshot())
    val snapshot: StateFlow<EarHealthSnapshot> = _snapshot.asStateFlow()

    private fun loadPersistedSnapshot(): EarHealthSnapshot {
        val today = todayDateKey()
        val storedDate = prefs.getString(KEY_DATE, today) ?: today
        val lockEnabled = prefs.getBoolean(KEY_LOCK_ENABLED, false)
        val maxBoost = prefs.getFloat(KEY_MAX_BOOST_DB, 3.0f).coerceIn(0f, DspConstants.SAFE_VOLUME_BOOST_THRESHOLD_DB)
        if (storedDate != today) {
            return EarHealthSnapshot(
                dateKey = today,
                maxDbSafetyLockEnabled = lockEnabled,
                maxAllowedBoostDb = maxBoost
            )
        }
        val totalMin = prefs.getFloat(KEY_TOTAL_MIN, 0f).coerceAtLeast(0f)
        val highMin = prefs.getFloat(KEY_HIGH_MIN, 0f).coerceAtLeast(0f)
        val contMin = prefs.getFloat(KEY_CONT_HIGH_MIN, 0f).coerceAtLeast(0f)
        val dose = prefs.getFloat(KEY_DOSE_PCT, 0f).coerceAtLeast(0f)
        val (risk, warn) = evaluateRiskLevel(dose, contMin, 68f)
        return EarHealthSnapshot(
            dateKey = today,
            totalListeningMinutes = totalMin,
            highExposureMinutes = highMin,
            continuousHighMinutes = contMin,
            dailyNoiseDosePercent = dose,
            estimatedSplDbA = 62f,
            maxDbSafetyLockEnabled = lockEnabled,
            maxAllowedBoostDb = maxBoost,
            riskLevel = risk,
            warningBanner = warn
        )
    }

    @Synchronized
    fun setMaxDbSafetyLock(enabled: Boolean, maxAllowedBoostDb: Float = _snapshot.value.maxAllowedBoostDb) {
        val safeBoost = if (maxAllowedBoostDb.isFinite()) maxAllowedBoostDb else 3.0f
        val clampedMax = safeBoost.coerceIn(0f, DspConstants.SAFE_VOLUME_BOOST_THRESHOLD_DB)
        prefs.edit()
            .putBoolean(KEY_LOCK_ENABLED, enabled)
            .putFloat(KEY_MAX_BOOST_DB, clampedMax)
            .apply()
        _snapshot.value = _snapshot.value.copy(
            maxDbSafetyLockEnabled = enabled,
            maxAllowedBoostDb = clampedMax
        )
    }

    @Synchronized
    fun enforceSafetyLockOnBoost(requestedBoostDb: Float): Float {
        if (!requestedBoostDb.isFinite()) return 0f
        val st = _snapshot.value
        val maxAllowed = if (st.maxDbSafetyLockEnabled) {
            st.maxAllowedBoostDb.coerceIn(0f, DspConstants.SAFE_VOLUME_BOOST_THRESHOLD_DB)
        } else {
            DspConstants.MAX_VOLUME_BOOST_DB
        }
        return requestedBoostDb.coerceIn(0f, maxAllowed)
    }

    @Synchronized
    fun recordPlaybackTick(
        elapsedSeconds: Float,
        isAudioPlaying: Boolean,
        config: PersistedDspConfig,
        rmsLinear: Float
    ): EarHealthSnapshot {
        val today = todayDateKey()
        var current = _snapshot.value
        if (current.dateKey != today) {
            current = EarHealthSnapshot(
                dateKey = today,
                maxDbSafetyLockEnabled = current.maxDbSafetyLockEnabled,
                maxAllowedBoostDb = current.maxAllowedBoostDb
            )
        }

        val mediaVolFraction = readMediaVolumeFraction()
        if (!isAudioPlaying || !config.dspEnabled) {
            val cooled = current.copy(
                continuousHighMinutes = (current.continuousHighMinutes - elapsedSeconds / 120f).coerceAtLeast(0f),
                estimatedSplDbA = 50f
            )
            _snapshot.value = cooled
            return cooled
        }

        val elapsedMin = (elapsedSeconds / 60f).coerceIn(0f, 5f)
        val effectiveBoost = enforceSafetyLockOnBoost(config.volumeBoostDb)
        val spl = estimateSplDbA(
            mediaVolumeFraction = mediaVolFraction,
            volumeBoostDb = effectiveBoost,
            preampDb = config.preampDb,
            rmsLinear = rmsLinear
        )
        val isHigh = spl >= 82f || mediaVolFraction >= 0.78f || effectiveBoost >= 4.5f
        val doseAdd = computeDoseIncrementPercent(spl, elapsedMin)

        val nextTotal = current.totalListeningMinutes + elapsedMin
        val nextHigh = current.highExposureMinutes + if (isHigh) elapsedMin else 0f
        val nextCont = if (isHigh) current.continuousHighMinutes + elapsedMin else (current.continuousHighMinutes - elapsedMin * 0.5f).coerceAtLeast(0f)
        val nextDose = (current.dailyNoiseDosePercent + doseAdd).coerceAtMost(500f)
        val (risk, warn) = evaluateRiskLevel(nextDose, nextCont, spl)

        val updated = current.copy(
            totalListeningMinutes = nextTotal,
            highExposureMinutes = nextHigh,
            continuousHighMinutes = nextCont,
            dailyNoiseDosePercent = nextDose,
            estimatedSplDbA = spl,
            riskLevel = risk,
            warningBanner = warn
        )
        _snapshot.value = updated
        prefs.edit()
            .putString(KEY_DATE, today)
            .putFloat(KEY_TOTAL_MIN, nextTotal)
            .putFloat(KEY_HIGH_MIN, nextHigh)
            .putFloat(KEY_CONT_HIGH_MIN, nextCont)
            .putFloat(KEY_DOSE_PCT, nextDose)
            .apply()
        return updated
    }

    @Synchronized
    fun resetTodayStats() {
        val today = todayDateKey()
        val cur = _snapshot.value
        val reset = EarHealthSnapshot(
            dateKey = today,
            maxDbSafetyLockEnabled = cur.maxDbSafetyLockEnabled,
            maxAllowedBoostDb = cur.maxAllowedBoostDb
        )
        _snapshot.value = reset
        prefs.edit()
            .putString(KEY_DATE, today)
            .putFloat(KEY_TOTAL_MIN, 0f)
            .putFloat(KEY_HIGH_MIN, 0f)
            .putFloat(KEY_CONT_HIGH_MIN, 0f)
            .putFloat(KEY_DOSE_PCT, 0f)
            .apply()
    }

    private fun readMediaVolumeFraction(): Float {
        val am = audioManager ?: return 0.6f
        return runCatching {
            val cur = am.getStreamVolume(AudioManager.STREAM_MUSIC)
            val max = am.getStreamMaxVolume(AudioManager.STREAM_MUSIC).coerceAtLeast(1)
            (cur.toFloat() / max.toFloat()).coerceIn(0f, 1f)
        }.getOrDefault(0.6f)
    }
}
