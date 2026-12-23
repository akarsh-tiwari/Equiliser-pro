#!/usr/bin/env python3
"""
Generates Equiliser Pro v1.0.3's compact (~1.14 MB) 8-bit quantized TFLite v3
audio scene classifier model: app/src/main/assets/equiliser_audio_ai_v103.tflite.

Model Graph (TFL3 FlatBuffer, universal builtin op version = 1):
  Input:  FLOAT32 [1, 128] (4 temporal windows x 32 normalized acoustic features)
  Layer1: UINT8 [512, 128]  -> DEQUANTIZE -> FULLY_CONNECTED (RELU) -> [1, 512]
  Layer2: UINT8 [1024, 512] -> DEQUANTIZE -> FULLY_CONNECTED (RELU) -> [1, 1024]
  Layer3: UINT8 [512, 1024] -> DEQUANTIZE -> FULLY_CONNECTED (RELU) -> [1, 512]
  Layer4: UINT8 [10, 512]   -> DEQUANTIZE -> FULLY_CONNECTED (NONE) -> [1, 10]
  Layer5: SOFTMAX (beta=1.0) -> Output FLOAT32 [1, 10]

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

Class indices (must match AudioContentCategory.kt):
  0: VOCALS_PODCAST     -> podcast_clear_speech
  1: HEAVY_BASS         -> sub_bass_cannon_808
  2: EDM_CLUB           -> punchy_club_edm
  3: HIP_HOP            -> hip_hop_808_boom
  4: BOLLYWOOD_POP      -> bollywood_hindi_vocals
  5: ROCK_METAL         -> rock_metal_clarity
  6: LOFI_CHILL         -> lofi_chill_fletcher
  7: ACOUSTIC_CLASSICAL -> acoustic_ghazal_unplugged
  8: CINEMA             -> dolby_cinema_pro
  9: GAMING             -> competitive_gaming_fps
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


def build_tflite_bytes(layers_spec):
    fb = FlatBufferBuilder()

    # Buffers: buffer 0 is mandatory empty sentinel
    buffer_offsets = [fb.create_table([])]

    def add_buffer(raw_bytes):
        vec_off = fb.create_byte_vector(raw_bytes, align=16)
        buffer_offsets.append(fb.create_table([(0, "off", vec_off)]))
        return len(buffer_offsets) - 1

    # OperatorCodes (all builtin op version 1 for universal LiteRT / TFLite compatibility)
    def make_opcode(code):
        return fb.create_table([
            (0, "i8", code),
            (2, "i32", 1),
            (3, "i32", code),
        ])

    op_dequant = make_opcode(6)   # DEQUANTIZE
    op_fc = make_opcode(9)        # FULLY_CONNECTED
    op_softmax = make_opcode(25)  # SOFTMAX
    opcodes_vec = fb.create_offset_vector([op_dequant, op_fc, op_softmax])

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

    def add_op(opcode_idx, inputs, outputs, opt_type, opt_fields):
        in_off = fb.create_int32_vector(inputs)
        out_off = fb.create_int32_vector(outputs)
        opt_off = fb.create_table(opt_fields)
        operators.append(fb.create_table([
            (0, "u32", opcode_idx),
            (1, "off", in_off),
            (2, "off", out_off),
            (3, "u8", opt_type),
            (4, "off", opt_off),
        ]))

    # Tensor 0: input FLOAT32 [1, 128]
    cur_tensor = add_tensor("audio_features", [1, IN_DIM], 0, 0)

    for idx, (name, out_dim, in_dim, w_qbytes, w_scale, w_zp, bias_f32, act) in enumerate(layers_spec):
        w_buf = add_buffer(w_qbytes)
        w_q_t = add_tensor(f"{name}/weight_u8", [out_dim, in_dim], 3, w_buf, quant=(w_scale, w_zp))
        w_f_t = add_tensor(f"{name}/weight_f32", [out_dim, in_dim], 0, 0)
        # DEQUANTIZE (opcode 0, DequantizeOptions = 38)
        add_op(0, [w_q_t], [w_f_t], 38, [])

        b_raw = struct.pack(f"<{out_dim}f", *bias_f32)
        b_buf = add_buffer(b_raw)
        b_t = add_tensor(f"{name}/bias", [out_dim], 0, b_buf)
        y_t = add_tensor(f"{name}/out", [1, out_dim], 0, 0)
        # FULLY_CONNECTED (opcode 1, FullyConnectedOptions = 8; slot 0 = fused_activation_function)
        fc_opts = [(0, "i8", act)]
        add_op(1, [cur_tensor, w_f_t, b_t], [y_t], 8, fc_opts)
        cur_tensor = y_t

    # Final SOFTMAX (opcode 2, SoftmaxOptions = 9; slot 0 = beta)
    out_tensor = add_tensor("class_probabilities", [1, NUM_CLASSES], 0, 0)
    add_op(2, [cur_tensor], [out_tensor], 9, [(0, "f32", 1.0)])

    tensors_vec = fb.create_offset_vector(tensors)
    inputs_vec = fb.create_int32_vector([0])
    outputs_vec = fb.create_int32_vector([out_tensor])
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
    desc = fb.create_string("Equiliser Pro v1.0.3 Quantized On-Device Audio Scene Classifier (10 classes)")

    model = fb.create_table([
        (0, "u32", 3),
        (1, "off", opcodes_vec),
        (2, "off", subgraphs_vec),
        (3, "off", desc),
        (4, "off", buffers_vec),
    ])
    return fb.finish(model, "TFL3")


def verify_roundtrip(tflite_bytes, test_samples):
    """Parses the written TFL3 FlatBuffer binary and executes the quantized graph end-to-end."""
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
    assert opcodes == [6, 9, 25], f"Unexpected opcodes: {opcodes}"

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

    assert tensors_meta[sg_in[0]][0] == [1, 128] and tensors_meta[sg_in[0]][1] == 0
    assert tensors_meta[sg_out[0]][0] == [1, 10] and tensors_meta[sg_out[0]][1] == 0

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

    # Execute full quantized graph on held-out samples (dequantize constant matrices once)
    deq_cache = {}
    for code, ins, outs, _, _, _ in ops:
        if code == 6:  # DEQUANTIZE
            sh, tt, bidx, sc, zp = tensors_meta[ins[0]]
            assert tt == 3
            raw = buffers[bidx]
            rows, cols = sh[0], sh[1]
            assert len(raw) == rows * cols
            # Keep only nonzero entries for speed while verifying exact decoded matrix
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
    for x, label in test_samples:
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
        probs = vals[sg_out[0]]
        pred = max(range(NUM_CLASSES), key=lambda c: probs[c])
        if pred == label:
            correct += 1
    acc = correct / len(test_samples)
    print(f"Round-trip quantized TFL3 verification: {correct}/{len(test_samples)} ({acc * 100:.1f}%)")
    assert acc >= 0.95, f"Accuracy {acc} below 0.95 threshold"


def main():
    rng = random.Random(20261223)
    print("Building 4-layer quantized audio classifier weights...")
    w1, b1, w2, b2, w3, b3, l2_sparse, l3_sparse = build_layer_weights(rng)

    w1_q, w1_sc, w1_zp, w1_deq_dense = quantize_uint8(w1)
    w2_q, w2_sc, w2_zp, w2_deq_dense = quantize_uint8(w2)
    w3_q, w3_sc, w3_zp, w3_deq_dense = quantize_uint8(w3)

    # Prepare sparse representations of dequantized L1..L3 for fast training
    w1_deq_nz = [[(j, v) for j, v in enumerate(row) if v != 0.0] for row in w1_deq_dense]
    l2_deq_nz = [[(j, w2_deq_dense[i][j]) for j, _ in taps if w2_deq_dense[i][j] != 0.0] for i, taps in enumerate(l2_sparse)]
    l3_deq_nz = [[(j, w3_deq_dense[i][j]) for j, _ in taps if w3_deq_dense[i][j] != 0.0] for i, taps in enumerate(l3_sparse)]

    print("Generating synthetic 4x32 temporal-spectral training/test sets...")
    train_h, train_y = [], []
    test_raw = []
    for cls in range(NUM_CLASSES):
        for _ in range(45):
            x = sample_sequence(rng, cls, noise_scale=0.065)
            train_h.append(forward_h3_sparse(x, w1_deq_nz, b1, l2_deq_nz, b2, l3_deq_nz, b3))
            train_y.append(cls)
        for _ in range(10):
            x = sample_sequence(rng, cls, noise_scale=0.070)
            test_raw.append((x, cls))

    print("Training Layer 4 classifier head (512 -> 10)...")
    w4, b4 = train_head_l4(train_h, train_y)
    w4_q, w4_sc, w4_zp, _ = quantize_uint8(w4)

    layers_spec = [
        ("layer1", H1, IN_DIM, w1_q, w1_sc, w1_zp, b1, 1),  # RELU
        ("layer2", H2, H1,     w2_q, w2_sc, w2_zp, b2, 1),  # RELU
        ("layer3", H3, H2,     w3_q, w3_sc, w3_zp, b3, 1),  # RELU
        ("layer4", NUM_CLASSES, H3, w4_q, w4_sc, w4_zp, b4, 0),  # NONE
    ]

    tflite_bytes = build_tflite_bytes(layers_spec)
    out_path = os.path.join(
        os.path.dirname(os.path.dirname(os.path.abspath(__file__))),
        "app", "src", "main", "assets", "equiliser_audio_ai_v103.tflite"
    )
    os.makedirs(os.path.dirname(out_path), exist_ok=True)
    with open(out_path, "wb") as f:
        f.write(tflite_bytes)

    size_bytes = len(tflite_bytes)
    print(f"Wrote {out_path} ({size_bytes:,} bytes = {size_bytes / (1024 * 1024):.3f} MB)")
    assert 1_000_000 <= size_bytes <= 3_000_000, f"Unexpected model size: {size_bytes}"

    verify_roundtrip(open(out_path, "rb").read(), test_raw)
    print("SUCCESS: equiliser_audio_ai_v103.tflite verified.")


if __name__ == "__main__":
    main()
