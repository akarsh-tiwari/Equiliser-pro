package com.equiliser.dsp.audio.mic

import com.equiliser.dsp.audio.OutputRoutePresetResolver
import com.equiliser.dsp.data.EquiliserRepository
import com.equiliser.dsp.data.InMemoryEquiliserConfigStorage
import com.equiliser.dsp.data.StoredConfigSnapshot
import com.equiliser.dsp.model.AppOperatingMode
import com.equiliser.dsp.model.ConnectedAudioOutput
import com.equiliser.dsp.model.DivineBedPreset
import com.equiliser.dsp.model.DivineBedScale
import com.equiliser.dsp.model.DspConstants
import com.equiliser.dsp.model.LiveMicConfig
import com.equiliser.dsp.model.LiveMicPresetId
import com.equiliser.dsp.model.LiveMicReverbRoom
import com.equiliser.dsp.model.LiveMicVolumeButtonMode
import com.equiliser.dsp.model.OutputDeviceProfile
import com.equiliser.dsp.model.StudioRecorderFormat
import com.equiliser.dsp.model.StudioRecorderRetention
import com.equiliser.dsp.model.StudioRecorderSource
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.sin
import kotlin.math.sqrt

class LiveMicPhase1Test {

    @Test
    fun allEightBuiltInPresets_produceDistinctSanitizedConfigs() {
        assertEquals(8, LiveMicPresetId.entries.size)
        val ids = LiveMicPresetId.entries.map { it.id }.toSet()
        assertEquals(8, ids.size)

        for (preset in LiveMicPresetId.entries) {
            val cfg = preset.toLiveMicConfig()
            assertEquals(preset.id, cfg.activePresetId)
            assertEquals(5, cfg.vocalBands.size)
            assertTrue(cfg.masterGainDb in -12f..18f)
            assertTrue(cfg.lowCutHpfHz in 40f..160f)
        }

        val karaoke = LiveMicPresetId.KARAOKE_CONCERT_HALL.toLiveMicConfig()
        assertTrue(karaoke.mixWithBackgroundMusic)
        assertEquals(LiveMicReverbRoom.CONCERT_HALL, karaoke.reverbRoom)

        val announce = LiveMicPresetId.CLEAR_ANNOUNCEMENT_PA.toLiveMicConfig()
        assertEquals(105f, announce.lowCutHpfHz, 0.01f)
        assertTrue(announce.antiHowlFreqShiftEnabled)
        assertFalse(announce.echoEnabled)

        val party = LiveMicPresetId.DJ_PARTY_MEGAPHONE.toLiveMicConfig()
        assertEquals(9.0f, party.masterGainDb, 0.01f)
        assertTrue(party.echoEnabled)

        val dry = LiveMicPresetId.STUDIO_DRY_REFERENCE.toLiveMicConfig()
        assertEquals(LiveMicReverbRoom.OFF, dry.reverbRoom)
        assertFalse(dry.echoEnabled)
    }

    @Test
    fun legacyGsonHydration_handlesMissingFieldsAndResetsModeToMusicEqOnColdBoot() = runBlocking {
        // Legacy JSON missing appOperatingMode and liveMicConfig (Gson Unsafe null injection path)
        val legacyJson = """{"dspEnabled":true,"activePresetId":"harman_over_ear_2018","schemaVersion":9}"""
        val storage = InMemoryEquiliserConfigStorage(
            StoredConfigSnapshot(encryptedV5 = "enc:$legacyJson")
        )
        val repo = EquiliserRepository(
            storage = storage,
            encryptFn = { "enc:$it" },
            decryptFn = { it?.removePrefix("enc:") },
            autoHydrate = false
        )
        val hydrated = repo.awaitLoadedConfig()
        assertEquals(AppOperatingMode.MUSIC_EQ, hydrated.appOperatingMode)
        assertEquals(LiveMicPresetId.STAGE_DYNAMIC_PA.id, hydrated.liveMicConfig.activePresetId)
        assertEquals(5, hydrated.liveMicConfig.vocalBands.size)

        // Switch to PRO_LIVE_MIC and customize liveMicConfig
        repo.setAppOperatingMode(AppOperatingMode.PRO_LIVE_MIC)
        repo.applyLiveMicPreset(LiveMicPresetId.DEEP_BASS_FM_RADIO)
        repo.updateLiveMicConfig { it.copy(masterGainDb = 7.5f, voiceBassBoostPercent = 88f) }
        repo.flushPendingWrites()

        assertEquals(AppOperatingMode.PRO_LIVE_MIC, repo.configFlow.value.appOperatingMode)
        assertEquals(7.5f, repo.configFlow.value.liveMicConfig.masterGainDb, 0.01f)

        // Cold restart must reset operating mode safely back to MUSIC_EQ while keeping tuned liveMicConfig
        val coldRepo = EquiliserRepository(
            storage = storage,
            encryptFn = { "enc:$it" },
            decryptFn = { it?.removePrefix("enc:") },
            autoHydrate = false
        )
        val afterRestart = coldRepo.awaitLoadedConfig()
        assertEquals(AppOperatingMode.MUSIC_EQ, afterRestart.appOperatingMode)
        assertEquals(LiveMicPresetId.DEEP_BASS_FM_RADIO.id, afterRestart.liveMicConfig.activePresetId)
        assertEquals(7.5f, afterRestart.liveMicConfig.masterGainDb, 0.01f)
        assertEquals(88f, afterRestart.liveMicConfig.voiceBassBoostPercent, 0.01f)
    }

    @Test
    fun dspProcessor_noiseGateSilencesIdleHiss_andLimiterPreventsClipping() {
        val sr = 48_000
        val processor = LiveMicDspProcessor(sampleRateHz = sr)
        processor.updateConfig(
            LiveMicPresetId.DJ_PARTY_MEGAPHONE.toLiveMicConfig().copy(
                masterGainDb = 18f,
                noiseGateEnabled = true,
                noiseGateThresholdDbfs = -40f,
                antiHowlFreqShiftEnabled = true
            )
        )
        processor.setOutputActive(true)

        val blockSize = 256
        val inMono = FloatArray(blockSize)
        val outStereo = FloatArray(blockSize * 2)

        // 1. Feed tiny idle hiss (-66 dBFS) -> noise gate must silence output
        for (b in 0 until 40) {
            for (i in 0 until blockSize) {
                inMono[i] = 0.0005f * sin(2.0 * PI * 440.0 * (b * blockSize + i) / sr).toFloat()
            }
            processor.processMonoToStereoBlock(inMono, outStereo, blockSize)
        }
        val idlePeak = outStereo.maxOf { abs(it) }
        assertTrue("Expected noise gate to silence -66 dBFS hiss (peak=$idlePeak)", idlePeak < 0.01f)

        // 2. Feed loud overdriven vocal + sub-bass signal -> limiter must clamp cleanly <= 0.98f with zero NaNs
        for (b in 0 until 40) {
            for (i in 0 until blockSize) {
                val t = (b * blockSize + i).toDouble() / sr
                inMono[i] = (0.75 * sin(2.0 * PI * 150.0 * t) + 0.35 * sin(2.0 * PI * 1200.0 * t)).toFloat()
            }
            processor.processMonoToStereoBlock(inMono, outStereo, blockSize)
            for (sample in outStereo) {
                assertTrue("Output sample must be finite", sample.isFinite())
                assertTrue("Output sample must stay within hard clamp [-0.98, 0.98] (got $sample)", abs(sample) <= 0.9801f)
            }
        }

        val viz = processor.buildVisualizerFrame(isOnAir = true)
        assertEquals(DspConstants.VISUALIZER_BIN_COUNT, viz.spectrum.size)
        assertEquals(DspConstants.VISUALIZER_WAVE_POINTS, viz.waveform.size)
        assertTrue("Expected active visualizer frame while singing", viz.isAudioActive)

        // 3. Click-free 25 ms fade-out reaches complete mute
        processor.setOutputActive(false)
        for (b in 0 until 12) {
            inMono.fill(0f)
            processor.processMonoToStereoBlock(inMono, outStereo, blockSize)
        }
        assertTrue("Expected processor to reach full silence after 25ms cosine mute ramp", processor.isOutputFullyMuted())
    }

    @Test
    fun dspProcessor_automaticFeedbackDestroyer_detectsAndNotchesHowlFrequency() {
        val sr = 48_000
        val processor = LiveMicDspProcessor(sampleRateHz = sr)
        processor.updateConfig(
            LiveMicPresetId.STAGE_DYNAMIC_PA.toLiveMicConfig().copy(
                feedbackDestroyerEnabled = true,
                feedbackSensitivityPercent = 90f,
                noiseGateEnabled = false,
                reverbRoom = LiveMicReverbRoom.OFF,
                reverbMixPercent = 0f,
                echoEnabled = false,
                masterGainDb = 0f,
                autoGainLevelerEnabled = false,
                compressorPunchPercent = 0f,
                voiceBassBoostPercent = 0f,
                subHarmonicVoiceBassPercent = 0f,
                vocalClarityPresencePercent = 0f,
                trebleAirPercent = 0f,
                concertAntiEchoEnabled = false,
                aiAdaptiveVocalEnabled = false,
                whisperSensitivePickupEnabled = false
            )
        )
        processor.setOutputActive(true)

        val blockSize = 256
        val inMono = FloatArray(blockSize)
        val outStereo = FloatArray(blockSize * 2)
        val howlHz = 2500.0

        var initialRms = 0f
        var postNotchRms = 0f

        for (b in 0 until 60) {
            for (i in 0 until blockSize) {
                val sampleIndex = b * blockSize + i
                inMono[i] = (0.35 * sin(2.0 * PI * howlHz * sampleIndex / sr)).toFloat()
            }
            processor.processMonoToStereoBlock(inMono, outStereo, blockSize)
            if (b == 8) {
                var sumSq = 0f
                for (i in 0 until blockSize) {
                    val v = outStereo[i * 2]
                    sumSq += v * v
                }
                initialRms = sqrt(sumSq / blockSize)
            }
            if (b == 59) {
                var sumSq = 0f
                for (i in 0 until blockSize) {
                    val v = outStereo[i * 2]
                    sumSq += v * v
                }
                postNotchRms = sqrt(sumSq / blockSize)
            }
        }

        val tel = processor.readTelemetrySnapshot()
        assertTrue(
            "Expected AFD to lock onto 2500 Hz feedback howl (notches=${tel.activeFeedbackNotchesHz})",
            tel.activeFeedbackNotchesHz.any { abs(it - 2500f) < 120f }
        )
        assertTrue(
            "Expected locked feedback notch to attenuate howling tone (before=$initialRms, after=$postNotchRms)",
            postNotchRms < initialRms * 0.60f
        )

        // Reset notches clears active list on next block
        processor.resetFeedbackNotches()
        inMono.fill(0f)
        processor.processMonoToStereoBlock(inMono, outStereo, blockSize)
        assertTrue(processor.readTelemetrySnapshot().activeFeedbackNotchesHz.isEmpty())
    }

    @Test
    fun liveMicEngine_safetyGuard_blocksBuiltInSpeakerUnlessOverridden() {
        val phoneSpeaker = ConnectedAudioOutput(
            profile = OutputDeviceProfile.SPEAKER,
            deviceName = "Built-in Stereo Speaker",
            rawDeviceType = OutputRoutePresetResolver.TYPE_BUILTIN_SPEAKER
        )
        val btSpeaker = ConnectedAudioOutput(
            profile = OutputDeviceProfile.BLUETOOTH,
            deviceName = "Bluetooth • JBL PartyBox",
            rawDeviceType = OutputRoutePresetResolver.TYPE_BLUETOOTH_A2DP
        )

        assertTrue(LiveMicEngine.isBuiltInPhoneSpeaker(phoneSpeaker))
        assertFalse(LiveMicEngine.isBuiltInPhoneSpeaker(btSpeaker))

        val defaultCfg = LiveMicConfig()
        val (blockedStatus, _) = LiveMicEngine.evaluateSafetyStatus(phoneSpeaker, defaultCfg, hasRecordPermission = true)
        assertEquals(LiveMicSafetyStatus.BLOCKED_BUILTIN_SPEAKER_FEEDBACK_GUARD, blockedStatus)

        val overrideCfg = defaultCfg.copy(allowPhoneSpeakerOverride = true)
        val (overrideStatus, _) = LiveMicEngine.evaluateSafetyStatus(phoneSpeaker, overrideCfg, hasRecordPermission = true)
        assertEquals(LiveMicSafetyStatus.PHONE_SPEAKER_OVERRIDE_ACTIVE, overrideStatus)

        val (readyStatus, _) = LiveMicEngine.evaluateSafetyStatus(btSpeaker, defaultCfg, hasRecordPermission = true)
        assertEquals(LiveMicSafetyStatus.READY_EXTERNAL_SPEAKER, readyStatus)

        val (permStatus, _) = LiveMicEngine.evaluateSafetyStatus(btSpeaker, defaultCfg, hasRecordPermission = false)
        assertEquals(LiveMicSafetyStatus.MISSING_RECORD_AUDIO_PERMISSION, permStatus)
    }

    @Test
    fun liveMicEngine_blocksCallOnlyBluetoothSco_andAllowsExternalMediaSinks() {
        val defaultCfg = LiveMicConfig()

        // Call-only Bluetooth SCO must be blocked so Android never leaks media audio into phone speaker
        val btSco = ConnectedAudioOutput(
            profile = OutputDeviceProfile.BLUETOOTH,
            deviceName = "Bluetooth (Call Audio Only)",
            rawDeviceType = OutputRoutePresetResolver.TYPE_BLUETOOTH_SCO
        )
        assertFalse(OutputRoutePresetResolver.isBluetoothMediaOutputType(OutputRoutePresetResolver.TYPE_BLUETOOTH_SCO))
        assertFalse(OutputRoutePresetResolver.isExternalMediaOutputType(OutputRoutePresetResolver.TYPE_BLUETOOTH_SCO))
        val (scoStatus, _) = LiveMicEngine.evaluateSafetyStatus(btSco, defaultCfg, hasRecordPermission = true)
        assertEquals(LiveMicSafetyStatus.BLOCKED_BT_CALL_ONLY_NO_MEDIA, scoStatus)

        // Internal earpiece and safe speaker are also treated as internal phone sinks
        val earpiece = ConnectedAudioOutput(
            profile = OutputDeviceProfile.SPEAKER,
            deviceName = "Earpiece",
            rawDeviceType = OutputRoutePresetResolver.TYPE_BUILTIN_EARPIECE
        )
        assertTrue(LiveMicEngine.isBuiltInPhoneSpeaker(earpiece))
        val (earpieceStatus, _) = LiveMicEngine.evaluateSafetyStatus(earpiece, defaultCfg, hasRecordPermission = true)
        assertEquals(LiveMicSafetyStatus.BLOCKED_BUILTIN_SPEAKER_FEEDBACK_GUARD, earpieceStatus)

        // External media sinks must all resolve to READY_EXTERNAL_SPEAKER
        val externalMediaTypes = listOf(
            OutputRoutePresetResolver.TYPE_BLUETOOTH_A2DP to OutputDeviceProfile.BLUETOOTH,
            OutputRoutePresetResolver.TYPE_BLE_SPEAKER to OutputDeviceProfile.BLUETOOTH,
            OutputRoutePresetResolver.TYPE_LINE_ANALOG to OutputDeviceProfile.WIRED_HEADPHONES,
            OutputRoutePresetResolver.TYPE_WIRED_HEADPHONES to OutputDeviceProfile.WIRED_HEADPHONES,
            OutputRoutePresetResolver.TYPE_USB_DEVICE to OutputDeviceProfile.WIRED_HEADPHONES,
            OutputRoutePresetResolver.TYPE_HDMI_ARC to OutputDeviceProfile.SPEAKER
        )
        for ((deviceType, profile) in externalMediaTypes) {
            assertTrue("Expected deviceType=$deviceType to be external media", OutputRoutePresetResolver.isExternalMediaOutputType(deviceType))
            val out = ConnectedAudioOutput(
                profile = profile,
                deviceName = "External Sink $deviceType",
                rawDeviceType = deviceType
            )
            val (status, _) = LiveMicEngine.evaluateSafetyStatus(out, defaultCfg, hasRecordPermission = true)
            assertEquals("Expected READY_EXTERNAL_SPEAKER for type=$deviceType", LiveMicSafetyStatus.READY_EXTERNAL_SPEAKER, status)
        }
    }

    @Test
    fun stageDynamicPaDefault_isDryZeroEchoWithTightWooferBassAndMudCut() {
        val pa = LiveMicPresetId.STAGE_DYNAMIC_PA.toLiveMicConfig()
        assertEquals(LiveMicReverbRoom.OFF, pa.reverbRoom)
        assertEquals(0f, pa.reverbMixPercent, 0.01f)
        assertFalse(pa.echoEnabled)
        assertEquals(0f, pa.echoMixPercent, 0.01f)
        assertEquals(0f, pa.stereoWidenerPercent, 0.01f)
        assertFalse(pa.autoGainLevelerEnabled)
        assertTrue(pa.antiHowlFreqShiftEnabled)
        assertTrue("Expected woofer bass >= 55% (got ${pa.voiceBassBoostPercent})", pa.voiceBassBoostPercent >= 55f)
        assertTrue("Expected sub-harmonic bass >= 40% (got ${pa.subHarmonicVoiceBassPercent})", pa.subHarmonicVoiceBassPercent >= 40f)
        val mudBand230 = pa.vocalBands.first { abs(it.frequencyHz - 230f) < 5f }
        assertTrue("Expected 230 Hz anti-mud cut < -2.5 dB (got ${mudBand230.gainDb})", mudBand230.gainDb < -2.5f)
    }

    @Test
    fun schemaV9ToV10Migration_upgradesLegacyStagePaAndResetsPhoneOverrideOnColdBoot() = runBlocking {
        val legacyV9Json = """{
            "dspEnabled": true,
            "activePresetId": "harman_over_ear_2018",
            "schemaVersion": 9,
            "appOperatingMode": "PRO_LIVE_MIC",
            "liveMicConfig": {
                "activePresetId": "stage_dynamic_pa",
                "reverbRoom": "STUDIO_BOOTH",
                "reverbMixPercent": 18.0,
                "noiseGateThresholdDbfs": -46.0,
                "voiceBassBoostPercent": 45.0,
                "subHarmonicVoiceBassPercent": 30.0,
                "autoGainLevelerEnabled": true,
                "antiHowlFreqShiftEnabled": false,
                "allowPhoneSpeakerOverride": true
            }
        }"""
        val storage = InMemoryEquiliserConfigStorage(
            StoredConfigSnapshot(encryptedV5 = "enc:$legacyV9Json")
        )
        val repo = EquiliserRepository(
            storage = storage,
            encryptFn = { "enc:$it" },
            decryptFn = { it?.removePrefix("enc:") },
            autoHydrate = false
        )
        val migrated = repo.awaitLoadedConfig()
        assertEquals(10, migrated.schemaVersion)
        assertEquals(AppOperatingMode.MUSIC_EQ, migrated.appOperatingMode)
        assertFalse("Cold boot must always reset allowPhoneSpeakerOverride to false", migrated.liveMicConfig.allowPhoneSpeakerOverride)
        assertEquals(LiveMicReverbRoom.OFF, migrated.liveMicConfig.reverbRoom)
        assertEquals(0f, migrated.liveMicConfig.reverbMixPercent, 0.01f)
        assertEquals(-37f, migrated.liveMicConfig.noiseGateThresholdDbfs, 0.01f)
        assertTrue(migrated.liveMicConfig.voiceBassBoostPercent >= 55f)
        assertTrue(migrated.liveMicConfig.subHarmonicVoiceBassPercent >= 40f)
        assertTrue(migrated.liveMicConfig.antiHowlFreqShiftEnabled)
        assertFalse(migrated.liveMicConfig.autoGainLevelerEnabled)
    }

    @Test
    fun legacyConfigJsonWithoutPart2Fields_hydratesSafePart2DefaultsCleanly() = runBlocking {
        val legacyV10JsonWithoutPart2 = """{
            "dspEnabled": true,
            "activePresetId": "harman_over_ear_2018",
            "schemaVersion": 10,
            "appOperatingMode": "MUSIC_EQ",
            "liveMicConfig": {
                "activePresetId": "stage_dynamic_pa",
                "masterGainDb": 3.0,
                "noiseGateThresholdDbfs": -37.0
            }
        }"""
        val storage = InMemoryEquiliserConfigStorage(
            StoredConfigSnapshot(encryptedV5 = "enc:$legacyV10JsonWithoutPart2")
        )
        val repo = EquiliserRepository(
            storage = storage,
            encryptFn = { "enc:$it" },
            decryptFn = { it?.removePrefix("enc:") },
            autoHydrate = false
        )
        val loaded = repo.awaitLoadedConfig()
        val mic = loaded.liveMicConfig
        assertEquals(DivineBedPreset.SACRED_TANPURA, mic.divineBedPreset)
        assertEquals(DivineBedScale.C, mic.divineBedScale)
        assertEquals(22f, mic.divineBedVolumePercent, 0.01f)
        assertEquals(10f, mic.divineBedAutoDuckDepthDb, 0.01f)
        assertFalse(mic.divineBedEnabled)
        assertEquals(LiveMicVolumeButtonMode.UP_ON_DOWN_OFF, mic.volumeButtonMode)
        assertEquals(StudioRecorderFormat.AAC_M4A, mic.studioRecorderFormat)
        assertEquals(StudioRecorderSource.VOICE_ONLY, mic.studioRecorderSource)
        assertEquals(StudioRecorderRetention.KEEP_LAST_50, mic.studioRecorderRetention)
        assertTrue(mic.part2DefaultsApplied)
    }
}
