import Foundation

public enum SharedPresets {
    private static func makeBands(
        gains: [Double],
        qs: [Double]? = nil,
        frequencies: [Double] = MenuBarDspConstants.isoFrequencies
    ) -> [MenuBarBand] {
        let qVals = qs ?? Array(repeating: MenuBarDspConstants.defaultQ, count: 10)
        return frequencies.enumerated().map { idx, hz in
            MenuBarBand(index: idx, frequencyHz: hz, gainDb: gains[idx], qFactor: qVals[idx], enabled: true)
        }
    }

    public static let all: [MenuBarPreset] = [
        MenuBarPreset(
            id: "harman_over_ear_2018",
            name: "Harman Over-Ear 2018 Reference",
            subtitle: "Gold-standard audiophile target: clean sub-bass shelf, zero 250 Hz mud & silky highs",
            category: "Audiophile",
            isBuiltIn: true,
            bands: makeBands(gains: [4.2, 3.6, 0.8, -1.0, 0.0, 0.7, 2.6, 2.8, 1.2, 2.0], qs: [0.85, 1.05, 1.40, 1.65, 1.41, 1.35, 1.18, 1.28, 1.55, 0.90]),
            preampDb: 0.0, autoPreamp: true, bassBoostPercent: 14, virtualizerPercent: 10, limiterEnabled: true, stageMode: "DUAL_PRE_POST"
        ),
        MenuBarPreset(
            id: "harman_ie_tws",
            name: "Harman IE (In-Ear / TWS Master)",
            subtitle: "Fixes bloated wireless mid-bass (-2.8 dB @ 125–250 Hz), fills hollow mids & tames 8 kHz sibilance",
            category: "Audiophile",
            isBuiltIn: true,
            bands: makeBands(gains: [2.8, 1.0, -2.6, -2.8, 0.4, 1.8, 3.2, 2.9, -1.8, 1.6], qs: [0.95, 1.25, 1.30, 1.40, 1.41, 1.30, 1.20, 1.35, 2.30, 1.05]),
            preampDb: 0.0, autoPreamp: true, bassBoostPercent: 8, virtualizerPercent: 16, limiterEnabled: true, stageMode: "POST_EQ_ONLY"
        ),
        MenuBarPreset(
            id: "crinacle_ief_sub",
            name: "Crinacle IEF Neutral + Sub-Bass Boost",
            subtitle: "Dead-flat studio midrange with tactile sub-bass kick below 80 Hz and linear upper-harmonic extension",
            category: "Audiophile",
            isBuiltIn: true,
            bands: makeBands(gains: [5.0, 3.8, 0.4, -0.4, 0.0, 0.2, 1.6, 1.8, 0.4, 1.2], qs: [0.82, 1.05, 1.60, 1.75, 1.41, 1.41, 1.30, 1.40, 1.65, 1.00]),
            preampDb: 0.0, autoPreamp: true, bassBoostPercent: 22, virtualizerPercent: 0, limiterEnabled: true, stageMode: "DUAL_PRE_POST"
        ),
        MenuBarPreset(
            id: "sony_xm5_warm",
            name: "Sony WH-1000XM5 Warm Signature",
            subtitle: "Lush analog low-end warmth, full-bodied vocals & smooth fatigue-free treble roll-off",
            category: "Signature",
            isBuiltIn: true,
            bands: makeBands(gains: [4.0, 4.4, 2.6, 1.0, -0.4, 0.6, 1.8, 1.2, -0.8, 0.6], qs: [0.90, 1.00, 1.20, 1.35, 1.41, 1.35, 1.25, 1.40, 1.60, 1.00]),
            preampDb: 0.0, autoPreamp: true, bassBoostPercent: 20, virtualizerPercent: 22, limiterEnabled: true, stageMode: "DUAL_PRE_POST"
        ),
        MenuBarPreset(
            id: "airpods_pro_2_adaptive",
            name: "Apple AirPods Pro 2 Adaptive Curve",
            subtitle: "Balanced vocal-forward clarity, tight controlled punch & effortless top-octave air",
            category: "Signature",
            isBuiltIn: true,
            bands: makeBands(gains: [3.0, 2.4, 0.2, -1.2, 0.5, 1.6, 2.8, 2.4, 1.0, 2.2], qs: [0.95, 1.15, 1.45, 1.60, 1.35, 1.25, 1.20, 1.35, 1.50, 0.95]),
            preampDb: 0.0, autoPreamp: true, bassBoostPercent: 10, virtualizerPercent: 18, limiterEnabled: true, stageMode: "POST_EQ_ONLY"
        ),
        MenuBarPreset(
            id: "sennheiser_hd600_800s",
            name: "Sennheiser HD600 / HD800S Soundstage",
            subtitle: "Reference open-back timbre, lifelike midrange intimacy & hyper-detailed holographic staging",
            category: "Audiophile",
            isBuiltIn: true,
            bands: makeBands(gains: [2.4, 1.8, 0.4, 0.0, 0.8, 1.4, 2.2, 2.6, 3.0, 3.4], qs: [0.90, 1.15, 1.41, 1.41, 1.25, 1.20, 1.25, 1.30, 1.20, 0.88]),
            preampDb: 0.0, autoPreamp: true, bassBoostPercent: 6, virtualizerPercent: 45, limiterEnabled: true, stageMode: "POST_EQ_ONLY"
        ),
        MenuBarPreset(
            id: "dolby_cinema_pro",
            name: "Dolby Atmos Cinema Pro (Spatial)",
            subtitle: "Expansive M/S surround stage, crisp 1–4 kHz dialogue & theatrical LFE sub-bass",
            category: "Cinema & Spatial",
            isBuiltIn: true,
            bands: makeBands(gains: [5.4, 4.0, -1.6, -1.8, 0.6, 2.4, 3.5, 3.8, 2.8, 2.4], qs: [0.88, 1.08, 1.55, 1.65, 1.40, 1.25, 1.20, 1.22, 1.35, 1.00]),
            preampDb: 0.0, autoPreamp: true, bassBoostPercent: 28, virtualizerPercent: 58, limiterEnabled: true, stageMode: "DUAL_PRE_POST"
        ),
        MenuBarPreset(
            id: "sub_bass_cannon_808",
            name: "Pure Sub-Bass Cannon (Clean 808s)",
            subtitle: "Massive +7.5 dB @ 32 Hz & +5.5 dB @ 64 Hz with tight -2.5 dB @ 250 Hz anti-mud cut",
            category: "Bass & Club",
            isBuiltIn: true,
            bands: makeBands(gains: [7.5, 5.5, 1.0, -2.5, -0.8, 0.5, 1.6, 2.0, 1.6, 1.4], qs: [0.82, 1.02, 1.45, 1.85, 1.50, 1.41, 1.35, 1.35, 1.40, 1.05]),
            preampDb: 0.0, autoPreamp: true, bassBoostPercent: 42, virtualizerPercent: 14, limiterEnabled: true, stageMode: "DUAL_PRE_POST"
        ),
        MenuBarPreset(
            id: "punchy_club_edm",
            name: "EDM (Festival Drop & Wide Synth)",
            subtitle: "Visceral 64 Hz chest slam, clean vocal drop, sparkling 8–16 kHz hi-hats & wide stereo",
            category: "Genres",
            isBuiltIn: true,
            bands: makeBands(gains: [5.8, 6.2, 2.2, -1.8, -1.0, 0.8, 2.2, 3.0, 3.8, 3.6], qs: [0.90, 1.12, 1.35, 1.75, 1.45, 1.40, 1.30, 1.25, 1.20, 0.92]),
            preampDb: 0.0, autoPreamp: true, bassBoostPercent: 32, virtualizerPercent: 40, limiterEnabled: true, stageMode: "DUAL_PRE_POST"
        ),
        MenuBarPreset(
            id: "hip_hop_808_boom",
            name: "Hip-Hop (Deep 808 & Crisp Flow)",
            subtitle: "Authoritative 32–64 Hz 808 sub-bass slam, -2.4 dB @ 250 Hz anti-mud cut & sharp vocal flow",
            category: "Genres",
            isBuiltIn: true,
            bands: makeBands(gains: [6.4, 5.2, 1.2, -2.4, -0.6, 1.2, 2.4, 2.8, 2.2, 2.4], qs: [0.84, 1.05, 1.40, 1.80, 1.45, 1.30, 1.25, 1.30, 1.40, 0.95]),
            preampDb: 0.0, autoPreamp: true, bassBoostPercent: 38, virtualizerPercent: 20, limiterEnabled: true, stageMode: "DUAL_PRE_POST"
        ),
        MenuBarPreset(
            id: "bollywood_hindi_vocals",
            name: "Bollywood (Lush Vocals & Tabla)",
            subtitle: "Silky lead vocals forward (1.5–3.5 kHz), punchy tabla/dholak transients & lush strings",
            category: "Genres",
            isBuiltIn: true,
            bands: makeBands(gains: [3.2, 3.8, 1.4, -1.4, 0.8, 2.4, 3.6, 3.2, 1.8, 2.6], qs: [0.95, 1.15, 1.35, 1.70, 1.35, 1.20, 1.15, 1.25, 1.45, 0.95]),
            preampDb: 0.0, autoPreamp: true, bassBoostPercent: 18, virtualizerPercent: 26, limiterEnabled: true, stageMode: "DUAL_PRE_POST"
        ),
        MenuBarPreset(
            id: "pop_modern_radio",
            name: "Pop (Modern Punch & Vocal Air)",
            subtitle: "Tight 64 Hz groove, clean lower-mids, vibrant 2–4 kHz hook presence & sparkling 16 kHz sheen",
            category: "Genres",
            isBuiltIn: true,
            bands: makeBands(gains: [2.8, 3.6, 1.0, -1.6, 0.4, 1.8, 2.8, 3.0, 2.0, 3.2], qs: [0.95, 1.12, 1.40, 1.65, 1.40, 1.25, 1.20, 1.25, 1.45, 0.90]),
            preampDb: 0.0, autoPreamp: true, bassBoostPercent: 16, virtualizerPercent: 24, limiterEnabled: true, stageMode: "DUAL_PRE_POST"
        ),
        MenuBarPreset(
            id: "rock_metal_clarity",
            name: "Rock (Guitar Crunch & Tight Kick)",
            subtitle: "Tightens fast double-kick drums, adds 1–4 kHz guitar crunch & controls cymbal glare",
            category: "Genres",
            isBuiltIn: true,
            bands: makeBands(gains: [3.8, 4.2, 0.8, -2.2, -0.6, 2.0, 3.4, 3.2, 1.0, 2.4], qs: [0.92, 1.15, 1.45, 1.85, 1.50, 1.30, 1.22, 1.30, 1.90, 0.95]),
            preampDb: 0.0, autoPreamp: true, bassBoostPercent: 16, virtualizerPercent: 22, limiterEnabled: true, stageMode: "DUAL_PRE_POST"
        ),
        MenuBarPreset(
            id: "classical_orchestral_hall",
            name: "Classical (Concert Hall & Strings)",
            subtitle: "Natural cello/contrabass body, uncolored acoustic timbre & airy 8–16 kHz hall decay",
            category: "Genres",
            isBuiltIn: true,
            bands: makeBands(gains: [2.0, 2.4, 1.0, 0.0, 0.4, 0.8, 1.6, 2.0, 2.6, 3.4], qs: [0.90, 1.10, 1.35, 1.41, 1.30, 1.25, 1.25, 1.25, 1.15, 0.85]),
            preampDb: 0.0, autoPreamp: true, bassBoostPercent: 4, virtualizerPercent: 48, limiterEnabled: true, stageMode: "POST_EQ_ONLY"
        ),
        MenuBarPreset(
            id: "acoustic_ghazal_unplugged",
            name: "Acoustic, Ghazal & Unplugged",
            subtitle: "Intimate wood/tabla resonance, airy 8–16 kHz string shimmer & zero artificial bass bloat",
            category: "Genres",
            isBuiltIn: true,
            bands: makeBands(gains: [1.2, 2.0, 1.4, 0.4, 0.8, 1.6, 2.4, 2.6, 3.6, 3.8], qs: [1.00, 1.15, 1.30, 1.41, 1.35, 1.25, 1.25, 1.25, 1.12, 0.88]),
            preampDb: 0.0, autoPreamp: true, bassBoostPercent: 5, virtualizerPercent: 32, limiterEnabled: true, stageMode: "POST_EQ_ONLY"
        ),
        MenuBarPreset(
            id: "lofi_chill_fletcher",
            name: "Lo-Fi Chill & Late Night (Fletcher-Munson)",
            subtitle: "Cozy equal-loudness low-volume warmth with plush sub-bass & soft rolled-off treble",
            category: "Genres",
            isBuiltIn: true,
            bands: makeBands(gains: [4.8, 3.8, 2.0, 0.4, -0.8, -1.4, -1.0, -0.4, 1.4, 1.8], qs: [0.88, 1.05, 1.25, 1.40, 1.40, 1.30, 1.35, 1.45, 1.30, 1.00]),
            preampDb: -1.0, autoPreamp: true, bassBoostPercent: 18, virtualizerPercent: 18, limiterEnabled: true, stageMode: "DUAL_PRE_POST"
        ),
        MenuBarPreset(
            id: "competitive_gaming_fps",
            name: "Gaming (Footsteps & Directional)",
            subtitle: "Tames booming 62–125 Hz explosions & sharpens 2–8 kHz footsteps and spatial cues",
            category: "Gaming & Podcast",
            isBuiltIn: true,
            bands: makeBands(gains: [-2.5, -3.5, -3.0, -1.2, 0.8, 2.2, 4.2, 4.6, 3.8, 1.8], qs: [1.00, 1.20, 1.35, 1.50, 1.40, 1.30, 1.18, 1.20, 1.30, 1.15]),
            preampDb: 0.0, autoPreamp: true, bassBoostPercent: 0, virtualizerPercent: 56, limiterEnabled: true, stageMode: "POST_EQ_ONLY"
        ),
        MenuBarPreset(
            id: "gaming_immersive_rpg",
            name: "Gaming RPG (3D Open-World Spatial)",
            subtitle: "Cinematic sub-bass weight paired with wide 3D binaural staging & clear character dialogue",
            category: "Gaming & Podcast",
            isBuiltIn: true,
            bands: makeBands(gains: [4.2, 3.2, -1.0, -1.6, 0.4, 1.8, 3.2, 3.4, 2.8, 2.6], qs: [0.90, 1.10, 1.45, 1.65, 1.40, 1.25, 1.20, 1.25, 1.35, 0.95]),
            preampDb: 0.0, autoPreamp: true, bassBoostPercent: 20, virtualizerPercent: 58, limiterEnabled: true, stageMode: "DUAL_PRE_POST"
        ),
        MenuBarPreset(
            id: "gaming_esports_battle_royale",
            name: "Gaming (Battle Royale Pro)",
            subtitle: "Hyper-focused 1.5–4 kHz footsteps & gunshot azimuth for BGMI/CODM with tamed grenade boom",
            category: "Gaming & Podcast",
            isBuiltIn: true,
            bands: makeBands(gains: [-4.0, -4.5, -2.8, -1.0, 1.2, 3.4, 4.8, 4.5, 3.6, 2.0], qs: [0.95, 1.25, 1.40, 1.50, 1.35, 1.20, 1.15, 1.20, 1.28, 1.10]),
            preampDb: 0.5, autoPreamp: true, bassBoostPercent: 0, virtualizerPercent: 72, limiterEnabled: true, stageMode: "POST_EQ_ONLY"
        ),
        MenuBarPreset(
            id: "podcast_clear_speech",
            name: "Podcast (Crisp Vocal Clarity)",
            subtitle: "Cuts 31–125 Hz AC/traffic rumble and elevates 1–4 kHz consonant intelligibility",
            category: "Gaming & Podcast",
            isBuiltIn: true,
            bands: makeBands(gains: [-6.5, -4.5, -2.2, -0.8, 1.4, 3.4, 4.2, 3.8, 0.8, -0.6], qs: [0.85, 1.05, 1.35, 1.55, 1.35, 1.20, 1.15, 1.25, 1.80, 1.20]),
            preampDb: 0.5, autoPreamp: true, bassBoostPercent: 0, virtualizerPercent: 0, limiterEnabled: true, stageMode: "POST_EQ_ONLY"
        ),
        MenuBarPreset(
            id: "audiobook_warm_voice",
            name: "Audiobook & Talk (Warm Broadcast)",
            subtitle: "Smooth FM-broadcast chest warmth at 125 Hz, crisp diction & de-essed 8 kHz comfort",
            category: "Gaming & Podcast",
            isBuiltIn: true,
            bands: makeBands(gains: [-5.0, -2.5, 1.2, 0.4, 1.0, 2.4, 3.2, 2.4, -1.6, -1.2], qs: [0.88, 1.10, 1.30, 1.45, 1.35, 1.25, 1.20, 1.35, 2.10, 1.15]),
            preampDb: 0.5, autoPreamp: true, bassBoostPercent: 0, virtualizerPercent: 0, limiterEnabled: true, stageMode: "POST_EQ_ONLY"
        ),
        MenuBarPreset(
            id: "studio_flat",
            name: "Studio Flat Reference (0.0 dB)",
            subtitle: "Pure uncolored 0.0 dB reference path with active -0.5 dBFS true-peak guard",
            category: "Audiophile",
            isBuiltIn: true,
            bands: makeBands(gains: Array(repeating: 0.0, count: 10)),
            preampDb: 0.0, autoPreamp: true, bassBoostPercent: 0, virtualizerPercent: 0, limiterEnabled: true, stageMode: "POST_EQ_ONLY"
        ),
        MenuBarPreset(
            id: "m4_air_speakers_master",
            name: "MacBook Air M4 (4-Speaker Studio)",
            subtitle: "Calibrated for M4 Air 4-speaker array: 64 Hz warmth, -1.8 dB @ 250 Hz cut & vocal clarity",
            category: "Apple Silicon",
            isBuiltIn: true,
            bands: makeBands(gains: [1.4, 3.8, 1.2, -1.8, -0.8, 0.8, 2.4, 2.6, 1.8, 2.6], qs: [1.10, 1.05, 1.35, 1.75, 1.50, 1.30, 1.20, 1.28, 1.45, 0.92]),
            preampDb: 0.0, autoPreamp: true, bassBoostPercent: 14, virtualizerPercent: 28, limiterEnabled: true, stageMode: "DUAL_PRE_POST"
        ),
        MenuBarPreset(
            id: "call_voice_clarity",
            name: "Call Clarity & Voice Boost",
            subtitle: "HD Call Clarity: 100 Hz rumble cut, crisp 1–4 kHz speech clarity & clean unity gain",
            category: "Voice & Calls",
            isBuiltIn: true,
            bands: makeBands(gains: [-8.5, -6.5, -3.5, -1.2, 1.0, 3.2, 4.6, 4.2, 1.0, -2.0], qs: [0.85, 1.05, 1.35, 1.55, 1.35, 1.18, 1.15, 1.25, 1.65, 1.10]),
            preampDb: 0.5, autoPreamp: true, bassBoostPercent: 0, virtualizerPercent: 0, limiterEnabled: true, mbcEnabled: true, volumeBoostPercent: 100.0, stageMode: "PRE_EQ_ONLY",
            highPassHz: 100.0
        ),
        MenuBarPreset(
            id: "speaker_unified",
            name: "Speaker",
            subtitle: "Full-DSP all-round speaker profile: 45 Hz protection, 28% bass boost, +2.0 dB makeup loudness, 35% spatial & MBC",
            category: "Speaker Presets",
            isBuiltIn: true,
            bands: makeBands(
                gains: [2.5, 4.0, 2.0, -1.0, -0.5, 0.5, 2.5, 3.0, 2.0, 1.8],
                frequencies: [32, 64, 125, 250, 500, 1000, 2000, 4000, 8000, 16000]
            ),
            preampDb: 0.0, autoPreamp: true, bassBoostPercent: 28, virtualizerPercent: 35, limiterEnabled: true, mbcEnabled: true, volumeBoostPercent: 126.0, stageMode: "DUAL_PRE_POST",
            highPassHz: 45.0
        ),
        MenuBarPreset(
            id: "speaker_home_theater",
            name: "Home Theater",
            subtitle: "Soundbar punch: 30 Hz protection, 35% bass boost, +2.0 dB makeup loudness, 55% spatial & MBC",
            category: "Speaker Presets",
            isBuiltIn: true,
            bands: makeBands(
                gains: [4.5, 5.5, 0.0, -2.0, -1.5, 0.0, 3.5, 4.0, 3.0, 2.5],
                frequencies: [32, 64, 125, 250, 500, 1000, 2000, 4000, 8000, 16000]
            ),
            preampDb: 0.0, autoPreamp: true, bassBoostPercent: 35, virtualizerPercent: 55, limiterEnabled: true, mbcEnabled: true, volumeBoostPercent: 126.0, stageMode: "DUAL_PRE_POST",
            highPassHz: 30.0
        ),
        MenuBarPreset(
            id: "speaker_party",
            name: "Party Speaker",
            subtitle: "35 Hz sub-rumble protection, 45% bass boost, +2.5 dB makeup loudness, 25% spatial & MBC",
            category: "Speaker Presets",
            isBuiltIn: true,
            bands: makeBands(
                gains: [0.0, 6.5, 6.0, 0.0, -3.0, 0.0, 0.0, 4.0, 5.5, 4.5],
                frequencies: [32, 64, 125, 250, 500, 1000, 2000, 4000, 8000, 16000]
            ),
            preampDb: 0.0, autoPreamp: true, bassBoostPercent: 45, virtualizerPercent: 25, limiterEnabled: true, mbcEnabled: true, volumeBoostPercent: 133.0, stageMode: "DUAL_PRE_POST",
            highPassHz: 35.0
        ),
        MenuBarPreset(
            id: "speaker_small_clarity",
            name: "Small Speaker Clarity",
            subtitle: "70 Hz rumble cut, 15% bass boost, +2.5 dB makeup loudness, 22% spatial & 2–4 kHz articulation",
            category: "Speaker Presets",
            isBuiltIn: true,
            bands: makeBands(gains: [-10.0, -8.0, 3.0, 0.0, 0.5, 1.0, 4.0, 3.5, 1.5, 1.0]),
            preampDb: 0.0, autoPreamp: true, bassBoostPercent: 15, virtualizerPercent: 22, limiterEnabled: true, mbcEnabled: true, volumeBoostPercent: 133.0, stageMode: "DUAL_PRE_POST",
            highPassHz: 70.0
        )
    ]

    /// 50 Harman-target AutoEQ Headphone & Earbud Profiles for Menu Bar companion.
    public static let autoEqCatalog: [MenuBarAutoEqProfile] = [
        MenuBarAutoEqProfile(id: "apple_airpods_pro_2", brand: "Apple", model: "AirPods Pro 2", category: "TWS", preampDb: -2.5, gains: [1.8, 0.6, -1.4, -1.8, 0.2, 1.4, 2.2, 2.0, -1.2, 1.4]),
        MenuBarAutoEqProfile(id: "apple_airpods_pro_3", brand: "Apple", model: "AirPods Pro 3", category: "TWS", preampDb: -2.2, gains: [1.5, 0.4, -1.1, -1.4, 0.2, 1.2, 1.9, 1.8, -0.9, 1.2]),
        MenuBarAutoEqProfile(id: "apple_airpods_pro_1", brand: "Apple", model: "AirPods Pro (1st Gen)", category: "TWS", preampDb: -3.2, gains: [3.2, 1.4, -1.2, -1.6, 0.5, 1.8, 2.6, 2.2, -1.6, 1.8]),
        MenuBarAutoEqProfile(id: "apple_airpods_4", brand: "Apple", model: "AirPods 4 (ANC)", category: "TWS", preampDb: -3.0, gains: [3.4, 1.6, -1.8, -1.2, 0.4, 1.2, 2.4, 2.1, -1.0, 1.5]),
        MenuBarAutoEqProfile(id: "apple_airpods_max", brand: "Apple", model: "AirPods Max", category: "Over-Ear", preampDb: -3.6, gains: [2.2, 0.8, -1.6, -1.4, 0.6, 1.6, 3.2, 3.4, -0.8, 2.0]),
        MenuBarAutoEqProfile(id: "apple_earpods", brand: "Apple", model: "EarPods (USB-C / 3.5mm)", category: "In-Ear", preampDb: -4.2, gains: [4.6, 2.4, -1.4, -2.0, 0.8, 1.6, 2.8, 2.2, -1.4, 2.4]),
        MenuBarAutoEqProfile(id: "sony_wh1000xm5", brand: "Sony", model: "WH-1000XM5", category: "Over-Ear", preampDb: -4.5, gains: [1.2, -1.8, -4.2, -3.4, 0.6, 2.2, 3.8, 3.4, -0.6, 2.6]),
        MenuBarAutoEqProfile(id: "sony_wh1000xm4", brand: "Sony", model: "WH-1000XM4", category: "Over-Ear", preampDb: -5.2, gains: [0.6, -2.6, -5.0, -3.8, 0.8, 2.4, 4.2, 3.6, -1.0, 2.8]),
        MenuBarAutoEqProfile(id: "sony_wf1000xm5", brand: "Sony", model: "WF-1000XM5", category: "TWS", preampDb: -3.8, gains: [1.8, -0.6, -2.8, -2.4, 0.5, 1.8, 3.2, 3.0, -1.2, 2.2]),
        MenuBarAutoEqProfile(id: "sony_wf1000xm4", brand: "Sony", model: "WF-1000XM4", category: "TWS", preampDb: -4.0, gains: [1.4, -1.2, -3.2, -2.6, 0.4, 1.6, 3.6, 3.4, -0.8, 2.4]),
        MenuBarAutoEqProfile(id: "sony_linkbuds_s", brand: "Sony", model: "LinkBuds S", category: "TWS", preampDb: -3.4, gains: [1.6, -0.8, -2.6, -2.2, 0.6, 1.8, 2.8, 2.4, -1.4, 1.8]),
        MenuBarAutoEqProfile(id: "sony_wh_ch720n", brand: "Sony", model: "WH-CH720N", category: "Over-Ear", preampDb: -4.4, gains: [0.8, -2.0, -4.0, -3.0, 0.6, 2.0, 3.4, 3.0, -1.2, 2.0]),
        MenuBarAutoEqProfile(id: "sony_ult_wear", brand: "Sony", model: "ULT Wear", category: "Over-Ear", preampDb: -5.4, gains: [-0.8, -3.4, -5.2, -3.8, 0.8, 2.4, 3.8, 3.2, -1.0, 2.2]),
        MenuBarAutoEqProfile(id: "samsung_buds2_pro", brand: "Samsung", model: "Galaxy Buds2 Pro", category: "TWS", preampDb: -2.6, gains: [1.6, 0.4, -1.4, -1.6, 0.4, 1.4, 2.0, 1.2, -2.2, 1.2]),
        MenuBarAutoEqProfile(id: "samsung_buds3_pro", brand: "Samsung", model: "Galaxy Buds3 Pro", category: "TWS", preampDb: -2.8, gains: [1.2, 0.2, -1.8, -1.8, 0.4, 1.6, 2.4, 1.8, -1.6, 1.4]),
        MenuBarAutoEqProfile(id: "samsung_buds_fe", brand: "Samsung", model: "Galaxy Buds FE", category: "TWS", preampDb: -3.2, gains: [1.2, -0.8, -2.4, -2.2, 0.4, 1.6, 2.8, 2.4, -1.6, 1.6]),
        MenuBarAutoEqProfile(id: "samsung_buds2", brand: "Samsung", model: "Galaxy Buds2", category: "TWS", preampDb: -3.0, gains: [1.8, 0.2, -1.8, -2.0, 0.4, 1.4, 2.4, 1.6, -1.8, 1.6]),
        MenuBarAutoEqProfile(id: "sennheiser_momentum_4", brand: "Sennheiser", model: "Momentum 4 Wireless", category: "Over-Ear", preampDb: -4.2, gains: [0.4, -2.0, -3.8, -2.6, 0.6, 2.0, 3.2, 2.8, -0.8, 2.0]),
        MenuBarAutoEqProfile(id: "sennheiser_mtw4", brand: "Sennheiser", model: "Momentum True Wireless 4", category: "TWS", preampDb: -3.2, gains: [1.0, -0.8, -2.4, -2.0, 0.4, 1.8, 2.6, 2.2, -1.4, 1.8]),
        MenuBarAutoEqProfile(id: "sennheiser_hd560s", brand: "Sennheiser", model: "HD 560S", category: "Over-Ear", preampDb: -3.2, gains: [3.4, 2.0, 0.2, -0.6, 0.0, 0.4, -0.8, -1.8, 0.4, 1.4]),
        MenuBarAutoEqProfile(id: "sennheiser_hd600", brand: "Sennheiser", model: "HD 600", category: "Over-Ear", preampDb: -4.8, gains: [5.2, 3.6, 0.4, -1.2, -0.6, 0.4, 0.2, -1.4, 0.8, 2.4]),
        MenuBarAutoEqProfile(id: "sennheiser_hd650", brand: "Sennheiser", model: "HD 650 / HD 6XX", category: "Over-Ear", preampDb: -4.6, gains: [5.0, 3.2, -0.4, -1.6, -0.4, 0.6, 1.2, 1.4, 1.6, 2.8]),
        MenuBarAutoEqProfile(id: "sennheiser_ie200", brand: "Sennheiser", model: "IE 200", category: "IEM", preampDb: -2.8, gains: [2.4, 1.2, -1.0, -1.2, 0.4, 1.4, 2.2, 1.6, -2.0, 1.4]),
        MenuBarAutoEqProfile(id: "bose_qc_ultra", brand: "Bose", model: "QuietComfort Ultra", category: "Over-Ear", preampDb: -3.4, gains: [1.0, -1.2, -2.8, -2.2, 0.4, 1.8, 2.8, 2.6, -1.2, 1.8]),
        MenuBarAutoEqProfile(id: "bose_qc45", brand: "Bose", model: "QuietComfort 45", category: "Over-Ear", preampDb: -3.8, gains: [2.4, 0.8, -1.8, -1.6, 0.2, 1.4, 2.4, -1.6, -2.4, 1.6]),
        MenuBarAutoEqProfile(id: "bose_qc_earbuds_2", brand: "Bose", model: "QuietComfort Earbuds II", category: "TWS", preampDb: -3.6, gains: [0.8, -1.4, -3.2, -2.6, 0.6, 2.0, 3.0, 2.4, -1.0, 1.8]),
        MenuBarAutoEqProfile(id: "jbl_tune_760nc", brand: "JBL", model: "Tune 760NC / 770NC", category: "Over-Ear", preampDb: -3.0, gains: [1.4, -0.4, -2.0, -1.8, 0.4, 1.6, 2.4, 2.0, -1.2, 1.4]),
        MenuBarAutoEqProfile(id: "jbl_live_pro_2", brand: "JBL", model: "Live Pro 2 TWS", category: "TWS", preampDb: -3.6, gains: [1.0, -1.2, -3.0, -2.4, 0.4, 1.8, 2.8, 2.2, -1.6, 1.6]),
        MenuBarAutoEqProfile(id: "beats_studio_pro", brand: "Beats", model: "Studio Pro", category: "Over-Ear", preampDb: -3.2, gains: [1.8, 0.4, -1.8, -1.6, 0.6, 1.8, 2.8, 2.4, -0.8, 1.6]),
        MenuBarAutoEqProfile(id: "ath_m50x", brand: "Audio-Technica", model: "ATH-M50x", category: "Over-Ear", preampDb: -3.4, gains: [1.4, -0.8, -2.6, -1.8, 0.8, 1.4, 2.2, 1.6, -2.0, 1.2]),
        MenuBarAutoEqProfile(id: "beyerdynamic_dt770_80", brand: "Beyerdynamic", model: "DT 770 Pro (80 Ohm)", category: "Over-Ear", preampDb: -3.6, gains: [2.8, 0.6, -1.4, 0.8, 1.4, 1.2, 1.8, -1.2, -3.6, -1.2]),
        MenuBarAutoEqProfile(id: "beyerdynamic_dt990_250", brand: "Beyerdynamic", model: "DT 990 Pro (250 Ohm)", category: "Over-Ear", preampDb: -4.2, gains: [4.0, 1.8, -1.6, -1.4, 0.8, 1.4, 2.0, -1.8, -4.4, -1.6]),
        MenuBarAutoEqProfile(id: "oneplus_buds_pro_2", brand: "OnePlus", model: "Buds Pro 2", category: "TWS", preampDb: -4.0, gains: [0.6, -1.6, -3.6, -2.8, 0.6, 2.0, 3.4, 2.8, -1.8, 1.6]),
        MenuBarAutoEqProfile(id: "oneplus_buds_3", brand: "OnePlus", model: "Buds 3", category: "TWS", preampDb: -3.8, gains: [0.8, -1.4, -3.2, -2.6, 0.8, 2.2, 3.2, 2.6, -1.4, 1.8]),
        MenuBarAutoEqProfile(id: "oneplus_buds_z2", brand: "OnePlus", model: "Buds Z2", category: "TWS", preampDb: -4.4, gains: [0.4, -2.0, -4.0, -3.2, 0.6, 2.2, 3.6, 2.8, -1.6, 1.8]),
        MenuBarAutoEqProfile(id: "oneplus_nord_buds_2", brand: "OnePlus", model: "Nord Buds 2", category: "TWS", preampDb: -4.6, gains: [-0.4, -2.4, -4.2, -3.4, 0.8, 2.4, 3.6, 3.0, -1.6, 2.0]),
        MenuBarAutoEqProfile(id: "oneplus_bullets_z2", brand: "OnePlus", model: "Bullets Wireless Z2", category: "Neckband", preampDb: -4.8, gains: [-0.6, -2.8, -4.6, -3.6, 0.8, 2.4, 3.8, 3.2, -1.4, 2.2]),
        MenuBarAutoEqProfile(id: "nothing_ear_2024", brand: "Nothing", model: "Ear (2024)", category: "TWS", preampDb: -3.4, gains: [0.8, -1.0, -2.6, -2.2, 0.6, 1.8, 2.8, 2.4, -1.6, 1.8]),
        MenuBarAutoEqProfile(id: "nothing_ear_2", brand: "Nothing", model: "Ear (2)", category: "TWS", preampDb: -3.4, gains: [1.0, -1.0, -2.8, -2.4, 0.6, 2.0, 2.8, 2.2, -1.8, 1.6]),
        MenuBarAutoEqProfile(id: "nothing_ear_a", brand: "Nothing", model: "Ear (a)", category: "TWS", preampDb: -3.8, gains: [0.8, -1.4, -3.4, -2.8, 0.6, 2.0, 3.0, 2.4, -1.4, 1.8]),
        MenuBarAutoEqProfile(id: "cmf_buds_pro_2", brand: "CMF", model: "Buds Pro 2", category: "TWS", preampDb: -4.6, gains: [-0.4, -2.6, -4.4, -3.4, 0.8, 2.2, 3.6, 3.0, -1.6, 2.0]),
        MenuBarAutoEqProfile(id: "boat_nirvana_ion", brand: "boAt", model: "Nirvana Ion", category: "TWS", preampDb: -5.0, gains: [-0.8, -2.8, -4.6, -3.6, 0.8, 2.6, 4.0, 3.4, -1.6, 2.2]),
        MenuBarAutoEqProfile(id: "boat_airdopes_141", brand: "boAt", model: "Airdopes 141", category: "TWS", preampDb: -5.2, gains: [-1.0, -3.2, -5.0, -3.8, 1.0, 2.8, 4.2, 3.4, -1.8, 2.4]),
        MenuBarAutoEqProfile(id: "boat_rockerz_450", brand: "boAt", model: "Rockerz 450 / 550", category: "Over-Ear", preampDb: -5.4, gains: [-1.0, -3.2, -5.0, -4.0, 1.0, 2.8, 4.2, 3.6, -1.2, 2.4]),
        MenuBarAutoEqProfile(id: "noise_buds_vs104", brand: "Noise", model: "Buds VS104", category: "TWS", preampDb: -4.8, gains: [-0.6, -2.6, -4.4, -3.4, 0.8, 2.4, 3.8, 3.2, -1.6, 2.2]),
        MenuBarAutoEqProfile(id: "realme_buds_air_5_pro", brand: "Realme", model: "Buds Air 5 Pro", category: "TWS", preampDb: -3.8, gains: [0.8, -1.4, -3.4, -2.6, 0.6, 2.0, 3.2, 2.6, -1.8, 1.6]),
        MenuBarAutoEqProfile(id: "moondrop_chu_2", brand: "Moondrop", model: "Chu II", category: "IEM", preampDb: -2.2, gains: [1.4, 0.4, -1.2, -1.0, 0.4, 1.2, 1.8, 1.2, -1.4, 1.0]),
        MenuBarAutoEqProfile(id: "moondrop_blessing_3", brand: "Moondrop", model: "Blessing 3", category: "IEM", preampDb: -2.4, gains: [2.2, 1.2, -0.4, -0.6, 0.2, 0.8, 1.2, 0.6, -1.2, 1.0]),
        MenuBarAutoEqProfile(id: "truthear_hexa", brand: "Truthear", model: "HEXA", category: "IEM", preampDb: -2.4, gains: [2.2, 1.2, -0.4, -0.6, 0.2, 0.8, 1.4, 1.0, -0.8, 1.2]),
        MenuBarAutoEqProfile(id: "kz_zs10_pro", brand: "KZ", model: "ZS10 Pro", category: "IEM", preampDb: -4.2, gains: [1.2, -1.0, -2.6, -1.8, 1.2, 2.4, 1.6, -1.4, -3.4, 1.2])
    ]

    public static func findById(_ id: String) -> MenuBarPreset? {
        let canonical: String
        switch id {
        case "speaker": canonical = "speaker_unified"
        case "speaker_party_large_dj": canonical = "speaker_party"
        default: canonical = id
        }
        return all.first { $0.id == canonical }
    }

    public static func findAutoEq(_ id: String?) -> MenuBarAutoEqProfile? {
        guard let id = id else { return nil }
        return autoEqCatalog.first { $0.id == id }
    }
}
