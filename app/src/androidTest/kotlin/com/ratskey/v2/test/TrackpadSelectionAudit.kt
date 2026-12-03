package com.ratskey.v2.test

import android.content.Context
import android.view.View
import android.view.inputmethod.BaseInputConnection
import android.view.inputmethod.ExtractedText
import android.view.inputmethod.ExtractedTextRequest
import android.view.inputmethod.InputConnection
import android.view.inputmethod.SurroundingText
import com.ratskey.v2.ime.CursorTrackpad

/** Exercises directional range updates with a detached, deterministic editor. */
internal object TrackpadSelectionAudit {
    fun run(context: Context, recordDiagnostics: Boolean = false): String {
        val fixture = "abcd\nwxyz\n1234\n5678\nABCD"
        var monitorCalls = 0
        val writes = mutableListOf<Pair<Int, Int>>()
        val editor = object : BaseInputConnection(View(context), true) {
            override fun getSurroundingText(beforeLength: Int, afterLength: Int, flags: Int): SurroundingText? = null
            override fun getExtractedText(request: ExtractedTextRequest?, flags: Int) = ExtractedText().apply {
                text = fixture
                startOffset = 0
                selectionStart = 7
                selectionEnd = 7
            }
            override fun requestCursorUpdates(cursorUpdateMode: Int): Boolean {
                monitorCalls++
                return false
            }
            override fun requestCursorUpdates(cursorUpdateMode: Int, cursorUpdateFilter: Int): Boolean {
                monitorCalls++
                return false
            }
        }
        var owner: InputConnection? = editor
        val drag = CursorTrackpad({ owner }, { recordDiagnostics }, spatialEnabled = false) { anchor, target ->
            check(owner === editor)
            writes.add(anchor to target)
            true
        }
        check(drag.begin())
        drag.selectMode(true)
        check(drag.move(0f, 28f, 1f) && writes.last() == (7 to 12)) { "Direct down selection failed" }
        check(drag.edge(0, 1) && writes.last() == (7 to 17))
        check(drag.edge(0, 1) && writes.last() == (7 to 22))
        check(!drag.edge(0, 1)) { "Edge tick did not clamp" }
        repeat(3) { check(drag.edge(0, -1)) }
        check(writes.last() == (7 to 7))
        check(drag.edge(0, -1) && writes.last() == (7 to 2)) { "Backwards range lost its anchor" }
        drag.selectMode(false)
        drag.selectMode(true)
        check(drag.edge(-1, 0) && writes.last() == (7 to 1)) { "Recontact lost selection anchor" }
        drag.selectMode(false)
        check(drag.move(12f, 0f, 1f) && writes.last() == (2 to 2))
        drag.selectMode(true)
        check(drag.move(0f, 28f, 1f) && writes.last() == (2 to 7))
        val count = writes.size
        owner = null
        check(!drag.edge(0, 1) && !drag.active && writes.size == count) { "Detached editor received edge write" }
        drag.end()
        check(monitorCalls == 0) { "Relative-only trackpad called optional cursor monitor" }
        // A refused monitor request also must not trigger cancellation on end.
        owner = editor
        val spatial = CursorTrackpad({ owner }, spatialEnabled = true) { _, _ -> true }
        check(spatial.begin())
        spatial.end()
        check(monitorCalls == if (android.os.Build.VERSION.SDK_INT >= 34) 1 else 0)
        return "PASS vertical trackpad selection, bidirectional edge extension, retained anchor, detached editor guard and optional monitor isolation"
    }
}
