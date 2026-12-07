package com.ratskey.v2.ime

import com.ratskey.engine.WordCandidate
import org.junit.Assert.*
import org.junit.Test

class SwipeEvaluationLedgerTest {
    private val words = listOf(WordCandidate("car", 10, 0), WordCandidate("cats", 9, 0))

    @Test fun absoluteOccurrencesAndEdits() {
        val ledger = SwipeEvaluationLedger(4)
        val a = ledger.add(0, "car", words, 1L)!!
        val b = ledger.add(4, "car", words, 1L)!!
        assertEquals(a, ledger.at(2))
        assertEquals(a, ledger.at(3))
        assertEquals(b, ledger.at(5))
        assertNull(ledger.at(8))
        ledger.edit(0, 0, 2) // UTF-16 supplementary character
        assertEquals(2, ledger.at(4)?.start)
        assertEquals(6, ledger.at(7)?.start)
        ledger.edit(3, 4, 0)
        assertNull(ledger.at(3))
        assertEquals(5, ledger.at(6)?.start)
    }

    @Test fun replacementsShiftOtherOccurrencesAndChangingRevisionClears() {
        val ledger = SwipeEvaluationLedger(4)
        val a = ledger.add(0, "car", words, 1L)!!
        ledger.add(4, "car", words, 1L)
        val next = ledger.replace(a, "cats")!!
        assertEquals("cats", next.word)
        assertTrue(next.corrected)
        assertEquals(5, ledger.at(6)?.start)
        assertNull(ledger.replace(a, "car"))
        ledger.clear()
        assertNull(ledger.at(2))
    }

    @Test fun retainsBoundedDistinctAlternativesAndAcceptedWord() {
        val ledger = SwipeEvaluationLedger()
        val candidates = (0..100).map { WordCandidate("word$it", 100 - it, it) }
        val entry = ledger.add(0, "word100", candidates, 0L, swipe = false)!!
        assertEquals(16, entry.alternatives.size)
        assertTrue(entry.alternatives.any { it.word == "word100" })
        assertFalse(entry.swipe)
        val oversize = "a".repeat(129)
        assertNull(ledger.add(10, oversize, candidates, 0L))
        val filtered = ledger.add(20, "car", words + WordCandidate(oversize, 0, 3), 0L)!!
        assertEquals(words, filtered.alternatives)
    }

    @Test fun heavilyEditedHistoryEvictsAndClearsDeterministically() {
        val ledger = SwipeEvaluationLedger()
        repeat(1000) { index -> ledger.add(index * 4, "car", words, 0L) }
        assertNull(ledger.at(935 * 4 + 1))
        assertNotNull(ledger.at(936 * 4 + 1))
        assertNotNull(ledger.at(999 * 4 + 1))
        repeat(1000) { ledger.edit(0, 0, 1) }
        assertNotNull(ledger.at(999 * 4 + 1001))
        ledger.clear()
        assertTrue(ledger.isEmpty)
    }

    @Test fun boundsAndAdjacentWordRanges() {
        val ledger = SwipeEvaluationLedger(2)
        ledger.add(0, "car", words, 5L)
        ledger.add(4, "car", words, 5L)
        ledger.add(8, "car", words, 5L)
        assertNull(ledger.at(2))
        assertNotNull(ledger.at(7))
        ledger.edit(4, 7, 0)
        assertNull(ledger.at(4))
        assertNotNull(ledger.at(6))
    }
    @Test fun verifiedActiveOccurrenceSurvivesAppendAndFinalizationReplacesItWithoutDuplication() {
        val ledger = SwipeEvaluationLedger(2)
        val active = ledger.add(0, "car", words, 0L)!!
        ledger.edit(3, 3, 1) // delimiter
        assertEquals(active, ledger.at(1))
        val committed = ledger.add(0, "car", words, 0L)!!
        ledger.add(4, "car", words, 0L)
        // Provisional and finalized records for one span did not consume two slots.
        assertEquals(committed, ledger.at(1))
        assertNotNull(ledger.at(5))
        ledger.edit(1, 2, 1) // overlapping edit must invalidate the exact occurrence
        assertNull(ledger.at(1))
        assertNotNull(ledger.at(5))
    }

}
