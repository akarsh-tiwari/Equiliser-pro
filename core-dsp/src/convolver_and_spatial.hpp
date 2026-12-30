#ifndef EQUILISER_CORE_CONVOLVER_AND_SPATIAL_HPP
#define EQUILISER_CORE_CONVOLVER_AND_SPATIAL_HPP

#include "equiliser_core.h"
#include "simd_math.hpp"

#include <algorithm>
#include <array>
#include <atomic>
#include <cmath>
#include <cstdint>
#include <cstring>
#include <limits>
#include <memory>
#include <new>
#include <vector>

namespace equiliser::core {

/*
 * (d) Uniform Partitioned FFT Real-Time FIR Convolver (.wav Impulse Response Engine)
 * Block size = 256, FFT size = 512, up to 64 partitions (16,384 IR samples = 341 ms @ 48 kHz).
 * Lock-free triple-buffered IR bank swap; strictly zero heap allocations during processBlock().
 */
class PartitionedFirConvolver {
public:
    static constexpr uint32_t kBlockSize = 256u;
    static constexpr uint32_t kFftSize = 512u;
    static constexpr uint32_t kMaxPartitions = 64u;
    static constexpr uint32_t kMaxIrFrames = kBlockSize * kMaxPartitions;

    struct IrBank {
        bool hasIr = false;
        uint32_t numPartitions = 0u;
        std::array<std::array<double, kFftSize>, kMaxPartitions> partReL{};
        std::array<std::array<double, kFftSize>, kMaxPartitions> partImL{};
        std::array<std::array<double, kFftSize>, kMaxPartitions> partReR{};
        std::array<std::array<double, kFftSize>, kMaxPartitions> partImR{};
    };

    PartitionedFirConvolver() noexcept {
        banks_[0] = new (std::nothrow) IrBank();
        banks_[1] = new (std::nothrow) IrBank();
        banks_[2] = new (std::nothrow) IrBank();
    }

    ~PartitionedFirConvolver() noexcept {
        delete banks_[0];
        delete banks_[1];
        delete banks_[2];
    }

    PartitionedFirConvolver(const PartitionedFirConvolver&) = delete;
    PartitionedFirConvolver& operator=(const PartitionedFirConvolver&) = delete;

    void prepare(double sampleRate) noexcept {
        (void)sampleRate;
        fft_.prepare(kFftSize);
        loadFft_.prepare(kFftSize);
        reset();
    }

    void reset() noexcept {
        inAccumL_.fill(0.0);
        inAccumR_.fill(0.0);
        outReadyL_.fill(0.0);
        outReadyR_.fill(0.0);
        overlapL_.fill(0.0);
        overlapR_.fill(0.0);
        for (uint32_t p = 0; p < kMaxPartitions; ++p) {
            fdlReL_[p].fill(0.0);
            fdlImL_[p].fill(0.0);
            fdlReR_[p].fill(0.0);
            fdlImR_[p].fill(0.0);
        }
        inPos_ = 0u;
        fdlHead_ = 0u;
    }

    void updateParams(const EqCoreParams& params) noexcept {
        enabled_ = (params.convolver_enabled != 0);
        wet_ = clampDouble(params.convolver_wet, 0.0, 1.0);
        gainLin_ = dbToLinear(clampDouble(params.convolver_gain_db, -24.0, 24.0));
    }

    int32_t loadIrPcm(const float* leftIr, const float* rightIr, uint32_t irFrames) noexcept {
        if (!leftIr || irFrames == 0u || !banks_[0] || !banks_[1] || !banks_[2]) {
            return EQ_CORE_ERR_INVALID_ARG;
        }
        const uint32_t clampedFrames = std::min(irFrames, kMaxIrFrames);
        const uint32_t numParts = std::min(kMaxPartitions, (clampedFrames + kBlockSize - 1u) / kBlockSize);

        IrBank* dst = banks_[writeIdx_];
        dst->hasIr = true;
        dst->numPartitions = numParts;

        for (uint32_t p = 0; p < numParts; ++p) {
            dst->partReL[p].fill(0.0);
            dst->partImL[p].fill(0.0);
            dst->partReR[p].fill(0.0);
            dst->partImR[p].fill(0.0);

            const uint32_t base = p * kBlockSize;
            const uint32_t count = std::min(kBlockSize, clampedFrames - base);
            for (uint32_t i = 0; i < count; ++i) {
                dst->partReL[p][i] = sanitizeSample(static_cast<double>(leftIr[base + i]));
                dst->partReR[p][i] = sanitizeSample(static_cast<double>(rightIr ? rightIr[base + i] : leftIr[base + i]));
            }
            loadFft_.forward(dst->partReL[p].data(), dst->partImL[p].data());
            loadFft_.forward(dst->partReR[p].data(), dst->partImR[p].data());
        }

        const uint32_t prev = packedSlot_.exchange((writeIdx_ & 0x3u) | kDirtyBit, std::memory_order_acq_rel);
        writeIdx_ = prev & 0x3u;
        return EQ_CORE_OK;
    }

    int32_t loadIrWav(const uint8_t* wavBytes, size_t wavSize, double targetSampleRate = 0.0) noexcept {
        if (!wavBytes || wavSize < 44u) {
            return EQ_CORE_ERR_INVALID_ARG;
        }
        if (std::memcmp(wavBytes, "RIFF", 4) != 0 || std::memcmp(wavBytes + 8, "WAVE", 4) != 0) {
            return EQ_CORE_ERR_UNSUPPORTED_FORMAT;
        }

        uint16_t audioFormat = 0u;
        uint16_t numChannels = 0u;
        uint32_t wavSampleRate = 0u;
        uint16_t blockAlign = 0u;
        uint16_t bitsPerSample = 0u;
        const uint8_t* dataPtr = nullptr;
        size_t dataBytes = 0u;
        bool hasFmt = false;

        size_t pos = 12u;
        while (pos <= wavSize && (wavSize - pos) >= 8u) {
            const uint8_t* hdr = wavBytes + pos;
            const uint32_t chunkSize32 = readU32LE(hdr + 4);
            const size_t chunkSize = static_cast<size_t>(chunkSize32);
            pos += 8u;
            if (chunkSize > wavSize - pos) {
                break;
            }
            if (std::memcmp(hdr, "fmt ", 4) == 0 && chunkSize >= 16u) {
                audioFormat = readU16LE(wavBytes + pos + 0);
                numChannels = readU16LE(wavBytes + pos + 2);
                wavSampleRate = readU32LE(wavBytes + pos + 4);
                blockAlign = readU16LE(wavBytes + pos + 12);
                bitsPerSample = readU16LE(wavBytes + pos + 14);
                hasFmt = true;
            } else if (std::memcmp(hdr, "data", 4) == 0) {
                dataPtr = wavBytes + pos;
                dataBytes = chunkSize;
            }
            pos += chunkSize;
            if ((chunkSize32 & 1u) != 0u) {
                if (pos >= wavSize) {
                    break;
                }
                ++pos;
            }
        }

        if (!hasFmt || !dataPtr || dataBytes == 0u || numChannels == 0u || numChannels > 8u) {
            return EQ_CORE_ERR_UNSUPPORTED_FORMAT;
        }
        if (wavSampleRate < 8000u || wavSampleRate > 384000u) {
            return EQ_CORE_ERR_UNSUPPORTED_FORMAT;
        }
        const bool isPcm = (audioFormat == 1u) && (bitsPerSample == 16u || bitsPerSample == 24u || bitsPerSample == 32u);
        const bool isFloat = (audioFormat == 3u) && (bitsPerSample == 32u);
        if (!isPcm && !isFloat) {
            return EQ_CORE_ERR_UNSUPPORTED_FORMAT;
        }

        const size_t bytesPerSample = static_cast<size_t>(bitsPerSample / 8u);
        const size_t frameStride = bytesPerSample * static_cast<size_t>(numChannels);
        if (frameStride == 0u || (blockAlign != 0u && static_cast<size_t>(blockAlign) < frameStride)) {
            return EQ_CORE_ERR_UNSUPPORTED_FORMAT;
        }

        const size_t rawFrames = dataBytes / frameStride;
        if (rawFrames == 0u) {
            return EQ_CORE_ERR_PARSE_FAILED;
        }

        const double dstRate = (std::isfinite(targetSampleRate) && targetSampleRate >= 8000.0 && targetSampleRate <= 384000.0)
            ? targetSampleRate
            : static_cast<double>(wavSampleRate);
        const double srcRate = static_cast<double>(wavSampleRate);
        const bool needsResample = (std::fabs(srcRate - dstRate) >= 1.0);
        const double ratio = srcRate / dstRate;

        // Bound decoded source frames to avoid excessive temporary allocation on long/crafted WAVs
        constexpr size_t kMaxSourceCap = static_cast<size_t>(kMaxIrFrames) * 8u;
        const size_t neededSrcFrames = needsResample
            ? std::min<size_t>(kMaxSourceCap, static_cast<size_t>(std::ceil(static_cast<double>(kMaxIrFrames) * ratio)) + 32u)
            : static_cast<size_t>(kMaxIrFrames);
        const size_t srcFrames = std::min(rawFrames, neededSrcFrames);
        if (srcFrames == 0u) {
            return EQ_CORE_ERR_PARSE_FAILED;
        }

        std::unique_ptr<float[]> srcLeft(new (std::nothrow) float[srcFrames]);
        std::unique_ptr<float[]> srcRight(new (std::nothrow) float[srcFrames]);
        if (!srcLeft || !srcRight) {
            return EQ_CORE_ERR_OUT_OF_MEMORY;
        }

        for (size_t f = 0; f < srcFrames; ++f) {
            const uint8_t* framePtr = dataPtr + f * frameStride;
            srcLeft[f] = decodeSample(framePtr, audioFormat, bitsPerSample);
            if (numChannels >= 2u) {
                srcRight[f] = decodeSample(framePtr + bytesPerSample, audioFormat, bitsPerSample);
            } else {
                srcRight[f] = srcLeft[f];
            }
        }

        if (!needsResample) {
            return loadIrPcm(srcLeft.get(), srcRight.get(), static_cast<uint32_t>(srcFrames));
        }

        // Blackman-windowed sinc resampler from wavSampleRate to engine targetSampleRate.
        // Scales by min(ratio, 1.0) so passband / Dirac convolution gain stays exact (0 dB).
        const double estOutFrames = std::floor(static_cast<double>(srcFrames) / ratio);
        const uint32_t outFrames = static_cast<uint32_t>(std::clamp(
            static_cast<size_t>(estOutFrames > 0.0 ? estOutFrames : 1.0),
            static_cast<size_t>(1u),
            static_cast<size_t>(kMaxIrFrames)
        ));

        std::unique_ptr<float[]> resL(new (std::nothrow) float[outFrames]);
        std::unique_ptr<float[]> resR(new (std::nothrow) float[outFrames]);
        if (!resL || !resR) {
            return EQ_CORE_ERR_OUT_OF_MEMORY;
        }

        const double fc = std::min(1.0, 1.0 / ratio);
        const double gainScale = ratio * fc; // == min(ratio, 1.0), preserves unity DC/passband gain
        const double halfWidth = 8.0 / fc;
        const int64_t srcCount = static_cast<int64_t>(srcFrames);

        for (uint32_t m = 0; m < outFrames; ++m) {
            const double center = static_cast<double>(m) * ratio;
            const int64_t kStart = std::max<int64_t>(0, static_cast<int64_t>(std::floor(center - halfWidth)));
            const int64_t kEnd = std::min<int64_t>(srcCount - 1, static_cast<int64_t>(std::ceil(center + halfWidth)));

            double accL = 0.0;
            double accR = 0.0;
            for (int64_t k = kStart; k <= kEnd; ++k) {
                const double d = static_cast<double>(k) - center;
                if (std::fabs(d) > halfWidth) {
                    continue;
                }
                const double x = fc * d;
                const double sinc = (std::fabs(x) < 1.0e-9) ? 1.0 : (std::sin(kPi * x) / (kPi * x));
                const double u = (d / halfWidth) * kPi; // [-pi, +pi]
                const double win = 0.42 + 0.5 * std::cos(u) + 0.08 * std::cos(2.0 * u);
                const double coeff = sinc * win;
                accL += static_cast<double>(srcLeft[static_cast<size_t>(k)]) * coeff;
                accR += static_cast<double>(srcRight[static_cast<size_t>(k)]) * coeff;
            }
            resL[m] = static_cast<float>(sanitizeSample(accL * gainScale));
            resR[m] = static_cast<float>(sanitizeSample(accR * gainScale));
        }

        return loadIrPcm(resL.get(), resR.get(), outFrames);
    }

    void clearIr() noexcept {
        if (!banks_[0] || !banks_[1] || !banks_[2]) {
            return;
        }
        IrBank* dst = banks_[writeIdx_];
        dst->hasIr = false;
        dst->numPartitions = 0u;
        const uint32_t prev = packedSlot_.exchange((writeIdx_ & 0x3u) | kDirtyBit, std::memory_order_acq_rel);
        writeIdx_ = prev & 0x3u;
    }

    int32_t latencySamples() const noexcept {
        const IrBank* bank = banks_[readIdx_];
        return (enabled_ && wet_ > 1.0e-4 && bank && bank->hasIr) ? static_cast<int32_t>(kBlockSize) : 0;
    }

    void processBlock(double* left, double* right, uint32_t frames) noexcept {
        consumeLatestBank();
        const IrBank* bank = banks_[readIdx_];
        if (!enabled_ || wet_ <= 1.0e-4 || !bank || !bank->hasIr || bank->numPartitions == 0u || frames == 0u) {
            return;
        }

        const double dryMix = 1.0 - wet_;
        const double wetMix = wet_ * gainLin_;

        for (uint32_t i = 0; i < frames; ++i) {
            // Delay dry path by exactly kBlockSize samples to stay phase-aligned with partitioned FFT wet output
            const double delayedDryL = inAccumL_[inPos_];
            const double delayedDryR = inAccumR_[inPos_];
            const double convL = outReadyL_[inPos_];
            const double convR = outReadyR_[inPos_];

            inAccumL_[inPos_] = left[i];
            inAccumR_[inPos_] = right[i];
            ++inPos_;

            left[i] = sanitizeSample(delayedDryL * dryMix + convL * wetMix);
            right[i] = sanitizeSample(delayedDryR * dryMix + convR * wetMix);

            if (inPos_ == kBlockSize) {
                processPartition(*bank);
                inPos_ = 0u;
            }
        }
    }

private:
    static constexpr uint32_t kDirtyBit = 0x80000000u;

    static uint16_t readU16LE(const uint8_t* p) noexcept {
        return static_cast<uint16_t>(p[0]) | (static_cast<uint16_t>(p[1]) << 8u);
    }

    static uint32_t readU32LE(const uint8_t* p) noexcept {
        return static_cast<uint32_t>(p[0]) |
               (static_cast<uint32_t>(p[1]) << 8u) |
               (static_cast<uint32_t>(p[2]) << 16u) |
               (static_cast<uint32_t>(p[3]) << 24u);
    }

    static float decodeSample(const uint8_t* p, uint16_t format, uint16_t bits) noexcept {
        if (format == 3u && bits == 32u) {
            float val = 0.0f;
            std::memcpy(&val, p, sizeof(float));
            return std::isfinite(val) ? val : 0.0f;
        }
        if (bits == 16u) {
            const int16_t s = static_cast<int16_t>(readU16LE(p));
            return static_cast<float>(s) / 32768.0f;
        }
        if (bits == 24u) {
            int32_t v = static_cast<int32_t>(p[0]) |
                        (static_cast<int32_t>(p[1]) << 8) |
                        (static_cast<int32_t>(p[2]) << 16);
            if ((v & 0x800000) != 0) {
                v |= ~0xFFFFFF;
            }
            return static_cast<float>(v) / 8388608.0f;
        }
        if (bits == 32u) {
            const int32_t v = static_cast<int32_t>(readU32LE(p));
            return static_cast<float>(static_cast<double>(v) / 2147483648.0);
        }
        return 0.0f;
    }

    void consumeLatestBank() noexcept {
        const uint32_t cur = packedSlot_.load(std::memory_order_acquire);
        if ((cur & kDirtyBit) != 0u) {
            const uint32_t prev = packedSlot_.exchange(readIdx_ & 0x3u, std::memory_order_acq_rel);
            readIdx_ = prev & 0x3u;
            reset();
        }
    }

    void processPartition(const IrBank& bank) noexcept {
        fdlHead_ = (fdlHead_ + kMaxPartitions - 1u) % kMaxPartitions;
        auto& curReL = fdlReL_[fdlHead_];
        auto& curImL = fdlImL_[fdlHead_];
        auto& curReR = fdlReR_[fdlHead_];
        auto& curImR = fdlImR_[fdlHead_];

        curReL.fill(0.0);
        curImL.fill(0.0);
        curReR.fill(0.0);
        curImR.fill(0.0);
        for (uint32_t i = 0; i < kBlockSize; ++i) {
            curReL[i] = inAccumL_[i];
            curReR[i] = inAccumR_[i];
        }
        fft_.forward(curReL.data(), curImL.data());
        fft_.forward(curReR.data(), curImR.data());

        accReL_.fill(0.0);
        accImL_.fill(0.0);
        accReR_.fill(0.0);
        accImR_.fill(0.0);

        const uint32_t nParts = bank.numPartitions;
        for (uint32_t p = 0; p < nParts; ++p) {
            const uint32_t fdlIdx = (fdlHead_ + p) % kMaxPartitions;
            const auto& xReL = fdlReL_[fdlIdx];
            const auto& xImL = fdlImL_[fdlIdx];
            const auto& hReL = bank.partReL[p];
            const auto& hImL = bank.partImL[p];

            const auto& xReR = fdlReR_[fdlIdx];
            const auto& xImR = fdlImR_[fdlIdx];
            const auto& hReR = bank.partReR[p];
            const auto& hImR = bank.partImR[p];

            for (uint32_t k = 0; k < kFftSize; ++k) {
                accReL_[k] += xReL[k] * hReL[k] - xImL[k] * hImL[k];
                accImL_[k] += xReL[k] * hImL[k] + xImL[k] * hReL[k];
                accReR_[k] += xReR[k] * hReR[k] - xImR[k] * hImR[k];
                accImR_[k] += xReR[k] * hImR[k] + xImR[k] * hReR[k];
            }
        }

        fft_.inverse(accReL_.data(), accImL_.data());
        fft_.inverse(accReR_.data(), accImR_.data());

        for (uint32_t i = 0; i < kBlockSize; ++i) {
            outReadyL_[i] = sanitizeSample(accReL_[i] + overlapL_[i]);
            overlapL_[i] = sanitizeSample(accReL_[i + kBlockSize]);
            outReadyR_[i] = sanitizeSample(accReR_[i] + overlapR_[i]);
            overlapR_[i] = sanitizeSample(accReR_[i + kBlockSize]);
        }
    }

    bool enabled_ = false;
    double wet_ = 0.0;
    double gainLin_ = 1.0;

    Radix2FftD fft_{};
    Radix2FftD loadFft_{};

    IrBank* banks_[3] = {nullptr, nullptr, nullptr};
    uint32_t writeIdx_ = 0u;
    uint32_t readIdx_ = 2u;
    std::atomic<uint32_t> packedSlot_{1u};

    std::array<double, kBlockSize> inAccumL_{};
    std::array<double, kBlockSize> inAccumR_{};
    std::array<double, kBlockSize> outReadyL_{};
    std::array<double, kBlockSize> outReadyR_{};
    std::array<double, kBlockSize> overlapL_{};
    std::array<double, kBlockSize> overlapR_{};

    std::array<std::array<double, kFftSize>, kMaxPartitions> fdlReL_{};
    std::array<std::array<double, kFftSize>, kMaxPartitions> fdlImL_{};
    std::array<std::array<double, kFftSize>, kMaxPartitions> fdlReR_{};
    std::array<std::array<double, kFftSize>, kMaxPartitions> fdlImR_{};
    std::array<double, kFftSize> accReL_{};
    std::array<double, kFftSize> accImL_{};
    std::array<double, kFftSize> accReR_{};
    std::array<double, kFftSize> accImR_{};

    uint32_t inPos_ = 0u;
    uint32_t fdlHead_ = 0u;
};

/*
 * (k) BS2B Crossfeed & SOFA Binaural HRTF Convolution Engine
 * - BS2B: Bauer Stereophonic-to-Binaural headphone crossfeed (lowpass crossfeed + high-shelf direct compensation)
 * - SOFA/HRTF: 128-tap time-domain stereo FIR HRIR convolver with custom HRIR loading AND
 *   analytical KEMAR-calibrated Woodworth ITD + spherical-head ILD + pinna elevation synthesis.
 * Zero heap allocations during processBlock().
 */
class Bs2bAndSofaHrtfProcessor {
public:
    static constexpr uint32_t kHrirLen = 128u;
    static constexpr uint32_t kHrirMask = kHrirLen - 1u;

    struct HrirSet {
        bool isCustom = false;
        std::array<double, kHrirLen> irL{};
        std::array<double, kHrirLen> irR{};
    };

    void prepare(double sampleRate) noexcept {
        sampleRate_ = clampDouble(sampleRate, 8000.0, 384000.0);
        if (!hrirInitialized_) {
            HrirSet identity{};
            identity.irL[0] = 1.0;
            identity.irR[0] = 1.0;
            customHrirBuffer_.initAll(identity);
            activeCustomHrir_ = identity;
            hrirInitialized_ = true;
        }
        // Force parametric HRIR re-synthesis at the new sample rate on next updateParams()
        lastAzimuth_ = 999.0;
        lastElevation_ = 999.0;
        synthesizeParametricHrir(0.0, 0.0);
        reset();
    }

    void reset() noexcept {
        bs2bLoL_ = 0.0;
        bs2bLoR_ = 0.0;
        bs2bHiL_ = 0.0;
        bs2bHiR_ = 0.0;
        bs2bPrevInL_ = 0.0;
        bs2bPrevInR_ = 0.0;
        hrtfHistL_.fill(0.0);
        hrtfHistR_.fill(0.0);
        hrtfPos_ = 0u;
    }

    void updateParams(const EqCoreParams& params) noexcept {
        bs2bEnabled_ = (params.bs2b_enabled != 0);
        const double fc = clampDouble(params.bs2b_cutoff_hz, 300.0, 2000.0);
        const double feedDb = clampDouble(params.bs2b_feed_db, 1.0, 15.0);

        // BS2B crossfeed coefficient derivation (Bauer / Mikhaylov):
        // At DC: H_hi(0) / H_lo(0) = 10^(feedDb/20) and H_hi(0) + H_lo(0) = 1.
        // With matched pole x = exp(-2*pi*fc/sr), H_hi(z) = 1 - H_lo(z) holds identically
        // across all frequencies (exact 0 dB flat mono sum, fc = -3 dB crossfeed low-pass,
        // Nyquist direct gain = 0 dB).
        const double feedRatio = dbToLinear(feedDb);
        const double gLo = 1.0 / (1.0 + feedRatio);
        const double x = std::exp(-kTwoPi * fc / sampleRate_);
        bs2bB1Lo_ = x;
        bs2bA0Lo_ = gLo * (1.0 - x);

        bs2bB1Hi_ = x;
        bs2bA0Hi_ = 1.0 - gLo * (1.0 - x);
        bs2bA1Hi_ = -x;

        hrtfEnabled_ = (params.hrtf_enabled != 0);
        hrtfWet_ = clampDouble(params.hrtf_wet, 0.0, 1.0);
        const double az = clampDouble(params.hrtf_azimuth_deg, -180.0, 180.0);
        const double el = clampDouble(params.hrtf_elevation_deg, -45.0, 90.0);
        if (std::fabs(az - lastAzimuth_) > 0.25 || std::fabs(el - lastElevation_) > 0.25) {
            lastAzimuth_ = az;
            lastElevation_ = el;
            synthesizeParametricHrir(az, el);
        }
    }

    int32_t loadCustomHrir(const float* leftHrir, const float* rightHrir, uint32_t hrirFrames) noexcept {
        if (!leftHrir || hrirFrames == 0u) {
            return EQ_CORE_ERR_INVALID_ARG;
        }
        HrirSet next{};
        next.isCustom = true;
        const uint32_t n = std::min(hrirFrames, kHrirLen);
        for (uint32_t i = 0; i < n; ++i) {
            next.irL[i] = sanitizeSample(static_cast<double>(leftHrir[i]));
            next.irR[i] = sanitizeSample(static_cast<double>(rightHrir ? rightHrir[i] : leftHrir[i]));
        }
        customHrirBuffer_.publish(next);
        return EQ_CORE_OK;
    }

    void processBlock(double* left, double* right, uint32_t frames) noexcept {
        if (frames == 0u) {
            return;
        }

        customHrirBuffer_.consumeLatest(activeCustomHrir_);

        if (bs2bEnabled_) {
            for (uint32_t i = 0; i < frames; ++i) {
                const double inL = left[i];
                const double inR = right[i];

                // Direct path with complementary high-frequency shelf
                const double hiL = bs2bA0Hi_ * inL + bs2bA1Hi_ * bs2bPrevInL_ + bs2bB1Hi_ * bs2bHiL_;
                const double hiR = bs2bA0Hi_ * inR + bs2bA1Hi_ * bs2bPrevInR_ + bs2bB1Hi_ * bs2bHiR_;
                bs2bPrevInL_ = inL;
                bs2bPrevInR_ = inR;
                bs2bHiL_ = sanitizeSample(hiL);
                bs2bHiR_ = sanitizeSample(hiR);

                // Low-passed contralateral crossfeed
                bs2bLoL_ = sanitizeSample(bs2bA0Lo_ * inR + bs2bB1Lo_ * bs2bLoL_);
                bs2bLoR_ = sanitizeSample(bs2bA0Lo_ * inL + bs2bB1Lo_ * bs2bLoR_);

                left[i] = sanitizeSample(hiL + bs2bLoL_);
                right[i] = sanitizeSample(hiR + bs2bLoR_);
            }
        }

        if (hrtfEnabled_ && hrtfWet_ > 1.0e-4) {
            const auto& irL = activeCustomHrir_.isCustom ? activeCustomHrir_.irL : parametricHrir_.irL;
            const auto& irR = activeCustomHrir_.isCustom ? activeCustomHrir_.irR : parametricHrir_.irR;
            const double dryMix = 1.0 - hrtfWet_;
            const double wetMix = hrtfWet_;

            for (uint32_t i = 0; i < frames; ++i) {
                const double inL = left[i];
                const double inR = right[i];
                hrtfHistL_[hrtfPos_] = inL;
                hrtfHistR_[hrtfPos_] = inR;

                double sumL = 0.0;
                double sumR = 0.0;
                for (uint32_t k = 0; k < kHrirLen; ++k) {
                    const uint32_t idx = (hrtfPos_ - k) & kHrirMask;
                    sumL += hrtfHistL_[idx] * irL[k];
                    sumR += hrtfHistR_[idx] * irR[k];
                }

                hrtfPos_ = (hrtfPos_ + 1u) & kHrirMask;
                left[i] = sanitizeSample(inL * dryMix + sumL * wetMix);
                right[i] = sanitizeSample(inR * dryMix + sumR * wetMix);
            }
        }
    }

private:
    void synthesizeParametricHrir(double azimuthDeg, double elevationDeg) noexcept {
        // Woodworth spherical-head ITD + ILD + pinna coloration synthesized into 128-tap FIR
        const double azRad = azimuthDeg * (kPi / 180.0);
        const double elRad = elevationDeg * (kPi / 180.0);
        const double sinAz = std::sin(azRad); // +1 = right, -1 = left
        const double absAz = std::fabs(azRad);
        const double headRadiusM = 0.0875;
        const double speedOfSound = 343.0;
        const double itdSec = (headRadiusM / speedOfSound) * (std::sin(std::min(absAz, kPi * 0.5)) + std::min(absAz, kPi * 0.5)) * std::cos(elRad);
        const double itdSamples = clampDouble(itdSec * sampleRate_, 0.0, static_cast<double>(kHrirLen - 32u));

        const double delayL = (sinAz > 0.0) ? (16.0 + itdSamples) : 16.0;
        const double delayR = (sinAz < 0.0) ? (16.0 + itdSamples) : 16.0;

        // Interaural Level Difference (ILD) up to ~9 dB shadowing on contralateral ear
        const double ildDbL = (sinAz > 0.0) ? (-7.5 * sinAz * std::cos(elRad)) : (1.5 * (-sinAz));
        const double ildDbR = (sinAz < 0.0) ? (-7.5 * (-sinAz) * std::cos(elRad)) : (1.5 * sinAz);
        const double gainL = dbToLinear(ildDbL);
        const double gainR = dbToLinear(ildDbR);

        // Pinna elevation notch + contralateral HF shadowing via windowed-sinc + biquad impulse
        const double pinnaNotchHz = clampDouble(7200.0 + elevationDeg * 45.0, 5200.0, 11500.0);
        const double shadowCutoffL = (sinAz > 0.0) ? clampDouble(16000.0 - 11000.0 * sinAz, 3200.0, 18000.0) : 18000.0;
        const double shadowCutoffR = (sinAz < 0.0) ? clampDouble(16000.0 - 11000.0 * (-sinAz), 3200.0, 18000.0) : 18000.0;

        MonoBiquadD lpL, lpR, pinnaL, pinnaR;
        lpL.setCoeffs(StereoBiquadD::makeFilter(EQ_FILTER_LPF, sampleRate_, shadowCutoffL, 0.0, 0.707));
        lpR.setCoeffs(StereoBiquadD::makeFilter(EQ_FILTER_LPF, sampleRate_, shadowCutoffR, 0.0, 0.707));
        const double pinnaDepth = -3.0 * std::fabs(std::sin(elRad)) - 1.5;
        pinnaL.setCoeffs(StereoBiquadD::makeFilter(EQ_FILTER_PEAK, sampleRate_, pinnaNotchHz, pinnaDepth, 3.2));
        pinnaR.setCoeffs(StereoBiquadD::makeFilter(EQ_FILTER_PEAK, sampleRate_, pinnaNotchHz, pinnaDepth, 3.2));

        constexpr double kHalfWidth = 12.0;
        for (uint32_t n = 0; n < kHrirLen; ++n) {
            const double tL = static_cast<double>(n) - delayL;
            const double tR = static_cast<double>(n) - delayR;
            const double sincL = (std::fabs(tL) < 1.0e-7) ? 1.0 : (std::sin(kPi * tL) / (kPi * tL));
            const double sincR = (std::fabs(tR) < 1.0e-7) ? 1.0 : (std::sin(kPi * tR) / (kPi * tR));
            const double winL = (std::fabs(tL) <= kHalfWidth)
                ? (0.5 * (1.0 + std::cos(kPi * tL / kHalfWidth)))
                : 0.0;
            const double winR = (std::fabs(tR) <= kHalfWidth)
                ? (0.5 * (1.0 + std::cos(kPi * tR / kHalfWidth)))
                : 0.0;
            const double impL = sincL * winL * gainL;
            const double impR = sincR * winR * gainR;
            parametricHrir_.irL[n] = sanitizeSample(pinnaL.process(lpL.process(impL)));
            parametricHrir_.irR[n] = sanitizeSample(pinnaR.process(lpR.process(impR)));
        }
        parametricHrir_.isCustom = false;
    }

    double sampleRate_ = 48000.0;
    bool bs2bEnabled_ = false;
    double bs2bA0Lo_ = 0.0;
    double bs2bB1Lo_ = 0.0;
    double bs2bA0Hi_ = 1.0;
    double bs2bA1Hi_ = 0.0;
    double bs2bB1Hi_ = 0.0;
    double bs2bLoL_ = 0.0;
    double bs2bLoR_ = 0.0;
    double bs2bHiL_ = 0.0;
    double bs2bHiR_ = 0.0;
    double bs2bPrevInL_ = 0.0;
    double bs2bPrevInR_ = 0.0;

    bool hrtfEnabled_ = false;
    bool hrirInitialized_ = false;
    double hrtfWet_ = 0.0;
    double lastAzimuth_ = 999.0;
    double lastElevation_ = 999.0;

    TripleBuffer<HrirSet> customHrirBuffer_{};
    HrirSet activeCustomHrir_{};
    HrirSet parametricHrir_{};
    std::array<double, kHrirLen> hrtfHistL_{};
    std::array<double, kHrirLen> hrtfHistR_{};
    uint32_t hrtfPos_ = 0u;
};

} // namespace equiliser::core

#endif /* EQUILISER_CORE_CONVOLVER_AND_SPATIAL_HPP */
