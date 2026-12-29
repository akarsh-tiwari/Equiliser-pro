import test from "node:test";
import assert from "node:assert/strict";
import fs from "node:fs";
import path from "node:path";
import { execFileSync } from "node:child_process";
import { fileURLToPath } from "node:url";

import {
  APP_BUILD_VERSION,
  APP_VERSION_STRING,
  APP_VERSION_LABEL,
  RAMP_DURATION_MS,
  RAMP_TIME_CONSTANT_SEC,
  BUILT_IN_PRESETS,
  SIGNATURE_GENRE_SHORTCUTS,
  COMMUNITY_PRESETS,
  AUTOEQ_HEADPHONE_PROFILES,
  AUTOEQ_CATEGORIES,
  BACKGROUND_THEMES,
  ISO_FREQUENCIES,
  defaultConfig,
  sanitizeConfig,
  searchAutoEqProfiles,
  resolveThemePalette,
  normalizeDomainRuleKey,
  resolveSiteProfileForHost,
  classifyTabAudioContext,
  computeMidSideKaraokeMatrix,
  computeSleepTimerFadeGain,
  shouldShowRatingPrompt,
  compositeResponseCurve,
  effectivePreampDb,
  parseAutoEqText,
  exportGraphicEqText,
  encodePresetToEqProJson,
  encodePresetToShareLink,
  parseIncomingPresetOrBackup,
  createBackupPayload,
  mergeBackupPayload,
  extractPreEqFeaturesFromPcm,
  classifyAudioRatiosToPresetId,
  SmartAutoPresetTracker
} from "../shared/dsp_core.mjs";
import {
  EN_STRINGS,
  HI_STRINGS,
  translate,
  hasCompleteTranslationParity
} from "../shared/i18n.mjs";

const __dirname = path.dirname(fileURLToPath(import.meta.url));
const repoRoot = path.resolve(__dirname, "../..");
const EXPECTED_VERSION = fs.readFileSync(path.join(repoRoot, "VERSION"), "utf8").trim();

test(`Safari v${EXPECTED_VERSION} version is consistent across constants, manifests, and popup labels`, () => {
  assert.equal(APP_BUILD_VERSION, 302);
  assert.equal(APP_VERSION_STRING, EXPECTED_VERSION);
  assert.equal(APP_VERSION_LABEL, `v${EXPECTED_VERSION}`);

  const manifest = JSON.parse(fs.readFileSync(path.join(repoRoot, "safari/manifest.json"), "utf8"));
  assert.equal(manifest.version, EXPECTED_VERSION);
  const extensionManifest = JSON.parse(fs.readFileSync(path.join(repoRoot, "safari/extension/manifest.json"), "utf8"));
  assert.equal(extensionManifest.version, EXPECTED_VERSION);

  const popupHtml = fs.readFileSync(path.join(repoRoot, "safari/src/popup.html"), "utf8");
  assert.ok(popupHtml.includes(`v${EXPECTED_VERSION}`), `Popup must display v${EXPECTED_VERSION}`);
  assert.ok(
    popupHtml.includes(`What's New in Equiliser Pro — v${EXPECTED_VERSION}`),
    `Missing v${EXPECTED_VERSION} changelog banner`
  );
});

test("28 Built-in Presets include signature genres, 4 full-DSP speaker profiles, RPG, Battle Royale, audiobook & call clarity", () => {
  assert.equal(BUILT_IN_PRESETS.length, 28);
  assert.equal(BUILT_IN_PRESETS[0].id, "m4_air_speakers_master");

  const requiredGenreIds = [
    "bollywood_hindi_vocals",
    "rock_metal_clarity",
    "pop_modern_radio",
    "classical_orchestral_hall",
    "hip_hop_808_boom",
    "punchy_club_edm",
    "competitive_gaming_fps",
    "podcast_clear_speech",
    "call_voice_clarity",
    "speaker_unified",
    "speaker_home_theater",
    "speaker_party",
    "speaker_small_clarity",
    "gaming_immersive_rpg",
    "audiobook_warm_voice"
  ];
  for (const reqId of requiredGenreIds) {
    assert.ok(BUILT_IN_PRESETS.some((p) => p.id === reqId), `Missing required built-in preset: ${reqId}`);
  }
  assert.equal(SIGNATURE_GENRE_SHORTCUTS.length, 8);

  const ids = new Set();
  for (const preset of BUILT_IN_PRESETS) {
    assert.ok(!ids.has(preset.id), `Duplicate preset id: ${preset.id}`);
    ids.add(preset.id);
    assert.equal(preset.bands.length, 10);
    preset.bands.forEach((b, idx) => {
      assert.equal(b.frequencyHz, ISO_FREQUENCIES[idx]);
      assert.ok(b.gainDb >= -12 && b.gainDb <= 12);
      assert.ok(b.qFactor >= 0.5 && b.qFactor <= 4.0);
    });
  }
});

test("500+ AutoEq Headphone Profiles with instant search, category filters & headroom compensation", () => {
  assert.ok(AUTOEQ_HEADPHONE_PROFILES.length >= 500, `Expected >= 500 AutoEq profiles, got ${AUTOEQ_HEADPHONE_PROFILES.length}`);
  assert.deepEqual(AUTOEQ_CATEGORIES, ["All", "TWS", "Over-Ear", "IEM", "Neckband", "Gaming", "In-Ear"]);

  const uniqueIds = new Set(AUTOEQ_HEADPHONE_PROFILES.map((p) => p.id));
  assert.equal(uniqueIds.size, AUTOEQ_HEADPHONE_PROFILES.length);

  const sony = searchAutoEqProfiles("Sony XM5", "All");
  assert.ok(sony.length >= 2);
  const gamingOnly = searchAutoEqProfiles("", "Gaming");
  assert.ok(gamingOnly.length >= 4);
  const iemOnly = searchAutoEqProfiles("", "IEM");
  assert.ok(iemOnly.length >= 4);

  const flat = BUILT_IN_PRESETS.find((p) => p.id === "studio_flat");
  const curveWithAutoEq = compositeResponseCurve(flat.bands, 0, 120, 48000, "sennheiser_hd600");
  const maxAutoDb = Math.max(...curveWithAutoEq.map((pt) => pt.gainDb));
  assert.ok(maxAutoDb > 4.0);

  const preDb = effectivePreampDb(0, true, flat.bands, 0, "sennheiser_hd600");
  assert.ok(preDb <= 0 && preDb >= -4.5, `Expected unity-gain AutoEQ preamp in [-4.5, 0] dB, got ${preDb}`);
});

test("Per-Website (Per-Domain) EQ Profiles normalize URLs and match subdomains cleanly", () => {
  assert.equal(normalizeDomainRuleKey("https://www.youtube.com/watch?v=123"), "youtube.com");
  assert.equal(normalizeDomainRuleKey("open.spotify.com:443/track/abc"), "open.spotify.com");

  const memory = {
    "youtube.com": { activePresetId: "podcast_clear_speech" },
    "open.spotify.com": { activePresetId: "sub_bass_cannon_808" },
    "meet.google.com": { activePresetId: "call_voice_clarity" }
  };

  assert.equal(resolveSiteProfileForHost("www.youtube.com", memory)?.profile.activePresetId, "podcast_clear_speech");
  assert.equal(resolveSiteProfileForHost("m.youtube.com", memory)?.profile.activePresetId, "podcast_clear_speech");
  assert.equal(resolveSiteProfileForHost("open.spotify.com", memory)?.profile.activePresetId, "sub_bass_cannon_808");
  assert.equal(resolveSiteProfileForHost("meet.google.com", memory)?.profile.activePresetId, "call_voice_clarity");
  assert.equal(resolveSiteProfileForHost("example.org", memory), null);
});

test("Enhanced Smart Auto Mode detects browser calls (Meet, Zoom, Teams) -> Auto Call Clarity, plus streaming media & speech/podcast", () => {
  assert.equal(RAMP_DURATION_MS, 450);
  assert.equal(RAMP_TIME_CONSTANT_SEC, 0.15);

  const meetCtx = classifyTabAudioContext({ hostname: "meet.google.com", pathname: "/abc-defg-hij" });
  assert.equal(meetCtx.kind, "web_call");
  assert.equal(meetCtx.recommendedPresetId, "call_voice_clarity");

  const zoomCtx = classifyTabAudioContext({ hostname: "app.zoom.us", pathname: "/wc/join/123" });
  assert.equal(zoomCtx.kind, "web_call");
  assert.equal(zoomCtx.recommendedPresetId, "call_voice_clarity");

  const teamsCtx = classifyTabAudioContext({ hostname: "teams.microsoft.com", pathname: "/v2/" });
  assert.equal(teamsCtx.kind, "web_call");
  assert.equal(teamsCtx.recommendedPresetId, "call_voice_clarity");

  const webrtcCtx = classifyTabAudioContext({ hostname: "customcall.app", hasActiveWebRtcCall: true });
  assert.equal(webrtcCtx.kind, "web_call");

  const ytPodcastCtx = classifyTabAudioContext({
    hostname: "www.youtube.com",
    title: "Tech Founder Podcast Interview Ep. 42"
  });
  assert.equal(ytPodcastCtx.kind, "speech_podcast");
  assert.equal(ytPodcastCtx.recommendedPresetId, "podcast_clear_speech");

  const hotstarCtx = classifyTabAudioContext({ hostname: "www.hotstar.com", pathname: "/in/movies" });
  assert.equal(hotstarCtx.kind, "streaming_cinema");
  assert.equal(hotstarCtx.recommendedPresetId, "dolby_cinema_pro");

  // Smart Auto Mode only switches to call clarity after the call context is stable.
  const tracker = new SmartAutoPresetTracker();
  assert.equal(tracker.evaluate(null, "punchy_club_edm", { tabContext: meetCtx, nowMs: 0 }), null);
  const switched = tracker.evaluate(null, "punchy_club_edm", { tabContext: meetCtx, nowMs: 3000 });
  assert.equal(switched, "call_voice_clarity");
});

test("Mid-Side Karaoke Vocal Remover cancels center vocals (L=R) while preserving stereo sides & mono bass restore", () => {
  const bypassMs = computeMidSideKaraokeMatrix({ karaokeEnabled: false, virtualizerPercent: 0 });
  assert.ok(Math.abs(bypassMs.lToL - 1.0) < 1e-6);
  assert.ok(Math.abs(bypassMs.rToL - 0.0) < 1e-6);
  assert.equal(bypassMs.karaokeBassRestoreGain, 0);

  const fullKaraoke = computeMidSideKaraokeMatrix({
    karaokeEnabled: true,
    karaokeVocalCutPercent: 100,
    virtualizerPercent: 0
  });
  // For a dead-center lead vocal (L = 1.0, R = 1.0), OutL = lToL*1 + rToL*1 must cancel to 0.0!
  const centerOutL = fullKaraoke.lToL * 1.0 + fullKaraoke.rToL * 1.0;
  const centerOutR = fullKaraoke.lToR * 1.0 + fullKaraoke.rToR * 1.0;
  assert.ok(Math.abs(centerOutL) < 1e-6, `Expected center vocal cancellation ~0, got ${centerOutL}`);
  assert.ok(Math.abs(centerOutR) < 1e-6);

  // For hard-panned stereo instruments (L = 1.0, R = -1.0), Side signal survives intact
  const sideOutL = fullKaraoke.lToL * 1.0 + fullKaraoke.rToL * -1.0;
  assert.ok(Math.abs(sideOutL - 1.0) < 1e-6);
  assert.ok(fullKaraoke.karaokeBassRestoreGain > 0.45);
});

test("Volume Booster requires warning consent and locks Safe Limiter (-0.1 dBFS) active above 100%", () => {
  const unaccepted = sanitizeConfig({
    volumeBoostWarningAccepted: false,
    volumeBoostPercent: 165,
    limiterEnabled: false
  });
  assert.equal(unaccepted.volumeBoostPercent, 100);

  const accepted = sanitizeConfig({
    volumeBoostWarningAccepted: true,
    volumeBoostPercent: 165,
    limiterEnabled: false
  });
  assert.equal(accepted.volumeBoostPercent, 165);
  assert.equal(accepted.limiterEnabled, true, "Safe Limiter must lock ON when Volume Booster > 100%");
});

test("Sleep Timer 15s smooth cosine fade-out & 3-day / 5-session rating prompt logic", () => {
  const now = 1_700_000_000_000;
  const full = computeSleepTimerFadeGain(now + 60_000, now, 15_000);
  assert.equal(full.active, true);
  assert.equal(full.isFading, false);
  assert.equal(full.gain, 1.0);

  const halfFade = computeSleepTimerFadeGain(now + 7_500, now, 15_000);
  assert.equal(halfFade.isFading, true);
  assert.ok(halfFade.gain > 0.45 && halfFade.gain < 0.55);

  const expired = computeSleepTimerFadeGain(now - 100, now, 15_000);
  assert.equal(expired.expired, true);
  assert.equal(expired.gain, 0.0);

  // Rating prompt: hidden early, shown at 5 sessions or after 3 days, hidden after dismiss
  assert.equal(shouldShowRatingPrompt({ sessionCount: 2, firstLaunchEpochMs: now - 1000 }, now), false);
  assert.equal(shouldShowRatingPrompt({ sessionCount: 5, firstLaunchEpochMs: now - 1000 }, now), true);
  assert.equal(shouldShowRatingPrompt({ sessionCount: 2, firstLaunchEpochMs: now - 4 * 86400 * 1000 }, now), true);
  assert.equal(shouldShowRatingPrompt({ sessionCount: 8, ratingPromptDismissed: true }, now), false);
});

test("Community Presets, .eqpro Export/Import, Share Links & Full JSON Backup/Restore round-trip", () => {
  assert.equal(COMMUNITY_PRESETS.length, 10);

  const bollywood = BUILT_IN_PRESETS.find((p) => p.id === "bollywood_hindi_vocals");
  const eqproJson = encodePresetToEqProJson(bollywood);
  const parsedFile = parseIncomingPresetOrBackup(eqproJson, "Bollywood.eqpro");
  assert.equal(parsedFile.kind, "preset");
  assert.equal(parsedFile.preset.bands.length, 10);
  assert.equal(parsedFile.preset.bands[6].gainDb, bollywood.bands[6].gainDb);

  const shareLink = encodePresetToShareLink(bollywood);
  assert.ok(shareLink.startsWith("eqpro://preset?data="));
  const parsedLink = parseIncomingPresetOrBackup(shareLink);
  assert.equal(parsedLink.kind, "preset");
  assert.equal(parsedLink.preset.bassBoostPercent, bollywood.bassBoostPercent);

  const cfg = defaultConfig();
  cfg.language = "hi";
  cfg.siteProfileMemory["youtube.com"] = { activePresetId: "podcast_clear_speech" };
  cfg.customPresets.push(parsedFile.preset);

  const backupJson = JSON.stringify(createBackupPayload(cfg));
  const restored = mergeBackupPayload(defaultConfig(), backupJson);
  assert.equal(restored.language, "hi");
  assert.equal(restored.customPresets.length, 1);
  assert.equal(restored.siteProfileMemory["youtube.com"].activePresetId, "podcast_clear_speech");
});

test("Complete Hindi & English localization parity across all UI strings", () => {
  assert.equal(hasCompleteTranslationParity(), true);
  assert.ok(Object.keys(EN_STRINGS).length >= 95);
  assert.equal(Object.keys(EN_STRINGS).length, Object.keys(HI_STRINGS).length);
  assert.equal(translate("version_label", "en"), `v${EXPECTED_VERSION}`);
  assert.equal(translate("version_label", "hi"), `v${EXPECTED_VERSION}`);
  assert.ok(translate("genre_bollywood", "hi").includes("बॉलीवुड"));
});

test("RBJ Biquad response, AutoEQ parser, Pre-EQ 5-band feature extractor & 8 themes", () => {
  assert.equal(BACKGROUND_THEMES.length, 8);
  const amoled = resolveThemePalette({ backgroundTheme: "AMOLED_PITCH_BLACK" });
  assert.equal(amoled.bgTop, "#000000");

  for (const preset of BUILT_IN_PRESETS) {
    const preDb = effectivePreampDb(preset.preampDb, true, preset.bands, preset.bassBoostPercent);
    assert.ok(preDb >= -6.5 && preDb <= 4.5, `Preset ${preset.id} unity-gain preamp out of range: ${preDb} dB`);
  }

  const graphicRaw = "GraphicEQ: 31 4.5; 62 3.2; 125 -1.4; 250 -2.0; 500 0.0; 1000 1.2; 2000 2.8; 4000 3.0; 8000 1.0; 16000 2.0";
  const parsedGraphic = parseAutoEqText(graphicRaw, "HD650_AutoEQ.txt");
  assert.equal(parsedGraphic.bands.length, 10);
  assert.ok(exportGraphicEqText(parsedGraphic).startsWith("GraphicEQ: 31 "));

  const subPcm = new Float32Array(1024);
  for (let i = 0; i < 1024; i++) subPcm[i] = 0.25 * Math.sin((2 * Math.PI * 55 * i) / 48000);
  const subFeat = extractPreEqFeaturesFromPcm(subPcm, 48000);
  assert.equal(subFeat.isActive, true);
  assert.ok(subFeat.sub > 0.75);
  assert.equal(
    classifyAudioRatiosToPresetId({ sub: 0.46, midBass: 0.24, vocal: 0.12, presence: 0.10, air: 0.08, rms: 0.55, crest: 0.55 }),
    "sub_bass_cannon_808"
  );
});

test(`Safari Extension Manifest V3 and bundles are valid for v${EXPECTED_VERSION}`, () => {
  const extDir = path.join(repoRoot, "safari/extension");
  const manifest = JSON.parse(fs.readFileSync(path.join(extDir, "manifest.json"), "utf8"));
  assert.equal(manifest.manifest_version, 3);
  assert.equal(manifest.version, EXPECTED_VERSION);
  assert.ok(manifest.browser_specific_settings?.safari?.strict_min_version);

  const jsFiles = ["background.js", "content_dsp.js", "popup.js", "dsp_core.mjs"];
  for (const relFile of [...jsFiles, "popup.html", "popup.css"]) {
    const full = path.join(extDir, relFile);
    assert.ok(fs.existsSync(full), `Missing Safari extension file: ${relFile}`);
  }
  for (const jf of jsFiles) {
    const full = path.join(extDir, jf);
    execFileSync(process.execPath, ["--check", full], { stdio: "pipe" });
    const src = fs.readFileSync(full, "utf8");
    assert.ok(!src.includes("sourceMappingURL"), `Unexpected sourceMappingURL in ${jf}`);
  }
  const mapEntries = fs.readdirSync(extDir).filter((n) => n.endsWith(".map"));
  assert.equal(mapEntries.length, 0);

  const zipPath = path.join(repoRoot, `releases/Equiliser-Pro-v${EXPECTED_VERSION}-Safari-Extension.zip`);
  if (fs.existsSync(zipPath)) {
    assert.ok(fs.statSync(zipPath).size > 50_000, `Safari v${EXPECTED_VERSION} archive unexpectedly small`);
  }
});
