#include <napi.h>
#include <algorithm>
#include <array>
#include <atomic>
#include <cctype>
#include <chrono>
#include <cmath>
#include <cstdint>
#include <cstdlib>
#include <cstring>
#include <fstream>
#include <mutex>
#include <sstream>
#include <string>
#include <thread>
#include <vector>

#include "equiliser_core.h"

#ifdef _WIN32
#ifndef WIN32_LEAN_AND_MEAN
#define WIN32_LEAN_AND_MEAN
#endif
#ifndef NOMINMAX
#define NOMINMAX
#endif
#include <windows.h>
#include <initguid.h>
#include <mmdeviceapi.h>
#include <audioclient.h>
#include <audiopolicy.h>
#include <endpointvolume.h>
#include <avrt.h>
#include <functiondiscoverykeys_devpkey.h>
#include <ksmedia.h>
#endif

namespace {

constexpr double kPi = 3.14159265358979323846;
constexpr int kNumBands = 10;
constexpr int kSpectrumBins = 32;
constexpr int kLookaheadFrames = 64;
constexpr int kLookaheadMask = kLookaheadFrames - 1;
constexpr int kBinauralDelayCap = 2048;
constexpr int kBinauralDelayMask = kBinauralDelayCap - 1;
constexpr double kCeilingLinear = 0.9440608762859234; // -0.5 dBFS
constexpr double kCrossfadeDurationSec = 0.450;
constexpr double kLimiterKneeStartDb = -3.0;
constexpr double kLimiterKneeWidthDb = 2.5;
constexpr double kIdleAutoSuspendSec = 15.0 * 60.0;   // 15 minutes silence auto-suspend
constexpr double kIsoFreqs[kNumBands] = {31.0, 62.0, 125.0, 250.0, 500.0, 1000.0, 2000.0, 4000.0, 8000.0, 16000.0};

struct Biquad {
  double b0 = 1.0, b1 = 0.0, b2 = 0.0, a1 = 0.0, a2 = 0.0;
  double z1L = 0.0, z2L = 0.0, z1R = 0.0, z2R = 0.0;

  void resetState() {
    z1L = z2L = z1R = z2R = 0.0;
  }

  void setIdentity() {
    b0 = 1.0; b1 = 0.0; b2 = 0.0; a1 = 0.0; a2 = 0.0;
  }

  void setPeaking(double fs, double fc, double gainDb, double q) {
    if (std::abs(gainDb) < 0.005 || fc >= fs * 0.48) {
      setIdentity();
      return;
    }
    const double A = std::pow(10.0, gainDb / 40.0);
    const double w0 = 2.0 * kPi * fc / fs;
    const double cosW0 = std::cos(w0);
    const double alpha = std::sin(w0) / (2.0 * std::clamp(q, 0.25, 8.0));
    const double a0 = 1.0 + alpha / A;
    b0 = (1.0 + alpha * A) / a0;
    b1 = (-2.0 * cosW0) / a0;
    b2 = (1.0 - alpha * A) / a0;
    a1 = (-2.0 * cosW0) / a0;
    a2 = (1.0 - alpha / A) / a0;
  }

  void setLowShelf(double fs, double fc, double gainDb) {
    if (std::abs(gainDb) < 0.01) {
      setIdentity();
      return;
    }
    const double A = std::pow(10.0, gainDb / 40.0);
    const double w0 = 2.0 * kPi * fc / fs;
    const double cosW0 = std::cos(w0);
    const double alpha = std::sin(w0) / (2.0 * 0.72);
    const double twoSqrtAAlpha = 2.0 * std::sqrt(A) * alpha;
    const double a0 = (A + 1.0) + (A - 1.0) * cosW0 + twoSqrtAAlpha;
    b0 = (A * ((A + 1.0) - (A - 1.0) * cosW0 + twoSqrtAAlpha)) / a0;
    b1 = (2.0 * A * ((A - 1.0) - (A + 1.0) * cosW0)) / a0;
    b2 = (A * ((A + 1.0) - (A - 1.0) * cosW0 - twoSqrtAAlpha)) / a0;
    a1 = (-2.0 * ((A - 1.0) + (A + 1.0) * cosW0)) / a0;
    a2 = ((A + 1.0) + (A - 1.0) * cosW0 - twoSqrtAAlpha) / a0;
  }

  void setHighPass(double fs, double fc) {
    const double cutoff = std::clamp(fc, 10.0, fs * 0.45);
    const double w0 = 2.0 * kPi * cutoff / fs;
    const double cosW0 = std::cos(w0);
    const double alpha = std::sin(w0) / (2.0 * 0.7071067811865476);
    const double a0 = 1.0 + alpha;
    b0 = ((1.0 + cosW0) * 0.5) / a0;
    b1 = -(1.0 + cosW0) / a0;
    b2 = b0;
    a1 = (-2.0 * cosW0) / a0;
    a2 = (1.0 - alpha) / a0;
  }

  double magnitudeDbAt(double freqHz, double fs) const {
    const double w = 2.0 * kPi * std::clamp(freqHz, 16.0, fs * 0.48) / fs;
    const double c1 = std::cos(w);
    const double s1 = std::sin(w);
    const double c2 = std::cos(2.0 * w);
    const double s2 = std::sin(2.0 * w);
    const double numRe = b0 + b1 * c1 + b2 * c2;
    const double numIm = -(b1 * s1 + b2 * s2);
    const double denRe = 1.0 + a1 * c1 + a2 * c2;
    const double denIm = -(a1 * s1 + a2 * s2);
    const double magSq = std::max((numRe * numRe + numIm * numIm) / std::max(denRe * denRe + denIm * denIm, 1e-18), 1e-18);
    return 10.0 * std::log10(magSq);
  }

  inline double processL(double x) {
    const double y = b0 * x + z1L;
    z1L = b1 * x - a1 * y + z2L;
    z2L = b2 * x - a2 * y;
    return y;
  }

  inline double processR(double x) {
    const double y = b0 * x + z1R;
    z1R = b1 * x - a1 * y + z2R;
    z2R = b2 * x - a2 * y;
    return y;
  }
};

struct DspState {
  bool enabled = true;
  double preampDb = 0.0;
  bool autoPreamp = true;
  double lowCutHz = 0.0;
  double bassBoostPercent = 0.0;
  double virtualizerPercent = 0.0;
  bool orbit3dEnabled = false;
  double orbit3dSpeedHz = 0.14;
  double orbit3dDepthPercent = 80.0;
  double stereoBalance = 0.0;
  bool limiterEnabled = true;
  bool mbcEnabled = true;
  double bandGains[kNumBands] = {0};
  double bandQs[kNumBands] = {1.41, 1.41, 1.41, 1.41, 1.41, 1.41, 1.41, 1.41, 1.41, 1.41};
  bool bandEnabled[kNumBands] = {true, true, true, true, true, true, true, true, true, true};
  double autoEqGains[kNumBands] = {0};
  double autoEqQs[kNumBands] = {1.41, 1.41, 1.41, 1.41, 1.41, 1.41, 1.41, 1.41, 1.41, 1.41};
  bool binaural3dEnabled = false;
  double binauralRoomSizePercent = 40.0;
  double binauralSurroundIntensityPercent = 60.0;
  double subBassPunchPercent = 0.0;
  double fidelityEnhancerPercent = 0.0;
  bool nightModeEnabled = false;
  bool karaokeEnabled = false;
  double karaokeVocalCutPercent = 75.0;
  double volumeBoostPercent = 100.0;
  double sleepFadeMultiplier = 1.0;
  bool idleAutoSuspendEnabled = true;
  bool apoIntegration = false;
  std::string renderDeviceId;

  // Part 5: Calibration, Independent L/R Audiogram, Spatial HRTF/BS2B, Hardware Lock
  double targetMorphGains[kNumBands] = {0};
  double matchEqGains[kNumBands] = {0};
  double micCalGains[kNumBands] = {0};
  double leftEarGains[kNumBands] = {0};
  double rightEarGains[kNumBands] = {0};
  bool bs2bEnabled = false;
  double bs2bCutoffHz = 700.0;
  double bs2bFeedDb = 4.5;
  bool hrtfEnabled = false;
  bool headTrackingEnabled = false;
  double hrtfAzimuthDeg = 0.0;
  double hrtfElevationDeg = 0.0;
  double hrtfWet = 0.55;
  bool wasapiExclusiveMode = false;
  uint32_t hardwareSampleRateLockHz = 0;

  // Studio FX & Pro PEQ controls forwarded to core-dsp & APO shared memory
  int32_t phaseMode = EQ_PHASE_MINIMUM;
  bool dynamicEqEnabled = false;
  double dynamicEqThresholdDb = -18.0;
  bool suppressor24BandEnabled = false;
  double resonanceDepth = 0.0;
  bool midSideEqEnabled = false;
  double midGainDb = 0.0;
  double sideGainDb = 0.0;
  double stereoWidth = 1.0;
  bool firConvolverEnabled = false;
  double firConvolverWet = 0.5;
  int32_t exciterMode = EQ_EXCITER_CLEAN_DIGITAL;
  double exciterDrive = 0.0;
};

struct EqCascadeBank {
  Biquad autoEqFilters[kNumBands];
  Biquad highPassFilter;
  Biquad bassShelf;
  Biquad eqFilters[kNumBands];
  Biquad calibrationFilters[kNumBands];
  Biquad matchEqFilters[kNumBands];
  Biquad leftEarFilters[kNumBands];
  Biquad rightEarFilters[kNumBands];
  double preampLin = 1.0;

  void resetStates() {
    highPassFilter.resetState();
    for (int i = 0; i < kNumBands; ++i) {
      autoEqFilters[i].resetState();
      eqFilters[i].resetState();
      calibrationFilters[i].resetState();
      matchEqFilters[i].resetState();
      leftEarFilters[i].resetState();
      rightEarFilters[i].resetState();
    }
    bassShelf.resetState();
  }

  void configureCoefficients(const DspState& cfg, double fs) {
    if (cfg.lowCutHz > 0.0) highPassFilter.setHighPass(fs, cfg.lowCutHz);
    else highPassFilter.setIdentity();
    for (int i = 0; i < kNumBands; ++i) {
      autoEqFilters[i].setPeaking(fs, kIsoFreqs[i], cfg.autoEqGains[i], cfg.autoEqQs[i]);
      eqFilters[i].setPeaking(fs, kIsoFreqs[i], cfg.bandEnabled[i] ? cfg.bandGains[i] : 0.0, cfg.bandQs[i]);
      const double calGain = std::clamp(cfg.targetMorphGains[i] + cfg.micCalGains[i], -15.0, 15.0);
      calibrationFilters[i].setPeaking(fs, kIsoFreqs[i], calGain, 1.41);
      matchEqFilters[i].setPeaking(fs, kIsoFreqs[i], std::clamp(cfg.matchEqGains[i], -12.0, 12.0), 1.41);
      leftEarFilters[i].setPeaking(fs, kIsoFreqs[i], std::clamp(cfg.leftEarGains[i], -12.0, 12.0), 1.41);
      rightEarFilters[i].setPeaking(fs, kIsoFreqs[i], std::clamp(cfg.rightEarGains[i], -12.0, 12.0), 1.41);
    }
    const double shelfDb = (std::clamp(cfg.bassBoostPercent, 0.0, 100.0) / 100.0) * 7.5;
    bassShelf.setLowShelf(fs, 85.0, shelfDb);

    double effPreampDb = std::clamp(cfg.preampDb, -18.0, 15.0);
    if (cfg.autoPreamp) {
      double maxBoostDb = 0.0;
      double weightedLinearSum = 0.0;
      double weightSum = 0.0;
      const double lnMin = std::log(20.0);
      const double lnMax = std::log(20000.0);
      for (int p = 0; p < 96; ++p) {
        const double f = std::exp(lnMin + (static_cast<double>(p) / 95.0) * (lnMax - lnMin));
        double g = bassShelf.magnitudeDbAt(f, fs);
        for (int i = 0; i < kNumBands; ++i) {
          g += autoEqFilters[i].magnitudeDbAt(f, fs);
          g += eqFilters[i].magnitudeDbAt(f, fs);
          g += calibrationFilters[i].magnitudeDbAt(f, fs);
          g += matchEqFilters[i].magnitudeDbAt(f, fs);
          g += std::max(leftEarFilters[i].magnitudeDbAt(f, fs), rightEarFilters[i].magnitudeDbAt(f, fs));
        }
        if (g > maxBoostDb) maxBoostDb = g;
        const double weight = (f >= 200.0 && f <= 4000.0) ? 2.5 : ((f >= 80.0 && f <= 8000.0) ? 1.2 : 0.4);
        weightedLinearSum += std::pow(10.0, g / 20.0) * weight;
        weightSum += weight;
      }
      const double avgLinear = weightSum > 0.0 ? (weightedLinearSum / weightSum) : 1.0;
      const double rmsDeltaDb = 20.0 * std::log10(std::max(avgLinear, 0.1));
      const double rmsCompDb = std::clamp(-rmsDeltaDb * 0.45, -1.8, 3.0);
      const double peakHeadroomDb = maxBoostDb > 6.0 ? -std::min((maxBoostDb - 6.0) * 0.45, 3.0) : 0.0;
      effPreampDb = std::clamp(effPreampDb + rmsCompDb + peakHeadroomDb, -18.0, 15.0);
    }
    preampLin = std::pow(10.0, effPreampDb / 20.0);
  }

  inline void processFrame(double& l, double& r) {
    l = highPassFilter.processL(l);
    r = highPassFilter.processR(r);
    l *= preampLin;
    r *= preampLin;
    for (int i = 0; i < kNumBands; ++i) {
      l = autoEqFilters[i].processL(l);
      r = autoEqFilters[i].processR(r);
    }
    l = bassShelf.processL(l);
    r = bassShelf.processR(r);
    for (int i = 0; i < kNumBands; ++i) {
      l = eqFilters[i].processL(l);
      r = eqFilters[i].processR(r);
    }
    for (int i = 0; i < kNumBands; ++i) {
      l = calibrationFilters[i].processL(l);
      r = calibrationFilters[i].processR(r);
      l = matchEqFilters[i].processL(l);
      r = matchEqFilters[i].processR(r);
      l = leftEarFilters[i].processL(l);
      r = rightEarFilters[i].processR(r);
    }
  }
};

bool hasEqCurveDelta(const DspState& a, const DspState& b) {
  if (std::abs(a.preampDb - b.preampDb) > 0.02) return true;
  if (a.autoPreamp != b.autoPreamp) return true;
  if (std::abs(a.lowCutHz - b.lowCutHz) > 0.5) return true;
  if (std::abs(a.bassBoostPercent - b.bassBoostPercent) > 0.05) return true;
  for (int i = 0; i < kNumBands; ++i) {
    if (a.bandEnabled[i] != b.bandEnabled[i]) return true;
    if (std::abs(a.bandGains[i] - b.bandGains[i]) > 0.02) return true;
    if (std::abs(a.bandQs[i] - b.bandQs[i]) > 0.01) return true;
    if (std::abs(a.autoEqGains[i] - b.autoEqGains[i]) > 0.02) return true;
    if (std::abs(a.autoEqQs[i] - b.autoEqQs[i]) > 0.01) return true;
    if (std::abs(a.targetMorphGains[i] - b.targetMorphGains[i]) > 0.02) return true;
    if (std::abs(a.matchEqGains[i] - b.matchEqGains[i]) > 0.02) return true;
    if (std::abs(a.micCalGains[i] - b.micCalGains[i]) > 0.02) return true;
    if (std::abs(a.leftEarGains[i] - b.leftEarGains[i]) > 0.02) return true;
    if (std::abs(a.rightEarGains[i] - b.rightEarGains[i]) > 0.02) return true;
  }
  return false;
}

class RealTimeDspProcessor {
 public:
  RealTimeDspProcessor() {
    lookaheadL_.fill(0.0);
    lookaheadR_.fill(0.0);
    binauralDelayL_.fill(0.0);
    binauralDelayR_.fill(0.0);
    hrtfDelayL_.fill(0.0);
    hrtfDelayR_.fill(0.0);
  }

  void configure(const DspState& cfg, double sampleRate) {
    const double fs = std::max(8000.0, sampleRate);
    const bool rateChanged = std::abs(fs - sampleRate_) > 1.0;
    const bool eqChanged = !initialized_ || rateChanged || hasEqCurveDelta(cfg_, cfg);
    const bool karaokeChanged = !initialized_ || rateChanged ||
                                cfg_.karaokeEnabled != cfg.karaokeEnabled ||
                                std::abs(cfg_.karaokeVocalCutPercent - cfg.karaokeVocalCutPercent) > 0.2;
    const bool hrtfChanged = !initialized_ || rateChanged ||
                             cfg_.hrtfEnabled != cfg.hrtfEnabled ||
                             cfg_.headTrackingEnabled != cfg.headTrackingEnabled ||
                             std::abs(cfg_.hrtfAzimuthDeg - cfg.hrtfAzimuthDeg) > 0.1 ||
                             std::abs(cfg_.hrtfElevationDeg - cfg.hrtfElevationDeg) > 0.1;

    const bool canCrossfade = initialized_ && !rateChanged && cfg_.enabled && cfg.enabled && eqChanged;
    sampleRate_ = fs;

    if (!initialized_ || rateChanged) {
      activeBank_.configureCoefficients(cfg, fs);
      activeBank_.resetStates();
      crossfadeRemainingFrames_ = 0;
      crossfadeTotalFrames_ = 0;
    } else if (canCrossfade) {
      prevBank_ = activeBank_;
      activeBank_.configureCoefficients(cfg, fs);
      activeBank_.resetStates();
      crossfadeTotalFrames_ = std::max(1, static_cast<int>(kCrossfadeDurationSec * fs));
      crossfadeRemainingFrames_ = crossfadeTotalFrames_;
    } else if (eqChanged) {
      activeBank_.configureCoefficients(cfg, fs);
    }

    if (karaokeChanged) {
      if (cfg.karaokeEnabled && cfg.karaokeVocalCutPercent > 1.0) {
        const double depth = std::clamp(cfg.karaokeVocalCutPercent, 0.0, 100.0) / 100.0;
        karaokeLowMid_.setPeaking(fs, 620.0, -20.0 * depth, 0.62);
        karaokeHighMid_.setPeaking(fs, 2050.0, -23.0 * depth, 0.64);
      } else {
        karaokeLowMid_.setIdentity();
        karaokeLowMid_.resetState();
        karaokeHighMid_.setIdentity();
        karaokeHighMid_.resetState();
      }
    }

    if (hrtfChanged) {
      const bool activeHrtf = cfg.hrtfEnabled || cfg.headTrackingEnabled;
      const double azRad = (std::clamp(cfg.hrtfAzimuthDeg, -90.0, 90.0) * kPi) / 180.0;
      const double elFactor = std::clamp(cfg.hrtfElevationDeg / 60.0, -1.0, 1.0);
      if (activeHrtf) {
        const int itdSamples = std::clamp(static_cast<int>(std::abs(std::sin(azRad)) * 0.00066 * fs), 0, 64);
        hrtfItdSamplesL_ = azRad > 0.0 ? itdSamples : 0;
        hrtfItdSamplesR_ = azRad < 0.0 ? itdSamples : 0;
        const double ildHalfDb = std::sin(azRad) * 3.6;
        hrtfIldGainL_ = std::pow(10.0, -ildHalfDb / 20.0);
        hrtfIldGainR_ = std::pow(10.0, ildHalfDb / 20.0);
        hrtfPinnaFilter_.setPeaking(fs, 6500.0, elFactor * 2.2, 1.4);
      } else {
        hrtfItdSamplesL_ = 0;
        hrtfItdSamplesR_ = 0;
        hrtfIldGainL_ = 1.0;
        hrtfIldGainR_ = 1.0;
        hrtfPinnaFilter_.setIdentity();
        hrtfPinnaFilter_.resetState();
      }
    }

    targetSleepFade_ = std::clamp(cfg.sleepFadeMultiplier, 0.0, 1.0);
    targetVirtualizerPercent_ = std::clamp(cfg.virtualizerPercent, 0.0, 100.0);
    targetVolumeBoostPercent_ = std::clamp(cfg.volumeBoostPercent, 100.0, 200.0);
    if (!initialized_) {
      currentSleepFade_ = targetSleepFade_;
      currentVirtualizerPercent_ = targetVirtualizerPercent_;
      currentVolumeBoostPercent_ = targetVolumeBoostPercent_;
    }

    cfg_ = cfg;
    initialized_ = true;

    attackCoeff_ = std::exp(-1.0 / (0.005 * fs));
    releaseCoeff_ = std::exp(-1.0 / (0.120 * fs));
    gainSmoothingAlpha_ = 1.0 - std::exp(-1.0 / (0.150 * fs));
    nightAttack_ = std::exp(-1.0 / (0.006 * fs));
    nightRelease_ = std::exp(-1.0 / (0.140 * fs));
    subLpAlpha_ = 1.0 - std::exp(-2.0 * kPi * 65.0 / fs);
    crossLpAlpha_ = 1.0 - std::exp(-2.0 * kPi * 950.0 / fs);
    bs2bLpAlpha_ = 1.0 - std::exp(-2.0 * kPi * std::clamp(cfg.bs2bCutoffHz, 300.0, 2000.0) / fs);
    bs2bFeedLin_ = std::pow(10.0, -std::clamp(cfg.bs2bFeedDb, 1.0, 12.0) / 20.0);
    sleepSmoothAlpha_ = 1.0 - std::exp(-1.0 / (0.015 * fs));
  }

  inline void processFrame(double& l, double& r) {
    currentSleepFade_ += sleepSmoothAlpha_ * (targetSleepFade_ - currentSleepFade_);
    currentVirtualizerPercent_ += gainSmoothingAlpha_ * (targetVirtualizerPercent_ - currentVirtualizerPercent_);
    currentVolumeBoostPercent_ += gainSmoothingAlpha_ * (targetVolumeBoostPercent_ - currentVolumeBoostPercent_);

    if (!cfg_.enabled) {
      l *= currentSleepFade_;
      r *= currentSleepFade_;
      return;
    }

    // 1. 21-Section Biquad Cascade with 450ms glitch-free S-curve crossfade
    if (crossfadeRemainingFrames_ > 0 && crossfadeTotalFrames_ > 0) {
      double oldL = l, oldR = r;
      double newL = l, newR = r;
      prevBank_.processFrame(oldL, oldR);
      activeBank_.processFrame(newL, newR);
      const double t = 1.0 - (static_cast<double>(crossfadeRemainingFrames_) / static_cast<double>(crossfadeTotalFrames_));
      const double alpha = t * t * (3.0 - 2.0 * t);
      l = oldL * (1.0 - alpha) + newL * alpha;
      r = oldR * (1.0 - alpha) + newR * alpha;
      --crossfadeRemainingFrames_;
    } else {
      activeBank_.processFrame(l, r);
    }

    // 2. Karaoke / Vocal Remover (Mid-channel 300 Hz – 3.5 kHz vocal suppression)
    if (cfg_.karaokeEnabled && cfg_.karaokeVocalCutPercent > 1.0) {
      double mid = 0.5 * (l + r);
      const double side = 0.5 * (l - r);
      mid = karaokeLowMid_.processL(mid);
      mid = karaokeHighMid_.processL(mid);
      l = mid + side;
      r = mid - side;
    }

    // 3. Psychoacoustic Sub-Bass Harmonic Punch
    const double subPunchMix = (std::clamp(cfg_.subBassPunchPercent, 0.0, 100.0) / 100.0) * 0.38;
    if (subPunchMix > 0.001) {
      subLpL_ += subLpAlpha_ * (l - subLpL_);
      subLpR_ += subLpAlpha_ * (r - subLpR_);
      const double drvL = subLpL_ * 2.4;
      const double drvR = subLpR_ * 2.4;
      const double harmL = drvL / (1.0 + std::abs(drvL)) + 0.25 * (drvL * drvL);
      const double harmR = drvR / (1.0 + std::abs(drvR)) + 0.25 * (drvR * drvR);
      const double hpL = 0.990 * (subHpPrevOutL_ + harmL - subHpPrevInL_);
      const double hpR = 0.990 * (subHpPrevOutR_ + harmR - subHpPrevInR_);
      subHpPrevInL_ = harmL; subHpPrevOutL_ = hpL;
      subHpPrevInR_ = harmR; subHpPrevOutR_ = hpR;
      l += hpL * subPunchMix;
      r += hpR * subPunchMix;
    }

    // 4. Fidelity Air Exciter (>4 kHz)
    const double fidelityMix = (std::clamp(cfg_.fidelityEnhancerPercent, 0.0, 100.0) / 100.0) * 0.24;
    if (fidelityMix > 0.001) {
      const double hiL = 0.62 * (fidHpPrevOutL_ + l - fidHpPrevInL_);
      const double hiR = 0.62 * (fidHpPrevOutR_ + r - fidHpPrevInR_);
      fidHpPrevInL_ = l; fidHpPrevOutL_ = hiL;
      fidHpPrevInR_ = r; fidHpPrevOutR_ = hiR;
      l += (hiL + 0.35 * hiL * std::abs(hiL)) * fidelityMix;
      r += (hiR + 0.35 * hiR * std::abs(hiR)) * fidelityMix;
    }

    // 5. Night Mode Dialogue Compressor or Transparent Studio MBC Glue
    if (cfg_.nightModeEnabled) {
      const double det = std::max(std::abs(l), std::abs(r));
      if (det > nightEnv_) {
        nightEnv_ = nightAttack_ * nightEnv_ + (1.0 - nightAttack_) * det;
      } else {
        nightEnv_ = nightRelease_ * nightEnv_ + (1.0 - nightRelease_) * det;
      }
      constexpr double kThresh = 0.063;
      double nightGain = 1.95;
      if (nightEnv_ > kThresh) {
        nightGain *= std::pow(nightEnv_ / kThresh, -0.75);
      }
      l *= nightGain;
      r *= nightGain;
    } else if (cfg_.mbcEnabled) {
      const double det = std::max(std::abs(l), std::abs(r));
      if (det > mbcEnv_) {
        mbcEnv_ = nightAttack_ * mbcEnv_ + (1.0 - nightAttack_) * det;
      } else {
        mbcEnv_ = nightRelease_ * mbcEnv_ + (1.0 - nightRelease_) * det;
      }
      constexpr double kMbcThresh = 0.62; // -4.15 dBFS transparent glue threshold
      double mbcGain = 1.06; // +0.5 dB unity makeup
      if (mbcEnv_ > kMbcThresh) {
        const double over = mbcEnv_ / kMbcThresh;
        mbcGain /= std::pow(over, 0.35);
      }
      l *= mbcGain;
      r *= mbcGain;
    }

    // 6. M/S Soundstage Width & 3D Binaural Virtual Surround
    const double baseWidth = 1.0 + (currentVirtualizerPercent_ / 100.0) * 0.85;
    const double surroundMix = std::clamp(cfg_.binauralSurroundIntensityPercent, 0.0, 100.0) / 100.0;
    const double binauralWidth = cfg_.binaural3dEnabled ? (1.18 + surroundMix * 0.48) : 1.0;
    const double effWidth = std::max(cfg_.orbit3dEnabled ? std::max(baseWidth, 1.32) : baseWidth, binauralWidth);
    if (effWidth > 1.005) {
      const double mid = 0.5 * (l + r);
      const double side = 0.5 * (l - r) * effWidth;
      l = mid + side;
      r = mid - side;
    }

    if (cfg_.binaural3dEnabled && surroundMix > 0.001) {
      binauralDelayL_[binauralWriteIdx_] = l;
      binauralDelayR_[binauralWriteIdx_] = r;
      const int crossSamples = std::max(8, static_cast<int>(0.00028 * sampleRate_));
      const double roomNorm = std::clamp(cfg_.binauralRoomSizePercent, 0.0, 100.0) / 100.0;
      const int roomSamples = std::clamp(static_cast<int>((0.003 + roomNorm * 0.021) * sampleRate_), 32, kBinauralDelayCap - 2);

      const int crossIdx = (binauralWriteIdx_ - crossSamples + kBinauralDelayCap) & kBinauralDelayMask;
      const int roomIdxL = (binauralWriteIdx_ - roomSamples + kBinauralDelayCap) & kBinauralDelayMask;
      const int roomIdxR = (binauralWriteIdx_ - ((roomSamples * 5) / 4) + kBinauralDelayCap) & kBinauralDelayMask;

      crossLpL_ += crossLpAlpha_ * (binauralDelayR_[crossIdx] - crossLpL_);
      crossLpR_ += crossLpAlpha_ * (binauralDelayL_[crossIdx] - crossLpR_);

      const double earlyL = binauralDelayR_[roomIdxL] * 0.16 * (0.4 + 0.6 * roomNorm);
      const double earlyR = binauralDelayL_[roomIdxR] * 0.16 * (0.4 + 0.6 * roomNorm);
      l += (crossLpL_ * 0.22 + earlyL) * surroundMix;
      r += (crossLpR_ * 0.22 + earlyR) * surroundMix;
      binauralWriteIdx_ = (binauralWriteIdx_ + 1) & kBinauralDelayMask;
    }

    // 6b. BS2B Bauer Stereophonic-to-Binaural Headphone Crossfeed
    if (cfg_.bs2bEnabled) {
      bs2bLpL_ += bs2bLpAlpha_ * (r - bs2bLpL_);
      bs2bLpR_ += bs2bLpAlpha_ * (l - bs2bLpR_);
      const double feed = bs2bFeedLin_ * 0.42;
      const double norm = 1.0 / (1.0 + feed);
      l = (l + bs2bLpL_ * feed) * norm;
      r = (r + bs2bLpR_ * feed) * norm;
    }

    // 6c. HRTF Spatial & Head-Tracking Azimuth/Elevation ITD + ILD + Pinna Cue
    if (cfg_.hrtfEnabled || cfg_.headTrackingEnabled) {
      hrtfDelayL_[hrtfWriteIdx_] = l;
      hrtfDelayR_[hrtfWriteIdx_] = r;
      const int idxL = (hrtfWriteIdx_ - hrtfItdSamplesL_ + 128) & 127;
      const int idxR = (hrtfWriteIdx_ - hrtfItdSamplesR_ + 128) & 127;
      double wetL = hrtfPinnaFilter_.processL(hrtfDelayL_[idxL] * hrtfIldGainL_);
      double wetR = hrtfPinnaFilter_.processR(hrtfDelayR_[idxR] * hrtfIldGainR_);
      const double wet = std::clamp(cfg_.hrtfWet, 0.0, 1.0);
      l = l * (1.0 - wet) + wetL * wet;
      r = r * (1.0 - wet) + wetR * wet;
      hrtfWriteIdx_ = (hrtfWriteIdx_ + 1) & 127;
    }

    // 7. 8D / 3D Orbit Panning & L/R Balance
    if (cfg_.orbit3dEnabled || std::abs(cfg_.stereoBalance) > 0.5) {
      if (cfg_.orbit3dEnabled) {
        orbitPhaseRad_ += (2.0 * kPi * std::clamp(cfg_.orbit3dSpeedHz, 0.05, 0.50)) / sampleRate_;
        if (orbitPhaseRad_ >= 2.0 * kPi) orbitPhaseRad_ -= 2.0 * kPi;
      }
      const double depth = std::clamp(cfg_.orbit3dDepthPercent, 15.0, 100.0) / 100.0;
      const double bal = std::clamp(cfg_.stereoBalance, -100.0, 100.0) / 100.0;
      const double pan = std::clamp((cfg_.orbit3dEnabled ? std::sin(orbitPhaseRad_) * depth : 0.0) + bal, -1.0, 1.0);
      const double angle = (pan + 1.0) * (kPi * 0.25);
      l *= std::cos(angle) * 1.18;
      r *= std::sin(angle) * 1.18;
    }

    // 8. Safe Post-EQ Volume Booster (100% - 200%) + Sleep Timer Smooth Fade
    const double boostGain = currentVolumeBoostPercent_ / 100.0;
    if (boostGain > 1.001) {
      l *= boostGain;
      r *= boostGain;
    }
    l *= currentSleepFade_;
    r *= currentSleepFade_;

    // 9. True-peak Volume Guard (-0.5 dBFS 64-sample Lookahead, forced ON for Volume Booster)
    {
      const bool softKneeEnabled = cfg_.limiterEnabled || (boostGain > 1.001);
      const double lookPeak = estimateTruePeak(l, r);
      const double peakDb = 20.0 * std::log10(std::max(lookPeak, 1e-12));
      const double kneeOverDb = std::max(0.0, peakDb - kLimiterKneeStartDb);
      const double reductionDb = kneeOverDb <= kLimiterKneeWidthDb
        ? (kneeOverDb * kneeOverDb) / (2.0 * kLimiterKneeWidthDb)
        : kneeOverDb - (kLimiterKneeWidthDb * 0.5);
      const double kneeGain = softKneeEnabled ? std::pow(10.0, -reductionDb / 20.0) : 1.0;
      const double ceilingGain = lookPeak > kCeilingLinear ? kCeilingLinear / lookPeak : 1.0;
      const double targetGain = std::min(kneeGain, ceilingGain);
      if (targetGain < limiterEnv_) {
        limiterEnv_ = attackCoeff_ * limiterEnv_ + (1.0 - attackCoeff_) * targetGain;
      } else {
        limiterEnv_ = releaseCoeff_ * limiterEnv_ + (1.0 - releaseCoeff_) * targetGain;
      }
      const double delayedL = lookaheadL_[lookaheadWriteIdx_];
      const double delayedR = lookaheadR_[lookaheadWriteIdx_];
      lookaheadL_[lookaheadWriteIdx_] = l;
      lookaheadR_[lookaheadWriteIdx_] = r;
      lookaheadWriteIdx_ = (lookaheadWriteIdx_ + 1) & kLookaheadMask;

      const double safetyPeak = std::max(std::abs(delayedL), std::abs(delayedR)) * limiterEnv_;
      const double finalGain = safetyPeak > kCeilingLinear ? (limiterEnv_ * (kCeilingLinear / safetyPeak)) : limiterEnv_;
      l = std::clamp(delayedL * finalGain, -kCeilingLinear, kCeilingLinear);
      r = std::clamp(delayedR * finalGain, -kCeilingLinear, kCeilingLinear);
    }

    l = std::clamp(l, -0.999, 0.999);
    r = std::clamp(r, -0.999, 0.999);
  }

  inline bool isSilentSettled() const {
    return silentSamples_ >= static_cast<size_t>(sampleRate_ * 0.25);
  }

  inline bool isIdleAutoSuspended() const {
    return cfg_.idleAutoSuspendEnabled &&
           silentSamples_ >= static_cast<size_t>(sampleRate_ * kIdleAutoSuspendSec);
  }

  inline bool isCrossfading() const {
    return crossfadeRemainingFrames_ > 0;
  }

  inline int crossfadeRemainingFrames() const {
    return crossfadeRemainingFrames_;
  }

  inline void noteInputPeak(float peak, size_t frames) {
    if (peak <= 1e-6f) {
      silentSamples_ += frames;
    } else {
      silentSamples_ = 0;
    }
  }

 private:
  double estimateTruePeak(double left, double right) {
    auto estimateChannel = [](double previous2, double previous1, double current) {
      double peak = std::max(std::abs(previous1), std::abs(current));
      for (int step = 1; step < 4; ++step) {
        const double x = -1.0 + (static_cast<double>(step) / 4.0);
        const double interpolated =
          previous2 * (x * (x + 1.0) * 0.5) -
          previous1 * (x * (x + 2.0)) +
          current * ((x + 1.0) * (x + 2.0) * 0.5);
        peak = std::max(peak, std::abs(interpolated));
      }
      return peak;
    };
    const double peak = std::max(
      estimateChannel(truePeakPrev2L_, truePeakPrevL_, left),
      estimateChannel(truePeakPrev2R_, truePeakPrevR_, right));
    truePeakPrev2L_ = truePeakPrevL_;
    truePeakPrevL_ = left;
    truePeakPrev2R_ = truePeakPrevR_;
    truePeakPrevR_ = right;
    return peak;
  }

  bool initialized_ = false;
  double sampleRate_ = 48000.0;
  size_t silentSamples_ = 0;
  DspState cfg_;

  EqCascadeBank activeBank_;
  EqCascadeBank prevBank_;
  int crossfadeTotalFrames_ = 0;
  int crossfadeRemainingFrames_ = 0;

  Biquad karaokeLowMid_;
  Biquad karaokeHighMid_;

  double targetSleepFade_ = 1.0;
  double currentSleepFade_ = 1.0;
  double sleepSmoothAlpha_ = 0.0014;
  double targetVirtualizerPercent_ = 0.0;
  double currentVirtualizerPercent_ = 0.0;
  double targetVolumeBoostPercent_ = 100.0;
  double currentVolumeBoostPercent_ = 100.0;
  double gainSmoothingAlpha_ = 0.00014;

  double attackCoeff_ = 0.979;
  double releaseCoeff_ = 0.9996;
  double nightAttack_ = 0.996;
  double nightRelease_ = 0.99985;
  double subLpAlpha_ = 0.0085;
  double crossLpAlpha_ = 0.117;

  double limiterEnv_ = 1.0;
  double truePeakPrev2L_ = 0.0, truePeakPrevL_ = 0.0;
  double truePeakPrev2R_ = 0.0, truePeakPrevR_ = 0.0;
  double nightEnv_ = 0.0;
  double mbcEnv_ = 0.0;
  double orbitPhaseRad_ = 0.0;
  double subLpL_ = 0.0, subLpR_ = 0.0;
  double subHpPrevInL_ = 0.0, subHpPrevOutL_ = 0.0;
  double subHpPrevInR_ = 0.0, subHpPrevOutR_ = 0.0;
  double fidHpPrevInL_ = 0.0, fidHpPrevOutL_ = 0.0;
  double fidHpPrevInR_ = 0.0, fidHpPrevOutR_ = 0.0;
  double crossLpL_ = 0.0, crossLpR_ = 0.0;
  double bs2bLpAlpha_ = 0.087;
  double bs2bFeedLin_ = 0.595;
  double bs2bLpL_ = 0.0, bs2bLpR_ = 0.0;

  Biquad hrtfPinnaFilter_;
  double hrtfIldGainL_ = 1.0;
  double hrtfIldGainR_ = 1.0;
  int hrtfItdSamplesL_ = 0;
  int hrtfItdSamplesR_ = 0;
  std::array<double, 128> hrtfDelayL_{};
  std::array<double, 128> hrtfDelayR_{};
  int hrtfWriteIdx_ = 0;

  std::array<double, kLookaheadFrames> lookaheadL_{};
  std::array<double, kLookaheadFrames> lookaheadR_{};
  int lookaheadWriteIdx_ = 0;

  std::array<double, kBinauralDelayCap> binauralDelayL_{};
  std::array<double, kBinauralDelayCap> binauralDelayR_{};
  int binauralWriteIdx_ = 0;
};

struct SpectrumSnapshot {
  float bins[kSpectrumBins] = {0.0f};
  float iso10Db[kNumBands] = {-80.0f, -80.0f, -80.0f, -80.0f, -80.0f, -80.0f, -80.0f, -80.0f, -80.0f, -80.0f};
  float bassEnergy = 0.0f;
  float vocalEnergy = 0.0f;
  float rmsDbfs = -90.0f;
  bool isPlaying = false;
  bool idleSuspended = false;
  bool crossfading = false;
  uint32_t sampleRate = 48000;
  uint32_t channels = 2;
  bool apoActive = false;
  bool exclusiveModeActive = false;
  uint32_t lockedSampleRate = 0;
};

std::mutex g_configMutex;
DspState g_dspConfig;

std::mutex g_processorMutex;
RealTimeDspProcessor g_blockProcessor;

std::mutex g_spectrumMutex;
SpectrumSnapshot g_snapshot;

std::atomic<bool> g_running{false};
std::thread g_captureThread;
std::string g_targetDeviceId;

/* Feature-flagged shared C++20 libequiliser_core v2 bridge (default OFF, preserving WASAPI v1 fallback) */
std::atomic<bool> g_useCoreDspV2{false};
std::mutex g_coreDspMutex;
EqCoreHandle* g_coreDspHandle = nullptr;
double g_coreDspSampleRate = 48000.0;

void syncDspStateToCoreParams(const DspState& cfg, EqCoreParams& out);

#ifdef _WIN32
constexpr uint32_t kApoShmMagic = 0x45515037u; // "EQP7"
constexpr uint32_t kApoShmVersion = 1u;
// Global\ allows visibility across user session (Electron) and Session 0 (audiodg.exe APO host).
// Falls back to Local\ when running non-elevated without SeCreateGlobalPrivilege.
constexpr const wchar_t* kApoShmGlobalName = L"Global\\EquiliserProApoShmV1";
constexpr const wchar_t* kApoShmLocalName = L"Local\\EquiliserProApoShmV1";

struct WasapiApoSharedMemory {
  uint32_t magic;
  uint32_t version;
  std::atomic<uint32_t> seqCounter;
  uint32_t sampleRateHz;
  EqCoreParams params;
  EqCoreTelemetry telemetry;
};

std::mutex g_apoShmMutex;
HANDLE g_apoShmHandle = nullptr;
WasapiApoSharedMemory* g_apoShmView = nullptr;

bool writeApoSharedMemorySnapshot(const EqCoreParams& params, uint32_t sampleRateHz) {
  std::lock_guard<std::mutex> lock(g_apoShmMutex);
  if (!g_apoShmView) {
    g_apoShmHandle = CreateFileMappingW(
      INVALID_HANDLE_VALUE,
      nullptr,
      PAGE_READWRITE,
      0,
      static_cast<DWORD>(sizeof(WasapiApoSharedMemory)),
      kApoShmGlobalName);
    if (!g_apoShmHandle && GetLastError() == ERROR_ACCESS_DENIED) {
      g_apoShmHandle = CreateFileMappingW(
        INVALID_HANDLE_VALUE,
        nullptr,
        PAGE_READWRITE,
        0,
        static_cast<DWORD>(sizeof(WasapiApoSharedMemory)),
        kApoShmLocalName);
    }
    if (!g_apoShmHandle) return false;
    g_apoShmView = reinterpret_cast<WasapiApoSharedMemory*>(
      MapViewOfFile(g_apoShmHandle, FILE_MAP_ALL_ACCESS, 0, 0, sizeof(WasapiApoSharedMemory)));
    if (!g_apoShmView) {
      CloseHandle(g_apoShmHandle);
      g_apoShmHandle = nullptr;
      return false;
    }
    if (g_apoShmView->magic != kApoShmMagic || g_apoShmView->version != kApoShmVersion) {
      g_apoShmView->magic = kApoShmMagic;
      g_apoShmView->version = kApoShmVersion;
      g_apoShmView->seqCounter.store(0u, std::memory_order_relaxed);
    }
  }
  uint32_t seq = g_apoShmView->seqCounter.load(std::memory_order_relaxed);
  if ((seq & 1u) != 0u) ++seq;
  g_apoShmView->seqCounter.store(seq + 1u, std::memory_order_release);
  g_apoShmView->sampleRateHz = sampleRateHz > 0u ? sampleRateHz : 48000u;
  g_apoShmView->params = params;
  g_apoShmView->seqCounter.store(seq + 2u, std::memory_order_release);
  return true;
}
#endif

std::string toLowerAscii(std::string s) {
  for (char& c : s) {
    c = static_cast<char>(std::tolower(static_cast<unsigned char>(c)));
  }
  return s;
}

std::string classifyDeviceEndpointType(const std::string& name, const std::string& id) {
  const std::string n = toLowerAscii(name);
  const std::string d = toLowerAscii(id);
  if (n.find("bluetooth") != std::string::npos ||
      n.find("hands-free") != std::string::npos ||
      n.find("airpods") != std::string::npos ||
      n.find("buds") != std::string::npos ||
      n.find("wh-1000") != std::string::npos ||
      n.find("wf-1000") != std::string::npos ||
      n.find("momentum") != std::string::npos ||
      n.find("rockerz") != std::string::npos ||
      n.find("airdopes") != std::string::npos ||
      n.find("quietcomfort") != std::string::npos ||
      d.find("bthenum") != std::string::npos ||
      d.find("0000110b") != std::string::npos) {
    return "BLUETOOTH";
  }
  if (n.find("usb") != std::string::npos ||
      n.find("dac") != std::string::npos ||
      n.find("hyperx") != std::string::npos ||
      n.find("arctis") != std::string::npos ||
      n.find("blackshark") != std::string::npos ||
      n.find("lightspeed") != std::string::npos) {
    return "USB_DAC";
  }
  if (n.find("headphone") != std::string::npos ||
      n.find("headset") != std::string::npos ||
      n.find("earphone") != std::string::npos) {
    return "WIRED_HEADPHONES";
  }
  return "SPEAKER";
}

#ifdef _WIN32
std::string wideToUtf8(const wchar_t* wstr) {
  if (!wstr) return "";
  int len = WideCharToMultiByte(CP_UTF8, 0, wstr, -1, nullptr, 0, nullptr, nullptr);
  if (len <= 0) return "";
  std::string out(static_cast<size_t>(len - 1), '\0');
  WideCharToMultiByte(CP_UTF8, 0, wstr, -1, out.data(), len, nullptr, nullptr);
  return out;
}

std::wstring utf8ToWide(const std::string& str) {
  if (str.empty()) return L"";
  int len = MultiByteToWideChar(CP_UTF8, 0, str.c_str(), -1, nullptr, 0);
  if (len <= 0) return L"";
  std::wstring out(static_cast<size_t>(len - 1), L'\0');
  MultiByteToWideChar(CP_UTF8, 0, str.c_str(), -1, out.data(), len);
  return out;
}

bool syncEqualizerApoConfig(const DspState& cfg) {
  if (!cfg.apoIntegration) return false;
  wchar_t* progFiles = nullptr;
  size_t len = 0;
  if (_wdupenv_s(&progFiles, &len, L"ProgramFiles") != 0 || !progFiles) return false;
  std::wstring apoDir = std::wstring(progFiles) + L"\\EqualizerAPO\\config";
  free(progFiles);

  DWORD attrs = GetFileAttributesW(apoDir.c_str());
  if (attrs == INVALID_FILE_ATTRIBUTES || !(attrs & FILE_ATTRIBUTE_DIRECTORY)) {
    return false;
  }

  std::wstring livePath = apoDir + L"\\equiliser_live.txt";
  std::ofstream out(livePath, std::ios::trunc);
  if (!out.is_open()) return false;

  if (!cfg.enabled) {
    out << "# Equiliser Pro Version 3 — Bypassed\n";
    out << "Preamp: 0.0 dB\n";
    return true;
  }

  const double boostDb = 20.0 * std::log10(std::clamp(cfg.volumeBoostPercent, 100.0, 200.0) / 100.0);
  out << "# Equiliser Pro Version 3 — Live Parametric DSP\n";
  out << "Preamp: " << (cfg.preampDb + boostDb) << " dB\n";
  for (int i = 0; i < kNumBands; ++i) {
    if (std::abs(cfg.autoEqGains[i]) >= 0.05) {
      out << "Filter: ON PK Fc " << kIsoFreqs[i] << " Hz Gain " << cfg.autoEqGains[i] << " dB Q " << cfg.autoEqQs[i] << "\n";
    }
  }
  if (cfg.bassBoostPercent > 0.5) {
    double shelfDb = (cfg.bassBoostPercent / 100.0) * 7.5;
    out << "Filter: ON LSC Fc 85 Hz Gain " << shelfDb << " dB Q 0.72\n";
  }
  for (int i = 0; i < kNumBands; ++i) {
    if (cfg.bandEnabled[i] && std::abs(cfg.bandGains[i]) >= 0.05) {
      out << "Filter: ON PK Fc " << kIsoFreqs[i]
          << " Hz Gain " << cfg.bandGains[i]
          << " dB Q " << cfg.bandQs[i] << "\n";
    }
  }
  return true;
}

void computeSpectrumFromWindow(const std::vector<float>& mono, uint32_t fs, SpectrumSnapshot& out) {
  const int N = static_cast<int>(mono.size());
  if (N < 64) return;

  const double fMin = 28.0;
  const double fMax = std::min(18000.0, static_cast<double>(fs) * 0.45);
  const double ratio = std::pow(fMax / fMin, 1.0 / (kSpectrumBins - 1));

  double bassSum = 0.0;
  int bassCount = 0;
  double vocalSum = 0.0;
  int vocalCount = 0;

  for (int b = 0; b < kSpectrumBins; ++b) {
    const double fc = fMin * std::pow(ratio, b);
    const double k = (fc * N) / static_cast<double>(fs);
    const double omega = (2.0 * kPi * k) / N;
    const double coeff = 2.0 * std::cos(omega);

    double q1 = 0.0, q2 = 0.0;
    for (int n = 0; n < N; ++n) {
      const double win = 0.5 * (1.0 - std::cos((2.0 * kPi * n) / (N - 1)));
      const double q0 = coeff * q1 - q2 + static_cast<double>(mono[n]) * win;
      q2 = q1;
      q1 = q0;
    }
    const double magSq = std::max(0.0, q1 * q1 + q2 * q2 - q1 * q2 * coeff);
    const double mag = std::sqrt(magSq) / (N * 0.25);
    const double db = 20.0 * std::log10(mag + 1e-7);
    const float norm = static_cast<float>(std::clamp((db + 64.0) / 60.0, 0.0, 1.0));
    out.bins[b] = out.bins[b] * 0.55f + norm * 0.45f;

    if (fc >= 20.0 && fc <= 150.0) {
      bassSum += norm;
      bassCount++;
    } else if (fc >= 1000.0 && fc <= 8000.0) {
      vocalSum += norm;
      vocalCount++;
    }
  }

  out.bassEnergy = bassCount > 0 ? static_cast<float>(bassSum / bassCount) : 0.0f;
  out.vocalEnergy = vocalCount > 0 ? static_cast<float>(vocalSum / vocalCount) : 0.0f;

  // 10-band ISO Goertzel magnitudes in dBFS for live Reference Track Match EQ capture
  for (int b = 0; b < kNumBands; ++b) {
    const double fc = std::min(kIsoFreqs[b], static_cast<double>(fs) * 0.45);
    const double k = (fc * N) / static_cast<double>(fs);
    const double omega = (2.0 * kPi * k) / N;
    const double coeff = 2.0 * std::cos(omega);
    double q1 = 0.0, q2 = 0.0;
    for (int n = 0; n < N; ++n) {
      const double win = 0.5 * (1.0 - std::cos((2.0 * kPi * n) / (N - 1)));
      const double q0 = coeff * q1 - q2 + static_cast<double>(mono[n]) * win;
      q2 = q1;
      q1 = q0;
    }
    const double magSq = std::max(0.0, q1 * q1 + q2 * q2 - q1 * q2 * coeff);
    const double mag = std::sqrt(magSq) / (N * 0.25);
    const float db = static_cast<float>(std::clamp(20.0 * std::log10(mag + 1e-7), -96.0, 12.0));
    out.iso10Db[b] = out.iso10Db[b] * 0.60f + db * 0.40f;
  }
}

void captureLoop(std::string deviceId) {
  HRESULT hr = CoInitializeEx(nullptr, COINIT_MULTITHREADED);
  bool comInitialized = SUCCEEDED(hr);

  DWORD taskIndex = 0;
  HANDLE hTask = AvSetMmThreadCharacteristicsW(L"Pro Audio", &taskIndex);

  IMMDeviceEnumerator* enumerator = nullptr;
  IMMDevice* device = nullptr;
  IAudioClient* audioClient = nullptr;
  IAudioCaptureClient* captureClient = nullptr;
  IMMDevice* renderDevice = nullptr;
  IAudioClient* renderAudioClient = nullptr;
  IAudioRenderClient* renderClient = nullptr;
  UINT32 renderBufferFrames = 0;
  WAVEFORMATEX* pwfx = nullptr;
  bool exclusiveActive = false;
  uint32_t activeLockedSampleRate = 0;

  do {
    hr = CoCreateInstance(__uuidof(MMDeviceEnumerator), nullptr, CLSCTX_ALL,
                          __uuidof(IMMDeviceEnumerator), reinterpret_cast<void**>(&enumerator));
    if (FAILED(hr) || !enumerator) break;

    if (!deviceId.empty()) {
      std::wstring wId = utf8ToWide(deviceId);
      hr = enumerator->GetDevice(wId.c_str(), &device);
    }
    if (!device) {
      hr = enumerator->GetDefaultAudioEndpoint(eRender, eConsole, &device);
    }
    if (FAILED(hr) || !device) break;

    hr = device->Activate(__uuidof(IAudioClient), CLSCTX_ALL, nullptr, reinterpret_cast<void**>(&audioClient));
    if (FAILED(hr) || !audioClient) break;

    hr = audioClient->GetMixFormat(&pwfx);
    if (FAILED(hr) || !pwfx) break;

    // Note: AUDCLNT_STREAMFLAGS_LOOPBACK captures the shared endpoint output mix (not per-app PCM).
    // Processed audio is forwarded to renderDeviceId only when it differs from the capture device.
    const REFERENCE_TIME hnsBufferDuration = 200000;
    hr = audioClient->Initialize(AUDCLNT_SHAREMODE_SHARED, AUDCLNT_STREAMFLAGS_LOOPBACK,
                                 hnsBufferDuration, 0, pwfx, nullptr);
    if (FAILED(hr)) break;

    hr = audioClient->GetService(__uuidof(IAudioCaptureClient), reinterpret_cast<void**>(&captureClient));
    if (FAILED(hr) || !captureClient) break;

    std::string targetRenderId;
    bool wantExclusive = false;
    uint32_t requestedLockHz = 0;
    {
      std::lock_guard<std::mutex> lock(g_configMutex);
      targetRenderId = g_dspConfig.renderDeviceId;
      wantExclusive = g_dspConfig.wasapiExclusiveMode;
      requestedLockHz = g_dspConfig.hardwareSampleRateLockHz;
    }
    if (!targetRenderId.empty() && targetRenderId != deviceId) {
      std::wstring wRender = utf8ToWide(targetRenderId);
      if (SUCCEEDED(enumerator->GetDevice(wRender.c_str(), &renderDevice)) && renderDevice) {
        if (SUCCEEDED(renderDevice->Activate(__uuidof(IAudioClient), CLSCTX_ALL, nullptr, reinterpret_cast<void**>(&renderAudioClient))) && renderAudioClient) {
          bool renderInitialized = false;
          if (wantExclusive) {
            WAVEFORMATEXTENSIBLE exFmt{};
            exFmt.Format.wFormatTag = WAVE_FORMAT_EXTENSIBLE;
            exFmt.Format.nChannels = pwfx->nChannels > 0 ? pwfx->nChannels : 2;
            exFmt.Format.nSamplesPerSec = requestedLockHz > 0 ? requestedLockHz : pwfx->nSamplesPerSec;
            exFmt.Format.wBitsPerSample = 32;
            exFmt.Format.nBlockAlign = (exFmt.Format.nChannels * exFmt.Format.wBitsPerSample) / 8;
            exFmt.Format.nAvgBytesPerSec = exFmt.Format.nSamplesPerSec * exFmt.Format.nBlockAlign;
            exFmt.Format.cbSize = sizeof(WAVEFORMATEXTENSIBLE) - sizeof(WAVEFORMATEX);
            exFmt.Samples.wValidBitsPerSample = 32;
            exFmt.dwChannelMask = exFmt.Format.nChannels >= 2 ? (SPEAKER_FRONT_LEFT | SPEAKER_FRONT_RIGHT) : SPEAKER_FRONT_CENTER;
            exFmt.SubFormat = KSDATAFORMAT_SUBTYPE_IEEE_FLOAT;

            if (renderAudioClient->IsFormatSupported(AUDCLNT_SHAREMODE_EXCLUSIVE, &exFmt.Format, nullptr) == S_OK) {
              REFERENCE_TIME defPeriod = 100000;
              REFERENCE_TIME minPeriod = 100000;
              renderAudioClient->GetDevicePeriod(&defPeriod, &minPeriod);
              const REFERENCE_TIME exPeriod = std::max<REFERENCE_TIME>(defPeriod, minPeriod);
              if (SUCCEEDED(renderAudioClient->Initialize(AUDCLNT_SHAREMODE_EXCLUSIVE, 0, exPeriod, exPeriod, &exFmt.Format, nullptr))) {
                renderInitialized = true;
                exclusiveActive = true;
                activeLockedSampleRate = exFmt.Format.nSamplesPerSec;
              }
            }
          }
          if (!renderInitialized) {
            if (SUCCEEDED(renderAudioClient->Initialize(AUDCLNT_SHAREMODE_SHARED, AUDCLNT_STREAMFLAGS_AUTOCONVERTPCM | AUDCLNT_STREAMFLAGS_SRC_DEFAULT_QUALITY,
                                                        hnsBufferDuration, 0, pwfx, nullptr))) {
              renderInitialized = true;
              exclusiveActive = false;
              activeLockedSampleRate = requestedLockHz > 0 ? requestedLockHz : pwfx->nSamplesPerSec;
            }
          }
          if (renderInitialized) {
            renderAudioClient->GetBufferSize(&renderBufferFrames);
            renderAudioClient->GetService(__uuidof(IAudioRenderClient), reinterpret_cast<void**>(&renderClient));
            if (renderClient) renderAudioClient->Start();
          }
        }
      }
    }

    hr = audioClient->Start();
    if (FAILED(hr)) break;

    const uint32_t sampleRate = pwfx->nSamplesPerSec;
    const uint32_t channels = pwfx->nChannels;
    if (activeLockedSampleRate == 0) {
      activeLockedSampleRate = sampleRate;
    }
    {
      std::lock_guard<std::mutex> lock(g_spectrumMutex);
      g_snapshot.sampleRate = sampleRate;
      g_snapshot.channels = channels;
      g_snapshot.exclusiveModeActive = exclusiveActive;
      g_snapshot.lockedSampleRate = activeLockedSampleRate;
    }
    const bool isFloat = (pwfx->wFormatTag == WAVE_FORMAT_IEEE_FLOAT) ||
                         (pwfx->wFormatTag == WAVE_FORMAT_EXTENSIBLE &&
                          reinterpret_cast<WAVEFORMATEXTENSIBLE*>(pwfx)->SubFormat == KSDATAFORMAT_SUBTYPE_IEEE_FLOAT);

    const bool renderIsFloat = exclusiveActive || isFloat;
    const bool needsRenderResample = exclusiveActive && activeLockedSampleRate > 0 && activeLockedSampleRate != sampleRate;
    const double resampleStep = needsRenderResample
      ? (static_cast<double>(sampleRate) / static_cast<double>(activeLockedSampleRate))
      : 1.0;
    double renderPrevL = 0.0;
    double renderPrevR = 0.0;
    double renderPhase = 0.0;

    std::vector<float> windowBuf;
    windowBuf.reserve(1024);
    // Pre-allocated real-time scratch buffer for core-dsp v2 processing (zero allocations in audio loop)
    constexpr size_t kCoreScratchFrames = 4096;
    std::vector<float> coreInterleaved(kCoreScratchFrames * 2, 0.0f);
    EqCoreHandle* loopCoreHandle = eq_core_create(static_cast<double>(sampleRate), static_cast<uint32_t>(kCoreScratchFrames));
    auto lastActiveTime = std::chrono::steady_clock::now();
    RealTimeDspProcessor dsp;

    while (g_running.load()) {
      UINT32 packetLength = 0;
      hr = captureClient->GetNextPacketSize(&packetLength);
      if (FAILED(hr)) break;

      if (packetLength == 0) {
        auto now = std::chrono::steady_clock::now();
        const auto idleMs = std::chrono::duration_cast<std::chrono::milliseconds>(now - lastActiveTime).count();
        bool autoSuspendOn = true;
        {
          std::lock_guard<std::mutex> lock(g_configMutex);
          autoSuspendOn = g_dspConfig.idleAutoSuspendEnabled;
        }
        const bool suspendedNow = autoSuspendOn && (idleMs >= static_cast<long long>(kIdleAutoSuspendSec * 1000.0));
        std::this_thread::sleep_for(std::chrono::milliseconds(suspendedNow ? 24 : 6));
        if (idleMs > 1200) {
          std::lock_guard<std::mutex> lock(g_spectrumMutex);
          g_snapshot.isPlaying = false;
          g_snapshot.idleSuspended = suspendedNow;
          g_snapshot.crossfading = false;
          g_snapshot.bassEnergy *= 0.8f;
          g_snapshot.vocalEnergy *= 0.8f;
          for (float& b : g_snapshot.bins) b *= 0.8f;
        }
        continue;
      }

      DspState cfgCopy;
      {
        std::lock_guard<std::mutex> lock(g_configMutex);
        cfgCopy = g_dspConfig;
      }
      const bool useCoreV2 = g_useCoreDspV2.load(std::memory_order_relaxed) && (loopCoreHandle != nullptr);
      if (useCoreV2) {
        EqCoreParams coreParams{};
        syncDspStateToCoreParams(cfgCopy, coreParams);
        eq_core_set_params(loopCoreHandle, &coreParams);
      } else {
        dsp.configure(cfgCopy, static_cast<double>(sampleRate));
      }

      while (packetLength > 0 && g_running.load()) {
        BYTE* pData = nullptr;
        UINT32 numFrames = 0;
        DWORD flags = 0;
        hr = captureClient->GetBuffer(&pData, &numFrames, &flags, nullptr, nullptr);
        if (FAILED(hr)) break;

        BYTE* outRenderPtr = nullptr;
        UINT32 writableFrames = 0;
        UINT32 writtenFrames = 0;
        if (renderAudioClient && renderClient && numFrames > 0) {
          UINT32 padding = 0;
          if (SUCCEEDED(renderAudioClient->GetCurrentPadding(&padding)) && renderBufferFrames > padding) {
            const UINT32 desiredFrames = needsRenderResample
              ? static_cast<UINT32>(std::ceil((static_cast<double>(numFrames) / resampleStep) + 2.0))
              : numFrames;
            writableFrames = std::min(desiredFrames, renderBufferFrames - padding);
            if (writableFrames > 0 && FAILED(renderClient->GetBuffer(writableFrames, &outRenderPtr))) {
              outRenderPtr = nullptr;
              writableFrames = 0;
            }
          }
        }

        double sumSq = 0.0;
        if (!(flags & AUDCLNT_BUFFERFLAGS_SILENT) && pData && numFrames > 0) {
          float blockPeak = 0.0f;
          bool processedWithCoreV2 = false;
          if (useCoreV2 && numFrames <= kCoreScratchFrames) {
            for (UINT32 f = 0; f < numFrames; ++f) {
              float lSample = 0.0f;
              float rSample = 0.0f;
              if (isFloat) {
                const float* samples = reinterpret_cast<const float*>(pData);
                lSample = samples[f * channels];
                rSample = channels > 1 ? samples[f * channels + 1] : lSample;
              } else {
                const int16_t* samples = reinterpret_cast<const int16_t*>(pData);
                lSample = static_cast<float>(samples[f * channels] / 32768.0);
                rSample = channels > 1 ? static_cast<float>(samples[f * channels + 1] / 32768.0) : lSample;
              }
              const float instPeak = std::max(std::abs(lSample), std::abs(rSample));
              if (instPeak > blockPeak) blockPeak = instPeak;
              coreInterleaved[f * 2] = lSample;
              coreInterleaved[f * 2 + 1] = rSample;
            }
            if (eq_core_process_interleaved_f32(loopCoreHandle, coreInterleaved.data(), numFrames) == EQ_CORE_OK) {
              processedWithCoreV2 = true;
            }
          }

          for (UINT32 f = 0; f < numFrames; ++f) {
            double left = 0.0, right = 0.0;
            if (processedWithCoreV2) {
              left = static_cast<double>(coreInterleaved[f * 2]);
              right = static_cast<double>(coreInterleaved[f * 2 + 1]);
            } else {
              if (isFloat) {
                const float* samples = reinterpret_cast<const float*>(pData);
                left = samples[f * channels];
                right = channels > 1 ? samples[f * channels + 1] : left;
              } else {
                const int16_t* samples = reinterpret_cast<const int16_t*>(pData);
                left = samples[f * channels] / 32768.0;
                right = channels > 1 ? (samples[f * channels + 1] / 32768.0) : left;
              }
              const float instPeak = static_cast<float>(std::max(std::abs(left), std::abs(right)));
              if (instPeak > blockPeak) blockPeak = instPeak;

              if (!dsp.isIdleAutoSuspended() || instPeak > 1e-5f) {
                if (instPeak > 1e-5f) dsp.noteInputPeak(instPeak, 1);
                dsp.processFrame(left, right);
              }
            }

            if (outRenderPtr) {
              if (!needsRenderResample) {
                if (writtenFrames < writableFrames) {
                  if (renderIsFloat) {
                    float* dst = reinterpret_cast<float*>(outRenderPtr);
                    dst[writtenFrames * channels] = static_cast<float>(left);
                    if (channels > 1) dst[writtenFrames * channels + 1] = static_cast<float>(right);
                  } else {
                    int16_t* dst = reinterpret_cast<int16_t*>(outRenderPtr);
                    dst[writtenFrames * channels] = static_cast<int16_t>(std::clamp(left * 32767.0, -32768.0, 32767.0));
                    if (channels > 1) dst[writtenFrames * channels + 1] = static_cast<int16_t>(std::clamp(right * 32767.0, -32768.0, 32767.0));
                  }
                  ++writtenFrames;
                }
              } else {
                while (renderPhase < 1.0 && writtenFrames < writableFrames) {
                  const double interpL = renderPrevL + (left - renderPrevL) * renderPhase;
                  const double interpR = renderPrevR + (right - renderPrevR) * renderPhase;
                  if (renderIsFloat) {
                    float* dst = reinterpret_cast<float*>(outRenderPtr);
                    dst[writtenFrames * channels] = static_cast<float>(interpL);
                    if (channels > 1) dst[writtenFrames * channels + 1] = static_cast<float>(interpR);
                  } else {
                    int16_t* dst = reinterpret_cast<int16_t*>(outRenderPtr);
                    dst[writtenFrames * channels] = static_cast<int16_t>(std::clamp(interpL * 32767.0, -32768.0, 32767.0));
                    if (channels > 1) dst[writtenFrames * channels + 1] = static_cast<int16_t>(std::clamp(interpR * 32767.0, -32768.0, 32767.0));
                  }
                  ++writtenFrames;
                  renderPhase += resampleStep;
                }
                renderPhase -= 1.0;
                if (renderPhase < 0.0) renderPhase = 0.0;
              }
            }
            renderPrevL = left;
            renderPrevR = right;

            const float mono = static_cast<float>(0.5 * (left + right));
            sumSq += mono * mono;
            windowBuf.push_back(mono);
            if (windowBuf.size() >= 512) {
              SpectrumSnapshot snap;
              {
                std::lock_guard<std::mutex> lock(g_spectrumMutex);
                snap = g_snapshot;
              }
              snap.sampleRate = sampleRate;
              snap.channels = channels;
              snap.crossfading = dsp.isCrossfading();
              snap.idleSuspended = dsp.isIdleAutoSuspended();
              computeSpectrumFromWindow(windowBuf, sampleRate, snap);
              const double rms = std::sqrt(sumSq / std::max<size_t>(1, windowBuf.size()));
              snap.rmsDbfs = static_cast<float>(20.0 * std::log10(rms + 1e-9));
              if (snap.rmsDbfs > -72.0f) {
                lastActiveTime = std::chrono::steady_clock::now();
                snap.isPlaying = true;
                snap.idleSuspended = false;
              }
              {
                std::lock_guard<std::mutex> lock(g_spectrumMutex);
                g_snapshot = snap;
              }
              windowBuf.clear();
            }
          }
          if (blockPeak <= 1e-6f) {
            dsp.noteInputPeak(0.0f, numFrames);
          }
        } else {
          dsp.noteInputPeak(0.0f, numFrames);
          if (outRenderPtr && writableFrames > 0) {
            renderClient->ReleaseBuffer(writableFrames, AUDCLNT_BUFFERFLAGS_SILENT);
            outRenderPtr = nullptr;
            writtenFrames = 0;
          }
        }

        if (outRenderPtr) {
          renderClient->ReleaseBuffer(writtenFrames, writtenFrames > 0 ? 0 : AUDCLNT_BUFFERFLAGS_SILENT);
        }

        captureClient->ReleaseBuffer(numFrames);
        captureClient->GetNextPacketSize(&packetLength);
      }
    }

    if (renderAudioClient) renderAudioClient->Stop();
    audioClient->Stop();
    if (loopCoreHandle) {
      eq_core_destroy(loopCoreHandle);
      loopCoreHandle = nullptr;
    }
  } while (false);

  if (pwfx) CoTaskMemFree(pwfx);
  if (renderClient) renderClient->Release();
  if (renderAudioClient) renderAudioClient->Release();
  if (renderDevice) renderDevice->Release();
  if (captureClient) captureClient->Release();
  if (audioClient) audioClient->Release();
  if (device) device->Release();
  if (enumerator) enumerator->Release();
  if (hTask) AvRevertMmThreadCharacteristics(hTask);
  if (comInitialized) CoUninitialize();
  g_running.store(false);
}
#endif

Napi::Value ListDevices(const Napi::CallbackInfo& info) {
  Napi::Env env = info.Env();
  Napi::Array result = Napi::Array::New(env);
#ifdef _WIN32
  HRESULT hr = CoInitializeEx(nullptr, COINIT_APARTMENTTHREADED);
  bool comInit = SUCCEEDED(hr);
  IMMDeviceEnumerator* enumerator = nullptr;
  IMMDeviceCollection* collection = nullptr;
  IMMDevice* defaultDevice = nullptr;
  std::wstring defaultId;

  if (SUCCEEDED(CoCreateInstance(__uuidof(MMDeviceEnumerator), nullptr, CLSCTX_ALL,
                                 __uuidof(IMMDeviceEnumerator), reinterpret_cast<void**>(&enumerator))) && enumerator) {
    if (SUCCEEDED(enumerator->GetDefaultAudioEndpoint(eRender, eConsole, &defaultDevice)) && defaultDevice) {
      LPWSTR defWstr = nullptr;
      if (SUCCEEDED(defaultDevice->GetId(&defWstr)) && defWstr) {
        defaultId = defWstr;
        CoTaskMemFree(defWstr);
      }
      defaultDevice->Release();
    }

    if (SUCCEEDED(enumerator->EnumAudioEndpoints(eRender, DEVICE_STATE_ACTIVE, &collection)) && collection) {
      UINT count = 0;
      collection->GetCount(&count);
      uint32_t outIdx = 0;
      for (UINT i = 0; i < count; ++i) {
        IMMDevice* dev = nullptr;
        if (FAILED(collection->Item(i, &dev)) || !dev) continue;
        LPWSTR idWstr = nullptr;
        IPropertyStore* props = nullptr;
        Napi::Object obj = Napi::Object::New(env);
        std::string devIdUtf8;
        std::string devNameUtf8 = "Windows Audio Output";
        if (SUCCEEDED(dev->GetId(&idWstr)) && idWstr) {
          devIdUtf8 = wideToUtf8(idWstr);
          obj.Set("id", devIdUtf8);
          obj.Set("isDefault", defaultId == idWstr);
          CoTaskMemFree(idWstr);
        }
        if (SUCCEEDED(dev->OpenPropertyStore(STGM_READ, &props)) && props) {
          PROPVARIANT varName;
          PropVariantInit(&varName);
          if (SUCCEEDED(props->GetValue(PKEY_Device_FriendlyName, &varName)) && varName.vt == VT_LPWSTR) {
            devNameUtf8 = wideToUtf8(varName.pwszVal);
          }
          PropVariantClear(&varName);
          props->Release();
        }
        obj.Set("name", devNameUtf8);
        obj.Set("endpointType", classifyDeviceEndpointType(devNameUtf8, devIdUtf8));
        uint32_t mixRate = 48000;
        Napi::Array ratesArr = Napi::Array::New(env);
        uint32_t rateOutIdx = 0;
        IAudioClient* probeClient = nullptr;
        if (SUCCEEDED(dev->Activate(__uuidof(IAudioClient), CLSCTX_ALL, nullptr, reinterpret_cast<void**>(&probeClient))) && probeClient) {
          WAVEFORMATEX* mixFmt = nullptr;
          if (SUCCEEDED(probeClient->GetMixFormat(&mixFmt)) && mixFmt) {
            mixRate = mixFmt->nSamplesPerSec;
            const uint32_t candidateRates[4] = {44100u, 48000u, 96000u, 192000u};
            for (uint32_t r : candidateRates) {
              WAVEFORMATEXTENSIBLE testFmt{};
              testFmt.Format.wFormatTag = WAVE_FORMAT_EXTENSIBLE;
              testFmt.Format.nChannels = mixFmt->nChannels > 0 ? mixFmt->nChannels : 2;
              testFmt.Format.nSamplesPerSec = r;
              testFmt.Format.wBitsPerSample = 32;
              testFmt.Format.nBlockAlign = (testFmt.Format.nChannels * 32) / 8;
              testFmt.Format.nAvgBytesPerSec = r * testFmt.Format.nBlockAlign;
              testFmt.Format.cbSize = sizeof(WAVEFORMATEXTENSIBLE) - sizeof(WAVEFORMATEX);
              testFmt.Samples.wValidBitsPerSample = 32;
              testFmt.dwChannelMask = testFmt.Format.nChannels >= 2 ? (SPEAKER_FRONT_LEFT | SPEAKER_FRONT_RIGHT) : SPEAKER_FRONT_CENTER;
              testFmt.SubFormat = KSDATAFORMAT_SUBTYPE_IEEE_FLOAT;
              if (r == mixRate || probeClient->IsFormatSupported(AUDCLNT_SHAREMODE_EXCLUSIVE, &testFmt.Format, nullptr) == S_OK) {
                ratesArr.Set(rateOutIdx++, Napi::Number::New(env, r));
              }
            }
            CoTaskMemFree(mixFmt);
          }
          probeClient->Release();
        }
        if (rateOutIdx == 0) {
          ratesArr.Set(0u, Napi::Number::New(env, mixRate));
        }
        obj.Set("mixSampleRate", mixRate);
        obj.Set("supportedSampleRates", ratesArr);
        result.Set(outIdx++, obj);
        dev->Release();
      }
      collection->Release();
    }
    enumerator->Release();
  }
  if (comInit) CoUninitialize();
#else
  (void)classifyDeviceEndpointType;
#endif
  return result;
}

Napi::Value StartCapture(const Napi::CallbackInfo& info) {
  Napi::Env env = info.Env();
  if (g_running.load()) {
    return Napi::Boolean::New(env, true);
  }
  if (g_captureThread.joinable()) {
    g_captureThread.join();
  }
  std::string deviceId;
  if (info.Length() > 0 && info[0].IsString()) {
    deviceId = info[0].As<Napi::String>().Utf8Value();
  }
  g_targetDeviceId = deviceId;
#ifdef _WIN32
  g_running.store(true);
  g_captureThread = std::thread(captureLoop, deviceId);
  return Napi::Boolean::New(env, true);
#else
  return Napi::Boolean::New(env, false);
#endif
}

Napi::Value StopCapture(const Napi::CallbackInfo& info) {
  Napi::Env env = info.Env();
  g_running.store(false);
  if (g_captureThread.joinable()) g_captureThread.join();
  return Napi::Boolean::New(env, true);
}

Napi::Value IsCapturing(const Napi::CallbackInfo& info) {
  return Napi::Boolean::New(info.Env(), g_running.load());
}

Napi::Value UpdateDspConfig(const Napi::CallbackInfo& info) {
  Napi::Env env = info.Env();
  if (info.Length() < 1 || !info[0].IsObject()) {
    return Napi::Boolean::New(env, false);
  }
  Napi::Object obj = info[0].As<Napi::Object>();
  DspState next;
  {
    std::lock_guard<std::mutex> lock(g_configMutex);
    next = g_dspConfig;
  }

  if (obj.Has("dspEnabled")) next.enabled = obj.Get("dspEnabled").ToBoolean().Value();
  if (obj.Has("preampDb")) next.preampDb = obj.Get("preampDb").ToNumber().DoubleValue();
  if (obj.Has("autoPreamp")) next.autoPreamp = obj.Get("autoPreamp").ToBoolean().Value();
  if (obj.Has("lowCutHz")) next.lowCutHz = obj.Get("lowCutHz").ToNumber().DoubleValue();
  if (obj.Has("bassBoostPercent")) next.bassBoostPercent = obj.Get("bassBoostPercent").ToNumber().DoubleValue();
  if (obj.Has("virtualizerPercent")) next.virtualizerPercent = obj.Get("virtualizerPercent").ToNumber().DoubleValue();
  if (obj.Has("orbit3dEnabled")) next.orbit3dEnabled = obj.Get("orbit3dEnabled").ToBoolean().Value();
  if (obj.Has("orbit3dSpeedHz")) next.orbit3dSpeedHz = obj.Get("orbit3dSpeedHz").ToNumber().DoubleValue();
  if (obj.Has("orbit3dDepthPercent")) next.orbit3dDepthPercent = obj.Get("orbit3dDepthPercent").ToNumber().DoubleValue();
  if (obj.Has("stereoBalance")) next.stereoBalance = obj.Get("stereoBalance").ToNumber().DoubleValue();
  if (obj.Has("limiterEnabled")) next.limiterEnabled = obj.Get("limiterEnabled").ToBoolean().Value();
  if (obj.Has("mbcEnabled")) next.mbcEnabled = obj.Get("mbcEnabled").ToBoolean().Value();
  if (obj.Has("apoIntegration")) next.apoIntegration = obj.Get("apoIntegration").ToBoolean().Value();
  if (obj.Has("binaural3dEnabled")) next.binaural3dEnabled = obj.Get("binaural3dEnabled").ToBoolean().Value();
  if (obj.Has("binauralRoomSizePercent")) next.binauralRoomSizePercent = obj.Get("binauralRoomSizePercent").ToNumber().DoubleValue();
  if (obj.Has("binauralSurroundIntensityPercent")) next.binauralSurroundIntensityPercent = obj.Get("binauralSurroundIntensityPercent").ToNumber().DoubleValue();
  if (obj.Has("subBassPunchPercent")) next.subBassPunchPercent = obj.Get("subBassPunchPercent").ToNumber().DoubleValue();
  if (obj.Has("fidelityEnhancerPercent")) next.fidelityEnhancerPercent = obj.Get("fidelityEnhancerPercent").ToNumber().DoubleValue();
  if (obj.Has("nightModeEnabled")) next.nightModeEnabled = obj.Get("nightModeEnabled").ToBoolean().Value();
  if (obj.Has("karaokeEnabled")) next.karaokeEnabled = obj.Get("karaokeEnabled").ToBoolean().Value();
  if (obj.Has("karaokeVocalCutPercent")) next.karaokeVocalCutPercent = obj.Get("karaokeVocalCutPercent").ToNumber().DoubleValue();
  if (obj.Has("volumeBoostPercent")) next.volumeBoostPercent = obj.Get("volumeBoostPercent").ToNumber().DoubleValue();
  if (obj.Has("sleepFadeMultiplier")) next.sleepFadeMultiplier = obj.Get("sleepFadeMultiplier").ToNumber().DoubleValue();
  if (obj.Has("idleAutoSuspendEnabled")) next.idleAutoSuspendEnabled = obj.Get("idleAutoSuspendEnabled").ToBoolean().Value();
  if (obj.Has("renderDeviceId") && obj.Get("renderDeviceId").IsString()) {
    next.renderDeviceId = obj.Get("renderDeviceId").As<Napi::String>().Utf8Value();
  }

  if (obj.Has("autoEqGains") && obj.Get("autoEqGains").IsArray()) {
    Napi::Array aq = obj.Get("autoEqGains").As<Napi::Array>();
    const uint32_t len = std::min<uint32_t>(aq.Length(), kNumBands);
    for (uint32_t i = 0; i < len; ++i) {
      next.autoEqGains[i] = aq.Get(i).ToNumber().DoubleValue();
    }
  } else if (obj.Has("autoEqProfileId") && obj.Get("autoEqProfileId").IsNull()) {
    for (int i = 0; i < kNumBands; ++i) {
      next.autoEqGains[i] = 0.0;
      next.autoEqQs[i] = 1.41;
    }
  }

  if (obj.Has("autoEqQs") && obj.Get("autoEqQs").IsArray()) {
    Napi::Array aqq = obj.Get("autoEqQs").As<Napi::Array>();
    const uint32_t len = std::min<uint32_t>(aqq.Length(), kNumBands);
    for (uint32_t i = 0; i < len; ++i) {
      next.autoEqQs[i] = aqq.Get(i).ToNumber().DoubleValue();
    }
  }

  if (obj.Has("bands") && obj.Get("bands").IsArray()) {
    Napi::Array bands = obj.Get("bands").As<Napi::Array>();
    const uint32_t len = std::min<uint32_t>(bands.Length(), kNumBands);
    for (uint32_t i = 0; i < len; ++i) {
      Napi::Value v = bands.Get(i);
      if (v.IsObject()) {
        Napi::Object b = v.As<Napi::Object>();
        if (b.Has("gainDb")) next.bandGains[i] = b.Get("gainDb").ToNumber().DoubleValue();
        if (b.Has("qFactor")) next.bandQs[i] = b.Get("qFactor").ToNumber().DoubleValue();
        if (b.Has("enabled")) next.bandEnabled[i] = b.Get("enabled").ToBoolean().Value();
      }
    }
  }

  auto copyBandArray = [&](const char* key, double dst[kNumBands], double lo, double hi) {
    if (obj.Has(key) && obj.Get(key).IsArray()) {
      Napi::Array arr = obj.Get(key).As<Napi::Array>();
      const uint32_t len = std::min<uint32_t>(arr.Length(), kNumBands);
      for (uint32_t i = 0; i < len; ++i) {
        dst[i] = std::clamp(arr.Get(i).ToNumber().DoubleValue(), lo, hi);
      }
    }
  };
  copyBandArray("targetMorphGains", next.targetMorphGains, -15.0, 15.0);
  copyBandArray("matchEqGains", next.matchEqGains, -12.0, 12.0);
  copyBandArray("micCalGains", next.micCalGains, -12.0, 12.0);
  copyBandArray("leftEarGains", next.leftEarGains, -12.0, 12.0);
  copyBandArray("rightEarGains", next.rightEarGains, -12.0, 12.0);

  if (obj.Has("bs2bEnabled")) next.bs2bEnabled = obj.Get("bs2bEnabled").ToBoolean().Value();
  if (obj.Has("bs2bCutoffHz")) next.bs2bCutoffHz = std::clamp(obj.Get("bs2bCutoffHz").ToNumber().DoubleValue(), 300.0, 2000.0);
  if (obj.Has("bs2bFeedDb")) next.bs2bFeedDb = std::clamp(obj.Get("bs2bFeedDb").ToNumber().DoubleValue(), 1.0, 12.0);
  if (obj.Has("hrtfEnabled")) next.hrtfEnabled = obj.Get("hrtfEnabled").ToBoolean().Value();
  if (obj.Has("headTrackingEnabled")) next.headTrackingEnabled = obj.Get("headTrackingEnabled").ToBoolean().Value();
  if (obj.Has("hrtfAzimuthDeg")) next.hrtfAzimuthDeg = std::clamp(obj.Get("hrtfAzimuthDeg").ToNumber().DoubleValue(), -90.0, 90.0);
  if (obj.Has("hrtfElevationDeg")) next.hrtfElevationDeg = std::clamp(obj.Get("hrtfElevationDeg").ToNumber().DoubleValue(), -45.0, 60.0);
  if (obj.Has("hrtfWet")) next.hrtfWet = std::clamp(obj.Get("hrtfWet").ToNumber().DoubleValue(), 0.0, 1.0);
  if (obj.Has("wasapiExclusiveMode")) next.wasapiExclusiveMode = obj.Get("wasapiExclusiveMode").ToBoolean().Value();
  if (obj.Has("hardwareSampleRateLockHz")) {
    const uint32_t reqRate = obj.Get("hardwareSampleRateLockHz").ToNumber().Uint32Value();
    next.hardwareSampleRateLockHz = (reqRate == 48000u || reqRate == 96000u || reqRate == 192000u) ? reqRate : 0u;
  }

  if (obj.Has("phaseMode")) {
    Napi::Value pm = obj.Get("phaseMode");
    if (pm.IsString()) {
      const std::string modeStr = pm.As<Napi::String>().Utf8Value();
      next.phaseMode = (modeStr == "LINEAR_PHASE_FFT" || modeStr == "linear") ? EQ_PHASE_LINEAR_FFT : EQ_PHASE_MINIMUM;
    } else if (pm.IsNumber()) {
      next.phaseMode = pm.ToNumber().Int32Value() == 1 ? EQ_PHASE_LINEAR_FFT : EQ_PHASE_MINIMUM;
    }
  }
  if (obj.Has("useCoreDspV2") && obj.Get("useCoreDspV2").IsBoolean()) {
    g_useCoreDspV2.store(obj.Get("useCoreDspV2").ToBoolean().Value(), std::memory_order_relaxed);
  }
  if (obj.Has("dynamicEqEnabled")) next.dynamicEqEnabled = obj.Get("dynamicEqEnabled").ToBoolean().Value();
  if (obj.Has("dynamicEqThresholdDb")) next.dynamicEqThresholdDb = std::clamp(obj.Get("dynamicEqThresholdDb").ToNumber().DoubleValue(), -48.0, -3.0);
  if (obj.Has("suppressor24BandEnabled")) next.suppressor24BandEnabled = obj.Get("suppressor24BandEnabled").ToBoolean().Value();
  if (obj.Has("suppressor24BandDepthPercent")) {
    next.resonanceDepth = std::clamp(obj.Get("suppressor24BandDepthPercent").ToNumber().DoubleValue() / 100.0, 0.0, 1.0);
  } else if (obj.Has("resonanceDepth")) {
    next.resonanceDepth = std::clamp(obj.Get("resonanceDepth").ToNumber().DoubleValue(), 0.0, 1.0);
  }
  if (obj.Has("midSideEqEnabled")) next.midSideEqEnabled = obj.Get("midSideEqEnabled").ToBoolean().Value();
  if (obj.Has("midGainDb")) next.midGainDb = std::clamp(obj.Get("midGainDb").ToNumber().DoubleValue(), -12.0, 12.0);
  if (obj.Has("sideGainDb")) next.sideGainDb = std::clamp(obj.Get("sideGainDb").ToNumber().DoubleValue(), -12.0, 12.0);
  if (obj.Has("stereoWidth")) next.stereoWidth = std::clamp(obj.Get("stereoWidth").ToNumber().DoubleValue(), 0.0, 2.0);
  if (obj.Has("firConvolverEnabled")) next.firConvolverEnabled = obj.Get("firConvolverEnabled").ToBoolean().Value();
  if (obj.Has("firConvolverWetPercent")) {
    next.firConvolverWet = std::clamp(obj.Get("firConvolverWetPercent").ToNumber().DoubleValue() / 100.0, 0.0, 1.0);
  } else if (obj.Has("firConvolverWet")) {
    next.firConvolverWet = std::clamp(obj.Get("firConvolverWet").ToNumber().DoubleValue(), 0.0, 1.0);
  }
  if (obj.Has("exciterMode")) {
    next.exciterMode = std::clamp(obj.Get("exciterMode").ToNumber().Int32Value(), 0, 3);
  } else if (obj.Has("analogExciterEnabled")) {
    next.exciterMode = obj.Get("analogExciterEnabled").ToBoolean().Value() ? EQ_EXCITER_WARM_TUBE : EQ_EXCITER_CLEAN_DIGITAL;
  }
  if (obj.Has("analogExciterDrivePercent")) {
    next.exciterDrive = std::clamp(obj.Get("analogExciterDrivePercent").ToNumber().DoubleValue() / 100.0, 0.0, 1.0);
  } else if (obj.Has("exciterDrive")) {
    next.exciterDrive = std::clamp(obj.Get("exciterDrive").ToNumber().DoubleValue(), 0.0, 1.0);
  }

  {
    std::lock_guard<std::mutex> lock(g_configMutex);
    g_dspConfig = next;
  }
  bool crossfading = false;
  {
    std::lock_guard<std::mutex> lock(g_processorMutex);
    g_blockProcessor.configure(next, 48000.0);
    crossfading = g_blockProcessor.isCrossfading();
  }

  bool apoSynced = false;
#ifdef _WIN32
  apoSynced = syncEqualizerApoConfig(next);
  EqCoreParams shmParams{};
  syncDspStateToCoreParams(next, shmParams);
  uint32_t currentRate = 48000u;
  {
    std::lock_guard<std::mutex> lock(g_spectrumMutex);
    currentRate = g_snapshot.sampleRate > 0u ? g_snapshot.sampleRate : 48000u;
  }
  const bool shmSynced = writeApoSharedMemorySnapshot(shmParams, currentRate);
  apoSynced = apoSynced || shmSynced;
#endif
  {
    std::lock_guard<std::mutex> lock(g_spectrumMutex);
    g_snapshot.apoActive = apoSynced;
    g_snapshot.crossfading = crossfading;
  }
  return Napi::Boolean::New(env, true);
}

Napi::Value ProcessAudioBlock(const Napi::CallbackInfo& info) {
  Napi::Env env = info.Env();
  if (info.Length() < 1 || !info[0].IsTypedArray()) {
    return Napi::Boolean::New(env, false);
  }
  Napi::TypedArray ta = info[0].As<Napi::TypedArray>();
  if (ta.TypedArrayType() != napi_float32_array) {
    return Napi::Boolean::New(env, false);
  }
  Napi::Float32Array buf = ta.As<Napi::Float32Array>();
  const size_t sampleCount = buf.ElementLength();
  if (sampleCount < 2) return Napi::Boolean::New(env, true);

  double sampleRate = 48000.0;
  if (info.Length() > 1 && info[1].IsNumber()) {
    sampleRate = std::max(8000.0, info[1].ToNumber().DoubleValue());
  }

  DspState cfgCopy;
  {
    std::lock_guard<std::mutex> lock(g_configMutex);
    cfgCopy = g_dspConfig;
  }

  float* data = buf.Data();
  const size_t frames = sampleCount / 2;
  if (!cfgCopy.enabled && cfgCopy.sleepFadeMultiplier >= 0.999) {
    return Napi::Boolean::New(env, true);
  }
  float peak = 0.0f;
  for (size_t i = 0; i < frames * 2; ++i) {
    const float a = std::abs(data[i]);
    if (a > peak) peak = a;
  }
  std::lock_guard<std::mutex> lock(g_processorMutex);
  g_blockProcessor.configure(cfgCopy, sampleRate);
  g_blockProcessor.noteInputPeak(peak, frames);
  if (peak <= 1e-6f && (g_blockProcessor.isSilentSettled() || g_blockProcessor.isIdleAutoSuspended())) {
    std::lock_guard<std::mutex> sLock(g_spectrumMutex);
    g_snapshot.idleSuspended = g_blockProcessor.isIdleAutoSuspended();
    g_snapshot.crossfading = g_blockProcessor.isCrossfading();
    return Napi::Boolean::New(env, true);
  }
  for (size_t f = 0; f < frames; ++f) {
    double l = static_cast<double>(data[f * 2]);
    double r = static_cast<double>(data[f * 2 + 1]);
    g_blockProcessor.processFrame(l, r);
    data[f * 2] = static_cast<float>(l);
    data[f * 2 + 1] = static_cast<float>(r);
  }
  {
    std::lock_guard<std::mutex> sLock(g_spectrumMutex);
    g_snapshot.idleSuspended = g_blockProcessor.isIdleAutoSuspended();
    g_snapshot.crossfading = g_blockProcessor.isCrossfading();
  }
  return Napi::Boolean::New(env, true);
}

Napi::Value GetSpectrumFrame(const Napi::CallbackInfo& info) {
  Napi::Env env = info.Env();
  SpectrumSnapshot snap;
  {
    std::lock_guard<std::mutex> lock(g_spectrumMutex);
    snap = g_snapshot;
  }
  Napi::Object out = Napi::Object::New(env);
  Napi::Array bins = Napi::Array::New(env, kSpectrumBins);
  for (int i = 0; i < kSpectrumBins; ++i) {
    bins.Set(i, Napi::Number::New(env, snap.bins[i]));
  }
  Napi::Array iso10 = Napi::Array::New(env, kNumBands);
  for (int i = 0; i < kNumBands; ++i) {
    iso10.Set(i, Napi::Number::New(env, snap.iso10Db[i]));
  }
  out.Set("bins", bins);
  out.Set("iso10Db", iso10);
  out.Set("bassEnergy", snap.bassEnergy);
  out.Set("vocalEnergy", snap.vocalEnergy);
  out.Set("rmsDbfs", snap.rmsDbfs);
  out.Set("isPlaying", snap.isPlaying);
  out.Set("idleSuspended", snap.idleSuspended);
  out.Set("crossfading", snap.crossfading);
  out.Set("sampleRate", snap.sampleRate);
  out.Set("channels", snap.channels);
  out.Set("apoActive", snap.apoActive);
  out.Set("exclusiveModeActive", snap.exclusiveModeActive);
  out.Set("lockedSampleRate", snap.lockedSampleRate);
  return out;
}

Napi::Value ListAppSessions(const Napi::CallbackInfo& info) {
  Napi::Env env = info.Env();
  Napi::Array result = Napi::Array::New(env);
#ifdef _WIN32
  HRESULT hrInit = CoInitializeEx(nullptr, COINIT_MULTITHREADED);
  bool didInit = SUCCEEDED(hrInit);
  IMMDeviceEnumerator* enumerator = nullptr;
  if (SUCCEEDED(CoCreateInstance(__uuidof(MMDeviceEnumerator), nullptr, CLSCTX_ALL,
                                 __uuidof(IMMDeviceEnumerator), reinterpret_cast<void**>(&enumerator))) && enumerator) {
    IMMDevice* device = nullptr;
    if (SUCCEEDED(enumerator->GetDefaultAudioEndpoint(eRender, eConsole, &device)) && device) {
      IAudioSessionManager2* mgr = nullptr;
      if (SUCCEEDED(device->Activate(__uuidof(IAudioSessionManager2), CLSCTX_ALL, nullptr, reinterpret_cast<void**>(&mgr))) && mgr) {
        IAudioSessionEnumerator* sessionEnum = nullptr;
        if (SUCCEEDED(mgr->GetSessionEnumerator(&sessionEnum)) && sessionEnum) {
          int count = 0;
          sessionEnum->GetCount(&count);
          uint32_t outIdx = 0;
          for (int i = 0; i < count; ++i) {
            IAudioSessionControl* ctrl = nullptr;
            if (FAILED(sessionEnum->GetSession(i, &ctrl)) || !ctrl) continue;
            IAudioSessionControl2* ctrl2 = nullptr;
            ISimpleAudioVolume* vol = nullptr;
            IAudioMeterInformation* meter = nullptr;
            if (SUCCEEDED(ctrl->QueryInterface(__uuidof(IAudioSessionControl2), reinterpret_cast<void**>(&ctrl2))) && ctrl2) {
              DWORD pid = 0;
              ctrl2->GetProcessId(&pid);
              AudioSessionState state = AudioSessionStateInactive;
              ctrl->GetState(&state);
              float masterVol = 1.0f;
              BOOL muted = FALSE;
              if (SUCCEEDED(ctrl->QueryInterface(__uuidof(ISimpleAudioVolume), reinterpret_cast<void**>(&vol))) && vol) {
                vol->GetMasterVolume(&masterVol);
                vol->GetMute(&muted);
                vol->Release();
              }
              float peakVal = 0.0f;
              if (SUCCEEDED(ctrl->QueryInterface(__uuidof(IAudioMeterInformation), reinterpret_cast<void**>(&meter))) && meter) {
                meter->GetPeakValue(&peakVal);
                meter->Release();
              }
              std::string displayNameUtf8;
              LPWSTR dispWstr = nullptr;
              if (SUCCEEDED(ctrl->GetDisplayName(&dispWstr)) && dispWstr) {
                displayNameUtf8 = wideToUtf8(dispWstr);
                CoTaskMemFree(dispWstr);
              }
              std::string procName = pid == 0 ? "System Sounds" : ("PID " + std::to_string(pid));
              std::string exeName = pid == 0 ? "SystemSounds.exe" : "";
              if (pid != 0) {
                HANDLE hProc = OpenProcess(PROCESS_QUERY_LIMITED_INFORMATION, FALSE, pid);
                if (hProc) {
                  wchar_t exePath[MAX_PATH] = {0};
                  DWORD pathLen = MAX_PATH;
                  if (QueryFullProcessImageNameW(hProc, 0, exePath, &pathLen)) {
                    std::wstring wp(exePath);
                    size_t slash = wp.find_last_of(L"\\/");
                    std::wstring base = (slash != std::wstring::npos) ? wp.substr(slash + 1) : wp;
                    exeName = wideToUtf8(base.c_str());
                    size_t dot = base.find_last_of(L'.');
                    if (dot != std::wstring::npos) base = base.substr(0, dot);
                    procName = wideToUtf8(base.c_str());
                  }
                  CloseHandle(hProc);
                }
              }
              Napi::Object item = Napi::Object::New(env);
              item.Set("pid", static_cast<uint32_t>(pid));
              item.Set("name", procName);
              item.Set("exeName", exeName.empty() ? (procName + ".exe") : exeName);
              item.Set("displayName", displayNameUtf8);
              item.Set("volume", masterVol);
              item.Set("muted", static_cast<bool>(muted));
              item.Set("peakMeter", peakVal);
              item.Set("active", state == AudioSessionStateActive);
              result.Set(outIdx++, item);
              ctrl2->Release();
            }
            ctrl->Release();
          }
          sessionEnum->Release();
        }
        mgr->Release();
      }
      device->Release();
    }
    enumerator->Release();
  }
  if (didInit) CoUninitialize();
#endif
  return result;
}

Napi::Value SetAppSessionVolume(const Napi::CallbackInfo& info) {
  Napi::Env env = info.Env();
  if (info.Length() < 3) return Napi::Boolean::New(env, false);
  uint32_t targetPid = info[0].ToNumber().Uint32Value();
  float volume = static_cast<float>(std::clamp(info[1].ToNumber().DoubleValue(), 0.0, 1.0));
  bool muted = info[2].ToBoolean().Value();
  bool updated = false;
#ifdef _WIN32
  HRESULT hrInit = CoInitializeEx(nullptr, COINIT_MULTITHREADED);
  bool didInit = SUCCEEDED(hrInit);
  IMMDeviceEnumerator* enumerator = nullptr;
  if (SUCCEEDED(CoCreateInstance(__uuidof(MMDeviceEnumerator), nullptr, CLSCTX_ALL,
                                 __uuidof(IMMDeviceEnumerator), reinterpret_cast<void**>(&enumerator))) && enumerator) {
    IMMDevice* device = nullptr;
    if (SUCCEEDED(enumerator->GetDefaultAudioEndpoint(eRender, eConsole, &device)) && device) {
      IAudioSessionManager2* mgr = nullptr;
      if (SUCCEEDED(device->Activate(__uuidof(IAudioSessionManager2), CLSCTX_ALL, nullptr, reinterpret_cast<void**>(&mgr))) && mgr) {
        IAudioSessionEnumerator* sessionEnum = nullptr;
        if (SUCCEEDED(mgr->GetSessionEnumerator(&sessionEnum)) && sessionEnum) {
          int count = 0;
          sessionEnum->GetCount(&count);
          for (int i = 0; i < count; ++i) {
            IAudioSessionControl* ctrl = nullptr;
            if (FAILED(sessionEnum->GetSession(i, &ctrl)) || !ctrl) continue;
            IAudioSessionControl2* ctrl2 = nullptr;
            if (SUCCEEDED(ctrl->QueryInterface(__uuidof(IAudioSessionControl2), reinterpret_cast<void**>(&ctrl2))) && ctrl2) {
              DWORD pid = 0;
              ctrl2->GetProcessId(&pid);
              if (pid == targetPid) {
                ISimpleAudioVolume* vol = nullptr;
                if (SUCCEEDED(ctrl->QueryInterface(__uuidof(ISimpleAudioVolume), reinterpret_cast<void**>(&vol))) && vol) {
                  vol->SetMasterVolume(volume, nullptr);
                  vol->SetMute(muted ? TRUE : FALSE, nullptr);
                  vol->Release();
                  updated = true;
                }
              }
              ctrl2->Release();
            }
            ctrl->Release();
          }
          sessionEnum->Release();
        }
        mgr->Release();
      }
      device->Release();
    }
    enumerator->Release();
  }
  if (didInit) CoUninitialize();
#else
  (void)targetPid;
  (void)volume;
  (void)muted;
#endif
  return Napi::Boolean::New(env, updated);
}

EqCoreHandle* ensureCoreDspHandleLocked(double sampleRate) {
  const double safeRate = std::clamp(sampleRate, 8000.0, 384000.0);
  if (!g_coreDspHandle) {
    g_coreDspHandle = eq_core_create(safeRate, 1024u);
    g_coreDspSampleRate = safeRate;
  } else if (std::abs(safeRate - g_coreDspSampleRate) > 1.0) {
    eq_core_set_sample_rate(g_coreDspHandle, safeRate);
    g_coreDspSampleRate = safeRate;
  }
  return g_coreDspHandle;
}

void syncDspStateToCoreParams(const DspState& cfg, EqCoreParams& out) {
  eq_core_default_params(&out);
  out.bypassed = cfg.enabled ? 0 : 1;
  out.preamp_db = cfg.preampDb;
  out.auto_preamp_enabled = cfg.autoPreamp ? 1 : 0;
  out.phase_mode = (cfg.phaseMode == EQ_PHASE_LINEAR_FFT) ? EQ_PHASE_LINEAR_FFT : EQ_PHASE_MINIMUM;
  for (int i = 0; i < kNumBands; ++i) {
    const double baseBand = cfg.bandEnabled[i] ? (cfg.bandGains[i] + cfg.autoEqGains[i]) : cfg.autoEqGains[i];
    const double earAvg = 0.5 * (cfg.leftEarGains[i] + cfg.rightEarGains[i]);
    out.iso_gains_db[i] = std::clamp(
      baseBand + cfg.targetMorphGains[i] + cfg.matchEqGains[i] + cfg.micCalGains[i] + earAvg,
      -18.0,
      18.0);
  }
  out.dynamic_eq_enabled = cfg.dynamicEqEnabled ? 1 : 0;
  if (cfg.dynamicEqEnabled) {
    out.dynamic_eq_band_count = 3;
    const double dynFreqs[3] = {250.0, 2800.0, 6800.0};
    for (int d = 0; d < 3; ++d) {
      out.dynamic_eq_bands[d].enabled = 1;
      out.dynamic_eq_bands[d].frequency_hz = dynFreqs[d];
      out.dynamic_eq_bands[d].q = 2.0;
      out.dynamic_eq_bands[d].threshold_db = cfg.dynamicEqThresholdDb;
      out.dynamic_eq_bands[d].ratio = 2.6;
      out.dynamic_eq_bands[d].max_cut_db = 6.0;
      out.dynamic_eq_bands[d].attack_ms = 10.0;
      out.dynamic_eq_bands[d].release_ms = 110.0;
    }
  }
  out.resonance_suppressor_enabled = cfg.suppressor24BandEnabled ? 1 : 0;
  out.resonance_depth = cfg.suppressor24BandEnabled ? std::clamp(cfg.resonanceDepth > 0.01 ? cfg.resonanceDepth : 0.45, 0.0, 1.0) : 0.0;
  out.ms_eq_enabled = cfg.midSideEqEnabled ? 1 : 0;
  out.stereo_width = std::clamp(cfg.stereoWidth, 0.0, 2.0);
  if (cfg.midSideEqEnabled) {
    out.ms_mid_band_count = 1;
    out.ms_mid_bands[0] = {1, EQ_FILTER_PEAK, 1200.0, cfg.midGainDb, 0.9};
    out.ms_side_band_count = 1;
    out.ms_side_bands[0] = {1, EQ_FILTER_HIGH_SHELF, 4200.0, cfg.sideGainDb, 0.75};
  }
  out.convolver_enabled = cfg.firConvolverEnabled ? 1 : 0;
  out.convolver_wet = std::clamp(cfg.firConvolverWet, 0.0, 1.0);
  out.virtual_bass_enabled = (cfg.subBassPunchPercent > 1.0) ? 1 : 0;
  out.virtual_bass_amount = std::clamp(cfg.subBassPunchPercent, 0.0, 100.0) / 100.0;
  out.excursion_protection_enabled = (cfg.lowCutHz >= 20.0) ? 1 : 0;
  out.excursion_hpf_hz = std::clamp(cfg.lowCutHz > 0.0 ? cfg.lowCutHz : 45.0, 20.0, 120.0);
  out.multiband_enabled = cfg.mbcEnabled ? 1 : 0;
  out.true_peak_limiter_enabled = cfg.limiterEnabled ? 1 : 0;
  out.auto_loudness_enabled = cfg.nightModeEnabled ? 1 : 0;
  out.listening_volume_pct = cfg.nightModeEnabled ? 25.0 : 80.0;
  out.exciter_mode = std::clamp(cfg.exciterMode, 0, 3);
  out.exciter_drive = std::clamp(cfg.exciterDrive > 0.01 ? cfg.exciterDrive : (cfg.fidelityEnhancerPercent / 100.0), 0.0, 1.0);
  out.exciter_mix = (out.exciter_drive > 0.01) ? 0.55 : 0.0;
  out.bs2b_enabled = (cfg.bs2bEnabled || cfg.binaural3dEnabled) ? 1 : 0;
  out.bs2b_cutoff_hz = std::clamp(cfg.bs2bCutoffHz, 300.0, 2000.0);
  out.bs2b_feed_db = std::clamp(cfg.bs2bFeedDb, 1.0, 12.0);
  out.hrtf_enabled = (cfg.hrtfEnabled || cfg.headTrackingEnabled || cfg.binaural3dEnabled) ? 1 : 0;
  out.hrtf_azimuth_deg = std::clamp(cfg.hrtfAzimuthDeg, -90.0, 90.0);
  out.hrtf_elevation_deg = std::clamp(cfg.hrtfElevationDeg, -45.0, 60.0);
  out.hrtf_wet = std::clamp(cfg.hrtfWet, 0.0, 1.0);
}

Napi::Value GetCoreDspVersion(const Napi::CallbackInfo& info) {
  return Napi::String::New(info.Env(), eq_core_version_string());
}

Napi::Value SetUseCoreDspV2(const Napi::CallbackInfo& info) {
  Napi::Env env = info.Env();
  if (info.Length() > 0 && info[0].IsBoolean()) {
    g_useCoreDspV2.store(info[0].As<Napi::Boolean>().Value());
  }
  return Napi::Boolean::New(env, g_useCoreDspV2.load());
}

Napi::Value IsUseCoreDspV2Enabled(const Napi::CallbackInfo& info) {
  return Napi::Boolean::New(info.Env(), g_useCoreDspV2.load());
}

Napi::Value ProcessCoreDspBlock(const Napi::CallbackInfo& info) {
  Napi::Env env = info.Env();
  if (info.Length() < 1 || !info[0].IsTypedArray()) {
    return Napi::Boolean::New(env, false);
  }
  Napi::TypedArray ta = info[0].As<Napi::TypedArray>();
  if (ta.TypedArrayType() != napi_float32_array) {
    return Napi::Boolean::New(env, false);
  }
  Napi::Float32Array buf = ta.As<Napi::Float32Array>();
  const size_t frames = buf.ElementLength() / 2;
  if (frames == 0) {
    return Napi::Boolean::New(env, true);
  }
  double sampleRate = 48000.0;
  if (info.Length() > 1 && info[1].IsNumber()) {
    sampleRate = info[1].ToNumber().DoubleValue();
  }

  DspState cfgCopy;
  {
    std::lock_guard<std::mutex> lock(g_configMutex);
    cfgCopy = g_dspConfig;
  }
  EqCoreParams params{};
  syncDspStateToCoreParams(cfgCopy, params);

  std::lock_guard<std::mutex> coreLock(g_coreDspMutex);
  EqCoreHandle* handle = ensureCoreDspHandleLocked(sampleRate);
  if (!handle) {
    return Napi::Boolean::New(env, false);
  }
  eq_core_set_params(handle, &params);
  const int32_t st = eq_core_process_interleaved_f32(handle, buf.Data(), static_cast<uint32_t>(frames));
  return Napi::Boolean::New(env, st == EQ_CORE_OK);
}

Napi::Value ParseCorePeqText(const Napi::CallbackInfo& info) {
  Napi::Env env = info.Env();
  Napi::Object res = Napi::Object::New(env);
  if (info.Length() < 1 || !info[0].IsString()) {
    res.Set("ok", false);
    return res;
  }
  const std::string text = info[0].As<Napi::String>().Utf8Value();
  const int32_t hint = (info.Length() > 1 && info[1].IsNumber()) ? info[1].ToNumber().Int32Value() : EQ_FORMAT_AUTO;

  EqCoreParsedPeq parsed{};
  const int32_t st = eq_core_parse_peq_text(text.c_str(), text.size(), hint, &parsed);
  res.Set("ok", st == EQ_CORE_OK);
  res.Set("preampDb", parsed.preamp_db);
  Napi::Array bands = Napi::Array::New(env, static_cast<size_t>(std::max<int32_t>(0, parsed.band_count)));
  for (int32_t i = 0; i < parsed.band_count; ++i) {
    Napi::Object b = Napi::Object::New(env);
    b.Set("enabled", parsed.bands[i].enabled != 0);
    b.Set("type", parsed.bands[i].type);
    b.Set("frequencyHz", parsed.bands[i].frequency_hz);
    b.Set("gainDb", parsed.bands[i].gain_db);
    b.Set("q", parsed.bands[i].q);
    bands.Set(static_cast<uint32_t>(i), b);
  }
  res.Set("bands", bands);
  return res;
}

Napi::Value GetCoreDspTelemetry(const Napi::CallbackInfo& info) {
  Napi::Env env = info.Env();
  Napi::Object out = Napi::Object::New(env);
  EqCoreTelemetry tel{};
  {
    std::lock_guard<std::mutex> coreLock(g_coreDspMutex);
    EqCoreHandle* handle = ensureCoreDspHandleLocked(g_coreDspSampleRate);
    if (handle) {
      eq_core_get_telemetry(handle, &tel);
    }
  }
  out.Set("inputRmsDbfs", tel.input_rms_dbfs);
  out.Set("outputRmsDbfs", tel.output_rms_dbfs);
  out.Set("outputTruePeakDbfs", tel.output_true_peak_dbfs);
  out.Set("momentaryLufs", tel.momentary_lufs);
  out.Set("shortTermLufs", tel.short_term_lufs);
  out.Set("integratedLufs", tel.integrated_lufs);
  out.Set("limiterGainReductionDb", tel.limiter_gain_reduction_db);
  out.Set("resonanceAvgReductionDb", tel.resonance_avg_reduction_db);
  out.Set("silenceGateActive", tel.silence_gate_active != 0);
  out.Set("latencySamples", tel.latency_samples);
  return out;
}

} // namespace

Napi::Object Init(Napi::Env env, Napi::Object exports) {
  exports.Set("listDevices", Napi::Function::New(env, ListDevices));
  exports.Set("startCapture", Napi::Function::New(env, StartCapture));
  exports.Set("stopCapture", Napi::Function::New(env, StopCapture));
  exports.Set("isCapturing", Napi::Function::New(env, IsCapturing));
  exports.Set("updateDspConfig", Napi::Function::New(env, UpdateDspConfig));
  exports.Set("processAudioBlock", Napi::Function::New(env, ProcessAudioBlock));
  exports.Set("getSpectrumFrame", Napi::Function::New(env, GetSpectrumFrame));
  exports.Set("listAppSessions", Napi::Function::New(env, ListAppSessions));
  exports.Set("setAppSessionVolume", Napi::Function::New(env, SetAppSessionVolume));
  exports.Set("getCoreDspVersion", Napi::Function::New(env, GetCoreDspVersion));
  exports.Set("setUseCoreDspV2", Napi::Function::New(env, SetUseCoreDspV2));
  exports.Set("isUseCoreDspV2Enabled", Napi::Function::New(env, IsUseCoreDspV2Enabled));
  exports.Set("processCoreDspBlock", Napi::Function::New(env, ProcessCoreDspBlock));
  exports.Set("parseCorePeqText", Napi::Function::New(env, ParseCorePeqText));
  exports.Set("getCoreDspTelemetry", Napi::Function::New(env, GetCoreDspTelemetry));
  return exports;
}

NODE_API_MODULE(wasapi_dsp, Init)
