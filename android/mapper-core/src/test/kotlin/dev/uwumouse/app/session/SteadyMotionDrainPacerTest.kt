package dev.uwumouse.app.session

import org.junit.Assert.assertEquals
import org.junit.Test

class SteadyMotionDrainPacerTest {
    private fun startedBurst(spacing: Long): SteadyMotionDrainPacer = SteadyMotionDrainPacer().apply {
        configureSpacing(spacing)
        for (now in 20L..34L step 2L) {
            motion(now, 1f, 0f)
            assertEquals(now, notBefore(now))
            drainStarted(now)
        }
    }

    @Test
    fun steadyNinthReportUsesTheLastDrainStart() {
        val pacer = startedBurst(7L)
        pacer.motion(36L, 1f, 0f)
        assertEquals(41L, pacer.notBefore(36L))
        assertEquals(45L, pacer.notBefore(45L))
        pacer.drainStarted(45L)
        pacer.motion(46L, 1f, 0f)
        assertEquals(52L, pacer.notBefore(46L))
    }

    @Test
    fun idleGapRestartsTheImmediateReports() {
        val pacer = startedBurst(5L)
        pacer.motion(47L, 1f, 0f)
        pacer.drainStarted(47L)
        pacer.motion(48L, 1f, 0f)
        assertEquals(48L, pacer.notBefore(48L))
    }

    @Test
    fun aReversalWakesUpAPacedDrainAndRemainsImmediate() {
        val pacer = startedBurst(7L)
        pacer.motion(35L, 1f, 0f)
        assertEquals(41L, pacer.notBefore(35L))
        pacer.motion(36L, -1f, 0f)
        assertEquals(36L, pacer.notBefore(36L))
        pacer.drainStarted(36L)
        pacer.motion(37L, -1f, 0f)
        assertEquals(37L, pacer.notBefore(37L))
    }

    @Test
    fun axisReversalSurvivesZeroDeltaOnThatAxis() {
        val pacer = SteadyMotionDrainPacer()
        pacer.configureSpacing(7L)
        for (now in 20L..34L step 2L) {
            pacer.motion(now, 1f, 1f)
            pacer.drainStarted(now)
        }
        pacer.motion(35L, 0f, 1f)
        assertEquals(41L, pacer.notBefore(35L))
        pacer.motion(36L, -1f, 1f)
        assertEquals(36L, pacer.notBefore(36L))
    }

    @Test
    fun inputBarrierRemainsImmediateAfterAnotherBurstQueues() {
        val pacer = startedBurst(7L)
        pacer.interrupt()
        repeat(9) { pacer.motion(36L, 1f, 0f) }
        assertEquals(36L, pacer.notBefore(36L))
        pacer.drainStarted(36L)
        pacer.motion(37L, 1f, 0f)
        assertEquals(43L, pacer.notBefore(37L))
    }

    @Test
    fun disablingAndReenablingClearsThePreviousBurst() {
        val pacer = startedBurst(5L)
        pacer.motion(36L, 1f, 0f)
        assertEquals(39L, pacer.notBefore(36L))
        pacer.configureSpacing(0L)
        assertEquals(36L, pacer.notBefore(36L))
        pacer.configureSpacing(5L)
        pacer.motion(37L, 1f, 0f)
        assertEquals(37L, pacer.notBefore(37L))
    }
}
