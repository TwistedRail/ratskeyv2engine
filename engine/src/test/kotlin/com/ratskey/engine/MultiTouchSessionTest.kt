package com.ratskey.engine

import org.junit.Assert.*
import org.junit.Test

class MultiTouchSessionTest {
    private val geometry =
        KeyboardGeometry(
            listOf(
                KeyGeometry('a', 0, 0, 50, 50, leftEdge = true),
                KeyGeometry('b', 50, 0, 50, 50, rightEdge = true),
            )
        )

    @Test
    fun pointerIdsAndReleaseOrderAreIndependent() {
        val tracker = MultiTouchSession()
        tracker.begin(12, 100, 25f, 35f, geometry, false)
        tracker.begin(2, 120, 75f, 35f, geometry, false)
        tracker.end(2, 75f, 35f, 310, false)
        assertTrue(tracker.hasActivePointers)
        tracker.end(12, 25f, 35f, 320, false)
        assertFalse(tracker.hasActivePointers)
        val traces = tracker.finishBatch()
        assertEquals(listOf('a', 'b'), traces.map { it.keys.first().key })
        assertTrue(MultiTouchSession.isGesture(traces))
        assertTrue(tracker.finishBatch().isEmpty())
    }

    @Test
    fun batchOrderingDoesNotTruncateLongTimestamps() {
        val tracker = MultiTouchSession()
        tracker.begin(5, 100L, 25f, 35f, geometry, false)
        tracker.begin(7, 100L + Int.MAX_VALUE.toLong() + 10, 75f, 35f, geometry, false)
        tracker.end(7, 75f, 35f, 100L + Int.MAX_VALUE.toLong() + 20, false)
        tracker.end(5, 25f, 35f, 100L + Int.MAX_VALUE.toLong() + 30, false)
        assertEquals(listOf('a', 'b'), tracker.finishBatch().map { it.keys.first().key })
    }

    @Test
    fun shortOverlappingTapCanEmitBeforeOtherFingerReleases() {
        val tracker = MultiTouchSession()
        tracker.begin(0, 100, 25f, 35f, geometry, false)
        tracker.begin(1, 120, 75f, 35f, geometry, false)
        val first = tracker.end(0, 25f, 35f, 140, false)!!
        assertTrue(tracker.hasActivePointers)
        assertTrue(tracker.canEmitTap(first))
        tracker.end(1, 75f, 35f, 170, false)
        assertFalse(MultiTouchSession.isGesture(tracker.finishBatch()))
    }

    @Test
    fun activeSwipeSuppressesPrematureTapEmission() {
        val tracker = MultiTouchSession()
        tracker.begin(0, 100, 25f, 35f, geometry, false)
        tracker.begin(1, 120, 75f, 35f, geometry, false)
        tracker.sample(0, 75f, 35f, 140)
        tracker.sample(0, 25f, 35f, 150)
        val tap = tracker.end(1, 75f, 35f, 160, false)!!
        assertFalse(tracker.canEmitTap(tap))
    }

    @Test
    fun largeUnbatchedJumpSplitsInsteadOfDrawingAnImaginarySegment() {
        val tracker = MultiTouchSession()
        tracker.begin(3, 100, 25f, 35f, geometry, false)
        val first = tracker.splitDiscontinuity(3, 75f, 35f, 150, geometry, false, 20f)!!
        assertEquals('a', first.keys.first().key)
        assertEquals(149L, first.endTime)
        tracker.end(3, 75f, 35f, 200, false)
        val traces = tracker.finishBatch()
        assertEquals(2, traces.size)
        assertEquals(listOf('a', 'b'), traces.map { it.keys.first().key })
        assertFalse(MultiTouchSession.isGesture(traces))
    }

    @Test
    fun cancelledPointersCannotLeakToNextEditor() {
        val tracker = MultiTouchSession()
        tracker.begin(9, 100, 25f, 35f, geometry, false)
        tracker.reset()
        assertFalse(tracker.hasActivePointers)
        assertTrue(tracker.finishBatch().isEmpty())
    }
    @Test fun splitCanPreserveCapitalStartWithoutAllCapsAtEnd() {
        val tracker = MultiTouchSession()
        tracker.begin(3, 100, 25f, 35f, geometry, true)
        val first = tracker.splitDiscontinuity(3, 75f, 35f, 150, geometry, true, 20f,
            capitalEnd = false)!!
        assertTrue(first.capitalStart)
        assertFalse(first.capitalEnd)
        val next = tracker.end(3, 75f, 35f, 200, false)!!
        assertTrue(next.capitalStart)
        assertFalse(next.capitalEnd)
    }

}
