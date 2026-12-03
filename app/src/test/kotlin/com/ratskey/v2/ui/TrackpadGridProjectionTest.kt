package com.ratskey.v2.ui

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class TrackpadGridProjectionTest {
    private fun midpoint(fixed: Float, halfExtent: Float): Float {
        val curve = TrackpadGridProjection.Curve()
        curve.set(fixed, halfExtent, 100f)
        return .25f * curve.endFixed + .75f * curve.controlFixed
    }

    @Test fun centerStaysSquareWhileCellsExpandTowardEdges() {
        assertEquals(0f, midpoint(0f, 200f), .0001f)
        val centerSpacing = midpoint(20f, 200f)
        val nearEdgeSpacing = midpoint(160f, 200f) - midpoint(140f, 200f)
        assertEquals(20f, centerSpacing, .1f)
        assertTrue(nearEdgeSpacing > centerSpacing * 1.2f)
        assertEquals(-midpoint(160f, 200f), midpoint(-160f, 200f), .0001f)
    }

    @Test fun radialLinesBowOutwardAndSpanTheClippedOverlay() {
        val curve = TrackpadGridProjection.Curve()
        curve.set(80f, 200f, 100f)
        assertTrue(curve.endFixed > midpoint(80f, 200f))
        assertTrue(curve.endVariable > 100f)
        assertTrue(curve.controlVariable > 0f)
        curve.set(-80f, 200f, 100f)
        assertTrue(curve.endFixed < midpoint(-80f, 200f))
        curve.set(0f, 200f, 100f)
        assertEquals(0f, curve.endFixed, 0f)
        assertEquals(0f, curve.controlFixed, 0f)
    }

    @Test fun phaseWrapKeepsExactlyTheSameLattice() {
        for (half in listOf(97f, 200f, 301f)) {
            assertEquals(
                TrackpadGridProjection.firstLine(half, 24f, 0f),
                TrackpadGridProjection.firstLine(half, 24f, 1f),
                .0001f,
            )
            val first = TrackpadGridProjection.firstLine(half, 24f, .38f)
            assertTrue(first >= -half && first < -half + 24f)
        }
    }
}
