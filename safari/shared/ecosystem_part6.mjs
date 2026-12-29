/**
 * Equiliser Pro — Part 6 Safari Extension & Web Parity Module (ESM).
 * Pure Web-Crypto + portable JS implementation compatible with Safari Web Extension
 * and Node 20+ test runner (zero external packages).
 */

export const QR_EQPRO_PREFIX = "EQQR2:";
export const CLOUD_SYNC_SCHEMA = "EQSYNC2";
const WS_MAGIC_GUID = "258EAFA5-E914-47DA-95CA-C5AB0DC85B11";

// -----------------------------------------------------------------------------
// 1. Gaming FPS Footstep Boost & Car / Road-Noise Mode
// -----------------------------------------------------------------------------

export function computePowerModeModifier({ gaming = {}, car = {}, bike = {} } = {}) {
  const bandOffsetsDb = new Array(10).fill(0);
  let highPassOverrideHz = null;
  let gunshotLimiterActive = false;
  let limiterThresholdDbfs = -3.0;
  let limiterAttackMs = 5.0;

  if (gaming.enabled) {
    const boost = Math.min(Math.max(Number(gaming.footstepBoostDb ?? 4.2), 0), 6.5);
    const scale = boost / 4.2;
    const profile = String(gaming.profile || "BGMI").toUpperCase();
    const base = profile === "CODM"
      ? [-2.8, -1.6, -0.8, -0.4, 0.4, 1.8, 4.0, 4.6, 2.2, 0.8]
      : [-3.2, -2.0, -1.2, -0.5, 0.6, 1.4, 3.8, 4.4, 1.8, 0.4];
    for (let i = 0; i < 10; i++) bandOffsetsDb[i] += base[i] * scale;
    highPassOverrideHz = 65.0;
    if (gaming.gunshotLimiterEnabled !== false) {
      gunshotLimiterActive = true;
      limiterThresholdDbfs = Math.min(Math.max(Number(gaming.gunshotThresholdDbfs ?? -5.5), -12), -1);
      limiterAttackMs = 0.4;
    }
  }

  if (car.enabled) {
    const level = String(car.roadNoiseLevel || "HIGHWAY").toUpperCase();
    const roadScale = level === "CITY" ? 0.72
      : level === "METRO_TRANSIT" ? 1.18
      : level === "OPEN_CABIN" ? 1.28
      : 1.0;
    const curve = [-2.6, 2.8, 2.0, -1.8, 0.5, 2.2, 3.4, 3.0, 1.8, 0.8];
    for (let i = 0; i < 10; i++) bandOffsetsDb[i] += curve[i] * roadScale;
    const carHpf = level === "CITY" ? 42.0
      : level === "METRO_TRANSIT" ? 78.0
      : level === "OPEN_CABIN" ? 60.0
      : 52.0;
    highPassOverrideHz = highPassOverrideHz == null ? carHpf : Math.max(highPassOverrideHz, carHpf);
  }

  if (bike.enabled) {
    const windHpf = Math.min(Math.max(Number(bike.windNoiseHpfHz ?? 115), 80), 160);
    const vocalBoost = Math.min(Math.max(Number(bike.helmetVocalBoostDb ?? 2.8), 0), 5.0);
    const awareness = Boolean(bike.ambientAwarenessPassThrough);
    const bikeCurve = [
      -3.8,
      -2.4,
      -1.0,
      -0.4,
      0.5,
      vocalBoost * 0.65,
      vocalBoost,
      vocalBoost * 0.75 + (awareness ? 1.2 : 0),
      awareness ? 1.5 : 0.4,
      awareness ? 0.8 : -0.3
    ];
    for (let i = 0; i < 10; i++) bandOffsetsDb[i] += bikeCurve[i];
    highPassOverrideHz = highPassOverrideHz == null ? windHpf : Math.max(highPassOverrideHz, windHpf);
  }

  for (let i = 0; i < 10; i++) {
    bandOffsetsDb[i] = Math.round(Math.min(Math.max(bandOffsetsDb[i], -6.5), 6.5) * 100) / 100;
  }
  return { bandOffsetsDb, highPassOverrideHz, gunshotLimiterActive, limiterThresholdDbfs, limiterAttackMs };
}

// -----------------------------------------------------------------------------
// 2. Ear Health WHO / NIOSH Exposure Math & Safety Lock
// -----------------------------------------------------------------------------

export function computeWhoDoseIncrementPercent(splDbA, deltaSeconds) {
  if (splDbA < 75.0 || deltaSeconds <= 0) return 0.0;
  const allowedSeconds = 28800.0 * Math.pow(2.0, (85.0 - splDbA) / 3.0);
  if (allowedSeconds <= 1.0) return 100.0;
  return (deltaSeconds / allowedSeconds) * 100.0;
}

export function estimateSplDbA(rmsNorm, volumeBoostPercent = 100) {
  const safeRms = Math.max(1e-5, Math.min(1.0, Number(rmsNorm) || 0));
  const boostDb = 20 * Math.log10(Math.max(100, Math.min(200, Number(volumeBoostPercent) || 100)) / 100);
  const spl = 94.0 + 20 * Math.log10(safeRms) + boostDb;
  return Math.round(Math.max(35.0, Math.min(110.0, spl)) * 10) / 10;
}

export function enforceEarHealthSafetyLock(volumeBoostPercent, earHealth = {}) {
  const boost = Math.max(100, Math.min(200, Math.round(Number(volumeBoostPercent) || 100)));
  if (!earHealth?.maxDbLockEnabled) return { effectiveBoostPercent: boost, clampedByLock: false };
  const limitDb = Math.max(70, Math.min(95, Number(earHealth.maxDbLimit ?? 85)));
  const maxAllowedBoost = limitDb <= 80 ? 100 : limitDb <= 85 ? 115 : Math.min(140, Math.round(100 + (limitDb - 80) * 4));
  const effectiveBoostPercent = Math.min(boost, maxAllowedBoost);
  return { effectiveBoostPercent, clampedByLock: effectiveBoostPercent < boost };
}

// -----------------------------------------------------------------------------
// 3. LAN Studio Protocol (WebCrypto HMAC-SHA256 & RFC 6455 Accept Key)
// -----------------------------------------------------------------------------

export function isLocalLanHost(host) {
  if (!host || typeof host !== "string") return false;
  const h = host.trim().toLowerCase();
  if (h === "localhost" || h === "127.0.0.1" || h === "::1" || h.endsWith(".local")) return true;
  const parts = h.split(".").map((p) => Number(p));
  if (parts.length !== 4 || parts.some((n) => !Number.isInteger(n) || n < 0 || n > 255)) return false;
  if (parts[0] === 10 || parts[0] === 127) return true;
  if (parts[0] === 192 && parts[1] === 168) return true;
  if (parts[0] === 169 && parts[1] === 254) return true;
  if (parts[0] === 172 && parts[1] >= 16 && parts[1] <= 31) return true;
  return false;
}

export async function computeWebSocketAcceptKeyAsync(clientKey) {
  const bytes = new TextEncoder().encode(String(clientKey || "").trim() + WS_MAGIC_GUID);
  const digest = new Uint8Array(await globalThis.crypto.subtle.digest("SHA-1", bytes));
  return bytesToBase64(digest);
}

export async function computeLanAuthProofAsync(pin, nonce) {
  const enc = new TextEncoder();
  const key = await globalThis.crypto.subtle.importKey(
    "raw",
    enc.encode(String(pin || "")),
    { name: "HMAC", hash: "SHA-256" },
    false,
    ["sign"]
  );
  const sig = new Uint8Array(await globalThis.crypto.subtle.sign("HMAC", key, enc.encode(String(nonce || ""))));
  return Array.from(sig).map((b) => b.toString(16).padStart(2, "0")).join("");
}

export async function verifyLanAuthProofAsync(pin, nonce, candidateHex) {
  if (!pin || !nonce || !candidateHex) return false;
  const expected = await computeLanAuthProofAsync(pin, nonce);
  const cand = String(candidateHex).toLowerCase();
  if (expected.length !== cand.length) return false;
  let diff = 0;
  for (let i = 0; i < expected.length; i++) diff |= expected.charCodeAt(i) ^ cand.charCodeAt(i);
  return diff === 0;
}

// -----------------------------------------------------------------------------
// 4. QR Code Preset Sharing (.eqpro v2 EQQR2 using Web CompressionStream)
// -----------------------------------------------------------------------------

export function crc32Bytes(bytes) {
  let crc = 0xffffffff;
  for (let i = 0; i < bytes.length; i++) {
    crc ^= bytes[i];
    for (let bit = 0; bit < 8; bit++) {
      crc = (crc >>> 1) ^ (0xedb88320 & (-(crc & 1)));
    }
  }
  return (crc ^ 0xffffffff) >>> 0;
}

function bytesToBase64(bytes) {
  if (typeof Buffer !== "undefined") return Buffer.from(bytes).toString("base64");
  let bin = "";
  for (let i = 0; i < bytes.length; i++) bin += String.fromCharCode(bytes[i]);
  return btoa(bin);
}

function base64ToBytes(b64) {
  if (typeof Buffer !== "undefined") return new Uint8Array(Buffer.from(b64, "base64"));
  const bin = atob(b64);
  const out = new Uint8Array(bin.length);
  for (let i = 0; i < bin.length; i++) out[i] = bin.charCodeAt(i);
  return out;
}

function bytesToBase64Url(bytes) {
  return bytesToBase64(bytes).replace(/\+/g, "-").replace(/\//g, "_").replace(/=+$/g, "");
}

function base64UrlToBytes(b64url) {
  let s = String(b64url).replace(/-/g, "+").replace(/_/g, "/");
  while (s.length % 4 !== 0) s += "=";
  return base64ToBytes(s);
}

async function rawDeflateBytes(bytes) {
  const cs = new CompressionStream("deflate-raw");
  const writer = cs.writable.getWriter();
  writer.write(bytes);
  writer.close();
  const ab = await new Response(cs.readable).arrayBuffer();
  return new Uint8Array(ab);
}

async function rawInflateBytes(bytes) {
  const ds = new DecompressionStream("deflate-raw");
  const writer = ds.writable.getWriter();
  writer.write(bytes);
  writer.close();
  const ab = await new Response(ds.readable).arrayBuffer();
  return new Uint8Array(ab);
}

export async function encodePresetToQrStringAsync(preset) {
  const gains = [];
  for (let i = 0; i < 10; i++) {
    const raw = Array.isArray(preset.bands) ? preset.bands[i]?.gainDb : preset.gainsDb?.[i];
    gains.push(Math.round(Math.min(Math.max(Number(raw) || 0, -15), 15) * 10));
  }
  const payload = {
    v: 2,
    n: String(preset.name || "Custom Preset").slice(0, 48),
    s: String(preset.subtitle || "").slice(0, 64),
    g: gains,
    p: Math.round(Math.min(Math.max(Number(preset.preampDb) || 0, -15), 15) * 10),
    b: Math.round(Math.min(Math.max(Number(preset.bassBoostPercent) || 0, 0), 100)),
    r: Math.round(Math.min(Math.max(Number(preset.virtualizerPercent) || 0, 0), 100))
  };
  if (preset.autoEqProfileId) payload.a = String(preset.autoEqProfileId);
  const deflated = await rawDeflateBytes(new TextEncoder().encode(JSON.stringify(payload)));
  const b64url = bytesToBase64Url(deflated);
  const checksum = crc32Bytes(deflated).toString(16).padStart(8, "0");
  return `${QR_EQPRO_PREFIX}${b64url}.${checksum}`;
}

export async function decodeQrStringToPresetAsync(qrString) {
  const trimmed = String(qrString || "").trim();
  if (!trimmed.startsWith(QR_EQPRO_PREFIX)) throw new Error("Missing EQQR2 prefix");
  const body = trimmed.slice(QR_EQPRO_PREFIX.length);
  const dot = body.lastIndexOf(".");
  if (dot <= 0) throw new Error("Missing CRC32 suffix");
  const deflated = base64UrlToBytes(body.slice(0, dot));
  const givenCrc = body.slice(dot + 1).toLowerCase();
  const actualCrc = crc32Bytes(deflated).toString(16).padStart(8, "0");
  if (givenCrc !== actualCrc) throw new Error("QR preset checksum mismatch");
  const inflated = await rawInflateBytes(deflated);
  const parsed = JSON.parse(new TextDecoder().decode(inflated));
  const freqs = [32, 64, 125, 250, 500, 1000, 2000, 4000, 8000, 16000];
  return {
    name: String(parsed.n || "QR Preset").slice(0, 48),
    subtitle: String(parsed.s || "Imported via QR").slice(0, 64),
    bands: freqs.map((f, i) => ({
      frequencyHz: f,
      gainDb: Math.min(Math.max((Number(parsed.g?.[i]) || 0) / 10, -15), 15),
      qFactor: 1.41
    })),
    preampDb: Math.min(Math.max((Number(parsed.p) || 0) / 10, -15), 15),
    bassBoostPercent: Math.min(Math.max(Number(parsed.b) || 0, 0), 100),
    virtualizerPercent: Math.min(Math.max(Number(parsed.r) || 0, 0), 100),
    autoEqProfileId: parsed.a || null
  };
}

// -----------------------------------------------------------------------------
// 5. Watch Party Clock Sync & Encrypted Cross-Platform Cloud Sync (WebCrypto)
// -----------------------------------------------------------------------------

export function computeWatchPartyClockSync(t1, t2, t3, t4) {
  const rttUs = Math.max(0, (t4 - t1) - (t3 - t2));
  const offsetUs = Math.trunc(((t2 - t1) + (t3 - t4)) / 2);
  return { offsetUs, rttUs };
}

export async function encryptCloudBackupEnvelopeAsync(plaintextUtf8, passphrase, deviceName = "Safari") {
  if (!passphrase || String(passphrase).length < 6) {
    throw new Error("Passphrase must be at least 6 characters");
  }
  const salt = globalThis.crypto.getRandomValues(new Uint8Array(16));
  const iv = globalThis.crypto.getRandomValues(new Uint8Array(12));
  const iterations = 120000;
  const keyMaterial = await globalThis.crypto.subtle.importKey(
    "raw",
    new TextEncoder().encode(String(passphrase)),
    "PBKDF2",
    false,
    ["deriveKey"]
  );
  const aesKey = await globalThis.crypto.subtle.deriveKey(
    { name: "PBKDF2", salt, iterations, hash: "SHA-256" },
    keyMaterial,
    { name: "AES-GCM", length: 256 },
    false,
    ["encrypt"]
  );
  const cipherAndTag = new Uint8Array(
    await globalThis.crypto.subtle.encrypt({ name: "AES-GCM", iv }, aesKey, new TextEncoder().encode(String(plaintextUtf8)))
  );
  return JSON.stringify({
    schema: CLOUD_SYNC_SCHEMA,
    kdf: "PBKDF2-HMAC-SHA256",
    iterations,
    saltB64: bytesToBase64(salt),
    ivB64: bytesToBase64(iv),
    cipherB64: bytesToBase64(cipherAndTag),
    updatedAtEpochMs: Date.now(),
    platform: "safari",
    deviceName
  });
}

export async function decryptCloudBackupEnvelopeAsync(envelopeJson, passphrase) {
  const env = JSON.parse(String(envelopeJson || ""));
  if (env.schema !== CLOUD_SYNC_SCHEMA) throw new Error("Unsupported envelope schema");
  const salt = base64ToBytes(env.saltB64);
  const iv = base64ToBytes(env.ivB64);
  const cipherAndTag = base64ToBytes(env.cipherB64);
  const keyMaterial = await globalThis.crypto.subtle.importKey(
    "raw",
    new TextEncoder().encode(String(passphrase || "")),
    "PBKDF2",
    false,
    ["deriveKey"]
  );
  const aesKey = await globalThis.crypto.subtle.deriveKey(
    { name: "PBKDF2", salt, iterations: Math.max(Number(env.iterations) || 120000, 10000), hash: "SHA-256" },
    keyMaterial,
    { name: "AES-GCM", length: 256 },
    false,
    ["decrypt"]
  );
  const plain = await globalThis.crypto.subtle.decrypt({ name: "AES-GCM", iv }, aesKey, cipherAndTag);
  return new TextDecoder().decode(plain);
}
