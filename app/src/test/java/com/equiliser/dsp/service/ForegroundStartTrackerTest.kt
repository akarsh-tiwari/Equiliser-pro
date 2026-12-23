package com.equiliser.dsp.service

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class ForegroundStartTrackerTest {

    @Test
    fun stopDuringInFlightForegroundStartDefersStopUntilStartCommand() {
        val tracker = ForegroundStartTracker()

        tracker.onForegroundStartQueued()
        assertFalse(tracker.onStopRequested())
        assertTrue(tracker.isStopRequested())
        assertTrue(tracker.hasPendingForegroundStarts())

        assertTrue(tracker.onServiceCreated())
        assertFalse(tracker.canStopFromConfigSync())

        assertTrue(tracker.onStartCommand(startedAsFg = true))
        assertFalse(tracker.hasPendingForegroundStarts())
        assertTrue(tracker.isStopRequested())
        assertTrue(tracker.canStopFromConfigSync())
    }

    @Test
    fun rapidOnOffOnEndsEnabledAndFulfilled() {
        val tracker = ForegroundStartTracker()

        tracker.onForegroundStartQueued()
        assertFalse(tracker.onStopRequested())
        tracker.onForegroundStartQueued()

        assertFalse(tracker.isStopRequested())
        assertTrue(tracker.hasPendingForegroundStarts())
        assertTrue(tracker.onServiceCreated())

        assertTrue(tracker.onStartCommand(startedAsFg = true))
        assertTrue(tracker.hasPendingForegroundStarts())
        assertTrue(tracker.onStartCommand(startedAsFg = true))
        assertFalse(tracker.hasPendingForegroundStarts())
        assertFalse(tracker.isStopRequested())
        assertTrue(tracker.canStopFromConfigSync())
    }

    @Test
    fun steadyStateRunningServiceStopsImmediately() {
        val tracker = ForegroundStartTracker()

        tracker.onForegroundStartQueued()
        assertTrue(tracker.onServiceCreated())
        assertTrue(tracker.onStartCommand(startedAsFg = true))

        assertTrue(tracker.onStopRequested())
        assertTrue(tracker.isStopRequested())
        assertFalse(tracker.hasPendingForegroundStarts())

        tracker.onServiceDestroyed()
        assertFalse(tracker.onStopRequested())
    }

    @Test
    fun idleStoppedServiceStopIsNoOp() {
        val tracker = ForegroundStartTracker()

        assertEquals(false, tracker.onStopRequested())
        assertTrue(tracker.isStopRequested())
        assertFalse(tracker.hasPendingForegroundStarts())
    }

    @Test
    fun failedForegroundStartRollsBackPendingCount() {
        val tracker = ForegroundStartTracker()

        tracker.onForegroundStartQueued()
        assertTrue(tracker.hasPendingForegroundStarts())
        tracker.onForegroundStartFailed()
        assertFalse(tracker.hasPendingForegroundStarts())
    }
}
