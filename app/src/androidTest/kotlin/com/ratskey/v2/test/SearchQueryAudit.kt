package com.ratskey.v2.test

import android.content.Context
import android.text.InputType
import android.view.KeyEvent
import android.view.inputmethod.EditorInfo
import android.view.inputmethod.InputConnection
import android.view.inputmethod.InputConnectionWrapper
import android.os.Build
import com.ratskey.engine.WordCandidate
import com.ratskey.v2.data.DictionaryRepository
import com.ratskey.v2.data.KeyboardTheme
import com.ratskey.v2.R
import com.ratskey.v2.ui.EmoteDraftEditor
import android.text.Selection
import com.ratskey.v2.ime.FormattingOptions
import com.ratskey.v2.ime.RecognitionCache
import com.ratskey.v2.ime.TypingPreferences
import com.ratskey.v2.ime.TypingSession
import com.ratskey.v2.ime.DictionaryWordOffer
import com.ratskey.v2.layout.LayoutRepository
import android.view.inputmethod.ExtractedTextRequest
import com.ratskey.v2.ime.SearchQueryConnection

/** Invoke on the main thread from the dedicated instrumentation runner. */
internal object SearchQueryAudit {
    fun run(context: Context) {
        val changes = mutableListOf<String>()
        val query = SearchQueryConnection(context, onChanged = { _, after -> changes.add(after.text) })
        check(query.setComposingText("smil", 1))
        check(query.setComposingText("smile", 1))
        check(query.finishComposingText())
        query.flushChanges()
        check(query.text == "smile")
        check(changes == listOf("smile"))
        check(query.setSelection(0, 5))
        check(query.commitText("cat", 1))
        check(query.text == "cat")
        query.sendKeyEvent(KeyEvent(KeyEvent.ACTION_DOWN, KeyEvent.KEYCODE_DEL))
        check(query.text == "ca")
        check(query.commitText("🐈", 1))
        query.sendKeyEvent(KeyEvent(KeyEvent.ACTION_DOWN, KeyEvent.KEYCODE_DEL))
        check(query.text == "ca")
        val extracted = query.getExtractedText(ExtractedTextRequest(), 0) ?: error("Missing local snapshot")
        check(extracted.text.toString() == "ca")
        check(extracted.selectionStart == 2)
        check(!query.performContextMenuAction(android.R.id.paste))
        query.close()
        check(query.text.isEmpty())
        check(query.getExtractedText(ExtractedTextRequest(), 0) == null)
        val count = changes.size
        query.flushChanges()
        check(changes.size == count)
        verifyEmoteDraft(context)
        verifySessionIsolation(context)
        verifyRecovery(context)
    }

    /** Real multiline EditText and detached connection share one editable, not the host. */
    private fun verifyEmoteDraft(context: Context) {
        val art = "  /\\_/\\  \n ( o.o ) \n\n\t > ^ <  \n"
        val editor = EmoteDraftEditor(context, KeyboardTheme.carbon(), R.string.picker_emote_add_title, "")
        var clipboardReads = 0
        var clip = art
        val query = SearchQueryConnection(context, externalBuffer = editor.editable,
            pasteText = { clipboardReads++; clip })
        editor.onChanged = query::notifyExternalChange
        try {
            check(clipboardReads == 0)
            check(query.performContextMenuAction(android.R.id.paste))
            check(clipboardReads == 1 && query.text == art && editor.editable.toString() == art)
            check(query.setSelection(2, 5))
            clip = "  🐈\n"
            check(query.performContextMenuAction(android.R.id.paste))
            val expected = art.substring(0, 2) + clip + art.substring(5)
            check(query.text == expected)
            // Native selection must be the exact selection used by the IME.
            Selection.setSelection(editor.editable, expected.length)
            query.sendKeyEvent(KeyEvent(KeyEvent.ACTION_DOWN, KeyEvent.KEYCODE_ENTER))
            check(query.text == expected + "\n")
            clip = "x".repeat(4097)
            check(!query.performContextMenuAction(android.R.id.paste))
            check(query.text == expected + "\n")
            check(query.setSelection(0, query.text.length))
            clip = ("  ░▒▓  \n").repeat(512)
            check(clip.length == 4096)
            check(query.performContextMenuAction(android.R.id.paste))
            check(query.text == clip && editor.editable.toString() == clip)
            query.flushChanges()
        } finally {
            editor.detachCallbacks()
            query.close()
        }
        check(editor.editable.isEmpty())
        check(!query.performContextMenuAction(android.R.id.paste))
        check(clipboardReads == 4)
    }

    /** Rejection is not authorization to resend a word or to write through a new owner. */
    private fun verifyRecovery(context: Context) {
        val language = LayoutRepository(context).language("en")
        val cache = RecognitionCache(DictionaryRepository(context))
        val first = SearchQueryConnection(context)
        val replacement = SearchQueryConnection(context)
        val composed = mutableListOf<String>()
        var rejectCompose = true
        var rejectFinish = false
        val editor = object : InputConnectionWrapper(first, false) {
            override fun setComposingText(text: CharSequence?, newCursorPosition: Int): Boolean {
                composed += text.toString()
                return !rejectCompose && super.setComposingText(text, newCursorPosition)
            }

            override fun finishComposingText(): Boolean = !rejectFinish && super.finishComposingText()
        }
        var active: InputConnection = editor
        val session = TypingSession({ active }, cache, object : TypingSession.Observer {
            override fun candidates(words: List<WordCandidate>, typedWord: DictionaryWordOffer?) = Unit
            override fun autoCapitalize(enabled: Boolean) = Unit
        })
        fun info(cursor: Int = 0) = EditorInfo().apply {
            inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_FLAG_NO_SUGGESTIONS
            initialSelStart = cursor
            initialSelEnd = cursor
        }
        try {
            session.begin(info(), language)
            session.explicitText("a")
            check(first.text.isEmpty() && composed == listOf("a"))
            rejectCompose = false
            rejectFinish = true
            session.explicitText("b")
            check(first.text.isEmpty() && composed == listOf("a")) { "Recovery wrote while span remained uncertain" }
            rejectFinish = false
            session.explicitText("c")
            check(first.text == "c" && composed == listOf("a", "c")) { "Rejected prefix was replayed" }
            // A rejected finalization must not let the delimiter overwrite the pending span.
            rejectFinish = true
            session.punctuation(' ')
            check(first.text == "c")
            rejectFinish = false
            session.explicitText("d")
            check(first.text == "cd") { "Failed finalization lost committed text" }
            active = replacement
            check(!session.resume(info(2), language))
            session.explicitText("ignored")
            check(replacement.text.isEmpty())
            // A real restart with a fresh wrapper and exactly the verified
            // existing composition is safe; no old prefix is duplicated.
            active = InputConnectionWrapper(first, false)
            check(session.resume(info(2), language))
            session.explicitText("e")
            check(first.text == "cde")
            active = replacement
            session.begin(info(), language)
            session.explicitText("z")
            session.punctuation(' ')
            session.punctuation(' ')
            check(replacement.text == "z. ") { "Double-space verified replacement did not work" }
            // A selected-text read can return after focus changes. It must not
            // authorize a context-menu operation against the former owner.
            var copyAttempts = 0
            active = object : InputConnectionWrapper(first, false) {
                override fun getSelectedText(flags: Int): CharSequence {
                    active = replacement
                    return "synthetic selection"
                }

                override fun performContextMenuAction(id: Int): Boolean {
                    copyAttempts++
                    return true
                }
            }
            session.begin(info(), language)
            check(!session.copy() && copyAttempts == 0)
            if (Build.VERSION.SDK_INT >= 24) {
                replacement.closeConnection()
                check(replacement.text.isEmpty() && replacement.getEditable() == null)
            }
        } finally {
            session.end()
            first.close()
            replacement.close()
            cache.close()
        }
    }

    private fun verifySessionIsolation(context: Context) {
        val language = LayoutRepository(context).language("en")
        val geometry = LayoutRepository(context).build(language.alpha, 1080, 140).geometry
        val cache = RecognitionCache(DictionaryRepository(context))
        val observer = object : TypingSession.Observer {
            override fun candidates(words: List<WordCandidate>, typedWord: DictionaryWordOffer?) = Unit
            override fun autoCapitalize(enabled: Boolean) = Unit
        }
        val hostConnection = SearchQueryConnection(context)
        val queryConnection = SearchQueryConnection(context)
        val host = TypingSession({ hostConnection }, cache, observer)
        val query = TypingSession({ queryConnection }, cache, observer)
        fun editor(password: Boolean = false) = EditorInfo().apply {
            inputType = InputType.TYPE_CLASS_TEXT or
                if (password) InputType.TYPE_TEXT_VARIATION_PASSWORD else InputType.TYPE_TEXT_FLAG_NO_SUGGESTIONS
            imeOptions = EditorInfo.IME_FLAG_NO_PERSONALIZED_LEARNING
            initialSelStart = 0
            initialSelEnd = 0
        }
        try {
            host.begin(editor(), language)
            host.setGeometry(geometry)
            host.updateTypingPreferences(TypingPreferences(normal = FormattingOptions(spaceAfterPunctuation = true)))
            host.explicitText("before")
            check(hostConnection.snapshot().composingStart == 0)
            check(host.insertSymbol("漢"))
            check(hostConnection.snapshot().composingStart == -1)
            check(host.insertSymbol("字"))
            check(hostConnection.text == "before漢字")
            host.punctuation('.')
            check(host.insertSymbol("🐈"))
            check(host.insertSymbol("🙂"))
            check(hostConnection.text == "before漢字. 🐈🙂")

            query.begin(editor(), language)
            query.setGeometry(geometry)
            query.explicitText("smile")
            check(query.beginTrackpad())
            check(query.moveTrackpad(-24f, 0f, 1f))
            check(queryConnection.snapshot().selectionStart == 3)
            query.selectTrackpad(true)
            check(query.moveTrackpad(-24f, 0f, 1f))
            query.endTrackpad()
            // Selection.start is the directional anchor, including backwards selections.
            check(queryConnection.snapshot().selectionStart == 3)
            check(queryConnection.snapshot().selectionEnd == 1)
            query.insertAlternate("X")
            check(queryConnection.text == "sXle")
            check(hostConnection.text == "before漢字. 🐈🙂")
            query.end()

            host.begin(editor(password = true), language)
            check(!host.insertSymbol("🙂"))
            check(hostConnection.text == "before漢字. 🐈🙂")
            host.end()
            check(!host.insertSymbol("🙂"))
        } finally {
            queryConnection.close()
            hostConnection.close()
            cache.close()
        }
    }
}
