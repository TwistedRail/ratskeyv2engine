package com.ratskey.v2.diagnostics

import android.app.Activity
import android.content.Context
import android.content.Intent
import com.ratskey.v2.R
import android.app.ActivityManager
import android.app.ApplicationExitInfo
import android.os.Build
import android.annotation.TargetApi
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
    private const val MANUAL_SAMPLES = "explicit_manual_test_samples"
    private var context: Context? = null
    private var stats: DiagnosticStats? = null
    private var startedAt = 0L
    private var startedWall = 0L
    private var trace = DiagnosticTrackpadTrace()
    private var experiment = DiagnosticGeometryMode.PLATFORM_DEFAULT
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

    fun settingsEntry(activity: Activity): Pair<String, Intent>? =
        if (BuildConfig.PRIVATE_DIAGNOSTICS) activity.getString(R.string.diag_title) to
            Intent(activity, DiagnosticsActivity::class.java) else null

    val active: Boolean
        @Synchronized get() = BuildConfig.PRIVATE_DIAGNOSTICS && stats != null &&
            SystemClock.elapsedRealtime() - startedAt < LIMIT_MS

    @Synchronized
    fun start(owner: Context, mode: DiagnosticGeometryMode = DiagnosticGeometryMode.PLATFORM_DEFAULT) {
        if (!BuildConfig.PRIVATE_DIAGNOSTICS) return
        context = owner.applicationContext
        handler.removeCallbacks(checkpoint)
        startedAt = SystemClock.elapsedRealtime()
        startedWall = System.currentTimeMillis()
        trace = DiagnosticTrackpadTrace()
        experiment = mode
        stats = DiagnosticStats()
        owner.getSharedPreferences(STORE, Context.MODE_PRIVATE).edit().remove(MANUAL_SAMPLES).apply()
        sampleHeap()
        persist()
        handler.postDelayed(checkpoint, CHECKPOINT_MS)
    }

    @Synchronized
    fun record(metric: DiagnosticMetric, amount: Long = 1) {
        if (active) {
            stats?.add(metric, amount)
            trace.add(metric, SystemClock.elapsedRealtime() - startedAt)
        }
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

    @Synchronized
    fun geometryMode(): DiagnosticGeometryMode =
        if (active) experiment else DiagnosticGeometryMode.PLATFORM_DEFAULT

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
            putLong("capture_started_wall", startedWall)
            putString("geometry_mode", experiment.name)
            putString("trackpad_stages", trace.csv())
            putLong("duration_ms", (SystemClock.elapsedRealtime() - startedAt).coerceIn(0, LIMIT_MS))
            DiagnosticStats.domains.forEach { putString(it, data.csv(it)) }
        }.apply()
    }

    fun hasSummary(owner: Context): Boolean = BuildConfig.PRIVATE_DIAGNOSTICS &&
        owner.getSharedPreferences(STORE, Context.MODE_PRIVATE).contains("duration_ms")

    /** Called only from the diagnostic activity's explicit Save button. No editor or clipboard reads. */
    @Synchronized
    fun saveManualSample(owner: Context, label: String, expected: String, observed: String): Boolean {
        if (!hasSummary(owner)) return false
        val prefs = owner.getSharedPreferences(STORE, Context.MODE_PRIVATE)
        val saved = prefs.getString(MANUAL_SAMPLES, "").orEmpty()
        val appended = ManualTestSamples.append(saved, label, expected, observed) ?: return false
        prefs.edit().putString(MANUAL_SAMPLES, appended).apply()
        return true
    }

    fun manualSampleCount(owner: Context): Int = ManualTestSamples.count(
        owner.getSharedPreferences(STORE, Context.MODE_PRIVATE).getString(MANUAL_SAMPLES, "").orEmpty())

    @Synchronized
    fun clearManualSamples(owner: Context) {
        owner.getSharedPreferences(STORE, Context.MODE_PRIVATE).edit().remove(MANUAL_SAMPLES).apply()
    }

    /** Export fixed aggregates, a bounded stage timeline and only deliberately submitted test observations. */
    @Synchronized
    fun snapshot(owner: Context): Map<String, String> {
        if (!BuildConfig.PRIVATE_DIAGNOSTICS) return emptyMap()
        if (stats != null) stop()
        val prefs = owner.getSharedPreferences(STORE, Context.MODE_PRIVATE)
        if (!prefs.contains("duration_ms")) return emptyMap()
        return buildMap {
            put("README.txt", "RatsKey Diagnostics ${BuildConfig.VERSION_NAME}\n" +
                "Duration (ms): ${prefs.getLong("duration_ms", 0)}\n" +
                "Geometry experiment: ${prefs.getString("geometry_mode", "PLATFORM_DEFAULT")}\n" +
                "Aggregate counts and a bounded timeline of trackpad activation stages. No automatically collected typed content, keys, passwords, host identifiers, individual movement events or clipboard contents.\n" +
                "If manual-test-results.txt is present, it contains only synthetic examples explicitly submitted through the diagnostic test-result form. Keep it private.\n" +
                "If the process was interrupted, this is the last checkpoint.\n")
            DiagnosticStats.domains.forEach { domain ->
                prefs.getString(domain, null)?.let { put("$domain.csv", it) }
            }
            put("trackpad-stages.csv", prefs.getString("trackpad_stages", "sequence,elapsed_ms,stage\n")!!)
            put("process-exits.csv", exitSummary(owner, prefs.getLong("capture_started_wall", 0L)))
            prefs.getString(MANUAL_SAMPLES, null)?.takeIf { it.isNotEmpty() }?.let {
                put("manual-test-results.txt", "Explicitly submitted synthetic examples. No background text capture.\n\n$it")
            }

        }
    }

    /** Android's own process-exit metadata only. Do not read descriptions or raw ANR traces. */
    private fun exitSummary(owner: Context, start: Long): String {
        val header = "elapsed_wall_ms,reason,reason_code,status,importance,pss_kib,rss_kib\n"
        if (Build.VERSION.SDK_INT < 30 || start <= 0L) return header
        return header + runCatching { exitRows(owner, start) }.getOrDefault("")
    }

    @TargetApi(30)
    private fun exitRows(owner: Context, start: Long): String = buildString {
        val manager = owner.getSystemService(ActivityManager::class.java) ?: return@buildString
        manager.getHistoricalProcessExitReasons(owner.packageName, 0, 8)
            .filter { it.processName == owner.packageName && it.timestamp in start..(start + LIMIT_MS + 60_000L) }
            .sortedBy { it.timestamp }
            .forEach { exit ->
                val reason = when (exit.reason) {
                    ApplicationExitInfo.REASON_CRASH -> "JAVA_CRASH"
                    ApplicationExitInfo.REASON_CRASH_NATIVE -> "NATIVE_CRASH"
                    ApplicationExitInfo.REASON_ANR -> "ANR"
                    ApplicationExitInfo.REASON_LOW_MEMORY -> "LOW_MEMORY"
                    ApplicationExitInfo.REASON_SIGNALED -> "SIGNALED"
                    ApplicationExitInfo.REASON_USER_REQUESTED -> "USER_REQUESTED"
                    else -> "OTHER"
                }
                appendLine("${exit.timestamp - start},$reason,${exit.reason},${exit.status},${exit.importance},${exit.pss},${exit.rss}")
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
