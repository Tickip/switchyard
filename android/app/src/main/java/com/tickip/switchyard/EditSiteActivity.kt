package com.tickip.switchyard

import android.app.Activity
import android.content.Intent
import android.os.Bundle
import android.provider.Settings
import android.text.format.DateUtils
import android.view.View
import android.widget.Button
import android.widget.EditText
import android.widget.Switch
import android.widget.TextView
import android.widget.Toast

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
        if (savedInstanceState == null && site != null) {
            name.setText(site.name)
            address.setText(site.url)
            login.setText(site.loginUrl ?: "")
            pull.isChecked = site.pullToRefresh
            alertDown.isChecked = site.alertDown
            alertPrinter.isChecked = site.alertPrinter
        }
        for (switch in listOf(alertDown, alertPrinter)) switch.setOnCheckedChangeListener { _, on ->
            // Not when Android puts the switches back after turning the phone.
            if (on && hasWindowFocus()) Alerts.askPermission(this, REQUEST_NOTIFICATIONS)
            showAlerts()
        }
        findViewById<Button>(R.id.check_now).setOnClickListener { save()?.let { checkNow(it) } }
        findViewById<Button>(R.id.alerts_allow).setOnClickListener {
            startActivity(Intent(Settings.ACTION_APP_NOTIFICATION_SETTINGS).putExtra(Settings.EXTRA_APP_PACKAGE, packageName))
        }
        findViewById<Button>(R.id.save).setOnClickListener { if (save() != null) finish() }
        if (site != null) setUpExtras(site)
    }

    private val name by lazy { findViewById<EditText>(R.id.name) }
    private val address by lazy { findViewById<EditText>(R.id.address) }
    private val login by lazy { findViewById<EditText>(R.id.login_page) }
    private val pull by lazy { findViewById<Switch>(R.id.pull) }
    private val alertDown by lazy { findViewById<Switch>(R.id.alert_down) }
    private val alertPrinter by lazy { findViewById<Switch>(R.id.alert_printer) }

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
            Address.LoginPage.OtherSite -> return say(getString(R.string.login_page_elsewhere, Address.parse(url)!!.base))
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
        )
        SiteChanges.listChanged(this, prefs, SiteList.put(sites, site))
        if (old == null) prefs.currentId = site.id
        // The note on this screen said it already.
        if (site.alertPrinter && !LoginStore(this).hasRemembered(url)) Alerts.loginTold(this, site)
        error.visibility = View.GONE
        saved = site
        return site
    }

    // ── alerts ───────────────────────────────────────────────────────

    private fun checkNow(site: Site) {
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
        val on = alertDown.isChecked || alertPrinter.isChecked
        val last = site?.let { Alerts.state(this, it).last }
        show(R.id.alert_down_note, alertDown.isChecked)
        show(R.id.alerts, on)
        show(R.id.alerts_blocked, on && !Alerts.allowed(this))
        val url = Address.normalize(address.text.toString())
        // Once a check got through, the printer evidently doesn't need one.
        val works = last?.printer == LastCheck.Printer.OK
        show(R.id.alert_login, alertPrinter.isChecked && !works && (url == null || !LoginStore(this).hasRemembered(url)))
        findViewById<TextView>(R.id.alert_status).text = if (last == null) getString(R.string.alert_never_checked) else describe(last)
    }

    private fun describe(last: LastCheck): String {
        val time = DateUtils.formatDateTime(this, last.at, DateUtils.FORMAT_SHOW_DATE or DateUtils.FORMAT_SHOW_TIME or DateUtils.FORMAT_ABBREV_MONTH)
        val lines = mutableListOf(
            getString(R.string.alert_checked, time),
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
        return lines.joinToString("\n")
    }

    private fun setUpExtras(site: Site) {
        findViewById<View>(R.id.extras).visibility = View.VISIBLE
        findViewById<Button>(R.id.add_to_home).setOnClickListener { HomeScreen.add(this, site) }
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
