package com.equiliser.dsp.audio.mic

import com.equiliser.dsp.model.DivineBedPreset
import com.equiliser.dsp.model.DivineBedScale
import com.equiliser.dsp.model.LiveMicConfig
import com.google.gson.Gson
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.sin
import kotlin.math.sqrt

/**
 * Targeted regression tests for the 3 Live Mic v1.1.8 fixes:
 *  - Bug 1: >80 ms stale-buffer drop rule, render-queue flush guard, stage timing & Low Latency mode
 *  - Bug 2: Single-authority AEC convergence (ERLE), Echo Control slider scaling, chirp echo test & voice safety
 *  - Bug 3: Audible Divine Bed mix within <1s, 0-100% volume scaling, auto-duck/bloom & tap isolation
 */
class LiveMicBugFixesTest {

    // -------------------------------------------------------------------------
    // BUG 1 — Latency drop rule (>80 ms stale buffer dropped, not played)
    // -------------------------------------------------------------------------

    @Test
    fun latencyController_dropsStaleBufferOlderThan80Ms_andFlushesBacklogOnStall() {
        val controller = LiveMicLatencyController()
        val t0Ns = 1_000_000_000L

        // 1. Fresh captured block (12 ms old, 24 ms queued on wired speaker) -> PLAY
        val freshAction = controller.evaluateBlockFreshness(
            captureTimestampNs = t0Ns,
            nowNs = t0Ns + 12_000_000L,
            queuedRenderMs = 24f,
            isBluetoothOutput = false,
            lowLatencyMode = false
        )
        assertEquals("Fresh block (<= 80 ms) must be played", LiveMicLatencyAction.PLAY, freshAction)
        assertEquals(0L, controller.droppedStaleBlocks)

        // 2. Stale captured block (92 ms old, > 80 ms cap) -> DROP_STALE (never queued/played)
        val staleAction = controller.evaluateBlockFreshness(
            captureTimestampNs = t0Ns,
            nowNs = t0Ns + 92_000_000L,
            queuedRenderMs = 20f,
            isBluetoothOutput = false,
            lowLatencyMode = false
        )
        assertEquals("Stale block (> 80 ms) must be dropped, not played", LiveMicLatencyAction.DROP_STALE, staleAction)
        assertEquals(1L, controller.droppedStaleBlocks)

        // 3. Bluetooth A2DP stall backlog (280 ms queued > 220 ms cap) -> DROP_AND_FLUSH_TRACK
        val btBacklogAction = controller.evaluateBlockFreshness(
            captureTimestampNs = t0Ns,
            nowNs = t0Ns + 10_000_000L,
            queuedRenderMs = 280f,
            isBluetoothOutput = true,
            lowLatencyMode = false
        )
        assertEquals(
            "Bluetooth backlog above safe ceiling must trigger flush",
            LiveMicLatencyAction.DROP_AND_FLUSH_TRACK,
            btBacklogAction
        )
        assertEquals(2L, controller.droppedStaleBlocks)
        assertEquals(1L, controller.queueFlushes)

        // 4. Low Latency mode tightens wired queue cap (65 ms queued -> flush in Low Latency, play in normal)
        val normalWired65 = controller.evaluateBlockFreshness(
            captureTimestampNs = t0Ns,
            nowNs = t0Ns + 6_000_000L,
            queuedRenderMs = 65f,
            isBluetoothOutput = false,
            lowLatencyMode = false
        )
        assertEquals(LiveMicLatencyAction.PLAY, normalWired65)

        val lowLatWired65 = controller.evaluateBlockFreshness(
            captureTimestampNs = t0Ns,
            nowNs = t0Ns + 6_000_000L,
            queuedRenderMs = 65f,
            isBluetoothOutput = false,
            lowLatencyMode = true
        )
        assertEquals(LiveMicLatencyAction.DROP_AND_FLUSH_TRACK, lowLatWired65)

        // 5. Stage timing recording & diagnostic formatting
        controller.recordStageTimingsNs(
            captureNs = 4_000_000L,
            aecNs = 600_000L,
            voiceIsolatorNs = 250_000L,
            dspRestNs = 500_000L,
            trackWriteNs = 2_000_000L,
            queuedRenderMs = 32f,
            baseHardwareLatencyMs = 18f
        )
        assertTrue("Capture-to-render latency should be < 100 ms on wired", controller.captureToRenderMs in 18f..99f)
        val logLine = controller.formatDiagnosticLog("Wired AUX", 48_000, 192, lowLatencyMode = true)
        assertTrue(logLine.contains("route=Wired AUX"))
        assertTrue(logLine.contains("drops="))
    }

    @Test
    fun lowLatencyMode_bypassesHeavyNonEssentialStages_andKeepsVoiceClean() {
        val sr = 48_000
        val processor = LiveMicDspProcessor(sampleRateHz = sr)
        processor.updateConfig(
            LiveMicConfig(
                lowLatencyMode = true,
                crowdVoiceIsolationEnabled = true,
                reverbMixPercent = 40f,
                echoEnabled = true,
                echoMixPercent = 35f,
                concertAntiEchoEnabled = true
            ),
            phoneSpeakerSafetyCap = false
        )
        processor.setOutputActive(true)

        val block = 192
        val inMono = FloatArray(block)
        val outStereo = FloatArray(block * 2)
        var outSq = 0.0
        var peak = 0f

        for (b in 0 until 150) {
            for (i in 0 until block) {
                val t = (b * block + i).toDouble() / sr
                inMono[i] = (0.14 * sin(2.0 * PI * 240.0 * t) + 0.08 * sin(2.0 * PI * 680.0 * t)).toFloat()
            }
            processor.processMonoToStereoBlock(inMono, outStereo, block)
            if (b >= 30) {
                for (s in outStereo) {
                    assertTrue("Output sample must be finite", s.isFinite())
                    val a = abs(s)
                    if (a > peak) peak = a
                    outSq += s * s
                }
            }
        }
        val rms = sqrt(outSq / (120 * block * 2))
        assertTrue("Voice must remain clear in Low Latency mode (rms=$rms)", rms > 0.04)
        assertTrue("Brickwall limiter must stay <= 0.99 (peak=$peak)", peak <= 0.99f)
        assertEquals(
            "Heavy voice isolator stage must be bypassed in Low Latency mode",
            0L,
            processor.lastBlockVoiceIsolatorNs
        )
    }

    // -------------------------------------------------------------------------
    // BUG 2 — AEC convergence, Echo Control slider scaling, chirp test & voice safety
    // -------------------------------------------------------------------------

    @Test
    fun aec_convergesOnDelayedSpeakerEcho_andEchoControlSliderScalesSuppression() {
        val sr = 48_000
        val delaySamples = (0.025 * sr).toInt() // 25 ms speaker-to-mic acoustic path

        fun runEchoScenario(suppressionStrength: Float): Pair<Double, Float> {
            val aec = LiveMicAcousticEchoCanceler(sampleRateHz = sr)
            aec.suppressionStrength = suppressionStrength
            aec.updateHardwarePlaybackDelayMs(0f)

            val refDelay = FloatArray(delaySamples)
            var delayIdx = 0
            val totalSamples = sr * 3 // 3 seconds of realistic speech-like far-end + returning echo
            var echoInSq = 0.0
            var echoOutSq = 0.0
            val measureStart = sr * 2 // measure final second after convergence

            for (n in 0 until totalSamples) {
                val t = n.toDouble() / sr
                // Broadband speech-like far-end signal with syllable envelope
                val syllable = 0.55 + 0.45 * sin(2.0 * PI * 3.2 * t)
                val farEnd = (syllable * (
                    0.22 * sin(2.0 * PI * 195.0 * t) +
                        0.18 * sin(2.0 * PI * 520.0 * t) +
                        0.14 * sin(2.0 * PI * 1180.0 * t) +
                        0.08 * sin(2.0 * PI * 2450.0 * t)
                    )).toFloat()

                val delayedEcho = refDelay[delayIdx] * 0.55f
                refDelay[delayIdx] = farEnd
                delayIdx = (delayIdx + 1) % delaySamples

                aec.pushReferenceSample(farEnd)
                val cleaned = aec.processMicSample(
                    micSample = delayedEcho,
                    enabled = true,
                    aggressiveConcertMode = true
                )

                if (n >= measureStart) {
                    echoInSq += delayedEcho * delayedEcho
                    echoOutSq += cleaned * cleaned
                }
            }
            val ratio = sqrt(echoOutSq / echoInSq.coerceAtLeast(1e-12))
            return ratio to aec.erleDb
        }

        val (residualLow, _) = runEchoScenario(suppressionStrength = 0.25f)
        val (residualMax, erleMax) = runEchoScenario(suppressionStrength = 1.0f)

        assertTrue(
            "Max Echo Control must strongly suppress echo (residualRatio=$residualMax, erle=$erleMax dB)",
            residualMax < 0.30 && erleMax > 4.0f
        )
        assertTrue(
            "Echo Control at 100% (ratio=$residualMax) must suppress more echo than at 25% (ratio=$residualLow)",
            residualMax < residualLow
        )
    }

    @Test
    fun aec_neverMutesNearEndRealVoice_evenAtMaxEchoControl() {
        val sr = 48_000
        val processor = LiveMicDspProcessor(sampleRateHz = sr)
        processor.updateConfig(
            LiveMicConfig(
                concertAntiEchoEnabled = true,
                echoSuppressionPercent = 100f,
                feedbackDestroyerEnabled = true,
                noiseGateEnabled = true
            ),
            phoneSpeakerSafetyCap = false
        )
        processor.setOutputActive(true)

        val block = 256
        val inMono = FloatArray(block)
        val outStereo = FloatArray(block * 2)
        var lastSecondSq = 0.0
        val totalBlocks = (sr * 3) / block
        val measureStartBlock = (sr * 2) / block

        var phase = 0.0
        for (b in 0 until totalBlocks) {
            for (i in 0 until block) {
                val t = (b * block + i).toDouble() / sr
                // Continuous natural near-end human voice (non-periodic dual-syllabic cadence + pitch inflection + formants)
                val mod = 0.65 + 0.22 * sin(2.0 * PI * 3.3 * t) + 0.13 * sin(2.0 * PI * 1.9 * t)
                val f0 = 185.0 + 25.0 * sin(2.0 * PI * 1.1 * t)
                phase += 2.0 * PI * f0 / sr
                inMono[i] = (mod * (
                    0.055 * sin(phase) +
                        0.042 * sin(phase * 2.0) +
                        0.028 * sin(phase * 3.0) +
                        0.016 * sin(phase * 5.0)
                    )).toFloat()
            }
            processor.processMonoToStereoBlock(inMono, outStereo, block)
            if (b >= measureStartBlock) {
                for (s in outStereo) lastSecondSq += s * s
            }
        }

        val lastSecondRms = sqrt(lastSecondSq / ((totalBlocks - measureStartBlock) * block * 2))
        val ai = processor.readAiTelemetrySnapshot()
        assertTrue(
            "Real near-end voice must NEVER be self-muted even at 100% Echo Control (rms=$lastSecondRms, erle=${ai.erleDb} dB)",
            lastSecondRms > 0.08 && ai.erleDb < 2.0f
        )
    }

    @Test
    fun quickEchoChirpTest_measuresEchoLevelAndDelayAccurately() {
        val sr = 48_000
        val calibrator = LiveMicRoomCalibrator(sampleRateHz = sr)
        calibrator.startQuickEchoTest()

        val delaySamples = (0.024 * sr).toInt() // 24 ms round-trip
        val echoDelayLine = FloatArray(delaySamples)
        var delayIdx = 0
        val block = 256
        val micIn = FloatArray(block)
        val spkOut = FloatArray(block * 2)

        var finished = false
        var guard = 0
        while (!finished && guard < 400) {
            finished = calibrator.processBlock(micIn, spkOut, block)
            for (i in 0 until block) {
                val outMono = 0.5f * (spkOut[i * 2] + spkOut[i * 2 + 1])
                val delayed = echoDelayLine[delayIdx] * 0.35f // ~ -9 dB acoustic echo return
                echoDelayLine[delayIdx] = outMono
                delayIdx = (delayIdx + 1) % delaySamples
                micIn[i] = delayed
            }
            guard++
        }

        assertTrue("Quick echo chirp test must complete within ~1s", finished)
        val result = calibrator.computeEchoTestResult()
        assertTrue("Measured echo dB must be finite and audible (echoDb=${result.measuredEchoDb})", result.measuredEchoDb > -30f && result.measuredEchoDb <= 0f)
        assertTrue("Measured echo delay must be near 24 ms (got ${result.measuredDelayMs} ms)", result.measuredDelayMs in 14f..38f)
        assertTrue("Summary must report dB", result.summary.contains("dB"))
    }

    // -------------------------------------------------------------------------
    // BUG 3 — Divine Bed audible mix, 0-100% volume scaling, auto-duck & recording isolation
    // -------------------------------------------------------------------------

    @Test
    fun divineBed_isAudibleWithinHalfSecond_scalesWithVolume_andMixesCleanlyWithVoice() {
        val sr = 48_000
        val block = 256

        fun renderBedRms(volumePercent: Float, durationSec: Float): Double {
            val bed = LiveMicDivineBedEngine(sampleRateHz = sr).apply {
                enabled = true
                preset = DivineBedPreset.SACRED_TANPURA
                scale = DivineBedScale.C
                this.volumePercent = volumePercent
                autoDuckDepthDb = 10f
            }
            val buf = FloatArray(block * 2)
            val blocks = ((sr * durationSec) / block).toInt()
            var sq = 0.0
            var count = 0
            for (b in 0 until blocks) {
                bed.renderStereoBlock(buf, block, isHumanSpeech = false)
                // Measure last half of window (e.g., 0.25s..0.5s proves <1s audibility)
                if (b >= blocks / 2) {
                    for (s in buf) {
                        assertTrue(s.isFinite())
                        assertTrue("Bed must stay headroom-safe", abs(s) <= 0.90f)
                        sq += s * s
                        count++
                    }
                }
            }
            return sqrt(sq / count.coerceAtLeast(1))
        }

        val rmsZero = renderBedRms(0f, 0.5f)
        val rmsDefault22 = renderBedRms(22f, 0.5f)
        val rmsHigh80 = renderBedRms(80f, 0.5f)

        assertTrue("Volume 0% must produce silence (rms=$rmsZero)", rmsZero < 1e-4)
        assertTrue(
            "Default 22% bed must be clearly audible within 0.5s (rms=$rmsDefault22)",
            rmsDefault22 > 0.015
        )
        assertTrue(
            "80% volume (rms=$rmsHigh80) must be noticeably louder than 22% (rms=$rmsDefault22)",
            rmsHigh80 > rmsDefault22 * 1.8
        )

        // Verify full mix path into LiveMicDspProcessor output bus + voice-only tap exclusion
        val bed = LiveMicDivineBedEngine(sampleRateHz = sr).apply {
            enabled = true
            preset = DivineBedPreset.SOFT_PIANO_STORY_BED
            volumePercent = 40f
        }
        val processor = LiveMicDspProcessor(sampleRateHz = sr)
        processor.updateConfig(LiveMicConfig(divineBedEnabled = true, divineBedVolumePercent = 40f), false)
        processor.setOutputActive(true)

        var voiceOnlySq = 0.0
        var compositeSq = 0.0
        processor.setPostDspVoiceOnlyTap { stereo, frames, _ ->
            for (i in 0 until frames * 2) voiceOnlySq += stereo[i] * stereo[i]
        }

        val silentMic = FloatArray(block)
        val bedStereo = FloatArray(block * 2)
        val outStereo = FloatArray(block * 2)
        val blocks = (sr * 0.8f / block).toInt()
        for (b in 0 until blocks) {
            val hasBed = bed.renderStereoBlock(bedStereo, block, isHumanSpeech = false)
            assertTrue(hasBed)
            processor.setExternalBgmStereoForNextBlock(bedStereo, block)
            processor.processMonoToStereoBlock(silentMic, outStereo, block)
            if (b >= blocks / 2) {
                for (s in outStereo) compositeSq += s * s
            }
        }
        val compositeRms = sqrt(compositeSq / ((blocks / 2) * block * 2))
        val voiceOnlyRms = sqrt(voiceOnlySq / (blocks * block * 2))
        assertTrue("Composite output must carry audible Divine Bed (rms=$compositeRms)", compositeRms > 0.02)
        assertTrue("Voice-only tap must remain clean/bed-free (rms=$voiceOnlyRms)", voiceOnlyRms < 1e-3)
    }

    @Test
    fun legacyConfigJsonWithoutV119Fields_hydratesSafeEchoControlAndLowLatencyDefaults() {
        val legacyJson = """{"activePresetId":"stage_dynamic_pa","divineBedEnabled":false,"part2DefaultsApplied":true}"""
        val decoded = Gson().fromJson(legacyJson, LiveMicConfig::class.java).sanitized()
        assertEquals(75f, decoded.echoSuppressionPercent, 0.01f)
        assertEquals(false, decoded.lowLatencyMode)
        assertTrue(decoded.v119DefaultsApplied)
    }
}

