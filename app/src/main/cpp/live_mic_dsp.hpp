#pragma once

#include <algorithm>
#include <array>
#include <atomic>
#include <cmath>
#include <cstdint>
#include <cstring>

namespace equiliser::livemic {

constexpr double kPi = 3.14159265358979323846;
constexpr double kTwoPi = 6.28318530717958647692;
constexpr float kMinLinearGain = 1e-6f;
constexpr int kSpectrumBands = 16;
constexpr int kFftSize = 256;
constexpr int kMaxNotchFilters = 4;

inline float dbToLinear(float db) noexcept {
    return std::pow(10.0f, db * 0.05f);
}

inline float linearToDb(float lin) noexcept {
    return 20.0f * std::log10(std::max(lin, kMinLinearGain));
}

inline float sanitizeSample(float x) noexcept {
    if (!std::isfinite(x)) return 0.0f;
    return std::clamp(x, -8.0f, 8.0f);
}

// Lock-free Single-Producer Single-Consumer ring buffer (Capacity MUST be power of 2).
template <typename T, size_t Capacity>
class SpscRingBuffer {
    static_assert((Capacity & (Capacity - 1)) == 0, "Capacity must be a power of 2");

public:
    SpscRingBuffer() noexcept = default;

    // Only call when producer & consumer are quiescent (start/stop/route switch).
    void reset() noexcept {
        writeIndex_.store(0, std::memory_order_relaxed);
        readIndex_.store(0, std::memory_order_relaxed);
        std::memset(buffer_.data(), 0, buffer_.size() * sizeof(T));
    }

    size_t availableRead() const noexcept {
        const size_t w = writeIndex_.load(std::memory_order_acquire);
        const size_t r = readIndex_.load(std::memory_order_relaxed);
        return w - r;
    }

    size_t availableWrite() const noexcept {
        return Capacity - availableRead() - 1;
    }

    size_t write(const T* data, size_t count) noexcept {
        if (!data || count == 0) return 0;
        const size_t w = writeIndex_.load(std::memory_order_relaxed);
        const size_t r = readIndex_.load(std::memory_order_acquire);
        const size_t freeSpace = (Capacity - 1) - (w - r);
        const size_t toWrite = std::min(count, freeSpace);
        if (toWrite == 0) return 0;

        constexpr size_t kMask = Capacity - 1;
        const size_t firstPart = std::min(toWrite, Capacity - (w & kMask));
        std::memcpy(&buffer_[w & kMask], data, firstPart * sizeof(T));
        const size_t secondPart = toWrite - firstPart;
        if (secondPart > 0) {
            std::memcpy(&buffer_[0], data + firstPart, secondPart * sizeof(T));
        }
        writeIndex_.store(w + toWrite, std::memory_order_release);
        return toWrite;
    }

    // Zero-fills any remaining frames in `out` when available data < count (prevents stale replay).
    size_t readOrZero(T* out, size_t count) noexcept {
        if (!out || count == 0) return 0;
        const size_t w = writeIndex_.load(std::memory_order_acquire);
        const size_t r = readIndex_.load(std::memory_order_relaxed);
        const size_t avail = w - r;
        const size_t toRead = std::min(count, avail);

        if (toRead > 0) {
            constexpr size_t kMask = Capacity - 1;
            const size_t firstPart = std::min(toRead, Capacity - (r & kMask));
            std::memcpy(out, &buffer_[r & kMask], firstPart * sizeof(T));
            const size_t secondPart = toRead - firstPart;
            if (secondPart > 0) {
                std::memcpy(out + firstPart, &buffer_[0], secondPart * sizeof(T));
            }
            readIndex_.store(r + toRead, std::memory_order_release);
        }
        if (toRead < count) {
            std::memset(out + toRead, 0, (count - toRead) * sizeof(T));
        }
        return toRead;
    }

    size_t read(T* out, size_t count) noexcept {
        if (!out || count == 0) return 0;
        const size_t w = writeIndex_.load(std::memory_order_acquire);
        const size_t r = readIndex_.load(std::memory_order_relaxed);
        const size_t avail = w - r;
        const size_t toRead = std::min(count, avail);
        if (toRead == 0) return 0;

        constexpr size_t kMask = Capacity - 1;
        const size_t firstPart = std::min(toRead, Capacity - (r & kMask));
        std::memcpy(out, &buffer_[r & kMask], firstPart * sizeof(T));
        const size_t secondPart = toRead - firstPart;
        if (secondPart > 0) {
            std::memcpy(out + firstPart, &buffer_[0], secondPart * sizeof(T));
        }
        readIndex_.store(r + toRead, std::memory_order_release);
        return toRead;
    }

private:
    std::array<T, Capacity> buffer_{};
    alignas(64) std::atomic<size_t> writeIndex_{0};
    alignas(64) std::atomic<size_t> readIndex_{0};
};

// Direct Form II Transposed RBJ Biquad Filter (allocation-free, real-time safe).
class BiquadFilter {
public:
    void reset() noexcept {
        z1_ = 0.0;
        z2_ = 0.0;
    }

    void setBypass() noexcept {
        b0_ = 1.0; b1_ = 0.0; b2_ = 0.0;
        a1_ = 0.0; a2_ = 0.0;
    }

    void setHighPass(double sampleRate, double freqHz, double q = 0.70710678) noexcept {
        const double sr = std::max(8000.0, sampleRate);
        const double f = std::clamp(freqHz, 15.0, sr * 0.45);
        const double w0 = kTwoPi * f / sr;
        const double cosW = std::cos(w0);
        const double alpha = std::sin(w0) / (2.0 * std::max(0.1, q));
        const double norm = 1.0 / (1.0 + alpha);

        b0_ = (1.0 + cosW) * 0.5 * norm;
        b1_ = -(1.0 + cosW) * norm;
        b2_ = (1.0 + cosW) * 0.5 * norm;
        a1_ = (-2.0 * cosW) * norm;
        a2_ = (1.0 - alpha) * norm;
    }

    void setLowPass(double sampleRate, double freqHz, double q = 0.70710678) noexcept {
        const double sr = std::max(8000.0, sampleRate);
        const double f = std::clamp(freqHz, 20.0, sr * 0.45);
        const double w0 = kTwoPi * f / sr;
        const double cosW = std::cos(w0);
        const double alpha = std::sin(w0) / (2.0 * std::max(0.1, q));
        const double norm = 1.0 / (1.0 + alpha);

        b0_ = (1.0 - cosW) * 0.5 * norm;
        b1_ = (1.0 - cosW) * norm;
        b2_ = (1.0 - cosW) * 0.5 * norm;
        a1_ = (-2.0 * cosW) * norm;
        a2_ = (1.0 - alpha) * norm;
    }

    void setLowShelf(double sampleRate, double freqHz, double gainDb, double slope = 0.85) noexcept {
        if (std::abs(gainDb) < 0.01) {
            setBypass();
            return;
        }
        const double sr = std::max(8000.0, sampleRate);
        const double f = std::clamp(freqHz, 20.0, sr * 0.40);
        const double A = std::pow(10.0, std::clamp(gainDb, -24.0, 24.0) / 40.0);
        const double w0 = kTwoPi * f / sr;
        const double cosW = std::cos(w0);
        const double sinW = std::sin(w0);
        const double alpha = sinW * 0.5 * std::sqrt(std::max(0.01, (A + 1.0 / A) * (1.0 / slope - 1.0) + 2.0));
        const double twoSqrtAAlpha = 2.0 * std::sqrt(A) * alpha;

        const double a0 = (A + 1.0) + (A - 1.0) * cosW + twoSqrtAAlpha;
        const double norm = 1.0 / a0;
        b0_ = (A * ((A + 1.0) - (A - 1.0) * cosW + twoSqrtAAlpha)) * norm;
        b1_ = (2.0 * A * ((A - 1.0) - (A + 1.0) * cosW)) * norm;
        b2_ = (A * ((A + 1.0) - (A - 1.0) * cosW - twoSqrtAAlpha)) * norm;
        a1_ = (-2.0 * ((A - 1.0) + (A + 1.0) * cosW)) * norm;
        a2_ = ((A + 1.0) + (A - 1.0) * cosW - twoSqrtAAlpha) * norm;
    }

    void setPeaking(double sampleRate, double freqHz, double gainDb, double q = 1.2) noexcept {
        if (std::abs(gainDb) < 0.01) {
            setBypass();
            return;
        }
        const double sr = std::max(8000.0, sampleRate);
        const double f = std::clamp(freqHz, 20.0, sr * 0.45);
        const double A = std::pow(10.0, std::clamp(gainDb, -24.0, 24.0) / 40.0);
        const double w0 = kTwoPi * f / sr;
        const double cosW = std::cos(w0);
        const double alpha = std::sin(w0) / (2.0 * std::max(0.1, q));

        const double a0 = 1.0 + alpha / A;
        const double norm = 1.0 / a0;
        b0_ = (1.0 + alpha * A) * norm;
        b1_ = (-2.0 * cosW) * norm;
        b2_ = (1.0 - alpha * A) * norm;
        a1_ = (-2.0 * cosW) * norm;
        a2_ = (1.0 - alpha / A) * norm;
    }

    void setNotch(double sampleRate, double freqHz, double q = 14.0) noexcept {
        const double sr = std::max(8000.0, sampleRate);
        const double f = std::clamp(freqHz, 80.0, sr * 0.45);
        const double w0 = kTwoPi * f / sr;
        const double cosW = std::cos(w0);
        const double alpha = std::sin(w0) / (2.0 * std::max(0.5, q));
        const double norm = 1.0 / (1.0 + alpha);

        b0_ = norm;
        b1_ = (-2.0 * cosW) * norm;
        b2_ = norm;
        a1_ = (-2.0 * cosW) * norm;
        a2_ = (1.0 - alpha) * norm;
    }

    inline float process(float input) noexcept {
        const double x = static_cast<double>(input);
        const double y = b0_ * x + z1_;
        z1_ = b1_ * x - a1_ * y + z2_;
        z2_ = b2_ * x - a2_ * y;
        return static_cast<float>(y);
    }

private:
    double b0_{1.0}, b1_{0.0}, b2_{0.0};
    double a1_{0.0}, a2_{0.0};
    double z1_{0.0}, z2_{0.0};
};

class FirstOrderAllPass {
public:
    void setCoeff(float a) noexcept { a_ = a; }
    void reset() noexcept { x1_ = 0.0f; y1_ = 0.0f; }

    inline float process(float x) noexcept {
        const float y = a_ * (x - y1_) + x1_;
        x1_ = x;
        y1_ = y;
        return y;
    }

private:
    float a_{0.0f};
    float x1_{0.0f};
    float y1_{0.0f};
};

// Zero-allocation 256-point Radix-2 Cooley-Tukey FFT.
class SpectrumAnalyzer {
public:
    SpectrumAnalyzer() noexcept {
        for (int i = 0; i < kFftSize; ++i) {
            window_[i] = 0.5f * (1.0f - std::cos(static_cast<float>(kTwoPi * i / (kFftSize - 1))));
        }
        for (int i = 0; i < kFftSize; ++i) {
            int rev = 0;
            int x = i;
            for (int b = 0; b < 8; ++b) {
                rev = (rev << 1) | (x & 1);
                x >>= 1;
            }
            bitRev_[i] = static_cast<uint8_t>(rev);
        }
    }

    void reset() noexcept {
        ring_.fill(0.0f);
        writePos_ = 0;
        hopCounter_ = 0;
        bins16_.fill(0.0f);
        magnitudes_.fill(0.0f);
    }

    inline bool pushSample(float s) noexcept {
        ring_[writePos_] = s;
        writePos_ = (writePos_ + 1) & (kFftSize - 1);
        ++hopCounter_;
        if (hopCounter_ < kFftSize / 2) {
            return false;
        }
        hopCounter_ = 0;
        computeFft();
        return true;
    }

    const std::array<float, kFftSize / 2>& rawMagnitudes() const noexcept { return magnitudes_; }
    const std::array<float, kSpectrumBands>& bands16() const noexcept { return bins16_; }

private:
    void computeFft() noexcept {
        for (int i = 0; i < kFftSize; ++i) {
            const int srcIdx = (writePos_ + i) & (kFftSize - 1);
            const int dstIdx = bitRev_[i];
            real_[dstIdx] = ring_[srcIdx] * window_[i];
            imag_[dstIdx] = 0.0f;
        }

        for (int size = 2; size <= kFftSize; size <<= 1) {
            const int half = size >> 1;
            const float angleStep = -static_cast<float>(kTwoPi) / static_cast<float>(size);
            const float wR = std::cos(angleStep);
            const float wI = std::sin(angleStep);
            for (int start = 0; start < kFftSize; start += size) {
                float uR = 1.0f;
                float uI = 0.0f;
                for (int k = 0; k < half; ++k) {
                    const int i0 = start + k;
                    const int i1 = i0 + half;
                    const float tR = uR * real_[i1] - uI * imag_[i1];
                    const float tI = uR * imag_[i1] + uI * real_[i1];
                    real_[i1] = real_[i0] - tR;
                    imag_[i1] = imag_[i0] - tI;
                    real_[i0] += tR;
                    imag_[i0] += tI;
                    const float nextUR = uR * wR - uI * wI;
                    uI = uR * wI + uI * wR;
                    uR = nextUR;
                }
            }
        }

        constexpr float kNorm = 2.0f / static_cast<float>(kFftSize);
        for (int i = 0; i < kFftSize / 2; ++i) {
            const float r = real_[i];
            const float im = imag_[i];
            magnitudes_[i] = std::sqrt(r * r + im * im) * kNorm;
        }

        static constexpr std::array<int, kSpectrumBands + 1> kEdges = {
            1, 2, 3, 4, 6, 8, 11, 14, 19, 25, 33, 43, 56, 73, 94, 111, 127
        };
        for (int b = 0; b < kSpectrumBands; ++b) {
            float peak = 0.0f;
            for (int k = kEdges[b]; k <= kEdges[b + 1]; ++k) {
                peak = std::max(peak, magnitudes_[k]);
            }
            const float db = linearToDb(peak);
            const float norm01 = std::clamp((db + 58.0f) / 56.0f, 0.0f, 1.0f);
            bins16_[b] = bins16_[b] * 0.50f + norm01 * 0.50f;
        }
    }

    std::array<float, kFftSize> window_{};
    std::array<uint8_t, kFftSize> bitRev_{};
    std::array<float, kFftSize> ring_{};
    std::array<float, kFftSize> real_{};
    std::array<float, kFftSize> imag_{};
    std::array<float, kFftSize / 2> magnitudes_{};
    std::array<float, kSpectrumBands> bins16_{};
    int writePos_{0};
    int hopCounter_{0};
};

// Strict Formant-Based Human Voice Activity Detector (VAD) + Anti-Scratch / Anti-Tap Rejector.
class HumanVoiceActivityDetector {
public:
    void prepare(double sampleRate) noexcept {
        sampleRate_ = std::max(8000.0, sampleRate);
        binHz_ = static_cast<float>(sampleRate_ / static_cast<double>(kFftSize));
        hopSamples_ = kFftSize / 2;
        attackCoeff_ = std::exp(-1.0f / static_cast<float>(sampleRate_ * 0.0025));
        releaseCoeff_ = std::exp(-1.0f / static_cast<float>(sampleRate_ * 0.028));
        holdHopsMax_ = std::max(1, static_cast<int>((0.300 * sampleRate_) / static_cast<double>(hopSamples_)));
        reset();
    }

    void reset() noexcept {
        fft_.reset();
        noiseFloorRms_ = 0.0040f;
        prevSample_ = 0.0f;
        hopSqSum_ = 0.0;
        hopPeak_ = 0.0f;
        hopZeroCrossings_ = 0;
        hopCount_ = 0;
        consecutiveVoiceHops_ = 0;
        holdHopsRemaining_ = 0;
        speaking_ = false;
        gateGain_ = 0.0f;
        lastVocalRatio_ = 0.0f;
        lastFlatness_ = 1.0f;
        lastZcr_ = 0.0f;
    }

    inline void pushInputSample(float x, bool enabled, float thresholdDb, bool strictMode) noexcept {
        const float s = sanitizeSample(x);
        hopSqSum_ += static_cast<double>(s) * static_cast<double>(s);
        const float a = std::abs(s);
        if (a > hopPeak_) hopPeak_ = a;
        if ((s >= 0.0f && prevSample_ < 0.0f) || (s < 0.0f && prevSample_ >= 0.0f)) {
            ++hopZeroCrossings_;
        }
        prevSample_ = s;
        ++hopCount_;

        if (fft_.pushSample(s) || hopCount_ >= hopSamples_) {
            evaluateHop(enabled, thresholdDb, strictMode);
            hopSqSum_ = 0.0;
            hopPeak_ = 0.0f;
            hopZeroCrossings_ = 0;
            hopCount_ = 0;
        }
    }

    inline float nextGateGain(bool enabled) noexcept {
        if (!enabled) {
            speaking_ = false;
            gateGain_ = 1.0f;
            return 1.0f;
        }
        const float target = speaking_ ? 1.0f : 0.0f;
        const float c = (target > gateGain_) ? attackCoeff_ : releaseCoeff_;
        gateGain_ = c * gateGain_ + (1.0f - c) * target;
        if (!speaking_ && gateGain_ < 0.002f) {
            gateGain_ = 0.0f;
        }
        return gateGain_;
    }

    bool isHumanSpeaking() const noexcept { return speaking_; }
    float gateGain() const noexcept { return gateGain_; }

private:
    void evaluateHop(bool enabled, float thresholdDb, bool strictMode) noexcept {
        if (!enabled) {
            speaking_ = false;
            return;
        }
        const int n = std::max(1, hopCount_);
        const float hopRms = static_cast<float>(std::sqrt(hopSqSum_ / static_cast<double>(n)));
        const float zcr = static_cast<float>(hopZeroCrossings_) / static_cast<float>(n);
        const float crest = hopPeak_ / (hopRms + 1e-5f);
        lastZcr_ = zcr;

        const auto& mags = fft_.rawMagnitudes();
        const int subEnd = std::clamp(static_cast<int>(85.0f / binHz_), 1, kFftSize / 2 - 1);
        const int vocalStart = std::max(1, subEnd);
        const int vocalEnd = std::clamp(static_cast<int>(3400.0f / binHz_), vocalStart + 1, kFftSize / 2 - 1);
        const int highStart = std::clamp(static_cast<int>(4200.0f / binHz_), vocalEnd + 1, kFftSize / 2 - 1);
        const int sfmEnd = std::clamp(static_cast<int>(6000.0f / binHz_), vocalEnd + 1, kFftSize / 2 - 1);

        double subEnergy = 0.0;
        double vocalEnergy = 0.0;
        double highEnergy = 0.0;
        double totalEnergy = 1e-12;
        double logSum = 0.0;
        double linSum = 0.0;
        int sfmBins = 0;

        for (int k = 1; k < kFftSize / 2; ++k) {
            const float m = mags[k];
            const double e = static_cast<double>(m) * static_cast<double>(m);
            totalEnergy += e;
            if (k < subEnd) subEnergy += e;
            if (k >= vocalStart && k <= vocalEnd) vocalEnergy += e;
            if (k >= highStart) highEnergy += e;
            if (k >= vocalStart && k <= sfmEnd) {
                const double val = std::max(static_cast<double>(m), 1e-7);
                logSum += std::log(val);
                linSum += val;
                ++sfmBins;
            }
        }

        const float vocalRatio = static_cast<float>(vocalEnergy / totalEnergy);
        const float subToVocal = static_cast<float>(subEnergy / (vocalEnergy + 1e-10));
        const float highToVocal = static_cast<float>(highEnergy / (vocalEnergy + 1e-10));
        const float flatness = (sfmBins > 0 && linSum > 1e-9)
            ? static_cast<float>(std::exp(logSum / static_cast<double>(sfmBins)) / (linSum / static_cast<double>(sfmBins)))
            : 1.0f;

        lastVocalRatio_ = vocalRatio;
        lastFlatness_ = flatness;

        if (!speaking_) {
            if (hopRms < noiseFloorRms_) {
                noiseFloorRms_ = noiseFloorRms_ * 0.85f + hopRms * 0.15f;
            } else {
                noiseFloorRms_ = noiseFloorRms_ * 0.992f + std::min(hopRms, 0.045f) * 0.008f;
            }
        }

        const float userThreshLin = dbToLinear(std::clamp(thresholdDb, -62.0f, -18.0f));
        const float energyThresh = std::max(userThreshLin, noiseFloorRms_ * (strictMode ? 3.2f : 2.3f));

        const bool loudEnough = hopRms >= energyThresh && hopRms >= 0.006f;
        const bool vocalBandDominant = vocalRatio >= (strictMode ? 0.56f : 0.44f);
        const bool notRumbleOrTap = subToVocal <= (strictMode ? 0.55f : 0.85f);
        const bool notScratchOrHiss = highToVocal <= (strictMode ? 0.55f : 0.85f);
        const bool tonalNotWhiteNoise = flatness <= (strictMode ? 0.48f : 0.62f);
        const bool validZcr = zcr >= 0.010f && zcr <= (strictMode ? 0.25f : 0.34f);
        const bool notSharpImpulse = crest <= (strictMode ? 7.2f : 9.5f);

        const bool isVoiceFrame = loudEnough &&
            vocalBandDominant &&
            notRumbleOrTap &&
            notScratchOrHiss &&
            tonalNotWhiteNoise &&
            validZcr &&
            notSharpImpulse;

        const int requiredOnsetHops = strictMode ? 3 : 2;
        if (isVoiceFrame) {
            consecutiveVoiceHops_ = std::min(consecutiveVoiceHops_ + 1, 16);
            if (consecutiveVoiceHops_ >= requiredOnsetHops) {
                speaking_ = true;
                holdHopsRemaining_ = holdHopsMax_;
            }
        } else {
            consecutiveVoiceHops_ = 0;
            if (speaking_) {
                if (holdHopsRemaining_ > 0) {
                    --holdHopsRemaining_;
                } else {
                    speaking_ = false;
                }
            }
        }
    }

    double sampleRate_{48000.0};
    float binHz_{187.5f};
    int hopSamples_{128};
    float attackCoeff_{0.99f};
    float releaseCoeff_{0.999f};
    int holdHopsMax_{112};
    SpectrumAnalyzer fft_{};
    float noiseFloorRms_{0.0040f};
    float prevSample_{0.0f};
    double hopSqSum_{0.0};
    float hopPeak_{0.0f};
    int hopZeroCrossings_{0};
    int hopCount_{0};
    int consecutiveVoiceHops_{0};
    int holdHopsRemaining_{0};
    bool speaking_{false};
    float gateGain_{0.0f};
    float lastVocalRatio_{0.0f};
    float lastFlatness_{1.0f};
    float lastZcr_{0.0f};
};

// Fast broadband transient / cable-rub / handling-noise spike tamer.
class TransientSpikeLimiter {
public:
    void prepare(double sampleRate) noexcept {
        sampleRate_ = std::max(8000.0, sampleRate);
        attackCoeff_ = std::exp(-1.0f / static_cast<float>(sampleRate_ * 0.0004));
        releaseCoeff_ = std::exp(-1.0f / static_cast<float>(sampleRate_ * 0.022));
        slowCoeff_ = std::exp(-1.0f / static_cast<float>(sampleRate_ * 0.060));
        reset();
    }

    void reset() noexcept {
        prev_ = 0.0f;
        fastEnv_ = 0.0f;
        slowEnv_ = 0.002f;
        duckGain_ = 1.0f;
    }

    inline float process(float x) noexcept {
        const float slew = std::abs(x - prev_);
        prev_ = x;
        fastEnv_ = (slew > fastEnv_)
            ? (attackCoeff_ * fastEnv_ + (1.0f - attackCoeff_) * slew)
            : (releaseCoeff_ * fastEnv_ + (1.0f - releaseCoeff_) * slew);
        slowEnv_ = slowCoeff_ * slowEnv_ + (1.0f - slowCoeff_) * std::min(slew, 0.25f);
        const float target = (fastEnv_ > 0.28f && fastEnv_ > slowEnv_ * 4.5f)
            ? std::clamp(0.28f / fastEnv_, 0.18f, 1.0f)
            : 1.0f;
        const float c = (target < duckGain_) ? attackCoeff_ : releaseCoeff_;
        duckGain_ = c * duckGain_ + (1.0f - c) * target;
        return x * duckGain_;
    }

private:
    double sampleRate_{48000.0};
    float attackCoeff_{0.95f};
    float releaseCoeff_{0.999f};
    float slowCoeff_{0.999f};
    float prev_{0.0f};
    float fastEnv_{0.0f};
    float slowEnv_{0.002f};
    float duckGain_{1.0f};
};

// Split-band De-Plosive & Wind Pop Filter.
class DePlosiveFilter {
public:
    void prepare(double sampleRate) noexcept {
        sampleRate_ = std::max(8000.0, sampleRate);
        lowSplit_.setLowPass(sampleRate_, 145.0, 0.707);
        attackCoeff_ = std::exp(-1.0f / static_cast<float>(sampleRate_ * 0.0015));
        releaseCoeff_ = std::exp(-1.0f / static_cast<float>(sampleRate_ * 0.045));
        highEnvCoeff_ = std::exp(-1.0f / static_cast<float>(sampleRate_ * 0.012));
        reset();
    }

    void reset() noexcept {
        lowSplit_.reset();
        lowEnv_ = 0.0f;
        highEnv_ = 0.0f;
        duckGain_ = 1.0f;
    }

    inline float process(float x, bool enabled, float strength01) noexcept {
        if (!enabled || strength01 <= 0.01f) return x;
        const float low = lowSplit_.process(x);
        const float high = x - low;

        const float absLow = std::abs(low);
        const float absHigh = std::abs(high);
        lowEnv_ = (absLow > lowEnv_)
            ? (attackCoeff_ * lowEnv_ + (1.0f - attackCoeff_) * absLow)
            : (releaseCoeff_ * lowEnv_ + (1.0f - releaseCoeff_) * absLow);
        highEnv_ = highEnvCoeff_ * highEnv_ + (1.0f - highEnvCoeff_) * absHigh;

        const float ratio = lowEnv_ / (highEnv_ + 0.015f);
        float targetGain = 1.0f;
        if (lowEnv_ > 0.08f && ratio > 2.4f) {
            const float excess = std::clamp((ratio - 2.4f) / 4.5f, 0.0f, 1.0f);
            targetGain = 1.0f - excess * (0.88f * strength01);
        }
        const float coeff = (targetGain < duckGain_) ? attackCoeff_ : releaseCoeff_;
        duckGain_ = coeff * duckGain_ + (1.0f - coeff) * targetGain;
        return low * duckGain_ + high;
    }

private:
    double sampleRate_{48000.0};
    BiquadFilter lowSplit_{};
    float attackCoeff_{0.99f};
    float releaseCoeff_{0.999f};
    float highEnvCoeff_{0.998f};
    float lowEnv_{0.0f};
    float highEnv_{0.0f};
    float duckGain_{1.0f};
};

// Combines Hilbert SSB Frequency Shifter + Polarity Inversion + 4-band Auto-Notch + Panic Duck.
class FeedbackSuppressor {
public:
    void prepare(double sampleRate) noexcept {
        sampleRate_ = std::max(8000.0, sampleRate);
        static constexpr std::array<float, 6> kCoeffsI = {
            0.47940086558884f, 0.87621849353931f, 0.97659758950819f,
            0.99749925593554f, 0.99950230738126f, 0.99993750298500f
        };
        static constexpr std::array<float, 6> kCoeffsQ = {
            0.16175849836770f, 0.73302893234149f, 0.94534970032911f,
            0.99059915668452f, 0.99859781376315f, 0.99974348723309f
        };
        for (size_t i = 0; i < 6; ++i) {
            apI_[i].setCoeff(kCoeffsI[i]);
            apQ_[i].setCoeff(kCoeffsQ[i]);
        }
        reset();
    }

    void reset() noexcept {
        for (auto& a : apI_) a.reset();
        for (auto& a : apQ_) a.reset();
        hilbertDelay_ = 0.0f;
        phase_ = 0.0;
        for (auto& n : notches_) {
            n.filter.reset();
            n.active = false;
            n.freqHz = 0.0f;
            n.holdSamples = 0;
        }
        ringAccumulator_ = 0;
        autoDuckGain_ = 1.0f;
        lastDetectedFreqHz_ = 0.0f;
        howlingActive_ = false;
        panicHoldSamples_ = 0;
    }

    inline float process(
        float x,
        bool freqShiftEnabled,
        float shiftHz,
        bool phaseInvert,
        bool autoNotchEnabled,
        bool panicDuckingEnabled
    ) noexcept {
        float out = phaseInvert ? -x : x;

        if (freqShiftEnabled && std::abs(shiftHz) > 0.25f) {
            float iSig = hilbertDelay_;
            hilbertDelay_ = out;
            float qSig = out;
            for (auto& s : apI_) iSig = s.process(iSig);
            for (auto& s : apQ_) qSig = s.process(qSig);

            const double delta = kTwoPi * static_cast<double>(std::clamp(shiftHz, -15.0f, 15.0f)) / sampleRate_;
            phase_ += delta;
            if (phase_ >= kTwoPi) phase_ -= kTwoPi;
            if (phase_ < 0.0) phase_ += kTwoPi;

            out = iSig * static_cast<float>(std::cos(phase_)) - qSig * static_cast<float>(std::sin(phase_));
        }

        if (autoNotchEnabled) {
            for (auto& slot : notches_) {
                if (slot.active) {
                    out = slot.filter.process(out);
                    if (slot.holdSamples > 0) --slot.holdSamples;
                    else { slot.active = false; slot.freqHz = 0.0f; }
                }
            }
        }

        if (panicDuckingEnabled) {
            const float target = (panicHoldSamples_ > 0) ? 0.12f : 1.0f;
            if (panicHoldSamples_ > 0) --panicHoldSamples_;
            else howlingActive_ = false;
            const float coeff = (target < autoDuckGain_) ? 0.96f : 0.9992f;
            autoDuckGain_ = coeff * autoDuckGain_ + (1.0f - coeff) * target;
            out *= autoDuckGain_;
        } else {
            autoDuckGain_ = 1.0f;
            howlingActive_ = false;
        }
        return out;
    }

    void inspectSpectrumForHowling(const float* magBins, int binCount, float binHz) noexcept {
        if (!magBins || binCount < 12) return;
        const int minBin = std::max(2, static_cast<int>(250.0f / binHz));
        const int maxBin = std::min(binCount - 2, static_cast<int>(7500.0f / binHz));
        if (maxBin <= minBin) return;

        float sum = 0.0f;
        int peakBin = minBin;
        float peakMag = 0.0f;
        for (int i = minBin; i <= maxBin; ++i) {
            const float m = magBins[i];
            sum += m;
            if (m > peakMag) {
                peakMag = m;
                peakBin = i;
            }
        }
        const float avg = sum / static_cast<float>(maxBin - minBin + 1);
        const float crest = peakMag / (avg + 1e-4f);

        if (peakMag > 0.12f && crest > 7.2f) {
            ringAccumulator_ = std::min(ringAccumulator_ + 2, 16);
            if (ringAccumulator_ >= 4) {
                const float freq = static_cast<float>(peakBin) * binHz;
                deployNotch(freq);
                lastDetectedFreqHz_ = freq;
                if (ringAccumulator_ >= 8 && peakMag > 0.24f) {
                    howlingActive_ = true;
                    panicHoldSamples_ = static_cast<int>(sampleRate_ * 0.55);
                }
            }
        } else {
            ringAccumulator_ = std::max(ringAccumulator_ - 1, 0);
        }
    }

    float lastDetectedFreqHz() const noexcept { return lastDetectedFreqHz_; }
    bool isHowlingActive() const noexcept { return howlingActive_; }
    int activeNotchCount() const noexcept {
        int c = 0;
        for (const auto& n : notches_) if (n.active) ++c;
        return c;
    }

private:
    struct NotchSlot {
        BiquadFilter filter{};
        bool active{false};
        float freqHz{0.0f};
        int holdSamples{0};
    };

    void deployNotch(float freqHz) noexcept {
        const float f = std::clamp(freqHz, 220.0f, static_cast<float>(sampleRate_ * 0.42));
        int chosen = 0;
        int minHold = notches_[0].holdSamples;
        for (int i = 0; i < kMaxNotchFilters; ++i) {
            if (notches_[i].active && std::abs(notches_[i].freqHz - f) < 90.0f) {
                notches_[i].holdSamples = static_cast<int>(sampleRate_ * 4.0);
                return;
            }
            if (!notches_[i].active) { chosen = i; break; }
            if (notches_[i].holdSamples < minHold) { minHold = notches_[i].holdSamples; chosen = i; }
        }
        notches_[chosen].filter.setNotch(sampleRate_, f, 16.0);
        notches_[chosen].active = true;
        notches_[chosen].freqHz = f;
        notches_[chosen].holdSamples = static_cast<int>(sampleRate_ * 4.0);
    }

    double sampleRate_{48000.0};
    std::array<FirstOrderAllPass, 6> apI_{};
    std::array<FirstOrderAllPass, 6> apQ_{};
    float hilbertDelay_{0.0f};
    double phase_{0.0};
    std::array<NotchSlot, kMaxNotchFilters> notches_{};
    int ringAccumulator_{0};
    float autoDuckGain_{1.0f};
    float lastDetectedFreqHz_{0.0f};
    bool howlingActive_{false};
    int panicHoldSamples_{0};
};

// Real-time Pre-Amp + AGC + Soft-Knee Compressor + Limiter (100% dry, zero reverb/delay).
class VocalDynamicsProcessor {
public:
    void prepare(double sampleRate) noexcept {
        sampleRate_ = std::max(8000.0, sampleRate);
        compAttack_ = std::exp(-1.0f / static_cast<float>(sampleRate_ * 0.004));
        compRelease_ = std::exp(-1.0f / static_cast<float>(sampleRate_ * 0.110));
        agcAttack_ = std::exp(-1.0f / static_cast<float>(sampleRate_ * 0.025));
        agcRelease_ = std::exp(-1.0f / static_cast<float>(sampleRate_ * 0.320));
        limAttack_ = std::exp(-1.0f / static_cast<float>(sampleRate_ * 0.0005));
        limRelease_ = std::exp(-1.0f / static_cast<float>(sampleRate_ * 0.055));
        reset();
    }

    void reset() noexcept {
        compEnvDb_ = -60.0f;
        agcGainDb_ = 0.0f;
        limGain_ = 1.0f;
        lastGainReductionDb_ = 0.0f;
    }

    inline float process(
        float x,
        float preampGainDb,
        bool agcEnabled,
        float agcTargetDb,
        float agcMaxBoostDb,
        float compThresholdDb,
        float compRatio,
        float limiterCeilingDb
    ) noexcept {
        float sig = x * dbToLinear(std::clamp(preampGainDb, -12.0f, 30.0f));
        const float sigDb = linearToDb(std::abs(sig));

        if (agcEnabled) {
            const float desiredBoostDb = (sigDb > -52.0f)
                ? std::clamp(agcTargetDb - sigDb, -6.0f, std::clamp(agcMaxBoostDb, 0.0f, 24.0f))
                : 0.0f;
            const float c = (desiredBoostDb < agcGainDb_) ? agcAttack_ : agcRelease_;
            agcGainDb_ = c * agcGainDb_ + (1.0f - c) * desiredBoostDb;
            sig *= dbToLinear(agcGainDb_);
        } else {
            agcGainDb_ = 0.0f;
        }

        const float postAgcDb = linearToDb(std::abs(sig));
        const float envCoeff = (postAgcDb > compEnvDb_) ? compAttack_ : compRelease_;
        compEnvDb_ = envCoeff * compEnvDb_ + (1.0f - envCoeff) * postAgcDb;

        constexpr float kKneeDb = 6.0f;
        const float halfKnee = kKneeDb * 0.5f;
        const float ratio = std::max(1.0f, compRatio);
        const float overshoot = compEnvDb_ - compThresholdDb;
        float gainRedDb = 0.0f;
        if (overshoot > -halfKnee && overshoot < halfKnee) {
            const float t = overshoot + halfKnee;
            gainRedDb = ((1.0f / ratio) - 1.0f) * (t * t) / (2.0f * kKneeDb);
        } else if (overshoot >= halfKnee) {
            gainRedDb = overshoot * ((1.0f / ratio) - 1.0f);
        }
        sig *= dbToLinear(gainRedDb);
        lastGainReductionDb_ = -gainRedDb;

        const float ceilLin = dbToLinear(std::clamp(limiterCeilingDb, -12.0f, -0.1f));
        const float absPost = std::abs(sig);
        const float neededLim = (absPost > ceilLin) ? (ceilLin / absPost) : 1.0f;
        const float lc = (neededLim < limGain_) ? limAttack_ : limRelease_;
        limGain_ = lc * limGain_ + (1.0f - lc) * neededLim;
        sig *= limGain_;

        const float normalized = sig / ceilLin;
        if (std::abs(normalized) > 0.98f) {
            sig = std::tanh(normalized) * ceilLin;
        }
        return sanitizeSample(sig);
    }

    float lastGainReductionDb() const noexcept { return lastGainReductionDb_; }
    float currentAgcBoostDb() const noexcept { return agcGainDb_; }

private:
    double sampleRate_{48000.0};
    float compAttack_{0.99f};
    float compRelease_{0.999f};
    float agcAttack_{0.999f};
    float agcRelease_{0.9999f};
    float limAttack_{0.95f};
    float limRelease_{0.999f};
    float compEnvDb_{-60.0f};
    float agcGainDb_{0.0f};
    float limGain_{1.0f};
    float lastGainReductionDb_{0.0f};
};

// Atomic parameter container updated from UI/JNI thread, read lock-free on audio thread.
// Defaults are strictly DRY (no reverb/delay) and conservative gain to eliminate instant howling.
struct AtomicLiveMicParams {
    std::atomic<bool> muted{false};
    std::atomic<float> preampGainDb{2.0f};
    std::atomic<float> bassBoostDb{0.0f};
    std::atomic<float> bassFreqHz{85.0f};
    std::atomic<float> vocalPresenceDb{1.5f};
    std::atomic<float> vocalPresenceFreqHz{3600.0f};
    std::atomic<float> rumbleHpfHz{85.0f};
    std::atomic<bool> noiseGateEnabled{true};
    std::atomic<float> noiseGateThresholdDb{-40.0f};
    std::atomic<bool> strictVoiceVadEnabled{true};
    std::atomic<bool> dePlosiveEnabled{true};
    std::atomic<float> dePlosiveStrength{0.80f};
    std::atomic<bool> agcEnabled{false};
    std::atomic<float> agcTargetDb{-12.0f};
    std::atomic<float> agcMaxBoostDb{10.0f};
    std::atomic<float> compThresholdDb{-16.0f};
    std::atomic<float> compRatio{3.0f};
    std::atomic<float> limiterCeilingDb{-1.0f};
    std::atomic<bool> freqShiftEnabled{true};
    std::atomic<float> freqShiftHz{6.5f};
    std::atomic<bool> phaseInvertEnabled{false};
    std::atomic<bool> autoNotchEnabled{true};
    std::atomic<bool> panicDuckingEnabled{true};
    std::atomic<bool> safetyAttenuationActive{false};
    std::atomic<bool> recordingEnabled{false};
    std::atomic<uint32_t> filterRevision{1};
};

// Atomic telemetry container written by audio thread, read lock-free by UI thread at 60fps.
struct AtomicLiveMicTelemetry {
    std::atomic<float> inputRms{0.0f};
    std::atomic<float> outputRms{0.0f};
    std::atomic<float> outputPeak{0.0f};
    std::atomic<float> gainReductionDb{0.0f};
    std::atomic<float> agcBoostDb{0.0f};
    std::atomic<float> feedbackFreqHz{0.0f};
    std::atomic<int32_t> activeNotches{0};
    std::atomic<bool> howlingDetected{false};
    std::atomic<bool> gateOpen{false};
    std::atomic<bool> isHumanSpeaking{false};
    std::atomic<uint32_t> speakingEdgeSeq{0};
    std::atomic<float> latencyMs{0.0f};
    std::atomic<int32_t> framesPerBurst{0};
    std::atomic<int32_t> sampleRate{48000};
    std::atomic<bool> exclusiveMode{false};
    std::atomic<bool> usingAaudio{false};
    std::atomic<int32_t> xRunCount{0};
    std::atomic<int32_t> actualInputDeviceId{0};
    std::atomic<int32_t> actualOutputDeviceId{0};
    std::array<std::atomic<float>, kSpectrumBands> spectrum{};
};

// Full real-time mono dry voice DSP pipeline with Formant Human VAD, 20ms smooth gain ramps & zero-floor gate.
class LiveMicDspPipeline {
public:
    void prepare(double sampleRate) noexcept {
        sampleRate_ = std::max(8000.0, sampleRate);
        muteRampStep_ = std::clamp(static_cast<float>(1.0 / (sampleRate_ * 0.020)), 0.0002f, 0.02f);
        safetyRampCoeff_ = std::exp(-1.0f / static_cast<float>(sampleRate_ * 0.020));
        rumbleHpfFilter_.setHighPass(sampleRate_, params_.rumbleHpfHz.load(std::memory_order_relaxed), 0.707);
        bassShelf_.setLowShelf(sampleRate_, params_.bassFreqHz.load(std::memory_order_relaxed), params_.bassBoostDb.load(std::memory_order_relaxed), 0.85);
        vocalPeak_.setPeaking(sampleRate_, params_.vocalPresenceFreqHz.load(std::memory_order_relaxed), params_.vocalPresenceDb.load(std::memory_order_relaxed), 1.35);
        spikeLimiter_.prepare(sampleRate_);
        dePlosive_.prepare(sampleRate_);
        vad_.prepare(sampleRate_);
        feedbackSuppressor_.prepare(sampleRate_);
        dynamics_.prepare(sampleRate_);
        outputSpectrum_.reset();
        appliedRevision_ = params_.filterRevision.load(std::memory_order_relaxed);
        muteSmooth_ = 0.0f;
        safetySmooth_ = params_.safetyAttenuationActive.load(std::memory_order_relaxed) ? 0.06f : 1.0f;
        lastPublishedSpeaking_ = false;
    }

    void reset() noexcept {
        rumbleHpfFilter_.reset();
        bassShelf_.reset();
        vocalPeak_.reset();
        spikeLimiter_.reset();
        dePlosive_.reset();
        vad_.reset();
        feedbackSuppressor_.reset();
        dynamics_.reset();
        outputSpectrum_.reset();
        muteSmooth_ = 0.0f;
        safetySmooth_ = params_.safetyAttenuationActive.load(std::memory_order_relaxed) ? 0.06f : 1.0f;
        lastPublishedSpeaking_ = false;
        telemetry_.isHumanSpeaking.store(false, std::memory_order_release);
        telemetry_.inputRms.store(0.0f, std::memory_order_relaxed);
        telemetry_.outputRms.store(0.0f, std::memory_order_relaxed);
        telemetry_.outputPeak.store(0.0f, std::memory_order_relaxed);
        telemetry_.gainReductionDb.store(0.0f, std::memory_order_relaxed);
        telemetry_.agcBoostDb.store(0.0f, std::memory_order_relaxed);
        telemetry_.activeNotches.store(0, std::memory_order_relaxed);
        telemetry_.howlingDetected.store(false, std::memory_order_relaxed);
        telemetry_.gateOpen.store(false, std::memory_order_relaxed);
        for (int b = 0; b < kSpectrumBands; ++b) {
            telemetry_.spectrum[b].store(0.0f, std::memory_order_relaxed);
        }
    }

    AtomicLiveMicParams& params() noexcept { return params_; }
    const AtomicLiveMicTelemetry& telemetry() const noexcept { return telemetry_; }
    AtomicLiveMicTelemetry& mutableTelemetry() noexcept { return telemetry_; }

    void processBlock(const float* inMono, float* outMono, int numFrames) noexcept {
        if (!outMono || numFrames <= 0) return;

        const uint32_t rev = params_.filterRevision.load(std::memory_order_acquire);
        if (rev != appliedRevision_) {
            appliedRevision_ = rev;
            rumbleHpfFilter_.setHighPass(sampleRate_, params_.rumbleHpfHz.load(std::memory_order_relaxed), 0.707);
            bassShelf_.setLowShelf(sampleRate_, params_.bassFreqHz.load(std::memory_order_relaxed), params_.bassBoostDb.load(std::memory_order_relaxed), 0.85);
            vocalPeak_.setPeaking(sampleRate_, params_.vocalPresenceFreqHz.load(std::memory_order_relaxed), params_.vocalPresenceDb.load(std::memory_order_relaxed), 1.35);
        }

        const bool muted = params_.muted.load(std::memory_order_relaxed);
        const bool gateOn = params_.noiseGateEnabled.load(std::memory_order_relaxed);
        const float gateThreshDb = params_.noiseGateThresholdDb.load(std::memory_order_relaxed);
        const bool strictVad = params_.strictVoiceVadEnabled.load(std::memory_order_relaxed);
        const bool dePlosiveOn = params_.dePlosiveEnabled.load(std::memory_order_relaxed);
        const float dePlosiveStr = params_.dePlosiveStrength.load(std::memory_order_relaxed);
        const float preampDb = params_.preampGainDb.load(std::memory_order_relaxed);
        const bool agcOn = params_.agcEnabled.load(std::memory_order_relaxed);
        const float agcTargetDb = params_.agcTargetDb.load(std::memory_order_relaxed);
        const float agcMaxBoostDb = params_.agcMaxBoostDb.load(std::memory_order_relaxed);
        const float compThreshDb = params_.compThresholdDb.load(std::memory_order_relaxed);
        const float compRatio = params_.compRatio.load(std::memory_order_relaxed);
        const float limCeilDb = params_.limiterCeilingDb.load(std::memory_order_relaxed);
        const bool freqShiftOn = params_.freqShiftEnabled.load(std::memory_order_relaxed);
        const float freqShiftHz = params_.freqShiftHz.load(std::memory_order_relaxed);
        const bool phaseInvert = params_.phaseInvertEnabled.load(std::memory_order_relaxed);
        const bool autoNotchOn = params_.autoNotchEnabled.load(std::memory_order_relaxed);
        const bool panicDuckOn = params_.panicDuckingEnabled.load(std::memory_order_relaxed);
        const bool safetyAtten = params_.safetyAttenuationActive.load(std::memory_order_relaxed);
        // Phone-to-Phone Feedback Guard strictly caps output to ~ -24.4 dB (0.06 linear).
        const float targetSafetyGain = safetyAtten ? 0.06f : 1.0f;
        const float targetMute = muted ? 0.0f : 1.0f;

        if (muted && muteSmooth_ <= 0.0005f) {
            std::memset(outMono, 0, static_cast<size_t>(numFrames) * sizeof(float));
            muteSmooth_ = 0.0f;
            publishSpeaking(false);
            telemetry_.inputRms.store(0.0f, std::memory_order_relaxed);
            telemetry_.outputRms.store(0.0f, std::memory_order_relaxed);
            telemetry_.outputPeak.store(0.0f, std::memory_order_relaxed);
            telemetry_.gateOpen.store(false, std::memory_order_relaxed);
            for (int b = 0; b < kSpectrumBands; ++b) {
                telemetry_.spectrum[b].store(0.0f, std::memory_order_relaxed);
            }
            return;
        }

        double inSqSum = 0.0;
        double outSqSum = 0.0;
        float outPeak = 0.0f;
        bool fftUpdated = false;
        bool anyGateOpen = false;
        const float ceilLin = dbToLinear(std::clamp(limCeilDb, -12.0f, -0.1f));

        for (int i = 0; i < numFrames; ++i) {
            // Smooth 20ms per-sample gain ramps on start/stop/mute/route-change (zero pops/screeches).
            if (muteSmooth_ < targetMute) {
                muteSmooth_ = std::min(targetMute, muteSmooth_ + muteRampStep_);
            } else if (muteSmooth_ > targetMute) {
                muteSmooth_ = std::max(targetMute, muteSmooth_ - muteRampStep_);
            }
            safetySmooth_ = safetyRampCoeff_ * safetySmooth_ + (1.0f - safetyRampCoeff_) * targetSafetyGain;

            const float rawIn = (inMono != nullptr) ? sanitizeSample(inMono[i]) : 0.0f;
            inSqSum += static_cast<double>(rawIn) * static_cast<double>(rawIn);

            // Stage 1: Sub-85Hz high-pass rumble cut
            const float hpfSig = rumbleHpfFilter_.process(rawIn);
            // Stage 2: Fast transient / cable-rub / handling spike limiter
            const float spikeClean = spikeLimiter_.process(hpfSig);
            // Stage 3: Split-band De-Plosive & Wind Pop Filter
            const float cleanSig = dePlosive_.process(spikeClean, dePlosiveOn, dePlosiveStr);

            // Stage 4: Strict Formant-Based Human Voice Activity Detector (VAD)
            vad_.pushInputSample(cleanSig, gateOn, gateThreshDb, strictVad);
            const float vadGain = vad_.nextGateGain(gateOn);

            if (vadGain <= 0.0f || muteSmooth_ <= 0.0005f) {
                outMono[i] = 0.0f;
                continue;
            }
            anyGateOpen = true;

            // Stage 5: Dry Pre-Amp + Optional AGC + Soft-Knee Compressor + Limiter
            float s = dynamics_.process(cleanSig * vadGain, preampDb, agcOn, agcTargetDb, agcMaxBoostDb, compThreshDb, compRatio, limCeilDb);
            // Stage 6: Bass Boost Shelf + Vocal Presence Boost
            s = bassShelf_.process(s);
            s = vocalPeak_.process(s);
            // Stage 7: Feedback Suppressor (Hilbert Freq Shift + Auto-Notch + Phase Invert + Panic Duck)
            s = feedbackSuppressor_.process(s, freqShiftOn, freqShiftHz, phaseInvert, autoNotchOn, panicDuckOn);
            // Stage 8: Smoothed safety attenuation & mute ramp (exact 0.0 floor when muted)
            s = sanitizeSample(s * safetySmooth_ * muteSmooth_ * vadGain);

            if (std::abs(s) > ceilLin) {
                s = std::tanh(s / ceilLin) * ceilLin;
            }

            outMono[i] = s;
            outSqSum += static_cast<double>(s) * static_cast<double>(s);
            outPeak = std::max(outPeak, std::abs(s));

            if (outputSpectrum_.pushSample(s)) {
                fftUpdated = true;
                if (autoNotchOn || panicDuckOn) {
                    const float binHz = static_cast<float>(sampleRate_ / static_cast<double>(kFftSize));
                    feedbackSuppressor_.inspectSpectrumForHowling(
                        outputSpectrum_.rawMagnitudes().data(),
                        kFftSize / 2,
                        binHz
                    );
                }
            }
        }

        const bool speakingNow = !muted && vad_.isHumanSpeaking();
        publishSpeaking(speakingNow);

        const float invN = 1.0f / static_cast<float>(numFrames);
        const float inRms = static_cast<float>(std::sqrt(inSqSum * invN));
        const float outRms = (anyGateOpen && !muted) ? static_cast<float>(std::sqrt(outSqSum * invN)) : 0.0f;
        const float finalPeak = (anyGateOpen && !muted) ? outPeak : 0.0f;

        telemetry_.inputRms.store(inRms, std::memory_order_relaxed);
        telemetry_.outputRms.store(outRms, std::memory_order_relaxed);
        telemetry_.outputPeak.store(finalPeak, std::memory_order_relaxed);
        telemetry_.gainReductionDb.store((anyGateOpen && !muted) ? dynamics_.lastGainReductionDb() : 0.0f, std::memory_order_relaxed);
        telemetry_.agcBoostDb.store((anyGateOpen && !muted) ? dynamics_.currentAgcBoostDb() : 0.0f, std::memory_order_relaxed);
        telemetry_.feedbackFreqHz.store(feedbackSuppressor_.lastDetectedFreqHz(), std::memory_order_relaxed);
        telemetry_.activeNotches.store(feedbackSuppressor_.activeNotchCount(), std::memory_order_relaxed);
        telemetry_.howlingDetected.store(feedbackSuppressor_.isHowlingActive(), std::memory_order_relaxed);
        telemetry_.gateOpen.store(anyGateOpen && !muted, std::memory_order_relaxed);

        if (!anyGateOpen || muted) {
            outputSpectrum_.reset();
            for (int b = 0; b < kSpectrumBands; ++b) {
                telemetry_.spectrum[b].store(0.0f, std::memory_order_relaxed);
            }
        } else if (fftUpdated) {
            const auto& bands = outputSpectrum_.bands16();
            for (int b = 0; b < kSpectrumBands; ++b) {
                telemetry_.spectrum[b].store(bands[b], std::memory_order_relaxed);
            }
        }
    }

private:
    inline void publishSpeaking(bool speaking) noexcept {
        if (speaking != lastPublishedSpeaking_) {
            lastPublishedSpeaking_ = speaking;
            telemetry_.isHumanSpeaking.store(speaking, std::memory_order_release);
            telemetry_.speakingEdgeSeq.fetch_add(1, std::memory_order_release);
        }
    }

    double sampleRate_{48000.0};
    uint32_t appliedRevision_{0};
    float muteRampStep_{0.00104f};
    float safetyRampCoeff_{0.999f};
    float muteSmooth_{0.0f};
    float safetySmooth_{1.0f};
    bool lastPublishedSpeaking_{false};
    BiquadFilter rumbleHpfFilter_{};
    BiquadFilter bassShelf_{};
    BiquadFilter vocalPeak_{};
    TransientSpikeLimiter spikeLimiter_{};
    DePlosiveFilter dePlosive_{};
    HumanVoiceActivityDetector vad_{};
    FeedbackSuppressor feedbackSuppressor_{};
    VocalDynamicsProcessor dynamics_{};
    SpectrumAnalyzer outputSpectrum_{};
    AtomicLiveMicParams params_{};
    AtomicLiveMicTelemetry telemetry_{};
};

} // namespace equiliser::livemic
