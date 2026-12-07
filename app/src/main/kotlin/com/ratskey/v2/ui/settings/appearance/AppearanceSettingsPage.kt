package com.ratskey.v2.ui.settings.appearance

import android.app.Activity
import android.content.Intent
import android.content.SharedPreferences
import android.content.res.Configuration
import android.view.Gravity
import android.view.View
import java.util.Locale
import android.widget.Button
import android.widget.LinearLayout
import android.widget.TextView
import com.ratskey.v2.R
import com.ratskey.v2.data.ThemeStore
import com.ratskey.v2.layout.KeyboardSelection
import com.ratskey.v2.layout.LayoutRepository
import com.ratskey.v2.ui.KeyboardHeightPolicy
import com.ratskey.v2.ui.KeyboardTypography
import com.ratskey.v2.ui.ThemeManagerActivity
import com.ratskey.v2.ui.heightLabel
import com.ratskey.v2.ui.settings.SettingsCategoryActivity
import com.ratskey.v2.ui.settings.SettingsPage
import com.ratskey.v2.ui.settings.appearance.preview.KeyboardPreviewCache
import com.ratskey.v2.ui.settings.appearance.preview.KeyboardPreviewView
import com.ratskey.v2.ui.settings.designsystem.SettingsChrome
import com.ratskey.v2.ui.settings.designsystem.SettingsTokens
import com.ratskey.v2.ui.showTypographyDialog

internal class AppearanceSettingsPage(
    activity: Activity,
    chrome: SettingsChrome,
    body: LinearLayout,
) : SettingsPage(activity, chrome, body) {
    private val themes = ThemeStore(activity)
    private val layouts = LayoutRepository(activity)
    private val selection = KeyboardSelection(prefs, layouts)
    private lateinit var preview: KeyboardPreviewView
    private lateinit var themeRow: LinearLayout
    private lateinit var themeName: TextView
    private lateinit var heightButton: Button
    private var resumed = false
    private val listener = SharedPreferences.OnSharedPreferenceChangeListener { _, key ->
        activity.runOnUiThread {
            if (resumed && !activity.isDestroyed) {
                if (KeyboardSelection.isSelectionPreference(key) ||
                    KeyboardHeightPolicy.isPreference(key) ||
                    KeyboardTypography.isPreference(key)) refreshTheme()
            }
        }
    }

    override fun render() {
        val appearance = chrome.card(body)
        preview = KeyboardPreviewView(activity, KeyboardPreviewCache(activity, layouts), miniature = true).apply {
            importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_NO
        }
        themeName = chrome.text("", 14f, muted = true).apply { setPadding(0, chrome.dp(4), 0, 0) }
        val configuration = activity.resources.configuration
        // Keep the right-side thumbnail in normal layouts; stack only when the
        // available width or font scale would make the active profile hard to read.
        val stacked = configuration.screenWidthDp in 1..320 || configuration.fontScale >= 1.3f
        themeRow = chrome.row().apply {
            orientation = if (stacked) LinearLayout.VERTICAL else LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            background = chrome.ripple(chrome.tokens.contentSurface, 0)
            minimumHeight = chrome.dp(104)
            setPaddingRelative(chrome.dp(14), chrome.dp(12), chrome.dp(14), chrome.dp(12))
            isFocusable = true
            importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_YES
            addView(chrome.column().apply {
                importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_NO_HIDE_DESCENDANTS
                addView(chrome.text(label(R.string.settings_theme_profiles_title), 17f).apply {
                    typeface = chrome.typeface(bold = true)
                    setPadding(0, 0, 0, 0)
                })
                addView(themeName)
            }, if (stacked) LinearLayout.LayoutParams(-1, -2)
                else LinearLayout.LayoutParams(0, -2, 1f))
            addView(preview, if (stacked) LinearLayout.LayoutParams(
                chrome.dp(minOf(160, (configuration.screenWidthDp - 64).coerceAtLeast(48))), -2
            ).apply { gravity = Gravity.END; topMargin = chrome.gap }
            else LinearLayout.LayoutParams(0, -2, 1f).apply { marginStart = chrome.dp(12) })
            setOnClickListener { activity.startActivity(Intent(activity, ThemeManagerActivity::class.java)) }
        }
        heightButton = button("") {
            activity.startActivity(SettingsCategoryActivity.intent(activity, SettingsCategoryActivity.Category.HEIGHT))
        }
        chrome.addRow(appearance, themeRow)
        chrome.addRow(appearance, button(label(R.string.settings_keyboard_text_size)) {
            showTypographyDialog(activity, prefs) { refreshTheme() }
        })
        chrome.addRow(appearance, heightButton)

        val chromeCard = chrome.card(body, label(R.string.settings_chrome_heading))
        val follow = prefs.getBoolean(SettingsTokens.FOLLOW_THEME_ACCENT, false)
        val custom = prefs.getInt(SettingsTokens.CUSTOM_ACCENT, SettingsTokens.DEFAULT_ACCENT) or 0xff000000.toInt()
        val accentChoices = chrome.column().apply {
            setPaddingRelative(chrome.gap, chrome.gap, chrome.gap, chrome.gap)
            addView(chrome.button(label(R.string.settings_accent_match), selected = follow) {
                if (!follow) {
                    prefs.edit().putBoolean(SettingsTokens.FOLLOW_THEME_ACCENT, true).apply()
                    activity.recreate()
                }
            }, LinearLayout.LayoutParams(-1, -2))
            addView(chrome.row().apply {
                setPaddingRelative(chrome.dp(14), chrome.gap, chrome.gap, chrome.gap)
                background = chrome.ripple(
                    if (follow) chrome.tokens.contentSurface else chrome.tokens.selectedSurface,
                    stroke = if (follow) null else chrome.tokens.accent)
                minimumHeight = chrome.dp(72)
                isSelected = !follow
                isFocusable = true
                val title = label(R.string.settings_accent_custom)
                val hex = String.format(Locale.ROOT, "#%06X", custom and 0xffffff)
                contentDescription = "$title, $hex"
                addView(chrome.column().apply {
                    addView(chrome.text(title).apply {
                        setTextColor(if (follow) chrome.tokens.primaryText else chrome.tokens.highlightText)
                        typeface = chrome.typeface(bold = true)
                        setPadding(0, 0, 0, 0)
                    })
                    addView(chrome.text(hex, 13f, muted = true).apply { setPadding(0, chrome.dp(4), 0, 0) })
                }, LinearLayout.LayoutParams(0, -2, 1f))
                addView(View(activity).apply {
                    background = chrome.surface(custom, stroke = chrome.tokens.border)
                    importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_NO
                }, LinearLayout.LayoutParams(chrome.dp(44), chrome.dp(44)).apply { marginStart = chrome.gap })
                setOnClickListener {
                    showSettingsAccentPicker(activity, chrome, custom) { color ->
                        prefs.edit().putInt(SettingsTokens.CUSTOM_ACCENT, color)
                            .putBoolean(SettingsTokens.FOLLOW_THEME_ACCENT, false).apply()
                        activity.recreate()
                    }
                }
            }, LinearLayout.LayoutParams(-1, -2).apply { topMargin = chrome.gap })
        }
        chromeCard.addView(accentChoices)
        chromeCard.addView(chrome.text(label(R.string.settings_accent_custom_note), 13f, muted = true))

        refreshTheme()
    }

    private fun heightPreferenceKey() = KeyboardHeightPolicy.preferenceKey(
        activity.resources.configuration.orientation == Configuration.ORIENTATION_LANDSCAPE,
    )

    private fun refreshTheme() {
        val active = themes.active()
        val state = selection.current()
        val step = KeyboardHeightPolicy.normalize(prefs.getInt(heightPreferenceKey(), 0))
        preview.show(active, state, KeyboardTypography.read(prefs, active.appearance.typography),
            step)
        themeName.text = active.name
        themeRow.contentDescription = activity.getString(R.string.settings_theme_profiles_description, active.name)
        heightButton.text = activity.getString(R.string.settings_keyboard_height_value, activity.heightLabel(step))
        heightButton.contentDescription = activity.getString(R.string.settings_keyboard_height_description, activity.heightLabel(step))
    }

    override fun resume() {
        resumed = true
        prefs.registerOnSharedPreferenceChangeListener(listener)
        refreshTheme()
    }

    override fun pause() {
        resumed = false
        prefs.unregisterOnSharedPreferenceChangeListener(listener)
    }
}
