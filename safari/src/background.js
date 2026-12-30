import {
  STORAGE_KEY,
  LEGACY_STORAGE_KEYS,
  defaultConfig,
  sanitizeConfig
} from "../shared/dsp_core.mjs";
import {
  UPDATE_ALARM_NAME,
  UPDATE_CACHE_STORAGE_KEY,
  UPDATE_CHECK_INTERVAL_MS,
  checkLatestSafariRelease,
  createDefaultUpdateCache,
  normalizeVersion,
  parseSafariReleaseJson,
  shouldNotifyForRelease
} from "../shared/update_checker.mjs";

const api = typeof browser !== "undefined" ? browser : chrome;
let latestConfigSnapshot = null;
let pendingUpdateResult = null;

function getInstalledVersion() {
  try {
    const manifest = api?.runtime?.getManifest?.();
    if (manifest?.version) return String(manifest.version);
  } catch {
  }
  return "1.1.2";
}

async function readUpdateCache() {
  if (!api?.storage?.local) return createDefaultUpdateCache();
  try {
    const stored = await api.storage.local.get([UPDATE_CACHE_STORAGE_KEY]);
    return { ...createDefaultUpdateCache(), ...(stored?.[UPDATE_CACHE_STORAGE_KEY] || {}) };
  } catch {
    return createDefaultUpdateCache();
  }
}

async function writeUpdateCache(cache) {
  if (!api?.storage?.local) return;
  try {
    await api.storage.local.set({ [UPDATE_CACHE_STORAGE_KEY]: cache });
  } catch {
  }
}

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
  latestConfigSnapshot = base;
  syncBadge(base);
  return base;
}

function syncBadge(cfg = latestConfigSnapshot) {
  if (!api?.action?.setBadgeText) return;
  if (pendingUpdateResult?.updateAvailable) {
    api.action.setBadgeText({ text: "NEW" });
    if (api.action.setBadgeBackgroundColor) {
      api.action.setBadgeBackgroundColor({ color: "#FF6B00" });
    }
    return;
  }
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

function maybeShowBrowserNotification(result) {
  if (!api?.notifications?.create) return;
  try {
    api.notifications.create(`equiliser-update-${result.latestVersion}`, {
      type: "basic",
      title: `Equiliser Pro v${result.latestVersion} Available`,
      message: result.releaseSummary || "Open Equiliser Pro to view the latest Safari release."
    });
  } catch {
  }
}

async function runUpdateCheck({ force = false } = {}) {
  const cache = await readUpdateCache();
  if (!force && !cache.notifyOnNewUpdates) {
    return { cache, result: pendingUpdateResult };
  }
  try {
    const { result, cache: nextCache } = await checkLatestSafariRelease({
      currentVersion: getInstalledVersion(),
      cache,
      throttleMs: force ? 0 : UPDATE_CHECK_INTERVAL_MS
    });
    if (result.updateAvailable) {
      pendingUpdateResult = result;
      if (shouldNotifyForRelease(result, nextCache)) {
        nextCache.lastNotifiedVersion = normalizeVersion(result.latestVersion);
        maybeShowBrowserNotification(result);
      }
    } else {
      pendingUpdateResult = null;
    }
    await writeUpdateCache(nextCache);
    syncBadge();
    return { cache: nextCache, result };
  } catch {
    return { cache, result: pendingUpdateResult };
  }
}

function ensureUpdateAlarm() {
  if (!api?.alarms?.create) return;
  try {
    api.alarms.create(UPDATE_ALARM_NAME, { periodInMinutes: 12 * 60 });
  } catch {
  }
}

async function hydratePendingUpdateFromCache() {
  const cache = await readUpdateCache();
  if (cache.cachedRelease) {
    const parsed = parseSafariReleaseJson(cache.cachedRelease, getInstalledVersion(), {
      includePrerelease: cache.includePrerelease
    });
    if (parsed.result?.updateAvailable) {
      pendingUpdateResult = parsed.result;
      syncBadge();
    }
  }
}

api.runtime.onInstalled.addListener(() => {
  ensureMigratedConfig()
    .then(() => {
      ensureUpdateAlarm();
      return runUpdateCheck({ force: false });
    })
    .catch(() => {});
});

if (api.runtime.onStartup) {
  api.runtime.onStartup.addListener(() => {
    ensureMigratedConfig()
      .then(() => {
        ensureUpdateAlarm();
        return runUpdateCheck({ force: false });
      })
      .catch(() => {});
  });
}

if (api.alarms?.onAlarm) {
  api.alarms.onAlarm.addListener((alarm) => {
    if (alarm?.name === UPDATE_ALARM_NAME) {
      runUpdateCheck({ force: false }).catch(() => {});
    }
  });
}

if (api.storage?.onChanged) {
  api.storage.onChanged.addListener((changes) => {
    const ch = changes[STORAGE_KEY] || changes.equiliser_config_v2_2;
    if (ch?.newValue) {
      latestConfigSnapshot = ch.newValue;
      syncBadge(ch.newValue);
    }
  });
}

hydratePendingUpdateFromCache().catch(() => {});

function isTrustedExtensionSender(sender) {
  if (!sender || !api.runtime?.id) return false;
  if (sender.id && sender.id !== api.runtime.id) return false;
  // Content scripts from web pages include sender.tab; privileged messages must come from extension UI/popup only.
  return !sender.tab;
}

api.runtime.onMessage.addListener((msg, sender, sendResponse) => {
  if (msg && msg.type === "EQUILISER_BADGE_SYNC") {
    if (!isTrustedExtensionSender(sender)) {
      sendResponse({ ok: false, error: "unauthorized_sender" });
      return false;
    }
    latestConfigSnapshot = msg;
    syncBadge(msg);
    sendResponse({ ok: true });
    return false;
  }
  if (msg && msg.type === "EQUILISER_GET_UPDATE_STATUS") {
    readUpdateCache().then(async (cache) => {
      let result = pendingUpdateResult;
      if (!result && cache.cachedRelease) {
        const parsed = parseSafariReleaseJson(cache.cachedRelease, getInstalledVersion(), {
          includePrerelease: cache.includePrerelease
        });
        result = parsed.result;
      }
      sendResponse({
        ok: true,
        notifyOnNewUpdates: Boolean(cache.notifyOnNewUpdates),
        lastCheckAtMs: Number(cache.lastCheckAtMs) || 0,
        lastNotifiedVersion: cache.lastNotifiedVersion || null,
        result
      });
    }).catch(() => sendResponse({ ok: false }));
    return true;
  }
  if (msg && msg.type === "EQUILISER_CHECK_UPDATES") {
    if (!isTrustedExtensionSender(sender)) {
      sendResponse({ ok: false, error: "unauthorized_sender" });
      return false;
    }
    runUpdateCheck({ force: Boolean(msg.force) })
      .then((res) => sendResponse({ ok: true, ...res }))
      .catch(() => sendResponse({ ok: false }));
    return true;
  }
  if (msg && msg.type === "EQUILISER_SET_UPDATE_NOTIFY") {
    if (!isTrustedExtensionSender(sender)) {
      sendResponse({ ok: false, error: "unauthorized_sender" });
      return false;
    }
    readUpdateCache().then(async (cache) => {
      const updated = { ...cache, notifyOnNewUpdates: Boolean(msg.enabled) };
      await writeUpdateCache(updated);
      if (updated.notifyOnNewUpdates) {
        ensureUpdateAlarm();
      }
      sendResponse({ ok: true, notifyOnNewUpdates: updated.notifyOnNewUpdates });
    }).catch(() => sendResponse({ ok: false }));
    return true;
  }
  if (msg && msg.type === "EQUILISER_SLEEP_TIMER_EXPIRED") {
    if (!isTrustedExtensionSender(sender)) {
      sendResponse({ ok: false, error: "unauthorized_sender" });
      return false;
    }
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
