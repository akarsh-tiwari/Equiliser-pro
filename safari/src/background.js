import {
  STORAGE_KEY,
  LEGACY_STORAGE_KEYS,
  defaultConfig,
  sanitizeConfig
} from "../shared/dsp_core.mjs";

const api = typeof browser !== "undefined" ? browser : chrome;

async function ensureMigratedConfig() {
  if (!api?.storage?.local) return defaultConfig();
  const keys = [STORAGE_KEY, ...LEGACY_STORAGE_KEYS];
  const stored = await api.storage.local.get(keys);
  let raw = stored?.[STORAGE_KEY] || null;
  if (!raw) {
    for (const lk of LEGACY_STORAGE_KEYS) {
      if (stored?.[lk]) {
        raw = stored[lk];
        break;
      }
    }
  }
  const base = raw ? sanitizeConfig(raw) : defaultConfig();
  if (!base.firstLaunchEpochMs) {
    base.firstLaunchEpochMs = Date.now();
  }
  await api.storage.local.set({
    [STORAGE_KEY]: base,
    equiliser_config_v2_2: base
  });
  syncBadge(base);
  return base;
}

function syncBadge(cfg) {
  if (!api?.action?.setBadgeText) return;
  const enabled = Boolean(cfg?.dspEnabled);
  let badgeText = "";
  if (enabled) {
    if (cfg?.karaokeEnabled) badgeText = "VOX";
    else if ((cfg?.volumeBoostPercent || 100) > 100) badgeText = "MAX";
    else badgeText = "EQ";
  }
  api.action.setBadgeText({ text: badgeText });
  if (api.action.setBadgeBackgroundColor) {
    api.action.setBadgeBackgroundColor({
      color: cfg?.karaokeEnabled ? "#FF2E93" : "#00D8A6"
    });
  }
}

api.runtime.onInstalled.addListener(() => {
  ensureMigratedConfig().catch(() => {});
});

if (api.runtime.onStartup) {
  api.runtime.onStartup.addListener(() => {
    ensureMigratedConfig().catch(() => {});
  });
}

if (api.storage?.onChanged) {
  api.storage.onChanged.addListener((changes) => {
    const ch = changes[STORAGE_KEY] || changes.equiliser_config_v2_2;
    if (ch?.newValue) {
      syncBadge(ch.newValue);
    }
  });
}

api.runtime.onMessage.addListener((msg, _sender, sendResponse) => {
  if (msg && msg.type === "EQUILISER_BADGE_SYNC") {
    syncBadge(msg);
    sendResponse({ ok: true });
    return false;
  }
  if (msg && msg.type === "EQUILISER_SLEEP_TIMER_EXPIRED") {
    ensureMigratedConfig().then(async (cfg) => {
      const updated = sanitizeConfig({
        ...cfg,
        sleepTimerEndEpochMs: null,
        sleepTimerDurationMin: 0
      });
      await api.storage.local.set({
        [STORAGE_KEY]: updated,
        equiliser_config_v2_2: updated
      });
    }).catch(() => {});
    sendResponse({ ok: true });
    return false;
  }
  return false;
});
