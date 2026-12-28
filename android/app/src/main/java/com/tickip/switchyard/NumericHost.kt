package com.tickip.switchyard

/**
 * Strict numeric IPv6 parser and canonical serializer, with no DNS lookups.
 * Canonical serializer for new inputs; older stored keys are not rewritten.
 * IPv4 browser aliases are recognized for protection, never activated as a new
 * ambiguous address without the user entering its dotted-decimal form.
 */
internal object NumericHost {
    private fun ipv4Number(text: String): Long? {
        if (text.isEmpty()) return null
        val radix = when {
            text.startsWith("0x", ignoreCase = true) -> 16
            text.length > 1 && text.startsWith("0") -> 8
            else -> 10
        }
        val digits = when (radix) { 16 -> text.drop(2); 8 -> text.drop(1); else -> text }
        if (digits.isEmpty()) return 0
        if (digits.any { it.digitToIntOrNull(radix) == null || it.code >= 128 }) return null
        // Explicit bounded accumulation: aliases must never overflow into another address.
        var value = 0L
        for (c in digits) {
            value = value * radix + c.digitToInt(radix)
            if (value > 0xffffffffL) return null
        }
        return value
    }

    private val hexadecimal = Regex("0x[0-9a-f]*", RegexOption.IGNORE_CASE)

    fun endsInNumber(host: String): Boolean {
        val last = host.removeSuffix(".").substringAfterLast('.')
        return last.isNotEmpty() && (last.all { it in '0'..'9' } || hexadecimal.matches(last))
    }

    /** WHATWG special-host IPv4 number serialization, only for guarding legacy aliases. */
    fun ipv4Canonical(host: String): String? {
        val parts = host.removeSuffix(".").split('.')
        if (parts.size !in 1..4) return null
        val numbers = parts.map { ipv4Number(it) ?: return null }
        if (numbers.dropLast(1).any { it > 255 }) return null
        val lastLimit = 1L shl (8 * (5 - numbers.size))
        if (numbers.last() >= lastLimit) return null
        var address = numbers.last()
        numbers.dropLast(1).forEachIndexed { i, n -> address += n shl (8 * (3 - i)) }
        return (3 downTo 0).joinToString(".") { ((address shr (8 * it)) and 255).toString() }
    }

    fun ipv6Canonical(literal: String): String? {
        if (!literal.startsWith("[") || !literal.endsWith("]")) return null
        val text = literal.substring(1, literal.length - 1)
        if (':' !in text || text.any { it.lowercaseChar() !in "0123456789abcdef:." }) return null
        val firstCompression = text.indexOf("::")
        if (firstCompression >= 0 && firstCompression != text.lastIndexOf("::")) return null
        val left = if (firstCompression < 0) text else text.substring(0, firstCompression)
        val right = if (firstCompression < 0) "" else text.substring(firstCompression + 2)
        fun pieces(part: String, mayEndInIPv4: Boolean): List<Int>? {
            if (part.isEmpty()) return emptyList()
            val tokens = part.split(':')
            val result = mutableListOf<Int>()
            for ((index, token) in tokens.withIndex()) {
                if ('.' in token) {
                    if (!mayEndInIPv4 || index != tokens.lastIndex) return null
                    val bytes = token.split('.')
                    if (bytes.size != 4) return null
                    val nums = bytes.map {
                        if (it.isEmpty() || it.length > 3 || (it.length > 1 && it[0] == '0') ||
                            !it.all { c -> c in '0'..'9' }) return null
                        it.toIntOrNull()?.takeIf { n -> n in 0..255 } ?: return null
                    }
                    result += (nums[0] shl 8) or nums[1]
                    result += (nums[2] shl 8) or nums[3]
                } else {
                    if (token.isEmpty() || token.length > 4) return null
                    result += token.toIntOrNull(16) ?: return null
                }
            }
            return result
        }
        val before = pieces(left, firstCompression < 0) ?: return null
        val after = pieces(right, true) ?: return null
        val missing = 8 - before.size - after.size
        val all = if (firstCompression < 0) {
            if (missing != 0) return null
            before
        } else {
            if (missing <= 0) return null
            before + List(missing) { 0 } + after
        }
        val hex = all.map { it.toString(16) }
        // Longest zero run; first when tied; never compress a single zero.
        var bestStart = -1
        var bestLength = 1
        var i = 0
        while (i < all.size) {
            if (all[i] != 0) { i++; continue }
            val start = i
            while (i < all.size && all[i] == 0) i++
            if (i - start > bestLength) {
                bestStart = start
                bestLength = i - start
            }
        }
        val serialized = if (bestStart < 0) hex.joinToString(":")
        else hex.take(bestStart).joinToString(":") + "::" + hex.drop(bestStart + bestLength).joinToString(":")
        return "[$serialized]"
    }
}
