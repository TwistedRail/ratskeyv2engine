package com.ratskey.v2.test

import android.app.Instrumentation
import android.content.Intent
import android.os.SystemClock
import android.view.View
import android.view.ViewGroup
import android.widget.CheckBox
import android.widget.TextView
import com.ratskey.v2.R
import com.ratskey.v2.ui.settings.profile.ProfileTransferActivity

/** Native navigation/control audit; no real profile is written or imported. */
internal object ProfileTransferAudit {
    fun run(instrumentation: Instrumentation): String {
        val context = instrumentation.targetContext
        val activity = instrumentation.startActivitySync(Intent(context, ProfileTransferActivity::class.java)
            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
        fun nodes(view: View): Sequence<View> = sequence {
            yield(view)
            if (view is ViewGroup) for (i in 0 until view.childCount) yieldAll(nodes(view.getChildAt(i)))
        }
        fun lookup(res: Int): TextView? = nodes(activity.window.decorView).filterIsInstance<TextView>()
            .firstOrNull { it.text.toString() == context.getString(res) }
        try {
            val deadline = SystemClock.uptimeMillis() + 15_000
            var ready = false
            while (!ready && SystemClock.uptimeMillis() < deadline) {
                instrumentation.runOnMainSync {
                    ready = lookup(R.string.profile_select_all)?.isEnabled == true
                }
                if (!ready) SystemClock.sleep(50)
            }
            check(ready) { "Profile controls did not load" }
            instrumentation.runOnMainSync {
                val export = lookup(R.string.profile_export_selected) ?: error("Missing export action")
                check(!export.isEnabled) { "Profile export must require explicit selection" }
                val sectionIds = listOf(R.string.profile_section_emotes, R.string.profile_section_dictionary,
                    R.string.profile_section_rankings, R.string.profile_section_settings)
                sectionIds.forEach { id ->
                    check(lookup(id) is CheckBox && !(lookup(id) as CheckBox).isChecked)
                }
                check(lookup(R.string.profile_import_file)?.isEnabled == true)
                check(lookup(R.string.profile_select_all)?.performClick() == true)
                check(lookup(R.string.profile_export_selected)?.isEnabled == true)
                sectionIds.forEach { id -> check((lookup(id) as CheckBox).isChecked) }
                check(lookup(R.string.profile_clear_selection)?.performClick() == true)
                check(lookup(R.string.profile_export_selected)?.isEnabled == false)
            }
            return "PASS profile transfer UI: explicit selection, all/clear, selectable sections and local document import entry"
        } finally {
            instrumentation.runOnMainSync { activity.finish() }
        }
    }
}
