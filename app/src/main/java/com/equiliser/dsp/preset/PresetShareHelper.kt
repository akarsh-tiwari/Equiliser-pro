package com.equiliser.dsp.preset

import android.content.ClipData
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.util.Base64
import androidx.core.content.FileProvider
import com.equiliser.dsp.model.DspConstants
import com.equiliser.dsp.model.EqBandConfig
import com.equiliser.dsp.model.EqPreset
import com.equiliser.dsp.model.EqStageMode
import com.equiliser.dsp.model.EquiliserPresetSharePayload
import com.equiliser.dsp.model.PersistedDspConfig
import com.google.gson.Gson
import com.google.gson.GsonBuilder
import com.google.gson.JsonParser
import java.io.File
import java.nio.charset.StandardCharsets
import java.util.Locale
import java.util.UUID

sealed interface IncomingImportPayload {
    data class SinglePreset(val preset: EqPreset) : IncomingImportPayload
    data class FullBackup(val rawJson: String) : IncomingImportPayload
}

object PresetShareHelper {

    private val compactGson: Gson = Gson()
    private val prettyGson: Gson = GsonBuilder().setPrettyPrinting().create()

    private val deepLinkRegex = Regex("""eqpro://preset\?data=([A-Za-z0-9_-]+=*)""")
    private val codePrefixRegex = Regex("""EQPRO1:([A-Za-z0-9_-]+=*)""")

    fun encodeToEqProJson(preset: EqPreset): String {
        val payload = EquiliserPresetSharePayload(
            format = "equiliser_pro_preset",
            version = 1,
            exportedAtEpochMs = System.currentTimeMillis(),
            preset = preset.copy(isBuiltIn = false)
        )
        return prettyGson.toJson(payload)
    }

    fun encodeToDeepLink(preset: EqPreset): String {
        val payload = EquiliserPresetSharePayload(
            format = "equiliser_pro_preset",
            version = 1,
            exportedAtEpochMs = System.currentTimeMillis(),
            preset = preset.copy(isBuiltIn = false)
        )
        val rawBytes = compactGson.toJson(payload).toByteArray(StandardCharsets.UTF_8)
        val b64 = Base64.encodeToString(
            rawBytes,
            Base64.URL_SAFE or Base64.NO_WRAP or Base64.NO_PADDING
        )
        return "eqpro://preset?data=$b64"
    }

    fun sanitizeFileName(name: String, extension: String = ".eqpro"): String {
        val cleaned = name.trim()
            .replace(Regex("""[^A-Za-z0-9._ -]"""), "")
            .replace(Regex("""\s+"""), "_")
            .take(48)
            .ifBlank { "Equiliser_Preset" }
        return if (cleaned.endsWith(extension, ignoreCase = true)) cleaned else "$cleaned$extension"
    }

    fun writeEqProTempFile(context: Context, preset: EqPreset): Uri {
        val dir = File(context.cacheDir, "shared_presets").apply { mkdirs() }
        // Clean up files older than 24h so cache stays tiny
        val cutoff = System.currentTimeMillis() - 86_400_000L
        dir.listFiles()?.forEach { f ->
            if (f.lastModified() < cutoff) runCatching { f.delete() }
        }
        val outFile = File(dir, sanitizeFileName(preset.name, ".eqpro"))
        outFile.writeText(encodeToEqProJson(preset), StandardCharsets.UTF_8)
        return FileProvider.getUriForFile(
            context,
            "${context.packageName}.fileprovider",
            outFile
        )
    }

    fun shareEqProFile(context: Context, preset: EqPreset): Result<Unit> {
        return runCatching {
            val fileUri = writeEqProTempFile(context, preset)
            val deepLink = encodeToDeepLink(preset)
            val summary = String.format(
                Locale.US,
                "Equiliser Pro Preset: %s (Bass %.0f%% • Virt %.0f%% • Preamp %+.1f dB)\n\nImport link / code:\n%s",
                preset.name,
                preset.bassBoostPercent,
                preset.virtualizerPercent,
                preset.preampDb,
                deepLink
            )
            val sendIntent = Intent(Intent.ACTION_SEND).apply {
                type = "application/octet-stream"
                putExtra(Intent.EXTRA_STREAM, fileUri)
                putExtra(Intent.EXTRA_SUBJECT, "Equiliser Pro Preset — ${preset.name}")
                putExtra(Intent.EXTRA_TEXT, summary)
                clipData = ClipData.newRawUri(preset.name, fileUri)
                addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
            }
            val chooser = Intent.createChooser(sendIntent, "Share '${preset.name}' (.eqpro)").apply {
                addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            }
            context.startActivity(chooser)
        }
    }

    fun sharePresetDeepLinkText(context: Context, preset: EqPreset): Result<Unit> {
        return runCatching {
            val deepLink = encodeToDeepLink(preset)
            val graphicEq = AutoEqParser.exportGraphicEqText(preset).trim()
            val message = buildString {
                appendLine("Equiliser Pro Preset: ${preset.name}")
                appendLine(
                    String.format(
                        Locale.US,
                        "Bass: %.0f%% | Virtualizer: %.0f%% | Preamp: %+.1f dB",
                        preset.bassBoostPercent,
                        preset.virtualizerPercent,
                        preset.preampDb
                    )
                )
                appendLine(graphicEq)
                appendLine()
                append("Tap or paste into Equiliser Pro: $deepLink")
            }
            val sendIntent = Intent(Intent.ACTION_SEND).apply {
                type = "text/plain"
                putExtra(Intent.EXTRA_SUBJECT, "Equiliser Pro Preset — ${preset.name}")
                putExtra(Intent.EXTRA_TEXT, message)
            }
            val chooser = Intent.createChooser(sendIntent, "Share Preset Code").apply {
                addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            }
            context.startActivity(chooser)
        }
    }

    fun shareFullBackupFile(context: Context, backupJson: String): Result<Unit> {
        return runCatching {
            val dir = File(context.cacheDir, "shared_backups").apply { mkdirs() }
            val outFile = File(dir, "equiliser_pro_full_backup.json")
            outFile.writeText(backupJson, StandardCharsets.UTF_8)
            val uri = FileProvider.getUriForFile(
                context,
                "${context.packageName}.fileprovider",
                outFile
            )
            val sendIntent = Intent(Intent.ACTION_SEND).apply {
                type = "application/json"
                putExtra(Intent.EXTRA_STREAM, uri)
                putExtra(Intent.EXTRA_SUBJECT, "Equiliser Pro Full Backup")
                clipData = ClipData.newRawUri("Equiliser Pro Backup", uri)
                addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
            }
            val chooser = Intent.createChooser(sendIntent, "Share Full Backup JSON").apply {
                addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            }
            context.startActivity(chooser)
        }
    }

    fun parseIncomingPayload(rawInput: String, nameHint: String = "Imported Preset"): Result<IncomingImportPayload> {
        val trimmed = rawInput.trim()
        if (trimmed.isEmpty()) {
            return Result.failure(IllegalArgumentException("Empty preset file or share code"))
        }

        // 0. Check for compact QR .eqpro v2 share code (`EQQR2:<deflated_b64url>.<crc32>`)
        val qrMatch = Regex("""EQQR2:[A-Za-z0-9_-]+\.[0-9a-fA-F]{8}""").find(trimmed)?.value
        if (qrMatch != null) {
            return com.equiliser.dsp.ecosystem.QrEqProCodec.decodeQrStringToPreset(qrMatch).map { preset ->
                IncomingImportPayload.SinglePreset(sanitizeImportedPreset(preset, nameHint))
            }
        }

        // 1. Check for eqpro://preset?data=... deep-link or EQPRO1:... share code
        val encodedB64 = deepLinkRegex.find(trimmed)?.groupValues?.getOrNull(1)
            ?: codePrefixRegex.find(trimmed)?.groupValues?.getOrNull(1)
            ?: run {
                if (!trimmed.startsWith("{") && !trimmed.contains(" ") && trimmed.length > 32) {
                    trimmed
                } else {
                    null
                }
            }

        if (encodedB64 != null) {
            val decodedJson = runCatching {
                val bytes = Base64.decode(encodedB64, Base64.URL_SAFE)
                String(bytes, StandardCharsets.UTF_8)
            }.getOrNull()
            if (!decodedJson.isNullOrBlank() && decodedJson.trimStart().startsWith("{")) {
                return parseJsonPayload(decodedJson, nameHint)
            }
        }

        // 2. Check if JSON (.eqpro single preset, direct EqPreset JSON, or full backup JSON)
        if (trimmed.startsWith("{")) {
            return parseJsonPayload(trimmed, nameHint)
        }

        // 3. Fallback to AutoEQ GraphicEQ / Parametric APO .txt format
        return AutoEqParser.parseAutoEqText(trimmed, nameHint).map { preset ->
            IncomingImportPayload.SinglePreset(sanitizeImportedPreset(preset, nameHint))
        }
    }

    private fun parseJsonPayload(jsonText: String, nameHint: String): Result<IncomingImportPayload> {
        return runCatching {
            val root = JsonParser.parseString(jsonText).asJsonObject
            when {
                root.has("preset") && root.get("preset").isJsonObject -> {
                    val wrapper = compactGson.fromJson(jsonText, EquiliserPresetSharePayload::class.java)
                    IncomingImportPayload.SinglePreset(sanitizeImportedPreset(wrapper.preset, nameHint))
                }
                root.has("customPresets") || root.has("currentConfig") || root.has("bluetoothBindings") || root.has("perAppProfiles") -> {
                    IncomingImportPayload.FullBackup(jsonText)
                }
                root.has("bands") -> {
                    val direct = compactGson.fromJson(jsonText, EqPreset::class.java)
                    IncomingImportPayload.SinglePreset(sanitizeImportedPreset(direct, nameHint))
                }
                else -> throw IllegalArgumentException("Unrecognized .eqpro or backup JSON schema")
            }
        }
    }

    @Suppress("SENSELESS_COMPARISON")
    fun sanitizeImportedPreset(raw: EqPreset?, fallbackName: String = "Imported Preset"): EqPreset {
        if (raw == null) {
            throw IllegalArgumentException("Preset payload is empty")
        }
        val cleanName = (raw.name ?: "").trim()
            .removeSuffix(".eqpro")
            .removeSuffix(".json")
            .ifBlank {
                fallbackName.removeSuffix(".eqpro").removeSuffix(".json").ifBlank { "Imported Preset" }
            }
        val rawBands = raw.bands
        val cleanBands = if (rawBands != null && rawBands.size == 10) {
            DspConstants.ISO_FREQUENCIES.mapIndexed { idx, hz ->
                val b = rawBands[idx]
                EqBandConfig(
                    index = idx,
                    frequencyHz = hz,
                    gainDb = b.gainDb,
                    qFactor = if (b.qFactor <= 0.1f) DspConstants.DEFAULT_Q_FACTOR else b.qFactor,
                    enabled = true
                ).clamped()
            }
        } else {
            PersistedDspConfig.defaultFlatBands()
        }
        val cleanSub = (raw.subtitle ?: "").trim().ifBlank {
            "Imported .eqpro 10-band custom DSP profile"
        }
        return EqPreset(
            id = "custom_" + UUID.randomUUID().toString().take(8),
            name = cleanName,
            subtitle = cleanSub,
            category = "Custom",
            isBuiltIn = false,
            bands = cleanBands,
            preampDb = raw.preampDb.coerceIn(DspConstants.MIN_PREAMP_DB, DspConstants.MAX_PREAMP_DB),
            autoPreamp = raw.autoPreamp,
            bassBoostPercent = raw.bassBoostPercent.coerceIn(0f, 100f),
            virtualizerPercent = raw.virtualizerPercent.coerceIn(0f, 100f),
            orbit3dEnabled = raw.orbit3dEnabled,
            orbit3dSpeedHz = if (raw.orbit3dSpeedHz <= 0.01f) 0.14f else raw.orbit3dSpeedHz.coerceIn(0.05f, 0.50f),
            orbit3dDepthPercent = if (raw.orbit3dDepthPercent <= 1f) 80f else raw.orbit3dDepthPercent.coerceIn(15f, 100f),
            stereoBalance = raw.stereoBalance.coerceIn(-100f, 100f),
            binaural3dEnabled = raw.binaural3dEnabled,
            binauralRoomSizePercent = raw.binauralRoomSizePercent.coerceIn(0f, 100f),
            binauralSurroundIntensityPercent = raw.binauralSurroundIntensityPercent.coerceIn(0f, 100f),
            subBassPunchPercent = raw.subBassPunchPercent.coerceIn(0f, 100f),
            fidelityEnhancerPercent = raw.fidelityEnhancerPercent.coerceIn(0f, 100f),
            nightModeEnabled = raw.nightModeEnabled,
            mbcEnabled = raw.mbcEnabled,
            volumeBoostDb = raw.volumeBoostDb.coerceIn(0f, DspConstants.MAX_VOLUME_BOOST_DB),
            highPassHz = raw.highPassHz.coerceIn(0f, 200f),
            limiterEnabled = raw.limiterEnabled,
            stageMode = raw.stageMode ?: EqStageMode.DUAL_PRE_POST
        )
    }
}
