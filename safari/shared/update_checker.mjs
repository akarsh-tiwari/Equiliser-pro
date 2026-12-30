export const GITHUB_RELEASES_LATEST_URL =
  "https://api.github.com/repos/akarsh-tiwari/Equiliser-pro/releases/latest";

export const GITHUB_RELEASES_PAGE_URL =
  "https://github.com/akarsh-tiwari/Equiliser-pro/releases";

export const UPDATE_CACHE_STORAGE_KEY = "equiliser_safari_update_cache_v1";
export const UPDATE_CHECK_INTERVAL_MS = 12 * 60 * 60 * 1000;
export const UPDATE_ALARM_NAME = "equiliser_safari_update_check";

const TRUSTED_SAFARI_HOSTS = new Set([
  "github.com",
  "api.github.com",
  "objects.githubusercontent.com",
  "release-assets.githubusercontent.com"
]);

export function isTrustedSafariUpdateUrl(rawUrl) {
  try {
    const parsed = new URL(String(rawUrl || ""));
    if (parsed.protocol !== "https:") return false;
    if (parsed.username || parsed.password) return false;
    const host = parsed.hostname.toLowerCase();
    if (!TRUSTED_SAFARI_HOSTS.has(host)) return false;
    const pathname = (parsed.pathname || "").toLowerCase();
    if (host === "github.com") {
      return pathname === "/akarsh-tiwari/equiliser-pro" || pathname.startsWith("/akarsh-tiwari/equiliser-pro/");
    }
    if (host === "api.github.com") {
      return pathname.startsWith("/repos/akarsh-tiwari/equiliser-pro/");
    }
    return pathname.length > 1;
  } catch {
    return false;
  }
}

export function normalizeVersion(raw) {
  const cleaned = String(raw || "0.0.0")
    .trim()
    .replace(/^v/i, "")
    .split(/[-+]/)[0];
  return cleaned || "0.0.0";
}

export function parseSemver(raw) {
  const cleaned = normalizeVersion(raw);
  const parts = cleaned.split(".").slice(0, 3).map((v) => {
    const n = Number.parseInt(v, 10);
    return Number.isFinite(n) && n >= 0 ? n : 0;
  });
  return [parts[0] || 0, parts[1] || 0, parts[2] || 0];
}

export function isNewerVersion(candidate, current) {
  const lhs = parseSemver(candidate);
  const rhs = parseSemver(current);
  for (let i = 0; i < 3; i += 1) {
    if (lhs[i] !== rhs[i]) return lhs[i] > rhs[i];
  }
  return false;
}

export function summarizeReleaseNotes(rawNotes, maxChars = 140) {
  const lines = String(rawNotes || "")
    .split(/\r?\n/)
    .map((line) => line.replace(/^[#*\-\s]+/, "").trim())
    .filter(Boolean);
  if (lines.length === 0) {
    return "A new Equiliser Pro Safari update is available on GitHub.";
  }
  const joined = lines.slice(0, 2).join(" • ");
  if (joined.length > maxChars) {
    return `${joined.slice(0, Math.max(0, maxChars - 1)).trim()}…`;
  }
  return joined;
}

export function createDefaultUpdateCache() {
  return {
    etag: null,
    cachedRelease: null,
    lastCheckAtMs: 0,
    lastNotifiedVersion: null,
    notifyOnNewUpdates: true,
    includePrerelease: false
  };
}

export function parseSafariReleaseJson(
  release,
  currentVersion,
  { includePrerelease = false } = {}
) {
  if (!release || typeof release !== "object") {
    return { skipped: false, result: null };
  }
  const isDraft = Boolean(release.draft);
  const isPrerelease = Boolean(release.prerelease);
  if (isDraft || (isPrerelease && !includePrerelease)) {
    return { skipped: true, isDraft, isPrerelease, result: null };
  }

  const latestVersion = normalizeVersion(release.tag_name || currentVersion);
  const assets = Array.isArray(release.assets) ? release.assets : [];
  const safariAsset = assets.find((a) => /safari.*\.zip$/i.test(String(a?.name || "")))
    || assets.find((a) => /\.zip$/i.test(String(a?.name || "")));
  const rawReleaseUrl = String(release.html_url || GITHUB_RELEASES_PAGE_URL);
  const releaseUrl = isTrustedSafariUpdateUrl(rawReleaseUrl) ? rawReleaseUrl : GITHUB_RELEASES_PAGE_URL;
  const rawDownloadUrl = safariAsset?.browser_download_url ? String(safariAsset.browser_download_url) : releaseUrl;
  const downloadUrl = isTrustedSafariUpdateUrl(rawDownloadUrl) ? rawDownloadUrl : releaseUrl;

  return {
    skipped: false,
    result: {
      currentVersion: normalizeVersion(currentVersion),
      latestVersion,
      updateAvailable: isNewerVersion(latestVersion, currentVersion),
      releaseNotes: String(release.body || ""),
      releaseSummary: summarizeReleaseNotes(release.body || ""),
      releaseUrl,
      downloadUrl,
      assetName: safariAsset ? String(safariAsset.name || "") : null,
      isDraft,
      isPrerelease
    }
  };
}

export function shouldNotifyForRelease(result, cacheState) {
  if (!cacheState?.notifyOnNewUpdates) return false;
  if (!result?.updateAvailable) return false;
  if (result.isDraft || (result.isPrerelease && !cacheState.includePrerelease)) return false;
  const latest = normalizeVersion(result.latestVersion);
  const last = cacheState.lastNotifiedVersion ? normalizeVersion(cacheState.lastNotifiedVersion) : null;
  return last !== latest;
}

function getHeader(res, name) {
  if (!res?.headers) return null;
  if (typeof res.headers.get === "function") {
    return res.headers.get(name);
  }
  const target = name.toLowerCase();
  for (const [k, v] of Object.entries(res.headers)) {
    if (k.toLowerCase() === target) return String(v);
  }
  return null;
}

export async function checkLatestSafariRelease({
  currentVersion,
  cache = createDefaultUpdateCache(),
  fetchImpl = globalThis.fetch,
  nowMs = Date.now(),
  throttleMs = UPDATE_CHECK_INTERVAL_MS
} = {}) {
  const nextCache = { ...createDefaultUpdateCache(), ...(cache || {}) };

  if (
    throttleMs > 0 &&
    nextCache.lastCheckAtMs > 0 &&
    nowMs - nextCache.lastCheckAtMs < throttleMs &&
    nextCache.cachedRelease
  ) {
    const parsed = parseSafariReleaseJson(nextCache.cachedRelease, currentVersion, {
      includePrerelease: nextCache.includePrerelease
    });
    if (parsed.result) {
      return {
        result: { ...parsed.result, usedCache: true },
        cache: nextCache,
        skipped: false
      };
    }
    if (parsed.skipped) {
      return {
        result: {
          currentVersion: normalizeVersion(currentVersion),
          latestVersion: normalizeVersion(currentVersion),
          updateAvailable: false,
          releaseNotes: "Latest release is a draft or prerelease and was skipped.",
          releaseSummary: "No newer stable release available.",
          releaseUrl: GITHUB_RELEASES_PAGE_URL,
          downloadUrl: GITHUB_RELEASES_PAGE_URL,
          usedCache: true
        },
        cache: nextCache,
        skipped: true
      };
    }
  }

  const headers = {
    Accept: "application/vnd.github+json",
    "User-Agent": `EquiliserPro-Safari/${normalizeVersion(currentVersion)}`
  };
  if (nextCache.etag) {
    headers["If-None-Match"] = nextCache.etag;
  }

  const res = await fetchImpl(GITHUB_RELEASES_LATEST_URL, {
    headers,
    signal: AbortSignal.timeout(12000)
  });
  if (res.status === 304 && nextCache.cachedRelease) {
    const newEtag = getHeader(res, "etag");
    if (newEtag) nextCache.etag = newEtag;
    nextCache.lastCheckAtMs = nowMs;
    const parsed = parseSafariReleaseJson(nextCache.cachedRelease, currentVersion, {
      includePrerelease: nextCache.includePrerelease
    });
    if (parsed.result) {
      return {
        result: { ...parsed.result, usedCache: true },
        cache: nextCache,
        skipped: false
      };
    }
  }

  if (!res.ok) {
    throw new Error(`GitHub Releases API returned HTTP ${res.status}`);
  }

  const release = await res.json();
  const newEtag = getHeader(res, "etag");
  if (newEtag) nextCache.etag = newEtag;
  nextCache.lastCheckAtMs = nowMs;
  nextCache.cachedRelease = release;

  const parsed = parseSafariReleaseJson(release, currentVersion, {
    includePrerelease: nextCache.includePrerelease
  });
  if (parsed.skipped) {
    return {
      result: {
        currentVersion: normalizeVersion(currentVersion),
        latestVersion: normalizeVersion(currentVersion),
        updateAvailable: false,
        releaseNotes: "Latest release is a draft or prerelease and was skipped.",
        releaseSummary: "No newer stable release available.",
        releaseUrl: GITHUB_RELEASES_PAGE_URL,
        downloadUrl: GITHUB_RELEASES_PAGE_URL,
        usedCache: false
      },
      cache: nextCache,
      skipped: true
    };
  }

  return {
    result: { ...parsed.result, usedCache: false },
    cache: nextCache,
    skipped: false
  };
}
