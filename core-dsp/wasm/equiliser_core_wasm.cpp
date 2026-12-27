#include "equiliser_core.h"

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
    eq_core_default_params(&p);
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
