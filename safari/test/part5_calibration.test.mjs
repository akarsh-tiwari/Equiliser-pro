import test from "node:test";
import assert from "node:assert/strict";
import fs from "node:fs";
import path from "node:path";
import { fileURLToPath } from "node:url";

import { AUTOEQ_CATALOG_500 } from "../shared/autoeq_catalog_500.mjs";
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
  resolveHardwareSampleRateLock,
  defaultConfig,
  sanitizeConfig,
  computePart5EffectiveOffsets
} from "../shared/dsp_core.mjs";

const __dirname = path.dirname(fileURLToPath(import.meta.url));
const safariRoot = path.resolve(__dirname, "..");

test("Safari Part 5: 500+ AutoEQ models and Bluetooth auto-suggest", () => {
  assert.ok(AUTOEQ_CATALOG_500.length >= 500, `Expected >= 500 catalog profiles, got ${AUTOEQ_CATALOG_500.length}`);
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

test("Safari Part 5 Phase B: Config sanitization, effective L/R offsets & WebAudio/popup wiring", () => {
  const base = defaultConfig();
  const mutated = sanitizeConfig({
    ...base,
    targetCurveMorph: {
      enabled: true,
      primaryAnchor: "HARMAN_2019",
      secondaryAnchor: "BK_5128",
      morphAmount: 0.5,
      tiltDbPerOct: 1.0,
      bassShelfDb: 4.0
    },
    referenceMatchEq: {
      enabled: true,
      correctionBandDb: [2, 1, 0, -1, 0, 1, 2, 1, 0, -1],
      capturedSeconds: 10
    },
    hearingProfile: {
      enabled: true,
      compensationStrength: 0.6,
      leftEarThresholdsDbHl: [5, 5, 5, 10, 15, 20, 30, 45, 50, 55],
      rightEarThresholdsDbHl: [5, 5, 5, 5, 5, 5, 5, 5, 5, 5]
    },
    micCalibration: {
      enabled: true,
      mode: "SPEAKER_RESONANCE",
      correctivePeqDb: [-2.5, -1.5, 0, 0, 0.5, 0, 0, 0, 0, 0]
    },
    spatialHrtf: {
      bs2bEnabled: true,
      bs2bCutoffHz: 700,
      bs2bFeedDb: 4.5,
      hrtfEnabled: true,
      headTrackingEnabled: true,
      azimuthDeg: -30,
      elevationDeg: 10,
      wet: 0.6
    },
    hardwareProfile: {
      manualCodecOverride: "LDAC_990",
      manualDacOverride: "FiiO KA13",
      sampleRateLock: "SR_96K",
      manualDeviceLabel: "Sony WH-1000XM5"
    }
  });
  assert.equal(mutated.hardwareProfile.manualCodecOverride, "LDAC_990");
  assert.equal(mutated.hardwareProfile.sampleRateLock, "SR_96K");
  assert.equal(mutated.spatialHrtf.azimuthDeg, -30);

  const eff = computePart5EffectiveOffsets(mutated);
  assert.equal(eff.morph10.length, 10);
  assert.equal(eff.match10.length, 10);
  assert.equal(eff.mic10.length, 10);
  assert.equal(eff.morphCal10.length, 10);
  assert.equal(eff.left10.length, 10);
  assert.equal(eff.right10.length, 10);
  assert.ok(eff.left10[7] > eff.right10[7] + 1.0, "Independent L/R audiogram gains must diverge on high bands");
  assert.equal(eff.match10[0], 2, "Enabled Match EQ correctionBandDb must apply cleanly");

  const contentDspSrc = fs.readFileSync(path.join(safariRoot, "src", "content_dsp.js"), "utf8");
  for (const symbol of [
    "morphCalBands",
    "matchEqBands",
    "leftEarBands",
    "rightEarBands",
    "hrtfDelayL",
    "bs2bGainL",
    "iso10Db",
    "sampleRate"
  ]) {
    assert.ok(contentDspSrc.includes(symbol), `content_dsp.js must wire ${symbol}`);
  }

  const popupHtml = fs.readFileSync(path.join(safariRoot, "src", "popup.html"), "utf8");
  assert.ok(popupHtml.includes("tabPanelPart5") && popupHtml.includes("sfAutoEqSuggestBanner"));
});

