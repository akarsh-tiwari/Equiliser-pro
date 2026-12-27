#include "equiliser_core.h"
#include "simd_math.hpp"

#include <algorithm>
#include <cctype>
#include <cmath>
#include <cstdio>
#include <cstdlib>
#include <cstring>
#include <string>
#include <string_view>

namespace {

using equiliser::core::clampDouble;

std::string toLowerCopy(std::string_view sv) {
    std::string out;
    out.reserve(sv.size());
    for (char c : sv) {
        out.push_back(static_cast<char>(std::tolower(static_cast<unsigned char>(c))));
    }
    return out;
}

std::string_view trimView(std::string_view sv) {
    while (!sv.empty() && std::isspace(static_cast<unsigned char>(sv.front()))) {
        sv.remove_prefix(1);
    }
    while (!sv.empty() && std::isspace(static_cast<unsigned char>(sv.back()))) {
        sv.remove_suffix(1);
    }
    return sv;
}

bool parseDoubleAt(const char* ptr, double& outVal, const char** endOut = nullptr) noexcept {
    if (!ptr) {
        return false;
    }
    while (*ptr != '\0' && (std::isspace(static_cast<unsigned char>(*ptr)) || *ptr == ':' || *ptr == '=')) {
        ++ptr;
    }
    char* endPtr = nullptr;
    const double val = std::strtod(ptr, &endPtr);
    if (endPtr == ptr || !std::isfinite(val)) {
        return false;
    }
    outVal = val;
    if (endOut) {
        *endOut = endPtr;
    }
    return true;
}

bool findKeywordDouble(const std::string& lowerLine, const char* keyword, double& outVal) noexcept {
    const size_t kwLen = std::strlen(keyword);
    size_t pos = 0;
    while ((pos = lowerLine.find(keyword, pos)) != std::string::npos) {
        const bool leftOk = (pos == 0) || !std::isalnum(static_cast<unsigned char>(lowerLine[pos - 1]));
        const size_t after = pos + kwLen;
        const bool rightOk = (after >= lowerLine.size()) || !std::isalnum(static_cast<unsigned char>(lowerLine[after]));
        if (leftOk && rightOk) {
            if (parseDoubleAt(lowerLine.c_str() + after, outVal)) {
                return true;
            }
        }
        pos = after;
    }
    return false;
}

EqCoreFilterType parseFilterTypeToken(const std::string& lowerToken) noexcept {
    if (lowerToken == "pk" || lowerToken == "peq" || lowerToken == "peak" || lowerToken == "peaking" || lowerToken == "bell") {
        return EQ_FILTER_PEAK;
    }
    if (lowerToken == "ls" || lowerToken == "lsc" || lowerToken == "lowshelf" || lowerToken == "low_shelf" || lowerToken == "low-shelf") {
        return EQ_FILTER_LOW_SHELF;
    }
    if (lowerToken == "hs" || lowerToken == "hsc" || lowerToken == "highshelf" || lowerToken == "high_shelf" || lowerToken == "high-shelf") {
        return EQ_FILTER_HIGH_SHELF;
    }
    if (lowerToken == "no" || lowerToken == "notch") {
        return EQ_FILTER_NOTCH;
    }
    if (lowerToken == "hp" || lowerToken == "hpq" || lowerToken == "hpf" || lowerToken == "highpass" || lowerToken == "high_pass" || lowerToken == "high-pass") {
        return EQ_FILTER_HPF;
    }
    if (lowerToken == "lp" || lowerToken == "lpq" || lowerToken == "lpf" || lowerToken == "lowpass" || lowerToken == "low_pass" || lowerToken == "low-pass") {
        return EQ_FILTER_LPF;
    }
    if (lowerToken == "bp" || lowerToken == "bandpass") {
        return EQ_FILTER_BANDPASS;
    }
    if (lowerToken == "ap" || lowerToken == "allpass") {
        return EQ_FILTER_ALLPASS;
    }
    return EQ_FILTER_PEAK;
}

double bwOctavesToQ(double bwOct) noexcept {
    const double bw = clampDouble(bwOct, 0.05, 8.0);
    const double twoPow = std::pow(2.0, bw);
    const double denom = twoPow - 1.0;
    if (denom <= 1.0e-6) {
        return 1.41;
    }
    return clampDouble(std::sqrt(twoPow) / denom, 0.1, 30.0);
}

bool parseRoonJsonPeq(const std::string& text, EqCoreParsedPeq* out) noexcept {
    // Exception-free lightweight JSON scanner for Roon PEQ arrays/objects:
    // {"preamp": -2.5, "bands": [{"type": "peak", "frequency": 1000, "gain": 3.5, "q": 1.41, "enabled": true}]}
    const std::string lower = toLowerCopy(text);
    double preamp = 0.0;
    if (findKeywordDouble(lower, "\"preamp\"", preamp) || findKeywordDouble(lower, "\"preamp_db\"", preamp)) {
        out->preamp_db = clampDouble(preamp, -24.0, 24.0);
    }

    size_t pos = 0;
    while (pos < lower.size() && out->band_count < EQ_CORE_PRO_PEQ_MAX_BANDS) {
        const size_t objStart = lower.find('{', pos);
        if (objStart == std::string::npos) {
            break;
        }
        const size_t objEnd = lower.find('}', objStart);
        if (objEnd == std::string::npos) {
            break;
        }
        const std::string chunk = lower.substr(objStart, objEnd - objStart + 1);
        pos = objEnd + 1;

        double freq = 0.0;
        if (!findKeywordDouble(chunk, "\"frequency\"", freq) &&
            !findKeywordDouble(chunk, "\"freq\"", freq) &&
            !findKeywordDouble(chunk, "\"fc\"", freq)) {
            continue;
        }

        double gain = 0.0;
        findKeywordDouble(chunk, "\"gain\"", gain);
        if (gain == 0.0) {
            findKeywordDouble(chunk, "\"gain_db\"", gain);
        }

        double q = 1.41;
        if (!findKeywordDouble(chunk, "\"q\"", q)) {
            double bw = 0.0;
            if (findKeywordDouble(chunk, "\"bw\"", bw)) {
                q = bwOctavesToQ(bw);
            }
        }

        int32_t enabled = 1;
        const size_t enPos = chunk.find("\"enabled\"");
        if (enPos != std::string::npos) {
            const size_t falsePos = chunk.find("false", enPos);
            const size_t commaPos = chunk.find(',', enPos);
            if (falsePos != std::string::npos && (commaPos == std::string::npos || falsePos < commaPos)) {
                enabled = 0;
            }
        }

        EqCoreFilterType fType = EQ_FILTER_PEAK;
        const size_t typePos = chunk.find("\"type\"");
        if (typePos != std::string::npos) {
            const size_t colon = chunk.find(':', typePos);
            const size_t q1 = (colon != std::string::npos) ? chunk.find('"', colon + 1) : std::string::npos;
            const size_t q2 = (q1 != std::string::npos) ? chunk.find('"', q1 + 1) : std::string::npos;
            if (q1 != std::string::npos && q2 != std::string::npos && q2 > q1 + 1) {
                fType = parseFilterTypeToken(chunk.substr(q1 + 1, q2 - q1 - 1));
            }
        }

        EqCoreBandParam& bp = out->bands[out->band_count++];
        bp.enabled = enabled;
        bp.type = static_cast<int32_t>(fType);
        bp.frequency_hz = clampDouble(freq, 10.0, 22000.0);
        bp.gain_db = clampDouble(gain, -24.0, 24.0);
        bp.q = clampDouble(q, 0.1, 30.0);
    }

    return out->band_count > 0;
}

const char* apoTypeCode(int32_t type) noexcept {
    switch (static_cast<EqCoreFilterType>(type)) {
        case EQ_FILTER_PEAK: return "PK";
        case EQ_FILTER_LOW_SHELF: return "LSC";
        case EQ_FILTER_HIGH_SHELF: return "HSC";
        case EQ_FILTER_NOTCH: return "NO";
        case EQ_FILTER_HPF: return "HPQ";
        case EQ_FILTER_LPF: return "LPQ";
        case EQ_FILTER_BANDPASS: return "BP";
        case EQ_FILTER_ALLPASS: return "AP";
    }
    return "PK";
}

} // namespace

extern "C" {

EQ_CORE_API int32_t eq_core_parse_peq_text(
    const char* text,
    size_t text_len,
    int32_t format_hint,
    EqCoreParsedPeq* out_result
) {
    if (!text || !out_result) {
        return EQ_CORE_ERR_INVALID_ARG;
    }
    std::memset(out_result, 0, sizeof(EqCoreParsedPeq));
    if (text_len == 0) {
        text_len = std::strlen(text);
    }
    if (text_len == 0) {
        return EQ_CORE_ERR_PARSE_FAILED;
    }

    const std::string full(text, text_len);
    const std::string_view trimmed = trimView(full);
    if (trimmed.empty()) {
        return EQ_CORE_ERR_PARSE_FAILED;
    }

    if (format_hint == EQ_FORMAT_ROON || trimmed.front() == '{' || trimmed.front() == '[') {
        if (parseRoonJsonPeq(full, out_result)) {
            return EQ_CORE_OK;
        }
        if (format_hint == EQ_FORMAT_ROON && (trimmed.front() == '{' || trimmed.front() == '[')) {
            return EQ_CORE_ERR_PARSE_FAILED;
        }
    }

    // Line-by-line parser supporting Equalizer APO (.txt), Peace EQ, and plain-text Roon PEQ
    bool sawPreamp = false;
    size_t lineStart = 0;
    while (lineStart < full.size()) {
        size_t lineEnd = full.find('\n', lineStart);
        if (lineEnd == std::string::npos) {
            lineEnd = full.size();
        }
        std::string_view rawLine(full.data() + lineStart, lineEnd - lineStart);
        lineStart = lineEnd + 1;

        rawLine = trimView(rawLine);
        if (rawLine.empty() || rawLine.front() == '#' || rawLine.front() == ';') {
            continue;
        }
        const std::string lower = toLowerCopy(rawLine);

        if (lower.rfind("preamp", 0) == 0) {
            double preampVal = 0.0;
            const size_t colon = lower.find(':');
            const char* numStart = (colon != std::string::npos) ? (lower.c_str() + colon + 1) : (lower.c_str() + 6);
            if (parseDoubleAt(numStart, preampVal)) {
                out_result->preamp_db = clampDouble(preampVal, -24.0, 24.0);
                sawPreamp = true;
            }
            continue;
        }

        if (out_result->band_count >= EQ_CORE_PRO_PEQ_MAX_BANDS) {
            continue;
        }

        const bool isApoFilterLine = (lower.rfind("filter", 0) == 0);
        const bool isRoonPlainLine = (lower.rfind("peak", 0) == 0 ||
                                      lower.rfind("low shelf", 0) == 0 ||
                                      lower.rfind("high shelf", 0) == 0 ||
                                      lower.rfind("lowshelf", 0) == 0 ||
                                      lower.rfind("highshelf", 0) == 0 ||
                                      lower.rfind("high pass", 0) == 0 ||
                                      lower.rfind("low pass", 0) == 0 ||
                                      lower.rfind("notch", 0) == 0);

        if (!isApoFilterLine && !isRoonPlainLine) {
            continue;
        }

        int32_t enabled = 1;
        EqCoreFilterType fType = EQ_FILTER_PEAK;
        double freqHz = 0.0;
        double gainDb = 0.0;
        double qVal = 1.41;

        if (isApoFilterLine) {
            // Check ON / OFF status
            if (lower.find(" off ") != std::string::npos || lower.find(": off") != std::string::npos) {
                enabled = 0;
            }
            // Detect filter type tokens
            if (lower.find(" lsc ") != std::string::npos || lower.find(" ls ") != std::string::npos) {
                fType = EQ_FILTER_LOW_SHELF;
            } else if (lower.find(" hsc ") != std::string::npos || lower.find(" hs ") != std::string::npos) {
                fType = EQ_FILTER_HIGH_SHELF;
            } else if (lower.find(" hpq ") != std::string::npos || lower.find(" hp ") != std::string::npos) {
                fType = EQ_FILTER_HPF;
            } else if (lower.find(" lpq ") != std::string::npos || lower.find(" lp ") != std::string::npos) {
                fType = EQ_FILTER_LPF;
            } else if (lower.find(" no ") != std::string::npos || lower.find(" notch ") != std::string::npos) {
                fType = EQ_FILTER_NOTCH;
            } else if (lower.find(" bp ") != std::string::npos) {
                fType = EQ_FILTER_BANDPASS;
            } else if (lower.find(" ap ") != std::string::npos) {
                fType = EQ_FILTER_ALLPASS;
            } else {
                fType = EQ_FILTER_PEAK;
            }

            if (!findKeywordDouble(lower, "fc", freqHz)) {
                continue;
            }
            findKeywordDouble(lower, "gain", gainDb);
            if (!findKeywordDouble(lower, "q", qVal)) {
                double bwOct = 0.0;
                if (findKeywordDouble(lower, "bw oct", bwOct) || findKeywordDouble(lower, "bw", bwOct)) {
                    qVal = bwOctavesToQ(bwOct);
                }
            }
        } else {
            // Roon plain-text format: "Peak 1000 Hz +3.5 dB Q 1.41" or "Low Shelf 80 Hz +4.0 dB Q 0.71"
            const char* cursor = lower.c_str();
            if (lower.rfind("low shelf", 0) == 0) {
                fType = EQ_FILTER_LOW_SHELF;
                cursor += 9;
            } else if (lower.rfind("high shelf", 0) == 0) {
                fType = EQ_FILTER_HIGH_SHELF;
                cursor += 10;
            } else if (lower.rfind("lowshelf", 0) == 0) {
                fType = EQ_FILTER_LOW_SHELF;
                cursor += 8;
            } else if (lower.rfind("highshelf", 0) == 0) {
                fType = EQ_FILTER_HIGH_SHELF;
                cursor += 9;
            } else if (lower.rfind("high pass", 0) == 0) {
                fType = EQ_FILTER_HPF;
                cursor += 9;
            } else if (lower.rfind("low pass", 0) == 0) {
                fType = EQ_FILTER_LPF;
                cursor += 8;
            } else if (lower.rfind("notch", 0) == 0) {
                fType = EQ_FILTER_NOTCH;
                cursor += 5;
            } else {
                fType = EQ_FILTER_PEAK;
                cursor += 4;
            }

            const char* afterFreq = nullptr;
            if (!parseDoubleAt(cursor, freqHz, &afterFreq)) {
                continue;
            }
            // Skip optional "hz"
            while (*afterFreq != '\0' && (std::isspace(static_cast<unsigned char>(*afterFreq)) || *afterFreq == 'h' || *afterFreq == 'z')) {
                ++afterFreq;
            }
            const char* afterGain = afterFreq;
            parseDoubleAt(afterFreq, gainDb, &afterGain);
            findKeywordDouble(lower, "q", qVal);
        }

        EqCoreBandParam& bp = out_result->bands[out_result->band_count++];
        bp.enabled = enabled;
        bp.type = static_cast<int32_t>(fType);
        bp.frequency_hz = clampDouble(freqHz, 10.0, 22000.0);
        bp.gain_db = clampDouble(gainDb, -24.0, 24.0);
        bp.q = clampDouble(qVal, 0.1, 30.0);
    }

    return (out_result->band_count > 0 || sawPreamp) ? EQ_CORE_OK : EQ_CORE_ERR_PARSE_FAILED;
}

EQ_CORE_API int32_t eq_core_export_apo_text(
    const EqCoreParams* params,
    char* out_buffer,
    size_t out_buffer_capacity,
    size_t* out_written_len
) {
    if (!params || !out_buffer || out_buffer_capacity == 0) {
        return EQ_CORE_ERR_INVALID_ARG;
    }

    std::string out;
    out.reserve(1024);

    char line[192];
    std::snprintf(line, sizeof(line), "Preamp: %.2f dB\n", clampDouble(params->preamp_db, -24.0, 24.0));
    out += line;

    int filterIdx = 1;
    if (params->iso_eq_enabled != 0) {
        for (int i = 0; i < EQ_CORE_ISO_BAND_COUNT; ++i) {
            const double g = clampDouble(params->iso_gains_db[i], -24.0, 24.0);
            if (std::fabs(g) >= 0.01) {
                std::snprintf(
                    line, sizeof(line),
                    "Filter %d: ON PK Fc %.2f Hz Gain %.2f dB Q 1.41\n",
                    filterIdx++,
                    equiliser::core::kIsoBandFrequencies[i],
                    g
                );
                out += line;
            }
        }
    }

    if (params->pro_peq_enabled != 0) {
        const int count = std::clamp(params->pro_peq_band_count, 0, EQ_CORE_PRO_PEQ_MAX_BANDS);
        for (int i = 0; i < count; ++i) {
            const auto& bp = params->pro_peq_bands[i];
            std::snprintf(
                line, sizeof(line),
                "Filter %d: %s %s Fc %.2f Hz Gain %.2f dB Q %.3f\n",
                filterIdx++,
                bp.enabled != 0 ? "ON" : "OFF",
                apoTypeCode(bp.type),
                clampDouble(bp.frequency_hz, 10.0, 22000.0),
                clampDouble(bp.gain_db, -24.0, 24.0),
                clampDouble(bp.q, 0.1, 30.0)
            );
            out += line;
        }
    }

    if (out.size() + 1 > out_buffer_capacity) {
        if (out_written_len) {
            *out_written_len = out.size();
        }
        return EQ_CORE_ERR_BUFFER_TOO_SMALL;
    }

    std::memcpy(out_buffer, out.data(), out.size() + 1);
    if (out_written_len) {
        *out_written_len = out.size();
    }
    return EQ_CORE_OK;
}

} // extern "C"
