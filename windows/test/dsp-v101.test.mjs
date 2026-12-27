import assert from "node:assert/strict";
import fs from "node:fs";
import path from "node:path";
import test from "node:test";
import { fileURLToPath } from "node:url";
import {
  BUILT_IN_PRESETS,
  SmartAutoPresetTracker,
  computeEffectivePreampDb,
  resolvePresetId
} from "../src/shared/dsp-core.mjs";

const windowsRoot = path.resolve(path.dirname(fileURLToPath(import.meta.url)), "..");
const repoRoot = path.resolve(windowsRoot, "..");
const EXPECTED_VERSION = fs.readFileSync(path.join(repoRoot, "VERSION"), "utf8").trim();
const byId = (id) => BUILT_IN_PRESETS.find((preset) => preset.id === id);

test(`Windows package metadata is v${EXPECTED_VERSION} with the requested installer filenames`, () => {
  const pkg = JSON.parse(fs.readFileSync(path.join(windowsRoot, "package.json"), "utf8"));
  const lockPath = path.join(windowsRoot, "package-lock.json");

  assert.equal(pkg.version, EXPECTED_VERSION);
  if (fs.existsSync(lockPath)) {
    const lock = JSON.parse(fs.readFileSync(lockPath, "utf8"));
    assert.equal(lock.version, EXPECTED_VERSION);
  }
  assert.equal(pkg.build.nsis.artifactName, `Equiliser-Setup-v${EXPECTED_VERSION}.exe`);
  assert.equal(pkg.build.msi.artifactName, `Equiliser-v${EXPECTED_VERSION}.msi`);
  assert.equal(pkg.build.portable.artifactName, "Equiliser.exe");
});

test("speaker presets include unified Speaker plus full DSP features (bass boost, makeup gain, spatial, MBC, protection)", () => {
  const unified = byId("speaker_unified");
  const theater = byId("speaker_home_theater");
  const party = byId("speaker_party");
  const small = byId("speaker_small_clarity");

  assert.ok(unified && theater && party && small);
  assert.equal(resolvePresetId("speaker"), "speaker_unified");
  assert.equal(resolvePresetId("speaker_party_large_dj"), "speaker_party");

  assert.deepEqual(unified.bands.map((band) => band.gainDb), [2.5, 4, 2, -1, -0.5, 0.5, 2.5, 3, 2, 1.8]);
  assert.equal(unified.lowCutHz, 45);
  assert.equal(unified.bassBoostPercent, 28);
  assert.equal(unified.virtualizerPercent, 35);
  assert.equal(unified.volumeBoostPercent, 126);
  assert.equal(unified.mbcEnabled, true);

  assert.deepEqual(theater.bands.map((band) => band.gainDb), [4.5, 5.5, 0, -2, -1.5, 0, 3.5, 4, 3, 2.5]);
  assert.equal(theater.lowCutHz, 30);
  assert.equal(theater.bassBoostPercent, 35);
  assert.equal(theater.virtualizerPercent, 55);
  assert.equal(theater.volumeBoostPercent, 126);
  assert.equal(theater.preampDb, 0);
  assert.equal(theater.mbcEnabled, true);

  assert.deepEqual(party.bands.map((band) => band.gainDb), [0, 6.5, 6, 0, -3, 0, 0, 4, 5.5, 4.5]);
  assert.equal(party.lowCutHz, 35);
  assert.equal(party.bassBoostPercent, 45);
  assert.equal(party.virtualizerPercent, 25);
  assert.equal(party.volumeBoostPercent, 133);
  assert.equal(party.preampDb, 0);
  assert.equal(party.limiterEnabled, true);
  assert.equal(party.mbcEnabled, true);

  assert.equal(small.lowCutHz, 70);
  assert.equal(small.bassBoostPercent, 15);
  assert.equal(small.virtualizerPercent, 22);
  assert.equal(small.volumeBoostPercent, 133);
  assert.equal(small.mbcEnabled, true);
  assert.equal(small.bands[2].gainDb, 3);
  assert.equal(small.bands[6].gainDb, 4);
  assert.equal(small.bands[7].gainDb, 3.5);

  for (const preset of [unified, theater, party, small]) {
    assert.equal(preset.autoPreamp, true);
    const eff = computeEffectivePreampDb(preset);
    assert.ok(
      eff >= -4.5 && eff <= 3.5,
      `${preset.name} unity-gain staging out of safe loudness range: ${eff} dB`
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
