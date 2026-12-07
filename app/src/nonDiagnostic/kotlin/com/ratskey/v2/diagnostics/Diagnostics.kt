package com.ratskey.v2.diagnostics

import android.app.Activity
import android.content.Context
import android.content.Intent

/** Ordinary builds contain only inert shared hooks: no collector, storage, timers or exporter. */
@Suppress("UNUSED_PARAMETER")
internal object Diagnostics {
    const val active = false
    fun record(metric: DiagnosticMetric, amount: Long = 1) = Unit
    fun checkpointNow() = Unit
    fun showGrid(owner: Context) = true
    fun geometryMode() = DiagnosticGeometryMode.PLATFORM_DEFAULT
    fun timer(eligible: Boolean) = 0L
    fun elapsed(metric: DiagnosticMetric, start: Long) = Unit
    fun settingsEntry(activity: Activity): Pair<String, Intent>? = null
}
