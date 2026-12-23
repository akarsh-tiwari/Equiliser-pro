package com.equiliser.dsp.service

internal class ForegroundStartTracker {
    private var pendingForegroundStarts: Int = 0
    private var serviceRunning: Boolean = false
    private var hasHandledStartCommand: Boolean = false
    private var stopRequested: Boolean = false

    @Synchronized
    fun onForegroundStartQueued() {
        stopRequested = false
        pendingForegroundStarts += 1
    }

    @Synchronized
    fun onForegroundStartFailed() {
        if (pendingForegroundStarts > 0) {
            pendingForegroundStarts -= 1
        }
    }

    @Synchronized
    fun onNonForegroundStartQueued() {
        stopRequested = false
    }

    @Synchronized
    fun onServiceCreated(): Boolean {
        serviceRunning = true
        hasHandledStartCommand = false
        return pendingForegroundStarts > 0
    }

    @Synchronized
    fun onStartCommand(startedAsFg: Boolean): Boolean {
        if (startedAsFg && pendingForegroundStarts > 0) {
            pendingForegroundStarts -= 1
        }
        hasHandledStartCommand = true
        return startedAsFg || pendingForegroundStarts > 0
    }

    @Synchronized
    fun onStopRequested(): Boolean {
        stopRequested = true
        return pendingForegroundStarts == 0 && serviceRunning
    }

    @Synchronized
    fun canStopFromConfigSync(): Boolean {
        return hasHandledStartCommand && pendingForegroundStarts == 0
    }

    @Synchronized
    fun hasPendingForegroundStarts(): Boolean = pendingForegroundStarts > 0

    @Synchronized
    fun isStopRequested(): Boolean = stopRequested

    @Synchronized
    fun onServiceDestroyed() {
        serviceRunning = false
        hasHandledStartCommand = false
    }
}
