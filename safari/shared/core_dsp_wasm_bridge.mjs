/**
 * Feature-flagged WebAssembly AudioWorklet / JS bridge to shared C++20 `libequiliser_core`.
 *
 * Defaults to `useCoreDspWasm = false` so Safari continues running the verified Web Audio
 * `dsp_core.mjs` pipeline as fallback until WASM compilation is explicitly enabled.
 * Wraps the full `core-dsp` C-ABI (16-band Pro PEQ, Minimum/Linear Phase, Dynamic EQ,
 * Mid/Side EQ, FIR Convolver WAV/PCM IR, LTAS Reference Match EQ, and custom HRTF IR)
 * with clean pure-JS fallback behavior when the compiled `.wasm` artifact is absent.
 */

export const DEFAULT_USE_CORE_DSP_WASM = false;

export const CORE_DSP_PHASE_MODES = Object.freeze({
  MINIMUM_PHASE: 0,
  LINEAR_PHASE_FFT: 1
});

export const CORE_DSP_FILTER_TYPES = Object.freeze({
  peak: 0,
  low_shelf: 1,
  high_shelf: 2,
  notch: 3,
  hpf: 4,
  lpf: 5,
  bandpass: 6,
  allpass: 7
});

export const CORE_DSP_EXCITER_MODES = Object.freeze({
  CLEAN_DIGITAL: 0,
  WARM_TUBE: 1,
  CONSOLE_PUNCH: 2,
  TAPE_WARMTH: 3
});

export const CORE_LTAS_CENTER_FREQS_HZ = Object.freeze([
  31.25, 45, 62.5, 90, 125, 180, 250, 355,
  500, 710, 1000, 1400, 2000, 4000, 8000, 16000
]);

function clamp(v, lo, hi) {
  return Math.max(lo, Math.min(hi, v));
}

function bwOctavesToQ(bw) {
  const safe = clamp(bw, 0.05, 8.0);
  const p = Math.pow(2, safe);
  return clamp(Math.sqrt(p) / Math.max(1e-6, p - 1), 0.1, 30.0);
}

function resolveFilterTypeId(rawType) {
  if (typeof rawType === "number" && Number.isFinite(rawType)) {
    return clamp(Math.trunc(rawType), 0, 7);
  }
  const key = String(rawType || "peak").toLowerCase();
  return CORE_DSP_FILTER_TYPES[key] ?? 0;
}

function estimateBandDbGoertzel(monoSamples, sampleRate, freqHz) {
  const n = monoSamples.length;
  if (n < 16) return -96;
  const fc = clamp(freqHz, 16, sampleRate * 0.46);
  const omega = (2 * Math.PI * fc) / sampleRate;
  const coeff = 2 * Math.cos(omega);
  let q1 = 0;
  let q2 = 0;
  for (let i = 0; i < n; i += 1) {
    const win = 0.5 * (1 - Math.cos((2 * Math.PI * i) / (n - 1)));
    const q0 = coeff * q1 - q2 + monoSamples[i] * win;
    q2 = q1;
    q1 = q0;
  }
  const magSq = Math.max(0, q1 * q1 + q2 * q2 - q1 * q2 * coeff);
  const mag = Math.sqrt(magSq) / (n * 0.25);
  return clamp(20 * Math.log10(mag + 1e-7), -96, 12);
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

    // JS fallback state mirror for deterministic operation when `.wasm` is absent
    this.state = {
      proPeqEnabled: false,
      phaseMode: CORE_DSP_PHASE_MODES.MINIMUM_PHASE,
      proPeqBands: [],
      dynamicEqEnabled: false,
      dynamicEqBands: [],
      midSideEnabled: false,
      stereoWidth: 1.0,
      monoBassCutoffHz: 0.0,
      midBands: [],
      sideBands: [],
      convolverEnabled: false,
      convolverWet: 1.0,
      convolverGainDb: 0.0,
      convolverIrFrames: 0,
      hrtfIrFrames: 0
    };
    this._ltasRefAccum = new Float64Array(16);
    this._ltasRefFrames = 0;
    this._ltasTargetAccum = new Float64Array(16);
    this._ltasTargetFrames = 0;
  }

  get isActive() {
    return Boolean(this.useCoreDspWasm && this.module && this.handle);
  }

  get coreVersion() {
    if (this.isActive && typeof this.module._eq_wasm_version === "function" && typeof this.module.UTF8ToString === "function") {
      return this.module.UTF8ToString(this.module._eq_wasm_version());
    }
    return "fallback-webaudio";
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

  setBasicParams(params = {}) {
    if (!this.isActive || typeof this.module._eq_wasm_set_basic_params !== "function") {
      return false;
    }
    const mod = this.module;
    const iso = Array.isArray(params.isoGainsDb) ? params.isoGainsDb : new Array(10).fill(0);
    for (let i = 0; i < 10; i += 1) {
      mod.HEAPF64[(this.ptrIso >> 3) + i] = Number(iso[i] || 0);
    }
    const st = mod._eq_wasm_set_basic_params(
      this.handle,
      params.bypassed ? 1 : 0,
      Number(params.preampDb || 0),
      params.autoPreamp !== false ? 1 : 0,
      this.ptrIso,
      params.phaseMode === CORE_DSP_PHASE_MODES.LINEAR_PHASE_FFT ? 1 : 0,
      params.resonanceEnabled ? 1 : 0,
      clamp(Number(params.resonanceDepth || 0), 0, 1),
      params.virtualBassEnabled ? 1 : 0,
      clamp(Number(params.virtualBassAmount || 0), 0, 1),
      params.excursionEnabled ? 1 : 0,
      clamp(Number(params.excursionHpfHz || 45), 20, 120),
      params.multibandEnabled ? 1 : 0,
      params.loudnessNormEnabled ? 1 : 0,
      Number(params.targetLufs ?? -14.0),
      params.limiterEnabled !== false ? 1 : 0,
      Number(params.limiterCeilingDbfs ?? -0.5),
      params.autoLoudnessEnabled ? 1 : 0,
      clamp(Number(params.listeningVolumePct ?? 80), 0, 100),
      clamp(Math.trunc(Number(params.exciterMode || 0)), 0, 3),
      clamp(Number(params.exciterDrive || 0), 0, 1),
      clamp(Number(params.exciterMix || 0), 0, 1),
      params.bs2bEnabled ? 1 : 0,
      params.hrtfEnabled ? 1 : 0,
      clamp(Number(params.hrtfAzimuthDeg || 0), -180, 180),
      clamp(Number(params.hrtfElevationDeg || 0), -45, 90)
    );
    return st === 0;
  }

  setProPeq({ enabled = false, phaseMode = CORE_DSP_PHASE_MODES.MINIMUM_PHASE, bands = [] } = {}) {
    const safeBands = (Array.isArray(bands) ? bands : []).slice(0, 16).map((b) => ({
      enabled: b?.enabled !== false,
      type: resolveFilterTypeId(b?.type),
      frequencyHz: clamp(Number(b?.frequencyHz ?? b?.freq ?? 1000) || 1000, 10, 22000),
      gainDb: clamp(Number(b?.gainDb ?? b?.gain ?? 0) || 0, -24, 24),
      q: clamp(Number(b?.q ?? b?.qFactor ?? 1.41) || 1.41, 0.1, 30)
    }));
    const safePhase = phaseMode === CORE_DSP_PHASE_MODES.LINEAR_PHASE_FFT
      ? CORE_DSP_PHASE_MODES.LINEAR_PHASE_FFT
      : CORE_DSP_PHASE_MODES.MINIMUM_PHASE;

    this.state.proPeqEnabled = Boolean(enabled);
    this.state.phaseMode = safePhase;
    this.state.proPeqBands = safeBands;

    if (!this.isActive || typeof this.module._eq_wasm_set_pro_peq !== "function") {
      return { ok: true, backend: "js-fallback", bandCount: safeBands.length, phaseMode: safePhase };
    }
    const mod = this.module;
    const count = safeBands.length;
    const ptrTypes = mod._malloc(Math.max(1, count) * 4);
    const ptrFreqs = mod._malloc(Math.max(1, count) * 8);
    const ptrGains = mod._malloc(Math.max(1, count) * 8);
    const ptrQs = mod._malloc(Math.max(1, count) * 8);
    const ptrEn = mod._malloc(Math.max(1, count) * 4);
    try {
      for (let i = 0; i < count; i += 1) {
        mod.HEAP32[(ptrTypes >> 2) + i] = safeBands[i].type;
        mod.HEAPF64[(ptrFreqs >> 3) + i] = safeBands[i].frequencyHz;
        mod.HEAPF64[(ptrGains >> 3) + i] = safeBands[i].gainDb;
        mod.HEAPF64[(ptrQs >> 3) + i] = safeBands[i].q;
        mod.HEAP32[(ptrEn >> 2) + i] = safeBands[i].enabled ? 1 : 0;
      }
      const st = mod._eq_wasm_set_pro_peq(
        this.handle,
        enabled ? 1 : 0,
        safePhase,
        count,
        ptrTypes,
        ptrFreqs,
        ptrGains,
        ptrQs,
        ptrEn
      );
      return { ok: st === 0, backend: "wasm", bandCount: count, phaseMode: safePhase };
    } finally {
      mod._free(ptrTypes);
      mod._free(ptrFreqs);
      mod._free(ptrGains);
      mod._free(ptrQs);
      mod._free(ptrEn);
    }
  }

  setDynamicEq({ enabled = false, bands = [] } = {}) {
    const safeBands = (Array.isArray(bands) ? bands : []).slice(0, 8).map((b) => ({
      enabled: b?.enabled !== false,
      frequencyHz: clamp(Number(b?.frequencyHz ?? 1000) || 1000, 20, 20000),
      q: clamp(Number(b?.q ?? 1.8) || 1.8, 0.25, 16),
      thresholdDb: clamp(Number(b?.thresholdDb ?? -18) || -18, -60, 0),
      ratio: clamp(Number(b?.ratio ?? 2.5) || 2.5, 1.0, 20.0),
      maxCutDb: clamp(Number(b?.maxCutDb ?? 6.0) || 6.0, 0, 24),
      attackMs: clamp(Number(b?.attackMs ?? 10.0) || 10.0, 0.5, 250),
      releaseMs: clamp(Number(b?.releaseMs ?? 120.0) || 120.0, 10, 2000)
    }));
    this.state.dynamicEqEnabled = Boolean(enabled);
    this.state.dynamicEqBands = safeBands;

    if (!this.isActive || typeof this.module._eq_wasm_set_dynamic_eq !== "function") {
      return { ok: true, backend: "js-fallback", bandCount: safeBands.length };
    }
    const mod = this.module;
    const count = safeBands.length;
    const alloc = Math.max(1, count);
    const pFreqs = mod._malloc(alloc * 8);
    const pQs = mod._malloc(alloc * 8);
    const pThr = mod._malloc(alloc * 8);
    const pRat = mod._malloc(alloc * 8);
    const pCut = mod._malloc(alloc * 8);
    const pAtk = mod._malloc(alloc * 8);
    const pRel = mod._malloc(alloc * 8);
    const pEn = mod._malloc(alloc * 4);
    try {
      for (let i = 0; i < count; i += 1) {
        mod.HEAPF64[(pFreqs >> 3) + i] = safeBands[i].frequencyHz;
        mod.HEAPF64[(pQs >> 3) + i] = safeBands[i].q;
        mod.HEAPF64[(pThr >> 3) + i] = safeBands[i].thresholdDb;
        mod.HEAPF64[(pRat >> 3) + i] = safeBands[i].ratio;
        mod.HEAPF64[(pCut >> 3) + i] = safeBands[i].maxCutDb;
        mod.HEAPF64[(pAtk >> 3) + i] = safeBands[i].attackMs;
        mod.HEAPF64[(pRel >> 3) + i] = safeBands[i].releaseMs;
        mod.HEAP32[(pEn >> 2) + i] = safeBands[i].enabled ? 1 : 0;
      }
      const st = mod._eq_wasm_set_dynamic_eq(
        this.handle,
        enabled ? 1 : 0,
        count,
        pFreqs,
        pQs,
        pThr,
        pRat,
        pCut,
        pAtk,
        pRel,
        pEn
      );
      return { ok: st === 0, backend: "wasm", bandCount: count };
    } finally {
      mod._free(pFreqs);
      mod._free(pQs);
      mod._free(pThr);
      mod._free(pRat);
      mod._free(pCut);
      mod._free(pAtk);
      mod._free(pRel);
      mod._free(pEn);
    }
  }

  setMidSideEq({
    enabled = false,
    stereoWidth = 1.0,
    monoBassCutoffHz = 0.0,
    midBands = [],
    sideBands = []
  } = {}) {
    const mapBand = (b) => ({
      type: resolveFilterTypeId(b?.type),
      frequencyHz: clamp(Number(b?.frequencyHz ?? 1000) || 1000, 20, 20000),
      gainDb: clamp(Number(b?.gainDb ?? 0) || 0, -18, 18),
      q: clamp(Number(b?.q ?? 1.41) || 1.41, 0.25, 16)
    });
    const safeMid = (Array.isArray(midBands) ? midBands : []).slice(0, 6).map(mapBand);
    const safeSide = (Array.isArray(sideBands) ? sideBands : []).slice(0, 6).map(mapBand);
    const safeWidth = clamp(Number(stereoWidth ?? 1.0), 0.0, 2.0);
    const safeMonoHz = Number(monoBassCutoffHz || 0) <= 0 ? 0.0 : clamp(Number(monoBassCutoffHz), 40.0, 250.0);

    this.state.midSideEnabled = Boolean(enabled);
    this.state.stereoWidth = safeWidth;
    this.state.monoBassCutoffHz = safeMonoHz;
    this.state.midBands = safeMid;
    this.state.sideBands = safeSide;

    if (!this.isActive || typeof this.module._eq_wasm_set_mid_side !== "function") {
      return { ok: true, backend: "js-fallback", midCount: safeMid.length, sideCount: safeSide.length };
    }
    const mod = this.module;
    const mAlloc = Math.max(1, safeMid.length);
    const sAlloc = Math.max(1, safeSide.length);
    const mT = mod._malloc(mAlloc * 4);
    const mF = mod._malloc(mAlloc * 8);
    const mG = mod._malloc(mAlloc * 8);
    const mQ = mod._malloc(mAlloc * 8);
    const sT = mod._malloc(sAlloc * 4);
    const sF = mod._malloc(sAlloc * 8);
    const sG = mod._malloc(sAlloc * 8);
    const sQ = mod._malloc(sAlloc * 8);
    try {
      for (let i = 0; i < safeMid.length; i += 1) {
        mod.HEAP32[(mT >> 2) + i] = safeMid[i].type;
        mod.HEAPF64[(mF >> 3) + i] = safeMid[i].frequencyHz;
        mod.HEAPF64[(mG >> 3) + i] = safeMid[i].gainDb;
        mod.HEAPF64[(mQ >> 3) + i] = safeMid[i].q;
      }
      for (let i = 0; i < safeSide.length; i += 1) {
        mod.HEAP32[(sT >> 2) + i] = safeSide[i].type;
        mod.HEAPF64[(sF >> 3) + i] = safeSide[i].frequencyHz;
        mod.HEAPF64[(sG >> 3) + i] = safeSide[i].gainDb;
        mod.HEAPF64[(sQ >> 3) + i] = safeSide[i].q;
      }
      const st = mod._eq_wasm_set_mid_side(
        this.handle,
        enabled ? 1 : 0,
        safeWidth,
        safeMonoHz,
        safeMid.length,
        mT, mF, mG, mQ,
        safeSide.length,
        sT, sF, sG, sQ
      );
      return { ok: st === 0, backend: "wasm", midCount: safeMid.length, sideCount: safeSide.length };
    } finally {
      mod._free(mT); mod._free(mF); mod._free(mG); mod._free(mQ);
      mod._free(sT); mod._free(sF); mod._free(sG); mod._free(sQ);
    }
  }

  setConvolver({ enabled = false, wet = 1.0, gainDb = 0.0 } = {}) {
    this.state.convolverEnabled = Boolean(enabled);
    this.state.convolverWet = clamp(Number(wet ?? 1.0), 0.0, 1.0);
    this.state.convolverGainDb = clamp(Number(gainDb ?? 0.0), -24.0, 24.0);
    if (!this.isActive || typeof this.module._eq_wasm_set_convolver !== "function") {
      return { ok: true, backend: "js-fallback" };
    }
    const st = this.module._eq_wasm_set_convolver(
      this.handle,
      enabled ? 1 : 0,
      this.state.convolverWet,
      this.state.convolverGainDb
    );
    return { ok: st === 0, backend: "wasm" };
  }

  loadIrWav(wavBytes) {
    const bytes = wavBytes instanceof Uint8Array ? wavBytes : new Uint8Array(wavBytes || 0);
    if (bytes.length < 44) return { ok: false, backend: this.isActive ? "wasm" : "js-fallback" };
    this.state.convolverIrFrames = Math.max(1, Math.floor((bytes.length - 44) / 4));
    if (!this.isActive || typeof this.module._eq_wasm_load_ir_wav !== "function") {
      return { ok: true, backend: "js-fallback", byteLength: bytes.length };
    }
    const mod = this.module;
    const ptr = mod._malloc(bytes.length);
    try {
      mod.HEAPU8.set(bytes, ptr);
      const st = mod._eq_wasm_load_ir_wav(this.handle, ptr, bytes.length);
      return { ok: st === 0, backend: "wasm", byteLength: bytes.length };
    } finally {
      mod._free(ptr);
    }
  }

  loadIrPcm(leftF32, rightF32) {
    const frames = Math.min(leftF32?.length || 0, rightF32?.length || 0);
    if (frames <= 0) return { ok: false, backend: this.isActive ? "wasm" : "js-fallback" };
    this.state.convolverIrFrames = frames;
    if (!this.isActive || typeof this.module._eq_wasm_load_ir_pcm !== "function") {
      return { ok: true, backend: "js-fallback", frames };
    }
    const mod = this.module;
    const pL = mod._malloc(frames * 4);
    const pR = mod._malloc(frames * 4);
    try {
      mod.HEAPF32.set(leftF32.subarray(0, frames), pL >> 2);
      mod.HEAPF32.set(rightF32.subarray(0, frames), pR >> 2);
      const st = mod._eq_wasm_load_ir_pcm(this.handle, pL, pR, frames);
      return { ok: st === 0, backend: "wasm", frames };
    } finally {
      mod._free(pL);
      mod._free(pR);
    }
  }

  clearIr() {
    this.state.convolverIrFrames = 0;
    if (!this.isActive || typeof this.module._eq_wasm_clear_ir !== "function") {
      return { ok: true, backend: "js-fallback" };
    }
    return { ok: this.module._eq_wasm_clear_ir(this.handle) === 0, backend: "wasm" };
  }

  loadHrtfIr(leftF32, rightF32) {
    const frames = Math.min(leftF32?.length || 0, rightF32?.length || 0);
    if (frames <= 0) return { ok: false, backend: this.isActive ? "wasm" : "js-fallback" };
    this.state.hrtfIrFrames = frames;
    if (!this.isActive || typeof this.module._eq_wasm_load_hrtf_ir !== "function") {
      return { ok: true, backend: "js-fallback", frames };
    }
    const mod = this.module;
    const pL = mod._malloc(frames * 4);
    const pR = mod._malloc(frames * 4);
    try {
      mod.HEAPF32.set(leftF32.subarray(0, frames), pL >> 2);
      mod.HEAPF32.set(rightF32.subarray(0, frames), pR >> 2);
      const st = mod._eq_wasm_load_hrtf_ir(this.handle, pL, pR, frames);
      return { ok: st === 0, backend: "wasm", frames };
    } finally {
      mod._free(pL);
      mod._free(pR);
    }
  }

  beginLtasReference() {
    this._ltasRefAccum.fill(0);
    this._ltasRefFrames = 0;
    if (this.isActive && typeof this.module._eq_wasm_ltas_begin_reference === "function") {
      return this.module._eq_wasm_ltas_begin_reference(this.handle) === 0;
    }
    return true;
  }

  feedLtasReference(leftF32, rightF32) {
    const frames = Math.min(leftF32?.length || 0, rightF32?.length || 0);
    if (frames <= 0) return false;
    const mono = new Float32Array(frames);
    for (let i = 0; i < frames; i += 1) mono[i] = 0.5 * (leftF32[i] + rightF32[i]);
    for (let b = 0; b < 16; b += 1) {
      this._ltasRefAccum[b] += estimateBandDbGoertzel(mono, this.sampleRate, CORE_LTAS_CENTER_FREQS_HZ[b]);
    }
    this._ltasRefFrames += 1;

    if (!this.isActive || typeof this.module._eq_wasm_ltas_feed_reference !== "function") {
      return true;
    }
    const mod = this.module;
    const pL = mod._malloc(frames * 4);
    const pR = mod._malloc(frames * 4);
    try {
      mod.HEAPF32.set(leftF32.subarray(0, frames), pL >> 2);
      mod.HEAPF32.set(rightF32.subarray(0, frames), pR >> 2);
      return mod._eq_wasm_ltas_feed_reference(this.handle, pL, pR, frames) === 0;
    } finally {
      mod._free(pL);
      mod._free(pR);
    }
  }

  beginLtasTarget() {
    this._ltasTargetAccum.fill(0);
    this._ltasTargetFrames = 0;
    if (this.isActive && typeof this.module._eq_wasm_ltas_begin_target === "function") {
      return this.module._eq_wasm_ltas_begin_target(this.handle) === 0;
    }
    return true;
  }

  feedLtasTarget(leftF32, rightF32) {
    const frames = Math.min(leftF32?.length || 0, rightF32?.length || 0);
    if (frames <= 0) return false;
    const mono = new Float32Array(frames);
    for (let i = 0; i < frames; i += 1) mono[i] = 0.5 * (leftF32[i] + rightF32[i]);
    for (let b = 0; b < 16; b += 1) {
      this._ltasTargetAccum[b] += estimateBandDbGoertzel(mono, this.sampleRate, CORE_LTAS_CENTER_FREQS_HZ[b]);
    }
    this._ltasTargetFrames += 1;

    if (!this.isActive || typeof this.module._eq_wasm_ltas_feed_target !== "function") {
      return true;
    }
    const mod = this.module;
    const pL = mod._malloc(frames * 4);
    const pR = mod._malloc(frames * 4);
    try {
      mod.HEAPF32.set(leftF32.subarray(0, frames), pL >> 2);
      mod.HEAPF32.set(rightF32.subarray(0, frames), pR >> 2);
      return mod._eq_wasm_ltas_feed_target(this.handle, pL, pR, frames) === 0;
    } finally {
      mod._free(pL);
      mod._free(pR);
    }
  }

  computeLtasMatchEq({ maxGainDb = 9.0, applyToProPeq = true } = {}) {
    const safeMax = clamp(Number(maxGainDb || 9.0), 1.0, 18.0);
    if (this.isActive && typeof this.module._eq_wasm_ltas_compute_match_eq === "function") {
      const mod = this.module;
      const pF = mod._malloc(16 * 8);
      const pG = mod._malloc(16 * 8);
      const pQ = mod._malloc(16 * 8);
      try {
        const count = mod._eq_wasm_ltas_compute_match_eq(
          this.handle,
          safeMax,
          applyToProPeq ? 1 : 0,
          pF,
          pG,
          pQ
        );
        if (count > 0) {
          const bands = [];
          for (let i = 0; i < Math.min(16, count); i += 1) {
            bands.push({
              enabled: true,
              type: "peak",
              frequencyHz: mod.HEAPF64[(pF >> 3) + i],
              gainDb: mod.HEAPF64[(pG >> 3) + i],
              q: mod.HEAPF64[(pQ >> 3) + i]
            });
          }
          if (applyToProPeq) {
            this.state.proPeqEnabled = true;
            this.state.proPeqBands = bands;
          }
          return { ok: true, backend: "wasm", bands };
        }
      } finally {
        mod._free(pF);
        mod._free(pG);
        mod._free(pQ);
      }
    }

    if (this._ltasRefFrames <= 0 || this._ltasTargetFrames <= 0) {
      return { ok: false, backend: "js-fallback", bands: [] };
    }
    const rawDeltas = [];
    let meanDelta = 0;
    for (let b = 0; b < 16; b += 1) {
      const refDb = this._ltasRefAccum[b] / this._ltasRefFrames;
      const tgtDb = this._ltasTargetAccum[b] / this._ltasTargetFrames;
      const delta = refDb - tgtDb;
      rawDeltas.push(delta);
      meanDelta += delta;
    }
    meanDelta /= 16;
    const bands = CORE_LTAS_CENTER_FREQS_HZ.map((freqHz, idx) => ({
      enabled: true,
      type: "peak",
      frequencyHz: freqHz,
      gainDb: Number(clamp(rawDeltas[idx] - meanDelta, -safeMax, safeMax).toFixed(2)),
      q: 1.85
    }));
    if (applyToProPeq) {
      this.state.proPeqEnabled = true;
      this.state.proPeqBands = bands;
    }
    return { ok: true, backend: "js-fallback", bands };
  }

  readTelemetry() {
    if (!this.isActive || typeof this.module._eq_wasm_get_telemetry_array !== "function") {
      return {
        backend: "js-fallback",
        inputRmsDbfs: -120,
        outputRmsDbfs: -120,
        outputTruePeakDbfs: -120,
        momentaryLufs: -70,
        shortTermLufs: -70,
        integratedLufs: -70,
        limiterGainReductionDb: 0,
        resonanceAvgReductionDb: 0,
        latencySamples: 0
      };
    }
    const st = this.module._eq_wasm_get_telemetry_array(this.handle, this.ptrTel);
    if (st !== 0) return null;
    const base = this.ptrTel >> 3;
    const h = this.module.HEAPF64;
    return {
      backend: "wasm",
      inputRmsDbfs: h[base],
      outputRmsDbfs: h[base + 1],
      outputTruePeakDbfs: h[base + 2],
      momentaryLufs: h[base + 3],
      shortTermLufs: h[base + 4],
      integratedLufs: h[base + 5],
      limiterGainReductionDb: h[base + 6],
      resonanceAvgReductionDb: h[base + 7],
      latencySamples: Math.trunc(h[base + 8])
    };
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
