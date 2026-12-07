package com.ratskey.v2.ime

import android.content.SharedPreferences

enum class FormattingContext(val prefix: String, val title: String) {
    NORMAL("", "Normal text"),
    WEB("web_", "Web address fields"),
    EMAIL("email_", "Email address fields"),
    PASSWORD("password_", "Password fields"),
    RAW("raw_", "Terminal / unclassified fields"),
    NUMBER("number_", "Number and date fields"),
    PHONE("phone_", "Phone fields");

    val allowsFormatting: Boolean get() = this in setOf(NORMAL, WEB, EMAIL, RAW)

    companion object {
        fun forPolicy(policy: EditorPolicy) = when {
            policy.password -> PASSWORD
            policy.classless -> RAW
            policy.numeric -> NUMBER
            policy.phone -> PHONE
            policy.webAddress -> WEB
            policy.address -> EMAIL
            else -> NORMAL
        }
    }
}

/** Individual shortcuts; security constraints are fixed regardless of persisted preferences. */
enum class FieldGesture(val preference: String, val label: String) {
    PUNCTUATION("punctuation_gesture", "Period punctuation gesture"),
    WORD_DELETE("word_delete_gesture", "Hold or swipe Backspace to delete words"),
    TRACKPAD("trackpad_gesture", "Hold Space for cursor trackpad"),
    DOMAIN_PICKER("domain_picker", "Hold period for website endings"),
    ;

    fun key(context: FormattingContext) = context.prefix + preference
    fun available(context: FormattingContext) = when (this) {
        PUNCTUATION -> true
        WORD_DELETE, TRACKPAD -> context != FormattingContext.PASSWORD
        DOMAIN_PICKER -> context == FormattingContext.WEB
    }
    fun default(context: FormattingContext) = available(context)
}

enum class FieldGestureDecision { ALLOWED, RAW_LITERAL_MODE, UNAVAILABLE_FIELD, DISABLED_SETTING }

enum class FormattingOption(val preference: String, val label: String, val normalDefault: Boolean) {
    CORRECTION("auto_correct", "Correct typed words", true),
    CAPITALIZATION("auto_cap", "Automatic capitalization", true),
    SWIPE_SPACE("swipe_space", "Space after swiped words", true),
    PUNCTUATION_SPACE("auto_space", "Space after punctuation", false),
    DOUBLE_SPACE("double_space_period", "Double space inserts a period", true);

    fun key(context: FormattingContext) = context.prefix + preference
    fun default(context: FormattingContext) = (context == FormattingContext.NORMAL || context == FormattingContext.RAW) && normalDefault
}

data class FormattingOptions(
    val spaceAfterSwipe: Boolean = true,
    val spaceAfterPunctuation: Boolean = false,
    val capitalize: Boolean = true,
    val correctTypedWords: Boolean = true,
    val doubleSpacePeriod: Boolean = true,
) {
    companion object {
        val DISABLED = FormattingOptions(false, false, false, false, false)
    }
}

/** Persisted preferences are independent of the editor's security and capability policy. */
data class TypingPreferences(
    val normal: FormattingOptions = FormattingOptions(),
    val web: FormattingOptions = FormattingOptions.DISABLED,
    val email: FormattingOptions = FormattingOptions.DISABLED,
    val adaptiveWordRanking: Boolean = true,
    val adaptiveResetRevision: Long = 0L,
    val fieldGestures: Map<String, Boolean> = emptyMap(),
    val terminal: FormattingOptions = FormattingOptions(),
    val rawLiteralMode: Boolean = false,
) {
    fun adaptiveAllowed(policy: EditorPolicy): Boolean =
        adaptiveWordRanking && policy.learning && !policy.literal && !policy.address

    fun gestureDecision(gesture: FieldGesture, policy: EditorPolicy): FieldGestureDecision {
        val context = FormattingContext.forPolicy(policy)
        return when {
            policy.raw && gesture != FieldGesture.PUNCTUATION -> FieldGestureDecision.RAW_LITERAL_MODE
            !gesture.available(context) -> FieldGestureDecision.UNAVAILABLE_FIELD
            !(fieldGestures[gesture.key(context)] ?: gesture.default(context)) -> FieldGestureDecision.DISABLED_SETTING
            else -> FieldGestureDecision.ALLOWED
        }
    }

    fun gestureAllowed(gesture: FieldGesture, policy: EditorPolicy): Boolean =
        gestureDecision(gesture, policy) == FieldGestureDecision.ALLOWED

    fun effective(policy: EditorPolicy): FormattingOptions {
        if (policy.literal || policy.password) return FormattingOptions.DISABLED
        val requested = when {
            policy.classless -> terminal
            policy.webAddress -> web
            policy.address -> email
            else -> normal
        }
        return if (!policy.suggestions && requested.correctTypedWords)
            requested.copy(correctTypedWords = false)
        else requested
    }

    companion object {
        const val RAW_LITERAL_KEY = "raw_literal_mode"
        const val ADAPTIVE_RANKING_KEY = "adaptive_word_ranking"
        const val ADAPTIVE_RESET_REVISION_KEY = "adaptive_word_ranking_reset_revision"

        fun isPreference(key: String?) =
            key == RAW_LITERAL_KEY || key == ADAPTIVE_RANKING_KEY || key == ADAPTIVE_RESET_REVISION_KEY ||
            FormattingContext.entries.any { context ->
                (context.allowsFormatting && FormattingOption.entries.any { it.key(context) == key }) ||
                    FieldGesture.entries.any { it.available(context) && it.key(context) == key }
            }

        fun read(prefs: SharedPreferences): TypingPreferences {
            fun readContext(context: FormattingContext): FormattingOptions {
                fun enabled(option: FormattingOption) =
                    prefs.getBoolean(option.key(context), option.default(context))
                return FormattingOptions(
                    spaceAfterSwipe = enabled(FormattingOption.SWIPE_SPACE),
                    spaceAfterPunctuation = enabled(FormattingOption.PUNCTUATION_SPACE),
                    capitalize = enabled(FormattingOption.CAPITALIZATION),
                    correctTypedWords = enabled(FormattingOption.CORRECTION),
                    doubleSpacePeriod = enabled(FormattingOption.DOUBLE_SPACE),
                )
            }
            return TypingPreferences(
                readContext(FormattingContext.NORMAL),
                readContext(FormattingContext.WEB),
                readContext(FormattingContext.EMAIL),
                prefs.getBoolean(ADAPTIVE_RANKING_KEY, true),
                prefs.getLong(ADAPTIVE_RESET_REVISION_KEY, 0L),
                FormattingContext.entries.flatMap { context ->
                    FieldGesture.entries.filter { it.available(context) }.map { gesture ->
                        gesture.key(context) to prefs.getBoolean(gesture.key(context), gesture.default(context))
                    }
                }.toMap(),
                readContext(FormattingContext.RAW),
                prefs.getBoolean(RAW_LITERAL_KEY, false),
            )
        }
    }
}
