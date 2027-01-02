package com.equiliser.dsp.audio.mic

import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.exp
import kotlin.math.ln
import kotlin.math.log10
import kotlin.math.max
import kotlin.math.min
import kotlin.math.pow
import kotlin.math.sin
import kotlin.math.sqrt
import kotlin.math.tanh

/**
 * Pure-Kotlin mirror of the C++20 `LiveMicDspPipeline` with:
 * - Formant-Based Human Voice Activity Detection (85Hz–3.4kHz vocal ratio, spectral flatness,
 *   zero-crossing rate, crest-factor impulse rejection, and multi-hop onset confirmation)
 * - Anti-scratch & anti-tap rejection (kills finger scratches, table bumps, white noise, static)
 * - Click-free hard zero-floor gate forcing output & spectrum bins to EXACT `0.0f` during silence
 */
class LiveMicDspProcessor(
    private val onSpeakingStateChanged: ((Boolean) -> Unit)? = null
) {

    private var sampleRate = 48000.0
    private var binHz = 187.5f
    private val rumbleHpf = Biquad()
    private val deMudPeak = Biquad()
    private val dePlosiveLow = Biquad()
    private val bassShelf = Biquad()
    private val vocalPeak = Biquad()
    private val notchFilters = Array(4) { NotchSlot() }
    private val apI = Array(6) { FirstOrderAp() }
    private val apQ = Array(6) { FirstOrderAp() }

    private var hilbertDelay = 0f
    private var shiftPhase = 0.0
    private var dePlosiveLowEnv = 0f
    private var dePlosiveHighEnv = 0f
    private var dePlosiveDuck = 1f
    private var dePlosiveAtk = 0.99f
    private var dePlosiveRel = 0.999f
    private var dePlosiveHighCoeff = 0.998f

    // Fast broadband transient / cable-rub / handling-noise spike tamer
    private var spikePrev = 0f
    private var spikeFastEnv = 0f
    private var spikeSlowEnv = 0.002f
    private var spikeDuck = 1f
    private var spikeAtk = 0.85f
    private var spikeRel = 0.998f
    private var spikeSlowCoeff = 0.999f

    // Formant Human VAD state
    private var vadNoiseFloorRms = 0.0035f
    private var vadPrevSample = 0f
    private var vadHopSqSum = 0.0
    private var vadHopPeak = 0f
    private var vadHopZeroCrossings = 0
    private var vadHopCount = 0
    private var vadConsecutiveVoiceHops = 0
    private var vadHoldHopsRemaining = 0
    private var vadHoldHopsMax = 112
    private var vadSpeaking = false
    private var vadLastPublishedSpeaking = false
    private var vadGateGain = 0f
    private var vadAtk = 0.99f
    private var vadRel = 0.999f

    private var compEnvDb = -60f
    private var compAtk = 0.99f
    private var compRel = 0.999f
    private var agcGainDb = 0f
    private var agcAtk = 0.999f
    private var agcRel = 0.9999f
    private var limGain = 1f
    private var limAtk = 0.95f
    private var limRel = 0.999f
    private var lastGrDb = 0f

    // Click-free 18-20ms smooth gain ramps (mute, safety attenuation, hardware volume)
    private var muteSmooth = 0f
    private var safetySmooth = 1f
    private var volumeSmooth = 1f
    private var muteRampStep = 0.0012f
    private var safetyRampCoeff = 0.999f
    private var volumeRampCoeff = 0.999f
    @Volatile
    var targetOutputVolumeGain: Float = 1.0f

    private var ringAccum = 0
    private var panicHold = 0
    private var autoDuck = 1f
    private var lastFeedbackHz = 0f
    private var howlingDetected = false

    // Shared 256-point Radix-2 FFT helper for BOTH input VAD and gated output spectrum
    private val fftSize = 256
    private val hopSize = fftSize / 2
    private val fftWindow = FloatArray(fftSize) { i ->
        (0.5 * (1.0 - cos(2.0 * PI * i / (fftSize - 1)))).toFloat()
    }
    private val bitRev = IntArray(fftSize) { i ->
        var r = 0
        var x = i
        repeat(8) {
            r = (r shl 1) or (x and 1)
            x = x ushr 1
        }
        r
    }
    private val fftRe = FloatArray(fftSize)
    private val fftIm = FloatArray(fftSize)
    private val bandEdges = intArrayOf(1, 2, 3, 4, 6, 8, 11, 14, 19, 25, 33, 43, 56, 73, 94, 111, 127)

    // Input VAD FFT ring
    private val vadRing = FloatArray(fftSize)
    private val vadMag = FloatArray(fftSize / 2)
    private var vadWritePos = 0
    private var vadHopCounter = 0

    // Output spectrum FFT ring
    private val outRing = FloatArray(fftSize)
    private val outMag = FloatArray(fftSize / 2)
    val spectrum16 = FloatArray(16)
    private var outWritePos = 0
    private var outHopCounter = 0

    @Volatile
    private var activeParams = LiveMicParams()
    @Volatile
    private var filtersDirty = true

    @Volatile
    var lastInputRms = 0f
        private set
    @Volatile
    var lastOutputRms = 0f
        private set
    @Volatile
    var lastOutputPeak = 0f
        private set
    @Volatile
    var lastGainReductionDb = 0f
        private set
    @Volatile
    var lastAgcBoostDb = 0f
        private set
    @Volatile
    var lastDetectedFeedbackHz = 0f
        private set
    @Volatile
    var lastActiveNotches = 0
        private set
    @Volatile
    var isHowling = false
        private set
    @Volatile
    var isGateOpen = false
        private set
    @Volatile
    var isHumanSpeaking = false
        private set

    fun prepare(sampleRateHz: Int) {
        sampleRate = sampleRateHz.coerceAtLeast(8000).toDouble()
        binHz = (sampleRate / fftSize).toFloat()
        dePlosiveLow.setLowPass(sampleRate, 145.0, 0.707)
        deMudPeak.setPeaking(sampleRate, 260.0, -2.2, 1.3)
        dePlosiveAtk = exp(-1.0 / (sampleRate * 0.0015)).toFloat()
        dePlosiveRel = exp(-1.0 / (sampleRate * 0.045)).toFloat()
        dePlosiveHighCoeff = exp(-1.0 / (sampleRate * 0.012)).toFloat()

        spikeAtk = exp(-1.0 / (sampleRate * 0.0004)).toFloat()
        spikeRel = exp(-1.0 / (sampleRate * 0.022)).toFloat()
        spikeSlowCoeff = exp(-1.0 / (sampleRate * 0.060)).toFloat()

        muteRampStep = (1.0 / (sampleRate * 0.020)).toFloat().coerceIn(0.0002f, 0.02f)
        safetyRampCoeff = exp(-1.0 / (sampleRate * 0.020)).toFloat()
        volumeRampCoeff = exp(-1.0 / (sampleRate * 0.020)).toFloat()

        vadAtk = exp(-1.0 / (sampleRate * 0.0025)).toFloat()
        vadRel = exp(-1.0 / (sampleRate * 0.028)).toFloat()
        vadHoldHopsMax = max(1, ((0.300 * sampleRate) / hopSize).toInt())

        compAtk = exp(-1.0 / (sampleRate * 0.004)).toFloat()
        compRel = exp(-1.0 / (sampleRate * 0.110)).toFloat()
        agcAtk = exp(-1.0 / (sampleRate * 0.025)).toFloat()
        agcRel = exp(-1.0 / (sampleRate * 0.320)).toFloat()
        limAtk = exp(-1.0 / (sampleRate * 0.0005)).toFloat()
        limRel = exp(-1.0 / (sampleRate * 0.055)).toFloat()

        val coeffsI = floatArrayOf(
            0.47940086f, 0.8762185f, 0.9765976f,
            0.9974992f, 0.9995023f, 0.9999375f
        )
        val coeffsQ = floatArrayOf(
            0.1617585f, 0.7330289f, 0.9453497f,
            0.9905992f, 0.9985978f, 0.9997435f
        )
        for (i in 0 until 6) {
            apI[i].coeff = coeffsI[i]
            apQ[i].coeff = coeffsQ[i]
        }
        filtersDirty = true
        reset()
    }

    fun updateParams(params: LiveMicParams) {
        activeParams = params
        filtersDirty = true
    }

    fun setOutputVolumeGain(gain01: Float) {
        targetOutputVolumeGain = gain01.coerceIn(0f, 1f)
    }

    fun reset() {
        rumbleHpf.reset()
        deMudPeak.reset()
        dePlosiveLow.reset()
        bassShelf.reset()
        vocalPeak.reset()
        notchFilters.forEach { it.reset() }
        apI.forEach { it.reset() }
        apQ.forEach { it.reset() }
        hilbertDelay = 0f
        shiftPhase = 0.0
        dePlosiveLowEnv = 0f
        dePlosiveHighEnv = 0f
        dePlosiveDuck = 1f
        spikePrev = 0f
        spikeFastEnv = 0f
        spikeSlowEnv = 0.002f
        spikeDuck = 1f
        vadNoiseFloorRms = 0.0035f
        vadPrevSample = 0f
        vadHopSqSum = 0.0
        vadHopPeak = 0f
        vadHopZeroCrossings = 0
        vadHopCount = 0
        vadConsecutiveVoiceHops = 0
        vadHoldHopsRemaining = 0
        vadSpeaking = false
        vadGateGain = 0f
        publishSpeaking(false)
        compEnvDb = -60f
        agcGainDb = 0f
        limGain = 1f
        muteSmooth = 0f
        safetySmooth = 1f
        volumeSmooth = targetOutputVolumeGain.coerceIn(0f, 1f)
        ringAccum = 0
        panicHold = 0
        autoDuck = 1f
        howlingDetected = false
        vadRing.fill(0f)
        outRing.fill(0f)
        spectrum16.fill(0f)
        vadWritePos = 0
        vadHopCounter = 0
        outWritePos = 0
        outHopCounter = 0
        lastInputRms = 0f
        lastOutputRms = 0f
        lastOutputPeak = 0f
        lastGainReductionDb = 0f
        lastAgcBoostDb = 0f
        isGateOpen = false
    }

    fun processBlock(
        input: FloatArray,
        output: FloatArray,
        numFrames: Int,
        muted: Boolean,
        safetyAttenuation: Boolean
    ) {
        val p = activeParams
        if (filtersDirty) {
            filtersDirty = false
            rumbleHpf.setHighPass(sampleRate, p.rumbleHpfHz.toDouble(), 0.707)
            bassShelf.setLowShelf(sampleRate, p.bassFreqHz.toDouble(), p.bassBoostDb.toDouble(), 0.85)
            vocalPeak.setPeaking(sampleRate, p.vocalPresenceFreqHz.toDouble(), p.vocalPresenceDb.toDouble(), 1.35)
        }

        // Fast exact-zero exit when already fully ramped down while muted or volume=0
        val targetVolGain = targetOutputVolumeGain.coerceIn(0f, 1f)
        if ((muted && muteSmooth <= 0.0005f) || (targetVolGain <= 0f && volumeSmooth <= 0.0005f)) {
            for (i in 0 until numFrames) output[i] = 0f
            if (muted) muteSmooth = 0f
            if (targetVolGain <= 0f) volumeSmooth = 0f
            publishSpeaking(false)
            isGateOpen = false
            lastInputRms = 0f
            lastOutputRms = 0f
            lastOutputPeak = 0f
            spectrum16.fill(0f)
            return
        }

        val targetSafetyGain = if (safetyAttenuation) 0.06f else 1.0f
        val preampLin = dbToLin(p.preampGainDb.coerceIn(-12f, 30f))
        val ceilLin = dbToLin(p.limiterCeilingDb.coerceIn(-12f, -0.1f))
        val twoPiOverSr = (2.0 * PI) / sampleRate
        val targetMute = if (muted) 0f else 1f
        val rampStep = muteRampStep
        val safetyCoeff = safetyRampCoeff

        var inSq = 0.0
        var outSq = 0.0
        var peak = 0f
        var anyGateOpen = false

        for (i in 0 until numFrames) {
            // Smooth 18ms per-sample linear mute/unmute & volume ramps (zero click/pop, exact 0.0f floor)
            muteSmooth = when {
                muteSmooth < targetMute -> min(targetMute, muteSmooth + rampStep)
                muteSmooth > targetMute -> max(targetMute, muteSmooth - rampStep)
                else -> muteSmooth
            }
            safetySmooth = safetyCoeff * safetySmooth + (1f - safetyCoeff) * targetSafetyGain
            volumeSmooth = when {
                volumeSmooth < targetVolGain -> min(targetVolGain, volumeSmooth + rampStep)
                volumeSmooth > targetVolGain -> max(targetVolGain, volumeSmooth - rampStep)
                else -> volumeSmooth
            }

            val raw = sanitize(input[i])
            inSq += raw * raw

            // 1. Sub-80Hz high-pass rumble cut (kills table bumps & wind thumps before VAD)
            val hpfSig = rumbleHpf.process(raw)

            // 2. Transient / scratch / cable-rub spike limiter (high-frequency slew detector)
            val slew = abs(hpfSig - spikePrev)
            spikePrev = hpfSig
            spikeFastEnv = if (slew > spikeFastEnv) {
                spikeAtk * spikeFastEnv + (1f - spikeAtk) * slew
            } else {
                spikeRel * spikeFastEnv + (1f - spikeRel) * slew
            }
            spikeSlowEnv = spikeSlowCoeff * spikeSlowEnv + (1f - spikeSlowCoeff) * min(slew, 0.25f)
            val targetSpikeDuck = if (spikeFastEnv > 0.28f && spikeFastEnv > spikeSlowEnv * 4.5f) {
                (0.28f / spikeFastEnv).coerceIn(0.18f, 1.0f)
            } else 1.0f
            val sc = if (targetSpikeDuck < spikeDuck) spikeAtk else spikeRel
            spikeDuck = sc * spikeDuck + (1f - sc) * targetSpikeDuck
            val spikeClean = hpfSig * spikeDuck

            // 3. De-Plosive & Wind Pop Filter
            var cleanSig = spikeClean
            if (p.dePlosiveEnabled && p.dePlosiveStrength > 0.01f) {
                val low = dePlosiveLow.process(spikeClean)
                val high = spikeClean - low
                val absL = abs(low)
                val absH = abs(high)
                dePlosiveLowEnv = if (absL > dePlosiveLowEnv) {
                    dePlosiveAtk * dePlosiveLowEnv + (1f - dePlosiveAtk) * absL
                } else {
                    dePlosiveRel * dePlosiveLowEnv + (1f - dePlosiveRel) * absL
                }
                dePlosiveHighEnv = dePlosiveHighCoeff * dePlosiveHighEnv + (1f - dePlosiveHighCoeff) * absH
                val ratio = dePlosiveLowEnv / (dePlosiveHighEnv + 0.015f)
                val targetDuck = if (dePlosiveLowEnv > 0.08f && ratio > 2.4f) {
                    val excess = ((ratio - 2.4f) / 4.5f).coerceIn(0f, 1f)
                    1f - excess * (0.88f * p.dePlosiveStrength)
                } else 1f
                val dc = if (targetDuck < dePlosiveDuck) dePlosiveAtk else dePlosiveRel
                dePlosiveDuck = dc * dePlosiveDuck + (1f - dc) * targetDuck
                cleanSig = low * dePlosiveDuck + high
            }

            // 4. Strict Formant Human Voice Activity Detector (VAD)
            pushVadSample(cleanSig, p.noiseGateEnabled, p.noiseGateThresholdDb, p.strictVoiceVadEnabled)
            val gateGain = nextVadGateGain(p.noiseGateEnabled)
            if (gateGain <= 0f || muteSmooth <= 0.0005f || volumeSmooth <= 0.0005f) {
                // Dead-silent zero floor: EXACT 0.0f output, zero AGC pumping, zero visualizer spikes.
                output[i] = 0f
                continue
            }
            anyGateOpen = true

            // 5. Pre-Amp + Whisper-Boost AGC + Soft-Knee Compressor + Limiter
            var s = cleanSig * gateGain * preampLin
            val sigDb = linToDb(abs(s))
            if (p.agcEnabled) {
                val desiredBoost = if (sigDb > -52f) {
                    (p.agcTargetDb - sigDb).coerceIn(-6f, p.agcMaxBoostDb.coerceIn(0f, 24f))
                } else 0f
                val c = if (desiredBoost < agcGainDb) agcAtk else agcRel
                agcGainDb = c * agcGainDb + (1f - c) * desiredBoost
                s *= dbToLin(agcGainDb)
            } else {
                agcGainDb = 0f
            }

            val postAgcDb = linToDb(abs(s))
            val envC = if (postAgcDb > compEnvDb) compAtk else compRel
            compEnvDb = envC * compEnvDb + (1f - envC) * postAgcDb
            val knee = 6f
            val halfK = knee * 0.5f
            val ratio = max(1f, p.compRatio)
            val over = compEnvDb - p.compThresholdDb
            val grDb = when {
                over > -halfK && over < halfK -> {
                    val t = over + halfK
                    ((1f / ratio) - 1f) * (t * t) / (2f * knee)
                }
                over >= halfK -> over * ((1f / ratio) - 1f)
                else -> 0f
            }
            s *= dbToLin(grDb)
            lastGrDb = -grDb

            val absPost = abs(s)
            val neededLim = if (absPost > ceilLin) ceilLin / absPost else 1f
            val lc = if (neededLim < limGain) limAtk else limRel
            limGain = lc * limGain + (1f - lc) * neededLim
            s *= limGain

            // 6. Voice-band De-Mud + Bass Boost Low Shelf + Vocal Presence Peak
            s = deMudPeak.process(s)
            s = bassShelf.process(s)
            s = vocalPeak.process(s)

            // 7. Feedback Suppressor
            if (p.phaseInvertEnabled) s = -s
            if (p.freqShiftEnabled && abs(p.freqShiftHz) > 0.25f) {
                var iSig = hilbertDelay
                hilbertDelay = s
                var qSig = s
                for (k in 0 until 6) {
                    iSig = apI[k].process(iSig)
                    qSig = apQ[k].process(qSig)
                }
                shiftPhase += twoPiOverSr * p.freqShiftHz.coerceIn(-15f, 15f)
                if (shiftPhase >= 2.0 * PI) shiftPhase -= 2.0 * PI
                if (shiftPhase < 0.0) shiftPhase += 2.0 * PI
                s = iSig * cos(shiftPhase).toFloat() - qSig * sin(shiftPhase).toFloat()
            }
            if (p.autoNotchEnabled) {
                for (slot in notchFilters) {
                    if (slot.active) {
                        s = slot.filter.process(s)
                        if (slot.holdSamples > 0) slot.holdSamples-- else slot.active = false
                    }
                }
            }
            if (p.panicDuckingEnabled) {
                val targetDuck = if (panicHold > 0) {
                    panicHold--
                    0.14f
                } else {
                    howlingDetected = false
                    1f
                }
                val dc = if (targetDuck < autoDuck) 0.96f else 0.9992f
                autoDuck = dc * autoDuck + (1f - dc) * targetDuck
                s *= autoDuck
            }

            // 8. Smoothed safety attenuation, hardware volume trim, mute ramp & soft clip guard
            s = sanitize(s * safetySmooth * volumeSmooth * muteSmooth * gateGain)
            val norm = s / ceilLin
            if (abs(norm) > 0.98f) {
                s = tanh(norm.toDouble()).toFloat() * ceilLin
            }

            output[i] = s
            outSq += s * s
            val absOut = abs(s)
            if (absOut > peak) peak = absOut

            // Output spectrum FFT
            outRing[outWritePos] = s
            outWritePos = (outWritePos + 1) and (fftSize - 1)
            outHopCounter++
            if (outHopCounter >= hopSize) {
                outHopCounter = 0
                computeFft(outRing, outWritePos, outMag)
                updateSpectrumBands()
                if (p.autoNotchEnabled || p.panicDuckingEnabled) {
                    inspectHowling()
                }
            }
        }

        if (muted) {
            publishSpeaking(false)
            isGateOpen = false
        } else {
            publishSpeaking(vadSpeaking)
            isGateOpen = anyGateOpen
        }

        val invN = 1.0 / max(1, numFrames)
        lastInputRms = sqrt(inSq * invN).toFloat()
        lastOutputRms = if (anyGateOpen && !muted) sqrt(outSq * invN).toFloat() else 0f
        lastOutputPeak = if (anyGateOpen && !muted) peak else 0f
        lastGainReductionDb = if (anyGateOpen && !muted) lastGrDb else 0f
        lastAgcBoostDb = if (anyGateOpen && !muted) agcGainDb else 0f
        lastDetectedFeedbackHz = lastFeedbackHz
        isHowling = howlingDetected

        if (!anyGateOpen || muted) {
            outRing.fill(0f)
            spectrum16.fill(0f)
        }

        var count = 0
        for (slot in notchFilters) if (slot.active) count++
        lastActiveNotches = count
    }

    private fun pushVadSample(x: Float, enabled: Boolean, thresholdDb: Float, strictMode: Boolean) {
        vadHopSqSum += x * x
        val a = abs(x)
        if (a > vadHopPeak) vadHopPeak = a
        if ((x >= 0f && vadPrevSample < 0f) || (x < 0f && vadPrevSample >= 0f)) {
            vadHopZeroCrossings++
        }
        vadPrevSample = x
        vadHopCount++

        vadRing[vadWritePos] = x
        vadWritePos = (vadWritePos + 1) and (fftSize - 1)
        vadHopCounter++
        if (vadHopCounter >= hopSize) {
            vadHopCounter = 0
            computeFft(vadRing, vadWritePos, vadMag)
            evaluateVadHop(enabled, thresholdDb, strictMode)
            vadHopSqSum = 0.0
            vadHopPeak = 0f
            vadHopZeroCrossings = 0
            vadHopCount = 0
        }
    }

    private fun evaluateVadHop(enabled: Boolean, thresholdDb: Float, strictMode: Boolean) {
        if (!enabled) {
            vadSpeaking = false
            return
        }
        val n = max(1, vadHopCount)
        val hopRms = sqrt(vadHopSqSum / n).toFloat()
        val zcr = vadHopZeroCrossings.toFloat() / n.toFloat()
        val crest = vadHopPeak / (hopRms + 1e-5f)

        val subEnd = (85f / binHz).toInt().coerceIn(1, vadMag.size - 1)
        val vocalStart = max(1, subEnd)
        val vocalEnd = (3400f / binHz).toInt().coerceIn(vocalStart + 1, vadMag.size - 1)
        val highStart = (4200f / binHz).toInt().coerceIn(vocalEnd + 1, vadMag.size - 1)
        val sfmEnd = (6000f / binHz).toInt().coerceIn(vocalEnd + 1, vadMag.size - 1)

        var subEnergy = 0.0
        var vocalEnergy = 0.0
        var highEnergy = 0.0
        var totalEnergy = 1e-12
        var logSum = 0.0
        var linSum = 0.0
        var sfmBins = 0

        for (k in 1 until vadMag.size) {
            val m = vadMag[k]
            val e = m.toDouble() * m.toDouble()
            totalEnergy += e
            if (k < subEnd) subEnergy += e
            if (k in vocalStart..vocalEnd) vocalEnergy += e
            if (k >= highStart) highEnergy += e
            if (k in vocalStart..sfmEnd) {
                val valD = max(m.toDouble(), 1e-7)
                logSum += ln(valD)
                linSum += valD
                sfmBins++
            }
        }

        val vocalRatio = (vocalEnergy / totalEnergy).toFloat()
        val subToVocal = (subEnergy / (vocalEnergy + 1e-10)).toFloat()
        val highToVocal = (highEnergy / (vocalEnergy + 1e-10)).toFloat()
        val flatness = if (sfmBins > 0 && linSum > 1e-9) {
            (exp(logSum / sfmBins) / (linSum / sfmBins)).toFloat()
        } else 1f

        if (!vadSpeaking) {
            vadNoiseFloorRms = if (hopRms < vadNoiseFloorRms) {
                vadNoiseFloorRms * 0.85f + hopRms * 0.15f
            } else {
                vadNoiseFloorRms * 0.992f + min(hopRms, 0.045f) * 0.008f
            }
        }

        val userThreshLin = dbToLin(thresholdDb.coerceIn(-62f, -18f))
        val energyThresh = max(userThreshLin, vadNoiseFloorRms * (if (strictMode) 3.1f else 2.3f))

        val isVoiceFrame =
            hopRms >= energyThresh &&
                hopRms >= 0.006f &&
                vocalRatio >= (if (strictMode) 0.56f else 0.44f) &&
                subToVocal <= (if (strictMode) 0.55f else 0.85f) &&
                highToVocal <= (if (strictMode) 0.55f else 0.85f) &&
                flatness <= (if (strictMode) 0.48f else 0.62f) &&
                zcr >= 0.010f &&
                zcr <= (if (strictMode) 0.25f else 0.34f) &&
                crest <= (if (strictMode) 7.2f else 9.5f)

        val requiredHops = if (strictMode) 3 else 2
        if (isVoiceFrame) {
            vadConsecutiveVoiceHops = min(vadConsecutiveVoiceHops + 1, 16)
            if (vadConsecutiveVoiceHops >= requiredHops) {
                vadSpeaking = true
                vadHoldHopsRemaining = vadHoldHopsMax
            }
        } else {
            vadConsecutiveVoiceHops = 0
            if (vadSpeaking) {
                if (vadHoldHopsRemaining > 0) vadHoldHopsRemaining-- else vadSpeaking = false
            }
        }
    }

    private fun nextVadGateGain(enabled: Boolean): Float {
        if (!enabled) {
            vadSpeaking = false
            vadGateGain = 1f
            return 1f
        }
        val target = if (vadSpeaking) 1f else 0f
        val c = if (target > vadGateGain) vadAtk else vadRel
        vadGateGain = c * vadGateGain + (1f - c) * target
        if (!vadSpeaking && vadGateGain < 0.002f) {
            vadGateGain = 0f
        }
        return vadGateGain
    }

    private fun publishSpeaking(speaking: Boolean) {
        isHumanSpeaking = speaking
        if (speaking != vadLastPublishedSpeaking) {
            vadLastPublishedSpeaking = speaking
            onSpeakingStateChanged?.invoke(speaking)
        }
    }

    private fun computeFft(ring: FloatArray, writePos: Int, outMagnitudes: FloatArray) {
        for (i in 0 until fftSize) {
            val src = (writePos + i) and (fftSize - 1)
            val dst = bitRev[i]
            fftRe[dst] = ring[src] * fftWindow[i]
            fftIm[dst] = 0f
        }
        var size = 2
        while (size <= fftSize) {
            val half = size ushr 1
            val ang = (-2.0 * PI / size).toFloat()
            val wR = cos(ang.toDouble()).toFloat()
            val wI = sin(ang.toDouble()).toFloat()
            var start = 0
            while (start < fftSize) {
                var uR = 1f
                var uI = 0f
                for (k in 0 until half) {
                    val i0 = start + k
                    val i1 = i0 + half
                    val tR = uR * fftRe[i1] - uI * fftIm[i1]
                    val tI = uR * fftIm[i1] + uI * fftRe[i1]
                    fftRe[i1] = fftRe[i0] - tR
                    fftIm[i1] = fftIm[i0] - tI
                    fftRe[i0] += tR
                    fftIm[i0] += tI
                    val nR = uR * wR - uI * wI
                    uI = uR * wI + uI * wR
                    uR = nR
                }
                start += size
            }
            size = size shl 1
        }
        val norm = 2f / fftSize
        for (i in outMagnitudes.indices) {
            outMagnitudes[i] = sqrt(fftRe[i] * fftRe[i] + fftIm[i] * fftIm[i]) * norm
        }
    }

    private fun updateSpectrumBands() {
        for (b in 0 until 16) {
            var p = 0f
            for (k in bandEdges[b]..bandEdges[b + 1]) {
                if (outMag[k] > p) p = outMag[k]
            }
            val n01 = ((linToDb(p) + 58f) / 56f).coerceIn(0f, 1f)
            spectrum16[b] = spectrum16[b] * 0.50f + n01 * 0.50f
        }
    }

    private fun inspectHowling() {
        val minBin = max(2, (250f / binHz).toInt())
        val maxBin = min(outMag.size - 2, (7500f / binHz).toInt())
        if (maxBin <= minBin) return
        var sum = 0f
        var peakBin = minBin
        var peakMag = 0f
        for (i in minBin..maxBin) {
            val m = outMag[i]
            sum += m
            if (m > peakMag) { peakMag = m; peakBin = i }
        }
        val avg = sum / (maxBin - minBin + 1)
        val crest = peakMag / (avg + 1e-4f)
        if (peakMag > 0.14f && crest > 7.8f) {
            ringAccum = min(ringAccum + 2, 16)
            if (ringAccum >= 5) {
                val freq = peakBin * binHz
                deployNotch(freq)
                lastFeedbackHz = freq
                if (ringAccum >= 9 && peakMag > 0.28f) {
                    howlingDetected = true
                    panicHold = (sampleRate * 0.45).toInt()
                }
            }
        } else {
            ringAccum = max(ringAccum - 1, 0)
        }
    }

    private fun deployNotch(freqHz: Float) {
        val f = freqHz.coerceIn(220f, (sampleRate * 0.42).toFloat())
        var chosen = 0
        var minHold = notchFilters[0].holdSamples
        for (i in notchFilters.indices) {
            val slot = notchFilters[i]
            if (slot.active && abs(slot.freqHz - f) < 90f) {
                slot.holdSamples = (sampleRate * 4.0).toInt()
                return
            }
            if (!slot.active) { chosen = i; break }
            if (slot.holdSamples < minHold) { minHold = slot.holdSamples; chosen = i }
        }
        notchFilters[chosen].filter.setNotch(sampleRate, f.toDouble(), 16.0)
        notchFilters[chosen].active = true
        notchFilters[chosen].freqHz = f
        notchFilters[chosen].holdSamples = (sampleRate * 4.0).toInt()
    }

    private fun dbToLin(db: Float): Float = 10f.pow(db * 0.05f)
    private fun linToDb(lin: Float): Float = 20f * log10(max(lin, 1e-6f))
    private fun sanitize(x: Float): Float = if (!x.isFinite()) 0f else x.coerceIn(-8f, 8f)

    private class NotchSlot {
        val filter = Biquad()
        var active = false
        var freqHz = 0f
        var holdSamples = 0
        fun reset() { filter.reset(); active = false; freqHz = 0f; holdSamples = 0 }
    }

    private class FirstOrderAp {
        var coeff = 0f
        private var x1 = 0f
        private var y1 = 0f
        fun reset() { x1 = 0f; y1 = 0f }
        fun process(x: Float): Float {
            val y = coeff * (x - y1) + x1
            x1 = x
            y1 = y
            return y
        }
    }

    private class Biquad {
        private var b0 = 1.0; private var b1 = 0.0; private var b2 = 0.0
        private var a1 = 0.0; private var a2 = 0.0
        private var z1 = 0.0; private var z2 = 0.0

        fun reset() { z1 = 0.0; z2 = 0.0 }
        fun setBypass() { b0 = 1.0; b1 = 0.0; b2 = 0.0; a1 = 0.0; a2 = 0.0 }

        fun setHighPass(sr: Double, freq: Double, q: Double) {
            val f = freq.coerceIn(15.0, sr * 0.45)
            val w0 = 2.0 * PI * f / sr
            val c = cos(w0)
            val alpha = sin(w0) / (2.0 * max(0.1, q))
            val norm = 1.0 / (1.0 + alpha)
            b0 = (1.0 + c) * 0.5 * norm
            b1 = -(1.0 + c) * norm
            b2 = b0
            a1 = -2.0 * c * norm
            a2 = (1.0 - alpha) * norm
        }

        fun setLowPass(sr: Double, freq: Double, q: Double) {
            val f = freq.coerceIn(20.0, sr * 0.45)
            val w0 = 2.0 * PI * f / sr
            val c = cos(w0)
            val alpha = sin(w0) / (2.0 * max(0.1, q))
            val norm = 1.0 / (1.0 + alpha)
            b0 = (1.0 - c) * 0.5 * norm
            b1 = (1.0 - c) * norm
            b2 = b0
            a1 = -2.0 * c * norm
            a2 = (1.0 - alpha) * norm
        }

        fun setLowShelf(sr: Double, freq: Double, gainDb: Double, slope: Double) {
            if (abs(gainDb) < 0.01) { setBypass(); return }
            val f = freq.coerceIn(20.0, sr * 0.40)
            val a = 10.0.pow(gainDb.coerceIn(-24.0, 24.0) / 40.0)
            val w0 = 2.0 * PI * f / sr
            val c = cos(w0)
            val s = sin(w0)
            val alpha = s * 0.5 * sqrt(max(0.01, (a + 1.0 / a) * (1.0 / slope - 1.0) + 2.0))
            val two = 2.0 * sqrt(a) * alpha
            val norm = 1.0 / ((a + 1.0) + (a - 1.0) * c + two)
            b0 = a * ((a + 1.0) - (a - 1.0) * c + two) * norm
            b1 = 2.0 * a * ((a - 1.0) - (a + 1.0) * c) * norm
            b2 = a * ((a + 1.0) - (a - 1.0) * c - two) * norm
            a1 = -2.0 * ((a - 1.0) + (a + 1.0) * c) * norm
            a2 = ((a + 1.0) + (a - 1.0) * c - two) * norm
        }

        fun setPeaking(sr: Double, freq: Double, gainDb: Double, q: Double) {
            if (abs(gainDb) < 0.01) { setBypass(); return }
            val f = freq.coerceIn(20.0, sr * 0.45)
            val a = 10.0.pow(gainDb.coerceIn(-24.0, 24.0) / 40.0)
            val w0 = 2.0 * PI * f / sr
            val c = cos(w0)
            val alpha = sin(w0) / (2.0 * max(0.1, q))
            val norm = 1.0 / (1.0 + alpha / a)
            b0 = (1.0 + alpha * a) * norm
            b1 = -2.0 * c * norm
            b2 = (1.0 - alpha * a) * norm
            a1 = -2.0 * c * norm
            a2 = (1.0 - alpha / a) * norm
        }

        fun setNotch(sr: Double, freq: Double, q: Double) {
            val f = freq.coerceIn(80.0, sr * 0.45)
            val w0 = 2.0 * PI * f / sr
            val c = cos(w0)
            val alpha = sin(w0) / (2.0 * max(0.5, q))
            val norm = 1.0 / (1.0 + alpha)
            b0 = norm
            b1 = -2.0 * c * norm
            b2 = norm
            a1 = -2.0 * c * norm
            a2 = (1.0 - alpha) * norm
        }

        fun process(input: Float): Float {
            val x = input.toDouble()
            val y = b0 * x + z1
            z1 = b1 * x - a1 * y + z2
            z2 = b2 * x - a2 * y
            return y.toFloat()
        }
    }
}
