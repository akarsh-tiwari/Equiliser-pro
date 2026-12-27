package com.equiliser.dsp.audio.dsp.spatial

import android.media.audiofx.DynamicsProcessing
import com.equiliser.dsp.audio.HearingProfile
import com.equiliser.dsp.audio.calibration.AudiogramCalibrationEngine
import com.equiliser.dsp.audio.calibration.HeadTrackingSpatialController
import com.equiliser.dsp.audio.calibration.HeadTrackingState
import com.equiliser.dsp.audio.calibration.TargetCurveMorphEngine
import com.equiliser.dsp.audio.calibration.TargetCurveMorphState
import com.equiliser.dsp.model.PersistedDspConfig
import kotlin.math.abs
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
    val dynamicEqEnabled: Boolean = false,
    val dynamicEqThresholdDb: Float = -18.0f,
    val suppressor24BandEnabled: Boolean = false,
    val suppressor24BandDepthPercent: Float = 35.0f,
    val midSideEqEnabled: Boolean = false,
    val midGainDb: Float = 0.0f,
    val sideGainDb: Float = 0.0f,
    val analogExciterEnabled: Boolean = false,
    val analogExciterDrivePercent: Float = 25.0f,
    val firConvolverEnabled: Boolean = false,
    val firConvolverIrName: String = "Studio Reference Room (48 kHz .wav)",
    val crossfeedEnabled: Boolean = false,
    val crossfeedStrengthPercent: Float = 30.0f,
    val hrtfEnabled: Boolean = false,
    val hrtfRoomPreset: String = "Nearfield Mastering Booth"
)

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

        if (!binauralActive && !orbitActive && !karaokeActive && !targetMorphActive &&
            !hearingActive && !headTrackActive && abs(pan) < 0.02f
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

            val leftGain = (
                basePostGains[i] + orbitLeft + binauralLeft + karaokeLeft +
                    morphDb + earLeftDb + htLeftDb
                ).coerceIn(-24f, 24f)
            val rightGain = (
                basePostGains[i] + orbitRight + binauralRight + karaokeRight +
                    morphDb + earRightDb + htRightDb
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
        val virtStrength = max(max(baseVirt, karaokeVirt), max(binauralVirt, orbitVirt)).toShort()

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
