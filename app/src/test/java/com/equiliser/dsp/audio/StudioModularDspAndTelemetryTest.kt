package com.equiliser.dsp.audio

import com.equiliser.dsp.audio.dsp.ai.AiRuntimeCoordinator
import com.equiliser.dsp.audio.dsp.dynamics.DynamicsStageProcessor
import com.equiliser.dsp.audio.dsp.eq.ConsoleSlot
import com.equiliser.dsp.audio.dsp.eq.ConsoleSnapshot
import com.equiliser.dsp.audio.dsp.eq.EqStageProcessor
import com.equiliser.dsp.audio.dsp.eq.StudioEqConsoleController
import com.equiliser.dsp.audio.dsp.spatial.SpatialStageProcessor
import com.equiliser.dsp.audio.dsp.telemetry.BroadcastTelemetryEngine
import com.equiliser.dsp.model.ActiveSessionInfo
import com.equiliser.dsp.model.ConnectedAudioOutput
import com.equiliser.dsp.model.OutputDeviceProfile
import com.equiliser.dsp.model.PersistedDspConfig
import com.equiliser.dsp.model.VisualizerFrame
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.math.PI
import kotlin.math.sin

class StudioModularDspAndTelemetryTest {

    @Test
    fun consoleController_undoRedo_bandLock_and_consoleSlotsCrossfade() {
        val controller = StudioEqConsoleController()
        val flat = PersistedDspConfig.defaultFlatBands()
        val boosted = flat.mapIndexed { idx, b -> if (idx == 0) b.copy(gainDb = 6.0f) else b }

        // Undo / Redo stack
        controller.recordBeforeEdit(flat, 0.0f)
        assertTrue(controller.state.value.canUndo)
        assertFalse(controller.state.value.canRedo)

        val undone = controller.undo(boosted, -2.0f)
        assertNotNull(undone)
        assertEquals(0.0f, undone!!.bands[0].gainDb, 0.01f)
        assertTrue(controller.state.value.canRedo)

        val redone = controller.redo(flat, 0.0f)
        assertNotNull(redone)
        assertEquals(6.0f, redone!!.bands[0].gainDb, 0.01f)
        assertEquals(-2.0f, redone.preampDb, 0.01f)

        // Per-Band Lock
        assertTrue(controller.toggleBandLock(3))
        assertTrue(controller.isBandLocked(3))
        assertFalse(controller.toggleBandLock(3))
        assertFalse(controller.isBandLocked(3))

        // Console A/B/C/D snapshots & 200ms-2000ms cosine crossfade
        controller.setCrossfadeDurationMs(1200L)
        assertEquals(1200L, controller.state.value.crossfadeDurationMs)
        controller.setCrossfadeDurationMs(50L)
        assertEquals(200L, controller.state.value.crossfadeDurationMs)
        controller.setCrossfadeDurationMs(5000L)
        assertEquals(2000L, controller.state.value.crossfadeDurationMs)

        val snapA = controller.saveToSlot(ConsoleSlot.A, flat, 0.0f, 0f, 0f)
        val snapB = controller.saveToSlot(ConsoleSlot.B, boosted, -3.0f, 40f, 20f)
        assertEquals(ConsoleSlot.B, controller.state.value.activeSlot)
        val recalledA = controller.selectSlot(ConsoleSlot.A)
        assertNotNull(recalledA)

        val mid = EqStageProcessor.interpolateSnapshots(snapA, snapB, 0.5f)
        assertEquals(3.0f, mid.bands[0].gainDb, 0.05f)
        assertEquals(-1.5f, mid.preampDb, 0.05f)
        assertEquals(20.0f, mid.bassBoostPercent, 0.1f)
    }

    @Test
    fun dynamicsAndSpatialProcessors_computeValidGainReductionAndOffsets() {
        val cfg = PersistedDspConfig(
            dspEnabled = true,
            limiterEnabled = true,
            mbcEnabled = true,
            volumeBoostDb = 6.0f,
            orbit3dEnabled = true,
            orbit3dDepthPercent = 80f,
            stereoBalance = 0f,
            binaural3dEnabled = true,
            bassBoostPercent = 50f
        )

        val grDb = DynamicsStageProcessor.computeGainReductionDb(
            inputPeakLinear = 0.95f,
            config = cfg,
            isCallVoice = false
        )
        assertTrue("Expected negative gain reduction under +6 dB boost, got $grDb", grDb < -1.0f)

        val offsets = SpatialStageProcessor.computeChannelSpatialOffsets(cfg, PI / 2.0, false)
        assertTrue(offsets.pan > 0.5f)
        assertTrue(offsets.leftGainDb < offsets.rightGainDb)

        val (virt, bass) = SpatialStageProcessor.computeVirtualizerAndBassStrength(cfg, false)
        assertTrue(virt > 0)
        assertTrue(bass > 0)
    }

    @Test
    fun broadcastTelemetryEngine_computesLufsTruePeakGrPhaseAndSignalChain() {
        val engine = BroadcastTelemetryEngine()
        val wave = FloatArray(64) { i -> (0.7f * sin(2.0 * PI * i / 16.0)).toFloat() }
        val frame = VisualizerFrame(
            waveform = wave,
            subBassLevel = 0.45f,
            vocalMidLevel = 0.52f,
            highShimmerLevel = 0.30f,
            overallRms = 0.42f,
            isAudioActive = true,
            phaseRad = 0.25f
        )
        val cfg = PersistedDspConfig(
            dspEnabled = true,
            limiterEnabled = true,
            volumeBoostDb = 4.0f,
            binaural3dEnabled = true
        )

        val meters = engine.computeBroadcastMeters(frame, cfg, isCallVoice = false)
        assertTrue(meters.isActive)
        assertTrue(meters.momentaryLufs in -60.0f..-3.0f)
        assertTrue(meters.shortTermLufs in -60.0f..-3.0f)
        assertTrue(meters.truePeakDbtp <= 1.2f)
        assertTrue(meters.gainReductionDb <= 0.0f)
        assertTrue(meters.dynamicRangeDb > 0.0f)
        assertTrue(meters.phaseCorrelation in -1.0f..1.0f)

        val output = ConnectedAudioOutput(
            profile = OutputDeviceProfile.BLUETOOTH,
            deviceName = "Sony WH-1000XM5",
            rawDeviceType = 8,
            rawProductName = "WH-1000XM5 LDAC"
        )
        val chain = engine.buildSignalChainTelemetry(
            config = cfg,
            output = output,
            sessions = listOf(ActiveSessionInfo(12, "com.aspiro.tidal", false)),
            perAppOverride = null,
            meters = meters
        )
        assertEquals("Tidal HiFi", chain.sourceAppName)
        assertTrue(chain.formatBadge.contains("96 kHz"))
        assertTrue(chain.outputCodecLabel.contains("LDAC"))
        assertTrue(chain.isBitPerfectLossless)
    }

    @Test
    fun aiRuntimeCoordinator_synthesizesSoundPromptAndTargetCurveMorph() {
        val prompt = AiRuntimeCoordinator.synthesizePromptEqCurve("Warm Bollywood vocals with deep 808 bass")
        assertEquals(10, prompt.gainsDb.size)
        assertTrue(prompt.gainsDb[0] > 2.0f)
        assertTrue(prompt.gainsDb[6] > 2.0f)
        assertTrue(prompt.summary.contains("Deep Sub-Bass"))
        assertTrue(prompt.summary.contains("Forward Vocals"))

        val (flatGains, _) = AiRuntimeCoordinator.targetCurveMorphGains(0.0f)
        val (clubGains, _) = AiRuntimeCoordinator.targetCurveMorphGains(1.0f)
        assertEquals(0.0f, flatGains[0], 0.01f)
        assertTrue(clubGains[0] > 5.0f)
    }
}
