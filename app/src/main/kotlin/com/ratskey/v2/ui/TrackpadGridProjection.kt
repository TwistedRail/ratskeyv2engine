package com.ratskey.v2.ui

import kotlin.math.floor

/**
 * Outward radial distortion in overlay-relative coordinates. Near the center,
 * spacing is unchanged; further out, each cell stretches and the lines bow.
 * This is purely visual: it does not participate in cursor hit testing.
 */
internal object TrackpadGridProjection {
    private const val CURVATURE = .18f

    // Reused by the renderer; these are the four distinct coordinates of a
    // symmetric cubic Bezier, evaluated exactly from the radial projection.
    class Curve {
        var endFixed = 0f
            private set
        var endVariable = 0f
            private set
        var controlFixed = 0f
            private set
        var controlVariable = 0f
            private set

        fun set(fixed: Float, halfFixed: Float, halfVariable: Float) {
            val normalized = fixed / halfFixed
            val base = 1f + CURVATURE * normalized * normalized
            endFixed = fixed * (base + CURVATURE)
            endVariable = halfVariable * (base + CURVATURE)
            controlFixed = fixed * (base - CURVATURE / 3f)
            controlVariable = halfVariable * (base / 3f - CURVATURE)
        }
    }

    /** First logical line, with a centered origin and seamless wrapping by one cell. */
    fun firstLine(halfExtent: Float, spacing: Float, phase: Float): Float =
        (phase - floor(halfExtent / spacing + phase)) * spacing
}
