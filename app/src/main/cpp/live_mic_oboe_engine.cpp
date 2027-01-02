#include "live_mic_oboe_engine.hpp"

#include <android/log.h>
#include <algorithm>
#include <chrono>

namespace equiliser::livemic {

namespace {
constexpr const char* kTag = "EquiliserLiveMicOboe";
} // namespace

LiveMicOboeEngine::~LiveMicOboeEngine() noexcept {
    stop();
}

void LiveMicOboeEngine::setSpeakingCallback(JavaVM* vm, jobject listenerGlobalRef, jmethodID methodId) noexcept {
    std::lock_guard<std::mutex> lock(lifecycleMutex_);
    javaVm_ = vm;
    speakingListenerRef_ = listenerGlobalRef;
    onSpeakingMethod_ = methodId;
}

void LiveMicOboeEngine::clearSpeakingCallback(JNIEnv* env) noexcept {
    std::lock_guard<std::mutex> lock(lifecycleMutex_);
    stopCallbackThreadLocked();
    if (env && speakingListenerRef_) {
        env->DeleteGlobalRef(speakingListenerRef_);
    }
    speakingListenerRef_ = nullptr;
    onSpeakingMethod_ = nullptr;
}

bool LiveMicOboeEngine::start(
    int32_t inputDeviceId,
    int32_t outputDeviceId,
    bool isBluetoothOutput
) noexcept {
    std::lock_guard<std::mutex> lock(lifecycleMutex_);
    closeStreamsLocked();
    lastInputDeviceId_.store(inputDeviceId, std::memory_order_relaxed);
    lastOutputDeviceId_.store(outputDeviceId, std::memory_order_relaxed);
    lastBtOutput_.store(isBluetoothOutput, std::memory_order_relaxed);
    const bool ok = openStreamsLocked(inputDeviceId, outputDeviceId, isBluetoothOutput);
    if (ok) {
        startCallbackThreadLocked();
    }
    return ok;
}

void LiveMicOboeEngine::stop() noexcept {
    std::lock_guard<std::mutex> lock(lifecycleMutex_);
    stopCallbackThreadLocked();
    closeStreamsLocked();
}

void LiveMicOboeEngine::startCallbackThreadLocked() noexcept {
    stopCallbackThreadLocked();
    if (!javaVm_ || !speakingListenerRef_ || !onSpeakingMethod_) return;

    callbackThreadRun_.store(true, std::memory_order_release);
    callbackThread_ = std::thread([this]() {
        JNIEnv* env = nullptr;
        if (javaVm_->AttachCurrentThread(&env, nullptr) != JNI_OK || !env) {
            return;
        }
        uint32_t lastSeq = pipeline_.telemetry().speakingEdgeSeq.load(std::memory_order_acquire);
        bool lastSpeaking = false;

        while (callbackThreadRun_.load(std::memory_order_acquire)) {
            const uint32_t seq = pipeline_.telemetry().speakingEdgeSeq.load(std::memory_order_acquire);
            if (seq != lastSeq) {
                lastSeq = seq;
                const bool speaking = pipeline_.telemetry().isHumanSpeaking.load(std::memory_order_acquire);
                if (speaking != lastSpeaking) {
                    lastSpeaking = speaking;
                    env->CallVoidMethod(speakingListenerRef_, onSpeakingMethod_, speaking ? JNI_TRUE : JNI_FALSE);
                    if (env->ExceptionCheck()) {
                        env->ExceptionClear();
                    }
                }
            }
            std::this_thread::sleep_for(std::chrono::milliseconds(5));
        }

        if (lastSpeaking) {
            env->CallVoidMethod(speakingListenerRef_, onSpeakingMethod_, JNI_FALSE);
            if (env->ExceptionCheck()) {
                env->ExceptionClear();
            }
        }
        javaVm_->DetachCurrentThread();
    });
}

void LiveMicOboeEngine::stopCallbackThreadLocked() noexcept {
    callbackThreadRun_.store(false, std::memory_order_release);
    if (callbackThread_.joinable()) {
        callbackThread_.join();
    }
}

bool LiveMicOboeEngine::openStreamsLocked(
    int32_t inputDeviceId,
    int32_t outputDeviceId,
    bool isBluetoothOutput
) noexcept {
    recordRing_.reset();
    lastCallbackCounter_ = 0;

    oboe::AudioStreamBuilder outBuilder;
    outBuilder.setDirection(oboe::Direction::Output)
        ->setFormat(oboe::AudioFormat::Float)
        ->setChannelCount(oboe::ChannelCount::Stereo)
        // Android HAL rejects LowLatency tracks on BT A2DP and silently routes audio back to speaker.
        ->setPerformanceMode(isBluetoothOutput ? oboe::PerformanceMode::None : oboe::PerformanceMode::LowLatency)
        ->setSharingMode(isBluetoothOutput ? oboe::SharingMode::Shared : oboe::SharingMode::Exclusive)
        ->setUsage(oboe::Usage::Media)
        ->setContentType(oboe::ContentType::Music)
        ->setSessionId(oboe::SessionId::None)
        ->setDataCallback(this)
        ->setErrorCallback(this);

    if (outputDeviceId > 0) {
        outBuilder.setDeviceId(outputDeviceId);
    }

    oboe::Result res = outBuilder.openStream(outputStream_);
    if (res != oboe::Result::OK || !outputStream_) {
        outBuilder.setSharingMode(oboe::SharingMode::Shared);
        res = outBuilder.openStream(outputStream_);
        if (res != oboe::Result::OK || !outputStream_) {
            __android_log_print(ANDROID_LOG_ERROR, kTag, "Failed to open output stream: %s", oboe::convertToText(res));
            return false;
        }
    }

    const int32_t sampleRate = outputStream_->getSampleRate();
    const int32_t framesPerBurst = std::max<int32_t>(32, outputStream_->getFramesPerBurst());
    const int32_t targetBursts = isBluetoothOutput ? 6 : 2;
    outputStream_->setBufferSizeInFrames(framesPerBurst * targetBursts);

    oboe::AudioStreamBuilder inBuilder;
    inBuilder.setDirection(oboe::Direction::Input)
        ->setFormat(oboe::AudioFormat::Float)
        ->setChannelCount(oboe::ChannelCount::Mono)
        ->setSampleRate(sampleRate)
        ->setPerformanceMode(isBluetoothOutput ? oboe::PerformanceMode::None : oboe::PerformanceMode::LowLatency)
        ->setSharingMode(isBluetoothOutput ? oboe::SharingMode::Shared : oboe::SharingMode::Exclusive)
        // Avoid VoiceCommunication preset for non-BT outputs so OEM HALs stay in MODE_NORMAL media routing.
        ->setInputPreset(isBluetoothOutput ? oboe::InputPreset::VoiceCommunication : oboe::InputPreset::Generic)
        ->setSessionId(oboe::SessionId::Allocate);

    if (inputDeviceId > 0) {
        inBuilder.setDeviceId(inputDeviceId);
    }

    res = inBuilder.openStream(inputStream_);
    if (res != oboe::Result::OK || !inputStream_) {
        inBuilder.setSharingMode(oboe::SharingMode::Shared)
            ->setInputPreset(oboe::InputPreset::VoiceRecognition);
        res = inBuilder.openStream(inputStream_);
        if (res != oboe::Result::OK || !inputStream_) {
            __android_log_print(ANDROID_LOG_ERROR, kTag, "Failed to open input stream: %s", oboe::convertToText(res));
            outputStream_->close();
            outputStream_.reset();
            return false;
        }
    }

    pipeline_.prepare(static_cast<double>(sampleRate));
    pipeline_.reset();

    auto& tel = pipeline_.mutableTelemetry();
    tel.sampleRate.store(sampleRate, std::memory_order_relaxed);
    tel.framesPerBurst.store(framesPerBurst, std::memory_order_relaxed);
    tel.exclusiveMode.store(outputStream_->getSharingMode() == oboe::SharingMode::Exclusive, std::memory_order_relaxed);
    tel.usingAaudio.store(outputStream_->getAudioApi() == oboe::AudioApi::AAudio, std::memory_order_relaxed);
    tel.xRunCount.store(0, std::memory_order_relaxed);
    const float initialLatencyMs = (static_cast<float>(framesPerBurst * targetBursts) / static_cast<float>(sampleRate)) * 2000.0f;
    tel.latencyMs.store(initialLatencyMs, std::memory_order_relaxed);

    res = inputStream_->requestStart();
    if (res != oboe::Result::OK) {
        __android_log_print(ANDROID_LOG_ERROR, kTag, "Input start failed: %s", oboe::convertToText(res));
        closeStreamsLocked();
        return false;
    }

    res = outputStream_->requestStart();
    if (res != oboe::Result::OK) {
        __android_log_print(ANDROID_LOG_ERROR, kTag, "Output start failed: %s", oboe::convertToText(res));
        closeStreamsLocked();
        return false;
    }

    running_.store(true, std::memory_order_release);
    return true;
}

void LiveMicOboeEngine::closeStreamsLocked() noexcept {
    running_.store(false, std::memory_order_release);
    if (outputStream_) {
        outputStream_->requestStop();
        outputStream_->close();
        outputStream_.reset();
    }
    if (inputStream_) {
        inputStream_->requestStop();
        inputStream_->close();
        inputStream_.reset();
    }
    pipeline_.reset();
}

void LiveMicOboeEngine::setMuted(bool muted) noexcept {
    pipeline_.params().muted.store(muted, std::memory_order_relaxed);
}

void LiveMicOboeEngine::setSafetyAttenuation(bool active) noexcept {
    pipeline_.params().safetyAttenuationActive.store(active, std::memory_order_relaxed);
}

void LiveMicOboeEngine::setRecordingEnabled(bool enabled) noexcept {
    if (enabled && !pipeline_.params().recordingEnabled.load(std::memory_order_relaxed)) {
        recordRing_.reset();
    }
    pipeline_.params().recordingEnabled.store(enabled, std::memory_order_relaxed);
}

void LiveMicOboeEngine::setParams(
    float preampGainDb,
    float bassBoostDb,
    float bassFreqHz,
    float vocalPresenceDb,
    float vocalPresenceFreqHz,
    float rumbleHpfHz,
    bool noiseGateEnabled,
    float noiseGateThresholdDb,
    bool strictVoiceVadEnabled,
    bool dePlosiveEnabled,
    float dePlosiveStrength,
    bool agcEnabled,
    float agcTargetDb,
    float agcMaxBoostDb,
    float compThresholdDb,
    float compRatio,
    float limiterCeilingDb,
    bool freqShiftEnabled,
    float freqShiftHz,
    bool phaseInvertEnabled,
    bool autoNotchEnabled,
    bool panicDuckingEnabled
) noexcept {
    auto& p = pipeline_.params();
    p.preampGainDb.store(preampGainDb, std::memory_order_relaxed);
    p.bassBoostDb.store(bassBoostDb, std::memory_order_relaxed);
    p.bassFreqHz.store(bassFreqHz, std::memory_order_relaxed);
    p.vocalPresenceDb.store(vocalPresenceDb, std::memory_order_relaxed);
    p.vocalPresenceFreqHz.store(vocalPresenceFreqHz, std::memory_order_relaxed);
    p.rumbleHpfHz.store(rumbleHpfHz, std::memory_order_relaxed);
    p.noiseGateEnabled.store(noiseGateEnabled, std::memory_order_relaxed);
    p.noiseGateThresholdDb.store(noiseGateThresholdDb, std::memory_order_relaxed);
    p.strictVoiceVadEnabled.store(strictVoiceVadEnabled, std::memory_order_relaxed);
    p.dePlosiveEnabled.store(dePlosiveEnabled, std::memory_order_relaxed);
    p.dePlosiveStrength.store(dePlosiveStrength, std::memory_order_relaxed);
    p.agcEnabled.store(agcEnabled, std::memory_order_relaxed);
    p.agcTargetDb.store(agcTargetDb, std::memory_order_relaxed);
    p.agcMaxBoostDb.store(agcMaxBoostDb, std::memory_order_relaxed);
    p.compThresholdDb.store(compThresholdDb, std::memory_order_relaxed);
    p.compRatio.store(compRatio, std::memory_order_relaxed);
    p.limiterCeilingDb.store(limiterCeilingDb, std::memory_order_relaxed);
    p.freqShiftEnabled.store(freqShiftEnabled, std::memory_order_relaxed);
    p.freqShiftHz.store(freqShiftHz, std::memory_order_relaxed);
    p.phaseInvertEnabled.store(phaseInvertEnabled, std::memory_order_relaxed);
    p.autoNotchEnabled.store(autoNotchEnabled, std::memory_order_relaxed);
    p.panicDuckingEnabled.store(panicDuckingEnabled, std::memory_order_relaxed);
    p.filterRevision.fetch_add(1, std::memory_order_release);
}

int32_t LiveMicOboeEngine::readRecordedPcm(float* dst, int32_t maxSamples) noexcept {
    if (!dst || maxSamples <= 0) return 0;
    return static_cast<int32_t>(recordRing_.read(dst, static_cast<size_t>(maxSamples)));
}

void LiveMicOboeEngine::readTelemetry(float* outValues27) const noexcept {
    if (!outValues27) return;
    const auto& t = pipeline_.telemetry();
    outValues27[0] = t.inputRms.load(std::memory_order_relaxed);
    outValues27[1] = t.outputRms.load(std::memory_order_relaxed);
    outValues27[2] = t.outputPeak.load(std::memory_order_relaxed);
    outValues27[3] = t.gainReductionDb.load(std::memory_order_relaxed);
    outValues27[4] = t.agcBoostDb.load(std::memory_order_relaxed);
    outValues27[5] = t.feedbackFreqHz.load(std::memory_order_relaxed);
    outValues27[6] = static_cast<float>(t.activeNotches.load(std::memory_order_relaxed));
    outValues27[7] = t.howlingDetected.load(std::memory_order_relaxed) ? 1.0f : 0.0f;
    outValues27[8] = t.gateOpen.load(std::memory_order_relaxed) ? 1.0f : 0.0f;
    outValues27[9] = t.latencyMs.load(std::memory_order_relaxed);
    for (int b = 0; b < kSpectrumBands; ++b) {
        outValues27[10 + b] = t.spectrum[b].load(std::memory_order_relaxed);
    }
    outValues27[26] = t.isHumanSpeaking.load(std::memory_order_acquire) ? 1.0f : 0.0f;
}

oboe::DataCallbackResult LiveMicOboeEngine::onAudioReady(
    oboe::AudioStream* audioStream,
    void* audioData,
    int32_t numFrames
) {
    auto* outStereo = static_cast<float*>(audioData);
    if (!outStereo || numFrames <= 0) {
        return oboe::DataCallbackResult::Continue;
    }

    int32_t remaining = numFrames;
    int32_t offset = 0;
    oboe::AudioStream* inStream = inputStream_.get();

    while (remaining > 0) {
        const int32_t chunk = std::min(remaining, kMaxScratchFrames);
        int32_t framesRead = 0;
        if (inStream != nullptr) {
            const auto readResult = inStream->read(inputScratch_.data(), chunk, 0);
            if (readResult) {
                framesRead = readResult.value();
            }
        }
        if (framesRead < chunk) {
            std::fill(inputScratch_.begin() + framesRead, inputScratch_.begin() + chunk, 0.0f);
        }

        pipeline_.processBlock(inputScratch_.data(), processedScratch_.data(), chunk);

        for (int32_t i = 0; i < chunk; ++i) {
            const float s = processedScratch_[i];
            const int32_t dstIdx = (offset + i) * 2;
            outStereo[dstIdx] = s;
            outStereo[dstIdx + 1] = s;
        }

        if (pipeline_.params().recordingEnabled.load(std::memory_order_relaxed)) {
            recordRing_.write(processedScratch_.data(), static_cast<size_t>(chunk));
        }

        offset += chunk;
        remaining -= chunk;
    }

    if (++lastCallbackCounter_ >= 40) {
        lastCallbackCounter_ = 0;
        const auto latencyResult = audioStream->calculateLatencyMillis();
        if (latencyResult && latencyResult.value() > 0.0) {
            pipeline_.mutableTelemetry().latencyMs.store(
                static_cast<float>(latencyResult.value() * 1.8),
                std::memory_order_relaxed
            );
        }
        const auto xruns = audioStream->getXRunCount();
        if (xruns) {
            pipeline_.mutableTelemetry().xRunCount.store(xruns.value(), std::memory_order_relaxed);
        }
    }

    return oboe::DataCallbackResult::Continue;
}

void LiveMicOboeEngine::onErrorBeforeClose(oboe::AudioStream* /*audioStream*/, oboe::Result error) {
    __android_log_print(ANDROID_LOG_WARN, kTag, "Stream error before close: %s", oboe::convertToText(error));
}

void LiveMicOboeEngine::onErrorAfterClose(oboe::AudioStream* /*audioStream*/, oboe::Result error) {
    if (error == oboe::Result::ErrorDisconnected && running_.load(std::memory_order_acquire)) {
        start(
            lastInputDeviceId_.load(std::memory_order_relaxed),
            lastOutputDeviceId_.load(std::memory_order_relaxed),
            lastBtOutput_.load(std::memory_order_relaxed)
        );
    }
}

} // namespace equiliser::livemic
