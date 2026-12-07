package com.ratskey.v2.test

import android.content.Context
import android.os.Build
import android.os.Debug
import android.os.SystemClock
import android.text.InputType
import android.view.inputmethod.EditorInfo
import android.view.inputmethod.ExtractedText
import android.view.inputmethod.ExtractedTextRequest
import android.view.inputmethod.InputConnection
import android.view.inputmethod.InputConnectionWrapper
import android.view.inputmethod.SurroundingText
import com.ratskey.engine.TraceBuilder
import com.ratskey.engine.WordCandidate
import com.ratskey.v2.data.AdaptiveWordPreferences
import com.ratskey.v2.data.DictionaryRepository
import com.ratskey.v2.ime.DictionaryWordOffer
import com.ratskey.v2.ime.FormattingOptions
import com.ratskey.v2.ime.RecognitionCache
import com.ratskey.v2.ime.SearchQueryConnection
import com.ratskey.v2.ime.TypingPreferences
import com.ratskey.v2.ime.TypingSession
import com.ratskey.v2.layout.LayoutRepository
import com.ratskey.v2.ui.KeyTap
import com.ratskey.v2.ui.TouchBatch

/** Phase 1 acceptance cases driven through real recognition and an ephemeral Android editor. */
internal object Phase1TypingAudit {
    fun run(context: Context, resourceSoak: Boolean = false): String {
        val report = StringBuilder()
        val layouts = LayoutRepository(context)
        val language = layouts.language("en")
        val layout = layouts.build(language.alpha, 1080, 140)
        val geometry = layout.geometry
        val preferences = context.getSharedPreferences("phase1-typing-audit-dictionary", Context.MODE_PRIVATE)
        val cache = RecognitionCache(DictionaryRepository(context, preferences, useSystemDictionary = false))
        cache.warm(language)
        val deadline = SystemClock.uptimeMillis() + 10_000
        while (cache.ready(language) == null && SystemClock.uptimeMillis() < deadline) SystemClock.sleep(20)
        val engine = checkNotNull(cache.ready(language)) { "English dictionary not ready" }
        var visible = emptyList<WordCandidate>()
        var automaticCapital = false
        val observer = object : TypingSession.Observer {
            override fun candidates(words: List<WordCandidate>, typedWord: DictionaryWordOffer?) { visible = words }
            override fun autoCapitalize(enabled: Boolean) { automaticCapital = enabled }
        }
        // A host session is required for word recall; do not access the real preference store.
        val ranking = object : AdaptiveWordPreferences {
            override fun rank(language: String, candidates: List<WordCandidate>) = candidates
            override fun record(language: String, word: String, explicit: Boolean) = Unit
        }
        var editor: SearchQueryConnection? = null
        var connection: InputConnection? = null
        val session = TypingSession({ connection }, cache, observer, ranking)
        session.setGeometry(geometry)
        var tag = 100
        var time = 100L
        val plain = FormattingOptions(spaceAfterSwipe = false, capitalize = false,
            correctTypedWords = false, doubleSpacePeriod = false)
        fun reset(text: String = "", cursor: Int = text.length, formatting: FormattingOptions = plain,
                  inputType: Int = InputType.TYPE_CLASS_TEXT, options: Int = 0, fieldId: Int = 1,
                  wrap: (InputConnection) -> InputConnection = { it }) {
            session.end()
            editor?.close()
            session.updateTypingPreferences(TypingPreferences(normal = formatting, adaptiveWordRanking = false))
            editor = SearchQueryConnection(context, onChanged = { before, after ->
                session.updateSelection(before.selectionStart, before.selectionEnd, after.selectionStart,
                    after.selectionEnd, after.composingStart, after.composingEnd)
            }, initial = SearchQueryConnection.Snapshot(text, cursor, cursor, -1, -1))
            connection = wrap(checkNotNull(editor))
            session.begin(EditorInfo().apply {
                packageName = "com.ratskey.v2engine.phase1.audit"
                this.fieldId = fieldId
                this.inputType = inputType
                imeOptions = options
                initialSelStart = cursor
                initialSelEnd = cursor
            }, language)
        }
        fun expect(expected: String, cursor: Int = expected.length) {
            val current = checkNotNull(editor).snapshot()
            check(current.text == expected && current.selectionStart == cursor && current.selectionEnd == cursor) {
                "Expected '$expected' with cursor $cursor; got '${current.text}' with cursor ${current.selectionStart},${current.selectionEnd}"
            }
        }
        fun flush() = checkNotNull(editor).flushChanges()
        fun select(cursor: Int) {
            check(checkNotNull(connection).setSelection(cursor, cursor))
            flush()
        }
        fun taps(word: String, capitalizeFirst: Boolean = false, automatic: Boolean = false): List<KeyTap> =
            word.mapIndexed { index, letter ->
                val key = layout.keys.first { it.spec.code == letter.code }
                val k = key.geometry
                val start = time.also { time += 100 }
                val capital = index == 0 && capitalizeFirst
                val trace = TraceBuilder(tag++, start, geometry).apply {
                    acquire(k.x + k.width / 2f, k.y + k.height / 2f, start, capital)
                }.finish(start + 25)
                KeyTap(key, capital, trace, automaticCapital = capital && automatic)
            }
        fun type(entries: List<KeyTap>) {
            entries.forEach { tap ->
                session.batch(TouchBatch(listOf(tap), listOfNotNull(tap.trace), false))
                flush()
            }
        }
        fun space() { session.punctuation(' '); flush() }
        fun backspace() { session.deleteKey(); flush() }
        fun swipeDelete() { session.deleteWord(true); flush() } // left swipe, not held Backspace
        fun choose(word: String) {
            session.choose(visible.firstOrNull { it.word == word }
                ?: error("Candidate '$word' absent from ${visible.map { it.word }}"))
            flush()
        }
        fun gesture(letters: String, automaticCapital: Boolean = false, capitalEnd: Boolean = false): TouchBatch {
            val start = time.also { time += 500 }
            val trace = TraceBuilder(tag++, start, geometry, capitalStart = automaticCapital).let { builder ->
                letters.forEachIndexed { index, letter ->
                    val k = checkNotNull(geometry.key(letter))
                    builder.acquire(k.x + k.width / 2f, k.y + k.height / 2f, start + index * 50L, false)
                }
                builder.finish(start + letters.length * 50L, capitalEnd = capitalEnd)
            }
            val taps = if (automaticCapital) listOf(KeyTap(
                layout.keys.first { it.spec.code == letters.first().code }, true, trace, automaticCapital = true,
            )) else emptyList()
            return TouchBatch(taps, listOf(trace), true)
        }
        fun swipe(batch: TouchBatch) { session.batch(batch); flush() }
        try {
            if (resourceSoak) {
                // Isolate the warmed session from dictionary load and fixture construction. This
                // captures process allocation/GC deltas and sampled heap, not a device-wide leak verdict.
                val sample = listOf("car", "cat", "rat", "crate", "bat")
                    .asSequence().map { gesture(it) }.firstOrNull { engine.analyze(it.traces).candidates.size >= 2 }
                    ?: error("No ambiguous soak fixture")
                val sampleWord = engine.analyze(sample.traces).candidates.first().word
                reset()
                repeat(20) { swipe(sample); space() }
                val runtime = Runtime.getRuntime()
                fun liveHeap() = runtime.totalMemory() - runtime.freeMemory()
                val heapStart = liveHeap()
                var heapMax = heapStart
                val beforeStats = Debug.getRuntimeStats()
                val samplesPerSession = 128
                val sessionCount = 3
                val durations = LongArray(samplesPerSession * sessionCount)
                repeat(sessionCount) { round ->
                    reset()
                    repeat(samplesPerSession) { index ->
                        val start = System.nanoTime()
                        swipe(sample)
                        space()
                        durations[round * samplesPerSession + index] = System.nanoTime() - start
                        if (index % 16 == 15) heapMax = maxOf(heapMax, liveHeap())
                    }
                    check(editor!!.text == "$sampleWord ".repeat(samplesPerSession))
                    // 128 short entries are now comfortably under the byte budget.
                    select(1)
                    check(visible.any { it.word == sampleWord } && visible.any { it.word != sampleWord }) {
                        "Old history was unexpectedly discarded below the byte budget"
                    }
                    select((samplesPerSession - 1) * (sampleWord.length + 1) + 1)
                    check(visible.any { it.word == sampleWord } && visible.any { it.word != sampleWord }) {
                        "Newest word lost its candidates during the soak"
                    }
                }
                reset() // release all editor-local references before the final sample
                val heapEnd = liveHeap()
                val afterStats = Debug.getRuntimeStats()
                durations.sort()
                fun percentile(p: Int) = durations[(durations.size * p / 100).coerceAtMost(durations.lastIndex)] / 1e6
                fun artDelta(key: String) = beforeStats[key]?.toLongOrNull()?.let { initial ->
                    afterStats[key]?.toLongOrNull()?.minus(initial)
                }?.toString() ?: "unavailable"
                report.appendLine("PASS bounded recall under ${durations.size} committed synthetic swipes across $sessionCount sessions")
                report.appendLine(String.format(java.util.Locale.ROOT,
                    "MEASURE warmed swipe+space p50=%.3f ms p95=%.3f ms (includes detached editor and selection callbacks)",
                    percentile(50), percentile(95)))
                report.appendLine("MEASURE process sampled used heap bytes start=$heapStart max=$heapMax after-reset=$heapEnd (not a peak or retained-heap analysis)")
                report.appendLine("MEASURE process ART bytes allocated=${artDelta("art.gc.bytes-allocated")} freed=${artDelta("art.gc.bytes-freed")}; GC count=${artDelta("art.gc.gc-count")} time_ms=${artDelta("art.gc.gc-time")}")
                return report.toString().trimEnd()
            }
            // Choose a genuine typo with at least two alternatives from the bundled lexicon.
            val typo = listOf("teh", "adn", "cta", "catt", "helo", "kat", "raq", "thw", "tge", "wrod")
                .asSequence().filterNot(engine::containsWord).mapNotNull { literal ->
                    val entries = taps(literal)
                    val choices = engine.correct(entries.mapNotNull { it.trace }, geometry, literal).candidates
                    if (choices.size >= 2 && choices.first().word != literal) Triple(literal, choices, entries) else null
                }.firstOrNull() ?: error("No deterministic ambiguous spelling-correction fixture")
            val (literal, originalChoices, typoTaps) = typo
            val corrected = originalChoices.first().word
            val alternative = originalChoices.first { it.word != corrected }.word

            // RK-021: recall the original alternatives for a tapped word, without touching its neighbors.
            reset(formatting = plain.copy(correctTypedWords = true))
            type(typoTaps)
            space()
            expect("$corrected ")
            val captured = visible
            check(captured.any { it.word == alternative }) { "Typed candidate fixture not visible at commit" }
            check(session.insertSymbol("tail"))
            flush()
            expect("$corrected tail")
            select(1)
            check(captured.map { it.word }.all { old -> visible.any { it.word == old } }) {
                "Committed typed word did not restore its original alternatives: ${visible.map { it.word }}"
            }
            choose(alternative)
            check(editor!!.text == "$alternative tail") { "Typed recall replaced surrounding text" }
            report.appendLine("PASS RK-021 tapped word recall restores original candidates and replaces only that word")

            // A typed word with correction disabled is also a committed occurrence.
            reset()
            type(taps(literal))
            space()
            expect("$literal ")
            val literalChoices = visible
            check(literalChoices.isNotEmpty()) { "Manual word did not offer alternatives" }
            check(session.insertSymbol("tail"))
            flush()
            select(1)
            // One candidate slot may retain the literal itself, so require all of the
            // first fifteen original candidates rather than exceeding the ledger's cap.
            check(literalChoices.take(15).map { it.word }.all { old -> visible.any { it.word == old } }) {
                "Manual literal word did not recall its original alternatives"
            }
            choose(corrected)
            check(editor!!.text == "$corrected tail")
            report.appendLine("PASS RK-021 tapped word recall works with automatic spelling correction disabled")

            // RK-022: reverse real automatic spelling, then explicitly restore the offered correction.
            reset(formatting = plain.copy(correctTypedWords = true))
            type(taps(literal))
            space()
            expect("$corrected ")
            backspace()
            expect(literal)
            check(visible.firstOrNull()?.word == corrected) { "Undone spelling correction not the top suggestion" }
            choose(corrected)
            expect(corrected)
            backspace()
            expect(corrected.dropLast(1))
            report.appendLine("PASS RK-022 automatic spelling undo and explicit redo; subsequent Backspace is normal")

            // Capture automatic versus manually requested shift provenance on otherwise identical taps.
            reset(formatting = plain.copy(capitalize = true))
            type(taps("hello", capitalizeFirst = true, automatic = true))
            space()
            expect("Hello ")
            backspace()
            expect("hello")
            check(visible.firstOrNull()?.word == "Hello") { "Undone capitalization missing from candidates" }
            choose("Hello")
            expect("Hello")
            reset(formatting = plain.copy(capitalize = true))
            type(taps("hello", capitalizeFirst = true, automatic = false))
            space()
            expect("Hello ")
            backspace()
            expect("Hello")
            report.appendLine("PASS RK-022 automatic capitalization undo/redo preserves manually requested Shift")

            // A recognized swipe can carry automatic capitalization provenance too. Test real
            // recognizer output with first-letter and whole-word capitalization paths.
            for (wholeWord in listOf(false, true)) {
                val capitalGesture = listOf("car", "cat", "rat", "crate", "apple", "bat")
                    .asSequence().map { gesture(it, automaticCapital = true, capitalEnd = wholeWord) }
                    .firstOrNull { candidateBatch ->
                        engine.analyze(candidateBatch.traces).candidates.firstOrNull()?.word?.let { result ->
                            result.length > 1 && result != result.lowercase(java.util.Locale.ROOT)
                        } == true
                    } ?: error("No capitalized swipe fixture")
                val capitalWord = engine.analyze(capitalGesture.traces).candidates.first().word
                val lowerWord = if (wholeWord) capitalWord.lowercase(java.util.Locale.ROOT)
                    else capitalWord.replaceFirstChar { it.lowercase(java.util.Locale.ROOT) }
                reset(formatting = plain.copy(capitalize = true, spaceAfterSwipe = true))
                swipe(capitalGesture)
                expect(capitalWord)
                space() // the actual delimiter, rather than only the deferred swipe-space preference
                expect("$capitalWord ")
                backspace()
                expect(lowerWord)
                check(visible.firstOrNull()?.word == capitalWord) { "Undo of capitalized swipe did not offer its redo" }
                choose(capitalWord)
                expect(capitalWord)

                reset(formatting = plain.copy(capitalize = true, spaceAfterSwipe = false))
                swipe(capitalGesture)
                expect(capitalWord)
                backspace() // no trailing space exists, so perform an ordinary character deletion
                expect(capitalWord.dropLast(1))
            }
            report.appendLine("PASS RK-022 capitalized swipe undo/redo after actual Space; without delimiter Backspace deletes one character")

            // Ambiguous real swipe, then revisit it after unrelated text: existing swipe behavior must still work.
            val apple = gesture("apple")
            val appleChoices = engine.analyze(apple.traces).candidates
            check(appleChoices.isNotEmpty()) { "Swipe fixture failed" }
            val word = appleChoices.first().word
            reset()
            swipe(apple)
            expect(word)
            space()
            expect("$word ")
            val ambiguousSwipe = listOf("car", "cat", "rat", "crate", "apple", "bat", "helo")
                .asSequence().map { gesture(it) }.firstOrNull { engine.analyze(it.traces).candidates.size >= 2 }
                ?: error("No ambiguous swipe fixture")
            val swipeChoices = engine.analyze(ambiguousSwipe.traces).candidates
            val swipeWord = swipeChoices.first().word
            reset()
            swipe(ambiguousSwipe)
            space()
            expect("$swipeWord ")
            check(session.insertSymbol("tail"))
            flush()
            select(1)
            check(visible.any { it.word == swipeWord } && visible.any { it.word != swipeWord })
            val swipeAlternative = visible.first { it.word != swipeWord }.word
            choose(swipeAlternative)
            check(editor!!.text == "$swipeAlternative tail")
            report.appendLine("PASS RK-021 previous swipe candidate recall still preserves neighboring text")

            // Backspace through a following word and its delimiter, without losing
            // the earlier verified occurrence. Deleting into the word invalidates it.
            reset()
            swipe(ambiguousSwipe)
            space()
            check(session.insertSymbol("tail"))
            flush()
            repeat(5) { backspace() }
            expect(swipeWord)
            check(visible.any { it.word == swipeWord } && visible.any { it.word != swipeWord }) {
                "Backspace to a word boundary did not recall its alternatives"
            }
            backspace()
            expect(swipeWord.dropLast(1))
            check(visible.isEmpty()) { "Edited word retained stale alternatives" }
            report.appendLine("PASS RK-021 Backspace preserves other occurrences and recalls at a word boundary")

            reset()
            swipe(ambiguousSwipe)
            space()
            // A supplementary cluster is deleted as a unit, then the delimiter.
            check(session.insertSymbol("😀"))
            flush()
            backspace()
            expect("$swipeWord ")
            backspace()
            expect(swipeWord)
            check(visible.any { it.word != swipeWord })
            report.appendLine("PASS RK-021 grapheme deletion preserves verified recall")

            reset(inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_FLAG_MULTI_LINE,
                options = EditorInfo.IME_ACTION_NONE)
            swipe(ambiguousSwipe)
            val enter = layout.keys.first { it.spec.code == 10 }
            session.batch(TouchBatch(listOf(KeyTap(enter, false, null)), emptyList(), false))
            flush()
            expect("$swipeWord\n")
            check(session.insertSymbol("tail"))
            flush()
            select(1)
            check(visible.any { it.word == swipeWord } && visible.any { it.word != swipeWord }) {
                "Multiline Enter erased history"
            }
            report.appendLine("PASS RK-021 multiline Enter preserves history")

            reset("hello", formatting = plain.copy(capitalize = true))
            session.punctuation('?')
            flush()
            expect("hello?")
            check(automaticCapital)
            space()
            backspace()
            expect("hello?")
            check(automaticCapital) { "Deleting a space after punctuation removed automatic Shift" }
            backspace()
            expect("hello")
            check(!automaticCapital) { "Deleting sentence punctuation left automatic Shift active" }
            report.appendLine("PASS RK-022 deleting sentence punctuation reconciles automatic Shift")

            // A user can move the caret directly into a verified active swipe before typing
            // another delimiter. Recall must not depend on adaptive-learning acceptance.
            reset()
            swipe(ambiguousSwipe)
            expect(swipeWord)
            select(1)
            check(visible.any { it.word == swipeWord } && visible.any { it.word != swipeWord }) {
                "Moving into an active verified swipe lost its alternatives"
            }
            report.appendLine("PASS RK-021 verified active swipe candidates survive direct cursor revisit")

            // Some host editors report unusable offsets for a zero-length surrounding-text
            // query even though their bounded nonempty snapshot and writes are valid.
            if (Build.VERSION.SDK_INT >= 31) {
                reset("prefix ", wrap = { old ->
                    object : InputConnectionWrapper(old, false) {
                        @android.annotation.TargetApi(31)
                        override fun getSurroundingText(beforeLength: Int, afterLength: Int, flags: Int): SurroundingText? =
                            if (beforeLength == 0 && afterLength == 0) SurroundingText("", 0, 0, 0)
                            else super.getSurroundingText(beforeLength, afterLength, flags)
                    }
                })
                swipe(ambiguousSwipe)
                space()
                swipe(gesture("apple"))
                space()
                select(8)
                check(visible.any { it.word == swipeWord } && visible.any { it.word != swipeWord }) {
                    "Zero-context offset quirk erased verified history"
                }
                report.appendLine("PASS RK-021 bounded surrounding query preserves recall on zero-context offset quirk")

                var armedRecall = false
                var changedRecallOwner = false
                reset(wrap = { old ->
                    object : InputConnectionWrapper(old, false) {
                        @android.annotation.TargetApi(31)
                        override fun getSurroundingText(beforeLength: Int, afterLength: Int, flags: Int): SurroundingText? {
                            val answer = super.getSurroundingText(beforeLength, afterLength, flags)
                            if (armedRecall && !changedRecallOwner) {
                                changedRecallOwner = true
                                reset("new field", 1, fieldId = 1)
                            }
                            return answer
                        }
                    }
                })
                swipe(ambiguousSwipe)
                space()
                armedRecall = true
                select(1)
                check(changedRecallOwner) { "Recall did not verify the live span" }
                expect("new field", 1)
                check(visible.isEmpty()) { "Recall published stale candidates after rebind" }
                report.appendLine("PASS RK-021 reentrant editor rebind cannot publish old history")
            }

            // RK-023: partial active manual composition must be finished, not used as a new swipe prefix.
            reset()
            type(taps("bat"))
            backspace()
            expect("ba")
            swipe(gesture("apple"))
            expect("ba$word")
            swipeDelete()
            expect("ba")
            report.appendLine("PASS RK-023 partial manual composition remains intact; immediate swipe delete removes new word only")

            // Test both sides of an existing word and automatic spacing rollback.
            for (spaces in listOf(false, true)) {
                reset("bat", 2, plain.copy(spaceAfterSwipe = spaces))
                swipe(gesture("apple"))
                if (spaces) expect("ba $word t", 4 + word.length)
                else expect("ba${word}t", 2 + word.length)
                swipeDelete()
                expect("bat", 2)
            }
            report.appendLine("PASS RK-023 middle-of-word insertion and exact rollback with automatic spacing off and on")

            // A rich editor can disallow personalization without disabling its formatting rules.
            reset("bat", 2, plain.copy(spaceAfterSwipe = true), options = EditorInfo.IME_FLAG_NO_PERSONALIZED_LEARNING)
            swipe(gesture("apple"))
            expect("ba $word t", 4 + word.length)
            select(1)
            select(4) // inside the inserted word, not a neighboring fragment
            check(visible.isEmpty()) { "Non-personalized editor retained candidate history" }
            check(editor!!.text == "ba $word t") { "Private navigation modified inserted text" }
            report.appendLine("PASS RK-023 non-personalized rich editor preserves insertion spacing without candidate history")

            // A remote read can re-enter lifecycle callbacks before returning its stale snapshot.
            // Try a newly bound field and a new connection with the same advertised field identity.
            for (newFieldId in listOf(2, 1)) {
                var armed = false
                var switched = false
                fun rebind() {
                    if (!armed || switched) return
                    switched = true
                    reset("new editor", 3, fieldId = newFieldId)
                }
                reset("bat", 2, plain.copy(spaceAfterSwipe = true), wrap = { oldEditor ->
                    object : InputConnectionWrapper(oldEditor, false) {
                        @android.annotation.TargetApi(31)
                        override fun getSurroundingText(beforeLength: Int, afterLength: Int, flags: Int): SurroundingText? {
                            val snapshot = super.getSurroundingText(beforeLength, afterLength, flags)
                            rebind()
                            return snapshot // result belongs to the old editor, not the new one
                        }
                        override fun getExtractedText(request: ExtractedTextRequest?, flags: Int): ExtractedText? {
                            val snapshot = super.getExtractedText(request, flags)
                            if (Build.VERSION.SDK_INT < 31) rebind()
                            return snapshot
                        }
                    }
                })
                armed = true
                swipe(gesture("apple"))
                check(switched) { "Editor-switch fixture did not intercept verification" }
                expect("new editor", 3)
                check(visible.isEmpty()) { "Stale swipe candidates published to newly bound editor" }
                // A following legitimate input must still work without old composing state.
                type(taps("x"))
                expect("newx editor", 4)
            }
            report.appendLine("PASS RK-023 editor ownership change during verification cannot write or publish stale swipe into new connection")

            // Moving the cursor invalidates the special deletion record, even if it then moves back.
            reset("bat", 2)
            swipe(gesture("apple"))
            expect("ba${word}t", 2 + word.length)
            select(1)
            select(2 + word.length)
            swipeDelete()
            expect("")
            reset("ba")
            swipe(gesture("apple"))
            expect("ba$word")
            type(taps("z"))
            expect("ba${word}z")
            swipeDelete()
            expect("")
            report.appendLine("PASS RK-023 ordinary word deletion resumes after cursor movement or new typing")

            // Password, no-personalization and no-suggestions fields must not expose history on revisit.
            for ((type, options) in listOf(
                (InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_VARIATION_PASSWORD) to 0,
                InputType.TYPE_CLASS_TEXT to EditorInfo.IME_FLAG_NO_PERSONALIZED_LEARNING,
                (InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_FLAG_NO_SUGGESTIONS) to 0,
            )) {
                reset(formatting = plain.copy(correctTypedWords = true), inputType = type, options = options)
                type(taps(literal))
                space()
                session.explicitText("tail")
                flush()
                space()
                select(1)
                check(visible.isEmpty()) { "Protected editor exposed stale word history" }
            }
            report.appendLine("PASS RK-021 protected fields do not expose prior candidates")
            return report.toString().trimEnd()
        } finally {
            session.end()
            editor?.close()
            cache.close()
        }
    }
}
