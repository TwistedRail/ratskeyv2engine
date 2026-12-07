package com.ratskey.v2.diagnostics

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Test

/** These run against both ordinary build variants, never the recorder implementation. */
class DiagnosticIsolationTest {
    @Test fun sharedHooksAreInertEvenWhenEditorIsEligible() {
        assertFalse(Diagnostics.active)
        assertEquals(0L, Diagnostics.timer(true))
        Diagnostics.record(DiagnosticMetric.ACCEPTED, 42)
        Diagnostics.elapsed(DiagnosticMetric.IPC_DURATION, 1L)
        Diagnostics.checkpointNow()
        assertFalse(Diagnostics.active)
        assertEquals(DiagnosticGeometryMode.PLATFORM_DEFAULT, Diagnostics.geometryMode())
    }
}
