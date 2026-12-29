package com.equiliser.dsp.automation

import android.content.Context
import android.content.Intent
import android.net.Uri
import androidx.core.content.pm.ShortcutInfoCompat
import androidx.core.content.pm.ShortcutManagerCompat
import androidx.core.graphics.drawable.IconCompat
import com.equiliser.dsp.MainActivity
import com.equiliser.dsp.R
import com.equiliser.dsp.model.AiControlMode
import com.equiliser.dsp.model.DspConstants
import com.equiliser.dsp.model.EqPreset
import com.equiliser.dsp.model.PersistedDspConfig
import com.equiliser.dsp.preset.BuiltInPresets

/**
 * Validated automation command parsed from Tasker, MacroDroid, Samsung Routines,
 * Home Screen 1-Tap Shortcuts, or `eqpro://action/...` deep links.
 */
sealed interface AutomationCommand {
    data class SetPreset(val presetId: String) : AutomationCommand
    data class SetDspEnabled(val enabled: Boolean) : AutomationCommand
    data class SetGamingFpsMode(val enabled: Boolean, val footstepBoostDb: Float? = null) : AutomationCommand
    data class SetCarMode(val enabled: Boolean) : AutomationCommand
    data class SetBassBoost(val percent: Float) : AutomationCommand
    data class SetVolumeBoost(val boostDb: Float) : AutomationCommand
    data class SetAiMode(val mode: AiControlMode) : AutomationCommand
    data class SetAmbientMixer(
        val enabled: Boolean,
        val rainLevel: Float? = null,
        val brownNoiseLevel: Float? = null,
        val vinylLevel: Float? = null
    ) : AutomationCommand
}

/**
 * Pure JVM-testable parser & validator for Tasker / Samsung Routines intents and `eqpro://action` URIs.
 * Enforces strict action allowlisting and numeric bounds clamping.
 */
object TaskerCommandParser {

    const val ACTION_SET_PRESET = "com.equiliser.dsp.intent.ACTION_SET_PRESET"
    const val ACTION_SET_DSP_ENABLED = "com.equiliser.dsp.intent.ACTION_SET_DSP_ENABLED"
    const val ACTION_SET_GAMING_MODE = "com.equiliser.dsp.intent.ACTION_SET_GAMING_MODE"
    const val ACTION_SET_CAR_MODE = "com.equiliser.dsp.intent.ACTION_SET_CAR_MODE"
    const val ACTION_SET_BASS_BOOST = "com.equiliser.dsp.intent.ACTION_SET_BASS_BOOST"
    const val ACTION_SET_VOLUME_BOOST = "com.equiliser.dsp.intent.ACTION_SET_VOLUME_BOOST"
    const val ACTION_SET_AI_MODE = "com.equiliser.dsp.intent.ACTION_SET_AI_MODE"
    const val ACTION_SET_AMBIENT_MIXER = "com.equiliser.dsp.intent.ACTION_SET_AMBIENT_MIXER"

    const val EXTRA_PRESET_ID = "preset_id"
    const val EXTRA_PRESET_NAME = "preset_name"
    const val EXTRA_ENABLED = "enabled"
    const val EXTRA_FOOTSTEP_BOOST_DB = "footstep_boost_db"
    const val EXTRA_PERCENT = "percent"
    const val EXTRA_BOOST_DB = "boost_db"
    const val EXTRA_AI_MODE = "mode"
    const val EXTRA_RAIN_LEVEL = "rain"
    const val EXTRA_BROWN_LEVEL = "brown"
    const val EXTRA_VINYL_LEVEL = "vinyl"

    val ALLOWED_ACTIONS: Set<String> = setOf(
        ACTION_SET_PRESET,
        ACTION_SET_DSP_ENABLED,
        ACTION_SET_GAMING_MODE,
        ACTION_SET_CAR_MODE,
        ACTION_SET_BASS_BOOST,
        ACTION_SET_VOLUME_BOOST,
        ACTION_SET_AI_MODE,
        ACTION_SET_AMBIENT_MIXER
    )

    fun parseFromRawExtras(
        action: String?,
        extras: Map<String, Any?>,
        customPresets: List<EqPreset> = emptyList()
    ): Result<AutomationCommand> {
        val cleanAction = action?.trim() ?: return Result.failure(IllegalArgumentException("Missing intent action"))
        if (cleanAction !in ALLOWED_ACTIONS) {
            return Result.failure(IllegalArgumentException("Unsupported automation action: $cleanAction"))
        }

        return when (cleanAction) {
            ACTION_SET_PRESET -> {
                val rawId = extras[EXTRA_PRESET_ID]?.toString()?.trim()?.takeIf { it.isNotEmpty() }
                val rawName = extras[EXTRA_PRESET_NAME]?.toString()?.trim()?.takeIf { it.isNotEmpty() }
                val resolved = resolvePresetId(rawId, rawName, customPresets)
                    ?: return Result.failure(IllegalArgumentException("Preset not found for id='$rawId' name='$rawName'"))
                Result.success(AutomationCommand.SetPreset(resolved))
            }

            ACTION_SET_DSP_ENABLED -> {
                val enabled = parseBoolean(extras[EXTRA_ENABLED])
                    ?: return Result.failure(IllegalArgumentException("Missing boolean extra '$EXTRA_ENABLED'"))
                Result.success(AutomationCommand.SetDspEnabled(enabled))
            }

            ACTION_SET_GAMING_MODE -> {
                val enabled = parseBoolean(extras[EXTRA_ENABLED]) ?: true
                val boost = parseFloat(extras[EXTRA_FOOTSTEP_BOOST_DB])?.coerceIn(0f, 6.5f)
                Result.success(AutomationCommand.SetGamingFpsMode(enabled, boost))
            }

            ACTION_SET_CAR_MODE -> {
                val enabled = parseBoolean(extras[EXTRA_ENABLED]) ?: true
                Result.success(AutomationCommand.SetCarMode(enabled))
            }

            ACTION_SET_BASS_BOOST -> {
                val pct = parseFloat(extras[EXTRA_PERCENT])
                    ?: return Result.failure(IllegalArgumentException("Missing numeric extra '$EXTRA_PERCENT'"))
                Result.success(AutomationCommand.SetBassBoost(pct.coerceIn(0f, 100f)))
            }

            ACTION_SET_VOLUME_BOOST -> {
                val db = parseFloat(extras[EXTRA_BOOST_DB])
                    ?: return Result.failure(IllegalArgumentException("Missing numeric extra '$EXTRA_BOOST_DB'"))
                Result.success(AutomationCommand.SetVolumeBoost(db.coerceIn(0f, DspConstants.MAX_VOLUME_BOOST_DB)))
            }

            ACTION_SET_AI_MODE -> {
                val rawMode = extras[EXTRA_AI_MODE]?.toString()?.trim()?.uppercase()
                    ?: return Result.failure(IllegalArgumentException("Missing extra '$EXTRA_AI_MODE'"))
                val mode = when (rawMode) {
                    "AUTOPILOT", "AUTO", "AI", "AUTONOMOUS_AI_AUTOPILOT" -> AiControlMode.AUTONOMOUS_AI_AUTOPILOT
                    "HYBRID", "GUIDED", "HYBRID_GUIDED_AI" -> AiControlMode.HYBRID_GUIDED_AI
                    "MANUAL", "OFF", "MANUAL_CUSTOM" -> AiControlMode.MANUAL_CUSTOM
                    else -> return Result.failure(IllegalArgumentException("Invalid AI mode: $rawMode"))
                }
                Result.success(AutomationCommand.SetAiMode(mode))
            }

            ACTION_SET_AMBIENT_MIXER -> {
                val enabled = parseBoolean(extras[EXTRA_ENABLED]) ?: true
                val rain = parseFloat(extras[EXTRA_RAIN_LEVEL])?.coerceIn(0f, 1f)
                val brown = parseFloat(extras[EXTRA_BROWN_LEVEL])?.coerceIn(0f, 1f)
                val vinyl = parseFloat(extras[EXTRA_VINYL_LEVEL])?.coerceIn(0f, 1f)
                Result.success(AutomationCommand.SetAmbientMixer(enabled, rain, brown, vinyl))
            }

            else -> Result.failure(IllegalArgumentException("Unhandled action: $cleanAction"))
        }
    }

    /**
     * Parses `eqpro://action/<command>?<params>` deep links for Samsung Modes & Routines
     * and pinned Home Screen 1-Tap Preset Shortcuts.
     */
    fun parseDeepLinkUriString(
        rawUri: String,
        customPresets: List<EqPreset> = emptyList()
    ): Result<AutomationCommand> {
        val trimmed = rawUri.trim().substringBefore('#')
        if (!trimmed.startsWith("eqpro://action/", ignoreCase = true)) {
            return Result.failure(IllegalArgumentException("Not an eqpro://action/ URI"))
        }
        val afterPrefix = trimmed.substring("eqpro://action/".length)
        val qIdx = afterPrefix.indexOf('?')
        val pathSegment = (if (qIdx >= 0) afterPrefix.substring(0, qIdx) else afterPrefix)
            .trim()
            .trimEnd('/')
            .lowercase()
        val queryString = if (qIdx >= 0) afterPrefix.substring(qIdx + 1) else ""
        val params = LinkedHashMap<String, Any?>()
        if (queryString.isNotBlank()) {
            for (pair in queryString.split('&')) {
                val eqIdx = pair.indexOf('=')
                if (eqIdx > 0) {
                    val rawKey = pair.substring(0, eqIdx).trim()
                    val rawVal = pair.substring(eqIdx + 1)
                    val k = try {
                        java.net.URLDecoder.decode(rawKey, "UTF-8")
                    } catch (iae: IllegalArgumentException) {
                        return Result.failure(IllegalArgumentException("Malformed URL-encoded key '$rawKey'", iae))
                    }
                    val v = try {
                        java.net.URLDecoder.decode(rawVal, "UTF-8")
                    } catch (iae: IllegalArgumentException) {
                        return Result.failure(IllegalArgumentException("Malformed URL-encoded value for '$k'", iae))
                    }
                    params[k] = v
                }
            }
        }
        // Normalize common shorthand alias for preset deep links
        if (!params.containsKey(EXTRA_PRESET_ID) && params.containsKey("id")) {
            params[EXTRA_PRESET_ID] = params["id"]
        }
        val mappedAction = when (pathSegment) {
            "preset" -> ACTION_SET_PRESET
            "dsp", "power" -> ACTION_SET_DSP_ENABLED
            "gaming", "fps" -> ACTION_SET_GAMING_MODE
            "car" -> ACTION_SET_CAR_MODE
            "bass" -> ACTION_SET_BASS_BOOST
            "boost" -> ACTION_SET_VOLUME_BOOST
            "ai" -> ACTION_SET_AI_MODE
            "ambient" -> ACTION_SET_AMBIENT_MIXER
            else -> return Result.failure(IllegalArgumentException("Unknown eqpro://action/$pathSegment"))
        }
        return parseFromRawExtras(mappedAction, params, customPresets)
    }

    fun parseAndroidIntent(
        intent: Intent?,
        customPresets: List<EqPreset> = emptyList()
    ): Result<AutomationCommand> {
        if (intent == null) return Result.failure(IllegalArgumentException("Null intent"))
        val dataStr = intent.dataString
        if (!dataStr.isNullOrBlank() && dataStr.startsWith("eqpro://action/", ignoreCase = true)) {
            return parseDeepLinkUriString(dataStr, customPresets)
        }
        val bundle = intent.extras
        val map = LinkedHashMap<String, Any?>()
        if (bundle != null) {
            @Suppress("DEPRECATION")
            for (k in bundle.keySet()) {
                map[k] = bundle.get(k)
            }
        }
        return parseFromRawExtras(intent.action, map, customPresets)
    }

    private fun resolvePresetId(rawId: String?, rawName: String?, customPresets: List<EqPreset>): String? {
        if (rawId != null) {
            val canonical = BuiltInPresets.resolveCanonicalId(rawId)
            if (BuiltInPresets.findById(canonical) != null) return canonical
            customPresets.firstOrNull { it.id.equals(rawId, ignoreCase = true) }?.let { return it.id }
        }
        if (rawName != null) {
            val all = BuiltInPresets.ALL + customPresets
            all.firstOrNull { it.name.equals(rawName, ignoreCase = true) }?.let { return it.id }
            all.firstOrNull { it.name.contains(rawName, ignoreCase = true) }?.let { return it.id }
        }
        return null
    }

    private fun parseBoolean(raw: Any?): Boolean? = when (raw) {
        is Boolean -> raw
        is Number -> raw.toInt() != 0
        is String -> when (raw.trim().lowercase()) {
            "true", "1", "on", "yes", "enable", "enabled" -> true
            "false", "0", "off", "no", "disable", "disabled" -> false
            else -> null
        }
        else -> null
    }

    private fun parseFloat(raw: Any?): Float? = when (raw) {
        is Float -> if (raw.isFinite()) raw else null
        is Double -> if (raw.isFinite()) raw.toFloat() else null
        is Number -> raw.toFloat()
        is String -> raw.trim().toFloatOrNull()?.takeIf { it.isFinite() }
        else -> null
    }
}

/**
 * Publishes Android dynamic shortcuts and creates 1-Tap Pinned Home Screen Preset Shortcuts.
 */
object HomeShortcutController {

    fun syncDynamicShortcuts(context: Context, config: PersistedDspConfig) {
        runCatching {
            val allPresets = BuiltInPresets.ALL + config.customPresets
            val favorites = config.favoritePresetIds
                .mapNotNull { id -> allPresets.firstOrNull { it.id == id } }
                .take(2)

            val shortcuts = ArrayList<ShortcutInfoCompat>()
            favorites.forEach { preset ->
                shortcuts.add(buildPresetShortcut(context, preset))
            }
            shortcuts.add(
                ShortcutInfoCompat.Builder(context, "mode_gaming_fps")
                    .setShortLabel("Gaming FPS")
                    .setLongLabel("Toggle BGMI / CODM Footstep Boost")
                    .setIcon(IconCompat.createWithResource(context, R.drawable.ic_equalizer_notif))
                    .setIntent(
                        Intent(Intent.ACTION_VIEW, Uri.parse("eqpro://action/gaming?enabled=true"), context, MainActivity::class.java)
                            .addFlags(Intent.FLAG_ACTIVITY_SINGLE_TOP or Intent.FLAG_ACTIVITY_CLEAR_TOP)
                    )
                    .build()
            )
            shortcuts.add(
                ShortcutInfoCompat.Builder(context, "mode_car_audio")
                    .setShortLabel("Car Mode")
                    .setLongLabel("Activate Car / Road-Noise Mode")
                    .setIcon(IconCompat.createWithResource(context, R.drawable.ic_equalizer_notif))
                    .setIntent(
                        Intent(Intent.ACTION_VIEW, Uri.parse("eqpro://action/car?enabled=true"), context, MainActivity::class.java)
                            .addFlags(Intent.FLAG_ACTIVITY_SINGLE_TOP or Intent.FLAG_ACTIVITY_CLEAR_TOP)
                    )
                    .build()
            )
            ShortcutManagerCompat.setDynamicShortcuts(context, shortcuts)
        }
    }

    fun requestPinPresetShortcut(context: Context, preset: EqPreset): Boolean {
        return runCatching {
            if (!ShortcutManagerCompat.isRequestPinShortcutSupported(context)) {
                return@runCatching false
            }
            val info = buildPresetShortcut(context, preset)
            ShortcutManagerCompat.requestPinShortcut(context, info, null)
        }.getOrDefault(false)
    }

    private fun buildPresetShortcut(context: Context, preset: EqPreset): ShortcutInfoCompat {
        val safeShort = preset.name.trim().take(18).ifEmpty { "EQ Preset" }
        val encodedId = java.net.URLEncoder.encode(preset.id, "UTF-8")
        val uri = Uri.parse("eqpro://action/preset?preset_id=$encodedId")
        val launchIntent = Intent(Intent.ACTION_VIEW, uri, context, MainActivity::class.java).apply {
            addFlags(Intent.FLAG_ACTIVITY_SINGLE_TOP or Intent.FLAG_ACTIVITY_CLEAR_TOP)
        }
        return ShortcutInfoCompat.Builder(context, "preset_${preset.id}")
            .setShortLabel(safeShort)
            .setLongLabel("Apply $safeShort EQ")
            .setIcon(IconCompat.createWithResource(context, R.drawable.ic_equalizer_notif))
            .setIntent(launchIntent)
            .build()
    }
}
