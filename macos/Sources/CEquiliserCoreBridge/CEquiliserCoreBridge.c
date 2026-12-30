#include "CEquiliserCoreBridge.h"

#include <dlfcn.h>
#include <pthread.h>
#include <string.h>

static pthread_mutex_t g_bridge_load_mutex = PTHREAD_MUTEX_INITIALIZER;

/* Exact ABI mirror of core-dsp/include/equiliser_core.h structs for dynamic loading */
#define EQ_BRIDGE_ISO_COUNT 10
#define EQ_BRIDGE_PRO_PEQ_MAX 16
#define EQ_BRIDGE_DYN_EQ_MAX 8
#define EQ_BRIDGE_MS_MAX 6
#define EQ_BRIDGE_MB_MAX 4

typedef struct EqBridgeBandParam {
    int32_t enabled;
    int32_t type;
    double frequency_hz;
    double gain_db;
    double q;
} EqBridgeBandParam;

typedef struct EqBridgeDynamicBandParam {
    int32_t enabled;
    double frequency_hz;
    double q;
    double threshold_db;
    double ratio;
    double max_cut_db;
    double attack_ms;
    double release_ms;
} EqBridgeDynamicBandParam;

typedef struct EqBridgeMultibandBandParam {
    int32_t enabled;
    double threshold_db;
    double ratio;
    double attack_ms;
    double release_ms;
    double makeup_db;
} EqBridgeMultibandBandParam;

typedef struct EqBridgeParams {
    int32_t bypassed;
    int32_t silence_gate_enabled;
    double silence_threshold_dbfs;
    double preamp_db;
    int32_t auto_preamp_enabled;

    int32_t iso_eq_enabled;
    double iso_gains_db[EQ_BRIDGE_ISO_COUNT];
    int32_t pro_peq_enabled;
    int32_t pro_peq_band_count;
    EqBridgeBandParam pro_peq_bands[EQ_BRIDGE_PRO_PEQ_MAX];
    int32_t phase_mode;

    int32_t dynamic_eq_enabled;
    int32_t dynamic_eq_band_count;
    EqBridgeDynamicBandParam dynamic_eq_bands[EQ_BRIDGE_DYN_EQ_MAX];
    int32_t resonance_suppressor_enabled;
    double resonance_depth;
    double resonance_sharpness;
    double resonance_sibilance_bias;

    int32_t ms_eq_enabled;
    int32_t ms_mid_band_count;
    EqBridgeBandParam ms_mid_bands[EQ_BRIDGE_MS_MAX];
    int32_t ms_side_band_count;
    EqBridgeBandParam ms_side_bands[EQ_BRIDGE_MS_MAX];
    double stereo_width;
    double mono_bass_cutoff_hz;

    int32_t convolver_enabled;
    double convolver_wet;
    double convolver_gain_db;

    int32_t virtual_bass_enabled;
    double virtual_bass_amount;
    double virtual_bass_drive;
    int32_t excursion_protection_enabled;
    double excursion_hpf_hz;

    int32_t multiband_enabled;
    int32_t multiband_count;
    double multiband_crossovers_hz[3];
    EqBridgeMultibandBandParam multiband_bands[EQ_BRIDGE_MB_MAX];

    int32_t loudness_norm_enabled;
    double target_lufs;
    int32_t true_peak_limiter_enabled;
    double limiter_ceiling_dbfs;
    double limiter_release_ms;

    int32_t auto_loudness_enabled;
    double listening_volume_pct;

    int32_t exciter_mode;
    double exciter_drive;
    double exciter_mix;

    int32_t bs2b_enabled;
    double bs2b_cutoff_hz;
    double bs2b_feed_db;
    int32_t hrtf_enabled;
    double hrtf_azimuth_deg;
    double hrtf_elevation_deg;
    double hrtf_wet;
} EqBridgeParams;

typedef const char* (*FnVersion)(void);
typedef EqCoreBridgeHandle* (*FnCreate)(double, uint32_t);
typedef void (*FnDestroy)(EqCoreBridgeHandle*);
typedef int32_t (*FnReset)(EqCoreBridgeHandle*);
typedef void (*FnDefaultParams)(EqBridgeParams*);
typedef int32_t (*FnSetParams)(EqCoreBridgeHandle*, const EqBridgeParams*);
typedef int32_t (*FnGetParams)(const EqCoreBridgeHandle*, EqBridgeParams*);
typedef int32_t (*FnProcessPlanarF32)(EqCoreBridgeHandle*, float*, float*, uint32_t);
typedef int32_t (*FnGetTelemetry)(const EqCoreBridgeHandle*, EqCoreBridgeTelemetry*);
typedef int32_t (*FnLoadIrPcm)(EqCoreBridgeHandle*, const float*, const float*, uint32_t);
typedef int32_t (*FnLoadHrtfIr)(EqCoreBridgeHandle*, const float*, const float*, uint32_t);

static void* g_dylib = NULL;
static FnVersion g_fn_version = NULL;
static FnCreate g_fn_create = NULL;
static FnDestroy g_fn_destroy = NULL;
static FnReset g_fn_reset = NULL;
static FnDefaultParams g_fn_default_params = NULL;
static FnSetParams g_fn_set_params = NULL;
static FnGetParams g_fn_get_params = NULL;
static FnProcessPlanarF32 g_fn_process_f32 = NULL;
static FnGetTelemetry g_fn_get_telemetry = NULL;
static FnLoadIrPcm g_fn_load_ir_pcm = NULL;
static FnLoadHrtfIr g_fn_load_hrtf_ir = NULL;

static bool try_bind_handle(void* lib) {
    if (!lib) return false;
    FnVersion fn_ver = (FnVersion)dlsym(lib, "eq_core_version_string");
    FnCreate fn_create = (FnCreate)dlsym(lib, "eq_core_create");
    FnDestroy fn_destroy = (FnDestroy)dlsym(lib, "eq_core_destroy");
    FnReset fn_reset = (FnReset)dlsym(lib, "eq_core_reset");
    FnDefaultParams fn_def = (FnDefaultParams)dlsym(lib, "eq_core_default_params");
    FnSetParams fn_set = (FnSetParams)dlsym(lib, "eq_core_set_params");
    FnGetParams fn_get = (FnGetParams)dlsym(lib, "eq_core_get_params");
    FnProcessPlanarF32 fn_proc = (FnProcessPlanarF32)dlsym(lib, "eq_core_process_planar_f32");
    FnGetTelemetry fn_tel = (FnGetTelemetry)dlsym(lib, "eq_core_get_telemetry");
    FnLoadIrPcm fn_ir = (FnLoadIrPcm)dlsym(lib, "eq_core_load_ir_pcm");
    FnLoadHrtfIr fn_hrtf = (FnLoadHrtfIr)dlsym(lib, "eq_core_load_hrtf_ir");
    if (!fn_ver || !fn_create || !fn_destroy || !fn_reset || !fn_def || !fn_set || !fn_proc || !fn_tel) {
        dlclose(lib);
        return false;
    }
    g_dylib = lib;
    g_fn_version = fn_ver;
    g_fn_create = fn_create;
    g_fn_destroy = fn_destroy;
    g_fn_reset = fn_reset;
    g_fn_default_params = fn_def;
    g_fn_set_params = fn_set;
    g_fn_get_params = fn_get;
    g_fn_process_f32 = fn_proc;
    g_fn_get_telemetry = fn_tel;
    g_fn_load_ir_pcm = fn_ir;
    g_fn_load_hrtf_ir = fn_hrtf;
    return true;
}

bool eq_core_bridge_load(const char* dylib_path) {
    pthread_mutex_lock(&g_bridge_load_mutex);
    if (g_dylib != NULL) {
        pthread_mutex_unlock(&g_bridge_load_mutex);
        return true;
    }
    if (dylib_path != NULL && dylib_path[0] != '\0') {
        void* lib = dlopen(dylib_path, RTLD_NOW | RTLD_LOCAL);
        if (try_bind_handle(lib)) {
            pthread_mutex_unlock(&g_bridge_load_mutex);
            return true;
        }
    }
    static const char* kCandidates[] = {
        "@executable_path/../Frameworks/libequiliser_core.dylib",
        "@loader_path/../Frameworks/libequiliser_core.dylib"
#if defined(DEBUG)
        ,"core-dsp/build/libequiliser_core.dylib",
        "../core-dsp/build/libequiliser_core.dylib"
#endif
    };
    for (size_t i = 0; i < sizeof(kCandidates) / sizeof(kCandidates[0]); ++i) {
        void* lib = dlopen(kCandidates[i], RTLD_NOW | RTLD_LOCAL);
        if (try_bind_handle(lib)) {
            pthread_mutex_unlock(&g_bridge_load_mutex);
            return true;
        }
    }
    pthread_mutex_unlock(&g_bridge_load_mutex);
    return false;
}

bool eq_core_bridge_is_loaded(void) {
    return g_dylib != NULL;
}

const char* eq_core_bridge_version(void) {
    if (!g_fn_version) {
        return "fallback-accelerate";
    }
    return g_fn_version();
}

EqCoreBridgeHandle* eq_core_bridge_create(double sample_rate, uint32_t max_block_size) {
    if (!g_fn_create) {
        return NULL;
    }
    return g_fn_create(sample_rate, max_block_size);
}

void eq_core_bridge_destroy(EqCoreBridgeHandle* handle) {
    if (g_fn_destroy && handle) {
        g_fn_destroy(handle);
    }
}

void eq_core_bridge_reset(EqCoreBridgeHandle* handle) {
    if (g_fn_reset && handle) {
        (void)g_fn_reset(handle);
    }
}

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
) {
    if (!handle || !g_fn_default_params || !g_fn_set_params) {
        return -1;
    }
    EqBridgeParams p;
    if (!g_fn_get_params || g_fn_get_params(handle, &p) != 0) {
        g_fn_default_params(&p);
    }
    p.bypassed = bypassed ? 1 : 0;
    p.preamp_db = preamp_db;
    p.auto_preamp_enabled = auto_preamp ? 1 : 0;
    if (iso_gains_10 != NULL) {
        for (int i = 0; i < EQ_BRIDGE_ISO_COUNT; ++i) {
            p.iso_gains_db[i] = iso_gains_10[i];
        }
    }
    p.phase_mode = phase_mode;
    p.resonance_suppressor_enabled = resonance_enabled ? 1 : 0;
    p.resonance_depth = resonance_depth;
    p.virtual_bass_enabled = virtual_bass_enabled ? 1 : 0;
    p.virtual_bass_amount = virtual_bass_amount;
    p.excursion_protection_enabled = excursion_hpf_enabled ? 1 : 0;
    p.excursion_hpf_hz = excursion_hpf_hz;
    p.multiband_enabled = multiband_enabled ? 1 : 0;
    p.loudness_norm_enabled = loudness_norm_enabled ? 1 : 0;
    p.target_lufs = target_lufs;
    p.true_peak_limiter_enabled = limiter_enabled ? 1 : 0;
    p.limiter_ceiling_dbfs = limiter_ceiling_dbfs;
    p.auto_loudness_enabled = auto_loudness_enabled ? 1 : 0;
    p.listening_volume_pct = listening_volume_pct;
    p.exciter_mode = exciter_mode;
    p.exciter_drive = exciter_drive;
    p.exciter_mix = exciter_mix;
    p.bs2b_enabled = bs2b_enabled ? 1 : 0;
    p.hrtf_enabled = hrtf_enabled ? 1 : 0;
    p.hrtf_azimuth_deg = hrtf_azimuth_deg;
    p.hrtf_elevation_deg = hrtf_elevation_deg;
    return g_fn_set_params(handle, &p);
}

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
) {
    if (!handle || !g_fn_default_params || !g_fn_set_params) {
        return -1;
    }
    EqBridgeParams p;
    if (!g_fn_get_params || g_fn_get_params(handle, &p) != 0) {
        g_fn_default_params(&p);
    }
    p.dynamic_eq_enabled = dynamic_eq_enabled ? 1 : 0;
    if (dynamic_eq_enabled) {
        static const double kDynFreqs[3] = {250.0, 2800.0, 6800.0};
        p.dynamic_eq_band_count = 3;
        for (int i = 0; i < 3; ++i) {
            p.dynamic_eq_bands[i].enabled = 1;
            p.dynamic_eq_bands[i].frequency_hz = kDynFreqs[i];
            p.dynamic_eq_bands[i].q = 2.0;
            p.dynamic_eq_bands[i].threshold_db = dynamic_eq_threshold_db;
            p.dynamic_eq_bands[i].ratio = 2.6;
            p.dynamic_eq_bands[i].max_cut_db = 6.0;
            p.dynamic_eq_bands[i].attack_ms = 10.0;
            p.dynamic_eq_bands[i].release_ms = 110.0;
        }
    } else {
        p.dynamic_eq_band_count = 0;
    }
    p.ms_eq_enabled = mid_side_enabled ? 1 : 0;
    p.stereo_width = stereo_width;
    p.mono_bass_cutoff_hz = mono_bass_cutoff_hz;
    if (mid_side_enabled) {
        p.ms_mid_band_count = 1;
        p.ms_mid_bands[0].enabled = 1;
        p.ms_mid_bands[0].type = 0; /* Peak */
        p.ms_mid_bands[0].frequency_hz = 1200.0;
        p.ms_mid_bands[0].gain_db = mid_gain_db;
        p.ms_mid_bands[0].q = 0.9;
        p.ms_side_band_count = 1;
        p.ms_side_bands[0].enabled = 1;
        p.ms_side_bands[0].type = 2; /* High shelf */
        p.ms_side_bands[0].frequency_hz = 4200.0;
        p.ms_side_bands[0].gain_db = side_gain_db;
        p.ms_side_bands[0].q = 0.75;
    } else {
        p.ms_mid_band_count = 0;
        p.ms_side_band_count = 0;
    }
    p.convolver_enabled = convolver_enabled ? 1 : 0;
    p.convolver_wet = convolver_wet;
    p.convolver_gain_db = convolver_gain_db;
    return g_fn_set_params(handle, &p);
}

int32_t eq_core_bridge_load_ir_pcm(
    EqCoreBridgeHandle* handle,
    const float* left_ir,
    const float* right_ir,
    uint32_t ir_frames
) {
    if (!handle || !g_fn_load_ir_pcm || !left_ir || ir_frames == 0) {
        return -1;
    }
    return g_fn_load_ir_pcm(handle, left_ir, right_ir, ir_frames);
}

int32_t eq_core_bridge_load_hrtf_ir(
    EqCoreBridgeHandle* handle,
    const float* left_hrir,
    const float* right_hrir,
    uint32_t hrir_frames
) {
    if (!handle || !g_fn_load_hrtf_ir || !left_hrir || hrir_frames == 0) {
        return -1;
    }
    return g_fn_load_hrtf_ir(handle, left_hrir, right_hrir, hrir_frames);
}

int32_t eq_core_bridge_process_planar_f32(
    EqCoreBridgeHandle* handle,
    float* left,
    float* right,
    uint32_t frame_count
) {
    if (!handle || !g_fn_process_f32 || !left || !right) {
        return -1;
    }
    return g_fn_process_f32(handle, left, right, frame_count);
}

int32_t eq_core_bridge_get_telemetry(
    const EqCoreBridgeHandle* handle,
    EqCoreBridgeTelemetry* out_telemetry
) {
    if (!handle || !g_fn_get_telemetry || !out_telemetry) {
        return -1;
    }
    return g_fn_get_telemetry(handle, out_telemetry);
}
