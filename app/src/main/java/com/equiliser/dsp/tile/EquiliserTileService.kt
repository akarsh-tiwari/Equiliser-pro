package com.equiliser.dsp.tile

import android.content.ComponentName
import android.content.Context
import android.graphics.drawable.Icon
import android.os.Build
import android.service.quicksettings.Tile
import android.service.quicksettings.TileService
import com.equiliser.dsp.EquiliserApp
import com.equiliser.dsp.R
import com.equiliser.dsp.model.PersistedDspConfig
import com.equiliser.dsp.model.QuickTileTapMode
import com.equiliser.dsp.preset.BuiltInPresets
import kotlinx.coroutines.CoroutineExceptionHandler
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.launch

/**
 * Notification-shade Quick Settings Tile (`EquiliserTileService`):
 * Single tap toggles Equiliser Pro ON/OFF and cycles through pinned favorite presets
 * without opening the app. Long-press opens MainActivity (`QS_TILE_PREFERENCES`).
 */
class EquiliserTileService : TileService() {

    companion object {
        fun requestTileSync(context: Context) {
            runCatching {
                requestListeningState(
                    context.applicationContext,
                    ComponentName(context.applicationContext, EquiliserTileService::class.java)
                )
            }
        }
    }

    private val tileScope = CoroutineScope(
        SupervisorJob() + Dispatchers.Main.immediate + CoroutineExceptionHandler { _, _ -> }
    )
    private var collectJob: Job? = null

    override fun onStartListening() {
        super.onStartListening()
        val app = application as? EquiliserApp ?: return
        syncTileUi(app, app.repository.configFlow.value)
        collectJob?.cancel()
        collectJob = tileScope.launch {
            app.repository.configFlow.collect { cfg ->
                syncTileUi(app, cfg)
            }
        }
    }

    override fun onStopListening() {
        collectJob?.cancel()
        collectJob = null
        super.onStopListening()
    }

    override fun onClick() {
        super.onClick()
        val app = application as? EquiliserApp ?: return
        tileScope.launch {
            app.handleQuickSettingsTileTap()
            syncTileUi(app, app.repository.configFlow.value)
        }
    }

    override fun onDestroy() {
        collectJob?.cancel()
        tileScope.cancel()
        super.onDestroy()
    }

    private fun syncTileUi(app: EquiliserApp, cfg: PersistedDspConfig) {
        val tile = qsTile ?: return
        val favorites = app.repository.resolveFavoritePresets(cfg, fallbackIfEmpty = true)
        val activePreset = app.repository.findPreset(cfg.activePresetId, cfg.customPresets)
        val shortActive = activePreset?.let { BuiltInPresets.shortDisplayName(it, maxChars = 16) } ?: "Custom EQ"
        val favIndex = favorites.indexOfFirst { it.id == cfg.activePresetId }

        tile.icon = Icon.createWithResource(this, R.drawable.ic_equalizer_notif)
        tile.state = if (cfg.dspEnabled) Tile.STATE_ACTIVE else Tile.STATE_INACTIVE

        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            tile.label = getString(R.string.qs_tile_label)
            tile.subtitle = when {
                !cfg.dspEnabled -> {
                    val nextFav = favorites.firstOrNull()?.let { BuiltInPresets.shortDisplayName(it, maxChars = 12) }
                    if (cfg.quickTileTapMode == QuickTileTapMode.CYCLE_FAVORITES_AND_OFF && nextFav != null) {
                        "Off • Tap: $nextFav"
                    } else {
                        "Off"
                    }
                }
                favIndex >= 0 && favorites.size > 1 && cfg.quickTileTapMode == QuickTileTapMode.CYCLE_FAVORITES_AND_OFF -> {
                    "$shortActive (${favIndex + 1}/${favorites.size})"
                }
                else -> shortActive
            }
        } else {
            tile.label = if (cfg.dspEnabled) "EQ: $shortActive" else getString(R.string.qs_tile_label)
        }

        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
            tile.stateDescription = if (cfg.dspEnabled) shortActive else "Bypassed"
        }

        runCatching { tile.updateTile() }
    }
}
