export const APP_VERSION_SEMVER = "1.0.4";
export const APP_BUILD_VERSION = 5;
export const APP_VERSION_LABEL = "Version 1.0.4";

export const CROSSFADE_DURATION_MS = 450;
export const AUTO_MODE_STABILITY_DEBOUNCE_MS = 3000;
export const SILENCE_AUTO_SUSPEND_MS = 15 * 60 * 1000;
export const SLEEP_FADEOUT_DURATION_MS = 15 * 1000;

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
  speaker: "speaker_unified",
  speaker_default: "speaker_unified",
  home_theater_soundbar: "speaker_home_theater",
  party_speaker_large_dj: "speaker_party",
  speaker_party_large_dj: "speaker_party",
  small_speaker_clarity: "speaker_small_clarity",
  bollywood: "bollywood_hindi_vocals",
  rock: "rock_metal_clarity",
  pop: "pop_modern_radio",
  classical: "classical_orchestral_hall",
  hip_hop: "hip_hop_808_boom",
  hiphop: "hip_hop_808_boom",
  edm: "punchy_club_edm",
  gaming: "competitive_gaming_fps",
  gaming_footsteps: "competitive_gaming_fps",
  podcast: "podcast_clear_speech"
};

export const SIGNATURE_GENRE_SHORTCUTS = [
  { id: "bollywood_hindi_vocals", labelKey: "genre_bollywood", fallback: "Bollywood" },
  { id: "rock_metal_clarity", labelKey: "genre_rock", fallback: "Rock" },
  { id: "pop_modern_radio", labelKey: "genre_pop", fallback: "Pop" },
  { id: "classical_orchestral_hall", labelKey: "genre_classical", fallback: "Classical" },
  { id: "hip_hop_808_boom", labelKey: "genre_hiphop", fallback: "Hip-Hop" },
  { id: "punchy_club_edm", labelKey: "genre_edm", fallback: "EDM" },
  { id: "competitive_gaming_fps", labelKey: "genre_gaming", fallback: "Gaming (Footsteps)" },
  { id: "podcast_clear_speech", labelKey: "genre_podcast", fallback: "Podcast" }
];

export const BUILT_IN_PRESETS = [
  {
    id: "m4_air_speakers_master",
    name: "Laptop Studio Speakers Master",
    subtitle: "Calibrated for laptop & desktop speaker arrays: controlled 62 Hz warmth, -1.8 dB @ 250 Hz desk-reflection cut & holographic vocal clarity",
    category: "Speakers & Studio",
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
    id: "speaker_unified",
    name: "Speaker",
    subtitle: "Full-DSP all-round speaker profile: punchy bass boost, wide spatial soundstage, studio MBC dynamics & +2.0 dB safe makeup gain",
    category: "Speaker",
    isBuiltIn: true,
    bands: makeBands(
      [2.5, 4.0, 2.0, -1.0, -0.5, 0.5, 2.5, 3.0, 2.0, 1.8],
      [0.95, 1.08, 1.30, 1.65, 1.45, 1.30, 1.22, 1.28, 1.40, 0.95]
    ),
    preampDb: 0.0,
    autoPreamp: true,
    bassBoostPercent: 28,
    virtualizerPercent: 35,
    volumeBoostPercent: 126,
    mbcEnabled: true,
    limiterEnabled: true,
    subBassPunchPercent: 20,
    fidelityEnhancerPercent: 15,
    lowCutHz: 45,
    stageMode: "DUAL_PRE_POST"
  },
  {
    id: "speaker_home_theater",
    name: "Home Theater",
    subtitle: "Cinematic soundbar DSP: deep bass boost, 55% spatial width, studio MBC dynamics & +2.0 dB safe makeup gain",
    category: "Speaker",
    isBuiltIn: true,
    bands: makeBands([4.5, 5.5, 0, -2, -1.5, 0, 3.5, 4, 3, 2.5]),
    preampDb: 0.0,
    autoPreamp: true,
    bassBoostPercent: 35,
    virtualizerPercent: 55,
    volumeBoostPercent: 126,
    mbcEnabled: true,
    limiterEnabled: true,
    subBassPunchPercent: 25,
    fidelityEnhancerPercent: 18,
    lowCutHz: 30,
    stageMode: "DUAL_PRE_POST"
  },
  {
    id: "speaker_party",
    name: "Party Speaker",
    subtitle: "High-impact DJ speaker DSP: 45% bass boost, 35 Hz rumble guard, studio MBC punch & +2.5 dB safe makeup gain",
    category: "Speaker",
    isBuiltIn: true,
    bands: makeBands([0, 6.5, 6, 0, -3, 0, 0, 4, 5.5, 4.5]),
    preampDb: 0.0,
    autoPreamp: true,
    bassBoostPercent: 45,
    virtualizerPercent: 25,
    volumeBoostPercent: 133,
    mbcEnabled: true,
    limiterEnabled: true,
    subBassPunchPercent: 30,
    fidelityEnhancerPercent: 20,
    lowCutHz: 35,
    stageMode: "DUAL_PRE_POST"
  },
  {
    id: "speaker_small_clarity",
    name: "Small Speaker Clarity",
    subtitle: "70 Hz excursion guard with bass warmth, crisp speech presence, studio MBC & +2.5 dB loudness makeup",
    category: "Speaker",
    isBuiltIn: true,
    bands: makeBands([-10, -8, 3, 0, 0.5, 1, 4, 3.5, 1.5, 1]),
    preampDb: 0.0,
    autoPreamp: true,
    bassBoostPercent: 15,
    virtualizerPercent: 22,
    volumeBoostPercent: 133,
    mbcEnabled: true,
    limiterEnabled: true,
    subBassPunchPercent: 10,
    fidelityEnhancerPercent: 22,
    lowCutHz: 70,
    stageMode: "DUAL_PRE_POST"
  },
  {
    id: "harman_over_ear_2018",
    name: "Harman Over-Ear 2018 Reference",
    subtitle: "Gold-standard audiophile target for wired & studio headphones: clean sub-bass shelf, zero 250 Hz mud & silky highs",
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
    subtitle: "Balanced vocal-forward clarity, tight controlled punch & effortless top-octave air on Windows Bluetooth",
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
    id: "punchy_club_edm",
    name: "EDM (Festival Drop & Wide Synth)",
    subtitle: "Visceral 62 Hz chest slam, clean vocal drop, sparkling 8–16 kHz hi-hats & wide festival stereo",
    category: "Genre & Vocal",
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
    id: "bollywood_hindi_vocals",
    name: "Bollywood (Lush Vocals & Tabla)",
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
    id: "competitive_gaming_fps",
    name: "Gaming (Footsteps & Directional)",
    subtitle: "Tames booming 62–125 Hz explosions & sharpens 2–8 kHz footsteps, reloads & spatial cues",
    category: "Gaming & Podcast",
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
    id: "gaming_immersive_rpg",
    name: "Gaming RPG (3D Open-World Spatial)",
    subtitle: "Cinematic sub-bass weight paired with wide 3D binaural staging & clear character dialogue",
    category: "Gaming & Podcast",
    isBuiltIn: true,
    bands: makeBands(
      [4.2, 3.2, -1.0, -1.6, 0.4, 1.8, 3.2, 3.4, 2.8, 2.6],
      [0.90, 1.10, 1.45, 1.65, 1.40, 1.25, 1.20, 1.25, 1.35, 0.95]
    ),
    preampDb: 0.0,
    autoPreamp: true,
    bassBoostPercent: 20,
    virtualizerPercent: 56,
    limiterEnabled: true,
    stageMode: "DUAL_PRE_POST"
  },
  {
    id: "gaming_esports_battle_royale",
    name: "Gaming (Battle Royale Pro)",
    subtitle: "Hyper-focused 1.5–4 kHz footsteps & gunshot azimuth for BGMI/CODM with tamed grenade boom",
    category: "Gaming & Podcast",
    isBuiltIn: true,
    bands: makeBands(
      [-4.0, -4.5, -2.8, -1.0, 1.2, 3.4, 4.8, 4.5, 3.6, 2.0],
      [0.95, 1.25, 1.40, 1.50, 1.35, 1.20, 1.15, 1.20, 1.28, 1.10]
    ),
    preampDb: 0.5,
    autoPreamp: true,
    bassBoostPercent: 0,
    virtualizerPercent: 72,
    limiterEnabled: true,
    stageMode: "POST_EQ_ONLY"
  },
  {
    id: "podcast_clear_speech",
    name: "Podcast (Crisp Vocal Clarity)",
    subtitle: "Cuts 31–125 Hz AC/traffic rumble and elevates 2–4 kHz consonant intelligibility",
    category: "Gaming & Podcast",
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
    id: "audiobook_warm_voice",
    name: "Audiobook & Talk (Warm Broadcast)",
    subtitle: "Smooth FM-broadcast chest warmth at 125 Hz, crisp diction & de-essed 8 kHz for long-session comfort",
    category: "Gaming & Podcast",
    isBuiltIn: true,
    bands: makeBands(
      [-5.0, -2.5, 1.2, 0.4, 1.0, 2.4, 3.2, 2.4, -1.6, -1.2],
      [0.88, 1.10, 1.30, 1.45, 1.35, 1.25, 1.20, 1.35, 2.10, 1.15]
    ),
    preampDb: 0.5,
    autoPreamp: true,
    bassBoostPercent: 0,
    virtualizerPercent: 0,
    limiterEnabled: true,
    stageMode: "POST_EQ_ONLY"
  },
  {
    id: "studio_flat",
    name: "Studio Flat Reference (0.0 dB)",
    subtitle: "Pure uncolored 0.0 dB bit-accurate reference path with active -0.5 dBFS Volume Guard limiter",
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
    name: "Call Clarity & Voice Boost",
    subtitle: "HD Voice call tuning: 100 Hz low-cut rumble removal, crisp 1–4 kHz speech presence & zero heavy bass/reverb",
    category: "Voice & Calls",
    isBuiltIn: true,
    bands: makeBands(
      [-8.5, -6.5, -3.5, -1.2, 1.0, 3.2, 4.6, 4.2, 1.0, -2.0],
      [0.85, 1.05, 1.35, 1.55, 1.35, 1.18, 1.15, 1.25, 1.65, 1.10]
    ),
    preampDb: 0.5,
    autoPreamp: true,
    bassBoostPercent: 0,
    virtualizerPercent: 0,
    volumeBoostPercent: 100,
    mbcEnabled: true,
    limiterEnabled: true,
    subBassPunchPercent: 0,
    fidelityEnhancerPercent: 0,
    lowCutHz: 100,
    stageMode: "PRE_EQ_ONLY"
  }
];

export const BACKGROUND_THEMES = [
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
  const found = BACKGROUND_THEMES.find((t) => t.key === key) || BACKGROUND_THEMES[1];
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
  if (!id || typeof id !== "string") return "harman_over_ear_2018";
  return LEGACY_PRESET_ALIASES[id] || id;
}

export function defaultConfig() {
  const defPreset = BUILT_IN_PRESETS.find((p) => p.id === "harman_over_ear_2018") || BUILT_IN_PRESETS[0];
  return {
    dspEnabled: true,
    attachGlobalMix: true,
    activePresetId: defPreset.id,
    isModifiedFromPreset: false,
    bands: defPreset.bands.map((b) => ({ ...b })),
    preampDb: defPreset.preampDb,
    autoPreamp: true,
    lowCutHz: defPreset.lowCutHz || 0,
    bassBoostPercent: defPreset.bassBoostPercent,
    virtualizerPercent: defPreset.virtualizerPercent,
    orbit3dEnabled: false,
    orbit3dSpeedHz: 0.14,
    orbit3dDepthPercent: 80,
    stereoBalance: 0,
    binaural3dEnabled: false,
    binauralRoomSizePercent: 40,
    binauralSurroundIntensityPercent: 60,
    subBassPunchPercent: defPreset.subBassPunchPercent ?? 0,
    fidelityEnhancerPercent: defPreset.fidelityEnhancerPercent ?? 0,
    nightModeEnabled: false,
    karaokeEnabled: false,
    karaokeVocalCutPercent: 75,
    volumeBoostPercent: defPreset.volumeBoostPercent ?? 100,
    volumeBoostWarningAccepted: false,
    autoEqProfileId: null,
    limiterEnabled: true,
    mbcEnabled: defPreset.mbcEnabled !== false,
    stageMode: defPreset.stageMode,
    permanentBackgroundMode: true,
    ultraLowBatteryMode: true,
    stealthNotificationMode: true,
    backgroundTheme: "FROSTED_TRANSLUCENT_GLASS",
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
    devicePresetMap: {
      SPEAKER: "speaker_unified",
      WIRED_HEADPHONES: "harman_over_ear_2018",
      BLUETOOTH: "airpods_pro_2_adaptive",
      USB_DAC: "crinacle_ief_sub"
    },
    deviceProfileMemory: {},
    siteProfileMemory: {},
    customPresets: []
  };
}

export function sanitizePresetObject(raw, fallbackName = "Custom Preset") {
  const src = raw && typeof raw === "object" ? raw : {};
  const cleanName = String(src.name || fallbackName).trim().slice(0, 64) || fallbackName;
  const cleanSub = String(src.subtitle || "Custom 10-band parametric DSP curve").trim().slice(0, 140);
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
    bassBoostPercent: Math.max(0, Math.min(100, Number(src.bassBoostPercent) || 0)),
    virtualizerPercent: Math.max(0, Math.min(100, Number(src.virtualizerPercent) || 0)),
    volumeBoostPercent: Math.max(100, Math.min(200, Math.round(Number(src.volumeBoostPercent) || 100))),
    mbcEnabled: src.mbcEnabled !== false,
    limiterEnabled: src.limiterEnabled !== false,
    subBassPunchPercent: Math.max(0, Math.min(100, Number(src.subBassPunchPercent) || 0)),
    fidelityEnhancerPercent: Math.max(0, Math.min(100, Number(src.fidelityEnhancerPercent) || 0)),
    lowCutHz: Math.max(0, Math.min(200, Number(src.lowCutHz) || 0)),
    stageMode: validStages.has(src.stageMode) ? src.stageMode : "DUAL_PRE_POST"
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

  return {
    ...base,
    ...raw,
    activePresetId: resolveCanonicalPresetId(raw.activePresetId),
    backgroundTheme: validTheme,
    permanentBackgroundMode: raw.permanentBackgroundMode !== undefined ? Boolean(raw.permanentBackgroundMode) : true,
    ultraLowBatteryMode: raw.ultraLowBatteryMode !== undefined ? Boolean(raw.ultraLowBatteryMode) : true,
    autoGenrePresetMode: Boolean(raw.autoGenrePresetMode),
    bands,
    preampDb: Math.max(-15, Math.min(15, Number(raw.preampDb) || 0)),
    lowCutHz: Math.max(0, Math.min(200, Number(raw.lowCutHz) || 0)),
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
    karaokeVocalCutPercent: Math.max(0, Math.min(100, raw.karaokeVocalCutPercent !== undefined ? Number(raw.karaokeVocalCutPercent) : 75)),
    volumeBoostWarningAccepted: volumeWarningAccepted,
    volumeBoostPercent: effectiveBoost,
    limiterEnabled: effectiveBoost > 100 ? true : (raw.limiterEnabled !== false),
    autoEqProfileId: typeof raw.autoEqProfileId === "string" && raw.autoEqProfileId ? raw.autoEqProfileId : null,
    deviceProfileMemory: raw.deviceProfileMemory && typeof raw.deviceProfileMemory === "object" ? raw.deviceProfileMemory : {},
    siteProfileMemory: raw.siteProfileMemory && typeof raw.siteProfileMemory === "object" ? raw.siteProfileMemory : {},
    customPresets
  };
}

export const AUTOEQ_CATEGORIES = ["All", "TWS", "Over-Ear", "IEM", "Gaming", "In-Ear"];

function aq(id, brand, model, category, preampDb, bandGainsDb, bandQs = null) {
  return {
    id,
    brand,
    model,
    category,
    preampDb,
    bandGainsDb,
    bandQs: Array.isArray(bandQs) && bandQs.length === 10 ? bandQs : new Array(10).fill(DEFAULT_Q)
  };
}

// Exactly 50 calibrated Harman-target AutoEQ Headphone Profiles for Version 3
export const AUTOEQ_HEADPHONE_PROFILES = [
  // 1–6: Apple (6)
  aq("apple_airpods_pro_2", "Apple", "AirPods Pro 2 (USB-C / Lightning)", "TWS", -2.5, [1.8, 0.6, -1.4, -1.8, 0.2, 1.4, 2.2, 2.0, -1.2, 1.4], [0.95, 1.20, 1.40, 1.50, 1.40, 1.35, 1.25, 1.35, 1.95, 1.05]),
  aq("apple_airpods_pro_3", "Apple", "AirPods Pro 3 (H3 Adaptive)", "TWS", -2.2, [1.5, 0.4, -1.1, -1.4, 0.2, 1.2, 1.9, 1.8, -0.9, 1.2], [0.95, 1.20, 1.42, 1.52, 1.41, 1.35, 1.25, 1.35, 1.90, 1.05]),
  aq("apple_airpods_pro_1", "Apple", "AirPods Pro (1st Gen)", "TWS", -3.2, [3.2, 1.4, -1.2, -1.6, 0.5, 1.8, 2.6, 2.2, -1.6, 1.8], [0.90, 1.15, 1.35, 1.45, 1.40, 1.30, 1.25, 1.35, 1.90, 1.00]),
  aq("apple_airpods_max", "Apple", "AirPods Max", "Over-Ear", -3.6, [2.2, 0.8, -1.6, -1.4, 0.6, 1.6, 3.2, 3.4, -0.8, 2.0], [0.90, 1.15, 1.35, 1.45, 1.40, 1.30, 1.20, 1.25, 1.70, 1.00]),
  aq("apple_airpods_4", "Apple", "AirPods 4 (ANC)", "TWS", -3.0, [3.4, 1.6, -1.8, -1.2, 0.4, 1.2, 2.4, 2.1, -1.0, 1.5], [0.90, 1.15, 1.35, 1.50, 1.40, 1.35, 1.25, 1.35, 1.85, 1.00]),
  aq("apple_earpods", "Apple", "EarPods (USB-C / 3.5mm)", "In-Ear", -4.2, [4.6, 2.4, -1.4, -2.0, 0.8, 1.6, 2.8, 2.2, -1.4, 2.4], [0.85, 1.10, 1.35, 1.45, 1.40, 1.30, 1.25, 1.35, 1.80, 0.95]),

  // 7–12: Sony (6)
  aq("sony_wh1000xm5", "Sony", "WH-1000XM5", "Over-Ear", -4.5, [1.2, -1.8, -4.2, -3.4, 0.6, 2.2, 3.8, 3.4, -0.6, 2.6], [0.90, 1.10, 1.30, 1.40, 1.40, 1.30, 1.20, 1.30, 1.70, 1.00]),
  aq("sony_wh1000xm4", "Sony", "WH-1000XM4", "Over-Ear", -5.2, [0.6, -2.6, -5.0, -3.8, 0.8, 2.4, 4.2, 3.6, -1.0, 2.8], [0.90, 1.10, 1.25, 1.35, 1.40, 1.30, 1.20, 1.30, 1.80, 1.00]),
  aq("sony_wf1000xm5", "Sony", "WF-1000XM5", "TWS", -3.8, [1.8, -0.6, -2.8, -2.4, 0.5, 1.8, 3.2, 3.0, -1.2, 2.2], [0.95, 1.20, 1.35, 1.45, 1.40, 1.30, 1.25, 1.35, 1.90, 1.05]),
  aq("sony_wf1000xm4", "Sony", "WF-1000XM4", "TWS", -4.0, [1.4, -1.2, -3.2, -2.6, 0.4, 1.6, 3.6, 3.4, -0.8, 2.4], [0.95, 1.15, 1.30, 1.40, 1.40, 1.30, 1.20, 1.30, 1.80, 1.00]),
  aq("sony_linkbuds_s", "Sony", "LinkBuds S", "TWS", -3.4, [1.6, -0.8, -2.6, -2.2, 0.6, 1.8, 2.8, 2.4, -1.4, 1.8], [0.95, 1.20, 1.35, 1.45, 1.40, 1.30, 1.25, 1.35, 1.90, 1.05]),
  aq("sony_wh_ch720n", "Sony", "WH-CH720N", "Over-Ear", -4.4, [0.8, -2.0, -4.0, -3.0, 0.6, 2.0, 3.4, 3.0, -1.2, 2.0], [0.90, 1.15, 1.30, 1.40, 1.40, 1.30, 1.25, 1.35, 1.80, 1.00]),

  // 13–15: Samsung (3)
  aq("samsung_buds2_pro", "Samsung", "Galaxy Buds2 Pro", "TWS", -2.6, [1.6, 0.4, -1.4, -1.6, 0.4, 1.4, 2.0, 1.2, -2.2, 1.2], [0.95, 1.20, 1.40, 1.50, 1.40, 1.35, 1.30, 1.40, 2.10, 1.05]),
  aq("samsung_buds3_pro", "Samsung", "Galaxy Buds3 Pro", "TWS", -2.8, [1.2, 0.2, -1.8, -1.8, 0.4, 1.6, 2.4, 1.8, -1.6, 1.4], [0.95, 1.20, 1.40, 1.50, 1.40, 1.30, 1.25, 1.35, 1.95, 1.05]),
  aq("samsung_buds_fe", "Samsung", "Galaxy Buds FE", "TWS", -3.2, [1.2, -0.8, -2.4, -2.2, 0.4, 1.6, 2.8, 2.4, -1.6, 1.6], [0.95, 1.20, 1.35, 1.45, 1.40, 1.30, 1.25, 1.35, 1.90, 1.05]),

  // 16–21: Sennheiser (6)
  aq("sennheiser_hd600", "Sennheiser", "HD 600", "Over-Ear", -4.8, [5.2, 3.6, 0.4, -1.2, -0.6, 0.4, 0.2, -1.4, 0.8, 2.4], [0.82, 1.05, 1.40, 1.50, 1.40, 1.40, 1.40, 1.70, 1.50, 0.95]),
  aq("sennheiser_hd650", "Sennheiser", "HD 650 / HD 6XX", "Over-Ear", -4.6, [5.0, 3.2, -0.4, -1.6, -0.4, 0.6, 1.2, 1.4, 1.6, 2.8], [0.82, 1.05, 1.40, 1.50, 1.40, 1.35, 1.30, 1.35, 1.40, 0.95]),
  aq("sennheiser_hd560s", "Sennheiser", "HD 560S", "Over-Ear", -3.2, [3.4, 2.0, 0.2, -0.6, 0.0, 0.4, -0.8, -1.8, 0.4, 1.4], [0.85, 1.10, 1.40, 1.50, 1.40, 1.40, 1.50, 1.80, 1.50, 1.00]),
  aq("sennheiser_momentum_4", "Sennheiser", "Momentum 4 Wireless", "Over-Ear", -4.2, [0.4, -2.0, -3.8, -2.6, 0.6, 2.0, 3.2, 2.8, -0.8, 2.0], [0.95, 1.15, 1.30, 1.40, 1.40, 1.30, 1.20, 1.30, 1.80, 1.00]),
  aq("sennheiser_mtw4", "Sennheiser", "Momentum True Wireless 4", "TWS", -3.2, [1.0, -0.8, -2.4, -2.0, 0.4, 1.8, 2.6, 2.2, -1.4, 1.8], [0.95, 1.15, 1.35, 1.45, 1.40, 1.30, 1.25, 1.35, 1.90, 1.05]),
  aq("sennheiser_ie200", "Sennheiser", "IE 200", "IEM", -2.8, [2.4, 1.2, -1.0, -1.2, 0.4, 1.4, 2.2, 1.6, -2.0, 1.4], [0.95, 1.20, 1.40, 1.50, 1.40, 1.35, 1.30, 1.40, 2.10, 1.05]),

  // 22–27: Bose, JBL & Beats (6)
  aq("bose_qc_ultra", "Bose", "QuietComfort Ultra Headphones", "Over-Ear", -3.4, [1.0, -1.2, -2.8, -2.2, 0.4, 1.8, 2.8, 2.6, -1.2, 1.8], [0.95, 1.15, 1.35, 1.45, 1.40, 1.30, 1.25, 1.35, 1.85, 1.05]),
  aq("bose_qc45", "Bose", "QuietComfort 45", "Over-Ear", -3.8, [2.4, 0.8, -1.8, -1.6, 0.2, 1.4, 2.4, -1.6, -2.4, 1.6], [0.90, 1.15, 1.35, 1.45, 1.40, 1.30, 1.25, 1.60, 2.00, 1.00]),
  aq("bose_qc_earbuds_2", "Bose", "QuietComfort Earbuds II", "TWS", -3.6, [0.8, -1.4, -3.2, -2.6, 0.6, 2.0, 3.0, 2.4, -1.0, 1.8], [0.95, 1.15, 1.35, 1.45, 1.40, 1.30, 1.25, 1.35, 1.85, 1.05]),
  aq("jbl_tune_760nc", "JBL", "Tune 760NC / 770NC", "Over-Ear", -3.0, [1.4, -0.4, -2.0, -1.8, 0.4, 1.6, 2.4, 2.0, -1.2, 1.4], [0.95, 1.15, 1.35, 1.45, 1.40, 1.30, 1.25, 1.35, 1.85, 1.05]),
  aq("jbl_live_pro_2", "JBL", "Live Pro 2 TWS", "TWS", -3.6, [1.0, -1.2, -3.0, -2.4, 0.4, 1.8, 2.8, 2.2, -1.6, 1.6], [0.95, 1.15, 1.35, 1.45, 1.40, 1.30, 1.25, 1.35, 1.95, 1.05]),
  aq("beats_studio_pro", "Beats", "Studio Pro", "Over-Ear", -3.2, [1.8, 0.4, -1.8, -1.6, 0.6, 1.8, 2.8, 2.4, -0.8, 1.6], [0.95, 1.15, 1.35, 1.45, 1.40, 1.30, 1.25, 1.35, 1.85, 1.05]),

  // 28–30: Audio-Technica & Beyerdynamic (3)
  aq("ath_m50x", "Audio-Technica", "ATH-M50x", "Over-Ear", -3.4, [1.4, -0.8, -2.6, -1.8, 0.8, 1.4, 2.2, 1.6, -2.0, 1.2], [0.95, 1.20, 1.35, 1.45, 1.35, 1.30, 1.25, 1.35, 2.05, 1.05]),
  aq("beyerdynamic_dt770_80", "Beyerdynamic", "DT 770 Pro (80 Ohm)", "Over-Ear", -3.6, [2.8, 0.6, -1.4, 0.8, 1.4, 1.2, 1.8, -1.2, -3.6, -1.2], [0.90, 1.15, 1.35, 1.40, 1.35, 1.30, 1.30, 1.70, 2.40, 1.10]),
  aq("beyerdynamic_dt990_250", "Beyerdynamic", "DT 990 Pro (250 Ohm)", "Over-Ear", -4.2, [4.0, 1.8, -1.6, -1.4, 0.8, 1.4, 2.0, -1.8, -4.4, -1.6], [0.85, 1.10, 1.35, 1.45, 1.35, 1.30, 1.30, 1.80, 2.50, 1.10]),

  // 31–34: PC & Console Gaming Headsets (4)
  aq("hyperx_cloud_2", "HyperX", "Cloud II / Cloud Alpha", "Gaming", -3.6, [2.4, 0.4, -2.2, -1.4, 0.8, 1.6, 2.6, 1.2, -2.4, 1.4], [0.90, 1.15, 1.35, 1.45, 1.35, 1.30, 1.25, 1.40, 2.10, 1.05]),
  aq("razer_blackshark_v2", "Razer", "BlackShark V2 Pro", "Gaming", -3.8, [1.6, -1.2, -3.4, -2.2, 0.6, 1.8, 2.8, 2.0, -1.6, 1.6], [0.95, 1.15, 1.30, 1.40, 1.40, 1.30, 1.25, 1.35, 1.90, 1.05]),
  aq("steelseries_arctis_nova_pro", "SteelSeries", "Arctis Nova Pro Wireless", "Gaming", -3.4, [1.8, -0.6, -2.4, -1.8, 0.4, 1.6, 2.4, 2.2, -1.4, 1.8], [0.95, 1.15, 1.35, 1.45, 1.40, 1.30, 1.25, 1.35, 1.85, 1.05]),
  aq("logitech_g_pro_x", "Logitech", "G PRO X 2 Lightspeed", "Gaming", -3.5, [2.0, -0.4, -2.6, -1.6, 0.6, 1.4, 2.2, 1.8, -1.8, 1.4], [0.95, 1.15, 1.35, 1.45, 1.40, 1.30, 1.25, 1.35, 1.95, 1.05]),

  // 35–38: OnePlus (4)
  aq("oneplus_buds_pro_2", "OnePlus", "Buds Pro 2", "TWS", -4.0, [0.6, -1.6, -3.6, -2.8, 0.6, 2.0, 3.4, 2.8, -1.8, 1.6], [0.95, 1.15, 1.30, 1.40, 1.40, 1.30, 1.20, 1.30, 2.00, 1.00]),
  aq("oneplus_buds_3", "OnePlus", "Buds 3", "TWS", -3.8, [0.8, -1.4, -3.2, -2.6, 0.8, 2.2, 3.2, 2.6, -1.4, 1.8], [0.95, 1.15, 1.30, 1.40, 1.40, 1.30, 1.20, 1.30, 1.90, 1.00]),
  aq("oneplus_nord_buds_2", "OnePlus", "Nord Buds 2", "TWS", -4.6, [-0.4, -2.4, -4.2, -3.4, 0.8, 2.4, 3.6, 3.0, -1.6, 2.0], [0.90, 1.15, 1.25, 1.35, 1.40, 1.25, 1.20, 1.30, 1.90, 1.00]),
  aq("oneplus_bullets_z2", "OnePlus", "Bullets Wireless Z2", "In-Ear", -4.8, [-0.6, -2.8, -4.6, -3.6, 0.8, 2.4, 3.8, 3.2, -1.4, 2.2], [0.90, 1.10, 1.25, 1.35, 1.40, 1.25, 1.20, 1.30, 1.85, 1.00]),

  // 39–42: Nothing & CMF (4)
  aq("nothing_ear_2024", "Nothing", "Ear (2024)", "TWS", -3.4, [0.8, -1.0, -2.6, -2.2, 0.6, 1.8, 2.8, 2.4, -1.6, 1.8], [0.95, 1.15, 1.35, 1.45, 1.40, 1.30, 1.25, 1.35, 1.95, 1.05]),
  aq("nothing_ear_2", "Nothing", "Ear (2)", "TWS", -3.4, [1.0, -1.0, -2.8, -2.4, 0.6, 2.0, 2.8, 2.2, -1.8, 1.6], [0.95, 1.15, 1.35, 1.45, 1.40, 1.30, 1.25, 1.35, 2.00, 1.05]),
  aq("nothing_ear_a", "Nothing", "Ear (a)", "TWS", -3.8, [0.8, -1.4, -3.4, -2.8, 0.6, 2.0, 3.0, 2.4, -1.4, 1.8], [0.95, 1.15, 1.30, 1.40, 1.40, 1.30, 1.25, 1.35, 1.90, 1.05]),
  aq("cmf_buds_pro_2", "CMF", "Buds Pro 2", "TWS", -4.6, [-0.4, -2.6, -4.4, -3.4, 0.8, 2.2, 3.6, 3.0, -1.6, 2.0], [0.90, 1.10, 1.25, 1.35, 1.40, 1.25, 1.20, 1.30, 1.90, 1.00]),

  // 43–46: boAt & Realme (4)
  aq("boat_nirvana_ion", "boAt", "Nirvana Ion / Airdopes", "TWS", -5.0, [-0.8, -2.8, -4.6, -3.6, 0.8, 2.6, 4.0, 3.4, -1.6, 2.2], [0.90, 1.10, 1.25, 1.35, 1.35, 1.25, 1.20, 1.30, 1.90, 1.00]),
  aq("boat_airdopes_141", "boAt", "Airdopes 141 / 161", "TWS", -5.2, [-1.0, -3.2, -5.0, -3.8, 1.0, 2.8, 4.2, 3.4, -1.8, 2.4], [0.90, 1.10, 1.25, 1.35, 1.35, 1.25, 1.20, 1.30, 1.95, 1.00]),
  aq("boat_rockerz_450", "boAt", "Rockerz 450 / 550", "Over-Ear", -5.4, [-1.0, -3.2, -5.0, -4.0, 1.0, 2.8, 4.2, 3.6, -1.2, 2.4], [0.90, 1.10, 1.20, 1.35, 1.35, 1.25, 1.20, 1.30, 1.85, 1.00]),
  aq("realme_buds_air_5_pro", "Realme", "Buds Air 5 Pro", "TWS", -3.8, [0.8, -1.4, -3.4, -2.6, 0.6, 2.0, 3.2, 2.6, -1.8, 1.6], [0.95, 1.15, 1.30, 1.40, 1.40, 1.30, 1.25, 1.35, 2.00, 1.05]),

  // 47–50: Audiophile IEMs (4)
  aq("moondrop_chu_2", "Moondrop", "Chu II", "IEM", -2.2, [1.4, 0.4, -1.2, -1.0, 0.4, 1.2, 1.8, 1.2, -1.4, 1.0], [0.95, 1.20, 1.40, 1.50, 1.40, 1.35, 1.30, 1.40, 1.95, 1.10]),
  aq("moondrop_blessing_3", "Moondrop", "Blessing 3", "IEM", -2.4, [2.2, 1.2, -0.4, -0.6, 0.2, 0.8, 1.2, 0.6, -1.2, 1.0], [0.90, 1.15, 1.40, 1.45, 1.40, 1.35, 1.30, 1.40, 1.85, 1.05]),
  aq("truthear_hexa", "Truthear", "HEXA", "IEM", -2.4, [2.2, 1.2, -0.4, -0.6, 0.2, 0.8, 1.4, 1.0, -0.8, 1.2], [0.90, 1.15, 1.40, 1.45, 1.40, 1.35, 1.30, 1.40, 1.85, 1.05]),
  aq("kz_zs10_pro", "KZ", "ZS10 Pro", "IEM", -4.2, [1.2, -1.0, -2.6, -1.8, 1.2, 2.4, 1.6, -1.4, -3.4, 1.2], [0.95, 1.20, 1.35, 1.45, 1.35, 1.30, 1.35, 1.75, 2.20, 1.05])
];

const AUTOEQ_BY_ID = new Map(AUTOEQ_HEADPHONE_PROFILES.map((p) => [p.id, p]));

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
  return String(raw || "").toLowerCase().replace(/[^a-z0-9]/g, "");
}

export function suggestAutoEqForDeviceName(rawName) {
  const clean = normalizeDeviceMatchKey(rawName);
  if (clean.length < 3) return null;
  for (const p of AUTOEQ_HEADPHONE_PROFILES) {
    const full = normalizeDeviceMatchKey(`${p.brand} ${p.model}`);
    const baseModel = normalizeDeviceMatchKey(p.model.split("(")[0].split("/")[0]);
    if ((baseModel.length >= 4 && clean.includes(baseModel)) || clean.includes(full)) {
      return p;
    }
  }
  const lower = String(rawName || "").toLowerCase();
  if (lower.includes("airpods pro")) {
    return lower.includes("3") ? getAutoEqProfile("apple_airpods_pro_3") : getAutoEqProfile("apple_airpods_pro_2");
  }
  if (lower.includes("airpods max")) return getAutoEqProfile("apple_airpods_max");
  if (lower.includes("airpods")) return getAutoEqProfile("apple_airpods_4");
  if (lower.includes("1000xm5") || lower.includes("xm5")) {
    return lower.includes("wf") ? getAutoEqProfile("sony_wf1000xm5") : getAutoEqProfile("sony_wh1000xm5");
  }
  if (lower.includes("1000xm4") || lower.includes("xm4")) {
    return lower.includes("wf") ? getAutoEqProfile("sony_wf1000xm4") : getAutoEqProfile("sony_wh1000xm4");
  }
  if (lower.includes("buds2 pro")) return getAutoEqProfile("samsung_buds2_pro");
  if (lower.includes("buds3 pro")) return getAutoEqProfile("samsung_buds3_pro");
  if (lower.includes("momentum 4")) return getAutoEqProfile("sennheiser_momentum_4");
  if (lower.includes("hd 560") || lower.includes("hd560")) return getAutoEqProfile("sennheiser_hd560s");
  if (lower.includes("m50x")) return getAutoEqProfile("ath_m50x");
  if (lower.includes("hyperx") || lower.includes("cloud ii") || lower.includes("cloud 2") || lower.includes("cloud alpha")) {
    return getAutoEqProfile("hyperx_cloud_2");
  }
  if (lower.includes("blackshark")) return getAutoEqProfile("razer_blackshark_v2");
  if (lower.includes("arctis") || lower.includes("nova pro")) return getAutoEqProfile("steelseries_arctis_nova_pro");
  if (lower.includes("nothing")) return getAutoEqProfile("nothing_ear_2024");
  if (lower.includes("oneplus")) return getAutoEqProfile("oneplus_buds_pro_2");
  if (lower.includes("boat") || lower.includes("airdopes") || lower.includes("rockerz")) {
    return lower.includes("rockerz") ? getAutoEqProfile("boat_rockerz_450") : getAutoEqProfile("boat_nirvana_ion");
  }
  return null;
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

export function karaokeMidVocalCutCoeffs(suppressionPercent = 75, sampleRate = 48000) {
  const depth = Math.max(0, Math.min(100, Number(suppressionPercent) || 0)) / 100;
  if (depth <= 0.01) {
    const id = { b0: 1, b1: 0, b2: 0, a1: 0, a2: 0 };
    return { lowMid: id, highMid: id, depth: 0 };
  }
  return {
    lowMid: peakingSectionCoeffs(620, -20.0 * depth, 0.62, sampleRate),
    highMid: peakingSectionCoeffs(2050, -23.0 * depth, 0.64, sampleRate),
    depth
  };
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
    const w = (pt.freqHz >= 200 && pt.freqHz <= 4000)
      ? 2.5
      : (pt.freqHz >= 80 && pt.freqHz <= 8000)
        ? 1.2
        : 0.4;
    weightedSum += Math.pow(10, pt.gainDb / 20) * w;
    weightTotal += w;
  }
  const avgLin = weightTotal > 0 ? weightedSum / weightTotal : 1;
  return 20 * Math.log10(Math.max(avgLin, 0.1));
}

export function effectivePreampDb(manualPreampDb, autoPreamp, bands, bassBoostPercent = 0, autoEqProfileId = null) {
  const clamped = Math.max(-15, Math.min(15, Number(manualPreampDb) || 0));
  if (!autoPreamp) return clamped;
  const peak = maxPositivePeakDb(bands, bassBoostPercent, autoEqProfileId);
  const rmsDeltaDb = perceptualMidbandGainDb(bands, bassBoostPercent, autoEqProfileId);
  // Unity-gain loudness staging: preserve >= 0 dB perceived loudness on earphones
  // while gently trimming only extreme boosts (> +6 dB) before the -0.5 dBFS Volume Guard limiter.
  const rmsCompDb = Math.max(-1.8, Math.min(3.0, -rmsDeltaDb * 0.45));
  const peakHeadroomDb = peak > 6.0 ? -Math.min((peak - 6.0) * 0.45, 3.0) : 0.0;
  const autoProfile = getAutoEqProfile(autoEqProfileId);
  const autoEqTrimDb = autoProfile ? Math.max(-0.6, Math.min(0.0, autoProfile.preampDb * 0.12)) : 0.0;
  const safe = clamped + rmsCompDb + peakHeadroomDb + autoEqTrimDb;
  return Math.max(-6.0, Math.min(15.0, Math.round(safe * 10) / 10));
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
    version: 1,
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
    version: 1,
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
    if (parsed.currentConfig || Array.isArray(parsed.customPresets) || parsed.bluetoothBindings) {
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
    autoGenrePresetMode: Boolean(clean.autoGenrePresetMode),
    devicePresetMap: clean.devicePresetMap,
    customPresets: clean.customPresets,
    bluetoothBindings: config?.bluetoothBindings && typeof config.bluetoothBindings === "object" ? config.bluetoothBindings : {},
    perAppEqProfiles: config?.perAppEqProfiles && typeof config.perAppEqProfiles === "object" ? config.perAppEqProfiles : {},
    favoritePresetIds: Array.isArray(config?.favoritePresetIds) ? config.favoritePresetIds : [],
    currentConfig: { ...config, ...clean }
  };
}

export function mergeBackupPayload(currentConfig, rawJsonString) {
  const parsed = typeof rawJsonString === "string" ? JSON.parse(rawJsonString) : rawJsonString;
  if (!parsed || typeof parsed !== "object") {
    throw new Error("Invalid JSON backup payload");
  }
  const incomingPresets = Array.isArray(parsed.customPresets) ? parsed.customPresets : [];
  const rawBase = parsed.currentConfig ? { ...currentConfig, ...parsed.currentConfig } : { ...currentConfig };
  const base = { ...rawBase, ...sanitizeConfig(rawBase) };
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
  if (parsed.bluetoothBindings && typeof parsed.bluetoothBindings === "object") {
    base.bluetoothBindings = { ...(base.bluetoothBindings || {}), ...parsed.bluetoothBindings };
  }
  if (parsed.perAppEqProfiles && typeof parsed.perAppEqProfiles === "object") {
    base.perAppEqProfiles = { ...(base.perAppEqProfiles || {}), ...parsed.perAppEqProfiles };
  }
  if (Array.isArray(parsed.favoritePresetIds)) {
    base.favoritePresetIds = Array.from(new Set([...(base.favoritePresetIds || []), ...parsed.favoritePresetIds]));
  }
  return base;
}

function avgSlice(bins, start, endInclusive) {
  let sum = 0;
  let count = 0;
  const maxIdx = Math.min(endInclusive, bins.length - 1);
  for (let i = start; i <= maxIdx; i++) {
    sum += Math.max(0, Number(bins[i]) || 0);
    count++;
  }
  return count > 0 ? sum / count : 0;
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

const BIN_FREQS_HZ = Array.from({ length: 32 }, (_, b) => 28 * Math.pow(18000 / 28, b / 31));
const SUB_LP_WEIGHTS = BIN_FREQS_HZ.slice(0, 7).map((fc) => 1 / (1 + Math.pow(fc / 105, 4)));

function weightedAvgSlice(bins, start, weights) {
  let sum = 0;
  let wSum = 0;
  for (let i = 0; i < weights.length; i++) {
    const idx = start + i;
    if (idx >= bins.length) break;
    const w = weights[i];
    sum += Math.max(0, Number(bins[idx]) || 0) * w;
    wSum += w;
  }
  return wSum > 0 ? sum / wSum : 0;
}

export function classifyAudioRatiosToPresetId({
  sub,
  midBass,
  vocal,
  presence,
  air,
  rms = 0.45,
  crest = 0.40,
  punch,
  currentPresetId = null
}) {
  const effCrest = crest !== undefined ? crest : (punch !== undefined ? Math.min(1, Math.max(0, punch * 6)) : 0.40);
  let bestId = "dolby_cinema_pro";
  let bestScore = -Infinity;
  for (const p of AUTO_GENRE_PROTOTYPES) {
    const d2 =
      2.2 * (sub - p.sub) * (sub - p.sub) +
      1.4 * (midBass - p.midBass) * (midBass - p.midBass) +
      1.8 * (vocal - p.vocal) * (vocal - p.vocal) +
      1.8 * (presence - p.presence) * (presence - p.presence) +
      1.6 * (air - p.air) * (air - p.air) +
      0.35 * (rms - p.rms) * (rms - p.rms) +
      0.35 * (effCrest - p.crest) * (effCrest - p.crest);
    let score = -d2;
    if (currentPresetId && p.id === currentPresetId) {
      score += 0.004;
    }
    if (score > bestScore) {
      bestScore = score;
      bestId = p.id;
    }
  }
  return bestId;
}

function avgBandGain(bands, startIdx, endIdx) {
  if (!Array.isArray(bands) || bands.length === 0) return 0;
  let sum = 0;
  let count = 0;
  const maxIdx = Math.min(endIdx, bands.length - 1);
  for (let i = startIdx; i <= maxIdx; i++) {
    if (bands[i]?.enabled !== false) sum += Number(bands[i]?.gainDb || 0);
    count++;
  }
  return count > 0 ? sum / count : 0;
}

function dbToLinSafe(db) {
  return Math.max(0.25, Math.pow(10, Math.max(-12, Math.min(15, db)) / 20));
}

export class SmartAutoPresetTracker {
  constructor({
    minSwitchIntervalMs = 1500,
    requiredConfirmations = 2,
    emaAlpha = 0.36,
    stabilityDebounceMs = AUTO_MODE_STABILITY_DEBOUNCE_MS
  } = {}) {
    this.minSwitchIntervalMs = minSwitchIntervalMs;
    this.requiredConfirmations = requiredConfirmations;
    this.emaAlpha = emaAlpha;
    this.stabilityDebounceMs = Math.max(0, stabilityDebounceMs);
    this.reset();
  }

  reset() {
    this.initialized = false;
    this.modeState = "listening";
    this.ema = { sub: 0.22, midBass: 0.18, vocal: 0.22, presence: 0.19, air: 0.19, rms: 0.45, crest: 0.42 };
    this.fastSub = 0.22;
    this.candidateId = null;
    this.candidateSinceMs = 0;
    this.streak = 0;
    this.lastSwitchMs = 0;
  }

  evaluate(frame, currentPresetId, nowMs = Date.now(), activeConfig = null) {
    if (!frame || !frame.isPlaying || !Array.isArray(frame.bins) || frame.bins.length < 32) {
      if (this.modeState === "active") {
        this.modeState = "standby";
      }
      this.candidateId = null;
      this.candidateSinceMs = 0;
      this.streak = 0;
      return null;
    }
    const bins = frame.bins;
    const linearBins = new Array(32);
    let rawPeak = 0;
    let rawSqSum = 0;
    for (let b = 0; b < 32; b++) {
      const v = Math.max(0, Math.min(1, Number(bins[b]) || 0));
      if (v > rawPeak) rawPeak = v;
      rawSqSum += v * v;
      linearBins[b] = Math.max(0, Math.pow(10, v * 2.1) - 1);
    }
    if (rawPeak < 0.06) {
      if (this.modeState === "active") {
        this.modeState = "standby";
      }
      this.candidateId = null;
      this.candidateSinceMs = 0;
      this.streak = 0;
      return null;
    }

    const dspOn = activeConfig ? Boolean(activeConfig.dspEnabled) : false;
    const bands = activeConfig?.bands || [];
    const bassBoost = activeConfig?.bassBoostPercent || 0;
    const appSub = dspOn ? avgBandGain(bands, 0, 1) + (bassBoost / 100) * 6 : 0;
    const appMid = dspOn ? avgBandGain(bands, 2, 3) : 0;
    const appVoc = dspOn ? avgBandGain(bands, 4, 6) : 0;
    const appPre = dspOn ? avgBandGain(bands, 7, 7) : 0;
    const appAir = dspOn ? avgBandGain(bands, 8, 9) : 0;

    // Calibrated 5-band features: <105 Hz 2-pole Butterworth LP weighting on bins 0..6
    const pSub = Math.sqrt(Math.max(0, weightedAvgSlice(linearBins, 0, SUB_LP_WEIGHTS) / dbToLinSafe(appSub * 0.75)));
    const pMid = Math.sqrt(Math.max(0, avgSlice(linearBins, 7, 10) / dbToLinSafe(appMid * 0.75)));
    const pVoc = Math.sqrt(Math.max(0, avgSlice(linearBins, 11, 21) / dbToLinSafe(appVoc * 0.75)));
    const pPre = Math.sqrt(Math.max(0, avgSlice(linearBins, 22, 26) / dbToLinSafe(appPre * 0.75)));
    const pAir = Math.sqrt(Math.max(0, avgSlice(linearBins, 27, 31) / dbToLinSafe(appAir * 0.75)));
    const total = pSub + pMid + pVoc + pPre + pAir;
    if (total < 0.05) {
      this.candidateId = null;
      this.candidateSinceMs = 0;
      this.streak = 0;
      return null;
    }

    const rawRms = Math.sqrt(rawSqSum / 32);
    const frameRms = Number.isFinite(frame.rms)
      ? Math.max(0, Math.min(1, frame.rms))
      : Number.isFinite(frame.rmsDbfs)
        ? Math.max(0, Math.min(1, (frame.rmsDbfs + 60) / 54))
        : Math.min(1, rawRms * 1.15);
    const subRatio = pSub / total;
    const instPunch = this.initialized ? Math.abs(subRatio - this.fastSub) : 0.04;
    const frameCrest = Number.isFinite(frame.crest)
      ? Math.max(0, Math.min(1, frame.crest))
      : Math.max(0, Math.min(1, ((rawPeak / Math.max(0.08, rawRms)) - 1) * 0.25 + instPunch * 1.5));

    const sample = {
      sub: subRatio,
      midBass: pMid / total,
      vocal: pVoc / total,
      presence: pPre / total,
      air: pAir / total,
      rms: frameRms,
      crest: frameCrest
    };

    if (!this.initialized) {
      this.ema = { ...sample };
      this.fastSub = sample.sub;
      this.initialized = true;
    } else {
      this.fastSub += 0.45 * (sample.sub - this.fastSub);
      const a = this.emaAlpha;
      for (const k of Object.keys(sample)) {
        this.ema[k] += a * (sample[k] - this.ema[k]);
      }
    }

    const detected = classifyAudioRatiosToPresetId({ ...this.ema, currentPresetId });
    if (detected === currentPresetId) {
      this.modeState = "active";
      this.candidateId = null;
      this.candidateSinceMs = 0;
      this.streak = 0;
      return null;
    }
    if (detected === this.candidateId) {
      this.streak += 1;
    } else {
      this.candidateId = detected;
      this.candidateSinceMs = nowMs;
      this.streak = 1;
    }

    const requiredVotes = (this.modeState === "listening" || this.modeState === "standby")
      ? 1
      : this.requiredConfirmations;
    if (this.streak < requiredVotes) return null;
    if (nowMs - this.candidateSinceMs < this.stabilityDebounceMs) return null;
    if (this.lastSwitchMs > 0 && nowMs - this.lastSwitchMs < this.minSwitchIntervalMs) return null;

    this.modeState = "active";
    this.lastSwitchMs = nowMs;
    this.candidateId = null;
    this.candidateSinceMs = 0;
    this.streak = 0;
    return detected;
  }
}
