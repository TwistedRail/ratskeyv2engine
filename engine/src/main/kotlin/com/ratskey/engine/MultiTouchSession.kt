package com.ratskey.engine

/**
 * Independent pointer lifetime tracking. The Android adapter feeds historical and current samples
 * in timestamp order; pointer IDs are never array indices.
 */
class MultiTouchSession {
    private val active = LinkedHashMap<Int, TraceBuilder>()
    private val completed = mutableListOf<GestureTrace>()
    private var lastStart = 0L
    private var nextTag = 0
    val hasActivePointers: Boolean
        get() = active.isNotEmpty()

    fun begin(
        pointerId: Int,
        time: Long,
        x: Float,
        y: Float,
        geometry: KeyboardGeometry,
        capital: Boolean,
    ) {
        // Android can report identical timestamps for two pointer downs. Give each trace
        // a stable order without changing the timestamps of its sampled points.
        val start = if (time > lastStart) time else lastStart + 1
        lastStart = start
        val builder = TraceBuilder(nextTag++, start, geometry, capital)
        builder.acquire(x, y, time)
        active[pointerId] = builder
    }

    fun sample(pointerId: Int, x: Float, y: Float, time: Long) {
        active[pointerId]?.acquire(x, y, time)
    }

    fun end(pointerId: Int, x: Float, y: Float, time: Long, capital: Boolean): GestureTrace? {
        val builder = active.remove(pointerId) ?: return null
        builder.acquire(x, y, time)
        return builder.finish(time, capitalEnd = capital).also { completed.add(it) }
    }

    /**
     * The source IME treats a large, unbatched coordinate discontinuity as a new trace rather than
     * drawing an imaginary segment through other keys.
     */
    fun splitDiscontinuity(
        pointerId: Int,
        x: Float,
        y: Float,
        time: Long,
        geometry: KeyboardGeometry,
        capital: Boolean,
        threshold: Float,
        capitalEnd: Boolean = capital,
    ): GestureTrace? {
        val builder = active[pointerId] ?: return null
        val previous = builder.lastAcceptedPoint ?: return null
        if (distance(previous, GesturePoint(x.toInt(), y.toInt())) <= threshold) return null
        active.remove(pointerId)
        val finished = builder.finish(time - 1, capitalEnd = capitalEnd)
        completed.add(finished)
        begin(pointerId, time, x, y, geometry, capital)
        return finished
    }

    /** A plain release can be emitted now, unless an in-progress gesture needs it. */
    fun canEmitTap(trace: GestureTrace): Boolean =
        trace.keys.size == 1 && active.values.none { it.isSweep } && !isGesture(completed)

    fun discard(pointerId: Int) {
        active.remove(pointerId)
    }

    fun finishBatch(): List<GestureTrace> {
        check(active.isEmpty())
        return completed
            .sortedWith { a, b -> a.startTime.compareTo(b.startTime) }
            .also { completed.clear() }
    }

    fun reset() {
        active.clear()
        completed.clear()
    }

    companion object {
        fun isGesture(traces: List<GestureTrace>): Boolean {
            if (traces.any { it.keys.size > 1 }) return true
            val current = traces.lastOrNull() ?: return false
            for (previous in traces.dropLast(1)) {
                val overlap =
                    maxOf(
                        0L,
                        minOf(previous.endTime, current.endTime) -
                            maxOf(previous.startTime, current.startTime),
                    )
                if (
                    overlap >= 150 ||
                        (current.endTime <= previous.endTime &&
                            previous.endTime - previous.startTime > 800)
                )
                    return true
            }
            return false
        }
    }
}
