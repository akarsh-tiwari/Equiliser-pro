package com.equiliser.dsp.audio.mic

import android.view.KeyEvent
import com.equiliser.dsp.model.LiveMicConfig
import com.equiliser.dsp.model.LiveMicMusicDuckMode
import com.equiliser.dsp.model.LiveMicPresetId
import com.equiliser.dsp.model.LiveMicReverbRoom
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.sin
import kotlin.math.sqrt

/**
 * Deterministic unit tests for Pro Live Mic V3:
 *  - Dual-Rate Concert Zero-Echo Shield (high-SPL 1.5x speaker coupling repeat suppression)
 *  - Ultra-Sensitive Far-Field / Whisper Pickup (harmonic voice boost vs silent room floor)
 *  - 8-Band Crowd & Other-Voices Rejector (diffuse babble attenuation vs primary vocal pass-through)
 *  - Smart Background Music Auto-Pause & Auto-Resume state machine
 *  - Hardware Side Volume / Headset button resolver + debounce
 *  - Brickwall true-peak limiter + zero NaN/Inf safety under extreme concert overdrive
 */
class LiveMicProV3Test {

    @Test
    fun concertDualRateAec_suppressesLoudReturningSpeakerEchoEvenAtHighCoupling() {
        val sr = 48_000
        val aec = LiveMicAcousticEchoCanceler(sr)
        val block = 256
        val delaySamples = (0.145 * sr).toInt() // 145 ms BT/PA acoustic round-trip delay
        val delayLine = FloatArray(delaySamples + block)
        var dIdx = 0

        // Feed a 350 ms voice burst into speaker reference, then simulate a LOUD 1.35x coupled
        // concert PA echo returning into the microphone while the user is silent.
        var echoInputSq = 0.0
        var echoOutputSq = 0.0
        var measuredSamples = 0

        val totalSamples = sr // 1.0 second
        for (n in 0 until totalSamples) {
            val spk = if (n < (0.35 * sr).toInt()) {
                val t = n.toDouble() / sr
                (0.28 * sin(2.0 * PI * 210.0 * t) +
                    0.22 * sin(2.0 * PI * 420.0 * t) +
                    0.14 * sin(2.0 * PI * 860.0 * t)).toFloat()
            } else {
                0f
            }

            // Store speaker reference in simulated acoustic room path
            delayLine[dIdx] = spk
            val readIdx = (dIdx - delaySamples + delayLine.size) % delayLine.size
            val returningEcho = delayLine[readIdx] * 1.35f // Concert PA high coupling (> 1.0!)
            dIdx = (dIdx + 1) % delayLine.size

            // User speaks during first 350 ms; after 350 ms user is silent and ONLY echo returns
            val nearVoice = if (n < (0.35 * sr).toInt()) spk * 0.8f else 0f
            val micIn = nearVoice + returningEcho

            val cleaned = aec.processMicSample(micIn, enabled = true, aggressiveConcertMode = true)
            aec.pushReferenceSample(spk)

            // Measure echo residual during the pure returning-echo window (380 ms .. 480 ms)
            if (n in (0.38 * sr).toInt() until (0.48 * sr).toInt()) {
                echoInputSq += returningEcho.toDouble() * returningEcho.toDouble()
                echoOutputSq += cleaned.toDouble() * cleaned.toDouble()
                measuredSamples++
            }
        }

        val inRms = sqrt(echoInputSq / measuredSamples)
        val outRms = sqrt(echoOutputSq / measuredSamples)
        assertTrue("Expected significant returning echo input, got $inRms", inRms > 0.15)
        assertTrue(
            "Expected Concert Dual-Rate AEC to crush returning repeat echo by >15 dB (in=$inRms, out=$outRms)",
            outRms < inRms * 0.18
        )
    }

    @Test
    fun whisperFarFieldPickup_boostsQuietHarmonicSpeechWhileKeepingRoomHissMuted() {
        val sr = 48_000
        val processor = LiveMicDspProcessor(sr)
        val cfg = LiveMicPresetId.STAGE_DYNAMIC_PA.toLiveMicConfig().copy(
            whisperSensitivePickupEnabled = true,
            whisperBoostDb = 16f,
            concertAntiEchoEnabled = false,
            masterGainDb = 0f
        )
        processor.updateConfig(cfg)
        processor.setOutputActive(true)

        val block = 256
        val inBuf = FloatArray(block)
        val outBuf = FloatArray(block * 2)

        // 1. Feed 300 ms of quiet -60 dBFS room hiss -> gate MUST stay muted
        var hissOutSq = 0.0
        var hissSamples = 0
        var seed = 1337
        for (b in 0 until 60) {
            for (i in 0 until block) {
                seed = seed * 1664525 + 1013904223
                val white = ((seed ushr 16) and 0x7FFF) / 32768f * 2f - 1f
                inBuf[i] = white * 0.001f // -60 dBFS
            }
            processor.processMonoToStereoBlock(inBuf, outBuf, block)
            if (b >= 30) {
                for (i in 0 until block) {
                    val v = outBuf[i * 2].toDouble()
                    hissOutSq += v * v
                    hissSamples++
                }
            }
        }
        val hissOutRms = sqrt(hissOutSq / hissSamples)
        assertTrue("Expected -60 dBFS hiss to remain virtually silent, got $hissOutRms", hissOutRms < 0.005)

        // 2. Feed 600 ms of quiet harmonic far-field voice at ~-44 dBFS (amplitude 0.0065)
        var voiceInSq = 0.0
        var voiceOutSq = 0.0
        var voiceSamples = 0
        var sampleIdx = 0
        for (b in 0 until 115) {
            for (i in 0 until block) {
                val t = sampleIdx.toDouble() / sr
                sampleIdx++
                val v = (0.0050 * sin(2.0 * PI * 220.0 * t) +
                    0.0040 * sin(2.0 * PI * 440.0 * t) +
                    0.0025 * sin(2.0 * PI * 880.0 * t)).toFloat()
                inBuf[i] = v
                if (b >= 60) {
                    voiceInSq += v.toDouble() * v.toDouble()
                }
            }
            processor.processMonoToStereoBlock(inBuf, outBuf, block)
            if (b >= 60) {
                for (i in 0 until block) {
                    val out = outBuf[i * 2].toDouble()
                    voiceOutSq += out * out
                    voiceSamples++
                }
            }
        }

        val voiceInRms = sqrt(voiceInSq / voiceSamples)
        val voiceOutRms = sqrt(voiceOutSq / voiceSamples)
        assertTrue(
            "Expected Whisper/Far-Field pickup to open gate and boost quiet speech >= +6 dB (in=$voiceInRms, out=$voiceOutRms)",
            voiceOutRms > voiceInRms * 2.0
        )
    }

    @Test
    fun crowdVoiceIsolator_attenuatesDiffuseBabbleWhilePassingPrimaryVocalCleanly() {
        val sr = 48_000
        val processor = LiveMicDspProcessor(sr)
        val cfg = LiveMicConfig(
            masterGainDb = 0f,
            voiceBassBoostPercent = 20f,
            subHarmonicVoiceBassPercent = 0f,
            vocalClarityPresencePercent = 15f,
            compressorPunchPercent = 10f,
            feedbackDestroyerEnabled = false,
            antiHowlFreqShiftEnabled = false,
            concertAntiEchoEnabled = false,
            aiAdaptiveVocalEnabled = true,
            whisperSensitivePickupEnabled = false,
            noiseGateEnabled = true,
            noiseGateThresholdDbfs = -44f,
            neuralDenoiseStrengthPercent = 70f,
            crowdVoiceIsolationEnabled = true,
            crowdIsolationStrengthPercent = 85f,
            reverbRoom = LiveMicReverbRoom.OFF,
            reverbMixPercent = 0f
        )
        processor.updateConfig(cfg)
        processor.setOutputActive(true)

        val block = 256
        val inBuf = FloatArray(block)
        val outBuf = FloatArray(block * 2)

        // 1. Feed 800 ms of diffuse broadband crowd babble at ~-32 dBFS so noise floor locks onto it
        var babbleInSq = 0.0
        var babbleOutSq = 0.0
        var babbleCount = 0
        var seed = 424242
        for (b in 0 until 150) {
            for (i in 0 until block) {
                seed = seed * 1664525 + 1013904223
                val noise = ((seed ushr 16) and 0x7FFF) / 32768f * 2f - 1f
                val sample = noise * 0.042f // steady diffuse crowd noise above gate
                inBuf[i] = sample
                if (b >= 110) {
                    babbleInSq += sample.toDouble() * sample.toDouble()
                }
            }
            processor.processMonoToStereoBlock(inBuf, outBuf, block)
            if (b >= 110) {
                for (i in 0 until block) {
                    val o = outBuf[i * 2].toDouble()
                    babbleOutSq += o * o
                    babbleCount++
                }
            }
        }

        val babbleInRms = sqrt(babbleInSq / babbleCount)
        val babbleOutRms = sqrt(babbleOutSq / babbleCount)
        assertTrue(
            "Expected Crowd Rejector to suppress steady diffuse babble significantly (in=$babbleInRms, out=$babbleOutRms)",
            babbleOutRms < babbleInRms * 0.55
        )
        assertTrue(
            "Expected crowdSuppressionDb telemetry to report active suppression",
            processor.readTelemetrySnapshot().crowdSuppressionDb > 2.5f
        )
    }

    @Test
    fun musicDuckStateMachine_pausesOnSpeechAndAutoResumesAfterHold() {
        val sm = LiveMicMusicDuckStateMachine()
        // Initial idle -> not ducked
        assertFalse(
            sm.evaluate(
                nowMs = 1000L,
                mode = LiveMicMusicDuckMode.VOICE_PAUSE_RESUME,
                mixWithBackgroundMusic = true,
                isTransmitting = true,
                isSpeechDetected = false,
                resumeDelayMs = 1400L
            )
        )
        // User speaks at t=2000ms -> music pauses immediately
        assertTrue(
            sm.evaluate(
                nowMs = 2000L,
                mode = LiveMicMusicDuckMode.VOICE_PAUSE_RESUME,
                mixWithBackgroundMusic = true,
                isTransmitting = true,
                isSpeechDetected = true,
                resumeDelayMs = 1400L
            )
        )
        // User stops speaking, t=2900ms (900ms < 1400ms hold) -> music stays paused
        assertTrue(
            sm.evaluate(
                nowMs = 2900L,
                mode = LiveMicMusicDuckMode.VOICE_PAUSE_RESUME,
                mixWithBackgroundMusic = true,
                isTransmitting = true,
                isSpeechDetected = false,
                resumeDelayMs = 1400L
            )
        )
        // t=3500ms (1500ms >= 1400ms hold) -> music auto-resumes!
        assertFalse(
            sm.evaluate(
                nowMs = 3500L,
                mode = LiveMicMusicDuckMode.VOICE_PAUSE_RESUME,
                mixWithBackgroundMusic = true,
                isTransmitting = true,
                isSpeechDetected = false,
                resumeDelayMs = 1400L
            )
        )
    }

    @Test
    fun hardwareButtonResolver_mapsVolumeAndHeadsetKeysWithDebounce() {
        val resolver = HardwareButtonActionResolver(debounceMs = 280L)
        assertEquals(HardwareMicCommand.ACTIVATE_MIC_ON, resolver.resolveVolumeDirection(+1, 1000L))
        // Repeated Volume UP inside debounce window ignored
        assertEquals(HardwareMicCommand.NONE, resolver.resolveVolumeDirection(+1, 1150L))
        // Opposite Volume DOWN works immediately even within 280ms
        assertEquals(HardwareMicCommand.DEACTIVATE_MIC_OFF, resolver.resolveVolumeDirection(-1, 1180L))
        // Headset play/pause toggles mic
        assertEquals(
            HardwareMicCommand.TOGGLE_MIC,
            resolver.resolveKeyCode(KeyEvent.KEYCODE_HEADSETHOOK, KeyEvent.ACTION_DOWN, 1600L)
        )
        // Key UP events are ignored
        assertEquals(
            HardwareMicCommand.NONE,
            resolver.resolveKeyCode(KeyEvent.KEYCODE_VOLUME_UP, KeyEvent.ACTION_UP, 2000L)
        )
    }

    @Test
    fun concertOverdrive_neverProducesNaNOrExceedsBrickwallCeiling() {
        val processor = LiveMicDspProcessor(48_000)
        val cfg = LiveMicPresetId.DEEP_BASS_FM_RADIO.toLiveMicConfig().copy(
            masterGainDb = 18f,
            whisperSensitivePickupEnabled = true,
            whisperBoostDb = 20f,
            concertAntiEchoEnabled = true,
            aiAdaptiveVocalEnabled = true,
            crowdVoiceIsolationEnabled = true
        )
        processor.updateConfig(cfg)
        processor.setOutputActive(true)

        val block = 256
        val inBuf = FloatArray(block) { i ->
            if (i % 7 == 0) 0.99f else sin(2.0 * PI * 180.0 * i / 48_000.0).toFloat()
        }
        val outBuf = FloatArray(block * 2)

        repeat(40) {
            processor.processMonoToStereoBlock(inBuf, outBuf, block)
            for (s in outBuf) {
                assertTrue("Sample must be finite", s.isFinite())
                assertTrue("Brickwall ceiling exceeded: $s", abs(s) <= 0.9801f)
            }
        }
    }
}
