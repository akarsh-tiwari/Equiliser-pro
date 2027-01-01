package com.equiliser.dsp.audio.mic

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.util.Random
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.sin
import kotlin.math.sqrt

class LiveMicDspProcessorTest {

    private fun fillFormantVoice(
        out: FloatArray,
        sampleRate: Double,
        startSample: Int,
        amplitude: Double
    ) {
        for (i in out.indices) {
            val t = (startSample + i) / sampleRate
            // Multi-formant harmonic voice synthesis (F0=180Hz, F1=540Hz, F2=1260Hz, F3=2340Hz)
            val s = 0.42 * sin(2.0 * PI * 180.0 * t) +
                0.32 * sin(2.0 * PI * 540.0 * t) +
                0.18 * sin(2.0 * PI * 1260.0 * t) +
                0.08 * sin(2.0 * PI * 2340.0 * t)
            out[i] = (s * amplitude).toFloat()
        }
    }

    @Test
    fun whiteNoiseAndSelfNoiseProduceExactZeroFloor() {
        val dsp = LiveMicDspProcessor()
        dsp.prepare(48000)
        dsp.updateParams(LiveMicPreset.STAGE_ANNOUNCER.params.copy(strictVoiceVadEnabled = true))

        val rng = Random(42L)
        val block = 512
        val input = FloatArray(block)
        val output = FloatArray(block)

        repeat(40) {
            for (i in 0 until block) {
                // Static white noise / ADC self-noise even moderately audible
                input[i] = ((rng.nextDouble() * 2.0 - 1.0) * 0.04).toFloat()
            }
            dsp.processBlock(input, output, block, muted = false, safetyAttenuation = false)
        }

        assertFalse("VAD must reject static white noise", dsp.isHumanSpeaking)
        assertFalse("Gate must remain closed on static white noise", dsp.isGateOpen)
        assertEquals("Output RMS must be exact 0.0f on noise", 0f, dsp.lastOutputRms, 0f)
        assertEquals("Output Peak must be exact 0.0f on noise", 0f, dsp.lastOutputPeak, 0f)
        assertEquals("All output samples must be exact 0.0f", 0f, output.maxOf { abs(it) }, 0f)
        for (idx in dsp.spectrum16.indices) {
            assertEquals("Spectrum bin $idx must be exact 0.0f on noise", 0f, dsp.spectrum16[idx], 0f)
        }
    }

    @Test
    fun micScratchAndSubBassTapAreRejectedWithZeroOutput() {
        val dsp = LiveMicDspProcessor()
        dsp.prepare(48000)
        dsp.updateParams(LiveMicPreset.CRISP_MEGAPHONE.params.copy(strictVoiceVadEnabled = true))

        val block = 512
        val scratch = FloatArray(block)
        val output = FloatArray(block)
        val rng = Random(7L)

        // 1) High-frequency finger scratch burst (>5 kHz noise-like transient)
        repeat(15) { b ->
            for (i in 0 until block) {
                val t = (b * block + i) / 48000.0
                scratch[i] = (0.35 * sin(2.0 * PI * 7200.0 * t) + 0.15 * (rng.nextDouble() * 2.0 - 1.0)).toFloat()
            }
            dsp.processBlock(scratch, output, block, muted = false, safetyAttenuation = false)
        }
        assertFalse("Scratch burst must not trigger human voice VAD", dsp.isHumanSpeaking)
        assertEquals("Scratch output must be exact 0.0f", 0f, dsp.lastOutputRms, 0f)

        // 2) Single sharp sub-85 Hz table bump / tap impulse
        val tap = FloatArray(block)
        tap[12] = 0.85f
        tap[13] = -0.60f
        tap[14] = 0.30f
        dsp.processBlock(tap, output, block, muted = false, safetyAttenuation = false)
        assertFalse("Single tap impulse must not trigger human voice VAD", dsp.isHumanSpeaking)
        assertEquals("Tap output must be exact 0.0f", 0f, dsp.lastOutputRms, 0f)
    }

    @Test
    fun formantHumanVoiceTriggersSpeakingCallbackAndReturnsToExactZero() {
        val events = mutableListOf<Boolean>()
        val dsp = LiveMicDspProcessor { speaking -> events.add(speaking) }
        dsp.prepare(48000)
        dsp.updateParams(LiveMicPreset.STAGE_ANNOUNCER.params.copy(strictVoiceVadEnabled = true))

        val block = 512
        val input = FloatArray(block)
        val output = FloatArray(block)

        // Feed ~420ms of formant vocal signal
        var sampleCursor = 0
        repeat(40) {
            fillFormantVoice(input, 48000.0, sampleCursor, 0.08)
            sampleCursor += block
            dsp.processBlock(input, output, block, muted = false, safetyAttenuation = false)
        }
        assertTrue("VAD should detect sustained human formant voice", dsp.isHumanSpeaking)
        assertTrue("Callback should have fired speaking=true", events.contains(true))
        assertTrue("Output RMS should be non-zero during voice (rms=${dsp.lastOutputRms})", dsp.lastOutputRms > 0.05f)

        // Feed ~640ms of silence (exceeds 300ms hold + ~175ms release tail to snap to exact 0.0f)
        input.fill(0f)
        repeat(60) {
            dsp.processBlock(input, output, block, muted = false, safetyAttenuation = false)
        }
        assertFalse("VAD should return to false after silence exceeds hold window", dsp.isHumanSpeaking)
        assertTrue("Callback should have fired speaking=false", events.lastOrNull() == false)
        assertEquals("Output RMS must return to exact 0.0f after silence", 0f, dsp.lastOutputRms, 0f)
        for (idx in dsp.spectrum16.indices) {
            assertEquals("Spectrum bin $idx must return to exact 0.0f", 0f, dsp.spectrum16[idx], 0f)
        }
    }

    @Test
    fun whisperBoostRaisesQuietSpeechWithoutClipping() {
        val dsp = LiveMicDspProcessor()
        dsp.prepare(48000)
        dsp.updateParams(LiveMicPreset.WHISPER_BOOST.params.copy(strictVoiceVadEnabled = true))

        val block = 512
        val input = FloatArray(block)
        val output = FloatArray(block)
        var lastRms = 0f
        var maxPeak = 0f
        var sampleCursor = 0

        repeat(65) {
            // Quiet -34 dBFS RMS multi-formant human whisper (~0.020 RMS)
            fillFormantVoice(input, 48000.0, sampleCursor, 0.05)
            sampleCursor += block
            dsp.processBlock(input, output, block, muted = false, safetyAttenuation = false)
            var sq = 0.0
            for (s in output) {
                sq += s * s
                val a = abs(s)
                if (a > maxPeak) maxPeak = a
            }
            lastRms = sqrt(sq / block).toFloat()
        }

        assertTrue("Expected VAD to open on quiet human whisper", dsp.isHumanSpeaking)
        assertTrue("Expected Whisper Boost AGC to lift quiet speech >3x above 0.020 input (rms=$lastRms)", lastRms > 0.06f)
        assertTrue("Expected soft-knee limiter to prevent digital clipping (peak=$maxPeak)", maxPeak <= 1.0f)
    }

    @Test
    fun noiseGateMutesLowBackgroundHiss() {
        val dsp = LiveMicDspProcessor()
        dsp.prepare(48000)
        dsp.updateParams(LiveMicPreset.STAGE_ANNOUNCER.params.copy(noiseGateEnabled = true, noiseGateThresholdDb = -35f))

        val block = 512
        val input = FloatArray(block) { i -> (if (i % 2 == 0) 1f else -1f) * 0.001f }
        val output = FloatArray(block)
        repeat(20) {
            dsp.processBlock(input, output, block, muted = false, safetyAttenuation = false)
        }

        assertFalse("Gate should stay closed on low background hiss", dsp.isGateOpen)
        assertEquals("Output RMS should be exact zero", 0f, dsp.lastOutputRms, 0f)
    }

    @Test
    fun mutedAndSafetyAttenuationModesBehaveCorrectly() {
        val dsp = LiveMicDspProcessor()
        dsp.prepare(48000)
        dsp.updateParams(LiveMicPreset.CRISP_MEGAPHONE.params)

        val block = 512
        val input = FloatArray(block)
        fillFormantVoice(input, 48000.0, 0, 0.22)
        val mutedOut = FloatArray(block)
        dsp.processBlock(input, mutedOut, block, muted = true, safetyAttenuation = false)
        assertEquals(0f, mutedOut.maxOf { abs(it) }, 0f)

        val fullOut = FloatArray(block)
        val safeOut = FloatArray(block)
        var cursor = 0
        repeat(20) {
            fillFormantVoice(input, 48000.0, cursor, 0.22)
            cursor += block
            dsp.processBlock(input, fullOut, block, muted = false, safetyAttenuation = false)
        }
        val fullPeak = fullOut.maxOf { abs(it) }
        repeat(15) {
            fillFormantVoice(input, 48000.0, cursor, 0.22)
            cursor += block
            dsp.processBlock(input, safeOut, block, muted = false, safetyAttenuation = true)
        }
        val safePeak = safeOut.maxOf { abs(it) }
        assertTrue("Safety attenuation should sharply reduce output gain (safe=$safePeak, full=$fullPeak)", safePeak < fullPeak * 0.35f)
    }

    @Test
    fun rumbleFilterAttenuatesSub35HzBreathThump() {
        val dsp = LiveMicDspProcessor()
        dsp.prepare(48000)
        dsp.updateParams(
            LiveMicParams(
                preampGainDb = 0f,
                bassBoostDb = 0f,
                vocalPresenceDb = 0f,
                rumbleHpfHz = 95f,
                noiseGateEnabled = false,
                strictVoiceVadEnabled = false,
                dePlosiveEnabled = false,
                agcEnabled = false,
                compRatio = 1f,
                freqShiftEnabled = false,
                autoNotchEnabled = false,
                panicDuckingEnabled = false
            )
        )
        val block = 512
        val input = FloatArray(block)
        val output = FloatArray(block)
        var phase = 0.0
        repeat(30) {
            for (i in 0 until block) {
                input[i] = (sin(phase) * 0.5).toFloat()
                phase += 2.0 * PI * 25.0 / 48000.0
            }
            dsp.processBlock(input, output, block, muted = false, safetyAttenuation = false)
        }
        assertTrue("Expected 25 Hz rumble to be strongly attenuated (rms=${dsp.lastOutputRms})", dsp.lastOutputRms < 0.06f)
    }
}
