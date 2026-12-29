package com.equiliser.dsp.audio.dsp.spatial

import android.media.audiofx.DynamicsProcessing
import com.equiliser.dsp.audio.HearingProfile
import com.equiliser.dsp.audio.calibration.AudiogramCalibrationEngine
import com.equiliser.dsp.audio.calibration.HeadTrackingSpatialController
import com.equiliser.dsp.audio.calibration.HeadTrackingState
import com.equiliser.dsp.audio.calibration.TargetCurveMorphEngine
import com.equiliser.dsp.audio.calibration.TargetCurveMorphState
import com.equiliser.dsp.model.PersistedDspConfig
import com.google.gson.annotations.SerializedName
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt
import kotlin.math.sin

data class SpatialChannelOffsets(
    val leftGainDb: Float,
    val rightGainDb: Float,
    val pan: Float,
    val leftLinear: Float,
    val rightLinear: Float
)

data class StudioSpatialFxState(
    @SerializedName("dynamicEqEnabled") val dynamicEqEnabled: Boolean = false,
    @SerializedName("dynamicEqThresholdDb") val dynamicEqThresholdDb: Float = -18.0f,
    @SerializedName("suppressor24BandEnabled") val suppressor24BandEnabled: Boolean = false,
    @SerializedName("suppressor24BandDepthPercent") val suppressor24BandDepthPercent: Float = 35.0f,
    @SerializedName("midSideEqEnabled") val midSideEqEnabled: Boolean = false,
    @SerializedName("midGainDb") val midGainDb: Float = 0.0f,
    @SerializedName("sideGainDb") val sideGainDb: Float = 0.0f,
    @SerializedName("analogExciterEnabled") val analogExciterEnabled: Boolean = false,
    @SerializedName("analogExciterDrivePercent") val analogExciterDrivePercent: Float = 25.0f,
    @SerializedName("firConvolverEnabled") val firConvolverEnabled: Boolean = false,
    @SerializedName("firConvolverIrName") val firConvolverIrName: String = "Studio Reference Room (48 kHz .wav)",
    @SerializedName("crossfeedEnabled") val crossfeedEnabled: Boolean = false,
    @SerializedName("crossfeedStrengthPercent") val crossfeedStrengthPercent: Float = 30.0f,
    @SerializedName("hrtfEnabled") val hrtfEnabled: Boolean = false,
    @SerializedName("hrtfRoomPreset") val hrtfRoomPreset: String = "Nearfield Mastering Booth"
) {
    fun hasAnyPostEqEffect(): Boolean =
        midSideEqEnabled || analogExciterEnabled || firConvolverEnabled ||
            crossfeedEnabled || hrtfEnabled || suppressor24BandEnabled
}

object SpatialStageProcessor {

    fun computeChannelSpatialOffsets(
        config: PersistedDspConfig,
        phaseRad: Double,
        isCallVoice: Boolean
    ): SpatialChannelOffsets {
        if (!config.dspEnabled || isCallVoice) {
            return SpatialChannelOffsets(
                leftGainDb = 0f,
                rightGainDb = 0f,
                pan = 0f,
                leftLinear = 1.0f,
                rightLinear = 1.0f
            )
        }
        val bal = (config.stereoBalance.coerceIn(-100f, 100f)) / 100f
        val orbitPan = if (config.orbit3dEnabled) {
            (sin(phaseRad).toFloat()) * (config.orbit3dDepthPercent.coerceIn(15f, 100f) / 100f)
        } else {
            0f
        }
        val pan = (orbitPan + bal).coerceIn(-1f, 1f)
        if (abs(pan) < 0.01f && !config.orbit3dEnabled) {
            return SpatialChannelOffsets(
                leftGainDb = 0f,
                rightGainDb = 0f,
                pan = 0f,
                leftLinear = 1.0f,
                rightLinear = 1.0f
            )
        }

        val leftDb = if (pan > 0f) (-16.5f * pan) else (-1.8f * pan)
        val rightDb = if (pan < 0f) (16.5f * pan) else (1.8f * pan)

        val leftLin = min(1.0f, max(0.08f, if (pan > 0f) 1.0f - 0.88f * pan else 1.0f))
        val rightLin = min(1.0f, max(0.08f, if (pan < 0f) 1.0f + 0.88f * pan else 1.0f))
        return SpatialChannelOffsets(
            leftGainDb = leftDb,
            rightGainDb = rightDb,
            pan = pan,
            leftLinear = leftLin,
            rightLinear = rightLin
        )
    }

    /**
     * Pure deterministic transfer-curve evaluator for reversible Studio Spatial FX toggles
     * so toggling any Studio FX ON/OFF produces exact, zero-residue DSP delta on both
     * Android AudioFX Post-EQ and unit tests.
     */
    fun evaluateStudioSpatialPostOffsetsDb(
        freqHz: Float,
        bandIndex: Int,
        fx: StudioSpatialFxState
    ): Pair<Float, Float> {
        var leftDb = 0f
        var rightDb = 0f

        if (fx.midSideEqEnabled) {
            val midDb = fx.midGainDb.coerceIn(-6f, 6f)
            val sideDb = fx.sideGainDb.coerceIn(-6f, 6f)
            // Center vocal/bass focus follows Mid gain; Side gain introduces L/R stereo comb spread above 300 Hz
            val midFocusWeight = if (freqHz in 120f..3600f) 0.55f else 0.25f
            val midShift = midDb * midFocusWeight
            val sideAirWeight = if (freqHz >= 350f) min(1f, (freqHz - 350f) / 4000f) else 0f
            val sideComb = sin(bandIndex.toDouble() * 0.92).toFloat() * sideDb * 0.45f * sideAirWeight
            val sidePresence = sideDb * 0.22f * sideAirWeight
            leftDb += midShift + sidePresence + sideComb
            rightDb += midShift + sidePresence - sideComb
        }

        if (fx.analogExciterEnabled) {
            val drive = fx.analogExciterDrivePercent.coerceIn(0f, 100f) / 100f
            val tubeBody = if (freqHz in 90f..320f) drive * 1.45f else 0f
            val harmonicPresence = if (freqHz in 2400f..14000f) {
                drive * 2.85f * min(1f, (freqHz - 2400f) / 5200f)
            } else 0f
            leftDb += tubeBody + harmonicPresence
            rightDb += tubeBody + harmonicPresence
        }

        if (fx.firConvolverEnabled) {
            val ir = fx.firConvolverIrName.lowercase()
            val (warmth, air, combDepth, combStep) = when {
                ir.contains("hall") || ir.contains("concert") -> floatArrayOf(1.6f, 0.9f, 1.45f, 0.78f)
                ir.contains("tube") || ir.contains("tape") || ir.contains("vinyl") -> floatArrayOf(2.1f, -0.8f, 0.55f, 0.48f)
                ir.contains("booth") || ir.contains("nearfield") -> floatArrayOf(0.8f, 1.2f, 0.70f, 0.62f)
                else -> floatArrayOf(1.15f, 1.05f, 0.95f, 0.68f) // Studio Reference Room
            }
            val roomBody = if (freqHz in 110f..480f) warmth else 0f
            val roomAir = if (freqHz >= 3200f) air * min(1f, (freqHz - 3200f) / 6000f) else 0f
            val earlyRefl = cos(bandIndex.toDouble() * combStep.toDouble()).toFloat() * combDepth *
                (if (freqHz >= 250f) 1f else 0.25f)
            leftDb += roomBody + roomAir + earlyRefl
            rightDb += roomBody + roomAir - earlyRefl
        }

        if (fx.crossfeedEnabled) {
            val strength = fx.crossfeedStrengthPercent.coerceIn(0f, 100f) / 100f
            // BS2B crossfeed gently consolidates sub-700 Hz stereo energy & relieves high-frequency ear fatigue
            val lowWarmth = if (freqHz <= 700f) strength * 0.95f else 0f
            val highRelief = if (freqHz >= 3000f) -strength * 0.75f * min(1f, (freqHz - 3000f) / 5000f) else 0f
            leftDb += lowWarmth + highRelief
            rightDb += lowWarmth + highRelief
        }

        if (fx.hrtfEnabled) {
            val preset = fx.hrtfRoomPreset.lowercase()
            val pinnaDepth = when {
                preset.contains("cinema") || preset.contains("hall") -> 1.85f
                preset.contains("club") || preset.contains("stage") -> 1.65f
                else -> 1.35f // Nearfield Mastering Booth
            }
            val pinnaLift = if (freqHz in 2200f..5200f) pinnaDepth else 0f
            val pinnaNotch = if (freqHz in 6800f..9800f) -pinnaDepth * 0.85f else 0f
            val hrtfSpread = sin(bandIndex.toDouble() * 0.64 + 0.35).toFloat() * pinnaDepth * 0.55f *
                (if (freqHz >= 800f) 1f else 0.15f)
            leftDb += pinnaLift + pinnaNotch + hrtfSpread
            rightDb += pinnaLift + pinnaNotch - hrtfSpread
        }

        if (fx.suppressor24BandEnabled) {
            val depth = fx.suppressor24BandDepthPercent.coerceIn(0f, 100f) / 100f
            // Tame narrow psychoacoustic harshness & sibilance resonances (2.8 - 8.5 kHz)
            val harshCut = when {
                freqHz in 2800f..4600f -> -depth * 2.1f
                freqHz in 5600f..8600f -> -depth * 2.8f
                else -> 0f
            }
            leftDb += harshCut
            rightDb += harshCut
        }

        return leftDb to rightDb
    }

    fun applySpatialPostEqChannels(
        dp: DynamicsProcessing,
        postEqLeft: DynamicsProcessing.Eq,
        postEqRight: DynamicsProcessing.Eq,
        postCutoffs: FloatArray,
        postCenters: FloatArray,
        basePostGains: FloatArray,
        config: PersistedDspConfig,
        pan: Float,
        frontBack: Float,
        isCallVoice: Boolean,
        targetCurveMorph: TargetCurveMorphState = TargetCurveMorphState(),
        hearingProfile: HearingProfile? = null,
        headTracking: HeadTrackingState = HeadTrackingState()
    ) {
        val binauralActive = config.binaural3dEnabled && !isCallVoice
        val orbitActive = config.orbit3dEnabled && !isCallVoice
        val karaokeActive = config.karaokeVocalRemoverEnabled && !isCallVoice
        val targetMorphActive = targetCurveMorph.enabled && !isCallVoice
        val hearingActive = hearingProfile != null && hearingProfile.enabled && !isCallVoice &&
            (hearingProfile.leftEarThresholdDbHl.any { it > 0.5f } || hearingProfile.rightEarThresholdDbHl.any { it > 0.5f })
        val headTrackActive = (headTracking.enabled || headTracking.bs2bCrossfeedEnabled) && !isCallVoice
        val studioFxActive = config.studioSpatialFx.hasAnyPostEqEffect() && !isCallVoice

        if (!binauralActive && !orbitActive && !karaokeActive && !targetMorphActive &&
            !hearingActive && !headTrackActive && !studioFxActive && abs(pan) < 0.02f
        ) {
            for (i in basePostGains.indices) {
                postEqLeft.setBand(i, DynamicsProcessing.EqBand(true, postCutoffs[i], basePostGains[i]))
            }
            dp.setPostEqAllChannelsTo(postEqLeft)
            return
        }

        val surroundNorm = if (binauralActive) {
            (config.binauralSurroundIntensityPercent.coerceIn(0f, 100f) / 100f)
        } else 0f
        val roomNorm = if (binauralActive) {
            (config.binauralRoomSizePercent.coerceIn(0f, 100f) / 100f)
        } else 0f
        val karaokeNorm = if (karaokeActive) {
            (config.karaokeStrengthPercent.coerceIn(10f, 100f) / 100f)
        } else 0f

        for (i in basePostGains.indices) {
            val fc = postCenters[i]
            val hrtfWeight = if (fc >= 1600f) min(1f, (fc - 1600f) / 4400f) else 0f
            val elevDb = if (orbitActive) frontBack * 1.4f * hrtfWeight else 0f
            val orbitLeft = (if (pan > 0f) -5.5f * pan else -1.8f * pan) * hrtfWeight + elevDb
            val orbitRight = (if (pan < 0f) 5.5f * pan else 1.8f * pan) * hrtfWeight + elevDb

            var binauralLeft = 0f
            var binauralRight = 0f
            if (binauralActive) {
                val roomWarmth = if (fc in 140f..520f) roomNorm * 1.35f else 0f
                val pinnaAir = if (fc >= 2400f) surroundNorm * 1.65f * min(1f, (fc - 2400f) / 5600f) else 0f
                val combPhase = sin((i.toDouble() * (0.55 + roomNorm * 0.35))).toFloat()
                val decorrelationDb = combPhase * surroundNorm * 1.15f * (if (fc >= 320f) 1f else 0.25f)
                binauralLeft = roomWarmth + pinnaAir + decorrelationDb
                binauralRight = roomWarmth + pinnaAir - decorrelationDb
            }

            var karaokeLeft = 0f
            var karaokeRight = 0f
            if (karaokeActive && fc in 300f..3500f) {
                val sideComb = if (i % 2 == 0) 2.6f * karaokeNorm else -2.6f * karaokeNorm
                karaokeLeft = sideComb
                karaokeRight = -sideComb
            }

            val morphDb = if (targetMorphActive) {
                TargetCurveMorphEngine.evaluateAtFrequencyDb(fc, targetCurveMorph)
            } else 0f

            val (earLeftDb, earRightDb) = if (hearingActive && hearingProfile != null) {
                AudiogramCalibrationEngine.evaluatePerEarCompensationAtHz(fc, hearingProfile)
            } else 0f to 0f

            val (htLeftDb, htRightDb) = if (headTrackActive) {
                HeadTrackingSpatialController.computeHrtfChannelOffsetsDb(
                    freqHz = fc,
                    azimuthDeg = headTracking.azimuthDeg,
                    elevationDeg = headTracking.elevationDeg,
                    headTrackingEnabled = headTracking.enabled,
                    bs2bCrossfeedEnabled = headTracking.bs2bCrossfeedEnabled
                )
            } else 0f to 0f

            val (fxLeftDb, fxRightDb) = if (studioFxActive) {
                evaluateStudioSpatialPostOffsetsDb(fc, i, config.studioSpatialFx)
            } else 0f to 0f

            val leftGain = (
                basePostGains[i] + orbitLeft + binauralLeft + karaokeLeft +
                    morphDb + earLeftDb + htLeftDb + fxLeftDb
                ).coerceIn(-24f, 24f)
            val rightGain = (
                basePostGains[i] + orbitRight + binauralRight + karaokeRight +
                    morphDb + earRightDb + htRightDb + fxRightDb
                ).coerceIn(-24f, 24f)
            postEqLeft.setBand(i, DynamicsProcessing.EqBand(true, postCutoffs[i], leftGain))
            postEqRight.setBand(i, DynamicsProcessing.EqBand(true, postCutoffs[i], rightGain))
        }
        dp.setPostEqByChannelIndex(0, postEqLeft)
        dp.setPostEqByChannelIndex(1, postEqRight)
    }

    fun computeVirtualizerAndBassStrength(
        config: PersistedDspConfig,
        isCallVoice: Boolean
    ): Pair<Short, Short> {
        val fx = config.studioSpatialFx
        val baseVirt = ((config.virtualizerPercent.coerceIn(0f, 100f) / 100f) * 1000f)
            .roundToInt()
            .coerceIn(0, 1000)
        val binauralVirt = if (config.binaural3dEnabled && !isCallVoice) {
            val intensity = config.binauralSurroundIntensityPercent.coerceIn(0f, 100f) / 100f
            val room = config.binauralRoomSizePercent.coerceIn(0f, 100f) / 100f
            ((intensity * 0.78f + room * 0.22f) * 1000f).roundToInt().coerceIn(200, 1000)
        } else {
            0
        }
        val orbitVirt = if (config.orbit3dEnabled && !isCallVoice) 780 else 0
        val karaokeVirt = if (config.karaokeVocalRemoverEnabled && !isCallVoice) {
            ((config.karaokeStrengthPercent.coerceIn(10f, 100f) / 100f) * 680f).roundToInt()
        } else 0
        val studioFxVirt = if (!isCallVoice) {
            var v = 0
            if (fx.hrtfEnabled) v = max(v, 540)
            if (fx.firConvolverEnabled) v = max(v, 420)
            if (fx.midSideEqEnabled && fx.sideGainDb > 0.25f) {
                v = max(v, ((fx.sideGainDb.coerceIn(0f, 6f) / 6f) * 760f).roundToInt())
            }
            if (fx.crossfeedEnabled) {
                v = max(v, ((fx.crossfeedStrengthPercent.coerceIn(0f, 100f) / 100f) * 320f).roundToInt())
            }
            v
        } else 0

        val rawVirt = max(max(baseVirt, karaokeVirt), max(max(binauralVirt, orbitVirt), studioFxVirt))
        val narrowedVirt = if (!isCallVoice && fx.midSideEqEnabled && fx.sideGainDb < -0.25f) {
            val scale = (1f + (fx.sideGainDb.coerceIn(-6f, 0f) / 6f) * 0.75f).coerceIn(0.2f, 1f)
            (rawVirt * scale).roundToInt()
        } else {
            rawVirt
        }
        val virtStrength = narrowedVirt.coerceIn(0, 1000).toShort()

        val bassStrength = if (isCallVoice) {
            0.toShort()
        } else {
            ((config.bassBoostPercent.coerceIn(0f, 100f) * 5.8f) +
                (config.subBassPunchPercent.coerceIn(0f, 100f) * 4.2f))
                .roundToInt()
                .coerceIn(0, 1000)
                .toShort()
        }
        return virtStrength to bassStrength
    }
}
