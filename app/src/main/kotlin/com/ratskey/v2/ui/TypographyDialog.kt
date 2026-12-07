package com.ratskey.v2.ui

import com.ratskey.v2.R
import com.ratskey.v2.ui.settings.designsystem.SettingsChrome
import com.ratskey.v2.ui.settings.designsystem.SettingsTokens

import android.app.AlertDialog
import android.content.Context
import android.content.SharedPreferences
import android.content.res.ColorStateList
import android.graphics.drawable.GradientDrawable
import android.graphics.drawable.RippleDrawable
import android.view.Gravity
import android.widget.*
import com.ratskey.v2.data.ThemeStore

/** Local device sizing controls; profiles remain color/gradient profiles. */
internal fun showTypographyDialog(context: Context, prefs: SharedPreferences, onSaved: () -> Unit) {
    val density = context.resources.displayMetrics.density
    fun dp(v: Int) = (v * density).toInt()
    val theme = ThemeStore(context).active()
    val chrome = SettingsTokens.forContext(context)
    fun surface(color: Int) = GradientDrawable().apply {
        setColor(color)
        cornerRadius = SettingsTokens.CARD_RADIUS * density
    }
    var draft = KeyboardTypography.read(prefs)
    val content =
        LinearLayout(context).apply {
            orientation = LinearLayout.VERTICAL
            setBackgroundColor(chrome.contentSurface)
            setPadding(dp(16), dp(8), dp(16), dp(16))
        }
    content.addView(TextView(context).apply {
        text = context.getString(R.string.settings_typography_defaults_note)
        textSize = 13f
        setTextColor(chrome.mutedText)
        setPadding(0, dp(4), 0, dp(10))
    })
    val sample =
        LinearLayout(context).apply {
            orientation = LinearLayout.VERTICAL
            background = ThemeSurface(theme.deck, theme.deckFill, dp(10).toFloat())
            setPadding(dp(10), dp(8), dp(10), dp(8))
        }
    SettingsChrome.preserveTypeface(sample)
    val candidate =
        TextView(context).apply {
            text = context.getString(R.string.typography_hello_world_help)
            gravity = Gravity.CENTER
            setTextColor(theme.text)
        }
    val key =
        TextView(context).apply {
            text = "A B C"
            gravity = Gravity.CENTER
            setTextColor(theme.text)
        }
    val hint =
        TextView(context).apply {
            text = "á     é     ő"
            gravity = Gravity.CENTER
            setTextColor(theme.text)
        }
    val toolbar =
        TextView(context).apply {
            text = context.getString(R.string.typography_emoji_copy_paste)
            gravity = Gravity.CENTER
            setTextColor(theme.text)
        }
    sample.addView(candidate, LinearLayout.LayoutParams(-1, dp(42)))
    sample.addView(key, LinearLayout.LayoutParams(-1, dp(84)))
    sample.addView(hint, LinearLayout.LayoutParams(-1, dp(28)))
    sample.addView(toolbar, LinearLayout.LayoutParams(-1, dp(42)))
    content.addView(sample)
    val updates = mutableListOf<() -> Unit>()
    fun redraw() {
        candidate.textSize = draft.candidateSp.toFloat()
        key.textSize = draft.keySp.toFloat()
        hint.textSize = draft.hintSp.toFloat()
        toolbar.textSize = draft.toolbarSp.toFloat()
    }
    fun slider(name: String, min: Int, max: Int, read: () -> Int, write: (Int) -> Unit) {
        val title =
            TextView(context).apply {
                text = context.getString(R.string.typography_value, name, read())
                setTextColor(chrome.primaryText)
                setPadding(0, dp(12), 0, 0)
            }
        content.addView(title)
        val bar =
            SeekBar(context).apply {
                this.max = max - min
                progress = read() - min
                contentDescription = name
                progressTintList = ColorStateList.valueOf(chrome.highlightText)
                progressBackgroundTintList = ColorStateList.valueOf(chrome.controlSurface)
                thumbTintList = ColorStateList.valueOf(chrome.primaryText)
                setOnSeekBarChangeListener(
                    object : SeekBar.OnSeekBarChangeListener {
                        override fun onProgressChanged(
                            bar: SeekBar,
                            progress: Int,
                            fromUser: Boolean,
                        ) {
                            if (fromUser) {
                                write(min + progress)
                                title.text = context.getString(R.string.typography_value, name, read())
                                redraw()
                            }
                        }

                        override fun onStartTrackingTouch(bar: SeekBar) {}

                        override fun onStopTrackingTouch(bar: SeekBar) {}
                    }
                )
            }
        content.addView(bar)
        updates.add {
            bar.progress = read() - min
            title.text = context.getString(R.string.typography_value, name, read())
        }
    }
    slider(context.getString(R.string.typography_key_labels), KeyboardTypography.MIN_KEY_SP, KeyboardTypography.MAX_KEY_SP, { draft.keySp }) {
        draft = draft.copy(keySp = it)
    }
    slider(context.getString(R.string.typography_secondary_hints), 9, 16, { draft.hintSp }) { draft = draft.copy(hintSp = it) }
    slider(context.getString(R.string.typography_word_suggestions), 14, 24, { draft.candidateSp }) {
        draft = draft.copy(candidateSp = it)
    }
    slider(context.getString(R.string.typography_toolbar_labels), 12, 19, { draft.toolbarSp }) { draft = draft.copy(toolbarSp = it) }
    content.addView(
        Button(context).apply {
            text = context.getString(R.string.action_reset_defaults)
            isAllCaps = false
            minHeight = dp(48)
            setTextColor(chrome.primaryText)
            background = RippleDrawable(ColorStateList.valueOf(chrome.pressedSurface),
                surface(chrome.controlSurface), null)
            elevation = 0f
            stateListAnimator = null
            setOnClickListener {
                draft = KeyboardTypography()
                updates.forEach { it() }
                redraw()
            }
        }
    )
    redraw()
    val dialog = AlertDialog.Builder(context)
        .setTitle(context.getString(R.string.keyboard_text_size))
        .setView(ScrollView(context).apply { addView(content) })
        .setNegativeButton(context.getString(R.string.action_cancel), null)
        .setPositiveButton(context.getString(R.string.action_apply)) { _, _ ->
            draft.write(prefs)
            onSaved()
        }
        .show()
    SettingsChrome(context, chrome).styleDialog(dialog)
}
