import assert from "node:assert/strict";
import test from "node:test";
import {
  computeLanAuthProofAsync,
  computePowerModeModifier,
  computeWatchPartyClockSync,
  computeWebSocketAcceptKeyAsync,
  computeWhoDoseIncrementPercent,
  decodeQrStringToPresetAsync,
  decryptCloudBackupEnvelopeAsync,
  encodePresetToQrStringAsync,
  encryptCloudBackupEnvelopeAsync,
  enforceEarHealthSafetyLock,
  estimateSplDbA,
  isLocalLanHost,
  verifyLanAuthProofAsync
} from "../shared/ecosystem_part6.mjs";
import { BACKGROUND_THEMES, sanitizeConfig } from "../shared/dsp_core.mjs";
import { hasCompleteTranslationParity } from "../shared/i18n.mjs";

test("Part 6 Safari: Gaming FPS, Car/Metro, Bike Mode & Ear Health math", () => {
  const mod = computePowerModeModifier({
    gaming: { enabled: true, profile: "BGMI", footstepBoostDb: 4.5, gunshotLimiterEnabled: true }
  });
  assert.equal(mod.gunshotLimiterActive, true);
  assert.ok(mod.bandOffsetsDb[6] > 3.0);
  assert.ok(mod.bandOffsetsDb[7] > 3.5);
  assert.ok(Math.abs(computeWhoDoseIncrementPercent(85.0, 28800) - 100.0) < 0.5);

  const metro = computePowerModeModifier({ car: { enabled: true, roadNoiseLevel: "METRO_TRANSIT" } });
  assert.equal(metro.highPassOverrideHz, 78.0);
  assert.ok(metro.bandOffsetsDb[6] > 3.5);

  const bike = computePowerModeModifier({
    bike: { enabled: true, windNoiseHpfHz: 125, ambientAwarenessPassThrough: true, helmetVocalBoostDb: 3.4 }
  });
  assert.equal(bike.highPassOverrideHz, 125);
  assert.ok(bike.bandOffsetsDb[0] < -3.0);
  assert.ok(bike.bandOffsetsDb[6] >= 3.0);

  const spl = estimateSplDbA(0.25, 100);
  assert.ok(spl > 75 && spl < 90);
  const lock = enforceEarHealthSafetyLock(180, { maxDbLockEnabled: true, maxDbLimit: 80 });
  assert.equal(lock.effectiveBoostPercent, 100);
  assert.equal(lock.clampedByLock, true);
});

test("Part 6 Safari: STUDIO_OBSIDIAN theme, Studio FX sanitization & i18n parity", () => {
  assert.ok(BACKGROUND_THEMES.some((t) => t.key === "STUDIO_OBSIDIAN"));
  const cfg = sanitizeConfig({
    backgroundTheme: "STUDIO_OBSIDIAN",
    aiControlMode: "HYBRID_GUIDED_AI",
    studioSpatialFx: { dynamicEqEnabled: true, midGainDb: 99, sideGainDb: -99, convolverPreset: "CONCERT_HALL" },
    bikeMode: { enabled: true, windNoiseHpfHz: 999 }
  });
  assert.equal(cfg.backgroundTheme, "STUDIO_OBSIDIAN");
  assert.equal(cfg.aiControlMode, "HYBRID_GUIDED_AI");
  assert.equal(cfg.studioSpatialFx.dynamicEqEnabled, true);
  assert.equal(cfg.studioSpatialFx.midGainDb, 6);
  assert.equal(cfg.studioSpatialFx.sideGainDb, -6);
  assert.equal(cfg.studioSpatialFx.convolverPreset, "CONCERT_HALL");
  assert.equal(cfg.bikeMode.windNoiseHpfHz, 160);
  assert.equal(hasCompleteTranslationParity(), true);
});

test("Part 6 Safari: LAN Studio WebSocket RFC 6455 & HMAC-SHA256", async () => {
  const accept = await computeWebSocketAcceptKeyAsync("dGhlIHNhbXBsZSBub25jZQ==");
  assert.equal(accept, "s3pPLMBiTxaQ9kYGzzhZRbK+xOo=");
  const proof = await computeLanAuthProofAsync("654321", "safari_nonce");
  assert.equal(await verifyLanAuthProofAsync("654321", "safari_nonce", proof), true);
  assert.equal(await verifyLanAuthProofAsync("000000", "safari_nonce", proof), false);
  assert.equal(isLocalLanHost("192.168.0.15"), true);
  assert.equal(isLocalLanHost("1.1.1.1"), false);
});

test("Part 6 Safari: QR .eqpro v2 (EQQR2) encode/decode round-trip and CRC rejection", async () => {
  const qr = await encodePresetToQrStringAsync({
    name: "Safari Studio",
    subtitle: "Web parity",
    gainsDb: [1.0, 2.0, 0.5, -1.0, 0.0, 1.5, 3.0, 2.5, 1.0, 0.5],
    preampDb: -1.0,
    bassBoostPercent: 25,
    virtualizerPercent: 20
  });
  assert.ok(qr.startsWith("EQQR2:"));
  const decoded = await decodeQrStringToPresetAsync(qr);
  assert.equal(decoded.name, "Safari Studio");
  assert.equal(decoded.bands.length, 10);
  assert.ok(Math.abs(decoded.bands[6].gainDb - 3.0) < 0.11);

  const tampered = qr.slice(0, -1) + (qr.endsWith("0") ? "1" : "0");
  await assert.rejects(() => decodeQrStringToPresetAsync(tampered));
});

test("Part 6 Safari: Watch Party NTP clock sync & WebCrypto AES-256-GCM cloud sync", async () => {
  const sync = computeWatchPartyClockSync(1000, 2050, 2060, 1110);
  assert.equal(sync.rttUs, 100);
  assert.equal(sync.offsetUs, 1000);

  const secret = JSON.stringify({ preset: "studio_reference", version: 2 });
  const env = await encryptCloudBackupEnvelopeAsync(secret, "safari-e2e-key");
  assert.equal(await decryptCloudBackupEnvelopeAsync(env, "safari-e2e-key"), secret);
  await assert.rejects(() => decryptCloudBackupEnvelopeAsync(env, "wrong-key"));
});
