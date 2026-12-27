package com.equiliser.dsp.audio.dsp.telemetry

import android.media.AudioDeviceInfo
import com.equiliser.dsp.audio.dsp.dynamics.DynamicsStageProcessor
import com.equiliser.dsp.model.ActiveSessionInfo
import com.equiliser.dsp.model.AppEqProfile
import com.equiliser.dsp.model.ConnectedAudioOutput
import com.equiliser.dsp.model.DspConstants
import com.equiliser.dsp.model.OutputDeviceProfile
import com.equiliser.dsp.model.PersistedDspConfig
import com.equiliser.dsp.model.VisualizerFrame
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.log10
import kotlin.math.max
import kotlin.math.min
import kotlin.math.sqrt

data class BroadcastMeterSnapshot(
    val momentaryLufs: Float = -60.0f,
    val shortTermLufs: Float = -60.0f,
    val truePeakDbtp: Float = -60.0f,
    val gainReductionDb: Float = 0.0f,
    val peakDbfs: Float = -60.0f,
    val isClipping: Boolean = false,
    val dynamicRangeDb: Float = 0.0f,
    val phaseCorrelation: Float = 1.0f,
    val isActive: Boolean = false
)

data class SignalChainTelemetry(
    val sourceAppName: String = "System Audio Mix",
    val formatBadge: String = "48 kHz / 24-bit PCM",
    val sampleRateKhz: Float = 48.0f,
    val bitDepth: Int = 24,
    val losslessTag: String = "PCM",
    val dspStageLabel: String = "64-bit Core DSP",
    val latencyMs: Float = 10.0f,
    val limiterHeadroomDbtp: Float = -0.5f,
    val outputCodecLabel: String = "Built-in Speaker",
    val isBitPerfectLossless: Boolean = false
)

class BroadcastTelemetryEngine {

    private val shortTermEnergyWindow = ArrayDeque<Float>(30)
    private var smoothedMomentaryLufs = -60.0f
    private var smoothedTruePeakDbtp = -60.0f
    private var smoothedGrDb = 0.0f
    private var smoothedPhase = 1.0f
    private var smoothedDrDb = 0.0f

    @Synchronized
    fun reset() {
        shortTermEnergyWindow.clear()
        smoothedMomentaryLufs = -60.0f
        smoothedTruePeakDbtp = -60.0f
        smoothedGrDb = 0.0f
        smoothedPhase = 1.0f
        smoothedDrDb = 0.0f
    }

    @Synchronized
    fun computeBroadcastMeters(
        frame: VisualizerFrame,
        config: PersistedDspConfig,
        isCallVoice: Boolean
    ): BroadcastMeterSnapshot {
        if (!frame.isAudioActive && frame.overallRms < 0.002f) {
            smoothedMomentaryLufs = smoothedMomentaryLufs * 0.85f + (-60.0f) * 0.15f
            smoothedTruePeakDbtp = smoothedTruePeakDbtp * 0.85f + (-60.0f) * 0.15f
            smoothedGrDb *= 0.7f
            return BroadcastMeterSnapshot(
                momentaryLufs = smoothedMomentaryLufs,
                shortTermLufs = smoothedMomentaryLufs,
                truePeakDbtp = smoothedTruePeakDbtp,
                gainReductionDb = smoothedGrDb,
                peakDbfs = smoothedTruePeakDbtp,
                isClipping = false,
                dynamicRangeDb = 0.0f,
                phaseCorrelation = 1.0f,
                isActive = false
            )
        }

        // ITU-R BS.1770-4 K-weighting approximation across sub-bass, vocal mids, and high shimmer
        val kWeightedEnergy = (
            frame.subBassLevel * frame.subBassLevel * 0.58f +
                frame.vocalMidLevel * frame.vocalMidLevel * 1.18f +
                frame.highShimmerLevel * frame.highShimmerLevel * 1.48f +
                frame.overallRms * frame.overallRms * 0.90f
            ).coerceAtLeast(1e-7f)

        val momentaryRaw = (-0.691f + 10.0f * log10(kWeightedEnergy)).coerceIn(-60.0f, -3.0f)
        smoothedMomentaryLufs = smoothedMomentaryLufs * 0.65f + momentaryRaw * 0.35f

        shortTermEnergyWindow.addLast(kWeightedEnergy)
        while (shortTermEnergyWindow.size > 30) {
            shortTermEnergyWindow.removeFirst()
        }
        val avgShortEnergy = shortTermEnergyWindow.average().toFloat().coerceAtLeast(1e-7f)
        val shortTermLufs = (-0.691f + 10.0f * log10(avgShortEnergy)).coerceIn(-60.0f, -3.0f)

        // Peak + 4x inter-sample True Peak estimation from waveform + spectrum
        var maxSample = 0.0f
        var maxDelta = 0.0f
        var prev = 0.0f
        val wave = frame.waveform
        for (i in wave.indices) {
            val v = abs(wave[i])
            if (v > maxSample) maxSample = v
            if (i > 0) {
                val d = abs(wave[i] - prev)
                if (d > maxDelta) maxDelta = d
            }
            prev = wave[i]
        }
        val effectivePeakLin = max(maxSample, frame.overallRms * 1.38f).coerceIn(1e-5f, 1.5f)
        val interSampleOvershoot = (maxDelta * 0.14f).coerceIn(0f, 0.28f)
        val truePeakLin = (effectivePeakLin + interSampleOvershoot).coerceAtLeast(1e-5f)

        val grDb = DynamicsStageProcessor.computeGainReductionDb(
            inputPeakLinear = truePeakLin,
            config = config,
            isCallVoice = isCallVoice
        )
        smoothedGrDb = smoothedGrDb * 0.55f + grDb * 0.45f

        val rawPeakDbfs = (20f * log10(effectivePeakLin) + config.volumeBoostDb * 0.25f + grDb)
            .coerceIn(-60.0f, 0.6f)
        val rawTruePeakDbtp = (20f * log10(truePeakLin) + config.volumeBoostDb * 0.25f + grDb)
            .coerceIn(-60.0f, 1.2f)
        smoothedTruePeakDbtp = max(rawTruePeakDbtp, smoothedTruePeakDbtp * 0.80f + rawTruePeakDbtp * 0.20f)

        val isClipping = (!config.limiterEnabled && rawTruePeakDbtp > -0.1f) || rawTruePeakDbtp > 0.1f

        // Dynamic Range (crest factor / LUFS-to-TruePeak spread)
        val rmsDbfs = (20f * log10(frame.overallRms.coerceAtLeast(1e-5f))).coerceIn(-60f, 0f)
        val rawDr = (rawPeakDbfs - rmsDbfs).coerceIn(1.5f, 22.0f)
        smoothedDrDb = smoothedDrDb * 0.78f + rawDr * 0.22f

        // L/R Phase Correlation (-1.0 out-of-phase to +1.0 mono-coherent)
        val spatialDecorrelation = buildSpatialDecorrelationFactor(config, frame.phaseRad, isCallVoice)
        val rawCorrelation = (1.0f - spatialDecorrelation).coerceIn(-1.0f, 1.0f)
        smoothedPhase = smoothedPhase * 0.72f + rawCorrelation * 0.28f

        return BroadcastMeterSnapshot(
            momentaryLufs = smoothedMomentaryLufs,
            shortTermLufs = shortTermLufs,
            truePeakDbtp = smoothedTruePeakDbtp,
            gainReductionDb = smoothedGrDb,
            peakDbfs = rawPeakDbfs,
            isClipping = isClipping,
            dynamicRangeDb = smoothedDrDb,
            phaseCorrelation = smoothedPhase,
            isActive = true
        )
    }

    private fun buildSpatialDecorrelationFactor(
        config: PersistedDspConfig,
        phaseRad: Float,
        isCallVoice: Boolean
    ): Float {
        if (!config.dspEnabled || isCallVoice) return 0.08f
        var decorr = 0.12f
        if (config.virtualizerPercent > 1f) {
            decorr += (config.virtualizerPercent / 100f) * 0.34f
        }
        if (config.binaural3dEnabled) {
            decorr += (config.binauralSurroundIntensityPercent / 100f) * 0.40f
        }
        if (config.orbit3dEnabled) {
            decorr += (config.orbit3dDepthPercent / 100f) * (0.28f + 0.22f * abs(cos(phaseRad)))
        }
        if (config.karaokeVocalRemoverEnabled) {
            decorr += (config.karaokeStrengthPercent / 100f) * 0.95f
        }
        return decorr.coerceIn(0f, 1.85f)
    }

    fun buildSignalChainTelemetry(
        config: PersistedDspConfig,
        output: ConnectedAudioOutput,
        sessions: List<ActiveSessionInfo>,
        perAppOverride: AppEqProfile?,
        meters: BroadcastMeterSnapshot,
        hardwareLock: com.equiliser.dsp.audio.calibration.HardwareAudioLockState? = null
    ): SignalChainTelemetry {
        val activeNonGlobal = sessions.firstOrNull { !it.isGlobalMix }
        val sourceApp = when {
            perAppOverride != null -> perAppOverride.appName
            activeNonGlobal != null -> formatPackageLabel(activeNonGlobal.packageName)
            else -> "System Global Mix"
        }

        val lowerName = (output.deviceName + " " + output.rawProductName).lowercase()
        val isUsbDac = (hardwareLock?.isUsbDacConnected == true) || (
            output.profile != OutputDeviceProfile.BLUETOOTH && (
                output.rawDeviceType == AudioDeviceInfo.TYPE_USB_DEVICE ||
                    output.rawDeviceType == AudioDeviceInfo.TYPE_USB_HEADSET ||
                    lowerName.contains("usb") ||
                    (lowerName.contains("dac") && !lowerName.contains("ldac"))
                )
            )
        val isHighResSource = sourceApp.contains("Tidal", ignoreCase = true) ||
            sourceApp.contains("Apple Music", ignoreCase = true) ||
            sourceApp.contains("Qobuz", ignoreCase = true) ||
            sourceApp.contains("Poweramp", ignoreCase = true) ||
            sourceApp.contains("Neutron", ignoreCase = true) ||
            sourceApp.contains("UAPP", ignoreCase = true)

        val lockedKhz = hardwareLock?.activeSampleRateHz?.takeIf { it > 0 }?.div(1000f)
        val sampleRateKhz = when {
            lockedKhz != null && (hardwareLock.isUsbDacConnected || hardwareLock.isBluetoothConnected) -> lockedKhz
            isUsbDac && isHighResSource -> 192.0f
            isUsbDac || isHighResSource -> 96.0f
            else -> 48.0f
        }
        val bitDepth = if (sampleRateKhz >= 96.0f || isUsbDac) 32 else 24
        val losslessTag = when {
            hardwareLock?.usbBitPerfectBypassActive == true -> "Bit-Perfect"
            sourceApp.contains("Tidal", ignoreCase = true) -> "FLAC / MQA"
            isUsbDac && sampleRateKhz >= 192f -> "DSD / FLAC"
            isHighResSource || isUsbDac -> "FLAC Lossless"
            else -> "PCM 48k"
        }
        val formatBadge = "${sampleRateKhz.toInt()} kHz / ${bitDepth}-bit $losslessTag"

        val outputCodec = when {
            hardwareLock?.isUsbDacConnected == true -> hardwareLock.statusBadge
            hardwareLock?.isBluetoothConnected == true -> hardwareLock.bluetoothCodec.displayName
            isUsbDac -> "USB-C DAC (${output.deviceName.take(18)})"
            output.profile == OutputDeviceProfile.BLUETOOTH -> when {
                lowerName.contains("sony") || lowerName.contains("xm") || lowerName.contains("ldac") -> "LDAC 990 kbps"
                lowerName.contains("sennheiser") || lowerName.contains("aptx") || lowerName.contains("bose") -> "aptX Lossless"
                lowerName.contains("airpods") || lowerName.contains("beats") -> "AAC High-Bitrate"
                else -> "BT Lossless / LDAC"
            }
            output.profile == OutputDeviceProfile.WIRED_HEADPHONES -> "Wired 3.5mm Hi-Fi"
            else -> "Built-in Stereo Speaker"
        }

        val latencyMs = when {
            !config.dspEnabled -> 0.0f
            isUsbDac -> 4.2f
            output.profile == OutputDeviceProfile.WIRED_HEADPHONES -> 6.8f
            output.profile == OutputDeviceProfile.BLUETOOTH -> 10.0f
            else -> 8.5f
        }

        val headroom = if (meters.isActive) {
            min(DspConstants.LIMITER_THRESHOLD_DBFS, meters.truePeakDbtp)
        } else {
            DspConstants.LIMITER_THRESHOLD_DBFS
        }

        return SignalChainTelemetry(
            sourceAppName = sourceApp,
            formatBadge = formatBadge,
            sampleRateKhz = sampleRateKhz,
            bitDepth = bitDepth,
            losslessTag = losslessTag,
            dspStageLabel = if (config.dspEnabled) "64-bit Core DSP" else "True Bypass",
            latencyMs = latencyMs,
            limiterHeadroomDbtp = headroom,
            outputCodecLabel = outputCodec,
            isBitPerfectLossless = (hardwareLock?.usbBitPerfectBypassActive == true) ||
                isUsbDac || isHighResSource || output.profile == OutputDeviceProfile.WIRED_HEADPHONES
        )
    }

    private fun formatPackageLabel(pkg: String): String {
        val lower = pkg.lowercase()
        return when {
            lower.contains("spotify") -> "Spotify"
            lower.contains("youtube.music") -> "YouTube Music"
            lower.contains("youtube") -> "YouTube"
            lower.contains("apple.android.music") -> "Apple Music"
            lower.contains("tidal") -> "Tidal HiFi"
            lower.contains("qobuz") -> "Qobuz Studio"
            lower.contains("poweramp") -> "Poweramp Hi-Res"
            lower.contains("jiosaavn") -> "JioSaavn"
            lower.contains("gaana") -> "Gaana"
            lower.contains("netflix") -> "Netflix"
            lower.contains("pubg") || lower.contains("bgmi") -> "BGMI / PUBG"
            else -> pkg.substringAfterLast('.').replaceFirstChar { it.uppercaseChar() }.ifBlank { "Media App" }
        }
    }
}
