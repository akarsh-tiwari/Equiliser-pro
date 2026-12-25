package com.equiliser.dsp.audio

import com.equiliser.dsp.model.DspConstants
import com.equiliser.dsp.preset.BuiltInPresets
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class DspTuningTest {

    @Test
    fun gainRampUses450MillisecondSmoothCurve() {
        assertEquals(450L, DspConstants.GAIN_RAMP_DURATION_MS)
        assertEquals(0f, DspTuning.smoothRampFraction(0f), 0.0001f)
        assertEquals(0.5f, DspTuning.smoothRampFraction(0.5f), 0.0001f)
        assertEquals(1f, DspTuning.smoothRampFraction(1f), 0.0001f)
        assertTrue(DspTuning.smoothRampFraction(0.25f) < DspTuning.smoothRampFraction(0.5f))
        assertTrue(DspTuning.smoothRampFraction(0.5f) < DspTuning.smoothRampFraction(0.75f))
    }

    @Test
    fun smartAutoRequiresThreeSecondsOfStableCandidate() {
        val debouncer = AutoPresetStabilityDebouncer()

        assertNull(debouncer.update("party", "home", 1_000L))
        assertNull(debouncer.update("party", "home", 3_999L))
        assertEquals("party", debouncer.update("party", "home", 4_000L))
        assertNull(debouncer.update("home", "home", 4_100L))
    }

    @Test
    fun changedCandidateRestartsStabilityWindow() {
        val debouncer = AutoPresetStabilityDebouncer()

        assertNull(debouncer.update("party", "home", 0L))
        assertNull(debouncer.update("cinema", "home", 2_500L))
        assertNull(debouncer.update("cinema", "home", 5_499L))
        assertEquals("cinema", debouncer.update("cinema", "home", 5_500L))
    }

    @Test
    fun volumeGuardAppliesSoftKneeAndNeverExceedsPeakCeiling() {
        assertEquals(-4.0f, DspTuning.limitPeakDbfs(-4.0f), 0.0001f)
        assertTrue(DspTuning.limitPeakDbfs(-2.0f) < -2.0f)
        for (peak in listOf(-0.5f, 0f, 6f, 18f)) {
            assertTrue(
                "Output $peak dBFS exceeded the ceiling",
                DspTuning.limitPeakDbfs(peak) <= DspConstants.LIMITER_THRESHOLD_DBFS
            )
        }
    }

    @Test
    fun builtInPresetsHave28CanonicalProfilesAndHdCallClarity() {
        assertEquals(28, BuiltInPresets.ALL.size)
        assertTrue(BuiltInPresets.findById("gaming_esports_battle_royale") != null)

        val callClarity = requireNotNull(BuiltInPresets.findById(BuiltInPresets.CALL_VOICE_PRESET_ID))
        assertEquals(100f, callClarity.highPassHz, 0.001f)
        assertEquals(0f, callClarity.bassBoostPercent, 0.001f)
        assertEquals(0f, callClarity.virtualizerPercent, 0.001f)
        assertTrue(callClarity.mbcEnabled)
        assertTrue(callClarity.limiterEnabled)
        assertTrue(gain(callClarity.bands, 1_000f) >= 2.0f)
        assertTrue(gain(callClarity.bands, 2_000f) >= 3.5f)
        assertTrue(gain(callClarity.bands, 4_000f) >= 3.0f)
        assertTrue(gain(callClarity.bands, 31f) <= -6.0f)
    }

    @Test
    fun speakerPresetsExposeUnifiedAndFullDspFeatureSupport() {
        val unified = requireNotNull(BuiltInPresets.findById("speaker_unified"))
        assertEquals("Speaker", unified.name)
        assertEquals(unified.id, BuiltInPresets.findById("speaker")?.id)
        assertEquals(2.5f, gain(unified.bands, 31f), 0.001f)
        assertEquals(4.0f, gain(unified.bands, 62f), 0.001f)
        assertEquals(45f, unified.highPassHz, 0.001f)
        assertEquals(28f, unified.bassBoostPercent, 0.001f)
        assertEquals(35f, unified.virtualizerPercent, 0.001f)
        assertEquals(2.0f, unified.volumeBoostDb, 0.001f)
        assertTrue(unified.mbcEnabled)
        assertTrue(unified.limiterEnabled)

        val home = requireNotNull(BuiltInPresets.findById("speaker_home_theater"))
        assertEquals(4.5f, gain(home.bands, 31f), 0.001f)
        assertEquals(5.5f, gain(home.bands, 62f), 0.001f)
        assertEquals(-2.0f, gain(home.bands, 250f), 0.001f)
        assertEquals(-1.5f, gain(home.bands, 500f), 0.001f)
        assertEquals(3.5f, gain(home.bands, 2_000f), 0.001f)
        assertEquals(4.0f, gain(home.bands, 4_000f), 0.001f)
        assertEquals(3.0f, gain(home.bands, 8_000f), 0.001f)
        assertEquals(2.5f, gain(home.bands, 16_000f), 0.001f)
        assertEquals(35f, home.bassBoostPercent, 0.001f)
        assertEquals(55f, home.virtualizerPercent, 0.001f)
        assertEquals(2.0f, home.volumeBoostDb, 0.001f)
        assertEquals(30f, home.highPassHz, 0.001f)
        assertEquals(0.0f, home.preampDb, 0.001f)
        assertTrue(home.mbcEnabled)
        assertTrue(home.autoPreamp)

        val party = requireNotNull(BuiltInPresets.findById("speaker_party"))
        assertEquals(party.id, BuiltInPresets.findById("speaker_party_large_dj")?.id)
        assertEquals(0.0f, gain(party.bands, 31f), 0.001f)
        assertEquals(6.5f, gain(party.bands, 62f), 0.001f)
        assertEquals(6.0f, gain(party.bands, 125f), 0.001f)
        assertEquals(-3.0f, gain(party.bands, 500f), 0.001f)
        assertEquals(4.0f, gain(party.bands, 4_000f), 0.001f)
        assertEquals(5.5f, gain(party.bands, 8_000f), 0.001f)
        assertEquals(4.5f, gain(party.bands, 16_000f), 0.001f)
        assertEquals(45f, party.bassBoostPercent, 0.001f)
        assertEquals(25f, party.virtualizerPercent, 0.001f)
        assertEquals(2.5f, party.volumeBoostDb, 0.001f)
        assertEquals(35f, party.highPassHz, 0.001f)
        assertTrue(party.mbcEnabled)

        val small = requireNotNull(BuiltInPresets.findById("speaker_small_clarity"))
        assertEquals(-10.0f, gain(small.bands, 31f), 0.001f)
        assertEquals(-8.0f, gain(small.bands, 62f), 0.001f)
        assertEquals(3.0f, gain(small.bands, 125f), 0.001f)
        assertEquals(4.0f, gain(small.bands, 2_000f), 0.001f)
        assertEquals(3.5f, gain(small.bands, 4_000f), 0.001f)
        assertEquals(15f, small.bassBoostPercent, 0.001f)
        assertEquals(22f, small.virtualizerPercent, 0.001f)
        assertEquals(2.5f, small.volumeBoostDb, 0.001f)
        assertEquals(70f, small.highPassHz, 0.001f)
        assertTrue(small.mbcEnabled)
    }

    @Test
    fun earphoneGainStagingPreservesUnityLoudnessWithoutVolumeDrop() {
        for (presetId in listOf("harman_over_ear_2018", "airpods_pro_2_adaptive", "bollywood_hindi_vocals")) {
            val preset = requireNotNull(BuiltInPresets.findById(presetId))
            val midDelta = BiquadMath.perceptualMidbandGainDb(preset.bands, preset.bassBoostPercent)
            val effPreamp = BiquadMath.effectivePreampDb(
                manualPreampDb = preset.preampDb,
                autoPreamp = true,
                bands = preset.bands,
                bassBoostPercent = preset.bassBoostPercent
            )
            val perceivedLoudnessDb = midDelta + effPreamp
            assertTrue(
                "$presetId perceived loudness dropped below unity: $perceivedLoudnessDb dB (preamp=$effPreamp, mid=$midDelta)",
                perceivedLoudnessDb >= -0.6f
            )
        }

        val manual = BiquadMath.effectivePreampDb(
            manualPreampDb = 2.5f,
            autoPreamp = false,
            bands = requireNotNull(BuiltInPresets.findById("harman_over_ear_2018")).bands,
            bassBoostPercent = 12f
        )
        assertEquals(2.5f, manual, 0.001f)
    }

    private fun gain(bands: List<com.equiliser.dsp.model.EqBandConfig>, frequencyHz: Float): Float =
        requireNotNull(bands.firstOrNull { it.frequencyHz == frequencyHz }).gainDb
}
