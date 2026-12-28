package com.tickip.switchyard

/** A web hit is untrusted. Only an unambiguous absolute browser address is offered. */
sealed class ContextTarget {
    abstract val url: String
    data class Link(override val url: String) : ContextTarget()
    data class Picture(override val url: String, val kind: PictureKind) : ContextTarget()

    companion object {
        fun link(raw: String?): Link? = SharedLink.url(raw)?.takeUnless(BrowserOpening::googleSignIn)?.let(::Link)

        // Images use the same isolated download pipeline, deliberately restricting
        // this first implementation to known raster types at the saved origin.
        fun picture(raw: String?, site: String): Picture? {
            val url = SharedLink.url(raw) ?: return null
            if (!Address.sameOrigin(site, url) || BrowserOpening.googleSignIn(url)) return null
            val kind = PictureKind.fromPath(Address.parse(url)?.path ?: return null) ?: return null
            return Picture(url, kind)
        }
    }
}

/** An authorization cannot survive a different document, site revision or foreground visit. */
data class ContextStamp(val site: Site, val page: String, val document: Long, val visit: Long)

/** A URL returning to its old text does not restore an old gesture. Main thread. */
internal class ContextEpoch {
    var value = 0L
        private set
    fun invalidate() { value++ }
}

enum class PictureKind(val mime: String, val extension: String) {
    PNG("image/png", "png"), JPEG("image/jpeg", "jpg"), GIF("image/gif", "gif"), WEBP("image/webp", "webp");

    fun matches(prefix: ByteArray, count: Int): Boolean {
        fun starts(at: Int, vararg bytes: Int) =
            count >= at + bytes.size && bytes.indices.all { (prefix[at + it].toInt() and 255) == bytes[it] }
        return when (this) {
            PNG -> starts(0, 137, 80, 78, 71, 13, 10, 26, 10)
            JPEG -> starts(0, 255, 216, 255)
            GIF -> starts(0, 71, 73, 70, 56, 55, 97) || starts(0, 71, 73, 70, 56, 57, 97)
            WEBP -> starts(0, 82, 73, 70, 70) && starts(8, 87, 69, 66, 80)
        }
    }

    companion object {
        const val MAX_BYTES = 20L * 1024 * 1024
        fun fromPath(path: String): PictureKind? = when (path.substringAfterLast('.', "").lowercase()) {
            "png" -> PNG
            "jpg", "jpeg" -> JPEG
            "gif" -> GIF
            "webp" -> WEBP
            else -> null
        }
    }
}
