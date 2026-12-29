package com.equiliser.dsp.audio

import com.equiliser.dsp.model.AiControlMode
import com.equiliser.dsp.model.DspConstants
import com.equiliser.dsp.model.EqBandConfig
import com.equiliser.dsp.model.EqPreset
import com.google.gson.Gson
import com.google.gson.GsonBuilder
import com.google.gson.annotations.SerializedName
import java.io.File
import kotlin.math.abs

/**
 * Editable `hearing_profile.json` model storing Left/Right ear audiogram thresholds (dB HL)
 * across the 10 ISO frequencies (31 Hz .. 16 kHz).
 */
data class HearingProfile(
    @SerializedName("format") val format: String = "equiliser_hearing_profile",
    @SerializedName("version") val version: Int = 1,
    @SerializedName("profileName") val profileName: String = "Default Hearing Profile",
    @SerializedName("frequenciesHz") val frequenciesHz: List<Float> = DspConstants.ISO_FREQUENCIES.toList(),
    @SerializedName("leftEarThresholdDbHl") val leftEarThresholdDbHl: List<Float> = List(10) { 0f },
    @SerializedName("rightEarThresholdDbHl") val rightEarThresholdDbHl: List<Float> = List(10) { 0f },
    @SerializedName("compensationStrength") val compensationStrength: Float = 0.55f,
    @SerializedName("maxCompensationDb") val maxCompensationDb: Float = 6.0f,
    @SerializedName("enabled") val enabled: Boolean = true,
    @SerializedName("updatedEpochMs") val updatedEpochMs: Long = 0L
) {
    /** Computes safe half-gain rule compensation per ear in dB. */
    fun computePerEarCompensationDb(): Pair<FloatArray, FloatArray> {
        val left = FloatArray(10)
        val right = FloatArray(10)
        val strength = compensationStrength.coerceIn(0f, 1f)
        val cap = maxCompensationDb.coerceIn(0f, 9.0f)
        for (i in 0 until 10) {
            val lHl = (leftEarThresholdDbHl.getOrNull(i) ?: 0f).coerceIn(0f, 60f)
            val rHl = (rightEarThresholdDbHl.getOrNull(i) ?: 0f).coerceIn(0f, 60f)
            left[i] = ((lHl * 0.25f) * strength).coerceIn(0f, cap)
            right[i] = ((rHl * 0.25f) * strength).coerceIn(0f, cap)
        }
        return left to right
    }

    /** Computes average stereo compensation curve + stereo L/R balance bias [-1, 1]. */
    fun computeAverageCompensationDb(): FloatArray {
        val (l, r) = computePerEarCompensationDb()
        return FloatArray(10) { i -> (l[i] + r[i]) * 0.5f }
    }

    fun computeRecommendedStereoBalance(): Float {
        val (l, r) = computePerEarCompensationDb()
        var diffSum = 0f
        for (i in 0 until 10) diffSum += (r[i] - l[i])
        return ((diffSum / 10f) / 6.0f).coerceIn(-0.45f, 0.45f)
    }
}

/**
 * Editable `*.eqpro` manual custom preset format — strictly isolated from AI Auto-Pilot mutations.
 */
data class EqProPresetFile(
    @SerializedName("format") val format: String = "equiliser_eqpro",
    @SerializedName("version") val version: Int = 2,
    @SerializedName("id") val id: String,
    @SerializedName("name") val name: String,
    @SerializedName("author") val author: String = "User",
    @SerializedName("lockedAgainstAi") val lockedAgainstAi: Boolean = true,
    @SerializedName("preampDb") val preampDb: Float = 0f,
    @SerializedName("bands") val bands: List<EqBandConfig> = emptyList(),
    @SerializedName("bassBoostPercent") val bassBoostPercent: Float = 0f,
    @SerializedName("virtualizerPercent") val virtualizerPercent: Float = 0f,
    @SerializedName("subBassPunchPercent") val subBassPunchPercent: Float = 0f,
    @SerializedName("fidelityEnhancerPercent") val fidelityEnhancerPercent: Float = 0f
) {
    fun toEqPreset(): EqPreset = EqPreset(
        id = id,
        name = name,
        subtitle = "Manual Custom (.eqpro)",
        category = "Custom",
        isBuiltIn = false,
        bands = if (bands.size == 10) bands.map { it.clamped() } else DspConstants.ISO_FREQUENCIES.mapIndexed { idx, hz ->
            EqBandConfig(idx, hz, bands.getOrNull(idx)?.gainDb ?: 0f)
        },
        preampDb = preampDb.coerceIn(DspConstants.MIN_PREAMP_DB, DspConstants.MAX_PREAMP_DB),
        bassBoostPercent = bassBoostPercent.coerceIn(0f, 100f),
        virtualizerPercent = virtualizerPercent.coerceIn(0f, 100f),
        subBassPunchPercent = subBassPunchPercent.coerceIn(0f, 100f),
        fidelityEnhancerPercent = fidelityEnhancerPercent.coerceIn(0f, 100f)
    )

    companion object {
        fun fromEqPreset(preset: EqPreset, author: String = "User"): EqProPresetFile = EqProPresetFile(
            id = preset.id,
            name = preset.name,
            author = author,
            lockedAgainstAi = true,
            preampDb = preset.preampDb,
            bands = preset.bands.map { it.clamped() },
            bassBoostPercent = preset.bassBoostPercent,
            virtualizerPercent = preset.virtualizerPercent,
            subBassPunchPercent = preset.subBassPunchPercent,
            fidelityEnhancerPercent = preset.fidelityEnhancerPercent
        )
    }
}

/**
 * Editable `ai_rules.json` file constraining Autonomous & Hybrid Guided AI behavior.
 */
data class AiRulesProfile(
    @SerializedName("format") val format: String = "equiliser_ai_rules",
    @SerializedName("version") val version: Int = 1,
    @SerializedName("vocalPriority") val vocalPriority: Float = 0.5f,
    @SerializedName("tightBass") val tightBass: Boolean = true,
    @SerializedName("maxBassBoostDb") val maxBassBoostDb: Float = 4.5f,
    @SerializedName("zeroHarshTreble") val zeroHarshTreble: Boolean = true,
    @SerializedName("maxTrebleCeilingDb") val maxTrebleCeilingDb: Float = 2.0f,
    @SerializedName("instrumentClarityBoost") val instrumentClarityBoost: Float = 0.45f,
    @SerializedName("loudnessCapLufs") val loudnessCapLufs: Float = -14.0f,
    @SerializedName("allowOverrideLearning") val allowOverrideLearning: Boolean = true,
    @SerializedName("naturalRules") val naturalRules: List<String> = listOf(
        "Preserve clear lead vocals",
        "Keep sub-bass tight without mud",
        "Zero harsh sibilant treble above 4 kHz"
    ),
    @SerializedName("aiControlMode") val aiControlMode: String = AiControlMode.MANUAL_CUSTOM.name,
    @SerializedName("maxDeltaDb") val maxDeltaDb: Float = 6.5f,
    @SerializedName("callNeuralDenoiseEnabled") val callNeuralDenoiseEnabled: Boolean = false,
    @SerializedName("cinemaNightDialogueBoostEnabled") val cinemaNightDialogueBoostEnabled: Boolean = false,
    @SerializedName("adaptiveNoiseCompensationOptIn") val adaptiveNoiseCompensationOptIn: Boolean = false,
    @SerializedName("trackSmartMemoryEnabled") val trackSmartMemoryEnabled: Boolean = true
) {
    fun sanitized(): AiRulesProfile = copy(
        vocalPriority = vocalPriority.coerceIn(0f, 1f),
        maxBassBoostDb = maxBassBoostDb.coerceIn(-6f, 9f),
        maxTrebleCeilingDb = maxTrebleCeilingDb.coerceIn(-6f, 6f),
        instrumentClarityBoost = instrumentClarityBoost.coerceIn(0f, 1f),
        loudnessCapLufs = loudnessCapLufs.coerceIn(-24f, -6f),
        maxDeltaDb = maxDeltaDb.coerceIn(1.0f, 12.0f)
    )
}

/**
 * Manages strict isolation between Manual Custom Presets (`*.eqpro`), Hearing Profiles
 * (`hearing_profile.json`), and AI Rules (`ai_rules.json`), plus 3-Mode Switching:
 * - [AiControlMode.AUTONOMOUS_AI_AUTOPILOT]
 * - [AiControlMode.MANUAL_CUSTOM]
 * - [AiControlMode.HYBRID_GUIDED_AI]
 */
class AiProfileIsolationStore(private val rootDir: File? = null) {

    companion object {
        const val HEARING_PROFILE_FILENAME = "hearing_profile.json"
        const val AI_RULES_FILENAME = "ai_rules.json"
        const val EQPRO_EXTENSION = ".eqpro"
        private const val HYBRID_OVERRIDE_EMA_ALPHA = 0.25f
        private const val MAX_LEARNED_OVERRIDE_DB = 3.5f
    }

    private val gson: Gson = GsonBuilder().setPrettyPrinting().create()

    @Volatile
    var activeMode: AiControlMode = AiControlMode.MANUAL_CUSTOM
        private set

    private var hearingProfile: HearingProfile = HearingProfile()
    private var aiRules: AiRulesProfile = AiRulesProfile()
    private val manualPresetsById = LinkedHashMap<String, EqProPresetFile>()
    private var activeManualPresetId: String? = null
    private val hybridLearnedOverridesDb = FloatArray(10)
    private var hybridOverrideCount = 0

    @Synchronized
    fun setMode(mode: AiControlMode) {
        activeMode = mode
    }

    @Synchronized
    fun getHearingProfile(): HearingProfile = hearingProfile

    @Synchronized
    fun setHearingProfile(profile: HearingProfile) {
        hearingProfile = profile
        writeAtomic(HEARING_PROFILE_FILENAME, exportHearingProfileJson(profile))
    }

    @Synchronized
    fun getAiRules(): AiRulesProfile = aiRules

    @Synchronized
    fun setAiRules(rules: AiRulesProfile) {
        aiRules = rules.sanitized()
        writeAtomic(AI_RULES_FILENAME, exportAiRulesJson(aiRules))
    }

    @Synchronized
    fun saveManualPreset(preset: EqProPresetFile) {
        val safePreset = preset.copy(lockedAgainstAi = true)
        manualPresetsById[safePreset.id] = safePreset
        activeManualPresetId = safePreset.id
        val safeFileName = sanitizeFileId(safePreset.id) + EQPRO_EXTENSION
        writeAtomic(safeFileName, exportEqProJson(safePreset))
    }

    @Synchronized
    fun getManualPreset(id: String): EqProPresetFile? = manualPresetsById[id]

    @Synchronized
    fun listManualPresets(): List<EqProPresetFile> = manualPresetsById.values.toList()

    /**
     * Resolves the effective output curve while enforcing strict 3-Mode isolation:
     * - MANUAL_CUSTOM: returns manual preset verbatim; AI candidate is strictly ignored.
     * - AUTONOMOUS_AI_AUTOPILOT: uses full AI candidate (never mutates stored manual presets).
     * - HYBRID_GUIDED_AI: clamps AI candidate strictly inside `hearing_profile.json` +
     *   `ai_rules.json` bounds and applies learned hybrid override offsets.
     */
    @Synchronized
    fun resolveEffectiveCurve(
        aiCandidateCurve: BlendedAdaptiveCurve,
        manualPresetId: String? = activeManualPresetId
    ): BlendedAdaptiveCurve {
        return when (activeMode) {
            AiControlMode.MANUAL_CUSTOM -> {
                val manual = manualPresetId?.let { manualPresetsById[it] }
                if (manual != null) {
                    val preset = manual.toEqPreset()
                    BlendedAdaptiveCurve(
                        dominantPresetId = preset.id,
                        bands = preset.bands,
                        bassBoostPercent = preset.bassBoostPercent,
                        virtualizerPercent = preset.virtualizerPercent,
                        subBassPunchPercent = preset.subBassPunchPercent,
                        fidelityEnhancerPercent = preset.fidelityEnhancerPercent,
                        headroomPreampCompensationDb = preset.preampDb,
                        blendSummaryLabel = "Manual • ${preset.name}"
                    )
                } else {
                    aiCandidateCurve.copy(blendSummaryLabel = "Manual Custom")
                }
            }

            AiControlMode.AUTONOMOUS_AI_AUTOPILOT -> {
                aiCandidateCurve
            }

            AiControlMode.HYBRID_GUIDED_AI -> {
                val hearingComp = hearingProfile.computeAverageCompensationDb()
                val rules = aiRules.sanitized()
                val trebleCeiling = if (rules.zeroHarshTreble) {
                    rules.maxTrebleCeilingDb.coerceAtMost(1.2f)
                } else {
                    rules.maxTrebleCeilingDb
                }
                val boundedBands = aiCandidateCurve.bands.mapIndexed { i, band ->
                    var g = band.gainDb + hearingComp[i] + hybridLearnedOverridesDb[i]
                    if (i in 5..6) {
                        g += rules.vocalPriority * 1.2f
                    }
                    if (i in 0..1 && rules.tightBass) {
                        g = g.coerceAtMost(rules.maxBassBoostDb)
                    }
                    if (i >= 7) {
                        g = g.coerceAtMost(trebleCeiling)
                    }
                    band.copy(gainDb = g.coerceIn(DspConstants.MIN_BAND_GAIN_DB, 10.5f)).clamped()
                }
                aiCandidateCurve.copy(
                    bands = boundedBands,
                    blendSummaryLabel = "Hybrid Guided AI • ${aiCandidateCurve.blendSummaryLabel}"
                )
            }
        }
    }

    /**
     * Learns from a manual user override ONLY while in [AiControlMode.HYBRID_GUIDED_AI]
     * and only when `ai_rules.json` allows override learning. Never mutates `*.eqpro` files.
     */
    @Synchronized
    fun recordHybridManualOverride(
        aiSuggestedGainsDb: FloatArray,
        userOverriddenGainsDb: FloatArray
    ): Boolean {
        if (activeMode != AiControlMode.HYBRID_GUIDED_AI || !aiRules.allowOverrideLearning) {
            return false
        }
        val n = minOf(10, aiSuggestedGainsDb.size, userOverriddenGainsDb.size)
        var changed = false
        for (i in 0 until n) {
            val delta = (userOverriddenGainsDb[i] - aiSuggestedGainsDb[i])
                .coerceIn(-MAX_LEARNED_OVERRIDE_DB, MAX_LEARNED_OVERRIDE_DB)
            if (abs(delta) >= 0.1f) {
                changed = true
            }
            hybridLearnedOverridesDb[i] = (
                hybridLearnedOverridesDb[i] * (1f - HYBRID_OVERRIDE_EMA_ALPHA) +
                    delta * HYBRID_OVERRIDE_EMA_ALPHA
                ).coerceIn(-MAX_LEARNED_OVERRIDE_DB, MAX_LEARNED_OVERRIDE_DB)
        }
        if (changed) hybridOverrideCount++
        return changed
    }

    @Synchronized
    fun getHybridLearnedOverrides(): FloatArray = hybridLearnedOverridesDb.copyOf()

    @Synchronized
    fun getHybridOverrideCount(): Int = hybridOverrideCount

    // --- Human-editable JSON Import / Export Codecs ---

    fun exportHearingProfileJson(profile: HearingProfile = hearingProfile): String = gson.toJson(profile)

    fun importHearingProfileJson(json: String): HearingProfile {
        val parsed = gson.fromJson(json, HearingProfile::class.java)
            ?: throw IllegalArgumentException("Invalid hearing_profile.json")
        require(parsed.leftEarThresholdDbHl.size == 10 && parsed.rightEarThresholdDbHl.size == 10) {
            "hearing_profile.json must contain 10 ISO thresholds per ear"
        }
        setHearingProfile(parsed)
        return parsed
    }

    fun exportAiRulesJson(rules: AiRulesProfile = aiRules): String = gson.toJson(rules.sanitized())

    fun importAiRulesJson(json: String): AiRulesProfile {
        val parsed = gson.fromJson(json, AiRulesProfile::class.java)
            ?: throw IllegalArgumentException("Invalid ai_rules.json")
        val safe = parsed.sanitized()
        setAiRules(safe)
        return safe
    }

    fun exportEqProJson(preset: EqProPresetFile): String = gson.toJson(preset)

    fun importEqProJson(json: String): EqProPresetFile {
        val parsed = gson.fromJson(json, EqProPresetFile::class.java)
            ?: throw IllegalArgumentException("Invalid .eqpro preset")
        require(parsed.id.isNotBlank() && parsed.name.isNotBlank()) {
            ".eqpro preset must include non-empty id and name"
        }
        saveManualPreset(parsed)
        return parsed
    }

    @Synchronized
    fun loadFromDisk() {
        val dir = rootDir ?: return
        if (!dir.isDirectory) return
        val hpFile = File(dir, HEARING_PROFILE_FILENAME)
        if (hpFile.isFile) {
            runCatching { importHearingProfileJson(hpFile.readText()) }
        }
        val rulesFile = File(dir, AI_RULES_FILENAME)
        if (rulesFile.isFile) {
            runCatching { importAiRulesJson(rulesFile.readText()) }
        }
        dir.listFiles { f -> f.isFile && f.name.endsWith(EQPRO_EXTENSION) }?.forEach { eqFile ->
            runCatching { importEqProJson(eqFile.readText()) }
        }
    }

    private fun writeAtomic(fileName: String, content: String) {
        val dir = rootDir ?: return
        runCatching {
            if (!dir.exists()) dir.mkdirs()
            val target = File(dir, fileName)
            val tmp = File(dir, "$fileName.tmp")
            tmp.writeText(content)
            if (!tmp.renameTo(target)) {
                target.writeText(content)
                tmp.delete()
            }
        }
    }

    private fun sanitizeFileId(id: String): String =
        id.lowercase().replace(Regex("[^a-z0-9_-]"), "_").ifBlank { "custom_preset" }
}
