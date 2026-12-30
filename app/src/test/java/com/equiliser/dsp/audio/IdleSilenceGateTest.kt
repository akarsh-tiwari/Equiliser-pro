package com.equiliser.dsp.audio

import com.equiliser.dsp.audio.dsp.ai.AiRuntimeCoordinator
import com.equiliser.dsp.model.EngineRuntimeState
import com.equiliser.dsp.model.PersistedDspConfig
import com.equiliser.dsp.model.VisualizerFrame
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class IdleSilenceGateTest {

    @Test
    fun silenceThresholdUsesMinus60DbfsBoundary() {
        assertTrue(AudioVisualizerEngine.isBelowSilenceThreshold(0f))
        assertTrue(AudioVisualizerEngine.isBelowSilenceThreshold(0.0005f))
        assertTrue(AudioVisualizerEngine.isBelowSilenceThreshold(0.00099f))
        assertFalse(AudioVisualizerEngine.isBelowSilenceThreshold(0.001f))
        assertFalse(AudioVisualizerEngine.isBelowSilenceThreshold(0.01f))
        assertFalse(AudioVisualizerEngine.isBelowSilenceThreshold(0.25f))
    }

    @Test
    fun silenceGateTripsImmediatelyWhenPlaybackInactiveOrAfter1200msSilence() {
        assertTrue(
            AudioVisualizerEngine.isSilenceGateTripped(
                isPlaybackActive = false,
                nowMs = 5_000L,
                lastRealSignalMs = 4_900L,
                timeoutMs = 1_200L
            )
        )
        assertFalse(
            AudioVisualizerEngine.isSilenceGateTripped(
                isPlaybackActive = true,
                nowMs = 5_800L,
                lastRealSignalMs = 5_000L,
                timeoutMs = 1_200L
            )
        )
        assertTrue(
            AudioVisualizerEngine.isSilenceGateTripped(
                isPlaybackActive = true,
                nowMs = 6_200L,
                lastRealSignalMs = 5_000L,
                timeoutMs = 1_200L
            )
        )
        assertTrue(
            AudioVisualizerEngine.isSilenceGateTripped(
                isPlaybackActive = true,
                nowMs = 6_500L,
                lastRealSignalMs = 0L,
                timeoutMs = 1_200L
            )
        )
    }

    @Test
    fun aiCoordinatorPausesInferenceAndShowsStandbyWhenIdle() {
        assertFalse(
            AiRuntimeCoordinator.shouldRunInference(
                isAudioPlaying = false,
                isAudioActive = true,
                isCallActive = false
            )
        )
        assertFalse(
            AiRuntimeCoordinator.shouldRunInference(
                isAudioPlaying = true,
                isAudioActive = false,
                isCallActive = false
            )
        )
        assertFalse(
            AiRuntimeCoordinator.shouldRunInference(
                isAudioPlaying = true,
                isAudioActive = true,
                isCallActive = true
            )
        )
        assertTrue(
            AiRuntimeCoordinator.shouldRunInference(
                isAudioPlaying = true,
                isAudioActive = true,
                isCallActive = false
            )
        )

        assertEquals(
            AiRuntimeCoordinator.LABEL_AI_STANDBY,
            AiRuntimeCoordinator.resolveAiStatusLabel(
                aiAdaptiveEnabled = true,
                isAudioActuallyPlaying = false,
                rawAdaptiveLabel = "AI Adapting • Neural Continuous"
            )
        )
        assertEquals(
            AiRuntimeCoordinator.LABEL_AI_ADAPTING,
            AiRuntimeCoordinator.resolveAiStatusLabel(
                aiAdaptiveEnabled = true,
                isAudioActuallyPlaying = true,
                rawAdaptiveLabel = "Manual Preset"
            )
        )
        assertEquals(
            "AI Adapting • Vocal Clarity 88%",
            AiRuntimeCoordinator.resolveAiStatusLabel(
                aiAdaptiveEnabled = true,
                isAudioActuallyPlaying = true,
                rawAdaptiveLabel = "AI Adapting • Vocal Clarity 88%"
            )
        )
    }

    @Test
    fun dspRuntimeStateShowsStandbyWhenIdleAndNeverStuckRecovering() {
        assertEquals(
            EngineRuntimeState.BYPASSED,
            DspEngineManager.resolveRuntimeState(
                dspEnabled = false,
                sessionSuspended = false,
                isIdleAutoSuspended = false,
                playbackActive = true,
                isRecovering = true,
                hasVerifiedEnabledEffect = true
            )
        )
        assertEquals(
            EngineRuntimeState.STANDBY,
            DspEngineManager.resolveRuntimeState(
                dspEnabled = true,
                sessionSuspended = false,
                isIdleAutoSuspended = false,
                playbackActive = false,
                isRecovering = true,
                hasVerifiedEnabledEffect = false
            )
        )
        assertEquals(
            EngineRuntimeState.RECOVERING,
            DspEngineManager.resolveRuntimeState(
                dspEnabled = true,
                sessionSuspended = false,
                isIdleAutoSuspended = false,
                playbackActive = true,
                isRecovering = true,
                hasVerifiedEnabledEffect = false
            )
        )
        assertEquals(
            EngineRuntimeState.ACTIVE,
            DspEngineManager.resolveRuntimeState(
                dspEnabled = true,
                sessionSuspended = false,
                isIdleAutoSuspended = false,
                playbackActive = true,
                isRecovering = false,
                hasVerifiedEnabledEffect = true
            )
        )
        assertEquals(
            EngineRuntimeState.STANDBY,
            DspEngineManager.resolveRuntimeState(
                dspEnabled = true,
                sessionSuspended = false,
                isIdleAutoSuspended = false,
                playbackActive = true,
                isRecovering = false,
                hasVerifiedEnabledEffect = false
            )
        )
    }

    @Test
    fun defaultConfigDisablesSyntheticFallbackAndStartsInSimpleMode() {
        val cfg = PersistedDspConfig()
        assertFalse(cfg.visualizerSyntheticFallback)
        assertTrue(cfg.isSimpleMode)
        val idleFrame = VisualizerFrame()
        assertFalse(idleFrame.isAudioActive)
        assertFalse(idleFrame.isUsingFallbackSynthesis)
    }

    @Test
    fun hardwarePeakRmsSilenceGateRejectsDigitalSilenceWithoutMutingUnsupportedHals() {
        assertTrue(AudioVisualizerEngine.isHardwareMeasurementSilent(peakMb = -9600, rmsMb = -9600))
        assertTrue(AudioVisualizerEngine.isHardwareMeasurementSilent(peakMb = -5800, rmsMb = -6400))
        assertFalse(AudioVisualizerEngine.isHardwareMeasurementSilent(peakMb = -1800, rmsMb = -2600))
        assertFalse(AudioVisualizerEngine.isHardwareMeasurementSilent(peakMb = -3500, rmsMb = -4200))
        // Unsupported OEM HALs returning (0, 0) must not falsely mute genuine playback
        assertFalse(AudioVisualizerEngine.isHardwareMeasurementSilent(peakMb = 0, rmsMb = 0))
    }

    @Test
    fun waveformAndFftNoiseGatesRejectIdleQuantizationDitherAndAcceptRealAudio() {
        // 1-LSB 8-bit PCM dither (1/128 = 0.0078125) and minor DC ripple must NOT wake visualizer
        assertFalse(AudioVisualizerEngine.isWaveformSignalAudible(centeredRms = 0.0f, centeredPeak = 0.0f))
        assertFalse(AudioVisualizerEngine.isWaveformSignalAudible(centeredRms = 0.0078f, centeredPeak = 0.0078f))
        assertFalse(AudioVisualizerEngine.isWaveformSignalAudible(centeredRms = 0.011f, centeredPeak = 0.020f))
        // Genuine audible music/speech waveform passes cleanly
        assertTrue(AudioVisualizerEngine.isWaveformSignalAudible(centeredRms = 0.045f, centeredPeak = 0.14f))
        assertTrue(AudioVisualizerEngine.isWaveformSignalAudible(centeredRms = 0.18f, centeredPeak = 0.55f))

        // Idle single-bin FFT dither/noise must NOT wake visualizer
        assertFalse(AudioVisualizerEngine.isFftSignalAudible(maxBinEnergy = 0.0f, activeBinCount = 0))
        assertFalse(AudioVisualizerEngine.isFftSignalAudible(maxBinEnergy = 0.05f, activeBinCount = 1))
        assertFalse(AudioVisualizerEngine.isFftSignalAudible(maxBinEnergy = 0.11f, activeBinCount = 1))
        // Broadband or clear tonal signal passes cleanly
        assertTrue(AudioVisualizerEngine.isFftSignalAudible(maxBinEnergy = 0.10f, activeBinCount = 3))
        assertTrue(AudioVisualizerEngine.isFftSignalAudible(maxBinEnergy = 0.24f, activeBinCount = 1))
    }
}
