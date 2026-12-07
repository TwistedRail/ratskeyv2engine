package com.ratskey.v2.ime

import com.ratskey.engine.WordCandidate

/** Bounded, ephemeral editor-session records; offsets and lengths are UTF-16, just like Android. */
internal class SwipeEvaluationLedger(
    private val limit: Int = Int.MAX_VALUE,
    private val byteBudget: Int = DEFAULT_BYTE_BUDGET,
) {
    companion object {
        const val MAX_WORD = 128
        const val DEFAULT_BYTE_BUDGET = 2 * 1024 * 1024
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
        // Deliberately conservative accounting for the entry/list/array, strings,
        // candidate objects and references; not an ART heap measurement.
        val estimatedBytes = 256 + 2 * word.length +
            alternatives.sumOf { 96 + 2 * it.word.length }
    }

    // In document order: binary search and append-only edits avoid scanning
    // the growing history on each key. FIFO age is the monotonic record id.
    private val entries = ArrayList<Entry>()
    private var nextId = 0L
    var estimatedBytes = 0
        private set
    var evicted = 0L
        private set
    val isEmpty get() = entries.isEmpty()

    init {
        require(limit > 0 && byteBudget > 0)
    }

    private fun lowerBound(start: Int): Int {
        var lo = 0
        var hi = entries.size
        while (lo < hi) {
            val mid = (lo + hi) ushr 1
            if (entries[mid].start < start) lo = mid + 1 else hi = mid
        }
        return lo
    }

    private fun removeAt(index: Int) {
        estimatedBytes -= entries.removeAt(index).estimatedBytes
    }

    private fun put(entry: Entry): Entry? {
        if (entry.estimatedBytes > byteBudget) return null
        entries.add(lowerBound(entry.start), entry)
        estimatedBytes += entry.estimatedBytes
        while (entries.size > limit || estimatedBytes > byteBudget) {
            // Offset order can change during edits; oldest means insertion age.
            var oldest = 0
            for (i in 1 until entries.size) if (entries[i].id < entries[oldest].id) oldest = i
            removeAt(oldest)
            evicted++
        }
        return entry
    }

    fun add(start: Int, word: String, alternatives: List<WordCandidate>, revision: Long, swipe: Boolean = true): Entry? {
        if (start < 0 || word.isEmpty() || word.length > MAX_WORD || start > Int.MAX_VALUE - word.length) return null
        val bounded = boundedCandidates(word, alternatives)
        if (bounded.size < 2) return null
        val entry = Entry(++nextId, start, word, bounded, revision, swipe = swipe)
        if (entry.estimatedBytes > byteBudget) return null
        var i = lowerBound(start)
        if (i > 0 && entries[i - 1].end > start) i--
        while (i < entries.size && entries[i].start < entry.end) removeAt(i)
        return put(entry)
    }

    /** Prefer the word ending at the cursor over one starting there; exclude whitespace. */
    fun at(cursor: Int): Entry? {
        val i = lowerBound(cursor)
        if (i > 0 && entries[i - 1].end >= cursor) return entries[i - 1]
        return entries.getOrNull(i)?.takeIf { it.start == cursor }
    }

    fun remove(entry: Entry) {
        val index = lowerBound(entry.start)
        if (entries.getOrNull(index) == entry) removeAt(index)
    }

    fun clear() {
        entries.clear()
        entries.trimToSize()
        estimatedBytes = 0
    }

    fun edit(start: Int, end: Int, insertedLength: Int) {
        if (start < 0 || end < start || insertedLength < 0) return clear()
        val delta = insertedLength.toLong() - (end - start)
        var i = lowerBound(start)
        if (i > 0 && entries[i - 1].end > start) i--
        // A same-length edit only invalidates overlaps, not the whole suffix.
        while (i < entries.size) {
            val entry = entries[i]
            when {
                entry.end <= start -> i++
                entry.start >= end -> {
                    if (delta == 0L) break
                    val offset = entry.start.toLong() + delta
                    if (offset !in 0..(Int.MAX_VALUE - entry.word.length).toLong()) removeAt(i)
                    else entries[i++] = entry.copy(start = offset.toInt())
                }
                else -> removeAt(i)
            }
        }
    }

    fun replace(entry: Entry, word: String): Entry? {
        if (entries.getOrNull(lowerBound(entry.start)) != entry || word.isEmpty() ||
            entry.start > Int.MAX_VALUE - word.length || entry.alternatives.none { it.word == word }) return null
        val replacement = entry.copy(id = ++nextId, word = word, corrected = true)
        edit(entry.start, entry.end, word.length)
        return put(replacement)
    }
}
