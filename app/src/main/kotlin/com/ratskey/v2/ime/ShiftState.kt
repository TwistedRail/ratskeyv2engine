package com.ratskey.v2.ime

enum class ShiftMode {
    OFF,
    ONCE,
    LOCKED,
}

/** Separates the key's visual state from the one-shot/caps-lock transition policy. */
internal class ShiftState {
    var mode = ShiftMode.OFF
        private set

    private var automatic = false
    private var lastTap = Long.MIN_VALUE

    val capital: Boolean
        get() = mode != ShiftMode.OFF

    val automaticCapital: Boolean
        get() = mode == ShiftMode.ONCE && automatic

    fun tap(now: Long) {
        mode =
            when (mode) {
                ShiftMode.OFF -> ShiftMode.ONCE
                ShiftMode.ONCE ->
                    if (!automatic && now - lastTap in 0 until 350) ShiftMode.LOCKED
                    else ShiftMode.OFF
                ShiftMode.LOCKED -> ShiftMode.OFF
            }
        automatic = false
        lastTap = now
    }

    fun autoCapitalize(enabled: Boolean) {
        if (mode != ShiftMode.LOCKED) {
            mode = if (enabled) ShiftMode.ONCE else ShiftMode.OFF
            automatic = enabled
        }
    }

    fun consume() {
        if (mode == ShiftMode.ONCE) reset()
    }

    fun reset() {
        mode = ShiftMode.OFF
        automatic = false
        lastTap = Long.MIN_VALUE
    }
}

/** Automatic one-shot Shift requests the initial capital only, not the engine's all-caps signal. */
internal fun gestureEndCapital(capital: Boolean, automatic: Boolean): Boolean = capital && !automatic
