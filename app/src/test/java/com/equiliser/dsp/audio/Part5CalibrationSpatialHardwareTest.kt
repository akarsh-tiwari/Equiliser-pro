package com.equiliser.dsp.audio

import com.equiliser.dsp.audio.calibration.AudioDiagnosticEngine
import com.equiliser.dsp.audio.calibration.AudiogramCalibrationEngine
import com.equiliser.dsp.audio.calibration.BluetoothCodecKind
import com.equiliser.dsp.audio.calibration.EarSealQuality
import com.equiliser.dsp.audio.calibration.HardwareAudioLockController
import com.equiliser.dsp.audio.calibration.HeadTrackingSpatialController
import com.equiliser.dsp.audio.calibration.MicAcousticCalibrationEngine
import com.equiliser.dsp.audio.calibration.MicCalibrationMode
import com.equiliser.dsp.audio.calibration.NoiseColorVariant
import com.equiliser.dsp.audio.calibration.PhaseCheckVariant
import com.equiliser.dsp.audio.calibration.ReferenceTrackMatchEqEngine
import com.equiliser.dsp.audio.calibration.SampleRateLockMode
import com.equiliser.dsp.audio.calibration.TargetCurveAnchor
import com.equiliser.dsp.audio.calibration.TargetCurveMorphEngine
import com.equiliser.dsp.audio.calibration.TargetCurveMorphState
import com.equiliser.dsp.preset.AutoEqDatabase
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.sin
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test

class Part5CalibrationSpatialHardwareTest {

    @Test
    fun expandedAutoEqDatabaseHas500PlusModelsAndBluetoothAutoSuggest() {
        assertTrue("Expected >= 500 AutoEq models, got ${AutoEqDatabase.profiles.size}", AutoEqDatabase.profiles.size >= 500)
        val brands = AutoEqDatabase.profiles.map { it.brand.lowercase() }.toSet()
        for (requiredBrand in listOf("boat", "oneplus", "nothing", "realme", "sony", "moondrop", "kz", "sennheiser", "apple")) {
            assertTrue("Missing brand $requiredBrand in AutoEqDatabase", brands.any { it.contains(requiredBrand) })
        }

        val sonySuggest = AutoEqDatabase.suggestForDeviceName("WH-1000XM5")
        assertNotNull(sonySuggest)
        assertEquals("sony_wh1000xm5", sonySuggest?.id)

        val airpodsSuggest = AutoEqDatabase.suggestForDeviceName("Aarav's AirPods Pro 2")
        assertNotNull(airpodsSuggest)
        assertEquals("apple_airpods_pro_2", airpodsSuggest?.id)

        val boatSuggest = AutoEqDatabase.suggestForDeviceName("boAt Nirvana Ion")
        assertNotNull(boatSuggest)
        assertEquals("boat_nirvana_ion", boatSuggest?.id)

        val moondropSuggest = AutoEqDatabase.suggestForDeviceName("Moondrop Chu 2")
        assertNotNull(moondropSuggest)
        assertEquals("moondrop_chu_2", moondropSuggest?.id)
    }

    @Test
    fun targetCurveMorphingAndReferenceTrackMatchEqMaintainUnityGain() {
        val harman = TargetCurveMorphEngine.computeOffsets(
            TargetCurveMorphState(enabled = true, morphPosition = TargetCurveAnchor.HARMAN_2019.morphPosition)
        )
        val ief = TargetCurveMorphEngine.computeOffsets(
            TargetCurveMorphState(enabled = true, morphPosition = TargetCurveAnchor.IEF_NEUTRAL.morphPosition)
        )
        val df = TargetCurveMorphEngine.computeOffsets(
            TargetCurveMorphState(enabled = true, morphPosition = TargetCurveAnchor.DIFFUSE_FIELD.morphPosition)
        )
        val bk = TargetCurveMorphEngine.computeOffsets(
            TargetCurveMorphState(enabled = true, morphPosition = TargetCurveAnchor.BK_5128.morphPosition)
        )
        assertEquals(10, harman.isoOffsetsDb.size)
        assertTrue("IEF Neutral should reduce sub-bass relative to Harman", ief.isoOffsetsDb[0] < harman.isoOffsetsDb[0])
        assertTrue("Diffuse Field should brighten 4 kHz upper midrange", df.isoOffsetsDb[7] > ief.isoOffsetsDb[7])
        assertTrue("B&K 5128 should elevate 16 kHz air", bk.isoOffsetsDb[9] > harman.isoOffsetsDb[9])

        // Cross-platform golden vector check (identical on Android, macOS, Windows, Safari)
        val golden = TargetCurveMorphEngine.computeOffsets(
            TargetCurveMorphState(
                enabled = true,
                primaryAnchor = TargetCurveAnchor.HARMAN_2019,
                secondaryAnchor = TargetCurveAnchor.BK_5128,
                morphAmount = 0.5f,
                tiltDbPerOctave = 1.0f,
                bassShelfDb = 4.0f
            )
        )
        assertEquals(1.74f, golden.isoOffsetsDb[0], 0.02f)
        assertEquals(5.30f, golden.isoOffsetsDb[9], 0.02f)
        assertTrue("Unity preamp trim should guard positive boost headroom", golden.unityPreampTrimDb <= 0f)

        val dualIef = TargetCurveMorphEngine.computeOffsets(
            TargetCurveMorphState(
                enabled = true,
                primaryAnchor = TargetCurveAnchor.IEF_NEUTRAL,
                secondaryAnchor = TargetCurveAnchor.IEF_NEUTRAL,
                morphAmount = 0f
            )
        )
        for (i in 0 until 10) {
            assertEquals(ief.isoOffsetsDb[i], dualIef.isoOffsetsDb[i], 0.01f)
        }

        val tilted = TargetCurveMorphEngine.computeOffsets(
            TargetCurveMorphState(enabled = true, morphPosition = 0f, tiltDbPerOctave = 1.5f, bassShelfDb = 5.0f)
        )
        assertTrue("Bass shelf must boost 31 Hz", tilted.isoOffsetsDb[0] > 0f)
        assertTrue("Positive tilt must boost 16 kHz above 1 kHz", tilted.isoOffsetsDb[9] > tilted.isoOffsetsDb[5])
        assertTrue("Unity preamp trim should guard positive boost headroom", tilted.unityPreampTrimDb <= 0f)

        // 10-Second Reference Track Auto-Master Match EQ
        val matchEngine = ReferenceTrackMatchEqEngine()
        val bassHeavyTrack = doubleArrayOf(8.0, 6.0, 2.0, 1.0, 1.0, 1.0, 0.5, 0.4, 0.3, 0.2)
        repeat(100) { matchEngine.feedSyntheticBandEnergies(bassHeavyTrack) }
        val matchGains = matchEngine.computeMatchEqGainsDb()
        assertEquals(10, matchGains.size)
        val meanGain = matchGains.average()
        assertTrue("Match EQ must stay near zero-mean unity gain, got $meanGain", abs(meanGain) < 0.25)
        assertTrue("Bass-heavy reference capture should attenuate 31 Hz relative to highs", matchGains[0] < matchGains[8])
    }

    @Test
    fun audiogram60SecondPureToneIsolationAndPerEarPostEqCompensation() {
        val leftPcm = AudiogramCalibrationEngine.synthesizePureToneStereoPcm(
            freqHz = 1000.0,
            levelDbHl = 40f,
            isLeftChannel = true,
            durationMs = 200
        )
        var maxLeft = 0
        var maxRight = 0
        for (i in 0 until leftPcm.size / 2) {
            maxLeft = maxOf(maxLeft, abs(leftPcm[i * 2].toInt()))
            maxRight = maxOf(maxRight, abs(leftPcm[i * 2 + 1].toInt()))
        }
        assertTrue("Left-only audiogram tone must produce left audio", maxLeft > 100)
        assertEquals("Left-only audiogram tone must keep right channel silent", 0, maxRight)

        val profile = AudiogramCalibrationEngine.buildHearingProfileFrom6BandThresholds(
            leftThresholds6 = listOf(10f, 10f, 15f, 20f, 45f, 55f),
            rightThresholds6 = listOf(10f, 10f, 10f, 10f, 10f, 10f)
        )
        val (leftComp4k, rightComp4k) = AudiogramCalibrationEngine.evaluatePerEarCompensationAtHz(4000f, profile)
        assertTrue(
            "Left ear with 45 dB HL @ 4 kHz must receive higher compensation ($leftComp4k) than right ear ($rightComp4k)",
            leftComp4k > rightComp4k + 1.0f
        )
        assertTrue("HearingProfile compensation should stay safely bounded", leftComp4k <= 9.0f)
    }

    @Test
    fun micAssistedSweepDetectsSpeakerResonanceRoomModesAndEarSealLeak() {
        val sweepShort = MicAcousticCalibrationEngine.generateLogSineSweepPcm(durationSec = 2.0)
        val baseFloat = FloatArray(sweepShort.size) { idx -> sweepShort[idx] / 32768f }

        // Simulate severe ear-seal sub-bass leak (attenuate first 22% of sweep covering 20-90 Hz)
        val leaked = baseFloat.copyOf()
        for (i in 0 until (leaked.size * 0.22).toInt()) {
            leaked[i] *= 0.12f
        }
        val sealResult = MicAcousticCalibrationEngine.analyzeCapturedSweep(
            capturedPcm = leaked,
            mode = MicCalibrationMode.EAR_SEAL_CHECK
        )
        assertTrue(
            "Sub-bass leak must be classified as MODERATE_LEAK or SEVERE_LEAK, got ${sealResult.earSealQuality}",
            sealResult.earSealQuality == EarSealQuality.SEVERE_LEAK || sealResult.earSealQuality == EarSealQuality.MODERATE_LEAK
        )
        assertTrue("Sub-bass leak correction should lift 31 Hz", sealResult.correctiveIsoGainsDb[0] > 0.5f)

        // Simulate strong room standing-wave peak in 62-125 Hz window
        val boomyRoom = baseFloat.copyOf()
        for (i in (boomyRoom.size * 0.14).toInt() until (boomyRoom.size * 0.30).toInt()) {
            boomyRoom[i] = (boomyRoom[i] * 3.5f).coerceIn(-1f, 1f)
        }
        val roomResult = MicAcousticCalibrationEngine.analyzeCapturedSweep(
            capturedPcm = boomyRoom,
            mode = MicCalibrationMode.ROOM_MODES
        )
        assertTrue("Boomy room mode should generate negative corrective cut in low bands", roomResult.correctiveIsoGainsDb[1] < -1.0f || roomResult.correctiveIsoGainsDb[2] < -1.0f)
    }

    @Test
    fun headTrackedHrtfAndDiagnosticSuiteProduceValidSignals() {
        val (leftRightTurn, rightRightTurn) = HeadTrackingSpatialController.computeHrtfChannelOffsetsDb(
            freqHz = 4000f,
            azimuthDeg = 45f,
            elevationDeg = 15f,
            headTrackingEnabled = true,
            bs2bCrossfeedEnabled = true
        )
        assertTrue("Turning head right must create head-shadow ILD favoring left ear ($leftRightTurn vs $rightRightTurn)", leftRightTurn > rightRightTurn)

        val outOfPhase = AudioDiagnosticEngine.synthesizePhaseCheckPcm(PhaseCheckVariant.OUT_OF_PHASE_180, durationSec = 0.2f)
        var nonZeroFound = false
        for (i in 0 until outOfPhase.size / 2) {
            val l = outOfPhase[i * 2].toInt()
            val r = outOfPhase[i * 2 + 1].toInt()
            if (abs(l) > 200) {
                nonZeroFound = true
                assertTrue("180-deg phase check must invert R = -L", abs(l + r) <= 2)
            }
        }
        assertTrue(nonZeroFound)

        val bassRattle = AudioDiagnosticEngine.synthesizeBassRattleTonePcm(40f, durationSec = 0.2f)
        assertTrue("Bass rattle PCM must be non-silent", bassRattle.any { abs(it.toInt()) > 500 })

        val pink = AudioDiagnosticEngine.synthesizeNoisePcm(NoiseColorVariant.PINK, durationSec = 0.2f)
        val white = AudioDiagnosticEngine.synthesizeNoisePcm(NoiseColorVariant.WHITE, durationSec = 0.2f)
        val brown = AudioDiagnosticEngine.synthesizeNoisePcm(NoiseColorVariant.BROWN, durationSec = 0.2f)
        assertTrue(pink.isNotEmpty() && white.isNotEmpty() && brown.isNotEmpty())
        assertTrue(pink.any { abs(it.toInt()) > 300 })
        assertTrue(white.any { abs(it.toInt()) > 300 })
        assertTrue(brown.any { abs(it.toInt()) > 300 })
    }

    @Test
    fun bluetoothCodecClassifierAndUsbDacSampleRateLock() {
        assertEquals(BluetoothCodecKind.LDAC_990, HardwareAudioLockController.classifyBluetoothCodec(null, "Sony WH-1000XM5"))
        assertEquals(BluetoothCodecKind.APTX_LOSSLESS, HardwareAudioLockController.classifyBluetoothCodec(null, "Sennheiser Momentum 4"))
        assertEquals(BluetoothCodecKind.AAC, HardwareAudioLockController.classifyBluetoothCodec(null, "AirPods Pro 2"))
        assertEquals(BluetoothCodecKind.SBC, HardwareAudioLockController.classifyBluetoothCodec(null, "Generic BT Speaker"))

        val fiio = HardwareAudioLockController.detectUsbDacProfile("FiiO KA13 USB DAC", 192000)
        assertEquals("FiiO", fiio.vendorName)
        assertEquals(192000, fiio.maxSampleRateHz)

        val moondrop = HardwareAudioLockController.detectUsbDacProfile("Moondrop Dawn Pro", 192000)
        assertEquals("Moondrop", moondrop.vendorName)

        val appleDongle = HardwareAudioLockController.detectUsbDacProfile("Apple USB-C to 3.5mm Headphone Adapter", 48000)
        assertEquals("Apple", appleDongle.vendorName)
        assertEquals(48000, appleDongle.maxSampleRateHz)

        assertEquals(
            192000,
            HardwareAudioLockController.resolveLockedSampleRate(SampleRateLockMode.SR_192K, listOf(48000, 96000, 192000), 192000)
        )
        assertEquals(
            96000,
            HardwareAudioLockController.resolveLockedSampleRate(SampleRateLockMode.SR_96K, listOf(48000, 96000, 192000), 192000)
        )
        assertEquals(
            48000,
            HardwareAudioLockController.resolveLockedSampleRate(SampleRateLockMode.SR_192K, listOf(48000), 48000)
        )
    }
}
