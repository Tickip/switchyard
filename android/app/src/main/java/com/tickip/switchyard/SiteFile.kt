package com.tickip.switchyard

import org.json.JSONArray
import org.json.JSONException
import org.json.JSONObject

/**
 * The site list as text: for the phone's own storage (with ids) and for the
 * exported file (without). Neither ever holds a password or a cookie. What a site may do on
 * this phone (notifications, running in the background, plain http on the internet, app identification) isn't in the file, so a file can't grant it.
 */
object SiteFile {
    const val MAX_BYTES = 256 * 1024
    const val MAX_SITES = 200
    private const val FORMAT = 1

    /** Some editors put this invisible mark in front of a saved file. */
    private val BYTE_ORDER_MARK = Char(0xFEFF)

    /** What an imported file holds. [skipped] counts entries that were unusable or listed twice. */
    sealed class Parsed {
        data class Ok(val sites: List<Site>, val skipped: Int) : Parsed()
        object NotAList : Parsed()
        object TooNew : Parsed()
    }

    // ── the phone's own copy ─────────────────────────────────────────

    fun encode(sites: List<Site>): String = JSONArray().apply {
        sites.forEach { put(json(it).put("id", it.id).put("storage", it.storage).put("notes", it.notes.name).put("background", it.background).put("httpAccepted", it.httpAccepted).put("identifyApp", it.identifyApp)) }
    }.toString()

    fun decode(text: String?): List<Site> = try {
        val array = JSONArray(text ?: "[]")
        (0 until array.length()).mapNotNull { i ->
            val o = array.opt(i) as? JSONObject
            val id = o?.opt("id") as? String
            if (o == null || id.isNullOrEmpty()) null else read(o, id)?.copy(
                storage = o.opt("storage") as? String ?: "",
                notes = NotePermission.read(o.opt("notes")),
                background = o.opt("background") == true,
                httpAccepted = o.opt("httpAccepted") == true,
                identifyApp = o.opt("identifyApp") == true,
            )
        }.distinctBy { it.id }
    } catch (_: JSONException) {
        emptyList()
    }

    // ── the exported file ────────────────────────────────────────────

    fun export(sites: List<Site>): String = JSONObject()
        .put("app", "switchyard")
        .put("format", FORMAT)
        .put("sites", JSONArray().apply { sites.forEach { put(json(it)) } })
        .toString(2) + "\n"

    /** Checks an exported file. Only http and https addresses get through; ids are always made fresh. */
    fun import(text: String, newId: () -> String): Parsed {
        val root = try { JSONObject(if (text.startsWith(BYTE_ORDER_MARK)) text.drop(1) else text) } catch (_: JSONException) { return Parsed.NotAList }
        val format = (root.opt("format") as? Number)?.toInt()
        val array = root.opt("sites") as? JSONArray
        if (root.opt("app") != "switchyard" || format == null || format < 1) return Parsed.NotAList
        if (format > FORMAT) return Parsed.TooNew
        if (array == null || array.length() > MAX_SITES) return Parsed.NotAList
        val sites = (0 until array.length())
            .mapNotNull { i -> (array.opt(i) as? JSONObject)?.let { read(it, newId()) } }
            .distinctBy { it.url }
        return Parsed.Ok(sites, array.length() - sites.size)
    }

    private fun json(s: Site) = JSONObject()
        .put("name", s.name)
        .put("address", s.url)
        .put("pullToRefresh", s.pullToRefresh)
        .put("color", s.color)
        .put("alertDown", s.alertDown)
        .put("alertPrinter", s.alertPrinter)
        .put("alertSite", s.alertFeed)
        .apply { s.feedUrl?.let { put("alertsAddress", it) } }
        .apply { s.loginUrl?.let { put("loginPage", it) } }

    private fun read(o: JSONObject, id: String): Site? {
        val url = (o.opt("address") as? String)?.let { Address.normalize(it) } ?: return null
        val name = (o.opt("name") as? String)?.let { Site.cleanName(it) }.orEmpty()
        val login = (o.opt("loginPage") as? String)?.let { Address.loginPage(it, url) } as? Address.LoginPage.Ok
        val feed = (o.opt("alertsAddress") as? String)?.let { Address.loginPage(it, url) } as? Address.LoginPage.Ok
        return Site(
            id = id,
            name = name.ifEmpty { Address.display(url).take(Site.MAX_NAME) },
            url = url,
            loginUrl = login?.url,
            pullToRefresh = o.opt("pullToRefresh") as? Boolean ?: true,
            color = (o.opt("color") as? Number)?.toInt()?.takeIf { it in Site.COLORS.indices } ?: 0,
            alertDown = o.opt("alertDown") == true,
            alertPrinter = o.opt("alertPrinter") == true,
            alertFeed = o.opt("alertSite") == true && feed?.url != null,
            feedUrl = feed?.url,
        )
    }
}

/** What importing [file] would do to the list, worked out before anything changes. */
class ImportPlan(private val existing: List<Site>, private val file: List<Site>) {
    private val known = existing.associateBy { it.url }
    private val fileUrls = file.map { it.url }.toSet()

    val newCount = file.count { it.url !in known }
    val sameCount = file.size - newCount

    /** Sites "replace" would take off the list. */
    val removed: List<Site> = existing.filter { it.url !in fileUrls }

    /** Keeps the list as it is and puts the new ones at the end. */
    fun add(): List<Site> = existing + file.filter { it.url !in known }

    /** The file's list instead; sites with the same address keep their id, so their icons, logins, last page and permissions stay. */
    fun replace(): List<Site> = file.map { s -> known[s.url]?.let { s.copy(id = it.id, notes = it.notes, background = it.background, httpAccepted = it.httpAccepted, identifyApp = it.identifyApp) } ?: s }
}
