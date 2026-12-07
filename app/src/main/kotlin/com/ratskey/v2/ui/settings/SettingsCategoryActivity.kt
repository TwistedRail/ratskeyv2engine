package com.ratskey.v2.ui.settings

import android.app.Activity
import android.content.Context
import android.content.Intent
import android.os.Bundle
import android.widget.LinearLayout
import android.widget.ScrollView
import com.ratskey.v2.R
import com.ratskey.v2.ui.settings.about.AboutSettingsPage
import com.ratskey.v2.ui.settings.appearance.AppearanceSettingsPage
import com.ratskey.v2.ui.settings.appearance.KeyboardHeightSettingsPage
import com.ratskey.v2.ui.settings.designsystem.SettingsChrome
import com.ratskey.v2.ui.settings.designsystem.SettingsIcon
import com.ratskey.v2.ui.settings.designsystem.SettingsTokens
import com.ratskey.v2.ui.settings.feedback.FeedbackSettingsPage
import com.ratskey.v2.ui.settings.language.LanguageSettingsPage
import com.ratskey.v2.ui.settings.system.SystemSettingsPage
import com.ratskey.v2.ui.settings.typing.TypingSettingsPage

/** Non-exported host for typed settings routes; individual pages own their preference state. */
class SettingsCategoryActivity : Activity() {
    enum class Category(val titleRes: Int, val subtitleRes: Int, internal val icon: SettingsIcon) {
        LANGUAGE(R.string.settings_language_layout, R.string.settings_category_language_note, SettingsIcon.GLOBE),
        TYPING(R.string.settings_category_typing, R.string.settings_category_typing_note, SettingsIcon.TYPING),
        APPEARANCE(R.string.appearance_title, R.string.settings_category_appearance_note, SettingsIcon.PALETTE),
        HEIGHT(R.string.settings_keyboard_height_title, R.string.settings_keyboard_height_page_note, SettingsIcon.PALETTE),
        FEEDBACK(R.string.settings_category_feedback, R.string.settings_category_feedback_note, SettingsIcon.FEEDBACK),
        SYSTEM(R.string.settings_category_system, R.string.settings_category_system_note, SettingsIcon.SYSTEM),
        ABOUT(R.string.settings_about_title, R.string.settings_about_note, SettingsIcon.ABOUT),
    }

    companion object {
        private const val EXTRA_CATEGORY = "settings_category"
        fun intent(context: Context, category: Category) =
            Intent(context, SettingsCategoryActivity::class.java).putExtra(EXTRA_CATEGORY, category.name)
    }

    private lateinit var page: SettingsPage
    private lateinit var chrome: SettingsChrome
    private lateinit var scroll: ScrollView

    override fun onCreate(state: Bundle?) {
        SettingsChrome.applyActivityTheme(this)
        super.onCreate(state)
        SettingsChrome.applySystemBars(this)
        val category = Category.entries.firstOrNull { it.name == intent.getStringExtra(EXTRA_CATEGORY) }
            ?: run { finish(); return }
        chrome = SettingsChrome(this)
        val root = chrome.column().apply {
            setBackgroundColor(chrome.tokens.background)
            setPadding(chrome.dp(16), chrome.dp(8), chrome.dp(16), chrome.dp(16))
        }
        root.addView(chrome.appBar(getString(category.titleRes), getString(R.string.action_back)) { finish() })
        val body = chrome.column()
        scroll = ScrollView(this).apply {
            isFillViewport = true
            addView(body)
        }
        root.addView(scroll, LinearLayout.LayoutParams(-1, 0, 1f))
        page = when (category) {
            Category.LANGUAGE -> LanguageSettingsPage(this, chrome, body)
            Category.TYPING -> TypingSettingsPage(this, chrome, body)
            Category.APPEARANCE -> AppearanceSettingsPage(this, chrome, body)
            Category.HEIGHT -> KeyboardHeightSettingsPage(this, chrome, body)
            Category.FEEDBACK -> FeedbackSettingsPage(this, chrome, body)
            Category.SYSTEM -> SystemSettingsPage(this, chrome, body)
            Category.ABOUT -> AboutSettingsPage(this, chrome, body)
        }
        page.render()
        root.applySettingsInsets(chrome, 16, 8, 16, 16)
        setContentView(root)
        chrome.styleTree(root)
        // Accent changes recreate native settings chrome; keep the user's scroll location.
        state?.getInt("settings_scroll_y")?.let { y -> scroll.post { scroll.scrollTo(0, y) } }
    }

    override fun onSaveInstanceState(outState: Bundle) {
        if (::scroll.isInitialized) outState.putInt("settings_scroll_y", scroll.scrollY)
        super.onSaveInstanceState(outState)
    }

    override fun onResume() {
        super.onResume()
        if (!::page.isInitialized) return
        if (chrome.tokens != SettingsTokens.forContext(this)) {
            recreate()
            return
        }
        page.resume()
    }

    override fun onPause() {
        if (::page.isInitialized) page.pause()
        super.onPause()
    }

    override fun onWindowFocusChanged(hasFocus: Boolean) {
        super.onWindowFocusChanged(hasFocus)
        if (hasFocus && ::page.isInitialized) page.windowFocused()
    }
}
