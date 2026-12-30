#include "equiliser_core.h"

#include "convolver_and_spatial.hpp"
#include "dynamic_eq_and_suppressor.hpp"
#include "dynamics_and_color.hpp"
#include "ltas_match_eq.hpp"
#include "peq_and_ms.hpp"
#include "simd_math.hpp"

#include <algorithm>
#include <atomic>
#include <cmath>
#include <cstdint>
#include <cstring>
#include <new>
#include <vector>

namespace equiliser::core {

static constexpr const char* kVersionString = "1.1.2";

class EqCoreEngine {
public:
    EqCoreEngine(double sampleRate, uint32_t maxBlockSize) noexcept
        : sampleRate_(clampDouble(sampleRate, 8000.0, 384000.0)),
          chunkSize_(std::clamp(maxBlockSize, 64u, 4096u)) {
        workL_.assign(chunkSize_, 0.0);
        workR_.assign(chunkSize_, 0.0);

        const uint64_t srBits = doubleToBits(sampleRate_);
        configuredSampleRateBits_.store(srBits, std::memory_order_release);
        pendingSampleRateBits_.store(0u, std::memory_order_release);
        pendingLtasSampleRateBits_.store(0u, std::memory_order_release);
        pendingReset_.store(false, std::memory_order_release);

        EqCoreParams defaults{};
        fillDefaultParams(defaults);
        activeParams_ = defaults;
        paramsBuffer_.initAll(defaults);

        EqCoreTelemetry initTel{};
        initTel.input_rms_dbfs = -120.0;
        initTel.output_rms_dbfs = -120.0;
        initTel.output_true_peak_dbfs = -120.0;
        initTel.momentary_lufs = -70.0;
        initTel.short_term_lufs = -70.0;
        initTel.integrated_lufs = -70.0;
        initTel.sample_rate = sampleRate_;
        telemetryBuffer_.initAll(initTel);

        prepareAllAudioModules();
        ltas_.prepare(sampleRate_);
        applyActiveParams();
    }

    static void fillDefaultParams(EqCoreParams& p) noexcept {
        std::memset(&p, 0, sizeof(EqCoreParams));
        p.bypassed = 0;
        p.silence_gate_enabled = 1;
        p.silence_threshold_dbfs = -90.0;
        p.preamp_db = 0.0;
        p.auto_preamp_enabled = 1;

        p.iso_eq_enabled = 1;
        p.pro_peq_enabled = 0;
        p.pro_peq_band_count = 0;
        p.phase_mode = EQ_PHASE_MINIMUM;

        p.dynamic_eq_enabled = 0;
        p.dynamic_eq_band_count = 0;
        p.resonance_suppressor_enabled = 0;
        p.resonance_depth = 0.0;
        p.resonance_sharpness = 0.5;
        p.resonance_sibilance_bias = 0.7;

        p.ms_eq_enabled = 0;
        p.stereo_width = 1.0;
        p.mono_bass_cutoff_hz = 0.0;

        p.convolver_enabled = 0;
        p.convolver_wet = 1.0;
        p.convolver_gain_db = 0.0;

        p.virtual_bass_enabled = 0;
        p.virtual_bass_amount = 0.0;
        p.virtual_bass_drive = 0.4;
        p.excursion_protection_enabled = 0;
        p.excursion_hpf_hz = 45.0;

        p.multiband_enabled = 0;
        p.multiband_count = 4;
        p.multiband_crossovers_hz[0] = 180.0;
        p.multiband_crossovers_hz[1] = 1200.0;
        p.multiband_crossovers_hz[2] = 4800.0;
        for (int b = 0; b < EQ_CORE_MULTIBAND_MAX_BANDS; ++b) {
            p.multiband_bands[b].enabled = 1;
            p.multiband_bands[b].threshold_db = -18.0;
            p.multiband_bands[b].ratio = 2.5;
            p.multiband_bands[b].attack_ms = 12.0;
            p.multiband_bands[b].release_ms = 120.0;
            p.multiband_bands[b].makeup_db = 0.0;
        }

        p.loudness_norm_enabled = 0;
        p.target_lufs = -14.0;
        p.true_peak_limiter_enabled = 1;
        p.limiter_ceiling_dbfs = -0.5;
        p.limiter_release_ms = 60.0;

        p.auto_loudness_enabled = 0;
        p.listening_volume_pct = 80.0;

        p.exciter_mode = EQ_EXCITER_CLEAN_DIGITAL;
        p.exciter_drive = 0.0;
        p.exciter_mix = 0.0;

        p.bs2b_enabled = 0;
        p.bs2b_cutoff_hz = 700.0;
        p.bs2b_feed_db = 4.5;
        p.hrtf_enabled = 0;
        p.hrtf_azimuth_deg = 0.0;
        p.hrtf_elevation_deg = 0.0;
        p.hrtf_wet = 1.0;
    }

    void setSampleRate(double sampleRate) noexcept {
        const double clamped = clampDouble(sampleRate, 8000.0, 384000.0);
        const uint64_t bits = doubleToBits(clamped);
        configuredSampleRateBits_.store(bits, std::memory_order_release);
        pendingSampleRateBits_.store(bits, std::memory_order_release);
        pendingLtasSampleRateBits_.store(bits, std::memory_order_release);
    }

    void reset() noexcept {
        pendingReset_.store(true, std::memory_order_release);
    }

    void publishParams(const EqCoreParams& params) noexcept {
        paramsBuffer_.publish(params);
    }

    EqCoreParams getParamsSnapshot() const noexcept {
        return paramsBuffer_.peekLatest();
    }

    EqCoreTelemetry getTelemetrySnapshot() const noexcept {
        return telemetryBuffer_.peekLatest();
    }

    void processPlanarF64(double* left, double* right, uint32_t frames) noexcept {
        if (!left || !right || frames == 0u) {
            return;
        }
        uint32_t offset = 0u;
        while (offset < frames) {
            const uint32_t chunk = std::min(chunkSize_, frames - offset);
            processDoubleChunk(left + offset, right + offset, chunk);
            offset += chunk;
        }
    }

    void processPlanarF32(float* left, float* right, uint32_t frames) noexcept {
        if (!left || !right || frames == 0u) {
            return;
        }
        uint32_t offset = 0u;
        while (offset < frames) {
            const uint32_t chunk = std::min(chunkSize_, frames - offset);
            for (uint32_t i = 0; i < chunk; ++i) {
                workL_[i] = sanitizeSample(static_cast<double>(left[offset + i]));
                workR_[i] = sanitizeSample(static_cast<double>(right[offset + i]));
            }
            processDoubleChunk(workL_.data(), workR_.data(), chunk);
            for (uint32_t i = 0; i < chunk; ++i) {
                left[offset + i] = static_cast<float>(sanitizeSample(workL_[i]));
                right[offset + i] = static_cast<float>(sanitizeSample(workR_[i]));
            }
            offset += chunk;
        }
    }

    void processInterleavedF32(float* interleaved, uint32_t frames) noexcept {
        if (!interleaved || frames == 0u) {
            return;
        }
        uint32_t offset = 0u;
        while (offset < frames) {
            const uint32_t chunk = std::min(chunkSize_, frames - offset);
            for (uint32_t i = 0; i < chunk; ++i) {
                const size_t idx = (static_cast<size_t>(offset) + static_cast<size_t>(i)) * 2u;
                workL_[i] = sanitizeSample(static_cast<double>(interleaved[idx]));
                workR_[i] = sanitizeSample(static_cast<double>(interleaved[idx + 1u]));
            }
            processDoubleChunk(workL_.data(), workR_.data(), chunk);
            for (uint32_t i = 0; i < chunk; ++i) {
                const size_t idx = (static_cast<size_t>(offset) + static_cast<size_t>(i)) * 2u;
                interleaved[idx] = static_cast<float>(sanitizeSample(workL_[i]));
                interleaved[idx + 1u] = static_cast<float>(sanitizeSample(workR_[i]));
            }
            offset += chunk;
        }
    }

    int32_t loadIrWav(const uint8_t* wavBytes, size_t wavSize) noexcept {
        const double targetSr = bitsToDouble(configuredSampleRateBits_.load(std::memory_order_acquire));
        return convolver_.loadIrWav(wavBytes, wavSize, targetSr);
    }

    int32_t loadIrPcm(const float* leftIr, const float* rightIr, uint32_t irFrames) noexcept {
        return convolver_.loadIrPcm(leftIr, rightIr, irFrames);
    }

    void clearIr() noexcept {
        convolver_.clearIr();
    }

    int32_t loadHrtfIr(const float* leftHrir, const float* rightHrir, uint32_t hrirFrames) noexcept {
        return spatial_.loadCustomHrir(leftHrir, rightHrir, hrirFrames);
    }

    void ltasBeginReference() noexcept {
        applyPendingLtasSampleRate();
        ltas_.beginReference();
    }
    void ltasFeedReference(const float* l, const float* r, uint32_t n) noexcept { ltas_.feedReference(l, r, n); }
    void ltasBeginTarget() noexcept {
        applyPendingLtasSampleRate();
        ltas_.beginTarget();
    }
    void ltasFeedTarget(const float* l, const float* r, uint32_t n) noexcept { ltas_.feedTarget(l, r, n); }
    int32_t ltasComputeMatchEq(double maxGainDb, EqCoreLtasMatchResult* out) const noexcept {
        return ltas_.computeMatchEq(maxGainDb, out);
    }

private:
    static uint64_t doubleToBits(double v) noexcept {
        uint64_t bits = 0u;
        std::memcpy(&bits, &v, sizeof(bits));
        return bits;
    }

    static double bitsToDouble(uint64_t bits) noexcept {
        double v = 0.0;
        std::memcpy(&v, &bits, sizeof(v));
        return v;
    }

    void applyPendingLtasSampleRate() noexcept {
        const uint64_t bits = pendingLtasSampleRateBits_.exchange(0u, std::memory_order_acq_rel);
        if (bits != 0u) {
            ltas_.prepare(bitsToDouble(bits));
        }
    }

    void prepareAllAudioModules() noexcept {
        silenceHoldSamples_ = static_cast<uint64_t>(std::llround(sampleRate_ * 0.500)); // 500 ms hold
        peq_.prepare(sampleRate_);
        dynamicEq_.prepare(sampleRate_);
        suppressor_.prepare(sampleRate_);
        midSide_.prepare(sampleRate_);
        virtualBass_.prepare(sampleRate_);
        multiband_.prepare(sampleRate_);
        autoLoudness_.prepare(sampleRate_);
        exciter_.prepare(sampleRate_);
        convolver_.prepare(sampleRate_);
        spatial_.prepare(sampleRate_);
        bs1770_.prepare(sampleRate_);
    }

    void resetAllAudioModules() noexcept {
        peq_.reset();
        dynamicEq_.reset();
        suppressor_.reset();
        midSide_.reset();
        virtualBass_.reset();
        multiband_.reset();
        autoLoudness_.reset();
        exciter_.reset();
        convolver_.reset();
        spatial_.reset();
        bs1770_.reset();
        silentSampleCount_ = 0u;
        silenceGateActive_ = false;
    }

    void drainAndResetTails() noexcept {
        peq_.reset();
        dynamicEq_.reset();
        suppressor_.reset();
        midSide_.reset();
        virtualBass_.reset();
        multiband_.reset();
        autoLoudness_.reset();
        exciter_.reset();
        convolver_.reset();
        spatial_.reset();
        bs1770_.resetTail();
    }

    void applyActiveParams() noexcept {
        peq_.updateParams(activeParams_);
        dynamicEq_.updateParams(activeParams_);
        suppressor_.updateParams(activeParams_);
        midSide_.updateParams(activeParams_);
        virtualBass_.updateParams(activeParams_);
        multiband_.updateParams(activeParams_);
        autoLoudness_.updateParams(activeParams_);
        exciter_.updateParams(activeParams_);
        convolver_.updateParams(activeParams_);
        spatial_.updateParams(activeParams_);
        bs1770_.updateParams(activeParams_);

        const double manualPreamp = clampDouble(activeParams_.preamp_db, -24.0, 24.0);
        double autoComp = 0.0;
        if (activeParams_.auto_preamp_enabled != 0) {
            const double peakBoost = peq_.computePeakBoostDb();
            if (peakBoost > 0.5) {
                autoComp = -std::min(peakBoost, 12.0);
            }
        }
        autoPreampAppliedDb_ = autoComp;
        masterPreampLin_ = dbToLinear(clampDouble(manualPreamp + autoComp, -24.0, 24.0));
        silenceThresholdLin_ = dbToLinear(clampDouble(activeParams_.silence_threshold_dbfs, -120.0, -40.0));
    }

    void processDoubleChunk(double* left, double* right, uint32_t frames) noexcept {
        // Apply control-thread reconfig/reset requests safely at the audio block boundary
        bool needsApply = paramsBuffer_.consumeLatest(activeParams_);
        const uint64_t pendingSrBits = pendingSampleRateBits_.exchange(0u, std::memory_order_acq_rel);
        if (pendingSrBits != 0u) {
            sampleRate_ = clampDouble(bitsToDouble(pendingSrBits), 8000.0, 384000.0);
            prepareAllAudioModules();
            silentSampleCount_ = 0u;
            silenceGateActive_ = false;
            needsApply = true;
        }
        if (needsApply) {
            applyActiveParams();
        }
        if (pendingReset_.exchange(false, std::memory_order_acq_rel)) {
            resetAllAudioModules();
        }

        // Compute input RMS & peak for silence gate and telemetry
        double inSumSq = 0.0;
        double inPeak = 0.0;
        for (uint32_t i = 0; i < frames; ++i) {
            const double l = sanitizeSample(left[i]);
            const double r = sanitizeSample(right[i]);
            left[i] = l;
            right[i] = r;
            inSumSq += 0.5 * (l * l + r * r);
            const double p = std::max(std::fabs(l), std::fabs(r));
            if (p > inPeak) {
                inPeak = p;
            }
        }
        const double inRms = std::sqrt(inSumSq / static_cast<double>(frames));

        if (activeParams_.bypassed != 0) {
            silenceGateActive_ = false;
            silentSampleCount_ = 0u;
            publishTelemetry(inRms, inRms);
            return;
        }

        // Zero-CPU Silence Gate: stay awake until BOTH input has been below threshold for >= 500 ms
        // AND the DSP output tail has drained below threshold. On entry, clear residual state/DC/denormals.
        // Wake instantaneously on the very first frame above threshold.
        if (activeParams_.silence_gate_enabled != 0) {
            if (silenceGateActive_) {
                if (inPeak <= silenceThresholdLin_) {
                    publishTelemetry(inRms, inRms);
                    return;
                }
                silenceGateActive_ = false;
                silentSampleCount_ = 0u;
            }
        } else {
            silentSampleCount_ = 0u;
            silenceGateActive_ = false;
        }

        // 1. Preamp + Auto-Preamp headroom gain (SIMD 64-bit)
        if (std::fabs(masterPreampLin_ - 1.0) > 1.0e-6) {
            const SimdDouble2 g = SimdDouble2::splat(masterPreampLin_);
            for (uint32_t i = 0; i < frames; ++i) {
                const SimdDouble2 out = SimdDouble2(left[i], right[i]) * g;
                left[i] = out.left();
                right[i] = out.right();
            }
        }

        // 2. Fletcher-Munson Adaptive Auto-Loudness
        autoLoudness_.processBlock(left, right, frames);

        // 3. True Parametric EQ (10 ISO + 16 Pro PEQ; Minimum-Phase or Linear-Phase FFT)
        peq_.processBlock(left, right, frames);

        // 4. Per-Band Dynamic EQ (FabFilter Pro-Q style)
        dynamicEq_.processBlock(left, right, frames);

        // 5. 24-Band Psychoacoustic Sibilance & Resonance Suppressor (Soothe2/Gullfoss style)
        suppressor_.processBlock(left, right, frames);

        // 6. Mid/Side Independent EQ + Phase-Safe Mono Sub-Bass Tightening
        midSide_.processBlock(left, right, frames);

        // 7. Psychoacoustic Sub-Harmonic Virtual Bass & Speaker Excursion Protection
        virtualBass_.processBlock(left, right, frames);

        // 8. 3/4-Band Linkwitz-Riley (LR4) Multiband Dynamic Compressor
        multiband_.processBlock(left, right, frames);

        // 9. Analog Console, Tape & Tube Harmonic Exciter (2x oversampled)
        exciter_.processBlock(left, right, frames);

        // 10. Partitioned FFT FIR Convolver (.wav IR engine)
        convolver_.processBlock(left, right, frames);

        // 11. BS2B Crossfeed & SOFA Binaural HRTF Engine
        spatial_.processBlock(left, right, frames);

        // 12. ITU-R BS.1770 -14 LUFS Loudness Normalizer + 4x True-Peak Brickwall Limiter
        bs1770_.processBlock(left, right, frames);

        // Output RMS & peak measurement (used for tail-aware silence gating)
        double outSumSq = 0.0;
        double outPeak = 0.0;
        for (uint32_t i = 0; i < frames; ++i) {
            const double l = sanitizeSample(left[i]);
            const double r = sanitizeSample(right[i]);
            left[i] = l;
            right[i] = r;
            outSumSq += 0.5 * (l * l + r * r);
            const double p = std::max(std::fabs(l), std::fabs(r));
            if (p > outPeak) {
                outPeak = p;
            }
        }
        const double outRms = std::sqrt(outSumSq / static_cast<double>(frames));

        if (activeParams_.silence_gate_enabled != 0) {
            if (inPeak <= silenceThresholdLin_) {
                silentSampleCount_ += frames;
                if (silentSampleCount_ >= silenceHoldSamples_ && outPeak <= silenceThresholdLin_) {
                    silenceGateActive_ = true;
                    drainAndResetTails();
                }
            } else {
                silentSampleCount_ = 0u;
                silenceGateActive_ = false;
            }
        }

        publishTelemetry(inRms, outRms);
    }

    void publishTelemetry(double inRms, double outRms) noexcept {
        EqCoreTelemetry tel{};
        tel.input_rms_dbfs = linearToDb(inRms);
        tel.output_rms_dbfs = linearToDb(outRms);
        tel.output_true_peak_dbfs = bs1770_.lastTruePeakDbfs();
        tel.momentary_lufs = bs1770_.momentaryLufs();
        tel.short_term_lufs = bs1770_.shortTermLufs();
        tel.integrated_lufs = bs1770_.integratedLufs();
        tel.limiter_gain_reduction_db = bs1770_.lastLimiterGrDb();
        tel.resonance_avg_reduction_db = suppressor_.lastAvgReductionDb();
        tel.auto_preamp_applied_db = autoPreampAppliedDb_;
        tel.silence_gate_active = silenceGateActive_ ? 1 : 0;
        tel.latency_samples = peq_.latencySamples() +
                              suppressor_.latencySamples() +
                              convolver_.latencySamples() +
                              bs1770_.latencySamples();
        tel.active_phase_mode = activeParams_.phase_mode;
        tel.sample_rate = sampleRate_;
        telemetryBuffer_.publish(tel);
    }

    double sampleRate_ = 48000.0;
    std::atomic<uint64_t> configuredSampleRateBits_{0u};
    std::atomic<uint64_t> pendingSampleRateBits_{0u};
    std::atomic<uint64_t> pendingLtasSampleRateBits_{0u};
    std::atomic<bool> pendingReset_{false};
    uint32_t chunkSize_ = 512u;
    double masterPreampLin_ = 1.0;
    double autoPreampAppliedDb_ = 0.0;
    double silenceThresholdLin_ = 3.16227766e-5; // -90 dBFS
    uint64_t silenceHoldSamples_ = 24000u;
    uint64_t silentSampleCount_ = 0u;
    bool silenceGateActive_ = false;

    std::vector<double> workL_;
    std::vector<double> workR_;

    TripleBuffer<EqCoreParams> paramsBuffer_{};
    TripleBuffer<EqCoreTelemetry> telemetryBuffer_{};
    EqCoreParams activeParams_{};

    ParametricEqProcessor peq_{};
    DynamicEqProcessor dynamicEq_{};
    ResonanceSuppressor24 suppressor_{};
    MidSideEqProcessor midSide_{};
    SubHarmonicVirtualBass virtualBass_{};
    MultibandCompressorLR4 multiband_{};
    FletcherMunsonLoudness autoLoudness_{};
    AnalogHarmonicExciter exciter_{};
    PartitionedFirConvolver convolver_{};
    Bs2bAndSofaHrtfProcessor spatial_{};
    Bs1770LoudnessAndLimiter bs1770_{};
    LtasMatchEqEngine ltas_{};
};

} // namespace equiliser::core

struct EqCoreHandle {
    equiliser::core::EqCoreEngine engine;
    EqCoreHandle(double sampleRate, uint32_t maxBlockSize) noexcept
        : engine(sampleRate, maxBlockSize) {}
};

extern "C" {

EQ_CORE_API const char* eq_core_version_string(void) {
    return equiliser::core::kVersionString;
}

EQ_CORE_API EqCoreHandle* eq_core_create(double sample_rate, uint32_t max_block_size) {
    if (!std::isfinite(sample_rate) || sample_rate < 8000.0 || sample_rate > 384000.0) {
        sample_rate = 48000.0;
    }
    if (max_block_size == 0u) {
        max_block_size = 512u;
    }
    return new (std::nothrow) EqCoreHandle(sample_rate, max_block_size);
}

EQ_CORE_API void eq_core_destroy(EqCoreHandle* handle) {
    delete handle;
}

EQ_CORE_API int32_t eq_core_reset(EqCoreHandle* handle) {
    if (!handle) {
        return EQ_CORE_ERR_INVALID_ARG;
    }
    handle->engine.reset();
    return EQ_CORE_OK;
}

EQ_CORE_API int32_t eq_core_set_sample_rate(EqCoreHandle* handle, double sample_rate) {
    if (!handle || !std::isfinite(sample_rate) || sample_rate < 8000.0 || sample_rate > 384000.0) {
        return EQ_CORE_ERR_INVALID_ARG;
    }
    handle->engine.setSampleRate(sample_rate);
    return EQ_CORE_OK;
}

EQ_CORE_API void eq_core_default_params(EqCoreParams* out_params) {
    if (!out_params) {
        return;
    }
    equiliser::core::EqCoreEngine::fillDefaultParams(*out_params);
}

EQ_CORE_API int32_t eq_core_set_params(EqCoreHandle* handle, const EqCoreParams* params) {
    if (!handle || !params) {
        return EQ_CORE_ERR_INVALID_ARG;
    }
    EqCoreParams clean = *params;
    auto fin = [](double v, double fallback) noexcept {
        return std::isfinite(v) ? v : fallback;
    };
    // Sanitize NaN/Inf to safe finite defaults; DSP stages enforce musical range clamps internally.
    clean.preamp_db = fin(clean.preamp_db, 0.0);
    for (int i = 0; i < EQ_CORE_ISO_BAND_COUNT; ++i) {
        clean.iso_gains_db[i] = fin(clean.iso_gains_db[i], 0.0);
    }
    clean.pro_peq_band_count = std::clamp(clean.pro_peq_band_count, 0, EQ_CORE_PRO_PEQ_MAX_BANDS);
    for (int i = 0; i < EQ_CORE_PRO_PEQ_MAX_BANDS; ++i) {
        clean.pro_peq_bands[i].frequency_hz = fin(clean.pro_peq_bands[i].frequency_hz, 1000.0);
        clean.pro_peq_bands[i].gain_db = fin(clean.pro_peq_bands[i].gain_db, 0.0);
        clean.pro_peq_bands[i].q = fin(clean.pro_peq_bands[i].q, 1.0);
    }
    clean.stereo_width = fin(clean.stereo_width, 1.0);
    clean.mono_bass_cutoff_hz = fin(clean.mono_bass_cutoff_hz, 0.0);
    clean.resonance_depth = fin(clean.resonance_depth, 0.0);
    clean.resonance_sharpness = fin(clean.resonance_sharpness, 0.5);
    clean.resonance_sibilance_bias = fin(clean.resonance_sibilance_bias, 0.5);
    clean.convolver_wet = fin(clean.convolver_wet, 0.0);
    clean.convolver_gain_db = fin(clean.convolver_gain_db, 0.0);
    clean.virtual_bass_amount = fin(clean.virtual_bass_amount, 0.0);
    clean.virtual_bass_drive = fin(clean.virtual_bass_drive, 2.0);
    clean.excursion_hpf_hz = fin(clean.excursion_hpf_hz, 35.0);
    clean.target_lufs = fin(clean.target_lufs, -14.0);
    clean.limiter_ceiling_dbfs = fin(clean.limiter_ceiling_dbfs, -0.5);
    clean.limiter_release_ms = fin(clean.limiter_release_ms, 80.0);
    clean.listening_volume_pct = fin(clean.listening_volume_pct, 100.0);
    clean.exciter_drive = fin(clean.exciter_drive, 0.0);
    clean.exciter_mix = fin(clean.exciter_mix, 0.0);
    clean.bs2b_cutoff_hz = fin(clean.bs2b_cutoff_hz, 700.0);
    clean.bs2b_feed_db = fin(clean.bs2b_feed_db, 4.5);
    clean.hrtf_azimuth_deg = fin(clean.hrtf_azimuth_deg, 0.0);
    clean.hrtf_elevation_deg = fin(clean.hrtf_elevation_deg, 0.0);
    clean.hrtf_wet = fin(clean.hrtf_wet, 1.0);
    clean.silence_threshold_dbfs = fin(clean.silence_threshold_dbfs, -90.0);
    handle->engine.publishParams(clean);
    return EQ_CORE_OK;
}

EQ_CORE_API int32_t eq_core_get_params(const EqCoreHandle* handle, EqCoreParams* out_params) {
    if (!handle || !out_params) {
        return EQ_CORE_ERR_INVALID_ARG;
    }
    *out_params = handle->engine.getParamsSnapshot();
    return EQ_CORE_OK;
}

EQ_CORE_API int32_t eq_core_process_planar_f32(
    EqCoreHandle* handle,
    float* left,
    float* right,
    uint32_t frame_count
) {
    if (!handle || !left || !right) {
        return EQ_CORE_ERR_INVALID_ARG;
    }
    handle->engine.processPlanarF32(left, right, frame_count);
    return EQ_CORE_OK;
}

EQ_CORE_API int32_t eq_core_process_planar_f64(
    EqCoreHandle* handle,
    double* left,
    double* right,
    uint32_t frame_count
) {
    if (!handle || !left || !right) {
        return EQ_CORE_ERR_INVALID_ARG;
    }
    handle->engine.processPlanarF64(left, right, frame_count);
    return EQ_CORE_OK;
}

EQ_CORE_API int32_t eq_core_process_interleaved_f32(
    EqCoreHandle* handle,
    float* interleaved_lr,
    uint32_t frame_count
) {
    if (!handle || !interleaved_lr) {
        return EQ_CORE_ERR_INVALID_ARG;
    }
    handle->engine.processInterleavedF32(interleaved_lr, frame_count);
    return EQ_CORE_OK;
}

EQ_CORE_API int32_t eq_core_get_telemetry(const EqCoreHandle* handle, EqCoreTelemetry* out_telemetry) {
    if (!handle || !out_telemetry) {
        return EQ_CORE_ERR_INVALID_ARG;
    }
    *out_telemetry = handle->engine.getTelemetrySnapshot();
    return EQ_CORE_OK;
}

EQ_CORE_API int32_t eq_core_load_ir_wav(
    EqCoreHandle* handle,
    const uint8_t* wav_bytes,
    size_t wav_size
) {
    if (!handle || !wav_bytes || wav_size == 0u) {
        return EQ_CORE_ERR_INVALID_ARG;
    }
    return handle->engine.loadIrWav(wav_bytes, wav_size);
}

EQ_CORE_API int32_t eq_core_load_ir_pcm(
    EqCoreHandle* handle,
    const float* left_ir,
    const float* right_ir,
    uint32_t ir_frames
) {
    if (!handle || !left_ir || ir_frames == 0u) {
        return EQ_CORE_ERR_INVALID_ARG;
    }
    return handle->engine.loadIrPcm(left_ir, right_ir, ir_frames);
}

EQ_CORE_API int32_t eq_core_clear_ir(EqCoreHandle* handle) {
    if (!handle) {
        return EQ_CORE_ERR_INVALID_ARG;
    }
    handle->engine.clearIr();
    return EQ_CORE_OK;
}

EQ_CORE_API int32_t eq_core_ltas_begin_reference(EqCoreHandle* handle) {
    if (!handle) {
        return EQ_CORE_ERR_INVALID_ARG;
    }
    handle->engine.ltasBeginReference();
    return EQ_CORE_OK;
}

EQ_CORE_API int32_t eq_core_ltas_feed_reference(
    EqCoreHandle* handle,
    const float* left,
    const float* right,
    uint32_t frame_count
) {
    if (!handle || !left) {
        return EQ_CORE_ERR_INVALID_ARG;
    }
    handle->engine.ltasFeedReference(left, right, frame_count);
    return EQ_CORE_OK;
}

EQ_CORE_API int32_t eq_core_ltas_begin_target(EqCoreHandle* handle) {
    if (!handle) {
        return EQ_CORE_ERR_INVALID_ARG;
    }
    handle->engine.ltasBeginTarget();
    return EQ_CORE_OK;
}

EQ_CORE_API int32_t eq_core_ltas_feed_target(
    EqCoreHandle* handle,
    const float* left,
    const float* right,
    uint32_t frame_count
) {
    if (!handle || !left) {
        return EQ_CORE_ERR_INVALID_ARG;
    }
    handle->engine.ltasFeedTarget(left, right, frame_count);
    return EQ_CORE_OK;
}

EQ_CORE_API int32_t eq_core_ltas_compute_match_eq(
    EqCoreHandle* handle,
    double max_gain_db,
    EqCoreLtasMatchResult* out_result
) {
    if (!handle || !out_result) {
        return EQ_CORE_ERR_INVALID_ARG;
    }
    return handle->engine.ltasComputeMatchEq(max_gain_db, out_result);
}

EQ_CORE_API int32_t eq_core_load_hrtf_ir(
    EqCoreHandle* handle,
    const float* left_hrir,
    const float* right_hrir,
    uint32_t hrir_frames
) {
    if (!handle || !left_hrir || hrir_frames == 0u) {
        return EQ_CORE_ERR_INVALID_ARG;
    }
    return handle->engine.loadHrtfIr(left_hrir, right_hrir, hrir_frames);
}

} // extern "C"
