import { app, BrowserWindow, globalShortcut, ipcMain, Menu, nativeImage, Notification, powerMonitor, screen, shell, Tray } from "electron";
import fs from "node:fs";
import path from "node:path";
import { fileURLToPath } from "node:url";
import {
  APP_BACKGROUND_THEMES,
  APP_BUILD_VERSION,
  APP_VERSION_LABEL,
  AUTOEQ_CATEGORIES,
  AUTOEQ_HEADPHONE_PROFILES,
  BUILT_IN_PRESETS,
  EDGE_COLOR_THEMES,
  EDGE_TRIGGER_MODES,
  KNOWN_WINDOWS_APPS,
  SIGNATURE_GENRE_SHORTCUTS,
  SleepTimerController,
  SmartAutoPresetTracker,
  SmartSessionCoordinator,
  VISUALIZER_PALETTES,
  VISUALIZER_STYLES,
  classifyEndpointType,
  computePart5EffectiveOffsets,
  createBackupPayload,
  createCustomPresetFromConfig,
  createDefaultWindowsConfig,
  deleteCustomPresetFromList,
  encodePresetToEqProJson,
  encodePresetToShareLink,
  evaluateEngagementPrompts,
  exportGraphicEqText,
  exportHearingProfileJson,
  getAutoEqProfile,
  importHearingProfileJson,
  makeBands,
  mergeBackupPayload,
  normalizeEndpointKey,
  normalizeExeKey,
  parseAutoEqProfile,
  parseIncomingPresetOrBackup,
  recordEngagementLaunch,
  resolvePresetId,
  sanitizePresetObject,
  sanitizeWindowsConfig,
  updateCustomPresetInList
} from "../shared/dsp-core.mjs";
import { WasapiBridge } from "./wasapi-bridge.mjs";
import {
  isTrustedHttpsDownloadUrl,
  PERIODIC_CHECK_INTERVAL_MS,
  STARTUP_CHECK_DELAY_MS,
  WindowsAutoUpdater
} from "./auto-updater.mjs";
import {
  LanStudioServer,
  computePowerModeModifier,
  computeWatchPartyClockSync,
  computeWhoDoseIncrementPercent,
  decryptCloudBackupEnvelope,
  decodeQrStringToPreset,
  encodePresetToQrString,
  encryptCloudBackupEnvelope,
  enforceEarHealthSafetyLock,
  estimateSplDbA
} from "../shared/ecosystem-part6.mjs";
import {
  AI_CONTROL_MODES,
  TrackAlbumSmartMemory,
  WindowsLiteRtV2Engine,
  WindowsProfileIsolationStore,
  ZeroFeelAutoPilotMorpher,
  computeMultiInstrumentAntiMasking,
  synthesizeAiSoundPrompt
} from "../shared/litert-v2-autopilot.mjs";

const moduleDir = typeof __dirname !== "undefined"
  ? __dirname
  : path.dirname(fileURLToPath(import.meta.url));
const ASSETS_DIR = path.resolve(moduleDir, "../../assets");
const RENDERER_DIR = path.resolve(moduleDir, "../renderer");
const COMMUNITY_REMOTE_URL = "https://raw.githubusercontent.com/akarsh-tiwari/Equiliser-pro/main/windows/assets/community_presets.json";

const gotLock = app.requestSingleInstanceLock();
if (!gotLock) {
  app.quit();
}

let mainWindow = null;
let splashWindow = null;
let tray = null;
let edgeOverlays = new Map();
let spectrumTimer = null;
let sessionPollTimer = null;
let sleepTickTimer = null;
let updateStartupTimer = null;
let updatePeriodicTimer = null;
let pendingUpdateInfo = null;
let isQuitting = false;
let previewFrame = null;
let previewExpiresAt = 0;
let lastDefaultOutputId = null;

const wasapi = new WasapiBridge();
const autoPresetTracker = new SmartAutoPresetTracker();
const sessionCoordinator = new SmartSessionCoordinator();
const sleepTimer = new SleepTimerController();
const windowsAutoUpdater = new WindowsAutoUpdater({ currentVersion: app.getVersion() });
const liteRtV2Engine = new WindowsLiteRtV2Engine();
const autoPilotMorpher = new ZeroFeelAutoPilotMorpher(1.6);
const aiIsolationStore = new WindowsProfileIsolationStore();
const trackSmartMemory = new TrackAlbumSmartMemory(100);
let lanStudioServer = null;

let config = createDefaultWindowsConfig();
let currentSleepState = sleepTimer.getSnapshot();
let aiRuntimeStatus = {
  mode: AI_CONTROL_MODES.MANUAL_CUSTOM,
  backendLabel: liteRtV2Engine.accelerator.label,
  lastMorphedBandsDb: new Array(10).fill(0),
  lastPromptTags: [],
  lastProperties: null,
  lastInferenceMs: 0
};
let earHealthStatus = {
  estimatedSplDbA: 35.0,
  dailyDosePercent: 0.0,
  maxDbLockActive: false,
  lastTickMs: 0
};
let lanServerStatus = {
  running: false,
  port: null,
  pin: null
};
let automationStatus = {
  callClarityActive: false,
  activePerAppExe: null,
  activeEndpointType: "SPEAKER",
  activeEndpointName: "Windows Default Audio Output",
  idleSuspended: false,
  lastAutoReason: null
};
let communityStore = {
  upvotedIds: [],
  extraDownloads: {},
  cachedFeed: null
};

function secureWebPreferences(withPreload = false) {
  const prefs = {
    devTools: false,
    contextIsolation: true,
    nodeIntegration: false,
    nodeIntegrationInWorker: false,
    sandbox: true,
    webSecurity: true,
    allowRunningInsecureContent: false
  };
  if (withPreload) {
    prefs.preload = path.join(moduleDir, "preload.cjs");
  }
  return prefs;
}

app.on("web-contents-created", (_event, contents) => {
  contents.on("will-navigate", (navEvent) => {
    navEvent.preventDefault();
  });
  contents.setWindowOpenHandler(() => ({ action: "deny" }));
  contents.on("before-input-event", (event, input) => {
    const ctrlOrCmd = Boolean(input.control || input.meta);
    if (input.key === "F12" || (ctrlOrCmd && input.shift && input.key.toLowerCase() === "i")) {
      event.preventDefault();
    }
  });
});

function configFilePath() {
  return path.join(app.getPath("userData"), "equiliser-config.json");
}

function hearingProfileFilePath() {
  return path.join(app.getPath("userData"), "hearing_profile.json");
}

function aiRulesFilePath() {
  return path.join(app.getPath("userData"), "ai_rules.json");
}

function communityFilePath() {
  return path.join(app.getPath("userData"), "equiliser-community.json");
}

function readBundledCommunityFeed() {
  try {
    const p = path.join(ASSETS_DIR, "community_presets.json");
    if (fs.existsSync(p)) {
      const parsed = JSON.parse(fs.readFileSync(p, "utf8"));
      if (parsed && Array.isArray(parsed.presets)) return parsed;
    }
  } catch {
  }
  return { schemaVersion: 1, updatedAt: "2026-12-08", presets: [] };
}

function loadCommunityFromDisk() {
  try {
    const p = communityFilePath();
    if (fs.existsSync(p)) {
      const parsed = JSON.parse(fs.readFileSync(p, "utf8"));
      communityStore = {
        upvotedIds: Array.isArray(parsed.upvotedIds) ? parsed.upvotedIds : [],
        extraDownloads: parsed.extraDownloads && typeof parsed.extraDownloads === "object" ? parsed.extraDownloads : {},
        cachedFeed: parsed.cachedFeed && Array.isArray(parsed.cachedFeed.presets) ? parsed.cachedFeed : null
      };
    }
  } catch {
  }
}

function saveCommunityToDisk() {
  try {
    fs.mkdirSync(app.getPath("userData"), { recursive: true });
    fs.writeFileSync(communityFilePath(), JSON.stringify(communityStore, null, 2), "utf8");
  } catch {
  }
}

function getDecoratedCommunityFeed() {
  const base = communityStore.cachedFeed && communityStore.cachedFeed.presets?.length
    ? communityStore.cachedFeed
    : readBundledCommunityFeed();
  const upSet = new Set(communityStore.upvotedIds || []);
  const dlMap = communityStore.extraDownloads || {};
  return {
    schemaVersion: base.schemaVersion || 1,
    updatedAt: base.updatedAt || "2026-12-08",
    presets: (base.presets || []).map((item) => {
      const isUpvoted = upSet.has(item.id);
      const extraDl = Number(dlMap[item.id] || 0);
      return {
        ...item,
        upvotes: Math.max(0, (Number(item.upvotes) || 0) + (isUpvoted ? 1 : 0)),
        downloads: Math.max(0, (Number(item.downloads) || 0) + extraDl),
        isUpvotedByUser: isUpvoted
      };
    })
  };
}

function loadConfigFromDisk() {
  try {
    const p = configFilePath();
    if (fs.existsSync(p)) {
      const parsed = JSON.parse(fs.readFileSync(p, "utf8"));
      config = sanitizeWindowsConfig(parsed);
    }
  } catch {
    config = createDefaultWindowsConfig();
  }
  try {
    const hpPath = hearingProfileFilePath();
    if (fs.existsSync(hpPath)) {
      const imported = importHearingProfileJson(fs.readFileSync(hpPath, "utf8"));
      if (imported) {
        config = sanitizeWindowsConfig({ ...config, hearingProfile: imported });
      }
    }
  } catch {
  }
  try {
    const arPath = aiRulesFilePath();
    if (fs.existsSync(arPath)) {
      aiIsolationStore.importAiRulesJson(fs.readFileSync(arPath, "utf8"));
    }
  } catch {
  }
  aiIsolationStore.setMode(config.aiControlMode || AI_CONTROL_MODES.MANUAL_CUSTOM);
  aiRuntimeStatus.mode = aiIsolationStore.mode;
  config = sanitizeWindowsConfig({
    ...config,
    engagement: recordEngagementLaunch(config.engagement, Date.now())
  });
}

function snapshotDeviceMemory(cfg) {
  const devKey = cfg.selectedDeviceId || "default-windows-output";
  const nextMemory = { ...(cfg.deviceProfileMemory || {}) };
  nextMemory[devKey] = {
    activePresetId: cfg.activePresetId,
    bands: (cfg.bands || []).map((b) => ({ ...b })),
    preampDb: cfg.preampDb,
    autoPreamp: cfg.autoPreamp,
    bassBoostPercent: cfg.bassBoostPercent,
    virtualizerPercent: cfg.virtualizerPercent,
    volumeBoostPercent: cfg.volumeBoostPercent,
    mbcEnabled: cfg.mbcEnabled,
    lowCutHz: cfg.lowCutHz,
    autoEqProfileId: cfg.autoEqProfileId,
    binaural3dEnabled: cfg.binaural3dEnabled,
    binauralRoomSizePercent: cfg.binauralRoomSizePercent,
    binauralSurroundIntensityPercent: cfg.binauralSurroundIntensityPercent,
    subBassPunchPercent: cfg.subBassPunchPercent,
    fidelityEnhancerPercent: cfg.fidelityEnhancerPercent,
    nightModeEnabled: cfg.nightModeEnabled,
    karaokeEnabled: cfg.karaokeEnabled,
    karaokeVocalCutPercent: cfg.karaokeVocalCutPercent,
    orbit3dEnabled: cfg.orbit3dEnabled
  };
  return nextMemory;
}

function saveConfigToDisk() {
  try {
    config.deviceProfileMemory = snapshotDeviceMemory(config);
    fs.mkdirSync(app.getPath("userData"), { recursive: true });
    fs.writeFileSync(configFilePath(), JSON.stringify(config, null, 2), "utf8");
    if (config.hearingProfile) {
      fs.writeFileSync(hearingProfileFilePath(), exportHearingProfileJson(config.hearingProfile), "utf8");
    }
    fs.writeFileSync(aiRulesFilePath(), aiIsolationStore.exportAiRulesJson(), "utf8");
  } catch {
  }
}

function applyStartupSetting(enabled) {
  if (process.platform === "win32" || process.platform === "darwin") {
    try {
      app.setLoginItemSettings({
        openAtLogin: Boolean(enabled),
        args: ["--minimized"]
      });
    } catch {
    }
  }
}

function allPresets() {
  return [...BUILT_IN_PRESETS, ...(config.customPresets || [])];
}

function applyPresetToConfig(presetId, { keepAutoMode = false, extraOverrides = {} } = {}) {
  const resolved = resolvePresetId(presetId);
  const preset = allPresets().find((p) => p.id === resolved) || BUILT_IN_PRESETS[0];
  if (!preset) return;
  const presetBoost = Math.max(100, Math.min(200, Math.round(Number(preset.volumeBoostPercent) || 100)));
  config = sanitizeWindowsConfig({
    ...config,
    activePresetId: preset.id,
    autoGenrePresetMode: keepAutoMode ? config.autoGenrePresetMode : false,
    bands: preset.bands,
    preampDb: preset.preampDb ?? 0,
    autoPreamp: preset.autoPreamp ?? true,
    lowCutHz: preset.lowCutHz ?? 0,
    bassBoostPercent: preset.bassBoostPercent ?? 0,
    virtualizerPercent: preset.virtualizerPercent ?? 0,
    volumeBoostPercent: presetBoost,
    volumeBoostWarningAccepted: presetBoost > 100 ? true : config.volumeBoostWarningAccepted,
    mbcEnabled: preset.mbcEnabled !== false,
    subBassPunchPercent: preset.subBassPunchPercent ?? 0,
    fidelityEnhancerPercent: preset.fidelityEnhancerPercent ?? 0,
    limiterEnabled: presetBoost > 100 ? true : (preset.limiterEnabled ?? true),
    stageMode: preset.stageMode ?? "DUAL_PRE_POST",
    ...extraOverrides
  });
}

function pushConfigToNative() {
  const autoProfile = getAutoEqProfile(config.autoEqProfileId);
  const p5 = computePart5EffectiveOffsets(config);
  const p6 = computePowerModeModifier({
    gaming: config.gamingFpsMode,
    car: config.carMode,
    bike: config.bikeMode
  });
  const fx = config.studioSpatialFx || {};
  const earLock = config.earHealthSafety || {};
  const spatial = config.spatialHrtf || {};
  const hw = config.hardwareLock || {};
  const srMap = { SR_48K: 48000, SR_96K: 96000, SR_192K: 192000 };

  const aiActive = config.aiControlMode && config.aiControlMode !== AI_CONTROL_MODES.MANUAL_CUSTOM;
  const effectiveBands = (config.bands || []).map((b, i) => {
    const aiDelta = aiActive ? (Number(aiRuntimeStatus.lastMorphedBandsDb[i]) || 0) : 0;
    const rawGain = (Number(b.gainDb) || 0) + (p6.bandOffsetsDb[i] || 0) + aiDelta;
    const lockedGain = enforceEarHealthSafetyLock(rawGain, Boolean(earLock.maxDbLockEnabled), Number(earLock.maxBoostDb) || 4.5);
    return {
      ...b,
      gainDb: Math.max(-12, Math.min(12, lockedGain))
    };
  });

  const effectiveLowCutHz = Math.max(
    Number(config.lowCutHz) || 0,
    Number(p6.highPassOverrideHz) || 0
  );
  const maxAllowedBoostPct = earLock.maxDbLockEnabled
    ? Math.min(200, Math.round(100 * Math.pow(10, (Number(earLock.maxBoostDb) || 4.5) / 20)))
    : 200;
  const effectiveVolumeBoostPct = Math.min(
    Math.max(100, Number(config.volumeBoostPercent) || 100),
    maxAllowedBoostPct
  );

  earHealthStatus.maxDbLockActive = Boolean(earLock.maxDbLockEnabled);

  wasapi.updateDspConfig({
    ...config,
    bands: effectiveBands,
    lowCutHz: effectiveLowCutHz,
    preampDb: Math.max(-18, Math.min(15, (Number(config.preampDb) || 0) + p6.preampTrimDb)),
    volumeBoostPercent: effectiveVolumeBoostPct,
    limiterEnabled: Boolean(config.limiterEnabled || p6.gunshotLimiterActive || effectiveVolumeBoostPct > 100),
    sleepFadeMultiplier: currentSleepState.active ? currentSleepState.fadeMultiplier : 1.0,
    autoEqGains: autoProfile ? autoProfile.bandGainsDb : new Array(10).fill(0),
    autoEqQs: autoProfile && Array.isArray(autoProfile.bandQs) ? autoProfile.bandQs : new Array(10).fill(1.41),
    targetMorphGains: p5.morphDb,
    matchEqGains: p5.matchEqDb,
    micCalGains: p5.micCalDb,
    leftEarGains: p5.leftEarDb,
    rightEarGains: p5.rightEarDb,
    bs2bEnabled: Boolean(spatial.bs2bEnabled),
    bs2bCutoffHz: Number(spatial.bs2bCutoffHz) || 700,
    bs2bFeedDb: Number(spatial.bs2bFeedDb) || 4.5,
    hrtfEnabled: Boolean(spatial.hrtfEnabled),
    headTrackingEnabled: Boolean(spatial.headTrackingEnabled),
    hrtfAzimuthDeg: Number(spatial.azimuthDeg) || 0,
    hrtfElevationDeg: Number(spatial.elevationDeg) || 0,
    hrtfWet: spatial.hrtfWet !== undefined ? Number(spatial.hrtfWet) : 0.55,
    wasapiExclusiveMode: Boolean(hw.wasapiExclusiveMode),
    hardwareSampleRateLockHz: srMap[String(hw.sampleRateLock || "AUTO").toUpperCase()] || 0,
    dynamicEqEnabled: Boolean(fx.dynamicEqEnabled),
    dynamicEqThresholdDb: Number(fx.dynamicEqThresholdDb ?? -18.0),
    suppressor24BandEnabled: Boolean(fx.suppressor24BandEnabled),
    suppressor24BandDepthPercent: Number(fx.suppressor24BandDepthPercent ?? 35),
    resonanceDepth: Math.max(0, Math.min(1, Number(fx.suppressor24BandDepthPercent ?? 35) / 100)),
    midSideEqEnabled: Boolean(fx.midSideEqEnabled),
    midGainDb: Number(fx.midGainDb ?? 0),
    sideGainDb: Number(fx.sideGainDb ?? 0),
    stereoWidth: 1.0 + (Math.max(0, Math.min(100, Number(config.virtualizerPercent) || 0)) / 100.0) * 0.85,
    analogExciterEnabled: Boolean(fx.analogExciterEnabled),
    analogExciterDrivePercent: Number(fx.analogExciterDrivePercent ?? 28),
    exciterMode: Number.isInteger(fx.exciterMode)
      ? Math.max(0, Math.min(3, fx.exciterMode))
      : (fx.analogExciterEnabled ? 1 : 0),
    exciterDrive: Math.max(0, Math.min(1, Number(fx.analogExciterDrivePercent ?? 28) / 100)),
    firConvolverEnabled: Boolean(fx.firConvolverEnabled),
    firConvolverIrName: String(fx.firConvolverIrName || "Studio Mastering Room"),
    firConvolverWetPercent: Number(fx.firConvolverWetPercent ?? 30),
    firConvolverWet: Math.max(0, Math.min(1, Number(fx.firConvolverWetPercent ?? 30) / 100)),
    phaseMode: fx.phaseMode === "LINEAR_PHASE_FFT" ? "LINEAR_PHASE_FFT" : "MINIMUM_PHASE",
    useCoreDspV2: fx.useCoreDspV2 === true
  });
}

function broadcastRuntimeStatus(extra = {}) {
  if (!mainWindow || mainWindow.isDestroyed()) return;
  mainWindow.webContents.send("equiliser:runtime-status", {
    sleepState: currentSleepState,
    automationStatus,
    aiRuntimeStatus,
    earHealthStatus,
    lanServerStatus,
    engagementPrompts: evaluateEngagementPrompts(config.engagement, config.hasCompletedOnboarding, Date.now()),
    ...extra
  });
}

function broadcastConfig() {
  saveConfigToDisk();
  pushConfigToNative();
  applyStartupSetting(config.launchAtStartup);
  rebuildTrayMenu();
  syncEdgeOverlays();
  if (mainWindow && !mainWindow.isDestroyed()) {
    mainWindow.webContents.send("equiliser:config-changed", config);
  }
  for (const win of edgeOverlays.values()) {
    if (!win.isDestroyed()) {
      win.webContents.send("equiliser:config-changed", config);
    }
  }
  broadcastRuntimeStatus();
}

function getTrayIcon() {
  const icoPath = path.join(ASSETS_DIR, "icon.ico");
  const pngPath = path.join(ASSETS_DIR, "icon.png");
  const target = fs.existsSync(icoPath) ? icoPath : pngPath;
  const img = nativeImage.createFromPath(target);
  return img.resize({ width: 16, height: 16 });
}

function rebuildTrayMenu() {
  if (!tray) return;
  const presets = allPresets();
  const presetItems = presets.map((p) => ({
    label: p.name,
    type: "radio",
    checked: p.id === config.activePresetId,
    click: () => {
      sessionCoordinator.noteUserManualPresetChange(p.id, config.autoEqProfileId);
      applyPresetToConfig(p.id);
      broadcastConfig();
    }
  }));

  const statusSuffix = !config.dspEnabled
    ? "Bypassed"
    : automationStatus.idleSuspended
      ? "15m Idle Suspended"
      : automationStatus.callClarityActive
        ? "Call Clarity Active"
        : "WASAPI Active";

  const contextMenu = Menu.buildFromTemplate([
    {
      label: `Equiliser Pro — ${APP_VERSION_LABEL} (${statusSuffix})`,
      enabled: false
    },
    { type: "separator" },
    {
      label: config.dspEnabled ? "DSP Engine: ON" : "DSP Engine: OFF",
      type: "checkbox",
      checked: config.dspEnabled,
      click: (item) => {
        config = sanitizeWindowsConfig({ ...config, dspEnabled: item.checked });
        broadcastConfig();
      }
    },
    {
      label: "Smart Auto Mode (3.0s stability)",
      type: "checkbox",
      checked: Boolean(config.autoGenrePresetMode),
      click: (item) => {
        autoPresetTracker.reset();
        config = sanitizeWindowsConfig({ ...config, autoGenrePresetMode: item.checked });
        broadcastConfig();
      }
    },
    {
      label: "Auto Call Clarity (VoIP)",
      type: "checkbox",
      checked: config.callClarityMode === "AUTO_VOIP",
      click: (item) => {
        config = sanitizeWindowsConfig({
          ...config,
          callClarityMode: item.checked ? "AUTO_VOIP" : "OFF"
        });
        broadcastConfig();
      }
    },
    {
      label: "Karaoke / Vocal Remover",
      type: "checkbox",
      checked: Boolean(config.karaokeEnabled),
      click: (item) => {
        config = sanitizeWindowsConfig({ ...config, karaokeEnabled: item.checked });
        broadcastConfig();
      }
    },
    {
      label: "3D Binaural Surround",
      type: "checkbox",
      checked: Boolean(config.binaural3dEnabled),
      click: (item) => {
        config = sanitizeWindowsConfig({ ...config, binaural3dEnabled: item.checked });
        broadcastConfig();
      }
    },
    {
      label: "Quick Preset Switch",
      submenu: presetItems
    },
    {
      label: currentSleepState.active
        ? `Sleep Timer (${Math.ceil(currentSleepState.remainingMs / 60000)}m left)`
        : "Sleep Timer",
      submenu: [
        {
          label: "Off",
          type: "radio",
          checked: !currentSleepState.active,
          click: () => handleSleepTimerAction("cancel", 0)
        },
        {
          label: "15 Minutes (15s Fade-Out)",
          click: () => handleSleepTimerAction("start", 15)
        },
        {
          label: "30 Minutes (15s Fade-Out)",
          click: () => handleSleepTimerAction("start", 30)
        },
        {
          label: "60 Minutes (15s Fade-Out)",
          click: () => handleSleepTimerAction("start", 60)
        }
      ]
    },
    { type: "separator" },
    {
      label: "Open Equiliser Pro",
      click: () => showMainWindow()
    },
    {
      label: pendingUpdateInfo
        ? `• Update v${pendingUpdateInfo.latestVersion} Available`
        : "Check for Updates (NSIS / MSI)...",
      click: async () => {
        try {
          if (pendingUpdateInfo) {
            openPendingUpdatePrompt(pendingUpdateInfo);
            return;
          }
          const check = await windowsAutoUpdater.checkForUpdates({ throttleMs: 0 });
          if (check.updateAvailable) {
            pendingUpdateInfo = check;
            rebuildTrayMenu();
            openPendingUpdatePrompt(check);
          }
        } catch {
        }
      }
    },
    {
      label: "Notify on New Updates",
      type: "checkbox",
      checked: windowsAutoUpdater.getStatus().notifyOnNewUpdates,
      click: (item) => {
        windowsAutoUpdater.setNotifyOnNewUpdates(item.checked);
        rebuildTrayMenu();
      }
    },
    {
      label: `What's New in ${APP_VERSION_LABEL}`,
      click: () => {
        showMainWindow();
        if (mainWindow && !mainWindow.isDestroyed()) {
          mainWindow.webContents.send("equiliser:show-whats-new");
        }
      }
    },
    {
      label: "Start with Windows",
      type: "checkbox",
      checked: config.launchAtStartup,
      click: (item) => {
        config = sanitizeWindowsConfig({ ...config, launchAtStartup: item.checked });
        broadcastConfig();
      }
    },
    { type: "separator" },
    {
      label: "Quit Equiliser Pro",
      click: () => {
        isQuitting = true;
        app.quit();
      }
    }
  ]);

  const updateSuffix = pendingUpdateInfo ? ` • Update v${pendingUpdateInfo.latestVersion}` : "";
  tray.setToolTip(`Equiliser Pro (${APP_VERSION_LABEL}) — ${statusSuffix}${updateSuffix}`);
  tray.setContextMenu(contextMenu);
}

function createTray() {
  tray = new Tray(getTrayIcon());
  tray.on("click", () => showMainWindow());
  tray.on("double-click", () => showMainWindow());
  rebuildTrayMenu();
}

function showMainWindow() {
  if (!mainWindow || mainWindow.isDestroyed()) {
    createMainWindow();
    return;
  }
  if (mainWindow.isMinimized()) mainWindow.restore();
  mainWindow.show();
  mainWindow.focus();
  notifyPowerState();
}

function notifyPowerState() {
  const visible = Boolean(mainWindow && !mainWindow.isDestroyed() && mainWindow.isVisible() && !mainWindow.isMinimized());
  if (mainWindow && !mainWindow.isDestroyed()) {
    mainWindow.webContents.send("equiliser:power-state", {
      windowVisible: visible,
      animationsPaused: config.pauseWhenIdle && !visible
    });
  }
}

function createSplashWindow() {
  splashWindow = new BrowserWindow({
    width: 360,
    height: 360,
    frame: false,
    transparent: false,
    backgroundColor: "#000000",
    resizable: false,
    center: true,
    alwaysOnTop: true,
    skipTaskbar: true,
    icon: path.join(ASSETS_DIR, "icon.ico"),
    webPreferences: secureWebPreferences(false)
  });
  splashWindow.loadFile(path.join(RENDERER_DIR, "splash.html"));
}

function createMainWindow() {
  mainWindow = new BrowserWindow({
    width: 1220,
    height: 820,
    minWidth: 1000,
    minHeight: 700,
    show: false,
    frame: false,
    titleBarStyle: "hidden",
    backgroundColor: "#000000",
    icon: path.join(ASSETS_DIR, "icon.ico"),
    webPreferences: secureWebPreferences(true)
  });

  mainWindow.loadFile(path.join(RENDERER_DIR, "index.html"));

  mainWindow.once("ready-to-show", () => {
    const startMinimized = process.argv.includes("--minimized");
    if (splashWindow && !splashWindow.isDestroyed()) {
      splashWindow.close();
      splashWindow = null;
    }
    if (!startMinimized) {
      mainWindow.show();
    }
    notifyPowerState();
  });

  mainWindow.on("minimize", () => notifyPowerState());
  mainWindow.on("restore", () => notifyPowerState());
  mainWindow.on("show", () => notifyPowerState());
  mainWindow.on("hide", () => notifyPowerState());

  mainWindow.on("close", (event) => {
    if (!isQuitting) {
      event.preventDefault();
      mainWindow.hide();
      notifyPowerState();
    }
  });
}

function destroyAllEdgeOverlays() {
  for (const win of edgeOverlays.values()) {
    if (!win.isDestroyed()) {
      win.destroy();
    }
  }
  edgeOverlays.clear();
}

function syncEdgeOverlays() {
  const shouldShow = Boolean(config.dspEnabled && config.edgeGlow?.enabled && !automationStatus.idleSuspended);
  if (!shouldShow) {
    destroyAllEdgeOverlays();
    return;
  }

  const displays = config.edgeGlow.multiMonitor ? screen.getAllDisplays() : [screen.getPrimaryDisplay()];
  const wantedIds = new Set(displays.map((d) => d.id));

  for (const [id, win] of edgeOverlays.entries()) {
    if (!wantedIds.has(id) || win.isDestroyed()) {
      if (!win.isDestroyed()) win.destroy();
      edgeOverlays.delete(id);
    }
  }

  for (const disp of displays) {
    const bounds = disp.bounds;
    let win = edgeOverlays.get(disp.id);
    if (!win || win.isDestroyed()) {
      win = new BrowserWindow({
        x: bounds.x,
        y: bounds.y,
        width: bounds.width,
        height: bounds.height,
        frame: false,
        transparent: true,
        backgroundColor: "#00000000",
        alwaysOnTop: true,
        skipTaskbar: true,
        focusable: false,
        resizable: false,
        movable: false,
        hasShadow: false,
        show: false,
        webPreferences: secureWebPreferences(true)
      });
      win.setAlwaysOnTop(true, "screen-saver");
      win.setIgnoreMouseEvents(true, { forward: true });
      win.loadFile(path.join(RENDERER_DIR, "edge-overlay.html"));
      win.once("ready-to-show", () => {
        if (!win.isDestroyed()) {
          win.webContents.send("equiliser:config-changed", config);
        }
      });
      edgeOverlays.set(disp.id, win);
    } else {
      win.setBounds(bounds);
    }
  }
}

function handleSleepTimerAction(action, minutes) {
  const now = Date.now();
  if (action === "start") {
    currentSleepState = sleepTimer.start(minutes, now);
    if (!config.dspEnabled) {
      config = sanitizeWindowsConfig({ ...config, dspEnabled: true });
    }
  } else if (action === "extend") {
    currentSleepState = sleepTimer.extendMinutes(minutes || 5, now);
  } else {
    currentSleepState = sleepTimer.cancel();
  }
  pushConfigToNative();
  rebuildTrayMenu();
  broadcastRuntimeStatus();
  return currentSleepState;
}

function startSleepTimerLoop() {
  if (sleepTickTimer) clearInterval(sleepTickTimer);
  sleepTickTimer = setInterval(() => {
    if (!currentSleepState.active) return;
    const prevFade = currentSleepState.fadeMultiplier;
    currentSleepState = sleepTimer.tick(Date.now());
    if (currentSleepState.expired) {
      currentSleepState = sleepTimer.cancel();
      config = sanitizeWindowsConfig({ ...config, dspEnabled: false });
      broadcastConfig();
      return;
    }
    if (Math.abs(currentSleepState.fadeMultiplier - prevFade) > 0.005) {
      pushConfigToNative();
    }
    broadcastRuntimeStatus();
  }, 250);
}

function startEndpointAndSessionLoop() {
  if (sessionPollTimer) clearInterval(sessionPollTimer);
  const poll = () => {
    const now = Date.now();
    const devices = wasapi.listDevices();
    const defaultDev = devices.find((d) => d.isDefault) || devices[0] || null;
    const selectedExists = !config.selectedDeviceId ||
      config.selectedDeviceId === "default-windows-output" ||
      devices.some((d) => d.id === config.selectedDeviceId);
    const defaultChanged = Boolean(
      defaultDev && lastDefaultOutputId && defaultDev.id !== lastDefaultOutputId
    );
    const captureNeedsRestart = wasapi.isNativeAvailable() &&
      (!wasapi.isCapturing() || defaultChanged || !selectedExists);
    if (captureNeedsRestart) {
      if (!selectedExists && config.autoDeviceSwitch !== false && defaultDev) {
        config = sanitizeWindowsConfig({ ...config, selectedDeviceId: defaultDev.id });
        broadcastConfig();
      }
      wasapi.stopCapture();
      wasapi.startCapture(config.selectedDeviceId || "");
    }
    lastDefaultOutputId = defaultDev?.id || null;

    const activeDev =
      devices.find((d) => config.selectedDeviceId && d.id === config.selectedDeviceId) ||
      defaultDev ||
      null;

    if (activeDev) {
      automationStatus.activeEndpointType = classifyEndpointType(activeDev);
      automationStatus.activeEndpointName = activeDev.name || "Windows Audio Output";
      const epDecision = sessionCoordinator.evaluateEndpoint(activeDev, config);
      if (epDecision) {
        automationStatus.lastAutoReason = epDecision.reason;
        applyPresetToConfig(epDecision.presetId, {
          keepAutoMode: true,
          extraOverrides: {
            autoEqProfileId: epDecision.autoEqProfileId ?? null
          }
        });
        broadcastConfig();
      }
    }

    const sessions = wasapi.listAppSessions();
    const sessDecision = sessionCoordinator.evaluateSessions(sessions, config, now);
    automationStatus.callClarityActive = sessionCoordinator.callClarityActive;
    automationStatus.activePerAppExe = sessionCoordinator.activePerAppExe;

    if (sessDecision) {
      automationStatus.lastAutoReason = sessDecision.reason;
      const overrides = sessDecision.reason.startsWith("CALL_CLARITY")
        ? { karaokeEnabled: false }
        : {};
      applyPresetToConfig(sessDecision.presetId, {
        keepAutoMode: true,
        extraOverrides: overrides
      });
      broadcastConfig();
    } else {
      broadcastRuntimeStatus({ devices, appSessions: sessions });
    }
  };

  poll();
  sessionPollTimer = setInterval(poll, 2200);
}

function startSpectrumLoop() {
  if (spectrumTimer) clearInterval(spectrumTimer);
  spectrumTimer = setInterval(() => {
    const now = Date.now();
    const usePreview = previewFrame && now < previewExpiresAt;
    const frame = usePreview ? previewFrame : wasapi.getSpectrumFrame();
    const active = Boolean(frame && frame.isPlaying);

    const silenceRes = sessionCoordinator.evaluateSilence(active, config.idleAutoSuspendEnabled, now);
    const nextSuspended = Boolean(frame?.idleSuspended || silenceRes.idleSuspended);
    if (nextSuspended !== automationStatus.idleSuspended) {
      automationStatus.idleSuspended = nextSuspended;
      rebuildTrayMenu();
      syncEdgeOverlays();
      broadcastRuntimeStatus();
    }

    if (
      config.dspEnabled &&
      config.autoGenrePresetMode &&
      active &&
      !sessionCoordinator.callClarityActive &&
      !sessionCoordinator.activePerAppExe
    ) {
      const nextPresetId = autoPresetTracker.evaluate(frame, config.activePresetId, now, config);
      if (nextPresetId) {
        automationStatus.lastAutoReason = "AUTO_GENRE";
        applyPresetToConfig(nextPresetId, { keepAutoMode: true });
        broadcastConfig();
      }
    }

    if (
      config.dspEnabled &&
      active &&
      config.aiControlMode &&
      config.aiControlMode !== AI_CONTROL_MODES.MANUAL_CUSTOM &&
      now - aiRuntimeStatus.lastInferenceMs >= 350
    ) {
      aiRuntimeStatus.lastInferenceMs = now;
      aiIsolationStore.setMode(config.aiControlMode);
      const frameRmsLinear = Number.isFinite(Number(frame?.rms))
        ? Number(frame.rms)
        : (Number.isFinite(Number(frame?.rmsDbfs))
            ? Math.max(0, Math.min(1, 10 ** (Number(frame.rmsDbfs) / 20)))
            : 0.35);
      const frameCrest = Number.isFinite(Number(frame?.crest))
        ? Number(frame.crest)
        : Math.max(1, Math.min(24, Number(frame?.peakDbfs ?? -6) - Number(frame?.rmsDbfs ?? -16)));
      const pred = liteRtV2Engine.predictFromSpectrum(
        Array.isArray(frame?.bins) ? frame.bins : [],
        frameRmsLinear,
        frameCrest
      );
      const antiMask = computeMultiInstrumentAntiMasking(pred.properties);
      const rawCandidate = pred.dspDeltas.peqBandDeltasDb.map((v, i) => v + (antiMask[i] || 0));
      const resolved = aiIsolationStore.resolveEffectiveBands(rawCandidate);
      aiRuntimeStatus.lastMorphedBandsDb = autoPilotMorpher.morph(resolved, now);
      aiRuntimeStatus.lastProperties = pred.properties;
      aiRuntimeStatus.mode = aiIsolationStore.mode;
      pushConfigToNative();
    }

    if (now - earHealthStatus.lastTickMs >= 1000) {
      const dtSec = earHealthStatus.lastTickMs > 0 ? Math.min(5, (now - earHealthStatus.lastTickMs) / 1000) : 1.0;
      earHealthStatus.lastTickMs = now;
      const rmsFrac = active
        ? Math.max(0.05, Math.min(1.0, Number.isFinite(Number(frame?.rms))
            ? Number(frame.rms)
            : (Number.isFinite(Number(frame?.rmsDbfs))
                ? 10 ** (Number(frame.rmsDbfs) / 20)
                : 0.35)))
        : 0.0;
      const volBoostDb = 20 * Math.log10(Math.max(100, Number(config.volumeBoostPercent) || 100) / 100);
      const isHeadphones = automationStatus.activeEndpointType !== "SPEAKER";
      earHealthStatus.estimatedSplDbA = active
        ? Math.round(estimateSplDbA({
            volumeFraction: rmsFrac,
            volumeBoostDb: volBoostDb,
            preampDb: Number(config.preampDb) || 0,
            isHeadphones
          }) * 10) / 10
        : 35.0;
      if (active) {
        earHealthStatus.dailyDosePercent = Math.min(
          999.9,
          Math.round((earHealthStatus.dailyDosePercent + computeWhoDoseIncrementPercent(earHealthStatus.estimatedSplDbA, dtSec)) * 100) / 100
        );
      }
      broadcastRuntimeStatus();
    }

    const enrichedFrame = {
      ...frame,
      idleSuspended: automationStatus.idleSuspended
    };

    const mainVisible = Boolean(mainWindow && !mainWindow.isDestroyed() && mainWindow.isVisible() && !mainWindow.isMinimized());
    if (mainVisible && (!config.pauseWhenIdle || active || usePreview)) {
      mainWindow.webContents.send("equiliser:spectrum-frame", enrichedFrame);
    } else if (mainVisible && config.pauseWhenIdle && !active) {
      mainWindow.webContents.send("equiliser:spectrum-frame", { ...enrichedFrame, isPlaying: false });
    }

    const edgeActive = Boolean(
      config.dspEnabled &&
      config.edgeGlow?.enabled &&
      !automationStatus.idleSuspended &&
      (!config.pauseWhenIdle || active)
    );
    for (const win of edgeOverlays.values()) {
      if (win.isDestroyed()) continue;
      if (edgeActive) {
        if (!win.isVisible()) win.showInactive();
        win.webContents.send("equiliser:spectrum-frame", enrichedFrame);
      } else if (win.isVisible()) {
        win.hide();
      }
    }
  }, 33);
}

function communityItemToPreset(item) {
  return sanitizePresetObject({
    id: `comm_${Math.random().toString(16).slice(2, 10)}`,
    name: item.name || "Community Preset",
    subtitle: `${item.author || "@Community"} • ${item.description || ""}`.trim(),
    category: "Community",
    isBuiltIn: false,
    bands: makeBands(Array.isArray(item.bands) ? item.bands : []),
    preampDb: Number(item.preampDb) || 0,
    autoPreamp: true,
    bassBoostPercent: Number(item.bassBoostPercent) || 0,
    virtualizerPercent: Number(item.virtualizerPercent) || 0,
    limiterEnabled: true,
    stageMode: "DUAL_PRE_POST"
  });
}

function registerIpcHandlers() {
  ipcMain.handle("equiliser:get-state", () => ({
    config,
    versionLabel: APP_VERSION_LABEL,
    buildVersion: APP_BUILD_VERSION,
    themes: APP_BACKGROUND_THEMES,
    autoEqProfiles: AUTOEQ_HEADPHONE_PROFILES,
    autoEqCategories: AUTOEQ_CATEGORIES,
    signatureGenres: SIGNATURE_GENRE_SHORTCUTS,
    knownWindowsApps: KNOWN_WINDOWS_APPS,
    visualizerStyles: VISUALIZER_STYLES,
    visualizerPalettes: VISUALIZER_PALETTES,
    edgeTriggerModes: EDGE_TRIGGER_MODES,
    edgeColorThemes: EDGE_COLOR_THEMES,
    devices: wasapi.listDevices(),
    appSessions: wasapi.listAppSessions(),
    communityFeed: getDecoratedCommunityFeed(),
    sleepState: currentSleepState,
    automationStatus,
    aiRuntimeStatus,
    earHealthStatus,
    lanServerStatus,
    engagementPrompts: evaluateEngagementPrompts(config.engagement, config.hasCompletedOnboarding, Date.now()),
    nativeWasapi: wasapi.isNativeAvailable(),
    platform: process.platform
  }));

  ipcMain.handle("equiliser:update-config", (_e, partial) => {
    const deviceChanged = partial && typeof partial.selectedDeviceId === "string" && partial.selectedDeviceId !== config.selectedDeviceId;
    const renderChanged = partial && typeof partial.renderDeviceId === "string" && partial.renderDeviceId !== config.renderDeviceId;
    const prevHw = config.hardwareLock || {};
    const nextHw = partial?.hardwareLock;
    const hardwareLockChanged = Boolean(
      nextHw &&
      (Boolean(nextHw.wasapiExclusiveMode) !== Boolean(prevHw.wasapiExclusiveMode) ||
        String(nextHw.sampleRateLock || "AUTO") !== String(prevHw.sampleRateLock || "AUTO"))
    );
    const hotkeysChanged = Boolean(partial && partial.globalHotkeys);

    if (partial && partial.autoGenrePresetMode !== undefined) {
      autoPresetTracker.reset();
    }

    if (deviceChanged && config.autoDeviceSwitch !== false) {
      const savedMemory = snapshotDeviceMemory(config);
      const nextDevId = partial.selectedDeviceId || "default-windows-output";
      const restored = savedMemory[nextDevId];
      if (restored) {
        config = sanitizeWindowsConfig({
          ...config,
          ...restored,
          ...partial,
          deviceProfileMemory: savedMemory
        });
      } else {
        config = sanitizeWindowsConfig({
          ...config,
          autoEqProfileId: null,
          ...partial,
          deviceProfileMemory: savedMemory
        });
      }
    } else {
      config = sanitizeWindowsConfig({ ...config, ...partial });
    }

    if (hotkeysChanged) {
      registerGlobalHotkeys();
    }
    broadcastConfig();

    if (deviceChanged || renderChanged || hardwareLockChanged) {
      wasapi.stopCapture();
      wasapi.startCapture(config.selectedDeviceId);
    }
    return config;
  });

  ipcMain.handle("equiliser:load-hearing-profile", () => {
    try {
      const hpPath = hearingProfileFilePath();
      if (fs.existsSync(hpPath)) {
        const raw = fs.readFileSync(hpPath, "utf8");
        const parsed = importHearingProfileJson(raw);
        if (parsed) {
          return { ok: true, profile: parsed, json: exportHearingProfileJson(parsed) };
        }
      }
    } catch {
    }
    return {
      ok: true,
      profile: config.hearingProfile,
      json: exportHearingProfileJson(config.hearingProfile)
    };
  });

  ipcMain.handle("equiliser:save-hearing-profile", (_e, rawJson) => {
    const parsed = importHearingProfileJson(rawJson);
    if (!parsed) {
      return { ok: false, error: "Invalid hearing_profile.json schema or threshold arrays." };
    }
    config = sanitizeWindowsConfig({ ...config, hearingProfile: parsed });
    broadcastConfig();
    return { ok: true, profile: config.hearingProfile, json: exportHearingProfileJson(config.hearingProfile), config };
  });

  ipcMain.handle("equiliser:load-ai-rules", () => ({
    ok: true,
    rules: aiIsolationStore.aiRules,
    json: aiIsolationStore.exportAiRulesJson()
  }));

  ipcMain.handle("equiliser:save-ai-rules", (_e, rawJson) => {
    try {
      const parsed = aiIsolationStore.importAiRulesJson(rawJson);
      saveConfigToDisk();
      return { ok: true, rules: parsed, json: aiIsolationStore.exportAiRulesJson() };
    } catch (err) {
      return { ok: false, error: err?.message || "Invalid ai_rules.json schema." };
    }
  });

  ipcMain.handle("equiliser:load-eqpro-json", () => {
    const active = allPresets().find((p) => p.id === config.activePresetId);
    const snapshot = {
      id: active?.id || "custom_live",
      name: active?.name || "Live Studio Curve",
      subtitle: active?.subtitle || `Equiliser Pro ${APP_VERSION_LABEL}`,
      bands: config.bands,
      preampDb: config.preampDb,
      autoPreamp: config.autoPreamp,
      lowCutHz: config.lowCutHz,
      bassBoostPercent: config.bassBoostPercent,
      virtualizerPercent: config.virtualizerPercent,
      volumeBoostPercent: config.volumeBoostPercent,
      mbcEnabled: config.mbcEnabled,
      limiterEnabled: config.limiterEnabled
    };
    return { ok: true, json: encodePresetToEqProJson(snapshot) };
  });

  ipcMain.handle("equiliser:save-eqpro-json", (_e, rawJson) => {
    try {
      const parsed = parseIncomingPresetOrBackup(rawJson, "Edited .eqpro");
      if (parsed.kind === "backup") {
        const merged = mergeBackupPayload(config, parsed.backup);
        config = sanitizeWindowsConfig({ ...config, ...merged });
      } else {
        const p = parsed.preset;
        config = sanitizeWindowsConfig({
          ...config,
          bands: p.bands,
          preampDb: p.preampDb,
          bassBoostPercent: p.bassBoostPercent,
          virtualizerPercent: p.virtualizerPercent,
          autoGenrePresetMode: false
        });
      }
      broadcastConfig();
      return { ok: true, config };
    } catch (err) {
      return { ok: false, error: err?.message || "Invalid .eqpro JSON." };
    }
  });

  ipcMain.handle("equiliser:ai-action", (_e, { action, payload } = {}) => {
    if (action === "set_mode") {
      const nextMode = Object.values(AI_CONTROL_MODES).includes(payload?.mode)
        ? payload.mode
        : AI_CONTROL_MODES.MANUAL_CUSTOM;
      aiIsolationStore.setMode(nextMode);
      if (nextMode === AI_CONTROL_MODES.MANUAL_CUSTOM) {
        autoPilotMorpher.reset();
        aiRuntimeStatus.lastMorphedBandsDb = new Array(10).fill(0);
      }
      aiRuntimeStatus.mode = nextMode;
      config = sanitizeWindowsConfig({ ...config, aiControlMode: nextMode });
      broadcastConfig();
      return { ok: true, aiRuntimeStatus, config };
    }
    if (action === "apply_prompt") {
      const promptRes = synthesizeAiSoundPrompt(payload?.prompt || "");
      const nextBands = (config.bands || []).map((b, i) => ({
        ...b,
        gainDb: Math.round((promptRes.bandsDb[i] || 0) * 10) / 10
      }));
      aiRuntimeStatus.lastPromptTags = promptRes.matchedTags;
      config = sanitizeWindowsConfig({ ...config, bands: nextBands, autoGenrePresetMode: false });
      broadcastConfig();
      return { ok: true, matchedTags: promptRes.matchedTags, bandsDb: promptRes.bandsDb, aiRuntimeStatus, config };
    }
    if (action === "remember_track" && payload?.title) {
      trackSmartMemory.remember(payload, (config.bands || []).map((b) => b.gainDb));
      return { ok: true };
    }
    return { ok: true, aiRuntimeStatus };
  });

  ipcMain.handle("equiliser:ear-health-reset", () => {
    earHealthStatus.dailyDosePercent = 0.0;
    broadcastRuntimeStatus();
    return earHealthStatus;
  });

  ipcMain.handle("equiliser:watch-party-sync", (_e, { t1Us, t2Us, t3Us, t4Us } = {}) => {
    const nowUs = Date.now() * 1000;
    return computeWatchPartyClockSync(
      Number(t1Us ?? nowUs - 12000),
      Number(t2Us ?? nowUs - 6000),
      Number(t3Us ?? nowUs - 5500),
      Number(t4Us ?? nowUs)
    );
  });

  ipcMain.handle("equiliser:select-preset", (_e, presetId) => {
    sessionCoordinator.noteUserManualPresetChange(presetId, config.autoEqProfileId);
    applyPresetToConfig(presetId);
    broadcastConfig();
    return config;
  });

  ipcMain.handle("equiliser:create-custom-preset", (_e, { name, subtitle }) => {
    const created = createCustomPresetFromConfig(config, name, subtitle);
    const customPresets = [...(config.customPresets || []), created];
    config = sanitizeWindowsConfig({
      ...config,
      customPresets,
      activePresetId: created.id
    });
    broadcastConfig();
    return { preset: created, config };
  });

  ipcMain.handle("equiliser:update-custom-preset", (_e, { presetId, updates }) => {
    const customPresets = updateCustomPresetInList(config.customPresets, presetId, updates, config);
    config = sanitizeWindowsConfig({ ...config, customPresets });
    if (config.activePresetId === presetId && updates?.captureCurrentCurve !== true) {
      applyPresetToConfig(presetId);
    }
    broadcastConfig();
    return config;
  });

  ipcMain.handle("equiliser:delete-custom-preset", (_e, presetId) => {
    const customPresets = deleteCustomPresetFromList(config.customPresets, presetId);
    const nextActive = config.activePresetId === presetId ? "harman_over_ear_2018" : config.activePresetId;
    config = sanitizeWindowsConfig({ ...config, customPresets });
    if (nextActive !== config.activePresetId) {
      applyPresetToConfig(nextActive);
    }
    broadcastConfig();
    return config;
  });

  ipcMain.handle("equiliser:bind-endpoint-preset", (_e, { device, presetId, autoEqProfileId }) => {
    const devKey = normalizeEndpointKey(device);
    const nextBindings = {
      ...(config.bluetoothBindings || {}),
      [devKey]: {
        deviceKey: devKey,
        deviceName: device?.name || devKey,
        endpointType: classifyEndpointType(device),
        presetId: resolvePresetId(presetId || config.activePresetId),
        autoEqProfileId: autoEqProfileId !== undefined ? autoEqProfileId : config.autoEqProfileId
      }
    };
    config = sanitizeWindowsConfig({ ...config, bluetoothBindings: nextBindings });
    broadcastConfig();
    return config;
  });

  ipcMain.handle("equiliser:unbind-endpoint-preset", (_e, deviceKey) => {
    const nextBindings = { ...(config.bluetoothBindings || {}) };
    delete nextBindings[deviceKey];
    config = sanitizeWindowsConfig({ ...config, bluetoothBindings: nextBindings });
    broadcastConfig();
    return config;
  });

  ipcMain.handle("equiliser:set-per-app-eq", (_e, { exeName, presetId }) => {
    const exeKey = normalizeExeKey(exeName);
    if (!exeKey) return config;
    const nextProfiles = { ...(config.perAppEqProfiles || {}) };
    if (!presetId) {
      delete nextProfiles[exeKey];
    } else {
      nextProfiles[exeKey] = resolvePresetId(presetId);
    }
    config = sanitizeWindowsConfig({ ...config, perAppEqProfiles: nextProfiles });
    broadcastConfig();
    return config;
  });

  ipcMain.handle("equiliser:sleep-timer", (_e, { action, minutes }) =>
    handleSleepTimerAction(action, minutes)
  );

  ipcMain.handle("equiliser:import-autoeq", (_e, { rawText, fileName }) => {
    const preset = parseAutoEqProfile(rawText, fileName);
    const customPresets = [...(config.customPresets || []), preset];
    config = sanitizeWindowsConfig({ ...config, customPresets });
    applyPresetToConfig(preset.id);
    broadcastConfig();
    return { preset, config };
  });

  ipcMain.handle("equiliser:import-any", (_e, { rawText, fileName }) => {
    const parsed = parseIncomingPresetOrBackup(rawText, fileName || "Imported Preset");
    if (parsed.kind === "backup") {
      const merged = mergeBackupPayload(config, parsed.backup);
      config = sanitizeWindowsConfig({ ...config, ...merged });
      broadcastConfig();
      return { kind: "backup", config };
    }
    const customPresets = [...(config.customPresets || []), parsed.preset];
    config = sanitizeWindowsConfig({ ...config, customPresets });
    applyPresetToConfig(parsed.preset.id);
    broadcastConfig();
    return { kind: "preset", preset: parsed.preset, config };
  });

  ipcMain.handle("equiliser:export-eqpro", () => {
    const active = allPresets().find((p) => p.id === config.activePresetId) || {
      id: "custom_export",
      name: "Equiliser Studio Curve",
      subtitle: `Exported from Equiliser Pro (${APP_VERSION_LABEL})`,
      bands: config.bands,
      preampDb: config.preampDb,
      autoPreamp: config.autoPreamp,
      bassBoostPercent: config.bassBoostPercent,
      virtualizerPercent: config.virtualizerPercent
    };
    const snapshot = {
      ...active,
      bands: config.bands,
      preampDb: config.preampDb,
      autoPreamp: config.autoPreamp,
      lowCutHz: config.lowCutHz,
      bassBoostPercent: config.bassBoostPercent,
      virtualizerPercent: config.virtualizerPercent,
      volumeBoostPercent: config.volumeBoostPercent,
      mbcEnabled: config.mbcEnabled,
      limiterEnabled: config.limiterEnabled,
      subBassPunchPercent: config.subBassPunchPercent,
      fidelityEnhancerPercent: config.fidelityEnhancerPercent
    };
    const safeBase = String(snapshot.name || "Equiliser_Preset")
      .replace(/[^A-Za-z0-9._ -]/g, "")
      .trim()
      .replace(/\s+/g, "_")
      .slice(0, 48) || "Equiliser_Preset";
    return {
      fileName: `${safeBase}.eqpro`,
      json: encodePresetToEqProJson(snapshot),
      shareLink: encodePresetToShareLink(snapshot)
    };
  });

  ipcMain.handle("equiliser:export-graphic-eq", () => {
    const active = allPresets().find((p) => p.id === config.activePresetId) || { bands: config.bands };
    return exportGraphicEqText({ ...active, bands: config.bands });
  });

  ipcMain.handle("equiliser:export-backup", () => JSON.stringify(createBackupPayload(config), null, 2));

  ipcMain.handle("equiliser:import-backup", (_e, rawJson) => {
    const merged = mergeBackupPayload(config, rawJson);
    config = sanitizeWindowsConfig({ ...config, ...merged });
    broadcastConfig();
    return config;
  });

  ipcMain.handle("equiliser:community-action", async (_e, { action, payload }) => {
    if (action === "refresh") {
      try {
        const res = await fetch(COMMUNITY_REMOTE_URL, {
          headers: { Accept: "application/json" },
          signal: AbortSignal.timeout(3500)
        });
        if (res.ok) {
          const remoteFeed = await res.json();
          if (remoteFeed && Array.isArray(remoteFeed.presets) && remoteFeed.presets.length > 0) {
            communityStore.cachedFeed = remoteFeed;
            saveCommunityToDisk();
            return { feed: getDecoratedCommunityFeed(), fromNetwork: true };
          }
        }
      } catch {
      }
      return { feed: getDecoratedCommunityFeed(), fromNetwork: false };
    }

    if (action === "upvote") {
      const id = String(payload?.presetId || "");
      const upSet = new Set(communityStore.upvotedIds || []);
      if (upSet.has(id)) upSet.delete(id);
      else if (id) upSet.add(id);
      communityStore.upvotedIds = Array.from(upSet);
      saveCommunityToDisk();
      return { feed: getDecoratedCommunityFeed() };
    }

    if (action === "apply_live") {
      const feed = getDecoratedCommunityFeed();
      const found = feed.presets.find((p) => p.id === payload?.presetId);
      if (found) {
        const tempPreset = communityItemToPreset(found);
        config = sanitizeWindowsConfig({
          ...config,
          autoGenrePresetMode: false,
          bands: tempPreset.bands,
          preampDb: tempPreset.preampDb,
          bassBoostPercent: tempPreset.bassBoostPercent,
          virtualizerPercent: tempPreset.virtualizerPercent
        });
        broadcastConfig();
      }
      return { feed, config };
    }

    if (action === "save_custom") {
      const feed = getDecoratedCommunityFeed();
      const found = feed.presets.find((p) => p.id === payload?.presetId);
      if (found) {
        communityStore.extraDownloads[found.id] = (Number(communityStore.extraDownloads[found.id]) || 0) + 1;
        saveCommunityToDisk();
        const saved = communityItemToPreset(found);
        config = sanitizeWindowsConfig({
          ...config,
          customPresets: [...(config.customPresets || []), saved],
          activePresetId: saved.id
        });
        applyPresetToConfig(saved.id);
        broadcastConfig();
      }
      return { feed: getDecoratedCommunityFeed(), config };
    }

    if (action === "encode_submission") {
      const submission = {
        id: `comm_win_${Math.random().toString(16).slice(2, 10)}`,
        name: String(payload?.name || "My Windows Studio Curve").trim() || "My Windows Studio Curve",
        author: String(payload?.author || "@WindowsAudiophile").trim() || "@WindowsAudiophile",
        description: `Submitted from Equiliser Pro for Windows — ${APP_VERSION_LABEL}`,
        tags: ["Windows", "WASAPI", "10-Band"],
        upvotes: 1,
        downloads: 1,
        bands: (config.bands || []).map((b) => b.gainDb),
        preampDb: config.preampDb,
        bassBoostPercent: config.bassBoostPercent,
        virtualizerPercent: config.virtualizerPercent
      };
      return { json: JSON.stringify(submission, null, 2) };
    }

    return { feed: getDecoratedCommunityFeed() };
  });

  ipcMain.handle("equiliser:engagement-action", (_e, action) => {
    const now = Date.now();
    const eng = { ...(config.engagement || {}) };
    if (action === "mark_whats_new_seen") {
      eng.lastSeenBuildVersion = APP_BUILD_VERSION;
    } else if (action === "snooze_rating") {
      eng.ratingSnoozeUntilEpochMs = now + 5 * 24 * 60 * 60 * 1000;
    } else if (action === "dismiss_rating") {
      eng.ratingDismissed = true;
    } else if (action === "rate_now") {
      eng.ratingDismissed = true;
      try {
        shell.openExternal("https://github.com/akarsh-tiwari/Equiliser-pro/issues/new?title=Equiliser+Pro+Windows+Feedback");
      } catch {
      }
    }
    config = sanitizeWindowsConfig({ ...config, engagement: eng });
    broadcastConfig();
    return evaluateEngagementPrompts(config.engagement, config.hasCompletedOnboarding, now);
  });

  ipcMain.handle("equiliser:list-devices", () => wasapi.listDevices());

  ipcMain.handle("equiliser:list-app-sessions", () => wasapi.listAppSessions());

  ipcMain.handle("equiliser:set-app-session-volume", (_e, payload) => {
    const pid = Number(payload?.pid) || 0;
    const volume = Number(payload?.volume ?? 1.0);
    const muted = Boolean(payload?.muted);
    return wasapi.setAppSessionVolume(pid, volume, muted);
  });

  ipcMain.handle("equiliser:window-action", (_e, action) => {
    if (!mainWindow || mainWindow.isDestroyed()) return false;
    if (action === "minimize") mainWindow.minimize();
    else if (action === "maximize") {
      if (mainWindow.isMaximized()) mainWindow.unmaximize();
      else mainWindow.maximize();
    } else if (action === "close") {
      mainWindow.hide();
      notifyPowerState();
    }
    return true;
  });

  ipcMain.on("equiliser:preview-spectrum", (_e, frame) => {
    previewFrame = frame;
    previewExpiresAt = Date.now() + 250;
  });

  // Part 6 Ecosystem IPC: LAN Studio WebSocket Server, QR (.eqpro v2), Encrypted Cloud Sync
  ipcMain.handle("equiliser:lan-start-server", async (_e, port) => {
    if (!lanStudioServer) {
      lanStudioServer = new LanStudioServer({
        getSnapshot: () => config,
        exportBackupJson: () => JSON.stringify(createBackupPayload(config)),
        restoreBackupJson: (raw) => {
          const parsed = parseIncomingPresetOrBackup(raw);
          if (parsed?.kind === "backup") {
            config = sanitizeWindowsConfig(mergeBackupPayload(config, parsed.backup));
            broadcastConfig();
          }
        },
        onCommand: (msg) => {
          if (msg.type === "SET_PRESET" && typeof msg.presetId === "string") {
            applyPresetToConfig(msg.presetId);
            broadcastConfig();
          } else if (msg.type === "SET_DSP_ENABLED" && typeof msg.enabled === "boolean") {
            config = sanitizeWindowsConfig({ ...config, dspEnabled: msg.enabled });
            broadcastConfig();
          } else if (msg.type === "SET_BASS" && Number.isFinite(msg.percent)) {
            config = sanitizeWindowsConfig({ ...config, bassBoostPercent: msg.percent });
            broadcastConfig();
          } else if (msg.type === "SET_PREAMP" && Number.isFinite(msg.preampDb)) {
            config = sanitizeWindowsConfig({ ...config, preampDb: msg.preampDb });
            broadcastConfig();
          } else if (msg.type === "SET_BAND" && Number.isInteger(msg.bandIndex) && Number.isFinite(msg.gainDb)) {
            const bands = (config.bands || []).map((b, i) => (i === msg.bandIndex ? { ...b, gainDb: msg.gainDb } : b));
            config = sanitizeWindowsConfig({ ...config, bands, isModifiedFromPreset: true });
            broadcastConfig();
          }
        }
      });
    }
    const started = await lanStudioServer.start(Number(port) || undefined);
    lanServerStatus = { running: true, port: started.port, pin: started.pin };
    broadcastRuntimeStatus();
    return started;
  });

  ipcMain.handle("equiliser:lan-stop-server", async () => {
    if (lanStudioServer) {
      await lanStudioServer.stop();
      lanStudioServer = null;
    }
    lanServerStatus = { running: false, port: null, pin: null };
    broadcastRuntimeStatus();
    return { stopped: true };
  });

  ipcMain.handle("equiliser:qr-encode-preset", (_e, preset) => encodePresetToQrString(preset));
  ipcMain.handle("equiliser:qr-decode-preset", (_e, rawQr) => decodeQrStringToPreset(rawQr));
  ipcMain.handle("equiliser:cloud-encrypt-backup", (_e, passphrase) => {
    const backupJson = JSON.stringify(createBackupPayload(config));
    return encryptCloudBackupEnvelope(backupJson, passphrase, process.env.COMPUTERNAME || "Windows PC");
  });
  ipcMain.handle("equiliser:cloud-decrypt-backup", (_e, envelopeJson, passphrase) => {
    return decryptCloudBackupEnvelope(envelopeJson, passphrase);
  });

  // Part 7 Auto-Updater IPC (GitHub Releases JSON + ETag + SHA256SUMS.txt verification)
  ipcMain.handle("equiliser:check-updates", async (_e, preferredChannel) => {
    windowsAutoUpdater.preferredChannel = preferredChannel === "msi" ? "msi" : "nsis";
    const result = await windowsAutoUpdater.checkForUpdates({ throttleMs: 0 });
    if (result.updateAvailable) {
      pendingUpdateInfo = result;
      rebuildTrayMenu();
    } else {
      pendingUpdateInfo = null;
      rebuildTrayMenu();
    }
    return result;
  });

  ipcMain.handle("equiliser:get-update-status", () => windowsAutoUpdater.getStatus());

  ipcMain.handle("equiliser:set-update-prefs", (_e, prefs = {}) => {
    if (typeof prefs.notifyOnNewUpdates === "boolean") {
      windowsAutoUpdater.setNotifyOnNewUpdates(prefs.notifyOnNewUpdates);
    }
    if (typeof prefs.includePrerelease === "boolean") {
      windowsAutoUpdater.setIncludePrerelease(prefs.includePrerelease);
    }
    rebuildTrayMenu();
    return windowsAutoUpdater.getStatus();
  });

  ipcMain.handle("equiliser:install-verified-update", async (_e, { silent } = {}) => {
    const trustedInstaller = pendingUpdateInfo?.installer;
    if (!trustedInstaller) {
      throw new Error("No verified update installer is available. Run Check for Updates first.");
    }
    const verified = await windowsAutoUpdater.downloadAndVerifyInstaller(trustedInstaller);
    const launch = windowsAutoUpdater.launchVerifiedInstaller(verified, { silent: Boolean(silent) });
    return { ...verified, ...launch };
  });
}

function openPendingUpdatePrompt(updateInfo) {
  if (!updateInfo) return;
  showMainWindow();
  if (mainWindow && !mainWindow.isDestroyed()) {
    mainWindow.webContents.send("equiliser:update-available", updateInfo);
  }
  const targetUrl = updateInfo.installer?.downloadUrl || updateInfo.releaseUrl;
  if (targetUrl && isTrustedHttpsDownloadUrl(targetUrl)) {
    shell.openExternal(targetUrl);
  }
}

async function runBackgroundUpdateCheck() {
  if (!windowsAutoUpdater.getStatus().notifyOnNewUpdates) return;
  try {
    const check = await windowsAutoUpdater.checkForUpdates({ throttleMs: PERIODIC_CHECK_INTERVAL_MS });
    if (!check.updateAvailable) {
      if (pendingUpdateInfo) {
        pendingUpdateInfo = null;
        rebuildTrayMenu();
      }
      return;
    }
    pendingUpdateInfo = check;
    rebuildTrayMenu();
    if (mainWindow && !mainWindow.isDestroyed()) {
      mainWindow.webContents.send("equiliser:update-available", check);
    }
    if (windowsAutoUpdater.shouldNotifyFor(check)) {
      windowsAutoUpdater.markNotified(check.latestVersion);
      if (Notification.isSupported()) {
        const toast = new Notification({
          title: `Equiliser Pro v${check.latestVersion} Available`,
          body: check.releaseSummary || "Click to download the latest Windows release."
        });
        toast.on("click", () => openPendingUpdatePrompt(check));
        toast.show();
      }
    }
  } catch {
  }
}

function startPeriodicUpdateChecks() {
  if (updateStartupTimer) clearTimeout(updateStartupTimer);
  if (updatePeriodicTimer) clearInterval(updatePeriodicTimer);
  updateStartupTimer = setTimeout(() => {
    runBackgroundUpdateCheck();
  }, STARTUP_CHECK_DELAY_MS);
  updatePeriodicTimer = setInterval(() => {
    runBackgroundUpdateCheck();
  }, PERIODIC_CHECK_INTERVAL_MS);
}

app.on("second-instance", () => {
  showMainWindow();
});

function registerGlobalHotkeys() {
  try {
    globalShortcut.unregisterAll();
    if (!config.globalHotkeys?.enabled) return;
    const hk = config.globalHotkeys;
    if (hk.toggleBypass) {
      globalShortcut.register(hk.toggleBypass, () => {
        config = sanitizeWindowsConfig({ ...config, dspEnabled: !config.dspEnabled });
        broadcastConfig();
      });
    }
    if (hk.toggleSurround) {
      globalShortcut.register(hk.toggleSurround, () => {
        config = sanitizeWindowsConfig({ ...config, binaural3dEnabled: !config.binaural3dEnabled });
        broadcastConfig();
      });
    }
    if (hk.toggleNightMode) {
      globalShortcut.register(hk.toggleNightMode, () => {
        config = sanitizeWindowsConfig({ ...config, nightModeEnabled: !config.nightModeEnabled });
        broadcastConfig();
      });
    }
    if (hk.cyclePreset) {
      globalShortcut.register(hk.cyclePreset, () => {
        const list = allPresets();
        if (list.length === 0) return;
        const idx = list.findIndex((p) => p.id === config.activePresetId);
        const next = list[(idx + 1) % list.length];
        sessionCoordinator.noteUserManualPresetChange(next.id, config.autoEqProfileId);
        applyPresetToConfig(next.id);
        broadcastConfig();
      });
    }
  } catch {
  }
}

app.whenReady().then(() => {
  loadConfigFromDisk();
  loadCommunityFromDisk();
  saveConfigToDisk();
  registerIpcHandlers();
  createSplashWindow();
  createTray();
  createMainWindow();

  pushConfigToNative();
  wasapi.startCapture(config.selectedDeviceId);
  registerGlobalHotkeys();
  syncEdgeOverlays();
  startSpectrumLoop();
  windowsAutoUpdater.setCacheFilePath(path.join(app.getPath("userData"), "equiliser-update-cache.json"));
  startEndpointAndSessionLoop();
  startSleepTimerLoop();
  startPeriodicUpdateChecks();

  screen.on("display-added", () => syncEdgeOverlays());
  screen.on("display-removed", () => syncEdgeOverlays());
  screen.on("display-metrics-changed", () => syncEdgeOverlays());

  powerMonitor.on("suspend", () => {
    wasapi.stopCapture();
    destroyAllEdgeOverlays();
  });
  powerMonitor.on("resume", () => {
    wasapi.startCapture(config.selectedDeviceId);
    syncEdgeOverlays();
  });
});

app.on("before-quit", () => {
  isQuitting = true;
  try {
    globalShortcut.unregisterAll();
  } catch {
  }
  if (updateStartupTimer) {
    clearTimeout(updateStartupTimer);
    updateStartupTimer = null;
  }
  for (const t of [spectrumTimer, sessionPollTimer, sleepTickTimer, updatePeriodicTimer]) {
    if (t) clearInterval(t);
  }
  spectrumTimer = null;
  sessionPollTimer = null;
  sleepTickTimer = null;
  updatePeriodicTimer = null;
  wasapi.stopCapture();
  if (lanStudioServer) {
    lanStudioServer.stop().catch(() => {});
    lanStudioServer = null;
  }
  destroyAllEdgeOverlays();
  if (tray) {
    tray.destroy();
    tray = null;
  }
});

app.on("window-all-closed", () => {
  if (!isQuitting && !tray && process.platform !== "darwin") app.quit();
});
