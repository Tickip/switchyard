package com.tickip.switchyard

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class NoteRulesTest {
    private val chat = Site("a", "Chat", "https://chat.example.com/", notes = NotePermission.ALLOWED, background = true)

    // ── permission ───────────────────────────────────────────────────

    @Test fun anAnswerStaysWithTheOrigin() {
        fun after(site: Site) = NotePermission.afterChange(listOf(chat), listOf(site)).single().notes
        assertEquals(NotePermission.ALLOWED, after(chat.copy(name = "X", url = "https://chat.example.com/room")))
        for (url in listOf("http://chat.example.com/", "https://chat.example.com:8443/", "https://example.com/")) {
            assertEquals(url, NotePermission.ASK, after(chat.copy(url = url)))
            assertEquals(url, NotePermission.ASK, NotePermission.afterChange(listOf(chat.copy(notes = NotePermission.BLOCKED)), listOf(chat.copy(url = url))).single().notes)
        }
        // A site that is being added keeps what was chosen for it.
        assertEquals(NotePermission.ALLOWED, after(chat.copy(id = "new", url = "https://example.com/")))
    }

    @Test fun thePageHearsWhatReallyHappens() {
        assertEquals("granted", NotePermission.forPage(NotePermission.ALLOWED, androidShows = true).js)
        assertEquals("denied", NotePermission.forPage(NotePermission.ALLOWED, androidShows = false).js)
        assertEquals("default", NotePermission.forPage(NotePermission.ASK, androidShows = false).js)
        assertEquals("denied", NotePermission.forPage(NotePermission.BLOCKED, androidShows = true).js)
    }

    @Test fun unknownAnswersMeanAsk() {
        for (odd in listOf(null, "", "granted", 1, true)) assertEquals(NotePermission.ASK, NotePermission.read(odd))
    }

    @Test fun askingOncePerPageAndNotOverAndOver() {
        val asking = NoteAsking()
        asking.newPage()
        assertTrue(asking.mayAsk(0)) // Right after loading, without a touch.
        asking.asked(0)
        assertFalse(asking.mayAsk(5))
        // A page that loads itself again gets no new box until it is touched.
        asking.newPage()
        assertFalse(asking.mayAsk(0))
        assertTrue(asking.mayAsk(1))
        asking.asked(1)
        assertFalse(asking.mayAsk(2))
    }

    // ── what pages send ──────────────────────────────────────────────

    private fun show(fields: String) = NoteMessage.read("""{"do":"show","id":1,$fields}""") as NoteMessage.Show

    @Test fun readsWhatTheScriptSends() {
        assertEquals(NoteMessage.Hello, NoteMessage.read("""{"do":"hello"}"""))
        assertEquals(NoteMessage.Ask, NoteMessage.read("""{"do":"ask"}"""))
        assertEquals(NoteMessage.Close(4), NoteMessage.read("""{"do":"close","id":4}"""))
        assertEquals(
            NoteMessage.Show(1, "New message", "From A", "room", silent = true, renotify = false),
            show(""""title":"New message","body":"From A","tag":"room","silent":true,"renotify":false"""),
        )
        assertEquals(NoteMessage.Show(1, "", "", null, silent = false, renotify = false), show(""""tag":"""""))
    }

    @Test fun ignoresTheRest() {
        val bad = listOf(
            null, "", "x", "[]", "{}", """{"do":"open"}""", """{"do":"show"}""", """{"do":"show","id":"1"}""", """{"do":"close"}""", """{"do":"close","id":99999999999}""",
            "[".repeat(16_000), """{"do":"ask","x":"${"x".repeat(NoteMessage.MAX_LENGTH)}"}""",
        )
        for (text in bad) assertNull(text?.take(40), NoteMessage.read(text))
        assertEquals("", show(""""title":7,"body":{},"tag":[]""").title)
    }

    @Test fun textIsCleanedAndCut() {
        val note = show(""""title":"a‮b\n\n  c${"x".repeat(200)}","body":"${"y".repeat(1000)}"""")
        assertTrue(note.title.startsWith("ab c"))
        assertEquals(DeviceText.MAX, note.title.length)
        assertEquals(Feed.MAX_BODY, note.body.length)
    }

    @Test fun longTagsStayApart() {
        val a = show(""""tag":"${"t".repeat(400)}a"""").tag!!
        val b = show(""""tag":"${"t".repeat(400)}b"""").tag!!
        assertNotEquals(a, b)
        assertTrue(a.length < 200)
    }

    // ── how many ─────────────────────────────────────────────────────

    @Test fun theOldestMakesRoom() {
        val shelf = NoteShelf(listOf("old"))
        for (i in 1 until NoteShelf.MAX_SHOWING) assertEquals(emptyList<String>(), shelf.add("$i", 0))
        assertEquals(listOf("old"), shelf.add("x", 0))
        // Shown anew, it is the newest; and one that is gone leaves room.
        assertEquals(emptyList<String>(), shelf.add("1", 0))
        assertEquals(listOf("2"), shelf.add("y", 0))
        shelf.remove("3")
        assertEquals(emptyList<String>(), shelf.add("z", 0))
    }

    @Test fun aFloodIsCutOff() {
        val shelf = NoteShelf()
        repeat(NoteShelf.MAX_A_MINUTE) { assertEquals(emptyList<String>(), shelf.add("same", it * 100L)) }
        assertNull(shelf.add("same", 59_999))
        assertEquals(emptyList<String>(), shelf.add("same", 60_000))
        assertNull(shelf.add("same", 60_001))
    }

    // ── what keeps running ───────────────────────────────────────────

    @Test fun whoRuns() {
        fun runs(app: Boolean, shown: Boolean = false, notes: Boolean = false, background: Boolean = false, service: Boolean = false) =
            RunRule.runs(app, shown, notes, background, service)
        assertTrue(runs(app = true, shown = true))
        assertFalse(runs(app = true))
        assertTrue(runs(app = true, notes = true))
        assertTrue(runs(app = true, background = true))
        // Off the screen, only with the switch and while Android allows it.
        assertFalse(runs(app = false, shown = true, notes = true, service = true))
        assertFalse(runs(app = false, shown = true, background = true))
        assertTrue(runs(app = false, background = true, service = true))
    }

    @Test fun backgroundSitesStayLoaded() {
        val recent = RecentSites(2) { it == "bg" }
        assertEquals(emptyList<String>(), recent.use("bg"))
        assertEquals(emptyList<String>(), recent.use("a"))
        assertEquals(emptyList<String>(), recent.use("b"))
        assertEquals(listOf("a"), recent.use("c"))
        assertEquals(listOf("b"), recent.trimTo(1))
        assertEquals(listOf("c", "bg"), recent.all)
    }
}
