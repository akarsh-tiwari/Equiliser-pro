package com.equiliser.dsp.audio.dsp.eq

import com.equiliser.dsp.audio.BiquadMath
import com.equiliser.dsp.model.DspConstants
import com.equiliser.dsp.model.EqBandConfig
import com.equiliser.dsp.model.OutputDeviceProfile
import com.equiliser.dsp.model.PersistedDspConfig
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlin.math.PI
import kotlin.math.cos

enum class ConsoleSlot(val label: String) {
    A("A"),
    B("B"),
    C("C"),
    D("D")
}

data class EqUndoState(
    val bands: List<EqBandConfig>,
    val preampDb: Float
)

data class ConsoleSnapshot(
    val slot: ConsoleSlot,
    val label: String = "Slot ${slot.label}",
    val bands: List<EqBandConfig> = PersistedDspConfig.defaultFlatBands(),
    val preampDb: Float = 0.0f,
    val bassBoostPercent: Float = 0.0f,
    val virtualizerPercent: Float = 0.0f,
    val isPopulated: Boolean = false
)

data class StudioEqConsoleState(
    val isParametricMode: Boolean = true,
    val lockedBandIndices: Set<Int> = emptySet(),
    val canUndo: Boolean = false,
    val canRedo: Boolean = false,
    val undoDepth: Int = 0,
    val redoDepth: Int = 0,
    val activeSlot: ConsoleSlot = ConsoleSlot.A,
    val slots: Map<ConsoleSlot, ConsoleSnapshot> = ConsoleSlot.entries.associateWith {
        ConsoleSnapshot(slot = it, isPopulated = it == ConsoleSlot.A)
    },
    val crossfadeDurationMs: Long = 600L,
    val isCrossfading: Boolean = false,
    val isHoldBypassActive: Boolean = false
)

data class EqStageSynthesisResult(
    val preGains: FloatArray,
    val postGains: FloatArray,
    val effectivePreampDb: Float
)

object EqStageProcessor {
    fun synthesizeStageWithSpeakerGuard(
        preCenters: FloatArray,
        postCenters: FloatArray,
        config: PersistedDspConfig,
        outputProfile: OutputDeviceProfile,
        isCallVoice: Boolean,
        safeBoostDb: Float,
        boostInputDb: Float,
        sleepFadeAttenuationDb: Float
    ): EqStageSynthesisResult {
        val activeBands = config.effectiveEqBands()
        val (rawPreGains, postGains) = BiquadMath.synthesizeStageGains(
            preCenters = preCenters,
            postCenters = postCenters,
            bands = activeBands,
            bassBoostPercent = config.bassBoostPercent,
            stageMode = config.stageMode,
            autoEqProfileId = config.autoEqProfileId,
            subBassPunchPercent = config.subBassPunchPercent,
            fidelityEnhancerPercent = config.fidelityEnhancerPercent,
            nightModeEnabled = config.nightModeEnabled,
            karaokeVocalRemoverEnabled = config.karaokeVocalRemoverEnabled && !isCallVoice,
            karaokeStrengthPercent = config.karaokeStrengthPercent,
            highPassHz = config.speakerHighPassHz
        )

        val preGains = if (!isCallVoice && safeBoostDb > 0.5f && outputProfile == OutputDeviceProfile.SPEAKER) {
            val subCutDb = -(safeBoostDb * 0.45f)
            FloatArray(rawPreGains.size) { i ->
                if (preCenters[i] < 65f) {
                    (rawPreGains[i] + subCutDb).coerceIn(-24f, 24f)
                } else {
                    rawPreGains[i]
                }
            }
        } else {
            rawPreGains
        }

        val effectivePreamp = BiquadMath.effectivePreampDb(
            manualPreampDb = config.preampDb,
            autoPreamp = config.autoPreamp,
            bands = activeBands,
            bassBoostPercent = config.bassBoostPercent,
            autoEqProfileId = config.autoEqProfileId,
            subBassPunchPercent = config.subBassPunchPercent,
            fidelityEnhancerPercent = config.fidelityEnhancerPercent,
            nightModeEnabled = config.nightModeEnabled,
            highPassHz = config.speakerHighPassHz
        ) + boostInputDb + sleepFadeAttenuationDb

        return EqStageSynthesisResult(
            preGains = preGains,
            postGains = postGains,
            effectivePreampDb = effectivePreamp
        )
    }

    fun cosineEase(fraction: Float): Float {
        val t = fraction.coerceIn(0f, 1f)
        return (0.5f - 0.5f * cos(t * PI)).toFloat()
    }

    fun interpolateSnapshots(
        from: ConsoleSnapshot,
        to: ConsoleSnapshot,
        fraction: Float
    ): ConsoleSnapshot {
        val w = cosineEase(fraction)
        val count = minOf(from.bands.size, to.bands.size)
        val blendedBands = List(count) { idx ->
            val a = from.bands[idx]
            val b = to.bands[idx]
            a.copy(
                frequencyHz = a.frequencyHz + (b.frequencyHz - a.frequencyHz) * w,
                gainDb = a.gainDb + (b.gainDb - a.gainDb) * w,
                qFactor = a.qFactor + (b.qFactor - a.qFactor) * w
            ).clamped()
        }
        return to.copy(
            bands = blendedBands,
            preampDb = (from.preampDb + (to.preampDb - from.preampDb) * w)
                .coerceIn(DspConstants.MIN_PREAMP_DB, DspConstants.MAX_PREAMP_DB),
            bassBoostPercent = (from.bassBoostPercent + (to.bassBoostPercent - from.bassBoostPercent) * w)
                .coerceIn(0f, 100f),
            virtualizerPercent = (from.virtualizerPercent + (to.virtualizerPercent - from.virtualizerPercent) * w)
                .coerceIn(0f, 100f),
            isPopulated = true
        )
    }
}

class StudioEqConsoleController(
    private val maxHistoryDepth: Int = 64
) {
    private val undoStack = ArrayDeque<EqUndoState>()
    private val redoStack = ArrayDeque<EqUndoState>()
    private val _state = MutableStateFlow(StudioEqConsoleState())
    val state: StateFlow<StudioEqConsoleState> = _state.asStateFlow()

    @Synchronized
    fun recordBeforeEdit(currentBands: List<EqBandConfig>, currentPreampDb: Float) {
        val snapshot = EqUndoState(
            bands = currentBands.map { it.copy() },
            preampDb = currentPreampDb
        )
        val last = undoStack.lastOrNull()
        if (last != null && last == snapshot) return
        undoStack.addLast(snapshot)
        while (undoStack.size > maxHistoryDepth) {
            undoStack.removeFirst()
        }
        redoStack.clear()
        publishFlags()
    }

    @Synchronized
    fun undo(currentBands: List<EqBandConfig>, currentPreampDb: Float): EqUndoState? {
        if (undoStack.isEmpty()) return null
        val previous = undoStack.removeLast()
        redoStack.addLast(
            EqUndoState(
                bands = currentBands.map { it.copy() },
                preampDb = currentPreampDb
            )
        )
        publishFlags()
        return previous
    }

    @Synchronized
    fun redo(currentBands: List<EqBandConfig>, currentPreampDb: Float): EqUndoState? {
        if (redoStack.isEmpty()) return null
        val next = redoStack.removeLast()
        undoStack.addLast(
            EqUndoState(
                bands = currentBands.map { it.copy() },
                preampDb = currentPreampDb
            )
        )
        publishFlags()
        return next
    }

    @Synchronized
    fun setParametricMode(parametric: Boolean) {
        _state.value = _state.value.copy(isParametricMode = parametric)
    }

    @Synchronized
    fun toggleBandLock(bandIndex: Int): Boolean {
        val idx = bandIndex.coerceIn(0, 15)
        val current = _state.value.lockedBandIndices
        val updated = if (idx in current) current - idx else current + idx
        _state.value = _state.value.copy(lockedBandIndices = updated)
        return idx in updated
    }

    @Synchronized
    fun isBandLocked(bandIndex: Int): Boolean = bandIndex in _state.value.lockedBandIndices

    @Synchronized
    fun setCrossfadeDurationMs(durationMs: Long) {
        _state.value = _state.value.copy(crossfadeDurationMs = durationMs.coerceIn(200L, 2000L))
    }

    @Synchronized
    fun setCrossfading(active: Boolean) {
        _state.value = _state.value.copy(isCrossfading = active)
    }

    @Synchronized
    fun setHoldBypassActive(active: Boolean) {
        _state.value = _state.value.copy(isHoldBypassActive = active)
    }

    @Synchronized
    fun saveToSlot(
        slot: ConsoleSlot,
        bands: List<EqBandConfig>,
        preampDb: Float,
        bassBoostPercent: Float,
        virtualizerPercent: Float,
        label: String = "Slot ${slot.label}"
    ): ConsoleSnapshot {
        val snap = ConsoleSnapshot(
            slot = slot,
            label = label,
            bands = bands.map { it.copy() },
            preampDb = preampDb,
            bassBoostPercent = bassBoostPercent,
            virtualizerPercent = virtualizerPercent,
            isPopulated = true
        )
        val updatedSlots = _state.value.slots.toMutableMap().apply { put(slot, snap) }
        _state.value = _state.value.copy(activeSlot = slot, slots = updatedSlots)
        return snap
    }

    @Synchronized
    fun selectSlot(slot: ConsoleSlot): ConsoleSnapshot? {
        val snap = _state.value.slots[slot]
        if (snap != null && snap.isPopulated) {
            _state.value = _state.value.copy(activeSlot = slot)
            return snap
        }
        return null
    }

    private fun publishFlags() {
        _state.value = _state.value.copy(
            canUndo = undoStack.isNotEmpty(),
            canRedo = redoStack.isNotEmpty(),
            undoDepth = undoStack.size,
            redoDepth = redoStack.size
        )
    }
}
