package com.ratskey.v2.diagnostics

import org.junit.Assert.*
import org.junit.Test

class ManualTestSamplesTest {
    @Test fun preservesExactManuallySubmittedWhitespaceAndEscapesLineBreaks() {
        val saved = ManualTestSamples.append("", "Synthetic case", "hello \nworld", "hello\tworld  ")!!
        assertTrue(saved.contains("Expected: \"hello \\nworld\""))
        assertTrue(saved.contains("Observed: \"hello\\tworld  \""))
        assertEquals(1, ManualTestSamples.count(saved))
        assertFalse(saved.contains("hello \nworld"))
    }

    @Test fun emptyOutputIsValidButBlankLabelAndOverlongInputsAreRejected() {
        assertNotNull(ManualTestSamples.append("", "Deletion", "", ""))
        assertNull(ManualTestSamples.append("", " ", "x", "y"))
        assertNull(ManualTestSamples.append("", "case", "x".repeat(ManualTestSamples.MAX_TEXT + 1), "y"))
    }

    @Test fun capacityIsBoundedAndNoImplicitOverwrite() {
        var saved = ""
        repeat(ManualTestSamples.MAX_SAMPLES) { saved = ManualTestSamples.append(saved, "Case $it", "x", "y")!! }
        assertEquals(ManualTestSamples.MAX_SAMPLES, ManualTestSamples.count(saved))
        assertNull(ManualTestSamples.append(saved, "Extra", "x", "y"))
        assertTrue(saved.contains("Case 0"))
    }
}
