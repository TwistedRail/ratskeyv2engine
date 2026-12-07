package com.ratskey.v2.ui

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class SymbolDragTest {
    @Test
    fun tapKeepsPageOpen() {
        val drag = SymbolDrag(1, 100f, 200f, 8)
        drag.update(103f, 202f)
        assertEquals(SymbolDrag.Result.KeepOpen, drag.result(null))
    }

    @Test
    fun dragCommitsOnlyChosenSymbol() {
        val drag = SymbolDrag(1, 100f, 200f, 8)
        drag.update(170f, 100f)
        assertEquals(SymbolDrag.Result.Commit('!'.code), drag.result('!'.code))
        assertEquals(SymbolDrag.Result.Cancel, drag.result(-5))
        assertEquals(SymbolDrag.Result.Cancel, drag.result(null))
    }

    @Test
    fun movingBackToOriginDoesNotTurnDragIntoTap() {
        val drag = SymbolDrag(1, 100f, 200f, 8)
        drag.update(150f, 100f)
        drag.update(100f, 200f)
        assertEquals(SymbolDrag.Result.Cancel, drag.result(-2))
    }

    @Test
    fun longStationaryHoldClosesTemporaryPage() {
        val drag = SymbolDrag(1, 100f, 200f, 8)
        assertEquals(SymbolDrag.Result.Cancel, drag.result(null, longHold = true))
    }

    @Test
    fun altCrossingIsLatchedAcrossRelayoutAndResumesAfterLeaving() {
        val drag = SymbolDrag(1, 100f, 200f, 8)
        assertTrue(drag.ownerMove(150f, 100f, -6))
        assertFalse(drag.ownerMove(150f, 100f, -6))
        // Relayout could put a different key beneath the same stationary finger.
        assertFalse(drag.ownerMove(150f, 100f, '!'.code))
        assertEquals(SymbolDrag.Result.Cancel, drag.result('!'.code))
        assertFalse(drag.ownerMove(180f, 100f, '!'.code))
        assertEquals(SymbolDrag.Result.Commit('!'.code), drag.result('!'.code))
        assertTrue(drag.ownerMove(150f, 100f, -6))
    }

    @Test
    fun secondPointerCanTapAcrossPagesWithoutOwnerCommit() {
        val drag = SymbolDrag(12, 100f, 200f, 8)
        for (code in listOf('$'.code, '3'.code, '4'.code)) {
            drag.secondaryDown(29, 155f, 105f, code)
            assertEquals(SymbolDrag.SecondaryResult.Commit(code), drag.secondaryUp(29, 155f, 105f, code))
        }
        drag.secondaryDown(10, 155f, 106f, -6)
        assertEquals(SymbolDrag.SecondaryResult.TogglePage, drag.secondaryUp(10, 155f, 106f, -6))
        assertTrue(drag.ownerMove(155f, 106f, -6))
        assertEquals(SymbolDrag.Result.Cancel, drag.result('4'.code))
    }

    @Test
    fun ownerCanSwitchBothWaysDuringMultiEntryWithoutCommittingOnRelease() {
        val drag = SymbolDrag(5, 100f, 200f, 8)
        drag.secondaryDown(12, 200f, 100f, '$'.code)
        assertEquals(SymbolDrag.SecondaryResult.Commit('$'.code), drag.secondaryUp(12, 200f, 100f, '$'.code))
        assertTrue(drag.ownerMove(150f, 100f, -6))
        assertFalse(drag.ownerMove(150f, 100f, -6))
        drag.secondaryDown(12, 210f, 100f, '€'.code)
        assertEquals(SymbolDrag.SecondaryResult.Commit('€'.code), drag.secondaryUp(12, 210f, 100f, '€'.code))
        assertFalse(drag.ownerMove(180f, 100f, '€'.code))
        assertTrue(drag.ownerMove(150f, 100f, -6))
        assertFalse(drag.ownerHighlight('4'.code))
        assertEquals(SymbolDrag.Result.Cancel, drag.result('4'.code))
    }

    @Test
    fun switchingPageInvalidatesSecondaryTapStartedOnOldPage() {
        val drag = SymbolDrag(5, 100f, 200f, 8)
        drag.secondaryDown(12, 200f, 100f, '3'.code)
        assertTrue(drag.ownerMove(150f, 100f, -6))
        // Even if the new layout happens to have the same symbol, the tap is stale.
        assertEquals(SymbolDrag.SecondaryResult.None, drag.secondaryUp(12, 200f, 100f, '3'.code))
        drag.secondaryDown(12, 200f, 100f, '€'.code)
        assertEquals(SymbolDrag.SecondaryResult.Commit('€'.code), drag.secondaryUp(12, 200f, 100f, '€'.code))
    }

    @Test
    fun secondaryPageChangeDoesNotToggleUnderStationaryOwner() {
        val drag = SymbolDrag(5, 100f, 200f, 8)
        assertFalse(drag.ownerMove(150f, 100f, '3'.code))
        drag.secondaryDown(12, 200f, 100f, -6)
        assertEquals(SymbolDrag.SecondaryResult.TogglePage, drag.secondaryUp(12, 200f, 100f, -6))
        drag.secondaryChangedPage(150f, 100f)
        assertFalse(drag.ownerMove(150f, 100f, -6))
        assertFalse(drag.ownerMove(153f, 100f, -6))
        assertTrue(drag.ownerMove(180f, 100f, -6))
    }

    @Test
    fun secondaryTapWithMovementOrThirdContactDoesNotInsert() {
        val drag = SymbolDrag(12, 100f, 200f, 8)
        drag.secondaryDown(29, 155f, 105f, '$'.code)
        drag.secondaryDown(31, 225f, 105f, '3'.code)
        assertEquals(SymbolDrag.SecondaryResult.None, drag.secondaryUp(31, 225f, 105f, '3'.code))
        drag.secondaryMove(29, 165f, 105f, '$'.code)
        assertEquals(SymbolDrag.SecondaryResult.None, drag.secondaryUp(29, 155f, 105f, '$'.code))
        drag.secondaryDown(31, 225f, 105f, '3'.code)
        assertEquals(SymbolDrag.SecondaryResult.Commit('3'.code), drag.secondaryUp(31, 225f, 105f, '3'.code))
        assertEquals(SymbolDrag.Result.Cancel, drag.result(null))
    }

    @Test
    fun secondaryStateStaysReusableDuringManyTaps() {
        val drag = SymbolDrag(100, 100f, 100f, 8)
        repeat(1000) {
            val id = it + 101
            val code = if (it % 2 == 0) -6 else '4'.code
            drag.secondaryDown(id, 200f, 200f, code)
            val expected = if (code == -6) SymbolDrag.SecondaryResult.TogglePage else SymbolDrag.SecondaryResult.Commit(code)
            assertEquals(expected, drag.secondaryUp(id, 200f, 200f, code))
            assertEquals(SymbolDrag.SecondaryResult.None, drag.secondaryUp(id, 200f, 200f, code))
        }
        assertTrue(drag.ownerMove(200f, 200f, -6))
        assertEquals(SymbolDrag.Result.Cancel, drag.result('4'.code))
    }
}
