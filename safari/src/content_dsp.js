import {
  STORAGE_KEY,
  LEGACY_STORAGE_KEYS,
  RAMP_TIME_CONSTANT_SEC,
  ISO_FREQUENCIES,
  BUILT_IN_PRESETS,
  DEFAULT_Q,
  defaultConfig,
  sanitizeConfig,
  getAutoEqProfile,
  effectivePreampDb,
  resolveSiteProfileForHost,
  findPresetById,
  classifyTabAudioContext,
  computeMidSideKaraokeMatrix,
  computeSleepTimerFadeGain,
  computePart5EffectiveOffsets,
  computeHrtfHeadTrackingOffsetsDb,
  SmartAutoPresetTracker
} from "../shared/dsp_core.mjs";
import {
  computePowerModeModifier,
  estimateSplDbA,
  enforceEarHealthSafetyLock
} from "../shared/ecosystem_part6.mjs";
import {
  AI_CONTROL_MODES,
  SafariLiteRtJsV2Engine,
  SafariZeroFeelMorpher,
  SafariProfileIsolationStore
} from "../shared/litert_v2_autopilot.mjs";
import { SafariCoreDspWasmBridge } from "../shared/core_dsp_wasm_bridge.mjs";

(() => {
  if (window.__equiliserSafariHookInstalledV3) return;
  window.__equiliserSafariHookInstalledV3 = true;
  window.__equiliserSafariHookInstalled = true;

  const api = typeof browser !== "undefined" ? browser : (typeof chrome !== "undefined" ? chrome : null);
  const attachedElements = new WeakMap();
  const activeChains = new Set();
  const observedShadowRoots = new WeakSet();
  const autoTracker = new SmartAutoPresetTracker();
  const aiEngine = new SafariLiteRtJsV2Engine({
    hasWebGpu: typeof navigator !== "undefined" && Boolean(navigator.gpu),
    hasWasm: typeof WebAssembly !== "undefined"
  });
  const aiMorpher = new SafariZeroFeelMorpher(1.6);
  const aiStore = new SafariProfileIsolationStore();
  const wasmBridge = new SafariCoreDspWasmBridge();
  const irBufferCache = new Map();

  let currentConfig = defaultConfig();
  let autoOverridePresetId = null;
  let liveAiBandOffsets = new Array(10).fill(0);
  let lastEstimatedSplDbA = 55.0;
  let tabContextInfo = { kind: "streaming_media", recommendedPresetId: null, reason: "init" };
  let sharedAudioCtx = null;
  let edgeOverlayEl = null;
  let rafId = null;
  let autoEvalTimer = null;
  let sleepTimerInterval = null;
  let idleSuspendTimer = null;

  function getOrBuildConvolverIr(ctx, presetName) {
    const key = `${ctx.sampleRate || 48000}:${presetName}`;
    if (irBufferCache.has(key)) return irBufferCache.get(key);
    const sr = ctx.sampleRate || 48000;
    const durSec = presetName === "CONCERT_HALL" ? 0.42 : presetName === "WARM_TAPE" ? 0.04 : 0.16;
    const len = Math.max(64, Math.floor(sr * durSec));
    const buf = ctx.createBuffer(2, len, sr);
    let seed = presetName === "CONCERT_HALL" ? 1337 : presetName === "WARM_TAPE" ? 4242 : 9001;
    const nextRand = () => {
      seed = (seed * 1664525 + 1013904223) >>> 0;
      return (seed / 0xffffffff) * 2 - 1;
    };
    for (let ch = 0; ch < 2; ch++) {
      const data = buf.getChannelData(ch);
      for (let i = 0; i < len; i++) {
        const t = i / len;
        if (i === 0) {
          data[i] = 1.0;
        } else if (presetName === "WARM_TAPE") {
          const decay = Math.exp(-t * 14.0);
          data[i] = Math.sin(i * 0.25 + ch * 0.4) * decay * 0.14;
        } else {
          const decay = Math.pow(1 - t, presetName === "CONCERT_HALL" ? 2.4 : 3.6);
          data[i] = nextRand() * decay * (presetName === "CONCERT_HALL" ? 0.32 : 0.22);
        }
      }
    }
    irBufferCache.set(key, buf);
    return buf;
  }

  // 1. Intercept new Audio(...) & Element.attachShadow so detached <audio>/<video> (Spotify Web, Hotstar, Prime, Netflix) and Shadow DOM media elements never slip by
  try {
    const NativeAudio = window.Audio;
    if (typeof NativeAudio === "function") {
      const PatchedAudio = function (...args) {
        const el = new NativeAudio(...args);
        watchMediaCandidate(el);
        return el;
      };
      PatchedAudio.prototype = NativeAudio.prototype;
      Object.setPrototypeOf(PatchedAudio, NativeAudio);
      window.Audio = PatchedAudio;
    }

    const origCreateElement = Document.prototype.createElement;
    Document.prototype.createElement = function (tagName, options) {
      const el = origCreateElement.call(this, tagName, options);
      const t = String(tagName || "").toLowerCase();
      if (t === "audio" || t === "video") {
        watchMediaCandidate(el);
      }
      return el;
    };

    if (Element.prototype.attachShadow) {
      const origAttachShadow = Element.prototype.attachShadow;
      Element.prototype.attachShadow = function (init) {
        const root = origAttachShadow.call(this, init);
        observeRootForMedia(root);
        return root;
      };
    }
  } catch {
    // Non-fatal in locked frames
  }

  function makeSubShaperCurve() {
    const curve = new Float32Array(257);
    for (let i = 0; i < 257; i++) {
      const x = (i * 2) / 256 - 1;
      curve[i] = x / (1 + Math.abs(x)) + 0.25 * x * x;
    }
    return curve;
  }

  function makeExciterCurve() {
    const curve = new Float32Array(257);
    for (let i = 0; i < 257; i++) {
      const x = (i * 2) / 256 - 1;
      curve[i] = x + 0.35 * x * Math.abs(x);
    }
    return curve;
  }

  function makeCeilingCurve() {
    const ceiling = Math.pow(10, -0.5 / 20);
    const kneeStart = Math.pow(10, -3 / 20);
    const curve = new Float32Array(513);
    for (let i = 0; i < 513; i++) {
      const x = (i * 2) / 512 - 1;
      if (Math.abs(x) <= kneeStart) {
        curve[i] = x;
      } else {
        const s = x < 0 ? -1 : 1;
        const excess = Math.abs(x) - kneeStart;
        const kneeNorm = Math.tanh(excess / 0.12) / Math.tanh((1 - kneeStart) / 0.12);
        curve[i] = s * Math.min(ceiling, kneeStart + (ceiling - kneeStart) * kneeNorm);
      }
    }
    return curve;
  }

  const SUB_CURVE = makeSubShaperCurve();
  const EXCITER_CURVE = makeExciterCurve();
  const CEILING_CURVE = makeCeilingCurve();

  function isMediaStreamOrMse(mediaEl) {
    if (mediaEl.srcObject) return true;
    const src = mediaEl.currentSrc || mediaEl.src || "";
    return src.startsWith("blob:") || src.startsWith("data:") || src === "";
  }

  function isCorsSafeForWebAudio(mediaEl) {
    if (isMediaStreamOrMse(mediaEl)) return true;
    if (mediaEl.crossOrigin) return true;
    const src = mediaEl.currentSrc || mediaEl.src || "";
    try {
      const u = new URL(src, window.location.href);
      return u.origin === window.location.origin;
    } catch {
      return false;
    }
  }

  function ensureAudioContext() {
    if (!sharedAudioCtx) {
      const Ctx = window.AudioContext || window.webkitAudioContext;
      if (!Ctx) return null;
      sharedAudioCtx = new Ctx({ latencyHint: "interactive" });
    }
    if (sharedAudioCtx.state === "suspended") {
      sharedAudioCtx.resume().catch(() => {});
    }
    return sharedAudioCtx;
  }

  function detectActiveWebRtcCallInDom() {
    for (const chain of activeChains) {
      if (chain.mediaEl.srcObject && !chain.mediaEl.paused) {
        return true;
      }
    }
    const mediaNodes = document.querySelectorAll("audio, video");
    for (const el of mediaNodes) {
      if (el.srcObject && !el.paused) {
        return true;
      }
    }
    return false;
  }

  function refreshTabAudioContext() {
    const hostname = window.location?.hostname || "";
    const pathname = window.location?.pathname || "";
    const title = document.title || "";
    tabContextInfo = classifyTabAudioContext({
      hostname,
      pathname,
      title,
      hasActiveWebRtcCall: detectActiveWebRtcCallInDom()
    });
    return tabContextInfo;
  }

  function resolveEffectiveConfigForPage(rawCfg) {
    const clean = sanitizeConfig(rawCfg);
    const host = window.location?.hostname ? window.location.hostname.toLowerCase() : "";
    refreshTabAudioContext();

    // Priority 1: Explicit Per-Website (Per-Domain) EQ Profile set by user
    const siteMatch = resolveSiteProfileForHost(host, clean.siteProfileMemory);
    if (siteMatch && siteMatch.profile) {
      const prof = siteMatch.profile;
      const linkedPreset = prof.activePresetId ? findPresetById(prof.activePresetId, clean.customPresets) : null;
      const merged = {
        ...clean,
        ...(linkedPreset
          ? {
              activePresetId: linkedPreset.id,
              bands: linkedPreset.bands.map((b) => ({ ...b })),
              preampDb: linkedPreset.preampDb,
              autoPreamp: linkedPreset.autoPreamp,
              autoPreampTrimDb: linkedPreset.autoPreampTrimDb ?? 0,
              highPassHz: linkedPreset.highPassHz ?? 20,
              bassBoostPercent: linkedPreset.bassBoostPercent,
              virtualizerPercent: linkedPreset.virtualizerPercent,
              volumeBoostPercent: linkedPreset.volumeBoostPercent ?? 100,
              volumeBoostWarningAccepted: (linkedPreset.volumeBoostPercent ?? 100) > 100 ? true : clean.volumeBoostWarningAccepted,
              mbcEnabled: linkedPreset.mbcEnabled !== false,
              subBassPunchPercent: linkedPreset.subBassPunchPercent ?? 0,
              fidelityEnhancerPercent: linkedPreset.fidelityEnhancerPercent ?? 0,
              limiterEnabled: linkedPreset.limiterEnabled,
              stageMode: linkedPreset.stageMode
            }
          : {}),
        ...prof
      };
      return sanitizeConfig(merged);
    }

    // Priority 2: Auto Call Clarity on Web Call tabs (Google Meet, Zoom Web, Teams Web, active WebRTC calls)
    if ((clean.autoCallClarityEnabled || clean.autoGenrePresetMode) && tabContextInfo.kind === "web_call") {
      const callPreset = BUILT_IN_PRESETS.find((p) => p.id === "call_voice_clarity");
      if (callPreset) {
        return sanitizeConfig({
          ...clean,
          activePresetId: callPreset.id,
          bands: callPreset.bands.map((b) => ({ ...b })),
          preampDb: callPreset.preampDb,
          autoPreamp: true,
          autoPreampTrimDb: callPreset.autoPreampTrimDb ?? 0,
          highPassHz: callPreset.highPassHz ?? 100,
          bassBoostPercent: 0,
          virtualizerPercent: 0,
          volumeBoostPercent: callPreset.volumeBoostPercent ?? 106,
          volumeBoostWarningAccepted: true,
          mbcEnabled: true,
          subBassPunchPercent: 0,
          fidelityEnhancerPercent: callPreset.fidelityEnhancerPercent ?? 10,
          karaokeEnabled: false,
          binaural3dEnabled: false,
          orbit3dEnabled: false,
          limiterEnabled: true,
          stageMode: callPreset.stageMode
        });
      }
    }

    // Priority 3: Smart Auto Mode live override (speech/podcast vs cinema vs music genres)
    if (clean.autoGenrePresetMode) {
      const chosenId = autoOverridePresetId || tabContextInfo.recommendedPresetId;
      if (chosenId) {
        const autoPreset = findPresetById(chosenId, clean.customPresets);
        if (autoPreset) {
          return sanitizeConfig({
            ...clean,
            activePresetId: autoPreset.id,
            bands: autoPreset.bands.map((b) => ({ ...b })),
            preampDb: autoPreset.preampDb,
            autoPreamp: autoPreset.autoPreamp,
            autoPreampTrimDb: autoPreset.autoPreampTrimDb ?? 0,
            highPassHz: autoPreset.highPassHz ?? 20,
            bassBoostPercent: autoPreset.bassBoostPercent,
            virtualizerPercent: autoPreset.virtualizerPercent,
            volumeBoostPercent: autoPreset.volumeBoostPercent ?? 100,
            volumeBoostWarningAccepted: (autoPreset.volumeBoostPercent ?? 100) > 100 ? true : clean.volumeBoostWarningAccepted,
            mbcEnabled: autoPreset.mbcEnabled !== false,
            subBassPunchPercent: autoPreset.subBassPunchPercent ?? 0,
            fidelityEnhancerPercent: autoPreset.fidelityEnhancerPercent ?? 0,
            limiterEnabled: autoPreset.limiterEnabled,
            stageMode: autoPreset.stageMode
          });
        }
      }
    }

    return clean;
  }

  function watchMediaCandidate(el) {
    if (!(el instanceof HTMLMediaElement)) return;
    if (el.__equiliserWatchedV3) return;
    el.__equiliserWatchedV3 = true;

    const tryAttach = () => attachToMediaElement(el);
    if (!el.paused && el.readyState >= 1) {
      tryAttach();
    }
    el.addEventListener("play", tryAttach);
    el.addEventListener("playing", tryAttach);
    el.addEventListener("loadedmetadata", () => {
      if (!el.paused) tryAttach();
    });
  }

  function attachToMediaElement(mediaEl) {
    if (!(mediaEl instanceof HTMLMediaElement)) return;
    if (attachedElements.has(mediaEl)) {
      const existing = attachedElements.get(mediaEl);
      if (existing && existing.ctx.state === "suspended" && !mediaEl.paused) {
        existing.ctx.resume().catch(() => {});
      }
      return;
    }
    if (!isCorsSafeForWebAudio(mediaEl)) return;

    const ctx = ensureAudioContext();
    if (!ctx) return;

    try {
      const source = ctx.createMediaElementSource(mediaEl);

      const speakerHighPass = ctx.createBiquadFilter();
      speakerHighPass.type = "highpass";
      speakerHighPass.frequency.value = 20;
      speakerHighPass.Q.value = 0.707;

      const preAnalyser = ctx.createAnalyser();
      preAnalyser.fftSize = 1024;
      preAnalyser.smoothingTimeConstant = 0.62;

      const autoEqBands = ISO_FREQUENCIES.map((freq) => {
        const node = ctx.createBiquadFilter();
        node.type = "peaking";
        node.frequency.value = freq;
        node.Q.value = DEFAULT_Q;
        node.gain.value = 0;
        return node;
      });

      const preamp = ctx.createGain();
      const lowShelf = ctx.createBiquadFilter();
      lowShelf.type = "lowshelf";
      lowShelf.frequency.value = 85;

      const bands = ISO_FREQUENCIES.map((freq) => {
        const node = ctx.createBiquadFilter();
        node.type = "peaking";
        node.frequency.value = freq;
        node.Q.value = DEFAULT_Q;
        node.gain.value = 0;
        return node;
      });

      // Part 5 Stage A: Target Curve Morph + Mic Calibration peaking filters
      const morphCalBands = ISO_FREQUENCIES.map((freq) => {
        const node = ctx.createBiquadFilter();
        node.type = "peaking";
        node.frequency.value = freq;
        node.Q.value = DEFAULT_Q;
        node.gain.value = 0;
        return node;
      });

      // Part 5 Stage B: Separate Reference Track Match EQ biquad stage
      const matchEqBands = ISO_FREQUENCIES.map((freq) => {
        const node = ctx.createBiquadFilter();
        node.type = "peaking";
        node.frequency.value = freq;
        node.Q.value = DEFAULT_Q;
        node.gain.value = 0;
        return node;
      });

      // Studio Mastering FX: 24-Band Spectral Resonance Suppressor notches (reversible, 0 dB when off)
      const resSuppressorBands = [2800, 4400, 7600].map((freq) => {
        const node = ctx.createBiquadFilter();
        node.type = "peaking";
        node.frequency.value = freq;
        node.Q.value = 4.2;
        node.gain.value = 0;
        return node;
      });

      const fidelityShelf = ctx.createBiquadFilter();
      fidelityShelf.type = "highshelf";
      fidelityShelf.frequency.value = 4200;
      fidelityShelf.gain.value = 0;

      const fidelityHp = ctx.createBiquadFilter();
      fidelityHp.type = "highpass";
      fidelityHp.frequency.value = 4200;
      const fidelityShaper = ctx.createWaveShaper();
      fidelityShaper.curve = EXCITER_CURVE;
      const fidelityGain = ctx.createGain();
      fidelityGain.gain.value = 0;

      const subLp = ctx.createBiquadFilter();
      subLp.type = "lowpass";
      subLp.frequency.value = 65;
      const subShaper = ctx.createWaveShaper();
      subShaper.curve = SUB_CURVE;
      const subDcHp = ctx.createBiquadFilter();
      subDcHp.type = "highpass";
      subDcHp.frequency.value = 38;
      const subPunchGain = ctx.createGain();
      subPunchGain.gain.value = 0;

      const sumBus = ctx.createGain();

      // Studio Mastering FX: Dynamic EQ Compressor stage (neutral ratio=1 when off)
      const dynamicEqComp = ctx.createDynamicsCompressor();
      dynamicEqComp.threshold.value = -18.0;
      dynamicEqComp.knee.value = 10.0;
      dynamicEqComp.ratio.value = 1.0;
      dynamicEqComp.attack.value = 0.008;
      dynamicEqComp.release.value = 0.12;

      const nightCompressor = ctx.createDynamicsCompressor();
      nightCompressor.threshold.value = 0.0;
      nightCompressor.knee.value = 12.0;
      nightCompressor.ratio.value = 1.0;
      nightCompressor.attack.value = 0.006;
      nightCompressor.release.value = 0.14;
      const nightMakeup = ctx.createGain();
      nightMakeup.gain.value = 1.0;

      // Studio Mastering FX: FIR Convolver Reverb / Tape IR wet-dry parallel stage
      const convolverNode = ctx.createConvolver();
      convolverNode.normalize = true;
      convolverNode.buffer = getOrBuildConvolverIr(ctx, "STUDIO_ROOM");
      const convolverDryGain = ctx.createGain();
      convolverDryGain.gain.value = 1.0;
      const convolverWetGain = ctx.createGain();
      convolverWetGain.gain.value = 0.0;
      const convolverOutBus = ctx.createGain();
      convolverOutBus.gain.value = 1.0;

      // Mid-Side Stereo Soundstage + Karaoke Vocal Remover Channel Splitter Matrix
      const splitter = ctx.createChannelSplitter(2);
      const merger = ctx.createChannelMerger(2);
      const lToL = ctx.createGain();
      const rToL = ctx.createGain();
      const lToR = ctx.createGain();
      const rToR = ctx.createGain();

      // Parallel Center Bass (<185 Hz) Restore path so Karaoke vocal cancellation keeps mono kick & sub-bass
      const karaokeMidSum = ctx.createGain();
      karaokeMidSum.gain.value = 1.0;
      const karaokeBassLp = ctx.createBiquadFilter();
      karaokeBassLp.type = "lowpass";
      karaokeBassLp.frequency.value = 185;
      karaokeBassLp.Q.value = 0.707;
      const karaokeBassRestore = ctx.createGain();
      karaokeBassRestore.gain.value = 0.0;

      const crossDelayL = ctx.createDelay(0.05);
      const crossDelayR = ctx.createDelay(0.05);
      crossDelayL.delayTime.value = 0.00028;
      crossDelayR.delayTime.value = 0.00028;
      const crossLpL = ctx.createBiquadFilter();
      const crossLpR = ctx.createBiquadFilter();
      crossLpL.type = "lowpass";
      crossLpR.type = "lowpass";
      crossLpL.frequency.value = 950;
      crossLpR.frequency.value = 950;
      const crossGainL = ctx.createGain();
      const crossGainR = ctx.createGain();
      crossGainL.gain.value = 0;
      crossGainR.gain.value = 0;

      const roomDelayL = ctx.createDelay(0.05);
      const roomDelayR = ctx.createDelay(0.05);
      roomDelayL.delayTime.value = 0.011;
      roomDelayR.delayTime.value = 0.014;
      const roomGainL = ctx.createGain();
      const roomGainR = ctx.createGain();
      roomGainL.gain.value = 0;
      roomGainR.gain.value = 0;

      const panner = ctx.createStereoPanner ? ctx.createStereoPanner() : null;
      let orbitLfo = null;
      let orbitDepthGain = null;
      if (panner) {
        orbitLfo = ctx.createOscillator();
        orbitLfo.type = "sine";
        orbitLfo.frequency.value = 0.14;
        orbitDepthGain = ctx.createGain();
        orbitDepthGain.gain.value = 0;
        orbitLfo.connect(orbitDepthGain);
        orbitDepthGain.connect(panner.pan);
        orbitLfo.start();
      }

      // Safe Volume Booster feeding the additional limiter and permanent Volume Guard.
      const boosterGain = ctx.createGain();
      boosterGain.gain.value = 1.0;

      const limiter = ctx.createDynamicsCompressor();
      limiter.threshold.value = -0.15;
      limiter.knee.value = 0.0;
      limiter.ratio.value = 20.0;
      limiter.attack.value = 0.001;
      limiter.release.value = 0.060;

      const volumeGuard = ctx.createDynamicsCompressor();
      volumeGuard.threshold.value = -1.0;
      volumeGuard.knee.value = 2.0;
      volumeGuard.ratio.value = 20.0;
      volumeGuard.attack.value = 0.002;
      volumeGuard.release.value = 0.080;

      const ceilingClipper = ctx.createWaveShaper();
      ceilingClipper.curve = CEILING_CURVE;
      ceilingClipper.oversample = "4x";

      // Sleep Timer smooth 15s fade-out output stage
      const sleepGain = ctx.createGain();
      sleepGain.gain.value = 1.0;

      const analyser = ctx.createAnalyser();
      analyser.fftSize = 1024;
      analyser.smoothingTimeConstant = 0.65;

      source.connect(speakerHighPass);
      speakerHighPass.connect(preAnalyser);
      preAnalyser.connect(preamp);

      let prev = preamp;
      for (const ab of autoEqBands) {
        prev.connect(ab);
        prev = ab;
      }
      prev.connect(lowShelf);
      prev = lowShelf;
      for (const b of bands) {
        prev.connect(b);
        prev = b;
      }
      for (const mb of morphCalBands) {
        prev.connect(mb);
        prev = mb;
      }
      for (const meq of matchEqBands) {
        prev.connect(meq);
        prev = meq;
      }
      for (const rs of resSuppressorBands) {
        prev.connect(rs);
        prev = rs;
      }

      prev.connect(fidelityShelf);
      fidelityShelf.connect(sumBus);

      prev.connect(fidelityHp);
      fidelityHp.connect(fidelityShaper);
      fidelityShaper.connect(fidelityGain);
      fidelityGain.connect(sumBus);

      prev.connect(subLp);
      subLp.connect(subShaper);
      subShaper.connect(subDcHp);
      subDcHp.connect(subPunchGain);
      subPunchGain.connect(sumBus);

      sumBus.connect(dynamicEqComp);
      dynamicEqComp.connect(nightCompressor);
      nightCompressor.connect(nightMakeup);
      nightMakeup.connect(convolverDryGain);
      convolverDryGain.connect(convolverOutBus);
      nightMakeup.connect(convolverNode);
      convolverNode.connect(convolverWetGain);
      convolverWetGain.connect(convolverOutBus);
      convolverOutBus.connect(splitter);

      splitter.connect(lToL, 0);
      splitter.connect(rToL, 1);
      splitter.connect(lToR, 0);
      splitter.connect(rToR, 1);
      lToL.connect(merger, 0, 0);
      rToL.connect(merger, 0, 0);
      lToR.connect(merger, 0, 1);
      rToR.connect(merger, 0, 1);

      // Center bass restore for Karaoke vocal cancellation
      splitter.connect(karaokeMidSum, 0);
      splitter.connect(karaokeMidSum, 1);
      karaokeMidSum.connect(karaokeBassLp);
      karaokeBassLp.connect(karaokeBassRestore);
      karaokeBassRestore.connect(merger, 0, 0);
      karaokeBassRestore.connect(merger, 0, 1);

      splitter.connect(crossDelayR, 1);
      crossDelayR.connect(crossLpL);
      crossLpL.connect(crossGainL);
      crossGainL.connect(merger, 0, 0);

      splitter.connect(crossDelayL, 0);
      crossDelayL.connect(crossLpR);
      crossLpR.connect(crossGainR);
      crossGainR.connect(merger, 0, 1);

      splitter.connect(roomDelayL, 1);
      roomDelayL.connect(roomGainL);
      roomGainL.connect(merger, 0, 0);

      splitter.connect(roomDelayR, 0);
      roomDelayR.connect(roomGainR);
      roomGainR.connect(merger, 0, 1);

      // Part 5 Stage C: Independent L/R Audiogram + HRTF Pinna EQ, HRTF ITD Delay & BS2B Crossfeed
      const earSplitter = ctx.createChannelSplitter(2);
      const earMerger = ctx.createChannelMerger(2);
      const leftEarBands = ISO_FREQUENCIES.map((freq) => {
        const node = ctx.createBiquadFilter();
        node.type = "peaking";
        node.frequency.value = freq;
        node.Q.value = DEFAULT_Q;
        node.gain.value = 0;
        return node;
      });
      const rightEarBands = ISO_FREQUENCIES.map((freq) => {
        const node = ctx.createBiquadFilter();
        node.type = "peaking";
        node.frequency.value = freq;
        node.Q.value = DEFAULT_Q;
        node.gain.value = 0;
        return node;
      });
      const hrtfDelayL = ctx.createDelay(0.01);
      const hrtfDelayR = ctx.createDelay(0.01);
      hrtfDelayL.delayTime.value = 0;
      hrtfDelayR.delayTime.value = 0;

      const bs2bLpL = ctx.createBiquadFilter();
      const bs2bLpR = ctx.createBiquadFilter();
      bs2bLpL.type = "lowpass";
      bs2bLpR.type = "lowpass";
      bs2bLpL.frequency.value = 700;
      bs2bLpR.frequency.value = 700;
      bs2bLpL.Q.value = 0.707;
      bs2bLpR.Q.value = 0.707;
      const bs2bGainL = ctx.createGain();
      const bs2bGainR = ctx.createGain();
      bs2bGainL.gain.value = 0;
      bs2bGainR.gain.value = 0;

      merger.connect(earSplitter);

      let prevL = earSplitter;
      let firstL = true;
      for (const lb of leftEarBands) {
        if (firstL) {
          prevL.connect(lb, 0);
          firstL = false;
        } else {
          prevL.connect(lb);
        }
        prevL = lb;
      }
      prevL.connect(hrtfDelayL);
      hrtfDelayL.connect(earMerger, 0, 0);

      let prevR = earSplitter;
      let firstR = true;
      for (const rb of rightEarBands) {
        if (firstR) {
          prevR.connect(rb, 1);
          firstR = false;
        } else {
          prevR.connect(rb);
        }
        prevR = rb;
      }
      prevR.connect(hrtfDelayR);
      hrtfDelayR.connect(earMerger, 0, 1);

      // BS2B opposite-channel low-pass crossfeed
      hrtfDelayR.connect(bs2bLpL);
      bs2bLpL.connect(bs2bGainL);
      bs2bGainL.connect(earMerger, 0, 0);

      hrtfDelayL.connect(bs2bLpR);
      bs2bLpR.connect(bs2bGainR);
      bs2bGainR.connect(earMerger, 0, 1);

      if (panner) {
        earMerger.connect(panner);
        panner.connect(boosterGain);
      } else {
        earMerger.connect(boosterGain);
      }
      boosterGain.connect(limiter);
      limiter.connect(volumeGuard);
      volumeGuard.connect(ceilingClipper);
      ceilingClipper.connect(sleepGain);
      sleepGain.connect(analyser);
      analyser.connect(ctx.destination);

      const chain = {
        mediaEl,
        ctx,
        source,
        speakerHighPass,
        preAnalyser,
        preFftBuf: new Uint8Array(preAnalyser.frequencyBinCount),
        preFloatFreqBuf: new Float32Array(preAnalyser.frequencyBinCount),
        preTimeBuf: new Float32Array(preAnalyser.fftSize),
        autoEqBands,
        preamp,
        lowShelf,
        bands,
        morphCalBands,
        matchEqBands,
        resSuppressorBands,
        leftEarBands,
        rightEarBands,
        hrtfDelayL,
        hrtfDelayR,
        bs2bLpL,
        bs2bLpR,
        bs2bGainL,
        bs2bGainR,
        fidelityShelf,
        fidelityGain,
        subPunchGain,
        dynamicEqComp,
        nightCompressor,
        nightMakeup,
        convolverNode,
        convolverDryGain,
        convolverWetGain,
        convolverPresetLoaded: "STUDIO_ROOM",
        lToL,
        rToL,
        lToR,
        rToR,
        karaokeBassRestore,
        crossGainL,
        crossGainR,
        roomDelayL,
        roomDelayR,
        roomGainL,
        roomGainR,
        panner,
        orbitLfo,
        orbitDepthGain,
        boosterGain,
        limiter,
        volumeGuard,
        sleepGain,
        analyser,
        fftBuf: new Uint8Array(analyser.frequencyBinCount),
        isIdleBypassed: false
      };

      attachedElements.set(mediaEl, chain);
      activeChains.add(chain);
      applyConfigToChain(chain, resolveEffectiveConfigForPage(currentConfig));

      const handleResumeOrPlay = () => {
        clearIdleSuspendTimer();
        if (ctx.state === "suspended") ctx.resume().catch(() => {});
        applyConfigToChain(chain, resolveEffectiveConfigForPage(currentConfig));
        syncEdgeGlowLoop();
        syncAutoEvalLoop();
        syncSleepTimerLoop();
      };

      const handlePauseOrEnd = () => {
        // Automatic idle bypass when media pauses
        applyConfigToChain(chain, resolveEffectiveConfigForPage(currentConfig));
        syncEdgeGlowLoop();
        syncAutoEvalLoop();
        scheduleIdleAudioContextSuspend();
      };

      mediaEl.addEventListener("play", handleResumeOrPlay);
      mediaEl.addEventListener("playing", handleResumeOrPlay);
      mediaEl.addEventListener("pause", handlePauseOrEnd);
      mediaEl.addEventListener("ended", handlePauseOrEnd);
      mediaEl.addEventListener("emptied", handlePauseOrEnd);

      syncEdgeGlowLoop();
      syncAutoEvalLoop();
      syncSleepTimerLoop();
    } catch {
      return;
    }
  }

  function clearIdleSuspendTimer() {
    if (idleSuspendTimer !== null) {
      clearTimeout(idleSuspendTimer);
      idleSuspendTimer = null;
    }
  }

  function scheduleIdleAudioContextSuspend() {
    clearIdleSuspendTimer();
    if (!currentConfig.idleBypassOnPause) return;
    if (isAnyMediaPlaying()) return;
    idleSuspendTimer = setTimeout(() => {
      idleSuspendTimer = null;
      if (!isAnyMediaPlaying() && sharedAudioCtx && sharedAudioCtx.state === "running") {
        sharedAudioCtx.suspend().catch(() => {});
      }
    }, 1800);
  }

  function bypassChainWithRamp(chain, tau = RAMP_TIME_CONSTANT_SEC) {
    const now = chain.ctx.currentTime;
    chain.speakerHighPass.frequency.setTargetAtTime(20, now, tau);
    chain.preamp.gain.setTargetAtTime(1.0, now, tau);
    chain.lowShelf.gain.setTargetAtTime(0.0, now, tau);
    for (const ab of chain.autoEqBands) ab.gain.setTargetAtTime(0.0, now, tau);
    for (const node of chain.bands) node.gain.setTargetAtTime(0.0, now, tau);
    for (const mb of chain.morphCalBands) mb.gain.setTargetAtTime(0.0, now, tau);
    for (const meq of chain.matchEqBands) meq.gain.setTargetAtTime(0.0, now, tau);
    for (const rs of chain.resSuppressorBands) rs.gain.setTargetAtTime(0.0, now, tau);
    for (const lb of chain.leftEarBands) lb.gain.setTargetAtTime(0.0, now, tau);
    for (const rb of chain.rightEarBands) rb.gain.setTargetAtTime(0.0, now, tau);
    chain.hrtfDelayL.delayTime.setTargetAtTime(0.0, now, tau);
    chain.hrtfDelayR.delayTime.setTargetAtTime(0.0, now, tau);
    chain.bs2bGainL.gain.setTargetAtTime(0.0, now, tau);
    chain.bs2bGainR.gain.setTargetAtTime(0.0, now, tau);
    chain.fidelityShelf.gain.setTargetAtTime(0.0, now, tau);
    chain.fidelityGain.gain.setTargetAtTime(0.0, now, tau);
    chain.subPunchGain.gain.setTargetAtTime(0.0, now, tau);
    chain.dynamicEqComp.ratio.setTargetAtTime(1.0, now, tau);
    chain.nightCompressor.threshold.setTargetAtTime(0.0, now, tau);
    chain.nightCompressor.ratio.setTargetAtTime(1.0, now, tau);
    chain.nightMakeup.gain.setTargetAtTime(1.0, now, tau);
    chain.convolverDryGain.gain.setTargetAtTime(1.0, now, tau);
    chain.convolverWetGain.gain.setTargetAtTime(0.0, now, tau);
    chain.lToL.gain.setTargetAtTime(1.0, now, tau);
    chain.rToL.gain.setTargetAtTime(0.0, now, tau);
    chain.lToR.gain.setTargetAtTime(0.0, now, tau);
    chain.rToR.gain.setTargetAtTime(1.0, now, tau);
    chain.karaokeBassRestore.gain.setTargetAtTime(0.0, now, tau);
    chain.crossGainL.gain.setTargetAtTime(0.0, now, tau);
    chain.crossGainR.gain.setTargetAtTime(0.0, now, tau);
    chain.roomGainL.gain.setTargetAtTime(0.0, now, tau);
    chain.roomGainR.gain.setTargetAtTime(0.0, now, tau);
    chain.boosterGain.gain.setTargetAtTime(1.0, now, tau);
    if (chain.panner && chain.orbitDepthGain) {
      chain.panner.pan.setTargetAtTime(0.0, now, tau);
      chain.orbitDepthGain.gain.setTargetAtTime(0.0, now, tau);
    }
  }

  function applyConfigToChain(chain, cfg) {
    const enabled = Boolean(cfg.dspEnabled);
    const isMediaIdle = Boolean(cfg.idleBypassOnPause) && (chain.mediaEl.paused || chain.mediaEl.ended);
    const tau = RAMP_TIME_CONSTANT_SEC;
    const now = chain.ctx.currentTime;

    chain.isIdleBypassed = !enabled || isMediaIdle;

    if (!enabled || isMediaIdle) {
      bypassChainWithRamp(chain, tau);
      return;
    }

    const powerMod = computePowerModeModifier({
      gaming: cfg.gamingFpsMode || {},
      car: cfg.carMode || {},
      bike: cfg.bikeMode || {}
    });
    const effHighPassHz = powerMod.highPassOverrideHz != null
      ? Math.max(Number(cfg.highPassHz) || 20, powerMod.highPassOverrideHz)
      : (Number(cfg.highPassHz) || 20);
    chain.speakerHighPass.frequency.setTargetAtTime(
      Math.max(20, Math.min(200, effHighPassHz)),
      now,
      tau
    );

    const autoProfile = getAutoEqProfile(cfg.autoEqProfileId);
    for (let i = 0; i < chain.autoEqBands.length; i++) {
      const g = autoProfile && Array.isArray(autoProfile.bandGainsDb) ? (Number(autoProfile.bandGainsDb[i]) || 0) : 0;
      const q = autoProfile && Array.isArray(autoProfile.bandQs) ? (Number(autoProfile.bandQs[i]) || DEFAULT_Q) : DEFAULT_Q;
      chain.autoEqBands[i].Q.setTargetAtTime(q, now, tau);
      chain.autoEqBands[i].gain.setTargetAtTime(g, now, tau);
    }

    const p5 = computePart5EffectiveOffsets(cfg);
    const sp = cfg.spatialHrtf || {};
    const hrtfLeft10 = new Array(10).fill(0);
    const hrtfRight10 = new Array(10).fill(0);
    const hrtfWet = Math.max(0, Math.min(1, Number(sp.wetMix ?? 0.5)));
    if (sp.hrtfEnabled) {
      for (let i = 0; i < 10; i++) {
        const res = computeHrtfHeadTrackingOffsetsDb(
          ISO_FREQUENCIES[i],
          sp.azimuthDeg || 0,
          sp.elevationDeg || 0,
          true,
          false
        );
        hrtfLeft10[i] = res.leftDb * hrtfWet;
        hrtfRight10[i] = res.rightDb * hrtfWet;
      }
    }

    const aiMode = cfg.aiControlMode || AI_CONTROL_MODES.MANUAL_CUSTOM;
    const aiActiveOffsets = aiMode === AI_CONTROL_MODES.MANUAL_CUSTOM ? new Array(10).fill(0) : liveAiBandOffsets;

    let p5PeakDb = 0;
    for (let i = 0; i < 10; i++) {
      const extra = (p5.morphCal10[i] || 0) + (powerMod.bandOffsetsDb[i] || 0) + (aiActiveOffsets[i] || 0);
      const sumL = extra + (p5.match10[i] || 0) + (p5.left10[i] || 0) + hrtfLeft10[i];
      const sumR = extra + (p5.match10[i] || 0) + (p5.right10[i] || 0) + hrtfRight10[i];
      p5PeakDb = Math.max(p5PeakDb, sumL, sumR);
    }
    const p5HeadroomTrim = cfg.autoPreamp && p5PeakDb > 3.0 ? -Math.min(4.5, (p5PeakDb - 3.0) * 0.45) : 0;

    const preampDb = effectivePreampDb(
      cfg.preampDb,
      cfg.autoPreamp,
      cfg.bands,
      cfg.bassBoostPercent,
      cfg.autoEqProfileId,
      cfg.autoPreampTrimDb
    ) + p5HeadroomTrim;
    chain.preamp.gain.setTargetAtTime(Math.pow(10, Math.max(-18, Math.min(15, preampDb)) / 20), now, tau);

    const shelfDb = ((Number(cfg.bassBoostPercent) || 0) / 100) * 7.5;
    chain.lowShelf.gain.setTargetAtTime(shelfDb, now, tau);

    for (let i = 0; i < chain.bands.length; i++) {
      const bCfg = (cfg.bands && cfg.bands[i]) || { gainDb: 0, qFactor: DEFAULT_Q, enabled: true };
      const node = chain.bands[i];
      node.Q.setTargetAtTime(Math.max(0.5, Math.min(4.0, Number(bCfg.qFactor) || DEFAULT_Q)), now, tau);
      node.gain.setTargetAtTime(bCfg.enabled !== false ? (Number(bCfg.gainDb) || 0) : 0, now, tau);
    }

    // Apply Part 5 Target Morph + Mic Cal + Power Modes + AI AutoPilot offsets and Reference Match EQ biquads
    for (let i = 0; i < 10; i++) {
      const combinedOffset = (p5.morphCal10[i] || 0) + (powerMod.bandOffsetsDb[i] || 0) + (aiActiveOffsets[i] || 0);
      chain.morphCalBands[i].gain.setTargetAtTime(Math.max(-12, Math.min(12, combinedOffset)), now, tau);
      chain.matchEqBands[i].gain.setTargetAtTime(Math.max(-12, Math.min(12, p5.match10[i] || 0)), now, tau);
      const lGain = Math.max(-12, Math.min(12, (p5.left10[i] || 0) + hrtfLeft10[i]));
      const rGain = Math.max(-12, Math.min(12, (p5.right10[i] || 0) + hrtfRight10[i]));
      chain.leftEarBands[i].gain.setTargetAtTime(lGain, now, tau);
      chain.rightEarBands[i].gain.setTargetAtTime(rGain, now, tau);
    }

    // Apply Studio Mastering FX: 24-Band Resonance Suppressor (reversible)
    const fx = cfg.studioSpatialFx || {};
    const resDepth = fx.resonanceSuppressorEnabled ? Math.max(0, Math.min(1, Number(fx.resonanceSuppressorDepth) || 0.45)) : 0;
    const resCuts = [-3.2 * resDepth, -4.0 * resDepth, -3.5 * resDepth];
    for (let i = 0; i < chain.resSuppressorBands.length; i++) {
      chain.resSuppressorBands[i].gain.setTargetAtTime(resCuts[i], now, tau);
    }

    // Apply HRTF Woodworth ITD time-of-arrival delay differential
    const azRad = (Math.max(-90, Math.min(90, Number(sp.azimuthDeg) || 0)) * Math.PI) / 180;
    const itdSec = sp.hrtfEnabled ? Math.max(-0.00072, Math.min(0.00072, Math.sin(azRad) * 0.00068 * hrtfWet)) : 0;
    chain.hrtfDelayL.delayTime.setTargetAtTime(itdSec > 0 ? itdSec : 0, now, tau);
    chain.hrtfDelayR.delayTime.setTargetAtTime(itdSec < 0 ? -itdSec : 0, now, tau);

    // Apply BS2B low-pass crossfeed
    const bs2bCutoff = Math.max(500, Math.min(950, Number(sp.bs2bCutoffHz) || 700));
    chain.bs2bLpL.frequency.setTargetAtTime(bs2bCutoff, now, tau);
    chain.bs2bLpR.frequency.setTargetAtTime(bs2bCutoff, now, tau);
    if (sp.bs2bEnabled) {
      const feedDb = Math.max(1.0, Math.min(9.5, Number(sp.bs2bFeedDb) || 4.5));
      const feedLin = Math.min(0.45, Math.pow(10, -feedDb / 20) * 0.55);
      chain.bs2bGainL.gain.setTargetAtTime(feedLin, now, tau);
      chain.bs2bGainR.gain.setTargetAtTime(feedLin, now, tau);
    } else {
      chain.bs2bGainL.gain.setTargetAtTime(0.0, now, tau);
      chain.bs2bGainR.gain.setTargetAtTime(0.0, now, tau);
    }

    const fidNorm = Math.max(0, Math.min(100, Number(cfg.fidelityEnhancerPercent) || 0)) / 100;
    const excDrive = fx.analogExciterEnabled ? Math.max(0, Math.min(1, Number(fx.analogExciterDrive) || 0.25)) : 0;
    const combinedExciter = Math.min(1.0, fidNorm + excDrive * 0.75);
    chain.fidelityShelf.gain.setTargetAtTime(combinedExciter * 4.5, now, tau);
    chain.fidelityGain.gain.setTargetAtTime(combinedExciter * 0.24, now, tau);

    const subNorm = Math.max(0, Math.min(100, Number(cfg.subBassPunchPercent) || 0)) / 100;
    chain.subPunchGain.gain.setTargetAtTime(subNorm * 0.38, now, tau);

    // Studio Mastering FX: Dynamic EQ Compressor stage
    if (fx.dynamicEqEnabled) {
      chain.dynamicEqComp.threshold.setTargetAtTime(Math.max(-36, Math.min(-4, Number(fx.dynamicEqThresholdDb) || -18)), now, tau);
      chain.dynamicEqComp.ratio.setTargetAtTime(Math.max(1.2, Math.min(8.0, Number(fx.dynamicEqRatio) || 2.5)), now, tau);
    } else {
      chain.dynamicEqComp.threshold.setTargetAtTime(0.0, now, tau);
      chain.dynamicEqComp.ratio.setTargetAtTime(1.0, now, tau);
    }

    if (cfg.nightModeEnabled) {
      chain.nightCompressor.threshold.setTargetAtTime(-24.0, now, tau);
      chain.nightCompressor.knee.setTargetAtTime(12.0, now, tau);
      chain.nightCompressor.ratio.setTargetAtTime(4.0, now, tau);
      chain.nightMakeup.gain.setTargetAtTime(1.95, now, tau);
    } else if (cfg.mbcEnabled !== false) {
      chain.nightCompressor.threshold.setTargetAtTime(-4.0, now, tau);
      chain.nightCompressor.knee.setTargetAtTime(6.0, now, tau);
      chain.nightCompressor.ratio.setTargetAtTime(1.6, now, tau);
      chain.nightMakeup.gain.setTargetAtTime(1.06, now, tau);
    } else {
      chain.nightCompressor.threshold.setTargetAtTime(0.0, now, tau);
      chain.nightCompressor.knee.setTargetAtTime(0.0, now, tau);
      chain.nightCompressor.ratio.setTargetAtTime(1.0, now, tau);
      chain.nightMakeup.gain.setTargetAtTime(1.0, now, tau);
    }

    // Studio Mastering FX: FIR Convolver Reverb / Tape IR wet-dry mix (strictly reversible)
    const convActive = Boolean(fx.convolverEnabled) && fx.convolverPreset && fx.convolverPreset !== "NONE";
    if (convActive) {
      if (chain.convolverPresetLoaded !== fx.convolverPreset) {
        chain.convolverNode.buffer = getOrBuildConvolverIr(chain.ctx, fx.convolverPreset);
        chain.convolverPresetLoaded = fx.convolverPreset;
      }
      const wet = Math.max(0, Math.min(0.85, Number(fx.convolverWet) || 0.22));
      chain.convolverDryGain.gain.setTargetAtTime(Math.cos(wet * Math.PI * 0.5), now, tau);
      chain.convolverWetGain.gain.setTargetAtTime(Math.sin(wet * Math.PI * 0.5), now, tau);
    } else {
      chain.convolverDryGain.gain.setTargetAtTime(1.0, now, tau);
      chain.convolverWetGain.gain.setTargetAtTime(0.0, now, tau);
    }

    // Mid-Side Soundstage + Karaoke Vocal Cancellation Matrix + Independent Studio M/S Gain
    const ms = computeMidSideKaraokeMatrix({
      virtualizerPercent: cfg.virtualizerPercent,
      binaural3dEnabled: cfg.binaural3dEnabled,
      binauralSurroundIntensityPercent: cfg.binauralSurroundIntensityPercent ?? 60,
      karaokeEnabled: cfg.karaokeEnabled,
      karaokeVocalCutPercent: cfg.karaokeVocalCutPercent ?? 78
    });
    let effLToL = ms.lToL;
    let effRToL = ms.rToL;
    let effLToR = ms.lToR;
    let effRToR = ms.rToR;
    if (fx.midSideEnabled && !cfg.karaokeEnabled) {
      const midLin = Math.pow(10, Math.max(-6, Math.min(6, Number(fx.midGainDb) || 0)) / 20);
      const sideLin = Math.pow(10, Math.max(-6, Math.min(6, Number(fx.sideGainDb) || 0)) / 20);
      const baseMid = effLToL + effRToL;
      const baseSide = effLToL - effRToL;
      const mOut = baseMid * midLin;
      const sOut = baseSide * sideLin;
      effLToL = 0.5 * (mOut + sOut);
      effRToL = 0.5 * (mOut - sOut);
      effLToR = effRToL;
      effRToR = effLToL;
    }
    chain.lToL.gain.setTargetAtTime(effLToL, now, tau);
    chain.rToL.gain.setTargetAtTime(effRToL, now, tau);
    chain.lToR.gain.setTargetAtTime(effLToR, now, tau);
    chain.rToR.gain.setTargetAtTime(effRToR, now, tau);
    chain.karaokeBassRestore.gain.setTargetAtTime(ms.karaokeBassRestoreGain, now, tau);

    const surroundMix = cfg.binaural3dEnabled
      ? Math.max(0, Math.min(100, Number(cfg.binauralSurroundIntensityPercent ?? 60))) / 100
      : 0;
    const roomNorm = Math.max(0, Math.min(100, Number(cfg.binauralRoomSizePercent ?? 40))) / 100;
    chain.crossGainL.gain.setTargetAtTime(0.22 * surroundMix, now, tau);
    chain.crossGainR.gain.setTargetAtTime(0.22 * surroundMix, now, tau);
    const baseRoomSec = 0.003 + roomNorm * 0.021;
    chain.roomDelayL.delayTime.setTargetAtTime(baseRoomSec, now, tau);
    chain.roomDelayR.delayTime.setTargetAtTime(Math.min(0.048, baseRoomSec * 1.25), now, tau);
    const roomGain = 0.16 * (0.4 + 0.6 * roomNorm) * surroundMix;
    chain.roomGainL.gain.setTargetAtTime(roomGain, now, tau);
    chain.roomGainR.gain.setTargetAtTime(roomGain, now, tau);

    if (chain.panner && chain.orbitLfo && chain.orbitDepthGain) {
      const bal = Math.max(-1, Math.min(1, (Number(cfg.stereoBalance) || 0) / 100));
      chain.panner.pan.setTargetAtTime(bal, now, tau);
      if (cfg.orbit3dEnabled) {
        const speed = Math.max(0.05, Math.min(0.5, Number(cfg.orbit3dSpeedHz) || 0.14));
        const depth = Math.max(0, Math.min(1, (Number(cfg.orbit3dDepthPercent) || 80) / 100)) * (1 - Math.abs(bal) * 0.5);
        chain.orbitLfo.frequency.setTargetAtTime(speed, now, tau);
        chain.orbitDepthGain.gain.setTargetAtTime(depth, now, tau);
      } else {
        chain.orbitDepthGain.gain.setTargetAtTime(0.0, now, tau);
      }
    }

    // Safe Volume Booster clamped by WHO Ear Health Max-dB Safety Lock + permanent -0.5 dBFS Volume Guard.
    const rawBoostPct = cfg.volumeBoostWarningAccepted
      ? Math.max(100, Math.min(200, Number(cfg.volumeBoostPercent) || 100))
      : 100;
    const earGuard = enforceEarHealthSafetyLock(rawBoostPct, cfg.earHealthSafety || {});
    const boostPct = earGuard.effectiveBoostPercent;
    const boostGainLin = boostPct / 100;
    chain.boosterGain.gain.setTargetAtTime(boostGainLin, now, tau);

    const limiterOn = boostPct > 100 || cfg.limiterEnabled !== false || powerMod.gunshotLimiterActive;
    const limiterThresh = powerMod.gunshotLimiterActive ? powerMod.limiterThresholdDbfs : (limiterOn ? -0.15 : 0.0);
    const limiterAttackSec = powerMod.gunshotLimiterActive ? Math.max(0.0004, powerMod.limiterAttackMs / 1000) : 0.001;
    chain.limiter.threshold.setTargetAtTime(limiterThresh, now, tau);
    chain.limiter.attack.setTargetAtTime(limiterAttackSec, now, tau);
    chain.limiter.ratio.setTargetAtTime(limiterOn ? 20.0 : 1.0, now, tau);

    // Keep CoreDSP WASM bridge state synchronized for C++20/WASM parity
    try {
      wasmBridge.setBasicParams({
        iso10GainsDb: (cfg.bands || []).map((b) => Number(b.gainDb) || 0),
        exciterDrive: combinedExciter,
        bs2bEnabled: Boolean(sp.bs2bEnabled),
        hrtfEnabled: Boolean(sp.hrtfEnabled),
        limiterEnabled: limiterOn
      });
    } catch {
      // Non-fatal fallback
    }
  }

  function applyConfigAll(rawCfg) {
    currentConfig = sanitizeConfig(rawCfg);
    if (!currentConfig.autoGenrePresetMode) {
      autoOverridePresetId = null;
    }
    const pageCfg = resolveEffectiveConfigForPage(currentConfig);
    for (const chain of activeChains) {
      applyConfigToChain(chain, pageCfg);
    }
    syncEdgeGlowLoop();
    syncAutoEvalLoop();
    syncSleepTimerLoop();
  }

  function isAnyMediaPlaying() {
    for (const chain of activeChains) {
      if (!chain.mediaEl.paused && !chain.mediaEl.ended && chain.mediaEl.readyState >= 1) {
        return chain;
      }
    }
    return null;
  }

  function syncSleepTimerLoop() {
    if (!currentConfig.sleepTimerEndEpochMs) {
      if (sleepTimerInterval !== null) {
        clearInterval(sleepTimerInterval);
        sleepTimerInterval = null;
      }
      for (const chain of activeChains) {
        chain.sleepGain.gain.setTargetAtTime(1.0, chain.ctx.currentTime, RAMP_TIME_CONSTANT_SEC);
      }
      return;
    }

    const tickSleep = () => {
      const fade = computeSleepTimerFadeGain(currentConfig.sleepTimerEndEpochMs, Date.now());
      for (const chain of activeChains) {
        chain.sleepGain.gain.setTargetAtTime(fade.gain, chain.ctx.currentTime, 0.08);
      }
      if (fade.expired) {
        for (const chain of activeChains) {
          if (!chain.mediaEl.paused) {
            try {
              chain.mediaEl.pause();
            } catch {
              // ignore
            }
          }
          chain.sleepGain.gain.setTargetAtTime(1.0, chain.ctx.currentTime + 0.2, 0.05);
        }
        if (sleepTimerInterval !== null) {
          clearInterval(sleepTimerInterval);
          sleepTimerInterval = null;
        }
        currentConfig.sleepTimerEndEpochMs = null;
        currentConfig.sleepTimerDurationMin = 0;
        if (api?.runtime?.sendMessage) {
          api.runtime.sendMessage({ type: "EQUILISER_SLEEP_TIMER_EXPIRED" }).catch(() => {});
        }
      }
    };

    tickSleep();
    if (sleepTimerInterval === null) {
      sleepTimerInterval = setInterval(tickSleep, 250);
    }
  }

  function extractBinsFromAnalyser(analyser, buf) {
    analyser.getByteFrequencyData(buf);
    const bins = new Array(32);
    const len = buf.length;
    for (let b = 0; b < 32; b++) {
      const idx = Math.min(len - 1, Math.floor(Math.pow(b / 31, 2.1) * (len * 0.72)) + 1);
      bins[b] = Math.round((buf[idx] / 255) * 1000) / 1000;
    }
    return bins;
  }

  function extractIso10DbFromAnalyser(analyser, floatBuf, sampleRate) {
    analyser.getFloatFrequencyData(floatBuf);
    const nyquist = (Number(sampleRate) || 48000) * 0.5;
    const len = floatBuf.length;
    const out = new Array(10).fill(-84);
    for (let i = 0; i < 10; i++) {
      const hz = ISO_FREQUENCIES[i];
      const centerBin = Math.max(1, Math.min(len - 1, Math.round((hz / nyquist) * len)));
      const span = Math.max(1, Math.round(centerBin * 0.18));
      const start = Math.max(1, centerBin - span);
      const end = Math.min(len - 1, centerBin + span);
      let linSum = 0;
      let count = 0;
      for (let b = start; b <= end; b++) {
        const db = Number.isFinite(floatBuf[b]) ? Math.max(-100, Math.min(0, floatBuf[b])) : -100;
        linSum += Math.pow(10, db / 10);
        count++;
      }
      const avgDb = count > 0 && linSum > 0 ? 10 * Math.log10(linSum / count) : -84;
      out[i] = Math.round(Math.max(-96, Math.min(0, avgDb)) * 100) / 100;
    }
    return out;
  }

  function syncAutoEvalLoop() {
    const playing = isAnyMediaPlaying();
    const host = window.location?.hostname ? window.location.hostname.toLowerCase() : "";
    const hasExplicitDomainRule = Boolean(resolveSiteProfileForHost(host, currentConfig.siteProfileMemory));
    const aiMode = currentConfig.aiControlMode || AI_CONTROL_MODES.MANUAL_CUSTOM;
    const wantsAi = aiMode !== AI_CONTROL_MODES.MANUAL_CUSTOM;
    const wantsAuto = currentConfig.dspEnabled && (wantsAi || (!hasExplicitDomainRule && (currentConfig.autoGenrePresetMode || currentConfig.autoCallClarityEnabled)));

    if (document.hidden || !wantsAuto || !playing) {
      if (autoEvalTimer !== null) {
        clearInterval(autoEvalTimer);
        autoEvalTimer = null;
      }
      if (!playing) autoTracker.reset();
      if (!wantsAi) liveAiBandOffsets = new Array(10).fill(0);
      return;
    }
    if (autoEvalTimer !== null) return;

    autoEvalTimer = setInterval(() => {
      const active = isAnyMediaPlaying();
      if (document.hidden || !active || !currentConfig.dspEnabled) {
        clearInterval(autoEvalTimer);
        autoEvalTimer = null;
        return;
      }

      const ctxInfo = refreshTabAudioContext();

      // Web Call Auto Call Clarity takes immediate priority without requiring genre mode
      if (ctxInfo.kind === "web_call" && currentConfig.autoCallClarityEnabled) {
        if (autoOverridePresetId !== "call_voice_clarity") {
          autoOverridePresetId = "call_voice_clarity";
          const pageCfg = resolveEffectiveConfigForPage(currentConfig);
          for (const ch of activeChains) applyConfigToChain(ch, pageCfg);
        }
        return;
      }

      // Live LiteRT.js v2 AI AutoPilot 3-Mode evaluation (isolated from MANUAL_CUSTOM)
      const modeNow = currentConfig.aiControlMode || AI_CONTROL_MODES.MANUAL_CUSTOM;
      if (modeNow !== AI_CONTROL_MODES.MANUAL_CUSTOM) {
        const bins32 = extractBinsFromAnalyser(active.analyser, active.fftBuf);
        active.preAnalyser.getFloatTimeDomainData(active.preTimeBuf);
        let sq = 0;
        let peak = 0;
        for (let i = 0; i < active.preTimeBuf.length; i++) {
          const v = active.preTimeBuf[i];
          sq += v * v;
          if (Math.abs(v) > peak) peak = Math.abs(v);
        }
        const rms = Math.sqrt(sq / Math.max(1, active.preTimeBuf.length));
        const crestDb = peak > 1e-5 && rms > 1e-5 ? 20 * Math.log10(peak / rms) : 10.0;
        lastEstimatedSplDbA = estimateSplDbA(rms, currentConfig.volumeBoostPercent || 100);
        aiStore.setMode(modeNow);
        if (currentConfig.aiRules) {
          aiStore.aiRules = { ...aiStore.aiRules, ...currentConfig.aiRules };
        }
        const inf = aiEngine.inferMultiHead(bins32, rms, crestDb);
        const resolved = aiStore.resolveEffectiveBands(inf.dspDeltas.peqBandDeltasDb);
        liveAiBandOffsets = aiMorpher.morph(resolved, Date.now());
        const pageCfg = resolveEffectiveConfigForPage(currentConfig);
        for (const ch of activeChains) applyConfigToChain(ch, pageCfg);
      } else {
        liveAiBandOffsets = new Array(10).fill(0);
      }

      if (!currentConfig.autoGenrePresetMode) return;

      active.preAnalyser.getFloatTimeDomainData(active.preTimeBuf);
      const effectiveCurrentId = autoOverridePresetId || currentConfig.activePresetId;
      const matchedId = autoTracker.evaluate(
        { pcm: active.preTimeBuf, sampleRate: active.ctx.sampleRate || 48000 },
        effectiveCurrentId,
        { tabContext: ctxInfo }
      );
      if (matchedId && matchedId !== autoOverridePresetId) {
        autoOverridePresetId = matchedId;
        const pageCfg = resolveEffectiveConfigForPage(currentConfig);
        for (const ch of activeChains) applyConfigToChain(ch, pageCfg);
      }
    }, 800);
  }

  function detachEdgeOverlay() {
    if (rafId !== null) {
      cancelAnimationFrame(rafId);
      rafId = null;
    }
    if (edgeOverlayEl && edgeOverlayEl.parentNode) {
      edgeOverlayEl.parentNode.removeChild(edgeOverlayEl);
    }
    edgeOverlayEl = null;
  }

  function syncEdgeGlowLoop() {
    if (window !== window.top) return;
    const activeChain = isAnyMediaPlaying();
    if (document.hidden || !currentConfig || !currentConfig.edgeLightingEnabled || !activeChain) {
      detachEdgeOverlay();
      return;
    }

    if (!edgeOverlayEl && document.documentElement) {
      edgeOverlayEl = document.createElement("div");
      edgeOverlayEl.style.cssText = [
        "position:fixed",
        "inset:0",
        "pointer-events:none",
        "z-index:2147483647",
        "border-radius:14px",
        "box-sizing:border-box",
        "transition:opacity 120ms linear",
        "will-change:box-shadow,opacity"
      ].join(";");
      document.documentElement.appendChild(edgeOverlayEl);
    }

    if (rafId === null && edgeOverlayEl) {
      let silentFrames = 0;
      const renderTick = () => {
        const playingChain = isAnyMediaPlaying();
        if (document.hidden || !currentConfig || !currentConfig.edgeLightingEnabled || !playingChain || !edgeOverlayEl) {
          detachEdgeOverlay();
          return;
        }
        playingChain.analyser.getByteFrequencyData(playingChain.fftBuf);
        let bassSum = 0;
        for (let i = 1; i <= 8; i++) bassSum += playingChain.fftBuf[i];
        const bass = Math.min(1, bassSum / (8 * 235));
        let vocalSum = 0;
        for (let i = 20; i <= 75; i++) vocalSum += playingChain.fftBuf[i];
        const vocal = Math.min(1, vocalSum / (56 * 210));
        const energy = Math.max(bass, vocal);

        if (energy < 0.008) {
          silentFrames += 1;
          if (silentFrames === 15) {
            edgeOverlayEl.style.boxShadow = "none";
          }
          if (silentFrames > 45) {
            rafId = null;
            playingChain.mediaEl.addEventListener("timeupdate", () => syncEdgeGlowLoop(), { once: true });
            return;
          }
        } else {
          silentFrames = 0;
          const spread = Math.round(8 + bass * 22);
          const blur = Math.round(14 + bass * 28);
          const alpha = (0.28 + energy * 0.65).toFixed(2);
          const color = currentConfig.edgeColorTheme === "BASS_RED_GOLD"
            ? `rgba(255, 82, 32, ${alpha})`
            : currentConfig.edgeColorTheme === "RGB_SPECTRUM"
            ? `rgba(176, 78, 255, ${alpha})`
            : currentConfig.backgroundTheme === "STUDIO_OBSIDIAN"
            ? `rgba(255, 122, 47, ${alpha})`
            : currentConfig.backgroundTheme === "MIDNIGHT_CYBERPUNK_NEON"
            ? `rgba(255, 46, 147, ${alpha})`
            : currentConfig.backgroundTheme === "WARM_STUDIO_AMBER"
            ? `rgba(255, 179, 0, ${alpha})`
            : currentConfig.backgroundTheme === "MINIMALIST_LIGHT_SILVER"
            ? `rgba(0, 102, 229, ${alpha})`
            : `rgba(0, 229, 255, ${alpha})`;

          edgeOverlayEl.style.boxShadow = `inset 0 0 ${blur}px ${spread}px ${color}`;
        }
        rafId = requestAnimationFrame(renderTick);
      };
      rafId = requestAnimationFrame(renderTick);
    }
  }

  document.addEventListener("visibilitychange", () => {
    syncEdgeGlowLoop();
    syncAutoEvalLoop();
  });

  function scanRootMediaElements(root) {
    if (!root || !root.querySelectorAll) return;
    const mediaNodes = root.querySelectorAll("video, audio");
    mediaNodes.forEach((el) => watchMediaCandidate(el));
    // Scan open shadow roots
    const allEls = root.querySelectorAll("*");
    for (const node of allEls) {
      if (node.shadowRoot) {
        observeRootForMedia(node.shadowRoot);
      }
    }
  }

  function observeRootForMedia(root) {
    if (!root || observedShadowRoots.has(root)) return;
    observedShadowRoots.add(root);
    scanRootMediaElements(root);
    const obs = new MutationObserver((mutations) => {
      for (const m of mutations) {
        for (const added of m.addedNodes) {
          if (added instanceof HTMLMediaElement) {
            watchMediaCandidate(added);
          } else if (added && added.querySelectorAll) {
            scanRootMediaElements(added);
            if (added.shadowRoot) observeRootForMedia(added.shadowRoot);
          }
        }
      }
    });
    obs.observe(root, { childList: true, subtree: true });
  }

  document.addEventListener(
    "play",
    (e) => {
      if (e.target instanceof HTMLMediaElement) {
        attachToMediaElement(e.target);
      }
    },
    true
  );

  document.addEventListener(
    "playing",
    (e) => {
      if (e.target instanceof HTMLMediaElement) {
        attachToMediaElement(e.target);
      }
    },
    true
  );

  // SPA navigation listener (YouTube, Spotify Web, Netflix, Hotstar, Meet)
  window.addEventListener("yt-navigate-finish", () => {
    scanRootMediaElements(document);
    applyConfigAll(currentConfig);
  });
  window.addEventListener("popstate", () => {
    applyConfigAll(currentConfig);
  });

  if (document.documentElement) {
    observeRootForMedia(document.documentElement);
  } else {
    document.addEventListener("DOMContentLoaded", () => {
      if (document.documentElement) observeRootForMedia(document.documentElement);
    });
  }

  if (api?.storage?.local) {
    api.storage.local.get([STORAGE_KEY, ...LEGACY_STORAGE_KEYS]).then((res) => {
      const raw = res?.[STORAGE_KEY] || res?.equiliser_config_v2_2 || res?.equiliser_config_v2;
      if (raw) {
        applyConfigAll(raw);
      }
    }).catch(() => {});

    api.storage.onChanged.addListener((changes) => {
      const ch = changes[STORAGE_KEY] || changes.equiliser_config_v2_2;
      if (ch && ch.newValue) {
        applyConfigAll(ch.newValue);
      }
    });
  }

  if (api?.runtime?.onMessage) {
    api.runtime.onMessage.addListener((msg, _sender, sendResponse) => {
      if (msg && msg.type === "EQUILISER_GET_TAB_SPECTRUM") {
        const playing = isAnyMediaPlaying();
        const ctxInfo = refreshTabAudioContext();
        const pageCfg = resolveEffectiveConfigForPage(currentConfig);
        const host = window.location?.hostname || "";
        const siteMatch = resolveSiteProfileForHost(host, currentConfig.siteProfileMemory);

        if (!playing) {
          sendResponse({
            active: false,
            bins: [],
            iso10Db: null,
            sampleRate: sharedAudioCtx?.sampleRate || null,
            hostname: host,
            tabContext: ctxInfo,
            effectivePresetId: pageCfg.activePresetId,
            matchedSiteDomain: siteMatch?.matchedDomain || null,
            attachedCount: activeChains.size,
            idleBypassed: activeChains.size > 0
          });
          return false;
        }
        const bins = extractBinsFromAnalyser(playing.analyser, playing.fftBuf);
        const iso10Db = extractIso10DbFromAnalyser(
          playing.preAnalyser,
          playing.preFloatFreqBuf,
          playing.ctx?.sampleRate || 48000
        );
        playing.preAnalyser.getFloatTimeDomainData(playing.preTimeBuf);
        let rmsSum = 0;
        for (let i = 0; i < playing.preTimeBuf.length; i++) rmsSum += playing.preTimeBuf[i] * playing.preTimeBuf[i];
        const liveRms = Math.sqrt(rmsSum / Math.max(1, playing.preTimeBuf.length));
        lastEstimatedSplDbA = estimateSplDbA(liveRms, currentConfig.volumeBoostPercent || 100);
        sendResponse({
          active: true,
          bins,
          iso10Db,
          estimatedSplDbA: lastEstimatedSplDbA,
          aiBackendLabel: aiEngine.runtime.label,
          aiControlMode: currentConfig.aiControlMode || AI_CONTROL_MODES.MANUAL_CUSTOM,
          sampleRate: playing.ctx?.sampleRate || sharedAudioCtx?.sampleRate || null,
          hostname: host,
          tabContext: ctxInfo,
          effectivePresetId: pageCfg.activePresetId,
          matchedSiteDomain: siteMatch?.matchedDomain || null,
          attachedCount: activeChains.size,
          idleBypassed: Boolean(playing.isIdleBypassed)
        });
        return false;
      }
      return false;
    });
  }
})();
