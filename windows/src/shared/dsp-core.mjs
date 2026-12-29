import {
  APP_BUILD_VERSION,
  APP_VERSION_LABEL,
  APP_VERSION_SEMVER,
  AUTO_MODE_STABILITY_DEBOUNCE_MS,
  AUTOEQ_CATEGORIES,
  AUTOEQ_HEADPHONE_PROFILES,
  BUILT_IN_PRESETS,
  CROSSFADE_DURATION_MS,
  DEFAULT_Q,
  ISO_FREQUENCIES,
  ISO_FULL_LABELS,
  ISO_SHORT_LABELS,
  LEGACY_PRESET_ALIASES,
  SIGNATURE_GENRE_SHORTCUTS,
  SILENCE_AUTO_SUSPEND_MS,
  SLEEP_FADEOUT_DURATION_MS,
  SmartAutoPresetTracker,
  classifyAudioRatiosToPresetId,
  compositeResponseCurve,
  createBackupPayload,
  effectivePreampDb,
  encodePresetToEqProJson,
  encodePresetToShareLink,
  exportGraphicEqText,
  getAutoEqProfile,
  karaokeMidVocalCutCoeffs,
  makeBands,
  mergeBackupPayload,
  parseAutoEqText,
  parseIncomingPresetOrBackup,
  resolveCanonicalPresetId,
  sanitizeConfig,
  sanitizePresetObject,
  searchAutoEqProfiles,
  suggestAutoEqForDeviceName
} from "./safari-dsp-core.mjs";
import {
  CALIBRATION_ISO_FREQUENCIES_HZ,
  AUDIOGRAM_TEST_FREQUENCIES_HZ,
  TARGET_CURVE_ANCHORS,
  computeTargetCurveMorph,
  evaluateTargetCurveMorphAtHz,
  ReferenceTrackMatchEqEngine,
  interpolate6BandAudiogramTo10Iso,
  buildHearingProfileFrom6Band,
  computePerEarCompensationDb,
  exportHearingProfileJson,
  importHearingProfileJson,
  generateLogSineSweep,
  analyzeMicSweepResponse,
  computeHrtfHeadTrackingOffsetsDb,
  generateDiagnosticSignal,
  classifyBluetoothCodec,
  detectUsbDacProfile,
  resolveHardwareSampleRateLock
} from "./calibration-suite.mjs";

export function resolvePresetId(id) {
  return resolveCanonicalPresetId(id);
}

export function computePart5EffectiveOffsets(cfg) {
  const morph = cfg?.targetCurveMorph?.enabled
    ? computeTargetCurveMorph(cfg.targetCurveMorph)
    : { bandOffsetsDb: new Array(10).fill(0), unityPreampTrimDb: 0, peakBoostDb: 0 };
  const matchEqDb = cfg?.referenceMatchEq?.enabled && Array.isArray(cfg.referenceMatchEq.correctionBandDb)
    ? Array.from({ length: 10 }, (_, i) => clampNum(cfg.referenceMatchEq.correctionBandDb[i], -12, 12, 0))
    : new Array(10).fill(0);
  const micCalDb = cfg?.micCalibration?.enabled && Array.isArray(cfg.micCalibration.correctivePeqDb)
    ? Array.from({ length: 10 }, (_, i) => clampNum(cfg.micCalibration.correctivePeqDb[i], -12, 12, 0))
    : new Array(10).fill(0);
  const earComp = cfg?.hearingProfile?.enabled
    ? computePerEarCompensationDb(cfg.hearingProfile)
    : { leftDb: new Array(10).fill(0), rightDb: new Array(10).fill(0) };

  const sharedDb = Array.from({ length: 10 }, (_, i) =>
    Math.round(clampNum(morph.bandOffsetsDb[i] + matchEqDb[i] + micCalDb[i], -15, 15, 0) * 100) / 100
  );
  const avgEarDb = Array.from({ length: 10 }, (_, i) => (earComp.leftDb[i] + earComp.rightDb[i]) * 0.5);
  return {
    morphDb: morph.bandOffsetsDb,
    morphPreampTrimDb: morph.unityPreampTrimDb,
    matchEqDb,
    micCalDb,
    leftEarDb: earComp.leftDb,
    rightEarDb: earComp.rightDb,
    avgEarDb,
    sharedDb
  };
}

export function computeWindowsPowerModeOffsets(cfg) {
  const bandOffsetsDb = new Array(10).fill(0);
  let highPassOverrideHz = 0;
  let preampTrimDb = 0;
  let gunshotLimiterActive = false;
  let limiterThresholdDbfs = -3.0;
  const tags = [];

  const gaming = cfg?.gamingFpsMode || {};
  if (gaming.enabled) {
    const boost = clampNum(gaming.footstepBoostDb, 0, 6.5, 4.2);
    const scale = boost / 4.2;
    const profile = String(gaming.profile || "BGMI").toUpperCase();
    const base = profile === "CODM"
      ? [-2.8, -1.6, -0.8, -0.4, 0.4, 1.8, 4.0, 4.6, 2.2, 0.8]
      : profile === "TACTICAL_FPS"
        ? [-3.8, -2.4, -1.4, -0.6, 0.5, 1.5, 3.6, 4.2, 1.4, 0.0]
        : [-3.2, -2.0, -1.2, -0.5, 0.6, 1.4, 3.8, 4.4, 1.8, 0.4];
    for (let i = 0; i < 10; i++) bandOffsetsDb[i] += base[i] * scale;
    highPassOverrideHz = Math.max(highPassOverrideHz, 65.0);
    preampTrimDb -= 1.2;
    if (gaming.gunshotLimiterEnabled !== false) {
      gunshotLimiterActive = true;
      limiterThresholdDbfs = clampNum(gaming.gunshotThresholdDbfs, -12, -1, -5.5);
    }
    tags.push(`FPS:${profile}`);
  }

  const car = cfg?.carMode || {};
  if (car.enabled) {
    const level = String(car.roadNoiseLevel || "HIGHWAY").toUpperCase();
    const roadScale = level === "CITY" ? 0.72 : level === "METRO_TRANSIT" ? 1.18 : level === "OPEN_CABIN" ? 1.28 : 1.0;
    const punch = car.cabinPunchEnabled !== false ? 1.0 : 0.35;
    const curve = [
      -2.6 * roadScale, 2.8 * punch * roadScale, 2.0 * punch * roadScale,
      -1.8 * roadScale, 0.5 * roadScale, 2.2 * roadScale,
      3.4 * roadScale, 3.0 * roadScale, 1.8 * roadScale, 0.8 * roadScale
    ];
    for (let i = 0; i < 10; i++) bandOffsetsDb[i] += curve[i];
    const carHpf = level === "CITY" ? 42.0 : level === "METRO_TRANSIT" ? 78.0 : level === "OPEN_CABIN" ? 60.0 : 52.0;
    highPassOverrideHz = Math.max(highPassOverrideHz, carHpf);
    preampTrimDb -= 0.8;
    tags.push(`CAR:${level}`);
  }

  const bike = cfg?.bikeMode || {};
  if (bike.enabled) {
    const windHpf = clampNum(bike.windNoiseHpfHz, 80, 160, 110);
    const vocalBoost = clampNum(bike.helmetVocalBoostDb, 0, 6, 3.5);
    const passThrough = bike.ambientAwarenessPassThrough !== false;
    const vScale = vocalBoost / 3.5;
    const bikeCurve = [
      -4.5, -3.2, -1.2, 0.4, 1.6 * vScale, 3.0 * vScale, 3.5 * vScale,
      2.4 * vScale, passThrough ? 1.5 : 0.4, passThrough ? 1.0 : -0.4
    ];
    for (let i = 0; i < 10; i++) bandOffsetsDb[i] += bikeCurve[i];
    highPassOverrideHz = Math.max(highPassOverrideHz, windHpf);
    preampTrimDb -= 0.9;
    tags.push(`BIKE:${Math.round(windHpf)}Hz`);
  }

  for (let i = 0; i < 10; i++) {
    bandOffsetsDb[i] = Math.round(clampNum(bandOffsetsDb[i], -6.5, 6.5, 0) * 100) / 100;
  }

  return {
    active: tags.length > 0,
    bandOffsetsDb,
    highPassOverrideHz,
    preampTrimDb: Math.max(preampTrimDb, -4.0),
    gunshotLimiterActive,
    limiterThresholdDbfs,
    statusTag: tags.length ? tags.join(" • ") : null
  };
}

export function computeEffectivePreampDb(cfg) {
  const basePreamp = effectivePreampDb(
    cfg?.preampDb ?? 0,
    cfg?.autoPreamp ?? true,
    cfg?.bands || [],
    cfg?.bassBoostPercent ?? 0,
    cfg?.autoEqProfileId ?? null
  );
  const p5 = computePart5EffectiveOffsets(cfg);
  const p6 = computeWindowsPowerModeOffsets(cfg);
  const hasAnyExtra = Boolean(
    cfg?.targetCurveMorph?.enabled ||
    cfg?.referenceMatchEq?.enabled ||
    cfg?.micCalibration?.enabled ||
    cfg?.hearingProfile?.enabled ||
    p6.active
  );
  if (!hasAnyExtra || !(cfg?.autoPreamp ?? true)) {
    return basePreamp;
  }
  let extraPeak = 0;
  for (let i = 0; i < 10; i++) {
    const earMax = Math.max(p5.leftEarDb[i], p5.rightEarDb[i]);
    const total = p5.sharedDb[i] + earMax + p6.bandOffsetsDb[i];
    if (total > extraPeak) extraPeak = total;
  }
  const trim = Math.min(0, p5.morphPreampTrimDb + p6.preampTrimDb, -extraPeak * 0.45);
  return Math.round(clampNum(basePreamp + trim, -18, 15, basePreamp) * 10) / 10;
}

export function computeFrequencyResponseCurve(cfg, sampleRate = 48000, pointCount = 72) {
  const baseCurve = compositeResponseCurve(
    cfg?.bands || [],
    cfg?.bassBoostPercent ?? 0,
    pointCount,
    sampleRate,
    cfg?.autoEqProfileId ?? null
  );
  const p6 = computeWindowsPowerModeOffsets(cfg);
  const hasAnyExtra = Boolean(
    cfg?.targetCurveMorph?.enabled ||
    cfg?.referenceMatchEq?.enabled ||
    cfg?.micCalibration?.enabled ||
    cfg?.hearingProfile?.enabled ||
    p6.active
  );
  if (!hasAnyExtra) {
    return baseCurve.map((p) => ({
      freqHz: p.freqHz,
      gainDb: p.gainDb
    }));
  }
  const p5 = computePart5EffectiveOffsets(cfg);
  return baseCurve.map((p) => {
    let extraDb = 0;
    const f = Math.max(20, Math.min(20000, p.freqHz));
    const logF = Math.log2(f);
    for (let i = 0; i < 10; i++) {
      const bandOffset = p5.sharedDb[i] + p5.avgEarDb[i] + p6.bandOffsetsDb[i];
      if (Math.abs(bandOffset) < 0.01) continue;
      const dist = logF - Math.log2(CALIBRATION_ISO_FREQUENCIES_HZ[i]);
      extraDb += bandOffset * Math.exp(-dist * dist * 2.4);
    }
    return {
      freqHz: p.freqHz,
      gainDb: Math.round((p.gainDb + extraDb) * 100) / 100
    };
  });
}

export function parseAutoEqProfile(rawText, suggestedName) {
  return parseAutoEqText(rawText, suggestedName);
}

export {
  APP_BUILD_VERSION,
  APP_VERSION_LABEL,
  APP_VERSION_SEMVER,
  AUTO_MODE_STABILITY_DEBOUNCE_MS,
  AUTOEQ_CATEGORIES,
  AUTOEQ_HEADPHONE_PROFILES,
  BUILT_IN_PRESETS,
  CROSSFADE_DURATION_MS,
  DEFAULT_Q,
  ISO_FREQUENCIES,
  ISO_FULL_LABELS,
  ISO_SHORT_LABELS,
  LEGACY_PRESET_ALIASES,
  SIGNATURE_GENRE_SHORTCUTS,
  SILENCE_AUTO_SUSPEND_MS,
  SLEEP_FADEOUT_DURATION_MS,
  SmartAutoPresetTracker,
  classifyAudioRatiosToPresetId,
  createBackupPayload,
  encodePresetToEqProJson,
  encodePresetToShareLink,
  exportGraphicEqText,
  getAutoEqProfile,
  karaokeMidVocalCutCoeffs,
  makeBands,
  mergeBackupPayload,
  parseIncomingPresetOrBackup,
  sanitizeConfig,
  sanitizePresetObject,
  searchAutoEqProfiles,
  suggestAutoEqForDeviceName
};

export const APP_BACKGROUND_THEMES = [
  {
    id: "STUDIO_OBSIDIAN",
    title: "Studio Obsidian (Flagship)",
    shortLabel: "Obsidian",
    subtitle: "Acoustic matte obsidian (#090B0F) with Studio Orange & Teal",
    accentPrimary: "#FF7A2F",
    accentSecondary: "#14B8A6"
  },
  {
    id: "AMOLED_PITCH_BLACK",
    title: "Pure AMOLED Pitch Black",
    shortLabel: "AMOLED #000",
    subtitle: "True #000000 zero-glow OLED battery saver",
    accentPrimary: "#00E5FF",
    accentSecondary: "#00E676"
  },
  {
    id: "FROSTED_TRANSLUCENT_GLASS",
    title: "Frosted Windows Translucent Glass",
    shortLabel: "Frosted Glass",
    subtitle: "Windows 11 Mica/Acrylic dark glassmorphism",
    accentPrimary: "#38BDF8",
    accentSecondary: "#34D399"
  },
  {
    id: "MIDNIGHT_CYBERPUNK_NEON",
    title: "Midnight Cyberpunk Neon",
    shortLabel: "Cyberpunk",
    subtitle: "Deep neon magenta-cyan dark gradient",
    accentPrimary: "#FF2A85",
    accentSecondary: "#00F0FF"
  },
  {
    id: "WARM_STUDIO_AMBER",
    title: "Warm Studio Amber / Vinyl",
    shortLabel: "Studio Amber",
    subtitle: "Analog vacuum-tube gold & vinyl walnut",
    accentPrimary: "#FFB300",
    accentSecondary: "#FF6D00"
  },
  {
    id: "MINIMALIST_LIGHT_SILVER",
    title: "Minimalist Light / Clean Silver",
    shortLabel: "Clean Silver",
    subtitle: "Crisp daylight studio silver",
    accentPrimary: "#0284C7",
    accentSecondary: "#10B981"
  },
  {
    id: "CUSTOM_GRADIENT",
    title: "Custom Gradient & Solid",
    shortLabel: "Custom",
    subtitle: "Custom gradient or solid background + accent",
    accentPrimary: "#7C4DFF",
    accentSecondary: "#00E5FF"
  },
  {
    id: "EMERALD_ESPORTS_DARK",
    title: "Emerald Esports Matrix",
    shortLabel: "Esports Green",
    subtitle: "Tactical matte obsidian & electric emerald",
    accentPrimary: "#00E676",
    accentSecondary: "#00E5FF"
  },
  {
    id: "COBALT_ARCTIC_NIGHT",
    title: "Cobalt Arctic Night",
    shortLabel: "Arctic Cobalt",
    subtitle: "Deep sapphire dark & icy cyan telemetry",
    accentPrimary: "#38BDF8",
    accentSecondary: "#818CF8"
  },
  {
    id: "CRIMSON_STEALTH_PRO",
    title: "Crimson Stealth Pro",
    shortLabel: "Crimson Stealth",
    subtitle: "Carbon stealth black & laser tactical red",
    accentPrimary: "#FF1744",
    accentSecondary: "#FF9100"
  }
];

export const VISUALIZER_STYLES = [
  { id: "CLASSIC_BARS", title: "Classic Spectrum Bars", shortLabel: "Bars" },
  { id: "CIRCULAR_HALO", title: "Circular Radial Halo", shortLabel: "Radial Halo" },
  { id: "SUB_BASS_EARTHQUAKE", title: "Sub-Bass Earthquake Wave", shortLabel: "Bass Quake" },
  { id: "BEZIER_FLUID_WAVE", title: "Smooth Bezier Fluid Wave", shortLabel: "Fluid Silk" },
  { id: "MIRROR_SYMMETRICAL", title: "Mirror Symmetrical Bars", shortLabel: "Mirror" },
  { id: "PARTICLE_STARBURST", title: "Particle Starburst", shortLabel: "Starburst" },
  { id: "RETRO_LED_VU", title: "Retro LED VU Matrix", shortLabel: "Retro LED" },
  { id: "MINIMAL_VOCAL_LINE", title: "Minimalist Vocal Line", shortLabel: "Vocal Line" }
];

export const VISUALIZER_PALETTES = [
  { id: "MATCH_THEME", title: "Match Background Theme" },
  { id: "CYAN_EMERALD", title: "Cyan / Mint" },
  { id: "NEON_PURPLE_PINK", title: "Ultraviolet / Rose" },
  { id: "FIRE_GOLD", title: "Solar Gold" },
  { id: "ADAPTIVE_ACCENT", title: "Windows Accent" }
];

export const EDGE_TRIGGER_MODES = [
  { id: "FULL_SPECTRUM", shortLabel: "Bass + Vocals" },
  { id: "BASS_ONLY", shortLabel: "Bass Only (20–150 Hz)" },
  { id: "VOCALS_ONLY", shortLabel: "Vocals Only (1–8 kHz)" }
];

export const EDGE_COLOR_THEMES = [
  { id: "ADAPTIVE_THEME", title: "Match Theme" },
  { id: "CYBER_CYAN", title: "Cyber Cyan" },
  { id: "RGB_SPECTRUM", title: "Liquid Spectrum" },
  { id: "BASS_RED_GOLD", title: "Warm Amber-Crimson" },
  { id: "AMOLED_WHITE", title: "Starlight Silver" },
  { id: "CUSTOM", title: "Custom Color" },
  { id: "ESPORTS_RGB_PULSE", title: "Esports RGB Pulse" },
  { id: "RAZOR_TOXIC_LIME", title: "Toxic Lime Neon" },
  { id: "PLASMA_FPS_VIOLET", title: "Plasma FPS Violet" },
  { id: "STEALTH_CRIMSON_HUD", title: "Crimson HUD Tactical" }
];

export const KNOWN_WINDOWS_APPS = [
  { exe: "Spotify.exe", displayName: "Spotify", suggestedPresetId: "harman_over_ear_2018", isVoip: false },
  { exe: "chrome.exe", displayName: "Google Chrome", suggestedPresetId: "pop_modern_radio", isVoip: false },
  { exe: "msedge.exe", displayName: "Microsoft Edge", suggestedPresetId: "pop_modern_radio", isVoip: false },
  { exe: "vlc.exe", displayName: "VLC Media Player", suggestedPresetId: "dolby_cinema_pro", isVoip: false },
  { exe: "VALORANT.exe", displayName: "VALORANT", suggestedPresetId: "competitive_gaming_fps", isVoip: false },
  { exe: "Zoom.exe", displayName: "Zoom Workplace", suggestedPresetId: "call_voice_clarity", isVoip: true },
  { exe: "Discord.exe", displayName: "Discord", suggestedPresetId: "call_voice_clarity", isVoip: true },
  { exe: "ms-teams.exe", displayName: "Microsoft Teams", suggestedPresetId: "call_voice_clarity", isVoip: true }
];

const VOIP_EXE_SET = new Set([
  "zoom.exe",
  "teams.exe",
  "ms-teams.exe",
  "msteams.exe",
  "discord.exe",
  "skype.exe",
  "webexhost.exe",
  "cisco webex start.exe",
  "whatsapp.exe"
]);

const BROWSER_EXE_SET = new Set([
  "chrome.exe",
  "msedge.exe",
  "firefox.exe",
  "brave.exe",
  "opera.exe",
  "arc.exe"
]);

const VOIP_DISPLAY_KEYWORDS = [
  "google meet",
  "meet -",
  "zoom meeting",
  "microsoft teams",
  "teams call",
  "discord",
  "slack huddle",
  "webex"
];

export function normalizeExeKey(exeOrName) {
  const clean = String(exeOrName || "").trim();
  if (!clean) return "";
  const base = clean.split(/[\\/]/).pop().toLowerCase();
  return base.endsWith(".exe") ? base : `${base}.exe`;
}

export function isVoipSession(session) {
  if (!session || !session.active || session.muted) return false;
  const exeKey = normalizeExeKey(session.exeName || session.name || "");
  if (VOIP_EXE_SET.has(exeKey)) return true;
  if (session.isCommunications) return true;
  const disp = String(session.displayName || "").toLowerCase();
  if (disp && (BROWSER_EXE_SET.has(exeKey) || !exeKey)) {
    return VOIP_DISPLAY_KEYWORDS.some((kw) => disp.includes(kw));
  }
  return false;
}

export function classifyEndpointType(device) {
  if (device && typeof device.endpointType === "string" && device.endpointType) {
    const up = device.endpointType.toUpperCase();
    if (["BLUETOOTH", "USB_DAC", "WIRED_HEADPHONES", "SPEAKER"].includes(up)) return up;
  }
  const name = String(device?.name || device || "").toLowerCase();
  if (!name) return "SPEAKER";
  if (
    name.includes("bluetooth") ||
    name.includes("hands-free") ||
    name.includes("airpods") ||
    name.includes("buds") ||
    name.includes("wh-1000") ||
    name.includes("wf-1000") ||
    name.includes("momentum") ||
    name.includes("rockerz") ||
    name.includes("airdopes") ||
    name.includes("nothing ear") ||
    name.includes("quietcomfort") ||
    name.includes("bth")
  ) {
    return "BLUETOOTH";
  }
  if (
    name.includes("usb") ||
    name.includes("dac") ||
    name.includes("focusrite") ||
    name.includes("fiio") ||
    name.includes("hyperx") ||
    name.includes("arctis") ||
    name.includes("blackshark") ||
    name.includes("lightspeed")
  ) {
    return "USB_DAC";
  }
  if (name.includes("headphone") || name.includes("headset") || name.includes("earphone") || name.includes("3.5mm")) {
    return "WIRED_HEADPHONES";
  }
  return "SPEAKER";
}

export function normalizeEndpointKey(device) {
  if (device?.id && device.id !== "default-windows-output") {
    return String(device.id).trim();
  }
  const cleanName = String(device?.name || device || "default")
    .trim()
    .toLowerCase()
    .replace(/[^a-z0-9]+/g, "_");
  return cleanName || "default-windows-output";
}

export function createCustomPresetFromConfig(cfg, name, subtitle = "") {
  const randomSuffix = Math.random().toString(16).slice(2, 10);
  return sanitizePresetObject({
    id: `custom_${randomSuffix}`,
    name: String(name || "My Custom Preset").trim() || "My Custom Preset",
    subtitle: String(subtitle || "Custom 10-band WASAPI 64-bit curve").trim(),
    category: "Custom",
    isBuiltIn: false,
    bands: cfg?.bands || [],
    preampDb: cfg?.preampDb ?? 0,
    autoPreamp: cfg?.autoPreamp !== false,
    lowCutHz: cfg?.lowCutHz ?? 0,
    bassBoostPercent: cfg?.bassBoostPercent ?? 0,
    virtualizerPercent: cfg?.virtualizerPercent ?? 0,
    volumeBoostPercent: cfg?.volumeBoostPercent ?? 100,
    mbcEnabled: cfg?.mbcEnabled !== false,
    limiterEnabled: cfg?.limiterEnabled !== false,
    subBassPunchPercent: cfg?.subBassPunchPercent ?? 0,
    fidelityEnhancerPercent: cfg?.fidelityEnhancerPercent ?? 0,
    stageMode: cfg?.stageMode || "DUAL_PRE_POST"
  });
}

export function updateCustomPresetInList(customPresets, presetId, updates, currentCfg = null) {
  const list = Array.isArray(customPresets) ? customPresets : [];
  return list.map((p) => {
    if (p.id !== presetId) return p;
    return sanitizePresetObject({
      ...p,
      name: updates?.name !== undefined ? updates.name : p.name,
      subtitle: updates?.subtitle !== undefined ? updates.subtitle : p.subtitle,
      bands: updates?.captureCurrentCurve && currentCfg ? currentCfg.bands : (updates?.bands || p.bands),
      preampDb: updates?.captureCurrentCurve && currentCfg ? currentCfg.preampDb : (updates?.preampDb ?? p.preampDb),
      autoPreamp: updates?.captureCurrentCurve && currentCfg ? currentCfg.autoPreamp : (updates?.autoPreamp ?? p.autoPreamp),
      lowCutHz: updates?.captureCurrentCurve && currentCfg ? currentCfg.lowCutHz : (updates?.lowCutHz ?? p.lowCutHz),
      bassBoostPercent: updates?.captureCurrentCurve && currentCfg ? currentCfg.bassBoostPercent : (updates?.bassBoostPercent ?? p.bassBoostPercent),
      virtualizerPercent: updates?.captureCurrentCurve && currentCfg ? currentCfg.virtualizerPercent : (updates?.virtualizerPercent ?? p.virtualizerPercent),
      volumeBoostPercent: updates?.captureCurrentCurve && currentCfg ? currentCfg.volumeBoostPercent : (updates?.volumeBoostPercent ?? p.volumeBoostPercent ?? 100),
      mbcEnabled: updates?.captureCurrentCurve && currentCfg ? currentCfg.mbcEnabled : (updates?.mbcEnabled ?? p.mbcEnabled ?? true),
      limiterEnabled: updates?.captureCurrentCurve && currentCfg ? currentCfg.limiterEnabled : (updates?.limiterEnabled ?? p.limiterEnabled ?? true),
      subBassPunchPercent: updates?.captureCurrentCurve && currentCfg ? currentCfg.subBassPunchPercent : (updates?.subBassPunchPercent ?? p.subBassPunchPercent ?? 0),
      fidelityEnhancerPercent: updates?.captureCurrentCurve && currentCfg ? currentCfg.fidelityEnhancerPercent : (updates?.fidelityEnhancerPercent ?? p.fidelityEnhancerPercent ?? 0)
    }, p.name);
  });
}

export function deleteCustomPresetFromList(customPresets, presetId) {
  return (Array.isArray(customPresets) ? customPresets : []).filter((p) => p.id !== presetId);
}

/**
 * Coordinates VoIP Auto Call Clarity, Per-App Executable EQ Profiles,
 * Bluetooth / USB Endpoint Auto-Preset on connect/disconnect, and 15-Minute Silence Auto-Suspend.
 */
export class SmartSessionCoordinator {
  constructor({
    callReleaseDebounceMs = 2200,
    silenceSuspendThresholdMs = SILENCE_AUTO_SUSPEND_MS
  } = {}) {
    this.callReleaseDebounceMs = callReleaseDebounceMs;
    this.silenceSuspendThresholdMs = silenceSuspendThresholdMs;
    this.reset();
  }

  reset() {
    this.callClarityActive = false;
    this.lastVoipSeenMs = 0;
    this.preOverridePresetId = null;
    this.preOverrideAutoEqId = null;
    this.activePerAppExe = null;
    this.activeEndpointKey = null;
    this.preBluetoothState = null;
    this.silenceStartMs = null;
    this.idleSuspended = false;
  }

  noteUserManualPresetChange(presetId, autoEqProfileId = null) {
    if (!this.callClarityActive && !this.activePerAppExe) {
      this.preOverridePresetId = presetId;
      this.preOverrideAutoEqId = autoEqProfileId;
    }
  }

  evaluateSilence(isPlaying, idleAutoSuspendEnabled, nowMs = Date.now()) {
    if (!idleAutoSuspendEnabled) {
      this.silenceStartMs = null;
      const changed = this.idleSuspended;
      this.idleSuspended = false;
      return { idleSuspended: false, changed, silenceElapsedMs: 0 };
    }
    if (isPlaying) {
      this.silenceStartMs = null;
      const changed = this.idleSuspended;
      this.idleSuspended = false;
      return { idleSuspended: false, changed, silenceElapsedMs: 0 };
    }
    if (this.silenceStartMs === null) {
      this.silenceStartMs = nowMs;
    }
    const elapsed = Math.max(0, nowMs - this.silenceStartMs);
    const nextSusp = elapsed >= this.silenceSuspendThresholdMs;
    const changed = nextSusp !== this.idleSuspended;
    this.idleSuspended = nextSusp;
    return { idleSuspended: nextSusp, changed, silenceElapsedMs: elapsed };
  }

  evaluateEndpoint(activeDevice, config) {
    if (!activeDevice) return null;
    const devKey = normalizeEndpointKey(activeDevice);
    if (devKey === this.activeEndpointKey) return null;

    const prevKey = this.activeEndpointKey;
    this.activeEndpointKey = devKey;

    if (!config?.bluetoothAutoPresetEnabled) return null;

    const endpointType = classifyEndpointType(activeDevice);
    const bindings = config?.bluetoothBindings || {};
    const bound = bindings[devKey] || bindings[String(activeDevice.name || "").toLowerCase()] || null;
    const suggestedAutoEq = (endpointType === "BLUETOOTH" || endpointType === "USB_DAC")
      ? suggestAutoEqForDeviceName(activeDevice.name)
      : null;

    if (bound) {
      if (!this.preBluetoothState && endpointType !== "SPEAKER") {
        this.preBluetoothState = {
          presetId: config.activePresetId,
          autoEqProfileId: config.autoEqProfileId ?? null
        };
      }
      return {
        reason: "ENDPOINT_BINDING",
        endpointType,
        deviceName: activeDevice.name,
        presetId: resolveCanonicalPresetId(bound.presetId || config.activePresetId),
        autoEqProfileId: bound.autoEqProfileId !== undefined ? bound.autoEqProfileId : (suggestedAutoEq?.id ?? config.autoEqProfileId)
      };
    }

    if ((endpointType === "BLUETOOTH" || endpointType === "USB_DAC") && suggestedAutoEq) {
      if (!this.preBluetoothState) {
        this.preBluetoothState = {
          presetId: config.activePresetId,
          autoEqProfileId: config.autoEqProfileId ?? null
        };
      }
      const mappedPreset = config?.devicePresetMap?.[endpointType] || config.activePresetId;
      return {
        reason: "ENDPOINT_AUTO_SUGGEST",
        endpointType,
        deviceName: activeDevice.name,
        presetId: resolveCanonicalPresetId(mappedPreset),
        autoEqProfileId: suggestedAutoEq.id
      };
    }

    if (prevKey && endpointType === "SPEAKER" && this.preBluetoothState) {
      const restored = this.preBluetoothState;
      this.preBluetoothState = null;
      return {
        reason: "ENDPOINT_REVERT_SPEAKER",
        endpointType,
        deviceName: activeDevice.name,
        presetId: resolveCanonicalPresetId(restored.presetId),
        autoEqProfileId: restored.autoEqProfileId
      };
    }

    return null;
  }

  evaluateSessions(sessions, config, nowMs = Date.now()) {
    const list = Array.isArray(sessions) ? sessions : [];
    const callMode = config?.callClarityMode || "AUTO_VOIP";

    if (callMode === "ALWAYS_ON") {
      if (config.activePresetId !== "call_voice_clarity") {
        if (!this.callClarityActive) {
          this.preOverridePresetId = config.activePresetId;
        }
        this.callClarityActive = true;
        return { reason: "CALL_CLARITY_ALWAYS", presetId: "call_voice_clarity", activeApp: "Call Clarity" };
      }
      this.callClarityActive = true;
      return null;
    }

    const voipSession = callMode === "AUTO_VOIP" ? list.find((s) => isVoipSession(s)) : null;
    if (voipSession) {
      this.lastVoipSeenMs = nowMs;
      if (!this.callClarityActive) {
        if (!this.activePerAppExe) {
          this.preOverridePresetId = config.activePresetId;
        }
        this.callClarityActive = true;
        this.activePerAppExe = null;
        return {
          reason: "CALL_CLARITY_START",
          presetId: "call_voice_clarity",
          activeApp: voipSession.exeName || voipSession.name || "VoIP Call"
        };
      }
      return null;
    }

    if (this.callClarityActive) {
      if (nowMs - this.lastVoipSeenMs >= this.callReleaseDebounceMs) {
        this.callClarityActive = false;
        const restoreId = resolveCanonicalPresetId(this.preOverridePresetId || "harman_over_ear_2018");
        this.preOverridePresetId = null;
        if (restoreId !== config.activePresetId) {
          return { reason: "CALL_CLARITY_END", presetId: restoreId, activeApp: null };
        }
      }
      return null;
    }

    // Per-App Executable EQ Bindings
    const appRules = config?.perAppEqProfiles || {};
    let matchedExe = null;
    let matchedPreset = null;
    let bestPeak = -1;

    for (const s of list) {
      if (!s || !s.active || s.muted) continue;
      const exeKey = normalizeExeKey(s.exeName || s.name || "");
      if (!exeKey) continue;
      const boundPreset = appRules[exeKey] || appRules[s.exeName] || null;
      if (boundPreset) {
        const peak = Number.isFinite(s.peakMeter) ? Number(s.peakMeter) : 0.5;
        if (peak > bestPeak) {
          bestPeak = peak;
          matchedExe = exeKey;
          matchedPreset = resolveCanonicalPresetId(boundPreset);
        }
      }
    }

    if (matchedExe && matchedPreset) {
      if (this.activePerAppExe !== matchedExe || config.activePresetId !== matchedPreset) {
        if (!this.activePerAppExe) {
          this.preOverridePresetId = config.activePresetId;
        }
        this.activePerAppExe = matchedExe;
        if (config.activePresetId !== matchedPreset) {
          return { reason: "PER_APP_START", presetId: matchedPreset, activeApp: matchedExe };
        }
      }
      return null;
    }

    if (this.activePerAppExe) {
      this.activePerAppExe = null;
      const restoreId = resolveCanonicalPresetId(this.preOverridePresetId || config.activePresetId);
      this.preOverridePresetId = null;
      if (restoreId !== config.activePresetId) {
        return { reason: "PER_APP_END", presetId: restoreId, activeApp: null };
      }
    }

    return null;
  }
}

export class SleepTimerController {
  constructor({ fadeOutDurationMs = SLEEP_FADEOUT_DURATION_MS } = {}) {
    this.fadeOutDurationMs = fadeOutDurationMs;
    this.endAtMs = 0;
    this.totalDurationMs = 0;
    this.active = false;
  }

  start(minutes, nowMs = Date.now()) {
    const mins = Math.max(0.25, Math.min(360, Number(minutes) || 15));
    this.totalDurationMs = Math.round(mins * 60 * 1000);
    this.endAtMs = nowMs + this.totalDurationMs;
    this.active = true;
    return this.getSnapshot(nowMs);
  }

  extendMinutes(extraMinutes = 5, nowMs = Date.now()) {
    if (!this.active) return this.start(extraMinutes, nowMs);
    const addMs = Math.round(Math.max(1, Number(extraMinutes) || 5) * 60 * 1000);
    this.endAtMs = Math.max(this.endAtMs, nowMs) + addMs;
    this.totalDurationMs += addMs;
    return this.getSnapshot(nowMs);
  }

  cancel() {
    this.active = false;
    this.endAtMs = 0;
    this.totalDurationMs = 0;
    return { active: false, remainingMs: 0, isFadingOut: false, fadeMultiplier: 1.0, expired: false };
  }

  tick(nowMs = Date.now()) {
    if (!this.active) {
      return { active: false, remainingMs: 0, isFadingOut: false, fadeMultiplier: 1.0, expired: false };
    }
    const remainingMs = Math.max(0, this.endAtMs - nowMs);
    if (remainingMs <= 0) {
      this.active = false;
      this.endAtMs = 0;
      return { active: false, remainingMs: 0, isFadingOut: false, fadeMultiplier: 0.0, expired: true };
    }
    const isFadingOut = remainingMs <= this.fadeOutDurationMs;
    const fadeMultiplier = isFadingOut
      ? Math.max(0, Math.min(1, remainingMs / Math.max(1, this.fadeOutDurationMs)))
      : 1.0;
    return {
      active: true,
      remainingMs,
      isFadingOut,
      fadeMultiplier,
      expired: false
    };
  }

  getSnapshot(nowMs = Date.now()) {
    return this.tick(nowMs);
  }
}

export const MIN_RATING_DAYS = 3;
export const MIN_RATING_SESSIONS = 5;
const DAY_MS = 24 * 60 * 60 * 1000;

export function recordEngagementLaunch(rawEngagement, nowMs = Date.now()) {
  const e = rawEngagement && typeof rawEngagement === "object" ? rawEngagement : {};
  const firstInstallEpochMs = Number(e.firstInstallEpochMs) > 0 ? Number(e.firstInstallEpochMs) : nowMs;
  const sessionCount = Math.max(0, Math.floor(Number(e.sessionCount) || 0)) + 1;
  return {
    firstInstallEpochMs,
    sessionCount,
    lastSeenBuildVersion: Math.max(0, Math.floor(Number(e.lastSeenBuildVersion) || 0)),
    ratingDismissed: Boolean(e.ratingDismissed),
    ratingSnoozeUntilEpochMs: Math.max(0, Number(e.ratingSnoozeUntilEpochMs) || 0)
  };
}

export function evaluateEngagementPrompts(engagement, hasCompletedOnboarding, nowMs = Date.now()) {
  const e = engagement && typeof engagement === "object" ? engagement : {};
  if (!hasCompletedOnboarding) {
    return { shouldShowWhatsNew: false, shouldShowRatingPrompt: false };
  }
  const shouldShowWhatsNew = (Number(e.lastSeenBuildVersion) || 0) < APP_BUILD_VERSION;
  const firstInstall = Number(e.firstInstallEpochMs) > 0 ? Number(e.firstInstallEpochMs) : nowMs;
  const elapsedMs = Math.max(0, nowMs - firstInstall);
  const sessions = Math.max(0, Number(e.sessionCount) || 0);
  const snoozeUntil = Number(e.ratingSnoozeUntilEpochMs) || 0;
  const shouldShowRatingPrompt =
    !e.ratingDismissed &&
    nowMs >= snoozeUntil &&
    elapsedMs >= MIN_RATING_DAYS * DAY_MS &&
    sessions >= MIN_RATING_SESSIONS;

  return { shouldShowWhatsNew, shouldShowRatingPrompt };
}

export function createDefaultWindowsConfig() {
  const base = sanitizeConfig({});
  return {
    ...base,
    activePresetId: "harman_over_ear_2018",
    appLanguage: "en",
    activeWorkspaceTab: "ALL",
    hasCompletedOnboarding: false,
    autoGenrePresetMode: false,
    idleAutoSuspendEnabled: true,
    bluetoothAutoPresetEnabled: true,
    callClarityMode: "AUTO_VOIP",
    karaokeEnabled: false,
    karaokeVocalCutPercent: 75,
    volumeBoostPercent: 100,
    volumeBoostWarningAccepted: false,
    orbit3dEnabled: false,
    orbit3dSpeedHz: 0.14,
    orbit3dDepthPercent: 80,
    stereoBalance: 0,
    backgroundTheme: "AMOLED_PITCH_BLACK",
    customBgStart: "#0A0E1A",
    customBgEnd: "#170B2B",
    customAccent: "#7C4DFF",
    visualizerStyle: "CLASSIC_BARS",
    visualizerPalette: "MATCH_THEME",
    visualizerEnabled: true,
    edgeGlow: {
      enabled: true,
      triggerMode: "FULL_SPECTRUM",
      colorTheme: "ADAPTIVE_THEME",
      customColor: "#00E5FF",
      secondaryColor: "#FF2A85",
      thicknessDp: 4,
      cornerRadiusDp: 16,
      glowSpreadDp: 18,
      opacity: 0.85,
      beatSensitivity: 1.25,
      multiMonitor: true
    },
    launchAtStartup: false,
    minimizeToTray: true,
    pauseWhenIdle: true,
    apoIntegration: false,
    uiSoundsEnabled: true,
    selectedDeviceId: "",
    renderDeviceId: "",
    perAppRules: {},
    perAppEqProfiles: {},
    bluetoothBindings: {},
    favoritePresetIds: [],
    deviceProfileMemory: {},
    engagement: {
      firstInstallEpochMs: 0,
      sessionCount: 0,
      lastSeenBuildVersion: 0,
      ratingDismissed: false,
      ratingSnoozeUntilEpochMs: 0
    },
    globalHotkeys: {
      enabled: true,
      toggleBypass: "CommandOrControl+Alt+E",
      toggleSurround: "CommandOrControl+Alt+3",
      toggleNightMode: "CommandOrControl+Alt+N",
      cyclePreset: "CommandOrControl+Alt+P"
    },
    targetCurveMorph: {
      enabled: false,
      primaryAnchor: "HARMAN_2019",
      secondaryAnchor: "IEF_NEUTRAL",
      morphAmount: 0,
      tiltDbPerOct: 0,
      bassShelfDb: 0
    },
    referenceMatchEq: {
      enabled: false,
      correctionBandDb: new Array(10).fill(0),
      capturedSeconds: 0,
      updatedEpochMs: 0
    },
    hearingProfile: {
      schema: "equiliser_hearing_profile_v1",
      enabled: false,
      compensationStrength: 0.45,
      leftEarThresholdsDbHl: new Array(10).fill(0),
      rightEarThresholdsDbHl: new Array(10).fill(0),
      updatedEpochMs: 0
    },
    micCalibration: {
      enabled: false,
      mode: "SPEAKER_RESONANCE",
      correctivePeqDb: new Array(10).fill(0),
      detectedPeakHz: 1000,
      detectedPeakExcessDb: 0,
      earSealQuality: null,
      updatedEpochMs: 0
    },
    spatialHrtf: {
      bs2bEnabled: false,
      bs2bCutoffHz: 700,
      bs2bFeedDb: 4.5,
      hrtfEnabled: false,
      headTrackingEnabled: false,
      azimuthDeg: 0,
      elevationDeg: 0,
      hrtfWet: 0.55
    },
    hardwareLock: {
      wasapiExclusiveMode: false,
      sampleRateLock: "AUTO",
      manualCodecOverride: "AUTO",
      manualDacOverride: "AUTO"
    },
    studioSpatialFx: {
      dynamicEqEnabled: false,
      dynamicEqThresholdDb: -18.0,
      suppressor24BandEnabled: false,
      suppressor24BandDepthPercent: 35,
      midSideEqEnabled: false,
      midGainDb: 0.0,
      sideGainDb: 0.0,
      analogExciterEnabled: false,
      analogExciterDrivePercent: 28,
      firConvolverEnabled: false,
      firConvolverIrName: "Studio Mastering Room",
      firConvolverWetPercent: 30,
      phaseMode: "MINIMUM_PHASE",
      useCoreDspV2: true
    },
    aiControlMode: "MANUAL_CUSTOM",
    gamingFpsMode: {
      enabled: false,
      profile: "BGMI",
      footstepBoostDb: 4.2,
      gunshotLimiterEnabled: true,
      gunshotThresholdDbfs: -5.5
    },
    carMode: {
      enabled: false,
      roadNoiseLevel: "HIGHWAY",
      cabinPunchEnabled: true
    },
    bikeMode: {
      enabled: false,
      windNoiseHpfHz: 110,
      ambientAwarenessPassThrough: true,
      helmetVocalBoostDb: 3.5
    },
    ambientMixer: {
      enabled: false,
      masterLevel: 0.35,
      rainLevel: 0.55,
      brownNoiseLevel: 0.35,
      vinylCrackleLevel: 0.15
    },
    earHealthSafety: {
      maxDbLockEnabled: false,
      maxBoostDb: 4.5
    }
  };
}

export function sanitizeWindowsConfig(raw) {
  const base = sanitizeConfig(raw || {});
  const def = createDefaultWindowsConfig();
  const src = raw && typeof raw === "object" ? raw : {};

  const themeIds = new Set(APP_BACKGROUND_THEMES.map((t) => t.id));
  const vizIds = new Set(VISUALIZER_STYLES.map((v) => v.id));
  const palIds = new Set(VISUALIZER_PALETTES.map((p) => p.id));
  const trigIds = new Set(EDGE_TRIGGER_MODES.map((m) => m.id));
  const edgeColIds = new Set(EDGE_COLOR_THEMES.map((c) => c.id));
  const tabIds = new Set(["ALL", "EQ_QUICK", "HEADPHONES_BT", "CALIBRATION_LAB", "APPS_CALLS", "TOOLS_HUB", "SETTINGS_ABOUT"]);
  const callModes = new Set(["OFF", "AUTO_VOIP", "ALWAYS_ON"]);
  const anchorIds = new Set(Object.keys(TARGET_CURVE_ANCHORS));
  const micModes = new Set(["SPEAKER_RESONANCE", "ROOM_MODES", "EAR_SEAL_CHECK"]);
  const srLockModes = new Set(["AUTO", "SR_48K", "SR_96K", "SR_192K"]);

  const eg = src.edgeGlow && typeof src.edgeGlow === "object" ? src.edgeGlow : {};
  const eng = src.engagement && typeof src.engagement === "object" ? src.engagement : {};

  const cleanPerAppEq = {};
  if (src.perAppEqProfiles && typeof src.perAppEqProfiles === "object") {
    for (const [k, v] of Object.entries(src.perAppEqProfiles)) {
      const exeKey = normalizeExeKey(k);
      if (exeKey && typeof v === "string" && v.trim()) {
        cleanPerAppEq[exeKey] = resolveCanonicalPresetId(v.trim());
      }
    }
  }

  const cleanBtBindings = {};
  if (src.bluetoothBindings && typeof src.bluetoothBindings === "object") {
    for (const [k, v] of Object.entries(src.bluetoothBindings)) {
      if (k && v && typeof v === "object") {
        cleanBtBindings[k] = {
          deviceKey: String(v.deviceKey || k),
          deviceName: String(v.deviceName || k),
          endpointType: String(v.endpointType || "BLUETOOTH"),
          presetId: resolveCanonicalPresetId(v.presetId || "harman_over_ear_2018"),
          autoEqProfileId: typeof v.autoEqProfileId === "string" && v.autoEqProfileId ? v.autoEqProfileId : null
        };
      }
    }
  }

  return {
    ...base,
    appLanguage: src.appLanguage === "hi" ? "hi" : "en",
    activeWorkspaceTab: tabIds.has(src.activeWorkspaceTab) ? src.activeWorkspaceTab : "ALL",
    hasCompletedOnboarding: Boolean(src.hasCompletedOnboarding),
    autoGenrePresetMode: Boolean(src.autoGenrePresetMode),
    idleAutoSuspendEnabled: src.idleAutoSuspendEnabled !== undefined ? Boolean(src.idleAutoSuspendEnabled) : true,
    bluetoothAutoPresetEnabled: src.bluetoothAutoPresetEnabled !== undefined ? Boolean(src.bluetoothAutoPresetEnabled) : true,
    callClarityMode: callModes.has(src.callClarityMode) ? src.callClarityMode : "AUTO_VOIP",
    karaokeEnabled: Boolean(base.karaokeEnabled),
    karaokeVocalCutPercent: clampNum(src.karaokeVocalCutPercent, 0, 100, def.karaokeVocalCutPercent),
    volumeBoostWarningAccepted: Boolean(base.volumeBoostWarningAccepted),
    volumeBoostPercent: base.volumeBoostPercent,
    limiterEnabled: base.volumeBoostPercent > 100 ? true : Boolean(base.limiterEnabled),
    orbit3dEnabled: Boolean(src.orbit3dEnabled),
    orbit3dSpeedHz: clampNum(src.orbit3dSpeedHz, 0.05, 0.50, def.orbit3dSpeedHz),
    orbit3dDepthPercent: clampNum(src.orbit3dDepthPercent, 15, 100, def.orbit3dDepthPercent),
    stereoBalance: clampNum(src.stereoBalance, -100, 100, def.stereoBalance),
    backgroundTheme: themeIds.has(src.backgroundTheme) ? src.backgroundTheme : def.backgroundTheme,
    customBgStart: typeof src.customBgStart === "string" ? src.customBgStart : def.customBgStart,
    customBgEnd: typeof src.customBgEnd === "string" ? src.customBgEnd : def.customBgEnd,
    customAccent: typeof src.customAccent === "string" ? src.customAccent : def.customAccent,
    visualizerStyle: vizIds.has(src.visualizerStyle) ? src.visualizerStyle : def.visualizerStyle,
    visualizerPalette: palIds.has(src.visualizerPalette) ? src.visualizerPalette : def.visualizerPalette,
    visualizerEnabled: src.visualizerEnabled !== undefined ? Boolean(src.visualizerEnabled) : def.visualizerEnabled,
    edgeGlow: {
      enabled: eg.enabled !== undefined ? Boolean(eg.enabled) : def.edgeGlow.enabled,
      triggerMode: trigIds.has(eg.triggerMode) ? eg.triggerMode : def.edgeGlow.triggerMode,
      colorTheme: edgeColIds.has(eg.colorTheme) ? eg.colorTheme : def.edgeGlow.colorTheme,
      customColor: typeof eg.customColor === "string" ? eg.customColor : def.edgeGlow.customColor,
      secondaryColor: typeof eg.secondaryColor === "string" ? eg.secondaryColor : def.edgeGlow.secondaryColor,
      thicknessDp: clampNum(eg.thicknessDp, 1, 10, def.edgeGlow.thicknessDp),
      cornerRadiusDp: clampNum(eg.cornerRadiusDp, 0, 48, def.edgeGlow.cornerRadiusDp),
      glowSpreadDp: clampNum(eg.glowSpreadDp, 0, 32, def.edgeGlow.glowSpreadDp),
      opacity: clampNum(eg.opacity, 0.1, 1.0, def.edgeGlow.opacity),
      beatSensitivity: clampNum(eg.beatSensitivity, 0.5, 2.5, def.edgeGlow.beatSensitivity),
      multiMonitor: eg.multiMonitor !== undefined ? Boolean(eg.multiMonitor) : def.edgeGlow.multiMonitor
    },
    launchAtStartup: Boolean(src.launchAtStartup),
    minimizeToTray: src.minimizeToTray !== undefined ? Boolean(src.minimizeToTray) : def.minimizeToTray,
    pauseWhenIdle: src.pauseWhenIdle !== undefined ? Boolean(src.pauseWhenIdle) : def.pauseWhenIdle,
    apoIntegration: src.apoIntegration !== undefined ? Boolean(src.apoIntegration) : def.apoIntegration,
    uiSoundsEnabled: src.uiSoundsEnabled !== undefined ? Boolean(src.uiSoundsEnabled) : def.uiSoundsEnabled,
    selectedDeviceId: typeof src.selectedDeviceId === "string" ? src.selectedDeviceId : "",
    renderDeviceId: typeof src.renderDeviceId === "string" ? src.renderDeviceId : "",
    perAppRules: src.perAppRules && typeof src.perAppRules === "object" ? src.perAppRules : {},
    perAppEqProfiles: cleanPerAppEq,
    bluetoothBindings: cleanBtBindings,
    favoritePresetIds: Array.isArray(src.favoritePresetIds) ? src.favoritePresetIds.filter((x) => typeof x === "string") : [],
    deviceProfileMemory: src.deviceProfileMemory && typeof src.deviceProfileMemory === "object" ? src.deviceProfileMemory : {},
    engagement: {
      firstInstallEpochMs: Math.max(0, Number(eng.firstInstallEpochMs) || 0),
      sessionCount: Math.max(0, Math.floor(Number(eng.sessionCount) || 0)),
      lastSeenBuildVersion: Math.max(0, Math.floor(Number(eng.lastSeenBuildVersion) || 0)),
      ratingDismissed: Boolean(eng.ratingDismissed),
      ratingSnoozeUntilEpochMs: Math.max(0, Number(eng.ratingSnoozeUntilEpochMs) || 0)
    },
    globalHotkeys: {
      enabled: src.globalHotkeys?.enabled !== undefined ? Boolean(src.globalHotkeys.enabled) : true,
      toggleBypass: typeof src.globalHotkeys?.toggleBypass === "string" ? src.globalHotkeys.toggleBypass : def.globalHotkeys.toggleBypass,
      toggleSurround: typeof src.globalHotkeys?.toggleSurround === "string" ? src.globalHotkeys.toggleSurround : def.globalHotkeys.toggleSurround,
      toggleNightMode: typeof src.globalHotkeys?.toggleNightMode === "string" ? src.globalHotkeys.toggleNightMode : def.globalHotkeys.toggleNightMode,
      cyclePreset: typeof src.globalHotkeys?.cyclePreset === "string" ? src.globalHotkeys.cyclePreset : def.globalHotkeys.cyclePreset
    },
    targetCurveMorph: {
      enabled: Boolean(src.targetCurveMorph?.enabled),
      primaryAnchor: anchorIds.has(src.targetCurveMorph?.primaryAnchor) ? src.targetCurveMorph.primaryAnchor : def.targetCurveMorph.primaryAnchor,
      secondaryAnchor: anchorIds.has(src.targetCurveMorph?.secondaryAnchor) ? src.targetCurveMorph.secondaryAnchor : def.targetCurveMorph.secondaryAnchor,
      morphAmount: clampNum(src.targetCurveMorph?.morphAmount, 0, 1, 0),
      tiltDbPerOct: clampNum(src.targetCurveMorph?.tiltDbPerOct, -2, 2, 0),
      bassShelfDb: clampNum(src.targetCurveMorph?.bassShelfDb, -6, 9, 0)
    },
    referenceMatchEq: {
      enabled: Boolean(src.referenceMatchEq?.enabled),
      correctionBandDb: sanitizeBandArray(src.referenceMatchEq?.correctionBandDb, -12, 12),
      capturedSeconds: clampNum(src.referenceMatchEq?.capturedSeconds, 0, 60, 0),
      updatedEpochMs: Math.max(0, Number(src.referenceMatchEq?.updatedEpochMs) || 0)
    },
    hearingProfile: {
      schema: "equiliser_hearing_profile_v1",
      enabled: Boolean(src.hearingProfile?.enabled),
      compensationStrength: clampNum(src.hearingProfile?.compensationStrength, 0, 1, 0.45),
      leftEarThresholdsDbHl: sanitizeBandArray(src.hearingProfile?.leftEarThresholdsDbHl, 0, 65),
      rightEarThresholdsDbHl: sanitizeBandArray(src.hearingProfile?.rightEarThresholdsDbHl, 0, 65),
      updatedEpochMs: Math.max(0, Number(src.hearingProfile?.updatedEpochMs) || 0)
    },
    micCalibration: {
      enabled: Boolean(src.micCalibration?.enabled),
      mode: micModes.has(src.micCalibration?.mode) ? src.micCalibration.mode : "SPEAKER_RESONANCE",
      correctivePeqDb: sanitizeBandArray(src.micCalibration?.correctivePeqDb, -12, 12),
      detectedPeakHz: clampNum(src.micCalibration?.detectedPeakHz, 20, 20000, 1000),
      detectedPeakExcessDb: clampNum(src.micCalibration?.detectedPeakExcessDb, -24, 36, 0),
      earSealQuality: typeof src.micCalibration?.earSealQuality === "string" ? src.micCalibration.earSealQuality : null,
      updatedEpochMs: Math.max(0, Number(src.micCalibration?.updatedEpochMs) || 0)
    },
    spatialHrtf: {
      bs2bEnabled: Boolean(src.spatialHrtf?.bs2bEnabled),
      bs2bCutoffHz: clampNum(src.spatialHrtf?.bs2bCutoffHz, 300, 2000, 700),
      bs2bFeedDb: clampNum(src.spatialHrtf?.bs2bFeedDb, 1, 12, 4.5),
      hrtfEnabled: Boolean(src.spatialHrtf?.hrtfEnabled),
      headTrackingEnabled: Boolean(src.spatialHrtf?.headTrackingEnabled),
      azimuthDeg: clampNum(src.spatialHrtf?.azimuthDeg, -90, 90, 0),
      elevationDeg: clampNum(src.spatialHrtf?.elevationDeg, -45, 60, 0),
      hrtfWet: clampNum(src.spatialHrtf?.hrtfWet, 0, 1, 0.55)
    },
    hardwareLock: {
      wasapiExclusiveMode: Boolean(src.hardwareLock?.wasapiExclusiveMode),
      sampleRateLock: srLockModes.has(String(src.hardwareLock?.sampleRateLock || "").toUpperCase())
        ? String(src.hardwareLock.sampleRateLock).toUpperCase()
        : "AUTO",
      manualCodecOverride: typeof src.hardwareLock?.manualCodecOverride === "string" ? src.hardwareLock.manualCodecOverride : "AUTO",
      manualDacOverride: typeof src.hardwareLock?.manualDacOverride === "string" ? src.hardwareLock.manualDacOverride : "AUTO"
    },
    studioSpatialFx: {
      dynamicEqEnabled: Boolean(src.studioSpatialFx?.dynamicEqEnabled),
      dynamicEqThresholdDb: clampNum(src.studioSpatialFx?.dynamicEqThresholdDb, -36, -3, -18),
      suppressor24BandEnabled: Boolean(src.studioSpatialFx?.suppressor24BandEnabled),
      suppressor24BandDepthPercent: clampNum(src.studioSpatialFx?.suppressor24BandDepthPercent, 0, 100, 35),
      midSideEqEnabled: Boolean(src.studioSpatialFx?.midSideEqEnabled),
      midGainDb: clampNum(src.studioSpatialFx?.midGainDb, -12, 12, 0),
      sideGainDb: clampNum(src.studioSpatialFx?.sideGainDb, -12, 12, 0),
      analogExciterEnabled: Boolean(src.studioSpatialFx?.analogExciterEnabled),
      analogExciterDrivePercent: clampNum(src.studioSpatialFx?.analogExciterDrivePercent, 0, 100, 28),
      firConvolverEnabled: Boolean(src.studioSpatialFx?.firConvolverEnabled),
      firConvolverIrName: typeof src.studioSpatialFx?.firConvolverIrName === "string" && src.studioSpatialFx.firConvolverIrName.trim()
        ? src.studioSpatialFx.firConvolverIrName.trim()
        : "Studio Mastering Room",
      firConvolverWetPercent: clampNum(src.studioSpatialFx?.firConvolverWetPercent, 0, 100, 30),
      phaseMode: src.studioSpatialFx?.phaseMode === "LINEAR_PHASE_FFT" ? "LINEAR_PHASE_FFT" : "MINIMUM_PHASE",
      useCoreDspV2: src.studioSpatialFx?.useCoreDspV2 !== undefined ? Boolean(src.studioSpatialFx.useCoreDspV2) : true
    },
    aiControlMode: ["MANUAL_CUSTOM", "AUTONOMOUS_AI_AUTOPILOT", "HYBRID_GUIDED_AI"].includes(src.aiControlMode)
      ? src.aiControlMode
      : "MANUAL_CUSTOM",
    gamingFpsMode: {
      enabled: Boolean(src.gamingFpsMode?.enabled),
      profile: ["BGMI", "CODM", "TACTICAL_FPS"].includes(String(src.gamingFpsMode?.profile || "").toUpperCase())
        ? String(src.gamingFpsMode.profile).toUpperCase()
        : "BGMI",
      footstepBoostDb: clampNum(src.gamingFpsMode?.footstepBoostDb, 0, 6.5, 4.2),
      gunshotLimiterEnabled: src.gamingFpsMode?.gunshotLimiterEnabled !== undefined
        ? Boolean(src.gamingFpsMode.gunshotLimiterEnabled)
        : true,
      gunshotThresholdDbfs: clampNum(src.gamingFpsMode?.gunshotThresholdDbfs, -12, -1, -5.5)
    },
    carMode: {
      enabled: Boolean(src.carMode?.enabled),
      roadNoiseLevel: ["CITY", "HIGHWAY", "METRO_TRANSIT", "OPEN_CABIN"].includes(String(src.carMode?.roadNoiseLevel || "").toUpperCase())
        ? String(src.carMode.roadNoiseLevel).toUpperCase()
        : "HIGHWAY",
      cabinPunchEnabled: src.carMode?.cabinPunchEnabled !== undefined ? Boolean(src.carMode.cabinPunchEnabled) : true
    },
    bikeMode: {
      enabled: Boolean(src.bikeMode?.enabled),
      windNoiseHpfHz: clampNum(src.bikeMode?.windNoiseHpfHz, 80, 160, 110),
      ambientAwarenessPassThrough: src.bikeMode?.ambientAwarenessPassThrough !== undefined
        ? Boolean(src.bikeMode.ambientAwarenessPassThrough)
        : true,
      helmetVocalBoostDb: clampNum(src.bikeMode?.helmetVocalBoostDb, 0, 6, 3.5)
    },
    ambientMixer: {
      enabled: Boolean(src.ambientMixer?.enabled),
      masterLevel: clampNum(src.ambientMixer?.masterLevel, 0, 1, 0.35),
      rainLevel: clampNum(src.ambientMixer?.rainLevel, 0, 1, 0.55),
      brownNoiseLevel: clampNum(src.ambientMixer?.brownNoiseLevel, 0, 1, 0.35),
      vinylCrackleLevel: clampNum(src.ambientMixer?.vinylCrackleLevel, 0, 1, 0.15)
    },
    earHealthSafety: {
      maxDbLockEnabled: Boolean(src.earHealthSafety?.maxDbLockEnabled),
      maxBoostDb: clampNum(src.earHealthSafety?.maxBoostDb, 0, 12, 4.5)
    }
  };
}

function sanitizeBandArray(rawArr, min, max) {
  if (!Array.isArray(rawArr)) return new Array(10).fill(0);
  return Array.from({ length: 10 }, (_, i) => Math.round(clampNum(rawArr[i], min, max, 0) * 100) / 100);
}

function clampNum(val, min, max, fallback) {
  const n = Number(val);
  if (!Number.isFinite(n)) return fallback;
  return Math.max(min, Math.min(max, n));
}

export {
  CALIBRATION_ISO_FREQUENCIES_HZ,
  AUDIOGRAM_TEST_FREQUENCIES_HZ,
  TARGET_CURVE_ANCHORS,
  computeTargetCurveMorph,
  evaluateTargetCurveMorphAtHz,
  ReferenceTrackMatchEqEngine,
  interpolate6BandAudiogramTo10Iso,
  buildHearingProfileFrom6Band,
  computePerEarCompensationDb,
  exportHearingProfileJson,
  importHearingProfileJson,
  generateLogSineSweep,
  analyzeMicSweepResponse,
  computeHrtfHeadTrackingOffsetsDb,
  generateDiagnosticSignal,
  classifyBluetoothCodec,
  detectUsbDacProfile,
  resolveHardwareSampleRateLock
};


