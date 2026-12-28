package com.tickip.switchyard

/** Width after system bars/cutouts/IME; no device-class or fold/hinge guesses. */
internal object WideLayout {
    const val MIN_WIDTH_DP = 840
    const val PANE_WIDTH_DP = 320

    fun usesPane(width: Int, left: Int, right: Int, density: Float): Boolean =
        density.isFinite() && density > 0 && width.toLong() - left.coerceAtLeast(0) -
            right.coerceAtLeast(0) >= MIN_WIDTH_DP * density.toDouble()
}
