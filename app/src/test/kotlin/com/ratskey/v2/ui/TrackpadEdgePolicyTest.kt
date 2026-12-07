package com.ratskey.v2.ui

import org.junit.Assert.assertEquals
import org.junit.Test

class TrackpadEdgePolicyTest {
    @Test fun rightBandWiderButOtherEdgesUnchanged() {
        val density = 2f
        assertEquals(0, TrackpadEdgePolicy.horizontal(940f, 1000, density))
        assertEquals(1, TrackpadEdgePolicy.horizontal(950f, 1000, density))
        assertEquals(1, TrackpadEdgePolicy.horizontal(990f, 1000, density))
        assertEquals(0, TrackpadEdgePolicy.horizontal(40f, 1000, density))
        assertEquals(-1, TrackpadEdgePolicy.horizontal(20f, 1000, density))
        assertEquals(0, TrackpadEdgePolicy.vertical(950f, 1000, density))
        assertEquals(1, TrackpadEdgePolicy.vertical(980f, 1000, density))
    }
}
