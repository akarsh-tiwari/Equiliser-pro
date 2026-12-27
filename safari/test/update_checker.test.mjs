import test from "node:test";
import assert from "node:assert/strict";
import {
  GITHUB_RELEASES_LATEST_URL,
  UPDATE_CHECK_INTERVAL_MS,
  checkLatestSafariRelease,
  createDefaultUpdateCache,
  isNewerVersion,
  parseSafariReleaseJson,
  shouldNotifyForRelease
} from "../shared/update_checker.mjs";

test("Safari update checker: semver comparator and Equiliser-pro endpoint", () => {
  assert.equal(
    GITHUB_RELEASES_LATEST_URL,
    "https://api.github.com/repos/akarsh-tiwari/Equiliser-pro/releases/latest"
  );
  assert.equal(isNewerVersion("v1.0.6", "1.0.5"), true);
  assert.equal(isNewerVersion("1.1.0", "1.0.9"), true);
  assert.equal(isNewerVersion("1.0.5", "1.0.5"), false);
  assert.equal(isNewerVersion("1.0.4", "1.0.5"), false);
});

test("Safari update checker: draft/prerelease skip, ETag/304 cache, throttle & deduplication", async () => {
  const draft = parseSafariReleaseJson({ tag_name: "v1.2.0", draft: true }, "1.0.5");
  assert.equal(draft.skipped, true);
  assert.equal(draft.result, null);

  const pre = parseSafariReleaseJson({ tag_name: "v1.2.0-beta.1", prerelease: true }, "1.0.5");
  assert.equal(pre.skipped, true);
  const preOptIn = parseSafariReleaseJson(
    { tag_name: "v1.2.0-beta.1", prerelease: true },
    "1.0.5",
    { includePrerelease: true }
  );
  assert.equal(preOptIn.skipped, false);
  assert.equal(preOptIn.result?.latestVersion, "1.2.0");

  let callCount = 0;
  let lastHeaders = null;
  let statusMode = 200;
  const mockFetch = async (_url, init) => {
    callCount += 1;
    lastHeaders = init?.headers || {};
    if (statusMode === 200) {
      return {
        ok: true,
        status: 200,
        headers: new Map([["etag", "\"saf-etag-1\""]]),
        json: async () => ({
          tag_name: "v1.0.6",
          draft: false,
          prerelease: false,
          body: "- Safari 18 polish\n- Battery efficiency",
          html_url: "https://github.com/akarsh-tiwari/Equiliser-pro/releases/tag/v1.0.6",
          assets: [
            {
              name: "Equiliser-Pro-v1.0.6-Safari-Extension.zip",
              browser_download_url: "https://github.com/akarsh-tiwari/Equiliser-pro/releases/download/v1.0.6/Equiliser-Pro-v1.0.6-Safari-Extension.zip"
            }
          ]
        })
      };
    }
    return { ok: false, status: 304, headers: new Map([["etag", "\"saf-etag-1\""]]) };
  };

  const t0 = 1_000_000;
  const first = await checkLatestSafariRelease({
    currentVersion: "1.0.5",
    cache: createDefaultUpdateCache(),
    fetchImpl: mockFetch,
    nowMs: t0,
    throttleMs: 0
  });
  assert.equal(callCount, 1);
  assert.equal(first.result.updateAvailable, true);
  assert.equal(first.result.assetName, "Equiliser-Pro-v1.0.6-Safari-Extension.zip");
  assert.equal(lastHeaders.Accept, "application/vnd.github+json");
  assert.match(lastHeaders["User-Agent"], /^EquiliserPro-Safari\//);

  // Within 12h throttle window: no network fetch
  const second = await checkLatestSafariRelease({
    currentVersion: "1.0.5",
    cache: first.cache,
    fetchImpl: mockFetch,
    nowMs: t0 + 60_000,
    throttleMs: UPDATE_CHECK_INTERVAL_MS
  });
  assert.equal(callCount, 1);
  assert.equal(second.result.usedCache, true);

  // After 12h: sends If-None-Match and reuses cached release on 304
  statusMode = 304;
  const third = await checkLatestSafariRelease({
    currentVersion: "1.0.5",
    cache: second.cache,
    fetchImpl: mockFetch,
    nowMs: t0 + UPDATE_CHECK_INTERVAL_MS + 1000,
    throttleMs: UPDATE_CHECK_INTERVAL_MS
  });
  assert.equal(callCount, 2);
  assert.equal(lastHeaders["If-None-Match"], "\"saf-etag-1\"");
  assert.equal(third.result.usedCache, true);
  assert.equal(third.result.latestVersion, "1.0.6");

  // Deduplication and notification toggle
  assert.equal(shouldNotifyForRelease(third.result, third.cache), true);
  const notifiedCache = { ...third.cache, lastNotifiedVersion: "1.0.6" };
  assert.equal(shouldNotifyForRelease(third.result, notifiedCache), false);
  const mutedCache = { ...third.cache, notifyOnNewUpdates: false };
  assert.equal(shouldNotifyForRelease(third.result, mutedCache), false);
});
