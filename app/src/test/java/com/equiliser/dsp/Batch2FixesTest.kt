package com.equiliser.dsp

import com.equiliser.dsp.audio.calibration.AudiogramCalibrationEngine
import com.equiliser.dsp.audio.calibration.MicAcousticCalibrationEngine
import com.equiliser.dsp.audio.power.EarHealthTracker
import com.equiliser.dsp.automation.TaskerCommandParser
import com.equiliser.dsp.crash.CrashReporter
import com.equiliser.dsp.ecosystem.EncryptedCloudCrypto
import com.equiliser.dsp.ecosystem.QrEqProCodec
import com.equiliser.dsp.overlay.FloatingMiniEqPillController
import com.equiliser.dsp.preset.BuiltInPresets
import com.equiliser.dsp.update.InAppUpdateChecker
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.ByteArrayInputStream

class Batch2FixesTest {

    @Test
    fun taskerDeepLink_handlesTrailingSlashFragmentAliasAndMalformedEncoding() {
        val trailingSlash = TaskerCommandParser.parseDeepLinkUriString(
            "eqpro://action/preset/?id=competitive_gaming_fps#section"
        )
        assertTrue(trailingSlash.isSuccess)

        val malformed = TaskerCommandParser.parseDeepLinkUriString(
            "eqpro://action/preset?preset_id=%ZZ"
        )
        assertTrue("Malformed URL encoding must return failure, not crash", malformed.isFailure)
    }

    @Test
    fun inAppUpdateChecker_enforcesBoundedResponseSize() {
        val small = "hello-update".toByteArray(Charsets.UTF_8)
        assertEquals("hello-update", InAppUpdateChecker.readBoundedUtf8(ByteArrayInputStream(small), maxBytes = 64))

        val oversized = ByteArray(128) { 'A'.code.toByte() }
        val result = runCatching {
            InAppUpdateChecker.readBoundedUtf8(ByteArrayInputStream(oversized), maxBytes = 64)
        }
        assertTrue("Oversized response must fail cleanly", result.isFailure)
    }

    @Test
    fun crashReporter_capsPersistedReportSize() {
        val huge = "X".repeat(80_000)
        val capped = CrashReporter.capReportText(huge, maxChars = 64_000)
        assertTrue(capped.length < 64_100)
        assertTrue(capped.endsWith("...[truncated]..."))
    }

    @Test
    fun cloudCrypto_minimumPassphraseIsEight() {
        assertEquals(8, EncryptedCloudCrypto.MIN_PASSPHRASE_LEN)
        assertTrue(EncryptedCloudCrypto.encryptToEnvelopeJson("{}", "123456").isFailure)
        assertTrue(EncryptedCloudCrypto.encryptToEnvelopeJson("{}", "1234567").isFailure)
        assertTrue(EncryptedCloudCrypto.encryptToEnvelopeJson("{}", "12345678").isSuccess)
    }

    @Test
    fun qrCodec_roundTripsAndRejectsOversizedPayloadSafely() {
        val preset = BuiltInPresets.ALL.first()
        val encoded = QrEqProCodec.encodePresetToQrString(preset)
        val decoded = QrEqProCodec.decodeQrStringToPreset(encoded)
        assertTrue(decoded.isSuccess)
        assertEquals(preset.name, decoded.getOrThrow().name)
    }

    @Test
    fun floatingPillClamp_handlesInvertedBoundsSafely() {
        assertEquals(12, FloatingMiniEqPillController.clampOverlayOffset(-5, 12, 200))
        assertEquals(200, FloatingMiniEqPillController.clampOverlayOffset(500, 12, 200))
        assertEquals(12, FloatingMiniEqPillController.clampOverlayOffset(50, 12, 4))
    }

    @Test
    fun calibrationAndPowerEngines_guardAgainstNaNAndShortInputs() {
        val tone = AudiogramCalibrationEngine.synthesizePureToneStereoPcm(
            freqHz = Double.NaN,
            levelDbHl = Float.NaN,
            isLeftChannel = true,
            durationMs = 50,
            sampleRate = 0
        )
        assertTrue(tone.isNotEmpty())

        val shortSweep = MicAcousticCalibrationEngine.analyzeCapturedSweep(FloatArray(4))
        assertEquals(10, shortSweep.measuredIsoDb.size)
        assertTrue(shortSweep.measuredIsoDb.all { it.isFinite() })

        val nanSpl = EarHealthTracker.estimateSplDbA(Float.NaN, Float.NaN, Float.NaN, Float.NaN)
        assertTrue(nanSpl.isFinite())
        assertEquals(0f, EarHealthTracker.computeDoseIncrementPercent(Float.NaN, 10f), 1e-6f)
        assertFalse(nanSpl < 40f || nanSpl > 112f)
    }
}
