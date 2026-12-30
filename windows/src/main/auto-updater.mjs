import crypto from "node:crypto";
import fs from "node:fs";
import os from "node:os";
import path from "node:path";
import { spawn } from "node:child_process";

export const GITHUB_RELEASES_LATEST_URL =
  "https://api.github.com/repos/akarsh-tiwari/Equiliser-pro/releases/latest";

export const GITHUB_RELEASES_PAGE_URL =
  "https://github.com/akarsh-tiwari/Equiliser-pro/releases";

export const PERIODIC_CHECK_INTERVAL_MS = 12 * 60 * 60 * 1000;
export const STARTUP_CHECK_DELAY_MS = 20 * 1000;

const TRUSTED_DOWNLOAD_HOSTS = new Set([
  "github.com",
  "objects.githubusercontent.com",
  "release-assets.githubusercontent.com",
  "api.github.com"
]);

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

export function isTrustedHttpsDownloadUrl(rawUrl) {
  try {
    const parsed = new URL(String(rawUrl || ""));
    if (parsed.protocol !== "https:") return false;
    if (parsed.username || parsed.password) return false;
    const host = parsed.hostname.toLowerCase();
    if (!TRUSTED_DOWNLOAD_HOSTS.has(host)) return false;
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

export const MAX_INSTALLER_BYTES = 300 * 1024 * 1024;

export function parseSha256SumsText(sumsText) {
  const map = new Map();
  for (const rawLine of String(sumsText || "").split(/\r?\n/)) {
    const line = rawLine.trim();
    if (!line || line.startsWith("#")) continue;
    const match = line.match(/^([a-fA-F0-9]{64})\s+\*?(.+)$/);
    if (match) {
      const digest = match[1].toLowerCase();
      const fileName = path.basename(match[2].trim());
      map.set(fileName, digest);
    }
  }
  return map;
}

export function summarizeReleaseNotes(rawNotes, maxChars = 140) {
  const lines = String(rawNotes || "")
    .split(/\r?\n/)
    .map((line) => line.replace(/^[#*\-\s]+/, "").trim())
    .filter(Boolean);
  if (lines.length === 0) {
    return "A new Equiliser Pro update is available on GitHub.";
  }
  const joined = lines.slice(0, 2).join(" • ");
  if (joined.length > maxChars) {
    return `${joined.slice(0, Math.max(0, maxChars - 1)).trim()}…`;
  }
  return joined;
}

export function computeBufferSha256(buffer) {
  return crypto.createHash("sha256").update(buffer).digest("hex").toLowerCase();
}

export function computeFileSha256(filePath) {
  const data = fs.readFileSync(filePath);
  return computeBufferSha256(data);
}

export function verifyFileSha256(filePath, expectedSha256) {
  const normalized = String(expectedSha256 || "").trim().toLowerCase();
  if (!/^[a-f0-9]{64}$/.test(normalized)) {
    return { verified: false, actualSha256: null, expectedSha256: normalized };
  }
  const actual = computeFileSha256(filePath);
  return {
    verified: crypto.timingSafeEqual(Buffer.from(actual, "utf8"), Buffer.from(normalized, "utf8")),
    actualSha256: actual,
    expectedSha256: normalized
  };
}

/**
 * Selects the preferred Windows installer asset (NSIS Setup .exe or enterprise .msi)
 * from a GitHub Release JSON payload and pairs it with its SHA256SUMS.txt digest.
 */
export function selectWindowsInstallerAsset(releaseJson, preferredChannel = "nsis", checksumMap = new Map()) {
  const assets = Array.isArray(releaseJson?.assets) ? releaseJson.assets : [];
  const nsisAsset = assets.find((a) => /equiliser-setup-v.*\.exe$/i.test(String(a?.name || "")));
  const msiAsset = assets.find((a) => /equiliser-v.*\.msi$/i.test(String(a?.name || "")));
  const portableAsset = assets.find((a) => /^equiliser\.exe$/i.test(String(a?.name || "")));

  let chosen = null;
  let installerType = "nsis";
  if (preferredChannel === "msi" && msiAsset) {
    chosen = msiAsset;
    installerType = "msi";
  } else if (nsisAsset) {
    chosen = nsisAsset;
    installerType = "nsis";
  } else if (msiAsset) {
    chosen = msiAsset;
    installerType = "msi";
  } else if (portableAsset) {
    chosen = portableAsset;
    installerType = "portable";
  }

  if (!chosen) return null;

  const fileName = String(chosen.name || "");
  const assetDigestField = typeof chosen.digest === "string" && chosen.digest.startsWith("sha256:")
    ? chosen.digest.slice("sha256:".length).toLowerCase()
    : null;
  const expectedSha256 = checksumMap.get(fileName) || assetDigestField || null;

  return {
    name: fileName,
    installerType,
    downloadUrl: String(chosen.browser_download_url || ""),
    sizeBytes: Number(chosen.size) || 0,
    expectedSha256
  };
}

export function createDefaultUpdateCache() {
  return {
    etag: null,
    cachedRelease: null,
    cachedChecksumEntries: [],
    lastCheckAtMs: 0,
    lastNotifiedVersion: null,
    notifyOnNewUpdates: true,
    includePrerelease: false
  };
}

export function parseReleaseJson(
  release,
  currentVersion,
  { preferredChannel = "nsis", includePrerelease = false, checksumMap = new Map() } = {}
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
  const installer = selectWindowsInstallerAsset(release, preferredChannel, checksumMap);
  return {
    skipped: false,
    result: {
      currentVersion: normalizeVersion(currentVersion),
      latestVersion,
      updateAvailable: isNewerVersion(latestVersion, currentVersion),
      releaseNotes: String(release.body || ""),
      releaseSummary: summarizeReleaseNotes(release.body || ""),
      releaseUrl: String(release.html_url || GITHUB_RELEASES_PAGE_URL),
      installer,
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

function getResponseHeader(res, name) {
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

export class WindowsAutoUpdater {
  constructor({
    currentVersion,
    preferredChannel = "nsis",
    fetchImpl = globalThis.fetch,
    cacheFilePath = null,
    nowImpl = () => Date.now()
  } = {}) {
    this.currentVersion = String(currentVersion || "1.1.6");
    this.preferredChannel = preferredChannel;
    this.fetchImpl = fetchImpl;
    this.cacheFilePath = cacheFilePath;
    this.nowImpl = nowImpl;
    this.cache = createDefaultUpdateCache();
    this.lastResult = null;
    this.loadCache();
  }

  setCacheFilePath(filePath) {
    this.cacheFilePath = filePath;
    this.loadCache();
  }

  loadCache() {
    if (!this.cacheFilePath) return;
    try {
      if (fs.existsSync(this.cacheFilePath)) {
        const parsed = JSON.parse(fs.readFileSync(this.cacheFilePath, "utf8"));
        this.cache = { ...createDefaultUpdateCache(), ...(parsed || {}) };
      }
    } catch {
    }
  }

  saveCache() {
    if (!this.cacheFilePath) return;
    try {
      fs.mkdirSync(path.dirname(this.cacheFilePath), { recursive: true });
      fs.writeFileSync(this.cacheFilePath, JSON.stringify(this.cache, null, 2), "utf8");
    } catch {
    }
  }

  setNotifyOnNewUpdates(enabled) {
    this.cache.notifyOnNewUpdates = Boolean(enabled);
    this.saveCache();
  }

  setIncludePrerelease(enabled) {
    this.cache.includePrerelease = Boolean(enabled);
    this.saveCache();
  }

  shouldNotifyFor(result) {
    return shouldNotifyForRelease(result, this.cache);
  }

  markNotified(version) {
    this.cache.lastNotifiedVersion = normalizeVersion(version);
    this.saveCache();
  }

  getStatus() {
    return {
      currentVersion: this.currentVersion,
      notifyOnNewUpdates: Boolean(this.cache.notifyOnNewUpdates),
      includePrerelease: Boolean(this.cache.includePrerelease),
      lastCheckAtMs: Number(this.cache.lastCheckAtMs) || 0,
      lastNotifiedVersion: this.cache.lastNotifiedVersion || null,
      lastResult: this.lastResult
    };
  }

  async checkForUpdates({ throttleMs = 0 } = {}) {
    const now = this.nowImpl();
    if (
      throttleMs > 0 &&
      this.cache.lastCheckAtMs > 0 &&
      now - this.cache.lastCheckAtMs < throttleMs &&
      this.cache.cachedRelease
    ) {
      const cachedMap = new Map(this.cache.cachedChecksumEntries || []);
      const parsed = parseReleaseJson(this.cache.cachedRelease, this.currentVersion, {
        preferredChannel: this.preferredChannel,
        includePrerelease: this.cache.includePrerelease,
        checksumMap: cachedMap
      });
      if (parsed.result) {
        this.lastResult = { ...parsed.result, usedCache: true };
        return this.lastResult;
      }
      if (parsed.skipped) {
        this.lastResult = {
          currentVersion: normalizeVersion(this.currentVersion),
          latestVersion: normalizeVersion(this.currentVersion),
          updateAvailable: false,
          releaseNotes: "Latest release is a draft or prerelease and was skipped.",
          releaseSummary: "No newer stable release available.",
          releaseUrl: GITHUB_RELEASES_PAGE_URL,
          installer: null,
          skipped: true,
          usedCache: true
        };
        return this.lastResult;
      }
    }

    const headers = {
      Accept: "application/vnd.github+json",
      "User-Agent": `EquiliserPro-Windows/${normalizeVersion(this.currentVersion)}`
    };
    if (this.cache.etag) {
      headers["If-None-Match"] = this.cache.etag;
    }

    const res = await this.fetchImpl(GITHUB_RELEASES_LATEST_URL, {
      headers,
      signal: AbortSignal.timeout(10000)
    });

    if (res.status === 304 && this.cache.cachedRelease) {
      const newEtag = getResponseHeader(res, "etag");
      if (newEtag) this.cache.etag = newEtag;
      this.cache.lastCheckAtMs = now;
      this.saveCache();

      const cachedMap = new Map(this.cache.cachedChecksumEntries || []);
      const parsed = parseReleaseJson(this.cache.cachedRelease, this.currentVersion, {
        preferredChannel: this.preferredChannel,
        includePrerelease: this.cache.includePrerelease,
        checksumMap: cachedMap
      });
      if (parsed.result) {
        this.lastResult = { ...parsed.result, usedCache: true };
        return this.lastResult;
      }
    }

    if (!res.ok) {
      throw new Error(`GitHub Releases API returned HTTP ${res.status}`);
    }

    const release = await res.json();
    const newEtag = getResponseHeader(res, "etag");
    if (newEtag) this.cache.etag = newEtag;
    this.cache.lastCheckAtMs = now;
    this.cache.cachedRelease = release;

    const assets = Array.isArray(release?.assets) ? release.assets : [];
    let checksumMap = new Map();
    const sumsAsset = assets.find((a) => String(a?.name || "") === "SHA256SUMS.txt");
    if (sumsAsset && isTrustedHttpsDownloadUrl(sumsAsset.browser_download_url)) {
      try {
        const sumsRes = await this.fetchImpl(sumsAsset.browser_download_url, {
          signal: AbortSignal.timeout(8000)
        });
        if (sumsRes.ok) {
          checksumMap = parseSha256SumsText(await sumsRes.text());
        }
      } catch {
      }
    }
    this.cache.cachedChecksumEntries = Array.from(checksumMap.entries());
    this.saveCache();

    const parsed = parseReleaseJson(release, this.currentVersion, {
      preferredChannel: this.preferredChannel,
      includePrerelease: this.cache.includePrerelease,
      checksumMap
    });
    if (parsed.skipped) {
      this.lastResult = {
        currentVersion: normalizeVersion(this.currentVersion),
        latestVersion: normalizeVersion(this.currentVersion),
        updateAvailable: false,
        releaseNotes: "Latest release is a draft or prerelease and was skipped.",
        releaseSummary: "No newer stable release available.",
        releaseUrl: GITHUB_RELEASES_PAGE_URL,
        installer: null,
        skipped: true,
        usedCache: false
      };
      return this.lastResult;
    }

    this.lastResult = { ...parsed.result, usedCache: false };
    return this.lastResult;
  }

  async downloadAndVerifyInstaller(installer, targetDir = os.tmpdir()) {
    if (!installer || !isTrustedHttpsDownloadUrl(installer.downloadUrl)) {
      throw new Error("Refused untrusted installer download URL.");
    }
    if (!installer.expectedSha256 || !/^[a-f0-9]{64}$/i.test(installer.expectedSha256)) {
      throw new Error("Missing expected SHA256 checksum; refusing unverified installer download.");
    }

    const safeFileName = path.basename(installer.name).replace(/[^A-Za-z0-9._-]/g, "_");
    const resolvedDir = path.resolve(targetDir);
    const outPath = path.resolve(resolvedDir, safeFileName);
    if (!outPath.startsWith(resolvedDir + path.sep)) {
      throw new Error("Invalid installer output path.");
    }

    const res = await this.fetchImpl(installer.downloadUrl, {
      signal: AbortSignal.timeout(60000)
    });
    if (!res.ok) {
      throw new Error(`Installer download failed with HTTP ${res.status}`);
    }
    const contentLength = Number(res.headers?.get?.("content-length") || 0);
    if (Number.isFinite(contentLength) && contentLength > MAX_INSTALLER_BYTES) {
      throw new Error("Installer exceeds maximum allowed size (300 MiB).");
    }
    const bytes = Buffer.from(await res.arrayBuffer());
    if (bytes.byteLength > MAX_INSTALLER_BYTES) {
      throw new Error("Installer exceeded maximum allowed size (300 MiB).");
    }
    fs.mkdirSync(resolvedDir, { recursive: true });
    fs.writeFileSync(outPath, bytes);

    const verification = verifyFileSha256(outPath, installer.expectedSha256);
    if (!verification.verified) {
      try {
        fs.unlinkSync(outPath);
      } catch {
      }
      throw new Error(
        `SHA256 verification failed for ${safeFileName} (expected ${verification.expectedSha256}, got ${verification.actualSha256})`
      );
    }

    return {
      filePath: outPath,
      installerType: installer.installerType,
      sha256: verification.actualSha256,
      verified: true
    };
  }

  launchVerifiedInstaller(verifiedResult, { silent = false } = {}) {
    if (!verifiedResult?.verified || !verifiedResult.filePath || !fs.existsSync(verifiedResult.filePath)) {
      throw new Error("Cannot launch unverified installer artifact.");
    }
    if (process.platform !== "win32") {
      return { launched: false, reason: "Non-Windows platform" };
    }
    if (verifiedResult.installerType === "msi") {
      const args = silent
        ? ["/i", verifiedResult.filePath, "/qn", "/norestart"]
        : ["/i", verifiedResult.filePath];
      const child = spawn("msiexec.exe", args, { detached: true, stdio: "ignore", shell: false });
      child.unref();
      return { launched: true, command: "msiexec.exe" };
    }
    const args = silent ? ["/S"] : [];
    const child = spawn(verifiedResult.filePath, args, { detached: true, stdio: "ignore", shell: false });
    child.unref();
    return { launched: true, command: verifiedResult.filePath };
  }
}
