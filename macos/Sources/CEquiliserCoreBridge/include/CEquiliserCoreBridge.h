#ifndef C_EQUILISER_CORE_BRIDGE_H
#define C_EQUILISER_CORE_BRIDGE_H

#include <stdbool.h>
#include <stddef.h>
#include <stdint.h>

#ifdef __cplusplus
extern "C" {
#endif

typedef struct EqCoreBridgeHandle EqCoreBridgeHandle;

typedef struct EqCoreBridgeTelemetry {
    double input_rms_dbfs;
    double output_rms_dbfs;
    double output_true_peak_dbfs;
    double momentary_lufs;
    double short_term_lufs;
    double integrated_lufs;
    double limiter_gain_reduction_db;
    double resonance_avg_reduction_db;
    double auto_preamp_applied_db;
    int32_t silence_gate_active;
    int32_t latency_samples;
    int32_t active_phase_mode;
    double sample_rate;
} EqCoreBridgeTelemetry;

/* Attempt to dynamically load libequiliser_core.dylib from an explicit path or standard search paths. */
bool eq_core_bridge_load(const char* dylib_path);
bool eq_core_bridge_is_loaded(void);
const char* eq_core_bridge_version(void);

EqCoreBridgeHandle* eq_core_bridge_create(double sample_rate, uint32_t max_block_size);
void eq_core_bridge_destroy(EqCoreBridgeHandle* handle);
void eq_core_bridge_reset(EqCoreBridgeHandle* handle);

int32_t eq_core_bridge_apply_basic_params(
    EqCoreBridgeHandle* handle,
    bool bypassed,
    double preamp_db,
    bool auto_preamp,
    const double* iso_gains_10,
    int32_t phase_mode,
    bool resonance_enabled,
    double resonance_depth,
    bool virtual_bass_enabled,
    double virtual_bass_amount,
    bool excursion_hpf_enabled,
    double excursion_hpf_hz,
    bool multiband_enabled,
    bool loudness_norm_enabled,
    double target_lufs,
    bool limiter_enabled,
    double limiter_ceiling_dbfs,
    bool auto_loudness_enabled,
    double listening_volume_pct,
    int32_t exciter_mode,
    double exciter_drive,
    double exciter_mix,
    bool bs2b_enabled,
    bool hrtf_enabled,
    double hrtf_azimuth_deg,
    double hrtf_elevation_deg
);

int32_t eq_core_bridge_apply_studio_fx(
    EqCoreBridgeHandle* handle,
    bool dynamic_eq_enabled,
    double dynamic_eq_threshold_db,
    bool mid_side_enabled,
    double mid_gain_db,
    double side_gain_db,
    double stereo_width,
    double mono_bass_cutoff_hz,
    bool convolver_enabled,
    double convolver_wet,
    double convolver_gain_db
);

int32_t eq_core_bridge_load_ir_pcm(
    EqCoreBridgeHandle* handle,
    const float* left_ir,
    const float* right_ir,
    uint32_t ir_frames
);

int32_t eq_core_bridge_load_hrtf_ir(
    EqCoreBridgeHandle* handle,
    const float* left_hrir,
    const float* right_hrir,
    uint32_t hrir_frames
);

int32_t eq_core_bridge_process_planar_f32(
    EqCoreBridgeHandle* handle,
    float* left,
    float* right,
    uint32_t frame_count
);

int32_t eq_core_bridge_get_telemetry(
    const EqCoreBridgeHandle* handle,
    EqCoreBridgeTelemetry* out_telemetry
);

#ifdef __cplusplus
}
#endif

#endif /* C_EQUILISER_CORE_BRIDGE_H */
