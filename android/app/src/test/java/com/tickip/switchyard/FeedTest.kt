package com.tickip.switchyard

import com.tickip.switchyard.FeedRule.Effect
import org.json.JSONArray
import org.json.JSONObject
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.util.concurrent.Callable
import java.util.concurrent.Executors

/** A site's own alerts from the request to what is on the screen, against a fake site on this computer. */
class FeedTest {
    private val goodKey = "k3y-of-the-site"

    /** What the fake site answers with now; null hangs up. */
    @Volatile private var answer: String? = null
    @Volatile private var serverKey = goodKey
    private val site = Fake { path, headers ->
        when {
            path != "/alerts" -> httpCode(404)
            headers["x-alerts-key"] != serverKey -> httpCode(401)
            else -> answer.orEmpty()
        }
    }
    @After fun close() = site.socket.close()

    private val probe = SiteProbe("Test", { null }, 2000, 10_000)
    private fun ask(key: String = goodKey, path: String = "alerts") = probe.feed(site.url + path, key)

    /** The phone: what it remembers, and what is on its screen. */
    private var memory = FeedMemory()
    private val shown = sortedMapOf<String, String>()
    private var minute = 0L

    private fun name(id: String) = "item $id"

    /** A check, [after] minutes later; returns what made a sound, or changed without one ("quiet ..."). */
    private fun check(after: Long = 15, got: FeedAnswer? = ask()): List<String> {
        minute += after
        val step = FeedRule.step(memory, got, minute * 60_000)
        // Saved and loaded each time, as an update of the app or a restart of the phone would.
        memory = AlertState.decode(AlertState("http://192.0.2.1:80", feed = step.next).encode(), "http://192.0.2.1/").feed!!
        assertEquals(step.next, memory)
        return step.effects.mapNotNull { e ->
            fun put(id: String, text: String, quiet: Boolean) = (if (quiet) "quiet " else "") + id.also { shown[id] = text }
            when (e) {
                is Effect.ShowItem -> put(name(e.item.id), "${e.item.title}/${e.item.body}", e.quiet)
                is Effect.HideItem -> null.also { shown.remove(name(e.id)) }
                is Effect.ShowMore -> put("more", "${e.count}", e.quiet)
                Effect.HideMore -> null.also { shown.remove("more") }
                is Effect.ShowDaily -> put("daily", "${e.daily.title}/${e.daily.body}", true)
                Effect.ShowStale -> put("stale", "", false)
                Effect.HideStale -> null.also { shown.remove("stale") }
            }
        }
    }

    private fun swipe(id: String?) {
        shown.remove(id?.let { name(it) } ?: "more")
        memory = memory.dismiss(id)
    }

    private fun item(id: String, level: String = "needs", title: String = "T", body: String = "B", url: String? = null) =
        JSONObject().put("id", id).put("level", level).put("title", title).put("body", body).put("url", url ?: JSONObject.NULL).put("since", JSONObject.NULL)

    private fun says(vararg items: JSONObject, unread: List<String>? = emptyList(), daily: JSONObject? = null, level: String = "needs") {
        val o = JSONObject().put("format", 1).put("checked_at", "2030-05-01T07:30:00Z").put("level", level)
            .put("items", JSONArray(items.toList())).put("daily", daily ?: JSONObject.NULL)
        if (unread != null) o.put("unread", JSONArray(unread))
        answer = httpOk(o.toString())
    }

    private val none = emptyList<String>()

    // ── the request ──────────────────────────────────────────────────

    @Test fun sendsTheKeyAndNothingElse() {
        says()
        assertTrue(ask(path = "alerts#part") is FeedAnswer.Reading)
        val (path, headers) = site.requests.single()
        assertEquals("/alerts", path)
        assertEquals(goodKey, headers["x-alerts-key"])
        assertFalse("cookie" in headers || "authorization" in headers)
    }

    @Test fun otherAnswers() {
        assertEquals(FeedAnswer.KeyRefused, ask(key = "wrong"))
        assertEquals(FeedAnswer.NotSetUp, ask(path = "nothing"))
        for ((text, want) in listOf(httpCode(503) to FeedAnswer.NoReading, httpCode(500) to FeedAnswer.NotFeed, httpCode(204) to FeedAnswer.NotFeed, "" to null)) {
            answer = text
            assertEquals(text, want, ask())
        }
        // A redirect would take the key elsewhere.
        val other = Fake { _, _ -> httpOk("{}") }
        answer = httpCode(302, "Location: ${other.url}")
        assertEquals(FeedAnswer.NotFeed, ask())
        assertTrue(other.requests.isEmpty())
        other.socket.close()
        site.socket.close()
        assertNull(ask())
        // Android refuses a header with a line break; nothing is sent, and nothing escapes.
        assertNull(probe.feed(site.url, "a\nb"))
    }

    @Test fun oneSlowSiteDoesNotHoldUpTheRest() {
        says()
        val slow = Fake { _, _ -> Thread.sleep(6000); "" }
        val found = SiteProbe("Test", { null }, 20_000, 800).feeds(mapOf("slow" to (slow.url to "k"), "ok" to (site.url + "alerts" to goodKey)))
        assertNull(found["slow"])
        assertTrue(found["ok"] is FeedAnswer.Reading)
        slow.socket.close()
    }

    // ── reading ──────────────────────────────────────────────────────

    @Test fun readsAnAnswer() {
        val text = """{"format":1,"checked_at":"2030-05-01T09:30:00+02:00","level":"watch","unread":["a"],"extra":{"x":1},
            "items":[{"id":"a.b","level":"needs","title":"T","body":"B","url":"/x","since":null,"new":1},{"id":"c","level":"weird"}],
            "daily":{"id":"d","title":"DT","body":"DB"}}"""
        assertEquals(
            Feed(1903851000000L, Feed.Level.WATCH, setOf("a"),
                listOf(Feed.Item("a.b", true, "T", "B", "/x"), Feed.Item("c", false, "c", "", null)), Feed.Daily("d", "DT", "DB")),
            (Feed.read(text) as FeedAnswer.Reading).feed,
        )
        val least = (Feed.read("""{"format":1,"level":"ok","items":[]}""") as FeedAnswer.Reading).feed
        assertEquals(Feed(null, Feed.Level.OK, emptySet(), emptyList(), null), least)
        assertNull((Feed.read("""{"format":1,"checked_at":"yesterday","level":"ok","items":[],"unread":null}""") as FeedAnswer.Reading).feed.checkedAt)
    }

    @Test fun anythingElseIsNotOne() {
        val bad = listOf(
            "", "<html></html>", "[]", "{", "null", "{}", """{"level":"ok","items":[]}""", """{"format":"1","level":"ok","items":[]}""",
            """{"format":0,"level":"ok","items":[]}""", """{"format":1,"items":[]}""", """{"format":1,"level":"ok"}""", """{"format":1,"level":"ok","items":{}}""",
            """{"format":1,"level":"fine","items":[]}""", """{"format":1,"level":"ok","items":[],"unread":"all"}""", """{"format":1,"level":"ok","items":[],"unread":[1]}""",
            // An entry that can't be told apart from a known problem.
            """{"format":1,"level":"ok","items":[{"title":"x"}]}""", """{"format":1,"level":"ok","items":[7]}""", """{"format":1,"level":"ok","items":[{"id":""}]}""",
            "{\"format\":1,\"level\":\"ok\",\"items\":" + "[".repeat(30_000),
        )
        for (text in bad) assertEquals(text.take(80), FeedAnswer.NotFeed, Feed.read(text))
        assertEquals(FeedAnswer.Newer, Feed.read("""{"format":2,"whatever":true}"""))
        // None of it touches what is known.
        says(item("a.x"))
        check()
        val before = memory
        for (text in bad + """{"format":2}""") {
            answer = httpOk(text)
            assertEquals(none, check())
        }
        answer = httpOk(" ".repeat(70_000) + "{}")
        assertEquals(FeedAnswer.NotFeed, ask())
        assertEquals(before, memory)
    }

    @Test fun textAndIdsAreCutAndCleaned() {
        says(item("a." + "x".repeat(5000), title = "‮evil\n" + "t".repeat(500), body = "b".repeat(5000), url = "/" + "u".repeat(5000)),
            item("a." + "x".repeat(4999) + "y"), daily = JSONObject().put("id", "d").put("title", "\u0000").put("body", "x".repeat(900)))
        val feed = (ask() as FeedAnswer.Reading).feed
        val item = feed.items[0]
        assertTrue(item.title.startsWith("evil t"))
        assertEquals(DeviceText.MAX, item.title.length)
        assertEquals(Feed.MAX_BODY, item.body.length)
        assertNull(item.url)
        assertTrue(item.id.length < 200 && item.id.startsWith("a."))
        assertEquals(2, feed.items.map { it.id }.toSet().size)
        assertEquals(Feed.MAX_BODY, feed.daily!!.body.length)
    }

    // ── problems ─────────────────────────────────────────────────────

    @Test fun alertsOncePerProblem() {
        says(item("a.x"), item("a.w", "watch"), item("a.o", "ok"), item("a.odd", "panic"))
        assertEquals(listOf("item a.x"), check())
        assertEquals(none, check())
        // Another one, and one that got worse.
        says(item("a.x"), item("b.y"), item("a.w", "needs"))
        assertEquals(listOf("item b.y", "item a.w"), check())
        // Getting less bad isn't being solved.
        says(item("a.x", "watch"), item("b.y"), item("a.w"))
        assertEquals(none, check())
        assertEquals(none, check())
        says(item("a.x"), item("b.y"), item("a.w"))
        assertEquals(none, check())
        assertEquals(3, shown.size)
    }

    @Test fun aChangedTextIsRefreshedQuietly() {
        says(item("a.x", body = "1"))
        check()
        says(item("a.x", body = "2"))
        assertEquals(listOf("quiet item a.x"), check())
        assertEquals("T/2", shown["item a.x"])
        swipe("a.x")
        says(item("a.x", body = "3", title = "New"))
        assertEquals(none, check())
        assertTrue(shown.isEmpty())
        // A new page to open is no news.
        says(item("a.x", body = "3", title = "New", url = "/other"))
        assertEquals(none, check())
        assertEquals("/other", memory.item("a.x")!!.url)
    }

    @Test fun goneForOneCheckIsNotSolved() {
        says(item("a.x"))
        check()
        says()
        assertEquals(none, check())
        assertEquals(setOf("item a.x"), shown.keys)
        says(item("a.x"))
        assertEquals(none, check())
        // The count starts anew.
        says()
        check()
        assertEquals(setOf("item a.x"), shown.keys)
        check()
        assertTrue(shown.isEmpty())
        assertTrue(memory.items.isEmpty())
    }

    @Test fun solvedAndBackAlertsAgain() {
        for (swiped in listOf(false, true)) {
            says(item("a.x"))
            assertEquals(listOf("item a.x"), check())
            if (swiped) swipe("a.x")
            says()
            check()
            check()
            assertTrue(shown.isEmpty())
        }
        says(item("a.x"))
        assertEquals(listOf("item a.x"), check())
    }

    @Test fun anAreaThatCannotBeReadSolvesNothing() {
        says(item("a.x"), item("b.y"), item("whole"))
        check()
        says(unread = listOf("a", "whole"))
        repeat(12) { assertEquals(none, check()) }
        assertEquals(setOf("item a.x", "item whole"), shown.keys)
        // One readable answer in between is not two in a row.
        says()
        check()
        says(unread = listOf("a"))
        check()
        says()
        check()
        assertEquals(setOf("item a.x"), shown.keys)
        check()
        assertTrue(shown.isEmpty())
        // The field may be missing.
        says(item("a.x"), unread = null)
        assertEquals(listOf("item a.x"), check())
    }

    @Test fun anythingButAnAnswerChangesNoProblem() {
        says(item("a.x"))
        check()
        says()
        check()
        val good = answer
        for (other in listOf(httpCode(503), httpCode(500), "", httpOk("<html>"))) {
            answer = other
            check()
            assertEquals(setOf("item a.x"), shown.keys)
        }
        check(got = FeedAnswer.KeyRefused)
        check(got = null)
        answer = good
        check()
        assertTrue(shown.isEmpty())
    }

    @Test fun fiveOfTheirOwnAndTheRestTogether() {
        says(*(1..8).map { item("a.$it") }.toTypedArray())
        assertEquals((1..5).map { "item a.$it" } + "more", check())
        assertEquals("3", shown["more"])
        assertEquals(none, check())
        // One of the rest is solved: fewer, without a sound.
        says(*(1..7).map { item("a.$it") }.toTypedArray())
        check()
        assertEquals(listOf("quiet more"), check())
        assertEquals("2", shown["more"])
        // Swiping one away makes room for a new one; those counted already stay counted.
        swipe("a.1")
        says(*(1..7).map { item("a.$it") }.toTypedArray(), item("b.1"), item("b.2"))
        assertEquals(listOf("item b.1", "more"), check())
        assertEquals("3", shown["more"])
        // Swiped away together: they stay away, and only news counts.
        swipe(null)
        assertEquals(none, check())
        says(*(1..7).map { item("a.$it", body = "changed") }.toTypedArray(), item("b.1"), item("b.2"), item("b.3"))
        assertEquals(listOf("quiet item a.2", "quiet item a.3", "quiet item a.4", "quiet item a.5", "more"), check())
        assertEquals("1", shown["more"])
        says()
        check()
        check()
        assertTrue(shown.isEmpty())
        assertEquals(FeedMemory(), memory)
    }

    @Test fun aThousandProblemsAtOnce() {
        val all = (1..1000).joinToString(",") { """{"id":"a.$it","level":"needs","title":"T$it"}""" }
        answer = httpOk("""{"format":1,"level":"needs","items":[$all]}""")
        assertEquals((1..5).map { "item a.$it" } + "more", check())
        assertEquals("995", shown["more"])
        assertEquals(6, shown.size)
        assertEquals(FeedRule.MAX_STORED, memory.items.size)
        repeat(3) { assertEquals(none, check()) }
        swipe(null)
        repeat(3) { assertEquals(none, check()) }
        assertFalse("more" in shown)
        // Ids as long as they get still make for a small file.
        says(*(1..60).map { item("a.$it" + "x".repeat(400)) }.toTypedArray())
        repeat(2) { check() }
        assertTrue(AlertState("o", feed = memory).encode().length < 60_000)
        says()
        repeat(2) { check() }
        assertTrue(shown.isEmpty())
    }

    @Test fun twoChecksAtOnce() {
        says(item("a.x"), daily = JSONObject().put("id", "d").put("title", "D").put("body", ""))
        val pool = Executors.newFixedThreadPool(2)
        val both = (1..2).map { pool.submit(Callable { ask() }) }.map { it.get() }
        pool.shutdown()
        // The app draws its conclusions one at a time, each from what the one before saved.
        assertEquals(listOf("item a.x", "quiet daily"), check(0, both[0]))
        assertEquals(none, check(0, both[1]))
    }

    // ── the rest ─────────────────────────────────────────────────────

    @Test fun theDailyMessageComesOnce() {
        fun daily(id: String) = JSONObject().put("id", id).put("title", id).put("body", "B")
        says(daily = daily("mon"))
        assertEquals(listOf("quiet daily"), check())
        assertEquals(none, check())
        says()
        assertEquals(none, check())
        assertEquals("mon/B", shown["daily"])
        says(daily = daily("tue"))
        assertEquals(listOf("quiet daily"), check())
        assertEquals("tue/B", shown["daily"])
        says(daily = daily("mon"))
        assertEquals(none, check())
        // One without an id can't be told apart from yesterday's.
        says(daily = JSONObject().put("title", "x"))
        assertEquals(none, check())
    }

    @Test fun anHourWithoutAFreshReading() {
        answer = httpCode(503)
        assertEquals(listOf(none, none), listOf(check(), check()))
        // A failed request in between neither counts nor starts it anew.
        answer = ""
        assertEquals(none, check())
        answer = httpCode(503)
        assertEquals(none, check())
        assertEquals(listOf("stale"), check())
        assertEquals(none, check())
        says()
        assertEquals(none, check())
        assertTrue(shown.isEmpty())
        // From the start again.
        answer = httpCode(503)
        assertEquals(List(4) { none } + listOf(listOf("stale")), List(5) { check() })
    }

    @Test fun aReadingOrAnotherAnswerEndsTheHour() {
        answer = httpCode(503)
        repeat(4) { assertEquals(none, check()) }
        says()
        check()
        answer = httpCode(503)
        repeat(4) { assertEquals(none, check()) }
        check(got = FeedAnswer.KeyRefused)
        repeat(4) { assertEquals(none, check()) }
        // Twice, hours apart, with the phone away in between, isn't an hour of it.
        memory = FeedMemory()
        assertEquals(none, check())
        assertEquals(none, check(600))
        assertEquals(listOf("stale"), check())
        // A clock that was put back.
        memory = FeedMemory(staleSince = Long.MAX_VALUE, staleCount = 5)
        assertEquals(none, check())
    }

    @Test fun aKeyReplacedOnTheServer() {
        says(item("a.x"))
        check()
        serverKey = "new"
        assertEquals(FeedCheck.Result.KEY_REFUSED, FeedCheck.of(ask()).result)
        assertEquals(none, check())
        memory = memory.copy(told = FeedCheck.Result.KEY_REFUSED)
        repeat(3) { check() }
        // Told once, and tried each time.
        assertEquals(FeedCheck.Result.KEY_REFUSED, memory.told)
        val tried = site.requests.size
        check()
        assertEquals(tried + 1, site.requests.size)
        assertEquals(setOf("item a.x"), shown.keys)
        // Right again: it works at once, and the next time it breaks is news.
        serverKey = goodKey
        says(item("a.x"), item("a.y"))
        assertEquals(listOf("item a.y"), check())
        assertNull(memory.told)
    }

    @Test fun whatTheSettingsShow() {
        says(item("a.x"), item("a.y"), item("a.z", "watch"))
        assertEquals(FeedCheck(FeedCheck.Result.READING, Feed.Level.NEEDS, 2, 1903851000000L), FeedCheck.of(ask()))
        assertEquals(FeedCheck.Result.entries.toSet(), listOf(
            ask(), FeedAnswer.NoReading, FeedAnswer.KeyRefused, FeedAnswer.NotSetUp, FeedAnswer.NoKey, FeedAnswer.Newer, FeedAnswer.NotFeed, null,
        ).map { FeedCheck.of(it).result }.toSet())
        val state = AlertState("http://192.0.2.1:80", last = LastCheck(5, Life.ANSWERS, true, feed = FeedCheck.of(ask())))
        assertEquals(state, AlertState.decode(state.encode(), "http://192.0.2.1/"))
    }

    // ── addresses and keys ───────────────────────────────────────────

    @Test fun onlyPagesOfTheSiteItself() {
        fun to(raw: String?, at: String = "http://192.0.2.1:8080/app/start?x=1#y") = FeedUrl.resolve(raw, at)
        assertEquals("http://192.0.2.1:8080/x?y=1#z", to("/x?y=1#z"))
        assertEquals("http://192.0.2.1:8080/app/x", to("x"))
        assertEquals("http://192.0.2.1:8080/app/start?q", to("?q"))
        assertEquals("http://192.0.2.1:8080/app/start?x=1#part", to("#part"))
        assertEquals("http://192.0.2.1:8080/z", to("http://192.0.2.1:8080/z"))
        assertEquals("http://192.0.2.1/#a", to("HTTP://192.0.2.1:80/#a".lowercase().replace(":80", ""), "http://192.0.2.1/"))
        assertEquals("http://192.0.2.1:8080/app/@evil.example", to("@evil.example"))
        val hostile = listOf(
            null, "", " ", "//evil.example/x", "//192.0.2.1:8080/x", "///evil.example", "http://evil.example/", "http://192.0.2.1/", "http://192.0.2.1:8081/",
            "https://192.0.2.1:8080/", "javascript:alert(1)", "JaVaScRiPt:alert(1)", "data:text/html,x", "file:///etc/hosts", "content://x", "intent://x#Intent;end",
            "http://192.0.2.1:8080@evil.example/", "http://user:pw@192.0.2.1:8080/", "http://192.0.2.1:8080.evil.example/", "http:/evil.example", "http:evil.example",
            "/\\evil.example", "\\\\evil.example", "\\evil", "http:\\\\evil.example", "http://evil.example\\@192.0.2.1:8080/", "http://192.0.2.1:8080\\@evil.example/",
            "/\t/evil.example", "/\n/evil.example", "java\nscript:alert(1)", " javascript:alert(1)", "/a b", "blob:http://192.0.2.1:8080/x", "/" + "x".repeat(FeedUrl.MAX),
        )
        for (raw in hostile) assertNull("$raw", to(raw))
        assertNull(to("/x", "broken"))
    }

    @Test fun keysAreTidiedOrRefused() {
        assertEquals("abc-123", FeedKey.clean("  abc-123\r\n"))
        assertEquals("abc123", FeedKey.clean(" abc\n123​﻿"))
        for (bad in listOf("", "  \n", "schlüssel", "a😀", "x".repeat(501))) assertNull(bad, FeedKey.clean(bad))
    }
}
