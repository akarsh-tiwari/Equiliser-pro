package com.equiliser.dsp.audio.mic

import com.equiliser.dsp.data.EquiliserRepository
import com.equiliser.dsp.data.InMemoryEquiliserConfigStorage
import com.equiliser.dsp.model.AppOperatingMode
import com.equiliser.dsp.model.DivineBedPreset
import com.equiliser.dsp.model.DivineBedScale
import com.equiliser.dsp.model.LiveMicBufferProfile
import com.equiliser.dsp.model.LiveMicCapsulePreference
import com.equiliser.dsp.model.LiveMicConfig
import com.equiliser.dsp.model.LiveMicInputSource
import com.equiliser.dsp.model.LiveMicPresetId
import com.equiliser.dsp.model.LiveMicReverbRoom
import com.equiliser.dsp.preset.BuiltInPresets
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.log10
import kotlin.math.pow
import kotlin.math.sin
import kotlin.math.sqrt

class LiveMicDspProcessorTest {

    private val sampleRateHz = 48_000
    private val blockFrames = 256

    @Test
    fun silenceAndNoiseGateAttenuatesLowLevelNoiseWithZeroNanOrInfinity() {
        val processor = LiveMicDspProcessor(sampleRateHz = sampleRateHz)
        processor.updateConfig(
            LiveMicConfig(
                masterGainDb = 0f,
                voiceBassBoostPercent = 0f,
                subHarmonicVoiceBassPercent = 0f,
                vocalClarityPresencePercent = 0f,
                trebleAirPercent = 0f,
                lowCutHpfHz = 65f,
                deMudCutPercent = 0f,
                vocalBands = LiveMicConfig.defaultVocalBands(),
                noiseGateEnabled = true,
                noiseGateThresholdDbfs = -40f,
                neuralDenoiseStrengthPercent = 60f,
                feedbackDestroyerEnabled = false,
                antiHowlFreqShiftEnabled = false,
                compressorPunchPercent = 0f,
                autoGainLevelerEnabled = false,
                deEsserPercent = 0f,
                reverbRoom = LiveMicReverbRoom.OFF,
                reverbMixPercent = 0f,
                echoEnabled = false,
                stereoWidenerPercent = 0f,
                concertAntiEchoEnabled = false,
                aiAdaptiveVocalEnabled = false,
                whisperSensitivePickupEnabled = false
            )
        )
        processor.setOutputActive(true)

        val input = FloatArray(blockFrames)
        val output = FloatArray(blockFrames * 2)
        val noiseAmp = 10.0.pow(-60.0 / 20.0).toFloat() // -60 dBFS noise floor (~0.001f)
        var phase = 0.0
        var lcg = 1234567

        var settledInSq = 0.0
        var settledOutSq = 0.0
        var settledSamples = 0

        for (block in 0 until 90) {
            for (i in 0 until blockFrames) {
                lcg = (lcg * 1664525 + 1013904223)
                val white = ((lcg ushr 8) / 16777216.0f) * 2f - 1f
                // Mix deterministic white noise + quiet 440 Hz hum at -60 dBFS
                input[i] = (0.7f * white + 0.3f * sin(phase).toFloat()) * noiseAmp
                phase += 2.0 * PI * 440.0 / sampleRateHz
            }
            processor.processMonoToStereoBlock(input, output, blockFrames)

            for (i in 0 until blockFrames * 2) {
                assertTrue("Output sample must be finite", output[i].isFinite())
            }

            // Measure after gate hold + release (> 250 ms = ~50 blocks)
            if (block >= 65) {
                for (i in 0 until blockFrames) {
                    val x = input[i].toDouble()
                    val y = 0.5 * (output[i * 2].toDouble() + output[i * 2 + 1].toDouble())
                    settledInSq += x * x
                    settledOutSq += y * y
                    settledSamples++
                }
            }
        }

        val inRms = sqrt(settledInSq / settledSamples)
        val outRms = sqrt(settledOutSq / settledSamples)
        val telemetry = processor.readTelemetrySnapshot()

        assertFalse("Noise gate must remain closed on -60 dBFS noise floor", telemetry.noiseGateOpen)
        assertTrue(
            "Noise gate must strongly attenuate -60 dBFS noise floor (inRms=$inRms, outRms=$outRms)",
            outRms < inRms * 0.35
        )
    }

    @Test
    fun voiceBassAndSubHarmonicBoostIncreasesLowEndAndHpfAttenuatesPlosiveRumble() {
        val baseConfig = LiveMicConfig(
            masterGainDb = 0f,
            voiceBassBoostPercent = 0f,
            subHarmonicVoiceBassPercent = 0f,
            vocalClarityPresencePercent = 0f,
            trebleAirPercent = 0f,
            lowCutHpfHz = 45f,
            deMudCutPercent = 0f,
            vocalBands = LiveMicConfig.defaultVocalBands(),
            noiseGateEnabled = false,
            neuralDenoiseStrengthPercent = 0f,
            feedbackDestroyerEnabled = false,
            antiHowlFreqShiftEnabled = false,
            compressorPunchPercent = 0f,
            autoGainLevelerEnabled = false,
            deEsserPercent = 0f,
            reverbRoom = LiveMicReverbRoom.OFF,
            reverbMixPercent = 0f,
            echoEnabled = false,
            stereoWidenerPercent = 0f
        )

        val flatProc = LiveMicDspProcessor(sampleRateHz = sampleRateHz).apply {
            updateConfig(baseConfig)
            setOutputActive(true)
        }
        val boostedProc = LiveMicDspProcessor(sampleRateHz = sampleRateHz).apply {
            updateConfig(
                baseConfig.copy(
                    voiceBassBoostPercent = 85f,
                    subHarmonicVoiceBassPercent = 70f
                )
            )
            setOutputActive(true)
        }

        val input = FloatArray(blockFrames)
        val flatOut = FloatArray(blockFrames * 2)
        val boostedOut = FloatArray(blockFrames * 2)

        val measureBlocks = 40
        val warmupBlocks = 30
        val flatCapture = FloatArray(measureBlocks * blockFrames)
        val boostedCapture = FloatArray(measureBlocks * blockFrames)
        var captureOffset = 0
        var phase = 0.0

        for (block in 0 until warmupBlocks + measureBlocks) {
            for (i in 0 until blockFrames) {
                input[i] = (0.18 * sin(phase)).toFloat() // 130 Hz male voice fundamental
                phase += 2.0 * PI * 130.0 / sampleRateHz
            }
            flatProc.processMonoToStereoBlock(input, flatOut, blockFrames)
            boostedProc.processMonoToStereoBlock(input, boostedOut, blockFrames)

            if (block >= warmupBlocks) {
                for (i in 0 until blockFrames) {
                    flatCapture[captureOffset] = flatOut[i * 2]
                    boostedCapture[captureOffset] = boostedOut[i * 2]
                    captureOffset++
                }
            }
        }

        val flatLowEnd = goertzelMagnitude(flatCapture, 130.0, sampleRateHz) +
            goertzelMagnitude(flatCapture, 65.0, sampleRateHz)
        val boostedLowEnd = goertzelMagnitude(boostedCapture, 130.0, sampleRateHz) +
            goertzelMagnitude(boostedCapture, 65.0, sampleRateHz)
        val flatSub65 = goertzelMagnitude(flatCapture, 65.0, sampleRateHz)
        val boostedSub65 = goertzelMagnitude(boostedCapture, 65.0, sampleRateHz)

        assertTrue(
            "Voice Bass (85%) + Sub-Harmonic (70%) must measurably boost <140 Hz energy (flat=$flatLowEnd, boosted=$boostedLowEnd)",
            boostedLowEnd > flatLowEnd * 1.35
        )
        assertTrue(
            "Sub-harmonic synth must generate measurable 65 Hz sub-octave energy (flat=$flatSub65, boosted=$boostedSub65)",
            boostedSub65 > flatSub65 * 2.0
        )

        // Verify 90 Hz plosive high-pass filter attenuates 30 Hz plosive rumble
        val hpfProc = LiveMicDspProcessor(sampleRateHz = sampleRateHz).apply {
            updateConfig(baseConfig.copy(lowCutHpfHz = 90f))
            setOutputActive(true)
        }
        var rumblePhase = 0.0
        var inRumbleSq = 0.0
        var outRumbleSq = 0.0
        var rumbleCount = 0
        for (block in 0 until 60) {
            for (i in 0 until blockFrames) {
                input[i] = (0.35 * sin(rumblePhase)).toFloat() // 30 Hz plosive pop/rumble
                rumblePhase += 2.0 * PI * 30.0 / sampleRateHz
            }
            hpfProc.processMonoToStereoBlock(input, flatOut, blockFrames)
            if (block >= 30) {
                for (i in 0 until blockFrames) {
                    inRumbleSq += input[i] * input[i]
                    outRumbleSq += flatOut[i * 2] * flatOut[i * 2]
                    rumbleCount++
                }
            }
        }
        val inRumbleRms = sqrt(inRumbleSq / rumbleCount)
        val outRumbleRms = sqrt(outRumbleSq / rumbleCount)
        val attenuationDb = 20.0 * log10((inRumbleRms + 1e-12) / (outRumbleRms + 1e-12))
        assertTrue(
            "90 Hz HPF must attenuate 30 Hz plosive rumble by > 12 dB (measured=${attenuationDb} dB)",
            attenuationDb > 12.0
        )
    }

    @Test
    fun automaticFeedbackDestroyerLocksNotchAttenuatesHowlAndResetsCleanly() {
        val processor = LiveMicDspProcessor(sampleRateHz = sampleRateHz)
        processor.updateConfig(
            LiveMicConfig(
                masterGainDb = 0f,
                voiceBassBoostPercent = 0f,
                subHarmonicVoiceBassPercent = 0f,
                vocalClarityPresencePercent = 0f,
                trebleAirPercent = 0f,
                lowCutHpfHz = 60f,
                deMudCutPercent = 0f,
                vocalBands = LiveMicConfig.defaultVocalBands(),
                noiseGateEnabled = false,
                neuralDenoiseStrengthPercent = 0f,
                feedbackDestroyerEnabled = true,
                feedbackSensitivityPercent = 90f,
                antiHowlFreqShiftEnabled = false,
                compressorPunchPercent = 0f,
                autoGainLevelerEnabled = false,
                deEsserPercent = 0f,
                reverbRoom = LiveMicReverbRoom.OFF,
                reverbMixPercent = 0f,
                echoEnabled = false,
                stereoWidenerPercent = 0f,
                concertAntiEchoEnabled = false,
                aiAdaptiveVocalEnabled = false,
                whisperSensitivePickupEnabled = false
            )
        )
        processor.setOutputActive(true)

        val input = FloatArray(blockFrames)
        val output = FloatArray(blockFrames * 2)
        val howlFreqHz = 2600.0
        val howlAmp = 10.0.pow(-4.0 / 20.0).toFloat() // -4 dBFS howling tone
        var phase = 0.0

        var initialSq = 0.0
        var initialCount = 0
        var finalSq = 0.0
        var finalCount = 0

        for (block in 0 until 240) {
            for (i in 0 until blockFrames) {
                input[i] = (howlAmp * sin(phase)).toFloat()
                phase += 2.0 * PI * howlFreqHz / sampleRateHz
            }
            processor.processMonoToStereoBlock(input, output, blockFrames)

            // Capture baseline right after 25 ms unmute ramp finishes (blocks 6..8) before notch locks/deepens
            if (block in 6..8) {
                for (i in 0 until blockFrames) {
                    val s = output[i * 2].toDouble()
                    initialSq += s * s
                    initialCount++
                }
            }
            // Capture steady-state suppressed output after AFD locks & deepens notch
            if (block in 210..239) {
                for (i in 0 until blockFrames) {
                    val s = output[i * 2].toDouble()
                    finalSq += s * s
                    finalCount++
                }
            }
        }

        val telemetryAfterHowl = processor.readTelemetrySnapshot()
        assertTrue(
            "AFD must lock at least one notch on sustained 2600 Hz howl (notches=${telemetryAfterHowl.activeFeedbackNotchesHz})",
            telemetryAfterHowl.activeFeedbackNotchesHz.isNotEmpty()
        )
        val hasNear2600 = telemetryAfterHowl.activeFeedbackNotchesHz.any { abs(it - 2600f) <= 220f }
        assertTrue(
            "Locked notch must target ~2600 Hz (actual=${telemetryAfterHowl.activeFeedbackNotchesHz})",
            hasNear2600
        )

        val initialRms = sqrt(initialSq / initialCount)
        val finalRms = sqrt(finalSq / finalCount)
        val suppressionDb = 20.0 * log10((initialRms + 1e-12) / (finalRms + 1e-12))
        assertTrue(
            "AFD must measurably reduce 2600 Hz howl RMS (initialRms=$initialRms, finalRms=$finalRms, suppression=${suppressionDb} dB)",
            suppressionDb >= 4.0
        )

        // Reset notches and verify cleared cleanly on next processing block
        processor.resetFeedbackNotches()
        input.fill(0f)
        processor.processMonoToStereoBlock(input, output, blockFrames)
        val telemetryAfterReset = processor.readTelemetrySnapshot()
        assertTrue(
            "resetFeedbackNotches() must clear all locked notches",
            telemetryAfterReset.activeFeedbackNotchesHz.isEmpty()
        )
    }

    @Test
    fun reverbEchoAndBrickwallLimiterNeverExceedCeilingOnHotSignal() {
        val processor = LiveMicDspProcessor(sampleRateHz = sampleRateHz)
        processor.updateConfig(
            LiveMicConfig(
                masterGainDb = 15f,
                voiceBassBoostPercent = 85f,
                subHarmonicVoiceBassPercent = 65f,
                vocalClarityPresencePercent = 80f,
                trebleAirPercent = 70f,
                lowCutHpfHz = 65f,
                deMudCutPercent = 30f,
                vocalBands = LiveMicConfig.vocalBandsWithGains(5f, 0f, 3f, 4f, 4f),
                noiseGateEnabled = false,
                neuralDenoiseStrengthPercent = 0f,
                feedbackDestroyerEnabled = true,
                feedbackSensitivityPercent = 70f,
                antiHowlFreqShiftEnabled = true,
                compressorPunchPercent = 80f,
                autoGainLevelerEnabled = true,
                deEsserPercent = 50f,
                reverbRoom = LiveMicReverbRoom.CONCERT_HALL,
                reverbMixPercent = 60f,
                reverbDecayPercent = 80f,
                echoEnabled = true,
                echoDelayMs = 120f,
                echoFeedbackPercent = 55f,
                echoMixPercent = 50f,
                stereoWidenerPercent = 65f
            )
        )
        processor.setOutputActive(true)

        val input = FloatArray(blockFrames)
        val output = FloatArray(blockFrames * 2)
        var p1 = 0.0
        var p2 = 0.0
        var p3 = 0.0
        var maxAbsSample = 0f
        var peakNonZeroSeen = false

        for (block in 0 until 150) {
            for (i in 0 until blockFrames) {
                // Hot +12 dB overdrive multi-harmonic vocal signal
                val hot = (1.6 * sin(p1) + 1.1 * sin(p2) + 0.8 * sin(p3)).toFloat()
                input[i] = hot
                p1 += 2.0 * PI * 220.0 / sampleRateHz
                p2 += 2.0 * PI * 660.0 / sampleRateHz
                p3 += 2.0 * PI * 1850.0 / sampleRateHz
            }
            processor.processMonoToStereoBlock(input, output, blockFrames)

            for (i in 0 until blockFrames * 2) {
                val sample = output[i]
                assertTrue("Sample must be finite (no NaN/Infinity)", sample.isFinite())
                val a = abs(sample)
                if (a > 0.1f) peakNonZeroSeen = true
                if (a > maxAbsSample) maxAbsSample = a
            }
        }

        val telemetry = processor.readTelemetrySnapshot()
        assertTrue("Hot signal should produce active non-zero output", peakNonZeroSeen)
        assertTrue(
            "Brickwall limiter & hard clamp must keep all samples <= 0.98f (maxAbs=$maxAbsSample)",
            maxAbsSample <= 0.9801f
        )
        assertTrue(
            "Compressor/limiter should report measurable negative gain reduction on hot input (gr=${telemetry.gainReductionDb} dB)",
            telemetry.gainReductionDb < -1.0f
        )
    }

    @Test
    fun repositoryPersistsLiveMicConfigSafelyHandlesLegacyV5NullsAndIsolatesMusicEq() = runBlocking {
        val storage = InMemoryEquiliserConfigStorage()
        val firstSession = EquiliserRepository(
            storage = storage,
            encryptFn = { "enc:$it" },
            decryptFn = { it?.removePrefix("enc:") },
            autoHydrate = false
        )
        firstSession.awaitLoadedConfig()

        // Configure Music / EQ Mode first
        val musicPreset = requireNotNull(BuiltInPresets.findById("bollywood_hindi_vocals"))
        val customMusicGains = listOf(3.5f, 2.5f, 1.0f, -0.5f, 0.0f, 1.5f, 2.5f, 2.0f, 1.0f, 3.0f)
        firstSession.applyPreset(musicPreset.id, currentOutput = null)
        firstSession.updateConfig { cfg ->
            cfg.copy(
                bands = cfg.bands.mapIndexed { idx, band -> band.copy(gainDb = customMusicGains[idx]) },
                preampDb = -1.5f,
                bassBoostPercent = 50f
            )
        }

        // Switch to Pro Live Mic Mode, apply FM Radio preset, and customize live mic knobs
        firstSession.setAppOperatingMode(AppOperatingMode.PRO_LIVE_MIC)
        assertEquals(AppOperatingMode.PRO_LIVE_MIC, firstSession.configFlow.value.appOperatingMode)

        firstSession.applyLiveMicPreset(LiveMicPresetId.DEEP_BASS_FM_RADIO)
        firstSession.updateLiveMicConfig { mic ->
            mic.copy(
                masterGainDb = 8.5f,
                voiceBassBoostPercent = 88f,
                subHarmonicVoiceBassPercent = 76f,
                reverbRoom = LiveMicReverbRoom.VELVET_MEHFIL,
                reverbMixPercent = 34f,
                echoEnabled = true,
                echoDelayMs = 220f,
                echoFeedbackPercent = 38f,
                echoMixPercent = 28f,
                pushToTalkMode = true,
                mixWithBackgroundMusic = true,
                autoDuckBackingMusic = true,
                capsulePreference = LiveMicCapsulePreference.BUILTIN_BOTTOM_MIC,
                inputSource = LiveMicInputSource.RAW_UNPROCESSED_STUDIO,
                bufferProfile = LiveMicBufferProfile.BLUETOOTH_STABLE_GUARD
            )
        }
        firstSession.flushPendingWrites()

        // Verify encrypted v5 snapshot serialized PRO_LIVE_MIC and custom LiveMicConfig
        val serializedPayload = storage.snapshot.encryptedV5.orEmpty()
        assertTrue("Serialized payload must record PRO_LIVE_MIC", serializedPayload.contains("PRO_LIVE_MIC"))
        assertTrue("Serialized payload must record deep_bass_fm_radio", serializedPayload.contains("deep_bass_fm_radio"))

        // Cold restart: LiveMicConfig and Music EQ must survive 100% intact; mode resets safely to MUSIC_EQ
        val restartedRepo = EquiliserRepository(
            storage = storage,
            encryptFn = { "enc:$it" },
            decryptFn = { it?.removePrefix("enc:") },
            autoHydrate = false
        )
        val afterRestart = restartedRepo.awaitLoadedConfig()
        assertEquals(AppOperatingMode.MUSIC_EQ, afterRestart.appOperatingMode)
        assertEquals(LiveMicPresetId.DEEP_BASS_FM_RADIO.id, afterRestart.liveMicConfig.activePresetId)
        assertEquals(8.5f, afterRestart.liveMicConfig.masterGainDb, 0.01f)
        assertEquals(88f, afterRestart.liveMicConfig.voiceBassBoostPercent, 0.01f)
        assertEquals(76f, afterRestart.liveMicConfig.subHarmonicVoiceBassPercent, 0.01f)
        assertEquals(LiveMicReverbRoom.VELVET_MEHFIL, afterRestart.liveMicConfig.reverbRoom)
        assertTrue(afterRestart.liveMicConfig.echoEnabled)
        assertEquals(220f, afterRestart.liveMicConfig.echoDelayMs, 0.01f)
        assertTrue(afterRestart.liveMicConfig.pushToTalkMode)
        assertTrue(afterRestart.liveMicConfig.mixWithBackgroundMusic)
        assertTrue(afterRestart.liveMicConfig.autoDuckBackingMusic)
        assertEquals(LiveMicCapsulePreference.BUILTIN_BOTTOM_MIC, afterRestart.liveMicConfig.capsulePreference)
        assertEquals(LiveMicInputSource.RAW_UNPROCESSED_STUDIO, afterRestart.liveMicConfig.inputSource)
        assertEquals(LiveMicBufferProfile.BLUETOOTH_STABLE_GUARD, afterRestart.liveMicConfig.bufferProfile)

        // Music / EQ Mode settings must remain 100% isolated and untouched
        assertEquals(musicPreset.id, afterRestart.activePresetId)
        assertEquals(customMusicGains, afterRestart.bands.map { it.gainDb })
        assertEquals(-1.5f, afterRestart.preampDb, 0.01f)
        assertEquals(50f, afterRestart.bassBoostPercent, 0.01f)

        // Legacy encrypted v5 JSON upgrade null-safety (missing / null appOperatingMode & liveMicConfig)
        val legacyStorage = InMemoryEquiliserConfigStorage()
        legacyStorage.snapshot = legacyStorage.snapshot.copy(
            encryptedV5 = """enc:{"dspEnabled":true,"activePresetId":"harman_over_ear_2018","preampDb":-2.5,"appOperatingMode":null,"liveMicConfig":null}"""
        )
        val legacyRepo = EquiliserRepository(
            storage = legacyStorage,
            encryptFn = { "enc:$it" },
            decryptFn = { it?.removePrefix("enc:") },
            autoHydrate = false
        )
        val upgraded = legacyRepo.awaitLoadedConfig()
        assertEquals(AppOperatingMode.MUSIC_EQ, upgraded.appOperatingMode)
        assertNotNull(upgraded.liveMicConfig)
        assertEquals(5, upgraded.liveMicConfig.vocalBands.size)
        assertEquals(LiveMicPresetId.STAGE_DYNAMIC_PA.id, upgraded.liveMicConfig.activePresetId)
        assertEquals(-2.5f, upgraded.preampDb, 0.01f)
    }

    @Test
    fun stageDynamicPa_boostsTight95HzWooferBassOverBoxy235HzMud() {
        val paConfig = LiveMicPresetId.STAGE_DYNAMIC_PA.toLiveMicConfig().copy(
            noiseGateEnabled = false,
            feedbackDestroyerEnabled = false,
            antiHowlFreqShiftEnabled = false,
            neuralDenoiseStrengthPercent = 0f,
            compressorPunchPercent = 0f,
            masterGainDb = 0f,
            concertAntiEchoEnabled = false,
            aiAdaptiveVocalEnabled = false,
            whisperSensitivePickupEnabled = false
        )

        fun measureSteadyToneRms(freqHz: Double): Double {
            val proc = LiveMicDspProcessor(sampleRateHz = sampleRateHz).apply {
                updateConfig(paConfig)
                setOutputActive(true)
            }
            val input = FloatArray(blockFrames)
            val output = FloatArray(blockFrames * 2)
            var phase = 0.0
            var sumSq = 0.0
            var count = 0
            for (block in 0 until 80) {
                for (i in 0 until blockFrames) {
                    input[i] = (0.12 * sin(phase)).toFloat()
                    phase += 2.0 * PI * freqHz / sampleRateHz
                }
                proc.processMonoToStereoBlock(input, output, blockFrames)
                if (block >= 45) {
                    for (i in 0 until blockFrames) {
                        val y = 0.5 * (output[i * 2].toDouble() + output[i * 2 + 1].toDouble())
                        sumSq += y * y
                        count++
                    }
                }
            }
            return sqrt(sumSq / count)
        }

        val bass95Rms = measureSteadyToneRms(95.0)
        val mud235Rms = measureSteadyToneRms(235.0)
        assertTrue(
            "95 Hz woofer bass RMS ($bass95Rms) must exceed 1.45x 235 Hz boxy mud RMS ($mud235Rms)",
            bass95Rms > mud235Rms * 1.45
        )
    }

    @Test
    fun speakerBleedEchoGuard_suppressesReturningSpeakerEchoAfterHelloBurst() {
        val processor = LiveMicDspProcessor(sampleRateHz = sampleRateHz).apply {
            updateConfig(LiveMicPresetId.STAGE_DYNAMIC_PA.toLiveMicConfig())
            setOutputActive(true)
        }

        val input = FloatArray(blockFrames)
        val output = FloatArray(blockFrames * 2)
        val speechAmp = 10.0.pow(-8.0 / 20.0).toFloat() // -8 dBFS "Hello" speech burst
        val bleedAmp = 10.0.pow(-25.0 / 20.0).toFloat() // -25 dBFS returning Bluetooth/PA speaker bleed

        val speechBlocks = ((0.180 * sampleRateHz) / blockFrames).toInt()  // ~180 ms
        val silenceBlocks = ((0.140 * sampleRateHz) / blockFrames).toInt() // ~140 ms
        val bleedBlocks = ((0.150 * sampleRateHz) / blockFrames).toInt()   // ~150 ms

        var p1 = 0.0
        var p2 = 0.0
        var speechOutSq = 0.0
        var speechCount = 0

        // 1. 180 ms spoken "Hello" burst
        for (block in 0 until speechBlocks) {
            for (i in 0 until blockFrames) {
                input[i] = speechAmp * (0.65f * sin(p1).toFloat() + 0.35f * sin(p2).toFloat())
                p1 += 2.0 * PI * 185.0 / sampleRateHz
                p2 += 2.0 * PI * 740.0 / sampleRateHz
            }
            processor.processMonoToStereoBlock(input, output, blockFrames)
            if (block >= 6) {
                for (i in 0 until blockFrames) {
                    val y = 0.5 * (output[i * 2].toDouble() + output[i * 2 + 1].toDouble())
                    speechOutSq += y * y
                    speechCount++
                }
            }
        }
        val speechOutRms = sqrt(speechOutSq / speechCount)
        assertTrue("Spoken 'Hello' burst must pass loudly through PA chain (speechOutRms=$speechOutRms)", speechOutRms > 0.15)

        // 2. 140 ms pause (Bluetooth A2DP acoustic round-trip delay)
        for (block in 0 until silenceBlocks) {
            input.fill(0f)
            processor.processMonoToStereoBlock(input, output, blockFrames)
        }

        // 3. 150 ms returning speaker bleed (-25 dBFS) picked up by phone mic
        var echoOutSq = 0.0
        var echoCount = 0
        for (block in 0 until bleedBlocks) {
            for (i in 0 until blockFrames) {
                input[i] = bleedAmp * (0.65f * sin(p1).toFloat() + 0.35f * sin(p2).toFloat())
                p1 += 2.0 * PI * 185.0 / sampleRateHz
                p2 += 2.0 * PI * 740.0 / sampleRateHz
            }
            processor.processMonoToStereoBlock(input, output, blockFrames)
            for (i in 0 until blockFrames) {
                val y = 0.5 * (output[i * 2].toDouble() + output[i * 2 + 1].toDouble())
                echoOutSq += y * y
                echoCount++
            }
        }

        val echoOutRms = sqrt(echoOutSq / echoCount)
        assertTrue(
            "Dynamic speaker-bleed echo guard must suppress -25 dBFS returning echo below 0.015 RMS (echoOutRms=$echoOutRms)",
            echoOutRms < 0.015
        )
    }

    @Test
    fun feedbackNotchBank_attenuatesSustainedHowlByAtLeast12DbWithinFastLock() {
        val processor = LiveMicDspProcessor(sampleRateHz = sampleRateHz).apply {
            updateConfig(
                LiveMicConfig(
                    masterGainDb = 0f,
                    lowCutHpfHz = 80f,
                    noiseGateEnabled = false,
                    feedbackDestroyerEnabled = true,
                    antiHowlFreqShiftEnabled = false,
                    inFrontOfSpeakerMaxAntiFeedback = true,
                    concertAntiEchoEnabled = false,
                    aiAdaptiveVocalEnabled = false,
                    autoGainLevelerEnabled = false,
                    whisperSensitivePickupEnabled = false,
                    neuralDenoiseStrengthPercent = 0f,
                    compressorPunchPercent = 0f
                )
            )
            setOutputActive(true)
        }

        val input = FloatArray(blockFrames)
        val output = FloatArray(blockFrames * 2)
        val howlHz = 2850.0
        var phase = 0.0
        var firstLockBlock = -1
        var lateInSq = 0.0
        var lateOutSq = 0.0
        var lateCount = 0

        for (block in 0 until 240) {
            for (i in 0 until blockFrames) {
                val s = (0.35 * sin(phase)).toFloat()
                input[i] = s
                phase += 2.0 * PI * howlHz / sampleRateHz
            }
            processor.processMonoToStereoBlock(input, output, blockFrames)
            if (firstLockBlock < 0 && processor.activeNotchCount > 0) {
                firstLockBlock = block
            }
            if (block >= 160) {
                for (i in 0 until blockFrames) {
                    val x = input[i].toDouble()
                    val y = 0.5 * (output[i * 2].toDouble() + output[i * 2 + 1].toDouble())
                    lateInSq += x * x
                    lateOutSq += y * y
                    lateCount++
                }
            }
        }

        val lockTimeMs = firstLockBlock * (blockFrames * 1000.0 / sampleRateHz)
        val inRms = sqrt(lateInSq / lateCount)
        val outRms = sqrt(lateOutSq / lateCount)
        val attenuationDb = 20.0 * kotlin.math.log10((inRms + 1e-9) / (outRms + 1e-9))

        assertTrue("Feedback notch must lock within 50 ms (locked at ${lockTimeMs}ms, block=$firstLockBlock)", firstLockBlock in 0..12)
        assertTrue(
            "Sustained howling sine wave must be attenuated by >= 12 dB (got ${attenuationDb} dB)",
            attenuationDb >= 12.0
        )
    }

    @Test
    fun speechGatedSmartAgc_boostsSoftHumanSpeechWithoutBoostingRoomNoise() {
        val cfg = LiveMicConfig(
            masterGainDb = 0f,
            lowCutHpfHz = 80f,
            noiseGateEnabled = true,
            noiseGateThresholdDbfs = -52f,
            feedbackDestroyerEnabled = true,
            antiHowlFreqShiftEnabled = false,
            concertAntiEchoEnabled = false,
            aiAdaptiveVocalEnabled = true,
            autoGainLevelerEnabled = true,
            whisperSensitivePickupEnabled = true,
            neuralDenoiseStrengthPercent = 45f,
            compressorPunchPercent = 40f
        )
        val processor = LiveMicDspProcessor(sampleRateHz = sampleRateHz).apply {
            updateConfig(cfg)
            setOutputActive(true)
        }

        val input = FloatArray(blockFrames)
        val output = FloatArray(blockFrames * 2)
        val rng = java.util.Random(42L)
        val noiseAmp = 10.0.pow(-38.0 / 20.0).toFloat() // -38 dBFS broadband room noise

        // 1. Feed 1.0 s of pure broadband room noise at -38 dBFS
        var noiseInSq = 0.0
        var noiseOutSq = 0.0
        var noiseCount = 0
        val noiseBlocks = (1.0 * sampleRateHz / blockFrames).toInt()
        for (b in 0 until noiseBlocks) {
            for (i in 0 until blockFrames) {
                val n = ((rng.nextFloat() * 2f - 1f) * noiseAmp * 1.73f)
                input[i] = n
            }
            processor.processMonoToStereoBlock(input, output, blockFrames)
            if (b >= noiseBlocks / 2) {
                for (i in 0 until blockFrames) {
                    val x = input[i].toDouble()
                    val y = 0.5 * (output[i * 2].toDouble() + output[i * 2 + 1].toDouble())
                    noiseInSq += x * x
                    noiseOutSq += y * y
                    noiseCount++
                }
            }
        }
        val noiseInRms = sqrt(noiseInSq / noiseCount)
        val noiseOutRms = sqrt(noiseOutSq / noiseCount)
        assertFalse("Pure broadband room noise must NOT trigger confirmed Human Speech VAD", processor.isHumanSpeech)
        assertTrue(
            "Speech-Gated Smart AGC must remain frozen on room noise (agcBoostDb=${processor.agcBoostDb})",
            processor.agcBoostDb < 0.5f
        )
        assertTrue(
            "Room noise must NOT be boosted (in=$noiseInRms, out=$noiseOutRms)",
            noiseOutRms <= noiseInRms * 1.15
        )

        // 2. Feed realistic quiet room floor (-54 dBFS) then 1.2 s of soft harmonic human speech (-38 dBFS, +16 dB SNR)
        val speechProcessor = LiveMicDspProcessor(sampleRateHz = sampleRateHz).apply {
            updateConfig(cfg)
            setOutputActive(true)
        }
        val quietFloorAmp = 10.0.pow(-54.0 / 20.0).toFloat()
        repeat(60) {
            for (i in 0 until blockFrames) {
                input[i] = (rng.nextFloat() * 2f - 1f) * quietFloorAmp * 1.73f
            }
            speechProcessor.processMonoToStereoBlock(input, output, blockFrames)
        }

        val speechAmp = 10.0.pow(-38.0 / 20.0).toFloat()
        var speechInSq = 0.0
        var speechOutSq = 0.0
        var speechCount = 0
        var sampleIdx = 0L
        val speechBlocks = (1.2 * sampleRateHz / blockFrames).toInt()
        for (b in 0 until speechBlocks) {
            for (i in 0 until blockFrames) {
                val t = sampleIdx.toDouble() / sampleRateHz
                sampleIdx++
                val s = speechAmp * (
                    0.55f * sin(2.0 * PI * 185.0 * t).toFloat() +
                        0.45f * sin(2.0 * PI * 370.0 * t).toFloat() +
                        0.32f * sin(2.0 * PI * 555.0 * t).toFloat() +
                        0.22f * sin(2.0 * PI * 1110.0 * t).toFloat()
                    )
                input[i] = s
            }
            speechProcessor.processMonoToStereoBlock(input, output, blockFrames)
            if (b >= speechBlocks / 2) {
                for (i in 0 until blockFrames) {
                    val x = input[i].toDouble()
                    val y = 0.5 * (output[i * 2].toDouble() + output[i * 2 + 1].toDouble())
                    speechInSq += x * x
                    speechOutSq += y * y
                    speechCount++
                }
            }
        }
        val speechInRms = sqrt(speechInSq / speechCount)
        val speechOutRms = sqrt(speechOutSq / speechCount)
        assertTrue("Soft harmonic human speech must confirm Human Speech VAD", speechProcessor.isHumanSpeech)
        assertTrue(
            "Speech-Gated Smart AGC must lift soft human speech substantially (in=$speechInRms, out=$speechOutRms, agcDb=${speechProcessor.agcBoostDb})",
            speechOutRms > speechInRms * 3.0 && speechProcessor.agcBoostDb >= 3.0f
        )
    }

    @Test
    fun compositeAecReferenceAndPostDspTapHooks_workZeroAllocAndRemainFinite() {
        val processor = LiveMicDspProcessor(sampleRateHz = sampleRateHz).apply {
            updateConfig(LiveMicPresetId.STAGE_DYNAMIC_PA.toLiveMicConfig())
            setOutputActive(true)
        }
        var tappedFrames = 0
        processor.setPostDspFrameTap(LiveMicPostDspFrameTap { stereo, frameCount, sr ->
            assertEquals(sampleRateHz, sr)
            tappedFrames += frameCount
            for (i in 0 until frameCount * 2) {
                assertTrue(stereo[i].isFinite())
            }
        })

        val input = FloatArray(blockFrames) { i -> (0.12 * sin(2.0 * PI * 220.0 * i / sampleRateHz)).toFloat() }
        val bgmRef = FloatArray(blockFrames) { i -> (0.08 * sin(2.0 * PI * 440.0 * i / sampleRateHz)).toFloat() }
        val output = FloatArray(blockFrames * 2)

        processor.feedCompositeAecReference(bgmRef, 0, blockFrames)
        repeat(10) {
            processor.setExternalBgmReferenceForNextBlock(bgmRef, blockFrames)
            processor.processMonoToStereoBlock(input, output, blockFrames)
        }
        assertEquals(blockFrames * 10, tappedFrames)
        assertTrue(output.all { it.isFinite() && it in -1f..1f })
        processor.setPostDspFrameTap(null)
    }

    @Test
    fun divineBedSynth_allSixPresetsRenderFiniteStereoAudio_andAutoDucksAndBloomsWithVad() {
        val bed = LiveMicDivineBedEngine(sampleRateHz = sampleRateHz)
        val builtInPresets = listOf(
            DivineBedPreset.SACRED_TANPURA,
            DivineBedPreset.DIVINE_BANSURI_TEMPLE_PAD,
            DivineBedPreset.VEDIC_OM_MEDITATIVE_DRONE,
            DivineBedPreset.DEVOTIONAL_SANTOOR_SHIMMER,
            DivineBedPreset.GRAND_STAGE_KEYNOTE_PAD,
            DivineBedPreset.SOFT_PIANO_STORY_BED
        )
        val stereo = FloatArray(blockFrames * 2)

        for (p in builtInPresets) {
            bed.reset()
            bed.enabled = true
            bed.preset = p
            bed.scale = DivineBedScale.C_SHARP
            bed.volumePercent = 50f
            bed.autoDuckDepthDb = 10f

            // Render 2.0 seconds so 1.5s cinematic fade-in reaches full bloom
            val blocks = (2.0 * sampleRateHz / blockFrames).toInt()
            var energySum = 0.0
            for (b in 0 until blocks) {
                val active = bed.renderStereoBlock(stereo, blockFrames, isHumanSpeech = false)
                assertTrue("Expected preset $p to render active audio", active)
                for (i in stereo.indices) {
                    assertTrue("Non-finite sample in preset $p", stereo[i].isFinite())
                    assertTrue("Out-of-bounds sample in preset $p: ${stereo[i]}", stereo[i] in -0.95f..0.95f)
                }
                if (b >= blocks - 40) {
                    for (s in stereo) energySum += (s * s).toDouble()
                }
            }
            val rms = sqrt(energySum / (40.0 * stereo.size))
            assertTrue("Expected preset $p to produce audible RMS > 0.002 (got $rms)", rms > 0.002)
        }

        // Verify VAD Auto-Ducking (-10 dB depth, ~120 ms attack) and Bloom (>1.1s pause, ~900 ms release)
        bed.reset()
        bed.enabled = true
        bed.preset = DivineBedPreset.SACRED_TANPURA
        bed.scale = DivineBedScale.C
        bed.volumePercent = 45f
        bed.autoDuckDepthDb = 10f

        // 1. Let fade-in finish completely (2.0s silence)
        repeat((2.0 * sampleRateHz / blockFrames).toInt()) {
            bed.renderStereoBlock(stereo, blockFrames, isHumanSpeech = false)
        }
        val unDuckedDb = bed.currentDuckGainDb
        assertTrue("Expected near 0 dB ducking before speech (got $unDuckedDb)", unDuckedDb > -0.8f)

        // 2. Active human speech for 0.6s -> must duck substantially towards -10 dB
        repeat((0.6 * sampleRateHz / blockFrames).toInt()) {
            bed.renderStereoBlock(stereo, blockFrames, isHumanSpeech = true)
        }
        val duckedDb = bed.currentDuckGainDb
        assertTrue("Expected VAD ducking to drop <= -7.5 dB (got $duckedDb)", duckedDb <= -7.5f)
        assertTrue("Expected isDuckingActive = true during speech", bed.isDuckingActive)

        // 3. Silence for 2.8s (>1.1s hold + ~900ms bloom release) -> must bloom back near 0 dB
        repeat((2.8 * sampleRateHz / blockFrames).toInt()) {
            bed.renderStereoBlock(stereo, blockFrames, isHumanSpeech = false)
        }
        val bloomedDb = bed.currentDuckGainDb
        assertFalse("Expected isDuckingActive = false after >1.1s silence", bed.isDuckingActive)
        assertTrue("Expected bed to bloom back above -2.5 dB (got $bloomedDb)", bloomedDb > -2.5f)
    }

    @Test
    fun divineBedPreLimiterMixing_preservesVoiceOnlyTapAndRespectsBrickwallCeilingAndCompositeAec() {
        val processor = LiveMicDspProcessor(sampleRateHz = sampleRateHz).apply {
            updateConfig(
                LiveMicPresetId.STAGE_DYNAMIC_PA.toLiveMicConfig().copy(
                    noiseGateThresholdDbfs = -80f,
                    masterGainDb = 0f,
                    reverbRoom = LiveMicReverbRoom.OFF,
                    reverbMixPercent = 0f,
                    echoEnabled = false
                )
            )
            setOutputActive(true)
        }

        val bed = LiveMicDivineBedEngine(sampleRateHz = sampleRateHz).apply {
            enabled = true
            preset = DivineBedPreset.VEDIC_OM_MEDITATIVE_DRONE
            scale = DivineBedScale.C
            volumePercent = 85f
            autoDuckDepthDb = 6f
        }
        val bedStereo = FloatArray(blockFrames * 2)
        // Warm up bed fade-in to full level
        repeat((1.8 * sampleRateHz / blockFrames).toInt()) {
            bed.renderStereoBlock(bedStereo, blockFrames, isHumanSpeech = false)
        }

        var voiceOnlyEnergy = 0.0
        var compositeEnergy = 0.0
        var tapCalls = 0
        processor.setPostDspVoiceOnlyTap(LiveMicPostDspFrameTap { stereo, frames, _ ->
            for (i in 0 until frames * 2) {
                assertTrue(stereo[i].isFinite())
                voiceOnlyEnergy += (stereo[i] * stereo[i]).toDouble()
            }
        })
        processor.setPostDspFrameTap(LiveMicPostDspFrameTap { stereo, frames, _ ->
            tapCalls++
            for (i in 0 until frames * 2) {
                assertTrue(stereo[i].isFinite())
                assertTrue("Composite output exceeded ceiling: ${stereo[i]}", abs(stereo[i]) <= 0.99f)
                compositeEnergy += (stereo[i] * stereo[i]).toDouble()
            }
        })

        // Silence on mic input + loud Divine Bed -> voice-only tap stays near-silent while composite carries bed!
        val silentMic = FloatArray(blockFrames)
        val outStereo = FloatArray(blockFrames * 2)
        repeat(20) {
            bed.renderStereoBlock(bedStereo, blockFrames, isHumanSpeech = false)
            processor.setExternalBgmStereoForNextBlock(bedStereo, blockFrames)
            processor.processMonoToStereoBlock(silentMic, outStereo, blockFrames)
        }

        assertEquals(20, tapCalls)
        assertTrue("Composite output must contain Divine Bed audio (energy=$compositeEnergy)", compositeEnergy > 0.5)
        assertTrue(
            "Voice-only tap must exclude Divine Bed audio (voiceOnly=$voiceOnlyEnergy, composite=$compositeEnergy)",
            voiceOnlyEnergy < compositeEnergy * 0.02
        )

        // Verify direct mixWithVoiceAndFeedAecReference helper clamps safely and feeds AEC reference
        val aec = LiveMicAcousticEchoCanceler(sampleRateHz)
        val hotVoice = FloatArray(blockFrames * 2) { 0.92f }
        val monoScratch = FloatArray(blockFrames)
        bed.mixWithVoiceAndFeedAecReference(hotVoice, bedStereo, blockFrames, aec, monoScratch)
        assertTrue("Mixed stereo must stay clamped inside [-0.98, +0.98]", hotVoice.all { it.isFinite() && it in -0.98f..0.98f })
        assertTrue("Mono composite scratch must stay finite", monoScratch.all { it.isFinite() && it in -0.98f..0.98f })

        processor.setPostDspVoiceOnlyTap(null)
        processor.setPostDspFrameTap(null)
    }

    @Test
    fun roomCalibrator_measuresNoiseFloorEchoDelayAndRoomResonanceAccurately() {
        val calibrator = LiveMicRoomCalibrator(sampleRateHz = sampleRateHz)
        calibrator.start()
        assertTrue(calibrator.isRunning)

        val rng = java.util.Random(42L)
        val simulatedDelayMs = 60.0
        val delaySamples = ((simulatedDelayMs / 1000.0) * sampleRateHz).toInt()
        val delayRing = FloatArray(delaySamples + blockFrames)
        var ringWrite = 0
        var sampleIdx = 0L

        val micIn = FloatArray(blockFrames)
        val spkOut = FloatArray(blockFrames * 2)
        val ambientAmp = 10.0.pow(-46.0 / 20.0).toFloat() // ~ -46 dBFS noise floor
        var completed = false

        val maxBlocks = (calibrator.totalSamples / blockFrames) + 4
        for (b in 0 until maxBlocks) {
            for (i in 0 until blockFrames) {
                val noise = (rng.nextFloat() * 2f - 1f) * ambientAmp * 1.732f
                val readIdx = (ringWrite - delaySamples + delayRing.size) % delayRing.size
                val echoedSpk = delayRing[readIdx] * 0.65f
                // Inject a prominent 1220 Hz speaker/room resonance whenever chirp audio returns
                val resonance = if (abs(echoedSpk) > 0.002f) {
                    (0.065 * sin(2.0 * PI * 1220.0 * sampleIdx / sampleRateHz)).toFloat()
                } else {
                    0f
                }
                micIn[i] = noise + echoedSpk + resonance
                sampleIdx++
                ringWrite = (ringWrite + 1) % delayRing.size
            }
            val done = calibrator.processBlock(micIn, spkOut, blockFrames)
            // Feed emitted speaker chirp into simulated room delay line for subsequent blocks
            val writeStart = (ringWrite - blockFrames + delayRing.size) % delayRing.size
            for (i in 0 until blockFrames) {
                val s = spkOut[i * 2]
                assertTrue("Calibration chirp output must remain finite and gentle", s.isFinite() && abs(s) <= 0.12f)
                delayRing[(writeStart + i) % delayRing.size] = s
            }
            if (done) {
                completed = true
                break
            }
        }

        assertTrue("3-second room calibration must complete cleanly", completed)
        assertFalse(calibrator.isRunning)

        val result = calibrator.computeResult()
        assertTrue(
            "Expected measured noise floor near -46 dBFS (got ${result.noiseFloorDbfs})",
            result.noiseFloorDbfs in -53f..-38f
        )
        assertTrue(
            "Expected measured echo delay near 60 ms (got ${result.measuredEchoDelayMs})",
            result.measuredEchoDelayMs in 48f..74f
        )
        assertTrue(
            "Expected 1220 Hz room resonance to be detected (got ${result.resonantFrequenciesHz})",
            result.resonantFrequenciesHz.any { abs(it - 1220f) < 5f }
        )

        // Verify applying calibration result to processor seeds AEC delay & standby notches without throwing
        val processor = LiveMicDspProcessor(sampleRateHz = sampleRateHz).apply {
            updateConfig(LiveMicPresetId.STAGE_DYNAMIC_PA.toLiveMicConfig())
        }
        val resArr = FloatArray(result.resonantFrequenciesHz.size) { result.resonantFrequenciesHz[it] }
        processor.applyAutoCalibrationResult(result.measuredEchoDelayMs, resArr, resArr.size)
        val telemetry = processor.readAiTelemetrySnapshot("Test PA")
        assertTrue("Expected calibrated AEC delay > 35 ms (got ${telemetry.aecDelayMs})", telemetry.aecDelayMs > 35f)
    }

    private fun goertzelMagnitude(samples: FloatArray, targetFreqHz: Double, sampleRate: Int): Double {
        val n = samples.size
        val k = (0.5 + (n * targetFreqHz) / sampleRate).toInt()
        val omega = (2.0 * PI * k) / n
        val coeff = 2.0 * cos(omega)
        var q0: Double
        var q1 = 0.0
        var q2 = 0.0
        for (i in 0 until n) {
            q0 = coeff * q1 - q2 + samples[i].toDouble()
            q2 = q1
            q1 = q0
        }
        val power = q1 * q1 + q2 * q2 - q1 * q2 * coeff
        return sqrt(power.coerceAtLeast(0.0)) / n
    }
}
