package com.ratskey.v2.diagnostics

/** Bounded chronological stages, not a history of keys, movements, cursor offsets or text. */
internal class DiagnosticTrackpadTrace {
    private data class Stage(val index: Long, val elapsedMs: Long, val metric: DiagnosticMetric)
    private val stages = ArrayDeque<Stage>()
    private var sequence = 0L

    fun add(metric: DiagnosticMetric, elapsedMs: Long) {
        if (metric !in allowed) return
        if (stages.size == LIMIT) stages.removeFirst()
        stages.addLast(Stage(++sequence, elapsedMs.coerceAtLeast(0), metric))
    }

    fun csv(): String = buildString {
        appendLine("sequence,elapsed_ms,stage")
        stages.forEach { appendLine("${it.index},${it.elapsedMs},${it.metric.name}") }
    }

    companion object {
        private const val LIMIT = 256
        // Explicit allowlist excludes all per-key and per-movement events.
        private val allowed = setOf(
            DiagnosticMetric.SERVICE_CREATE, DiagnosticMetric.SERVICE_DESTROY,
            DiagnosticMetric.FRESH_EDITOR, DiagnosticMetric.VIEW_START,
            DiagnosticMetric.WINDOW_SHOWN, DiagnosticMetric.VIEW_FINISH, DiagnosticMetric.INPUT_FINISH,
            DiagnosticMetric.TRACKPAD_HOLD_ALLOWED, DiagnosticMetric.TRACKPAD_HOLD_DENIED,
            DiagnosticMetric.TRACKPAD_HOLD_CLASSLESS, DiagnosticMetric.TRACKPAD_HOLD_RICH,
            DiagnosticMetric.TRACKPAD_HOLD_DENIED_RAW_MODE, DiagnosticMetric.TRACKPAD_HOLD_DENIED_SETTING,
            DiagnosticMetric.TRACKPAD_HOLD_DENIED_FIELD,
            DiagnosticMetric.TRACKPAD_BEGIN_REQUEST, DiagnosticMetric.TRACKPAD_NOT_READY,
            DiagnosticMetric.TRACKPAD_POLICY_DENIED, DiagnosticMetric.TRACKPAD_NOT_WRITABLE,
            DiagnosticMetric.TRACKPAD_NO_CONNECTION, DiagnosticMetric.TRACKPAD_SNAPSHOT_EXCEPTION,
            DiagnosticMetric.TRACKPAD_SNAPSHOT_UNAVAILABLE, DiagnosticMetric.TRACKPAD_SURROUNDING_AVAILABLE,
            DiagnosticMetric.TRACKPAD_SURROUNDING_UNAVAILABLE, DiagnosticMetric.TRACKPAD_EXTRACTED_AVAILABLE,
            DiagnosticMetric.TRACKPAD_EXTRACTED_UNAVAILABLE, DiagnosticMetric.TRACKPAD_OWNER_CHANGED,
            DiagnosticMetric.TRACKPAD_BEGIN_OK, DiagnosticMetric.TRACKPAD_SPATIAL_BYPASSED,
            DiagnosticMetric.TRACKPAD_MONITOR_ONLY, DiagnosticMetric.TRACKPAD_MONITOR_REQUEST_BEGIN,
            DiagnosticMetric.TRACKPAD_MONITOR_REQUEST_ACCEPTED, DiagnosticMetric.TRACKPAD_MONITOR_REQUEST_REJECTED,
            DiagnosticMetric.TRACKPAD_MONITOR_REQUEST_EXCEPTION, DiagnosticMetric.TRACKPAD_MONITOR_CANCEL_BEGIN,
            DiagnosticMetric.TRACKPAD_MONITOR_CANCEL_COMPLETE, DiagnosticMetric.TRACKPAD_MONITOR_CANCEL_EXCEPTION,
            DiagnosticMetric.TRACKPAD_BOUNDS_REQUEST_BEGIN, DiagnosticMetric.TRACKPAD_BOUNDS_REQUEST_RETURN,
            DiagnosticMetric.TRACKPAD_BOUNDS_REQUEST_EXCEPTION, DiagnosticMetric.TRACKPAD_BOUNDS_CALLBACK_BEGIN,
            DiagnosticMetric.TRACKPAD_BOUNDS_CALLBACK_COMPLETE, DiagnosticMetric.TRACKPAD_SPATIAL_READY,
            DiagnosticMetric.TRACKPAD_SPATIAL_UNAVAILABLE, DiagnosticMetric.TRACKPAD_GRID_DRAW_BEGIN,
            DiagnosticMetric.TRACKPAD_GRID_DRAW_COMPLETE, DiagnosticMetric.TRACKPAD_GRID_BYPASSED,
            DiagnosticMetric.TRACKPAD_SELECTION_REJECTED, DiagnosticMetric.TRACKPAD_END,
        )
    }
}
