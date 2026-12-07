package com.ratskey.v2.data.profile

import com.ratskey.v2.data.EmoteCatalog
import com.ratskey.v2.ime.TypingPreferences
import com.ratskey.v2.ui.KeyboardHeightPolicy
import com.ratskey.v2.ui.KeyboardTypography
import org.junit.Assert.*
import org.junit.Test
import java.util.Locale

class ProfileCollectionRulesTest {
    @Test fun settingsAllowlistRestoresEffectiveDefaultsButNotRuntimeState() {
        val rules = ProfileSettingsRules(setOf("en", "fr", "ar"), setOf("en", "fr"))
        val values = rules.snapshot(mapOf(
            "language" to "fr", "layout_fr" to "qwertz", "layout_ar" to "qwerty",
            "font_key" to 21, KeyboardTypography.HINT to 100,
            KeyboardHeightPolicy.PORTRAIT_KEY to 3,
            KeyboardHeightPolicy.LANDSCAPE_KEY to 42,
            "settings_custom_accent" to 0x00123456, "auto_cap" to false,
            TypingPreferences.ADAPTIVE_RESET_REVISION_KEY to 42L,
            "diagnostic_text" to "do not export",
        ))
        rules.validate(values)
        assertEquals("fr", values["language"])
        assertEquals("qwertz", values["layout_fr"])
        assertEquals("default", values["layout_en"])
        assertFalse(values.containsKey("layout_ar"))
        assertEquals(42, values[KeyboardTypography.KEY])
        assertEquals(16, values[KeyboardTypography.HINT])
        assertEquals(3, values[KeyboardHeightPolicy.PORTRAIT_KEY])
        assertEquals(0, values[KeyboardHeightPolicy.LANDSCAPE_KEY])
        assertEquals(0xff123456.toInt(), values["settings_custom_accent"])
        assertEquals(false, values["auto_cap"])
        assertEquals(false, values["web_auto_cap"])
        assertTrue(values["trackpad_gesture"] == true)
        assertFalse(values.containsKey("password_trackpad_gesture"))
        assertFalse(values.containsKey("font_key"))
        assertFalse(values.containsKey(TypingPreferences.ADAPTIVE_RESET_REVISION_KEY))
        assertFalse(values.containsKey("diagnostic_text"))
    }

    @Test fun unknownAndInvalidSettingsRejectedRatherThanCoercedOnImport() {
        val rules = ProfileSettingsRules(setOf("en", "ar"), setOf("en"))
        listOf(
            mapOf("language" to "invalid"),
            mapOf("layout_ar" to "qwerty"),
            mapOf("layout_en" to "unsupported"),
            mapOf("auto_correct" to "true"),
            mapOf("font_key_large" to 65),
            mapOf(KeyboardHeightPolicy.PORTRAIT_KEY to 9),
            mapOf("settings_custom_accent" to 0x00123456),
            mapOf("password_trackpad_gesture" to true),
            mapOf(TypingPreferences.ADAPTIVE_RESET_REVISION_KEY to 0),
        ).forEach {
            try {
                rules.validate(it)
                fail("Invalid setting accepted")
            } catch (_: IllegalArgumentException) {}
        }
        rules.validate(mapOf("language" to "ar", "font_key_large" to 64, "password_punctuation_gesture" to false))
    }

    @Test fun dictionaryMergePreservesExistingLiteralAndIsIdempotent() {
        val original = linkedSetOf("CAFÉ", "Test")
        val incoming = listOf("cafe\u0301", "test", "Nouvelle", "nouvelle")
        val merged = ProfileCollectionRules.mergeOwnedWords(original, incoming, Locale.FRENCH)
        assertEquals(linkedSetOf("CAFÉ", "Test", "Nouvelle"), merged)
        assertEquals(merged, ProfileCollectionRules.mergeOwnedWords(merged, incoming, Locale.FRENCH))
    }

    @Test fun collisionNamesAreBoundedAndDoNotSplitUnicode() {
        val maxName = "🐈".repeat(1024)
        assertTrue(ProfileCollectionRules.validName(maxName))
        val first = ProfileCollectionRules.importedName(maxName, 1)
        val later = ProfileCollectionRules.importedName(maxName, 1024)
        assertTrue(ProfileCollectionRules.validName(first))
        assertTrue(ProfileCollectionRules.validName(later))
        assertTrue(ProfileCollectionRules.matchesImportedName(first, maxName))
        assertTrue(ProfileCollectionRules.matchesImportedName(later, maxName))
        assertTrue(ProfileCollectionRules.matchesImportedName("Mixed (IMPORTED 2)", "mixed"))
        assertFalse(ProfileCollectionRules.matchesImportedName("Other (imported)", "mixed"))
        assertFalse(ProfileCollectionRules.validName("x\u0000"))
    }

    @Test fun jsonDepthGuardIgnoresEscapedBracketsButRejectsNestingAndUnclosedInput() {
        ProfileCollectionRules.checkThemeJsonDepth("""{"name":"[{}] \"","fill":[1,2],"number":-2.5E+3,"true":true,"nil":null}""")
        val validDepth = """{"x":""" + "[".repeat(15) + "0" + "]".repeat(15) + "}"
        ProfileCollectionRules.checkThemeJsonDepth(validDepth)
        for (invalid in listOf(
            """{"x":""" + "[".repeat(16) + "0" + "]".repeat(16) + "}",
            """{"x":"unterminated}""", "}}", "[", """{"x":0} trailing""",
            """{'name':'value'}""", """{name:"value"}""",
            """{"x":/* comment */0}""", """{"x"://comment""" + "\n0}",
            """{"x":#comment""" + "\n0}", """{"x"=0}""", """{"x":0;"y":1}""",
            """{"x":TRUE}""", """{"x":+1}""", """{"x":01}""",
            """{"x":1.}""", """{"x":0e}""", """{"x":1e+}""",
            """{"x":[1,]}""", """{"x":[,1]}""", """{"x":0,}""",
            """{"x":"\q"}""", """{"x":"\uNNNN"}""", """{"x":"line""" + "\n" + """break"}""",
            """{"x":[1}""",
        )) {
            try {
                ProfileCollectionRules.checkThemeJsonDepth(invalid)
                fail("Non-strict or unbounded JSON accepted")
            } catch (_: IllegalArgumentException) {}
        }
    }

    @Test fun emoteEditKeepsExactWhitespaceAndRejectsMissingOrOtherDuplicates() {
        val custom = setOf("  🦊  ", "(o_o)!")
        assertNull(EmoteCatalog.editIssue("  🦊  ", "  🦊  ", custom))
        assertNull(EmoteCatalog.editIssue("  🦊  ", " 🦊 ", custom))
        assertEquals(EmoteCatalog.SaveIssue.MISSING, EmoteCatalog.editIssue("missing", "(^_^)", custom))
        assertEquals(EmoteCatalog.SaveIssue.DUPLICATE, EmoteCatalog.editIssue("  🦊  ", "(o_o)!", custom))
        assertEquals(EmoteCatalog.SaveIssue.DUPLICATE, EmoteCatalog.editIssue("  🦊  ", "(◕‿◕)", custom))
        assertEquals(EmoteCatalog.SaveIssue.INVALID_TEXT, EmoteCatalog.editIssue("  🦊  ", "bad\u0000", custom))
        assertEquals(EmoteCatalog.SaveIssue.BLANK, EmoteCatalog.editIssue("  🦊  ", "\t\n", custom))
        assertEquals(EmoteCatalog.SaveIssue.TOO_LONG, EmoteCatalog.editIssue("  🦊  ", "x".repeat(4097), custom))
        EmoteCatalog.validateBackup(custom.toList())
    }
}
