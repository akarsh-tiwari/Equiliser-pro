import crypto from "node:crypto";
import fs from "node:fs";
import os from "node:os";
import path from "node:path";
import { spawn } from "node:child_process";

export const GITHUB_RELEASES_LATEST_URL =
  "https://api.github.com/repos/akarsh-tiwari/Equiliser/releases/latest";

const TRUSTED_DOWNLOAD_HOSTS = new Set([
  "github.com",
  "objects.githubusercontent.com",
  "release-assets.githubusercontent.com",
  "api.github.com"
]);

export function parseSemver(raw) {
  const cleaned = String(raw || "0.0.0")
    .trim()
    .replace(/^v/i, "")
    .split(/[-+]/)[0];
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
    return TRUSTED_DOWNLOAD_HOSTS.has(parsed.hostname.toLowerCase());
  } catch {
    return false;
  }
}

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

export class WindowsAutoUpdater {
  constructor({ currentVersion, preferredChannel = "nsis", fetchImpl = globalThis.fetch } = {}) {
    this.currentVersion = String(currentVersion || "1.0.5");
    this.preferredChannel = preferredChannel;
    this.fetchImpl = fetchImpl;
  }

  async checkForUpdates() {
    const res = await this.fetchImpl(GITHUB_RELEASES_LATEST_URL, {
      headers: {
        Accept: "application/vnd.github+json",
        "User-Agent": `EquiliserPro-Windows/${this.currentVersion}`
      },
      signal: AbortSignal.timeout(10000)
    });
    if (!res.ok) {
      throw new Error(`GitHub Releases API returned HTTP ${res.status}`);
    }
    const release = await res.json();
    const latestVersion = String(release?.tag_name || this.currentVersion).replace(/^v/i, "");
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

    const installer = selectWindowsInstallerAsset(release, this.preferredChannel, checksumMap);
    return {
      currentVersion: this.currentVersion,
      latestVersion,
      updateAvailable: isNewerVersion(latestVersion, this.currentVersion),
      releaseNotes: String(release?.body || ""),
      releaseUrl: String(release?.html_url || "https://github.com/akarsh-tiwari/Equiliser/releases"),
      installer
    };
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
    const bytes = Buffer.from(await res.arrayBuffer());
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
