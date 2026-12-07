package com.ratskey.v2.test

import android.accessibilityservice.AccessibilityServiceInfo
import android.app.Activity
import android.app.Instrumentation
import android.content.Intent
import android.graphics.Rect
import android.os.Bundle
import android.os.SystemClock
import android.view.InputDevice
import android.view.MotionEvent
import android.view.accessibility.AccessibilityNodeInfo
import android.view.inputmethod.InputMethodManager
import android.widget.EditText
import com.ratskey.engine.RankedLexicon
import com.ratskey.engine.TraceBuilder
import com.ratskey.engine.WordRecognitionEngine
import com.ratskey.v2.layout.LayoutRepository
import com.ratskey.v2.ui.SetupActivity
import com.ratskey.v2.ui.settings.SettingsCategoryActivity
import com.ratskey.v2.ui.FieldConfigurationActivity

/** Native instrumentation smoke test, requiring a dedicated emulator with this IME selected. */
class SwipeInstrumentation : Instrumentation() {
    private val report = StringBuilder()
    private var languageAuditOnly = false
    private var languageLiveOnly = false
    private var toolbarAuditOnly = false
    private var fieldAuditOnly = false
    private var formattingAuditOnly = false
    private var pickerAuditOnly = false
    private var motionReplayOnly = false
    private var coreAuditOnly = false
    private var polishAuditOnly = false
    private var personalizationAuditOnly = false
    private var personalizationCompactOnly = false
    private var adaptiveRankingAuditOnly = false
    private var dictionarySaveAuditOnly = false
    private var rawEditorAuditOnly = false
    private var nativeImeAuditOnly = false
    private var symbolHistoryAuditOnly = false
    private var dashboardAuditOnly = false
    private var galleryAuditOnly = false
    private var settingsAppearanceAuditOnly = false
    private var trackpadAuditOnly = false
    private var diagnosticAuditOnly = false
    private var phase1TypingAuditOnly = false
    private var phase1ResourceSoakOnly = false
    private var profileTransferAuditOnly = false

    override fun onCreate(arguments: Bundle?) {
        super.onCreate(arguments)
        languageAuditOnly = arguments?.getString("languageAuditOnly") == "true"
        languageLiveOnly = arguments?.getString("languageLiveOnly") == "true"
        toolbarAuditOnly = arguments?.getString("toolbarAuditOnly") == "true"
        fieldAuditOnly = arguments?.getString("fieldAuditOnly") == "true"
        pickerAuditOnly = arguments?.getString("pickerAuditOnly") == "true"
        motionReplayOnly = arguments?.getString("motionReplayOnly") == "true"
        coreAuditOnly = arguments?.getString("coreAuditOnly") == "true"
        polishAuditOnly = arguments?.getString("polishAuditOnly") == "true"
        formattingAuditOnly = arguments?.getString("formattingAuditOnly") == "true"
        personalizationAuditOnly = arguments?.getString("personalizationAuditOnly") == "true"
        personalizationCompactOnly = arguments?.getString("personalizationCompactOnly") == "true"
        adaptiveRankingAuditOnly = arguments?.getString("adaptiveRankingAuditOnly") == "true"
        dictionarySaveAuditOnly = arguments?.getString("dictionarySaveAuditOnly") == "true"
        rawEditorAuditOnly = arguments?.getString("rawEditorAuditOnly") == "true"
        nativeImeAuditOnly = arguments?.getString("nativeImeAuditOnly") == "true"
        symbolHistoryAuditOnly = arguments?.getString("symbolHistoryAuditOnly") == "true"
        dashboardAuditOnly = arguments?.getString("dashboardAuditOnly") == "true"
        galleryAuditOnly = arguments?.getString("galleryAuditOnly") == "true"
        settingsAppearanceAuditOnly = arguments?.getString("settingsAppearanceAuditOnly") == "true"
        trackpadAuditOnly = arguments?.getString("trackpadAuditOnly") == "true"
        diagnosticAuditOnly = arguments?.getString("diagnosticAuditOnly") == "true"
        phase1TypingAuditOnly = arguments?.getString("phase1TypingAuditOnly") == "true"
        phase1ResourceSoakOnly = arguments?.getString("phase1ResourceSoakOnly") == "true"
        profileTransferAuditOnly = arguments?.getString("profileTransferAuditOnly") == "true"
        start()
    }

    private fun runAdaptiveRankingAudit() {
        runOnMainSync { report.appendLine(AdaptiveRankingAudit.run(targetContext)) }
        report.appendLine("PASS adaptive swipe ranking, verified acceptance, explicit correction, cancellation, disabled/private editors and editor restart isolation")
        report.appendLine("PASS previous swipe recall, atomic correction, stale/failed selection, adaptive disable/reset and private editor isolation")
    }

    private fun runDictionarySaveAudit() {
        DictionarySaveAudit.run(this)
        report.appendLine("PASS exact dictionary membership, live plus, stale token, literal restoration, Unicode, persistence, privacy and retry")
    }

    override fun onStart() {
        try {
            if (profileTransferAuditOnly) {
                report.appendLine(ProfileCollectionsAudit.run(targetContext))
                report.appendLine(ProfileTransferAudit.run(this))
                finish(Activity.RESULT_OK, Bundle().apply { putString("stream", "\n$report") })
                return
            }
            if (diagnosticAuditOnly) {
                runOnMainSync { report.appendLine(DiagnosticsAudit.run(targetContext)) }
                finish(Activity.RESULT_OK, Bundle().apply { putString("stream", "\n$report") })
                return
            }
            if (phase1TypingAuditOnly || phase1ResourceSoakOnly) {
                runOnMainSync { report.appendLine(Phase1TypingAudit.run(targetContext, resourceSoak = phase1ResourceSoakOnly)) }
                finish(Activity.RESULT_OK, Bundle().apply { putString("stream", "\n$report") })
                return
            }
            if (trackpadAuditOnly) {
                runOnMainSync { report.appendLine(TrackpadSelectionAudit.run(targetContext)) }
                finish(Activity.RESULT_OK, Bundle().apply { putString("stream", "\n$report") })
                return
            }
            if (settingsAppearanceAuditOnly) {
                SettingsAppearanceAudit.run(this, report)
                finish(Activity.RESULT_OK, Bundle().apply { putString("stream", "\n$report") })
                return
            }
            if (galleryAuditOnly) {
                GalleryPreviewAudit.run(this, report)
                finish(Activity.RESULT_OK, Bundle().apply { putString("stream", "\n$report") })
                return
            }
            if (dashboardAuditOnly) {
                runDashboardAudit()
                finish(Activity.RESULT_OK, Bundle().apply { putString("stream", "\n$report") })
                return
            }
            if (symbolHistoryAuditOnly) {
                SymbolHistoryAudit.run(this)
                report.appendLine("PASS live symbol history permission across picker privacy changes")
                finish(Activity.RESULT_OK, Bundle().apply { putString("stream", "\n$report") })
                return
            }
            if (nativeImeAuditOnly) {
                val info = uiAutomation.serviceInfo
                info.flags = info.flags or AccessibilityServiceInfo.FLAG_RETRIEVE_INTERACTIVE_WINDOWS
                uiAutomation.serviceInfo = info
                runNativeImeAudit()
                finish(Activity.RESULT_OK, Bundle().apply { putString("stream", "\n$report") })
                return
            }
            runOnMainSync { report.appendLine(TrackpadSelectionAudit.run(targetContext)) }
            runOnMainSync { RawEditorAudit.run(targetContext) }
            report.appendLine("PASS opt-in strict literal commits/control keys without composing, reads or duplicate fallback; detached sessions emit no input")
            runOnMainSync { TerminalCompatibilityAudit.run(targetContext) }
            report.appendLine("PASS default classless terminal swipe, alternatives, spacing and contextual Backspace; no learning; strict mode transitions")
            if (rawEditorAuditOnly) {
                finish(Activity.RESULT_OK, Bundle().apply { putString("stream", "\n$report") })
                return
            }
            if (dictionarySaveAuditOnly) {
                runDictionarySaveAudit()
                finish(Activity.RESULT_OK, Bundle().apply { putString("stream", "\n$report") })
                return
            }
            if (adaptiveRankingAuditOnly) {
                runAdaptiveRankingAudit()
                finish(Activity.RESULT_OK, Bundle().apply { putString("stream", "\n$report") })
                return
            }
            if (personalizationCompactOnly) {
                val info = uiAutomation.serviceInfo
                info.flags = info.flags or AccessibilityServiceInfo.FLAG_RETRIEVE_INTERACTIVE_WINDOWS
                uiAutomation.serviceInfo = info
                PersonalizationEditorAudit.runCompact(this, report)
                finish(Activity.RESULT_OK, Bundle().apply { putString("stream", "\n$report") })
                return
            }
            MotionReplayAudit.run(this, report)
            MotionReplayAudit.runTrailStyles(this, report)
            if (motionReplayOnly) {
                finish(Activity.RESULT_OK, Bundle().apply { putString("stream", "\n$report") })
                return
            }
            runOnMainSync { SearchQueryAudit.run(targetContext) }
            report.appendLine("PASS isolated search InputConnection composition, selection, deletion and closure")
            runAdaptiveRankingAudit()
            runOnMainSync { report.appendLine(Phase1TypingAudit.run(targetContext)) }
            runDictionarySaveAudit()
            SymbolHistoryAudit.run(this)
            report.appendLine("PASS live symbol history permission across picker privacy changes")
            runOnMainSync { AppearanceProfileAudit.run(targetContext) }
            report.appendLine("PASS personalized appearance JSON, legacy and malformed fallback, profile persistence and global preferences")
            runOnMainSync { FontLibraryAudit.run(targetContext) }
            report.appendLine("PASS ${com.ratskey.v2.data.FontCatalog.entries.size} licensed offline font families, fallback and unchanged recognition geometry")
            runOnMainSync { TrailEffectAudit.run() }
            report.appendLine("PASS all decorative trail styles and pixel-exact Classic rendering")
            if (!languageAuditOnly && !coreAuditOnly && !polishAuditOnly && !languageLiveOnly && !toolbarAuditOnly && !fieldAuditOnly && !pickerAuditOnly && !formattingAuditOnly) {
                runOnMainSync { report.appendLine(TrailEffectAudit.profile()) }
            }
            runOnMainSync { AppearanceVisualAudit.run(targetContext) }
            report.appendLine("PASS per-profile key paint and density controls preserve recognition geometry")
            if (!coreAuditOnly && !polishAuditOnly) LanguageAudit.run(targetContext, report)
            runLayoutPreferenceAudit()
            if (languageAuditOnly) {
                finish(Activity.RESULT_OK, Bundle().apply { putString("stream", "\n$report") })
                return
            }
            val automation = uiAutomation
            val info = automation.serviceInfo
            info.flags = info.flags or AccessibilityServiceInfo.FLAG_RETRIEVE_INTERACTIVE_WINDOWS
            automation.serviceInfo = info
            targetContext
                .getSharedPreferences("keyboard_preferences", 0)
                .edit()
                .putString("language", "en")
                .putString("layout_en", "default")
                .putBoolean("auto_cap", false)
                // Legacy recognition assertions compare exact raw engine ordering.
                .putBoolean(com.ratskey.v2.ime.TypingPreferences.ADAPTIVE_RANKING_KEY, false)
                .putBoolean("key_sound", false)
                .putBoolean("key_vibration", false)
                .commit()
            if (languageLiveOnly || toolbarAuditOnly || fieldAuditOnly || pickerAuditOnly || formattingAuditOnly || coreAuditOnly || polishAuditOnly) {
                val activity =
                    startActivitySync(
                        Intent(targetContext, SetupActivity::class.java)
                            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                    )
                        as SetupActivity
                val normal = activity.findViewById<EditText>(android.R.id.input)
                focus(activity, normal)
                if (coreAuditOnly) {
                    runCoreSearchAudit(activity, normal)
                } else if (polishAuditOnly) {
                    runPolishAudit(activity, normal)
                } else if (formattingAuditOnly) {
                    runFormattingAudit(activity, normal)
                } else if (pickerAuditOnly) {
                    runPickerAudit(normal)
                } else if (fieldAuditOnly) {
                    runFieldAudit(activity, normal)
                } else if (toolbarAuditOnly) {
                    runKeyLabelAudit()
                    runToolbarAudit(normal)
                    runTypographyAudit(activity)
                } else runLiveLanguageAudit(normal)
                runOnMainSync { activity.finish() }
                finish(Activity.RESULT_OK, Bundle().apply { putString("stream", "\n$report") })
                return
            }
            GalleryPreviewAudit.run(this, report)
            PersonalizationEditorAudit.run(this, report)
            if (personalizationAuditOnly) {
                finish(Activity.RESULT_OK, Bundle().apply { putString("stream", "\n$report") })
                return
            }
            val themeStore = com.ratskey.v2.data.ThemeStore(targetContext)
            val activeTheme = themeStore.active()
            val testName = "Emulator profile " + SystemClock.uptimeMillis()
            val renamed = "$testName renamed"
            try {
                themeStore.duplicate(activeTheme, testName)
                val original = themeStore.original(testName) ?: error("Missing original palette")
                val edit =
                    themeStore
                        .active()
                        .copy(
                            deckFill =
                                com.ratskey.v2.data.ThemeFill(
                                    com.ratskey.v2.data.FillMode.RADIAL,
                                    colors = listOf(0xff112233.toInt(), 0x66123456),
                                    positions = listOf(0, 100),
                                ),
                            keyFill =
                                com.ratskey.v2.data
                                    .ThemeFill(com.ratskey.v2.data.FillMode.LINEAR, true, 35)
                                    .addStop(),
                            pressed = 0xff0088aa.toInt(),
                        )
                themeStore.save(edit)
                check(com.ratskey.v2.data.ThemeStore(targetContext).active() == edit)
                check(themeStore.original(testName) == original)
                themeStore.rename(testName, renamed)
                check(themeStore.active() == edit.copy(name = renamed))
                val manager =
                    startActivitySync(
                        Intent(targetContext, com.ratskey.v2.ui.ThemeManagerActivity::class.java)
                            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                    )
                fun allNodes(root: AccessibilityNodeInfo): Sequence<AccessibilityNodeInfo> =
                    sequence {
                        yield(root)
                        for (i in 0 until root.childCount) root.getChild(i)?.let {
                            yieldAll(allNodes(it))
                        }
                    }
                fun nodes() =
                    uiAutomation.windows
                        .asSequence()
                        .mapNotNull { it.root }
                        .flatMap { allNodes(it) }
                fun clickLabel(label: String, prefix: Boolean = false) {
                    await("theme editor $label") {
                        nodes()
                            .firstOrNull { node ->
                                node.isClickable &&
                                    listOfNotNull(
                                            node.text?.toString(),
                                            node.contentDescription?.toString(),
                                        )
                                        .any {
                                            if (prefix) it.startsWith(label, ignoreCase = true)
                                            else it.equals(label, ignoreCase = true)
                                        }
                            }
                            ?.performAction(AccessibilityNodeInfo.ACTION_CLICK) == true
                    }
                }
                clickLabel("$renamed, active profile")
                clickLabel("Edit")
                await("profile editor loaded") {
                    nodes().any { it.text?.toString()?.startsWith("Base color") == true }
                }
                SystemClock.sleep(450)
                screenshot("theme-editor")
                clickLabel("Keyboard background", true)
                await("role color sheet with accessible brightness and exact color controls") {
                    nodes().any { it.contentDescription?.toString() == "Brightness" } &&
                        nodes().any { it.className?.toString() == "android.widget.EditText" }
                }
                screenshot("theme-color-picker")
                await("exact hex input") {
                    nodes()
                        .firstOrNull { it.className?.toString() == "android.widget.EditText" }
                        ?.performAction(
                            AccessibilityNodeInfo.ACTION_SET_TEXT,
                            Bundle().apply {
                                putCharSequence(
                                    AccessibilityNodeInfo.ACTION_ARGUMENT_SET_TEXT_CHARSEQUENCE,
                                    "#123456",
                                )
                            },
                        ) == true
                }
                clickLabel("Apply")
                await("role sheet dismissed") {
                    nodes().none { it.contentDescription?.toString() == "Brightness" }
                }
                clickLabel("Apply")
                await("saved picker color") { themeStore.active().deck == 0xff123456.toInt() }
                runOnMainSync { manager.finish() }
                report.appendLine(
                    "PASS theme profile editor opens visual picker, applies hex color, saves and activates"
                )
                themeStore.select(activeTheme.name)
                themeStore.delete(renamed)
                check(themeStore.active() == activeTheme)
                report.appendLine(
                    "PASS custom theme duplicate, edit, gradient persistence, original reset baseline, rename, delete"
                )
            } finally {
                themeStore.delete(testName)
                themeStore.delete(renamed)
                themeStore.select(activeTheme.name)
            }
            val activity =
                startActivitySync(
                    Intent(targetContext, SetupActivity::class.java)
                        .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                )
                    as SetupActivity
            val settings = targetContext.getSharedPreferences("keyboard_preferences", 0)
            val feedbackPage = openSettingsPage(activity, SettingsCategoryActivity::class.java, "Sound & haptics")
            runOnMainSync {
                fun findSwitch(view: android.view.View, label: String): android.widget.Switch? {
                    if (view is android.widget.Switch && view.text.toString() == label) return view
                    if (view is android.view.ViewGroup)
                        for (i in 0 until view.childCount) {
                            findSwitch(view.getChildAt(i), label)?.let {
                                return it
                            }
                        }
                    return null
                }
                val sound =
                    findSwitch(feedbackPage.window.decorView, "Sound on keypress")
                        ?: error("Missing sound switch")
                val vibration =
                    findSwitch(feedbackPage.window.decorView, "Vibrate on keypress and gestures")
                        ?: error("Missing vibration switch")
                sound.isChecked = true
                check(
                    settings.getBoolean("key_sound", false) &&
                        !settings.getBoolean("key_vibration", false)
                )
                sound.isChecked = false
                vibration.isChecked = true
                check(
                    !settings.getBoolean("key_sound", false) &&
                        settings.getBoolean("key_vibration", false)
                )
                vibration.isChecked = false
            }
            runOnMainSync { feedbackPage.finish() }
            waitForIdleSync()
            report.appendLine("PASS dashboard opens dedicated feedback settings and preferences toggle independently")
            val normal = activity.findViewById<EditText>(android.R.id.input)
            val password = activity.findViewById<EditText>(android.R.id.edit)
            focus(activity, normal)
            runToolbarAudit(normal)
            runLiveLanguageAudit(normal)
            val keyboard = waitForKeyboard()
            report.appendLine("Keyboard bounds: $keyboard")
            // Dictionary snapshots load asynchronously on a cold process. Start recognition
            // checks after startup rather than measuring the emulator's disk/load latency.
            SystemClock.sleep(2500)
            screenshot("before")
            val layouts = LayoutRepository(targetContext)
            val lang = layouts.language("en")
            val rowHeight = keyboard.height() / 4
            val alpha = layouts.build(lang.alpha, keyboard.width(), rowHeight).geometry
            val display = layouts.build(lang.layout, keyboard.width(), rowHeight)
            fun point(c: Char): Pair<Float, Float> {
                val k = display.keys.first { it.spec.code == c.code }.geometry
                return (keyboard.left + k.x + k.width / 2f) to (keyboard.top + k.y + k.height / 2f)
            }
            val c = point('c')
            val a = point('a')
            val t = point('t')
            // A tap must reach the editor while a second pointer is still down.
            val b = point('b')
            val overlapTime = SystemClock.uptimeMillis()
            inject(overlapTime, overlapTime, MotionEvent.ACTION_DOWN, listOf(0 to a))
            SystemClock.sleep(20)
            inject(
                overlapTime,
                overlapTime + 20,
                MotionEvent.ACTION_POINTER_DOWN or (1 shl MotionEvent.ACTION_POINTER_INDEX_SHIFT),
                listOf(0 to a, 1 to b),
            )
            SystemClock.sleep(20)
            val releaseAt = SystemClock.uptimeMillis()
            inject(overlapTime, releaseAt, MotionEvent.ACTION_POINTER_UP, listOf(0 to a, 1 to b))
            await("first tap while second pointer remains down") { text(normal) == "a" }
            report.appendLine("PASS immediate overlapping tap before final pointer release")
            inject(overlapTime, SystemClock.uptimeMillis(), MotionEvent.ACTION_UP, listOf(1 to b))
            await("second overlapping tap") { text(normal) == "ab" }
            report.appendLine("PASS overlapping taps are not duplicated")
            runOnMainSync { normal.setText("") }
            SystemClock.sleep(200)
            val time = SystemClock.uptimeMillis()
            // Two independent fingers overlap while the first traverses C to T.
            inject(time, time, MotionEvent.ACTION_DOWN, listOf(0 to c))
            SystemClock.sleep(35)
            inject(
                time,
                time + 35,
                MotionEvent.ACTION_POINTER_DOWN or (1 shl MotionEvent.ACTION_POINTER_INDEX_SHIFT),
                listOf(0 to c, 1 to a),
            )
            val middle = midpoint(c, t)
            SystemClock.sleep(20)
            inject(time, time + 55, MotionEvent.ACTION_MOVE, listOf(0 to middle, 1 to a))
            SystemClock.sleep(25)
            inject(time, time + 80, MotionEvent.ACTION_MOVE, listOf(0 to t, 1 to a))
            SystemClock.sleep(25)
            inject(
                time,
                time + 105,
                MotionEvent.ACTION_POINTER_UP or (1 shl MotionEvent.ACTION_POINTER_INDEX_SHIFT),
                listOf(0 to t, 1 to a),
            )
            SystemClock.sleep(25)
            inject(time, time + 130, MotionEvent.ACTION_UP, listOf(0 to t))
            val trace0 =
                TraceBuilder(0, time, alpha)
                    .apply {
                        acquire(c.first - keyboard.left, c.second - keyboard.top, time)
                        acquire(
                            middle.first - keyboard.left,
                            middle.second - keyboard.top,
                            time + 55,
                        )
                        acquire(t.first - keyboard.left, t.second - keyboard.top, time + 80)
                    }
                    .finish(time + 130)
            val trace1 =
                TraceBuilder(1, time + 35, alpha)
                    .apply { acquire(a.first - keyboard.left, a.second - keyboard.top, time + 35) }
                    .finish(time + 105)
            val engine =
                targetContext.assets.open("dictionaries/en_100k.dic").reader().use {
                    WordRecognitionEngine(RankedLexicon.read(it, lang.rules.mapping), lang.rules)
                }
            val ranked = engine.analyze(listOf(trace0, trace1)).candidates
            val expected =
                ranked.firstOrNull()?.word
                    ?: error("Reference gesture unexpectedly produced no candidates")
            try {
                await("two-finger input '$expected'") { text(normal) == expected }
            } catch (e: Throwable) {
                report.appendLine("Actual dummy input: '${text(normal)}'")
                screenshot("after")
                throw e
            }
            report.appendLine("PASS simultaneous two-pointer recognition: $expected")
            await("ranked display bar without idle tools") {
                findCandidate(expected) != null && findCandidate("☰") == null &&
                    findCandidate("Copy") == null
            }
            screenshot("candidate-strip")
            report.appendLine("PASS ranked candidate strip takes priority over idle toolbar")
            val alternative = ranked.firstOrNull { it.word != expected }?.word
            if (alternative != null) {
                await("visible alternative '$alternative'") {
                    val node = findCandidate(alternative) ?: return@await false
                    node.performAction(AccessibilityNodeInfo.ACTION_CLICK)
                }
                await("selected suggestion '$alternative'") { text(normal) == alternative }
                report.appendLine("PASS ranked candidate selection: $alternative")
            }
            val chosen = alternative ?: expected
            tap(a.first, a.second)
            await("automatic spacing after a gesture word") { text(normal) == "$chosen a" }
            report.appendLine("PASS gesture word spacing")
            if (alternative != null && chosen.length > 1) {
                runOnMainSync { normal.setSelection(1) }
                await("return to committed swipe restores alternatives") { findCandidate(expected) != null }
                await("recalled word replacement") {
                    findCandidate(expected)?.performAction(AccessibilityNodeInfo.ACTION_CLICK) == true
                }
                await("recalled word replacement preserves next word") { text(normal) == "$expected a" }
                report.appendLine("PASS previous swipe alternatives restored in live editor and replace only the recalled word")
            }
            focus(activity, password)
            val passwordKeyboard = waitForKeyboard()
            val pwLayout =
                layouts.build(lang.layout, passwordKeyboard.width(), passwordKeyboard.height() / 4)
            fun passwordTap(code: Int) {
                val k = pwLayout.keys.first { it.spec.code == code }.geometry
                tap(
                    passwordKeyboard.left + k.x + k.width / 2f,
                    passwordKeyboard.top + k.y + k.height / 2f,
                )
            }
            passwordTap('a'.code)
            passwordTap(32)
            passwordTap(32)
            passwordTap('b'.code)
            await("literal dummy password") { text(password) == "a  b" }
            report.appendLine("PASS password retains both spaces and literal characters")
            val pwDelete = pwLayout.keys.first { it.spec.code == -5 }.geometry
            val pwFrom =
                (passwordKeyboard.left + pwDelete.x + pwDelete.width / 2f) to
                    (passwordKeyboard.top + pwDelete.y + pwDelete.height / 2f)
            val pwTo = (pwFrom.first - pwDelete.width * .65f) to pwFrom.second
            val pwDown = SystemClock.uptimeMillis()
            inject(pwDown, pwDown, MotionEvent.ACTION_DOWN, listOf(0 to pwFrom))
            SystemClock.sleep(25)
            inject(pwDown, SystemClock.uptimeMillis(), MotionEvent.ACTION_MOVE, listOf(0 to pwTo))
            SystemClock.sleep(25)
            inject(pwDown, SystemClock.uptimeMillis(), MotionEvent.ACTION_UP, listOf(0 to pwTo))
            await("password Backspace remains literal") { text(password) == "a  " }
            report.appendLine("PASS password disables word-delete gesture")

            focus(activity, normal)
            waitForKeyboard()
            runOnMainSync { normal.setText("") }
            val fresh = waitForKeyboard()
            val freshLayout = layouts.build(lang.layout, fresh.width(), fresh.height() / 4)
            fun normalTap(code: Int) {
                val k = freshLayout.keys.first { it.spec.code == code }.geometry
                tap(fresh.left + k.x + k.width / 2f, fresh.top + k.y + k.height / 2f)
            }
            normalTap('h'.code)
            normalTap('i'.code)
            normalTap(32)
            await("normal text after password") {
                text(normal).endsWith(" ") && text(normal).isNotBlank()
            }
            report.appendLine("PASS normal typing resumes after password")
            runOnMainSync { normal.setText("") }
            SystemClock.sleep(200)
            val freshAlpha = layouts.build(lang.alpha, fresh.width(), fresh.height() / 4).geometry
            val correctionTraces =
                "teh"
                    .mapIndexed { index, char ->
                        val key = freshLayout.keys.first { it.spec.code == char.code }.geometry
                        val start = 100L + 100 * index
                        TraceBuilder(index, start, freshAlpha)
                            .apply {
                                acquire(key.x + key.width / 2f, key.y + key.height / 2f, start)
                            }
                            .finish(start + 25)
                    }
            val corrections = engine.correct(correctionTraces, freshAlpha, "teh").candidates
            val corrected = corrections.firstOrNull()?.word ?: "teh"
            "teh ".forEach { normalTap(it.code) }
            await("typed correction '$corrected'") { text(normal) == "$corrected " }
            report.appendLine("PASS typed-word correction: $corrected")
            val correctionAlternative = corrections.firstOrNull { it.word != corrected }?.word
            if (correctionAlternative != null) {
                await("alternate typed correction") {
                    findCandidate(correctionAlternative)
                        ?.performAction(AccessibilityNodeInfo.ACTION_CLICK) == true
                }
                await("chosen typed correction") { text(normal) == "$correctionAlternative " }
                report.appendLine("PASS alternate typed-word candidate: $correctionAlternative")
            }
            // Live touch path: capture automatic versus user Shift in the actual keyboard view.
            val previousCap = settings.getBoolean("auto_cap", false)
            val previousCorrect = settings.getBoolean("auto_correct", true)
            try {
                settings.edit().putBoolean("auto_cap", true).putBoolean("auto_correct", false).commit()
                focus(activity, password)
                runOnMainSync { normal.setText("") }
                focus(activity, normal)
                waitForKeyboard()
                "hello ".forEach { normalTap(it.code) }
                await("automatic capitalization before Backspace") { text(normal) == "Hello " }
                normalTap(-5)
                await("undo automatic capitalization") { text(normal) == "hello" && findCandidate("Hello") != null }
                await("redo automatic capitalization") {
                    findCandidate("Hello")?.performAction(AccessibilityNodeInfo.ACTION_CLICK) == true
                }
                await("undo the undo") { text(normal) == "Hello" }
                report.appendLine("PASS live automatic capitalization undo and candidate redo")
            } finally {
                settings.edit().putBoolean("auto_cap", previousCap).putBoolean("auto_correct", previousCorrect).commit()
                focus(activity, password)
                focus(activity, normal)
                waitForKeyboard()
            }
            runOnMainSync { normal.setText("") }
            SystemClock.sleep(200)
            val novel = "raccoonifyqx"
            novel.forEach { normalTap(it.code) }
            await("unknown word visible plus action before delimiter") {
                text(normal) == novel && findCandidate("+ $novel") != null
            }
            screenshot("dictionary-plus")
            report.appendLine("PASS unknown word has a visible plus action in the live candidate strip")
            runOnMainSync { normal.setText("") }
            SystemClock.sleep(200)
            val both = waitForKeyboard()
            val bothLayout = layouts.build(lang.layout, both.width(), both.height() / 4)
            val bothAlpha = layouts.build(lang.alpha, both.width(), both.height() / 4).geometry
            fun pair(c: Char): Pair<Float, Float> {
                val key = bothLayout.keys.first { it.spec.code == c.code }.geometry
                return (both.left + key.x + key.width / 2f) to (both.top + key.y + key.height / 2f)
            }
            fun rank(a: Char, b: Char, c: Char, d: Char, time: Long): String? {
                fun trace(
                    tag: Int,
                    start: Long,
                    end: Long,
                    first: Char,
                    last: Char,
                ): com.ratskey.engine.GestureTrace {
                    val p = pair(first)
                    val q = pair(last)
                    return TraceBuilder(tag, start, bothAlpha)
                        .apply {
                            acquire(p.first - both.left, p.second - both.top, start)
                            val middle = midpoint(p, q)
                            acquire(middle.first - both.left, middle.second - both.top, time + 55)
                            acquire(q.first - both.left, q.second - both.top, time + 80)
                        }
                        .finish(end)
                }
                return engine
                    .analyze(
                        listOf(
                            trace(0, time, time + 130, a, b),
                            trace(1, time + 35, time + 105, c, d),
                        )
                    )
                    .candidates
                    .firstOrNull()
                    ?.word
            }
            val moving =
                listOf(
                        "th" to "er",
                        "wo" to "rd",
                        "he" to "lo",
                        "ca" to "rt",
                        "te" to "st",
                        "go" to "od",
                    )
                    .firstOrNull { (left, right) ->
                        rank(left[0], left[1], right[0], right[1], 100L) != null
                    } ?: error("No viable two-moving-finger fixture")
            val (left, right) = moving
            val time2 = SystemClock.uptimeMillis()
            val expected2 = rank(left[0], left[1], right[0], right[1], time2)!!
            inject(time2, time2, MotionEvent.ACTION_DOWN, listOf(0 to pair(left[0])))
            SystemClock.sleep(35)
            inject(
                time2,
                time2 + 35,
                MotionEvent.ACTION_POINTER_DOWN or (1 shl MotionEvent.ACTION_POINTER_INDEX_SHIFT),
                listOf(0 to pair(left[0]), 1 to pair(right[0])),
            )
            SystemClock.sleep(20)
            inject(
                time2,
                time2 + 55,
                MotionEvent.ACTION_MOVE,
                listOf(
                    0 to midpoint(pair(left[0]), pair(left[1])),
                    1 to midpoint(pair(right[0]), pair(right[1])),
                ),
            )
            SystemClock.sleep(25)
            inject(
                time2,
                time2 + 80,
                MotionEvent.ACTION_MOVE,
                listOf(0 to pair(left[1]), 1 to pair(right[1])),
            )
            SystemClock.sleep(25)
            inject(
                time2,
                time2 + 105,
                MotionEvent.ACTION_POINTER_UP or (1 shl MotionEvent.ACTION_POINTER_INDEX_SHIFT),
                listOf(0 to pair(left[1]), 1 to pair(right[1])),
            )
            SystemClock.sleep(25)
            inject(time2, time2 + 130, MotionEvent.ACTION_UP, listOf(0 to pair(left[1])))
            try {
                await("two moving fingers '$expected2'") { text(normal) == expected2 }
            } catch (error: Throwable) {
                report.appendLine("Actual two-moving input: '${text(normal)}'")
                throw error
            }
            report.appendLine(
                "PASS two simultaneously moving fingers: $expected2 (paths $left + $right)"
            )
            waitForIdleSync()
            SystemClock.sleep(600)
            screenshot("success")
            runOnMainSync { normal.setText("") }
            SystemClock.sleep(250)
            fun performSwipe(letters: String): com.ratskey.engine.GestureTrace {
                val path =
                    letters.map(::pair).zipWithNext().flatMap { (p, q) ->
                        listOf(p, midpoint(p, q))
                    } + listOf(pair(letters.last()))
                val start = SystemClock.uptimeMillis()
                val swipe = TraceBuilder(101, start, bothAlpha)
                path.forEachIndexed { index, p ->
                    val time = start + index * 25L
                    swipe.acquire(p.first - both.left, p.second - both.top, time)
                    inject(
                        start,
                        time,
                        if (index == 0) MotionEvent.ACTION_DOWN else MotionEvent.ACTION_MOVE,
                        listOf(0 to p),
                    )
                    SystemClock.sleep(25)
                }
                val end = start + path.size * 25L
                inject(start, end, MotionEvent.ACTION_UP, listOf(0 to path.last()))
                return swipe.finish(end)
            }
            // Automatic one-shot Shift should capitalize only the first letter of an actual swipe.
            val priorSwipeCap = settings.getBoolean("auto_cap", false)
            try {
                settings.edit().putBoolean("auto_cap", true).commit()
                focus(activity, password)
                runOnMainSync { normal.setText("") }
                focus(activity, normal)
                waitForKeyboard()
                val lowerWord = engine.analyze(listOf(performSwipe("cat"))).candidates.first().word
                val initialCapital = lowerWord.replaceFirstChar { it.uppercase(java.util.Locale.ROOT) }
                check(initialCapital != lowerWord.uppercase(java.util.Locale.ROOT))
                await("automatic swipe capitalization is initial-letter only") { text(normal) == initialCapital }
                report.appendLine("PASS live automatic swipe capitalization uses initial letter, not all caps")
            } finally {
                settings.edit().putBoolean("auto_cap", priorSwipeCap).commit()
                focus(activity, password)
                runOnMainSync { normal.setText("") }
                focus(activity, normal)
                waitForKeyboard()
            }
            // Real Android editor path: verify the user-facing suggestion strip after retapping
            // an earlier recognized word (not only the detached InputConnection fixture).
            val recallCap = settings.getBoolean("auto_cap", false)
            try {
                settings.edit().putBoolean("auto_cap", false).commit()
                focus(activity, password)
                runOnMainSync { normal.setText("") }
                focus(activity, normal)
                waitForKeyboard()
                val alternatives = engine.analyze(listOf(performSwipe("cat"))).candidates
                check(alternatives.size >= 2) { "Real swipe recall fixture has no alternatives" }
                val initial = alternatives.first().word
                val alternate = alternatives.first { it.word != initial }.word
                await("initial real swipe candidates") { text(normal) == initial && findCandidate(alternate) != null }
                normalTap(32)
                "tail".forEach { normalTap(it.code) }
                await("following text") { text(normal) == "$initial tail" }
                runOnMainSync { normal.setSelection(1) }
                await("real previously swiped word restores toolbar") { findCandidate(alternate) != null }
                await("choose recalled real alternative") { findCandidate(alternate)?.performAction(AccessibilityNodeInfo.ACTION_CLICK) == true }
                await("real recalled choice preserves surrounding text") { text(normal) == "$alternate tail" }
                report.appendLine("PASS live RK-021 previous word recall and isolated replacement")
            } finally {
                settings.edit().putBoolean("auto_cap", recallCap).commit()
                focus(activity, password)
                runOnMainSync { normal.setText("") }
                focus(activity, normal)
                waitForKeyboard()
            }
            // A tap and a later swipe must share the same unfinished word, even after restart.
            fun mixedSwipe(restart: Boolean): String {
                val down = SystemClock.uptimeMillis()
                inject(down, down, MotionEvent.ACTION_DOWN, listOf(0 to pair('d')))
                SystemClock.sleep(25)
                inject(down, down + 25, MotionEvent.ACTION_UP, listOf(0 to pair('d')))
                await("unfinished d") { text(normal) == "d" }
                if (restart) {
                    runOnMainSync {
                        activity
                            .getSystemService(InputMethodManager::class.java)
                            .restartInput(normal)
                    }
                    SystemClock.sleep(350)
                    waitForKeyboard()
                }
                val prefix =
                    TraceBuilder(100, down, bothAlpha)
                        .apply {
                            acquire(pair('d').first - both.left, pair('d').second - both.top, down)
                        }
                        .finish(down + 25)
                val expectedWord =
                    engine.analyze(listOf(prefix, performSwipe("oing"))).candidates.first().word
                check(expectedWord == "doing") { "Mixed fixture ranked '$expectedWord'" }
                try {
                    await("mixed tap and swipe '$expectedWord' (restart=$restart)") {
                        text(normal) == expectedWord
                    }
                } catch (error: Throwable) {
                    report.appendLine("Actual mixed input: '${text(normal)}'")
                    throw error
                }
                report.appendLine("PASS mixed tap and swipe (restart=$restart): $expectedWord")
                return expectedWord
            }
            mixedSwipe(false)
            runOnMainSync { normal.setText("") }
            SystemClock.sleep(250)
            val mixed = mixedSwipe(true)
            runOnMainSync {
                activity.getSystemService(InputMethodManager::class.java).restartInput(normal)
            }
            SystemClock.sleep(350)
            waitForKeyboard()
            val nextWord = engine.analyze(listOf(performSwipe("cat"))).candidates.first().word
            await("consecutive swipe spacing after restart") { text(normal) == "$mixed $nextWord" }
            report.appendLine("PASS consecutive swipe spacing after restart: $mixed $nextWord")
            tap(pair('a').first, pair('a').second)
            await("word spacing after restart") { text(normal) == "$mixed $nextWord a" }
            report.appendLine("PASS automatic word spacing after restart")
            runOnMainSync { normal.setText("") }
            SystemClock.sleep(250)
            // Editing shortcuts are anchored to their special keys, never letter traces.
            fun setEditor(value: String, cursor: Int = value.length) {
                runOnMainSync {
                    normal.setText(value)
                    normal.setSelection(cursor)
                }
                SystemClock.sleep(250)
            }
            fun functionPoint(code: Int): Pair<Float, Float> {
                val key = bothLayout.keys.first { it.spec.code == code }.geometry
                return (both.left + key.x + key.width / 2f) to (both.top + key.y + key.height / 2f)
            }
            fun flick(
                code: Int,
                dx: Float,
                dy: Float,
                hold: Boolean = false,
                capture: Boolean = false,
            ) {
                val from = functionPoint(code)
                val to = (from.first + dx) to (from.second + dy)
                val down = SystemClock.uptimeMillis()
                inject(down, down, MotionEvent.ACTION_DOWN, listOf(0 to from))
                SystemClock.sleep(if (hold) 650 else 25)
                if (capture) screenshot("punctuation-preview")
                inject(down, SystemClock.uptimeMillis(), MotionEvent.ACTION_MOVE, listOf(0 to to))
                SystemClock.sleep(35)
                inject(down, SystemClock.uptimeMillis(), MotionEvent.ACTION_UP, listOf(0 to to))
            }
            fun choosePopup(label: String) {
                await("popup choice $label") {
                    uiAutomation.windows
                        .asSequence()
                        .mapNotNull { it.root }
                        .flatMap { it.findAccessibilityNodeInfosByText(label).asSequence() }
                        .firstOrNull { it.text?.toString() == label && it.isClickable }
                        ?.performAction(AccessibilityNodeInfo.ACTION_CLICK) == true
                }
            }
            val arabic = layouts.language("ar")
            setEditor("")
            fun menuChoice(label: String) {
                await("toolbar option $label") { findToolbarItem(label) != null }
                if (label == "Layout · Language default") screenshot("keyboard-tools")
                check(findToolbarItem(label)?.performAction(AccessibilityNodeInfo.ACTION_CLICK) == true)
            }
            val sharedSelection = com.ratskey.v2.layout.KeyboardSelection(settings, layouts)
            menuChoice("Layout · Language default")
            choosePopup("QWERTZ")
            SystemClock.sleep(300)
            val zBoard = waitForKeyboard()
            val zLayout = layouts.build("kbd_qwertz_all", zBoard.width(), zBoard.height() / 4)
            val zKey = zLayout.keys.first { it.spec.code == 'z'.code }.geometry
            tap(zBoard.left + zKey.x + zKey.width / 2f, zBoard.top + zKey.y + zKey.height / 2f)
            await("QWERTZ applies live") { text(normal) == "z" }
            menuChoice("Layout · QWERTZ")
            choosePopup("Language default")
            setEditor("")
            tap(pair('y').first, pair('y').second)
            await("default layout restored") { text(normal) == "y" }
            report.appendLine("PASS layout menu applies QWERTZ and restores default while typing")
            setEditor("")
            val symbolsKey = functionPoint(-2)
            val down = SystemClock.uptimeMillis()
            inject(down, down, MotionEvent.ACTION_DOWN, listOf(0 to symbolsKey))
            SystemClock.sleep(300)
            val symbolBoard = waitForKeyboard()
            val symbolLayout =
                layouts.build("kbd_alt", symbolBoard.width(), symbolBoard.height() / 4)
            val number = symbolLayout.keys.first { it.spec.code == '7'.code }.geometry
            val target =
                (symbolBoard.left + number.x + number.width / 2f) to
                    (symbolBoard.top + number.y + number.height / 2f)
            inject(down, SystemClock.uptimeMillis(), MotionEvent.ACTION_MOVE, listOf(0 to target))
            inject(down, SystemClock.uptimeMillis(), MotionEvent.ACTION_UP, listOf(0 to target))
            await("momentary symbol drag") { text(normal) == "7" }
            tap(pair('a').first, pair('a').second)
            await("alphabet restored after drag") { text(normal) == "7a" }
            setEditor("")
            tap(symbolsKey.first, symbolsKey.second)
            tap(target.first, target.second)
            await("persistent symbol page") { text(normal) == "7" }
            val abc = symbolLayout.keys.first { it.spec.code == -2 }.geometry
            tap(
                symbolBoard.left + abc.x + abc.width / 2f,
                symbolBoard.top + abc.y + abc.height / 2f,
            )
            tap(pair('a').first, pair('a').second)
            await("ABC returns to letters") { text(normal) == "7a" }
            report.appendLine(
                "PASS symbol drag commits one symbol, restores letters; tap keeps symbol page"
            )

            // RK-024: drive the real IME with distinct pointer IDs. ALT changes the layout,
            // not touch ownership, and second-finger taps must not close temporary mode.
            val alt2 = layouts.build("kbd_alt2", symbolBoard.width(), symbolBoard.height() / 4)
            fun symbolPoint(code: Int, alternate: Boolean = false): Pair<Float, Float> {
                val key = (if (alternate) alt2 else symbolLayout).keys.first { it.spec.code == code }.geometry
                return (symbolBoard.left + key.x + key.width / 2f) to
                    (symbolBoard.top + key.y + key.height / 2f)
            }
            val altPoint = symbolPoint(-6)
            val euroPoint = symbolPoint('€'.code, alternate = true)
            val ownerId = 5
            val secondaryId = 12
            fun temporaryDown(): Long {
                val time = SystemClock.uptimeMillis()
                inject(time, time, MotionEvent.ACTION_DOWN, listOf(ownerId to symbolsKey))
                SystemClock.sleep(180)
                return time
            }
            fun secondaryTap(start: Long, point: Pair<Float, Float>, reorder: Boolean = false,
                             ownerPoint: Pair<Float, Float> = symbolsKey) {
                inject(start, SystemClock.uptimeMillis(), MotionEvent.ACTION_POINTER_DOWN or
                    (1 shl MotionEvent.ACTION_POINTER_INDEX_SHIFT), listOf(ownerId to ownerPoint, secondaryId to point))
                SystemClock.sleep(25)
                val pointers = if (reorder) listOf(secondaryId to point, ownerId to ownerPoint)
                    else listOf(ownerId to ownerPoint, secondaryId to point)
                if (reorder) inject(start, SystemClock.uptimeMillis(), MotionEvent.ACTION_MOVE, pointers)
                val index = if (reorder) 0 else 1
                inject(start, SystemClock.uptimeMillis(), MotionEvent.ACTION_POINTER_UP or
                    (index shl MotionEvent.ACTION_POINTER_INDEX_SHIFT), pointers)
                SystemClock.sleep(50)
            }
            fun ownerUp(start: Long) = inject(start, SystemClock.uptimeMillis(), MotionEvent.ACTION_UP,
                listOf(ownerId to symbolsKey))
            fun expectAlphabetAfter(prefix: String, label: String) {
                tap(pair('a').first, pair('a').second)
                await(label) { text(normal) == prefix + "a" }
            }

            setEditor("")
            val crossPage = temporaryDown()
            inject(crossPage, SystemClock.uptimeMillis(), MotionEvent.ACTION_MOVE, listOf(ownerId to altPoint))
            SystemClock.sleep(80)
            // A stationary duplicate MOVE on the same ALT must not toggle back.
            inject(crossPage, SystemClock.uptimeMillis(), MotionEvent.ACTION_MOVE, listOf(ownerId to altPoint))
            SystemClock.sleep(80)
            inject(crossPage, SystemClock.uptimeMillis(), MotionEvent.ACTION_MOVE, listOf(ownerId to euroPoint))
            inject(crossPage, SystemClock.uptimeMillis(), MotionEvent.ACTION_UP, listOf(ownerId to euroPoint))
            await("single owner drag enters second ALT page symbol") { text(normal) == "€" }
            expectAlphabetAfter("€", "alphabet restored after continuous ALT drag")
            report.appendLine("PASS RK-024 continuous ALT drag, stationary ALT does not toggle, and release commits one second-page symbol")

            setEditor("")
            val multiple = temporaryDown()
            secondaryTap(multiple, symbolPoint('$'.code))
            await("first secondary symbol while owner stays down") { text(normal) == "\$" }
            secondaryTap(multiple, symbolPoint('3'.code), reorder = true)
            secondaryTap(multiple, symbolPoint('4'.code))
            await("repeated second-finger symbol entry") { text(normal) == "\$34" }
            secondaryTap(multiple, altPoint)
            secondaryTap(multiple, euroPoint, reorder = true)
            await("secondary ALT navigation stays temporary") { text(normal) == "\$34€" }
            ownerUp(multiple)
            expectAlphabetAfter("\$34€", "owner release restores alphabet without duplicate symbol")
            report.appendLine("PASS RK-024 owner hold with repeated second-finger taps, pointer reorder and second-finger ALT navigation")

            setEditor("")
            val ownerToggle = temporaryDown()
            secondaryTap(ownerToggle, symbolPoint('$'.code))
            inject(ownerToggle, SystemClock.uptimeMillis(), MotionEvent.ACTION_MOVE, listOf(ownerId to altPoint))
            SystemClock.sleep(80)
            inject(ownerToggle, SystemClock.uptimeMillis(), MotionEvent.ACTION_MOVE, listOf(ownerId to altPoint))
            secondaryTap(ownerToggle, euroPoint, reorder = true, ownerPoint = altPoint)
            await("owner navigates ALT after secondary tap") { text(normal) == "\$€" }
            val alt2Point = symbolPoint(-6, alternate = true)
            inject(ownerToggle, SystemClock.uptimeMillis(), MotionEvent.ACTION_MOVE, listOf(ownerId to euroPoint))
            inject(ownerToggle, SystemClock.uptimeMillis(), MotionEvent.ACTION_MOVE, listOf(ownerId to alt2Point))
            SystemClock.sleep(80)
            secondaryTap(ownerToggle, symbolPoint('3'.code), ownerPoint = alt2Point)
            await("owner navigates back while secondary entry continues") { text(normal) == "\$€3" }
            inject(ownerToggle, SystemClock.uptimeMillis(), MotionEvent.ACTION_UP, listOf(ownerId to alt2Point))
            expectAlphabetAfter("\$€3", "owner release after page navigation restores alphabet")
            report.appendLine("PASS RK-024 owner ALT navigation while multifinger temporary mode is active")

            setEditor("")
            val cancelledContact = temporaryDown()
            val pendingPoint = symbolPoint('$'.code)
            inject(cancelledContact, SystemClock.uptimeMillis(), MotionEvent.ACTION_POINTER_DOWN or
                (1 shl MotionEvent.ACTION_POINTER_INDEX_SHIFT), listOf(ownerId to symbolsKey, secondaryId to pendingPoint))
            // Lift the owner first, while the pending secondary tap still belongs to old geometry.
            inject(cancelledContact, SystemClock.uptimeMillis(), MotionEvent.ACTION_POINTER_UP,
                listOf(ownerId to symbolsKey, secondaryId to pendingPoint))
            inject(cancelledContact, SystemClock.uptimeMillis(), MotionEvent.ACTION_MOVE,
                listOf(secondaryId to pair('b')))
            inject(cancelledContact, SystemClock.uptimeMillis(), MotionEvent.ACTION_UP,
                listOf(secondaryId to pair('b')))
            expectAlphabetAfter("", "owner-up drains pending secondary without alphabet leakage")
            report.appendLine("PASS RK-024 owner-up before secondary release discards pending symbol and old contacts")

            setEditor("")
            val cancelBoth = temporaryDown()
            secondaryTap(cancelBoth, symbolPoint('$'.code))
            await("committed secondary symbol before cancellation") { text(normal) == "\$" }
            val three = symbolPoint('3'.code)
            inject(cancelBoth, SystemClock.uptimeMillis(), MotionEvent.ACTION_POINTER_DOWN or
                (1 shl MotionEvent.ACTION_POINTER_INDEX_SHIFT), listOf(ownerId to symbolsKey, secondaryId to three))
            inject(cancelBoth, SystemClock.uptimeMillis(), MotionEvent.ACTION_CANCEL,
                listOf(ownerId to symbolsKey, secondaryId to three))
            expectAlphabetAfter("\$", "cancel drains contacts and keeps only prior committed symbol")
            report.appendLine("PASS RK-024 cancelling multi-touch temporary symbols preserves earlier commits but no pending symbol")

            setEditor("")
            val stationary = temporaryDown()
            SystemClock.sleep(android.view.ViewConfiguration.getLongPressTimeout().toLong())
            ownerUp(stationary)
            expectAlphabetAfter("", "stationary temporary hold does not leave persistent symbol page")
            report.appendLine("PASS RK-024 stationary hold restores alphabet; existing short tap remains persistent")

            setEditor("")
            menuChoice("Language · ${lang.name}")
            choosePopup(arabic.name)
            SystemClock.sleep(300)
            val arabicBoard = waitForKeyboard()
            val arabicDisplay =
                layouts.build(
                    arabic.layout,
                    arabicBoard.width(),
                    arabicBoard.height() / layouts.rowCount(arabic.layout),
                )
            fun arabicPoint(code: Int): Pair<Float, Float> {
                val key = arabicDisplay.keys.first { it.spec.code == code }.geometry
                return (arabicBoard.left + key.x + key.width / 2f) to
                    (arabicBoard.top + key.y + key.height / 2f)
            }
            val globe = arabicDisplay.keys.first { it.spec.code == -120 }.geometry
            val symbol = arabicDisplay.keys.first { it.spec.code == -2 }.geometry
            check(globe.x == 0 && globe.y == symbol.y && symbol.x > globe.x)
            val arabicComma = arabicDisplay.keys.first { it.spec.code == '،'.code }.geometry
            check(arabicComma.x == 0 && arabicComma.y < globe.y)
            val arabicSymbol = arabicPoint(-2)
            tap(arabicSymbol.first, arabicSymbol.second)
            val arabicAltBoard = waitForKeyboard()
            check(arabicAltBoard.height() < arabicBoard.height())
            val arabicAlt =
                layouts.build("kbd_alt", arabicAltBoard.width(), arabicAltBoard.height() / 4)
            fun arabicAltPoint(code: Int): Pair<Float, Float> {
                val key = arabicAlt.keys.first { it.spec.code == code }.geometry
                return (arabicAltBoard.left + key.x + key.width / 2f) to
                    (arabicAltBoard.top + key.y + key.height / 2f)
            }
            val seven = arabicAltPoint('7'.code)
            SystemClock.sleep(150)
            tap(seven.first, seven.second)
            try {
                await("Arabic stationary symbol tap keeps page open") { text(normal) == "7" }
            } catch (e: Throwable) {
                report.appendLine("Arabic symbol actual: '${text(normal)}'")
                screenshot("arabic-symbol-failure")
                throw e
            }
            val abcKey = arabicAltPoint(-2)
            tap(abcKey.first, abcKey.second)
            setEditor("")
            val start = SystemClock.uptimeMillis()
            inject(start, start, MotionEvent.ACTION_DOWN, listOf(0 to arabicSymbol))
            SystemClock.sleep(300)
            inject(start, SystemClock.uptimeMillis(), MotionEvent.ACTION_MOVE, listOf(0 to seven))
            inject(start, SystemClock.uptimeMillis(), MotionEvent.ACTION_UP, listOf(0 to seven))
            await("Arabic momentary symbol drag") { text(normal) == "7" }
            val restored = waitForKeyboard()
            check(restored.height() == arabicBoard.height())
            setEditor("")
            val arHold = SystemClock.uptimeMillis()
            inject(arHold, arHold, MotionEvent.ACTION_DOWN, listOf(ownerId to arabicSymbol))
            SystemClock.sleep(300)
            check(waitForKeyboard().height() == arabicAltBoard.height())
            inject(arHold, SystemClock.uptimeMillis(), MotionEvent.ACTION_POINTER_DOWN or
                (1 shl MotionEvent.ACTION_POINTER_INDEX_SHIFT), listOf(ownerId to arabicSymbol, secondaryId to seven))
            inject(arHold, SystemClock.uptimeMillis(), MotionEvent.ACTION_POINTER_UP or
                (1 shl MotionEvent.ACTION_POINTER_INDEX_SHIFT), listOf(ownerId to arabicSymbol, secondaryId to seven))
            await("Arabic held-symbol secondary tap across row resize") { text(normal) == "7" }
            inject(arHold, SystemClock.uptimeMillis(), MotionEvent.ACTION_UP, listOf(ownerId to arabicSymbol))
            check(waitForKeyboard().height() == arabicBoard.height())
            val heldArabicLetter = arabicPoint('ا'.code)
            tap(heldArabicLetter.first, heldArabicLetter.second)
            await("Arabic hold restores letter geometry") { text(normal) == "7ا" }
            report.appendLine("PASS RK-024 Arabic held symbols preserve pointer ownership across different row counts")
            val globePoint = arabicPoint(-120)
            tap(globePoint.first, globePoint.second)
            SystemClock.sleep(300)
            menuChoice("Language · ${lang.name}")
            choosePopup(arabic.name)
            SystemClock.sleep(300)
            report.appendLine(
                "PASS Arabic globe bottom left and symbol tap/drag across different row counts"
            )
            setEditor("")
            menuChoice("Language · ${arabic.name}")
            choosePopup(lang.name)
            SystemClock.sleep(300)
            tap(pair('a').first, pair('a').second)
            await("language menu returns to English") { text(normal) == "a" }
            report.appendLine("PASS language menu switches to Arabic and back to English")
            setEditor("")
            runOnMainSync { sharedSelection.selectLayout("dvorak") }
            SystemClock.sleep(300)
            val dBoard = waitForKeyboard()
            val dLayout = layouts.build("kbd_dvorak", dBoard.width(), dBoard.height() / 4)
            val dkey = dLayout.keys.first { it.spec.code == 'd'.code }.geometry
            tap(dBoard.left + dkey.x + dkey.width / 2f, dBoard.top + dkey.y + dkey.height / 2f)
            await("settings layout applies live") { text(normal) == "d" }
            runOnMainSync {
                sharedSelection.selectLanguage(arabic)
                check(sharedSelection.current().layout == "default")
                sharedSelection.selectLanguage(lang)
                check(sharedSelection.current().layout == "dvorak")
                sharedSelection.selectLayout("default")
            }
            SystemClock.sleep(300)
            setEditor("")
            tap(pair('a').first, pair('a').second)
            await("settings restores default layout") { text(normal) == "a" }
            report.appendLine(
                "PASS shared settings apply Dvorak live, remember layout per language and restore default"
            )
            setEditor("")
            val cancelTime = SystemClock.uptimeMillis()
            inject(cancelTime, cancelTime, MotionEvent.ACTION_DOWN, listOf(0 to symbolsKey))
            inject(
                cancelTime,
                SystemClock.uptimeMillis(),
                MotionEvent.ACTION_CANCEL,
                listOf(0 to symbolsKey),
            )
            tap(pair('a').first, pair('a').second)
            await("cancel restores alphabet without inserting symbol") { text(normal) == "a" }
            report.appendLine("PASS cancelled symbol drag inserts nothing and restores alphabet")
            setEditor("")
            val distance = bothLayout.keys.first { it.spec.code == 46 }.geometry.width * .65f
            setEditor("hello world")
            flick(-5, -bothLayout.keys.first { it.spec.code == -5 }.geometry.width * .65f, 0f)
            await("word deletion from backspace") { text(normal) == "hello " }
            report.appendLine("PASS Backspace left swipe deletes last word")
            setEditor("hello world!", 8)
            flick(-5, -bothLayout.keys.first { it.spec.code == -5 }.geometry.width * .65f, 0f)
            await("word deletion inside word") { text(normal) == "hello !" }
            report.appendLine("PASS Backspace swipe deletes both sides of cursor")
            val directions =
                listOf(
                    Triple(',', -distance, 0f),
                    Triple('\'', -distance, -distance),
                    Triple('?', 0f, -distance),
                    Triple('"', distance, -distance),
                    Triple('!', distance, 0f),
                )
            for ((punctuation, dx, dy) in directions) {
                setEditor("hello")
                flick(46, dx, dy, hold = true, capture = punctuation == '?')
                await("held period selects $punctuation") { text(normal) == "hello$punctuation" }
            }
            report.appendLine(
                "PASS held period selects comma, apostrophe, question, quote and exclamation"
            )
            setEditor("hello")
            flick(46, -distance, 0f)
            await("quick period flick") { text(normal) == "hello," }
            report.appendLine("PASS quick period flick without hold")
            setEditor("hello")
            flick(46, 0f, 0f, hold = true)
            await("stationary period hold") { text(normal) == "hello." }
            report.appendLine("PASS stationary period hold inserts one period")
            fun caret(): Int {
                var position = -1
                runOnMainSync { position = normal.selectionEnd }
                return position
            }
            // Overshoot both boundaries while holding the same finger, then reverse.
            setEditor("abc")
            val pad = functionPoint(32)
            val padDown = SystemClock.uptimeMillis()
            inject(padDown, padDown, MotionEvent.ACTION_DOWN, listOf(0 to pad))
            SystemClock.sleep(900)
            screenshot("trackpad")
            fun dragTo(x: Float, y: Float) {
                inject(
                    padDown,
                    SystemClock.uptimeMillis(),
                    MotionEvent.ACTION_MOVE,
                    listOf(0 to (x to y)),
                )
                SystemClock.sleep(150)
            }
            dragTo(30f, pad.second)
            await("trackpad clamps at start") { caret() == 0 }
            dragTo(150f, pad.second)
            await("trackpad reverses at start") { caret() > 0 }
            dragTo(both.right - 15f, pad.second)
            try {
                await("trackpad clamps at end") { caret() == 3 }
            } catch (error: Throwable) {
                report.appendLine("Trackpad actual caret: ${caret()}")
                throw error
            }
            inject(
                padDown,
                SystemClock.uptimeMillis(),
                MotionEvent.ACTION_UP,
                listOf(0 to (both.right - 15f to pad.second)),
            )
            var focused = false
            runOnMainSync { focused = normal.hasFocus() }
            check(focused && text(normal) == "abc") { "Trackpad changed text or focus" }
            report.appendLine("PASS trackpad clamps and reverses without navigating UI focus")
            setEditor("abcd\nwxyz\n1234", 12)
            val verticalPadDown = SystemClock.uptimeMillis()
            inject(verticalPadDown, verticalPadDown, MotionEvent.ACTION_DOWN, listOf(0 to pad))
            SystemClock.sleep(900)
            val upper = pad.first to (pad.second - both.height() * .65f)
            inject(
                verticalPadDown,
                SystemClock.uptimeMillis(),
                MotionEvent.ACTION_MOVE,
                listOf(0 to upper),
            )
            await("trackpad moves vertically between lines") { caret() in 0..9 }
            inject(
                verticalPadDown,
                SystemClock.uptimeMillis(),
                MotionEvent.ACTION_UP,
                listOf(0 to upper),
            )
            check(text(normal) == "abcd\nwxyz\n1234")
            report.appendLine("PASS trackpad moves between lines without modifying text")
            setEditor("abc", 1)
            flick(32, 0f, 0f, hold = true)
            check(caret() == 1 && text(normal) == "abc")
            report.appendLine("PASS stationary space hold does not insert whitespace")
            SystemClock.sleep(120)
            tap(pair('d').first, pair('d').second)
            await("typing resumes at dropped cursor") { text(normal) == "adbc" }
            report.appendLine("PASS typing resumes at trackpad drop position")
            val graphemeText = "a👩‍💻b"
            setEditor(graphemeText)
            val unicodeDown = SystemClock.uptimeMillis()
            inject(unicodeDown, unicodeDown, MotionEvent.ACTION_DOWN, listOf(0 to pad))
            SystemClock.sleep(900)
            for (i in 1..12) {
                val pos = (pad.first - i * 25f) to pad.second
                inject(
                    unicodeDown,
                    SystemClock.uptimeMillis(),
                    MotionEvent.ACTION_MOVE,
                    listOf(0 to pos),
                )
                SystemClock.sleep(50)
                check(caret() in setOf(0, 1, graphemeText.length - 1, graphemeText.length)) {
                    "Trackpad split a grapheme"
                }
            }
            inject(
                unicodeDown,
                SystemClock.uptimeMillis(),
                MotionEvent.ACTION_UP,
                listOf(0 to ((pad.first - 300f) to pad.second)),
            )
            check(caret() == 0 && text(normal) == graphemeText)
            report.appendLine("PASS trackpad preserves emoji grapheme boundaries")

            // With the anchor finger held, the second finger can track and select independently.
            setEditor("abcdefghijklmnop", 16)
            val anchorDown = SystemClock.uptimeMillis()
            inject(anchorDown, anchorDown, MotionEvent.ACTION_DOWN, listOf(0 to pad))
            SystemClock.sleep(900)
            val secondary = (pad.first + 100f) to (pad.second - 200f)
            val secondLeft = (secondary.first - 150f) to secondary.second
            fun secondDown(pos: Pair<Float, Float>) {
                inject(
                    anchorDown,
                    SystemClock.uptimeMillis(),
                    MotionEvent.ACTION_POINTER_DOWN or
                        (1 shl MotionEvent.ACTION_POINTER_INDEX_SHIFT),
                    listOf(0 to pad, 1 to pos),
                )
            }
            fun secondUp(pos: Pair<Float, Float>) {
                inject(
                    anchorDown,
                    SystemClock.uptimeMillis(),
                    MotionEvent.ACTION_POINTER_UP or (1 shl MotionEvent.ACTION_POINTER_INDEX_SHIFT),
                    listOf(0 to pad, 1 to pos),
                )
            }
            fun secondMove(pos: Pair<Float, Float>) {
                inject(
                    anchorDown,
                    SystemClock.uptimeMillis(),
                    MotionEvent.ACTION_MOVE,
                    listOf(0 to pad, 1 to pos),
                )
                SystemClock.sleep(75)
            }
            secondDown(secondary)
            secondMove(secondLeft)
            await("second finger cursor movement") { caret() < 16 }
            val afterSecond = caret()
            secondUp(secondLeft)
            check(caret() == afterSecond)
            report.appendLine("PASS second finger tracks while space anchor remains held")
            fun doubleTapHold(pos: Pair<Float, Float>) {
                secondDown(pos)
                SystemClock.sleep(25)
                secondUp(pos)
                SystemClock.sleep(60)
                secondDown(pos)
            }
            fun selectionRange(): Pair<Int, Int> {
                var result = -1 to -1
                runOnMainSync {
                    result =
                        minOf(normal.selectionStart, normal.selectionEnd) to
                            maxOf(normal.selectionStart, normal.selectionEnd)
                }
                return result
            }
            doubleTapHold(secondary)
            val selectTo = (secondary.first - 75f) to secondary.second
            secondMove(selectTo)
            await("second finger selection") {
                val (a, b) = selectionRange()
                a < b
            }
            val firstRange = selectionRange()
            screenshot("trackpad-selection")
            secondUp(selectTo)
            check(selectionRange() == firstRange)
            SystemClock.sleep(350)
            doubleTapHold(secondary)
            secondMove((secondary.first - 100f) to secondary.second)
            await("continued range selection") {
                val (a, b) = selectionRange()
                a < firstRange.first && b == firstRange.second
            }
            val extended = selectionRange()
            secondUp((secondary.first - 100f) to secondary.second)
            inject(anchorDown, SystemClock.uptimeMillis(), MotionEvent.ACTION_UP, listOf(0 to pad))
            SystemClock.sleep(130)
            check(selectionRange() == extended)
            tap(pair('a').first, pair('a').second)
            val initialText = "abcdefghijklmnop"
            await("typing replaces highlighted range") {
                text(normal) == initialText.replaceRange(extended.first, extended.second, "a")
            }
            report.appendLine(
                "PASS double-tap hold selects and extends text; release preserves range"
            )
            setEditor("abcdefghijklmnopqrstuvwxyz".repeat(8), 0)
            val edgeDown = SystemClock.uptimeMillis()
            inject(edgeDown, edgeDown, MotionEvent.ACTION_DOWN, listOf(0 to pad))
            SystemClock.sleep(900)
            val edge = (both.right - 5f) to (pad.second - 100f)
            inject(edgeDown, SystemClock.uptimeMillis(), MotionEvent.ACTION_MOVE, listOf(0 to edge))
            SystemClock.sleep(100)
            val beforeEdge = caret()
            SystemClock.sleep(650)
            await("edge dwell continues cursor movement") { caret() > beforeEdge }
            inject(edgeDown, SystemClock.uptimeMillis(), MotionEvent.ACTION_UP, listOf(0 to edge))
            val afterEdge = caret()
            SystemClock.sleep(400)
            check(caret() == afterEdge) { "Edge repeat continued after release" }
            report.appendLine("PASS trackpad edge dwell advances cursor and release stops repeat")

            setEditor("")
            flick('e'.code, 0f, 0f, hold = true)
            screenshot("latin-alternates")
            choosePopup("é")
            await("accented letter") { text(normal) == "é" }
            tap(pair('a').first, pair('a').second)
            val sp = functionPoint(32)
            tap(sp.first, sp.second)
            await("explicit accent survives delimiter") { text(normal) == "éa " }
            report.appendLine("PASS Latin secondary character and accent preservation")
            setEditor("")
            flick(-1, 0f, 0f)
            flick('i'.code, 0f, 0f, hold = true)
            choosePopup("Í")
            await("uppercase accent") { text(normal) == "Í" }
            report.appendLine("PASS shifted Latin secondary character")
            setEditor("")
            flick(-120, 0f, 0f, hold = true)
            choosePopup(arabic.name)
            SystemClock.sleep(500)
            val arBoard = waitForKeyboard()
            val arLayout =
                layouts.build(
                    arabic.layout,
                    arBoard.width(),
                    arBoard.height() / layouts.rowCount(arabic.layout),
                )
            fun arPoint(code: Int): Pair<Float, Float> {
                val key = arLayout.keys.first { it.spec.code == code }.geometry
                return (arBoard.left + key.x + key.width / 2f) to
                    (arBoard.top + key.y + key.height / 2f)
            }
            fun holdPoint(p: Pair<Float, Float>) {
                val down = SystemClock.uptimeMillis()
                inject(down, down, MotionEvent.ACTION_DOWN, listOf(0 to p))
                SystemClock.sleep(700)
                inject(down, SystemClock.uptimeMillis(), MotionEvent.ACTION_UP, listOf(0 to p))
            }
            val arLetter = arPoint('ا'.code)
            tap(arLetter.first, arLetter.second)
            holdPoint(arPoint('ض'.code))
            screenshot("arabic-alternates")
            choosePopup("◌َ")
            await("Arabic combining mark stays attached") { text(normal) == "اَ" }
            report.appendLine("PASS Arabic secondary mark inserts raw combining character")
            val arLanguageKey = arPoint(-120)
            tap(arLanguageKey.first, arLanguageKey.second)
            SystemClock.sleep(500)
            waitForKeyboard()
            setEditor("")
            await("readable emoji toolbar button") {
                findToolbarItem("☺ Emoji")?.performAction(AccessibilityNodeInfo.ACTION_CLICK) == true
            }
            await("emoji picker tabs") {
                findCandidate("Unicode") != null && findCandidate("Emotes") != null
            }
            await("emoji catalog loaded") { pickerHas("grinning face") }
            waitForIdleSync()
            screenshot("emoji-picker")
            await("Unicode tab") {
                findCandidate("Unicode")?.performAction(AccessibilityNodeInfo.ACTION_CLICK) == true
            }
            await("Unicode browsing controls") {
                findCandidate("Math") != null && findCandidate("Blocks") != null
            }
            val math =
                com.ratskey.v2.data.SymbolCatalog(targetContext).use {
                    it.unicodePage("", "block:Mathematical Operators", 0, 144)
                }
            check(math.firstOrNull()?.text == "∀") {
                "Unicode catalog did not return mathematical operators"
            }
            // Unicode glyph cells are visible but not consistently exposed as accessibility nodes.
            // Verify the actual first tile by tapping it and checking the host editor.
            SystemClock.sleep(700)
            waitForIdleSync()
            screenshot("unicode-picker")
            tapExactPickerGlyph(math.first(), normal, "∀")
            report.appendLine("PASS readable emoji/Unicode picker controls and exact raw mathematical scalar insertion")
            // Run the timing-sensitive legacy case last so emulator dispatch latency
            // cannot hide evidence for the independent application checks.
            await("close symbol picker") {
                findCandidate("×")?.performAction(AccessibilityNodeInfo.ACTION_CLICK) == true
            }
            waitForKeyboard()
            runCoreSearchAudit(activity, normal)
            runPolishAudit(activity, normal)
            setEditor("abcdefghij", 10)
            val graceDown = SystemClock.uptimeMillis()
            inject(graceDown, graceDown, MotionEvent.ACTION_DOWN, listOf(0 to pad))
            SystemClock.sleep(900)
            val release = SystemClock.uptimeMillis()
            inject(graceDown, release, MotionEvent.ACTION_UP, listOf(0 to pad), sync = false)
            val recontact = release + 1
            inject(
                recontact,
                recontact,
                MotionEvent.ACTION_DOWN,
                listOf(0 to secondary),
                sync = false,
            )
            inject(
                recontact,
                SystemClock.uptimeMillis(),
                MotionEvent.ACTION_MOVE,
                listOf(0 to secondLeft),
            )
            try {
                await("grace-period continuation") { caret() < 10 && text(normal) == "abcdefghij" }
            } catch (e: Throwable) {
                report.appendLine(
                    "Grace recontact actual: text='${text(normal)}', caret=${caret()}"
                )
                screenshot("grace-failure")
                throw e
            }
            inject(
                recontact,
                SystemClock.uptimeMillis(),
                MotionEvent.ACTION_UP,
                listOf(0 to secondLeft),
            )
            SystemClock.sleep(130)
            report.appendLine("PASS trackpad recontact within 80ms grace period")
            runOnMainSync { activity.finish() }
            SettingsAppearanceAudit.run(this, report)
            android.util.Log.i("RatsKeyV2Smoke", "$report")
            finish(Activity.RESULT_OK, Bundle().apply { putString("stream", "\n$report") })
        } catch (error: Throwable) {
            android.util.Log.e("RatsKeyV2Smoke", "$report", error)
            finish(
                Activity.RESULT_CANCELED,
                Bundle().apply {
                    putString("stream", "\n$report\nFAIL: ${error.stackTraceToString()}")
                },
            )
        }
    }

    /** Live integrated test: actual editor, shared keyboard and local query destination. */
    private fun runCoreSearchAudit(activity: SetupActivity, normal: EditText) {
        val layouts = LayoutRepository(targetContext)
        val lang = layouts.language("en")
        val password = activity.findViewById<EditText>(android.R.id.edit)
        fun nodes(): Sequence<AccessibilityNodeInfo> {
            fun children(node: AccessibilityNodeInfo): Sequence<AccessibilityNodeInfo> = sequence {
                yield(node)
                for (i in 0 until node.childCount) node.getChild(i)?.let { yieldAll(children(it)) }
            }
            return uiAutomation.windows.asSequence().filter {
                it.type == android.view.accessibility.AccessibilityWindowInfo.TYPE_INPUT_METHOD
            }.mapNotNull { it.root }.flatMap { children(it) }
        }
        fun has(label: String) = nodes().any { it.text?.toString() == label }
        fun scrollSearch(forward: Boolean): Boolean =
            nodes().filter { it.className?.toString() == "android.widget.HorizontalScrollView" }
                .any { it.performAction(if (forward) AccessibilityNodeInfo.ACTION_SCROLL_FORWARD
                    else AccessibilityNodeInfo.ACTION_SCROLL_BACKWARD) }
        fun click(label: String, scroll: Boolean = false, forward: Boolean = true) {
            await("search control $label") {
                val item = findCandidate(label)
                if (item?.isVisibleToUser == true &&
                    item.performAction(AccessibilityNodeInfo.ACTION_CLICK)) true
                else {
                    if (scroll) scrollSearch(forward)
                    false
                }
            }
        }
        fun point(board: Rect, code: Int): Pair<Float, Float> {
            val layout = layouts.build(lang.layout, board.width(), board.height() / layouts.rowCount(lang.layout))
            val key = layout.keys.first { it.spec.code == code }.geometry
            return (board.left + key.x + key.width / 2f) to (board.top + key.y + key.height / 2f)
        }
        fun press(board: Rect, code: Int) {
            val p = point(board, code)
            tap(p.first, p.second)
        }
        fun enterQuery(board: Rect, query: String): Long {
            var lastDown = SystemClock.uptimeMillis()
            query.forEach {
                lastDown = SystemClock.uptimeMillis()
                press(board, it.code)
            }
            await("query '$query' in contextual toolbar") { has("${query}│") }
            return lastDown
        }
        fun swipeCat(board: Rect) {
            val c = point(board, 'c'.code)
            val a = point(board, 'a'.code)
            val t = point(board, 't'.code)
            val down = SystemClock.uptimeMillis()
            inject(down, down, MotionEvent.ACTION_DOWN, listOf(17 to c))
            SystemClock.sleep(35)
            inject(down, SystemClock.uptimeMillis(), MotionEvent.ACTION_POINTER_DOWN or
                (1 shl MotionEvent.ACTION_POINTER_INDEX_SHIFT), listOf(17 to c, 3 to a))
            SystemClock.sleep(20)
            inject(down, SystemClock.uptimeMillis(), MotionEvent.ACTION_MOVE,
                listOf(17 to midpoint(c, t), 3 to a))
            SystemClock.sleep(25)
            inject(down, SystemClock.uptimeMillis(), MotionEvent.ACTION_MOVE, listOf(17 to t, 3 to a))
            SystemClock.sleep(25)
            inject(down, SystemClock.uptimeMillis(), MotionEvent.ACTION_POINTER_UP or
                (1 shl MotionEvent.ACTION_POINTER_INDEX_SHIFT), listOf(17 to t, 3 to a))
            SystemClock.sleep(25)
            inject(down, SystemClock.uptimeMillis(), MotionEvent.ACTION_UP, listOf(17 to t))
        }
        fun firstGroup() = nodes().mapNotNull { it.text?.toString() }.firstOrNull {
            it == "Emoji" || it == "Unicode" || it == "Emotes"
        }
        runOnMainSync {
            normal.setText("")
            normal.setSelection(0)
            activity.getSystemService(InputMethodManager::class.java).restartInput(normal)
            password.setText("")
        }
        focus(activity, normal)
        val before = waitForKeyboard()
        click("☺ Emoji")
        await("symbol browser") { findCandidate("Search") != null }
        SystemClock.sleep(350) // Wait for the picker frame, not only its accessibility tree.
        screenshot("picker-search-icon")
        click("Search")
        val searchBoard = waitForKeyboard()
        check(before == searchBoard) { "Search keyboard geometry changed: $before -> $searchBoard" }
        await("empty local search") { has("│") }
        val firstKeyDown = enterQuery(searchBoard, "cat")
        check(text(normal).isEmpty()) { "Query leaked into normal editor" }
        await("emoji-priority grouped results") { firstGroup() == "Emoji" }
        report.appendLine("MEASURE emulator final query key down→visible Emoji group: ${SystemClock.uptimeMillis() - firstKeyDown} ms (includes tap and accessibility polling)")

        val space = point(searchBoard, 32)
        val left = (space.first - 120f * targetContext.resources.displayMetrics.density) to space.second
        val trackDown = SystemClock.uptimeMillis()
        inject(trackDown, trackDown, MotionEvent.ACTION_DOWN, listOf(9 to space))
        SystemClock.sleep(900)
        inject(trackDown, SystemClock.uptimeMillis(), MotionEvent.ACTION_MOVE, listOf(9 to left))
        await("query trackpad moves cursor to start") { has("│cat") }
        check(text(normal).isEmpty())
        inject(trackDown, SystemClock.uptimeMillis(), MotionEvent.ACTION_MOVE, listOf(9 to space))
        await("query trackpad moves cursor back to end") { has("cat│") }
        inject(trackDown, SystemClock.uptimeMillis(), MotionEvent.ACTION_UP, listOf(9 to space))
        SystemClock.sleep(150)
        check(text(normal).isEmpty())
        report.appendLine("PASS live search spacebar trackpad moves internal caret without host writes")
        val emoji = com.ratskey.v2.data.SymbolCatalog(targetContext).use {
            it.emojiPage("cat", null, 0, 48).first().text
        }
        click(emoji, scroll = true)
        await("first selected emoji inserts once") { text(normal) == emoji }
        check(waitForKeyboard() == before)
        check(has("cat│")) { "Selection unexpectedly discarded the query" }
        click(emoji, scroll = true)
        await("second selected emoji inserts once") { text(normal) == emoji + emoji }
        check(waitForKeyboard() == before)
        report.appendLine("PASS same keyboard geometry, isolated typed query, priority-group search and repeated emoji insertion without closing")
        screenshot("core-search-results")

        check(findCandidate("Clear") == null && findCandidate("Cancel") == null && findCandidate("Search") == null)
        press(searchBoard, 10)
        await("Enter expands filtered results") { findCandidate("Edit search query: cat") != null }
        fun gridEntry(label: String): AccessibilityNodeInfo? {
            val grids = nodes().filter { it.className?.toString() == "android.widget.GridView" && it.isVisibleToUser }
            fun find(node: AccessibilityNodeInfo): AccessibilityNodeInfo? {
                if (node.isVisibleToUser && node.text?.toString() == label) return node
                for (i in 0 until node.childCount)
                    node.getChild(i)?.let { find(it)?.let { entry -> return entry } }
                return null
            }
            return grids.firstNotNullOfOrNull { find(it) }
        }
        // The reference emulator's GridView accessibility tree may omit its first
        // visible tile; verify another exact catalog result from the same filtered page.
        val gridGlyph = com.ratskey.v2.data.SymbolCatalog(targetContext).use {
            it.emojiPage("cat", null, 0, 48)[1].text
        }
        await("filtered emoji grid has matching entry") { gridEntry(gridGlyph) != null }
        SystemClock.sleep(250)
        screenshot("clean-search-expanded")
        check(text(normal) == emoji + emoji)
        val entryBounds = Rect()
        checkNotNull(gridEntry(gridGlyph)).getBoundsInScreen(entryBounds)
        tap(entryBounds.centerX().toFloat(), entryBounds.centerY().toFloat())
        val hostAfterGrid = emoji + emoji + gridGlyph
        await("expanded result inserts exactly once and stays open") {
            text(normal) == hostAfterGrid && findCandidate("Edit search query: cat") != null
        }
        click("Edit search query: cat")
        check(waitForKeyboard() == before)
        await("query restored when editing filtered results") { has("cat│") }
        repeat(3) { press(searchBoard, -5) }
        await("Backspace clears query with no results") { has("│") && firstGroup() == null }
        check(text(normal) == hostAfterGrid)
        swipeCat(searchBoard)
        await("two-finger swipe writes query only") { has("cat│") && findCandidate("cat") != null }
        check(text(normal) == hostAfterGrid)
        click("cat", scroll = true)
        check(text(normal) == hostAfterGrid)
        report.appendLine("PASS actual two-finger swipe produces a local query and query-only recognition candidate")
        click("Back to symbols", scroll = true, forward = false)
        await("back returns to browser") { findCandidate("Search") != null }
        click("Unicode")
        click("Search")
        val secondBoard = waitForKeyboard()
        check(secondBoard == before)
        val unicodeKeyDown = enterQuery(secondBoard, "plus")
        await("Unicode-priority grouped results") { firstGroup() == "Unicode" }
        report.appendLine("MEASURE emulator final query key down→visible Unicode group: ${SystemClock.uptimeMillis() - unicodeKeyDown} ms (includes tap and accessibility polling)")
        check(text(normal) == hostAfterGrid)
        screenshot("core-unicode-search")
        click("Back to symbols", scroll = true, forward = false)
        await("search Back returns to Unicode browser") { findCandidate("Search") != null }
        click("×")
        check(waitForKeyboard() == before)
        check(text(normal) == hostAfterGrid)
        press(before, 'b'.code)
        await("normal typing restored") { text(normal) == hostAfterGrid + "b" }
        report.appendLine("PASS Enter-expanded filtered picker, restored query, Backspace clearing and Unicode-first search preserve host and geometry")

        // Begin another query, then replace the editor with the actual password field.
        // Pending or completed results must not survive the editor/session change.
        click("☺ Emoji")
        click("Search")
        val thirdBoard = waitForKeyboard()
        enterQuery(thirdBoard, "cat")
        press(thirdBoard, 10)
        await("third query expanded before editor switch") { findCandidate("Edit search query: cat") != null }
        focus(activity, password)
        val passwordBoard = waitForKeyboard()
        await("password removes search state and emoji affordance") {
            nodes().none { it.contentDescription?.toString()?.startsWith("Symbol search query:") == true } &&
                findCandidate("☺ Emoji") == null && findCandidate("Copy") == null
        }
        press(passwordBoard, 'a'.code)
        await("password receives only literal key") { text(password) == "a" }
        check(text(normal) == hostAfterGrid + "b")
        focus(activity, normal)
        check(waitForKeyboard() == before)
        check(nodes().none { it.contentDescription?.toString()?.startsWith("Symbol search query:") == true })
        report.appendLine("PASS editor change clears expanded query and results; password stays literal and search-free")


        // RK-025: dedicated Add opens a local draft, not ordinary search or the host editor.
        val emotePrefs = targetContext.getSharedPreferences("emotes", 0)
        val priorCustom = emotePrefs.getStringSet("custom", emptySet()).orEmpty().toSet()
        val savedEmote = " rkcustomemote "
        val editedEmote = savedEmote + "x"
        val builtIn = "(◕‿◕)"
        val fromTemplate = builtIn + "x"
        val draftBaseline = priorCustom - savedEmote - editedEmote - fromTemplate
        val usagePrefs = targetContext.getSharedPreferences("symbol_recents", 0)
        val priorUsage = usagePrefs.getString("emotes", null)
        val usage = com.ratskey.v2.data.SymbolRecents(targetContext)
        fun longPressEmote(value: String) {
            var bounds: Rect? = null
            await("visible emote tile for long press") {
                val tile = nodes().firstOrNull { it.text?.toString() == value && it.isVisibleToUser }
                if (tile != null) bounds = Rect().apply { tile.getBoundsInScreen(this) }
                bounds?.let { it.width() > 0 && it.height() > 0 } == true
            }
            val rect = checkNotNull(bounds)
            val point = rect.exactCenterX() to rect.exactCenterY()
            val down = SystemClock.uptimeMillis()
            inject(down, down, MotionEvent.ACTION_DOWN, listOf(0 to point))
            SystemClock.sleep(android.view.ViewConfiguration.getLongPressTimeout().toLong() + 200)
            inject(down, SystemClock.uptimeMillis(), MotionEvent.ACTION_UP, listOf(0 to point))
        }
        fun popupItem(label: String): AccessibilityNodeInfo? =
            uiAutomation.windows.asSequence().mapNotNull { it.root }.flatMap { root ->
                root.findAccessibilityNodeInfosByText(label).asSequence()
            }.firstOrNull { it.text?.toString() == label && it.isClickable && it.isVisibleToUser }
        fun menuAction(label: String) = await("emote popup action $label") {
            popupItem(label)?.performAction(AccessibilityNodeInfo.ACTION_CLICK) == true
        }
        emotePrefs.edit().putStringSet("custom", draftBaseline).commit()
        try {
            click("☺ Emoji")
            click("Emotes")
            await("fixed Emotes Add control") { findCandidate("Add a custom emote")?.isVisibleToUser == true }
            click("Add a custom emote")
            val draftBoard = waitForKeyboard()
            await("empty emote draft hint") { has("Type an emote") }
            enterQuery(draftBoard, savedEmote)
            check(text(normal) == hostAfterGrid + "b")
            check(emotePrefs.getStringSet("custom", emptySet()).orEmpty() == draftBaseline)
            click("Cancel")
            await("cancel returns to Emotes without persistence") { findCandidate("Add a custom emote") != null }
            check(emotePrefs.getStringSet("custom", emptySet()).orEmpty() == draftBaseline)

            click("Add a custom emote")
            enterQuery(waitForKeyboard(), savedEmote)
            click("Save")
            await("custom emote saves and returns to browser") {
                findCandidate("Add a custom emote") != null &&
                    savedEmote in emotePrefs.getStringSet("custom", emptySet()).orEmpty()
            }
            check(emotePrefs.getStringSet("custom", emptySet()).orEmpty() == draftBaseline + savedEmote)
            check(text(normal) == hostAfterGrid + "b") { "Saving an emote inserted host text" }

            click("Add a custom emote")
            savedEmote.forEach { press(waitForKeyboard(), it.code) }
            await("duplicate custom draft is identified") { pickerHas("Already exists") }
            check(findCandidate("Save") == null)
            click("Cancel")
            await("duplicate cancel returns to collection") { findCandidate("Add a custom emote") != null }
            check(text(normal) == hostAfterGrid + "b")

            // Long press opens exact saved-item actions; edit is the same isolated draft.
            usage.record("emotes", com.ratskey.v2.data.SymbolEntry(savedEmote, "Custom text emote"))
            longPressEmote(savedEmote)
            menuAction("Edit")
            await("edit draft is prefilled exactly") { has(savedEmote + "│") }
            press(waitForKeyboard(), 'x'.code)
            await("edit draft changes locally") { has(editedEmote + "│") }
            click("Cancel")
            await("cancel edit returns to collection") { findCandidate("Add a custom emote") != null }
            check(savedEmote in emotePrefs.getStringSet("custom", emptySet()).orEmpty())
            check(editedEmote !in emotePrefs.getStringSet("custom", emptySet()).orEmpty())

            longPressEmote(savedEmote)
            menuAction("Edit")
            press(waitForKeyboard(), 'x'.code)
            await("edit changed exactly") { has(editedEmote + "│") }
            click("Save")
            await("replacement saves atomically") {
                val custom = emotePrefs.getStringSet("custom", emptySet()).orEmpty()
                editedEmote in custom && savedEmote !in custom &&
                    findCandidate("Add a custom emote") != null
            }
            check(usage.recent("emotes").none { it.text == savedEmote })
            longPressEmote(editedEmote)
            menuAction("Delete")
            menuAction("Cancel")
            check(editedEmote in emotePrefs.getStringSet("custom", emptySet()).orEmpty())
            usage.record("emotes", com.ratskey.v2.data.SymbolEntry(editedEmote, "Custom text emote"))
            longPressEmote(editedEmote)
            menuAction("Delete")
            menuAction("Delete emote")
            await("confirmed deletion removes only edited custom entry") {
                emotePrefs.getStringSet("custom", emptySet()).orEmpty() == draftBaseline
            }
            check(usage.frequent("emotes").none { it.text == editedEmote })

            // The default row stays immutable. Template starts a new duplicate draft;
            // after user changes it the new item is custom, the source remains built-in.
            click("All")
            longPressEmote(builtIn)
            await("built-in copy/template actions") {
                popupItem("Copy") != null && popupItem("Use as template") != null
            }
            check(popupItem("Edit") == null && popupItem("Delete") == null)
            // Test template without reading or changing the device's clipboard in the audit.
            menuAction("Use as template")
            await("template starts duplicate draft") { pickerHas("Already exists") }
            check(findCandidate("Save") == null)
            press(waitForKeyboard(), 'x'.code)
            await("changed template is an independent draft") { has(fromTemplate + "│") }
            click("Save")
            await("template creates a custom copy") {
                fromTemplate in emotePrefs.getStringSet("custom", emptySet()).orEmpty() &&
                    findCandidate("Add a custom emote") != null
            }
            click("All")
            await("built-in still available") { nodes().any { it.text?.toString() == builtIn && it.isVisibleToUser } }
            check(text(normal) == hostAfterGrid + "b") { "Emote management altered host text" }
            click("×")
            waitForKeyboard()
            report.appendLine("PASS RK-025 detached emote creation/edit/template, exact copy control, confirmed delete and scoped recents cleanup")
        } finally {
            emotePrefs.edit().putStringSet("custom", priorCustom).commit()
            val edit = usagePrefs.edit()
            if (priorUsage == null) edit.remove("emotes") else edit.putString("emotes", priorUsage)
            edit.commit()
        }
    }

    private fun runPolishAudit(activity: SetupActivity, normal: EditText) {
        val prefs = targetContext.getSharedPreferences("keyboard_preferences", 0)
        val heightKey = com.ratskey.v2.ui.KeyboardHeightPolicy.PORTRAIT_KEY
        val oldHeight = if (prefs.contains(heightKey)) prefs.getInt(heightKey, 0) else null
        val layouts = LayoutRepository(targetContext)
        val lang = layouts.language("en")
        fun restart(value: String) {
            runOnMainSync {
                normal.setText(value)
                normal.setSelection(value.length)
                activity.getSystemService(InputMethodManager::class.java).restartInput(normal)
            }
            focus(activity, normal)
        }
        fun accessibleKey(label: String): AccessibilityNodeInfo? {
            fun find(node: AccessibilityNodeInfo): AccessibilityNodeInfo? {
                if (node.contentDescription?.toString()?.equals(label, ignoreCase = true) == true &&
                    node.isClickable) return node
                for (i in 0 until node.childCount) node.getChild(i)?.let { find(it)?.let { return it } }
                return null
            }
            return uiAutomation.windows.filter {
                it.type == android.view.accessibility.AccessibilityWindowInfo.TYPE_INPUT_METHOD
            }.mapNotNull { it.root }.firstNotNullOfOrNull(::find)
        }
        try {
            prefs.edit().putInt(heightKey, 0).commit()
            restart("keep")
            val initial = waitForKeyboard()
            val rowCount = layouts.rowCount(lang.layout)
            var resized = initial
            for (step in 1..4) {
                val previous = resized
                val backspace = layouts.build(lang.layout, previous.width(), previous.height() / rowCount)
                    .keys.first { it.spec.code == -5 }.geometry
                val start = (previous.left + backspace.x + backspace.width / 2f) to
                    (previous.top + backspace.y + backspace.height / 2f)
                val end = start.first to (start.second - maxOf(180f, backspace.width * .8f))
                val down = SystemClock.uptimeMillis()
                inject(down, down, MotionEvent.ACTION_DOWN, listOf(0 to start))
                SystemClock.sleep(35)
                inject(down, SystemClock.uptimeMillis(), MotionEvent.ACTION_MOVE, listOf(0 to end))
                check(prefs.getInt(heightKey, 0) == step - 1) { "Resize applied before release" }
                SystemClock.sleep(35)
                inject(down, SystemClock.uptimeMillis(), MotionEvent.ACTION_UP, listOf(0 to end))
                val expected = step % 4
                await("persisted size step $expected") { prefs.getInt(heightKey, 0) == expected }
                await("size step $expected laid out") {
                    val board = waitForKeyboard()
                    if (step < 4) board.height() > previous.height() else board.height() == initial.height()
                }
                resized = waitForKeyboard()
                check(resized.width() == initial.width() && text(normal) == "keep")
                check(resized.height() <= initial.height() * 1.20f)
                screenshot("polish-size-step-$expected")
                if (step == 3) {
                    val keys = layouts.build(lang.layout, resized.width(), resized.height() / rowCount).keys
                    val a = keys.first { it.spec.code == 'a'.code }.geometry
                    tap(resized.left + a.x + a.width / 2f, resized.top + a.y + a.height / 2f)
                    await("largest step still types the displayed key") { text(normal) == "keepa" }
                    val del = keys.first { it.spec.code == -5 }.geometry
                    tap(resized.left + del.x + del.width / 2f, resized.top + del.y + del.height / 2f)
                    await("ordinary Backspace remains a single delete") { text(normal) == "keep" }
                }
            }
            check(resized == initial)
            screenshot("polish-resized")
            val a = layouts.build(lang.layout, resized.width(), resized.height() / rowCount)
                .keys.first { it.spec.code == 'a'.code }.geometry
            tap(resized.left + a.x + a.width / 2f, resized.top + a.y + a.height / 2f)
            await("resized geometry still types the displayed key") { text(normal) == "keepa" }
            report.appendLine("PASS Backspace upward resize applies on release, cycles three modest increases then resets on fourth swipe, without deletion; geometry stays aligned")
            await("accessible B key") { accessibleKey("b") != null }
            check(accessibleKey("b")!!.performAction(AccessibilityNodeInfo.ACTION_CLICK))
            await("accessible key inserts exactly once") { text(normal) == "keepab" }
            check(accessibleKey("Backspace")?.performAction(AccessibilityNodeInfo.ACTION_CLICK) == true)
            await("accessible Backspace deletes exactly one character") { text(normal) == "keepa" }
            report.appendLine("PASS virtual accessibility letter and Backspace actions work without duplicate input")
            prefs.edit().putInt(heightKey, 0).commit()
            restart("")
            check(waitForKeyboard().height() == initial.height()) { "Automatic height was not restored" }
            report.appendLine("PASS automatic height preference restores original geometry")
        } finally {
            val edit = prefs.edit()
            if (oldHeight == null) edit.remove(heightKey) else edit.putInt(heightKey, oldHeight)
            edit.commit()
            restart("")
        }
    }

    /**
     * Unicode TextView cells are not consistently exposed by Android accessibility. Verify the
     * selected Math catalog and tap its first actual tile; prefer matching node identity when
     * geometry agrees, otherwise derive the center from the visible GridView and density policy.
     */
    private fun tapExactPickerGlyph(
        expected: com.ratskey.v2.data.SymbolEntry,
        normal: EditText,
        expectedHost: String,
    ) {
        check(expected.text == "∀" && expected.description.startsWith("U+2200"))
        fun locateGrid(node: AccessibilityNodeInfo): AccessibilityNodeInfo? {
            if (node.className?.toString() == "android.widget.GridView" && node.childCount > 0) {
                val bounds = Rect()
                node.getBoundsInScreen(bounds)
                if (bounds.width() > 0 && bounds.height() > 0) return node
            }
            for (i in 0 until node.childCount)
                node.getChild(i)?.let { locateGrid(it)?.let { return it } }
            return null
        }
        fun grid(): AccessibilityNodeInfo? = uiAutomation.windows.filter {
            it.type == android.view.accessibility.AccessibilityWindowInfo.TYPE_INPUT_METHOD
        }.mapNotNull { it.root }.firstNotNullOfOrNull(::locateGrid)
        await("selected Math catalog loaded") {
            findCandidate("Math")?.isSelected == true && grid() != null && !pickerHas("Loading…")
        }
        // Math selection resets pagination, but explicitly return to the top if an accessibility
        // scroll position was retained. Never infer the first item from an arbitrary child index.
        for (step in 0 until 8) {
            if (grid()?.performAction(AccessibilityNodeInfo.ACTION_SCROLL_BACKWARD) != true) break
            SystemClock.sleep(200)
        }
        val g = grid() ?: error("Visible Unicode grid unavailable")
        val gridBounds = Rect()
        g.getBoundsInScreen(gridBounds)
        val density = targetContext.resources.displayMetrics.density
        fun dp(value: Int) = (value * density).toInt()
        val panelWidth = gridBounds.width() + 2 * dp(com.ratskey.v2.ui.NativeUiTokens.panelPaddingDp)
        val pickerDensity = if (targetContext.getSharedPreferences("keyboard_preferences", 0)
                .getString("picker_density", "compact") == "comfortable")
            com.ratskey.v2.ui.PickerDensity.COMFORTABLE else com.ratskey.v2.ui.PickerDensity.COMPACT
        val metrics = com.ratskey.v2.ui.NativeUiTokens.pickerGrid(
            (panelWidth / density + .5f).toInt(),
            emotes = false,
            density = pickerDensity,
            fontScale = targetContext.resources.configuration.fontScale,
        )
        val cellWidth = (gridBounds.width() - (metrics.columns - 1) * dp(metrics.gapDp)) /
            metrics.columns.toFloat()
        val firstX = gridBounds.left + cellWidth / 2
        val firstY = gridBounds.top + dp(metrics.cellHeightDp) / 2f
        check(gridBounds.contains(firstX.toInt(), firstY.toInt()))
        val children = (0 until g.childCount).mapNotNull { g.getChild(it) }
        val exact = children.firstOrNull { it.text?.toString() == expected.text ||
            it.contentDescription?.toString() == expected.description }
        val exactBounds = Rect()
        exact?.getBoundsInScreen(exactBounds)
        // Only use the identity node's bounds if they agree with the first actual tile; otherwise
        // the visible grid geometry is authoritative for the physical tap.
        val x = if (exactBounds.contains(firstX.toInt(), firstY.toInt())) exactBounds.exactCenterX() else firstX
        val y = if (exactBounds.contains(firstX.toInt(), firstY.toInt())) exactBounds.exactCenterY() else firstY
        report.appendLine("Picker target: ${expected.description}; grid=$gridBounds, columns=${metrics.columns}, " +
            "tap=($x,$y), identityNode=${exact?.text}/${exact?.contentDescription}/$exactBounds; " +
            "first visible children=${children.take(4).map { it.text?.toString() to it.contentDescription?.toString() }}")
        screenshot("exact-unicode-insertion-before")
        tap(x, y)
        try {
            await("Unicode tile inserts the expected scalar") { text(normal) == expectedHost }
        } catch (failure: Throwable) {
            report.appendLine("Dummy host observed after exact catalog tap: '${text(normal)}'")
            screenshot("exact-unicode-insertion-failure")
            throw failure
        }
        screenshot("exact-unicode-insertion-after")
    }

    private fun runPickerAudit(normal: EditText) {
        val preferences = targetContext.getSharedPreferences("emotes", 0)
        val old = preferences.getStringSet("custom", emptySet()).orEmpty().toSet()
        val samples = (0..170).map { "Scroll test %03d".format(it) }.toSet()
        preferences.edit().putStringSet("custom", samples).commit()
        fun click(label: String) {
            await("picker control $label") {
                findCandidate(label)?.performAction(AccessibilityNodeInfo.ACTION_CLICK) == true
            }
        }
        fun grid(): AccessibilityNodeInfo? {
            fun find(node: AccessibilityNodeInfo): AccessibilityNodeInfo? {
                if (node.className?.toString() == "android.widget.GridView") return node
                for (i in 0 until node.childCount) node.getChild(i)?.let { find(it)?.let { return it } }
                return null
            }
            return uiAutomation.windows.mapNotNull { it.root }.firstNotNullOfOrNull(::find)
        }
        fun visibleText(): List<String> {
            val g = grid() ?: return emptyList()
            return (0 until g.childCount).mapNotNull { g.getChild(it)?.text?.toString() }
        }
        fun assertDenseRow(label: String, minimum: Int) {
            val density = targetContext.resources.displayMetrics.density
            val widthDp = targetContext.resources.displayMetrics.widthPixels / density
            val config = targetContext.resources.configuration
            val compact = targetContext.getSharedPreferences("keyboard_preferences", 0)
                .getString("picker_density", "compact") == "compact"
            if (!compact || widthDp !in 380f..430f || config.fontScale > 1.05f) return
            val g = grid() ?: error("Missing $label grid")
            val rows = (0 until g.childCount).mapNotNull { index ->
                g.getChild(index)?.takeIf { it.isVisibleToUser }?.let { node ->
                    Rect().apply { node.getBoundsInScreen(this) }.top
                }
            }.groupingBy { it }.eachCount()
            check((rows.values.maxOrNull() ?: 0) >= minimum) {
                "$label browser did not expose $minimum cells per visible row: $rows"
            }
            report.appendLine("PASS compact $label reference-device density: ${rows.values.maxOrNull()} visible cells per row")
        }
        fun beyondFirstBatch(label: String, later: Set<String>) {
            await("$label grid loads") { grid()?.childCount ?: 0 > 0 }
            check(findCandidate("‹") == null && findCandidate("›") == null)
            repeat(180) {
                if (visibleText().any { it in later }) return
                val g = grid() ?: error("Missing $label grid")
                g.performAction(AccessibilityNodeInfo.ACTION_SCROLL_FORWARD)
                SystemClock.sleep(420)
            }
            error("$label never reached later results; visible: ${visibleText()}")
        }
        try {
            click("☺ Emoji")
            await("emoji catalog") { pickerHas("grinning face") }
            assertDenseRow("Emoji", 7)
            val catalog = com.ratskey.v2.data.SymbolCatalog(targetContext)
            catalog.use {
                val later = it.emojiPage("", null, 144, 144).map { entry -> entry.text }.toSet()
                beyondFirstBatch("Emoji", later)
                report.appendLine("PASS continuously scrolls Emoji beyond 144 entries")
                screenshot("emoji-continuous")
                click("Unicode")
                await("Unicode Math") { findCandidate("Math") != null }
                val math = it.unicodePage("", "block:Mathematical Operators", 144, 144)
                beyondFirstBatch("Unicode", math.map { entry -> entry.text }.toSet())
                report.appendLine("PASS continuously scrolls Unicode beyond 144 entries")
                screenshot("unicode-continuous")
                click("All")
                await("Unicode filter resets to first entries") {
                    val first = it.unicodePage("", "all", 0, 20).flatMap { entry ->
                        val cp = entry.text.codePointAt(0)
                        listOf(entry.text, "U+" + cp.toString(16).uppercase().padStart(4, '0'),
                            "◌" + entry.text)
                    }.toSet()
                    visibleText().any { text -> text in first }
                }
                report.appendLine("PASS Unicode filter resets the continuous grid")
            }
            click("Emotes")
            await("Emotes grid loads") { grid()?.childCount ?: 0 > 0 }
            assertDenseRow("Emotes", 3)
            beyondFirstBatch("Emotes", samples.filter { it >= "Scroll test 145" }.toSet())
            report.appendLine("PASS continuously scrolls Emotes beyond 144 entries")
            screenshot("emotes-continuous")
            check(text(normal).isEmpty())
            report.appendLine("PASS browsing and switching picker tabs never inserts text")
            val g = grid() ?: error("Missing emote grid")
            val later = (0 until g.childCount).mapNotNull { g.getChild(it) }
                .first { it.text?.toString()?.let { value -> value.startsWith("Scroll test ") && value >= "Scroll test 145" } == true }
            val value = later.text.toString()
            val bounds = Rect()
            later.getBoundsInScreen(bounds)
            tap(bounds.exactCenterX(), bounds.exactCenterY())
            await("later emote inserts") { text(normal) == value }
            check(grid() != null) { "Selecting an emote closed the picker" }
            tap(bounds.exactCenterX(), bounds.exactCenterY())
            await("same emote inserts again without closing") { text(normal) == value + value }
            click("Unicode")
            click("Math")
            val firstMath = com.ratskey.v2.data.SymbolCatalog(targetContext).use {
                it.unicodePage("", "block:Mathematical Operators", 0, 1).single()
            }
            check(firstMath.text == "∀")
            tapExactPickerGlyph(firstMath, normal, value + value + "∀")
            report.appendLine("PASS exact Unicode Math tile commits its raw catalog scalar")
            click("×")
            waitForKeyboard()
            report.appendLine("PASS entry beyond original page inserts into host editor")
        } finally {
            preferences.edit().putStringSet("custom", old).commit()
        }
    }

    private fun runFormattingAudit(activity: SetupActivity, normal: EditText) {
        val prefs = targetContext.getSharedPreferences("keyboard_preferences", 0)
        val keys = com.ratskey.v2.ime.FormattingContext.entries.flatMap { context ->
            com.ratskey.v2.ime.FormattingOption.entries.map { option -> option.key(context) } +
                com.ratskey.v2.ime.FieldGesture.entries.filter { it.available(context) }.map { it.key(context) }
        } + com.ratskey.v2.ime.TypingPreferences.RAW_LITERAL_KEY
        val original = keys.associateWith { key -> if (prefs.contains(key)) prefs.getBoolean(key, false) else null }
        val originalType = normal.inputType
        val input = android.text.InputType.TYPE_CLASS_TEXT
        val uri = android.text.InputType.TYPE_TEXT_VARIATION_URI
        val email = android.text.InputType.TYPE_TEXT_VARIATION_EMAIL_ADDRESS
        val password = android.text.InputType.TYPE_TEXT_VARIATION_PASSWORD
        val layouts = LayoutRepository(targetContext)
        val lang = layouts.language("en")
        fun setField(variation: Int, value: String = "") {
            runOnMainSync {
                normal.setText(value)
                normal.setSelection(value.length)
                normal.setRawInputType(input or variation)
                activity.getSystemService(InputMethodManager::class.java).restartInput(normal)
            }
            focus(activity, normal)
        }
        fun point(code: Int): Pair<Float, Float> {
            val board = waitForKeyboard()
            val key = layouts.build(lang.layout, board.width(), board.height() / 4)
                .keys.first { it.spec.code == code }.geometry
            return (board.left + key.x + key.width / 2f) to (board.top + key.y + key.height / 2f)
        }
        fun press(code: Int) {
            val p = point(code)
            tap(p.first, p.second)
        }
        fun swipeCat() {
            val c = point('c'.code)
            val a = point('a'.code)
            val t = point('t'.code)
            val time = SystemClock.uptimeMillis()
            inject(time, time, MotionEvent.ACTION_DOWN, listOf(0 to c))
            SystemClock.sleep(35)
            inject(time, time + 35, MotionEvent.ACTION_POINTER_DOWN or (1 shl MotionEvent.ACTION_POINTER_INDEX_SHIFT), listOf(0 to c, 1 to a))
            SystemClock.sleep(20)
            inject(time, time + 55, MotionEvent.ACTION_MOVE, listOf(0 to midpoint(c, t), 1 to a))
            SystemClock.sleep(25)
            inject(time, time + 80, MotionEvent.ACTION_MOVE, listOf(0 to t, 1 to a))
            SystemClock.sleep(25)
            inject(time, time + 105, MotionEvent.ACTION_POINTER_UP or (1 shl MotionEvent.ACTION_POINTER_INDEX_SHIFT), listOf(0 to t, 1 to a))
            SystemClock.sleep(25)
            inject(time, time + 130, MotionEvent.ACTION_UP, listOf(0 to t))
        }
        fun allNodes(node: AccessibilityNodeInfo): Sequence<AccessibilityNodeInfo> = sequence {
            yield(node)
            for (i in 0 until node.childCount) node.getChild(i)?.let { yieldAll(allNodes(it)) }
        }
        fun nodes() = uiAutomation.windows.asSequence().mapNotNull { it.root }.flatMap { allNodes(it) }
        fun click(label: String) {
            await("settings action $label") {
                nodes().firstOrNull { it.isClickable && (it.text?.toString()?.equals(label, true) == true ||
                    it.contentDescription?.toString() == label) }
                    ?.performAction(AccessibilityNodeInfo.ACTION_CLICK) == true
            }
        }
        fun selectField(title: String) {
            await("field selector $title") {
                val chip = nodes().firstOrNull { it.isClickable && it.isVisibleToUser && it.contentDescription?.toString() == title }
                if (chip != null) chip.performAction(AccessibilityNodeInfo.ACTION_CLICK)
                else {
                    nodes().firstOrNull { it.className?.toString()?.endsWith("HorizontalScrollView") == true && it.isScrollable }
                        ?.performAction(AccessibilityNodeInfo.ACTION_SCROLL_FORWARD)
                    false
                }
            }
            SystemClock.sleep(150)
        }
        fun openWebSettings() {
            openSettingsPage(activity, FieldConfigurationActivity::class.java, "Per text field type configuration")
            await("dedicated field settings page") {
                nodes().any { it.contentDescription?.toString() == "Back to keyboard settings" }
            }
            selectField("Web address fields")
            await("web settings shown") {
                nodes().any { it.text?.toString() == "Space after swiped words" }
            }
        }
        fun toggle(label: String, expected: Boolean) {
            await("toggle $label") {
                nodes().firstOrNull { it.isCheckable && it.text?.toString() == label && it.isChecked != expected }
                    ?.performAction(AccessibilityNodeInfo.ACTION_CLICK) == true
            }
            await("toggle $label value") {
                nodes().any { it.isCheckable && it.text?.toString() == label && it.isChecked == expected }
            }
        }
        fun twoSwipes(expected: String) {
            await("dictionary ready") { findToolbarItem("Copy") != null }
            swipeCat()
            await("first swipe") { text(normal) == "cat" }
            swipeCat()
            await("two swipes '$expected'") { text(normal) == expected }
        }
        try {
            val reset = prefs.edit()
            keys.forEach { reset.remove(it) }
            reset.putBoolean("auto_cap", false).commit()
            setField(uri)
            twoSwipes("catcat")
            openWebSettings()
            toggle("Space after swiped words", true)
            screenshot("web-formatting")
            check(prefs.getBoolean("web_swipe_space", false)) // immediate, before leaving page
            selectField("Password fields")
            await("web formatting hidden on password page") {
                nodes().none { it.isCheckable && it.text?.toString() == "Space after swiped words" }
            }
            await("password has independent punctuation switch but no formatting switches") {
                nodes().any { it.isCheckable && it.text?.toString() == "Period punctuation gesture" } &&
                    nodes().none { it.isCheckable && it.text?.toString() == "Correct typed words" }
            }
            toggle("Period punctuation gesture", false)
            check(!prefs.getBoolean("password_punctuation_gesture", true))
            toggle("Period punctuation gesture", true)
            selectField("Terminal / unclassified fields")
            toggle("Strict literal input", true)
            check(prefs.getBoolean(com.ratskey.v2.ime.TypingPreferences.RAW_LITERAL_KEY, false))
            await("strict mode disables terminal formatting") {
                nodes().any { it.isCheckable && it.text?.toString() == "Correct typed words" && !it.isEnabled }
            }
            screenshot("terminal-field-config")
            toggle("Strict literal input", false)
            await("compatible terminal formatting restored") {
                nodes().any { it.isCheckable && it.text?.toString() == "Correct typed words" && it.isEnabled }
            }
            report.appendLine("PASS dedicated single-field selector settings page; immediate web/password/terminal controls and strict mode gating")
            click("Back to keyboard settings")
            check(prefs.getBoolean("web_swipe_space", false))
            check(!prefs.getBoolean("email_swipe_space", false))
            setField(uri)
            twoSwipes("cat cat")
            val period = point(46)
            val now = SystemClock.uptimeMillis()
            inject(now, now, MotionEvent.ACTION_DOWN, listOf(0 to period))
            SystemClock.sleep(android.view.ViewConfiguration.getLongPressTimeout() + 200L)
            inject(now, SystemClock.uptimeMillis(), MotionEvent.ACTION_UP, listOf(0 to period))
            click(".net")
            await("domain attaches despite swipe spacing") { text(normal) == "cat cat.net" }
            report.appendLine("PASS website swipe-spacing switch persists and domain suffix never adds a gap")

            setField(email)
            twoSwipes("catcat")
            setField(0)
            twoSwipes("cat cat")
            report.appendLine("PASS web, email and normal formatting preferences are independent")

            setField(uri)
            for (c in "a.b") press(c.code)
            await("punctuation spacing independently off") { text(normal) == "a.b" }
            // Changing preferences while this editor is active must be reflected immediately.
            prefs.edit().putBoolean("web_auto_space", true).commit()
            setField(uri)
            for (c in "a.b") press(c.code)
            await("punctuation spacing independently on") { text(normal) == "a. b" }
            prefs.edit().putBoolean("web_auto_space", false).putBoolean("web_double_space_period", true).commit()
            setField(uri)
            for (c in "a  ") press(c.code)
            await("double-space period enabled") { text(normal) == "a. " }
            report.appendLine("PASS punctuation spacing and double-space period remain independently configurable")

            prefs.edit().putBoolean("web_auto_cap", true).putBoolean("web_auto_correct", true).commit()
            setField(uri)
            press('a'.code)
            await("web automatic capitalization enabled") { text(normal).equals("A") }
            prefs.edit().putBoolean("web_auto_cap", false).commit()
            setField(uri)
            for (c in "teh ") press(c.code)
            await("web typed correction candidates enabled") { findCandidate("teg") != null }
            report.appendLine("PASS optional address capitalization and typed correction")

            prefs.edit().putBoolean("auto_cap", true).putBoolean("auto_space", true)
                .putBoolean("auto_correct", true).putBoolean("double_space_period", true).commit()
            setField(password)
            for (c in "a  b.c") press(c.code)
            await("password ignores all formatting toggles") { text(normal) == "a  b.c" }
            report.appendLine("PASS genuine password ignores every formatting override")

            prefs.edit().putBoolean("auto_cap", false).putBoolean("auto_space", false)
                .putBoolean("swipe_space", false).commit()
            setField(0)
            twoSwipes("catcat")
            report.appendLine("PASS normal text swipe-spacing toggle can be disabled")
        } finally {
            val restore = prefs.edit()
            original.forEach { (key, value) -> if (value == null) restore.remove(key) else restore.putBoolean(key, value) }
            restore.commit()
            runOnMainSync {
                normal.setText("")
                normal.setRawInputType(originalType)
                activity.getSystemService(InputMethodManager::class.java).restartInput(normal)
            }
        }
    }

    private fun runFieldAudit(activity: SetupActivity, normal: EditText) {
        val input = android.text.InputType.TYPE_CLASS_TEXT
        val originalType = normal.inputType
        val prefs = targetContext.getSharedPreferences("keyboard_preferences", 0)
        val punctuationKey = com.ratskey.v2.ime.FieldGesture.PUNCTUATION.key(com.ratskey.v2.ime.FormattingContext.PASSWORD)
        val originalPunctuation = prefs.all[punctuationKey] as? Boolean
        fun setField(variation: Int) {
            runOnMainSync {
                normal.setText("")
                normal.setRawInputType(input or variation)
                activity.getSystemService(InputMethodManager::class.java).restartInput(normal)
            }
            SystemClock.sleep(600)
        }
        val layouts = LayoutRepository(targetContext)
        val lang = layouts.language("en")
        fun point(code: Int): Pair<Float, Float> {
            val board = waitForKeyboard()
            val layout = layouts.build(lang.layout, board.width(), board.height() / 4)
            val key = layout.keys.first { it.spec.code == code }.geometry
            return (board.left + key.x + key.width / 2f) to (board.top + key.y + key.height / 2f)
        }
        fun press(code: Int) {
            val p = point(code)
            tap(p.first, p.second)
        }
        fun holdPeriod() {
            val p = point(46)
            val time = SystemClock.uptimeMillis()
            inject(time, time, MotionEvent.ACTION_DOWN, listOf(0 to p))
            SystemClock.sleep(android.view.ViewConfiguration.getLongPressTimeout() + 200L)
            inject(time, SystemClock.uptimeMillis(), MotionEvent.ACTION_UP, listOf(0 to p))
            SystemClock.sleep(150)
        }
        fun swipeCat() {
            val c = point('c'.code)
            val a = point('a'.code)
            val t = point('t'.code)
            val time = SystemClock.uptimeMillis()
            inject(time, time, MotionEvent.ACTION_DOWN, listOf(0 to c))
            SystemClock.sleep(35)
            inject(time, time + 35, MotionEvent.ACTION_POINTER_DOWN or (1 shl MotionEvent.ACTION_POINTER_INDEX_SHIFT), listOf(0 to c, 1 to a))
            SystemClock.sleep(20)
            inject(time, time + 55, MotionEvent.ACTION_MOVE, listOf(0 to midpoint(c, t), 1 to a))
            SystemClock.sleep(25)
            inject(time, time + 80, MotionEvent.ACTION_MOVE, listOf(0 to t, 1 to a))
            SystemClock.sleep(25)
            inject(time, time + 105, MotionEvent.ACTION_POINTER_UP or (1 shl MotionEvent.ACTION_POINTER_INDEX_SHIFT), listOf(0 to t, 1 to a))
            SystemClock.sleep(25)
            inject(time, time + 130, MotionEvent.ACTION_UP, listOf(0 to t))
        }
        fun setText(value: String) {
            runOnMainSync {
                normal.setText(value)
                normal.setSelection(value.length)
            }
            SystemClock.sleep(250)
        }
        fun flick(code: Int, hold: Boolean = false) {
            val from = point(code)
            val to = (from.first - 150f) to from.second
            val down = SystemClock.uptimeMillis()
            inject(down, down, MotionEvent.ACTION_DOWN, listOf(0 to from))
            SystemClock.sleep(if (hold) 650L else 25L)
            inject(down, SystemClock.uptimeMillis(), MotionEvent.ACTION_MOVE, listOf(0 to to))
            SystemClock.sleep(35)
            inject(down, SystemClock.uptimeMillis(), MotionEvent.ACTION_UP, listOf(0 to to))
        }
        fun popupOption(label: String): AccessibilityNodeInfo? =
            uiAutomation.windows.asSequence().mapNotNull { it.root }
                .flatMap { it.findAccessibilityNodeInfosByText(label).asSequence() }
                .firstOrNull { it.text?.toString() == label && it.isClickable }
        fun chooseDomain(suffix: String) {
            holdPeriod()
            await("domain list") {
                listOf(".com", ".org", ".net", ".co.uk", ".dev", ".io").all { popupOption(it) != null }
            }
            screenshot("domain-picker")
            await("choose domain $suffix") {
                popupOption(suffix)?.performAction(AccessibilityNodeInfo.ACTION_CLICK) == true
            }
        }
        try {
            setField(android.text.InputType.TYPE_TEXT_FLAG_NO_SUGGESTIONS)
            waitForKeyboard()
            try {
                await("recognition ready in no-suggestions field") { findToolbarItem("☺ Emoji") != null }
            } catch (failure: Throwable) {
                screenshot("field-audit-readiness")
                throw failure
            }
            swipeCat()
            await("no-suggestions field recognizes cat") { text(normal) == "cat" }
            await("no-suggestions swipe alternatives") { findCandidate("cat") != null }
            report.appendLine("PASS no-suggestions text retains two-finger recognition and swipe alternatives")
            runOnMainSync { normal.setText("") }
            SystemClock.sleep(250)
            for (c in "teh ") press(c.code)
            await("no-suggestions field does not correct taps") { text(normal) == "teh " }
            check(findToolbarItem("Copy") != null)
            report.appendLine("PASS no-suggestions manual typing does not autocorrect or show typed candidates")
            setText("keep cat")
            flick(-5)
            await("no-suggestions swiping backspace") { text(normal) == "keep " }
            setText("")
            flick(46, hold = true)
            await("no-suggestions punctuation wheel") { text(normal) == "," }
            report.appendLine("PASS no-suggestions field retains word-delete and punctuation gestures")
            for (variation in listOf(android.text.InputType.TYPE_TEXT_VARIATION_URI,
                android.text.InputType.TYPE_TEXT_VARIATION_URI or android.text.InputType.TYPE_TEXT_FLAG_NO_SUGGESTIONS,
                android.text.InputType.TYPE_TEXT_VARIATION_EMAIL_ADDRESS,
                android.text.InputType.TYPE_TEXT_VARIATION_WEB_EMAIL_ADDRESS)) {
                setField(variation)
                await("address toolbar and dictionary ready") { findToolbarItem("Copy") != null }
                swipeCat()
                await("address swipe recognizes cat") { text(normal) == "cat" }
                setText("keep cat")
                flick(-5)
                await("address word-delete") { text(normal) == "keep " }
                setText("")
                if (variation and android.text.InputType.TYPE_MASK_VARIATION == android.text.InputType.TYPE_TEXT_VARIATION_URI) {
                    swipeCat()
                    await("URL swipe before suffix") { text(normal) == "cat" }
                    chooseDomain(".co.uk")
                    await("domain attaches to recognized word without space") { text(normal) == "cat.co.uk" }
                    setText("example")
                    chooseDomain(".dev")
                    await("alternate domain inserts") { text(normal) == "example.dev" }
                    press(46)
                    await("URL tap period") { text(normal) == "example.dev." }
                } else {
                    flick(46, hold = true)
                    await("email punctuation wheel") { text(normal) == "," }
                    check(popupOption(".com") == null)
                    setText("")
                    for (c in "teh ") press(c.code)
                    await("email manual typing is not corrected") { text(normal) == "teh " }
                }
            }
            report.appendLine("PASS URI, email and web-email retain swipes and word-delete; email uses punctuation wheel")
            report.appendLine("PASS URL domain chooser lists common endings and appends selected suffix without spacing")
            prefs.edit().putBoolean(punctuationKey, true).commit()
            setField(android.text.InputType.TYPE_TEXT_VARIATION_PASSWORD)
            await("password toolbar") { findToolbarItem("Paste") != null && findCandidate("Copy") == null }
            press('a'.code)
            holdPeriod()
            await("password period remains literal") { text(normal) == "a." }
            press(32)
            press(32)
            await("password spaces remain literal") { text(normal) == "a.  " }
            setText("abcd")
            flick(-5)
            await("password only deletes a character") { text(normal) == "abc" }
            check(popupOption(".com") == null)
            report.appendLine("PASS true password remains literal, no word-delete, domain shortcut or copy")
            setText("")
            flick(46, hold = true)
            await("password punctuation chooses literal comma") { text(normal) == "," }
            prefs.edit().putBoolean(punctuationKey, false).commit()
            setText("")
            flick(46, hold = true)
            await("disabled password punctuation falls back to literal period") { text(normal) == "." }
            report.appendLine("PASS password period hold-and-swipe is independently configurable; no word-formatting changes")
            prefs.edit().putBoolean(punctuationKey, true).commit()
            setField(android.text.InputType.TYPE_TEXT_VARIATION_NORMAL)
            await("normal toolbar") { findToolbarItem("☺ Emoji") != null }
            swipeCat()
            await("normal recognition restored") { text(normal) == "cat" && findCandidate("cat") != null }
            runOnMainSync { normal.setText("") }
            SystemClock.sleep(300)
            val period = point(46)
            val time = SystemClock.uptimeMillis()
            inject(time, time, MotionEvent.ACTION_DOWN, listOf(0 to period))
            SystemClock.sleep(android.view.ViewConfiguration.getLongPressTimeout() + 200L)
            val left = (period.first - 100f) to period.second
            inject(time, SystemClock.uptimeMillis(), MotionEvent.ACTION_MOVE, listOf(0 to left))
            SystemClock.sleep(100)
            inject(time, SystemClock.uptimeMillis(), MotionEvent.ACTION_UP, listOf(0 to left))
            await("ordinary punctuation wheel chooses comma") { text(normal) == "," }
            report.appendLine("PASS ordinary text restores recognition, suggestions and punctuation wheel after password")
        } finally {
            val restore = prefs.edit()
            if (originalPunctuation == null) restore.remove(punctuationKey)
            else restore.putBoolean(punctuationKey, originalPunctuation)
            restore.commit()
            runOnMainSync {
                normal.setText("")
                normal.setRawInputType(originalType)
                activity.getSystemService(InputMethodManager::class.java).restartInput(normal)
            }
        }
    }

    private fun runLayoutPreferenceAudit() {
        val prefs = targetContext.getSharedPreferences("layout_preference_audit", 0)
        prefs.edit().clear().putString("layout", "dvorak").commit()
        try {
            val layouts = LayoutRepository(targetContext)
            val selection = com.ratskey.v2.layout.KeyboardSelection(prefs, layouts)
            check(selection.current().layout == "default")
            selection.selectLayout("dvorak")
            selection.selectLanguage(layouts.language("fr"))
            check(selection.current().layout == "default")
            check(layouts.names(selection.current().language, selection.current().layout).first == "kbd_azerty_fr")
            selection.selectLayout("qwertz")
            selection.selectLanguage(layouts.language("de"))
            check(selection.current().layout == "default")
            check(layouts.names(selection.current().language, selection.current().layout).first == "kbd_qwertz_de")
            selection.selectLanguage(layouts.language("ar"))
            selection.selectLayout("dvorak")
            check(selection.current().layout == "default")
            selection.selectLanguage(layouts.language("en"))
            val reopened = com.ratskey.v2.layout.KeyboardSelection(prefs, layouts)
            check(reopened.current().layout == "dvorak")
            reopened.selectLanguage(layouts.language("fr"))
            check(reopened.current().layout == "qwertz")
            report.appendLine("PASS native first-use layout and independent remembered language preferences")
            val alternate = layouts.build("kbd_alt", 400, 60).keys
            check(alternate.none { it.spec.code == -200 })
            check(alternate.first { it.spec.code == 32 }.spec.width == .4)
            report.appendLine("PASS unused microphone removed and spacebar expanded")
        } finally {
            prefs.edit().clear().commit()
        }
    }

    private fun runKeyLabelAudit() {
        val prefs = targetContext.getSharedPreferences("keyboard_preferences", 0)
        val original = com.ratskey.v2.ui.KeyboardTypography.read(prefs)
        val migration = targetContext.getSharedPreferences("font_migration_audit", 0)
        migration.edit().clear().putInt("font_key", 24).commit()
        try {
            check(com.ratskey.v2.ui.KeyboardTypography.read(migration).keySp == 48)
            original.copy(keySp = 36).write(migration)
            check(com.ratskey.v2.ui.KeyboardTypography.read(migration).keySp == 36)
            report.appendLine("PASS old key font selection doubles once and new selection persists")
        } finally {
            migration.edit().clear().commit()
        }
        try {
            original.copy(keySp = 21).write(prefs)
            val before = waitForKeyboard()
            SystemClock.sleep(250)
            screenshot("key-labels-21sp")
            original.copy(keySp = 42).write(prefs)
            val after = waitForKeyboard()
            SystemClock.sleep(250)
            screenshot("key-labels-42sp")
            check(before == after) { "Key font size changed keyboard dimensions: $before vs $after" }
            report.appendLine("PASS doubled key label size leaves keyboard bounds unchanged")
            // The toolbar audit that follows exercises Shift states and typing at the new size.
        } finally {
            original.write(prefs)
        }
    }

    private fun runTypographyAudit(activity: SetupActivity) {
        val prefs = targetContext.getSharedPreferences("keyboard_preferences", 0)
        val original = com.ratskey.v2.ui.KeyboardTypography.read(prefs)
        fun nodes(): Sequence<AccessibilityNodeInfo> {
            fun walk(node: AccessibilityNodeInfo): Sequence<AccessibilityNodeInfo> = sequence {
                yield(node)
                for (i in 0 until node.childCount) node.getChild(i)?.let { yieldAll(walk(it)) }
            }
            return uiAutomation.windows.asSequence().mapNotNull { it.root }.flatMap { walk(it) }
        }
        val appearancePage = openSettingsPage(activity, SettingsCategoryActivity::class.java, "Appearance")
        try {
            runOnMainSync {
                fun find(view: android.view.View): android.widget.Button? {
                    if (view is android.widget.Button && view.text.startsWith("Keyboard text size")) return view
                    if (view is android.view.ViewGroup) for (i in 0 until view.childCount) {
                        find(view.getChildAt(i))?.let { return it }
                    }
                    return null
                }
                check(find(appearancePage.window.decorView)?.performClick() == true)
            }
            await("key size slider") {
                nodes().firstOrNull { it.contentDescription?.toString() == "Key labels" }
                    ?.performAction(
                        AccessibilityNodeInfo.AccessibilityAction.ACTION_SET_PROGRESS.id,
                        Bundle().apply {
                            putFloat(AccessibilityNodeInfo.ACTION_ARGUMENT_PROGRESS_VALUE, 34f)
                        },
                    ) == true
            }
            SystemClock.sleep(200)
            screenshot("typography")
            await("apply text sizes") {
                nodes().firstOrNull { it.isClickable && it.text?.toString()?.equals("Apply", true) == true }
                    ?.performAction(AccessibilityNodeInfo.ACTION_CLICK) == true
            }
            await("saved typography") { com.ratskey.v2.ui.KeyboardTypography.read(prefs).keySp == 48 }
            report.appendLine("PASS typography dialog adjusts and saves key text size")
        } finally {
            original.write(prefs)
            runOnMainSync { appearancePage.finish() }
            waitForIdleSync()
        }
    }

    /** Live Android visibility/chooser behavior, not a claim about OEM navigation icon presence. */
    private fun runNativeImeAudit() {
        val prefs = targetContext.getSharedPreferences("keyboard_preferences", 0)
        val key = com.ratskey.v2.ui.KeyboardDisplayBar.SYSTEM_CONTROLS_KEY
        val old = prefs.all[key] as? Boolean
        prefs.edit().putBoolean(key, true).commit()
        val activity = startActivitySync(Intent(targetContext, SetupActivity::class.java)
            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)) as SetupActivity
        val normal = activity.findViewById<EditText>(android.R.id.input)
        val password = activity.findViewById<EditText>(android.R.id.edit)
        var webView: android.webkit.WebView? = null
        fun tapEditor(view: android.view.View) {
            if (view is EditText && (view.id == android.R.id.input || view.id == android.R.id.edit)) {
                runOnMainSync { activity.showTestEditor(view) }
                waitForIdleSync()
            }
            val bounds = Rect()
            var previous = Rect()
            var stable = 0
            await("visible native editor ${view.id}") {
                var visible = false
                runOnMainSync {
                    view.requestRectangleOnScreen(Rect(0, 0, view.width, view.height), true)
                    visible = activity.hasWindowFocus() && view.isShown && view.height > 0 &&
                        view.getGlobalVisibleRect(bounds) && bounds.height() >= minOf(view.height,
                            (40 * view.resources.displayMetrics.density).toInt())
                }
                if (visible && previous == bounds) stable++ else stable = 0
                previous = Rect(bounds)
                visible && stable >= 2
            }
            tap(bounds.exactCenterX(), bounds.exactCenterY())
        }
        fun imeVisible(): Boolean = uiAutomation.windows.any { window ->
            window.type == android.view.accessibility.AccessibilityWindowInfo.TYPE_INPUT_METHOD &&
                window.root?.let(::findKeyboard) != null
        }
        fun systemControl(label: String) {
            await("system control $label reachable") { findToolbarItem(label) != null }
            val control = checkNotNull(findToolbarItem(label))
            val bounds = Rect()
            control.getBoundsInScreen(bounds)
            tap(bounds.exactCenterX(), bounds.exactCenterY())
        }
        fun hide() {
            systemControl("Hide keyboard")
            await("Android hides IME after requestHideSelf") { !imeVisible() }
        }
        fun pickerVisible(): Boolean = uiAutomation.windows.any { window ->
            val root = window.root ?: return@any false
            root.packageName?.toString() != targetContext.packageName &&
                (root.findAccessibilityNodeInfosByText("Change keyboard").isNotEmpty() ||
                    root.findAccessibilityNodeInfosByText("Select input method").isNotEmpty() ||
                    root.findAccessibilityNodeInfosByText("RatsKey V2 Engine").isNotEmpty())
        }
        fun back() {
            val time = SystemClock.uptimeMillis()
            uiAutomation.injectInputEvent(android.view.KeyEvent(time, time,
                android.view.KeyEvent.ACTION_DOWN, android.view.KeyEvent.KEYCODE_BACK, 0), true)
            uiAutomation.injectInputEvent(android.view.KeyEvent(time, SystemClock.uptimeMillis(),
                android.view.KeyEvent.ACTION_UP, android.view.KeyEvent.KEYCODE_BACK, 0), true)
        }
        try {
            SystemClock.sleep(500)
            tapEditor(normal)
            waitForKeyboard()
            await("switch/hide toolbar page") {
                findToolbarItem("Hide keyboard") != null && findCandidate("Select keyboard") != null
            }
            screenshot("native-ime-controls")
            report.appendLine("PASS user tap opens real native text IME; optional system controls reachable")
            systemControl("Select keyboard")
            await("platform input-method picker") { pickerVisible() }
            screenshot("native-ime-platform-picker")
            back()
            await("platform input-method picker dismissed") { !pickerVisible() }
            report.appendLine("PASS toolbar select action opens Android's own input-method picker")
            if (!imeVisible()) tapEditor(normal)
            waitForKeyboard()
            hide()
            tapEditor(normal)
            waitForKeyboard()
            report.appendLine("PASS toolbar hide action hides native IME; tapping native editor restores it")

            // Disable while on the last page, then check the existing settings page is retained.
            await("system page before disabling") { findToolbarItem("Hide keyboard") != null }
            prefs.edit().putBoolean(key, false).commit()
            await("system page removed") {
                findCandidate("Hide keyboard") == null && findCandidate("Settings") != null
            }
            prefs.edit().putBoolean(key, true).commit()
            await("system page restored") { findToolbarItem("Hide keyboard") != null }
            report.appendLine("PASS system controls page can be disabled without removing original settings page")

            val board = waitForKeyboard()
            val layouts = LayoutRepository(targetContext)
            val layout = layouts.build(layouts.language("en").layout, board.width(), board.height() / 4)
            val unknown = "zzqxxnative"
            unknown.forEach { char ->
                val geometry = layout.keys.first { it.spec.code == char.code }.geometry
                tap(board.left + geometry.x + geometry.width / 2f,
                    board.top + geometry.y + geometry.height / 2f)
            }
            await("unknown-word candidate overrides system controls page") {
                text(normal).lowercase() == unknown && findCandidate("+ ${text(normal)}") != null &&
                    toolbarNode() == null && findCandidate("Hide keyboard") == null
            }
            runOnMainSync { normal.setText("") }
            await("system controls page restored after candidates") { findToolbarItem("Hide keyboard") != null }
            report.appendLine("PASS candidates retain priority over system controls and restore the idle page")

            tapEditor(password)
            waitForKeyboard()
            await("password system controls") { findToolbarItem("Hide keyboard") != null }
            check(findCandidate("Copy") == null)
            hide()
            tapEditor(password)
            waitForKeyboard()
            report.appendLine("PASS password editor can hide and restore IME without exposing copy or prediction")

            // Local HTML fixture only; no external website, account or network request.
            val loaded = java.util.concurrent.atomic.AtomicBoolean(false)
            runOnMainSync {
                webView = android.webkit.WebView(activity).apply {
                    settings.javaScriptEnabled = false
                    webViewClient = object : android.webkit.WebViewClient() {
                        override fun onPageFinished(view: android.webkit.WebView?, url: String?) {
                            loaded.set(true)
                        }
                    }
                    // Replace the test dashboard rather than stacking another focusable
                    // window-sized child over it; this fixture represents an unrelated host.
                    activity.setContentView(this, android.widget.FrameLayout.LayoutParams(-1, -1))
                    loadDataWithBaseURL(null, "<!doctype html><html><head>" +
                        "<meta name='viewport' content='width=device-width, initial-scale=1'>" +
                        "</head><body><label for='secret'>Dummy web password</label>" +
                        "<input id='secret' aria-label='Dummy web password' type='password' " +
                        "style='display:block;font-size:22px;width:80%;height:50px'></body></html>",
                        "text/html", "utf-8", null)
                }
            }
            await("local WebView loaded") { loaded.get() }
            fun findPassword(node: AccessibilityNodeInfo, insideWeb: Boolean = false): AccessibilityNodeInfo? {
                val web = insideWeb || node.className?.toString() == "android.webkit.WebView"
                if (web && node.isPassword && node.className?.toString() == "android.widget.EditText") return node
                for (i in 0 until node.childCount) {
                    node.getChild(i)?.let { findPassword(it, web)?.let { found -> return found } }
                }
                return null
            }
            fun webPassword(): AccessibilityNodeInfo? = uiAutomation.windows.asSequence()
                .filter { it.type == android.view.accessibility.AccessibilityWindowInfo.TYPE_APPLICATION }
                .mapNotNull { it.root?.let { node -> findPassword(node) } }.firstOrNull()
            fun stableWebEditorBounds(label: String, find: () -> AccessibilityNodeInfo?): Rect {
                var previous: Rect? = null
                var stable = 0
                val result = Rect()
                await(label) {
                    val node = find()
                    if (node == null || !node.isVisibleToUser) {
                        stable = 0
                        return@await false
                    }
                    node.getBoundsInScreen(result)
                    if (result.isEmpty) {
                        stable = 0
                        return@await false
                    }
                    // Window removal precedes completion of the resize animation. A
                    // correct physical tap needs refreshed, settled editor bounds.
                    if (previous == result) stable++ else stable = 0
                    previous = Rect(result)
                    stable >= 4
                }
                return result
            }
            fun tapWebPassword() {
                val r = stableWebEditorBounds("WebView password node", ::webPassword)
                tap(r.exactCenterX(), r.exactCenterY())
            }
            // First hide any native IME so the WebView user tap is what opens it.
            if (imeVisible()) hide()
            tapWebPassword()
            waitForKeyboard()
            await("WebView password system controls") { findToolbarItem("Hide keyboard") != null }
            hide()
            tapWebPassword()
            waitForKeyboard()
            check(findCandidate("Copy") == null)
            report.appendLine("PASS local WebView password user tap opens IME and hide/re-tap restores it")

            hide()
            loaded.set(false)
            runOnMainSync {
                val web = checkNotNull(webView)
                web.settings.javaScriptEnabled = true
                web.loadDataWithBaseURL(null, "<!doctype html><html><head>" +
                    "<meta name='viewport' content='width=device-width, initial-scale=1'>" +
                    "<script>function submitLocal(){let q=document.getElementById('query');" +
                    "document.getElementById('result').textContent='Result: '+q.value;q.blur();q.value='';}</script>" +
                    "</head><body><form onsubmit=\"event.preventDefault();submitLocal();\">" +
                    "<label for='query'>Local search</label><input id='query' type='search' enterkeyhint='search' " +
                    "onkeydown=\"if(event.key==='Enter'){event.preventDefault();submitLocal();}\" " +
                    "style='display:block;font-size:22px;width:80%;height:50px'>" +
                    "<button type='submit'>Submit</button></form><p id='result'></p></body></html>",
                    "text/html", "utf-8", null)
            }
            await("local search WebView loaded") { loaded.get() }
            fun searchNode(node: AccessibilityNodeInfo, insideWeb: Boolean = false): AccessibilityNodeInfo? {
                val web = insideWeb || node.className?.toString() == "android.webkit.WebView"
                if (web && !node.isPassword && node.className?.toString() == "android.widget.EditText") return node
                for (i in 0 until node.childCount) {
                    node.getChild(i)?.let { searchNode(it, web)?.let { found -> return found } }
                }
                return null
            }
            fun webSearch(): AccessibilityNodeInfo? = uiAutomation.windows.asSequence()
                .filter { it.type == android.view.accessibility.AccessibilityWindowInfo.TYPE_APPLICATION }
                .mapNotNull { it.root?.let { node -> searchNode(node) } }.firstOrNull()
            fun localValue(id: String): String {
                val value = java.util.concurrent.atomic.AtomicReference<String>()
                runOnMainSync {
                    checkNotNull(webView).evaluateJavascript(
                        "document.getElementById('$id')." + if (id == "query") "value" else "textContent"
                    ) { result -> value.set(result) }
                }
                await("local fixture read $id") { value.get() != null }
                return value.get().removeSurrounding("\"")
            }
            fun submitQuery(query: String) {
                val r = stableWebEditorBounds("local search input available", ::webSearch)
                tap(r.exactCenterX(), r.exactCenterY())
                val kb = waitForKeyboard()
                val searchLayout = layouts.build(layouts.language("en").layout, kb.width(), kb.height() / 4)
                fun press(code: Int) {
                    val g = searchLayout.keys.first { it.spec.code == code }.geometry
                    tap(kb.left + g.x + g.width / 2f, kb.top + g.y + g.height / 2f)
                }
                query.forEach { press(it.code) }
                try {
                    await("local input receives $query") { localValue("query").equals(query, ignoreCase = true) }
                    press(10)
                    await("local search result for $query") { localValue("result").equals("Result: $query", ignoreCase = true) }
                    await("IME hidden after local search") { !imeVisible() }
                } catch (error: Throwable) {
                    report.appendLine("Local fixture input='${localValue("query")}', result='${localValue("result")}'")
                    screenshot("local-search-failure")
                    throw error
                }
            }
            submitQuery("cat")
            submitQuery("dog")
            report.appendLine("PASS repeated local WebView search actions hide and reacquire input twice in the same app")
        } finally {
            runOnMainSync {
                webView?.let {
                    (it.parent as? android.view.ViewGroup)?.removeView(it)
                    it.destroy()
                }
                activity.finish()
            }
            val restore = prefs.edit()
            if (old == null) restore.remove(key) else restore.putBoolean(key, old)
            restore.commit()
        }
    }

    private fun runToolbarAudit(normal: EditText) {
        val board = waitForKeyboard()
        await("idle toolbar") {
            listOf("☺ Emoji", "Copy", "Paste").all { findCandidate(it) != null } && findCandidate("☰") == null
        }
        screenshot("idle-toolbar")
        report.appendLine("PASS separate idle emoji, copy, paste and no floating-menu affordance")
        fun swipeToolbar(left: Boolean) {
            val rect = Rect()
            checkNotNull(toolbarNode()).getBoundsInScreen(rect)
            val from = (if (left) rect.right - rect.width() * .12f else rect.left + rect.width() * .12f) to rect.centerY().toFloat()
            val to = (if (left) rect.left + rect.width() * .12f else rect.right - rect.width() * .12f) to rect.centerY().toFloat()
            val down = SystemClock.uptimeMillis()
            inject(down, down, MotionEvent.ACTION_DOWN, listOf(0 to from))
            for (step in 1..5) {
                SystemClock.sleep(25)
                inject(down, SystemClock.uptimeMillis(), MotionEvent.ACTION_MOVE, listOf(0 to (from.first + (to.first - from.first) * step / 5f to from.second)))
            }
            inject(down, SystemClock.uptimeMillis(), MotionEvent.ACTION_UP, listOf(0 to to))
        }
        val beforeToolbar = text(normal)
        swipeToolbar(true)
        await("toolbar symbol page") { findCandidate("Unicode") != null && findCandidate("Emotes") != null }
        screenshot("toolbar-symbol-page")
        swipeToolbar(true)
        await("toolbar settings page") { findCandidate("Language") != null && findCandidate("Layout") != null && findCandidate("Settings") != null }
        screenshot("toolbar-settings-page")
        swipeToolbar(false)
        await("toolbar symbol page restored") { findCandidate("Unicode") != null }
        swipeToolbar(false)
        await("toolbar first page restored") { findCandidate("☺ Emoji") != null }
        check(text(normal) == beforeToolbar)
        report.appendLine("PASS horizontal idle toolbar swipes paginate without activating tools or changing host text")
        val layouts = LayoutRepository(targetContext)
        val layout = layouts.build(layouts.language("en").layout, board.width(), board.height() / 4)
        fun hit(code: Int) {
            val key = layout.keys.first { it.spec.code == code }.geometry
            tap(board.left + key.x + key.width / 2f, board.top + key.y + key.height / 2f)
        }
        fun shiftState(value: String) = uiAutomation.windows
            .filter { it.type == android.view.accessibility.AccessibilityWindowInfo.TYPE_INPUT_METHOD }
            .mapNotNull { it.root }
            .any { findKeyboard(it)?.stateDescription?.toString() == value }
        await("lowercase shift") { shiftState("Lowercase") }
        SystemClock.sleep(200)
        screenshot("shift-off")
        hit(-1)
        await("single shift") { shiftState("Shift on") }
        SystemClock.sleep(200)
        screenshot("shift-once")
        hit('a'.code)
        await("single capital consumed") { text(normal) == "A" && shiftState("Lowercase") }
        runOnMainSync { normal.setText("") }
        SystemClock.sleep(450)
        // Send the whole double tap without waiting on emulator rendering between taps.
        // Production's 350 ms window is unchanged.
        val shiftKey = layout.keys.first { it.spec.code == -1 }.geometry
        val shiftPoint = (board.left + shiftKey.x + shiftKey.width / 2f) to
            (board.top + shiftKey.y + shiftKey.height / 2f)
        repeat(2) {
            val time = SystemClock.uptimeMillis()
            inject(time, time, MotionEvent.ACTION_DOWN, listOf(0 to shiftPoint), sync = false)
            SystemClock.sleep(20)
            inject(time, SystemClock.uptimeMillis(), MotionEvent.ACTION_UP, listOf(0 to shiftPoint), sync = false)
            SystemClock.sleep(25)
        }
        await("caps lock") { shiftState("Caps lock on") }
        SystemClock.sleep(200)
        screenshot("shift-locked")
        hit('a'.code)
        hit('b'.code)
        await("persistent caps lock") { text(normal) == "AB" && shiftState("Caps lock on") }
        hit(-1)
        await("caps lock off") { shiftState("Lowercase") }
        runOnMainSync { normal.setText("") }
        SystemClock.sleep(450)
        report.appendLine("PASS lowercase, single shift, persistent caps lock and unlock")
    }

    private fun runLiveLanguageAudit(normal: EditText) {
        val settings = targetContext.getSharedPreferences("keyboard_preferences", 0)
        val layouts = LayoutRepository(targetContext)
        val lang = layouts.language("en")
        val sharedSelection = com.ratskey.v2.layout.KeyboardSelection(settings, layouts)
        fun setEditor(value: String) {
            runOnMainSync {
                normal.setText(value)
                normal.setSelection(value.length)
            }
            SystemClock.sleep(250)
        }
        fun choosePopup(label: String) {
            await("popup choice $label") {
                uiAutomation.windows
                    .asSequence()
                    .mapNotNull { it.root }
                    .flatMap { it.findAccessibilityNodeInfosByText(label).asSequence() }
                    .firstOrNull { it.text?.toString() == label && it.isClickable }
                    ?.performAction(AccessibilityNodeInfo.ACTION_CLICK) == true
            }
        }
        fun menuChoice(label: String) {
            await("toolbar option $label") { findToolbarItem(label) != null }
            check(findToolbarItem(label)?.performAction(AccessibilityNodeInfo.ACTION_CLICK) == true)
        }
        var activeLanguage = lang
        for ((code, word) in LanguageAudit.fixtures.filterKeys { it != "en" }) {
            setEditor("")
            val requested = layouts.language(code)
            menuChoice("Language · ${activeLanguage.name}")
            choosePopup(requested.name)
            await("selected ${requested.name}") { sharedSelection.current().language.code == code }
            runOnMainSync { sharedSelection.selectLayout("default") }
            await("dictionary ready for ${requested.name}") { findToolbarItem("☺ Emoji") != null }
            val board = waitForKeyboard()
            val display =
                layouts.build(
                    requested.layout,
                    board.width(),
                    board.height() / layouts.rowCount(requested.layout),
                )
            fun position(c: Char): Pair<Float, Float> {
                val key = display.keys.first { it.spec.code == c.code }.geometry
                return (board.left + key.x + key.width / 2f) to
                    (board.top + key.y + key.height / 2f)
            }
            val left = word.filterIndexed { i, _ -> i % 2 == 0 }.map(::position)
            val right = word.filterIndexed { i, _ -> i % 2 == 1 }.map(::position)
            fun at(path: List<Pair<Float, Float>>, i: Int) = path[i.coerceAtMost(path.lastIndex)]
            val start = SystemClock.uptimeMillis()
            inject(start, start, MotionEvent.ACTION_DOWN, listOf(0 to left.first()))
            SystemClock.sleep(25)
            inject(
                start,
                SystemClock.uptimeMillis(),
                MotionEvent.ACTION_POINTER_DOWN or (1 shl MotionEvent.ACTION_POINTER_INDEX_SHIFT),
                listOf(0 to left.first(), 1 to right.first()),
            )
            for (i in 1 until maxOf(left.size, right.size)) {
                fun lerp(p: Pair<Float, Float>, q: Pair<Float, Float>, f: Float) =
                    (p.first + (q.first - p.first) * f) to (p.second + (q.second - p.second) * f)
                val a = at(left, i - 1)
                val b = at(left, i)
                val c = at(right, i - 1)
                val d = at(right, i)
                val distance =
                    maxOf(
                        kotlin.math.hypot(b.first - a.first, b.second - a.second),
                        kotlin.math.hypot(d.first - c.first, d.second - c.second),
                    )
                val steps = kotlin.math.ceil(distance / 60f).toInt().coerceAtLeast(2)
                for (step in 1..steps) {
                    val f = step.toFloat() / steps
                    SystemClock.sleep(12)
                    inject(
                        start,
                        SystemClock.uptimeMillis(),
                        MotionEvent.ACTION_MOVE,
                        listOf(0 to lerp(a, b, f), 1 to lerp(c, d, f)),
                    )
                }
            }
            SystemClock.sleep(25)
            inject(
                start,
                SystemClock.uptimeMillis(),
                MotionEvent.ACTION_POINTER_UP or (1 shl MotionEvent.ACTION_POINTER_INDEX_SHIFT),
                listOf(0 to left.last(), 1 to right.last()),
            )
            SystemClock.sleep(20)
            inject(
                start,
                SystemClock.uptimeMillis(),
                MotionEvent.ACTION_UP,
                listOf(0 to left.last()),
            )
            try {
                await("live ${requested.name} swipe $word") {
                    text(normal) == word ||
                        findCandidate(word)?.performAction(AccessibilityNodeInfo.ACTION_CLICK) ==
                            true
                }
                await("live ${requested.name} word committed") { text(normal) == word }
            } catch (e: Throwable) {
                report.appendLine("Actual $code swipe: '${text(normal)}'")
                screenshot("language-$code-failure")
                throw e
            }
            report.appendLine("PASS live language $code: switched and recognized '$word'")
            if (code == "fr") {
                setEditor("")
                "l'amour "
                    .forEach { c ->
                        val p = position(c)
                        tap(p.first, p.second)
                    }
                await("French elision remains literal") { text(normal) == "l'amour " }
                report.appendLine("PASS French apostrophe stays inside typed contraction")
            }
            activeLanguage = requested
        }
        setEditor("")
        menuChoice("Language · ${activeLanguage.name}")
        choosePopup(lang.name)
        await("English dictionary ready after language roundtrip") {
            findToolbarItem("☺ Emoji") != null
        }
        setEditor("")
        val restoredBoard = waitForKeyboard()
        val restored = layouts.build(lang.layout, restoredBoard.width(), restoredBoard.height() / 4)
        val aKey = restored.keys.first { it.spec.code == 'a'.code }.geometry
        tap(
            restoredBoard.left + aKey.x + aKey.width / 2f,
            restoredBoard.top + aKey.y + aKey.height / 2f,
        )
        await("English restored after all language switches") { text(normal) == "a" }
        report.appendLine("PASS all advertised languages switch live and return to English")
        setEditor("")
    }

    private fun runDashboardAudit() {
        val activity = startActivitySync(Intent(targetContext, SetupActivity::class.java)
            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)) as SetupActivity
        fun findLabel(root: android.view.View, label: String, clickable: Boolean = false): android.view.View? {
            val matches = root.contentDescription?.toString()?.startsWith(label, ignoreCase = true) == true ||
                (root is android.widget.TextView && root.text.toString().startsWith(label, ignoreCase = true))
            if (root.isShown && matches && (!clickable || root.isClickable)) return root
            if (root is android.view.ViewGroup) for (i in 0 until root.childCount) {
                findLabel(root.getChildAt(i), label, clickable)?.let { return it }
            }
            return null
        }
        fun click(label: String) {
            runOnMainSync {
                check(findLabel(activity.window.decorView, label, true)?.performClick() == true) { "Missing dashboard action $label" }
            }
            waitForIdleSync()
        }
        try {
            val normal = activity.findViewById<EditText>(android.R.id.input)
            val password = activity.findViewById<EditText>(android.R.id.edit)
            runOnMainSync {
                check(!normal.isShown && !password.isShown) { "Test input should begin collapsed" }
                check(findLabel(activity.window.decorView, "RatsKey is active") == null) { "Active setup banner should be hidden" }
            }
            click("Test input")
            runOnMainSync {
                check(normal.isShown && !password.isShown)
                normal.setText("normal demo")
            }
            click("Password")
            runOnMainSync {
                check(!normal.isShown && password.isShown && password.text.isEmpty())
                password.setText("dummy")
                check(!normal.isSaveEnabled && !password.isSaveEnabled)
            }
            click("Normal")
            runOnMainSync {
                check(normal.isShown && !password.isShown && normal.text.toString() == "normal demo")
                check(password.text.isEmpty()) { "Dummy password retained after changing modes" }
            }
            click("Test input")
            runOnMainSync { check(!normal.isShown && !password.isShown) }
            report.appendLine("PASS dashboard hides redundant active status and collapsible normal/password modes with isolated non-saved buffers")
            for (label in listOf("Language & layout", "Typing & gestures", "Appearance", "Sound & haptics", "System & privacy", "About")) {
                val detail = openSettingsPage(activity, SettingsCategoryActivity::class.java, label)
                runOnMainSync {
                    check(findLabel(detail.window.decorView, label) != null) { "Wrong category page: $label" }
                    detail.finish()
                }
                waitForIdleSync()
            }
            val field = openSettingsPage(activity, FieldConfigurationActivity::class.java, "Per text field type configuration")
            runOnMainSync { field.finish() }
            report.appendLine("PASS all settings dashboard categories including About open their dedicated pages and return")
        } finally {
            runOnMainSync { activity.finish() }
        }
    }

    private fun <T : Activity> openSettingsPage(activity: SetupActivity, type: Class<T>, label: String): T {
        val monitor = addMonitor(type.name, null, false)
        try {
            runOnMainSync {
                activity.getSystemService(InputMethodManager::class.java)
                    .hideSoftInputFromWindow(activity.window.decorView.windowToken, 0)
                fun find(view: android.view.View): android.view.View? {
                    if (view.isClickable && (view.contentDescription?.toString()?.startsWith(label, ignoreCase = true) == true ||
                            (view is android.widget.TextView && view.text.toString().startsWith(label, ignoreCase = true)))) return view
                    if (view is android.view.ViewGroup) for (i in 0 until view.childCount) {
                        find(view.getChildAt(i))?.let { return it }
                    }
                    return null
                }
                check(find(activity.window.decorView)?.performClick() == true) { "Missing settings category: $label" }
            }
            return type.cast(requireNotNull(waitForMonitorWithTimeout(monitor, 10_000)) { "Category did not open: $label" })!!
        } finally {
            removeMonitor(monitor)
        }
    }

    private fun focus(activity: Activity, edit: EditText) {
        runOnMainSync {
            if (activity is SetupActivity) activity.showTestEditor(edit)
            edit.requestFocus()
            edit.setSelection(edit.text.length)
            edit.requestRectangleOnScreen(Rect(0, 0, edit.width, edit.height), true)
        }
        SystemClock.sleep(500)
        runOnMainSync {
            activity
                .getSystemService(InputMethodManager::class.java)
                .showSoftInput(edit, InputMethodManager.SHOW_IMPLICIT)
            if (android.os.Build.VERSION.SDK_INT >= 30)
                edit.windowInsetsController?.show(android.view.WindowInsets.Type.ime())
        }
        SystemClock.sleep(800)
    }

    private fun text(edit: EditText): String {
        var value = ""
        runOnMainSync { value = edit.text.toString() }
        return value
    }

    private fun await(label: String, condition: () -> Boolean) {
        val end = SystemClock.uptimeMillis() + 12_000
        while (SystemClock.uptimeMillis() < end) {
            if (condition()) return
            SystemClock.sleep(100)
        }
        error("Timed out waiting for $label")
    }

    private fun screenshot(name: String) {
        val bitmap = uiAutomation.takeScreenshot() ?: return
        targetContext.openFileOutput("instrument-$name.png", 0).use {
            bitmap.compress(android.graphics.Bitmap.CompressFormat.PNG, 100, it)
        }
        bitmap.recycle()
    }

    private fun waitForKeyboard(): Rect {
        var bounds: Rect? = null
        var stable = 0
        await("keyboard accessibility node") {
            for (window in uiAutomation.windows) {
                if (
                    window.type !=
                        android.view.accessibility.AccessibilityWindowInfo.TYPE_INPUT_METHOD
                )
                    continue
                val root = window.root ?: continue
                val node = findKeyboard(root) ?: continue
                val rect = Rect()
                node.getBoundsInScreen(rect)
                if (
                    rect.width() > 0 &&
                        rect.height() > 0 &&
                        rect.bottom <= targetContext.resources.displayMetrics.heightPixels
                ) {
                    if (bounds == rect) stable++ else stable = 0
                    bounds = rect
                    if (stable >= 3) return@await true
                }
            }
            false
        }
        return bounds!!
    }

    private fun pickerHas(value: String): Boolean {
        fun contains(node: AccessibilityNodeInfo): Boolean {
            if (
                node.text?.toString()?.contains(value, ignoreCase = true) == true ||
                    node.contentDescription?.toString()?.contains(value, ignoreCase = true) == true
            )
                return true
            for (index in 0 until node.childCount) {
                val child = node.getChild(index) ?: continue
                if (contains(child)) return true
            }
            return false
        }
        return uiAutomation.windows.any { window ->
            window.type == android.view.accessibility.AccessibilityWindowInfo.TYPE_INPUT_METHOD &&
                window.root?.let(::contains) == true
        }
    }

    private fun toolbarNode(): AccessibilityNodeInfo? {
        fun find(node: AccessibilityNodeInfo): AccessibilityNodeInfo? {
            if (node.contentDescription?.toString() == "Swipeable keyboard toolbar") return node
            for (i in 0 until node.childCount) node.getChild(i)?.let { find(it)?.let { found -> return found } }
            return null
        }
        return uiAutomation.windows.asSequence()
            .filter { it.type == android.view.accessibility.AccessibilityWindowInfo.TYPE_INPUT_METHOD }
            .mapNotNull { it.root?.let(::find) }.firstOrNull()
    }

    private fun findToolbarItem(label: String): AccessibilityNodeInfo? {
        val node = toolbarNode() ?: return null
        val current = node.findAccessibilityNodeInfosByText(label).firstOrNull {
            it.isClickable && (it.text?.toString() == label || it.contentDescription?.toString() == label)
        }
        if (current != null) return current
        val backwards = label in setOf("☺ Emoji", "Copy", "Paste")
        node.performAction(if (backwards) AccessibilityNodeInfo.ACTION_SCROLL_BACKWARD else AccessibilityNodeInfo.ACTION_SCROLL_FORWARD)
        return null
    }

    private fun findCandidate(word: String): AccessibilityNodeInfo? {
        for (window in uiAutomation.windows) {
            if (window.type != android.view.accessibility.AccessibilityWindowInfo.TYPE_INPUT_METHOD)
                continue
            val root = window.root ?: continue
            root
                .findAccessibilityNodeInfosByText(word)
                .firstOrNull { (it.text?.toString() == word || it.contentDescription?.toString() == word) && it.isClickable }
                ?.let {
                    return it
                }
        }
        return null
    }

    private fun findKeyboard(node: AccessibilityNodeInfo): AccessibilityNodeInfo? {
        if (node.contentDescription?.toString() == "RatsKey gesture keyboard") return node
        for (i in 0 until node.childCount) {
            val child = node.getChild(i) ?: continue
            findKeyboard(child)?.let {
                return it
            }
        }
        return null
    }

    private fun midpoint(a: Pair<Float, Float>, b: Pair<Float, Float>) =
        ((a.first + b.first) / 2f) to ((a.second + b.second) / 2f)

    private fun tap(x: Float, y: Float) {
        val time = SystemClock.uptimeMillis()
        inject(time, time, MotionEvent.ACTION_DOWN, listOf(0 to (x to y)))
        SystemClock.sleep(25)
        inject(time, time + 25, MotionEvent.ACTION_UP, listOf(0 to (x to y)))
        SystemClock.sleep(30)
    }

    private fun inject(
        down: Long,
        time: Long,
        action: Int,
        pointers: List<Pair<Int, Pair<Float, Float>>>,
        sync: Boolean = true,
    ) {
        val properties =
            pointers
                .map { (id, _) ->
                    MotionEvent.PointerProperties().apply {
                        id.also { this.id = it }
                        toolType = MotionEvent.TOOL_TYPE_FINGER
                    }
                }
                .toTypedArray()
        val coords =
            pointers
                .map { (_, point) ->
                    MotionEvent.PointerCoords().apply {
                        x = point.first
                        y = point.second
                        pressure = 1f
                        size = 1f
                    }
                }
                .toTypedArray()
        val event =
            MotionEvent.obtain(
                down,
                time,
                action,
                pointers.size,
                properties,
                coords,
                0,
                0,
                1f,
                1f,
                0,
                0,
                InputDevice.SOURCE_TOUCHSCREEN,
                0,
            )
        try {
            check(uiAutomation.injectInputEvent(event, sync)) { "Touch injection rejected" }
        } finally {
            event.recycle()
        }
    }
}
