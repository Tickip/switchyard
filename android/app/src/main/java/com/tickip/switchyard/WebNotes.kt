package com.tickip.switchyard

import android.annotation.SuppressLint
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.os.SystemClock
import android.webkit.WebView
import androidx.webkit.JavaScriptReplyProxy
import androidx.webkit.ScriptHandler
import androidx.webkit.WebMessageCompat
import androidx.webkit.WebViewCompat
import androidx.webkit.WebViewFeature
import org.json.JSONObject
import java.util.UUID

/** The notifications that websites make, on Android's side. The rules are in [NoteMessage] and [NoteShelf]. Main thread. */
object WebNotes {
    private const val CHANNEL = "web"
    private const val NOTE = 8

    /** Told when one is swiped away, while there is a screen with pages. */
    var onSwiped: ((siteId: String, key: String) -> Unit)? = null

    private val shelves = mutableMapOf<String, NoteShelf>()

    private fun manager(context: Context) = context.getSystemService(NotificationManager::class.java)

    /** Keeps these apart from the app's own alerts, whose tags start with the site's id. */
    private fun prefix(siteId: String) = "web|$siteId|"

    private fun showing(context: Context) =
        manager(context).activeNotifications.filter { it.id == NOTE && it.tag != null }.sortedBy { it.postTime }.map { it.tag }

    private fun shelf(context: Context, siteId: String) = shelves.getOrPut(siteId) {
        NoteShelf(showing(context).filter { it.startsWith(prefix(siteId)) }.map { it.removePrefix(prefix(siteId)) })
    }

    /** Whether Android shows them at all. */
    fun allowed(context: Context): Boolean = manager(context).let {
        it.areNotificationsEnabled() && it.getNotificationChannel(CHANNEL)?.importance != NotificationManager.IMPORTANCE_NONE
    }

    /** Returns the older ones that made room for it; null when the site shows too many. */
    fun show(context: Context, site: Site, key: String, note: NoteMessage.Show): List<String>? {
        val old = shelf(context, site.id).add(key, SystemClock.elapsedRealtime()) ?: return null
        old.forEach { manager(context).cancel(prefix(site.id) + it, NOTE) }
        val tag = prefix(site.id) + key
        // As with alerts: only ids, no address.
        fun intent(to: Class<*>) = Intent(context, to).setIdentifier(tag)
            .putExtra(HomeScreen.EXTRA_SITE_ID, site.id).putExtra(HomeScreen.EXTRA_NOTE_KEY, key)
        val flags = PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        Alerts.post(
            context, tag, NOTE, CHANNEL, R.string.channel_web, NotificationManager.IMPORTANCE_DEFAULT,
            // The user's own name for the site always comes first, so one site can't pass for another.
            title = if (note.title.isEmpty()) context.displayLabel(site.name) else context.getString(R.string.feed_item_title, context.displayLabel(site.name), context.displayLabel(note.title)),
            text = note.body,
            quiet = note.silent,
            onlyAlertOnce = !note.renotify,
            open = PendingIntent.getActivity(context, 0, intent(MainActivity::class.java).setAction(HomeScreen.ACTION_OPEN_SITE), flags),
            away = PendingIntent.getBroadcast(context, 0, intent(AlertSwiped::class.java), flags),
        )
        return old
    }

    fun close(context: Context, siteId: String, key: String) {
        shelf(context, siteId).remove(key)
        manager(context).cancel(prefix(siteId) + key, NOTE)
    }

    fun swiped(context: Context, siteId: String, key: String) {
        close(context, siteId, key)
        onSwiped?.invoke(siteId, key)
    }

    /** After the list changed: only sites that may still show notifications keep theirs. */
    fun listChanged(context: Context, sites: List<Site>) {
        val may = sites.filter { it.notes == NotePermission.ALLOWED }.map { it.id }
        shelves.keys.retainAll(may.toSet())
        showing(context).filter { tag -> may.none { tag.startsWith(prefix(it)) } }.forEach { manager(context).cancel(it, NOTE) }
    }
}

/**
 * Gives one web view's pages the Notification that websites know from browsers, and passes on
 * what they do with it. Only for the main page, and only on the site's own origin. Main thread.
 */
@SuppressLint("RequiresFeature") // Checked once, in [supported]; lint doesn't see that.
class PageNotes(
    private val context: Context,
    private val web: WebView,
    private var site: Site,
    /** How often the page was touched so far. */
    private val touches: () -> Int,
    private val active: () -> Boolean,
    /** Puts the question on screen; [answered] follows. False when that can't be done now. */
    private val ask: () -> Boolean,
) {
    private val supported =
        WebViewFeature.isFeatureSupported(WebViewFeature.WEB_MESSAGE_LISTENER) && WebViewFeature.isFeatureSupported(WebViewFeature.DOCUMENT_START_SCRIPT)
    private val origin = Address.origin(site.url)
    private var script: ScriptHandler? = null

    /** The way to the page that is loaded now, and its own numbers for what it shows. */
    private var page: JavaScriptReplyProxy? = null
    private val numbers = mutableMapOf<String, Int>()

    private val asking = NoteAsking()
    private var permission = current()
    private var away = false

    private fun current() = NotePermission.forPage(site.notes, WebNotes.allowed(context))

    /** Before the first page is loaded. */
    fun start() {
        if (!supported || origin == null) return
        try {
            WebViewCompat.addWebMessageListener(web, BRIDGE, setOf(origin)) { _, message, from, isMainFrame, reply ->
                if (active() && isMainFrame && Address.origin(from.toString()) == origin) onMessage(message, reply)
            }
            addScript()
        } catch (_: IllegalArgumentException) {
            // A host name the web view can't make a rule of: its pages stay as they are.
        }
    }

    /** A page reads the permission without waiting for an answer, so the script has to bring it along. */
    private fun addScript() {
        script?.remove()
        val text = context.resources.openRawResource(R.raw.notifications).use { it.readBytes().toString(Charsets.UTF_8) }
        script = WebViewCompat.addDocumentStartJavaScript(web, text.trimEnd() + "('${permission.js}');", setOf(origin!!))
    }

    /** The site's settings, or Android's, may have changed. */
    fun update(now: Site) {
        site = now
        val new = current()
        if (new == permission) return
        permission = new
        if (script != null) addScript()
        say { put("permission", new.js) }
    }

    /** Every question of a page gets an answer: also when the box was closed without one, or never came up. */
    fun answered(now: Site) {
        update(now)
        say { put("permission", permission.js).put("answer", true) }
    }

    /** Tells the page whether it is on screen, which the web view doesn't know while it is kept running. */
    fun setAway(value: Boolean) {
        if (away == value) return
        away = value
        say { put("away", value) }
    }

    fun tapped(key: String) = event("click", numbers.remove(key))

    fun closed(key: String) = event("close", numbers.remove(key))

    private fun event(name: String, number: Int?) {
        if (number != null) say { put("event", name).put("id", number) }
    }

    private fun say(what: JSONObject.() -> Unit) { if (active()) page?.postMessage(JSONObject().apply(what).toString()) }

    private fun onMessage(message: WebMessageCompat, reply: JavaScriptReplyProxy) {
        if (message.type != WebMessageCompat.TYPE_STRING) return
        when (val said = NoteMessage.read(message.data)) {
            null -> Unit
            NoteMessage.Hello -> {
                page = reply
                numbers.clear()
                asking.newPage()
                say { put("permission", permission.js).put("away", away) }
            }
            NoteMessage.Ask -> {
                if (permission != NotePermission.ASK || !asking.mayAsk(touches()) || !ask()) return answered(site)
                asking.asked(touches())
            }
            is NoteMessage.Show -> show(said)
            is NoteMessage.Close -> numbers.entries.firstOrNull { it.value == said.id }?.key?.let {
                numbers.remove(it)
                WebNotes.close(context, site.id, it)
            }
        }
    }

    private fun show(note: NoteMessage.Show) {
        // One without a tag never takes the place of another, also not one from an earlier page.
        val key = note.tag?.let { "tag:$it" } ?: UUID.randomUUID().toString()
        val old = if (permission == NotePermission.ALLOWED) WebNotes.show(context, site, key, note) else null
        if (old == null) return event("error", note.id)
        old.forEach { closed(it) }
        numbers[key] = note.id
        event("show", note.id)
    }

    private companion object {
        const val BRIDGE = "switchyardNotifications"
    }
}
