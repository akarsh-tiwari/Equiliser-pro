package com.equiliser.dsp.audio

import android.media.AudioAttributes
import android.media.AudioDeviceInfo
import com.equiliser.dsp.model.AudioContentCategory
import com.equiliser.dsp.model.EqBandConfig
import com.equiliser.dsp.model.OutputDeviceProfile
import com.equiliser.dsp.model.VisualizerFrame
import com.equiliser.dsp.preset.AutoEqDatabase
import com.equiliser.dsp.preset.BuiltInPresets
import kotlin.math.abs
import kotlin.math.exp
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

data class PresetBlendWeight(
    val presetId: String,
    val weight: Float
)

data class AutoClassificationDecision(
    val dominantPresetId: String,
    val dominantConfidence: Float,
    val blendWeights: List<PresetBlendWeight>,
    val category: AudioContentCategory,
    val modeLabel: String,
    val shouldSwitchDominant: Boolean
)

/**
 * Enhanced offline acoustic feature classifier for Smart Auto Mode:
 * - De-biased 16-band Mel / 8-MFCC approximation, Spectral Centroid, Bass-to-Mid/High Ratio,
 *   Zero-Crossing Rate + speech modulation, Dynamic Range, Crest Factor, and RMS energy.
 * - Temperature-scaled Softmax confidence weights for smooth multi-preset curve morphing.
 * - 3-window consecutive hysteresis + debouncing so EQ never flickers during intros or ads.
 */
class SmartAutoPresetClassifier(
    private val evalIntervalMs: Long = 350L
) {
    private val featureExtractor = AudioFeatureExtractor()
    private val rawFeatureVec = FloatArray(AudioFeatureExtractor.FEATURE_VECTOR_SIZE)
    private val emaFeatures = FloatArray(AudioFeatureExtractor.FEATURE_VECTOR_SIZE)
    private val probBuffer = FloatArray(PROTOTYPES.size)

    private var initialized = false
    private var hasLockedIn = false

    private var candidatePresetId: String? = null
    private var candidateVotes: Int = 0
    private val stabilityDebouncer = AutoPresetStabilityDebouncer(stabilityDurationMs = 1_000L)
    private var lastEvalTimeMs: Long = 0L

    @Synchronized
    fun onSleep() {
        candidatePresetId = null
        candidateVotes = 0
        stabilityDebouncer.reset()
        lastEvalTimeMs = 0L
        featureExtractor.reset()
    }

    @Synchronized
    fun setDeviceHysteresisHoldMs(holdMs: Long) {
        stabilityDebouncer.setStabilityDurationMs(holdMs)
    }

    @Synchronized
    fun reset() {
        initialized = false
        hasLockedIn = false
        emaFeatures.fill(0f)
        onSleep()
    }

    /**
     * Evaluates non-FFT playback metadata (`AudioPlaybackConfiguration` usage/contentType,
     * `MediaSession` genre hints, foreground package hints, and connected output device type).
     * Returns `Pair(targetPresetIdOrNullToHold, displayModeLabel)` when context forces or hints a profile,
     * or `null` to let real-time spectral classification drive genre matching.
     */
    @Synchronized
    fun evaluateContextDirect(
        ctx: PlaybackContextSnapshot,
        currentPresetId: String,
        nowMs: Long,
        modePrefix: String = "Smart Auto"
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
            return null to "$modePrefix • Holding ($outTag)"
        }

        if (usage == AudioAttributes.USAGE_VOICE_COMMUNICATION ||
            usage == AudioAttributes.USAGE_VOICE_COMMUNICATION_SIGNALLING
        ) {
            return contextPreset("podcast_clear_speech", "$modePrefix • Voice Call ($outTag)", currentPresetId, nowMs, modePrefix)
        }

        val isGamePkg = pkg.contains("pubg") || pkg.contains("tencent.ig") ||
            pkg.contains("callofduty") || pkg.contains("freefire") ||
            pkg.contains("genshin") || pkg.contains("bgmi") || pkg.contains("roblox")
        if (usage == AudioAttributes.USAGE_GAME || isGamePkg) {
            return contextPreset("competitive_gaming_fps", "$modePrefix • Gaming ($outTag)", currentPresetId, nowMs, modePrefix)
        }

        if (contentType == AudioAttributes.CONTENT_TYPE_SPEECH) {
            return contextPreset("podcast_clear_speech", "$modePrefix • Speech ($outTag)", currentPresetId, nowMs, modePrefix)
        }

        val isVideoPkg = pkg.contains("youtube") && !pkg.contains("music") ||
            pkg.contains("netflix") || pkg.contains("avod") ||
            pkg.contains("hotstar") || pkg.contains("vlc") || pkg.contains("mxtech")
        if (contentType == AudioAttributes.CONTENT_TYPE_MOVIE || isVideoPkg) {
            return contextPreset("dolby_cinema_pro", "$modePrefix • Cinema ($outTag)", currentPresetId, nowMs, modePrefix)
        }

        val genreHint = ctx.mediaGenreHint?.trim()?.lowercase()?.takeIf { it.isNotEmpty() }
        if (genreHint != null) {
            val mapped = mapGenreHintToPreset(genreHint)
            if (mapped != null) {
                return contextPreset(mapped, "$modePrefix • Metadata ($outTag)", currentPresetId, nowMs, modePrefix)
            }
        }

        stabilityDebouncer.reset()
        return null
    }

    private fun contextPreset(
        candidate: String,
        label: String,
        currentPresetId: String,
        nowMs: Long,
        modePrefix: String
    ): Pair<String?, String> {
        if (candidate == currentPresetId) {
            stabilityDebouncer.reset()
            return null to label
        }
        val stablePreset = stabilityDebouncer.update(candidate, currentPresetId, nowMs)
        if (stablePreset != null) {
            return stablePreset to label
        }
        return null to "$modePrefix • Stabilizing"
    }

    @Synchronized
    fun evaluateDetailed(
        frame: VisualizerFrame,
        currentPresetId: String,
        activeBands: List<EqBandConfig>,
        bassBoostPercent: Float,
        dspEnabled: Boolean,
        nowMs: Long,
        autoEqProfileId: String? = null,
        subBassPunchPercent: Float = 0f,
        fidelityEnhancerPercent: Float = 0f,
        visualizerSensitivity: Float = 1.0f
    ): AutoClassificationDecision? {
        if (!frame.isAudioActive || frame.isUsingFallbackSynthesis) {
            candidatePresetId = null
            candidateVotes = 0
            stabilityDebouncer.reset()
            return null
        }
        if (lastEvalTimeMs > 0L && (nowMs - lastEvalTimeMs) < evalIntervalMs) return null

        val snap = featureExtractor.extract(
            frame = frame,
            activeBands = activeBands,
            bassBoostPercent = bassBoostPercent,
            dspEnabled = dspEnabled,
            autoEqProfileId = autoEqProfileId,
            subBassPunchPercent = subBassPunchPercent,
            fidelityEnhancerPercent = fidelityEnhancerPercent,
            outVector32 = rawFeatureVec,
            visualizerSensitivity = visualizerSensitivity
        ) ?: run {
            candidatePresetId = null
            candidateVotes = 0
            stabilityDebouncer.reset()
            return null
        }

        // Hold current preset during quiet intros, ads, or silence dips
        if (snap.rmsEnergy < 0.04f) {
            candidatePresetId = null
            candidateVotes = 0
            return null
        }
        lastEvalTimeMs = nowMs

        if (!initialized) {
            rawFeatureVec.copyInto(emaFeatures)
            initialized = true
        } else {
            // Detect abrupt spectral shift (new track / section change) and accelerate EMA tracking
            var spectralDelta = 0f
            for (i in 0 until AudioFeatureExtractor.MEL_BAND_COUNT) {
                spectralDelta += abs(rawFeatureVec[i] - emaFeatures[i])
            }
            val meanBandShift = spectralDelta / AudioFeatureExtractor.MEL_BAND_COUNT.toFloat()
            val alpha = if (meanBandShift >= 0.16f) 0.65f else 0.36f
            for (i in emaFeatures.indices) {
                emaFeatures[i] += alpha * (rawFeatureVec[i] - emaFeatures[i])
            }
        }

        computeAcousticProbabilities(emaFeatures, probBuffer)

        var activeProtoIdx = -1
        for (idx in PROTOTYPES.indices) {
            if (PROTOTYPES[idx].presetId == currentPresetId) {
                activeProtoIdx = idx
                break
            }
        }
        var bestIdx = 0
        var bestProb = -1f
        var secondIdx = -1
        var secondProb = -1f
        for (idx in PROTOTYPES.indices) {
            val prob = probBuffer[idx]
            if (prob > bestProb) {
                secondProb = bestProb
                secondIdx = bestIdx
                bestProb = prob
                bestIdx = idx
            } else if (prob > secondProb) {
                secondProb = prob
                secondIdx = idx
            }
        }

        // Sticky +0.045 hysteresis confidence bonus prevents rapid oscillation without locking AI Adaptive
        if (activeProtoIdx >= 0 && activeProtoIdx != bestIdx && hasLockedIn) {
            val activeProb = probBuffer[activeProtoIdx]
            if ((bestProb - activeProb) < 0.045f) {
                bestIdx = activeProtoIdx
                bestProb = activeProb
            }
        }

        val dominantProto = PROTOTYPES[bestIdx]
        val blendWeights = ArrayList<PresetBlendWeight>(3)
        if (bestProb >= 0.80f || secondIdx < 0 || secondProb < 0.16f) {
            blendWeights.add(PresetBlendWeight(dominantProto.presetId, 1.0f))
        } else {
            val sumTop = (bestProb + secondProb).coerceAtLeast(0.001f)
            blendWeights.add(PresetBlendWeight(dominantProto.presetId, bestProb / sumTop))
            blendWeights.add(PresetBlendWeight(PROTOTYPES[secondIdx].presetId, secondProb / sumTop))
        }

        var shouldSwitch = false
        if (dominantProto.presetId == currentPresetId) {
            hasLockedIn = true
            candidatePresetId = null
            candidateVotes = 0
            stabilityDebouncer.reset()
        } else {
            // Require 2 consecutive consistent windows + debouncer so song switches respond cleanly
            val requiredVotes = 2
            if (dominantProto.presetId == candidatePresetId) {
                candidateVotes++
            } else {
                candidatePresetId = dominantProto.presetId
                candidateVotes = 1
            }

            if (candidateVotes >= requiredVotes) {
                val stablePreset = stabilityDebouncer.update(dominantProto.presetId, currentPresetId, nowMs)
                if (stablePreset != null) {
                    shouldSwitch = true
                    hasLockedIn = true
                    candidatePresetId = null
                    candidateVotes = 0
                }
            }
        }

        val shortName = BuiltInPresets.findById(dominantProto.presetId)
            ?.let { BuiltInPresets.shortDisplayName(it, 16) }
            ?: dominantProto.category.displayLabel
        val confPct = (bestProb * 100f).toInt().coerceIn(1, 99)
        val modeLabel = if (blendWeights.size >= 2) {
            val p1 = (blendWeights[0].weight * 100f).toInt()
            val s1 = BuiltInPresets.findById(blendWeights[0].presetId)?.let { BuiltInPresets.shortDisplayName(it, 9) } ?: shortName
            val p2 = (blendWeights[1].weight * 100f).toInt()
            val s2 = BuiltInPresets.findById(blendWeights[1].presetId)?.let { BuiltInPresets.shortDisplayName(it, 9) } ?: ""
            "Smart Auto • $p1% $s1 + $p2% $s2 ($confPct%)"
        } else {
            "Smart Auto • $shortName ($confPct%)"
        }

        return AutoClassificationDecision(
            dominantPresetId = dominantProto.presetId,
            dominantConfidence = bestProb,
            blendWeights = blendWeights,
            category = dominantProto.category,
            modeLabel = modeLabel,
            shouldSwitchDominant = shouldSwitch
        )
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
        fidelityEnhancerPercent: Float = 0f,
        visualizerSensitivity: Float = 1.0f
    ): String? {
        val decision = evaluateDetailed(
            frame = frame,
            currentPresetId = currentPresetId,
            activeBands = activeBands,
            bassBoostPercent = bassBoostPercent,
            dspEnabled = dspEnabled,
            nowMs = nowMs,
            autoEqProfileId = autoEqProfileId,
            subBassPunchPercent = subBassPunchPercent,
            fidelityEnhancerPercent = fidelityEnhancerPercent,
            visualizerSensitivity = visualizerSensitivity
        ) ?: return null
        return if (decision.shouldSwitchDominant) decision.dominantPresetId else null
    }

    companion object {
        private data class GenrePrototype(
            val presetId: String,
            val category: AudioContentCategory,
            val sub: Float,
            val midBass: Float,
            val vocal: Float,
            val presence: Float,
            val air: Float,
            val centroid: Float,
            val bassRatio: Float,
            val zcr: Float,
            val zcrMod: Float,
            val rms: Float,
            val crest: Float,
            val dynRange: Float,
            val flux: Float,
            val mfcc1: Float,
            val mfcc2: Float,
            val mfcc3: Float
        )

        private val PROTOTYPES = listOf(
            GenrePrototype(
                "podcast_clear_speech", AudioContentCategory.VOCALS_PODCAST,
                sub = 0.11f, midBass = 0.30f, vocal = 0.72f, presence = 0.44f, air = 0.10f,
                centroid = 0.44f, bassRatio = 0.14f, zcr = 0.30f, zcrMod = 0.72f,
                rms = 0.28f, crest = 0.64f, dynRange = 0.56f, flux = 0.36f,
                mfcc1 = 0.10f, mfcc2 = -0.35f, mfcc3 = -0.10f
            ),
            GenrePrototype(
                "sub_bass_cannon_808", AudioContentCategory.HEAVY_BASS,
                sub = 0.84f, midBass = 0.44f, vocal = 0.26f, presence = 0.20f, air = 0.11f,
                centroid = 0.24f, bassRatio = 0.68f, zcr = 0.09f, zcrMod = 0.14f,
                rms = 0.56f, crest = 0.54f, dynRange = 0.34f, flux = 0.44f,
                mfcc1 = 0.68f, mfcc2 = 0.18f, mfcc3 = 0.12f
            ),
            GenrePrototype(
                "punchy_club_edm", AudioContentCategory.EDM_CLUB,
                sub = 0.76f, midBass = 0.48f, vocal = 0.34f, presence = 0.46f, air = 0.60f,
                centroid = 0.50f, bassRatio = 0.50f, zcr = 0.24f, zcrMod = 0.22f,
                rms = 0.68f, crest = 0.44f, dynRange = 0.28f, flux = 0.68f,
                mfcc1 = 0.15f, mfcc2 = 0.38f, mfcc3 = 0.05f
            ),
            GenrePrototype(
                "hip_hop_808_boom", AudioContentCategory.HIP_HOP,
                sub = 0.80f, midBass = 0.48f, vocal = 0.50f, presence = 0.46f, air = 0.26f,
                centroid = 0.38f, bassRatio = 0.54f, zcr = 0.18f, zcrMod = 0.38f,
                rms = 0.52f, crest = 0.62f, dynRange = 0.46f, flux = 0.54f,
                mfcc1 = 0.42f, mfcc2 = 0.08f, mfcc3 = 0.10f
            ),
            GenrePrototype(
                "bollywood_hindi_vocals", AudioContentCategory.BOLLYWOOD_POP,
                sub = 0.58f, midBass = 0.60f, vocal = 0.70f, presence = 0.54f, air = 0.30f,
                centroid = 0.44f, bassRatio = 0.36f, zcr = 0.20f, zcrMod = 0.32f,
                rms = 0.48f, crest = 0.46f, dynRange = 0.34f, flux = 0.42f,
                mfcc1 = 0.18f, mfcc2 = -0.10f, mfcc3 = -0.05f
            ),
            GenrePrototype(
                "rock_metal_clarity", AudioContentCategory.ROCK_METAL,
                sub = 0.54f, midBass = 0.60f, vocal = 0.68f, presence = 0.72f, air = 0.44f,
                centroid = 0.52f, bassRatio = 0.30f, zcr = 0.34f, zcrMod = 0.18f,
                rms = 0.66f, crest = 0.28f, dynRange = 0.22f, flux = 0.62f,
                mfcc1 = -0.08f, mfcc2 = -0.22f, mfcc3 = 0.08f
            ),
            GenrePrototype(
                "lofi_chill_fletcher", AudioContentCategory.LOFI_CHILL,
                sub = 0.64f, midBass = 0.72f, vocal = 0.46f, presence = 0.22f, air = 0.06f,
                centroid = 0.28f, bassRatio = 0.48f, zcr = 0.10f, zcrMod = 0.12f,
                rms = 0.24f, crest = 0.36f, dynRange = 0.20f, flux = 0.18f,
                mfcc1 = 0.54f, mfcc2 = -0.04f, mfcc3 = -0.08f
            ),
            GenrePrototype(
                "acoustic_ghazal_unplugged", AudioContentCategory.ACOUSTIC_CLASSICAL,
                sub = 0.24f, midBass = 0.48f, vocal = 0.70f, presence = 0.60f, air = 0.38f,
                centroid = 0.52f, bassRatio = 0.18f, zcr = 0.22f, zcrMod = 0.26f,
                rms = 0.34f, crest = 0.66f, dynRange = 0.68f, flux = 0.28f,
                mfcc1 = -0.14f, mfcc2 = -0.18f, mfcc3 = 0.02f
            ),
            GenrePrototype(
                "dolby_cinema_pro", AudioContentCategory.CINEMA,
                sub = 0.64f, midBass = 0.42f, vocal = 0.56f, presence = 0.42f, air = 0.24f,
                centroid = 0.40f, bassRatio = 0.48f, zcr = 0.19f, zcrMod = 0.48f,
                rms = 0.40f, crest = 0.78f, dynRange = 0.84f, flux = 0.48f,
                mfcc1 = 0.24f, mfcc2 = -0.04f, mfcc3 = 0.14f
            ),
            GenrePrototype(
                "competitive_gaming_fps", AudioContentCategory.GAMING,
                sub = 0.16f, midBass = 0.24f, vocal = 0.58f, presence = 0.78f, air = 0.42f,
                centroid = 0.66f, bassRatio = 0.14f, zcr = 0.42f, zcrMod = 0.36f,
                rms = 0.44f, crest = 0.58f, dynRange = 0.52f, flux = 0.74f,
                mfcc1 = -0.35f, mfcc2 = -0.26f, mfcc3 = -0.12f
            )
        )

        /**
         * Zero-allocation calibrated 10-class Softmax acoustic probability estimator matching
         * [AudioContentCategory] index order. Prioritizes de-biased spectral shape over noisy
         * 8-bit waveform stats so genres never collapse into Hip-Hop.
         */
        fun computeAcousticProbabilities(
            features32: FloatArray,
            outProbs10: FloatArray,
            temperature: Float = 0.16f
        ) {
            if (features32.size < AudioFeatureExtractor.FEATURE_VECTOR_SIZE || outProbs10.size < PROTOTYPES.size) {
                return
            }
            val sub = (features32[0] + features32[1] + features32[2]) / 3f
            val midBass = (features32[3] + features32[4]) * 0.5f
            val vocal = (features32[5] + features32[6] + features32[7] + features32[8]) * 0.25f
            val presence = (features32[9] + features32[10] + features32[11]) / 3f
            val air = (features32[12] + features32[13] + features32[14] + features32[15]) * 0.25f

            val mfcc1 = features32[17]
            val mfcc2 = features32[18]
            val mfcc3 = features32[19]
            val centroid = features32[24]
            val bassRatio = features32[25]
            val zcr = features32[26]
            val zcrMod = features32[27]
            val rms = features32[28]
            val crest = features32[29]
            val dynRange = features32[30]
            val flux = features32[31]

            var minDist = Float.MAX_VALUE
            for (idx in PROTOTYPES.indices) {
                val p = PROTOTYPES[idx]
                val dSub = (sub - p.sub) * 2.3f
                val dMid = (midBass - p.midBass) * 1.7f
                val dVoc = (vocal - p.vocal) * 2.4f
                val dPres = (presence - p.presence) * 2.1f
                val dAir = (air - p.air) * 2.2f
                val dCent = (centroid - p.centroid) * 2.1f
                val dBr = (bassRatio - p.bassRatio) * 2.5f
                val dZcr = (zcr - p.zcr) * 1.0f
                val dZcrMod = (zcrMod - p.zcrMod) * 1.0f
                val dRms = (rms - p.rms) * 0.6f
                val dCrest = (crest - p.crest) * 0.7f
                val dDyn = (dynRange - p.dynRange) * 0.8f
                val dFlux = (flux - p.flux) * 0.7f
                val dMfcc = (mfcc1 - p.mfcc1) * 0.7f + (mfcc2 - p.mfcc2) * 0.5f + (mfcc3 - p.mfcc3) * 0.4f

                val dist = dSub * dSub + dMid * dMid + dVoc * dVoc + dPres * dPres + dAir * dAir +
                    dCent * dCent + dBr * dBr + dZcr * dZcr + dZcrMod * dZcrMod +
                    dRms * dRms + dCrest * dCrest + dDyn * dDyn + dFlux * dFlux + dMfcc * dMfcc * 0.25f
                outProbs10[idx] = dist
                if (dist < minDist) minDist = dist
            }

            var expSum = 0.0
            for (idx in PROTOTYPES.indices) {
                val e = exp(-((outProbs10[idx] - minDist) / temperature).toDouble())
                outProbs10[idx] = e.toFloat()
                expSum += e
            }
            val invExp = if (expSum > 1e-8) (1.0 / expSum).toFloat() else 0f
            for (idx in PROTOTYPES.indices) {
                outProbs10[idx] = (outProbs10[idx] * invExp).coerceIn(0f, 1f)
            }
        }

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
                val stickyPenalty = if (currentPresetId != null && proto.presetId != currentPresetId) 0.004f else 0f
                val dist = dSub * dSub + dMid * dMid + dVoc * dVoc + dPres * dPres + dAir * dAir + dRms * dRms + dCrest * dCrest + stickyPenalty
                if (dist < bestDist) {
                    bestDist = dist
                    bestId = proto.presetId
                }
            }
            return bestId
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
         * Output-aware acoustic compensation applied when Smart Auto / AI Adaptive Mode is active:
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

        if (vocalStrength > 0.05f) {
            targetOffsets[2] -= 0.45f * vocalStrength
            targetOffsets[3] -= 0.95f * vocalStrength
            targetOffsets[5] += 0.70f * vocalStrength
            targetOffsets[6] += 1.55f * vocalStrength
            targetOffsets[7] += 1.20f * vocalStrength
        }

        if (bassDropStrength > 0.05f) {
            targetOffsets[0] += 0.85f * bassDropStrength
            targetOffsets[1] += 1.35f * bassDropStrength
            targetOffsets[2] -= 0.55f * bassDropStrength
            targetOffsets[3] -= 1.05f * bassDropStrength
            targetOffsets[6] += 0.45f * bassDropStrength
        }

        if (harshStrength > 0.05f) {
            targetOffsets[7] -= 0.95f * harshStrength
            targetOffsets[8] -= 0.85f * harshStrength
            targetOffsets[9] += 0.25f * harshStrength
        }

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
