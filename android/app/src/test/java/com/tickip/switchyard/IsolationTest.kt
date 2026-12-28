package com.tickip.switchyard

import com.tickip.switchyard.LinkGate.Decision
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class IsolationTest {
    private val a = Site("a", "Router", "http://192.0.2.10/")
    private val b = Site("b", "Camera", "http://192.0.2.10:8080/")
    private val c = Site("c", "Camera list", "http://192.0.2.10:8080/list")
    private var n = 0

    private fun save(before: List<Site>, after: List<Site>) = SiteStorage.assign(before, after) { "t${++n}" }
    private fun first(vararg sites: Site) = save(emptyList(), sites.toList())
    private fun List<Site>.names() = map { it.storage }

    @Test fun resetWriteNeverRotatesWithoutDurableProtection() {
        val operations = mutableListOf<String>()
        val result = ResetWrite.persist(
            protect = { operations += "protect"; false },
            rotate = { operations += "rotate"; true },
            rollback = { operations += "rollback"; true },
            unprotect = { operations += "unprotect"; true },
        )
        assertEquals(ResetWrite.Result.FAILED, result)
        assertEquals(listOf("protect"), operations)
    }

    @Test fun rotationFailureRestoresMemoryAndDiskBeforeReleasingProtection() {
        var profile = "old"
        var protected = false
        val result = ResetWrite.persist(
            protect = { protected = true; true },
            // Emulate SharedPreferences.commit: memory changes despite failure.
            rotate = { profile = "new"; false },
            rollback = { assertTrue(protected); profile = "old"; true },
            unprotect = { assertEquals("old", profile); protected = false; true },
        )
        assertEquals(ResetWrite.Result.FAILED, result)
        assertEquals("old", profile)
        assertFalse(protected)
    }

    @Test fun uncertainRollbackRetainsProtectionAndDoesNotAuthorizeCleanup() {
        var protected = false
        val result = ResetWrite.persist(
            protect = { protected = true; true },
            rotate = { throw IllegalStateException("write failed") },
            rollback = { false },
            unprotect = { protected = false; true },
        )
        assertEquals(ResetWrite.Result.UNCERTAIN, result)
        assertTrue(protected)
    }

    @Test fun successfulRotationButUncertainGuardReleaseIsNotFullSuccess() {
        val result = ResetWrite.persist(
            protect = { true }, rotate = { true },
            rollback = { error("must not roll back a committed rotation") },
            unprotect = { throw IllegalStateException("write failed") },
        )
        assertEquals(ResetWrite.Result.ROTATED_PROTECTED, result)
        assertEquals(ResetWrite.Result.ROTATED, ResetWrite.persist({ true }, { true }, { false }, { true }))
    }

    @Test fun fileChooserKeepsOwnerAndRefusesOverlappingRequests() {
        val gate = FileChooserGate<Any, String>()
        val owner = Any()
        val unrelated = Any()
        val received = mutableListOf<String?>()
        assertTrue(gate.begin(owner, { true }) { received += it })
        assertTrue(gate.owns(owner))
        assertFalse(gate.owns(unrelated))
        gate.cancel(unrelated)
        assertTrue(gate.awaitingResult)
        assertFalse(gate.begin(unrelated, { true }) { throw AssertionError("must not replace original chooser") })
        gate.complete { "picked" }
        assertEquals(listOf("picked"), received)
        assertFalse(gate.awaitingResult)
        assertFalse(gate.owns(owner))
    }

    @Test fun invalidatedChooserKeepsTombstoneUntilDelayedResult() {
        val gate = FileChooserGate<Any, String>()
        val old = Any()
        val new = Any()
        val received = mutableListOf<String?>()
        assertTrue(gate.begin(old, { true }) { received += it })
        gate.cancel(old)
        assertEquals(listOf<String?>(null), received)
        assertTrue(gate.awaitingResult)
        assertFalse(gate.owns(old)) // The stale result tombstone holds no WebView owner.
        assertFalse(gate.begin(new, { true }) { throw AssertionError("must not receive old result") })
        gate.complete { throw AssertionError("must not read stale intent") }
        assertFalse(gate.awaitingResult)
        assertTrue(gate.begin(new, { true }) { received += it })
        gate.complete { "new pick" }
        assertEquals(listOf(null, "new pick"), received)
    }

    @Test fun fileChooserChecksCurrentRevisionBeforeReadingResult() {
        val gate = FileChooserGate<Any, String>()
        var current = true
        val received = mutableListOf<String?>()
        assertTrue(gate.begin(Any(), { current }) { received += it })
        current = false
        gate.complete { throw AssertionError("must not read superseded profile result") }
        assertEquals(listOf<String?>(null), received)
    }

    @Test fun documentChangeOrNoticeDiscardsDelayedChooserWithoutReadingResult() {
        for (notice in listOf(false, true)) {
            val gate = FileChooserGate<Any, String>()
            val owner = Any()
            var problem = false
            var document = 1L
            val expected = document
            val received = mutableListOf<String?>()
            assertTrue(gate.begin(owner, { !problem && document == expected }) { received += it })
            if (notice) {
                problem = true
                gate.cancel(owner)
                problem = false // Recovery must not revive a cancelled chooser.
            } else document++
            gate.complete { throw AssertionError("must not read a stale document's result") }
            assertEquals(listOf<String?>(null), received)
            assertFalse(gate.awaitingResult)
        }
    }

    @Test fun chooserRecreationCancellationAndLaunchFailure() {
        val gate = FileChooserGate<Any, String>(awaiting = true)
        val owner = Any()
        val received = mutableListOf<String?>()
        assertFalse(gate.begin(owner, { true }) { received += it })
        gate.complete { throw AssertionError("old activity callback is gone") }
        assertTrue(gate.begin(owner, { true }) { received += it })
        gate.launchFailed()
        assertTrue(received.isEmpty())
        assertFalse(gate.awaitingResult)
        assertTrue(gate.begin(owner, { true }) { received += it })
        gate.complete { null }
        assertEquals(listOf<String?>(null), received)
    }

    // ── storage ──────────────────────────────────────────────────────

    @Test fun oneStoragePerOrigin() {
        assertEquals(listOf("a", "b", "b"), first(a, b, c).names())
        val variants = first(a, a.copy(id = "s", url = "https://192.0.2.10/"), a.copy(id = "p", url = "http://192.0.2.10:81/"), a.copy(id = "h", url = "http://192.0.2.11/"))
        assertEquals(4, variants.names().toSet().size)
        // The usual port, written out or not, is the same website.
        assertEquals(listOf("a", "a"), first(a, a.copy(id = "x", url = "http://192.0.2.10:80/x")).names())
    }

    @Test fun aListFromAnOlderVersionGetsNamesOnce() {
        val named = save(listOf(a, b, c), listOf(a, b, c))
        assertEquals(listOf("a", "b", "b"), named.names())
        assertEquals(named, save(named, named))
    }

    @Test fun renamingReorderingAndEditingThePathKeepIt() {
        val old = first(a, b, c)
        val new = save(old, listOf(old[2].copy(name = "X"), old[0].copy(url = "http://192.0.2.10/start"), old[1]))
        assertEquals(listOf("b", "a", "b"), new.names())
    }

    @Test fun blankNamesInTheNewListDoNotMatter() {
        val old = first(a, b)
        assertEquals(listOf("a", "b"), save(old, listOf(a, b)).names())
    }

    @Test fun theOtherEntryKeepsTheSharedStorage() {
        val old = first(a, b, c)
        // The entry it was named after is deleted.
        val left = save(old, listOf(old[0], old[2]))
        assertEquals(listOf("a", "b"), left.names())
        // Or moves away: it must not take the name along.
        val moved = save(old, listOf(old[0], old[1].copy(url = "http://192.0.2.10:9000/"), old[2]))
        assertEquals(listOf("a", "b-t1", "b"), moved.names())
    }

    @Test fun movingToAnotherOriginStartsClean() {
        val old = first(a, b)
        val moved = save(old, listOf(old[0].copy(url = "https://192.0.2.10/"), old[1]))
        assertEquals(listOf("a-t1", "b"), moved.names())
        // Moving back doesn't bring the old one back.
        val back = save(moved, listOf(a, moved[1]))
        assertEquals(listOf("a-t2", "b"), back.names())
    }

    @Test fun joiningAListedOriginSharesItsStorage() {
        val old = first(a, b)
        assertEquals(listOf("b", "b"), save(old, listOf(old[0].copy(url = "http://192.0.2.10:8080/x"), old[1])).names())
    }

    @Test fun swappedAddressesGetNeitherOfTheOldOnes() {
        val old = first(a, b)
        val new = save(old, listOf(old[0].copy(url = b.url), old[1].copy(url = a.url))).names()
        assertTrue(new.none { it in setOf("a", "b") })
        assertNotEquals(new[0], new[1])
    }

    @Test fun aDeletedSiteAddedAgainInOneGoStartsClean() {
        val old = first(a)
        assertEquals("z", save(old, listOf(a.copy(id = "z"))).single().storage)
    }

    @Test fun savedPagesStayWithTheirStorageAndAddress() {
        val pages = SavedPages<String>()
        val site = a.copy(storage = "a")
        pages.put(site, "here")
        assertEquals("here", pages.take(site.copy(name = "New name")))
        assertNull(pages.take(site))
        pages.put(site, "here")
        assertNull(pages.take(site.copy(storage = "a-t1")))
        assertNull(pages.take(site)) // Gone for good, not kept for later.
        pages.put(site, "here")
        assertNull(pages.take(site.copy(url = "http://192.0.2.10/other")))
        pages.put(site, "here")
        pages.keepOnly(listOf(b))
        assertNull(pages.take(site))
    }

    @Test fun memoryPressureCanForgetOptionalHistoryWithoutChangingStorageIdentity() {
        val pages = SavedPages<String>()
        val site = a.copy(storage = "a")
        val other = b.copy(storage = "b")
        pages.put(site, "history a")
        pages.put(other, "history b")
        pages.clear()
        assertNull(pages.take(site))
        assertNull(pages.take(other))
        assertEquals(listOf(site, other), SiteStorage.assign(listOf(site, other), listOf(site, other)) {
            error("Memory trim must not allocate a replacement profile")
        })
    }

    @Test fun clearingOneProfileKeepsEntriesAndOtherOriginsIntact() {
        val old = first(
            a.copy(alertDown = true, notes = NotePermission.ALLOWED, httpAccepted = true),
            b.copy(background = true),
            c.copy(alertFeed = true, feedUrl = "http://192.0.2.10:8080/feed"),
        )
        val confirmed = SiteStorage.resetGroup(old, b.id)!!
        assertEquals(listOf(b.id, c.id), confirmed.map { it.id })
        val reset = SiteStorage.reset(old, confirmed, "fresh")!!
        assertEquals(old[0], reset[0])
        assertEquals(old[1].copy(storage = "fresh"), reset[1])
        assertEquals(old[2].copy(storage = "fresh"), reset[2])
        // A later ordinary edit or restart must keep the fresh storage.
        assertEquals(reset, save(reset, reset))
        assertEquals(reset, SiteFile.decode(SiteFile.encode(reset)))
        val second = SiteStorage.reset(reset, SiteStorage.resetGroup(reset, c.id)!!, "newer")!!
        assertEquals(listOf("a", "newer", "newer"), second.names())
    }

    @Test fun clearingRefusesAnInconsistentOrChangedProfile() {
        val old = first(a, b, c)
        val confirmed = SiteStorage.resetGroup(old, b.id)!!
        assertNull(SiteStorage.resetGroup(old, "missing"))
        assertNull(SiteStorage.resetGroup(listOf(a), a.id))
        // Never wipe an unrelated origin even if malformed data shares a profile name.
        assertNull(SiteStorage.resetGroup(listOf(old[0].copy(storage = "b"), old[1], old[2]), b.id))
        assertNull(SiteStorage.resetGroup(listOf(old[0], old[1], old[2].copy(storage = "c")), b.id))
        // A new same-origin entry appeared after confirmation: ask again.
        assertNull(SiteStorage.reset(old + old[2].copy(id = "extra"), confirmed, "fresh"))
        assertNull(SiteStorage.reset(old, confirmed, "a"))
        assertNull(SiteStorage.reset(old, confirmed, "b"))
        assertNull(SiteStorage.reset(old, confirmed, ""))
    }

    @Test fun discardedProfileCannotRestoreHistoryOrWriteItsOldLastPage() {
        val old = first(a, b, c)
        val reset = SiteStorage.reset(old, SiteStorage.resetGroup(old, b.id)!!, "fresh")!!
        val pages = SavedPages<String>()
        old.forEach { pages.put(it, "history " + it.id) }
        assertEquals("history a", pages.take(reset[0]))
        assertNull(pages.take(reset[1]))
        assertNull(pages.take(reset[2]))
        assertTrue(SiteStorage.sameRevision(reset[0], old[0]))
        assertFalse(SiteStorage.sameRevision(reset[1], old[1]))
        assertFalse(SiteStorage.sameRevision(reset[2], old[2]))
        assertFalse(SiteStorage.sameRevision(null, old[1]))
    }

    // ── requests ─────────────────────────────────────────────────────

    @Test fun requestsToOtherListedSitesAreBlocked() {
        val own = Address.origin(a.url)
        val listed = setOf(a, b).map { Address.origin(it.url)!! }.toSet()
        fun blocked(url: String) = RequestRule.isBlocked(url, own, listed)
        assertFalse(blocked("http://192.0.2.10/api"))
        assertFalse(blocked("http://192.0.2.10:80/api"))
        assertTrue(blocked("http://192.0.2.10:8080/api"))
        assertTrue(blocked("HTTP://192.0.2.10:8080"))
        assertTrue(blocked("http://192.0.2.10@192.0.2.10:8080/"))
        assertFalse(blocked("https://192.0.2.10:8080/")) // Another origin, not on the list.
        assertFalse(blocked("https://cdn.example.com/x.js"))
        assertFalse(blocked("data:text/plain,x"))
        assertTrue(blocked("content://media/1"))
        assertTrue(blocked("FILE:///sdcard/x"))
        // Without separate storage a worker can't be tied to a site: only the phone's files are kept out.
        assertTrue(RequestRule.isBlocked("file:///x", null, emptySet()))
        assertFalse(RequestRule.isBlocked(b.url, null, emptySet()))
    }

    @Test fun privateAddresses() {
        val private = listOf(
            "10.0.0.1", "10.255.255.255", "172.16.0.1", "172.31.255.255", "192.168.0.1", "127.0.0.1", "127.9.9.9", "169.254.1.1", "0.0.0.0",
            "100.64.0.1", "100.127.255.255", "10.0.0.1.", "localhost", "a.localhost", "router", "nas.local", "NAS.LAN", "x.home.arpa", "x.internal", "nas.local.",
            "[::1]", "[::]", "[fe80::1]", "[fd00::1]", "[fc00::1]", "[::ffff:10.0.0.1]", "[::ffff:a00:1]", "[::10.0.0.1]", "[64:ff9b::a00:1]",
            // Other ways to write numbers, and what can't be read.
            "2130706433", "127.1", "0x7f.0.0.1", "0177.0.0.1", "10.0.0.256", "[zz]", "[1:2]", "nas.\uFF4C\uFF41\uFF4E", "\uFF11\uFF10.0.0.1", "10\u30020\u30020\u30021",
        )
        val public = listOf(
            "example.com", "9.255.255.255", "11.0.0.1", "172.15.0.1", "172.32.0.1", "192.0.2.10", "192.167.0.1", "100.63.0.1", "100.128.0.1", "169.253.0.1",
            "local.example.com", "notlocal.example", "lan.example", "x.y1", "b\u00FCcher.example", "[2001:db8::1]", "[::ffff:192.0.2.1]", "[64:ff9b::c000:201]",
        )
        for (host in private) assertTrue(host, PrivateHost.isPrivate(host))
        for (host in public) assertFalse(host, PrivateHost.isPrivate(host))
    }

    @Test fun aPublicSiteStaysOutOfThePrivateNetwork() {
        fun blocked(own: String, url: String) = RequestRule.isBlocked(url, Address.origin(own), emptySet())
        for (url in listOf("http://10.0.0.1/", "https://router/", "http://nas.local:8080/x", "http://[fd00::1]/", "http://localhost:3000/")) {
            assertTrue(url, blocked("https://example.com/", url))
            // A site at home does what it did before.
            assertFalse(url, blocked("http://192.168.0.1/", url))
            assertFalse(url, blocked("http://hub.local/", url))
        }
        // User-info is refused on either network rather than interpreted as an authority.
        assertTrue(blocked("https://example.com/", "http://user@10.0.0.1/"))
        assertTrue(blocked("http://192.168.0.1/", "http://user@10.0.0.1/"))
        assertFalse(blocked("https://example.com/", "https://cdn.example.com/x.js"))
        assertFalse(blocked("http://192.168.0.1/", "https://cdn.example.com/x.js"))
        assertFalse(blocked("https://example.com/", "data:text/plain,x"))
        // Whose worker it is isn't known without separate storage.
        assertFalse(RequestRule.isBlocked("http://10.0.0.1/", null, emptySet()))
    }

    @Test fun downloadCookiesStayOffOtherPortsOfTheHost() {
        assertTrue(RequestRule.mayCarryCookies("http://192.0.2.10/file", a.url))
        assertFalse(RequestRule.mayCarryCookies("http://192.0.2.10:9000/file", a.url))
        assertFalse(RequestRule.mayCarryCookies("https://192.0.2.10/file", a.url))
        // Another host: that host's own cookies, from this site's storage.
        assertTrue(RequestRule.mayCarryCookies("https://files.example.com/file", a.url))
        assertFalse(RequestRule.mayCarryCookies("blob:x", a.url))
    }

    // ── pop-up logins ────────────────────────────────────────────────

    @Test fun loginsOnlyForTheSitesOwnHostAndPort() {
        assertEquals(LoginOwner.OWN, LoginOwner.of("192.0.2.10", 8080, b.url))
        assertEquals(LoginOwner.FOREIGN, LoginOwner.of("192.0.2.10", 80, b.url))
        assertEquals(LoginOwner.UNSURE, LoginOwner.of("192.0.2.10", null, b.url))
        assertEquals(LoginOwner.FOREIGN, LoginOwner.of("192.0.2.11", null, b.url))
        assertEquals(LoginOwner.FOREIGN, LoginOwner.of("192.0.2.11", 8080, b.url))
        assertEquals(LoginOwner.OWN, LoginOwner.of("NAS.local", 443, "https://nas.local/"))
        assertEquals(LoginOwner.FOREIGN, LoginOwner.of("192.0.2.10", 80, "broken"))
    }

    // ── links ────────────────────────────────────────────────────────

    private fun LinkGate.tap(redirect: Boolean = false) { onTouch(); onNavigation(redirect, hasGesture = true) }

    @Test fun aTapAsksForAListedSiteAndOpensTheBrowser() {
        val gate = LinkGate()
        gate.tap()
        assertEquals(Decision.ASK, gate.decide(toListedSite = true, free = true))
        gate.tap()
        assertEquals(Decision.OPEN, gate.decide(toListedSite = false, free = true))
    }

    @Test fun aScriptByItselfIsBlocked() {
        val gate = LinkGate()
        gate.onAppLoad()
        gate.onTouch() // Scrolling, say.
        gate.onNavigation(isRedirect = false, hasGesture = false)
        assertEquals(Decision.BLOCK, gate.decide(toListedSite = true, free = true))
        assertEquals(Decision.BLOCK, gate.decide(toListedSite = false, free = true))
        // Its redirect too.
        gate.onNavigation(isRedirect = true, hasGesture = false)
        assertEquals(Decision.BLOCK, gate.decide(toListedSite = true, free = true))
    }

    @Test fun aRedirectBelongsToWhatStartedIt() {
        val gate = LinkGate()
        gate.tap()
        gate.onNavigation(isRedirect = true, hasGesture = false)
        assertEquals(Decision.ASK, gate.decide(toListedSite = true, free = true))
        // After opening a site from the list, even the browser is asked about.
        gate.onAppLoad()
        assertTrue(gate.isFirstLoad)
        gate.onNavigation(isRedirect = true, hasGesture = false)
        assertEquals(Decision.ASK, gate.decide(toListedSite = false, free = true))
    }

    @Test fun onceThePageIsThereItsLoadCountsNoMore() {
        val gate = LinkGate()
        gate.onAppLoad()
        gate.onArrived()
        assertFalse(gate.isFirstLoad)
        gate.onNavigation(isRedirect = true, hasGesture = false)
        assertEquals(Decision.BLOCK, gate.decide(toListedSite = true, free = true))
    }

    @Test fun eachTapIsGoodForOneBox() {
        val gate = LinkGate()
        gate.tap()
        assertEquals(Decision.ASK, gate.decide(toListedSite = true, free = true))
        repeat(3) {
            gate.onNavigation(isRedirect = false, hasGesture = true)
            assertEquals(Decision.BLOCK, gate.decide(toListedSite = true, free = true))
            gate.onWindow()
            assertEquals(Decision.BLOCK, gate.decide(toListedSite = false, free = true))
        }
        assertFalse(gate.tellBlocked()) // The box was the answer to this tap.
        gate.tap()
        assertEquals(Decision.ASK, gate.decide(toListedSite = true, free = true))
    }

    @Test fun nothingWhileHiddenOrBehindABox() {
        val gate = LinkGate()
        gate.tap()
        assertEquals(Decision.BLOCK, gate.decide(toListedSite = true, free = false))
        // That didn't use up the tap.
        assertEquals(Decision.ASK, gate.decide(toListedSite = true, free = true))
    }

    @Test fun aNewWindowFollowsTheSameRule() {
        val gate = LinkGate()
        gate.onTouch()
        gate.onWindow()
        assertEquals(Decision.ASK, gate.decide(toListedSite = true, free = true))
    }

    @Test fun theBlockedMessageComesOncePerTouch() {
        val gate = LinkGate()
        gate.onAppLoad()
        gate.onNavigation(isRedirect = false, hasGesture = false)
        assertTrue(gate.tellBlocked())
        assertFalse(gate.tellBlocked())
        gate.onTouch()
        assertTrue(gate.tellBlocked())
        assertFalse(gate.tellBlocked())
    }
}
