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
} from "../shared/dsp_core.mjs";

test("Safari Part 5: 500+ AutoEQ models and Bluetooth auto-suggest", () => {
  assert.ok(AUTOEQ_HEADPHONE_PROFILES.length >= 500, `Expected >= 500 profiles, got ${AUTOEQ_HEADPHONE_PROFILES.length}`);
  assert.equal(suggestAutoEqForDeviceName("WH-1000XM5")?.id, "sony_wh1000xm5");
  assert.equal(suggestAutoEqForDeviceName("Aarav's AirPods Pro 2")?.id, "apple_airpods_pro_2");
  assert.equal(suggestAutoEqForDeviceName("boAt Nirvana Ion")?.id, "boat_nirvana_ion");
  assert.equal(suggestAutoEqForDeviceName("Moondrop Chu 2")?.id, "moondrop_chu_2");
  assert.equal(suggestAutoEqForDeviceName("Nothing Ear (2024)")?.id, "nothing_ear_2024");
});

test("Safari Part 5: Target Curve Morphing, Tilt, Bass Shelf & 10s Reference Match EQ", () => {
  assert.deepEqual(Object.keys(TARGET_CURVE_ANCHORS), ["HARMAN_2019", "IEF_NEUTRAL", "DIFFUSE_FIELD", "BK_5128"]);
  const morph = computeTargetCurveMorph({
    enabled: true,
    primaryAnchor: "HARMAN_2019",
    secondaryAnchor: "DIFFUSE_FIELD",
    morphAmount: 0.5,
    tiltDbPerOct: -0.8,
    bassShelfDb: 3.5
  });
  assert.equal(morph.bandOffsetsDb.length, 10);
  assert.ok(morph.unityPreampTrimDb <= 0);
  const golden = computeTargetCurveMorph({
    enabled: true,
    primaryAnchor: "HARMAN_2019",
    secondaryAnchor: "BK_5128",
    morphAmount: 0.5,
    tiltDbPerOct: 1.0,
    bassShelfDb: 4.0
  });
  assert.ok(Math.abs(golden.bandOffsetsDb[0] - 1.74) < 0.02);
  assert.ok(Math.abs(golden.bandOffsetsDb[9] - 5.3) < 0.02);
  const posIef = computeTargetCurveMorph({ enabled: true, morphPosition: 1 / 3 });
  const dualIef = computeTargetCurveMorph({ enabled: true, primaryAnchor: "IEF_NEUTRAL", secondaryAnchor: "IEF_NEUTRAL", morphAmount: 0 });
  assert.deepEqual(posIef.bandOffsetsDb, dualIef.bandOffsetsDb);

  const at2k = evaluateTargetCurveMorphAtHz(2000, { enabled: true, primaryAnchor: "HARMAN_2019", secondaryAnchor: "DIFFUSE_FIELD", morphAmount: 1.0 });
  assert.ok(at2k > 1.0);

  const match = new ReferenceTrackMatchEqEngine();
  for (let i = 0; i < 100; i++) {
    match.feedSpectrumFrame([-5, -7, -10, -14, -14, -14, -15, -16, -18, -20], 0.1);
  }
  const solved = match.solveMatchEq();
  assert.equal(solved.capturedSeconds, 10);
  assert.equal(solved.correctionBandDb.length, 10);
});

test("Safari Part 5: 60s L/R Audiogram hearing_profile.json & Acoustic Sweep Analyzer", () => {
  const profile = buildHearingProfileFrom6Band([5, 5, 10, 20, 45, 55], [5, 5, 5, 5, 5, 5], 0.5);
  const comp = computePerEarCompensationDb(profile);
  assert.ok(comp.leftDb[7] > comp.rightDb[7] + 1.0);
  const roundtrip = importHearingProfileJson(exportHearingProfileJson(profile));
  assert.ok(roundtrip);
  assert.equal(roundtrip.rightEarThresholdsDbHl.length, 10);

  const sweep = generateLogSineSweep(0.25, 48000);
  const res = analyzeMicSweepResponse(sweep, "ROOM_MODES", 48000);
  assert.equal(res.correctivePeqDb.length, 10);
});

test("Safari Part 5: Head-Tracked HRTF, Diagnostic Suite & BT/USB-C DAC Hardware Lock", () => {
  const hrtf = computeHrtfHeadTrackingOffsetsDb(4000, -45, 10, true, true);
  assert.notEqual(hrtf.leftDb, hrtf.rightDb);

  const leftOnly = generateDiagnosticSignal("LR_PHASE_CHECK", { phaseMode: "LEFT_ONLY", durationSec: 0.05 });
  assert.ok(leftOnly.left.some((v) => Math.abs(v) > 0.1));
  assert.ok(leftOnly.right.every((v) => v === 0));

  const brown = generateDiagnosticSignal("NOISE_GENERATOR", { noiseColor: "BROWN", durationSec: 0.05 });
  assert.ok(brown.left.some((v) => Math.abs(v) > 0.02));

  assert.equal(classifyBluetoothCodec("aptX Lossless Headset").codec, "APTX_LOSSLESS");
  const moondrop = detectUsbDacProfile("Moondrop Dawn Pro", 192000);
  assert.equal(moondrop?.brand, "Moondrop");
  assert.equal(resolveHardwareSampleRateLock("SR_96K", [48000, 96000, 192000], moondrop.maxSampleRateHz), 96000);
});
