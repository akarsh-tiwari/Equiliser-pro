import test from "node:test";
import assert from "node:assert/strict";
import fs from "node:fs";
import path from "node:path";
import { fileURLToPath } from "node:url";

import {
  BUILT_IN_PRESETS,
  RAMP_DURATION_MS,
  RAMP_TIME_CONSTANT_SEC,
  SMART_AUTO_DEBOUNCE_MS,
  SmartAutoPresetTracker,
  effectivePreampDb,
  perceptualMidbandGainDb,
  resolveCanonicalPresetId
} from "../shared/dsp_core.mjs";

const safariDir = path.resolve(path.dirname(fileURLToPath(import.meta.url)), "..");
const repoRoot = path.resolve(safariDir, "..");
const EXPECTED_VERSION = fs.readFileSync(path.join(repoRoot, "VERSION"), "utf8").trim();

test(`Safari manifests declare version ${EXPECTED_VERSION}`, () => {
  for (const manifestPath of ["manifest.json", "extension/manifest.json"]) {
    const manifest = JSON.parse(fs.readFileSync(path.join(safariDir, manifestPath), "utf8"));
    assert.equal(manifest.version, EXPECTED_VERSION, `${manifestPath} must be version ${EXPECTED_VERSION}`);
  }
});

test("speaker presets include unified Speaker plus full DSP features and unity-gain headroom", () => {
  const unified = BUILT_IN_PRESETS.find((preset) => preset.id === "speaker_unified");
  const home = BUILT_IN_PRESETS.find((preset) => preset.id === "speaker_home_theater");
  const party = BUILT_IN_PRESETS.find((preset) => preset.id === "speaker_party");
  const small = BUILT_IN_PRESETS.find((preset) => preset.id === "speaker_small_clarity");

  assert.ok(unified && home && party && small);
  assert.equal(resolveCanonicalPresetId("speaker"), "speaker_unified");
  assert.equal(resolveCanonicalPresetId("speaker_party_large_dj"), "speaker_party");

  assert.deepEqual(unified.bands.map((band) => band.gainDb), [2.5, 4, 2, -1, -0.5, 0.5, 2.5, 3, 2, 1.8]);
  assert.equal(unified.highPassHz, 45);
  assert.equal(unified.bassBoostPercent, 28);
  assert.equal(unified.virtualizerPercent, 35);
  assert.equal(unified.volumeBoostPercent, 126);
  assert.equal(unified.mbcEnabled, true);

  assert.deepEqual(home.bands.map((band) => band.gainDb), [4.5, 5.5, 0, -2, -1.5, 0, 3.5, 4, 3, 2.5]);
  assert.equal(home.highPassHz, 30);
  assert.equal(home.bassBoostPercent, 35);
  assert.equal(home.virtualizerPercent, 55);
  assert.equal(home.volumeBoostPercent, 126);
  assert.equal(home.mbcEnabled, true);

  assert.deepEqual(party.bands.map((band) => band.gainDb), [0, 6.5, 6, 0, -3, 0, 0, 4, 5.5, 4.5]);
  assert.equal(party.highPassHz, 35);
  assert.equal(party.bassBoostPercent, 45);
  assert.equal(party.virtualizerPercent, 25);
  assert.equal(party.volumeBoostPercent, 133);
  assert.equal(party.mbcEnabled, true);

  assert.equal(small.bands[0].gainDb, -10);
  assert.equal(small.bands[1].gainDb, -8);
  assert.equal(small.bands[2].gainDb, 3);
  assert.equal(small.bands[6].gainDb, 4);
  assert.equal(small.bands[7].gainDb, 3.5);
  assert.equal(small.highPassHz, 70);
  assert.equal(small.bassBoostPercent, 15);
  assert.equal(small.virtualizerPercent, 22);
  assert.equal(small.volumeBoostPercent, 133);
  assert.equal(small.mbcEnabled, true);

  for (const preset of [unified, home, party, small]) {
    const effective = effectivePreampDb(
      preset.preampDb,
      preset.autoPreamp,
      preset.bands,
      preset.bassBoostPercent,
      null,
      preset.autoPreampTrimDb
    );
    const midDelta = perceptualMidbandGainDb(preset.bands, preset.bassBoostPercent);
    assert.ok(
      effective + midDelta >= -1.2,
      `${preset.name} should preserve loudness without severe attenuation`
    );
  }
});

test("preset, slider, and spatial DSP ramps settle over 450ms", () => {
  assert.equal(RAMP_DURATION_MS, 450);
  assert.equal(RAMP_TIME_CONSTANT_SEC, 0.15);
});

test("Smart Auto requires a stable preset recommendation for 3.0 seconds", () => {
  assert.equal(SMART_AUTO_DEBOUNCE_MS, 3000);
  const tracker = new SmartAutoPresetTracker({ emaAlpha: 1 });
  const candidate = {
    isActive: true,
    sub: 0.46,
    midBass: 0.24,
    vocal: 0.12,
    presence: 0.1,
    air: 0.08,
    rms: 0.55,
    crest: 0.55,
    centroid: 0.4
  };

  assert.equal(tracker.evaluate(candidate, "studio_flat", { nowMs: 0 }), null);
  assert.equal(tracker.evaluate(candidate, "studio_flat", { nowMs: 2999 }), null);
  assert.equal(tracker.evaluate(candidate, "studio_flat", { nowMs: 3000 }), "sub_bass_cannon_808");
});
