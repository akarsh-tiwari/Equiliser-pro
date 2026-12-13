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
  effectivePreampDb
} from "../shared/dsp_core.mjs";

const safariDir = path.resolve(path.dirname(fileURLToPath(import.meta.url)), "..");

test("Safari manifests declare version 1.0.1", () => {
  for (const manifestPath of ["manifest.json", "extension/manifest.json"]) {
    const manifest = JSON.parse(fs.readFileSync(path.join(safariDir, manifestPath), "utf8"));
    assert.equal(manifest.version, "1.0.1", `${manifestPath} must be version 1.0.1`);
  }
});

test("speaker presets retain their requested EQ curves, rumble cutoffs, and automatic trim", () => {
  const home = BUILT_IN_PRESETS.find((preset) => preset.id === "speaker_home_theater");
  const party = BUILT_IN_PRESETS.find((preset) => preset.id === "speaker_party");
  const small = BUILT_IN_PRESETS.find((preset) => preset.id === "speaker_small_clarity");

  assert.deepEqual(home.bands.map((band) => band.gainDb), [4.5, 5.5, 1, -2, -1.5, 0.8, 3.5, 4, 3, 2.5]);
  assert.equal(home.virtualizerPercent, 55);
  assert.equal(home.autoPreampTrimDb, -3.5);

  assert.deepEqual(party.bands.map((band) => band.gainDb), [0, 6.5, 6, 1, -3, 0.5, 2.5, 4, 5.5, 4.5]);
  assert.equal(party.highPassHz, 30);
  assert.equal(party.autoPreampTrimDb, -4.5);

  assert.equal(small.bands[0].gainDb, -10);
  assert.equal(small.bands[1].gainDb, -8);
  assert.equal(small.bands[2].gainDb, 3);
  assert.equal(small.bands[6].gainDb, 4);
  assert.equal(small.bands[7].gainDb, 3.5);
  assert.equal(small.highPassHz, 60);

  for (const preset of [home, party, small]) {
    const effectiveTrim = effectivePreampDb(
      preset.preampDb,
      preset.autoPreamp,
      preset.bands,
      preset.bassBoostPercent,
      null,
      preset.autoPreampTrimDb
    );
    assert.ok(effectiveTrim <= preset.autoPreampTrimDb, `${preset.name} must apply its trim and peak headroom`);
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
