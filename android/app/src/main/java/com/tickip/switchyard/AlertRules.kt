package com.tickip.switchyard

import org.json.JSONException
import org.json.JSONObject
import java.net.InetAddress
import java.security.MessageDigest

/*
 * When an alert is due, as plain code without Android in it, so it can be tested on the JVM.
 */

// ── a site that stops answering ──────────────────────────────────────

/** Where an address is. The phone can be out of reach of one kind and not of another. */
enum class NetKind {
    /** The local network, or a VPN into it. */
    HOME,
    /** 100.64.0.0/10, which some VPNs use; those work away from home too. */
    SHARED,
    INTERNET;

    companion object {
        fun of(address: InetAddress): NetKind {
            val b = address.address
            fun at(i: Int) = b[i].toInt() and 0xFF
            return when {
                address.isLoopbackAddress || address.isSiteLocalAddress || address.isLinkLocalAddress -> HOME
                b.size == 16 && at(0) and 0xFE == 0xFC -> HOME
                b.size == 4 && at(0) == 100 && at(1) and 0xC0 == 64 -> SHARED
                else -> INTERNET
            }
        }
    }
}

/** What trying an address showed. */
enum class Life {
    /** It answered over HTTP, whatever it said. */
    ANSWERS,
    SILENT,
    /** Something is there, but it isn't trusted (its certificate), so this proves nothing either way. */
    UNSURE,
}

data class Seen(val life: Life, val kind: NetKind?)

/** What is remembered of a watched site between checks. */
data class Outage(
    /** Failed checks in a row, not counting those while the phone was away. */
    val failed: Int = 0,
    /** The user was told, so "is back" is due when it answers. */
    val told: Boolean = false,
    /** Where it was when last looked up. */
    val kind: NetKind? = null,
)

object OutageRule {
    enum class Event { STOPPED, BACK }

    /** [counted] is false when the phone may be away from home, so nothing was concluded. */
    data class Step(val next: Outage, val event: Event?, val counted: Boolean)

    const val FAILURES = 2

    /**
     * One round of checks. [watched] is what is remembered of the sites to alert about;
     * [seen] is every address tried, theirs and others. A silent site only counts as failed
     * when something else in the same kind of place did answer; otherwise it is as likely
     * that the phone is somewhere else.
     */
    fun round(watched: Map<String, Outage>, seen: Map<String, Seen>): Map<String, Step> =
        watched.mapNotNull { (id, old) ->
            val now = seen[id] ?: return@mapNotNull null
            // A name that can't be looked up any more was probably only known at home.
            val kind = now.kind ?: old.kind ?: NetKind.HOME
            val reachable = seen.values.any { it.life == Life.ANSWERS && (it.kind ?: NetKind.HOME) == kind }
            id to when {
                now.life == Life.ANSWERS -> Step(Outage(kind = kind), if (old.told) Event.BACK else null, true)
                now.life == Life.UNSURE || !reachable -> Step(old.copy(kind = kind), null, false)
                else -> {
                    val failed = (old.failed + 1).coerceAtMost(FAILURES)
                    val stopped = failed >= FAILURES && !old.told
                    Step(Outage(failed, old.told || stopped, kind), if (stopped) Event.STOPPED else null, true)
                }
            }
        }.toMap()

    /**
     * True when a watched site is silent and nothing in the same kind of place answered: then
     * the other sites in the list are tried too, to tell an outage from being away. Several
     * watched sites can run on one machine, and go down together.
     */
    fun needsOthers(watched: Set<String>, seen: Map<String, Seen>): Boolean =
        watched.mapNotNull { seen[it] }.any { silent ->
            silent.life == Life.SILENT &&
                seen.values.none { it.life == Life.ANSWERS && (it.kind ?: NetKind.HOME) == (silent.kind ?: NetKind.HOME) }
        }
}

// ── a printer ────────────────────────────────────────────────────────

/** The states of PrusaLink's `/api/v1/status`. */
enum class PrinterState { IDLE, READY, BUSY, PRINTING, PAUSED, FINISHED, STOPPED, ERROR, ATTENTION, UNKNOWN }

/** The part of the answer that matters. The printer leaves the job out when none is running, also right after one. */
data class PrinterStatus(val state: PrinterState, val job: Long? = null, val percent: Int? = null) {
    companion object {
        /** Null when this isn't PrusaLink's answer. */
        fun parse(text: String): PrinterStatus? {
            val root = json(text) ?: return null
            val state = (root.opt("printer") as? JSONObject)?.opt("state") as? String ?: return null
            val job = root.opt("job") as? JSONObject
            return PrinterStatus(
                PrinterState.entries.firstOrNull { it.name == state } ?: PrinterState.UNKNOWN,
                (job?.opt("id") as? Number)?.toLong()?.takeIf { it >= 0 },
                (job?.opt("progress") as? Number)?.toDouble()?.takeIf { it in 0.0..100.0 }?.toInt(),
            )
        }

        /** The file name in the answer of `/api/v1/job`, made safe to show; "" when there is none. */
        fun fileName(text: String): String {
            val file = json(text)?.opt("file") as? JSONObject ?: return ""
            return DeviceText.clean(file.opt("display_name") as? String ?: file.opt("name") as? String ?: "")
        }

        private fun json(text: String): JSONObject? = try {
            JSONObject(text)
        } catch (_: JSONException) {
            null
        } catch (_: StackOverflowError) {
            null // Thousands of brackets inside each other.
        }
    }
}

/** Text that comes from a device: anybody can name a file, so it is cut short and can't play tricks with the layout. */
object DeviceText {
    const val MAX = 60
    private const val MAX_ID = 150

    fun clean(text: String, max: Int = MAX): String {
        val out = StringBuilder()
        var i = 0
        while (i < text.length && out.length <= 4 * max) {
            val c = text.codePointAt(i)
            i += Character.charCount(c)
            when (Character.getType(c).toByte()) {
                // Invisible marks, such as those that turn the reading direction around.
                Character.FORMAT, Character.SURROGATE, Character.PRIVATE_USE, Character.UNASSIGNED -> Unit
                Character.CONTROL, Character.LINE_SEPARATOR, Character.PARAGRAPH_SEPARATOR, Character.SPACE_SEPARATOR -> out.append(' ')
                else -> out.appendCodePoint(c)
            }
        }
        val s = out.toString().replace(Regex(" {2,}"), " ").trim()
        if (s.codePointCount(0, s.length) <= max) return s
        return s.substring(0, s.offsetByCodePoints(0, max - 1)).trimEnd() + "…"
    }

    /** Ids are never shown. A very long one is cut, with a checksum so that two of them don't become one. Null when there is none. */
    fun shortId(value: Any?): String? {
        val id = (value as? String)?.ifEmpty { null } ?: return null
        if (id.length <= MAX_ID) return id
        val sum = MessageDigest.getInstance("SHA-256").digest(id.toByteArray()).joinToString("") { "%02x".format(it) }
        return id.take(MAX_ID) + "~" + sum.take(32)
    }
}

/** What is remembered of a printer between checks. */
data class PrinterMemory(
    val job: Long? = null,
    /** A print was running at the last check, and its end hasn't been told. */
    val running: Boolean = false,
    /** FINISHED or STOPPED, once told, until the printer moves on. */
    val end: PrinterState? = null,
    /** PAUSED, ATTENTION or ERROR, once told, until it is over. */
    val trouble: PrinterState? = null,
    /** The file name of [job]; null when not asked for yet. */
    val name: String? = null,
)

object PrinterRule {
    enum class Event {
        FINISHED, STOPPED,
        /** The print is over, but the printer no longer says how it went. */
        OVER,
        /** The same, and it is already busy with another one. */
        OVER_AND_NEXT,
        PAUSED, ATTENTION, ERROR,
    }

    /** [settled]: the pause or question told about earlier is over, so its alert can go. */
    data class Step(val next: PrinterMemory, val events: List<Event>, val settled: Boolean)

    /**
     * Compares [now] with what was remembered. The first check ([old] is null) only records.
     *
     * BUSY and states this app doesn't know say nothing about a print, so they change nothing.
     */
    fun step(old: PrinterMemory?, now: PrinterStatus): Step {
        if (old == null) return Step(first(now), emptyList(), false)
        val events = mutableListOf<Event>()
        var (job, running, end, trouble, name) = old
        val ended = now.state == PrinterState.FINISHED || now.state == PrinterState.STOPPED
        val newJob = now.job != null && old.job != null && now.job != old.job
        if (newJob) {
            // The number moved on: the print seen last is over, even if every check saw "printing".
            if (running && !ended) events += Event.OVER_AND_NEXT
            if (!ended) running = false
            end = null
            trouble = null
            name = null
        }
        job = now.job ?: job
        when (now.state) {
            PrinterState.PRINTING -> { running = true; end = null; trouble = null }
            PrinterState.PAUSED -> {
                running = true
                end = null
                // A pause that follows a question or an error is part of the same thing.
                if (trouble == null) { events += Event.PAUSED; trouble = now.state }
            }
            PrinterState.ATTENTION ->
                if (trouble == null || trouble == PrinterState.PAUSED) { events += Event.ATTENTION; trouble = now.state }
            PrinterState.ERROR -> {
                if (trouble != now.state) events += Event.ERROR
                running = false
                end = null
                trouble = now.state
            }
            PrinterState.FINISHED, PrinterState.STOPPED -> {
                val told = !running && end == now.state
                val knownError = now.state == PrinterState.STOPPED && trouble == PrinterState.ERROR
                if (!told && !knownError) events += if (now.state == PrinterState.FINISHED) Event.FINISHED else Event.STOPPED
                running = false
                end = now.state
                trouble = null
            }
            PrinterState.IDLE, PrinterState.READY -> {
                // Somebody cleared the message on the printer, or it was switched off halfway.
                if (running) events += Event.OVER
                running = false
                end = null
                trouble = null
            }
            PrinterState.BUSY, PrinterState.UNKNOWN -> Unit
        }
        val settled = old.trouble != null && old.trouble != PrinterState.ERROR && trouble == null
        return Step(PrinterMemory(job, running, end, trouble, name), events, settled)
    }

    /** The file an alert may name: the one seen printing for the end of a print, the one running now for trouble. */
    fun fileFor(event: Event, old: PrinterMemory?, next: PrinterMemory, now: PrinterStatus): String? {
        val aboutNow = event != Event.OVER && event != Event.OVER_AND_NEXT && now.job != null
        // Without a number, a print that came and went unseen can't be told from the one before it.
        return (if (aboutNow) next.name else old?.name?.takeIf { old.running })?.ifEmpty { null }
    }

    private fun first(now: PrinterStatus) = PrinterMemory(
        job = now.job,
        running = now.state == PrinterState.PRINTING || now.state == PrinterState.PAUSED,
        end = now.state.takeIf { it == PrinterState.FINISHED || it == PrinterState.STOPPED },
        trouble = now.state.takeIf { it == PrinterState.PAUSED || it == PrinterState.ATTENTION || it == PrinterState.ERROR },
    )
}

// ── all of it, per site ──────────────────────────────────────────────

/** How the last check went, for the site's settings. */
data class LastCheck(val at: Long, val life: Life, val counted: Boolean, val printer: Printer? = null, val state: PrinterStatus? = null, val feed: FeedCheck? = null) {
    enum class Printer { OK, NO_LOGIN, REFUSED, NOT_A_PRINTER }

    val needsLogin: Boolean get() = printer == Printer.NO_LOGIN || printer == Printer.REFUSED
}

/** Everything remembered about one site's checks. Tied to [origin]: at another address it means nothing. */
data class AlertState(
    val origin: String,
    val outage: Outage? = null,
    val printer: PrinterMemory? = null,
    val last: LastCheck? = null,
    /** The saved login the printer turned down (see [SavedLogin.version]); it isn't sent again by itself. */
    val refused: String? = null,
    /** The user knows that the printer needs a login. */
    val toldLogin: Boolean = false,
    /** The alerts the site offers itself. */
    val feed: FeedMemory? = null,
) {
    fun encode(): String = JSONObject().put("origin", origin).put("toldLogin", toldLogin).putOpt("refused", refused)
        .putOpt("feed", feed?.encode())
        .putOpt("outage", outage?.let { JSONObject().put("failed", it.failed).put("told", it.told).putOpt("kind", it.kind?.name) })
        .putOpt("printer", printer?.let {
            JSONObject().putOpt("job", it.job).put("running", it.running).putOpt("end", it.end?.name)
                .putOpt("trouble", it.trouble?.name).putOpt("name", it.name)
        })
        .putOpt("last", last?.let {
            JSONObject().put("at", it.at).put("life", it.life.name).put("counted", it.counted).putOpt("printer", it.printer?.name)
                .putOpt("state", it.state?.state?.name).putOpt("job", it.state?.job).putOpt("percent", it.state?.percent)
                .putOpt("feed", it.feed?.let { f ->
                    JSONObject().put("result", f.result.name).putOpt("level", f.level?.name).put("needs", f.needs).putOpt("readAt", f.readAt)
                })
        })
        .toString()

    companion object {
        /** Whether saved [text] is about the address [url]. */
        fun isFor(text: String?, url: String): Boolean =
            try { JSONObject(text ?: "{}").opt("origin") } catch (_: JSONException) { null } == Address.origin(url)

        /** What was saved for a site now at [url]; blank when there is nothing usable, or it was for another address. */
        fun decode(text: String?, url: String): AlertState {
            val origin = Address.origin(url).orEmpty()
            val o = try { JSONObject(text ?: "{}") } catch (_: JSONException) { JSONObject() }
            if (!isFor(text, url)) return AlertState(origin)
            return AlertState(
                origin,
                o.optJSONObject("outage")?.let { Outage(it.optInt("failed"), it.optBoolean("told"), it.pick<NetKind>("kind")) },
                o.optJSONObject("printer")?.let {
                    PrinterMemory(it.number("job"), it.optBoolean("running"), it.pick<PrinterState>("end"), it.pick<PrinterState>("trouble"), it.opt("name") as? String)
                },
                o.optJSONObject("last")?.let {
                    val state = it.pick<PrinterState>("state")
                    LastCheck(
                        it.optLong("at"), it.pick<Life>("life") ?: Life.UNSURE, it.optBoolean("counted"), it.pick<LastCheck.Printer>("printer"),
                        state?.let { s -> PrinterStatus(s, it.number("job"), it.number("percent")?.toInt()) },
                        it.optJSONObject("feed")?.let { f ->
                            f.pick<FeedCheck.Result>("result")?.let { r -> FeedCheck(r, f.pick<Feed.Level>("level"), f.optInt("needs"), f.number("readAt")) }
                        },
                    )
                },
                o.opt("refused") as? String,
                o.optBoolean("toldLogin"),
                o.optJSONObject("feed")?.let { FeedMemory.decode(it) },
            )
        }

        private fun JSONObject.number(key: String) = (opt(key) as? Number)?.toLong()

        private inline fun <reified T : Enum<T>> JSONObject.pick(key: String): T? = enumValues<T>().firstOrNull { it.name == opt(key) }
    }
}
