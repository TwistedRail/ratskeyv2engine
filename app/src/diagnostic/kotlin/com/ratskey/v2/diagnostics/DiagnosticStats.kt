package com.ratskey.v2.diagnostics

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
