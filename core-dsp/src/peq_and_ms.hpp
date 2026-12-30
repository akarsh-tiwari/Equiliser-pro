#ifndef EQUILISER_CORE_PEQ_AND_MS_HPP
#define EQUILISER_CORE_PEQ_AND_MS_HPP

#include "equiliser_core.h"
#include "simd_math.hpp"

#include <algorithm>
#include <array>
#include <cmath>
#include <cstdint>
#include <cstring>

namespace equiliser::core {

/*
 * (a) True Parametric EQ (10 ISO + 16 Pro PEQ bands) with switchable:
 *   - EQ_PHASE_MINIMUM: 64-bit SIMD DF2T biquad cascade (0-sample latency)
 *   - EQ_PHASE_LINEAR_FFT: Zero-phase symmetric FIR overlap-add FFT engine
 * Zero heap allocations during processBlock().
 */
class ParametricEqProcessor {
public:
    static constexpr uint32_t kFftSize = 1024u;
    static constexpr uint32_t kHopSize = 512u;
    static constexpr uint32_t kFirLength = 513u;
    static constexpr uint32_t kFirHalf = 256u;

    void prepare(double sampleRate) noexcept {
        sampleRate_ = clampDouble(sampleRate, 8000.0, 384000.0);
        fft_.prepare(kFftSize);
        for (uint32_t n = 0; n < kFirLength; ++n) {
            hannWindow_[n] = 0.5 * (1.0 - std::cos(kTwoPi * static_cast<double>(n) / static_cast<double>(kFirLength - 1u)));
        }
        reset();
    }

    void reset() noexcept {
        for (auto& b : isoBiquads_) {
            b.reset();
        }
        for (auto& b : proBiquads_) {
            b.reset();
        }
        inAccumL_.fill(0.0);
        inAccumR_.fill(0.0);
        outReadyL_.fill(0.0);
        outReadyR_.fill(0.0);
        overlapL_.fill(0.0);
        overlapR_.fill(0.0);
        inWritePos_ = 0u;
    }

    void updateParams(const EqCoreParams& params) noexcept {
        const auto nextPhaseMode = (params.phase_mode == EQ_PHASE_LINEAR_FFT) ? EQ_PHASE_LINEAR_FFT : EQ_PHASE_MINIMUM;
        const bool nextIsoEnabled = (params.iso_eq_enabled != 0);
        const bool nextProEnabled = (params.pro_peq_enabled != 0);
        const uint32_t nextProCount = static_cast<uint32_t>(std::clamp(params.pro_peq_band_count, 0, EQ_CORE_PRO_PEQ_MAX_BANDS));
        bool eqChanged = (phaseMode_ != nextPhaseMode) ||
            (isoEnabled_ != nextIsoEnabled) ||
            (proEnabled_ != nextProEnabled) ||
            (proCount_ != nextProCount);

        phaseMode_ = nextPhaseMode;
        isoEnabled_ = nextIsoEnabled;
        proEnabled_ = nextProEnabled;
        proCount_ = nextProCount;

        bool anyActive = false;
        for (uint32_t i = 0; i < EQ_CORE_ISO_BAND_COUNT; ++i) {
            const double gain = isoEnabled_ ? clampDouble(params.iso_gains_db[i], -24.0, 24.0) : 0.0;
            const auto prev = isoBiquads_[i].coeffs();
            const auto c = StereoBiquadD::makeFilter(EQ_FILTER_PEAK, sampleRate_, kIsoBandFrequencies[i], gain, 1.41);
            if (prev.b0 != c.b0 || prev.b1 != c.b1 || prev.b2 != c.b2 ||
                prev.a1 != c.a1 || prev.a2 != c.a2 || prev.isIdentity != c.isIdentity) {
                eqChanged = true;
            }
            isoBiquads_[i].setCoeffs(c);
            if (!c.isIdentity) {
                anyActive = true;
            }
        }

        for (uint32_t i = 0; i < EQ_CORE_PRO_PEQ_MAX_BANDS; ++i) {
            const auto prev = proBiquads_[i].coeffs();
            BiquadCoeffsD c = StereoBiquadD::makeIdentity();
            if (proEnabled_ && i < proCount_ && params.pro_peq_bands[i].enabled != 0) {
                const auto& bp = params.pro_peq_bands[i];
                const auto fType = static_cast<EqCoreFilterType>(
                    std::clamp(bp.type, static_cast<int32_t>(EQ_FILTER_PEAK), static_cast<int32_t>(EQ_FILTER_ALLPASS))
                );
                c = StereoBiquadD::makeFilter(fType, sampleRate_, bp.frequency_hz, bp.gain_db, bp.q);
                if (!c.isIdentity) {
                    anyActive = true;
                }
            }
            if (prev.b0 != c.b0 || prev.b1 != c.b1 || prev.b2 != c.b2 ||
                prev.a1 != c.a1 || prev.a2 != c.a2 || prev.isIdentity != c.isIdentity) {
                eqChanged = true;
            }
            proBiquads_[i].setCoeffs(c);
        }

        anyEqActive_ = anyActive;
        if (phaseMode_ == EQ_PHASE_LINEAR_FFT && eqChanged) {
            rebuildLinearPhaseKernel();
        }
    }

    double computePeakBoostDb() const noexcept {
        if (!anyEqActive_) {
            return 0.0;
        }
        double maxDb = 0.0;
        const double lnMin = std::log(20.0);
        const double lnMax = std::log(std::min(20000.0, sampleRate_ * 0.48));
        constexpr int kPoints = 64;
        for (int p = 0; p < kPoints; ++p) {
            const double f = std::exp(lnMin + (static_cast<double>(p) / static_cast<double>(kPoints - 1)) * (lnMax - lnMin));
            const double mag = compositeMagnitudeAt(f);
            const double db = linearToDb(mag);
            if (db > maxDb) {
                maxDb = db;
            }
        }
        return maxDb;
    }

    int32_t latencySamples() const noexcept {
        if (phaseMode_ == EQ_PHASE_LINEAR_FFT && anyEqActive_) {
            return static_cast<int32_t>(kHopSize + kFirHalf);
        }
        return 0;
    }

    void processBlock(double* left, double* right, uint32_t frames) noexcept {
        if (!anyEqActive_ || frames == 0u) {
            return;
        }
        if (phaseMode_ == EQ_PHASE_LINEAR_FFT) {
            processLinearPhase(left, right, frames);
        } else {
            processMinimumPhase(left, right, frames);
        }
    }

private:
    double compositeMagnitudeAt(double freqHz) const noexcept {
        double mag = 1.0;
        if (isoEnabled_) {
            for (uint32_t i = 0; i < EQ_CORE_ISO_BAND_COUNT; ++i) {
                mag *= isoBiquads_[i].coeffs().magnitudeAt(freqHz, sampleRate_);
            }
        }
        if (proEnabled_) {
            for (uint32_t i = 0; i < proCount_; ++i) {
                mag *= proBiquads_[i].coeffs().magnitudeAt(freqHz, sampleRate_);
            }
        }
        return clampDouble(mag, 0.001, 32.0);
    }

    void rebuildLinearPhaseKernel() noexcept {
        std::array<double, kFftSize> magRe{};
        std::array<double, kFftSize> magIm{};
        const uint32_t nyquistBin = kFftSize / 2u;

        for (uint32_t k = 0; k <= nyquistBin; ++k) {
            const double freq = (static_cast<double>(k) * sampleRate_) / static_cast<double>(kFftSize);
            const double m = (k == 0u) ? compositeMagnitudeAt(10.0) : compositeMagnitudeAt(freq);
            magRe[k] = m;
            magIm[k] = 0.0;
            if (k > 0u && k < nyquistBin) {
                magRe[kFftSize - k] = m;
                magIm[kFftSize - k] = 0.0;
            }
        }

        fft_.inverse(magRe.data(), magIm.data());

        kernelRe_.fill(0.0);
        kernelIm_.fill(0.0);
        for (uint32_t n = 0; n < kFirLength; ++n) {
            const uint32_t srcIdx = (n + kFftSize - kFirHalf) % kFftSize;
            kernelRe_[n] = sanitizeSample(magRe[srcIdx] * hannWindow_[n]);
        }

        fft_.forward(kernelRe_.data(), kernelIm_.data());
    }

    void processMinimumPhase(double* left, double* right, uint32_t frames) noexcept {
        if (isoEnabled_) {
            for (uint32_t i = 0; i < EQ_CORE_ISO_BAND_COUNT; ++i) {
                isoBiquads_[i].processBlock(left, right, frames);
            }
        }
        if (proEnabled_) {
            for (uint32_t i = 0; i < proCount_; ++i) {
                proBiquads_[i].processBlock(left, right, frames);
            }
        }
    }

    void convolveHopChannel(const std::array<double, kHopSize>& inHop,
                            std::array<double, kHopSize>& outHop,
                            std::array<double, kHopSize>& overlap) noexcept {
        workRe_.fill(0.0);
        workIm_.fill(0.0);
        for (uint32_t i = 0; i < kHopSize; ++i) {
            workRe_[i] = inHop[i];
        }
        fft_.forward(workRe_.data(), workIm_.data());

        for (uint32_t k = 0; k < kFftSize; ++k) {
            const double ar = workRe_[k];
            const double ai = workIm_[k];
            const double br = kernelRe_[k];
            const double bi = kernelIm_[k];
            workRe_[k] = ar * br - ai * bi;
            workIm_[k] = ar * bi + ai * br;
        }

        fft_.inverse(workRe_.data(), workIm_.data());

        for (uint32_t i = 0; i < kHopSize; ++i) {
            outHop[i] = sanitizeSample(workRe_[i] + overlap[i]);
            overlap[i] = sanitizeSample(workRe_[i + kHopSize]);
        }
    }

    void processLinearPhase(double* left, double* right, uint32_t frames) noexcept {
        for (uint32_t i = 0; i < frames; ++i) {
            const double inL = left[i];
            const double inR = right[i];
            left[i] = outReadyL_[inWritePos_];
            right[i] = outReadyR_[inWritePos_];
            inAccumL_[inWritePos_] = inL;
            inAccumR_[inWritePos_] = inR;
            ++inWritePos_;

            if (inWritePos_ == kHopSize) {
                convolveHopChannel(inAccumL_, outReadyL_, overlapL_);
                convolveHopChannel(inAccumR_, outReadyR_, overlapR_);
                inWritePos_ = 0u;
            }
        }
    }

    double sampleRate_ = 48000.0;
    EqCorePhaseMode phaseMode_ = EQ_PHASE_MINIMUM;
    bool isoEnabled_ = false;
    bool proEnabled_ = false;
    bool anyEqActive_ = false;
    uint32_t proCount_ = 0u;

    std::array<StereoBiquadD, EQ_CORE_ISO_BAND_COUNT> isoBiquads_{};
    std::array<StereoBiquadD, EQ_CORE_PRO_PEQ_MAX_BANDS> proBiquads_{};

    Radix2FftD fft_{};
    std::array<double, kFirLength> hannWindow_{};
    std::array<double, kFftSize> kernelRe_{};
    std::array<double, kFftSize> kernelIm_{};
    std::array<double, kFftSize> workRe_{};
    std::array<double, kFftSize> workIm_{};
    std::array<double, kHopSize> inAccumL_{};
    std::array<double, kHopSize> inAccumR_{};
    std::array<double, kHopSize> outReadyL_{};
    std::array<double, kHopSize> outReadyR_{};
    std::array<double, kHopSize> overlapL_{};
    std::array<double, kHopSize> overlapR_{};
    uint32_t inWritePos_ = 0u;
};

/*
 * (c) Mid / Side (M/S) Independent EQ + Phase-Safe Mono Sub-Bass Tightening
 */
class MidSideEqProcessor {
public:
    void prepare(double sampleRate) noexcept {
        sampleRate_ = clampDouble(sampleRate, 8000.0, 384000.0);
        reset();
    }

    void reset() noexcept {
        for (auto& b : midBiquads_) {
            b.reset();
        }
        for (auto& b : sideBiquads_) {
            b.reset();
        }
        sideMonoBassHpf1_.reset();
        sideMonoBassHpf2_.reset();
    }

    void updateParams(const EqCoreParams& params) noexcept {
        enabled_ = (params.ms_eq_enabled != 0);
        width_ = clampDouble(params.stereo_width, 0.0, 2.0);
        monoBassCutoffHz_ = clampDouble(params.mono_bass_cutoff_hz, 0.0, 250.0);
        midCount_ = static_cast<uint32_t>(std::clamp(params.ms_mid_band_count, 0, EQ_CORE_MS_MAX_BANDS));
        sideCount_ = static_cast<uint32_t>(std::clamp(params.ms_side_band_count, 0, EQ_CORE_MS_MAX_BANDS));

        for (uint32_t i = 0; i < EQ_CORE_MS_MAX_BANDS; ++i) {
            if (enabled_ && i < midCount_ && params.ms_mid_bands[i].enabled != 0) {
                const auto& bp = params.ms_mid_bands[i];
                const auto fType = static_cast<EqCoreFilterType>(
                    std::clamp(bp.type, static_cast<int32_t>(EQ_FILTER_PEAK), static_cast<int32_t>(EQ_FILTER_ALLPASS))
                );
                midBiquads_[i].setCoeffs(StereoBiquadD::makeFilter(fType, sampleRate_, bp.frequency_hz, bp.gain_db, bp.q));
            } else {
                midBiquads_[i].setCoeffs(StereoBiquadD::makeIdentity());
            }

            if (enabled_ && i < sideCount_ && params.ms_side_bands[i].enabled != 0) {
                const auto& bp = params.ms_side_bands[i];
                const auto fType = static_cast<EqCoreFilterType>(
                    std::clamp(bp.type, static_cast<int32_t>(EQ_FILTER_PEAK), static_cast<int32_t>(EQ_FILTER_ALLPASS))
                );
                sideBiquads_[i].setCoeffs(StereoBiquadD::makeFilter(fType, sampleRate_, bp.frequency_hz, bp.gain_db, bp.q));
            } else {
                sideBiquads_[i].setCoeffs(StereoBiquadD::makeIdentity());
            }
        }

        if (enabled_ && monoBassCutoffHz_ >= 20.0) {
            // Linkwitz-Riley 4th order (24 dB/oct) HPF on Side channel for phase-safe mono sub-bass
            const auto hpf = StereoBiquadD::makeFilter(EQ_FILTER_HPF, sampleRate_, monoBassCutoffHz_, 0.0, 0.7071067811865476);
            sideMonoBassHpf1_.setCoeffs(hpf);
            sideMonoBassHpf2_.setCoeffs(hpf);
        } else {
            sideMonoBassHpf1_.setCoeffs(StereoBiquadD::makeIdentity());
            sideMonoBassHpf2_.setCoeffs(StereoBiquadD::makeIdentity());
        }
    }

    void processBlock(double* left, double* right, uint32_t frames) noexcept {
        if (!enabled_ || frames == 0u) {
            return;
        }
        const bool monoBassActive = (monoBassCutoffHz_ >= 20.0);
        for (uint32_t i = 0; i < frames; ++i) {
            double mid = 0.5 * (left[i] + right[i]);
            double side = 0.5 * (left[i] - right[i]);

            for (uint32_t b = 0; b < midCount_; ++b) {
                mid = midBiquads_[b].process(mid);
            }
            for (uint32_t b = 0; b < sideCount_; ++b) {
                side = sideBiquads_[b].process(side);
            }
            if (monoBassActive) {
                side = sideMonoBassHpf2_.process(sideMonoBassHpf1_.process(side));
            }
            side *= width_;

            left[i] = sanitizeSample(mid + side);
            right[i] = sanitizeSample(mid - side);
        }
    }

private:
    double sampleRate_ = 48000.0;
    bool enabled_ = false;
    double width_ = 1.0;
    double monoBassCutoffHz_ = 0.0;
    uint32_t midCount_ = 0u;
    uint32_t sideCount_ = 0u;

    std::array<MonoBiquadD, EQ_CORE_MS_MAX_BANDS> midBiquads_{};
    std::array<MonoBiquadD, EQ_CORE_MS_MAX_BANDS> sideBiquads_{};
    MonoBiquadD sideMonoBassHpf1_{};
    MonoBiquadD sideMonoBassHpf2_{};
};

} // namespace equiliser::core

#endif /* EQUILISER_CORE_PEQ_AND_MS_HPP */
