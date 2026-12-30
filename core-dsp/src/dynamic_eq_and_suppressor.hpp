#ifndef EQUILISER_CORE_DYNAMIC_EQ_AND_SUPPRESSOR_HPP
#define EQUILISER_CORE_DYNAMIC_EQ_AND_SUPPRESSOR_HPP

#include "equiliser_core.h"
#include "simd_math.hpp"

#include <algorithm>
#include <array>
#include <cmath>
#include <cstdint>

namespace equiliser::core {

/*
 * (b1) Per-Band Dynamic EQ (FabFilter Pro-Q style threshold/ratio/attack/release)
 * Zero heap allocations during processBlock().
 */
class DynamicEqProcessor {
public:
    static constexpr uint32_t kControlSubBlock = 32u;

    void prepare(double sampleRate) noexcept {
        sampleRate_ = clampDouble(sampleRate, 8000.0, 384000.0);
        reset();
    }

    void reset() noexcept {
        for (uint32_t i = 0; i < EQ_CORE_DYN_EQ_MAX_BANDS; ++i) {
            detectors_[i].reset();
            filters_[i].reset();
            envelopes_[i] = 0.0;
            smoothedGainDb_[i] = 0.0;
        }
    }

    void updateParams(const EqCoreParams& params) noexcept {
        enabled_ = (params.dynamic_eq_enabled != 0);
        bandCount_ = static_cast<uint32_t>(std::clamp(params.dynamic_eq_band_count, 0, EQ_CORE_DYN_EQ_MAX_BANDS));
        for (uint32_t i = 0; i < EQ_CORE_DYN_EQ_MAX_BANDS; ++i) {
            bands_[i] = params.dynamic_eq_bands[i];
            if (enabled_ && i < bandCount_ && bands_[i].enabled != 0) {
                const double fc = clampDouble(bands_[i].frequency_hz, 20.0, sampleRate_ * 0.46);
                const double q = clampDouble(bands_[i].q, 0.3, 16.0);
                detectors_[i].setCoeffs(StereoBiquadD::makeFilter(EQ_FILTER_BANDPASS, sampleRate_, fc, 0.0, q));
                const double attSec = clampDouble(bands_[i].attack_ms, 0.5, 250.0) * 0.001;
                const double relSec = clampDouble(bands_[i].release_ms, 5.0, 2000.0) * 0.001;
                attackCoeff_[i] = std::exp(-1.0 / (attSec * sampleRate_));
                releaseCoeff_[i] = std::exp(-1.0 / (relSec * sampleRate_));
            } else {
                detectors_[i].setCoeffs(StereoBiquadD::makeIdentity());
                filters_[i].setCoeffs(StereoBiquadD::makeIdentity());
                envelopes_[i] = 0.0;
                smoothedGainDb_[i] = 0.0;
            }
        }
    }

    void processBlock(double* left, double* right, uint32_t frames) noexcept {
        if (!enabled_ || bandCount_ == 0u || frames == 0u) {
            return;
        }

        uint32_t offset = 0u;
        while (offset < frames) {
            const uint32_t chunk = std::min(kControlSubBlock, frames - offset);
            for (uint32_t b = 0; b < bandCount_; ++b) {
                if (bands_[b].enabled == 0) {
                    continue;
                }
                double env = envelopes_[b];
                const double att = attackCoeff_[b];
                const double rel = releaseCoeff_[b];

                for (uint32_t i = 0; i < chunk; ++i) {
                    const SimdDouble2 det = detectors_[b].processStereo(
                        SimdDouble2(left[offset + i], right[offset + i])
                    );
                    const double sc = std::max(std::fabs(det.left()), std::fabs(det.right()));
                    if (sc > env) {
                        env = att * env + (1.0 - att) * sc;
                    } else {
                        env = rel * env + (1.0 - rel) * sc;
                    }
                }
                envelopes_[b] = sanitizeSample(env);

                const double envDb = linearToDb(env);
                const double threshDb = clampDouble(bands_[b].threshold_db, -60.0, 0.0);
                const double ratio = clampDouble(bands_[b].ratio, 1.0, 20.0);
                const double maxCut = clampDouble(bands_[b].max_cut_db, 0.0, 24.0);

                double targetGainDb = 0.0;
                if (envDb > threshDb && ratio > 1.001) {
                    const double overDb = envDb - threshDb;
                    const double reduction = overDb * (1.0 - (1.0 / ratio));
                    targetGainDb = -std::min(reduction, maxCut);
                }

                const double smoothAlpha = 1.0 - std::exp(-static_cast<double>(chunk) / (0.0023 * sampleRate_));
                smoothedGainDb_[b] += smoothAlpha * (targetGainDb - smoothedGainDb_[b]);
                if (std::fabs(smoothedGainDb_[b]) > 0.02) {
                    filters_[b].setCoeffs(StereoBiquadD::makeFilter(
                        EQ_FILTER_PEAK,
                        sampleRate_,
                        clampDouble(bands_[b].frequency_hz, 20.0, sampleRate_ * 0.46),
                        smoothedGainDb_[b],
                        clampDouble(bands_[b].q, 0.3, 16.0)
                    ));
                    filters_[b].processBlock(left + offset, right + offset, chunk);
                } else {
                    filters_[b].reset();
                }
            }
            offset += chunk;
        }
    }

private:
    double sampleRate_ = 48000.0;
    bool enabled_ = false;
    uint32_t bandCount_ = 0u;

    std::array<EqCoreDynamicBandParam, EQ_CORE_DYN_EQ_MAX_BANDS> bands_{};
    std::array<StereoBiquadD, EQ_CORE_DYN_EQ_MAX_BANDS> detectors_{};
    std::array<StereoBiquadD, EQ_CORE_DYN_EQ_MAX_BANDS> filters_{};
    std::array<double, EQ_CORE_DYN_EQ_MAX_BANDS> attackCoeff_{};
    std::array<double, EQ_CORE_DYN_EQ_MAX_BANDS> releaseCoeff_{};
    std::array<double, EQ_CORE_DYN_EQ_MAX_BANDS> envelopes_{};
    std::array<double, EQ_CORE_DYN_EQ_MAX_BANDS> smoothedGainDb_{};
};

/*
 * (b2) 24-Band Psychoacoustic Sibilance & Resonance Suppressor (Soothe2 / Gullfoss style)
 * STFT overlap-add (sample-rate aware 1024/2048/4096-pt FFT, 50% hop, sqrt(Hann) COLA analysis/synthesis)
 * Detects narrowband spectral spikes above the local psychoacoustic neighborhood
 * (focusing on 60-140 Hz boom and 3-8 kHz sibilance) and applies smooth phase-coherent dips.
 * Strictly zero heap allocations during processBlock() and sample-rate changes after initialization.
 */
class ResonanceSuppressor24 {
public:
    static constexpr uint32_t kFftSize1024 = 1024u;
    static constexpr uint32_t kFftSize2048 = 2048u;
    static constexpr uint32_t kFftSize4096 = 4096u;
    static constexpr uint32_t kMaxFftSize = kFftSize4096;
    static constexpr uint32_t kMaxHalfBins = kMaxFftSize / 2u + 1u;
    static constexpr uint32_t kBands = EQ_CORE_RESONANCE_BAND_COUNT;

    void prepare(double sampleRate) noexcept {
        sampleRate_ = clampDouble(sampleRate, 8000.0, 384000.0);
        if (!fftsInitialized_) {
            fft1024_.prepare(kFftSize1024);
            fft2048_.prepare(kFftSize2048);
            fft4096_.prepare(kFftSize4096);
            fftsInitialized_ = true;
        }
        if (sampleRate_ <= 32000.0) {
            fftSize_ = kFftSize1024;
            activeFft_ = &fft1024_;
        } else if (sampleRate_ <= 64000.0) {
            fftSize_ = kFftSize2048;
            activeFft_ = &fft2048_;
        } else {
            fftSize_ = kFftSize4096;
            activeFft_ = &fft4096_;
        }
        hopSize_ = fftSize_ / 2u;
        halfBins_ = fftSize_ / 2u + 1u;
        ringMask_ = fftSize_ - 1u;

        for (uint32_t n = 0; n < fftSize_; ++n) {
            const double h = 0.5 * (1.0 - std::cos(kTwoPi * static_cast<double>(n) / static_cast<double>(fftSize_)));
            sqrtHann_[n] = std::sqrt(h);
        }
        buildCriticalBandMap();
        reset();
    }

    void reset() noexcept {
        inRingL_.fill(0.0);
        inRingR_.fill(0.0);
        outRingL_.fill(0.0);
        outRingR_.fill(0.0);
        bandEnvDb_.fill(-90.0);
        bandGainLin_.fill(1.0);
        hopCounter_ = 0u;
        ringPos_ = 0u;
        lastAvgReductionDb_ = 0.0;
    }

    void updateParams(const EqCoreParams& params) noexcept {
        enabled_ = (params.resonance_suppressor_enabled != 0);
        depth_ = clampDouble(params.resonance_depth, 0.0, 1.0);
        sharpness_ = clampDouble(params.resonance_sharpness, 0.0, 1.0);
        sibilanceBias_ = clampDouble(params.resonance_sibilance_bias, 0.0, 1.0);
    }

    int32_t latencySamples() const noexcept {
        return (enabled_ && depth_ > 1.0e-4) ? static_cast<int32_t>(fftSize_) : 0;
    }

    double lastAvgReductionDb() const noexcept {
        return lastAvgReductionDb_;
    }

    void processBlock(double* left, double* right, uint32_t frames) noexcept {
        if (!enabled_ || depth_ <= 1.0e-4 || frames == 0u || !activeFft_) {
            lastAvgReductionDb_ = 0.0;
            return;
        }

        for (uint32_t i = 0; i < frames; ++i) {
            const double outL = outRingL_[ringPos_];
            const double outR = outRingR_[ringPos_];
            outRingL_[ringPos_] = 0.0;
            outRingR_[ringPos_] = 0.0;

            inRingL_[ringPos_] = left[i];
            inRingR_[ringPos_] = right[i];

            left[i] = sanitizeSample(outL);
            right[i] = sanitizeSample(outR);

            ringPos_ = (ringPos_ + 1u) & ringMask_;
            ++hopCounter_;

            if (hopCounter_ >= hopSize_) {
                hopCounter_ = 0u;
                processStftFrame();
            }
        }
    }

private:
    void buildCriticalBandMap() noexcept {
        const double minF = 55.0;
        const double maxF = std::min(16500.0, sampleRate_ * 0.46);
        const double ratio = std::pow(maxF / minF, 1.0 / static_cast<double>(kBands));
        const double binHz = sampleRate_ / static_cast<double>(fftSize_);
        // Reserve bins [1 .. halfBins_ - 2] so 3-point smoothing stays strictly inside [1, halfBins_ - 2].
        const uint32_t maxEdgeExclusive = halfBins_ - 1u;

        std::array<uint32_t, kBands + 1u> edgeBin{};
        edgeBin[0] = std::clamp(static_cast<uint32_t>(std::llround(minF / binHz)), 1u, maxEdgeExclusive - kBands);

        for (uint32_t b = 1u; b <= kBands; ++b) {
            const double fEdge = minF * std::pow(ratio, static_cast<double>(b));
            const uint32_t rawEdge = static_cast<uint32_t>(std::llround(fEdge / binHz));
            const uint32_t minAllowed = edgeBin[b - 1u] + 1u;
            const uint32_t remainingAfter = kBands - b;
            const uint32_t maxAllowed = maxEdgeExclusive - remainingAfter;
            edgeBin[b] = std::clamp(rawEdge, minAllowed, maxAllowed);
        }

        for (uint32_t b = 0; b < kBands; ++b) {
            const uint32_t loBin = edgeBin[b];
            const uint32_t hiBin = edgeBin[b + 1u] - 1u;
            bandStartBin_[b] = loBin;
            bandEndBin_[b] = hiBin;
            bandCenterHz_[b] = std::sqrt(static_cast<double>(loBin) * static_cast<double>(hiBin)) * binHz;
        }
    }

    void processStftFrame() noexcept {
        for (uint32_t n = 0; n < fftSize_; ++n) {
            const uint32_t idx = (ringPos_ + n) & ringMask_;
            fftReL_[n] = inRingL_[idx] * sqrtHann_[n];
            fftImL_[n] = 0.0;
            fftReR_[n] = inRingR_[idx] * sqrtHann_[n];
            fftImR_[n] = 0.0;
        }

        activeFft_->forward(fftReL_.data(), fftImL_.data());
        activeFft_->forward(fftReR_.data(), fftImR_.data());

        // 1. Compute 24-band psychoacoustic RMS energy in dB
        std::array<double, kBands> instBandDb{};
        const double invFftSize = 1.0 / static_cast<double>(fftSize_);
        for (uint32_t b = 0; b < kBands; ++b) {
            double powerSum = 0.0;
            uint32_t count = 0u;
            for (uint32_t k = bandStartBin_[b]; k <= bandEndBin_[b]; ++k) {
                const double pL = fftReL_[k] * fftReL_[k] + fftImL_[k] * fftImL_[k];
                const double pR = fftReR_[k] * fftReR_[k] + fftImR_[k] * fftImR_[k];
                powerSum += 0.5 * (pL + pR);
                ++count;
            }
            const double avgMag = std::sqrt(powerSum / static_cast<double>(std::max(1u, count))) * invFftSize;
            const double db = linearToDb(avgMag);
            const double coeff = (db > bandEnvDb_[b]) ? 0.35 : 0.12;
            bandEnvDb_[b] += coeff * (db - bandEnvDb_[b]);
            instBandDb[b] = bandEnvDb_[b];
        }

        // 2. Compare each band against local spectral neighborhood baseline
        double totalRedDb = 0.0;
        const double triggerThreshDb = 4.5 - 2.5 * sharpness_; // 4.5 dB gentle .. 2.0 dB surgical
        const double maxCutDb = 12.0 * depth_;

        for (uint32_t b = 0; b < kBands; ++b) {
            double neighborSum = 0.0;
            uint32_t neighborCount = 0u;
            for (int d = -3; d <= 3; ++d) {
                if (d == 0) {
                    continue;
                }
                const int nb = static_cast<int>(b) + d;
                if (nb >= 0 && nb < static_cast<int>(kBands)) {
                    neighborSum += instBandDb[static_cast<uint32_t>(nb)];
                    ++neighborCount;
                }
            }
            const double localBaseline = neighborCount > 0u ? (neighborSum / static_cast<double>(neighborCount)) : instBandDb[b];
            const double excessDb = instBandDb[b] - localBaseline;

            // Focus extra sensitivity on harsh 2.8-9 kHz sibilance and 65-120 Hz boom
            const double fc = bandCenterHz_[b];
            double zoneWeight = 0.65;
            if (fc >= 2800.0 && fc <= 9500.0) {
                zoneWeight = 1.0 + 0.65 * sibilanceBias_;
            } else if (fc >= 60.0 && fc <= 130.0) {
                zoneWeight = 1.05;
            }

            double cutDb = 0.0;
            if (instBandDb[b] > -72.0 && excessDb > triggerThreshDb) {
                cutDb = std::min(maxCutDb, (excessDb - triggerThreshDb) * depth_ * zoneWeight * 0.85);
            }
            const double targetGain = dbToLinear(-cutDb);
            const double gAlpha = (targetGain < bandGainLin_[b]) ? 0.45 : 0.18;
            bandGainLin_[b] += gAlpha * (targetGain - bandGainLin_[b]);
            totalRedDb += cutDb;
        }
        lastAvgReductionDb_ = totalRedDb / static_cast<double>(kBands);

        // 3. Map disjoint band gains onto FFT bins and apply zero-phase smoothed attenuation
        for (uint32_t k = 0; k < halfBins_; ++k) {
            binGain_[k] = 1.0;
        }
        for (uint32_t b = 0; b < kBands; ++b) {
            for (uint32_t k = bandStartBin_[b]; k <= bandEndBin_[b]; ++k) {
                binGain_[k] = bandGainLin_[b];
            }
        }
        // Smooth 3-point bin gain to eliminate ringing
        for (uint32_t k = 1u; k + 1u < halfBins_; ++k) {
            const double g = 0.25 * binGain_[k - 1u] + 0.5 * binGain_[k] + 0.25 * binGain_[k + 1u];
            fftReL_[k] *= g;
            fftImL_[k] *= g;
            fftReR_[k] *= g;
            fftImR_[k] *= g;
            const uint32_t mirror = fftSize_ - k;
            fftReL_[mirror] *= g;
            fftImL_[mirror] *= g;
            fftReR_[mirror] *= g;
            fftImR_[mirror] *= g;
        }

        activeFft_->inverse(fftReL_.data(), fftImL_.data());
        activeFft_->inverse(fftReR_.data(), fftImR_.data());

        for (uint32_t n = 0; n < fftSize_; ++n) {
            const uint32_t idx = (ringPos_ + n) & ringMask_;
            outRingL_[idx] += fftReL_[n] * sqrtHann_[n];
            outRingR_[idx] += fftReR_[n] * sqrtHann_[n];
        }
    }

    double sampleRate_ = 48000.0;
    bool enabled_ = false;
    double depth_ = 0.0;
    double sharpness_ = 0.5;
    double sibilanceBias_ = 0.7;
    double lastAvgReductionDb_ = 0.0;

    bool fftsInitialized_ = false;
    Radix2FftD fft1024_{};
    Radix2FftD fft2048_{};
    Radix2FftD fft4096_{};
    Radix2FftD* activeFft_ = nullptr;
    uint32_t fftSize_ = kFftSize2048;
    uint32_t hopSize_ = kFftSize2048 / 2u;
    uint32_t halfBins_ = kFftSize2048 / 2u + 1u;
    uint32_t ringMask_ = kFftSize2048 - 1u;

    std::array<double, kMaxFftSize> sqrtHann_{};
    std::array<double, kMaxFftSize> inRingL_{};
    std::array<double, kMaxFftSize> inRingR_{};
    std::array<double, kMaxFftSize> outRingL_{};
    std::array<double, kMaxFftSize> outRingR_{};
    std::array<double, kMaxFftSize> fftReL_{};
    std::array<double, kMaxFftSize> fftImL_{};
    std::array<double, kMaxFftSize> fftReR_{};
    std::array<double, kMaxFftSize> fftImR_{};
    std::array<double, kMaxHalfBins> binGain_{};

    std::array<double, kBands> bandCenterHz_{};
    std::array<uint32_t, kBands> bandStartBin_{};
    std::array<uint32_t, kBands> bandEndBin_{};
    std::array<double, kBands> bandEnvDb_{};
    std::array<double, kBands> bandGainLin_{};

    uint32_t hopCounter_ = 0u;
    uint32_t ringPos_ = 0u;
};

} // namespace equiliser::core

#endif /* EQUILISER_CORE_DYNAMIC_EQ_AND_SUPPRESSOR_HPP */
