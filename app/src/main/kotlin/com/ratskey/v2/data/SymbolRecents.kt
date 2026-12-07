package com.ratskey.v2.data

import android.content.Context
import org.json.JSONArray
import org.json.JSONObject

internal data class SymbolUsage(
    val entry: SymbolEntry,
    val count: Int = 1,
)

internal object SymbolUsageHistory {
    const val LIMIT = 60
    const val DEFAULT_TEXT_LIMIT = 512

    /** Move an explicit selection to the front and retain frequency for bounded local history. */
    fun record(
        history: List<SymbolUsage>,
        entry: SymbolEntry,
        maxTextLength: Int = DEFAULT_TEXT_LIMIT,
    ): List<SymbolUsage> {
        if (entry.text.isEmpty() || entry.text.length > maxTextLength) return history
        val previous = history.firstOrNull { it.entry.text == entry.text }?.count ?: 0
        val next = if (previous == Int.MAX_VALUE) previous else previous + 1
        return (listOf(SymbolUsage(entry, next)) + history.filterNot { it.entry.text == entry.text })
            .take(LIMIT)
    }

    fun remove(history: List<SymbolUsage>, text: String): List<SymbolUsage> =
        history.filterNot { it.entry.text == text }

    fun frequentlyUsed(history: List<SymbolUsage>): List<SymbolEntry> =
        history.sortedByDescending { it.count }.map { it.entry }
}

/**
 * Device-local, bounded history of deliberately inserted symbols. No query, editor text,
 * editor metadata or timestamps are stored. Call only after a permitted symbol selection.
 */
class SymbolRecents(context: Context) {
    private val preferences = context.getSharedPreferences("symbol_recents", Context.MODE_PRIVATE)
    private val modes = setOf("emoji", "unicode", "emotes")

    private fun textLimit(mode: String) = if (mode == "emotes") EmoteCatalog.MAX_TEXT_LENGTH
        else SymbolUsageHistory.DEFAULT_TEXT_LIMIT

    fun record(mode: String, entry: SymbolEntry) {
        if (mode !in modes || entry.text.isEmpty() || entry.text.length > textLimit(mode)) return
        synchronized(lock) {
            val history = SymbolUsageHistory.record(read(mode), entry, textLimit(mode))
            write(mode, history)
        }
    }

    /** Removing or renaming a library entry must not leave that exact emote in history. */
    internal fun remove(mode: String, text: String) {
        if (mode !in modes) return
        synchronized(lock) {
            val history = read(mode)
            val remaining = SymbolUsageHistory.remove(history, text)
            if (remaining != history) write(mode, remaining)
        }
    }

    private fun write(mode: String, history: List<SymbolUsage>) {
        val json = JSONArray()
        history.forEach {
            json.put(JSONObject().apply {
                put("text", it.entry.text)
                put("description", it.entry.description.take(512))
                put("count", it.count)
            })
        }
        preferences.edit().putString(mode, json.toString()).apply()
    }

    fun recent(mode: String): List<SymbolEntry> = synchronized(lock) { read(mode).map { it.entry } }

    fun frequent(mode: String): List<SymbolEntry> = synchronized(lock) {
        SymbolUsageHistory.frequentlyUsed(read(mode))
    }

    private fun read(mode: String): List<SymbolUsage> {
        if (mode !in modes) return emptyList()
        return runCatching {
            val json = JSONArray(preferences.getString(mode, "[]") ?: "[]")
            buildList {
                for (i in 0 until minOf(json.length(), SymbolUsageHistory.LIMIT)) {
                    val item = json.optJSONObject(i) ?: continue
                    val text = item.optString("text").takeIf { it.isNotEmpty() && it.length <= textLimit(mode) }
                        ?: continue
                    if (none { usage: SymbolUsage -> usage.entry.text == text }) {
                        add(SymbolUsage(
                            SymbolEntry(text, item.optString("description")),
                            item.optInt("count", 1).coerceAtLeast(1),
                        ))
                    }
                }
            }
        }.getOrDefault(emptyList())
    }

    private companion object {
        val lock = Any()
    }
}
