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
    fun speakerPresetsExposeSpecifiedBandGainsAndAutoTrim() {
        val home = requireNotNull(BuiltInPresets.findById("speaker_home_theater"))
        assertEquals(4.5f, gain(home.bands, 31f), 0.001f)
        assertEquals(5.5f, gain(home.bands, 62f), 0.001f)
        assertEquals(-2.0f, gain(home.bands, 250f), 0.001f)
        assertEquals(-1.5f, gain(home.bands, 500f), 0.001f)
        assertEquals(3.5f, gain(home.bands, 2_000f), 0.001f)
        assertEquals(4.0f, gain(home.bands, 4_000f), 0.001f)
        assertEquals(3.0f, gain(home.bands, 8_000f), 0.001f)
        assertEquals(2.5f, gain(home.bands, 16_000f), 0.001f)
        assertEquals(55f, home.virtualizerPercent, 0.001f)
        assertEquals(-3.5f, home.preampDb, 0.001f)
        assertTrue(home.autoPreamp)

        val party = requireNotNull(BuiltInPresets.findById("speaker_party_large_dj"))
        assertEquals(-12f, gain(party.bands, 31f), 0.001f)
        assertEquals(6.5f, gain(party.bands, 62f), 0.001f)
        assertEquals(6f, gain(party.bands, 125f), 0.001f)
        assertEquals(-3f, gain(party.bands, 500f), 0.001f)
        assertEquals(4f, gain(party.bands, 4_000f), 0.001f)
        assertEquals(5.5f, gain(party.bands, 8_000f), 0.001f)
        assertEquals(4.5f, gain(party.bands, 16_000f), 0.001f)
        assertEquals(-4.5f, party.preampDb, 0.001f)

        val small = requireNotNull(BuiltInPresets.findById("speaker_small_clarity"))
        assertEquals(-12f, gain(small.bands, 31f), 0.001f)
        assertEquals(-6f, gain(small.bands, 62f), 0.001f)
        assertEquals(3f, gain(small.bands, 125f), 0.001f)
        assertEquals(4f, gain(small.bands, 2_000f), 0.001f)
        assertEquals(3.5f, gain(small.bands, 4_000f), 0.001f)
    }

    private fun gain(bands: List<com.equiliser.dsp.model.EqBandConfig>, frequencyHz: Float): Float =
        requireNotNull(bands.firstOrNull { it.frequencyHz == frequencyHz }).gainDb
}
