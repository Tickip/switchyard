package com.tickip.switchyard

import android.app.Activity
import android.app.AlertDialog
import android.content.ActivityNotFoundException
import android.content.Intent
import android.net.Uri
import android.os.Bundle
import android.view.View
import android.widget.Button
import android.widget.Switch
import android.widget.TextView
import android.widget.Toast
import java.io.ByteArrayOutputStream

/** The site list as a file, saved pop-up logins, and "Check for updates". */
class SettingsActivity : Activity() {
    private companion object {
        const val REQUEST_EXPORT = 1
        const val REQUEST_IMPORT = 2
        const val REQUEST_NOTIFICATIONS = 3
        const val REQUEST_SANITIZED_EXPORT = 4
    }

    private lateinit var prefs: Prefs
    // Hold exactly the reviewed copy in memory while the document picker is open.
    // If Android recreates this Activity, never regenerate it or fall back to a full backup.
    private var pendingShare: SiteFile.SanitizedShare? = null
    private var positionDialog: AlertDialog? = null

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContentView(R.layout.activity_settings)
        prefs = Prefs(this)
        findViewById<TextView>(R.id.version).text = getString(R.string.version, BuildConfig.VERSION_NAME)
        findViewById<Button>(R.id.export_list).setOnClickListener {
            if (prefs.sites.isEmpty()) toast(R.string.export_empty)
            else AlertDialog.Builder(this)
                .setTitle(R.string.export_private_title)
                .setMessage(R.string.export_private_warning)
                .setPositiveButton(R.string.export_private_save) { _, _ ->
                    pickFile(
                        Intent(Intent.ACTION_CREATE_DOCUMENT).setType("application/json").putExtra(Intent.EXTRA_TITLE, "switchyard-sites.json"),
                        REQUEST_EXPORT,
                    )
                }
                .setNegativeButton(R.string.cancel, null)
                .show()
        }
        findViewById<Button>(R.id.export_sanitized_list).setOnClickListener { previewSanitizedExport() }
        findViewById<Button>(R.id.import_list).setOnClickListener {
            pickFile(Intent(Intent.ACTION_OPEN_DOCUMENT).setType("*/*"), REQUEST_IMPORT)
        }
        if (!Profiles.supported) findViewById<View>(R.id.shared_storage).visibility = View.VISIBLE
        findViewById<Button>(R.id.move_switch_button).setOnClickListener {
            if (positionDialog?.isShowing != true) {
                positionDialog = ButtonPositionDialog.show(this, prefs)
                positionDialog?.setOnDismissListener { positionDialog = null }
            }
        }
        setUpForget()
        setUpCrashReports()
        setUpUpdateCheck()
    }

    override fun onDestroy() {
        positionDialog?.dismiss()
        super.onDestroy()
    }

    private fun toast(textRes: Int) = Toast.makeText(this, textRes, Toast.LENGTH_LONG).show()

    private fun pickFile(intent: Intent, request: Int) = try {
        startActivityForResult(intent.addCategory(Intent.CATEGORY_OPENABLE), request)
    } catch (_: ActivityNotFoundException) {
        if (request == REQUEST_SANITIZED_EXPORT) pendingShare = null
        toast(R.string.no_file_picker)
    }

    override fun onActivityResult(requestCode: Int, resultCode: Int, data: Intent?) {
        super.onActivityResult(requestCode, resultCode, data)
        val uri = data?.data
        if (requestCode == REQUEST_SANITIZED_EXPORT) {
            val reviewed = pendingShare
            pendingShare = null
            if (resultCode == RESULT_OK && uri != null) {
                if (reviewed == null) toast(R.string.export_sanitized_expired)
                else exportSanitizedTo(uri, reviewed)
            }
            return
        }
        if (resultCode != RESULT_OK || uri == null) return
        when (requestCode) {
            REQUEST_EXPORT -> exportTo(uri)
            REQUEST_IMPORT -> importFrom(uri)
        }
    }

    // ── the list as a file ───────────────────────────────────────────

    /** Runs [work] off the main thread (the file may be in the cloud) and [then] back on it. */
    private fun <T> inBackground(work: () -> T, then: (Result<T>) -> Unit) = Thread {
        val result = runCatching(work)
        runOnUiThread { if (!isFinishing && !isDestroyed) then(result) }
    }.apply { isDaemon = true }.start()

    private fun previewSanitizedExport() {
        val sites = prefs.sites
        if (sites.isEmpty()) return toast(R.string.export_empty)
        val button = findViewById<Button>(R.id.export_sanitized_list)
        button.isEnabled = false
        inBackground({ SiteFile.sanitizedShare(sites) }) { result ->
            button.isEnabled = true
            val share = result.getOrNull() ?: return@inBackground toast(R.string.export_failed)
            if (share.origins.isEmpty()) return@inBackground toast(R.string.export_sanitized_empty)
            if (share.size.recoveryLimit != null) {
                AlertDialog.Builder(this)
                    .setTitle(R.string.export_sanitized_title)
                    .setMessage(R.string.export_sanitized_over_limit)
                    .setPositiveButton(R.string.ok, null).show()
                return@inBackground
            }
            val message = buildString {
                append(getString(R.string.export_sanitized_warning))
                append("\n\n").append(getString(
                    R.string.export_sanitized_counts, share.origins.size, share.sourceCount,
                ))
                if (share.size.limit != null) append("\n").append(getString(R.string.export_sanitized_recovery))
                append("\n\n").append(share.origins.joinToString("\n"))
            }
            AlertDialog.Builder(this)
                .setTitle(R.string.export_sanitized_title)
                .setMessage(message)
                .setPositiveButton(R.string.export_sanitized_save) { _, _ ->
                    pendingShare = share
                    // Create a new document, never edit an existing recovery backup.
                    pickFile(Intent(Intent.ACTION_CREATE_DOCUMENT).setType("application/json")
                        .putExtra(Intent.EXTRA_TITLE, "switchyard-sites-sanitized.json"), REQUEST_SANITIZED_EXPORT)
                }
                .setNegativeButton(R.string.cancel, null)
                .show()
        }
    }

    private fun exportSanitizedTo(uri: Uri, reviewed: SiteFile.SanitizedShare) {
        val resolver = applicationContext.contentResolver
        inBackground({
            resolver.openOutputStream(uri, "wt")!!.use { it.write(reviewed.text.toByteArray(Charsets.UTF_8)) }
        }) { result ->
            toast(if (result.isSuccess) R.string.export_sanitized_done else R.string.export_failed)
        }
    }

    private fun exportTo(uri: Uri) {
        val sites = prefs.sites
        val resolver = applicationContext.contentResolver
        inBackground({
            val text = SiteFile.export(sites)
            resolver.openOutputStream(uri, "wt")!!.use { it.write(text.toByteArray(Charsets.UTF_8)) }
            SiteFile.size(sites, text)
        }) { result ->
            val size = result.getOrNull() ?: return@inBackground toast(R.string.export_failed)
            when {
                size.recoveryLimit != null -> AlertDialog.Builder(this)
                    .setTitle(R.string.export_done)
                    .setMessage(R.string.export_above_recovery)
                    .setPositiveButton(R.string.ok, null).show()
                size.limit != null -> toast(R.string.export_recovery)
                else -> toast(R.string.export_done)
            }
        }
    }

    private fun importFrom(uri: Uri) {
        val resolver = applicationContext.contentResolver
        inBackground({
            val text = resolver.openInputStream(uri)!!.use { readLimited(it) }
            if (text == null) SiteFile.Parsed.TooLarge else SiteFile.import(text, Prefs::newId)
        }) { result ->
            when (val parsed = result.getOrElse { return@inBackground importRefused(R.string.import_unreadable) }) {
                SiteFile.Parsed.NotAList -> importRefused(R.string.import_not_a_list)
                SiteFile.Parsed.TooNew -> importRefused(R.string.import_too_new)
                SiteFile.Parsed.TooLarge -> importRefused(R.string.import_too_large)
                is SiteFile.Parsed.Ok ->
                    if (parsed.sites.isEmpty()) importRefused(R.string.import_no_sites) else confirmImport(parsed)
            }
        }
    }

    /** Null when the file is far too big to be a site list. */
    private fun readLimited(input: java.io.InputStream): String? {
        val out = ByteArrayOutputStream()
        val buffer = ByteArray(8192)
        while (true) {
            val n = input.read(buffer)
            if (n < 0) return String(out.toByteArray(), Charsets.UTF_8)
            out.write(buffer, 0, n)
            if (out.size() > SiteFile.MAX_RECOVERY_BYTES) return null
        }
    }

    private fun importRefused(textRes: Int) {
        AlertDialog.Builder(this).setTitle(R.string.import_title).setMessage(textRes).setPositiveButton(R.string.ok, null).show()
    }

    /** Says exactly what either choice does; nothing changes before one is tapped. */
    private fun confirmImport(parsed: SiteFile.Parsed.Ok) {
        val before = prefs.sites
        val plan = ImportPlan(before, parsed.sites)
        val replacement = plan.replace()
        val added = plan.add()
        val recovery = SiteFile.size(replacement).limit != null
        val addLimit = SiteFile.changeLimit(before, added)
        val canAdd = !recovery && plan.newCount > 0 && addLimit == null
        val message = buildString {
            append(getString(R.string.import_counts, plan.newCount, plan.sameCount))
            if (parsed.skipped > 0) append("\n").append(getString(R.string.import_skipped, parsed.skipped))
            append("\n\n")
            append(when {
                recovery -> getString(R.string.import_recovery_explained)
                plan.newCount == 0 -> getString(R.string.import_nothing_to_add)
                addLimit != null -> getString(R.string.import_add_over_limit, getString(addLimit.messageRes()))
                else -> getString(R.string.import_add_explained)
            })
            append("\n\n")
            append(
                when {
                    plan.removed.isEmpty() -> getString(R.string.import_replace_explained)
                    plan.removed.size <= 10 -> getString(R.string.import_replace_removes, plan.removed.joinToString(", ") { it.name })
                    else -> getString(R.string.import_replace_removes_many, plan.removed.size, plan.removed.take(10).joinToString(", ") { it.name })
                },
            )
        }
        val dialog = AlertDialog.Builder(this).setTitle(R.string.import_title).setMessage(message)
            .setNegativeButton(if (recovery) R.string.import_recover else R.string.import_replace) { _, _ -> applyImport(replacement, recovery) }
            .setNeutralButton(R.string.cancel, null)
        if (canAdd) dialog.setPositiveButton(R.string.import_add) { _, _ -> applyImport(added) }
        dialog.show()
    }

    private fun applyImport(sites: List<Site>, recovery: Boolean = false) {
        if (recovery) {
            if (SiteFile.size(sites).recoveryLimit != null) return importRefused(R.string.import_too_large)
        } else {
            SiteFile.changeLimit(prefs.sites, sites)?.let { return importRefused(it.messageRes()) }
        }
        SiteChanges.listChanged(this, prefs, sites)
        if (sites.any { it.hasAlerts }) Alerts.askPermission(this, REQUEST_NOTIFICATIONS)
        toast(R.string.import_done)
    }

    // ── saved logins ─────────────────────────────────────────────────

    private fun setUpForget() {
        val logins = LoginStore(this)
        val keys = FeedKeys(this)
        findViewById<Button>(R.id.forget_logins).setOnClickListener {
            if (!logins.hasAny() && keys.isEmpty) return@setOnClickListener toast(R.string.forget_none)
            AlertDialog.Builder(this)
                .setTitle(R.string.forget_all_title)
                .setMessage(R.string.forget_all_text)
                .setPositiveButton(R.string.forget) { _, _ ->
                    logins.forget()
                    keys.forgetAll()
                    toast(R.string.login_forgotten)
                }
                .setNegativeButton(R.string.cancel, null)
                .show()
        }
    }

    // ── local crash reports ───────────────────────────────────────────

    private fun setUpCrashReports() {
        val status = findViewById<TextView>(R.id.crash_report_status)
        val review = findViewById<Button>(R.id.review_crash_report)

        fun refresh() {
            val available = LocalCrashReports.read(this) != null
            status.setText(if (available) R.string.crash_report_available else R.string.crash_report_none)
            review.isEnabled = available
        }

        refresh()
        review.setOnClickListener {
            val report = LocalCrashReports.read(this)
            if (report == null) {
                refresh()
                return@setOnClickListener
            }
            // Share the exact, small, sanitized text seen in this preview, not
            // a file or a newly generated snapshot. The user chooses the recipient.
            val preview = report.display()
            AlertDialog.Builder(this)
                .setTitle(R.string.crash_report_title)
                .setMessage(getString(R.string.crash_report_preview, preview))
                .setPositiveButton(R.string.crash_report_share) { _, _ ->
                    try {
                        val share = Intent(Intent.ACTION_SEND)
                            .setType("text/plain")
                            .putExtra(Intent.EXTRA_TEXT, preview)
                        startActivity(Intent.createChooser(share, getString(R.string.crash_report_share)))
                    } catch (_: ActivityNotFoundException) {
                        toast(R.string.crash_report_no_receiver)
                    }
                }
                .setNeutralButton(R.string.crash_report_delete) { _, _ ->
                    if (!LocalCrashReports.clear(this)) toast(R.string.crash_report_delete_failed)
                    refresh()
                }
                .setNegativeButton(R.string.cancel, null)
                .show()
        }
    }

    // ── updates ──────────────────────────────────────────────────────

    private fun setUpUpdateCheck() {
        val automatic = findViewById<Switch>(R.id.automatic_updates)
        automatic.isChecked = prefs.automaticUpdateChecks
        automatic.setOnCheckedChangeListener { _, enabled ->
            prefs.automaticUpdateChecks = enabled
        }
        val check = findViewById<Button>(R.id.check_updates)
        val status = findViewById<TextView>(R.id.update_status)
        val updateNow = findViewById<Button>(R.id.update_now)

        fun offer(name: String) {
            status.text = getString(R.string.update_available, name)
            status.visibility = View.VISIBLE
            updateNow.visibility = View.VISIBLE
        }

        // Already known from an earlier check (even if its bar was dismissed).
        val known = prefs.availableVersionName
        if (known != null && prefs.availableVersionCode > BuildConfig.VERSION_CODE) offer(known)

        updateNow.setOnClickListener {
            UpdateInstall.requested = true
            startActivity(
                Intent(this, MainActivity::class.java)
                    .setAction(MainActivity.ACTION_INSTALL_UPDATE)
                    .addFlags(Intent.FLAG_ACTIVITY_CLEAR_TOP or Intent.FLAG_ACTIVITY_SINGLE_TOP),
            )
            finish()
        }

        // A manual check: no hourly limit, and a dismissed version comes back.
        check.setOnClickListener {
            check.isEnabled = false
            updateNow.visibility = View.GONE
            status.text = getString(R.string.update_checking)
            status.visibility = View.VISIBLE
            UpdateCheck.request(prefs, manual = true) { remote ->
                if (isFinishing || isDestroyed) return@request
                check.isEnabled = true
                when {
                    remote == null -> status.text = getString(R.string.update_check_failed)
                    remote.versionCode > BuildConfig.VERSION_CODE -> {
                        prefs.dismissedVersionCode = 0
                        offer(remote.versionName)
                    }
                    else -> status.text = getString(R.string.update_up_to_date, BuildConfig.VERSION_NAME)
                }
            }
        }
    }
}
