package com.ratskey.v2.data

import android.content.Context
import java.util.Locale

/** Shared local emote collection for browsing and search. Custom items remain in the legacy store. */
class EmoteCatalog(context: Context) {
    private val preferences = context.getSharedPreferences("emotes", Context.MODE_PRIVATE)

    internal fun customSnapshot(): Set<String> =
        preferences.getStringSet("custom", emptySet()).orEmpty().toSet()

    fun page(
        query: String, offset: Int = 0, count: Int = 144, customOnly: Boolean = false,
        firstCustom: String? = null,
    ): List<SymbolEntry> =
        entries(query, customSnapshot(), customOnly, firstCustom)
            .drop(offset.coerceAtLeast(0)).take(count.coerceAtLeast(0))

    internal fun issue(text: String): SaveIssue? = synchronized(lock) {
        issue(text, preferences.getStringSet("custom", emptySet()).orEmpty())
    }

    internal enum class SaveIssue { BLANK, TOO_LONG, DUPLICATE }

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

    companion object {
        private val lock = Any()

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
            text.length > 512 -> SaveIssue.TOO_LONG
            text in custom || defaults.any { it.text == text } -> SaveIssue.DUPLICATE
            else -> null
        }

        internal fun entries(
            query: String, custom: Set<String>, customOnly: Boolean = false, firstCustom: String? = null,
        ): List<SymbolEntry> {
            val terms = query.lowercase(Locale.ROOT).split(Regex("\\s+")).filter { it.isNotEmpty() }
            val sorted = custom.sorted()
            val customEntries = (if (firstCustom != null && firstCustom in custom)
                listOf(firstCustom) + sorted.filterNot { it == firstCustom } else sorted)
                .map { SymbolEntry(it, "Custom text emote") }
            return ((if (customOnly) emptyList() else defaults) + customEntries)
                .distinctBy { it.text }
                .filter { item ->
                    val searchable = (item.text + " " + item.description).lowercase(Locale.ROOT)
                    terms.all { it in searchable }
                }
        }
    }
}
