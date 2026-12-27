import test from 'node:test';
import assert from 'node:assert/strict';
import {
  AI_CONTROL_MODES,
  SAFARI_LITERT_BACKENDS,
  SafariLiteRtJsV2Engine,
  SafariZeroFeelMorpher,
  SafariProfileIsolationStore,
  SafariTrackSmartMemory,
  selectSafariLiteRtJsBackend,
  synthesizeSafariSoundPrompt,
  computeSafariRamOnlyNoiseCompensation,
} from '../shared/litert_v2_autopilot.mjs';

test('Safari LiteRT.js probes WebGPU -> WASM SIMD -> JS fallback', () => {
  assert.equal(selectSafariLiteRtJsBackend({ hasWebGpu: true }).backend, SAFARI_LITERT_BACKENDS.LITERT_JS_WEBGPU);
  assert.equal(selectSafariLiteRtJsBackend({ hasWebGpu: false, hasWasm: true }).backend, SAFARI_LITERT_BACKENDS.LITERT_JS_WASM_SIMD);
  assert.equal(selectSafariLiteRtJsBackend({ hasWebGpu: false, hasWasm: false }).backend, SAFARI_LITERT_BACKENDS.JS_FALLBACK);
});

test('Safari LiteRT.js Multi-Head inference predicts 8 properties & 10 continuous PEQ deltas', () => {
  const engine = new SafariLiteRtJsV2Engine({ hasWebGpu: true });
  const spec = new Array(32).fill(0.3);
  for (let i = 20; i <= 26; i++) spec[i] = 0.85;
  const out = engine.inferMultiHead(spec, 0.35, 11.0);
  assert.equal(Object.keys(out.properties).length, 8);
  assert.equal(out.dspDeltas.peqBandDeltasDb.length, 10);
  assert.ok(out.dspDeltas.peqBandDeltasDb[8] < 0);
});

test('Safari Zero-Feel morpher, 3-Mode isolation, Sound Prompt, RAM-only Noise EQ & 100ms Track Memory', () => {
  const morpher = new SafariZeroFeelMorpher(1.5);
  morpher.morph(new Array(10).fill(0), 1000);
  const step = morpher.morph(new Array(10).fill(8), 1200);
  assert.ok(step.every((v) => v > 0 && v <= 0.31));

  const store = new SafariProfileIsolationStore();
  store.saveEqPro({ id: 'custom1', name: 'Custom 1', bandsDb: [3.5, 2, 0, 0, 0, 1, 1, 0, -1, 0] });
  store.aiRules.maxBassBoostDb = 2.5;
  store.aiRules.maxTrebleCeilingDb = 1.0;

  store.setMode(AI_CONTROL_MODES.MANUAL_CUSTOM);
  assert.equal(store.resolveEffectiveBands(new Array(10).fill(7), 'custom1')[0], 3.5);

  store.setMode(AI_CONTROL_MODES.HYBRID_GUIDED_AI);
  const hybrid = store.resolveEffectiveBands(new Array(10).fill(7), 'custom1');
  assert.ok(hybrid[0] <= 2.51 && hybrid[8] <= 1.01);

  const prompt = synthesizeSafariSoundPrompt('warm bollywood vocals, tight tabla bass, zero harsh treble');
  assert.ok(prompt[6] > prompt[8]);

  const loud = Array.from({ length: 256 }, (_, i) => Math.sin(i * 0.1) * 0.25);
  assert.equal(computeSafariRamOnlyNoiseCompensation(loud, false).environment, 'QUIET_ROOM');
  assert.notEqual(computeSafariRamOnlyNoiseCompensation(loud, true).environment, 'QUIET_ROOM');

  const mem = new SafariTrackSmartMemory(100);
  mem.remember({ title: 'Track1', artist: 'Artist1', album: 'Album1' }, [0, 0, 0, 0, 0, 0, 4, 0, 0, 0]);
  const recalled = mem.recall({ title: 'Track2', artist: 'Artist1', album: 'Album1' });
  assert.equal(recalled[6], 4);
  const mid = mem.crossfade(new Array(10).fill(0), recalled, 50);
  assert.ok(Math.abs(mid[6] - 2.0) < 0.05);
});
