#include "equiliser_core.h"

#include <algorithm>
#include <cstdint>
#include <cstring>

#if defined(__EMSCRIPTEN__)
  #include <emscripten/emscripten.h>
  #define EQ_WASM_EXPORT EMSCRIPTEN_KEEPALIVE
#else
  #define EQ_WASM_EXPORT
#endif

extern "C" {

EQ_WASM_EXPORT const char* eq_wasm_version(void) {
    return eq_core_version_string();
}

EQ_WASM_EXPORT EqCoreHandle* eq_wasm_create(double sample_rate, uint32_t max_block_size) {
    return eq_core_create(sample_rate, max_block_size);
}

EQ_WASM_EXPORT void eq_wasm_destroy(EqCoreHandle* handle) {
    eq_core_destroy(handle);
}

EQ_WASM_EXPORT int32_t eq_wasm_reset(EqCoreHandle* handle) {
    return eq_core_reset(handle);
}

EQ_WASM_EXPORT int32_t eq_wasm_set_basic_params(
    EqCoreHandle* handle,
    int32_t bypassed,
    double preamp_db,
    int32_t auto_preamp,
    const double* iso_gains_10,
    int32_t phase_mode,
    int32_t resonance_enabled,
    double resonance_depth,
    int32_t virtual_bass_enabled,
    double virtual_bass_amount,
    int32_t excursion_enabled,
    double excursion_hpf_hz,
    int32_t multiband_enabled,
    int32_t loudness_norm_enabled,
    double target_lufs,
    int32_t limiter_enabled,
    double limiter_ceiling_dbfs,
    int32_t auto_loudness_enabled,
    double listening_volume_pct,
    int32_t exciter_mode,
    double exciter_drive,
    double exciter_mix,
    int32_t bs2b_enabled,
    int32_t hrtf_enabled,
    double hrtf_azimuth_deg,
    double hrtf_elevation_deg
) {
    if (!handle) {
        return EQ_CORE_ERR_INVALID_ARG;
    }
    EqCoreParams p{};
    if (eq_core_get_params(handle, &p) != EQ_CORE_OK) {
        eq_core_default_params(&p);
    }
    p.bypassed = bypassed;
    p.preamp_db = preamp_db;
    p.auto_preamp_enabled = auto_preamp;
    if (iso_gains_10) {
        for (int i = 0; i < EQ_CORE_ISO_BAND_COUNT; ++i) {
            p.iso_gains_db[i] = iso_gains_10[i];
        }
    }
    p.phase_mode = phase_mode;
    p.resonance_suppressor_enabled = resonance_enabled;
    p.resonance_depth = resonance_depth;
    p.virtual_bass_enabled = virtual_bass_enabled;
    p.virtual_bass_amount = virtual_bass_amount;
    p.excursion_protection_enabled = excursion_enabled;
    p.excursion_hpf_hz = excursion_hpf_hz;
    p.multiband_enabled = multiband_enabled;
    p.loudness_norm_enabled = loudness_norm_enabled;
    p.target_lufs = target_lufs;
    p.true_peak_limiter_enabled = limiter_enabled;
    p.limiter_ceiling_dbfs = limiter_ceiling_dbfs;
    p.auto_loudness_enabled = auto_loudness_enabled;
    p.listening_volume_pct = listening_volume_pct;
    p.exciter_mode = exciter_mode;
    p.exciter_drive = exciter_drive;
    p.exciter_mix = exciter_mix;
    p.bs2b_enabled = bs2b_enabled;
    p.hrtf_enabled = hrtf_enabled;
    p.hrtf_azimuth_deg = hrtf_azimuth_deg;
    p.hrtf_elevation_deg = hrtf_elevation_deg;
    return eq_core_set_params(handle, &p);
}

EQ_WASM_EXPORT int32_t eq_wasm_set_pro_peq(
    EqCoreHandle* handle,
    int32_t enabled,
    int32_t phase_mode,
    int32_t band_count,
    const int32_t* types_i32,
    const double* freqs_hz,
    const double* gains_db,
    const double* qs,
    const int32_t* band_enabled_i32
) {
    if (!handle) {
        return EQ_CORE_ERR_INVALID_ARG;
    }
    EqCoreParams p{};
    if (eq_core_get_params(handle, &p) != EQ_CORE_OK) {
        eq_core_default_params(&p);
    }
    const int32_t clamped_count = std::clamp(band_count, 0, EQ_CORE_PRO_PEQ_MAX_BANDS);
    p.pro_peq_enabled = enabled ? 1 : 0;
    p.phase_mode = (phase_mode == EQ_PHASE_LINEAR_FFT) ? EQ_PHASE_LINEAR_FFT : EQ_PHASE_MINIMUM;
    p.pro_peq_band_count = clamped_count;
    for (int32_t i = 0; i < EQ_CORE_PRO_PEQ_MAX_BANDS; ++i) {
        if (i < clamped_count && freqs_hz && gains_db && qs) {
            p.pro_peq_bands[i].enabled = band_enabled_i32 ? (band_enabled_i32[i] ? 1 : 0) : 1;
            p.pro_peq_bands[i].type = types_i32 ? types_i32[i] : EQ_FILTER_PEAK;
            p.pro_peq_bands[i].frequency_hz = freqs_hz[i];
            p.pro_peq_bands[i].gain_db = gains_db[i];
            p.pro_peq_bands[i].q = qs[i];
        } else {
            p.pro_peq_bands[i].enabled = 0;
            p.pro_peq_bands[i].type = EQ_FILTER_PEAK;
            p.pro_peq_bands[i].frequency_hz = 1000.0;
            p.pro_peq_bands[i].gain_db = 0.0;
            p.pro_peq_bands[i].q = 1.41;
        }
    }
    return eq_core_set_params(handle, &p);
}

EQ_WASM_EXPORT int32_t eq_wasm_set_dynamic_eq(
    EqCoreHandle* handle,
    int32_t enabled,
    int32_t band_count,
    const double* freqs_hz,
    const double* qs,
    const double* thresholds_db,
    const double* ratios,
    const double* max_cuts_db,
    const double* attacks_ms,
    const double* releases_ms,
    const int32_t* band_enabled_i32
) {
    if (!handle) {
        return EQ_CORE_ERR_INVALID_ARG;
    }
    EqCoreParams p{};
    if (eq_core_get_params(handle, &p) != EQ_CORE_OK) {
        eq_core_default_params(&p);
    }
    const int32_t clamped_count = std::clamp(band_count, 0, EQ_CORE_DYN_EQ_MAX_BANDS);
    p.dynamic_eq_enabled = enabled ? 1 : 0;
    p.dynamic_eq_band_count = clamped_count;
    for (int32_t i = 0; i < EQ_CORE_DYN_EQ_MAX_BANDS; ++i) {
        if (i < clamped_count && freqs_hz && qs && thresholds_db && ratios) {
            p.dynamic_eq_bands[i].enabled = band_enabled_i32 ? (band_enabled_i32[i] ? 1 : 0) : 1;
            p.dynamic_eq_bands[i].frequency_hz = freqs_hz[i];
            p.dynamic_eq_bands[i].q = qs[i];
            p.dynamic_eq_bands[i].threshold_db = thresholds_db[i];
            p.dynamic_eq_bands[i].ratio = ratios[i];
            p.dynamic_eq_bands[i].max_cut_db = max_cuts_db ? max_cuts_db[i] : 6.0;
            p.dynamic_eq_bands[i].attack_ms = attacks_ms ? attacks_ms[i] : 10.0;
            p.dynamic_eq_bands[i].release_ms = releases_ms ? releases_ms[i] : 120.0;
        } else {
            p.dynamic_eq_bands[i].enabled = 0;
        }
    }
    return eq_core_set_params(handle, &p);
}

EQ_WASM_EXPORT int32_t eq_wasm_set_mid_side(
    EqCoreHandle* handle,
    int32_t enabled,
    double stereo_width,
    double mono_bass_cutoff_hz,
    int32_t mid_band_count,
    const int32_t* mid_types,
    const double* mid_freqs,
    const double* mid_gains,
    const double* mid_qs,
    int32_t side_band_count,
    const int32_t* side_types,
    const double* side_freqs,
    const double* side_gains,
    const double* side_qs
) {
    if (!handle) {
        return EQ_CORE_ERR_INVALID_ARG;
    }
    EqCoreParams p{};
    if (eq_core_get_params(handle, &p) != EQ_CORE_OK) {
        eq_core_default_params(&p);
    }
    p.ms_eq_enabled = enabled ? 1 : 0;
    p.stereo_width = std::clamp(stereo_width, 0.0, 2.0);
    p.mono_bass_cutoff_hz = (mono_bass_cutoff_hz <= 0.0) ? 0.0 : std::clamp(mono_bass_cutoff_hz, 40.0, 250.0);

    const int32_t clamped_mid = std::clamp(mid_band_count, 0, EQ_CORE_MS_MAX_BANDS);
    p.ms_mid_band_count = clamped_mid;
    for (int32_t i = 0; i < EQ_CORE_MS_MAX_BANDS; ++i) {
        if (i < clamped_mid && mid_freqs && mid_gains && mid_qs) {
            p.ms_mid_bands[i].enabled = 1;
            p.ms_mid_bands[i].type = mid_types ? mid_types[i] : EQ_FILTER_PEAK;
            p.ms_mid_bands[i].frequency_hz = mid_freqs[i];
            p.ms_mid_bands[i].gain_db = mid_gains[i];
            p.ms_mid_bands[i].q = mid_qs[i];
        } else {
            p.ms_mid_bands[i].enabled = 0;
        }
    }

    const int32_t clamped_side = std::clamp(side_band_count, 0, EQ_CORE_MS_MAX_BANDS);
    p.ms_side_band_count = clamped_side;
    for (int32_t i = 0; i < EQ_CORE_MS_MAX_BANDS; ++i) {
        if (i < clamped_side && side_freqs && side_gains && side_qs) {
            p.ms_side_bands[i].enabled = 1;
            p.ms_side_bands[i].type = side_types ? side_types[i] : EQ_FILTER_PEAK;
            p.ms_side_bands[i].frequency_hz = side_freqs[i];
            p.ms_side_bands[i].gain_db = side_gains[i];
            p.ms_side_bands[i].q = side_qs[i];
        } else {
            p.ms_side_bands[i].enabled = 0;
        }
    }

    return eq_core_set_params(handle, &p);
}

EQ_WASM_EXPORT int32_t eq_wasm_set_convolver(
    EqCoreHandle* handle,
    int32_t enabled,
    double wet,
    double gain_db
) {
    if (!handle) {
        return EQ_CORE_ERR_INVALID_ARG;
    }
    EqCoreParams p{};
    if (eq_core_get_params(handle, &p) != EQ_CORE_OK) {
        eq_core_default_params(&p);
    }
    p.convolver_enabled = enabled ? 1 : 0;
    p.convolver_wet = std::clamp(wet, 0.0, 1.0);
    p.convolver_gain_db = std::clamp(gain_db, -24.0, 24.0);
    return eq_core_set_params(handle, &p);
}

EQ_WASM_EXPORT int32_t eq_wasm_process_planar_f32(
    EqCoreHandle* handle,
    float* left,
    float* right,
    uint32_t frame_count
) {
    return eq_core_process_planar_f32(handle, left, right, frame_count);
}

EQ_WASM_EXPORT int32_t eq_wasm_load_ir_wav(
    EqCoreHandle* handle,
    const uint8_t* wav_bytes,
    size_t wav_size
) {
    return eq_core_load_ir_wav(handle, wav_bytes, wav_size);
}

EQ_WASM_EXPORT int32_t eq_wasm_load_ir_pcm(
    EqCoreHandle* handle,
    const float* left_ir,
    const float* right_ir,
    uint32_t ir_frames
) {
    return eq_core_load_ir_pcm(handle, left_ir, right_ir, ir_frames);
}

EQ_WASM_EXPORT int32_t eq_wasm_clear_ir(EqCoreHandle* handle) {
    return eq_core_clear_ir(handle);
}

EQ_WASM_EXPORT int32_t eq_wasm_load_hrtf_ir(
    EqCoreHandle* handle,
    const float* left_hrir,
    const float* right_hrir,
    uint32_t hrir_frames
) {
    return eq_core_load_hrtf_ir(handle, left_hrir, right_hrir, hrir_frames);
}

EQ_WASM_EXPORT int32_t eq_wasm_ltas_begin_reference(EqCoreHandle* handle) {
    return eq_core_ltas_begin_reference(handle);
}

EQ_WASM_EXPORT int32_t eq_wasm_ltas_feed_reference(
    EqCoreHandle* handle,
    const float* left,
    const float* right,
    uint32_t frame_count
) {
    return eq_core_ltas_feed_reference(handle, left, right, frame_count);
}

EQ_WASM_EXPORT int32_t eq_wasm_ltas_begin_target(EqCoreHandle* handle) {
    return eq_core_ltas_begin_target(handle);
}

EQ_WASM_EXPORT int32_t eq_wasm_ltas_feed_target(
    EqCoreHandle* handle,
    const float* left,
    const float* right,
    uint32_t frame_count
) {
    return eq_core_ltas_feed_target(handle, left, right, frame_count);
}

EQ_WASM_EXPORT int32_t eq_wasm_ltas_compute_match_eq(
    EqCoreHandle* handle,
    double max_gain_db,
    int32_t apply_to_pro_peq,
    double* out_freqs_16,
    double* out_gains_16,
    double* out_qs_16
) {
    if (!handle) {
        return EQ_CORE_ERR_INVALID_ARG;
    }
    EqCoreLtasMatchResult res{};
    const int32_t st = eq_core_ltas_compute_match_eq(handle, max_gain_db, &res);
    if (st != EQ_CORE_OK) {
        return st;
    }
    const int32_t count = std::clamp(res.band_count, 0, EQ_CORE_LTAS_BAND_COUNT);
    for (int32_t i = 0; i < EQ_CORE_LTAS_BAND_COUNT; ++i) {
        if (out_freqs_16) out_freqs_16[i] = (i < count) ? res.match_bands[i].frequency_hz : 0.0;
        if (out_gains_16) out_gains_16[i] = (i < count) ? res.match_bands[i].gain_db : 0.0;
        if (out_qs_16) out_qs_16[i] = (i < count) ? res.match_bands[i].q : 1.41;
    }
    if (apply_to_pro_peq && res.valid && count > 0) {
        EqCoreParams p{};
        if (eq_core_get_params(handle, &p) != EQ_CORE_OK) {
            eq_core_default_params(&p);
        }
        p.pro_peq_enabled = 1;
        p.pro_peq_band_count = std::min(count, EQ_CORE_PRO_PEQ_MAX_BANDS);
        for (int32_t i = 0; i < p.pro_peq_band_count; ++i) {
            p.pro_peq_bands[i] = res.match_bands[i];
        }
        eq_core_set_params(handle, &p);
    }
    return count;
}

EQ_WASM_EXPORT int32_t eq_wasm_get_telemetry_array(
    const EqCoreHandle* handle,
    double* out_9_doubles
) {
    if (!handle || !out_9_doubles) {
        return EQ_CORE_ERR_INVALID_ARG;
    }
    EqCoreTelemetry t{};
    const int32_t st = eq_core_get_telemetry(handle, &t);
    if (st != EQ_CORE_OK) {
        return st;
    }
    out_9_doubles[0] = t.input_rms_dbfs;
    out_9_doubles[1] = t.output_rms_dbfs;
    out_9_doubles[2] = t.output_true_peak_dbfs;
    out_9_doubles[3] = t.momentary_lufs;
    out_9_doubles[4] = t.short_term_lufs;
    out_9_doubles[5] = t.integrated_lufs;
    out_9_doubles[6] = t.limiter_gain_reduction_db;
    out_9_doubles[7] = t.resonance_avg_reduction_db;
    out_9_doubles[8] = static_cast<double>(t.latency_samples);
    return EQ_CORE_OK;
}

} // extern "C"
