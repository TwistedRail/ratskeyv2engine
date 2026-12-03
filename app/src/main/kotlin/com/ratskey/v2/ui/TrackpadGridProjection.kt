package com.ratskey.v2.ui

import kotlin.math.floor
import kotlin.math.sqrt

/**
 * Convex radial projection: central cells are nearly square and peripheral
 * cells are compressed, as if a lattice were wrapped over a bulging globe.
 * This is purely visual: it does not participate in cursor hit testing.
 */
internal object TrackpadGridProjection {
    private const val CURVATURE = .30f

    // The projected corners of this larger source domain extend beyond the
    // overlay, so clipping never leaves gaps even when the lattice scrolls.
    const val SOURCE_EXTENT = 1.8f
    const val CURVE_SEGMENTS = 8

    fun scale(fixed: Float, variable: Float): Float =
        1f / sqrt(1f + CURVATURE * (fixed * fixed + variable * variable))

    /** Derivative with respect to the variable's normalized coordinate. */
    fun scaleSlope(variable: Float, scale: Float): Float =
        -CURVATURE * variable * scale * scale * scale

    /** Center a square at rest; shifting by a complete cell gives the same lattice. */
    fun firstLine(halfExtent: Float, spacing: Float, phase: Float): Float =
        (phase + .5f - floor(halfExtent / spacing + phase + .5f)) * spacing
}
