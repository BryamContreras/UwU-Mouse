package dev.uwumouse.app.backend

import org.junit.Assert.*
import org.junit.Test

class TouchStageTimingTest {
    private fun sample(history: TouchStageTiming, n: Long, delay: Long = 0L) {
        val t = n * 100L
        history.accepted(5L, n, t, t+10, t+30, t+60, t+100, t+150, t+210+delay)
    }

    @Test fun separateFirstAndRecentDownsSurviveWrapAndCopies() {
        val history = TouchStageTiming(recordDowns=true)
        for (n in 1L..70L) sample(history, n)
        assertEquals(70L,history.sampleCount)
        val expected = longArrayOf(1,5,1,10,20,30,40,50,60,100,210)
        assertArrayEquals(expected,history.firstSample())
        val rows=history.recentSamples().toList().chunked(expected.size)
        assertEquals((7L..70L).toList(),rows.map { it.first() })
        history.firstSample().fill(-1)
        history.recentSamples().fill(-1)
        assertArrayEquals(expected,history.firstSample())
        assertEquals(7L,history.recentSamples().first())
        history.reset()
        assertEquals(0L,history.sampleCount)
        assertTrue(history.recentSamples().isEmpty())
        assertTrue(history.firstSample().isEmpty())
    }

    @Test fun moveThresholdUnchangedAndInvalidTimingDoesNotConsumeFirst() {
        val history=TouchStageTiming()
        history.accepted(1,2,10,20,15,30,40,50,60)
        sample(history,2)
        sample(history,3,12_000_000L-210)
        assertEquals(2L,history.sampleCount)
        assertEquals(2L,history.firstSample()[2])
        assertEquals(11,history.recentSamples().size)
        assertEquals(3L,history.recentSamples()[2])
        assertEquals(12_000_000L,history.recentSamples().last())
    }
}
