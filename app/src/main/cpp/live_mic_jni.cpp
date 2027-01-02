#include <jni.h>
#include <cstdint>
#include <new>

#include "live_mic_oboe_engine.hpp"

namespace {

using equiliser::livemic::LiveMicOboeEngine;

LiveMicOboeEngine* asEngine(jlong handle) noexcept {
    return reinterpret_cast<LiveMicOboeEngine*>(static_cast<intptr_t>(handle));
}

} // namespace

extern "C" {

JNIEXPORT jlong JNICALL
Java_com_equiliser_dsp_audio_mic_LiveMicNativeBridge_nativeCreate(JNIEnv*, jobject) {
    auto* engine = new (std::nothrow) LiveMicOboeEngine();
    return static_cast<jlong>(reinterpret_cast<intptr_t>(engine));
}

JNIEXPORT void JNICALL
Java_com_equiliser_dsp_audio_mic_LiveMicNativeBridge_nativeDestroy(JNIEnv* env, jobject, jlong handle) {
    if (auto* engine = asEngine(handle)) {
        engine->stop();
        engine->clearSpeakingCallback(env);
        delete engine;
    }
}

JNIEXPORT jboolean JNICALL
Java_com_equiliser_dsp_audio_mic_LiveMicNativeBridge_nativeSetSpeakingListener(
    JNIEnv* env,
    jobject,
    jlong handle,
    jobject listener
) {
    auto* engine = asEngine(handle);
    if (!engine) return JNI_FALSE;
    engine->clearSpeakingCallback(env);
    if (!listener) return JNI_TRUE;

    JavaVM* vm = nullptr;
    if (env->GetJavaVM(&vm) != JNI_OK || !vm) return JNI_FALSE;
    jclass cls = env->GetObjectClass(listener);
    if (!cls) return JNI_FALSE;
    jmethodID methodId = env->GetMethodID(cls, "onHumanSpeakingChanged", "(Z)V");
    env->DeleteLocalRef(cls);
    if (!methodId) return JNI_FALSE;

    jobject globalRef = env->NewGlobalRef(listener);
    if (!globalRef) return JNI_FALSE;
    engine->setSpeakingCallback(vm, globalRef, methodId);
    return JNI_TRUE;
}

JNIEXPORT jboolean JNICALL
Java_com_equiliser_dsp_audio_mic_LiveMicNativeBridge_nativeStart(
    JNIEnv*,
    jobject,
    jlong handle,
    jint inputDeviceId,
    jint outputDeviceId,
    jboolean isBluetoothInput,
    jboolean isBluetoothOutput
) {
    auto* engine = asEngine(handle);
    if (!engine) return JNI_FALSE;
    return engine->start(
        static_cast<int32_t>(inputDeviceId),
        static_cast<int32_t>(outputDeviceId),
        isBluetoothInput == JNI_TRUE,
        isBluetoothOutput == JNI_TRUE
    ) ? JNI_TRUE : JNI_FALSE;
}

JNIEXPORT void JNICALL
Java_com_equiliser_dsp_audio_mic_LiveMicNativeBridge_nativeStop(JNIEnv*, jobject, jlong handle) {
    if (auto* engine = asEngine(handle)) {
        engine->stop();
    }
}

JNIEXPORT void JNICALL
Java_com_equiliser_dsp_audio_mic_LiveMicNativeBridge_nativeSetMuted(
    JNIEnv*,
    jobject,
    jlong handle,
    jboolean muted
) {
    if (auto* engine = asEngine(handle)) {
        engine->setMuted(muted == JNI_TRUE);
    }
}

JNIEXPORT void JNICALL
Java_com_equiliser_dsp_audio_mic_LiveMicNativeBridge_nativeSetSafetyAttenuation(
    JNIEnv*,
    jobject,
    jlong handle,
    jboolean active
) {
    if (auto* engine = asEngine(handle)) {
        engine->setSafetyAttenuation(active == JNI_TRUE);
    }
}

JNIEXPORT void JNICALL
Java_com_equiliser_dsp_audio_mic_LiveMicNativeBridge_nativeSetRecordingEnabled(
    JNIEnv*,
    jobject,
    jlong handle,
    jboolean enabled
) {
    if (auto* engine = asEngine(handle)) {
        engine->setRecordingEnabled(enabled == JNI_TRUE);
    }
}

JNIEXPORT void JNICALL
Java_com_equiliser_dsp_audio_mic_LiveMicNativeBridge_nativeSetParams(
    JNIEnv*,
    jobject,
    jlong handle,
    jfloat preampGainDb,
    jfloat bassBoostDb,
    jfloat bassFreqHz,
    jfloat vocalPresenceDb,
    jfloat vocalPresenceFreqHz,
    jfloat rumbleHpfHz,
    jboolean noiseGateEnabled,
    jfloat noiseGateThresholdDb,
    jboolean strictVoiceVadEnabled,
    jboolean dePlosiveEnabled,
    jfloat dePlosiveStrength,
    jboolean agcEnabled,
    jfloat agcTargetDb,
    jfloat agcMaxBoostDb,
    jfloat compThresholdDb,
    jfloat compRatio,
    jfloat limiterCeilingDb,
    jboolean freqShiftEnabled,
    jfloat freqShiftHz,
    jboolean phaseInvertEnabled,
    jboolean autoNotchEnabled,
    jboolean panicDuckingEnabled
) {
    auto* engine = asEngine(handle);
    if (!engine) return;
    engine->setParams(
        preampGainDb,
        bassBoostDb,
        bassFreqHz,
        vocalPresenceDb,
        vocalPresenceFreqHz,
        rumbleHpfHz,
        noiseGateEnabled == JNI_TRUE,
        noiseGateThresholdDb,
        strictVoiceVadEnabled == JNI_TRUE,
        dePlosiveEnabled == JNI_TRUE,
        dePlosiveStrength,
        agcEnabled == JNI_TRUE,
        agcTargetDb,
        agcMaxBoostDb,
        compThresholdDb,
        compRatio,
        limiterCeilingDb,
        freqShiftEnabled == JNI_TRUE,
        freqShiftHz,
        phaseInvertEnabled == JNI_TRUE,
        autoNotchEnabled == JNI_TRUE,
        panicDuckingEnabled == JNI_TRUE
    );
}

JNIEXPORT jint JNICALL
Java_com_equiliser_dsp_audio_mic_LiveMicNativeBridge_nativeReadRecordedPcm(
    JNIEnv* env,
    jobject,
    jlong handle,
    jfloatArray outBuffer,
    jint maxSamples
) {
    auto* engine = asEngine(handle);
    if (!engine || !outBuffer || maxSamples <= 0) return 0;
    const jsize len = env->GetArrayLength(outBuffer);
    const jint safeMax = static_cast<jint>(maxSamples < len ? maxSamples : len);
    jfloat* ptr = env->GetFloatArrayElements(outBuffer, nullptr);
    if (!ptr) return 0;
    const jint readCount = engine->readRecordedPcm(ptr, safeMax);
    env->ReleaseFloatArrayElements(outBuffer, ptr, 0);
    return readCount;
}

JNIEXPORT jboolean JNICALL
Java_com_equiliser_dsp_audio_mic_LiveMicNativeBridge_nativeReadTelemetry(
    JNIEnv* env,
    jobject,
    jlong handle,
    jfloatArray outValues27
) {
    auto* engine = asEngine(handle);
    if (!engine || !outValues27 || env->GetArrayLength(outValues27) < 27) {
        return JNI_FALSE;
    }
    float tmp[27] = {};
    engine->readTelemetry(tmp);
    env->SetFloatArrayRegion(outValues27, 0, 27, tmp);
    return JNI_TRUE;
}

JNIEXPORT jboolean JNICALL
Java_com_equiliser_dsp_audio_mic_LiveMicNativeBridge_nativeGetActualDeviceIds(
    JNIEnv* env,
    jobject,
    jlong handle,
    jintArray outIds2
) {
    auto* engine = asEngine(handle);
    if (!engine || !outIds2 || env->GetArrayLength(outIds2) < 2) {
        return JNI_FALSE;
    }
    int32_t tmp[2] = {0, 0};
    engine->getActualDeviceIds(tmp);
    jint jtmp[2] = {static_cast<jint>(tmp[0]), static_cast<jint>(tmp[1])};
    env->SetIntArrayRegion(outIds2, 0, 2, jtmp);
    return JNI_TRUE;
}

} // extern "C"
