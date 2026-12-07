package com.ratskey.v2.data.profile

import com.ratskey.engine.DictionaryWordKey
import com.ratskey.v2.ime.FieldGesture
import com.ratskey.v2.ime.FormattingContext
import com.ratskey.v2.ime.FormattingOption
import com.ratskey.v2.ime.TypingPreferences
import com.ratskey.v2.layout.KeyboardSelection
import com.ratskey.v2.ui.KeyboardDisplayBar
import com.ratskey.v2.ui.KeyboardHeightPolicy
import com.ratskey.v2.ui.KeyboardTypography
import com.ratskey.v2.ui.settings.designsystem.SettingsTokens
import java.util.Locale

/** Shared pure validation/merge rules; no Android preference reads during validation. */
internal object ProfileCollectionRules {
    const val MAX_NAME_BYTES = 4096
    const val MAX_THEME_JSON_BYTES = 256 * 1024

    fun validName(value: String) = value.isNotBlank() &&
        value.length <= MAX_NAME_BYTES &&
        value.toByteArray(Charsets.UTF_8).size <= MAX_NAME_BYTES &&
        ProfileArchiveValidation.isPersistableText(value)

    /** Reserve room for collision suffix without splitting supplementary characters. */
    fun importedName(source: String, ordinal: Int): String {
        require(validName(source) && ordinal >= 1)
        val suffix = if (ordinal == 1) " (imported)" else " (imported $ordinal)"
        val limit = MAX_NAME_BYTES - suffix.length
        var bytes = 0
        var end = 0
        while (end < source.length) {
            val cp = source.codePointAt(end)
            val width = when {
                cp <= 0x7f -> 1
                cp <= 0x7ff -> 2
                cp <= 0xffff -> 3
                else -> 4
            }
            if (bytes + width > limit) break
            bytes += width
            end += Character.charCount(cp)
        }
        return source.substring(0, end) + suffix
    }

    fun matchesImportedName(actual: String, source: String): Boolean {
        if (actual.equals(source, ignoreCase = true)) return true
        if (actual.endsWith(" (imported)", ignoreCase = true) &&
            actual.equals(importedName(source, 1), ignoreCase = true)) return true
        if (!actual.endsWith(')')) return false
        val start = actual.lastIndexOf(" (imported ", ignoreCase = true)
        if (start < 0) return false
        val ordinal = actual.substring(start + " (imported ".length, actual.lastIndex).toIntOrNull() ?: return false
        return ordinal > 1 && actual.equals(importedName(source, ordinal), ignoreCase = true)
    }

    /** Require strict JSON before Android's lenient, recursively descending JSONObject parser. */
    fun checkThemeJsonDepth(json: String) {
        require(json.length <= MAX_THEME_JSON_BYTES &&
            json.toByteArray(Charsets.UTF_8).size <= MAX_THEME_JSON_BYTES &&
            ProfileArchiveValidation.isPersistableText(json)) { "Invalid theme record" }
        ThemeJsonPreflight(json).check()
    }

    /** Recursion is allowed only after checking the next container against a fixed depth cap. */
    private class ThemeJsonPreflight(private val text: String) {
        private var index = 0

        private fun invalid(): Nothing = throw IllegalArgumentException("Invalid theme record")
        private fun peek(): Char? = text.getOrNull(index)
        private fun take(char: Char): Boolean {
            if (peek() != char) return false
            index++
            return true
        }
        private fun expect(char: Char) { if (!take(char)) invalid() }

        private fun whitespace() {
            while (peek() == ' ' || peek() == '\t' || peek() == '\n' || peek() == '\r') index++
        }

        fun check() {
            whitespace()
            // The ThemeStore record must be a single JSON object.
            if (peek() != '{') invalid()
            value(0)
            whitespace()
            if (index != text.length) invalid()
        }

        private fun value(depth: Int) {
            whitespace()
            when (peek() ?: invalid()) {
                '{', '[' -> {
                    require(depth < 16) { "Invalid theme nesting" }
                    if (take('{')) objectBody(depth + 1)
                    else {
                        expect('[')
                        arrayBody(depth + 1)
                    }
                }
                '"' -> string()
                't' -> literal("true")
                'f' -> literal("false")
                'n' -> literal("null")
                '-', in '0'..'9' -> number()
                // No comments, single quotes, bare keys or custom literals.
                else -> invalid()
            }
        }

        private fun objectBody(depth: Int) {
            whitespace()
            if (take('}')) return
            while (true) {
                whitespace()
                string()
                whitespace()
                expect(':')
                value(depth)
                whitespace()
                if (take('}')) return
                expect(',')
            }
        }

        private fun arrayBody(depth: Int) {
            whitespace()
            if (take(']')) return
            while (true) {
                value(depth)
                whitespace()
                if (take(']')) return
                expect(',')
            }
        }

        private fun string() {
            expect('"')
            while (true) {
                val char = peek() ?: invalid()
                index++
                when {
                    char == '"' -> return
                    char == '\\' -> {
                        val escape = peek() ?: invalid()
                        index++
                        when (escape) {
                            '"', '\\', '/', 'b', 'f', 'n', 'r', 't' -> Unit
                            'u' -> repeat(4) {
                                val hex = peek() ?: invalid()
                                if (hex !in '0'..'9' && hex !in 'a'..'f' && hex !in 'A'..'F') invalid()
                                index++
                            }
                            else -> invalid()
                        }
                    }
                    char.code < 0x20 -> invalid()
                }
            }
        }

        private fun literal(value: String) {
            if (!text.startsWith(value, index)) invalid()
            index += value.length
        }

        private fun digits(): Boolean {
            val start = index
            while (peek()?.let { it in '0'..'9' } == true) index++
            return index > start
        }

        private fun number() {
            take('-')
            if (!take('0') && !digits()) invalid()
            if (take('.') && !digits()) invalid()
            if (take('e') || take('E')) {
                if (!take('+')) take('-')
                if (!digits()) invalid()
            }
            // Any unexpected suffix is rejected by the enclosing object/array grammar.
        }
    }

    /** Never replace local literals by imported case-/normalization-equivalent spellings. */
    fun mergeOwnedWords(existing: Set<String>, incoming: List<String>, locale: Locale): Set<String> {
        val result = LinkedHashSet(existing)
        val normalized = existing.mapTo(HashSet()) { DictionaryWordKey.normalize(it, locale) }
        incoming.forEach { if (normalized.add(DictionaryWordKey.normalize(it, locale))) result.add(it) }
        return result
    }
}

/** The only keyboard_preference values that can enter or leave profile backup. */
internal class ProfileSettingsRules(languages: Set<String>, latinLanguages: Set<String>) {
    private data class Rule(val default: Any, val accepts: (Any) -> Boolean)
    private val rules = linkedMapOf<String, Rule>()

    init {
        require("en" in languages && latinLanguages.all { it in languages })
        fun string(key: String, default: String, choices: Set<String>) {
            rules[key] = Rule(default) { it is String && it in choices }
        }
        fun boolean(key: String, default: Boolean) {
            rules[key] = Rule(default) { it is Boolean }
        }
        fun int(key: String, default: Int, range: IntRange) {
            rules[key] = Rule(default) { it is Int && it in range }
        }
        string("language", "en", languages)
        string("previous_language", "en", languages)
        latinLanguages.sorted().forEach { string("layout_$it", "default", KeyboardSelection.choices.keys) }
        string("picker_density", "compact", setOf("compact", "comfortable"))
        string(SettingsTokens.DARK_MODE, "dark", setOf("dark", "light", "system"))
        boolean("key_sound", false)
        boolean("key_vibration", false)
        boolean(KeyboardDisplayBar.SYSTEM_CONTROLS_KEY, true)
        boolean(SettingsTokens.FOLLOW_THEME_ACCENT, false)
        boolean(TypingPreferences.RAW_LITERAL_KEY, false)
        boolean(TypingPreferences.ADAPTIVE_RANKING_KEY, true)
        FormattingContext.entries.forEach { context ->
            if (context.allowsFormatting) FormattingOption.entries.forEach {
                boolean(it.key(context), it.default(context))
            }
            FieldGesture.entries.filter { it.available(context) }.forEach {
                boolean(it.key(context), it.default(context))
            }
        }
        int(KeyboardTypography.KEY, KeyboardTypography.DEFAULT_KEY_SP,
            KeyboardTypography.MIN_KEY_SP..KeyboardTypography.MAX_KEY_SP)
        int(KeyboardTypography.HINT, 12, 9..16)
        int(KeyboardTypography.CANDIDATE, 18, 14..24)
        int(KeyboardTypography.TOOLBAR, 15, 12..19)
        int(KeyboardHeightPolicy.PORTRAIT_KEY, 0, KeyboardHeightPolicy.SMALLEST..KeyboardHeightPolicy.LARGEST)
        int(KeyboardHeightPolicy.LANDSCAPE_KEY, 0, KeyboardHeightPolicy.SMALLEST..KeyboardHeightPolicy.LARGEST)
        rules[SettingsTokens.CUSTOM_ACCENT] = Rule(SettingsTokens.DEFAULT_ACCENT) {
            it is Int && it ushr 24 == 255
        }
    }

    fun validate(values: Map<String, Any>) {
        require(values.all { (key, value) -> rules[key]?.accepts?.invoke(value) == true }) {
            "Unknown or invalid profile setting"
        }
    }

    /** Export effective settings, so absent defaults also restore faithfully over another device. */
    fun snapshot(stored: Map<String, *>): Map<String, Any> {
        val result = rules.mapValuesTo(linkedMapOf()) { (key, rule) ->
            stored[key]?.takeIf(rule.accepts) ?: rule.default
        }
        // Match actual read-time clamping and legacy font migration; do not export legacy keys.
        result[KeyboardTypography.KEY] = KeyboardTypography.resolveKeySize(
            stored[KeyboardTypography.KEY] as? Int, stored["font_key"] as? Int)
        result[KeyboardTypography.HINT] = (stored[KeyboardTypography.HINT] as? Int ?: 12).coerceIn(9, 16)
        result[KeyboardTypography.CANDIDATE] =
            (stored[KeyboardTypography.CANDIDATE] as? Int ?: 18).coerceIn(14, 24)
        result[KeyboardTypography.TOOLBAR] =
            (stored[KeyboardTypography.TOOLBAR] as? Int ?: 15).coerceIn(12, 19)
        result[SettingsTokens.CUSTOM_ACCENT] =
            (stored[SettingsTokens.CUSTOM_ACCENT] as? Int ?: SettingsTokens.DEFAULT_ACCENT) or 0xff000000.toInt()
        return result
    }
}
