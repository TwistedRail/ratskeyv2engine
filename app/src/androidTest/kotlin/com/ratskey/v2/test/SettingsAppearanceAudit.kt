package com.ratskey.v2.test

import android.accessibilityservice.AccessibilityService
import android.app.Instrumentation
import android.content.Intent
import android.content.res.Configuration
import android.os.Bundle
import android.os.SystemClock
import android.view.accessibility.AccessibilityNodeInfo
import com.ratskey.v2.R
import com.ratskey.v2.data.ThemeStore
import com.ratskey.v2.ui.KeyboardHeightPolicy
import com.ratskey.v2.ui.SetupActivity
import com.ratskey.v2.ui.heightLabel
import com.ratskey.v2.ui.settings.designsystem.SettingsTokens

/** Drives the dashboard theme mode, appearance routes, and accent chooser through visible controls. */
internal object SettingsAppearanceAudit {
    fun run(instrumentation: Instrumentation, report: StringBuilder) {
        val context = instrumentation.targetContext
        val prefs = context.getSharedPreferences("keyboard_preferences", 0)
        val keys = arrayOf(SettingsTokens.DARK_MODE, SettingsTokens.CUSTOM_ACCENT, SettingsTokens.FOLLOW_THEME_ACCENT,
            KeyboardHeightPolicy.PORTRAIT_KEY, KeyboardHeightPolicy.LANDSCAPE_KEY, "picker_density")
        val initial = prefs.all.filterKeys { it in keys }
        val beforeTheme = ThemeStore(context).active()
        val ui = Ui(instrumentation)
        val automation = instrumentation.uiAutomation
        val info = automation.serviceInfo
        info.flags = info.flags or android.accessibilityservice.AccessibilityServiceInfo.FLAG_RETRIEVE_INTERACTIVE_WINDOWS
        automation.serviceInfo = info

        fun setMode(value: String) = check(prefs.getString(SettingsTokens.DARK_MODE, "") == value)
        fun label(res: Int) = context.getString(res)

        try {
            prefs.edit().putString(SettingsTokens.DARK_MODE, "dark")
                .putBoolean(SettingsTokens.FOLLOW_THEME_ACCENT, false)
                .remove(SettingsTokens.CUSTOM_ACCENT).commit()
            instrumentation.startActivitySync(Intent(context, SetupActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TASK))
            ui.click(label(R.string.settings_mode_switch_label))
            ui.await("light mode persisted") { prefs.getString(SettingsTokens.DARK_MODE, "") == "light" }
            check(!SettingsTokens.forContext(context).isDark)
            ui.click(label(R.string.settings_mode_switch_label), longPress = true)
            ui.click(label(R.string.settings_mode_system))
            ui.await("system mode persisted") { prefs.getString(SettingsTokens.DARK_MODE, "") == "system" }
            ui.click(label(R.string.settings_mode_switch_label), longPress = true)
            ui.click(label(R.string.settings_mode_dark))
            ui.await("dark mode persisted") { prefs.getString(SettingsTokens.DARK_MODE, "") == "dark" }
            setMode("dark")
            check(SettingsTokens.forContext(context).isDark)

            ui.click(label(R.string.appearance_title))
            val themeRowLabel = context.getString(R.string.settings_theme_profiles_description, beforeTheme.name)
            ui.await("theme profile row shows active theme") { ui.visible(themeRowLabel) }
            check(!ui.visible(label(R.string.preview_sample_keyboard_appearance))) {
                "Unrelated full keyboard preview still appears on Appearance"
            }
            check(!ui.visiblePrefix(label(R.string.symbol_density))) { "Duplicate density row remains" }
            ui.click(themeRowLabel)
            ui.await("theme profile gallery opened") { ui.visible(label(R.string.theme_library_subtitle)) }
            automation.performGlobalAction(AccessibilityService.GLOBAL_ACTION_BACK)
            ui.await("returned to Appearance") { ui.visible(themeRowLabel) }

            val landscape = context.resources.configuration.orientation == Configuration.ORIENTATION_LANDSCAPE
            val heightKey = KeyboardHeightPolicy.preferenceKey(landscape)
            val oppositeKey = KeyboardHeightPolicy.preferenceKey(!landscape)
            prefs.edit().putInt(heightKey, KeyboardHeightPolicy.SMALLEST)
                .putInt(oppositeKey, 2).putString("picker_density", "comfortable").commit()
            fun heightRow(level: Int) =
                context.getString(R.string.settings_keyboard_height_description, context.heightLabel(level))
            // The row must be actionable even at the smallest (formerly disabled) step.
            ui.click(heightRow(KeyboardHeightPolicy.SMALLEST))
            ui.await("orientation-specific height page opened") {
                ui.visible(label(if (landscape) R.string.settings_height_landscape else R.string.settings_height_portrait))
            }
            check(ui.visible(label(R.string.preview_sample_keyboard_appearance))) { "Height preview is missing" }
            for (level in listOf(1, 2, 3, 0, 2)) {
                ui.click(context.heightLabel(level))
                ui.await("manual keyboard height selection $level") { prefs.getInt(heightKey, -1) == level }
                ui.await("selected height control $level") { ui.selected(context.heightLabel(level)) }
                check(prefs.getInt(oppositeKey, -1) == 2) { "Height selection changed the opposite orientation" }
                check(prefs.getString("picker_density", "") == "comfortable") { "Removed density row changed legacy preference" }
            }
            automation.performGlobalAction(AccessibilityService.GLOBAL_ACTION_BACK)
            ui.await("updated height subtitle on return") { ui.visible(heightRow(2)) }
            report.appendLine("PASS Appearance theme profile row navigates to gallery; dedicated height page selects all four steps, preserves opposite orientation/density and refreshes the subtitle")

            ui.click(label(R.string.settings_accent_custom))
            ui.edit("ABCDE0")
            ui.click(label(R.string.action_cancel))
            check(!prefs.contains(SettingsTokens.CUSTOM_ACCENT)) { "Cancelling a color draft changed settings" }
            ui.click(label(R.string.settings_accent_custom))
            ui.edit("AB12CD")
            ui.click(label(R.string.action_apply))
            ui.await("custom accent committed") { prefs.getInt(SettingsTokens.CUSTOM_ACCENT, 0) == 0xffab12cd.toInt() }
            check(!prefs.getBoolean(SettingsTokens.FOLLOW_THEME_ACCENT, true))
            check(SettingsTokens.forContext(context).accent == 0xffab12cd.toInt())
            ui.click(label(R.string.settings_accent_match))
            ui.await("match keyboard accent persisted") { prefs.getBoolean(SettingsTokens.FOLLOW_THEME_ACCENT, false) }
            check(SettingsTokens.forContext(context).accent == (beforeTheme.accent or 0xff000000.toInt()))
            check(prefs.getInt(SettingsTokens.CUSTOM_ACCENT, 0) == 0xffab12cd.toInt()) { "Matching erased the custom color" }

            ui.click(label(R.string.settings_accent_custom))
            ui.click(label(R.string.action_cancel))
            check(prefs.getBoolean(SettingsTokens.FOLLOW_THEME_ACCENT, false)) { "Cancelling custom choice changed match mode" }
            check(ThemeStore(context).active() == beforeTheme) { "Chrome styling changed the keyboard's theme" }
            report.appendLine("PASS dashboard quick and long-press appearance modes; custom accent exact RGB, Cancel, match and unchanged keyboard theme")
        } finally {
            automation.performGlobalAction(AccessibilityService.GLOBAL_ACTION_BACK)
            instrumentation.waitForIdleSync()
            automation.performGlobalAction(AccessibilityService.GLOBAL_ACTION_BACK)
            instrumentation.waitForIdleSync()
            prefs.edit().apply {
                keys.forEach { key ->
                    when (val value = initial[key]) {
                        is Boolean -> putBoolean(key, value)
                        is Int -> putInt(key, value)
                        is String -> putString(key, value)
                        else -> remove(key)
                    }
                }
            }.commit()
        }
    }

    private class Ui(private val instrumentation: Instrumentation) {
        private fun walk(node: AccessibilityNodeInfo): Sequence<AccessibilityNodeInfo> = sequence {
            yield(node)
            for (i in 0 until node.childCount) node.getChild(i)?.let { yieldAll(walk(it)) }
        }

        private fun nodes() = instrumentation.uiAutomation.windows
            .sortedByDescending { it.layer }.asSequence()
            .mapNotNull { it.root }
            .filter { it.packageName?.toString() == instrumentation.targetContext.packageName }
            .flatMap(::walk)
            .filter { it.isVisibleToUser }

        private fun matches(node: AccessibilityNodeInfo, label: String) =
            listOfNotNull(node.text, node.contentDescription).any {
                it.toString().equals(label, ignoreCase = true) || it.toString().startsWith("$label,", ignoreCase = true)
            }

        fun visible(label: String) = nodes().any { matches(it, label) }

        fun visiblePrefix(label: String) = nodes().any { node ->
            listOfNotNull(node.text, node.contentDescription).any { it.toString().startsWith(label, ignoreCase = true) }
        }

        fun selected(label: String) = nodes().any { matches(it, label) && it.isSelected }

        fun await(description: String, predicate: () -> Boolean) {
            val deadline = SystemClock.uptimeMillis() + 15_000
            while (SystemClock.uptimeMillis() < deadline) {
                if (predicate()) {
                    instrumentation.waitForIdleSync()
                    return
                }
                SystemClock.sleep(100)
            }
            error("Timed out waiting for $description; visible: ${nodes().take(40).map { it.text ?: it.contentDescription }.toList()}")
        }

        fun click(label: String, longPress: Boolean = false) {
            var forward = true
            await("click $label") {
                val found = nodes().filter { matches(it, label) }.any { node ->
                    var current: AccessibilityNodeInfo? = node
                    while (current != null) {
                        if (longPress && current.isLongClickable && current.performAction(AccessibilityNodeInfo.ACTION_LONG_CLICK)) return@any true
                        if (!longPress && current.isClickable && current.performAction(AccessibilityNodeInfo.ACTION_CLICK)) return@any true
                        current = current.parent
                    }
                    false
                }
                if (found) return@await true
                val scroll = nodes().firstOrNull {
                    it.isScrollable && it.className?.toString() == "android.widget.ScrollView"
                }
                if (scroll?.performAction(if (forward) AccessibilityNodeInfo.ACTION_SCROLL_FORWARD
                        else AccessibilityNodeInfo.ACTION_SCROLL_BACKWARD) != true) forward = !forward
                false
            }
        }

        fun edit(value: String) = await("edit accent") {
            nodes().firstOrNull { it.isEditable }?.performAction(
                AccessibilityNodeInfo.ACTION_SET_TEXT,
                Bundle().apply { putCharSequence(AccessibilityNodeInfo.ACTION_ARGUMENT_SET_TEXT_CHARSEQUENCE, value) }
            ) == true
        }
    }
}
