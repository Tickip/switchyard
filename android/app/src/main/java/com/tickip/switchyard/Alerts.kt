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

/**
 * The background check: when it runs, what it remembers and what it shows. The decisions
 * are in [OutageRule] and [PrinterRule], the requests in [SiteProbe]. No WebView is involved.
 */
object Alerts {
    private const val JOB_ID = 1
    private const val PERIOD_MS = 15 * 60 * 1000L

    private const val CHANNEL_PRINTER = "printer"
    private const val CHANNEL_DOWN = "site_down"

    /** How many other sites are tried to tell an outage from being away. */
    private const val MAX_OTHERS = 12

    // One of each per site at most; a newer one replaces it.
    private const val NOTE_DOWN = 1
    private const val NOTE_PRINT = 2
    private const val NOTE_TROUBLE = 3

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
                    listOf(NOTE_DOWN, NOTE_PRINT, NOTE_TROUBLE).forEach { cancel(context, id, it) }
                    continue
                }
                val old = state(context, site)
                if (!site.alertDown) cancel(context, id, NOTE_DOWN)
                if (!site.alertPrinter) listOf(NOTE_PRINT, NOTE_TROUBLE).forEach { cancel(context, id, it) }
                save(context, id, if (site.alertPrinter) old.copy(outage = old.outage.takeIf { site.alertDown }) else
                    AlertState(old.origin, old.outage, last = old.last?.copy(printer = null, state = null)))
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
        val sites = prefs.sites
        val active = sites.filter { it.hasAlerts }
        if (active.isEmpty()) return@synchronized
        val probe = SiteProbe("SwitchyardApp/${BuildConfig.VERSION_NAME}", logins::findRemembered)
        val printers = active.filter { it.alertPrinter }.associate { site ->
            val old = state(context, site)
            site.id to SiteProbe.PrinterJob(old.refused.takeIf { site.id != retryLogin }, old.printer?.job?.takeIf { old.printer.name != null })
        }
        val found = probe.all(active.associate { it.id to it.url }, printers)
        var seen = found.mapValues { it.value.seen }
        if (OutageRule.needsOthers(active.filter { it.alertDown }.map { it.id }.toSet(), seen)) {
            seen = seen + probe.all((sites - active.toSet()).take(MAX_OTHERS).associate { it.id to it.url }).mapValues { it.value.seen }
        }
        if (stopped.get()) return@synchronized
        synchronized(states) { conclude(context, prefs.sites, active, found, seen) }
    }

    /** [now] is the list as it is by this time: a site removed, moved or switched off meanwhile is left out. */
    private fun conclude(context: Context, now: List<Site>, checked: List<Site>, found: Map<String, Probe>, seen: Map<String, Seen>) {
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
            save(context, site.id, new)
        }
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
            val file = PrinterRule.fileFor(event, old.printer, next, answer.status)?.let { "\n" + context.getString(R.string.alert_file, it) }.orEmpty()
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

    // ── notifications ────────────────────────────────────────────────

    private fun notes(context: Context) = context.getSystemService(NotificationManager::class.java)

    /** Whether Android shows this app's notifications, all kinds of them. */
    fun allowed(context: Context): Boolean = notes(context).let { m ->
        m.areNotificationsEnabled() && listOf(CHANNEL_PRINTER, CHANNEL_DOWN).none {
            m.getNotificationChannel(it)?.importance == NotificationManager.IMPORTANCE_NONE
        }
    }

    /** Android's own question, when it still has to be asked. */
    fun askPermission(activity: Activity, request: Int) {
        if (Build.VERSION.SDK_INT >= 33 && !notes(activity).areNotificationsEnabled()) {
            activity.requestPermissions(arrayOf(android.Manifest.permission.POST_NOTIFICATIONS), request)
        }
    }

    private fun show(context: Context, site: Site, note: Int, title: Int, text: String, quiet: Boolean = false) {
        val manager = notes(context)
        for ((id, name) in listOf(CHANNEL_PRINTER to R.string.channel_printer, CHANNEL_DOWN to R.string.channel_down)) {
            manager.createNotificationChannel(NotificationChannel(id, context.getString(name), NotificationManager.IMPORTANCE_DEFAULT))
        }
        val channel = if (note == NOTE_DOWN) CHANNEL_DOWN else CHANNEL_PRINTER
        // The same way in as a home screen icon: only the site's id, which nobody else can change.
        val open = PendingIntent.getActivity(
            context, 0,
            Intent(context, MainActivity::class.java)
                .setAction(HomeScreen.ACTION_OPEN_SITE)
                .setIdentifier(site.id)
                .putExtra(HomeScreen.EXTRA_SITE_ID, site.id),
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
        )
        fun builder() = Notification.Builder(context, channel)
            .setSmallIcon(R.drawable.ic_switch)
            .setColor(context.getColor(R.color.accent))
            .setContentIntent(open)
            .setAutoCancel(true)
            .apply {
                // Android has no plain "silent" switch: a group of which only the (missing) summary makes noise.
                if (quiet) setGroup("quiet").setGroupAlertBehavior(Notification.GROUP_ALERT_SUMMARY)
            }
        // What a lock screen that hides private things shows instead.
        val hidden = builder().setContentTitle(context.getString(if (note == NOTE_DOWN) R.string.channel_down else R.string.channel_printer)).build()
        manager.notify(
            site.id, note,
            builder()
                .setContentTitle(context.getString(title, site.name))
                .setContentText(text)
                .setStyle(Notification.BigTextStyle().bigText(text))
                .setVisibility(Notification.VISIBILITY_PRIVATE)
                .setPublicVersion(hidden)
                .build(),
        )
    }

    private fun cancel(context: Context, id: String, note: Int) = notes(context).cancel(id, note)
}
