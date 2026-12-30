import { AUTOEQ_CATALOG_500 } from "./autoeq_catalog_500.mjs";
import {
  CALIBRATION_ISO_FREQUENCIES_HZ,
  AUDIOGRAM_TEST_FREQUENCIES_HZ,
  TARGET_CURVE_ANCHORS,
  computeTargetCurveMorph,
  evaluateTargetCurveMorphAtHz,
  ReferenceTrackMatchEqEngine,
  interpolate6BandAudiogramTo10Iso,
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
  resolveHardwareSampleRateLock
} from "./calibration_suite.mjs";
export const APP_BUILD_VERSION = 302;

export const APP_VERSION_STRING = "1.1.3";
export const APP_VERSION_LABEL = "v1.1.3";

export const STORAGE_KEY = "equiliser_config_v3";
export const LEGACY_STORAGE_KEYS = ["equiliser_config_v2_2", "equiliser_config_v2"];

// Three time constants settle to roughly 95% of the target over 450ms.
export const RAMP_DURATION_MS = 450;
export const RAMP_TIME_CONSTANT_SEC = 0.15;
export const SMART_AUTO_DEBOUNCE_MS = 3000;
export const SLEEP_FADEOUT_DURATION_MS = 15 * 1000;

export const RATING_MIN_SESSIONS = 5;
export const RATING_MIN_DAYS_MS = 3 * 24 * 60 * 60 * 1000;

export const ISO_FREQUENCIES = [31, 62, 125, 250, 500, 1000, 2000, 4000, 8000, 16000];
export const ISO_SHORT_LABELS = ["31", "62", "125", "250", "500", "1k", "2k", "4k", "8k", "16k"];
export const ISO_FULL_LABELS = [
  "31 Hz", "62 Hz", "125 Hz", "250 Hz", "500 Hz",
  "1 kHz", "2 kHz", "4 kHz", "8 kHz", "16 kHz"
];

export const DEFAULT_Q = 1.41;

export function makeBands(gains, qs = []) {
  return ISO_FREQUENCIES.map((frequencyHz, index) => ({
    index,
    frequencyHz,
    gainDb: Math.round(Math.max(-12, Math.min(12, gains[index] ?? 0)) * 10) / 10,
    qFactor: Math.round(Math.max(0.5, Math.min(4.0, qs[index] ?? DEFAULT_Q)) * 100) / 100,
    enabled: true
  }));
}

export const LEGACY_PRESET_ALIASES = {
  harman_target: "harman_over_ear_2018",
  autoeq_tws: "harman_ie_tws",
  clean_sub_bass: "sub_bass_cannon_808",
  crystal_vocals: "podcast_clear_speech",
  acoustic_soundstage: "acoustic_ghazal_unplugged",
  cinema_gaming: "dolby_cinema_pro",
  night_loudness: "lofi_chill_fletcher",
  bollywood: "bollywood_hindi_vocals",
  rock: "rock_metal_clarity",
  pop: "pop_modern_radio",
  classical: "classical_orchestral_hall",
  hip_hop: "hip_hop_808_boom",
  hiphop: "hip_hop_808_boom",
  edm: "punchy_club_edm",
  gaming: "competitive_gaming_fps",
  podcast: "podcast_clear_speech",
  call_clarity: "call_voice_clarity",
  speaker: "speaker_unified",
  speaker_default: "speaker_unified",
  home_theater_soundbar: "speaker_home_theater",
  party_speaker_large_dj: "speaker_party",
  speaker_party_large_dj: "speaker_party",
  small_speaker_clarity: "speaker_small_clarity"
};

export const SIGNATURE_GENRE_SHORTCUTS = [
  { id: "bollywood_hindi_vocals", labelKey: "genre_bollywood", fallback: "Bollywood" },
  { id: "rock_metal_clarity", labelKey: "genre_rock", fallback: "Rock" },
  { id: "pop_modern_radio", labelKey: "genre_pop", fallback: "Pop" },
  { id: "classical_orchestral_hall", labelKey: "genre_classical", fallback: "Classical" },
  { id: "hip_hop_808_boom", labelKey: "genre_hiphop", fallback: "Hip-Hop" },
  { id: "punchy_club_edm", labelKey: "genre_edm", fallback: "EDM" },
  { id: "competitive_gaming_fps", labelKey: "genre_gaming", fallback: "Gaming" },
  { id: "podcast_clear_speech", labelKey: "genre_podcast", fallback: "Podcast" }
];

export const BUILT_IN_PRESETS = [
  {
    id: "m4_air_speakers_master",
    name: "MacBook Air M4 (4-Speaker Studio)",
    subtitle: "Calibrated for M4 Air 4-speaker array: controlled 62 Hz warmth, -1.8 dB @ 250 Hz desk-reflection cut & holographic vocal clarity",
    category: "Apple Silicon",
    isBuiltIn: true,
    bands: makeBands(
      [1.4, 3.8, 1.2, -1.8, -0.8, 0.8, 2.4, 2.6, 1.8, 2.6],
      [1.10, 1.05, 1.35, 1.75, 1.50, 1.30, 1.20, 1.28, 1.45, 0.92]
    ),
    preampDb: 0.0,
    autoPreamp: true,
    bassBoostPercent: 10,
    virtualizerPercent: 22,
    limiterEnabled: true,
    stageMode: "DUAL_PRE_POST"
  },
  {
    id: "harman_over_ear_2018",
    name: "Harman Over-Ear 2018 Reference",
    subtitle: "Gold-standard audiophile target for M-Series 3.5mm high-impedance jack: clean sub-bass shelf, zero 250 Hz mud & silky highs",
    category: "Audiophile",
    isBuiltIn: true,
    bands: makeBands(
      [4.2, 3.6, 0.8, -1.0, 0.0, 0.7, 2.6, 2.8, 1.2, 2.0],
      [0.85, 1.05, 1.40, 1.65, 1.41, 1.35, 1.18, 1.28, 1.55, 0.90]
    ),
    preampDb: 0.0,
    autoPreamp: true,
    bassBoostPercent: 12,
    virtualizerPercent: 0,
    limiterEnabled: true,
    stageMode: "DUAL_PRE_POST"
  },
  {
    id: "harman_ie_tws",
    name: "Harman IE (In-Ear / TWS Master)",
    subtitle: "Fixes bloated wireless mid-bass (-2.8 dB @ 125–250 Hz), fills hollow mids & tames 8 kHz sibilance",
    category: "Audiophile",
    isBuiltIn: true,
    bands: makeBands(
      [2.8, 1.0, -2.6, -2.8, 0.4, 1.8, 3.2, 2.9, -1.8, 1.6],
      [0.95, 1.25, 1.30, 1.40, 1.41, 1.30, 1.20, 1.35, 2.30, 1.05]
    ),
    preampDb: 0.0,
    autoPreamp: true,
    bassBoostPercent: 6,
    virtualizerPercent: 14,
    limiterEnabled: true,
    stageMode: "POST_EQ_ONLY"
  },
  {
    id: "crinacle_ief_sub",
    name: "Crinacle IEF Neutral + Sub-Bass Boost",
    subtitle: "Dead-flat studio midrange with tactile sub-bass kick below 80 Hz and linear upper-harmonic extension",
    category: "Audiophile",
    isBuiltIn: true,
    bands: makeBands(
      [5.0, 3.8, 0.4, -0.4, 0.0, 0.2, 1.6, 1.8, 0.4, 1.2],
      [0.82, 1.05, 1.60, 1.75, 1.41, 1.41, 1.30, 1.40, 1.65, 1.00]
    ),
    preampDb: 0.0,
    autoPreamp: true,
    bassBoostPercent: 20,
    virtualizerPercent: 0,
    limiterEnabled: true,
    stageMode: "DUAL_PRE_POST"
  },
  {
    id: "sony_xm5_warm",
    name: "Sony WH-1000XM5 Warm Signature",
    subtitle: "Lush analog low-end warmth, full-bodied vocals & smooth fatigue-free treble roll-off",
    category: "Signature",
    isBuiltIn: true,
    bands: makeBands(
      [4.0, 4.4, 2.6, 1.0, -0.4, 0.6, 1.8, 1.2, -0.8, 0.6],
      [0.90, 1.00, 1.20, 1.35, 1.41, 1.35, 1.25, 1.40, 1.60, 1.00]
    ),
    preampDb: 0.0,
    autoPreamp: true,
    bassBoostPercent: 18,
    virtualizerPercent: 18,
    limiterEnabled: true,
    stageMode: "DUAL_PRE_POST"
  },
  {
    id: "airpods_pro_2_adaptive",
    name: "Apple AirPods Pro 2 Adaptive Curve",
    subtitle: "Balanced vocal-forward clarity, tight controlled punch & effortless top-octave air on macOS Safari",
    category: "Signature",
    isBuiltIn: true,
    bands: makeBands(
      [3.0, 2.4, 0.2, -1.2, 0.5, 1.6, 2.8, 2.4, 1.0, 2.2],
      [0.95, 1.15, 1.45, 1.60, 1.35, 1.25, 1.20, 1.35, 1.50, 0.95]
    ),
    preampDb: 0.0,
    autoPreamp: true,
    bassBoostPercent: 8,
    virtualizerPercent: 15,
    limiterEnabled: true,
    stageMode: "POST_EQ_ONLY"
  },
  {
    id: "sennheiser_hd600_800s",
    name: "Sennheiser HD600 / HD800S Soundstage",
    subtitle: "Reference open-back timbre, lifelike midrange intimacy & hyper-detailed holographic staging",
    category: "Audiophile",
    isBuiltIn: true,
    bands: makeBands(
      [2.4, 1.8, 0.4, 0.0, 0.8, 1.4, 2.2, 2.6, 3.0, 3.4],
      [0.90, 1.15, 1.41, 1.41, 1.25, 1.20, 1.25, 1.30, 1.20, 0.88]
    ),
    preampDb: 0.0,
    autoPreamp: true,
    bassBoostPercent: 5,
    virtualizerPercent: 38,
    limiterEnabled: true,
    stageMode: "POST_EQ_ONLY"
  },
  {
    id: "dolby_cinema_pro",
    name: "Dolby Atmos Cinema Pro (Spatial)",
    subtitle: "Expansive M/S surround stage, crisp 1–4 kHz movie dialogue & theatrical LFE sub-bass rumble",
    category: "Cinema & Spatial",
    isBuiltIn: true,
    bands: makeBands(
      [5.4, 4.0, -1.6, -1.8, 0.6, 2.4, 3.5, 3.8, 2.8, 2.4],
      [0.88, 1.08, 1.55, 1.65, 1.40, 1.25, 1.20, 1.22, 1.35, 1.00]
    ),
    preampDb: 0.0,
    autoPreamp: true,
    bassBoostPercent: 25,
    virtualizerPercent: 52,
    limiterEnabled: true,
    stageMode: "DUAL_PRE_POST"
  },
  {
    id: "sub_bass_cannon_808",
    name: "Pure Sub-Bass Cannon (Clean 808s)",
    subtitle: "Massive +7.5 dB @ 31 Hz & +5.5 dB @ 62 Hz with tight -2.5 dB @ 250 Hz anti-mud vocal cut",
    category: "Bass & Club",
    isBuiltIn: true,
    bands: makeBands(
      [7.5, 5.5, 1.0, -2.5, -0.8, 0.5, 1.6, 2.0, 1.6, 1.4],
      [0.82, 1.02, 1.45, 1.85, 1.50, 1.41, 1.35, 1.35, 1.40, 1.05]
    ),
    preampDb: 0.0,
    autoPreamp: true,
    bassBoostPercent: 35,
    virtualizerPercent: 10,
    limiterEnabled: true,
    stageMode: "DUAL_PRE_POST"
  },
  {
    id: "bollywood_hindi_vocals",
    name: "Bollywood (Hindi Vocals & Tabla Master)",
    subtitle: "Silky lead vocals forward (1.5–3.5 kHz), punchy tabla/dholak transients & lush harmonium/strings",
    category: "Genre & Vocal",
    isBuiltIn: true,
    bands: makeBands(
      [3.2, 3.8, 1.4, -1.4, 0.8, 2.4, 3.6, 3.2, 1.8, 2.6],
      [0.95, 1.15, 1.35, 1.70, 1.35, 1.20, 1.15, 1.25, 1.45, 0.95]
    ),
    preampDb: 0.0,
    autoPreamp: true,
    bassBoostPercent: 14,
    virtualizerPercent: 22,
    limiterEnabled: true,
    stageMode: "DUAL_PRE_POST"
  },
  {
    id: "rock_metal_clarity",
    name: "Rock (Guitar Crunch & Tight Kick)",
    subtitle: "Tightens fast double-kick drums, adds 1–4 kHz electric guitar crunch & controls cymbal glare",
    category: "Genre & Vocal",
    isBuiltIn: true,
    bands: makeBands(
      [3.8, 4.2, 0.8, -2.2, -0.6, 2.0, 3.4, 3.2, 1.0, 2.4],
      [0.92, 1.15, 1.45, 1.85, 1.50, 1.30, 1.22, 1.30, 1.90, 0.95]
    ),
    preampDb: 0.0,
    autoPreamp: true,
    bassBoostPercent: 14,
    virtualizerPercent: 18,
    limiterEnabled: true,
    stageMode: "DUAL_PRE_POST"
  },
  {
    id: "pop_modern_radio",
    name: "Pop (Modern Punch & Vocal Air)",
    subtitle: "Tight 62 Hz rhythm groove, clean lower-mids, vibrant 2–4 kHz hook presence & sparkling 16 kHz studio sheen",
    category: "Genre & Vocal",
    isBuiltIn: true,
    bands: makeBands(
      [2.8, 3.6, 1.0, -1.6, 0.4, 1.8, 2.8, 3.0, 2.0, 3.2],
      [0.95, 1.12, 1.40, 1.65, 1.40, 1.25, 1.20, 1.25, 1.45, 0.90]
    ),
    preampDb: 0.0,
    autoPreamp: true,
    bassBoostPercent: 16,
    virtualizerPercent: 24,
    limiterEnabled: true,
    stageMode: "DUAL_PRE_POST"
  },
  {
    id: "classical_orchestral_hall",
    name: "Classical (Concert Hall & Strings)",
    subtitle: "Natural cello/contrabass body, uncolored acoustic timbre & airy 8–16 kHz symphonic hall decay",
    category: "Genre & Vocal",
    isBuiltIn: true,
    bands: makeBands(
      [2.0, 2.4, 1.0, 0.0, 0.4, 0.8, 1.6, 2.0, 2.6, 3.4],
      [0.90, 1.10, 1.35, 1.41, 1.30, 1.25, 1.25, 1.25, 1.15, 0.85]
    ),
    preampDb: 0.0,
    autoPreamp: true,
    bassBoostPercent: 4,
    virtualizerPercent: 46,
    limiterEnabled: true,
    stageMode: "POST_EQ_ONLY"
  },
  {
    id: "hip_hop_808_boom",
    name: "Hip-Hop (Deep 808 & Crisp Flow)",
    subtitle: "Authoritative 31–62 Hz 808 sub-bass slam, -2.4 dB @ 250 Hz anti-mud cut & razor-sharp vocal flow",
    category: "Genre & Vocal",
    isBuiltIn: true,
    bands: makeBands(
      [6.4, 5.2, 1.2, -2.4, -0.6, 1.2, 2.4, 2.8, 2.2, 2.4],
      [0.84, 1.05, 1.40, 1.80, 1.45, 1.30, 1.25, 1.30, 1.40, 0.95]
    ),
    preampDb: 0.0,
    autoPreamp: true,
    bassBoostPercent: 36,
    virtualizerPercent: 20,
    limiterEnabled: true,
    stageMode: "DUAL_PRE_POST"
  },
  {
    id: "punchy_club_edm",
    name: "EDM (Punchy Club & Festival Drop)",
    subtitle: "Visceral 62 Hz chest slam, clean vocal drop, sparkling 8–16 kHz hi-hats & wide festival stereo",
    category: "Bass & Club",
    isBuiltIn: true,
    bands: makeBands(
      [5.8, 6.2, 2.2, -1.8, -1.0, 0.8, 2.2, 3.0, 3.8, 3.6],
      [0.90, 1.12, 1.35, 1.75, 1.45, 1.40, 1.30, 1.25, 1.20, 0.92]
    ),
    preampDb: 0.0,
    autoPreamp: true,
    bassBoostPercent: 26,
    virtualizerPercent: 32,
    limiterEnabled: true,
    stageMode: "DUAL_PRE_POST"
  },
  {
    id: "competitive_gaming_fps",
    name: "Gaming (Footsteps & Directional Cues)",
    subtitle: "Tames booming 62–125 Hz explosions & sharpens 2–8 kHz footsteps, reloads & spatial cues",
    category: "Cinema & Spatial",
    isBuiltIn: true,
    bands: makeBands(
      [-2.5, -3.5, -3.0, -1.2, 0.8, 2.2, 4.2, 4.6, 3.8, 1.8],
      [1.00, 1.20, 1.35, 1.50, 1.40, 1.30, 1.18, 1.20, 1.30, 1.15]
    ),
    preampDb: 0.0,
    autoPreamp: true,
    bassBoostPercent: 0,
    virtualizerPercent: 48,
    limiterEnabled: true,
    stageMode: "POST_EQ_ONLY"
  },
  {
    id: "podcast_clear_speech",
    name: "Podcast (Clear Speech & Vocals)",
    subtitle: "Cuts 31–125 Hz AC/traffic rumble and elevates 2–4 kHz consonant intelligibility",
    category: "Genre & Vocal",
    isBuiltIn: true,
    bands: makeBands(
      [-6.5, -4.5, -2.2, -0.8, 1.4, 3.4, 4.2, 3.8, 0.8, -0.6],
      [0.85, 1.05, 1.35, 1.55, 1.35, 1.20, 1.15, 1.25, 1.80, 1.20]
    ),
    preampDb: 0.5,
    autoPreamp: true,
    bassBoostPercent: 0,
    virtualizerPercent: 0,
    limiterEnabled: true,
    stageMode: "POST_EQ_ONLY"
  },
  {
    id: "acoustic_ghazal_unplugged",
    name: "Acoustic, Ghazal & Unplugged",
    subtitle: "Intimate wood/tabla resonance, airy 8–16 kHz string shimmer & zero artificial bass bloat",
    category: "Genre & Vocal",
    isBuiltIn: true,
    bands: makeBands(
      [1.2, 2.0, 1.4, 0.4, 0.8, 1.6, 2.4, 2.6, 3.6, 3.8],
      [1.00, 1.15, 1.30, 1.41, 1.35, 1.25, 1.25, 1.25, 1.12, 0.88]
    ),
    preampDb: 0.0,
    autoPreamp: true,
    bassBoostPercent: 4,
    virtualizerPercent: 30,
    limiterEnabled: true,
    stageMode: "POST_EQ_ONLY"
  },
  {
    id: "lofi_chill_fletcher",
    name: "Lo-Fi Chill & Late Night (Fletcher-Munson)",
    subtitle: "Cozy equal-loudness low-volume warmth with plush sub-bass & soft rolled-off upper treble",
    category: "Cinema & Spatial",
    isBuiltIn: true,
    bands: makeBands(
      [4.8, 3.8, 2.0, 0.4, -0.8, -1.4, -1.0, -0.4, 1.4, 1.8],
      [0.88, 1.05, 1.25, 1.40, 1.40, 1.30, 1.35, 1.45, 1.30, 1.00]
    ),
    preampDb: -1.0,
    autoPreamp: true,
    bassBoostPercent: 16,
    virtualizerPercent: 16,
    limiterEnabled: true,
    stageMode: "DUAL_PRE_POST"
  },
  {
    id: "studio_flat",
    name: "Studio Flat Reference (0.0 dB)",
    subtitle: "Pure uncolored 0.0 dB bit-accurate reference path with active -0.1 dBFS anti-clipping limiter",
    category: "Audiophile",
    isBuiltIn: true,
    bands: makeBands([0, 0, 0, 0, 0, 0, 0, 0, 0, 0]),
    preampDb: 0.0,
    autoPreamp: true,
    bassBoostPercent: 0,
    virtualizerPercent: 0,
    limiterEnabled: true,
    stageMode: "POST_EQ_ONLY"
  },
  {
    id: "call_voice_clarity",
    name: "Auto Call Clarity & Voice Boost",
    subtitle: "Low-latency browser call tuning (Meet, Zoom, Teams): 100 Hz high-pass rumble cut & 1–4 kHz HD speech articulation",
    category: "Voice & Calls",
    isBuiltIn: true,
    bands: makeBands(
      [-8.5, -6.5, -3.5, -1.2, 1.0, 3.2, 4.6, 4.2, 1.0, -2.0],
      [0.85, 1.05, 1.35, 1.55, 1.35, 1.18, 1.15, 1.25, 1.65, 1.10]
    ),
    preampDb: 0.5,
    autoPreamp: true,
    autoPreampTrimDb: 0,
    highPassHz: 100,
    bassBoostPercent: 0,
    virtualizerPercent: 0,
    volumeBoostPercent: 106,
    mbcEnabled: true,
    subBassPunchPercent: 0,
    fidelityEnhancerPercent: 10,
    limiterEnabled: true,
    stageMode: "PRE_EQ_ONLY"
  },
  {
    id: "speaker_unified",
    name: "Speaker",
    subtitle: "Full-chain unified Speaker profile: 45 Hz rumble guard, balanced Bass Boost, Makeup Gain, Spatial Width & Studio MBC",
    category: "Speaker",
    isBuiltIn: true,
    bands: makeBands([2.5, 4.0, 2.0, -1.0, -0.5, 0.5, 2.5, 3.0, 2.0, 1.8]),
    preampDb: 0.0,
    autoPreamp: true,
    autoPreampTrimDb: 0,
    highPassHz: 45,
    bassBoostPercent: 28,
    virtualizerPercent: 35,
    volumeBoostPercent: 126,
    mbcEnabled: true,
    subBassPunchPercent: 20,
    fidelityEnhancerPercent: 15,
    limiterEnabled: true,
    stageMode: "DUAL_PRE_POST"
  },
  {
    id: "speaker_home_theater",
    name: "Home Theater",
    subtitle: "Full-chain soundbar & theater punch: 30 Hz rumble protection, rich Bass Boost, Makeup Gain, wide Spatial & Studio MBC",
    category: "Speaker",
    isBuiltIn: true,
    bands: makeBands([4.5, 5.5, 0.0, -2.0, -1.5, 0.0, 3.5, 4.0, 3.0, 2.5]),
    preampDb: 0.0,
    autoPreamp: true,
    autoPreampTrimDb: 0,
    highPassHz: 30,
    bassBoostPercent: 35,
    virtualizerPercent: 55,
    volumeBoostPercent: 126,
    mbcEnabled: true,
    subBassPunchPercent: 25,
    fidelityEnhancerPercent: 18,
    limiterEnabled: true,
    stageMode: "DUAL_PRE_POST"
  },
  {
    id: "speaker_party",
    name: "Party Speaker",
    subtitle: "Full-chain high-impact DJ curve: 35 Hz excursion guard, heavy Bass Boost, +2.5 dB Makeup Gain, Spatial & Studio MBC",
    category: "Speaker",
    isBuiltIn: true,
    bands: makeBands([0.0, 6.5, 6.0, 0.0, -3.0, 0.0, 0.0, 4.0, 5.5, 4.5]),
    preampDb: 0.0,
    autoPreamp: true,
    autoPreampTrimDb: 0,
    highPassHz: 35,
    bassBoostPercent: 45,
    virtualizerPercent: 25,
    volumeBoostPercent: 133,
    mbcEnabled: true,
    subBassPunchPercent: 30,
    fidelityEnhancerPercent: 20,
    limiterEnabled: true,
    stageMode: "DUAL_PRE_POST"
  },
  {
    id: "speaker_small_clarity",
    name: "Small Speaker Clarity",
    subtitle: "Full-chain compact speaker lift: 70 Hz sub-cut, crisp Bass warmth, +2.5 dB Makeup Gain, Spatial & Studio MBC",
    category: "Speaker",
    isBuiltIn: true,
    bands: makeBands([-10.0, -8.0, 3.0, 0.0, 0.5, 1.0, 4.0, 3.5, 1.5, 1.0]),
    preampDb: 0.0,
    autoPreamp: true,
    autoPreampTrimDb: 0,
    highPassHz: 70,
    bassBoostPercent: 15,
    virtualizerPercent: 22,
    volumeBoostPercent: 133,
    mbcEnabled: true,
    subBassPunchPercent: 10,
    fidelityEnhancerPercent: 22,
    limiterEnabled: true,
    stageMode: "DUAL_PRE_POST"
  },
  {
    id: "gaming_immersive_rpg",
    name: "Immersive RPG & Open-World",
    subtitle: "Cinematic orchestra depth, rumbling sub-bass atmosphere & wide environmental soundstage",
    category: "Cinema & Spatial",
    isBuiltIn: true,
    bands: makeBands(
      [4.2, 3.6, 1.2, -1.0, 0.4, 1.4, 2.4, 2.8, 2.6, 3.0],
      [0.90, 1.08, 1.35, 1.55, 1.40, 1.25, 1.25, 1.25, 1.30, 0.95]
    ),
    preampDb: 0.0,
    autoPreamp: true,
    autoPreampTrimDb: 0,
    highPassHz: 20,
    bassBoostPercent: 22,
    virtualizerPercent: 54,
    volumeBoostPercent: 100,
    mbcEnabled: true,
    subBassPunchPercent: 15,
    fidelityEnhancerPercent: 12,
    limiterEnabled: true,
    stageMode: "DUAL_PRE_POST"
  },
  {
    id: "gaming_esports_battle_royale",
    name: "Gaming (Battle Royale Pro)",
    subtitle: "Hyper-focused 1.5–4 kHz footsteps & gunshot azimuth for BGMI/CODM with tamed grenade boom",
    category: "Cinema & Spatial",
    isBuiltIn: true,
    bands: makeBands(
      [-4.0, -4.5, -2.8, -1.0, 1.2, 3.4, 4.8, 4.5, 3.6, 2.0],
      [0.95, 1.25, 1.40, 1.50, 1.35, 1.20, 1.15, 1.20, 1.28, 1.10]
    ),
    preampDb: 0.5,
    autoPreamp: true,
    autoPreampTrimDb: 0,
    highPassHz: 25,
    bassBoostPercent: 0,
    virtualizerPercent: 72,
    volumeBoostPercent: 100,
    mbcEnabled: true,
    subBassPunchPercent: 0,
    fidelityEnhancerPercent: 52,
    limiterEnabled: true,
    stageMode: "POST_EQ_ONLY"
  },
  {
    id: "audiobook_warm_voice",
    name: "Audiobook Warm Voice",
    subtitle: "Fatigue-free narration warmth with gentle rumble cut, intimate chest tone & smooth sibilance control",
    category: "Voice & Calls",
    isBuiltIn: true,
    bands: makeBands(
      [-5.5, -3.5, 0.6, 1.4, 1.8, 2.6, 3.0, 1.6, -1.8, -2.5],
      [0.88, 1.08, 1.35, 1.40, 1.30, 1.22, 1.20, 1.35, 1.85, 1.10]
    ),
    preampDb: 0.0,
    autoPreamp: true,
    autoPreampTrimDb: 0,
    highPassHz: 60,
    bassBoostPercent: 0,
    virtualizerPercent: 0,
    volumeBoostPercent: 100,
    mbcEnabled: true,
    subBassPunchPercent: 0,
    fidelityEnhancerPercent: 0,
    limiterEnabled: true,
    stageMode: "POST_EQ_ONLY"
  }
];

export const COMMUNITY_PRESETS = [
  {
    id: "comm_bollywood_concert",
    name: "Bollywood Dolby Concert",
    author: "@AaravAudio",
    description: "Warm dhol sub-bass, forward Hindi playback vocals & airy string sparkle for headphones and TWS.",
    tags: ["Bollywood", "Vocals", "TWS"],
    upvotes: 1482,
    bands: [3.5, 4.2, 2.0, -0.5, 0.8, 2.2, 3.4, 2.8, 2.0, 2.5],
    preampDb: -2.0,
    bassBoostPercent: 28,
    virtualizerPercent: 35
  },
  {
    id: "comm_sub_earthquake",
    name: "808 Sub-Bass Earthquake",
    author: "@BassHeadIN",
    description: "Deep clean 31–62 Hz rumble tuned for Hip-Hop, Trap & Punjabi beats without muddying vocals.",
    tags: ["Bass", "Hip-Hop", "Punjabi"],
    upvotes: 1245,
    bands: [6.8, 5.5, 2.6, -1.2, -0.6, 0.5, 1.8, 2.4, 2.0, 1.5],
    preampDb: -3.5,
    bassBoostPercent: 62,
    virtualizerPercent: 20
  },
  {
    id: "comm_bgmi_footsteps",
    name: "Competitive FPS Footstep Radar",
    author: "@ClutchFPS",
    description: "Cuts explosion boom while spotlighting 2–8 kHz directional footsteps, reloads & spatial cues.",
    tags: ["Gaming", "FPS", "Esports"],
    upvotes: 1109,
    bands: [-3.0, -2.5, -1.5, 0.0, 1.0, 2.4, 4.8, 5.2, 3.8, 1.8],
    preampDb: -2.0,
    bassBoostPercent: 0,
    virtualizerPercent: 58
  },
  {
    id: "comm_harman_velvet",
    name: "Audiophile Harman Velvet",
    author: "@StudioMaster",
    description: "Reference-grade Harman target refinement with silky 16 kHz air and controlled low-mid punch.",
    tags: ["Audiophile", "Reference", "IEM"],
    upvotes: 984,
    bands: [2.2, 2.6, 1.2, -0.6, 0.0, 0.8, 1.6, 2.0, 1.4, 2.2],
    preampDb: -1.5,
    bassBoostPercent: 12,
    virtualizerPercent: 18
  },
  {
    id: "comm_lofi_midnight",
    name: "Midnight Lo-Fi Vinyl Study",
    author: "@RainyBeats",
    description: "Relaxed fatigue-free highs with cozy analog mid-bass warmth for coding and study sessions.",
    tags: ["Lo-Fi", "Chill", "Study"],
    upvotes: 876,
    bands: [2.5, 3.2, 2.4, 1.2, 0.4, -0.5, -1.4, -2.2, -3.0, -3.5],
    preampDb: -1.0,
    bassBoostPercent: 20,
    virtualizerPercent: 25
  },
  {
    id: "comm_cinema_imax",
    name: "IMAX Home Cinema Atmos",
    author: "@CineSound",
    description: "Deep theatre LFE sub-rumble paired with elevated center dialogue clarity for Netflix, Prime & Hotstar.",
    tags: ["Movies", "Cinema", "OTT"],
    upvotes: 795,
    bands: [5.0, 4.2, 1.8, 0.0, 1.4, 2.8, 3.2, 2.4, 2.2, 2.8],
    preampDb: -2.5,
    bassBoostPercent: 38,
    virtualizerPercent: 64
  },
  {
    id: "comm_podcast_studio",
    name: "Crystal Podcast & Lecture",
    author: "@VoiceCraft",
    description: "Eliminates room rumble and boosts speech intelligibility so voices stay crisp at low volume.",
    tags: ["Podcast", "Voice", "YouTube"],
    upvotes: 732,
    bands: [-4.5, -3.0, -1.2, 0.8, 2.2, 3.6, 4.0, 2.4, 0.5, -1.0],
    preampDb: -1.5,
    bassBoostPercent: 0,
    virtualizerPercent: 10
  },
  {
    id: "comm_synthwave_neon",
    name: "Synthwave Neon Outrun",
    author: "@RetroPulse84",
    description: "Punchy analog kick, shimmering synth leads and wide stereo stage for electronic & EDM.",
    tags: ["EDM", "Synthwave", "Wide"],
    upvotes: 688,
    bands: [4.5, 4.0, 1.5, -1.0, -0.5, 1.2, 2.8, 3.6, 4.2, 3.5],
    preampDb: -2.5,
    bassBoostPercent: 42,
    virtualizerPercent: 50
  },
  {
    id: "comm_acoustic_unplugged",
    name: "Acoustic Guitar Unplugged",
    author: "@StringsLive",
    description: "Natural wood resonance and crisp finger-pluck detail for indie, folk & unplugged sessions.",
    tags: ["Acoustic", "Indie", "Live"],
    upvotes: 614,
    bands: [0.5, 1.4, 1.8, 1.0, 0.6, 1.5, 2.6, 3.2, 2.8, 2.0],
    preampDb: -1.5,
    bassBoostPercent: 8,
    virtualizerPercent: 32
  },
  {
    id: "comm_anime_ost",
    name: "Anime OST & J-Rock Sparkle",
    author: "@KuroSound",
    description: "Energetic snare snap, soaring vocals and bright orchestral upper harmonics.",
    tags: ["Anime", "Rock", "Bright"],
    upvotes: 549,
    bands: [2.8, 3.2, 1.6, 0.2, 0.8, 2.0, 3.5, 4.0, 3.6, 3.0],
    preampDb: -2.0,
    bassBoostPercent: 22,
    virtualizerPercent: 40
  }
];

export const POPULAR_DOMAIN_TEMPLATES = [
  { domain: "youtube.com", label: "YouTube → Podcast", presetId: "podcast_clear_speech" },
  { domain: "open.spotify.com", label: "Spotify → Bass Boost", presetId: "sub_bass_cannon_808" },
  { domain: "meet.google.com", label: "Google Meet → Call Clarity", presetId: "call_voice_clarity" },
  { domain: "netflix.com", label: "Netflix → Dolby Cinema", presetId: "dolby_cinema_pro" },
  { domain: "primevideo.com", label: "Prime Video → Cinema", presetId: "dolby_cinema_pro" },
  { domain: "hotstar.com", label: "Hotstar → Cinema", presetId: "dolby_cinema_pro" },
  { domain: "music.apple.com", label: "Apple Music → Harman", presetId: "harman_over_ear_2018" }
];

export const BACKGROUND_THEMES = [
  { key: "MATTE_CARBON", title: "Matte Carbon & Vermilion", accent: "#FF3B00", accent2: "#FF3B00", bgTop: "#0F0F11", bgBottom: "#0F0F11", bgGlass: "#0F0F11", cardBg: "#17171A", border: "#26262B", textMain: "#f4f4f5", textDim: "#9b9ba3", isLight: false },
  { key: "STUDIO_OBSIDIAN", title: "Studio Obsidian (Warm Orange / Teal)", accent: "#FF7A2F", accent2: "#14B8A6", bgTop: "#090B0F", bgBottom: "#12161F", bgGlass: "#090B0F", cardBg: "#191F2C", border: "#232B3A", textMain: "#f4f6fa", textDim: "#9aa6bc", isLight: false },
  { key: "AMOLED_PITCH_BLACK", title: "Pure AMOLED Pitch Black", accent: "#00e5ff", accent2: "#00e676", bgTop: "#000000", bgBottom: "#000000", bgGlass: "rgba(0, 0, 0, 0.96)", cardBg: "#0a0e14", border: "#1f2a38", textMain: "#f2f7fa", textDim: "#8ea0b2", isLight: false },
  { key: "FROSTED_TRANSLUCENT_GLASS", title: "Frosted Translucent Glass", accent: "#38d4ff", accent2: "#5ce6b0", bgTop: "#0c1524", bgBottom: "#132238", bgGlass: "rgba(16, 26, 42, 0.78)", cardBg: "rgba(255, 255, 255, 0.06)", border: "rgba(167, 211, 255, 0.24)", textMain: "#f4f8ff", textDim: "#9fb5ce", isLight: false },
  { key: "MIDNIGHT_CYBERPUNK_NEON", title: "Midnight Cyberpunk Neon", accent: "#ff2e93", accent2: "#00f0ff", bgTop: "#0b0518", bgBottom: "#1e0836", bgGlass: "rgba(18, 9, 38, 0.88)", cardBg: "rgba(33, 19, 60, 0.72)", border: "rgba(184, 77, 255, 0.38)", textMain: "#faf2ff", textDim: "#c2a8e8", isLight: false },
  { key: "WARM_STUDIO_AMBER", title: "Warm Studio Amber / Vinyl", accent: "#ffb300", accent2: "#ff6d3f", bgTop: "#120c06", bgBottom: "#1e130a", bgGlass: "rgba(26, 17, 10, 0.90)", cardBg: "rgba(40, 28, 17, 0.76)", border: "rgba(255, 179, 0, 0.28)", textMain: "#fff5e6", textDim: "#cbb293", isLight: false },
  { key: "MINIMALIST_LIGHT_SILVER", title: "Minimalist Light / Clean Silver", accent: "#0066e5", accent2: "#009968", bgTop: "#f2f5f9", bgBottom: "#e4ebf3", bgGlass: "rgba(245, 248, 252, 0.92)", cardBg: "rgba(255, 255, 255, 0.88)", border: "rgba(175, 193, 214, 0.72)", textMain: "#111b27", textDim: "#42546a", isLight: true },
  { key: "CUSTOM_GRADIENT", title: "Custom Gradient & Solid", accent: "#00e5ff", accent2: "#00e699", bgTop: "#0a101d", bgBottom: "#1a0b2e", bgGlass: "rgba(14, 18, 30, 0.88)", cardBg: "rgba(255, 255, 255, 0.06)", border: "rgba(0, 229, 255, 0.32)", textMain: "#f4f8fc", textDim: "#9fb5ce", isLight: false }
];

function argbNumToHex(argb, fallbackHex) {
  if (typeof argb !== "number" || Number.isNaN(argb)) return fallbackHex;
  const rgb = (argb >>> 0) & 0xffffff;
  return "#" + rgb.toString(16).padStart(6, "0");
}

function hexBrightness(hex) {
  const clean = String(hex || "#000000").replace("#", "");
  if (clean.length !== 6) return 0;
  const r = parseInt(clean.slice(0, 2), 16) / 255;
  const g = parseInt(clean.slice(2, 4), 16) / 255;
  const b = parseInt(clean.slice(4, 6), 16) / 255;
  return 0.2126 * r + 0.7152 * g + 0.0722 * b;
}

export function resolveThemePalette(config) {
  const key = config?.backgroundTheme || "FROSTED_TRANSLUCENT_GLASS";
  const found = BACKGROUND_THEMES.find((t) => t.key === key) || BACKGROUND_THEMES[0];
  if (found.key !== "CUSTOM_GRADIENT") return { ...found };

  const bgTop = argbNumToHex(config?.customBackgroundPrimaryArgb, "#0a101d");
  const bgBottom = config?.customBackgroundSolidOnly
    ? bgTop
    : argbNumToHex(config?.customBackgroundSecondaryArgb, "#1a0b2e");
  const accent = argbNumToHex(config?.customThemeAccentArgb, "#00e5ff");
  const light = hexBrightness(bgTop) > 0.52;
  return {
    key: "CUSTOM_GRADIENT",
    title: "Custom Gradient & Solid",
    accent,
    accent2: "#00e699",
    bgTop,
    bgBottom,
    bgGlass: light ? "rgba(248, 250, 253, 0.90)" : bgTop,
    cardBg: light ? "rgba(255, 255, 255, 0.84)" : "rgba(255, 255, 255, 0.06)",
    border: accent + "55",
    textMain: light ? "#111b27" : "#f4f8fc",
    textDim: light ? "#42546a" : "#9fb5ce",
    isLight: light
  };
}

export function resolveCanonicalPresetId(id) {
  if (!id || typeof id !== "string") return "m4_air_speakers_master";
  return LEGACY_PRESET_ALIASES[id] || id;
}

export function normalizeDomainRuleKey(rawDomain) {
  let clean = String(rawDomain || "").trim().toLowerCase();
  if (!clean) return "";
  try {
    if (clean.includes("://")) {
      clean = new URL(clean).hostname.toLowerCase();
    } else if (clean.includes("/")) {
      clean = clean.split("/")[0].toLowerCase();
    }
  } catch {
    clean = clean.split("/")[0].toLowerCase();
  }
  clean = clean.replace(/:\d+$/, "").replace(/^www\./, "").replace(/^\.+|\.+$/g, "");
  return clean;
}

export function findPresetById(id, customPresets = []) {
  const canonical = resolveCanonicalPresetId(id);
  const all = [...BUILT_IN_PRESETS, ...(Array.isArray(customPresets) ? customPresets : [])];
  return all.find((p) => p.id === canonical || p.id === id) || null;
}

export function resolveSiteProfileForHost(hostname, siteProfileMemory = {}) {
  const normHost = normalizeDomainRuleKey(hostname);
  if (!normHost || !siteProfileMemory || typeof siteProfileMemory !== "object") return null;

  if (siteProfileMemory[normHost]) {
    return { matchedDomain: normHost, profile: siteProfileMemory[normHost] };
  }
  if (siteProfileMemory[`www.${normHost}`]) {
    return { matchedDomain: `www.${normHost}`, profile: siteProfileMemory[`www.${normHost}`] };
  }

  // Suffix subdomain matching (e.g. m.youtube.com or music.youtube.com matches youtube.com; most specific wins)
  let bestKey = null;
  let bestLen = -1;
  for (const rawKey of Object.keys(siteProfileMemory)) {
    const rule = normalizeDomainRuleKey(rawKey);
    if (!rule) continue;
    if (normHost === rule || normHost.endsWith(`.${rule}`)) {
      if (rule.length > bestLen) {
        bestLen = rule.length;
        bestKey = rawKey;
      }
    }
  }
  return bestKey ? { matchedDomain: bestKey, profile: siteProfileMemory[bestKey] } : null;
}

export function sanitizePresetObject(raw, fallbackName = "Custom Preset") {
  const src = raw && typeof raw === "object" ? raw : {};
  const cleanName = String(src.name || fallbackName).trim().slice(0, 64) || fallbackName;
  const cleanSub = String(src.subtitle || src.description || "Custom Safari 10-band curve").trim().slice(0, 140);
  const cleanId = typeof src.id === "string" && src.id.trim()
    ? src.id.trim()
    : `custom_${Math.random().toString(16).slice(2, 10)}`;
  const bands = Array.isArray(src.bands) && src.bands.length === 10
    ? src.bands.map((b, idx) => {
        const g = typeof b === "number" ? b : Number(b?.gainDb ?? 0);
        const q = typeof b === "object" && b !== null ? Number(b.qFactor ?? DEFAULT_Q) : DEFAULT_Q;
        const en = typeof b === "object" && b !== null ? b.enabled !== false : true;
        return {
          index: idx,
          frequencyHz: ISO_FREQUENCIES[idx],
          gainDb: Math.round(Math.max(-12, Math.min(12, Number.isFinite(g) ? g : 0)) * 10) / 10,
          qFactor: Math.round(Math.max(0.5, Math.min(4.0, Number.isFinite(q) && q > 0.1 ? q : DEFAULT_Q)) * 100) / 100,
          enabled: en
        };
      })
    : makeBands([0, 0, 0, 0, 0, 0, 0, 0, 0, 0]);
  const validStages = new Set(["DUAL_PRE_POST", "POST_EQ_ONLY", "PRE_EQ_ONLY"]);
  return {
    id: cleanId,
    name: cleanName,
    subtitle: cleanSub,
    category: typeof src.category === "string" && src.category.trim() ? src.category.trim() : "Custom",
    isBuiltIn: false,
    bands,
    preampDb: Math.max(-15, Math.min(15, Number(src.preampDb) || 0)),
    autoPreamp: src.autoPreamp !== false,
    autoPreampTrimDb: Math.max(-12, Math.min(0, Number(src.autoPreampTrimDb) || 0)),
    highPassHz: Math.max(20, Math.min(200, Number(src.highPassHz) || 20)),
    bassBoostPercent: Math.max(0, Math.min(100, Number(src.bassBoostPercent) || 0)),
    virtualizerPercent: Math.max(0, Math.min(100, Number(src.virtualizerPercent) || 0)),
    volumeBoostPercent: Math.max(100, Math.min(200, Math.round(Number(src.volumeBoostPercent) || 100))),
    mbcEnabled: src.mbcEnabled !== false,
    subBassPunchPercent: Math.max(0, Math.min(100, Number(src.subBassPunchPercent) || 0)),
    fidelityEnhancerPercent: Math.max(0, Math.min(100, Number(src.fidelityEnhancerPercent) || 0)),
    limiterEnabled: src.limiterEnabled !== false,
    stageMode: validStages.has(src.stageMode) ? src.stageMode : "DUAL_PRE_POST"
  };
}

export function defaultConfig() {
  const m4 = BUILT_IN_PRESETS[0];
  return {
    dspEnabled: true,
    attachGlobalMix: true,
    language: "en",
    activePresetId: m4.id,
    isModifiedFromPreset: false,
    bands: m4.bands.map((b) => ({ ...b })),
    preampDb: m4.preampDb,
    autoPreamp: true,
    autoPreampTrimDb: m4.autoPreampTrimDb || 0,
    highPassHz: m4.highPassHz || 20,
    bassBoostPercent: m4.bassBoostPercent,
    virtualizerPercent: m4.virtualizerPercent,
    orbit3dEnabled: false,
    orbit3dSpeedHz: 0.14,
    orbit3dDepthPercent: 80,
    stereoBalance: 0,
    binaural3dEnabled: false,
    binauralRoomSizePercent: 40,
    binauralSurroundIntensityPercent: 60,
    subBassPunchPercent: 0,
    fidelityEnhancerPercent: 0,
    nightModeEnabled: false,
    karaokeEnabled: false,
    karaokeVocalCutPercent: 78,
    volumeBoostPercent: 100,
    volumeBoostWarningAccepted: false,
    sleepTimerEndEpochMs: null,
    sleepTimerDurationMin: 0,
    autoEqProfileId: null,
    limiterEnabled: true,
    mbcEnabled: true,
    stageMode: m4.stageMode,
    permanentBackgroundMode: true,
    ultraLowBatteryMode: true,
    stealthNotificationMode: true,
    idleBypassOnPause: true,
    backgroundTheme: "MATTE_CARBON",
    customBackgroundPrimaryArgb: 0xff0a101d,
    customBackgroundSecondaryArgb: 0xff1a0b2e,
    customBackgroundSolidOnly: false,
    customThemeAccentArgb: 0xff00e5ff,
    visualizerEnabled: true,
    visualizerStyle: "BEZIER_FLUID_WAVE",
    visualizerPalette: "MATCH_THEME",
    visualizerSensitivity: 1.15,
    visualizerSmoothing: 0.58,
    edgeLightingEnabled: false,
    edgeOverlayOverOtherApps: false,
    edgeTriggerMode: "FULL_SPECTRUM",
    edgeThicknessDp: 2.6,
    edgeGlowBlurDp: 12.0,
    edgeOpacity: 0.85,
    edgeSpeed: 1.0,
    edgeColorTheme: "ADAPTIVE_THEME",
    edgeCustomColorArgb: 0xff00e5ff,
    autoDeviceSwitch: true,
    autoGenrePresetMode: false,
    autoCallClarityEnabled: true,
    hasCompletedOnboarding: false,
    whatsNewDismissedVersion: 0,
    firstLaunchEpochMs: 0,
    sessionCount: 0,
    ratingPromptDismissed: false,
    ratingSubmitted: false,
    devicePresetMap: {
      SPEAKER: "speaker_unified",
      WIRED_HEADPHONES: "harman_over_ear_2018",
      BLUETOOTH: "airpods_pro_2_adaptive",
      USB_DAC: "crinacle_ief_sub"
    },
    deviceProfileMemory: {},
    siteProfileMemory: {},
    customPresets: [],
    targetCurveMorph: {
      enabled: false,
      primaryAnchor: "HARMAN_2019",
      secondaryAnchor: "IEF_NEUTRAL",
      morphAmount: 0.0,
      tiltDbPerOct: 0.0,
      bassShelfDb: 0.0,
      bandOffsetsDb: new Array(10).fill(0),
      unityPreampTrimDb: 0
    },
    referenceMatchEq: {
      enabled: false,
      referenceName: "",
      referenceBandDb: new Array(10).fill(-30),
      correctionBandDb: new Array(10).fill(0),
      capturedSeconds: 0,
      capturedAtIso: null
    },
    hearingProfile: {
      schema: "equiliser_hearing_profile_v1",
      enabled: false,
      compensationStrength: 0.45,
      leftEarThresholdsDbHl: new Array(10).fill(0),
      rightEarThresholdsDbHl: new Array(10).fill(0),
      leftCompensation10: new Array(10).fill(0),
      rightCompensation10: new Array(10).fill(0),
      updatedEpochMs: 0
    },
    micCalibration: {
      enabled: false,
      optInMicConsent: false,
      mode: "SPEAKER_RESONANCE",
      correctivePeqDb: new Array(10).fill(0),
      detectedPeakHz: null,
      detectedPeakExcessDb: null,
      earSealQuality: null,
      calibratedAtIso: null
    },
    spatialHrtf: {
      bs2bEnabled: false,
      bs2bCutoffHz: 700,
      bs2bFeedDb: 4.5,
      hrtfEnabled: false,
      headTrackingEnabled: false,
      azimuthDeg: 0,
      elevationDeg: 0,
      wetMix: 0.5
    },
    hardwareProfile: {
      sampleRateLock: "AUTO",
      manualCodecOverride: "AUTO",
      manualDacOverride: "AUTO",
      manualDeviceLabel: ""
    },
    studioSpatialFx: {
      dynamicEqEnabled: false,
      dynamicEqThresholdDb: -18,
      dynamicEqRatio: 2.5,
      resonanceSuppressorEnabled: false,
      resonanceSuppressorDepth: 0.45,
      midSideEnabled: false,
      midGainDb: 0.0,
      sideGainDb: 0.0,
      analogExciterEnabled: false,
      analogExciterDrive: 0.25,
      convolverEnabled: false,
      convolverPreset: "NONE",
      convolverWet: 0.22
    },
    aiControlMode: "MANUAL_CUSTOM",
    aiRules: {
      format: "equiliser_ai_rules",
      vocalPriority: 0.5,
      tightBass: true,
      maxBassBoostDb: 4.5,
      zeroHarshTreble: true,
      maxTrebleCeilingDb: 2.0,
      allowOverrideLearning: true
    },
    gamingFpsMode: {
      enabled: false,
      profile: "BGMI",
      footstepBoostDb: 4.2,
      gunshotLimiterEnabled: true,
      gunshotThresholdDbfs: -5.5
    },
    carMode: {
      enabled: false,
      roadNoiseLevel: "HIGHWAY"
    },
    bikeMode: {
      enabled: false,
      windNoiseHpfHz: 115,
      ambientAwarenessPassThrough: false,
      helmetVocalBoostDb: 2.8
    },
    ambientMixer: {
      enabled: false,
      soundType: "RAIN",
      masterVolume: 0.32
    },
    earHealthSafety: {
      maxDbLockEnabled: false,
      maxDbLimit: 85,
      dailyDosePercent: 0
    }
  };
}

export function sanitizeConfig(raw) {
  const base = defaultConfig();
  if (!raw || typeof raw !== "object") return base;
  const bands = Array.isArray(raw.bands) && raw.bands.length === 10
    ? raw.bands.map((b, idx) => ({
        index: idx,
        frequencyHz: ISO_FREQUENCIES[idx],
        gainDb: Math.round(Math.max(-12, Math.min(12, Number(b.gainDb) || 0)) * 10) / 10,
        qFactor: Math.round(Math.max(0.5, Math.min(4.0, Number(b.qFactor) || DEFAULT_Q)) * 100) / 100,
        enabled: b.enabled !== false
      }))
    : base.bands;

  const validTheme = BACKGROUND_THEMES.some((t) => t.key === raw.backgroundTheme)
    ? raw.backgroundTheme
    : base.backgroundTheme;

  const customPresets = Array.isArray(raw.customPresets)
    ? raw.customPresets.filter(Boolean).map((p) => sanitizePresetObject(p))
    : [];

  const volumeWarningAccepted = Boolean(raw.volumeBoostWarningAccepted);
  const rawBoost = Number(raw.volumeBoostPercent);
  const clampedBoost = Number.isFinite(rawBoost)
    ? Math.max(100, Math.min(200, Math.round(rawBoost)))
    : 100;
  const effectiveBoost = volumeWarningAccepted ? clampedBoost : 100;

  const cleanSiteMemory = {};
  if (raw.siteProfileMemory && typeof raw.siteProfileMemory === "object") {
    for (const [k, val] of Object.entries(raw.siteProfileMemory)) {
      const domain = normalizeDomainRuleKey(k);
      if (domain && val && typeof val === "object") {
        cleanSiteMemory[domain] = { ...val };
      }
    }
  }

  const sleepEnd = Number(raw.sleepTimerEndEpochMs);
  const validSleepEnd = Number.isFinite(sleepEnd) && sleepEnd > 0 ? sleepEnd : null;

  const clampArr10 = (arr, min, max, fallbackVal = 0) => {
    const out = new Array(10);
    for (let i = 0; i < 10; i++) {
      const n = Array.isArray(arr) ? Number(arr[i]) : NaN;
      out[i] = Number.isFinite(n) ? Math.round(Math.max(min, Math.min(max, n)) * 100) / 100 : fallbackVal;
    }
    return out;
  };

  const validAnchors = new Set(Object.keys(TARGET_CURVE_ANCHORS));
  const rawMorph = raw.targetCurveMorph && typeof raw.targetCurveMorph === "object" ? raw.targetCurveMorph : {};
  const primaryAnchor = validAnchors.has(rawMorph.primaryAnchor) ? rawMorph.primaryAnchor : "HARMAN_2019";
  const secondaryAnchor = validAnchors.has(rawMorph.secondaryAnchor) ? rawMorph.secondaryAnchor : "IEF_NEUTRAL";
  const morphAmount = Number.isFinite(Number(rawMorph.morphAmount)) ? Math.max(0, Math.min(1, Number(rawMorph.morphAmount))) : 0.0;
  const tiltDbPerOct = Number.isFinite(Number(rawMorph.tiltDbPerOct)) ? Math.max(-2, Math.min(2, Number(rawMorph.tiltDbPerOct))) : 0.0;
  const bassShelfDb = Number.isFinite(Number(rawMorph.bassShelfDb)) ? Math.max(-6, Math.min(9, Number(rawMorph.bassShelfDb))) : 0.0;
  const morphEval = computeTargetCurveMorph({
    enabled: Boolean(rawMorph.enabled),
    primaryAnchor,
    secondaryAnchor,
    morphAmount,
    tiltDbPerOct,
    bassShelfDb
  });
  const targetCurveMorph = {
    enabled: Boolean(rawMorph.enabled),
    primaryAnchor,
    secondaryAnchor,
    morphAmount,
    tiltDbPerOct,
    bassShelfDb,
    bandOffsetsDb: morphEval.bandOffsetsDb,
    unityPreampTrimDb: morphEval.unityPreampTrimDb
  };

  const rawMatch = raw.referenceMatchEq && typeof raw.referenceMatchEq === "object" ? raw.referenceMatchEq : {};
  const referenceMatchEq = {
    enabled: Boolean(rawMatch.enabled),
    referenceName: typeof rawMatch.referenceName === "string" ? rawMatch.referenceName.slice(0, 80) : "",
    referenceBandDb: clampArr10(rawMatch.referenceBandDb, -96, 12, -30),
    correctionBandDb: clampArr10(rawMatch.correctionBandDb ?? rawMatch.correctionGains10, -12, 12, 0),
    capturedSeconds: Number.isFinite(Number(rawMatch.capturedSeconds)) ? Math.max(0, Math.min(10, Number(rawMatch.capturedSeconds))) : 0,
    capturedAtIso: typeof rawMatch.capturedAtIso === "string" ? rawMatch.capturedAtIso : null
  };

  const rawHear = raw.hearingProfile && typeof raw.hearingProfile === "object" ? raw.hearingProfile : {};
  const compensationStrength = Number.isFinite(Number(rawHear.compensationStrength))
    ? Math.max(0, Math.min(1, Number(rawHear.compensationStrength)))
    : 0.45;
  const leftEarThresholdsDbHl = clampArr10(rawHear.leftEarThresholdsDbHl, 0, 65, 0);
  const rightEarThresholdsDbHl = clampArr10(rawHear.rightEarThresholdsDbHl, 0, 65, 0);
  const hearComp = computePerEarCompensationDb({
    enabled: Boolean(rawHear.enabled),
    compensationStrength,
    leftEarThresholdsDbHl,
    rightEarThresholdsDbHl
  });
  const hearingProfile = {
    schema: "equiliser_hearing_profile_v1",
    enabled: Boolean(rawHear.enabled),
    compensationStrength,
    leftEarThresholdsDbHl,
    rightEarThresholdsDbHl,
    leftCompensation10: hearComp.leftDb,
    rightCompensation10: hearComp.rightDb,
    updatedEpochMs: Number.isFinite(Number(rawHear.updatedEpochMs)) ? Number(rawHear.updatedEpochMs) : 0
  };

  const rawMic = raw.micCalibration && typeof raw.micCalibration === "object" ? raw.micCalibration : {};
  const validMicModes = new Set(["SPEAKER_RESONANCE", "ROOM_MODES", "EAR_SEAL_CHECK"]);
  const micCalibration = {
    enabled: Boolean(rawMic.enabled),
    optInMicConsent: Boolean(rawMic.optInMicConsent),
    mode: validMicModes.has(rawMic.mode) ? rawMic.mode : "SPEAKER_RESONANCE",
    correctivePeqDb: clampArr10(rawMic.correctivePeqDb ?? rawMic.correctionGains10, -12, 12, 0),
    detectedPeakHz: Number.isFinite(Number(rawMic.detectedPeakHz)) ? Math.max(20, Math.min(20000, Math.round(Number(rawMic.detectedPeakHz)))) : null,
    detectedPeakExcessDb: Number.isFinite(Number(rawMic.detectedPeakExcessDb)) ? Math.round(Number(rawMic.detectedPeakExcessDb) * 10) / 10 : null,
    earSealQuality: typeof rawMic.earSealQuality === "string" ? rawMic.earSealQuality : null,
    calibratedAtIso: typeof rawMic.calibratedAtIso === "string" ? rawMic.calibratedAtIso : null
  };

  const rawSp = raw.spatialHrtf && typeof raw.spatialHrtf === "object" ? raw.spatialHrtf : {};
  const spatialHrtf = {
    bs2bEnabled: Boolean(rawSp.bs2bEnabled),
    bs2bCutoffHz: Number.isFinite(Number(rawSp.bs2bCutoffHz)) ? Math.max(500, Math.min(950, Number(rawSp.bs2bCutoffHz))) : 700,
    bs2bFeedDb: Number.isFinite(Number(rawSp.bs2bFeedDb)) ? Math.max(1.0, Math.min(9.5, Number(rawSp.bs2bFeedDb))) : 4.5,
    hrtfEnabled: Boolean(rawSp.hrtfEnabled),
    headTrackingEnabled: Boolean(rawSp.headTrackingEnabled),
    azimuthDeg: Number.isFinite(Number(rawSp.azimuthDeg)) ? Math.max(-90, Math.min(90, Number(rawSp.azimuthDeg))) : 0,
    elevationDeg: Number.isFinite(Number(rawSp.elevationDeg)) ? Math.max(-60, Math.min(60, Number(rawSp.elevationDeg))) : 0,
    wetMix: Number.isFinite(Number(rawSp.wetMix)) ? Math.max(0, Math.min(1, Number(rawSp.wetMix))) : 0.5
  };

  const rawHw = raw.hardwareProfile && typeof raw.hardwareProfile === "object" ? raw.hardwareProfile : {};
  const validRates = new Set(["AUTO", "SR_48K", "SR_96K", "SR_192K"]);
  const hardwareProfile = {
    sampleRateLock: validRates.has(rawHw.sampleRateLock) ? rawHw.sampleRateLock : "AUTO",
    manualCodecOverride: typeof rawHw.manualCodecOverride === "string" && rawHw.manualCodecOverride ? rawHw.manualCodecOverride.slice(0, 48) : "AUTO",
    manualDacOverride: typeof rawHw.manualDacOverride === "string" && rawHw.manualDacOverride ? rawHw.manualDacOverride.slice(0, 64) : "AUTO",
    manualDeviceLabel: typeof rawHw.manualDeviceLabel === "string" ? rawHw.manualDeviceLabel.slice(0, 96) : ""
  };

  const rawStudio = raw.studioSpatialFx && typeof raw.studioSpatialFx === "object" ? raw.studioSpatialFx : {};
  const validConv = new Set(["NONE", "STUDIO_ROOM", "CONCERT_HALL", "WARM_TAPE"]);
  const studioSpatialFx = {
    dynamicEqEnabled: Boolean(rawStudio.dynamicEqEnabled),
    dynamicEqThresholdDb: Number.isFinite(Number(rawStudio.dynamicEqThresholdDb)) ? Math.max(-36, Math.min(-4, Number(rawStudio.dynamicEqThresholdDb))) : -18,
    dynamicEqRatio: Number.isFinite(Number(rawStudio.dynamicEqRatio)) ? Math.max(1.2, Math.min(8.0, Number(rawStudio.dynamicEqRatio))) : 2.5,
    resonanceSuppressorEnabled: Boolean(rawStudio.resonanceSuppressorEnabled),
    resonanceSuppressorDepth: Number.isFinite(Number(rawStudio.resonanceSuppressorDepth)) ? Math.max(0, Math.min(1, Number(rawStudio.resonanceSuppressorDepth))) : 0.45,
    midSideEnabled: Boolean(rawStudio.midSideEnabled),
    midGainDb: Number.isFinite(Number(rawStudio.midGainDb)) ? Math.max(-6, Math.min(6, Number(rawStudio.midGainDb))) : 0.0,
    sideGainDb: Number.isFinite(Number(rawStudio.sideGainDb)) ? Math.max(-6, Math.min(6, Number(rawStudio.sideGainDb))) : 0.0,
    analogExciterEnabled: Boolean(rawStudio.analogExciterEnabled),
    analogExciterDrive: Number.isFinite(Number(rawStudio.analogExciterDrive)) ? Math.max(0, Math.min(1, Number(rawStudio.analogExciterDrive))) : 0.25,
    convolverEnabled: Boolean(rawStudio.convolverEnabled),
    convolverPreset: validConv.has(rawStudio.convolverPreset) ? rawStudio.convolverPreset : "NONE",
    convolverWet: Number.isFinite(Number(rawStudio.convolverWet)) ? Math.max(0, Math.min(0.85, Number(rawStudio.convolverWet))) : 0.22
  };

  const validAiModes = new Set(["MANUAL_CUSTOM", "HYBRID_GUIDED_AI", "AUTONOMOUS_AI_AUTOPILOT"]);
  const aiControlMode = validAiModes.has(raw.aiControlMode) ? raw.aiControlMode : "MANUAL_CUSTOM";

  const rawAiRules = raw.aiRules && typeof raw.aiRules === "object" ? raw.aiRules : {};
  const aiRules = {
    format: "equiliser_ai_rules",
    vocalPriority: Number.isFinite(Number(rawAiRules.vocalPriority)) ? Math.max(0, Math.min(1, Number(rawAiRules.vocalPriority))) : 0.5,
    tightBass: rawAiRules.tightBass !== false,
    maxBassBoostDb: Number.isFinite(Number(rawAiRules.maxBassBoostDb)) ? Math.max(0, Math.min(9, Number(rawAiRules.maxBassBoostDb))) : 4.5,
    zeroHarshTreble: rawAiRules.zeroHarshTreble !== false,
    maxTrebleCeilingDb: Number.isFinite(Number(rawAiRules.maxTrebleCeilingDb)) ? Math.max(-3, Math.min(6, Number(rawAiRules.maxTrebleCeilingDb))) : 2.0,
    allowOverrideLearning: rawAiRules.allowOverrideLearning !== false
  };

  const rawGaming = raw.gamingFpsMode && typeof raw.gamingFpsMode === "object" ? raw.gamingFpsMode : {};
  const gamingFpsMode = {
    enabled: Boolean(rawGaming.enabled),
    profile: String(rawGaming.profile || "BGMI").toUpperCase() === "CODM" ? "CODM" : "BGMI",
    footstepBoostDb: Number.isFinite(Number(rawGaming.footstepBoostDb)) ? Math.max(0, Math.min(6.5, Number(rawGaming.footstepBoostDb))) : 4.2,
    gunshotLimiterEnabled: rawGaming.gunshotLimiterEnabled !== false,
    gunshotThresholdDbfs: Number.isFinite(Number(rawGaming.gunshotThresholdDbfs)) ? Math.max(-12, Math.min(-1, Number(rawGaming.gunshotThresholdDbfs))) : -5.5
  };

  const rawCar = raw.carMode && typeof raw.carMode === "object" ? raw.carMode : {};
  const validRoad = new Set(["CITY", "HIGHWAY", "METRO_TRANSIT", "OPEN_CABIN"]);
  const carMode = {
    enabled: Boolean(rawCar.enabled),
    roadNoiseLevel: validRoad.has(String(rawCar.roadNoiseLevel || "").toUpperCase())
      ? String(rawCar.roadNoiseLevel).toUpperCase()
      : "HIGHWAY"
  };

  const rawBike = raw.bikeMode && typeof raw.bikeMode === "object" ? raw.bikeMode : {};
  const bikeMode = {
    enabled: Boolean(rawBike.enabled),
    windNoiseHpfHz: Number.isFinite(Number(rawBike.windNoiseHpfHz)) ? Math.max(80, Math.min(160, Number(rawBike.windNoiseHpfHz))) : 115,
    ambientAwarenessPassThrough: Boolean(rawBike.ambientAwarenessPassThrough),
    helmetVocalBoostDb: Number.isFinite(Number(rawBike.helmetVocalBoostDb)) ? Math.max(0, Math.min(5, Number(rawBike.helmetVocalBoostDb))) : 2.8
  };

  const rawAmb = raw.ambientMixer && typeof raw.ambientMixer === "object" ? raw.ambientMixer : {};
  const validAmb = new Set(["RAIN", "BROWN_NOISE", "VINYL_CRACKLE"]);
  const ambientMixer = {
    enabled: Boolean(rawAmb.enabled),
    soundType: validAmb.has(String(rawAmb.soundType || "").toUpperCase()) ? String(rawAmb.soundType).toUpperCase() : "RAIN",
    masterVolume: Number.isFinite(Number(rawAmb.masterVolume)) ? Math.max(0, Math.min(1, Number(rawAmb.masterVolume))) : 0.32
  };

  const rawEar = raw.earHealthSafety && typeof raw.earHealthSafety === "object" ? raw.earHealthSafety : {};
  const earHealthSafety = {
    maxDbLockEnabled: Boolean(rawEar.maxDbLockEnabled),
    maxDbLimit: Number.isFinite(Number(rawEar.maxDbLimit)) ? Math.max(70, Math.min(95, Number(rawEar.maxDbLimit))) : 85,
    dailyDosePercent: Number.isFinite(Number(rawEar.dailyDosePercent)) ? Math.max(0, Math.min(1000, Number(rawEar.dailyDosePercent))) : 0
  };

  return {
    ...base,
    ...raw,
    language: raw.language === "hi" ? "hi" : "en",
    activePresetId: resolveCanonicalPresetId(raw.activePresetId),
    backgroundTheme: validTheme,
    permanentBackgroundMode: raw.permanentBackgroundMode !== undefined ? Boolean(raw.permanentBackgroundMode) : true,
    ultraLowBatteryMode: raw.ultraLowBatteryMode !== undefined ? Boolean(raw.ultraLowBatteryMode) : true,
    idleBypassOnPause: raw.idleBypassOnPause !== undefined ? Boolean(raw.idleBypassOnPause) : true,
    autoGenrePresetMode: Boolean(raw.autoGenrePresetMode),
    autoCallClarityEnabled: raw.autoCallClarityEnabled !== undefined ? Boolean(raw.autoCallClarityEnabled) : true,
    hasCompletedOnboarding: Boolean(raw.hasCompletedOnboarding),
    whatsNewDismissedVersion: Number(raw.whatsNewDismissedVersion) || 0,
    firstLaunchEpochMs: Number(raw.firstLaunchEpochMs) || 0,
    sessionCount: Math.max(0, Math.floor(Number(raw.sessionCount) || 0)),
    ratingPromptDismissed: Boolean(raw.ratingPromptDismissed),
    ratingSubmitted: Boolean(raw.ratingSubmitted),
    bands,
    preampDb: Math.max(-15, Math.min(15, Number(raw.preampDb) || 0)),
    autoPreampTrimDb: Math.max(-12, Math.min(0, Number(raw.autoPreampTrimDb) || 0)),
    highPassHz: Math.max(20, Math.min(200, Number(raw.highPassHz) || 20)),
    bassBoostPercent: Math.max(0, Math.min(100, Number(raw.bassBoostPercent) || 0)),
    virtualizerPercent: Math.max(0, Math.min(100, Number(raw.virtualizerPercent) || 0)),
    orbit3dEnabled: Boolean(raw.orbit3dEnabled),
    orbit3dSpeedHz: Math.max(0.05, Math.min(0.5, raw.orbit3dSpeedHz !== undefined ? Number(raw.orbit3dSpeedHz) : 0.14)),
    orbit3dDepthPercent: Math.max(0, Math.min(100, raw.orbit3dDepthPercent !== undefined ? Number(raw.orbit3dDepthPercent) : 80)),
    stereoBalance: Math.max(-100, Math.min(100, Number(raw.stereoBalance) || 0)),
    binaural3dEnabled: Boolean(raw.binaural3dEnabled),
    binauralRoomSizePercent: Math.max(0, Math.min(100, raw.binauralRoomSizePercent !== undefined ? Number(raw.binauralRoomSizePercent) : 40)),
    binauralSurroundIntensityPercent: Math.max(0, Math.min(100, raw.binauralSurroundIntensityPercent !== undefined ? Number(raw.binauralSurroundIntensityPercent) : 60)),
    subBassPunchPercent: Math.max(0, Math.min(100, Number(raw.subBassPunchPercent) || 0)),
    fidelityEnhancerPercent: Math.max(0, Math.min(100, Number(raw.fidelityEnhancerPercent) || 0)),
    nightModeEnabled: Boolean(raw.nightModeEnabled),
    karaokeEnabled: Boolean(raw.karaokeEnabled),
    karaokeVocalCutPercent: Math.max(0, Math.min(100, raw.karaokeVocalCutPercent !== undefined ? Number(raw.karaokeVocalCutPercent) : 78)),
    volumeBoostWarningAccepted: volumeWarningAccepted,
    volumeBoostPercent: effectiveBoost,
    limiterEnabled: effectiveBoost > 100 ? true : (raw.limiterEnabled !== false),
    sleepTimerEndEpochMs: validSleepEnd,
    sleepTimerDurationMin: validSleepEnd ? Math.max(1, Math.round(Number(raw.sleepTimerDurationMin) || 15)) : 0,
    autoEqProfileId: typeof raw.autoEqProfileId === "string" && raw.autoEqProfileId ? raw.autoEqProfileId : null,
    deviceProfileMemory: raw.deviceProfileMemory && typeof raw.deviceProfileMemory === "object" ? raw.deviceProfileMemory : {},
    siteProfileMemory: cleanSiteMemory,
    customPresets,
    targetCurveMorph,
    referenceMatchEq,
    hearingProfile,
    micCalibration,
    spatialHrtf,
    hardwareProfile,
    studioSpatialFx,
    aiControlMode,
    aiRules,
    gamingFpsMode,
    carMode,
    bikeMode,
    ambientMixer,
    earHealthSafety
  };
}

export function computePart5EffectiveOffsets(cfg) {
  const morph10 = cfg?.targetCurveMorph?.enabled
    ? (Array.isArray(cfg.targetCurveMorph.bandOffsetsDb) && cfg.targetCurveMorph.bandOffsetsDb.length === 10
        ? cfg.targetCurveMorph.bandOffsetsDb
        : computeTargetCurveMorph(cfg.targetCurveMorph).bandOffsetsDb)
    : new Array(10).fill(0);
  const match10 = cfg?.referenceMatchEq?.enabled && Array.isArray(cfg.referenceMatchEq.correctionBandDb)
    ? cfg.referenceMatchEq.correctionBandDb
    : new Array(10).fill(0);
  const mic10 = cfg?.micCalibration?.enabled && Array.isArray(cfg.micCalibration.correctivePeqDb)
    ? cfg.micCalibration.correctivePeqDb
    : new Array(10).fill(0);
  const hearComp = cfg?.hearingProfile?.enabled
    ? computePerEarCompensationDb(cfg.hearingProfile)
    : { leftDb: new Array(10).fill(0), rightDb: new Array(10).fill(0) };
  const left10 = hearComp.leftDb;
  const right10 = hearComp.rightDb;

  const morphCal10 = new Array(10);
  const combinedAvg10 = new Array(10);
  for (let i = 0; i < 10; i++) {
    const mc = (Number(morph10[i]) || 0) + (Number(mic10[i]) || 0);
    morphCal10[i] = Math.round(Math.max(-12, Math.min(12, mc)) * 100) / 100;
    const avg = mc + (Number(match10[i]) || 0) + 0.5 * ((Number(left10[i]) || 0) + (Number(right10[i]) || 0));
    combinedAvg10[i] = Math.round(Math.max(-15, Math.min(15, avg)) * 100) / 100;
  }

  return { morph10, match10, mic10, morphCal10, left10, right10, combinedAvg10 };
}

export function shouldShowRatingPrompt(cfg, nowEpochMs = Date.now()) {
  if (!cfg || cfg.ratingPromptDismissed || cfg.ratingSubmitted) return false;
  const sessions = Number(cfg.sessionCount) || 0;
  const firstLaunch = Number(cfg.firstLaunchEpochMs) || 0;
  if (sessions >= RATING_MIN_SESSIONS) return true;
  if (firstLaunch > 0 && nowEpochMs - firstLaunch >= RATING_MIN_DAYS_MS && sessions >= 2) return true;
  return false;
}

export function computeSleepTimerFadeGain(sleepTimerEndEpochMs, nowEpochMs = Date.now(), fadeDurationMs = SLEEP_FADEOUT_DURATION_MS) {
  const end = Number(sleepTimerEndEpochMs);
  if (!Number.isFinite(end) || end <= 0) {
    return { active: false, expired: false, remainingMs: 0, gain: 1.0, isFading: false };
  }
  const remainingMs = end - nowEpochMs;
  if (remainingMs <= 0) {
    return { active: true, expired: true, remainingMs: 0, gain: 0.0, isFading: true };
  }
  if (remainingMs <= fadeDurationMs) {
    const norm = Math.max(0, Math.min(1, remainingMs / Math.max(1, fadeDurationMs)));
    // Equal-power smooth cosine fade-out curve
    const gain = Math.round((0.5 * (1 - Math.cos(Math.PI * norm))) * 10000) / 10000;
    return { active: true, expired: false, remainingMs, gain, isFading: true };
  }
  return { active: true, expired: false, remainingMs, gain: 1.0, isFading: false };
}

export const AUTOEQ_CATEGORIES = ["All", "TWS", "Over-Ear", "IEM", "Neckband", "Gaming", "In-Ear"];

export const AUTOEQ_HEADPHONE_PROFILES = AUTOEQ_CATALOG_500;

const AUTOEQ_BY_ID = new Map(AUTOEQ_HEADPHONE_PROFILES.map((p) => [p.id, p]));

const AUTOEQ_STOP_TOKENS = new Set([
  "pro", "buds", "air", "ear", "tws", "anc", "gen", "wireless", "bluetooth",
  "headphones", "headset", "earbuds", "audio", "the", "plus", "max", "mini",
  "edition", "le", "usb", "usbc", "lightning", "ohm", "series", "stereo"
]);

export function getAutoEqProfile(id) {
  return id ? AUTOEQ_BY_ID.get(id) || null : null;
}

export function searchAutoEqProfiles(query = "", category = "All") {
  const q = String(query || "").trim().toLowerCase();
  const cat = String(category || "All").trim();
  const tokens = q ? q.split(/\s+/) : [];
  return AUTOEQ_HEADPHONE_PROFILES.filter((p) => {
    if (cat && cat !== "All" && p.category.toLowerCase() !== cat.toLowerCase()) {
      return false;
    }
    if (tokens.length === 0) return true;
    const hay = `${p.brand} ${p.model} ${p.category}`.toLowerCase();
    return tokens.every((t) => hay.includes(t));
  });
}

function normalizeDeviceMatchKey(raw) {
  return String(raw || "")
    .toLowerCase()
    .replace(/\biii\b/g, "3")
    .replace(/\bii\b/g, "2")
    .replace(/\biv\b/g, "4")
    .replace(/[^a-z0-9]/g, "");
}

function tokenizeDeviceName(raw) {
  return new Set(String(raw || "").toLowerCase().split(/[^a-z0-9]+/).filter(Boolean));
}

export function suggestAutoEqForDeviceName(rawName) {
  if (!rawName) return null;
  const cleaned = String(rawName)
    .replace(/^LE[-_\s]+/i, "")
    .replace(/^[A-Za-z0-9]+['’]s\s+/, "")
    .trim();
  const cleanKey = normalizeDeviceMatchKey(cleaned);
  if (cleanKey.length < 3) return null;
  const lower = cleaned.toLowerCase();
  const inputTokens = tokenizeDeviceName(lower);

  let bestProfile = null;
  let bestScore = 0;
  for (const p of AUTOEQ_HEADPHONE_PROFILES) {
    const brandKey = normalizeDeviceMatchKey(p.brand);
    const baseModel = p.model.split("(")[0].split("/")[0].trim();
    const modelKey = normalizeDeviceMatchKey(baseModel);
    const fullKey = brandKey + modelKey;

    let score = 0;
    if (cleanKey === fullKey || cleanKey === modelKey) {
      score = 120;
    } else if (fullKey.length >= 6 && cleanKey.includes(fullKey)) {
      score = 95 + Math.min(fullKey.length, 20);
    } else if (modelKey.length >= 5 && cleanKey.includes(modelKey)) {
      score = 75 + Math.min(modelKey.length, 18) + (cleanKey.includes(brandKey) ? 20 : 0);
    } else if (cleanKey.length >= 6 && modelKey.includes(cleanKey)) {
      score = 60;
    }

    if (score === 0) {
      const brandMatched = lower.includes(p.brand.toLowerCase()) || (brandKey.length >= 4 && cleanKey.includes(brandKey));
      if (brandMatched) {
        const distinctive = Array.from(tokenizeDeviceName(p.model)).filter((t) => t.length >= 2 && !AUTOEQ_STOP_TOKENS.has(t));
        const hits = distinctive.filter((t) => inputTokens.has(t) || (t.length >= 4 && lower.includes(t))).length;
        if (hits > 0) {
          score = 35 + hits * 18 + (hits === distinctive.length ? 20 : 0);
        }
      }
    }
    if (score > bestScore) {
      bestScore = score;
      bestProfile = p;
    }
  }
  if (bestProfile && bestScore >= 45) return bestProfile;
  if (lower.includes("airpods pro")) return lower.includes("3") ? getAutoEqProfile("apple_airpods_pro_3") : getAutoEqProfile("apple_airpods_pro_2");
  if (lower.includes("airpods max")) return getAutoEqProfile("apple_airpods_max");
  if (lower.includes("airpods")) return getAutoEqProfile("apple_airpods_4");
  if (lower.includes("1000xm5") || lower.includes("xm5")) return lower.includes("wf") ? getAutoEqProfile("sony_wf1000xm5") : getAutoEqProfile("sony_wh1000xm5");
  if (lower.includes("1000xm4") || lower.includes("xm4")) return lower.includes("wf") ? getAutoEqProfile("sony_wf1000xm4") : getAutoEqProfile("sony_wh1000xm4");
  if (lower.includes("oneplus")) return getAutoEqProfile("oneplus_buds_pro_2");
  if (lower.includes("nothing")) return getAutoEqProfile("nothing_ear_2024");
  if (lower.includes("boat") || lower.includes("airdopes")) return getAutoEqProfile("boat_airdopes_141");
  if (lower.includes("rockerz")) return getAutoEqProfile("boat_rockerz_450");
  return bestScore >= 35 ? bestProfile : null;
}

// Browser Web Call, Streaming Media & Speech/Podcast Tab Context Classification
export const WEB_CALL_DOMAIN_PATTERNS = [
  "meet.google.com",
  "zoom.us",
  "teams.microsoft.com",
  "teams.live.com",
  "webex.com",
  "discord.com",
  "whereby.com",
  "jitsi.org",
  "meet.jit.si",
  "chime.aws",
  "around.co",
  "gather.town",
  "slack.com",
  "whatsapp.com"
];

export const STREAMING_VIDEO_DOMAINS = [
  "netflix.com",
  "primevideo.com",
  "hotstar.com",
  "jiocinema.com",
  "disneyplus.com",
  "tv.apple.com",
  "hulu.com",
  "max.com",
  "sonyliv.com",
  "zee5.com"
];

export const STREAMING_MUSIC_DOMAINS = [
  "open.spotify.com",
  "spotify.com",
  "music.apple.com",
  "music.youtube.com",
  "soundcloud.com",
  "tidal.com",
  "jiosaavn.com",
  "gaana.com",
  "wynk.in",
  "deezer.com"
];

export const SPEECH_PODCAST_DOMAINS = [
  "podcasts.apple.com",
  "podcasts.google.com",
  "audible.com",
  "audible.in",
  "overcast.fm",
  "pocketcasts.com",
  "udemy.com",
  "coursera.org",
  "edx.org",
  "khanacademy.org"
];

const SPEECH_TITLE_REGEX = /\b(podcast|interview|lecture|audiobook|keynote|talk|tutorial|lesson|news|debate|monologue|standup|episode|ep\.?\s*\d+)\b/i;
const CALL_PATH_OR_TITLE_REGEX = /\b(huddle|meeting|call|conference|webinar|join\s+conversation)\b/i;

export function classifyTabAudioContext({
  hostname = "",
  pathname = "",
  title = "",
  hasActiveWebRtcCall = false
} = {}) {
  const host = normalizeDomainRuleKey(hostname);
  const path = String(pathname || "").toLowerCase();
  const pageTitle = String(title || "");

  if (hasActiveWebRtcCall) {
    return { kind: "web_call", recommendedPresetId: "call_voice_clarity", reason: "webrtc_active" };
  }

  const isDedicatedCallHost = [
    "meet.google.com",
    "zoom.us",
    "teams.microsoft.com",
    "teams.live.com",
    "webex.com",
    "whereby.com",
    "meet.jit.si",
    "chime.aws"
  ].some((d) => host === d || host.endsWith(`.${d}`));

  if (isDedicatedCallHost) {
    return { kind: "web_call", recommendedPresetId: "call_voice_clarity", reason: host };
  }

  const isHybridCallHost = ["discord.com", "slack.com", "whatsapp.com"].some(
    (d) => host === d || host.endsWith(`.${d}`)
  );
  if (isHybridCallHost && (CALL_PATH_OR_TITLE_REGEX.test(pageTitle) || path.includes("/call") || path.includes("/huddle"))) {
    return { kind: "web_call", recommendedPresetId: "call_voice_clarity", reason: `${host}_call` };
  }

  if (SPEECH_PODCAST_DOMAINS.some((d) => host === d || host.endsWith(`.${d}`))) {
    return { kind: "speech_podcast", recommendedPresetId: "podcast_clear_speech", reason: host };
  }

  if ((host === "youtube.com" || host.endsWith(".youtube.com")) && host !== "music.youtube.com") {
    if (SPEECH_TITLE_REGEX.test(pageTitle)) {
      return { kind: "speech_podcast", recommendedPresetId: "podcast_clear_speech", reason: "youtube_speech_title" };
    }
    return { kind: "streaming_media", recommendedPresetId: "m4_air_speakers_master", reason: "youtube_media" };
  }

  if ((host === "open.spotify.com" || host.endsWith(".spotify.com")) && (path.includes("/episode") || path.includes("/show") || SPEECH_TITLE_REGEX.test(pageTitle))) {
    return { kind: "speech_podcast", recommendedPresetId: "podcast_clear_speech", reason: "spotify_podcast" };
  }

  if (STREAMING_VIDEO_DOMAINS.some((d) => host === d || host.endsWith(`.${d}`))) {
    return { kind: "streaming_cinema", recommendedPresetId: "dolby_cinema_pro", reason: host };
  }

  if (STREAMING_MUSIC_DOMAINS.some((d) => host === d || host.endsWith(`.${d}`))) {
    return { kind: "streaming_music", recommendedPresetId: "harman_over_ear_2018", reason: host };
  }

  if (SPEECH_TITLE_REGEX.test(pageTitle)) {
    return { kind: "speech_podcast", recommendedPresetId: "podcast_clear_speech", reason: "title_speech" };
  }

  return { kind: "streaming_media", recommendedPresetId: null, reason: "general" };
}

/**
 * Mid-Side Karaoke Vocal Cancellation + Stereo Width Matrix
 * OutL = lToL * L + rToL * R + midKeepGain * MidBandpassed
 * When karaokeEnabled is true:
 *   Side = 0.5 * (L - R) * sideWidth is preserved across full spectrum,
 *   while Mid = 0.5 * (L + R) has its 250 Hz – 3.8 kHz vocal core cancelled by `vocalCutPercent`,
 *   preserving center <180 Hz bass/kick via parallel low-pass Mid restore!
 */
export function computeMidSideKaraokeMatrix({
  virtualizerPercent = 0,
  binaural3dEnabled = false,
  binauralSurroundIntensityPercent = 60,
  karaokeEnabled = false,
  karaokeVocalCutPercent = 78
} = {}) {
  const surroundMix = binaural3dEnabled
    ? Math.max(0, Math.min(100, Number(binauralSurroundIntensityPercent))) / 100
    : 0;
  const baseW = 1.0 + (Math.max(0, Math.min(100, Number(virtualizerPercent) || 0)) / 100) * 0.85;
  const binW = binaural3dEnabled ? 1.18 + surroundMix * 0.48 : 1.0;
  const w = Math.max(baseW, binW);

  if (!karaokeEnabled) {
    const same = 0.5 * (1 + w);
    const cross = 0.5 * (1 - w);
    return {
      lToL: same,
      rToL: cross,
      lToR: cross,
      rToR: same,
      karaokeBassRestoreGain: 0.0,
      vocalSuppressionRatio: 0.0
    };
  }

  const cut = Math.max(0, Math.min(100, Number(karaokeVocalCutPercent) || 0)) / 100;
  const midKeep = 1.0 - cut; // at 100% cut, center vocal Mid -> 0 (pure L-R vocal cancellation)
  // OutL = midKeep * 0.5*(L+R) + w * 0.5*(L-R) = 0.5*(midKeep + w)*L + 0.5*(midKeep - w)*R
  // OutR = midKeep * 0.5*(L+R) - w * 0.5*(L-R) = 0.5*(midKeep - w)*L + 0.5*(midKeep + w)*R
  const lToL = 0.5 * (midKeep + w);
  const rToL = 0.5 * (midKeep - w);
  const lToR = 0.5 * (midKeep - w);
  const rToR = 0.5 * (midKeep + w);
  // Restore <190 Hz mono kick/sub-bass that was subtracted from Mid so karaoke backing track retains punch
  const karaokeBassRestoreGain = 0.5 * cut;

  return {
    lToL,
    rToL,
    lToR,
    rToR,
    karaokeBassRestoreGain,
    vocalSuppressionRatio: cut
  };
}

export function peakingSectionCoeffs(centerHz, gainDb, qFactor, sampleRate = 48000) {
  if (Math.abs(gainDb) < 0.005) {
    return { b0: 1, b1: 0, b2: 0, a1: 0, a2: 0 };
  }
  const fs = Math.max(sampleRate, 8000);
  const fc = Math.max(16, Math.min(fs * 0.46, centerHz));
  const q = Math.max(0.5, Math.min(4.0, qFactor));
  const A = Math.pow(10, gainDb / 40);
  const w0 = (2 * Math.PI * fc) / fs;
  const cosW0 = Math.cos(w0);
  const alpha = Math.sin(w0) / (2 * q);

  const b0 = 1 + alpha * A;
  const b1 = -2 * cosW0;
  const b2 = 1 - alpha * A;
  const a0 = 1 + alpha / A;
  const a1 = -2 * cosW0;
  const a2 = 1 - alpha / A;

  return { b0: b0 / a0, b1: b1 / a0, b2: b2 / a0, a1: a1 / a0, a2: a2 / a0 };
}

export function subBassShelfCoeffs(bassBoostPercent, sampleRate = 48000) {
  const shelfDb = (Math.max(0, Math.min(100, bassBoostPercent)) / 100) * 7.5;
  if (shelfDb < 0.02) {
    return { b0: 1, b1: 0, b2: 0, a1: 0, a2: 0 };
  }
  const fs = Math.max(sampleRate, 8000);
  const fc = 85.0;
  const q = 0.72;
  const A = Math.pow(10, shelfDb / 40);
  const w0 = (2 * Math.PI * fc) / fs;
  const cosW0 = Math.cos(w0);
  const alpha = Math.sin(w0) / (2 * q);
  const twoSqrt = 2 * Math.sqrt(A) * alpha;

  const b0 = A * ((A + 1) - (A - 1) * cosW0 + twoSqrt);
  const b1 = 2 * A * ((A - 1) - (A + 1) * cosW0);
  const b2 = A * ((A + 1) - (A - 1) * cosW0 - twoSqrt);
  const a0 = (A + 1) + (A - 1) * cosW0 + twoSqrt;
  const a1 = -2 * ((A - 1) + (A + 1) * cosW0);
  const a2 = (A + 1) + (A - 1) * cosW0 - twoSqrt;

  return { b0: b0 / a0, b1: b1 / a0, b2: b2 / a0, a1: a1 / a0, a2: a2 / a0 };
}

export function evalSectionMagnitudeDb(s, freqHz, sampleRate = 48000) {
  const w = (2 * Math.PI * Math.max(16, Math.min(sampleRate * 0.48, freqHz))) / sampleRate;
  const c1 = Math.cos(w);
  const s1 = Math.sin(w);
  const c2 = Math.cos(2 * w);
  const s2 = Math.sin(2 * w);

  const numRe = s.b0 + s.b1 * c1 + s.b2 * c2;
  const numIm = -(s.b1 * s1 + s.b2 * s2);
  const denRe = 1 + s.a1 * c1 + s.a2 * c2;
  const denIm = -(s.a1 * s1 + s.a2 * s2);

  const magSq = Math.max((numRe * numRe + numIm * numIm) / Math.max(denRe * denRe + denIm * denIm, 1e-18), 1e-18);
  return 10 * Math.log10(magSq);
}

export function compositeResponseCurve(bands, bassBoostPercent = 0, pointCount = 160, sampleRate = 48000, autoEqProfileId = null) {
  const shelf = subBassShelfCoeffs(bassBoostPercent, sampleRate);
  const peaks = (bands || [])
    .filter((b) => b.enabled !== false)
    .map((b) => peakingSectionCoeffs(b.frequencyHz, b.gainDb, b.qFactor, sampleRate));
  const autoProfile = getAutoEqProfile(autoEqProfileId);
  const autoPeaks = autoProfile
    ? autoProfile.bandGainsDb.map((g, idx) =>
        peakingSectionCoeffs(ISO_FREQUENCIES[idx], g, autoProfile.bandQs?.[idx] ?? DEFAULT_Q, sampleRate)
      )
    : [];

  const lnMin = Math.log(20);
  const lnMax = Math.log(20000);
  const out = [];
  for (let i = 0; i < pointCount; i++) {
    const t = i / Math.max(pointCount - 1, 1);
    const freqHz = Math.exp(lnMin + t * (lnMax - lnMin));
    let gainDb = evalSectionMagnitudeDb(shelf, freqHz, sampleRate);
    for (const ap of autoPeaks) {
      gainDb += evalSectionMagnitudeDb(ap, freqHz, sampleRate);
    }
    for (const p of peaks) {
      gainDb += evalSectionMagnitudeDb(p, freqHz, sampleRate);
    }
    out.push({ freqHz, gainDb });
  }
  return out;
}

export function maxPositivePeakDb(bands, bassBoostPercent = 0, autoEqProfileId = null) {
  const curve = compositeResponseCurve(bands, bassBoostPercent, 140, 48000, autoEqProfileId);
  let maxDb = 0;
  for (const pt of curve) {
    if (pt.gainDb > maxDb) maxDb = pt.gainDb;
  }
  return maxDb;
}

export function perceptualMidbandGainDb(bands, bassBoostPercent = 0, autoEqProfileId = null) {
  const curve = compositeResponseCurve(bands, bassBoostPercent, 140, 48000, autoEqProfileId);
  let weightedSum = 0;
  let weightTotal = 0;
  for (const pt of curve) {
    const f = pt.freqHz;
    const w = f >= 200 && f <= 4000 ? 2.0 : (f >= 80 && f <= 8000 ? 1.0 : 0.4);
    weightedSum += pt.gainDb * w;
    weightTotal += w;
  }
  return weightTotal > 0 ? weightedSum / weightTotal : 0;
}

export function effectivePreampDb(manualPreampDb, autoPreamp, bands, bassBoostPercent = 0, autoEqProfileId = null, autoPreampTrimDb = 0) {
  const clamped = Math.max(-15, Math.min(15, Number(manualPreampDb) || 0));
  if (!autoPreamp) return Math.round(clamped * 10) / 10;

  const peak = maxPositivePeakDb(bands, bassBoostPercent, autoEqProfileId);
  const avgMidDb = perceptualMidbandGainDb(bands, bassBoostPercent, autoEqProfileId);

  // Unity-gain loudness preservation: prevent earphone volume drops while trimming only extreme peaks (> +6 dB)
  // so the downstream -0.5 dBFS soft-limiter handles transient crests cleanly without squashing perceived volume.
  const rmsCompDb = Math.max(-2.5, Math.min(3.5, -avgMidDb * 0.5));
  const peakHeadroomDb = peak > 6.0 ? -Math.min(3.5, (peak - 6.0) * 0.45) : 0.0;
  const trimDb = Math.max(-2.0, Math.min(0.0, Number(autoPreampTrimDb) || 0));
  const autoProfile = getAutoEqProfile(autoEqProfileId);
  const autoEqTrimDb = autoProfile && Number.isFinite(autoProfile.preampDb)
    ? Math.max(-2.0, Math.min(0.0, autoProfile.preampDb * 0.35))
    : 0.0;

  const safe = clamped + rmsCompDb + peakHeadroomDb + trimDb + autoEqTrimDb;
  return Math.max(-18, Math.min(15, Math.round(safe * 10) / 10));
}

export function parseAutoEqText(rawText, suggestedName = "AutoEQ Import") {
  const trimmed = String(rawText || "").trim();
  if (!trimmed) {
    throw new Error("Empty AutoEQ text file");
  }

  const lines = trimmed
    .split(/\r?\n/)
    .map((l) => l.trim())
    .filter((l) => l.length > 0 && !l.startsWith("#"));

  const graphicLine = lines.find((l) => /^graphiceq:/i.test(l));
  if (graphicLine) {
    const payload = graphicLine.slice(graphicLine.indexOf(":") + 1).trim();
    const points = parseFreqPairs(payload);
    if (points.length < 3) {
      throw new Error("GraphicEQ line requires at least 3 valid frequency-gain pairs");
    }
    return buildPresetFromPoints(points, suggestedName);
  }

  const filterRegex = /Filter\s+\d+\s*:\s*ON\s+(PK|PEQ|LSC|LS|HSC|HS)\s+Fc\s+([0-9.]+)\s*Hz\s+Gain\s+([+-]?[0-9.]+)\s*dB(?:\s+(?:Q|BW\s+Oct)\s+([0-9.]+))?/i;
  const preampRegex = /Preamp\s*:\s*([+-]?[0-9.]+)\s*dB/i;
  const filters = [];
  let explicitPreamp = 0;

  for (const line of lines) {
    const pm = line.match(preampRegex);
    if (pm) explicitPreamp = parseFloat(pm[1]) || 0;
    const fm = line.match(filterRegex);
    if (fm) {
      filters.push({
        type: fm[1].toUpperCase(),
        fc: parseFloat(fm[2]),
        gainDb: parseFloat(fm[3]),
        q: fm[4] ? parseFloat(fm[4]) : 0.707
      });
    }
  }

  if (filters.length > 0) {
    return buildPresetFromApoFilters(filters, explicitPreamp, suggestedName);
  }

  const fallback = parseFreqPairs(trimmed);
  if (fallback.length >= 5) {
    return buildPresetFromPoints(fallback, suggestedName);
  }

  throw new Error("Unrecognized AutoEQ format. Expected 'GraphicEQ:' or Parametric APO filters.");
}

function parseFreqPairs(payload) {
  const map = new Map();
  for (const seg of payload.split(/[;\n]/)) {
    const tokens = seg.trim().split(/[\s,]+/).filter(Boolean);
    if (tokens.length < 2) continue;
    const freqHz = Number(tokens[0]);
    const gainDb = Number(tokens[1]);
    if (Number.isFinite(freqHz) && Number.isFinite(gainDb) && freqHz >= 10 && freqHz <= 24000 && gainDb >= -40 && gainDb <= 40) {
      map.set(freqHz, gainDb);
    }
  }
  return Array.from(map.entries())
    .map(([freqHz, gainDb]) => ({ freqHz, gainDb }))
    .sort((a, b) => a.freqHz - b.freqHz);
}

function interpolateLogFreq(points, targetHz) {
  if (targetHz <= points[0].freqHz) return points[0].gainDb;
  if (targetHz >= points[points.length - 1].freqHz) return points[points.length - 1].gainDb;
  const targetLn = Math.log(targetHz);
  for (let i = 0; i < points.length - 1; i++) {
    const l = points[i];
    const r = points[i + 1];
    if (targetHz >= l.freqHz && targetHz <= r.freqHz) {
      const span = Math.max(Math.log(r.freqHz) - Math.log(l.freqHz), 1e-9);
      const t = Math.max(0, Math.min(1, (targetLn - Math.log(l.freqHz)) / span));
      return l.gainDb + t * (r.gainDb - l.gainDb);
    }
  }
  return 0;
}

function buildPresetFromPoints(points, suggestedName) {
  const gains = points.map((p) => p.gainDb);
  const maxGain = Math.max(...gains);
  const minGain = Math.min(...gains);
  let offset = 0;
  if (maxGain <= 0.2 && minGain < -6.0) {
    const mids = points.filter((p) => p.freqHz >= 100 && p.freqHz <= 6000);
    const avg = mids.length > 0
      ? mids.reduce((acc, p) => acc + p.gainDb, 0) / mids.length
      : (maxGain + minGain) / 2;
    offset = -avg;
  }

  const bands = ISO_FREQUENCIES.map((frequencyHz, index) => {
    const raw = interpolateLogFreq(points, frequencyHz) + offset;
    return {
      index,
      frequencyHz,
      gainDb: Math.round(Math.max(-12, Math.min(12, raw)) * 10) / 10,
      qFactor: points.length > 20 ? 1.41 : 1.35,
      enabled: true
    };
  });

  const cleanName = String(suggestedName || "AutoEQ Import").replace(/\.(txt|eqpro|json)$/i, "").trim() || "AutoEQ Import";
  const randomSuffix = Math.random().toString(16).slice(2, 10);
  return {
    id: `custom_${randomSuffix}`,
    name: cleanName,
    subtitle: `Imported from ${points.length}-band AutoEQ GraphicEQ profile`,
    category: "Imported",
    isBuiltIn: false,
    bands,
    preampDb: 0,
    autoPreamp: true,
    bassBoostPercent: 0,
    virtualizerPercent: 0,
    limiterEnabled: true,
    stageMode: "POST_EQ_ONLY"
  };
}

function evaluateApoFilterDb(filter, evalHz) {
  if (Math.abs(filter.gainDb) < 0.01) return 0;
  const fs = 48000;
  const A = Math.pow(10, filter.gainDb / 40);
  const w0 = (2 * Math.PI * Math.max(20, Math.min(20000, filter.fc))) / fs;
  const cosW0 = Math.cos(w0);
  const sinW0 = Math.sin(w0);
  const q = Math.max(0.2, Math.min(10, filter.q));
  const alpha = sinW0 / (2 * q);

  let b0, b1, b2, a0, a1, a2;
  if (filter.type === "LSC" || filter.type === "LS") {
    const twoSqrt = 2 * Math.sqrt(A) * alpha;
    b0 = A * ((A + 1) - (A - 1) * cosW0 + twoSqrt);
    b1 = 2 * A * ((A - 1) - (A + 1) * cosW0);
    b2 = A * ((A + 1) - (A - 1) * cosW0 - twoSqrt);
    a0 = (A + 1) + (A - 1) * cosW0 + twoSqrt;
    a1 = -2 * ((A - 1) + (A + 1) * cosW0);
    a2 = (A + 1) + (A - 1) * cosW0 - twoSqrt;
  } else if (filter.type === "HSC" || filter.type === "HS") {
    const twoSqrt = 2 * Math.sqrt(A) * alpha;
    b0 = A * ((A + 1) + (A - 1) * cosW0 + twoSqrt);
    b1 = -2 * A * ((A - 1) + (A + 1) * cosW0);
    b2 = A * ((A + 1) + (A - 1) * cosW0 - twoSqrt);
    a0 = (A + 1) - (A - 1) * cosW0 + twoSqrt;
    a1 = 2 * ((A - 1) - (A + 1) * cosW0);
    a2 = (A + 1) - (A - 1) * cosW0 - twoSqrt;
  } else {
    b0 = 1 + alpha * A;
    b1 = -2 * cosW0;
    b2 = 1 - alpha * A;
    a0 = 1 + alpha / A;
    a1 = -2 * cosW0;
    a2 = 1 - alpha / A;
  }

  return evalSectionMagnitudeDb(
    { b0: b0 / a0, b1: b1 / a0, b2: b2 / a0, a1: a1 / a0, a2: a2 / a0 },
    evalHz,
    fs
  );
}

function buildPresetFromApoFilters(filters, explicitPreamp, suggestedName) {
  const bands = ISO_FREQUENCIES.map((frequencyHz, index) => {
    let sumDb = 0;
    for (const f of filters) sumDb += evaluateApoFilterDb(f, frequencyHz);
    let nearestPeak = null;
    let bestDist = Infinity;
    for (const f of filters) {
      if (f.type === "PK" || f.type === "PEQ") {
        const d = Math.abs(Math.log(f.fc) - Math.log(frequencyHz));
        if (d < bestDist) {
          bestDist = d;
          nearestPeak = f;
        }
      }
    }
    const tunedQ = nearestPeak && bestDist < 0.25
      ? Math.max(0.5, Math.min(4.0, nearestPeak.q))
      : DEFAULT_Q;

    return {
      index,
      frequencyHz,
      gainDb: Math.round(Math.max(-12, Math.min(12, sumDb)) * 10) / 10,
      qFactor: Math.round(tunedQ * 100) / 100,
      enabled: true
    };
  });

  const cleanName = String(suggestedName || "AutoEQ Parametric").replace(/\.(txt|eqpro|json)$/i, "").trim() || "AutoEQ Parametric";
  const randomSuffix = Math.random().toString(16).slice(2, 10);
  return {
    id: `custom_${randomSuffix}`,
    name: cleanName,
    subtitle: `Imported from ${filters.length}-filter Parametric AutoEQ profile`,
    category: "Imported",
    isBuiltIn: false,
    bands,
    preampDb: explicitPreamp < 0 ? 0 : Math.max(-15, Math.min(15, explicitPreamp)),
    autoPreamp: true,
    bassBoostPercent: 0,
    virtualizerPercent: 0,
    limiterEnabled: true,
    stageMode: "POST_EQ_ONLY"
  };
}

export function exportGraphicEqText(preset) {
  const pairs = (preset.bands || []).map((b, idx) => {
    const f = Math.round(b.frequencyHz || ISO_FREQUENCIES[idx]);
    const g = Number(b.gainDb || 0).toFixed(1);
    return `${f} ${g}`;
  });
  return `GraphicEQ: ${pairs.join("; ")}\n`;
}

function toBase64UrlUtf8(str) {
  if (typeof Buffer !== "undefined") {
    return Buffer.from(str, "utf8")
      .toString("base64")
      .replace(/\+/g, "-")
      .replace(/\//g, "_")
      .replace(/=+$/g, "");
  }
  const utf8Bytes = new TextEncoder().encode(str);
  let binary = "";
  for (const byte of utf8Bytes) binary += String.fromCharCode(byte);
  return btoa(binary).replace(/\+/g, "-").replace(/\//g, "_").replace(/=+$/g, "");
}

function fromBase64UrlUtf8(token) {
  let std = String(token || "").trim().replace(/-/g, "+").replace(/_/g, "/");
  const rem = std.length % 4;
  if (rem > 0) std += "=".repeat(4 - rem);
  if (typeof Buffer !== "undefined") {
    return Buffer.from(std, "base64").toString("utf8");
  }
  const binary = atob(std);
  const bytes = new Uint8Array(binary.length);
  for (let i = 0; i < binary.length; i++) bytes[i] = binary.charCodeAt(i);
  return new TextDecoder().decode(bytes);
}

export function encodePresetToEqProJson(preset) {
  const clean = sanitizePresetObject({
    ...preset,
    category: "Custom",
    isBuiltIn: false
  }, preset?.name || "Equiliser Preset");
  const payload = {
    format: "equiliser_pro_preset",
    version: APP_BUILD_VERSION,
    appVersion: APP_VERSION_LABEL,
    exportedAtEpochMs: Date.now(),
    preset: clean
  };
  return JSON.stringify(payload, null, 2);
}

export function encodePresetToShareLink(preset) {
  const clean = sanitizePresetObject({
    ...preset,
    category: "Custom",
    isBuiltIn: false
  }, preset?.name || "Equiliser Preset");
  const compact = JSON.stringify({
    format: "equiliser_pro_preset",
    version: APP_BUILD_VERSION,
    exportedAtEpochMs: Date.now(),
    preset: clean
  });
  return `eqpro://preset?data=${toBase64UrlUtf8(compact)}`;
}

export function parseIncomingPresetOrBackup(rawInput, fallbackName = "Imported Preset") {
  const trimmed = String(rawInput || "").trim();
  if (!trimmed) {
    throw new Error("Empty .eqpro or share code");
  }

  let jsonCandidate = null;
  const linkMatch = trimmed.match(/eqpro:\/\/preset\?data=([A-Za-z0-9_-]+=*)/i);
  const codeMatch = trimmed.match(/^EQPRO1:([A-Za-z0-9_-]+=*)$/i);
  if (linkMatch) {
    jsonCandidate = fromBase64UrlUtf8(linkMatch[1]);
  } else if (codeMatch) {
    jsonCandidate = fromBase64UrlUtf8(codeMatch[1]);
  } else if (!trimmed.startsWith("{") && !/\s/.test(trimmed) && trimmed.length > 32) {
    try {
      const dec = fromBase64UrlUtf8(trimmed);
      if (dec.trim().startsWith("{")) jsonCandidate = dec;
    } catch {
      // fall through
    }
  } else if (trimmed.startsWith("{")) {
    jsonCandidate = trimmed;
  }

  if (jsonCandidate) {
    const parsed = JSON.parse(jsonCandidate);
    if (!parsed || typeof parsed !== "object") {
      throw new Error("Malformed JSON in .eqpro payload");
    }
    if (parsed.preset && typeof parsed.preset === "object") {
      const p = sanitizePresetObject(
        { ...parsed.preset, id: `custom_${Math.random().toString(16).slice(2, 10)}` },
        fallbackName
      );
      return { kind: "preset", preset: p };
    }
    if (parsed.currentConfig || Array.isArray(parsed.customPresets) || parsed.siteProfileMemory) {
      return { kind: "backup", backup: parsed };
    }
    if (Array.isArray(parsed.bands)) {
      const p = sanitizePresetObject(
        { ...parsed, id: `custom_${Math.random().toString(16).slice(2, 10)}` },
        fallbackName
      );
      return { kind: "preset", preset: p };
    }
    throw new Error("Unrecognized .eqpro JSON structure");
  }

  const autoPreset = parseAutoEqText(trimmed, fallbackName);
  return { kind: "preset", preset: sanitizePresetObject(autoPreset, fallbackName) };
}

export function createBackupPayload(config) {
  const clean = sanitizeConfig(config);
  return {
    version: APP_BUILD_VERSION,
    appVersion: APP_VERSION_LABEL,
    exportedAtEpochMs: Date.now(),
    activePresetId: clean.activePresetId,
    autoDeviceSwitch: clean.autoDeviceSwitch,
    autoGenrePresetMode: clean.autoGenrePresetMode,
    autoCallClarityEnabled: clean.autoCallClarityEnabled,
    devicePresetMap: clean.devicePresetMap,
    siteProfileMemory: clean.siteProfileMemory,
    customPresets: clean.customPresets,
    currentConfig: clean
  };
}

export function mergeBackupPayload(currentConfig, rawJsonString) {
  const parsed = typeof rawJsonString === "string" ? JSON.parse(rawJsonString) : rawJsonString;
  if (!parsed || typeof parsed !== "object") {
    throw new Error("Invalid JSON backup payload");
  }
  const incomingPresets = Array.isArray(parsed.customPresets) ? parsed.customPresets : [];
  const base = parsed.currentConfig ? sanitizeConfig(parsed.currentConfig) : sanitizeConfig(currentConfig);
  const existingIds = new Set((base.customPresets || []).map((p) => p.id));
  for (const p of incomingPresets) {
    if (p && p.id && !existingIds.has(p.id)) {
      base.customPresets.push(sanitizePresetObject(p));
      existingIds.add(p.id);
    }
  }
  if (parsed.devicePresetMap && typeof parsed.devicePresetMap === "object") {
    base.devicePresetMap = { ...base.devicePresetMap, ...parsed.devicePresetMap };
  }
  if (parsed.siteProfileMemory && typeof parsed.siteProfileMemory === "object") {
    base.siteProfileMemory = { ...base.siteProfileMemory, ...parsed.siteProfileMemory };
  }
  return sanitizeConfig(base);
}

const PRE_EQ_FFT_LEN = 1024;
const HANN_WINDOW = (() => {
  const w = new Float64Array(PRE_EQ_FFT_LEN);
  for (let i = 0; i < PRE_EQ_FFT_LEN; i++) {
    w[i] = 0.5 * (1 - Math.cos((2 * Math.PI * i) / (PRE_EQ_FFT_LEN - 1)));
  }
  return w;
})();

function radix2Fft(re, im) {
  const n = re.length;
  let j = 0;
  for (let i = 1; i < n; i++) {
    let bit = n >> 1;
    for (; j & bit; bit >>= 1) {
      j ^= bit;
    }
    j ^= bit;
    if (i < j) {
      const tr = re[i];
      re[i] = re[j];
      re[j] = tr;
      const ti = im[i];
      im[i] = im[j];
      im[j] = ti;
    }
  }
  for (let len = 2; len <= n; len <<= 1) {
    const halfLen = len >> 1;
    const angle = (-2 * Math.PI) / len;
    const wLenRe = Math.cos(angle);
    const wLenIm = Math.sin(angle);
    for (let i = 0; i < n; i += len) {
      let wRe = 1;
      let wIm = 0;
      for (let k = 0; k < halfLen; k++) {
        const uRe = re[i + k];
        const uIm = im[i + k];
        const vRe = re[i + k + halfLen] * wRe - im[i + k + halfLen] * wIm;
        const vIm = re[i + k + halfLen] * wIm + im[i + k + halfLen] * wRe;
        re[i + k] = uRe + vRe;
        im[i + k] = uIm + vIm;
        re[i + k + halfLen] = uRe - vRe;
        im[i + k + halfLen] = uIm - vIm;
        const nextWRe = wRe * wLenRe - wIm * wLenIm;
        wIm = wRe * wLenIm + wIm * wLenRe;
        wRe = nextWRe;
      }
    }
  }
}

function clamp01(v) {
  return v < 0 ? 0 : (v > 1 ? 1 : v);
}

/**
 * Calibrated 5-band Pre-EQ perceptual feature extractor (<105 Hz 2-pole LP + octave-normalized bands).
 */
export function extractPreEqFeaturesFromPcm(samples, sampleRate = 48000) {
  const inactive = {
    sub: 0.2,
    midBass: 0.2,
    vocal: 0.2,
    presence: 0.2,
    air: 0.2,
    rms: 0.0,
    crest: 0.0,
    centroid: 0.4,
    isActive: false
  };
  if (!samples || samples.length === 0) return inactive;

  const sr = Number(sampleRate) > 0 ? Number(sampleRate) : 48000;
  const n = PRE_EQ_FFT_LEN;
  const startOffset = samples.length > n ? samples.length - n : 0;
  const copyLen = Math.min(n, samples.length);

  const subCutoffAlpha = 1.0 - Math.exp((-2.0 * Math.PI * 105.0) / sr);
  let lp1 = 0.0;
  let lp2 = 0.0;
  let subSumSq = 0.0;
  let sumSq = 0.0;
  let peak = 0.0;
  const warmupSamples = 64;

  const re = new Float64Array(n);
  const im = new Float64Array(n);

  for (let i = 0; i < n; i++) {
    const s = i < copyLen ? (Number(samples[startOffset + i]) || 0) : 0;
    const absS = Math.abs(s);
    if (absS > peak) peak = absS;
    sumSq += s * s;

    lp1 += subCutoffAlpha * (s - lp1);
    lp2 += subCutoffAlpha * (lp1 - lp2);
    if (i >= warmupSamples) {
      subSumSq += lp2 * lp2;
    }
    re[i] = s * HANN_WINDOW[i];
  }

  const rms = Math.sqrt(sumSq / n);
  if (rms < 0.0004) return inactive;

  const subRms = Math.sqrt(subSumSq / (n - warmupSamples));
  radix2Fft(re, im);

  const half = n >> 1;
  const binHz = sr / n;
  let pMid = 0;
  let pVoc = 0;
  let pPre = 0;
  let pAir = 0;
  let weightedFreqSum = 0;
  let totalWeight = 0;

  for (let k = 1; k < half; k++) {
    const freq = k * binHz;
    if (freq > 16000.0) continue;
    const mag = Math.hypot(re[k], im[k]) / n;
    const power = mag * mag;

    weightedFreqSum += Math.log2(Math.max(freq, 40.0) / 40.0) * power;
    totalWeight += power;

    if (freq >= 120.0 && freq < 310.0) {
      pMid += power;
    } else if (freq >= 310.0 && freq < 2400.0) {
      pVoc += power;
    } else if (freq >= 2400.0 && freq < 6000.0) {
      pPre += power;
    } else if (freq >= 6000.0) {
      pAir += power;
    }
  }

  const bSub = subRms * 0.45;
  const bMid = Math.sqrt(Math.max(pMid, 0.0)) * 0.72;
  const bVoc = Math.sqrt(Math.max(pVoc, 0.0)) * 1.05;
  const bPre = Math.sqrt(Math.max(pPre, 0.0)) * 2.20;
  const bAir = Math.sqrt(Math.max(pAir, 0.0)) * 2.85;
  const sumBands = bSub + bMid + bVoc + bPre + bAir;

  if (sumBands <= 0.00008) return inactive;

  const normCentroid = totalWeight > 0 ? clamp01((weightedFreqSum / totalWeight) / 8.64) : 0.45;
  const normRms = clamp01(rms * 3.8);
  const crestRaw = rms > 0.001 ? peak / rms : 1.0;
  const normCrest = clamp01((crestRaw - 1.4) / 4.2);

  return {
    sub: bSub / sumBands,
    midBass: bMid / sumBands,
    vocal: bVoc / sumBands,
    presence: bPre / sumBands,
    air: bAir / sumBands,
    rms: normRms,
    crest: normCrest,
    centroid: normCentroid,
    isActive: true
  };
}

const AUTO_GENRE_PROTOTYPES = [
  { id: "sub_bass_cannon_808",       sub: 0.46, midBass: 0.24, vocal: 0.12, presence: 0.10, air: 0.08, rms: 0.55, crest: 0.55 },
  { id: "punchy_club_edm",           sub: 0.32, midBass: 0.20, vocal: 0.14, presence: 0.16, air: 0.18, rms: 0.60, crest: 0.50 },
  { id: "rock_metal_clarity",        sub: 0.10, midBass: 0.22, vocal: 0.20, presence: 0.30, air: 0.18, rms: 0.62, crest: 0.48 },
  { id: "podcast_clear_speech",      sub: 0.05, midBass: 0.14, vocal: 0.54, presence: 0.22, air: 0.05, rms: 0.35, crest: 0.32 },
  { id: "acoustic_ghazal_unplugged", sub: 0.06, midBass: 0.15, vocal: 0.26, presence: 0.24, air: 0.29, rms: 0.34, crest: 0.30 },
  { id: "bollywood_hindi_vocals",    sub: 0.12, midBass: 0.18, vocal: 0.30, presence: 0.27, air: 0.13, rms: 0.48, crest: 0.35 },
  { id: "lofi_chill_fletcher",       sub: 0.20, midBass: 0.34, vocal: 0.28, presence: 0.12, air: 0.06, rms: 0.22, crest: 0.24 },
  { id: "dolby_cinema_pro",          sub: 0.22, midBass: 0.18, vocal: 0.22, presence: 0.19, air: 0.19, rms: 0.45, crest: 0.42 }
];

export function classifyAudioRatiosToPresetId(
  { sub, midBass, vocal, presence, air, rms = 0.45, crest = 0.38 },
  activePresetId = null,
  tabContext = null
) {
  if (tabContext && tabContext.kind === "web_call") {
    return "call_voice_clarity";
  }

  let bestId = "m4_air_speakers_master";
  let bestScore = -Infinity;
  for (const p of AUTO_GENRE_PROTOTYPES) {
    const dSub = sub - p.sub;
    const dMid = midBass - p.midBass;
    const dVoc = vocal - p.vocal;
    const dPre = presence - p.presence;
    const dAir = air - p.air;
    const dRms = rms - p.rms;
    const dCrest = crest - p.crest;
    const d2 =
      2.2 * dSub * dSub +
      1.4 * dMid * dMid +
      1.8 * dVoc * dVoc +
      1.8 * dPre * dPre +
      1.6 * dAir * dAir +
      0.35 * dRms * dRms +
      0.35 * dCrest * dCrest;
    let score = -d2;
    if (activePresetId && p.id === activePresetId) {
      score += 0.004;
    }
    if (tabContext?.kind === "speech_podcast" && p.id === "podcast_clear_speech") {
      score += 0.08;
    } else if (tabContext?.kind === "streaming_cinema" && p.id === "dolby_cinema_pro") {
      score += 0.04;
    }
    if (score > bestScore) {
      bestScore = score;
      bestId = p.id;
    }
  }
  return bestId;
}

export class SmartAutoPresetTracker {
  constructor({ emaAlpha = 0.36 } = {}) {
    this.emaAlpha = emaAlpha;
    this.debounceMs = SMART_AUTO_DEBOUNCE_MS;
    this.reset();
  }

  reset() {
    this.initialized = false;
    this.isStandby = true;
    this.ema = { sub: 0.2, midBass: 0.2, vocal: 0.2, presence: 0.2, air: 0.2, rms: 0.0, crest: 0.0, centroid: 0.4 };
    this.pendingPresetId = null;
    this.pendingVotes = 0;
    this.pendingSinceMs = null;
  }

  evaluate(input, currentPresetId, options = {}) {
    const tabContext = options.tabContext || null;
    const optionNowMs = Number(options.nowMs);
    const nowMs = Number.isFinite(optionNowMs) ? optionNowMs : Date.now();
    if (tabContext && tabContext.kind === "web_call") {
      if (currentPresetId === "call_voice_clarity") {
        this.pendingPresetId = null;
        this.pendingVotes = 0;
        this.pendingSinceMs = null;
        this.isStandby = false;
        return null;
      }
      if (this.pendingPresetId !== "call_voice_clarity") {
        this.pendingPresetId = "call_voice_clarity";
        this.pendingVotes = 1;
        this.pendingSinceMs = nowMs;
      }
      if (nowMs - this.pendingSinceMs >= this.debounceMs) {
        this.pendingPresetId = null;
        this.pendingVotes = 0;
        this.pendingSinceMs = null;
        this.isStandby = false;
        return "call_voice_clarity";
      }
      this.isStandby = false;
      return null;
    }

    if (!input) {
      this.pendingPresetId = null;
      this.pendingVotes = 0;
      this.pendingSinceMs = null;
      this.isStandby = true;
      return null;
    }

    const features = input.pcm
      ? extractPreEqFeaturesFromPcm(input.pcm, input.sampleRate || 48000)
      : input;

    if (!features || !features.isActive) {
      this.pendingPresetId = null;
      this.pendingVotes = 0;
      this.pendingSinceMs = null;
      this.isStandby = true;
      return null;
    }

    if (!this.initialized) {
      this.ema = {
        sub: features.sub,
        midBass: features.midBass,
        vocal: features.vocal,
        presence: features.presence,
        air: features.air,
        rms: features.rms,
        crest: features.crest,
        centroid: features.centroid ?? 0.45
      };
      this.initialized = true;
    } else {
      const a = this.emaAlpha;
      this.ema.sub += a * (features.sub - this.ema.sub);
      this.ema.midBass += a * (features.midBass - this.ema.midBass);
      this.ema.vocal += a * (features.vocal - this.ema.vocal);
      this.ema.presence += a * (features.presence - this.ema.presence);
      this.ema.air += a * (features.air - this.ema.air);
      this.ema.rms += a * (features.rms - this.ema.rms);
      this.ema.crest += a * (features.crest - this.ema.crest);
      if (features.centroid !== undefined) {
        this.ema.centroid += a * (features.centroid - this.ema.centroid);
      }
    }

    const targetId = classifyAudioRatiosToPresetId(this.ema, currentPresetId, tabContext);
    if (targetId === currentPresetId) {
      this.pendingPresetId = null;
      this.pendingVotes = 0;
      this.pendingSinceMs = null;
      this.isStandby = false;
      return null;
    }

    if (this.pendingPresetId === targetId) {
      this.pendingVotes += 1;
    } else {
      this.pendingPresetId = targetId;
      this.pendingVotes = 1;
      this.pendingSinceMs = nowMs;
    }

    const requiredVotes = (this.isStandby || options.isStandby) ? 1 : 2;
    if (this.pendingVotes >= requiredVotes && nowMs - this.pendingSinceMs >= this.debounceMs) {
      this.pendingPresetId = null;
      this.pendingVotes = 0;
      this.pendingSinceMs = null;
      this.isStandby = false;
      return targetId;
    }
    return null;
  }
}

export {
  CALIBRATION_ISO_FREQUENCIES_HZ,
  AUDIOGRAM_TEST_FREQUENCIES_HZ,
  TARGET_CURVE_ANCHORS,
  computeTargetCurveMorph,
  evaluateTargetCurveMorphAtHz,
  ReferenceTrackMatchEqEngine,
  interpolate6BandAudiogramTo10Iso,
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
  resolveHardwareSampleRateLock
};

