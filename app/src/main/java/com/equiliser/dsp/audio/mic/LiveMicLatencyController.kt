package com.equiliser.dsp.audio.mic

import kotlin.math.max
import kotlin.math.min

/**
 * Snapshot of per-stage Live Mic latency measurements (ms), safe to publish on telemetry ticks.
 */
data class LiveMicLatencySnapshot(
    val captureToRenderMs: Float = 0f,
    val captureMs: Float = 0f,
    val aecMs: Float = 0f,
    val voiceIsolatorMs: Float = 0f,
    val dspRestMs: Float = 0f,
    val trackWriteMs: Float = 0f,
    val renderQueueMs: Float = 0f,
    val droppedStaleBlocks: Long = 0L,
    val queueFlushes: Long = 0L
)

/**
 * Decision returned by [LiveMicLatencyController.evaluateBlockFreshness] for each captured block.
 *
 * - [PLAY]: Block is fresh (age <= 80 ms and render queue within budget) — write to AudioTrack.
 * - [DROP_STALE]: Captured block is older than 80 ms — drop immediately and drain stale capture frames;
 *   never queue or play stale audio.
 * - [DROP_AND_FLUSH_TRACK]: Render queue exceeded hard ceiling (e.g. after a Bluetooth A2DP stall) —
 *   drop block, flush AudioTrack backlog, and drain stale AudioRecord buffers.
 */
enum class LiveMicLatencyAction {
    PLAY,
    DROP_STALE,
    DROP_AND_FLUSH_TRACK
}

/**
 * Zero-allocation real-time latency monitor & stale-buffer drop controller for Pro Live Mic.
 *
 * Enforces:
 * - Hard 80 ms capture-age drop rule: audio captured more than [MAX_CAPTURE_AGE_MS] ago is
 *   dropped immediately instead of queued or played late.
 * - Tight playback queue cap so wired speaker latency stays < 100 ms and Bluetooth A2DP
 *   latency stays < 350 ms with zero drift over 5+ minutes or after BT stalls.
 * - Per-stage nanosecond timing for capture -> AEC -> voice isolator -> DSP -> AudioTrack write -> render.
 */
class LiveMicLatencyController(
    private val maxCaptureAgeMs: Float = MAX_CAPTURE_AGE_MS,
    private val wiredMaxQueueMs: Float = WIRED_MAX_QUEUE_MS,
    private val bluetoothMaxQueueMs: Float = BLUETOOTH_MAX_QUEUE_MS
) {
    companion object {
        const val MAX_CAPTURE_AGE_MS = 80.0f
        const val WIRED_MAX_QUEUE_MS = 80.0f
        const val BLUETOOTH_MAX_QUEUE_MS = 220.0f
        const val LOW_LATENCY_WIRED_MAX_QUEUE_MS = 55.0f
        const val LOW_LATENCY_BT_MAX_QUEUE_MS = 160.0f
        private const val NS_TO_MS = 1.0e-6f
    }

    @Volatile
    var captureToRenderMs: Float = 0f
        private set

    @Volatile
    var captureStageMs: Float = 0f
        private set

    @Volatile
    var aecStageMs: Float = 0f
        private set

    @Volatile
    var voiceIsolatorStageMs: Float = 0f
        private set

    @Volatile
    var dspRestStageMs: Float = 0f
        private set

    @Volatile
    var trackWriteStageMs: Float = 0f
        private set

    @Volatile
    var renderQueueMs: Float = 0f
        private set

    @Volatile
    var droppedStaleBlocks: Long = 0L
        private set

    @Volatile
    var queueFlushes: Long = 0L
        private set

    private var lastLogTimestampMs: Long = 0L

    fun reset() {
        captureToRenderMs = 0f
        captureStageMs = 0f
        aecStageMs = 0f
        voiceIsolatorStageMs = 0f
        dspRestStageMs = 0f
        trackWriteStageMs = 0f
        renderQueueMs = 0f
        droppedStaleBlocks = 0L
        queueFlushes = 0L
        lastLogTimestampMs = 0L
    }

    /**
     * Evaluates whether a captured audio block should be played or dropped BEFORE writing to AudioTrack.
     * Pure deterministic rule — zero allocations, unit-testable.
     *
     * @param captureTimestampNs monotonic timestamp (System.nanoTime) right when capture completed
     * @param nowNs current monotonic timestamp right before AudioTrack write
     * @param queuedRenderMs estimated audio already queued in AudioTrack waiting to render
     * @param isBluetoothOutput true when outputting to Bluetooth A2DP/BLE speaker
     * @param lowLatencyMode true when user toggled Low Latency mode
     */
    fun evaluateBlockFreshness(
        captureTimestampNs: Long,
        nowNs: Long,
        queuedRenderMs: Float,
        isBluetoothOutput: Boolean,
        lowLatencyMode: Boolean = false
    ): LiveMicLatencyAction {
        val safeQueueMs = if (queuedRenderMs.isFinite()) max(0f, queuedRenderMs) else 0f
        val captureAgeMs = max(0L, nowNs - captureTimestampNs) * NS_TO_MS
        val hardQueueLimitMs = when {
            isBluetoothOutput && lowLatencyMode -> min(bluetoothMaxQueueMs, LOW_LATENCY_BT_MAX_QUEUE_MS)
            isBluetoothOutput -> bluetoothMaxQueueMs
            lowLatencyMode -> min(wiredMaxQueueMs, LOW_LATENCY_WIRED_MAX_QUEUE_MS)
            else -> wiredMaxQueueMs
        }

        // If AudioTrack itself has accumulated a large backlog (e.g. Bluetooth stall or slow HAL),
        // drop this block and request an immediate AudioTrack flush + capture drain.
        if (safeQueueMs > hardQueueLimitMs) {
            droppedStaleBlocks++
            queueFlushes++
            return LiveMicLatencyAction.DROP_AND_FLUSH_TRACK
        }

        // Strict stale-capture drop rule: NEVER play audio older than 80 ms from capture!
        if (captureAgeMs > maxCaptureAgeMs) {
            droppedStaleBlocks++
            return LiveMicLatencyAction.DROP_STALE
        }

        // Also drop if capture age + queued render time already blows past hard wired ceiling
        if (!isBluetoothOutput && (captureAgeMs + safeQueueMs) > (hardQueueLimitMs + 18f)) {
            droppedStaleBlocks++
            return LiveMicLatencyAction.DROP_STALE
        }

        return LiveMicLatencyAction.PLAY
    }

    /**
     * Records per-stage nanosecond timings for the current block (zero heap allocations).
     */
    fun recordStageTimingsNs(
        captureNs: Long,
        aecNs: Long,
        voiceIsolatorNs: Long,
        dspRestNs: Long,
        trackWriteNs: Long,
        queuedRenderMs: Float,
        baseHardwareLatencyMs: Float
    ) {
        val capMs = max(0L, captureNs) * NS_TO_MS
        val aecM = max(0L, aecNs) * NS_TO_MS
        val isoM = max(0L, voiceIsolatorNs) * NS_TO_MS
        val restM = max(0L, dspRestNs) * NS_TO_MS
        val writeM = max(0L, trackWriteNs) * NS_TO_MS
        val qMs = if (queuedRenderMs.isFinite()) queuedRenderMs.coerceIn(0f, 2500f) else 0f
        val hwMs = if (baseHardwareLatencyMs.isFinite()) baseHardwareLatencyMs.coerceIn(0f, 500f) else 0f

        // Smooth each stage with a fast EMA so UI readouts don't jitter wildly while still reacting instantly to spikes
        val alpha = 0.25f
        captureStageMs = if (captureStageMs == 0f) capMs else captureStageMs + (capMs - captureStageMs) * alpha
        aecStageMs = if (aecStageMs == 0f) aecM else aecStageMs + (aecM - aecStageMs) * alpha
        voiceIsolatorStageMs = if (voiceIsolatorStageMs == 0f) isoM else voiceIsolatorStageMs + (isoM - voiceIsolatorStageMs) * alpha
        dspRestStageMs = if (dspRestStageMs == 0f) restM else dspRestStageMs + (restM - dspRestStageMs) * alpha
        trackWriteStageMs = if (trackWriteStageMs == 0f) writeM else trackWriteStageMs + (writeM - trackWriteStageMs) * alpha
        renderQueueMs = if (renderQueueMs == 0f) qMs else renderQueueMs + (qMs - renderQueueMs) * 0.35f

        val dspTotalMs = aecStageMs + voiceIsolatorStageMs + dspRestStageMs
        val instantTotalMs = (max(qMs, hwMs) + dspTotalMs + min(capMs, 25f)).coerceIn(4f, 2500f)
        captureToRenderMs = if (captureToRenderMs == 0f) {
            instantTotalMs
        } else {
            captureToRenderMs + (instantTotalMs - captureToRenderMs) * 0.30f
        }
    }

    /**
     * Returns true at most once every [intervalMs] so callers can emit diagnostic Log.i lines
     * off the per-sample hot path without spamming logcat.
     */
    fun shouldEmitDiagnosticLog(nowElapsedMs: Long, intervalMs: Long = 2_000L): Boolean {
        if ((nowElapsedMs - lastLogTimestampMs) >= intervalMs) {
            lastLogTimestampMs = nowElapsedMs
            return true
        }
        return false
    }

    fun formatDiagnosticLog(routeLabel: String, sampleRateHz: Int, blockFrames: Int, lowLatencyMode: Boolean): String {
        return "route=$routeLabel sr=$sampleRateHz blk=$blockFrames lowLat=$lowLatencyMode | " +
            "total=${format1(captureToRenderMs)}ms " +
            "[cap=${format1(captureStageMs)}ms aec=${format2(aecStageMs)}ms " +
            "iso=${format2(voiceIsolatorStageMs)}ms dsp=${format2(dspRestStageMs)}ms " +
            "write=${format1(trackWriteStageMs)}ms queue=${format1(renderQueueMs)}ms] " +
            "drops=$droppedStaleBlocks flushes=$queueFlushes"
    }

    fun snapshot(): LiveMicLatencySnapshot = LiveMicLatencySnapshot(
        captureToRenderMs = captureToRenderMs,
        captureMs = captureStageMs,
        aecMs = aecStageMs,
        voiceIsolatorMs = voiceIsolatorStageMs,
        dspRestMs = dspRestStageMs,
        trackWriteMs = trackWriteStageMs,
        renderQueueMs = renderQueueMs,
        droppedStaleBlocks = droppedStaleBlocks,
        queueFlushes = queueFlushes
    )

    private fun format1(v: Float): String = ((v * 10f).toInt() / 10f).toString()
    private fun format2(v: Float): String = ((v * 100f).toInt() / 100f).toString()
}
