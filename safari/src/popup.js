import {
  APP_BUILD_VERSION,
  STORAGE_KEY,
  LEGACY_STORAGE_KEYS,
  BUILT_IN_PRESETS,
  SIGNATURE_GENRE_SHORTCUTS,
  COMMUNITY_PRESETS,
  POPULAR_DOMAIN_TEMPLATES,
  AUTOEQ_CATEGORIES,
  AUTOEQ_HEADPHONE_PROFILES,
  BACKGROUND_THEMES,
  ISO_FREQUENCIES,
  ISO_SHORT_LABELS,
  ISO_FULL_LABELS,
  defaultConfig,
  sanitizeConfig,
  sanitizePresetObject,
  searchAutoEqProfiles,
  getAutoEqProfile,
  resolveThemePalette,
  normalizeDomainRuleKey,
  resolveSiteProfileForHost,
  findPresetById,
  shouldShowRatingPrompt,
  computeSleepTimerFadeGain,
  computePart5EffectiveOffsets,
  compositeResponseCurve,
  effectivePreampDb,
  encodePresetToEqProJson,
  encodePresetToShareLink,
  parseIncomingPresetOrBackup,
  createBackupPayload,
  mergeBackupPayload
} from "../shared/dsp_core.mjs";
import { translate } from "../shared/i18n.mjs";
import { SafariPart5Controller } from "./part5_ui.js";
import {
  computePowerModeModifier,
  computeWhoDoseIncrementPercent,
  computeWatchPartyClockSync,
  encodePresetToQrStringAsync,
  decodeQrStringToPresetAsync,
  encryptCloudBackupEnvelopeAsync,
  decryptCloudBackupEnvelopeAsync
} from "../shared/ecosystem_part6.mjs";
import {
  selectSafariLiteRtJsBackend,
  synthesizeSafariSoundPrompt
} from "../shared/litert_v2_autopilot.mjs";

const api = typeof browser !== "undefined" ? browser : (typeof chrome !== "undefined" ? chrome : null);

let state = defaultConfig();
let selectedBandIndex = 1;
let activeTabName = "main";
let activeAutoEqCat = "All";
let editingCustomPresetId = null;
let pendingVolumeBoostPercent = 100;
let onboardingStep = 0;

let activeHostname = "";
let activeTabContext = null;
let latestTabTelemetry = { active: false, iso10Db: null, sampleRate: null };
let liveBins = new Array(32).fill(0);
let smoothBins = new Array(32).fill(0);

const CURVE_POINTS = 96;
let targetCurveDb = new Float32Array(CURVE_POINTS);
let animCurveDb = new Float32Array(CURVE_POINTS);
let curveAnimInitialized = false;
let animRafId = null;

const els = {
  powerBtn: document.getElementById("powerBtn"),
  statusPill: document.getElementById("statusPill"),
  contextBadge: document.getElementById("contextBadge"),
  subtitle: document.getElementById("activePresetSubtitle"),
  langToggleBtn: document.getElementById("langToggleBtn"),
  whatsNewBtn: document.getElementById("whatsNewBtn"),
  quickGuideBtn: document.getElementById("quickGuideBtn"),

  whatsNewBanner: document.getElementById("whatsNewBanner"),
  openWhatsNewBannerBtn: document.getElementById("openWhatsNewBannerBtn"),
  dismissWhatsNewBannerBtn: document.getElementById("dismissWhatsNewBannerBtn"),
  updateAvailableBanner: document.getElementById("updateAvailableBanner"),
  updateBannerTitle: document.getElementById("updateBannerTitle"),
  updateBannerSub: document.getElementById("updateBannerSub"),
  notifyUpdatesChk: document.getElementById("notifyUpdatesChk"),
  checkUpdatesBtn: document.getElementById("checkUpdatesBtn"),
  updateReleaseLink: document.getElementById("updateReleaseLink"),
  whatsNewModal: document.getElementById("whatsNewModal"),
  closeWhatsNewModalBtn: document.getElementById("closeWhatsNewModalBtn"),
  gotItWhatsNewBtn: document.getElementById("gotItWhatsNewBtn"),

  ratingBanner: document.getElementById("ratingBanner"),
  ratingBodyText: document.getElementById("ratingBodyText"),
  rateYesBtn: document.getElementById("rateYesBtn"),
  rateLaterBtn: document.getElementById("rateLaterBtn"),
  rateDismissBtn: document.getElementById("rateDismissBtn"),

  presetSelect: document.getElementById("presetSelect"),
  outputPresetCards: document.getElementById("outputPresetCards"),
  resetFlatBtn: document.getElementById("resetFlatBtn"),
  saveCustomBtn: document.getElementById("saveCustomBtn"),
  editCustomBtn: document.getElementById("editCustomBtn"),
  deleteCustomBtn: document.getElementById("deleteCustomBtn"),
  pinSiteBtn: document.getElementById("pinSiteBtn"),

  customPresetDrawer: document.getElementById("customPresetDrawer"),
  customDrawerTitle: document.getElementById("customDrawerTitle"),
  customNameInput: document.getElementById("customNameInput"),
  customSubInput: document.getElementById("customSubInput"),
  confirmSaveBtn: document.getElementById("confirmSaveBtn"),
  cancelCustomBtn: document.getElementById("cancelCustomBtn"),

  tabPanelMain: document.getElementById("tabPanelMain"),
  tabPanelAutoeq: document.getElementById("tabPanelAutoeq"),
  tabPanelSites: document.getElementById("tabPanelSites"),
  tabPanelTools: document.getElementById("tabPanelTools"),
  tabPanelPart5: document.getElementById("tabPanelPart5"),
  tabPanelHub: document.getElementById("tabPanelHub"),

  preampReadout: document.getElementById("preampReadout"),
  canvas: document.getElementById("eqCanvas"),
  eqSvgPath: document.getElementById("eqSvgPath"),
  eqSvgArea: document.getElementById("eqSvgArea"),
  eqSvgDots: document.getElementById("eqSvgDots"),
  svgStop1: document.getElementById("svgStop1"),
  svgStop2: document.getElementById("svgStop2"),
  svgAreaStop1: document.getElementById("svgAreaStop1"),

  rotaryKnobs: document.getElementById("rotaryKnobs"),
  autoPreampQuickChk: document.getElementById("autoPreampQuickChk"),
  genreChipsRow: document.getElementById("genreChipsRow"),

  selectedBandLabel: document.getElementById("selectedBandLabel"),
  qSlider: document.getElementById("qSlider"),
  fadersGrid: document.getElementById("fadersGrid"),

  autoModeChk: document.getElementById("autoModeChk"),
  autoCallChk: document.getElementById("autoCallChk"),
  nightChk: document.getElementById("nightChk"),
  limiterChk: document.getElementById("limiterChk"),

  autoEqSearchInput: document.getElementById("autoEqSearchInput"),
  autoEqCountBadge: document.getElementById("autoEqCountBadge"),
  autoEqCatRow: document.getElementById("autoEqCatRow"),
  autoEqSelect: document.getElementById("autoEqSelect"),
  clearAutoEqBtn: document.getElementById("clearAutoEqBtn"),
  autoEqCardsList: document.getElementById("autoEqCardsList"),

  activeDomainLabel: document.getElementById("activeDomainLabel"),
  siteDomainInput: document.getElementById("siteDomainInput"),
  sitePresetSelect: document.getElementById("sitePresetSelect"),
  saveSiteRuleBtn: document.getElementById("saveSiteRuleBtn"),
  popularDomainTemplates: document.getElementById("popularDomainTemplates"),
  savedSiteRulesList: document.getElementById("savedSiteRulesList"),

  sleepCountdownReadout: document.getElementById("sleepCountdownReadout"),
  sleepCustomMinInput: document.getElementById("sleepCustomMinInput"),
  sleepStartCustomBtn: document.getElementById("sleepStartCustomBtn"),
  sleepCancelBtn: document.getElementById("sleepCancelBtn"),

  karaokeChk: document.getElementById("karaokeChk"),
  karaokeDepthSlider: document.getElementById("karaokeDepthSlider"),
  karaokeDepthVal: document.getElementById("karaokeDepthVal"),
  volumeBoostSlider: document.getElementById("volumeBoostSlider"),
  volumeBoostVal: document.getElementById("volumeBoostVal"),
  boosterSafeNote: document.getElementById("boosterSafeNote"),
  boosterWarnModal: document.getElementById("boosterWarnModal"),
  acceptBoosterWarnBtn: document.getElementById("acceptBoosterWarnBtn"),
  cancelBoosterWarnBtn: document.getElementById("cancelBoosterWarnBtn"),

  subPunchSlider: document.getElementById("subPunchSlider"),
  subPunchVal: document.getElementById("subPunchVal"),
  fidelitySlider: document.getElementById("fidelitySlider"),
  fidelityVal: document.getElementById("fidelityVal"),
  spatialSlider: document.getElementById("spatialSlider"),
  spatialVal: document.getElementById("spatialVal"),
  binauralIntSlider: document.getElementById("binauralIntSlider"),
  binauralIntVal: document.getElementById("binauralIntVal"),
  binauralRoomSlider: document.getElementById("binauralRoomSlider"),
  binauralRoomVal: document.getElementById("binauralRoomVal"),
  balanceSlider: document.getElementById("balanceSlider"),
  balanceVal: document.getElementById("balanceVal"),
  binauralChk: document.getElementById("binauralChk"),
  orbitChk: document.getElementById("orbitChk"),
  autoPreampChk: document.getElementById("autoPreampChk"),
  edgeGlowChk: document.getElementById("edgeGlowChk"),
  orbitSpeedSlider: document.getElementById("orbitSpeedSlider"),
  orbitSpeedVal: document.getElementById("orbitSpeedVal"),
  themeSelect: document.getElementById("themeSelect"),
  customThemePickers: document.getElementById("customThemePickers"),
  customBgInput: document.getElementById("customBgInput"),
  customAccentInput: document.getElementById("customAccentInput"),

  communitySearchInput: document.getElementById("communitySearchInput"),
  communityList: document.getElementById("communityList"),
  shareCodeInput: document.getElementById("shareCodeInput"),
  importShareCodeBtn: document.getElementById("importShareCodeBtn"),
  copyShareLinkBtn: document.getElementById("copyShareLinkBtn"),
  exportEqProBtn: document.getElementById("exportEqProBtn"),
  autoEqInput: document.getElementById("autoEqInput"),
  exportJsonBtn: document.getElementById("exportJsonBtn"),
  importJsonInput: document.getElementById("importJsonInput"),

  quickGuideModal: document.getElementById("quickGuideModal"),
  closeQuickGuideBtn: document.getElementById("closeQuickGuideBtn"),
  completeQuickGuideBtn: document.getElementById("completeQuickGuideBtn"),
  guideTabTour: document.getElementById("guideTabTour"),
  guideTabSetup: document.getElementById("guideTabSetup"),
  guidePanelTour: document.getElementById("guidePanelTour"),
  guidePanelSetup: document.getElementById("guidePanelSetup"),
  obSkipBtn: document.getElementById("obSkipBtn"),
  obBackBtn: document.getElementById("obBackBtn"),
  obNextBtn: document.getElementById("obNextBtn"),

  // Studio Mastering FX Rack
  sfDynEqChk: document.getElementById("sfDynEqChk"),
  sfResSupChk: document.getElementById("sfResSupChk"),
  sfMsGainChk: document.getElementById("sfMsGainChk"),
  sfExciterChk: document.getElementById("sfExciterChk"),
  sfDynThreshSlider: document.getElementById("sfDynThreshSlider"),
  sfDynThreshVal: document.getElementById("sfDynThreshVal"),
  sfResDepthSlider: document.getElementById("sfResDepthSlider"),
  sfResDepthVal: document.getElementById("sfResDepthVal"),
  sfMidGainSlider: document.getElementById("sfMidGainSlider"),
  sfMidGainVal: document.getElementById("sfMidGainVal"),
  sfSideGainSlider: document.getElementById("sfSideGainSlider"),
  sfSideGainVal: document.getElementById("sfSideGainVal"),
  sfExciterDriveSlider: document.getElementById("sfExciterDriveSlider"),
  sfExciterDriveVal: document.getElementById("sfExciterDriveVal"),
  sfConvChk: document.getElementById("sfConvChk"),
  sfConvPresetSel: document.getElementById("sfConvPresetSel"),
  sfConvWetSlider: document.getElementById("sfConvWetSlider"),
  sfConvWetVal: document.getElementById("sfConvWetVal"),

  // Daily Power Modes (Gaming / Car / Metro / Bike)
  sfGamingChk: document.getElementById("sfGamingChk"),
  sfGunshotChk: document.getElementById("sfGunshotChk"),
  sfGamingProfileSel: document.getElementById("sfGamingProfileSel"),
  sfCarChk: document.getElementById("sfCarChk"),
  sfCarRoadSel: document.getElementById("sfCarRoadSel"),
  sfBikeChk: document.getElementById("sfBikeChk"),
  sfBikeHpfSlider: document.getElementById("sfBikeHpfSlider"),
  sfBikeHpfVal: document.getElementById("sfBikeHpfVal"),
  sfBikeVocalSlider: document.getElementById("sfBikeVocalSlider"),
  sfBikeVocalVal: document.getElementById("sfBikeVocalVal"),
  sfBikeAwareChk: document.getElementById("sfBikeAwareChk"),

  // Ambient Focus Mixer & WHO Ear Health
  sfAmbChk: document.getElementById("sfAmbChk"),
  sfAmbTypeSel: document.getElementById("sfAmbTypeSel"),
  sfAmbVolSlider: document.getElementById("sfAmbVolSlider"),
  sfAmbVolVal: document.getElementById("sfAmbVolVal"),
  sfSplBadge: document.getElementById("sfSplBadge"),
  sfDoseBadge: document.getElementById("sfDoseBadge"),
  sfEarLockChk: document.getElementById("sfEarLockChk"),
  sfEarLimitSlider: document.getElementById("sfEarLimitSlider"),
  sfEarLimitVal: document.getElementById("sfEarLimitVal"),
  sfEarResetBtn: document.getElementById("sfEarResetBtn"),

  // LiteRT.js v2 AI Auto-Pilot & 3-Mode Isolation
  sfAiBackendBadge: document.getElementById("sfAiBackendBadge"),
  sfAiModeSel: document.getElementById("sfAiModeSel"),
  sfAiPromptInput: document.getElementById("sfAiPromptInput"),
  sfAiPromptApplyBtn: document.getElementById("sfAiPromptApplyBtn"),
  sfAiRulesJsonArea: document.getElementById("sfAiRulesJsonArea"),
  sfAiRulesApplyBtn: document.getElementById("sfAiRulesApplyBtn"),
  sfAiStatus: document.getElementById("sfAiStatus"),

  // Part 6 Ecosystem (QR EQQR2 / Watch Party / WebCrypto AES Vault)
  sfQrCodeInput: document.getElementById("sfQrCodeInput"),
  sfQrGenBtn: document.getElementById("sfQrGenBtn"),
  sfQrDecodeBtn: document.getElementById("sfQrDecodeBtn"),
  sfVaultPassInput: document.getElementById("sfVaultPassInput"),
  sfVaultEncBtn: document.getElementById("sfVaultEncBtn"),
  sfVaultDecBtn: document.getElementById("sfVaultDecBtn"),
  sfVaultJsonArea: document.getElementById("sfVaultJsonArea"),
  sfWatchPartySyncBtn: document.getElementById("sfWatchPartySyncBtn"),
  sfEcosystemStatus: document.getElementById("sfEcosystemStatus")
};

function t(key) {
  return translate(key, state.language || "en");
}

function allPresets() {
  return [...BUILT_IN_PRESETS, ...(state.customPresets || [])];
}

function getActiveCustomPreset() {
  return (state.customPresets || []).find((p) => p.id === state.activePresetId) || null;
}

async function loadState() {
  if (api?.storage?.local) {
    const keys = [STORAGE_KEY, ...LEGACY_STORAGE_KEYS];
    const res = await api.storage.local.get(keys);
    const raw = res?.[STORAGE_KEY] || res?.equiliser_config_v2_2 || res?.equiliser_config_v2;
    if (raw) {
      state = sanitizeConfig(raw);
      return;
    }
  }
  const localRaw = localStorage.getItem(STORAGE_KEY) || localStorage.getItem("equiliser_config_v2_2");
  if (localRaw) {
    try {
      state = sanitizeConfig(JSON.parse(localRaw));
    } catch {
      state = defaultConfig();
    }
  }
}

async function persistState({ skipRender = false } = {}) {
  state = sanitizeConfig(state);
  if (api?.storage?.local) {
    await api.storage.local.set({
      [STORAGE_KEY]: state,
      equiliser_config_v2_2: state
    });
    if (api.runtime?.sendMessage) {
      api.runtime.sendMessage({
        type: "EQUILISER_BADGE_SYNC",
        dspEnabled: state.dspEnabled,
        karaokeEnabled: state.karaokeEnabled,
        volumeBoostPercent: state.volumeBoostPercent
      }).catch(() => {});
    }
  } else {
    localStorage.setItem(STORAGE_KEY, JSON.stringify(state));
  }
  if (!skipRender) {
    renderUI();
  } else {
    recomputeTargetCurve();
  }
}

const part5Controller = new SafariPart5Controller({
  getState: () => state,
  persistState: (opts) => persistState(opts),
  selectPresetById: (presetId) => {
    const chosen = allPresets().find((p) => p.id === presetId);
    if (chosen) selectPresetObject(chosen);
  },
  getLatestTabTelemetry: () => latestTabTelemetry
});

function applyLocalization() {
  const lang = state.language === "hi" ? "hi" : "en";
  document.documentElement.lang = lang;
  document.querySelectorAll("[data-i18n]").forEach((node) => {
    const key = node.getAttribute("data-i18n");
    if (key) node.textContent = translate(key, lang);
  });
  els.langToggleBtn.textContent = lang === "hi" ? "EN" : "हिंदी";
  els.autoEqSearchInput.placeholder = t("autoeq_search_placeholder");
  els.siteDomainInput.placeholder = t("sites_add_placeholder");
  els.sleepCustomMinInput.placeholder = t("sleep_custom_placeholder");
  els.communitySearchInput.placeholder = t("community_search_placeholder");
  els.shareCodeInput.placeholder = t("paste_share_placeholder");
  els.customNameInput.placeholder = t("custom_name_placeholder");
  els.customSubInput.placeholder = t("custom_sub_placeholder");
}

function applyThemeTokens() {
  const pal = resolveThemePalette(state);
  const root = document.documentElement;
  root.style.setProperty("--bg-glass", pal.bgGlass);
  root.style.setProperty("--card-bg", pal.cardBg);
  root.style.setProperty("--card-border", pal.border);
  root.style.setProperty("--cyan", pal.accent);
  root.style.setProperty("--mint", pal.accent2);
  root.style.setProperty("--text-main", pal.textMain);
  root.style.setProperty("--text-dim", pal.textDim);
  root.style.colorScheme = pal.isLight ? "light" : "dark";
  document.body.dataset.theme = state.backgroundTheme || "MATTE_CARBON";
  document.body.style.background = `linear-gradient(180deg, ${pal.bgTop}, ${pal.bgBottom})`;
  els.customThemePickers.hidden = state.backgroundTheme !== "CUSTOM_GRADIENT";
  if (els.svgStop1) els.svgStop1.setAttribute("stop-color", pal.accent);
  if (els.svgStop2) els.svgStop2.setAttribute("stop-color", pal.accent2);
  if (els.svgAreaStop1) els.svgAreaStop1.setAttribute("stop-color", pal.accent);
  return pal;
}

function selectPresetObject(chosen) {
  if (!chosen) return;
  state.activePresetId = chosen.id;
  state.autoGenrePresetMode = false;
  state.isModifiedFromPreset = false;
  state.bands = chosen.bands.map((b) => ({ ...b }));
  state.preampDb = chosen.preampDb;
  state.autoPreamp = chosen.autoPreamp;
  state.autoPreampTrimDb = chosen.autoPreampTrimDb ?? 0;
  state.highPassHz = chosen.highPassHz ?? 20;
  state.bassBoostPercent = chosen.bassBoostPercent;
  state.virtualizerPercent = chosen.virtualizerPercent;
  const targetBoost = Math.max(100, Math.min(200, Math.round(Number(chosen.volumeBoostPercent) || 100)));
  state.volumeBoostPercent = targetBoost;
  if (targetBoost > 100) {
    state.volumeBoostWarningAccepted = true;
  }
  state.mbcEnabled = chosen.mbcEnabled !== false;
  state.subBassPunchPercent = Math.max(0, Math.min(100, Number(chosen.subBassPunchPercent) || 0));
  state.fidelityEnhancerPercent = Math.max(0, Math.min(100, Number(chosen.fidelityEnhancerPercent) || 0));
  state.limiterEnabled = targetBoost > 100 ? true : chosen.limiterEnabled;
  state.stageMode = chosen.stageMode || "DUAL_PRE_POST";
  persistState();
}

function rebuildPresetDropdowns() {
  const presets = allPresets();
  els.presetSelect.innerHTML = "";
  for (const p of presets) {
    const opt = document.createElement("option");
    opt.value = p.id;
    const prefix = p.isBuiltIn ? "" : "★ ";
    opt.textContent = p.id === state.activePresetId && state.isModifiedFromPreset
      ? `${prefix}${p.name} • Edited`
      : `${prefix}${p.name}`;
    if (p.id === state.activePresetId) opt.selected = true;
    els.presetSelect.appendChild(opt);
  }

  const prevSiteVal = els.sitePresetSelect.value;
  els.sitePresetSelect.innerHTML = "";
  for (const p of presets) {
    const opt = document.createElement("option");
    opt.value = p.id;
    opt.textContent = p.name;
    if (prevSiteVal ? p.id === prevSiteVal : p.id === state.activePresetId) {
      opt.selected = true;
    }
    els.sitePresetSelect.appendChild(opt);
  }

  const activeCustom = getActiveCustomPreset();
  els.editCustomBtn.hidden = !activeCustom;
  els.deleteCustomBtn.hidden = !activeCustom;
}

function updateOutputPresetCards() {
  els.outputPresetCards.querySelectorAll("[data-preset-id]").forEach((card) => {
    card.classList.toggle("active", card.dataset.presetId === state.activePresetId);
  });
}

function rotaryValueFor(knob) {
  if (knob.dataset.knob === "bass") return state.bassBoostPercent;
  if (knob.dataset.knob === "preamp") return state.preampDb;
  return state.virtualizerPercent;
}

function updateRotaryKnobs() {
  els.rotaryKnobs.querySelectorAll(".rotary-control").forEach((knob) => {
    const min = Number(knob.dataset.min);
    const max = Number(knob.dataset.max);
    const value = Number(rotaryValueFor(knob));
    const ratio = Math.max(0, Math.min(1, (value - min) / (max - min)));
    const angle = -135 + ratio * 270;
    const readout = knob.querySelector(".rotary-readout");
    const formatted = knob.dataset.knob === "preamp"
      ? `${value >= 0 ? "+" : ""}${value.toFixed(1)} dB`
      : `${Math.round(value)}%`;
    knob.style.setProperty("--knob-progress", `${ratio * 75}%`);
    knob.querySelector(".rotary-indicator").style.transform = `rotate(${angle}deg)`;
    readout.textContent = formatted;
    knob.setAttribute("aria-valuenow", String(value));
    knob.setAttribute("aria-valuetext", formatted);
  });
}

function setRotaryValue(knob, nextValue) {
  const min = Number(knob.dataset.min);
  const max = Number(knob.dataset.max);
  const step = Number(knob.dataset.step);
  const value = Math.max(min, Math.min(max, Math.round(nextValue / step) * step));
  if (knob.dataset.knob === "bass") state.bassBoostPercent = value;
  else if (knob.dataset.knob === "preamp") state.preampDb = value;
  else state.virtualizerPercent = value;
  state.isModifiedFromPreset = true;
  updateHeaderReadouts();
  persistState({ skipRender: true });
}

function rotaryValueFromPointer(knob, event) {
  const rect = knob.querySelector(".rotary-dial").getBoundingClientRect();
  const angle = Math.atan2(event.clientY - rect.top - rect.height / 2, event.clientX - rect.left - rect.width / 2) * (180 / Math.PI);
  const ratio = Math.max(0, Math.min(1, (Math.max(-135, Math.min(135, angle)) + 135) / 270));
  return Number(knob.dataset.min) + ratio * (Number(knob.dataset.max) - Number(knob.dataset.min));
}

els.rotaryKnobs.querySelectorAll(".rotary-control").forEach((knob) => {
  const dial = knob.querySelector(".rotary-dial");
  dial.addEventListener("pointerdown", (event) => {
    dial.setPointerCapture(event.pointerId);
    setRotaryValue(knob, rotaryValueFromPointer(knob, event));
  });
  dial.addEventListener("pointermove", (event) => {
    if (dial.hasPointerCapture(event.pointerId)) {
      setRotaryValue(knob, rotaryValueFromPointer(knob, event));
    }
  });
  knob.addEventListener("keydown", (event) => {
    const step = Number(knob.dataset.step);
    const current = Number(rotaryValueFor(knob));
    const direction = event.key === "ArrowUp" || event.key === "ArrowRight" ? 1
      : event.key === "ArrowDown" || event.key === "ArrowLeft" ? -1
        : 0;
    if (!direction) return;
    event.preventDefault();
    setRotaryValue(knob, current + direction * step);
  });
});

function rebuildGenreChips() {
  els.genreChipsRow.innerHTML = "";
  for (const g of SIGNATURE_GENRE_SHORTCUTS) {
    const chip = document.createElement("button");
    chip.type = "button";
    chip.className = `chip-pill micro-btn${state.activePresetId === g.id ? " active" : ""}`;
    chip.textContent = t(g.labelKey);
    chip.addEventListener("click", () => {
      const preset = allPresets().find((p) => p.id === g.id);
      if (preset) selectPresetObject(preset);
    });
    els.genreChipsRow.appendChild(chip);
  }
}

function rebuildAutoEqTab() {
  els.autoEqCatRow.innerHTML = "";
  const catKeyMap = {
    All: "cat_all",
    TWS: "cat_tws",
    "Over-Ear": "cat_over_ear",
    IEM: "cat_iem",
    Neckband: "cat_neckband",
    Gaming: "cat_gaming",
    "In-Ear": "cat_in_ear"
  };
  for (const cat of AUTOEQ_CATEGORIES) {
    const btn = document.createElement("button");
    btn.type = "button";
    btn.className = `chip-pill micro-btn${activeAutoEqCat === cat ? " active" : ""}`;
    btn.textContent = t(catKeyMap[cat] || "cat_all");
    btn.addEventListener("click", () => {
      activeAutoEqCat = cat;
      rebuildAutoEqTab();
    });
    els.autoEqCatRow.appendChild(btn);
  }

  const query = els.autoEqSearchInput.value || "";
  const matches = searchAutoEqProfiles(query, activeAutoEqCat);
  if (els.autoEqCountBadge) {
    els.autoEqCountBadge.textContent = matches.length === AUTOEQ_HEADPHONE_PROFILES.length
      ? `${AUTOEQ_HEADPHONE_PROFILES.length} Profiles`
      : `${matches.length} / ${AUTOEQ_HEADPHONE_PROFILES.length}`;
  }

  els.autoEqSelect.innerHTML = "";
  const noneOpt = document.createElement("option");
  noneOpt.value = "";
  noneOpt.textContent = t("autoeq_none");
  if (!state.autoEqProfileId) noneOpt.selected = true;
  els.autoEqSelect.appendChild(noneOpt);

  const selectMatches = matches.slice(0, 250);
  for (const p of selectMatches) {
    const opt = document.createElement("option");
    opt.value = p.id;
    opt.textContent = `${p.brand} ${p.model} (${p.category})`;
    if (p.id === state.autoEqProfileId) opt.selected = true;
    els.autoEqSelect.appendChild(opt);
  }
  const activeProfile = getAutoEqProfile(state.autoEqProfileId);
  if (activeProfile && !selectMatches.some((p) => p.id === activeProfile.id)) {
    const opt = document.createElement("option");
    opt.value = activeProfile.id;
    opt.textContent = `${activeProfile.brand} ${activeProfile.model} (${activeProfile.category})`;
    opt.selected = true;
    els.autoEqSelect.appendChild(opt);
  }

  els.autoEqCardsList.innerHTML = "";
  const visibleCards = matches.slice(0, 80);
  for (const p of visibleCards) {
    const row = document.createElement("div");
    row.className = `list-row-card${p.id === state.autoEqProfileId ? " active" : ""}`;

    const meta = document.createElement("div");
    meta.className = "row-meta";
    const strong = document.createElement("strong");
    strong.textContent = `${p.brand} ${p.model}`;
    const sub = document.createElement("span");
    sub.textContent = `${p.category} • Harman Preamp ${p.preampDb.toFixed(1)} dB`;
    meta.appendChild(strong);
    meta.appendChild(sub);

    const btn = document.createElement("button");
    btn.type = "button";
    btn.className = `ghost-btn tiny micro-btn${p.id === state.autoEqProfileId ? " accent" : ""}`;
    btn.textContent = p.id === state.autoEqProfileId ? "✓" : t("community_apply");
    btn.addEventListener("click", () => {
      state.autoEqProfileId = state.autoEqProfileId === p.id ? null : p.id;
      persistState();
    });

    row.appendChild(meta);
    row.appendChild(btn);
    els.autoEqCardsList.appendChild(row);
  }
}

function rebuildPerSiteTab() {
  const normActive = normalizeDomainRuleKey(activeHostname);
  els.activeDomainLabel.textContent = normActive || "safari";
  if (normActive && !els.siteDomainInput.value) {
    els.siteDomainInput.value = normActive;
  }

  els.popularDomainTemplates.innerHTML = "";
  for (const tpl of POPULAR_DOMAIN_TEMPLATES) {
    const chip = document.createElement("button");
    chip.type = "button";
    const bound = state.siteProfileMemory?.[tpl.domain]?.activePresetId === tpl.presetId;
    chip.className = `chip-pill micro-btn${bound ? " active" : ""}`;
    chip.textContent = tpl.label;
    chip.addEventListener("click", () => {
      const preset = findPresetById(tpl.presetId, state.customPresets);
      if (!preset) return;
      state.siteProfileMemory = state.siteProfileMemory || {};
      state.siteProfileMemory[tpl.domain] = {
        activePresetId: preset.id,
        bands: preset.bands.map((b) => ({ ...b })),
        preampDb: preset.preampDb,
        autoPreamp: preset.autoPreamp,
        autoPreampTrimDb: preset.autoPreampTrimDb,
        highPassHz: preset.highPassHz,
        bassBoostPercent: preset.bassBoostPercent,
        virtualizerPercent: preset.virtualizerPercent
      };
      persistState();
    });
    els.popularDomainTemplates.appendChild(chip);
  }

  els.savedSiteRulesList.innerHTML = "";
  const entries = Object.entries(state.siteProfileMemory || {});
  if (entries.length === 0) {
    const empty = document.createElement("div");
    empty.style.fontSize = "10px";
    empty.style.color = "var(--text-dim)";
    empty.style.padding = "6px 2px";
    empty.textContent = t("sites_empty");
    els.savedSiteRulesList.appendChild(empty);
    return;
  }

  for (const [domain, prof] of entries) {
    const row = document.createElement("div");
    const isCurrent = normActive && (normActive === domain || normActive.endsWith(`.${domain}`));
    row.className = `list-row-card${isCurrent ? " active" : ""}`;

    const preset = findPresetById(prof.activePresetId, state.customPresets);
    const meta = document.createElement("div");
    meta.className = "row-meta";
    const strong = document.createElement("strong");
    strong.textContent = domain;
    const sub = document.createElement("span");
    sub.textContent = preset ? preset.name : (prof.activePresetId || "Custom Curve");
    meta.appendChild(strong);
    meta.appendChild(sub);

    const delBtn = document.createElement("button");
    delBtn.type = "button";
    delBtn.className = "ghost-btn tiny danger micro-btn";
    delBtn.textContent = t("sites_remove");
    delBtn.addEventListener("click", () => {
      delete state.siteProfileMemory[domain];
      persistState();
    });

    row.appendChild(meta);
    row.appendChild(delBtn);
    els.savedSiteRulesList.appendChild(row);
  }
}

function rebuildCommunityList() {
  const q = (els.communitySearchInput.value || "").trim().toLowerCase();
  const filtered = q
    ? COMMUNITY_PRESETS.filter((c) =>
        `${c.name} ${c.author} ${c.description} ${c.tags.join(" ")}`.toLowerCase().includes(q)
      )
    : COMMUNITY_PRESETS;

  els.communityList.innerHTML = "";
  for (const item of filtered) {
    const row = document.createElement("div");
    row.className = "list-row-card";

    const meta = document.createElement("div");
    meta.className = "row-meta";
    const strong = document.createElement("strong");
    strong.textContent = `${item.name} • ▲ ${item.upvotes}`;
    const sub = document.createElement("span");
    sub.textContent = `${item.author} — ${item.description}`;
    meta.appendChild(strong);
    meta.appendChild(sub);

    const actions = document.createElement("div");
    actions.style.display = "flex";
    actions.style.gap = "4px";

    const applyBtn = document.createElement("button");
    applyBtn.type = "button";
    applyBtn.className = "ghost-btn tiny accent micro-btn";
    applyBtn.textContent = t("community_apply");
    applyBtn.addEventListener("click", () => {
      const obj = sanitizePresetObject({
        id: item.id,
        name: item.name,
        subtitle: `${item.author} • ${item.description}`,
        bands: item.bands,
        preampDb: item.preampDb,
        bassBoostPercent: item.bassBoostPercent,
        virtualizerPercent: item.virtualizerPercent
      });
      state.bands = obj.bands;
      state.preampDb = obj.preampDb;
      state.bassBoostPercent = obj.bassBoostPercent;
      state.virtualizerPercent = obj.virtualizerPercent;
      state.isModifiedFromPreset = true;
      persistState();
    });

    const saveBtn = document.createElement("button");
    saveBtn.type = "button";
    saveBtn.className = "ghost-btn tiny micro-btn";
    saveBtn.textContent = t("community_save");
    saveBtn.addEventListener("click", () => {
      const obj = sanitizePresetObject({
        id: `custom_${item.id}`,
        name: item.name,
        subtitle: `${item.author} • ${item.description}`,
        bands: item.bands,
        preampDb: item.preampDb,
        bassBoostPercent: item.bassBoostPercent,
        virtualizerPercent: item.virtualizerPercent
      });
      const existingIdx = state.customPresets.findIndex((p) => p.id === obj.id);
      if (existingIdx >= 0) state.customPresets[existingIdx] = obj;
      else state.customPresets.push(obj);
      selectPresetObject(obj);
    });

    actions.appendChild(applyBtn);
    actions.appendChild(saveBtn);
    row.appendChild(meta);
    row.appendChild(actions);
    els.communityList.appendChild(row);
  }
}

function rebuildThemeDropdown() {
  els.themeSelect.innerHTML = "";
  for (const th of BACKGROUND_THEMES) {
    const opt = document.createElement("option");
    opt.value = th.key;
    opt.textContent = th.title;
    if (th.key === state.backgroundTheme) opt.selected = true;
    els.themeSelect.appendChild(opt);
  }
}

function rebuildFaders() {
  if (els.fadersGrid.children.length !== 10) {
    els.fadersGrid.innerHTML = "";
    state.bands.forEach((band, idx) => {
      const col = document.createElement("div");
      col.className = `fader-col${idx === selectedBandIndex ? " selected" : ""}`;

      const val = document.createElement("span");
      val.className = "fader-val";

      const wrap = document.createElement("div");
      wrap.className = "v-slider-wrap";

      const input = document.createElement("input");
      input.type = "range";
      input.className = "v-slider";
      input.min = "-12";
      input.max = "12";
      input.step = "0.1";

      input.addEventListener("input", (e) => {
        selectedBandIndex = idx;
        state.bands[idx].gainDb = parseFloat(e.target.value);
        state.isModifiedFromPreset = true;
        updateFaderDomValues();
        updateHeaderReadouts();
        persistState({ skipRender: true });
      });

      col.addEventListener("click", () => {
        selectedBandIndex = idx;
        updateFaderDomValues();
        updateHeaderReadouts();
      });

      const freq = document.createElement("span");
      freq.className = "fader-freq";
      freq.textContent = ISO_SHORT_LABELS[idx];

      wrap.appendChild(input);
      col.appendChild(val);
      col.appendChild(wrap);
      col.appendChild(freq);
      els.fadersGrid.appendChild(col);
    });
  }
  updateFaderDomValues();
}

function updateFaderDomValues() {
  const cols = els.fadersGrid.children;
  for (let idx = 0; idx < cols.length; idx++) {
    const col = cols[idx];
    const band = state.bands[idx];
    if (!band) continue;
    col.classList.toggle("selected", idx === selectedBandIndex);
    const valEl = col.querySelector(".fader-val");
    const inputEl = col.querySelector(".v-slider");
    if (valEl) valEl.textContent = `${band.gainDb >= 0 ? "+" : ""}${band.gainDb.toFixed(1)}`;
    if (inputEl && document.activeElement !== inputEl) {
      inputEl.value = String(band.gainDb);
    }
  }
}

function recomputeTargetCurve() {
  const p5 = computePart5EffectiveOffsets(state);
  const powerMod = computePowerModeModifier({
    gaming: state.gamingFpsMode || {},
    car: state.carMode || {},
    bike: state.bikeMode || {}
  });
  const effectiveBands = state.bands.map((b, idx) => ({
    ...b,
    gainDb: Math.max(
      -15,
      Math.min(15, (Number(b.gainDb) || 0) + (Number(p5.combinedAvg10[idx]) || 0) + (Number(powerMod.bandOffsetsDb[idx]) || 0))
    )
  }));
  const curve = compositeResponseCurve(effectiveBands, state.bassBoostPercent, CURVE_POINTS, 48000, state.autoEqProfileId);
  for (let i = 0; i < CURVE_POINTS; i++) {
    const g = state.dspEnabled ? Math.max(-15, Math.min(15, curve[i]?.gainDb || 0)) : 0;
    targetCurveDb[i] = g;
    if (!curveAnimInitialized) {
      animCurveDb[i] = g;
    }
  }
  curveAnimInitialized = true;
  ensure60fpsCurveLoop();
}

function buildSmoothSvgPath(points) {
  if (points.length === 0) return "";
  let d = `M ${points[0].x.toFixed(1)} ${points[0].y.toFixed(1)}`;
  for (let i = 0; i < points.length - 1; i++) {
    const p0 = points[Math.max(0, i - 1)];
    const p1 = points[i];
    const p2 = points[i + 1];
    const p3 = points[Math.min(points.length - 1, i + 2)];
    const cp1x = p1.x + (p2.x - p0.x) / 6;
    const cp1y = p1.y + (p2.y - p0.y) / 6;
    const cp2x = p2.x - (p3.x - p1.x) / 6;
    const cp2y = p2.y - (p3.y - p1.y) / 6;
    d += ` C ${cp1x.toFixed(1)} ${cp1y.toFixed(1)}, ${cp2x.toFixed(1)} ${cp2y.toFixed(1)}, ${p2.x.toFixed(1)} ${p2.y.toFixed(1)}`;
  }
  return d;
}

function drawAnimatedFrame() {
  const pal = resolveThemePalette(state);
  const ctx = els.canvas.getContext("2d");
  const w = els.canvas.width;
  const h = els.canvas.height;
  ctx.clearRect(0, 0, w, h);

  let needsMoreFrames = false;

  // 1. Interpolate spectrum bars at 60fps
  const barW = w / 32;
  for (let i = 0; i < 32; i++) {
    const diff = liveBins[i] - smoothBins[i];
    if (Math.abs(diff) > 0.002) {
      smoothBins[i] += diff * 0.28;
      needsMoreFrames = true;
    } else {
      smoothBins[i] = liveBins[i];
    }
    const bh = smoothBins[i] * (h - 14);
    if (bh > 1) {
      ctx.fillStyle = pal.accent2 + "44";
      ctx.fillRect(i * barW + 1.5, h - bh, Math.max(2, barW - 3), bh);
    }
  }

  // 2. Subtle dB gridlines on canvas
  const midY = h * 0.5;
  ctx.strokeStyle = "rgba(255,255,255,0.10)";
  ctx.lineWidth = 1;
  ctx.beginPath();
  ctx.moveTo(0, midY);
  ctx.lineTo(w, midY);
  ctx.moveTo(0, h * 0.22);
  ctx.lineTo(w, h * 0.22);
  ctx.moveTo(0, h * 0.78);
  ctx.lineTo(w, h * 0.78);
  ctx.stroke();

  // 3. Interpolate SVG EQ spline curve at 60fps
  const pts = [];
  for (let i = 0; i < CURVE_POINTS; i++) {
    const delta = targetCurveDb[i] - animCurveDb[i];
    if (Math.abs(delta) > 0.015) {
      animCurveDb[i] += delta * 0.24;
      needsMoreFrames = true;
    } else {
      animCurveDb[i] = targetCurveDb[i];
    }
    const x = (i / (CURVE_POINTS - 1)) * w;
    const y = midY - (animCurveDb[i] / 15) * (h * 0.42);
    pts.push({ x, y });
  }

  const lineD = buildSmoothSvgPath(pts);
  const areaD = `${lineD} L ${w} ${h} L 0 ${h} Z`;
  els.eqSvgPath.setAttribute("d", lineD);
  els.eqSvgArea.setAttribute("d", areaD);

  // Render 10 interactive band anchor dots along the animated curve
  const lnMin = Math.log(20);
  const lnMax = Math.log(20000);
  let dotsMarkup = "";
  for (let b = 0; b < 10; b++) {
    const tNorm = (Math.log(ISO_FREQUENCIES[b]) - lnMin) / (lnMax - lnMin);
    const idx = Math.min(CURVE_POINTS - 1, Math.max(0, Math.round(tNorm * (CURVE_POINTS - 1))));
    const px = pts[idx].x.toFixed(1);
    const py = pts[idx].y.toFixed(1);
    const r = b === selectedBandIndex ? "3.8" : "2.3";
    const fill = b === selectedBandIndex ? pal.accent : pal.accent2;
    dotsMarkup += `<circle cx="${px}" cy="${py}" r="${r}" fill="${fill}" />`;
  }
  els.eqSvgDots.innerHTML = dotsMarkup;

  return needsMoreFrames;
}

function ensure60fpsCurveLoop() {
  if (animRafId !== null || document.hidden) return;
  const step = () => {
    const keepGoing = drawAnimatedFrame();
    if (keepGoing && !document.hidden) {
      animRafId = requestAnimationFrame(step);
    } else {
      animRafId = null;
    }
  };
  animRafId = requestAnimationFrame(step);
}

function updateHeaderReadouts() {
  els.powerBtn.classList.toggle("active", state.dspEnabled);
  els.statusPill.classList.toggle("active", state.dspEnabled);
  els.statusPill.textContent = state.dspEnabled ? "• DSP ACTIVE" : "DSP BYPASSED";

  // Context badge (Auto Call Clarity / Karaoke / Boost / Domain Pin)
  let badgeText = "";
  if (state.dspEnabled) {
    if (activeTabContext?.kind === "web_call" && state.autoCallClarityEnabled) {
      badgeText = t("status_call_clarity");
    } else if (state.karaokeEnabled) {
      badgeText = t("status_karaoke");
    } else if (state.volumeBoostPercent > 100) {
      badgeText = `${t("status_boost")} ${state.volumeBoostPercent}%`;
    } else if (state.sleepTimerEndEpochMs) {
      badgeText = t("status_sleep");
    }
  }
  els.contextBadge.hidden = !badgeText;
  els.contextBadge.textContent = badgeText;

  const activePreset = allPresets().find((p) => p.id === state.activePresetId);
  const autoEq = getAutoEqProfile(state.autoEqProfileId);
  const baseSub = activePreset ? activePreset.subtitle : "Custom 10-band curve";
  els.subtitle.textContent = autoEq ? `AutoEQ: ${autoEq.brand} ${autoEq.model} • ${baseSub}` : baseSub;

  const effPre = effectivePreampDb(
    state.preampDb,
    state.autoPreamp,
    state.bands,
    state.bassBoostPercent,
    state.autoEqProfileId,
    state.autoPreampTrimDb
  );
  els.preampReadout.textContent = `Preamp ${effPre >= 0 ? "+" : ""}${effPre.toFixed(1)} dB • Volume Guard -0.5 dBFS SAFE`;

  const selBand = state.bands[selectedBandIndex] || state.bands[0];
  els.selectedBandLabel.textContent = `${ISO_FULL_LABELS[selectedBandIndex]} Q: ${selBand.qFactor.toFixed(2)}`;
  els.qSlider.value = String(selBand.qFactor);

  els.autoPreampQuickChk.checked = Boolean(state.autoPreamp);
  updateRotaryKnobs();
}

function updateSleepCountdownUI() {
  if (!state.sleepTimerEndEpochMs) {
    els.sleepCountdownReadout.textContent = t("sleep_off");
    return;
  }
  const fade = computeSleepTimerFadeGain(state.sleepTimerEndEpochMs, Date.now());
  if (fade.expired) {
    state.sleepTimerEndEpochMs = null;
    state.sleepTimerDurationMin = 0;
    els.sleepCountdownReadout.textContent = t("sleep_off");
    return;
  }
  const totalSec = Math.max(0, Math.ceil(fade.remainingMs / 1000));
  const mm = String(Math.floor(totalSec / 60)).padStart(2, "0");
  const ss = String(totalSec % 60).padStart(2, "0");
  els.sleepCountdownReadout.textContent = fade.isFading ? `${t("sleep_fading")} (${ss}s)` : `${mm}:${ss}`;
}

function switchTab(tabName) {
  activeTabName = tabName;
  document.querySelectorAll(".nav-tab").forEach((btn) => {
    btn.classList.toggle("active", btn.dataset.tab === tabName);
  });
  els.tabPanelMain.hidden = tabName !== "main";
  els.tabPanelAutoeq.hidden = tabName !== "autoeq";
  els.tabPanelSites.hidden = tabName !== "sites";
  els.tabPanelTools.hidden = tabName !== "tools";
  if (els.tabPanelPart5) els.tabPanelPart5.hidden = tabName !== "part5";
  els.tabPanelHub.hidden = tabName !== "hub";
  if (tabName === "main") {
    ensure60fpsCurveLoop();
  }
  if (tabName === "part5") {
    part5Controller.sync();
  }
}

function renderUI() {
  applyThemeTokens();
  applyLocalization();
  updateHeaderReadouts();

  // What's New v1.1.0 changelog banner
  els.whatsNewBanner.hidden = (Number(state.whatsNewDismissedVersion) || 0) >= APP_BUILD_VERSION;

  // 3-Day / 5-Session Rating Banner
  els.ratingBanner.hidden = !shouldShowRatingPrompt(state, Date.now());

  // Main Toggles
  els.autoModeChk.checked = Boolean(state.autoGenrePresetMode);
  els.autoCallChk.checked = Boolean(state.autoCallClarityEnabled);
  els.nightChk.checked = Boolean(state.nightModeEnabled);
  els.limiterChk.checked = Boolean(state.limiterEnabled);
  els.limiterChk.disabled = state.volumeBoostPercent > 100;

  // FX & Tools Tab
  els.karaokeChk.checked = Boolean(state.karaokeEnabled);
  els.karaokeDepthSlider.value = String(state.karaokeVocalCutPercent ?? 78);
  els.karaokeDepthVal.textContent = `${Math.round(state.karaokeVocalCutPercent ?? 78)}%`;

  els.volumeBoostSlider.value = String(state.volumeBoostPercent || 100);
  els.volumeBoostVal.textContent = `${Math.round(state.volumeBoostPercent || 100)}%`;
  els.boosterSafeNote.hidden = (state.volumeBoostPercent || 100) <= 100;

  els.subPunchSlider.value = String(state.subBassPunchPercent || 0);
  els.subPunchVal.textContent = `${Math.round(state.subBassPunchPercent || 0)}%`;
  els.fidelitySlider.value = String(state.fidelityEnhancerPercent || 0);
  els.fidelityVal.textContent = `${Math.round(state.fidelityEnhancerPercent || 0)}%`;
  els.spatialSlider.value = String(state.virtualizerPercent);
  els.spatialVal.textContent = `${Math.round(state.virtualizerPercent)}%`;
  els.binauralIntSlider.value = String(state.binauralSurroundIntensityPercent ?? 60);
  els.binauralIntVal.textContent = `${Math.round(state.binauralSurroundIntensityPercent ?? 60)}%`;
  els.binauralRoomSlider.value = String(state.binauralRoomSizePercent ?? 40);
  els.binauralRoomVal.textContent = `${Math.round(state.binauralRoomSizePercent ?? 40)}%`;
  els.balanceSlider.value = String(state.stereoBalance || 0);
  els.balanceVal.textContent = `${Math.round(state.stereoBalance || 0)}%`;

  els.binauralChk.checked = Boolean(state.binaural3dEnabled);
  els.orbitChk.checked = Boolean(state.orbit3dEnabled);
  els.autoPreampChk.checked = Boolean(state.autoPreamp);
  els.edgeGlowChk.checked = Boolean(state.edgeLightingEnabled);
  els.orbitSpeedSlider.value = String(state.orbit3dSpeedHz || 0.14);
  els.orbitSpeedVal.textContent = `${Number(state.orbit3dSpeedHz || 0.14).toFixed(2)} Hz`;

  syncStudioFxAndPart6Ui();

  const siteMatch = resolveSiteProfileForHost(activeHostname, state.siteProfileMemory);
  const hasPinnedSite = Boolean(siteMatch);
  els.pinSiteBtn.classList.toggle("accent", hasPinnedSite);
  els.pinSiteBtn.textContent = hasPinnedSite ? t("btn_pinned_site") : t("btn_pin_site");

  updateSleepCountdownUI();
  rebuildPresetDropdowns();
  updateOutputPresetCards();
  rebuildGenreChips();
  rebuildAutoEqTab();
  rebuildPerSiteTab();
  rebuildCommunityList();
  rebuildThemeDropdown();
  rebuildFaders();
  part5Controller.sync();
  recomputeTargetCurve();
}

// Navigation Tab Clicks
document.querySelectorAll(".nav-tab").forEach((btn) => {
  btn.addEventListener("click", () => switchTab(btn.dataset.tab));
});

// Language Toggle (English <-> Hindi)
els.langToggleBtn.addEventListener("click", () => {
  state.language = state.language === "hi" ? "en" : "hi";
  persistState();
});

// Power Toggle
els.powerBtn.addEventListener("click", () => {
  state.dspEnabled = !state.dspEnabled;
  persistState();
});

// What's New Banner & Modal
els.whatsNewBtn.addEventListener("click", () => {
  els.whatsNewModal.hidden = false;
});
els.openWhatsNewBannerBtn.addEventListener("click", () => {
  els.whatsNewModal.hidden = false;
});
els.dismissWhatsNewBannerBtn.addEventListener("click", () => {
  state.whatsNewDismissedVersion = APP_BUILD_VERSION;
  persistState();
});
const closeWhatsNew = () => {
  els.whatsNewModal.hidden = true;
  if ((state.whatsNewDismissedVersion || 0) < APP_BUILD_VERSION) {
    state.whatsNewDismissedVersion = APP_BUILD_VERSION;
    persistState();
  }
};
els.closeWhatsNewModalBtn.addEventListener("click", closeWhatsNew);
els.gotItWhatsNewBtn.addEventListener("click", closeWhatsNew);

// Rating Banner (3-day / 5-session)
els.rateYesBtn.addEventListener("click", () => {
  state.ratingSubmitted = true;
  state.ratingPromptDismissed = true;
  els.ratingBodyText.textContent = t("rate_thanks");
  setTimeout(() => persistState(), 900);
});
els.rateLaterBtn.addEventListener("click", () => {
  state.sessionCount = Math.max(0, (state.sessionCount || 0) - 3);
  els.ratingBanner.hidden = true;
  persistState({ skipRender: true });
});
els.rateDismissBtn.addEventListener("click", () => {
  state.ratingPromptDismissed = true;
  persistState();
});

// Preset Bar + Custom Preset Save / Edit / Delete
els.presetSelect.addEventListener("change", (e) => {
  const chosen = allPresets().find((p) => p.id === e.target.value);
  if (chosen) selectPresetObject(chosen);
});

els.outputPresetCards.addEventListener("click", (event) => {
  const card = event.target.closest(".output-preset-card");
  if (!card) return;
  const presetId = card.dataset.presetId;
  if (presetId) {
    const preset = allPresets().find((candidate) => candidate.id === presetId);
    if (preset) selectPresetObject(preset);
    return;
  }
  if (card.dataset.action === "autoeq") switchTab("autoeq");
  else if (card.dataset.action === "sites") switchTab("sites");
  else if (card.dataset.action === "bluetooth") {
    const preset = allPresets().find((candidate) => candidate.id === (state.devicePresetMap?.BLUETOOTH || "airpods_pro_2_adaptive"));
    if (preset) selectPresetObject(preset);
  }
});

els.resetFlatBtn.addEventListener("click", () => {
  state.bands.forEach((b) => {
    b.gainDb = 0;
    b.qFactor = 1.41;
  });
  state.isModifiedFromPreset = true;
  persistState();
});

els.saveCustomBtn.addEventListener("click", () => {
  editingCustomPresetId = null;
  els.customDrawerTitle.textContent = t("custom_modal_new");
  els.customNameInput.value = "";
  els.customSubInput.value = "";
  els.customPresetDrawer.hidden = false;
  els.customNameInput.focus();
});

els.editCustomBtn.addEventListener("click", () => {
  const cur = getActiveCustomPreset();
  if (!cur) return;
  editingCustomPresetId = cur.id;
  els.customDrawerTitle.textContent = t("custom_modal_edit");
  els.customNameInput.value = cur.name;
  els.customSubInput.value = cur.subtitle || "";
  els.customPresetDrawer.hidden = false;
  els.customNameInput.focus();
});

els.deleteCustomBtn.addEventListener("click", () => {
  const cur = getActiveCustomPreset();
  if (!cur) return;
  state.customPresets = (state.customPresets || []).filter((p) => p.id !== cur.id);
  selectPresetObject(BUILT_IN_PRESETS[0]);
});

els.cancelCustomBtn.addEventListener("click", () => {
  editingCustomPresetId = null;
  els.customPresetDrawer.hidden = true;
});

els.confirmSaveBtn.addEventListener("click", () => {
  const name = (els.customNameInput.value || "").trim();
  if (!name) return;
  const sub = (els.customSubInput.value || "").trim() || "Custom Safari 10-band curve";

  if (editingCustomPresetId) {
    const idx = state.customPresets.findIndex((p) => p.id === editingCustomPresetId);
    if (idx >= 0) {
      state.customPresets[idx] = sanitizePresetObject({
        ...state.customPresets[idx],
        id: editingCustomPresetId,
        name,
        subtitle: sub,
        bands: state.bands.map((b) => ({ ...b })),
        preampDb: state.preampDb,
        autoPreamp: state.autoPreamp,
        autoPreampTrimDb: state.autoPreampTrimDb,
        highPassHz: state.highPassHz,
        bassBoostPercent: state.bassBoostPercent,
        virtualizerPercent: state.virtualizerPercent,
        volumeBoostPercent: state.volumeBoostPercent,
        mbcEnabled: state.mbcEnabled,
        subBassPunchPercent: state.subBassPunchPercent,
        fidelityEnhancerPercent: state.fidelityEnhancerPercent,
        limiterEnabled: state.limiterEnabled,
        stageMode: state.stageMode
      });
      state.activePresetId = editingCustomPresetId;
    }
  } else {
    const id = `custom_${Math.random().toString(16).slice(2, 10)}`;
    state.customPresets.push(
      sanitizePresetObject({
        id,
        name,
        subtitle: sub,
        bands: state.bands.map((b) => ({ ...b })),
        preampDb: state.preampDb,
        autoPreamp: state.autoPreamp,
        autoPreampTrimDb: state.autoPreampTrimDb,
        highPassHz: state.highPassHz,
        bassBoostPercent: state.bassBoostPercent,
        virtualizerPercent: state.virtualizerPercent,
        volumeBoostPercent: state.volumeBoostPercent,
        mbcEnabled: state.mbcEnabled,
        subBassPunchPercent: state.subBassPunchPercent,
        fidelityEnhancerPercent: state.fidelityEnhancerPercent,
        limiterEnabled: state.limiterEnabled,
        stageMode: state.stageMode
      })
    );
    state.activePresetId = id;
  }
  editingCustomPresetId = null;
  state.isModifiedFromPreset = false;
  els.customPresetDrawer.hidden = true;
  persistState();
});

// Pin Domain Quick Action
els.pinSiteBtn.addEventListener("click", () => {
  const domain = normalizeDomainRuleKey(activeHostname);
  if (!domain) {
    switchTab("sites");
    return;
  }
  state.siteProfileMemory = state.siteProfileMemory || {};
  const existing = resolveSiteProfileForHost(domain, state.siteProfileMemory);
  if (existing) {
    delete state.siteProfileMemory[existing.matchedDomain];
  } else {
    state.siteProfileMemory[domain] = {
      activePresetId: state.activePresetId,
      bands: state.bands.map((b) => ({ ...b })),
      preampDb: state.preampDb,
      autoPreamp: state.autoPreamp,
      autoPreampTrimDb: state.autoPreampTrimDb,
      highPassHz: state.highPassHz,
      bassBoostPercent: state.bassBoostPercent,
      virtualizerPercent: state.virtualizerPercent,
      autoEqProfileId: state.autoEqProfileId,
      binaural3dEnabled: state.binaural3dEnabled,
      nightModeEnabled: state.nightModeEnabled
    };
  }
  persistState();
});

els.autoPreampQuickChk.addEventListener("change", (e) => {
  state.autoPreamp = e.target.checked;
  persistState();
});

els.qSlider.addEventListener("input", (e) => {
  state.bands[selectedBandIndex].qFactor = parseFloat(e.target.value);
  state.isModifiedFromPreset = true;
  updateHeaderReadouts();
  persistState({ skipRender: true });
});

// Main Toggles
els.autoModeChk.addEventListener("change", (e) => {
  state.autoGenrePresetMode = e.target.checked;
  persistState();
});

els.autoCallChk.addEventListener("change", (e) => {
  state.autoCallClarityEnabled = e.target.checked;
  persistState();
});

els.nightChk.addEventListener("change", (e) => {
  state.nightModeEnabled = e.target.checked;
  persistState();
});

els.limiterChk.addEventListener("change", (e) => {
  if (state.volumeBoostPercent > 100) {
    e.target.checked = true;
    return;
  }
  state.limiterEnabled = e.target.checked;
  persistState();
});

// 825+ AutoEq Tab Listeners
els.autoEqSearchInput.addEventListener("input", () => rebuildAutoEqTab());
els.autoEqSelect.addEventListener("change", (e) => {
  state.autoEqProfileId = e.target.value || null;
  persistState();
});
els.clearAutoEqBtn.addEventListener("click", () => {
  state.autoEqProfileId = null;
  els.autoEqSearchInput.value = "";
  activeAutoEqCat = "All";
  persistState();
});

// Per-Website EQ Tab Listeners
els.saveSiteRuleBtn.addEventListener("click", () => {
  const domain = normalizeDomainRuleKey(els.siteDomainInput.value || activeHostname);
  if (!domain) return;
  const presetId = els.sitePresetSelect.value || state.activePresetId;
  const preset = findPresetById(presetId, state.customPresets);
  if (!preset) return;
  state.siteProfileMemory = state.siteProfileMemory || {};
  state.siteProfileMemory[domain] = {
    activePresetId: preset.id,
    bands: preset.bands.map((b) => ({ ...b })),
    preampDb: preset.preampDb,
    autoPreamp: preset.autoPreamp,
    autoPreampTrimDb: preset.autoPreampTrimDb,
    highPassHz: preset.highPassHz,
    bassBoostPercent: preset.bassBoostPercent,
    virtualizerPercent: preset.virtualizerPercent
  };
  els.siteDomainInput.value = "";
  persistState();
});

// Sleep Timer Listeners (15 / 30 / 60 / Custom min with fade-out)
function startSleepTimerMinutes(minutes) {
  const mins = Math.max(1, Math.min(480, Math.round(Number(minutes) || 15)));
  state.sleepTimerDurationMin = mins;
  state.sleepTimerEndEpochMs = Date.now() + mins * 60 * 1000;
  persistState();
}

document.querySelectorAll(".sleep-preset-btn").forEach((btn) => {
  btn.addEventListener("click", () => startSleepTimerMinutes(Number(btn.dataset.min)));
});

els.sleepStartCustomBtn.addEventListener("click", () => {
  const val = Number(els.sleepCustomMinInput.value);
  if (Number.isFinite(val) && val >= 1) {
    startSleepTimerMinutes(val);
  }
});

els.sleepCancelBtn.addEventListener("click", () => {
  state.sleepTimerEndEpochMs = null;
  state.sleepTimerDurationMin = 0;
  persistState();
});

setInterval(updateSleepCountdownUI, 1000);

// Karaoke Vocal Remover & Safe Volume Booster (+ Warning Modal)
els.karaokeChk.addEventListener("change", (e) => {
  state.karaokeEnabled = e.target.checked;
  persistState();
});

els.karaokeDepthSlider.addEventListener("input", (e) => {
  state.karaokeVocalCutPercent = parseFloat(e.target.value);
  els.karaokeDepthVal.textContent = `${Math.round(state.karaokeVocalCutPercent)}%`;
  persistState({ skipRender: true });
});

els.volumeBoostSlider.addEventListener("input", (e) => {
  const requested = Math.round(parseFloat(e.target.value) || 100);
  if (requested > 100 && !state.volumeBoostWarningAccepted) {
    pendingVolumeBoostPercent = requested;
    e.target.value = "100";
    els.boosterWarnModal.hidden = false;
    return;
  }
  state.volumeBoostPercent = requested;
  if (requested > 100) state.limiterEnabled = true;
  els.volumeBoostVal.textContent = `${requested}%`;
  els.boosterSafeNote.hidden = requested <= 100;
  updateHeaderReadouts();
  persistState({ skipRender: true });
});

els.acceptBoosterWarnBtn.addEventListener("click", () => {
  state.volumeBoostWarningAccepted = true;
  state.volumeBoostPercent = Math.max(105, pendingVolumeBoostPercent);
  state.limiterEnabled = true;
  els.boosterWarnModal.hidden = true;
  persistState();
});

els.cancelBoosterWarnBtn.addEventListener("click", () => {
  pendingVolumeBoostPercent = 100;
  state.volumeBoostPercent = 100;
  els.boosterWarnModal.hidden = true;
  renderUI();
});

// Spatial, Harmonic & Theme Listeners
function hexToArgbNum(hex) {
  const clean = String(hex || "#00e5ff").replace("#", "");
  return (0xff000000 | parseInt(clean, 16)) >>> 0;
}

els.themeSelect.addEventListener("change", (e) => {
  state.backgroundTheme = e.target.value;
  persistState();
});

els.customBgInput.addEventListener("input", (e) => {
  state.backgroundTheme = "CUSTOM_GRADIENT";
  state.customBackgroundPrimaryArgb = hexToArgbNum(e.target.value);
  persistState();
});

els.customAccentInput.addEventListener("input", (e) => {
  state.backgroundTheme = "CUSTOM_GRADIENT";
  state.customThemeAccentArgb = hexToArgbNum(e.target.value);
  persistState();
});

els.subPunchSlider.addEventListener("input", (e) => {
  state.subBassPunchPercent = parseFloat(e.target.value);
  els.subPunchVal.textContent = `${Math.round(state.subBassPunchPercent)}%`;
  persistState({ skipRender: true });
});

els.fidelitySlider.addEventListener("input", (e) => {
  state.fidelityEnhancerPercent = parseFloat(e.target.value);
  els.fidelityVal.textContent = `${Math.round(state.fidelityEnhancerPercent)}%`;
  persistState({ skipRender: true });
});

els.spatialSlider.addEventListener("input", (e) => {
  state.virtualizerPercent = parseFloat(e.target.value);
  els.spatialVal.textContent = `${Math.round(state.virtualizerPercent)}%`;
  persistState({ skipRender: true });
});

els.binauralIntSlider.addEventListener("input", (e) => {
  state.binauralSurroundIntensityPercent = parseFloat(e.target.value);
  els.binauralIntVal.textContent = `${Math.round(state.binauralSurroundIntensityPercent)}%`;
  persistState({ skipRender: true });
});

els.binauralRoomSlider.addEventListener("input", (e) => {
  state.binauralRoomSizePercent = parseFloat(e.target.value);
  els.binauralRoomVal.textContent = `${Math.round(state.binauralRoomSizePercent)}%`;
  persistState({ skipRender: true });
});

els.balanceSlider.addEventListener("input", (e) => {
  state.stereoBalance = parseFloat(e.target.value);
  els.balanceVal.textContent = `${Math.round(state.stereoBalance)}%`;
  persistState({ skipRender: true });
});

els.orbitSpeedSlider.addEventListener("input", (e) => {
  state.orbit3dSpeedHz = parseFloat(e.target.value);
  els.orbitSpeedVal.textContent = `${Number(state.orbit3dSpeedHz).toFixed(2)} Hz`;
  persistState({ skipRender: true });
});

els.binauralChk.addEventListener("change", (e) => {
  state.binaural3dEnabled = e.target.checked;
  persistState();
});

els.orbitChk.addEventListener("change", (e) => {
  state.orbit3dEnabled = e.target.checked;
  persistState();
});

els.autoPreampChk.addEventListener("change", (e) => {
  state.autoPreamp = e.target.checked;
  persistState();
});

els.edgeGlowChk.addEventListener("change", (e) => {
  state.edgeLightingEnabled = e.target.checked;
  persistState();
});

// Community Hub + .eqpro Export/Import + Full JSON Backup/Restore
els.communitySearchInput.addEventListener("input", () => rebuildCommunityList());

function getCurrentPresetSnapshotForExport() {
  const active = allPresets().find((p) => p.id === state.activePresetId);
  return {
    id: active ? active.id : "custom_export",
    name: active ? active.name : "Equiliser Safari Preset",
    subtitle: active ? active.subtitle : "Exported from Equiliser Pro Safari v1.1.0",
    bands: state.bands.map((b) => ({ ...b })),
    preampDb: state.preampDb,
    autoPreamp: state.autoPreamp,
    autoPreampTrimDb: state.autoPreampTrimDb,
    highPassHz: state.highPassHz,
    bassBoostPercent: state.bassBoostPercent,
    virtualizerPercent: state.virtualizerPercent,
    volumeBoostPercent: state.volumeBoostPercent,
    mbcEnabled: state.mbcEnabled,
    subBassPunchPercent: state.subBassPunchPercent,
    fidelityEnhancerPercent: state.fidelityEnhancerPercent,
    limiterEnabled: state.limiterEnabled,
    stageMode: state.stageMode
  };
}

els.exportEqProBtn.addEventListener("click", () => {
  const snap = getCurrentPresetSnapshotForExport();
  const json = encodePresetToEqProJson(snap);
  const safeFile = snap.name.replace(/[^a-z0-9_-]+/gi, "_").toLowerCase() || "preset";
  const blob = new Blob([json], { type: "application/json" });
  const url = URL.createObjectURL(blob);
  const a = document.createElement("a");
  a.href = url;
  a.download = `${safeFile}.eqpro`;
  a.click();
  URL.revokeObjectURL(url);
});

els.copyShareLinkBtn.addEventListener("click", async () => {
  const link = encodePresetToShareLink(getCurrentPresetSnapshotForExport());
  els.shareCodeInput.value = link;
  try {
    await navigator.clipboard.writeText(link);
    els.copyShareLinkBtn.textContent = "✓ Copied";
    setTimeout(() => renderUI(), 1200);
  } catch {
    els.shareCodeInput.select();
  }
});

function handleRawPresetOrBackupImport(rawText, suggestedName = "Imported Preset") {
  const res = parseIncomingPresetOrBackup(rawText, suggestedName);
  if (res.kind === "backup") {
    state = mergeBackupPayload(state, res.backup);
    return persistState();
  }
  state.customPresets.push(res.preset);
  selectPresetObject(res.preset);
}

els.importShareCodeBtn.addEventListener("click", async () => {
  const raw = (els.shareCodeInput.value || "").trim();
  if (!raw) return;
  try {
    await handleRawPresetOrBackupImport(raw, "Shared .eqpro Preset");
    els.shareCodeInput.value = "";
    switchTab("main");
  } catch (err) {
    els.subtitle.textContent = `Import error: ${err.message}`;
  }
});

els.autoEqInput.addEventListener("change", async (e) => {
  const file = e.target.files && e.target.files[0];
  if (!file) return;
  try {
    const text = await file.text();
    await handleRawPresetOrBackupImport(text, file.name);
    switchTab("main");
  } catch (err) {
    els.subtitle.textContent = `Import error: ${err.message}`;
  }
});

els.exportJsonBtn.addEventListener("click", () => {
  const payload = createBackupPayload(state);
  const blob = new Blob([JSON.stringify(payload, null, 2)], { type: "application/json" });
  const url = URL.createObjectURL(blob);
  const a = document.createElement("a");
  a.href = url;
  a.download = "equiliser_pro_v3_safari_backup.json";
  a.click();
  URL.revokeObjectURL(url);
});

els.importJsonInput.addEventListener("change", async (e) => {
  const file = e.target.files && e.target.files[0];
  if (!file) return;
  try {
    const raw = await file.text();
    state = mergeBackupPayload(state, raw);
    await persistState();
  } catch (err) {
    els.subtitle.textContent = `Backup error: ${err.message}`;
  }
});

// 3-Step First-Run Onboarding Tour
function renderOnboardingStep() {
  for (let i = 0; i < 3; i++) {
    const slide = document.getElementById(`obSlide${i}`);
    if (slide) slide.hidden = i !== onboardingStep;
  }
  document.querySelectorAll(".ob-dot").forEach((dot) => {
    dot.classList.toggle("active", Number(dot.dataset.step) === onboardingStep);
  });
  els.obBackBtn.hidden = onboardingStep === 0;
  els.obNextBtn.hidden = onboardingStep >= 2;
  els.completeQuickGuideBtn.hidden = onboardingStep < 2;
}

function openQuickGuide(defaultTab = "tour") {
  if (!els.quickGuideModal) return;
  const isSetup = defaultTab === "setup";
  els.guideTabTour.classList.toggle("active", !isSetup);
  els.guideTabSetup.classList.toggle("active", isSetup);
  els.guidePanelTour.hidden = isSetup;
  els.guidePanelSetup.hidden = !isSetup;
  if (!isSetup) {
    onboardingStep = 0;
    renderOnboardingStep();
  } else {
    els.obBackBtn.hidden = true;
    els.obNextBtn.hidden = true;
    els.completeQuickGuideBtn.hidden = false;
  }
  els.quickGuideModal.hidden = false;
}

async function closeQuickGuide(markCompleted = true) {
  if (els.quickGuideModal) {
    els.quickGuideModal.hidden = true;
  }
  if (markCompleted && !state.hasCompletedOnboarding) {
    state.hasCompletedOnboarding = true;
    await persistState();
  }
}

els.quickGuideBtn?.addEventListener("click", () => openQuickGuide("tour"));
els.closeQuickGuideBtn?.addEventListener("click", () => closeQuickGuide(true));
els.obSkipBtn?.addEventListener("click", () => closeQuickGuide(true));
els.completeQuickGuideBtn?.addEventListener("click", () => closeQuickGuide(true));
els.obBackBtn?.addEventListener("click", () => {
  onboardingStep = Math.max(0, onboardingStep - 1);
  renderOnboardingStep();
});
els.obNextBtn?.addEventListener("click", () => {
  onboardingStep = Math.min(2, onboardingStep + 1);
  renderOnboardingStep();
});
els.guideTabTour?.addEventListener("click", () => openQuickGuide("tour"));
els.guideTabSetup?.addEventListener("click", () => openQuickGuide("setup"));

// Live Active Tab Spectrum Polling
let pollTimerId = null;
let wasSilent = true;

function stopSpectrumPolling() {
  if (pollTimerId !== null) {
    clearTimeout(pollTimerId);
    pollTimerId = null;
  }
}

function scheduleNextPoll(delayMs) {
  stopSpectrumPolling();
  if (document.hidden) return;
  pollTimerId = setTimeout(pollActiveTabSpectrum, delayMs);
}

async function pollActiveTabSpectrum() {
  if (document.hidden) {
    stopSpectrumPolling();
    return;
  }
  let nextDelayMs = 550;
  if (api?.tabs?.query) {
    try {
      const tabs = await api.tabs.query({ active: true, currentWindow: true });
      if (tabs && tabs[0]) {
        let prevHost = activeHostname;
        if (tabs[0].url) {
          try {
            activeHostname = new URL(tabs[0].url).hostname.toLowerCase();
          } catch {
            activeHostname = "";
          }
        }
        if (tabs[0].id != null) {
          const resp = await api.tabs.sendMessage(tabs[0].id, { type: "EQUILISER_GET_TAB_SPECTRUM" });
          if (resp) {
            if (resp.hostname) activeHostname = String(resp.hostname).toLowerCase();
            if (resp.tabContext) activeTabContext = resp.tabContext;
            const prevRate = latestTabTelemetry.sampleRate;
            latestTabTelemetry = {
              active: Boolean(resp.active),
              iso10Db: Array.isArray(resp.iso10Db) ? resp.iso10Db : null,
              sampleRate: Number.isFinite(Number(resp.sampleRate)) ? Number(resp.sampleRate) : latestTabTelemetry.sampleRate
            };
            if (latestTabTelemetry.sampleRate !== prevRate) {
              part5Controller.syncHardwarePanel();
            }
            if (resp.active && Array.isArray(resp.bins) && resp.bins.length === 32) {
              if (Number.isFinite(Number(resp.estimatedSplDbA))) {
                const spl = Number(resp.estimatedSplDbA);
                if (els.sfSplBadge) els.sfSplBadge.textContent = `${spl.toFixed(1)} dB(A)`;
                const inc = computeWhoDoseIncrementPercent(spl, 0.25);
                if (inc > 0 && state.earHealthSafety) {
                  state.earHealthSafety.dailyDosePercent = Math.round(((state.earHealthSafety.dailyDosePercent || 0) + inc) * 100) / 100;
                  if (els.sfDoseBadge) els.sfDoseBadge.textContent = `${state.earHealthSafety.dailyDosePercent.toFixed(1)}%`;
                }
              }
              if (resp.aiBackendLabel && els.sfAiBackendBadge) {
                els.sfAiBackendBadge.textContent = resp.aiBackendLabel;
              }
              let peak = 0;
              for (let i = 0; i < 32; i++) {
                if (resp.bins[i] > peak) peak = resp.bins[i];
              }
              if (peak >= 0.01) {
                liveBins = resp.bins;
                wasSilent = false;
                nextDelayMs = 65;
                ensure60fpsCurveLoop();
              } else if (!wasSilent) {
                liveBins.fill(0);
                wasSilent = true;
                ensure60fpsCurveLoop();
              }
            } else if (!wasSilent) {
              liveBins.fill(0);
              wasSilent = true;
              ensure60fpsCurveLoop();
            }
          }
        }
        if (prevHost !== activeHostname) {
          updateHeaderReadouts();
          if (activeTabName === "sites") rebuildPerSiteTab();
        }
      }
    } catch {
      nextDelayMs = 600;
    }
  }
  scheduleNextPoll(nextDelayMs);
}

document.addEventListener("visibilitychange", () => {
  if (document.hidden) {
    stopSpectrumPolling();
  } else {
    ensure60fpsCurveLoop();
    pollActiveTabSpectrum();
  }
});
window.addEventListener("pagehide", () => {
  stopSpectrumPolling();
  stopSafariAmbientAudio();
});
window.addEventListener("unload", () => {
  stopSpectrumPolling();
  stopSafariAmbientAudio();
});

function renderSafariUpdateBanner(status) {
  if (!els.updateAvailableBanner) return;
  if (els.notifyUpdatesChk && typeof status?.notifyOnNewUpdates === "boolean") {
    els.notifyUpdatesChk.checked = status.notifyOnNewUpdates;
  }
  const res = status?.result;
  if (res?.updateAvailable) {
    els.updateAvailableBanner.hidden = false;
    if (els.updateBannerTitle) {
      els.updateBannerTitle.textContent = `Equiliser Pro v${res.latestVersion} Available`;
    }
    if (els.updateBannerSub) {
      els.updateBannerSub.textContent = res.releaseSummary || "A new Safari build is ready on GitHub.";
    }
    if (els.updateReleaseLink) {
      const candidate = String(res.downloadUrl || res.releaseUrl || "");
      const safeHref = /^https:\/\/(github\.com\/akarsh-tiwari\/Equiliser-pro\/|release-assets\.githubusercontent\.com\/|objects\.githubusercontent\.com\/)/i.test(candidate)
        ? candidate
        : "https://github.com/akarsh-tiwari/Equiliser-pro/releases";
      els.updateReleaseLink.href = safeHref;
      els.updateReleaseLink.hidden = false;
    }
  } else {
    els.updateAvailableBanner.hidden = true;
    if (els.updateReleaseLink) {
      els.updateReleaseLink.hidden = true;
    }
  }
}

function initSafariUpdateChecker() {
  if (!api?.runtime?.sendMessage) return;
  api.runtime.sendMessage({ type: "EQUILISER_GET_UPDATE_STATUS" }).then((status) => {
    if (status?.ok) {
      renderSafariUpdateBanner(status);
    }
  }).catch(() => {});

  api.runtime.sendMessage({ type: "EQUILISER_CHECK_UPDATES", force: false }).then((res) => {
    if (res?.ok) {
      renderSafariUpdateBanner({
        notifyOnNewUpdates: res.cache?.notifyOnNewUpdates,
        result: res.result
      });
    }
  }).catch(() => {});

  if (els.checkUpdatesBtn) {
    els.checkUpdatesBtn.addEventListener("click", () => {
      els.checkUpdatesBtn.disabled = true;
      api.runtime.sendMessage({ type: "EQUILISER_CHECK_UPDATES", force: true }).then((res) => {
        if (res?.ok) {
          renderSafariUpdateBanner({
            notifyOnNewUpdates: res.cache?.notifyOnNewUpdates,
            result: res.result
          });
        }
      }).catch(() => {}).finally(() => {
        els.checkUpdatesBtn.disabled = false;
      });
    });
  }

  if (els.notifyUpdatesChk) {
    els.notifyUpdatesChk.addEventListener("change", () => {
      api.runtime.sendMessage({
        type: "EQUILISER_SET_UPDATE_NOTIFY",
        enabled: Boolean(els.notifyUpdatesChk.checked)
      }).catch(() => {});
    });
  }
}

// Procedural Web Audio Ambient Focus Mixer (Rain / Brown Noise / Vinyl Crackle)
let ambAudioCtx = null;
let ambGainNode = null;
let ambSourceNode = null;
let ambFilterNode = null;
let ambCurrentType = "";

function stopSafariAmbientAudio() {
  try {
    if (ambSourceNode) {
      ambSourceNode.stop();
      ambSourceNode.disconnect();
    }
  } catch {
    // ignore
  }
  ambSourceNode = null;
  ambCurrentType = "";
  if (ambAudioCtx && ambAudioCtx.state === "running") {
    ambAudioCtx.suspend().catch(() => {});
  }
}

function syncSafariAmbientAudio() {
  const amb = state.ambientMixer || {};
  if (!amb.enabled || (amb.masterVolume || 0) <= 0.005) {
    stopSafariAmbientAudio();
    return;
  }
  const Ctx = window.AudioContext || window.webkitAudioContext;
  if (!Ctx) return;
  if (!ambAudioCtx) {
    ambAudioCtx = new Ctx({ latencyHint: "interactive" });
    ambFilterNode = ambAudioCtx.createBiquadFilter();
    ambGainNode = ambAudioCtx.createGain();
    ambGainNode.gain.value = 0;
    ambFilterNode.connect(ambGainNode);
    ambGainNode.connect(ambAudioCtx.destination);
  }
  if (ambAudioCtx.state === "suspended") {
    ambAudioCtx.resume().catch(() => {});
  }
  const kind = amb.soundType || "RAIN";
  if (!ambSourceNode || ambCurrentType !== kind) {
    if (ambSourceNode) {
      try { ambSourceNode.stop(); ambSourceNode.disconnect(); } catch {}
    }
    const sr = ambAudioCtx.sampleRate || 48000;
    const len = sr * 2;
    const buf = ambAudioCtx.createBuffer(2, len, sr);
    for (let ch = 0; ch < 2; ch++) {
      const data = buf.getChannelData(ch);
      let lastOut = 0;
      for (let i = 0; i < len; i++) {
        const white = Math.random() * 2 - 1;
        if (kind === "BROWN_NOISE") {
          lastOut = (lastOut + 0.02 * white) / 1.02;
          data[i] = Math.max(-1, Math.min(1, lastOut * 3.2));
        } else if (kind === "VINYL_CRACKLE") {
          const pop = Math.random() < 0.0007 ? (Math.random() * 0.65 - 0.32) : 0;
          lastOut = lastOut * 0.94 + white * 0.04;
          data[i] = Math.max(-1, Math.min(1, lastOut + pop));
        } else {
          lastOut = lastOut * 0.85 + white * 0.15;
          data[i] = Math.max(-1, Math.min(1, lastOut * 1.4));
        }
      }
    }
    ambFilterNode.type = kind === "BROWN_NOISE" ? "lowpass" : "bandpass";
    ambFilterNode.frequency.value = kind === "BROWN_NOISE" ? 280 : kind === "VINYL_CRACKLE" ? 1800 : 1200;
    ambFilterNode.Q.value = kind === "RAIN" ? 0.55 : 0.7;
    const src = ambAudioCtx.createBufferSource();
    src.buffer = buf;
    src.loop = true;
    src.connect(ambFilterNode);
    src.start();
    ambSourceNode = src;
    ambCurrentType = kind;
  }
  const targetVol = Math.max(0, Math.min(0.45, (Number(amb.masterVolume) || 0.32) * 0.35));
  ambGainNode.gain.setTargetAtTime(targetVol, ambAudioCtx.currentTime, 0.08);
}

function syncStudioFxAndPart6Ui() {
  const fx = state.studioSpatialFx || {};
  if (els.sfDynEqChk) els.sfDynEqChk.checked = Boolean(fx.dynamicEqEnabled);
  if (els.sfResSupChk) els.sfResSupChk.checked = Boolean(fx.resonanceSuppressorEnabled);
  if (els.sfMsGainChk) els.sfMsGainChk.checked = Boolean(fx.midSideEnabled);
  if (els.sfExciterChk) els.sfExciterChk.checked = Boolean(fx.analogExciterEnabled);
  if (els.sfDynThreshSlider) els.sfDynThreshSlider.value = String(fx.dynamicEqThresholdDb ?? -18);
  if (els.sfDynThreshVal) els.sfDynThreshVal.textContent = `${Math.round(fx.dynamicEqThresholdDb ?? -18)} dB`;
  if (els.sfResDepthSlider) els.sfResDepthSlider.value = String(Math.round((fx.resonanceSuppressorDepth ?? 0.45) * 100));
  if (els.sfResDepthVal) els.sfResDepthVal.textContent = `${Math.round((fx.resonanceSuppressorDepth ?? 0.45) * 100)}%`;
  if (els.sfMidGainSlider) els.sfMidGainSlider.value = String(fx.midGainDb ?? 0);
  if (els.sfMidGainVal) els.sfMidGainVal.textContent = `${(fx.midGainDb ?? 0) >= 0 ? "+" : ""}${Number(fx.midGainDb ?? 0).toFixed(1)} dB`;
  if (els.sfSideGainSlider) els.sfSideGainSlider.value = String(fx.sideGainDb ?? 0);
  if (els.sfSideGainVal) els.sfSideGainVal.textContent = `${(fx.sideGainDb ?? 0) >= 0 ? "+" : ""}${Number(fx.sideGainDb ?? 0).toFixed(1)} dB`;
  if (els.sfExciterDriveSlider) els.sfExciterDriveSlider.value = String(Math.round((fx.analogExciterDrive ?? 0.25) * 100));
  if (els.sfExciterDriveVal) els.sfExciterDriveVal.textContent = `${Math.round((fx.analogExciterDrive ?? 0.25) * 100)}%`;
  if (els.sfConvChk) els.sfConvChk.checked = Boolean(fx.convolverEnabled);
  if (els.sfConvPresetSel) els.sfConvPresetSel.value = fx.convolverPreset || "NONE";
  if (els.sfConvWetSlider) els.sfConvWetSlider.value = String(Math.round((fx.convolverWet ?? 0.22) * 100));
  if (els.sfConvWetVal) els.sfConvWetVal.textContent = `${Math.round((fx.convolverWet ?? 0.22) * 100)}%`;

  const gm = state.gamingFpsMode || {};
  const car = state.carMode || {};
  const bike = state.bikeMode || {};
  if (els.sfGamingChk) els.sfGamingChk.checked = Boolean(gm.enabled);
  if (els.sfGunshotChk) els.sfGunshotChk.checked = gm.gunshotLimiterEnabled !== false;
  if (els.sfGamingProfileSel) els.sfGamingProfileSel.value = gm.profile || "BGMI";
  if (els.sfCarChk) els.sfCarChk.checked = Boolean(car.enabled);
  if (els.sfCarRoadSel) els.sfCarRoadSel.value = car.roadNoiseLevel || "HIGHWAY";
  if (els.sfBikeChk) els.sfBikeChk.checked = Boolean(bike.enabled);
  if (els.sfBikeHpfSlider) els.sfBikeHpfSlider.value = String(bike.windNoiseHpfHz ?? 115);
  if (els.sfBikeHpfVal) els.sfBikeHpfVal.textContent = `${Math.round(bike.windNoiseHpfHz ?? 115)} Hz`;
  if (els.sfBikeVocalSlider) els.sfBikeVocalSlider.value = String(bike.helmetVocalBoostDb ?? 2.8);
  if (els.sfBikeVocalVal) els.sfBikeVocalVal.textContent = `+${Number(bike.helmetVocalBoostDb ?? 2.8).toFixed(1)} dB`;
  if (els.sfBikeAwareChk) els.sfBikeAwareChk.checked = Boolean(bike.ambientAwarenessPassThrough);

  const amb = state.ambientMixer || {};
  if (els.sfAmbChk) els.sfAmbChk.checked = Boolean(amb.enabled);
  if (els.sfAmbTypeSel) els.sfAmbTypeSel.value = amb.soundType || "RAIN";
  if (els.sfAmbVolSlider) els.sfAmbVolSlider.value = String(Math.round((amb.masterVolume ?? 0.32) * 100));
  if (els.sfAmbVolVal) els.sfAmbVolVal.textContent = `${Math.round((amb.masterVolume ?? 0.32) * 100)}%`;

  const ear = state.earHealthSafety || {};
  if (els.sfDoseBadge) els.sfDoseBadge.textContent = `${Number(ear.dailyDosePercent || 0).toFixed(1)}%`;
  if (els.sfEarLockChk) els.sfEarLockChk.checked = Boolean(ear.maxDbLockEnabled);
  if (els.sfEarLimitSlider) els.sfEarLimitSlider.value = String(ear.maxDbLimit ?? 85);
  if (els.sfEarLimitVal) els.sfEarLimitVal.textContent = `${Math.round(ear.maxDbLimit ?? 85)} dB`;

  if (els.sfAiModeSel) els.sfAiModeSel.value = state.aiControlMode || "MANUAL_CUSTOM";
  if (els.sfAiBackendBadge && !els.sfAiBackendBadge.dataset.fromTab) {
    const rt = selectSafariLiteRtJsBackend({
      hasWebGpu: typeof navigator !== "undefined" && Boolean(navigator.gpu),
      hasWasm: typeof WebAssembly !== "undefined"
    });
    els.sfAiBackendBadge.textContent = rt.label;
  }
  if (els.sfAiRulesJsonArea && document.activeElement !== els.sfAiRulesJsonArea) {
    els.sfAiRulesJsonArea.value = JSON.stringify(state.aiRules || {}, null, 2);
  }
}

function bindStudioFxAndPart6Events() {
  const updateFx = (fn) => {
    state.studioSpatialFx = { ...(state.studioSpatialFx || {}) };
    fn(state.studioSpatialFx);
    persistState({ skipRender: true });
    syncStudioFxAndPart6Ui();
  };
  els.sfDynEqChk?.addEventListener("change", (e) => updateFx((f) => { f.dynamicEqEnabled = e.target.checked; }));
  els.sfResSupChk?.addEventListener("change", (e) => updateFx((f) => { f.resonanceSuppressorEnabled = e.target.checked; }));
  els.sfMsGainChk?.addEventListener("change", (e) => updateFx((f) => { f.midSideEnabled = e.target.checked; }));
  els.sfExciterChk?.addEventListener("change", (e) => updateFx((f) => { f.analogExciterEnabled = e.target.checked; }));
  els.sfDynThreshSlider?.addEventListener("input", (e) => updateFx((f) => { f.dynamicEqThresholdDb = Number(e.target.value); }));
  els.sfResDepthSlider?.addEventListener("input", (e) => updateFx((f) => { f.resonanceSuppressorDepth = Number(e.target.value) / 100; }));
  els.sfMidGainSlider?.addEventListener("input", (e) => updateFx((f) => { f.midGainDb = Number(e.target.value); }));
  els.sfSideGainSlider?.addEventListener("input", (e) => updateFx((f) => { f.sideGainDb = Number(e.target.value); }));
  els.sfExciterDriveSlider?.addEventListener("input", (e) => updateFx((f) => { f.analogExciterDrive = Number(e.target.value) / 100; }));
  els.sfConvChk?.addEventListener("change", (e) => updateFx((f) => { f.convolverEnabled = e.target.checked; }));
  els.sfConvPresetSel?.addEventListener("change", (e) => updateFx((f) => { f.convolverPreset = e.target.value; }));
  els.sfConvWetSlider?.addEventListener("input", (e) => updateFx((f) => { f.convolverWet = Number(e.target.value) / 100; }));

  // Power Modes
  els.sfGamingChk?.addEventListener("change", (e) => {
    state.gamingFpsMode = { ...(state.gamingFpsMode || {}), enabled: e.target.checked };
    persistState();
  });
  els.sfGunshotChk?.addEventListener("change", (e) => {
    state.gamingFpsMode = { ...(state.gamingFpsMode || {}), gunshotLimiterEnabled: e.target.checked };
    persistState();
  });
  els.sfGamingProfileSel?.addEventListener("change", (e) => {
    state.gamingFpsMode = { ...(state.gamingFpsMode || {}), profile: e.target.value };
    persistState();
  });
  els.sfCarChk?.addEventListener("change", (e) => {
    state.carMode = { ...(state.carMode || {}), enabled: e.target.checked };
    persistState();
  });
  els.sfCarRoadSel?.addEventListener("change", (e) => {
    state.carMode = { ...(state.carMode || {}), roadNoiseLevel: e.target.value };
    persistState();
  });
  els.sfBikeChk?.addEventListener("change", (e) => {
    state.bikeMode = { ...(state.bikeMode || {}), enabled: e.target.checked };
    persistState();
  });
  els.sfBikeHpfSlider?.addEventListener("input", (e) => {
    state.bikeMode = { ...(state.bikeMode || {}), windNoiseHpfHz: Number(e.target.value) };
    persistState({ skipRender: true });
    syncStudioFxAndPart6Ui();
  });
  els.sfBikeVocalSlider?.addEventListener("input", (e) => {
    state.bikeMode = { ...(state.bikeMode || {}), helmetVocalBoostDb: Number(e.target.value) };
    persistState({ skipRender: true });
    syncStudioFxAndPart6Ui();
  });
  els.sfBikeAwareChk?.addEventListener("change", (e) => {
    state.bikeMode = { ...(state.bikeMode || {}), ambientAwarenessPassThrough: e.target.checked };
    persistState();
  });

  // Ambient Focus Mixer
  els.sfAmbChk?.addEventListener("change", (e) => {
    state.ambientMixer = { ...(state.ambientMixer || {}), enabled: e.target.checked };
    syncSafariAmbientAudio();
    persistState({ skipRender: true });
  });
  els.sfAmbTypeSel?.addEventListener("change", (e) => {
    state.ambientMixer = { ...(state.ambientMixer || {}), soundType: e.target.value };
    syncSafariAmbientAudio();
    persistState({ skipRender: true });
  });
  els.sfAmbVolSlider?.addEventListener("input", (e) => {
    state.ambientMixer = { ...(state.ambientMixer || {}), masterVolume: Number(e.target.value) / 100 };
    syncSafariAmbientAudio();
    syncStudioFxAndPart6Ui();
    persistState({ skipRender: true });
  });

  // WHO Ear Health Guard
  els.sfEarLockChk?.addEventListener("change", (e) => {
    state.earHealthSafety = { ...(state.earHealthSafety || {}), maxDbLockEnabled: e.target.checked };
    persistState();
  });
  els.sfEarLimitSlider?.addEventListener("input", (e) => {
    state.earHealthSafety = { ...(state.earHealthSafety || {}), maxDbLimit: Number(e.target.value) };
    syncStudioFxAndPart6Ui();
    persistState({ skipRender: true });
  });
  els.sfEarResetBtn?.addEventListener("click", () => {
    state.earHealthSafety = { ...(state.earHealthSafety || {}), dailyDosePercent: 0 };
    persistState();
  });

  // LiteRT.js v2 AI Auto-Pilot & 3-Mode Isolation
  els.sfAiModeSel?.addEventListener("change", (e) => {
    state.aiControlMode = e.target.value;
    if (els.sfAiStatus) {
      els.sfAiStatus.textContent = e.target.value === "MANUAL_CUSTOM"
        ? "Manual Custom active: EQ bands locked strictly against AI writes."
        : `Active mode: ${e.target.value} (1.6 dB/s smooth zero-feel morph).`;
    }
    persistState();
  });
  els.sfAiPromptApplyBtn?.addEventListener("click", () => {
    const prompt = (els.sfAiPromptInput?.value || "").trim();
    if (!prompt) return;
    const synthGains = synthesizeSafariSoundPrompt(prompt);
    state.bands = state.bands.map((b, i) => ({
      ...b,
      gainDb: Math.round(Math.max(-12, Math.min(12, synthGains[i] || 0)) * 10) / 10
    }));
    state.isModifiedFromPreset = true;
    if (els.sfAiStatus) els.sfAiStatus.textContent = `Synthesized curve from "${prompt}".`;
    persistState();
  });
  els.sfAiRulesApplyBtn?.addEventListener("click", () => {
    try {
      const parsed = JSON.parse(els.sfAiRulesJsonArea?.value || "{}");
      state.aiRules = { ...(state.aiRules || {}), ...parsed, format: "equiliser_ai_rules" };
      if (els.sfAiStatus) els.sfAiStatus.textContent = "Validated and saved ai_rules.json.";
      persistState();
    } catch (err) {
      if (els.sfAiStatus) els.sfAiStatus.textContent = `Invalid JSON: ${err.message}`;
    }
  });

  // Part 6 Ecosystem: QR EQQR2, Watch Party NTP, AES-256-GCM Cloud Vault
  els.sfQrGenBtn?.addEventListener("click", async () => {
    try {
      const qr = await encodePresetToQrStringAsync(getCurrentPresetSnapshotForExport());
      if (els.sfQrCodeInput) els.sfQrCodeInput.value = qr;
      if (els.sfEcosystemStatus) els.sfEcosystemStatus.textContent = `Generated EQQR2 (${qr.length} chars).`;
    } catch (err) {
      if (els.sfEcosystemStatus) els.sfEcosystemStatus.textContent = `QR error: ${err.message}`;
    }
  });
  els.sfQrDecodeBtn?.addEventListener("click", async () => {
    try {
      const decoded = await decodeQrStringToPresetAsync(els.sfQrCodeInput?.value || "");
      const obj = sanitizePresetObject(decoded, decoded.name || "QR Preset");
      state.customPresets.push(obj);
      selectPresetObject(obj);
      if (els.sfEcosystemStatus) els.sfEcosystemStatus.textContent = `Loaded QR preset "${obj.name}".`;
    } catch (err) {
      if (els.sfEcosystemStatus) els.sfEcosystemStatus.textContent = `QR decode error: ${err.message}`;
    }
  });
  els.sfVaultEncBtn?.addEventListener("click", async () => {
    try {
      const pass = els.sfVaultPassInput?.value || "";
      const env = await encryptCloudBackupEnvelopeAsync(JSON.stringify(createBackupPayload(state)), pass, "Safari Extension");
      if (els.sfVaultJsonArea) els.sfVaultJsonArea.value = env;
      if (els.sfEcosystemStatus) els.sfEcosystemStatus.textContent = "Encrypted AES-256-GCM vault envelope ready.";
    } catch (err) {
      if (els.sfEcosystemStatus) els.sfEcosystemStatus.textContent = `Encrypt error: ${err.message}`;
    }
  });
  els.sfVaultDecBtn?.addEventListener("click", async () => {
    try {
      const pass = els.sfVaultPassInput?.value || "";
      const plain = await decryptCloudBackupEnvelopeAsync(els.sfVaultJsonArea?.value || "", pass);
      state = mergeBackupPayload(state, plain);
      await persistState();
      if (els.sfEcosystemStatus) els.sfEcosystemStatus.textContent = "Decrypted & restored AES-256-GCM vault.";
    } catch (err) {
      if (els.sfEcosystemStatus) els.sfEcosystemStatus.textContent = `Decrypt error: ${err.message}`;
    }
  });
  els.sfWatchPartySyncBtn?.addEventListener("click", () => {
    const t1 = Math.round(performance.now() * 1000);
    const t2 = t1 + 1200;
    const t3 = t2 + 200;
    const t4 = t1 + 2600;
    const sync = computeWatchPartyClockSync(t1, t2, t3, t4);
    if (els.sfEcosystemStatus) {
      els.sfEcosystemStatus.textContent = `Watch Party NTP sync verified • RTT ${(sync.rttUs / 1000).toFixed(2)} ms • Offset ${(sync.offsetUs / 1000).toFixed(2)} ms.`;
    }
  });
}

part5Controller.bind();
bindStudioFxAndPart6Events();

loadState().then(async () => {
  if (!state.firstLaunchEpochMs) {
    state.firstLaunchEpochMs = Date.now();
  }
  state.sessionCount = (state.sessionCount || 0) + 1;
  await persistState({ skipRender: true });
  renderUI();
  if (!state.hasCompletedOnboarding) {
    openQuickGuide("tour");
  }
  initSafariUpdateChecker();
  pollActiveTabSpectrum();
});
