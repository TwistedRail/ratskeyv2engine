package com.ratskey.v2.data

import android.content.Context
import com.ratskey.v2.data.profile.ProfileArchiveValidation
import java.util.Locale

/** Shared local emote collection for browsing and search. Custom items remain in the legacy store. */
class EmoteCatalog(context: Context) {
    private val preferences = context.getSharedPreferences("emotes", Context.MODE_PRIVATE)

    internal fun customSnapshot(): Set<String> = synchronized(lock) {
        preferences.getStringSet("custom", emptySet()).orEmpty().toSet()
    }

    fun page(
        query: String, offset: Int = 0, count: Int = 144, customOnly: Boolean = false,
        firstCustom: String? = null,
    ): List<SymbolEntry> =
        entries(query, customSnapshot(), customOnly, firstCustom)
            .drop(offset.coerceAtLeast(0)).take(count.coerceAtLeast(0))

    internal fun issue(text: String): SaveIssue? = synchronized(lock) {
        issue(text, preferences.getStringSet("custom", emptySet()).orEmpty())
    }

    internal enum class SaveIssue { BLANK, TOO_LONG, DUPLICATE, MISSING, INVALID_TEXT }

    /** Save only from an explicitly labeled user action; never from ordinary query typing. */
    fun save(text: String): Boolean {
        synchronized(lock) {
            val current = preferences.getStringSet("custom", emptySet()).orEmpty()
            if (issue(text, current) != null) return false
            val values = current.toMutableSet().apply { add(text) }
            preferences.edit().putStringSet("custom", values).apply()
            return true
        }
    }

    internal fun isCustomEntry(entry: SymbolEntry): Boolean = synchronized(lock) {
        entry.description == CUSTOM_DESCRIPTION &&
            entry.text in preferences.getStringSet("custom", emptySet()).orEmpty()
    }

    internal fun isStaleCustomEntry(entry: SymbolEntry): Boolean = synchronized(lock) {
        entry.description == CUSTOM_DESCRIPTION &&
            entry.text !in preferences.getStringSet("custom", emptySet()).orEmpty()
    }

    internal fun editIssue(original: String, text: String): SaveIssue? = synchronized(lock) {
        val current = preferences.getStringSet("custom", emptySet()).orEmpty()
        editIssue(original, text, current)
    }

    /** Existing custom entries only; never edit a built-in or replace a different custom entry. */
    internal fun replace(original: String, text: String): Boolean = synchronized(lock) {
        val current = preferences.getStringSet("custom", emptySet()).orEmpty().toSet()
        if (editIssue(original, text, current) != null) return@synchronized false
        if (original == text) return@synchronized true
        // Mirror save(): immediate atomic in-process update, asynchronous disk
        // persistence. These explicit actions run on the IME input/view thread.
        preferences.edit().putStringSet("custom", (current - original) + text).apply()
        true
    }

    internal fun remove(text: String): Boolean = synchronized(lock) {
        val current = preferences.getStringSet("custom", emptySet()).orEmpty().toSet()
        if (text !in current) return@synchronized false
        preferences.edit().putStringSet("custom", current - text).apply()
        true
    }

    /** Preserve exact custom text including legacy saved copies of built-in emotes. */
    internal fun mergeBackup(custom: List<String>): Boolean {
        validateBackup(custom)
        return synchronized(lock) {
            val current = preferences.getStringSet("custom", emptySet()).orEmpty().toSet()
            val next = current + custom
            next == current || commitCustom(current, next)
        }
    }

    private fun commitCustom(previous: Set<String>, next: Set<String>): Boolean {
        val existed = preferences.contains("custom")
        if (preferences.edit().putStringSet("custom", next).commit()) return true
        val rollback = preferences.edit()
        if (existed) rollback.putStringSet("custom", previous)
        else rollback.remove("custom")
        rollback.commit()
        return false
    }

    companion object {
        private val lock = Any()
        // Bound one entry in UTF-16 code units; the full string is stored unchanged.
        internal const val MAX_TEXT_LENGTH = 4096
        private const val COMPACT_PREVIEW_LENGTH = 160

        /** Compact list/strip labels are bounded independently of the saved artwork. */
        internal fun compactPreview(text: String): String {
            if (text.length <= COMPACT_PREVIEW_LENGTH) return text
            val limit = COMPACT_PREVIEW_LENGTH
            val end = if (Character.isHighSurrogate(text[limit - 1]) &&
                Character.isLowSurrogate(text[limit])) limit - 1 else limit
            return text.substring(0, end) + "…"
        }
        private const val CUSTOM_DESCRIPTION = "Custom text emote"

        // Original combinations of ordinary characters; preserve the five existing favorites.
        private val defaults = listOf(
            SymbolEntry("(◕‿◕)", "Happy face · smile"),
            SymbolEntry("¯\\_(ツ)_/¯", "Shrug · unsure"),
            SymbolEntry("(╯°□°）╯︵ ┻━┻", "Table flip · frustrated"),
            SymbolEntry("ʕ•ᴥ•ʔ", "Bear · animal"),
            SymbolEntry("(ง •̀_•́)ง", "Determined · action"),
            SymbolEntry("(˶ᵔ ᵕ ᵔ˶)", "Happy · smile"),
            SymbolEntry("( •̀ ᴗ •́ )", "Proud · confidence"),
            SymbolEntry("(◠‿◠)ノ", "Wave · greeting"),
            SymbolEntry("(´•ᴗ•`)", "Shy · warm"),
            SymbolEntry("(•‿•)♡", "Heart · affection"),
            SymbolEntry("(._.)", "Quiet · sad"),
            SymbolEntry("( ; _ ; )", "Cry · tears"),
            SymbolEntry("(・_・?)", "Confused · question"),
            SymbolEntry("(o_o)", "Surprised · stare"),
            SymbolEntry("(－_－) zz", "Sleep · tired"),
            SymbolEntry("(¬_¬)", "Skeptical · side eye"),
            SymbolEntry("(＾▽＾)/", "Celebrate · joy"),
            SymbolEntry("(人 •͈ᴗ•͈)", "Thanks · gratitude"),
            SymbolEntry("(つ・ω・)つ", "Hug · embrace"),
            SymbolEntry("(^_^)b", "Approve · thumbs up"),
            SymbolEntry("(・_・)ゝ", "Salute · respect"),
            SymbolEntry("(・ω・)", "Cat · animal"),
            SymbolEntry("U・ᴥ・U", "Dog · animal"),
            SymbolEntry("(•ө•)", "Bird · animal"),
            SymbolEntry("<(•.•)>", "Little friend · bird"),
            SymbolEntry("★彡(•‿•)", "Star · magic"),
            SymbolEntry("(~˘▾˘)~", "Dance · music"),
            SymbolEntry("♪(•̀ω•́)♪", "Music · happy"),
            SymbolEntry("( •́ .̫ •̀ )", "Worried · concerned"),
            SymbolEntry("✿(◕ᴗ◕)", "Flower · spring"),
        )

        internal fun issue(text: String, custom: Set<String>): SaveIssue? = when {
            text.isBlank() -> SaveIssue.BLANK
            text.length > MAX_TEXT_LENGTH -> SaveIssue.TOO_LONG
            !ProfileArchiveValidation.isPersistableText(text) -> SaveIssue.INVALID_TEXT
            text in custom || defaults.any { it.text == text } -> SaveIssue.DUPLICATE
            else -> null
        }

        internal fun editIssue(original: String, text: String, custom: Set<String>): SaveIssue? = when {
            original !in custom -> SaveIssue.MISSING
            original == text -> null
            else -> issue(text, custom - original)
        }

        internal fun validateBackup(custom: List<String>) {
            require(custom.toSet().size == custom.size && custom.all {
                it.isNotBlank() && it.length <= MAX_TEXT_LENGTH && ProfileArchiveValidation.isPersistableText(it)
            }) { "Invalid custom emote" }
        }

        internal fun entries(
            query: String, custom: Set<String>, customOnly: Boolean = false, firstCustom: String? = null,
        ): List<SymbolEntry> {
            val terms = query.lowercase(Locale.ROOT).split(Regex("\\s+")).filter { it.isNotEmpty() }
            val sorted = custom.sorted()
            val customEntries = (if (firstCustom != null && firstCustom in custom)
                listOf(firstCustom) + sorted.filterNot { it == firstCustom } else sorted)
                .map { SymbolEntry(it, CUSTOM_DESCRIPTION) }
            return ((if (customOnly) emptyList() else defaults) + customEntries)
                .distinctBy { it.text }
                .filter { item ->
                    val searchable = (item.text + " " + item.description).lowercase(Locale.ROOT)
                    terms.all { it in searchable }
                }
        }
    }
}
