#ifndef EQUILISER_CORE_LTAS_MATCH_EQ_HPP
#define EQUILISER_CORE_LTAS_MATCH_EQ_HPP

#include "equiliser_core.h"
#include "simd_math.hpp"

#include <algorithm>
#include <array>
#include <cmath>
#include <cstdint>
#include <cstring>

namespace equiliser::core {

/*
 * (j) Reference Track "Auto-Master" LTAS Match EQ Engine
 * Captures Long-Term Average Spectrum (up to 10+ seconds, 2048-pt Hann FFT) for Reference
 * and Target tracks, normalizes loudness offset, and computes a smooth 16-band tonal-balance
 * matching PEQ curve.
 */
class LtasMatchEqEngine {
public:
    static constexpr uint32_t kFftSize = 2048u;
    static constexpr uint32_t kHopSize = 1024u;
    static constexpr uint32_t kHalfBins = kFftSize / 2u + 1u;
    static constexpr uint32_t kBands = EQ_CORE_LTAS_BAND_COUNT;

    static constexpr double kMatchFreqs[kBands] = {
        32.0, 50.0, 80.0, 125.0, 200.0, 315.0, 500.0, 800.0,
        1250.0, 2000.0, 3150.0, 5000.0, 7500.0, 10000.0, 13000.0, 16000.0
    };

    void prepare(double sampleRate) noexcept {
        sampleRate_ = clampDouble(sampleRate, 8000.0, 384000.0);
        fft_.prepare(kFftSize);
        for (uint32_t n = 0; n < kFftSize; ++n) {
            hann_[n] = 0.5 * (1.0 - std::cos(kTwoPi * static_cast<double>(n) / static_cast<double>(kFftSize - 1u)));
        }
        buildBandRanges();
        beginReference();
        beginTarget();
    }

    void beginReference() noexcept {
        ref_.reset();
    }

    void beginTarget() noexcept {
        tgt_.reset();
    }

    void feedReference(const float* left, const float* right, uint32_t frames) noexcept {
        feedAccumulator(ref_, left, right, frames);
    }

    void feedTarget(const float* left, const float* right, uint32_t frames) noexcept {
        feedAccumulator(tgt_, left, right, frames);
    }

    int32_t computeMatchEq(double maxGainDb, EqCoreLtasMatchResult* out) const noexcept {
        if (!out) {
            return EQ_CORE_ERR_INVALID_ARG;
        }
        std::memset(out, 0, sizeof(EqCoreLtasMatchResult));
        if (ref_.framesCount == 0u || tgt_.framesCount == 0u) {
            return EQ_CORE_ERR_INVALID_ARG;
        }

        const double limitDb = clampDouble(std::isfinite(maxGainDb) ? maxGainDb : 9.0, 1.0, 15.0);
        std::array<double, kBands> refDb{};
        std::array<double, kBands> tgtDb{};
        double refMean = 0.0;
        double tgtMean = 0.0;

        for (uint32_t b = 0; b < kBands; ++b) {
            const double rAvg = ref_.bandPowerSum[b] / static_cast<double>(ref_.framesCount);
            const double tAvg = tgt_.bandPowerSum[b] / static_cast<double>(tgt_.framesCount);
            refDb[b] = 10.0 * std::log10(std::max(rAvg, 1.0e-12));
            tgtDb[b] = 10.0 * std::log10(std::max(tAvg, 1.0e-12));
            out->reference_spectrum_db[b] = refDb[b];
            out->target_spectrum_db[b] = tgtDb[b];
            refMean += refDb[b];
            tgtMean += tgtDb[b];
        }
        refMean /= static_cast<double>(kBands);
        tgtMean /= static_cast<double>(kBands);

        // Compute loudness-normalized tonal delta
        std::array<double, kBands> rawDelta{};
        for (uint32_t b = 0; b < kBands; ++b) {
            rawDelta[b] = (refDb[b] - refMean) - (tgtDb[b] - tgtMean);
        }

        // Smooth across neighboring bands for musical mastering curve
        for (uint32_t b = 0; b < kBands; ++b) {
            const double prev = (b > 0u) ? rawDelta[b - 1u] : rawDelta[b];
            const double cur = rawDelta[b];
            const double next = (b + 1u < kBands) ? rawDelta[b + 1u] : rawDelta[b];
            const double smoothed = clampDouble(0.20 * prev + 0.60 * cur + 0.20 * next, -limitDb, limitDb);

            EqCoreBandParam& bp = out->match_bands[b];
            bp.enabled = (std::fabs(smoothed) >= 0.05) ? 1 : 0;
            bp.type = static_cast<int32_t>(EQ_FILTER_PEAK);
            bp.frequency_hz = kMatchFreqs[b];
            bp.gain_db = smoothed;
            bp.q = 1.41;
        }

        out->valid = 1;
        out->band_count = static_cast<int32_t>(kBands);
        out->reference_frames = static_cast<double>(ref_.framesCount);
        out->target_frames = static_cast<double>(tgt_.framesCount);
        return EQ_CORE_OK;
    }

private:
    struct Accumulator {
        std::array<double, kFftSize> ring{};
        uint32_t fillPos = 0u;
        std::array<double, kBands> bandPowerSum{};
        uint64_t framesCount = 0u;

        void reset() noexcept {
            ring.fill(0.0);
            fillPos = 0u;
            bandPowerSum.fill(0.0);
            framesCount = 0u;
        }
    };

    void buildBandRanges() noexcept {
        const double binHz = sampleRate_ / static_cast<double>(kFftSize);
        for (uint32_t b = 0; b < kBands; ++b) {
            const double fCenter = kMatchFreqs[b];
            const double fLo = (b == 0u) ? (fCenter * 0.72) : std::sqrt(kMatchFreqs[b - 1u] * fCenter);
            const double fHi = (b + 1u == kBands) ? std::min(sampleRate_ * 0.48, fCenter * 1.35) : std::sqrt(fCenter * kMatchFreqs[b + 1u]);
            uint32_t loBin = static_cast<uint32_t>(std::floor(fLo / binHz));
            uint32_t hiBin = static_cast<uint32_t>(std::ceil(fHi / binHz));
            loBin = std::clamp(loBin, 1u, kHalfBins - 2u);
            hiBin = std::clamp(hiBin, loBin, kHalfBins - 1u);
            bandLoBin_[b] = loBin;
            bandHiBin_[b] = hiBin;
        }
    }

    void feedAccumulator(Accumulator& acc, const float* left, const float* right, uint32_t frames) noexcept {
        if (!left || frames == 0u) {
            return;
        }
        for (uint32_t i = 0; i < frames; ++i) {
            const double l = sanitizeSample(static_cast<double>(left[i]));
            const double r = right ? sanitizeSample(static_cast<double>(right[i])) : l;
            acc.ring[acc.fillPos++] = 0.5 * (l + r);

            if (acc.fillPos >= kFftSize) {
                analyzeWindow(acc);
                // Shift by kHopSize for 50% overlap
                std::memmove(acc.ring.data(), acc.ring.data() + kHopSize, kHopSize * sizeof(double));
                acc.fillPos = kHopSize;
            }
        }
    }

    void analyzeWindow(Accumulator& acc) noexcept {
        for (uint32_t n = 0; n < kFftSize; ++n) {
            fftRe_[n] = acc.ring[n] * hann_[n];
            fftIm_[n] = 0.0;
        }
        fft_.forward(fftRe_.data(), fftIm_.data());

        const double norm = 1.0 / (static_cast<double>(kFftSize) * static_cast<double>(kFftSize));
        for (uint32_t b = 0; b < kBands; ++b) {
            double sum = 0.0;
            uint32_t cnt = 0u;
            for (uint32_t k = bandLoBin_[b]; k <= bandHiBin_[b]; ++k) {
                sum += (fftRe_[k] * fftRe_[k] + fftIm_[k] * fftIm_[k]) * norm;
                ++cnt;
            }
            acc.bandPowerSum[b] += sum / static_cast<double>(std::max(1u, cnt));
        }
        ++acc.framesCount;
    }

    double sampleRate_ = 48000.0;
    Radix2FftD fft_{};
    std::array<double, kFftSize> hann_{};
    std::array<double, kFftSize> fftRe_{};
    std::array<double, kFftSize> fftIm_{};
    std::array<uint32_t, kBands> bandLoBin_{};
    std::array<uint32_t, kBands> bandHiBin_{};
    Accumulator ref_{};
    Accumulator tgt_{};
};

} // namespace equiliser::core

#endif /* EQUILISER_CORE_LTAS_MATCH_EQ_HPP */
