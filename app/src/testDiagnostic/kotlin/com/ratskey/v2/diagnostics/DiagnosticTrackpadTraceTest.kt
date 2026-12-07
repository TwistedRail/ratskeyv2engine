package com.ratskey.v2.diagnostics

import org.junit.Assert.*
import org.junit.Test

class DiagnosticTrackpadTraceTest {
    @Test fun onlyFixedStagesEnterBoundedTimeline() {
        val trace = DiagnosticTrackpadTrace()
        repeat(1000) { trace.add(DiagnosticMetric.TRACKPAD_MOVE_OK, it.toLong()) }
        repeat(260) { trace.add(DiagnosticMetric.TRACKPAD_MONITOR_REQUEST_BEGIN, it.toLong()) }
        trace.add(DiagnosticMetric.TRACKPAD_MONITOR_REQUEST_ACCEPTED, 300)
        val rows = trace.csv().trim().lines()
        assertEquals(257, rows.size)
        assertEquals("6,5,TRACKPAD_MONITOR_REQUEST_BEGIN", rows[1])
        assertEquals("261,300,TRACKPAD_MONITOR_REQUEST_ACCEPTED", rows.last())
        assertFalse(trace.csv().contains("TRACKPAD_MOVE_OK"))
    }

    @Test fun separateMonitorAndBoundsExperiments() {
        assertFalse(DiagnosticGeometryMode.RELATIVE_ONLY.monitor(true))
        assertFalse(DiagnosticGeometryMode.RELATIVE_ONLY.bounds(true))
        assertTrue(DiagnosticGeometryMode.MONITOR_ONLY.monitor(false))
        assertFalse(DiagnosticGeometryMode.MONITOR_ONLY.bounds(true))
        assertTrue(DiagnosticGeometryMode.FULL_SPATIAL.monitor(false))
        assertTrue(DiagnosticGeometryMode.FULL_SPATIAL.bounds(false))
        assertFalse(DiagnosticGeometryMode.PLATFORM_DEFAULT.monitor(false))
        assertTrue(DiagnosticGeometryMode.PLATFORM_DEFAULT.bounds(true))
    }
    @Test fun policyReasonsAreStagesButTypingOutcomesRemainAggregateOnly() {
        val trace = DiagnosticTrackpadTrace()
        trace.add(DiagnosticMetric.TRACKPAD_HOLD_CLASSLESS, 1)
        trace.add(DiagnosticMetric.TRACKPAD_HOLD_DENIED_RAW_MODE, 2)
        trace.add(DiagnosticMetric.AUTO_UNDO_APPLIED, 3)
        trace.add(DiagnosticMetric.RECALL_RESTORED, 4)
        val output = trace.csv()
        assertTrue(output.contains("TRACKPAD_HOLD_CLASSLESS"))
        assertTrue(output.contains("TRACKPAD_HOLD_DENIED_RAW_MODE"))
        assertFalse(output.contains("AUTO_UNDO_APPLIED"))
        assertFalse(output.contains("RECALL_RESTORED"))
    }

}
