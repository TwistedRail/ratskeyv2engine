package com.ratskey.v2.ui

/** Offsets from the anchor's left and bottom, in the visible picker coordinate space. */
internal object EmoteMenuPlacement {
    data class Offset(val x: Int, val y: Int)

    fun offset(
        pickerWidth: Int,
        pickerHeight: Int,
        anchorLeft: Int,
        anchorTop: Int,
        anchorWidth: Int,
        anchorHeight: Int,
        menuWidth: Int,
        menuHeight: Int,
    ): Offset {
        val anchorBottom = anchorTop + anchorHeight
        val left = (anchorLeft + (anchorWidth - menuWidth) / 2)
            .coerceIn(0, (pickerWidth - menuWidth).coerceAtLeast(0))
        val top = when {
            anchorTop >= menuHeight -> anchorTop - menuHeight
            anchorBottom >= 0 && pickerHeight - anchorBottom >= menuHeight -> anchorBottom
            else -> (anchorTop - menuHeight).coerceIn(0, (pickerHeight - menuHeight).coerceAtLeast(0))
        }
        return Offset(left - anchorLeft, top - anchorBottom)
    }
}
