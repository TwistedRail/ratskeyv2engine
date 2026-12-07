package com.ratskey.v2.diagnostics

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class DiagnosticStatsTest {
    @Test fun aggregatesWithoutEventRecords() {
        val stats = DiagnosticStats()
        stats.add(DiagnosticMetric.IPC_DURATION, 12)
        stats.add(DiagnosticMetric.IPC_DURATION, 25)
        stats.add(DiagnosticMetric.ACCEPTED)
        assertTrue(stats.csv("editor").contains("IPC_DURATION,microseconds,2,37,25"))
        assertTrue(stats.csv("editor").contains("ACCEPTED,count,1,1,1"))
        assertEquals(1 + DiagnosticMetric.entries.count { it.domain == "editor" },
            stats.csv("editor").trim().lines().size)
        assertTrue(!stats.csv("recognition").contains("IPC_DURATION"))
    }

    @Test fun clampsInvalidOrOversizedSamples() {
        val stats = DiagnosticStats()
        stats.add(DiagnosticMetric.HEAP_USED, -5)
        stats.add(DiagnosticMetric.HEAP_USED, Long.MAX_VALUE)
        assertTrue(stats.csv("runtime").contains("HEAP_USED,bytes,2,1000000000000,1000000000000"))
    }
}
