import Foundation

public enum MacBuiltInPresets {

    private static func bands(
        gains: [Double],
        qs: [Double] = Array(repeating: DspConstants.defaultQFactor, count: 10),
        frequencies: [Double] = DspConstants.isoFrequencies
    ) -> [EqBandConfig] {
        frequencies.enumerated().map { idx, freq in
            EqBandConfig(
                index: idx,
                frequencyHz: freq,
                gainDb: idx < gains.count ? gains[idx] : 0.0,
                qFactor: idx < qs.count ? qs[idx] : DspConstants.defaultQFactor,
                enabled: true
            )
        }
    }

    private static let legacyAliases: [String: String] = [
        "harman_target": "harman_over_ear_2018",
        "autoeq_tws": "harman_ie_tws",
        "clean_sub_bass": "sub_bass_cannon_808",
        "crystal_vocals": "podcast_clear_speech",
        "acoustic_soundstage": "acoustic_ghazal_unplugged",
        "cinema_gaming": "dolby_cinema_pro",
        "night_loudness": "lofi_chill_fletcher",
        "bollywood": "bollywood_hindi_vocals",
        "rock": "rock_metal_clarity",
        "pop": "pop_modern_radio",
        "classical": "classical_orchestral_hall",
        "hip_hop": "hip_hop_808_boom",
        "edm": "punchy_club_edm",
        "gaming": "competitive_gaming_fps",
        "podcast": "podcast_clear_speech",
        "speaker": "speaker_unified",
        "speaker_party_large_dj": "speaker_party"
    ]

    public static let all: [EqPreset] = [
        // 1. Apple MacBook Air M4 (4-Speaker Studio Reference)
        EqPreset(
            id: "m4_air_speakers_master",
            name: "MacBook Air M4 (4-Speaker Studio)",
            subtitle: "Calibrated for MacBook 4/6-speaker array: controlled 64 Hz warmth, -1.8 dB @ 250 Hz desk-reflection cut & vocal clarity",
            category: "Apple Silicon",
            isBuiltIn: true,
            bands: bands(
                gains: [1.4, 3.8, 1.2, -1.8, -0.8, 0.8, 2.4, 2.6, 1.8, 2.6],
                qs: [1.10, 1.05, 1.35, 1.75, 1.50, 1.30, 1.20, 1.28, 1.45, 0.92]
            ),
            preampDb: 0.0,
            autoPreamp: true,
            bassBoostPercent: 14,
            virtualizerPercent: 28,
            limiterEnabled: true,
            stageMode: .DUAL_PRE_POST
        ),

        // 2. Harman Over-Ear 2018 Reference
        EqPreset(
            id: "harman_over_ear_2018",
            name: "Harman Over-Ear 2018 Reference",
            subtitle: "Gold-standard audiophile target for high-impedance headphones: clean sub-bass shelf, zero 250 Hz mud & silky highs",
            category: "Audiophile",
            isBuiltIn: true,
            bands: bands(
                gains: [4.2, 3.6, 0.8, -1.0, 0.0, 0.7, 2.6, 2.8, 1.2, 2.0],
                qs: [0.85, 1.05, 1.40, 1.65, 1.41, 1.35, 1.18, 1.28, 1.55, 0.90]
            ),
            bassBoostPercent: 14,
            virtualizerPercent: 10,
            stageMode: .DUAL_PRE_POST
        ),

        // 3. Harman IE (In-Ear / TWS Master)
        EqPreset(
            id: "harman_ie_tws",
            name: "Harman IE (In-Ear / TWS Master)",
            subtitle: "Fixes bloated wireless mid-bass (-2.8 dB @ 125–250 Hz), fills hollow mids & tames 8 kHz sibilance",
            category: "Audiophile",
            isBuiltIn: true,
            bands: bands(
                gains: [2.8, 1.0, -2.6, -2.8, 0.4, 1.8, 3.2, 2.9, -1.8, 1.6],
                qs: [0.95, 1.25, 1.30, 1.40, 1.41, 1.30, 1.20, 1.35, 2.30, 1.05]
            ),
            bassBoostPercent: 8,
            virtualizerPercent: 16,
            stageMode: .POST_EQ_ONLY
        ),

        // 4. Crinacle IEF Neutral + Sub-Bass Boost
        EqPreset(
            id: "crinacle_ief_sub",
            name: "Crinacle IEF Neutral + Sub-Bass Boost",
            subtitle: "Dead-flat studio midrange with tactile sub-bass kick below 80 Hz and linear upper-harmonic extension",
            category: "Audiophile",
            isBuiltIn: true,
            bands: bands(
                gains: [5.0, 3.8, 0.4, -0.4, 0.0, 0.2, 1.6, 1.8, 0.4, 1.2],
                qs: [0.82, 1.05, 1.60, 1.75, 1.41, 1.41, 1.30, 1.40, 1.65, 1.00]
            ),
            bassBoostPercent: 22,
            virtualizerPercent: 0,
            stageMode: .DUAL_PRE_POST
        ),

        // 5. Sony WH-1000XM5 Warm Signature
        EqPreset(
            id: "sony_xm5_warm",
            name: "Sony WH-1000XM5 Warm Signature",
            subtitle: "Lush analog low-end warmth, full-bodied vocals & smooth fatigue-free treble roll-off",
            category: "Signature",
            isBuiltIn: true,
            bands: bands(
                gains: [4.0, 4.4, 2.6, 1.0, -0.4, 0.6, 1.8, 1.2, -0.8, 0.6],
                qs: [0.90, 1.00, 1.20, 1.35, 1.41, 1.35, 1.25, 1.40, 1.60, 1.00]
            ),
            bassBoostPercent: 20,
            virtualizerPercent: 22,
            stageMode: .DUAL_PRE_POST
        ),

        // 6. Apple AirPods Pro 2 Adaptive Curve
        EqPreset(
            id: "airpods_pro_2_adaptive",
            name: "Apple AirPods Pro 2 Adaptive Curve",
            subtitle: "Balanced vocal-forward clarity, tight controlled punch & effortless top-octave air on macOS AAC",
            category: "Signature",
            isBuiltIn: true,
            bands: bands(
                gains: [3.0, 2.4, 0.2, -1.2, 0.5, 1.6, 2.8, 2.4, 1.0, 2.2],
                qs: [0.95, 1.15, 1.45, 1.60, 1.35, 1.25, 1.20, 1.35, 1.50, 0.95]
            ),
            bassBoostPercent: 10,
            virtualizerPercent: 18,
            stageMode: .POST_EQ_ONLY
        ),

        // 7. Sennheiser HD600 / HD800S Soundstage
        EqPreset(
            id: "sennheiser_hd600_800s",
            name: "Sennheiser HD600 / HD800S Soundstage",
            subtitle: "Reference open-back timbre, lifelike midrange intimacy & hyper-detailed holographic staging",
            category: "Audiophile",
            isBuiltIn: true,
            bands: bands(
                gains: [2.4, 1.8, 0.4, 0.0, 0.8, 1.4, 2.2, 2.6, 3.0, 3.4],
                qs: [0.90, 1.15, 1.41, 1.41, 1.25, 1.20, 1.25, 1.30, 1.20, 0.88]
            ),
            bassBoostPercent: 6,
            virtualizerPercent: 45,
            stageMode: .POST_EQ_ONLY
        ),

        // 8. Dolby Atmos Cinema Pro
        EqPreset(
            id: "dolby_cinema_pro",
            name: "Dolby Atmos Cinema Pro (Spatial)",
            subtitle: "Expansive M/S surround stage, crisp 1–4 kHz movie dialogue & theatrical LFE sub-bass rumble",
            category: "Cinema & Spatial",
            isBuiltIn: true,
            bands: bands(
                gains: [5.4, 4.0, -1.6, -1.8, 0.6, 2.4, 3.5, 3.8, 2.8, 2.4],
                qs: [0.88, 1.08, 1.55, 1.65, 1.40, 1.25, 1.20, 1.22, 1.35, 1.00]
            ),
            bassBoostPercent: 28,
            virtualizerPercent: 58,
            stageMode: .DUAL_PRE_POST
        ),

        // 9. Pure Sub-Bass Cannon (Clean 808s)
        EqPreset(
            id: "sub_bass_cannon_808",
            name: "Pure Sub-Bass Cannon (Clean 808s)",
            subtitle: "Massive +7.5 dB @ 32 Hz & +5.5 dB @ 64 Hz with tight -2.5 dB @ 250 Hz anti-mud vocal cut",
            category: "Bass & Club",
            isBuiltIn: true,
            bands: bands(
                gains: [7.5, 5.5, 1.0, -2.5, -0.8, 0.5, 1.6, 2.0, 1.6, 1.4],
                qs: [0.82, 1.02, 1.45, 1.85, 1.50, 1.41, 1.35, 1.35, 1.40, 1.05]
            ),
            bassBoostPercent: 42,
            virtualizerPercent: 14,
            stageMode: .DUAL_PRE_POST
        ),

        // 10. EDM — Festival Drop & Wide Synth
        EqPreset(
            id: "punchy_club_edm",
            name: "EDM (Festival Drop & Wide Synth)",
            subtitle: "Visceral 64 Hz chest slam, clean vocal drop, sparkling 8–16 kHz hi-hats & wide festival stereo",
            category: "Genres",
            isBuiltIn: true,
            bands: bands(
                gains: [5.8, 6.2, 2.2, -1.8, -1.0, 0.8, 2.2, 3.0, 3.8, 3.6],
                qs: [0.90, 1.12, 1.35, 1.75, 1.45, 1.40, 1.30, 1.25, 1.20, 0.92]
            ),
            bassBoostPercent: 32,
            virtualizerPercent: 40,
            stageMode: .DUAL_PRE_POST
        ),

        // 11. Hip-Hop — Deep 808 & Crisp Flow
        EqPreset(
            id: "hip_hop_808_boom",
            name: "Hip-Hop (Deep 808 & Crisp Flow)",
            subtitle: "Authoritative 32–64 Hz 808 sub-bass slam, -2.4 dB @ 250 Hz anti-mud cut & razor-sharp vocal articulation",
            category: "Genres",
            isBuiltIn: true,
            bands: bands(
                gains: [6.4, 5.2, 1.2, -2.4, -0.6, 1.2, 2.4, 2.8, 2.2, 2.4],
                qs: [0.84, 1.05, 1.40, 1.80, 1.45, 1.30, 1.25, 1.30, 1.40, 0.95]
            ),
            bassBoostPercent: 38,
            virtualizerPercent: 20,
            stageMode: .DUAL_PRE_POST
        ),

        // 12. Bollywood — Lush Vocals & Tabla
        EqPreset(
            id: "bollywood_hindi_vocals",
            name: "Bollywood (Lush Vocals & Tabla)",
            subtitle: "Silky lead vocals forward (1.5–3.5 kHz), punchy tabla/dholak transients & lush harmonium/strings",
            category: "Genres",
            isBuiltIn: true,
            bands: bands(
                gains: [3.2, 3.8, 1.4, -1.4, 0.8, 2.4, 3.6, 3.2, 1.8, 2.6],
                qs: [0.95, 1.15, 1.35, 1.70, 1.35, 1.20, 1.15, 1.25, 1.45, 0.95]
            ),
            bassBoostPercent: 18,
            virtualizerPercent: 26,
            stageMode: .DUAL_PRE_POST
        ),

        // 13. Pop — Modern Punch & Vocal Air
        EqPreset(
            id: "pop_modern_radio",
            name: "Pop (Modern Punch & Vocal Air)",
            subtitle: "Tight 64 Hz rhythm groove, clean lower-mids, vibrant 2–4 kHz hook presence & sparkling 16 kHz studio sheen",
            category: "Genres",
            isBuiltIn: true,
            bands: bands(
                gains: [2.8, 3.6, 1.0, -1.6, 0.4, 1.8, 2.8, 3.0, 2.0, 3.2],
                qs: [0.95, 1.12, 1.40, 1.65, 1.40, 1.25, 1.20, 1.25, 1.45, 0.90]
            ),
            bassBoostPercent: 16,
            virtualizerPercent: 24,
            stageMode: .DUAL_PRE_POST
        ),

        // 14. Rock — Guitar Crunch & Tight Kick
        EqPreset(
            id: "rock_metal_clarity",
            name: "Rock (Guitar Crunch & Tight Kick)",
            subtitle: "Tightens fast double-kick drums, adds 1–4 kHz electric guitar crunch & controls cymbal glare",
            category: "Genres",
            isBuiltIn: true,
            bands: bands(
                gains: [3.8, 4.2, 0.8, -2.2, -0.6, 2.0, 3.4, 3.2, 1.0, 2.4],
                qs: [0.92, 1.15, 1.45, 1.85, 1.50, 1.30, 1.22, 1.30, 1.90, 0.95]
            ),
            bassBoostPercent: 16,
            virtualizerPercent: 22,
            stageMode: .DUAL_PRE_POST
        ),

        // 15. Classical — Concert Hall & Strings
        EqPreset(
            id: "classical_orchestral_hall",
            name: "Classical (Concert Hall & Strings)",
            subtitle: "Natural cello/contrabass body, uncolored acoustic timbre & airy 8–16 kHz symphonic hall decay",
            category: "Genres",
            isBuiltIn: true,
            bands: bands(
                gains: [2.0, 2.4, 1.0, 0.0, 0.4, 0.8, 1.6, 2.0, 2.6, 3.4],
                qs: [0.90, 1.10, 1.35, 1.41, 1.30, 1.25, 1.25, 1.25, 1.15, 0.85]
            ),
            bassBoostPercent: 4,
            virtualizerPercent: 48,
            stageMode: .POST_EQ_ONLY
        ),

        // 16. Acoustic, Ghazal & Unplugged
        EqPreset(
            id: "acoustic_ghazal_unplugged",
            name: "Acoustic, Ghazal & Unplugged",
            subtitle: "Intimate wood/tabla resonance, airy 8–16 kHz string shimmer & zero artificial bass bloat",
            category: "Genres",
            isBuiltIn: true,
            bands: bands(
                gains: [1.2, 2.0, 1.4, 0.4, 0.8, 1.6, 2.4, 2.6, 3.6, 3.8],
                qs: [1.00, 1.15, 1.30, 1.41, 1.35, 1.25, 1.25, 1.25, 1.12, 0.88]
            ),
            bassBoostPercent: 5,
            virtualizerPercent: 32,
            stageMode: .POST_EQ_ONLY
        ),

        // 17. Lo-Fi Chill & Late Night (Fletcher-Munson)
        EqPreset(
            id: "lofi_chill_fletcher",
            name: "Lo-Fi Chill & Late Night (Fletcher-Munson)",
            subtitle: "Cozy equal-loudness low-volume warmth with plush sub-bass & soft rolled-off upper treble",
            category: "Genres",
            isBuiltIn: true,
            bands: bands(
                gains: [4.8, 3.8, 2.0, 0.4, -0.8, -1.4, -1.0, -0.4, 1.4, 1.8],
                qs: [0.88, 1.05, 1.25, 1.40, 1.40, 1.30, 1.35, 1.45, 1.30, 1.00]
            ),
            preampDb: -1.0,
            bassBoostPercent: 18,
            virtualizerPercent: 18,
            stageMode: .DUAL_PRE_POST
        ),

        // 18. Gaming (Footsteps & Directional Spatial)
        EqPreset(
            id: "competitive_gaming_fps",
            name: "Gaming (Footsteps & Directional)",
            subtitle: "Tames booming 62–125 Hz explosions & sharpens 2–8 kHz footsteps, reloads & spatial cues",
            category: "Gaming & Podcast",
            isBuiltIn: true,
            bands: bands(
                gains: [-2.5, -3.5, -3.0, -1.2, 0.8, 2.2, 4.2, 4.6, 3.8, 1.8],
                qs: [1.00, 1.20, 1.35, 1.50, 1.40, 1.30, 1.18, 1.20, 1.30, 1.15]
            ),
            bassBoostPercent: 0,
            virtualizerPercent: 56,
            stageMode: .POST_EQ_ONLY
        ),

        // 19. Gaming RPG (3D Open-World Spatial)
        EqPreset(
            id: "gaming_immersive_rpg",
            name: "Gaming RPG (3D Open-World Spatial)",
            subtitle: "Cinematic sub-bass weight paired with wide 3D binaural staging & clear character dialogue",
            category: "Gaming & Podcast",
            isBuiltIn: true,
            bands: bands(
                gains: [4.2, 3.2, -1.0, -1.6, 0.4, 1.8, 3.2, 3.4, 2.8, 2.6],
                qs: [0.90, 1.10, 1.45, 1.65, 1.40, 1.25, 1.20, 1.25, 1.35, 0.95]
            ),
            bassBoostPercent: 20,
            virtualizerPercent: 58,
            stageMode: .DUAL_PRE_POST
        ),

        // 19b. Gaming (Battle Royale Pro)
        EqPreset(
            id: "gaming_esports_battle_royale",
            name: "Gaming (Battle Royale Pro)",
            subtitle: "Hyper-focused 1.5–4 kHz footsteps & gunshot azimuth for BGMI/CODM with tamed grenade boom",
            category: "Gaming & Podcast",
            isBuiltIn: true,
            bands: bands(
                gains: [-4.0, -4.5, -2.8, -1.0, 1.2, 3.4, 4.8, 4.5, 3.6, 2.0],
                qs: [0.95, 1.25, 1.40, 1.50, 1.35, 1.20, 1.15, 1.20, 1.28, 1.10]
            ),
            preampDb: 0.5,
            bassBoostPercent: 0,
            virtualizerPercent: 72,
            stageMode: .POST_EQ_ONLY
        ),

        // 20. Podcast (Crisp Vocal Clarity)
        EqPreset(
            id: "podcast_clear_speech",
            name: "Podcast (Crisp Vocal Clarity)",
            subtitle: "Cuts 31–125 Hz AC/traffic rumble and elevates 1–4 kHz consonant intelligibility",
            category: "Gaming & Podcast",
            isBuiltIn: true,
            bands: bands(
                gains: [-6.5, -4.5, -2.2, -0.8, 1.4, 3.4, 4.2, 3.8, 0.8, -0.6],
                qs: [0.85, 1.05, 1.35, 1.55, 1.35, 1.20, 1.15, 1.25, 1.80, 1.20]
            ),
            preampDb: 0.5,
            bassBoostPercent: 0,
            virtualizerPercent: 0,
            stageMode: .POST_EQ_ONLY
        ),

        // 21. Audiobook & Talk (Warm Broadcast)
        EqPreset(
            id: "audiobook_warm_voice",
            name: "Audiobook & Talk (Warm Broadcast)",
            subtitle: "Smooth FM-broadcast chest warmth at 125 Hz, crisp diction & de-essed 8 kHz for long-session comfort",
            category: "Gaming & Podcast",
            isBuiltIn: true,
            bands: bands(
                gains: [-5.0, -2.5, 1.2, 0.4, 1.0, 2.4, 3.2, 2.4, -1.6, -1.2],
                qs: [0.88, 1.10, 1.30, 1.45, 1.35, 1.25, 1.20, 1.35, 2.10, 1.15]
            ),
            preampDb: 0.5,
            bassBoostPercent: 0,
            virtualizerPercent: 0,
            stageMode: .POST_EQ_ONLY
        ),

        // 22. Studio Flat Reference (0.0 dB)
        EqPreset(
            id: "studio_flat",
            name: "Studio Flat Reference (0.0 dB)",
            subtitle: "Pure uncolored 0.0 dB bit-accurate reference path with active -0.5 dBFS true-peak guard",
            category: "Audiophile",
            isBuiltIn: true,
            bands: bands(gains: Array(repeating: 0.0, count: 10)),
            bassBoostPercent: 0,
            virtualizerPercent: 0,
            stageMode: .POST_EQ_ONLY
        ),

        // 23. Call Clarity & Voice Boost (Automatic during Zoom / FaceTime / Meet / Teams)
        EqPreset(
            id: "call_voice_clarity",
            name: "Call Clarity & Voice Boost",
            subtitle: "HD Call Clarity: 100 Hz rumble cut, crisp 1–4 kHz speech articulation & clean unity gain",
            category: "Voice & Calls",
            isBuiltIn: true,
            bands: bands(
                gains: [-8.5, -6.5, -3.5, -1.2, 1.0, 3.2, 4.6, 4.2, 1.0, -2.0],
                qs: [0.85, 1.05, 1.35, 1.55, 1.35, 1.18, 1.15, 1.25, 1.65, 1.10]
            ),
            preampDb: 0.5,
            autoPreamp: true,
            bassBoostPercent: 0,
            virtualizerPercent: 0,
            limiterEnabled: true,
            mbcEnabled: true,
            volumeBoostPercent: 100.0,
            stageMode: .PRE_EQ_ONLY,
            highPassHz: 100.0
        ),

        // 24. Unified Speaker (Full-Feature Everyday Speaker Master)
        EqPreset(
            id: "speaker_unified",
            name: "Speaker",
            subtitle: "Full-DSP all-round speaker profile: 45 Hz protection, punchy bass boost, +2.0 dB makeup loudness, 35% spatial width & MBC dynamics",
            category: "Speaker Presets",
            isBuiltIn: true,
            bands: bands(
                gains: [2.5, 4.0, 2.0, -1.0, -0.5, 0.5, 2.5, 3.0, 2.0, 1.8],
                frequencies: [32, 64, 125, 250, 500, 1000, 2000, 4000, 8000, 16000]
            ),
            preampDb: 0.0,
            autoPreamp: true,
            bassBoostPercent: 28,
            virtualizerPercent: 35,
            limiterEnabled: true,
            mbcEnabled: true,
            volumeBoostPercent: 126.0,
            subBassPunchPercent: 20.0,
            fidelityEnhancerPercent: 15.0,
            stageMode: .DUAL_PRE_POST,
            highPassHz: 45.0
        ),
        // 25. Home Theater / Soundbar
        EqPreset(
            id: "speaker_home_theater",
            name: "Home Theater",
            subtitle: "Soundbar punch: 30 Hz protection, 35% bass boost, +2.0 dB makeup loudness, 55% spatial width & MBC dynamics",
            category: "Speaker Presets",
            isBuiltIn: true,
            bands: bands(
                gains: [4.5, 5.5, 0.0, -2.0, -1.5, 0.0, 3.5, 4.0, 3.0, 2.5],
                frequencies: [32, 64, 125, 250, 500, 1000, 2000, 4000, 8000, 16000]
            ),
            preampDb: 0.0,
            autoPreamp: true,
            bassBoostPercent: 35,
            virtualizerPercent: 55,
            limiterEnabled: true,
            mbcEnabled: true,
            volumeBoostPercent: 126.0,
            subBassPunchPercent: 25.0,
            fidelityEnhancerPercent: 18.0,
            stageMode: .DUAL_PRE_POST,
            highPassHz: 30.0
        ),
        // 26. Party Speaker / Large DJ System
        EqPreset(
            id: "speaker_party",
            name: "Party Speaker",
            subtitle: "35 Hz sub-rumble protection, 45% bass boost, +2.5 dB makeup loudness, 25% spatial width & MBC dynamics",
            category: "Speaker Presets",
            isBuiltIn: true,
            bands: bands(
                gains: [0.0, 6.5, 6.0, 0.0, -3.0, 0.0, 0.0, 4.0, 5.5, 4.5],
                frequencies: [32, 64, 125, 250, 500, 1000, 2000, 4000, 8000, 16000]
            ),
            preampDb: 0.0,
            autoPreamp: true,
            bassBoostPercent: 45,
            virtualizerPercent: 25,
            limiterEnabled: true,
            mbcEnabled: true,
            volumeBoostPercent: 133.0,
            subBassPunchPercent: 30.0,
            fidelityEnhancerPercent: 20.0,
            stageMode: .DUAL_PRE_POST,
            highPassHz: 35.0
        ),
        // 27. Small / Built-in Speaker Clarity
        EqPreset(
            id: "speaker_small_clarity",
            name: "Small Speaker Clarity",
            subtitle: "70 Hz rumble cut, 15% bass boost, +2.5 dB makeup loudness, 22% spatial width & focused 2–4 kHz clarity",
            category: "Speaker Presets",
            isBuiltIn: true,
            bands: bands(gains: [-10.0, -8.0, 3.0, 0.0, 0.5, 1.0, 4.0, 3.5, 1.5, 1.0]),
            preampDb: 0.0,
            autoPreamp: true,
            bassBoostPercent: 15,
            virtualizerPercent: 22,
            limiterEnabled: true,
            mbcEnabled: true,
            volumeBoostPercent: 133.0,
            subBassPunchPercent: 10.0,
            fidelityEnhancerPercent: 22.0,
            stageMode: .DUAL_PRE_POST,
            highPassHz: 70.0
        ),

        // 29. Dolby Music Spatial Mastering
        EqPreset(
            id: "dolby_music_spatial_master",
            name: "Dolby Music Spatial Mastering",
            subtitle: "Wide binaural music master with balanced 62 Hz foundation, velvet mids & sparkling 12–16 kHz air",
            category: "Spatial & Cinema",
            isBuiltIn: true,
            bands: bands(
                gains: [1.8, 2.4, 0.8, -0.6, 0.0, 0.6, 1.4, 2.0, 2.2, 2.8],
                qs: [0.95, 1.05, 1.25, 1.50, 1.41, 1.35, 1.30, 1.32, 1.40, 0.90]
            ),
            preampDb: 0.0,
            autoPreamp: true,
            bassBoostPercent: 18,
            virtualizerPercent: 58,
            limiterEnabled: true,
            mbcEnabled: true,
            subBassPunchPercent: 20.0,
            fidelityEnhancerPercent: 28.0,
            stageMode: .DUAL_PRE_POST
        ),

        // 30. DTS:X Virtual Theater
        EqPreset(
            id: "dtsx_virtual_theater",
            name: "DTS:X Virtual Theater",
            subtitle: "Object-based surround depth with deep 31–62 Hz LFE slam, anchored center dialogue & overhead ambience",
            category: "Spatial & Cinema",
            isBuiltIn: true,
            bands: bands(
                gains: [3.8, 3.2, 0.8, -1.6, -0.8, 1.2, 2.6, 2.4, 2.0, 2.4],
                qs: [0.88, 1.00, 1.30, 1.65, 1.50, 1.28, 1.22, 1.30, 1.42, 0.95]
            ),
            preampDb: 0.0,
            autoPreamp: true,
            bassBoostPercent: 26,
            virtualizerPercent: 72,
            limiterEnabled: true,
            mbcEnabled: true,
            subBassPunchPercent: 30.0,
            fidelityEnhancerPercent: 22.0,
            stageMode: .DUAL_PRE_POST
        ),

        // 31. Sony 360 Reality Audio
        EqPreset(
            id: "sony_360_reality_audio",
            name: "Sony 360 Reality Audio",
            subtitle: "Spherical soundstage profile prioritizing pinpoint instrument separation, open upper mids & airy decay",
            category: "Spatial & Cinema",
            isBuiltIn: true,
            bands: bands(
                gains: [1.2, 1.8, 0.4, -1.0, 0.2, 1.0, 2.0, 2.6, 2.8, 3.2],
                qs: [1.00, 1.12, 1.35, 1.60, 1.45, 1.30, 1.25, 1.32, 1.38, 0.88]
            ),
            preampDb: 0.0,
            autoPreamp: true,
            bassBoostPercent: 12,
            virtualizerPercent: 68,
            limiterEnabled: true,
            mbcEnabled: true,
            subBassPunchPercent: 14.0,
            fidelityEnhancerPercent: 30.0,
            stageMode: .DUAL_PRE_POST
        ),

        // 32. Apple Spatial Audio (Fixed)
        EqPreset(
            id: "apple_spatial_fixed",
            name: "Apple Spatial Audio (Fixed)",
            subtitle: "Fixed-stage Apple Music spatial tuning with lush low-mid warmth, clear vocals & refined treble extension",
            category: "Spatial & Cinema",
            isBuiltIn: true,
            bands: bands(
                gains: [1.5, 2.2, 1.0, -0.8, -0.2, 0.8, 1.8, 1.6, 1.4, 2.0],
                qs: [0.95, 1.08, 1.28, 1.55, 1.42, 1.32, 1.24, 1.35, 1.48, 0.96]
            ),
            preampDb: 0.0,
            autoPreamp: true,
            bassBoostPercent: 14,
            virtualizerPercent: 52,
            limiterEnabled: true,
            mbcEnabled: true,
            subBassPunchPercent: 16.0,
            fidelityEnhancerPercent: 20.0,
            stageMode: .DUAL_PRE_POST
        ),

        // 33. Dirac Live Reference Room
        EqPreset(
            id: "dirac_live_reference_room",
            name: "Dirac Live Reference Room",
            subtitle: "Phase-aligned audiophile house curve with smooth downward tilt, tight modal control & natural timbre",
            category: "Audiophile",
            isBuiltIn: true,
            bands: bands(
                gains: [2.4, 2.0, 1.0, -0.6, 0.0, 0.2, 0.0, -0.4, -0.8, -0.6],
                qs: [0.92, 1.05, 1.30, 1.60, 1.41, 1.41, 1.45, 1.50, 1.42, 1.00]
            ),
            preampDb: 0.0,
            autoPreamp: true,
            bassBoostPercent: 6,
            virtualizerPercent: 14,
            limiterEnabled: true,
            mbcEnabled: false,
            fidelityEnhancerPercent: 10.0,
            stageMode: .POST_EQ_ONLY
        ),

        // 34. Neumann KH Studio Monitor
        EqPreset(
            id: "neumann_kh_studio_monitor",
            name: "Neumann KH Studio Monitor",
            subtitle: "Surgical German mastering monitor balance with taut sub extension & zero upper-mid hype",
            category: "Audiophile",
            isBuiltIn: true,
            bands: bands(
                gains: [0.8, 0.6, 0.0, -0.5, 0.0, 0.2, 0.4, 0.2, 0.6, 0.8],
                qs: [1.10, 1.20, 1.41, 1.70, 1.50, 1.45, 1.40, 1.50, 1.45, 1.05]
            ),
            preampDb: 0.0,
            autoPreamp: true,
            bassBoostPercent: 0,
            virtualizerPercent: 0,
            limiterEnabled: true,
            mbcEnabled: false,
            fidelityEnhancerPercent: 8.0,
            stageMode: .POST_EQ_ONLY
        ),

        // 35. Genelec Nearfield Mix
        EqPreset(
            id: "genelec_nearfield_mix",
            name: "Genelec Nearfield Mix",
            subtitle: "Analytical nearfield studio voicing with fast transient articulation, clean 250 Hz pocket & crisp top end",
            category: "Audiophile",
            isBuiltIn: true,
            bands: bands(
                gains: [1.2, 0.8, -0.2, -1.0, 0.0, 0.4, 1.0, 1.2, 1.0, 1.4],
                qs: [1.05, 1.15, 1.38, 1.72, 1.48, 1.40, 1.35, 1.42, 1.45, 1.00]
            ),
            preampDb: 0.0,
            autoPreamp: true,
            bassBoostPercent: 0,
            virtualizerPercent: 8,
            limiterEnabled: true,
            mbcEnabled: false,
            fidelityEnhancerPercent: 12.0,
            stageMode: .POST_EQ_ONLY
        ),

        // 36. Yamaha NS-10M Mid-Check
        EqPreset(
            id: "yamaha_ns10m_mid_check",
            name: "Yamaha NS-10M Mid-Check",
            subtitle: "Classic studio translation check highlighting 1–4 kHz vocals, guitars & snare snap with rolled-off sub",
            category: "Audiophile",
            isBuiltIn: true,
            bands: bands(
                gains: [-4.2, -2.6, -0.8, 0.4, 1.2, 2.2, 3.0, 2.4, 0.6, -1.8],
                qs: [0.90, 1.08, 1.30, 1.45, 1.35, 1.25, 1.20, 1.30, 1.50, 1.05]
            ),
            preampDb: 0.0,
            autoPreamp: true,
            bassBoostPercent: 0,
            virtualizerPercent: 0,
            limiterEnabled: true,
            mbcEnabled: false,
            stageMode: .POST_EQ_ONLY,
            highPassHz: 65.0
        ),

        // 37. Focal Utopia Reference
        EqPreset(
            id: "focal_utopia_reference",
            name: "Focal Utopia Reference",
            subtitle: "Flagship dynamic headphone contour with effortless punch, liquid midrange realism & beryllium detail",
            category: "Audiophile",
            isBuiltIn: true,
            bands: bands(
                gains: [1.6, 2.0, 0.6, -0.8, 0.2, 1.0, 1.6, 1.2, 1.8, 2.2],
                qs: [0.96, 1.08, 1.30, 1.58, 1.42, 1.35, 1.28, 1.42, 1.45, 0.92]
            ),
            preampDb: 0.0,
            autoPreamp: true,
            bassBoostPercent: 8,
            virtualizerPercent: 24,
            limiterEnabled: true,
            mbcEnabled: false,
            subBassPunchPercent: 12.0,
            fidelityEnhancerPercent: 22.0,
            stageMode: .DUAL_PRE_POST
        ),

        // 38. Hi-Res Planar Magnetic
        EqPreset(
            id: "hires_planar_magnetic",
            name: "Hi-Res Planar Magnetic",
            subtitle: "Linear sub-bass extension down to 31 Hz with planar speed, intimate vocal presence & effortless air",
            category: "Audiophile",
            isBuiltIn: true,
            bands: bands(
                gains: [3.0, 2.4, 0.8, -0.4, 0.0, 0.4, 2.2, 1.6, 1.8, 2.6],
                qs: [0.85, 1.00, 1.28, 1.60, 1.45, 1.38, 1.22, 1.38, 1.45, 0.90]
            ),
            preampDb: 0.0,
            autoPreamp: true,
            bassBoostPercent: 10,
            virtualizerPercent: 20,
            limiterEnabled: true,
            mbcEnabled: false,
            subBassPunchPercent: 14.0,
            fidelityEnhancerPercent: 24.0,
            stageMode: .DUAL_PRE_POST
        ),

        // 39. Jazz Lounge & Upright Bass
        EqPreset(
            id: "jazz_lounge_upright_bass",
            name: "Jazz Lounge & Upright Bass",
            subtitle: "Warm acoustic double-bass bloom, natural brass body, intimate room tone & silky brushed cymbals",
            category: "Genre Tuning",
            isBuiltIn: true,
            bands: bands(
                gains: [1.6, 2.8, 1.8, -0.6, 0.4, 1.0, 1.2, 0.8, 1.8, 2.2],
                qs: [0.95, 1.04, 1.22, 1.55, 1.38, 1.32, 1.30, 1.40, 1.42, 0.92]
            ),
            preampDb: 0.0,
            autoPreamp: true,
            bassBoostPercent: 12,
            virtualizerPercent: 28,
            limiterEnabled: true,
            mbcEnabled: false,
            subBassPunchPercent: 10.0,
            fidelityEnhancerPercent: 16.0,
            stageMode: .DUAL_PRE_POST
        ),

        // 40. Synthwave / Retrowave Wide
        EqPreset(
            id: "synthwave_retrowave_wide",
            name: "Synthwave / Retrowave Wide",
            subtitle: "Wide analog stereo field with pulsing 62 Hz bassline, warm lush pads & shimmering 80s snare/synth sparkle",
            category: "Genre Tuning",
            isBuiltIn: true,
            bands: bands(
                gains: [3.2, 3.6, 1.2, -1.4, -0.6, 0.6, 1.8, 2.8, 3.0, 3.4],
                qs: [0.88, 1.02, 1.25, 1.62, 1.45, 1.35, 1.25, 1.28, 1.35, 0.88]
            ),
            preampDb: 0.0,
            autoPreamp: true,
            bassBoostPercent: 24,
            virtualizerPercent: 54,
            limiterEnabled: true,
            mbcEnabled: true,
            subBassPunchPercent: 26.0,
            fidelityEnhancerPercent: 26.0,
            stageMode: .DUAL_PRE_POST
        ),

        // 41. R&B / Soul Silky Vocals
        EqPreset(
            id: "rnb_soul_silky_vocals",
            name: "R&B / Soul Silky Vocals",
            subtitle: "Velvety sub-bass groove, rich vocal chest warmth, smooth sibilance-free highs & late-night intimacy",
            category: "Genre Tuning",
            isBuiltIn: true,
            bands: bands(
                gains: [3.4, 3.0, 1.4, -0.8, 0.6, 1.6, 2.0, 1.0, 1.4, 2.0],
                qs: [0.88, 1.02, 1.22, 1.55, 1.35, 1.28, 1.24, 1.45, 1.48, 0.94]
            ),
            preampDb: 0.0,
            autoPreamp: true,
            bassBoostPercent: 22,
            virtualizerPercent: 26,
            limiterEnabled: true,
            mbcEnabled: true,
            subBassPunchPercent: 24.0,
            fidelityEnhancerPercent: 18.0,
            stageMode: .DUAL_PRE_POST
        ),

        // 42. Punjabi / Bhangra Dhol Punch
        EqPreset(
            id: "punjabi_bhangra_dhol_punch",
            name: "Punjabi / Bhangra Dhol Punch",
            subtitle: "Explosive dhol & bass drop impact with tight 125 Hz kick chest, forward Punjabi vocals & crisp tumbi/chimta",
            category: "Bass & Club",
            isBuiltIn: true,
            bands: bands(
                gains: [4.2, 4.8, 2.6, -1.6, -0.4, 1.4, 2.8, 3.2, 2.4, 2.2],
                qs: [0.85, 0.96, 1.18, 1.65, 1.45, 1.26, 1.20, 1.26, 1.38, 0.96]
            ),
            preampDb: 0.0,
            autoPreamp: true,
            bassBoostPercent: 34,
            virtualizerPercent: 30,
            limiterEnabled: true,
            mbcEnabled: true,
            subBassPunchPercent: 38.0,
            fidelityEnhancerPercent: 24.0,
            stageMode: .DUAL_PRE_POST
        ),

        // 43. Heavy Metal / Djent Tight
        EqPreset(
            id: "heavy_metal_djent_tight",
            name: "Heavy Metal / Djent Tight",
            subtitle: "Fast palm-muted precision with zero 250 Hz mud, aggressive guitar bite, snappy double-kick & clear cymbals",
            category: "Genre Tuning",
            isBuiltIn: true,
            bands: bands(
                gains: [1.6, 2.8, 1.0, -2.8, -1.4, 0.8, 3.2, 3.6, 2.2, 1.6],
                qs: [0.96, 1.12, 1.35, 1.80, 1.55, 1.32, 1.22, 1.26, 1.42, 1.00]
            ),
            preampDb: 0.0,
            autoPreamp: true,
            bassBoostPercent: 14,
            virtualizerPercent: 16,
            limiterEnabled: true,
            mbcEnabled: true,
            subBassPunchPercent: 22.0,
            fidelityEnhancerPercent: 20.0,
            stageMode: .DUAL_PRE_POST,
            highPassHz: 35.0
        )
    ]

    public static func resolveCanonicalId(_ id: String) -> String {
        legacyAliases[id] ?? id
    }

    public static func findById(_ id: String) -> EqPreset? {
        let canonical = resolveCanonicalId(id)
        return all.first { $0.id == canonical }
    }
}
