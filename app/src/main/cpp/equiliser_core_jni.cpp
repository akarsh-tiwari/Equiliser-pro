#include <jni.h>
#include <algorithm>
#include <cstdint>
#include <cstring>
#include <string>

#include "equiliser_core.h"

namespace {

EqCoreHandle* fromHandle(jlong handle) noexcept {
    return reinterpret_cast<EqCoreHandle*>(static_cast<intptr_t>(handle));
}

} // namespace

extern "C" {

JNIEXPORT jstring JNICALL
Java_com_equiliser_dsp_audio_CoreDspNativeBridge_nativeVersion(JNIEnv* env, jobject) {
    return env->NewStringUTF(eq_core_version_string());
}

JNIEXPORT jlong JNICALL
Java_com_equiliser_dsp_audio_CoreDspNativeBridge_nativeCreate(
    JNIEnv*,
    jobject,
    jdouble sampleRate,
    jint maxBlockSize
) {
    EqCoreHandle* handle = eq_core_create(
        static_cast<double>(sampleRate),
        static_cast<uint32_t>(std::max<jint>(64, maxBlockSize))
    );
    return static_cast<jlong>(reinterpret_cast<intptr_t>(handle));
}

JNIEXPORT void JNICALL
Java_com_equiliser_dsp_audio_CoreDspNativeBridge_nativeDestroy(
    JNIEnv*,
    jobject,
    jlong handle
) {
    eq_core_destroy(fromHandle(handle));
}

JNIEXPORT void JNICALL
Java_com_equiliser_dsp_audio_CoreDspNativeBridge_nativeReset(
    JNIEnv*,
    jobject,
    jlong handle
) {
    eq_core_reset(fromHandle(handle));
}

JNIEXPORT jint JNICALL
Java_com_equiliser_dsp_audio_CoreDspNativeBridge_nativeApplyBasicParams(
    JNIEnv* env,
    jobject,
    jlong handle,
    jboolean bypassed,
    jdouble preampDb,
    jboolean autoPreamp,
    jdoubleArray isoGainsDb,
    jint phaseMode,
    jboolean dynamicEqEnabled,
    jboolean resonanceEnabled,
    jdouble resonanceDepth,
    jboolean virtualBassEnabled,
    jdouble virtualBassAmount,
    jboolean excursionHpfEnabled,
    jdouble excursionHpfHz,
    jboolean multibandEnabled,
    jboolean loudnessNormEnabled,
    jdouble targetLufs,
    jboolean limiterEnabled,
    jdouble limiterCeilingDbfs,
    jboolean autoLoudnessEnabled,
    jdouble listeningVolumePct,
    jint exciterMode,
    jdouble exciterDrive,
    jdouble exciterMix,
    jboolean bs2bEnabled,
    jboolean hrtfEnabled,
    jdouble hrtfAzimuthDeg,
    jdouble hrtfElevationDeg
) {
    EqCoreHandle* core = fromHandle(handle);
    if (!core) {
        return EQ_CORE_ERR_INVALID_ARG;
    }

    EqCoreParams params{};
    eq_core_default_params(&params);

    params.bypassed = bypassed ? 1 : 0;
    params.preamp_db = static_cast<double>(preampDb);
    params.auto_preamp_enabled = autoPreamp ? 1 : 0;
    params.phase_mode = static_cast<int32_t>(phaseMode);

    if (isoGainsDb != nullptr) {
        const jsize len = env->GetArrayLength(isoGainsDb);
        const jsize count = std::min<jsize>(len, EQ_CORE_ISO_BAND_COUNT);
        jdouble* elems = env->GetDoubleArrayElements(isoGainsDb, nullptr);
        if (elems != nullptr) {
            for (jsize i = 0; i < count; ++i) {
                params.iso_gains_db[i] = static_cast<double>(elems[i]);
            }
            env->ReleaseDoubleArrayElements(isoGainsDb, elems, JNI_ABORT);
        }
    }

    params.dynamic_eq_enabled = dynamicEqEnabled ? 1 : 0;
    params.resonance_suppressor_enabled = resonanceEnabled ? 1 : 0;
    params.resonance_depth = static_cast<double>(resonanceDepth);

    params.virtual_bass_enabled = virtualBassEnabled ? 1 : 0;
    params.virtual_bass_amount = static_cast<double>(virtualBassAmount);
    params.excursion_protection_enabled = excursionHpfEnabled ? 1 : 0;
    params.excursion_hpf_hz = static_cast<double>(excursionHpfHz);

    params.multiband_enabled = multibandEnabled ? 1 : 0;
    params.loudness_norm_enabled = loudnessNormEnabled ? 1 : 0;
    params.target_lufs = static_cast<double>(targetLufs);
    params.true_peak_limiter_enabled = limiterEnabled ? 1 : 0;
    params.limiter_ceiling_dbfs = static_cast<double>(limiterCeilingDbfs);

    params.auto_loudness_enabled = autoLoudnessEnabled ? 1 : 0;
    params.listening_volume_pct = static_cast<double>(listeningVolumePct);

    params.exciter_mode = static_cast<int32_t>(exciterMode);
    params.exciter_drive = static_cast<double>(exciterDrive);
    params.exciter_mix = static_cast<double>(exciterMix);

    params.bs2b_enabled = bs2bEnabled ? 1 : 0;
    params.hrtf_enabled = hrtfEnabled ? 1 : 0;
    params.hrtf_azimuth_deg = static_cast<double>(hrtfAzimuthDeg);
    params.hrtf_elevation_deg = static_cast<double>(hrtfElevationDeg);

    return eq_core_set_params(core, &params);
}

JNIEXPORT jint JNICALL
Java_com_equiliser_dsp_audio_CoreDspNativeBridge_nativeProcessInterleavedF32(
    JNIEnv* env,
    jobject,
    jlong handle,
    jfloatArray interleavedLr,
    jint frameCount
) {
    EqCoreHandle* core = fromHandle(handle);
    if (!core || !interleavedLr || frameCount <= 0) {
        return EQ_CORE_ERR_INVALID_ARG;
    }
    const jsize len = env->GetArrayLength(interleavedLr);
    if (len < frameCount * 2) {
        return EQ_CORE_ERR_BUFFER_TOO_SMALL;
    }
    jfloat* ptr = env->GetFloatArrayElements(interleavedLr, nullptr);
    if (!ptr) {
        return EQ_CORE_ERR_INVALID_ARG;
    }
    const int32_t status = eq_core_process_interleaved_f32(core, ptr, static_cast<uint32_t>(frameCount));
    env->ReleaseFloatArrayElements(interleavedLr, ptr, 0);
    return status;
}

JNIEXPORT jint JNICALL
Java_com_equiliser_dsp_audio_CoreDspNativeBridge_nativeLoadIrWav(
    JNIEnv* env,
    jobject,
    jlong handle,
    jbyteArray wavBytes
) {
    EqCoreHandle* core = fromHandle(handle);
    if (!core || !wavBytes) {
        return EQ_CORE_ERR_INVALID_ARG;
    }
    const jsize len = env->GetArrayLength(wavBytes);
    if (len <= 0) {
        return EQ_CORE_ERR_INVALID_ARG;
    }
    jbyte* ptr = env->GetByteArrayElements(wavBytes, nullptr);
    if (!ptr) {
        return EQ_CORE_ERR_INVALID_ARG;
    }
    const int32_t status = eq_core_load_ir_wav(
        core,
        reinterpret_cast<const uint8_t*>(ptr),
        static_cast<size_t>(len)
    );
    env->ReleaseByteArrayElements(wavBytes, ptr, JNI_ABORT);
    return status;
}

JNIEXPORT jdoubleArray JNICALL
Java_com_equiliser_dsp_audio_CoreDspNativeBridge_nativeGetTelemetry(
    JNIEnv* env,
    jobject,
    jlong handle
) {
    EqCoreTelemetry tel{};
    if (eq_core_get_telemetry(fromHandle(handle), &tel) != EQ_CORE_OK) {
        return nullptr;
    }
    jdouble values[9] = {
        tel.input_rms_dbfs,
        tel.output_rms_dbfs,
        tel.output_true_peak_dbfs,
        tel.momentary_lufs,
        tel.short_term_lufs,
        tel.integrated_lufs,
        tel.limiter_gain_reduction_db,
        tel.resonance_avg_reduction_db,
        static_cast<jdouble>(tel.latency_samples)
    };
    jdoubleArray out = env->NewDoubleArray(9);
    if (out != nullptr) {
        env->SetDoubleArrayRegion(out, 0, 9, values);
    }
    return out;
}

} // extern "C"
