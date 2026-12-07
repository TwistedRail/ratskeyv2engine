package com.ratskey.v2.ui

import android.content.Context
import android.content.res.ColorStateList
import android.graphics.Typeface
import android.graphics.drawable.RippleDrawable
import android.text.Editable
import android.text.InputType
import android.text.TextWatcher
import android.view.Gravity
import android.view.inputmethod.EditorInfo
import android.view.inputmethod.InputConnection
import android.widget.EditText
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import com.ratskey.v2.R
import com.ratskey.v2.data.KeyboardTheme
import com.ratskey.v2.data.ThemeFill
import kotlin.math.roundToInt

/**
 * Modal card inside the IME window, above its own keyboard. It deliberately does not
 * create another system input connection: keyboard gestures target the same local
 * Editable as the native text field, never the application behind the keyboard.
 */
internal class EmoteDraftEditor(
    context: Context,
    theme: KeyboardTheme,
    titleRes: Int,
    initialText: String,
) : LinearLayout(context) {
    var onChanged: (() -> Unit)? = null
    var onPaste: (() -> Boolean)? = null
    var onCancel: (() -> Unit)? = null
    var onSave: (() -> Unit)? = null

    private val tokens = NativeUiTokens.from(theme)
    private fun dp(value: Int) = (value * resources.displayMetrics.density).roundToInt()

    private val textField = object : EditText(context) {
        // Avoid asking Android to start a second input session in the IME's own window.
        override fun onCreateInputConnection(outAttrs: EditorInfo): InputConnection? = null

        override fun onSelectionChanged(selStart: Int, selEnd: Int) {
            super.onSelectionChanged(selStart, selEnd)
            onChanged?.invoke()
        }

        override fun onTextContextMenuItem(id: Int): Boolean = when (id) {
            android.R.id.paste, android.R.id.pasteAsPlainText -> onPaste?.invoke() == true
            else -> super.onTextContextMenuItem(id)
        }
    }.apply {
        inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_FLAG_MULTI_LINE or
            InputType.TYPE_TEXT_FLAG_NO_SUGGESTIONS
        setSingleLine(false)
        setHorizontallyScrolling(true) // Preserve ASCII-art line layout instead of wrapping it.
        showSoftInputOnFocus = false
        imeOptions = EditorInfo.IME_FLAG_NO_PERSONALIZED_LEARNING or EditorInfo.IME_FLAG_NO_EXTRACT_UI
        gravity = Gravity.TOP or Gravity.LEFT
        typeface = Typeface.MONOSPACE
        textSize = 18f
        setTextColor(tokens.primaryText)
        setHintTextColor(tokens.mutedText)
        hint = context.getString(R.string.picker_emote_multiline_hint)
        contentDescription = context.getString(R.string.picker_emote_multiline_field)
        setSelectAllOnFocus(false)
        background = ThemeSurface(tokens.contentSurface, tokens.contentFill, dp(6).toFloat(),
            tokens.border, dp(1).toFloat())
        setPadding(dp(12), dp(10), dp(12), dp(10))
        minHeight = dp(96)
        maxLines = 6
        setText(initialText)
        setSelection(length())
        addTextChangedListener(object : TextWatcher {
            override fun beforeTextChanged(s: CharSequence?, start: Int, count: Int, after: Int) = Unit
            override fun onTextChanged(s: CharSequence?, start: Int, before: Int, count: Int) {
                onChanged?.invoke()
            }
            override fun afterTextChanged(s: Editable?) = Unit
        })
    }

    // No copies/synchronization between the text field and the detached InputConnection.
    val editable: Editable get() = textField.text

    private val status = TextView(context).apply {
        textSize = 13f
        maxLines = 2
        setTextColor(tokens.mutedText)
        accessibilityLiveRegion = ACCESSIBILITY_LIVE_REGION_POLITE
        visibility = GONE
    }

    private fun action(labelRes: Int, primary: Boolean = false, click: () -> Unit) =
        TextView(context).apply {
            text = context.getString(labelRes)
            textSize = 16f
            gravity = Gravity.CENTER
            isClickable = true
            isFocusable = true
            minHeight = dp(48)
            setPadding(dp(4), dp(4), dp(4), dp(4))
            setTextColor(if (primary) tokens.selectedText else tokens.primaryText)
            background = RippleDrawable(ColorStateList.valueOf(tokens.pressedSurface),
                ThemeSurface(if (primary) tokens.selectedSurface else tokens.controlSurface,
                    ThemeFill.solid(if (primary) tokens.selectedSurface else tokens.controlSurface),
                    dp(6).toFloat()), null)
            setOnClickListener { click() }
        }

    private val save = action(R.string.action_save, primary = true) { onSave?.invoke() }

    init {
        orientation = VERTICAL
        layoutDirection = context.resources.configuration.layoutDirection
        background = ThemeSurface(tokens.background, tokens.backgroundFill, dp(8).toFloat(),
            tokens.highlightText, dp(1).toFloat())
        val body = LinearLayout(context).apply {
            orientation = VERTICAL
            setPadding(dp(10), dp(8), dp(10), dp(8))
        }
        body.addView(TextView(context).apply {
            text = context.getString(titleRes)
            textSize = 18f
            typeface = Typeface.DEFAULT_BOLD
            setTextColor(tokens.primaryText)
            setPadding(dp(2), 0, dp(2), dp(6))
            gravity = Gravity.START
        }, LayoutParams(-1, -2))
        body.addView(textField, LayoutParams(-1, -2, 1f))
        body.addView(status, LayoutParams(-1, -2).apply { topMargin = dp(4) })
        body.addView(LinearLayout(context).apply {
            orientation = HORIZONTAL
            val paste = action(R.string.action_paste) { onPaste?.invoke() }
            val cancel = action(R.string.action_cancel) { onCancel?.invoke() }
            for ((index, button) in listOf(paste, cancel, save).withIndex()) {
                addView(button, LayoutParams(0, -2, 1f).apply {
                    if (index > 0) marginStart = dp(6)
                })
            }
        }, LayoutParams(-1, -2).apply { topMargin = dp(8) })
        addView(ScrollView(context).apply {
            isFillViewport = true
            addView(body, android.widget.FrameLayout.LayoutParams(-1, -2))
        }, LayoutParams(-1, -1))
    }

    fun setValidation(message: String?, canSave: Boolean) {
        status.text = message.orEmpty()
        status.visibility = if (message == null) GONE else VISIBLE
        save.isEnabled = canSave
        save.isClickable = canSave
        save.alpha = if (canSave) 1f else .5f
    }

    fun focusEditor() { textField.requestFocus() }

    fun detachCallbacks() {
        onChanged = null
        onPaste = null
        onCancel = null
        onSave = null
    }
}
