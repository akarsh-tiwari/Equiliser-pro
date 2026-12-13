package com.equiliser.dsp.audio

import android.media.AudioAttributes
import android.media.AudioDeviceInfo
import com.equiliser.dsp.model.EqBandConfig
import com.equiliser.dsp.model.OutputDeviceProfile
import com.equiliser.dsp.model.VisualizerFrame
import com.equiliser.dsp.preset.AutoEqDatabase
import kotlin.math.abs
import kotlin.math.max
import kotlin.math.pow
import kotlin.math.sqrt

data class PlaybackContextSnapshot(
    val dominantUsage: Int = AudioAttributes.USAGE_MEDIA,
    val dominantContentType: Int = AudioAttributes.CONTENT_TYPE_UNKNOWN,
    val mediaGenreHint: String? = null,
    val activePackageHint: String? = null,
    val rawOutputDeviceType: Int = AudioDeviceInfo.TYPE_BUILTIN_SPEAKER,
    val outputProfile: OutputDeviceProfile = OutputDeviceProfile.SPEAKER
)

/**
 * De-biased 8-genre Euclidean prototype-distance classifier for Smart Auto Preset Mode.
 * Subtracts active EQ, AutoEQ calibration, and bass/fidelity contours prior to feature extraction
 * so the active preset cannot create a self-reinforcing feedback loop.
 */
class SmartAutoPresetClassifier(
    private val evalIntervalMs: Long = 350L
) {
    private var emaSub = 0.22f
    private var emaMidBass = 0.22f
    private var emaVocal = 0.24f
    private var emaPresence = 0.17f
    private var emaAir = 0.15f
    private var emaRms = 0.25f
    private var emaCrest = 0.42f
    private var initialized = false
    private var hasLockedIn = false

    private var candidatePresetId: String? = null
    private var candidateVotes: Int = 0
    private val stabilityDebouncer = AutoPresetStabilityDebouncer()
    private var lastEvalTimeMs: Long = 0L

    @Synchronized
    fun reset() {
        initialized = false
        hasLockedIn = false
        candidatePresetId = null
        candidateVotes = 0
        stabilityDebouncer.reset()
        lastEvalTimeMs = 0L
    }

    /**
     * Evaluates non-FFT playback metadata (`AudioPlaybackConfiguration` usage/contentType,
     * `MediaSession` genre hints, foreground package hints, and connected output device type).
     * Returns `Pair(targetPresetIdOrNullToHold, displayModeLabel)` when context forces or hints a profile,
     * or `null` to let real-time FFT spectral classification drive genre matching.
     */
    @Synchronized
    fun evaluateContextDirect(
        ctx: PlaybackContextSnapshot,
        currentPresetId: String,
        nowMs: Long
    ): Pair<String?, String>? {
        val outTag = outputLabel(ctx)
        val pkg = ctx.activePackageHint?.lowercase().orEmpty()
        val usage = ctx.dominantUsage
        val contentType = ctx.dominantContentType

        // Hold current preset during transient UI clicks / navigation prompts
        if (usage == AudioAttributes.USAGE_ASSISTANCE_SONIFICATION ||
            usage == AudioAttributes.USAGE_ASSISTANCE_NAVIGATION_GUIDANCE
        ) {
            stabilityDebouncer.reset()
            return null to "Smart Auto • Holding (System Sound • $outTag)"
        }

        if (usage == AudioAttributes.USAGE_VOICE_COMMUNICATION ||
            usage == AudioAttributes.USAGE_VOICE_COMMUNICATION_SIGNALLING
        ) {
            return contextPreset("podcast_clear_speech", "Smart Auto • Voice Call ($outTag)", currentPresetId, nowMs)
        }

        val isGamePkg = pkg.contains("pubg") || pkg.contains("tencent.ig") ||
            pkg.contains("callofduty") || pkg.contains("freefire") ||
            pkg.contains("genshin") || pkg.contains("bgmi") || pkg.contains("roblox")
        if (usage == AudioAttributes.USAGE_GAME || isGamePkg) {
            return contextPreset("competitive_gaming_fps", "Smart Auto • Gaming ($outTag)", currentPresetId, nowMs)
        }

        if (contentType == AudioAttributes.CONTENT_TYPE_SPEECH) {
            return contextPreset("podcast_clear_speech", "Smart Auto • Speech / Dialogue ($outTag)", currentPresetId, nowMs)
        }

        val isVideoPkg = pkg.contains("youtube") && !pkg.contains("music") ||
            pkg.contains("netflix") || pkg.contains("avod") ||
            pkg.contains("hotstar") || pkg.contains("vlc") || pkg.contains("mxtech")
        if (contentType == AudioAttributes.CONTENT_TYPE_MOVIE || isVideoPkg) {
            return contextPreset("dolby_cinema_pro", "Smart Auto • Video / Cinema ($outTag)", currentPresetId, nowMs)
        }

        val genreHint = ctx.mediaGenreHint?.trim()?.lowercase()?.takeIf { it.isNotEmpty() }
        if (genreHint != null) {
            val mapped = mapGenreHintToPreset(genreHint)
            if (mapped != null) {
                return contextPreset(mapped, "Smart Auto • Metadata ($outTag)", currentPresetId, nowMs)
            }
        }

        stabilityDebouncer.reset()
        return null
    }

    private fun contextPreset(
        candidate: String,
        label: String,
        currentPresetId: String,
        nowMs: Long
    ): Pair<String?, String> {
        if (candidate == currentPresetId) {
            stabilityDebouncer.reset()
            return null to label
        }
        val stablePreset = stabilityDebouncer.update(candidate, currentPresetId, nowMs)
        if (stablePreset != null) {
            return stablePreset to label
        }
        return null to "Smart Auto • Stabilizing ($label)"
    }

    @Synchronized
    fun evaluate(
        frame: VisualizerFrame,
        currentPresetId: String,
        activeBands: List<EqBandConfig>,
        bassBoostPercent: Float,
        dspEnabled: Boolean,
        nowMs: Long,
        autoEqProfileId: String? = null,
        subBassPunchPercent: Float = 0f,
        fidelityEnhancerPercent: Float = 0f
    ): String? {
        if (!frame.isAudioActive || frame.isUsingFallbackSynthesis) {
            candidatePresetId = null
            candidateVotes = 0
            stabilityDebouncer.reset()
            return null
        }
        if (lastEvalTimeMs > 0L && (nowMs - lastEvalTimeMs) < evalIntervalMs) return null
        val bins = frame.spectrum
        if (bins.size < 32) {
            stabilityDebouncer.reset()
            return null
        }

        val linearBins = FloatArray(32)
        var rawPeak = 0f
        for (b in 0 until 32) {
            val v = bins[b].coerceIn(0f, 1f)
            if (v > rawPeak) rawPeak = v
            val tilt = 1.0f + (b.toFloat() / 32f) * 0.85f
            val lin = ((10.0.pow((v * 2.1f).toDouble()).toFloat() - 1.0f).coerceAtLeast(0f)) / tilt
            linearBins[b] = lin
        }
        if (rawPeak < 0.05f) {
            candidatePresetId = null
            candidateVotes = 0
            stabilityDebouncer.reset()
            return null
        }
        lastEvalTimeMs = nowMs

        val autoEqGains = AutoEqDatabase.profileForId(autoEqProfileId)?.bandGainsDb
        val appliedSubDb = if (dspEnabled) {
            avgBandGain(activeBands, autoEqGains, 0, 1) +
                (bassBoostPercent.coerceIn(0f, 100f) / 100f) * 6.0f +
                (subBassPunchPercent.coerceIn(0f, 100f) / 100f) * 3.4f
        } else 0f
        val appliedMidBassDb = if (dspEnabled) avgBandGain(activeBands, autoEqGains, 2, 3) else 0f
        val appliedVocalDb = if (dspEnabled) avgBandGain(activeBands, autoEqGains, 4, 6) else 0f
        val appliedPresDb = if (dspEnabled) {
            avgBandGain(activeBands, autoEqGains, 7, 7) +
                (fidelityEnhancerPercent.coerceIn(0f, 100f) / 100f) * 2.2f
        } else 0f
        val appliedAirDb = if (dspEnabled) {
            avgBandGain(activeBands, autoEqGains, 8, 9) +
                (fidelityEnhancerPercent.coerceIn(0f, 100f) / 100f) * 3.5f
        } else 0f

        // Bins 0..6 cover 24 Hz - 101 Hz (<105 Hz) with proper sub-bass weighting so sub is never zeroed out
        val subRaw = avgRange(linearBins, 0, 6) / dbToLin(appliedSubDb * 0.75f)
        val subFloor = (linearBins[0] * 0.35f + linearBins[1] * 0.35f + linearBins[2] * 0.30f) / dbToLin(appliedSubDb * 0.75f)
        val subLin = max(subRaw, subFloor) * 1.12f
        val midBassLin = avgRange(linearBins, 7, 11) / dbToLin(appliedMidBassDb * 0.75f)
        val vocalLin = avgRange(linearBins, 12, 21) / dbToLin(appliedVocalDb * 0.75f)
        val presLin = avgRange(linearBins, 22, 26) / dbToLin(appliedPresDb * 0.75f)
        val airLin = avgRange(linearBins, 27, 31) / dbToLin(appliedAirDb * 0.75f)

        val pSub = sqrt(subLin.coerceAtLeast(0f))
        val pMid = sqrt(midBassLin.coerceAtLeast(0f))
        val pVoc = sqrt(vocalLin.coerceAtLeast(0f))
        val pPres = sqrt(presLin.coerceAtLeast(0f))
        val pAir = sqrt(airLin.coerceAtLeast(0f))

        val sum = pSub + pMid + pVoc + pPres + pAir
        if (sum < 0.05f) return null

        val rSub = pSub / sum
        val rMid = pMid / sum
        val rVoc = pVoc / sum
        val rPres = pPres / sum
        val rAir = pAir / sum
        val rms = max(frame.overallRms, rawPeak * 0.55f).coerceIn(0f, 1f)
        val crest = computeNormalizedCrest(frame, rawPeak, rms)

        if (!initialized) {
            emaSub = rSub
            emaMidBass = rMid
            emaVocal = rVoc
            emaPresence = rPres
            emaAir = rAir
            emaRms = rms
            emaCrest = crest
            initialized = true
        } else {
            val a = 0.24f
            emaSub += a * (rSub - emaSub)
            emaMidBass += a * (rMid - emaMidBass)
            emaVocal += a * (rVoc - emaVocal)
            emaPresence += a * (rPres - emaPresence)
            emaAir += a * (rAir - emaAir)
            emaRms += a * (rms - emaRms)
            emaCrest += a * (crest - emaCrest)
        }

        val activeSmartId = if (PROTOTYPES.any { it.presetId == currentPresetId }) currentPresetId else null
        val detected = classifyProfile(
            sub = emaSub,
            midBass = emaMidBass,
            vocal = emaVocal,
            presence = emaPresence,
            air = emaAir,
            rms = emaRms,
            crest = emaCrest,
            currentPresetId = activeSmartId
        )

        if (detected == currentPresetId) {
            hasLockedIn = true
            candidatePresetId = null
            candidateVotes = 0
            stabilityDebouncer.reset()
            return null
        }

        val requiredVotes = if (!hasLockedIn || activeSmartId == null) 1 else 2
        if (detected == candidatePresetId) {
            candidateVotes++
        } else {
            candidatePresetId = detected
            candidateVotes = 1
        }

        if (candidateVotes < requiredVotes) return null
        val stablePreset = stabilityDebouncer.update(detected, currentPresetId, nowMs) ?: return null
        hasLockedIn = true
        candidatePresetId = null
        candidateVotes = 0
        return stablePreset
    }

    companion object {
        private data class GenrePrototype(
            val presetId: String,
            val sub: Float,
            val midBass: Float,
            val vocal: Float,
            val presence: Float,
            val air: Float,
            val rms: Float,
            val crest: Float
        )

        private val PROTOTYPES = listOf(
            GenrePrototype("sub_bass_cannon_808",       sub = 0.36f, midBass = 0.24f, vocal = 0.17f, presence = 0.12f, air = 0.11f, rms = 0.34f, crest = 0.56f),
            GenrePrototype("punchy_club_edm",           sub = 0.29f, midBass = 0.23f, vocal = 0.16f, presence = 0.14f, air = 0.18f, rms = 0.36f, crest = 0.52f),
            GenrePrototype("rock_metal_clarity",        sub = 0.17f, midBass = 0.23f, vocal = 0.21f, presence = 0.23f, air = 0.16f, rms = 0.34f, crest = 0.34f),
            GenrePrototype("podcast_clear_speech",      sub = 0.09f, midBass = 0.15f, vocal = 0.43f, presence = 0.22f, air = 0.11f, rms = 0.22f, crest = 0.62f),
            GenrePrototype("acoustic_ghazal_unplugged", sub = 0.12f, midBass = 0.18f, vocal = 0.30f, presence = 0.19f, air = 0.21f, rms = 0.23f, crest = 0.58f),
            GenrePrototype("bollywood_hindi_vocals",    sub = 0.21f, midBass = 0.22f, vocal = 0.30f, presence = 0.15f, air = 0.12f, rms = 0.29f, crest = 0.45f),
            GenrePrototype("lofi_chill_fletcher",       sub = 0.26f, midBass = 0.28f, vocal = 0.23f, presence = 0.13f, air = 0.10f, rms = 0.16f, crest = 0.38f),
            GenrePrototype("dolby_cinema_pro",          sub = 0.25f, midBass = 0.19f, vocal = 0.25f, presence = 0.17f, air = 0.14f, rms = 0.28f, crest = 0.60f)
        )

        fun classifyProfile(
            sub: Float,
            midBass: Float,
            vocal: Float,
            presence: Float,
            air: Float,
            rms: Float = 0.26f,
            crest: Float = 0.45f,
            currentPresetId: String? = null
        ): String {
            var bestId = "bollywood_hindi_vocals"
            var bestDist = Float.MAX_VALUE
            for (proto in PROTOTYPES) {
                val dSub = (sub - proto.sub) * 2.4f
                val dMid = (midBass - proto.midBass) * 1.9f
                val dVoc = (vocal - proto.vocal) * 2.3f
                val dPres = (presence - proto.presence) * 2.1f
                val dAir = (air - proto.air) * 2.1f
                val dRms = (rms - proto.rms) * 0.85f
                val dCrest = (crest - proto.crest) * 1.15f
                // Tiny +0.004 sticky bonus for the active preset (added as penalty to other candidates)
                val stickyPenalty = if (currentPresetId != null && proto.presetId != currentPresetId) 0.004f else 0f
                val dist = dSub * dSub + dMid * dMid + dVoc * dVoc + dPres * dPres + dAir * dAir + dRms * dRms + dCrest * dCrest + stickyPenalty
                if (dist < bestDist) {
                    bestDist = dist
                    bestId = proto.presetId
                }
            }
            return bestId
        }

        private fun computeNormalizedCrest(frame: VisualizerFrame, rawPeak: Float, rms: Float): Float {
            val wave = frame.waveform
            if (wave.isNotEmpty()) {
                var wPeak = 0f
                var wSq = 0f
                for (sample in wave) {
                    val a = abs(sample)
                    if (a > wPeak) wPeak = a
                    wSq += sample * sample
                }
                val wRms = sqrt(wSq / wave.size.toFloat())
                if (wPeak > 0.02f && wRms > 0.005f) {
                    val ratio = wPeak / wRms
                    return ((ratio - 1.2f) / 2.8f).coerceIn(0f, 1f)
                }
            }
            val specRatio = rawPeak / (rms + 0.08f)
            return ((specRatio - 1.0f) / 2.0f).coerceIn(0f, 1f)
        }

        private fun dbToLin(db: Float): Float {
            return 10.0.pow((db.coerceIn(-12f, 15f) / 20f).toDouble()).toFloat().coerceAtLeast(0.25f)
        }

        private fun avgBandGain(
            bands: List<EqBandConfig>,
            autoEqGains: List<Float>?,
            startIdx: Int,
            endIdx: Int
        ): Float {
            if (bands.isEmpty() && autoEqGains.isNullOrEmpty()) return 0f
            var sum = 0f
            var count = 0
            for (i in startIdx..endIdx) {
                val b = bands.getOrNull(i)
                if (b != null && b.enabled) sum += b.gainDb
                sum += autoEqGains?.getOrNull(i) ?: 0f
                count++
            }
            return if (count > 0) sum / count else 0f
        }

        private fun avgRange(arr: FloatArray, start: Int, endInclusive: Int): Float {
            var sum = 0f
            var count = 0
            for (i in start..endInclusive.coerceAtMost(arr.lastIndex)) {
                sum += arr[i].coerceAtLeast(0f)
                count++
            }
            return if (count > 0) sum / count else 0f
        }

        private fun outputLabel(ctx: PlaybackContextSnapshot): String {
            return when {
                ctx.rawOutputDeviceType == AudioDeviceInfo.TYPE_BLUETOOTH_A2DP ||
                    ctx.rawOutputDeviceType == AudioDeviceInfo.TYPE_BLUETOOTH_SCO ||
                    ctx.outputProfile == OutputDeviceProfile.BLUETOOTH -> "Bluetooth"
                ctx.outputProfile == OutputDeviceProfile.WIRED_HEADPHONES -> "Wired / DAC"
                else -> "Speaker"
            }
        }

        private fun mapGenreHintToPreset(genre: String): String? {
            return when {
                genre.contains("hip") || genre.contains("rap") || genre.contains("trap") -> "hip_hop_808_boom"
                genre.contains("bass") || genre.contains("phonk") || genre.contains("dubstep") -> "sub_bass_cannon_808"
                genre.contains("edm") || genre.contains("dance") || genre.contains("electro") || genre.contains("house") || genre.contains("techno") -> "punchy_club_edm"
                genre.contains("rock") || genre.contains("metal") || genre.contains("punk") -> "rock_metal_clarity"
                genre.contains("podcast") || genre.contains("speech") || genre.contains("talk") || genre.contains("audiobook") -> "podcast_clear_speech"
                genre.contains("classical") || genre.contains("orchestra") || genre.contains("symphon") -> "classical_orchestral_hall"
                genre.contains("acoustic") || genre.contains("ghazal") || genre.contains("jazz") -> "acoustic_ghazal_unplugged"
                genre.contains("bollywood") || genre.contains("hindi") || genre.contains("indian") -> "bollywood_hindi_vocals"
                genre.contains("pop") -> "pop_modern_radio"
                genre.contains("lofi") || genre.contains("lo-fi") || genre.contains("ambient") || genre.contains("chill") -> "lofi_chill_fletcher"
                genre.contains("soundtrack") || genre.contains("cinema") || genre.contains("score") -> "dolby_cinema_pro"
                else -> null
            }
        }

        /**
         * Output-aware acoustic compensation applied when Smart Auto Mode is active:
         * protects tiny phone speakers from 31 Hz excursion rattle, tightens wireless A2DP mid-bass,
         * and preserves bit-neutral response on wired/USB DAC outputs.
         */
        fun computeOutputDeviceBandTrimDb(rawOutputDeviceType: Int, outputProfile: OutputDeviceProfile): FloatArray {
            return when {
                outputProfile == OutputDeviceProfile.SPEAKER || rawOutputDeviceType == AudioDeviceInfo.TYPE_BUILTIN_SPEAKER ->
                    floatArrayOf(-3.2f, -1.4f, 0.6f, 0.4f, 0.2f, 0.8f, 1.4f, 1.2f, 0.4f, 0.0f)
                outputProfile == OutputDeviceProfile.BLUETOOTH ||
                    rawOutputDeviceType == AudioDeviceInfo.TYPE_BLUETOOTH_A2DP ||
                    rawOutputDeviceType == AudioDeviceInfo.TYPE_BLUETOOTH_SCO ->
                    floatArrayOf(0.6f, 0.4f, -0.5f, -0.6f, 0.0f, 0.3f, 0.5f, 0.4f, -0.3f, 0.6f)
                else -> FloatArray(10)
            }
        }
    }
}

data class AdaptiveEqFrameResult(
    val bandOffsetsDb: FloatArray,
    val modeLabel: String,
    val shouldCommitToDsp: Boolean
)

/**
 * Real-time adaptive EQ controller operating over a 0.0 dB studio baseline.
 * Evaluates de-biased spectral energy at ~5 Hz and interpolates bounded offsets
 * ([-2.2 dB, +2.6 dB]) with asymmetric slew clamping.
 */
class AutoAdaptiveEqController(
    private val updateIntervalMs: Long = 200L
) {
    private val currentOffsets = FloatArray(10)
    private val lastCommittedOffsets = FloatArray(10)
    private val targetOffsets = FloatArray(10)

    private var emaSub = 0.20f
    private var emaMid = 0.20f
    private var emaVoc = 0.22f
    private var emaPres = 0.20f
    private var emaAir = 0.18f
    private var emaRms = 0.30f
    private var fastSub = 0.20f
    private var emaPunch = 0.02f
    private var initialized = false
    private var lastUpdateMs = 0L
    private var currentLabel = "Studio Reference Baseline"

    @Synchronized
    fun reset(): AdaptiveEqFrameResult {
        currentOffsets.fill(0f)
        lastCommittedOffsets.fill(0f)
        targetOffsets.fill(0f)
        initialized = false
        lastUpdateMs = 0L
        emaPunch = 0.02f
        currentLabel = "Studio Reference Baseline"
        return AdaptiveEqFrameResult(
            bandOffsetsDb = FloatArray(10),
            modeLabel = currentLabel,
            shouldCommitToDsp = true
        )
    }

    @Synchronized
    fun process(frame: VisualizerFrame, nowMs: Long, autoEqProfileId: String? = null): AdaptiveEqFrameResult? {
        if (lastUpdateMs > 0L && (nowMs - lastUpdateMs) < updateIntervalMs) {
            return null
        }
        lastUpdateMs = nowMs

        if (!frame.isAudioActive || frame.isUsingFallbackSynthesis || frame.spectrum.size < 32) {
            targetOffsets.fill(0f)
            currentLabel = if (frame.isAudioActive) "Studio Reference Baseline" else "Studio Baseline (Standby)"
            return interpolateAndCommit()
        }

        val bins = frame.spectrum
        var rawPeak = 0f
        val weightedBins = FloatArray(32)
        for (b in 0 until 32) {
            val v = bins[b].coerceIn(0f, 1f)
            if (v > rawPeak) rawPeak = v
            val linear = (10.0.pow((v * 2.1).coerceIn(0.0, 2.2)).toFloat() - 1f).coerceAtLeast(0f)
            val pinkBalance = 0.65f + (b.toFloat() / 31f) * 1.15f
            weightedBins[b] = linear * pinkBalance
        }

        if (rawPeak < 0.05f) {
            targetOffsets.fill(0f)
            currentLabel = "Studio Baseline (Quiet)"
            return interpolateAndCommit()
        }

        val autoEq = AutoEqDatabase.profileForId(autoEqProfileId)?.bandGainsDb
        val aeSub = ((autoEq?.getOrNull(0) ?: 0f) + (autoEq?.getOrNull(1) ?: 0f)) * 0.5f
        val aeMid = ((autoEq?.getOrNull(2) ?: 0f) + (autoEq?.getOrNull(3) ?: 0f)) * 0.5f
        val aeVoc = ((autoEq?.getOrNull(4) ?: 0f) + (autoEq?.getOrNull(5) ?: 0f) + (autoEq?.getOrNull(6) ?: 0f)) / 3f
        val aePres = autoEq?.getOrNull(7) ?: 0f
        val aeAir = ((autoEq?.getOrNull(8) ?: 0f) + (autoEq?.getOrNull(9) ?: 0f)) * 0.5f

        val subDeBias = dbToLinear((currentOffsets[0] + currentOffsets[1]) * 0.5f + aeSub)
        val midDeBias = dbToLinear((currentOffsets[2] + currentOffsets[3]) * 0.5f + aeMid)
        val vocDeBias = dbToLinear((currentOffsets[4] + currentOffsets[5] + currentOffsets[6]) / 3f + aeVoc)
        val presDeBias = dbToLinear(currentOffsets[7] + aePres)
        val airDeBias = dbToLinear((currentOffsets[8] + currentOffsets[9]) * 0.5f + aeAir)

        val pSub = sqrt((avgRange(weightedBins, 0, 5) / subDeBias).coerceAtLeast(0f)) * 0.86f
        val pMid = sqrt((avgRange(weightedBins, 6, 10) / midDeBias).coerceAtLeast(0f)) * 0.96f
        val pVoc = sqrt((avgRange(weightedBins, 11, 21) / vocDeBias).coerceAtLeast(0f)) * 1.12f
        val pPres = sqrt((avgRange(weightedBins, 22, 26) / presDeBias).coerceAtLeast(0f)) * 1.08f
        val pAir = sqrt((avgRange(weightedBins, 27, 31) / airDeBias).coerceAtLeast(0f)) * 1.04f

        val sum = pSub + pMid + pVoc + pPres + pAir
        if (sum < 0.05f) return null

        val rSub = pSub / sum
        val rMid = pMid / sum
        val rVoc = pVoc / sum
        val rPres = pPres / sum
        val rAir = pAir / sum
        val rms = max(frame.overallRms, rawPeak * 0.5f).coerceIn(0f, 1f)

        if (!initialized) {
            emaSub = rSub
            emaMid = rMid
            emaVoc = rVoc
            emaPres = rPres
            emaAir = rAir
            emaRms = rms
            fastSub = rSub
            emaPunch = 0.02f
            initialized = true
        } else {
            fastSub += 0.50f * (rSub - fastSub)
            val instPunch = abs(fastSub - emaSub)
            emaPunch += 0.25f * (instPunch - emaPunch)

            val alpha = 0.28f
            emaSub += alpha * (rSub - emaSub)
            emaMid += alpha * (rMid - emaMid)
            emaVoc += alpha * (rVoc - emaVoc)
            emaPres += alpha * (rPres - emaPres)
            emaAir += alpha * (rAir - emaAir)
            emaRms += alpha * (rms - emaRms)
        }

        targetOffsets.fill(0f)

        val vocalStrength = if (emaVoc > 0.23f && emaVoc > emaSub * 1.08f) {
            ((emaVoc - 0.23f) / 0.16f).coerceIn(0f, 1f)
        } else 0f

        val bassDropStrength = max(
            ((emaSub - 0.22f) / 0.16f).coerceIn(0f, 1f),
            ((emaPunch - 0.035f) / 0.075f).coerceIn(0f, 1f)
        )

        val harshStrength = if (emaPres > 0.24f && emaRms > 0.34f) {
            ((emaPres - 0.24f) / 0.14f).coerceIn(0f, 1f)
        } else 0f

        val quietStrength = if (emaRms in 0.04f..0.24f) {
            ((0.24f - emaRms) / 0.20f).coerceIn(0f, 1f)
        } else 0f

        // Vocal clarity contour
        if (vocalStrength > 0.05f) {
            targetOffsets[2] -= 0.45f * vocalStrength
            targetOffsets[3] -= 0.95f * vocalStrength
            targetOffsets[5] += 0.70f * vocalStrength
            targetOffsets[6] += 1.55f * vocalStrength
            targetOffsets[7] += 1.20f * vocalStrength
        }

        // Low-frequency transient contour
        if (bassDropStrength > 0.05f) {
            targetOffsets[0] += 0.85f * bassDropStrength
            targetOffsets[1] += 1.35f * bassDropStrength
            targetOffsets[2] -= 0.55f * bassDropStrength
            targetOffsets[3] -= 1.05f * bassDropStrength
            targetOffsets[6] += 0.45f * bassDropStrength
        }

        // Sibilance attenuation on bright passages
        if (harshStrength > 0.05f) {
            targetOffsets[7] -= 0.95f * harshStrength
            targetOffsets[8] -= 0.85f * harshStrength
            targetOffsets[9] += 0.25f * harshStrength
        }

        // Equal-loudness detail lift on quiet passages
        if (quietStrength > 0.05f) {
            targetOffsets[1] += 0.85f * quietStrength
            targetOffsets[8] += 0.55f * quietStrength
            targetOffsets[9] += 0.75f * quietStrength
        }

        for (i in 0 until 10) {
            targetOffsets[i] = targetOffsets[i].coerceIn(-2.2f, 2.6f)
        }

        currentLabel = when {
            vocalStrength >= bassDropStrength && vocalStrength > 0.28f -> "Studio • Vocal Clarity"
            bassDropStrength > 0.28f -> "Studio • Tight Bass Drop"
            harshStrength > 0.30f -> "Studio • Smooth Highs"
            quietStrength > 0.35f -> "Studio • Quiet Detail"
            else -> "Studio • Reference Balance"
        }

        return interpolateAndCommit()
    }

    private fun interpolateAndCommit(): AdaptiveEqFrameResult {
        var maxCommitDelta = 0f
        for (i in 0 until 10) {
            val cur = currentOffsets[i]
            val tgt = targetOffsets[i]
            val alpha = if (abs(tgt) > abs(cur)) 0.24f else 0.11f
            val step = ((tgt - cur) * alpha).coerceIn(-0.32f, 0.32f)
            val next = (cur + step).coerceIn(-2.2f, 2.6f)
            currentOffsets[i] = if (abs(next) < 0.03f && abs(tgt) < 0.03f) 0f else next
            maxCommitDelta = max(maxCommitDelta, abs(currentOffsets[i] - lastCommittedOffsets[i]))
        }

        val shouldCommit = maxCommitDelta >= 0.08f
        if (shouldCommit) {
            currentOffsets.copyInto(lastCommittedOffsets)
        }
        return AdaptiveEqFrameResult(
            bandOffsetsDb = currentOffsets.copyOf(),
            modeLabel = currentLabel,
            shouldCommitToDsp = shouldCommit
        )
    }

    private fun dbToLinear(db: Float): Float {
        return 10.0.pow((db.coerceIn(-8f, 8f) / 20.0)).toFloat().coerceAtLeast(0.4f)
    }

    private fun avgRange(arr: FloatArray, start: Int, endInclusive: Int): Float {
        var sum = 0f
        var count = 0
        for (i in start..endInclusive.coerceAtMost(arr.lastIndex)) {
            sum += arr[i].coerceAtLeast(0f)
            count++
        }
        return if (count > 0) sum / count else 0f
    }
}
