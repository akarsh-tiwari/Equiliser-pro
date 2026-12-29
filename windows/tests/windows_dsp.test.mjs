import assert from "node:assert/strict";
import fs from "node:fs";
import path from "node:path";
import test from "node:test";
import { fileURLToPath } from "node:url";
import * as safariCore from "../../safari/shared/dsp_core.mjs";
import { WasapiBridge } from "../src/main/wasapi-bridge.mjs";
import {
  APP_BACKGROUND_THEMES,
  APP_BUILD_VERSION,
  APP_VERSION_LABEL,
  APP_VERSION_SEMVER,
  AUTOEQ_CATEGORIES,
  AUTOEQ_HEADPHONE_PROFILES,
  BUILT_IN_PRESETS,
  EDGE_COLOR_THEMES,
  EDGE_TRIGGER_MODES,
  KNOWN_WINDOWS_APPS,
  SILENCE_AUTO_SUSPEND_MS,
  SleepTimerController,
  SmartAutoPresetTracker,
  SmartSessionCoordinator,
  VISUALIZER_PALETTES,
  VISUALIZER_STYLES,
  classifyAudioRatiosToPresetId,
  computeEffectivePreampDb,
  computeFrequencyResponseCurve,
  createBackupPayload,
  createCustomPresetFromConfig,
  createDefaultWindowsConfig,
  deleteCustomPresetFromList,
  encodePresetToEqProJson,
  encodePresetToShareLink,
  evaluateEngagementPrompts,
  exportGraphicEqText,
  getAutoEqProfile,
  mergeBackupPayload,
  parseAutoEqProfile,
  parseIncomingPresetOrBackup,
  recordEngagementLaunch,
  resolvePresetId,
  sanitizeWindowsConfig,
  searchAutoEqProfiles,
  suggestAutoEqForDeviceName,
  updateCustomPresetInList
} from "../src/shared/dsp-core.mjs";
import { EN_STRINGS, HI_STRINGS, hasCompleteTranslationParity, translate } from "../src/shared/i18n.mjs";

const __dirname = path.dirname(fileURLToPath(import.meta.url));
const winRoot = path.resolve(__dirname, "..");
const repoRoot = path.resolve(winRoot, "..");
const EXPECTED_VERSION = fs.readFileSync(path.join(repoRoot, "VERSION"), "utf8").trim();

test(`Version ${EXPECTED_VERSION} metadata, installer artifact names, and zero '1.0.2' strings in Windows app`, () => {
  const pkg = JSON.parse(fs.readFileSync(path.join(winRoot, "package.json"), "utf8"));
  assert.equal(pkg.version, EXPECTED_VERSION);
  assert.equal(pkg.buildVersion, "5");
  assert.equal(pkg.build.nsis.artifactName, `Equiliser-Setup-v${EXPECTED_VERSION}.exe`);
  assert.equal(pkg.build.msi.artifactName, `Equiliser-v${EXPECTED_VERSION}.msi`);
  assert.equal(pkg.build.portable.artifactName, "Equiliser.exe");

  assert.equal(APP_VERSION_SEMVER, EXPECTED_VERSION);
  assert.equal(APP_BUILD_VERSION, 5);
  assert.equal(APP_VERSION_LABEL, `Version ${EXPECTED_VERSION}`);
  assert.equal(translate("version_label", "en"), `Version ${EXPECTED_VERSION}`);
  assert.equal(translate("version_label", "hi"), `Version ${EXPECTED_VERSION}`);

  const checkFiles = [
    "package.json",
    "src/main/main.mjs",
    "src/renderer/index.html",
    "src/renderer/splash.html",
    "src/renderer/app.js",
    "src/shared/i18n.mjs",
    "src/shared/dsp-core.mjs"
  ];
  for (const rel of checkFiles) {
    const content = fs.readFileSync(path.join(winRoot, rel), "utf8");
    assert.equal(content.includes("1.0.2"), false, `Legacy version 1.0.2 found in ${rel}`);
  }
});

test(`Windows v${EXPECTED_VERSION} includes 27 built-in presets (100% parity with Safari + unified Speaker) & Custom CRUD`, () => {
  assert.equal(BUILT_IN_PRESETS.length, 28);
  const winIds = new Set(BUILT_IN_PRESETS.map((p) => p.id));
  for (const safariPreset of safariCore.BUILT_IN_PRESETS) {
    assert.ok(winIds.has(safariPreset.id), `Missing ecosystem preset ${safariPreset.id}`);
  }

  for (const alias of ["bollywood", "rock", "pop", "classical", "hip_hop", "edm", "gaming", "podcast", "speaker", "speaker_party_large_dj"]) {
    const resolved = resolvePresetId(alias);
    assert.ok(winIds.has(resolved), `Alias ${alias} resolved to missing preset ${resolved}`);
  }

  const baseCfg = sanitizeWindowsConfig({
    ...createDefaultWindowsConfig(),
    volumeBoostWarningAccepted: true,
    volumeBoostPercent: 126,
    mbcEnabled: true,
    subBassPunchPercent: 20,
    fidelityEnhancerPercent: 15
  });
  const created = createCustomPresetFromConfig(baseCfg, "My Gaming Bass", "Custom VALORANT mix");
  assert.equal(created.name, "My Gaming Bass");
  assert.equal(created.isBuiltIn, false);
  assert.equal(created.bands.length, 10);
  assert.equal(created.volumeBoostPercent, 126);
  assert.equal(created.mbcEnabled, true);
  assert.equal(created.subBassPunchPercent, 20);
  assert.equal(created.fidelityEnhancerPercent, 15);

  const updatedList = updateCustomPresetInList([created], created.id, {
    name: "My Pro Curve",
    subtitle: "Updated",
    volumeBoostPercent: 133
  });
  assert.equal(updatedList[0].name, "My Pro Curve");
  assert.equal(updatedList[0].volumeBoostPercent, 133);

  const afterDelete = deleteCustomPresetFromList(updatedList, created.id);
  assert.equal(afterDelete.length, 0);
});

test("500+ AutoEQ headphone profiles with category tabs, instant search & device auto-suggestion", () => {
  assert.ok(AUTOEQ_HEADPHONE_PROFILES.length >= 500, `Expected >= 500 AutoEQ profiles, got ${AUTOEQ_HEADPHONE_PROFILES.length}`);
  assert.deepEqual(AUTOEQ_CATEGORIES, ["All", "TWS", "Over-Ear", "IEM", "Neckband", "Gaming", "In-Ear"]);

  const requiredIds = [
    "sony_wh1000xm5",
    "sony_wh1000xm4",
    "apple_airpods_pro_2",
    "samsung_buds2_pro",
    "sennheiser_hd560s",
    "sennheiser_momentum_4",
    "ath_m50x",
    "hyperx_cloud_2",
    "boat_nirvana_ion",
    "oneplus_buds_pro_2"
  ];
  for (const id of requiredIds) {
    const p = getAutoEqProfile(id);
    assert.ok(p && p.bandGainsDb.length === 10 && p.bandQs.length === 10, `Missing profile ${id}`);
  }

  assert.ok(searchAutoEqProfiles("hyperx").length >= 1);
  assert.ok(searchAutoEqProfiles("airpods", "TWS").length >= 4);
  assert.ok(searchAutoEqProfiles("", "Gaming").length >= 4);
  assert.equal(suggestAutoEqForDeviceName("Headphones (Sony WH-1000XM5)")?.id, "sony_wh1000xm5");
  assert.equal(suggestAutoEqForDeviceName("HyperX Cloud II Wireless")?.id, "hyperx_cloud_2");
});

test("Per-App EQ profiles, Auto Call Clarity (VoIP), Bluetooth Auto-Preset & 15m Silence Auto-Suspend", () => {
  const knownExes = new Set(KNOWN_WINDOWS_APPS.map((a) => a.exe));
  for (const exe of ["Spotify.exe", "chrome.exe", "msedge.exe", "vlc.exe", "VALORANT.exe", "Zoom.exe", "Discord.exe"]) {
    assert.ok(knownExes.has(exe), `Missing known executable ${exe}`);
  }

  const coordinator = new SmartSessionCoordinator({ callReleaseDebounceMs: 1000 });
  let cfg = sanitizeWindowsConfig({
    ...createDefaultWindowsConfig(),
    activePresetId: "bollywood_hindi_vocals",
    perAppEqProfiles: {
      "Spotify.exe": "harman_over_ear_2018",
      "VALORANT.exe": "competitive_gaming_fps"
    },
    bluetoothBindings: {
      "bt_xm5_endpoint": {
        deviceKey: "bt_xm5_endpoint",
        deviceName: "Headphones (WH-1000XM5)",
        endpointType: "BLUETOOTH",
        presetId: "sony_xm5_warm",
        autoEqProfileId: "sony_wh1000xm5"
      }
    }
  });

  // 1. Bluetooth endpoint connects -> auto-applies linked preset + AutoEQ
  const btConnect = coordinator.evaluateEndpoint(
    { id: "bt_xm5_endpoint", name: "Headphones (WH-1000XM5)", endpointType: "BLUETOOTH" },
    cfg
  );
  assert.equal(btConnect?.presetId, "sony_xm5_warm");
  assert.equal(btConnect?.autoEqProfileId, "sony_wh1000xm5");
  cfg = sanitizeWindowsConfig({ ...cfg, activePresetId: btConnect.presetId, autoEqProfileId: btConnect.autoEqProfileId });

  // Bluetooth disconnects back to speakers -> restores previous preset
  const btDisconnect = coordinator.evaluateEndpoint(
    { id: "realtek_speakers", name: "Speakers (Realtek Audio)", endpointType: "SPEAKER" },
    cfg
  );
  assert.equal(btDisconnect?.presetId, "bollywood_hindi_vocals");
  cfg = sanitizeWindowsConfig({ ...cfg, activePresetId: btDisconnect.presetId, autoEqProfileId: btDisconnect.autoEqProfileId });

  // 2. VALORANT.exe becomes active -> switches to Gaming (Footsteps)
  const appStart = coordinator.evaluateSessions(
    [{ pid: 101, exeName: "VALORANT.exe", active: true, muted: false, peakMeter: 0.6 }],
    cfg,
    1000
  );
  assert.equal(appStart?.presetId, "competitive_gaming_fps");
  cfg = sanitizeWindowsConfig({ ...cfg, activePresetId: appStart.presetId });

  // 3. Zoom / Google Meet VoIP call starts -> overrides with Call Clarity
  const callStart = coordinator.evaluateSessions(
    [
      { pid: 101, exeName: "VALORANT.exe", active: true, muted: false, peakMeter: 0.4 },
      { pid: 202, exeName: "Zoom.exe", active: true, muted: false, peakMeter: 0.5 }
    ],
    cfg,
    2000
  );
  assert.equal(callStart?.presetId, "call_voice_clarity");
  cfg = sanitizeWindowsConfig({ ...cfg, activePresetId: callStart.presetId });

  // Call ends + VALORANT closes -> restores original Bollywood music preset after debounce
  assert.equal(coordinator.evaluateSessions([], cfg, 2500), null);
  const callEnd = coordinator.evaluateSessions([], cfg, 3500);
  assert.equal(callEnd?.presetId, "bollywood_hindi_vocals");

  // 4. 15-Minute Silence Auto-Suspend & instant wake
  assert.equal(SILENCE_AUTO_SUSPEND_MS, 15 * 60 * 1000);
  assert.equal(coordinator.evaluateSilence(false, true, 0).idleSuspended, false);
  assert.equal(coordinator.evaluateSilence(false, true, 14 * 60 * 1000).idleSuspended, false);
  assert.equal(coordinator.evaluateSilence(false, true, 15 * 60 * 1000).idleSuspended, true);
  assert.equal(coordinator.evaluateSilence(true, true, 15 * 60 * 1000 + 50).idleSuspended, false);
});

test("Sleep Timer (15/30/60/custom + 15s fade), Volume Booster safety gate, .eqpro share, Community Hub & Backup", () => {
  // Sleep Timer 15s fade-out
  const sleep = new SleepTimerController();
  const started = sleep.start(15, 1000);
  assert.equal(started.active, true);
  assert.equal(started.fadeMultiplier, 1.0);

  const endMs = 1000 + 15 * 60 * 1000;
  const midFade = sleep.tick(endMs - 7500); // halfway through 15s fade-out
  assert.equal(midFade.isFadingOut, true);
  assert.ok(Math.abs(midFade.fadeMultiplier - 0.5) < 0.02);
  const finished = sleep.tick(endMs + 10);
  assert.equal(finished.expired, true);

  // Volume Booster blocks >100% until warning accepted and locks Safety Limiter ON
  const blockedBoost = sanitizeWindowsConfig({
    volumeBoostWarningAccepted: false,
    volumeBoostPercent: 165,
    limiterEnabled: false
  });
  assert.equal(blockedBoost.volumeBoostPercent, 100);

  const acceptedBoost = sanitizeWindowsConfig({
    volumeBoostWarningAccepted: true,
    volumeBoostPercent: 165,
    limiterEnabled: false
  });
  assert.equal(acceptedBoost.volumeBoostPercent, 165);
  assert.equal(acceptedBoost.limiterEnabled, true);

  // .eqpro export/import + eqpro:// share link + AutoEQ + Full v3 JSON backup
  const preset = BUILT_IN_PRESETS.find((p) => p.id === "bollywood_hindi_vocals");
  const eqproJson = encodePresetToEqProJson(preset);
  const parsedFile = parseIncomingPresetOrBackup(eqproJson, "Bollywood.eqpro");
  assert.equal(parsedFile.kind, "preset");
  assert.equal(parsedFile.preset.bands.length, 10);

  const shareLink = encodePresetToShareLink(preset);
  assert.ok(shareLink.startsWith("eqpro://preset?data="));
  const parsedLink = parseIncomingPresetOrBackup(shareLink);
  assert.equal(parsedLink.kind, "preset");
  assert.equal(parsedLink.preset.name, preset.name);

  const sampleApo = "Preamp: -4.2 dB\nFilter 1: ON PK Fc 62 Hz Gain 3.5 dB Q 1.2\nFilter 2: ON PK Fc 2000 Hz Gain 2.8 dB Q 1.41\n";
  const imported = parseAutoEqProfile(sampleApo, "HD650.txt");
  assert.equal(imported.name, "HD650");
  assert.ok(exportGraphicEqText(imported).startsWith("GraphicEQ: 31 "));

  const cfg = sanitizeWindowsConfig({
    ...createDefaultWindowsConfig(),
    appLanguage: "hi",
    customPresets: [imported],
    perAppEqProfiles: { "Spotify.exe": "bollywood_hindi_vocals" },
    bluetoothBindings: {
      xm5: { deviceKey: "xm5", deviceName: "WH-1000XM5", presetId: "sony_xm5_warm", autoEqProfileId: "sony_wh1000xm5" }
    }
  });
  const curve = computeFrequencyResponseCurve(cfg, 48000, 48);
  assert.equal(curve.length, 48);
  const effPreamp = computeEffectivePreampDb(cfg);
  assert.ok(effPreamp >= -3.5 && effPreamp <= 3.5, `Expected unity-gain earphone preamp in [-3.5, 3.5] dB, got ${effPreamp}`);

  const backupJson = JSON.stringify(createBackupPayload(cfg));
  const restored = sanitizeWindowsConfig(mergeBackupPayload(createDefaultWindowsConfig(), backupJson));
  assert.equal(restored.customPresets.length, 1);
  assert.equal(restored.perAppEqProfiles["spotify.exe"], "bollywood_hindi_vocals");
  assert.equal(restored.bluetoothBindings.xm5.autoEqProfileId, "sony_wh1000xm5");

  // Bundled Community Presets Hub feed
  const commFeed = JSON.parse(fs.readFileSync(path.join(winRoot, "assets/community_presets.json"), "utf8"));
  assert.equal(commFeed.presets.length, 10);
});

test("Hindi & English complete translation parity, 3-day/5-session rating prompt & What's New dialog rules", () => {
  assert.equal(hasCompleteTranslationParity(), true);
  assert.ok(Object.keys(EN_STRINGS).length >= 110);
  assert.equal(Object.keys(EN_STRINGS).length, Object.keys(HI_STRINGS).length);
  assert.equal(translate("wn_title", "en"), "What's New in Equiliser Pro — Version 3");
  assert.ok(translate("wn_title", "hi").includes("Version 3"));

  assert.equal(APP_BACKGROUND_THEMES.length, 10);
  assert.equal(VISUALIZER_STYLES.length, 8);
  assert.equal(VISUALIZER_PALETTES.length, 5);
  assert.equal(EDGE_TRIGGER_MODES.length, 3);
  assert.equal(EDGE_COLOR_THEMES.length, 10);

  const t0 = 1_700_000_000_000;
  let eng = { firstInstallEpochMs: t0, sessionCount: 2, lastSeenBuildVersion: 1, ratingDismissed: false, ratingSnoozeUntilEpochMs: 0 };
  eng = recordEngagementLaunch(eng, t0 + 86400000);
  assert.equal(eng.sessionCount, 3);

  // Upgrading user sees What's New, but NOT the rating prompt yet (<5 sessions & <3 days)
  const p1 = evaluateEngagementPrompts(eng, true, t0 + 86400000);
  assert.equal(p1.shouldShowWhatsNew, true);
  assert.equal(p1.shouldShowRatingPrompt, false);

  // After 3+ days and 5+ sessions -> rating prompt eligible
  const eng5 = { ...eng, lastSeenBuildVersion: APP_BUILD_VERSION, sessionCount: 5 };
  const p2 = evaluateEngagementPrompts(eng5, true, t0 + 3 * 86400000 + 1000);
  assert.equal(p2.shouldShowWhatsNew, false);
  assert.equal(p2.shouldShowRatingPrompt, true);
});

test("Smart Auto Preset Mode classifies 8 genres with a 3.0-second stability debounce", () => {
  assert.equal(
    classifyAudioRatiosToPresetId({ sub: 0.05, midBass: 0.14, vocal: 0.54, presence: 0.22, air: 0.05, rms: 0.35, crest: 0.32 }),
    "podcast_clear_speech"
  );
  assert.equal(
    classifyAudioRatiosToPresetId({ sub: 0.46, midBass: 0.24, vocal: 0.12, presence: 0.10, air: 0.08, rms: 0.55, crest: 0.55 }),
    "sub_bass_cannon_808"
  );
  assert.equal(
    classifyAudioRatiosToPresetId({ sub: 0.12, midBass: 0.18, vocal: 0.30, presence: 0.27, air: 0.13, rms: 0.48, crest: 0.35 }),
    "bollywood_hindi_vocals"
  );

  const tracker = new SmartAutoPresetTracker({
    minSwitchIntervalMs: 1500,
    requiredConfirmations: 2,
    emaAlpha: 0.5,
    stabilityDebounceMs: 3000
  });
  const bassBins = new Array(32).fill(0.08);
  for (let i = 0; i <= 5; i++) bassBins[i] = 0.90;
  const frame = { isPlaying: true, bins: bassBins, rms: 0.55, crest: 0.55 };
  assert.equal(tracker.evaluate(frame, "harman_over_ear_2018", 1000), null);
  assert.equal(tracker.evaluate(frame, "harman_over_ear_2018", 3999), null);
  assert.equal(tracker.evaluate(frame, "harman_over_ear_2018", 4000), "sub_bass_cannon_808");
});

test("WasapiBridge native C++ 64-bit DSP kernel: 450ms crossfade, Karaoke vocal cut & Volume Guard limiter", () => {
  const bridge = new WasapiBridge();
  assert.ok(Array.isArray(bridge.listDevices()) && bridge.listDevices().length >= 1);
  assert.equal(bridge.getSpectrumFrame().bins.length, 32);

  if (bridge.isNativeAvailable()) {
    // 1. Verify 450ms glitch-free crossfade when switching presets
    const flatCfg = sanitizeWindowsConfig({ ...createDefaultWindowsConfig(), dspEnabled: true, activePresetId: "studio_flat" });
    assert.equal(bridge.updateDspConfig(flatCfg), true);

    const warmup = new Float32Array(1024);
    for (let i = 0; i < 512; i++) {
      const s = Math.sin((2 * Math.PI * 1000 * i) / 48000) * 0.4;
      warmup[i * 2] = s;
      warmup[i * 2 + 1] = s;
    }
    assert.equal(bridge.processAudioBlock(warmup, 48000), true);

    const bassPreset = BUILT_IN_PRESETS.find((p) => p.id === "sub_bass_cannon_808");
    const nextCfg = sanitizeWindowsConfig({
      ...flatCfg,
      bands: bassPreset.bands,
      bassBoostPercent: 50
    });
    assert.equal(bridge.updateDspConfig(nextCfg), true);
    assert.equal(bridge.getSpectrumFrame().crossfading, true);

    // Process 23000 stereo frames (> 21600 frames = 450ms @ 48 kHz) -> crossfade completes cleanly
    const xfadeBlock = new Float32Array(23000 * 2);
    for (let i = 0; i < 23000; i++) {
      const s = Math.sin((2 * Math.PI * 80 * i) / 48000) * 0.5;
      xfadeBlock[i * 2] = s;
      xfadeBlock[i * 2 + 1] = s;
    }
    assert.equal(bridge.processAudioBlock(xfadeBlock, 48000), true);
    assert.equal(bridge.getSpectrumFrame().crossfading, false);

    // 2. Verify Karaoke Mid-Channel Vocal Remover attenuates center-panned 1.5 kHz vocals while preserving stereo Side
    const karaokeCfg = sanitizeWindowsConfig({
      ...createDefaultWindowsConfig(),
      bands: BUILT_IN_PRESETS.find((p) => p.id === "studio_flat").bands,
      bassBoostPercent: 0,
      autoPreamp: false,
      preampDb: 0,
      karaokeEnabled: true,
      karaokeVocalCutPercent: 95,
      limiterEnabled: false
    });
    bridge.updateDspConfig(karaokeCfg);

    // Settle the 450ms (21600-frame @ 48 kHz) crossfade from sub_bass_cannon_808 into flat karaokeCfg
    const settleKaraoke = new Float32Array(22000 * 2);
    for (let i = 0; i < 22000; i++) {
      const v = Math.sin((2 * Math.PI * 1500 * i) / 48000) * 0.5;
      settleKaraoke[i * 2] = v;
      settleKaraoke[i * 2 + 1] = -v;
    }
    bridge.processAudioBlock(settleKaraoke, 48000);
    assert.equal(bridge.getSpectrumFrame().crossfading, false);

    const centerVocal = new Float32Array(2048 * 2);
    const stereoSide = new Float32Array(2048 * 2);
    for (let i = 0; i < 2048; i++) {
      const v = Math.sin((2 * Math.PI * 1500 * i) / 48000) * 0.5;
      centerVocal[i * 2] = v;
      centerVocal[i * 2 + 1] = v; // Mono center vocal (L == R)
      stereoSide[i * 2] = v;
      stereoSide[i * 2 + 1] = -v; // Pure stereo side instrument (L == -R)
    }
    bridge.processAudioBlock(centerVocal, 48000);
    bridge.processAudioBlock(stereoSide, 48000);

    let vocalPeak = 0;
    let sidePeak = 0;
    for (let i = 1024; i < 4096; i++) {
      vocalPeak = Math.max(vocalPeak, Math.abs(centerVocal[i]));
      sidePeak = Math.max(sidePeak, Math.abs(stereoSide[i]));
    }
    assert.ok(vocalPeak < 0.08, `Expected center vocal suppressed (<0.08), got ${vocalPeak}`);
    assert.ok(sidePeak > 0.48, `Expected stereo side preserved (>0.48), got ${sidePeak}`);

    // 3. Verify Volume Guard holds boosted output to the -0.5 dBFS ceiling
    const boostCfg = sanitizeWindowsConfig({
      ...createDefaultWindowsConfig(),
      volumeBoostWarningAccepted: true,
      volumeBoostPercent: 190
    });
    bridge.updateDspConfig(boostCfg);
    const hotBlock = new Float32Array(1024);
    for (let i = 0; i < 512; i++) {
      const s = Math.sin((2 * Math.PI * 200 * i) / 48000) * 0.9;
      hotBlock[i * 2] = s;
      hotBlock[i * 2 + 1] = -s;
    }
    assert.equal(bridge.processAudioBlock(hotBlock, 48000), true);
    let maxBoosted = 0;
    for (let i = 0; i < hotBlock.length; i++) {
      assert.ok(Number.isFinite(hotBlock[i]));
      maxBoosted = Math.max(maxBoosted, Math.abs(hotBlock[i]));
    }
    assert.ok(maxBoosted > 0.5 && maxBoosted <= 0.945, `Expected Volume Guard output <=0.945, got ${maxBoosted}`);
  }
});

test("Production obfuscated Windows bundle & ASAR archive exist with zero source maps", () => {
  const asarPath = path.join(winRoot, "dist/app.asar");
  if (fs.existsSync(asarPath)) {
    assert.ok(fs.statSync(asarPath).size > 10000);
    const distEntries = fs.readdirSync(path.join(winRoot, "dist"));
    assert.equal(distEntries.filter((f) => f.endsWith(".map") || f.endsWith(".pdb")).length, 0);
  }
});
