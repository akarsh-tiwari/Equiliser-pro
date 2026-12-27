import test from "node:test";
import assert from "node:assert/strict";

import {
  AUTOEQ_HEADPHONE_PROFILES,
  suggestAutoEqForDeviceName,
  TARGET_CURVE_ANCHORS,
  computeTargetCurveMorph,
  evaluateTargetCurveMorphAtHz,
  ReferenceTrackMatchEqEngine,
  buildHearingProfileFrom6Band,
  computePerEarCompensationDb,
  exportHearingProfileJson,
  importHearingProfileJson,
  generateLogSineSweep,
  analyzeMicSweepResponse,
  computeHrtfHeadTrackingOffsetsDb,
  generateDiagnosticSignal,
  classifyBluetoothCodec,
  detectUsbDacProfile,
  resolveHardwareSampleRateLock
} from "../src/shared/dsp-core.mjs";

test("Windows Part 5: 500+ AutoEQ models and Bluetooth auto-suggest", () => {
  assert.ok(AUTOEQ_HEADPHONE_PROFILES.length >= 500, `Expected >= 500 profiles, got ${AUTOEQ_HEADPHONE_PROFILES.length}`);
  assert.equal(suggestAutoEqForDeviceName("WH-1000XM5")?.id, "sony_wh1000xm5");
  assert.equal(suggestAutoEqForDeviceName("Aarav's AirPods Pro 2")?.id, "apple_airpods_pro_2");
  assert.equal(suggestAutoEqForDeviceName("boAt Nirvana Ion")?.id, "boat_nirvana_ion");
  assert.equal(suggestAutoEqForDeviceName("Moondrop Chu 2")?.id, "moondrop_chu_2");
  assert.equal(suggestAutoEqForDeviceName("OnePlus Buds Pro 2")?.id, "oneplus_buds_pro_2");
});

test("Windows Part 5: Target Curve Morphing, Tilt, Bass Shelf & 10s Reference Match EQ", () => {
  assert.deepEqual(Object.keys(TARGET_CURVE_ANCHORS), ["HARMAN_2019", "IEF_NEUTRAL", "DIFFUSE_FIELD", "BK_5128"]);
  const morph = computeTargetCurveMorph({
    enabled: true,
    primaryAnchor: "HARMAN_2019",
    secondaryAnchor: "BK_5128",
    morphAmount: 0.5,
    tiltDbPerOct: 1.0,
    bassShelfDb: 4.0
  });
  assert.equal(morph.bandOffsetsDb.length, 10);
  // Golden cross-platform vector: Harman<->B&K5128 (50%), tilt +1.0 dB/oct, bassShelf +4.0 dB
  assert.ok(Math.abs(morph.bandOffsetsDb[0] - 1.74) < 0.02, `Expected 31Hz ~ 1.74 dB, got ${morph.bandOffsetsDb[0]}`);
  assert.ok(Math.abs(morph.bandOffsetsDb[9] - 5.3) < 0.02, `Expected 16kHz ~ 5.30 dB, got ${morph.bandOffsetsDb[9]}`);
  assert.ok(morph.bandOffsetsDb[9] > morph.bandOffsetsDb[5], "Positive tilt must elevate 16 kHz above 1 kHz");
  assert.ok(morph.unityPreampTrimDb <= 0);

  const flatShelf = computeTargetCurveMorph({
    enabled: true,
    primaryAnchor: "HARMAN_2019",
    secondaryAnchor: "BK_5128",
    morphAmount: 0.5,
    tiltDbPerOct: 0.0,
    bassShelfDb: 4.5
  });
  assert.ok(flatShelf.bandOffsetsDb[0] > 7.0, "Bass shelf with neutral tilt must strongly lift 31 Hz");

  const posIef = computeTargetCurveMorph({ enabled: true, morphPosition: 1 / 3 });
  const dualIef = computeTargetCurveMorph({ enabled: true, primaryAnchor: "IEF_NEUTRAL", secondaryAnchor: "IEF_NEUTRAL", morphAmount: 0 });
  assert.deepEqual(posIef.bandOffsetsDb, dualIef.bandOffsetsDb);

  const at1k = evaluateTargetCurveMorphAtHz(1000, { enabled: true, primaryAnchor: "HARMAN_2019", secondaryAnchor: "IEF_NEUTRAL", morphAmount: 0.5 });
  assert.ok(Number.isFinite(at1k));

  const match = new ReferenceTrackMatchEqEngine();
  for (let i = 0; i < 100; i++) {
    match.feedSpectrumFrame([-4, -6, -10, -14, -14, -14, -15, -16, -18, -20], 0.1);
  }
  const solved = match.solveMatchEq();
  assert.equal(solved.capturedSeconds, 10);
  assert.equal(solved.correctionBandDb.length, 10);
  const avg = solved.correctionBandDb.reduce((a, b) => a + b, 0) / 10;
  assert.ok(Math.abs(avg) < 0.2, `Match EQ must preserve unity mean gain, got ${avg}`);
});

test("Windows Part 5: 60s L/R Audiogram hearing_profile.json & Acoustic Sweep Analyzer", () => {
  const profile = buildHearingProfileFrom6Band([5, 5, 10, 20, 45, 55], [5, 5, 5, 5, 5, 5], 0.5);
  const comp = computePerEarCompensationDb(profile);
  assert.ok(comp.leftDb[7] > comp.rightDb[7] + 1.0);
  const roundtrip = importHearingProfileJson(exportHearingProfileJson(profile));
  assert.ok(roundtrip);
  assert.equal(roundtrip.leftEarThresholdsDbHl.length, 10);

  const sweep = generateLogSineSweep(0.25, 48000);
  assert.equal(sweep.length, 12000);
  const res = analyzeMicSweepResponse(sweep, "SPEAKER_RESONANCE", 48000);
  assert.equal(res.correctivePeqDb.length, 10);
});

test("Windows Part 5: Head-Tracked HRTF, Diagnostic Suite & BT/USB-C DAC Hardware Lock", () => {
  const hrtf = computeHrtfHeadTrackingOffsetsDb(4000, 45, 15, true, true);
  assert.notEqual(hrtf.leftDb, hrtf.rightDb);

  const phase180 = generateDiagnosticSignal("LR_PHASE_CHECK", { phaseMode: "OUT_OF_PHASE_180_DEG", durationSec: 0.05 });
  assert.ok(Math.abs(phase180.left[100] + phase180.right[100]) < 1e-6);

  const rattle = generateDiagnosticSignal("BASS_RATTLE_TEST", { freqHz: 40, durationSec: 0.05 });
  assert.ok(rattle.left.some((v) => Math.abs(v) > 0.2));

  const pink = generateDiagnosticSignal("NOISE_GENERATOR", { noiseColor: "PINK", durationSec: 0.05 });
  assert.ok(pink.left.some((v) => Math.abs(v) > 0.05));

  assert.equal(classifyBluetoothCodec("Sony WH-1000XM5").codec, "LDAC_990");
  assert.equal(classifyBluetoothCodec("AirPods Pro 2").codec, "AAC");
  const fiio = detectUsbDacProfile("FiiO KA13 USB DAC", 192000);
  assert.equal(fiio?.brand, "FiiO");
  assert.equal(resolveHardwareSampleRateLock("SR_192K", [48000, 96000, 192000], fiio.maxSampleRateHz), 192000);
  const apple = detectUsbDacProfile("Apple USB-C Audio Dongle", 48000);
  assert.equal(resolveHardwareSampleRateLock("SR_192K", [48000], apple.maxSampleRateHz), 48000);
});
