#pragma once

#include <array>
#include <atomic>
#include <cstdint>
#include <jni.h>
#include <memory>
#include <mutex>
#include <thread>

#include <oboe/Oboe.h>

#include "live_mic_dsp.hpp"

namespace equiliser::livemic {

class LiveMicOboeEngine final : public oboe::AudioStreamDataCallback,
                                public oboe::AudioStreamErrorCallback {
public:
    LiveMicOboeEngine() noexcept = default;
    ~LiveMicOboeEngine() noexcept override;

    LiveMicOboeEngine(const LiveMicOboeEngine&) = delete;
    LiveMicOboeEngine& operator=(const LiveMicOboeEngine&) = delete;

    void setSpeakingCallback(JavaVM* vm, jobject listenerGlobalRef, jmethodID methodId) noexcept;
    void clearSpeakingCallback(JNIEnv* env) noexcept;

    bool start(
        int32_t inputDeviceId,
        int32_t outputDeviceId,
        bool isBluetoothInput,
        bool isBluetoothOutput
    ) noexcept;

    void stop() noexcept;
    bool isRunning() const noexcept { return running_.load(std::memory_order_acquire); }

    void setMuted(bool muted) noexcept;
    void setSafetyAttenuation(bool active) noexcept;
    void setRecordingEnabled(bool enabled) noexcept;

    void setParams(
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
    ) noexcept;

    int32_t readRecordedPcm(float* dst, int32_t maxSamples) noexcept;
    void readTelemetry(float* outValues27) const noexcept;
    void getActualDeviceIds(int32_t outIds2[2]) const noexcept;

    // oboe::AudioStreamDataCallback (real-time audio thread: zero locks, zero allocs, zero JNI)
    oboe::DataCallbackResult onAudioReady(
        oboe::AudioStream* audioStream,
        void* audioData,
        int32_t numFrames
    ) override;

    // oboe::AudioStreamErrorCallback
    void onErrorBeforeClose(oboe::AudioStream* audioStream, oboe::Result error) override;
    void onErrorAfterClose(oboe::AudioStream* audioStream, oboe::Result error) override;

private:
    static constexpr int32_t kMaxScratchFrames = 2048;
    static constexpr size_t kRecordRingCapacity = 131072;

    bool openStreamsLocked(
        int32_t inputDeviceId,
        int32_t outputDeviceId,
        bool isBluetoothInput,
        bool isBluetoothOutput
    ) noexcept;
    void closeStreamsLocked() noexcept;
    void drainInputStreamLocked() noexcept;
    void startCallbackThreadLocked() noexcept;
    void stopCallbackThreadLocked() noexcept;

    std::mutex lifecycleMutex_{};
    std::shared_ptr<oboe::AudioStream> inputStream_{};
    std::shared_ptr<oboe::AudioStream> outputStream_{};
    std::atomic<oboe::AudioStream*> activeInputStream_{nullptr};
    std::atomic<bool> running_{false};
    std::atomic<bool> stopping_{false};
    std::atomic<bool> callbackThreadRun_{false};
    std::thread callbackThread_{};

    std::atomic<int32_t> lastInputDeviceId_{0};
    std::atomic<int32_t> lastOutputDeviceId_{0};
    std::atomic<bool> lastBtInput_{false};
    std::atomic<bool> lastBtOutput_{false};

    // Non-RT JNI speaking callback fields
    JavaVM* javaVm_{nullptr};
    jobject speakingListenerRef_{nullptr};
    jmethodID onSpeakingMethod_{nullptr};

    LiveMicDspPipeline pipeline_{};
    SpscRingBuffer<float, kRecordRingCapacity> recordRing_{};
    std::array<float, kMaxScratchFrames> inputScratch_{};
    std::array<float, kMaxScratchFrames> processedScratch_{};
    std::atomic<int32_t> lastCallbackCounter_{0};
};

} // namespace equiliser::livemic
