package com.ratskey.v2.diagnostics

import android.app.Activity
import android.app.AlertDialog
import android.content.Intent
import android.os.Bundle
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
        root.addView(chrome.button(getString(R.string.action_back)) { finish() },
            LinearLayout.LayoutParams(-1, -2))
        setContentView(ScrollView(this).apply { addView(root) })
        refresh()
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
