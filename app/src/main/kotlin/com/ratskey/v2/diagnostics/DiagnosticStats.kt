package com.ratskey.v2.diagnostics

/** Fixed vocabulary only: no arbitrary strings, typed contents, identifiers or per-key traces. */
internal enum class DiagnosticMetric(val domain: String, val unit: String = "count") {
    SERVICE_CREATE("lifecycle"), SERVICE_DESTROY("lifecycle"),
    NORMAL_START("lifecycle"), ADDRESS_START("lifecycle"), PRIVATE_START("lifecycle"),
    CLASSLESS_START("lifecycle"), NUMERIC_START("lifecycle"), RESTART("lifecycle"),
    RESUMED("lifecycle"), FRESH_EDITOR("lifecycle"), VIEW_START("lifecycle"),
    VIEW_REBOUND("lifecycle"), WINDOW_SHOWN("lifecycle"), VIEW_FINISH("lifecycle"),
    INPUT_FINISH("lifecycle"), SELECTION_ACK("lifecycle"),
    RECOGNITION_READY("recognition"), RECOGNITION_UNAVAILABLE("recognition"),
    RECOGNITION_FAILURE("recognition"), RECOGNITION_DURATION("recognition", "microseconds"),
    ACCEPTED("editor"), REJECTED("editor"), IPC_EXCEPTION("editor"),
    IPC_DURATION("editor", "microseconds"), UNCERTAIN_COMPOSITION("editor"),
    HEAP_USED("runtime", "bytes"), HEAP_LIMIT("runtime", "bytes"),
    TRACKPAD_HOLD_ALLOWED("trackpad"), TRACKPAD_HOLD_DENIED("trackpad"),
    TRACKPAD_BEGIN_REQUEST("trackpad"), TRACKPAD_NOT_READY("trackpad"),
    TRACKPAD_POLICY_DENIED("trackpad"), TRACKPAD_NOT_WRITABLE("trackpad"),
    TRACKPAD_NO_CONNECTION("trackpad"), TRACKPAD_SNAPSHOT_EXCEPTION("trackpad"),
    TRACKPAD_SNAPSHOT_UNAVAILABLE("trackpad"), TRACKPAD_SURROUNDING_AVAILABLE("trackpad"),
    TRACKPAD_SURROUNDING_UNAVAILABLE("trackpad"), TRACKPAD_EXTRACTED_AVAILABLE("trackpad"),
    TRACKPAD_EXTRACTED_UNAVAILABLE("trackpad"), TRACKPAD_OWNER_CHANGED("trackpad"),
    TRACKPAD_BEGIN_OK("trackpad"), TRACKPAD_BOUNDS_REQUEST_REJECTED("trackpad"),
    TRACKPAD_BOUNDS_REQUEST_EXCEPTION("trackpad"), TRACKPAD_SPATIAL_READY("trackpad"),
    TRACKPAD_SPATIAL_BYPASSED("trackpad"), TRACKPAD_SPATIAL_UNAVAILABLE("trackpad"), TRACKPAD_MOVE_INACTIVE("trackpad"),
    TRACKPAD_EDGE_INACTIVE("trackpad"), TRACKPAD_MOVE_OK("trackpad"),
    TRACKPAD_MOVE_NO_CHANGE("trackpad"), TRACKPAD_SELECTION_REJECTED("trackpad"),
    TRACKPAD_EDGE_OK("trackpad"), TRACKPAD_EDGE_NO_CHANGE("trackpad"),
    TRACKPAD_SELECT_ON("trackpad"), TRACKPAD_SELECT_OFF("trackpad"), TRACKPAD_END("trackpad"),
    TRACKPAD_BOUNDS_REQUEST_BEGIN("trackpad"), TRACKPAD_BOUNDS_CALLBACK_BEGIN("trackpad"),
    TRACKPAD_BOUNDS_CALLBACK_COMPLETE("trackpad"),
    TRACKPAD_MONITOR_ONLY("trackpad"), TRACKPAD_MONITOR_REQUEST_BEGIN("trackpad"),
    TRACKPAD_MONITOR_REQUEST_ACCEPTED("trackpad"), TRACKPAD_MONITOR_REQUEST_REJECTED("trackpad"),
    TRACKPAD_MONITOR_REQUEST_EXCEPTION("trackpad"), TRACKPAD_MONITOR_CANCEL_BEGIN("trackpad"),
    TRACKPAD_MONITOR_CANCEL_COMPLETE("trackpad"), TRACKPAD_MONITOR_CANCEL_EXCEPTION("trackpad"),
    TRACKPAD_BOUNDS_REQUEST_RETURN("trackpad"),
    TRACKPAD_GRID_DRAW_BEGIN("trackpad"), TRACKPAD_GRID_DRAW_COMPLETE("trackpad"), TRACKPAD_GRID_BYPASSED("trackpad"),
}

/** Bounded aggregates, not a chronological record of interactions. */
internal class DiagnosticStats {
    private data class Summary(var count: Long = 0, var total: Long = 0, var max: Long = 0)
    private val summaries = Array(DiagnosticMetric.entries.size) { Summary() }

    fun add(metric: DiagnosticMetric, amount: Long = 1) {
        val value = amount.coerceIn(0, MAX_VALUE)
        val s = summaries[metric.ordinal]
        if (s.count >= MAX_COUNT) return
        s.count++
        s.total += value
        s.max = maxOf(s.max, value)
    }

    fun csv(domain: String): String = buildString {
        appendLine("metric,unit,samples,total,max")
        DiagnosticMetric.entries.filter { it.domain == domain }.forEach { metric ->
            val s = summaries[metric.ordinal]
            appendLine("${metric.name},${metric.unit},${s.count},${s.total},${s.max}")
        }
    }

    companion object {
        val domains = listOf("lifecycle", "recognition", "editor", "runtime", "trackpad")
        private const val MAX_VALUE = 1_000_000_000_000L
        private const val MAX_COUNT = 1_000_000L
    }
}
