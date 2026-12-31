package com.equiliser.dsp.audio.mic

import android.media.AudioDeviceInfo
import android.view.KeyEvent
import com.equiliser.dsp.audio.OutputRoutePresetResolver
import com.equiliser.dsp.model.LiveMicConfig
import com.equiliser.dsp.model.LiveMicMusicDuckMode
import com.equiliser.dsp.model.LiveMicPresetId
import com.equiliser.dsp.model.LiveMicReverbRoom
import com.equiliser.dsp.model.LiveMicVolumeButtonMode
import com.equiliser.dsp.overlay.LiveMicHudDisplayTarget
import com.equiliser.dsp.overlay.LiveMicOverlayRouter
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File
import java.nio.ByteBuffer
import java.nio.ByteOrder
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

    @Test
    fun continuousSpeechAndFarFieldVoice_stayClearAndUninterruptedWithDefaultStagePa() {
        val sr = 48_000
        val processor = LiveMicDspProcessor(sr)
        // Exact default STAGE_DYNAMIC_PA config (Concert AEC ON, Gate ON, AFD ON, AI ON, Crowd ON, Whisper ON)
        val cfg = LiveMicPresetId.STAGE_DYNAMIC_PA.toLiveMicConfig()
        processor.updateConfig(cfg)
        processor.setOutputActive(true)

        val block = 256
        val inBuf = FloatArray(block)
        val outBuf = FloatArray(block * 2)

        // 1. Feed 1.8 seconds of continuous normal speech (~-26 dBFS, modulated vocal harmonics)
        var earlySq = 0.0
        var earlyCount = 0
        var lateSq = 0.0
        var lateCount = 0
        var sampleIdx = 0
        var phase = 0.0
        val totalNormalBlocks = (1.8 * sr / block).toInt()
        for (b in 0 until totalNormalBlocks) {
            for (i in 0 until block) {
                val t = sampleIdx.toDouble() / sr
                sampleIdx++
                // Natural syllabic modulation (3.2 Hz) + rich vocal harmonic formant structure
                val env = (0.72 + 0.28 * sin(2.0 * PI * 3.2 * t)).toFloat()
                val f0 = 185.0 + 25.0 * sin(2.0 * PI * 1.1 * t)
                phase += 2.0 * PI * f0 / sr
                inBuf[i] = env * (
                    0.040f * sin(phase).toFloat() +
                        0.032f * sin(phase * 2.0).toFloat() +
                        0.022f * sin(phase * 3.0).toFloat() +
                        0.014f * sin(phase * 5.0).toFloat()
                    )
            }
            processor.processMonoToStereoBlock(inBuf, outBuf, block)
            val timeSec = (b * block).toDouble() / sr
            for (i in 0 until block) {
                val out = outBuf[i * 2].toDouble()
                assertTrue("Continuous speech sample must be finite", out.isFinite())
                if (timeSec in 0.30..0.70) {
                    earlySq += out * out
                    earlyCount++
                } else if (timeSec in 1.10..1.70) {
                    lateSq += out * out
                    lateCount++
                }
            }
        }

        val earlyRms = sqrt(earlySq / earlyCount)
        val lateRms = sqrt(lateSq / lateCount)
        assertTrue("Early speech (0.3-0.7s) must project clearly, got $earlyRms", earlyRms > 0.08)
        assertTrue(
            "Late speech (1.1-1.7s) must NOT cut off after 1 second (early=$earlyRms, late=$lateRms)",
            lateRms > earlyRms * 0.55 && lateRms > 0.07
        )

        // 2. Feed 1.2 seconds of far-field speech (~-40 dBFS) after a brief 150 ms pause
        val pauseBlocks = (0.15 * sr / block).toInt()
        inBuf.fill(0f)
        repeat(pauseBlocks) {
            processor.processMonoToStereoBlock(inBuf, outBuf, block)
        }

        var farInSq = 0.0
        var farOutSq = 0.0
        var farCount = 0
        val totalFarBlocks = (1.2 * sr / block).toInt()
        for (b in 0 until totalFarBlocks) {
            for (i in 0 until block) {
                val t = sampleIdx.toDouble() / sr
                sampleIdx++
                val v = (
                    0.0095f * sin(2.0 * PI * 210.0 * t).toFloat() +
                        0.0075f * sin(2.0 * PI * 420.0 * t).toFloat() +
                        0.0050f * sin(2.0 * PI * 840.0 * t).toFloat()
                    )
                inBuf[i] = v
                if (b >= totalFarBlocks / 3) {
                    farInSq += v.toDouble() * v.toDouble()
                }
            }
            processor.processMonoToStereoBlock(inBuf, outBuf, block)
            if (b >= totalFarBlocks / 3) {
                for (i in 0 until block) {
                    val out = outBuf[i * 2].toDouble()
                    farOutSq += out * out
                    farCount++
                }
            }
        }

        val farInRms = sqrt(farInSq / farCount)
        val farOutRms = sqrt(farOutSq / farCount)
        assertTrue(
            "Far-field speech (~-40 dBFS) must stay audible and boosted with default STAGE_DYNAMIC_PA (in=$farInRms, out=$farOutRms)",
            farOutRms > farInRms * 2.5
        )
    }

    @Test
    fun deviceClassifier_distinguishesBluetoothTwsEarphonesFromExternalSpeakers() {
        val twsNames = listOf("TWS", "boAt Airdopes 141", "OnePlus Buds Pro", "AirPods Pro", "Realme Buds Air 5", "Neckband Pro")
        for (name in twsNames) {
            assertTrue(
                "Expected '$name' to be detected as earphone/TWS",
                OutputRoutePresetResolver.isLikelyEarphoneOrHeadset(AudioDeviceInfo.TYPE_BLUETOOTH_A2DP, name)
            )
            assertFalse(
                "Expected '$name' NOT to be misclassified as external speaker",
                OutputRoutePresetResolver.isLikelyExternalSpeaker(AudioDeviceInfo.TYPE_BLUETOOTH_A2DP, name)
            )
        }

        val speakerNames = listOf("JBL PartyBox 110", "Sony SRS-XB43", "boAt Stone 1200", "Bluetooth Speaker", "Marshall Emberton")
        for (name in speakerNames) {
            assertFalse(
                "Expected '$name' NOT to be detected as earphone/TWS",
                OutputRoutePresetResolver.isLikelyEarphoneOrHeadset(AudioDeviceInfo.TYPE_BLUETOOTH_A2DP, name)
            )
            assertTrue(
                "Expected '$name' to be detected as external speaker",
                OutputRoutePresetResolver.isLikelyExternalSpeaker(AudioDeviceInfo.TYPE_BLUETOOTH_A2DP, name)
            )
        }

        // Line-out AUX and HDMI are always external speakers
        assertTrue(OutputRoutePresetResolver.isLikelyExternalSpeaker(AudioDeviceInfo.TYPE_LINE_ANALOG, "AUX Output"))
        assertTrue(OutputRoutePresetResolver.isLikelyExternalSpeaker(AudioDeviceInfo.TYPE_HDMI, "HDMI Speaker"))
    }

    @Test
    fun liveMicConfig_preservesAndSanitizesManualDeviceSelectionKeys() {
        val raw = LiveMicConfig(
            preferredInputDeviceKey = "  bt_mic:TWS  ",
            preferredOutputDeviceKey = "  bt_a2dp:JBL PartyBox  "
        )
        val sanitized = raw.sanitized()
        assertEquals("bt_mic:TWS", sanitized.preferredInputDeviceKey)
        assertEquals("bt_a2dp:JBL PartyBox", sanitized.preferredOutputDeviceKey)

        val auto = LiveMicConfig(
            preferredInputDeviceKey = "   ",
            preferredOutputDeviceKey = ""
        ).sanitized()
        assertEquals("", auto.preferredInputDeviceKey)
        assertEquals("", auto.preferredOutputDeviceKey)
    }

    @Test
    fun multiFeatureVad_rejectsShortAmbientNoiseBurstsAndPreventsMusicDucking() {
        val sr = 48_000
        val block = 192 // 4 ms per block
        val processor = LiveMicDspProcessor(sampleRateHz = sr).apply {
            updateConfig(
                LiveMicPresetId.STAGE_DYNAMIC_PA.toLiveMicConfig().copy(
                    vadSensitivity = LiveMicVadSensitivity.BALANCED,
                    musicDuckMode = LiveMicMusicDuckMode.VOICE_DUCK_SMOOTH,
                    mixWithBackgroundMusic = true
                )
            )
            setOutputActive(true)
        }
        val duckSm = LiveMicMusicDuckStateMachine()
        val inBuf = FloatArray(block)
        val outBuf = FloatArray(block * 2)
        val rng = java.util.Random(7L)

        // 1. Prime quiet room baseline (300 ms)
        var nowMs = 1_000L
        repeat(75) {
            for (i in 0 until block) inBuf[i] = (rng.nextFloat() * 2f - 1f) * 0.002f
            processor.processMonoToStereoBlock(inBuf, outBuf, block)
            nowMs += 4L
        }

        // 2. Short 100 ms ambient transient burst (clap / door bump / broadband noise < 150 ms)
        var anySpeechTriggered = false
        var anyMusicDucked = false
        repeat(25) {
            for (i in 0 until block) inBuf[i] = (rng.nextFloat() * 2f - 1f) * 0.14f
            processor.processMonoToStereoBlock(inBuf, outBuf, block)
            nowMs += 4L
            if (processor.isHumanSpeech) anySpeechTriggered = true
            val ducked = duckSm.evaluate(
                nowMs = nowMs,
                mode = LiveMicMusicDuckMode.VOICE_DUCK_SMOOTH,
                mixWithBackgroundMusic = true,
                isTransmitting = true,
                isSpeechDetected = processor.isSpeechCurrentlyDetected(),
                resumeDelayMs = 1_200L
            )
            if (ducked) anyMusicDucked = true
        }

        assertFalse("Short <150 ms ambient noise burst must NOT confirm Human Speech VAD", anySpeechTriggered)
        assertFalse("Short ambient noise burst must NOT duck or pause background music", anyMusicDucked)
        assertTrue(
            "VAD state must not report CONFIRMED_SPEECH on short broadband noise (got ${processor.vadState})",
            processor.vadState != LiveMicVadState.CONFIRMED_SPEECH
        )
    }

    @Test
    fun liveMicAiSelfLearning_persistsPerDeviceProfilePreArmsStandbyNotchesAndResetsCleanly() {
        val tmpDir = java.nio.file.Files.createTempDirectory("livemic_ai_store_test").toFile()
        try {
            val store = LiveMicAiProfileStore(tmpDir)
            val sr = 48_000
            val block = 256
            val processor = LiveMicDspProcessor(sampleRateHz = sr).apply {
                updateConfig(
                    LiveMicPresetId.STAGE_DYNAMIC_PA.toLiveMicConfig().copy(
                        aiAdaptiveVocalEnabled = true,
                        feedbackDestroyerEnabled = true,
                        inFrontOfSpeakerMaxAntiFeedback = true,
                        concertAntiEchoEnabled = true
                    )
                )
                setOutputActive(true)
            }

            val inBuf = FloatArray(block)
            val outBuf = FloatArray(block * 2)
            var sampleIdx = 0L

            // Feed 1.5 s of clear voiced speech so Live Mic AI learns vocal traits safely
            val speechBlocks = (1.5 * sr / block).toInt()
            for (b in 0 until speechBlocks) {
                for (i in 0 until block) {
                    val t = sampleIdx.toDouble() / sr
                    sampleIdx++
                    inBuf[i] = 0.22f * (
                        0.60f * sin(2.0 * PI * 190.0 * t).toFloat() +
                            0.40f * sin(2.0 * PI * 380.0 * t).toFloat() +
                            0.28f * sin(2.0 * PI * 570.0 * t).toFloat() +
                            0.18f * sin(2.0 * PI * 1140.0 * t).toFloat()
                        )
                }
                processor.processMonoToStereoBlock(inBuf, outBuf, block)
            }

            val exported = processor.exportLearnedDeviceProfile(
                deviceKey = "bt_a2dp:jbl_partybox_110",
                deviceLabel = "JBL PartyBox 110"
            ).copy(
                knownFeedbackFreqsHz = listOf(1850f, 3420f),
                measuredEchoDelayMs = 88f
            )
            store.saveProfile(exported)

            // Reload into a brand-new store instance from disk
            val reloadedStore = LiveMicAiProfileStore(tmpDir).also { it.loadFromDisk() }
            val restored = reloadedStore.getProfile("bt_a2dp:jbl_partybox_110")
            assertTrue("Persisted Live Mic AI profile must reload cleanly", restored != null)
            assertEquals(2, restored!!.knownFeedbackFreqsHz.size)
            assertEquals(88f, restored.measuredEchoDelayMs, 0.5f)
            assertTrue("Learned F0 must stay within clamped vocal bounds", restored.voiceFundamentalHz in 85f..340f)
            assertTrue("Learned dynamic range must stay bounded", restored.voiceDynamicRangeDb in 6f..36f)

            // Apply restored profile to a fresh processor and verify pre-armed standby feedback notches
            val freshProc = LiveMicDspProcessor(sampleRateHz = sr).apply {
                updateConfig(LiveMicPresetId.STAGE_DYNAMIC_PA.toLiveMicConfig())
                applyLearnedDeviceProfile(restored)
            }
            val tel = freshProc.readAiTelemetrySnapshot("JBL PartyBox 110")
            assertTrue("Restored profile should report learned echo delay", tel.aecDelayMs > 40f)

            // Reset memory for this speaker cleanly
            reloadedStore.resetMicAiMemory("bt_a2dp:jbl_partybox_110")
            assertEquals(null, reloadedStore.getProfile("bt_a2dp:jbl_partybox_110"))
            freshProc.resetLearnedDeviceState()
            assertEquals(0, freshProc.readAiTelemetrySnapshot().learningConfidencePct)
        } finally {
            tmpDir.deleteRecursively()
        }
    }

    @Test
    fun lockFreeSpscAudioRingBuffer_isNonBlockingOnOverflowTracksDroppedFramesAndPreservesFifo() {
        val ring = LockFreeSpscAudioRingBuffer(minCapacityFrames = 1024)
        assertEquals(1024, ring.capacityFrames)

        val src = FloatArray(600 * 2) { i -> (i + 1) * 0.001f }
        val w1 = ring.offerStereoFrames(src, 600, isHumanSpeech = true)
        assertEquals(600, w1)
        assertEquals(0L, ring.droppedFrames)
        assertEquals(600, ring.availableFramesToRead())

        // Overflow write: only 424 free slots remain, 176 must drop cleanly without blocking
        val src2 = FloatArray(600 * 2) { i -> -((i + 1) * 0.001f) }
        val w2 = ring.offerStereoFrames(src2, 600, isHumanSpeech = false)
        assertEquals(424, w2)
        assertEquals(176L, ring.droppedFrames)
        assertEquals(1024, ring.availableFramesToRead())

        // Drain FIFO in two reads and verify exact sample + speech-flag order
        val dst = FloatArray(1024 * 2)
        val flags = ByteArray(1024)
        val r1 = ring.drainStereoFrames(dst, 600, flags)
        assertEquals(600, r1)
        assertEquals(src[0], dst[0], 1e-6f)
        assertEquals(src[1199], dst[1199], 1e-6f)
        assertEquals(1.toByte(), flags[0])
        assertEquals(1.toByte(), flags[599])

        val r2 = ring.drainStereoFrames(dst, 600, flags)
        assertEquals(424, r2)
        assertEquals(src2[0], dst[0], 1e-6f)
        assertEquals(src2[423 * 2 + 1], dst[423 * 2 + 1], 1e-6f)
        assertEquals(0.toByte(), flags[0])
        assertEquals(0, ring.availableFramesToRead())
    }

    @Test
    fun vadSilenceSkipPreRollGate_pausesAfterSilenceAndFlushesChronologicalPreRollOnSpeechResume() {
        val sr = 1_000 // 1 kHz for crisp exact frame math (300 ms = 300 frames, 2.5s = 2500 frames)
        val gate = VadSilenceSkipPreRollGate(
            sampleRateHz = sr,
            preRollMs = 300,
            silencePauseThresholdMs = 2_500
        )
        assertEquals(300, gate.preRollCapacityFrames)

        val emittedChunks = mutableListOf<Pair<Float, Int>>() // (firstSampleL, frameCount)
        val block = 100
        val buf = FloatArray(block * 2)

        // 1. 2.5s of silence (25 blocks) -> stays unpaused until > 2500 frames
        repeat(25) { b ->
            for (i in 0 until block) {
                buf[i * 2] = b.toFloat()
                buf[i * 2 + 1] = b.toFloat()
            }
            gate.processBlock(buf, block, isSpeech = false, silenceSkipEnabled = true) { out, frames ->
                emittedChunks.add(out[0] to frames)
            }
        }
        assertFalse("Should not pause before exceeding 2.5s threshold", gate.isPausedForSilence)
        assertEquals(25, emittedChunks.size)

        // 2. Next 5 blocks (500 ms) of silence -> pauses and rotates the 300 ms circular pre-roll buffer
        // Blocks 25, 26, 27, 28, 29 -> last 300 frames in pre-roll must be blocks 27, 28, 29 chronologically!
        for (b in 25..29) {
            for (i in 0 until block) {
                val tag = (b * 100 + i).toFloat()
                buf[i * 2] = tag
                buf[i * 2 + 1] = tag
            }
            gate.processBlock(buf, block, isSpeech = false, silenceSkipEnabled = true) { out, frames ->
                emittedChunks.add(out[0] to frames)
            }
        }
        assertTrue("Gate must pause after >2.5s of continuous non-speech", gate.isPausedForSilence)
        assertEquals("No audio should be emitted while paused", 25, emittedChunks.size)

        // 3. Speech resumes! Must flush 300 frames of chronological pre-roll (starting at 2700f) BEFORE new speech block
        val resumed = mutableListOf<FloatArray>()
        for (i in 0 until block) {
            buf[i * 2] = (9000 + i).toFloat()
            buf[i * 2 + 1] = (9000 + i).toFloat()
        }
        gate.processBlock(buf, block, isSpeech = true, silenceSkipEnabled = true) { out, frames ->
            resumed.add(out.copyOf(frames * 2))
        }
        assertFalse("Gate must resume immediately on speech", gate.isPausedForSilence)
        assertEquals("Expected pre-roll flush + current speech block", 2, resumed.size)
        assertEquals(300 * 2, resumed[0].size)
        assertEquals(2700f, resumed[0][0], 1e-4f)
        assertEquals(2999f, resumed[0][(299) * 2], 1e-4f)
        assertEquals(9000f, resumed[1][0], 1e-4f)
    }

    @Test
    fun wavPcmFileWriter_finalizesValidRiffWaveHeaderAndExactDataSize() {
        val tmpFile = File.createTempFile("studio_recorder_test_", ".wav")
        try {
            val sr = 48_000
            val framesToWrite = 1_024
            val stereo = FloatArray(framesToWrite * 2) { i ->
                (0.5 * sin(2.0 * PI * 440.0 * (i / 2) / sr)).toFloat()
            }
            val writer = WavPcmFileWriter(file = tmpFile, sampleRateHz = sr, channels = 2)
            writer.writeStereoFloatFrames(stereo, framesToWrite)
            assertTrue("finalizeFile() must succeed", writer.finalizeFile())
            assertEquals(framesToWrite.toLong(), writer.totalFramesWritten)

            val bytes = tmpFile.readBytes()
            val expectedDataBytes = framesToWrite * 2 * 2 // 2 channels * 2 bytes/sample
            assertEquals(44 + expectedDataBytes, bytes.size)

            val bb = ByteBuffer.wrap(bytes).order(ByteOrder.LITTLE_ENDIAN)
            val riff = String(bytes, 0, 4, Charsets.US_ASCII)
            val riffSize = bb.getInt(4)
            val wave = String(bytes, 8, 4, Charsets.US_ASCII)
            val fmt = String(bytes, 12, 4, Charsets.US_ASCII)
            val audioFmt = bb.getShort(20).toInt()
            val numChannels = bb.getShort(22).toInt()
            val sampleRate = bb.getInt(24)
            val bitsPerSample = bb.getShort(34).toInt()
            val dataTag = String(bytes, 36, 4, Charsets.US_ASCII)
            val dataSize = bb.getInt(40)

            assertEquals("RIFF", riff)
            assertEquals(36 + expectedDataBytes, riffSize)
            assertEquals("WAVE", wave)
            assertEquals("fmt ", fmt)
            assertEquals(1, audioFmt)
            assertEquals(2, numChannels)
            assertEquals(sr, sampleRate)
            assertEquals(16, bitsPerSample)
            assertEquals("data", dataTag)
            assertEquals(expectedDataBytes, dataSize)
        } finally {
            tmpFile.delete()
        }
    }

    @Test
    fun hardwareButtonActionResolver_supportsBothModesIgnoresRepeatsAndEnforces280MsDebounce() {
        val resolver = HardwareButtonActionResolver(debounceMs = 280L)

        // Default mode: Vol+ = ACTIVATE_MIC_ON, Vol- = DEACTIVATE_MIC_OFF
        assertEquals(
            HardwareMicCommand.ACTIVATE_MIC_ON,
            resolver.resolveKeyCode(KeyEvent.KEYCODE_VOLUME_UP, KeyEvent.ACTION_DOWN, nowMs = 1_000L, repeatCount = 0, mode = LiveMicVolumeButtonMode.UP_ON_DOWN_OFF)
        )
        // Duplicate within 280 ms debounce window must be blocked
        assertEquals(
            HardwareMicCommand.NONE,
            resolver.resolveKeyCode(KeyEvent.KEYCODE_VOLUME_UP, KeyEvent.ACTION_DOWN, nowMs = 1_200L, repeatCount = 0, mode = LiveMicVolumeButtonMode.UP_ON_DOWN_OFF)
        )
        // Long-press key repeats (repeatCount > 0) must always be ignored
        assertEquals(
            HardwareMicCommand.NONE,
            resolver.resolveKeyCode(KeyEvent.KEYCODE_VOLUME_UP, KeyEvent.ACTION_DOWN, nowMs = 1_500L, repeatCount = 1, mode = LiveMicVolumeButtonMode.UP_ON_DOWN_OFF)
        )
        // Opposite command (Vol- OFF) is accepted immediately
        assertEquals(
            HardwareMicCommand.DEACTIVATE_MIC_OFF,
            resolver.resolveKeyCode(KeyEvent.KEYCODE_VOLUME_DOWN, KeyEvent.ACTION_DOWN, nowMs = 1_550L, repeatCount = 0, mode = LiveMicVolumeButtonMode.UP_ON_DOWN_OFF)
        )

        // Toggle mode: Either Vol+ or Vol- resolves to TOGGLE_MIC with 280 ms debounce
        resolver.reset()
        assertEquals(
            HardwareMicCommand.TOGGLE_MIC,
            resolver.resolveVolumeDirection(+1, nowMs = 2_000L, mode = LiveMicVolumeButtonMode.EITHER_KEY_TOGGLES)
        )
        assertEquals(
            HardwareMicCommand.NONE,
            resolver.resolveVolumeDirection(-1, nowMs = 2_180L, mode = LiveMicVolumeButtonMode.EITHER_KEY_TOGGLES)
        )
        assertEquals(
            HardwareMicCommand.TOGGLE_MIC,
            resolver.resolveVolumeDirection(-1, nowMs = 2_300L, mode = LiveMicVolumeButtonMode.EITHER_KEY_TOGGLES)
        )
    }

    @Test
    fun liveMicOverlayRouter_routesLockedAndScreenOffToLockScreenActivityAndUnlockedToOverlay() {
        // Animation disabled -> NONE regardless of lock state
        assertEquals(
            LiveMicHudDisplayTarget.NONE,
            LiveMicOverlayRouter.resolveTarget(
                animationEnabled = false,
                isKeyguardLocked = true,
                isScreenInteractive = false,
                canDrawOverlays = true
            )
        )
        // Locked keyguard -> always LOCK_SCREEN_ACTIVITY (even when overlay permission is granted)
        assertEquals(
            LiveMicHudDisplayTarget.LOCK_SCREEN_ACTIVITY,
            LiveMicOverlayRouter.resolveTarget(
                animationEnabled = true,
                isKeyguardLocked = true,
                isScreenInteractive = true,
                canDrawOverlays = true
            )
        )
        // Screen off -> always LOCK_SCREEN_ACTIVITY so lock-screen HUD wakes cleanly
        assertEquals(
            LiveMicHudDisplayTarget.LOCK_SCREEN_ACTIVITY,
            LiveMicOverlayRouter.resolveTarget(
                animationEnabled = true,
                isKeyguardLocked = false,
                isScreenInteractive = false,
                canDrawOverlays = true
            )
        )
        // Unlocked + overlay granted -> FLOATING_OVERLAY
        assertEquals(
            LiveMicHudDisplayTarget.FLOATING_OVERLAY,
            LiveMicOverlayRouter.resolveTarget(
                animationEnabled = true,
                isKeyguardLocked = false,
                isScreenInteractive = true,
                canDrawOverlays = true
            )
        )
        // Unlocked + overlay denied -> NONE (no crash / graceful fallback)
        assertEquals(
            LiveMicHudDisplayTarget.NONE,
            LiveMicOverlayRouter.resolveTarget(
                animationEnabled = true,
                isKeyguardLocked = false,
                isScreenInteractive = true,
                canDrawOverlays = false
            )
        )
    }
}

