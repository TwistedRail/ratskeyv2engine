package com.ratskey.v2.ui

import kotlin.math.hypot

/** Temporary symbol mode owns one opener and at most one secondary contact. */
internal class SymbolDrag(
    val pointerId: Int,
    private val x: Float,
    private val y: Float,
    private val slop: Int,
) {
    private data class Contact(val id: Int, val x: Float, val y: Float, val code: Int?, var valid: Boolean = true)

    private var secondary: Contact? = null
    val secondaryPointerId get() = secondary?.id
    private var multiEntry = false
    private var altLatched = false
    private var altX = 0f
    private var altY = 0f
    private var secondaryPageChanged = false
    private var secondaryPageX = 0f
    private var secondaryPageY = 0f
    var moved = false
        private set

    fun update(x: Float, y: Float) {
        if (hypot(x - this.x, y - this.y) > slop) moved = true
    }

    /** Switch only on a genuine ALT crossing, never because a page moved under the finger. */
    fun ownerMove(x: Float, y: Float, code: Int?, allowPageSwitch: Boolean = true): Boolean {
        update(x, y)
        if (!moved) return false
        if (secondaryPageChanged) {
            // A second-finger ALT tap may re-layout underneath a stationary owner.
            // Require genuine owner motion before another owner-triggered page change.
            if (hypot(x - secondaryPageX, y - secondaryPageY) <= slop) return false
            secondaryPageChanged = false
        }
        if (altLatched) {
            if (code != ALT && hypot(x - altX, y - altY) > slop) altLatched = false
            return false
        }
        if (!allowPageSwitch || code != ALT) return false
        altLatched = true
        altX = x
        altY = y
        // A tap begun on the old page cannot be committed after the owner changed it.
        secondary?.valid = false
        return true
    }

    fun secondaryChangedPage(ownerX: Float, ownerY: Float) {
        secondaryPageX = ownerX
        secondaryPageY = ownerY
        secondaryPageChanged = true
        altLatched = false
    }

    fun ownerHighlight(code: Int?): Boolean = !multiEntry && moved && !altLatched && printable(code)

    fun secondaryDown(id: Int, x: Float, y: Float, code: Int?) {
        if (id == pointerId) return
        multiEntry = true
        if (secondary == null) secondary = Contact(id, x, y, code)
    }

    fun secondaryMove(id: Int, x: Float, y: Float, code: Int?) {
        val contact = secondary?.takeIf { it.id == id } ?: return
        if (code != contact.code || hypot(x - contact.x, y - contact.y) > slop) contact.valid = false
    }

    fun secondaryHighlight(id: Int, code: Int?): Boolean =
        secondary?.let { it.id == id && it.valid && it.code == code && (printable(code) || code == ALT) } == true

    fun secondaryUp(id: Int, x: Float, y: Float, code: Int?): SecondaryResult {
        val contact = secondary?.takeIf { it.id == id } ?: return SecondaryResult.None
        secondaryMove(id, x, y, code)
        secondary = null
        return when {
            !contact.valid -> SecondaryResult.None
            code == ALT -> SecondaryResult.TogglePage
            printable(code) -> SecondaryResult.Commit(checkNotNull(code))
            else -> SecondaryResult.None
        }
    }

    fun result(code: Int?, longHold: Boolean = false): Result =
        when {
            multiEntry || altLatched -> Result.Cancel
            !moved && !longHold -> Result.KeepOpen
            ownerHighlight(code) -> Result.Commit(checkNotNull(code))
            else -> Result.Cancel
        }

    private fun printable(code: Int?): Boolean = code != null && code >= 32 && Character.isValidCodePoint(code)

    companion object { private const val ALT = -6 }

    sealed interface Result {
        data object KeepOpen : Result
        data object Cancel : Result
        data class Commit(val code: Int) : Result
    }

    sealed interface SecondaryResult {
        data object None : SecondaryResult
        data object TogglePage : SecondaryResult
        data class Commit(val code: Int) : SecondaryResult
    }
}
