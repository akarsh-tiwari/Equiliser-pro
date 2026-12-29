package com.equiliser.dsp

import com.equiliser.dsp.audio.AiProfileIsolationStore
import com.equiliser.dsp.audio.AiRulesProfile
import com.equiliser.dsp.audio.BiquadMath
import com.equiliser.dsp.audio.CoreDspNativeBridge
import com.equiliser.dsp.audio.dsp.dynamics.DynamicsStageProcessor
import com.equiliser.dsp.audio.dsp.spatial.SpatialStageProcessor
import com.equiliser.dsp.audio.dsp.spatial.StudioSpatialFxState
import com.equiliser.dsp.audio.power.BikeModeState
import com.equiliser.dsp.audio.power.CarModeState
import com.equiliser.dsp.audio.power.CarRoadNoiseLevel
import com.equiliser.dsp.audio.power.DailyPowerModesEngine
import com.equiliser.dsp.audio.power.GamingFpsModeState
import com.equiliser.dsp.ecosystem.WatchPartyJitterBuffer
import com.equiliser.dsp.ecosystem.WatchPartyProtocol
import com.equiliser.dsp.model.AiControlMode
import com.equiliser.dsp.model.EqBandConfig
import com.equiliser.dsp.model.EqFilterType
import com.equiliser.dsp.model.EqPhaseMode
import com.equiliser.dsp.model.PersistedDspConfig
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.math.abs

class AuditWiringParityTest {

    @Test
    fun studioSpatialFx_isReversible_andNonZeroWhenEnabled() {
        val off = StudioSpatialFxState()
        assertFalse(off.hasAnyPostEqEffect())
        val (offL, offR) = SpatialStageProcessor.evaluateStudioSpatialPostOffsetsDb(1000f, 5, off)
        assertEquals(0f, offL, 1e-5f)
        assertEquals(0f, offR, 1e-5f)

        val msEnabled = StudioSpatialFxState(
            midSideEqEnabled = true,
            midGainDb = 2.0f,
            sideGainDb = 3.0f,
            analogExciterEnabled = true,
            analogExciterDrivePercent = 60f,
            firConvolverEnabled = true,
            firConvolverIrName = "Studio Hall",
            crossfeedEnabled = true,
            crossfeedStrengthPercent = 45f,
            hrtfEnabled = true,
            suppressor24BandEnabled = true,
            suppressor24BandDepthPercent = 50f
        )
        assertTrue(msEnabled.hasAnyPostEqEffect())
        val (onL, onR) = SpatialStageProcessor.evaluateStudioSpatialPostOffsetsDb(4000f, 8, msEnabled)
        assertTrue("Expected audible post-EQ offset when Studio FX enabled", abs(onL) > 0.2f || abs(onR) > 0.2f)
        assertNotEquals("Mid/Side + Crossfeed should differentiate L/R post-EQ response", onL, onR, 1e-4f)

        // Turning every Studio FX back OFF must return exact 0.0 dB offset
        val backOff = msEnabled.copy(
            midSideEqEnabled = false,
            analogExciterEnabled = false,
            firConvolverEnabled = false,
            crossfeedEnabled = false,
            hrtfEnabled = false,
            suppressor24BandEnabled = false
        )
        val (revL, revR) = SpatialStageProcessor.evaluateStudioSpatialPostOffsetsDb(4000f, 8, backOff)
        assertEquals(0f, revL, 1e-5f)
        assertEquals(0f, revR, 1e-5f)
    }

    @Test
    fun dynamicsStage_reflectsDynamicEqAndResonanceSuppressor() {
        val baseCfg = PersistedDspConfig(dspEnabled = true)
        val grOff = DynamicsStageProcessor.computeGainReductionDb(
            inputPeakLinear = 0.72f,
            config = baseCfg,
            isCallVoice = false
        )
        val grOn = DynamicsStageProcessor.computeGainReductionDb(
            inputPeakLinear = 0.72f,
            config = baseCfg.copy(
                studioSpatialFx = StudioSpatialFxState(
                    dynamicEqEnabled = true,
                    dynamicEqThresholdDb = -20f,
                    suppressor24BandEnabled = true,
                    suppressor24BandDepthPercent = 65f
                )
            ),
            isCallVoice = false
        )
        assertTrue("Dynamic EQ + Suppressor should produce deeper negative GR than flat baseline ($grOn vs $grOff)", grOn < grOff)
    }

    @Test
    fun proPeq16AndAllFilterTypes_evaluateCleanlyInBiquadMath() {
        val bands16 = PersistedDspConfig.defaultProPeqBands16()
        assertEquals(16, bands16.size)
        val customBands = listOf(
            EqBandConfig(0, 60f, 0f, 0.707f, filterType = EqFilterType.HIGH_PASS),
            EqBandConfig(1, 120f, 4.0f, 0.8f, filterType = EqFilterType.LOW_SHELF),
            EqBandConfig(2, 1000f, 3.0f, 1.4f, filterType = EqFilterType.PEAK),
            EqBandConfig(3, 3000f, 0f, 4.0f, filterType = EqFilterType.NOTCH),
            EqBandConfig(4, 8000f, 2.5f, 0.8f, filterType = EqFilterType.HIGH_SHELF),
            EqBandConfig(5, 14000f, 0f, 0.707f, filterType = EqFilterType.LOW_PASS)
        )
        val freqs = floatArrayOf(25f, 120f, 1000f, 3000f, 10000f, 19500f)
        val resp = BiquadMath.evaluateCompositeResponse(
            sampleFrequencies = freqs,
            bands = customBands,
            bassBoostPercent = 0f
        )
        assertTrue("HPF at 60 Hz should attenuate 25 Hz (${resp[0]} dB)", resp[0] < -6f)
        assertTrue("Peak at 1 kHz should boost 1 kHz (${resp[2]} dB)", resp[2] > 2.0f)
        assertTrue("Notch at 3 kHz should deeply cut 3 kHz (${resp[3]} dB)", resp[3] < -12f)
        assertTrue("LPF at 14 kHz should attenuate 19.5 kHz (${resp[5]} dB)", resp[5] < -3f)

        val cfg = PersistedDspConfig(proPeqEnabled = true, phaseMode = EqPhaseMode.LINEAR_PHASE_FFT)
        assertEquals(16, cfg.effectiveEqBands().size)
    }

    @Test
    fun bikeModeAndMetroTransit_computeSafeWindHpfAndVocalClarity() {
        val bikeMod = DailyPowerModesEngine.computeModifier(
            gaming = GamingFpsModeState(enabled = false),
            car = CarModeState(enabled = false),
            bike = BikeModeState(
                enabled = true,
                windNoiseHpfHz = 120f,
                ambientAwarenessPassThrough = true,
                helmetVocalBoostDb = 4.0f
            )
        )
        assertEquals(120f, bikeMod.overrideHighPassHz, 0.01f)
        assertTrue("Bike mode should cut 31 Hz wind rumble", bikeMod.bandOffsetsDb[0] < -3f)
        assertTrue("Bike mode should lift 2 kHz helmet vocals", bikeMod.bandOffsetsDb[6] > 2.5f)
        val bikeCeiling = bikeMod.overrideLimiterThresholdDbfs
        assertTrue("Ambient awareness pass-through should enforce safe limiter ceiling ($bikeCeiling)", bikeCeiling != null && bikeCeiling <= -2.0f)
        assertTrue("Ambient awareness pass-through should apply safe headroom trim (${bikeMod.preampTrimDb})", bikeMod.preampTrimDb <= -2.0f)

        val metroMod = DailyPowerModesEngine.computeModifier(
            gaming = GamingFpsModeState(enabled = false),
            car = CarModeState(enabled = true, roadNoiseLevel = CarRoadNoiseLevel.METRO_TRANSIT)
        )
        assertEquals(70f, metroMod.overrideHighPassHz, 0.01f)
        assertTrue("Metro/Transit mode should lift speech presence", metroMod.bandOffsetsDb[6] > 3.0f)
    }

    @Test
    fun aiRulesProfile_canonicalRoundTripInIsolationStore() {
        val store = AiProfileIsolationStore(rootDir = null)
        val rules = AiRulesProfile(
            vocalPriority = 0.8f,
            tightBass = true,
            maxBassBoostDb = 3.5f,
            aiControlMode = AiControlMode.HYBRID_GUIDED_AI.name,
            maxDeltaDb = 5.0f,
            cinemaNightDialogueBoostEnabled = true,
            adaptiveNoiseCompensationOptIn = true
        )
        val json = store.exportAiRulesJson(rules)
        val imported = store.importAiRulesJson(json)
        assertEquals(0.8f, imported.vocalPriority, 1e-4f)
        assertEquals(AiControlMode.HYBRID_GUIDED_AI.name, imported.aiControlMode)
        assertEquals(5.0f, imported.maxDeltaDb, 1e-4f)
        assertTrue(imported.cinemaNightDialogueBoostEnabled)
        assertTrue(imported.adaptiveNoiseCompensationOptIn)
    }

    @Test
    fun watchPartyClockPingPong_roundTripAndNtpSync() {
        val ping = WatchPartyProtocol.ClockPingPacket(sequence = 7, t1Us = 1_000_000L)
        val pingRaw = WatchPartyProtocol.encodeClockPing(ping)
        assertEquals(WatchPartyProtocol.PACKET_TYPE_CLOCK_PING, WatchPartyProtocol.inspectPacketType(pingRaw))
        val decodedPing = WatchPartyProtocol.decodeClockPing(pingRaw).getOrThrow()
        assertEquals(ping, decodedPing)

        val pong = WatchPartyProtocol.ClockPongPacket(
            sequence = 7,
            t1Us = 1_000_000L,
            t2Us = 1_004_000L,
            t3Us = 1_004_500L
        )
        val pongRaw = WatchPartyProtocol.encodeClockPong(pong)
        assertEquals(WatchPartyProtocol.PACKET_TYPE_CLOCK_PONG, WatchPartyProtocol.inspectPacketType(pongRaw))
        val decodedPong = WatchPartyProtocol.decodeClockPong(pongRaw).getOrThrow()
        assertEquals(pong, decodedPong)

        val sample = WatchPartyProtocol.computeClockSync(
            t1Us = decodedPong.t1Us,
            t2Us = decodedPong.t2Us,
            t3Us = decodedPong.t3Us,
            t4Us = 1_010_500L
        )
        assertEquals(10_000L, sample.rttUs)
        assertEquals(-1_000L, sample.clockOffsetUs)

        val jb = WatchPartyJitterBuffer()
        jb.updateClockSync(sample.clockOffsetUs, sample.rttUs)
        assertEquals(-1_000L, jb.smoothedClockOffsetUs)
        assertEquals(10_000L, jb.smoothedRttUs)
    }

    @Test
    fun coreDspIrSynthesis_generatesBoundedFiniteStereoSamples() {
        val (leftIr, rightIr) = CoreDspNativeBridge.synthesizeStudioIrPcm("Studio Hall", 48_000.0)
        assertTrue("Expected non-empty studio hall IR", leftIr.size >= 4096 && rightIr.size == leftIr.size)
        assertTrue("All left IR samples must be finite and bounded <= 1.0", leftIr.all { it.isFinite() && abs(it) <= 1.0f })
        assertTrue("All right IR samples must be finite and bounded <= 1.0", rightIr.all { it.isFinite() && abs(it) <= 1.0f })
    }
}
