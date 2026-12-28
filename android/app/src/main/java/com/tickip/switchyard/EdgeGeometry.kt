package com.tickip.switchyard

/** Pixel geometry independent of Android's dispatch and window APIs. */
internal data class EdgeSides(val left: Int, val top: Int, val right: Int, val bottom: Int) {
    fun maxWith(other: EdgeSides) = EdgeSides(
        maxOf(left, other.left), maxOf(top, other.top),
        maxOf(right, other.right), maxOf(bottom, other.bottom),
    )

    fun remainingAfter(applied: EdgeSides) = EdgeSides(
        (left - applied.left).coerceAtLeast(0), (top - applied.top).coerceAtLeast(0),
        (right - applied.right).coerceAtLeast(0), (bottom - applied.bottom).coerceAtLeast(0),
    )

    companion object { val ZERO = EdgeSides(0, 0, 0, 0) }
}

internal object EdgeGeometry {
    /** Insets describe areas measured from the same window edges; combine by maximum, not sum. */
    fun content(bars: EdgeSides, cutout: EdgeSides, ime: EdgeSides): EdgeSides =
        bars.maxWith(cutout).maxWith(ime)

    /** The stage is inside the padded content, so only the uncovered gesture edges remain. */
    fun gestureMargins(gestures: EdgeSides, mandatory: EdgeSides, content: EdgeSides): EdgeSides =
        gestures.maxWith(mandatory).remainingAfter(content)

    /** A movable button's origin range; preferences still store normalized 0..1 fractions. */
    data class Track(val start: Float, val end: Float) {
        fun pixels(share: Float): Float = start + (end - start) *
            (if (share.isNaN()) 1f else share.coerceIn(0f, 1f))

        fun share(pixels: Float): Float =
            if (end <= start) 1f else if (pixels.isNaN()) 1f
            else ((pixels - start) / (end - start)).coerceIn(0f, 1f)
    }

    fun track(room: Int, margin: Int, leading: Int, trailing: Int): Track {
        val free = room.coerceAtLeast(0)
        val start = (margin.coerceAtLeast(0) + leading.coerceAtLeast(0)).toFloat()
        val end = (free - margin.coerceAtLeast(0) - trailing.coerceAtLeast(0)).toFloat()
        if (start <= end) return Track(start, end)
        // A tiny split-screen/stage may not fit both margins. Keep the control
        // inside the available room rather than placing it offscreen.
        val middle = (free / 2f).coerceAtLeast(0f)
        return Track(middle, middle)
    }
}
