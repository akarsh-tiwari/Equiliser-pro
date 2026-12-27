#include "equiliser_core.h"

#include <chrono>
#include <cmath>
#include <cstdint>
#include <cstdio>
#include <cstring>
#include <string>
#include <vector>

namespace {

constexpr double kPi = 3.1415926535897932384626433832795;
constexpr double kSampleRate = 48000.0;
constexpr double kIsoFreqs[EQ_CORE_ISO_BAND_COUNT] = {
    31.5, 63.0, 125.0, 250.0, 500.0, 1000.0, 2000.0, 4000.0, 8000.0, 16000.0
};

struct QaMetrics {
    double thdn_unity_db = 0.0;
    double thdn_eq_boost_db = 0.0;
    double max_freq_resp_error_db = 0.0;
    int32_t min_phase_latency_samples = -1;
    double min_phase_latency_ms = 0.0;
    double avg_block_128_ms = 0.0;
    double realtime_cpu_pct = 0.0;
    double active_block_256_us = 0.0;
    double silence_gate_idle_256_us = 0.0;
    double silence_gate_speedup = 0.0;
    bool silence_gate_entered = false;
    bool silence_gate_woke_cleanly = false;
};

// Measures THD+N in dB for a coherent sine wave at `bin_index` over `n_fft` steady-state samples.
// Because `freq = bin_index * sample_rate / n_fft` is bin-centered, spectral leakage is zero
// and the residual outside the fundamental bin equals exact harmonic distortion + noise.
double measure_coherent_thdn_db(
    EqCoreHandle* core,
    uint32_t bin_index,
    uint32_t n_fft,
    uint32_t warmup_samples,
    double amplitude
) {
    const double freq_hz = static_cast<double>(bin_index) * kSampleRate / static_cast<double>(n_fft);
    const uint32_t total_samples = warmup_samples + n_fft;
    std::vector<double> left(total_samples, 0.0);
    std::vector<double> right(total_samples, 0.0);

    for (uint32_t i = 0; i < total_samples; ++i) {
        const double phase = 2.0 * kPi * freq_hz * static_cast<double>(i) / kSampleRate;
        const double s = amplitude * std::sin(phase);
        left[i] = s;
        right[i] = s;
    }

    const uint32_t block = 256;
    for (uint32_t offset = 0; offset < total_samples; offset += block) {
        const uint32_t count = (offset + block <= total_samples) ? block : (total_samples - offset);
        eq_core_process_planar_f64(core, left.data() + offset, right.data() + offset, count);
    }

    // Remove DC mean and project onto exact coherent fundamental (cos & sin basis)
    double mean = 0.0;
    for (uint32_t i = 0; i < n_fft; ++i) {
        mean += left[warmup_samples + i];
    }
    mean /= static_cast<double>(n_fft);

    double re = 0.0;
    double im = 0.0;
    double total_power = 0.0;
    const double inv_n = 1.0 / static_cast<double>(n_fft);
    for (uint32_t i = 0; i < n_fft; ++i) {
        const double x = left[warmup_samples + i] - mean;
        total_power += x * x;
        const double angle = 2.0 * kPi * static_cast<double>(bin_index) * static_cast<double>(i) * inv_n;
        re += x * std::cos(angle);
        im += x * std::sin(angle);
    }

    // Fundamental signal power (sum of squared samples of the best-fit coherent sinusoid)
    const double fundamental_power = 2.0 * (re * re + im * im) * inv_n;
    double residual_power = total_power - fundamental_power;
    if (residual_power < 1e-24) {
        residual_power = 1e-24;
    }
    if (fundamental_power <= 1e-24) {
        return 0.0;
    }
    return 10.0 * std::log10(residual_power / fundamental_power);
}

// Measures steady-state gain (in dB) of the core at a given frequency using coherent quadrature demodulation.
double measure_steady_state_gain_db(EqCoreHandle* core, double freq_hz) {
    const uint32_t warmup = (freq_hz < 100.0) ? 16384u : 4096u;
    const uint32_t measure = (freq_hz < 100.0) ? 8192u : 4096u;
    const uint32_t total = warmup + measure;
    const double amp = 0.25; // -12 dBFS (well below limiter threshold)

    std::vector<double> left(total, 0.0);
    std::vector<double> right(total, 0.0);
    for (uint32_t i = 0; i < total; ++i) {
        const double s = amp * std::sin(2.0 * kPi * freq_hz * static_cast<double>(i) / kSampleRate);
        left[i] = s;
        right[i] = s;
    }

    const uint32_t block = 256;
    for (uint32_t offset = 0; offset < total; offset += block) {
        const uint32_t count = (offset + block <= total) ? block : (total - offset);
        eq_core_process_planar_f64(core, left.data() + offset, right.data() + offset, count);
    }

    // Measure output RMS vs input RMS on exact integer number of cycles to eliminate window ripple
    const double cycles = std::floor(freq_hz * static_cast<double>(measure) / kSampleRate);
    const uint32_t eval_samples = (cycles >= 2.0)
        ? static_cast<uint32_t>(std::llround(cycles * kSampleRate / freq_hz))
        : measure;
    const uint32_t clamped_eval = (eval_samples > 0 && eval_samples <= measure) ? eval_samples : measure;

    double out_sq = 0.0;
    double in_sq = 0.0;
    for (uint32_t i = 0; i < clamped_eval; ++i) {
        const double s_in = amp * std::sin(2.0 * kPi * freq_hz * static_cast<double>(warmup + i) / kSampleRate);
        const double s_out = left[warmup + i];
        in_sq += s_in * s_in;
        out_sq += s_out * s_out;
    }
    if (in_sq <= 1e-24 || out_sq <= 1e-24) {
        return -120.0;
    }
    return 10.0 * std::log10(out_sq / in_sq);
}

bool run_thdn_benchmark(QaMetrics& out) {
    EqCoreHandle* core = eq_core_create(kSampleRate, 512);
    if (!core) return false;

    EqCoreParams params{};
    eq_core_default_params(&params);
    params.silence_gate_enabled = 0;
    params.auto_preamp_enabled = 0;
    params.true_peak_limiter_enabled = 1;
    params.limiter_ceiling_dbfs = -0.5;
    params.iso_eq_enabled = 1;
    eq_core_set_params(core, &params);

    // 1. Unity clean signal path: 1031.25 Hz (bin 88 of 4096 @ 48 kHz) at -6 dBFS
    const double amp_minus_6dbfs = std::pow(10.0, -6.0 / 20.0);
    out.thdn_unity_db = measure_coherent_thdn_db(core, 88, 4096, 4096, amp_minus_6dbfs);

    // 2. Active 10-band EQ (+6 dB at 1 kHz, -6 dB preamp so steady-state stays below limiter)
    eq_core_reset(core);
    params.preamp_db = -6.0;
    params.iso_gains_db[5] = 6.0; // 1 kHz
    eq_core_set_params(core, &params);
    out.thdn_eq_boost_db = measure_coherent_thdn_db(core, 88, 4096, 4096, amp_minus_6dbfs);

    eq_core_destroy(core);

    if (out.thdn_unity_db > -90.0) {
        std::fprintf(stderr, "FAIL THD+N unity regression: %.2f dB (limit <= -90.0 dB)\n", out.thdn_unity_db);
        return false;
    }
    if (out.thdn_eq_boost_db > -90.0) {
        std::fprintf(stderr, "FAIL THD+N EQ boost regression: %.2f dB (limit <= -90.0 dB)\n", out.thdn_eq_boost_db);
        return false;
    }
    std::printf("PASS QA THD+N: unity=%.2f dB, active_eq=%.2f dB (spec <= -90.0 dB)\n",
                out.thdn_unity_db, out.thdn_eq_boost_db);
    return true;
}

bool run_frequency_response_benchmark(QaMetrics& out) {
    EqCoreHandle* core = eq_core_create(kSampleRate, 512);
    if (!core) return false;

    double max_err = 0.0;
    for (int band = 0; band < EQ_CORE_ISO_BAND_COUNT; ++band) {
        const double target_gain = (band % 2 == 0) ? 6.0 : -6.0;
        EqCoreParams params{};
        eq_core_default_params(&params);
        params.silence_gate_enabled = 0;
        params.auto_preamp_enabled = 0;
        params.true_peak_limiter_enabled = 0;
        params.iso_eq_enabled = 1;
        params.iso_gains_db[band] = target_gain;

        eq_core_reset(core);
        eq_core_set_params(core, &params);

        const double measured_db = measure_steady_state_gain_db(core, kIsoFreqs[band]);
        const double err = std::fabs(measured_db - target_gain);
        if (err > max_err) {
            max_err = err;
        }
        if (err > 0.35) {
            std::fprintf(stderr, "FAIL QA Freq Response band %d (%.1f Hz): target=%.2f dB measured=%.2f dB err=%.3f dB\n",
                         band, kIsoFreqs[band], target_gain, measured_db, err);
            eq_core_destroy(core);
            return false;
        }
    }

    eq_core_destroy(core);
    out.max_freq_resp_error_db = max_err;
    std::printf("PASS QA Frequency Response (10 ISO bands): max_error=%.4f dB (spec <= 0.35 dB)\n",
                out.max_freq_resp_error_db);
    return true;
}

bool run_latency_and_cpu_benchmark(QaMetrics& out) {
    EqCoreHandle* core = eq_core_create(kSampleRate, 512);
    if (!core) return false;

    EqCoreParams params{};
    eq_core_default_params(&params);
    params.silence_gate_enabled = 0;
    params.phase_mode = EQ_PHASE_MINIMUM;
    params.iso_eq_enabled = 1;
    params.iso_gains_db[0] = 3.0;
    params.iso_gains_db[5] = -1.5;
    params.iso_gains_db[8] = 2.5;
    params.pro_peq_enabled = 1;
    params.pro_peq_band_count = 2;
    params.pro_peq_bands[0] = {1, EQ_FILTER_PEAK, 220.0, -2.0, 1.8};
    params.pro_peq_bands[1] = {1, EQ_FILTER_HIGH_SHELF, 9500.0, 1.5, 0.707};
    params.true_peak_limiter_enabled = 1;
    eq_core_set_params(core, &params);

    constexpr uint32_t kBlock = 128; // 2.667 ms audio period @ 48 kHz
    constexpr uint32_t kBlocks = 375; // 1.000 s of stereo audio
    std::vector<float> left(kBlock, 0.0f);
    std::vector<float> right(kBlock, 0.0f);
    for (uint32_t i = 0; i < kBlock; ++i) {
        const float s = static_cast<float>(0.35 * std::sin(2.0 * kPi * 440.0 * static_cast<double>(i) / kSampleRate));
        left[i] = s;
        right[i] = -s;
    }

    // Warm up caches
    for (int w = 0; w < 16; ++w) {
        eq_core_process_planar_f32(core, left.data(), right.data(), kBlock);
    }

    std::vector<float> work_l = left;
    std::vector<float> work_r = right;
    const auto t0 = std::chrono::steady_clock::now();
    for (uint32_t b = 0; b < kBlocks; ++b) {
        std::memcpy(work_l.data(), left.data(), kBlock * sizeof(float));
        std::memcpy(work_r.data(), right.data(), kBlock * sizeof(float));
        eq_core_process_planar_f32(core, work_l.data(), work_r.data(), kBlock);
    }
    const auto t1 = std::chrono::steady_clock::now();

    EqCoreTelemetry telem{};
    eq_core_get_telemetry(core, &telem);
    eq_core_destroy(core);

    const double elapsed_ms = std::chrono::duration<double, std::milli>(t1 - t0).count();
    const double audio_duration_ms = (static_cast<double>(kBlock) * static_cast<double>(kBlocks) / kSampleRate) * 1000.0;
    out.min_phase_latency_samples = telem.latency_samples;
    out.min_phase_latency_ms = (static_cast<double>(telem.latency_samples) / kSampleRate) * 1000.0;
    out.avg_block_128_ms = elapsed_ms / static_cast<double>(kBlocks);
    out.realtime_cpu_pct = (elapsed_ms / audio_duration_ms) * 100.0;

    if (out.min_phase_latency_ms > 5.0) {
        std::fprintf(stderr, "FAIL QA Latency: %.3f ms (limit <= 5.0 ms)\n", out.min_phase_latency_ms);
        return false;
    }
    // Generous CI threshold (25% real-time) to avoid flaky failures on shared virtualized runners
    // while catching algorithmic performance regressions immediately.
    if (out.realtime_cpu_pct > 25.0) {
        std::fprintf(stderr, "FAIL QA Real-time CPU budget: %.2f%% (limit <= 25.0%%)\n", out.realtime_cpu_pct);
        return false;
    }
    std::printf("PASS QA Latency & RT Budget: algo_latency=%d samples (%.3f ms), avg_128f_block=%.4f ms, rt_cpu=%.2f%%\n",
                out.min_phase_latency_samples, out.min_phase_latency_ms,
                out.avg_block_128_ms, out.realtime_cpu_pct);
    return true;
}

bool run_silence_gate_idle_cpu_benchmark(QaMetrics& out) {
    EqCoreHandle* core = eq_core_create(kSampleRate, 512);
    if (!core) return false;

    EqCoreParams params{};
    eq_core_default_params(&params);
    params.silence_gate_enabled = 1;
    params.silence_threshold_dbfs = -90.0;
    params.iso_eq_enabled = 1;
    params.iso_gains_db[1] = 4.0;
    params.iso_gains_db[6] = 2.5;
    params.multiband_enabled = 1;
    params.resonance_suppressor_enabled = 1;
    params.true_peak_limiter_enabled = 1;
    eq_core_set_params(core, &params);

    constexpr uint32_t kBlock = 256;
    std::vector<float> active_l(kBlock, 0.0f);
    std::vector<float> active_r(kBlock, 0.0f);
    for (uint32_t i = 0; i < kBlock; ++i) {
        const float s = static_cast<float>(0.3 * std::sin(2.0 * kPi * 1000.0 * static_cast<double>(i) / kSampleRate));
        active_l[i] = s;
        active_r[i] = s;
    }

    // 1. Measure active DSP time over 400 blocks
    std::vector<float> buf_l(kBlock, 0.0f);
    std::vector<float> buf_r(kBlock, 0.0f);
    const auto a0 = std::chrono::steady_clock::now();
    for (int i = 0; i < 400; ++i) {
        std::memcpy(buf_l.data(), active_l.data(), kBlock * sizeof(float));
        std::memcpy(buf_r.data(), active_r.data(), kBlock * sizeof(float));
        eq_core_process_planar_f32(core, buf_l.data(), buf_r.data(), kBlock);
    }
    const auto a1 = std::chrono::steady_clock::now();

    // 2. Feed > 650 ms of silence (125 * 256 = 32,000 samples > 24,000 samples / 500 ms)
    for (int i = 0; i < 125; ++i) {
        std::memset(buf_l.data(), 0, kBlock * sizeof(float));
        std::memset(buf_r.data(), 0, kBlock * sizeof(float));
        eq_core_process_planar_f32(core, buf_l.data(), buf_r.data(), kBlock);
    }

    EqCoreTelemetry silent_telem{};
    eq_core_get_telemetry(core, &silent_telem);
    out.silence_gate_entered = (silent_telem.silence_gate_active == 1);

    // 3. Measure silence-gated idle time over 400 silent blocks
    const auto s0 = std::chrono::steady_clock::now();
    for (int i = 0; i < 400; ++i) {
        std::memset(buf_l.data(), 0, kBlock * sizeof(float));
        std::memset(buf_r.data(), 0, kBlock * sizeof(float));
        eq_core_process_planar_f32(core, buf_l.data(), buf_r.data(), kBlock);
    }
    const auto s1 = std::chrono::steady_clock::now();

    // 4. Verify single-block wake on active signal
    std::memcpy(buf_l.data(), active_l.data(), kBlock * sizeof(float));
    std::memcpy(buf_r.data(), active_r.data(), kBlock * sizeof(float));
    eq_core_process_planar_f32(core, buf_l.data(), buf_r.data(), kBlock);
    EqCoreTelemetry wake_telem{};
    eq_core_get_telemetry(core, &wake_telem);
    out.silence_gate_woke_cleanly = (wake_telem.silence_gate_active == 0);

    eq_core_destroy(core);

    const double active_us = std::chrono::duration<double, std::micro>(a1 - a0).count() / 400.0;
    const double silent_us = std::chrono::duration<double, std::micro>(s1 - s0).count() / 400.0;
    out.active_block_256_us = active_us;
    out.silence_gate_idle_256_us = silent_us;
    out.silence_gate_speedup = (silent_us > 1e-6) ? (active_us / silent_us) : 100.0;

    if (!out.silence_gate_entered) {
        std::fprintf(stderr, "FAIL QA Silence-Gate: did not enter idle bypass after >500 ms silence\n");
        return false;
    }
    if (!out.silence_gate_woke_cleanly) {
        std::fprintf(stderr, "FAIL QA Silence-Gate: did not wake on first active audio block\n");
        return false;
    }
    if (out.silence_gate_speedup < 1.5) {
        std::fprintf(stderr, "FAIL QA Silence-Gate idle CPU speedup too low: %.2fx (active=%.2f us, idle=%.2f us)\n",
                     out.silence_gate_speedup, active_us, silent_us);
        return false;
    }
    std::printf("PASS QA Silence-Gate Idle CPU: active=%.2f us/blk, idle=%.2f us/blk (%.2fx faster), wake=1-block\n",
                active_us, silent_us, out.silence_gate_speedup);
    return true;
}

void write_json_report(const QaMetrics& m, const char* path) {
    char buf[1024];
    std::snprintf(
        buf,
        sizeof(buf),
        "{\n"
        "  \"version\": \"%s\",\n"
        "  \"sample_rate_hz\": %.1f,\n"
        "  \"thdn_unity_db\": %.3f,\n"
        "  \"thdn_eq_boost_db\": %.3f,\n"
        "  \"max_freq_response_error_db\": %.4f,\n"
        "  \"min_phase_latency_samples\": %d,\n"
        "  \"min_phase_latency_ms\": %.4f,\n"
        "  \"avg_block_128_ms\": %.5f,\n"
        "  \"realtime_cpu_pct\": %.3f,\n"
        "  \"active_block_256_us\": %.3f,\n"
        "  \"silence_gate_idle_256_us\": %.3f,\n"
        "  \"silence_gate_speedup\": %.2f,\n"
        "  \"silence_gate_entered\": %s,\n"
        "  \"silence_gate_woke_cleanly\": %s,\n"
        "  \"status\": \"PASS\"\n"
        "}\n",
        eq_core_version_string(),
        kSampleRate,
        m.thdn_unity_db,
        m.thdn_eq_boost_db,
        m.max_freq_resp_error_db,
        m.min_phase_latency_samples,
        m.min_phase_latency_ms,
        m.avg_block_128_ms,
        m.realtime_cpu_pct,
        m.active_block_256_us,
        m.silence_gate_idle_256_us,
        m.silence_gate_speedup,
        m.silence_gate_entered ? "true" : "false",
        m.silence_gate_woke_cleanly ? "true" : "false"
    );
    if (path && path[0] != '\0') {
        FILE* fp = std::fopen(path, "wb");
        if (fp) {
            std::fputs(buf, fp);
            std::fclose(fp);
        }
    }
    std::printf("%s", buf);
}

} // namespace

int main(int argc, char** argv) {
    const char* json_out_path = nullptr;
    for (int i = 1; i + 1 < argc; ++i) {
        if (std::strcmp(argv[i], "--json-out") == 0) {
            json_out_path = argv[i + 1];
        }
    }

    QaMetrics metrics{};
    if (!run_thdn_benchmark(metrics)) return 1;
    if (!run_frequency_response_benchmark(metrics)) return 1;
    if (!run_latency_and_cpu_benchmark(metrics)) return 1;
    if (!run_silence_gate_idle_cpu_benchmark(metrics)) return 1;

    write_json_report(metrics, json_out_path);
    return 0;
}
