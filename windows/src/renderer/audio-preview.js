import {
  computeEffectivePreampDb,
  computeHrtfHeadTrackingOffsetsDb,
  computePart5EffectiveOffsets,
  getAutoEqProfile,
  ISO_FREQUENCIES
} from "../shared/dsp-core.mjs";

function buildSubShaperCurve() {
  const curve = new Float32Array(257);
  for (let i = 0; i < 257; i++) {
    const x = (i * 2) / 256 - 1;
    curve[i] = x / (1 + Math.abs(x)) + 0.25 * x * x;
  }
  return curve;
}

function buildExciterCurve() {
  const curve = new Float32Array(257);
  for (let i = 0; i < 257; i++) {
    const x = (i * 2) / 256 - 1;
    curve[i] = x + 0.35 * x * Math.abs(x);
  }
  return curve;
}

export class AudioPreviewController {
  constructor(onSpectrumFrame) {
    this.onSpectrumFrame = onSpectrumFrame;
    this.ctx = null;
    this.popBuffer = null;
    this.previewBuffer = null;
    this.previewSource = null;
    this.autoEqFilters = [];
    this.filters = [];
    this.morphCalFilters = [];
    this.matchEqFilters = [];
    this.leftEarFilters = [];
    this.rightEarFilters = [];
    this.preampNode = null;
    this.bassNode = null;
    this.bs2bLpL = null;
    this.bs2bLpR = null;
    this.bs2bGainL = null;
    this.bs2bGainR = null;
    this.hrtfDelayL = null;
    this.hrtfDelayR = null;
    this.karaokeLowMid = null;
    this.karaokeHighMid = null;
    this.fidelityShelf = null;
    this.fidelityGain = null;
    this.subPunchGain = null;
    this.nightCompressor = null;
    this.nightMakeup = null;
    this.lToL = null;
    this.rToL = null;
    this.lToR = null;
    this.rToR = null;
    this.crossGainL = null;
    this.crossGainR = null;
    this.roomDelayL = null;
    this.roomDelayR = null;
    this.roomGainL = null;
    this.roomGainR = null;
    this.pannerNode = null;
    this.orbitLfo = null;
    this.orbitDepthGain = null;
    this.volumeBoostNode = null;
    this.limiterNode = null;
    this.analyser = null;
    this.isPreviewing = false;
    this.rafId = null;
  }

  async ensureContext() {
    if (!this.ctx) {
      this.ctx = new AudioContext();
      this.preampNode = this.ctx.createGain();
      this.autoEqFilters = ISO_FREQUENCIES.map((f) => {
        const node = this.ctx.createBiquadFilter();
        node.type = "peaking";
        node.frequency.value = f;
        node.Q.value = 1.41;
        node.gain.value = 0;
        return node;
      });

      this.bassNode = this.ctx.createBiquadFilter();
      this.bassNode.type = "lowshelf";
      this.bassNode.frequency.value = 85;

      this.filters = ISO_FREQUENCIES.map((f) => {
        const node = this.ctx.createBiquadFilter();
        node.type = "peaking";
        node.frequency.value = f;
        node.Q.value = 1.41;
        node.gain.value = 0;
        return node;
      });
      this.morphCalFilters = ISO_FREQUENCIES.map((f) => {
        const node = this.ctx.createBiquadFilter();
        node.type = "peaking";
        node.frequency.value = f;
        node.Q.value = 1.41;
        node.gain.value = 0;
        return node;
      });
      this.matchEqFilters = ISO_FREQUENCIES.map((f) => {
        const node = this.ctx.createBiquadFilter();
        node.type = "peaking";
        node.frequency.value = f;
        node.Q.value = 1.41;
        node.gain.value = 0;
        return node;
      });
      this.leftEarFilters = ISO_FREQUENCIES.map((f) => {
        const node = this.ctx.createBiquadFilter();
        node.type = "peaking";
        node.frequency.value = f;
        node.Q.value = 1.41;
        node.gain.value = 0;
        return node;
      });
      this.rightEarFilters = ISO_FREQUENCIES.map((f) => {
        const node = this.ctx.createBiquadFilter();
        node.type = "peaking";
        node.frequency.value = f;
        node.Q.value = 1.41;
        node.gain.value = 0;
        return node;
      });

      // Karaoke M/S Mid-channel 300 Hz – 3.5 kHz dual peaking cut stage
      const kSplit = this.ctx.createChannelSplitter(2);
      const kMidSum = this.ctx.createGain();
      kMidSum.gain.value = 0.5;
      const kSideL = this.ctx.createGain();
      kSideL.gain.value = 0.5;
      const kSideR = this.ctx.createGain();
      kSideR.gain.value = -0.5;
      const kSideBus = this.ctx.createGain();
      this.karaokeLowMid = this.ctx.createBiquadFilter();
      this.karaokeLowMid.type = "peaking";
      this.karaokeLowMid.frequency.value = 620;
      this.karaokeLowMid.Q.value = 0.62;
      this.karaokeLowMid.gain.value = 0;
      this.karaokeHighMid = this.ctx.createBiquadFilter();
      this.karaokeHighMid.type = "peaking";
      this.karaokeHighMid.frequency.value = 2050;
      this.karaokeHighMid.Q.value = 0.64;
      this.karaokeHighMid.gain.value = 0;
      const kSideInvR = this.ctx.createGain();
      kSideInvR.gain.value = -1;
      const kMerge = this.ctx.createChannelMerger(2);

      kSplit.connect(kMidSum, 0);
      kSplit.connect(kMidSum, 1);
      kMidSum.connect(this.karaokeLowMid);
      this.karaokeLowMid.connect(this.karaokeHighMid);
      this.karaokeHighMid.connect(kMerge, 0, 0);
      this.karaokeHighMid.connect(kMerge, 0, 1);

      kSplit.connect(kSideL, 0);
      kSplit.connect(kSideR, 1);
      kSideL.connect(kSideBus);
      kSideR.connect(kSideBus);
      kSideBus.connect(kMerge, 0, 0);
      kSideBus.connect(kSideInvR);
      kSideInvR.connect(kMerge, 0, 1);

      this.fidelityShelf = this.ctx.createBiquadFilter();
      this.fidelityShelf.type = "highshelf";
      this.fidelityShelf.frequency.value = 4200;

      const fidHp = this.ctx.createBiquadFilter();
      fidHp.type = "highpass";
      fidHp.frequency.value = 4200;
      const fidShaper = this.ctx.createWaveShaper();
      fidShaper.curve = buildExciterCurve();
      this.fidelityGain = this.ctx.createGain();
      this.fidelityGain.gain.value = 0;

      const subLp = this.ctx.createBiquadFilter();
      subLp.type = "lowpass";
      subLp.frequency.value = 65;
      const subShaper = this.ctx.createWaveShaper();
      subShaper.curve = buildSubShaperCurve();
      const subDcHp = this.ctx.createBiquadFilter();
      subDcHp.type = "highpass";
      subDcHp.frequency.value = 38;
      this.subPunchGain = this.ctx.createGain();
      this.subPunchGain.gain.value = 0;

      const sumBus = this.ctx.createGain();

      this.nightCompressor = this.ctx.createDynamicsCompressor();
      this.nightCompressor.threshold.value = 0;
      this.nightCompressor.knee.value = 12;
      this.nightCompressor.ratio.value = 1;
      this.nightCompressor.attack.value = 0.006;
      this.nightCompressor.release.value = 0.14;
      this.nightMakeup = this.ctx.createGain();
      this.nightMakeup.gain.value = 1;

      const splitter = this.ctx.createChannelSplitter(2);
      const merger = this.ctx.createChannelMerger(2);
      this.lToL = this.ctx.createGain();
      this.rToL = this.ctx.createGain();
      this.lToR = this.ctx.createGain();
      this.rToR = this.ctx.createGain();

      const crossDelayL = this.ctx.createDelay(0.05);
      const crossDelayR = this.ctx.createDelay(0.05);
      crossDelayL.delayTime.value = 0.00028;
      crossDelayR.delayTime.value = 0.00028;
      const crossLpL = this.ctx.createBiquadFilter();
      const crossLpR = this.ctx.createBiquadFilter();
      crossLpL.type = "lowpass";
      crossLpR.type = "lowpass";
      crossLpL.frequency.value = 950;
      crossLpR.frequency.value = 950;
      this.crossGainL = this.ctx.createGain();
      this.crossGainR = this.ctx.createGain();
      this.crossGainL.gain.value = 0;
      this.crossGainR.gain.value = 0;

      this.roomDelayL = this.ctx.createDelay(0.05);
      this.roomDelayR = this.ctx.createDelay(0.05);
      this.roomDelayL.delayTime.value = 0.011;
      this.roomDelayR.delayTime.value = 0.014;
      this.roomGainL = this.ctx.createGain();
      this.roomGainR = this.ctx.createGain();
      this.roomGainL.gain.value = 0;
      this.roomGainR.gain.value = 0;

      this.pannerNode = this.ctx.createStereoPanner();
      this.orbitLfo = this.ctx.createOscillator();
      this.orbitLfo.type = "sine";
      this.orbitLfo.frequency.value = 0.14;
      this.orbitDepthGain = this.ctx.createGain();
      this.orbitDepthGain.gain.value = 0;
      this.orbitLfo.connect(this.orbitDepthGain);
      this.orbitDepthGain.connect(this.pannerNode.pan);
      this.orbitLfo.start();

      this.volumeBoostNode = this.ctx.createGain();
      this.volumeBoostNode.gain.value = 1.0;

      this.limiterNode = this.ctx.createDynamicsCompressor();
      this.limiterNode.threshold.value = -0.15;
      this.limiterNode.knee.value = 0;
      this.limiterNode.ratio.value = 20;
      this.limiterNode.attack.value = 0.001;
      this.limiterNode.release.value = 0.06;

      this.analyser = this.ctx.createAnalyser();
      this.analyser.fftSize = 256;

      this.bs2bLpL = this.ctx.createBiquadFilter();
      this.bs2bLpR = this.ctx.createBiquadFilter();
      this.bs2bLpL.type = "lowpass";
      this.bs2bLpR.type = "lowpass";
      this.bs2bLpL.frequency.value = 700;
      this.bs2bLpR.frequency.value = 700;
      this.bs2bGainL = this.ctx.createGain();
      this.bs2bGainR = this.ctx.createGain();
      this.bs2bGainL.gain.value = 0;
      this.bs2bGainR.gain.value = 0;

      this.hrtfDelayL = this.ctx.createDelay(0.01);
      this.hrtfDelayR = this.ctx.createDelay(0.01);
      this.hrtfDelayL.delayTime.value = 0;
      this.hrtfDelayR.delayTime.value = 0;

      const earSplitter = this.ctx.createChannelSplitter(2);
      const earMerger = this.ctx.createChannelMerger(2);

      let prev = this.preampNode;
      for (const ab of this.autoEqFilters) {
        prev.connect(ab);
        prev = ab;
      }
      prev.connect(this.bassNode);
      prev = this.bassNode;
      for (const f of this.filters) {
        prev.connect(f);
        prev = f;
      }
      for (const f of this.morphCalFilters) {
        prev.connect(f);
        prev = f;
      }
      for (const f of this.matchEqFilters) {
        prev.connect(f);
        prev = f;
      }

      prev.connect(earSplitter);
      let prevL = this.hrtfDelayL;
      let prevR = this.hrtfDelayR;
      earSplitter.connect(this.hrtfDelayL, 0);
      earSplitter.connect(this.hrtfDelayR, 1);
      for (const lf of this.leftEarFilters) {
        prevL.connect(lf);
        prevL = lf;
      }
      for (const rf of this.rightEarFilters) {
        prevR.connect(rf);
        prevR = rf;
      }
      prevL.connect(earMerger, 0, 0);
      prevR.connect(earMerger, 0, 1);
      prev = earMerger;

      prev.connect(kSplit);
      prev = kMerge;

      prev.connect(this.fidelityShelf);
      this.fidelityShelf.connect(sumBus);
      prev.connect(fidHp);
      fidHp.connect(fidShaper);
      fidShaper.connect(this.fidelityGain);
      this.fidelityGain.connect(sumBus);

      prev.connect(subLp);
      subLp.connect(subShaper);
      subShaper.connect(subDcHp);
      subDcHp.connect(this.subPunchGain);
      this.subPunchGain.connect(sumBus);

      sumBus.connect(this.nightCompressor);
      this.nightCompressor.connect(this.nightMakeup);
      this.nightMakeup.connect(splitter);

      splitter.connect(this.lToL, 0); splitter.connect(this.rToL, 1);
      splitter.connect(this.lToR, 0); splitter.connect(this.rToR, 1);
      this.lToL.connect(merger, 0, 0); this.rToL.connect(merger, 0, 0);
      this.lToR.connect(merger, 0, 1); this.rToR.connect(merger, 0, 1);

      splitter.connect(crossDelayR, 1); crossDelayR.connect(crossLpL); crossLpL.connect(this.crossGainL); this.crossGainL.connect(merger, 0, 0);
      splitter.connect(crossDelayL, 0); crossDelayL.connect(crossLpR); crossLpR.connect(this.crossGainR); this.crossGainR.connect(merger, 0, 1);
      splitter.connect(this.bs2bLpL, 1); this.bs2bLpL.connect(this.bs2bGainL); this.bs2bGainL.connect(merger, 0, 0);
      splitter.connect(this.bs2bLpR, 0); this.bs2bLpR.connect(this.bs2bGainR); this.bs2bGainR.connect(merger, 0, 1);
      splitter.connect(this.roomDelayL, 1); this.roomDelayL.connect(this.roomGainL); this.roomGainL.connect(merger, 0, 0);
      splitter.connect(this.roomDelayR, 0); this.roomDelayR.connect(this.roomGainR); this.roomGainR.connect(merger, 0, 1);

      merger.connect(this.pannerNode);
      this.pannerNode.connect(this.volumeBoostNode);
      this.volumeBoostNode.connect(this.limiterNode);
      this.limiterNode.connect(this.analyser);
      this.analyser.connect(this.ctx.destination);
    }
    if (this.ctx.state === "suspended") {
      await this.ctx.resume();
    }
  }

  async loadAssetBuffer(relativeUrl) {
    const res = await fetch(relativeUrl);
    const arr = await res.arrayBuffer();
    return await this.ctx.decodeAudioData(arr);
  }

  async playPop(enabled) {
    if (!enabled) return;
    try {
      await this.ensureContext();
      if (!this.popBuffer) {
        this.popBuffer = await this.loadAssetBuffer("../../assets/ui_pop.ogg");
      }
      const src = this.ctx.createBufferSource();
      const gain = this.ctx.createGain();
      gain.gain.value = 0.35;
      src.buffer = this.popBuffer;
      src.connect(gain);
      gain.connect(this.ctx.destination);
      src.start();
    } catch {
    }
  }

  applyConfig(cfg) {
    if (!this.ctx || !this.preampNode) return;
    const now = this.ctx.currentTime;
    // A 150ms exponential time constant reaches 95% of the transition in about 450ms.
    const tau = 0.15;
    if (!cfg.dspEnabled) {
      this.preampNode.gain.setTargetAtTime(1.0, now, tau);
      this.bassNode.gain.setTargetAtTime(0, now, tau);
      for (const ab of this.autoEqFilters) ab.gain.setTargetAtTime(0, now, tau);
      for (const f of this.filters) f.gain.setTargetAtTime(0, now, tau);
      for (const f of this.morphCalFilters) f.gain.setTargetAtTime(0, now, tau);
      for (const f of this.matchEqFilters) f.gain.setTargetAtTime(0, now, tau);
      for (const f of this.leftEarFilters) f.gain.setTargetAtTime(0, now, tau);
      for (const f of this.rightEarFilters) f.gain.setTargetAtTime(0, now, tau);
      this.bs2bGainL.gain.setTargetAtTime(0, now, tau);
      this.bs2bGainR.gain.setTargetAtTime(0, now, tau);
      this.hrtfDelayL.delayTime.setTargetAtTime(0, now, 0.02);
      this.hrtfDelayR.delayTime.setTargetAtTime(0, now, 0.02);
      this.karaokeLowMid.gain.setTargetAtTime(0, now, tau);
      this.karaokeHighMid.gain.setTargetAtTime(0, now, tau);
      this.fidelityShelf.gain.setTargetAtTime(0, now, tau);
      this.fidelityGain.gain.setTargetAtTime(0, now, tau);
      this.subPunchGain.gain.setTargetAtTime(0, now, tau);
      this.nightCompressor.threshold.setTargetAtTime(0, now, tau);
      this.nightCompressor.ratio.setTargetAtTime(1, now, tau);
      this.nightMakeup.gain.setTargetAtTime(1, now, tau);
      this.lToL.gain.setTargetAtTime(1, now, tau);
      this.rToL.gain.setTargetAtTime(0, now, tau);
      this.lToR.gain.setTargetAtTime(0, now, tau);
      this.rToR.gain.setTargetAtTime(1, now, tau);
      this.crossGainL.gain.setTargetAtTime(0, now, tau);
      this.crossGainR.gain.setTargetAtTime(0, now, tau);
      this.roomGainL.gain.setTargetAtTime(0, now, tau);
      this.roomGainR.gain.setTargetAtTime(0, now, tau);
      this.orbitDepthGain.gain.setTargetAtTime(0, now, tau);
      this.volumeBoostNode.gain.setTargetAtTime(1.0, now, tau);
      return;
    }

    const autoProfile = getAutoEqProfile(cfg.autoEqProfileId);
    this.autoEqFilters.forEach((node, idx) => {
      node.gain.setTargetAtTime(autoProfile ? (Number(autoProfile.bandGainsDb[idx]) || 0) : 0, now, tau);
      node.Q.setTargetAtTime(autoProfile?.bandQs?.[idx] || 1.41, now, tau);
    });

    const preampDb = computeEffectivePreampDb(cfg);
    this.preampNode.gain.setTargetAtTime(Math.pow(10, preampDb / 20), now, tau);
    this.bassNode.gain.setTargetAtTime(((cfg.bassBoostPercent || 0) / 100) * 7.5, now, tau);

    (cfg.bands || []).forEach((b, idx) => {
      if (this.filters[idx]) {
        this.filters[idx].gain.setTargetAtTime(b.enabled !== false ? b.gainDb : 0, now, tau);
        this.filters[idx].Q.setTargetAtTime(b.qFactor || 1.41, now, tau);
      }
    });

    const p5 = computePart5EffectiveOffsets(cfg);
    const spatial = cfg.spatialHrtf || {};
    const hrtfActive = Boolean(spatial.hrtfEnabled || spatial.headTrackingEnabled);
    const bs2bActive = Boolean(spatial.bs2bEnabled);
    const azDeg = Number(spatial.azimuthDeg) || 0;
    const elDeg = Number(spatial.elevationDeg) || 0;
    const hrtfWet = spatial.hrtfWet !== undefined ? Number(spatial.hrtfWet) : 0.55;

    for (let i = 0; i < 10; i++) {
      const morphMic = Math.max(-15, Math.min(15, p5.morphDb[i] + p5.micCalDb[i]));
      this.morphCalFilters[i].gain.setTargetAtTime(morphMic, now, tau);
      this.matchEqFilters[i].gain.setTargetAtTime(p5.matchEqDb[i], now, tau);
      const hrtfOff = hrtfActive
        ? computeHrtfHeadTrackingOffsetsDb(ISO_FREQUENCIES[i], azDeg, elDeg, true, false)
        : { leftDb: 0, rightDb: 0 };
      this.leftEarFilters[i].gain.setTargetAtTime(Math.max(-12, Math.min(12, p5.leftEarDb[i] + hrtfOff.leftDb * hrtfWet)), now, tau);
      this.rightEarFilters[i].gain.setTargetAtTime(Math.max(-12, Math.min(12, p5.rightEarDb[i] + hrtfOff.rightDb * hrtfWet)), now, tau);
    }

    const azRad = (Math.max(-90, Math.min(90, azDeg)) * Math.PI) / 180;
    const itdSec = hrtfActive ? Math.abs(Math.sin(azRad)) * 0.00066 * hrtfWet : 0;
    this.hrtfDelayL.delayTime.setTargetAtTime(azRad > 0 ? itdSec : 0, now, 0.02);
    this.hrtfDelayR.delayTime.setTargetAtTime(azRad < 0 ? itdSec : 0, now, 0.02);

    const bs2bCutoff = Math.max(300, Math.min(2000, Number(spatial.bs2bCutoffHz) || 700));
    const bs2bFeedLin = Math.pow(10, -(Math.max(1, Math.min(12, Number(spatial.bs2bFeedDb) || 4.5)) / 20)) * 0.42;
    this.bs2bLpL.frequency.setTargetAtTime(bs2bCutoff, now, 0.02);
    this.bs2bLpR.frequency.setTargetAtTime(bs2bCutoff, now, 0.02);
    this.bs2bGainL.gain.setTargetAtTime(bs2bActive ? bs2bFeedLin : 0, now, tau);
    this.bs2bGainR.gain.setTargetAtTime(bs2bActive ? bs2bFeedLin : 0, now, tau);

    const karaokeDepth = cfg.karaokeEnabled ? Math.max(0, Math.min(100, Number(cfg.karaokeVocalCutPercent) || 75)) / 100 : 0;
    this.karaokeLowMid.gain.setTargetAtTime(-20.0 * karaokeDepth, now, tau);
    this.karaokeHighMid.gain.setTargetAtTime(-23.0 * karaokeDepth, now, tau);

    const fidNorm = Math.max(0, Math.min(100, Number(cfg.fidelityEnhancerPercent) || 0)) / 100;
    this.fidelityShelf.gain.setTargetAtTime(fidNorm * 4.5, now, tau);
    this.fidelityGain.gain.setTargetAtTime(fidNorm * 0.24, now, tau);
    this.subPunchGain.gain.setTargetAtTime((Math.max(0, Math.min(100, Number(cfg.subBassPunchPercent) || 0)) / 100) * 0.38, now, tau);

    if (cfg.nightModeEnabled) {
      this.nightCompressor.threshold.setTargetAtTime(-24, now, tau);
      this.nightCompressor.ratio.setTargetAtTime(4, now, tau);
      this.nightMakeup.gain.setTargetAtTime(1.95, now, tau);
    } else {
      this.nightCompressor.threshold.setTargetAtTime(0, now, tau);
      this.nightCompressor.ratio.setTargetAtTime(1, now, tau);
      this.nightMakeup.gain.setTargetAtTime(1, now, tau);
    }

    const surroundMix = cfg.binaural3dEnabled ? (cfg.binauralSurroundIntensityPercent ?? 60) / 100 : 0;
    const roomNorm = (cfg.binauralRoomSizePercent ?? 40) / 100;
    const width = Math.max(1 + ((cfg.virtualizerPercent || 0) / 100) * 0.85, cfg.binaural3dEnabled ? 1.18 + surroundMix * 0.48 : 1);
    this.lToL.gain.setTargetAtTime(0.5 * (1 + width), now, tau);
    this.rToL.gain.setTargetAtTime(0.5 * (1 - width), now, tau);
    this.lToR.gain.setTargetAtTime(0.5 * (1 - width), now, tau);
    this.rToR.gain.setTargetAtTime(0.5 * (1 + width), now, tau);

    this.crossGainL.gain.setTargetAtTime(0.22 * surroundMix, now, tau);
    this.crossGainR.gain.setTargetAtTime(0.22 * surroundMix, now, tau);
    const roomSec = 0.003 + roomNorm * 0.021;
    this.roomDelayL.delayTime.setTargetAtTime(roomSec, now, 0.02);
    this.roomDelayR.delayTime.setTargetAtTime(Math.min(0.048, roomSec * 1.25), now, 0.02);
    const rg = 0.16 * (0.4 + 0.6 * roomNorm) * surroundMix;
    this.roomGainL.gain.setTargetAtTime(rg, now, tau);
    this.roomGainR.gain.setTargetAtTime(rg, now, tau);

    if (this.pannerNode && this.orbitLfo && this.orbitDepthGain) {
      const bal = Math.max(-1, Math.min(1, (cfg.stereoBalance || 0) / 100));
      this.pannerNode.pan.setTargetAtTime(bal, now, 0.02);
      this.orbitLfo.frequency.setTargetAtTime(Math.max(0.05, Math.min(0.5, cfg.orbit3dSpeedHz || 0.14)), now, 0.02);
      const depth = cfg.orbit3dEnabled ? Math.max(0.15, Math.min(1, (cfg.orbit3dDepthPercent || 80) / 100)) * (1 - Math.abs(bal) * 0.5) : 0;
      this.orbitDepthGain.gain.setTargetAtTime(depth, now, 0.02);
    }

    const boostMult = Math.max(1.0, Math.min(2.0, (Number(cfg.volumeBoostPercent) || 100) / 100));
    this.volumeBoostNode.gain.setTargetAtTime(boostMult, now, tau);

    const forceLimiter = cfg.limiterEnabled !== false || boostMult > 1.001;
    this.limiterNode.threshold.setTargetAtTime(forceLimiter ? -0.15 : 0, now, 0.015);
    this.limiterNode.ratio.setTargetAtTime(forceLimiter ? 20 : 1, now, 0.015);
  }

  async togglePreview(cfg, onStateChange) {
    if (this.isPreviewing) {
      this.stopPreview(onStateChange);
      return;
    }
    try {
      await this.ensureContext();
      this.applyConfig(cfg);
      if (!this.previewBuffer) {
        this.previewBuffer = await this.loadAssetBuffer("../../assets/preset_preview_sample.ogg");
      }
      const src = this.ctx.createBufferSource();
      src.buffer = this.previewBuffer;
      src.loop = true;
      src.connect(this.preampNode);
      src.start();
      this.previewSource = src;
      this.isPreviewing = true;
      onStateChange?.(true);
      this.pumpPreviewSpectrum();
    } catch {
      this.stopPreview(onStateChange);
    }
  }

  stopPreview(onStateChange) {
    if (this.previewSource) {
      try {
        this.previewSource.stop();
        this.previewSource.disconnect();
      } catch {
      }
      this.previewSource = null;
    }
    if (this.rafId) {
      cancelAnimationFrame(this.rafId);
      this.rafId = null;
    }
    this.isPreviewing = false;
    onStateChange?.(false);
  }

  pumpPreviewSpectrum() {
    if (!this.isPreviewing || !this.analyser) return;
    const data = new Uint8Array(this.analyser.frequencyBinCount);
    const floatDb = new Float32Array(this.analyser.frequencyBinCount);
    this.analyser.getByteFrequencyData(data);
    this.analyser.getFloatFrequencyData(floatDb);
    const bins = [];
    for (let i = 0; i < 32; i++) {
      const idx = Math.min(data.length - 1, Math.floor((i / 32) * (data.length * 0.7)));
      bins.push(data[idx] / 255);
    }
    const nyquist = (this.ctx.sampleRate || 48000) * 0.5;
    const iso10Db = ISO_FREQUENCIES.map((hz) => {
      const bin = Math.max(0, Math.min(floatDb.length - 1, Math.round((hz / nyquist) * (floatDb.length - 1))));
      const val = Number.isFinite(floatDb[bin]) ? floatDb[bin] : -80;
      return Math.max(-96, Math.min(12, val));
    });
    const bassEnergy = (bins[0] + bins[1] + bins[2] + bins[3]) / 4;
    const vocalEnergy = (bins[10] + bins[12] + bins[14] + bins[16]) / 4;
    const frame = {
      bins,
      iso10Db,
      bassEnergy,
      vocalEnergy,
      rmsDbfs: -18,
      isPlaying: true,
      sampleRate: this.ctx.sampleRate,
      channels: 2
    };
    this.onSpectrumFrame?.(frame);
    this.rafId = requestAnimationFrame(() => this.pumpPreviewSpectrum());
  }
}
