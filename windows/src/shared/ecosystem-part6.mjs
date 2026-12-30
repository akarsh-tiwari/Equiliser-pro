/**
 * Equiliser Pro — Part 6 Cross-Platform Power Modes & Ecosystem Module (Windows / Node ESM).
 * Zero external npm dependencies (uses only Node built-ins: node:crypto, node:http, node:zlib).
 *
 * Includes:
 * 1. Gaming FPS Footstep Boost & Ultra-Fast Gunshot Limiter + Car / Road-Noise Mode
 * 2. Procedural Ambient Focus / Sleep Sound Mixer (Rain / Brown Noise / Vinyl Crackle)
 * 3. WHO/NIOSH Safe Listening & Ear Health Exposure Tracker + Max-dB Safety Lock
 * 4. Zero-Cloud LAN Studio Remote (RFC 6455 WebSocket + HMAC-SHA256 PIN + Wi-Fi Backup/Restore)
 * 5. Dual-Device "Silent Watch Party" UDP Audio Packet Codec + NTP Clock Sync + Jitter Buffer
 * 6. QR Code Preset Sharing (.eqpro v2 EQQR2 deflated + IEEE CRC-32)
 * 7. Zero-Knowledge Encrypted Cross-Platform Cloud Sync (PBKDF2-HMAC-SHA256 + AES-256-GCM EQSYNC2)
 *    & Live Community Hub Backend Sync Client Abstraction
 */

import crypto from "node:crypto";
import http from "node:http";
import zlib from "node:zlib";

// -----------------------------------------------------------------------------
// 1. Gaming FPS Mode & Car / Road-Noise Mode
// -----------------------------------------------------------------------------

const CAR_BT_KEYWORDS = [
  "car", "carplay", "android auto", "sync", "uconnect", "myford",
  "handsfreelink", "honda", "toyota", "hyundai", "kia", "suzuki",
  "maruti", "tata", "mahindra", "bmw", "audi", "mercedes", "volkswagen",
  "tesla", "kenwood", "pioneer", "alpine", "jvc", "head unit", "carkit"
];

const EARBUD_KEYWORDS = [
  "airpods", "buds", "ear", "wh-1000", "wf-1000", "qc", "momentum",
  "headphone", "headset", "iem", "neckband", "earphone"
];

export function isCarBluetoothName(deviceName) {
  if (!deviceName || typeof deviceName !== "string") return false;
  const lower = deviceName.trim().toLowerCase();
  if (!lower) return false;
  if (EARBUD_KEYWORDS.some((k) => lower.includes(k))) return false;
  return CAR_BT_KEYWORDS.some((k) => lower.includes(k));
}

export function computePowerModeModifier({ gaming = {}, car = {}, bike = {} } = {}) {
  const bandOffsetsDb = new Array(10).fill(0);
  let highPassOverrideHz = null;
  let preampTrimDb = 0;
  let gunshotLimiterActive = false;
  let limiterThresholdDbfs = -3.0;
  let limiterAttackMs = 5.0;
  let limiterReleaseMs = 120.0;
  const tags = [];

  if (gaming.enabled) {
    const boost = Math.min(Math.max(Number(gaming.footstepBoostDb ?? 4.2), 0), 6.5);
    const scale = boost / 4.2;
    const profile = String(gaming.profile || "BGMI").toUpperCase();
    const base = profile === "CODM"
      ? [-2.8, -1.6, -0.8, -0.4, 0.4, 1.8, 4.0, 4.6, 2.2, 0.8]
      : profile === "TACTICAL_FPS"
        ? [-3.8, -2.4, -1.4, -0.6, 0.5, 1.5, 3.6, 4.2, 1.4, 0.0]
        : [-3.2, -2.0, -1.2, -0.5, 0.6, 1.4, 3.8, 4.4, 1.8, 0.4];
    for (let i = 0; i < 10; i++) bandOffsetsDb[i] += base[i] * scale;
    highPassOverrideHz = 65.0;
    preampTrimDb -= 1.2;
    if (gaming.gunshotLimiterEnabled !== false) {
      gunshotLimiterActive = true;
      limiterThresholdDbfs = Math.min(Math.max(Number(gaming.gunshotThresholdDbfs ?? -5.5), -12), -1);
      limiterAttackMs = 0.4;
      limiterReleaseMs = 45.0;
    }
    tags.push(`FPS:${profile}`);
  }

  if (car.enabled) {
    const level = String(car.roadNoiseLevel || "HIGHWAY").toUpperCase();
    const roadScale = level === "CITY"
      ? 0.72
      : level === "METRO_TRANSIT"
        ? 1.18
        : level === "OPEN_CABIN"
          ? 1.28
          : 1.0;
    const punch = car.cabinPunchEnabled !== false ? 1.0 : 0.35;
    const curve = [
      -2.6 * roadScale,
      2.8 * punch * roadScale,
      2.0 * punch * roadScale,
      -1.8 * roadScale,
      0.5 * roadScale,
      2.2 * roadScale,
      3.4 * roadScale,
      3.0 * roadScale,
      1.8 * roadScale,
      0.8 * roadScale
    ];
    for (let i = 0; i < 10; i++) bandOffsetsDb[i] += curve[i];
    const carHpf = level === "CITY"
      ? 42.0
      : level === "METRO_TRANSIT"
        ? 78.0
        : level === "OPEN_CABIN"
          ? 60.0
          : 52.0;
    highPassOverrideHz = highPassOverrideHz == null ? carHpf : Math.max(highPassOverrideHz, carHpf);
    preampTrimDb -= 0.8;
    tags.push(`CAR:${level}`);
  }

  if (bike.enabled) {
    const windHpf = Math.min(Math.max(Number(bike.windNoiseHpfHz ?? 110.0), 80.0), 160.0);
    const vocalBoost = Math.min(Math.max(Number(bike.helmetVocalBoostDb ?? 3.5), 0.0), 6.0);
    const passThrough = bike.ambientAwarenessPassThrough !== false;
    const vScale = vocalBoost / 3.5;
    const bikeCurve = [
      -4.5,
      -3.2,
      -1.2,
      0.4,
      1.6 * vScale,
      3.0 * vScale,
      3.5 * vScale,
      2.4 * vScale,
      passThrough ? 1.5 : 0.4,
      passThrough ? 1.0 : -0.4
    ];
    for (let i = 0; i < 10; i++) bandOffsetsDb[i] += bikeCurve[i];
    highPassOverrideHz = highPassOverrideHz == null ? windHpf : Math.max(highPassOverrideHz, windHpf);
    preampTrimDb -= 0.9;
    tags.push(`BIKE:${Math.round(windHpf)}Hz`);
  }

  for (let i = 0; i < 10; i++) {
    bandOffsetsDb[i] = Math.min(Math.max(bandOffsetsDb[i], -6.5), 6.5);
  }

  return {
    bandOffsetsDb,
    highPassOverrideHz,
    preampTrimDb: Math.max(preampTrimDb, -4.0),
    gunshotLimiterActive,
    limiterThresholdDbfs,
    limiterAttackMs,
    limiterReleaseMs,
    statusTag: tags.length ? tags.join(" • ") : null
  };
}

export function computeGunshotSuppressionDb(inputPeakDbfs, thresholdDbfs = -5.5, ratio = 14.0) {
  if (inputPeakDbfs <= thresholdDbfs) return 0.0;
  const over = inputPeakDbfs - thresholdDbfs;
  return -(over * (1.0 - 1.0 / Math.max(ratio, 1.0)));
}

// -----------------------------------------------------------------------------
// 2. Procedural Ambient Sound Synthesizer (Rain / Brown Noise / Vinyl)
// -----------------------------------------------------------------------------

export function synthesizeAmbientStereoChunk(frameCount, config = {}, fadeMultiplier = 1.0, state = null) {
  const s = state || {
    rngL: 0x12345678,
    rngR: 0x87654321,
    brownL: 0,
    brownR: 0,
    rainLpL: 0,
    rainLpR: 0,
    rainHpL: 0,
    rainHpR: 0,
    prevL: 0,
    prevR: 0,
    crackleL: 0,
    crackleR: 0
  };
  const out = new Float32Array(frameCount * 2);
  const master = Math.min(Math.max(Number(config.masterLevel ?? 0.3), 0), 1) *
    Math.min(Math.max(Number(fadeMultiplier), 0), 1) * 0.24;
  if (!config.enabled || master <= 0.0001) return out;

  const rainGain = Math.min(Math.max(Number(config.rainLevel ?? 0.55), 0), 1) * 0.55;
  const brownGain = Math.min(Math.max(Number(config.brownNoiseLevel ?? 0.35), 0), 1) * 0.85;
  const vinylGain = Math.min(Math.max(Number(config.vinylCrackleLevel ?? 0.15), 0), 1) * 0.65;

  const nextWhite = (key) => {
    let x = s[key] | 0;
    x ^= (x << 13);
    x ^= (x >>> 17);
    x ^= (x << 5);
    s[key] = x;
    return x / 2147483648.0;
  };

  for (let i = 0; i < frameCount; i++) {
    const wL = nextWhite("rngL");
    const wR = nextWhite("rngR");

    s.brownL = Math.min(Math.max(s.brownL * 0.992 + wL * 0.035, -1), 1);
    s.brownR = Math.min(Math.max(s.brownR * 0.992 + wR * 0.035, -1), 1);

    s.rainLpL += 0.22 * (wL - s.rainLpL);
    s.rainLpR += 0.22 * (wR - s.rainLpR);
    s.rainHpL = 0.96 * (s.rainHpL + s.rainLpL - s.prevL);
    s.rainHpR = 0.96 * (s.rainHpR + s.rainLpR - s.prevR);
    s.prevL = s.rainLpL;
    s.prevR = s.rainLpR;

    if (Math.abs(wL) > 0.9985) s.crackleL = 0.9;
    if (Math.abs(wR) > 0.9985) s.crackleR = 0.9;
    const popL = s.crackleL * (wL >= 0 ? 1 : -1);
    const popR = s.crackleR * (wR >= 0 ? 1 : -1);
    s.crackleL *= 0.72;
    s.crackleR *= 0.72;

    out[i * 2] = Math.min(Math.max((s.rainHpL * rainGain + s.brownL * brownGain + popL * vinylGain) * master, -0.95), 0.95);
    out[i * 2 + 1] = Math.min(Math.max((s.rainHpR * rainGain + s.brownR * brownGain + popR * vinylGain) * master, -0.95), 0.95);
  }
  return out;
}

// -----------------------------------------------------------------------------
// 3. WHO / NIOSH Safe Listening & Ear Health Tracker
// -----------------------------------------------------------------------------

export function estimateSplDbA({ volumeFraction = 0.5, volumeBoostDb = 0, preampDb = 0, isHeadphones = true } = {}) {
  const baseRef = isHeadphones ? 96.0 : 86.0;
  const v = Math.min(Math.max(Number(volumeFraction), 0), 1);
  if (v <= 0.01) return 35.0;
  const atten = 40.0 * Math.log10(v);
  const extra = Math.max(0, Number(volumeBoostDb)) + Math.max(0, Number(preampDb)) * 0.5;
  return Math.min(Math.max(baseRef + atten + extra, 35.0), 118.0);
}

export function computeWhoDoseIncrementPercent(splDbA, deltaSeconds) {
  if (splDbA < 75.0 || deltaSeconds <= 0) return 0.0;
  const allowedSeconds = 28800.0 * Math.pow(2.0, (85.0 - splDbA) / 3.0);
  if (allowedSeconds <= 1.0) return 100.0;
  return (deltaSeconds / allowedSeconds) * 100.0;
}

export function enforceEarHealthSafetyLock(requestedBoostDb, lockEnabled, maxAllowedBoostDb = 4.0) {
  const clamped = Math.min(Math.max(Number(requestedBoostDb) || 0, 0), 10);
  if (!lockEnabled) return clamped;
  return Math.min(clamped, Math.min(Math.max(Number(maxAllowedBoostDb) || 0, 0), 10));
}

// -----------------------------------------------------------------------------
// 4. Zero-Cloud LAN Studio Remote (RFC 6455 WebSocket + HMAC-SHA256 PIN)
// -----------------------------------------------------------------------------

export const LAN_STUDIO_DEFAULT_PORT = 47891;
const WS_MAGIC_GUID = "258EAFA5-E914-47DA-95CA-C5AB0DC85B11";

export function computeWebSocketAcceptKey(clientKey) {
  return crypto
    .createHash("sha1")
    .update(String(clientKey || "").trim() + WS_MAGIC_GUID, "utf8")
    .digest("base64");
}

export function computeLanAuthProof(pin, nonce) {
  return crypto
    .createHmac("sha256", Buffer.from(String(pin || ""), "utf8"))
    .update(Buffer.from(String(nonce || ""), "utf8"))
    .digest("hex");
}

export function verifyLanAuthProof(pin, nonce, candidateHex) {
  if (!pin || !nonce || !candidateHex || typeof candidateHex !== "string") return false;
  const expected = Buffer.from(computeLanAuthProof(pin, nonce), "utf8");
  const candidate = Buffer.from(candidateHex.toLowerCase(), "utf8");
  if (expected.length !== candidate.length) return false;
  return crypto.timingSafeEqual(expected, candidate);
}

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

export function encodeWebSocketFrame(payload, { opcode = 0x1, maskClient = false } = {}) {
  const data = Buffer.isBuffer(payload) ? payload : Buffer.from(String(payload), "utf8");
  const header = [0x80 | (opcode & 0x0f)];
  const maskBit = maskClient ? 0x80 : 0x00;
  if (data.length <= 125) {
    header.push(maskBit | data.length);
  } else if (data.length <= 65535) {
    header.push(maskBit | 126, (data.length >> 8) & 0xff, data.length & 0xff);
  } else {
    const lenBuf = Buffer.alloc(8);
    lenBuf.writeBigUInt64BE(BigInt(data.length), 0);
    header.push(maskBit | 127, ...lenBuf);
  }
  const headBuf = Buffer.from(header);
  if (!maskClient) return Buffer.concat([headBuf, data]);
  const mask = crypto.randomBytes(4);
  const masked = Buffer.allocUnsafe(data.length);
  for (let i = 0; i < data.length; i++) masked[i] = data[i] ^ mask[i & 3];
  return Buffer.concat([headBuf, mask, masked]);
}

export function decodeWebSocketFrame(buffer) {
  if (!Buffer.isBuffer(buffer) || buffer.length < 2) return null;
  const opcode = buffer[0] & 0x0f;
  const masked = (buffer[1] & 0x80) !== 0;
  let len = buffer[1] & 0x7f;
  let offset = 2;
  if (len === 126) {
    if (buffer.length < offset + 2) return null;
    len = buffer.readUInt16BE(offset);
    offset += 2;
  } else if (len === 127) {
    if (buffer.length < offset + 8) return null;
    len = Number(buffer.readBigUInt64BE(offset));
    offset += 8;
  }
  if (len > 512 * 1024) throw new Error("WebSocket frame exceeds 512 KiB limit");
  const maskLen = masked ? 4 : 0;
  if (buffer.length < offset + maskLen + len) return null;
  const mask = masked ? buffer.subarray(offset, offset + 4) : null;
  offset += maskLen;
  const payload = Buffer.from(buffer.subarray(offset, offset + len));
  if (mask) {
    for (let i = 0; i < payload.length; i++) payload[i] ^= mask[i & 3];
  }
  return { opcode, payload, totalLength: offset + len };
}

/**
 * Zero-dependency RFC 6455 LAN Studio WebSocket server for Windows Equiliser Pro.
 */
export class LanStudioServer {
  #failedAuth = new Map();

  constructor(delegate = {}) {
    this.delegate = delegate;
    this.pin = String(crypto.randomInt(100000, 1000000));
    this.server = null;
    this.clients = new Set();
    this.port = 0;
  }

  async start(port = LAN_STUDIO_DEFAULT_PORT, host = "0.0.0.0") {
    if (this.server) return { port: this.port, pin: this.pin };
    this.server = http.createServer((_req, res) => {
      res.writeHead(426, { "Content-Type": "text/plain" });
      res.end("Equiliser Pro LAN Studio requires WebSocket upgrade");
    });
    this.server.on("upgrade", (req, socket) => this.#handleUpgrade(req, socket));
    await new Promise((resolve, reject) => {
      this.server.once("error", reject);
      this.server.listen(port, host, () => {
        const addr = this.server.address();
        this.port = typeof addr === "object" && addr ? addr.port : port;
        resolve();
      });
    });
    return { port: this.port, pin: this.pin };
  }

  async stop() {
    for (const sock of this.clients) {
      try { sock.destroy(); } catch {}
    }
    this.clients.clear();
    if (!this.server) return;
    const srv = this.server;
    this.server = null;
    await new Promise((resolve) => srv.close(() => resolve()));
  }

  broadcastSpectrum(bins) {
    if (this.clients.size === 0) return;
    const frame = encodeWebSocketFrame(JSON.stringify({
      type: "SPECTRUM_FRAME",
      spectrum: Array.from(bins || []).slice(0, 16).map((v) => Math.min(Math.max(Number(v) || 0, 0), 1))
    }));
    for (const sock of this.clients) {
      try { sock.write(frame); } catch {}
    }
  }

  #handleUpgrade(req, socket) {
    const wsKey = req.headers["sec-websocket-key"];
    if (!wsKey || this.clients.size >= 8) {
      socket.destroy();
      return;
    }
    const remoteAddr = String(socket.remoteAddress || "");
    const failedInfo = this.#failedAuth?.get(remoteAddr);
    if (failedInfo && failedInfo.lockUntil > Date.now()) {
      socket.destroy();
      return;
    }
    const accept = computeWebSocketAcceptKey(wsKey);
    socket.write(
      "HTTP/1.1 101 Switching Protocols\r\n" +
      "Upgrade: websocket\r\n" +
      "Connection: Upgrade\r\n" +
      `Sec-WebSocket-Accept: ${accept}\r\n\r\n`
    );

    const nonce = crypto.randomBytes(16).toString("hex");
    let authenticated = false;
    let rxBuf = Buffer.alloc(0);
    const MAX_RX_BYTES = 2 * 1024 * 1024;
    const authTimer = setTimeout(() => {
      if (!authenticated) {
        try { socket.destroy(); } catch {}
      }
    }, 10000);
    authTimer.unref?.();

    socket.on("close", () => clearTimeout(authTimer));
    socket.on("error", () => clearTimeout(authTimer));

    socket.write(encodeWebSocketFrame(JSON.stringify({
      type: "HELLO",
      platform: "windows",
      deviceName: process.env.COMPUTERNAME || "Windows Studio",
      nonce
    })));

    socket.on("data", (chunk) => {
      if (rxBuf.length + chunk.length > MAX_RX_BYTES) {
        try { socket.destroy(); } catch {}
        return;
      }
      rxBuf = Buffer.concat([rxBuf, chunk]);
      while (true) {
        let frame;
        try {
          frame = decodeWebSocketFrame(rxBuf);
        } catch {
          socket.destroy();
          return;
        }
        if (!frame) break;
        rxBuf = rxBuf.subarray(frame.totalLength);
        if (frame.opcode === 0x8) {
          socket.end();
          return;
        }
        if (frame.opcode === 0x9) {
          socket.write(encodeWebSocketFrame(frame.payload, { opcode: 0xA }));
          continue;
        }
        if (frame.opcode !== 0x1) continue;
        let msg;
        try { msg = JSON.parse(frame.payload.toString("utf8")); } catch { continue; }
        if (!authenticated) {
          if (msg.type === "AUTH" && verifyLanAuthProof(this.pin, nonce, msg.authProof)) {
            authenticated = true;
            clearTimeout(authTimer);
            this.#failedAuth.delete(remoteAddr);
            this.clients.add(socket);
            const snap = this.delegate.getSnapshot ? this.delegate.getSnapshot() : {};
            socket.write(encodeWebSocketFrame(JSON.stringify({
              type: "AUTH_OK",
              presetId: snap.activePresetId || "studio_reference",
              enabled: Boolean(snap.dspEnabled ?? true),
              percent: Number(snap.bassBoostPercent ?? 0),
              preampDb: Number(snap.preampDb ?? 0),
              bandsDb: Array.isArray(snap.bands) ? snap.bands.map((b) => Number(b.gainDb) || 0) : []
            })));
          } else {
            const prev = this.#failedAuth.get(remoteAddr) || { count: 0, lockUntil: 0 };
            const count = prev.count + 1;
            const lockUntil = count >= 5 ? Date.now() + 60_000 : 0;
            this.#failedAuth.set(remoteAddr, { count: lockUntil ? 0 : count, lockUntil });
            socket.write(encodeWebSocketFrame(JSON.stringify({
              type: "AUTH_ERROR",
              error: lockUntil ? "Too many invalid PIN attempts. Try again in 60s." : "Invalid PIN"
            })));
            socket.end();
            return;
          }
          continue;
        }
        this.#dispatchMessage(msg, socket);
      }
    });

    socket.on("close", () => this.clients.delete(socket));
    socket.on("error", () => this.clients.delete(socket));
  }

  #dispatchMessage(msg, socket) {
    if (msg.type === "PING") {
      socket.write(encodeWebSocketFrame(JSON.stringify({ type: "PONG" })));
      return;
    }
    if (msg.type === "BACKUP_REQUEST" && this.delegate.exportBackupJson) {
      socket.write(encodeWebSocketFrame(JSON.stringify({
        type: "BACKUP_PAYLOAD",
        backupJson: this.delegate.exportBackupJson()
      })));
      return;
    }
    if (msg.type === "RESTORE_BACKUP" && typeof msg.backupJson === "string" && this.delegate.restoreBackupJson) {
      this.delegate.restoreBackupJson(msg.backupJson);
      socket.write(encodeWebSocketFrame(JSON.stringify({ type: "ACK" })));
      return;
    }
    if (this.delegate.onCommand) {
      this.delegate.onCommand(msg);
    }
  }
}

// -----------------------------------------------------------------------------
// 5. Dual-Device "Silent Watch Party" UDP Codec + NTP Sync + Jitter Buffer
// -----------------------------------------------------------------------------

export const WATCH_PARTY_MAGIC = Buffer.from([0x45, 0x51, 0x57, 0x50]); // EQWP

export function crc32(buffer) {
  const buf = Buffer.isBuffer(buffer) ? buffer : Buffer.from(buffer);
  let crc = 0xffffffff;
  for (let i = 0; i < buf.length; i++) {
    crc ^= buf[i];
    for (let bit = 0; bit < 8; bit++) {
      crc = (crc >>> 1) ^ (0xedb88320 & (-(crc & 1)));
    }
  }
  return (crc ^ 0xffffffff) >>> 0;
}

export function encodeWatchPartyPacket({ sequence, sampleRate = 48000, channels = 2, ptsUs = 0n, pcm16 }) {
  const sampleCount = pcm16.length;
  const buf = Buffer.alloc(24 + sampleCount * 2);
  WATCH_PARTY_MAGIC.copy(buf, 0);
  buf.writeUInt32BE(sequence >>> 0, 4);
  buf.writeUInt32BE(sampleRate >>> 0, 8);
  buf.writeUInt16BE(channels & 0xffff, 12);
  buf.writeUInt16BE(sampleCount & 0xffff, 14);
  buf.writeBigInt64BE(BigInt(ptsUs), 16);
  for (let i = 0; i < sampleCount; i++) {
    buf.writeInt16BE(pcm16[i], 24 + i * 2);
  }
  const crc = crc32(buf);
  const out = Buffer.alloc(buf.length + 4);
  buf.copy(out, 0);
  out.writeUInt32BE(crc, buf.length);
  return out;
}

export function decodeWatchPartyPacket(packetBuf) {
  const buf = Buffer.isBuffer(packetBuf) ? packetBuf : Buffer.from(packetBuf);
  if (buf.length < 28) throw new Error("Watch Party packet too short");
  if (!buf.subarray(0, 4).equals(WATCH_PARTY_MAGIC)) throw new Error("Invalid EQWP magic");
  const expectedCrc = buf.readUInt32BE(buf.length - 4);
  const actualCrc = crc32(buf.subarray(0, buf.length - 4));
  if (expectedCrc !== actualCrc) throw new Error("Watch Party packet CRC mismatch");
  const sequence = buf.readUInt32BE(4);
  const sampleRate = buf.readUInt32BE(8);
  const channels = buf.readUInt16BE(12);
  const sampleCount = buf.readUInt16BE(14);
  const ptsUs = buf.readBigInt64BE(16);
  if (buf.length !== 28 + sampleCount * 2) throw new Error("Watch Party payload length mismatch");
  const pcm16 = new Int16Array(sampleCount);
  for (let i = 0; i < sampleCount; i++) {
    pcm16[i] = buf.readInt16BE(24 + i * 2);
  }
  return { sequence, sampleRate, channels, ptsUs, pcm16 };
}

export function computeWatchPartyClockSync(t1, t2, t3, t4) {
  const rttUs = Math.max(0, (t4 - t1) - (t3 - t2));
  const offsetUs = Math.trunc(((t2 - t1) + (t3 - t4)) / 2);
  return { offsetUs, rttUs };
}

export class WatchPartyJitterBuffer {
  constructor(targetDepth = 3, maxDepth = 16) {
    this.targetDepth = targetDepth;
    this.maxDepth = maxDepth;
    this.map = new Map();
    this.primed = false;
    this.nextSeq = -1;
    this.droppedLate = 0;
  }

  push(packet) {
    if (this.nextSeq >= 0 && packet.sequence < this.nextSeq) {
      this.droppedLate++;
      return;
    }
    this.map.set(packet.sequence, packet);
    while (this.map.size > this.maxDepth) {
      const oldest = Math.min(...this.map.keys());
      this.map.delete(oldest);
    }
    if (!this.primed && this.map.size >= this.targetDepth) {
      this.primed = true;
      this.nextSeq = Math.min(...this.map.keys());
    }
  }

  popNext(fallbackLength = 960) {
    if (!this.primed) return null;
    const pkt = this.map.get(this.nextSeq);
    if (pkt) {
      this.map.delete(this.nextSeq);
      this.nextSeq++;
      return pkt.pcm16;
    }
    this.nextSeq++;
    return new Int16Array(fallbackLength);
  }
}

// -----------------------------------------------------------------------------
// 6. QR Code Preset Sharing (.eqpro v2 EQQR2)
// -----------------------------------------------------------------------------

export const QR_EQPRO_PREFIX = "EQQR2:";

export function encodePresetToQrString(preset) {
  const gains = [];
  for (let i = 0; i < 10; i++) {
    const raw = Array.isArray(preset.bands) ? preset.bands[i]?.gainDb : preset.gainsDb?.[i];
    const clamped = Math.min(Math.max(Number(raw) || 0, -15), 15);
    gains.push(Math.round(clamped * 10));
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
  const deflated = zlib.deflateRawSync(Buffer.from(JSON.stringify(payload), "utf8"));
  const b64url = deflated.toString("base64url");
  const checksum = crc32(deflated).toString(16).padStart(8, "0");
  return `${QR_EQPRO_PREFIX}${b64url}.${checksum}`;
}

export function decodeQrStringToPreset(qrString) {
  const trimmed = String(qrString || "").trim();
  if (!trimmed.startsWith(QR_EQPRO_PREFIX)) throw new Error("Not an EQQR2 preset string");
  const body = trimmed.slice(QR_EQPRO_PREFIX.length);
  const dot = body.lastIndexOf(".");
  if (dot <= 0) throw new Error("Missing QR CRC32 checksum");
  const deflated = Buffer.from(body.slice(0, dot), "base64url");
  const givenCrc = body.slice(dot + 1).toLowerCase();
  const actualCrc = crc32(deflated).toString(16).padStart(8, "0");
  if (givenCrc !== actualCrc) throw new Error("QR preset checksum mismatch");
  const parsed = JSON.parse(zlib.inflateRawSync(deflated).toString("utf8"));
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
// 7. Encrypted Cross-Platform Cloud Sync (EQSYNC2) & Live Community Hub Client
// -----------------------------------------------------------------------------

export const CLOUD_SYNC_SCHEMA = "EQSYNC2";

export function validateSecureHttpsSyncUrl(urlString) {
  try {
    const u = new URL(String(urlString || "").trim());
    if (u.protocol !== "https:") return false;
    if (isLocalLanHost(u.hostname)) return false;
    return true;
  } catch {
    return false;
  }
}

export function encryptCloudBackupEnvelope(plaintextUtf8, passphrase, deviceName = "Windows PC") {
  if (!passphrase || String(passphrase).length < 6) {
    throw new Error("Passphrase must be at least 6 characters");
  }
  const salt = crypto.randomBytes(16);
  const iv = crypto.randomBytes(12);
  const iterations = 120000;
  const key = crypto.pbkdf2Sync(String(passphrase), salt, iterations, 32, "sha256");
  const cipher = crypto.createCipheriv("aes-256-gcm", key, iv);
  const enc = Buffer.concat([cipher.update(String(plaintextUtf8), "utf8"), cipher.final()]);
  const tag = cipher.getAuthTag();
  const cipherAndTag = Buffer.concat([enc, tag]);
  return JSON.stringify({
    schema: CLOUD_SYNC_SCHEMA,
    kdf: "PBKDF2-HMAC-SHA256",
    iterations,
    saltB64: salt.toString("base64"),
    ivB64: iv.toString("base64"),
    cipherB64: cipherAndTag.toString("base64"),
    updatedAtEpochMs: Date.now(),
    platform: "windows",
    deviceName
  });
}

export function decryptCloudBackupEnvelope(envelopeJson, passphrase) {
  const env = JSON.parse(String(envelopeJson || ""));
  if (env.schema !== CLOUD_SYNC_SCHEMA) throw new Error("Unsupported cloud envelope schema");
  const salt = Buffer.from(env.saltB64, "base64");
  const iv = Buffer.from(env.ivB64, "base64");
  const cipherAndTag = Buffer.from(env.cipherB64, "base64");
  if (cipherAndTag.length < 16) throw new Error("Corrupted ciphertext");
  const enc = cipherAndTag.subarray(0, cipherAndTag.length - 16);
  const tag = cipherAndTag.subarray(cipherAndTag.length - 16);
  const key = crypto.pbkdf2Sync(String(passphrase || ""), salt, Math.max(Number(env.iterations) || 120000, 10000), 32, "sha256");
  const decipher = crypto.createDecipheriv("aes-256-gcm", key, iv);
  decipher.setAuthTag(tag);
  const plain = Buffer.concat([decipher.update(enc), decipher.final()]);
  return plain.toString("utf8");
}

export class LiveCommunityHubClient {
  constructor({ baseUrl = "", bearerToken = "", fetchImpl = globalThis.fetch } = {}) {
    this.baseUrl = baseUrl.replace(/\/+$/, "");
    this.bearerToken = bearerToken;
    this.fetchImpl = fetchImpl;
    this.pendingQueue = [];
  }

  queueAction(action) {
    this.pendingQueue.push({ ...action, queuedAtMs: Date.now() });
  }

  async flushQueue() {
    if (!this.baseUrl || !validateSecureHttpsSyncUrl(this.baseUrl) || typeof this.fetchImpl !== "function") {
      return { synced: 0, remaining: this.pendingQueue.length };
    }
    let synced = 0;
    const remaining = [];
    for (const item of this.pendingQueue) {
      try {
        const endpoint = item.kind === "upvote"
          ? `${this.baseUrl}/presets/${encodeURIComponent(item.presetId)}/upvote`
          : item.kind === "download"
            ? `${this.baseUrl}/presets/${encodeURIComponent(item.presetId)}/download`
            : `${this.baseUrl}/presets`;
        const headers = { "Content-Type": "application/json" };
        if (this.bearerToken) headers.Authorization = `Bearer ${this.bearerToken}`;
        const res = await this.fetchImpl(endpoint, {
          method: "POST",
          headers,
          body: JSON.stringify(item.payload || {})
        });
        if (res && res.ok) synced++;
        else remaining.push(item);
      } catch {
        remaining.push(item);
      }
    }
    this.pendingQueue = remaining;
    return { synced, remaining: remaining.length };
  }
}
