package com.tickip.switchyard

/** The page is an untrusted producer. Bound its response independently of JavaScript. */
internal object PageExport {
    const val MAX_BYTES = 20 * 1024 * 1024
    const val PIECE = 1024 * 1024
    const val HEADER_MAX = 512
    const val MAX_BASE64 = ((MAX_BYTES + 2) / 3) * 4
    const val MAX_ENCODED = MAX_BASE64 + HEADER_MAX
    const val TIME_MS = 30_000L

    // Main thread. Only one pending generated payload across loaded/background tabs.
    private var owner: Any? = null
    fun reserve(token: Any): Boolean {
        if (owner != null) return false
        owner = token
        return true
    }
    fun release(token: Any) { if (owner === token) owner = null }

    fun lengthAllowed(length: Int) = length in 13..MAX_ENCODED

    /** Whether a base64 payload with this exact padding can fit the decoded cap. */
    fun decodedSize(count: Int, padding: Int): Long? {
        if (count < 0 || count % 4 != 0 || count > MAX_BASE64 || padding !in 0..2 ||
            (count == 0 && padding != 0)) return null
        val size = count / 4L * 3 - padding
        return size.takeIf { it in 0..MAX_BYTES.toLong() }
    }

    /** FileReader produces a base64 data address, even for an empty file. */
    fun blobType(data: String): String? {
        val comma = data.indexOf(',')
        if (!lengthAllowed(data.length) || comma !in 12 until HEADER_MAX ||
            !data.startsWith("data:") || !data.substring(0, comma).endsWith(";base64")) return null
        val type = data.substring(5, comma - 7)
        if (type.any { it.isISOControl() || it.isWhitespace() }) return null
        val count = data.length - comma - 1
        val padding = if (count == 0) 0 else if (data.endsWith("==")) 2 else if (data.endsWith("=")) 1 else 0
        if (decodedSize(count, padding) == null) return null
        for (i in comma + 1 until data.length - padding) {
            val c = data[i]
            if (c !in 'A'..'Z' && c !in 'a'..'z' && c !in '0'..'9' && c != '+' && c != '/') return null
        }
        return type
    }
}

/** One export is tied to its original document, bounded deadline and one terminal outcome. */
internal class BlobRead(private val generation: Long, private val address: String, now: Long) {
    private val deadline = now + PageExport.TIME_MS
    private var end = false
    private var length = -1
    private var text = StringBuilder()
    val offset: Int get() = text.length
    val remaining: Int get() = length - offset
    var approved = false
        private set

    fun live(currentGeneration: Long, currentAddress: String?, now: Long) =
        !end && currentGeneration == generation && currentAddress == address && now < deadline

    fun approve(): Boolean {
        if (end || approved) return false
        approved = true
        return true
    }

    fun begin(length: Int): Boolean {
        if (!approved || end || this.length >= 0 || !PageExport.lengthAllowed(length)) return false
        this.length = length
        return true
    }

    fun append(piece: String?): Boolean {
        if (end || !approved || remaining <= 0 || piece == null || piece.length != minOf(remaining, PageExport.PIECE)) return false
        text.append(piece)
        return true
    }

    fun data(): String? = if (!end && approved && length >= 0 && remaining == 0) text.toString() else null

    fun finish(): Boolean {
        if (end) return false
        end = true
        text = StringBuilder()
        return true
    }
}
