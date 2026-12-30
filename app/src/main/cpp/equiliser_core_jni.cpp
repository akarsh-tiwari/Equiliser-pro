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

void loadCurrentParamsOrDefault(EqCoreHandle* core, EqCoreParams* outParams) noexcept {
    if (eq_core_get_params(core, outParams) != EQ_CORE_OK) {
        eq_core_default_params(outParams);
    }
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
    loadCurrentParamsOrDefault(core, &params);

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
Java_com_equiliser_dsp_audio_CoreDspNativeBridge_nativeSetProPeq(
    JNIEnv* env,
    jobject,
    jlong handle,
    jboolean enabled,
    jint phaseMode,
    jint bandCount,
    jintArray types,
    jdoubleArray freqsHz,
    jdoubleArray gainsDb,
    jdoubleArray qFactors,
    jbooleanArray bandEnabled
) {
    EqCoreHandle* core = fromHandle(handle);
    if (!core) {
        return EQ_CORE_ERR_INVALID_ARG;
    }

    EqCoreParams params{};
    loadCurrentParamsOrDefault(core, &params);

    const int32_t count = std::clamp<int32_t>(
        static_cast<int32_t>(bandCount),
        0,
        EQ_CORE_PRO_PEQ_MAX_BANDS
    );
    params.pro_peq_enabled = enabled ? 1 : 0;
    params.phase_mode = (phaseMode == EQ_PHASE_LINEAR_FFT) ? EQ_PHASE_LINEAR_FFT : EQ_PHASE_MINIMUM;

    if (count > 0) {
        if (!types || !freqsHz || !gainsDb || !qFactors || !bandEnabled) {
            return EQ_CORE_ERR_INVALID_ARG;
        }
        jint* tPtr = env->GetIntArrayElements(types, nullptr);
        jdouble* fPtr = env->GetDoubleArrayElements(freqsHz, nullptr);
        jdouble* gPtr = env->GetDoubleArrayElements(gainsDb, nullptr);
        jdouble* qPtr = env->GetDoubleArrayElements(qFactors, nullptr);
        jboolean* ePtr = env->GetBooleanArrayElements(bandEnabled, nullptr);

        if (tPtr && fPtr && gPtr && qPtr && ePtr) {
            const jsize safeCount = std::min<jsize>(
                count,
                std::min<jsize>(
                    std::min<jsize>(env->GetArrayLength(types), env->GetArrayLength(freqsHz)),
                    std::min<jsize>(
                        std::min<jsize>(env->GetArrayLength(gainsDb), env->GetArrayLength(qFactors)),
                        env->GetArrayLength(bandEnabled)
                    )
                )
            );
            params.pro_peq_band_count = static_cast<int32_t>(safeCount);
            for (jsize i = 0; i < safeCount; ++i) {
                params.pro_peq_bands[i].enabled = ePtr[i] ? 1 : 0;
                params.pro_peq_bands[i].type = static_cast<int32_t>(tPtr[i]);
                params.pro_peq_bands[i].frequency_hz = static_cast<double>(fPtr[i]);
                params.pro_peq_bands[i].gain_db = static_cast<double>(gPtr[i]);
                params.pro_peq_bands[i].q = static_cast<double>(qPtr[i]);
            }
        }
        if (tPtr) env->ReleaseIntArrayElements(types, tPtr, JNI_ABORT);
        if (fPtr) env->ReleaseDoubleArrayElements(freqsHz, fPtr, JNI_ABORT);
        if (gPtr) env->ReleaseDoubleArrayElements(gainsDb, gPtr, JNI_ABORT);
        if (qPtr) env->ReleaseDoubleArrayElements(qFactors, qPtr, JNI_ABORT);
        if (ePtr) env->ReleaseBooleanArrayElements(bandEnabled, ePtr, JNI_ABORT);
    } else {
        params.pro_peq_band_count = 0;
    }

    return eq_core_set_params(core, &params);
}

JNIEXPORT jint JNICALL
Java_com_equiliser_dsp_audio_CoreDspNativeBridge_nativeSetStudioFx(
    JNIEnv*,
    jobject,
    jlong handle,
    jboolean dynamicEqEnabled,
    jdouble dynamicEqThresholdDb,
    jboolean midSideEnabled,
    jdouble midGainDb,
    jdouble sideGainDb,
    jdouble stereoWidth,
    jdouble monoBassCutoffHz,
    jboolean convolverEnabled,
    jdouble convolverWet,
    jdouble convolverGainDb,
    jdouble bs2bCutoffHz,
    jdouble bs2bFeedDb
) {
    EqCoreHandle* core = fromHandle(handle);
    if (!core) {
        return EQ_CORE_ERR_INVALID_ARG;
    }

    EqCoreParams params{};
    loadCurrentParamsOrDefault(core, &params);

    params.dynamic_eq_enabled = dynamicEqEnabled ? 1 : 0;
    const double clampedThresh = std::clamp(static_cast<double>(dynamicEqThresholdDb), -48.0, 0.0);
    if (params.dynamic_eq_band_count <= 0) {
        params.dynamic_eq_band_count = 3;
        params.dynamic_eq_bands[0] = {1, 250.0, 1.4, clampedThresh, 2.5, 6.0, 12.0, 120.0};
        params.dynamic_eq_bands[1] = {1, 3200.0, 1.8, clampedThresh, 3.0, 6.0, 8.0, 95.0};
        params.dynamic_eq_bands[2] = {1, 7500.0, 2.0, clampedThresh, 3.5, 7.5, 6.0, 80.0};
    } else {
        for (int32_t i = 0; i < params.dynamic_eq_band_count && i < EQ_CORE_DYN_EQ_MAX_BANDS; ++i) {
            params.dynamic_eq_bands[i].threshold_db = clampedThresh;
        }
    }

    params.ms_eq_enabled = midSideEnabled ? 1 : 0;
    params.ms_mid_band_count = 1;
    params.ms_mid_bands[0] = {midSideEnabled ? 1 : 0, EQ_FILTER_PEAK, 1000.0, std::clamp(static_cast<double>(midGainDb), -12.0, 12.0), 0.7};
    params.ms_side_band_count = 1;
    params.ms_side_bands[0] = {midSideEnabled ? 1 : 0, EQ_FILTER_PEAK, 2400.0, std::clamp(static_cast<double>(sideGainDb), -12.0, 12.0), 0.7};
    params.stereo_width = std::clamp(static_cast<double>(stereoWidth), 0.0, 2.0);
    params.mono_bass_cutoff_hz = std::clamp(static_cast<double>(monoBassCutoffHz), 0.0, 250.0);

    params.convolver_enabled = convolverEnabled ? 1 : 0;
    params.convolver_wet = std::clamp(static_cast<double>(convolverWet), 0.0, 1.0);
    params.convolver_gain_db = std::clamp(static_cast<double>(convolverGainDb), -18.0, 18.0);

    if (bs2bCutoffHz >= 300.0) {
        params.bs2b_cutoff_hz = std::clamp(static_cast<double>(bs2bCutoffHz), 300.0, 2000.0);
    }
    if (bs2bFeedDb >= 0.0) {
        params.bs2b_feed_db = std::clamp(static_cast<double>(bs2bFeedDb), 0.0, 12.0);
    }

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
    if (frameCount > len / 2) {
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

JNIEXPORT jint JNICALL
Java_com_equiliser_dsp_audio_CoreDspNativeBridge_nativeLoadIrPcm(
    JNIEnv* env,
    jobject,
    jlong handle,
    jfloatArray leftIr,
    jfloatArray rightIr
) {
    EqCoreHandle* core = fromHandle(handle);
    if (!core || !leftIr || !rightIr) {
        return EQ_CORE_ERR_INVALID_ARG;
    }
    const jsize count = std::min<jsize>(env->GetArrayLength(leftIr), env->GetArrayLength(rightIr));
    if (count <= 0) {
        return EQ_CORE_ERR_INVALID_ARG;
    }
    jfloat* lPtr = env->GetFloatArrayElements(leftIr, nullptr);
    jfloat* rPtr = env->GetFloatArrayElements(rightIr, nullptr);
    int32_t status = EQ_CORE_ERR_INVALID_ARG;
    if (lPtr && rPtr) {
        status = eq_core_load_ir_pcm(core, lPtr, rPtr, static_cast<uint32_t>(count));
    }
    if (lPtr) env->ReleaseFloatArrayElements(leftIr, lPtr, JNI_ABORT);
    if (rPtr) env->ReleaseFloatArrayElements(rightIr, rPtr, JNI_ABORT);
    return status;
}

JNIEXPORT jint JNICALL
Java_com_equiliser_dsp_audio_CoreDspNativeBridge_nativeClearIr(
    JNIEnv*,
    jobject,
    jlong handle
) {
    EqCoreHandle* core = fromHandle(handle);
    if (!core) {
        return EQ_CORE_ERR_INVALID_ARG;
    }
    return eq_core_clear_ir(core);
}

JNIEXPORT jint JNICALL
Java_com_equiliser_dsp_audio_CoreDspNativeBridge_nativeLoadHrtfIr(
    JNIEnv* env,
    jobject,
    jlong handle,
    jfloatArray leftHrir,
    jfloatArray rightHrir
) {
    EqCoreHandle* core = fromHandle(handle);
    if (!core || !leftHrir || !rightHrir) {
        return EQ_CORE_ERR_INVALID_ARG;
    }
    const jsize count = std::min<jsize>(env->GetArrayLength(leftHrir), env->GetArrayLength(rightHrir));
    if (count <= 0) {
        return EQ_CORE_ERR_INVALID_ARG;
    }
    jfloat* lPtr = env->GetFloatArrayElements(leftHrir, nullptr);
    jfloat* rPtr = env->GetFloatArrayElements(rightHrir, nullptr);
    int32_t status = EQ_CORE_ERR_INVALID_ARG;
    if (lPtr && rPtr) {
        status = eq_core_load_hrtf_ir(core, lPtr, rPtr, static_cast<uint32_t>(count));
    }
    if (lPtr) env->ReleaseFloatArrayElements(leftHrir, lPtr, JNI_ABORT);
    if (rPtr) env->ReleaseFloatArrayElements(rightHrir, rPtr, JNI_ABORT);
    return status;
}

JNIEXPORT jint JNICALL
Java_com_equiliser_dsp_audio_CoreDspNativeBridge_nativeLtasBeginReference(JNIEnv*, jobject, jlong handle) {
    EqCoreHandle* core = fromHandle(handle);
    return core ? eq_core_ltas_begin_reference(core) : EQ_CORE_ERR_INVALID_ARG;
}

JNIEXPORT jint JNICALL
Java_com_equiliser_dsp_audio_CoreDspNativeBridge_nativeLtasFeedReference(
    JNIEnv* env,
    jobject,
    jlong handle,
    jfloatArray left,
    jfloatArray right,
    jint frameCount
) {
    EqCoreHandle* core = fromHandle(handle);
    if (!core || !left || !right || frameCount <= 0) return EQ_CORE_ERR_INVALID_ARG;
    const jsize safeFrames = std::min<jsize>(
        frameCount,
        std::min<jsize>(env->GetArrayLength(left), env->GetArrayLength(right))
    );
    jfloat* lPtr = env->GetFloatArrayElements(left, nullptr);
    jfloat* rPtr = env->GetFloatArrayElements(right, nullptr);
    int32_t status = EQ_CORE_ERR_INVALID_ARG;
    if (lPtr && rPtr && safeFrames > 0) {
        status = eq_core_ltas_feed_reference(core, lPtr, rPtr, static_cast<uint32_t>(safeFrames));
    }
    if (lPtr) env->ReleaseFloatArrayElements(left, lPtr, JNI_ABORT);
    if (rPtr) env->ReleaseFloatArrayElements(right, rPtr, JNI_ABORT);
    return status;
}

JNIEXPORT jint JNICALL
Java_com_equiliser_dsp_audio_CoreDspNativeBridge_nativeLtasBeginTarget(JNIEnv*, jobject, jlong handle) {
    EqCoreHandle* core = fromHandle(handle);
    return core ? eq_core_ltas_begin_target(core) : EQ_CORE_ERR_INVALID_ARG;
}

JNIEXPORT jint JNICALL
Java_com_equiliser_dsp_audio_CoreDspNativeBridge_nativeLtasFeedTarget(
    JNIEnv* env,
    jobject,
    jlong handle,
    jfloatArray left,
    jfloatArray right,
    jint frameCount
) {
    EqCoreHandle* core = fromHandle(handle);
    if (!core || !left || !right || frameCount <= 0) return EQ_CORE_ERR_INVALID_ARG;
    const jsize safeFrames = std::min<jsize>(
        frameCount,
        std::min<jsize>(env->GetArrayLength(left), env->GetArrayLength(right))
    );
    jfloat* lPtr = env->GetFloatArrayElements(left, nullptr);
    jfloat* rPtr = env->GetFloatArrayElements(right, nullptr);
    int32_t status = EQ_CORE_ERR_INVALID_ARG;
    if (lPtr && rPtr && safeFrames > 0) {
        status = eq_core_ltas_feed_target(core, lPtr, rPtr, static_cast<uint32_t>(safeFrames));
    }
    if (lPtr) env->ReleaseFloatArrayElements(left, lPtr, JNI_ABORT);
    if (rPtr) env->ReleaseFloatArrayElements(right, rPtr, JNI_ABORT);
    return status;
}

JNIEXPORT jdoubleArray JNICALL
Java_com_equiliser_dsp_audio_CoreDspNativeBridge_nativeLtasComputeMatchEq(
    JNIEnv* env,
    jobject,
    jlong handle,
    jdouble maxGainDb
) {
    EqCoreHandle* core = fromHandle(handle);
    if (!core) return nullptr;
    EqCoreLtasMatchResult result{};
    if (eq_core_ltas_compute_match_eq(core, static_cast<double>(maxGainDb), &result) != EQ_CORE_OK || !result.valid) {
        return nullptr;
    }
    const int32_t count = std::clamp<int32_t>(result.band_count, 0, EQ_CORE_LTAS_BAND_COUNT);
    jdouble packed[EQ_CORE_LTAS_BAND_COUNT * 3] = {};
    for (int32_t i = 0; i < count; ++i) {
        packed[i * 3] = result.match_bands[i].frequency_hz;
        packed[i * 3 + 1] = result.match_bands[i].gain_db;
        packed[i * 3 + 2] = result.match_bands[i].q;
    }
    jdoubleArray out = env->NewDoubleArray(count * 3);
    if (out != nullptr) {
        env->SetDoubleArrayRegion(out, 0, count * 3, packed);
    }
    return out;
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
