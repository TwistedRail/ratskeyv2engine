package com.ratskey.v2.ui

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class EmoteMenuPlacementTest {
    @Test fun bottomRowFitsEntireCustomMenuAboveAnchor() {
        val offset = EmoteMenuPlacement.offset(540, 320, 270, 260, 135, 48, 216, 156)
        assertEquals(-204, offset.y)
        assertEquals(-40, offset.x)
    }

    @Test fun topRowOpensBelowWhenAboveIsTooSmall() {
        val offset = EmoteMenuPlacement.offset(360, 240, 0, 35, 90, 48, 216, 108)
        assertEquals(0, offset.y)
        assertEquals(0, offset.x)
    }

    @Test fun menuWithNoRoomOnEitherSideOverlapsWithoutClipping() {
        val offset = EmoteMenuPlacement.offset(320, 180, 240, 80, 80, 48, 216, 156)
        assertEquals(-128, offset.y)
        assertEquals(-136, offset.x)
    }

    @Test fun measuredMenuStaysWithinPickerAtEveryRowAndScreenEdge() {
        for (width in listOf(120, 320, 540, 960)) {
            for (height in listOf(72, 180, 240, 400)) {
                for (naturalHeight in listOf(60, 108, 156, 230, 260, 340, 480)) {
                    val menuWidth = minOf(width, if (width >= 480) 520 else 300)
                    val menuHeight = minOf(height, naturalHeight)
                    val anchorWidth = width / 4
                    val anchorHeight = 48
                    for (left in 0..width-anchorWidth step 9) {
                        for (top in -12..height-12 step 9) {
                            val offset = EmoteMenuPlacement.offset(width, height, left, top,
                                anchorWidth, anchorHeight, menuWidth, menuHeight)
                            val x = left + offset.x
                            val y = top + anchorHeight + offset.y
                            assertTrue(x >= 0 && x + menuWidth <= width)
                            assertTrue(y >= 0 && y + menuHeight <= height)
                        }
                    }
                }
            }
        }
    }
}
