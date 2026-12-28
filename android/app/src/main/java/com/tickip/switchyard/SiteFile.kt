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
    // Existing versions allowed larger lists. Recover those explicitly, with hard input
    // bounds so an arbitrary imported document cannot grow without limit.
    const val MAX_RECOVERY_BYTES = 4 * 1024 * 1024
    const val MAX_RECOVERY_SITES = 2_000

    enum class Limit { COUNT, BYTES }

    data class Size(val count: Int, val bytes: Int) {
        val limit: Limit? get() = when {
            count > MAX_SITES -> Limit.COUNT
            bytes > MAX_BYTES -> Limit.BYTES
            else -> null
        }
        val recoveryLimit: Limit? get() = when {
            count > MAX_RECOVERY_SITES -> Limit.COUNT
            bytes > MAX_RECOVERY_BYTES -> Limit.BYTES
            else -> null
        }
    }

    fun size(sites: List<Site>, exported: String = export(sites)): Size =
        Size(sites.size, exported.toByteArray(Charsets.UTF_8).size)

    /** Never make an existing over-limit dimension worse; edits, reorders and reductions remain possible. */
    fun changeLimit(before: List<Site>, after: List<Site>): Limit? {
        if (after.size > MAX_SITES && after.size > before.size) return Limit.COUNT
        val bytes = size(after).bytes
        return if (bytes > MAX_BYTES && bytes > size(before).bytes) Limit.BYTES else null
    }
    private const val FORMAT = 1

    /** Some editors put this invisible mark in front of a saved file. */
    private val BYTE_ORDER_MARK = Char(0xFEFF)

    /** What an imported file holds. [skipped] counts entries that were unusable or listed twice. */
    sealed class Parsed {
        data class Ok(val sites: List<Site>, val skipped: Int) : Parsed()
        object NotAList : Parsed()
        object TooNew : Parsed()
        object TooLarge : Parsed()
        /** An old accepted destination requires review; do not offer lossy partial replacement. */
        object LegacyAddress : Parsed()
    }

    // ── the phone's own copy ─────────────────────────────────────────

    fun encode(sites: List<Site>): String = JSONArray().apply {
        sites.forEach { site ->
            put(json(site).put("id", site.id).put("storage", site.storage).put("notes", site.notes.name)
                .put("background", site.background).put("httpAccepted", site.httpAccepted)
                .put("identifyApp", site.identifyApp).put("externalBrowser", site.externalBrowser)
                .apply { SiteIconChoice.letter(site.iconLetter)?.let { put("iconLetter", it) } }
                .apply { SiteIconChoice.ref(site.iconImage)?.let { put("iconImage", it) } })
        }
    }.toString()

    fun decode(text: String?): List<Site> = try {
        val array = JSONArray(text ?: "[]")
        (0 until array.length()).mapNotNull { i ->
            val o = array.opt(i) as? JSONObject
            val id = o?.opt("id") as? String
            if (o == null || id.isNullOrEmpty()) null else read(o, id, stored = true)?.copy(
                storage = o.opt("storage") as? String ?: "",
                notes = NotePermission.read(o.opt("notes")),
                background = o.opt("background") == true,
                httpAccepted = o.opt("httpAccepted") == true,
                identifyApp = o.opt("identifyApp") == true,
                externalBrowser = o.opt("externalBrowser") == true,
                iconLetter = SiteIconChoice.letter(o.opt("iconLetter") as? String),
                iconImage = SiteIconChoice.ref(o.opt("iconImage") as? String),
            )
        }.distinctBy { it.id }
    } catch (_: JSONException) {
        emptyList()
    }

    /** References from the durable startup file, independent of URL parsing. Missing/corrupt list = no GC. */
    internal fun startupIconFiles(text: String?): Set<String>? {
        // Only an explicitly saved empty array proves that there are no references.
        // A missing preferences value may indicate a failed restore or lost list.
        if (text == null) return null
        return try {
            val array = JSONArray(text)
            val keep = mutableSetOf<String>()
            for (i in 0 until array.length()) {
                val row = array.opt(i) as? JSONObject ?: return null
                val id = (row.opt("id") as? String)?.takeIf { it.isNotEmpty() } ?: return null
                if (!row.has("iconImage")) continue
                val ref = row.opt("iconImage") as? String ?: return null
                val file = SiteIconChoice.fileName(id, ref) ?: return null
                keep += file
            }
            keep
        } catch (_: Exception) { null }
    }

    // ── the exported file ────────────────────────────────────────────

    fun export(sites: List<Site>): String = JSONObject()
        .put("app", "switchyard")
        .put("format", FORMAT)
        .put("sites", JSONArray().apply { sites.forEach { put(json(it)) } })
        .toString(2) + "\n"

    /**
     * Deliberately allowlisted sharing format, distinct from the complete private backup.
     * Only normalized origins survive: paths, queries, fragments, names, endpoint URLs,
     * local state and all settings are absent. Even origins may reveal private networks.
     */
    data class SanitizedShare(
        val text: String,
        val origins: List<String>,
        val sourceCount: Int,
        val size: Size,
    )

    fun sanitizedShare(sites: List<Site>): SanitizedShare {
        val origins = sites.mapNotNull { site ->
            site.url.takeIf(Address::safeNetworkUrl)?.let(Address::parse)?.let { it.base + "/" }
        }.distinct()
        val text = JSONObject()
            .put("app", "switchyard")
            .put("format", FORMAT)
            .put("sanitized", true)
            .put("sites", JSONArray().apply {
                origins.forEach { put(JSONObject().put("address", it)) }
            }).toString(2) + "\n"
        // Import reconstructs default labels/settings before checking the normal and recovery limits.
        val imported = origins.map { Site("", Address.display(it).take(Site.MAX_NAME), it) }
        return SanitizedShare(text, origins, sites.size, size(imported))
    }

    /** Checks an exported file. Only http and https addresses get through; ids are always made fresh. */
    fun import(text: String, newId: () -> String): Parsed {
        if (text.toByteArray(Charsets.UTF_8).size > MAX_RECOVERY_BYTES) return Parsed.TooLarge
        val root = try {
            JSONObject(if (text.startsWith(BYTE_ORDER_MARK)) text.drop(1) else text)
        } catch (_: JSONException) {
            return Parsed.NotAList
        } catch (_: StackOverflowError) {
            return Parsed.NotAList // A small but deeply nested file is not a site list.
        }
        val format = (root.opt("format") as? Number)?.toInt()
        val array = root.opt("sites") as? JSONArray
        if (root.opt("app") != "switchyard" || format == null || format < 1) return Parsed.NotAList
        if (format > FORMAT) return Parsed.TooNew
        if (array == null) return Parsed.NotAList
        if (array.length() > MAX_RECOVERY_SITES) return Parsed.TooLarge
        // Format 1 older exports used legacy normalized host keys. Refuse a
        // backup whose accepted old address or related endpoint would change
        // identity or be rejected now, rather than silently merge/drop entries.
        for (i in 0 until array.length()) {
            val o = array.opt(i) as? JSONObject ?: continue
            val input = o.opt("address") as? String ?: continue
            val old = Address.normalizeStored(input) ?: continue
            val current = Address.normalize(input)
            if (current == null || Address.origin(old) != Address.origin(current)) return Parsed.LegacyAddress
            for (field in listOf("loginPage", "alertsAddress")) {
                val page = o.opt(field) as? String ?: continue
                val prior = (Address.storedLoginPage(page, old) as? Address.LoginPage.Ok)?.url ?: continue
                val next = (Address.loginPage(page, current) as? Address.LoginPage.Ok)?.url
                if (next == null || Address.origin(prior) != Address.origin(next)) return Parsed.LegacyAddress
            }
        }
        val sites = (0 until array.length())
            .mapNotNull { i -> (array.opt(i) as? JSONObject)?.let { read(it, newId()) } }
            .distinctBy { it.url }
        // Normalization and pretty-printing can make a short input file larger when exported.
        if (size(sites).recoveryLimit != null) return Parsed.TooLarge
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
        // Optional keys keep old/default lists exactly the same size and shape.
        .apply {
            if (s.display.textZoom != 0) put("textZoom", s.display.textZoom)
            if (s.display.desktop) put("desktopView", true)
            if (s.display.darkPages) put("darkPages", true)
        }
        .apply { Site.cleanGroup(s.group)?.let { put("group", it) } }

    private fun read(o: JSONObject, id: String, stored: Boolean = false): Site? {
        val url = (o.opt("address") as? String)?.let {
            if (stored) Address.normalizeStored(it) else Address.normalize(it)
        } ?: return null
        val name = (o.opt("name") as? String)?.let { Site.cleanName(it) }.orEmpty()
        fun endpoint(field: String) = (o.opt(field) as? String)?.let {
            if (stored) Address.storedLoginPage(it, url) else Address.loginPage(it, url)
        } as? Address.LoginPage.Ok
        val login = endpoint("loginPage")
        val feed = endpoint("alertsAddress")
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
            display = SiteDisplay(
                textZoom = SiteDisplay.readZoom(o.opt("textZoom")),
                desktop = o.opt("desktopView") == true,
                darkPages = o.opt("darkPages") == true,
            ),
            group = Site.cleanGroup(o.opt("group") as? String),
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
    fun replace(): List<Site> = file.map { s -> known[s.url]?.let { s.copy(id = it.id, notes = it.notes, background = it.background, httpAccepted = it.httpAccepted, identifyApp = it.identifyApp, externalBrowser = it.externalBrowser, iconLetter = it.iconLetter, iconImage = it.iconImage) } ?: s }
}
