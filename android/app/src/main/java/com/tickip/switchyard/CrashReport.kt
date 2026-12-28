package com.tickip.switchyard

import java.io.IOException
import java.util.concurrent.atomic.AtomicBoolean

/**
 * The only information that may leave the phone in a crash report. No arbitrary
 * throwable text, cause, suppressed exceptions, thread names, file names,
 * stack strings, URLs, headers, preferences or device identifiers are included.
 */
internal class CrashReport private constructor(
    private val app: String,
    private val android: String,
    private val sdk: Int,
    private val webView: String,
    private val kind: Kind,
    private val component: Component,
) {
    private enum class Kind(val label: String) {
        NULL_REFERENCE("Null reference"),
        INVALID_ARGUMENT("Invalid argument"),
        ILLEGAL_STATE("Illegal state"),
        SECURITY("Security exception"),
        IO("I/O exception"),
        MEMORY("Out of memory"),
        RECURSION("Stack overflow"),
        RUNTIME("Other runtime exception"),
        ERROR("Other error"),
        OTHER("Other exception"),
    }

    // Fixed labels, not class or method names taken from an exception.
    private enum class Component(val label: String) {
        APP("Application"),
        SETTINGS("Settings"),
        EDIT_SITE("Site editor"),
        BROWSER("Site browser"),
        PICKER("Site selector"),
        DOWNLOAD("Downloads"),
        UPDATE("Updates"),
        AUTH("Authentication"),
        ALERTS("Alerts/background"),
        UNKNOWN("Unknown"),
    }

    fun display(): String = listOf(
        "Switchyard local crash report (uncaught app exception)",
        "App version: $app",
        "Android version: $android (API " + (sdk.takeIf { it > 0 } ?: "unknown") + ")",
        "WebView version (at app start): $webView",
        "Exception: " + kind.label,
        "Component: " + component.label,
    ).joinToString("\n")

    /** Stable private format. The reader revalidates every field before presenting it. */
    fun encode(): String = listOf("1", app, android, sdk.toString(), webView, kind.name, component.name).joinToString("\n")

    companion object {
        const val MAX_BYTES = 512
        private const val UNKNOWN = "unknown"
        // Release version numbers only. Never preserve unrecognized suffixes from package metadata.
        private val versionPattern = Regex("[0-9]{1,6}(\\.[0-9]{1,6}){0,4}")

        private fun version(value: String?): String =
            value?.takeIf { it.length <= 34 && versionPattern.matches(it) } ?: UNKNOWN

        private fun kind(error: Throwable): Kind = when (error) {
            is OutOfMemoryError -> Kind.MEMORY
            is StackOverflowError -> Kind.RECURSION
            is NullPointerException -> Kind.NULL_REFERENCE
            is IllegalArgumentException -> Kind.INVALID_ARGUMENT
            is IllegalStateException -> Kind.ILLEGAL_STATE
            is SecurityException -> Kind.SECURITY
            is IOException -> Kind.IO
            is RuntimeException -> Kind.RUNTIME
            is Error -> Kind.ERROR
            else -> Kind.OTHER
        }

        private fun component(error: Throwable): Component {
            // Only exact app-owned class names (and Kotlin-generated inner classes)
            // are mapped to fixed labels. Never output any stack frame text.
            val components = mapOf(
                "SwitchyardApp" to Component.APP,
                "SettingsActivity" to Component.SETTINGS,
                "EditSiteActivity" to Component.EDIT_SITE,
                "MainActivity" to Component.BROWSER,
                "SiteTab" to Component.BROWSER,
                "SitePicker" to Component.PICKER,
                "LinkPrompter" to Component.PICKER,
                "Downloads" to Component.DOWNLOAD,
                "Updater" to Component.UPDATE,
                "UpdateCheck" to Component.UPDATE,
                "UpdateInstall" to Component.UPDATE,
                "LoginPrompter" to Component.AUTH,
                "HttpAuth" to Component.AUTH,
                "Alerts" to Component.ALERTS,
                "AlertJob" to Component.ALERTS,
                "Background" to Component.ALERTS,
            )
            for (frame in error.stackTrace.take(32)) {
                val className = frame.className
                if (!className.startsWith("com.tickip.switchyard.")) continue
                val owner = className.removePrefix("com.tickip.switchyard.").substringBefore('$')
                components[owner]?.let { return it }
            }
            return Component.UNKNOWN
        }

        fun capture(app: String?, android: String?, sdk: Int, webView: String?, error: Throwable): CrashReport =
            CrashReport(version(app), version(android), sdk.coerceIn(0, 999), version(webView), kind(error), component(error))

        /** Fail closed if an old, incomplete or unrecognized file is encountered. */
        fun decode(text: String): CrashReport? {
            if (text.length > MAX_BYTES) return null
            val fields = text.split('\n')
            if (fields.size != 7 || fields.first() != "1") return null
            if (listOf(fields[1], fields[2], fields[4]).any { it != UNKNOWN && version(it) != it }) return null
            val sdk = fields[3].toIntOrNull()?.takeIf { it in 0..999 && it.toString() == fields[3] } ?: return null
            val kind = Kind.values().firstOrNull { it.name == fields[5] } ?: return null
            val component = Component.values().firstOrNull { it.name == fields[6] } ?: return null
            return CrashReport(fields[1], fields[2], sdk, fields[4], kind, component)
        }
    }
}

/** Reporting is best effort. The system's existing crash handler always gets the original failure. */
internal class LocalCrashHandler(
    private val record: (Throwable) -> Unit,
    private val delegate: Thread.UncaughtExceptionHandler,
) : Thread.UncaughtExceptionHandler {
    private val recording = AtomicBoolean(false)

    override fun uncaughtException(thread: Thread, error: Throwable) {
        try {
            // One fatal report per process; a second failing thread must still reach the delegate.
            if (recording.compareAndSet(false, true)) record(error)
        } catch (_: Throwable) {
            // Even allocation or storage failure during a crash must not break normal termination.
        } finally {
            delegate.uncaughtException(thread, error)
        }
    }
}
