package com.ratskey.v2.ime

import com.ratskey.engine.WordCandidate

/** Bounded, ephemeral editor-session records; offsets and lengths are UTF-16, just like Android. */
internal class SwipeEvaluationLedger(private val limit: Int = 64) {
    companion object {
        const val MAX_WORD = 128
        private const val MAX_CANDIDATES = 16

        /** Keep the chosen spelling even if it fell outside the bounded display candidates. */
        fun boundedCandidates(word: String, alternatives: List<WordCandidate>): List<WordCandidate> {
            if (word.isEmpty() || word.length > MAX_WORD) return emptyList()
            val selected = alternatives.firstOrNull { it.word == word }
                ?: WordCandidate(word, 0, -1)
            val result = ArrayList<WordCandidate>(MAX_CANDIDATES)
            for (candidate in alternatives) {
                if (result.size == MAX_CANDIDATES) break
                if (candidate.word.isNotEmpty() && candidate.word.length <= MAX_WORD &&
                    result.none { it.word == candidate.word }) result.add(candidate)
            }
            if (result.none { it.word == word }) {
                if (result.size == MAX_CANDIDATES) result.removeAt(result.lastIndex)
                result.add(selected)
            }
            return result
        }
    }

    data class Entry(
        val id: Long,
        val start: Int,
        val word: String,
        val alternatives: List<WordCandidate>,
        val revision: Long,
        val corrected: Boolean = false,
        val swipe: Boolean = true,
    ) {
        val end get() = start + word.length
    }

    private val entries = mutableListOf<Entry>()
    private var nextId = 0L
    val isEmpty get() = entries.isEmpty()

    fun add(start: Int, word: String, alternatives: List<WordCandidate>, revision: Long, swipe: Boolean = true): Entry? {
        if (start < 0 || word.isEmpty() || word.length > MAX_WORD || start > Int.MAX_VALUE - word.length) return null
        val bounded = boundedCandidates(word, alternatives)
        if (bounded.size < 2) return null
        entries.removeAll { start < it.end && it.start < start + word.length }
        val entry = Entry(++nextId, start, word, bounded, revision, swipe = swipe)
        entries.add(entry)
        if (entries.size > limit) entries.removeAt(0)
        return entry
    }

    /** Prefer the word ending at the cursor over one starting there; exclude whitespace. */
    fun at(cursor: Int): Entry? = entries.lastOrNull { cursor > it.start && cursor <= it.end }
        ?: entries.lastOrNull { cursor == it.start }

    fun remove(entry: Entry) { entries.remove(entry) }

    fun clear() { entries.clear() }

    fun edit(start: Int, end: Int, insertedLength: Int) {
        if (start < 0 || end < start || insertedLength < 0) return clear()
        val delta = insertedLength.toLong() - (end - start)
        for (i in entries.indices.reversed()) {
            val entry = entries[i]
            when {
                entry.end <= start -> Unit
                entry.start >= end -> if (delta != 0L) {
                    val offset = entry.start.toLong() + delta
                    if (offset !in 0..(Int.MAX_VALUE - entry.word.length).toLong()) entries.removeAt(i)
                    else entries[i] = entry.copy(start = offset.toInt())
                }
                else -> entries.removeAt(i)
            }
        }
    }

    fun replace(entry: Entry, word: String): Entry? {
        if (entry !in entries || word.isEmpty() || entry.start > Int.MAX_VALUE - word.length ||
            entry.alternatives.none { it.word == word }) return null
        edit(entry.start, entry.end, word.length)
        return entry.copy(id = ++nextId, word = word, corrected = true).also { entries.add(it) }
    }
}
