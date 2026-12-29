package com.equiliser.dsp.audio.dsp.ai

import android.content.Context
import com.equiliser.dsp.audio.SmartAutoPresetClassifier
import com.equiliser.dsp.model.AppEqProfile
import com.equiliser.dsp.model.ConnectedAudioOutput
import com.equiliser.dsp.model.DspConstants
import com.equiliser.dsp.model.EqStageMode
import com.equiliser.dsp.model.PersistedDspConfig
import com.equiliser.dsp.preset.BuiltInPresets
import com.equiliser.dsp.security.RuntimeIntegrityGuard

data class PromptEqSynthesis(
    val gainsDb: List<Float>,
    val summary: String,
    val bassBoostPercent: Float,
    val virtualizerPercent: Float
)

object AiRuntimeCoordinator {

    const val LABEL_AI_STANDBY = "AI Standby • Waiting for Audio"
    const val LABEL_AI_ADAPTING = "AI Adapting • Neural Continuous"

    fun shouldRunInference(
        isAudioPlaying: Boolean,
        isAudioActive: Boolean,
        isCallActive: Boolean
    ): Boolean = isAudioPlaying && isAudioActive && !isCallActive

    fun resolveAiStatusLabel(
        aiAdaptiveEnabled: Boolean,
        isAudioActuallyPlaying: Boolean,
        rawAdaptiveLabel: String
    ): String {
        if (!aiAdaptiveEnabled) return "Manual Preset"
        if (!isAudioActuallyPlaying) return LABEL_AI_STANDBY
        return if (
            rawAdaptiveLabel.startsWith("AI Adapting") ||
            rawAdaptiveLabel.startsWith("AI Adaptive")
        ) {
            rawAdaptiveLabel
        } else {
            LABEL_AI_ADAPTING
        }
    }

    fun resolveEffectiveRuntimeConfig(
        context: Context,
        base: PersistedDspConfig,
        isCallActive: Boolean,
        activePerAppOverride: AppEqProfile?,
        connectedOutput: ConnectedAudioOutput,
        adaptiveBandOffsetsDb: FloatArray,
        adaptivePreampOffsetDb: Float,
        isHoldBypassActive: Boolean = false
    ): PersistedDspConfig {
        val integrity = RuntimeIntegrityGuard.verify(context)
        if (integrity.isCompromised || isHoldBypassActive) {
            return base.copy(
                dspEnabled = false,
                bands = PersistedDspConfig.defaultFlatBands(),
                preampDb = 0f,
                bassBoostPercent = 0f,
                virtualizerPercent = 0f,
                binaural3dEnabled = false,
                subBassPunchPercent = 0f,
                fidelityEnhancerPercent = 0f,
                nightModeEnabled = false,
                autoEqProfileId = null,
                volumeBoostDb = 0f
            )
        }

        val inCallClarity = base.callClarityEnabled && isCallActive
        if (inCallClarity) {
            val callPreset = BuiltInPresets.findById(BuiltInPresets.CALL_VOICE_PRESET_ID)
            if (callPreset != null) {
                return base.copy(
                    bands = callPreset.bands,
                    preampDb = callPreset.preampDb,
                    autoPreamp = true,
                    bassBoostPercent = 0f,
                    virtualizerPercent = 0f,
                    binaural3dEnabled = false,
                    orbit3dEnabled = false,
                    subBassPunchPercent = 0f,
                    fidelityEnhancerPercent = 0f,
                    nightModeEnabled = false,
                    karaokeVocalRemoverEnabled = false,
                    mbcEnabled = true,
                    limiterEnabled = true,
                    stageMode = EqStageMode.PRE_EQ_ONLY,
                    volumeBoostDb = 0f,
                    speakerHighPassHz = if (callPreset.highPassHz > 0f) callPreset.highPassHz else 100f
                )
            }
        }

        var working = base
        val perApp = if (base.perAppEqEnabled) activePerAppOverride else null
        if (perApp != null) {
            val preset = BuiltInPresets.findById(perApp.presetId)
                ?: base.customPresets.firstOrNull { it.id == perApp.presetId }
            if (preset != null) {
                working = base.copy(
                    activePresetId = preset.id,
                    bands = preset.bands,
                    preampDb = preset.preampDb,
                    autoPreamp = preset.autoPreamp,
                    bassBoostPercent = preset.bassBoostPercent,
                    virtualizerPercent = preset.virtualizerPercent,
                    binaural3dEnabled = preset.binaural3dEnabled,
                    binauralRoomSizePercent = preset.binauralRoomSizePercent,
                    binauralSurroundIntensityPercent = preset.binauralSurroundIntensityPercent,
                    subBassPunchPercent = preset.subBassPunchPercent,
                    fidelityEnhancerPercent = preset.fidelityEnhancerPercent,
                    nightModeEnabled = preset.nightModeEnabled,
                    mbcEnabled = preset.mbcEnabled,
                    volumeBoostDb = preset.volumeBoostDb,
                    speakerHighPassHz = preset.highPassHz,
                    limiterEnabled = preset.limiterEnabled,
                    stageMode = preset.stageMode
                )
            }
        }

        if (working.isAutoOrAiActive && perApp == null) {
            val trim = SmartAutoPresetClassifier.computeOutputDeviceBandTrimDb(
                connectedOutput.rawDeviceType,
                connectedOutput.profile
            )
            val trimmedBands = working.bands.mapIndexed { idx, band ->
                val extra = trim.getOrElse(idx) { 0f } + adaptiveBandOffsetsDb.getOrElse(idx) { 0f }
                band.copy(gainDb = band.gainDb + extra).clamped()
            }
            val adjustedPreamp = (working.preampDb + adaptivePreampOffsetDb)
                .coerceIn(DspConstants.MIN_PREAMP_DB, DspConstants.MAX_PREAMP_DB)
            working = working.copy(bands = trimmedBands, preampDb = adjustedPreamp)
        }

        return working
    }

    /**
     * Local deterministic psychoacoustic descriptor parser for "Describe Your Sound" prompt.
     */
    fun synthesizePromptEqCurve(prompt: String): PromptEqSynthesis {
        val text = prompt.trim().lowercase()
        val gains = FloatArray(10) { 0f }
        var bass = 0f
        var virt = 0f
        val tags = mutableListOf<String>()

        fun add(deltas: FloatArray) {
            for (i in 0 until minOf(10, deltas.size)) {
                gains[i] = (gains[i] + deltas[i]).coerceIn(-9f, 9f)
            }
        }

        if (text.contains("bass") || text.contains("sub") || text.contains("808") || text.contains("punch") || text.contains("club")) {
            add(floatArrayOf(4.2f, 3.6f, 1.8f, -0.5f, -0.4f, 0.2f, 0.5f, 0.8f, 1.0f, 0.8f))
            bass = (bass + 38f).coerceAtMost(85f)
            tags.add("Deep Sub-Bass")
        }
        if (text.contains("vocal") || text.contains("voice") || text.contains("podcast") || text.contains("dialogue") || text.contains("bollywood") || text.contains("singer")) {
            add(floatArrayOf(-1.2f, -0.8f, -0.4f, 0.6f, 1.6f, 2.4f, 3.0f, 2.2f, 0.8f, 0.3f))
            tags.add("Forward Vocals")
        }
        if (text.contains("warm") || text.contains("vinyl") || text.contains("analog") || text.contains("lofi") || text.contains("chill")) {
            add(floatArrayOf(1.6f, 2.2f, 2.0f, 1.4f, 0.5f, -0.4f, -0.8f, -1.6f, -2.0f, -2.2f))
            tags.add("Warm Analog")
        }
        if (text.contains("bright") || text.contains("air") || text.contains("sparkle") || text.contains("crisp") || text.contains("treble") || text.contains("detail")) {
            add(floatArrayOf(0f, 0f, -0.3f, 0f, 0.2f, 0.6f, 1.4f, 2.5f, 3.4f, 3.8f))
            tags.add("Airy Treble")
        }
        if (text.contains("wide") || text.contains("cinema") || text.contains("hall") || text.contains("3d") || text.contains("spatial") || text.contains("immersive")) {
            add(floatArrayOf(2.4f, 1.8f, 0.6f, -0.4f, 0.4f, 1.0f, 1.5f, 1.6f, 2.0f, 2.2f))
            virt = (virt + 45f).coerceAtMost(85f)
            tags.add("Wide Soundstage")
        }
        if (text.contains("footstep") || text.contains("gaming") || text.contains("fps") || text.contains("esports")) {
            add(floatArrayOf(-2.5f, -1.5f, -0.5f, 0.5f, 1.2f, 2.0f, 3.2f, 4.0f, 2.8f, 1.2f))
            virt = (virt + 35f).coerceAtMost(75f)
            tags.add("FPS Tactical")
        }
        if (text.contains("smooth") || text.contains("soft") || text.contains("harsh") || text.contains("sibilan") || text.contains("fatigue")) {
            add(floatArrayOf(0.5f, 0.8f, 0.5f, 0.2f, 0f, -0.4f, -1.0f, -2.6f, -2.2f, -0.8f))
            tags.add("De-Essed Smooth")
        }
        if (text.contains("acoustic") || text.contains("guitar") || text.contains("classical") || text.contains("tabla") || text.contains("instrument")) {
            add(floatArrayOf(0.6f, 1.2f, 0.8f, 0.4f, 0.8f, 1.2f, 1.8f, 2.0f, 2.4f, 2.0f))
            tags.add("Instrument Clarity")
        }

        if (tags.isEmpty()) {
            add(floatArrayOf(1.4f, 1.0f, 0.2f, -0.2f, 0.3f, 0.8f, 1.3f, 1.5f, 1.4f, 1.2f))
            tags.add("Balanced Studio Target")
        }

        return PromptEqSynthesis(
            gainsDb = gains.toList(),
            summary = tags.joinToString(" + "),
            bassBoostPercent = bass,
            virtualizerPercent = virt
        )
    }

    /**
     * Blends between 4 studio target reference curves using a normalized morph slider [0f..1f]:
     * 0.00 = Studio Flat, 0.33 = Harman 2018, 0.66 = Diffuse Field, 1.00 = Basshead Club
     */
    fun targetCurveMorphGains(morphValue: Float): Pair<List<Float>, String> {
        val m = morphValue.coerceIn(0f, 1f)
        val flat = floatArrayOf(0f, 0f, 0f, 0f, 0f, 0f, 0f, 0f, 0f, 0f)
        val harman = floatArrayOf(3.2f, 2.4f, 0.6f, -0.8f, -0.2f, 0.5f, 1.6f, 2.4f, 1.4f, 0.6f)
        val diffuse = floatArrayOf(-0.8f, -0.4f, 0.2f, 0.6f, 1.0f, 1.6f, 2.6f, 3.2f, 2.4f, 1.4f)
        val basshead = floatArrayOf(6.2f, 5.4f, 2.8f, -0.6f, -0.8f, 0.4f, 1.2f, 1.8f, 2.2f, 1.8f)

        val (a, b, frac, label) = when {
            m < 0.333f -> Quad(flat, harman, m / 0.333f, "Studio Flat → Harman 2018")
            m < 0.666f -> Quad(harman, diffuse, (m - 0.333f) / 0.333f, "Harman 2018 → Diffuse Field")
            else -> Quad(diffuse, basshead, (m - 0.666f) / 0.334f, "Diffuse Field → Sub-Bass Club")
        }
        val out = List(10) { i ->
            (a[i] + (b[i] - a[i]) * frac).coerceIn(-12f, 12f)
        }
        return out to label
    }

    private data class Quad(
        val a: FloatArray,
        val b: FloatArray,
        val frac: Float,
        val label: String
    )
}
