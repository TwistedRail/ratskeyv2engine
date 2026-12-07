package com.ratskey.v2.ui.settings.system

import android.app.Activity
import android.content.Intent
import com.ratskey.v2.diagnostics.Diagnostics
import android.widget.LinearLayout
import android.widget.TextView
import com.ratskey.v2.R
import com.ratskey.v2.ui.KeyboardDisplayBar
import com.ratskey.v2.ui.settings.SettingsCategoryActivity
import com.ratskey.v2.ui.settings.SettingsPage
import com.ratskey.v2.ui.settings.designsystem.SettingsChrome
import com.ratskey.v2.ui.settings.profile.ProfileTransferActivity

internal class SystemSettingsPage(
    activity: Activity,
    chrome: SettingsChrome,
    body: LinearLayout,
) : SettingsPage(activity, chrome, body) {
    private lateinit var statusTitle: TextView
    private lateinit var statusNote: TextView
    private val status = KeyboardSetupStatus(activity) { state ->
        statusTitle.text = label(state.titleRes)
        statusNote.text = label(state.descriptionRes)
    }

    override fun render() {
        val keyboard = chrome.card(body, label(R.string.settings_keyboard_setup))
        statusTitle = chrome.heading("").apply { setTextColor(chrome.tokens.highlightText) }
        statusNote = chrome.text("", 13f, muted = true)
        keyboard.addView(statusTitle)
        keyboard.addView(statusNote)
        chrome.addRow(keyboard, button(label(R.string.settings_enable_keyboard)) { status.enable() })
        chrome.addRow(keyboard, button(label(R.string.keyboard_select)) { status.select() })
        chrome.addRow(keyboard, toggle(KeyboardDisplayBar.SYSTEM_CONTROLS_KEY,
            label(R.string.settings_keyboard_switching_and_hide_toolbar_page), true))

        val privacy = chrome.card(body, label(R.string.settings_privacy_heading))
        privacy.addView(chrome.text(label(R.string.settings_adaptive_ranking_privacy_note), 13f, muted = true))
        chrome.addRow(privacy, button(label(R.string.settings_manage_learned_rankings)) {
            activity.startActivity(SettingsCategoryActivity.intent(activity, SettingsCategoryActivity.Category.TYPING))
        })
        val profile = chrome.card(body)
        chrome.addRow(profile, button(label(R.string.profile_transfer_row)) {
            activity.startActivity(Intent(activity, ProfileTransferActivity::class.java))
        })
        Diagnostics.settingsEntry(activity)?.let { (title, intent) ->
            val diagnostics = chrome.card(body)
            chrome.addRow(diagnostics, button(title) { activity.startActivity(intent) })
        }
        status.refresh()
    }

    override fun resume() = status.resume()
    override fun pause() = status.pause()
    override fun windowFocused() = status.refresh()
}
