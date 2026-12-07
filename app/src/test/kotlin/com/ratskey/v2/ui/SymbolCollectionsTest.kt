package com.ratskey.v2.ui

import com.ratskey.v2.data.EmoteCatalog
import com.ratskey.v2.data.SymbolEntry
import com.ratskey.v2.data.SymbolUsageHistory
import org.junit.Assert.*
import org.junit.Test

class SymbolCollectionsTest {
    @Test
    fun emotesMatchBothTextAndDescriptionsAndKeepCustomEntries() {
        val custom = setOf("special-test", "(◕‿◕)")
        val all = EmoteCatalog.entries("", custom)
        assertTrue(all.size > 25)
        assertEquals(1, all.count { it.text == "(◕‿◕)" })
        assertEquals("special-test", EmoteCatalog.entries("SPECIAL", custom).single().text)
        assertTrue(EmoteCatalog.entries("happy face", custom).any { it.text == "(◕‿◕)" })
        assertTrue(EmoteCatalog.entries("shrug", custom).isNotEmpty())
    }

    @Test
    fun explicitSelectionsAreUniqueAndRecencyAndFrequencyDiffer() {
        val first = SymbolEntry("😀", "grinning face")
        val second = SymbolEntry("🐈", "cat")
        var history = SymbolUsageHistory.record(emptyList(), first)
        history = SymbolUsageHistory.record(history, first)
        history = SymbolUsageHistory.record(history, second)
        assertEquals(listOf(second, first), history.map { it.entry })
        assertEquals(listOf(first, second), SymbolUsageHistory.frequentlyUsed(history))
        assertEquals(2, history.last().count)
    }

    @Test
    fun historyRemainsBoundedAndRejectsEmptyValues() {
        var history = SymbolUsageHistory.record(emptyList(), SymbolEntry("", "empty"))
        assertTrue(history.isEmpty())
        for (i in 0..150) {
            history = SymbolUsageHistory.record(history, SymbolEntry("symbol $i", "description"))
        }
        assertEquals(SymbolUsageHistory.LIMIT, history.size)
        assertEquals("symbol 150", history.first().entry.text)
        assertEquals("symbol 91", history.last().entry.text)
    }

    @Test
    fun customEmoteValidationPreservesExactWhitespaceAndUnicode() {
        val custom = setOf("  (ツ)  ", "🦊")
        assertEquals(EmoteCatalog.SaveIssue.BLANK, EmoteCatalog.issue("  \n\t", custom))
        assertEquals(EmoteCatalog.SaveIssue.TOO_LONG, EmoteCatalog.issue("x".repeat(513), custom))
        assertNull(EmoteCatalog.issue("x".repeat(512), custom))
        assertEquals(EmoteCatalog.SaveIssue.DUPLICATE, EmoteCatalog.issue("(◕‿◕)", custom))
        assertEquals(EmoteCatalog.SaveIssue.DUPLICATE, EmoteCatalog.issue("  (ツ)  ", custom))
        assertNull(EmoteCatalog.issue("(ツ)", custom))
        assertNull(EmoteCatalog.issue("  🐱  ", custom))
        assertEquals(custom, EmoteCatalog.entries("", custom, customOnly = true).map { it.text }.toSet())
    }

    @Test
    fun customPageRevealsNewEntryWithoutChangingDefaultOrdering() {
        val newEmote = "zz(ツ)zz"
        val custom = (1..200).map { "custom%03d".format(it) }.toSet() + newEmote
        val customEntries = EmoteCatalog.entries("", custom, customOnly = true, firstCustom = newEmote)
        assertEquals(newEmote, customEntries.first().text)
        assertEquals(custom, customEntries.map { it.text }.toSet())
        assertEquals("(◕‿◕)", EmoteCatalog.entries("", custom).first().text)
        assertEquals(newEmote, EmoteCatalog.entries(newEmote, custom).single().text)
    }

}
