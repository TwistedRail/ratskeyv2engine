package com.ratskey.v2.diagnostics

/** Experimental choices apply to a single explicit capture only, never to ordinary typing. */
internal enum class DiagnosticGeometryMode {
    PLATFORM_DEFAULT, RELATIVE_ONLY, MONITOR_ONLY, FULL_SPATIAL;

    fun monitor(defaultSpatial: Boolean): Boolean = when (this) {
        PLATFORM_DEFAULT -> defaultSpatial
        RELATIVE_ONLY -> false
        MONITOR_ONLY, FULL_SPATIAL -> true
    }

    fun bounds(defaultSpatial: Boolean): Boolean = when (this) {
        PLATFORM_DEFAULT -> defaultSpatial
        FULL_SPATIAL -> true
        RELATIVE_ONLY, MONITOR_ONLY -> false
    }
}
