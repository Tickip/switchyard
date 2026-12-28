package com.tickip.switchyard

import org.junit.Assert.*
import org.junit.Test

class CrashReportTest {
    @Test fun reportContainsOnlyAllowlistedVersionsAndCategories() {
        val exception = IllegalArgumentException("https://alice:password@nas.example/?key=secret", IllegalStateException("hidden cause"))
        exception.addSuppressed(IllegalStateException("hidden suppressed"))
        exception.stackTrace = arrayOf(
            StackTraceElement("https://secret.example", "token=abc", "private-address", 1234),
            StackTraceElement("com.tickip.switchyard.SiteTab\$hiddenName", "password", "private-file", 5678),
        )
        val report = CrashReport.capture("0.4.2", "15", 35, "143.0.7499.72", exception)
        val expected = """Switchyard local crash report (uncaught app exception)
App version: 0.4.2
Android version: 15 (API 35)
WebView version (at app start): 143.0.7499.72
Exception: Invalid argument
Component: Site browser"""
        assertEquals(expected, report.display())
        assertEquals(expected, CrashReport.decode(report.encode())?.display())
        assertFalse(report.encode().contains("secret"))
        assertFalse(report.encode().contains("password"))
        assertFalse(report.encode().contains("hidden"))
        assertFalse(report.encode().contains("private-file"))
    }

    @Test fun unusualVersionMetadataAndUnknownFramesAreNotCopied() {
        val exception = RuntimeException("private site name")
        exception.stackTrace = arrayOf(StackTraceElement("example.privateSite", "foo", "bar", 1))
        val report = CrashReport.capture("v1.2-user", "16\nsecret", 0, "webview@example.com", exception)
        assertTrue(report.display().contains("App version: unknown"))
        assertTrue(report.display().contains("Android version: unknown (API unknown)"))
        assertTrue(report.display().contains("WebView version (at app start): unknown"))
        assertTrue(report.display().contains("Component: Unknown"))
        assertFalse(report.display().contains("private"))
    }

    @Test fun readerRejectsUnexpectedOrOversizedStoredContents() {
        val report = CrashReport.capture("0.4.2", "15", 35, "143.0.7499.72", SecurityException())
        val encoded = report.encode()
        assertNotNull(CrashReport.decode(encoded))
        assertNull(CrashReport.decode(encoded.replace("0.4.2", "https://private.local")))
        assertNull(CrashReport.decode(encoded.replace("SECURITY", "TOKEN")))
        assertNull(CrashReport.decode(encoded.replace("UNKNOWN", "secret-name")))
        assertNull(CrashReport.decode(encoded + "\nraw secret"))
        assertNull(CrashReport.decode("x".repeat(CrashReport.MAX_BYTES + 1)))
        assertNull(CrashReport.decode(encoded.replace("\n35\n", "\n+35\n")))
    }

    @Test fun handlerCallsExistingDelegateEvenIfRecordingFails() {
        val original = OutOfMemoryError("not copied")
        var delegated = 0
        var captured = 0
        val thread = Thread.currentThread()
        val handler = LocalCrashHandler(
            record = { captured++; throw OutOfMemoryError("storage unavailable") },
            delegate = Thread.UncaughtExceptionHandler { t, e ->
                assertSame(thread, t)
                assertSame(original, e)
                delegated++
            },
        )
        handler.uncaughtException(thread, original)
        handler.uncaughtException(thread, original)
        assertEquals(1, captured)
        assertEquals(2, delegated)
    }

    @Test fun handlerRecordsBeforeDelegatingToExistingHandler() {
        val order = mutableListOf<String>()
        val failure = IllegalStateException()
        val handler = LocalCrashHandler(
            record = { assertSame(failure, it); order += "record" },
            delegate = Thread.UncaughtExceptionHandler { _, it -> assertSame(failure, it); order += "delegate" },
        )
        handler.uncaughtException(Thread.currentThread(), failure)
        assertEquals(listOf("record", "delegate"), order)
    }
}
