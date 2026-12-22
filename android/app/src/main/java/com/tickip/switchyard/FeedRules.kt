package com.tickip.switchyard

import org.json.JSONArray
import org.json.JSONException
import org.json.JSONObject
import java.security.MessageDigest
import java.time.DateTimeException
import java.time.OffsetDateTime

/*
 * Alerts that a site offers itself: reading its answer and deciding what to show, as plain
 * code without Android in it, so it can be tested on the JVM. The README describes the format.
 */

/** A site's own alerts, as it sent them. All text has been cleaned and cut short. */
data class Feed(
    /** When the site took this reading (ms since epoch); null when it doesn't say in a readable way. */
    val checkedAt: Long?,
    val level: Level,
    /** Parts of the site that couldn't be read this time, so silence about them means nothing. */
    val unread: Set<String>,
    val items: List<Item>,
    val daily: Daily?,
) {
    enum class Level { OK, WATCH, NEEDS }

    /** [url] is as sent; see [FeedUrl]. */
    data class Item(val id: String, val needs: Boolean, val title: String, val body: String, val url: String?)

    data class Daily(val id: String, val title: String, val body: String)

    companion object {
        const val FORMAT = 1
        const val MAX_BODY = 300
        private const val MAX_ID = 150

        /** Never a guess: whatever doesn't fit the format as a whole is [FeedAnswer.NotFeed]. */
        fun read(text: String): FeedAnswer = try {
            val o = JSONObject(text)
            val format = o.opt("format") as? Int
            when {
                format == null || format < 1 -> FeedAnswer.NotFeed
                format > FORMAT -> FeedAnswer.Newer
                else -> feed(o)?.let { FeedAnswer.Reading(it) } ?: FeedAnswer.NotFeed
            }
        } catch (_: JSONException) {
            FeedAnswer.NotFeed
        } catch (_: StackOverflowError) {
            FeedAnswer.NotFeed // Thousands of brackets inside each other.
        }

        private fun feed(o: JSONObject): Feed? {
            val level = level(o.opt("level")) ?: return null
            val unread = if (o.isNull("unread")) emptyList() else (o.opt("unread") as? JSONArray)?.all { it as? String } ?: return null
            // An entry that can't be read could be a known problem: leaving it out would look like "solved".
            val items = (o.opt("items") as? JSONArray)?.all { item(it as? JSONObject) } ?: return null
            val daily = (o.opt("daily") as? JSONObject)?.let { d ->
                id(d.opt("id"))?.let { Daily(it, text(d, "title", DeviceText.MAX), text(d, "body", MAX_BODY)) }
            }
            return Feed(time(o.opt("checked_at")), level, unread.toSet(), items.sortedByDescending { it.needs }.distinctBy { it.id }, daily)
        }

        private fun item(o: JSONObject?): Item? {
            val id = id(o?.opt("id")) ?: return null
            val title = text(o!!, "title", DeviceText.MAX).ifEmpty { DeviceText.clean(id) }
            // A level from some later version is no reason to alert.
            return Item(id, level(o.opt("level")) == Level.NEEDS, title, text(o, "body", MAX_BODY), (o.opt("url") as? String)?.takeIf { it.length <= FeedUrl.MAX })
        }

        private fun level(value: Any?) = Level.entries.firstOrNull { it.name.lowercase() == value }

        /** Ids are never shown. A very long one is cut, with a checksum so that two of them don't become one. */
        private fun id(value: Any?): String? {
            val id = (value as? String)?.ifEmpty { null } ?: return null
            if (id.length <= MAX_ID) return id
            val sum = MessageDigest.getInstance("SHA-256").digest(id.toByteArray()).joinToString("") { "%02x".format(it) }
            return id.take(MAX_ID) + "~" + sum.take(32)
        }

        private fun text(o: JSONObject, key: String, max: Int) = DeviceText.clean(o.opt(key) as? String ?: "", max)

        private fun time(value: Any?): Long? = try {
            (value as? String)?.let { OffsetDateTime.parse(it).toInstant().toEpochMilli() }
        } catch (_: DateTimeException) {
            null
        } catch (_: ArithmeticException) {
            null
        }

        /** Every element through [read]; null as soon as one is no good. */
        private fun <T : Any> JSONArray.all(read: (Any?) -> T?): List<T>? = (0 until length()).map { read(opt(it)) ?: return null }
    }
}

/** What asking for a site's alerts gave. No answer at all is null instead. */
sealed class FeedAnswer {
    data class Reading(val feed: Feed) : FeedAnswer()
    /** 503: the site works, but has no fresh reading. */
    object NoReading : FeedAnswer()
    object KeyRefused : FeedAnswer()
    object NotSetUp : FeedAnswer()
    /** Not asked: there is no key. */
    object NoKey : FeedAnswer()
    /** A format from after this version of the app. */
    object Newer : FeedAnswer()
    /** Something else altogether, such as another device at this address on somebody else's network. */
    object NotFeed : FeedAnswer()
}

/** How it went, for the site's settings. */
data class FeedCheck(val result: Result, val level: Feed.Level? = null, val needs: Int = 0, val readAt: Long? = null) {
    enum class Result { READING, NO_READING, KEY_REFUSED, NOT_SET_UP, NO_KEY, NEWER, NOT_FEED, SILENT }

    companion object {
        fun of(answer: FeedAnswer?) = when (answer) {
            null -> FeedCheck(Result.SILENT)
            is FeedAnswer.Reading -> FeedCheck(Result.READING, answer.feed.level, answer.feed.items.count { it.needs }, answer.feed.checkedAt)
            FeedAnswer.NoReading -> FeedCheck(Result.NO_READING)
            FeedAnswer.KeyRefused -> FeedCheck(Result.KEY_REFUSED)
            FeedAnswer.NotSetUp -> FeedCheck(Result.NOT_SET_UP)
            FeedAnswer.NoKey -> FeedCheck(Result.NO_KEY)
            FeedAnswer.Newer -> FeedCheck(Result.NEWER)
            FeedAnswer.NotFeed -> FeedCheck(Result.NOT_FEED)
        }
    }
}

/** Where a tapped alert leads. */
object FeedUrl {
    const val MAX = 500
    private val scheme = Regex("""^[A-Za-z][A-Za-z0-9+.-]*:""")

    /** [raw] as an address on the site's own origin; null for anything else, and then the site just opens. */
    fun resolve(raw: String?, siteUrl: String): String? {
        val site = Address.parse(siteUrl) ?: return null
        // Browsers drop line breaks, and read "\" as "/", which could turn a path into another host.
        if (raw.isNullOrEmpty() || raw.length > MAX || raw.any { it <= ' ' || it == '\\' || it.isISOControl() }) return null
        val url = when {
            scheme.containsMatchIn(raw) -> raw
            raw.startsWith("//") -> return null
            raw.startsWith("/") -> site.base + raw
            raw.startsWith("?") -> site.base + site.path + raw
            raw.startsWith("#") -> site.base + site.path + (site.query?.let { "?$it" } ?: "") + raw
            else -> site.base + site.path.substringBeforeLast('/') + "/" + raw
        }
        val to = Address.parse(url) ?: return null
        return url.takeIf { to.origin == site.origin && !to.hasUser }
    }
}

/** The key as pasted, made fit for a request. */
object FeedKey {
    private const val MAX = 500

    /** Without the spaces and line breaks that come along with a paste; null when it can't be a key. */
    fun clean(input: String): String? =
        input.filterNot { it.isWhitespace() || it.isISOControl() || Character.getType(it).toByte() == Character.FORMAT || it == '\u00A0' }
            .takeIf { key -> key.length in 1..MAX && key.all { it in '!'..'~' } }
}

/** What is remembered of a site's alerts between checks. */
data class FeedMemory(
    val items: List<Known> = emptyList(),
    /** The number last shown in "and N more"; 0 when that isn't there. */
    val more: Int = 0,
    /** Problems beyond [FeedRule.MAX_STORED], and how many of those the user swiped away. */
    val overflow: Int = 0,
    val overflowHidden: Int = 0,
    /** The last daily messages shown, newest last. */
    val daily: List<String> = emptyList(),
    /** The first 503 of the present run, and how many there were. */
    val staleSince: Long? = null,
    val staleCount: Int = 0,
    val staleTold: Boolean = false,
    /** What the user knows is wrong with the key or the address. */
    val told: FeedCheck.Result? = null,
) {
    /**
     * A problem the user was told about. [own]: with its own notification, not as one of "N more".
     * [dismissed]: swiped away or opened, so it stays away. [missing]: answers in a row without it.
     */
    data class Known(
        val id: String, val title: String, val body: String, val url: String?,
        val own: Boolean, val dismissed: Boolean = false, val missing: Int = 0,
    )

    fun item(id: String?): Known? = items.firstOrNull { it.id == id }

    /** The user swiped away or opened the notification of [id], or that of "N more" when null. */
    fun dismiss(id: String?): FeedMemory =
        if (id != null) copy(items = items.map { if (it.id == id) it.copy(dismissed = true) else it })
        else copy(items = items.map { if (it.own) it else it.copy(dismissed = true) }, more = 0, overflowHidden = overflow)

    fun encode(): JSONObject = JSONObject()
        .put("items", JSONArray().apply {
            items.forEach {
                put(JSONObject().put("id", it.id).put("title", it.title).put("body", it.body).putOpt("url", it.url)
                    .put("own", it.own).put("dismissed", it.dismissed).put("missing", it.missing))
            }
        })
        .put("more", more).put("overflow", overflow).put("overflowHidden", overflowHidden)
        .put("daily", JSONArray(daily))
        .putOpt("staleSince", staleSince).put("staleCount", staleCount).put("staleTold", staleTold)
        .putOpt("told", told?.name)

    companion object {
        fun decode(o: JSONObject) = FeedMemory(
            o.optJSONArray("items").objects().mapNotNull {
                Known(
                    it.opt("id") as? String ?: return@mapNotNull null, it.optString("title"), it.optString("body"), it.opt("url") as? String,
                    it.optBoolean("own"), it.optBoolean("dismissed"), it.optInt("missing"),
                )
            },
            o.optInt("more"), o.optInt("overflow"), o.optInt("overflowHidden"),
            o.optJSONArray("daily").let { a -> (0 until (a?.length() ?: 0)).mapNotNull { a!!.opt(it) as? String } },
            (o.opt("staleSince") as? Number)?.toLong(), o.optInt("staleCount"), o.optBoolean("staleTold"),
            FeedCheck.Result.entries.firstOrNull { it.name == o.opt("told") },
        )

        private fun JSONArray?.objects() = (0 until (this?.length() ?: 0)).mapNotNull { this!!.optJSONObject(it) }
    }
}

object FeedRule {
    /** Notifications for single problems per site; the rest shares one. */
    const val MAX_OWN = 5
    const val MAX_STORED = 50
    private const val MAX_DAILY = 10

    /** "About an hour": the checks don't come exactly on time. */
    private const val STALE_MS = 55 * 60 * 1000L

    /** And more than two answers, as two can be hours apart with the phone away in between. */
    private const val STALE_ANSWERS = 3

    /** Answers in a row without a problem before it counts as solved. */
    private const val GONE = 2

    sealed class Effect {
        data class ShowItem(val item: FeedMemory.Known, val quiet: Boolean) : Effect()
        data class HideItem(val id: String) : Effect()
        data class ShowMore(val count: Int, val quiet: Boolean) : Effect()
        object HideMore : Effect()
        data class ShowDaily(val daily: Feed.Daily) : Effect()
        object ShowStale : Effect()
        object HideStale : Effect()
    }

    data class Step(val next: FeedMemory, val effects: List<Effect>)

    /** What [answer], at the time [now], changes. */
    fun step(old: FeedMemory, answer: FeedAnswer?, now: Long): Step = when (answer) {
        is FeedAnswer.Reading -> reading(old, answer.feed)
        FeedAnswer.NoReading -> {
            val since = old.staleSince?.takeIf { it <= now } ?: now
            val count = old.staleCount + 1
            val tell = !old.staleTold && count >= STALE_ANSWERS && now - since >= STALE_MS
            Step(
                old.copy(staleSince = since, staleCount = count, staleTold = old.staleTold || tell, told = null),
                if (tell) listOf(Effect.ShowStale) else emptyList(),
            )
        }
        // Another answer than 503, so not "an hour of only 503". The rest waits for the next reading.
        FeedAnswer.KeyRefused, FeedAnswer.NotSetUp -> Step(old.copy(staleSince = null, staleCount = 0), emptyList())
        FeedAnswer.NoKey, FeedAnswer.Newer, FeedAnswer.NotFeed, null -> Step(old, emptyList())
    }

    private fun reading(old: FeedMemory, feed: Feed): Step {
        val effects = mutableListOf<Effect>()
        val present = feed.items.associateBy { it.id }
        val kept = old.items.mapNotNull { known ->
            val item = present[known.id]
            if (item != null) {
                val next = known.copy(title = item.title, body = item.body, url = item.url, missing = 0)
                val changed = next.title != known.title || next.body != known.body
                if (changed && known.own && !known.dismissed) effects += Effect.ShowItem(next, quiet = true)
                next
            } else {
                // The site may just not have been able to look.
                val missing = if (known.id.substringBefore('.') in feed.unread) 0 else known.missing + 1
                if (missing < GONE) known.copy(missing = missing) else {
                    if (known.own) effects += Effect.HideItem(known.id)
                    null
                }
            }
        }
        val fresh = feed.items.filter { it.needs && old.item(it.id) == null }
        val room = (MAX_OWN - kept.count { it.own && !it.dismissed }).coerceAtLeast(0)
        val added = fresh.take((MAX_STORED - kept.size).coerceAtLeast(0)).mapIndexed { i, item ->
            FeedMemory.Known(item.id, item.title, item.body, item.url, own = i < room)
        }
        added.filter { it.own }.forEach { effects += Effect.ShowItem(it, quiet = false) }

        val items = kept + added
        val overflow = fresh.size - added.size
        val hidden = minOf(old.overflowHidden, overflow)
        val more = items.count { !it.own && !it.dismissed } + overflow - hidden
        val news = added.any { !it.own } || overflow > old.overflow
        if (more == 0) {
            if (old.more > 0) effects += Effect.HideMore
        } else if (news || more != old.more) {
            effects += Effect.ShowMore(more, quiet = !news)
        }

        val daily = feed.daily?.takeIf { it.id !in old.daily }
        if (daily != null) effects += Effect.ShowDaily(daily)
        if (old.staleTold) effects += Effect.HideStale
        return Step(
            FeedMemory(items, more, overflow, hidden, if (daily == null) old.daily else (old.daily + daily.id).takeLast(MAX_DAILY)),
            effects,
        )
    }
}
