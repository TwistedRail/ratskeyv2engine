package com.ratskey.v2.ui

import com.ratskey.v2.data.EmoteCatalog

/** Only presentation choices live here: no gesture traces, candidates, query text or editor writes. */
internal enum class SymbolSection(val mode: String) {
    EMOJI("emoji"), UNICODE("unicode"), EMOTES("emotes");

    companion object {
        fun fromMode(mode: String) = entries.firstOrNull { it.mode == mode } ?: EMOJI
    }
}

internal enum class InputDestination { HOST_EDITOR, QUERY }

internal sealed interface UiMode {
    data object Typing : UiMode
    data class Browsing(val section: SymbolSection) : UiMode
    /** Priority is fixed when search is opened, independent of the result group being viewed. */
    // The optional original is an explicitly saved local emote, not host-editor or query text.
    // Its lifetime is bounded by this detached draft (including any deferred opening intent).
    data class Searching(
        val priority: SymbolSection,
        val creatingEmote: Boolean = false,
        val editingEmote: String? = null,
        val templateEmote: String? = null,
    ) : UiMode
    data class Filtered(val priority: SymbolSection, val section: SymbolSection = priority) : UiMode
}

internal enum class UiOverlay {
    TOOLS_MENU, LANGUAGE_MENU, LAYOUT_MENU, KEY_ALTERNATES, PUNCTUATION_PREVIEW, SETTINGS,
}

internal data class ImeUiState(
    val mode: UiMode = UiMode.Typing,
    val overlay: UiOverlay? = null,
    val editorEpoch: Long = 0,
    val searchRevision: Long = 0,
    val canBrowseSymbols: Boolean = false,
) {
    // Derived, not independently Mutable: it must never drift from the current input surface.
    val destination: InputDestination
        get() = if (mode is UiMode.Searching) InputDestination.QUERY else InputDestination.HOST_EDITOR
}

internal sealed interface UiEvent {
    data class OpenBrowser(val section: SymbolSection) : UiEvent
    data class ChangeSection(val section: SymbolSection) : UiEvent
    data object OpenSearch : UiEvent
    data object CreateEmote : UiEvent
    data class EditEmote(val original: String) : UiEvent
    data class UseEmoteTemplate(val original: String) : UiEvent
    data object ExpandSearch : UiEvent
    data class ShowOverlay(val overlay: UiOverlay) : UiEvent
    data object HideOverlay : UiEvent
    data object Back : UiEvent
    data object Close : UiEvent
}

internal enum class TransitionResult { APPLIED, DEFERRED, UNCHANGED, REJECTED }

/** Opaque identity for a search request; no query text or editor identity is retained. */
internal data class SearchToken(val editorEpoch: Long, val revision: Long)

/**
 * Main-thread-only transition reducer. The existing gesture owner reports whether a gesture is
 * active. Changes of mode are held until the owner has committed the final batch/cancel callback,
 * including trackpad grace and overlapping contacts. The reducer never cancels a gesture or
 * directly invokes editor/recognition code.
 *
 * The IME owns actual editor/query sessions, overlays and rendering. It must discard query text
 * when leaving the active picker session or changing editor and must verify search tokens before publishing results.
 */
internal class UiTransitionController {
    var state = ImeUiState()
        private set

    private var deferred: UiEvent? = null
    private var editorActive = false

    /** Explicit editor boundaries invalidate every pending search and deferred intent. */
    fun beginEditor(allowSymbols: Boolean) {
        editorActive = true
        reset(allowSymbols)
    }

    fun endEditor() {
        editorActive = false
        reset(false)
    }

    private fun reset(allowSymbols: Boolean) {
        deferred = null
        state = ImeUiState(
            editorEpoch = state.editorEpoch + 1,
            searchRevision = state.searchRevision + 1,
            canBrowseSymbols = allowSymbols,
        )
    }

    fun request(event: UiEvent, gesturesActive: Boolean = false): TransitionResult {
        if (!editorActive || targetFor(event) == null) return TransitionResult.REJECTED
        if (gesturesActive) {
            deferred = event
            return TransitionResult.DEFERRED
        }
        deferred = null
        return apply(event)
    }

    /** The caller must invoke this only after the final gesture callback has been processed. */
    fun gesturesSettled(): TransitionResult {
        val event = deferred ?: return TransitionResult.UNCHANGED
        deferred = null
        return apply(event)
    }

    private fun apply(event: UiEvent): TransitionResult {
        val next = targetFor(event) ?: return TransitionResult.REJECTED
        if (next == state) return TransitionResult.UNCHANGED
        state = if (next.mode != state.mode)
            next.copy(searchRevision = state.searchRevision + 1)
        else next
        return TransitionResult.APPLIED
    }

    private fun targetFor(event: UiEvent): ImeUiState? =
        when (event) {
            is UiEvent.OpenBrowser ->
                if (state.canBrowseSymbols)
                    state.copy(mode = UiMode.Browsing(event.section), overlay = null)
                else null
            is UiEvent.ChangeSection -> when (val mode = state.mode) {
                is UiMode.Browsing -> state.copy(mode = UiMode.Browsing(event.section), overlay = null)
                is UiMode.Filtered -> state.copy(mode = mode.copy(section = event.section), overlay = null)
                else -> null
            }
            UiEvent.OpenSearch -> when (val mode = state.mode) {
                is UiMode.Browsing -> state.copy(mode = UiMode.Searching(mode.section), overlay = null)
                is UiMode.Filtered -> state.copy(mode = UiMode.Searching(mode.priority), overlay = null)
                else -> null
            }
            UiEvent.CreateEmote ->
                if (state.canBrowseSymbols && state.mode == UiMode.Browsing(SymbolSection.EMOTES))
                    state.copy(mode = UiMode.Searching(SymbolSection.EMOTES, creatingEmote = true), overlay = null)
                else null
            is UiEvent.EditEmote -> emoteDraftMode(event.original, editing = true)
            is UiEvent.UseEmoteTemplate -> emoteDraftMode(event.original, editing = false)
            UiEvent.ExpandSearch ->
                (state.mode as? UiMode.Searching)?.takeUnless { it.creatingEmote }?.let {
                    state.copy(mode = UiMode.Filtered(it.priority), overlay = null)
                }
            is UiEvent.ShowOverlay -> state.copy(overlay = event.overlay)
            UiEvent.HideOverlay -> state.copy(overlay = null)
            UiEvent.Back ->
                if (state.overlay != null) state.copy(overlay = null)
                else when (val mode = state.mode) {
                    is UiMode.Searching -> state.copy(mode = UiMode.Browsing(mode.priority))
                    is UiMode.Filtered -> state.copy(mode = UiMode.Searching(mode.priority))
                    is UiMode.Browsing -> state.copy(mode = UiMode.Typing)
                    UiMode.Typing -> state
                }
            UiEvent.Close -> state.copy(mode = UiMode.Typing, overlay = null)
        }

    private fun emoteDraftMode(original: String, editing: Boolean): ImeUiState? {
        if (!state.canBrowseSymbols || original.isBlank() || original.length > EmoteCatalog.MAX_TEXT_LENGTH ||
            (state.mode != UiMode.Browsing(SymbolSection.EMOTES) &&
                (state.mode as? UiMode.Filtered)?.section != SymbolSection.EMOTES)) return null
        return state.copy(mode = UiMode.Searching(SymbolSection.EMOTES, creatingEmote = true,
            editingEmote = original.takeIf { editing }, templateEmote = original.takeUnless { editing }),
            overlay = null)
    }

    /** Start new work after changing query text; opening/closing search invalidates old tokens too. */
    fun searchChanged(): SearchToken? {
        if (!editorActive || state.mode !is UiMode.Searching) return null
        state = state.copy(searchRevision = state.searchRevision + 1)
        return SearchToken(state.editorEpoch, state.searchRevision)
    }

    fun acceptsSearch(token: SearchToken): Boolean =
        editorActive && (state.mode as? UiMode.Searching)?.creatingEmote == false &&
            token.editorEpoch == state.editorEpoch && token.revision == state.searchRevision

    /** Result insertion is explicit and stays in current picker/search mode. */
    fun canInsertSymbol(editorEpoch: Long = state.editorEpoch): Boolean =
        editorActive && state.editorEpoch == editorEpoch && state.canBrowseSymbols &&
            state.mode != UiMode.Typing && (state.mode as? UiMode.Searching)?.creatingEmote != true
}
