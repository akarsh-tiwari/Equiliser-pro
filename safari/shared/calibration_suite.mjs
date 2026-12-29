// Equiliser Pro v1.0.6 — Part 5 Cross-Platform Calibration, Spatial HRTF & Hardware Lock Suite (Safari / Web Audio)

export const CALIBRATION_ISO_FREQUENCIES_HZ = [31.25, 62.5, 125, 250, 500, 1000, 2000, 4000, 8000, 16000];
export const AUDIOGRAM_TEST_FREQUENCIES_HZ = [250, 500, 1000, 2000, 4000, 8000];

export const TARGET_CURVE_ANCHORS = Object.freeze({
  HARMAN_2019: {
    id: "HARMAN_2019",
    label: "Harman 2019",
    iso10OffsetsDb: [3.8, 3.2, 1.4, -0.4, -0.2, 0.2, 1.4, 2.2, 1.0, 0.4]
  },
  IEF_NEUTRAL: {
    id: "IEF_NEUTRAL",
    label: "IEF Neutral",
    iso10OffsetsDb: [0.0, 0.0, 0.0, 0.0, 0.0, 0.0, 0.0, 0.0, -0.4, -0.8]
  },
  DIFFUSE_FIELD: {
    id: "DIFFUSE_FIELD",
    label: "Diffuse Field",
    iso10OffsetsDb: [-1.6, -1.2, -0.6, 0.0, 0.4, 1.0, 2.2, 2.8, 1.6, 0.8]
  },
  BK_5128: {
    id: "BK_5128",
    label: "B&K 5128",
    iso10OffsetsDb: [2.2, 1.8, 0.6, -0.2, 0.0, 0.4, 0.8, 1.2, 1.6, 2.2]
  }
});

const TARGET_CURVE_ANCHOR_CHAIN = [
  TARGET_CURVE_ANCHORS.HARMAN_2019,
  TARGET_CURVE_ANCHORS.IEF_NEUTRAL,
  TARGET_CURVE_ANCHORS.DIFFUSE_FIELD,
  TARGET_CURVE_ANCHORS.BK_5128
];

function clamp(v, lo, hi) {
  const n = Number(v);
  if (!Number.isFinite(n)) return lo;
  return Math.max(lo, Math.min(hi, n));
}

export function computeTargetCurveMorph(state = {}) {
  const enabled = state.enabled !== false;
  if (!enabled) {
    return {
      bandOffsetsDb: new Array(10).fill(0),
      unityPreampTrimDb: 0,
      peakBoostDb: 0
    };
  }
  let primary;
  let secondary;
  let m;
  if (typeof state.morphPosition === "number" && !state.primaryAnchor && !state.secondaryAnchor) {
    const pos = clamp(state.morphPosition, 0, 1);
    const scaled = pos * 3;
    const leftIdx = Math.max(0, Math.min(2, Math.floor(scaled)));
    primary = TARGET_CURVE_ANCHOR_CHAIN[leftIdx];
    secondary = TARGET_CURVE_ANCHOR_CHAIN[leftIdx + 1];
    m = clamp(scaled - leftIdx, 0, 1);
  } else {
    primary = TARGET_CURVE_ANCHORS[state.primaryAnchor] || TARGET_CURVE_ANCHORS.HARMAN_2019;
    secondary = TARGET_CURVE_ANCHORS[state.secondaryAnchor] || TARGET_CURVE_ANCHORS.IEF_NEUTRAL;
    m = clamp(state.morphAmount ?? 0, 0, 1);
  }
  const tilt = clamp(state.tiltDbPerOct ?? state.tiltDbPerOctave ?? 0, -2, 2);
  const shelf = clamp(state.bassShelfDb ?? 0, -6, 9);

  const offsets = new Array(10);
  let peakBoost = 0;
  for (let i = 0; i < 10; i++) {
    const f = CALIBRATION_ISO_FREQUENCIES_HZ[i];
    const morphed = primary.iso10OffsetsDb[i] + (secondary.iso10OffsetsDb[i] - primary.iso10OffsetsDb[i]) * m;
    const octaves = Math.log2(Math.max(f, 20) / 1000);
    const tiltDb = tilt * octaves;
    const shelfWeight = 1 / (1 + Math.pow(f / 105, 2.2));
    const shelfDb = shelf * shelfWeight;
    const val = clamp(morphed + tiltDb + shelfDb, -12, 12);
    offsets[i] = Math.round(val * 100) / 100;
    if (offsets[i] > peakBoost) peakBoost = offsets[i];
  }
  const midAvg = (offsets[4] + offsets[5] + offsets[6]) / 3;
  const unityPreampTrimDb = Math.round(Math.min(0, Math.max(-9, -Math.max(peakBoost * 0.55, midAvg))) * 100) / 100;
  return {
    bandOffsetsDb: offsets,
    unityPreampTrimDb,
    peakBoostDb: Math.round(peakBoost * 100) / 100
  };
}

export function evaluateTargetCurveMorphAtHz(freqHz, state = {}) {
  if (state.enabled === false) return 0;
  const { bandOffsetsDb } = computeTargetCurveMorph(state);
  const f = clamp(freqHz, 20, 20000);
  if (f <= CALIBRATION_ISO_FREQUENCIES_HZ[0]) return bandOffsetsDb[0];
  if (f >= CALIBRATION_ISO_FREQUENCIES_HZ[9]) return bandOffsetsDb[9];
  const logF = Math.log2(f);
  for (let i = 0; i < 9; i++) {
    const f0 = CALIBRATION_ISO_FREQUENCIES_HZ[i];
    const f1 = CALIBRATION_ISO_FREQUENCIES_HZ[i + 1];
    if (f >= f0 && f <= f1) {
      const frac = (logF - Math.log2(f0)) / (Math.log2(f1) - Math.log2(f0));
      return bandOffsetsDb[i] + (bandOffsetsDb[i + 1] - bandOffsetsDb[i]) * frac;
    }
  }
  return 0;
}

export class ReferenceTrackMatchEqEngine {
  static CAPTURE_DURATION_SEC = 10.0;

  constructor() {
    this.reset();
  }

  reset() {
    this.energySum = new Array(10).fill(0);
    this.frameCount = 0;
    this.elapsedSec = 0;
  }

  feedSpectrumFrame(bandDb10, deltaSec = 0.1) {
    if (!Array.isArray(bandDb10) || bandDb10.length < 10) return;
    for (let i = 0; i < 10; i++) {
      const db = clamp(bandDb10[i], -96, 12);
      this.energySum[i] += Math.pow(10, db / 10);
    }
    this.frameCount += 1;
    const nextElapsed = Math.min(ReferenceTrackMatchEqEngine.CAPTURE_DURATION_SEC, this.elapsedSec + Math.max(0.01, deltaSec));
    this.elapsedSec = Math.round(nextElapsed * 1000) / 1000;
  }

  solveMatchEq(currentPlaybackDb10 = [1.0, 0.8, 0.4, 0, 0, 0, 0.2, 0.4, 0, -0.4], maxCorrectionDb = 6.0) {
    const count = Math.max(1, this.frameCount);
    const refDb = this.energySum.map((sum) => 10 * Math.log10(Math.max(1e-9, sum / count)));
    const targetDb = Array.from({ length: 10 }, (_, i) => Number(currentPlaybackDb10[i] ?? 0));
    const refMean = refDb.reduce((a, b) => a + b, 0) / 10;
    const targetMean = targetDb.reduce((a, b) => a + b, 0) / 10;

    const rawDelta = new Array(10);
    for (let i = 0; i < 10; i++) {
      rawDelta[i] = clamp(((refDb[i] - refMean) - (targetDb[i] - targetMean)) * 0.72, -maxCorrectionDb, maxCorrectionDb);
    }
    const smoothed = new Array(10);
    for (let i = 0; i < 10; i++) {
      const prev = rawDelta[Math.max(0, i - 1)];
      const cur = rawDelta[i];
      const next = rawDelta[Math.min(9, i + 1)];
      smoothed[i] = 0.25 * prev + 0.50 * cur + 0.25 * next;
    }
    const smMean = smoothed.reduce((a, b) => a + b, 0) / 10;
    const correctionBandDb = smoothed.map((v) => Math.round(clamp(v - smMean, -maxCorrectionDb, maxCorrectionDb) * 10) / 10);
    return {
      referenceBandDb: refDb,
      targetBandDb: targetDb,
      correctionBandDb,
      capturedSeconds: this.elapsedSec,
      frameCount: this.frameCount
    };
  }
}

export function interpolate6BandAudiogramTo10Iso(thresholds6 = []) {
  const safe6 = Array.from({ length: 6 }, (_, i) => clamp(thresholds6[i] ?? 0, 0, 65));
  return CALIBRATION_ISO_FREQUENCIES_HZ.map((f) => {
    if (f <= AUDIOGRAM_TEST_FREQUENCIES_HZ[0]) return Math.round(safe6[0] * 0.70 * 10) / 10;
    if (f >= AUDIOGRAM_TEST_FREQUENCIES_HZ[5]) return Math.round(safe6[5] * 0.85 * 10) / 10;
    const logF = Math.log2(f);
    for (let i = 0; i < 5; i++) {
      const f0 = AUDIOGRAM_TEST_FREQUENCIES_HZ[i];
      const f1 = AUDIOGRAM_TEST_FREQUENCIES_HZ[i + 1];
      if (f >= f0 && f <= f1) {
        const frac = (logF - Math.log2(f0)) / (Math.log2(f1) - Math.log2(f0));
        return Math.round((safe6[i] + (safe6[i + 1] - safe6[i]) * frac) * 10) / 10;
      }
    }
    return 0;
  });
}

export function buildHearingProfileFrom6Band(left6DbHl, right6DbHl, compensationStrength = 0.45) {
  return {
    schema: "equiliser_hearing_profile_v1",
    enabled: true,
    compensationStrength: clamp(compensationStrength, 0, 1),
    leftEarThresholdsDbHl: interpolate6BandAudiogramTo10Iso(left6DbHl),
    rightEarThresholdsDbHl: interpolate6BandAudiogramTo10Iso(right6DbHl),
    updatedEpochMs: Date.now()
  };
}

export function computePerEarCompensationDb(profile) {
  if (!profile || profile.enabled === false) {
    return { leftDb: new Array(10).fill(0), rightDb: new Array(10).fill(0) };
  }
  const s = clamp(profile.compensationStrength ?? 0.45, 0, 1);
  const leftArr = Array.isArray(profile.leftEarThresholdsDbHl) ? profile.leftEarThresholdsDbHl : new Array(10).fill(0);
  const rightArr = Array.isArray(profile.rightEarThresholdsDbHl) ? profile.rightEarThresholdsDbHl : new Array(10).fill(0);
  const mapBoost = (t) => Math.round(Math.min(9.0, clamp(t, 0, 65) * 0.30 * s) * 100) / 100;
  return {
    leftDb: Array.from({ length: 10 }, (_, i) => mapBoost(leftArr[i] ?? 0)),
    rightDb: Array.from({ length: 10 }, (_, i) => mapBoost(rightArr[i] ?? 0))
  };
}

export function exportHearingProfileJson(profile) {
  return JSON.stringify(
    {
      schema: "equiliser_hearing_profile_v1",
      enabled: profile?.enabled !== false,
      compensationStrength: clamp(profile?.compensationStrength ?? 0.45, 0, 1),
      leftEarThresholdsDbHl: Array.isArray(profile?.leftEarThresholdsDbHl) && profile.leftEarThresholdsDbHl.length === 10
        ? profile.leftEarThresholdsDbHl
        : new Array(10).fill(0),
      rightEarThresholdsDbHl: Array.isArray(profile?.rightEarThresholdsDbHl) && profile.rightEarThresholdsDbHl.length === 10
        ? profile.rightEarThresholdsDbHl
        : new Array(10).fill(0),
      updatedEpochMs: Number(profile?.updatedEpochMs) || Date.now()
    },
    null,
    2
  );
}

export function importHearingProfileJson(rawJson) {
  try {
    const parsed = typeof rawJson === "string" ? JSON.parse(rawJson) : rawJson;
    if (!parsed || typeof parsed !== "object") return null;
    if (!Array.isArray(parsed.leftEarThresholdsDbHl) || !Array.isArray(parsed.rightEarThresholdsDbHl)) return null;
    return {
      schema: parsed.schema || "equiliser_hearing_profile_v1",
      enabled: parsed.enabled !== false,
      compensationStrength: clamp(parsed.compensationStrength ?? 0.45, 0, 1),
      leftEarThresholdsDbHl: Array.from({ length: 10 }, (_, i) => clamp(parsed.leftEarThresholdsDbHl[i] ?? 0, 0, 65)),
      rightEarThresholdsDbHl: Array.from({ length: 10 }, (_, i) => clamp(parsed.rightEarThresholdsDbHl[i] ?? 0, 0, 65)),
      updatedEpochMs: Number(parsed.updatedEpochMs) || Date.now()
    };
  } catch {
    return null;
  }
}

export function generateLogSineSweep(durationSec = 5.0, sampleRate = 48000, startHz = 20, endHz = 18000, amplitude = 0.25) {
  const total = Math.max(1, Math.floor(durationSec * sampleRate));
  const out = new Float32Array(total);
  const k = durationSec / Math.log(endHz / startHz);
  const fade = Math.min(Math.floor(total / 10), Math.floor(0.05 * sampleRate));
  for (let n = 0; n < total; n++) {
    const t = n / sampleRate;
    const phase = 2 * Math.PI * startHz * k * (Math.exp(t / k) - 1);
    let env = 1.0;
    if (n < fade) env = n / Math.max(1, fade);
    else if (n > total - fade) env = (total - n) / Math.max(1, fade);
    out[n] = Math.sin(phase) * amplitude * env;
  }
  return out;
}

function goertzelMag(pcm, targetHz, sampleRate) {
  const omega = (2 * Math.PI * targetHz) / sampleRate;
  const coeff = 2 * Math.cos(omega);
  let sPrev = 0;
  let sPrev2 = 0;
  for (let i = 0; i < pcm.length; i++) {
    const s = pcm[i] + coeff * sPrev - sPrev2;
    sPrev2 = sPrev;
    sPrev = s;
  }
  return Math.sqrt(Math.max(0, sPrev2 * sPrev2 + sPrev * sPrev - coeff * sPrev * sPrev2));
}

export function analyzeMicSweepResponse(pcm, mode = "SPEAKER_RESONANCE", sampleRate = 48000) {
  const n = Math.max(1, pcm.length);
  const measuredDb = CALIBRATION_ISO_FREQUENCIES_HZ.map((f) => {
    const mag = goertzelMag(pcm, f, sampleRate);
    return 20 * Math.log10(Math.max(1e-7, mag / n));
  });
  const midRef = (measuredDb[4] + measuredDb[5] + measuredDb[6]) / 3;
  const relative = measuredDb.map((v) => v - midRef);
  const correction = new Array(10).fill(0);

  let detectedPeakHz = 1000;
  let detectedPeakExcessDb = 0;
  for (let i = 0; i < 10; i++) {
    if (relative[i] > detectedPeakExcessDb) {
      detectedPeakExcessDb = relative[i];
      detectedPeakHz = Math.round(CALIBRATION_ISO_FREQUENCIES_HZ[i]);
    }
  }

  let earSealQuality = null;
  if (mode === "SPEAKER_RESONANCE") {
    for (let i = 0; i < 10; i++) {
      if (relative[i] > 2.5) correction[i] = Math.max(-6.5, -(relative[i] - 1.5) * 0.72);
      else if (i >= 5 && relative[i] < -3.0) correction[i] = Math.min(4.0, -(relative[i] + 2.0) * 0.45);
    }
  } else if (mode === "ROOM_MODES") {
    for (let i = 0; i < 10; i++) {
      if (i <= 3 && relative[i] > 2.0) correction[i] = Math.max(-8.0, -(relative[i] - 1.0) * 0.80);
      else if (relative[i] > 3.0) correction[i] = Math.max(-5.0, -(relative[i] - 2.0) * 0.55);
    }
  } else if (mode === "EAR_SEAL_CHECK") {
    const subAvg = (relative[0] + relative[1]) * 0.5;
    if (subAvg < -8.0) {
      earSealQuality = "POOR_SEAL";
      correction[0] = 5.5;
      correction[1] = 4.2;
      correction[2] = 1.8;
    } else if (subAvg < -3.5) {
      earSealQuality = "MINOR_LEAK";
      correction[0] = 3.0;
      correction[1] = 2.0;
      correction[2] = 0.8;
    } else {
      earSealQuality = "OPTIMAL";
    }
  }

  return {
    mode,
    measuredBandDb: relative,
    correctivePeqDb: correction.map((v) => Math.round(v * 10) / 10),
    detectedPeakHz,
    detectedPeakExcessDb: Math.round(detectedPeakExcessDb * 10) / 10,
    earSealQuality
  };
}

export function computeHrtfHeadTrackingOffsetsDb(
  freqHz,
  azimuthDeg = 0,
  elevationDeg = 0,
  headTrackingEnabled = true,
  bs2bEnabled = false
) {
  let leftDb = 0;
  let rightDb = 0;
  const f = Math.max(20, Number(freqHz) || 1000);
  if (headTrackingEnabled) {
    const azRad = (clamp(azimuthDeg, -90, 90) * Math.PI) / 180;
    const shadowWeight = 1 / (1 + Math.pow(700 / f, 1.8));
    const ildHalf = Math.sin(azRad) * 3.6 * shadowWeight;
    leftDb -= ildHalf;
    rightDb += ildHalf;

    const elFactor = clamp(elevationDeg / 60, -1, 1);
    const pinnaWindow = Math.exp(-Math.pow(Math.log2(f / 6500) / 0.85, 2));
    const pinnaDb = elFactor * 2.2 * pinnaWindow;
    leftDb += pinnaDb;
    rightDb += pinnaDb;
  }
  if (bs2bEnabled) {
    const lowWeight = 1 / (1 + Math.pow(f / 700, 2));
    const delta = 1.4 * lowWeight - 0.7 * (1 - lowWeight);
    leftDb += delta;
    rightDb += delta;
  }
  return {
    leftDb: Math.round(clamp(leftDb, -6, 6) * 1000) / 1000,
    rightDb: Math.round(clamp(rightDb, -6, 6) * 1000) / 1000
  };
}

export function generateDiagnosticSignal(mode, options = {}) {
  const sampleRate = options.sampleRate || 48000;
  const durationSec = options.durationSec || 0.25;
  const frames = Math.max(1, Math.floor(durationSec * sampleRate));

  if (mode === "FREQUENCY_SWEEP") {
    const mono = generateLogSineSweep(durationSec, sampleRate, options.startHz || 20, options.endHz || 20000, 0.30);
    return { left: mono, right: new Float32Array(mono) };
  }

  if (mode === "LR_PHASE_CHECK") {
    const subMode = options.phaseMode || "IN_PHASE_0_DEG";
    const freqHz = options.freqHz || 440;
    const left = new Float32Array(frames);
    const right = new Float32Array(frames);
    for (let i = 0; i < frames; i++) {
      const tone = 0.32 * Math.sin((2 * Math.PI * freqHz * i) / sampleRate);
      if (subMode === "LEFT_ONLY") {
        left[i] = tone;
      } else if (subMode === "RIGHT_ONLY") {
        right[i] = tone;
      } else if (subMode === "OUT_OF_PHASE_180_DEG") {
        left[i] = tone;
        right[i] = -tone;
      } else {
        left[i] = tone;
        right[i] = tone;
      }
    }
    return { left, right };
  }

  if (mode === "BASS_RATTLE_TEST") {
    const freqHz = clamp(options.freqHz ?? 40, 20, 100);
    const mono = new Float32Array(frames);
    for (let i = 0; i < frames; i++) {
      mono[i] = 0.45 * Math.sin((2 * Math.PI * freqHz * i) / sampleRate);
    }
    return { left: mono, right: new Float32Array(mono) };
  }

  // NOISE_GENERATOR (PINK / WHITE / BROWN)
  const color = String(options.noiseColor || "PINK").toUpperCase();
  const mono = new Float32Array(frames);
  let seed = (options.seed || 0x5eed1234) >>> 0;
  let b0 = 0, b1 = 0, b2 = 0, b3 = 0, b4 = 0, b5 = 0, b6 = 0;
  let brown = 0;
  for (let i = 0; i < frames; i++) {
    seed ^= (seed << 13) >>> 0;
    seed ^= (seed >>> 17) >>> 0;
    seed ^= (seed << 5) >>> 0;
    const white = (seed / 0xffffffff) * 2 - 1;
    let s = white * 0.28;
    if (color === "PINK") {
      b0 = 0.99886 * b0 + white * 0.0555179;
      b1 = 0.99332 * b1 + white * 0.0750759;
      b2 = 0.96900 * b2 + white * 0.1538520;
      b3 = 0.86650 * b3 + white * 0.3104856;
      b4 = 0.55000 * b4 + white * 0.5329522;
      b5 = -0.7616 * b5 - white * 0.0168980;
      const pink = b0 + b1 + b2 + b3 + b4 + b5 + b6 + white * 0.5362;
      b6 = white * 0.115926;
      s = pink * 0.06;
    } else if (color === "BROWN") {
      brown = (brown + 0.02 * white) / 1.02;
      s = brown * 0.85;
    }
    mono[i] = clamp(s, -0.92, 0.92);
  }
  return { left: mono, right: new Float32Array(mono) };
}

export function classifyBluetoothCodec(deviceName = "") {
  const lower = String(deviceName || "").toLowerCase();
  if (!lower) return { codec: "NONE", label: "Wired / Direct", bitrateKbps: 0, isHighRes: false };
  if (lower.includes("ldac") || lower.includes("wh-1000") || lower.includes("wf-1000")) {
    return { codec: "LDAC_990", label: "LDAC 990 kbps", bitrateKbps: 990, isHighRes: true };
  }
  if (lower.includes("aptx lossless") || lower.includes("lossless")) {
    return { codec: "APTX_LOSSLESS", label: "aptX Lossless", bitrateKbps: 1200, isHighRes: true };
  }
  if (lower.includes("aptx adaptive") || lower.includes("momentum")) {
    return { codec: "APTX_ADAPTIVE", label: "aptX Adaptive", bitrateKbps: 420, isHighRes: true };
  }
  if (lower.includes("airpods") || lower.includes("beats") || lower.includes("aac")) {
    return { codec: "AAC", label: "AAC 256 kbps", bitrateKbps: 256, isHighRes: false };
  }
  return { codec: "SBC", label: "SBC 328 kbps", bitrateKbps: 328, isHighRes: false };
}

export function detectUsbDacProfile(deviceName = "", maxSampleRateHz = 192000) {
  const lower = String(deviceName || "").toLowerCase();
  if (lower.includes("fiio") || lower.includes("btr") || lower.includes("ka1") || lower.includes("ka3") || lower.includes("ka5") || lower.includes("ka13")) {
    return { brand: "FiiO", model: deviceName, maxSampleRateHz: Math.max(maxSampleRateHz, 192000), supportsMixerBypass: true, recommendedPresetId: "crinacle_ief_sub" };
  }
  if (lower.includes("moondrop") || lower.includes("dawn") || lower.includes("moonriver")) {
    return { brand: "Moondrop", model: deviceName, maxSampleRateHz: Math.max(maxSampleRateHz, 192000), supportsMixerBypass: true, recommendedPresetId: "harman_ie_tws" };
  }
  if (lower.includes("apple") && (lower.includes("usb-c") || lower.includes("dongle") || lower.includes("headphone adapter"))) {
    return { brand: "Apple", model: "Apple USB-C Audio Dongle", maxSampleRateHz: 48000, supportsMixerBypass: true, recommendedPresetId: "harman_over_ear_2018" };
  }
  if (lower.includes("qudelix") || lower.includes("ibasso") || lower.includes("chord") || lower.includes("ifi") || lower.includes("dragonfly") || lower.includes("usb dac")) {
    return { brand: "External DAC", model: deviceName, maxSampleRateHz: Math.max(maxSampleRateHz, 192000), supportsMixerBypass: true, recommendedPresetId: "crinacle_ief_sub" };
  }
  return null;
}

export function resolveHardwareSampleRateLock(lockMode = "AUTO", supportedRatesHz = [44100, 48000, 96000, 192000], dacMaxRateHz = 192000) {
  const valid = supportedRatesHz.filter((r) => r <= dacMaxRateHz).sort((a, b) => a - b);
  const targets = { SR_48K: 48000, SR_96K: 96000, SR_192K: 192000 };
  const requested = targets[String(lockMode).toUpperCase()] || null;
  if (!requested) return valid[valid.length - 1] || 48000;
  if (valid.includes(requested)) return requested;
  const fallback = valid.filter((r) => r <= requested);
  return fallback[fallback.length - 1] || 48000;
}
