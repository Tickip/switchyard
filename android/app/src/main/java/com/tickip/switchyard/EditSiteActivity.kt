package com.tickip.switchyard

import android.app.Activity
import android.app.AlertDialog
import android.content.Intent
import android.os.Bundle
import android.provider.Settings
import android.text.format.DateUtils
import android.view.View
import android.widget.ArrayAdapter
import android.widget.Button
import android.widget.EditText
import android.widget.RadioGroup
import android.widget.Switch
import android.widget.Spinner
import android.widget.TextView
import android.widget.Toast
import androidx.webkit.WebViewFeature

/** Adds a site, or changes one when given its id. */
class EditSiteActivity : Activity() {
    private companion object {
        const val REQUEST_NOTIFICATIONS = 1
        const val STATE_ID = "id"
    }

    private lateinit var prefs: Prefs

    /** The site as saved; null while it is being added. */
    private var saved: Site? = null

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContentView(R.layout.activity_edit)
        prefs = Prefs(this)
        // A new one has its id only once "check now" has saved it.
        val id = savedInstanceState?.getString(STATE_ID) ?: intent.getStringExtra(HomeScreen.EXTRA_SITE_ID)
        val site = prefs.site(id)
        saved = site
        if (id != null && site == null) return finish()

        findViewById<TextView>(R.id.title).setText(if (site == null) R.string.add_site else R.string.edit_site)
        if (prefs.sites.isEmpty()) findViewById<View>(R.id.first_run).visibility = View.VISIBLE
        if (savedInstanceState == null && site == null) {
            // This editor is not exported. The share confirmation can fill the address,
            // but it is not saved or opened until the user saves this form.
            SharedLink.url(intent.getStringExtra(SharedOpen.EXTRA_NEW_URL))?.let { address.setText(it) }
        }
        textZoom.adapter = ArrayAdapter(this, android.R.layout.simple_spinner_item,
            SiteDisplay.TEXT_ZOOMS.map { zoom ->
                if (zoom == 0) getString(R.string.site_text_default) else getString(R.string.site_text_percent, zoom)
            }).apply { setDropDownViewResource(android.R.layout.simple_spinner_dropdown_item) }
        val supported = WebViewFeature.isFeatureSupported(WebViewFeature.ALGORITHMIC_DARKENING)
        darkPages.isEnabled = supported
        if (!supported) findViewById<TextView>(R.id.dark_pages_hint).setText(R.string.dark_pages_unsupported)
        if (savedInstanceState == null && site != null) {
            name.setText(site.name)
            address.setText(site.url)
            login.setText(site.loginUrl ?: "")
            pull.isChecked = site.pullToRefresh
            identifyApp.isChecked = site.identifyApp
            textZoom.setSelection(SiteDisplay.TEXT_ZOOMS.indexOf(site.display.textZoom).coerceAtLeast(0))
            desktopView.isChecked = site.display.desktop
            darkPages.isChecked = site.display.darkPages
            externalBrowser.isChecked = site.externalBrowser
            alertDown.isChecked = site.alertDown
            alertPrinter.isChecked = site.alertPrinter
            alertFeed.isChecked = site.alertFeed
            notes.check(noteChoices.getValue(site.notes))
            background.isChecked = site.background
            // Without the site's own part, so it stays right when the address above changes.
            feedAddress.setText(site.feedUrl?.removePrefix(Address.parse(site.url)!!.base) ?: "")
        }
        for (switch in listOf(alertDown, alertPrinter, alertFeed)) switch.setOnCheckedChangeListener { _, on ->
            // Not when Android puts the switches back after turning the phone.
            if (on && hasWindowFocus()) Alerts.askPermission(this, REQUEST_NOTIFICATIONS)
            showAlerts()
        }
        notes.setOnCheckedChangeListener { _, id ->
            if (id == R.id.notes_allowed && hasWindowFocus()) Alerts.askPermission(this, REQUEST_NOTIFICATIONS)
            showAlerts()
        }
        externalBrowser.setOnCheckedChangeListener { _, _ -> showAlerts() }
        background.setOnCheckedChangeListener { _, on ->
            if (on && hasWindowFocus()) Alerts.askPermission(this, REQUEST_NOTIFICATIONS)
            showAlerts()
        }
        findViewById<Button>(R.id.check_now).setOnClickListener { save()?.let { checkNow(it) } }
        findViewById<Button>(R.id.alerts_allow).setOnClickListener {
            startActivity(Intent(Settings.ACTION_APP_NOTIFICATION_SETTINGS).putExtra(Settings.EXTRA_APP_PACKAGE, packageName))
        }
        findViewById<Button>(R.id.save).setOnClickListener {
            if (save() != null) {
                // A share can reach the editor before MainActivity has ever been started.
                if (intent.hasExtra(SharedOpen.EXTRA_NEW_URL)) startActivity(Intent(this, MainActivity::class.java))
                finish()
            }
        }
        if (site != null) setUpExtras(site)
    }

    private val name by lazy { findViewById<EditText>(R.id.name) }
    private val address by lazy { findViewById<EditText>(R.id.address) }
    private val login by lazy { findViewById<EditText>(R.id.login_page) }
    private val pull by lazy { findViewById<Switch>(R.id.pull) }
    private val identifyApp by lazy { findViewById<Switch>(R.id.identify_app) }
    private val textZoom by lazy { findViewById<Spinner>(R.id.site_text_zoom) }
    private val desktopView by lazy { findViewById<Switch>(R.id.desktop_view) }
    private val darkPages by lazy { findViewById<Switch>(R.id.dark_pages) }
    private val externalBrowser by lazy { findViewById<Switch>(R.id.external_browser) }
    private val alertDown by lazy { findViewById<Switch>(R.id.alert_down) }
    private val alertPrinter by lazy { findViewById<Switch>(R.id.alert_printer) }

    private val alertFeed by lazy { findViewById<Switch>(R.id.alert_feed) }
    private val feedAddress by lazy { findViewById<EditText>(R.id.feed_address) }
    private val feedKey by lazy { findViewById<EditText>(R.id.feed_key) }

    private val notes by lazy { findViewById<RadioGroup>(R.id.notes) }
    private val noteChoices = mapOf(
        NotePermission.ASK to R.id.notes_ask, NotePermission.ALLOWED to R.id.notes_allowed, NotePermission.BLOCKED to R.id.notes_blocked,
    )
    private val background by lazy { findViewById<Switch>(R.id.background) }

    override fun onSaveInstanceState(outState: Bundle) {
        super.onSaveInstanceState(outState)
        saved?.let { outState.putString(STATE_ID, it.id) }
    }

    override fun onResume() {
        super.onResume()
        showAlerts() // Notifications may have been allowed meanwhile.
    }

    override fun onRequestPermissionsResult(requestCode: Int, permissions: Array<out String>, grantResults: IntArray) = showAlerts()

    /** Saves what is filled in; null, with the reason on screen, when something isn't right. */
    private fun save(): Site? {
        val old = saved
        val error = findViewById<TextView>(R.id.error)
        fun say(text: String): Site? {
            error.text = text
            error.visibility = View.VISIBLE
            return null
        }
        val url = Address.normalize(address.text.toString()) ?: return say(getString(R.string.bad_address))
        val loginUrl = when (val page = Address.loginPage(login.text.toString(), url)) {
            is Address.LoginPage.Ok -> page.url
            Address.LoginPage.Invalid -> return say(getString(R.string.bad_login_page))
            Address.LoginPage.OtherSite -> return say(getString(R.string.login_page_elsewhere, displayAddress(Address.parse(url)!!.base)))
        }
        val feed = Address.loginPage(feedAddress.text.toString(), url)
        val feedUrl = (feed as? Address.LoginPage.Ok)?.url
        val key = feedKey.text.toString().takeIf { it.isNotBlank() }?.let { FeedKey.clean(it) }
        if (alertFeed.isChecked) {
            if (feed == Address.LoginPage.OtherSite) return say(getString(R.string.feed_elsewhere, displayAddress(Address.parse(url)!!.base)))
            if (feedUrl == null) return say(getString(R.string.feed_bad_address))
            if (key == null && feedKey.text.isNotBlank()) return say(getString(R.string.feed_bad_key))
        }
        val sites = prefs.sites
        val site = Site(
            id = old?.id ?: Prefs.newId(),
            name = Site.cleanName(name.text.toString()).ifEmpty { Address.display(url).take(Site.MAX_NAME) },
            url = url,
            loginUrl = loginUrl,
            pullToRefresh = pull.isChecked,
            color = old?.color ?: SiteList.nextColor(sites),
            alertDown = alertDown.isChecked,
            alertPrinter = alertPrinter.isChecked,
            alertFeed = alertFeed.isChecked,
            feedUrl = feedUrl,
            notes = noteChoices.entries.first { it.value == notes.checkedRadioButtonId }.key,
            background = background.isChecked,
            httpAccepted = old?.httpAccepted == true,
            identifyApp = identifyApp.isChecked && (old == null || Address.sameOrigin(old.url, url)),
            display = SiteDisplay(
                textZoom = SiteDisplay.TEXT_ZOOMS.getOrElse(textZoom.selectedItemPosition) { 0 },
                desktop = desktopView.isChecked,
                darkPages = darkPages.isChecked,
            ),
            group = old?.group,
            externalBrowser = externalBrowser.isChecked,
        )
        val proposed = SiteList.put(sites, site)
        SiteFile.changeLimit(sites, proposed)?.let { return say(getString(it.messageRes())) }
        SiteChanges.listChanged(this, prefs, proposed)
        identifyApp.isChecked = site.identifyApp
        if (old == null) prefs.currentId = site.id
        // The note on this screen said it already.
        if (site.alertPrinter && !LoginStore(this).hasRemembered(url)) Alerts.loginTold(this, site)
        saved = site
        if (site.alertFeed) {
            val keys = FeedKeys(this)
            if (key != null && !keys.save(site, key)) return say(getString(R.string.feed_key_not_saved))
            feedKey.text.clear()
            if (!keys.has(site)) Alerts.feedTold(this, site, FeedCheck.Result.NO_KEY)
        }
        error.visibility = View.GONE
        return site
    }

    // ── alerts ───────────────────────────────────────────────────────

    private fun checkNow(site: Site) {
        if (site.needsHttpYes) return findViewById<TextView>(R.id.alert_status).setText(R.string.http_alerts_wait)
        val button = findViewById<Button>(R.id.check_now)
        button.isEnabled = false
        findViewById<TextView>(R.id.alert_status).setText(R.string.alert_checking)
        val app = applicationContext
        Thread {
            Alerts.check(app, retryLogin = site.id)
            runOnUiThread {
                if (isDestroyed) return@runOnUiThread
                button.isEnabled = true
                showAlerts()
            }
        }.apply { isDaemon = true }.start()
    }

    /** Everything under the two switches: what stands in the way, and how the last check went. */
    private fun showAlerts() {
        fun show(id: Int, visible: Boolean) { findViewById<View>(id).visibility = if (visible) View.VISIBLE else View.GONE }
        val site = saved
        val on = alertDown.isChecked || alertPrinter.isChecked || alertFeed.isChecked
        val last = site?.let { Alerts.state(this, it).last }
        show(R.id.alert_down_note, alertDown.isChecked)
        show(R.id.alerts, on)
        val embedded = !externalBrowser.isChecked
        pull.isEnabled = embedded
        identifyApp.isEnabled = embedded
        textZoom.isEnabled = embedded
        desktopView.isEnabled = embedded
        darkPages.isEnabled = embedded && WebViewFeature.isFeatureSupported(WebViewFeature.ALGORITHMIC_DARKENING)
        login.isEnabled = embedded
        background.isEnabled = embedded
        for (id in noteChoices.values) findViewById<View>(id).isEnabled = embedded
        val pagesMay = embedded && notes.checkedRadioButtonId == R.id.notes_allowed
        show(R.id.alerts_blocked, on && !Alerts.allowed(this) || (pagesMay || embedded && background.isChecked) && !WebNotes.allowed(this))
        val url = Address.normalize(address.text.toString())
        // Once a check got through, the printer evidently doesn't need one.
        val works = last?.printer == LastCheck.Printer.OK
        show(R.id.alert_login, alertPrinter.isChecked && !works && (url == null || !LoginStore(this).hasRemembered(url)))
        show(R.id.feed, alertFeed.isChecked)
        val hasKey = site != null && FeedKeys(this).has(site) && (url == null || Address.sameOrigin(url, site.url))
        feedKey.setHint(if (hasKey) R.string.feed_key_saved else R.string.feed_key_hint)
        // Only for a site that was saved like this: while filling it in, it goes without saying.
        show(R.id.feed_missing, alertFeed.isChecked && !hasKey && site?.alertFeed == true)
        findViewById<TextView>(R.id.alert_status).text = if (last == null) getString(R.string.alert_never_checked) else describe(last)
    }

    private fun describe(last: LastCheck): String {
        val lines = mutableListOf(
            getString(R.string.alert_checked, time(last.at)),
            getString(
                when {
                    last.life == Life.ANSWERS -> R.string.alert_answers
                    last.life == Life.UNSURE -> R.string.alert_unsure
                    last.counted -> R.string.alert_silent
                    else -> R.string.alert_silent_away
                },
            ),
        )
        when (last.printer) {
            null -> Unit
            // The note above says it, unless there is a login for something else at this address.
            LastCheck.Printer.NO_LOGIN -> if (findViewById<View>(R.id.alert_login).visibility != View.VISIBLE) lines += getString(R.string.printer_login_missing)
            LastCheck.Printer.REFUSED -> lines += getString(R.string.printer_login_refused)
            LastCheck.Printer.NOT_A_PRINTER -> lines += getString(R.string.printer_not_one)
            LastCheck.Printer.OK -> last.state?.let { status ->
                val state = getString(
                    when (status.state) {
                        PrinterState.IDLE -> R.string.printer_idle
                        PrinterState.READY -> R.string.printer_ready
                        PrinterState.BUSY -> R.string.printer_busy
                        PrinterState.PRINTING -> R.string.printer_printing
                        PrinterState.PAUSED -> R.string.printer_paused
                        PrinterState.FINISHED -> R.string.printer_finished
                        PrinterState.STOPPED -> R.string.printer_stopped
                        PrinterState.ERROR -> R.string.printer_error
                        PrinterState.ATTENTION -> R.string.printer_attention
                        PrinterState.UNKNOWN -> R.string.printer_unknown
                    },
                )
                lines += if (status.percent == null) getString(R.string.printer_is, state) else getString(R.string.printer_is_percent, state, status.percent)
            }
        }
        // The note under the key says that it is missing.
        val said = last.feed?.result == FeedCheck.Result.NO_KEY && findViewById<View>(R.id.feed_missing).visibility == View.VISIBLE
        if (!said) last.feed?.let { lines += describe(it) }
        return lines.joinToString("\n")
    }

    private fun describe(feed: FeedCheck): String = when (feed.result) {
        FeedCheck.Result.READING -> {
            val level = getString(
                when (feed.level) {
                    Feed.Level.OK, null -> R.string.feed_level_ok
                    Feed.Level.WATCH -> R.string.feed_level_watch
                    Feed.Level.NEEDS -> R.string.feed_level_needs
                },
            )
            val needs = if (feed.needs == 0) getString(R.string.feed_needs_none) else resources.getQuantityString(R.plurals.feed_needs, feed.needs, feed.needs)
            val read = feed.readAt?.let { getString(R.string.feed_read_at, time(it)) }
            listOfNotNull(getString(R.string.feed_says, level), needs, read).joinToString(" ")
        }
        FeedCheck.Result.NO_READING -> getString(R.string.feed_no_reading)
        FeedCheck.Result.KEY_REFUSED -> getString(R.string.feed_key_refused)
        FeedCheck.Result.NOT_SET_UP -> getString(R.string.feed_not_set_up)
        FeedCheck.Result.NO_KEY -> getString(R.string.feed_no_key)
        FeedCheck.Result.NEWER -> getString(R.string.feed_newer)
        FeedCheck.Result.NOT_FEED -> getString(R.string.feed_not_one)
        FeedCheck.Result.SILENT -> getString(R.string.feed_silent)
    }

    private fun time(at: Long): String =
        DateUtils.formatDateTime(this, at, DateUtils.FORMAT_SHOW_DATE or DateUtils.FORMAT_SHOW_TIME or DateUtils.FORMAT_ABBREV_MONTH)

    private fun clearBrowsingData(siteId: String) {
        fun say(message: Int) = AlertDialog.Builder(this)
            .setTitle(R.string.clear_site_data)
            .setMessage(message)
            .setPositiveButton(R.string.ok, null)
            .show()

        if (!Profiles.supported) {
            say(R.string.clear_site_data_unsupported)
            return
        }
        // Use the saved entry, not unsaved text in the editor. Revalidate
        // the whole shared profile when the confirmation is accepted.
        val group = SiteStorage.resetGroup(prefs.sites, siteId)
        if (group == null) {
            say(R.string.clear_site_data_changed)
            return
        }
        val entries = group.joinToString("\n") { "• " + displayLabel(it.name) }
        AlertDialog.Builder(this)
            .setTitle(R.string.clear_site_data_title)
            .setMessage(getString(R.string.clear_site_data_message, displayAddress(Address.origin(group.first().url)), entries))
            .setPositiveButton(R.string.clear_site_data_confirm) { _, _ ->
                when (SiteDataReset.clear(prefs, group)) {
                    SiteDataReset.Result.RESET -> {
                        saved = prefs.site(siteId)
                        say(R.string.clear_site_data_done)
                    }
                    SiteDataReset.Result.RESTART_REQUIRED -> {
                        saved = prefs.site(siteId)
                        say(R.string.clear_site_data_restart)
                    }
                    SiteDataReset.Result.CLEANUP_FAILED -> {
                        saved = prefs.site(siteId)
                        say(R.string.clear_site_data_cleanup_failed)
                    }
                    SiteDataReset.Result.UNCERTAIN -> {
                        saved = prefs.site(siteId)
                        say(R.string.clear_site_data_uncertain)
                    }
                    SiteDataReset.Result.UNSUPPORTED -> say(R.string.clear_site_data_unsupported)
                    SiteDataReset.Result.CHANGED -> say(R.string.clear_site_data_changed)
                    SiteDataReset.Result.BUSY -> say(R.string.clear_site_data_busy)
                    SiteDataReset.Result.FAILED -> say(R.string.clear_site_data_failed)
                }
            }
            .setNegativeButton(R.string.cancel, null)
            .show()
    }

    private fun setUpExtras(site: Site) {
        findViewById<View>(R.id.extras).visibility = View.VISIBLE
        findViewById<Button>(R.id.add_to_home).setOnClickListener { HomeScreen.add(this, site) }
        findViewById<Button>(R.id.clear_site_data).setOnClickListener { clearBrowsingData(site.id) }
        findViewById<Button>(R.id.delete).setOnClickListener { SiteChanges.remove(this, prefs, site) { finish() } }
        val logins = LoginStore(this)
        val forget = findViewById<Button>(R.id.forget_login)
        forget.visibility = if (logins.hasAny { it.isFor(site.url) }) View.VISIBLE else View.GONE
        forget.setOnClickListener {
            logins.forget { it.isFor(site.url) }
            forget.visibility = View.GONE
            showAlerts()
            Toast.makeText(this, R.string.login_forgotten, Toast.LENGTH_LONG).show()
        }
    }
}
