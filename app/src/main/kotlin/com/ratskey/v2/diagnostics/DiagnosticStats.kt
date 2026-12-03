package com.ratskey.v2.diagnostics

/** Fixed vocabulary only: no arbitrary strings, typed contents, identifiers or event traces. */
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
        val domains = listOf("lifecycle", "recognition", "editor", "runtime")
        private const val MAX_VALUE = 1_000_000_000_000L
        private const val MAX_COUNT = 1_000_000L
    }
}
