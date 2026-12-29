package com.equiliser.dsp.data

import com.equiliser.dsp.audio.SmartAutoPresetClassifier
import com.equiliser.dsp.model.AiControlMode
import com.equiliser.dsp.model.AppBackgroundTheme
import com.equiliser.dsp.model.EdgeColorTheme
import com.equiliser.dsp.model.EdgeTriggerMode
import com.equiliser.dsp.model.EngineRuntimeState
import com.equiliser.dsp.model.VisualizerFrame
import com.equiliser.dsp.model.VisualizerStyle
import com.equiliser.dsp.preset.BuiltInPresets
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.math.sin

class EquiliserRepositoryPersistenceTest {

    @Test
    fun powerOffColdRestartPowerOnPreservesAllUserSettings() = runBlocking {
        val storage = InMemoryEquiliserConfigStorage()
        val firstSession = EquiliserRepository(
            storage = storage,
            encryptFn = { "enc:$it" },
            decryptFn = { it?.removePrefix("enc:") },
            autoHydrate = false
        )
        firstSession.awaitLoadedConfig()

        val basePreset = requireNotNull(BuiltInPresets.findById("bollywood_hindi_vocals"))
        val customGains = listOf(4.5f, 3.0f, 1.5f, -1.0f, 0.5f, 2.5f, 3.5f, 2.0f, 1.0f, 4.0f)
        val customBands = basePreset.bands.mapIndexed { idx, band ->
            band.copy(gainDb = customGains[idx])
        }

        // Configure custom EQ, Preset, Edge Glow, Visualizer, Theme, and AI Adaptive
        firstSession.applyPreset(basePreset.id, currentOutput = null)
        firstSession.updateConfig { cfg ->
            cfg.copy(
                bands = customBands,
                isModifiedFromPreset = true,
                preampDb = -2.0f,
                bassBoostPercent = 42f,
                visualizerEnabled = true,
                visualizerStyle = VisualizerStyle.MIRROR_SYMMETRICAL,
                edgeLightingEnabled = true,
                edgeTriggerMode = EdgeTriggerMode.BASS_ONLY,
                edgeColorTheme = EdgeColorTheme.STUDIO_PULSE,
                edgeThicknessDp = 4.2f,
                edgeGlowBlurDp = 18.0f,
                edgeOpacity = 0.92f,
                backgroundTheme = AppBackgroundTheme.AMOLED_PITCH_BLACK
            )
        }

        // Power OFF — must ONLY flip dspEnabled without resetting any other choice
        firstSession.updateConfig { it.copy(dspEnabled = false) }
        firstSession.flushPendingWrites()

        // Simulate cold restart with a brand new repository instance over the same storage
        val coldRestartRepo = EquiliserRepository(
            storage = storage,
            encryptFn = { "enc:$it" },
            decryptFn = { it?.removePrefix("enc:") },
            autoHydrate = false
        )
        val afterRestart = coldRestartRepo.awaitLoadedConfig()
        assertFalse(afterRestart.dspEnabled)
        assertEquals(basePreset.id, afterRestart.activePresetId)
        assertTrue(afterRestart.isModifiedFromPreset)
        assertEquals(customGains, afterRestart.bands.map { it.gainDb })
        assertEquals(-2.0f, afterRestart.preampDb, 0.001f)
        assertEquals(42f, afterRestart.bassBoostPercent, 0.001f)
        assertEquals(VisualizerStyle.MIRROR_SYMMETRICAL, afterRestart.visualizerStyle)
        assertTrue(afterRestart.edgeLightingEnabled)
        assertEquals(EdgeTriggerMode.BASS_ONLY, afterRestart.edgeTriggerMode)
        assertEquals(EdgeColorTheme.STUDIO_PULSE, afterRestart.edgeColorTheme)
        assertEquals(4.2f, afterRestart.edgeThicknessDp, 0.001f)
        assertEquals(18.0f, afterRestart.edgeGlowBlurDp, 0.001f)
        assertEquals(0.92f, afterRestart.edgeOpacity, 0.001f)
        assertEquals(AppBackgroundTheme.AMOLED_PITCH_BLACK, afterRestart.backgroundTheme)

        // Power ON — verify every setting stays intact
        val afterPowerOn = coldRestartRepo.updateConfig { it.copy(dspEnabled = true) }
        assertTrue(afterPowerOn.dspEnabled)
        assertEquals(customGains, afterPowerOn.bands.map { it.gainDb })
        assertEquals(EdgeColorTheme.STUDIO_PULSE, afterPowerOn.edgeColorTheme)
        assertEquals(AppBackgroundTheme.AMOLED_PITCH_BLACK, afterPowerOn.backgroundTheme)
    }

    @Test
    fun noPlaintextShadowBackupWrittenAndDecryptFailureFailsClosed() = runBlocking {
        val storage = InMemoryEquiliserConfigStorage()
        val writer = EquiliserRepository(
            storage = storage,
            encryptFn = { "enc:$it" },
            decryptFn = { it?.removePrefix("enc:") },
            autoHydrate = false
        )
        writer.awaitLoadedConfig()
        writer.updateConfig { cfg ->
            cfg.copy(
                activePresetId = "electronic_bass_boost",
                edgeColorTheme = EdgeColorTheme.OBSIDIAN_HALO,
                backgroundTheme = AppBackgroundTheme.STUDIO_OBSIDIAN
            )
        }
        writer.flushPendingWrites()
        assertEquals(null, storage.snapshot.shadowBackupJson)

        // Simulate keystore rotation where encryptedV5 cannot be decrypted even if a legacy shadow blob exists
        storage.snapshot = storage.snapshot.copy(shadowBackupJson = """{"activePresetId":"electronic_bass_boost"}""")
        val rotatedReader = EquiliserRepository(
            storage = storage,
            encryptFn = { "new:$it" },
            decryptFn = { null },
            autoHydrate = false
        )
        val restored = rotatedReader.awaitLoadedConfig()
        assertEquals("harman_over_ear_2018", restored.activePresetId)
    }

    @Test
    fun earlyPowerToggleBeforeHydrationNeverClobbersPersistedConfig() = runBlocking {
        val storage = InMemoryEquiliserConfigStorage()
        val seed = EquiliserRepository(
            storage = storage,
            encryptFn = { it },
            decryptFn = { it },
            autoHydrate = false
        )
        seed.awaitLoadedConfig()
        seed.updateConfig { cfg ->
            cfg.copy(
                activePresetId = "speaker_home_theater",
                bassBoostPercent = 66f,
                edgeLightingEnabled = true
            )
        }

        // Fresh instance whose hydrate has NOT yet been awaited when power toggle fires
        val fresh = EquiliserRepository(
            storage = storage,
            encryptFn = { it },
            decryptFn = { it },
            autoHydrate = false
        )
        val toggled = fresh.updateConfig { it.copy(dspEnabled = false) }
        assertFalse(toggled.dspEnabled)
        assertEquals("speaker_home_theater", toggled.activePresetId)
        assertEquals(66f, toggled.bassBoostPercent, 0.001f)
        assertTrue(toggled.edgeLightingEnabled)
    }

    @Test
    fun aiAdaptiveModeSynchronizesControlModeAndClearsOnManualPreset() = runBlocking {
        val storage = InMemoryEquiliserConfigStorage()
        val repo = EquiliserRepository(
            storage = storage,
            encryptFn = { it },
            decryptFn = { it },
            autoHydrate = false
        )
        repo.awaitLoadedConfig()

        repo.setAiAdaptiveMode(true)
        var current = repo.configFlow.value
        assertTrue(current.aiAdaptivePresetMode)
        assertFalse(current.autoGenrePresetMode)
        assertEquals(AiControlMode.AUTONOMOUS_AI_AUTOPILOT, current.aiControlMode)
        assertFalse(current.isModifiedFromPreset)

        repo.applyPreset("harman_over_ear_2018", currentOutput = null)
        current = repo.configFlow.value
        assertFalse(current.aiAdaptivePresetMode)
        assertEquals(AiControlMode.MANUAL_CUSTOM, current.aiControlMode)
    }

    @Test
    fun engineRuntimeStateBadgeLabelsMatchContract() {
        assertEquals("STANDBY", EngineRuntimeState.STANDBY.badgeLabel)
        assertEquals("RECOVERING", EngineRuntimeState.RECOVERING.badgeLabel)
        assertEquals("ACTIVE", EngineRuntimeState.ACTIVE.badgeLabel)
        assertEquals("STANDBY", EngineRuntimeState.BYPASSED.badgeLabel)
    }

    @Test
    fun simpleModeTogglePersistsAcrossColdRestart() = runBlocking {
        val storage = InMemoryEquiliserConfigStorage()
        val firstSession = EquiliserRepository(
            storage = storage,
            encryptFn = { "enc:$it" },
            decryptFn = { it?.removePrefix("enc:") },
            autoHydrate = false
        )
        val initial = firstSession.awaitLoadedConfig()
        assertTrue(initial.isSimpleMode)
        assertFalse(initial.visualizerSyntheticFallback)

        firstSession.setSimpleMode(false)
        firstSession.flushPendingWrites()

        val restarted = EquiliserRepository(
            storage = storage,
            encryptFn = { "enc:$it" },
            decryptFn = { it?.removePrefix("enc:") },
            autoHydrate = false
        )
        val restored = restarted.awaitLoadedConfig()
        assertFalse(restored.isSimpleMode)
        assertFalse(restored.visualizerSyntheticFallback)
    }

    @Test
    fun smartAutoClassifierIncludesConfidencePercentAndResponsiveMirrorLabel() {
        val classifier = SmartAutoPresetClassifier(evalIntervalMs = 0L)
        val bands = requireNotNull(BuiltInPresets.findById("harman_over_ear_2018")).bands
        val heavyBassFrame = VisualizerFrame(
            spectrum = FloatArray(32) { i -> if (i <= 5) 0.92f else if (i in 10..18) 0.25f else 0.18f },
            waveform = FloatArray(64) { i -> (sin(i * 0.22) * 0.72).toFloat() },
            subBassLevel = 0.92f,
            vocalMidLevel = 0.25f,
            highShimmerLevel = 0.18f,
            overallRms = 0.42f,
            isAudioActive = true,
            isUsingFallbackSynthesis = false
        )

        var lastDecision = classifier.evaluateDetailed(
            frame = heavyBassFrame,
            currentPresetId = "podcast_clear_speech",
            activeBands = bands,
            bassBoostPercent = 0f,
            dspEnabled = true,
            nowMs = 1_000L
        )
        assertNotNull(lastDecision)
        assertTrue(
            "Expected confidence percentage in modeLabel: ${lastDecision?.modeLabel}",
            lastDecision?.modeLabel?.contains("%") == true
        )

        var switched = false
        for (step in 1..6) {
            val d = classifier.evaluateDetailed(
                frame = heavyBassFrame,
                currentPresetId = "podcast_clear_speech",
                activeBands = bands,
                bassBoostPercent = 0f,
                dspEnabled = true,
                nowMs = 1_000L + step * 400L
            )
            if (d != null) {
                lastDecision = d
                if (d.shouldSwitchDominant) {
                    switched = true
                    break
                }
            }
        }
        assertTrue("Expected classifier to switch within responsive debounce window", switched)
        assertEquals("Mirror Spectrum", VisualizerStyle.MIRROR_SYMMETRICAL.shortLabel)
    }
}
