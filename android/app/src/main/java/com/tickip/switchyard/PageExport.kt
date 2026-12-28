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

    private fun base64Value(c: Int): Int = when (c) {
        in 65..90 -> c - 65
        in 97..122 -> c - 97 + 26
        in 48..57 -> c - 48 + 52
        43 -> 62
        47 -> 63
        else -> -1
    }

    private fun hex(c: Char): Int? = when (c) {
        in '0'..'9' -> c - '0'
        in 'a'..'f' -> c - 'a' + 10
        in 'A'..'F' -> c - 'A' + 10
        else -> null
    }

    /** Percent escapes are bytes, not text. Literal plus stays plus; non-ASCII must be escaped. */
    private inline fun visit(data: String, from: Int, receive: (Int) -> Boolean): Boolean {
        var i = from
        while (i < data.length) {
            val c = data[i++]
            val byte = if (c == '%') {
                if (i + 1 >= data.length) return false
                val hi = hex(data[i++]) ?: return false
                val lo = hex(data[i++]) ?: return false
                hi * 16 + lo
            } else {
                if (c.code !in 32..126) return false
                c.code
            }
            if (!receive(byte)) return false
        }
        return true
    }

    private data class Payload(val offset: Int, val base64: Boolean, val size: Int)

    /** Validate every byte and the exact decoded size before allocating any output. */
    private fun payload(data: String, maxBytes: Int = MAX_BYTES): Payload? {
        // A raw fragment delimiter is not a file byte; require percent-escaped %23 instead.
        if (!data.startsWith("data:") || data.length > MAX_ENCODED || '#' in data) return null
        val comma = data.indexOf(',')
        if (comma !in 5 until HEADER_MAX || data.substring(0, comma).any { it.code !in 32..126 }) return null
        val base64 = data.substring(0, comma).endsWith(";base64", ignoreCase = true)
        var count = 0
        var padding = 0
        var last = 0
        val valid = visit(data, comma + 1) { byte ->
            count++
            if (!base64) count <= maxBytes
            else if (byte == 61) {
                padding++
                padding <= 2 && count <= MAX_BASE64
            } else {
                last = base64Value(byte)
                last >= 0 && padding == 0 && count <= MAX_BASE64
            }
        }
        if (!valid) return null
        if (base64 && (padding == 1 && (last and 3) != 0 || padding == 2 && (last and 15) != 0)) return null
        val size = if (base64) decodedSize(count, padding)?.toInt() ?: return null else count
        return if (size <= maxBytes) Payload(comma + 1, base64, size) else null
    }

    fun validData(data: String, maxBytes: Int = MAX_BYTES): Boolean = payload(data, maxBytes.coerceIn(0, MAX_BYTES)) != null

    fun decodeData(data: String): ByteArray? {
        val spec = payload(data) ?: return null
        val out = ByteArray(spec.size)
        var pos = 0
        var bits = 0
        var acc = 0
        val ok = visit(data, spec.offset) { byte ->
            if (!spec.base64) out[pos++] = byte.toByte()
            else if (byte != 61) {
                acc = (acc shl 6) or base64Value(byte)
                bits += 6
                if (bits >= 8) {
                    bits -= 8
                    if (pos >= out.size) return@visit false
                    out[pos++] = (acc shr bits).toByte()
                    acc = acc and ((1 shl bits) - 1)
                }
            }
            true
        }
        return out.takeIf { ok && pos == out.size }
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
        return type.takeIf { validData(data) }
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
