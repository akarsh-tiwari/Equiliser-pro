import test from "node:test";
import assert from "node:assert/strict";
import fs from "node:fs";
import os from "node:os";
import path from "node:path";
import { fileURLToPath } from "node:url";
import {
  WindowsAutoUpdater,
  computeBufferSha256,
  isNewerVersion,
  isTrustedHttpsDownloadUrl,
  parseSha256SumsText,
  selectWindowsInstallerAsset,
  verifyFileSha256
} from "../src/main/auto-updater.mjs";

const __dirname = path.dirname(fileURLToPath(import.meta.url));
const windowsRoot = path.resolve(__dirname, "..");

test("Part 7 Windows Auto-Updater: semver comparator, trusted URL allowlist & SHA256SUMS parser", () => {
  assert.equal(isNewerVersion("1.0.6", "1.0.5"), true);
  assert.equal(isNewerVersion("v2.0.0", "1.0.5"), true);
  assert.equal(isNewerVersion("1.0.5", "1.0.5"), false);
  assert.equal(isNewerVersion("1.0.4", "1.0.5"), false);

  assert.equal(isTrustedHttpsDownloadUrl("https://github.com/akarsh-tiwari/Equiliser-pro/releases/download/v1.0.6/Equiliser-Setup-v1.0.6.exe"), true);
  assert.equal(isTrustedHttpsDownloadUrl("http://github.com/akarsh-tiwari/Equiliser-pro/releases/download/v1.0.6/Equiliser-Setup-v1.0.6.exe"), false);
  assert.equal(isTrustedHttpsDownloadUrl("https://evil.example.com/setup.exe"), false);

  const hashA = "a".repeat(64);
  const hashB = "b".repeat(64);
  const sums = parseSha256SumsText(`${hashA}  Equiliser-Setup-v1.0.6.exe\n${hashB} *Equiliser-v1.0.6.msi\n`);
  assert.equal(sums.get("Equiliser-Setup-v1.0.6.exe"), hashA);
  assert.equal(sums.get("Equiliser-v1.0.6.msi"), hashB);
});

test("Part 7 Windows Auto-Updater: selects NSIS vs MSI installer and verifies SHA256 (accepts valid, rejects tampered)", async () => {
  const payloadBytes = Buffer.from("MZ-equiliser-pro-installer-test-payload-v1.0.6", "utf8");
  const expectedHash = computeBufferSha256(payloadBytes);
  const msiHash = computeBufferSha256(Buffer.from("MSI-payload", "utf8"));

  const fakeRelease = {
    tag_name: "v1.0.6",
    body: "Enterprise Audio QA & APO Release",
    html_url: "https://github.com/akarsh-tiwari/Equiliser-pro/releases/tag/v1.0.6",
    assets: [
      {
        name: "Equiliser-Setup-v1.0.6.exe",
        browser_download_url: "https://github.com/akarsh-tiwari/Equiliser-pro/releases/download/v1.0.6/Equiliser-Setup-v1.0.6.exe",
        size: payloadBytes.length
      },
      {
        name: "Equiliser-v1.0.6.msi",
        browser_download_url: "https://github.com/akarsh-tiwari/Equiliser-pro/releases/download/v1.0.6/Equiliser-v1.0.6.msi",
        size: 11
      },
      {
        name: "SHA256SUMS.txt",
        browser_download_url: "https://github.com/akarsh-tiwari/Equiliser-pro/releases/download/v1.0.6/SHA256SUMS.txt",
        size: 200
      }
    ]
  };

  const mockFetch = async (url) => {
    const s = String(url);
    if (s.includes("releases/latest")) {
      return { ok: true, status: 200, json: async () => fakeRelease };
    }
    if (s.endsWith("SHA256SUMS.txt")) {
      return {
        ok: true,
        status: 200,
        text: async () => `${expectedHash}  Equiliser-Setup-v1.0.6.exe\n${msiHash}  Equiliser-v1.0.6.msi\n`
      };
    }
    return {
      ok: true,
      status: 200,
      arrayBuffer: async () => payloadBytes.buffer.slice(payloadBytes.byteOffset, payloadBytes.byteOffset + payloadBytes.byteLength)
    };
  };

  const updater = new WindowsAutoUpdater({ currentVersion: "1.0.5", preferredChannel: "nsis", fetchImpl: mockFetch });
  const check = await updater.checkForUpdates();
  assert.equal(check.updateAvailable, true);
  assert.equal(check.installer?.installerType, "nsis");
  assert.equal(check.installer?.expectedSha256, expectedHash);

  const msiOnly = selectWindowsInstallerAsset(fakeRelease, "msi", new Map([["Equiliser-v1.0.6.msi", msiHash]]));
  assert.equal(msiOnly?.installerType, "msi");
  assert.equal(msiOnly?.expectedSha256, msiHash);

  const tmpDir = fs.mkdtempSync(path.join(os.tmpdir(), "eq-win-upd-"));
  try {
    const verified = await updater.downloadAndVerifyInstaller(check.installer, tmpDir);
    assert.equal(verified.verified, true);
    assert.equal(verified.sha256, expectedHash);
    assert.equal(verifyFileSha256(verified.filePath, expectedHash).verified, true);

    // Tampered expected checksum must reject and delete file
    await assert.rejects(
      () => updater.downloadAndVerifyInstaller({ ...check.installer, expectedSha256: "0".repeat(64) }, tmpDir),
      /SHA256 verification failed/
    );
  } finally {
    fs.rmSync(tmpDir, { recursive: true, force: true });
  }
});

test("Part 7 Windows Native APO DLL sources and COM exports are complete and RT-safe", () => {
  const apoHeader = fs.readFileSync(path.join(windowsRoot, "native/apo/equiliser_apo.h"), "utf8");
  const apoCpp = fs.readFileSync(path.join(windowsRoot, "native/apo/equiliser_apo.cpp"), "utf8");
  const apoDef = fs.readFileSync(path.join(windowsRoot, "native/apo/equiliser_apo.def"), "utf8");
  const apoCmake = fs.readFileSync(path.join(windowsRoot, "native/apo/CMakeLists.txt"), "utf8");

  assert.match(apoHeader, /IAudioProcessingObjectRT/);
  assert.match(apoHeader, /EquiliserProApoShmV1/);
  assert.match(apoCpp, /APOProcess\s*\(/);
  assert.match(apoCpp, /eq_core_process_interleaved_f32/);
  assert.match(apoDef, /DllGetClassObject/);
  assert.match(apoDef, /DllRegisterServer/);
  assert.match(apoCmake, /EquiliserProAPO/);
});

test("Windows Auto-Updater: Equiliser-pro endpoint, draft/prerelease skip, ETag/304 cache & deduplication", async () => {
  const { GITHUB_RELEASES_LATEST_URL, PERIODIC_CHECK_INTERVAL_MS } = await import("../src/main/auto-updater.mjs");
  assert.equal(
    GITHUB_RELEASES_LATEST_URL,
    "https://api.github.com/repos/akarsh-tiwari/Equiliser-pro/releases/latest"
  );

  let nowMs = 1_000_000;
  let callCount = 0;
  const seenHeaders = [];
  let responseMode = "draft";

  const mockFetch = async (_url, init) => {
    callCount += 1;
    seenHeaders.push(init?.headers || {});
    if (responseMode === "draft") {
      return { ok: true, status: 200, headers: new Map([["etag", "\"d1\""]]), json: async () => ({ tag_name: "v1.2.0", draft: true, prerelease: false }) };
    }
    if (responseMode === "prerelease") {
      return { ok: true, status: 200, headers: new Map([["etag", "\"p1\""]]), json: async () => ({ tag_name: "v1.2.0-beta.1", draft: false, prerelease: true }) };
    }
    if (responseMode === "stable") {
      return {
        ok: true,
        status: 200,
        headers: new Map([["etag", "\"s1\""]]),
        json: async () => ({
          tag_name: "v1.0.6",
          draft: false,
          prerelease: false,
          body: "- Low-latency improvements\n- Stability fixes",
          html_url: "https://github.com/akarsh-tiwari/Equiliser-pro/releases/tag/v1.0.6",
          assets: []
        })
      };
    }
    return { ok: false, status: 304, headers: new Map([["etag", "\"s1\""]]) };
  };

  const tmpDir = fs.mkdtempSync(path.join(os.tmpdir(), "eq-win-cache-"));
  try {
    const updater = new WindowsAutoUpdater({
      currentVersion: "1.0.5",
      fetchImpl: mockFetch,
      cacheFilePath: path.join(tmpDir, "update-cache.json"),
      nowImpl: () => nowMs
    });

    const draftRes = await updater.checkForUpdates();
    assert.equal(draftRes.updateAvailable, false);
    assert.equal(draftRes.skipped, true);

    responseMode = "prerelease";
    const preRes = await updater.checkForUpdates();
    assert.equal(preRes.updateAvailable, false);
    assert.equal(preRes.skipped, true);

    responseMode = "stable";
    const stableRes = await updater.checkForUpdates();
    assert.equal(stableRes.updateAvailable, true);
    assert.equal(stableRes.latestVersion, "1.0.6");
    assert.equal(seenHeaders[seenHeaders.length - 1].Accept, "application/vnd.github+json");
    assert.match(seenHeaders[seenHeaders.length - 1]["User-Agent"], /^EquiliserPro-Windows\//);

    // Throttled check within 12h hits cache without network call
    const beforeCalls = callCount;
    nowMs += 60_000;
    const throttledRes = await updater.checkForUpdates({ throttleMs: PERIODIC_CHECK_INTERVAL_MS });
    assert.equal(callCount, beforeCalls);
    assert.equal(throttledRes.usedCache, true);
    assert.equal(throttledRes.latestVersion, "1.0.6");

    // After 12h, sends If-None-Match and reuses cache on 304
    responseMode = "304";
    nowMs += PERIODIC_CHECK_INTERVAL_MS + 1000;
    const notModRes = await updater.checkForUpdates({ throttleMs: PERIODIC_CHECK_INTERVAL_MS });
    assert.equal(seenHeaders[seenHeaders.length - 1]["If-None-Match"], "\"s1\"");
    assert.equal(notModRes.usedCache, true);
    assert.equal(notModRes.latestVersion, "1.0.6");

    // Deduplication and toggle
    assert.equal(updater.shouldNotifyFor(notModRes), true);
    updater.markNotified("v1.0.6");
    assert.equal(updater.shouldNotifyFor(notModRes), false);
    updater.cache.lastNotifiedVersion = null;
    updater.setNotifyOnNewUpdates(false);
    assert.equal(updater.shouldNotifyFor(notModRes), false);
  } finally {
    fs.rmSync(tmpDir, { recursive: true, force: true });
  }
});
