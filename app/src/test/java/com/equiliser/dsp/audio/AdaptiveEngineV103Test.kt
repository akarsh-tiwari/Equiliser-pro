package com.equiliser.dsp.audio

import com.equiliser.dsp.model.DspConstants
import com.equiliser.dsp.model.EqBandConfig
import com.equiliser.dsp.model.LearnedEqTasteProfile
import com.equiliser.dsp.model.PersistedDspConfig
import com.equiliser.dsp.model.QuickTileTapMode
import com.equiliser.dsp.model.VisualizerFrame
import com.equiliser.dsp.preset.BuiltInPresets
import com.equiliser.dsp.tile.EquiliserTileService
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File
import java.nio.ByteBuffer
import java.nio.ByteOrder
import kotlin.math.PI
import kotlin.math.sin

class AdaptiveEngineV103Test {

    @Test
    fun tfliteModelAssetExistsIsCompactAndValidTfl3() {
        val candidates = listOf(
            File("src/main/assets/${LiteRtAudioClassifier.MODEL_ASSET_NAME}"),
            File("app/src/main/assets/${LiteRtAudioClassifier.MODEL_ASSET_NAME}")
        )
        val modelFile = candidates.firstOrNull { it.exists() }
        assertNotNull("Expected TFLite model asset to exist", modelFile)
        val bytes = modelFile!!.readBytes()
        assertTrue(
            "Model size ${bytes.size} should be between 1 MB and 3 MB",
            bytes.size in 1_000_000..3_000_000
        )
        val magic = String(bytes, 4, 4, Charsets.US_ASCII)
        assertEquals("TFL3", magic)

        val bb = ByteBuffer.wrap(bytes).order(ByteOrder.LITTLE_ENDIAN)
        val rootPos = bb.getInt(0)
        assertTrue("Root offset must be positive", rootPos > 0 && rootPos < bytes.size)
        val vtablePos = rootPos - bb.getInt(rootPos)
        val versionSlot = bb.getShort(vtablePos + 4).toInt() and 0xFFFF
        val modelVersion = bb.getInt(rootPos + versionSlot)
        assertEquals("Model schema version must be 3", 3, modelVersion)
    }

    @Test
    fun featureExtractorDistinguishesBassFromSpeechAndExtractsBoundedFeatures() {
        val extractor = AudioFeatureExtractor()
        val vecBass = FloatArray(32)
        val vecSpeech = FloatArray(32)

        val bassSpec = FloatArray(32) { b -> if (b <= 7) 0.85f else 0.12f }
        val bassWave = FloatArray(64) { i -> (sin(i * 0.25) * 0.7f).toFloat() }
        val bassFrame = VisualizerFrame(
            spectrum = bassSpec,
            waveform = bassWave,
            subBassLevel = 0.82f,
            vocalMidLevel = 0.14f,
            highShimmerLevel = 0.08f,
            overallRms = 0.52f,
            isAudioActive = true,
            isUsingFallbackSynthesis = false
        )

        val speechSpec = FloatArray(32) { b -> if (b in 10..22) 0.78f else 0.10f }
        val speechWave = FloatArray(64) { i -> (sin(i * 1.4) * 0.35f).toFloat() }
        val speechFrame = VisualizerFrame(
            spectrum = speechSpec,
            waveform = speechWave,
            subBassLevel = 0.08f,
            vocalMidLevel = 0.74f,
            highShimmerLevel = 0.18f,
            overallRms = 0.28f,
            isAudioActive = true,
            isUsingFallbackSynthesis = false
        )

        val flatBands = PersistedDspConfig.defaultFlatBands()
        val bassSnap = requireNotNull(extractor.extract(bassFrame, flatBands, 0f, true, outVector32 = vecBass))
        extractor.reset()
        val speechSnap = requireNotNull(extractor.extract(speechFrame, flatBands, 0f, true, outVector32 = vecSpeech))

        assertTrue("Bass ratio should be higher for bass frame", bassSnap.bassToMidHighRatio > speechSnap.bassToMidHighRatio)
        assertTrue("Spectral centroid should be higher for speech frame", speechSnap.spectralCentroid > bassSnap.spectralCentroid)
        assertTrue("ZCR should be higher for speech waveform", speechSnap.zeroCrossingRate > bassSnap.zeroCrossingRate)
        assertTrue("All bass features must be finite and in [-1, 1]", vecBass.all { it.isFinite() && it in -1f..1f })
        assertTrue("All speech features must be finite and in [-1, 1]", vecSpeech.all { it.isFinite() && it in -1f..1f })
    }

    @Test
    fun smartAutoClassifierEnforcesHysteresisAndProducesNormalizedBlendWeights() {
        val classifier = SmartAutoPresetClassifier(evalIntervalMs = 0L)
        val flatBands = PersistedDspConfig.defaultFlatBands()
        val heavyBassFrame = VisualizerFrame(
            spectrum = FloatArray(32) { b -> if (b <= 7) 0.90f else 0.10f },
            waveform = FloatArray(64) { i -> (sin(2.0 * PI * i / 32.0) * 0.8f).toFloat() },
            subBassLevel = 0.88f,
            vocalMidLevel = 0.12f,
            highShimmerLevel = 0.06f,
            overallRms = 0.56f,
            isAudioActive = true,
            isUsingFallbackSynthesis = false
        )

        val first = requireNotNull(
            classifier.evaluateDetailed(heavyBassFrame, "bollywood_hindi_vocals", flatBands, 0f, true, nowMs = 1_000L)
        )
        assertFalse("Must not flicker on first single window", first.shouldSwitchDominant)
        val sumW = first.blendWeights.sumOf { it.weight.toDouble() }.toFloat()
        assertEquals("Blend weights must sum to 1.0", 1.0f, sumW, 0.01f)

        // Quiet intro frame must hold without triggering a switch
        val quietFrame = VisualizerFrame(
            spectrum = FloatArray(32) { 0.01f },
            waveform = FloatArray(64) { 0f },
            overallRms = 0.01f,
            isAudioActive = true,
            isUsingFallbackSynthesis = false
        )
        assertEquals(
            null,
            classifier.evaluateDetailed(quietFrame, "bollywood_hindi_vocals", flatBands, 0f, true, nowMs = 2_000L)
        )

        // Feed consistent windows past 3s stability window
        classifier.evaluateDetailed(heavyBassFrame, "bollywood_hindi_vocals", flatBands, 0f, true, nowMs = 2_500L)
        classifier.evaluateDetailed(heavyBassFrame, "bollywood_hindi_vocals", flatBands, 0f, true, nowMs = 3_000L)
        val confirmed = requireNotNull(
            classifier.evaluateDetailed(heavyBassFrame, "bollywood_hindi_vocals", flatBands, 0f, true, nowMs = 6_200L)
        )
        assertTrue("Consistent candidate past stability window should switch", confirmed.shouldSwitchDominant)
    }

    @Test
    fun curveBlenderMorphsWeightedCurvesAndProtectsBassHeadroom() {
        val blender = AdaptiveCurveBlender()
        val bollywood = requireNotNull(BuiltInPresets.findById("bollywood_hindi_vocals"))
        val subBass = requireNotNull(BuiltInPresets.findById("sub_bass_cannon_808"))
        val weights = listOf(
            PresetBlendWeight(bollywood.id, 0.60f),
            PresetBlendWeight(subBass.id, 0.40f)
        )

        val blended = blender.blend(
            blendWeights = weights,
            allPresets = BuiltInPresets.ALL,
            personalizationBandOffsets = FloatArray(10) { if (it == 0) 4.0f else 0f },
            personalizationBassDelta = 25f
        )

        assertEquals(bollywood.id, blended.dominantPresetId)
        assertEquals(10, blended.bands.size)
        assertTrue("Headroom preamp compensation should be negative on bass-heavy blend", blended.headroomPreampCompensationDb < 0f)
        assertTrue("Soft-knee clamp must prevent extreme positive spikes", blended.bands.all { it.gainDb <= 11.0f && it.gainDb >= DspConstants.MIN_BAND_GAIN_DB })
        assertTrue("Blend summary should show percentage mix", blended.blendSummaryLabel.contains("60%") && blended.blendSummaryLabel.contains("40%"))
    }

    @Test
    fun personalizationEmaConvergesSmoothlyWithinBounds() {
        val delta = FloatArray(10) { idx -> if (idx == 0) 3.0f else 0f }
        var profile: LearnedEqTasteProfile? = null
        repeat(8) { step ->
            profile = AdaptivePersonalizationEngine.updateProfileEma(
                existing = profile,
                key = "BLUETOOTH",
                deltaBands10 = delta,
                deltaBass = 10f,
                deltaVirt = -5f,
                nowMs = 1_000L + step * 1_000L
            )
        }
        val finalProfile = requireNotNull(profile)
        assertEquals(8, finalProfile.sampleCount)
        assertTrue("EMA band 0 should converge near +3.0 dB", finalProfile.bandOffsetsDb[0] in 2.6f..3.1f)
        assertTrue("EMA bass delta should converge toward +10%", finalProfile.bassBoostDelta in 8.0f..10.5f)
        assertTrue("EMA virt delta should converge toward -5%", finalProfile.virtualizerDelta in -5.5f..-3.8f)
    }

    @Test
    fun quickTileSubtitleMatchesActiveModeAndManualFormat() {
        val aiCfg = PersistedDspConfig(
            dspEnabled = true,
            aiAdaptivePresetMode = true,
            autoGenrePresetMode = false
        )
        assertEquals(
            "AI Adaptive • Bollywood",
            EquiliserTileService.formatQuickTileSubtitle(aiCfg, "Bollywood", 1, 4, "Harman")
        )

        val smartCfg = PersistedDspConfig(
            dspEnabled = true,
            autoGenrePresetMode = true,
            aiAdaptivePresetMode = false
        )
        assertEquals(
            "Smart Auto • Sub-Bass",
            EquiliserTileService.formatQuickTileSubtitle(smartCfg, "Sub-Bass", 2, 4, "Harman")
        )

        val manualCfg = PersistedDspConfig(
            dspEnabled = true,
            autoGenrePresetMode = false,
            aiAdaptivePresetMode = false,
            quickTileTapMode = QuickTileTapMode.CYCLE_FAVORITES_AND_OFF
        )
        assertEquals(
            "Harman (1/4)",
            EquiliserTileService.formatQuickTileSubtitle(manualCfg, "Harman", 0, 4, "Harman")
        )

        val offCfg = manualCfg.copy(dspEnabled = false)
        assertEquals(
            "Off • Tap: Harman",
            EquiliserTileService.formatQuickTileSubtitle(offCfg, "Harman", 0, 4, "Harman")
        )
    }
}
