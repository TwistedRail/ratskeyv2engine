package com.ratskey.v2.test

import android.content.Context

/** Reject an explicit diagnostic-only test request in an ordinary APK. */
internal object DiagnosticsAudit {
    @Suppress("UNUSED_PARAMETER")
    fun run(context: Context): String = error("Diagnostic audit requires -PandroidTestBuildType=diagnostic")
}
