package com.ratskey.v2.test

import android.content.Context
import com.ratskey.v2.BuildConfig
import com.ratskey.v2.diagnostics.DiagnosticMetric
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
        Diagnostics.start(context)
        check(Diagnostics.active)
        Diagnostics.record(DiagnosticMetric.NORMAL_START)
        Diagnostics.record(DiagnosticMetric.PRIVATE_START)
        Diagnostics.record(DiagnosticMetric.IPC_DURATION, 42)
        Diagnostics.record(DiagnosticMetric.IPC_DURATION, 18)
        val absent = com.ratskey.v2.ime.CursorTrackpad({ null }, { true }) { _, _ -> false }
        check(!absent.begin())
        TrackpadSelectionAudit.run(context, recordDiagnostics = true)
        Diagnostics.checkpointNow()
        Diagnostics.stop()
        check(!Diagnostics.active)
        Diagnostics.record(DiagnosticMetric.IPC_DURATION, 999)
        val files = Diagnostics.snapshot(context)
        check(files.keys == setOf("README.txt", "lifecycle.csv", "recognition.csv", "editor.csv", "runtime.csv", "trackpad.csv"))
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
        return "PASS diagnostic isolation, explicit capture, bounded aggregate summaries, stopped recording and ZIP export"
    }
}
