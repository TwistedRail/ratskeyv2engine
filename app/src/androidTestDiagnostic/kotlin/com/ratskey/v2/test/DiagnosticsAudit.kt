package com.ratskey.v2.test

import android.content.Context
import com.ratskey.v2.BuildConfig
import com.ratskey.v2.diagnostics.DiagnosticMetric
import com.ratskey.v2.diagnostics.DiagnosticGeometryMode
import com.ratskey.v2.diagnostics.Diagnostics
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.util.zip.ZipInputStream

/** Uses only dummy counts; tests that explicitly enabled summaries contain no event records. */
internal object DiagnosticsAudit {
    fun run(context: Context): String {
        check(BuildConfig.PRIVATE_DIAGNOSTICS)
        check(context.packageName == "com.ratskey.v2engine.diagnostic")
        Diagnostics.stop()
        check(!Diagnostics.active)
        Diagnostics.record(DiagnosticMetric.ACCEPTED, 100)
        Diagnostics.start(context, DiagnosticGeometryMode.MONITOR_ONLY)
        check(Diagnostics.active && Diagnostics.geometryMode() == DiagnosticGeometryMode.MONITOR_ONLY)
        Diagnostics.record(DiagnosticMetric.NORMAL_START)
        Diagnostics.record(DiagnosticMetric.PRIVATE_START)
        Diagnostics.record(DiagnosticMetric.IPC_DURATION, 42)
        Diagnostics.record(DiagnosticMetric.IPC_DURATION, 18)
        val absent = com.ratskey.v2.ime.CursorTrackpad({ null }, { true }) { _, _ -> false }
        check(!absent.begin())
        TrackpadSelectionAudit.run(context, recordDiagnostics = true)
        Diagnostics.checkpointNow()
        Diagnostics.stop()
        check(!Diagnostics.active && Diagnostics.geometryMode() == DiagnosticGeometryMode.PLATFORM_DEFAULT)
        Diagnostics.record(DiagnosticMetric.IPC_DURATION, 999)
        val files = Diagnostics.snapshot(context)
        check(files.keys == setOf("README.txt", "lifecycle.csv", "recognition.csv", "editor.csv", "runtime.csv", "trackpad.csv", "trackpad-stages.csv", "process-exits.csv"))
        check(files.getValue("editor.csv").contains("IPC_DURATION,microseconds,2,60,42"))
        check(files.getValue("lifecycle.csv").contains("PRIVATE_START,count,1,1,1"))
        check(files.getValue("editor.csv").contains("ACCEPTED,count,0,0,0"))
        val trackpad = files.getValue("trackpad.csv")
        check(trackpad.contains("TRACKPAD_NO_CONNECTION,count,1,1,1"))
        check(trackpad.contains("TRACKPAD_BEGIN_OK,count,1,1,1"))
        check(trackpad.contains("TRACKPAD_SPATIAL_BYPASSED,count,1,1,1"))
        check(trackpad.contains("TRACKPAD_EXTRACTED_AVAILABLE,count,1,1,1"))
        check(trackpad.contains("TRACKPAD_OWNER_CHANGED,count,1,1,1"))
        check(trackpad.contains("TRACKPAD_MOVE_OK,count,3,3,1"))
        val stages = files.getValue("trackpad-stages.csv")
        check(stages.contains("TRACKPAD_BEGIN_OK"))
        check(!stages.contains("TRACKPAD_MOVE_OK"))
        check(files.getValue("README.txt").contains("Geometry experiment: MONITOR_ONLY"))
        check(files.getValue("process-exits.csv").startsWith("elapsed_wall_ms,reason,reason_code"))
        val buffer = ByteArrayOutputStream()
        Diagnostics.writeZip(buffer, files)
        val unzipped = mutableMapOf<String, String>()
        ZipInputStream(ByteArrayInputStream(buffer.toByteArray())).use { zip ->
            while (true) {
                val entry = zip.nextEntry ?: break
                unzipped[entry.name] = zip.readBytes().toString(Charsets.UTF_8)
                zip.closeEntry()
            }
        }
        check(unzipped == files)
        check(Diagnostics.manualSampleCount(context) == 0)
        check(Diagnostics.saveManualSample(context, "Synthetic RK-022", "Hello", "HELLO"))
        check(Diagnostics.manualSampleCount(context) == 1)
        val submitted = Diagnostics.snapshot(context)
        check(submitted.getValue("manual-test-results.txt").contains("Observed: \"HELLO\""))
        check(submitted.keys == files.keys + "manual-test-results.txt")
        Diagnostics.clearManualSamples(context)
        check("manual-test-results.txt" !in Diagnostics.snapshot(context))
        check(Diagnostics.saveManualSample(context, "Synthetic deletion", "", ""))
        Diagnostics.start(context)
        check(Diagnostics.manualSampleCount(context) == 0)
        Diagnostics.stop()
        return "PASS diagnostic isolation, explicit capture, bounded aggregate summaries, stopped recording, ZIP export and explicitly submitted synthetic results"
    }
}
