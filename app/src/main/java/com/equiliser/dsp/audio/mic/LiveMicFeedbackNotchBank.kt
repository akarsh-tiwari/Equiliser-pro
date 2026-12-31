package com.equiliser.dsp.audio.mic

import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.ln
import kotlin.math.log10
import kotlin.math.max
import kotlin.math.min
import kotlin.math.pow
import kotlin.math.sin
import kotlin.math.sqrt

/**
 * Layer B + Layer D of the Live Mic Zero-Howl Anti-Feedback Architecture.
 *
 * Layer B — Fast 8-Slot Cascading Dynamic Feedback Notch Bank:
 *   - Slots 0..3: Sticky Room Slots (lock onto room/speaker resonant modes and decay slowly).
 *   - Slots 4..7: Dynamic Roaming Slots (lock in < 40 ms onto emerging narrowband ringing).
 *   - High-Q peaking cut filters (Q = 14..24, depth -12 dB to -24 dB) with smooth coefficient
 *     ramping so engagement is click-free.
 *   - Narrowband ringing discrimination: requires spectral prominence > 10..12 dB above local
 *     median, low harmonic spread (distinguishing feedback howl from harmonic human voice), and
 *     persistence across >= 2..3 consecutive hops (< 20..35 ms).
 *
 * Layer D — Runaway Oscillation Safety Guard:
 *   - Monitors rapid monotonic RMS climb combined with a narrowband spectral crest-factor spike.
 *   - Applies smooth -6 dB to -12 dB transient attenuation while notch slots lock, then gently
 *     releases once narrowband energy subsides.
 *
 * Real-time audio-thread safe: zero heap allocations, zero locks, zero I/O in hot path.
 */
internal class LiveMicFeedbackNotchBank(
    private val sampleRate: Int = 48_000
) {
    companion object {
        const val STICKY_SLOTS = 4
        const val ROAMING_SLOTS = 4
        const val TOTAL_SLOTS = STICKY_SLOTS + ROAMING_SLOTS // 8 slots

        private const val FFT_SIZE = 512
        private const val HALF_FFT = FFT_SIZE / 2
        private const val MIN_HOWL_HZ = 260f
        private const val MAX_HOWL_HZ = 9_600f
        private const val FREQ_MERGE_RATIO = 0.045f // +/- 4.5% considered same mode

        private const val STANDBY_DEPTH_DB = -6.0f
        private const val INITIAL_LOCK_DEPTH_DB = -12.0f
        private const val MAX_NOTCH_DEPTH_DB = -24.0f
        private const val MIN_Q = 14.0f
        private const val MAX_Q = 24.0f
    }

    private val srD = sampleRate.toDouble().coerceAtLeast(16_000.0)
    private val binHz = (srD / FFT_SIZE.toDouble()).toFloat()
    private val minBin = (MIN_HOWL_HZ / binHz).toInt().coerceIn(3, HALF_FFT - 4)
    private val maxBin = (MAX_HOWL_HZ / binHz).toInt().coerceIn(minBin + 2, HALF_FFT - 3)

    // Pre-allocated FFT ring & workspace
    private val analysisRing = FloatArray(FFT_SIZE)
    private var ringWritePos = 0
    private var samplesSinceHop = 0
    private val hopSize = 256 // 5.33 ms @ 48 kHz

    private val hannWindow = FloatArray(FFT_SIZE) { i ->
        (0.5 - 0.5 * cos(2.0 * PI * i / (FFT_SIZE - 1))).toFloat()
    }
    private val fftRe = FloatArray(FFT_SIZE)
    private val fftIm = FloatArray(FFT_SIZE)
    private val bitRev = IntArray(FFT_SIZE)
    private val cosTable = FloatArray(HALF_FFT)
    private val sinTable = FloatArray(HALF_FFT)
    private val magDb = FloatArray(HALF_FFT)
    private val neighborScratch = FloatArray(12)

    // Candidate ring persistence tracker (4 simultaneous candidates, zero-alloc)
    private val candFreq = FloatArray(4)
    private val candCount = IntArray(4)
    private val candLastHop = IntArray(4)
    private var hopCounter = 0

    // 8 biquad notch states (Direct Form II Transposed)
    private val slotActive = BooleanArray(TOTAL_SLOTS)
    private val slotSticky = BooleanArray(TOTAL_SLOTS) { it < STICKY_SLOTS }
    private val slotFreqHz = FloatArray(TOTAL_SLOTS)
    private val slotTargetDepthDb = FloatArray(TOTAL_SLOTS)
    private val slotCurrentDepthDb = FloatArray(TOTAL_SLOTS)
    private val slotQ = FloatArray(TOTAL_SLOTS) { 18.0f }
    private val slotHoldHops = IntArray(TOTAL_SLOTS)
    private val slotLastHitHop = IntArray(TOTAL_SLOTS)
    private val slotStandby = BooleanArray(TOTAL_SLOTS)

    private val b0 = DoubleArray(TOTAL_SLOTS) { 1.0 }
    private val b1 = DoubleArray(TOTAL_SLOTS)
    private val b2 = DoubleArray(TOTAL_SLOTS)
    private val a1 = DoubleArray(TOTAL_SLOTS)
    private val a2 = DoubleArray(TOTAL_SLOTS)
    private val z1 = DoubleArray(TOTAL_SLOTS)
    private val z2 = DoubleArray(TOTAL_SLOTS)

    // Layer D: Runaway Oscillation Safety Guard state
    private var prevHopRms = 0f
    private var monotonicClimbHops = 0
    private var runawayHoldHops = 0
    private var runawayTargetGain = 1.0f
    private var runawayCurrentGain = 1.0f

    // Read-only telemetry (volatile / primitive reads)
    @Volatile
    var activeNotchCount: Int = 0
        private set

    @Volatile
    var lastDetectedHowlHz: Float = 0f
        private set

    @Volatile
    var isHowlingDetected: Boolean = false
        private set

    @Volatile
    var runawayGuardActive: Boolean = false
        private set

    @Volatile
    var runawayGuardAttenuationDb: Float = 0f
        private set

    @Volatile
    var latestSpectralCrestDb: Float = 0f
        private set

    @Volatile
    var isHighLoopGainRisk: Boolean = false
        private set

    init {
        val bits = Integer.numberOfTrailingZeros(FFT_SIZE)
        for (i in 0 until FFT_SIZE) {
            var rev = 0
            var x = i
            for (b in 0 until bits) {
                rev = (rev shl 1) or (x and 1)
                x = x ushr 1
            }
            bitRev[i] = rev
        }
        for (i in 0 until HALF_FFT) {
            val angle = -2.0 * PI * i / FFT_SIZE
            cosTable[i] = cos(angle).toFloat()
            sinTable[i] = sin(angle).toFloat()
        }
    }

    fun reset() {
        analysisRing.fill(0f)
        ringWritePos = 0
        samplesSinceHop = 0
        hopCounter = 0
        candFreq.fill(0f)
        candCount.fill(0)
        candLastHop.fill(0)
        for (s in 0 until TOTAL_SLOTS) {
            clearSlot(s)
        }
        prevHopRms = 0f
        monotonicClimbHops = 0
        runawayHoldHops = 0
        runawayTargetGain = 1.0f
        runawayCurrentGain = 1.0f
        activeNotchCount = 0
        lastDetectedHowlHz = 0f
        isHowlingDetected = false
        runawayGuardActive = false
        runawayGuardAttenuationDb = 0f
        latestSpectralCrestDb = 0f
        isHighLoopGainRisk = false
    }

    /**
     * Pre-arms up to [STICKY_SLOTS] light standby notches for known room/speaker feedback
     * frequencies learned for the current output device.
     */
    fun preArmStandbyNotches(freqsHz: FloatArray, count: Int = freqsHz.size) {
        val limit = min(count, STICKY_SLOTS)
        for (i in 0 until limit) {
            val f = freqsHz[i]
            if (f.isFinite() && f in MIN_HOWL_HZ..MAX_HOWL_HZ) {
                slotActive[i] = true
                slotSticky[i] = true
                slotStandby[i] = true
                slotFreqHz[i] = f
                slotTargetDepthDb[i] = STANDBY_DEPTH_DB
                slotCurrentDepthDb[i] = STANDBY_DEPTH_DB
                slotQ[i] = 16.0f
                slotHoldHops[i] = 3_600 // ~19 seconds standby hold
                slotLastHitHop[i] = hopCounter
                updateBiquadCoeffs(i, f.toDouble(), STANDBY_DEPTH_DB.toDouble(), 16.0)
            }
        }
        recountActiveSlots()
    }

    /**
     * Copies active notch frequencies into [outFreqs] and depths (negative dB) into [outDepths].
     * Returns number of active notches copied. Zero allocations.
     */
    fun copyActiveNotches(outFreqs: FloatArray, outDepths: FloatArray? = null): Int {
        var idx = 0
        val cap = min(outFreqs.size, outDepths?.size ?: outFreqs.size)
        for (s in 0 until TOTAL_SLOTS) {
            if (slotActive[s] && slotCurrentDepthDb[s] < -0.5f && idx < cap) {
                outFreqs[idx] = slotFreqHz[s]
                if (outDepths != null) {
                    outDepths[idx] = slotCurrentDepthDb[s]
                }
                idx++
            }
        }
        return idx
    }

    /**
     * Feeds one sample into the analysis ring, runs FFT/ringing analysis every 256 samples
     * (5.33 ms @ 48 kHz), applies the 8 cascading high-Q notches, and applies Layer D
     * runaway oscillation safety attenuation.
     */
    fun processSample(
        input: Float,
        enabled: Boolean,
        aggressiveness: Float = 0.7f,
        inFrontOfSpeakerMode: Boolean = false
    ): Float {
        if (!enabled) {
            isHowlingDetected = false
            runawayGuardActive = false
            runawayGuardAttenuationDb = 0f
            return input
        }

        // Feed raw pre-notch sample into FFT analysis ring
        analysisRing[ringWritePos] = input
        ringWritePos = (ringWritePos + 1) and (FFT_SIZE - 1)
        samplesSinceHop++
        if (samplesSinceHop >= hopSize) {
            samplesSinceHop = 0
            analyzeHop(
                aggressiveness = aggressiveness.coerceIn(0f, 1f),
                inFrontOfSpeakerMode = inFrontOfSpeakerMode
            )
        }

        // Cascade active notches (Direct Form II Transposed)
        var x = input.toDouble()
        for (s in 0 until TOTAL_SLOTS) {
            if (!slotActive[s]) continue
            val y = b0[s] * x + z1[s]
            z1[s] = b1[s] * x - a1[s] * y + z2[s]
            z2[s] = b2[s] * x - a2[s] * y
            x = y
        }

        // Smooth Layer D runaway guard gain per sample
        val coeff = if (runawayTargetGain < runawayCurrentGain) 0.008f else 0.00035f
        runawayCurrentGain += (runawayTargetGain - runawayCurrentGain) * coeff
        val out = (x * runawayCurrentGain.toDouble()).toFloat()
        return if (out.isFinite()) out else 0f
    }

    private fun analyzeHop(aggressiveness: Float, inFrontOfSpeakerMode: Boolean) {
        hopCounter++

        // 1. Copy windowed ring buffer & compute hop RMS
        var sumSq = 0.0
        var idx = ringWritePos
        for (i in 0 until FFT_SIZE) {
            val s = analysisRing[idx]
            idx = (idx + 1) and (FFT_SIZE - 1)
            val w = s * hannWindow[i]
            fftRe[bitRev[i]] = w
            fftIm[bitRev[i]] = 0f
            sumSq += (s * s).toDouble()
        }
        val hopRms = sqrt((sumSq / FFT_SIZE.toDouble()).coerceAtLeast(1e-12)).toFloat()
        val hopRmsDb = (20.0 * log10(hopRms.toDouble().coerceAtLeast(1e-6))).toFloat()

        // 2. Iterative Radix-2 Cooley-Tukey FFT (in-place, zero allocations)
        var len = 2
        while (len <= FFT_SIZE) {
            val half = len ushr 1
            val step = FFT_SIZE / len
            var i = 0
            while (i < FFT_SIZE) {
                var k = 0
                for (j in 0 until half) {
                    val wr = cosTable[k]
                    val wi = sinTable[k]
                    val uIdx = i + j
                    val vIdx = uIdx + half
                    val vr = fftRe[vIdx] * wr - fftIm[vIdx] * wi
                    val vi = fftRe[vIdx] * wi + fftIm[vIdx] * wr
                    fftRe[vIdx] = fftRe[uIdx] - vr
                    fftIm[vIdx] = fftIm[uIdx] - vi
                    fftRe[uIdx] += vr
                    fftIm[uIdx] += vi
                    k += step
                }
                i += len
            }
            len = len shl 1
        }

        // 3. Magnitude spectrum in dB & find strongest narrowband peak
        var peakBin = minBin
        var peakDb = -140f
        var sumMagDb = 0f
        var binCount = 0
        for (b in 0 until HALF_FFT) {
            val pwr = fftRe[b] * fftRe[b] + fftIm[b] * fftIm[b]
            val db = (10.0 * log10(pwr.toDouble().coerceAtLeast(1e-12))).toFloat()
            magDb[b] = db
            if (b in minBin..maxBin) {
                sumMagDb += db
                binCount++
                if (db > peakDb) {
                    peakDb = db
                    peakBin = b
                }
            }
        }
        val avgSpecDb = if (binCount > 0) sumMagDb / binCount else -120f
        val spectralCrestDb = (peakDb - avgSpecDb).coerceAtLeast(0f)
        latestSpectralCrestDb = spectralCrestDb

        // 4. Local prominence above neighborhood median (excludes immediate +/-1 skirt)
        val localMedianDb = computeLocalNeighborMedianDb(peakBin)
        val prominenceDb = peakDb - localMedianDb

        // 5. Harmonic spread check: speech vowels have rich 2x/3x/0.5x harmonics; pure acoustic
        // feedback howling is overwhelmingly narrowband at the loop phase resonance.
        val isHarmonicVoiceLike = checkHarmonicSpread(peakBin, peakDb, localMedianDb)

        // Prominence threshold: 10..12 dB depending on mode & aggressiveness
        val prominenceThresholdDb = when {
            inFrontOfSpeakerMode -> 10.0f - aggressiveness * 1.0f
            else -> 12.0f - aggressiveness * 2.0f
        }.coerceIn(9.0f, 12.5f)

        val persistRequired = if (inFrontOfSpeakerMode) 2 else 3
        var detectedHowlThisHop = false
        var detectedFreqHz = 0f

        if (hopRmsDb > -52f && prominenceDb >= prominenceThresholdDb && !isHarmonicVoiceLike) {
            // Parabolic peak interpolation for sub-bin frequency accuracy
            val yL = magDb[(peakBin - 1).coerceAtLeast(0)]
            val yC = magDb[peakBin]
            val yR = magDb[(peakBin + 1).coerceAtMost(HALF_FFT - 1)]
            val denom = (yL - 2f * yC + yR)
            val delta = if (abs(denom) > 1e-4f) (0.5f * (yL - yR) / denom).coerceIn(-0.5f, 0.5f) else 0f
            val refinedFreq = ((peakBin + delta) * binHz).coerceIn(MIN_HOWL_HZ, MAX_HOWL_HZ)

            val hits = registerCandidate(refinedFreq)
            if (hits >= persistRequired) {
                detectedHowlThisHop = true
                detectedFreqHz = refinedFreq
                lastDetectedHowlHz = refinedFreq
                engageOrDeepenNotch(
                    freqHz = refinedFreq,
                    prominenceDb = prominenceDb,
                    aggressiveness = aggressiveness,
                    inFrontOfSpeakerMode = inFrontOfSpeakerMode
                )
            }
        }

        // 6. Layer D: Runaway Oscillation Safety Guard
        // Rapid monotonic RMS climb (>= 3 hops) + narrowband crest spike (> 16 dB) -> -6..-12 dB guard
        val rmsClimbRatio = if (prevHopRms > 1e-5f) hopRms / prevHopRms else 1.0f
        if (hopRmsDb > -36f && rmsClimbRatio > 1.08f && spectralCrestDb > 15.5f && !isHarmonicVoiceLike) {
            monotonicClimbHops++
        } else if (rmsClimbRatio < 1.01f || spectralCrestDb < 12.0f) {
            monotonicClimbHops = max(0, monotonicClimbHops - 1)
        }
        prevHopRms = hopRms

        val runawayTriggered = monotonicClimbHops >= 3 ||
            (detectedHowlThisHop && hopRmsDb > -14f && prominenceDb > 16f)
        if (runawayTriggered) {
            val severity = ((prominenceDb - 12f) / 14f).coerceIn(0f, 1f)
            val cutDb = -(6.0f + severity * 6.0f) // -6 dB to -12 dB
            runawayTargetGain = 10.0.pow(cutDb / 20.0).toFloat().coerceIn(0.25f, 0.5f)
            runawayHoldHops = if (inFrontOfSpeakerMode) 48 else 32 // ~170..256 ms while notches lock
            runawayGuardActive = true
        } else if (runawayHoldHops > 0) {
            runawayHoldHops--
            if (runawayHoldHops == 0) {
                runawayTargetGain = 1.0f
            }
        } else {
            runawayTargetGain = 1.0f
            if (runawayCurrentGain > 0.96f) {
                runawayGuardActive = false
            }
        }
        runawayGuardAttenuationDb = (20.0 * log10(runawayCurrentGain.toDouble().coerceAtLeast(1e-4))).toFloat()
            .coerceAtMost(0f)

        isHowlingDetected = detectedHowlThisHop || runawayGuardActive
        isHighLoopGainRisk = isHowlingDetected || activeNotchCount >= 2 || spectralCrestDb > 16.5f

        // 7. Smooth coefficient ramping & smart decay when loop gain drops
        decayAndRampSlots(detectedFreqHz)
        recountActiveSlots()
    }

    private fun computeLocalNeighborMedianDb(peakBin: Int): Float {
        var count = 0
        for (offset in -6..-2) {
            val b = peakBin + offset
            if (b in 1 until HALF_FFT) {
                neighborScratch[count++] = magDb[b]
            }
        }
        for (offset in 2..6) {
            val b = peakBin + offset
            if (b in 1 until HALF_FFT) {
                neighborScratch[count++] = magDb[b]
            }
        }
        if (count == 0) return -90f
        // Insertion sort small fixed scratch (<= 10 items, zero allocations)
        for (i in 1 until count) {
            val key = neighborScratch[i]
            var j = i - 1
            while (j >= 0 && neighborScratch[j] > key) {
                neighborScratch[j + 1] = neighborScratch[j]
                j--
            }
            neighborScratch[j + 1] = key
        }
        return neighborScratch[count ushr 1]
    }

    private fun checkHarmonicSpread(peakBin: Int, peakDb: Float, localMedianDb: Float): Boolean {
        // Pure sine/howl has negligible harmonic companions around the single loop-phase resonance.
        // Voiced speech has rich harmonic comb structure across 2x, 3x, 4x, 1.5x, 0.67x, and 0.5x.
        var harmonicHits = 0
        val bin2x = peakBin * 2
        if (bin2x in minBin until (HALF_FFT - 2)) {
            val h2 = max(magDb[bin2x], max(magDb[bin2x - 1], magDb[bin2x + 1]))
            if (h2 > peakDb - 18f && h2 > localMedianDb + 5f) harmonicHits++
        }
        val bin3x = peakBin * 3
        if (bin3x in minBin until (HALF_FFT - 2)) {
            val h3 = max(magDb[bin3x], max(magDb[bin3x - 1], magDb[bin3x + 1]))
            if (h3 > peakDb - 21f && h3 > localMedianDb + 4f) harmonicHits++
        }
        val bin4x = peakBin * 4
        if (bin4x in minBin until (HALF_FFT - 2)) {
            val h4 = max(magDb[bin4x], max(magDb[bin4x - 1], magDb[bin4x + 1]))
            if (h4 > peakDb - 22f && h4 > localMedianDb + 4f) harmonicHits++
        }
        val bin15x = (peakBin * 3 + 1) / 2
        if (peakBin >= 3 && bin15x in minBin until (HALF_FFT - 2)) {
            val h15 = max(magDb[bin15x], max(magDb[bin15x - 1], magDb[bin15x + 1]))
            if (h15 > peakDb - 18f && h15 > localMedianDb + 5f) harmonicHits++
        }
        val binTwoThirds = (peakBin * 2) / 3
        if (peakBin >= 4 && binTwoThirds >= 2) {
            val h23 = max(magDb[binTwoThirds], max(magDb[binTwoThirds - 1], magDb[binTwoThirds + 1]))
            if (h23 > peakDb - 18f && h23 > localMedianDb + 5f) harmonicHits++
        }
        val binHalf = peakBin / 2
        if (binHalf >= 1) {
            val hSub = max(
                magDb[binHalf],
                max(magDb[(binHalf - 1).coerceAtLeast(1)], magDb[(binHalf + 1).coerceAtMost(HALF_FFT - 1)])
            )
            if (hSub > peakDb - 14f && hSub > localMedianDb + 5f) harmonicHits++
        }
        val binThird = peakBin / 3
        if (peakBin in 5..14 && binThird >= 1) {
            val hThird = max(
                magDb[binThird],
                max(magDb[(binThird - 1).coerceAtLeast(1)], magDb[(binThird + 1).coerceAtMost(HALF_FFT - 1)])
            )
            if (hThird > peakDb - 10f && hThird > localMedianDb + 6f) harmonicHits += 2
        }
        val binQuarter = peakBin / 4
        if (peakBin in 6..16 && binQuarter >= 1) {
            val hQuarter = max(
                magDb[binQuarter],
                max(magDb[(binQuarter - 1).coerceAtLeast(1)], magDb[(binQuarter + 1).coerceAtMost(HALF_FFT - 1)])
            )
            if (hQuarter > peakDb - 10f && hQuarter > localMedianDb + 6f) harmonicHits += 2
        }
        // Check skirt width: voice formants are wider than 1-bin pure sinusoids
        val skirtAvg = 0.5f * (magDb[(peakBin - 2).coerceAtLeast(1)] + magDb[(peakBin + 2).coerceAtMost(HALF_FFT - 1)])
        val isWideFormant = (peakDb - skirtAvg) < 7.5f
        return harmonicHits >= 2 || (harmonicHits >= 1 && isWideFormant)
    }

    private fun registerCandidate(freqHz: Float): Int {
        // Match existing candidate within +/- 4.5%
        for (i in candFreq.indices) {
            if (candCount[i] > 0 && (hopCounter - candLastHop[i]) <= 3) {
                val relDiff = abs(candFreq[i] - freqHz) / max(candFreq[i], 100f)
                if (relDiff <= FREQ_MERGE_RATIO) {
                    candFreq[i] = candFreq[i] * 0.65f + freqHz * 0.35f
                    candCount[i]++
                    candLastHop[i] = hopCounter
                    return candCount[i]
                }
            }
        }
        // Allocate oldest/unused candidate slot
        var replaceIdx = 0
        var oldestHop = Int.MAX_VALUE
        for (i in candFreq.indices) {
            if (candCount[i] == 0 || (hopCounter - candLastHop[i]) > 3) {
                replaceIdx = i
                break
            }
            if (candLastHop[i] < oldestHop) {
                oldestHop = candLastHop[i]
                replaceIdx = i
            }
        }
        candFreq[replaceIdx] = freqHz
        candCount[replaceIdx] = 1
        candLastHop[replaceIdx] = hopCounter
        return 1
    }

    private fun engageOrDeepenNotch(
        freqHz: Float,
        prominenceDb: Float,
        aggressiveness: Float,
        inFrontOfSpeakerMode: Boolean
    ) {
        // 1. Check if an existing active slot already covers this frequency
        for (s in 0 until TOTAL_SLOTS) {
            if (!slotActive[s]) continue
            val relDiff = abs(slotFreqHz[s] - freqHz) / max(slotFreqHz[s], 100f)
            if (relDiff <= FREQ_MERGE_RATIO) {
                slotFreqHz[s] = slotFreqHz[s] * 0.8f + freqHz * 0.2f
                slotStandby[s] = false
                val deepenStep = if (inFrontOfSpeakerMode) 3.0f else 2.2f
                slotTargetDepthDb[s] = (slotTargetDepthDb[s] - deepenStep).coerceIn(MAX_NOTCH_DEPTH_DB, INITIAL_LOCK_DEPTH_DB)
                slotQ[s] = (slotQ[s] + 0.4f).coerceIn(MIN_Q, MAX_Q)
                slotLastHitHop[s] = hopCounter
                slotHoldHops[s] = if (slotSticky[s]) 4_500 else 1_100
                return
            }
        }

        // 2. Find an empty roaming slot first (fast capture), or promote to sticky room slot
        var targetSlot = -1
        for (s in STICKY_SLOTS until TOTAL_SLOTS) {
            if (!slotActive[s]) {
                targetSlot = s
                break
            }
        }
        if (targetSlot < 0) {
            for (s in 0 until STICKY_SLOTS) {
                if (!slotActive[s]) {
                    targetSlot = s
                    break
                }
            }
        }
        // 3. If all 8 slots are occupied, recycle the stalest roaming slot
        if (targetSlot < 0) {
            var oldestHop = Int.MAX_VALUE
            targetSlot = STICKY_SLOTS
            for (s in STICKY_SLOTS until TOTAL_SLOTS) {
                if (slotLastHitHop[s] < oldestHop) {
                    oldestHop = slotLastHitHop[s]
                    targetSlot = s
                }
            }
        }

        val initialDepth = -(12.0f + ((prominenceDb - 10f) * 0.55f).coerceIn(0f, 6.0f) + aggressiveness * 2.0f)
            .coerceIn(12.0f, 20.0f)
        val initialQ = (16.0f + aggressiveness * 4.0f).coerceIn(MIN_Q, MAX_Q)
        slotActive[targetSlot] = true
        slotStandby[targetSlot] = false
        slotFreqHz[targetSlot] = freqHz
        slotTargetDepthDb[targetSlot] = initialDepth
        // Engage immediately (< 40 ms lock) at -3 dB and ramp smoothly to full depth without zipper clicks
        slotCurrentDepthDb[targetSlot] = min(slotCurrentDepthDb[targetSlot], -3.0f)
        slotQ[targetSlot] = initialQ
        slotLastHitHop[targetSlot] = hopCounter
        slotHoldHops[targetSlot] = if (slotSticky[targetSlot]) 4_500 else 1_100
        z1[targetSlot] = 0.0
        z2[targetSlot] = 0.0
        updateBiquadCoeffs(targetSlot, freqHz.toDouble(), slotCurrentDepthDb[targetSlot].toDouble(), initialQ.toDouble())
    }

    private fun decayAndRampSlots(activeDetectedFreqHz: Float) {
        for (s in 0 until TOTAL_SLOTS) {
            if (!slotActive[s]) continue

            val hopsSinceHit = hopCounter - slotLastHitHop[s]
            // Promote frequently re-triggered roaming slot into an empty sticky room slot
            if (!slotSticky[s] && hopsSinceHit == 0 && slotTargetDepthDb[s] <= -18.0f) {
                for (st in 0 until STICKY_SLOTS) {
                    if (!slotActive[st]) {
                        slotActive[st] = true
                        slotStandby[st] = false
                        slotFreqHz[st] = slotFreqHz[s]
                        slotTargetDepthDb[st] = slotTargetDepthDb[s]
                        slotCurrentDepthDb[st] = slotCurrentDepthDb[s]
                        slotQ[st] = slotQ[s]
                        slotLastHitHop[st] = hopCounter
                        slotHoldHops[st] = 4_500
                        updateBiquadCoeffs(st, slotFreqHz[st].toDouble(), slotCurrentDepthDb[st].toDouble(), slotQ[st].toDouble())
                        clearSlot(s)
                        break
                    }
                }
                if (!slotActive[s]) continue
            }

            // Smart decay when acoustic loop gain drops (after hold expires)
            val holdLimit = slotHoldHops[s].coerceAtLeast(300)
            if (hopsSinceHit > holdLimit && abs(slotFreqHz[s] - activeDetectedFreqHz) > 40f) {
                val decayDbPerHop = if (slotSticky[s]) 0.015f else 0.055f
                slotTargetDepthDb[s] = min(0f, slotTargetDepthDb[s] + decayDbPerHop)
                if (slotTargetDepthDb[s] >= -0.35f && slotCurrentDepthDb[s] >= -0.5f) {
                    clearSlot(s)
                    continue
                }
            }

            // Smooth click-free ramp toward target depth (~35-55 ms attack, slow smart release)
            val target = slotTargetDepthDb[s]
            val current = slotCurrentDepthDb[s]
            val diff = target - current
            if (abs(diff) > 0.05f) {
                val rampAlpha = if (diff < 0f) 0.14f else 0.10f
                slotCurrentDepthDb[s] = current + diff * rampAlpha
                updateBiquadCoeffs(
                    slot = s,
                    freqHz = slotFreqHz[s].toDouble(),
                    gainDb = slotCurrentDepthDb[s].toDouble(),
                    q = slotQ[s].toDouble()
                )
            }
        }
    }

    private fun clearSlot(s: Int) {
        slotActive[s] = false
        slotStandby[s] = false
        slotFreqHz[s] = 0f
        slotTargetDepthDb[s] = 0f
        slotCurrentDepthDb[s] = 0f
        slotQ[s] = 18.0f
        slotHoldHops[s] = 0
        slotLastHitHop[s] = 0
        b0[s] = 1.0
        b1[s] = 0.0
        b2[s] = 0.0
        a1[s] = 0.0
        a2[s] = 0.0
        z1[s] = 0.0
        z2[s] = 0.0
    }

    private fun recountActiveSlots() {
        var count = 0
        for (s in 0 until TOTAL_SLOTS) {
            if (slotActive[s] && slotCurrentDepthDb[s] < -0.5f) count++
        }
        activeNotchCount = count
    }

    private fun updateBiquadCoeffs(slot: Int, freqHz: Double, gainDb: Double, q: Double) {
        val clampedFreq = freqHz.coerceIn(MIN_HOWL_HZ.toDouble(), min(MAX_HOWL_HZ.toDouble(), srD * 0.45))
        val clampedQ = q.coerceIn(MIN_Q.toDouble(), MAX_Q.toDouble())
        val clampedGain = gainDb.coerceIn(MAX_NOTCH_DEPTH_DB.toDouble(), 0.0)
        val a = 10.0.pow(clampedGain / 40.0)
        val w0 = 2.0 * PI * clampedFreq / srD
        val cosW0 = cos(w0)
        val alpha = sin(w0) / (2.0 * clampedQ)

        val nb0 = 1.0 + alpha * a
        val nb1 = -2.0 * cosW0
        val nb2 = 1.0 - alpha * a
        val na0 = 1.0 + alpha / a
        val na1 = -2.0 * cosW0
        val na2 = 1.0 - alpha / a

        val invA0 = 1.0 / na0.coerceAtLeast(1e-9)
        b0[slot] = nb0 * invA0
        b1[slot] = nb1 * invA0
        b2[slot] = nb2 * invA0
        a1[slot] = na1 * invA0
        a2[slot] = na2 * invA0
    }
}
