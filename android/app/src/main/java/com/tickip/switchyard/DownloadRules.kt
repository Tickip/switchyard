package com.tickip.switchyard

import java.net.MalformedURLException
import java.net.URL
import java.net.URLDecoder

/** Names and checks for downloads. Plain functions, tested on the JVM. */
object DownloadRules {
    /**
     * Where a redirect leads. Null when that can't be read, or when the connection would go to
     * another host than the one [Address] sees, which is the one that gets checked.
     */
    fun redirect(from: String, location: String): String? {
        val to = try { URL(URL(from), location) } catch (_: MalformedURLException) { return null }
        return to.toString().takeIf { url -> Address.parse(url)?.host == to.host.lowercase() }
    }

    private val extended = Regex("""filename\*\s*=\s*([\w-]+)'[^']*'([^;\s]+)""", RegexOption.IGNORE_CASE)
    private val quoted = Regex("""filename\s*=\s*"((?:[^"\\]|\\.)*)"""", RegexOption.IGNORE_CASE)
    private val bare = Regex("""filename\s*=\s*([^;"]+)""", RegexOption.IGNORE_CASE)

    /** The name to save under: what the site suggests, else the end of the address. [extension] is a guess from the type. */
    fun fileName(url: String, contentDisposition: String?, extension: String?): String {
        val cd = contentDisposition.orEmpty()
        val suggested = extended.find(cd)?.let { m ->
            try { URLDecoder.decode(m.groupValues[2].replace("+", "%2B"), m.groupValues[1]) } catch (_: Exception) { null }
        } ?: quoted.find(cd)?.groupValues?.get(1)?.replace(Regex("""\\(.)"""), "$1")
            ?: bare.find(cd)?.groupValues?.get(1)
        val fromUrl = {
            Address.parse(url)?.path?.trimEnd('/')?.substringAfterLast('/')?.let {
                try { URLDecoder.decode(it.replace("+", "%2B"), "UTF-8") } catch (_: Exception) { it }
            }
        }
        val name = clean(suggested).ifEmpty { clean(fromUrl()) }.ifEmpty { "download" }
        return if ('.' !in name && !extension.isNullOrEmpty()) "$name.$extension" else name
    }

    /** No folders, no hidden files, nothing Android's storage refuses, and not endlessly long. */
    private fun clean(name: String?): String {
        val s = name.orEmpty().substringAfterLast('/').substringAfterLast('\\')
            .map { if (it.isISOControl() || it in "\"*:<>?|") '_' else it }.joinToString("").trim().trimStart('.')
        if (s.length <= 120) return s
        val ext = s.substringAfterLast('.', "").takeIf { it.length in 1..10 }
        return if (ext == null) s.take(120) else s.take(119 - ext.length) + "." + ext
    }

    /** A web page came back where something else was expected: most likely a login page. */
    fun isUnexpectedPage(expectedType: String?, gotType: String?, name: String): Boolean {
        fun html(t: String?) = t?.substringBefore(';')?.trim()?.lowercase() in setOf("text/html", "application/xhtml+xml")
        return html(gotType) && !html(expectedType) && !name.lowercase().let { it.endsWith(".html") || it.endsWith(".htm") }
    }
}
