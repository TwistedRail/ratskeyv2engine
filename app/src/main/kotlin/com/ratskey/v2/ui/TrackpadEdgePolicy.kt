package com.ratskey.v2.ui

/** Physical edge bands in dp. Only the right side is widened for easier one-handed reach. */
internal object TrackpadEdgePolicy {
    fun horizontal(x: Float, width: Int, density: Float): Int = when {
        x < minOf(width / 2f, 16f * density) -> -1
        x > width - minOf(width / 2f, 28f * density) -> 1
        else -> 0
    }

    fun vertical(y: Float, height: Int, density: Float): Int = when {
        y < minOf(height / 2f, 16f * density) -> -1
        y > height - minOf(height / 2f, 16f * density) -> 1
        else -> 0
    }
}
