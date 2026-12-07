package com.ratskey.v2.ui.settings.appearance

import android.app.Activity
import android.content.SharedPreferences
import android.content.res.Configuration
import android.view.View
import android.widget.Button
import android.widget.LinearLayout
import com.ratskey.v2.R
import com.ratskey.v2.data.ThemeStore
import com.ratskey.v2.layout.KeyboardSelection
import com.ratskey.v2.layout.LayoutRepository
import com.ratskey.v2.ui.KeyboardHeightPolicy
import com.ratskey.v2.ui.KeyboardTypography
import com.ratskey.v2.ui.heightLabel
import com.ratskey.v2.ui.settings.SettingsPage
import com.ratskey.v2.ui.settings.appearance.preview.KeyboardPreviewCache
import com.ratskey.v2.ui.settings.appearance.preview.KeyboardPreviewView
import com.ratskey.v2.ui.settings.designsystem.SettingsChrome

/** Manual access to the same four per-orientation steps used by the resize gesture. */
internal class KeyboardHeightSettingsPage(
    activity: Activity,
    chrome: SettingsChrome,
    body: LinearLayout,
) : SettingsPage(activity, chrome, body) {
    private val themes = ThemeStore(activity)
    private val layouts = LayoutRepository(activity)
    private val selection = KeyboardSelection(prefs, layouts)
    private val landscape get() = activity.resources.configuration.orientation == Configuration.ORIENTATION_LANDSCAPE
    private val preferenceKey get() = KeyboardHeightPolicy.preferenceKey(landscape)
    private val choices = mutableMapOf<Int, Button>()
    private lateinit var preview: KeyboardPreviewView
    private var resumed = false
    private val listener = SharedPreferences.OnSharedPreferenceChangeListener { _, key ->
        activity.runOnUiThread {
            if (resumed && !activity.isDestroyed &&
                (KeyboardHeightPolicy.isPreference(key) || KeyboardSelection.isSelectionPreference(key) ||
                    KeyboardTypography.isPreference(key))) refresh()
        }
    }

    override fun render() {
        val orientationTitle = label(if (landscape) R.string.settings_height_landscape else R.string.settings_height_portrait)
        body.addView(chrome.heading(orientationTitle))
        body.addView(chrome.text(label(R.string.settings_keyboard_height_page_note), 13f, muted = true))
        preview = KeyboardPreviewView(activity, KeyboardPreviewCache(activity, layouts)).apply {
            importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_YES
            contentDescription = label(R.string.preview_sample_keyboard_appearance)
        }
        body.addView(preview, LinearLayout.LayoutParams(-1, -2).apply {
            topMargin = chrome.gap
            bottomMargin = chrome.dp(12)
        })
        val options = chrome.card(body)
        for (level in KeyboardHeightPolicy.SMALLEST..KeyboardHeightPolicy.LARGEST) {
            val choice = chrome.button(activity.heightLabel(level)) {
                // Preserve the other orientation and all appearance preferences.
                prefs.edit().putInt(preferenceKey, level).apply()
                refresh()
            }
            choices[level] = choice
            chrome.addRow(options, choice)
        }
        body.addView(chrome.text(label(R.string.settings_keyboard_height_note), 13f, muted = true))
        refresh()
    }

    private fun refresh() {
        val step = KeyboardHeightPolicy.normalize(prefs.getInt(preferenceKey, KeyboardHeightPolicy.SMALLEST))
        val active = themes.active()
        preview.show(active, selection.current(),
            KeyboardTypography.read(prefs, active.appearance.typography), step)
        for ((level, choice) in choices) {
            val selected = level == step
            choice.isSelected = selected
            choice.setTextColor(if (selected) chrome.tokens.highlightText else chrome.tokens.primaryText)
            choice.background = chrome.ripple(
                if (selected) chrome.tokens.selectedSurface else chrome.tokens.contentSurface,
                stroke = if (selected) chrome.tokens.accent else null,
            )
        }
    }

    override fun resume() {
        resumed = true
        prefs.registerOnSharedPreferenceChangeListener(listener)
        refresh()
    }

    override fun pause() {
        resumed = false
        prefs.unregisterOnSharedPreferenceChangeListener(listener)
    }
}
