package com.tickip.switchyard

/** A current web address safe to present and hand to an app only after an explicit user action. */
data class PageAddress(val url: String, val otherOrigin: Boolean) {
    companion object {
        private const val MAX_LENGTH = 16 * 1024

        fun from(current: String?, site: String): PageAddress? {
            val url = current ?: return null
            // Do not expose embedded credentials, non-web schemes, hidden formatting controls,
            // or an address whose interpretation would differ from our other address checks.
            if (url.length > MAX_LENGTH || url.any { it.isWhitespace() || it.isISOControl() || Character.getType(it) == Character.FORMAT.toInt() }) return null
            if (Address.normalize(url) == null) return null
            if (Address.parse(url) == null) return null // normalize also accepts addresses without a scheme
            // Preserve the actual URL, including its path/query/fragment and escaping.
            return PageAddress(url, !Address.sameOrigin(url, site))
        }
    }
}
