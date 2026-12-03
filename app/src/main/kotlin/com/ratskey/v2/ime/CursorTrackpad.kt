package com.ratskey.v2.ime

import com.ratskey.v2.diagnostics.DiagnosticGeometryMode
import com.ratskey.v2.diagnostics.Diagnostics
import com.ratskey.v2.diagnostics.DiagnosticMetric
import android.annotation.TargetApi
import android.graphics.Matrix
import android.graphics.RectF
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.view.inputmethod.CursorAnchorInfo
import android.view.inputmethod.ExtractedTextRequest
import android.view.inputmethod.InputConnection
import android.view.inputmethod.TextBoundsInfo
import android.view.inputmethod.TextBoundsInfoResult
import java.util.concurrent.Executor
import kotlin.math.abs

/**
 * Owns only one active drag. Selection is changed directly, never through navigation key events.
 */
internal class CursorTrackpad(
    private val connection: () -> InputConnection?,
    private val diagnosticEligible: () -> Boolean = { false },
    private val spatialEnabled: Boolean = TrackpadGeometryPolicy.useRemoteBounds(Build.VERSION.SDK_INT),
    private val geometryExperiment: () -> DiagnosticGeometryMode = { DiagnosticGeometryMode.PLATFORM_DEFAULT },
    private val select: (Int, Int) -> Boolean,
) {
    private var buffer: TrackpadBuffer? = null
    val active: Boolean
        get() = buffer != null

    private var editor: InputConnection? = null
    private var generation = 0
    private var spatial: Spatial? = null
    private var moved = false
    private var requested = false
    private var monitoring = false
    private var allowBounds = false
    private var selecting = false
    private var selectionAnchor: Int? = null
    private var remainderX = 0f
    private var remainderY = 0f
    private val executor = Executor { Handler(Looper.getMainLooper()).post(it) }

    private fun metric(value: DiagnosticMetric) {
        if (diagnosticEligible()) Diagnostics.record(value)
    }

    private fun checkpointMetric(value: DiagnosticMetric) {
        if (diagnosticEligible()) {
            Diagnostics.record(value)
            Diagnostics.checkpointNow()
        }
    }

    fun begin(): Boolean {
        end()
        val current = connection() ?: run {
            metric(DiagnosticMetric.TRACKPAD_NO_CONNECTION)
            return false
        }
        val snapshot = try { snapshot(current) } catch (_: RuntimeException) {
            metric(DiagnosticMetric.TRACKPAD_SNAPSHOT_EXCEPTION)
            null
        } ?: run {
            metric(DiagnosticMetric.TRACKPAD_SNAPSHOT_UNAVAILABLE)
            return false
        }
        if (connection() !== current) {
            metric(DiagnosticMetric.TRACKPAD_OWNER_CHANGED)
            return false
        }
        buffer = snapshot
        editor = current
        val mode = geometryExperiment()
        allowBounds = Build.VERSION.SDK_INT >= 34 && mode.bounds(spatialEnabled)
        if (Build.VERSION.SDK_INT >= 34 && mode.monitor(spatialEnabled)) {
            if (!allowBounds) metric(DiagnosticMetric.TRACKPAD_MONITOR_ONLY)
            // Bounds are an optional optimization; an unsupported remote query must
            // not cancel the bounded relative-motion fallback.
            try { requestAnchor(current) } catch (_: RuntimeException) { checkpointMetric(DiagnosticMetric.TRACKPAD_MONITOR_REQUEST_EXCEPTION) }
        } else {
            metric(DiagnosticMetric.TRACKPAD_SPATIAL_BYPASSED)
        }
        metric(DiagnosticMetric.TRACKPAD_BEGIN_OK)
        return true
    }

    private fun snapshot(editor: InputConnection): TrackpadBuffer? {
        if (Build.VERSION.SDK_INT >= 31) {
            val surrounding = editor.getSurroundingText(4096, 4096, 0)
            if (
                surrounding != null &&
                    surrounding.offset >= 0 &&
                    surrounding.selectionEnd in 0..surrounding.text.length
            ) {
                metric(DiagnosticMetric.TRACKPAD_SURROUNDING_AVAILABLE)
                return TrackpadBuffer(
                    surrounding.text.toString(),
                    surrounding.offset,
                    surrounding.offset + surrounding.selectionEnd,
                )
            }
            metric(DiagnosticMetric.TRACKPAD_SURROUNDING_UNAVAILABLE)
        }
        val extracted =
            editor.getExtractedText(
                ExtractedTextRequest().apply {
                    hintMaxChars = 8192
                    hintMaxLines = 128
                },
                0,
            ) ?: run {
                metric(DiagnosticMetric.TRACKPAD_EXTRACTED_UNAVAILABLE)
                return null
            }
        val text = extracted.text?.toString()
        if (text == null || extracted.startOffset < 0 || extracted.selectionEnd !in 0..text.length) {
            metric(DiagnosticMetric.TRACKPAD_EXTRACTED_UNAVAILABLE)
            return null
        }
        metric(DiagnosticMetric.TRACKPAD_EXTRACTED_AVAILABLE)
        return TrackpadBuffer(
            text,
            extracted.startOffset,
            extracted.startOffset + extracted.selectionEnd,
        )
    }

    @TargetApi(34)
    private fun requestAnchor(editor: InputConnection) {
        checkpointMetric(DiagnosticMetric.TRACKPAD_MONITOR_REQUEST_BEGIN)
        monitoring = editor.requestCursorUpdates(
            InputConnection.CURSOR_UPDATE_IMMEDIATE or InputConnection.CURSOR_UPDATE_MONITOR,
            InputConnection.CURSOR_UPDATE_FILTER_INSERTION_MARKER or
                InputConnection.CURSOR_UPDATE_FILTER_EDITOR_BOUNDS or
                InputConnection.CURSOR_UPDATE_FILTER_VISIBLE_LINE_BOUNDS,
        )
        checkpointMetric(if (monitoring) DiagnosticMetric.TRACKPAD_MONITOR_REQUEST_ACCEPTED
            else DiagnosticMetric.TRACKPAD_MONITOR_REQUEST_REJECTED)
        if (!monitoring) metric(DiagnosticMetric.TRACKPAD_BOUNDS_REQUEST_REJECTED)
    }

    @TargetApi(34)
    fun anchor(info: CursorAnchorInfo) {
        if (Build.VERSION.SDK_INT < 34 || !allowBounds || !monitoring || moved || requested) return
        val snapshot = buffer ?: return
        val current = editor ?: return
        if (info.selectionEnd != snapshot.position || info.selectionStart != snapshot.position)
            return
        val point =
            floatArrayOf(
                info.insertionMarkerHorizontal,
                (info.insertionMarkerTop + info.insertionMarkerBottom) / 2,
            )
        if (!point.all { it.isFinite() }) return
        val visible = info.visibleLineBounds
        if (visible.isEmpty()) return
        val area = RectF(visible.first())
        visible.drop(1).forEach { area.union(it) }
        info.matrix.mapRect(area)
        info.matrix.mapPoints(point)
        if (area.isEmpty || area.height() <= .2f) return
        requested = true
        val token = generation
        checkpointMetric(DiagnosticMetric.TRACKPAD_BOUNDS_REQUEST_BEGIN)
        try {
            current.requestTextBoundsInfo(area, executor) { result ->
                if (
                    token != generation ||
                        moved || connection() !== current
                )
                    return@requestTextBoundsInfo
                checkpointMetric(DiagnosticMetric.TRACKPAD_BOUNDS_CALLBACK_BEGIN)
                // This callback runs asynchronously; the request's try/catch does
                // not protect geometry or segment access on a later main-loop turn.
                try {
                    if (result.resultCode != TextBoundsInfoResult.CODE_SUCCESS) {
                        metric(DiagnosticMetric.TRACKPAD_SPATIAL_UNAVAILABLE)
                        return@requestTextBoundsInfo
                    }
                    val bounds = result.textBoundsInfo ?: return@requestTextBoundsInfo
                    val matrix = Matrix().also(bounds::getMatrix)
                    val inverse = Matrix()
                    if (matrix.invert(inverse)) {
                        val finder = bounds.lineSegmentFinder
                        val starts = mutableListOf<Int>()
                        val first = finder.previousStartBoundary(bounds.startIndex + 1)
                        if (first >= 0) starts.add(first)
                        var next = finder.nextStartBoundary(bounds.startIndex)
                        while (next in 0 until bounds.endIndex) {
                            if (starts.lastOrNull()?.let { next <= it } == true) break
                            starts.add(next)
                            next = finder.nextStartBoundary(next)
                        }
                        snapshot.addVisualLines(starts, bounds.startIndex, bounds.endIndex)
                        spatial = Spatial(bounds, inverse, area, point[0], point[1])
                        metric(DiagnosticMetric.TRACKPAD_SPATIAL_READY)
                    }
                } catch (_: RuntimeException) {
                    // Optional geometry must never interrupt relative tracking.
                    spatial = null
                    metric(DiagnosticMetric.TRACKPAD_SPATIAL_UNAVAILABLE)
                } finally {
                    checkpointMetric(DiagnosticMetric.TRACKPAD_BOUNDS_CALLBACK_COMPLETE)
                }
            }
            checkpointMetric(DiagnosticMetric.TRACKPAD_BOUNDS_REQUEST_RETURN)
        } catch (_: RuntimeException) {
            // Keep relative cursor motion available if the editor rejects bounds.
            checkpointMetric(DiagnosticMetric.TRACKPAD_BOUNDS_REQUEST_EXCEPTION)
        }
    }

    fun move(dx: Float, dy: Float, density: Float): Boolean {
        if (!active) {
            metric(DiagnosticMetric.TRACKPAD_MOVE_INACTIVE)
            return false
        }
        val accepted = moveInternal(dx, dy, density)
        metric(if (accepted) DiagnosticMetric.TRACKPAD_MOVE_OK else DiagnosticMetric.TRACKPAD_MOVE_NO_CHANGE)
        return accepted
    }

    private fun moveInternal(dx: Float, dy: Float, density: Float): Boolean {
        val snapshot = buffer ?: return false
        if (connection() !== editor) {
            metric(DiagnosticMetric.TRACKPAD_OWNER_CHANGED)
            end()
            return false
        }
        if (dx == 0f && dy == 0f) return false
        val previous = snapshot.position
        val layout = spatial
        remainderX += dx
        remainderY += dy
        val horizontal = (remainderX / (12 * density)).toInt()
        val vertical = (remainderY / (28 * density)).toInt()
        if (Build.VERSION.SDK_INT >= 34 && layout != null) {
            // A primarily vertical second-finger drag must advance by lines,
            // not be trapped by a same-line spatial hit on a short/wrapped line.
            if (selecting && abs(remainderY) > abs(remainderX) * 2f) {
                if (vertical == 0) return false
                moved = true
                spatial = null
                remainderX = 0f
                remainderY -= vertical * 28 * density
                return applyTarget(previous, snapshot.move(0, vertical))
            }
            moved = true
            val position = layout.move(dx, dy)
            val target = if (position != previous && position in snapshot.offset..snapshot.end) snapshot.jump(position) else previous
            if (target != previous) {
                remainderX = 0f
                remainderY = 0f
                return applyTarget(previous, target)
            }
            // Spatial hit testing can return the same offset when moving vertically
            // into a short line, trailing whitespace, or past visible bounds.
            if (vertical == 0) return false
            spatial = null
            remainderX = 0f
            remainderY = 0f
            return applyTarget(previous, snapshot.move(0, vertical))
        }
        remainderX -= horizontal * 12 * density
        remainderY -= vertical * 28 * density
        if (horizontal != 0 || vertical != 0) moved = true
        return applyTarget(previous, snapshot.move(horizontal, vertical))
    }

    fun selectMode(active: Boolean) {
        if (!this.active || connection() !== editor) return
        if (selecting == active) return
        selecting = active
        metric(if (active) DiagnosticMetric.TRACKPAD_SELECT_ON else DiagnosticMetric.TRACKPAD_SELECT_OFF)
        // A different finger owns the gesture now; do not inherit accumulated
        // motion from the previous one.
        remainderX = 0f
        remainderY = 0f
        if (active && selectionAnchor == null) selectionAnchor = buffer?.position
    }

    fun edge(horizontal: Int, vertical: Int): Boolean {
        val snapshot = buffer ?: run {
            metric(DiagnosticMetric.TRACKPAD_EDGE_INACTIVE)
            return false
        }
        if (connection() !== editor) {
            metric(DiagnosticMetric.TRACKPAD_OWNER_CHANGED)
            end()
            return false
        }
        // Relative grapheme steps allow edge scrolling past the originally visible spatial bounds.
        spatial = null
        moved = true
        remainderX = 0f
        remainderY = 0f
        val previous = snapshot.position
        val accepted = applyTarget(previous, snapshot.edge(horizontal, vertical))
        metric(if (accepted) DiagnosticMetric.TRACKPAD_EDGE_OK else DiagnosticMetric.TRACKPAD_EDGE_NO_CHANGE)
        return accepted
    }

    private fun applyTarget(previous: Int, target: Int): Boolean {
        if (target == previous) return false
        val anchor =
            if (selecting) selectionAnchor ?: previous.also { selectionAnchor = it }
            else target.also { selectionAnchor = null }
        // Android accepts directional ranges: anchor first, moving endpoint second.
        // This keeps the active caret on the leading edge of a backwards selection.
        if (select(anchor, target)) return true
        metric(DiagnosticMetric.TRACKPAD_SELECTION_REJECTED)
        end()
        return false
    }

    fun end() {
        if (active) checkpointMetric(DiagnosticMetric.TRACKPAD_END)
        generation++
        selecting = false
        selectionAnchor = null
        val previousEditor = editor
        val cancelMonitor = monitoring
        monitoring = false
        allowBounds = false
        editor = null
        buffer = null
        spatial = null
        requested = false
        moved = false
        remainderX = 0f
        remainderY = 0f
        if (Build.VERSION.SDK_INT >= 34 && cancelMonitor && previousEditor != null && connection() === previousEditor) {
            checkpointMetric(DiagnosticMetric.TRACKPAD_MONITOR_CANCEL_BEGIN)
            try {
                previousEditor.requestCursorUpdates(0)
                checkpointMetric(DiagnosticMetric.TRACKPAD_MONITOR_CANCEL_COMPLETE)
            } catch (_: RuntimeException) {
                checkpointMetric(DiagnosticMetric.TRACKPAD_MONITOR_CANCEL_EXCEPTION)
                // Local state must be released even if the old remote editor is gone.
                android.util.Log.w("RatsKeyTrackpad", "Unable to cancel old cursor updates")
            }
        }
    }

    @TargetApi(34)
    private class Spatial(
        val info: TextBoundsInfo,
        val inverse: Matrix,
        val area: RectF,
        var x: Float,
        var y: Float,
    ) {
        fun move(dx: Float, dy: Float): Int {
            x = (x + dx * .65f).coerceIn(area.left, area.right)
            y = (y + dy * .65f).coerceIn(area.top + 0.1f, area.bottom - 0.1f)
            val point = floatArrayOf(x, y)
            inverse.mapPoints(point)
            val position = info.getOffsetForPosition(point[0], point[1])
            // TextBoundsInfo describes characters, not the insertion slot after the final one.
            // Include that trailing boundary explicitly when the last grapheme is hit.
            if (
                position in info.startIndex until info.endIndex &&
                    info.graphemeSegmentFinder.nextEndBoundary(position) == info.endIndex
            ) {
                val last = RectF()
                info.getCharacterBounds(info.endIndex - 1, last)
                val rtl = info.getCharacterBidiLevel(info.endIndex - 1) % 2 != 0
                if (if (rtl) point[0] <= last.centerX() else point[0] >= last.centerX())
                    return info.endIndex
            }
            return position
        }
    }
}
