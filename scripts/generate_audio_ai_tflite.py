#!/usr/bin/env python3
"""
Generates Equiliser Pro v2.0's compact (~1.16 MB) 8-bit quantized TFLite v3
Multi-Head Neural Brain: app/src/main/assets/equiliser_audio_ai_v200.tflite.

Model Graph (TFL3 FlatBuffer, universal builtin op version = 1):
  Input:  FLOAT32 [1, 128] (4 temporal windows x 32 normalized acoustic features)
  Trunk:
    Layer1: UINT8 [512, 128]  -> DEQUANTIZE -> FULLY_CONNECTED (RELU) -> [1, 512]
    Layer2: UINT8 [1024, 512] -> DEQUANTIZE -> FULLY_CONNECTED (RELU) -> [1, 1024]
    Layer3: UINT8 [512, 1024] -> DEQUANTIZE -> FULLY_CONNECTED (RELU) -> [1, 512]
  Parallel Multi-Head Outputs:
    Head 0 (Scene):      UINT8 [10, 512] -> DEQUANTIZE -> FC (NONE) -> SOFTMAX  -> [1, 10]
    Head 1 (Properties): UINT8 [8, 512]  -> DEQUANTIZE -> FC (NONE) -> LOGISTIC -> [1, 8]
      [vocal_density, strings_guitar, tabla_percussion, sub_bass_energy,
       room_ambience, sibilance_harshness, dynamic_range, studio_brightness]
    Head 2 (DSP Deltas): UINT8 [16, 512] -> DEQUANTIZE -> FC (NONE) -> TANH     -> [1, 16]
      [0..9: continuous 10-band ISO PEQ deltas (-1..+1 -> +/-4.5 dB),
       10: dynamics compression ratio delta, 11: transient attack preserve delta,
       12: sub-bass punch delta, 13: harmonic exciter delta,
       14: M/S spatial width delta, 15: loudness target offset]

Feature layout per 32-element window (must match AudioFeatureExtractor.kt):
  0..15  : 16 normalized Log-Mel band energies [0, 1]
  16..23 : 8 normalized DCT-II MFCC coefficients (c0..c7) [-1, 1]
  24     : Spectral Centroid [0, 1]
  25     : Bass-to-Mid/High Energy Ratio (r / (1 + r)) [0, 1]
  26     : Zero-Crossing Rate (ZCR) [0, 1]
  27     : ZCR Modulation / Speech Rhythm Indicator [0, 1]
  28     : RMS Energy [0, 1]
  29     : Crest Factor [0, 1]
  30     : Dynamic Range [0, 1]
  31     : Spectral Flux [0, 1]
"""

import math
import os
import random
import struct
import sys

NUM_FRAMES = 4
FEAT_DIM = 32
IN_DIM = NUM_FRAMES * FEAT_DIM  # 128
H1 = 512
H2 = 1024
H3 = 512
NUM_CLASSES = 10
NUM_PROPERTIES = 8
NUM_DSP_DELTAS = 16

CLASS_NAMES = [
    "VOCALS_PODCAST",
    "HEAVY_BASS",
    "EDM_CLUB",
    "HIP_HOP",
    "BOLLYWOOD_POP",
    "ROCK_METAL",
    "LOFI_CHILL",
    "ACOUSTIC_CLASSICAL",
    "CINEMA",
    "GAMING",
]

PROPERTY_NAMES = [
    "vocal_density",
    "strings_guitar",
    "tabla_percussion",
    "sub_bass_energy",
    "room_ambience",
    "sibilance_harshness",
    "dynamic_range",
    "studio_brightness",
]

# Ground-truth continuous audio property prototypes per scene class (8 properties in [0, 1]):
# [vocal, strings_guitar, tabla_perc, sub_bass, room_amb, sibilance, dyn_range, brightness]
PROPERTY_PROTOTYPES = [
    [0.92, 0.14, 0.12, 0.10, 0.25, 0.42, 0.58, 0.40],  # 0: VOCALS_PODCAST
    [0.18, 0.12, 0.48, 0.96, 0.30, 0.16, 0.36, 0.20],  # 1: HEAVY_BASS
    [0.24, 0.22, 0.68, 0.86, 0.48, 0.62, 0.28, 0.78],  # 2: EDM_CLUB
    [0.64, 0.18, 0.66, 0.88, 0.32, 0.44, 0.48, 0.42],  # 3: HIP_HOP
    [0.82, 0.62, 0.74, 0.48, 0.44, 0.36, 0.44, 0.56],  # 4: BOLLYWOOD_POP
    [0.44, 0.84, 0.72, 0.46, 0.38, 0.74, 0.24, 0.72],  # 5: ROCK_METAL
    [0.28, 0.42, 0.30, 0.54, 0.62, 0.10, 0.26, 0.18],  # 6: LOFI_CHILL
    [0.58, 0.90, 0.56, 0.18, 0.78, 0.24, 0.82, 0.60],  # 7: ACOUSTIC_CLASSICAL
    [0.68, 0.48, 0.44, 0.78, 0.84, 0.32, 0.90, 0.48],  # 8: CINEMA
    [0.40, 0.26, 0.62, 0.24, 0.58, 0.68, 0.54, 0.84],  # 9: GAMING
]

# Continuous studio mastering delta targets per scene class (16 values in [-1, 1]):
# [0..9: ISO 31,62,125,250,500,1k,2k,4k,8k,16k (x4.5 dB),
#  10: comp_ratio, 11: transient_preserve, 12: sub_punch, 13: exciter, 14: ms_width, 15: loudness_off]
DSP_DELTA_PROTOTYPES = [
    [-0.50, -0.35, -0.25, -0.15,  0.15,  0.42,  0.58,  0.44, -0.18, -0.20,  0.35,  0.20, -0.45,  0.10, -0.20,  0.22],  # VOCALS_PODCAST
    [ 0.62,  0.54,  0.18, -0.20, -0.12,  0.12,  0.20,  0.26,  0.24,  0.20,  0.28,  0.45,  0.70,  0.28,  0.26, -0.25],  # HEAVY_BASS
    [ 0.46,  0.48,  0.14, -0.16, -0.10,  0.10,  0.26,  0.34,  0.32,  0.38,  0.22,  0.58,  0.54,  0.42,  0.48, -0.18],  # EDM_CLUB
    [ 0.56,  0.46,  0.10, -0.18,  0.04,  0.24,  0.34,  0.28,  0.16,  0.14,  0.30,  0.52,  0.62,  0.22,  0.24, -0.15],  # HIP_HOP
    [ 0.16,  0.24,  0.06, -0.12,  0.12,  0.36,  0.44,  0.30,  0.18,  0.24,  0.18,  0.48,  0.26,  0.30,  0.36,  0.05],  # BOLLYWOOD_POP
    [ 0.18,  0.22,  0.14, -0.14,  0.10,  0.28,  0.32, -0.12, -0.22,  0.18,  0.14,  0.62,  0.24,  0.18,  0.34, -0.12],  # ROCK_METAL
    [ 0.20,  0.24,  0.12,  0.04,  0.08,  0.14,  0.12,  0.06,  0.18,  0.28, -0.12,  0.18,  0.16,  0.26,  0.30,  0.10],  # LOFI_CHILL
    [-0.12,  0.04,  0.08,  0.02,  0.14,  0.24,  0.30,  0.28,  0.24,  0.34, -0.28,  0.68, -0.10,  0.34,  0.54,  0.12],  # ACOUSTIC_CLASSICAL
    [ 0.36,  0.26,  0.02, -0.14,  0.10,  0.32,  0.46,  0.38,  0.12,  0.18,  0.42,  0.40,  0.38,  0.20,  0.62,  0.14],  # CINEMA
    [-0.36, -0.26, -0.18, -0.08,  0.14,  0.28,  0.52,  0.60,  0.40,  0.22,  0.24,  0.74, -0.32,  0.24,  0.58,  0.18],  # GAMING
]

# Precompute DCT-II matrix matching AudioFeatureExtractor.kt (16 Mel -> 8 MFCC)
DCT_SCALE = math.sqrt(2.0 / 16.0)
DCT_MAT = [
    [
        (math.sqrt(1.0 / 16.0) if k == 0 else DCT_SCALE)
        * math.cos(math.pi * k * (m + 0.5) / 16.0)
        for m in range(16)
    ]
    for k in range(8)
]

# Realistic 16-band Log-Mel + scalar acoustic prototypes per class
# (mel16, centroid, bass_ratio, zcr, zcr_mod, rms, crest, dyn_range, flux)
PROTOTYPES = [
    # 0: VOCALS_PODCAST (speech formants 250Hz-4kHz, low sub, moderate-high ZCR, high ZCR mod)
    (
        [0.08, 0.10, 0.16, 0.28, 0.48, 0.68, 0.78, 0.74, 0.64, 0.56, 0.44, 0.30, 0.18, 0.12, 0.08, 0.05],
        0.38, 0.17, 0.30, 0.72, 0.28, 0.64, 0.56, 0.36,
    ),
    # 1: HEAVY_BASS (dominant sub/808 <120Hz, low centroid, very high bass ratio, low ZCR)
    (
        [0.90, 0.94, 0.86, 0.62, 0.40, 0.30, 0.26, 0.24, 0.22, 0.20, 0.18, 0.16, 0.14, 0.12, 0.10, 0.08],
        0.18, 0.76, 0.09, 0.14, 0.56, 0.54, 0.34, 0.44,
    ),
    # 2: EDM_CLUB (strong kick + bright synth/hats, high RMS, high flux, V-shape)
    (
        [0.74, 0.84, 0.76, 0.52, 0.36, 0.28, 0.26, 0.30, 0.36, 0.44, 0.54, 0.62, 0.66, 0.64, 0.56, 0.46],
        0.54, 0.56, 0.24, 0.22, 0.68, 0.44, 0.28, 0.68,
    ),
    # 3: HIP_HOP (deep 808 + crisp snare + rap vocal mids, moderate ZCR mod)
    (
        [0.84, 0.86, 0.72, 0.48, 0.38, 0.42, 0.46, 0.42, 0.38, 0.38, 0.42, 0.40, 0.34, 0.30, 0.24, 0.18],
        0.34, 0.60, 0.18, 0.38, 0.52, 0.62, 0.46, 0.54,
    ),
    # 4: BOLLYWOOD_POP (balanced punchy tabla lows + lush forward vocals + sparkle)
    (
        [0.44, 0.52, 0.56, 0.52, 0.54, 0.62, 0.66, 0.60, 0.52, 0.48, 0.44, 0.40, 0.38, 0.34, 0.28, 0.22],
        0.44, 0.38, 0.20, 0.32, 0.48, 0.46, 0.34, 0.42,
    ),
    # 5: ROCK_METAL (dense mid-high guitars/snare, low crest/compressed, high flux & ZCR)
    (
        [0.42, 0.50, 0.60, 0.64, 0.60, 0.58, 0.62, 0.68, 0.72, 0.74, 0.70, 0.64, 0.56, 0.48, 0.40, 0.30],
        0.58, 0.32, 0.34, 0.18, 0.66, 0.28, 0.22, 0.62,
    ),
    # 6: LOFI_CHILL (warm muted highs, soft RMS, relaxed crest, low flux, mellow bass)
    (
        [0.52, 0.56, 0.60, 0.56, 0.48, 0.40, 0.34, 0.28, 0.22, 0.16, 0.12, 0.08, 0.06, 0.04, 0.03, 0.02],
        0.22, 0.52, 0.10, 0.12, 0.24, 0.36, 0.20, 0.18,
    ),
    # 7: ACOUSTIC_CLASSICAL (clean open strings/voice, low sub, high air, high crest & dynamic range)
    (
        [0.16, 0.24, 0.34, 0.42, 0.50, 0.56, 0.60, 0.58, 0.56, 0.54, 0.52, 0.50, 0.48, 0.42, 0.34, 0.24],
        0.52, 0.22, 0.22, 0.26, 0.34, 0.66, 0.68, 0.28,
    ),
    # 8: CINEMA (wide LFE sub + clear dialogue + very high dynamic range & crest)
    (
        [0.72, 0.64, 0.46, 0.36, 0.42, 0.54, 0.58, 0.52, 0.46, 0.44, 0.42, 0.38, 0.32, 0.26, 0.22, 0.16],
        0.40, 0.48, 0.19, 0.48, 0.40, 0.78, 0.84, 0.48,
    ),
    # 9: GAMING (lean sub-bass, sharp 2-8 kHz footsteps/SFX, high centroid & ZCR, crisp flux)
    (
        [0.14, 0.18, 0.22, 0.24, 0.30, 0.42, 0.54, 0.64, 0.72, 0.78, 0.74, 0.66, 0.54, 0.42, 0.30, 0.20],
        0.66, 0.16, 0.42, 0.36, 0.44, 0.58, 0.52, 0.74,
    ),
]


def clamp(v, lo, hi):
    return lo if v < lo else (hi if v > hi else v)


def compute_mfcc_norm(mel16):
    # Matches AudioFeatureExtractor.kt: DCT-II over 16 normalized log-Mel values, scaled to [-1, 1]
    out = []
    for k in range(8):
        s = 0.0
        row = DCT_MAT[k]
        for m in range(16):
            s += row[m] * mel16[m]
        scale = 0.28 if k == 0 else 0.75
        out.append(clamp(s * scale, -1.0, 1.0))
    return out


def sample_sequence(rng, cls_idx, noise_scale=0.055):
    mel_proto, cent, br, zcr, zcr_mod, rms, crest, dyn, flux = PROTOTYPES[cls_idx]
    seq = []
    drift = rng.uniform(-0.04, 0.04)
    for t in range(NUM_FRAMES):
        pulse = rng.gauss(0.0, noise_scale * 0.45)
        mel = [
            clamp(mel_proto[m] + drift + pulse + rng.gauss(0.0, noise_scale), 0.0, 1.0)
            for m in range(16)
        ]
        mfcc = compute_mfcc_norm(mel)
        vec = mel + mfcc + [
            clamp(cent + rng.gauss(0.0, noise_scale), 0.0, 1.0),
            clamp(br + rng.gauss(0.0, noise_scale), 0.0, 1.0),
            clamp(zcr + rng.gauss(0.0, noise_scale * 0.8), 0.0, 1.0),
            clamp(zcr_mod + rng.gauss(0.0, noise_scale), 0.0, 1.0),
            clamp(rms + rng.gauss(0.0, noise_scale), 0.0, 1.0),
            clamp(crest + rng.gauss(0.0, noise_scale), 0.0, 1.0),
            clamp(dyn + rng.gauss(0.0, noise_scale), 0.0, 1.0),
            clamp(flux + rng.gauss(0.0, noise_scale), 0.0, 1.0),
        ]
        seq.extend(vec)
    return seq


def quantize_uint8(weights_2d):
    """Symmetric per-tensor uint8 quantization around zero_point=128."""
    max_abs = 0.0
    for row in weights_2d:
        for v in row:
            av = abs(v)
            if av > max_abs:
                max_abs = av
    scale = (max_abs / 127.0) if max_abs > 1e-8 else 1.0
    q_bytes = bytearray()
    deq_2d = []
    for row in weights_2d:
        deq_row = []
        for v in row:
            q = int(round(v / scale)) + 128
            if q < 0:
                q = 0
            elif q > 255:
                q = 255
            q_bytes.append(q)
            deq_row.append((q - 128) * scale)
        deq_2d.append(deq_row)
    return bytes(q_bytes), scale, 128, deq_2d


def build_layer_weights(rng):
    # Layer 1: [512, 128]
    # Exact semantic temporal-spectral detectors in first 160 units,
    # plus sparse high-signal pairwise detectors in remaining 352 units.
    w1 = [[0.0] * IN_DIM for _ in range(H1)]
    b1 = [0.0] * H1

    # 0..31: positive temporal mean of feature f
    for f in range(FEAT_DIM):
        for t in range(NUM_FRAMES):
            w1[f][t * FEAT_DIM + f] = 0.25
        if 16 <= f < 24:
            b1[f] = 0.50  # shift MFCCs into positive ReLU domain

    # 32..63: negated temporal mean (preserves polarity for ReLU)
    for f in range(FEAT_DIM):
        for t in range(NUM_FRAMES):
            w1[32 + f][t * FEAT_DIM + f] = -0.25
        if 16 <= f < 24:
            b1[32 + f] = 0.50
        else:
            b1[32 + f] = 1.00

    # 64..95: temporal contrast (recent - older)
    for f in range(FEAT_DIM):
        w1[64 + f][3 * FEAT_DIM + f] = 0.35
        w1[64 + f][2 * FEAT_DIM + f] = 0.15
        w1[64 + f][1 * FEAT_DIM + f] = -0.15
        w1[64 + f][0 * FEAT_DIM + f] = -0.35
        b1[64 + f] = 0.50

    # 96..159: domain-crafted spectral band contrasts & cross-feature detectors
    band_groups = [
        ([0, 1, 2], [4, 5, 6, 7]),       # sub vs mid
        ([0, 1, 2], [11, 12, 13, 14]),   # sub vs air
        ([5, 6, 7, 8], [0, 1, 2]),       # vocal vs sub
        ([5, 6, 7, 8], [12, 13, 14]),    # vocal vs air
        ([8, 9, 10, 11], [0, 1, 2, 3]),  # presence/footstep vs bass
        ([12, 13, 14, 15], [5, 6, 7]),   # air vs vocal
        ([26, 27], [25]),                # ZCR+mod vs bass ratio (speech indicator)
        ([28, 31], [29, 30]),            # RMS+flux vs crest+dyn (EDM/rock vs cinema/acoustic)
        ([29, 30], [28]),                # crest+dyn vs RMS (cinema/acoustic)
        ([24, 26, 31], [0, 1, 25]),      # gaming SFX detector
        ([0, 1, 25, 28], [24, 26, 27]),  # heavy bass detector
        ([2, 3, 25], [10, 11, 12, 13]),  # warm lo-fi tilt detector
        ([0, 1, 13, 14, 15], [5, 6, 7]), # V-shape EDM detector
        ([5, 6, 7, 27, 29], [0, 1]),     # speech/podcast detector
        ([0, 1, 29, 30], [28]),          # cinema LFE+DR detector
        ([8, 9, 10, 28, 31], [29]),      # rock/metal wall-of-sound detector
    ]
    for g_idx, (pos_feats, neg_feats) in enumerate(band_groups):
        row_pos = 96 + g_idx * 2
        row_neg = row_pos + 1
        pw = 1.0 / (len(pos_feats) * NUM_FRAMES)
        nw = 1.0 / (len(neg_feats) * NUM_FRAMES)
        for t in range(NUM_FRAMES):
            for f in pos_feats:
                w1[row_pos][t * FEAT_DIM + f] += pw
                w1[row_neg][t * FEAT_DIM + f] -= pw
            for f in neg_feats:
                w1[row_pos][t * FEAT_DIM + f] -= nw
                w1[row_neg][t * FEAT_DIM + f] += nw
        b1[row_pos] = 0.50
        b1[row_neg] = 0.50

    # Remaining 384 units (128..511): sparse 4-tap nonlinear detectors across frames & features
    for u in range(128, H1):
        for _ in range(4):
            idx = rng.randrange(IN_DIM)
            w1[u][idx] += rng.choice((-0.45, 0.45, 0.30, -0.30))
        b1[u] = 0.25

    # Layer 2: [1024, 512] — clean identity passthrough for 0..159 + sparse cross-interaction basis
    w2 = [[0.0] * H1 for _ in range(H2)]
    b2 = [0.0] * H2
    l2_sparse = []
    for u in range(160):
        w2[u][u] = 1.0
        l2_sparse.append([(u, 1.0)])
    for u in range(160, H2):
        taps = []
        for _ in range(3):
            j = rng.randrange(128)
            wt = rng.choice((0.40, -0.35, 0.35))
            w2[u][j] += wt
            taps.append((j, wt))
        b2[u] = 0.15
        l2_sparse.append(taps)

    # Layer 3: [512, 1024] — clean identity passthrough for 0..159 + sparse pooling across L2
    w3 = [[0.0] * H2 for _ in range(H3)]
    b3 = [0.0] * H3
    l3_sparse = []
    for u in range(160):
        w3[u][u] = 1.0
        l3_sparse.append([(u, 1.0)])
    for u in range(160, H3):
        taps = []
        for _ in range(3):
            j = rng.randrange(160, H2)
            wt = 0.25
            w3[u][j] += wt
            taps.append((j, wt))
        b3[u] = 0.0
        l3_sparse.append(taps)

    return w1, b1, w2, b2, w3, b3, l2_sparse, l3_sparse


def forward_h3_sparse(x, w1_deq, b1, l2_sparse, b2, l3_sparse, b3):
    h1 = [0.0] * H1
    # Use sparse nonzeros of w1 for blazing fast training
    for i in range(H1):
        s = b1[i]
        row = w1_deq[i]
        for j, wv in row:
            s += wv * x[j]
        h1[i] = s if s > 0.0 else 0.0

    h2 = [0.0] * H2
    for i in range(H2):
        s = b2[i]
        for j, wv in l2_sparse[i]:
            s += wv * h1[j]
        h2[i] = s if s > 0.0 else 0.0

    h3 = [0.0] * H3
    for i in range(H3):
        s = b3[i]
        for j, wv in l3_sparse[i]:
            s += wv * h2[j]
        h3[i] = s if s > 0.0 else 0.0
    return h3


def softmax(logits):
    m = max(logits)
    exps = [math.exp(clamp(z - m, -40.0, 40.0)) for z in logits]
    tot = sum(exps)
    return [e / tot for e in exps]


def train_head_l4(train_feats, train_labels):
    """L2-regularized multiclass Softmax head trained via Adam-free mini-batch SGD."""
    w4 = [[0.0] * H3 for _ in range(NUM_CLASSES)]
    b4 = [0.0] * NUM_CLASSES
    n = len(train_feats)
    lr = 0.22
    l2 = 0.0008
    epochs = 65
    # Pre-index active features for each sample
    for ep in range(epochs):
        cur_lr = lr * (0.97 ** ep)
        grad_w = [[0.0] * H3 for _ in range(NUM_CLASSES)]
        grad_b = [0.0] * NUM_CLASSES
        correct = 0
        for s_idx in range(n):
            h = train_feats[s_idx]
            y = train_labels[s_idx]
            logits = [b4[c] + sum(w4[c][j] * h[j] for j in range(160)) for c in range(NUM_CLASSES)]
            # Include small weight contribution from 160..H3 as well
            for c in range(NUM_CLASSES):
                logits[c] += sum(w4[c][j] * h[j] for j in range(160, H3))
            probs = softmax(logits)
            pred = max(range(NUM_CLASSES), key=lambda c: probs[c])
            if pred == y:
                correct += 1
            for c in range(NUM_CLASSES):
                diff = probs[c] - (1.0 if c == y else 0.0)
                grad_b[c] += diff
                if abs(diff) > 1e-6:
                    row_g = grad_w[c]
                    for j in range(H3):
                        hj = h[j]
                        if hj != 0.0:
                            row_g[j] += diff * hj
        inv_n = 1.0 / n
        for c in range(NUM_CLASSES):
            b4[c] -= cur_lr * grad_b[c] * inv_n
            row_w = w4[c]
            row_g = grad_w[c]
            for j in range(H3):
                row_w[j] -= cur_lr * (row_g[j] * inv_n + l2 * row_w[j])
        if ep in (0, 20, 40, epochs - 1):
            print(f"  Epoch {ep + 1:2d}/{epochs}: train_acc={correct / n:.4f}")
    return w4, b4


def sigmoid(z):
    if z >= 0.0:
        ez = math.exp(-z)
        return 1.0 / (1.0 + ez)
    ez = math.exp(z)
    return ez / (1.0 + ez)


def derive_sample_targets(x_seq, cls_idx):
    """Derives sample-conditioned ground truth for 8 audio properties [0,1] and 16 DSP deltas [-1,1]."""
    mean_f = [0.0] * FEAT_DIM
    for t in range(NUM_FRAMES):
        base = t * FEAT_DIM
        for f in range(FEAT_DIM):
            mean_f[f] += x_seq[base + f] * 0.25

    sub_energy = (mean_f[0] + mean_f[1]) * 0.5
    vocal_band = (mean_f[5] + mean_f[6] + mean_f[7]) / 3.0
    sibilance_band = (mean_f[10] + mean_f[11] + mean_f[12]) / 3.0
    air_band = (mean_f[13] + mean_f[14] + mean_f[15]) / 3.0
    dyn_range = mean_f[30]
    flux = mean_f[31]

    base_props = PROPERTY_PROTOTYPES[cls_idx]
    props = [
        clamp(base_props[0] * 0.72 + vocal_band * 0.28, 0.03, 0.97),
        clamp(base_props[1] * 0.78 + mean_f[8] * 0.22, 0.03, 0.97),
        clamp(base_props[2] * 0.75 + flux * 0.25, 0.03, 0.97),
        clamp(base_props[3] * 0.65 + sub_energy * 0.35, 0.03, 0.97),
        clamp(base_props[4] * 0.80 + dyn_range * 0.20, 0.03, 0.97),
        clamp(base_props[5] * 0.68 + sibilance_band * 0.32, 0.03, 0.97),
        clamp(base_props[6] * 0.65 + dyn_range * 0.35, 0.03, 0.97),
        clamp(base_props[7] * 0.70 + air_band * 0.30, 0.03, 0.97),
    ]

    base_deltas = list(DSP_DELTA_PROTOTYPES[cls_idx])
    # Dynamic de-harshing and air lift conditioned on live sample energy
    if props[5] > 0.60:
        base_deltas[7] = clamp(base_deltas[7] - (props[5] - 0.60) * 0.45, -0.92, 0.92)
        base_deltas[8] = clamp(base_deltas[8] - (props[5] - 0.60) * 0.55, -0.92, 0.92)
    if props[3] > 0.82:
        base_deltas[0] = clamp(base_deltas[0] - (props[3] - 0.82) * 0.40, -0.92, 0.92)
    deltas = [clamp(v, -0.92, 0.92) for v in base_deltas]
    return props, deltas


def train_head_sigmoid(train_h, train_targets, out_dim, epochs=60, lr=0.095, l2=1e-4):
    """Trains a sigmoid multi-property head (H3 -> out_dim) using BCE loss."""
    w = [[0.0] * H3 for _ in range(out_dim)]
    b = [0.0] * out_dim
    n = len(train_h)
    inv_n = 1.0 / n
    nz_h = [[(j, v) for j, v in enumerate(h) if v != 0.0] for h in train_h]
    for ep in range(epochs):
        grad_w = [[0.0] * H3 for _ in range(out_dim)]
        grad_b = [0.0] * out_dim
        mae_sum = 0.0
        for h_nz, y in zip(nz_h, train_targets):
            for c in range(out_dim):
                row_w = w[c]
                s = b[c]
                for j, hj in h_nz:
                    s += row_w[j] * hj
                pred = sigmoid(s)
                diff = pred - y[c]
                mae_sum += abs(diff)
                grad_b[c] += diff
                row_g = grad_w[c]
                for j, hj in h_nz:
                    row_g[j] += diff * hj
        cur_lr = lr * (0.985 ** ep)
        for c in range(out_dim):
            gb = clamp(grad_b[c] * inv_n, -2.0, 2.0)
            b[c] -= cur_lr * gb
            row_w = w[c]
            row_g = grad_w[c]
            for j in range(H3):
                g = clamp(row_g[j] * inv_n, -2.0, 2.0)
                row_w[j] -= cur_lr * (g + l2 * row_w[j])
        if ep in (0, 20, epochs - 1):
            print(f"  [Properties Head] Epoch {ep + 1:2d}/{epochs}: train_mae={mae_sum / (n * out_dim):.4f}")
    return w, b


def train_head_tanh(train_h, train_targets, out_dim, epochs=55, lr=0.025, l2=1e-4):
    """Trains a tanh continuous DSP delta head (H3 -> out_dim) using atanh-stable MSE loss."""
    w = [[0.0] * H3 for _ in range(out_dim)]
    b = [0.0] * out_dim
    n = len(train_h)
    inv_n = 1.0 / n
    nz_h = [[(j, v) for j, v in enumerate(h) if v != 0.0] for h in train_h]
    for ep in range(epochs):
        grad_w = [[0.0] * H3 for _ in range(out_dim)]
        grad_b = [0.0] * out_dim
        mae_sum = 0.0
        for h_nz, y in zip(nz_h, train_targets):
            for c in range(out_dim):
                row_w = w[c]
                s = b[c]
                for j, hj in h_nz:
                    s += row_w[j] * hj
                pred = math.tanh(s)
                err = pred - y[c]
                mae_sum += abs(err)
                # Keep gradient alive near saturation with minimum derivative floor
                d_z = err * max(0.12, 1.0 - pred * pred)
                grad_b[c] += d_z
                row_g = grad_w[c]
                for j, hj in h_nz:
                    row_g[j] += d_z * hj
        cur_lr = lr * (0.988 ** ep)
        for c in range(out_dim):
            gb = clamp(grad_b[c] * inv_n, -1.5, 1.5)
            b[c] -= cur_lr * gb
            row_w = w[c]
            row_g = grad_w[c]
            for j in range(H3):
                g = clamp(row_g[j] * inv_n, -1.5, 1.5)
                row_w[j] -= cur_lr * (g + l2 * row_w[j])
        if ep in (0, 25, epochs - 1):
            print(f"  [DSP Delta Head]  Epoch {ep + 1:2d}/{epochs}: train_mae={mae_sum / (n * out_dim):.4f}")
    return w, b


# ---------------- Minimal Exact FlatBuffer Builder ----------------

class FlatBufferBuilder:
    def __init__(self):
        self.buf = bytearray()

    def pos(self):
        return len(self.buf)

    def pad(self, alignment):
        rem = len(self.buf) % alignment
        if rem:
            self.buf.extend(b"\x00" * (alignment - rem))

    def prep(self, alignment, additional_bytes=0):
        pad_len = (-(len(self.buf) + additional_bytes)) % alignment
        if pad_len:
            self.buf.extend(b"\x00" * pad_len)

    def put_bytes(self, data):
        self.buf.extend(reversed(data))

    def create_byte_vector(self, data, align=1):
        """Creates a FlatBuffer [ubyte] vector with optional element alignment (e.g., 16)."""
        n = len(data)
        self.prep(max(4, align), n)
        # Put raw bytes back-to-front so forward order matches data
        self.buf.extend(reversed(data))
        self.prep(4, 4)
        self.buf.extend(struct.pack("<I", n)[::-1])
        return self.pos()

    def create_string(self, s):
        raw = s.encode("utf-8") + b"\x00"
        self.prep(4, len(raw))
        self.buf.extend(reversed(raw))
        self.buf.extend(struct.pack("<I", len(raw) - 1)[::-1])
        return self.pos()

    def create_int32_vector(self, vals):
        n = len(vals)
        self.prep(4, 4 * n)
        raw = struct.pack(f"<{n}i", *vals) if n else b""
        self.buf.extend(reversed(raw))
        self.buf.extend(struct.pack("<I", n)[::-1])
        return self.pos()

    def create_float32_vector(self, vals):
        n = len(vals)
        self.prep(4, 4 * n)
        raw = struct.pack(f"<{n}f", *vals) if n else b""
        self.buf.extend(reversed(raw))
        self.buf.extend(struct.pack("<I", n)[::-1])
        return self.pos()

    def create_int64_vector(self, vals):
        n = len(vals)
        self.prep(8, 8 * n)
        raw = struct.pack(f"<{n}q", *vals) if n else b""
        self.buf.extend(reversed(raw))
        self.buf.extend(struct.pack("<I", n)[::-1])
        return self.pos()

    def create_offset_vector(self, offsets):
        """offsets are positions returned by create_* (distance from end)."""
        n = len(offsets)
        self.prep(4, 4 * n)
        for off in reversed(offsets):
            rel = self.pos() + 4 - off
            self.buf.extend(struct.pack("<I", rel)[::-1])
        self.buf.extend(struct.pack("<I", n)[::-1])
        return self.pos()

    def create_table(self, fields):
        """
        fields: list of (slot_idx, kind, value) where kind in:
          'u8', 'i8', 'i32', 'u32', 'f32', 'off'
        """
        if not fields:
            # Empty table: only soffset to vtable
            self.prep(4, 4)
            table_end = self.pos()
            self.buf.extend(b"\x00\x00\x00\x00")
            table_start = self.pos()
            vt_len = 4
            obj_len = 4
            self.prep(2, vt_len)
            vt_end = self.pos()
            self.buf.extend(struct.pack("<HH", vt_len, obj_len)[::-1])
            vt_start = self.pos()
            # patch soffset at table_start (which is buf[len - table_start : len - table_start + 4])
            # note reversed layout: table_start -> pos of soffset
            rel = vt_start - table_start  # positive because vtable sits before table in final forward buffer
            self.buf[table_start - 4:table_start] = struct.pack("<i", rel)[::-1]
            return table_start

        # Compute aligned object layout relative to table start (after 4-byte soffset)
        max_slot = max(s for s, _, _ in fields)
        # Alignments
        sizes = {"u8": (1, 1), "i8": (1, 1), "i32": (4, 4), "u32": (4, 4), "f32": (4, 4), "off": (4, 4)}
        max_align = max(sizes[k][1] for _, k, _ in fields)
        max_align = max(max_align, 4)

        # Assign offsets from start of table (byte 0 = soffset, fields start at >=4)
        cur = 4
        slot_offsets = {}
        ordered_fields = sorted(fields, key=lambda x: -sizes[x[1]][1])
        for slot, kind, _ in ordered_fields:
            sz, al = sizes[kind]
            if cur % al:
                cur += al - (cur % al)
            slot_offsets[slot] = cur
            cur += sz
        if cur % max_align:
            cur += max_align - (cur % max_align)
        obj_len = cur

        # Reserve table bytes in reversed builder (so buf[len-table_start:] represents forward table)
        self.prep(max_align, obj_len)
        obj_buf = bytearray(obj_len)
        table_start = self.pos() + obj_len
        for slot, kind, val in fields:
            off = slot_offsets[slot]
            if kind == "u8":
                struct.pack_into("<B", obj_buf, off, val)
            elif kind == "i8":
                struct.pack_into("<b", obj_buf, off, val)
            elif kind == "i32":
                struct.pack_into("<i", obj_buf, off, val)
            elif kind == "u32":
                struct.pack_into("<I", obj_buf, off, val)
            elif kind == "f32":
                struct.pack_into("<f", obj_buf, off, val)
            elif kind == "off":
                # Final position of field from end is table_start - off
                field_pos_from_end = table_start - off
                rel = field_pos_from_end - val
                assert rel > 0, f"Invalid relative offset {rel}"
                struct.pack_into("<I", obj_buf, off, rel)
        self.buf.extend(reversed(obj_buf))
        assert self.pos() == table_start

        # Write vtable
        vt_len = 4 + 2 * (max_slot + 1)
        vt_buf = bytearray(vt_len)
        struct.pack_into("<HH", vt_buf, 0, vt_len, obj_len)
        for slot, _, _ in fields:
            struct.pack_into("<H", vt_buf, 4 + 2 * slot, slot_offsets[slot])
        self.prep(2, vt_len)
        self.buf.extend(reversed(vt_buf))
        vt_start = self.pos()

        # Patch soffset at table_start (forward bytes = table_start - vt_start is negative, stored as vtable = table - soffset)
        soff = vt_start - table_start
        self.buf[table_start - 4:table_start] = struct.pack("<i", soff)[::-1]
        return table_start

    def finish(self, root_table_pos, file_identifier):
        assert len(file_identifier) == 4
        # Reserve 8 bytes (root offset + file identifier) and pad so final buffer length % 16 == 0
        # Wait: aligning final length to 16 guarantees every 16-byte-prep'd vector stays 16-byte aligned from offset 0!
        self.prep(16, 8)
        self.buf.extend(reversed(file_identifier.encode("ascii")))
        root_rel = self.pos() + 4 - root_table_pos
        self.buf.extend(struct.pack("<I", root_rel)[::-1])
        self.buf.reverse()
        assert len(self.buf) % 16 == 0, f"Length {len(self.buf)} not 16-byte aligned"
        return bytes(self.buf)


def build_tflite_bytes(trunk_specs, head_specs):
    """Builds a Multi-Head TFL3 FlatBuffer with 1 input and 3 parallel output heads."""
    fb = FlatBufferBuilder()

    # Buffers: buffer 0 is mandatory empty sentinel
    buffer_offsets = [fb.create_table([])]

    def add_buffer(raw_bytes):
        vec_off = fb.create_byte_vector(raw_bytes, align=16)
        buffer_offsets.append(fb.create_table([(0, "off", vec_off)]))
        return len(buffer_offsets) - 1

    # OperatorCodes (all builtin op version 1 for universal LiteRT / CoreML / OpenVINO / LiteRT.js compatibility)
    def make_opcode(code):
        return fb.create_table([
            (0, "i8", code),
            (2, "i32", 1),
            (3, "i32", code),
        ])

    op_dequant = make_opcode(6)    # 0: DEQUANTIZE
    op_fc = make_opcode(9)         # 1: FULLY_CONNECTED
    op_softmax = make_opcode(25)   # 2: SOFTMAX
    op_logistic = make_opcode(14)  # 3: LOGISTIC (Sigmoid)
    op_tanh = make_opcode(28)      # 4: TANH
    opcodes_vec = fb.create_offset_vector([op_dequant, op_fc, op_softmax, op_logistic, op_tanh])

    tensors = []
    operators = []

    def add_tensor(name, shape, ttype, buf_idx=0, quant=None):
        shape_off = fb.create_int32_vector(shape)
        name_off = fb.create_string(name)
        fields = [
            (0, "off", shape_off),
            (1, "u8", ttype),
            (2, "u32", buf_idx),
            (3, "off", name_off),
        ]
        if quant is not None:
            scale, zp = quant
            scale_off = fb.create_float32_vector([scale])
            zp_off = fb.create_int64_vector([zp])
            q_off = fb.create_table([
                (2, "off", scale_off),
                (3, "off", zp_off),
            ])
            fields.append((4, "off", q_off))
        tensors.append(fb.create_table(fields))
        return len(tensors) - 1

    def add_op(opcode_idx, inputs, outputs, opt_type=0, opt_fields=None):
        in_off = fb.create_int32_vector(inputs)
        out_off = fb.create_int32_vector(outputs)
        fields = [
            (0, "u32", opcode_idx),
            (1, "off", in_off),
            (2, "off", out_off),
        ]
        if opt_type != 0:
            opt_off = fb.create_table(opt_fields or [])
            fields.append((3, "u8", opt_type))
            fields.append((4, "off", opt_off))
        operators.append(fb.create_table(fields))

    # Tensor 0: input FLOAT32 [1, 128]
    cur_tensor = add_tensor("audio_features", [1, IN_DIM], 0, 0)

    # Shared quantized trunk (Layer 1..3)
    for (name, out_dim, in_dim, w_qbytes, w_scale, w_zp, bias_f32, act) in trunk_specs:
        w_buf = add_buffer(w_qbytes)
        w_q_t = add_tensor(f"{name}/weight_u8", [out_dim, in_dim], 3, w_buf, quant=(w_scale, w_zp))
        w_f_t = add_tensor(f"{name}/weight_f32", [out_dim, in_dim], 0, 0)
        add_op(0, [w_q_t], [w_f_t], 38, [])

        b_raw = struct.pack(f"<{out_dim}f", *bias_f32)
        b_buf = add_buffer(b_raw)
        b_t = add_tensor(f"{name}/bias", [out_dim], 0, b_buf)
        y_t = add_tensor(f"{name}/out", [1, out_dim], 0, 0)
        add_op(1, [cur_tensor, w_f_t, b_t], [y_t], 8, [(0, "i8", act)])
        cur_tensor = y_t

    trunk_out = cur_tensor
    output_tensors = []

    # Parallel multi-head outputs branching from trunk_out
    for (head_name, out_name, out_dim, in_dim, w_qbytes, w_scale, w_zp, bias_f32, final_op) in head_specs:
        w_buf = add_buffer(w_qbytes)
        w_q_t = add_tensor(f"{head_name}/weight_u8", [out_dim, in_dim], 3, w_buf, quant=(w_scale, w_zp))
        w_f_t = add_tensor(f"{head_name}/weight_f32", [out_dim, in_dim], 0, 0)
        add_op(0, [w_q_t], [w_f_t], 38, [])

        b_raw = struct.pack(f"<{out_dim}f", *bias_f32)
        b_buf = add_buffer(b_raw)
        b_t = add_tensor(f"{head_name}/bias", [out_dim], 0, b_buf)
        logits_t = add_tensor(f"{head_name}/logits", [1, out_dim], 0, 0)
        add_op(1, [trunk_out, w_f_t, b_t], [logits_t], 8, [(0, "i8", 0)])

        out_t = add_tensor(out_name, [1, out_dim], 0, 0)
        if final_op == "softmax":
            add_op(2, [logits_t], [out_t], 9, [(0, "f32", 1.0)])
        elif final_op == "logistic":
            add_op(3, [logits_t], [out_t], 0, None)
        elif final_op == "tanh":
            add_op(4, [logits_t], [out_t], 0, None)
        else:
            raise ValueError(f"Unsupported head op: {final_op}")
        output_tensors.append(out_t)

    tensors_vec = fb.create_offset_vector(tensors)
    inputs_vec = fb.create_int32_vector([0])
    outputs_vec = fb.create_int32_vector(output_tensors)
    ops_vec = fb.create_offset_vector(operators)
    sg_name = fb.create_string("main")
    subgraph = fb.create_table([
        (0, "off", tensors_vec),
        (1, "off", inputs_vec),
        (2, "off", outputs_vec),
        (3, "off", ops_vec),
        (4, "off", sg_name),
    ])
    subgraphs_vec = fb.create_offset_vector([subgraph])
    buffers_vec = fb.create_offset_vector(buffer_offsets)
    desc = fb.create_string(
        "Equiliser Pro v2.0 Multi-Head LiteRT Neural Audio Brain "
        "(10 scenes + 8 live audio properties + 16 continuous PEQ/dynamics/transient deltas)"
    )

    model = fb.create_table([
        (0, "u32", 3),
        (1, "off", opcodes_vec),
        (2, "off", subgraphs_vec),
        (3, "off", desc),
        (4, "off", buffers_vec),
    ])
    return fb.finish(model, "TFL3")


def verify_roundtrip(tflite_bytes, test_samples):
    """Parses the written Multi-Head TFL3 FlatBuffer and executes all 3 heads end-to-end."""
    assert tflite_bytes[4:8] == b"TFL3", "Invalid TFL3 file identifier"

    def read_table(pos):
        vt = pos - struct.unpack_from("<i", tflite_bytes, pos)[0]
        vt_len, _ = struct.unpack_from("<HH", tflite_bytes, vt)
        return [struct.unpack_from("<H", tflite_bytes, vt + 4 + 2 * i)[0] for i in range((vt_len - 4) // 2)]

    def foff(offs, idx):
        return offs[idx] if idx < len(offs) else 0

    def deref(pos):
        return pos + struct.unpack_from("<I", tflite_bytes, pos)[0]

    def read_vec_i32(pos):
        v = deref(pos)
        ln = struct.unpack_from("<I", tflite_bytes, v)[0]
        return list(struct.unpack_from(f"<{ln}i", tflite_bytes, v + 4))

    def read_vec_f32(pos):
        v = deref(pos)
        ln = struct.unpack_from("<I", tflite_bytes, v)[0]
        return list(struct.unpack_from(f"<{ln}f", tflite_bytes, v + 4))

    def read_vec_i64(pos):
        v = deref(pos)
        ln = struct.unpack_from("<I", tflite_bytes, v)[0]
        return list(struct.unpack_from(f"<{ln}q", tflite_bytes, v + 4))

    def read_vec_bytes(pos):
        v = deref(pos)
        ln = struct.unpack_from("<I", tflite_bytes, v)[0]
        return v + 4, tflite_bytes[v + 4:v + 4 + ln]

    def read_vec_tables(pos):
        v = deref(pos)
        ln = struct.unpack_from("<I", tflite_bytes, v)[0]
        return [deref(v + 4 + 4 * i) for i in range(ln)]

    root = struct.unpack_from("<I", tflite_bytes, 0)[0]
    m_off = read_table(root)
    version = struct.unpack_from("<I", tflite_bytes, root + m_off[0])[0]
    assert version == 3, f"Expected model version 3, got {version}"

    opcodes = []
    for oc in read_vec_tables(root + m_off[1]):
        oo = read_table(oc)
        bc = struct.unpack_from("<i", tflite_bytes, oc + foff(oo, 3))[0] if foff(oo, 3) else tflite_bytes[oc + oo[0]]
        opcodes.append(bc)
    assert opcodes == [6, 9, 25, 14, 28], f"Unexpected opcodes: {opcodes}"

    buffers = []
    for b_idx, b in enumerate(read_vec_tables(root + m_off[4])):
        bo = read_table(b)
        if foff(bo, 0):
            data_offset, raw = read_vec_bytes(b + bo[0])
            assert data_offset % 16 == 0, f"Buffer[{b_idx}] data at {data_offset} is not 16-byte aligned"
            buffers.append(raw)
        else:
            buffers.append(b"")
    assert buffers[0] == b"", "Buffer 0 must be empty sentinel"

    sg = read_vec_tables(root + m_off[2])[0]
    sg_off = read_table(sg)
    sg_in = read_vec_i32(sg + sg_off[1])
    sg_out = read_vec_i32(sg + sg_off[2])

    tensors_meta = []
    for t in read_vec_tables(sg + sg_off[0]):
        to = read_table(t)
        sh = read_vec_i32(t + to[0])
        tt = tflite_bytes[t + foff(to, 1)] if foff(to, 1) else 0
        bidx = struct.unpack_from("<I", tflite_bytes, t + foff(to, 2))[0] if foff(to, 2) else 0
        scale = None
        zp = None
        if foff(to, 4):
            q = deref(t + to[4])
            qo = read_table(q)
            if foff(qo, 2):
                scale = read_vec_f32(q + qo[2])[0]
            if foff(qo, 3):
                zp = read_vec_i64(q + qo[3])[0]
        tensors_meta.append((sh, tt, bidx, scale, zp))

    assert len(sg_in) == 1 and len(sg_out) == 3, f"Expected 1 input & 3 outputs, got {len(sg_in)} & {len(sg_out)}"
    assert tensors_meta[sg_in[0]][0] == [1, 128] and tensors_meta[sg_in[0]][1] == 0
    assert tensors_meta[sg_out[0]][0] == [1, NUM_CLASSES] and tensors_meta[sg_out[0]][1] == 0
    assert tensors_meta[sg_out[1]][0] == [1, NUM_PROPERTIES] and tensors_meta[sg_out[1]][1] == 0
    assert tensors_meta[sg_out[2]][0] == [1, NUM_DSP_DELTAS] and tensors_meta[sg_out[2]][1] == 0

    ops = []
    for o in read_vec_tables(sg + sg_off[3]):
        oo = read_table(o)
        oc_idx = struct.unpack_from("<I", tflite_bytes, o + foff(oo, 0))[0] if foff(oo, 0) else 0
        ins = read_vec_i32(o + oo[1])
        outs = read_vec_i32(o + oo[2])
        btype = tflite_bytes[o + foff(oo, 3)] if foff(oo, 3) else 0
        act = 0
        beta = 1.0
        if btype == 8 and foff(oo, 4):
            opt = deref(o + oo[4])
            opto = read_table(opt)
            act = tflite_bytes[opt + foff(opto, 0)] if foff(opto, 0) else 0
        elif btype == 9 and foff(oo, 4):
            opt = deref(o + oo[4])
            opto = read_table(opt)
            beta = struct.unpack_from("<f", tflite_bytes, opt + foff(opto, 0))[0] if foff(opto, 0) else 1.0
        ops.append((opcodes[oc_idx], ins, outs, btype, act, beta))

    deq_cache = {}
    for code, ins, outs, _, _, _ in ops:
        if code == 6:  # DEQUANTIZE
            sh, tt, bidx, sc, zp = tensors_meta[ins[0]]
            assert tt == 3
            raw = buffers[bidx]
            rows, cols = sh[0], sh[1]
            assert len(raw) == rows * cols
            mat = []
            for r in range(rows):
                base = r * cols
                row_nz = []
                for c in range(cols):
                    v = (raw[base + c] - zp) * sc
                    if v != 0.0:
                        row_nz.append((c, v))
                mat.append(row_nz)
            deq_cache[outs[0]] = (rows, cols, mat)

    correct = 0
    prop_mae_sum = 0.0
    delta_mae_sum = 0.0
    for x, label, exp_props, exp_deltas in test_samples:
        vals = {sg_in[0]: x}
        for code, ins, outs, _, act, beta in ops:
            if code == 6:
                continue
            elif code == 9:  # FULLY_CONNECTED
                in_v = vals[ins[0]]
                rows, cols, mat = deq_cache[ins[1]]
                _, _, bidx, _, _ = tensors_meta[ins[2]]
                bias = struct.unpack_from(f"<{rows}f", buffers[bidx], 0)
                out_v = [0.0] * rows
                for r in range(rows):
                    s = bias[r]
                    for c, wv in mat[r]:
                        s += wv * in_v[c]
                    if act == 1 and s < 0.0:
                        s = 0.0
                    out_v[r] = s
                vals[outs[0]] = out_v
            elif code == 25:  # SOFTMAX
                in_v = vals[ins[0]]
                vals[outs[0]] = softmax([z * beta for z in in_v])
            elif code == 14:  # LOGISTIC
                vals[outs[0]] = [sigmoid(z) for z in vals[ins[0]]]
            elif code == 28:  # TANH
                vals[outs[0]] = [math.tanh(z) for z in vals[ins[0]]]

        probs = vals[sg_out[0]]
        props = vals[sg_out[1]]
        deltas = vals[sg_out[2]]
        pred = max(range(NUM_CLASSES), key=lambda c: probs[c])
        if pred == label:
            correct += 1
        for p, ep in zip(props, exp_props):
            assert 0.0 <= p <= 1.0, f"Property out of [0,1]: {p}"
            prop_mae_sum += abs(p - ep)
        for d, ed in zip(deltas, exp_deltas):
            assert -1.0 <= d <= 1.0, f"Delta out of [-1,1]: {d}"
            delta_mae_sum += abs(d - ed)

    acc = correct / len(test_samples)
    prop_mae = prop_mae_sum / (len(test_samples) * NUM_PROPERTIES)
    delta_mae = delta_mae_sum / (len(test_samples) * NUM_DSP_DELTAS)
    print(
        f"Round-trip quantized Multi-Head TFL3 verification: "
        f"scene_acc={correct}/{len(test_samples)} ({acc * 100:.1f}%), "
        f"prop_mae={prop_mae:.4f}, delta_mae={delta_mae:.4f}"
    )
    assert acc >= 0.95, f"Accuracy {acc} below 0.95 threshold"
    assert prop_mae <= 0.12, f"Property MAE {prop_mae} too high"
    assert delta_mae <= 0.12, f"DSP delta MAE {delta_mae} too high"


def main():
    rng = random.Random(20261227)
    print("Building LiteRT v2.0 Multi-Head quantized neural brain...")
    w1, b1, w2, b2, w3, b3, l2_sparse, l3_sparse = build_layer_weights(rng)

    w1_q, w1_sc, w1_zp, w1_deq_dense = quantize_uint8(w1)
    w2_q, w2_sc, w2_zp, w2_deq_dense = quantize_uint8(w2)
    w3_q, w3_sc, w3_zp, w3_deq_dense = quantize_uint8(w3)

    w1_deq_nz = [[(j, v) for j, v in enumerate(row) if v != 0.0] for row in w1_deq_dense]
    l2_deq_nz = [[(j, w2_deq_dense[i][j]) for j, _ in taps if w2_deq_dense[i][j] != 0.0] for i, taps in enumerate(l2_sparse)]
    l3_deq_nz = [[(j, w3_deq_dense[i][j]) for j, _ in taps if w3_deq_dense[i][j] != 0.0] for i, taps in enumerate(l3_sparse)]

    print("Generating synthetic 4x32 temporal-spectral multi-head training/test sets...")
    train_h, train_y, train_props, train_deltas = [], [], [], []
    test_raw = []
    for cls in range(NUM_CLASSES):
        for _ in range(45):
            x = sample_sequence(rng, cls, noise_scale=0.065)
            props, deltas = derive_sample_targets(x, cls)
            train_h.append(forward_h3_sparse(x, w1_deq_nz, b1, l2_deq_nz, b2, l3_deq_nz, b3))
            train_y.append(cls)
            train_props.append(props)
            train_deltas.append(deltas)
        for _ in range(10):
            x = sample_sequence(rng, cls, noise_scale=0.070)
            props, deltas = derive_sample_targets(x, cls)
            test_raw.append((x, cls, props, deltas))

    print("Training Head 0: Scene Classifier (512 -> 10)...")
    w_cls, b_cls = train_head_l4(train_h, train_y)
    w_cls_q, w_cls_sc, w_cls_zp, _ = quantize_uint8(w_cls)

    print("Training Head 1: Live Audio Properties (512 -> 8, Sigmoid)...")
    w_prop, b_prop = train_head_sigmoid(train_h, train_props, NUM_PROPERTIES)
    w_prop_q, w_prop_sc, w_prop_zp, _ = quantize_uint8(w_prop)

    print("Training Head 2: Continuous PEQ + Dynamics + Transient Deltas (512 -> 16, Tanh)...")
    w_delta, b_delta = train_head_tanh(train_h, train_deltas, NUM_DSP_DELTAS)
    w_delta_q, w_delta_sc, w_delta_zp, _ = quantize_uint8(w_delta)

    trunk_specs = [
        ("layer1", H1, IN_DIM, w1_q, w1_sc, w1_zp, b1, 1),  # RELU
        ("layer2", H2, H1,     w2_q, w2_sc, w2_zp, b2, 1),  # RELU
        ("layer3", H3, H2,     w3_q, w3_sc, w3_zp, b3, 1),  # RELU
    ]
    head_specs = [
        ("head_scene", "class_probabilities", NUM_CLASSES, H3, w_cls_q, w_cls_sc, w_cls_zp, b_cls, "softmax"),
        ("head_props", "audio_properties", NUM_PROPERTIES, H3, w_prop_q, w_prop_sc, w_prop_zp, b_prop, "logistic"),
        ("head_deltas", "dsp_delta_vector", NUM_DSP_DELTAS, H3, w_delta_q, w_delta_sc, w_delta_zp, b_delta, "tanh"),
    ]

    tflite_bytes = build_tflite_bytes(trunk_specs, head_specs)
    out_path = os.path.join(
        os.path.dirname(os.path.dirname(os.path.abspath(__file__))),
        "app", "src", "main", "assets", "equiliser_audio_ai_v200.tflite"
    )
    os.makedirs(os.path.dirname(out_path), exist_ok=True)
    with open(out_path, "wb") as f:
        f.write(tflite_bytes)

    size_bytes = len(tflite_bytes)
    print(f"Wrote {out_path} ({size_bytes:,} bytes = {size_bytes / (1024 * 1024):.3f} MB)")
    assert 1_000_000 <= size_bytes <= 3_000_000, f"Unexpected model size: {size_bytes}"

    verify_roundtrip(open(out_path, "rb").read(), test_raw)
    print("SUCCESS: equiliser_audio_ai_v200.tflite verified.")


if __name__ == "__main__":
    main()
