package com.mycodex.mobile.relay

import com.mycodex.mobile.relay.RemoteTaskForegroundService.Companion.ACTION_REFRESH
import com.mycodex.mobile.relay.RemoteTaskForegroundService.Companion.ACTION_START
import com.mycodex.mobile.relay.RemoteTaskForegroundService.Companion.ACTION_STOP
import com.mycodex.mobile.relay.RemoteTaskStep.AdoptSelection
import com.mycodex.mobile.relay.RemoteTaskStep.Refresh
import com.mycodex.mobile.relay.RemoteTaskStep.Remove
import com.mycodex.mobile.relay.RemoteTaskStep.StartForeground
import com.mycodex.mobile.relay.RemoteTaskStep.StopWhenIdle
import com.mycodex.mobile.relay.RemoteTaskStep.Track
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Test

class RemoteTaskForegroundServicePlanTest {
    /** Each change is the new connection state and whether the app is on screen. */
    private fun sounds(vararg changes: Pair<Boolean, Boolean>): List<Boolean> {
        val alert = ConnectionAlert()
        return changes.map { (connected, onScreen) -> alert.changed(connected, onScreen) }
    }

    @Test
    fun openingTheAppNeverSounds() {
        assertEquals(listOf(false, false), sounds(false to true, true to true))
        assertEquals(listOf(false), sounds(true to true))
        // Left before the first connection was made.
        assertEquals(listOf(false, false), sounds(false to true, true to false))
        // Lost and back again while someone is looking at the app.
        assertEquals(listOf(false, false, false), sounds(true to true, false to true, true to true))
    }

    @Test
    fun aConnectionLostInTheBackgroundSoundsAndSoDoesItsReturn() {
        assertEquals(listOf(false, true, false, true, false), sounds(true to true, false to false, false to false, true to false, true to false))
        // Opening the app is what brought it back.
        assertEquals(listOf(false, true, false), sounds(true to true, false to false, true to true))
        // The loss was not heard, so its return is no news either.
        assertEquals(listOf(false, false, false), sounds(true to true, false to true, true to false))
    }

    private val flags = listOf(true, false)

    @Test fun everyForegroundStartIsPromotedBeforeAnythingCanStopTheService() {
        for (current in flags) for (valid in flags) {
            val plan = planRemoteTaskIntent(ACTION_START, current, valid)
            assertEquals("current=$current valid=$valid", StartForeground, plan.first())
            assertEquals(1, plan.count { it == StartForeground })
        }
    }

    @Test fun startForASelectionReplacedMeanwhileStillPromotesThenStops() {
        // The user switched computers or signed out between startForegroundService and onStartCommand.
        assertEquals(listOf(StartForeground, StopWhenIdle), planRemoteTaskIntent(ACTION_START, selectionCurrent = false, validTask = true))
        assertEquals(listOf(StartForeground, StopWhenIdle), planRemoteTaskIntent(ACTION_START, selectionCurrent = true, validTask = false))
    }

    @Test fun currentStartTracksTheTaskAndKeepsRunning() {
        assertEquals(listOf(StartForeground, AdoptSelection, Track), planRemoteTaskIntent(ACTION_START, true, true))
    }

    @Test fun trackingUpdatesNeverPromoteTheService() {
        for (current in flags) for (valid in flags) for (action in listOf(ACTION_REFRESH, ACTION_STOP, null, "other")) {
            val plan = planRemoteTaskIntent(action, current, valid)
            assertFalse("$action current=$current valid=$valid", StartForeground in plan)
            assertEquals(StopWhenIdle, plan.last())
        }
        assertEquals(listOf(AdoptSelection, Refresh, StopWhenIdle), planRemoteTaskIntent(ACTION_REFRESH, true, true))
        assertEquals(listOf(AdoptSelection, Remove, StopWhenIdle), planRemoteTaskIntent(ACTION_STOP, true, true))
        assertEquals(listOf(StopWhenIdle), planRemoteTaskIntent(ACTION_STOP, false, true))
    }

    @Test fun revocationWaitsForAForegroundStartStillInFlight() {
        val gate = ForegroundStartGate()
        var stops = 0
        var current = true
        assertTrue(gate.start({ current }) {})
        current = false // select() or disconnect() changed the selection and revokes monitoring.
        assertFalse(gate.stopIfIdle { stops++ })
        assertFalse(gate.start({ current }) { fail("a stale selection must not start the service") })
        gate.delivered() // onStartCommand promoted the service; its plan stops it for the stale selection.
        assertTrue(gate.stopIfIdle { stops++ })
        assertEquals(1, stops)
        gate.delivered()
        assertTrue(gate.stopIfIdle { stops++ })
    }

    @Test fun aRefusedForegroundStartIsNotOwed() {
        val gate = ForegroundStartGate()
        try {
            gate.start({ true }) { throw IllegalStateException("background start not allowed") }
            fail("expected the platform refusal")
        } catch (_: IllegalStateException) {}
        var stopped = false
        assertTrue(gate.stopIfIdle { stopped = true })
        assertTrue(stopped)
    }
}
