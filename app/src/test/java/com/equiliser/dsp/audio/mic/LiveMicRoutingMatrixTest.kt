package com.equiliser.dsp.audio.mic

import com.equiliser.dsp.audio.AudioRouteFilter
import com.equiliser.dsp.audio.AudioRouteKind
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.sin

class LiveMicRoutingMatrixTest {

    @Test
    fun filterAndMapInputs_excludesInternalAndDeduplicatesBleVsSco() {
        val raw = listOf(
            AudioRouteFilter.RawDeviceDescriptor(
                id = 1,
                type = AudioRouteFilter.TYPE_TELEPHONY,
                address = "",
                productName = "Telephony Rx"
            ),
            AudioRouteFilter.RawDeviceDescriptor(
                id = 2,
                type = AudioRouteFilter.TYPE_REMOTE_SUBMIX,
                address = "",
                productName = "Submix"
            ),
            AudioRouteFilter.RawDeviceDescriptor(
                id = 3,
                type = AudioRouteFilter.TYPE_BUILTIN_MIC,
                address = "bottom",
                productName = "Phone",
                isBottomMic = true
            ),
            AudioRouteFilter.RawDeviceDescriptor(
                id = 4,
                type = AudioRouteFilter.TYPE_BUILTIN_MIC,
                address = "top",
                productName = "Phone",
                isTopMic = true
            ),
            AudioRouteFilter.RawDeviceDescriptor(
                id = 5,
                type = AudioRouteFilter.TYPE_BLUETOOTH_SCO,
                address = "AA:BB:CC:DD:EE:01",
                productName = "OnePlus Bullets"
            ),
            AudioRouteFilter.RawDeviceDescriptor(
                id = 6,
                type = AudioRouteFilter.TYPE_BLE_HEADSET,
                address = "AA:BB:CC:DD:EE:01",
                productName = "OnePlus Bullets"
            ),
            AudioRouteFilter.RawDeviceDescriptor(
                id = 7,
                type = AudioRouteFilter.TYPE_WIRED_HEADSET,
                address = "",
                productName = "3.5mm Mic"
            )
        )

        val mapped = AudioRouteFilter.filterAndMapInputs(raw)

        assertTrue(mapped.any { it.key == AudioRouteFilter.KEY_AUTO && it.labelHi.isNotBlank() })
        assertTrue(mapped.any { it.key == AudioRouteFilter.KEY_PHONE_MIC_BOTTOM && it.kind == AudioRouteKind.PHONE_MIC_BOTTOM })
        assertTrue(mapped.any { it.key == AudioRouteFilter.KEY_PHONE_MIC_TOP && it.kind == AudioRouteKind.PHONE_MIC_TOP })
        assertTrue(mapped.any { it.kind == AudioRouteKind.WIRED_HEADSET })
        assertFalse(mapped.any { it.deviceType == AudioRouteFilter.TYPE_TELEPHONY })
        assertFalse(mapped.any { it.deviceType == AudioRouteFilter.TYPE_REMOTE_SUBMIX })

        val btInputs = mapped.filter { it.isBluetooth }
        assertEquals("Duplicate SCO should be hidden when BLE headset exists", 1, btInputs.size)
        assertEquals(AudioRouteFilter.TYPE_BLE_HEADSET, btInputs.first().deviceType)
    }

    @Test
    fun filterAndMapOutputs_excludesInternalAndPrefersA2dpOverSco() {
        val raw = listOf(
            AudioRouteFilter.RawDeviceDescriptor(
                id = 10,
                type = AudioRouteFilter.TYPE_BUILTIN_EARPIECE,
                address = "",
                productName = "Earpiece"
            ),
            AudioRouteFilter.RawDeviceDescriptor(
                id = 11,
                type = AudioRouteFilter.TYPE_TELEPHONY,
                address = "",
                productName = "Telephony"
            ),
            AudioRouteFilter.RawDeviceDescriptor(
                id = 12,
                type = AudioRouteFilter.TYPE_BUILTIN_SPEAKER,
                address = "",
                productName = "Speaker"
            ),
            AudioRouteFilter.RawDeviceDescriptor(
                id = 13,
                type = AudioRouteFilter.TYPE_BLUETOOTH_SCO,
                address = "11:22:33:44:55:66",
                productName = "JBL Flip 6"
            ),
            AudioRouteFilter.RawDeviceDescriptor(
                id = 14,
                type = AudioRouteFilter.TYPE_BLUETOOTH_A2DP,
                address = "11:22:33:44:55:66",
                productName = "JBL Flip 6"
            ),
            AudioRouteFilter.RawDeviceDescriptor(
                id = 15,
                type = AudioRouteFilter.TYPE_USB_HEADSET,
                address = "",
                productName = "USB DAC"
            )
        )

        val mapped = AudioRouteFilter.filterAndMapOutputs(raw)

        assertTrue(mapped.any { it.key == AudioRouteFilter.KEY_AUTO })
        assertTrue(mapped.any { it.key == AudioRouteFilter.KEY_PHONE_SPEAKER && it.labelHi.isNotBlank() })
        assertTrue(mapped.any { it.kind == AudioRouteKind.USB_AUDIO })
        assertFalse(mapped.any { it.deviceType == AudioRouteFilter.TYPE_BUILTIN_EARPIECE })
        assertFalse(mapped.any { it.deviceType == AudioRouteFilter.TYPE_TELEPHONY })

        val btOutputs = mapped.filter { it.isBluetooth }
        assertEquals("Duplicate SCO output should be hidden when A2DP exists", 1, btOutputs.size)
        assertEquals(AudioRouteFilter.TYPE_BLUETOOTH_A2DP, btOutputs.first().deviceType)
    }

    @Test
    fun policyResolver_caseA_phoneMicToBtA2dp_disablesLowLatencyAndCommMode() {
        val policy = LiveMicRoutePolicyResolver.resolve(
            inputType = AudioRouteFilter.TYPE_BUILTIN_MIC,
            inputAddress = "bottom",
            inputName = "Phone Built-in Mic",
            outputType = AudioRouteFilter.TYPE_BLUETOOTH_A2DP,
            outputAddress = "AA:BB:CC:DD:EE:01",
            outputName = "OnePlus Bullets"
        )

        assertFalse(policy.isBluetoothMicInput)
        assertTrue(policy.isBluetoothMediaOutput)
        assertTrue("Must avoid low-latency on BT A2DP to prevent speaker leak", policy.avoidLowLatencyOutput)
        assertFalse("Case A must keep MODE_NORMAL", policy.useCommunicationMode)
        assertFalse(policy.requestedSpeakerphoneOn)
        assertFalse(policy.isPhoneToPhoneFeedbackRisk)
        assertFalse(policy.isDualBtRadioConflict)
    }

    @Test
    fun policyResolver_phoneToPhone_engagesFeedbackGuard() {
        val policy = LiveMicRoutePolicyResolver.resolve(
            inputType = AudioRouteFilter.TYPE_BUILTIN_MIC,
            inputAddress = "bottom",
            inputName = "Phone Built-in Mic",
            outputType = AudioRouteFilter.TYPE_BUILTIN_SPEAKER,
            outputAddress = "",
            outputName = "Phone Speaker"
        )

        assertTrue(policy.isPhoneToPhoneFeedbackRisk)
        assertTrue(policy.requestedSpeakerphoneOn)
        assertFalse(policy.useCommunicationMode)
        assertFalse(policy.avoidLowLatencyOutput)
        assertNotNull(policy.hintMessage)
    }

    @Test
    fun policyResolver_caseB_dualBluetoothConflictAndHijackDetection() {
        val conflict = LiveMicRoutePolicyResolver.resolve(
            inputType = AudioRouteFilter.TYPE_BLUETOOTH_SCO,
            inputAddress = "AA:AA:AA:AA:AA:01",
            inputName = "Earbuds A",
            outputType = AudioRouteFilter.TYPE_BLUETOOTH_A2DP,
            outputAddress = "BB:BB:BB:BB:BB:02",
            outputName = "Speaker B"
        )
        assertTrue(conflict.isDualBtRadioConflict)
        assertTrue(conflict.useCommunicationMode)
        assertTrue(conflict.avoidLowLatencyOutput)
        assertNotNull(conflict.hintMessage)

        val sameDevice = LiveMicRoutePolicyResolver.resolve(
            inputType = AudioRouteFilter.TYPE_BLUETOOTH_SCO,
            inputAddress = "AA:AA:AA:AA:AA:01",
            inputName = "Earbuds A",
            outputType = AudioRouteFilter.TYPE_BLUETOOTH_A2DP,
            outputAddress = "AA:AA:AA:AA:AA:01",
            outputName = "Earbuds A"
        )
        assertFalse(sameDevice.isDualBtRadioConflict)

        assertTrue(
            LiveMicRoutePolicyResolver.isRouteHijacked(
                requestedOutputType = AudioRouteFilter.TYPE_BLUETOOTH_A2DP,
                actualOutputType = AudioRouteFilter.TYPE_BUILTIN_SPEAKER
            )
        )
        assertTrue(
            LiveMicRoutePolicyResolver.isRouteHijacked(
                requestedOutputType = AudioRouteFilter.TYPE_BUILTIN_SPEAKER,
                actualOutputType = AudioRouteFilter.TYPE_BLUETOOTH_SCO
            )
        )
        assertFalse(
            LiveMicRoutePolicyResolver.isRouteHijacked(
                requestedOutputType = AudioRouteFilter.TYPE_BLUETOOTH_A2DP,
                actualOutputType = AudioRouteFilter.TYPE_BLUETOOTH_A2DP
            )
        )
    }

    @Test
    fun dspProcessor_smoothMuteRampAndVolumeTrimReachExactZero() {
        val dsp = LiveMicDspProcessor()
        dsp.prepare(48000)
        dsp.updateParams(LiveMicPreset.STAGE_ANNOUNCER.params.copy(strictVoiceVadEnabled = false))
        dsp.setOutputVolumeGain(1f)

        val block = 512
        val input = FloatArray(block) { i ->
            val t = i / 48000.0
            (0.25 * sin(2.0 * PI * 320.0 * t)).toFloat()
        }
        val output = FloatArray(block)

        repeat(20) {
            dsp.processBlock(input, output, block, muted = false, safetyAttenuation = false)
        }
        val activePeak = output.maxOf { abs(it) }
        assertTrue("Expected audible output before mute (peak=$activePeak)", activePeak > 0.05f)

        // Transition to muted: should ramp smoothly down to exact 0.0f without leaving residual noise.
        repeat(10) {
            dsp.processBlock(input, output, block, muted = true, safetyAttenuation = false)
        }
        assertEquals("Muted output must snap cleanly to exact zero floor", 0f, output.maxOf { abs(it) }, 0f)

        // Unmute, then set hardware volume gain trim to 0f (STREAM_MUSIC = 0)
        repeat(15) {
            dsp.processBlock(input, output, block, muted = false, safetyAttenuation = false)
        }
        assertTrue(output.maxOf { abs(it) } > 0.05f)

        dsp.setOutputVolumeGain(0f)
        repeat(10) {
            dsp.processBlock(input, output, block, muted = false, safetyAttenuation = false)
        }
        assertEquals("Zero hardware volume gain must ramp cleanly to exact zero", 0f, output.maxOf { abs(it) }, 0f)
    }
}
