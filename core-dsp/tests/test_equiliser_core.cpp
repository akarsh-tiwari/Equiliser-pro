#include "equiliser_core.h"

#include <algorithm>
#include <atomic>
#include <cmath>
#include <cstdint>
#include <cstdio>
#include <cstring>
#include <limits>
#include <string>
#include <thread>
#include <vector>

namespace {

constexpr double kPi = 3.14159265358979323846264338327950288;
constexpr double kSampleRate = 48000.0;

int g_failures = 0;

void expect(bool condition, const char* name, const char* detail = "") {
    if (!condition) {
        std::fprintf(stderr, "[FAIL] %s %s\n", name, detail);
        ++g_failures;
    } else {
        std::printf("[PASS] %s\n", name);
    }
}

bool allFinite(const std::vector<double>& l, const std::vector<double>& r) {
    for (size_t i = 0; i < l.size(); ++i) {
        if (!std::isfinite(l[i]) || !std::isfinite(r[i])) {
            return false;
        }
    }
    return true;
}

double rmsDb(const std::vector<double>& buf, size_t startSample) {
    double sumSq = 0.0;
    size_t cnt = 0;
    for (size_t i = startSample; i < buf.size(); ++i) {
        sumSq += buf[i] * buf[i];
        ++cnt;
    }
    const double rms = std::sqrt(sumSq / static_cast<double>(std::max<size_t>(1, cnt)));
    return 20.0 * std::log10(std::max(rms, 1.0e-12));
}

void generateSine(std::vector<double>& out, double freqHz, double amplitude, double sampleRate) {
    for (size_t i = 0; i < out.size(); ++i) {
        out[i] = amplitude * std::sin(2.0 * kPi * freqHz * static_cast<double>(i) / sampleRate);
    }
}

double goertzelMagnitude(const std::vector<double>& buf, size_t start, size_t len, double freqHz, double sampleRate) {
    const double w = 2.0 * kPi * freqHz / sampleRate;
    const double coeff = 2.0 * std::cos(w);
    double q1 = 0.0, q2 = 0.0;
    for (size_t n = 0; n < len; ++n) {
        const double win = 0.5 * (1.0 - std::cos(2.0 * kPi * static_cast<double>(n) / static_cast<double>(len - 1)));
        const double q0 = coeff * q1 - q2 + buf[start + n] * win;
        q2 = q1;
        q1 = q0;
    }
    const double magSq = std::max(0.0, q1 * q1 + q2 * q2 - q1 * q2 * coeff);
    return std::sqrt(magSq) / (static_cast<double>(len) * 0.25);
}

std::vector<uint8_t> buildStereoWav16(const std::vector<float>& left, const std::vector<float>& right, uint32_t sampleRate) {
    const uint32_t frames = static_cast<uint32_t>(left.size());
    const uint16_t channels = 2u;
    const uint16_t bits = 16u;
    const uint32_t dataBytes = frames * channels * (bits / 8u);
    const uint32_t riffSize = 36u + dataBytes;

    std::vector<uint8_t> wav(44u + dataBytes, 0u);
    auto writeU16 = [&](size_t off, uint16_t v) {
        wav[off] = static_cast<uint8_t>(v & 0xFFu);
        wav[off + 1] = static_cast<uint8_t>((v >> 8u) & 0xFFu);
    };
    auto writeU32 = [&](size_t off, uint32_t v) {
        wav[off] = static_cast<uint8_t>(v & 0xFFu);
        wav[off + 1] = static_cast<uint8_t>((v >> 8u) & 0xFFu);
        wav[off + 2] = static_cast<uint8_t>((v >> 16u) & 0xFFu);
        wav[off + 3] = static_cast<uint8_t>((v >> 24u) & 0xFFu);
    };

    std::memcpy(wav.data() + 0, "RIFF", 4);
    writeU32(4, riffSize);
    std::memcpy(wav.data() + 8, "WAVE", 4);
    std::memcpy(wav.data() + 12, "fmt ", 4);
    writeU32(16, 16u);
    writeU16(20, 1u); // PCM
    writeU16(22, channels);
    writeU32(24, sampleRate);
    writeU32(28, sampleRate * channels * (bits / 8u));
    writeU16(32, channels * (bits / 8u));
    writeU16(34, bits);
    std::memcpy(wav.data() + 36, "data", 4);
    writeU32(40, dataBytes);

    size_t pos = 44u;
    for (uint32_t i = 0; i < frames; ++i) {
        const int16_t l = static_cast<int16_t>(std::clamp(left[i] * 32767.0f, -32768.0f, 32767.0f));
        const int16_t r = static_cast<int16_t>(std::clamp(right[i] * 32767.0f, -32768.0f, 32767.0f));
        writeU16(pos, static_cast<uint16_t>(l));
        writeU16(pos + 2, static_cast<uint16_t>(r));
        pos += 4u;
    }
    return wav;
}

void testPeqMinAndLinearPhaseAccuracy() {
    auto testMode = [](EqCorePhaseMode mode, const char* label) {
        EqCoreHandle* h = eq_core_create(kSampleRate, 512u);
        EqCoreParams p{};
        eq_core_default_params(&p);
        p.auto_preamp_enabled = 0;
        p.true_peak_limiter_enabled = 0;
        p.iso_eq_enabled = 0;
        p.pro_peq_enabled = 1;
        p.pro_peq_band_count = 1;
        p.pro_peq_bands[0] = {1, EQ_FILTER_PEAK, 1000.0, 6.0, 1.41};
        p.phase_mode = static_cast<int32_t>(mode);
        eq_core_set_params(h, &p);

        const size_t total = 16384;
        std::vector<double> l(total), r(total);
        generateSine(l, 1000.0, 0.1, kSampleRate);
        r = l;
        const double inDb = rmsDb(l, 4096);

        eq_core_process_planar_f64(h, l.data(), r.data(), static_cast<uint32_t>(total));
        const double outDb = rmsDb(l, 4096);
        const double deltaDb = outDb - inDb;

        char msg[128];
        std::snprintf(msg, sizeof(msg), "(measured delta = %.3f dB, expected +6.00 dB)", deltaDb);
        expect(allFinite(l, r) && std::fabs(deltaDb - 6.0) < 0.35, label, msg);
        eq_core_destroy(h);
    };

    testMode(EQ_PHASE_MINIMUM, "PEQ Minimum-Phase +6.0 dB @ 1 kHz accuracy");
    testMode(EQ_PHASE_LINEAR_FFT, "PEQ Linear-Phase FFT +6.0 dB @ 1 kHz accuracy");
}

void testPeqParsersAndExport() {
    const char* apoText =
        "# Sample Equalizer APO / Peace EQ\n"
        "Preamp: -4.2 dB\n"
        "Filter 1: ON PK Fc 62 Hz Gain 3.5 dB Q 1.20\n"
        "Filter 2: ON LSC Fc 100 Hz Gain 2.0 dB Q 0.71\n"
        "Filter 3: ON PK Fc 4000 Hz Gain -2.5 dB BW Oct 0.5\n"
        "Filter 4: OFF HSC Fc 10000 Hz Gain 4.0 dB Q 0.71\n";

    EqCoreParsedPeq parsed{};
    const int32_t stApo = eq_core_parse_peq_text(apoText, std::strlen(apoText), EQ_FORMAT_APO, &parsed);
    expect(stApo == EQ_CORE_OK &&
           std::fabs(parsed.preamp_db - (-4.2)) < 1e-4 &&
           parsed.band_count == 4 &&
           parsed.bands[1].type == EQ_FILTER_LOW_SHELF &&
           parsed.bands[2].q > 2.5 &&
           parsed.bands[3].enabled == 0,
           "Equalizer APO & Peace EQ parser");

    const char* roonJson =
        "{\"preamp\": -3.0, \"bands\": ["
        "{\"type\": \"peak\", \"frequency\": 1000, \"gain\": 4.5, \"q\": 1.5, \"enabled\": true},"
        "{\"type\": \"high_shelf\", \"frequency\": 8000, \"gain\": 2.0, \"q\": 0.71, \"enabled\": true}"
        "]}";
    EqCoreParsedPeq roonParsed{};
    const int32_t stRoon = eq_core_parse_peq_text(roonJson, std::strlen(roonJson), EQ_FORMAT_ROON, &roonParsed);
    expect(stRoon == EQ_CORE_OK &&
           std::fabs(roonParsed.preamp_db - (-3.0)) < 1e-4 &&
           roonParsed.band_count == 2 &&
           roonParsed.bands[1].type == EQ_FILTER_HIGH_SHELF,
           "Roon JSON PEQ parser");

    EqCoreParams exportParams{};
    eq_core_default_params(&exportParams);
    exportParams.preamp_db = -3.0;
    exportParams.pro_peq_enabled = 1;
    exportParams.pro_peq_band_count = roonParsed.band_count;
    for (int i = 0; i < roonParsed.band_count; ++i) {
        exportParams.pro_peq_bands[i] = roonParsed.bands[i];
    }
    char buf[1024];
    size_t written = 0;
    const int32_t stExp = eq_core_export_apo_text(&exportParams, buf, sizeof(buf), &written);
    EqCoreParsedPeq roundTrip{};
    const int32_t stRt = eq_core_parse_peq_text(buf, written, EQ_FORMAT_APO, &roundTrip);
    expect(stExp == EQ_CORE_OK && stRt == EQ_CORE_OK && roundTrip.band_count == 2,
           "Equalizer APO export + re-parse round-trip");
}

void testDynamicEqAndResonanceSuppressor() {
    // Dynamic EQ: loud 2 kHz tone exceeds -24 dB threshold and gets cut
    EqCoreHandle* h = eq_core_create(kSampleRate, 512u);
    EqCoreParams p{};
    eq_core_default_params(&p);
    p.auto_preamp_enabled = 0;
    p.true_peak_limiter_enabled = 0;
    p.dynamic_eq_enabled = 1;
    p.dynamic_eq_band_count = 1;
    p.dynamic_eq_bands[0] = {1, 2000.0, 2.0, -24.0, 6.0, 12.0, 2.0, 60.0};
    eq_core_set_params(h, &p);

    std::vector<double> l(12288), r(12288);
    generateSine(l, 2000.0, 0.5, kSampleRate);
    r = l;
    const double inDb = rmsDb(l, 4096);
    eq_core_process_planar_f64(h, l.data(), r.data(), static_cast<uint32_t>(l.size()));
    const double outDb = rmsDb(l, 4096);
    expect(allFinite(l, r) && (outDb < inDb - 2.0), "Dynamic EQ compresses resonant 2 kHz overload");
    eq_core_destroy(h);

    // 24-Band Resonance Suppressor: detects harsh 5 kHz narrowband spike above broadband floor
    EqCoreHandle* h2 = eq_core_create(kSampleRate, 512u);
    EqCoreParams p2{};
    eq_core_default_params(&p2);
    p2.auto_preamp_enabled = 0;
    p2.true_peak_limiter_enabled = 0;
    p2.resonance_suppressor_enabled = 1;
    p2.resonance_depth = 1.0;
    p2.resonance_sharpness = 0.85;
    p2.resonance_sibilance_bias = 1.0;
    eq_core_set_params(h2, &p2);

    std::vector<double> sl(16384), sr(16384);
    uint32_t rng = 0x12345678u;
    for (size_t i = 0; i < sl.size(); ++i) {
        rng = rng * 1664525u + 1013904223u;
        const double noise = (static_cast<double>(rng & 0xFFFFu) / 32768.0 - 1.0) * 0.03;
        const double harsh = 0.35 * std::sin(2.0 * kPi * 5200.0 * static_cast<double>(i) / kSampleRate);
        sl[i] = noise + harsh;
        sr[i] = sl[i];
    }
    const double pre5k = goertzelMagnitude(sl, 8192, 4096, 5200.0, kSampleRate);
    eq_core_process_planar_f64(h2, sl.data(), sr.data(), static_cast<uint32_t>(sl.size()));
    const double post5k = goertzelMagnitude(sl, 8192, 4096, 5200.0, kSampleRate);
    expect(allFinite(sl, sr) && (post5k < pre5k * 0.82), "24-Band Resonance Suppressor dips harsh 5.2 kHz spike");
    eq_core_destroy(h2);
}

void testMidSideAndMonoBass() {
    EqCoreHandle* h = eq_core_create(kSampleRate, 512u);
    EqCoreParams p{};
    eq_core_default_params(&p);
    p.auto_preamp_enabled = 0;
    p.true_peak_limiter_enabled = 0;
    p.ms_eq_enabled = 1;
    p.stereo_width = 1.0;
    p.mono_bass_cutoff_hz = 140.0;
    eq_core_set_params(h, &p);

    // Pure anti-phase 40 Hz (100% Side) should be heavily attenuated by mono sub-bass HPF
    std::vector<double> l(16384), r(16384);
    generateSine(l, 40.0, 0.4, kSampleRate);
    for (size_t i = 0; i < r.size(); ++i) {
        r[i] = -l[i];
    }
    const double preDb = rmsDb(l, 6000);
    eq_core_process_planar_f64(h, l.data(), r.data(), static_cast<uint32_t>(l.size()));
    const double postDb = rmsDb(l, 6000);
    expect(allFinite(l, r) && (postDb < preDb - 18.0), "Mid/Side Mono Sub-Bass tightens 40 Hz side channel > 18 dB");
    eq_core_destroy(h);
}

void testFirConvolverWavLoader() {
    EqCoreHandle* h = eq_core_create(kSampleRate, 512u);
    EqCoreParams p{};
    eq_core_default_params(&p);
    p.auto_preamp_enabled = 0;
    p.true_peak_limiter_enabled = 0;
    p.convolver_enabled = 1;
    p.convolver_wet = 1.0;
    p.convolver_gain_db = 0.0;
    eq_core_set_params(h, &p);

    // Build a WAV IR containing a clean 0.5x Dirac impulse at sample 10
    std::vector<float> irL(512, 0.0f);
    std::vector<float> irR(512, 0.0f);
    irL[10] = 0.5f;
    irR[10] = 0.5f;
    const auto wav = buildStereoWav16(irL, irR, 48000u);
    const int32_t st = eq_core_load_ir_wav(h, wav.data(), wav.size());

    std::vector<double> l(4096, 0.0), r(4096, 0.0);
    l[0] = 0.8;
    r[0] = 0.8;
    eq_core_process_planar_f64(h, l.data(), r.data(), static_cast<uint32_t>(l.size()));

    double peak = 0.0;
    for (double v : l) {
        peak = std::max(peak, std::fabs(v));
    }
    expect(st == EQ_CORE_OK && allFinite(l, r) && std::fabs(peak - 0.4) < 0.02,
           "FIR Convolver .wav IR loader & exact impulse amplitude");
    eq_core_destroy(h);
}

void testVirtualBassAndExcursionProtection() {
    EqCoreHandle* h = eq_core_create(kSampleRate, 512u);
    EqCoreParams p{};
    eq_core_default_params(&p);
    p.auto_preamp_enabled = 0;
    p.true_peak_limiter_enabled = 0;
    p.excursion_protection_enabled = 1;
    p.excursion_hpf_hz = 50.0;
    p.virtual_bass_enabled = 1;
    p.virtual_bass_amount = 0.85;
    p.virtual_bass_drive = 0.7;
    eq_core_set_params(h, &p);

    // Feed 55 Hz fundamental; verify upper harmonics (110 Hz / 165 Hz) are synthesized
    std::vector<double> l(16384), r(16384);
    generateSine(l, 55.0, 0.4, kSampleRate);
    r = l;
    eq_core_process_planar_f64(h, l.data(), r.data(), static_cast<uint32_t>(l.size()));
    const double h2Mag = goertzelMagnitude(l, 8192, 4096, 110.0, kSampleRate);
    expect(allFinite(l, r) && h2Mag > 0.015, "Virtual Bass synthesizes clean 110 Hz harmonic from 55 Hz fundamental");

    // Verify 22 Hz sub-audible excursion is suppressed by > 16 dB when virtual bass is off
    p.virtual_bass_enabled = 0;
    eq_core_set_params(h, &p);
    eq_core_reset(h);
    std::vector<double> subL(16384), subR(16384);
    generateSine(subL, 22.0, 0.4, kSampleRate);
    subR = subL;
    const double preSub = rmsDb(subL, 6000);
    eq_core_process_planar_f64(h, subL.data(), subR.data(), static_cast<uint32_t>(subL.size()));
    const double postSub = rmsDb(subL, 6000);
    expect(allFinite(subL, subR) && (postSub < preSub - 16.0), "Speaker Excursion Protection attenuates 22 Hz > 16 dB");
    eq_core_destroy(h);
}

void testMultibandLr4Compressor() {
    EqCoreHandle* h = eq_core_create(kSampleRate, 512u);
    EqCoreParams p{};
    eq_core_default_params(&p);
    p.auto_preamp_enabled = 0;
    p.true_peak_limiter_enabled = 0;
    p.multiband_enabled = 1;
    p.multiband_count = 4;
    for (int b = 0; b < 4; ++b) {
        p.multiband_bands[b].enabled = 1;
        p.multiband_bands[b].threshold_db = -1.0; // Uncompressed unity test
        p.multiband_bands[b].ratio = 3.0;
        p.multiband_bands[b].makeup_db = 0.0;
    }
    eq_core_set_params(h, &p);

    // Test exact flat magnitude sum right at the 1200 Hz crossover frequency
    std::vector<double> l(16384), r(16384);
    generateSine(l, 1200.0, 0.2, kSampleRate);
    r = l;
    const double inDb = rmsDb(l, 4096);
    eq_core_process_planar_f64(h, l.data(), r.data(), static_cast<uint32_t>(l.size()));
    const double outDb = rmsDb(l, 4096);
    expect(allFinite(l, r) && std::fabs(outDb - inDb) < 0.25, "4-Band LR4 Crossover unity sum @ 1200 Hz crossover");
    eq_core_destroy(h);
}

void testBs1770TruePeakLimiterAndLufs() {
    EqCoreHandle* h = eq_core_create(kSampleRate, 512u);
    EqCoreParams p{};
    eq_core_default_params(&p);
    p.auto_preamp_enabled = 0;
    p.true_peak_limiter_enabled = 1;
    p.limiter_ceiling_dbfs = -0.5;
    p.limiter_release_ms = 50.0;
    eq_core_set_params(h, &p);

    // Feed +12 dB overload sine (amplitude = 4.0)
    const size_t n = 48000; // 1.0 second for BS.1770 measurement
    std::vector<double> l(n), r(n);
    generateSine(l, 997.0, 4.0, kSampleRate);
    r = l;
    eq_core_process_planar_f64(h, l.data(), r.data(), static_cast<uint32_t>(n));

    const double ceilingLin = std::pow(10.0, -0.5 / 20.0);
    double maxAbs = 0.0;
    for (size_t i = 0; i < n; ++i) {
        maxAbs = std::max(maxAbs, std::max(std::fabs(l[i]), std::fabs(r[i])));
    }
    EqCoreTelemetry tel{};
    eq_core_get_telemetry(h, &tel);
    expect(allFinite(l, r) &&
           maxAbs <= ceilingLin + 1.0e-5 &&
           tel.limiter_gain_reduction_db < -6.0 &&
           tel.momentary_lufs > -20.0 && tel.momentary_lufs < 20.0,
           "BS.1770 4x True-Peak Brickwall Limiter ceiling & LUFS meter");
    eq_core_destroy(h);
}

void testFletcherMunsonAutoLoudness() {
    EqCoreHandle* h = eq_core_create(kSampleRate, 512u);
    EqCoreParams p{};
    eq_core_default_params(&p);
    p.auto_preamp_enabled = 0;
    p.true_peak_limiter_enabled = 0;
    p.auto_loudness_enabled = 1;
    p.listening_volume_pct = 20.0; // Low listening volume -> bass boost
    eq_core_set_params(h, &p);

    std::vector<double> l(16384), r(16384);
    generateSine(l, 55.0, 0.1, kSampleRate);
    r = l;
    const double inDb = rmsDb(l, 4096);
    eq_core_process_planar_f64(h, l.data(), r.data(), static_cast<uint32_t>(l.size()));
    const double lowVolDb = rmsDb(l, 4096);

    p.listening_volume_pct = 90.0; // High volume -> flat unity
    eq_core_set_params(h, &p);
    eq_core_reset(h);
    generateSine(l, 55.0, 0.1, kSampleRate);
    r = l;
    eq_core_process_planar_f64(h, l.data(), r.data(), static_cast<uint32_t>(l.size()));
    const double highVolDb = rmsDb(l, 4096);

    expect((lowVolDb - inDb) > 3.5 && std::fabs(highVolDb - inDb) < 0.1,
           "Fletcher-Munson Auto-Loudness boosts bass at 20% volume and flattens at 90%");
    eq_core_destroy(h);
}

void testExciterThdSanity() {
    // 1. CLEAN_DIGITAL must be bit-transparent (THD+N < -100 dB)
    {
        EqCoreHandle* h = eq_core_create(kSampleRate, 512u);
        EqCoreParams p{};
        eq_core_default_params(&p);
        p.auto_preamp_enabled = 0;
        p.true_peak_limiter_enabled = 0;
        p.exciter_mode = EQ_EXCITER_CLEAN_DIGITAL;
        p.exciter_drive = 0.8;
        p.exciter_mix = 1.0;
        eq_core_set_params(h, &p);

        std::vector<double> l(16384), r(16384);
        generateSine(l, 1000.0, 0.5, kSampleRate);
        r = l;
        const std::vector<double> ref = l;
        eq_core_process_planar_f64(h, l.data(), r.data(), static_cast<uint32_t>(l.size()));

        double errSq = 0.0, sigSq = 0.0;
        for (size_t i = 2048; i < l.size(); ++i) {
            const double d = l[i] - ref[i];
            errSq += d * d;
            sigSq += ref[i] * ref[i];
        }
        const double thdnDb = 10.0 * std::log10(std::max(errSq, 1.0e-24) / std::max(sigSq, 1.0e-24));
        expect(thdnDb < -100.0, "Exciter CLEAN_DIGITAL bit-transparent THD+N < -100 dB");
        eq_core_destroy(h);
    }

    // 2. WARM_TUBE generates musical 2nd harmonic (2 kHz from 1 kHz) cleanly
    {
        EqCoreHandle* h = eq_core_create(kSampleRate, 512u);
        EqCoreParams p{};
        eq_core_default_params(&p);
        p.auto_preamp_enabled = 0;
        p.true_peak_limiter_enabled = 0;
        p.exciter_mode = EQ_EXCITER_WARM_TUBE;
        p.exciter_drive = 0.7;
        p.exciter_mix = 1.0;
        eq_core_set_params(h, &p);

        std::vector<double> l(16384), r(16384);
        generateSine(l, 1000.0, 0.35, kSampleRate);
        r = l;
        eq_core_process_planar_f64(h, l.data(), r.data(), static_cast<uint32_t>(l.size()));
        const double h2 = goertzelMagnitude(l, 4096, 4096, 2000.0, kSampleRate);
        expect(allFinite(l, r) && h2 > 0.004, "Exciter WARM_TUBE generates 2nd-order harmonic");
        eq_core_destroy(h);
    }
}

void testLtasMatchEq() {
    EqCoreHandle* h = eq_core_create(kSampleRate, 512u);
    eq_core_ltas_begin_reference(h);
    eq_core_ltas_begin_target(h);

    const uint32_t n = 16384u;
    std::vector<float> ref(n), tgt(n);
    for (uint32_t i = 0; i < n; ++i) {
        const double t = static_cast<double>(i) / kSampleRate;
        // Reference has strong 80 Hz bass + mild 2 kHz; Target has weak 80 Hz + strong 2 kHz
        ref[i] = static_cast<float>(0.6 * std::sin(2.0 * kPi * 80.0 * t) + 0.1 * std::sin(2.0 * kPi * 2000.0 * t));
        tgt[i] = static_cast<float>(0.1 * std::sin(2.0 * kPi * 80.0 * t) + 0.6 * std::sin(2.0 * kPi * 2000.0 * t));
    }
    eq_core_ltas_feed_reference(h, ref.data(), ref.data(), n);
    eq_core_ltas_feed_target(h, tgt.data(), tgt.data(), n);

    EqCoreLtasMatchResult res{};
    const int32_t st = eq_core_ltas_compute_match_eq(h, 9.0, &res);
    // Band 2 is 80 Hz, Band 9 is 2000 Hz
    expect(st == EQ_CORE_OK &&
           res.valid == 1 &&
           res.match_bands[2].gain_db > 2.0 &&
           res.match_bands[9].gain_db < -2.0 &&
           std::fabs(res.match_bands[2].gain_db) <= 9.01,
           "Reference Track LTAS Match EQ computes complementary bass/mid tonal curve");
    eq_core_destroy(h);
}

void testBs2bAndHrtf() {
    EqCoreHandle* h = eq_core_create(kSampleRate, 512u);
    EqCoreParams p{};
    eq_core_default_params(&p);
    p.auto_preamp_enabled = 0;
    p.true_peak_limiter_enabled = 0;
    p.bs2b_enabled = 1;
    p.hrtf_enabled = 1;
    p.hrtf_azimuth_deg = 60.0; // Source to the right -> right ear louder than left ear
    p.hrtf_elevation_deg = 10.0;
    p.hrtf_wet = 1.0;
    eq_core_set_params(h, &p);

    std::vector<double> l(8192), r(8192);
    generateSine(l, 2500.0, 0.3, kSampleRate);
    r = l;
    eq_core_process_planar_f64(h, l.data(), r.data(), static_cast<uint32_t>(l.size()));
    const double leftDb = rmsDb(l, 2048);
    const double rightDb = rmsDb(r, 2048);
    char msg[128];
    std::snprintf(msg, sizeof(msg), "(left=%.2f dB, right=%.2f dB, ild=%.2f dB)", leftDb, rightDb, rightDb - leftDb);
    expect(allFinite(l, r) && (rightDb > leftDb + 2.0), "BS2B & SOFA HRTF +60 deg azimuth creates natural ILD", msg);
    eq_core_destroy(h);
}

void testAllModulesZeroNanStress() {
    EqCoreHandle* h = eq_core_create(kSampleRate, 256u);
    EqCoreParams p{};
    eq_core_default_params(&p);
    p.iso_eq_enabled = 1;
    for (int i = 0; i < EQ_CORE_ISO_BAND_COUNT; ++i) {
        p.iso_gains_db[i] = (i % 2 == 0) ? 9.0 : -6.0;
    }
    p.pro_peq_enabled = 1;
    p.pro_peq_band_count = 3;
    p.pro_peq_bands[0] = {1, EQ_FILTER_LOW_SHELF, 75.0, 6.0, 0.71};
    p.pro_peq_bands[1] = {1, EQ_FILTER_NOTCH, 3000.0, 0.0, 8.0};
    p.pro_peq_bands[2] = {1, EQ_FILTER_HIGH_SHELF, 10000.0, 5.0, 0.71};
    p.phase_mode = EQ_PHASE_LINEAR_FFT;
    p.dynamic_eq_enabled = 1;
    p.dynamic_eq_band_count = 1;
    p.dynamic_eq_bands[0] = {1, 250.0, 1.5, -20.0, 4.0, 9.0, 5.0, 80.0};
    p.resonance_suppressor_enabled = 1;
    p.resonance_depth = 0.7;
    p.ms_eq_enabled = 1;
    p.stereo_width = 1.35;
    p.mono_bass_cutoff_hz = 110.0;
    p.convolver_enabled = 1;
    p.convolver_wet = 0.4;
    p.virtual_bass_enabled = 1;
    p.virtual_bass_amount = 0.6;
    p.excursion_protection_enabled = 1;
    p.multiband_enabled = 1;
    p.loudness_norm_enabled = 1;
    p.true_peak_limiter_enabled = 1;
    p.auto_loudness_enabled = 1;
    p.listening_volume_pct = 25.0;
    p.exciter_mode = EQ_EXCITER_TAPE_WARMTH;
    p.exciter_drive = 0.6;
    p.exciter_mix = 0.5;
    p.bs2b_enabled = 1;
    p.hrtf_enabled = 1;
    p.hrtf_azimuth_deg = -30.0;
    eq_core_set_params(h, &p);

    std::vector<float> ir(128, 0.0f);
    ir[0] = 0.7f;
    ir[32] = 0.25f;
    eq_core_load_ir_pcm(h, ir.data(), ir.data(), static_cast<uint32_t>(ir.size()));

    // Inject silence, Dirac impulse, extreme values, and NaN/Inf sanitization check
    std::vector<double> l(4096, 0.0), r(4096, 0.0);
    l[10] = 10.0;
    r[10] = -10.0;
    l[100] = std::numeric_limits<double>::quiet_NaN();
    r[100] = std::numeric_limits<double>::infinity();
    for (size_t i = 512; i < 2048; ++i) {
        l[i] = 2.0 * std::sin(2.0 * kPi * 440.0 * static_cast<double>(i) / kSampleRate);
        r[i] = 2.0 * std::cos(2.0 * kPi * 880.0 * static_cast<double>(i) / kSampleRate);
    }

    eq_core_process_planar_f64(h, l.data(), r.data(), static_cast<uint32_t>(l.size()));
    const bool finiteOk = allFinite(l, r);

    // Also test silence gate transition over > 500 ms silence
    std::vector<double> silenceL(30000, 0.0), silenceR(30000, 0.0);
    eq_core_process_planar_f64(h, silenceL.data(), silenceR.data(), static_cast<uint32_t>(silenceL.size()));
    EqCoreTelemetry tel{};
    eq_core_get_telemetry(h, &tel);

    expect(finiteOk && allFinite(silenceL, silenceR) && tel.silence_gate_active == 1,
           "All 11 modules enabled simultaneously: zero NaN/Inf + silence gate triggers");
    eq_core_destroy(h);
}

void testBs2bFrequencyResponse() {
    EqCoreHandle* h = eq_core_create(kSampleRate, 512u);
    EqCoreParams p{};
    eq_core_default_params(&p);
    p.auto_preamp_enabled = 0;
    p.true_peak_limiter_enabled = 0;
    p.silence_gate_enabled = 0;
    p.bs2b_enabled = 1;
    p.bs2b_cutoff_hz = 700.0;
    p.bs2b_feed_db = 4.5;
    p.hrtf_enabled = 0;
    eq_core_set_params(h, &p);

    auto measureHardPan = [&](double freqHz, double& outDirectDb, double& outCrossDb) {
        eq_core_reset(h);
        const size_t n = 16384;
        std::vector<double> l(n), r(n, 0.0);
        generateSine(l, freqHz, 0.3, kSampleRate);
        const double inDb = rmsDb(l, 8192);
        eq_core_process_planar_f64(h, l.data(), r.data(), static_cast<uint32_t>(n));
        outDirectDb = rmsDb(l, 8192) - inDb;
        outCrossDb = rmsDb(r, 8192) - inDb;
    };

    double dLow = 0.0, xLow = 0.0;
    double dFc = 0.0, xFc = 0.0;
    double dHigh = 0.0, xHigh = 0.0;
    measureHardPan(40.0, dLow, xLow);
    measureHardPan(700.0, dFc, xFc);
    measureHardPan(12000.0, dHigh, xHigh);

    const double feedMeasured = dLow - xLow;
    const double lpDropAtFc = xLow - xFc;
    char msg[192];
    std::snprintf(msg, sizeof(msg),
                  "(dLow=%.2f xLow=%.2f feed=%.2f dFc=%.2f xFc=%.2f lpDrop=%.2f dHigh=%.2f xHigh=%.2f)",
                  dLow, xLow, feedMeasured, dFc, xFc, lpDropAtFc, dHigh, xHigh);
    expect(std::fabs(feedMeasured - 4.5) < 0.25 &&
           dLow > xLow &&
           std::fabs(lpDropAtFc - 3.0) < 0.45 &&
           dHigh > -0.25 &&
           xHigh < -20.0,
           "BS2B Crossfeed low-pass + high-shelf frequency response", msg);

    // Mono sum must be exact 0.00 dB flat at low, cutoff, and high frequencies
    double maxMonoErr = 0.0;
    for (double f : {60.0, 700.0, 4000.0, 12000.0}) {
        eq_core_reset(h);
        const size_t n = 16384;
        std::vector<double> l(n), r(n);
        generateSine(l, f, 0.3, kSampleRate);
        r = l;
        const double inDb = rmsDb(l, 8192);
        eq_core_process_planar_f64(h, l.data(), r.data(), static_cast<uint32_t>(n));
        const double err = std::fabs((rmsDb(l, 8192) - inDb));
        maxMonoErr = std::max(maxMonoErr, err);
    }
    std::snprintf(msg, sizeof(msg), "(maxMonoErr=%.5f dB)", maxMonoErr);
    expect(maxMonoErr < 0.02, "BS2B Crossfeed exact 0 dB flat mono sum", msg);
    eq_core_destroy(h);
}

void testLookaheadLimiterPeakHoldWindow() {
    EqCoreHandle* h = eq_core_create(kSampleRate, 512u);
    EqCoreParams p{};
    eq_core_default_params(&p);
    p.auto_preamp_enabled = 0;
    p.silence_gate_enabled = 0;
    p.true_peak_limiter_enabled = 1;
    p.limiter_ceiling_dbfs = -0.5;
    p.limiter_release_ms = 20.0; // Fast release exposes premature release bugs immediately
    eq_core_set_params(h, &p);

    const double ceilingLin = std::pow(10.0, -0.5 / 20.0);
    // Feed a constant low-level probe tone (0.2) with a huge spike (4.0) at sample 0.
    // While the spike is inside the 64-sample lookahead window [0..64], the probe must stay
    // held near ceilingLin/4.0 (~0.0472) with ZERO premature release before sample 64 exits.
    const size_t total = 8192;
    std::vector<double> l(total, 0.2), r(total, 0.2);
    l[0] = 4.0;
    r[0] = 4.0;

    eq_core_process_planar_f64(h, l.data(), r.data(), static_cast<uint32_t>(total));

    const double expectedGain = ceilingLin / 4.0;
    // Output at sample 64 is delayed sample 0 (4.0 * expectedGain = ceilingLin)
    // Output at sample 65 is delayed sample 1 (0.2 * expectedGain) -> check no premature release!
    // Wait: during samples 0..63, delayed samples are 0.0, so check sample 64 (spike) and sample 65 (immediately after spike)
    const double spikeOut = l[64];
    const double postSpikeOut = l[65];
    const double lateOut = l[total - 1]; // After ~170 ms with 20 ms release, peak must NOT be stuck!
    // Also test a second spike later in the buffer (after wraparound)
    std::vector<double> l2(1024, 0.0), r2(1024, 0.0);
    l2[300] = 4.0;
    r2[300] = 4.0;
    eq_core_process_planar_f64(h, l2.data(), r2.data(), static_cast<uint32_t>(l2.size()));
    double maxAbs = 0.0;
    for (double v : l) maxAbs = std::max(maxAbs, std::fabs(v));
    for (double v : l2) maxAbs = std::max(maxAbs, std::fabs(v));

    char msg[192];
    std::snprintf(msg, sizeof(msg),
                  "(spikeOut=%.4f ceil=%.4f post65=%.4f expPost=%.4f late=%.4f max=%.4f)",
                  spikeOut, ceilingLin, postSpikeOut, 0.2 * expectedGain, lateOut, maxAbs);
    expect(allFinite(l, r) &&
           maxAbs <= ceilingLin + 1.0e-5 &&
           std::fabs(spikeOut - ceilingLin) < 1.0e-3 &&
           postSpikeOut <= 0.2 * expectedGain * 1.05 &&
           lateOut > 0.195,
           "Lookahead limiter peak-hold tracks full window without premature release or stuck peak",
           msg);
    eq_core_destroy(h);
}

void testTripleBufferConcurrentPeekLatest() {
    EqCoreHandle* h = eq_core_create(kSampleRate, 256u);
    {
        EqCoreParams init{};
        eq_core_default_params(&init);
        init.preamp_db = 0.0;
        init.listening_volume_pct = 0.0;
        for (int b = 0; b < EQ_CORE_ISO_BAND_COUNT; ++b) {
            init.iso_gains_db[b] = 0.0;
        }
        eq_core_set_params(h, &init);
    }

    std::atomic<bool> stop{false};
    std::atomic<int> tornReads{0};
    std::atomic<uint64_t> totalReads{0};

    std::thread writer([&]() {
        EqCoreParams p{};
        eq_core_default_params(&p);
        for (int i = 1; i <= 30000; ++i) {
            const double val = static_cast<double>(i % 100);
            p.preamp_db = val;
            p.listening_volume_pct = val;
            for (int b = 0; b < EQ_CORE_ISO_BAND_COUNT; ++b) {
                p.iso_gains_db[b] = val;
            }
            eq_core_set_params(h, &p);
        }
        stop.store(true, std::memory_order_release);
    });

    std::thread audio([&]() {
        std::vector<float> l(256, 0.0f), r(256, 0.0f);
        while (!stop.load(std::memory_order_acquire)) {
            eq_core_process_planar_f32(h, l.data(), r.data(), 256u);
        }
    });

    auto readerFn = [&]() {
        EqCoreParams snap{};
        EqCoreTelemetry tel{};
        while (!stop.load(std::memory_order_acquire)) {
            eq_core_get_params(h, &snap);
            eq_core_get_telemetry(h, &tel);
            totalReads.fetch_add(1u, std::memory_order_relaxed);
            const double ref = snap.preamp_db;
            if (snap.listening_volume_pct != ref || !std::isfinite(tel.sample_rate)) {
                tornReads.fetch_add(1, std::memory_order_relaxed);
                continue;
            }
            for (int b = 0; b < EQ_CORE_ISO_BAND_COUNT; ++b) {
                if (snap.iso_gains_db[b] != ref) {
                    tornReads.fetch_add(1, std::memory_order_relaxed);
                    break;
                }
            }
        }
    };

    std::thread reader1(readerFn);
    std::thread reader2(readerFn);

    writer.join();
    audio.join();
    reader1.join();
    reader2.join();

    char msg[96];
    std::snprintf(msg, sizeof(msg), "(tornReads=%d totalReads=%llu)",
                  tornReads.load(), static_cast<unsigned long long>(totalReads.load()));
    expect(tornReads.load() == 0 && totalReads.load() > 0u,
           "TripleBuffer::peekLatest() concurrent race-free snapshot reads", msg);
    eq_core_destroy(h);
}

void testConcurrentSetSampleRateAndReset() {
    EqCoreHandle* h = eq_core_create(48000.0, 256u);
    EqCoreParams p{};
    eq_core_default_params(&p);
    p.silence_gate_enabled = 0;
    p.iso_eq_enabled = 1;
    p.iso_gains_db[2] = 4.0;
    p.phase_mode = EQ_PHASE_LINEAR_FFT;
    p.resonance_suppressor_enabled = 1;
    p.resonance_depth = 0.5;
    p.multiband_enabled = 1;
    p.bs2b_enabled = 1;
    p.hrtf_enabled = 1;
    p.hrtf_azimuth_deg = 30.0;
    p.hrtf_wet = 0.5;
    p.convolver_enabled = 1;
    p.convolver_wet = 0.3;
    eq_core_set_params(h, &p);

    std::vector<float> ir(128, 0.0f);
    ir[0] = 0.8f;
    eq_core_load_ir_pcm(h, ir.data(), ir.data(), 128u);

    std::atomic<bool> stop{false};
    std::atomic<int> nonFiniteCount{0};

    std::thread audio([&]() {
        std::vector<float> l(256, 0.0f), r(256, 0.0f);
        while (!stop.load(std::memory_order_acquire)) {
            for (uint32_t i = 0; i < 256u; ++i) {
                const float s = static_cast<float>(0.25 * std::sin(2.0 * kPi * 440.0 * static_cast<double>(i) / 48000.0));
                l[i] = s;
                r[i] = -s;
            }
            eq_core_process_planar_f32(h, l.data(), r.data(), 256u);
            for (uint32_t i = 0; i < 256u; ++i) {
                if (!std::isfinite(l[i]) || !std::isfinite(r[i])) {
                    nonFiniteCount.fetch_add(1, std::memory_order_relaxed);
                }
            }
        }
    });

    constexpr double kRates[4] = {44100.0, 48000.0, 96000.0, 192000.0};
    for (int i = 0; i < 120; ++i) {
        eq_core_set_sample_rate(h, kRates[i % 4]);
        if (i % 3 == 0) {
            eq_core_reset(h);
        }
    }
    eq_core_set_sample_rate(h, 96000.0);
    stop.store(true, std::memory_order_release);
    audio.join();

    // Process one final block so pending sample rate applies and telemetry updates
    std::vector<float> l(256, 0.0f), r(256, 0.0f);
    eq_core_process_planar_f32(h, l.data(), r.data(), 256u);
    EqCoreTelemetry tel{};
    eq_core_get_telemetry(h, &tel);

    char msg[96];
    std::snprintf(msg, sizeof(msg), "(nonFinite=%d finalSr=%.1f)", nonFiniteCount.load(), tel.sample_rate);
    expect(nonFiniteCount.load() == 0 && std::fabs(tel.sample_rate - 96000.0) < 1.0,
           "Concurrent eq_core_set_sample_rate & eq_core_reset race-free", msg);
    eq_core_destroy(h);
}

void testWavOverflowResampleAndDryWetAlignment() {
    EqCoreHandle* h = eq_core_create(48000.0, 512u);
    EqCoreParams p{};
    eq_core_default_params(&p);
    p.auto_preamp_enabled = 0;
    p.true_peak_limiter_enabled = 0;
    p.silence_gate_enabled = 0;
    p.convolver_enabled = 1;
    p.convolver_wet = 0.5;
    p.convolver_gain_db = 0.0;
    eq_core_set_params(h, &p);

    // 1. Malicious 32-bit overflow chunkSize in WAV must be rejected cleanly without OOB read
    std::vector<float> tiny(32, 0.0f);
    tiny[0] = 0.5f;
    auto badWav = buildStereoWav16(tiny, tiny, 48000u);
    badWav[40] = 0xFFu;
    badWav[41] = 0xFFu;
    badWav[42] = 0xFFu;
    badWav[43] = 0xFFu;
    const int32_t stOverflow = eq_core_load_ir_wav(h, badWav.data(), badWav.size());

    // 2. Zero sample rate WAV must be rejected cleanly
    auto badSrWav = buildStereoWav16(tiny, tiny, 0u);
    const int32_t stBadSr = eq_core_load_ir_wav(h, badSrWav.data(), badSrWav.size());
    expect(stOverflow != EQ_CORE_OK && stBadSr == EQ_CORE_ERR_UNSUPPORTED_FORMAT,
           "WAV IR parser rejects chunkSize overflow and invalid sample rate");

    // 3. Dry/wet delay compensation: identity IR at wet=0.5 must produce ONE aligned pulse at sample 256
    std::vector<float> idIr(256, 0.0f);
    idIr[0] = 1.0f;
    const auto idWav = buildStereoWav16(idIr, idIr, 48000u);
    eq_core_load_ir_wav(h, idWav.data(), idWav.size());
    eq_core_reset(h);

    std::vector<double> l(2048, 0.0), r(2048, 0.0);
    l[0] = 1.0;
    r[0] = 1.0;
    eq_core_process_planar_f64(h, l.data(), r.data(), static_cast<uint32_t>(l.size()));

    double maxOther = 0.0;
    for (size_t i = 0; i < l.size(); ++i) {
        if (i != 256u) {
            maxOther = std::max(maxOther, std::fabs(l[i]));
        }
    }
    char msg[128];
    std::snprintf(msg, sizeof(msg), "(pulse256=%.4f maxOther=%.6f)", l[256], maxOther);
    expect(std::fabs(l[256] - 1.0) < 1.0e-3 && maxOther < 1.0e-4,
           "Convolver dry/wet delay compensation is sample-exact phase-aligned", msg);

    // 4. Sample-rate resampling: 96 kHz IR with 0.5x impulse at sample 40 -> 48 kHz impulse at sample 20 (out 276)
    p.convolver_wet = 1.0;
    eq_core_set_params(h, &p);
    std::vector<float> ir96(256, 0.0f);
    ir96[40] = 0.5f;
    const auto wav96 = buildStereoWav16(ir96, ir96, 96000u);
    const int32_t st96 = eq_core_load_ir_wav(h, wav96.data(), wav96.size());
    eq_core_reset(h);

    std::vector<double> impL(2048, 0.0), impR(2048, 0.0);
    impL[0] = 1.0;
    impR[0] = 1.0;
    eq_core_process_planar_f64(h, impL.data(), impR.data(), static_cast<uint32_t>(impL.size()));
    size_t peakIdx96 = 0;
    double peakVal96 = 0.0;
    double sum96 = 0.0;
    for (size_t i = 0; i < impL.size(); ++i) {
        sum96 += impL[i];
        if (std::fabs(impL[i]) > peakVal96) {
            peakVal96 = std::fabs(impL[i]);
            peakIdx96 = i;
        }
    }
    std::snprintf(msg, sizeof(msg), "(st=%d peakIdx=%zu peak=%.3f sum=%.3f)", st96, peakIdx96, peakVal96, sum96);
    expect(st96 == EQ_CORE_OK && peakIdx96 == 276u && std::fabs(sum96 - 0.5) < 0.03,
           "WAV IR parser resamples 96 kHz -> 48 kHz preserving timing and unity gain", msg);

    // 5. Sample-rate resampling: 44.1 kHz IR with 0.5x impulse at sample 20 -> 48 kHz (~21.77 -> 22, out 278)
    std::vector<float> ir44(256, 0.0f);
    ir44[20] = 0.5f;
    const auto wav44 = buildStereoWav16(ir44, ir44, 44100u);
    const int32_t st44 = eq_core_load_ir_wav(h, wav44.data(), wav44.size());
    eq_core_reset(h);

    std::vector<double> impL2(2048, 0.0), impR2(2048, 0.0);
    impL2[0] = 1.0;
    impR2[0] = 1.0;
    eq_core_process_planar_f64(h, impL2.data(), impR2.data(), static_cast<uint32_t>(impL2.size()));
    size_t peakIdx44 = 0;
    double peakVal44 = 0.0;
    double sum44 = 0.0;
    for (size_t i = 0; i < impL2.size(); ++i) {
        sum44 += impL2[i];
        if (std::fabs(impL2[i]) > peakVal44) {
            peakVal44 = std::fabs(impL2[i]);
            peakIdx44 = i;
        }
    }
    std::snprintf(msg, sizeof(msg), "(st=%d peakIdx=%zu peak=%.3f sum=%.3f)", st44, peakIdx44, peakVal44, sum44);
    expect(st44 == EQ_CORE_OK && (peakIdx44 == 277u || peakIdx44 == 278u) && std::fabs(sum44 - 0.5) < 0.03,
           "WAV IR parser resamples 44.1 kHz -> 48 kHz preserving timing and unity gain", msg);

    eq_core_destroy(h);
}

void testSilenceGateTailDrain() {
    EqCoreHandle* h = eq_core_create(kSampleRate, 256u);
    EqCoreParams p{};
    eq_core_default_params(&p);
    p.auto_preamp_enabled = 0;
    p.true_peak_limiter_enabled = 0;
    p.silence_gate_enabled = 1;
    p.silence_threshold_dbfs = -90.0;
    p.iso_eq_enabled = 0;
    p.pro_peq_enabled = 1;
    p.pro_peq_band_count = 1;
    // High-Q low-frequency resonator rings > 500 ms above -90 dBFS after an impulse
    p.pro_peq_bands[0] = {1, EQ_FILTER_PEAK, 55.0, 24.0, 30.0};
    eq_core_set_params(h, &p);

    std::vector<double> l(256, 0.0), r(256, 0.0);
    l[0] = 0.5;
    r[0] = 0.5;
    eq_core_process_planar_f64(h, l.data(), r.data(), 256u);

    // Feed 550 ms of zero input (26,400 samples > 500 ms hold)
    double peakAt550ms = 0.0;
    for (int blk = 0; blk < 103; ++blk) {
        std::fill(l.begin(), l.end(), 0.0);
        std::fill(r.begin(), r.end(), 0.0);
        eq_core_process_planar_f64(h, l.data(), r.data(), 256u);
        if (blk == 102) {
            for (double v : l) peakAt550ms = std::max(peakAt550ms, std::fabs(v));
        }
    }
    EqCoreTelemetry telMid{};
    eq_core_get_telemetry(h, &telMid);

    // Keep draining silence until tail drops below -90 dBFS
    for (int blk = 0; blk < 800; ++blk) {
        std::fill(l.begin(), l.end(), 0.0);
        std::fill(r.begin(), r.end(), 0.0);
        eq_core_process_planar_f64(h, l.data(), r.data(), 256u);
    }
    EqCoreTelemetry telEnd{};
    eq_core_get_telemetry(h, &telEnd);

    double residual = 0.0;
    for (double v : l) residual = std::max(residual, std::fabs(v));

    char msg[128];
    std::snprintf(msg, sizeof(msg), "(peak550ms=%.6f gateMid=%d gateEnd=%d res=%.2e)",
                  peakAt550ms, telMid.silence_gate_active, telEnd.silence_gate_active, residual);
    expect(peakAt550ms > 3.2e-5 &&
           telMid.silence_gate_active == 0 &&
           telEnd.silence_gate_active == 1 &&
           residual == 0.0,
           "Silence gate waits for active tail to drain below threshold before gating", msg);
    eq_core_destroy(h);
}

void testResonanceSuppressorLowFreqSeparation() {
    auto runAtRate = [](double sr, int32_t expectedLatency) {
        EqCoreHandle* h = eq_core_create(sr, 512u);
        EqCoreParams p{};
        eq_core_default_params(&p);
        p.auto_preamp_enabled = 0;
        p.true_peak_limiter_enabled = 0;
        p.silence_gate_enabled = 0;
        p.resonance_suppressor_enabled = 1;
        p.resonance_depth = 1.0;
        p.resonance_sharpness = 0.9;
        p.resonance_sibilance_bias = 0.5;
        eq_core_set_params(h, &p);

        const size_t total = (sr > 64000.0) ? 98304u : 49152u;
        const size_t evalStart = total / 2u;
        const size_t evalLen = total / 4u;
        std::vector<double> l(total), r(total);
        uint32_t rng = 0xCAFEBABEu;
        for (size_t i = 0; i < total; ++i) {
            rng = rng * 1664525u + 1013904223u;
            const double noise = (static_cast<double>(rng & 0xFFFFu) / 32768.0 - 1.0) * 0.03;
            const double boom = 0.35 * std::sin(2.0 * kPi * 115.0 * static_cast<double>(i) / sr);
            const double neighbor = 0.05 * std::sin(2.0 * kPi * 240.0 * static_cast<double>(i) / sr);
            l[i] = noise + boom + neighbor;
            r[i] = l[i];
        }

        const double preBoom = goertzelMagnitude(l, evalStart, evalLen, 115.0, sr);
        const double preNeighbor = goertzelMagnitude(l, evalStart, evalLen, 240.0, sr);
        eq_core_process_planar_f64(h, l.data(), r.data(), static_cast<uint32_t>(total));
        const double postBoom = goertzelMagnitude(l, evalStart, evalLen, 115.0, sr);
        const double postNeighbor = goertzelMagnitude(l, evalStart, evalLen, 240.0, sr);

        EqCoreTelemetry tel{};
        eq_core_get_telemetry(h, &tel);
        const double boomRatio = postBoom / std::max(preBoom, 1e-12);
        const double nbrRatio = postNeighbor / std::max(preNeighbor, 1e-12);

        char name[96];
        char msg[160];
        std::snprintf(name, sizeof(name), "Resonance suppressor 115 Hz selectivity @ %.0f Hz", sr);
        std::snprintf(msg, sizeof(msg), "(boomRatio=%.3f nbrRatio=%.3f lat=%d expLat=%d)",
                      boomRatio, nbrRatio, tel.latency_samples, expectedLatency);
        expect(allFinite(l, r) &&
               tel.latency_samples == expectedLatency &&
               boomRatio < 0.85 &&
               nbrRatio > boomRatio + 0.08,
               name, msg);
        eq_core_destroy(h);
    };

    runAtRate(44100.0, 2048);
    runAtRate(48000.0, 2048);
    runAtRate(96000.0, 4096);
}

} // namespace

int main() {
    std::printf("Running libequiliser_core v%s C++20 SIMD unit tests...\n", eq_core_version_string());
    testPeqMinAndLinearPhaseAccuracy();
    testPeqParsersAndExport();
    testDynamicEqAndResonanceSuppressor();
    testMidSideAndMonoBass();
    testFirConvolverWavLoader();
    testVirtualBassAndExcursionProtection();
    testMultibandLr4Compressor();
    testBs1770TruePeakLimiterAndLufs();
    testFletcherMunsonAutoLoudness();
    testExciterThdSanity();
    testLtasMatchEq();
    testBs2bAndHrtf();
    testAllModulesZeroNanStress();
    testBs2bFrequencyResponse();
    testLookaheadLimiterPeakHoldWindow();
    testTripleBufferConcurrentPeekLatest();
    testConcurrentSetSampleRateAndReset();
    testWavOverflowResampleAndDryWetAlignment();
    testSilenceGateTailDrain();
    testResonanceSuppressorLowFreqSeparation();

    if (g_failures > 0) {
        std::fprintf(stderr, "FAILED: %d test(s) failed.\n", g_failures);
        return 1;
    }
    std::printf("ALL libequiliser_core C++20 SIMD tests passed.\n");
    return 0;
}
