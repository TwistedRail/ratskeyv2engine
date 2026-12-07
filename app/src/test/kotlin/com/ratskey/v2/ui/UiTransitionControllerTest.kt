package com.ratskey.v2.ui

import org.junit.Assert.*
import org.junit.Test

class UiTransitionControllerTest {
    @Test
    fun searchUsesOpeningSectionAndQueryDestinationUntilBack() {
        val controller = UiTransitionController()
        controller.beginEditor(true)
        controller.request(UiEvent.OpenBrowser(SymbolSection.EMOJI))
        controller.request(UiEvent.ChangeSection(SymbolSection.UNICODE))
        controller.request(UiEvent.OpenSearch)
        assertEquals(UiMode.Searching(SymbolSection.UNICODE), controller.state.mode)
        assertEquals(InputDestination.QUERY, controller.state.destination)
        assertEquals(TransitionResult.REJECTED, controller.request(UiEvent.ChangeSection(SymbolSection.EMOTES)))
        controller.request(UiEvent.Back)
        assertEquals(UiMode.Browsing(SymbolSection.UNICODE), controller.state.mode)
        assertEquals(InputDestination.HOST_EDITOR, controller.state.destination)
        controller.request(UiEvent.Back)
        assertEquals(UiMode.Typing, controller.state.mode)
    }

    @Test
    fun resultSelectionDoesNotChangeSearchModeOrDestination() {
        val controller = UiTransitionController()
        controller.beginEditor(true)
        controller.request(UiEvent.OpenBrowser(SymbolSection.EMOJI))
        controller.request(UiEvent.OpenSearch)
        val state = controller.state
        repeat(3) {
            assertTrue(controller.canInsertSymbol())
            assertEquals(state, controller.state)
        }
    }

    @Test
    fun destinationChangeWaitsUntilAllGesturesAreSettled() {
        val controller = UiTransitionController()
        controller.beginEditor(true)
        controller.request(UiEvent.OpenBrowser(SymbolSection.EMOJI))
        assertEquals(TransitionResult.DEFERRED, controller.request(UiEvent.OpenSearch, gesturesActive = true))
        assertEquals(InputDestination.HOST_EDITOR, controller.state.destination)
        assertEquals(TransitionResult.APPLIED, controller.gesturesSettled())
        assertEquals(InputDestination.QUERY, controller.state.destination)
        assertEquals(TransitionResult.UNCHANGED, controller.gesturesSettled())
    }

    @Test
    fun laterExplicitCloseSupersedesDeferredOpen() {
        val controller = UiTransitionController()
        controller.beginEditor(true)
        controller.request(UiEvent.OpenBrowser(SymbolSection.EMOJI), gesturesActive = true)
        controller.request(UiEvent.Close, gesturesActive = true)
        controller.gesturesSettled()
        assertEquals(UiMode.Typing, controller.state.mode)
    }

    @Test
    fun oldSearchCallbacksAreRejectedAfterQueryChangeOrEditorChange() {
        val controller = UiTransitionController()
        controller.beginEditor(true)
        controller.request(UiEvent.OpenBrowser(SymbolSection.EMOJI))
        controller.request(UiEvent.OpenSearch)
        val first = controller.searchChanged()!!
        val second = controller.searchChanged()!!
        assertFalse(controller.acceptsSearch(first))
        assertTrue(controller.acceptsSearch(second))
        controller.beginEditor(true)
        controller.request(UiEvent.OpenBrowser(SymbolSection.EMOJI))
        controller.request(UiEvent.OpenSearch)
        assertFalse(controller.acceptsSearch(second))
    }

    @Test
    fun protectedEditorDiscardsDeferredSearchAndRejectsPicker() {
        val controller = UiTransitionController()
        controller.beginEditor(true)
        controller.request(UiEvent.OpenBrowser(SymbolSection.EMOJI))
        controller.request(UiEvent.OpenSearch, gesturesActive = true)
        controller.beginEditor(false)
        assertEquals(TransitionResult.REJECTED, controller.request(UiEvent.OpenBrowser(SymbolSection.EMOJI)))
        assertEquals(TransitionResult.UNCHANGED, controller.gesturesSettled())
        assertEquals(UiMode.Typing, controller.state.mode)
        assertEquals(InputDestination.HOST_EDITOR, controller.state.destination)
        assertNull(controller.searchChanged())
        assertFalse(controller.canInsertSymbol())
    }

    @Test
    fun dismissingOverlayRestoresSearchWithoutDestinationOrGenerationChange() {
        val controller = UiTransitionController()
        controller.beginEditor(true)
        controller.request(UiEvent.OpenBrowser(SymbolSection.EMOTES))
        controller.request(UiEvent.OpenSearch)
        val token = controller.searchChanged()!!
        controller.request(UiEvent.ShowOverlay(UiOverlay.LANGUAGE_MENU))
        assertEquals(InputDestination.QUERY, controller.state.destination)
        controller.request(UiEvent.Back)
        assertNull(controller.state.overlay)
        assertEquals(UiMode.Searching(SymbolSection.EMOTES), controller.state.mode)
        assertTrue(controller.acceptsSearch(token))
    }

    @Test
    fun staleResultClickCannotInsertIntoNewEditor() {
        val controller = UiTransitionController()
        controller.beginEditor(true)
        controller.request(UiEvent.OpenBrowser(SymbolSection.EMOJI))
        val epoch = controller.state.editorEpoch
        controller.beginEditor(true)
        controller.request(UiEvent.OpenBrowser(SymbolSection.EMOJI))
        assertFalse(controller.canInsertSymbol(epoch))
        assertTrue(controller.canInsertSymbol())
    }

    @Test
    fun closingSearchInvalidatesResultsAndReopeningCreatesDistinctGeneration() {
        val controller = UiTransitionController()
        controller.beginEditor(true)
        controller.request(UiEvent.OpenBrowser(SymbolSection.EMOJI))
        controller.request(UiEvent.OpenSearch)
        val token = controller.searchChanged()!!
        controller.request(UiEvent.Close)
        assertFalse(controller.acceptsSearch(token))
        assertFalse(controller.canInsertSymbol())
        controller.request(UiEvent.OpenBrowser(SymbolSection.EMOJI))
        controller.request(UiEvent.OpenSearch)
        assertFalse(controller.acceptsSearch(token))
    }
    @Test
    fun expandSearchInvalidatesTokensAndRestoresPriorityWhenReopened() {
        val c = UiTransitionController()
        c.beginEditor(true)
        c.request(UiEvent.OpenBrowser(SymbolSection.UNICODE))
        c.request(UiEvent.OpenSearch)
        val token = c.searchChanged()!!
        assertEquals(TransitionResult.DEFERRED, c.request(UiEvent.ExpandSearch, gesturesActive = true))
        assertEquals(InputDestination.QUERY, c.state.destination)
        c.gesturesSettled()
        assertEquals(UiMode.Filtered(SymbolSection.UNICODE), c.state.mode)
        assertFalse(c.acceptsSearch(token))
        assertEquals(InputDestination.HOST_EDITOR, c.state.destination)
        c.request(UiEvent.ChangeSection(SymbolSection.EMOTES))
        assertEquals(UiMode.Filtered(SymbolSection.UNICODE, SymbolSection.EMOTES), c.state.mode)
        c.request(UiEvent.OpenSearch)
        assertEquals(UiMode.Searching(SymbolSection.UNICODE), c.state.mode)
        assertEquals(InputDestination.QUERY, c.state.destination)
        assertFalse(c.acceptsSearch(token))
        c.request(UiEvent.ExpandSearch)
        c.beginEditor(false)
        assertEquals(UiMode.Typing, c.state.mode)
        assertFalse(c.canInsertSymbol())
    }

    @Test
    fun emoteCreationHasIsolatedDestinationAndNoSearchResultInsertion() {
        val controller = UiTransitionController()
        controller.beginEditor(true)
        controller.request(UiEvent.OpenBrowser(SymbolSection.EMOJI))
        assertEquals(TransitionResult.REJECTED, controller.request(UiEvent.CreateEmote))
        controller.request(UiEvent.ChangeSection(SymbolSection.EMOTES))
        controller.request(UiEvent.OpenSearch)
        val search = controller.searchChanged()!!
        controller.request(UiEvent.Back)
        assertEquals(TransitionResult.DEFERRED, controller.request(UiEvent.CreateEmote, gesturesActive = true))
        assertEquals(InputDestination.HOST_EDITOR, controller.state.destination)
        controller.gesturesSettled()
        assertEquals(UiMode.Searching(SymbolSection.EMOTES, creatingEmote = true), controller.state.mode)
        assertEquals(InputDestination.QUERY, controller.state.destination)
        assertFalse(controller.canInsertSymbol())
        assertFalse(controller.acceptsSearch(search))
        val draft = controller.searchChanged()!!
        assertFalse(controller.acceptsSearch(draft))
        assertEquals(TransitionResult.REJECTED, controller.request(UiEvent.ExpandSearch))
        controller.request(UiEvent.Back)
        assertEquals(UiMode.Browsing(SymbolSection.EMOTES), controller.state.mode)
        assertEquals(InputDestination.HOST_EDITOR, controller.state.destination)
    }

    @Test
    fun editorChangeCancelsDeferredEmoteCreation() {
        val controller = UiTransitionController()
        controller.beginEditor(true)
        controller.request(UiEvent.OpenBrowser(SymbolSection.EMOTES))
        controller.request(UiEvent.CreateEmote, gesturesActive = true)
        controller.beginEditor(false)
        assertEquals(TransitionResult.UNCHANGED, controller.gesturesSettled())
        assertEquals(TransitionResult.REJECTED, controller.request(UiEvent.CreateEmote))
        assertEquals(UiMode.Typing, controller.state.mode)
    }

    @Test
    fun customEditCarriesExactOriginalOnlyDuringDetachedDraft() {
        val c = UiTransitionController()
        c.beginEditor(true)
        c.request(UiEvent.OpenBrowser(SymbolSection.EMOJI))
        val original = "  (^_^)  "
        assertEquals(TransitionResult.REJECTED, c.request(UiEvent.EditEmote(original)))
        c.request(UiEvent.ChangeSection(SymbolSection.EMOTES))
        val epoch = c.state.editorEpoch
        assertEquals(TransitionResult.DEFERRED, c.request(UiEvent.EditEmote(original), gesturesActive = true))
        assertEquals(InputDestination.HOST_EDITOR, c.state.destination)
        assertEquals(TransitionResult.APPLIED, c.gesturesSettled())
        assertEquals(UiMode.Searching(SymbolSection.EMOTES, creatingEmote = true, editingEmote = original),
            c.state.mode)
        assertEquals(InputDestination.QUERY, c.state.destination)
        assertFalse(c.canInsertSymbol(epoch))
        assertEquals(TransitionResult.REJECTED, c.request(UiEvent.ExpandSearch))
        c.request(UiEvent.Back)
        assertEquals(UiMode.Browsing(SymbolSection.EMOTES), c.state.mode)
        c.request(UiEvent.EditEmote(original), gesturesActive = true)
        c.beginEditor(false)
        assertEquals(TransitionResult.UNCHANGED, c.gesturesSettled())
        assertEquals(UiMode.Typing, c.state.mode)
    }

    @Test
    fun longSavedEmoteCanBeOpenedForEditingAtNewLimit() {
        val c = UiTransitionController()
        c.beginEditor(true)
        c.request(UiEvent.OpenBrowser(SymbolSection.EMOTES))
        val art = ("  ░▒▓  \n").repeat(512)
        assertEquals(4096, art.length)
        assertEquals(TransitionResult.REJECTED, c.request(UiEvent.EditEmote(art + "x")))
        assertEquals(TransitionResult.APPLIED, c.request(UiEvent.EditEmote(art)))
        assertEquals(art, (c.state.mode as UiMode.Searching).editingEmote)
        assertEquals(InputDestination.QUERY, c.state.destination)
    }

    @Test
    fun builtInTemplateIsNewDraftNotEditAndMayOpenFromFilteredEmotes() {
        val c = UiTransitionController()
        c.beginEditor(true)
        c.request(UiEvent.OpenBrowser(SymbolSection.UNICODE))
        c.request(UiEvent.OpenSearch)
        val oldToken = c.searchChanged()!!
        c.request(UiEvent.ExpandSearch)
        c.request(UiEvent.ChangeSection(SymbolSection.EMOTES))
        val template = "(◕‿◕)"
        assertEquals(TransitionResult.APPLIED, c.request(UiEvent.UseEmoteTemplate(template)))
        assertEquals(UiMode.Searching(SymbolSection.EMOTES, creatingEmote = true, templateEmote = template),
            c.state.mode)
        assertFalse(c.canInsertSymbol())
        assertFalse(c.acceptsSearch(oldToken))
        c.request(UiEvent.Close)
        assertEquals(UiMode.Typing, c.state.mode)
    }

}
