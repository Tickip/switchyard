package com.tickip.switchyard

/** Presentation preferences only, with no permissions or custom script/identity overrides. */
data class SiteDisplay(
    /** Zero means leave the WebView's platform text zoom alone. */
    val textZoom: Int = 0,
    val desktop: Boolean = false,
    val darkPages: Boolean = false,
) {
    companion object {
        val TEXT_ZOOMS = listOf(0, 85, 100, 115, 130, 150, 175, 200)

        /** Only accept the exact choices offered in the editor, not arbitrary numbers or strings. */
        fun readZoom(value: Any?): Int {
            val number = value as? Number ?: return 0
            val zoom = number.toInt()
            return zoom.takeIf { it in TEXT_ZOOMS && number.toDouble() == it.toDouble() } ?: 0
        }

        /**
         * Request the non-mobile variant while keeping Android WebView's actual
         * engine, operating system and version. Never manufacture a desktop browser UA.
         * Tablets may already have no Mobile token; some sites use other signals.
         */
        fun desktopAgent(defaultAgent: String): String =
            defaultAgent.replace(Regex("""(?<!\S)Mobile (?=Safari/)"""), "")
    }
}
