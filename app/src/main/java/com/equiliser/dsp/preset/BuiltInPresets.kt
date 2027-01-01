package com.equiliser.dsp.preset

import com.equiliser.dsp.model.DspConstants
import com.equiliser.dsp.model.EqBandConfig
import com.equiliser.dsp.model.EqPreset
import com.equiliser.dsp.model.EqStageMode

object BuiltInPresets {

    const val CALL_VOICE_PRESET_ID = "call_voice_clarity"

    private fun bandsFrom(
        gains: FloatArray,
        qs: FloatArray = FloatArray(10) { DspConstants.DEFAULT_Q_FACTOR }
    ): List<EqBandConfig> {
        return DspConstants.ISO_FREQUENCIES.mapIndexed { idx, freq ->
            EqBandConfig(
                index = idx,
                frequencyHz = freq,
                gainDb = gains.getOrElse(idx) { 0f },
                qFactor = qs.getOrElse(idx) { DspConstants.DEFAULT_Q_FACTOR },
                enabled = true
            )
        }
    }

    private val LEGACY_ID_ALIASES = mapOf(
        "harman_target" to "harman_over_ear_2018",
        "autoeq_tws" to "harman_ie_tws",
        "clean_sub_bass" to "sub_bass_cannon_808",
        "crystal_vocals" to "podcast_clear_speech",
        "acoustic_soundstage" to "acoustic_ghazal_unplugged",
        "cinema_gaming" to "dolby_cinema_pro",
        "night_loudness" to "lofi_chill_fletcher",
        "bollywood" to "bollywood_hindi_vocals",
        "rock" to "rock_metal_clarity",
        "edm" to "punchy_club_edm",
        "gaming" to "competitive_gaming_fps",
        "podcast" to "podcast_clear_speech",
        "pop" to "pop_modern_radio",
        "classical" to "classical_orchestral_hall",
        "hip_hop" to "hip_hop_808_boom",
        "speaker" to "speaker_unified",
        "speaker_party_large_dj" to "speaker_party"
    )

    // 10 ISO Bands: 31Hz, 62Hz, 125Hz, 250Hz, 500Hz, 1kHz, 2kHz, 4kHz, 8kHz, 16kHz
    val ALL: List<EqPreset> = listOf(
        EqPreset(
            id = "speaker_unified",
            name = "Speaker",
            subtitle = "Full-featured all-around speaker tuning with punchy bass boost, clean makeup gain, spatial width, MBC dynamics & 45 Hz excursion guard",
            category = "Speaker Output",
            isBuiltIn = true,
            bands = bandsFrom(
                gains = floatArrayOf(2.5f, 4.0f, 2.0f, -1.0f, -0.5f, 0.5f, 2.5f, 3.0f, 2.0f, 1.8f),
                qs = floatArrayOf(0.95f, 1.08f, 1.25f, 1.55f, 1.41f, 1.35f, 1.25f, 1.28f, 1.40f, 1.00f)
            ),
            preampDb = 0.0f,
            autoPreamp = true,
            bassBoostPercent = 28f,
            virtualizerPercent = 35f,
            subBassPunchPercent = 20f,
            fidelityEnhancerPercent = 15f,
            mbcEnabled = true,
            volumeBoostDb = 2.0f,
            highPassHz = 45f,
            limiterEnabled = true,
            stageMode = EqStageMode.DUAL_PRE_POST
        ),
        EqPreset(
            id = "speaker_home_theater",
            name = "Home Theater / Soundbar",
            subtitle = "Impactful cinema curve with full-chain bass boost, dialogue clarity, wide soundstage, MBC dynamics & 30 Hz sub-rumble filter",
            category = "Speaker Output",
            isBuiltIn = true,
            bands = bandsFrom(
                gains = floatArrayOf(4.5f, 5.5f, 0f, -2.0f, -1.5f, 0f, 3.5f, 4.0f, 3.0f, 2.5f)
            ),
            preampDb = 0.0f,
            autoPreamp = true,
            bassBoostPercent = 35f,
            virtualizerPercent = 55f,
            subBassPunchPercent = 25f,
            fidelityEnhancerPercent = 18f,
            mbcEnabled = true,
            volumeBoostDb = 2.0f,
            highPassHz = 30f,
            limiterEnabled = true,
            stageMode = EqStageMode.DUAL_PRE_POST
        ),
        EqPreset(
            id = "speaker_party",
            name = "Party Speaker / Large DJ System",
            subtitle = "High-output party tuning with deep bass boost, 35 Hz excursion filter, club width, makeup loudness & tight MBC peak control",
            category = "Speaker Output",
            isBuiltIn = true,
            bands = bandsFrom(
                gains = floatArrayOf(0.0f, 6.5f, 6.0f, 0f, -3.0f, 0f, 0f, 4.0f, 5.5f, 4.5f)
            ),
            preampDb = 0.0f,
            autoPreamp = true,
            bassBoostPercent = 45f,
            virtualizerPercent = 25f,
            subBassPunchPercent = 30f,
            fidelityEnhancerPercent = 20f,
            mbcEnabled = true,
            volumeBoostDb = 2.5f,
            highPassHz = 35f,
            limiterEnabled = true,
            stageMode = EqStageMode.DUAL_PRE_POST
        ),
        EqPreset(
            id = "speaker_small_clarity",
            name = "Small / Built-in Speaker Clarity",
            subtitle = "70 Hz excursion guard with controlled bass boost, forward vocal clarity, spatial width, MBC leveling & loudness makeup",
            category = "Speaker Output",
            isBuiltIn = true,
            bands = bandsFrom(
                gains = floatArrayOf(-10.0f, -8.0f, 3.0f, 0f, 0.5f, 1.0f, 4.0f, 3.5f, 1.5f, 1.0f)
            ),
            preampDb = 0.0f,
            autoPreamp = true,
            bassBoostPercent = 15f,
            virtualizerPercent = 22f,
            subBassPunchPercent = 10f,
            fidelityEnhancerPercent = 22f,
            mbcEnabled = true,
            volumeBoostDb = 2.5f,
            highPassHz = 70f,
            limiterEnabled = true,
            stageMode = EqStageMode.DUAL_PRE_POST
        ),
        // Harman Over-Ear 2018 Reference
        EqPreset(
            id = "harman_over_ear_2018",
            name = "Harman Over-Ear 2018 Reference",
            subtitle = "Gold-standard audiophile target: clean sub-bass shelf, zero 250 Hz mud, natural 2–4 kHz pinna gain & silky highs",
            category = "Audiophile",
            isBuiltIn = true,
            bands = bandsFrom(
                gains = floatArrayOf(4.2f, 3.6f, 0.8f, -1.0f, 0.0f, 0.7f, 2.6f, 2.8f, 1.2f, 2.0f),
                qs = floatArrayOf(0.85f, 1.05f, 1.40f, 1.65f, 1.41f, 1.35f, 1.18f, 1.28f, 1.55f, 0.90f)
            ),
            preampDb = 0.0f,
            autoPreamp = true,
            bassBoostPercent = 14f,
            virtualizerPercent = 12f,
            subBassPunchPercent = 18f,
            fidelityEnhancerPercent = 15f,
            limiterEnabled = true,
            stageMode = EqStageMode.DUAL_PRE_POST
        ),

        // Harman IE (In-Ear / TWS Master)
        EqPreset(
            id = "harman_ie_tws",
            name = "Harman IE (In-Ear / TWS Master)",
            subtitle = "Fixes bloated wireless mid-bass (-2.8 dB @ 125–250 Hz), fills hollow mids & tames 8 kHz sibilance",
            category = "Audiophile",
            isBuiltIn = true,
            bands = bandsFrom(
                gains = floatArrayOf(2.8f, 1.0f, -2.6f, -2.8f, 0.4f, 1.8f, 3.2f, 2.9f, -1.8f, 1.6f),
                qs = floatArrayOf(0.95f, 1.25f, 1.30f, 1.40f, 1.41f, 1.30f, 1.20f, 1.35f, 2.30f, 1.05f)
            ),
            preampDb = 0.0f,
            autoPreamp = true,
            bassBoostPercent = 10f,
            virtualizerPercent = 20f,
            subBassPunchPercent = 22f,
            fidelityEnhancerPercent = 20f,
            limiterEnabled = true,
            stageMode = EqStageMode.POST_EQ_ONLY
        ),

        // Crinacle IEF Neutral + Sub-Bass Boost
        EqPreset(
            id = "crinacle_ief_sub",
            name = "Crinacle IEF Neutral + Sub-Bass Boost",
            subtitle = "Dead-flat studio midrange with tactile sub-bass kick below 80 Hz and linear upper-harmonic extension",
            category = "Audiophile",
            isBuiltIn = true,
            bands = bandsFrom(
                gains = floatArrayOf(5.0f, 3.8f, 0.4f, -0.4f, 0.0f, 0.2f, 1.6f, 1.8f, 0.4f, 1.2f),
                qs = floatArrayOf(0.82f, 1.05f, 1.60f, 1.75f, 1.41f, 1.41f, 1.30f, 1.40f, 1.65f, 1.00f)
            ),
            preampDb = 0.0f,
            autoPreamp = true,
            bassBoostPercent = 24f,
            virtualizerPercent = 0f,
            subBassPunchPercent = 35f,
            fidelityEnhancerPercent = 12f,
            limiterEnabled = true,
            stageMode = EqStageMode.DUAL_PRE_POST
        ),

        // Sony WH-1000XM5 Warm Signature
        EqPreset(
            id = "sony_xm5_warm",
            name = "Sony WH-1000XM5 Warm Signature",
            subtitle = "Lush analog low-end warmth, full-bodied vocals & smooth fatigue-free treble roll-off",
            category = "Signature",
            isBuiltIn = true,
            bands = bandsFrom(
                gains = floatArrayOf(4.0f, 4.4f, 2.6f, 1.0f, -0.4f, 0.6f, 1.8f, 1.2f, -0.8f, 0.6f),
                qs = floatArrayOf(0.90f, 1.00f, 1.20f, 1.35f, 1.41f, 1.35f, 1.25f, 1.40f, 1.60f, 1.00f)
            ),
            preampDb = 0.0f,
            autoPreamp = true,
            bassBoostPercent = 22f,
            virtualizerPercent = 25f,
            binaural3dEnabled = true,
            binauralRoomSizePercent = 35f,
            binauralSurroundIntensityPercent = 42f,
            subBassPunchPercent = 28f,
            fidelityEnhancerPercent = 10f,
            limiterEnabled = true,
            stageMode = EqStageMode.DUAL_PRE_POST
        ),

        // Apple AirPods Pro 2 Adaptive Curve
        EqPreset(
            id = "airpods_pro_2_adaptive",
            name = "Apple AirPods Pro 2 Adaptive Curve",
            subtitle = "Balanced vocal-forward clarity, tight controlled punch & effortless top-octave air",
            category = "Signature",
            isBuiltIn = true,
            bands = bandsFrom(
                gains = floatArrayOf(3.0f, 2.4f, 0.2f, -1.2f, 0.5f, 1.6f, 2.8f, 2.4f, 1.0f, 2.2f),
                qs = floatArrayOf(0.95f, 1.15f, 1.45f, 1.60f, 1.35f, 1.25f, 1.20f, 1.35f, 1.50f, 0.95f)
            ),
            preampDb = 0.0f,
            autoPreamp = true,
            bassBoostPercent = 12f,
            virtualizerPercent = 24f,
            binaural3dEnabled = true,
            binauralRoomSizePercent = 30f,
            binauralSurroundIntensityPercent = 38f,
            subBassPunchPercent = 20f,
            fidelityEnhancerPercent = 28f,
            limiterEnabled = true,
            stageMode = EqStageMode.POST_EQ_ONLY
        ),

        // Sennheiser HD600 / HD800S Soundstage
        EqPreset(
            id = "sennheiser_hd600_800s",
            name = "Sennheiser HD600 / HD800S Soundstage",
            subtitle = "Reference open-back timbre, lifelike midrange intimacy & hyper-detailed holographic staging",
            category = "Audiophile",
            isBuiltIn = true,
            bands = bandsFrom(
                gains = floatArrayOf(2.4f, 1.8f, 0.4f, 0.0f, 0.8f, 1.4f, 2.2f, 2.6f, 3.0f, 3.4f),
                qs = floatArrayOf(0.90f, 1.15f, 1.41f, 1.41f, 1.25f, 1.20f, 1.25f, 1.30f, 1.20f, 0.88f)
            ),
            preampDb = 0.0f,
            autoPreamp = true,
            bassBoostPercent = 6f,
            virtualizerPercent = 55f,
            binaural3dEnabled = true,
            binauralRoomSizePercent = 62f,
            binauralSurroundIntensityPercent = 68f,
            subBassPunchPercent = 10f,
            fidelityEnhancerPercent = 34f,
            limiterEnabled = true,
            stageMode = EqStageMode.POST_EQ_ONLY
        ),

        // Dolby Atmos Cinema Pro (Replacement)
        EqPreset(
            id = "dolby_cinema_pro",
            name = "Dolby Atmos Cinema Pro (Replacement)",
            subtitle = "Expansive 3D surround virtualizer, crisp 1–4 kHz movie dialogue & theatrical LFE sub-bass rumble",
            category = "Cinema & Spatial",
            isBuiltIn = true,
            bands = bandsFrom(
                gains = floatArrayOf(5.4f, 4.0f, -1.6f, -1.8f, 0.6f, 2.4f, 3.5f, 3.8f, 2.8f, 2.4f),
                qs = floatArrayOf(0.88f, 1.08f, 1.55f, 1.65f, 1.40f, 1.25f, 1.20f, 1.22f, 1.35f, 1.00f)
            ),
            preampDb = 0.0f,
            autoPreamp = true,
            bassBoostPercent = 30f,
            virtualizerPercent = 68f,
            binaural3dEnabled = true,
            binauralRoomSizePercent = 72f,
            binauralSurroundIntensityPercent = 80f,
            subBassPunchPercent = 42f,
            fidelityEnhancerPercent = 32f,
            limiterEnabled = true,
            stageMode = EqStageMode.DUAL_PRE_POST
        ),

        // Pure Sub-Bass Cannon (Clean 808s)
        EqPreset(
            id = "sub_bass_cannon_808",
            name = "Pure Sub-Bass Cannon (Clean 808s)",
            subtitle = "Massive +7.5 dB @ 31 Hz & +5.5 dB @ 62 Hz with tight -2.5 dB @ 250 Hz anti-mud vocal cut",
            category = "Bass & Club",
            isBuiltIn = true,
            bands = bandsFrom(
                gains = floatArrayOf(7.5f, 5.5f, 1.0f, -2.5f, -0.8f, 0.5f, 1.6f, 2.0f, 1.6f, 1.4f),
                qs = floatArrayOf(0.82f, 1.02f, 1.45f, 1.85f, 1.50f, 1.41f, 1.35f, 1.35f, 1.40f, 1.05f)
            ),
            preampDb = 0.0f,
            autoPreamp = true,
            bassBoostPercent = 48f,
            virtualizerPercent = 18f,
            subBassPunchPercent = 68f,
            fidelityEnhancerPercent = 16f,
            limiterEnabled = true,
            stageMode = EqStageMode.DUAL_PRE_POST
        ),

        // EDM — Punchy Club & Festival Drop
        EqPreset(
            id = "punchy_club_edm",
            name = "EDM (Festival Drop & Wide Synth)",
            subtitle = "Visceral 62 Hz chest slam, clean vocal drop, sparkling 8–16 kHz hi-hats & wide festival stereo",
            category = "Genres",
            isBuiltIn = true,
            bands = bandsFrom(
                gains = floatArrayOf(5.8f, 6.2f, 2.2f, -1.8f, -1.0f, 0.8f, 2.2f, 3.0f, 3.8f, 3.6f),
                qs = floatArrayOf(0.90f, 1.12f, 1.35f, 1.75f, 1.45f, 1.40f, 1.30f, 1.25f, 1.20f, 0.92f)
            ),
            preampDb = 0.0f,
            autoPreamp = true,
            bassBoostPercent = 36f,
            virtualizerPercent = 45f,
            binaural3dEnabled = true,
            binauralRoomSizePercent = 58f,
            binauralSurroundIntensityPercent = 62f,
            subBassPunchPercent = 55f,
            fidelityEnhancerPercent = 38f,
            limiterEnabled = true,
            stageMode = EqStageMode.DUAL_PRE_POST
        ),

        // Hip-Hop — Deep 808 & Crisp Snare
        EqPreset(
            id = "hip_hop_808_boom",
            name = "Hip-Hop (Deep 808 & Crisp Flow)",
            subtitle = "Authoritative 31–62 Hz 808 sub-bass slam, -2.4 dB @ 250 Hz anti-mud cut & razor-sharp vocal articulation",
            category = "Genres",
            isBuiltIn = true,
            bands = bandsFrom(
                gains = floatArrayOf(6.4f, 5.2f, 1.2f, -2.4f, -0.6f, 1.2f, 2.4f, 2.8f, 2.2f, 2.4f),
                qs = floatArrayOf(0.84f, 1.05f, 1.40f, 1.80f, 1.45f, 1.30f, 1.25f, 1.30f, 1.40f, 0.95f)
            ),
            preampDb = 0.0f,
            autoPreamp = true,
            bassBoostPercent = 40f,
            virtualizerPercent = 20f,
            subBassPunchPercent = 60f,
            fidelityEnhancerPercent = 24f,
            limiterEnabled = true,
            stageMode = EqStageMode.DUAL_PRE_POST
        ),

        // Bollywood — Lush Vocals & Tabla
        EqPreset(
            id = "bollywood_hindi_vocals",
            name = "Bollywood (Lush Vocals & Tabla)",
            subtitle = "Silky lead vocals forward (1.5–3.5 kHz), punchy tabla/dholak transients & lush harmonium/strings",
            category = "Genres",
            isBuiltIn = true,
            bands = bandsFrom(
                gains = floatArrayOf(3.2f, 3.8f, 1.4f, -1.4f, 0.8f, 2.4f, 3.6f, 3.2f, 1.8f, 2.6f),
                qs = floatArrayOf(0.95f, 1.15f, 1.35f, 1.70f, 1.35f, 1.20f, 1.15f, 1.25f, 1.45f, 0.95f)
            ),
            preampDb = 0.0f,
            autoPreamp = true,
            bassBoostPercent = 18f,
            virtualizerPercent = 30f,
            binaural3dEnabled = true,
            binauralRoomSizePercent = 38f,
            binauralSurroundIntensityPercent = 45f,
            subBassPunchPercent = 26f,
            fidelityEnhancerPercent = 32f,
            limiterEnabled = true,
            stageMode = EqStageMode.DUAL_PRE_POST
        ),

        // Pop — Modern Punch & Vocal Air
        EqPreset(
            id = "pop_modern_radio",
            name = "Pop (Modern Punch & Vocal Air)",
            subtitle = "Tight 62 Hz rhythm groove, clean lower-mids, vibrant 2–4 kHz hook presence & sparkling 16 kHz studio sheen",
            category = "Genres",
            isBuiltIn = true,
            bands = bandsFrom(
                gains = floatArrayOf(2.8f, 3.6f, 1.0f, -1.6f, 0.4f, 1.8f, 2.8f, 3.0f, 2.0f, 3.2f),
                qs = floatArrayOf(0.95f, 1.12f, 1.40f, 1.65f, 1.40f, 1.25f, 1.20f, 1.25f, 1.45f, 0.90f)
            ),
            preampDb = 0.0f,
            autoPreamp = true,
            bassBoostPercent = 16f,
            virtualizerPercent = 24f,
            subBassPunchPercent = 25f,
            fidelityEnhancerPercent = 30f,
            limiterEnabled = true,
            stageMode = EqStageMode.DUAL_PRE_POST
        ),

        // Rock — Guitar Crunch & Tight Kick
        EqPreset(
            id = "rock_metal_clarity",
            name = "Rock (Guitar Crunch & Tight Kick)",
            subtitle = "Tightens fast kick drums, adds 1–4 kHz electric guitar bite & controls 8 kHz cymbal glare",
            category = "Genres",
            isBuiltIn = true,
            bands = bandsFrom(
                gains = floatArrayOf(3.8f, 4.2f, 0.8f, -2.2f, -0.6f, 2.0f, 3.4f, 3.2f, 1.0f, 2.4f),
                qs = floatArrayOf(0.92f, 1.15f, 1.45f, 1.85f, 1.50f, 1.30f, 1.22f, 1.30f, 1.90f, 0.95f)
            ),
            preampDb = 0.0f,
            autoPreamp = true,
            bassBoostPercent = 18f,
            virtualizerPercent = 26f,
            subBassPunchPercent = 34f,
            fidelityEnhancerPercent = 30f,
            limiterEnabled = true,
            stageMode = EqStageMode.DUAL_PRE_POST
        ),

        // Classical — Concert Hall & Symphonic
        EqPreset(
            id = "classical_orchestral_hall",
            name = "Classical (Concert Hall & Strings)",
            subtitle = "Natural cello/contrabass body, uncolored acoustic timbre & airy 8–16 kHz symphonic hall decay",
            category = "Genres",
            isBuiltIn = true,
            bands = bandsFrom(
                gains = floatArrayOf(2.0f, 2.4f, 1.0f, 0.0f, 0.4f, 0.8f, 1.6f, 2.0f, 2.6f, 3.4f),
                qs = floatArrayOf(0.90f, 1.10f, 1.35f, 1.41f, 1.30f, 1.25f, 1.25f, 1.25f, 1.15f, 0.85f)
            ),
            preampDb = 0.0f,
            autoPreamp = true,
            bassBoostPercent = 4f,
            virtualizerPercent = 52f,
            binaural3dEnabled = true,
            binauralRoomSizePercent = 68f,
            binauralSurroundIntensityPercent = 58f,
            subBassPunchPercent = 6f,
            fidelityEnhancerPercent = 34f,
            limiterEnabled = true,
            stageMode = EqStageMode.POST_EQ_ONLY
        ),

        // Acoustic, Ghazal & Unplugged
        EqPreset(
            id = "acoustic_ghazal_unplugged",
            name = "Acoustic, Ghazal & Unplugged",
            subtitle = "Intimate wood/tabla resonance, airy 8–16 kHz string shimmer & zero artificial bass bloat",
            category = "Genres",
            isBuiltIn = true,
            bands = bandsFrom(
                gains = floatArrayOf(1.2f, 2.0f, 1.4f, 0.4f, 0.8f, 1.6f, 2.4f, 2.6f, 3.6f, 3.8f),
                qs = floatArrayOf(1.00f, 1.15f, 1.30f, 1.41f, 1.35f, 1.25f, 1.25f, 1.25f, 1.12f, 0.88f)
            ),
            preampDb = 0.0f,
            autoPreamp = true,
            bassBoostPercent = 6f,
            virtualizerPercent = 38f,
            binaural3dEnabled = true,
            binauralRoomSizePercent = 48f,
            binauralSurroundIntensityPercent = 50f,
            subBassPunchPercent = 8f,
            fidelityEnhancerPercent = 40f,
            limiterEnabled = true,
            stageMode = EqStageMode.POST_EQ_ONLY
        ),

        // Lo-Fi Chill & Late Night (Fletcher-Munson)
        EqPreset(
            id = "lofi_chill_fletcher",
            name = "Lo-Fi Chill & Late Night (Fletcher-Munson)",
            subtitle = "Cozy equal-loudness low-volume warmth with plush sub-bass & soft rolled-off upper treble",
            category = "Genres",
            isBuiltIn = true,
            bands = bandsFrom(
                gains = floatArrayOf(4.8f, 3.8f, 2.0f, 0.4f, -0.8f, -1.4f, -1.0f, -0.4f, 1.4f, 1.8f),
                qs = floatArrayOf(0.88f, 1.05f, 1.25f, 1.40f, 1.40f, 1.30f, 1.35f, 1.45f, 1.30f, 1.00f)
            ),
            preampDb = -1.0f,
            autoPreamp = true,
            bassBoostPercent = 20f,
            virtualizerPercent = 22f,
            subBassPunchPercent = 24f,
            nightModeEnabled = true,
            limiterEnabled = true,
            stageMode = EqStageMode.DUAL_PRE_POST
        ),

        // Gaming (Footsteps & Spatial Cues)
        EqPreset(
            id = "competitive_gaming_fps",
            name = "Gaming (Footsteps & Spatial Cues)",
            subtitle = "Tames booming 62–125 Hz explosions & sharpens 2–8 kHz footsteps, reloads & 3D directional audio cues",
            category = "Gaming/Podcast",
            isBuiltIn = true,
            bands = bandsFrom(
                gains = floatArrayOf(-2.5f, -3.5f, -3.0f, -1.2f, 0.8f, 2.2f, 4.2f, 4.6f, 3.8f, 1.8f),
                qs = floatArrayOf(1.00f, 1.20f, 1.35f, 1.50f, 1.40f, 1.30f, 1.18f, 1.20f, 1.30f, 1.15f)
            ),
            preampDb = 0.0f,
            autoPreamp = true,
            bassBoostPercent = 0f,
            virtualizerPercent = 65f,
            binaural3dEnabled = true,
            binauralRoomSizePercent = 52f,
            binauralSurroundIntensityPercent = 78f,
            fidelityEnhancerPercent = 45f,
            limiterEnabled = true,
            stageMode = EqStageMode.POST_EQ_ONLY
        ),

        // Gaming RPG & Open-World Immersion
        EqPreset(
            id = "gaming_immersive_rpg",
            name = "Gaming RPG (3D Open-World Spatial)",
            subtitle = "Cinematic sub-bass weight paired with wide 3D binaural staging & clear character dialogue",
            category = "Gaming/Podcast",
            isBuiltIn = true,
            bands = bandsFrom(
                gains = floatArrayOf(4.2f, 3.2f, -1.0f, -1.6f, 0.4f, 1.8f, 3.2f, 3.4f, 2.8f, 2.6f),
                qs = floatArrayOf(0.90f, 1.10f, 1.45f, 1.65f, 1.40f, 1.25f, 1.20f, 1.25f, 1.35f, 0.95f)
            ),
            preampDb = 0.0f,
            autoPreamp = true,
            bassBoostPercent = 20f,
            virtualizerPercent = 62f,
            binaural3dEnabled = true,
            binauralRoomSizePercent = 64f,
            binauralSurroundIntensityPercent = 74f,
            subBassPunchPercent = 30f,
            fidelityEnhancerPercent = 35f,
            limiterEnabled = true,
            stageMode = EqStageMode.DUAL_PRE_POST
        ),

        // Gaming Battle Royale (BGMI / CODM / Free Fire)
        EqPreset(
            id = "gaming_esports_battle_royale",
            name = "Gaming (Battle Royale Pro)",
            subtitle = "Hyper-focused 1.5–4 kHz footsteps & gunshot azimuth for BGMI/CODM with tamed grenade boom",
            category = "Gaming/Podcast",
            isBuiltIn = true,
            bands = bandsFrom(
                gains = floatArrayOf(-4.0f, -4.5f, -2.8f, -1.0f, 1.2f, 3.4f, 4.8f, 4.5f, 3.6f, 2.0f),
                qs = floatArrayOf(0.95f, 1.25f, 1.40f, 1.50f, 1.35f, 1.20f, 1.15f, 1.20f, 1.28f, 1.10f)
            ),
            preampDb = 0.5f,
            autoPreamp = true,
            bassBoostPercent = 0f,
            virtualizerPercent = 72f,
            binaural3dEnabled = true,
            binauralRoomSizePercent = 42f,
            binauralSurroundIntensityPercent = 82f,
            fidelityEnhancerPercent = 52f,
            limiterEnabled = true,
            stageMode = EqStageMode.POST_EQ_ONLY
        ),

        // Podcast (Crisp Vocal Clarity)
        EqPreset(
            id = "podcast_clear_speech",
            name = "Podcast (Crisp Vocal Clarity)",
            subtitle = "Cuts 31–125 Hz AC/mic rumble, clears 250 Hz boxiness & elevates 1–4 kHz vocal intelligibility",
            category = "Gaming/Podcast",
            isBuiltIn = true,
            bands = bandsFrom(
                gains = floatArrayOf(-6.5f, -4.5f, -2.2f, -0.8f, 1.4f, 3.4f, 4.2f, 3.8f, 0.8f, -0.6f),
                qs = floatArrayOf(0.85f, 1.05f, 1.35f, 1.55f, 1.35f, 1.20f, 1.15f, 1.25f, 1.80f, 1.20f)
            ),
            preampDb = 0.5f,
            autoPreamp = true,
            bassBoostPercent = 0f,
            virtualizerPercent = 0f,
            fidelityEnhancerPercent = 25f,
            nightModeEnabled = true,
            limiterEnabled = true,
            stageMode = EqStageMode.POST_EQ_ONLY
        ),

        // Podcast & Audiobook Warm Broadcast
        EqPreset(
            id = "audiobook_warm_voice",
            name = "Audiobook & Talk (Warm Broadcast)",
            subtitle = "Smooth FM-broadcast chest warmth at 125 Hz, crisp diction & de-essed 8 kHz for long-session comfort",
            category = "Gaming/Podcast",
            isBuiltIn = true,
            bands = bandsFrom(
                gains = floatArrayOf(-5.0f, -2.5f, 1.2f, 0.4f, 1.0f, 2.4f, 3.2f, 2.4f, -1.6f, -1.2f),
                qs = floatArrayOf(0.88f, 1.10f, 1.30f, 1.45f, 1.35f, 1.25f, 1.20f, 1.35f, 2.10f, 1.15f)
            ),
            preampDb = 0.5f,
            autoPreamp = true,
            bassBoostPercent = 0f,
            virtualizerPercent = 0f,
            fidelityEnhancerPercent = 14f,
            nightModeEnabled = true,
            limiterEnabled = true,
            stageMode = EqStageMode.POST_EQ_ONLY
        ),

        // Studio Flat Reference (0.0 dB)
        EqPreset(
            id = "studio_flat",
            name = "Studio Flat Reference (0.0 dB)",
            subtitle = "Pure uncolored 0.0 dB bit-accurate reference path with active -0.1 dBFS anti-clipping limiter",
            category = "Audiophile",
            isBuiltIn = true,
            bands = bandsFrom(
                gains = floatArrayOf(0f, 0f, 0f, 0f, 0f, 0f, 0f, 0f, 0f, 0f)
            ),
            preampDb = 0.0f,
            autoPreamp = true,
            bassBoostPercent = 0f,
            virtualizerPercent = 0f,
            limiterEnabled = true,
            stageMode = EqStageMode.POST_EQ_ONLY
        ),

        // Apple MacBook Air M4 (4-Speaker Studio Reference — Cross-Platform Sync)
        EqPreset(
            id = "m4_air_speakers_master",
            name = "MacBook Air M4 (4-Speaker Studio)",
            subtitle = "Calibrated for M4 Air 4-speaker array: controlled 62 Hz warmth, -1.8 dB @ 250 Hz desk-reflection cut & holographic vocal clarity",
            category = "Apple Silicon",
            isBuiltIn = true,
            bands = bandsFrom(
                gains = floatArrayOf(1.4f, 3.8f, 1.2f, -1.8f, -0.8f, 0.8f, 2.4f, 2.6f, 1.8f, 2.6f),
                qs = floatArrayOf(1.10f, 1.05f, 1.35f, 1.75f, 1.50f, 1.30f, 1.20f, 1.28f, 1.45f, 0.92f)
            ),
            preampDb = 0.0f,
            autoPreamp = true,
            bassBoostPercent = 14f,
            virtualizerPercent = 32f,
            binaural3dEnabled = true,
            binauralRoomSizePercent = 40f,
            binauralSurroundIntensityPercent = 48f,
            subBassPunchPercent = 24f,
            fidelityEnhancerPercent = 26f,
            limiterEnabled = true,
            stageMode = EqStageMode.DUAL_PRE_POST
        ),

        // Call Clarity & Voice Boost (Automatic during Cellular / VoIP calls)
        EqPreset(
            id = "call_voice_clarity",
            name = "Call Clarity & Voice Boost",
            subtitle = "High-priority HD call tuning: 100 Hz low-cut removes mud/wind, boosts 1–4 kHz speech presence with clean unity gain",
            category = "Voice & Calls",
            isBuiltIn = true,
            bands = bandsFrom(
                gains = floatArrayOf(-8.0f, -6.0f, -3.0f, -1.0f, 0.8f, 2.2f, 4.2f, 3.6f, 0.8f, -1.5f),
                qs = floatArrayOf(0.85f, 1.05f, 1.35f, 1.55f, 1.35f, 1.18f, 1.15f, 1.25f, 1.65f, 1.10f)
            ),
            preampDb = 0.5f,
            autoPreamp = true,
            bassBoostPercent = 0f,
            virtualizerPercent = 0f,
            subBassPunchPercent = 0f,
            fidelityEnhancerPercent = 0f,
            nightModeEnabled = false,
            mbcEnabled = true,
            volumeBoostDb = 0f,
            highPassHz = 100f,
            limiterEnabled = true,
            stageMode = EqStageMode.PRE_EQ_ONLY
        ),

        // 29. Dolby Music Spatial Mastering
        EqPreset(
            id = "dolby_music_spatial_master",
            name = "Dolby Music Spatial Mastering",
            subtitle = "Wide binaural music master with balanced 62 Hz foundation, velvet mids & sparkling 12–16 kHz air",
            category = "Spatial & Cinema",
            isBuiltIn = true,
            bands = bandsFrom(
                gains = floatArrayOf(1.8f, 2.4f, 0.8f, -0.6f, 0.0f, 0.6f, 1.4f, 2.0f, 2.2f, 2.8f),
                qs = floatArrayOf(0.95f, 1.05f, 1.25f, 1.50f, 1.41f, 1.35f, 1.30f, 1.32f, 1.40f, 0.90f)
            ),
            preampDb = 0.0f,
            autoPreamp = true,
            bassBoostPercent = 18f,
            virtualizerPercent = 58f,
            binaural3dEnabled = true,
            binauralRoomSizePercent = 52f,
            binauralSurroundIntensityPercent = 64f,
            subBassPunchPercent = 20f,
            fidelityEnhancerPercent = 28f,
            mbcEnabled = true,
            limiterEnabled = true,
            stageMode = EqStageMode.DUAL_PRE_POST
        ),

        // 30. DTS:X Virtual Theater
        EqPreset(
            id = "dtsx_virtual_theater",
            name = "DTS:X Virtual Theater",
            subtitle = "Object-based surround depth with deep 31–62 Hz LFE slam, anchored center dialogue & overhead ambience",
            category = "Spatial & Cinema",
            isBuiltIn = true,
            bands = bandsFrom(
                gains = floatArrayOf(3.8f, 3.2f, 0.8f, -1.6f, -0.8f, 1.2f, 2.6f, 2.4f, 2.0f, 2.4f),
                qs = floatArrayOf(0.88f, 1.00f, 1.30f, 1.65f, 1.50f, 1.28f, 1.22f, 1.30f, 1.42f, 0.95f)
            ),
            preampDb = 0.0f,
            autoPreamp = true,
            bassBoostPercent = 26f,
            virtualizerPercent = 72f,
            binaural3dEnabled = true,
            binauralRoomSizePercent = 74f,
            binauralSurroundIntensityPercent = 78f,
            subBassPunchPercent = 30f,
            fidelityEnhancerPercent = 22f,
            mbcEnabled = true,
            limiterEnabled = true,
            stageMode = EqStageMode.DUAL_PRE_POST
        ),

        // 31. Sony 360 Reality Audio
        EqPreset(
            id = "sony_360_reality_audio",
            name = "Sony 360 Reality Audio",
            subtitle = "Spherical soundstage profile prioritizing pinpoint instrument separation, open upper mids & airy decay",
            category = "Spatial & Cinema",
            isBuiltIn = true,
            bands = bandsFrom(
                gains = floatArrayOf(1.2f, 1.8f, 0.4f, -1.0f, 0.2f, 1.0f, 2.0f, 2.6f, 2.8f, 3.2f),
                qs = floatArrayOf(1.00f, 1.12f, 1.35f, 1.60f, 1.45f, 1.30f, 1.25f, 1.32f, 1.38f, 0.88f)
            ),
            preampDb = 0.0f,
            autoPreamp = true,
            bassBoostPercent = 12f,
            virtualizerPercent = 68f,
            binaural3dEnabled = true,
            binauralRoomSizePercent = 66f,
            binauralSurroundIntensityPercent = 72f,
            subBassPunchPercent = 14f,
            fidelityEnhancerPercent = 30f,
            mbcEnabled = true,
            limiterEnabled = true,
            stageMode = EqStageMode.DUAL_PRE_POST
        ),

        // 32. Apple Spatial Audio (Fixed)
        EqPreset(
            id = "apple_spatial_fixed",
            name = "Apple Spatial Audio (Fixed)",
            subtitle = "Fixed-stage Apple Music spatial tuning with lush low-mid warmth, clear vocals & refined treble extension",
            category = "Spatial & Cinema",
            isBuiltIn = true,
            bands = bandsFrom(
                gains = floatArrayOf(1.5f, 2.2f, 1.0f, -0.8f, -0.2f, 0.8f, 1.8f, 1.6f, 1.4f, 2.0f),
                qs = floatArrayOf(0.95f, 1.08f, 1.28f, 1.55f, 1.42f, 1.32f, 1.24f, 1.35f, 1.48f, 0.96f)
            ),
            preampDb = 0.0f,
            autoPreamp = true,
            bassBoostPercent = 14f,
            virtualizerPercent = 52f,
            binaural3dEnabled = true,
            binauralRoomSizePercent = 48f,
            binauralSurroundIntensityPercent = 56f,
            subBassPunchPercent = 16f,
            fidelityEnhancerPercent = 20f,
            mbcEnabled = true,
            limiterEnabled = true,
            stageMode = EqStageMode.DUAL_PRE_POST
        ),

        // 33. Dirac Live Reference Room
        EqPreset(
            id = "dirac_live_reference_room",
            name = "Dirac Live Reference Room",
            subtitle = "Phase-aligned audiophile house curve with smooth downward tilt, tight modal control & natural timbre",
            category = "Audiophile",
            isBuiltIn = true,
            bands = bandsFrom(
                gains = floatArrayOf(2.4f, 2.0f, 1.0f, -0.6f, 0.0f, 0.2f, 0.0f, -0.4f, -0.8f, -0.6f),
                qs = floatArrayOf(0.92f, 1.05f, 1.30f, 1.60f, 1.41f, 1.41f, 1.45f, 1.50f, 1.42f, 1.00f)
            ),
            preampDb = 0.0f,
            autoPreamp = true,
            bassBoostPercent = 6f,
            virtualizerPercent = 14f,
            fidelityEnhancerPercent = 10f,
            mbcEnabled = false,
            limiterEnabled = true,
            stageMode = EqStageMode.POST_EQ_ONLY
        ),

        // 34. Neumann KH Studio Monitor
        EqPreset(
            id = "neumann_kh_studio_monitor",
            name = "Neumann KH Studio Monitor",
            subtitle = "Surgical German mastering monitor balance with taut sub extension & zero upper-mid hype",
            category = "Audiophile",
            isBuiltIn = true,
            bands = bandsFrom(
                gains = floatArrayOf(0.8f, 0.6f, 0.0f, -0.5f, 0.0f, 0.2f, 0.4f, 0.2f, 0.6f, 0.8f),
                qs = floatArrayOf(1.10f, 1.20f, 1.41f, 1.70f, 1.50f, 1.45f, 1.40f, 1.50f, 1.45f, 1.05f)
            ),
            preampDb = 0.0f,
            autoPreamp = true,
            bassBoostPercent = 0f,
            virtualizerPercent = 0f,
            fidelityEnhancerPercent = 8f,
            mbcEnabled = false,
            limiterEnabled = true,
            stageMode = EqStageMode.POST_EQ_ONLY
        ),

        // 35. Genelec Nearfield Mix
        EqPreset(
            id = "genelec_nearfield_mix",
            name = "Genelec Nearfield Mix",
            subtitle = "Analytical nearfield studio voicing with fast transient articulation, clean 250 Hz pocket & crisp top end",
            category = "Audiophile",
            isBuiltIn = true,
            bands = bandsFrom(
                gains = floatArrayOf(1.2f, 0.8f, -0.2f, -1.0f, 0.0f, 0.4f, 1.0f, 1.2f, 1.0f, 1.4f),
                qs = floatArrayOf(1.05f, 1.15f, 1.38f, 1.72f, 1.48f, 1.40f, 1.35f, 1.42f, 1.45f, 1.00f)
            ),
            preampDb = 0.0f,
            autoPreamp = true,
            bassBoostPercent = 0f,
            virtualizerPercent = 8f,
            fidelityEnhancerPercent = 12f,
            mbcEnabled = false,
            limiterEnabled = true,
            stageMode = EqStageMode.POST_EQ_ONLY
        ),

        // 36. Yamaha NS-10M Mid-Check
        EqPreset(
            id = "yamaha_ns10m_mid_check",
            name = "Yamaha NS-10M Mid-Check",
            subtitle = "Classic studio translation check highlighting 1–4 kHz vocals, guitars & snare snap with rolled-off sub",
            category = "Audiophile",
            isBuiltIn = true,
            bands = bandsFrom(
                gains = floatArrayOf(-4.2f, -2.6f, -0.8f, 0.4f, 1.2f, 2.2f, 3.0f, 2.4f, 0.6f, -1.8f),
                qs = floatArrayOf(0.90f, 1.08f, 1.30f, 1.45f, 1.35f, 1.25f, 1.20f, 1.30f, 1.50f, 1.05f)
            ),
            preampDb = 0.0f,
            autoPreamp = true,
            bassBoostPercent = 0f,
            virtualizerPercent = 0f,
            mbcEnabled = false,
            highPassHz = 65f,
            limiterEnabled = true,
            stageMode = EqStageMode.POST_EQ_ONLY
        ),

        // 37. Focal Utopia Reference
        EqPreset(
            id = "focal_utopia_reference",
            name = "Focal Utopia Reference",
            subtitle = "Flagship dynamic headphone contour with effortless punch, liquid midrange realism & beryllium detail",
            category = "Audiophile",
            isBuiltIn = true,
            bands = bandsFrom(
                gains = floatArrayOf(1.6f, 2.0f, 0.6f, -0.8f, 0.2f, 1.0f, 1.6f, 1.2f, 1.8f, 2.2f),
                qs = floatArrayOf(0.96f, 1.08f, 1.30f, 1.58f, 1.42f, 1.35f, 1.28f, 1.42f, 1.45f, 0.92f)
            ),
            preampDb = 0.0f,
            autoPreamp = true,
            bassBoostPercent = 8f,
            virtualizerPercent = 24f,
            subBassPunchPercent = 12f,
            fidelityEnhancerPercent = 22f,
            mbcEnabled = false,
            limiterEnabled = true,
            stageMode = EqStageMode.DUAL_PRE_POST
        ),

        // 38. Hi-Res Planar Magnetic
        EqPreset(
            id = "hires_planar_magnetic",
            name = "Hi-Res Planar Magnetic",
            subtitle = "Linear sub-bass extension down to 31 Hz with planar speed, intimate vocal presence & effortless air",
            category = "Audiophile",
            isBuiltIn = true,
            bands = bandsFrom(
                gains = floatArrayOf(3.0f, 2.4f, 0.8f, -0.4f, 0.0f, 0.4f, 2.2f, 1.6f, 1.8f, 2.6f),
                qs = floatArrayOf(0.85f, 1.00f, 1.28f, 1.60f, 1.45f, 1.38f, 1.22f, 1.38f, 1.45f, 0.90f)
            ),
            preampDb = 0.0f,
            autoPreamp = true,
            bassBoostPercent = 10f,
            virtualizerPercent = 20f,
            subBassPunchPercent = 14f,
            fidelityEnhancerPercent = 24f,
            mbcEnabled = false,
            limiterEnabled = true,
            stageMode = EqStageMode.DUAL_PRE_POST
        ),

        // 39. Jazz Lounge & Upright Bass
        EqPreset(
            id = "jazz_lounge_upright_bass",
            name = "Jazz Lounge & Upright Bass",
            subtitle = "Warm acoustic double-bass bloom, natural brass body, intimate room tone & silky brushed cymbals",
            category = "Genre Tuning",
            isBuiltIn = true,
            bands = bandsFrom(
                gains = floatArrayOf(1.6f, 2.8f, 1.8f, -0.6f, 0.4f, 1.0f, 1.2f, 0.8f, 1.8f, 2.2f),
                qs = floatArrayOf(0.95f, 1.04f, 1.22f, 1.55f, 1.38f, 1.32f, 1.30f, 1.40f, 1.42f, 0.92f)
            ),
            preampDb = 0.0f,
            autoPreamp = true,
            bassBoostPercent = 12f,
            virtualizerPercent = 28f,
            binaural3dEnabled = true,
            binauralRoomSizePercent = 44f,
            binauralSurroundIntensityPercent = 36f,
            subBassPunchPercent = 10f,
            fidelityEnhancerPercent = 16f,
            mbcEnabled = false,
            limiterEnabled = true,
            stageMode = EqStageMode.DUAL_PRE_POST
        ),

        // 40. Synthwave / Retrowave Wide
        EqPreset(
            id = "synthwave_retrowave_wide",
            name = "Synthwave / Retrowave Wide",
            subtitle = "Wide analog stereo field with pulsing 62 Hz bassline, warm lush pads & shimmering 80s snare/synth sparkle",
            category = "Genre Tuning",
            isBuiltIn = true,
            bands = bandsFrom(
                gains = floatArrayOf(3.2f, 3.6f, 1.2f, -1.4f, -0.6f, 0.6f, 1.8f, 2.8f, 3.0f, 3.4f),
                qs = floatArrayOf(0.88f, 1.02f, 1.25f, 1.62f, 1.45f, 1.35f, 1.25f, 1.28f, 1.35f, 0.88f)
            ),
            preampDb = 0.0f,
            autoPreamp = true,
            bassBoostPercent = 24f,
            virtualizerPercent = 54f,
            binaural3dEnabled = true,
            binauralRoomSizePercent = 58f,
            binauralSurroundIntensityPercent = 60f,
            subBassPunchPercent = 26f,
            fidelityEnhancerPercent = 26f,
            mbcEnabled = true,
            limiterEnabled = true,
            stageMode = EqStageMode.DUAL_PRE_POST
        ),

        // 41. R&B / Soul Silky Vocals
        EqPreset(
            id = "rnb_soul_silky_vocals",
            name = "R&B / Soul Silky Vocals",
            subtitle = "Velvety sub-bass groove, rich vocal chest warmth, smooth sibilance-free highs & late-night intimacy",
            category = "Genre Tuning",
            isBuiltIn = true,
            bands = bandsFrom(
                gains = floatArrayOf(3.4f, 3.0f, 1.4f, -0.8f, 0.6f, 1.6f, 2.0f, 1.0f, 1.4f, 2.0f),
                qs = floatArrayOf(0.88f, 1.02f, 1.22f, 1.55f, 1.35f, 1.28f, 1.24f, 1.45f, 1.48f, 0.94f)
            ),
            preampDb = 0.0f,
            autoPreamp = true,
            bassBoostPercent = 22f,
            virtualizerPercent = 26f,
            subBassPunchPercent = 24f,
            fidelityEnhancerPercent = 18f,
            mbcEnabled = true,
            limiterEnabled = true,
            stageMode = EqStageMode.DUAL_PRE_POST
        ),

        // 42. Punjabi / Bhangra Dhol Punch
        EqPreset(
            id = "punjabi_bhangra_dhol_punch",
            name = "Punjabi / Bhangra Dhol Punch",
            subtitle = "Explosive dhol & bass drop impact with tight 125 Hz kick chest, forward Punjabi vocals & crisp tumbi/chimta",
            category = "Bass & Club",
            isBuiltIn = true,
            bands = bandsFrom(
                gains = floatArrayOf(4.2f, 4.8f, 2.6f, -1.6f, -0.4f, 1.4f, 2.8f, 3.2f, 2.4f, 2.2f),
                qs = floatArrayOf(0.85f, 0.96f, 1.18f, 1.65f, 1.45f, 1.26f, 1.20f, 1.26f, 1.38f, 0.96f)
            ),
            preampDb = 0.0f,
            autoPreamp = true,
            bassBoostPercent = 34f,
            virtualizerPercent = 30f,
            subBassPunchPercent = 38f,
            fidelityEnhancerPercent = 24f,
            mbcEnabled = true,
            limiterEnabled = true,
            stageMode = EqStageMode.DUAL_PRE_POST
        ),

        // 43. Heavy Metal / Djent Tight
        EqPreset(
            id = "heavy_metal_djent_tight",
            name = "Heavy Metal / Djent Tight",
            subtitle = "Fast palm-muted precision with zero 250 Hz mud, aggressive guitar bite, snappy double-kick & clear cymbals",
            category = "Genre Tuning",
            isBuiltIn = true,
            bands = bandsFrom(
                gains = floatArrayOf(1.6f, 2.8f, 1.0f, -2.8f, -1.4f, 0.8f, 3.2f, 3.6f, 2.2f, 1.6f),
                qs = floatArrayOf(0.96f, 1.12f, 1.35f, 1.80f, 1.55f, 1.32f, 1.22f, 1.26f, 1.42f, 1.00f)
            ),
            preampDb = 0.0f,
            autoPreamp = true,
            bassBoostPercent = 14f,
            virtualizerPercent = 16f,
            subBassPunchPercent = 22f,
            fidelityEnhancerPercent = 20f,
            mbcEnabled = true,
            highPassHz = 35f,
            limiterEnabled = true,
            stageMode = EqStageMode.DUAL_PRE_POST
        )
    )

    fun resolveCanonicalId(id: String): String = LEGACY_ID_ALIASES[id] ?: id

    fun findById(id: String): EqPreset? {
        val canonical = resolveCanonicalId(id)
        return ALL.firstOrNull { it.id == canonical }
    }

    fun isGenrePreset(preset: EqPreset): Boolean {
        val cat = preset.category.lowercase()
        return preset.isBuiltIn && (
            cat.contains("genre") ||
                cat.contains("bass") ||
                cat.contains("club")
            )
    }

    fun isGamingOrPodcastPreset(preset: EqPreset): Boolean {
        val cat = preset.category.lowercase()
        val id = preset.id.lowercase()
        return preset.isBuiltIn && (
            cat.contains("gaming") ||
                cat.contains("podcast") ||
                cat.contains("voice") ||
                cat.contains("cinema") ||
                id.contains("gaming") ||
                id.contains("podcast") ||
                id.contains("audiobook")
            )
    }

    fun shortDisplayName(preset: EqPreset, maxChars: Int = 14): String {
        val base = preset.name
            .substringBefore(" (")
            .substringBefore(" —")
            .replace(" Reference", "")
            .replace(" Signature", "")
            .trim()
        return if (base.length <= maxChars) base else base.take(maxChars - 1).trimEnd() + "…"
    }
}
