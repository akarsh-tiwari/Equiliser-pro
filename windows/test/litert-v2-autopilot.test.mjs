import test from 'node:test';
import assert from 'node:assert/strict';
import {
  AI_CONTROL_MODES,
  WINDOWS_ACCELERATOR_BACKENDS,
  WindowsLiteRtV2Engine,
  WindowsProfileIsolationStore,
  ZeroFeelAutoPilotMorpher,
  TrackAlbumSmartMemory,
  selectWindowsNeuralBackend,
  computeMultiInstrumentAntiMasking,
  processCallNeuralDenoiseFrame,
  computeStemAndCinemaEq,
  synthesizeAiSoundPrompt,
  computeRamOnlyNoiseCompensation,
} from '../src/shared/litert-v2-autopilot.mjs';

test('Windows neural backend prefers OpenVINO NPU -> TensorRT RTX GPU -> CPU fallback', () => {
  assert.equal(selectWindowsNeuralBackend({ hasOpenVinoNpu: true }).backend, WINDOWS_ACCELERATOR_BACKENDS.OPENVINO_NPU);
  assert.equal(selectWindowsNeuralBackend({ gpuVendor: 'NVIDIA GeForce RTX 4080' }).backend, WINDOWS_ACCELERATOR_BACKENDS.TENSORRT_RTX_GPU);
  assert.equal(selectWindowsNeuralBackend({}).backend, WINDOWS_ACCELERATOR_BACKENDS.LITERT_CPU_XNNPACK);
});

test('Windows LiteRT v2.0 Multi-Head outputs 8 properties and 10 continuous PEQ deltas', () => {
  const engine = new WindowsLiteRtV2Engine({ hasOpenVinoNpu: true });
  const spec = new Array(32).fill(0.25);
  for (let i = 0; i <= 3; i++) spec[i] = 0.88;
  for (let i = 20; i <= 25; i++) spec[i] = 0.80;
  const pred = engine.predictFromSpectrum(spec, 0.4, 12.0);
  assert.equal(Object.keys(pred.properties).length, 8);
  assert.equal(pred.dspDeltas.peqBandDeltasDb.length, 10);
  assert.ok(pred.dspDeltas.peqBandDeltasDb[8] < 0, 'High sibilance must dip 8 kHz');
});

test('Zero-Feel Auto-Pilot morpher strictly obeys max dB/sec slew rate', () => {
  const morpher = new ZeroFeelAutoPilotMorpher(1.5);
  morpher.morph(new Array(10).fill(0), 1000);
  const next = morpher.morph(new Array(10).fill(8.0), 1200);
  for (const val of next) {
    assert.ok(val > 0 && val <= 0.31, `Expected slew-limited step in (0, 0.31], got ${val}`);
  }
});

test('3-Mode isolation protects *.eqpro presets and enforces hearing_profile.json + ai_rules.json', () => {
  const store = new WindowsProfileIsolationStore();
  store.saveManualEqPro({ id: 'studio_mix', name: 'Studio Mix', bandsDb: [4, 2, 0, 0, 0, 1, 1, 0, -1, 0] });
  const eqProRoundTrip = store.importEqProJson(store.exportEqProJson('studio_mix'));
  assert.equal(eqProRoundTrip.lockedAgainstAi, true);

  store.importAiRulesJson(JSON.stringify({ tightBass: true, maxBassBoostDb: 3.0, zeroHarshTreble: true, maxTrebleCeilingDb: 1.0 }));
  const aggressiveAi = new Array(10).fill(6.5);

  store.setMode(AI_CONTROL_MODES.MANUAL_CUSTOM);
  assert.equal(store.resolveEffectiveBands(aggressiveAi, 'studio_mix')[0], 4);

  store.setMode(AI_CONTROL_MODES.AUTONOMOUS_AI_AUTOPILOT);
  assert.equal(store.resolveEffectiveBands(aggressiveAi, 'studio_mix')[0], 6.5);
  assert.equal(store.manualPresets.get('studio_mix').bandsDb[0], 4, 'AI must never mutate .eqpro');

  store.setMode(AI_CONTROL_MODES.HYBRID_GUIDED_AI);
  const hybrid = store.resolveEffectiveBands(aggressiveAi, 'studio_mix');
  assert.ok(hybrid[0] <= 3.01);
  assert.ok(hybrid[8] <= 1.01);
  assert.equal(store.recordHybridOverride(new Array(10).fill(2), [2, 2, 2, 2, 2, 4, 2, 2, 2, 2]), true);
});

test('Multi-Instrument Anti-Masking, Call NS, Night/Cinema, Sound Prompt, RAM-only Noise EQ & Track Memory', () => {
  const anti = computeMultiInstrumentAntiMasking({ tablaPercussion: 0.8, stringsGuitar: 0.8, sibilanceHarshness: 0.72 });
  assert.ok(anti[3] < 0 && anti[8] < 0);

  const callRes = processCallNeuralDenoiseFrame(
    new Array(22).fill(0).map((_, i) => (i >= 4 && i <= 14 ? 0.5 : 0.02)),
    new Array(22).fill(0.02)
  );
  assert.ok(callRes.gains[8] > callRes.gains[0]);

  const cinema = computeStemAndCinemaEq('NIGHT_CINEMA');
  assert.ok(cinema.bandDeltasDb[0] < -3 && cinema.bandDeltasDb[7] > 3.5);

  const prompt = synthesizeAiSoundPrompt('warm bollywood vocals, tight tabla bass, zero harsh treble');
  assert.ok(prompt.bandsDb[6] > prompt.bandsDb[8]);

  const loud = Array.from({ length: 256 }, (_, i) => Math.sin(i * 0.1) * 0.3);
  assert.equal(computeRamOnlyNoiseCompensation(loud, false).environment, 'QUIET_ROOM');
  assert.notEqual(computeRamOnlyNoiseCompensation(loud, true).environment, 'QUIET_ROOM');

  const mem = new TrackAlbumSmartMemory(100);
  mem.remember({ title: 'Song1', artist: 'Artist1', album: 'Album1' }, [0, 0, 0, 0, 0, 0, 4, 0, 0, 0]);
  const recalled = mem.recall({ title: 'Song2', artist: 'Artist1', album: 'Album1' });
  assert.equal(recalled[6], 4);
  const mid = mem.crossfade(new Array(10).fill(0), recalled, 50);
  assert.ok(Math.abs(mid[6] - 2.0) < 0.05);
});
