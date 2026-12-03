package com.ratskey.v2.ui

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class TrackpadGridProjectionTest {
    private fun project(fixed: Float, variable: Float = 0f) =
        fixed * TrackpadGridProjection.scale(fixed, variable)

    @Test fun centralCellsAreLargestAndPeripheralCellsShrink() {
        assertEquals(0f, project(0f), .0001f)
        val centerSpacing = project(.1f) - project(-.1f)
        val nearEdgeSpacing = project(1.1f) - project(.9f)
        assertEquals(.2f, centerSpacing, .001f)
        assertTrue(nearEdgeSpacing in 0f..(centerSpacing * .75f))
        assertEquals(-project(1f), project(-1f), .0001f)
    }

    @Test fun linesBulgeAtCenterAndCoverAllFourCorners() {
        assertTrue(project(.8f, 1f) < project(.8f))
        assertTrue(project(-.8f, 1f) > project(-.8f))
        val extent = TrackpadGridProjection.SOURCE_EXTENT
        assertTrue(project(extent, extent) > 1f)
        // The radial map does not fold back over itself, even outside the clip.
        for (i in 0..18) {
            val t = i / 10f
            val scale = TrackpadGridProjection.scale(extent, t)
            assertTrue(scale + t * TrackpadGridProjection.scaleSlope(t, scale) > 0f)
        }
    }

    @Test fun phaseWrapKeepsExactlyTheSameLatticeWithACenteredSquare() {
        for (half in listOf(97f, 200f, 301f)) {
            val first = TrackpadGridProjection.firstLine(half, 24f, 0f)
            assertEquals(first, TrackpadGridProjection.firstLine(half, 24f, 1f), .0001f)
            assertEquals(12f, ((first % 24f) + 24f) % 24f, .0001f)
            val shifted = TrackpadGridProjection.firstLine(half, 24f, .38f)
            assertTrue(shifted >= -half && shifted < -half + 24f)
        }
    }
}
