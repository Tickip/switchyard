package com.tickip.switchyard

import java.security.MessageDigest
import java.util.Locale

/** Pure validation of the local-only icon representation; never accepts a file path. */
internal object SiteIconChoice {
    private val digest = Regex("[0-9a-f]{64}")
    private val png = byteArrayOf(0x89.toByte(), 80, 78, 71, 13, 10, 26, 10)
    const val MAX_INPUT = 8 * 1024 * 1024
    const val MAX_EDGE = 4096
    const val MAX_PIXELS = 12_000_000L
    const val OUTPUT_EDGE = 128
    const val MAX_OUTPUT = 96 * 1024
    const val PICK_TIMEOUT_MS = 15_000L

    fun letter(value: String?): String? {
        val text = value?.trim()?.takeIf { it.isNotEmpty() } ?: return null
        if (text.codePointCount(0, text.length) != 1 || !Character.isLetterOrDigit(text.codePointAt(0))) return null
        // Preserve a single code point when uppercasing expands it (such as sharp s).
        return text.uppercase(Locale.ROOT).takeIf { it.codePointCount(0, it.length) == 1 } ?: text
    }

    fun ref(value: String?): String? = value?.takeIf { digest.matches(it) }

    fun sha256(bytes: ByteArray): String =
        MessageDigest.getInstance("SHA-256").digest(bytes).joinToString("") { "%02x".format(it.toInt() and 255) }

    fun fileName(siteId: String, value: String?): String? =
        ref(value)?.let { sha256(siteId.toByteArray(Charsets.UTF_8)) + "-" + it + ".png" }

    fun readAllowed(started: Long, now: Long, cancelled: Boolean): Boolean =
        !cancelled && now >= started && now - started < PICK_TIMEOUT_MS

    fun dimensionsOkay(width: Int, height: Int): Boolean =
        width in 1..MAX_EDGE && height in 1..MAX_EDGE && width.toLong() * height <= MAX_PIXELS

    fun mime(bytes: ByteArray): String? = when {
        bytes.size >= png.size && png.indices.all { bytes[it] == png[it] } -> "image/png"
        bytes.size >= 3 && bytes[0] == 0xff.toByte() && bytes[1] == 0xd8.toByte() && bytes[2] == 0xff.toByte() -> "image/jpeg"
        else -> null
    }
}
