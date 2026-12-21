package dev.uwumouse.app.backend

import java.io.IOException
import org.junit.Assert.*
import org.junit.Test

class WorkerTouchCompletionTest {
    @Test fun normalSuccessAcknowledgesBeforeLoggingAndFaultsPreserveTraceFirst() {
        for (result in WorkerTouchReply.entries) for (fault in 0..3) {
            val order = mutableListOf<String>()
            result.complete(fault, trace = { order.add("trace") }, reply = { order.add("reply") })
            assertEquals(if (result == WorkerTouchReply.ACCEPTED && fault == 0)
                listOf("reply", "trace") else listOf("trace", "reply"), order)
        }
    }

    @Test fun brokenPipeIsStillReportedAndNeverRetried() {
        var writes = 0
        var traces = 0
        assertThrows(IOException::class.java) {
            WorkerTouchReply.ACCEPTED.complete(0, { traces++ }, { writes++; throw IOException() })
        }
        assertEquals(1, writes)
        assertEquals(1, traces)
    }

    @Test fun simulatedWorkerDeathCannotPublishAnAck() {
        var sent = false
        assertThrows(IllegalStateException::class.java) {
            WorkerTouchReply.ACCEPTED.complete(2, { error("worker died") }, { sent = true })
        }
        assertFalse(sent)
    }
}
