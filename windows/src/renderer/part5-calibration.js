import {
  AUDIOGRAM_TEST_FREQUENCIES_HZ,
  ISO_SHORT_LABELS,
  ReferenceTrackMatchEqEngine,
  analyzeMicSweepResponse,
  buildHearingProfileFrom6Band,
  classifyBluetoothCodec,
  computeTargetCurveMorph,
  detectUsbDacProfile,
  exportHearingProfileJson,
  generateDiagnosticSignal,
  generateLogSineSweep,
  importHearingProfileJson,
  resolveHardwareSampleRateLock,
  suggestAutoEqForDeviceName
} from "../shared/dsp-core.mjs";

function formatSignedDb(v) {
  const n = Number(v) || 0;
  return `${n >= 0 ? "+" : ""}${n.toFixed(1)}`;
}

function renderBandStrip(containerEl, values10) {
  if (!containerEl) return;
  containerEl.innerHTML = "";
  const arr = Array.isArray(values10) ? values10 : new Array(10).fill(0);
  for (let i = 0; i < 10; i++) {
    const pill = document.createElement("div");
    pill.className = "p5-band-pill";
    const lbl = document.createElement("div");
    lbl.className = "muted";
    lbl.textContent = ISO_SHORT_LABELS[i];
    const val = document.createElement("strong");
    val.textContent = formatSignedDb(arr[i] ?? 0);
    pill.append(lbl, val);
    containerEl.appendChild(pill);
  }
}

export class Part5CalibrationController {
  constructor({ getConfig, updateConfig, selectPreset, getLatestFrame, getDevices, showToast, playPop, downloadText }) {
    this.getConfig = getConfig;
    this.updateConfig = updateConfig;
    this.selectPreset = selectPreset;
    this.getLatestFrame = getLatestFrame;
    this.getDevices = getDevices;
    this.showToast = showToast;
    this.playPop = playPop;
    this.downloadText = downloadText;

    // 10s Reference Track Match EQ state
    this.matchEngine = new ReferenceTrackMatchEqEngine();
    this.matchCapturing = false;
    this.matchTimer = null;

    // 60s Audiogram Wizard state (6 frequencies × Left then Right = 12 steps)
    this.audiogramCtx = null;
    this.audiogramOsc = null;
    this.audiogramStep = 0;
    this.audiogramCurrentLevelDbHl = 15;
    this.audiogramLeft6 = [10, 10, 10, 10, 15, 15];
    this.audiogramRight6 = [10, 10, 10, 10, 15, 15];

    // 5s Opt-in Mic Sweep state
    this.micRunning = false;
    this.micAbortController = null;

    // Diagnostic Audio Tester state
    this.diagCtx = null;
    this.diagSource = null;

    // Auto-suggest banner state
    this.dismissedSuggestKey = null;
    this.currentSuggestedProfile = null;
    this.currentRecommendedDacPresetId = null;
  }

  bind() {
    this.bindAutoEqSuggest();
    this.bindTargetCurveMorph();
    this.bindReferenceMatchEq();
    this.bindAudiogramAndJson();
    this.bindMicCalibration();
    this.bindSpatialAndDiagnostics();
    this.bindHardwareLock();
  }

  bindAutoEqSuggest() {
    document.getElementById("applySuggestedAutoEqBtn")?.addEventListener("click", async () => {
      if (!this.currentSuggestedProfile) return;
      this.playPop();
      await this.updateConfig({ autoEqProfileId: this.currentSuggestedProfile.id });
      this.showToast(`Applied AutoEQ: ${this.currentSuggestedProfile.brand} ${this.currentSuggestedProfile.model}`);
    });

    document.getElementById("dismissSuggestedAutoEqBtn")?.addEventListener("click", () => {
      this.playPop();
      const dev = this.getActiveDevice();
      this.dismissedSuggestKey = `${dev?.id || ""}:${this.currentSuggestedProfile?.id || ""}`;
      this.syncAutoEqSuggestBanner();
    });
  }

  bindTargetCurveMorph() {
    const patchMorph = async (patch) => {
      const cur = this.getConfig()?.targetCurveMorph || {};
      await this.updateConfig({ targetCurveMorph: { ...cur, ...patch } });
    };

    document.getElementById("p5MorphEnabledToggle")?.addEventListener("change", (e) => {
      this.playPop();
      patchMorph({ enabled: e.target.checked });
    });
    document.getElementById("p5MorphPrimarySelect")?.addEventListener("change", (e) => {
      this.playPop();
      patchMorph({ primaryAnchor: e.target.value });
    });
    document.getElementById("p5MorphSecondarySelect")?.addEventListener("change", (e) => {
      this.playPop();
      patchMorph({ secondaryAnchor: e.target.value });
    });
    document.getElementById("p5MorphAmountSlider")?.addEventListener("input", (e) => {
      const pct = Number(e.target.value) || 0;
      const lbl = document.getElementById("p5MorphAmountVal");
      if (lbl) lbl.textContent = `${pct}%`;
      patchMorph({ morphAmount: pct / 100 });
    });
    document.getElementById("p5MorphTiltSlider")?.addEventListener("input", (e) => {
      const v = Number(e.target.value) || 0;
      const lbl = document.getElementById("p5MorphTiltVal");
      if (lbl) lbl.textContent = `${v >= 0 ? "+" : ""}${v.toFixed(1)} dB/oct`;
      patchMorph({ tiltDbPerOct: v });
    });
    document.getElementById("p5MorphBassSlider")?.addEventListener("input", (e) => {
      const v = Number(e.target.value) || 0;
      const lbl = document.getElementById("p5MorphBassVal");
      if (lbl) lbl.textContent = `${v >= 0 ? "+" : ""}${v.toFixed(1)} dB`;
      patchMorph({ bassShelfDb: v });
    });
  }

  bindReferenceMatchEq() {
    document.getElementById("p5MatchStartBtn")?.addEventListener("click", () => {
      this.playPop();
      this.startReferenceMatchCapture();
    });
    document.getElementById("p5MatchStopApplyBtn")?.addEventListener("click", () => {
      this.playPop();
      this.finishReferenceMatchCapture();
    });
    document.getElementById("p5MatchClearBtn")?.addEventListener("click", async () => {
      this.playPop();
      this.stopReferenceMatchTimer();
      await this.updateConfig({
        referenceMatchEq: {
          enabled: false,
          correctionBandDb: new Array(10).fill(0),
          capturedSeconds: 0,
          updatedEpochMs: Date.now()
        }
      });
      this.showToast("Reference Match EQ cleared");
    });
  }

  startReferenceMatchCapture() {
    this.stopReferenceMatchTimer();
    this.matchEngine.reset();
    this.matchCapturing = true;
    const startBtn = document.getElementById("p5MatchStartBtn");
    const stopBtn = document.getElementById("p5MatchStopApplyBtn");
    const badge = document.getElementById("p5MatchStatusBadge");
    if (startBtn) startBtn.disabled = true;
    if (stopBtn) stopBtn.disabled = false;
    if (badge) badge.textContent = "Capturing 0.0 / 10.0s";

    this.matchTimer = setInterval(() => {
      if (!this.matchCapturing) return;
      const frame = this.getLatestFrame();
      let bandDb10 = null;
      if (Array.isArray(frame?.iso10Db) && frame.iso10Db.length >= 10) {
        bandDb10 = frame.iso10Db;
      } else if (Array.isArray(frame?.bins) && frame.bins.length >= 32) {
        // Derive 10-band approximate dB when only 32-bin normalized FFT is present
        bandDb10 = Array.from({ length: 10 }, (_, idx) => {
          const binIdx = Math.min(31, Math.floor((idx / 10) * 30));
          const norm = Math.max(0.0001, Number(frame.bins[binIdx]) || 0.0001);
          return -64 + norm * 60;
        });
      } else {
        bandDb10 = new Array(10).fill(-42);
      }

      this.matchEngine.feedSpectrumFrame(bandDb10, 0.1);
      const pct = Math.min(100, (this.matchEngine.elapsedSec / ReferenceTrackMatchEqEngine.CAPTURE_DURATION_SEC) * 100);
      const fill = document.getElementById("p5MatchProgressFill");
      if (fill) fill.style.width = `${pct.toFixed(1)}%`;
      if (badge) badge.textContent = `Capturing ${this.matchEngine.elapsedSec.toFixed(1)} / 10.0s`;

      if (this.matchEngine.elapsedSec >= ReferenceTrackMatchEqEngine.CAPTURE_DURATION_SEC) {
        this.finishReferenceMatchCapture();
      }
    }, 100);
  }

  stopReferenceMatchTimer() {
    this.matchCapturing = false;
    if (this.matchTimer) {
      clearInterval(this.matchTimer);
      this.matchTimer = null;
    }
    const startBtn = document.getElementById("p5MatchStartBtn");
    const stopBtn = document.getElementById("p5MatchStopApplyBtn");
    if (startBtn) startBtn.disabled = false;
    if (stopBtn) stopBtn.disabled = true;
  }

  async finishReferenceMatchCapture() {
    this.stopReferenceMatchTimer();
    const solved = this.matchEngine.solveMatchEq();
    await this.updateConfig({
      referenceMatchEq: {
        enabled: true,
        correctionBandDb: solved.correctionBandDb,
        capturedSeconds: solved.capturedSeconds,
        updatedEpochMs: Date.now()
      }
    });
    const fill = document.getElementById("p5MatchProgressFill");
    if (fill) fill.style.width = "100%";
    this.showToast(`Applied Match EQ (${solved.capturedSeconds.toFixed(1)}s captured)`);
  }

  bindAudiogramAndJson() {
    const patchHearing = async (patch) => {
      const cur = this.getConfig()?.hearingProfile || {};
      await this.updateConfig({ hearingProfile: { ...cur, ...patch, updatedEpochMs: Date.now() } });
    };

    document.getElementById("p5HearingEnabledToggle")?.addEventListener("change", (e) => {
      this.playPop();
      patchHearing({ enabled: e.target.checked });
    });

    document.getElementById("p5HearingStrengthSlider")?.addEventListener("input", (e) => {
      const pct = Number(e.target.value) || 0;
      const lbl = document.getElementById("p5HearingStrengthVal");
      if (lbl) lbl.textContent = `${pct}%`;
      patchHearing({ compensationStrength: pct / 100 });
    });

    document.getElementById("p5AudioPlayToneBtn")?.addEventListener("click", () => {
      this.playAudiogramPureTone();
    });
    document.getElementById("p5AudioStopToneBtn")?.addEventListener("click", () => {
      this.stopAudiogramPureTone();
    });
    document.getElementById("p5AudioMinusBtn")?.addEventListener("click", () => {
      this.audiogramCurrentLevelDbHl = Math.max(0, this.audiogramCurrentLevelDbHl - 5);
      this.renderAudiogramStep();
      if (this.audiogramOsc) this.playAudiogramPureTone();
    });
    document.getElementById("p5AudioPlusBtn")?.addEventListener("click", () => {
      this.audiogramCurrentLevelDbHl = Math.min(65, this.audiogramCurrentLevelDbHl + 5);
      this.renderAudiogramStep();
      if (this.audiogramOsc) this.playAudiogramPureTone();
    });
    document.getElementById("p5AudioConfirmStepBtn")?.addEventListener("click", async () => {
      this.stopAudiogramPureTone();
      const earIdx = this.audiogramStep < 6 ? 0 : 1;
      const freqIdx = this.audiogramStep % 6;
      if (earIdx === 0) this.audiogramLeft6[freqIdx] = this.audiogramCurrentLevelDbHl;
      else this.audiogramRight6[freqIdx] = this.audiogramCurrentLevelDbHl;

      if (this.audiogramStep < 11) {
        this.audiogramStep += 1;
        this.audiogramCurrentLevelDbHl = 15;
        this.renderAudiogramStep();
      } else {
        const strength = this.getConfig()?.hearingProfile?.compensationStrength ?? 0.45;
        const built = buildHearingProfileFrom6Band(this.audiogramLeft6, this.audiogramRight6, strength);
        await this.updateConfig({ hearingProfile: built });
        this.audiogramStep = 0;
        this.renderAudiogramStep();
        this.showToast("60s L/R Audiogram complete — hearing_profile.json saved & active");
      }
    });
    document.getElementById("p5AudioResetWizardBtn")?.addEventListener("click", () => {
      this.stopAudiogramPureTone();
      this.audiogramStep = 0;
      this.audiogramCurrentLevelDbHl = 15;
      this.audiogramLeft6 = [10, 10, 10, 10, 15, 15];
      this.audiogramRight6 = [10, 10, 10, 10, 15, 15];
      this.renderAudiogramStep();
    });

    document.getElementById("p5HearingApplyJsonBtn")?.addEventListener("click", async () => {
      this.playPop();
      const editor = document.getElementById("p5HearingJsonEditor");
      const msg = document.getElementById("p5HearingValidationMsg");
      const raw = editor?.value || "";
      const parsed = importHearingProfileJson(raw);
      if (!parsed) {
        if (msg) msg.textContent = "Validation error: expected valid JSON with 10-band leftEarThresholdsDbHl & rightEarThresholdsDbHl.";
        return;
      }
      if (window.equiliserApi?.saveHearingProfileJson) {
        const res = await window.equiliserApi.saveHearingProfileJson(raw);
        if (!res?.ok) {
          if (msg) msg.textContent = res?.error || "Failed to save hearing_profile.json";
          return;
        }
      }
      await this.updateConfig({ hearingProfile: parsed });
      if (msg) msg.textContent = "Validated & applied to independent Left/Right WASAPI EQ banks.";
      this.showToast("hearing_profile.json applied");
    });

    document.getElementById("p5HearingExportBtn")?.addEventListener("click", () => {
      this.playPop();
      const json = exportHearingProfileJson(this.getConfig()?.hearingProfile);
      this.downloadText("hearing_profile.json", json);
      this.showToast("Exported hearing_profile.json");
    });

    document.getElementById("p5HearingImportBtn")?.addEventListener("click", () => {
      this.playPop();
      document.getElementById("p5HearingFileInput")?.click();
    });
    document.getElementById("p5HearingFileInput")?.addEventListener("change", async (e) => {
      const file = e.target.files?.[0];
      if (!file) return;
      const text = await file.text();
      e.target.value = "";
      const parsed = importHearingProfileJson(text);
      const msg = document.getElementById("p5HearingValidationMsg");
      if (!parsed) {
        if (msg) msg.textContent = "Invalid hearing_profile.json file.";
        return;
      }
      await this.updateConfig({ hearingProfile: parsed });
      if (msg) msg.textContent = `Imported ${file.name} and applied to L/R EQ.`;
      this.showToast("Imported hearing_profile.json");
    });
  }

  playAudiogramPureTone() {
    this.stopAudiogramPureTone();
    const earIdx = this.audiogramStep < 6 ? 0 : 1;
    const freqHz = AUDIOGRAM_TEST_FREQUENCIES_HZ[this.audiogramStep % 6];
    if (!this.audiogramCtx) {
      this.audiogramCtx = new AudioContext();
    }
    if (this.audiogramCtx.state === "suspended") {
      this.audiogramCtx.resume().catch(() => {});
    }
    const osc = this.audiogramCtx.createOscillator();
    osc.type = "sine";
    osc.frequency.value = freqHz;

    // Map 0..65 dB HL safely to -58..-12 dBFS pure-tone playback amplitude
    const dbfs = -58 + (Math.max(0, Math.min(65, this.audiogramCurrentLevelDbHl)) / 65) * 46;
    const gain = this.audiogramCtx.createGain();
    gain.gain.value = Math.pow(10, dbfs / 20);

    // Strict isolated Left (ch 0) or Right (ch 1) channel routing
    const merger = this.audiogramCtx.createChannelMerger(2);
    osc.connect(gain);
    gain.connect(merger, 0, earIdx);
    merger.connect(this.audiogramCtx.destination);
    osc.start();
    this.audiogramOsc = osc;
  }

  stopAudiogramPureTone() {
    if (this.audiogramOsc) {
      try {
        this.audiogramOsc.stop();
        this.audiogramOsc.disconnect();
      } catch {
      }
      this.audiogramOsc = null;
    }
  }

  renderAudiogramStep() {
    const earName = this.audiogramStep < 6 ? "Left Ear" : "Right Ear";
    const freqHz = AUDIOGRAM_TEST_FREQUENCIES_HZ[this.audiogramStep % 6];
    const titleEl = document.getElementById("p5AudioStepTitle");
    const progEl = document.getElementById("p5AudioStepProgress");
    const levelEl = document.getElementById("p5AudioLevelReadout");
    if (titleEl) titleEl.textContent = `${earName} • ${freqHz} Hz Pure Tone`;
    if (progEl) progEl.textContent = `Step ${this.audiogramStep + 1} / 12`;
    if (levelEl) levelEl.textContent = `${this.audiogramCurrentLevelDbHl} dB HL`;
  }

  bindMicCalibration() {
    document.getElementById("p5MicEnabledToggle")?.addEventListener("change", async (e) => {
      this.playPop();
      const cur = this.getConfig()?.micCalibration || {};
      await this.updateConfig({ micCalibration: { ...cur, enabled: e.target.checked } });
    });

    document.getElementById("p5MicModeSelect")?.addEventListener("change", async (e) => {
      this.playPop();
      const cur = this.getConfig()?.micCalibration || {};
      await this.updateConfig({ micCalibration: { ...cur, mode: e.target.value } });
    });

    document.getElementById("p5MicRunSweepBtn")?.addEventListener("click", () => {
      this.playPop();
      this.runOptInMicSweep();
    });

    document.getElementById("p5MicStopBtn")?.addEventListener("click", () => {
      this.playPop();
      this.abortMicSweep();
    });

    document.getElementById("p5MicClearBtn")?.addEventListener("click", async () => {
      this.playPop();
      this.abortMicSweep();
      const mode = document.getElementById("p5MicModeSelect")?.value || "SPEAKER_RESONANCE";
      await this.updateConfig({
        micCalibration: {
          enabled: false,
          mode,
          correctivePeqDb: new Array(10).fill(0),
          detectedPeakHz: 1000,
          detectedPeakExcessDb: 0,
          earSealQuality: null,
          updatedEpochMs: Date.now()
        }
      });
      this.showToast("Mic calibration PEQ cleared");
    });
  }

  abortMicSweep() {
    if (this.micAbortController) {
      this.micAbortController.abort();
      this.micAbortController = null;
    }
    this.micRunning = false;
  }

  async runOptInMicSweep() {
    const consent = document.getElementById("p5MicConsentCheckbox")?.checked;
    const summaryEl = document.getElementById("p5MicResultSummary");
    const badge = document.getElementById("p5MicStatusBadge");
    if (!consent) {
      if (summaryEl) summaryEl.textContent = "Please check the explicit opt-in box before starting the 5-second microphone sweep.";
      return;
    }
    if (!navigator.mediaDevices?.getUserMedia) {
      if (summaryEl) summaryEl.textContent = "Microphone API unavailable in this environment.";
      return;
    }

    this.abortMicSweep();
    const ac = new AbortController();
    this.micAbortController = ac;
    this.micRunning = true;

    const runBtn = document.getElementById("p5MicRunSweepBtn");
    const stopBtn = document.getElementById("p5MicStopBtn");
    const fill = document.getElementById("p5MicProgressFill");
    if (runBtn) runBtn.disabled = true;
    if (stopBtn) stopBtn.disabled = false;
    if (badge) badge.textContent = "Sweeping 5.0s…";
    if (fill) fill.style.width = "0%";

    let stream = null;
    let ctx = null;
    let timer = null;
    try {
      stream = await navigator.mediaDevices.getUserMedia({
        audio: {
          echoCancellation: false,
          noiseSuppression: false,
          autoGainControl: false
        }
      });
      if (ac.signal.aborted) return;

      ctx = new AudioContext();
      const sr = ctx.sampleRate || 48000;
      const durationSec = 5.0;
      const sweepSamples = generateLogSineSweep(durationSec, sr, 20, 18000, 0.25);
      const sweepBuf = ctx.createBuffer(1, sweepSamples.length, sr);
      sweepBuf.getChannelData(0).set(sweepSamples);

      const src = ctx.createBufferSource();
      src.buffer = sweepBuf;
      src.connect(ctx.destination);

      const micSource = ctx.createMediaStreamSource(stream);
      const processor = ctx.createScriptProcessor(4096, 1, 1);
      const chunks = [];
      processor.onaudioprocess = (ev) => {
        if (!this.micRunning || ac.signal.aborted) return;
        const input = ev.inputBuffer.getChannelData(0);
        chunks.push(new Float32Array(input));
      };
      const silentSink = ctx.createGain();
      silentSink.gain.value = 0;
      micSource.connect(processor);
      processor.connect(silentSink);
      silentSink.connect(ctx.destination);

      const startMs = performance.now();
      timer = setInterval(() => {
        const pct = Math.min(100, ((performance.now() - startMs) / (durationSec * 1000)) * 100);
        if (fill) fill.style.width = `${pct.toFixed(1)}%`;
      }, 80);

      src.start();
      await new Promise((resolve) => {
        const done = () => resolve();
        src.onended = done;
        ac.signal.addEventListener("abort", () => {
          try { src.stop(); } catch {}
          done();
        }, { once: true });
      });

      if (ac.signal.aborted) {
        if (summaryEl) summaryEl.textContent = "Mic sweep aborted. Microphone closed.";
        return;
      }

      const totalLen = chunks.reduce((acc, c) => acc + c.length, 0);
      const merged = new Float32Array(Math.max(1, totalLen));
      let offset = 0;
      for (const c of chunks) {
        merged.set(c, offset);
        offset += c.length;
      }

      const mode = document.getElementById("p5MicModeSelect")?.value || "SPEAKER_RESONANCE";
      const result = analyzeMicSweepResponse(merged, mode, sr);
      await this.updateConfig({
        micCalibration: {
          enabled: true,
          mode,
          correctivePeqDb: result.correctivePeqDb,
          detectedPeakHz: result.detectedPeakHz,
          detectedPeakExcessDb: result.detectedPeakExcessDb,
          earSealQuality: result.earSealQuality,
          updatedEpochMs: Date.now()
        }
      });
      if (fill) fill.style.width = "100%";
      this.showToast(`Mic sweep complete (${mode}) — corrective PEQ applied`);
    } catch (err) {
      if (summaryEl) summaryEl.textContent = `Mic sweep unavailable or denied: ${err?.message || "Permission denied"}`;
    } finally {
      if (timer) clearInterval(timer);
      if (stream) stream.getTracks().forEach((t) => t.stop());
      if (ctx) ctx.close().catch(() => {});
      this.micRunning = false;
      this.micAbortController = null;
      if (runBtn) runBtn.disabled = false;
      if (stopBtn) stopBtn.disabled = true;
    }
  }

  bindSpatialAndDiagnostics() {
    const patchSpatial = async (patch) => {
      const cur = this.getConfig()?.spatialHrtf || {};
      await this.updateConfig({ spatialHrtf: { ...cur, ...patch } });
    };

    document.getElementById("p5Bs2bToggle")?.addEventListener("change", (e) => {
      this.playPop();
      patchSpatial({ bs2bEnabled: e.target.checked });
    });
    document.getElementById("p5HrtfToggle")?.addEventListener("change", (e) => {
      this.playPop();
      patchSpatial({ hrtfEnabled: e.target.checked, headTrackingEnabled: e.target.checked });
    });
    document.getElementById("p5Bs2bCutoffSlider")?.addEventListener("input", (e) => {
      const hz = Number(e.target.value) || 700;
      const lbl = document.getElementById("p5Bs2bCutoffVal");
      if (lbl) lbl.textContent = `${hz} Hz`;
      patchSpatial({ bs2bCutoffHz: hz });
    });
    document.getElementById("p5Bs2bFeedSlider")?.addEventListener("input", (e) => {
      const db = Number(e.target.value) || 4.5;
      const lbl = document.getElementById("p5Bs2bFeedVal");
      if (lbl) lbl.textContent = `${db.toFixed(1)} dB`;
      patchSpatial({ bs2bFeedDb: db });
    });
    document.getElementById("p5HrtfAzSlider")?.addEventListener("input", (e) => {
      const deg = Number(e.target.value) || 0;
      const lbl = document.getElementById("p5HrtfAzVal");
      if (lbl) lbl.textContent = `${deg}°`;
      patchSpatial({ azimuthDeg: deg, headTrackingEnabled: true, hrtfEnabled: true });
    });
    document.getElementById("p5HrtfElSlider")?.addEventListener("input", (e) => {
      const deg = Number(e.target.value) || 0;
      const lbl = document.getElementById("p5HrtfElVal");
      if (lbl) lbl.textContent = `${deg}°`;
      patchSpatial({ elevationDeg: deg, headTrackingEnabled: true, hrtfEnabled: true });
    });
    document.getElementById("p5HrtfWetSlider")?.addEventListener("input", (e) => {
      const pct = Number(e.target.value) || 55;
      const lbl = document.getElementById("p5HrtfWetVal");
      if (lbl) lbl.textContent = `${pct}%`;
      patchSpatial({ hrtfWet: pct / 100 });
    });
    document.getElementById("p5HrtfCenterBtn")?.addEventListener("click", () => {
      this.playPop();
      patchSpatial({ azimuthDeg: 0, elevationDeg: 0 });
    });

    document.getElementById("p5DiagBassHzSlider")?.addEventListener("input", (e) => {
      const lbl = document.getElementById("p5DiagBassHzVal");
      if (lbl) lbl.textContent = `${e.target.value} Hz`;
    });
    document.getElementById("p5DiagPlayBtn")?.addEventListener("click", () => {
      this.playDiagnosticTest();
    });
    document.getElementById("p5DiagStopBtn")?.addEventListener("click", () => {
      this.stopDiagnosticTest();
    });
  }

  playDiagnosticTest() {
    this.stopDiagnosticTest();
    const mode = document.getElementById("p5DiagModeSelect")?.value || "FREQUENCY_SWEEP";
    const sub = document.getElementById("p5DiagSubSelect")?.value || "IN_PHASE_0_DEG";
    const bassHz = Number(document.getElementById("p5DiagBassHzSlider")?.value) || 40;

    if (!this.diagCtx) {
      this.diagCtx = new AudioContext();
    }
    if (this.diagCtx.state === "suspended") {
      this.diagCtx.resume().catch(() => {});
    }
    const sr = this.diagCtx.sampleRate || 48000;
    const durationSec = mode === "FREQUENCY_SWEEP" ? 5.0 : 4.0;
    const phaseMode = ["IN_PHASE_0_DEG", "OUT_OF_PHASE_180_DEG", "LEFT_ONLY", "RIGHT_ONLY"].includes(sub)
      ? sub
      : "IN_PHASE_0_DEG";
    const noiseColor = ["PINK", "WHITE", "BROWN"].includes(sub) ? sub : "PINK";

    const sig = generateDiagnosticSignal(mode, {
      sampleRate: sr,
      durationSec,
      freqHz: mode === "BASS_RATTLE_TEST" ? bassHz : 440,
      phaseMode,
      noiseColor
    });
    const buf = this.diagCtx.createBuffer(2, sig.left.length, sr);
    buf.getChannelData(0).set(sig.left);
    buf.getChannelData(1).set(sig.right);

    const src = this.diagCtx.createBufferSource();
    src.buffer = buf;
    src.loop = mode === "NOISE_GENERATOR" || mode === "BASS_RATTLE_TEST";
    src.connect(this.diagCtx.destination);
    src.onended = () => {
      if (this.diagSource === src) {
        this.diagSource = null;
        const badge = document.getElementById("p5DiagStatusBadge");
        if (badge) badge.textContent = "Stopped";
      }
    };
    src.start();
    this.diagSource = src;
    const badge = document.getElementById("p5DiagStatusBadge");
    if (badge) badge.textContent = `Playing ${mode.replace(/_/g, " ")}`;
  }

  stopDiagnosticTest() {
    if (this.diagSource) {
      try {
        this.diagSource.stop();
        this.diagSource.disconnect();
      } catch {
      }
      this.diagSource = null;
    }
    const badge = document.getElementById("p5DiagStatusBadge");
    if (badge) badge.textContent = "Stopped";
  }

  bindHardwareLock() {
    const patchHw = async (patch) => {
      const cur = this.getConfig()?.hardwareLock || {};
      await this.updateConfig({ hardwareLock: { ...cur, ...patch } });
    };

    document.getElementById("p5WasapiExclusiveToggle")?.addEventListener("change", (e) => {
      this.playPop();
      patchHw({ wasapiExclusiveMode: e.target.checked });
      this.showToast(e.target.checked
        ? "WASAPI Exclusive Mode requested (falls back to Shared if busy)"
        : "WASAPI Shared Mode active");
    });

    document.getElementById("p5SampleRateLockSelect")?.addEventListener("change", (e) => {
      this.playPop();
      patchHw({ sampleRateLock: e.target.value });
    });

    document.getElementById("p5ApplyDacRecommendedBtn")?.addEventListener("click", async () => {
      if (!this.currentRecommendedDacPresetId) return;
      this.playPop();
      await this.selectPreset(this.currentRecommendedDacPresetId);
      this.showToast(`Applied DAC recommended preset: ${this.currentRecommendedDacPresetId}`);
    });
  }

  getActiveDevice() {
    const cfg = this.getConfig();
    const devices = this.getDevices() || [];
    return devices.find((d) => d.id === cfg?.selectedDeviceId) || devices.find((d) => d.isDefault) || devices[0] || {
      id: "default-windows-output",
      name: "Windows Default Audio Output (WASAPI)",
      endpointType: "SPEAKER",
      supportedSampleRates: [44100, 48000, 96000, 192000]
    };
  }

  syncAutoEqSuggestBanner() {
    const banner = document.getElementById("autoEqSuggestBanner");
    if (!banner) return;
    const cfg = this.getConfig();
    const dev = this.getActiveDevice();
    const match = suggestAutoEqForDeviceName(dev?.name || "");
    const key = `${dev?.id || ""}:${match?.id || ""}`;

    if (match && cfg?.autoEqProfileId !== match.id && this.dismissedSuggestKey !== key) {
      this.currentSuggestedProfile = match;
      banner.style.display = "flex";
      const title = document.getElementById("autoEqSuggestTitle");
      const sub = document.getElementById("autoEqSuggestSub");
      if (title) title.textContent = `Auto-Suggest Match: ${match.brand} ${match.model}`;
      if (sub) sub.textContent = `Detected "${dev.name}" • ${match.category} • Preamp ${match.preampDb.toFixed(1)} dB`;
    } else {
      this.currentSuggestedProfile = null;
      banner.style.display = "none";
    }
  }

  sync() {
    const cfg = this.getConfig();
    if (!cfg) return;

    this.syncAutoEqSuggestBanner();

    // 1. Target Curve Morphing
    const morph = cfg.targetCurveMorph || {};
    const morphEn = document.getElementById("p5MorphEnabledToggle");
    if (morphEn) morphEn.checked = Boolean(morph.enabled);
    const primSel = document.getElementById("p5MorphPrimarySelect");
    if (primSel) primSel.value = morph.primaryAnchor || "HARMAN_2019";
    const secSel = document.getElementById("p5MorphSecondarySelect");
    if (secSel) secSel.value = morph.secondaryAnchor || "IEF_NEUTRAL";
    const morphPct = Math.round((Number(morph.morphAmount) || 0) * 100);
    const morphAmtEl = document.getElementById("p5MorphAmountSlider");
    if (morphAmtEl) morphAmtEl.value = String(morphPct);
    const morphAmtVal = document.getElementById("p5MorphAmountVal");
    if (morphAmtVal) morphAmtVal.textContent = `${morphPct}%`;
    const tiltVal = Number(morph.tiltDbPerOct) || 0;
    const tiltEl = document.getElementById("p5MorphTiltSlider");
    if (tiltEl) tiltEl.value = String(tiltVal);
    const tiltLbl = document.getElementById("p5MorphTiltVal");
    if (tiltLbl) tiltLbl.textContent = `${tiltVal >= 0 ? "+" : ""}${tiltVal.toFixed(1)} dB/oct`;
    const bassVal = Number(morph.bassShelfDb) || 0;
    const bassEl = document.getElementById("p5MorphBassSlider");
    if (bassEl) bassEl.value = String(bassVal);
    const bassLbl = document.getElementById("p5MorphBassVal");
    if (bassLbl) bassLbl.textContent = `${bassVal >= 0 ? "+" : ""}${bassVal.toFixed(1)} dB`;

    const morphRes = computeTargetCurveMorph(morph);
    const trimBadge = document.getElementById("p5MorphTrimBadge");
    if (trimBadge) trimBadge.textContent = morph.enabled ? `Trim ${morphRes.unityPreampTrimDb.toFixed(1)} dB` : "Bypassed";
    renderBandStrip(document.getElementById("p5MorphPreviewStrip"), morphRes.bandOffsetsDb);

    // Reference Match EQ
    const matchEq = cfg.referenceMatchEq || {};
    const matchBadge = document.getElementById("p5MatchStatusBadge");
    if (matchBadge && !this.matchCapturing) {
      matchBadge.textContent = matchEq.enabled
        ? `Active (${(Number(matchEq.capturedSeconds) || 0).toFixed(1)}s)`
        : "Idle";
    }
    renderBandStrip(document.getElementById("p5MatchBandsStrip"), matchEq.enabled ? matchEq.correctionBandDb : new Array(10).fill(0));

    // 3. Audiogram & hearing_profile.json
    const hp = cfg.hearingProfile || {};
    const hpEn = document.getElementById("p5HearingEnabledToggle");
    if (hpEn) hpEn.checked = Boolean(hp.enabled);
    const hpStrengthPct = Math.round((hp.compensationStrength ?? 0.45) * 100);
    const hpStrengthEl = document.getElementById("p5HearingStrengthSlider");
    if (hpStrengthEl) hpStrengthEl.value = String(hpStrengthPct);
    const hpStrengthLbl = document.getElementById("p5HearingStrengthVal");
    if (hpStrengthLbl) hpStrengthLbl.textContent = `${hpStrengthPct}%`;
    const hpBadge = document.getElementById("p5HearingStatusBadge");
    if (hpBadge) hpBadge.textContent = hp.enabled ? `L/R Active (${hpStrengthPct}%)` : "Bypassed";

    const jsonEditor = document.getElementById("p5HearingJsonEditor");
    if (jsonEditor && document.activeElement !== jsonEditor) {
      jsonEditor.value = exportHearingProfileJson(hp);
    }
    this.renderAudiogramStep();

    // 4. Mic Calibration
    const mic = cfg.micCalibration || {};
    const micEn = document.getElementById("p5MicEnabledToggle");
    if (micEn) micEn.checked = Boolean(mic.enabled);
    const micModeEl = document.getElementById("p5MicModeSelect");
    if (micModeEl) micModeEl.value = mic.mode || "SPEAKER_RESONANCE";
    const micBadge = document.getElementById("p5MicStatusBadge");
    if (micBadge && !this.micRunning) {
      micBadge.textContent = mic.enabled ? `Active (${mic.mode})` : "Opt-In Only";
    }
    const micSummary = document.getElementById("p5MicResultSummary");
    if (micSummary && !this.micRunning) {
      if (mic.updatedEpochMs > 0) {
        const sealTxt = mic.earSealQuality ? ` • Ear Seal: ${mic.earSealQuality}` : "";
        micSummary.textContent = `Peak ${Math.round(mic.detectedPeakHz || 1000)} Hz (${formatSignedDb(mic.detectedPeakExcessDb)} dB)${sealTxt}`;
      } else {
        micSummary.textContent = "No sweep captured yet.";
      }
    }
    renderBandStrip(document.getElementById("p5MicBandsStrip"), mic.enabled ? mic.correctivePeqDb : new Array(10).fill(0));

    // 5. Spatial HRTF & BS2B
    const sp = cfg.spatialHrtf || {};
    const bs2bEl = document.getElementById("p5Bs2bToggle");
    if (bs2bEl) bs2bEl.checked = Boolean(sp.bs2bEnabled);
    const hrtfEl = document.getElementById("p5HrtfToggle");
    if (hrtfEl) hrtfEl.checked = Boolean(sp.hrtfEnabled || sp.headTrackingEnabled);
    const bsCutEl = document.getElementById("p5Bs2bCutoffSlider");
    if (bsCutEl) bsCutEl.value = String(Math.round(sp.bs2bCutoffHz || 700));
    const bsCutLbl = document.getElementById("p5Bs2bCutoffVal");
    if (bsCutLbl) bsCutLbl.textContent = `${Math.round(sp.bs2bCutoffHz || 700)} Hz`;
    const bsFeedEl = document.getElementById("p5Bs2bFeedSlider");
    if (bsFeedEl) bsFeedEl.value = String(sp.bs2bFeedDb ?? 4.5);
    const bsFeedLbl = document.getElementById("p5Bs2bFeedVal");
    if (bsFeedLbl) bsFeedLbl.textContent = `${Number(sp.bs2bFeedDb ?? 4.5).toFixed(1)} dB`;
    const azEl = document.getElementById("p5HrtfAzSlider");
    if (azEl) azEl.value = String(Math.round(sp.azimuthDeg || 0));
    const azLbl = document.getElementById("p5HrtfAzVal");
    if (azLbl) azLbl.textContent = `${Math.round(sp.azimuthDeg || 0)}°`;
    const elEl = document.getElementById("p5HrtfElSlider");
    if (elEl) elEl.value = String(Math.round(sp.elevationDeg || 0));
    const elLbl = document.getElementById("p5HrtfElVal");
    if (elLbl) elLbl.textContent = `${Math.round(sp.elevationDeg || 0)}°`;
    const wetPct = Math.round((sp.hrtfWet ?? 0.55) * 100);
    const wetEl = document.getElementById("p5HrtfWetSlider");
    if (wetEl) wetEl.value = String(wetPct);
    const wetLbl = document.getElementById("p5HrtfWetVal");
    if (wetLbl) wetLbl.textContent = `${wetPct}%`;
    const spBadge = document.getElementById("p5SpatialStatusBadge");
    if (spBadge) {
      const parts = [];
      if (sp.bs2bEnabled) parts.push("BS2B");
      if (sp.hrtfEnabled || sp.headTrackingEnabled) parts.push(`HRTF ${Math.round(sp.azimuthDeg || 0)}°/${Math.round(sp.elevationDeg || 0)}°`);
      spBadge.textContent = parts.length ? parts.join(" + ") : "Direct Stereo";
    }

    // 6. Hardware Lock
    this.syncHardwarePanel();
  }

  syncHardwarePanel() {
    const cfg = this.getConfig();
    if (!cfg) return;
    const hw = cfg.hardwareLock || {};
    const frame = this.getLatestFrame() || {};
    const dev = this.getActiveDevice();

    const exToggle = document.getElementById("p5WasapiExclusiveToggle");
    if (exToggle) exToggle.checked = Boolean(hw.wasapiExclusiveMode);
    const srSelect = document.getElementById("p5SampleRateLockSelect");
    if (srSelect) srSelect.value = hw.sampleRateLock || "AUTO";

    const supportedRates = Array.isArray(dev?.supportedSampleRates) && dev.supportedSampleRates.length
      ? dev.supportedSampleRates
      : [44100, 48000, 96000, 192000];
    const dac = detectUsbDacProfile(dev?.name || "", Math.max(...supportedRates));
    const codec = classifyBluetoothCodec(dev?.name || "");
    const resolvedRate = resolveHardwareSampleRateLock(hw.sampleRateLock || "AUTO", supportedRates, dac?.maxSampleRateHz || 192000);
    const activeRate = frame.lockedSampleRate || frame.sampleRate || resolvedRate;

    const modeBadge = document.getElementById("p5HwModeBadge");
    if (modeBadge) {
      modeBadge.textContent = frame.exclusiveModeActive
        ? "WASAPI Exclusive Active"
        : (hw.wasapiExclusiveMode ? "Exclusive Requested (Shared Fallback)" : "WASAPI Shared");
    }
    const rateBadge = document.getElementById("p5HwRateBadge");
    if (rateBadge) {
      rateBadge.textContent = `${(activeRate / 1000).toFixed(activeRate % 1000 === 0 ? 0 : 1)} kHz`;
    }
    const ratesTxt = document.getElementById("p5HwSupportedRatesText");
    if (ratesTxt) {
      ratesTxt.textContent = `Supported Rates: ${supportedRates.map((r) => `${(r / 1000).toFixed(r % 1000 === 0 ? 0 : 1)} kHz`).join(" / ")} • Target Lock: ${(resolvedRate / 1000).toFixed(0)} kHz`;
    }
    const codecBadge = document.getElementById("p5BtCodecBadge");
    if (codecBadge) {
      codecBadge.textContent = `Codec: ${codec.label}${codec.isHighRes ? " (Hi-Res)" : ""}`;
    }
    const dacBadge = document.getElementById("p5UsbDacBadge");
    if (dacBadge) {
      dacBadge.textContent = dac
        ? `USB DAC: ${dac.brand} (up to ${Math.round(dac.maxSampleRateHz / 1000)} kHz)`
        : `Output: ${dev?.endpointType || "SPEAKER"}`;
    }
    const devSummary = document.getElementById("p5HwDeviceSummary");
    if (devSummary) {
      devSummary.textContent = `Active Output: ${dev?.name || "Windows Default Audio Output"}`;
    }
    const dacBtn = document.getElementById("p5ApplyDacRecommendedBtn");
    if (dacBtn) {
      if (dac?.recommendedPresetId) {
        this.currentRecommendedDacPresetId = dac.recommendedPresetId;
        dacBtn.style.display = "inline-block";
        dacBtn.textContent = `Apply ${dac.brand} Recommended Preset`;
      } else {
        this.currentRecommendedDacPresetId = null;
        dacBtn.style.display = "none";
      }
    }
  }
}
