package com.tickip.switchyard

import android.icu.text.IDNA
import android.os.Build
import java.net.IDN
import java.text.Normalizer

/** Domain-to-ASCII for new input, without changing previously stored ASCII destinations. */
internal object DomainName {
    private val syntax = Regex("""[a-z0-9_-]+(\.[a-z0-9_-]+)*\.?""")

    // Android 10+ includes this platform implementation of UTS #46. Using
    // nontransitional processing avoids IDNA2003 mapping sharp s to "ss".
    // Don't require STD3's hostname-only rules: local names may have underscores.
    private val uts46: IDNA? by lazy {
        IDNA.getUTS46Instance(IDNA.NONTRANSITIONAL_TO_ASCII or IDNA.CHECK_BIDI or IDNA.CHECK_CONTEXTJ)
    }

    /** Strict accepted subset: old ordinary ASCII local names; validate explicit punycode and Unicode with ICU. */
    fun ascii(host: String): String? {
        // The previous app already stored ASCII (including explicit punycode).
        // Keep that validation rather than applying a new interpretation to it.
        val plain = host.all { it.code < 128 }
        if (plain && host.split('.').none { it.startsWith("xn--", ignoreCase = true) }) return legacyAscii(host)
        // The conservative JVM fallback cannot validate modern punycode with IDNA2003;
        // actual Android always has ICU on the supported APIs. Device parity tests cover it.
        val idna = try { uts46 } catch (_: RuntimeException) { return null }
        if (idna == null) {
            // Android's supported runtime must provide contextual IDNA checks.
            // The mockable JVM android.jar has SDK_INT=0 and returns null.
            // Never downgrade an actual device to IDNA2003 if ICU is unavailable.
            if (Build.VERSION.SDK_INT != 0) return null
            return if (plain) legacyAscii(host) else conservativeAscii(host)
        }
        return try {
            val info = IDNA.Info()
            val result = idna.nameToASCII(host, StringBuilder(), info).toString().lowercase()
            result.takeIf { !info.hasErrors() && syntax.matches(it) }
        } catch (_: RuntimeException) { null }
    }

    internal fun legacyAscii(host: String): String? =
        try { IDN.toASCII(host.lowercase()).lowercase().takeIf { syntax.matches(it) } }
        catch (_: IllegalArgumentException) { null }

    /**
     * JVM unit tests use stub Android methods; no platform converter is
     * available there. Fail closed for mappings that cannot round-trip rather
     * than quietly use IDNA2003's different destination. The on-device path
     * instead fails closed if ICU is unavailable or throws.
     */
    internal fun conservativeAscii(host: String): String? {
        val ascii = legacyAscii(host) ?: return null
        val original = Normalizer.normalize(host.lowercase(), Normalizer.Form.NFC)
        val roundTrip = Normalizer.normalize(IDN.toUnicode(ascii).lowercase(), Normalizer.Form.NFC)
        return ascii.takeIf { original == roundTrip }
    }
}
