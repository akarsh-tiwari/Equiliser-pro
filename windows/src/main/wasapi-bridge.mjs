import { createRequire } from "node:module";
import path from "node:path";
import { fileURLToPath } from "node:url";

const baseUrl = typeof import.meta !== "undefined" && import.meta.url
  ? import.meta.url
  : `file://${__filename}`;
const require = createRequire(baseUrl);
const baseDir = typeof __dirname !== "undefined" ? __dirname : path.dirname(fileURLToPath(baseUrl));

let nativeAddon = null;
let loadError = null;

function tryLoadNative() {
  if (nativeAddon || loadError) return nativeAddon;
  const candidates = [
    path.resolve(baseDir, "../../build/Release/wasapi_dsp.node"),
    path.resolve(process.resourcesPath || "", "app.asar.unpacked/build/Release/wasapi_dsp.node")
  ];
  for (const candidate of candidates) {
    try {
      nativeAddon = require(candidate);
      return nativeAddon;
    } catch (err) {
      loadError = err;
    }
  }
  return null;
}

export class WasapiBridge {
  constructor() {
    this.addon = tryLoadNative();
    this.capturing = false;
  }

  isNativeAvailable() {
    return Boolean(this.addon);
  }

  listDevices() {
    if (this.addon) {
      try {
        const list = this.addon.listDevices();
        if (Array.isArray(list) && list.length > 0) return list;
      } catch {
      }
    }
    return [
      {
        id: "default-windows-output",
        name: "Windows Default Audio Output (WASAPI)",
        endpointType: "SPEAKER",
        isDefault: true,
        mixSampleRate: 48000,
        supportedSampleRates: [44100, 48000, 96000, 192000]
      }
    ];
  }

  startCapture(deviceId = "") {
    if (!this.addon) return false;
    try {
      this.capturing = Boolean(this.addon.startCapture(deviceId || ""));
      return this.capturing;
    } catch {
      this.capturing = false;
      return false;
    }
  }

  isCapturing() {
    if (!this.addon) return false;
    try {
      return typeof this.addon.isCapturing === "function"
        ? Boolean(this.addon.isCapturing())
        : this.capturing;
    } catch {
      return false;
    }
  }

  stopCapture() {
    if (!this.addon) {
      this.capturing = false;
      return true;
    }
    try {
      this.addon.stopCapture();
    } catch {
    }
    this.capturing = false;
    return true;
  }

  updateDspConfig(config) {
    if (!this.addon) return false;
    try {
      return Boolean(this.addon.updateDspConfig(config));
    } catch {
      return false;
    }
  }

  processAudioBlock(interleavedFloat32, sampleRate = 48000) {
    if (!this.addon || typeof this.addon.processAudioBlock !== "function") return false;
    try {
      return Boolean(this.addon.processAudioBlock(interleavedFloat32, sampleRate));
    } catch {
      return false;
    }
  }

  getSpectrumFrame() {
    if (this.addon) {
      try {
        return this.addon.getSpectrumFrame();
      } catch {
      }
    }
    return {
      bins: new Array(32).fill(0),
      iso10Db: new Array(10).fill(-80),
      bassEnergy: 0,
      vocalEnergy: 0,
      rmsDbfs: -90,
      isPlaying: false,
      idleSuspended: false,
      crossfading: false,
      sampleRate: 48000,
      channels: 2,
      apoActive: false,
      exclusiveModeActive: false,
      lockedSampleRate: 48000
    };
  }

  listAppSessions() {
    if (this.addon && typeof this.addon.listAppSessions === "function") {
      try {
        const sessions = this.addon.listAppSessions();
        if (Array.isArray(sessions)) return sessions;
      } catch {
      }
    }
    return [];
  }

  setAppSessionVolume(pid, volume = 1.0, muted = false) {
    if (this.addon && typeof this.addon.setAppSessionVolume === "function") {
      try {
        return Boolean(
          this.addon.setAppSessionVolume(
            Number(pid) || 0,
            Math.max(0, Math.min(1, Number(volume) || 0)),
            Boolean(muted)
          )
        );
      } catch {
        return false;
      }
    }
    return false;
  }

  getCoreDspVersion() {
    if (this.addon && typeof this.addon.getCoreDspVersion === "function") {
      try {
        return String(this.addon.getCoreDspVersion());
      } catch {
      }
    }
    return "fallback-js";
  }

  setUseCoreDspV2(enabled) {
    if (this.addon && typeof this.addon.setUseCoreDspV2 === "function") {
      try {
        return Boolean(this.addon.setUseCoreDspV2(Boolean(enabled)));
      } catch {
      }
    }
    return false;
  }

  isUseCoreDspV2Enabled() {
    if (this.addon && typeof this.addon.isUseCoreDspV2Enabled === "function") {
      try {
        return Boolean(this.addon.isUseCoreDspV2Enabled());
      } catch {
      }
    }
    return false;
  }

  processCoreDspBlock(interleavedFloat32, sampleRate = 48000) {
    if (this.addon && typeof this.addon.processCoreDspBlock === "function") {
      try {
        return Boolean(this.addon.processCoreDspBlock(interleavedFloat32, sampleRate));
      } catch {
      }
    }
    return false;
  }

  parseCorePeqText(text, formatHint = 0) {
    if (this.addon && typeof this.addon.parseCorePeqText === "function") {
      try {
        return this.addon.parseCorePeqText(String(text || ""), Number(formatHint) || 0);
      } catch {
      }
    }
    return { ok: false, preampDb: 0, bands: [] };
  }

  getCoreDspTelemetry() {
    if (this.addon && typeof this.addon.getCoreDspTelemetry === "function") {
      try {
        return this.addon.getCoreDspTelemetry();
      } catch {
      }
    }
    return {
      inputRmsDbfs: -120,
      outputRmsDbfs: -120,
      outputTruePeakDbfs: -120,
      momentaryLufs: -70,
      shortTermLufs: -70,
      integratedLufs: -70,
      limiterGainReductionDb: 0,
      resonanceAvgReductionDb: 0,
      silenceGateActive: true,
      latencySamples: 0
    };
  }
}
