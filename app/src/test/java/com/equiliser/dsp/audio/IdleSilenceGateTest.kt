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
}
