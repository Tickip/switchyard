package com.tickip.switchyard

import android.content.Context
import android.content.Intent
import android.content.pm.PackageInfo
import android.content.pm.PackageManager
import android.content.pm.Signature
import android.net.Uri
import android.os.Handler
import android.os.Looper
import androidx.core.content.FileProvider
import java.io.File
import java.security.MessageDigest
import java.util.concurrent.atomic.AtomicBoolean

/**
 * One-tap update: download the APK from [UpdateCheck.APK_URL] into cache/updates/,
 * check it is this app, newer, and signed with the same key, then hand it to
 * Android's installer (ACTION_VIEW on a FileProvider content:// address). The
 * final "Install" tap is Android's.
 *
 * The download lives here, not in the activity, so a dark/light switch that
 * rebuilds the screen does not lose it; the screen attaches as [listener].
 */
object UpdateInstall {
    const val APK_MIME = "application/vnd.android.package-archive"
    private const val DIR = "updates"
    private const val READ_TIMEOUT_MS = 30_000
    private const val MAX_APK_BYTES = 64L * 1024 * 1024

    enum class Verdict { OK, UNREADABLE, WRONG_PACKAGE, NOT_NEWER, WRONG_SIGNER }

    sealed class Result {
        class Ready(val file: File) : Result()
        class Failed(val messageRes: Int) : Result()
        object Cancelled : Result()
    }

    interface Listener {
        /** 0–100, or -1 when the size is unknown. */
        fun onProgress(percent: Int)
        fun onDone(result: Result)
    }

    /** Set by the app's own Settings, so that no other app can start an update. */
    var requested = false

    // ── pure helpers (JVM-tested) ────────────────────────────────────

    /** Lower-case hex SHA-256 of a signing certificate. */
    fun sha256Hex(bytes: ByteArray): String =
        MessageDigest.getInstance("SHA-256").digest(bytes).joinToString("") { "%02x".format(it) }

    /** The same signers: both sets non-empty and equal. */
    fun sameSigners(installed: Set<String>, apk: Set<String>): Boolean =
        installed.isNotEmpty() && installed == apk

    /** Whether a downloaded APK may be offered to the installer. */
    fun verdict(
        installedPackage: String,
        installedCode: Long,
        installedCerts: Set<String>,
        apkPackage: String?,
        apkCode: Long,
        apkCerts: Set<String>,
    ): Verdict = when {
        apkPackage == null -> Verdict.UNREADABLE
        apkPackage != installedPackage -> Verdict.WRONG_PACKAGE
        apkCode <= installedCode -> Verdict.NOT_NEWER
        !sameSigners(installedCerts, apkCerts) -> Verdict.WRONG_SIGNER
        else -> Verdict.OK
    }

    /** Whole-number percent, or -1 when the total is unknown. */
    fun percent(done: Long, total: Long): Int =
        if (total <= 0) -1 else (done * 100 / total).coerceIn(0, 100).toInt()

    // ── download ─────────────────────────────────────────────────────

    private val main by lazy { Handler(Looper.getMainLooper()) }
    private var cancel: AtomicBoolean? = null
    private var lastPercent = -1
    private var finished: Result? = null

    /** True while a download or its check is running. Main thread. */
    val isRunning: Boolean get() = cancel != null

    /** The screen showing progress; attaching replays the current state. Main thread. */
    var listener: Listener? = null
        set(value) {
            field = value
            if (value == null) return
            if (isRunning) value.onProgress(lastPercent)
            finished?.let { finished = null; value.onDone(it) }
        }

    fun dir(context: Context) = File(context.cacheDir, DIR)

    /** Delete leftovers from earlier updates. Not while a download runs. */
    fun cleanUp(context: Context) {
        if (isRunning) return
        dir(context).listFiles()?.forEach { it.delete() }
    }

    fun cancel() {
        cancel?.set(true)
    }

    /** Start downloading and checking the APK; ignored when one is already running. Main thread. */
    fun start(context: Context) {
        if (isRunning) return
        val app = context.applicationContext
        val flag = AtomicBoolean(false)
        cancel = flag
        lastPercent = -1
        finished = null
        Thread {
            val result = try {
                downloadAndCheck(app, flag)
            } catch (_: Exception) {
                Result.Failed(R.string.update_failed_download)
            }
            if (result !is Result.Ready) dir(app).listFiles()?.forEach { it.delete() }
            main.post {
                cancel = null
                val l = listener
                if (l != null) l.onDone(result) else finished = result
            }
        }.apply { isDaemon = true; name = "update-download" }.start()
    }

    private fun progress(percent: Int) {
        main.post {
            lastPercent = percent
            listener?.onProgress(percent)
        }
    }

    private fun downloadAndCheck(app: Context, cancelled: AtomicBoolean): Result {
        val dir = dir(app)
        dir.mkdirs()
        dir.listFiles()?.forEach { it.delete() }
        val file = File(dir, "switchyard-${System.currentTimeMillis()}.apk")
        val conn = UpdateCheck.open(UpdateCheck.APK_URL, READ_TIMEOUT_MS)
            ?: return Result.Failed(R.string.update_failed_download)
        try {
            val total = conn.contentLengthLong
            if (total > MAX_APK_BYTES) return Result.Failed(R.string.update_failed_download)
            var done = 0L
            var shown = -2
            conn.inputStream.use { input ->
                file.outputStream().use { out ->
                    val buf = ByteArray(64 * 1024)
                    while (true) {
                        if (cancelled.get()) return Result.Cancelled
                        val n = input.read(buf)
                        if (n < 0) break
                        out.write(buf, 0, n)
                        done += n
                        if (done > MAX_APK_BYTES) return Result.Failed(R.string.update_failed_download)
                        val p = percent(done, total)
                        if (p != shown) { shown = p; progress(p) }
                    }
                }
            }
            if (total > 0 && done != total) return Result.Failed(R.string.update_failed_download)
        } finally {
            conn.disconnect()
        }
        if (cancelled.get()) return Result.Cancelled
        return when (check(app, file)) {
            Verdict.OK -> Result.Ready(file)
            Verdict.UNREADABLE -> Result.Failed(R.string.update_failed_unreadable)
            Verdict.WRONG_PACKAGE, Verdict.WRONG_SIGNER -> Result.Failed(R.string.update_failed_signer)
            Verdict.NOT_NEWER -> Result.Failed(R.string.update_failed_not_newer)
        }
    }

    // ── checking the APK ─────────────────────────────────────────────

    private fun check(app: Context, file: File): Verdict {
        val pm = app.packageManager
        val installed = installedInfo(pm, app.packageName) ?: return Verdict.UNREADABLE
        val apk = archiveInfo(pm, file.path) ?: return Verdict.UNREADABLE
        return verdict(
            installedPackage = app.packageName,
            installedCode = versionCode(installed),
            installedCerts = certDigests(installed),
            apkPackage = apk.packageName,
            apkCode = versionCode(apk),
            apkCerts = certDigests(apk),
        )
    }

    private fun installedInfo(pm: PackageManager, pkg: String): PackageInfo? = try {
        pm.getPackageInfo(pkg, PackageManager.GET_SIGNING_CERTIFICATES)
    } catch (_: PackageManager.NameNotFoundException) {
        null
    }

    private fun archiveInfo(pm: PackageManager, path: String): PackageInfo? =
        pm.getPackageArchiveInfo(path, PackageManager.GET_SIGNING_CERTIFICATES)

    private fun versionCode(info: PackageInfo): Long = info.longVersionCode

    /** SHA-256 of each certificate the package is signed with now (not its rotation history). */
    private fun certDigests(info: PackageInfo): Set<String> {
        val sigs: Array<Signature>? = info.signingInfo?.apkContentsSigners
        return sigs.orEmpty().map { sha256Hex(it.toByteArray()) }.toSet()
    }

    // ── handing over to Android ──────────────────────────────────────

    /** Android's own install screen for [file], read through a content:// address. */
    fun installIntent(context: Context, file: File): Intent {
        val uri: Uri = FileProvider.getUriForFile(context, "${context.packageName}.updates", file)
        return Intent(Intent.ACTION_VIEW)
            .setDataAndType(uri, APK_MIME)
            .addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
    }
}
