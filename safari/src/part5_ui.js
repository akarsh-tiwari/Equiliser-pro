import {
  AUDIOGRAM_TEST_FREQUENCIES_HZ,
  ISO_SHORT_LABELS,
  ReferenceTrackMatchEqEngine,
  analyzeMicSweepResponse,
  buildHearingProfileFrom6Band,
  classifyBluetoothCodec,
  computePerEarCompensationDb,
  computeTargetCurveMorph,
  detectUsbDacProfile,
  exportHearingProfileJson,
  generateDiagnosticSignal,
  generateLogSineSweep,
  importHearingProfileJson,
  resolveHardwareSampleRateLock,
  suggestAutoEqForDeviceName
} from "../shared/dsp_core.mjs";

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
    const lbl = document.createElement("span");
    lbl.textContent = ISO_SHORT_LABELS[i];
    const val = document.createElement("strong");
    val.textContent = formatSignedDb(arr[i] ?? 0);
    pill.append(lbl, val);
    containerEl.appendChild(pill);
  }
}

export class SafariPart5Controller {
  constructor({ getState, persistState, selectPresetById, getLatestTabTelemetry }) {
    this.getState = getState;
    this.persistState = persistState;
    this.selectPresetById = selectPresetById;
    this.getLatestTabTelemetry = getLatestTabTelemetry;

    // AutoEQ auto-suggest state
    this.pendingSuggestedProfile = null;
    this.dismissedDeviceLabel = null;

    // 10s Reference Match EQ state
    this.matchEngine = new ReferenceTrackMatchEqEngine();
    this.matchCapturing = false;
    this.matchTimer = null;

    // 60s Audiogram Wizard state (6 freqs × L then R = 12 steps)
    this.audiogramCtx = null;
    this.audiogramOsc = null;
    this.audiogramStep = 0;
    this.audiogramLevelDbHl = 15;
    this.audiogramLeft6 = [10, 10, 10, 10, 15, 15];
    this.audiogramRight6 = [10, 10, 10, 10, 15, 15];
    this.lastJsonSyncKey = "";

    // Opt-in 5s Mic Calibration state
    this.micRunning = false;

    // Spatial DeviceOrientation tracking state
    this.orientationBound = false;
    this.orientationHandler = null;
    this.orientationBaseAlpha = null;
    this.orientationLastPushMs = 0;

    // Diagnostic Tester WebAudio state
    this.diagCtx = null;
    this.diagSource = null;

    // Local AudioContext sample-rate probe fallback
    this.probedSampleRate = null;
  }

  probeLocalSampleRate() {
    if (this.probedSampleRate) return this.probedSampleRate;
    try {
      const Ctx = window.AudioContext || window.webkitAudioContext;
      if (!Ctx) return 48000;
      const tmp = new Ctx();
      this.probedSampleRate = tmp.sampleRate || 48000;
      tmp.close().catch(() => {});
    } catch {
      this.probedSampleRate = 48000;
    }
    return this.probedSampleRate;
  }

  getActiveSampleRate() {
    const tel = this.getLatestTabTelemetry();
    if (tel && Number.isFinite(tel.sampleRate) && tel.sampleRate >= 8000) {
      return tel.sampleRate;
    }
    return this.probeLocalSampleRate();
  }

  bind() {
    this.bindAutoEqSuggest();
    this.bindTargetMorphAndMatch();
    this.bindAudiogram();
    this.bindMicCalibration();
    this.bindSpatialAndDiagnostics();
    this.bindHardwarePanel();
  }

  sync() {
    this.syncMorphAndMatch();
    this.syncAudiogram();
    this.syncMicCalibration();
    this.syncSpatial();
    this.syncHardwarePanel();
  }

  // -------------------------------------------------------------------------
  // 1. 825+ AutoEQ Device / Bluetooth Auto-Suggest UI Hook
  // -------------------------------------------------------------------------
  bindAutoEqSuggest() {
    const quickInput = document.getElementById("sfDeviceQuickInput");
    const detectBtn = document.getElementById("sfDetectDevicesBtn");
    const matchBtn = document.getElementById("sfMatchDeviceBtn");
    const applyBtn = document.getElementById("sfApplyAutoEqSuggestBtn");
    const dismissBtn = document.getElementById("sfDismissAutoEqSuggestBtn");

    detectBtn?.addEventListener("click", async () => {
      if (!navigator.mediaDevices?.enumerateDevices) {
        this.showSuggestNote("Browser device enumeration unavailable — type your headphone model manually.");
        return;
      }
      try {
        const devices = await navigator.mediaDevices.enumerateDevices();
        const audioOut = devices.filter((d) => (d.kind === "audiooutput" || d.kind === "audioinput") && d.label);
        if (audioOut.length === 0) {
          this.showSuggestNote("Safari hides audio device labels until mic permission is granted — type your headphone model above.");
          return;
        }
        const preferred = audioOut.find((d) => d.kind === "audiooutput") || audioOut[0];
        if (quickInput) quickInput.value = preferred.label;
        this.evaluateDeviceAutoSuggest(preferred.label);
      } catch {
        this.showSuggestNote("Unable to read device labels in Safari sandbox — type your headphone name above.");
      }
    });

    matchBtn?.addEventListener("click", () => {
      const label = (quickInput?.value || "").trim();
      if (!label) return;
      const st = this.getState();
      st.hardwareProfile = { ...(st.hardwareProfile || {}), manualDeviceLabel: label };
      this.dismissedDeviceLabel = null;
      this.evaluateDeviceAutoSuggest(label);
      this.persistState({ skipRender: true });
      this.syncHardwarePanel();
    });

    applyBtn?.addEventListener("click", () => {
      if (!this.pendingSuggestedProfile) return;
      const st = this.getState();
      st.autoEqProfileId = this.pendingSuggestedProfile.id;
      const banner = document.getElementById("sfAutoEqSuggestBanner");
      if (banner) banner.hidden = true;
      this.persistState();
    });

    dismissBtn?.addEventListener("click", () => {
      this.dismissedDeviceLabel = (quickInput?.value || "").trim() || "__dismissed__";
      const banner = document.getElementById("sfAutoEqSuggestBanner");
      if (banner) banner.hidden = true;
    });
  }

  showSuggestNote(msg) {
    const banner = document.getElementById("sfAutoEqSuggestBanner");
    const text = document.getElementById("sfAutoEqSuggestText");
    const applyBtn = document.getElementById("sfApplyAutoEqSuggestBtn");
    this.pendingSuggestedProfile = null;
    if (text) text.textContent = msg;
    if (applyBtn) applyBtn.hidden = true;
    if (banner) banner.hidden = false;
  }

  evaluateDeviceAutoSuggest(deviceLabel) {
    const label = String(deviceLabel || "").trim();
    if (!label || label === this.dismissedDeviceLabel) return;
    const suggestion = suggestAutoEqForDeviceName(label);
    const banner = document.getElementById("sfAutoEqSuggestBanner");
    const text = document.getElementById("sfAutoEqSuggestText");
    const applyBtn = document.getElementById("sfApplyAutoEqSuggestBtn");
    if (!suggestion) {
      this.showSuggestNote(`No close AutoEQ match found for "${label}". Try searching the 825+ catalog below.`);
      return;
    }
    this.pendingSuggestedProfile = suggestion;
    if (text) {
      text.textContent = `Auto-Suggest for "${label}": ${suggestion.brand} ${suggestion.model} (${suggestion.category})`;
    }
    if (applyBtn) applyBtn.hidden = false;
    if (banner) banner.hidden = false;
  }

  // -------------------------------------------------------------------------
  // 2. Target Curve Morphing & 10s Reference Track Match EQ
  // -------------------------------------------------------------------------
  bindTargetMorphAndMatch() {
    const enableChk = document.getElementById("sfMorphEnableChk");
    const primarySel = document.getElementById("sfMorphPrimarySel");
    const secondarySel = document.getElementById("sfMorphSecondarySel");
    const amountSl = document.getElementById("sfMorphAmountSlider");
    const tiltSl = document.getElementById("sfMorphTiltSlider");
    const shelfSl = document.getElementById("sfMorphShelfSlider");
    const resetBtn = document.getElementById("sfMorphResetBtn");

    const pushMorph = (skipRender = true) => {
      const st = this.getState();
      const enabled = Boolean(enableChk?.checked);
      const primaryAnchor = primarySel?.value || "HARMAN_2019";
      const secondaryAnchor = secondarySel?.value || "IEF_NEUTRAL";
      const morphAmount = (Number(amountSl?.value) || 0) / 100;
      const tiltDbPerOct = (Number(tiltSl?.value) || 0) / 100;
      const bassShelfDb = (Number(shelfSl?.value) || 0) / 10;
      const evalRes = computeTargetCurveMorph({
        enabled,
        primaryAnchor,
        secondaryAnchor,
        morphAmount,
        tiltDbPerOct,
        bassShelfDb
      });
      st.targetCurveMorph = {
        enabled,
        primaryAnchor,
        secondaryAnchor,
        morphAmount,
        tiltDbPerOct,
        bassShelfDb,
        bandOffsetsDb: evalRes.bandOffsetsDb,
        unityPreampTrimDb: evalRes.unityPreampTrimDb
      };
      this.syncMorphAndMatch();
      this.persistState({ skipRender });
    };

    enableChk?.addEventListener("change", () => pushMorph(false));
    primarySel?.addEventListener("change", () => pushMorph(false));
    secondarySel?.addEventListener("change", () => pushMorph(false));
    amountSl?.addEventListener("input", () => pushMorph(true));
    tiltSl?.addEventListener("input", () => pushMorph(true));
    shelfSl?.addEventListener("input", () => pushMorph(true));
    resetBtn?.addEventListener("click", () => {
      if (primarySel) primarySel.value = "HARMAN_2019";
      if (secondarySel) secondarySel.value = "IEF_NEUTRAL";
      if (amountSl) amountSl.value = "0";
      if (tiltSl) tiltSl.value = "0";
      if (shelfSl) shelfSl.value = "0";
      if (enableChk) enableChk.checked = false;
      pushMorph(false);
    });

    const matchEnableChk = document.getElementById("sfMatchEnableChk");
    const matchCapBtn = document.getElementById("sfMatchCaptureBtn");
    const matchApplyBtn = document.getElementById("sfMatchApplyBtn");
    const matchClearBtn = document.getElementById("sfMatchClearBtn");

    matchEnableChk?.addEventListener("change", () => {
      const st = this.getState();
      st.referenceMatchEq = { ...(st.referenceMatchEq || {}), enabled: Boolean(matchEnableChk.checked) };
      this.persistState();
    });

    matchCapBtn?.addEventListener("click", () => {
      if (this.matchCapturing) {
        this.stopMatchCapture();
        return;
      }
      this.startMatchCapture();
    });

    matchApplyBtn?.addEventListener("click", () => {
      const st = this.getState();
      const tel = this.getLatestTabTelemetry();
      const targetDb = Array.isArray(tel?.iso10Db) && tel.iso10Db.length === 10
        ? tel.iso10Db
        : [1.0, 0.8, 0.4, 0, 0, 0, 0.2, 0.4, 0, -0.4];
      if (this.matchEngine.frameCount === 0 && Array.isArray(st.referenceMatchEq?.referenceBandDb)) {
        this.matchEngine.feedSpectrumFrame(st.referenceMatchEq.referenceBandDb, 0.1);
      }
      const solved = this.matchEngine.solveMatchEq(targetDb, 6.0);
      st.referenceMatchEq = {
        ...(st.referenceMatchEq || {}),
        enabled: true,
        referenceBandDb: solved.referenceBandDb,
        correctionBandDb: solved.correctionBandDb,
        capturedSeconds: solved.capturedSeconds
      };
      const status = document.getElementById("sfMatchStatus");
      if (status) {
        status.textContent = tel?.active
          ? "Match EQ solved against live Safari tab AnalyserNode & applied to Match EQ stage."
          : "Match EQ solved against flat reference baseline & applied to Match EQ stage.";
      }
      this.persistState();
    });

    matchClearBtn?.addEventListener("click", () => {
      this.stopMatchCapture();
      this.matchEngine.reset();
      const st = this.getState();
      st.referenceMatchEq = {
        enabled: false,
        referenceName: "",
        referenceBandDb: new Array(10).fill(-30),
        correctionBandDb: new Array(10).fill(0),
        capturedSeconds: 0,
        capturedAtIso: null
      };
      const fill = document.getElementById("sfMatchProgressFill");
      if (fill) fill.style.width = "0%";
      const status = document.getElementById("sfMatchStatus");
      if (status) status.textContent = "Reference Match EQ cleared.";
      this.persistState();
    });
  }

  startMatchCapture() {
    this.matchEngine.reset();
    this.matchCapturing = true;
    const startMs = Date.now();
    const durationMs = 10000;
    const btn = document.getElementById("sfMatchCaptureBtn");
    const status = document.getElementById("sfMatchStatus");
    const fill = document.getElementById("sfMatchProgressFill");
    if (btn) btn.textContent = "Stop";

    let activeFrames = 0;
    this.matchTimer = setInterval(() => {
      const elapsed = Date.now() - startMs;
      const pct = Math.min(100, Math.round((elapsed / durationMs) * 100));
      if (fill) fill.style.width = `${pct}%`;

      const tel = this.getLatestTabTelemetry();
      if (tel?.active && Array.isArray(tel.iso10Db) && tel.iso10Db.length === 10) {
        this.matchEngine.feedSpectrumFrame(tel.iso10Db, 0.2);
        activeFrames += 1;
      }

      if (status) {
        const rem = Math.max(0, Math.ceil((durationMs - elapsed) / 1000));
        status.textContent = activeFrames > 0
          ? `Capturing active tab AnalyserNode… ${rem}s remaining (${activeFrames} frames)`
          : `Waiting for playing audio in active Safari tab… ${rem}s remaining`;
      }

      if (elapsed >= durationMs) {
        this.finishMatchCapture(activeFrames);
      }
    }, 200);
  }

  stopMatchCapture() {
    if (this.matchTimer) {
      clearInterval(this.matchTimer);
      this.matchTimer = null;
    }
    this.matchCapturing = false;
    const btn = document.getElementById("sfMatchCaptureBtn");
    if (btn) btn.textContent = "Capture 10s";
  }

  finishMatchCapture(activeFrames) {
    this.stopMatchCapture();
    const status = document.getElementById("sfMatchStatus");
    if (activeFrames < 2) {
      if (status) status.textContent = "No active tab audio detected during 10s capture. Start playback in a Safari tab and retry.";
      return;
    }
    const solved = this.matchEngine.solveMatchEq();
    const nameInput = document.getElementById("sfMatchNameInput");
    const refName = (nameInput?.value || "").trim() || `Safari Reference (${new Date().toLocaleTimeString()})`;

    const st = this.getState();
    st.referenceMatchEq = {
      enabled: true,
      referenceName: refName,
      referenceBandDb: solved.referenceBandDb,
      correctionBandDb: solved.correctionBandDb,
      capturedSeconds: solved.capturedSeconds,
      capturedAtIso: new Date().toISOString()
    };
    if (status) status.textContent = `Captured "${refName}" (${activeFrames} frames) and applied Match EQ.`;
    this.persistState();
  }

  syncMorphAndMatch() {
    const st = this.getState();
    const m = st.targetCurveMorph || {};
    const enableChk = document.getElementById("sfMorphEnableChk");
    const primarySel = document.getElementById("sfMorphPrimarySel");
    const secondarySel = document.getElementById("sfMorphSecondarySel");
    const amountSl = document.getElementById("sfMorphAmountSlider");
    const tiltSl = document.getElementById("sfMorphTiltSlider");
    const shelfSl = document.getElementById("sfMorphShelfSlider");
    const amountVal = document.getElementById("sfMorphAmountVal");
    const tiltVal = document.getElementById("sfMorphTiltVal");
    const shelfVal = document.getElementById("sfMorphShelfVal");

    if (enableChk) enableChk.checked = Boolean(m.enabled);
    if (primarySel && m.primaryAnchor) primarySel.value = m.primaryAnchor;
    if (secondarySel && m.secondaryAnchor) secondarySel.value = m.secondaryAnchor;

    const amtPct = Math.round((Number(m.morphAmount ?? 0)) * 100);
    const tilt = Number(m.tiltDbPerOct ?? 0);
    const shelf = Number(m.bassShelfDb ?? 0);
    if (amountSl && document.activeElement !== amountSl) amountSl.value = String(amtPct);
    if (tiltSl && document.activeElement !== tiltSl) tiltSl.value = String(Math.round(tilt * 100));
    if (shelfSl && document.activeElement !== shelfSl) shelfSl.value = String(Math.round(shelf * 10));
    if (amountVal) amountVal.textContent = `${amtPct}%`;
    if (tiltVal) tiltVal.textContent = `${tilt >= 0 ? "+" : ""}${tilt.toFixed(2)} dB/oct`;
    if (shelfVal) shelfVal.textContent = `${shelf >= 0 ? "+" : ""}${shelf.toFixed(1)} dB`;
    renderBandStrip(document.getElementById("sfMorphStrip"), m.bandOffsetsDb);

    const rm = st.referenceMatchEq || {};
    const matchEnableChk = document.getElementById("sfMatchEnableChk");
    const matchNameInput = document.getElementById("sfMatchNameInput");
    if (matchEnableChk) matchEnableChk.checked = Boolean(rm.enabled);
    if (matchNameInput && document.activeElement !== matchNameInput && rm.referenceName) {
      matchNameInput.value = rm.referenceName;
    }
    renderBandStrip(document.getElementById("sfMatchStrip"), rm.correctionBandDb);
  }

  // -------------------------------------------------------------------------
  // 3. 60s L/R Audiogram Wizard & Validated hearing_profile.json
  // -------------------------------------------------------------------------
  bindAudiogram() {
    const enableChk = document.getElementById("sfHearingEnableChk");
    const strengthSl = document.getElementById("sfHearingStrengthSlider");
    const startBtn = document.getElementById("sfAudioStartBtn");
    const playBtn = document.getElementById("sfAudioPlayToneBtn");
    const downBtn = document.getElementById("sfAudioDownBtn");
    const upBtn = document.getElementById("sfAudioUpBtn");
    const hearBtn = document.getElementById("sfAudioHearBtn");
    const stopBtn = document.getElementById("sfAudioStopBtn");
    const applyJsonBtn = document.getElementById("sfHearingApplyJsonBtn");
    const exportBtn = document.getElementById("sfHearingExportBtn");
    const importInput = document.getElementById("sfHearingImportInput");

    enableChk?.addEventListener("change", () => {
      const st = this.getState();
      st.hearingProfile = { ...(st.hearingProfile || {}), enabled: Boolean(enableChk.checked) };
      this.persistState();
    });

    strengthSl?.addEventListener("input", () => {
      const st = this.getState();
      const compensationStrength = Math.max(0, Math.min(1, (Number(strengthSl.value) || 45) / 100));
      const updated = {
        ...(st.hearingProfile || {}),
        compensationStrength
      };
      const comp = computePerEarCompensationDb(updated);
      st.hearingProfile = {
        ...updated,
        leftCompensation10: comp.leftDb,
        rightCompensation10: comp.rightDb
      };
      this.syncAudiogram();
      this.persistState({ skipRender: true });
    });

    startBtn?.addEventListener("click", () => {
      this.audiogramStep = 0;
      this.audiogramLevelDbHl = 15;
      this.audiogramLeft6 = [10, 10, 10, 10, 15, 15];
      this.audiogramRight6 = [10, 10, 10, 10, 15, 15];
      this.updateAudiogramWizardLabel();
      this.playCurrentAudiogramTone();
    });

    playBtn?.addEventListener("click", () => this.playCurrentAudiogramTone());

    downBtn?.addEventListener("click", () => {
      this.audiogramLevelDbHl = Math.max(0, this.audiogramLevelDbHl - 5);
      this.updateAudiogramWizardLabel();
      this.playCurrentAudiogramTone();
    });

    upBtn?.addEventListener("click", () => {
      this.audiogramLevelDbHl = Math.min(65, this.audiogramLevelDbHl + 5);
      this.updateAudiogramWizardLabel();
      this.playCurrentAudiogramTone();
    });

    hearBtn?.addEventListener("click", () => {
      const isLeft = this.audiogramStep < 6;
      const freqIdx = this.audiogramStep % 6;
      if (isLeft) this.audiogramLeft6[freqIdx] = this.audiogramLevelDbHl;
      else this.audiogramRight6[freqIdx] = this.audiogramLevelDbHl;

      this.stopAudiogramTone();
      this.audiogramStep += 1;
      if (this.audiogramStep >= 12) {
        this.audiogramStep = 0;
        const st = this.getState();
        const strength = Number(st.hearingProfile?.compensationStrength ?? 0.45);
        const profile = buildHearingProfileFrom6Band(this.audiogramLeft6, this.audiogramRight6, strength);
        const comp = computePerEarCompensationDb(profile);
        st.hearingProfile = {
          ...profile,
          enabled: true,
          leftCompensation10: comp.leftDb,
          rightCompensation10: comp.rightDb
        };
        this.lastJsonSyncKey = "";
        const status = document.getElementById("sfHearingStatus");
        if (status) status.textContent = "60s L/R audiogram complete — independent Left/Right WebAudio EQ active.";
        this.persistState();
      } else {
        this.audiogramLevelDbHl = 15;
        this.updateAudiogramWizardLabel();
        this.playCurrentAudiogramTone();
      }
    });

    stopBtn?.addEventListener("click", () => this.stopAudiogramTone());

    applyJsonBtn?.addEventListener("click", () => {
      const area = document.getElementById("sfHearingJsonArea");
      const status = document.getElementById("sfHearingStatus");
      const parsed = importHearingProfileJson(area?.value || "");
      if (!parsed) {
        if (status) status.textContent = "Invalid hearing_profile.json: must include leftEarThresholdsDbHl and rightEarThresholdsDbHl arrays.";
        return;
      }
      const st = this.getState();
      const comp = computePerEarCompensationDb(parsed);
      st.hearingProfile = {
        ...parsed,
        enabled: true,
        leftCompensation10: comp.leftDb,
        rightCompensation10: comp.rightDb
      };
      this.lastJsonSyncKey = "";
      if (status) status.textContent = "Validated hearing_profile.json applied to Left/Right WebAudio EQ.";
      this.persistState();
    });

    exportBtn?.addEventListener("click", () => {
      const st = this.getState();
      const json = exportHearingProfileJson(st.hearingProfile);
      const blob = new Blob([json], { type: "application/json" });
      const url = URL.createObjectURL(blob);
      const a = document.createElement("a");
      a.href = url;
      a.download = "hearing_profile.json";
      a.click();
      URL.revokeObjectURL(url);
    });

    importInput?.addEventListener("change", async (e) => {
      const file = e.target.files?.[0];
      if (!file) return;
      const area = document.getElementById("sfHearingJsonArea");
      const text = await file.text();
      if (area) area.value = text;
      applyJsonBtn?.click();
      e.target.value = "";
    });
  }

  updateAudiogramWizardLabel() {
    const isLeft = this.audiogramStep < 6;
    const freq = AUDIOGRAM_TEST_FREQUENCIES_HZ[this.audiogramStep % 6];
    const stepEl = document.getElementById("sfAudioWizardStep");
    const lvlEl = document.getElementById("sfAudioWizardLevel");
    if (stepEl) stepEl.textContent = `Step ${this.audiogramStep + 1}/12 • ${isLeft ? "Left Ear" : "Right Ear"} • ${freq} Hz`;
    if (lvlEl) lvlEl.textContent = `${this.audiogramLevelDbHl} dB HL`;
  }

  playCurrentAudiogramTone() {
    this.stopAudiogramTone();
    const Ctx = window.AudioContext || window.webkitAudioContext;
    if (!Ctx) return;
    if (!this.audiogramCtx || this.audiogramCtx.state === "closed") {
      this.audiogramCtx = new Ctx();
    }
    if (this.audiogramCtx.state === "suspended") {
      this.audiogramCtx.resume().catch(() => {});
    }
    const ctx = this.audiogramCtx;
    const isLeft = this.audiogramStep < 6;
    const freq = AUDIOGRAM_TEST_FREQUENCIES_HZ[this.audiogramStep % 6];
    const dbfs = Math.max(-62, Math.min(-14, -58 + this.audiogramLevelDbHl * 0.6));
    const gainLin = Math.pow(10, dbfs / 20);

    const osc = ctx.createOscillator();
    osc.type = "sine";
    osc.frequency.value = freq;
    const amp = ctx.createGain();
    const now = ctx.currentTime;
    amp.gain.setValueAtTime(0.0001, now);
    amp.gain.linearRampToValueAtTime(gainLin, now + 0.04);
    amp.gain.setValueAtTime(gainLin, now + 1.15);
    amp.gain.linearRampToValueAtTime(0.0001, now + 1.25);

    const merger = ctx.createChannelMerger(2);
    osc.connect(amp);
    amp.connect(merger, 0, isLeft ? 0 : 1);
    merger.connect(ctx.destination);
    osc.start(now);
    osc.stop(now + 1.28);
    this.audiogramOsc = osc;
    osc.onended = () => {
      if (this.audiogramOsc === osc) this.audiogramOsc = null;
    };
  }

  stopAudiogramTone() {
    if (this.audiogramOsc) {
      try {
        this.audiogramOsc.stop();
      } catch {
        // ignore
      }
      this.audiogramOsc = null;
    }
  }

  syncAudiogram() {
    const st = this.getState();
    const hp = st.hearingProfile || {};
    const enableChk = document.getElementById("sfHearingEnableChk");
    const strengthSl = document.getElementById("sfHearingStrengthSlider");
    const strengthVal = document.getElementById("sfHearingStrengthVal");
    const area = document.getElementById("sfHearingJsonArea");

    if (enableChk) enableChk.checked = Boolean(hp.enabled);
    const pct = Math.round((Number(hp.compensationStrength ?? 0.45)) * 100);
    if (strengthSl && document.activeElement !== strengthSl) strengthSl.value = String(pct);
    if (strengthVal) strengthVal.textContent = `${pct}%`;

    const syncKey = JSON.stringify([hp.leftEarThresholdsDbHl, hp.rightEarThresholdsDbHl, hp.compensationStrength]);
    if (area && document.activeElement !== area && syncKey !== this.lastJsonSyncKey) {
      area.value = exportHearingProfileJson(hp);
      this.lastJsonSyncKey = syncKey;
    }
  }

  // -------------------------------------------------------------------------
  // 4. Opt-In 5s Mic Calibration (getUserMedia + WebAudio Sweep + PEQ)
  // -------------------------------------------------------------------------
  bindMicCalibration() {
    const enableChk = document.getElementById("sfMicEnableChk");
    const optInChk = document.getElementById("sfMicOptInChk");
    const modeSel = document.getElementById("sfMicModeSelect");
    const runBtn = document.getElementById("sfMicRunBtn");
    const clearBtn = document.getElementById("sfMicClearBtn");

    enableChk?.addEventListener("change", () => {
      const st = this.getState();
      st.micCalibration = { ...(st.micCalibration || {}), enabled: Boolean(enableChk.checked) };
      this.persistState();
    });

    optInChk?.addEventListener("change", () => {
      const st = this.getState();
      st.micCalibration = { ...(st.micCalibration || {}), optInMicConsent: Boolean(optInChk.checked) };
      this.persistState({ skipRender: true });
    });

    modeSel?.addEventListener("change", () => {
      const st = this.getState();
      st.micCalibration = { ...(st.micCalibration || {}), mode: modeSel.value };
      this.persistState({ skipRender: true });
    });

    runBtn?.addEventListener("click", () => this.runOptInMicSweep());

    clearBtn?.addEventListener("click", () => {
      const st = this.getState();
      st.micCalibration = {
        ...(st.micCalibration || {}),
        enabled: false,
        correctivePeqDb: new Array(10).fill(0),
        detectedPeakHz: null,
        detectedPeakExcessDb: null,
        earSealQuality: null,
        calibratedAtIso: null
      };
      const fill = document.getElementById("sfMicProgressFill");
      if (fill) fill.style.width = "0%";
      const status = document.getElementById("sfMicStatus");
      if (status) status.textContent = "Mic calibration PEQ cleared.";
      this.persistState();
    });
  }

  async runOptInMicSweep() {
    if (this.micRunning) return;
    const st = this.getState();
    const status = document.getElementById("sfMicStatus");
    const fill = document.getElementById("sfMicProgressFill");
    const optInChk = document.getElementById("sfMicOptInChk");

    if (!optInChk?.checked) {
      if (status) status.textContent = "Check the opt-in microphone consent box first to run the 5s sweep.";
      return;
    }
    if (!navigator.mediaDevices?.getUserMedia) {
      if (status) status.textContent = "Safari popup sandbox does not expose getUserMedia here. Run calibration in an active tab or macOS app.";
      return;
    }

    this.micRunning = true;
    let stream = null;
    let ctx = null;
    try {
      if (status) status.textContent = "Requesting one-time microphone permission…";
      stream = await navigator.mediaDevices.getUserMedia({
        audio: { echoCancellation: false, noiseSuppression: false, autoGainControl: false }
      });

      const Ctx = window.AudioContext || window.webkitAudioContext;
      ctx = new Ctx();
      const sampleRate = ctx.sampleRate || 48000;
      const durationSec = 5.0;
      const sweepSamples = generateLogSineSweep(durationSec, sampleRate, 20, 18000, 0.25);

      const sweepBuf = ctx.createBuffer(1, sweepSamples.length, sampleRate);
      sweepBuf.copyToChannel(sweepSamples, 0);
      const src = ctx.createBufferSource();
      src.buffer = sweepBuf;
      src.connect(ctx.destination);

      const micSource = ctx.createMediaStreamSource(stream);
      const recorder = ctx.createScriptProcessor ? ctx.createScriptProcessor(4096, 1, 1) : null;
      const capturedChunks = [];
      const silentSink = ctx.createGain();
      silentSink.gain.value = 0;

      if (recorder) {
        recorder.onaudioprocess = (ev) => {
          const ch = ev.inputBuffer.getChannelData(0);
          capturedChunks.push(new Float32Array(ch));
        };
        micSource.connect(recorder);
        recorder.connect(silentSink);
        silentSink.connect(ctx.destination);
      }

      const startMs = Date.now();
      const progressTimer = setInterval(() => {
        const pct = Math.min(100, Math.round(((Date.now() - startMs) / (durationSec * 1000)) * 100));
        if (fill) fill.style.width = `${pct}%`;
      }, 100);

      if (status) status.textContent = "Playing 5s log-sine sweep (20 Hz → 18 kHz) & analyzing response…";
      src.start();
      await new Promise((resolve) => setTimeout(resolve, durationSec * 1000 + 150));
      clearInterval(progressTimer);
      if (fill) fill.style.width = "100%";

      const totalLen = capturedChunks.reduce((acc, c) => acc + c.length, 0);
      const merged = new Float32Array(totalLen);
      let off = 0;
      for (const c of capturedChunks) {
        merged.set(c, off);
        off += c.length;
      }

      const mode = document.getElementById("sfMicModeSelect")?.value || "SPEAKER_RESONANCE";
      const analysis = analyzeMicSweepResponse(merged, mode, sampleRate);
      st.micCalibration = {
        enabled: true,
        optInMicConsent: true,
        mode,
        correctivePeqDb: analysis.correctivePeqDb,
        detectedPeakHz: analysis.detectedPeakHz,
        detectedPeakExcessDb: analysis.detectedPeakExcessDb,
        earSealQuality: analysis.earSealQuality,
        calibratedAtIso: new Date().toISOString()
      };
      if (status) {
        const sealTxt = analysis.earSealQuality ? ` • Seal ${analysis.earSealQuality}` : "";
        status.textContent = `Done (${mode}): Peak ${analysis.detectedPeakHz} Hz (+${analysis.detectedPeakExcessDb} dB)${sealTxt} • PEQ applied.`;
      }
      this.persistState();
    } catch (err) {
      if (status) status.textContent = `Mic sweep cancelled or blocked by Safari permissions (${err?.name || "PermissionDenied"}).`;
    } finally {
      this.micRunning = false;
      if (stream) stream.getTracks().forEach((t) => t.stop());
      if (ctx) ctx.close().catch(() => {});
    }
  }

  syncMicCalibration() {
    const st = this.getState();
    const mc = st.micCalibration || {};
    const enableChk = document.getElementById("sfMicEnableChk");
    const optInChk = document.getElementById("sfMicOptInChk");
    const modeSel = document.getElementById("sfMicModeSelect");
    if (enableChk) enableChk.checked = Boolean(mc.enabled);
    if (optInChk) optInChk.checked = Boolean(mc.optInMicConsent);
    if (modeSel && mc.mode) modeSel.value = mc.mode;
    renderBandStrip(document.getElementById("sfMicStrip"), mc.correctivePeqDb);
  }

  // -------------------------------------------------------------------------
  // 5. Spatial HRTF / BS2B (+ DeviceOrientation) & Diagnostic Tester Suite
  // -------------------------------------------------------------------------
  bindSpatialAndDiagnostics() {
    const bs2bChk = document.getElementById("sfBs2bChk");
    const hrtfChk = document.getElementById("sfHrtfChk");
    const headTrackChk = document.getElementById("sfHeadTrackChk");
    const cutoffSl = document.getElementById("sfBs2bCutoffSlider");
    const feedSl = document.getElementById("sfBs2bFeedSlider");
    const azSl = document.getElementById("sfHrtfAzSlider");
    const elSl = document.getElementById("sfHrtfElSlider");
    const wetSl = document.getElementById("sfHrtfWetSlider");
    const centerBtn = document.getElementById("sfHrtfCenterBtn");

    const pushSpatial = (skipRender = true) => {
      const st = this.getState();
      st.spatialHrtf = {
        bs2bEnabled: Boolean(bs2bChk?.checked),
        bs2bCutoffHz: Number(cutoffSl?.value) || 700,
        bs2bFeedDb: Number(feedSl?.value) || 4.5,
        hrtfEnabled: Boolean(hrtfChk?.checked),
        headTrackingEnabled: Boolean(headTrackChk?.checked),
        azimuthDeg: Number(azSl?.value) || 0,
        elevationDeg: Number(elSl?.value) || 0,
        wetMix: (Number(wetSl?.value) || 50) / 100
      };
      this.syncSpatial();
      this.persistState({ skipRender });
    };

    bs2bChk?.addEventListener("change", () => pushSpatial(false));
    hrtfChk?.addEventListener("change", () => pushSpatial(false));
    cutoffSl?.addEventListener("input", () => pushSpatial(true));
    feedSl?.addEventListener("input", () => pushSpatial(true));
    azSl?.addEventListener("input", () => pushSpatial(true));
    elSl?.addEventListener("input", () => pushSpatial(true));
    wetSl?.addEventListener("input", () => pushSpatial(true));

    centerBtn?.addEventListener("click", () => {
      this.orientationBaseAlpha = null;
      if (azSl) azSl.value = "0";
      if (elSl) elSl.value = "0";
      pushSpatial(false);
    });

    headTrackChk?.addEventListener("change", async () => {
      const enabled = Boolean(headTrackChk.checked);
      const status = document.getElementById("sfHeadTrackStatus");
      if (!enabled) {
        this.detachDeviceOrientation();
        if (status) status.textContent = "DeviceOrientation head tracking off — using manual azimuth/elevation.";
        pushSpatial(false);
        return;
      }
      if (typeof window.DeviceOrientationEvent === "undefined") {
        headTrackChk.checked = false;
        if (status) status.textContent = "DeviceOrientation sensor unavailable on this Mac/browser — use manual azimuth/elevation sliders.";
        return;
      }
      try {
        if (typeof window.DeviceOrientationEvent.requestPermission === "function") {
          const perm = await window.DeviceOrientationEvent.requestPermission();
          if (perm !== "granted") {
            headTrackChk.checked = false;
            if (status) status.textContent = "Motion & Orientation permission denied by user.";
            return;
          }
        }
        this.attachDeviceOrientation();
        if (hrtfChk) hrtfChk.checked = true;
        if (status) status.textContent = "DeviceOrientation tracking active — tilt/turn device to steer HRTF azimuth/elevation.";
        pushSpatial(false);
      } catch {
        headTrackChk.checked = false;
        if (status) status.textContent = "DeviceOrientation permission requires a motion-capable device — manual sliders remain active.";
      }
    });

    // Diagnostic Tester Suite buttons
    document.querySelectorAll("[data-sf-diag]").forEach((btn) => {
      btn.addEventListener("click", () => {
        const mode = btn.getAttribute("data-sf-diag");
        this.playDiagnosticTest(mode);
      });
    });
    document.getElementById("sfDiagStopBtn")?.addEventListener("click", () => this.stopDiagnosticTest());
  }

  attachDeviceOrientation() {
    if (this.orientationBound) return;
    this.orientationBaseAlpha = null;
    this.orientationHandler = (ev) => {
      if (ev.alpha == null && ev.beta == null) return;
      const now = Date.now();
      if (now - this.orientationLastPushMs < 120) return;
      this.orientationLastPushMs = now;

      if (this.orientationBaseAlpha === null && ev.alpha != null) {
        this.orientationBaseAlpha = ev.alpha;
      }
      let deltaAz = ev.alpha != null && this.orientationBaseAlpha != null
        ? ev.alpha - this.orientationBaseAlpha
        : 0;
      if (deltaAz > 180) deltaAz -= 360;
      if (deltaAz < -180) deltaAz += 360;
      const az = Math.round(Math.max(-90, Math.min(90, deltaAz)) / 5) * 5;
      const el = Math.round(Math.max(-60, Math.min(60, Number(ev.beta || 0) - 45)) / 5) * 5;

      const st = this.getState();
      st.spatialHrtf = { ...(st.spatialHrtf || {}), hrtfEnabled: true, headTrackingEnabled: true, azimuthDeg: az, elevationDeg: el };
      this.syncSpatial();
      this.persistState({ skipRender: true });
    };
    window.addEventListener("deviceorientation", this.orientationHandler);
    this.orientationBound = true;
  }

  detachDeviceOrientation() {
    if (this.orientationBound && this.orientationHandler) {
      window.removeEventListener("deviceorientation", this.orientationHandler);
    }
    this.orientationBound = false;
    this.orientationHandler = null;
    this.orientationBaseAlpha = null;
  }

  playDiagnosticTest(rawMode) {
    this.stopDiagnosticTest();
    const Ctx = window.AudioContext || window.webkitAudioContext;
    if (!Ctx) return;
    if (!this.diagCtx || this.diagCtx.state === "closed") {
      this.diagCtx = new Ctx();
    }
    if (this.diagCtx.state === "suspended") {
      this.diagCtx.resume().catch(() => {});
    }
    const ctx = this.diagCtx;
    const sr = ctx.sampleRate || 48000;
    let sig;
    let durationSec = 4.0;
    let label = rawMode;

    if (rawMode === "FREQUENCY_SWEEP") {
      durationSec = 5.0;
      sig = generateDiagnosticSignal("FREQUENCY_SWEEP", { sampleRate: sr, durationSec });
      label = "20–20k Sweep";
    } else if (rawMode === "LR_PHASE_CHECK") {
      // Build 4-segment sequence: Left -> Right -> In-Phase -> 180° Out-of-Phase
      const segDur = 1.0;
      const lOnly = generateDiagnosticSignal("LR_PHASE_CHECK", { sampleRate: sr, durationSec: segDur, phaseMode: "LEFT_ONLY" });
      const rOnly = generateDiagnosticSignal("LR_PHASE_CHECK", { sampleRate: sr, durationSec: segDur, phaseMode: "RIGHT_ONLY" });
      const inPh = generateDiagnosticSignal("LR_PHASE_CHECK", { sampleRate: sr, durationSec: segDur, phaseMode: "IN_PHASE_0_DEG" });
      const outPh = generateDiagnosticSignal("LR_PHASE_CHECK", { sampleRate: sr, durationSec: segDur, phaseMode: "OUT_OF_PHASE_180_DEG" });
      const total = lOnly.left.length + rOnly.left.length + inPh.left.length + outPh.left.length;
      const left = new Float32Array(total);
      const right = new Float32Array(total);
      let off = 0;
      for (const s of [lOnly, rOnly, inPh, outPh]) {
        left.set(s.left, off);
        right.set(s.right, off);
        off += s.left.length;
      }
      sig = { left, right };
      durationSec = 4.0;
      label = "L / R / 0° / 180° Phase";
    } else if (rawMode === "BASS_RATTLE_TEST") {
      durationSec = 4.0;
      sig = generateDiagnosticSignal("BASS_RATTLE_TEST", { sampleRate: sr, durationSec, freqHz: 45 });
      label = "45 Hz Bass Rattle";
    } else {
      const color = rawMode === "WHITE_NOISE" ? "WHITE" : rawMode === "BROWN_NOISE" ? "BROWN" : "PINK";
      durationSec = 4.0;
      sig = generateDiagnosticSignal("NOISE_GENERATOR", { sampleRate: sr, durationSec, noiseColor: color });
      label = `${color} Noise`;
    }

    const frames = sig.left.length;
    const buf = ctx.createBuffer(2, frames, sr);
    buf.copyToChannel(sig.left, 0);
    buf.copyToChannel(sig.right, 1);

    const src = ctx.createBufferSource();
    src.buffer = buf;
    src.connect(ctx.destination);
    src.start();
    this.diagSource = src;

    const status = document.getElementById("sfDiagStatus");
    if (status) status.textContent = `Playing ${label} (${durationSec.toFixed(1)}s)`;
    src.onended = () => {
      if (this.diagSource === src) {
        this.diagSource = null;
        if (status) status.textContent = "Idle";
      }
    };
  }

  stopDiagnosticTest() {
    if (this.diagSource) {
      try {
        this.diagSource.stop();
      } catch {
        // ignore
      }
      this.diagSource = null;
    }
    const status = document.getElementById("sfDiagStatus");
    if (status) status.textContent = "Idle";
  }

  syncSpatial() {
    const st = this.getState();
    const sp = st.spatialHrtf || {};
    const bs2bChk = document.getElementById("sfBs2bChk");
    const hrtfChk = document.getElementById("sfHrtfChk");
    const headTrackChk = document.getElementById("sfHeadTrackChk");
    const cutoffSl = document.getElementById("sfBs2bCutoffSlider");
    const feedSl = document.getElementById("sfBs2bFeedSlider");
    const azSl = document.getElementById("sfHrtfAzSlider");
    const elSl = document.getElementById("sfHrtfElSlider");
    const wetSl = document.getElementById("sfHrtfWetSlider");
    const bs2bReadout = document.getElementById("sfBs2bReadout");
    const hrtfReadout = document.getElementById("sfHrtfReadout");

    if (bs2bChk) bs2bChk.checked = Boolean(sp.bs2bEnabled);
    if (hrtfChk) hrtfChk.checked = Boolean(sp.hrtfEnabled);
    if (headTrackChk) headTrackChk.checked = Boolean(sp.headTrackingEnabled);

    const cutoff = Math.round(Number(sp.bs2bCutoffHz ?? 700));
    const feed = Number(sp.bs2bFeedDb ?? 4.5);
    const az = Math.round(Number(sp.azimuthDeg ?? 0));
    const el = Math.round(Number(sp.elevationDeg ?? 0));
    const wet = Math.round((Number(sp.wetMix ?? 0.5)) * 100);

    if (cutoffSl && document.activeElement !== cutoffSl) cutoffSl.value = String(cutoff);
    if (feedSl && document.activeElement !== feedSl) feedSl.value = String(feed);
    if (azSl && document.activeElement !== azSl) azSl.value = String(az);
    if (elSl && document.activeElement !== elSl) elSl.value = String(el);
    if (wetSl && document.activeElement !== wetSl) wetSl.value = String(wet);
    if (bs2bReadout) bs2bReadout.textContent = `${cutoff} Hz • ${feed.toFixed(1)} dB`;
    if (hrtfReadout) hrtfReadout.textContent = `${az}° / ${el}° • ${wet}%`;
  }

  // -------------------------------------------------------------------------
  // 6. Hardware, Actual AudioContext.sampleRate & DAC/Codec Profile Panel
  // -------------------------------------------------------------------------
  bindHardwarePanel() {
    const rateSel = document.getElementById("sfHwRateSelect");
    const codecSel = document.getElementById("sfHwCodecSelect");
    const dacSel = document.getElementById("sfHwDacSelect");
    const applyRecBtn = document.getElementById("sfHwApplyRecommendedBtn");

    const pushHw = () => {
      const st = this.getState();
      st.hardwareProfile = {
        ...(st.hardwareProfile || {}),
        sampleRateLock: rateSel?.value || "AUTO",
        manualCodecOverride: codecSel?.value || "AUTO",
        manualDacOverride: dacSel?.value || "AUTO"
      };
      this.syncHardwarePanel();
      this.persistState({ skipRender: true });
    };

    rateSel?.addEventListener("change", pushHw);
    codecSel?.addEventListener("change", pushHw);
    dacSel?.addEventListener("change", pushHw);

    applyRecBtn?.addEventListener("click", () => {
      const st = this.getState();
      const hw = st.hardwareProfile || {};
      const dacInfo = hw.manualDacOverride && hw.manualDacOverride !== "AUTO"
        ? detectUsbDacProfile(hw.manualDacOverride, this.getActiveSampleRate())
        : null;
      const recPreset = dacInfo?.recommendedPresetId || "harman_over_ear_2018";
      this.selectPresetById(recPreset);
    });
  }

  syncHardwarePanel() {
    const st = this.getState();
    const hw = st.hardwareProfile || {};
    const actualRate = this.getActiveSampleRate();
    const rateBadge = document.getElementById("sfActualSampleRateBadge");
    if (rateBadge) rateBadge.textContent = `AudioContext ${(actualRate / 1000).toFixed(1)} kHz`;

    const rateSel = document.getElementById("sfHwRateSelect");
    const codecSel = document.getElementById("sfHwCodecSelect");
    const dacSel = document.getElementById("sfHwDacSelect");
    if (rateSel && hw.sampleRateLock) rateSel.value = String(hw.sampleRateLock);
    if (codecSel && hw.manualCodecOverride) codecSel.value = hw.manualCodecOverride;
    if (dacSel && hw.manualDacOverride) dacSel.value = hw.manualDacOverride;

    const codecSourceName = hw.manualCodecOverride && hw.manualCodecOverride !== "AUTO"
      ? hw.manualCodecOverride
      : (hw.manualDeviceLabel || "");
    const codecInfo = codecSourceName ? classifyBluetoothCodec(codecSourceName) : null;
    const dacInfo = hw.manualDacOverride && hw.manualDacOverride !== "AUTO"
      ? detectUsbDacProfile(hw.manualDacOverride, actualRate)
      : (hw.manualDeviceLabel ? detectUsbDacProfile(hw.manualDeviceLabel, actualRate) : null);
    const resolvedRate = resolveHardwareSampleRateLock(
      hw.sampleRateLock || "AUTO",
      [actualRate],
      dacInfo?.maxSampleRateHz || actualRate
    );

    const badgesEl = document.getElementById("sfHwBadges");
    if (badgesEl) {
      badgesEl.innerHTML = "";
      const addPill = (txt, active = false) => {
        const span = document.createElement("span");
        span.className = `pill${active ? " active" : ""}`;
        span.textContent = txt;
        badgesEl.appendChild(span);
      };
      addPill(`Actual: ${(actualRate / 1000).toFixed(1)} kHz`, true);
      addPill("Browser Sandbox (Shared Mix)");
      if (codecInfo && codecInfo.codec !== "NONE") {
        addPill(`BT: ${codecInfo.label}${codecInfo.isHighRes ? " • Hi-Res" : ""}`, true);
      }
      if (dacInfo) {
        addPill(`DAC: ${dacInfo.brand} (${Math.round(dacInfo.maxSampleRateHz / 1000)} kHz)`, true);
      }
    }

    const summaryEl = document.getElementById("sfHwSummary");
    if (summaryEl) {
      const targetMap = { SR_48K: 48000, SR_96K: 96000, SR_192K: 192000 };
      const requestedHz = targetMap[hw.sampleRateLock] || 0;
      const parts = [];
      if (requestedHz > 0 && requestedHz !== actualRate) {
        parts.push(`Target ${requestedHz / 1000} kHz requested — Safari AudioContext runs at OS rate (${actualRate / 1000} kHz; set in macOS Audio MIDI Setup).`);
      } else {
        parts.push(`WebAudio DSP running at ${resolvedRate / 1000} kHz.`);
      }
      if (dacInfo) {
        parts.push(`${dacInfo.brand} profile active (recommended preset: ${dacInfo.recommendedPresetId}).`);
      }
      summaryEl.textContent = parts.join(" ");
    }
  }
}
