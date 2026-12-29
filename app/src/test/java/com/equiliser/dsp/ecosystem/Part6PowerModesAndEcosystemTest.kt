package com.equiliser.dsp.ecosystem

import com.equiliser.dsp.audio.power.AmbientMixerState
import com.equiliser.dsp.audio.power.AmbientSoundMixerEngine
import com.equiliser.dsp.audio.power.CarModeState
import com.equiliser.dsp.audio.power.CarRoadNoiseLevel
import com.equiliser.dsp.audio.power.DailyPowerModesEngine
import com.equiliser.dsp.audio.power.EarHealthRiskLevel
import com.equiliser.dsp.audio.power.EarHealthTracker
import com.equiliser.dsp.audio.power.GamingFpsGameProfile
import com.equiliser.dsp.audio.power.GamingFpsModeState
import com.equiliser.dsp.automation.AutomationCommand
import com.equiliser.dsp.automation.TaskerCommandParser
import com.equiliser.dsp.model.AiControlMode
import com.equiliser.dsp.model.DspConstants
import com.equiliser.dsp.model.EqBandConfig
import com.equiliser.dsp.model.EqPreset
import com.equiliser.dsp.preset.BuiltInPresets
import com.equiliser.dsp.preset.IncomingImportPayload
import com.equiliser.dsp.preset.PresetShareHelper
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.ByteArrayInputStream
import java.net.ServerSocket
import java.net.Socket
import java.nio.charset.StandardCharsets
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import kotlin.concurrent.thread
import kotlin.math.abs

/**
 * Comprehensive Unit & Integration Test Suite for Part 6:
 * - Zero-Cloud LAN Studio WebSocket + HMAC-SHA256 Protocol (including localhost loopback integration)
 * - QR Code Preset Sharing (.eqpro v2 EQQR2 encode/decode + CRC-32 + ISO/IEC 18004 QR matrix)
 * - Tasker / Samsung Routines Intent & `eqpro://action/...` Deep-Link Parser
 * - Gaming FPS Footstep Boost & Ultra-Fast Gunshot Limiter + Car / Road-Noise Mode
 * - Procedural Ambient Sound Mixer (Rain / Brown Noise / Vinyl Crackle)
 * - WHO/NIOSH Ear Health Dose Tracker
 * - Dual-Device Silent Watch Party UDP Packet Codec, NTP Clock Sync & Jitter Buffer
 * - Zero-Knowledge AES-256-GCM Encrypted Cross-Platform Cloud Sync & SSRF Guard
 */
class Part6PowerModesAndEcosystemTest {

    // -------------------------------------------------------------------------
    // 1. LAN STUDIO PROTOCOL TESTS (RFC 6455 + HMAC-SHA256 + LOOPBACK SOCKET)
    // -------------------------------------------------------------------------

    @Test
    fun lanStudio_rfc6455AcceptKey_matchesStandardTestVector() {
        val accept = LanStudioProtocol.computeWebSocketAcceptKey("dGhlIHNhbXBsZSBub25jZQ==")
        assertEquals("s3pPLMBiTxaQ9kYGzzhZRbK+xOo=", accept)
    }

    @Test
    fun lanStudio_webSocketFrames_roundTripMaskedAndUnmasked() {
        val text = """{"type":"SET_BAND","bandIndex":6,"gainDb":4.5}"""
        val bytes = text.toByteArray(StandardCharsets.UTF_8)

        val unmasked = LanStudioProtocol.encodeWebSocketFrame(bytes, opcode = 0x1, maskClient = false)
        val decodedUnmasked = LanStudioProtocol.readWebSocketFrame(ByteArrayInputStream(unmasked))
        assertEquals(0x1, decodedUnmasked.opcode)
        assertEquals(text, decodedUnmasked.text())

        val masked = LanStudioProtocol.encodeWebSocketFrame(bytes, opcode = 0x1, maskClient = true)
        val decodedMasked = LanStudioProtocol.readWebSocketFrame(ByteArrayInputStream(masked))
        assertEquals(0x1, decodedMasked.opcode)
        assertEquals(text, decodedMasked.text())
    }

    @Test
    fun lanStudio_hmacPinAuth_verifiesValidAndRejectsTampered() {
        val pin = "739204"
        val nonce = "abc123def456"
        val proof = LanStudioProtocol.computeAuthProof(pin, nonce)

        assertTrue(LanStudioProtocol.verifyAuthProof(pin, nonce, proof))
        assertFalse(LanStudioProtocol.verifyAuthProof("000000", nonce, proof))
        assertFalse(LanStudioProtocol.verifyAuthProof(pin, "other_nonce", proof))
        assertFalse(LanStudioProtocol.verifyAuthProof(pin, nonce, proof.dropLast(1) + if (proof.last() == 'a') 'b' else 'a'))
    }

    @Test
    fun lanStudio_messageCodec_andLocalLanAddressGuard() {
        val msg = LanStudioProtocol.LanMessage(
            type = LanStudioProtocol.MessageType.SET_BAND,
            bandIndex = 99,
            gainDb = 42.0f,
            percent = 180.0f
        )
        val encoded = LanStudioProtocol.encodeMessage(msg)
        val decoded = LanStudioProtocol.decodeMessage(encoded).getOrThrow()
        assertEquals(LanStudioProtocol.MessageType.SET_BAND, decoded.type)
        assertEquals(9, decoded.bandIndex)
        assertEquals(DspConstants.MAX_BAND_GAIN_DB, decoded.gainDb!!, 0.01f)
        assertEquals(100f, decoded.percent!!, 0.01f)

        assertTrue(LanStudioProtocol.isLocalLanAddress("127.0.0.1"))
        assertTrue(LanStudioProtocol.isLocalLanAddress("192.168.1.42"))
        assertTrue(LanStudioProtocol.isLocalLanAddress("10.0.0.12"))
        assertFalse(LanStudioProtocol.isLocalLanAddress("8.8.8.8"))
    }

    @Test
    fun lanStudio_loopbackTcpHandshakeAndAuthRoundTrip() {
        val pin = "519384"
        val nonce = "loopback_nonce_01"
        val serverReady = CountDownLatch(1)
        var serverPort = 0
        var serverSawAuthenticatedCommand = false

        val serverThread = thread(start = true) {
            ServerSocket(0).use { ss ->
                serverPort = ss.localPort
                serverReady.countDown()
                ss.accept().use { sock ->
                    val input = sock.getInputStream()
                    val out = sock.getOutputStream()
                    val req = buildString {
                        var prev = 0
                        while (true) {
                            val b = input.read()
                            if (b < 0) break
                            append(b.toChar())
                            if (endsWith("\r\n\r\n")) break
                            prev = b
                        }
                    }
                    val key = Regex("""Sec-WebSocket-Key:\s*([^\r\n]+)""").find(req)!!.groupValues[1].trim()
                    val accept = LanStudioProtocol.computeWebSocketAcceptKey(key)
                    out.write(
                        ("HTTP/1.1 101 Switching Protocols\r\nUpgrade: websocket\r\nConnection: Upgrade\r\n" +
                            "Sec-WebSocket-Accept: $accept\r\n\r\n").toByteArray(StandardCharsets.US_ASCII)
                    )
                    out.flush()

                    val hello = LanStudioProtocol.encodeMessage(
                        LanStudioProtocol.LanMessage(type = LanStudioProtocol.MessageType.HELLO, nonce = nonce)
                    )
                    out.write(LanStudioProtocol.encodeWebSocketFrame(hello.toByteArray(), maskClient = false))
                    out.flush()

                    val authFrame = LanStudioProtocol.readWebSocketFrame(input)
                    val authMsg = LanStudioProtocol.decodeMessage(authFrame.text()).getOrThrow()
                    if (LanStudioProtocol.verifyAuthProof(pin, nonce, authMsg.authProof)) {
                        val ok = LanStudioProtocol.encodeMessage(
                            LanStudioProtocol.LanMessage(type = LanStudioProtocol.MessageType.AUTH_OK)
                        )
                        out.write(LanStudioProtocol.encodeWebSocketFrame(ok.toByteArray(), maskClient = false))
                        out.flush()
                        val cmdFrame = LanStudioProtocol.readWebSocketFrame(input)
                        val cmd = LanStudioProtocol.decodeMessage(cmdFrame.text()).getOrThrow()
                        serverSawAuthenticatedCommand =
                            cmd.type == LanStudioProtocol.MessageType.SET_PRESET && cmd.presetId == "competitive_gaming_fps"
                    }
                }
            }
        }

        assertTrue(serverReady.await(3, TimeUnit.SECONDS))
        Socket("127.0.0.1", serverPort).use { client ->
            val out = client.getOutputStream()
            val input = client.getInputStream()
            val wsKey = "dGhlIHNhbXBsZSBub25jZQ=="
            out.write(
                ("GET /equiliser-lan HTTP/1.1\r\nHost: 127.0.0.1:$serverPort\r\n" +
                    "Upgrade: websocket\r\nConnection: Upgrade\r\n" +
                    "Sec-WebSocket-Key: $wsKey\r\nSec-WebSocket-Version: 13\r\n\r\n").toByteArray(StandardCharsets.US_ASCII)
            )
            out.flush()

            val respHeaders = buildString {
                while (true) {
                    val b = input.read()
                    if (b < 0) break
                    append(b.toChar())
                    if (endsWith("\r\n\r\n")) break
                }
            }
            assertTrue(respHeaders.contains("101"))
            assertTrue(respHeaders.contains(LanStudioProtocol.computeWebSocketAcceptKey(wsKey)))

            val helloMsg = LanStudioProtocol.decodeMessage(LanStudioProtocol.readWebSocketFrame(input).text()).getOrThrow()
            val authMsg = LanStudioProtocol.LanMessage(
                type = LanStudioProtocol.MessageType.AUTH,
                nonce = helloMsg.nonce,
                authProof = LanStudioProtocol.computeAuthProof(pin, helloMsg.nonce!!)
            )
            out.write(LanStudioProtocol.encodeWebSocketFrame(LanStudioProtocol.encodeMessage(authMsg).toByteArray(), maskClient = true))
            out.flush()

            val reply = LanStudioProtocol.decodeMessage(LanStudioProtocol.readWebSocketFrame(input).text()).getOrThrow()
            assertEquals(LanStudioProtocol.MessageType.AUTH_OK, reply.type)

            val setPreset = LanStudioProtocol.LanMessage(
                type = LanStudioProtocol.MessageType.SET_PRESET,
                presetId = "competitive_gaming_fps"
            )
            out.write(LanStudioProtocol.encodeWebSocketFrame(LanStudioProtocol.encodeMessage(setPreset).toByteArray(), maskClient = true))
            out.flush()
        }
        serverThread.join(3000)
        assertTrue(serverSawAuthenticatedCommand)
    }

    // -------------------------------------------------------------------------
    // 2. QR CODE `.eqpro` ENCODE/DECODE & ISO/IEC 18004 MATRIX TESTS
    // -------------------------------------------------------------------------

    @Test
    fun qrEqPro_encodeDecodeRoundTrip_andPresetShareHelperIntegration() {
        val source = EqPreset(
            id = "custom_qr_test",
            name = "BGMI Footsteps Ultra",
            subtitle = "Crisp 2k-4k footsteps",
            category = "Custom",
            isBuiltIn = false,
            bands = DspConstants.ISO_FREQUENCIES.mapIndexed { idx, hz ->
                EqBandConfig(idx, hz, gainDb = listOf(-3.0f, -2.0f, -1.0f, 0.0f, 0.8f, 1.5f, 4.2f, 4.8f, 1.8f, 0.5f)[idx], qFactor = 1.41f)
            },
            preampDb = -2.0f,
            autoPreamp = true,
            bassBoostPercent = 20f,
            virtualizerPercent = 35f,
            volumeBoostDb = 2.5f,
            highPassHz = 65f,
            nightModeEnabled = true
        )

        val qrString = QrEqProCodec.encodePresetToQrString(source)
        assertTrue(qrString.startsWith("EQQR2:"))

        val decoded = QrEqProCodec.decodeQrStringToPreset(qrString).getOrThrow()
        assertEquals(source.name, decoded.name)
        assertEquals(source.preampDb, decoded.preampDb, 0.11f)
        assertEquals(source.bassBoostPercent, decoded.bassBoostPercent, 1.0f)
        assertEquals(source.virtualizerPercent, decoded.virtualizerPercent, 1.0f)
        assertEquals(source.highPassHz, decoded.highPassHz, 1.0f)
        assertEquals(source.nightModeEnabled, decoded.nightModeEnabled)
        for (i in 0 until 10) {
            assertEquals(source.bands[i].gainDb, decoded.bands[i].gainDb, 0.11f)
        }

        // Verify PresetShareHelper parses EQQR2 directly
        val imported = PresetShareHelper.parseIncomingPayload(qrString).getOrThrow()
        assertTrue(imported is IncomingImportPayload.SinglePreset)
        assertEquals(source.name, (imported as IncomingImportPayload.SinglePreset).preset.name)

        // Verify CRC-32 corruption rejection
        val tampered = qrString.dropLast(1) + if (qrString.last() == '0') '1' else '0'
        assertTrue(QrEqProCodec.decodeQrStringToPreset(tampered).isFailure)

        // Verify ISO/IEC 18004 QR Matrix builds valid square symbol with 7x7 top-left finder
        val matrix = QrMatrixGenerator.encode(qrString)
        assertTrue(matrix.size >= 21 && (matrix.size - 17) % 4 == 0)
        // Top-left 7x7 finder outer border is dark
        for (x in 0..6) {
            assertTrue(matrix.get(x, 0))
            assertTrue(matrix.get(x, 6))
        }
        assertTrue(matrix.get(3, 3)) // finder center dark
    }

    // -------------------------------------------------------------------------
    // 3. TASKER & SAMSUNG ROUTINES INTENT / DEEP-LINK TESTS
    // -------------------------------------------------------------------------

    @Test
    fun taskerIntents_parseAllActions_deepLinks_boundsAndRejectInvalid() {
        val presetById = TaskerCommandParser.parseFromRawExtras(
            action = TaskerCommandParser.ACTION_SET_PRESET,
            extras = mapOf(TaskerCommandParser.EXTRA_PRESET_ID to "competitive_gaming_fps")
        ).getOrThrow()
        assertEquals(AutomationCommand.SetPreset("competitive_gaming_fps"), presetById)

        val presetByName = TaskerCommandParser.parseFromRawExtras(
            action = TaskerCommandParser.ACTION_SET_PRESET,
            extras = mapOf(TaskerCommandParser.EXTRA_PRESET_NAME to BuiltInPresets.ALL.first().name)
        ).getOrThrow()
        assertEquals(AutomationCommand.SetPreset(BuiltInPresets.ALL.first().id), presetByName)

        val dspOff = TaskerCommandParser.parseFromRawExtras(
            action = TaskerCommandParser.ACTION_SET_DSP_ENABLED,
            extras = mapOf(TaskerCommandParser.EXTRA_ENABLED to "false")
        ).getOrThrow()
        assertEquals(AutomationCommand.SetDspEnabled(false), dspOff)

        val gamingClamped = TaskerCommandParser.parseFromRawExtras(
            action = TaskerCommandParser.ACTION_SET_GAMING_MODE,
            extras = mapOf(TaskerCommandParser.EXTRA_ENABLED to true, TaskerCommandParser.EXTRA_FOOTSTEP_BOOST_DB to 99f)
        ).getOrThrow() as AutomationCommand.SetGamingFpsMode
        assertTrue(gamingClamped.enabled)
        assertEquals(6.5f, gamingClamped.footstepBoostDb!!, 0.01f)

        val bassClamped = TaskerCommandParser.parseFromRawExtras(
            action = TaskerCommandParser.ACTION_SET_BASS_BOOST,
            extras = mapOf(TaskerCommandParser.EXTRA_PERCENT to 250f)
        ).getOrThrow() as AutomationCommand.SetBassBoost
        assertEquals(100f, bassClamped.percent, 0.01f)

        val boostClamped = TaskerCommandParser.parseFromRawExtras(
            action = TaskerCommandParser.ACTION_SET_VOLUME_BOOST,
            extras = mapOf(TaskerCommandParser.EXTRA_BOOST_DB to 40f)
        ).getOrThrow() as AutomationCommand.SetVolumeBoost
        assertEquals(DspConstants.MAX_VOLUME_BOOST_DB, boostClamped.boostDb, 0.01f)

        val aiMode = TaskerCommandParser.parseFromRawExtras(
            action = TaskerCommandParser.ACTION_SET_AI_MODE,
            extras = mapOf(TaskerCommandParser.EXTRA_AI_MODE to "AUTOPILOT")
        ).getOrThrow() as AutomationCommand.SetAiMode
        assertEquals(AiControlMode.AUTONOMOUS_AI_AUTOPILOT, aiMode.mode)

        val ambient = TaskerCommandParser.parseFromRawExtras(
            action = TaskerCommandParser.ACTION_SET_AMBIENT_MIXER,
            extras = mapOf(TaskerCommandParser.EXTRA_ENABLED to true, TaskerCommandParser.EXTRA_RAIN_LEVEL to 0.7f)
        ).getOrThrow() as AutomationCommand.SetAmbientMixer
        assertTrue(ambient.enabled)
        assertEquals(0.7f, ambient.rainLevel!!, 0.01f)

        // Deep-link URI for Samsung Routines & 1-Tap Home Shortcuts
        val deepLinkCar = TaskerCommandParser.parseDeepLinkUriString("eqpro://action/car?enabled=true").getOrThrow()
        assertEquals(AutomationCommand.SetCarMode(true), deepLinkCar)

        val deepLinkPreset = TaskerCommandParser.parseDeepLinkUriString(
            "eqpro://action/preset?preset_id=bollywood_hindi_vocals"
        ).getOrThrow()
        assertEquals(AutomationCommand.SetPreset("bollywood_hindi_vocals"), deepLinkPreset)

        // Unknown action rejected
        assertTrue(
            TaskerCommandParser.parseFromRawExtras("com.evil.ACTION_HACK", emptyMap()).isFailure
        )
    }

    // -------------------------------------------------------------------------
    // 4. DAILY POWER MODES, AMBIENT MIXER, EAR HEALTH, WATCH PARTY & CLOUD SYNC
    // -------------------------------------------------------------------------

    @Test
    fun dailyPowerModes_gamingFootstepsGunshotLimiter_andCarBluetoothDetection() {
        val gamingState = GamingFpsModeState(
            enabled = true,
            profile = GamingFpsGameProfile.BGMI,
            footstepBoostDb = 4.5f,
            gunshotLimiterEnabled = true,
            gunshotThresholdDbfs = -9.5f
        )
        val gamingMod = DailyPowerModesEngine.computeModifier(
            gaming = gamingState,
            car = CarModeState(enabled = false)
        )
        assertTrue(gamingMod.bandOffsetsDb[6] > 3.0f) // 2 kHz footsteps
        assertTrue(gamingMod.bandOffsetsDb[7] > 3.0f) // 4 kHz footsteps
        assertNotNull(gamingMod.overrideLimiterThresholdDbfs)
        assertTrue(gamingMod.overrideLimiterAttackMs!! <= 1.0f)
        assertTrue(DailyPowerModesEngine.computeGunshotSuppressionDb(-0.5f, gamingState) < -7.0f)

        assertTrue(DailyPowerModesEngine.isCarBluetoothDeviceName("Honda HandsFreeLink"))
        assertTrue(DailyPowerModesEngine.isCarBluetoothDeviceName("Maruti Suzuki Car Audio"))
        assertFalse(DailyPowerModesEngine.isCarBluetoothDeviceName("Apple AirPods Pro 2"))
        assertFalse(DailyPowerModesEngine.isCarBluetoothDeviceName("Sony WH-1000XM5"))

        val carMod = DailyPowerModesEngine.computeModifier(
            gaming = GamingFpsModeState(enabled = false),
            car = CarModeState(enabled = true, roadNoiseLevel = CarRoadNoiseLevel.HIGHWAY)
        )
        assertTrue(carMod.overrideHighPassHz >= 50f)
        assertTrue(carMod.bandOffsetsDb[6] > 1.5f) // Road-noise vocal clarity
    }

    @Test
    fun ambientMixer_synthesizesNonSilentFiniteStereoAndRespectsSleepFade() {
        val state = AmbientSoundMixerEngine.SynthState()
        val buf = ShortArray(512)
        val cfg = AmbientMixerState(
            enabled = true,
            masterLevel = 0.7f,
            rainLevel = 0.8f,
            brownNoiseLevel = 0.5f,
            vinylCrackleLevel = 0.4f
        )
        AmbientSoundMixerEngine.synthesizeStereoChunk(buf, cfg, fadeGainLinear = 1.0f, dspState = state)
        val energy = buf.sumOf { abs(it.toInt()) }
        assertTrue("Ambient mixer must produce audible stereo output", energy > 1000)

        val muted = ShortArray(512)
        AmbientSoundMixerEngine.synthesizeStereoChunk(
            muted,
            cfg,
            fadeGainLinear = 0.0f,
            dspState = AmbientSoundMixerEngine.SynthState()
        )
        assertEquals(0, muted.sumOf { abs(it.toInt()) })
    }

    @Test
    fun earHealth_whoNioshDoseMathAndRiskLevels() {
        val dose85 = EarHealthTracker.computeDoseIncrementPercent(85f, 480f)
        assertEquals(100f, dose85, 0.5f)

        val dose88 = EarHealthTracker.computeDoseIncrementPercent(88f, 240f)
        assertEquals(100f, dose88, 0.5f)

        val (riskHigh, banner) = EarHealthTracker.evaluateRiskLevel(dailyDosePercent = 80f, continuousHighMinutes = 50f, estimatedSplDbA = 89f)
        assertEquals(EarHealthRiskLevel.HIGH_FATIGUE, riskHigh)
        assertNotNull(banner)

        val (riskCrit, _) = EarHealthTracker.evaluateRiskLevel(dailyDosePercent = 105f, continuousHighMinutes = 10f, estimatedSplDbA = 82f)
        assertEquals(EarHealthRiskLevel.CRITICAL, riskCrit)
    }

    @Test
    fun silentWatchParty_packetCrc_clockSync_andJitterBufferReordering() {
        val pcm = ShortArray(16) { (it * 512).toShort() }
        val packet = WatchPartyProtocol.AudioPacket(
            sequence = 7,
            sampleRate = 48_000,
            channels = 2,
            ptsUs = 123_456L,
            pcm16 = pcm
        )
        val raw = WatchPartyProtocol.encodeAudioPacket(packet)
        val decoded = WatchPartyProtocol.decodeAudioPacket(raw, raw.size).getOrThrow()
        assertEquals(7, decoded.sequence)
        assertEquals(123_456L, decoded.ptsUs)
        assertArrayEquals(pcm, decoded.pcm16)

        // Flip a bit and verify CRC rejects it
        raw[raw.size - 1] = (raw[raw.size - 1].toInt() xor 0xFF).toByte()
        assertTrue(WatchPartyProtocol.decodeAudioPacket(raw, raw.size).isFailure)

        val sync = WatchPartyProtocol.computeClockSync(t1Us = 1000, t2Us = 2050, t3Us = 2060, t4Us = 1110)
        assertEquals(100L, sync.rttUs)
        assertEquals(1000L, sync.clockOffsetUs)

        // Out-of-order packets reordered by jitter buffer
        val jb = WatchPartyJitterBuffer(targetDepthPackets = 3)
        jb.push(packet.copy(sequence = 2, pcm16 = ShortArray(4) { 200 }))
        jb.push(packet.copy(sequence = 0, pcm16 = ShortArray(4) { 0 }))
        jb.push(packet.copy(sequence = 1, pcm16 = ShortArray(4) { 100 }))
        assertEquals(0.toShort(), jb.popNextFrame(4)!![0])
        assertEquals(100.toShort(), jb.popNextFrame(4)!![0])
        assertEquals(200.toShort(), jb.popNextFrame(4)!![0])
    }

    @Test
    fun encryptedCloudSync_aesGcmRoundTrip_wrongPassphraseRejection_andSsrfGuard() {
        val backup = """{"schema":"equiliser_backup_v2","activePresetId":"studio_reference"}"""
        val envelope = EncryptedCloudCrypto.encryptToEnvelopeJson(
            plaintextUtf8 = backup,
            passphrase = "equiliser-e2e-passphrase",
            platform = "android",
            deviceName = "Pixel Test"
        ).getOrThrow()

        val decrypted = EncryptedCloudCrypto.decryptEnvelopeJson(envelope, "equiliser-e2e-passphrase").getOrThrow()
        assertEquals(backup, decrypted)

        assertTrue(EncryptedCloudCrypto.decryptEnvelopeJson(envelope, "wrong-passphrase").isFailure)

        assertTrue(EncryptedCloudCrypto.validateHttpsEndpoint("https://api.github.com/gists").isSuccess)
        assertTrue(EncryptedCloudCrypto.validateHttpsEndpoint("http://api.github.com/gists").isFailure)
        assertTrue(EncryptedCloudCrypto.validateHttpsEndpoint("https://192.168.1.10/vault").isFailure)
        assertTrue(EncryptedCloudCrypto.validateHttpsEndpoint("https://localhost/vault").isFailure)
        assertTrue(EncryptedCloudCrypto.validateHttpsEndpoint("https://0.0.0.0/vault").isFailure)
        assertTrue(EncryptedCloudCrypto.validateHttpsEndpoint("https://100.64.0.1/vault").isFailure)
        assertTrue(EncryptedCloudCrypto.validateHttpsEndpoint("https://169.254.169.254/latest/meta-data").isFailure)
        assertTrue(EncryptedCloudCrypto.validateHttpsEndpoint("https://[::1]/vault").isFailure)
        assertTrue(EncryptedCloudCrypto.validateHttpsEndpoint("https://[::ffff:127.0.0.1]/vault").isFailure)
        assertTrue(EncryptedCloudCrypto.validateHttpsEndpoint("https://[fc00::1]/vault").isFailure)
        assertTrue(EncryptedCloudCrypto.validateHttpsEndpoint("https://2130706433/vault").isFailure)
        assertTrue(EncryptedCloudCrypto.validateHttpsEndpoint("https://0x7f000001/vault").isFailure)
        assertTrue(EncryptedCloudCrypto.validateHttpsEndpoint("https://user:pass@api.github.com/gists").isFailure)

        // Reject downgraded KDF iteration counts (< 100_000)
        val downgraded = envelope.replace("\"iterations\":120000", "\"iterations\":10000")
        assertTrue(EncryptedCloudCrypto.decryptEnvelopeJson(downgraded, "equiliser-e2e-passphrase").isFailure)
    }
}
