package com.equiliser.dsp.audio

import com.equiliser.dsp.model.ConnectedAudioOutput
import com.equiliser.dsp.model.OutputDeviceProfile
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class OutputRoutePresetResolverTest {

    @Test
    fun deviceTypeMappings_resolveExpectedPresets() {
        assertEquals(
            OutputRoutePresetResolver.PRESET_SPEAKER,
            OutputRoutePresetResolver.resolvePresetId(
                profile = OutputDeviceProfile.SPEAKER,
                rawDeviceType = OutputRoutePresetResolver.TYPE_BUILTIN_SPEAKER,
                deviceName = "Built-in Stereo Speaker"
            )
        )
        assertEquals(
            OutputRoutePresetResolver.PRESET_OVER_EAR_HEADPHONES,
            OutputRoutePresetResolver.resolvePresetId(
                profile = OutputDeviceProfile.WIRED_HEADPHONES,
                rawDeviceType = OutputRoutePresetResolver.TYPE_WIRED_HEADSET,
                deviceName = "Wired 3.5mm Headphones"
            )
        )
        assertEquals(
            OutputRoutePresetResolver.PRESET_OVER_EAR_HEADPHONES,
            OutputRoutePresetResolver.resolvePresetId(
                profile = OutputDeviceProfile.WIRED_HEADPHONES,
                rawDeviceType = OutputRoutePresetResolver.TYPE_USB_HEADSET,
                deviceName = "USB-C DAC"
            )
        )
        assertEquals(
            OutputRoutePresetResolver.PRESET_BT_EARBUDS,
            OutputRoutePresetResolver.resolvePresetId(
                profile = OutputDeviceProfile.BLUETOOTH,
                rawDeviceType = OutputRoutePresetResolver.TYPE_BLUETOOTH_A2DP,
                deviceName = "OnePlus Buds"
            )
        )
        assertEquals(
            OutputRoutePresetResolver.PRESET_HOME_THEATER,
            OutputRoutePresetResolver.resolvePresetId(
                profile = OutputDeviceProfile.SPEAKER,
                rawDeviceType = OutputRoutePresetResolver.TYPE_HDMI_ARC,
                deviceName = "Living Room Output"
            )
        )
        assertEquals(
            OutputRoutePresetResolver.PRESET_HOME_THEATER,
            OutputRoutePresetResolver.resolvePresetId(
                profile = OutputDeviceProfile.SPEAKER,
                rawDeviceType = OutputRoutePresetResolver.TYPE_HDMI_EARC,
                deviceName = "AV Output"
            )
        )
    }

    @Test
    fun bluetoothClassMappings_resolveExpectedPresets() {
        assertEquals(
            OutputRoutePresetResolver.PRESET_SPEAKER,
            OutputRoutePresetResolver.resolvePresetId(
                profile = OutputDeviceProfile.BLUETOOTH,
                rawDeviceType = OutputRoutePresetResolver.TYPE_BLUETOOTH_A2DP,
                deviceName = "BT Unit",
                bluetoothDeviceClass = OutputRoutePresetResolver.BT_CLASS_LOUDSPEAKER
            )
        )
        assertEquals(
            OutputRoutePresetResolver.PRESET_HOME_THEATER,
            OutputRoutePresetResolver.resolvePresetId(
                profile = OutputDeviceProfile.BLUETOOTH,
                rawDeviceType = OutputRoutePresetResolver.TYPE_BLUETOOTH_A2DP,
                deviceName = "BT System",
                bluetoothDeviceClass = OutputRoutePresetResolver.BT_CLASS_HIFI_AUDIO
            )
        )
        assertEquals(
            OutputRoutePresetResolver.PRESET_SMALL_SPEAKER,
            OutputRoutePresetResolver.resolvePresetId(
                profile = OutputDeviceProfile.BLUETOOTH,
                rawDeviceType = OutputRoutePresetResolver.TYPE_BLUETOOTH_A2DP,
                deviceName = "BT Device",
                bluetoothDeviceClass = OutputRoutePresetResolver.BT_CLASS_PORTABLE_AUDIO
            )
        )
        assertEquals(
            OutputRoutePresetResolver.PRESET_SPEAKER,
            OutputRoutePresetResolver.resolvePresetId(
                profile = OutputDeviceProfile.BLUETOOTH,
                rawDeviceType = OutputRoutePresetResolver.TYPE_BLUETOOTH_A2DP,
                deviceName = "My Vehicle",
                bluetoothDeviceClass = OutputRoutePresetResolver.BT_CLASS_CAR_AUDIO
            )
        )
        assertEquals(
            OutputRoutePresetResolver.PRESET_OVER_EAR_HEADPHONES,
            OutputRoutePresetResolver.resolvePresetId(
                profile = OutputDeviceProfile.BLUETOOTH,
                rawDeviceType = OutputRoutePresetResolver.TYPE_BLUETOOTH_A2DP,
                deviceName = "BT Can",
                bluetoothDeviceClass = OutputRoutePresetResolver.BT_CLASS_HEADPHONES
            )
        )
        assertEquals(
            OutputRoutePresetResolver.PRESET_BT_EARBUDS,
            OutputRoutePresetResolver.resolvePresetId(
                profile = OutputDeviceProfile.BLUETOOTH,
                rawDeviceType = OutputRoutePresetResolver.TYPE_BLUETOOTH_A2DP,
                deviceName = "BT Pod",
                bluetoothDeviceClass = OutputRoutePresetResolver.BT_CLASS_WEARABLE_HEADSET
            )
        )
    }

    @Test
    fun deviceNameKeywords_overrideGenericBluetoothClass() {
        assertEquals(
            OutputRoutePresetResolver.PRESET_HOME_THEATER,
            OutputRoutePresetResolver.resolvePresetId(
                profile = OutputDeviceProfile.BLUETOOTH,
                rawDeviceType = OutputRoutePresetResolver.TYPE_BLUETOOTH_A2DP,
                deviceName = "Samsung Soundbar Q990",
                bluetoothDeviceClass = OutputRoutePresetResolver.BT_CLASS_LOUDSPEAKER
            )
        )
        assertEquals(
            OutputRoutePresetResolver.PRESET_HOME_THEATER,
            OutputRoutePresetResolver.resolvePresetId(
                profile = OutputDeviceProfile.BLUETOOTH,
                rawDeviceType = OutputRoutePresetResolver.TYPE_BLUETOOTH_A2DP,
                deviceName = "LG Theater TV",
                bluetoothDeviceClass = OutputRoutePresetResolver.BT_CLASS_WEARABLE_HEADSET
            )
        )
        assertEquals(
            OutputRoutePresetResolver.PRESET_PARTY_SPEAKER,
            OutputRoutePresetResolver.resolvePresetId(
                profile = OutputDeviceProfile.BLUETOOTH,
                rawDeviceType = OutputRoutePresetResolver.TYPE_BLUETOOTH_A2DP,
                deviceName = "JBL PartyBox 310",
                bluetoothDeviceClass = OutputRoutePresetResolver.BT_CLASS_LOUDSPEAKER
            )
        )
        assertEquals(
            OutputRoutePresetResolver.PRESET_PARTY_SPEAKER,
            OutputRoutePresetResolver.resolvePresetId(
                profile = OutputDeviceProfile.BLUETOOTH,
                rawDeviceType = OutputRoutePresetResolver.TYPE_BLUETOOTH_A2DP,
                deviceName = "Mega Boom DJ Rig",
                bluetoothDeviceClass = null
            )
        )
        assertEquals(
            OutputRoutePresetResolver.PRESET_SMALL_SPEAKER,
            OutputRoutePresetResolver.resolvePresetId(
                profile = OutputDeviceProfile.BLUETOOTH,
                rawDeviceType = OutputRoutePresetResolver.TYPE_BLUETOOTH_A2DP,
                deviceName = "Bose Clip Pocket Mini",
                bluetoothDeviceClass = OutputRoutePresetResolver.BT_CLASS_LOUDSPEAKER
            )
        )
        assertEquals(
            OutputRoutePresetResolver.PRESET_SPEAKER,
            OutputRoutePresetResolver.resolvePresetId(
                profile = OutputDeviceProfile.SPEAKER,
                rawDeviceType = OutputRoutePresetResolver.TYPE_BUILTIN_SPEAKER,
                deviceName = "Built-in Stereo Speaker"
            )
        )
    }

    @Test
    fun shortKeywords_respectWordBoundaries() {
        // "Arcade" and "Search" must NOT match "arc"; "Logo" and "Good" must NOT match "go";
        // "Gemini" and "Minimal" must NOT match "mini"; "Subtle" must NOT match "sub".
        assertEquals(
            OutputRoutePresetResolver.PRESET_BT_EARBUDS,
            OutputRoutePresetResolver.resolvePresetId(
                profile = OutputDeviceProfile.BLUETOOTH,
                rawDeviceType = OutputRoutePresetResolver.TYPE_BLUETOOTH_A2DP,
                deviceName = "Arcade Search Buds"
            )
        )
        assertEquals(
            OutputRoutePresetResolver.PRESET_BT_EARBUDS,
            OutputRoutePresetResolver.resolvePresetId(
                profile = OutputDeviceProfile.BLUETOOTH,
                rawDeviceType = OutputRoutePresetResolver.TYPE_BLUETOOTH_A2DP,
                deviceName = "Good Logo Minimal Subtle"
            )
        )
    }

    @Test
    fun memoryKeys_preferValidMacAndNormalizeName() {
        val btWithMac = ConnectedAudioOutput(
            profile = OutputDeviceProfile.BLUETOOTH,
            deviceName = "Bluetooth • JBL PartyBox 310",
            rawDeviceType = OutputRoutePresetResolver.TYPE_BLUETOOTH_A2DP,
            rawProductName = "JBL PartyBox 310",
            bluetoothAddress = "aa:bb:cc:dd:ee:ff"
        )
        assertEquals("BLUETOOTH:MAC:AA:BB:CC:DD:EE:FF", btWithMac.macMemoryKey())
        assertEquals("BLUETOOTH:NAME:jbl partybox 310", btWithMac.nameMemoryKey())

        val btAnonymized = btWithMac.copy(bluetoothAddress = "02:00:00:00:00:00")
        assertNull(btAnonymized.macMemoryKey())
        assertEquals("BLUETOOTH:NAME:jbl partybox 310", btAnonymized.nameMemoryKey())
    }
}
