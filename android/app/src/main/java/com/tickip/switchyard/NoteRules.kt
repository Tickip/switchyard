package com.tickip.switchyard

import org.json.JSONException
import org.json.JSONObject

/*
 * Website notifications: what a page may ask for and how much of it is shown, as plain code
 * without Android in it, so it can be tested on the JVM. The page's side is res/raw/notifications.js.
 */

/** Whether a site may show notifications. [js] is the name websites know it by. */
enum class NotePermission(val js: String) {
    ASK("default"), ALLOWED("granted"), BLOCKED("denied");

    companion object {
        fun read(value: Any?): NotePermission = entries.firstOrNull { it.name == value } ?: ASK

        /** What a page gets to hear: there is no point in allowing what Android doesn't show. */
        fun forPage(site: NotePermission, androidShows: Boolean): NotePermission =
            if (site == ALLOWED && !androidShows) BLOCKED else site

        /** An answer is about a website: [after] keeps it, and the yes to plain http, only for sites that stayed on their origin. */
        fun afterChange(before: List<Site>, after: List<Site>): List<Site> {
            val old = before.associateBy { it.id }
            return after.map { site ->
                val was = old[site.id]
                if (was == null || Address.sameOrigin(was.url, site.url)) site else site.copy(notes = ASK, httpAccepted = false)
            }
        }
    }
}

/** What a page sends. Anybody can write a page, so all of it is checked, cut short and cleaned. */
sealed class NoteMessage {
    /** A new page is there. */
    object Hello : NoteMessage()
    object Ask : NoteMessage()

    /** [id] is the page's own number for it. */
    data class Show(val id: Int, val title: String, val body: String, val tag: String?, val silent: Boolean, val renotify: Boolean) : NoteMessage()
    data class Close(val id: Int) : NoteMessage()

    companion object {
        /** More than the longest that our script sends. */
        const val MAX_LENGTH = 16 * 1024

        /** Null for anything the script wouldn't send. */
        fun read(text: String?): NoteMessage? {
            if (text == null || text.length > MAX_LENGTH) return null
            return try {
                val o = JSONObject(text)
                val id = o.opt("id") as? Int
                when (o.opt("do")) {
                    "hello" -> Hello
                    "ask" -> Ask
                    "close" -> id?.let { Close(it) }
                    "show" -> id?.let {
                        Show(
                            it,
                            DeviceText.clean(o.opt("title") as? String ?: ""),
                            DeviceText.clean(o.opt("body") as? String ?: "", Feed.MAX_BODY),
                            DeviceText.shortId(o.opt("tag")),
                            silent = o.opt("silent") == true,
                            renotify = o.opt("renotify") == true,
                        )
                    }
                    else -> null
                }
            } catch (_: JSONException) {
                null
            } catch (_: StackOverflowError) {
                null // Thousands of brackets inside each other.
            }
        }
    }
}

/** One site's notifications: which are showing, oldest first, and how fast they come. */
class NoteShelf(showing: List<String> = emptyList()) {
    private val keys = LinkedHashSet(showing)
    private val times = ArrayDeque<Long>()

    /** Puts [key] on it and returns the ones that must make room; null when this one is too much. [now] never goes back. */
    fun add(key: String, now: Long): List<String>? {
        while (times.isNotEmpty() && now - times.first() >= 60_000) times.removeFirst()
        if (times.size >= MAX_A_MINUTE) return null
        times.addLast(now)
        keys.remove(key)
        keys.add(key)
        val old = keys.take((keys.size - MAX_SHOWING).coerceAtLeast(0))
        keys.removeAll(old.toSet())
        return old
    }

    fun remove(key: String) { keys.remove(key) }

    companion object {
        const val MAX_SHOWING = 5
        const val MAX_A_MINUTE = 20
    }
}

/** Keeps a page from asking over and over: once per page, and after a box without an answer only once the page was touched again. */
class NoteAsking {
    private var askedHere = false
    private var touchesThen = -1

    fun newPage() { askedHere = false }

    /** [touches]: how often the page was touched so far. */
    fun mayAsk(touches: Int): Boolean = !askedHere && touches > touchesThen

    fun asked(touches: Int) {
        askedHere = true
        touchesThen = touches
    }
}

/**
 * Whether a loaded page keeps running. The web view stops a page about a minute after it goes
 * out of sight, so one that should go on must not be told that it did.
 */
object RunRule {
    /** [notes]: the site may show notifications. [serviceOn]: Android lets the app run in the background now. */
    fun runs(appOnScreen: Boolean, shown: Boolean, notes: Boolean, background: Boolean, serviceOn: Boolean): Boolean =
        if (appOnScreen) shown || notes || background else background && serviceOn
}
