package com.equiliser.dsp.audio.mic

import android.content.pm.ServiceInfo
import android.media.AudioDeviceInfo
import android.os.Build
import com.equiliser.dsp.model.ConnectedAudioOutput
import com.equiliser.dsp.model.DspConstants
import com.equiliser.dsp.model.LiveMicConfig
import com.equiliser.dsp.model.OutputDeviceProfile
import com.equiliser.dsp.model.VisualizerFrame
import com.equiliser.dsp.service.EquiliserDspService
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class LiveMicPhase2Test {

    @Test
    fun fgsTypeResolver_neverAddsMicrophoneUnlessApi30PlusOnAirAndPermitted() {
        // Music Mode on Android 16 (API 36) with RECORD_AUDIO granted must NEVER add MICROPHONE
        val musicType = EquiliserDspService.resolveForegroundServiceType(
            sdkInt = 36,
            isLiveMicOnAir = false,
            hasRecordAudioPermission = true,
            isMediaProjectionActive = false
        )
        assertEquals(ServiceInfo.FOREGROUND_SERVICE_TYPE_MEDIA_PLAYBACK, musicType)
        assertEquals(0, musicType and ServiceInfo.FOREGROUND_SERVICE_TYPE_MICROPHONE)

        // Live Mic ON AIR but RECORD_AUDIO denied must NEVER add MICROPHONE
        val deniedType = EquiliserDspService.resolveForegroundServiceType(
            sdkInt = 36,
            isLiveMicOnAir = true,
            hasRecordAudioPermission = false,
            isMediaProjectionActive = false
        )
        assertEquals(ServiceInfo.FOREGROUND_SERVICE_TYPE_MEDIA_PLAYBACK, deniedType)
        assertEquals(0, deniedType and ServiceInfo.FOREGROUND_SERVICE_TYPE_MICROPHONE)

        // API 29 (Android Q) must NEVER add MICROPHONE
        val api29Type = EquiliserDspService.resolveForegroundServiceType(
            sdkInt = Build.VERSION_CODES.Q,
            isLiveMicOnAir = true,
            hasRecordAudioPermission = true,
            isMediaProjectionActive = false
        )
        assertEquals(ServiceInfo.FOREGROUND_SERVICE_TYPE_MEDIA_PLAYBACK, api29Type)

        // API 30+ with Live Mic ON AIR + RECORD_AUDIO granted combines MEDIA_PLAYBACK | MICROPHONE
        val liveMicType = EquiliserDspService.resolveForegroundServiceType(
            sdkInt = Build.VERSION_CODES.R,
            isLiveMicOnAir = true,
            hasRecordAudioPermission = true,
            isMediaProjectionActive = false
        )
        assertEquals(
            ServiceInfo.FOREGROUND_SERVICE_TYPE_MEDIA_PLAYBACK or ServiceInfo.FOREGROUND_SERVICE_TYPE_MICROPHONE,
            liveMicType
        )

        // MediaProjection + Live Mic combines all three flags
        val combinedType = EquiliserDspService.resolveForegroundServiceType(
            sdkInt = 35,
            isLiveMicOnAir = true,
            hasRecordAudioPermission = true,
            isMediaProjectionActive = true
        )
        assertEquals(
            ServiceInfo.FOREGROUND_SERVICE_TYPE_MEDIA_PLAYBACK or
                ServiceInfo.FOREGROUND_SERVICE_TYPE_MEDIA_PROJECTION or
                ServiceInfo.FOREGROUND_SERVICE_TYPE_MICROPHONE,
            combinedType
        )
    }

    @Test
    fun liveMicBroadcastTelemetry_mapsLiveOnAirAndMutedStatesCleanly() {
        val btOutput = ConnectedAudioOutput(
            profile = OutputDeviceProfile.BLUETOOTH,
            deviceName = "JBL PartyBox 310",
            rawDeviceType = AudioDeviceInfo.TYPE_BLUETOOTH_A2DP
        )
        val liveSnap = LiveMicRuntimeSnapshot(
            isOnAir = true,
            isMuted = false,
            isTransmittingAudio = true,
            activeInputCapsuleName = "Phone Bottom Mic (Primary)",
            activeOutputRouteName = "JBL PartyBox 310",
            sampleRateHz = 48_000,
            estimatedLatencyMs = 6.5f,
            inputDbfs = -16.0f,
            outputPeakDbfs = -3.2f,
            gainReductionDb = -4.5f,
            noiseGateOpen = true
        )
        val activeFrame = VisualizerFrame(isAudioActive = true, overallRms = 0.35f)
        val (meters, chain) = LiveMicEngine.buildLiveMicBroadcastTelemetry(
            runtime = liveSnap,
            frame = activeFrame,
            config = LiveMicConfig(),
            output = btOutput
        )

        assertTrue(meters.isActive)
        assertEquals(-3.2f, meters.truePeakDbtp, 0.01f)
        assertEquals(-4.5f, meters.gainReductionDb, 0.01f)
        assertEquals("Phone Bottom Mic (Primary)", chain.sourceAppName)
        assertEquals("48 kHz / 32-bit Float", chain.formatBadge)
        assertEquals("12-Stage Vocal DSP", chain.dspStageLabel)
        assertEquals(6.5f, chain.latencyMs, 0.01f)
        assertEquals(DspConstants.LIMITER_THRESHOLD_DBFS, chain.limiterHeadroomDbtp, 0.001f)
        assertEquals("JBL PartyBox 310", chain.outputCodecLabel)

        val mutedSnap = liveSnap.copy(isMuted = true, isTransmittingAudio = false)
        val (mutedMeters, mutedChain) = LiveMicEngine.buildLiveMicBroadcastTelemetry(
            runtime = mutedSnap,
            frame = VisualizerFrame(isAudioActive = false),
            config = LiveMicConfig(),
            output = btOutput
        )
        assertFalse(mutedMeters.isActive)
        assertEquals("12-Stage Vocal DSP (Muted)", mutedChain.dspStageLabel)
    }

    @Test
    fun liveMicNotificationIdsAndActions_areDistinctAndNonColliding() {
        assertEquals(4106, EquiliserDspService.LIVE_MIC_NOTIFICATION_ID)
        assertNotEquals(EquiliserDspService.NOTIFICATION_ID, EquiliserDspService.LIVE_MIC_NOTIFICATION_ID)
        assertNotEquals(EquiliserDspService.CALL_NOTIFICATION_ID, EquiliserDspService.LIVE_MIC_NOTIFICATION_ID)
        assertNotEquals(4105, EquiliserDspService.LIVE_MIC_NOTIFICATION_ID)
        assertTrue(EquiliserDspService.ACTION_LIVE_MIC_SYNC.isNotBlank())
        assertTrue(EquiliserDspService.ACTION_TOGGLE_LIVE_MIC_MUTE.isNotBlank())
        assertTrue(EquiliserDspService.ACTION_STOP_LIVE_MIC.isNotBlank())
    }
}
