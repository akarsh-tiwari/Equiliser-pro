import test from "node:test";
import assert from "node:assert/strict";

import {
  DEFAULT_USE_CORE_DSP_WASM,
  SafariCoreDspWasmBridge,
  parsePeqTextFallback
} from "../shared/core_dsp_wasm_bridge.mjs";

test("SafariCoreDspWasmBridge defaults to feature-flagged fallback mode", () => {
  assert.equal(DEFAULT_USE_CORE_DSP_WASM, false);
  const bridge = new SafariCoreDspWasmBridge();
  assert.equal(bridge.isActive, false);
  const l = new Float32Array(64);
  const r = new Float32Array(64);
  assert.equal(bridge.processPlanar(l, r), false);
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
