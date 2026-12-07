package com.ratskey.v2.ime

import com.ratskey.v2.R
import com.ratskey.v2.diagnostics.Diagnostics
import com.ratskey.v2.diagnostics.DiagnosticMetric
import com.ratskey.v2.ui.layoutLabel
import com.ratskey.v2.ui.symbolSectionLabel

import android.content.Intent
import android.content.ClipboardManager
import android.content.Context
import android.content.res.Configuration
import android.app.LocaleManager
import android.os.Build
import android.view.ContextThemeWrapper
import android.graphics.Color
import android.inputmethodservice.InputMethodService
import android.view.Gravity
import android.view.View
import android.view.inputmethod.EditorInfo
import android.view.inputmethod.InputConnection
import android.view.inputmethod.InputMethodManager
import android.widget.Button
import android.widget.LinearLayout
import android.widget.PopupWindow
import com.ratskey.engine.WordCandidate
import com.ratskey.v2.data.DictionaryRepository
import com.ratskey.v2.data.AdaptiveWordStore
import com.ratskey.v2.data.ThemeStore
import com.ratskey.v2.data.ThemeFill
import com.ratskey.v2.data.forTypingLanguage
import com.ratskey.v2.layout.KeyboardSelection
import com.ratskey.v2.layout.Language
import com.ratskey.v2.layout.LayoutRepository
import com.ratskey.v2.layout.PositionedKey
import com.ratskey.v2.ui.GestureKeyboardView
import com.ratskey.v2.ui.GroupedSymbolSearch
import com.ratskey.v2.ui.InputDestination
import com.ratskey.v2.ui.SymbolSection
import com.ratskey.v2.ui.SymbolResultGroup
import com.ratskey.v2.ui.UiEvent
import com.ratskey.v2.ui.UiMode
import com.ratskey.v2.ui.UiTransitionController
import com.ratskey.v2.ui.TransitionResult
import com.ratskey.v2.data.EmoteCatalog
import com.ratskey.v2.data.SymbolRecents
import com.ratskey.v2.data.SymbolEntry
import com.ratskey.v2.ui.KeyboardDisplayBar
import com.ratskey.v2.ui.KeyboardTypography
import com.ratskey.v2.ui.KeyboardHeightPolicy
import com.ratskey.v2.ui.NativeUiTokens
import com.ratskey.v2.ui.PopupChipMetrics
import com.ratskey.v2.ui.SetupActivity
import com.ratskey.v2.ui.SymbolPicker
import com.ratskey.v2.ui.EmoteDraftEditor
import com.ratskey.v2.ui.ThemeSurface
import com.ratskey.v2.ui.TouchBatch

class RatsKeyIme : InputMethodService(), GestureKeyboardView.Events, TypingSession.Observer {
    private lateinit var layouts: LayoutRepository
    private lateinit var selection: KeyboardSelection
    private lateinit var recognitionCache: RecognitionCache
    private lateinit var session: TypingSession
    private lateinit var language: Language
    private lateinit var keyboard: GestureKeyboardView
    private lateinit var root: LinearLayout
    private lateinit var displayBar: KeyboardDisplayBar
    private var localizedViewContext: Context? = null
    private var renderedLocaleTag = ""
    private val uiContext: Context get() = localizedViewContext ?: this

    // Android's IME window context can retain the system locale even when Settings uses
    // an explicit per-app locale. Resolve only UI resources through the selected locale;
    // keep the actual InputMethodService context for editor/system operations.
    private fun createUiContext(): Context {
        if (Build.VERSION.SDK_INT < 33) return this
        val manager = getSystemService(LocaleManager::class.java)
        val locales = manager?.applicationLocales ?: return this
        if (locales.isEmpty || locales == resources.configuration.locales) return this
        val configuration = Configuration().apply { setLocales(locales) }
        return ContextThemeWrapper(createConfigurationContext(configuration), theme)
    }

    private fun uiLocaleTag(context: Context): String =
        if (Build.VERSION.SDK_INT >= 24) context.resources.configuration.locales.toLanguageTags()
        else @Suppress("DEPRECATION") context.resources.configuration.locale.toLanguageTag()

    private fun uiText(id: Int, vararg args: Any): String =
        if (args.isEmpty()) uiContext.getString(id) else uiContext.getString(id, *args)
    private var popup: PopupWindow? = null
    private var picker: SymbolPicker? = null
    private var filteredPicker: SymbolPicker? = null
    private var emoteDraftEditor: EmoteDraftEditor? = null
    private var expandedDraft: SearchQueryConnection.Snapshot? = null
    private val prefs by lazy { getSharedPreferences("keyboard_preferences", MODE_PRIVATE) }
    private val themes by lazy { ThemeStore(this) }
    private val personalPreferences by lazy { getSharedPreferences("personal_dictionary", MODE_PRIVATE) }
    private val personalListener = android.content.SharedPreferences.OnSharedPreferenceChangeListener { _, code ->
        if (!destroyed && ::recognitionCache.isInitialized && ::layouts.isInitialized && ::language.isInitialized) {
            // Never fall back to English for an unknown key. Only active/resident
            // languages reload their immutable recognition snapshot, others invalidate lazily.
            layouts.languages.filter { code == null || it.code == code }.forEach {
                recognitionCache.refreshPersonal(it, eager = it.code == language.code)
            }
        }
    }
    private lateinit var feedback: KeyboardFeedback
    private val feedbackListener =
        android.content.SharedPreferences.OnSharedPreferenceChangeListener { _, key ->
            if (key == "key_sound" || key == "key_vibration") refreshFeedback()
            if (KeyboardHeightPolicy.isPreference(key) && ::keyboard.isInitialized)
                keyboard.post { keyboard.heightStep = prefs.getInt(keyboard.heightPreferenceKey(), 0) }
            if (TypingPreferences.isPreference(key) && ::session.isInitialized) {
                fieldPreferences = TypingPreferences.read(prefs)
                val next = currentInputEditorInfo?.let { EditorPolicy.from(it, fieldPreferences.rawLiteralMode) }
                val modeChanged = next != null && editorPolicy.classless && next.classless &&
                    next.raw != editorPolicy.raw
                if (modeChanged) {
                    closePicker(updateHostLanguage = false)
                    editorPolicy = checkNotNull(next)
                    ui.beginEditor(!editorPolicy.raw)
                    hostShift.reset()
                    symbols = 0
                    dismissPopup()
                    if (::keyboard.isInitialized) keyboard.resetTouches()
                }
                session.updateTypingPreferences(fieldPreferences)
                if (::keyboard.isInitialized) {
                    if (!searching && keyboard.isTrackpadActive && !session.trackpadActive) keyboard.resetTouches()
                    if (modeChanged) {
                        renderLayout()
                        renderStrip()
                    } else keyboard.invalidate()
                }
            }
            if (key == KeyboardDisplayBar.SYSTEM_CONTROLS_KEY && ::displayBar.isInitialized)
                displayBar.post { renderStrip() }
            if (KeyboardTypography.isPreference(key) && ::keyboard.isInitialized) {
                keyboard.post {
                    refreshTypography()
                    renderStrip()
                }
            }
            if (
                KeyboardSelection.isSelectionPreference(key) &&
                    ::keyboard.isInitialized &&
                    isInputViewShown
            )
                keyboard.post { applySelection() }
        }
    private var destroyed = false
    private var layoutOverride = "default"
    private val ui = UiTransitionController()
    private val hostShift = ShiftState()
    private val queryShift = ShiftState()
    private val shift get() = if (searching) queryShift else hostShift
    private var hostSymbols = 0
    private var querySymbols = 0
    private var symbols: Int
        get() = if (searching) querySymbols else hostSymbols
        set(value) { if (searching) querySymbols = value else hostSymbols = value }
    private val searching get() = ui.state.destination == InputDestination.QUERY
    private var queryConnection: SearchQueryConnection? = null
    private var querySession: TypingSession? = null
    private val activeSession get() = if (searching) querySession else session
    // One short-lived route for the entire temporary symbol interaction. Never
    // resolve a later secondary tap against a newly focused editor or query.
    private data class SymbolDragRoute(val session: TypingSession, val epoch: Long, val query: Boolean,
        val connection: InputConnection)
    private var symbolDragRoute: SymbolDragRoute? = null

    private fun symbolConnection(): InputConnection? = if (searching) queryConnection else currentInputConnection

    private fun ownsSymbolRoute(route: SymbolDragRoute): Boolean =
        symbolDragRoute === route && activeSession === route.session && ui.state.editorEpoch == route.epoch &&
            searching == route.query && symbolConnection() === route.connection

    private fun clearSymbolRoute() {
        val route = symbolDragRoute ?: return
        symbolDragRoute = null
        if (route.query) querySymbols = 0 else hostSymbols = 0
    }
    private var queryCandidates = emptyList<WordCandidate>()
    private var searchGroups = emptyList<SymbolResultGroup>()
    private var searchPending = false
    private var resultQuery: String? = null
    private val emotes by lazy { EmoteCatalog(this) }
    private val recents by lazy { SymbolRecents(this) }
    private val searchPipeline by lazy { GroupedSymbolSearch(this) { q, offset, count -> emotes.page(q, offset, count) } }
    private var searchUsed = false
    private var languageAtSearch: Language? = null
    private var layoutAtSearch: String? = null
    private var hostSessionLanguageCode: String? = null
    private var settleScheduled = false
    private val settleAction = Runnable { settleUi() }
    private var selectionScheduled = false
    private val selectionAction = Runnable {
        selectionScheduled = false
        applySelection()
    }
    private var pickerHeight = 0
    private var editorPolicy = EditorPolicy(true, false, false, false, false)
    private var candidateState = emptyList<WordCandidate>()
    private var displayedCandidateRevision = 0L
    private var typedToSave: DictionaryWordOffer? = null

    override fun onCreate() {
        super.onCreate()
        Diagnostics.record(DiagnosticMetric.SERVICE_CREATE)
        // RC1 stored an absolute height that could make the keyboard huge. Never migrate that
        // number into the cyclic size preference.
        if (prefs.contains(KeyboardHeightPolicy.LEGACY_DP_KEY))
            prefs.edit().remove(KeyboardHeightPolicy.LEGACY_DP_KEY).apply()
        val audio = getSystemService(android.media.AudioManager::class.java)
        feedback =
            KeyboardFeedback(
                { audio?.playSoundEffect(android.media.AudioManager.FX_KEYPRESS_STANDARD) },
                { event ->
                    if (::keyboard.isInitialized)
                        keyboard.performHapticFeedback(
                            when (event) {
                                FeedbackEvent.KEY ->
                                    android.view.HapticFeedbackConstants.KEYBOARD_TAP
                                FeedbackEvent.HOLD ->
                                    android.view.HapticFeedbackConstants.LONG_PRESS
                                FeedbackEvent.CURSOR ->
                                    android.view.HapticFeedbackConstants.CLOCK_TICK
                            }
                        )
                },
            )
        refreshFeedback()
        prefs.registerOnSharedPreferenceChangeListener(feedbackListener)
        layouts = LayoutRepository(this)
        selection = KeyboardSelection(prefs, layouts)
        language = selection.current().language
        layoutOverride = selection.current().layout
        recognitionCache =
            RecognitionCache(DictionaryRepository(applicationContext)) { code ->
                android.os.Handler(mainLooper).post {
                    if (destroyed) return@post
                    if (::session.isInitialized && hostSessionLanguageCode == code)
                        session.refreshDictionaryOffer()
                    if (::keyboard.isInitialized && language.code == code) renderStrip()
                }
            }
        session = TypingSession({ if (currentInputStarted) currentInputConnection else null }, recognitionCache, this,
            AdaptiveWordStore.get(applicationContext))
        personalPreferences.registerOnSharedPreferenceChangeListener(personalListener)
        recognitionCache.warm(language)
    }

    override fun onCreateInputView(): View {
        clearSymbolRoute()
        cancelDeferredSelection()
        if (::keyboard.isInitialized) {
            closePicker(updateHostLanguage = false)
            dismissPopup()
            keyboard.resetTouches()
            if (::displayBar.isInitialized) displayBar.clearRetainedItems()
        }
        localizedViewContext = createUiContext()
        renderedLocaleTag = uiLocaleTag(uiContext)
        root =
            LinearLayout(uiContext).apply {
                orientation = LinearLayout.VERTICAL
                layoutDirection = View.LAYOUT_DIRECTION_LTR
                setBackgroundColor(Color.rgb(22, 27, 36))
            }
        keyboard = GestureKeyboardView(uiContext, layouts, this)
        displayBar = KeyboardDisplayBar(uiContext)
        root.addView(displayBar, LinearLayout.LayoutParams(-1, dp(NativeUiTokens.imeToolbarHeightDp)))
        root.addView(keyboard, LinearLayout.LayoutParams(-1, -2))
        keyboard.addOnLayoutChangeListener { _, _, _, _, bottom, _, _, _, oldBottom ->
            if (bottom != oldBottom) {
                activeSession?.setGeometry(keyboard.recognitionGeometry)
                picker?.let { panel ->
                    if (keyboard.visibility == View.VISIBLE && keyboard.height > 0 && emoteDraftEditor == null) {
                        pickerHeight = keyboard.height + displayBar.height
                        if (panel.layoutParams.height != pickerHeight)
                            panel.layoutParams = LinearLayout.LayoutParams(-1, pickerHeight)
                    }
                }
                resizeEmoteDraftEditor()
            }
        }
        if (android.os.Build.VERSION.SDK_INT >= 30) {
            root.setOnApplyWindowInsetsListener { view, insets ->
                view.post { fitNavigationBar(view) }
                insets
            }
            root.addOnLayoutChangeListener { view, _, _, _, _, _, _, _, _ ->
                view.post { fitNavigationBar(view) }
            }
        }
        renderLayout()
        renderStrip()
        return root
    }

    override fun onBindInput() {
        super.onBindInput()
        if (::recognitionCache.isInitialized) recognitionCache.refreshPersonal(language)
    }

    override fun onUnbindInput() {
        endHostEditor()
        super.onUnbindInput()
    }

    override fun onStartInput(attribute: EditorInfo, restarting: Boolean) {
        super.onStartInput(attribute, restarting)
        clearSymbolRoute()
        refreshFeedback()
        if (::keyboard.isInitialized) {
            if (keyboard.isSymbolDragActive) {
                symbols = 0
                keyboard.resetTouches()
            } else if (keyboard.isTrackpadActive) keyboard.resetTouches()
        }
        fieldPreferences = TypingPreferences.read(prefs)
        val nextPolicy = EditorPolicy.from(attribute, fieldPreferences.rawLiteralMode)
        session.updateTypingPreferences(fieldPreferences, applyModeChange = false)
        val next = selection.current()
        val nextLayout = next.layout
        val resumed =
            restarting &&
                next.language.code == language.code &&
                nextLayout == layoutOverride &&
                session.resume(attribute, language)
        editorPolicy = nextPolicy
        Diagnostics.record(when {
            nextPolicy.password || attribute.imeOptions and EditorInfo.IME_FLAG_NO_PERSONALIZED_LEARNING != 0 -> DiagnosticMetric.PRIVATE_START
            nextPolicy.classless -> DiagnosticMetric.CLASSLESS_START
            nextPolicy.address -> DiagnosticMetric.ADDRESS_START
            nextPolicy.numeric || nextPolicy.phone -> DiagnosticMetric.NUMERIC_START
            else -> DiagnosticMetric.NORMAL_START
        })
        if (restarting) Diagnostics.record(DiagnosticMetric.RESTART)
        Diagnostics.record(if (resumed) DiagnosticMetric.RESUMED else DiagnosticMetric.FRESH_EDITOR)
        if (!resumed) beginHostEditor(attribute, next.language, nextLayout)
        else if (!editorPolicy.symbolHistoryAllowed && (ui.state.mode as? UiMode.Searching)?.creatingEmote == true)
            closePicker(updateHostLanguage = false)
        else {
            picker?.refreshCollections()
            filteredPicker?.refreshCollections()
        }
        renderLayout()
        renderStrip()
    }

    private fun beginHostEditor(info: EditorInfo, selectedLanguage: Language, selectedLayout: String) {
        closePicker(updateHostLanguage = false)
        ui.beginEditor(!editorPolicy.password && !editorPolicy.raw)
        symbols = 0
        shift.reset()
        dismissPopup()
        if (::keyboard.isInitialized) keyboard.resetTouches()
        layoutOverride = selectedLayout
        language = selectedLanguage
        recognitionCache.warm(language)
        session.begin(info, language)
        hostSessionLanguageCode = language.code
    }

    override fun onStartInputView(info: EditorInfo, restarting: Boolean) {
        super.onStartInputView(info, restarting)
        Diagnostics.record(DiagnosticMetric.VIEW_START)
        if (::root.isInitialized && renderedLocaleTag != uiLocaleTag(createUiContext())) {
            setInputView(onCreateInputView())
        }
        // Some hosts reopen the view without a matching start-input callback. Only
        // establish a fresh session when Android reports a started, connected editor.
        if (currentInputStarted && currentInputConnection != null && !session.matchesEditor(info)) {
            Diagnostics.record(DiagnosticMetric.VIEW_REBOUND)
            fieldPreferences = TypingPreferences.read(prefs)
            session.updateTypingPreferences(fieldPreferences, applyModeChange = false)
            editorPolicy = EditorPolicy.from(info, fieldPreferences.rawLiteralMode)
            val selected = selection.current()
            beginHostEditor(info, selected.language, selected.layout)
        }
        applySelection()
        // A temporary IME hide may close search without a new onStartInput callback.
        // Sync the verified current host session only once the input view is resumed.
        if (!searching && hostSessionLanguageCode != language.code) {
            hostShift.reset()
            hostSymbols = 0
            session.changeLanguage(language)
            hostSessionLanguageCode = language.code
        }
        renderLayout()
        renderStrip()
        refreshNavigationInsets()
    }

    override fun onWindowShown() {
        super.onWindowShown()
        Diagnostics.record(DiagnosticMetric.WINDOW_SHOWN)
        refreshNavigationInsets()
    }

    private fun refreshNavigationInsets() {
        if (android.os.Build.VERSION.SDK_INT < 30 || !::root.isInitialized) return
        val panel = root
        panel.requestApplyInsets()
        panel.post { if (panel === root && panel.isAttachedToWindow) fitNavigationBar(panel) }
    }

    private fun cancelDeferredSelection() {
        if (::keyboard.isInitialized) keyboard.removeCallbacks(selectionAction)
        selectionScheduled = false
    }

    private fun endHostEditor() {
        clearSymbolRoute()
        cancelDeferredSelection()
        closePicker(updateHostLanguage = false)
        ui.endEditor()
        hostSessionLanguageCode = null
        if (::session.isInitialized) session.end()
        dismissPopup()
        if (::keyboard.isInitialized) keyboard.resetTouches()
    }

    override fun onFinishInput() {
        Diagnostics.record(DiagnosticMetric.INPUT_FINISH)
        endHostEditor()
        super.onFinishInput()
    }

    override fun onFinishInputView(finishingInput: Boolean) {
        Diagnostics.record(DiagnosticMetric.VIEW_FINISH)
        clearSymbolRoute()
        dismissPopup()
        closePicker(updateHostLanguage = false)
        session.endTrackpad()
        cancelDeferredSelection()
        if (::keyboard.isInitialized) {
            if (keyboard.isSymbolDragActive) symbols = 0
            keyboard.resetTouches()
        }
        super.onFinishInputView(finishingInput)
        // Android finalizes the composition on temporary hide. Do not reuse a
        // composing prefix or pending spacing when the same editor reopens.
        if (!finishingInput) session.discardHiddenComposition()
    }

    override fun onDestroy() {
        Diagnostics.record(DiagnosticMetric.SERVICE_DESTROY)
        destroyed = true
        prefs.unregisterOnSharedPreferenceChangeListener(feedbackListener)
        personalPreferences.unregisterOnSharedPreferenceChangeListener(personalListener)
        endHostEditor()
        if (::displayBar.isInitialized) displayBar.clearRetainedItems()
        if (searchUsed) searchPipeline.close()
        if (::recognitionCache.isInitialized) recognitionCache.close()
        super.onDestroy()
    }

    override fun onEvaluateFullscreenMode(): Boolean = false

    override fun onComputeInsets(outInsets: Insets) {
        super.onComputeInsets(outInsets)
        outInsets.contentTopInsets = outInsets.visibleTopInsets
    }

    @android.annotation.TargetApi(30)
    private fun fitNavigationBar(panel: View) {
        val insets = panel.rootWindowInsets ?: return
        if (!panel.isLaidOut) return
        val bar =
            insets
                .getInsets(
                    android.view.WindowInsets.Type.navigationBars() or
                        android.view.WindowInsets.Type.captionBar()
                )
                .bottom
        val location = IntArray(2)
        panel.getLocationInWindow(location)
        val distance = panel.rootView.height - location[1] - panel.height
        val overlap = maxOf(0, bar - maxOf(0, distance))
        if (panel.paddingBottom != overlap) panel.setPadding(0, 0, 0, overlap)
    }

    override fun onUpdateSelection(
        oldSelStart: Int,
        oldSelEnd: Int,
        newSelStart: Int,
        newSelEnd: Int,
        candidatesStart: Int,
        candidatesEnd: Int,
    ) {
        super.onUpdateSelection(
            oldSelStart,
            oldSelEnd,
            newSelStart,
            newSelEnd,
            candidatesStart,
            candidatesEnd,
        )
        if (!searching && !editorPolicy.password && currentInputEditorInfo?.imeOptions?.and(EditorInfo.IME_FLAG_NO_PERSONALIZED_LEARNING) == 0)
            Diagnostics.record(DiagnosticMetric.SELECTION_ACK)
        session.updateSelection(
            oldSelStart,
            oldSelEnd,
            newSelStart,
            newSelEnd,
            candidatesStart,
            candidatesEnd,
        )
        if (!searching && ::keyboard.isInitialized && keyboard.isTrackpadActive && !session.trackpadActive)
            keyboard.resetTouches()
    }

    private fun dp(value: Int) = (value * resources.displayMetrics.density).toInt()

    private fun renderLayout(preserveSymbolDrag: Boolean = false) {
        if (destroyed || !::keyboard.isInitialized) return
        keyboard.heightStep = prefs.getInt(keyboard.heightPreferenceKey(), 0)
        val (display, alpha) = layouts.names(language, layoutOverride)
        val selected =
            when {
                !searching && editorPolicy.numeric -> "kbd_numbers"
                !searching && editorPolicy.phone -> if (symbols == 0) "kbd_phone" else "kbd_phone_alt"
                symbols == 1 -> "kbd_alt"
                symbols == 2 -> "kbd_alt2"
                else -> display
            }
        keyboard.theme = themes.active().forTypingLanguage(language.code)
        root.background = ThemeSurface(keyboard.theme.deck, keyboard.theme.deckFill)
        refreshTypography()
        keyboard.showLayout(selected, alpha, "${language.code}:${editorPolicy.literal}:${editorPolicy.webAddress}:$symbols:$searching",
            preserveSymbolDrag = preserveSymbolDrag)
        keyboard.refreshShiftIndicator()
        activeSession?.setGeometry(keyboard.recognitionGeometry)
        keyboard.post {
            if (::keyboard.isInitialized) activeSession?.setGeometry(keyboard.recognitionGeometry)
        }
    }

    private fun refreshFeedback() {
        if (::feedback.isInitialized)
            feedback.settings =
                FeedbackSettings(
                    sound = prefs.getBoolean("key_sound", false),
                    vibration = prefs.getBoolean("key_vibration", false),
                )
    }

    override fun onFeedback(event: FeedbackEvent) = feedback.emit(event)

    override fun capital() = shift.capital

    override fun automaticCapital() = shift.automaticCapital

    override fun shiftMode() = shift.mode

    private fun normalDictionaryField() =
        (searching || (!editorPolicy.literal && !editorPolicy.numeric && !editorPolicy.phone)) && symbols == 0

    override fun canRecognize() =
        normalDictionaryField() && recognitionCache.ready(language) != null

    override fun onSymbolDragStart(): Boolean {
        if (symbols != 0 || (!searching && (editorPolicy.numeric || editorPolicy.phone))) return false
        val route = SymbolDragRoute(activeSession ?: return false, ui.state.editorEpoch, searching,
            symbolConnection() ?: return false)
        symbolDragRoute = route
        route.session.cancelImmediateEdit()
        symbols = 1
        renderLayout()
        if (!ownsSymbolRoute(route)) {
            if (symbolDragRoute === route) clearSymbolRoute()
            return false
        }
        return true
    }

    override fun onSymbolDragPage(): Boolean {
        val route = symbolDragRoute ?: return false
        if (!ownsSymbolRoute(route) || symbols !in 1..2) return false
        symbols = if (symbols == 2) 1 else 2
        renderLayout(preserveSymbolDrag = true)
        if (!ownsSymbolRoute(route) || !keyboard.isSymbolDragActive) return false
        feedback.emit(FeedbackEvent.KEY)
        return true
    }

    override fun onSymbolDragCommit(code: Int): Boolean {
        val route = symbolDragRoute ?: return false
        if (!ownsSymbolRoute(route) || symbols !in 1..2) return false
        if (!route.session.insertTemporarySymbol(code) || !ownsSymbolRoute(route)) return false
        feedback.emit(FeedbackEvent.KEY)
        return true
    }

    override fun onSymbolDragEnd(code: Int?, keepOpen: Boolean) {
        val route = symbolDragRoute ?: return
        if (code != null && ownsSymbolRoute(route)) onSymbolDragCommit(code)
        // A synchronous editor callback may already have abandoned this route.
        if (symbolDragRoute !== route) return
        if (keepOpen && ownsSymbolRoute(route)) {
            symbolDragRoute = null
            return
        }
        val wasCurrent = route.query == searching
        clearSymbolRoute()
        if (wasCurrent) renderLayout()
    }

    override fun onModifier(code: Int) {
        activeSession?.cancelImmediateEdit()
        when (code) {
            -1 -> {
                shift.tap(android.os.SystemClock.uptimeMillis())
                keyboard.refreshShiftIndicator()
            }
            -2 -> {
                symbols = if (symbols == 0) 1 else 0
                renderLayout()
            }
            -6 -> {
                symbols = if (symbols == 2) 1 else 2
                renderLayout()
            }
        }
    }

    override fun onBatch(batch: TouchBatch) {
        val filtered =
            batch.taps.filter { tap ->
                when (tap.key.spec.code) {
                    -120 -> {
                        switchLanguage()
                        false
                    }
                    -1,
                    -2,
                    -6 -> {
                        onModifier(tap.key.spec.code)
                        false
                    }
                    else -> true
                }
            }
        if (filtered.isNotEmpty() || batch.traces.isNotEmpty()) {
            activeSession?.setGeometry(keyboard.recognitionGeometry)
            if (shift.mode == ShiftMode.ONCE && filtered.any { it.key.spec.code >= 0 }) {
                shift.consume()
                keyboard.refreshShiftIndicator()
            }
            activeSession?.batch(batch.copy(taps = filtered))
        }
    }

    override fun sensitiveField() = editorPolicy.password || editorPolicy.raw

    private var fieldPreferences = TypingPreferences()

    private fun fieldGesture(gesture: FieldGesture): Boolean =
        searching || fieldPreferences.gestureAllowed(gesture, editorPolicy)

    override fun editingGesturesEnabled() = fieldGesture(FieldGesture.WORD_DELETE) && symbols == 0

    override fun punctuationGestureEnabled() = fieldGesture(FieldGesture.PUNCTUATION) && symbols == 0

    override fun resizeGestureEnabled() = (searching || editorPolicy.editingGestures) && symbols == 0

    override fun trackpadGestureEnabled(): Boolean {
        val decision = if (searching) FieldGestureDecision.ALLOWED
            else fieldPreferences.gestureDecision(FieldGesture.TRACKPAD, editorPolicy)
        val allowed = decision == FieldGestureDecision.ALLOWED
        if (diagnosticTrackpadEligible()) {
            Diagnostics.record(if (editorPolicy.classless) DiagnosticMetric.TRACKPAD_HOLD_CLASSLESS else DiagnosticMetric.TRACKPAD_HOLD_RICH)
            Diagnostics.record(if (allowed) DiagnosticMetric.TRACKPAD_HOLD_ALLOWED else DiagnosticMetric.TRACKPAD_HOLD_DENIED)
            when (decision) {
                FieldGestureDecision.RAW_LITERAL_MODE -> Diagnostics.record(DiagnosticMetric.TRACKPAD_HOLD_DENIED_RAW_MODE)
                FieldGestureDecision.DISABLED_SETTING -> Diagnostics.record(DiagnosticMetric.TRACKPAD_HOLD_DENIED_SETTING)
                FieldGestureDecision.UNAVAILABLE_FIELD -> Diagnostics.record(DiagnosticMetric.TRACKPAD_HOLD_DENIED_FIELD)
                FieldGestureDecision.ALLOWED -> Unit
            }
            Diagnostics.checkpointNow()
        }
        return allowed
    }

    override fun punctuationLabel(value: Char): Char =
        if (language.code == "ar")
            when (value) {
                ',' -> '،'
                '?' -> '؟'
                ';' -> '؛'
                else -> value
            }
        else value

    override fun onPunctuation(value: Char) { if (punctuationGestureEnabled()) activeSession?.punctuation(punctuationLabel(value)) }

    override fun onDeleteWord(bothSides: Boolean) { activeSession?.deleteWord(bothSides) }

    override fun onResizeKeyboard(dy: Float): Boolean {
        if (editorPolicy.password || editorPolicy.raw || !::keyboard.isInitialized) return false
        val key = keyboard.heightPreferenceKey()
        val step = KeyboardHeightPolicy.nextLevel(prefs.getInt(key, 0))
        keyboard.post {
            prefs.edit().putInt(key, step).apply()
            keyboard.heightStep = prefs.getInt(keyboard.heightPreferenceKey(), 0)
        }
        return true
    }

    override fun onTrackpadStart(): Boolean {
        val accepted = activeSession?.beginTrackpad() ?: false
        if (diagnosticTrackpadEligible()) Diagnostics.checkpointNow()
        return accepted
    }

    private fun diagnosticTrackpadEligible(): Boolean = !searching && !editorPolicy.password &&
        currentInputEditorInfo?.imeOptions?.and(EditorInfo.IME_FLAG_NO_PERSONALIZED_LEARNING) == 0

    override fun showTrackpadGrid() = Diagnostics.showGrid(this)

    override fun onTrackpadFirstGridFrame(begin: Boolean, enabled: Boolean) {
        if (!diagnosticTrackpadEligible()) return
        Diagnostics.record(when {
            begin && !enabled -> DiagnosticMetric.TRACKPAD_GRID_BYPASSED
            begin -> DiagnosticMetric.TRACKPAD_GRID_DRAW_BEGIN
            else -> DiagnosticMetric.TRACKPAD_GRID_DRAW_COMPLETE
        })
        Diagnostics.checkpointNow()
    }

    override fun onTrackpadMove(dx: Float, dy: Float) =
        activeSession?.moveTrackpad(dx, dy, resources.displayMetrics.density) ?: false

    override fun onTrackpadSelect(active: Boolean) { activeSession?.selectTrackpad(active) }

    override fun onTrackpadEdge(horizontal: Int, vertical: Int) =
        activeSession?.edgeTrackpad(horizontal, vertical) ?: false

    override fun onTrackpadEnd() { activeSession?.endTrackpad() }

    override fun onUpdateCursorAnchorInfo(
        cursorAnchorInfo: android.view.inputmethod.CursorAnchorInfo
    ) {
        super.onUpdateCursorAnchorInfo(cursorAnchorInfo)
        if (!searching) session.cursorAnchor(cursorAnchorInfo)
    }

    override fun onLongPress(key: PositionedKey, capital: Boolean): Boolean {
        return when (key.spec.code) {
            46 -> {
                if (!searching && editorPolicy.webAddress && fieldGesture(FieldGesture.DOMAIN_PICKER)) {
                    alternateMenu(key, DomainSuffixes.values, capital = false, domains = true)
                    true
                } else false
            }
            -120 -> {
                showLanguageMenu()
                true
            }
            -5 -> {
                activeSession?.deleteKey()
                true
            }
            10 -> {
                if (!searching && !editorPolicy.password && !editorPolicy.raw) openPicker("emotes")
                !searching && !editorPolicy.password && !editorPolicy.raw
            }
            else -> {
                val alternates = alternateChoices(key)
                if (alternates.isEmpty()) false
                else {
                    alternateMenu(key, alternates, capital)
                    true
                }
            }
        }
    }

    private fun alternateChoices(key: PositionedKey): List<String> {
        // The period's existing radial punctuation gesture takes precedence in ordinary text.
        if (key.spec.code == 46 && (punctuationGestureEnabled() || (!searching && editorPolicy.webAddress && fieldGesture(FieldGesture.DOMAIN_PICKER)))) return emptyList()
        return KeyAlternates.choices(
            key.spec.code,
            key.spec.codes.drop(1),
            language.rtl,
            language.code,
        )
    }

    override fun secondaryHint(key: PositionedKey, capital: Boolean): String? =
        if (key.spec.code == 46 && !searching && editorPolicy.webAddress && fieldGesture(FieldGesture.DOMAIN_PICKER)) ".com"
        else alternateChoices(key).firstOrNull()?.let {
            KeyAlternates.label(KeyAlternates.output(it, capital))
        }

    private fun alternateMenu(
        key: PositionedKey,
        values: List<String>,
        capital: Boolean,
        domains: Boolean = false,
    ) {
        if (!keyboard.isAttachedToWindow) return
        dismissPopup()
        val destination = activeSession ?: return
        val epoch = ui.state.editorEpoch
        val columns = minOf(if (domains) 3 else 5, values.size)
        val cell = dp(52)
        val cellWidth =
            if (domains) minOf(dp(96), (resources.displayMetrics.widthPixels - dp(8)) / columns)
            else cell
        val grid =
            LinearLayout(uiContext).apply {
                orientation = LinearLayout.VERTICAL
                layoutDirection = View.LAYOUT_DIRECTION_LTR
                setPadding(dp(4), dp(4), dp(4), dp(4))
                setBackgroundColor(keyboard.theme.deck)
            }
        val window =
            PopupWindow(grid, cellWidth * columns + dp(8), -2, false).apply {
                setBackgroundDrawable(android.graphics.drawable.ColorDrawable(keyboard.theme.deck))
                isOutsideTouchable = true
                inputMethodMode = PopupWindow.INPUT_METHOD_NOT_NEEDED
            }
        values.chunked(columns).forEach { items ->
            val row = LinearLayout(uiContext)
            items.forEach { value ->
                val output = KeyAlternates.output(value, capital)
                val button =
                    alternateChip(KeyAlternates.label(output)) {
                        window.dismiss()
                        feedback.emit(FeedbackEvent.KEY)
                        if (ui.state.editorEpoch != epoch || activeSession !== destination) return@alternateChip
                        if (domains) destination.appendDomainSuffix(output) else destination.insertAlternate(output)
                        if (shift.mode == ShiftMode.ONCE) {
                            shift.consume()
                            keyboard.refreshShiftIndicator()
                        }
                    }
                button.isSoundEffectsEnabled = false
                row.addView(button, LinearLayout.LayoutParams(cellWidth, cell))
            }
            grid.addView(row)
        }
        popup = window
        window.setOnDismissListener { if (popup === window) popup = null }
        val location = IntArray(2).also(keyboard::getLocationOnScreen)
        val popupWidth = cellWidth * columns + dp(8)
        val x =
            (location[0] + key.geometry.x + key.geometry.width / 2 - popupWidth / 2).coerceIn(
                0,
                (resources.displayMetrics.widthPixels - popupWidth).coerceAtLeast(0),
            )
        window.showAtLocation(keyboard, Gravity.BOTTOM or Gravity.LEFT, x, keyboard.height)
    }

    override fun editorActionPerformed(action: Int) {
        // Explicit successful Search submits are a natural keyboard-dismiss boundary.
        // Leave every other editor/navigation action and future input-view show to Android.
        if (!searching && action == EditorInfo.IME_ACTION_SEARCH && isInputViewShown)
            requestHideSelf(0)
    }

    override fun autoCapitalize(enabled: Boolean) {
        hostShift.autoCapitalize(enabled && !editorPolicy.literal && !editorPolicy.password)
        if (::keyboard.isInitialized) keyboard.refreshShiftIndicator()
    }

    override fun reconcileAutomaticCapitalization(enabled: Boolean) {
        hostShift.reconcileAutomatic(enabled && !editorPolicy.literal && !editorPolicy.password)
        if (::keyboard.isInitialized) keyboard.refreshShiftIndicator()
    }

    override fun candidates(words: List<WordCandidate>, typedWord: DictionaryWordOffer?) {
        val revision = if (::session.isInitialized) session.candidateRevision else 0L
        if (candidateState == words && typedToSave == typedWord && displayedCandidateRevision == revision) return
        displayedCandidateRevision = revision
        candidateState = words
        typedToSave = typedWord
        if (!destroyed && ::displayBar.isInitialized) renderStrip()
    }

    override fun dictionarySaveResult(result: DictionarySaveResult) {
        val label = when (result) {
            DictionarySaveResult.SAVED -> uiText(R.string.ime_word_added_to_your_dictionary)
            DictionarySaveResult.SAVED_REFRESH_PENDING -> uiText(R.string.ime_word_saved_dictionary_refresh_pending)
            DictionarySaveResult.FAILED -> uiText(R.string.ime_could_not_add_word_try_again)
        }
        android.widget.Toast.makeText(this, label, android.widget.Toast.LENGTH_SHORT).show()
    }

    // Alternate-key popups and IME menus own their styling decisions independently.
    // Both currently inherit the function-key palette, preserving existing themes.
    private fun alternateChip(label: String, action: () -> Unit): Button {
        val theme = keyboard.theme
        val metrics = NativeUiTokens.alternateChipMetrics
        return popupChip(label, metrics, theme.text,
            popupChipSurface(theme.function, theme.functionFill, theme.border, metrics.cornerRadiusDp),
            action)
    }

    private fun menuChip(label: String, action: () -> Unit): Button {
        val theme = keyboard.theme
        val metrics = NativeUiTokens.imeMenuChipMetrics
        return popupChip(label, metrics, theme.text,
            popupChipSurface(theme.function, theme.functionFill, theme.border, metrics.cornerRadiusDp),
            action)
    }

    private fun popupChip(
        label: String,
        metrics: PopupChipMetrics,
        textColor: Int,
        surface: android.graphics.drawable.Drawable,
        action: () -> Unit,
    ): Button =
        Button(uiContext).apply {
            text = label
            isAllCaps = false
            textSize = metrics.textSizeSp
            minWidth = dp(metrics.minimumWidthDp)
            minimumWidth = dp(metrics.minimumWidthDp)
            minimumHeight = 0
            setTextColor(textColor)
            background = surface
            tag = keyboard.theme
            setPadding(dp(metrics.horizontalPaddingDp), 0, dp(metrics.horizontalPaddingDp), 0)
            setOnClickListener { action() }
            layoutParams = LinearLayout.LayoutParams(-2, -1).apply { marginEnd = dp(metrics.endMarginDp) }
        }

    private fun popupChipSurface(
        color: Int,
        fill: ThemeFill,
        borderColor: Int,
        cornerRadiusDp: Int,
    ): android.graphics.drawable.RippleDrawable =
        android.graphics.drawable.RippleDrawable(
            android.content.res.ColorStateList.valueOf(0x33ffffff),
            ThemeSurface(color, fill, dp(cornerRadiusDp).toFloat(), borderColor, dp(1).toFloat()),
            null,
        )

    private fun refreshTypography() {
        if (!::keyboard.isInitialized) return
        keyboard.typography = KeyboardTypography.read(prefs, keyboard.theme.appearance.typography)
        if (::displayBar.isInitialized) displayBar.appearance(keyboard.theme, keyboard.typography)
    }

    private fun copyFromBar() {
        if (!session.copy())
            android.widget.Toast.makeText(
                    this,
                    uiText(R.string.ime_select_text_to_copy),
                    android.widget.Toast.LENGTH_SHORT,
                )
                .show()
    }

    private fun pasteFromBar() {
        if (session.paste() != true)
            android.widget.Toast.makeText(
                    this,
                    uiText(R.string.ime_paste_unavailable),
                    android.widget.Toast.LENGTH_SHORT,
                )
                .show()
    }

    private fun renderStrip() {
        if (destroyed) return
        if (!::displayBar.isInitialized) return
        if (searching) {
            renderSearchStrip()
            return
        }
        val mode: KeyboardDisplayBar.Mode
        val items: List<KeyboardDisplayBar.Item>
        // Swipe alternatives are part of direct gesture input, even in a field that
        // disables ordinary typed-word suggestions. TypingSession suppresses those
        // corrections and learning separately.
        if (!editorPolicy.literal && (candidateState.isNotEmpty() || typedToSave != null)) {
            mode = KeyboardDisplayBar.Mode.CANDIDATES
            items = buildList {
                typedToSave?.let { offer ->
                    add(KeyboardDisplayBar.Item("+ ${offer.word}", { session.saveTypedWord(offer) },
                        description = uiText(R.string.ime_add_word_description, offer.word), saveWord = true))
                }
                val revision = displayedCandidateRevision
                candidateState.forEach { candidate ->
                    add(KeyboardDisplayBar.Item(candidate.word, { session.choose(candidate, revision) }))
                }
            }
        } else if (normalDictionaryField() && recognitionCache.ready(language) == null) {
            mode = KeyboardDisplayBar.Mode.STATUS
            items =
                if (recognitionCache.unavailable(language))
                    listOf(
                        KeyboardDisplayBar.Item(
                            uiText(R.string.ime_dictionary_unavailable, language.name),
                            {
                                recognitionCache.warm(language)
                                renderStrip()
                            },
                        )
                    )
                else listOf(KeyboardDisplayBar.Item(uiText(R.string.ime_dictionary_loading, language.name), {}, false))
        } else {
            displayBar.appearance(keyboard.theme, keyboard.typography)
            displayBar.renderTools(listOf(
                buildList {
                    if (!editorPolicy.password && !editorPolicy.raw) {
                        add(KeyboardDisplayBar.Item(uiText(R.string.ime_emoji), { openPicker("emoji") }))
                        add(KeyboardDisplayBar.Item(uiText(R.string.action_copy), ::copyFromBar))
                    }
                    add(KeyboardDisplayBar.Item(uiText(R.string.action_paste), ::pasteFromBar))
                },
                if (editorPolicy.password || editorPolicy.raw) emptyList() else listOf(
                    KeyboardDisplayBar.Item(uiText(R.string.symbol_unicode), { openPicker("unicode") }),
                    KeyboardDisplayBar.Item(uiText(R.string.symbol_emotes), { openPicker("emotes") }),
                ),
                listOf(
                    KeyboardDisplayBar.Item(uiText(R.string.ime_language), { showLanguageMenu() }, description = uiText(R.string.ime_language_description, language.name)),
                    KeyboardDisplayBar.Item(uiText(R.string.ime_layout), { showLayoutMenu() }, description = uiText(R.string.ime_layout_description, uiContext.layoutLabel(layoutOverride))),
                    KeyboardDisplayBar.Item(uiText(R.string.settings_title), {
                        startActivity(Intent(this@RatsKeyIme, SetupActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
                    }),
                ),
                if (prefs.getBoolean(KeyboardDisplayBar.SYSTEM_CONTROLS_KEY, true)) listOf(
                    KeyboardDisplayBar.Item(uiText(R.string.keyboard_select), {
                        getSystemService(InputMethodManager::class.java).showInputMethodPicker()
                    }),
                    KeyboardDisplayBar.Item(uiText(R.string.keyboard_hide), { requestHideSelf(0) }),
                ) else emptyList(),
            ))
            return
        }
        displayBar.appearance(keyboard.theme, keyboard.typography)
        displayBar.render(mode, items)
    }

    private fun switchLanguage() {
        val previous = prefs.getString("previous_language", "en") ?: "en"
        if (previous != language.code) setLanguage(layouts.language(previous))
        else showLanguageMenu()
    }

    private fun showLanguageMenu() =
        menu(
            uiText(R.string.keyboard_language),
            layouts.languages.map { value -> value.name to { setLanguage(value) } },
            language.name,
        )

    private fun showLayoutMenu() {
        val choices =
            if (language.latin) KeyboardSelection.choices
            else mapOf("default" to uiContext.layoutLabel("default"))
        menu(
            uiText(R.string.keyboard_layout),
            choices.map { (key, _) ->
                uiContext.layoutLabel(key) to
                    {
                        selection.selectLayout(key)
                        applySelection()
                    }
            },
            uiContext.layoutLabel(layoutOverride),
        )
    }

    private fun setLanguage(value: Language) {
        selection.selectLanguage(value)
        applySelection()
    }

    private fun applySelection() {
        if (destroyed || !::keyboard.isInitialized) return
        val next = selection.current()
        if (next.language.code == language.code && next.layout == layoutOverride) return
        if (keyboard.hasActiveInteraction) {
            if (!selectionScheduled) {
                selectionScheduled = true
                keyboard.postDelayed(selectionAction, 16)
            }
            return
        }
        dismissPopup()
        if (!searching) closePicker()
        keyboard.resetTouches()
        symbols = 0
        shift.reset()
        activeSession?.changeLanguage(next.language)
        if (!searching) hostSessionLanguageCode = next.language.code
        language = next.language
        layoutOverride = next.layout
        recognitionCache.warm(language)
        renderLayout()
        renderStrip()
    }

    private fun menu(
        title: String,
        actions: List<Pair<String, () -> Unit>>,
        selected: String? = null,
    ) {
        if (!::keyboard.isInitialized || !keyboard.isAttachedToWindow) return
        dismissPopup()
        val column =
            LinearLayout(uiContext).apply {
                orientation = LinearLayout.VERTICAL
                setPadding(dp(8), dp(8), dp(8), dp(8))
            }
        val window =
            PopupWindow(column, (keyboard.width - dp(16)).coerceAtLeast(dp(220)), -2, false).apply {
                setBackgroundDrawable(
                    android.graphics.drawable.GradientDrawable().apply {
                        setColor(keyboard.theme.deck)
                        cornerRadius = dp(NativeUiTokens.imeMenuPanelCornerDp).toFloat()
                        setStroke(dp(1), keyboard.theme.border)
                    }
                )
                elevation = 0f
                isOutsideTouchable = true
                inputMethodMode = PopupWindow.INPUT_METHOD_NOT_NEEDED
            }
        val header =
            LinearLayout(uiContext).apply {
                gravity = Gravity.CENTER_VERTICAL
                isBaselineAligned = false
            }
        header.addView(
            android.widget.TextView(uiContext).apply {
                text = title
                textSize = 18f
                gravity = Gravity.CENTER_VERTICAL
                setTextColor(keyboard.theme.text)
                setPadding(dp(8), 0, 0, 0)
            },
            LinearLayout.LayoutParams(0, dp(48), 1f).apply { gravity = Gravity.CENTER_VERTICAL },
        )
        header.addView(
            menuChip(uiText(R.string.action_close)) { window.dismiss() },
            LinearLayout.LayoutParams(dp(76), dp(48)),
        )
        column.addView(header)
        actions.chunked(2).forEach { items ->
            val row = LinearLayout(uiContext).apply { isBaselineAligned = false }
            items.forEach { (label, action) ->
                row.addView(
                    menuChip(label) {
                            window.dismiss()
                            action()
                        }
                        .apply {
                            textSize = 15f
                            if (label == selected) {
                                setTextColor(keyboard.theme.accent)
                                isSelected = true
                            }
                        },
                    LinearLayout.LayoutParams(0, dp(54), 1f).apply {
                        setMargins(dp(2), dp(2), dp(2), dp(2))
                    },
                )
            }
            if (items.size == 1) row.addView(View(uiContext), LinearLayout.LayoutParams(0, 1, 1f))
            column.addView(row)
        }
        popup = window
        window.setOnDismissListener { if (popup === window) popup = null }
        window.showAtLocation(
            keyboard,
            Gravity.BOTTOM or Gravity.CENTER_HORIZONTAL,
            0,
            keyboard.height,
        )
    }

    private fun dismissPopup() {
        popup?.dismiss()
        popup = null
    }

    private fun openPicker(mode: String) {
        if (!::root.isInitialized || editorPolicy.password || editorPolicy.raw) return
        requestUi(UiEvent.OpenBrowser(SymbolSection.fromMode(mode)))
    }

    private fun requestUi(event: UiEvent) {
        val before = ui.state.mode
        val result = ui.request(event, ::keyboard.isInitialized && keyboard.hasActiveInteraction)
        if (result == TransitionResult.APPLIED) applyUiMode(before)
        if (result == TransitionResult.DEFERRED && !settleScheduled) {
            settleScheduled = true
            keyboard.postDelayed(settleAction, 16)
        }
    }

    private fun settleUi() {
        settleScheduled = false
        if (destroyed || !::keyboard.isInitialized) return
        if (keyboard.hasActiveInteraction) {
            settleScheduled = true
            keyboard.postDelayed(settleAction, 16)
            return
        }
        val before = ui.state.mode
        if (ui.gesturesSettled() == TransitionResult.APPLIED) applyUiMode(before)
    }

    private fun applyUiMode(before: UiMode) {
        if (!::root.isInitialized) return
        val mode = ui.state.mode
        if (before != mode) {
            dismissPopup()
            picker?.dismissManagementPopup()
            filteredPicker?.dismissManagementPopup()
        }
        if (before is UiMode.Searching && mode !is UiMode.Searching) {
            expandedDraft = if (mode is UiMode.Filtered) queryConnection?.snapshot() else null
            endSearch()
        }
        if (before is UiMode.Filtered && mode !is UiMode.Filtered) removeFilteredPicker()
        when (mode) {
            UiMode.Typing -> {
                expandedDraft = null
                removePicker()
                renderLayout()
                renderStrip()
            }
            is UiMode.Browsing -> {
                expandedDraft = null
                if (picker == null || (picker?.currentMode != mode.section.mode &&
                        (before !is UiMode.Searching || before.creatingEmote))) {
                    removePicker()
                    createPicker(mode.section)
                }
                picker?.refreshCollections()
                picker?.visibility = View.VISIBLE
                keyboard.clearVirtualKeyFocus()
                keyboard.visibility = View.GONE
                displayBar.visibility = View.GONE
            }
            is UiMode.Searching -> {
                // A deferred Add request may settle after a same-editor privacy policy change.
                if (mode.creatingEmote && (!editorPolicy.symbolHistoryAllowed ||
                        mode.editingEmote?.let { emotes.editIssue(it, it) != null } == true)) {
                    requestUi(UiEvent.Back)
                    return
                }
                picker?.visibility = View.GONE
                displayBar.visibility = View.VISIBLE
                keyboard.visibility = View.VISIBLE
                val restored = if (mode.creatingEmote) {
                    (mode.editingEmote ?: mode.templateEmote)?.let { text ->
                        SearchQueryConnection.Snapshot(text, text.length, text.length, -1, -1)
                    }
                } else expandedDraft
                expandedDraft = null
                if (mode.creatingEmote) showEmoteDraftEditor(mode, restored?.text.orEmpty())
                beginSearch(restored)
                renderLayout()
                renderStrip()
                if (restored != null) searchQueryChanged(restored.text)
            }
            is UiMode.Filtered -> {
                picker?.visibility = View.GONE
                keyboard.clearVirtualKeyFocus()
                keyboard.visibility = View.GONE
                displayBar.visibility = View.GONE
                createFilteredPicker(mode.priority)
            }
        }
    }

    private fun createPicker(section: SymbolSection) {
        pickerHeight = (keyboard.height + displayBar.height).coerceAtLeast(dp(180))
        val epoch = ui.state.editorEpoch
        val panel = SymbolPicker(
            uiContext, section.mode, keyboard.theme,
            { value ->
                if (ui.canInsertSymbol(epoch) && !editorPolicy.password && ui.state.mode is UiMode.Browsing) {
                    session.insertSymbol(value)
                } else false
            },
            { if (ui.canInsertSymbol(epoch)) requestUi(UiEvent.Close) },
            startSearch = { if (ui.canInsertSymbol(epoch) && ui.state.mode is UiMode.Browsing) requestUi(UiEvent.OpenSearch) },
            onSectionChanged = { if (ui.canInsertSymbol(epoch)) ui.request(UiEvent.ChangeSection(SymbolSection.fromMode(it))) },
            allowHistory = { ui.canInsertSymbol(epoch) && editorPolicy.symbolHistoryAllowed },
            createEmote = {
                if (ui.canInsertSymbol(epoch) && editorPolicy.symbolHistoryAllowed &&
                    ui.state.mode == UiMode.Browsing(SymbolSection.EMOTES)) requestUi(UiEvent.CreateEmote)
            },
            editEmote = { original -> requestEmoteDraft(epoch, original, editing = true) },
            templateEmote = { original -> requestEmoteDraft(epoch, original, editing = false) },
            allowEmoteCopy = { ui.canInsertSymbol(epoch) && !editorPolicy.password && !editorPolicy.raw },
            onEmoteLibraryChanged = { if (ui.canInsertSymbol(epoch) && searchUsed) searchPipeline.clear() },
        )
        picker = panel
        root.addView(panel, LinearLayout.LayoutParams(-1, pickerHeight))
    }

    private fun createFilteredPicker(priority: SymbolSection) {
        val draft = expandedDraft ?: return
        removeFilteredPicker()
        val epoch = ui.state.editorEpoch
        val panel = SymbolPicker(
            uiContext, priority.mode, keyboard.theme,
            { value ->
                if (ui.canInsertSymbol(epoch) && !editorPolicy.password && ui.state.mode is UiMode.Filtered)
                    session.insertSymbol(value)
                else false
            },
            { if (ui.canInsertSymbol(epoch)) requestUi(UiEvent.Close) },
            startSearch = { if (ui.canInsertSymbol(epoch) && ui.state.mode is UiMode.Filtered) requestUi(UiEvent.OpenSearch) },
            onSectionChanged = { if (ui.canInsertSymbol(epoch)) ui.request(UiEvent.ChangeSection(SymbolSection.fromMode(it))) },
            searchQuery = draft.text,
            allowHistory = { ui.canInsertSymbol(epoch) && editorPolicy.symbolHistoryAllowed },
            editEmote = { original -> requestEmoteDraft(epoch, original, editing = true) },
            templateEmote = { original -> requestEmoteDraft(epoch, original, editing = false) },
            allowEmoteCopy = { ui.canInsertSymbol(epoch) && !editorPolicy.password && !editorPolicy.raw },
            onEmoteLibraryChanged = { if (ui.canInsertSymbol(epoch) && searchUsed) searchPipeline.clear() },
        )
        filteredPicker = panel
        root.addView(panel, LinearLayout.LayoutParams(-1, pickerHeight))
    }

    private fun requestEmoteDraft(epoch: Long, original: String, editing: Boolean) {
        if (!ui.canInsertSymbol(epoch) || !editorPolicy.symbolHistoryAllowed) return
        if (editing && emotes.editIssue(original, original) != null) return
        requestUi(if (editing) UiEvent.EditEmote(original) else UiEvent.UseEmoteTemplate(original))
    }

    private fun removeFilteredPicker() {
        val panel = filteredPicker ?: return
        filteredPicker = null
        panel.close()
        if (::root.isInitialized) root.removeView(panel)
    }

    private fun showEmoteDraftEditor(mode: UiMode.Searching, initialText: String) {
        val epoch = ui.state.editorEpoch
        val editor = EmoteDraftEditor(uiContext, keyboard.theme,
            if (mode.editingEmote != null) R.string.picker_emote_edit_title
            else R.string.picker_emote_add_title, initialText)
        emoteDraftEditor = editor
        displayBar.visibility = View.GONE
        root.addView(editor, 0, LinearLayout.LayoutParams(-1, draftEditorHeight()).apply {
            setMargins(dp(6), dp(6), dp(6), dp(4))
        })
        fun ownsDraft() = emoteDraftEditor === editor && ui.state.editorEpoch == epoch &&
            ui.state.mode == mode
        fun active() = ownsDraft() && editorPolicy.symbolHistoryAllowed
        editor.onChanged = { if (active()) queryConnection?.notifyExternalChange() }
        editor.onPaste = {
            if (!active() || keyboard.hasActiveInteraction) false
            else {
                queryConnection?.flushChanges()
                val pasted = querySession?.paste() == true
                if (!pasted) android.widget.Toast.makeText(this,
                    uiText(R.string.picker_emote_paste_failed, EmoteCatalog.MAX_TEXT_LENGTH), android.widget.Toast.LENGTH_SHORT).show()
                pasted
            }
        }
        editor.onCancel = { if (ownsDraft()) requestUi(UiEvent.Back) }
        editor.onSave = {
            if (active() && !keyboard.hasActiveInteraction) {
                val text = queryConnection?.text
                if (text != null && emoteDraftIssue(mode, text) == null) {
                    val original = mode.editingEmote
                    val saved = if (original == null) emotes.save(text) else emotes.replace(original, text)
                    if (saved) {
                        if (original != null && original != text) recents.remove("emotes", original)
                        if (searchUsed) searchPipeline.clear()
                        requestUi(UiEvent.Back)
                        picker?.showCreatedEmote(text)
                    } else {
                        android.widget.Toast.makeText(this, uiText(R.string.picker_emote_change_failed),
                            android.widget.Toast.LENGTH_SHORT).show()
                        renderStrip()
                    }
                }
            }
        }
        editor.focusEditor()
    }

    private fun draftEditorHeight(): Int {
        val keyboardHeight = keyboard.height.takeIf { it > 0 }
            ?: (pickerHeight - dp(NativeUiTokens.imeToolbarHeightDp)).coerceAtLeast(0)
        val available = resources.displayMetrics.heightPixels - keyboardHeight - dp(56)
        return available.coerceIn(dp(100), dp(280))
    }

    private fun resizeEmoteDraftEditor() {
        val editor = emoteDraftEditor ?: return
        val height = draftEditorHeight()
        if (editor.layoutParams.height != height) {
            editor.layoutParams = editor.layoutParams.apply { this.height = height }
        }
    }

    private fun emoteDraftIssue(mode: UiMode.Searching, text: String): EmoteCatalog.SaveIssue? {
        val original = mode.editingEmote
        return if (original == null) emotes.issue(text) else emotes.editIssue(original, text)
    }

    private fun renderEmoteDraft(mode: UiMode.Searching, text: String) {
        val issue = emoteDraftIssue(mode, text)
        val allowed = editorPolicy.symbolHistoryAllowed
        val message = when {
            !allowed -> uiText(R.string.ime_emote_unavailable)
            issue == EmoteCatalog.SaveIssue.BLANK -> null // The native field already supplies a hint.
            issue == EmoteCatalog.SaveIssue.DUPLICATE -> uiText(R.string.ime_emote_duplicate)
            issue == EmoteCatalog.SaveIssue.TOO_LONG -> uiText(R.string.ime_emote_too_long, EmoteCatalog.MAX_TEXT_LENGTH)
            issue == EmoteCatalog.SaveIssue.MISSING -> uiText(R.string.picker_emote_missing)
            issue == EmoteCatalog.SaveIssue.INVALID_TEXT -> uiText(R.string.picker_emote_invalid_text)
            else -> null
        }
        emoteDraftEditor?.setValidation(message, allowed && issue == null)
    }

    private fun beginSearch(initial: SearchQueryConnection.Snapshot? = null) {
        if (querySession != null) return
        languageAtSearch = language
        layoutAtSearch = layoutOverride
        queryShift.reset()
        querySymbols = 0
        queryCandidates = emptyList()
        searchGroups = emptyList()
        resultQuery = null
        searchPending = false
        fun acknowledge(old: SearchQueryConnection.Snapshot, new: SearchQueryConnection.Snapshot) {
            querySession?.updateSelection(old.selectionStart, old.selectionEnd,
                new.selectionStart, new.selectionEnd, new.composingStart, new.composingEnd)
        }
        val draft = emoteDraftEditor
        val epoch = ui.state.editorEpoch
        lateinit var connection: SearchQueryConnection
        connection = SearchQueryConnection(this,
            onChanged = { old, new ->
                acknowledge(old, new)
                if (old.text != new.text) searchQueryChanged(new.text) else renderStrip()
            }, onRawKeySelectionChanged = ::acknowledge,
            initial = initial,
            externalBuffer = draft?.editable,
            pasteText = if (draft == null) null else {
                {
                    if (emoteDraftEditor !== draft || queryConnection !== connection ||
                        ui.state.editorEpoch != epoch || !editorPolicy.symbolHistoryAllowed ||
                        (ui.state.mode as? UiMode.Searching)?.creatingEmote != true) null
                    else runCatching {
                        // Only an explicit Paste action reads the clipboard. No history,
                        // URI coercion, monitoring, or host-editor forwarding.
                        val clip = getSystemService(ClipboardManager::class.java)?.primaryClip
                        if (clip != null && clip.itemCount > 0) clip.getItemAt(0).text else null
                    }.getOrNull()
                }
            },
            onSubmit = {
                // Finish the current batch before changing the input destination.
                keyboard.post {
                    if (queryConnection === connection && searching) {
                        val mode = ui.state.mode as? UiMode.Searching
                        if (mode?.creatingEmote == false && connection.text.isNotBlank())
                            requestUi(UiEvent.ExpandSearch)
                    }
                }
            })
        queryConnection = connection
        querySession = TypingSession({ queryConnection }, recognitionCache, object : TypingSession.Observer {
            override fun candidates(words: List<WordCandidate>, typedWord: DictionaryWordOffer?) {
                queryCandidates = words
                renderStrip()
            }
            override fun autoCapitalize(enabled: Boolean) {
                queryShift.autoCapitalize(enabled)
                keyboard.refreshShiftIndicator()
            }
            override fun reconcileAutomaticCapitalization(enabled: Boolean) {
                queryShift.reconcileAutomatic(enabled)
                keyboard.refreshShiftIndicator()
            }
        }).apply {
            updateTypingPreferences(TypingPreferences(normal = FormattingOptions(
                spaceAfterSwipe = draft == null, spaceAfterPunctuation = false,
                capitalize = false, correctTypedWords = false, doubleSpacePeriod = false)))
            begin(EditorInfo().apply {
                inputType = android.text.InputType.TYPE_CLASS_TEXT or android.text.InputType.TYPE_TEXT_FLAG_NO_SUGGESTIONS
                if (draft != null) inputType = inputType or android.text.InputType.TYPE_TEXT_FLAG_MULTI_LINE
                imeOptions = EditorInfo.IME_FLAG_NO_PERSONALIZED_LEARNING or
                    (if (draft == null) EditorInfo.IME_ACTION_SEARCH
                    else EditorInfo.IME_ACTION_NONE or EditorInfo.IME_FLAG_NO_ENTER_ACTION)
                initialSelStart = initial?.selectionStart ?: 0
                initialSelEnd = initial?.selectionEnd ?: 0
            }, language)
        }
    }

    private fun endSearch(updateHostLanguage: Boolean = true) {
        if (symbolDragRoute?.query == true) {
            clearSymbolRoute()
            if (::keyboard.isInitialized) keyboard.resetTouches()
        }
        if (searchUsed) searchPipeline.clear()
        querySession?.end()
        querySession = null
        val draft = emoteDraftEditor
        emoteDraftEditor = null
        draft?.detachCallbacks()
        queryConnection?.close()
        queryConnection = null
        if (draft != null && ::root.isInitialized) root.removeView(draft)
        if (::displayBar.isInitialized) {
            displayBar.clearRetainedItems()
            displayBar.visibility = View.VISIBLE
        }
        queryCandidates = emptyList()
        searchGroups = emptyList()
        resultQuery = null
        searchPending = false
        if (languageAtSearch?.code != language.code || layoutAtSearch != layoutOverride) {
            hostShift.reset()
            hostSymbols = 0
        }
        if (updateHostLanguage && hostSessionLanguageCode != language.code) {
            session.changeLanguage(language)
            hostSessionLanguageCode = language.code
        }
        languageAtSearch = null
        layoutAtSearch = null
    }

    private fun searchQueryChanged(text: String) {
        val mode = ui.state.mode as? UiMode.Searching ?: return
        val token = ui.searchChanged() ?: return
        if (mode.creatingEmote) {
            // Local draft edits never run the symbol-search pipeline.
            renderStrip()
            return
        }
        searchUsed = true
        searchPending = text.isNotBlank()
        searchGroups = emptyList()
        resultQuery = null
        renderStrip()
        searchPipeline.request(text, mode.priority) { groups, complete ->
            if (!ui.acceptsSearch(token)) return@request
            val append = resultQuery == text
            searchGroups = groups
            resultQuery = text
            searchPending = !complete
            renderSearchStrip(preservePosition = append)
        }
    }

    private fun renderSearchStrip(preservePosition: Boolean = false) {
        val connection = queryConnection ?: return
        val epoch = ui.state.editorEpoch
        val revision = ui.state.searchRevision
        val snapshot = connection.snapshot()
        val draftMode = (ui.state.mode as? UiMode.Searching)?.takeIf { it.creatingEmote }
        if (draftMode != null) {
            renderEmoteDraft(draftMode, snapshot.text)
            return
        }
        val cursor = snapshot.selectionEnd.coerceIn(0, snapshot.text.length)
        val first = minOf(snapshot.selectionStart, snapshot.selectionEnd).coerceIn(0, snapshot.text.length)
        val last = maxOf(snapshot.selectionStart, snapshot.selectionEnd).coerceIn(0, snapshot.text.length)
        val queryLabel = if (first == last) snapshot.text.substring(0, cursor) + "│" + snapshot.text.substring(cursor)
            else snapshot.text.substring(0, first) + "⟦" + snapshot.text.substring(first, last) + "⟧" + snapshot.text.substring(last)
        val items = buildList {
            add(KeyboardDisplayBar.Item("‹", { requestUi(UiEvent.Back) }, description = uiText(R.string.ime_back_to_symbols)))
            add(KeyboardDisplayBar.Item(queryLabel, {}, false, description = uiText(R.string.ime_symbol_query_description, queryLabel)))
            if ((ui.state.mode as? UiMode.Searching)?.priority == SymbolSection.EMOTES &&
                editorPolicy.symbolHistoryAllowed && snapshot.text.isNotBlank())
                add(KeyboardDisplayBar.Item(uiText(R.string.ime_save_emote), {
                    if (editorPolicy.symbolHistoryAllowed && queryConnection === connection &&
                        ui.state.searchRevision == revision && connection.text == snapshot.text && !keyboard.hasActiveInteraction) {
                        emotes.save(snapshot.text)
                        if (searchUsed) searchPipeline.clear()
                        searchQueryChanged(snapshot.text)
                    }
                }, enabled = emotes.issue(snapshot.text) == null))
            if (queryCandidates.isNotEmpty()) {
                add(KeyboardDisplayBar.Item(uiText(R.string.ime_words), {}, false, sectionHeading = true))
                queryCandidates.forEach { candidate ->
                    add(KeyboardDisplayBar.Item(candidate.word, { if (queryConnection === connection && ui.state.searchRevision == revision && connection.text == snapshot.text && !keyboard.hasActiveInteraction) querySession?.choose(candidate) }))
                }
            }
            searchGroups.takeIf { resultQuery == snapshot.text }.orEmpty().forEach { group ->
                add(KeyboardDisplayBar.Item(uiContext.symbolSectionLabel(group.section), {}, false, sectionHeading = true))
                if (group.entries.isEmpty())
                    add(KeyboardDisplayBar.Item(if (group.unavailable) uiText(R.string.symbol_unavailable) else uiText(R.string.ime_no_matches), {}, false))
                // The strip is a preview; Enter opens the full independently paged grid.
                group.entries.take(12).forEach { entry ->
                    val label = if (group.section == SymbolSection.EMOTES)
                        EmoteCatalog.compactPreview(entry.text) else entry.text
                    add(KeyboardDisplayBar.Item(label, {
                        if (ui.canInsertSymbol(epoch) && ui.state.searchRevision == revision && queryConnection === connection && connection.text == snapshot.text && !editorPolicy.password && !keyboard.hasActiveInteraction) {
                            if (session.insertSymbol(entry.text) && editorPolicy.symbolHistoryAllowed)
                                recents.record(group.section.mode, entry)
                        }
                    }, description = entry.description, symbolResult = group.section != SymbolSection.EMOTES))
                }
            }
            if (searchPending) add(KeyboardDisplayBar.Item(uiText(R.string.ime_searching), {}, false))
        }
        displayBar.appearance(keyboard.theme, keyboard.typography)
        displayBar.render(KeyboardDisplayBar.Mode.SEARCH, items, preservePosition)
    }

    private fun removePicker() {
        removeFilteredPicker()
        expandedDraft = null
        val panel = picker ?: return
        picker = null
        panel.close()
        if (::root.isInitialized) root.removeView(panel)
        if (::displayBar.isInitialized) displayBar.visibility = View.VISIBLE
        if (::keyboard.isInitialized) keyboard.visibility = View.VISIBLE
    }

    private fun closePicker(updateHostLanguage: Boolean = true) {
        if (::keyboard.isInitialized) keyboard.removeCallbacks(settleAction)
        settleScheduled = false
        ui.request(UiEvent.Close)
        if (querySession != null) endSearch(updateHostLanguage)
        removePicker()
    }

    override fun onKeyDown(keyCode: Int, event: android.view.KeyEvent): Boolean {
        if (keyCode == android.view.KeyEvent.KEYCODE_BACK &&
            (picker?.dismissManagementPopup() == true || filteredPicker?.dismissManagementPopup() == true)) return true
        if (keyCode == android.view.KeyEvent.KEYCODE_BACK && popup?.isShowing == true) {
            dismissPopup()
            return true
        }
        if (keyCode == android.view.KeyEvent.KEYCODE_BACK && ui.state.mode != UiMode.Typing) {
            requestUi(UiEvent.Back)
            return true
        }
        return super.onKeyDown(keyCode, event)
    }
}
