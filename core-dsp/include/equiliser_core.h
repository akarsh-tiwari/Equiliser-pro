#ifndef EQUILISER_CORE_H
#define EQUILISER_CORE_H

#include <stddef.h>
#include <stdint.h>

#if defined(_WIN32) || defined(__CYGWIN__)
  #if defined(EQ_CORE_BUILDING_SHARED)
    #define EQ_CORE_API __declspec(dllexport)
  #elif defined(EQ_CORE_USING_SHARED)
    #define EQ_CORE_API __declspec(dllimport)
  #else
    #define EQ_CORE_API
  #endif
#else
  #if defined(EQ_CORE_BUILDING_SHARED)
    #define EQ_CORE_API __attribute__((visibility("default")))
  #else
    #define EQ_CORE_API
  #endif
#endif

#ifdef __cplusplus
extern "C" {
#endif

#define EQ_CORE_VERSION_MAJOR 1
#define EQ_CORE_VERSION_MINOR 1
#define EQ_CORE_VERSION_PATCH 6

#define EQ_CORE_ISO_BAND_COUNT 10
#define EQ_CORE_PRO_PEQ_MAX_BANDS 16
#define EQ_CORE_DYN_EQ_MAX_BANDS 8
#define EQ_CORE_MS_MAX_BANDS 6
#define EQ_CORE_RESONANCE_BAND_COUNT 24
#define EQ_CORE_MULTIBAND_MAX_BANDS 4
#define EQ_CORE_LTAS_BAND_COUNT 16

typedef struct EqCoreHandle EqCoreHandle;

typedef enum EqCoreStatus {
    EQ_CORE_OK = 0,
    EQ_CORE_ERR_INVALID_ARG = -1,
    EQ_CORE_ERR_BUFFER_TOO_SMALL = -2,
    EQ_CORE_ERR_PARSE_FAILED = -3,
    EQ_CORE_ERR_UNSUPPORTED_FORMAT = -4,
    EQ_CORE_ERR_OUT_OF_MEMORY = -5
} EqCoreStatus;

typedef enum EqCoreFilterType {
    EQ_FILTER_PEAK = 0,
    EQ_FILTER_LOW_SHELF = 1,
    EQ_FILTER_HIGH_SHELF = 2,
    EQ_FILTER_NOTCH = 3,
    EQ_FILTER_HPF = 4,
    EQ_FILTER_LPF = 5,
    EQ_FILTER_BANDPASS = 6,
    EQ_FILTER_ALLPASS = 7
} EqCoreFilterType;

typedef enum EqCorePhaseMode {
    EQ_PHASE_MINIMUM = 0,
    EQ_PHASE_LINEAR_FFT = 1
} EqCorePhaseMode;

typedef enum EqCoreExciterMode {
    EQ_EXCITER_CLEAN_DIGITAL = 0,
    EQ_EXCITER_WARM_TUBE = 1,
    EQ_EXCITER_CONSOLE_PUNCH = 2,
    EQ_EXCITER_TAPE_WARMTH = 3
} EqCoreExciterMode;

typedef enum EqCorePeqFormat {
    EQ_FORMAT_AUTO = 0,
    EQ_FORMAT_APO = 1,
    EQ_FORMAT_PEACE = 2,
    EQ_FORMAT_ROON = 3
} EqCorePeqFormat;

typedef struct EqCoreBandParam {
    int32_t enabled;
    int32_t type;       /* EqCoreFilterType */
    double frequency_hz;
    double gain_db;
    double q;
} EqCoreBandParam;

typedef struct EqCoreDynamicBandParam {
    int32_t enabled;
    double frequency_hz;
    double q;
    double threshold_db;
    double ratio;
    double max_cut_db;
    double attack_ms;
    double release_ms;
} EqCoreDynamicBandParam;

typedef struct EqCoreMultibandBandParam {
    int32_t enabled;
    double threshold_db;
    double ratio;
    double attack_ms;
    double release_ms;
    double makeup_db;
} EqCoreMultibandBandParam;

typedef struct EqCoreParams {
    /* Global master controls */
    int32_t bypassed;
    int32_t silence_gate_enabled;
    double silence_threshold_dbfs;
    double preamp_db;
    int32_t auto_preamp_enabled;

    /* (a) Fixed 10 ISO bands + 16-band Pro PEQ + Phase switch */
    int32_t iso_eq_enabled;
    double iso_gains_db[EQ_CORE_ISO_BAND_COUNT];
    int32_t pro_peq_enabled;
    int32_t pro_peq_band_count;
    EqCoreBandParam pro_peq_bands[EQ_CORE_PRO_PEQ_MAX_BANDS];
    int32_t phase_mode; /* EqCorePhaseMode */

    /* (b) Dynamic EQ + 24-band Sibilance/Resonance Suppressor */
    int32_t dynamic_eq_enabled;
    int32_t dynamic_eq_band_count;
    EqCoreDynamicBandParam dynamic_eq_bands[EQ_CORE_DYN_EQ_MAX_BANDS];
    int32_t resonance_suppressor_enabled;
    double resonance_depth;      /* 0.0 .. 1.0 */
    double resonance_sharpness;  /* 0.0 .. 1.0 */
    double resonance_sibilance_bias; /* 0.0 .. 1.0 */

    /* (c) Mid/Side Independent EQ + Mono Sub-Bass */
    int32_t ms_eq_enabled;
    int32_t ms_mid_band_count;
    EqCoreBandParam ms_mid_bands[EQ_CORE_MS_MAX_BANDS];
    int32_t ms_side_band_count;
    EqCoreBandParam ms_side_bands[EQ_CORE_MS_MAX_BANDS];
    double stereo_width;         /* 0.0 .. 2.0 (1.0 = unity) */
    double mono_bass_cutoff_hz;  /* 0.0 = off, else 40..250 Hz */

    /* (d) FIR Convolver (.wav IR engine) */
    int32_t convolver_enabled;
    double convolver_wet;        /* 0.0 .. 1.0 */
    double convolver_gain_db;

    /* (e) Psychoacoustic Sub-Harmonic Virtual Bass & Speaker Excursion Protection */
    int32_t virtual_bass_enabled;
    double virtual_bass_amount;  /* 0.0 .. 1.0 */
    double virtual_bass_drive;   /* 0.0 .. 1.0 */
    int32_t excursion_protection_enabled;
    double excursion_hpf_hz;     /* default 45.0 Hz */

    /* (f) 3/4-Band Linkwitz-Riley Multiband Dynamic Compressor */
    int32_t multiband_enabled;
    int32_t multiband_count;     /* 3 or 4 */
    double multiband_crossovers_hz[3]; /* [180, 1200, 4800] */
    EqCoreMultibandBandParam multiband_bands[EQ_CORE_MULTIBAND_MAX_BANDS];

    /* (g) ITU-R BS.1770 4x True-Peak Limiter & -14 LUFS Normalizer */
    int32_t loudness_norm_enabled;
    double target_lufs;          /* default -14.0 */
    int32_t true_peak_limiter_enabled;
    double limiter_ceiling_dbfs; /* default -0.5 */
    double limiter_release_ms;   /* default 60.0 */

    /* (h) Fletcher-Munson Adaptive Auto-Loudness */
    int32_t auto_loudness_enabled;
    double listening_volume_pct; /* 0.0 .. 100.0 */

    /* (i) Analog Console, Tape & Tube Harmonic Exciter */
    int32_t exciter_mode;        /* EqCoreExciterMode */
    double exciter_drive;        /* 0.0 .. 1.0 */
    double exciter_mix;          /* 0.0 .. 1.0 */

    /* (k) BS2B Crossfeed & SOFA Binaural HRTF */
    int32_t bs2b_enabled;
    double bs2b_cutoff_hz;       /* default 700.0 */
    double bs2b_feed_db;         /* default 4.5 */
    int32_t hrtf_enabled;
    double hrtf_azimuth_deg;     /* -180 .. +180 */
    double hrtf_elevation_deg;   /* -45 .. +90 */
    double hrtf_wet;             /* 0.0 .. 1.0 */
} EqCoreParams;

typedef struct EqCoreTelemetry {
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
} EqCoreTelemetry;

typedef struct EqCoreParsedPeq {
    double preamp_db;
    int32_t band_count;
    EqCoreBandParam bands[EQ_CORE_PRO_PEQ_MAX_BANDS];
} EqCoreParsedPeq;

typedef struct EqCoreLtasMatchResult {
    int32_t valid;
    int32_t band_count;
    double reference_frames;
    double target_frames;
    double reference_spectrum_db[EQ_CORE_LTAS_BAND_COUNT];
    double target_spectrum_db[EQ_CORE_LTAS_BAND_COUNT];
    EqCoreBandParam match_bands[EQ_CORE_LTAS_BAND_COUNT];
} EqCoreLtasMatchResult;

/* Lifecycle */
EQ_CORE_API const char* eq_core_version_string(void);
EQ_CORE_API EqCoreHandle* eq_core_create(double sample_rate, uint32_t max_block_size);
EQ_CORE_API void eq_core_destroy(EqCoreHandle* handle);
EQ_CORE_API int32_t eq_core_reset(EqCoreHandle* handle);
EQ_CORE_API int32_t eq_core_set_sample_rate(EqCoreHandle* handle, double sample_rate);

/* Lock-free parameter snapshot API */
EQ_CORE_API void eq_core_default_params(EqCoreParams* out_params);
EQ_CORE_API int32_t eq_core_set_params(EqCoreHandle* handle, const EqCoreParams* params);
EQ_CORE_API int32_t eq_core_get_params(const EqCoreHandle* handle, EqCoreParams* out_params);

/* Real-time zero-allocation audio processing */
EQ_CORE_API int32_t eq_core_process_planar_f32(
    EqCoreHandle* handle,
    float* left,
    float* right,
    uint32_t frame_count
);

EQ_CORE_API int32_t eq_core_process_planar_f64(
    EqCoreHandle* handle,
    double* left,
    double* right,
    uint32_t frame_count
);

EQ_CORE_API int32_t eq_core_process_interleaved_f32(
    EqCoreHandle* handle,
    float* interleaved_lr,
    uint32_t frame_count
);

/* Lock-free telemetry read */
EQ_CORE_API int32_t eq_core_get_telemetry(const EqCoreHandle* handle, EqCoreTelemetry* out_telemetry);

/* Equalizer APO (.txt), Peace EQ, and Roon PEQ parser / exporter */
EQ_CORE_API int32_t eq_core_parse_peq_text(
    const char* text,
    size_t text_len,
    int32_t format_hint,
    EqCoreParsedPeq* out_result
);

EQ_CORE_API int32_t eq_core_export_apo_text(
    const EqCoreParams* params,
    char* out_buffer,
    size_t out_buffer_capacity,
    size_t* out_written_len
);

/* FIR Convolver (.wav Impulse Response) */
EQ_CORE_API int32_t eq_core_load_ir_wav(
    EqCoreHandle* handle,
    const uint8_t* wav_bytes,
    size_t wav_size
);

EQ_CORE_API int32_t eq_core_load_ir_pcm(
    EqCoreHandle* handle,
    const float* left_ir,
    const float* right_ir,
    uint32_t ir_frames
);

EQ_CORE_API int32_t eq_core_clear_ir(EqCoreHandle* handle);

/* Reference Track "Auto-Master" LTAS Match EQ */
EQ_CORE_API int32_t eq_core_ltas_begin_reference(EqCoreHandle* handle);
EQ_CORE_API int32_t eq_core_ltas_feed_reference(
    EqCoreHandle* handle,
    const float* left,
    const float* right,
    uint32_t frame_count
);
EQ_CORE_API int32_t eq_core_ltas_begin_target(EqCoreHandle* handle);
EQ_CORE_API int32_t eq_core_ltas_feed_target(
    EqCoreHandle* handle,
    const float* left,
    const float* right,
    uint32_t frame_count
);
EQ_CORE_API int32_t eq_core_ltas_compute_match_eq(
    EqCoreHandle* handle,
    double max_gain_db,
    EqCoreLtasMatchResult* out_result
);

/* SOFA / Binaural HRTF custom HRIR loader */
EQ_CORE_API int32_t eq_core_load_hrtf_ir(
    EqCoreHandle* handle,
    const float* left_hrir,
    const float* right_hrir,
    uint32_t hrir_frames
);

#ifdef __cplusplus
}
#endif

#endif /* EQUILISER_CORE_H */
