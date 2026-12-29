import {
  APP_VERSION_LABEL,
  AUTOEQ_CATEGORIES,
  AUTOEQ_HEADPHONE_PROFILES,
  BUILT_IN_PRESETS,
  ISO_FREQUENCIES,
  ISO_SHORT_LABELS,
  KNOWN_WINDOWS_APPS,
  SIGNATURE_GENRE_SHORTCUTS,
  classifyEndpointType,
  computeEffectivePreampDb,
  computeFrequencyResponseCurve,
  computeWindowsPowerModeOffsets,
  getAutoEqProfile,
  normalizeExeKey,
  searchAutoEqProfiles
} from "../shared/dsp-core.mjs";
import { translate } from "../shared/i18n.mjs";
import { AudioPreviewController } from "./audio-preview.js";
import { Part5CalibrationController } from "./part5-calibration.js";
import { VisualizerRenderer, resolvePaletteColors } from "./visualizer.js";

let state = null;
let config = null;
let runtimeStatus = {
  sleepState: { active: false, remainingMs: 0, isFadingOut: false, fadeMultiplier: 1.0 },
  automationStatus: {
    callClarityActive: false,
    activePerAppExe: null,
    activeEndpointType: "SPEAKER",
    idleSuspended: false
  },
  aiRuntimeStatus: {
    mode: "MANUAL_CUSTOM",
    backendLabel: "LiteRT v2.0",
    lastPromptTags: []
  },
  earHealthStatus: {
    estimatedSplDbA: 35.0,
    dailyDosePercent: 0.0,
    maxDbLockActive: false
  },
  lanServerStatus: {
    running: false,
    port: null,
    pin: null
  },
  engagementPrompts: { shouldShowWhatsNew: false, shouldShowRatingPrompt: false }
};

// Procedural Web Audio Ambient Mixer (Rain / Brown Noise / Vinyl Crackle)
const ambientAudio = (() => {
  let ctx = null;
  let masterGain = null;
  let rainGain = null;
  let brownGain = null;
  let vinylGain = null;
  let active = false;

  function ensureGraph() {
    if (ctx) return;
    const AudioCtx = window.AudioContext || window.webkitAudioContext;
    if (!AudioCtx) return;
    ctx = new AudioCtx();
    const len = ctx.sampleRate * 3;
    const makeBuf = (fillFn) => {
      const buf = ctx.createBuffer(2, len, ctx.sampleRate);
      for (let ch = 0; ch < 2; ch++) fillFn(buf.getChannelData(ch));
      return buf;
    };
    const rainBuf = makeBuf((d) => {
      let lp = 0;
      let hp = 0;
      let prev = 0;
      for (let i = 0; i < d.length; i++) {
        const w = Math.random() * 2 - 1;
        lp += 0.22 * (w - lp);
        hp = 0.96 * (hp + lp - prev);
        prev = lp;
        d[i] = Math.max(-0.9, Math.min(0.9, hp * 0.55));
      }
    });
    const brownBuf = makeBuf((d) => {
      let b = 0;
      for (let i = 0; i < d.length; i++) {
        b = Math.max(-1, Math.min(1, b * 0.992 + (Math.random() * 2 - 1) * 0.035));
        d[i] = b * 0.85;
      }
    });
    const vinylBuf = makeBuf((d) => {
      let pop = 0;
      for (let i = 0; i < d.length; i++) {
        const w = Math.random() * 2 - 1;
        if (Math.abs(w) > 0.9985) pop = 0.85;
        d[i] = pop * (w >= 0 ? 1 : -1) * 0.65;
        pop *= 0.72;
      }
    });

    masterGain = ctx.createGain();
    rainGain = ctx.createGain();
    brownGain = ctx.createGain();
    vinylGain = ctx.createGain();
    masterGain.gain.value = 0;
    masterGain.connect(ctx.destination);

    const mountLoop = (buf, gainNode) => {
      const src = ctx.createBufferSource();
      src.buffer = buf;
      src.loop = true;
      src.connect(gainNode);
      gainNode.connect(masterGain);
      src.start();
    };
    mountLoop(rainBuf, rainGain);
    mountLoop(brownBuf, brownGain);
    mountLoop(vinylBuf, vinylGain);
  }

  return {
    sync(ambCfg, dspEnabled) {
      const shouldRun = Boolean(dspEnabled && ambCfg?.enabled && Number(ambCfg?.masterLevel || 0) > 0.005);
      if (!shouldRun) {
        if (ctx && masterGain && active) {
          masterGain.gain.setTargetAtTime(0, ctx.currentTime, 0.06);
          active = false;
        }
        return;
      }
      ensureGraph();
      if (!ctx || !masterGain) return;
      if (ctx.state === "suspended") ctx.resume().catch(() => {});
      const now = ctx.currentTime;
      masterGain.gain.setTargetAtTime(Math.max(0, Math.min(1, Number(ambCfg.masterLevel) || 0.35)) * 0.24, now, 0.06);
      rainGain.gain.setTargetAtTime(Math.max(0, Math.min(1, Number(ambCfg.rainLevel) || 0)), now, 0.06);
      brownGain.gain.setTargetAtTime(Math.max(0, Math.min(1, Number(ambCfg.brownNoiseLevel) || 0)), now, 0.06);
      vinylGain.gain.setTargetAtTime(Math.max(0, Math.min(1, Number(ambCfg.vinylCrackleLevel) || 0)), now, 0.06);
      active = true;
    }
  };
})();
let communityFeed = { presets: [] };
let liveDevices = [];
let liveSessions = [];

let selectedAutoEqCategory = "All";
let editingCustomPresetId = null;
let pendingVolumeBoostPercent = 120;
let onboardingStep = 0;

let animationsPaused = false;
let windowHidden = typeof document !== "undefined" ? Boolean(document.hidden) : false;
let lastPausedRendered = false;
let latestFrame = { isPlaying: false, bins: new Array(32).fill(0) };

// Animated 60fps Spline EQ Curve Interpolation State
const CURVE_POINTS = 108;
let currentCurveGains = new Float32Array(CURVE_POINTS);
let startCurveGains = new Float32Array(CURVE_POINTS);
let targetCurveGains = new Float32Array(CURVE_POINTS);
let curveAnimStartMs = 0;
let curveAnimRafId = null;
const CURVE_ANIM_DURATION_MS = 450;

let toastTimer = null;

const vizCanvas = document.getElementById("vizCanvas");
const curveCanvas = document.getElementById("curveCanvas");
const obCurveCanvas = document.getElementById("obCurveCanvas");
const visualizer = new VisualizerRenderer(vizCanvas);

const preview = new AudioPreviewController((frame) => {
  latestFrame = frame;
  window.equiliserApi.reportPreviewAudio(frame);
  renderVisualizer();
});

const part5Controller = new Part5CalibrationController({
  getConfig: () => config,
  updateConfig: async (partial) => {
    config = await window.equiliserApi.updateConfig(partial);
    syncUi();
    return config;
  },
  selectPreset: async (presetId) => {
    config = await window.equiliserApi.selectPreset(presetId);
    syncUi();
    return config;
  },
  getLatestFrame: () => latestFrame,
  getDevices: () => liveDevices,
  showToast,
  playPop,
  downloadText
});

function lang() {
  return config?.appLanguage === "hi" ? "hi" : "en";
}

function tr(key) {
  return translate(key, lang());
}

function showToast(msg) {
  const el = document.getElementById("toastBanner");
  if (!el) return;
  el.textContent = msg;
  el.style.display = "block";
  if (toastTimer) clearTimeout(toastTimer);
  toastTimer = setTimeout(() => {
    el.style.display = "none";
  }, 2800);
}

function playPop() {
  preview.playPop(Boolean(config?.uiSoundsEnabled));
}

function activeThemeMeta() {
  return (state?.themes || []).find((t) => t.id === config?.backgroundTheme) || {
    accentPrimary: "#FF3B00",
    accentSecondary: "#FF3B00"
  };
}

function applyThemeToDom() {
  if (!config) return;
  document.body.setAttribute("data-theme", config.backgroundTheme || "AMOLED_PITCH_BLACK");
  const customPickers = document.getElementById("customThemePickers");
  if (config.backgroundTheme === "CUSTOM_GRADIENT") {
    customPickers.style.display = "flex";
    document.documentElement.style.setProperty(
      "--bg-root",
      `linear-gradient(145deg, ${config.customBgStart} 0%, ${config.customBgEnd} 100%)`
    );
    document.documentElement.style.setProperty("--accent-1", config.customAccent || "#7C4DFF");
  } else {
    customPickers.style.display = "none";
    document.documentElement.style.removeProperty("--bg-root");
    document.documentElement.style.removeProperty("--accent-1");
  }
}

function applyLocalizationToDom() {
  const currentLang = lang();
  document.documentElement.lang = currentLang;

  document.querySelectorAll("[data-i18n]").forEach((el) => {
    const key = el.getAttribute("data-i18n");
    if (key) el.textContent = tr(key);
  });
  document.querySelectorAll("[data-i18n-placeholder]").forEach((el) => {
    const key = el.getAttribute("data-i18n-placeholder");
    if (key) el.setAttribute("placeholder", tr(key));
  });
  document.querySelectorAll("[data-lang-btn]").forEach((btn) => {
    btn.classList.toggle("active", btn.getAttribute("data-lang-btn") === currentLang);
  });
  const langSel = document.getElementById("languageSelect");
  if (langSel) langSel.value = currentLang;
  document.getElementById("versionBadge").textContent = APP_VERSION_LABEL;
}

function applyWorkspaceTabToDom() {
  const tab = config?.activeWorkspaceTab || "ALL";
  document.querySelectorAll(".ws-tab-btn").forEach((btn) => {
    btn.classList.toggle("active", btn.getAttribute("data-ws-tab") === tab);
  });
  document.querySelectorAll(".ws-section").forEach((sec) => {
    const group = sec.getAttribute("data-ws-group");
    const visible = tab === "ALL" || group === tab;
    sec.setAttribute("data-hidden", visible ? "false" : "true");
  });
}

function drawSplineCanvas(canvasEl, gainsArray) {
  if (!canvasEl || !config) return;
  const rect = canvasEl.getBoundingClientRect();
  const w = rect.width || canvasEl.clientWidth || 600;
  const h = rect.height || canvasEl.clientHeight || 122;
  if (w < 20 || h < 20) return;

  const dpr = window.devicePixelRatio || 1;
  canvasEl.width = Math.floor(w * dpr);
  canvasEl.height = Math.floor(h * dpr);
  const ctx = canvasEl.getContext("2d");
  ctx.setTransform(dpr, 0, 0, dpr, 0, 0);
  ctx.clearRect(0, 0, w, h);

  // Subtle dB & ISO frequency reference grid
  ctx.strokeStyle = "rgba(255,255,255,0.08)";
  ctx.lineWidth = 1;
  for (const frac of [0.22, 0.5, 0.78]) {
    ctx.beginPath();
    ctx.moveTo(0, h * frac);
    ctx.lineTo(w, h * frac);
    ctx.stroke();
  }

  const lnMin = Math.log(20);
  const lnMax = Math.log(20000);
  ctx.fillStyle = "rgba(148,163,184,0.65)";
  ctx.font = "600 9.5px Segoe UI, sans-serif";
  ctx.textAlign = "center";

  ISO_FREQUENCIES.forEach((hz, idx) => {
    const x = ((Math.log(hz) - lnMin) / (lnMax - lnMin)) * w;
    ctx.strokeStyle = "rgba(255,255,255,0.05)";
    ctx.beginPath();
    ctx.moveTo(x, 6);
    ctx.lineTo(x, h - 16);
    ctx.stroke();
    ctx.fillText(ISO_SHORT_LABELS[idx], x, h - 4);
  });

  const c1 = "#FF3B00";
  const c2 = "#FF3B00";
  const grad = ctx.createLinearGradient(0, 0, w, 0);
  grad.addColorStop(0, c1);
  grad.addColorStop(1, c2);

  const midY = h * 0.47;
  const scaleY = h * 0.37;
  const coords = [];
  for (let i = 0; i < gainsArray.length; i++) {
    const x = (i / (gainsArray.length - 1)) * w;
    const g = Math.max(-14, Math.min(14, gainsArray[i]));
    const y = midY - (g / 14) * scaleY;
    coords.push({ x, y });
  }

  // Smooth quadratic spline fill + glowing stroke
  ctx.save();
  ctx.beginPath();
  coords.forEach((pt, idx) => {
    if (idx === 0) ctx.moveTo(pt.x, pt.y);
    else {
      const prev = coords[idx - 1];
      const mx = (prev.x + pt.x) * 0.5;
      const my = (prev.y + pt.y) * 0.5;
      ctx.quadraticCurveTo(prev.x, prev.y, mx, my);
    }
  });
  const last = coords[coords.length - 1];
  if (last) ctx.lineTo(last.x, last.y);

  ctx.shadowColor = c1;
  ctx.shadowBlur = 10;
  ctx.strokeStyle = grad;
  ctx.lineWidth = 2.6;
  ctx.stroke();

  ctx.shadowBlur = 0;
  ctx.lineTo(w, midY);
  ctx.lineTo(0, midY);
  ctx.closePath();
  const fillGrad = ctx.createLinearGradient(0, 0, 0, h);
  fillGrad.addColorStop(0, c1 + "36");
  fillGrad.addColorStop(0.5, c1 + "08");
  fillGrad.addColorStop(1, c2 + "28");
  ctx.fillStyle = fillGrad;
  ctx.fill();
  ctx.restore();

  // Draw 10-band nodes along curve
  (config.bands || []).forEach((b) => {
    const x = ((Math.log(b.frequencyHz) - lnMin) / (lnMax - lnMin)) * w;
    const nearestIdx = Math.min(
      gainsArray.length - 1,
      Math.max(0, Math.round(((Math.log(b.frequencyHz) - lnMin) / (lnMax - lnMin)) * (gainsArray.length - 1)))
    );
    const g = Math.max(-14, Math.min(14, gainsArray[nearestIdx]));
    const y = midY - (g / 14) * scaleY;
    ctx.beginPath();
    ctx.arc(x, y, 3.6, 0, Math.PI * 2);
    ctx.fillStyle = c1;
    ctx.fill();
    ctx.lineWidth = 1.4;
    ctx.strokeStyle = "#000000";
    ctx.stroke();
  });
}

function scheduleFrequencyCurveAnimation(immediate = false) {
  if (!config || windowHidden) return;
  const pts = computeFrequencyResponseCurve(config, 48000, CURVE_POINTS);
  for (let i = 0; i < CURVE_POINTS; i++) {
    startCurveGains[i] = currentCurveGains[i];
    targetCurveGains[i] = config.dspEnabled ? (pts[i]?.gainDb || 0) : 0;
  }

  if (immediate || animationsPaused) {
    for (let i = 0; i < CURVE_POINTS; i++) currentCurveGains[i] = targetCurveGains[i];
    drawSplineCanvas(curveCanvas, currentCurveGains);
    if (document.getElementById("onboardingModal").style.display !== "none" && onboardingStep === 1) {
      drawSplineCanvas(obCurveCanvas, currentCurveGains);
    }
    return;
  }

  curveAnimStartMs = performance.now();
  if (curveAnimRafId) cancelAnimationFrame(curveAnimRafId);

  const stepFrame = (now) => {
    const elapsed = Math.max(0, now - curveAnimStartMs);
    const rawT = Math.min(1, elapsed / CURVE_ANIM_DURATION_MS);
    const eased = 1 - Math.pow(1 - rawT, 3); // cubic ease-out
    for (let i = 0; i < CURVE_POINTS; i++) {
      currentCurveGains[i] = startCurveGains[i] + (targetCurveGains[i] - startCurveGains[i]) * eased;
    }
    drawSplineCanvas(curveCanvas, currentCurveGains);
    if (document.getElementById("onboardingModal").style.display !== "none" && onboardingStep === 1) {
      drawSplineCanvas(obCurveCanvas, currentCurveGains);
    }
    if (rawT < 1) {
      curveAnimRafId = requestAnimationFrame(stepFrame);
    } else {
      curveAnimRafId = null;
    }
  };
  curveAnimRafId = requestAnimationFrame(stepFrame);
}

function renderVisualizer() {
  if (!config || windowHidden) return;
  const theme = activeThemeMeta();
  const colors = resolvePaletteColors(
    config.visualizerPalette,
    config.backgroundTheme === "CUSTOM_GRADIENT" ? config.customAccent : theme.accentPrimary,
    theme.accentSecondary
  );
  const paused = animationsPaused || !config.visualizerEnabled || !latestFrame?.isPlaying;
  if (paused) {
    if (lastPausedRendered) return;
    lastPausedRendered = true;
  } else {
    lastPausedRendered = false;
  }
  const idleMsg = runtimeStatus.automationStatus?.idleSuspended
    ? tr("status_idle_suspended")
    : tr("status_idle");
  visualizer.render(latestFrame, config.visualizerStyle, colors, animationsPaused || !config.visualizerEnabled, idleMsg);
}

function renderSignatureGenrePills() {
  const wrap = document.getElementById("signatureGenrePills");
  if (!wrap) return;
  wrap.innerHTML = "";
  const shortcuts = state?.signatureGenres || SIGNATURE_GENRE_SHORTCUTS;
  for (const item of shortcuts) {
    const btn = document.createElement("button");
    btn.className = `chip-btn${config.activePresetId === item.id ? " active" : ""}`;
    btn.textContent = tr(item.labelKey) || item.fallback;
    btn.addEventListener("click", async () => {
      playPop();
      config = await window.equiliserApi.selectPreset(item.id);
      syncUi();
    });
    wrap.appendChild(btn);
  }
}

function renderAutoEqSection() {
  const tabsEl = document.getElementById("autoEqCategoryTabs");
  const sel = document.getElementById("autoEqProfileSelect");
  const grid = document.getElementById("autoEqCardsGrid");
  const badge = document.getElementById("activeAutoEqBadge");
  const query = document.getElementById("autoEqSearchInput")?.value || "";

  const curProfile = getAutoEqProfile(config.autoEqProfileId);
  badge.textContent = curProfile ? `${curProfile.brand} ${curProfile.model}` : tr("autoeq_none");

  const categories = state?.autoEqCategories || AUTOEQ_CATEGORIES;
  tabsEl.innerHTML = "";
  for (const cat of categories) {
    const count = searchAutoEqProfiles(query, cat).length;
    const btn = document.createElement("button");
    btn.className = `chip-btn${selectedAutoEqCategory === cat ? " active" : ""}`;
    btn.textContent = `${cat} (${count})`;
    btn.addEventListener("click", () => {
      playPop();
      selectedAutoEqCategory = cat;
      renderAutoEqSection();
    });
    tabsEl.appendChild(btn);
  }

  const matches = searchAutoEqProfiles(query, selectedAutoEqCategory);
  const countBadge = document.getElementById("autoEqCountBadge");
  if (countBadge) {
    countBadge.textContent = matches.length === AUTOEQ_HEADPHONE_PROFILES.length
      ? `${AUTOEQ_HEADPHONE_PROFILES.length} Profiles`
      : `${matches.length} / ${AUTOEQ_HEADPHONE_PROFILES.length} Matches`;
  }

  sel.innerHTML = "";
  const noneOpt = document.createElement("option");
  noneOpt.value = "";
  noneOpt.textContent = tr("autoeq_none");
  if (!config.autoEqProfileId) noneOpt.selected = true;
  sel.appendChild(noneOpt);

  const selectMatches = matches.slice(0, 250);
  for (const p of selectMatches) {
    const opt = document.createElement("option");
    opt.value = p.id;
    opt.textContent = `${p.brand} ${p.model} (${p.category})`;
    if (p.id === config.autoEqProfileId) opt.selected = true;
    sel.appendChild(opt);
  }
  if (curProfile && !selectMatches.some((m) => m.id === curProfile.id)) {
    const opt = document.createElement("option");
    opt.value = curProfile.id;
    opt.textContent = `${curProfile.brand} ${curProfile.model} (${curProfile.category})`;
    opt.selected = true;
    sel.appendChild(opt);
  }

  grid.innerHTML = "";
  const visibleCards = matches.slice(0, 80);
  for (const p of visibleCards) {
    const card = document.createElement("button");
    card.className = `autoeq-card-item${p.id === config.autoEqProfileId ? " active" : ""}`;
    const title = document.createElement("div");
    title.style.cssText = "font-size:11.5px; font-weight:700;";
    title.textContent = `${p.brand} ${p.model}`;
    const meta = document.createElement("div");
    meta.className = "muted";
    meta.textContent = `${p.category} • Preamp ${p.preampDb.toFixed(1)} dB`;
    card.append(title, meta);
    card.addEventListener("click", async () => {
      playPop();
      const nextId = config.autoEqProfileId === p.id ? null : p.id;
      config = await window.equiliserApi.updateConfig({ autoEqProfileId: nextId });
      syncUi();
    });
    grid.appendChild(card);
  }

  renderLinkedEndpoints();
}

function renderLinkedEndpoints() {
  const container = document.getElementById("linkedEndpointsList");
  if (!container) return;
  container.innerHTML = "";
  const bindings = Object.values(config?.bluetoothBindings || {});
  if (bindings.length === 0) {
    const empty = document.createElement("div");
    empty.className = "muted";
    empty.textContent = tr("linked_endpoints_empty");
    container.appendChild(empty);
    return;
  }

  const allP = [...BUILT_IN_PRESETS, ...(config.customPresets || [])];
  for (const b of bindings) {
    const row = document.createElement("div");
    row.className = "list-row";
    const info = document.createElement("div");
    const pObj = allP.find((x) => x.id === b.presetId);
    const aqObj = getAutoEqProfile(b.autoEqProfileId);
    const title = document.createElement("strong");
    title.textContent = `${b.deviceName} (${b.endpointType || "BLUETOOTH"})`;
    const sub = document.createElement("div");
    sub.className = "muted";
    sub.textContent = `Preset: ${pObj ? pObj.name : b.presetId}${aqObj ? ` • AutoEQ: ${aqObj.brand} ${aqObj.model}` : ""}`;
    info.append(title, sub);

    const actions = document.createElement("div");
    actions.className = "row-wrap";
    const applyBtn = document.createElement("button");
    applyBtn.className = "btn sm";
    applyBtn.textContent = tr("btn_apply");
    applyBtn.addEventListener("click", async () => {
      playPop();
      await window.equiliserApi.selectPreset(b.presetId);
      config = await window.equiliserApi.updateConfig({ autoEqProfileId: b.autoEqProfileId || null });
      syncUi();
    });
    const unlinkBtn = document.createElement("button");
    unlinkBtn.className = "btn sm danger";
    unlinkBtn.textContent = tr("btn_unlink");
    unlinkBtn.addEventListener("click", async () => {
      playPop();
      config = await window.equiliserApi.unbindEndpointPreset(b.deviceKey);
      syncUi();
    });
    actions.append(applyBtn, unlinkBtn);
    row.append(info, actions);
    container.appendChild(row);
  }
}

function buildPresetSelectOptions(selectEl, selectedPresetId = "") {
  selectEl.innerHTML = "";
  const defOpt = document.createElement("option");
  defOpt.value = "";
  defOpt.textContent = tr("app_default_eq");
  if (!selectedPresetId) defOpt.selected = true;
  selectEl.appendChild(defOpt);

  const allP = [...BUILT_IN_PRESETS, ...(config?.customPresets || [])];
  for (const p of allP) {
    const opt = document.createElement("option");
    opt.value = p.id;
    opt.textContent = p.name;
    if (p.id === selectedPresetId) opt.selected = true;
    selectEl.appendChild(opt);
  }
}

async function refreshAppSessions() {
  liveSessions = await window.equiliserApi.listAppSessions();
  renderPerAppSection();
}

function renderPerAppSection() {
  const container = document.getElementById("appSessionsList");
  const knownList = document.getElementById("knownAppBindingsList");
  const customPresetSel = document.getElementById("customExePresetSelect");
  if (!container || !knownList) return;

  buildPresetSelectOptions(customPresetSel, "harman_over_ear_2018");

  container.innerHTML = "";
  if (!Array.isArray(liveSessions) || liveSessions.length === 0) {
    const empty = document.createElement("div");
    empty.className = "muted";
    empty.textContent = tr("sessions_empty");
    container.appendChild(empty);
  } else {
    for (const s of liveSessions) {
      const row = document.createElement("div");
      row.className = "list-row";
      const exeKey = normalizeExeKey(s.exeName || s.name || "");

      const nameWrap = document.createElement("div");
      nameWrap.style.cssText = "min-width:130px;";
      const title = document.createElement("strong");
      title.textContent = s.name || `PID ${s.pid}`;
      const sub = document.createElement("div");
      sub.className = "muted";
      sub.textContent = `${s.exeName || exeKey}${s.active ? " • Active" : ""}`;
      nameWrap.append(title, sub);

      const muteBtn = document.createElement("button");
      muteBtn.className = "btn sm";
      let isMuted = Boolean(s.muted);
      let volVal = Math.round((Number(s.volume ?? 1) || 0) * 100);
      muteBtn.textContent = isMuted ? "Muted" : "Mute";

      const volSlider = document.createElement("input");
      volSlider.type = "range";
      volSlider.min = "0";
      volSlider.max = "100";
      volSlider.step = "1";
      volSlider.value = String(volVal);
      volSlider.style.flex = "1";

      const pct = document.createElement("span");
      pct.className = "muted";
      pct.style.cssText = "width:36px; text-align:right;";
      pct.textContent = `${volVal}%`;

      const eqSelect = document.createElement("select");
      eqSelect.style.maxWidth = "175px";
      const currentBound = config?.perAppEqProfiles?.[exeKey] || "";
      buildPresetSelectOptions(eqSelect, currentBound);
      eqSelect.addEventListener("change", async (e) => {
        playPop();
        config = await window.equiliserApi.setPerAppEqProfile(exeKey, e.target.value || null);
        syncUi();
      });

      muteBtn.addEventListener("click", async () => {
        isMuted = !isMuted;
        muteBtn.textContent = isMuted ? "Muted" : "Mute";
        await window.equiliserApi.setAppSessionVolume(s.pid, volVal / 100, isMuted);
      });
      volSlider.addEventListener("input", async (e) => {
        volVal = Number(e.target.value);
        pct.textContent = `${volVal}%`;
        await window.equiliserApi.setAppSessionVolume(s.pid, volVal / 100, isMuted);
      });

      row.append(nameWrap, muteBtn, volSlider, pct, eqSelect);
      container.appendChild(row);
    }
  }

  // Known Windows executables + any custom user-bound executables
  knownList.innerHTML = "";
  const catalog = [...(state?.knownWindowsApps || KNOWN_WINDOWS_APPS)];
  const knownExeKeys = new Set(catalog.map((a) => normalizeExeKey(a.exe)));
  for (const userExe of Object.keys(config?.perAppEqProfiles || {})) {
    if (!knownExeKeys.has(userExe)) {
      catalog.push({ exe: userExe, displayName: userExe, suggestedPresetId: config.perAppEqProfiles[userExe], isVoip: false });
    }
  }

  for (const appItem of catalog) {
    const exeKey = normalizeExeKey(appItem.exe);
    const bound = config?.perAppEqProfiles?.[exeKey] || "";
    const row = document.createElement("div");
    row.className = "list-row";

    const left = document.createElement("div");
    const title = document.createElement("strong");
    title.textContent = `${appItem.displayName} (${appItem.exe})`;
    if (appItem.isVoip) {
      const voipBadge = document.createElement("span");
      voipBadge.className = "badge warn";
      voipBadge.style.marginLeft = "6px";
      voipBadge.textContent = "VoIP";
      title.appendChild(voipBadge);
    }
    left.appendChild(title);

    const right = document.createElement("div");
    right.className = "row-wrap";
    const sel = document.createElement("select");
    sel.style.minWidth = "195px";
    buildPresetSelectOptions(sel, bound);
    sel.addEventListener("change", async (e) => {
      playPop();
      config = await window.equiliserApi.setPerAppEqProfile(exeKey, e.target.value || null);
      syncUi();
    });

    const quickSuggestBtn = document.createElement("button");
    quickSuggestBtn.className = "btn sm";
    quickSuggestBtn.textContent = bound ? tr("btn_clear") : "Auto-Bind";
    quickSuggestBtn.addEventListener("click", async () => {
      playPop();
      const targetPreset = bound ? null : appItem.suggestedPresetId;
      config = await window.equiliserApi.setPerAppEqProfile(exeKey, targetPreset);
      syncUi();
    });

    right.append(sel, quickSuggestBtn);
    row.append(left, right);
    knownList.appendChild(row);
  }
}

function renderEqGrid() {
  const grid = document.getElementById("eqGrid");
  grid.innerHTML = "";
  (config.bands || []).forEach((band, idx) => {
    const col = document.createElement("div");
    col.className = "band-col";

    const val = document.createElement("span");
    val.className = "band-val";
    val.textContent = `${band.gainDb >= 0 ? "+" : ""}${band.gainDb.toFixed(1)}`;

    const slider = document.createElement("input");
    slider.type = "range";
    slider.className = "band-slider";
    slider.min = "-12";
    slider.max = "12";
    slider.step = "0.5";
    slider.value = String(band.gainDb);
    slider.addEventListener("input", async (e) => {
      const nextGain = Number(e.target.value);
      val.textContent = `${nextGain >= 0 ? "+" : ""}${nextGain.toFixed(1)}`;
      const nextBands = config.bands.map((b, i) => (i === idx ? { ...b, gainDb: nextGain } : b));
      config = await window.equiliserApi.updateConfig({ bands: nextBands, autoGenrePresetMode: false });
      syncUi({ immediateCurve: true });
    });

    const qInput = document.createElement("input");
    qInput.type = "number";
    qInput.className = "q-input";
    qInput.min = "0.5";
    qInput.max = "4.0";
    qInput.step = "0.05";
    qInput.value = Number(band.qFactor).toFixed(2);
    qInput.title = "Q-Factor";
    qInput.addEventListener("change", async (e) => {
      const nextQ = Number(e.target.value);
      const nextBands = config.bands.map((b, i) => (i === idx ? { ...b, qFactor: nextQ } : b));
      config = await window.equiliserApi.updateConfig({ bands: nextBands, autoGenrePresetMode: false });
      syncUi();
    });

    const freq = document.createElement("span");
    freq.className = "band-freq";
    freq.textContent = ISO_SHORT_LABELS[idx];

    col.append(val, slider, qInput, freq);
    grid.appendChild(col);
  });
}

function openCustomPresetModal(presetToEdit = null) {
  const modal = document.getElementById("customPresetModal");
  const titleEl = document.getElementById("customPresetModalTitle");
  const nameIn = document.getElementById("customPresetNameInput");
  const subIn = document.getElementById("customPresetSubInput");
  const delBtn = document.getElementById("customModalDeleteBtn");
  const saveBtn = document.getElementById("customModalSaveBtn");

  if (presetToEdit) {
    editingCustomPresetId = presetToEdit.id;
    titleEl.textContent = tr("custom_modal_edit_title");
    nameIn.value = presetToEdit.name || "";
    subIn.value = presetToEdit.subtitle || "";
    delBtn.style.display = "inline-block";
    saveBtn.textContent = tr("btn_update_preset");
  } else {
    editingCustomPresetId = null;
    titleEl.textContent = tr("custom_modal_create_title");
    nameIn.value = "";
    subIn.value = "";
    delBtn.style.display = "none";
    saveBtn.textContent = tr("btn_save");
  }
  modal.style.display = "flex";
  nameIn.focus();
}

function renderPresets() {
  const list = document.getElementById("presetList");
  const q = (document.getElementById("presetSearchInput")?.value || "").trim().toLowerCase();
  list.innerHTML = "";
  const all = [...BUILT_IN_PRESETS, ...(config.customPresets || [])].filter((p) => {
    if (!q) return true;
    return `${p.name} ${p.category} ${p.subtitle || ""}`.toLowerCase().includes(q);
  });

  for (const preset of all) {
    const row = document.createElement("div");
    row.className = "preset-item-row";

    const btn = document.createElement("button");
    btn.className = `preset-item${preset.id === config.activePresetId ? " active" : ""}`;
    const pName = document.createElement("div");
    pName.className = "p-name";
    pName.textContent = preset.name;
    const pCat = document.createElement("div");
    pCat.className = "p-cat";
    pCat.textContent = preset.category || "Custom";
    btn.append(pName, pCat);
    btn.addEventListener("click", async () => {
      playPop();
      config = await window.equiliserApi.selectPreset(preset.id);
      syncUi();
    });
    row.appendChild(btn);

    if (!preset.isBuiltIn) {
      const actions = document.createElement("div");
      actions.className = "preset-actions";

      const editBtn = document.createElement("button");
      editBtn.className = "btn sm";
      editBtn.textContent = "✎";
      editBtn.title = "Edit Custom Preset";
      editBtn.addEventListener("click", () => {
        playPop();
        openCustomPresetModal(preset);
      });

      const delBtn = document.createElement("button");
      delBtn.className = "btn sm danger";
      delBtn.textContent = "✕";
      delBtn.title = "Delete Custom Preset";
      delBtn.addEventListener("click", async () => {
        playPop();
        config = await window.equiliserApi.deleteCustomPreset(preset.id);
        syncUi();
      });

      actions.append(editBtn, delBtn);
      row.appendChild(actions);
    }

    list.appendChild(row);
  }
}

function renderCommunityHub() {
  const grid = document.getElementById("communityGrid");
  if (!grid) return;
  const q = (document.getElementById("communitySearchInput")?.value || "").trim().toLowerCase();
  grid.innerHTML = "";

  const items = (communityFeed?.presets || []).filter((item) => {
    if (!q) return true;
    const hay = `${item.name} ${item.author} ${item.description} ${(item.tags || []).join(" ")}`.toLowerCase();
    return hay.includes(q);
  });

  for (const item of items) {
    const card = document.createElement("div");
    card.className = "comm-card";

    const top = document.createElement("div");
    const header = document.createElement("div");
    header.style.cssText = "display:flex; justify-content:space-between; align-items:flex-start; gap:6px; margin-bottom:4px;";
    const title = document.createElement("strong");
    title.style.fontSize = "12px";
    title.textContent = item.name;
    const author = document.createElement("span");
    author.className = "muted";
    author.textContent = item.author;
    header.append(title, author);

    const desc = document.createElement("p");
    desc.className = "muted";
    desc.style.lineHeight = "1.4";
    desc.textContent = item.description;

    const tagsRow = document.createElement("div");
    tagsRow.className = "row-wrap";
    tagsRow.style.marginTop = "6px";
    for (const tg of item.tags || []) {
      const b = document.createElement("span");
      b.className = "badge";
      b.textContent = tg;
      tagsRow.appendChild(b);
    }
    top.append(header, desc, tagsRow);

    const actions = document.createElement("div");
    actions.className = "row-wrap";
    actions.style.justifyContent = "space-between";

    const upBtn = document.createElement("button");
    upBtn.className = `btn sm${item.isUpvotedByUser ? " primary" : ""}`;
    upBtn.textContent = `▲ ${item.upvotes}`;
    upBtn.addEventListener("click", async () => {
      playPop();
      const res = await window.equiliserApi.communityAction("upvote", { presetId: item.id });
      if (res?.feed) communityFeed = res.feed;
      renderCommunityHub();
    });

    const rightBtns = document.createElement("div");
    rightBtns.className = "row-wrap";
    const applyBtn = document.createElement("button");
    applyBtn.className = "btn sm";
    applyBtn.textContent = tr("btn_apply");
    applyBtn.addEventListener("click", async () => {
      playPop();
      const res = await window.equiliserApi.communityAction("apply_live", { presetId: item.id });
      if (res?.config) config = res.config;
      syncUi();
    });

    const saveBtn = document.createElement("button");
    saveBtn.className = "btn sm primary";
    saveBtn.textContent = `${tr("btn_save_custom")} (${item.downloads})`;
    saveBtn.addEventListener("click", async () => {
      playPop();
      const res = await window.equiliserApi.communityAction("save_custom", { presetId: item.id });
      if (res?.feed) communityFeed = res.feed;
      if (res?.config) config = res.config;
      syncUi();
      showToast(`Saved "${item.name}" to Custom Presets`);
    });

    rightBtns.append(applyBtn, saveBtn);
    actions.append(upBtn, rightBtns);
    card.append(top, actions);
    grid.appendChild(card);
  }
}

function formatDurationMmSs(ms) {
  const totalSec = Math.max(0, Math.ceil(ms / 1000));
  const mins = Math.floor(totalSec / 60);
  const secs = totalSec % 60;
  return `${String(mins).padStart(2, "0")}:${String(secs).padStart(2, "0")}`;
}

function syncRuntimeStatusDom() {
  const sleep = runtimeStatus.sleepState || { active: false };
  const auto = runtimeStatus.automationStatus || {};
  const prompts = runtimeStatus.engagementPrompts || {};

  const sleepLabel = document.getElementById("sleepCountdownLabel");
  const sleepPill = document.getElementById("sleepStatusPill");
  const extBtn = document.getElementById("sleepExtendBtn");
  const cancelBtn = document.getElementById("sleepCancelBtn");

  if (sleep.active) {
    const txt = sleep.isFadingOut
      ? `${tr("sleep_fading")} (${formatDurationMmSs(sleep.remainingMs)})`
      : formatDurationMmSs(sleep.remainingMs);
    sleepLabel.textContent = txt;
    sleepPill.style.display = "inline-block";
    sleepPill.textContent = `Sleep ${formatDurationMmSs(sleep.remainingMs)}`;
    extBtn.style.display = "inline-block";
    cancelBtn.style.display = "inline-block";
  } else {
    sleepLabel.textContent = tr("sleep_off");
    sleepPill.style.display = "none";
    extBtn.style.display = "none";
    cancelBtn.style.display = "none";
  }

  const callPill = document.getElementById("callStatusPill");
  callPill.style.display = auto.callClarityActive ? "inline-block" : "none";
  callPill.textContent = tr("status_call_clarity");

  const appPill = document.getElementById("perAppStatusPill");
  if (auto.activePerAppExe) {
    appPill.style.display = "inline-block";
    appPill.textContent = `${tr("status_per_app")}: ${auto.activePerAppExe}`;
  } else {
    appPill.style.display = "none";
  }

  const epBadge = document.getElementById("endpointTypeBadge");
  if (epBadge) {
    const curDev = liveDevices.find((d) => d.id === config?.selectedDeviceId) || liveDevices[0];
    epBadge.textContent = auto.activeEndpointType || classifyEndpointType(curDev);
  }

  const ratingBanner = document.getElementById("ratingBanner");
  if (ratingBanner) {
    ratingBanner.style.display = prompts.shouldShowRatingPrompt ? "flex" : "none";
  }

  const aiRt = runtimeStatus.aiRuntimeStatus || {};
  const aiBadge = document.getElementById("aiBackendBadge");
  if (aiBadge && aiRt.backendLabel) aiBadge.textContent = aiRt.backendLabel;

  const ear = runtimeStatus.earHealthStatus || {};
  const splEl = document.getElementById("p6EarSplBadge");
  const doseEl = document.getElementById("p6EarDoseBadge");
  if (splEl) splEl.textContent = `${Number(ear.estimatedSplDbA ?? 35).toFixed(1)} dB(A)`;
  if (doseEl) {
    const dose = Number(ear.dailyDosePercent ?? 0);
    doseEl.textContent = `Dose ${dose.toFixed(1)}%`;
    doseEl.classList.toggle("warn", dose >= 80);
  }

  const lan = runtimeStatus.lanServerStatus || {};
  const lanBtn = document.getElementById("p6LanToggleBtn");
  const lanText = document.getElementById("p6LanStatusText");
  if (lanBtn) lanBtn.textContent = lan.running ? "Stop LAN Studio Server" : "Start LAN Studio Server";
  if (lanText) {
    lanText.textContent = lan.running
      ? `LAN Studio Server LIVE • Port ${lan.port} • Pairing PIN: ${lan.pin}`
      : "LAN Studio Server: Stopped";
  }
}

function populateSelect(id, items, labelKey = "title") {
  const el = document.getElementById(id);
  if (!el) return;
  el.innerHTML = "";
  for (const item of items) {
    const opt = document.createElement("option");
    opt.value = item.id;
    opt.textContent = item[labelKey] || item.shortLabel || item.name || item.id;
    el.appendChild(opt);
  }
}

function updateRotaryKnobValue(id, value, min, max, unit) {
  const dial = document.getElementById(id);
  if (!dial) return;
  const clamped = Math.max(min, Math.min(max, Number(value) || 0));
  const ratio = (clamped - min) / (max - min);
  const display = unit === "dB"
    ? `${clamped >= 0 ? "+" : ""}${clamped.toFixed(1)} dB`
    : `${Math.round(clamped)}%`;
  dial.style.setProperty("--knob-progress", `${ratio * 270}deg`);
  dial.style.setProperty("--knob-needle", `${-135 + ratio * 270}deg`);
  dial.setAttribute("aria-valuenow", String(clamped));
  dial.setAttribute("aria-valuetext", display);
  document.getElementById(`${id}Value`).textContent = display;
}

function bindRotaryKnob(id, field, min, max, step, unit) {
  const dial = document.getElementById(id);
  if (!dial) return;

  let pendingValue = null;
  let saveFrame = 0;
  const updateVisual = (value) => {
    const clamped = Math.max(min, Math.min(max, value));
    updateRotaryKnobValue(id, clamped, min, max, unit);
    return clamped;
  };
  const queueSave = (value) => {
    pendingValue = updateVisual(value);
    if (saveFrame) return;
    saveFrame = requestAnimationFrame(async () => {
      saveFrame = 0;
      const nextValue = pendingValue;
      pendingValue = null;
      config = await window.equiliserApi.updateConfig({ [field]: nextValue });
      syncUi({ immediateCurve: true });
      if (pendingValue !== null) queueSave(pendingValue);
    });
  };
  const fromPointer = (event) => {
    const rect = dial.getBoundingClientRect();
    const angle = Math.atan2(
      event.clientY - rect.top - rect.height / 2,
      event.clientX - rect.left - rect.width / 2
    ) * (180 / Math.PI);
    const ratio = Math.max(0, Math.min(1, ((angle - 135 + 360) % 360) / 270));
    const stepped = min + Math.round(((max - min) * ratio) / step) * step;
    queueSave(stepped);
  };

  dial.addEventListener("pointerdown", (event) => {
    event.preventDefault();
    dial.setPointerCapture(event.pointerId);
    fromPointer(event);
  });
  dial.addEventListener("pointermove", (event) => {
    if (dial.hasPointerCapture(event.pointerId)) fromPointer(event);
  });
  dial.addEventListener("keydown", (event) => {
    const current = Number(config?.[field]) || 0;
    let next = current;
    if (event.key === "ArrowUp" || event.key === "ArrowRight") next += step;
    else if (event.key === "ArrowDown" || event.key === "ArrowLeft") next -= step;
    else if (event.key === "Home") next = min;
    else if (event.key === "End") next = max;
    else return;
    event.preventDefault();
    queueSave(next);
  });
  updateVisual(Number(config?.[field]) || 0);
}

function syncUi({ immediateCurve = false } = {}) {
  if (!config) return;
  applyThemeToDom();
  applyLocalizationToDom();
  applyWorkspaceTabToDom();
  preview.applyConfig(config);

  const masterBtn = document.getElementById("masterToggleBtn");
  masterBtn.textContent = config.dspEnabled ? tr("dsp_on") : tr("dsp_bypassed");
  masterBtn.classList.toggle("primary", config.dspEnabled);
  document.getElementById("dspActiveBadge").dataset.active = String(Boolean(config.dspEnabled));
  document.getElementById("dspActiveBadge").textContent = config.dspEnabled ? "• DSP ACTIVE" : "• DSP BYPASSED";

  document.getElementById("previewBtn").textContent = preview.isPreviewing ? tr("btn_preview_stop") : tr("btn_preview_start");
  document.getElementById("obPreviewBtn").textContent = preview.isPreviewing ? tr("btn_preview_stop") : tr("btn_preview_start");

  // Quick Dashboard Sliders
  const bassPct = Math.round(config.bassBoostPercent || 0);
  const shelfDb = ((bassPct / 100) * 7.5).toFixed(1);
  document.getElementById("quickBassSlider").value = String(bassPct);
  document.getElementById("quickBassVal").textContent = `${bassPct}%`;
  document.getElementById("quickBassDbText").textContent = `+${shelfDb} dB @ 85 Hz Low-Shelf`;

  const effPre = computeEffectivePreampDb(config);
  document.getElementById("quickPreampSlider").value = String(config.preampDb);
  document.getElementById("quickPreampVal").textContent = `${config.preampDb >= 0 ? "+" : ""}${config.preampDb.toFixed(1)} dB`;
  document.getElementById("headroomBadge").textContent = `${tr("headroom_safe")} (${effPre >= 0 ? "+" : ""}${effPre.toFixed(1)} dB)`;

  document.getElementById("stageModeSelect").value = config.stageMode;
  document.getElementById("preampSlider").value = String(config.preampDb);
  document.getElementById("preampVal").textContent = `${config.preampDb.toFixed(1)} dB`;
  document.getElementById("autoPreampToggle").checked = Boolean(config.autoPreamp);
  document.getElementById("bassBoostSlider").value = String(config.bassBoostPercent);
  document.getElementById("bassBoostVal").textContent = `${bassPct}%`;
  updateRotaryKnobValue("bassKnob", config.bassBoostPercent, 0, 100, "%");
  updateRotaryKnobValue("preampKnob", config.preampDb, -15, 15, "dB");
  updateRotaryKnobValue("spatialKnob", config.virtualizerPercent, 0, 100, "%");

  // Karaoke & Safe Volume Booster
  document.getElementById("karaokeToggle").checked = Boolean(config.karaokeEnabled);
  document.getElementById("karaokeDepthSlider").value = String(config.karaokeVocalCutPercent ?? 75);
  document.getElementById("karaokeDepthVal").textContent = `${Math.round(config.karaokeVocalCutPercent ?? 75)}%`;

  const boostPct = Math.round(config.volumeBoostPercent ?? 100);
  document.getElementById("volumeBoostSlider").value = String(boostPct);
  document.getElementById("volumeBoostVal").textContent = `${boostPct}%`;

  document.getElementById("subPunchSlider").value = String(config.subBassPunchPercent || 0);
  document.getElementById("subPunchVal").textContent = `${Math.round(config.subBassPunchPercent || 0)}%`;
  document.getElementById("fidelitySlider").value = String(config.fidelityEnhancerPercent || 0);
  document.getElementById("fidelityVal").textContent = `${Math.round(config.fidelityEnhancerPercent || 0)}%`;
  document.getElementById("virtualizerSlider").value = String(config.virtualizerPercent);
  document.getElementById("virtualizerVal").textContent = `${Math.round(config.virtualizerPercent)}%`;

  document.getElementById("binaural3dToggle").checked = Boolean(config.binaural3dEnabled);
  document.getElementById("binauralControlsWrap").style.display = config.binaural3dEnabled ? "flex" : "none";
  document.getElementById("binauralIntSlider").value = String(config.binauralSurroundIntensityPercent ?? 60);
  document.getElementById("binauralIntVal").textContent = `${Math.round(config.binauralSurroundIntensityPercent ?? 60)}%`;
  document.getElementById("binauralRoomSlider").value = String(config.binauralRoomSizePercent ?? 40);
  document.getElementById("binauralRoomVal").textContent = `${Math.round(config.binauralRoomSizePercent ?? 40)}%`;

  document.getElementById("orbit3dToggle").checked = Boolean(config.orbit3dEnabled);
  document.getElementById("orbitControlsWrap").style.display = config.orbit3dEnabled ? "flex" : "none";
  document.getElementById("orbitSpeedSlider").value = String(config.orbit3dSpeedHz ?? 0.14);
  document.getElementById("orbitSpeedVal").textContent = `${Number(config.orbit3dSpeedHz ?? 0.14).toFixed(2)} Hz`;
  document.getElementById("orbitDepthSlider").value = String(config.orbit3dDepthPercent ?? 80);
  document.getElementById("orbitDepthVal").textContent = `${Math.round(config.orbit3dDepthPercent ?? 80)}%`;

  const bal = Number(config.stereoBalance || 0);
  document.getElementById("balanceSlider").value = String(bal);
  document.getElementById("balanceVal").textContent = Math.abs(bal) < 2 ? tr("balance_center") : (bal < 0 ? `L ${Math.round(-bal)}%` : `R ${Math.round(bal)}%`);

  document.getElementById("nightModeToggle").checked = Boolean(config.nightModeEnabled);
  const limiterLocked = boostPct > 100;
  const limEl = document.getElementById("limiterToggle");
  limEl.checked = limiterLocked ? true : Boolean(config.limiterEnabled);
  limEl.disabled = limiterLocked;

  document.getElementById("themeSelect").value = config.backgroundTheme;
  document.getElementById("customBgStart").value = config.customBgStart;
  document.getElementById("customBgEnd").value = config.customBgEnd;
  document.getElementById("customAccent").value = config.customAccent;

  document.getElementById("vizStyleSelect").value = config.visualizerStyle;
  document.getElementById("vizPaletteSelect").value = config.visualizerPalette;
  document.getElementById("vizEnabledToggle").checked = Boolean(config.visualizerEnabled);

  document.getElementById("edgeEnabledToggle").checked = Boolean(config.edgeGlow?.enabled);
  document.getElementById("edgeMultiMonToggle").checked = Boolean(config.edgeGlow?.multiMonitor);
  document.getElementById("edgeTriggerSelect").value = config.edgeGlow?.triggerMode || "FULL_SPECTRUM";
  document.getElementById("edgeColorSelect").value = config.edgeGlow?.colorTheme || "ADAPTIVE_THEME";
  document.getElementById("edgeThickSlider").value = String(config.edgeGlow?.thicknessDp || 4);
  document.getElementById("edgeThickVal").textContent = `${config.edgeGlow?.thicknessDp || 4} px`;
  document.getElementById("edgeSensSlider").value = String(config.edgeGlow?.beatSensitivity || 1.25);
  document.getElementById("edgeSensVal").textContent = `${Number(config.edgeGlow?.beatSensitivity || 1.25).toFixed(2)}x`;

  document.getElementById("startupToggle").checked = Boolean(config.launchAtStartup);
  document.getElementById("trayToggle").checked = true;
  document.getElementById("trayToggle").disabled = true;
  document.getElementById("idleSuspendToggle").checked = Boolean(config.idleAutoSuspendEnabled);
  document.getElementById("idlePauseToggle").checked = Boolean(config.pauseWhenIdle);
  document.getElementById("hotkeysToggle").checked = Boolean(config.globalHotkeys?.enabled);
  document.getElementById("apoToggle").checked = Boolean(config.apoIntegration);
  document.getElementById("popSoundToggle").checked = Boolean(config.uiSoundsEnabled);
  document.getElementById("autoGenreToggle").checked = Boolean(config.autoGenrePresetMode);
  document.getElementById("btAutoPresetToggle").checked = Boolean(config.bluetoothAutoPresetEnabled);
  document.getElementById("callClarityModeSelect").value = config.callClarityMode || "AUTO_VOIP";
  const deviceSelect = document.getElementById("deviceSelect");
  if (deviceSelect && config.selectedDeviceId) deviceSelect.value = config.selectedDeviceId;

  // Onboarding step 3 toggles mirror
  document.getElementById("obTrayToggle").checked = true;
  document.getElementById("obTrayToggle").disabled = true;
  document.getElementById("obIdleSuspendToggle").checked = Boolean(config.idleAutoSuspendEnabled);
  document.getElementById("obBtAutoToggle").checked = Boolean(config.bluetoothAutoPresetEnabled);
  document.getElementById("obStartupToggle").checked = Boolean(config.launchAtStartup);

  document.querySelectorAll(".ob-audition-btn").forEach((b) => {
    b.classList.toggle("active", b.getAttribute("data-ob-preset") === config.activePresetId);
  });

  const autoStatusEl = document.getElementById("autoGenreStatus");
  if (config.autoGenrePresetMode) {
    const activeP = [...BUILT_IN_PRESETS, ...(config.customPresets || [])].find((p) => p.id === config.activePresetId);
    autoStatusEl.style.display = "block";
    autoStatusEl.textContent = `Auto (3.0s stability): ${activeP ? activeP.name : config.activePresetId}`;
  } else {
    autoStatusEl.style.display = "none";
  }

  renderSignatureGenrePills();
  renderAutoEqSection();
  renderPerAppSection();
  renderPresets();
  const selectedDevice = liveDevices.find((device) => device.id === config.selectedDeviceId);
  document.querySelectorAll("[data-output-preset]").forEach((button) => {
    button.classList.toggle("active", button.getAttribute("data-output-preset") === config.activePresetId);
  });
  document.querySelector('[data-output-action="autoeq"]')?.classList.toggle("active", Boolean(config.autoEqProfileId));
  document.querySelector('[data-output-action="bluetooth"]')?.classList.toggle(
    "active",
    classifyEndpointType(selectedDevice || {}) === "BLUETOOTH"
  );
  renderEqGrid();
  renderCommunityHub();
  syncStudioFxAndPart6Ui();
  syncRuntimeStatusDom();
  part5Controller.sync();
  ambientAudio.sync(config.ambientMixer, config.dspEnabled);
  lastPausedRendered = false;
  scheduleFrequencyCurveAnimation(immediateCurve);
  renderVisualizer();
}

function syncStudioFxAndPart6Ui() {
  if (!config) return;
  const fx = config.studioSpatialFx || {};
  const setChecked = (id, val) => { const el = document.getElementById(id); if (el) el.checked = Boolean(val); };
  const setVal = (id, val) => { const el = document.getElementById(id); if (el) el.value = String(val); };
  const setText = (id, val) => { const el = document.getElementById(id); if (el) el.textContent = val; };

  setChecked("fxUseCoreDspToggle", fx.useCoreDspV2 !== false);
  setChecked("fxDynEqToggle", fx.dynamicEqEnabled);
  setVal("fxDynEqThreshSlider", fx.dynamicEqThresholdDb ?? -18);
  setText("fxDynEqThreshVal", `${Number(fx.dynamicEqThresholdDb ?? -18).toFixed(1)} dB`);
  setChecked("fxSuppToggle", fx.suppressor24BandEnabled);
  setVal("fxSuppDepthSlider", fx.suppressor24BandDepthPercent ?? 35);
  setText("fxSuppDepthVal", `${Math.round(fx.suppressor24BandDepthPercent ?? 35)}%`);
  setChecked("fxMsToggle", fx.midSideEqEnabled);
  setVal("fxMidGainSlider", fx.midGainDb ?? 0);
  setText("fxMidGainVal", `${Number(fx.midGainDb ?? 0) >= 0 ? "+" : ""}${Number(fx.midGainDb ?? 0).toFixed(1)} dB`);
  setVal("fxSideGainSlider", fx.sideGainDb ?? 0);
  setText("fxSideGainVal", `${Number(fx.sideGainDb ?? 0) >= 0 ? "+" : ""}${Number(fx.sideGainDb ?? 0).toFixed(1)} dB`);
  setChecked("fxExciterToggle", fx.analogExciterEnabled);
  setVal("fxExciterDriveSlider", fx.analogExciterDrivePercent ?? 28);
  setText("fxExciterDriveVal", `${Math.round(fx.analogExciterDrivePercent ?? 28)}%`);
  setChecked("fxFirToggle", fx.firConvolverEnabled);
  setVal("fxFirIrSelect", fx.firConvolverIrName || "Studio Mastering Room");
  setVal("fxPhaseModeSelect", fx.phaseMode || "MINIMUM_PHASE");
  setVal("fxFirWetSlider", fx.firConvolverWetPercent ?? 30);
  setText("fxFirWetVal", `${Math.round(fx.firConvolverWetPercent ?? 30)}%`);
  setText("studioFxStatusBadge", fx.useCoreDspV2 !== false ? "CoreDSP v2" : "Legacy WASAPI");

  const aiMode = config.aiControlMode || "MANUAL_CUSTOM";
  document.querySelectorAll(".ai-mode-btn").forEach((b) => {
    b.classList.toggle("active", b.getAttribute("data-ai-mode") === aiMode);
  });
  const tags = runtimeStatus.aiRuntimeStatus?.lastPromptTags || [];
  setText(
    "aiPromptTagsText",
    tags.length
      ? `Mode: ${aiMode} • Prompt Tags: ${tags.join(", ")}`
      : `Mode: ${aiMode} (Isolated from manual .eqpro curves)`
  );

  const gm = config.gamingFpsMode || {};
  setChecked("p6GamingToggle", gm.enabled);
  setVal("p6GamingProfileSelect", gm.profile || "BGMI");
  setChecked("p6GunshotLimToggle", gm.gunshotLimiterEnabled !== false);
  setVal("p6FootstepSlider", gm.footstepBoostDb ?? 4.2);
  setText("p6FootstepVal", `+${Number(gm.footstepBoostDb ?? 4.2).toFixed(1)} dB`);

  const car = config.carMode || {};
  setChecked("p6CarToggle", car.enabled);
  setVal("p6CarLevelSelect", car.roadNoiseLevel || "HIGHWAY");
  setChecked("p6CarPunchToggle", car.cabinPunchEnabled !== false);

  const bike = config.bikeMode || {};
  setChecked("p6BikeToggle", bike.enabled);
  setVal("p6BikeHpfSlider", bike.windNoiseHpfHz ?? 110);
  setText("p6BikeHpfVal", `${Math.round(bike.windNoiseHpfHz ?? 110)} Hz`);
  setVal("p6BikeVocalSlider", bike.helmetVocalBoostDb ?? 3.5);
  setText("p6BikeVocalVal", `+${Number(bike.helmetVocalBoostDb ?? 3.5).toFixed(1)} dB`);
  setChecked("p6BikeAmbientToggle", bike.ambientAwarenessPassThrough !== false);

  const p6 = computeWindowsPowerModeOffsets(config);
  setText("powerModesStatusBadge", p6.statusTag || "Standby");

  const amb = config.ambientMixer || {};
  setChecked("p6AmbientToggle", amb.enabled);
  setVal("p6AmbMasterSlider", Math.round((amb.masterLevel ?? 0.35) * 100));
  setText("p6AmbMasterVal", `${Math.round((amb.masterLevel ?? 0.35) * 100)}%`);
  setVal("p6AmbRainSlider", Math.round((amb.rainLevel ?? 0.55) * 100));
  setText("p6AmbRainVal", `${Math.round((amb.rainLevel ?? 0.55) * 100)}%`);
  setVal("p6AmbBrownSlider", Math.round((amb.brownNoiseLevel ?? 0.35) * 100));
  setText("p6AmbBrownVal", `${Math.round((amb.brownNoiseLevel ?? 0.35) * 100)}%`);
  setVal("p6AmbVinylSlider", Math.round((amb.vinylCrackleLevel ?? 0.15) * 100));
  setText("p6AmbVinylVal", `${Math.round((amb.vinylCrackleLevel ?? 0.15) * 100)}%`);
  setText("p6AmbientStatusBadge", amb.enabled ? "Live Mix" : "Off");

  const ear = config.earHealthSafety || {};
  setChecked("p6EarLockToggle", ear.maxDbLockEnabled);
  setVal("p6EarMaxBoostSlider", ear.maxBoostDb ?? 4.5);
  setText("p6EarMaxBoostVal", `+${Number(ear.maxBoostDb ?? 4.5).toFixed(1)} dB`);
}

function downloadText(filename, text) {
  const blob = new Blob([text], { type: "text/plain;charset=utf-8" });
  const a = document.createElement("a");
  a.href = URL.createObjectURL(blob);
  a.download = filename;
  a.click();
  URL.revokeObjectURL(a.href);
}

function renderOnboardingStep() {
  for (let i = 0; i < 3; i++) {
    const scr = document.getElementById(`obScreen${i}`);
    if (scr) scr.style.display = i === onboardingStep ? "block" : "none";
  }
  document.querySelectorAll("[data-ob-dot]").forEach((dot) => {
    const idx = Number(dot.getAttribute("data-ob-dot"));
    dot.classList.toggle("active", idx <= onboardingStep);
  });
  document.getElementById("obBackBtn").style.visibility = onboardingStep > 0 ? "visible" : "hidden";
  document.getElementById("obNextBtn").textContent = onboardingStep < 2 ? tr("ob_next") : tr("ob_finish");
  if (onboardingStep === 1) {
    setTimeout(() => drawSplineCanvas(obCurveCanvas, currentCurveGains), 20);
  }
}

function openOnboardingModal() {
  onboardingStep = 0;
  document.getElementById("onboardingModal").style.display = "flex";
  renderOnboardingStep();
}

async function finishOnboarding() {
  document.getElementById("onboardingModal").style.display = "none";
  if (preview.isPreviewing) preview.stopPreview();
  if (!config.hasCompletedOnboarding) {
    config = await window.equiliserApi.updateConfig({ hasCompletedOnboarding: true });
    await window.equiliserApi.engagementAction("mark_whats_new_seen");
  }
  syncUi();
}

function openWhatsNewModal() {
  document.getElementById("whatsNewModal").style.display = "flex";
}

async function closeWhatsNewModal() {
  document.getElementById("whatsNewModal").style.display = "none";
  runtimeStatus.engagementPrompts = await window.equiliserApi.engagementAction("mark_whats_new_seen");
  syncRuntimeStatusDom();
}

async function init() {
  state = await window.equiliserApi.getInitialState();
  config = state.config;
  communityFeed = state.communityFeed || { presets: [] };
  liveDevices = state.devices || [];
  liveSessions = state.appSessions || [];
  runtimeStatus = {
    sleepState: state.sleepState || runtimeStatus.sleepState,
    automationStatus: state.automationStatus || runtimeStatus.automationStatus,
    aiRuntimeStatus: state.aiRuntimeStatus || runtimeStatus.aiRuntimeStatus,
    earHealthStatus: state.earHealthStatus || runtimeStatus.earHealthStatus,
    lanServerStatus: state.lanServerStatus || runtimeStatus.lanServerStatus,
    engagementPrompts: state.engagementPrompts || runtimeStatus.engagementPrompts
  };

  populateSelect("themeSelect", state.themes, "title");
  populateSelect("vizStyleSelect", state.visualizerStyles, "title");
  populateSelect("vizPaletteSelect", state.visualizerPalettes, "title");
  populateSelect("edgeTriggerSelect", state.edgeTriggerModes, "shortLabel");
  populateSelect("edgeColorSelect", state.edgeColorThemes, "title");
  populateSelect("deviceSelect", liveDevices, "name");
  bindRotaryKnob("bassKnob", "bassBoostPercent", 0, 100, 1, "%");
  bindRotaryKnob("preampKnob", "preampDb", -15, 15, 0.5, "dB");
  bindRotaryKnob("spatialKnob", "virtualizerPercent", 0, 100, 1, "%");
  if (config.selectedDeviceId) {
    document.getElementById("deviceSelect").value = config.selectedDeviceId;
  }

  document.getElementById("wasapiBadge").textContent = state.nativeWasapi ? tr("wasapi_live") : tr("wasapi_preview");

  document.getElementById("minBtn").addEventListener("click", () => window.equiliserApi.setWindowAction("minimize"));
  document.getElementById("maxBtn").addEventListener("click", () => window.equiliserApi.setWindowAction("maximize"));
  document.getElementById("closeBtn").addEventListener("click", () => window.equiliserApi.setWindowAction("close"));

  // Instant Language Toggle (Header, Onboarding & Settings)
  document.querySelectorAll("[data-lang-btn]").forEach((btn) => {
    btn.addEventListener("click", async () => {
      playPop();
      const nextLang = btn.getAttribute("data-lang-btn") === "hi" ? "hi" : "en";
      config = await window.equiliserApi.updateConfig({ appLanguage: nextLang });
      syncUi({ immediateCurve: true });
      renderOnboardingStep();
    });
  });
  document.getElementById("languageSelect").addEventListener("change", async (e) => {
    playPop();
    config = await window.equiliserApi.updateConfig({ appLanguage: e.target.value === "hi" ? "hi" : "en" });
    syncUi({ immediateCurve: true });
  });

  // Workspace Tabs
  document.querySelectorAll(".ws-tab-btn").forEach((btn) => {
    btn.addEventListener("click", async () => {
      playPop();
      const nextTab = btn.getAttribute("data-ws-tab") || "ALL";
      config = await window.equiliserApi.updateConfig({ activeWorkspaceTab: nextTab });
      syncUi({ immediateCurve: true });
      visualizer.resize();
      renderVisualizer();
    });
  });

  document.getElementById("masterToggleBtn").addEventListener("click", async () => {
    playPop();
    config = await window.equiliserApi.updateConfig({ dspEnabled: !config.dspEnabled });
    syncUi();
  });

  document.querySelectorAll("[data-output-preset]").forEach((button) => {
    button.addEventListener("click", async () => {
      playPop();
      config = await window.equiliserApi.selectPreset(button.getAttribute("data-output-preset"));
      syncUi();
    });
  });
  document.querySelector('[data-output-action="autoeq"]')?.addEventListener("click", async () => {
    playPop();
    const autoEqProfileId = config.autoEqProfileId || state.autoEqProfiles?.[0]?.id || null;
    config = await window.equiliserApi.updateConfig({
      autoEqProfileId,
      activeWorkspaceTab: "HEADPHONES_BT"
    });
    syncUi();
  });
  document.querySelector('[data-output-action="bluetooth"]')?.addEventListener("click", async () => {
    playPop();
    const btDevice = liveDevices.find((device) => classifyEndpointType(device) === "BLUETOOTH");
    config = await window.equiliserApi.updateConfig({
      activeWorkspaceTab: "HEADPHONES_BT",
      ...(btDevice ? { selectedDeviceId: btDevice.id } : {})
    });
    syncUi();
    if (!btDevice) showToast("No Bluetooth output is currently connected");
  });

  const handleTogglePreview = () => {
    playPop();
    preview.togglePreview(config, (active) => {
      const label = active ? tr("btn_preview_stop") : tr("btn_preview_start");
      document.getElementById("previewBtn").textContent = label;
      document.getElementById("obPreviewBtn").textContent = label;
    });
  };
  document.getElementById("previewBtn").addEventListener("click", handleTogglePreview);
  document.getElementById("obPreviewBtn").addEventListener("click", handleTogglePreview);

  document.getElementById("flatResetBtn").addEventListener("click", async () => {
    playPop();
    const flatBands = config.bands.map((b) => ({ ...b, gainDb: 0, qFactor: 1.41, enabled: true }));
    config = await window.equiliserApi.updateConfig({ bands: flatBands, bassBoostPercent: 0, virtualizerPercent: 0, autoGenrePresetMode: false });
    syncUi();
  });

  // Quick Dashboard Sliders + Sleep Timer
  const bindUpdate = (id, event, mapper, immediateCurve = false) => {
    const el = document.getElementById(id);
    if (!el) return;
    el.addEventListener(event, async (e) => {
      config = await window.equiliserApi.updateConfig(mapper(e));
      syncUi({ immediateCurve });
    });
  };

  bindUpdate("quickBassSlider", "input", (e) => ({ bassBoostPercent: Number(e.target.value) }), true);
  bindUpdate("quickPreampSlider", "input", (e) => ({ preampDb: Number(e.target.value) }), true);

  document.querySelectorAll(".sleep-preset-btn").forEach((btn) => {
    btn.addEventListener("click", async () => {
      playPop();
      const mins = Number(btn.getAttribute("data-sleep-min")) || 15;
      runtimeStatus.sleepState = await window.equiliserApi.sleepTimerAction("start", mins);
      syncRuntimeStatusDom();
    });
  });
  document.getElementById("sleepStartCustomBtn").addEventListener("click", async () => {
    playPop();
    const mins = Math.max(1, Math.min(360, Number(document.getElementById("sleepCustomMinInput").value) || 20));
    runtimeStatus.sleepState = await window.equiliserApi.sleepTimerAction("start", mins);
    syncRuntimeStatusDom();
  });
  document.getElementById("sleepExtendBtn").addEventListener("click", async () => {
    playPop();
    runtimeStatus.sleepState = await window.equiliserApi.sleepTimerAction("extend", 5);
    syncRuntimeStatusDom();
  });
  document.getElementById("sleepCancelBtn").addEventListener("click", async () => {
    playPop();
    runtimeStatus.sleepState = await window.equiliserApi.sleepTimerAction("cancel", 0);
    syncRuntimeStatusDom();
  });

  // 50 AutoEQ & Bluetooth Endpoint Bindings
  document.getElementById("autoEqSearchInput").addEventListener("input", () => renderAutoEqSection());
  document.getElementById("autoEqProfileSelect").addEventListener("change", async (e) => {
    playPop();
    config = await window.equiliserApi.updateConfig({ autoEqProfileId: e.target.value || null });
    syncUi();
  });
  document.getElementById("clearAutoEqBtn").addEventListener("click", async () => {
    playPop();
    document.getElementById("autoEqSearchInput").value = "";
    selectedAutoEqCategory = "All";
    config = await window.equiliserApi.updateConfig({ autoEqProfileId: null });
    syncUi();
  });
  document.getElementById("bindCurrentEndpointBtn").addEventListener("click", async () => {
    playPop();
    const selectedId = document.getElementById("deviceSelect").value;
    const dev = liveDevices.find((d) => d.id === selectedId) || liveDevices[0] || {
      id: "default-windows-output",
      name: "Windows Default Output"
    };
    config = await window.equiliserApi.bindEndpointPreset(dev, config.activePresetId, config.autoEqProfileId);
    syncUi();
    showToast(`Linked "${dev.name}" to current EQ & AutoEQ`);
  });

  // Per-App Mixer & Custom .exe Binding
  document.getElementById("refreshAppsBtn").addEventListener("click", () => refreshAppSessions());
  document.getElementById("bindCustomExeBtn").addEventListener("click", async () => {
    playPop();
    const rawExe = document.getElementById("customExeInput").value.trim();
    const chosenPreset = document.getElementById("customExePresetSelect").value;
    if (!rawExe) return;
    config = await window.equiliserApi.setPerAppEqProfile(rawExe, chosenPreset || "harman_over_ear_2018");
    document.getElementById("customExeInput").value = "";
    syncUi();
  });

  // Volume Booster with Hardware Safety Limiter Warning Gate
  document.getElementById("volumeBoostSlider").addEventListener("input", async (e) => {
    const nextVal = Number(e.target.value);
    if (nextVal > 100 && !config.volumeBoostWarningAccepted) {
      pendingVolumeBoostPercent = nextVal;
      e.target.value = "100";
      document.getElementById("volumeWarningModal").style.display = "flex";
      return;
    }
    config = await window.equiliserApi.updateConfig({ volumeBoostPercent: nextVal, limiterEnabled: true });
    syncUi({ immediateCurve: true });
  });

  const closeVolWarn = () => {
    document.getElementById("volumeWarningModal").style.display = "none";
    document.getElementById("volumeBoostSlider").value = String(config?.volumeBoostPercent || 100);
  };
  document.getElementById("volWarnCancelBtn").addEventListener("click", closeVolWarn);
  document.getElementById("volWarnCancelIconBtn").addEventListener("click", closeVolWarn);
  document.getElementById("volWarnAcceptBtn").addEventListener("click", async () => {
    playPop();
    document.getElementById("volumeWarningModal").style.display = "none";
    config = await window.equiliserApi.updateConfig({
      volumeBoostWarningAccepted: true,
      volumeBoostPercent: Math.max(105, pendingVolumeBoostPercent),
      limiterEnabled: true
    });
    syncUi();
  });

  // Standard Studio & Settings bindings
  bindUpdate("deviceSelect", "change", (e) => ({ selectedDeviceId: e.target.value }));
  bindUpdate("stageModeSelect", "change", (e) => ({ stageMode: e.target.value }));
  bindUpdate("preampSlider", "input", (e) => ({ preampDb: Number(e.target.value) }), true);
  bindUpdate("autoPreampToggle", "change", (e) => ({ autoPreamp: e.target.checked }));
  bindUpdate("bassBoostSlider", "input", (e) => ({ bassBoostPercent: Number(e.target.value) }), true);
  bindUpdate("karaokeToggle", "change", (e) => ({ karaokeEnabled: e.target.checked }));
  bindUpdate("karaokeDepthSlider", "input", (e) => ({ karaokeVocalCutPercent: Number(e.target.value) }));
  bindUpdate("subPunchSlider", "input", (e) => ({ subBassPunchPercent: Number(e.target.value) }));
  bindUpdate("fidelitySlider", "input", (e) => ({ fidelityEnhancerPercent: Number(e.target.value) }));
  bindUpdate("virtualizerSlider", "input", (e) => ({ virtualizerPercent: Number(e.target.value) }));
  bindUpdate("binaural3dToggle", "change", (e) => ({ binaural3dEnabled: e.target.checked }));
  bindUpdate("binauralIntSlider", "input", (e) => ({ binauralSurroundIntensityPercent: Number(e.target.value) }));
  bindUpdate("binauralRoomSlider", "input", (e) => ({ binauralRoomSizePercent: Number(e.target.value) }));
  bindUpdate("orbit3dToggle", "change", (e) => ({ orbit3dEnabled: e.target.checked }));
  bindUpdate("orbitSpeedSlider", "input", (e) => ({ orbit3dSpeedHz: Number(e.target.value) }));
  bindUpdate("orbitDepthSlider", "input", (e) => ({ orbit3dDepthPercent: Number(e.target.value) }));
  bindUpdate("balanceSlider", "input", (e) => ({ stereoBalance: Number(e.target.value) }));
  bindUpdate("nightModeToggle", "change", (e) => ({ nightModeEnabled: e.target.checked }));
  bindUpdate("limiterToggle", "change", (e) => ({ limiterEnabled: e.target.checked }));

  bindUpdate("themeSelect", "change", (e) => ({ backgroundTheme: e.target.value }));
  bindUpdate("customBgStart", "input", (e) => ({ customBgStart: e.target.value }));
  bindUpdate("customBgEnd", "input", (e) => ({ customBgEnd: e.target.value }));
  bindUpdate("customAccent", "input", (e) => ({ customAccent: e.target.value }));

  bindUpdate("vizStyleSelect", "change", (e) => ({ visualizerStyle: e.target.value }));
  bindUpdate("vizPaletteSelect", "change", (e) => ({ visualizerPalette: e.target.value }));
  bindUpdate("vizEnabledToggle", "change", (e) => ({ visualizerEnabled: e.target.checked }));

  bindUpdate("edgeEnabledToggle", "change", (e) => ({ edgeGlow: { ...config.edgeGlow, enabled: e.target.checked } }));
  bindUpdate("edgeMultiMonToggle", "change", (e) => ({ edgeGlow: { ...config.edgeGlow, multiMonitor: e.target.checked } }));
  bindUpdate("edgeTriggerSelect", "change", (e) => ({ edgeGlow: { ...config.edgeGlow, triggerMode: e.target.value } }));
  bindUpdate("edgeColorSelect", "change", (e) => ({ edgeGlow: { ...config.edgeGlow, colorTheme: e.target.value } }));
  bindUpdate("edgeThickSlider", "input", (e) => ({ edgeGlow: { ...config.edgeGlow, thicknessDp: Number(e.target.value) } }));
  bindUpdate("edgeSensSlider", "input", (e) => ({ edgeGlow: { ...config.edgeGlow, beatSensitivity: Number(e.target.value) } }));

  bindUpdate("startupToggle", "change", (e) => ({ launchAtStartup: e.target.checked }));
  bindUpdate("trayToggle", "change", (e) => ({ minimizeToTray: e.target.checked }));
  bindUpdate("idleSuspendToggle", "change", (e) => ({ idleAutoSuspendEnabled: e.target.checked }));
  bindUpdate("idlePauseToggle", "change", (e) => ({ pauseWhenIdle: e.target.checked }));
  bindUpdate("hotkeysToggle", "change", (e) => ({ globalHotkeys: { ...config.globalHotkeys, enabled: e.target.checked } }));
  bindUpdate("apoToggle", "change", (e) => ({ apoIntegration: e.target.checked }));
  bindUpdate("popSoundToggle", "change", (e) => ({ uiSoundsEnabled: e.target.checked }));
  bindUpdate("autoGenreToggle", "change", (e) => ({ autoGenrePresetMode: e.target.checked }));
  bindUpdate("btAutoPresetToggle", "change", (e) => ({ bluetoothAutoPresetEnabled: e.target.checked }));
  bindUpdate("callClarityModeSelect", "change", (e) => ({ callClarityMode: e.target.value }));

  // Onboarding Step 3 Toggles
  bindUpdate("obTrayToggle", "change", (e) => ({ minimizeToTray: e.target.checked }));
  bindUpdate("obIdleSuspendToggle", "change", (e) => ({ idleAutoSuspendEnabled: e.target.checked }));
  bindUpdate("obBtAutoToggle", "change", (e) => ({ bluetoothAutoPresetEnabled: e.target.checked }));
  bindUpdate("obStartupToggle", "change", (e) => ({ launchAtStartup: e.target.checked }));

  // Preset Search + Custom Preset Create/Edit/Delete Modal
  document.getElementById("presetSearchInput").addEventListener("input", () => renderPresets());
  document.getElementById("newCustomPresetBtn").addEventListener("click", () => {
    playPop();
    openCustomPresetModal(null);
  });
  const closeCustomModal = () => {
    document.getElementById("customPresetModal").style.display = "none";
  };
  document.getElementById("customModalCloseBtn").addEventListener("click", closeCustomModal);
  document.getElementById("customModalCancelBtn").addEventListener("click", closeCustomModal);
  document.getElementById("customModalSaveBtn").addEventListener("click", async () => {
    playPop();
    const name = document.getElementById("customPresetNameInput").value.trim() || "My Studio Curve";
    const subtitle = document.getElementById("customPresetSubInput").value.trim();
    if (editingCustomPresetId) {
      config = await window.equiliserApi.updateCustomPreset(editingCustomPresetId, {
        name,
        subtitle,
        captureCurrentCurve: true
      });
    } else {
      const res = await window.equiliserApi.createCustomPreset(name, subtitle);
      config = res.config;
    }
    closeCustomModal();
    syncUi();
    showToast(`Saved "${name}"`);
  });
  document.getElementById("customModalDeleteBtn").addEventListener("click", async () => {
    if (!editingCustomPresetId) return;
    playPop();
    config = await window.equiliserApi.deleteCustomPreset(editingCustomPresetId);
    closeCustomModal();
    syncUi();
  });

  // .eqpro Export / Import / Share Link / APO / Full JSON Backup
  document.getElementById("importEqProBtn").addEventListener("click", () => {
    playPop();
    document.getElementById("anyImportFileInput").click();
  });
  document.getElementById("anyImportFileInput").addEventListener("change", async (e) => {
    const file = e.target.files?.[0];
    if (!file) return;
    try {
      const text = await file.text();
      const res = await window.equiliserApi.importPresetOrBackup(text, file.name);
      config = res.config;
      syncUi();
      showToast(res.kind === "backup" ? "Full JSON backup restored" : `Imported "${res.preset?.name || file.name}"`);
    } catch (err) {
      showToast(err?.message || "Import failed");
    }
    e.target.value = "";
  });

  document.getElementById("exportEqProBtn").addEventListener("click", async () => {
    playPop();
    const exported = await window.equiliserApi.exportEqPro();
    downloadText(exported.fileName, exported.json);
    showToast(`Exported ${exported.fileName}`);
  });

  document.getElementById("copyShareLinkBtn").addEventListener("click", async () => {
    playPop();
    const exported = await window.equiliserApi.exportEqPro();
    try {
      await navigator.clipboard.writeText(exported.shareLink);
      showToast("Copied eqpro:// share link to clipboard");
    } catch {
      document.getElementById("shareCodeInput").value = exported.shareLink;
      showToast("Share link placed in Community Hub box");
    }
  });

  document.getElementById("importShareCodeBtn").addEventListener("click", async () => {
    playPop();
    const code = document.getElementById("shareCodeInput").value.trim();
    if (!code) return;
    try {
      const res = await window.equiliserApi.importPresetOrBackup(code, "Shared Preset");
      config = res.config;
      document.getElementById("shareCodeInput").value = "";
      syncUi();
      showToast(`Imported "${res.preset?.name || "Shared Preset"}"`);
    } catch (err) {
      showToast(err?.message || "Invalid .eqpro or AutoEQ share code");
    }
  });

  document.getElementById("exportGraphicBtn").addEventListener("click", async () => {
    playPop();
    const txt = await window.equiliserApi.exportGraphicEq();
    downloadText("equiliser-autoeq.txt", txt);
  });

  document.getElementById("exportBackupBtn").addEventListener("click", async () => {
    playPop();
    const json = await window.equiliserApi.exportBackupJson();
    downloadText("equiliser-v3-backup.json", json);
    showToast("Exported Equiliser Pro Version 3 JSON backup");
  });

  document.getElementById("importBackupBtn").addEventListener("click", () => {
    playPop();
    document.getElementById("backupFileInput").click();
  });
  document.getElementById("backupFileInput").addEventListener("change", async (e) => {
    const file = e.target.files?.[0];
    if (!file) return;
    try {
      const raw = await file.text();
      config = await window.equiliserApi.importBackupJson(raw);
      syncUi();
      showToast("Full JSON backup restored");
    } catch (err) {
      showToast(err?.message || "Invalid JSON backup");
    }
    e.target.value = "";
  });

  // Community Hub Actions
  document.getElementById("communitySearchInput").addEventListener("input", () => renderCommunityHub());
  document.getElementById("communityRefreshBtn").addEventListener("click", async () => {
    playPop();
    const res = await window.equiliserApi.communityAction("refresh", {});
    if (res?.feed) communityFeed = res.feed;
    renderCommunityHub();
    showToast(res?.fromNetwork ? "Community feed updated online" : "Loaded curated offline Community Presets");
  });
  document.getElementById("communitySubmitBtn").addEventListener("click", async () => {
    playPop();
    const activeP = [...BUILT_IN_PRESETS, ...(config.customPresets || [])].find((p) => p.id === config.activePresetId);
    const res = await window.equiliserApi.communityAction("encode_submission", {
      name: activeP ? activeP.name : "My Windows Studio Curve",
      author: "@WindowsAudiophile"
    });
    if (res?.json) {
      try {
        await navigator.clipboard.writeText(res.json);
        showToast("Community submission JSON copied to clipboard");
      } catch {
        downloadText("community-preset-submission.json", res.json);
      }
    }
  });

  // 3-Screen Onboarding & What's New & Rating Prompt
  document.getElementById("quickGuideBtn").addEventListener("click", () => {
    playPop();
    openOnboardingModal();
  });
  document.getElementById("aboutOnboardingBtn").addEventListener("click", () => {
    playPop();
    openOnboardingModal();
  });
  document.getElementById("obSkipBtn").addEventListener("click", () => {
    playPop();
    finishOnboarding();
  });
  document.getElementById("obBackBtn").addEventListener("click", () => {
    playPop();
    if (onboardingStep > 0) {
      onboardingStep -= 1;
      renderOnboardingStep();
    }
  });
  document.getElementById("obNextBtn").addEventListener("click", () => {
    playPop();
    if (onboardingStep < 2) {
      onboardingStep += 1;
      renderOnboardingStep();
    } else {
      finishOnboarding();
    }
  });
  document.querySelectorAll(".ob-audition-btn").forEach((btn) => {
    btn.addEventListener("click", async () => {
      playPop();
      const pid = btn.getAttribute("data-ob-preset");
      config = await window.equiliserApi.selectPreset(pid);
      syncUi();
    });
  });

  document.getElementById("whatsNewBtn").addEventListener("click", () => {
    playPop();
    openWhatsNewModal();
  });
  document.getElementById("aboutWhatsNewBtn").addEventListener("click", () => {
    playPop();
    openWhatsNewModal();
  });
  document.getElementById("whatsNewCloseBtn").addEventListener("click", () => {
    playPop();
    closeWhatsNewModal();
  });
  document.getElementById("whatsNewDoneBtn").addEventListener("click", () => {
    playPop();
    closeWhatsNewModal();
  });

  document.getElementById("rateNowBtn").addEventListener("click", async () => {
    playPop();
    runtimeStatus.engagementPrompts = await window.equiliserApi.engagementAction("rate_now");
    syncRuntimeStatusDom();
  });
  document.getElementById("aboutRateBtn").addEventListener("click", async () => {
    playPop();
    runtimeStatus.engagementPrompts = await window.equiliserApi.engagementAction("rate_now");
    syncRuntimeStatusDom();
  });
  document.getElementById("rateLaterBtn").addEventListener("click", async () => {
    playPop();
    runtimeStatus.engagementPrompts = await window.equiliserApi.engagementAction("snooze_rating");
    syncRuntimeStatusDom();
  });
  document.getElementById("rateNeverBtn").addEventListener("click", async () => {
    playPop();
    runtimeStatus.engagementPrompts = await window.equiliserApi.engagementAction("dismiss_rating");
    syncRuntimeStatusDom();
  });

  // Studio Mastering FX Rack bindings
  const updateFx = async (patch) => {
    config = await window.equiliserApi.updateConfig({
      studioSpatialFx: { ...(config.studioSpatialFx || {}), ...patch }
    });
    syncUi({ immediateCurve: true });
  };
  document.getElementById("fxUseCoreDspToggle")?.addEventListener("change", (e) => updateFx({ useCoreDspV2: e.target.checked }));
  document.getElementById("fxDynEqToggle")?.addEventListener("change", (e) => updateFx({ dynamicEqEnabled: e.target.checked }));
  document.getElementById("fxDynEqThreshSlider")?.addEventListener("input", (e) => updateFx({ dynamicEqThresholdDb: Number(e.target.value) }));
  document.getElementById("fxSuppToggle")?.addEventListener("change", (e) => updateFx({ suppressor24BandEnabled: e.target.checked }));
  document.getElementById("fxSuppDepthSlider")?.addEventListener("input", (e) => updateFx({ suppressor24BandDepthPercent: Number(e.target.value) }));
  document.getElementById("fxMsToggle")?.addEventListener("change", (e) => updateFx({ midSideEqEnabled: e.target.checked }));
  document.getElementById("fxMidGainSlider")?.addEventListener("input", (e) => updateFx({ midGainDb: Number(e.target.value) }));
  document.getElementById("fxSideGainSlider")?.addEventListener("input", (e) => updateFx({ sideGainDb: Number(e.target.value) }));
  document.getElementById("fxExciterToggle")?.addEventListener("change", (e) => updateFx({ analogExciterEnabled: e.target.checked }));
  document.getElementById("fxExciterDriveSlider")?.addEventListener("input", (e) => updateFx({ analogExciterDrivePercent: Number(e.target.value) }));
  document.getElementById("fxFirToggle")?.addEventListener("change", (e) => updateFx({ firConvolverEnabled: e.target.checked }));
  document.getElementById("fxFirIrSelect")?.addEventListener("change", (e) => updateFx({ firConvolverIrName: e.target.value }));
  document.getElementById("fxPhaseModeSelect")?.addEventListener("change", (e) => updateFx({ phaseMode: e.target.value }));
  document.getElementById("fxFirWetSlider")?.addEventListener("input", (e) => updateFx({ firConvolverWetPercent: Number(e.target.value) }));

  // AI 3-Mode, Sound Prompt & Editable Profile JSON
  const reloadProfileJsonEditor = async () => {
    const sel = document.getElementById("profileJsonFileSelect")?.value || "ai_rules";
    const ed = document.getElementById("profileJsonEditor");
    const msg = document.getElementById("profileJsonMsg");
    if (!ed) return;
    const res = sel === "eqpro"
      ? await window.equiliserApi.loadEqProJson()
      : await window.equiliserApi.loadAiRulesJson();
    if (res?.json) ed.value = res.json;
    if (msg) msg.textContent = `Loaded ${sel === "eqpro" ? "active .eqpro" : "ai_rules.json"}`;
  };
  document.querySelectorAll(".ai-mode-btn").forEach((btn) => {
    btn.addEventListener("click", async () => {
      playPop();
      const mode = btn.getAttribute("data-ai-mode");
      const res = await window.equiliserApi.aiAction("set_mode", { mode });
      if (res?.aiRuntimeStatus) runtimeStatus.aiRuntimeStatus = res.aiRuntimeStatus;
      if (res?.config) config = res.config;
      syncUi();
      showToast(`AI Mode: ${mode}`);
    });
  });
  document.getElementById("aiApplyPromptBtn")?.addEventListener("click", async () => {
    playPop();
    const prompt = document.getElementById("aiSoundPromptInput")?.value || "";
    const res = await window.equiliserApi.aiAction("apply_prompt", { prompt });
    if (res?.aiRuntimeStatus) runtimeStatus.aiRuntimeStatus = res.aiRuntimeStatus;
    if (res?.config) config = res.config;
    syncUi();
    showToast(`Applied AI Prompt: ${(res?.matchedTags || []).join(", ")}`);
  });
  document.getElementById("profileJsonFileSelect")?.addEventListener("change", reloadProfileJsonEditor);
  document.getElementById("profileJsonReloadBtn")?.addEventListener("click", () => {
    playPop();
    reloadProfileJsonEditor();
  });
  document.getElementById("profileJsonSaveBtn")?.addEventListener("click", async () => {
    playPop();
    const sel = document.getElementById("profileJsonFileSelect")?.value || "ai_rules";
    const raw = document.getElementById("profileJsonEditor")?.value || "";
    const msg = document.getElementById("profileJsonMsg");
    const res = sel === "eqpro"
      ? await window.equiliserApi.saveEqProJson(raw)
      : await window.equiliserApi.saveAiRulesJson(raw);
    if (res?.ok) {
      if (res.config) config = res.config;
      syncUi();
      if (msg) msg.textContent = `Validated & applied ${sel === "eqpro" ? ".eqpro" : "ai_rules.json"}`;
      showToast("Profile JSON validated & applied");
    } else {
      if (msg) msg.textContent = res?.error || "Validation failed";
      showToast(res?.error || "Invalid JSON");
    }
  });
  reloadProfileJsonEditor();

  // Part 6 Power Modes (Gaming FPS, Car / Metro, Bike Mode), Ambient Mixer & Ear Health
  bindUpdate("p6GamingToggle", "change", (e) => ({ gamingFpsMode: { ...config.gamingFpsMode, enabled: e.target.checked } }), true);
  bindUpdate("p6GamingProfileSelect", "change", (e) => ({ gamingFpsMode: { ...config.gamingFpsMode, profile: e.target.value } }), true);
  bindUpdate("p6GunshotLimToggle", "change", (e) => ({ gamingFpsMode: { ...config.gamingFpsMode, gunshotLimiterEnabled: e.target.checked } }));
  bindUpdate("p6FootstepSlider", "input", (e) => ({ gamingFpsMode: { ...config.gamingFpsMode, footstepBoostDb: Number(e.target.value) } }), true);

  bindUpdate("p6CarToggle", "change", (e) => ({ carMode: { ...config.carMode, enabled: e.target.checked } }), true);
  bindUpdate("p6CarLevelSelect", "change", (e) => ({ carMode: { ...config.carMode, roadNoiseLevel: e.target.value } }), true);
  bindUpdate("p6CarPunchToggle", "change", (e) => ({ carMode: { ...config.carMode, cabinPunchEnabled: e.target.checked } }), true);

  bindUpdate("p6BikeToggle", "change", (e) => ({ bikeMode: { ...config.bikeMode, enabled: e.target.checked } }), true);
  bindUpdate("p6BikeHpfSlider", "input", (e) => ({ bikeMode: { ...config.bikeMode, windNoiseHpfHz: Number(e.target.value) } }), true);
  bindUpdate("p6BikeVocalSlider", "input", (e) => ({ bikeMode: { ...config.bikeMode, helmetVocalBoostDb: Number(e.target.value) } }), true);
  bindUpdate("p6BikeAmbientToggle", "change", (e) => ({ bikeMode: { ...config.bikeMode, ambientAwarenessPassThrough: e.target.checked } }), true);

  bindUpdate("p6AmbientToggle", "change", (e) => ({ ambientMixer: { ...config.ambientMixer, enabled: e.target.checked } }));
  bindUpdate("p6AmbMasterSlider", "input", (e) => ({ ambientMixer: { ...config.ambientMixer, masterLevel: Number(e.target.value) / 100 } }));
  bindUpdate("p6AmbRainSlider", "input", (e) => ({ ambientMixer: { ...config.ambientMixer, rainLevel: Number(e.target.value) / 100 } }));
  bindUpdate("p6AmbBrownSlider", "input", (e) => ({ ambientMixer: { ...config.ambientMixer, brownNoiseLevel: Number(e.target.value) / 100 } }));
  bindUpdate("p6AmbVinylSlider", "input", (e) => ({ ambientMixer: { ...config.ambientMixer, vinylCrackleLevel: Number(e.target.value) / 100 } }));

  bindUpdate("p6EarLockToggle", "change", (e) => ({ earHealthSafety: { ...config.earHealthSafety, maxDbLockEnabled: e.target.checked } }));
  bindUpdate("p6EarMaxBoostSlider", "input", (e) => ({ earHealthSafety: { ...config.earHealthSafety, maxBoostDb: Number(e.target.value) } }));
  document.getElementById("p6EarResetBtn")?.addEventListener("click", async () => {
    playPop();
    runtimeStatus.earHealthStatus = await window.equiliserApi.earHealthReset();
    syncRuntimeStatusDom();
    showToast("WHO daily listening dose reset");
  });

  // Part 6 Ecosystem: QR EQQR2, LAN Studio Server, Watch Party NTP Sync, Cloud Vault
  document.getElementById("p6QrExportBtn")?.addEventListener("click", async () => {
    playPop();
    const activeP = [...BUILT_IN_PRESETS, ...(config.customPresets || [])].find((p) => p.id === config.activePresetId);
    const qr = await window.equiliserApi.qrEncodePreset({
      name: activeP?.name || "Windows Studio Curve",
      subtitle: activeP?.subtitle || "",
      gainsDb: (config.bands || []).map((b) => b.gainDb),
      preampDb: config.preampDb,
      bassBoostPercent: config.bassBoostPercent,
      virtualizerPercent: config.virtualizerPercent,
      autoEqProfileId: config.autoEqProfileId || null
    });
    const input = document.getElementById("p6QrInput");
    if (input) input.value = qr;
    try { await navigator.clipboard.writeText(qr); } catch {}
    showToast("Generated & copied EQQR2 QR payload");
  });
  document.getElementById("p6QrImportBtn")?.addEventListener("click", async () => {
    playPop();
    const raw = document.getElementById("p6QrInput")?.value?.trim();
    if (!raw) return;
    try {
      const decoded = await window.equiliserApi.qrDecodePreset(raw);
      config = await window.equiliserApi.updateConfig({
        bands: decoded.bands,
        preampDb: decoded.preampDb,
        bassBoostPercent: decoded.bassBoostPercent,
        virtualizerPercent: decoded.virtualizerPercent,
        autoEqProfileId: decoded.autoEqProfileId || null,
        autoGenrePresetMode: false
      });
      syncUi();
      showToast(`Imported QR preset "${decoded.name}"`);
    } catch (err) {
      showToast(err?.message || "Invalid EQQR2 payload");
    }
  });
  document.getElementById("p6LanToggleBtn")?.addEventListener("click", async () => {
    playPop();
    if (runtimeStatus.lanServerStatus?.running) {
      await window.equiliserApi.lanStopServer();
      runtimeStatus.lanServerStatus = { running: false, port: null, pin: null };
      syncRuntimeStatusDom();
      showToast("LAN Studio Server stopped");
    } else {
      const started = await window.equiliserApi.lanStartServer(0);
      runtimeStatus.lanServerStatus = { running: true, port: started.port, pin: started.pin };
      syncRuntimeStatusDom();
      showToast(`LAN Server live on port ${started.port} (PIN ${started.pin})`);
    }
  });
  document.getElementById("p6WatchSyncBtn")?.addEventListener("click", async () => {
    playPop();
    const t1 = Date.now() * 1000;
    const sync = await window.equiliserApi.watchPartySync({ t1Us: t1 - 8000, t2Us: t1 - 4000, t3Us: t1 - 3600, t4Us: t1 });
    showToast(`Watch Party NTP Sync • RTT ${(sync.rttUs / 1000).toFixed(2)} ms • Offset ${(sync.offsetUs / 1000).toFixed(2)} ms`);
  });
  document.getElementById("p6CloudEncryptBtn")?.addEventListener("click", async () => {
    playPop();
    const pass = document.getElementById("p6CloudPassInput")?.value || "";
    if (pass.length < 6) {
      showToast("Enter a vault passphrase (6+ characters)");
      return;
    }
    try {
      const env = await window.equiliserApi.cloudEncryptBackup(pass);
      const ed = document.getElementById("p6CloudEnvelopeEditor");
      if (ed) ed.value = env;
      showToast("Encrypted zero-knowledge AES-256-GCM vault");
    } catch (err) {
      showToast(err?.message || "Vault encryption failed");
    }
  });
  document.getElementById("p6CloudDecryptBtn")?.addEventListener("click", async () => {
    playPop();
    const pass = document.getElementById("p6CloudPassInput")?.value || "";
    const env = document.getElementById("p6CloudEnvelopeEditor")?.value?.trim() || "";
    if (!pass || !env) return;
    try {
      const plain = await window.equiliserApi.cloudDecryptBackup(env, pass);
      config = await window.equiliserApi.importBackupJson(plain);
      syncUi();
      showToast("Decrypted & restored encrypted cloud vault");
    } catch (err) {
      showToast(err?.message || "Invalid passphrase or corrupted vault");
    }
  });

  // Live IPC Streams from Main
  window.equiliserApi.onConfigChanged((next) => {
    config = next;
    syncUi();
  });

  window.equiliserApi.onRuntimeStatus((nextStatus) => {
    if (nextStatus?.sleepState) runtimeStatus.sleepState = nextStatus.sleepState;
    if (nextStatus?.automationStatus) runtimeStatus.automationStatus = nextStatus.automationStatus;
    if (nextStatus?.aiRuntimeStatus) runtimeStatus.aiRuntimeStatus = nextStatus.aiRuntimeStatus;
    if (nextStatus?.earHealthStatus) runtimeStatus.earHealthStatus = nextStatus.earHealthStatus;
    if (nextStatus?.lanServerStatus) runtimeStatus.lanServerStatus = nextStatus.lanServerStatus;
    if (nextStatus?.engagementPrompts) runtimeStatus.engagementPrompts = nextStatus.engagementPrompts;
    if (Array.isArray(nextStatus?.devices)) liveDevices = nextStatus.devices;
    if (Array.isArray(nextStatus?.appSessions)) {
      liveSessions = nextStatus.appSessions;
      renderPerAppSection();
    }
    syncRuntimeStatusDom();
    part5Controller.syncHardwarePanel();
  });

  window.equiliserApi.onShowWhatsNew(() => {
    openWhatsNewModal();
  });

  window.equiliserApi.onSpectrumFrame((frame) => {
    latestFrame = frame || latestFrame;
    const apoEl = document.getElementById("apoStatusText");
    apoEl.textContent = frame?.apoActive ? tr("wasapi_apo_synced") : tr("wasapi_engine_ready");

    const statusEl = document.getElementById("statusText");
    if (frame?.idleSuspended || runtimeStatus.automationStatus?.idleSuspended) {
      statusEl.textContent = tr("status_idle_suspended");
    } else if (frame?.isPlaying) {
      statusEl.textContent = `${Math.round((frame.sampleRate || 48000) / 1000)} kHz • Live`;
    } else {
      statusEl.textContent = tr("status_idle");
    }
    part5Controller.syncHardwarePanel();
    renderVisualizer();
  });

  window.equiliserApi.onPowerState((power) => {
    animationsPaused = Boolean(power?.animationsPaused);
    lastPausedRendered = false;
    renderVisualizer();
  });

  document.addEventListener("visibilitychange", () => {
    windowHidden = Boolean(document.hidden);
    if (!windowHidden) {
      lastPausedRendered = false;
      visualizer.resize();
      scheduleFrequencyCurveAnimation(true);
      renderVisualizer();
    }
  });

  window.addEventListener("resize", () => {
    lastPausedRendered = false;
    visualizer.resize();
    scheduleFrequencyCurveAnimation(true);
    renderVisualizer();
  });

  part5Controller.bind();
  visualizer.resize();
  syncUi({ immediateCurve: true });

  if (!config.hasCompletedOnboarding) {
    openOnboardingModal();
  } else if (runtimeStatus.engagementPrompts?.shouldShowWhatsNew) {
    openWhatsNewModal();
  }
}

init();
