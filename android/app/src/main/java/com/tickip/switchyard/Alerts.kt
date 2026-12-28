package com.tickip.switchyard

import android.app.Activity
import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.job.JobInfo
import android.app.job.JobParameters
import android.app.job.JobScheduler
import android.app.job.JobService
import android.content.BroadcastReceiver
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.os.Build
import android.util.Log
import java.util.concurrent.atomic.AtomicBoolean

/** Android runs this about every 15 minutes while a site has an alert switched on. */
class AlertJob : JobService() {
    private var stopped: AtomicBoolean? = null

    override fun onStartJob(params: JobParameters): Boolean {
        val stop = AtomicBoolean()
        stopped = stop
        Thread {
            try {
                Alerts.check(applicationContext, stop)
            } catch (e: RuntimeException) {
                Log.w("Switchyard", "check failed", e) // The next one may do better; no reason to stop the app.
            } finally {
                jobFinished(params, false)
            }
        }.apply { name = "alerts" }.start()
        return true
    }

    /** Out of time, or the network went away: what was seen so far proves nothing. */
    override fun onStopJob(params: JobParameters): Boolean {
        stopped?.set(true)
        return false
    }
}

/** Android tells that a notification of a site's own alerts, or one its pages made, was swiped away. */
class AlertSwiped : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        val site = intent.getStringExtra(HomeScreen.EXTRA_SITE_ID) ?: return
        val note = intent.getStringExtra(HomeScreen.EXTRA_NOTE_KEY)
        if (note != null) WebNotes.swiped(context, site, note)
        else Alerts.dismissed(context, site, intent.getStringExtra(HomeScreen.EXTRA_ITEM_ID))
    }
}

/**
 * The background check: when it runs, what it remembers and what it shows. The decisions
 * are in [OutageRule], [PrinterRule] and [FeedRule], the requests in [SiteProbe]. No WebView is involved.
 */
object Alerts {
    private const val JOB_ID = 1
    private const val PERIOD_MS = 15 * 60 * 1000L

    private const val CHANNEL_PRINTER = "printer"
    private const val CHANNEL_DOWN = "site_down"
    private const val CHANNEL_FEED = "site_alerts"
    private const val CHANNEL_DAILY = "site_daily"

    /** How many other sites are tried to tell an outage from being away. */
    private const val MAX_OTHERS = 12

    // One of each per site at most; a newer one replaces it.
    private const val NOTE_DOWN = 1
    private const val NOTE_PRINT = 2
    private const val NOTE_TROUBLE = 3
    private const val NOTE_MORE = 4
    private const val NOTE_DAILY = 5
    private const val NOTE_STALE = 6

    /** Several per site, told apart by their tag. */
    private const val NOTE_ITEM = 7

    /** One round at a time. */
    private val round = Any()

    /** Held only while states are read and written, never during a request. */
    private val states = Any()

    private fun store(context: Context) = context.getSharedPreferences("alerts", Context.MODE_PRIVATE)

    fun state(context: Context, site: Site): AlertState = AlertState.decode(store(context).getString(site.id, null), site.url)

    private fun save(context: Context, id: String, state: AlertState) = store(context).edit().putString(id, state.encode()).apply()

    // ── when ─────────────────────────────────────────────────────────

    /** Starts or stops the background check, as the list needs. */
    fun schedule(context: Context, sites: List<Site>) {
        val scheduler = context.getSystemService(JobScheduler::class.java) ?: return
        if (sites.none { it.hasAlerts }) return scheduler.cancel(JOB_ID)
        // Left alone when it is there: scheduling it again would start its 15 minutes anew.
        if (scheduler.getPendingJob(JOB_ID) != null) return
        scheduler.schedule(
            JobInfo.Builder(JOB_ID, ComponentName(context, AlertJob::class.java))
                .setPeriodic(PERIOD_MS)
                .setRequiredNetworkType(JobInfo.NETWORK_TYPE_ANY)
                .setPersisted(true)
                .build(),
        )
    }

    /** After the list changed: forgets what belonged to sites that are gone or moved, and to alerts now off. */
    fun listChanged(context: Context, sites: List<Site>) {
        synchronized(states) {
            for (id in store(context).all.keys) {
                val site = sites.firstOrNull { it.id == id }
                val text = store(context).getString(id, null)
                if (site == null || !site.hasAlerts || !AlertState.isFor(text, site.url)) {
                    store(context).edit().remove(id).apply()
                    cancelAll(context, id) { true }
                    continue
                }
                val old = state(context, site)
                var new = old
                if (!site.alertDown) {
                    cancelAll(context, id) { it == NOTE_DOWN }
                    new = new.copy(outage = null)
                }
                if (!site.alertPrinter) {
                    cancelAll(context, id) { it == NOTE_PRINT || it == NOTE_TROUBLE }
                    new = new.copy(printer = null, refused = null, toldLogin = false, last = new.last?.copy(printer = null, state = null))
                }
                if (!site.alertFeed) {
                    cancelAll(context, id) { it >= NOTE_MORE }
                    new = new.copy(feed = null, last = new.last?.copy(feed = null))
                }
                save(context, id, new)
            }
        }
        schedule(context, sites)
    }

    // ── the check ────────────────────────────────────────────────────

    /**
     * Checks every site with an alert. [retryLogin] names the site for which the user asked
     * for the check: a login turned down before gets one more try. Not on the main thread.
     */
    fun check(context: Context, stopped: AtomicBoolean = AtomicBoolean(), retryLogin: String? = null) = synchronized(round) {
        val prefs = Prefs(context)
        val logins = LoginStore(context)
        val sites = prefs.sites.filterNot { it.needsHttpYes || it.requiresAddressReview }
        val active = sites.filter { it.hasAlerts }
        if (active.isEmpty()) return@synchronized
        val probe = SiteProbe(
            SiteIdentity.marker(BuildConfig.VERSION_NAME), logins::findRemembered,
            identifiedSites = sites.filter { it.identifyApp }.map { it.id }.toSet(),
        )
        val printers = active.filter { it.alertPrinter }.associate { site ->
            val old = state(context, site)
            site.id to SiteProbe.PrinterJob(old.refused.takeIf { site.id != retryLogin }, old.printer?.job?.takeIf { old.printer.name != null })
        }
        val found = probe.all(active.associate { it.id to it.url }, printers)
        var seen = found.mapValues { it.value.seen }
        if (OutageRule.needsOthers(active.filter { it.alertDown }.map { it.id }.toSet(), seen)) {
            seen = seen + probe.all((sites - active.toSet()).take(MAX_OTHERS).associate { it.id to it.url }).mapValues { it.value.seen }
        }
        val keys = FeedKeys(context)
        val asked = active.filter { it.alertFeed }.mapNotNull { site -> keys.find(site)?.let { site.id to (site.feedUrl!! to it) } }.toMap()
        val feeds = if (stopped.get()) emptyMap() else probe.feeds(asked)
        if (stopped.get()) return@synchronized
        synchronized(states) {
            conclude(context, prefs.sites, active, found, seen) { site -> if (site.id in asked) feeds[site.id] else FeedAnswer.NoKey }
        }
    }

    /** [now] is the list as it is by this time: a site removed, moved or switched off meanwhile is left out. */
    private fun conclude(context: Context, now: List<Site>, checked: List<Site>, found: Map<String, Probe>, seen: Map<String, Seen>, feed: (Site) -> FeedAnswer?) {
        val current = checked.mapNotNull { old -> now.firstOrNull { it.id == old.id && Address.sameOrigin(it.url, old.url) } }.filter { it.hasAlerts }
        val outages = OutageRule.round(current.filter { it.alertDown }.associate { it.id to (state(context, it).outage ?: Outage()) }, seen)
        val time = System.currentTimeMillis()
        for (site in current) {
            val old = state(context, site)
            val probe = found[site.id] ?: continue
            val outage = outages[site.id]
            var new = old.copy(outage = outage?.next, last = LastCheck(time, probe.seen.life, outage?.counted ?: true))
            when (outage?.event) {
                OutageRule.Event.STOPPED -> show(context, site, NOTE_DOWN, R.string.alert_down_title, context.getString(R.string.alert_down_text))
                OutageRule.Event.BACK -> show(context, site, NOTE_DOWN, R.string.alert_back_title, context.getString(R.string.alert_back_text), quiet = true)
                null -> Unit
            }
            if (site.alertPrinter) when (val answer = probe.printer) {
                null -> Unit // Switched off, or out of reach: that says nothing about the print.
                is PrinterAnswer.Status -> new = printer(context, site, new, answer)
                PrinterAnswer.NoLogin -> new = new.copy(last = new.last?.copy(printer = LastCheck.Printer.NO_LOGIN))
                is PrinterAnswer.Refused -> new = new.copy(
                    refused = answer.version, toldLogin = old.toldLogin && old.refused == answer.version, last = new.last?.copy(printer = LastCheck.Printer.REFUSED),
                )
                PrinterAnswer.NotPrinter -> new = new.copy(last = new.last?.copy(printer = LastCheck.Printer.NOT_A_PRINTER))
            }
            // Switched on during the check: it wasn't asked yet.
            if (site.alertFeed && checked.any { it.id == site.id && it.feedUrl == site.feedUrl && it.alertFeed }) {
                val answer = feed(site)
                val step = FeedRule.step(old.feed ?: FeedMemory(), answer, time)
                step.effects.forEach { apply(context, site, it) }
                new = new.copy(feed = step.next, last = new.last?.copy(feed = FeedCheck.of(answer)))
            }
            save(context, site.id, new)
        }
    }

    private fun apply(context: Context, site: Site, effect: FeedRule.Effect) = when (effect) {
        is FeedRule.Effect.ShowItem -> effect.item.let {
            show(context, site, NOTE_ITEM, context.getString(R.string.feed_item_title, context.displayLabel(site.name), context.displayLabel(it.title)), it.body, effect.quiet, it.id)
        }
        is FeedRule.Effect.HideItem -> cancel(context, itemTag(site.id, effect.id), NOTE_ITEM)
        is FeedRule.Effect.ShowMore -> show(
            context, site, NOTE_MORE, context.getString(R.string.feed_more_title, context.displayLabel(site.name)),
            context.resources.getQuantityString(R.plurals.feed_more, effect.count, effect.count), effect.quiet,
        )
        FeedRule.Effect.HideMore -> cancel(context, site.id, NOTE_MORE)
        is FeedRule.Effect.ShowDaily ->
            show(context, site, NOTE_DAILY, context.getString(R.string.feed_item_title, context.displayLabel(site.name), context.displayLabel(effect.daily.title)), effect.daily.body)
        FeedRule.Effect.ShowStale -> show(context, site, NOTE_STALE, R.string.feed_stale_title, context.getString(R.string.feed_stale_text))
        FeedRule.Effect.HideStale -> cancel(context, site.id, NOTE_STALE)
    }

    private fun printer(context: Context, site: Site, old: AlertState, answer: PrinterAnswer.Status): AlertState {
        val step = PrinterRule.step(old.printer, answer.status)
        val next = step.next.copy(name = answer.fileName ?: step.next.name)
        if (step.settled) cancel(context, site.id, NOTE_TROUBLE)
        for (event in step.events) {
            val (note, title, text) = when (event) {
                PrinterRule.Event.FINISHED -> Triple(NOTE_PRINT, R.string.alert_finished_title, R.string.alert_finished_text)
                PrinterRule.Event.STOPPED -> Triple(NOTE_PRINT, R.string.alert_stopped_title, R.string.alert_stopped_text)
                PrinterRule.Event.OVER -> Triple(NOTE_PRINT, R.string.alert_over_title, R.string.alert_over_text)
                PrinterRule.Event.OVER_AND_NEXT -> Triple(NOTE_PRINT, R.string.alert_over_title, R.string.alert_over_next_text)
                PrinterRule.Event.PAUSED -> Triple(NOTE_TROUBLE, R.string.alert_paused_title, R.string.alert_paused_text)
                PrinterRule.Event.ATTENTION -> Triple(NOTE_TROUBLE, R.string.alert_attention_title, R.string.alert_attention_text)
                PrinterRule.Event.ERROR -> Triple(NOTE_TROUBLE, R.string.alert_error_title, R.string.alert_error_text)
            }
            val file = PrinterRule.fileFor(event, old.printer, next, answer.status)?.let { "\n" + context.getString(R.string.alert_file, context.displayLabel(it)) }.orEmpty()
            show(context, site, note, title, context.getString(text) + file)
        }
        return old.copy(
            printer = next, refused = null, toldLogin = false,
            last = old.last?.copy(printer = LastCheck.Printer.OK, state = answer.status),
        )
    }

    // ── what the user must do ────────────────────────────────────────

    /** A site whose printer alerts wait for a login, that the user hasn't been told about; told from here on. */
    fun takeLoginProblem(context: Context): Pair<Site, Boolean>? = synchronized(states) {
        val site = Prefs(context).sites.firstOrNull { site ->
            site.alertPrinter && state(context, site).let { it.last?.needsLogin == true && !it.toldLogin }
        } ?: return null
        val refused = state(context, site).last?.printer == LastCheck.Printer.REFUSED
        loginTold(context, site)
        site to refused
    }

    fun loginTold(context: Context, site: Site) = synchronized(states) { save(context, site.id, state(context, site).copy(toldLogin = true)) }

    /** The same for a site's own alerts, once per change: what is wrong with the key or the address. */
    fun takeFeedProblem(context: Context): Pair<Site, FeedCheck.Result>? = synchronized(states) {
        for (site in Prefs(context).sites.filter { it.alertFeed }) {
            val state = state(context, site)
            val problem = state.last?.feed?.result?.takeIf { it in FEED_PROBLEMS && it != state.feed?.told } ?: continue
            feedTold(context, site, problem)
            return site to problem
        }
        null
    }

    private val FEED_PROBLEMS = setOf(FeedCheck.Result.KEY_REFUSED, FeedCheck.Result.NOT_SET_UP, FeedCheck.Result.NO_KEY)

    fun feedTold(context: Context, site: Site, problem: FeedCheck.Result) = synchronized(states) {
        val state = state(context, site)
        save(context, site.id, state.copy(feed = (state.feed ?: FeedMemory()).copy(told = problem)))
    }

    // ── a site's own alerts, tapped or swiped away ───────────────────

    /** The page for the alert [item] of [site], if it is still known and leads somewhere on that site. */
    fun opened(context: Context, site: Site, item: String?): String? = synchronized(states) {
        if (item == MORE) dismissed(context, site.id, null)
        val known = state(context, site).feed?.item(item) ?: return null
        dismissed(context, site.id, item)
        FeedUrl.resolve(known.url, site.url)
    }

    /** [item] is null for the notification of "N more". */
    fun dismissed(context: Context, siteId: String?, item: String?) = synchronized(states) {
        val site = Prefs(context).site(siteId) ?: return
        val state = state(context, site)
        state.feed?.let { save(context, site.id, state.copy(feed = it.dismiss(item))) }
        Unit
    }

    // ── notifications ────────────────────────────────────────────────

    private fun notes(context: Context) = context.getSystemService(NotificationManager::class.java)

    /** Whether Android shows this app's notifications, all kinds of them. */
    fun allowed(context: Context): Boolean = notes(context).let { m ->
        m.areNotificationsEnabled() && listOf(CHANNEL_PRINTER, CHANNEL_DOWN, CHANNEL_FEED).none {
            m.getNotificationChannel(it)?.importance == NotificationManager.IMPORTANCE_NONE
        }
    }

    /** Android's own question, when it still has to be asked; then this is true, and the activity gets the result. */
    fun askPermission(activity: Activity, request: Int): Boolean {
        val ask = Build.VERSION.SDK_INT >= 33 && !notes(activity).areNotificationsEnabled()
        if (ask) activity.requestPermissions(arrayOf(android.Manifest.permission.POST_NOTIFICATIONS), request)
        return ask
    }

    /** Stands for "N more" where an item's id goes; those are never empty. */
    private const val MORE = ""

    private fun itemTag(siteId: String, item: String) = "$siteId|$item"

    private fun show(context: Context, site: Site, note: Int, title: Int, text: String, quiet: Boolean = false) =
        show(context, site, note, context.getString(title, context.displayLabel(site.name)), text, quiet)

    private fun show(context: Context, site: Site, note: Int, title: String, text: String, quiet: Boolean = false, item: String? = null) {
        val (channel, channelName) = when (note) {
            NOTE_DOWN -> CHANNEL_DOWN to R.string.channel_down
            NOTE_PRINT, NOTE_TROUBLE -> CHANNEL_PRINTER to R.string.channel_printer
            NOTE_DAILY -> CHANNEL_DAILY to R.string.channel_daily
            else -> CHANNEL_FEED to R.string.channel_feed
        }
        // "Low" is without sound or vibration.
        val importance = if (note == NOTE_DAILY) NotificationManager.IMPORTANCE_LOW else NotificationManager.IMPORTANCE_DEFAULT
        val tag = if (item == null) site.id else itemTag(site.id, item)
        // The same way in as a home screen icon: only ids, no address, and nobody else can change them.
        val open = PendingIntent.getActivity(
            context, 0,
            Intent(context, MainActivity::class.java)
                .setAction(HomeScreen.ACTION_OPEN_SITE)
                .setIdentifier(tag)
                .putExtra(HomeScreen.EXTRA_SITE_ID, site.id)
                .putExtra(HomeScreen.EXTRA_ITEM_ID, if (note == NOTE_MORE) MORE else item),
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
        )
        // Swiped away means: don't bring it back.
        val away = if (note != NOTE_ITEM && note != NOTE_MORE) null else PendingIntent.getBroadcast(
            context, 0,
            Intent(context, AlertSwiped::class.java)
                .setIdentifier(tag)
                .putExtra(HomeScreen.EXTRA_SITE_ID, site.id)
                .putExtra(HomeScreen.EXTRA_ITEM_ID, item),
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
        )
        post(context, tag, note, channel, channelName, importance, title, text, quiet, onlyAlertOnce = false, open, away)
    }

    /** Shows one notification of any kind, in the way they all look. */
    fun post(
        context: Context, tag: String, note: Int, channel: String, channelName: Int, importance: Int,
        title: String, text: String, quiet: Boolean, onlyAlertOnce: Boolean, open: PendingIntent, away: PendingIntent?,
    ) {
        val manager = notes(context)
        manager.createNotificationChannel(NotificationChannel(channel, context.getString(channelName), importance))
        fun builder() = Notification.Builder(context, channel)
            .setSmallIcon(R.drawable.ic_switch)
            .setColor(context.getColor(R.color.accent))
            .setContentIntent(open)
            .setDeleteIntent(away)
            .setAutoCancel(true)
            .setOnlyAlertOnce(onlyAlertOnce)
            .apply {
                // Android has no plain "silent" switch: a group of which only the (missing) summary makes noise.
                if (quiet) setGroup("quiet").setGroupAlertBehavior(Notification.GROUP_ALERT_SUMMARY)
            }
        // What a lock screen that hides private things shows instead.
        val hidden = builder().setContentTitle(context.getString(channelName)).build()
        manager.notify(
            tag, note,
            builder()
                .setContentTitle(title)
                .setContentText(text)
                .setStyle(Notification.BigTextStyle().bigText(text))
                .setVisibility(Notification.VISIBILITY_PRIVATE)
                .setPublicVersion(hidden)
                .build(),
        )
    }

    private fun cancel(context: Context, tag: String, note: Int) = notes(context).cancel(tag, note)

    /** What is showing for the site [id], as far as its number fits. */
    private fun cancelAll(context: Context, id: String, which: (Int) -> Boolean) =
        notes(context).activeNotifications
            .filter { (it.tag == id || it.tag?.startsWith("$id|") == true) && which(it.id) }
            .forEach { cancel(context, it.tag, it.id) }
}
