package com.tickip.switchyard

import android.content.Context
import android.os.Build
import android.os.Process
import android.util.AtomicFile
import android.webkit.WebView
import java.io.File
import java.util.concurrent.locks.ReentrantLock
import kotlin.concurrent.withLock
import kotlin.system.exitProcess

/**
 * One best-effort uncaught exception report in app-private, no-backup storage.
 * There is no sender, analytics service or network dependency in this code.
 */
internal object LocalCrashReports {
    private val lock = ReentrantLock()

    private fun file(context: Context) =
        AtomicFile(File(context.noBackupFilesDir, "last-switchyard-crash.txt"))

    fun install(context: Context) {
        // Capture version metadata before a failure, without loading WebView or
        // querying package metadata from the failing thread.
        val appVersion = BuildConfig.VERSION_NAME
        val androidVersion = Build.VERSION.RELEASE
        val apiLevel = Build.VERSION.SDK_INT
        val webViewVersion = runCatching { WebView.getCurrentWebViewPackage()?.versionName }.getOrNull()
        val destination = file(context)
        val previous = Thread.getDefaultUncaughtExceptionHandler()
        if (previous is LocalCrashHandler) return
        val delegate = previous ?: Thread.UncaughtExceptionHandler { _, _ ->
            // Android normally has a default uncaught handler; never leave a
            // broken process running if it is missing.
            Process.killProcess(Process.myPid())
            exitProcess(10)
        }
        Thread.setDefaultUncaughtExceptionHandler(
            LocalCrashHandler(
                record = { error ->
                    write(destination, CrashReport.capture(appVersion, androidVersion, apiLevel, webViewVersion, error))
                },
                delegate = delegate,
            ),
        )
    }

    private fun write(file: AtomicFile, report: CrashReport) {
        // AtomicFile has no locking. Avoid waiting on another thread during a
        // fatal failure: missing a report is preferable to delaying termination.
        if (!lock.tryLock()) return
        try {
            val stream = file.startWrite()
            try {
                stream.write(report.encode().toByteArray(Charsets.UTF_8))
                file.finishWrite(stream)
            } catch (error: Throwable) {
                file.failWrite(stream)
                throw error
            }
        } finally {
            lock.unlock()
        }
    }

    fun read(context: Context): CrashReport? = lock.withLock {
        try {
            file(context).openRead().use { stream ->
                // A valid report is tiny; never read an unbounded file or share
                // file contents directly (including partial/stale formats).
                val bytes = ByteArray(CrashReport.MAX_BYTES + 1)
                var count = 0
                while (count < bytes.size) {
                    val n = stream.read(bytes, count, bytes.size - count)
                    if (n < 0) break
                    if (n == 0) return@withLock null
                    count += n
                }
                if (count > CrashReport.MAX_BYTES) null
                else CrashReport.decode(String(bytes, 0, count, Charsets.UTF_8))
            }
        } catch (_: Exception) {
            null
        }
    }

    fun clear(context: Context): Boolean = lock.withLock {
        try {
            val reportFile = file(context)
            reportFile.delete()
            !reportFile.baseFile.exists()
        } catch (_: Exception) {
            false
        }
    }
}
