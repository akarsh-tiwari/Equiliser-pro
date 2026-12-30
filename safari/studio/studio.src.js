import {
  RAMP_TIME_CONSTANT_SEC,
  BUILT_IN_PRESETS,
  BACKGROUND_THEMES,
  ISO_FREQUENCIES,
  ISO_SHORT_LABELS,
  DEFAULT_Q,
  defaultConfig,
  sanitizeConfig,
  searchAutoEqProfiles,
  getAutoEqProfile,
  resolveThemePalette,
  compositeResponseCurve,
  effectivePreampDb,
  parseIncomingPresetOrBackup,
  createBackupPayload,
  SmartAutoPresetTracker
} from "../shared/dsp_core.mjs";

let cfg = defaultConfig();
cfg.edgeLightingEnabled = true;
const STUDIO_ONBOARDING_KEY = "equiliser_studio_onboarding_done";
try {
  cfg.hasCompletedOnboarding = localStorage.getItem(STUDIO_ONBOARDING_KEY) === "true";
} catch {
  cfg.hasCompletedOnboarding = false;
}

const player = document.getElementById("studioPlayer");
const canvas = document.getElementById("studioCanvas");
const ctx2d = canvas.getContext("2d");
const edgeEl = document.getElementById("edgeGlowViewport");
const autoTracker = new SmartAutoPresetTracker();

let audioCtx = null;
let nodes = null;

function makeSubCurve() {
  const c = new Float32Array(257);
  for (let i = 0; i < 257; i++) {
    const x = (i * 2) / 256 - 1;
    c[i] = x / (1 + Math.abs(x)) + 0.25 * x * x;
  }
  return c;
}

function makeExciterCurve() {
  const c = new Float32Array(257);
  for (let i = 0; i < 257; i++) {
    const x = (i * 2) / 256 - 1;
    c[i] = x + 0.35 * x * Math.abs(x);
  }
  return c;
}

function initWebAudioGraph() {
  if (audioCtx) return;
  const Ctx = window.AudioContext || window.webkitAudioContext;
  audioCtx = new Ctx({ latencyHint: "interactive" });
  const source = audioCtx.createMediaElementSource(player);

  const preAnalyser = audioCtx.createAnalyser();
  preAnalyser.fftSize = 1024;
  preAnalyser.smoothingTimeConstant = 0.62;

  const preamp = audioCtx.createGain();
  const autoEqBands = ISO_FREQUENCIES.map((f) => {
    const b = audioCtx.createBiquadFilter();
    b.type = "peaking";
    b.frequency.value = f;
    b.Q.value = DEFAULT_Q;
    return b;
  });

  const shelf = audioCtx.createBiquadFilter();
  shelf.type = "lowshelf";
  shelf.frequency.value = 85;

  const bands = ISO_FREQUENCIES.map((f) => {
    const b = audioCtx.createBiquadFilter();
    b.type = "peaking";
    b.frequency.value = f;
    b.Q.value = DEFAULT_Q;
    return b;
  });

  const fidelityShelf = audioCtx.createBiquadFilter();
  fidelityShelf.type = "highshelf";
  fidelityShelf.frequency.value = 4200;

  const fidelityHp = audioCtx.createBiquadFilter();
  fidelityHp.type = "highpass";
  fidelityHp.frequency.value = 4200;
  const fidelityShaper = audioCtx.createWaveShaper();
  fidelityShaper.curve = makeExciterCurve();
  const fidelityGain = audioCtx.createGain();
  fidelityGain.gain.value = 0;

  const subLp = audioCtx.createBiquadFilter();
  subLp.type = "lowpass";
  subLp.frequency.value = 65;
  const subShaper = audioCtx.createWaveShaper();
  subShaper.curve = makeSubCurve();
  const subDcHp = audioCtx.createBiquadFilter();
  subDcHp.type = "highpass";
  subDcHp.frequency.value = 38;
  const subPunchGain = audioCtx.createGain();
  subPunchGain.gain.value = 0;

  const sumBus = audioCtx.createGain();

  const nightComp = audioCtx.createDynamicsCompressor();
  nightComp.threshold.value = 0;
  nightComp.knee.value = 12;
  nightComp.ratio.value = 1;
  nightComp.attack.value = 0.006;
  nightComp.release.value = 0.14;
  const nightMakeup = audioCtx.createGain();
  nightMakeup.gain.value = 1;

  const splitter = audioCtx.createChannelSplitter(2);
  const merger = audioCtx.createChannelMerger(2);
  const lToL = audioCtx.createGain();
  const rToL = audioCtx.createGain();
  const lToR = audioCtx.createGain();
  const rToR = audioCtx.createGain();

  const crossDelayL = audioCtx.createDelay(0.05);
  const crossDelayR = audioCtx.createDelay(0.05);
  crossDelayL.delayTime.value = 0.00028;
  crossDelayR.delayTime.value = 0.00028;
  const crossLpL = audioCtx.createBiquadFilter();
  const crossLpR = audioCtx.createBiquadFilter();
  crossLpL.type = "lowpass";
  crossLpR.type = "lowpass";
  crossLpL.frequency.value = 950;
  crossLpR.frequency.value = 950;
  const crossGainL = audioCtx.createGain();
  const crossGainR = audioCtx.createGain();
  crossGainL.gain.value = 0;
  crossGainR.gain.value = 0;

  const roomDelayL = audioCtx.createDelay(0.05);
  const roomDelayR = audioCtx.createDelay(0.05);
  roomDelayL.delayTime.value = 0.011;
  roomDelayR.delayTime.value = 0.014;
  const roomGainL = audioCtx.createGain();
  const roomGainR = audioCtx.createGain();
  roomGainL.gain.value = 0;
  roomGainR.gain.value = 0;

  const panner = audioCtx.createStereoPanner ? audioCtx.createStereoPanner() : null;
  let orbitLfo = null;
  let orbitDepthGain = null;
  if (panner) {
    orbitLfo = audioCtx.createOscillator();
    orbitLfo.type = "sine";
    orbitLfo.frequency.value = 0.14;
    orbitDepthGain = audioCtx.createGain();
    orbitDepthGain.gain.value = 0;
    orbitLfo.connect(orbitDepthGain);
    orbitDepthGain.connect(panner.pan);
    orbitLfo.start();
  }

  const limiter = audioCtx.createDynamicsCompressor();
  limiter.threshold.value = -0.15;
  limiter.knee.value = 0;
  limiter.ratio.value = 20;
  limiter.attack.value = 0.001;
  limiter.release.value = 0.06;

  const analyser = audioCtx.createAnalyser();
  analyser.fftSize = 1024;
  analyser.smoothingTimeConstant = 0.68;

  source.connect(preAnalyser);
  preAnalyser.connect(preamp);
  let prev = preamp;
  for (const ab of autoEqBands) { prev.connect(ab); prev = ab; }
  prev.connect(shelf);
  prev = shelf;
  for (const b of bands) { prev.connect(b); prev = b; }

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

  sumBus.connect(nightComp);
  nightComp.connect(nightMakeup);
  nightMakeup.connect(splitter);

  splitter.connect(lToL, 0); splitter.connect(rToL, 1);
  splitter.connect(lToR, 0); splitter.connect(rToR, 1);
  lToL.connect(merger, 0, 0); rToL.connect(merger, 0, 0);
  lToR.connect(merger, 0, 1); rToR.connect(merger, 0, 1);

  splitter.connect(crossDelayR, 1); crossDelayR.connect(crossLpL); crossLpL.connect(crossGainL); crossGainL.connect(merger, 0, 0);
  splitter.connect(crossDelayL, 0); crossDelayL.connect(crossLpR); crossLpR.connect(crossGainR); crossGainR.connect(merger, 0, 1);
  splitter.connect(roomDelayL, 1); roomDelayL.connect(roomGainL); roomGainL.connect(merger, 0, 0);
  splitter.connect(roomDelayR, 0); roomDelayR.connect(roomGainR); roomGainR.connect(merger, 0, 1);

  if (panner) {
    merger.connect(panner);
    panner.connect(limiter);
  } else {
    merger.connect(limiter);
  }
  limiter.connect(analyser);
  analyser.connect(audioCtx.destination);

  nodes = {
    preAnalyser,
    preFft: new Uint8Array(preAnalyser.frequencyBinCount),
    preTimeBuf: new Float32Array(preAnalyser.fftSize),
    preamp,
    autoEqBands,
    shelf,
    bands,
    fidelityShelf,
    fidelityGain,
    subPunchGain,
    nightComp,
    nightMakeup,
    lToL,
    rToL,
    lToR,
    rToR,
    crossGainL,
    crossGainR,
    roomDelayL,
    roomDelayR,
    roomGainL,
    roomGainR,
    panner,
    orbitLfo,
    orbitDepthGain,
    limiter,
    analyser,
    fft: new Uint8Array(analyser.frequencyBinCount)
  };
  syncAudioNodes();
}

function syncAudioNodes() {
  if (!nodes || !audioCtx) return;
  const t = audioCtx.currentTime;
  const tau = RAMP_TIME_CONSTANT_SEC;
  if (!cfg.dspEnabled || player.paused) {
    nodes.preamp.gain.setTargetAtTime(1, t, tau);
    nodes.autoEqBands.forEach((b) => b.gain.setTargetAtTime(0, t, tau));
    nodes.shelf.gain.setTargetAtTime(0, t, tau);
    nodes.bands.forEach((b) => b.gain.setTargetAtTime(0, t, tau));
    nodes.fidelityShelf.gain.setTargetAtTime(0, t, tau);
    nodes.fidelityGain.gain.setTargetAtTime(0, t, tau);
    nodes.subPunchGain.gain.setTargetAtTime(0, t, tau);
    nodes.nightComp.threshold.setTargetAtTime(0, t, tau);
    nodes.nightComp.ratio.setTargetAtTime(1, t, tau);
    nodes.nightMakeup.gain.setTargetAtTime(1, t, tau);
    nodes.lToL.gain.setTargetAtTime(1, t, tau);
    nodes.rToL.gain.setTargetAtTime(0, t, tau);
    nodes.lToR.gain.setTargetAtTime(0, t, tau);
    nodes.rToR.gain.setTargetAtTime(1, t, tau);
    nodes.crossGainL.gain.setTargetAtTime(0, t, tau);
    nodes.crossGainR.gain.setTargetAtTime(0, t, tau);
    nodes.roomGainL.gain.setTargetAtTime(0, t, tau);
    nodes.roomGainR.gain.setTargetAtTime(0, t, tau);
    if (nodes.panner && nodes.orbitDepthGain) {
      nodes.panner.pan.setTargetAtTime(0, t, tau);
      nodes.orbitDepthGain.gain.setTargetAtTime(0, t, tau);
    }
    return;
  }

  const autoProfile = getAutoEqProfile(cfg.autoEqProfileId);
  nodes.autoEqBands.forEach((ab, i) => {
    ab.Q.setTargetAtTime(autoProfile?.bandQs?.[i] ?? DEFAULT_Q, t, tau);
    ab.gain.setTargetAtTime(autoProfile ? (Number(autoProfile.bandGainsDb[i]) || 0) : 0, t, tau);
  });

  const effDb = effectivePreampDb(cfg.preampDb, cfg.autoPreamp, cfg.bands, cfg.bassBoostPercent, cfg.autoEqProfileId);
  nodes.preamp.gain.setTargetAtTime(Math.pow(10, effDb / 20), t, tau);
  nodes.shelf.gain.setTargetAtTime((cfg.bassBoostPercent / 100) * 7.5, t, tau);
  cfg.bands.forEach((b, i) => {
    nodes.bands[i].Q.setTargetAtTime(b.qFactor, t, tau);
    nodes.bands[i].gain.setTargetAtTime(b.gainDb, t, tau);
  });

  const fidNorm = (cfg.fidelityEnhancerPercent || 0) / 100;
  nodes.fidelityShelf.gain.setTargetAtTime(fidNorm * 4.5, t, tau);
  nodes.fidelityGain.gain.setTargetAtTime(fidNorm * 0.24, t, tau);
  nodes.subPunchGain.gain.setTargetAtTime(((cfg.subBassPunchPercent || 0) / 100) * 0.38, t, tau);

  if (cfg.nightModeEnabled) {
    nodes.nightComp.threshold.setTargetAtTime(-24, t, tau);
    nodes.nightComp.ratio.setTargetAtTime(4, t, tau);
    nodes.nightMakeup.gain.setTargetAtTime(1.95, t, tau);
  } else {
    nodes.nightComp.threshold.setTargetAtTime(0, t, tau);
    nodes.nightComp.ratio.setTargetAtTime(1, t, tau);
    nodes.nightMakeup.gain.setTargetAtTime(1, t, tau);
  }

  const surroundMix = cfg.binaural3dEnabled ? (cfg.binauralSurroundIntensityPercent ?? 60) / 100 : 0;
  const roomNorm = (cfg.binauralRoomSizePercent ?? 40) / 100;
  const w = Math.max(1 + (cfg.virtualizerPercent / 100) * 0.85, cfg.binaural3dEnabled ? 1.18 + surroundMix * 0.48 : 1);
  nodes.lToL.gain.setTargetAtTime(0.5 * (1 + w), t, tau);
  nodes.rToL.gain.setTargetAtTime(0.5 * (1 - w), t, tau);
  nodes.lToR.gain.setTargetAtTime(0.5 * (1 - w), t, tau);
  nodes.rToR.gain.setTargetAtTime(0.5 * (1 + w), t, tau);

  nodes.crossGainL.gain.setTargetAtTime(0.22 * surroundMix, t, tau);
  nodes.crossGainR.gain.setTargetAtTime(0.22 * surroundMix, t, tau);
  const roomSec = 0.003 + roomNorm * 0.021;
  nodes.roomDelayL.delayTime.setTargetAtTime(roomSec, t, tau);
  nodes.roomDelayR.delayTime.setTargetAtTime(Math.min(0.048, roomSec * 1.25), t, tau);
  const rg = 0.16 * (0.4 + 0.6 * roomNorm) * surroundMix;
  nodes.roomGainL.gain.setTargetAtTime(rg, t, tau);
  nodes.roomGainR.gain.setTargetAtTime(rg, t, tau);

  if (nodes.panner && nodes.orbitLfo && nodes.orbitDepthGain) {
    const bal = Math.max(-1, Math.min(1, (cfg.stereoBalance || 0) / 100));
    nodes.panner.pan.setTargetAtTime(bal, t, tau);
    if (cfg.orbit3dEnabled) {
      nodes.orbitLfo.frequency.setTargetAtTime(cfg.orbit3dSpeedHz || 0.14, t, tau);
      nodes.orbitDepthGain.gain.setTargetAtTime(((cfg.orbit3dDepthPercent || 80) / 100) * (1 - Math.abs(bal) * 0.5), t, tau);
    } else {
      nodes.orbitDepthGain.gain.setTargetAtTime(0, t, tau);
    }
  }

  nodes.limiter.threshold.setTargetAtTime(cfg.limiterEnabled ? -0.15 : 0, t, tau);
  nodes.limiter.ratio.setTargetAtTime(cfg.limiterEnabled ? 20 : 1, t, tau);
}

function allPresets() {
  return [...BUILT_IN_PRESETS, ...(cfg.customPresets || [])];
}

function applyStudioTheme() {
  const pal = resolveThemePalette(cfg);
  const root = document.documentElement;
  root.style.setProperty("--cyan", pal.accent);
  root.style.setProperty("--mint", pal.accent2);
  root.style.setProperty("--glass", pal.bgGlass);
  root.style.setProperty("--border", pal.border);
  root.style.setProperty("--text", pal.textMain);
  root.style.setProperty("--muted", pal.textDim);
  root.style.colorScheme = pal.isLight ? "light" : "dark";
  document.body.style.background = `linear-gradient(180deg, ${pal.bgTop}, ${pal.bgBottom})`;
  const customBgEl = document.getElementById("customBgColor");
  const customAccEl = document.getElementById("customAccentColor");
  const showCustom = cfg.backgroundTheme === "CUSTOM_GRADIENT";
  customBgEl.style.display = showCustom ? "inline-block" : "none";
  customAccEl.style.display = showCustom ? "inline-block" : "none";
  return pal;
}

function renderAutoEqPicker() {
  const sel = document.getElementById("studioAutoEqSelect");
  const q = document.getElementById("studioAutoEqSearch").value || "";
  const matches = searchAutoEqProfiles(q);
  sel.innerHTML = "";
  const none = document.createElement("option");
  none.value = "";
  none.textContent = "None (Uncalibrated)";
  if (!cfg.autoEqProfileId) none.selected = true;
  sel.appendChild(none);
  for (const p of matches) {
    const opt = document.createElement("option");
    opt.value = p.id;
    opt.textContent = `${p.brand} ${p.model} (${p.category})`;
    if (p.id === cfg.autoEqProfileId) opt.selected = true;
    sel.appendChild(opt);
  }
}

function renderControls() {
  applyStudioTheme();
  const themeSel = document.getElementById("themeSelect");
  if (themeSel.options.length === 0) {
    for (const t of BACKGROUND_THEMES) {
      const opt = document.createElement("option");
      opt.value = t.key;
      opt.textContent = t.title;
      themeSel.appendChild(opt);
    }
  }
  themeSel.value = cfg.backgroundTheme;
  renderAutoEqPicker();

  const listEl = document.getElementById("presetList");
  listEl.innerHTML = "";
  for (const p of allPresets()) {
    const btn = document.createElement("button");
    btn.className = `preset-item${p.id === cfg.activePresetId ? " active" : ""}`;
    const h4 = document.createElement("h4");
    h4.textContent = p.name;
    const sub = document.createElement("p");
    sub.textContent = p.subtitle;
    btn.appendChild(h4);
    btn.appendChild(sub);
    btn.onclick = () => {
      cfg.activePresetId = p.id;
      cfg.autoGenrePresetMode = false;
      cfg.bands = p.bands.map((b) => ({ ...b }));
      cfg.preampDb = p.preampDb;
      cfg.bassBoostPercent = p.bassBoostPercent;
      cfg.virtualizerPercent = p.virtualizerPercent;
      cfg = sanitizeConfig(cfg);
      syncAudioNodes();
      renderControls();
      drawFrame();
    };
    listEl.appendChild(btn);
  }

  const active = allPresets().find((p) => p.id === cfg.activePresetId);
  document.getElementById("presetSub").textContent = active ? active.subtitle : "Custom Curve";
  const effDb = effectivePreampDb(cfg.preampDb, cfg.autoPreamp, cfg.bands, cfg.bassBoostPercent, cfg.autoEqProfileId);
  document.getElementById("headroomLabel").textContent = `Preamp ${effDb >= 0 ? "+" : ""}${effDb.toFixed(1)} dB • -0.1 dBFS SAFE`;
  document.getElementById("toggleDspBtn").textContent = cfg.dspEnabled ? "DSP ON" : "BYPASSED";
  document.getElementById("bassText").textContent = `${Math.round(cfg.bassBoostPercent)}%`;
  document.getElementById("spatialText").textContent = `${Math.round(cfg.virtualizerPercent)}%`;
  document.getElementById("subPunchText").textContent = `${Math.round(cfg.subBassPunchPercent || 0)}%`;
  document.getElementById("fidelityText").textContent = `${Math.round(cfg.fidelityEnhancerPercent || 0)}%`;
  document.getElementById("binauralChk").checked = Boolean(cfg.binaural3dEnabled);
  document.getElementById("orbitChk").checked = Boolean(cfg.orbit3dEnabled);
  document.getElementById("nightChk").checked = Boolean(cfg.nightModeEnabled);
  document.getElementById("autoModeChk").checked = Boolean(cfg.autoGenrePresetMode);

  const stripContainer = document.getElementById("stripContainer");
  stripContainer.innerHTML = "";
  cfg.bands.forEach((b, idx) => {
    const div = document.createElement("div");
    div.className = "strip";
    const span = document.createElement("span");
    span.className = "mono";
    span.textContent = `${b.gainDb >= 0 ? "+" : ""}${b.gainDb.toFixed(1)}`;
    div.appendChild(span);
    const rng = document.createElement("input");
    rng.type = "range";
    rng.min = "-12"; rng.max = "12"; rng.step = "0.1";
    rng.value = String(b.gainDb);
    rng.oninput = (e) => {
      cfg.bands[idx].gainDb = parseFloat(e.target.value);
      syncAudioNodes();
      renderControls();
      drawFrame();
    };
    const lbl = document.createElement("span");
    lbl.style.fontSize = "11px";
    lbl.style.color = "var(--muted)";
    lbl.textContent = ISO_SHORT_LABELS[idx];
    div.appendChild(rng);
    div.appendChild(lbl);
    stripContainer.appendChild(div);
  });
}

function drawFrame() {
  const w = canvas.width;
  const h = canvas.height;
  ctx2d.clearRect(0, 0, w, h);

  let bassEnergy = 0;
  if (nodes && !player.paused) {
    nodes.analyser.getByteFrequencyData(nodes.fft);
    const bins = 40;
    const bw = w / bins;
    for (let i = 0; i < bins; i++) {
      const fi = Math.min(nodes.fft.length - 1, Math.floor(Math.pow(i / (bins - 1), 2.0) * (nodes.fft.length * 0.72)) + 1);
      const v = nodes.fft[fi] / 255;
      if (i < 8) bassEnergy += v / 8;
      if (cfg.visualizerStyle === "MIRROR_SYMMETRICAL") {
        const span = v * (h * 0.44);
        ctx2d.fillStyle = "rgba(0, 229, 255, 0.28)";
        ctx2d.fillRect(i * bw + 2, h * 0.5 - span, bw - 4, span * 2);
      } else {
        const bh = v * (h - 20);
        ctx2d.fillStyle = "rgba(0, 230, 153, 0.24)";
        ctx2d.fillRect(i * bw + 2, h - bh, bw - 4, bh);
      }
    }

    if (cfg.autoGenrePresetMode && cfg.dspEnabled) {
      const nowMs = Date.now();
      if (nowMs - lastAutoEvalMs >= 800) {
        lastAutoEvalMs = nowMs;
        nodes.preAnalyser.getFloatTimeDomainData(nodes.preTimeBuf);
        const matched = autoTracker.evaluate(
          { pcm: nodes.preTimeBuf, sampleRate: audioCtx ? audioCtx.sampleRate : 48000 },
          cfg.activePresetId
        );
        if (matched) {
          const p = BUILT_IN_PRESETS.find((item) => item.id === matched);
          if (p) {
            cfg.activePresetId = p.id;
            cfg.bands = p.bands.map((b) => ({ ...b }));
            cfg.preampDb = p.preampDb;
            cfg.autoPreamp = p.autoPreamp;
            cfg.bassBoostPercent = p.bassBoostPercent;
            cfg.virtualizerPercent = p.virtualizerPercent;
            cfg.limiterEnabled = p.limiterEnabled;
            cfg.stageMode = p.stageMode;
            syncAudioNodes();
            renderControls();
          }
        }
      }
    }
  }

  const pal = resolveThemePalette(cfg);
  if (cfg.edgeLightingEnabled && !player.paused && !player.ended && bassEnergy > 0.005) {
    edgeEl.style.opacity = "1";
    const blur = Math.round(18 + bassEnergy * 34);
    const spread = Math.round(8 + bassEnergy * 18);
    edgeEl.style.boxShadow = `inset 0 0 ${blur}px ${spread}px ${pal.accent}`;
  } else if (edgeEl.style.opacity !== "0") {
    edgeEl.style.opacity = "0";
  }

  const midY = h * 0.5;
  ctx2d.strokeStyle = "rgba(255,255,255,0.12)";
  ctx2d.beginPath(); ctx2d.moveTo(0, midY); ctx2d.lineTo(w, midY); ctx2d.stroke();

  const curve = compositeResponseCurve(cfg.bands, cfg.bassBoostPercent, 180, 48000, cfg.autoEqProfileId);
  ctx2d.beginPath();
  curve.forEach((pt, i) => {
    const x = (i / (curve.length - 1)) * w;
    const g = cfg.dspEnabled ? Math.max(-15, Math.min(15, pt.gainDb)) : 0;
    const y = midY - (g / 15) * (h * 0.42);
    if (i === 0) ctx2d.moveTo(x, y); else ctx2d.lineTo(x, y);
  });
  const grad = ctx2d.createLinearGradient(0, 0, w, 0);
  grad.addColorStop(0, pal.accent); grad.addColorStop(1, pal.accent2);
  ctx2d.strokeStyle = grad;
  ctx2d.lineWidth = 3;
  ctx2d.stroke();
}

let animId = null;
let lastAutoEvalMs = 0;

function stopVisLoop() {
  if (animId !== null) {
    cancelAnimationFrame(animId);
    animId = null;
  }
}

function startVisLoop() {
  if (animId !== null || document.hidden || player.paused || player.ended) return;
  const loop = () => {
    if (document.hidden || player.paused || player.ended) {
      animId = null;
      return;
    }
    drawFrame();
    animId = requestAnimationFrame(loop);
  };
  animId = requestAnimationFrame(loop);
}

document.addEventListener("visibilitychange", () => {
  if (document.hidden) {
    stopVisLoop();
  } else if (!player.paused && !player.ended) {
    startVisLoop();
  }
});

player.addEventListener("play", () => {
  initWebAudioGraph();
  if (audioCtx && audioCtx.state === "suspended") audioCtx.resume();
  syncAudioNodes();
  startVisLoop();
});
player.addEventListener("pause", () => {
  syncAudioNodes();
  stopVisLoop();
  drawFrame();
});
player.addEventListener("ended", () => {
  stopVisLoop();
  autoTracker.reset();
  drawFrame();
});

document.getElementById("audioFileInput").onchange = (e) => {
  const f = e.target.files && e.target.files[0];
  if (!f) return;
  player.src = URL.createObjectURL(f);
  player.play();
};
document.getElementById("toggleDspBtn").onclick = () => {
  cfg.dspEnabled = !cfg.dspEnabled;
  syncAudioNodes(); renderControls(); drawFrame();
};
document.getElementById("flatBtn").onclick = () => {
  cfg.bands.forEach((b) => { b.gainDb = 0; });
  syncAudioNodes(); renderControls(); drawFrame();
};
document.getElementById("bassRange").oninput = (e) => {
  cfg.bassBoostPercent = parseFloat(e.target.value);
  syncAudioNodes(); renderControls(); drawFrame();
};
document.getElementById("spatialRange").oninput = (e) => {
  cfg.virtualizerPercent = parseFloat(e.target.value);
  syncAudioNodes(); renderControls(); drawFrame();
};
document.getElementById("subPunchRange").oninput = (e) => {
  cfg.subBassPunchPercent = parseFloat(e.target.value);
  syncAudioNodes(); renderControls();
};
document.getElementById("fidelityRange").oninput = (e) => {
  cfg.fidelityEnhancerPercent = parseFloat(e.target.value);
  syncAudioNodes(); renderControls();
};
document.getElementById("binauralChk").onchange = (e) => {
  cfg.binaural3dEnabled = e.target.checked;
  syncAudioNodes(); renderControls();
};
document.getElementById("orbitChk").onchange = (e) => {
  cfg.orbit3dEnabled = e.target.checked;
  syncAudioNodes(); renderControls();
};
document.getElementById("nightChk").onchange = (e) => {
  cfg.nightModeEnabled = e.target.checked;
  syncAudioNodes(); renderControls();
};
document.getElementById("autoModeChk").onchange = (e) => {
  cfg.autoGenrePresetMode = e.target.checked;
  if (!cfg.autoGenrePresetMode) autoTracker.reset();
  renderControls();
};
document.getElementById("studioAutoEqSearch").oninput = () => renderAutoEqPicker();
document.getElementById("studioAutoEqSelect").onchange = (e) => {
  cfg.autoEqProfileId = e.target.value || null;
  syncAudioNodes(); renderControls(); drawFrame();
};
document.getElementById("autoPreChk").onchange = (e) => {
  cfg.autoPreamp = e.target.checked;
  syncAudioNodes(); renderControls();
};
document.getElementById("limChk").onchange = (e) => {
  cfg.limiterEnabled = e.target.checked;
  syncAudioNodes();
};
document.getElementById("edgeChk").onchange = (e) => {
  cfg.edgeLightingEnabled = e.target.checked;
  drawFrame();
};
document.getElementById("visStyleSelect").onchange = (e) => {
  cfg.visualizerStyle = e.target.value;
  drawFrame();
};
document.getElementById("autoEqFile").onchange = async (e) => {
  const f = e.target.files && e.target.files[0];
  if (!f) return;
  const parsed = parseIncomingPresetOrBackup(await f.text(), f.name);
  if (parsed.kind === "preset") {
    cfg.customPresets.push(parsed.preset);
    cfg.activePresetId = parsed.preset.id;
    cfg.bands = parsed.preset.bands.map((b) => ({ ...b }));
    syncAudioNodes(); renderControls(); drawFrame();
  }
};
document.getElementById("exportJson").onclick = () => {
  const blob = new Blob([JSON.stringify(createBackupPayload(cfg), null, 2)], { type: "application/json" });
  const a = document.createElement("a");
  const url = URL.createObjectURL(blob);
  a.href = url;
  a.download = "equiliser_studio_backup.json";
  a.click();
  setTimeout(() => URL.revokeObjectURL(url), 1000);
};
document.getElementById("themeSelect").onchange = (e) => {
  cfg.backgroundTheme = e.target.value;
  renderControls(); drawFrame();
};
document.getElementById("customBgColor").oninput = (e) => {
  cfg.backgroundTheme = "CUSTOM_GRADIENT";
  cfg.customBackgroundPrimaryArgb = (0xff000000 | parseInt(e.target.value.slice(1), 16)) >>> 0;
  renderControls(); drawFrame();
};
document.getElementById("customAccentColor").oninput = (e) => {
  cfg.backgroundTheme = "CUSTOM_GRADIENT";
  cfg.customThemeAccentArgb = (0xff000000 | parseInt(e.target.value.slice(1), 16)) >>> 0;
  renderControls(); drawFrame();
};
const quickGuideModal = document.getElementById("quickGuideModal");
const guideTabTour = document.getElementById("guideTabTour");
const guideTabSetup = document.getElementById("guideTabSetup");
const guidePanelTour = document.getElementById("guidePanelTour");
const guidePanelSetup = document.getElementById("guidePanelSetup");

function openQuickGuide(tab = "tour") {
  if (!quickGuideModal) return;
  const isSetup = tab === "setup";
  guideTabTour.classList.toggle("active", !isSetup);
  guideTabSetup.classList.toggle("active", isSetup);
  guidePanelTour.hidden = isSetup;
  guidePanelSetup.hidden = !isSetup;
  quickGuideModal.hidden = false;
}

function closeQuickGuide(markCompleted = true) {
  if (quickGuideModal) quickGuideModal.hidden = true;
  if (markCompleted && !cfg.hasCompletedOnboarding) {
    cfg.hasCompletedOnboarding = true;
    try {
      localStorage.setItem(STUDIO_ONBOARDING_KEY, "true");
    } catch {
      // ignore storage quota errors
    }
  }
}

document.getElementById("quickGuideBtn")?.addEventListener("click", () => openQuickGuide("tour"));
document.getElementById("closeQuickGuideBtn")?.addEventListener("click", () => closeQuickGuide(true));
document.getElementById("completeQuickGuideBtn")?.addEventListener("click", () => closeQuickGuide(true));
guideTabTour?.addEventListener("click", () => openQuickGuide("tour"));
guideTabSetup?.addEventListener("click", () => openQuickGuide("setup"));

renderControls();
drawFrame();
if (!cfg.hasCompletedOnboarding) {
  openQuickGuide("tour");
}
