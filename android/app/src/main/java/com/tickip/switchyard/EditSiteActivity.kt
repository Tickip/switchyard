package com.tickip.switchyard

import android.app.Activity
import android.app.AlertDialog
import android.content.Intent
import android.content.ActivityNotFoundException
import android.graphics.drawable.GradientDrawable
import android.net.Uri
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import java.lang.ref.WeakReference
import android.provider.Settings
import android.text.format.DateUtils
import android.text.Editable
import android.text.TextWatcher
import android.view.View
import android.widget.ArrayAdapter
import android.widget.AdapterView
import android.widget.ImageView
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
        const val STATE_BASELINE = "editor_baseline"
        const val REQUEST_ICON = 2
        const val STATE_ICON_WAITING = "icon_waiting"
        const val STATE_ICON_DRAFT = "icon_draft"
        const val STATE_ICON_KEEP = "icon_keep"
    }

    private lateinit var prefs: Prefs

    /** The site as saved; null while it is being added. */
    private var saved: Site? = null
    private var baseline: String? = null
    private data class IconDraft(val picture: ByteArray?, val keep: Boolean)
    private var pickedPicture: ByteArray? = null
    private var keepSavedPicture = true
    private var iconWaiting = false
    private var iconJob: SiteIcons.PickJob? = null
    private val iconHandler = Handler(Looper.getMainLooper())
    private val iconTimeout = Runnable {
        iconJob?.cancel()
        iconJob = null
        if (!isFinishing && !isDestroyed) {
            updateIcon()
            Toast.makeText(this, R.string.site_icon_timeout, Toast.LENGTH_LONG).show()
        }
    }
    private val iconBusy get() = iconWaiting || iconJob != null

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContentView(R.layout.activity_edit)
        EdgeWindow.attach(this, findViewById(R.id.edit_root))
        prefs = Prefs(this)
        // A new one has its id only once "check now" has saved it.
        val id = savedInstanceState?.getString(STATE_ID) ?: intent.getStringExtra(HomeScreen.EXTRA_SITE_ID)
        val site = prefs.site(id)
        // A recreated editor must not rebase on a site changed while it was away.
        // Save only a digest, never the address or image contents, in instance state.
        baseline = if (savedInstanceState == null) site?.let(SiteEditRevision::fingerprint)
            else savedInstanceState.getString(STATE_BASELINE)
        if (id != null && !SiteEditRevision.matches(baseline, site)) {
            Toast.makeText(this, R.string.site_icon_changed, Toast.LENGTH_LONG).show()
            return finish()
        }
        saved = site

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
        findViewById<Button>(R.id.check_now).setOnClickListener { saveReviewed(::checkNow) }
        findViewById<Button>(R.id.alerts_allow).setOnClickListener {
            startActivity(Intent(Settings.ACTION_APP_NOTIFICATION_SETTINGS).putExtra(Settings.EXTRA_APP_PACKAGE, packageName))
        }
        findViewById<Button>(R.id.save).setOnClickListener {
            saveReviewed {
                // A share can reach the editor before MainActivity has ever been started.
                if (intent.hasExtra(SharedOpen.EXTRA_NEW_URL)) startActivity(Intent(this, MainActivity::class.java))
                finish()
            }
        }
        if (site != null) setUpExtras(site)
        setUpIcon(site, savedInstanceState)
    }

    private val iconLetter by lazy { findViewById<EditText>(R.id.icon_letter) }
    private val iconColor by lazy { findViewById<Spinner>(R.id.icon_color) }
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
        baseline?.let { outState.putString(STATE_BASELINE, it) }
        // Do not place image bytes or the selected URI in Android saved state.
        outState.putBoolean(STATE_ICON_WAITING, iconWaiting)
        outState.putBoolean(STATE_ICON_DRAFT, pickedPicture != null || iconJob != null)
        outState.putBoolean(STATE_ICON_KEEP, keepSavedPicture)
    }

    @Deprecated("Plain Activity retains only the local in-memory icon draft across configuration changes")
    override fun onRetainNonConfigurationInstance(): Any = IconDraft(pickedPicture, keepSavedPicture)

    override fun onDestroy() {
        iconHandler.removeCallbacks(iconTimeout)
        iconJob?.cancel()
        iconJob = null
        super.onDestroy()
    }

    override fun onResume() {
        super.onResume()
        if (!isFinishing) {
            showAlerts() // Notifications may have been allowed meanwhile.
            updateIcon()
        }
    }

    override fun onRequestPermissionsResult(requestCode: Int, permissions: Array<out String>, grantResults: IntArray) = showAlerts()

    private fun setUpIcon(site: Site?, state: Bundle?) {
        val colors = resources.getStringArray(R.array.site_icon_colors)
        iconColor.adapter = ArrayAdapter(this, android.R.layout.simple_spinner_item, colors.toList())
            .apply { setDropDownViewResource(android.R.layout.simple_spinner_dropdown_item) }
        iconColor.setSelection((site?.color ?: SiteList.nextColor(prefs.sites)).coerceIn(Site.COLORS.indices))
        if (state == null) iconLetter.setText(site?.iconLetter.orEmpty())
        val retained = lastNonConfigurationInstance as? IconDraft
        val lost = state?.getBoolean(STATE_ICON_DRAFT) == true && retained?.picture == null
        pickedPicture = retained?.picture
        // A process restart cannot silently substitute or remove an unsaved picture.
        keepSavedPicture = if (lost) true else retained?.keep ?: state?.getBoolean(STATE_ICON_KEEP, true) ?: true
        iconWaiting = state?.getBoolean(STATE_ICON_WAITING) == true
        if (lost) Toast.makeText(this, R.string.site_icon_repick, Toast.LENGTH_LONG).show()
        val watch = object : TextWatcher {
            override fun beforeTextChanged(s: CharSequence?, start: Int, count: Int, after: Int) = Unit
            override fun onTextChanged(s: CharSequence?, start: Int, before: Int, count: Int) = updateIcon()
            override fun afterTextChanged(s: Editable?) = Unit
        }
        name.addTextChangedListener(watch)
        iconLetter.addTextChangedListener(watch)
        iconColor.onItemSelectedListener = object : AdapterView.OnItemSelectedListener {
            override fun onItemSelected(parent: AdapterView<*>?, view: View?, position: Int, id: Long) = updateIcon()
            override fun onNothingSelected(parent: AdapterView<*>?) = Unit
        }
        findViewById<Button>(R.id.icon_pick).setOnClickListener { pickIcon() }
        findViewById<Button>(R.id.icon_remove).setOnClickListener {
            if (!iconBusy) {
                pickedPicture = null
                keepSavedPicture = false
                updateIcon()
            }
        }
        updateIcon()
    }

    private fun updateIcon() {
        val old = saved
        val draft = Site(
            id = old?.id.orEmpty(),
            name = Site.cleanName(name.text.toString()).ifEmpty { old?.name ?: "?" },
            url = old?.url.orEmpty(),
            color = iconColor.selectedItemPosition.coerceIn(Site.COLORS.indices),
            iconLetter = SiteIconChoice.letter(iconLetter.text.toString()),
            iconImage = old?.iconImage,
        )
        val picture = pickedPicture != null || (keepSavedPicture && old?.iconImage != null)
        findViewById<ImageView>(R.id.icon_preview).apply {
            background = GradientDrawable().apply { shape = GradientDrawable.OVAL; setColor(draft.argb) }
            clipToOutline = true
            setImageBitmap(SiteIcons.picture(this@EditSiteActivity, draft,
                (72 * resources.displayMetrics.density).toInt(), picked = pickedPicture, keepImage = keepSavedPicture))
        }
        findViewById<TextView>(R.id.icon_status).setText(
            if (iconBusy) R.string.site_icon_loading else if (picture) R.string.site_icon_picture_active else R.string.site_icon_letter_active
        )
        findViewById<Button>(R.id.icon_pick).isEnabled = !iconBusy
        findViewById<Button>(R.id.icon_remove).isEnabled = !iconBusy && picture
        findViewById<Button>(R.id.save).isEnabled = !iconBusy
    }

    private fun pickIcon() {
        if (iconBusy) return
        if (saved != null && !SiteEditRevision.matches(baseline, prefs.site(saved?.id))) {
            Toast.makeText(this, R.string.site_icon_changed, Toast.LENGTH_LONG).show()
            return
        }
        iconWaiting = true
        updateIcon()
        val picker = Intent(Intent.ACTION_OPEN_DOCUMENT).apply {
            addCategory(Intent.CATEGORY_OPENABLE)
            type = "image/*"
            putExtra(Intent.EXTRA_MIME_TYPES, arrayOf("image/png", "image/jpeg"))
            putExtra(Intent.EXTRA_LOCAL_ONLY, true)
            addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
        }
        try {
            startActivityForResult(picker, REQUEST_ICON)
        } catch (_: ActivityNotFoundException) {
            iconWaiting = false
            updateIcon()
            Toast.makeText(this, R.string.no_file_picker, Toast.LENGTH_LONG).show()
        } catch (_: SecurityException) {
            iconWaiting = false
            updateIcon()
            Toast.makeText(this, R.string.no_file_picker, Toast.LENGTH_LONG).show()
        }
    }

    override fun onActivityResult(requestCode: Int, resultCode: Int, data: Intent?) {
        if (requestCode != REQUEST_ICON) return super.onActivityResult(requestCode, resultCode, data)
        if (!iconWaiting) return
        iconWaiting = false
        if (resultCode != RESULT_OK || data == null) return updateIcon()
        if (saved != null && !SiteEditRevision.matches(baseline, prefs.site(saved?.id))) {
            updateIcon()
            Toast.makeText(this, R.string.site_icon_changed, Toast.LENGTH_LONG).show()
            return
        }
        val uri: Uri? = try {
            val clip = data.clipData
            val single = if (clip?.itemCount == 1) clip.getItemAt(0).uri else null
            val direct = data.data
            if (clip == null) direct else if (single != null && (direct == null || direct == single)) single else null
        } catch (_: Exception) { null }
        if (uri == null || uri.scheme != "content") {
            updateIcon()
            Toast.makeText(this, R.string.site_icon_invalid, Toast.LENGTH_LONG).show()
            return
        }
        val owner = WeakReference(this)
        val job = SiteIcons.startPick(applicationContext, uri) { completed, bytes ->
            owner.get()?.iconReadDone(completed, bytes)
        }
        if (job == null) {
            updateIcon()
            Toast.makeText(this, R.string.site_icon_unavailable, Toast.LENGTH_LONG).show()
            return
        }
        iconJob = job
        iconHandler.postDelayed(iconTimeout, SiteIconChoice.PICK_TIMEOUT_MS)
        updateIcon()
    }

    private fun iconReadDone(job: SiteIcons.PickJob, bytes: ByteArray?) {
        if (isDestroyed || isFinishing || iconJob !== job) return
        iconHandler.removeCallbacks(iconTimeout)
        iconJob = null
        if (!job.active()) {
            job.cancel()
            Toast.makeText(this, R.string.site_icon_timeout, Toast.LENGTH_LONG).show()
        } else if (bytes == null) {
            Toast.makeText(this, R.string.site_icon_invalid, Toast.LENGTH_LONG).show()
        } else if (saved != null && !SiteEditRevision.matches(baseline, prefs.site(saved?.id))) {
            Toast.makeText(this, R.string.site_icon_changed, Toast.LENGTH_LONG).show()
        } else {
            pickedPicture = bytes
            keepSavedPicture = false
        }
        updateIcon()
    }

    /** A stored alias is never rewritten merely by editing its other settings. */
    private fun saveReviewed(next: (Site) -> Unit) {
        val old = saved
        if (AddressReviews.uncertain) {
            findViewById<TextView>(R.id.error).apply {
                setText(R.string.address_review_restart)
                visibility = View.VISIBLE
            }
            return
        }
        if (old?.requiresAddressReview != true) {
            save()?.let(next)
            return
        }
        if (!Profiles.supported) {
            findViewById<TextView>(R.id.error).apply {
                setText(R.string.address_review_unsupported)
                visibility = View.VISIBLE
            }
            return
        }
        val corrected = Address.normalize(address.text.toString())
        if (corrected == null) {
            save()
            return
        }
        val box = AlertDialog.Builder(this)
            .setTitle(R.string.address_review_confirm_title)
            .setMessage(getString(R.string.address_review_confirm_text,
                displayAddress(Address.parse(old.url)?.base ?: old.url), displayAddress(Address.parse(corrected)!!.base)))
            .setPositiveButton(R.string.address_review_confirm) { _, _ ->
                if (prefs.site(old.id) == old && Address.normalize(address.text.toString()) == corrected) {
                    // A key typed while the old identity was on screen cannot
                    // be rebound by the address-change confirmation.
                    feedKey.text.clear()
                    save(reviewedLegacy = true)?.let(next)
                }
            }
            .setNegativeButton(R.string.cancel, null).show()
        box.holdYes()
        box.getButton(AlertDialog.BUTTON_POSITIVE)?.filterTouchesWhenObscured = true
    }

    /** Saves what is filled in; null, with the reason on screen, when something isn't right. */
    private fun save(reviewedLegacy: Boolean = false): Site? {
        val old = saved
        val error = findViewById<TextView>(R.id.error)
        fun say(text: String): Site? {
            error.text = text
            error.visibility = View.VISIBLE
            return null
        }
        if (iconBusy) return say(getString(R.string.site_icon_loading))
        if (old != null && !SiteEditRevision.matches(baseline, prefs.site(old.id))) return say(getString(R.string.site_icon_changed))
        val rawLetter = iconLetter.text.toString()
        val chosenLetter = SiteIconChoice.letter(rawLetter)
        if (rawLetter.isNotBlank() && chosenLetter == null) return say(getString(R.string.site_icon_bad_letter))
        val url = Address.normalize(address.text.toString()) ?: return say(getString(
            if (old?.requiresAddressReview == true) R.string.address_review_invalid else R.string.bad_address))
        if (old?.requiresAddressReview == true && !reviewedLegacy) return say(getString(R.string.address_review_text))
        val correcting = old?.requiresAddressReview == true
        if (correcting && !Profiles.supported) return say(getString(R.string.address_review_unsupported))
        val loginUrl = when (val page = Address.loginPage(login.text.toString(), url)) {
            is Address.LoginPage.Ok -> page.url
            Address.LoginPage.Invalid -> return say(getString(R.string.bad_login_page))
            Address.LoginPage.OtherSite -> return say(getString(R.string.login_page_elsewhere, displayAddress(Address.parse(url)!!.base)))
        }
        val feed = Address.loginPage(feedAddress.text.toString(), url)
        val feedUrl = (feed as? Address.LoginPage.Ok)?.url
        val key = AddressChanges.keyForSave(correcting, feedKey.text.toString().takeIf { it.isNotBlank() }?.let { FeedKey.clean(it) })
        if (alertFeed.isChecked) {
            if (feed == Address.LoginPage.OtherSite) return say(getString(R.string.feed_elsewhere, displayAddress(Address.parse(url)!!.base)))
            if (feedUrl == null) return say(getString(R.string.feed_bad_address))
            if (!correcting && key == null && feedKey.text.isNotBlank()) return say(getString(R.string.feed_bad_key))
        }
        val sites = prefs.sites
        val id = old?.id ?: Prefs.newId()
        var site = Site(
            id = id,
            name = Site.cleanName(name.text.toString()).ifEmpty { Address.display(url).take(Site.MAX_NAME) },
            url = url,
            loginUrl = loginUrl,
            pullToRefresh = pull.isChecked,
            color = iconColor.selectedItemPosition.coerceIn(Site.COLORS.indices),
            alertDown = alertDown.isChecked,
            alertPrinter = alertPrinter.isChecked,
            alertFeed = alertFeed.isChecked,
            feedUrl = feedUrl,
            notes = if (correcting) NotePermission.ASK else noteChoices.entries.first { it.value == notes.checkedRadioButtonId }.key,
            background = background.isChecked,
            httpAccepted = !correcting && old?.httpAccepted == true,
            identifyApp = !correcting && identifyApp.isChecked && (old == null || Address.sameOrigin(old.url, url)),
            display = SiteDisplay(
                textZoom = SiteDisplay.TEXT_ZOOMS.getOrElse(textZoom.selectedItemPosition) { 0 },
                desktop = desktopView.isChecked,
                darkPages = darkPages.isChecked,
            ),
            group = old?.group,
            externalBrowser = externalBrowser.isChecked,
            iconLetter = chosenLetter,
            iconImage = if (keepSavedPicture) old?.iconImage else null,
        )
        SiteFile.changeLimit(sites, SiteList.put(sites, site))?.let { return say(getString(it.messageRes())) }
        AddressChanges.refusal(sites, SiteList.put(sites, site),
            if (reviewedLegacy && correcting) setOf(site.id) else emptySet(), Profiles.supported)?.let {
            return say(getString(it.messageRes()))
        }
        pickedPicture?.let { bytes ->
            val ref = SiteIcons.store(this, id, bytes) ?: return say(getString(R.string.site_icon_save_failed))
            site = site.copy(iconImage = ref)
        }
        val proposed = SiteList.put(sites, site)
        SiteFile.changeLimit(sites, proposed)?.let { return say(getString(it.messageRes())) }
        if (!SiteChanges.listChanged(this, prefs, proposed, if (reviewedLegacy && correcting) setOf(site.id) else emptySet())) return null
        // Use the actual committed list entry, including assigned storage and reset grants.
        // A Check Now keeps this editor open; stale pre-save switches must not regrant them.
        val persisted = prefs.site(site.id) ?: return say(getString(R.string.address_review_save_uncertain))
        pickedPicture = null
        keepSavedPicture = true
        saved = persisted
        if (correcting) feedKey.text.clear()
        baseline = SiteEditRevision.fingerprint(persisted)
        updateIcon()
        notes.check(noteChoices.getValue(persisted.notes))
        identifyApp.isChecked = persisted.identifyApp
        address.setText(persisted.url)
        if (old == null) prefs.currentId = persisted.id
        // The note on this screen said it already.
        if (persisted.alertPrinter && !LoginStore(this).hasRemembered(persisted.url)) Alerts.loginTold(this, persisted)
        if (persisted.alertFeed) {
            val keys = FeedKeys(this)
            // The field is never populated from the vault. Only a freshly typed key
            // may be written for the new, committed identity.
            if (key != null && !keys.save(persisted, key)) return say(getString(R.string.feed_key_not_saved))
            feedKey.text.clear()
            if (!keys.has(persisted)) Alerts.feedTold(this, persisted, FeedCheck.Result.NO_KEY)
        }
        error.visibility = View.GONE
        return persisted
    }

    // ── alerts ───────────────────────────────────────────────────────

    private fun checkNow(site: Site) {
        if (site.addressInactive) return findViewById<TextView>(R.id.alert_status).setText(if (AddressReviews.blocks(site.id)) R.string.address_review_restart else R.string.address_review_text)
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
        // Use the pinned saved entry, not unsaved text or a newer editor state.
        if (!SiteEditRevision.matches(baseline, prefs.site(siteId))) {
            say(R.string.clear_site_data_changed)
            return
        }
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
                if (!SiteEditRevision.matches(baseline, prefs.site(siteId))) {
                    say(R.string.clear_site_data_changed)
                    return@setPositiveButton
                }
                fun rebase() {
                    val current = prefs.site(siteId)
                    val updated = SiteEditRevision.afterReset(saved, current)
                    if (updated != null) {
                        saved = current
                        baseline = updated
                    }
                }
                when (SiteDataReset.clear(prefs, group)) {
                    SiteDataReset.Result.RESET -> {
                        rebase()
                        say(R.string.clear_site_data_done)
                    }
                    SiteDataReset.Result.RESTART_REQUIRED -> {
                        rebase()
                        say(R.string.clear_site_data_restart)
                    }
                    SiteDataReset.Result.CLEANUP_FAILED -> {
                        rebase()
                        say(R.string.clear_site_data_cleanup_failed)
                    }
                    SiteDataReset.Result.UNCERTAIN -> {
                        // The previous revision is still pinned. Reopen before saving if it changed.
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
        fun current(): Site? {
            val now = prefs.site(site.id)
            if (SiteEditRevision.matches(baseline, now)) return now
            Toast.makeText(this, R.string.site_icon_changed, Toast.LENGTH_LONG).show()
            return null
        }
        findViewById<Button>(R.id.add_to_home).setOnClickListener { current()?.let { HomeScreen.add(this, it) } }
        findViewById<Button>(R.id.clear_site_data).setOnClickListener { clearBrowsingData(site.id) }
        findViewById<Button>(R.id.delete).setOnClickListener { current()?.let { SiteChanges.remove(this, prefs, it) { finish() } } }
        val logins = LoginStore(this)
        val forget = findViewById<Button>(R.id.forget_login)
        forget.visibility = if (logins.hasAny { it.isFor(site.url) }) View.VISIBLE else View.GONE
        forget.setOnClickListener {
            val now = current() ?: return@setOnClickListener
            logins.forget { it.isFor(now.url) }
            forget.visibility = View.GONE
            showAlerts()
            Toast.makeText(this, R.string.login_forgotten, Toast.LENGTH_LONG).show()
        }
    }
}
