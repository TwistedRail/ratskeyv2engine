package com.ratskey.v2.ime

import android.text.InputType
import org.junit.Assert.*
import org.junit.Test

class TypingPreferencesTest {
    private fun text(variation: Int = 0) =
        EditorPolicy.from(InputType.TYPE_CLASS_TEXT or variation, 0)

    @Test fun defaultProfilesPreserveCurrentBehavior() {
        val preferences = TypingPreferences()
        assertEquals(FormattingOptions(), preferences.effective(text()))
        assertEquals(FormattingOptions.DISABLED,
            preferences.effective(text(InputType.TYPE_TEXT_VARIATION_URI)))
        assertEquals(FormattingOptions.DISABLED,
            preferences.effective(text(InputType.TYPE_TEXT_VARIATION_EMAIL_ADDRESS)))
    }

    @Test fun websiteAndEmailSettingsAreIndependent() {
        val preferences = TypingPreferences(
            web = FormattingOptions.DISABLED.copy(spaceAfterSwipe = true),
            email = FormattingOptions.DISABLED.copy(spaceAfterPunctuation = true),
        )
        val web = preferences.effective(text(InputType.TYPE_TEXT_VARIATION_URI))
        val email = preferences.effective(text(InputType.TYPE_TEXT_VARIATION_EMAIL_ADDRESS))
        assertTrue(web.spaceAfterSwipe)
        assertFalse(web.spaceAfterPunctuation)
        assertFalse(email.spaceAfterSwipe)
        assertTrue(email.spaceAfterPunctuation)
        assertTrue(preferences.effective(text()).correctTypedWords)
    }

    @Test fun passwordsAndNumericFieldsIgnoreAllFormattingOverrides() {
        val enabled = FormattingOptions(true, true, true, true, true)
        val preferences = TypingPreferences(enabled, enabled, enabled)
        for (type in listOf(
            InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_VARIATION_PASSWORD,
            InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_VARIATION_VISIBLE_PASSWORD,
            InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_VARIATION_WEB_PASSWORD,
            InputType.TYPE_CLASS_NUMBER or InputType.TYPE_NUMBER_VARIATION_PASSWORD,
            InputType.TYPE_CLASS_NUMBER, InputType.TYPE_CLASS_PHONE)) {
            assertEquals(FormattingOptions.DISABLED, preferences.effective(EditorPolicy.from(type, 0)))
        }
    }

    @Test fun noSuggestionsStillProtectsTypedCorrectionButNotSpacing() {
        val preferences = TypingPreferences(web = FormattingOptions())
        val policy = text(InputType.TYPE_TEXT_VARIATION_URI or InputType.TYPE_TEXT_FLAG_NO_SUGGESTIONS)
        assertFalse(preferences.effective(policy).correctTypedWords)
        assertTrue(preferences.effective(policy).spaceAfterSwipe)
    }

    @Test fun legacyKeysAndIndependentAddressKeysAreStable() {
        assertEquals("auto_correct", FormattingOption.CORRECTION.key(FormattingContext.NORMAL))
        assertEquals("auto_space", FormattingOption.PUNCTUATION_SPACE.key(FormattingContext.NORMAL))
        assertNotEquals(FormattingOption.SWIPE_SPACE.key(FormattingContext.WEB),
            FormattingOption.SWIPE_SPACE.key(FormattingContext.EMAIL))
        assertTrue(FormattingOption.SWIPE_SPACE.default(FormattingContext.NORMAL))
        assertFalse(FormattingOption.SWIPE_SPACE.default(FormattingContext.WEB))
    }
    @Test fun adaptiveRankingIsGlobalEnabledByDefaultAndRespectsEditorPrivacy() {
        val preferences = TypingPreferences()
        assertTrue(preferences.adaptiveWordRanking)
        assertTrue(preferences.adaptiveAllowed(text()))
        assertFalse(preferences.copy(adaptiveWordRanking = false).adaptiveAllowed(text()))
        assertFalse(preferences.adaptiveAllowed(text(InputType.TYPE_TEXT_VARIATION_URI)))
        assertFalse(preferences.adaptiveAllowed(text(InputType.TYPE_TEXT_VARIATION_EMAIL_ADDRESS)))
        assertFalse(preferences.adaptiveAllowed(text(InputType.TYPE_TEXT_VARIATION_PASSWORD)))
        assertFalse(preferences.adaptiveAllowed(text(InputType.TYPE_TEXT_FLAG_NO_SUGGESTIONS)))
        assertFalse(preferences.adaptiveAllowed(EditorPolicy.from(InputType.TYPE_CLASS_TEXT,
            android.view.inputmethod.EditorInfo.IME_FLAG_NO_PERSONALIZED_LEARNING)))
        assertTrue(TypingPreferences.isPreference(TypingPreferences.ADAPTIVE_RANKING_KEY))
        assertTrue(TypingPreferences.isPreference(TypingPreferences.ADAPTIVE_RESET_REVISION_KEY))
    }

    @Test
    fun gesturesAreIndependentAcrossFieldsAndCannotWeakenPrivacy() {
        val normal = EditorPolicy.from(InputType.TYPE_CLASS_TEXT, 0)
        val web = EditorPolicy.from(InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_VARIATION_URI, 0)
        val password = EditorPolicy.from(InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_VARIATION_PASSWORD, 0)
        val terminal = EditorPolicy.from(InputType.TYPE_NULL, 0)
        val raw = EditorPolicy.from(InputType.TYPE_NULL, 0, rawLiteralMode = true)
        val defaults = TypingPreferences()
        assertTrue(defaults.gestureAllowed(FieldGesture.PUNCTUATION, password))
        assertFalse(defaults.gestureAllowed(FieldGesture.WORD_DELETE, password))
        assertFalse(defaults.gestureAllowed(FieldGesture.TRACKPAD, password))
        assertFalse(defaults.rawLiteralMode)
        assertTrue(defaults.gestureAllowed(FieldGesture.WORD_DELETE, terminal))
        assertTrue(defaults.gestureAllowed(FieldGesture.TRACKPAD, terminal))
        assertEquals(FormattingOptions(), defaults.effective(terminal))
        assertFalse(defaults.adaptiveAllowed(terminal))
        assertEquals(FormattingOptions.DISABLED, defaults.effective(raw))
        assertFalse(defaults.gestureAllowed(FieldGesture.WORD_DELETE, raw))
        assertFalse(defaults.gestureAllowed(FieldGesture.TRACKPAD, raw))
        assertTrue(defaults.gestureAllowed(FieldGesture.DOMAIN_PICKER, web))
        assertFalse(defaults.gestureAllowed(FieldGesture.DOMAIN_PICKER, normal))
        val custom = defaults.copy(fieldGestures = mapOf(
            FieldGesture.PUNCTUATION.key(FormattingContext.PASSWORD) to false,
            FieldGesture.WORD_DELETE.key(FormattingContext.PASSWORD) to true,
            FieldGesture.TRACKPAD.key(FormattingContext.RAW) to true,
            FieldGesture.TRACKPAD.key(FormattingContext.NORMAL) to false,
            FieldGesture.DOMAIN_PICKER.key(FormattingContext.WEB) to false,
        ))
        assertFalse(custom.gestureAllowed(FieldGesture.PUNCTUATION, password))
        assertFalse(custom.gestureAllowed(FieldGesture.WORD_DELETE, password))
        assertFalse(custom.gestureAllowed(FieldGesture.TRACKPAD, raw))
        assertTrue(custom.gestureAllowed(FieldGesture.PUNCTUATION, normal))
        assertFalse(custom.gestureAllowed(FieldGesture.TRACKPAD, normal))
        assertTrue(custom.gestureAllowed(FieldGesture.TRACKPAD, web))
        assertFalse(custom.gestureAllowed(FieldGesture.DOMAIN_PICKER, web))
        assertTrue(TypingPreferences.isPreference(FieldGesture.PUNCTUATION.key(FormattingContext.PASSWORD)))
        assertTrue(TypingPreferences.isPreference(TypingPreferences.RAW_LITERAL_KEY))
    }
    @Test
    fun trackpadDecisionExplainsPolicyGateWithoutEditorContent() {
        val normal = EditorPolicy.from(InputType.TYPE_CLASS_TEXT, 0)
        val password = EditorPolicy.from(InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_VARIATION_PASSWORD, 0)
        val classless = EditorPolicy.from(InputType.TYPE_NULL, 0)
        val literal = EditorPolicy.from(InputType.TYPE_NULL, 0, rawLiteralMode = true)
        val defaults = TypingPreferences()
        val disabled = defaults.copy(fieldGestures = mapOf(FieldGesture.TRACKPAD.key(FormattingContext.RAW) to false))
        assertEquals(FieldGestureDecision.ALLOWED, defaults.gestureDecision(FieldGesture.TRACKPAD, normal))
        assertEquals(FieldGestureDecision.ALLOWED, defaults.gestureDecision(FieldGesture.TRACKPAD, classless))
        assertEquals(FieldGestureDecision.UNAVAILABLE_FIELD, defaults.gestureDecision(FieldGesture.TRACKPAD, password))
        assertEquals(FieldGestureDecision.RAW_LITERAL_MODE, defaults.gestureDecision(FieldGesture.TRACKPAD, literal))
        assertEquals(FieldGestureDecision.DISABLED_SETTING, disabled.gestureDecision(FieldGesture.TRACKPAD, classless))
        assertEquals(FieldGestureDecision.ALLOWED, disabled.gestureDecision(FieldGesture.TRACKPAD, normal))
    }

}
