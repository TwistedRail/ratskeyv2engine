package com.ratskey.v2.diagnostics

/** Only explicitly submitted synthetic observations; never called by the keyboard input path. */
internal object ManualTestSamples {
    const val MAX_SAMPLES = 16
    const val MAX_LABEL = 80
    const val MAX_TEXT = 512
    private const val MAX_ENCODED = MAX_SAMPLES * ((MAX_LABEL + 2 * MAX_TEXT) * 6 + 100)

    fun count(saved: String): Int = saved.lineSequence().count { it.startsWith("Sample ") }

    fun append(saved: String, label: String, expected: String, observed: String): String? {
        if (saved.length > MAX_ENCODED || label.isBlank() || label.length > MAX_LABEL ||
            expected.length > MAX_TEXT || observed.length > MAX_TEXT) return null
        val count = count(saved)
        if (count >= MAX_SAMPLES) return null
        return buildString {
            append(saved)
            appendLine("Sample ${count + 1}")
            appendLine("Label: ${quoted(label)}")
            appendLine("Expected: ${quoted(expected)}")
            appendLine("Observed: ${quoted(observed)}")
            appendLine()
        }.takeIf { it.length <= MAX_ENCODED }
    }

    /** Escaping preserves exact whitespace and prevents submitted text from forging a record boundary. */
    private fun quoted(value: String): String = buildString {
        append('"')
        for (c in value) when (c) {
            '\\' -> append("\\\\")
            '"' -> append("\\\"")
            '\n' -> append("\\n")
            '\r' -> append("\\r")
            '\t' -> append("\\t")
            else -> if (c.isISOControl()) append("\\u${c.code.toString(16).padStart(4, '0')}") else append(c)
        }
        append('"')
    }
}
