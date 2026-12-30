#ifndef EQUILISER_CORE_SIMD_MATH_HPP
#define EQUILISER_CORE_SIMD_MATH_HPP

#include "equiliser_core.h"

#include <algorithm>
#include <array>
#include <atomic>
#include <cmath>
#include <cstdint>
#include <cstring>
#include <type_traits>
#include <vector>

#if defined(__aarch64__) || defined(_M_ARM64)
  #define EQ_SIMD_NEON64 1
  #include <arm_neon.h>
#elif defined(__SSE2__) || defined(_M_X64) || (defined(_M_IX86_FP) && _M_IX86_FP >= 2)
  #define EQ_SIMD_SSE2 1
  #include <emmintrin.h>
#else
  #define EQ_SIMD_SCALAR 1
#endif

namespace equiliser::core {

constexpr double kPi = 3.14159265358979323846264338327950288;
constexpr double kTwoPi = 2.0 * kPi;
constexpr double kSqrt2 = 1.41421356237309504880168872420969808;
constexpr double kDenormalFloor = 1.0e-24;
constexpr double kIsoBandFrequencies[EQ_CORE_ISO_BAND_COUNT] = {
    31.25, 62.5, 125.0, 250.0, 500.0, 1000.0, 2000.0, 4000.0, 8000.0, 16000.0
};

inline double clampDouble(double x, double lo, double hi) noexcept {
    if (!std::isfinite(x)) {
        return lo;
    }
    if (lo > hi) {
        return hi;
    }
    return x < lo ? lo : (x > hi ? hi : x);
}

inline double sanitizeSample(double x) noexcept {
    if (!std::isfinite(x)) {
        return 0.0;
    }
    if (std::fabs(x) < kDenormalFloor) {
        return 0.0;
    }
    return x;
}

inline double dbToLinear(double db) noexcept {
    return std::pow(10.0, clampDouble(db, -144.0, 48.0) / 20.0);
}

inline double linearToDb(double lin) noexcept {
    const double safe = lin < 1.0e-9 ? 1.0e-9 : lin;
    return 20.0 * std::log10(safe);
}

/* 64-bit 2-lane SIMD stereo vector (NEON float64x2_t / SSE2 __m128d / scalar) */
struct SimdDouble2 {
#if defined(EQ_SIMD_NEON64)
    float64x2_t v;

    SimdDouble2() noexcept : v(vdupq_n_f64(0.0)) {}
    explicit SimdDouble2(float64x2_t reg) noexcept : v(reg) {}
    SimdDouble2(double l, double r) noexcept {
        alignas(16) double tmp[2] = {l, r};
        v = vld1q_f64(tmp);
    }

    static SimdDouble2 splat(double x) noexcept { return SimdDouble2(vdupq_n_f64(x)); }
    double left() const noexcept { return vgetq_lane_f64(v, 0); }
    double right() const noexcept { return vgetq_lane_f64(v, 1); }

    SimdDouble2 operator+(const SimdDouble2& o) const noexcept { return SimdDouble2(vaddq_f64(v, o.v)); }
    SimdDouble2 operator-(const SimdDouble2& o) const noexcept { return SimdDouble2(vsubq_f64(v, o.v)); }
    SimdDouble2 operator*(const SimdDouble2& o) const noexcept { return SimdDouble2(vmulq_f64(v, o.v)); }

    static SimdDouble2 fma(const SimdDouble2& a, const SimdDouble2& b, const SimdDouble2& c) noexcept {
        return SimdDouble2(vmlaq_f64(c.v, a.v, b.v));
    }
#elif defined(EQ_SIMD_SSE2)
    __m128d v;

    SimdDouble2() noexcept : v(_mm_setzero_pd()) {}
    explicit SimdDouble2(__m128d reg) noexcept : v(reg) {}
    SimdDouble2(double l, double r) noexcept : v(_mm_set_pd(r, l)) {}

    static SimdDouble2 splat(double x) noexcept { return SimdDouble2(_mm_set1_pd(x)); }
    double left() const noexcept { return _mm_cvtsd_f64(v); }
    double right() const noexcept {
        return _mm_cvtsd_f64(_mm_unpackhi_pd(v, v));
    }

    SimdDouble2 operator+(const SimdDouble2& o) const noexcept { return SimdDouble2(_mm_add_pd(v, o.v)); }
    SimdDouble2 operator-(const SimdDouble2& o) const noexcept { return SimdDouble2(_mm_sub_pd(v, o.v)); }
    SimdDouble2 operator*(const SimdDouble2& o) const noexcept { return SimdDouble2(_mm_mul_pd(v, o.v)); }

    static SimdDouble2 fma(const SimdDouble2& a, const SimdDouble2& b, const SimdDouble2& c) noexcept {
        return SimdDouble2(_mm_add_pd(_mm_mul_pd(a.v, b.v), c.v));
    }
#else
    double l_ = 0.0;
    double r_ = 0.0;

    SimdDouble2() noexcept = default;
    SimdDouble2(double l, double r) noexcept : l_(l), r_(r) {}

    static SimdDouble2 splat(double x) noexcept { return SimdDouble2(x, x); }
    double left() const noexcept { return l_; }
    double right() const noexcept { return r_; }

    SimdDouble2 operator+(const SimdDouble2& o) const noexcept { return SimdDouble2(l_ + o.l_, r_ + o.r_); }
    SimdDouble2 operator-(const SimdDouble2& o) const noexcept { return SimdDouble2(l_ - o.l_, r_ - o.r_); }
    SimdDouble2 operator*(const SimdDouble2& o) const noexcept { return SimdDouble2(l_ * o.l_, r_ * o.r_); }

    static SimdDouble2 fma(const SimdDouble2& a, const SimdDouble2& b, const SimdDouble2& c) noexcept {
        return SimdDouble2(a.l_ * b.l_ + c.l_, a.r_ * b.r_ + c.r_);
    }
#endif

    SimdDouble2 sanitized() const noexcept {
        return SimdDouble2(sanitizeSample(left()), sanitizeSample(right()));
    }
};

/* Lock-free Single-Producer Single-Consumer Triple Buffer for RT parameter snapshots.
 * peekLatest() reads from a separate atomic-word seqlock snapshot so non-RT getters
 * never observe a half-written slot or race with concurrent publish() / consumeLatest(). */
template <typename T>
class TripleBuffer {
    static_assert(std::is_trivially_copyable_v<T>, "TripleBuffer requires trivially copyable T");

public:
    TripleBuffer() noexcept {
        for (auto& slot : slots_) {
            slot = T{};
        }
        for (auto& w : peekWords_) {
            w.store(0u, std::memory_order_relaxed);
        }
    }

    void initAll(const T& value) noexcept {
        for (auto& slot : slots_) {
            slot = value;
        }
        writeIdx_ = 0u;
        readIdx_ = 2u;
        packed_.store(1u, std::memory_order_release);
        writePeekSnapshot(value);
    }

    /* Writer (UI/Control thread for params, or RT thread for telemetry) - wait-free */
    void publish(const T& value) noexcept {
        slots_[writeIdx_] = value;
        const uint32_t nextPacked = (writeIdx_ & 0x3u) | kDirtyBit;
        const uint32_t prev = packed_.exchange(nextPacked, std::memory_order_acq_rel);
        writeIdx_ = prev & 0x3u;
        writePeekSnapshot(value);
    }

    /* Reader (Real-time audio thread) - strictly lock-free, wait-free */
    bool consumeLatest(T& out) noexcept {
        const uint32_t current = packed_.load(std::memory_order_acquire);
        if ((current & kDirtyBit) == 0u) {
            return false;
        }
        const uint32_t nextPacked = (readIdx_ & 0x3u);
        const uint32_t prev = packed_.exchange(nextPacked, std::memory_order_acq_rel);
        readIdx_ = prev & 0x3u;
        out = slots_[readIdx_];
        return true;
    }

    /* Non-RT snapshot peek for getter APIs (race-free atomic-word seqlock) */
    T peekLatest() const noexcept {
        alignas(uint64_t) unsigned char raw[kRawBytes]{};
        for (;;) {
            const uint64_t seq1 = peekSeq_.load(std::memory_order_acquire);
            if ((seq1 & 1u) != 0u) {
                continue;
            }
            for (size_t i = 0; i < kWordCount; ++i) {
                const uint64_t word = peekWords_[i].load(std::memory_order_relaxed);
                std::memcpy(raw + i * sizeof(uint64_t), &word, sizeof(uint64_t));
            }
            std::atomic_thread_fence(std::memory_order_acquire);
            const uint64_t seq2 = peekSeq_.load(std::memory_order_relaxed);
            if (seq1 == seq2) {
                T out{};
                std::memcpy(&out, raw, sizeof(T));
                return out;
            }
        }
    }

private:
    static constexpr uint32_t kDirtyBit = 0x80000000u;
    static constexpr size_t kWordCount = (sizeof(T) + sizeof(uint64_t) - 1u) / sizeof(uint64_t);
    static constexpr size_t kRawBytes = kWordCount * sizeof(uint64_t);

    void writePeekSnapshot(const T& value) noexcept {
        const uint64_t s = peekSeq_.load(std::memory_order_relaxed);
        peekSeq_.store(s + 1u, std::memory_order_relaxed); // odd: write in progress
        std::atomic_thread_fence(std::memory_order_release);

        alignas(uint64_t) unsigned char raw[kRawBytes]{};
        std::memcpy(raw, &value, sizeof(T));
        for (size_t i = 0; i < kWordCount; ++i) {
            uint64_t word = 0u;
            std::memcpy(&word, raw + i * sizeof(uint64_t), sizeof(uint64_t));
            peekWords_[i].store(word, std::memory_order_relaxed);
        }

        peekSeq_.store(s + 2u, std::memory_order_release); // even: snapshot complete
    }

    std::array<T, 3> slots_{};
    uint32_t writeIdx_ = 0u;
    uint32_t readIdx_ = 2u;
    std::atomic<uint32_t> packed_{1u};

    std::atomic<uint64_t> peekSeq_{0u};
    std::array<std::atomic<uint64_t>, kWordCount> peekWords_{};
};

/* 64-bit Stereo Biquad DF2T using SimdDouble2 */
struct BiquadCoeffsD {
    double b0 = 1.0;
    double b1 = 0.0;
    double b2 = 0.0;
    double a1 = 0.0;
    double a2 = 0.0;
    bool isIdentity = true;

    double magnitudeAt(double freqHz, double sampleRate) const noexcept {
        if (isIdentity || sampleRate <= 0.0) {
            return 1.0;
        }
        const double w = kTwoPi * clampDouble(freqHz, 1.0, sampleRate * 0.499) / sampleRate;
        const double cosW = std::cos(w);
        const double sinW = std::sin(w);
        const double cos2W = std::cos(2.0 * w);
        const double sin2W = std::sin(2.0 * w);

        const double numRe = b0 + b1 * cosW + b2 * cos2W;
        const double numIm = -(b1 * sinW + b2 * sin2W);
        const double denRe = 1.0 + a1 * cosW + a2 * cos2W;
        const double denIm = -(a1 * sinW + a2 * sin2W);

        const double numMagSq = numRe * numRe + numIm * numIm;
        const double denMagSq = denRe * denRe + denIm * denIm;
        if (denMagSq <= 1.0e-24) {
            return 1.0;
        }
        return std::sqrt(numMagSq / denMagSq);
    }
};

class StereoBiquadD {
public:
    void reset() noexcept {
        z1_ = SimdDouble2(0.0, 0.0);
        z2_ = SimdDouble2(0.0, 0.0);
    }

    void setCoeffs(const BiquadCoeffsD& c) noexcept {
        c_ = c;
    }

    const BiquadCoeffsD& coeffs() const noexcept {
        return c_;
    }

    static BiquadCoeffsD makeIdentity() noexcept {
        return BiquadCoeffsD{1.0, 0.0, 0.0, 0.0, 0.0, true};
    }

    static BiquadCoeffsD makeFilter(
        EqCoreFilterType type,
        double sampleRate,
        double freqHz,
        double gainDb,
        double q
    ) noexcept {
        const double sr = clampDouble(sampleRate, 8000.0, 384000.0);
        const double fc = clampDouble(freqHz, 10.0, sr * 0.485);
        const double safeQ = clampDouble(q, 0.1, 30.0);
        const double safeGain = clampDouble(gainDb, -30.0, 30.0);

        if ((type == EQ_FILTER_PEAK || type == EQ_FILTER_LOW_SHELF || type == EQ_FILTER_HIGH_SHELF)
            && std::fabs(safeGain) < 1.0e-4) {
            return makeIdentity();
        }

        const double w0 = kTwoPi * fc / sr;
        const double cosW0 = std::cos(w0);
        const double sinW0 = std::sin(w0);
        const double alpha = sinW0 / (2.0 * safeQ);
        const double A = std::pow(10.0, safeGain / 40.0);

        double b0 = 1.0, b1 = 0.0, b2 = 0.0;
        double a0 = 1.0, a1 = 0.0, a2 = 0.0;

        switch (type) {
            case EQ_FILTER_PEAK: {
                b0 = 1.0 + alpha * A;
                b1 = -2.0 * cosW0;
                b2 = 1.0 - alpha * A;
                a0 = 1.0 + alpha / A;
                a1 = -2.0 * cosW0;
                a2 = 1.0 - alpha / A;
                break;
            }
            case EQ_FILTER_LOW_SHELF: {
                const double sqrtA2Alpha = 2.0 * std::sqrt(A) * alpha;
                b0 = A * ((A + 1.0) - (A - 1.0) * cosW0 + sqrtA2Alpha);
                b1 = 2.0 * A * ((A - 1.0) - (A + 1.0) * cosW0);
                b2 = A * ((A + 1.0) - (A - 1.0) * cosW0 - sqrtA2Alpha);
                a0 = (A + 1.0) + (A - 1.0) * cosW0 + sqrtA2Alpha;
                a1 = -2.0 * ((A - 1.0) + (A + 1.0) * cosW0);
                a2 = (A + 1.0) + (A - 1.0) * cosW0 - sqrtA2Alpha;
                break;
            }
            case EQ_FILTER_HIGH_SHELF: {
                const double sqrtA2Alpha = 2.0 * std::sqrt(A) * alpha;
                b0 = A * ((A + 1.0) + (A - 1.0) * cosW0 + sqrtA2Alpha);
                b1 = -2.0 * A * ((A - 1.0) + (A + 1.0) * cosW0);
                b2 = A * ((A + 1.0) + (A - 1.0) * cosW0 - sqrtA2Alpha);
                a0 = (A + 1.0) - (A - 1.0) * cosW0 + sqrtA2Alpha;
                a1 = 2.0 * ((A - 1.0) - (A + 1.0) * cosW0);
                a2 = (A + 1.0) - (A - 1.0) * cosW0 - sqrtA2Alpha;
                break;
            }
            case EQ_FILTER_NOTCH: {
                b0 = 1.0;
                b1 = -2.0 * cosW0;
                b2 = 1.0;
                a0 = 1.0 + alpha;
                a1 = -2.0 * cosW0;
                a2 = 1.0 - alpha;
                break;
            }
            case EQ_FILTER_HPF: {
                b0 = (1.0 + cosW0) * 0.5;
                b1 = -(1.0 + cosW0);
                b2 = (1.0 + cosW0) * 0.5;
                a0 = 1.0 + alpha;
                a1 = -2.0 * cosW0;
                a2 = 1.0 - alpha;
                break;
            }
            case EQ_FILTER_LPF: {
                b0 = (1.0 - cosW0) * 0.5;
                b1 = 1.0 - cosW0;
                b2 = (1.0 - cosW0) * 0.5;
                a0 = 1.0 + alpha;
                a1 = -2.0 * cosW0;
                a2 = 1.0 - alpha;
                break;
            }
            case EQ_FILTER_BANDPASS: {
                b0 = alpha;
                b1 = 0.0;
                b2 = -alpha;
                a0 = 1.0 + alpha;
                a1 = -2.0 * cosW0;
                a2 = 1.0 - alpha;
                break;
            }
            case EQ_FILTER_ALLPASS: {
                b0 = 1.0 - alpha;
                b1 = -2.0 * cosW0;
                b2 = 1.0 + alpha;
                a0 = 1.0 + alpha;
                a1 = -2.0 * cosW0;
                a2 = 1.0 - alpha;
                break;
            }
        }

        if (!std::isfinite(a0) || !std::isfinite(b0) || !std::isfinite(b1) ||
            !std::isfinite(b2) || !std::isfinite(a1) || !std::isfinite(a2) ||
            std::fabs(a0) < 1.0e-18) {
            return makeIdentity();
        }
        const double invA0 = 1.0 / a0;
        return BiquadCoeffsD{
            b0 * invA0,
            b1 * invA0,
            b2 * invA0,
            a1 * invA0,
            a2 * invA0,
            false
        };
    }

    inline SimdDouble2 processStereo(const SimdDouble2& x) noexcept {
        if (c_.isIdentity) {
            return x;
        }
        const SimdDouble2 b0v = SimdDouble2::splat(c_.b0);
        const SimdDouble2 b1v = SimdDouble2::splat(c_.b1);
        const SimdDouble2 b2v = SimdDouble2::splat(c_.b2);
        const SimdDouble2 a1v = SimdDouble2::splat(c_.a1);
        const SimdDouble2 a2v = SimdDouble2::splat(c_.a2);

        const SimdDouble2 y = SimdDouble2::fma(b0v, x, z1_);
        const SimdDouble2 nz1 = SimdDouble2::fma(b1v, x, z2_) - (a1v * y);
        const SimdDouble2 nz2 = (b2v * x) - (a2v * y);
        z1_ = nz1.sanitized();
        z2_ = nz2.sanitized();
        return y;
    }

    inline void processBlock(double* left, double* right, uint32_t frames) noexcept {
        if (c_.isIdentity) {
            return;
        }
        const SimdDouble2 b0v = SimdDouble2::splat(c_.b0);
        const SimdDouble2 b1v = SimdDouble2::splat(c_.b1);
        const SimdDouble2 b2v = SimdDouble2::splat(c_.b2);
        const SimdDouble2 a1v = SimdDouble2::splat(c_.a1);
        const SimdDouble2 a2v = SimdDouble2::splat(c_.a2);

        SimdDouble2 z1 = z1_;
        SimdDouble2 z2 = z2_;

        for (uint32_t i = 0; i < frames; ++i) {
            const SimdDouble2 x(left[i], right[i]);
            const SimdDouble2 y = SimdDouble2::fma(b0v, x, z1);
            z1 = SimdDouble2::fma(b1v, x, z2) - (a1v * y);
            z2 = (b2v * x) - (a2v * y);
            left[i] = y.left();
            right[i] = y.right();
        }
        z1_ = z1.sanitized();
        z2_ = z2.sanitized();
    }

private:
    BiquadCoeffsD c_{};
    SimdDouble2 z1_{0.0, 0.0};
    SimdDouble2 z2_{0.0, 0.0};
};

/* Mono 64-bit Biquad DF2T (used for M/S independent paths and detector sidechains) */
class MonoBiquadD {
public:
    void reset() noexcept {
        z1_ = 0.0;
        z2_ = 0.0;
    }

    void setCoeffs(const BiquadCoeffsD& c) noexcept {
        c_ = c;
    }

    const BiquadCoeffsD& coeffs() const noexcept {
        return c_;
    }

    inline double process(double x) noexcept {
        if (c_.isIdentity) {
            return x;
        }
        const double y = c_.b0 * x + z1_;
        z1_ = sanitizeSample(c_.b1 * x - c_.a1 * y + z2_);
        z2_ = sanitizeSample(c_.b2 * x - c_.a2 * y);
        return y;
    }

private:
    BiquadCoeffsD c_{};
    double z1_ = 0.0;
    double z2_ = 0.0;
};

/* Pre-allocated iterative Radix-2 Cooley-Tukey FFT in 64-bit double precision.
 * Zero heap allocations during forward() / inverse(). */
class Radix2FftD {
public:
    void prepare(uint32_t size) noexcept {
        uint32_t n = 16u;
        while (n < size && n < (1u << 16)) {
            n <<= 1u;
        }
        if (n == size_ && !bitRev_.empty()) {
            return;
        }
        size_ = n;
        uint32_t bits = 0;
        for (uint32_t tmp = size_; tmp > 1u; tmp >>= 1u) {
            ++bits;
        }

        bitRev_.assign(size_, 0u);
        for (uint32_t i = 0; i < size_; ++i) {
            uint32_t rev = 0u;
            uint32_t x = i;
            for (uint32_t b = 0; b < bits; ++b) {
                rev = (rev << 1u) | (x & 1u);
                x >>= 1u;
            }
            bitRev_[i] = rev;
        }

        const uint32_t half = size_ >> 1u;
        cosTable_.assign(half, 0.0);
        sinTable_.assign(half, 0.0);
        for (uint32_t k = 0; k < half; ++k) {
            const double angle = -kTwoPi * static_cast<double>(k) / static_cast<double>(size_);
            cosTable_[k] = std::cos(angle);
            sinTable_[k] = std::sin(angle);
        }
    }

    uint32_t size() const noexcept { return size_; }

    void forward(double* real, double* imag) const noexcept {
        transform(real, imag, false);
    }

    void inverse(double* real, double* imag) const noexcept {
        transform(real, imag, true);
    }

private:
    void transform(double* real, double* imag, bool isInverse) const noexcept {
        if (size_ == 0u) {
            return;
        }
        for (uint32_t i = 0; i < size_; ++i) {
            const uint32_t j = bitRev_[i];
            if (i < j) {
                std::swap(real[i], real[j]);
                std::swap(imag[i], imag[j]);
            }
        }

        const double sign = isInverse ? -1.0 : 1.0;
        for (uint32_t len = 2u; len <= size_; len <<= 1u) {
            const uint32_t halfLen = len >> 1u;
            const uint32_t step = size_ / len;
            for (uint32_t i = 0; i < size_; i += len) {
                uint32_t twIdx = 0u;
                for (uint32_t j = 0; j < halfLen; ++j) {
                    const double wr = cosTable_[twIdx];
                    const double wi = sign * sinTable_[twIdx];
                    twIdx += step;

                    const uint32_t u = i + j;
                    const uint32_t v = u + halfLen;
                    const double tr = wr * real[v] - wi * imag[v];
                    const double ti = wr * imag[v] + wi * real[v];

                    real[v] = real[u] - tr;
                    imag[v] = imag[u] - ti;
                    real[u] += tr;
                    imag[u] += ti;
                }
            }
        }

        if (isInverse) {
            const double invN = 1.0 / static_cast<double>(size_);
            for (uint32_t i = 0; i < size_; ++i) {
                real[i] *= invN;
                imag[i] *= invN;
            }
        }
    }

    uint32_t size_ = 0;
    std::vector<uint32_t> bitRev_;
    std::vector<double> cosTable_;
    std::vector<double> sinTable_;
};

} // namespace equiliser::core

#endif /* EQUILISER_CORE_SIMD_MATH_HPP */
