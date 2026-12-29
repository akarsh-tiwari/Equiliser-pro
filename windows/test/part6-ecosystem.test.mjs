import assert from "node:assert/strict";
import net from "node:net";
import test from "node:test";
import {
  LanStudioServer,
  LiveCommunityHubClient,
  WatchPartyJitterBuffer,
  computeGunshotSuppressionDb,
  computeLanAuthProof,
  computePowerModeModifier,
  computeWatchPartyClockSync,
  computeWebSocketAcceptKey,
  computeWhoDoseIncrementPercent,
  decodeQrStringToPreset,
  decodeWatchPartyPacket,
  decodeWebSocketFrame,
  decryptCloudBackupEnvelope,
  encodePresetToQrString,
  encodeWatchPartyPacket,
  encodeWebSocketFrame,
  encryptCloudBackupEnvelope,
  enforceEarHealthSafetyLock,
  isCarBluetoothName,
  isLocalLanHost,
  synthesizeAmbientStereoChunk,
  validateSecureHttpsSyncUrl,
  verifyLanAuthProof
} from "../src/shared/ecosystem-part6.mjs";

test("Part 6 Windows: Gaming FPS footstep boost, gunshot limiter & Car BT detection", () => {
  const mod = computePowerModeModifier({
    gaming: { enabled: true, profile: "BGMI", footstepBoostDb: 4.5, gunshotLimiterEnabled: true, gunshotThresholdDbfs: -6.0 }
  });
  assert.equal(mod.gunshotLimiterActive, true);
  assert.ok(mod.bandOffsetsDb[6] > 3.0);
  assert.ok(mod.bandOffsetsDb[7] > 3.5);
  assert.ok(mod.limiterAttackMs < 1.0);
  assert.ok(computeGunshotSuppressionDb(-0.5, -6.0) < -4.0);

  assert.equal(isCarBluetoothName("Honda HandsFreeLink"), true);
  assert.equal(isCarBluetoothName("Sony WH-1000XM5"), false);
  assert.equal(isCarBluetoothName("Apple AirPods Pro 2"), false);
});

test("Part 6 Windows: Procedural Ambient Mixer & WHO/NIOSH Ear Health dose", () => {
  const stereo = synthesizeAmbientStereoChunk(256, {
    enabled: true,
    masterLevel: 0.6,
    rainLevel: 0.7,
    brownNoiseLevel: 0.5,
    vinylCrackleLevel: 0.3
  });
  let energy = 0;
  for (let i = 0; i < stereo.length; i++) {
    assert.ok(Number.isFinite(stereo[i]) && Math.abs(stereo[i]) <= 1.0);
    energy += Math.abs(stereo[i]);
  }
  assert.ok(energy > 0.1);

  assert.ok(Math.abs(computeWhoDoseIncrementPercent(85.0, 28800) - 100.0) < 0.5);
  assert.equal(enforceEarHealthSafetyLock(8.5, true, 3.5), 3.5);
});

test("Part 6 Windows: QR .eqpro v2 (EQQR2) encode/decode round-trip and CRC rejection", () => {
  const qr = encodePresetToQrString({
    name: "CODM Tactical",
    subtitle: "Crisp footsteps",
    gainsDb: [-2.5, -1.5, 0, 0.5, 1.0, 2.0, 4.2, 4.6, 2.0, 0.5],
    preampDb: -1.5,
    bassBoostPercent: 18,
    virtualizerPercent: 30,
    autoEqProfileId: "sony_wh1000xm5"
  });
  assert.ok(qr.startsWith("EQQR2:"));
  const decoded = decodeQrStringToPreset(qr);
  assert.equal(decoded.name, "CODM Tactical");
  assert.equal(decoded.bands.length, 10);
  assert.ok(Math.abs(decoded.bands[6].gainDb - 4.2) < 0.11);
  assert.equal(decoded.autoEqProfileId, "sony_wh1000xm5");

  const corrupted = qr.slice(0, -1) + (qr.endsWith("a") ? "b" : "a");
  assert.throws(() => decodeQrStringToPreset(corrupted));
});

test("Part 6 Windows: LAN Studio RFC 6455 WebSocket Server & HMAC-SHA256 live loopback", async () => {
  assert.equal(computeWebSocketAcceptKey("dGhlIHNhbXBsZSBub25jZQ=="), "s3pPLMBiTxaQ9kYGzzhZRbK+xOo=");
  const proof = computeLanAuthProof("123456", "nonce42");
  assert.equal(verifyLanAuthProof("123456", "nonce42", proof), true);
  assert.equal(verifyLanAuthProof("000000", "nonce42", proof), false);
  assert.equal(isLocalLanHost("192.168.1.20"), true);
  assert.equal(isLocalLanHost("8.8.8.8"), false);

  let receivedPreset = null;
  const srv = new LanStudioServer({
    getSnapshot: () => ({ activePresetId: "studio_reference", dspEnabled: true, bassBoostPercent: 10, preampDb: 0, bands: [] }),
    exportBackupJson: () => JSON.stringify({ schema: "equiliser_backup_v2" }),
    onCommand: (msg) => {
      if (msg.type === "SET_PRESET") receivedPreset = msg.presetId;
    }
  });
  const { port, pin } = await srv.start(0, "127.0.0.1");

  try {
    await new Promise((resolve, reject) => {
      const sock = net.createConnection({ host: "127.0.0.1", port });
      let phase = "http";
      let buf = Buffer.alloc(0);

      sock.on("connect", () => {
        sock.write(
          "GET /equiliser-lan HTTP/1.1\r\n" +
          `Host: 127.0.0.1:${port}\r\n` +
          "Upgrade: websocket\r\n" +
          "Connection: Upgrade\r\n" +
          "Sec-WebSocket-Key: dGhlIHNhbXBsZSBub25jZQ==\r\n" +
          "Sec-WebSocket-Version: 13\r\n\r\n"
        );
      });

      sock.on("data", (chunk) => {
        buf = Buffer.concat([buf, chunk]);
        if (phase === "http") {
          const idx = buf.indexOf("\r\n\r\n");
          if (idx < 0) return;
          const headers = buf.subarray(0, idx).toString("latin1");
          assert.ok(headers.includes("101"));
          buf = buf.subarray(idx + 4);
          phase = "ws";
        }
        while (phase === "ws") {
          const frame = decodeWebSocketFrame(buf);
          if (!frame) break;
          buf = buf.subarray(frame.totalLength);
          const msg = JSON.parse(frame.payload.toString("utf8"));
          if (msg.type === "HELLO") {
            const auth = { type: "AUTH", nonce: msg.nonce, authProof: computeLanAuthProof(pin, msg.nonce) };
            sock.write(encodeWebSocketFrame(JSON.stringify(auth), { maskClient: true }));
          } else if (msg.type === "AUTH_OK") {
            sock.write(encodeWebSocketFrame(JSON.stringify({ type: "SET_PRESET", presetId: "competitive_gaming_fps" }), { maskClient: true }));
            sock.write(encodeWebSocketFrame(JSON.stringify({ type: "PING" }), { maskClient: true }));
          } else if (msg.type === "PONG") {
            sock.end();
            resolve();
          }
        }
      });
      sock.on("error", reject);
    });
    assert.equal(receivedPreset, "competitive_gaming_fps");
  } finally {
    await srv.stop();
  }
});

test("Part 6 Windows: Watch Party UDP packet CRC, jitter buffer & Encrypted Cloud Sync + Live Community Hub", async () => {
  const pcm = new Int16Array([100, -100, 200, -200]);
  const encoded = encodeWatchPartyPacket({ sequence: 5, sampleRate: 48000, channels: 2, ptsUs: 50000n, pcm16: pcm });
  const decoded = decodeWatchPartyPacket(encoded);
  assert.equal(decoded.sequence, 5);
  assert.deepEqual(Array.from(decoded.pcm16), [100, -100, 200, -200]);
  encoded[encoded.length - 1] ^= 0xff;
  assert.throws(() => decodeWatchPartyPacket(encoded));

  const sync = computeWatchPartyClockSync(1000, 2050, 2060, 1110);
  assert.equal(sync.rttUs, 100);
  assert.equal(sync.offsetUs, 1000);

  const jb = new WatchPartyJitterBuffer(2, 8);
  jb.push({ sequence: 1, pcm16: new Int16Array([11]) });
  jb.push({ sequence: 0, pcm16: new Int16Array([10]) });
  assert.equal(jb.popNext(1)[0], 10);
  assert.equal(jb.popNext(1)[0], 11);

  const plain = JSON.stringify({ activePresetId: "studio_reference", version: 2 });
  const env = encryptCloudBackupEnvelope(plain, "studio-passphrase-123");
  assert.equal(decryptCloudBackupEnvelope(env, "studio-passphrase-123"), plain);
  assert.throws(() => decryptCloudBackupEnvelope(env, "wrong-passphrase"));
  assert.equal(validateSecureHttpsSyncUrl("https://api.github.com/gists"), true);
  assert.equal(validateSecureHttpsSyncUrl("http://api.github.com/gists"), false);
  assert.equal(validateSecureHttpsSyncUrl("https://192.168.1.5/sync"), false);

  const calls = [];
  const hub = new LiveCommunityHubClient({
    baseUrl: "https://community.equiliser.example/api/v1",
    bearerToken: "tok_test",
    fetchImpl: async (url, opts) => {
      calls.push({ url, opts });
      return { ok: true };
    }
  });
  hub.queueAction({ kind: "upvote", presetId: "preset_01", payload: { upvoted: true } });
  const flush = await hub.flushQueue();
  assert.equal(flush.synced, 1);
  assert.equal(flush.remaining, 0);
  assert.equal(calls.length, 1);
});

test("Part 6 Windows: Metro Transit, Bike Mode wind-noise HPF, Studio Obsidian & studioSpatialFx config parity", async () => {
  const metro = computePowerModeModifier({
    car: { enabled: true, roadNoiseLevel: "METRO_TRANSIT", cabinPunchEnabled: true }
  });
  assert.equal(metro.highPassOverrideHz, 78.0);
  assert.ok(metro.statusTag.includes("CAR:METRO_TRANSIT"));

  const bike = computePowerModeModifier({
    bike: { enabled: true, windNoiseHpfHz: 130, helmetVocalBoostDb: 4.0, ambientAwarenessPassThrough: true }
  });
  assert.equal(bike.highPassOverrideHz, 130.0);
  assert.ok(bike.bandOffsetsDb[0] < -3.0);
  assert.ok(bike.bandOffsetsDb[6] > 3.0);
  assert.ok(bike.statusTag.includes("BIKE:130Hz"));

  const { APP_BACKGROUND_THEMES, sanitizeWindowsConfig } = await import("../src/shared/dsp-core.mjs");
  assert.ok(APP_BACKGROUND_THEMES.some((t) => t.id === "STUDIO_OBSIDIAN"));

  const sanitized = sanitizeWindowsConfig({
    backgroundTheme: "STUDIO_OBSIDIAN",
    aiControlMode: "HYBRID_GUIDED_AI",
    bikeMode: { enabled: true, windNoiseHpfHz: 125, helmetVocalBoostDb: 4.5 },
    carMode: { enabled: true, roadNoiseLevel: "METRO_TRANSIT" },
    studioSpatialFx: {
      dynamicEqEnabled: true,
      dynamicEqThresholdDb: -16,
      midSideEqEnabled: true,
      midGainDb: 2.5,
      sideGainDb: -1.5,
      firConvolverEnabled: true,
      phaseMode: "LINEAR_PHASE_FFT",
      useCoreDspV2: true
    }
  });
  assert.equal(sanitized.backgroundTheme, "STUDIO_OBSIDIAN");
  assert.equal(sanitized.aiControlMode, "HYBRID_GUIDED_AI");
  assert.equal(sanitized.bikeMode.windNoiseHpfHz, 125);
  assert.equal(sanitized.carMode.roadNoiseLevel, "METRO_TRANSIT");
  assert.equal(sanitized.studioSpatialFx.dynamicEqEnabled, true);
  assert.equal(sanitized.studioSpatialFx.phaseMode, "LINEAR_PHASE_FFT");

  const { hasCompleteTranslationParity } = await import("../src/shared/i18n.mjs");
  assert.equal(hasCompleteTranslationParity(), true);
});
