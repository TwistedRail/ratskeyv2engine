package com.ratskey.v2.diagnostics

import android.content.Context
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import com.ratskey.v2.BuildConfig
import java.io.OutputStream
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream

/** Explicit, private-build-only capture; expires even if the control page is closed. */
internal object Diagnostics {
    private const val LIMIT_MS = 30 * 60 * 1000L
    private const val CHECKPOINT_MS = 15_000L
    private const val STORE = "safe_diagnostic_summary_v1"
    private var context: Context? = null
    private var stats: DiagnosticStats? = null
    private var startedAt = 0L
    private val handler by lazy { Handler(Looper.getMainLooper()) }
    private val checkpoint = object : Runnable {
        override fun run() {
            synchronized(this@Diagnostics) {
                if (stats == null) return
                if (SystemClock.elapsedRealtime() - startedAt >= LIMIT_MS) {
                    stop()
                } else {
                    sampleHeap()
                    persist()
                    handler.postDelayed(this, CHECKPOINT_MS)
                }
            }
        }
    }

    val active: Boolean
        @Synchronized get() = BuildConfig.PRIVATE_DIAGNOSTICS && stats != null &&
            SystemClock.elapsedRealtime() - startedAt < LIMIT_MS

    @Synchronized
    fun start(owner: Context) {
        if (!BuildConfig.PRIVATE_DIAGNOSTICS) return
        context = owner.applicationContext
        handler.removeCallbacks(checkpoint)
        startedAt = SystemClock.elapsedRealtime()
        stats = DiagnosticStats()
        sampleHeap()
        persist()
        handler.postDelayed(checkpoint, CHECKPOINT_MS)
    }

    @Synchronized
    fun record(metric: DiagnosticMetric, amount: Long = 1) {
        if (active) stats?.add(metric, amount)
    }

    /** Save the current aggregates at the activation boundary, before possible UI stalls. */
    @Synchronized
    fun checkpointNow() {
        if (active) persist()
    }

    private const val GRID_KEY = "diagnostic_show_grid"
    fun showGrid(owner: Context): Boolean = !BuildConfig.PRIVATE_DIAGNOSTICS ||
        owner.getSharedPreferences(STORE, Context.MODE_PRIVATE).getBoolean(GRID_KEY, true)

    fun setShowGrid(owner: Context, enabled: Boolean) {
        if (BuildConfig.PRIVATE_DIAGNOSTICS)
            owner.getSharedPreferences(STORE, Context.MODE_PRIVATE).edit().putBoolean(GRID_KEY, enabled).apply()
    }

    fun timer(eligible: Boolean): Long =
        if (eligible && active) SystemClock.elapsedRealtimeNanos() else 0L

    fun elapsed(metric: DiagnosticMetric, start: Long) {
        if (start != 0L) record(metric, (SystemClock.elapsedRealtimeNanos() - start) / 1000)
    }

    @Synchronized
    fun stop() {
        if (stats != null) {
            sampleHeap()
            persist()
        }
        stats = null
        handler.removeCallbacks(checkpoint)
    }

    @Synchronized
    private fun sampleHeap() {
        val runtime = Runtime.getRuntime()
        stats?.add(DiagnosticMetric.HEAP_USED, runtime.totalMemory() - runtime.freeMemory())
        stats?.add(DiagnosticMetric.HEAP_LIMIT, runtime.maxMemory())
    }

    private fun persist() {
        val data = stats ?: return
        val prefs = context?.getSharedPreferences(STORE, Context.MODE_PRIVATE) ?: return
        prefs.edit().apply {
            putLong("duration_ms", (SystemClock.elapsedRealtime() - startedAt).coerceIn(0, LIMIT_MS))
            DiagnosticStats.domains.forEach { putString(it, data.csv(it)) }
        }.apply()
    }

    fun hasSummary(owner: Context): Boolean = BuildConfig.PRIVATE_DIAGNOSTICS &&
        owner.getSharedPreferences(STORE, Context.MODE_PRIVATE).contains("duration_ms")

    /** Export only fixed aggregate summaries; old legacy diagnostic files are never read. */
    @Synchronized
    fun snapshot(owner: Context): Map<String, String> {
        if (!BuildConfig.PRIVATE_DIAGNOSTICS) return emptyMap()
        if (stats != null) stop()
        val prefs = owner.getSharedPreferences(STORE, Context.MODE_PRIVATE)
        if (!prefs.contains("duration_ms")) return emptyMap()
        return buildMap {
            put("README.txt", "RatsKey Diagnostics ${BuildConfig.VERSION_NAME}\n" +
                "Duration (ms): ${prefs.getLong("duration_ms", 0)}\n" +
                "Aggregate lifecycle counts, operation timing and memory summaries. No typed content, keys, passwords, host identifiers or individual event histories.\n" +
                "If the process was interrupted, this is the last checkpoint.\n")
            DiagnosticStats.domains.forEach { domain ->
                prefs.getString(domain, null)?.let { put("$domain.csv", it) }
            }
        }
    }

    fun writeZip(output: OutputStream, files: Map<String, String>) {
        ZipOutputStream(output).use { zip ->
            files.forEach { (name, contents) ->
                zip.putNextEntry(ZipEntry(name))
                zip.write(contents.toByteArray(Charsets.UTF_8))
                zip.closeEntry()
            }
        }
    }
}
