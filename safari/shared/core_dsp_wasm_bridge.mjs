/**
 * Feature-flagged WebAssembly AudioWorklet / JS bridge to shared C++20 `libequiliser_core`.
 *
 * Defaults to `useCoreDspWasm = false` so Safari continues running the verified Web Audio
 * `dsp_core.mjs` pipeline as fallback until WASM compilation is explicitly enabled.
 */

export const DEFAULT_USE_CORE_DSP_WASM = false;

export const CORE_DSP_PHASE_MODES = Object.freeze({
  MINIMUM_PHASE: 0,
  LINEAR_PHASE_FFT: 1
});

export const CORE_DSP_EXCITER_MODES = Object.freeze({
  CLEAN_DIGITAL: 0,
  WARM_TUBE: 1,
  CONSOLE_PUNCH: 2,
  TAPE_WARMTH: 3
});

function clamp(v, lo, hi) {
  return Math.max(lo, Math.min(hi, v));
}

function bwOctavesToQ(bw) {
  const safe = clamp(bw, 0.05, 8.0);
  const p = Math.pow(2, safe);
  return clamp(Math.sqrt(p) / Math.max(1e-6, p - 1), 0.1, 30.0);
}

/**
 * Pure-JS Equalizer APO (.txt), Peace EQ, and Roon PEQ parser matching `core-dsp/src/peq_parser.cpp`
 * so Safari can import/export studio PEQ files both with and without the WASM binary loaded.
 */
export function parsePeqTextFallback(text) {
  if (typeof text !== "string" || !text.trim()) {
    return { ok: false, preampDb: 0, bands: [] };
  }
  const trimmed = text.trim();

  // Roon JSON format
  if (trimmed.startsWith("{") || trimmed.startsWith("[")) {
    try {
      const parsed = JSON.parse(trimmed);
      const list = Array.isArray(parsed) ? parsed : (Array.isArray(parsed.bands) ? parsed.bands : []);
      const preampDb = clamp(Number(parsed.preamp ?? parsed.preamp_db ?? 0) || 0, -24, 24);
      const bands = list.slice(0, 16).map((b) => ({
        enabled: b.enabled !== false,
        type: String(b.type || "peak").toLowerCase(),
        frequencyHz: clamp(Number(b.frequency ?? b.freq ?? b.fc ?? 1000) || 1000, 10, 22000),
        gainDb: clamp(Number(b.gain ?? b.gain_db ?? 0) || 0, -24, 24),
        q: clamp(Number(b.q ?? (b.bw ? bwOctavesToQ(Number(b.bw)) : 1.41)) || 1.41, 0.1, 30)
      }));
      return { ok: bands.length > 0, preampDb, bands };
    } catch {
      return { ok: false, preampDb: 0, bands: [] };
    }
  }

  let preampDb = 0;
  let sawPreamp = false;
  const bands = [];

  for (const rawLine of trimmed.split(/\r?\n/)) {
    const line = rawLine.trim();
    if (!line || line.startsWith("#") || line.startsWith(";")) continue;

    const preampMatch = /^preamp\s*:\s*([+-]?\d+(?:\.\d+)?)/i.exec(line);
    if (preampMatch) {
      preampDb = clamp(Number(preampMatch[1]), -24, 24);
      sawPreamp = true;
      continue;
    }

    if (bands.length >= 16) continue;

    // Equalizer APO / Peace EQ Filter line
    if (/^filter\b/i.test(line)) {
      const enabled = !/\boff\b/i.test(line);
      const fcMatch = /\bfc\s+([+-]?\d+(?:\.\d+)?)/i.exec(line);
      if (!fcMatch) continue;
      const gainMatch = /\bgain\s+([+-]?\d+(?:\.\d+)?)/i.exec(line);
      const qMatch = /\bq\s+([+-]?\d+(?:\.\d+)?)/i.exec(line);
      const bwMatch = /\bbw(?:\s+oct)?\s+([+-]?\d+(?:\.\d+)?)/i.exec(line);

      let type = "peak";
      if (/\blsc?\b/i.test(line)) type = "low_shelf";
      else if (/\bhsc?\b/i.test(line)) type = "high_shelf";
      else if (/\bhpq?\b/i.test(line)) type = "hpf";
      else if (/\blpq?\b/i.test(line)) type = "lpf";
      else if (/\b(?:no|notch)\b/i.test(line)) type = "notch";

      const q = qMatch
        ? clamp(Number(qMatch[1]), 0.1, 30)
        : (bwMatch ? bwOctavesToQ(Number(bwMatch[1])) : 1.41);

      bands.push({
        enabled,
        type,
        frequencyHz: clamp(Number(fcMatch[1]), 10, 22000),
        gainDb: gainMatch ? clamp(Number(gainMatch[1]), -24, 24) : 0,
        q
      });
    }
  }

  return { ok: bands.length > 0 || sawPreamp, preampDb, bands };
}

export class SafariCoreDspWasmBridge {
  constructor({ sampleRate = 48000, maxBlockSize = 512, useCoreDspWasm = DEFAULT_USE_CORE_DSP_WASM } = {}) {
    this.sampleRate = sampleRate;
    this.maxBlockSize = maxBlockSize;
    this.useCoreDspWasm = Boolean(useCoreDspWasm);
    this.module = null;
    this.handle = 0;
    this.ptrLeft = 0;
    this.ptrRight = 0;
    this.ptrIso = 0;
    this.ptrTel = 0;
  }

  get isActive() {
    return Boolean(this.useCoreDspWasm && this.module && this.handle);
  }

  async initWasm(moduleFactory = null) {
    if (!this.useCoreDspWasm || typeof moduleFactory !== "function") {
      return false;
    }
    try {
      const mod = await moduleFactory();
      const handle = mod._eq_wasm_create(this.sampleRate, this.maxBlockSize);
      if (!handle) return false;
      this.module = mod;
      this.handle = handle;
      this.ptrLeft = mod._malloc(this.maxBlockSize * 4);
      this.ptrRight = mod._malloc(this.maxBlockSize * 4);
      this.ptrIso = mod._malloc(10 * 8);
      this.ptrTel = mod._malloc(9 * 8);
      return true;
    } catch {
      this.module = null;
      this.handle = 0;
      return false;
    }
  }

  processPlanar(leftF32, rightF32) {
    if (!this.isActive) return false;
    const frames = Math.min(leftF32.length, rightF32.length, this.maxBlockSize);
    if (frames <= 0) return false;
    const mod = this.module;
    mod.HEAPF32.set(leftF32.subarray(0, frames), this.ptrLeft >> 2);
    mod.HEAPF32.set(rightF32.subarray(0, frames), this.ptrRight >> 2);
    const st = mod._eq_wasm_process_planar_f32(this.handle, this.ptrLeft, this.ptrRight, frames);
    if (st !== 0) return false;
    leftF32.set(mod.HEAPF32.subarray(this.ptrLeft >> 2, (this.ptrLeft >> 2) + frames));
    rightF32.set(mod.HEAPF32.subarray(this.ptrRight >> 2, (this.ptrRight >> 2) + frames));
    return true;
  }

  dispose() {
    if (!this.module) return;
    if (this.handle) this.module._eq_wasm_destroy(this.handle);
    if (this.ptrLeft) this.module._free(this.ptrLeft);
    if (this.ptrRight) this.module._free(this.ptrRight);
    if (this.ptrIso) this.module._free(this.ptrIso);
    if (this.ptrTel) this.module._free(this.ptrTel);
    this.module = null;
    this.handle = 0;
    this.ptrLeft = 0;
    this.ptrRight = 0;
    this.ptrIso = 0;
    this.ptrTel = 0;
  }
}
