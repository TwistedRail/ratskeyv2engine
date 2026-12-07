package com.ratskey.v2.ime

import org.junit.Assert.*
import org.junit.Test

class ShiftStateTest {
    @Test
    fun manualTapCyclesAndDoubleTapLocks() {
        val shift = ShiftState()
        assertEquals(ShiftMode.OFF, shift.mode)
        shift.tap(1000)
        assertEquals(ShiftMode.ONCE, shift.mode)
        shift.tap(1180)
        assertEquals(ShiftMode.LOCKED, shift.mode)
        shift.consume()
        shift.autoCapitalize(false)
        assertEquals(ShiftMode.LOCKED, shift.mode)
        shift.tap(1600)
        assertEquals(ShiftMode.OFF, shift.mode)
    }

    @Test
    fun distinguishesAutomaticFromExplicitCapitalization() {
        val shift = ShiftState()
        shift.autoCapitalize(true)
        assertTrue(shift.automaticCapital)
        shift.consume()
        assertFalse(shift.automaticCapital)
        shift.tap(1000)
        assertTrue(shift.capital)
        assertFalse(shift.automaticCapital)
        shift.tap(1200)
        assertEquals(ShiftMode.LOCKED, shift.mode)
        assertFalse(shift.automaticCapital)
    }

    @Test
    fun singleShiftIsConsumedAndAutomaticShiftDoesNotLock() {
        val shift = ShiftState()
        shift.tap(1000)
        shift.consume()
        assertEquals(ShiftMode.OFF, shift.mode)
        shift.autoCapitalize(true)
        assertEquals(ShiftMode.ONCE, shift.mode)
        shift.tap(1100)
        assertEquals(ShiftMode.OFF, shift.mode)
        shift.tap(2000)
        shift.tap(2400)
        assertEquals(ShiftMode.OFF, shift.mode)
    }
    @Test fun oneShotShiftStartsCapitalButOnlyCapsLockRequestsAllCapsAtRelease() {
        val shift = ShiftState()
        shift.autoCapitalize(true)
        assertTrue(shift.capital)
        assertFalse(gestureEndCapital(shift.mode))
        shift.consume()
        shift.tap(1000)
        assertTrue(shift.capital)
        assertFalse(gestureEndCapital(shift.mode))
        shift.tap(1200)
        assertEquals(ShiftMode.LOCKED, shift.mode)
        assertTrue(gestureEndCapital(shift.mode))
        shift.tap(1600)
        assertFalse(gestureEndCapital(shift.mode))
    }

    @Test fun punctuationDeletionReconcilesOnlyAutomaticShift() {
        val shift = ShiftState()
        shift.autoCapitalize(true)
        shift.reconcileAutomatic(false)
        assertEquals(ShiftMode.OFF, shift.mode)
        shift.reconcileAutomatic(true)
        assertTrue(shift.automaticCapital)
        shift.consume()
        shift.tap(1000)
        shift.reconcileAutomatic(false)
        assertEquals(ShiftMode.ONCE, shift.mode)
        assertFalse(shift.automaticCapital)
        shift.tap(1200)
        shift.reconcileAutomatic(false)
        assertEquals(ShiftMode.LOCKED, shift.mode)
    }
}
