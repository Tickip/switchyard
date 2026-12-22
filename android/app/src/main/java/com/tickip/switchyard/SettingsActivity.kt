package com.tickip.switchyard

import android.app.Activity
import android.app.AlertDialog
import android.content.ActivityNotFoundException
import android.content.Intent
import android.net.Uri
import android.os.Bundle
import android.view.View
import android.widget.Button
import android.widget.TextView
import android.widget.Toast
import java.io.ByteArrayOutputStream

/** The site list as a file, saved pop-up logins, and "Check for updates". */
class SettingsActivity : Activity() {
    private companion object {
        const val REQUEST_EXPORT = 1
        const val REQUEST_IMPORT = 2
        const val REQUEST_NOTIFICATIONS = 3
    }

    private lateinit var prefs: Prefs

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContentView(R.layout.activity_settings)
        prefs = Prefs(this)
        findViewById<TextView>(R.id.version).text = getString(R.string.version, BuildConfig.VERSION_NAME)
        findViewById<Button>(R.id.export_list).setOnClickListener {
            if (prefs.sites.isEmpty()) toast(R.string.export_empty) else pickFile(
                Intent(Intent.ACTION_CREATE_DOCUMENT).setType("application/json").putExtra(Intent.EXTRA_TITLE, "switchyard-sites.json"),
                REQUEST_EXPORT,
            )
        }
        findViewById<Button>(R.id.import_list).setOnClickListener {
            pickFile(Intent(Intent.ACTION_OPEN_DOCUMENT).setType("*/*"), REQUEST_IMPORT)
        }
        if (!Profiles.supported) findViewById<View>(R.id.shared_storage).visibility = View.VISIBLE
        setUpForget()
        setUpUpdateCheck()
    }

    private fun toast(textRes: Int) = Toast.makeText(this, textRes, Toast.LENGTH_LONG).show()

    private fun pickFile(intent: Intent, request: Int) = try {
        startActivityForResult(intent.addCategory(Intent.CATEGORY_OPENABLE), request)
    } catch (_: ActivityNotFoundException) {
        toast(R.string.no_file_picker)
    }

    override fun onActivityResult(requestCode: Int, resultCode: Int, data: Intent?) {
        super.onActivityResult(requestCode, resultCode, data)
        val uri = data?.data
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

    private fun exportTo(uri: Uri) {
        val text = SiteFile.export(prefs.sites)
        val resolver = applicationContext.contentResolver
        inBackground({ resolver.openOutputStream(uri, "wt")!!.use { it.write(text.toByteArray()) } }) {
            toast(if (it.isSuccess) R.string.export_done else R.string.export_failed)
        }
    }

    private fun importFrom(uri: Uri) {
        val resolver = applicationContext.contentResolver
        inBackground({ resolver.openInputStream(uri)!!.use { readLimited(it) } }) { read ->
            val text = read.getOrElse { return@inBackground importRefused(R.string.import_unreadable) }
                ?: return@inBackground importRefused(R.string.import_not_a_list)
            when (val parsed = SiteFile.import(text, Prefs::newId)) {
                SiteFile.Parsed.NotAList -> importRefused(R.string.import_not_a_list)
                SiteFile.Parsed.TooNew -> importRefused(R.string.import_too_new)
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
            if (out.size() > SiteFile.MAX_BYTES) return null
        }
    }

    private fun importRefused(textRes: Int) {
        AlertDialog.Builder(this).setTitle(R.string.import_title).setMessage(textRes).setPositiveButton(R.string.ok, null).show()
    }

    /** Says exactly what either choice does; nothing changes before one is tapped. */
    private fun confirmImport(parsed: SiteFile.Parsed.Ok) {
        val plan = ImportPlan(prefs.sites, parsed.sites)
        val message = buildString {
            append(getString(R.string.import_counts, plan.newCount, plan.sameCount))
            if (parsed.skipped > 0) append("\n").append(getString(R.string.import_skipped, parsed.skipped))
            append("\n\n")
            append(getString(if (plan.newCount > 0) R.string.import_add_explained else R.string.import_nothing_to_add))
            append("\n\n")
            append(
                if (plan.removed.isEmpty()) getString(R.string.import_replace_explained)
                else getString(R.string.import_replace_removes, plan.removed.joinToString(", ") { it.name }),
            )
        }
        val dialog = AlertDialog.Builder(this).setTitle(R.string.import_title).setMessage(message)
            .setNegativeButton(R.string.import_replace) { _, _ -> applyImport(plan.replace()) }
            .setNeutralButton(R.string.cancel, null)
        if (plan.newCount > 0) dialog.setPositiveButton(R.string.import_add) { _, _ -> applyImport(plan.add()) }
        dialog.show()
    }

    private fun applyImport(sites: List<Site>) {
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

    // ── updates ──────────────────────────────────────────────────────

    private fun setUpUpdateCheck() {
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
            prefs.lastUpdateCheck = System.currentTimeMillis()
            UpdateCheck.request(prefs) { remote ->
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
