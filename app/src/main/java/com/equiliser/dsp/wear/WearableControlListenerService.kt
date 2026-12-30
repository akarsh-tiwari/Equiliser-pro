package com.equiliser.dsp.wear

import com.equiliser.dsp.EquiliserApp
import com.equiliser.dsp.crash.CrashReporter
import com.equiliser.dsp.preset.BuiltInPresets
import com.google.android.gms.wearable.MessageEvent
import com.google.android.gms.wearable.Wearable
import com.google.android.gms.wearable.WearableListenerService
import com.google.gson.JsonObject
import kotlinx.coroutines.CoroutineExceptionHandler
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.launch

/**
 * Lightweight Wear OS Data Layer listener supporting remote watch commands:
 * - `/eq/toggle` : toggles DSP ON/OFF (or accepts explicit `"on"` / `"off"` payload)
 * - `/eq/preset` : selects a preset by ID/name or cycles pinned favorites when payload is `"next"`
 */
class WearableControlListenerService : WearableListenerService() {

    companion object {
        const val PATH_EQ_TOGGLE = "/eq/toggle"
        const val PATH_EQ_PRESET = "/eq/preset"
        const val PATH_EQ_STATUS = "/eq/status"
    }

    private val wearScope = CoroutineScope(
        SupervisorJob() + Dispatchers.Default + CoroutineExceptionHandler { _, err ->
            CrashReporter.recordNonFatal(applicationContext, "WearableListener", err)
        }
    )

    override fun onMessageReceived(messageEvent: MessageEvent) {
        val app = applicationContext as? EquiliserApp ?: return
        val payload = runCatching {
            String(messageEvent.data ?: ByteArray(0), Charsets.UTF_8).trim()
        }.getOrDefault("")

        when (messageEvent.path) {
            PATH_EQ_TOGGLE -> {
                wearScope.launch {
                    val cfg = runCatching { app.repository.awaitLoadedConfig() }
                        .getOrDefault(app.repository.configFlow.value)
                    val target = when (payload.lowercase()) {
                        "on", "true", "1" -> true
                        "off", "false", "0" -> false
                        else -> !cfg.dspEnabled
                    }
                    app.setDspEnabledFromExternalControl(target, fromBackgroundReceiver = true)
                    sendStatusAck(messageEvent.sourceNodeId, app)
                }
            }

            PATH_EQ_PRESET -> {
                wearScope.launch {
                    val cfg = runCatching { app.repository.awaitLoadedConfig() }
                        .getOrDefault(app.repository.configFlow.value)
                    if (payload.isBlank() || payload.equals("next", ignoreCase = true)) {
                        val favorites = app.repository.resolveFavoritePresets(cfg, fallbackIfEmpty = true)
                        if (favorites.isNotEmpty()) {
                            val idx = favorites.indexOfFirst { it.id == cfg.activePresetId }
                            val nextPreset = favorites[(idx + 1).mod(favorites.size)]
                            app.selectPresetFromExternalControl(nextPreset.id, fromBackgroundReceiver = true)
                        }
                    } else {
                        val allPresets = BuiltInPresets.ALL + cfg.customPresets
                        val resolved = app.repository.findPreset(payload, cfg.customPresets)
                            ?: allPresets.firstOrNull {
                                it.name.equals(payload, ignoreCase = true) ||
                                    it.name.contains(payload, ignoreCase = true)
                            }
                        if (resolved != null) {
                            app.selectPresetFromExternalControl(resolved.id, fromBackgroundReceiver = true)
                        }
                    }
                    sendStatusAck(messageEvent.sourceNodeId, app)
                }
            }
        }
    }

    private fun sendStatusAck(nodeId: String, app: EquiliserApp) {
        runCatching {
            val cfg = app.repository.configFlow.value
            val presetName = app.repository.findPreset(cfg.activePresetId, cfg.customPresets)?.name
                ?: cfg.activePresetId
            val statusObj = JsonObject().apply {
                addProperty("dspEnabled", cfg.dspEnabled)
                addProperty("presetId", cfg.activePresetId)
                addProperty("presetName", presetName)
            }
            Wearable.getMessageClient(this)
                .sendMessage(nodeId, PATH_EQ_STATUS, statusObj.toString().toByteArray(Charsets.UTF_8))
        }
    }

    override fun onDestroy() {
        wearScope.cancel()
        super.onDestroy()
    }
}
