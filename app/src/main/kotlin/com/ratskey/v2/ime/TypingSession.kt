package com.ratskey.v2.ime

import com.ratskey.v2.diagnostics.DiagnosticGeometryMode
import com.ratskey.v2.diagnostics.Diagnostics
import com.ratskey.v2.diagnostics.DiagnosticMetric
import android.view.KeyEvent
import android.os.Build
import android.view.inputmethod.EditorInfo
import android.view.inputmethod.ExtractedTextRequest
import android.view.inputmethod.InputConnection
import com.ratskey.engine.GestureTrace
import com.ratskey.engine.DictionaryWordKey
import com.ratskey.engine.KeyboardGeometry
import com.ratskey.engine.RecognitionResult
import com.ratskey.engine.WordCandidate
import com.ratskey.engine.WordRecognitionEngine
import com.ratskey.v2.data.AdaptiveWordPreferences
import com.ratskey.v2.layout.Language
import com.ratskey.v2.ui.KeyTap
import com.ratskey.v2.ui.TouchBatch

/** The serial binds a rendered + chip to one exact editor word occurrence. */
data class DictionaryWordOffer(val word: String, val serial: Long)

/**
 * Owns one editor's composing state. Input and recognition execute in order on the input thread,
 * against a dictionary snapshot already prepared off-thread.
 */
class TypingSession(
    private val connection: () -> InputConnection?,
    private val cache: RecognitionCache,
    private val observer: Observer,
    adaptivePreferences: AdaptiveWordPreferences? = null,
) {
    interface Observer {
        fun candidates(words: List<WordCandidate>, typedWord: DictionaryWordOffer?)

        fun autoCapitalize(enabled: Boolean)

        fun dictionarySaveResult(result: DictionarySaveResult) {}

        fun editorActionPerformed(action: Int) {}
    }

    private val selection = SelectionState()
    private val adaptive = AdaptiveSwipeLearning(adaptivePreferences)
    private val hostSession = adaptivePreferences != null
    private val ledger = SwipeEvaluationLedger()
    private var recalled: SwipeEvaluationLedger.Entry? = null
    private var evaluationCandidates = emptyList<WordCandidate>()
    private var evaluationRevision = 0L
    private var recallOnCursorAck = false
    var candidateRevision = 0L
        private set
    private fun publishCandidates(words: List<WordCandidate>, offer: DictionaryWordOffer?) {
        candidateRevision++
        observer.candidates(words, offer)
    }
    private val trackpad =
        CursorTrackpad(::activeConnection, { diagnosticEligible },
            geometryExperiment = {
                if (diagnosticEligible) Diagnostics.geometryMode()
                else DiagnosticGeometryMode.PLATFORM_DEFAULT
            }) { start, end ->
            val editor = writableConnection() ?: return@CursorTrackpad false
            val accepted = remoteAccepted { editor.setSelection(start, end) } && activeConnection() === editor
            if (accepted) selection.expectTrackpadSelection(start, end)
            accepted
        }
    private var composing = ""
    private var manualComposition = false
    private var compositionAccepted = false
    private var explicitAlternate = false
    private var compositionNeedsRestore = false
    private var reportedComposition = false
    // A false/throwing composition operation does not prove that the host discarded
    // its span. Never retransmit the uncertain prefix or overwrite a residual span.
    private var compositionUncertain = false

    private data class EditorIdentity(
        val packageName: String?,
        val fieldId: Int,
        val inputType: Int,
    )

    private var identity: EditorIdentity? = null
    private var editorConnection: InputConnection? = null
    private fun activeConnection(): InputConnection? =
        connection()?.takeIf { identity != null && it === editorConnection }
    private fun hasEditor() = activeConnection() != null
    private fun writableConnection(): InputConnection? =
        if (compositionUncertain) null else activeConnection()

    // Recovery is attempted only at a new user action, not a second step of the
    // failed gesture. Finalization does not retransmit any buffered IME text.
    private fun readyForEdit(): Boolean {
        val editor = activeConnection() ?: return false
        if (!compositionUncertain) return true
        if (!remoteAccepted(editor::finishComposingText) || activeConnection() !== editor) return false
        compositionUncertain = false
        selection.acceptUnknownUpdate()
        return true
    }

    // Only aggregate outcomes and durations; never record an operation's arguments or private editor events.
    private val diagnosticEligible: Boolean
        get() = hostSession && !policy.password && editorOptions and EditorInfo.IME_FLAG_NO_PERSONALIZED_LEARNING == 0

    private inline fun remoteAccepted(operation: () -> Boolean): Boolean {
        val start = Diagnostics.timer(diagnosticEligible)
        val accepted = try { operation() } catch (_: RuntimeException) {
            if (start != 0L) Diagnostics.record(DiagnosticMetric.IPC_EXCEPTION)
            false
        }
        if (start != 0L) {
            Diagnostics.record(if (accepted) DiagnosticMetric.ACCEPTED else DiagnosticMetric.REJECTED)
            Diagnostics.elapsed(DiagnosticMetric.IPC_DURATION, start)
        }
        return accepted
    }

    private fun uncertainComposition() {
        if (diagnosticEligible) Diagnostics.record(DiagnosticMetric.UNCERTAIN_COMPOSITION)
        compositionUncertain = true
        selection.acceptUnknownUpdate()
        clearLocal()
    }

    /** Input-view callbacks can return without a fresh onStartInput. Never reuse ended state. */
    fun matchesEditor(info: EditorInfo): Boolean =
        hasEditor() && editorOptions == info.imeOptions &&
            identity == EditorIdentity(info.packageName, info.fieldId, info.inputType)
    private val traces = mutableListOf<GestureTrace>()
    private var swipeComplete = false
    private enum class PendingSpace { SWIPE, PUNCTUATION }
    private var pendingSpace: PendingSpace? = null
    private var currentCandidates = emptyList<WordCandidate>()
    private var rawSwipeCandidates = emptyList<WordCandidate>()

    private data class CompletedCorrection(
        val text: String,
        val delimiter: String,
        val literalWord: String? = null,
        val cursor: Int = -1,
    )

    private data class SaveTarget(
        val offer: DictionaryWordOffer,
        val languageCode: String,
        val cursor: Int,
        val activeComposition: Boolean,
        val expectedSuffix: String,
        val delimiter: String,
    )
    private var completedCorrection: CompletedCorrection? = null
    private var saveTarget: SaveTarget? = null
    private var saveSerial = 0L
    private var pendingDictionarySave: Long? = null
    private var language: Language? = null
    private var geometry: KeyboardGeometry? = null
    private var policy = EditorPolicy(true, false, false, false, false)
    private var editorOptions = 0
    private var typingPreferences = TypingPreferences()
    private var formatting = typingPreferences.effective(policy)

    fun updateAdaptiveRankingEnabled(enabled: Boolean) {
        updateTypingPreferences(typingPreferences.copy(adaptiveWordRanking = enabled))
    }

    private val adaptiveEligible: Boolean
        get() = identity != null && typingPreferences.adaptiveAllowed(policy)

    /** The current preference generation also scopes future transient editor evaluations. */
    internal val adaptiveResetRevision: Long
        get() = adaptive.revision

    /** Keep the existing editor text intact when ranking preferences change. */
    private fun refreshSwipeRanking() {
        val lang = language?.code ?: return
        if (!swipeComplete || rawSwipeCandidates.isEmpty() || currentCandidates.isEmpty()) return
        val ranked = adaptive.rank(lang, rawSwipeCandidates, adaptiveEligible)
        if (ranked != currentCandidates) {
            currentCandidates = ranked
            publishCandidates(ranked, null)
        }
    }

    fun updateTypingPreferences(value: TypingPreferences, applyModeChange: Boolean = true) {
        val reset = typingPreferences.adaptiveResetRevision != value.adaptiveResetRevision
        val rankingChanged = reset || typingPreferences.adaptiveWordRanking != value.adaptiveWordRanking
        if (reset) {
            adaptive.cancel()
            clearLedger()
        }
        // A live terminal-mode switch may finish the present composition once. At the
        // start of a new editor, however, the current connection may already be somebody
        // else's input connection. Never finalize the previous editor through that one.
        val nextPolicy = identity?.takeIf { applyModeChange && policy.classless }?.let {
            EditorPolicy.from(it.inputType, editorOptions, value.rawLiteralMode)
        }
        if (nextPolicy != null && nextPolicy.raw != policy.raw) {
            trackpad.end()
            if (hasEditor()) finishWord() else clearLocal()
            clearLedger()
            policy = nextPolicy
            observer.autoCapitalize(false)
        }
        typingPreferences = value
        if (trackpad.active && !value.gestureAllowed(FieldGesture.TRACKPAD, policy)) trackpad.end()
        adaptive.setEnabled(value.adaptiveWordRanking)
        refreshFormatting()
        if (rankingChanged) {
            if (recalled != null) restoreEvaluation(selection.cursorEnd)
            else refreshSwipeRanking()
        }
    }

    private fun refreshFormatting() {
        formatting = typingPreferences.effective(policy)
        when (pendingSpace) {
            PendingSpace.SWIPE -> if (!formatting.spaceAfterSwipe) pendingSpace = null
            PendingSpace.PUNCTUATION -> if (!formatting.spaceAfterPunctuation) pendingSpace = null
            null -> Unit
        }
    }

    fun begin(info: EditorInfo, language: Language) {
        identity = null
        editorConnection = null
        compositionUncertain = false
        trackpad.end()
        clearLedger()
        clearLocal()
        selection.reset(info.initialSelStart, info.initialSelEnd)
        policy = EditorPolicy.from(info, typingPreferences.rawLiteralMode)
        refreshFormatting()
        identity = EditorIdentity(info.packageName, info.fieldId, info.inputType)
        editorConnection = connection()
        this.language = language
        editorOptions = info.imeOptions
        observer.autoCapitalize(
            formatting.capitalize && language.capitalization && info.initialSelStart == 0
        )
    }

    /** Resume only a verified normal editor; never carry state across password boundaries. */
    fun resume(info: EditorInfo, language: Language): Boolean {
        trackpad.end()
        clearLedger()
        // Restarted or reconfigured editors must not finalize older preference events.
        adaptive.cancel()
        // Android may create a new RemoteInputConnection wrapper even on a real
        // restart. Only this authoritative lifecycle callback (or begin) can bind
        // that replacement; ordinary edits require the previously bound owner.
        val owner = connection() ?: return false
        val newWrapper = owner !== editorConnection
        val next = EditorPolicy.from(info, typingPreferences.rawLiteralMode)
        val sameEditor = this.language?.code == language.code &&
            identity == EditorIdentity(info.packageName, info.fieldId, info.inputType) &&
            selection.canResume(info.initialSelStart, info.initialSelEnd)
        if (sameEditor && policy.classless && next.classless && policy.raw != next.raw) {
            val editor = activeConnection()
            if (!policy.literal && composing.isNotEmpty() && editor != null &&
                info.initialSelEnd >= 0 && info.initialSelStart == info.initialSelEnd &&
                editor.getTextBeforeCursor(composing.length, 0)?.toString() == composing)
                if (activeConnection() === editor) remoteAccepted(editor::finishComposingText)
            // Do not flush uncertain text through a new connection. Caller starts a
            // fresh local session and UI policy without replaying any previous input.
            return false
        }
        if (
            policy.literal ||
                next.literal ||
                this.language?.code != language.code ||
                identity != EditorIdentity(info.packageName, info.fieldId, info.inputType) ||
                !selection.canResume(info.initialSelStart, info.initialSelEnd)
        )
            return false
        if (policy.learning != next.learning) {
            // Never finalize the old editor through a newly delivered wrapper.
            if (newWrapper) return false
            // Never carry a private composing word or its traces into a newly learning editor,
            // or retain a public save target when the same editor becomes private.
            val editor = activeConnection()
            if (composing.isNotEmpty() && editor != null) {
                val proven = info.initialSelEnd >= 0 && info.initialSelStart == info.initialSelEnd &&
                    verifiedSpan(editor, info.initialSelEnd - composing.length, composing, info.initialSelEnd, false)
                if (!proven || activeConnection() !== editor || !remoteAccepted(editor::finishComposingText))
                    compositionUncertain = true
            }
            clearLocal()
            if (compositionUncertain) selection.acceptUnknownUpdate() else selection.finishComposition()
            policy = next
            refreshFormatting()
            editorOptions = info.imeOptions
            return activeConnection() === owner
        }
        if (composing.isNotEmpty()) {
            val cursor = if (info.initialSelEnd >= 0) info.initialSelEnd else selection.cursorEnd
            if (cursor < composing.length) return false
            // A text match alone is not proof of position; require both when a
            // normal editor reissues its connection. Classless terminals often
            // expose only the local composition buffer, not absolute history.
            val spanMatches = if (newWrapper && !policy.classless)
                verifiedSpan(owner, cursor - composing.length, composing, cursor, boundaries = false)
            else runCatching {
                owner.getTextBeforeCursor(composing.length, 0)?.toString() == composing
            }.getOrDefault(false)
            if (!spanMatches || connection() !== owner) return false
            selection.restoreComposition(cursor, composing.length)
            compositionNeedsRestore = true
        } else if (newWrapper) {
            clearLocal()
            selection.reset(info.initialSelStart, info.initialSelEnd)
        }
        if (connection() !== owner) return false
        editorConnection = owner
        policy = next
        refreshFormatting()
        refreshSwipeRanking()
        if (saveTarget != null) {
            saveTarget = null
            refreshDictionaryOffer(force = true)
        }
        editorOptions = info.imeOptions
        return activeConnection() === owner
    }

    /**
     * Some editors drop their composing span during a restart despite retaining the text. Restore a
     * verified span before replacing it, never append a second copy of the prefix.
     */
    private fun reconcileComposition(replaceCompleted: Boolean = false) {
        if (!compositionNeedsRestore || policy.literal || (swipeComplete && !replaceCompleted))
            return
        compositionNeedsRestore = false
        if (composing.isEmpty()) return
        val editor = activeConnection() ?: return clearLocal()
        val start = selection.compositionOrigin ?: return uncertainComposition()
        val end = selection.cursorEnd
        // Some terminals only expose a composing buffer, not absolute offsets.
        val spanMatches = if (policy.classless)
            runCatching { editor.getTextBeforeCursor(composing.length, 0)?.toString() == composing }.getOrDefault(false)
        else verifiedSpan(editor, start, composing, end, boundaries = false)
        if (!spanMatches || activeConnection() !== editor || !remoteAccepted { editor.setComposingRegion(start, end) }) {
            // A missing/changed span is not permission to replace unrelated text.
            uncertainComposition()
        }
    }

    fun end() {
        identity = null
        editorConnection = null
        compositionUncertain = false
        trackpad.end()
        clearLedger()
        clearLocal()
    }

    /** The framework already finalized composition when temporarily hiding the view. */
    fun discardHiddenComposition() {
        selection.finishComposition()
        clearLocal()
    }

    fun setGeometry(value: KeyboardGeometry?) {
        geometry = value
    }

    fun changeLanguage(value: Language) {
        run {
            finishWord()
            clearLedger()
            language = value
            pendingSpace = null
            observer.autoCapitalize(false)
        }
    }

    private fun clearLedger() {
        ledger.clear()
        evaluationCandidates = emptyList()
        recallOnCursorAck = false
        if (recalled != null) clearCandidates()
    }

    private val recallEligible get() = hostSession && dictionarySaveEligible

    private fun clearLocal() {
        adaptive.cancel()
        evaluationCandidates = emptyList()
        recallOnCursorAck = false
        composing = ""
        manualComposition = false
        compositionAccepted = false
        explicitAlternate = false
        compositionNeedsRestore = false
        reportedComposition = false
        traces.clear()
        swipeComplete = false
        pendingSpace = null
        clearCandidates()
    }

    private fun clearCandidates(notify: Boolean = true) {
        recalled = null
        candidateRevision++
        currentCandidates = emptyList()
        rawSwipeCandidates = emptyList()
        completedCorrectionsReset()
        if (notify) publishCandidates(emptyList(), null)
    }

    private fun completedCorrectionsReset() {
        completedCorrection = null
        saveTarget = null
        pendingDictionarySave = null
    }

    private val dictionarySaveEligible: Boolean
        get() = identity != null && policy.learning && !policy.literal && !policy.address

    /** Call when a dictionary becomes ready or manual text changes; no gesture scan is needed. */
    fun refreshDictionaryOffer(force: Boolean = false) {
        val old = saveTarget
        val lang = language
        val engine = lang?.let(cache::ready)
        val active = manualComposition && compositionAccepted && !swipeComplete && composing.isNotEmpty()
        val correction = completedCorrection
        val word = if (active) composing else correction?.literalWord
        val cursor = if (active) selection.cursorEnd else correction?.cursor ?: -1
        val delimiter = if (active) "" else correction?.delimiter.orEmpty()
        val expected = if (active) composing else correction?.text.orEmpty() + delimiter
        saveTarget =
            if (dictionarySaveEligible && pendingDictionarySave == null && lang != null &&
                engine != null && word != null && DictionaryWordKey.isSwipeable(word, lang.rules.mapping) &&
                !engine.containsWord(word) && cursor >= expected.length &&
                selection.canResume(cursor, cursor)
            ) {
                val existing = old?.takeIf {
                    it.offer.word == word && it.languageCode == lang.code &&
                        it.cursor == cursor && it.activeComposition == active &&
                        it.expectedSuffix == expected && it.delimiter == delimiter
                }
                existing ?: SaveTarget(DictionaryWordOffer(word, ++saveSerial), lang.code,
                    cursor, active, expected, delimiter)
            } else null
        if (force || old != saveTarget) publishCandidates(currentCandidates, saveTarget?.offer)
    }

    private fun manualCandidatesChanged() {
        clearCandidates(notify = false)
        refreshDictionaryOffer(force = true)
    }

    private inline fun recognize(
        operation: (WordRecognitionEngine) -> RecognitionResult,
        result: (RecognitionResult?) -> Unit,
    ) {
        val engine = language?.let(cache::ready)
        val start = Diagnostics.timer(diagnosticEligible)
        val recognized = if (engine == null) null else runCatching { operation(engine) }.getOrNull()
        if (start != 0L) {
            Diagnostics.record(when {
                engine == null -> DiagnosticMetric.RECOGNITION_UNAVAILABLE
                recognized == null -> DiagnosticMetric.RECOGNITION_FAILURE
                else -> DiagnosticMetric.RECOGNITION_READY
            })
            Diagnostics.elapsed(DiagnosticMetric.RECOGNITION_DURATION, start)
        }
        result(recognized)
    }

    fun batch(batch: TouchBatch) {
        if (!readyForEdit()) return
        run {
            reconcileComposition()
            if (writableConnection() == null) return@run
            if (!policy.literal && batch.gesture && batch.traces.isNotEmpty()) {
                if (!prepareNextWord()) return@run
                val input = (traces + batch.traces).distinctBy { it.tag }
                recognize({ it.analyze(input) }) { result ->
                    val raw = result?.candidates.orEmpty()
                    val lang = language?.code.orEmpty()
                    val revision = adaptive.revision
                    val choices = adaptive.rank(lang, raw, adaptiveEligible)
                    if (choices.isNotEmpty()) {
                        completedCorrectionsReset()
                        composing = choices.first().word
                        manualComposition = false
                        val composed = composeText(composing)
                        if (!composed) {
                            selection.finishComposition()
                            clearLocal()
                            return@run
                        }
                        adaptive.start(lang, composing, adaptiveEligible, revision)
                        swipeComplete = true
                        pendingSpace = if (formatting.spaceAfterSwipe) PendingSpace.SWIPE else null
                        traces.clear()
                        currentCandidates = choices
                        rawSwipeCandidates = raw
                        evaluationCandidates = if (composed && recallEligible) raw else emptyList()
                        evaluationRevision = revision
                        publishCandidates(choices, null)
                    } else {
                        // A failed swipe never invents a dictionary word.
                        batch.taps.filter { it.trace?.keys?.size == 1 }.forEach(::tap)
                    }
                }
            } else {
                batch.taps.forEach(::tap)
            }
        }
    }

    private fun tap(tap: KeyTap) {
        val code = tap.key.spec.code
        when (code) {
            -5 -> delete()
            -111 -> cursor(-1)
            -112 -> cursor(1)
            10 -> enter()
            else -> {
                if (code < 0 || !Character.isValidCodePoint(code)) return
                val value = if (tap.capital) Character.toUpperCase(code) else code
                val char = String(Character.toChars(value))
                insert(char, tap.trace)
            }
        }
    }

    fun explicitText(value: String) {
        if (!readyForEdit()) return
        run {
            reconcileComposition()
            if (writableConnection() == null) return@run
            if (policy.literal) commitText(value)
            else {
                if (!prepareNextWord()) return@run
                val geo = geometry
                val lang = language
                if (letterOrMarkText(value)) {
                    if (geo != null && lang != null) value.forEachIndexed { i, char ->
                        WordRecognitionEngine.typedTrace(
                                android.os.SystemClock.uptimeMillis() + i,
                                geo,
                                char,
                                lang.rules.mapping,
                            )
                            ?.let { traces.add(it) }
                    }
                    composing += value
                    manualComposition = true
                    if (composeText(composing)) manualCandidatesChanged()
                } else {
                    finishWord()
                    commitText(value)
                    pendingSpace = null
                }
            }
        }
    }

    /**
     * Commits one explicitly selected catalog item literally, even when all its characters are
     * letters. Unlike ordinary explicit typing, it cannot become a recognition trace or later
     * correction candidate. Preserve the established pending swipe/punctuation spacing.
     *
     * Returns true only if the editor accepted the symbol commit; callers may then record a
     * recent symbol. An ended session or protected editor always rejects it.
     */
    fun insertSymbol(value: String): Boolean {
        if (value.isEmpty() || policy.password || policy.raw || !readyForEdit()) return false
        val editorIdentity = identity ?: return false
        val editor = activeConnection() ?: return false
        reconcileComposition()
        if (!policy.literal) {
            if (!prepareNextWord()) return false
            finishWord()
        }
        // Defensive recheck after observer callbacks during composition cleanup.
        if (activeConnection() !== editor || identity != editorIdentity || policy.password || policy.raw) return false
        return commitText(value)
    }

    fun insertAlternate(value: String) {
        if (!readyForEdit()) return
        reconcileComposition()
        if (writableConnection() == null) return
        if (policy.literal) {
            commitText(value)
            return
        }
        if (value.length == 1 && value[0] in language?.nonletters.orEmpty()) {
            insert(value, null)
            return
        }
        if (letterOrMarkText(value)) {
            // Keep deliberately selected marks attached to their base letter and do not silently
            // autocorrect an explicitly selected accent away when a delimiter is typed.
            if (value.length == 1) insert(value, null) else explicitText(value)
            explicitAlternate = true
        } else explicitText(value)
    }

    private fun letterOrMarkText(value: String): Boolean {
        if (value.isEmpty()) return false
        var index = 0
        while (index < value.length) {
            val code = value.codePointAt(index)
            if (!Character.isLetter(code) && !DictionaryWordKey.isMark(code)) return false
            index += Character.charCount(code)
        }
        return true
    }

    private fun insert(value: String, trace: GestureTrace?) {
        if (writableConnection() == null) return
        if (policy.literal) {
            commitText(value)
            return
        }
        val wordPart =
            value.codePointCount(0, value.length) == 1 &&
                (letterOrMarkText(value) ||
                    (value.length == 1 && composing.isNotEmpty() && value[0] in language?.nonletters.orEmpty()))
        if (wordPart) {
            if (!prepareNextWord()) return
            composing += value
            manualComposition = true
            if (trace != null) traces.add(trace)
            else if (value.length == 1 && Character.isLetter(value[0])) {
                val geo = geometry
                val lang = language
                if (geo != null && lang != null)
                    WordRecognitionEngine.typedTrace(
                            android.os.SystemClock.uptimeMillis(),
                            geo,
                            value[0],
                            lang.rules.mapping,
                        )
                        ?.let(traces::add)
            }
            if (composeText(composing)) manualCandidatesChanged()
        } else {
            // Explicit spaces satisfy pending automatic spacing without duplication.
            val typed = composing
            val manual = manualComposition && !swipeComplete && compositionAccepted
            val geo = geometry
            val input = traces.toList()
            if (
                policy.suggestions &&
                    (!policy.address || formatting.correctTypedWords) &&
                    !swipeComplete &&
                    geo != null &&
                    input.isNotEmpty() &&
                    (typed.length > 1 || typed == "i")
            ) {
                recognize({ it.correct(input, geo, typed) }) { result ->
                    val choices = result?.candidates.orEmpty()
                    if (
                        formatting.correctTypedWords &&
                            language?.rules?.mapping?.let { DictionaryWordKey.isSwipeable(typed, it) } == true &&
                            !explicitAlternate &&
                            // French source lexicon tokenizes elisions separately; never
                            // replace a manually entered contraction with an unrelated word.
                            !(language?.code in setOf("fr", "it") &&
                                '\'' in typed &&
                                result?.wordFound == null) &&
                            choices.isNotEmpty() &&
                            typed.none {
                                Character.getType(it) == Character.NON_SPACING_MARK.toInt()
                            }
                    ) {
                        composing = choices.first().word
                        if (!composeText(composing)) return@recognize
                    }
                    val committed = composing
                    val accepted = compositionAccepted
                    val finished = finishWord()
                    if (committed.isNotEmpty() && !finished) return@recognize
                    val delimiterCommitted = commitDelimiter(value)
                    if (!delimiterCommitted) return@recognize
                    currentCandidates = choices
                    completedCorrection = CompletedCorrection(committed, value,
                        typed.takeIf { manual && accepted && finished && delimiterCommitted }, selection.cursorEnd)
                    refreshDictionaryOffer(force = true)
                }
            } else {
                val finished = finishWord(acceptSwipe = true)
                val delimiterCommitted = commitDelimiter(value)
                if (manual && finished && delimiterCommitted) {
                    completedCorrection = CompletedCorrection(typed, value, typed, selection.cursorEnd)
                    refreshDictionaryOffer(force = true)
                }
            }
        }
    }

    private fun prepareNextWord(): Boolean {
        recallOnCursorAck = false
        if (recalled != null) clearCandidates()
        if (swipeComplete && !finishWord(keepSpace = true, acceptSwipe = true)) return false
        if (pendingSpace != null) {
            pendingSpace = null
            if (!commitText(" ")) return false
        }
        return writableConnection() != null
    }

    private fun finishWord(keepSpace: Boolean = false, acceptSwipe: Boolean = false): Boolean {
        recallOnCursorAck = false
        val editor = activeConnection()
        val word = composing
        val lang = language?.code.orEmpty()
        val editorIdentity = identity
        val origin = selection.compositionOrigin
        val cursor = selection.cursorEnd
        val learning = adaptiveEligible && adaptive.pending
        val remembering = recallEligible && evaluationCandidates.isNotEmpty() &&
            evaluationRevision == adaptive.revision
        // Share the bounded exact-span verification between acceptance and recall.
        val verify = acceptSwipe && swipeComplete && compositionAccepted &&
            (learning || remembering) && editor != null && origin != null &&
            origin + word.length == cursor && selection.canResume(cursor, cursor) &&
            verifiedSpan(editor, origin, word, cursor, boundaries = false)
        val finished = word.isNotEmpty() && editor != null && activeConnection() === editor &&
            remoteAccepted(editor::finishComposingText)
        if (word.isNotEmpty() && !finished && activeConnection() === editor && editor != null)
            compositionUncertain = true
        val accepted = verify && finished && activeConnection() === editor &&
            identity == editorIdentity && language?.code == lang &&
            verifiedSpan(editor!!, origin!!, word, cursor, boundaries = false)
        if (accepted && remembering && recallEligible && evaluationRevision == adaptive.revision)
            ledger.add(origin!!, word, evaluationCandidates, evaluationRevision)
        evaluationCandidates = emptyList()
        if (accepted && learning && adaptiveEligible) adaptive.finish(lang, word, true)
        else adaptive.cancel()
        if (compositionUncertain) selection.acceptUnknownUpdate() else selection.finishComposition()
        composing = ""
        manualComposition = false
        compositionAccepted = false
        explicitAlternate = false
        compositionNeedsRestore = false
        reportedComposition = false
        traces.clear()
        swipeComplete = false
        if (!keepSpace) pendingSpace = null
        clearCandidates()
        return finished
    }

    private fun verifiedWord(editor: InputConnection, word: String): Boolean =
        activeConnection() === editor && word.isNotEmpty() && runCatching {
            editor.getSelectedText(0).isNullOrEmpty() &&
                editor.getTextBeforeCursor(word.length, 0)?.toString() == word && activeConnection() === editor
        }.getOrDefault(false)

    private fun commitDelimiter(value: String): Boolean {
        val editor = writableConnection() ?: return false
        val previous = if (formatting.doubleSpacePeriod && value == " ")
            runCatching { editor.getTextBeforeCursor(2, 0)?.toString().orEmpty() }.getOrDefault("")
        else ""
        if (writableConnection() !== editor) return false
        if (
            formatting.doubleSpacePeriod && value == " " &&
                previous.length == 2 &&
                previous.last() == ' ' &&
                previous.first().isLetterOrDigit() &&
                verifiedCursor(editor, selection.cursorEnd) && verifiedWord(editor, previous)
        ) {
            // Replace the verified trailing space in a single commit. A rejected
            // deletion must never leave a duplicated period or consume user text.
            val accepted = replaceVerifiedSuffix(editor, selection.cursorEnd, " ", ". ")
            if (accepted) observer.autoCapitalize(formatting.capitalize && language?.capitalization == true)
            return accepted
        } else {
            val accepted = commitText(value)
            if (!accepted) return false
            val sentence = value in listOf(".", "!", "?", "؟")
            if (formatting.spaceAfterPunctuation && (sentence || value in listOf(",", ":", ";", "،", "؛")))
                pendingSpace = PendingSpace.PUNCTUATION
            if (sentence && formatting.capitalize && language?.capitalization == true)
                observer.autoCapitalize(true)
            return accepted
        }
    }

    fun choose(candidate: WordCandidate, revision: Long = candidateRevision) {
        if (revision != candidateRevision || !readyForEdit()) return
        run {
            recalled?.let {
                if (candidate in currentCandidates) replaceEvaluation(it, candidate)
                return@run
            }
            reconcileComposition(replaceCompleted = true)
            if (writableConnection() == null) return@run
            if (policy.literal || candidate !in currentCandidates) return@run
            val editor = activeConnection() ?: return@run
            if (swipeComplete) {
                val previous = composing
                val valid = verifiedCursor(editor, selection.cursorEnd) && verifiedWord(editor, previous)
                if (recallEligible && !valid) {
                    clearCandidates()
                    return@run
                }
                composing = candidate.word
                val composed = composeText(composing)
                adaptive.choose(language?.code.orEmpty(), previous, composing,
                    valid && composed && adaptiveEligible)
            } else {
                val correction = completedCorrection ?: return@run
                val previous = correction.text + correction.delimiter
                // A selection change or an app rewrite invalidates the old range.
                if (!selection.canResume(correction.cursor, correction.cursor) ||
                    !replaceVerifiedSuffix(editor, correction.cursor, previous, candidate.word + correction.delimiter)) {
                    clearCandidates()
                    return@run
                }
            }
            clearCandidates()
        }
    }

    fun saveTypedWord(offer: DictionaryWordOffer) {
        val target = saveTarget ?: return
        if (!readyForEdit() || saveTarget != target) return
        val lang = language ?: return
        if (target.offer != offer || target.languageCode != lang.code || !dictionarySaveEligible)
            return
        val engine = cache.ready(lang) ?: return
        if (engine.containsWord(offer.word)) {
            refreshDictionaryOffer()
            return
        }
        reconcileComposition(replaceCompleted = true)
        if (saveTarget != target) return
        val editor = activeConnection() ?: return
        val editorIdentity = identity
        if (!selection.canResume(target.cursor, target.cursor) || !verifiedCursor(editor, target.cursor) ||
            !verifiedWord(editor, target.expectedSuffix)
        ) {
            clearCandidates()
            return
        }
        val replacement = offer.word + target.delimiter
        val preserved = if (target.activeComposition) {
            finishWord()
        } else if (target.expectedSuffix == replacement) true
        else replaceVerifiedSuffix(editor, target.cursor, target.expectedSuffix, replacement)
        if (!preserved || activeConnection() !== editor || identity != editorIdentity ||
            !dictionarySaveEligible || language?.code != lang.code ||
            !verifiedCursor(editor, selection.cursorEnd) || !verifiedWord(editor, replacement)
        ) {
            clearCandidates()
            observer.dictionarySaveResult(DictionarySaveResult.FAILED)
            return
        }
        clearCandidates()
        // Retain a verified literal suffix only while this explicit save is in-flight, permitting
        // a retry after a failed persistence operation without re-adding or changing the text.
        completedCorrection = CompletedCorrection(offer.word, target.delimiter, offer.word, selection.cursorEnd)
        pendingDictionarySave = offer.serial
        cache.save(lang, offer.word) { result ->
            if (pendingDictionarySave == offer.serial && identity == editorIdentity &&
                language?.code == lang.code && dictionarySaveEligible
            ) {
                pendingDictionarySave = null
                if (result == DictionarySaveResult.FAILED) refreshDictionaryOffer(force = true)
                else clearCandidates()
                observer.dictionarySaveResult(result)
            }
        }
    }

    /** A matching suffix alone is insufficient: the user may have moved to an identical word. */
    private fun verifiedCursor(editor: InputConnection, cursor: Int): Boolean =
        verifiedSelection(editor, cursor, cursor)

    private fun verifiedSelection(editor: InputConnection, start: Int, end: Int): Boolean = runCatching {
        if (Build.VERSION.SDK_INT >= 31) {
            val surrounding = editor.getSurroundingText(0, 0, 0)
            if (surrounding != null && surrounding.offset >= 0) {
                return@runCatching surrounding.offset.toLong() + surrounding.selectionStart == start.toLong() &&
                    surrounding.offset.toLong() + surrounding.selectionEnd == end.toLong()
            }
        }
        val extracted = editor.getExtractedText(ExtractedTextRequest().apply {
            hintMaxChars = 256
            hintMaxLines = 4
        }, 0) ?: return@runCatching false
        extracted.startOffset >= 0 && extracted.selectionStart >= 0 &&
            extracted.startOffset.toLong() + extracted.selectionStart == start.toLong() &&
            extracted.startOffset.toLong() + extracted.selectionEnd == end.toLong()
    }.getOrDefault(false)

    /** One bounded snapshot checks actual absolute selection and exact text; older APIs use
     * the existing extracted-text offset check and a bounded before/after query. */
    private fun verifiedSpan(
        editor: InputConnection,
        start: Int,
        word: String,
        cursor: Int,
        boundaries: Boolean,
    ): Boolean = runCatching {
        if (start < 0 || word.isEmpty() || cursor.toLong() !in start.toLong()..(start.toLong() + word.length))
            return@runCatching false
        val leftLength = cursor - start
        val rightLength = word.length - leftLength
        val extra = if (boundaries) 2 else 0
        val surrounding = if (Build.VERSION.SDK_INT >= 31)
            editor.getSurroundingText(leftLength + extra, rightLength + extra, 0) else null
        val left: String
        val right: String
        if (Build.VERSION.SDK_INT >= 31 && surrounding != null && surrounding.offset >= 0) {
            val local = surrounding.selectionStart
            val text = surrounding.text.toString()
            if (local !in 0..text.length || local != surrounding.selectionEnd ||
                surrounding.offset.toLong() + local != cursor.toLong()
            ) return@runCatching false
            left = text.substring(0, local)
            right = text.substring(local)
        } else {
            if (!verifiedCursor(editor, cursor)) return@runCatching false
            left = if (leftLength + extra == 0) "" else
                editor.getTextBeforeCursor(leftLength + extra, 0)?.toString() ?: return@runCatching false
            right = if (rightLength + extra == 0) "" else
                editor.getTextAfterCursor(rightLength + extra, 0)?.toString() ?: return@runCatching false
        }
        if (left.length < leftLength || right.length < rightLength ||
            left.takeLast(leftLength) + right.take(rightLength) != word
        ) return@runCatching false
        if (!boundaries) return@runCatching true
        if (left.length < minOf(cursor, leftLength + 1)) return@runCatching false
        val before = left.dropLast(leftLength)
        val after = right.drop(rightLength)
        val wordPart: (Int) -> Boolean = {
            Character.isLetterOrDigit(it) || DictionaryWordKey.isMark(it) ||
                (it <= Char.MAX_VALUE.code && it.toChar() in language?.nonletters.orEmpty())
        }
        (before.isEmpty() || !wordPart(before.codePointBefore(before.length))) &&
            (after.isEmpty() || !wordPart(after.codePointAt(0)))
    }.getOrDefault(false)

    private fun verifiedEvaluation(editor: InputConnection, entry: SwipeEvaluationLedger.Entry, cursor: Int): Boolean =
        verifiedSpan(editor, entry.start, entry.word, cursor, boundaries = true)

    private fun restoreEvaluation(cursor: Int) {
        if (recalled != null) clearCandidates()
        if (!recallEligible || trackpad.active || ledger.isEmpty || composing.isNotEmpty() ||
            !selection.canResume(cursor, cursor)
        ) return
        val editor = activeConnection() ?: return
        val entry = ledger.at(cursor) ?: return
        if (entry.revision != adaptive.revision || !verifiedEvaluation(editor, entry, cursor)) {
            ledger.remove(entry)
            return
        }
        completedCorrectionsReset()
        recalled = entry
        currentCandidates = adaptive.rank(language?.code.orEmpty(), entry.alternatives, adaptiveEligible)
        publishCandidates(currentCandidates, null)
    }

    /** A single selected-span commit: never delete text before knowing replacement is accepted. */
    private fun replaceEvaluation(entry: SwipeEvaluationLedger.Entry, candidate: WordCandidate) {
        val editor = writableConnection() ?: return
        val cursor = selection.cursorEnd
        val oldIdentity = identity
        // Remote reads and selection changes can outlive the editor that began
        // them. Recheck ownership immediately before each write.
        fun ownsEditor() = writableConnection() === editor && identity == oldIdentity
        if (!recallEligible || entry.revision != adaptive.revision ||
            candidate !in entry.alternatives || !verifiedEvaluation(editor, entry, cursor) || !ownsEditor()
        ) {
            ledger.remove(entry)
            clearCandidates()
            return
        }
        if (entry.word == candidate.word) {
            clearCandidates()
            return
        }
        var committed = false
        editor.beginBatchEdit()
        try {
            if (ownsEditor() && editor.setSelection(entry.start, entry.end) &&
                ownsEditor() && recallEligible &&
                verifiedSelection(editor, entry.start, entry.end) && ownsEditor() &&
                editor.getSelectedText(0)?.toString() == entry.word && ownsEditor()
            ) {
                selection.expectSelection(entry.start, entry.end)
                committed = remoteAccepted { editor.commitText(candidate.word, 1) }
                if (committed && ownsEditor()) {
                    selection.replaceText(candidate.word.length, false)
                    if (recallEligible && entry.revision == adaptive.revision &&
                        verifiedSpan(editor, entry.start, candidate.word, entry.start + candidate.word.length,
                            boundaries = true) && ownsEditor()
                    ) {
                        ledger.replace(entry, candidate.word)
                        if (!entry.corrected && adaptiveEligible)
                            adaptive.correct(language?.code.orEmpty(), candidate.word, entry.revision)
                    } else clearLedger()
                }
            }
            if (!committed && ownsEditor()) {
                if (editor.setSelection(cursor, cursor) && ownsEditor() && verifiedCursor(editor, cursor) && ownsEditor())
                    selection.expectSelection(cursor, cursor)
                else {
                    selection.acceptUnknownUpdate()
                    clearLedger()
                }
                ledger.remove(entry)
            }
        } finally {
            editor.endBatchEdit()
            clearCandidates()
        }
    }

    private fun replaceVerifiedSuffix(
        editor: InputConnection,
        cursor: Int,
        expected: String,
        replacement: String,
    ): Boolean {
        if (cursor < expected.length || writableConnection() !== editor) return false
        editor.beginBatchEdit()
        return try {
            if (!verifiedCursor(editor, cursor) || !verifiedWord(editor, expected) ||
                writableConnection() !== editor) return false
            if (!remoteAccepted { editor.setComposingRegion(cursor - expected.length, cursor) }) {
                uncertainComposition()
                return false
            }
            if (writableConnection() !== editor) return false
            selection.restoreComposition(cursor, expected.length)
            commitText(replacement)
        } finally {
            editor.endBatchEdit()
        }
    }

    /** URL suffixes are literal, even after a composing swipe word. */
    fun appendDomainSuffix(value: String) {
        if (!readyForEdit()) return
        run {
            if (!policy.webAddress || !typingPreferences.gestureAllowed(FieldGesture.DOMAIN_PICKER, policy) ||
                value !in DomainSuffixes.values) return@run
            reconcileComposition()
            finishWord()
            commitText(value)
        }
    }

    fun punctuation(value: Char) {
        if (!readyForEdit()) return
        if (!typingPreferences.gestureAllowed(FieldGesture.PUNCTUATION, policy)) return
        reconcileComposition()
        if (writableConnection() == null) return
        insert(value.toString(), null)
    }

    fun deleteWord(bothSides: Boolean) {
        if (!readyForEdit()) return
        if (!typingPreferences.gestureAllowed(FieldGesture.WORD_DELETE, policy)) return
        val editor = writableConnection() ?: return
        // A terminal can drain its editable buffer as soon as composition finishes.
        // Delete the exact composition while it still exists, rather than committing
        // it and guessing at terminal history that the client may not expose.
        if (policy.classless && composing.isNotEmpty() && compositionAccepted) {
            reconcileComposition(replaceCompleted = true)
            if (writableConnection() !== editor) return
            if (composing.isNotEmpty() && compositionAccepted) {
                if (composeText("")) {
                    if (!remoteAccepted(editor::finishComposingText)) uncertainComposition()
                    else { selection.finishComposition(); clearLocal() }
                }
            }
            return
        }
        finishWord()
        if (writableConnection() !== editor) return
        if (!editor.getSelectedText(0).isNullOrEmpty()) {
            commitText("")
            return
        }
        val before = editor.getTextBeforeCursor(4096, 0)?.toString() ?: return
        val after = if (bothSides) editor.getTextAfterCursor(4096, 0)?.toString().orEmpty() else ""
        val (left, right) =
            WordDeletion.lengths(before, after, language?.nonletters.orEmpty(), bothSides)
        val range = verifiedEditRange(editor)
        if (left + right > 0 && writableConnection() === editor &&
            remoteAccepted { editor.deleteSurroundingText(left, right) } && activeConnection() === editor) {
            range?.let {
                if (it.first == it.second) ledger.edit(it.second - left, it.second + right, 0)
                else clearLedger()
            }
            selection.deleteBefore(left)
        }
    }

    fun deleteKey() { if (readyForEdit()) delete() }

    private fun delete() {
        if (!hasEditor()) return
        adaptive.cancel()
        recallOnCursorAck = false
        evaluationCandidates = emptyList()
        if (recalled != null) clearCandidates()
        reconcileComposition(replaceCompleted = true)
        val editor = writableConnection() ?: return
        pendingSpace = null
        if (!policy.literal && composing.isNotEmpty()) {
            val end = composing.offsetByCodePoints(composing.length, -1)
            val removedLetter = Character.isLetter(composing.codePointAt(end))
            composing = composing.substring(0, end)
            if (!composeText(composing)) return
            if (removedLetter && traces.isNotEmpty()) traces.removeAt(traces.lastIndex)
            swipeComplete = false
            if (manualComposition) manualCandidatesChanged() else clearCandidates()
            if (composing.isEmpty()) {
                manualComposition = false
                compositionAccepted = false
                explicitAlternate = false
                if (activeConnection() === editor && !remoteAccepted(editor::finishComposingText))
                    uncertainComposition()
                else selection.finishComposition()
            }
        } else {
            sendKey(KeyEvent.KEYCODE_DEL)
        }
    }

    fun beginTrackpad(): Boolean {
        trackpadDiagnostic(DiagnosticMetric.TRACKPAD_BEGIN_REQUEST)
        if (diagnosticEligible) Diagnostics.checkpointNow()
        if (!readyForEdit()) {
            trackpadDiagnostic(DiagnosticMetric.TRACKPAD_NOT_READY)
            return false
        }
        if (!typingPreferences.gestureAllowed(FieldGesture.TRACKPAD, policy)) {
            trackpadDiagnostic(DiagnosticMetric.TRACKPAD_POLICY_DENIED)
            return false
        }
        finishWord()
        if (writableConnection() == null) {
            trackpadDiagnostic(DiagnosticMetric.TRACKPAD_NOT_WRITABLE)
            return false
        }
        return trackpad.begin()
    }

    private fun trackpadDiagnostic(metric: DiagnosticMetric) {
        if (diagnosticEligible) Diagnostics.record(metric)
    }

    fun moveTrackpad(dx: Float, dy: Float, density: Float): Boolean {
        if (!hasEditor()) {
            trackpadDiagnostic(DiagnosticMetric.TRACKPAD_OWNER_CHANGED)
            return false
        }
        return trackpad.move(dx, dy, density)
    }

    fun selectTrackpad(active: Boolean) {
        if (hasEditor()) trackpad.selectMode(active)
    }

    fun edgeTrackpad(horizontal: Int, vertical: Int): Boolean {
        if (!hasEditor()) {
            trackpadDiagnostic(DiagnosticMetric.TRACKPAD_OWNER_CHANGED)
            return false
        }
        return trackpad.edge(horizontal, vertical)
    }

    val trackpadActive: Boolean
        get() = trackpad.active

    fun endTrackpad() {
        val wasActive = trackpad.active
        trackpad.end()
        if (wasActive) restoreEvaluation(selection.cursorEnd)
    }

    fun cursorAnchor(info: android.view.inputmethod.CursorAnchorInfo) {
        if (hasEditor()) trackpad.anchor(info)
    }

    private fun cursor(direction: Int) {
        finishWord()
        recallOnCursorAck = recallEligible
        sendKey(if (direction < 0) KeyEvent.KEYCODE_DPAD_LEFT else KeyEvent.KEYCODE_DPAD_RIGHT)
    }

    private fun enter() {
        finishWord(acceptSwipe = true)
        if (writableConnection() == null) return
        if (policy.raw) {
            sendKey(KeyEvent.KEYCODE_ENTER)
            return
        }
        val action = editorOptions and EditorInfo.IME_MASK_ACTION
        if (
            action != EditorInfo.IME_ACTION_NONE &&
                action != EditorInfo.IME_ACTION_UNSPECIFIED &&
                editorOptions and EditorInfo.IME_FLAG_NO_ENTER_ACTION == 0
        ) {
            val editor = activeConnection() ?: return
            val original = identity
            if (editor.performEditorAction(action)) {
                clearLedger()
                if (identity == original && activeConnection() === editor) observer.editorActionPerformed(action)
                return
            }
        }
        sendKey(KeyEvent.KEYCODE_ENTER)
    }

    private fun verifiedEditRange(editor: InputConnection?): Pair<Int, Int>? {
        recallOnCursorAck = false
        if (ledger.isEmpty) return null
        if (editor == null || !verifiedSelection(editor, selection.cursorStart, selection.cursorEnd)) {
            clearLedger()
            return null
        }
        return (selection.compositionOrigin ?: minOf(selection.cursorStart, selection.cursorEnd)) to
            maxOf(selection.cursorStart, selection.cursorEnd)
    }

    private fun composeText(value: String): Boolean {
        val editor = writableConnection()
        if (editor == null) {
            clearLocal()
            return false
        }
        val range = verifiedEditRange(editor)
        val accepted = activeConnection() === editor && remoteAccepted { editor.setComposingText(value, 1) }
        if (!accepted || activeConnection() !== editor) {
            clearLedger()
            uncertainComposition()
            return false
        }
        range?.let { ledger.edit(it.first, it.second, value.length) }
        selection.replaceText(value.length, true)
        compositionAccepted = true
        return true
    }

    private fun commitText(value: String): Boolean {
        val editor = writableConnection() ?: return false
        val range = verifiedEditRange(editor)
        val accepted = activeConnection() === editor && remoteAccepted { editor.commitText(value, 1) }
        if (accepted && activeConnection() === editor) {
            range?.let { ledger.edit(it.first, it.second, value.length) }
            selection.replaceText(value.length, false)
            return true
        }
        clearLedger()
        if (!policy.literal && selection.compositionOrigin != null) uncertainComposition()
        else selection.acceptUnknownUpdate()
        return false
    }

    private fun sendKey(code: Int) {
        val editor = writableConnection() ?: return
        if (code != KeyEvent.KEYCODE_DPAD_LEFT && code != KeyEvent.KEYCODE_DPAD_RIGHT) clearLedger()
        selection.acceptUnknownUpdate()
        remoteAccepted { editor.sendKeyEvent(KeyEvent(KeyEvent.ACTION_DOWN, code)) }
        if (activeConnection() === editor)
            remoteAccepted { editor.sendKeyEvent(KeyEvent(KeyEvent.ACTION_UP, code)) }
    }

    fun updateSelection(
        oldStart: Int,
        oldEnd: Int,
        start: Int,
        end: Int,
        candidatesStart: Int,
        candidatesEnd: Int,
    ) {
        if (!hasEditor()) return
        val external = selection.update(oldStart, oldEnd, start, end)
        if (start < 0 || start != end) recallOnCursorAck = false
        if (recallOnCursorAck && !trackpad.active && start >= 0 && start == end &&
            activeConnection()?.let { verifiedCursor(it, end) } == true
        ) {
            recallOnCursorAck = false
            if (!selection.canResume(start, end)) selection.reset(start, end)
            restoreEvaluation(end)
            return
        }
        if (!external) {
            // A valid cursor acknowledgement may report a missing composing span after restart.
            if (
                !policy.literal &&
                    composing.isNotEmpty() &&
                    selection.canResume(start, end) &&
                    start >= 0
            ) {
                val hasRegion = candidatesStart >= 0 && candidatesEnd >= 0
                if (reportedComposition && !hasRegion) compositionNeedsRestore = true
                reportedComposition = hasRegion
            }
            return
        }
        trackpad.end()
        if (!policy.literal && composing.isNotEmpty()) {
            val editor = activeConnection()
            if (editor != null && !remoteAccepted(editor::finishComposingText)) compositionUncertain = true
        }
        clearLocal()
        if (start >= 0 && start == end) restoreEvaluation(end)
    }

    fun paste(): Boolean {
        if (!readyForEdit()) return false
        finishWord()
        clearLedger()
        selection.acceptUnknownUpdate()
        return writableConnection()?.performContextMenuAction(android.R.id.paste) == true
    }

    fun copy(): Boolean {
        if (policy.password || policy.raw) return false
        val editor = activeConnection() ?: return false
        val owner = identity
        if (editor.getSelectedText(0).isNullOrEmpty() || activeConnection() !== editor ||
            identity != owner || policy.password || policy.raw) return false
        return editor.performContextMenuAction(android.R.id.copy)
    }
}
