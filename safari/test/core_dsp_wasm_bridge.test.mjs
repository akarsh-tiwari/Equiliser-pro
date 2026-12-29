import test from "node:test";
import assert from "node:assert/strict";

import {
  CORE_DSP_PHASE_MODES,
  DEFAULT_USE_CORE_DSP_WASM,
  SafariCoreDspWasmBridge,
  parsePeqTextFallback
} from "../shared/core_dsp_wasm_bridge.mjs";

test("SafariCoreDspWasmBridge defaults to feature-flagged fallback mode", () => {
  assert.equal(DEFAULT_USE_CORE_DSP_WASM, false);
  const bridge = new SafariCoreDspWasmBridge();
  assert.equal(bridge.isActive, false);
  assert.equal(bridge.coreVersion, "fallback-webaudio");
  const l = new Float32Array(64);
  const r = new Float32Array(64);
  assert.equal(bridge.processPlanar(l, r), false);
});

test("SafariCoreDspWasmBridge full C-ABI JS fallback supports 16-band PEQ, Dynamic EQ, Mid/Side, Convolver, HRTF, and LTAS Match EQ", () => {
  const bridge = new SafariCoreDspWasmBridge({ sampleRate: 48000, maxBlockSize: 256, useCoreDspWasm: false });

  const peqRes = bridge.setProPeq({
    enabled: true,
    phaseMode: CORE_DSP_PHASE_MODES.LINEAR_PHASE_FFT,
    bands: [
      { enabled: true, type: "low_shelf", frequencyHz: 85, gainDb: 3.5, q: 0.71 },
      { enabled: true, type: "peak", frequencyHz: 2400, gainDb: -2.0, q: 2.2 }
    ]
  });
  assert.equal(peqRes.ok, true);
  assert.equal(peqRes.backend, "js-fallback");
  assert.equal(peqRes.bandCount, 2);
  assert.equal(bridge.state.phaseMode, CORE_DSP_PHASE_MODES.LINEAR_PHASE_FFT);

  const dynRes = bridge.setDynamicEq({
    enabled: true,
    bands: [{ frequencyHz: 6500, q: 3.0, thresholdDb: -20, ratio: 3.5, maxCutDb: 6 }]
  });
  assert.equal(dynRes.ok, true);
  assert.equal(dynRes.bandCount, 1);

  const msRes = bridge.setMidSideEq({
    enabled: true,
    stereoWidth: 1.25,
    monoBassCutoffHz: 110,
    midBands: [{ type: "peak", frequencyHz: 1200, gainDb: 1.5, q: 1.2 }],
    sideBands: [{ type: "high_shelf", frequencyHz: 7500, gainDb: 2.0, q: 0.8 }]
  });
  assert.equal(msRes.ok, true);
  assert.equal(msRes.midCount, 1);
  assert.equal(msRes.sideCount, 1);

  const irL = new Float32Array(128);
  const irR = new Float32Array(128);
  irL[0] = 1.0;
  irR[0] = 1.0;
  assert.equal(bridge.setConvolver({ enabled: true, wet: 0.45, gainDb: -0.5 }).ok, true);
  assert.equal(bridge.loadIrPcm(irL, irR).frames, 128);
  assert.equal(bridge.loadHrtfIr(irL, irR).frames, 128);

  // LTAS Match EQ fallback capture + solve
  const refL = new Float32Array(256);
  const refR = new Float32Array(256);
  const tgtL = new Float32Array(256);
  const tgtR = new Float32Array(256);
  for (let i = 0; i < 256; i += 1) {
    const t = i / 48000;
    refL[i] = 0.5 * Math.sin(2 * Math.PI * 1000 * t);
    refR[i] = refL[i];
    tgtL[i] = 0.5 * Math.sin(2 * Math.PI * 250 * t);
    tgtR[i] = tgtL[i];
  }
  assert.equal(bridge.beginLtasReference(), true);
  assert.equal(bridge.feedLtasReference(refL, refR), true);
  assert.equal(bridge.beginLtasTarget(), true);
  assert.equal(bridge.feedLtasTarget(tgtL, tgtR), true);
  const match = bridge.computeLtasMatchEq({ maxGainDb: 9.0, applyToProPeq: true });
  assert.equal(match.ok, true);
  assert.equal(match.bands.length, 16);
  assert.equal(bridge.clearIr().ok, true);
});

test("parsePeqTextFallback parses Equalizer APO, Peace BW Oct, and Roon JSON", () => {
  const apo = [
    "Preamp: -3.5 dB",
    "Filter 1: ON PK Fc 1000 Hz Gain 4.0 dB Q 1.41",
    "Filter 2: ON LSC Fc 80 Hz Gain 3.0 dB Q 0.71",
    "Filter 3: ON PK Fc 4000 Hz Gain -2.0 dB BW Oct 0.5",
    "Filter 4: OFF HSC Fc 12000 Hz Gain 2.5 dB Q 0.71"
  ].join("\n");

  const parsedApo = parsePeqTextFallback(apo);
  assert.equal(parsedApo.ok, true);
  assert.equal(parsedApo.preampDb, -3.5);
  assert.equal(parsedApo.bands.length, 4);
  assert.equal(parsedApo.bands[1].type, "low_shelf");
  assert.ok(parsedApo.bands[2].q > 2.5);
  assert.equal(parsedApo.bands[3].enabled, false);

  const roon = JSON.stringify({
    preamp: -2.0,
    bands: [
      { type: "peak", frequency: 250, gain: -2.5, q: 1.8, enabled: true },
      { type: "high_shelf", frequency: 8000, gain: 3.0, q: 0.71, enabled: true }
    ]
  });
  const parsedRoon = parsePeqTextFallback(roon);
  assert.equal(parsedRoon.ok, true);
  assert.equal(parsedRoon.preampDb, -2.0);
  assert.equal(parsedRoon.bands.length, 2);
  assert.equal(parsedRoon.bands[1].type, "high_shelf");
});
