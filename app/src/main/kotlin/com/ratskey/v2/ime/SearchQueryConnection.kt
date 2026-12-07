package com.ratskey.v2.ime

import android.content.Context
import com.ratskey.v2.data.EmoteCatalog
import android.os.Handler
import android.os.Looper
import android.text.Editable
import android.text.Selection
import android.text.SpannableStringBuilder
import android.view.KeyEvent
import android.view.View
import android.view.inputmethod.BaseInputConnection
import android.view.inputmethod.ExtractedText
import android.view.inputmethod.ExtractedTextRequest

/**
 * Detached, ephemeral input connection for a separate TypingSession. No method forwards text,
 * key events, context-menu actions or cursor updates to the host/editor. Only the
 * explicit emote editor may supply a local, user-triggered plain-text paste source.
 *
 * All methods run on the IME thread. Change notifications are coalesced until the session finishes
 * updating its optimistic selection (or manually flushed after a batch).
 */
internal class SearchQueryConnection(
    context: Context,
    private val onChanged: (Snapshot, Snapshot) -> Unit = { _, _ -> },
    // TypingSession.sendKey marks offsets unknown before dispatch. Acknowledging raw key updates
    // synchronously permits subsequent taps in that same TouchBatch to use the actual new offset.
    private val onRawKeySelectionChanged: (Snapshot, Snapshot) -> Unit = { _, _ -> },
    initial: Snapshot? = null,
    private val onSubmit: () -> Unit = {},
    externalBuffer: Editable? = null,
    private val pasteText: (() -> CharSequence?)? = null,

) : BaseInputConnection(View(context), true), AutoCloseable {
    data class Snapshot(
        val text: String,
        val selectionStart: Int,
        val selectionEnd: Int,
        val composingStart: Int,
        val composingEnd: Int,
    )

    private val multilineDraft = externalBuffer != null
    private val buffer = (externalBuffer ?: SpannableStringBuilder(initial?.text.orEmpty())).apply {
        Selection.setSelection(this, initial?.selectionStart?.coerceIn(0, length) ?: 0,
            initial?.selectionEnd?.coerceIn(0, length) ?: 0)
    }
    private val handler = Handler(Looper.getMainLooper())
    private var closed = false
    private var batchDepth = 0
    private var notified = snapshot()
    private val notification = Runnable { flushChanges() }

    val text: String
        get() = buffer.toString()

    fun snapshot() = Snapshot(
        buffer.toString(),
        Selection.getSelectionStart(buffer),
        Selection.getSelectionEnd(buffer),
        getComposingSpanStart(buffer),
        getComposingSpanEnd(buffer),
    )

    override fun getEditable(): Editable? = if (closed) null else buffer

    override fun beginBatchEdit(): Boolean {
        if (closed) return false
        batchDepth++
        return true
    }

    override fun endBatchEdit(): Boolean {
        if (batchDepth > 0) batchDepth--
        scheduleChange()
        return batchDepth > 0
    }

    override fun setSelection(start: Int, end: Int): Boolean {
        if (closed || start !in 0..buffer.length || end !in 0..buffer.length) return false
        val accepted = super.setSelection(start, end)
        scheduleChange()
        return accepted
    }

    override fun getExtractedText(request: ExtractedTextRequest?, flags: Int): ExtractedText? =
        if (closed) null else ExtractedText().apply {
            text = buffer.toString()
            startOffset = 0
            partialStartOffset = -1
            partialEndOffset = -1
            selectionStart = Selection.getSelectionStart(buffer)
            selectionEnd = Selection.getSelectionEnd(buffer)
        }

    override fun sendKeyEvent(event: KeyEvent): Boolean {
        if (closed) return false
        if (event.action == KeyEvent.ACTION_UP) return true
        if (event.action != KeyEvent.ACTION_DOWN) return false
        val before = snapshot()
        val first = minOf(before.selectionStart, before.selectionEnd)
        val last = maxOf(before.selectionStart, before.selectionEnd)
        when (event.keyCode) {
            KeyEvent.KEYCODE_DEL -> {
                removeComposingSpans(buffer)
                val start = if (first != last) first
                    else TrackpadBuffer(before.text, 0, first).move(-1, 0)
                buffer.delete(start, last)
                Selection.setSelection(buffer, start)
            }
            KeyEvent.KEYCODE_DPAD_LEFT, KeyEvent.KEYCODE_DPAD_RIGHT -> {
                removeComposingSpans(buffer)
                val left = event.keyCode == KeyEvent.KEYCODE_DPAD_LEFT
                val destination = if (first != last) {
                    if (left) first else last
                } else TrackpadBuffer(before.text, 0, first).move(if (left) -1 else 1, 0)
                Selection.setSelection(buffer, destination)
            }
            KeyEvent.KEYCODE_ENTER -> {
                if (!multilineDraft) { onSubmit(); return true }
                removeComposingSpans(buffer)
                buffer.replace(first, last, "\n")
                Selection.setSelection(buffer, first + 1)
            }
            else -> return false
        }
        val after = snapshot()
        if (before != after) onRawKeySelectionChanged(before, after)
        scheduleChange()
        return true
    }

    override fun performEditorAction(actionCode: Int): Boolean {
        if (closed) return false
        if (multilineDraft) return sendKeyEvent(KeyEvent(KeyEvent.ACTION_DOWN, KeyEvent.KEYCODE_ENTER))
        onSubmit()
        return true
    }
    override fun performContextMenuAction(id: Int): Boolean {
        if (closed || id != android.R.id.paste || pasteText == null) return false
        val before = snapshot()
        val first = minOf(before.selectionStart, before.selectionEnd)
        val last = maxOf(before.selectionStart, before.selectionEnd)
        if (first !in 0..buffer.length || last !in first..buffer.length) return false
        val value = pasteText.invoke() ?: return false
        if (closed || snapshot() != before || value.isEmpty() ||
            value.length > EmoteCatalog.MAX_TEXT_LENGTH - (buffer.length - (last - first))) return false
        // The callback is invoked only for a user-initiated paste. Copy out plain text,
        // not StyledText spans or content URIs; never trim or normalize the contents.
        val literal = value.toString()
        removeComposingSpans(buffer)
        buffer.replace(first, last, literal)
        Selection.setSelection(buffer, first + literal.length)
        scheduleChange()
        return true
    }

    /** Native selection/text changes in the shared emote editor use the same acknowledgements. */
    fun notifyExternalChange() = scheduleChange()
    override fun requestCursorUpdates(cursorUpdateMode: Int): Boolean = false
    override fun requestCursorUpdates(cursorUpdateMode: Int, cursorUpdateFilter: Int): Boolean = false

    private fun scheduleChange() {
        if (closed || batchDepth != 0) return
        handler.removeCallbacks(notification)
        handler.post(notification)
    }

    /** Safe after TypingSession returns; selection acknowledgements never re-enter word composition. */
    fun flushChanges() {
        handler.removeCallbacks(notification)
        if (closed || batchDepth != 0) return
        val next = snapshot()
        if (next == notified) return
        val old = notified
        notified = next
        onChanged(old, next)
    }

    /** Owners reset the TypingSession when clearing the query outside its editing actions. */
    fun clear() {
        if (closed) return
        removeComposingSpans(buffer)
        buffer.clear()
        Selection.setSelection(buffer, 0)
        scheduleChange()
    }

    /** Scrub transient text and suppress stale callbacks on search exit/editor switch. */
    override fun close() {
        handler.removeCallbacks(notification)
        closed = true
        batchDepth = 0
        removeComposingSpans(buffer)
        buffer.clear()
        Selection.setSelection(buffer, 0)
        notified = snapshot()
    }

    // Framework closeConnection exists from API 24; direct owner close() is API-23-safe.
    override fun closeConnection() {
        try {
            if (android.os.Build.VERSION.SDK_INT >= 24) super.closeConnection()
        } finally {
            close()
        }
    }
}
