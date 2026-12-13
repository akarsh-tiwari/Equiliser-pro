import assert from "node:assert/strict";
import fs from "node:fs";
import path from "node:path";
import test from "node:test";
import { fileURLToPath } from "node:url";
import {
  BUILT_IN_PRESETS,
  SmartAutoPresetTracker,
  computeEffectivePreampDb
} from "../src/shared/dsp-core.mjs";

const windowsRoot = path.resolve(path.dirname(fileURLToPath(import.meta.url)), "..");
const byId = (id) => BUILT_IN_PRESETS.find((preset) => preset.id === id);

test("Windows package metadata is v1.0.1 with the requested installer filenames", () => {
  const pkg = JSON.parse(fs.readFileSync(path.join(windowsRoot, "package.json"), "utf8"));
  const lock = JSON.parse(fs.readFileSync(path.join(windowsRoot, "package-lock.json"), "utf8"));

  assert.equal(pkg.version, "1.0.1");
  assert.equal(lock.version, "1.0.1");
  assert.equal(pkg.build.nsis.artifactName, "Equiliser-Setup-v1.0.1.exe");
  assert.equal(pkg.build.msi.artifactName, "Equiliser-v1.0.1.msi");
  assert.equal(pkg.build.portable.artifactName, "Equiliser.exe");
});

test("speaker presets include profile bands, protection filters and automatic loudness trim", () => {
  const theater = byId("speaker_home_theater");
  const party = byId("speaker_party");
  const small = byId("speaker_small_clarity");

  assert.ok(theater && party && small);
  assert.deepEqual(theater.bands.map((band) => band.gainDb), [4.5, 5.5, 0, -2, -1.5, 0, 3.5, 4, 3, 2.5]);
  assert.equal(theater.virtualizerPercent, 55);
  assert.equal(theater.preampDb, -3.5);
  assert.deepEqual(party.bands.map((band) => band.gainDb), [0, 6.5, 6, 0, -3, 0, 0, 4, 5.5, 4.5]);
  assert.equal(party.lowCutHz, 30);
  assert.equal(party.preampDb, -4.5);
  assert.equal(party.limiterEnabled, true);
  assert.equal(small.lowCutHz, 60);
  assert.equal(small.bands[2].gainDb, 3);
  assert.equal(small.bands[6].gainDb, 4);
  assert.equal(small.bands[7].gainDb, 3.5);

  for (const preset of [theater, party, small]) {
    assert.equal(preset.autoPreamp, true);
    assert.ok(
      computeEffectivePreampDb(preset) < preset.preampDb,
      `${preset.name} should attenuate EQ boosts to preserve output headroom`
    );
  }
});

test("Smart Auto Mode waits for 3 seconds of stable preset classification", () => {
  const tracker = new SmartAutoPresetTracker({
    minSwitchIntervalMs: 0,
    requiredConfirmations: 1
  });
  const bins = new Array(32).fill(0.08);
  for (let i = 0; i <= 5; i++) bins[i] = 0.9;
  const frame = { isPlaying: true, bins, rms: 0.55, crest: 0.55 };

  assert.equal(tracker.evaluate(frame, "studio_flat", 1000), null);
  assert.equal(tracker.evaluate(frame, "studio_flat", 3999), null);
  assert.equal(tracker.evaluate(frame, "studio_flat", 4000), "sub_bass_cannon_808");
});
