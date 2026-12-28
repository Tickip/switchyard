package com.tickip.switchyard

import com.tickip.switchyard.SiteFile.Parsed
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class SiteFileTest {
    private val a = Site("id-a", "Router", "http://192.0.2.10/", null, pullToRefresh = false, color = 3)
    private val b = Site("id-b", "Admin", "http://192.0.2.11:81/c/", "http://192.0.2.11:81/login", true, 1)
    private val c = Site("id-c", "Wiki", "https://example.com/")
    private var n = 0
    private val newId = { "new-${++n}" }

    private fun import(text: String) = SiteFile.import(text, newId)
    private fun file(sites: String, head: String = """"app":"switchyard","format":1""") = import("""{$head,"sites":$sites}""")

    @Test fun storedListComesBackTheSame() {
        assertEquals(listOf(a, b, c), SiteFile.decode(SiteFile.encode(listOf(a, b, c))))
        assertEquals(emptyList<Site>(), SiteFile.decode(null))
        assertEquals(emptyList<Site>(), SiteFile.decode("broken"))
    }

    @Test fun storageNamesStayOnThePhone() {
        val named = listOf(a.copy(storage = "id-a"), b.copy(storage = "id-b-x1"))
        assertEquals(named, SiteFile.decode(SiteFile.encode(named)))
        assertFalse(SiteFile.export(named).contains("storage"))
        // A file can't choose one either.
        assertEquals("", (file("""[{"address":"192.0.2.9","storage":"id-a","id":"id-a"}]""") as Parsed.Ok).sites.single().storage)
    }

    @Test fun whatASiteMayDoStaysOnThePhone() {
        val may = c.copy(notes = NotePermission.ALLOWED, background = true, httpAccepted = true, identifyApp = true)
        assertEquals(listOf(may), SiteFile.decode(SiteFile.encode(listOf(may))))
        assertEquals(listOf(c.copy(id = "new-1")), (import(SiteFile.export(listOf(may))) as Parsed.Ok).sites)
        // A file can't grant it either, and bringing one in doesn't take away what the user chose.
        val read = (file("""[{"address":"https://example.com/","notes":"ALLOWED","background":true,"httpAccepted":true,"identifyApp":true}]""") as Parsed.Ok).sites.single()
        assertEquals(NotePermission.ASK to false, read.notes to read.background)
        assertFalse(read.httpAccepted)
        assertFalse(read.identifyApp)
        assertFalse(SiteFile.export(listOf(may)).contains("identifyApp"))
        assertEquals(may, ImportPlan(listOf(may), listOf(c.copy(id = "x"))).replace().single())
    }

    @Test fun alertSwitchesTravelWithTheList() {
        val on = a.copy(alertDown = true, alertPrinter = true)
        assertEquals(listOf(on, b), SiteFile.decode(SiteFile.encode(listOf(on, b))))
        assertEquals(listOf(on.copy(id = "new-1")), (import(SiteFile.export(listOf(on))) as Parsed.Ok).sites)
        // Off in a file from before there were alerts, and for anything but a plain yes.
        assertFalse((file("""[{"address":"192.0.2.9","alertDown":"true"}]""") as Parsed.Ok).sites.single().hasAlerts)
    }

    @Test fun alertsAddressStaysOnTheSite() {
        val on = b.copy(alertFeed = true, feedUrl = "http://192.0.2.11:81/alerts")
        assertEquals(listOf(on), SiteFile.decode(SiteFile.encode(listOf(on))))
        assertEquals(listOf(on.copy(id = "new-1")), (import(SiteFile.export(listOf(on))) as Parsed.Ok).sites)
        for (bad in listOf("http://192.0.2.12/alerts", "http://192.0.2.11/alerts", "//192.0.2.12/x", "javascript:alert(1)", "http://a@192.0.2.11:81/x")) {
            val site = (file("""[{"address":"192.0.2.11:81","alertSite":true,"alertsAddress":"$bad"}]""") as Parsed.Ok).sites.single()
            assertTrue(bad, site.feedUrl == null || Address.sameOrigin(site.feedUrl, site.url))
            assertEquals(bad, site.feedUrl != null, site.alertFeed)
        }
        // On without an address is no use.
        assertFalse((file("""[{"address":"192.0.2.9","alertSite":true}]""") as Parsed.Ok).sites.single().hasAlerts)
    }

    @Test fun exportComesBackWithNewIds() {
        val text = SiteFile.export(listOf(a, b))
        assertFalse(text.contains("id-a"))
        val ok = import(text) as Parsed.Ok
        assertEquals(listOf(a.copy(id = "new-1"), b.copy(id = "new-2")), ok.sites)
        assertEquals(0, ok.skipped)
    }

    @Test fun refusesOtherFiles() {
        assertEquals(Parsed.NotAList, import(""))
        assertEquals(Parsed.NotAList, import("<html></html>"))
        assertEquals(Parsed.NotAList, import("[]"))
        assertEquals(Parsed.NotAList, import("""{"sites":[]}"""))
        assertEquals(Parsed.NotAList, file("7"))
        assertEquals(Parsed.NotAList, file("[]", """"app":"other","format":1"""))
        assertEquals(Parsed.TooNew, file("[]", """"app":"switchyard","format":2"""))
        assertEquals(Parsed.NotAList, file((0..SiteFile.MAX_SITES).joinToString(",", "[", "]") { "{}" }))
    }

    @Test fun leavesOutUnusableEntries() {
        val ok = file(
            """[{"name":"X","address":"javascript:alert(1)"},{"name":"F","address":"file:///etc/hosts"},
               {"name":"U","address":"http://me:pw@192.0.2.1/"},{"name":"N"},7,{"address":5},
               {"name":" A\u0000  b ","address":"http://192.0.2.9:81"},{"name":"again","address":"http://192.0.2.9:81/"}]""",
        ) as Parsed.Ok
        assertEquals(listOf(Site("new-1", "A b", "http://192.0.2.9:81/")).map { it.copy(id = "") }, ok.sites.map { it.copy(id = "") })
        assertEquals(7, ok.skipped)
    }

    @Test fun strangeSettingsFallBack() {
        val s = (file("""[{"address":"http://192.0.2.9","color":99,"pullToRefresh":"no","loginPage":"https://example.com/","name":null}]""") as Parsed.Ok).sites.single()
        assertEquals("http://192.0.2.9", s.name)
        assertEquals(0, s.color)
        assertTrue(s.pullToRefresh)
        assertEquals(null, s.loginUrl)
    }

    @Test fun planAddsOnlyNewOnes() {
        val plan = ImportPlan(listOf(a, b), listOf(b.copy(id = "x", name = "Renamed"), c.copy(id = "y")))
        assertEquals(1, plan.newCount)
        assertEquals(1, plan.sameCount)
        assertEquals(listOf(a, b, c.copy(id = "y")), plan.add())
    }

    @Test fun planReplaceKeepsIdsOfTheSameAddress() {
        val plan = ImportPlan(listOf(a, b), listOf(c.copy(id = "y"), b.copy(id = "x", name = "Renamed")))
        assertEquals(listOf(a), plan.removed)
        assertEquals(listOf(c.copy(id = "y"), b.copy(name = "Renamed")), plan.replace())
    }
}

class SiteTest {
    private fun site(id: String, color: Int = 0, name: String = id) = Site(id, name, "http://$id/", color = color)

    @Test fun letterForTheIcon() {
        assertEquals("R", site("x", name = "router").letter)
        assertEquals("3", site("x", name = "(3) router").letter)
        assertEquals("Ü", site("x", name = "über").letter)
        assertEquals("?", site("x", name = "!!").letter)
    }

    @Test fun nextColorIsTheLeastUsed() {
        assertEquals(0, SiteList.nextColor(emptyList()))
        assertEquals(1, SiteList.nextColor(listOf(site("a", 0), site("b", 2))))
        assertEquals(0, SiteList.nextColor(Site.COLORS.indices.map { site("$it", it) }))
    }

    @Test fun changesToTheList() {
        val l = listOf(site("a"), site("b"), site("c"))
        fun ids(s: List<Site>) = s.joinToString("") { it.id }
        assertEquals("bac", ids(SiteList.move(l, "a", 1)))
        assertEquals("acb", ids(SiteList.move(l, "c", -1)))
        assertEquals("abc", ids(SiteList.move(l, "a", -1)))
        assertEquals("abc", ids(SiteList.move(l, "c", 1)))
        assertEquals("abc", ids(SiteList.move(l, "x", 1)))
        assertEquals("ac", ids(SiteList.remove(l, "b")))
        assertEquals("abcd", ids(SiteList.put(l, site("d"))))
        assertEquals("new", SiteList.put(l, site("b", name = "new"))[1].name)
    }
}
