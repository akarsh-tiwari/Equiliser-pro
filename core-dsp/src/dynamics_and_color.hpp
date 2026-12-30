#ifndef EQUILISER_CORE_DYNAMICS_AND_COLOR_HPP
#define EQUILISER_CORE_DYNAMICS_AND_COLOR_HPP

#include "equiliser_core.h"
#include "simd_math.hpp"

#include <algorithm>
#include <array>
#include <cmath>
#include <cstdint>

namespace equiliser::core {

/*
 * (e) Psychoacoustic Sub-Harmonic Virtual Bass & Speaker Excursion Protection
 * - Excursion Protection: 4th-order Linkwitz-Riley (24 dB/oct) sub-45 Hz HPF
 * - Virtual Bass: Extracts 35-100 Hz fundamental, synthesizes clean 2nd/3rd harmonics
 *   band-limited strictly to 90-240 Hz (deep perceived bass with zero speaker bottoming).
 */
class SubHarmonicVirtualBass {
public:
    void prepare(double sampleRate) noexcept {
        sampleRate_ = clampDouble(sampleRate, 8000.0, 384000.0);
        subExtractLp_.setCoeffs(StereoBiquadD::makeFilter(EQ_FILTER_LPF, sampleRate_, 95.0, 0.0, 0.7071));
        subExtractHp_.setCoeffs(StereoBiquadD::makeFilter(EQ_FILTER_HPF, sampleRate_, 30.0, 0.0, 0.7071));
        harmBandHp_.setCoeffs(StereoBiquadD::makeFilter(EQ_FILTER_HPF, sampleRate_, 90.0, 0.0, 0.7071));
        harmBandLp_.setCoeffs(StereoBiquadD::makeFilter(EQ_FILTER_LPF, sampleRate_, 240.0, 0.0, 0.7071));
        reset();
    }

    void reset() noexcept {
        excursionHpf1_.reset();
        excursionHpf2_.reset();
        subExtractLp_.reset();
        subExtractHp_.reset();
        harmBandHp_.reset();
        harmBandLp_.reset();
        dcL_ = 0.0;
        dcR_ = 0.0;
    }

    void updateParams(const EqCoreParams& params) noexcept {
        excursionEnabled_ = (params.excursion_protection_enabled != 0);
        const double hpfHz = clampDouble(params.excursion_hpf_hz, 20.0, 120.0);
        if (excursionEnabled_) {
            const auto hpf = StereoBiquadD::makeFilter(EQ_FILTER_HPF, sampleRate_, hpfHz, 0.0, 0.7071067811865476);
            excursionHpf1_.setCoeffs(hpf);
            excursionHpf2_.setCoeffs(hpf);
        } else {
            excursionHpf1_.setCoeffs(StereoBiquadD::makeIdentity());
            excursionHpf2_.setCoeffs(StereoBiquadD::makeIdentity());
        }

        vbEnabled_ = (params.virtual_bass_enabled != 0);
        vbAmount_ = clampDouble(params.virtual_bass_amount, 0.0, 1.0);
        vbDrive_ = 1.2 + clampDouble(params.virtual_bass_drive, 0.0, 1.0) * 3.8;
    }

    void processBlock(double* left, double* right, uint32_t frames) noexcept {
        if ((!excursionEnabled_ && (!vbEnabled_ || vbAmount_ <= 1.0e-4)) || frames == 0u) {
            return;
        }

        const bool doVb = vbEnabled_ && vbAmount_ > 1.0e-4;
        const double mix = vbAmount_ * 0.55;

        for (uint32_t i = 0; i < frames; ++i) {
            const SimdDouble2 raw(left[i], right[i]);
            SimdDouble2 harmOut(0.0, 0.0);

            if (doVb) {
                // Extract deep sub-bass fundamental BEFORE excursion HPF removes it
                const SimdDouble2 sub = subExtractHp_.processStereo(subExtractLp_.processStereo(raw));
                const double sL = sub.left() * vbDrive_;
                const double sR = sub.right() * vbDrive_;

                // Generate bounded 2nd (even, full-wave rectified) + 3rd (soft odd) upper harmonics
                const double sLc = clampDouble(sL, -4.0, 4.0);
                const double sRc = clampDouble(sR, -4.0, 4.0);
                const double dcCoeff = 1.0 - std::exp(-1.0 / (0.0104 * sampleRate_)); // ~0.002 @ 48 kHz
                double hL = 0.65 * (std::fabs(sLc) - dcL_) + 0.35 * (std::tanh(sLc * 1.4) - std::tanh(sLc * 0.5));
                double hR = 0.65 * (std::fabs(sRc) - dcR_) + 0.35 * (std::tanh(sRc * 1.4) - std::tanh(sRc * 0.5));
                dcL_ += dcCoeff * (std::fabs(sLc) - dcL_);
                dcR_ += dcCoeff * (std::fabs(sRc) - dcR_);

                // Band-limit synthesized harmonics strictly to 90-240 Hz
                harmOut = harmBandLp_.processStereo(harmBandHp_.processStereo(SimdDouble2(hL, hR)));
            }

            SimdDouble2 out = raw;
            if (excursionEnabled_) {
                out = excursionHpf2_.processStereo(excursionHpf1_.processStereo(out));
            }
            if (doVb) {
                out = out + (harmOut * SimdDouble2::splat(mix));
            }
            left[i] = sanitizeSample(out.left());
            right[i] = sanitizeSample(out.right());
        }
    }

private:
    double sampleRate_ = 48000.0;
    bool excursionEnabled_ = false;
    bool vbEnabled_ = false;
    double vbAmount_ = 0.0;
    double vbDrive_ = 2.0;
    double dcL_ = 0.0;
    double dcR_ = 0.0;

    StereoBiquadD excursionHpf1_{};
    StereoBiquadD excursionHpf2_{};
    StereoBiquadD subExtractLp_{};
    StereoBiquadD subExtractHp_{};
    StereoBiquadD harmBandHp_{};
    StereoBiquadD harmBandLp_{};
};

/*
 * (f) 3-Band / 4-Band Linkwitz-Riley 4th-Order (LR4 24 dB/oct) Multiband Dynamic Compressor
 * Phase-matched allpass tree crossover sums to exact 0.000 dB flat unity when uncompressed.
 */
class MultibandCompressorLR4 {
public:
    struct Lr4Split {
        StereoBiquadD lp1;
        StereoBiquadD lp2;
        StereoBiquadD hp1;
        StereoBiquadD hp2;

        void reset() noexcept {
            lp1.reset();
            lp2.reset();
            hp1.reset();
            hp2.reset();
        }

        void configure(double sampleRate, double freqHz) noexcept {
            const auto lp = StereoBiquadD::makeFilter(EQ_FILTER_LPF, sampleRate, freqHz, 0.0, 0.7071067811865476);
            const auto hp = StereoBiquadD::makeFilter(EQ_FILTER_HPF, sampleRate, freqHz, 0.0, 0.7071067811865476);
            lp1.setCoeffs(lp);
            lp2.setCoeffs(lp);
            hp1.setCoeffs(hp);
            hp2.setCoeffs(hp);
        }

        inline void process(const SimdDouble2& in, SimdDouble2& outLow, SimdDouble2& outHigh) noexcept {
            outLow = lp2.processStereo(lp1.processStereo(in));
            outHigh = hp2.processStereo(hp1.processStereo(in));
        }
    };

    void prepare(double sampleRate) noexcept {
        sampleRate_ = clampDouble(sampleRate, 8000.0, 384000.0);
        reset();
    }

    void reset() noexcept {
        splitLow_.reset();
        splitMid_.reset();
        splitHigh_.reset();
        apLow_.reset();
        apHigh_.reset();
        env_.fill(0.0);
    }

    void updateParams(const EqCoreParams& params) noexcept {
        enabled_ = (params.multiband_enabled != 0);
        bandCount_ = (params.multiband_count == 3) ? 3 : 4;

        const double nyquistSafe = sampleRate_ * 0.42;
        const double f1 = clampDouble(params.multiband_crossovers_hz[0], 40.0, std::min(800.0, nyquistSafe * 0.45));
        const double f2 = clampDouble(params.multiband_crossovers_hz[1], f1 + 100.0, std::min(4000.0, nyquistSafe * 0.78));
        const double f3 = clampDouble(params.multiband_crossovers_hz[2], f2 + 150.0, nyquistSafe);

        splitLow_.configure(sampleRate_, f1);
        splitMid_.configure(sampleRate_, f2);
        splitHigh_.configure(sampleRate_, f3);

        // Phase-matching 2nd-order Butterworth allpass filters so bands sum to exact 0 dB flat
        apLow_.setCoeffs(StereoBiquadD::makeFilter(EQ_FILTER_ALLPASS, sampleRate_, (bandCount_ == 3) ? f2 : f3, 0.0, 0.7071067811865476));
        apHigh_.setCoeffs(StereoBiquadD::makeFilter(EQ_FILTER_ALLPASS, sampleRate_, f1, 0.0, 0.7071067811865476));

        for (int b = 0; b < EQ_CORE_MULTIBAND_MAX_BANDS; ++b) {
            bands_[b] = params.multiband_bands[b];
            const double attSec = clampDouble(bands_[b].attack_ms, 0.5, 250.0) * 0.001;
            const double relSec = clampDouble(bands_[b].release_ms, 10.0, 2000.0) * 0.001;
            attackCoeff_[b] = std::exp(-1.0 / (attSec * sampleRate_));
            releaseCoeff_[b] = std::exp(-1.0 / (relSec * sampleRate_));
            makeupLin_[b] = dbToLinear(clampDouble(bands_[b].makeup_db, -12.0, 18.0));
        }
    }

    void processBlock(double* left, double* right, uint32_t frames) noexcept {
        if (!enabled_ || frames == 0u) {
            return;
        }

        for (uint32_t i = 0; i < frames; ++i) {
            const SimdDouble2 x(left[i], right[i]);
            SimdDouble2 bandSig[4];

            if (bandCount_ == 3) {
                SimdDouble2 low, midHigh;
                splitLow_.process(x, low, midHigh);
                bandSig[0] = apLow_.processStereo(low);
                splitMid_.process(midHigh, bandSig[1], bandSig[2]);
            } else {
                SimdDouble2 loHalf, hiHalf;
                splitMid_.process(x, loHalf, hiHalf);
                const SimdDouble2 loMatched = apLow_.processStereo(loHalf);
                const SimdDouble2 hiMatched = apHigh_.processStereo(hiHalf);
                splitLow_.process(loMatched, bandSig[0], bandSig[1]);
                splitHigh_.process(hiMatched, bandSig[2], bandSig[3]);
            }

            SimdDouble2 sum(0.0, 0.0);
            for (int b = 0; b < bandCount_; ++b) {
                const auto& cfg = bands_[b];
                if (cfg.enabled != 0) {
                    const double peak = std::max(std::fabs(bandSig[b].left()), std::fabs(bandSig[b].right()));
                    double e = env_[b];
                    if (peak > e) {
                        e = attackCoeff_[b] * e + (1.0 - attackCoeff_[b]) * peak;
                    } else {
                        e = releaseCoeff_[b] * e + (1.0 - releaseCoeff_[b]) * peak;
                    }
                    env_[b] = sanitizeSample(e);

                    const double envDb = linearToDb(e);
                    const double threshDb = clampDouble(cfg.threshold_db, -60.0, 0.0);
                    const double ratio = clampDouble(cfg.ratio, 1.0, 20.0);
                    double grDb = 0.0;
                    if (envDb > threshDb && ratio > 1.001) {
                        grDb = -(envDb - threshDb) * (1.0 - (1.0 / ratio));
                    }
                    const double gain = dbToLinear(grDb) * makeupLin_[b];
                    sum = sum + (bandSig[b] * SimdDouble2::splat(gain));
                } else {
                    sum = sum + bandSig[b];
                }
            }

            left[i] = sanitizeSample(sum.left());
            right[i] = sanitizeSample(sum.right());
        }
    }

private:
    double sampleRate_ = 48000.0;
    bool enabled_ = false;
    int bandCount_ = 4;

    Lr4Split splitLow_{};
    Lr4Split splitMid_{};
    Lr4Split splitHigh_{};
    StereoBiquadD apLow_{};
    StereoBiquadD apHigh_{};

    std::array<EqCoreMultibandBandParam, EQ_CORE_MULTIBAND_MAX_BANDS> bands_{};
    std::array<double, EQ_CORE_MULTIBAND_MAX_BANDS> attackCoeff_{};
    std::array<double, EQ_CORE_MULTIBAND_MAX_BANDS> releaseCoeff_{};
    std::array<double, EQ_CORE_MULTIBAND_MAX_BANDS> makeupLin_{};
    std::array<double, EQ_CORE_MULTIBAND_MAX_BANDS> env_{};
};

/*
 * (h) Fletcher-Munson Adaptive Auto-Loudness (ISO 226)
 * Smoothly boosts bass (65 Hz) & air (10 kHz) at 10%-35% listening volume; flat at >= 70%.
 */
class FletcherMunsonLoudness {
public:
    void prepare(double sampleRate) noexcept {
        sampleRate_ = clampDouble(sampleRate, 8000.0, 384000.0);
        reset();
    }

    void reset() noexcept {
        lowShelf_.reset();
        highShelf_.reset();
    }

    void updateParams(const EqCoreParams& params) noexcept {
        enabled_ = (params.auto_loudness_enabled != 0);
        const double volPct = clampDouble(params.listening_volume_pct, 0.0, 100.0);
        if (!enabled_ || volPct >= 70.0) {
            active_ = false;
            lowShelf_.setCoeffs(StereoBiquadD::makeIdentity());
            highShelf_.setCoeffs(StereoBiquadD::makeIdentity());
            return;
        }

        // Normalized loudness contour factor: 1.0 at <= 15% volume, smoothly 0.0 at 70%
        const double t = clampDouble((70.0 - volPct) / 55.0, 0.0, 1.0);
        const double smooth = 0.5 * (1.0 - std::cos(kPi * t));
        const double bassBoostDb = 6.5 * smooth;
        const double airBoostDb = 2.6 * smooth;

        active_ = (bassBoostDb > 0.02);
        lowShelf_.setCoeffs(StereoBiquadD::makeFilter(EQ_FILTER_LOW_SHELF, sampleRate_, 65.0, bassBoostDb, 0.7071));
        highShelf_.setCoeffs(StereoBiquadD::makeFilter(EQ_FILTER_HIGH_SHELF, sampleRate_, 10000.0, airBoostDb, 0.7071));
    }

    void processBlock(double* left, double* right, uint32_t frames) noexcept {
        if (!active_ || frames == 0u) {
            return;
        }
        lowShelf_.processBlock(left, right, frames);
        highShelf_.processBlock(left, right, frames);
    }

private:
    double sampleRate_ = 48000.0;
    bool enabled_ = false;
    bool active_ = false;
    StereoBiquadD lowShelf_{};
    StereoBiquadD highShelf_{};
};

/*
 * (i) Analog Console, Tape & Tube Harmonic Exciter
 * 2x oversampled saturation with anti-aliasing filter; CLEAN_DIGITAL is bit-transparent.
 */
class AnalogHarmonicExciter {
public:
    void prepare(double sampleRate) noexcept {
        sampleRate_ = clampDouble(sampleRate, 8000.0, 384000.0);
        // Anti-aliasing filter running at 2x sample rate (cutoff = 0.42 * baseSampleRate)
        const double aaCutoff = std::min(20000.0, sampleRate_ * 0.42);
        const auto aa = StereoBiquadD::makeFilter(EQ_FILTER_LPF, sampleRate_ * 2.0, aaCutoff, 0.0, 0.7071);
        upLp_.setCoeffs(aa);
        downLp_.setCoeffs(aa);
        tapeSilk_.setCoeffs(StereoBiquadD::makeFilter(EQ_FILTER_HIGH_SHELF, sampleRate_, 12000.0, -1.2, 0.7071));
        reset();
    }

    void reset() noexcept {
        upLp_.reset();
        downLp_.reset();
        tapeSilk_.reset();
        prevIn_ = SimdDouble2(0.0, 0.0);
        dcBlockState_ = SimdDouble2(0.0, 0.0);
        dcBlockPrevIn_ = SimdDouble2(0.0, 0.0);
    }

    void updateParams(const EqCoreParams& params) noexcept {
        mode_ = static_cast<EqCoreExciterMode>(
            std::clamp(params.exciter_mode, static_cast<int32_t>(EQ_EXCITER_CLEAN_DIGITAL), static_cast<int32_t>(EQ_EXCITER_TAPE_WARMTH))
        );
        drive_ = clampDouble(params.exciter_drive, 0.0, 1.0);
        mix_ = clampDouble(params.exciter_mix, 0.0, 1.0);
    }

    void processBlock(double* left, double* right, uint32_t frames) noexcept {
        if (mode_ == EQ_EXCITER_CLEAN_DIGITAL || mix_ <= 1.0e-4 || drive_ <= 1.0e-4 || frames == 0u) {
            return;
        }

        const double dryMix = 1.0 - mix_;
        const double wetMix = mix_;
        const double gainDrive = 1.0 + drive_ * 3.5;

        for (uint32_t i = 0; i < frames; ++i) {
            const SimdDouble2 x(left[i], right[i]);

            // 2x linear interpolation upsampling + anti-aliasing LPF
            const SimdDouble2 mid = (prevIn_ + x) * SimdDouble2::splat(0.5);
            prevIn_ = x;

            const SimdDouble2 os0 = saturateStereo(upLp_.processStereo(mid), gainDrive);
            const SimdDouble2 os1 = saturateStereo(upLp_.processStereo(x), gainDrive);

            // Anti-aliasing downsample LPF
            (void)downLp_.processStereo(os0);
            SimdDouble2 wet = downLp_.processStereo(os1);

            // Sample-rate-compensated DC blocker (~38 Hz HPF equivalent to 0.995 @ 48 kHz)
            const double dcPole = std::exp(-kTwoPi * 38.0 / sampleRate_);
            const SimdDouble2 dcOut = (wet - dcBlockPrevIn_) + (dcBlockState_ * SimdDouble2::splat(dcPole));
            dcBlockPrevIn_ = wet;
            dcBlockState_ = dcOut.sanitized();
            wet = dcOut;

            if (mode_ == EQ_EXCITER_TAPE_WARMTH) {
                wet = tapeSilk_.processStereo(wet);
            }

            left[i] = sanitizeSample(x.left() * dryMix + wet.left() * wetMix);
            right[i] = sanitizeSample(x.right() * dryMix + wet.right() * wetMix);
        }
    }

private:
    inline double saturateSample(double x, double g) const noexcept {
        const double s = x * g;
        switch (mode_) {
            case EQ_EXCITER_WARM_TUBE: {
                // Asymmetric triode curve -> musical 2nd-order even harmonics
                const double bias = 0.18 * drive_;
                const double y = std::tanh(s + bias) - std::tanh(bias);
                return y / (g * 0.85 + 0.15);
            }
            case EQ_EXCITER_CONSOLE_PUNCH: {
                // Soft-knee Neve/SSL transformer saturation (bounded even + odd punch)
                const double sClip = std::tanh(s * 0.5) * 2.0;
                const double y = (s / (1.0 + 0.65 * std::fabs(s))) + 0.08 * drive_ * std::tanh(sClip * sClip);
                return y / (g * 0.72 + 0.28);
            }
            case EQ_EXCITER_TAPE_WARMTH: {
                // Symmetric 3rd-order magnetic tape compression curve
                const double y = std::tanh(s) - 0.06 * drive_ * std::tanh(s * s * s);
                return y / (g * 0.80 + 0.20);
            }
            case EQ_EXCITER_CLEAN_DIGITAL:
            default:
                return x;
        }
    }

    inline SimdDouble2 saturateStereo(const SimdDouble2& s, double g) const noexcept {
        return SimdDouble2(saturateSample(s.left(), g), saturateSample(s.right(), g));
    }

    double sampleRate_ = 48000.0;
    EqCoreExciterMode mode_ = EQ_EXCITER_CLEAN_DIGITAL;
    double drive_ = 0.0;
    double mix_ = 0.0;

    StereoBiquadD upLp_{};
    StereoBiquadD downLp_{};
    StereoBiquadD tapeSilk_{};
    SimdDouble2 prevIn_{0.0, 0.0};
    SimdDouble2 dcBlockState_{0.0, 0.0};
    SimdDouble2 dcBlockPrevIn_{0.0, 0.0};
};

/*
 * (g) ITU-R BS.1770-4 Loudness Meter (-14 LUFS Normalizer) + 4x Oversampled True-Peak Brickwall Limiter
 * Zero heap allocations during processBlock().
 */
class Bs1770LoudnessAndLimiter {
public:
    static constexpr uint32_t kLookaheadSize = 64u;
    static constexpr uint32_t kLookaheadMask = kLookaheadSize - 1u;
    static constexpr uint32_t kLufsBlocks3s = 30u; // 30 x 100ms = 3.0s short-term window

    void prepare(double sampleRate) noexcept {
        sampleRate_ = clampDouble(sampleRate, 8000.0, 384000.0);
        // ITU-R BS.1770-4 K-weighting: Stage 1 +4 dB high-shelf @ 1500 Hz, Stage 2 RLB HPF @ 38 Hz
        kWeightShelf_.setCoeffs(StereoBiquadD::makeFilter(EQ_FILTER_HIGH_SHELF, sampleRate_, 1500.0, 4.0, 0.7071));
        kWeightHpf_.setCoeffs(StereoBiquadD::makeFilter(EQ_FILTER_HPF, sampleRate_, 38.0, 0.0, 0.5003));
        samplesPer100ms_ = std::max<uint32_t>(1u, static_cast<uint32_t>(std::llround(sampleRate_ * 0.1)));
        reset();
    }

    void reset() noexcept {
        resetTail();
        normGainLin_ = 1.0;
        blockEnergy_.fill(0.0);
        blockIdx_ = 0u;
        blockCount_ = 0u;
        accumPower_ = 0.0;
        accumSamples_ = 0u;
        gatedPowerSum_ = 0.0;
        gatedBlockCount_ = 0u;
        momentaryLufs_ = -70.0;
        shortTermLufs_ = -70.0;
        integratedLufs_ = -70.0;
        lastGrDb_ = 0.0;
        lastTruePeakDbfs_ = -120.0;
    }

    /* Clears limiter/K-weight filter delay state and peak-hold window while keeping LUFS history. */
    void resetTail() noexcept {
        kWeightShelf_.reset();
        kWeightHpf_.reset();
        lookL_.fill(0.0);
        lookR_.fill(0.0);
        lookPos_ = 0u;
        histL_.fill(0.0);
        histR_.fill(0.0);
        dequePos_.fill(0u);
        dequeVal_.fill(0.0);
        dequeHead_ = 0u;
        dequeTail_ = 0u;
        dequeCount_ = 0u;
        lastTruePeakDbfs_ = -120.0;
        lastGrDb_ = 0.0;
        sampleCounter_ = 0u;
        limiterEnv_ = 1.0;
        lastGrDb_ = 0.0;
    }

    void updateParams(const EqCoreParams& params) noexcept {
        normEnabled_ = (params.loudness_norm_enabled != 0);
        targetLufs_ = clampDouble(params.target_lufs, -24.0, -6.0);
        limiterEnabled_ = (params.true_peak_limiter_enabled != 0);
        ceilingDbfs_ = clampDouble(params.limiter_ceiling_dbfs, -6.0, -0.05);
        ceilingLin_ = dbToLinear(ceilingDbfs_);
        const double relSec = clampDouble(params.limiter_release_ms, 10.0, 500.0) * 0.001;
        releaseCoeff_ = std::exp(-1.0 / (relSec * sampleRate_));
        normSlewAlpha_ = 1.0 - std::exp(-1.0 / (0.8 * sampleRate_));
    }

    int32_t latencySamples() const noexcept {
        return limiterEnabled_ ? static_cast<int32_t>(kLookaheadSize) : 0;
    }

    double momentaryLufs() const noexcept { return momentaryLufs_; }
    double shortTermLufs() const noexcept { return shortTermLufs_; }
    double integratedLufs() const noexcept { return integratedLufs_; }
    double lastLimiterGrDb() const noexcept { return lastGrDb_; }
    double lastTruePeakDbfs() const noexcept { return lastTruePeakDbfs_; }

    void processBlock(double* left, double* right, uint32_t frames) noexcept {
        if (frames == 0u) {
            return;
        }

        double blockPeakOut = 0.0;
        double minLimiterGain = 1.0;

        for (uint32_t i = 0; i < frames; ++i) {
            double l = left[i];
            double r = right[i];

            // 1. ITU-R BS.1770-4 K-weighted loudness measurement
            const SimdDouble2 kw = kWeightHpf_.processStereo(kWeightShelf_.processStereo(SimdDouble2(l, r)));
            accumPower_ += kw.left() * kw.left() + kw.right() * kw.right();
            ++accumSamples_;
            if (accumSamples_ >= samplesPer100ms_) {
                const double meanPower = accumPower_ / static_cast<double>(accumSamples_);
                blockEnergy_[blockIdx_] = meanPower;
                blockIdx_ = (blockIdx_ + 1u) % kLufsBlocks3s;
                if (blockCount_ < kLufsBlocks3s) {
                    ++blockCount_;
                }
                accumPower_ = 0.0;
                accumSamples_ = 0u;
                updateLufsStats(meanPower);
            }

            // 2. Smooth -14 LUFS loudness normalizer
            if (normEnabled_) {
                double desiredGain = 1.0;
                if (shortTermLufs_ > -55.0) {
                    const double deltaDb = clampDouble(targetLufs_ - shortTermLufs_, -12.0, 12.0);
                    desiredGain = dbToLinear(deltaDb);
                }
                normGainLin_ += normSlewAlpha_ * (desiredGain - normGainLin_);
                l *= normGainLin_;
                r *= normGainLin_;
            } else {
                normGainLin_ = 1.0;
            }

            // 3. 4x Oversampled True-Peak Brickwall Lookahead Limiter with sliding-window peak-hold deque
            if (limiterEnabled_) {
                const double tp = estimateTruePeak4x(l, r);
                const double samplePeak = std::max(std::fabs(l), std::fabs(r));
                const double rawPeak = std::max(tp, samplePeak);
                const double peak = (std::isfinite(rawPeak) && rawPeak > 0.0) ? rawPeak : 0.0;

                // Maintain monotonic decreasing deque of peak magnitudes across [t - kLookaheadSize .. t]
                const uint64_t t = sampleCounter_++;
                while (dequeCount_ > 0u && (t - dequePos_[dequeHead_]) > kLookaheadSize) {
                    dequeHead_ = (dequeHead_ + 1u) & kDequeMask;
                    --dequeCount_;
                }
                while (dequeCount_ > 0u && dequeVal_[(dequeTail_ + kDequeCap - 1u) & kDequeMask] <= peak) {
                    dequeTail_ = (dequeTail_ + kDequeCap - 1u) & kDequeMask;
                    --dequeCount_;
                }
                dequePos_[dequeTail_] = t;
                dequeVal_[dequeTail_] = peak;
                dequeTail_ = (dequeTail_ + 1u) & kDequeMask;
                ++dequeCount_;

                const double windowPeak = dequeVal_[dequeHead_];
                const double reqGain = (windowPeak > ceilingLin_) ? (ceilingLin_ / windowPeak) : 1.0;
                if (reqGain < limiterEnv_) {
                    limiterEnv_ = reqGain; // Instantaneous brickwall attack held over full lookahead window
                } else {
                    limiterEnv_ = releaseCoeff_ * limiterEnv_ + (1.0 - releaseCoeff_) * reqGain;
                }

                const double delL = lookL_[lookPos_];
                const double delR = lookR_[lookPos_];
                lookL_[lookPos_] = l;
                lookR_[lookPos_] = r;
                lookPos_ = (lookPos_ + 1u) & kLookaheadMask;

                double g = limiterEnv_;
                const double delayedPeak = std::max(std::fabs(delL), std::fabs(delR));
                if (delayedPeak * g > ceilingLin_) {
                    g = ceilingLin_ / delayedPeak;
                }
                if (g < minLimiterGain) {
                    minLimiterGain = g;
                }

                l = clampDouble(delL * g, -ceilingLin_, ceilingLin_);
                r = clampDouble(delR * g, -ceilingLin_, ceilingLin_);

                // Measure post-limiter true peak
                const double outPeak = std::max(std::fabs(l), std::fabs(r));
                if (outPeak > blockPeakOut) {
                    blockPeakOut = outPeak;
                }
            } else {
                const double outPeak = std::max(std::fabs(l), std::fabs(r));
                if (outPeak > blockPeakOut) {
                    blockPeakOut = outPeak;
                }
            }

            left[i] = sanitizeSample(l);
            right[i] = sanitizeSample(r);
        }

        lastGrDb_ = limiterEnabled_ ? std::min(0.0, linearToDb(minLimiterGain)) : 0.0;
        lastTruePeakDbfs_ = linearToDb(blockPeakOut);
    }

private:
    void updateLufsStats(double latestBlockPower) noexcept {
        // Momentary (last 4 blocks = 400 ms)
        const uint32_t mCount = std::min(blockCount_, 4u);
        double mSum = 0.0;
        for (uint32_t k = 0; k < mCount; ++k) {
            const uint32_t idx = (blockIdx_ + kLufsBlocks3s - 1u - k) % kLufsBlocks3s;
            mSum += blockEnergy_[idx];
        }
        const double mPower = mSum / static_cast<double>(std::max(1u, mCount));
        momentaryLufs_ = (mPower > 1.0e-12) ? (-0.691 + 10.0 * std::log10(mPower)) : -70.0;

        // Short-term (last 30 blocks = 3.0 s)
        double sSum = 0.0;
        for (uint32_t k = 0; k < blockCount_; ++k) {
            sSum += blockEnergy_[k];
        }
        const double sPower = sSum / static_cast<double>(std::max(1u, blockCount_));
        shortTermLufs_ = (sPower > 1.0e-12) ? (-0.691 + 10.0 * std::log10(sPower)) : -70.0;

        // Absolute-gated integrated LUFS (> -70 LUFS)
        const double instLufs = (latestBlockPower > 1.0e-12) ? (-0.691 + 10.0 * std::log10(latestBlockPower)) : -120.0;
        if (instLufs > -70.0) {
            gatedPowerSum_ += latestBlockPower;
            ++gatedBlockCount_;
            const double intPower = gatedPowerSum_ / static_cast<double>(gatedBlockCount_);
            integratedLufs_ = -0.691 + 10.0 * std::log10(std::max(intPower, 1.0e-12));
        }
    }

    static inline double catmullRomPeak4x(double y0, double y1, double y2, double y3) noexcept {
        double peak = std::max(std::fabs(y1), std::fabs(y2));
        const double a0 = -0.5 * y0 + 1.5 * y1 - 1.5 * y2 + 0.5 * y3;
        const double a1 = y0 - 2.5 * y1 + 2.0 * y2 - 0.5 * y3;
        const double a2 = -0.5 * y0 + 0.5 * y2;
        const double a3 = y1;
        constexpr double kFracs[3] = {0.25, 0.50, 0.75};
        for (double t : kFracs) {
            const double val = ((a0 * t + a1) * t + a2) * t + a3;
            const double absVal = std::fabs(val);
            if (absVal > peak) {
                peak = absVal;
            }
        }
        return peak;
    }

    inline double estimateTruePeak4x(double l, double r) noexcept {
        const double peakL = catmullRomPeak4x(histL_[0], histL_[1], histL_[2], l);
        const double peakR = catmullRomPeak4x(histR_[0], histR_[1], histR_[2], r);
        histL_[0] = histL_[1];
        histL_[1] = histL_[2];
        histL_[2] = l;
        histR_[0] = histR_[1];
        histR_[1] = histR_[2];
        histR_[2] = r;
        return std::max(peakL, peakR);
    }

    double sampleRate_ = 48000.0;
    bool normEnabled_ = false;
    double targetLufs_ = -14.0;
    bool limiterEnabled_ = true;
    double ceilingDbfs_ = -0.5;
    double ceilingLin_ = 0.9440608762859234;
    double releaseCoeff_ = 0.9996;
    double normSlewAlpha_ = 0.000026;

    StereoBiquadD kWeightShelf_{};
    StereoBiquadD kWeightHpf_{};
    uint32_t samplesPer100ms_ = 4800u;

    static constexpr uint32_t kDequeCap = kLookaheadSize * 2u;
    static constexpr uint32_t kDequeMask = kDequeCap - 1u;

    std::array<double, kLookaheadSize> lookL_{};
    std::array<double, kLookaheadSize> lookR_{};
    uint32_t lookPos_ = 0u;
    std::array<double, 3> histL_{};
    std::array<double, 3> histR_{};
    std::array<uint64_t, kDequeCap> dequePos_{};
    std::array<double, kDequeCap> dequeVal_{};
    uint32_t dequeHead_ = 0u;
    uint32_t dequeTail_ = 0u;
    uint32_t dequeCount_ = 0u;
    uint64_t sampleCounter_ = 0u;

    double limiterEnv_ = 1.0;
    double normGainLin_ = 1.0;

    std::array<double, kLufsBlocks3s> blockEnergy_{};
    uint32_t blockIdx_ = 0u;
    uint32_t blockCount_ = 0u;
    double accumPower_ = 0.0;
    uint32_t accumSamples_ = 0u;
    double gatedPowerSum_ = 0.0;
    uint32_t gatedBlockCount_ = 0u;

    double momentaryLufs_ = -70.0;
    double shortTermLufs_ = -70.0;
    double integratedLufs_ = -70.0;
    double lastGrDb_ = 0.0;
    double lastTruePeakDbfs_ = -120.0;
};

} // namespace equiliser::core

#endif /* EQUILISER_CORE_DYNAMICS_AND_COLOR_HPP */
