package com.ratskey.v2.diagnostics

import android.app.Activity
import android.app.AlertDialog
import android.content.Intent
import android.os.Bundle
import android.text.InputFilter
import android.text.InputType
import android.view.inputmethod.EditorInfo
import android.widget.EditText
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import android.widget.Toast
import com.ratskey.v2.BuildConfig
import com.ratskey.v2.R
import com.ratskey.v2.ui.settings.designsystem.SettingsChrome

/** No background collection starts until the tester explicitly opts in here. */
internal class DiagnosticsActivity : Activity() {
    private lateinit var status: TextView
    private lateinit var sampleStatus: TextView
    private var pendingMode = DiagnosticGeometryMode.PLATFORM_DEFAULT

    override fun onCreate(savedInstanceState: Bundle?) {
        SettingsChrome.applyActivityTheme(this)
        super.onCreate(savedInstanceState)
        if (!BuildConfig.PRIVATE_DIAGNOSTICS) { finish(); return }
        SettingsChrome.applySystemBars(this)
        val chrome = SettingsChrome(this)
        val root = chrome.column().apply {
            setPadding(chrome.dp(16), chrome.dp(16), chrome.dp(16), chrome.dp(16))
            setBackgroundColor(chrome.tokens.background)
        }
        root.addView(chrome.heading(getString(R.string.diag_title), 23f))
        root.addView(chrome.text(getString(R.string.diag_description), 14f, muted = true))
        status = chrome.heading("")
        root.addView(status)
        val card = chrome.card(root)
        val modeButton = chrome.button(getString(R.string.diag_geometry_mode, modeLabel(pendingMode))) {}
        modeButton.setOnClickListener {
            val modes = DiagnosticGeometryMode.entries
            AlertDialog.Builder(this).setTitle(R.string.diag_geometry_title)
                .setSingleChoiceItems(modes.map(::modeLabel).toTypedArray(), pendingMode.ordinal) { dialog, which ->
                    pendingMode = modes[which]
                    modeButton.text = getString(R.string.diag_geometry_mode, modeLabel(pendingMode))
                    dialog.dismiss()
                }
                .setNegativeButton(R.string.action_cancel, null)
                .show().also(chrome::styleDialog)
        }
        chrome.addRow(card, modeButton)
        root.addView(chrome.text(getString(R.string.diag_geometry_note), 13f, muted = true))
        chrome.addRow(card, chrome.button(getString(R.string.diag_start)) {
            Diagnostics.start(this, pendingMode)
            refresh()
        })
        chrome.addRow(card, chrome.button(getString(R.string.diag_stop)) {
            Diagnostics.stop()
            refresh()
        })
        chrome.addRow(card, chrome.button(getString(R.string.diag_export)) {
            if (!Diagnostics.hasSummary(this)) {
                Toast.makeText(this, R.string.diag_empty, Toast.LENGTH_SHORT).show()
            } else {
                Diagnostics.stop()
                refresh()
                @Suppress("DEPRECATION")
                startActivityForResult(Intent(Intent.ACTION_CREATE_DOCUMENT)
                    .addCategory(Intent.CATEGORY_OPENABLE)
                    .setType("application/zip")
                    .putExtra(Intent.EXTRA_TITLE, "RatsKey-Diagnostics-${BuildConfig.VERSION_NAME}.zip"), EXPORT)
            }
        })
        chrome.addRow(card, chrome.toggle(getString(R.string.diag_show_grid), Diagnostics.showGrid(this)) {
            Diagnostics.setShowGrid(this, it)
        })
        root.addView(chrome.text(getString(R.string.diag_grid_note), 13f, muted = true))
        addManualSampleForm(chrome, root)
        root.addView(chrome.button(getString(R.string.action_back)) { finish() },
            LinearLayout.LayoutParams(-1, -2))
        setContentView(ScrollView(this).apply { addView(root) })
        refresh()
    }

    private fun addManualSampleForm(chrome: SettingsChrome, root: LinearLayout) {
        val card = chrome.card(root, getString(R.string.diag_sample_title))
        card.addView(chrome.text(getString(R.string.diag_sample_note), 13f, muted = true))
        sampleStatus = chrome.text("", 13f, muted = true)
        card.addView(sampleStatus)

        fun field(hintRes: Int, limit: Int, multiline: Boolean): EditText = EditText(this).apply {
            hint = getString(hintRes)
            setTextColor(chrome.tokens.primaryText)
            setHintTextColor(chrome.tokens.mutedText)
            textSize = 15f
            inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_FLAG_NO_SUGGESTIONS or
                (if (multiline) InputType.TYPE_TEXT_FLAG_MULTI_LINE else 0)
            // This form is an explicit report, not a normal-editor typing test. Keep its
            // contents out of the keyboard's learning/history and automatic state restore.
            imeOptions = EditorInfo.IME_FLAG_NO_PERSONALIZED_LEARNING
            filters = arrayOf(InputFilter.LengthFilter(limit))
            setSaveEnabled(false)
            minLines = if (multiline) 2 else 1
            maxLines = if (multiline) 5 else 1
        }
        val label = field(R.string.diag_sample_label, ManualTestSamples.MAX_LABEL, false)
        val expected = field(R.string.diag_sample_expected, ManualTestSamples.MAX_TEXT, true)
        val observed = field(R.string.diag_sample_observed, ManualTestSamples.MAX_TEXT, true)
        for (view in listOf(label, expected, observed)) card.addView(view, LinearLayout.LayoutParams(-1, -2))
        chrome.addRow(card, chrome.button(getString(R.string.diag_sample_save)) {
            if (!Diagnostics.hasSummary(this)) {
                Toast.makeText(this, R.string.diag_empty, Toast.LENGTH_SHORT).show()
            } else if (Diagnostics.saveManualSample(this, label.text.toString(), expected.text.toString(), observed.text.toString())) {
                label.setText(""); expected.setText(""); observed.setText("")
                refresh()
                Toast.makeText(this, R.string.diag_sample_saved, Toast.LENGTH_SHORT).show()
            } else {
                Toast.makeText(this, R.string.diag_sample_invalid, Toast.LENGTH_LONG).show()
            }
        })
        chrome.addRow(card, chrome.button(getString(R.string.diag_sample_clear)) {
            AlertDialog.Builder(this).setMessage(R.string.diag_sample_clear_confirm)
                .setPositiveButton(android.R.string.ok) { _, _ -> Diagnostics.clearManualSamples(this); refresh() }
                .setNegativeButton(R.string.action_cancel, null).show().also(chrome::styleDialog)
        })
    }

    override fun onResume() {
        super.onResume()
        if (::status.isInitialized) refresh()
    }

    private fun modeLabel(mode: DiagnosticGeometryMode): String = getString(when (mode) {
        DiagnosticGeometryMode.PLATFORM_DEFAULT -> R.string.diag_mode_default
        DiagnosticGeometryMode.RELATIVE_ONLY -> R.string.diag_mode_relative
        DiagnosticGeometryMode.MONITOR_ONLY -> R.string.diag_mode_monitor
        DiagnosticGeometryMode.FULL_SPATIAL -> R.string.diag_mode_full
    })

    private fun refresh() {
        status.setText(if (Diagnostics.active) R.string.diag_active
            else if (Diagnostics.hasSummary(this)) R.string.diag_stopped else R.string.diag_idle)
        if (::sampleStatus.isInitialized) sampleStatus.text = getString(R.string.diag_sample_count,
            Diagnostics.manualSampleCount(this), ManualTestSamples.MAX_SAMPLES)
    }

    @Deprecated("Activity result used for Android document picker")
    override fun onActivityResult(requestCode: Int, resultCode: Int, data: Intent?) {
        super.onActivityResult(requestCode, resultCode, data)
        if (requestCode != EXPORT || resultCode != RESULT_OK) return
        val uri = data?.data ?: return
        val files = Diagnostics.snapshot(this)
        if (files.isEmpty()) return
        val app = applicationContext
        Thread {
            val success = runCatching {
                requireNotNull(app.contentResolver.openOutputStream(uri, "w")).use {
                    Diagnostics.writeZip(it, files)
                }
            }.isSuccess
            runOnUiThread {
                Toast.makeText(app, if (success) R.string.diag_exported else R.string.diag_export_failed,
                    Toast.LENGTH_LONG).show()
            }
        }.start()
    }

    companion object { private const val EXPORT = 601 }
}
