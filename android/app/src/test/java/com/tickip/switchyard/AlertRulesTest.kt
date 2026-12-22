package com.tickip.switchyard

import com.tickip.switchyard.OutageRule.Event.BACK
import com.tickip.switchyard.OutageRule.Event.STOPPED as SITE_STOPPED
import com.tickip.switchyard.PrinterRule.Event
import com.tickip.switchyard.PrinterState.*
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.net.InetAddress

class OutageRuleTest {
    private val up = Seen(Life.ANSWERS, NetKind.HOME)
    private val silent = Seen(Life.SILENT, NetKind.HOME)

    /** Runs rounds one after the other, saving and loading in between as a restart would; the events of [id] per round. */
    private fun play(id: String, watched: Set<String>, vararg rounds: Map<String, Seen>): List<OutageRule.Event?> {
        var states = watched.associateWith { Outage() }
        return rounds.map { seen ->
            val steps = OutageRule.round(states, seen)
            states = states.mapValues { (k, v) ->
                AlertState.decode(AlertState("http://192.0.2.1:80", steps[k]?.next ?: v).encode(), "http://192.0.2.1/").outage!!
            }
            steps[id]?.event
        }
    }

    @Test fun oneAlertAfterTwoFailuresAndOneWhenBack() {
        val down = mapOf("nas" to silent, "router" to up)
        val fine = mapOf("nas" to up, "router" to up)
        assertEquals(
            listOf(null, null, SITE_STOPPED, null, null, BACK, null, null, SITE_STOPPED),
            play("nas", setOf("nas", "router"), fine, down, down, down, down, fine, fine, down, down),
        )
        // One failure now and then is nothing.
        assertEquals(listOf(null, null, null, null), play("nas", setOf("nas", "router"), down, fine, down, fine))
    }

    @Test fun awayFromHomeNothingChanges() {
        val away = mapOf("nas" to silent, "router" to silent)
        val down = mapOf("nas" to silent, "router" to up)
        val fine = mapOf("nas" to up, "router" to up)
        assertEquals(listOf(null, null, null, null, null), play("nas", setOf("nas", "router"), fine, away, away, away, fine))
        // Down before leaving, still down after: told once. Then "is back", also after another trip.
        assertEquals(
            listOf(null, SITE_STOPPED, null, null, null, null, BACK),
            play("nas", setOf("nas", "router"), down, down, away, away, down, away, fine),
        )
        // The first failure is remembered while away.
        assertEquals(listOf(null, null, SITE_STOPPED), play("nas", setOf("nas", "router"), down, away, down))
    }

    @Test fun aSiteOnTheInternetDoesNotProveThePhoneIsHome() {
        val mobile = mapOf("nas" to silent, "news" to Seen(Life.ANSWERS, NetKind.INTERNET), "vpn" to Seen(Life.ANSWERS, NetKind.SHARED))
        assertEquals(listOf(null, null, null), play("nas", setOf("nas", "news"), mobile, mobile, mobile))
        // A name that can't be looked up counts for where it was last.
        val steps = OutageRule.round(mapOf("news" to Outage(1, kind = NetKind.INTERNET)), mapOf("news" to Seen(Life.SILENT, null), "x" to Seen(Life.ANSWERS, NetKind.INTERNET)))
        assertEquals(SITE_STOPPED, steps["news"]!!.event)
        assertFalse(OutageRule.round(mapOf("nas" to Outage(1)), mapOf("nas" to Seen(Life.SILENT, null), "x" to Seen(Life.ANSWERS, NetKind.INTERNET)))["nas"]!!.counted)
    }

    @Test fun silentSitesNeedOthersToTell() {
        assertTrue(OutageRule.needsOthers(setOf("nas"), mapOf("nas" to silent)))
        assertFalse(OutageRule.needsOthers(setOf("nas"), mapOf("nas" to up)))
        assertFalse(OutageRule.needsOthers(setOf("nas"), mapOf("nas" to silent, "printer" to up)))
        // Both on one machine, perhaps: the rest of the list can tell.
        val both = mapOf("nas" to silent, "router" to silent)
        assertTrue(OutageRule.needsOthers(both.keys, both))
        val down = OutageRule.round(both.mapValues { Outage(1) }, both + ("other" to up))
        assertEquals(listOf(SITE_STOPPED, SITE_STOPPED), down.values.map { it.event })
        assertTrue(OutageRule.round(both.mapValues { Outage(1) }, both).values.none { it.counted })
        // An answer from the internet says nothing about home, so the others are still needed.
        assertTrue(OutageRule.needsOthers(setOf("nas"), mapOf("nas" to silent, "web" to Seen(Life.ANSWERS, NetKind.INTERNET))))
        assertFalse(OutageRule.needsOthers(emptySet(), mapOf("printer" to silent)))
        // An unwatched site answers: that is enough, and it gets no alerts itself.
        val steps = OutageRule.round(mapOf("nas" to Outage(1)), mapOf("nas" to silent, "other" to up))
        assertEquals(setOf("nas"), steps.keys)
        assertEquals(SITE_STOPPED, steps["nas"]!!.event)
        assertFalse(OutageRule.round(mapOf("nas" to Outage(1)), mapOf("nas" to silent))["nas"]!!.counted)
    }

    @Test fun aBadCertificateProvesNothing() {
        val unsure = Seen(Life.UNSURE, NetKind.HOME)
        assertEquals(listOf(null, SITE_STOPPED, null, BACK), play("nas", setOf("nas", "r"), *listOf(silent, silent, unsure, up).map { mapOf("nas" to it, "r" to up) }.toTypedArray()))
        assertFalse(OutageRule.round(mapOf("nas" to Outage(1)), mapOf("nas" to silent, "r" to unsure))["nas"]!!.counted)
    }

    @Test fun tellsHomeFromElsewhere() {
        fun kind(address: String) = NetKind.of(InetAddress.getByName(address))
        // Built from bytes: ranges, not anybody's real device.
        for (a in listOf("10.0.0.1", "172.16.0.1", "169.254.1.1", "127.0.0.1", "fd00::1", "fe80::1", "::1")) assertEquals(a, NetKind.HOME, kind(a))
        assertEquals(NetKind.SHARED, kind("100.64.0.1"))
        assertEquals(NetKind.INTERNET, kind("100.128.0.1"))
        assertEquals(NetKind.INTERNET, kind("192.0.2.1"))
        assertEquals(NetKind.INTERNET, kind("2001:db8::1"))
    }
}

class PrinterRuleTest {
    private fun at(state: PrinterState, job: Long? = null) = PrinterStatus(state, job)

    /** The events of each check after the first, saving and loading in between, as an update or a restart of the phone would. */
    private fun play(vararg checks: PrinterStatus?): List<List<Event>> {
        var memory: PrinterMemory? = null
        return checks.map { now ->
            if (now == null) return@map emptyList<Event>() // No answer: the printer is off or the phone is away.
            val step = PrinterRule.step(memory, now)
            memory = AlertState.decode(AlertState("http://192.0.2.1:80", printer = step.next).encode(), "http://192.0.2.1/").printer
            assertEquals(step.next, memory)
            step.events
        }.drop(1)
    }

    private val none = emptyList<Event>()
    private fun one(e: Event) = listOf(e)

    @Test fun theFirstCheckOnlyRecords() {
        for (state in PrinterState.entries) {
            assertEquals(state.name, none, PrinterRule.step(null, at(state, 5)).events)
            // And the same answer again is no news.
            assertEquals(state.name, listOf(none), play(at(state), at(state)))
        }
    }

    @Test fun finishedStoppedAndErrorAreToldOnce() {
        assertEquals(listOf(one(Event.FINISHED), none, none), play(at(PRINTING, 5), at(FINISHED), at(FINISHED), at(IDLE)))
        assertEquals(listOf(one(Event.STOPPED), none), play(at(PRINTING, 5), at(STOPPED), at(STOPPED)))
        assertEquals(listOf(one(Event.ERROR), none, none, none), play(at(PRINTING, 5), at(ERROR), at(ERROR), at(STOPPED), at(IDLE)))
    }

    @Test fun aPrintThatEndsBetweenChecks() {
        // Seen running, and cleared from the screen by the next check.
        assertEquals(listOf(one(Event.OVER), none), play(at(PRINTING, 5), at(IDLE), at(IDLE)))
        // Never seen running at all.
        assertEquals(listOf(one(Event.FINISHED)), play(at(IDLE), at(FINISHED)))
        assertEquals(listOf(one(Event.STOPPED)), play(at(FINISHED), at(STOPPED)))
        // The next one runs already: every check says "printing", only the number moved.
        assertEquals(listOf(one(Event.OVER_AND_NEXT), none, one(Event.FINISHED)), play(at(PRINTING, 5), at(PRINTING, 6), at(PRINTING, 6), at(FINISHED)))
    }

    @Test fun twoShortPrintsBetweenChecks() {
        assertEquals(listOf(one(Event.FINISHED), none), play(at(PRINTING, 5), at(FINISHED), at(FINISHED)))
        assertEquals(listOf(one(Event.OVER_AND_NEXT)), play(at(PRINTING, 5), at(PRINTING, 8)))
        assertEquals(listOf(one(Event.FINISHED)), play(at(IDLE), at(FINISHED)))
        // A printer that does give the number with "finished" shows that this is another one.
        assertEquals(listOf(one(Event.FINISHED), one(Event.FINISHED)), play(at(PRINTING, 5), at(FINISHED, 5), at(FINISHED, 7)))
        // Without the number it looks the same as before, so nothing is claimed; the one after is noticed again.
        assertEquals(listOf(none, none, one(Event.FINISHED)), play(at(FINISHED), at(FINISHED), at(PRINTING, 9), at(FINISHED)))
    }

    @Test fun switchedOffInTheMiddle() {
        assertEquals(listOf(none, none, one(Event.OVER), none), play(at(PRINTING, 5), null, null, at(IDLE), at(IDLE)))
        // Or it picks up where it was.
        assertEquals(listOf(none, none, one(Event.FINISHED)), play(at(PRINTING, 5), null, at(PRINTING, 5), at(FINISHED)))
    }

    @Test fun awayAndBack() {
        assertEquals(listOf(none, none, one(Event.FINISHED), none), play(at(PRINTING, 5), null, null, at(FINISHED), at(FINISHED)))
        assertEquals(listOf(none, one(Event.OVER_AND_NEXT)), play(at(PRINTING, 5), null, at(PRINTING, 6)))
        assertEquals(listOf(none, none), play(at(FINISHED), null, at(FINISHED)))
    }

    @Test fun pausesAndQuestions() {
        assertEquals(listOf(one(Event.PAUSED), none, none, one(Event.PAUSED), one(Event.FINISHED)),
            play(at(PRINTING, 5), at(PAUSED, 5), at(PAUSED, 5), at(PRINTING, 5), at(PAUSED, 5), at(FINISHED)))
        // A question that turns into a pause and back is one thing; one that comes up during a pause is news.
        assertEquals(listOf(one(Event.ATTENTION), none, none), play(at(PRINTING, 5), at(ATTENTION, 5), at(PAUSED, 5), at(ATTENTION, 5)))
        assertEquals(listOf(one(Event.PAUSED), one(Event.ATTENTION)), play(at(PRINTING, 5), at(PAUSED, 5), at(ATTENTION, 5)))
        // Still waiting, but for another print.
        assertEquals(listOf(listOf(Event.OVER_AND_NEXT, Event.PAUSED)), play(at(PAUSED, 5), at(PAUSED, 6)))
        assertEquals(listOf(listOf(Event.OVER_AND_NEXT, Event.ATTENTION)), play(at(PRINTING, 5), at(ATTENTION, 6)))
        // Cancelled in the questions before the print: the user stood there.
        assertEquals(listOf(one(Event.ATTENTION), none), play(at(IDLE), at(ATTENTION, 6), at(IDLE)))
    }

    @Test fun busyAndUnknownStatesSayNothing() {
        assertEquals(listOf(none, none, one(Event.FINISHED), none, none), play(at(PRINTING, 5), at(BUSY), at(UNKNOWN), at(FINISHED), at(BUSY), at(FINISHED)))
        assertEquals(listOf(one(Event.ATTENTION), none, none), play(at(PRINTING, 5), at(ATTENTION, 5), at(BUSY), at(ATTENTION, 5)))
        // A question about something else while "finished" is still on the screen.
        assertEquals(listOf(one(Event.ATTENTION), none), play(at(FINISHED), at(ATTENTION), at(FINISHED)).let { listOf(it[0], it[1]) })
    }

    @Test fun anAlertThatNoLongerMattersGoes() {
        val paused = PrinterRule.step(null, at(PAUSED, 5)).next
        assertTrue(PrinterRule.step(paused, at(PRINTING, 5)).settled)
        assertTrue(PrinterRule.step(paused, at(FINISHED)).settled)
        assertFalse(PrinterRule.step(paused, at(PAUSED, 5)).settled)
        assertFalse(PrinterRule.step(paused, at(BUSY, 5)).settled)
        // An error stays until the user has seen it.
        assertFalse(PrinterRule.step(PrinterRule.step(null, at(ERROR)).next, at(IDLE)).settled)
    }

    @Test fun namesOnlyTheFileItIsSureAbout() {
        val old = PrinterMemory(job = 5, running = true, name = "a.gcode")
        val next = PrinterMemory(job = 6, running = true, name = "b.gcode")
        assertEquals("a.gcode", PrinterRule.fileFor(Event.FINISHED, old, old.copy(running = false), at(FINISHED)))
        assertEquals("a.gcode", PrinterRule.fileFor(Event.OVER_AND_NEXT, old, next, at(PRINTING, 6)))
        assertEquals("b.gcode", PrinterRule.fileFor(Event.PAUSED, old, next, at(PAUSED, 6)))
        // That print was over long ago; this is another one.
        assertNull(PrinterRule.fileFor(Event.FINISHED, old.copy(running = false), old, at(FINISHED)))
        assertNull(PrinterRule.fileFor(Event.PAUSED, old, next.copy(name = ""), at(PAUSED, 6)))
        // A new job forgets the old name.
        assertNull(PrinterRule.step(old, at(PRINTING, 6)).next.name)
        assertEquals("a.gcode", PrinterRule.step(old, at(PRINTING, 5)).next.name)
    }
}

class AlertTextTest {
    @Test fun readsTheStatus() {
        val text = """{"job":{"id":420,"progress":42.7,"time_remaining":520},"printer":{"state":"PRINTING","temp_bed":60.0}}"""
        assertEquals(PrinterStatus(PRINTING, 420, 42), PrinterStatus.parse(text))
        assertEquals(PrinterStatus(FINISHED), PrinterStatus.parse("""{"printer":{"state":"FINISHED"}}"""))
        assertEquals(PrinterStatus(UNKNOWN), PrinterStatus.parse("""{"printer":{"state":"DANCING"}}"""))
        assertEquals(PrinterStatus(IDLE), PrinterStatus.parse("""{"job":{"id":"x","progress":1e999},"printer":{"state":"IDLE"}}""".replace("1e999", "900")))
        assertEquals(PrinterStatus(IDLE), PrinterStatus.parse("""{"job":[1],"printer":{"state":"IDLE"}}"""))
    }

    @Test fun refusesWhatIsNotAStatus() {
        for (bad in listOf("", "null", "[]", "<html></html>", "{", "{}", """{"printer":7}""", """{"printer":{"state":7}}""", """{"printer":"IDLE"}""", "\u0000")) {
            assertNull(bad, PrinterStatus.parse(bad))
        }
        assertNull(PrinterStatus.parse("{\"a\":" + "[".repeat(30_000)))
    }

    @Test fun fileNamesAreMadeHarmless() {
        fun name(n: String) = PrinterStatus.fileName(org.json.JSONObject().put("file", org.json.JSONObject().put("display_name", n)).toString())
        assertEquals("benchy.gcode", name("benchy.gcode"))
        assertEquals("a b", name("  a\n\t  b\u0000 "))
        assertEquals("gpj.exe", name("‮gpj​.exe⁩"))
        assertEquals("", name("\uD800\u0007"))
        val long = name("😀".repeat(5000))
        assertEquals(DeviceText.MAX, long.codePointCount(0, long.length))
        assertTrue(long.endsWith("…"))
        assertEquals("SHORT~1.GCO", PrinterStatus.fileName("""{"file":{"name":"SHORT~1.GCO"}}"""))
        assertEquals("", PrinterStatus.fileName("""{"serial_print":true}"""))
        assertEquals("", PrinterStatus.fileName("nonsense"))
    }

    @Test fun statesAreKeptPerAddress() {
        val state = AlertState(
            "http://192.0.2.1:80", Outage(2, true, NetKind.HOME), PrinterMemory(5, true, null, ATTENTION, "a.gcode"),
            LastCheck(123L, Life.ANSWERS, true, LastCheck.Printer.OK, PrinterStatus(ATTENTION, 5, 42)), "abc", true,
        )
        assertEquals(state, AlertState.decode(state.encode(), "http://192.0.2.1/other/path"))
        assertTrue(AlertState.isFor(state.encode(), "http://192.0.2.1/x"))
        for (moved in listOf("https://192.0.2.1/", "http://192.0.2.1:81/", "http://192.0.2.2/")) {
            assertEquals(AlertState(Address.origin(moved)!!), AlertState.decode(state.encode(), moved))
            assertFalse(AlertState.isFor(state.encode(), moved))
        }
        for (bad in listOf(null, "", "{", "[]", """{"origin":5}""")) assertEquals(AlertState("http://192.0.2.1:80"), AlertState.decode(bad, "http://192.0.2.1/"))
        val odd = """{"origin":"http://192.0.2.1:80","outage":7,"printer":{"job":"x","end":"NO"},"last":{"life":3}}"""
        assertEquals(PrinterMemory(), AlertState.decode(odd, "http://192.0.2.1/").printer)
    }
}
