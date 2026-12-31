package com.equiliser.dsp.audio

import com.equiliser.dsp.model.AiControlMode
import com.equiliser.dsp.model.DspConstants
import com.equiliser.dsp.model.EqBandConfig
import com.equiliser.dsp.model.LearnedEqTasteProfile
import com.equiliser.dsp.model.PersistedDspConfig
import com.equiliser.dsp.model.QuickTileTapMode
import com.equiliser.dsp.model.VisualizerFrame
import com.equiliser.dsp.preset.BuiltInPresets
import com.equiliser.dsp.tile.EquiliserTileService
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File
import java.nio.ByteBuffer
import java.nio.ByteOrder
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.sin

class AdaptiveEngineV200Test {

    @Test
    fun tfliteV200MultiHeadModelAssetExistsIsCompactAndValidTfl3() {
        assertEquals("equiliser_audio_ai_v200.tflite", LiteRtAudioClassifier.MODEL_ASSET_NAME)
        val candidates = listOf(
            File("src/main/assets/${LiteRtAudioClassifier.MODEL_ASSET_NAME}"),
            File("app/src/main/assets/${LiteRtAudioClassifier.MODEL_ASSET_NAME}")
        )
        val modelFile = candidates.firstOrNull { it.exists() }
        assertNotNull("Expected LiteRT v2.0 model asset to exist", modelFile)
        val bytes = modelFile!!.readBytes()
        assertTrue(
            "Model size ${bytes.size} should be between 1 MB and 3 MB",
            bytes.size in 1_000_000..3_000_000
        )
        val magic = String(bytes, 4, 4, Charsets.US_ASCII)
        assertEquals("TFL3", magic)

        val bb = ByteBuffer.wrap(bytes).order(ByteOrder.LITTLE_ENDIAN)
        val rootPos = bb.getInt(0)
        assertTrue("Root offset must be positive", rootPos > 0 && rootPos < bytes.size)
        val vtablePos = rootPos - bb.getInt(rootPos)
        val versionSlot = bb.getShort(vtablePos + 4).toInt() and 0xFFFF
        val modelVersion = bb.getInt(rootPos + versionSlot)
        assertEquals("Model schema version must be 3", 3, modelVersion)
    }

    @Test
    fun liteRtBackendProbeSelectsNpuGpuPlayServicesAndCpuCleanly() {
        assertEquals(
            LiteRtAcceleratorBackend.COMPILED_MODEL_NPU_QUALCOMM,
            LiteRtAudioClassifier.probePreferredBackend(
                socManufacturer = "QTI",
                hardware = "qcom",
                hasCompiledModelApi = true
            )
        )
        assertEquals(
            LiteRtAcceleratorBackend.COMPILED_MODEL_NPU_MEDIATEK,
            LiteRtAudioClassifier.probePreferredBackend(
                socManufacturer = "Mediatek",
                hardware = "mt6989",
                hasCompiledModelApi = true
            )
        )
        assertEquals(
            LiteRtAcceleratorBackend.COMPILED_MODEL_NPU_TENSOR,
            LiteRtAudioClassifier.probePreferredBackend(
                socManufacturer = "Google",
                hardware = "tensor",
                hasCompiledModelApi = true
            )
        )
        assertEquals(
            LiteRtAcceleratorBackend.COMPILED_MODEL_ML_DRIFT_GPU,
            LiteRtAudioClassifier.probePreferredBackend(
                socManufacturer = "Generic",
                hardware = "exynos",
                hasCompiledModelApi = true
            )
        )
        assertEquals(
            LiteRtAcceleratorBackend.PLAY_SERVICES_LITERT,
            LiteRtAudioClassifier.probePreferredBackend(
                hasCompiledModelApi = false,
                hasPlayServicesLiteRt = true
            )
        )
        assertEquals(
            LiteRtAcceleratorBackend.LITERT_XNNPACK_CPU,
            LiteRtAudioClassifier.probePreferredBackend(
                hasCompiledModelApi = false,
                hasPlayServicesLiteRt = false
            )
        )
    }

    @Test
    fun analyticalMultiHeadOutputsEightPropertiesAndContinuousDspDeltas() {
        val frame = VisualizerFrame(
            spectrum = FloatArray(32) { i ->
                when {
                    i <= 3 -> 0.85f
                    i in 10..17 -> 0.72f
                    i in 20..25 -> 0.78f
                    else -> 0.25f
                }
            },
            waveform = FloatArray(64) { i -> (sin(i * 0.5) * 0.65).toFloat() },
            subBassLevel = 0.84f,
            vocalMidLevel = 0.70f,
            highShimmerLevel = 0.45f,
            overallRms = 0.35f,
            isAudioActive = true,
            isUsingFallbackSynthesis = false
        )
        val (props, deltas) = LiteRtAudioClassifier.estimateAnalyticalMultiHead(frame)
        assertTrue(props.vocalDensity in 0f..1f)
        assertTrue(props.stringsGuitar in 0f..1f)
        assertTrue(props.tablaPercussion in 0f..1f)
        assertTrue(props.subBassEnergy >= 0.80f)
        assertTrue(props.sibilanceHarshness >= 0.70f)
        assertEquals(10, deltas.peqBandDeltasDb.size)
        assertTrue("High sibilance must apply negative attenuation at 8 kHz", deltas.peqBandDeltasDb[8] < 0f)
        assertTrue(deltas.peqBandDeltasDb.all { it.isFinite() && it in -4.5f..4.5f })
    }

    @Test
    fun zeroFeelAutoPilotMorpherStrictlyLimitsSlewRateForClicklessCalibration() {
        val morpher = ZeroFeelAutoPilotMorpher(maxSlewDbPerSec = 1.5f)
        val flat = BlendedAdaptiveCurve(
            dominantPresetId = "flat",
            bands = PersistedDspConfig.defaultFlatBands(),
            bassBoostPercent = 0f,
            virtualizerPercent = 0f,
            subBassPunchPercent = 0f,
            fidelityEnhancerPercent = 0f,
            headroomPreampCompensationDb = 0f,
            blendSummaryLabel = "Flat"
        )
        val jumpTarget = flat.copy(
            bands = PersistedDspConfig.defaultFlatBands().map { it.copy(gainDb = 8.0f) }
        )

        morpher.morphToward(flat, nowMs = 1_000L)
        // Advance 200 ms -> max allowed slew is 1.5 * 0.2 = 0.30 dB
        val step1 = morpher.morphToward(jumpTarget, nowMs = 1_200L)
        for (i in 0 until 10) {
            assertTrue(
                "Band $i slew exceeded 0.31 dB limit: ${step1.bands[i].gainDb}",
                abs(step1.bands[i].gainDb) <= 0.31f
            )
            assertTrue("Band $i should smoothly begin rising toward target", step1.bands[i].gainDb > 0f)
        }
    }

    @Test
    fun strictManualVsAiIsolationAndEditableProfileCodecsRoundTrip() {
        val tmpDir = java.nio.file.Files.createTempDirectory("equiliser_profiles_test").toFile()
        try {
            val store = AiProfileIsolationStore(tmpDir)

            val manualPreset = EqProPresetFile(
                id = "my_studio_master",
                name = "My Studio Master",
                bands = DspConstants.ISO_FREQUENCIES.mapIndexed { idx, hz ->
                    EqBandConfig(idx, hz, gainDb = if (idx == 0) 4.0f else 1.0f)
                },
                preampDb = -2.0f
            )
            val eqProJson = store.exportEqProJson(manualPreset)
            store.importEqProJson(eqProJson)

            val hearing = HearingProfile(
                leftEarThresholdDbHl = listOf(0f, 0f, 5f, 10f, 10f, 15f, 20f, 25f, 30f, 25f),
                rightEarThresholdDbHl = listOf(0f, 0f, 5f, 10f, 10f, 15f, 20f, 20f, 25f, 20f)
            )
            val hpJson = store.exportHearingProfileJson(hearing)
            val restoredHp = store.importHearingProfileJson(hpJson)
            assertEquals(30f, restoredHp.leftEarThresholdDbHl[8], 0.01f)

            val rules = AiRulesProfile(
                vocalPriority = 0.8f,
                tightBass = true,
                maxBassBoostDb = 3.0f,
                zeroHarshTreble = true,
                maxTrebleCeilingDb = 1.0f,
                allowOverrideLearning = true
            )
            val rulesJson = store.exportAiRulesJson(rules)
            val restoredRules = store.importAiRulesJson(rulesJson)
            assertTrue(restoredRules.zeroHarshTreble)

            val aggressiveAiCandidate = BlendedAdaptiveCurve(
                dominantPresetId = "ai_candidate",
                bands = DspConstants.ISO_FREQUENCIES.mapIndexed { idx, hz ->
                    EqBandConfig(idx, hz, gainDb = 6.5f)
                },
                bassBoostPercent = 50f,
                virtualizerPercent = 40f,
                subBassPunchPercent = 30f,
                fidelityEnhancerPercent = 25f,
                headroomPreampCompensationDb = -2.5f,
                blendSummaryLabel = "AI Candidate"
            )

            // 1. MANUAL_CUSTOM must ignore AI candidate completely and keep *.eqpro untouched
            store.setMode(AiControlMode.MANUAL_CUSTOM)
            val manualOut = store.resolveEffectiveCurve(aggressiveAiCandidate, manualPresetId = "my_studio_master")
            assertEquals(4.0f, manualOut.bands[0].gainDb, 0.01f)
            assertEquals(1.0f, manualOut.bands[8].gainDb, 0.01f)

            // 2. AUTONOMOUS_AI_AUTOPILOT uses AI candidate and never overwrites stored *.eqpro
            store.setMode(AiControlMode.AUTONOMOUS_AI_AUTOPILOT)
            val autoOut = store.resolveEffectiveCurve(aggressiveAiCandidate, manualPresetId = "my_studio_master")
            assertEquals(6.5f, autoOut.bands[0].gainDb, 0.01f)
            assertEquals(4.0f, store.getManualPreset("my_studio_master")!!.bands[0].gainDb, 0.01f)

            // 3. HYBRID_GUIDED_AI enforces tightBass + zeroHarshTreble ceilings and learns overrides
            store.setMode(AiControlMode.HYBRID_GUIDED_AI)
            val hybridOut = store.resolveEffectiveCurve(aggressiveAiCandidate, manualPresetId = "my_studio_master")
            assertTrue("Tight bass cap must hold", hybridOut.bands[0].gainDb <= 3.01f)
            assertTrue("Zero harsh treble ceiling must hold", hybridOut.bands[8].gainDb <= 1.01f)

            val learned = store.recordHybridManualOverride(
                aiSuggestedGainsDb = FloatArray(10) { 2.0f },
                userOverriddenGainsDb = FloatArray(10) { i -> if (i == 5) 4.0f else 2.0f }
            )
            assertTrue(learned)
            assertTrue(store.getHybridLearnedOverrides()[5] > 0.3f)
            assertTrue(File(tmpDir, AiProfileIsolationStore.HEARING_PROFILE_FILENAME).isFile)
            assertTrue(File(tmpDir, AiProfileIsolationStore.AI_RULES_FILENAME).isFile)
            assertTrue(File(tmpDir, "my_studio_master.eqpro").isFile)
        } finally {
            tmpDir.deleteRecursively()
        }
    }

    @Test
    fun studioAiModulesMultiInstrumentCallNsStemCinemaPromptRamNoiseAndTrackMemoryWork() {
        // 1. Multi-Instrument Anti-Masking
        val denseProps = MultiHeadAudioProperties(
            vocalDensity = 0.78f,
            stringsGuitar = 0.82f,
            tablaPercussion = 0.76f,
            subBassEnergy = 0.50f,
            roomAmbience = 0.65f,
            sibilanceHarshness = 0.70f,
            dynamicRange = 0.68f,
            studioBrightness = 0.60f
        )
        val clarity = MultiInstrumentAntiMaskingEngine().compute(denseProps)
        assertTrue(clarity.separatedInstruments.contains("Tabla"))
        assertTrue(clarity.separatedInstruments.contains("Violin"))
        assertTrue(clarity.separatedInstruments.contains("Bansuri"))
        assertTrue("250 Hz mud carve should be negative", clarity.antiMaskingBandDeltasDb[3] < 0f)
        assertTrue("8 kHz sibilance guard should attenuate", clarity.antiMaskingBandDeltasDb[8] < 0f)
        assertTrue(clarity.transientAttackPreserve > 0.4f)

        // 2. Call / VoIP RNNoise / DeepFilterNet Denoiser
        val denoiser = CallVoipNeuralDenoiser()
        val noisyFrame = FloatArray(22) { 0.02f }
        val cleanedOut = FloatArray(22)
        // Prime noise floor on stationary noise
        repeat(6) { denoiser.processErbFrame(noisyFrame, cleanedOut) }
        val voiceFrame = FloatArray(22) { i -> if (i in 4..14) 0.45f else 0.02f }
        val res = denoiser.processErbFrame(voiceFrame, cleanedOut)
        assertTrue("Speech should be detected", res.speechProbability > 0.4f)
        assertTrue("HD voice band gain should exceed low-band noise gain", res.bandGainsLinear[8] > res.bandGainsLinear[0])

        // 3. Stem-Aware EQ + Night / Cinema Mode
        val cinema = StemAwareEqAndCinemaEngine().compute(denseProps, StemEqMode.NIGHT_CINEMA)
        assertTrue("Night/Cinema must tame sub-bass", cinema.bandDeltasDb[0] < -3.0f)
        assertTrue("Night/Cinema must boost 2-4 kHz dialogue", cinema.bandDeltasDb[6] > 3.5f && cinema.bandDeltasDb[7] > 3.5f)
        assertTrue(cinema.actionBassCompressionRatio >= 3.0f)

        // 4. AI Sound Prompt ("Describe Your Sound")
        val promptCurve = AiSoundPromptSynthesizer.synthesize("warm bollywood vocals, tight tabla bass, zero harsh treble")
        assertTrue(promptCurve.matchedTags.contains("Clear Vocals"))
        assertTrue(promptCurve.matchedTags.contains("Zero Harsh Treble"))
        assertTrue(promptCurve.bands[6].gainDb > promptCurve.bands[8].gainDb)

        // 5. Adaptive Noise-Compensated EQ (Opt-In, RAM-Only)
        val noiseEq = AdaptiveNoiseCompensatedEq()
        val loudCabinBuf = FloatArray(512) { i -> (sin(i * 0.05) * 0.28).toFloat() }
        val optedOut = noiseEq.analyzeTransientMicBufferInRamOnly(loudCabinBuf)
        assertEquals(AmbientNoiseEnvironment.QUIET_ROOM, optedOut.environment)
        assertTrue(optedOut.compensationBandsDb.all { it == 0f })

        noiseEq.isOptInEnabled = true
        val optedIn = noiseEq.analyzeTransientMicBufferInRamOnly(loudCabinBuf)
        assertTrue(optedIn.processedStrictlyInRam)
        assertTrue(optedIn.environment != AmbientNoiseEnvironment.QUIET_ROOM)
        assertTrue(optedIn.compensationBandsDb[0] > 1.5f)

        // 6. Track-by-Track / Per-Album Smart Memory with 100 ms crossfade
        val memory = TrackAlbumSmartMemory(crossfadeDurationMs = 100L)
        val track = MediaTrackIdentity(title = "Kun Faya Kun", artist = "A. R. Rahman", album = "Rockstar")
        val targetBands = FloatArray(10) { i -> if (i == 6) 4.0f else 0f }
        memory.rememberTrack(track, targetBands, preampDb = -1.5f, nowMs = 1_000L)

        // Recall by album fallback for another track on the same album
        val albumFallback = requireNotNull(
            memory.recallForTrack(MediaTrackIdentity(title = "Nadaan Parindey", artist = "A. R. Rahman", album = "Rockstar"))
        )
        assertEquals(4.0f, albumFallback.bandsDb[6], 0.01f)

        memory.beginCrossfadeRecall(FloatArray(10), 0f, albumFallback, nowMs = 2_000L)
        val (midBands, _, doneMid) = memory.sampleCrossfade(nowMs = 2_050L)
        assertFalse(doneMid)
        assertEquals(2.0f, midBands[6], 0.1f)
        val (endBands, endPreamp, doneEnd) = memory.sampleCrossfade(nowMs = 2_100L)
        assertTrue(doneEnd)
        assertEquals(4.0f, endBands[6], 0.01f)
        assertEquals(-1.5f, endPreamp, 0.01f)
    }

    @Test
    fun featureExtractorDistinguishesBassFromSpeechAndExtractsBoundedFeatures() {
        val extractor = AudioFeatureExtractor()
        val vecBass = FloatArray(32)
        val vecSpeech = FloatArray(32)

        val bassSpec = FloatArray(32) { b -> if (b <= 7) 0.85f else 0.12f }
        val bassWave = FloatArray(64) { i -> (sin(i * 0.25) * 0.7f).toFloat() }
        val bassFrame = VisualizerFrame(
            spectrum = bassSpec,
            waveform = bassWave,
            subBassLevel = 0.82f,
            vocalMidLevel = 0.14f,
            highShimmerLevel = 0.08f,
            overallRms = 0.52f,
            isAudioActive = true,
            isUsingFallbackSynthesis = false
        )

        val speechSpec = FloatArray(32) { b -> if (b in 10..22) 0.78f else 0.10f }
        val speechWave = FloatArray(64) { i -> (sin(i * 1.4) * 0.35f).toFloat() }
        val speechFrame = VisualizerFrame(
            spectrum = speechSpec,
            waveform = speechWave,
            subBassLevel = 0.08f,
            vocalMidLevel = 0.74f,
            highShimmerLevel = 0.18f,
            overallRms = 0.28f,
            isAudioActive = true,
            isUsingFallbackSynthesis = false
        )

        val flatBands = PersistedDspConfig.defaultFlatBands()
        val bassSnap = requireNotNull(extractor.extract(bassFrame, flatBands, 0f, true, outVector32 = vecBass))
        extractor.reset()
        val speechSnap = requireNotNull(extractor.extract(speechFrame, flatBands, 0f, true, outVector32 = vecSpeech))

        assertTrue("Bass ratio should be higher for bass frame", bassSnap.bassToMidHighRatio > speechSnap.bassToMidHighRatio)
        assertTrue("Spectral centroid should be higher for speech frame", speechSnap.spectralCentroid > bassSnap.spectralCentroid)
        assertTrue("ZCR should be higher for speech waveform", speechSnap.zeroCrossingRate > bassSnap.zeroCrossingRate)
        assertTrue("All bass features must be finite and in [-1, 1]", vecBass.all { it.isFinite() && it in -1f..1f })
        assertTrue("All speech features must be finite and in [-1, 1]", vecSpeech.all { it.isFinite() && it in -1f..1f })
    }

    @Test
    fun smartAutoClassifierEnforcesHysteresisAndProducesNormalizedBlendWeights() {
        val classifier = SmartAutoPresetClassifier(evalIntervalMs = 0L)
        val flatBands = PersistedDspConfig.defaultFlatBands()
        val heavyBassFrame = VisualizerFrame(
            spectrum = FloatArray(32) { b -> if (b <= 7) 0.90f else 0.10f },
            waveform = FloatArray(64) { i -> (sin(2.0 * PI * i / 32.0) * 0.8f).toFloat() },
            subBassLevel = 0.88f,
            vocalMidLevel = 0.12f,
            highShimmerLevel = 0.06f,
            overallRms = 0.56f,
            isAudioActive = true,
            isUsingFallbackSynthesis = false
        )

        val first = requireNotNull(
            classifier.evaluateDetailed(heavyBassFrame, "bollywood_hindi_vocals", flatBands, 0f, true, nowMs = 1_000L)
        )
        assertFalse("Must not flicker on first single window", first.shouldSwitchDominant)
        val sumW = first.blendWeights.sumOf { it.weight.toDouble() }.toFloat()
        assertEquals("Blend weights must sum to 1.0", 1.0f, sumW, 0.01f)

        val quietFrame = VisualizerFrame(
            spectrum = FloatArray(32) { 0.01f },
            waveform = FloatArray(64) { 0f },
            overallRms = 0.01f,
            isAudioActive = true,
            isUsingFallbackSynthesis = false
        )
        assertEquals(
            null,
            classifier.evaluateDetailed(quietFrame, "bollywood_hindi_vocals", flatBands, 0f, true, nowMs = 2_000L)
        )

        classifier.evaluateDetailed(heavyBassFrame, "bollywood_hindi_vocals", flatBands, 0f, true, nowMs = 2_500L)
        classifier.evaluateDetailed(heavyBassFrame, "bollywood_hindi_vocals", flatBands, 0f, true, nowMs = 3_000L)
        val confirmed = requireNotNull(
            classifier.evaluateDetailed(heavyBassFrame, "bollywood_hindi_vocals", flatBands, 0f, true, nowMs = 6_200L)
        )
        assertTrue("Consistent candidate past stability window should switch", confirmed.shouldSwitchDominant)
    }

    @Test
    fun curveBlenderMorphsWeightedCurvesAndProtectsBassHeadroom() {
        val blender = AdaptiveCurveBlender()
        val bollywood = requireNotNull(BuiltInPresets.findById("bollywood_hindi_vocals"))
        val subBass = requireNotNull(BuiltInPresets.findById("sub_bass_cannon_808"))
        val weights = listOf(
            PresetBlendWeight(bollywood.id, 0.60f),
            PresetBlendWeight(subBass.id, 0.40f)
        )

        val blended = blender.blend(
            blendWeights = weights,
            allPresets = BuiltInPresets.ALL,
            personalizationBandOffsets = FloatArray(10) { if (it == 0) 4.0f else 0f },
            personalizationBassDelta = 25f
        )

        assertEquals(bollywood.id, blended.dominantPresetId)
        assertEquals(10, blended.bands.size)
        assertTrue("Headroom preamp compensation should be negative on bass-heavy blend", blended.headroomPreampCompensationDb < 0f)
        assertTrue("Soft-knee clamp must prevent extreme positive spikes", blended.bands.all { it.gainDb <= 11.0f && it.gainDb >= DspConstants.MIN_BAND_GAIN_DB })
        assertTrue("Blend summary should show percentage mix", blended.blendSummaryLabel.contains("60%") && blended.blendSummaryLabel.contains("40%"))
    }

    @Test
    fun personalizationEmaConvergesSmoothlyWithinBounds() {
        val delta = FloatArray(10) { idx -> if (idx == 0) 3.0f else 0f }
        var profile: LearnedEqTasteProfile? = null
        repeat(8) { step ->
            profile = AdaptivePersonalizationEngine.updateProfileEma(
                existing = profile,
                key = "BLUETOOTH",
                deltaBands10 = delta,
                deltaBass = 10f,
                deltaVirt = -5f,
                nowMs = 1_000L + step * 1_000L
            )
        }
        val finalProfile = requireNotNull(profile)
        assertEquals(8, finalProfile.sampleCount)
        assertTrue("EMA band 0 should converge near +3.0 dB", finalProfile.bandOffsetsDb[0] in 2.6f..3.1f)
        assertTrue("EMA bass delta should converge toward +10%", finalProfile.bassBoostDelta in 8.0f..10.5f)
        assertTrue("EMA virt delta should converge toward -5%", finalProfile.virtualizerDelta in -5.5f..-3.8f)
    }

    @Test
    fun quickTileSubtitleMatchesActiveModeAndManualFormat() {
        val aiCfg = PersistedDspConfig(
            dspEnabled = true,
            aiAdaptivePresetMode = true,
            autoGenrePresetMode = false
        )
        assertEquals(
            "AI Adaptive • Bollywood",
            EquiliserTileService.formatQuickTileSubtitle(aiCfg, "Bollywood", 1, 4, "Harman")
        )

        val smartCfg = PersistedDspConfig(
            dspEnabled = true,
            autoGenrePresetMode = true,
            aiAdaptivePresetMode = false
        )
        assertEquals(
            "Smart Auto • Sub-Bass",
            EquiliserTileService.formatQuickTileSubtitle(smartCfg, "Sub-Bass", 2, 4, "Harman")
        )

        val manualCfg = PersistedDspConfig(
            dspEnabled = true,
            autoGenrePresetMode = false,
            aiAdaptivePresetMode = false,
            quickTileTapMode = QuickTileTapMode.CYCLE_FAVORITES_AND_OFF
        )
        assertEquals(
            "Harman (1/4)",
            EquiliserTileService.formatQuickTileSubtitle(manualCfg, "Harman", 0, 4, "Harman")
        )

        val offCfg = manualCfg.copy(dspEnabled = false)
        assertEquals(
            "Off • Tap: Harman",
            EquiliserTileService.formatQuickTileSubtitle(offCfg, "Harman", 0, 4, "Harman")
        )
    }

    @Test
    fun aiAdaptiveClassifiesDistinctGenresWithoutGettingStuckOnHipHop() {
        val extractor = AudioFeatureExtractor()
        val hipHopBands = requireNotNull(BuiltInPresets.findById("hip_hop_808_boom")).bands
        val flatBands = PersistedDspConfig.defaultFlatBands()

        // Helper modeling realistic Android Visualizer log-dB bins with natural pink-noise rolloff
        fun buildGenreFrame(
            subGain: Float,
            midBassGain: Float,
            vocalGain: Float,
            presenceGain: Float,
            airGain: Float,
            waveFreq: Double,
            waveAmp: Float,
            sensitivity: Float = 1.0f
        ): VisualizerFrame {
            val spec = FloatArray(32) { b ->
                val bandGain = when {
                    b <= 5 -> subGain
                    b <= 10 -> midBassGain
                    b <= 19 -> vocalGain
                    b <= 25 -> presenceGain
                    else -> airGain
                }
                // Realistic mastered-music pink-noise rolloff (~1/f^0.55) + Visualizer tilt compensation
                val binHz = 24.0 * Math.pow(17500.0 / 24.0, b / 31.0)
                val pinkMag = 24.0 * Math.pow(420.0 / binHz, 0.55) * bandGain.toDouble()
                val tilt = 1.0 + (b / 32.0) * 0.85
                val dbScaled = ((20.0 * kotlin.math.log10(pinkMag * tilt + 1.0)) / 42.0).toFloat()
                (dbScaled * sensitivity).coerceIn(0f, 1f)
            }
            val wave = FloatArray(64) { i -> (sin(i * waveFreq) * waveAmp).toFloat().coerceIn(-1f, 1f) }
            val subLvl = (0..5).map { spec[it] }.average().toFloat()
            val vocLvl = (11..19).map { spec[it] }.average().toFloat()
            val airLvl = (26..31).map { spec[it] }.average().toFloat()
            return VisualizerFrame(
                spectrum = spec,
                waveform = wave,
                subBassLevel = subLvl,
                vocalMidLevel = vocLvl,
                highShimmerLevel = airLvl,
                overallRms = waveAmp * 0.7f,
                isAudioActive = true,
                isUsingFallbackSynthesis = false
            )
        }

        val genres = listOf(
            Triple(
                "bollywood_hindi_vocals",
                buildGenreFrame(0.60f, 0.90f, 1.45f, 0.92f, 0.65f, 0.65, 0.40f, sensitivity = 1.25f),
                flatBands
            ),
            Triple(
                "acoustic_ghazal_unplugged",
                buildGenreFrame(0.18f, 0.55f, 1.40f, 1.15f, 0.95f, 0.72, 0.34f, sensitivity = 1.25f),
                flatBands
            ),
            Triple(
                "podcast_clear_speech",
                buildGenreFrame(0.08f, 0.32f, 1.55f, 0.72f, 0.16f, 0.95, 0.28f, sensitivity = 1.25f),
                flatBands
            ),
            Triple(
                "rock_metal_clarity",
                buildGenreFrame(0.55f, 0.88f, 1.30f, 1.85f, 1.40f, 0.90, 0.58f, sensitivity = 1.25f),
                flatBands
            ),
            Triple(
                "punchy_club_edm",
                buildGenreFrame(1.55f, 0.80f, 0.50f, 1.00f, 2.20f, 0.75, 0.62f, sensitivity = 1.25f),
                flatBands
            ),
            Triple(
                "lofi_chill_fletcher",
                buildGenreFrame(0.85f, 1.45f, 0.72f, 0.25f, 0.08f, 0.35, 0.26f, sensitivity = 1.25f),
                flatBands
            ),
            Triple(
                "hip_hop_808_boom",
                buildGenreFrame(2.20f, 0.52f, 0.55f, 0.55f, 0.40f, 0.32, 0.52f, sensitivity = 1.05f),
                flatBands
            )
        )

        val probs = FloatArray(com.equiliser.dsp.model.AudioContentCategory.entries.size)
        val feat = FloatArray(32)
        for ((expectedPresetId, frame, bands) in genres) {
            extractor.reset()
            requireNotNull(
                extractor.extract(
                    frame = frame,
                    activeBands = bands,
                    bassBoostPercent = 0f,
                    dspEnabled = true,
                    visualizerSensitivity = 1.25f,
                    outVector32 = feat
                )
            )
            SmartAutoPresetClassifier.computeAcousticProbabilities(feat, probs)
            var bestIdx = 0
            for (i in 1 until probs.size) {
                if (probs[i] > probs[bestIdx]) bestIdx = i
            }
            val predictedId = com.equiliser.dsp.model.AudioContentCategory.fromIndex(bestIdx).defaultPresetId
            if (expectedPresetId != "hip_hop_808_boom") {
                assertFalse(
                    "Genre $expectedPresetId must NOT collapse to hip_hop_808_boom",
                    predictedId == "hip_hop_808_boom"
                )
            }
            assertEquals(
                "Genre spectrum should classify into $expectedPresetId",
                expectedPresetId,
                predictedId
            )
        }

        // Verify live song transition out of active Hip-Hop preset (including active Hip-Hop EQ de-biasing!)
        val classifier = SmartAutoPresetClassifier(evalIntervalMs = 0L)
        // Simulate Session 0 post-EQ capture while hip_hop_808_boom (+6 dB @ 31-62 Hz, +18% bass boost) is active
        // on a Bollywood track: sub-bass magnitude is ~2.2x (+6.8 dB) higher before EQ de-biasing.
        val postEqBollywood = buildGenreFrame(
            subGain = 0.60f * 2.25f,
            midBassGain = 0.90f * 1.45f,
            vocalGain = 1.45f,
            presenceGain = 0.92f,
            airGain = 0.65f,
            waveFreq = 0.65,
            waveAmp = 0.40f,
            sensitivity = 1.0f
        )

        classifier.evaluateDetailed(postEqBollywood, "hip_hop_808_boom", hipHopBands, 18f, true, nowMs = 1_000L, visualizerSensitivity = 1.0f)
        classifier.evaluateDetailed(postEqBollywood, "hip_hop_808_boom", hipHopBands, 18f, true, nowMs = 1_600L, visualizerSensitivity = 1.0f)
        val switched = requireNotNull(
            classifier.evaluateDetailed(postEqBollywood, "hip_hop_808_boom", hipHopBands, 18f, true, nowMs = 2_700L, visualizerSensitivity = 1.0f)
        )
        assertTrue("AI Adaptive should switch away from Hip-Hop when a Bollywood song plays", switched.shouldSwitchDominant)
        assertEquals("bollywood_hindi_vocals", switched.dominantPresetId)
    }

    @Test
    fun liteRtNeuralFusionOverridesBiasedHipHopLogitsWhenSpectrumContradicts() {
        // Biased neural output strongly favoring Hip-Hop (index 3)
        val biasedNeural = floatArrayOf(0.02f, 0.02f, 0.03f, 0.75f, 0.06f, 0.04f, 0.02f, 0.02f, 0.02f, 0.02f)
        // Calibrated acoustic feature vector matching Bollywood Hindi Vocals (sub < 0.62, bassRatio < 0.44)
        val bollywoodFeat = FloatArray(32) { 0f }
        for (i in 0..2) bollywoodFeat[i] = 0.52f
        for (i in 3..4) bollywoodFeat[i] = 0.60f
        for (i in 5..8) bollywoodFeat[i] = 0.74f
        for (i in 9..11) bollywoodFeat[i] = 0.56f
        for (i in 12..15) bollywoodFeat[i] = 0.30f
        bollywoodFeat[17] = 0.18f // mfcc1
        bollywoodFeat[18] = -0.10f // mfcc2
        bollywoodFeat[19] = -0.05f // mfcc3
        bollywoodFeat[24] = 0.44f // centroid
        bollywoodFeat[25] = 0.34f // bassRatio (< 0.44 -> contradicts Hip-Hop!)
        bollywoodFeat[26] = 0.20f // zcr
        bollywoodFeat[27] = 0.32f // zcrMod
        bollywoodFeat[28] = 0.48f // rms
        bollywoodFeat[29] = 0.46f // crest
        bollywoodFeat[30] = 0.34f // dynRange
        bollywoodFeat[31] = 0.42f // flux

        val acousticProbs = FloatArray(10)
        SmartAutoPresetClassifier.computeAcousticProbabilities(bollywoodFeat, acousticProbs)
        val fusedOut = FloatArray(10)
        LiteRtAudioClassifier.fuseNeuralAndAcousticProbs(
            neuralProbs10 = biasedNeural,
            acousticProbs10 = acousticProbs,
            meanFeatures32 = bollywoodFeat,
            outFused10 = fusedOut
        )

        var bestIdx = 0
        for (i in 1 until fusedOut.size) {
            if (fusedOut[i] > fusedOut[bestIdx]) bestIdx = i
        }
        assertEquals("Fused probabilities must sum to 1.0", 1.0f, fusedOut.sum(), 0.01f)
        assertEquals(
            "Spectral contradiction guard must select BOLLYWOOD_POP (4) over biased HIP_HOP (3)",
            com.equiliser.dsp.model.AudioContentCategory.BOLLYWOOD_POP.index,
            bestIdx
        )
    }

    @Test
    fun musicAiAdaptiveContinuousLearning_clampsTo3_5DbPersistsPerDeviceResetsAndStaysIsolatedFromManualAndAutoEq() {
        val tmpDir = java.nio.file.Files.createTempDirectory("music_ai_adaptive_test").toFile()
        try {
            val store = AiProfileIsolationStore(tmpDir)
            val manualPreset = EqProPresetFile(
                id = "manual_ref",
                name = "Manual Reference",
                bands = DspConstants.ISO_FREQUENCIES.mapIndexed { idx, hz ->
                    EqBandConfig(idx, hz, gainDb = if (idx == 2) 2.5f else 0f)
                }
            )
            store.saveManualPreset(manualPreset)

            // 1. Strict isolation: recording while AI Adaptive is OFF (Manual / AutoEQ mode) MUST be rejected
            store.setMode(AiControlMode.MANUAL_CUSTOM)
            val rejected = store.recordMusicDeviceGenreDelta(
                deviceSignature = "bt:sony_wh1000xm5",
                contentClass = "BOLLYWOOD_POP",
                rawBandDeltas10 = FloatArray(10) { 3.0f },
                aiAdaptiveActive = false
            )
            assertFalse("Manual/AutoEQ mode must never record into AI Adaptive learned matrix", rejected)

            // 2. Enable AI Adaptive and repeatedly push extreme +9 dB delta: must converge cleanly & clamp strictly to ±3.5 dB
            store.setMode(AiControlMode.AUTONOMOUS_AI_AUTOPILOT)
            repeat(20) { step ->
                val recorded = store.recordMusicDeviceGenreDelta(
                    deviceSignature = "bt:sony_wh1000xm5",
                    contentClass = "BOLLYWOOD_POP",
                    rawBandDeltas10 = FloatArray(10) { idx -> if (idx == 0) 9.0f else if (idx == 7) -9.0f else 0f },
                    bassDeltaPercent = 25f,
                    virtualizerDeltaPercent = -20f,
                    alpha = 0.20f,
                    aiAdaptiveActive = true,
                    nowMs = 1_000L + step * 500L
                )
                assertTrue(recorded)
            }
            store.recordDwellStability(
                deviceSignature = "bt:sony_wh1000xm5",
                contentClass = "BOLLYWOOD_POP",
                dwellDeltaSec = 45f,
                wasUserReverted = false,
                aiAdaptiveActive = true
            )

            // 3. Reload into a fresh store from disk and verify persistence + strict ±3.5 dB bounds
            val reloaded = AiProfileIsolationStore(tmpDir).also { it.loadFromDisk() }
            reloaded.setMode(AiControlMode.AUTONOMOUS_AI_AUTOPILOT)
            val outOffsets = FloatArray(10)
            reloaded.resolveLearnedDeviceGenreOffsets(
                deviceSignature = "bt:sony_wh1000xm5",
                contentClass = "BOLLYWOOD_POP",
                outBandOffsets10 = outOffsets,
                aiAdaptiveActive = true
            )
            assertTrue("Sub-bass learned delta must rise smoothly (> 2.5 dB)", outOffsets[0] > 2.5f)
            assertTrue(
                "All Music AI Adaptive learned deltas must stay strictly within ±3.5 dB",
                outOffsets.all { it in -AiProfileIsolationStore.MAX_MUSIC_LEARNED_DELTA_DB..AiProfileIsolationStore.MAX_MUSIC_LEARNED_DELTA_DB }
            )
            assertTrue("Device learning confidence must be > 0%", reloaded.getDeviceLearningConfidencePct("bt:sony_wh1000xm5") > 0)

            // 4. Switching back to Manual/AutoEQ must yield exact 0.0 dB learned deltas & preserve manual preset verbatim
            reloaded.setMode(AiControlMode.MANUAL_CUSTOM)
            reloaded.resolveLearnedDeviceGenreOffsets(
                deviceSignature = "bt:sony_wh1000xm5",
                contentClass = "BOLLYWOOD_POP",
                outBandOffsets10 = outOffsets,
                aiAdaptiveActive = false
            )
            assertTrue("Manual/AutoEQ mode must receive zero AI Adaptive deltas", outOffsets.all { it == 0f })
            assertEquals(2.5f, reloaded.getManualPreset("manual_ref")!!.bands[2].gainDb, 0.01f)

            // 5. Verify acoustic spectral self-optimization computes bounded harshness trim & quiet loudness lift
            val harshQuietFrame = VisualizerFrame(
                spectrum = FloatArray(32) { b -> if (b in 18..25) 0.90f else 0.15f },
                waveform = FloatArray(64) { 0.2f },
                overallRms = 0.25f,
                isAudioActive = true,
                isUsingFallbackSynthesis = false
            )
            val specDeltas = FloatArray(10)
            assertTrue(
                AdaptivePersonalizationEngine.computeAcousticSelfOptimizationDeltas(
                    frame = harshQuietFrame,
                    volumeRatio01 = 0.20f,
                    outBandDeltas10 = specDeltas
                )
            )
            assertTrue("Quiet listening must lift low-end gently", specDeltas[0] > 0.2f)
            assertTrue("Harsh 2.5-6 kHz peak must apply negative trim", specDeltas[7] < -0.3f)

            // 6. 1-tap reset clears learned Music AI memory completely without touching Manual Custom presets
            reloaded.resetLearnedMusicAi("bt:sony_wh1000xm5")
            assertEquals(0, reloaded.getDeviceLearningConfidencePct("bt:sony_wh1000xm5"))
            assertEquals(null, reloaded.getMusicLearnedProfile("bt:sony_wh1000xm5", "BOLLYWOOD_POP"))
            assertEquals(2.5f, reloaded.getManualPreset("manual_ref")!!.bands[2].gainDb, 0.01f)
        } finally {
            tmpDir.deleteRecursively()
        }
    }
}
