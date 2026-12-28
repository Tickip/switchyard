package com.tickip.switchyard

import com.tickip.switchyard.SiteFile.Parsed
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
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

    @Test fun legacyIdentitiesAndStorageAreRetainedButNeverReactivatedByImport() {
        val canonical = a.copy(url = "http://[::1]/", storage = "short")
        val long = b.copy(url = "http://[0:0:0:0:0:0:0:1]/", loginUrl = "http://[0:0:0:0:0:0:0:1]/login",
            storage = "long", notes = NotePermission.ALLOWED, alertDown = true)
        val numeric = c.copy(url = "http://127.1/", storage = "numeric")
        val malformed = a.copy(id = "legacy-bad", url = "http://[1:2]/", storage = "bad")
        val old = listOf(canonical, long, numeric, malformed)
        val decoded = SiteFile.decode(SiteFile.encode(old))
        assertEquals(old, decoded)
        assertEquals(old, SiteStorage.assign(old, decoded) { error("automatic rekey") })
        assertEquals(listOf(false, true, true, true), decoded.map { it.requiresAddressReview })
        assertEquals(canonical, Route.owner(canonical.url, decoded))
        assertNull(Route.owner(long.url, decoded))
        val backup = SiteFile.export(old)
        assertTrue(backup.contains(long.url))
        assertTrue(backup.contains(numeric.url))
        assertEquals(Parsed.LegacyAddress, import(backup))
        assertEquals(0, n)
        val sharing = SiteFile.sanitizedShare(old)
        assertEquals(listOf(canonical.url), sharing.origins)
        assertEquals(4, sharing.sourceCount)
        assertEquals(Parsed.LegacyAddress, file("""[{"address":"https://example.com/"},{"address":"http://127.1/"}]"""))
        assertEquals(0, n)
        assertEquals(Parsed.LegacyAddress, file("""[{"address":"http://[0:0:0:0:0:0:0:1]/"}]"""))
        assertEquals(0, n)
        assertEquals(canonical.url, (import(SiteFile.export(listOf(canonical))) as Parsed.Ok).sites.single().url)
    }

    @Test fun groupsTravelOnlyWithCompleteBackupAndOldFilesStayUngrouped() {
        val grouped = listOf(a.copy(group = "Lab"), b, c.copy(group = "Work"))
        assertEquals(grouped, SiteFile.decode(SiteFile.encode(grouped)))
        assertEquals(grouped.mapIndexed { index, site -> site.copy(id = "new-${index + 1}") },
            (import(SiteFile.export(grouped)) as Parsed.Ok).sites)
        assertEquals(emptyList<String>(), SiteList.groupNames((file("""[{"address":"https://old.example.com/"}]""") as Parsed.Ok).sites))
        assertEquals(listOf(null, null, null, "Lab"), (file("""[
            {"address":"https://one.example.com/","group":true},
            {"address":"https://two.example.com/","group":{}},
            {"address":"https://three.example.com/","group":" "},
            {"address":"https://four.example.com/","group":"  Lab  "}
        ]""") as Parsed.Ok).sites.map { it.group })
        assertEquals(grouped[0].group, ImportPlan(listOf(a), listOf(grouped[0])).replace().single().group)
        assertNull(ImportPlan(listOf(a), listOf(grouped[0])).add().single().group)
        assertFalse(SiteFile.sanitizedShare(grouped).text.contains("group"))
    }

    @Test fun pickedIconsAndCustomLettersStayOnThePhone() {
        val icon = c.copy(iconLetter = "Z", iconImage = "a".repeat(64), color = 3)
        assertEquals(listOf(icon), SiteFile.decode(SiteFile.encode(listOf(icon))))
        val full = SiteFile.export(listOf(icon))
        assertFalse(full.contains("iconImage"))
        assertFalse(full.contains("iconLetter"))
        assertFalse(full.contains(icon.iconImage!!))
        assertEquals(3, (import(full) as Parsed.Ok).sites.single().color)
        assertFalse(SiteFile.sanitizedShare(listOf(icon)).text.contains("icon"))
        val malicious = (file("""[{"address":"https://example.com/","iconLetter":"X","iconImage":"${"b".repeat(64)}"}]""") as Parsed.Ok).sites.single()
        assertNull(malicious.iconLetter)
        assertNull(malicious.iconImage)
        assertEquals(icon.iconImage, ImportPlan(listOf(icon), listOf(malicious)).replace().single().iconImage)
        assertEquals(icon.iconLetter, ImportPlan(listOf(icon), listOf(malicious)).replace().single().iconLetter)
        assertNull(ImportPlan(listOf(icon), listOf(malicious.copy(url = "https://other.example/"))).replace().single().iconImage)
        val bad = SiteFile.decode("""[{"id":"test","address":"https://example.com/","iconImage":"../../other.png","iconLetter":"XX"}]""").single()
        assertNull(bad.iconImage)
        assertNull(bad.iconLetter)
    }

    @Test fun startupIconCleanupUsesDurableRawReferencesAndRefusesUncertainList() {
        val picture = c.copy(iconImage = "a".repeat(64))
        val expected = SiteIconChoice.fileName(picture.id, picture.iconImage)!!
        assertEquals(setOf(expected), SiteFile.startupIconFiles(SiteFile.encode(listOf(picture))))
        // A broken/legacy URL must not authorize deletion of its still-referenced local photo.
        val raw = """[{"id":"${picture.id}","address":"broken","iconImage":"${picture.iconImage}"}]"""
        assertEquals(setOf(expected), SiteFile.startupIconFiles(raw))
        assertEquals(emptySet<String>(), SiteFile.startupIconFiles("[]"))
        assertNull(SiteFile.startupIconFiles(null))
        assertNull(SiteFile.startupIconFiles(""))
        assertNull(SiteFile.startupIconFiles("broken JSON"))
        assertNull(SiteFile.startupIconFiles("""[{"address":"https://example.com/","iconImage":"${picture.iconImage}"}]"""))
        assertNull(SiteFile.startupIconFiles("""[{"id":"a","iconImage":"../../other.png"}]"""))
    }

    @Test fun editorFingerprintPinsEntireSavedEntryAcrossRecreation() {
        val original = c.copy(storage = "original", iconLetter = "X", iconImage = "a".repeat(64))
        val pin = SiteEditRevision.fingerprint(original)
        assertTrue(SiteEditRevision.matches(pin, SiteFile.decode(SiteFile.encode(listOf(original))).single()))
        assertEquals(64, pin.length)
        assertFalse(SiteEditRevision.matches(pin, original.copy(iconLetter = "Y")))
        assertFalse(SiteEditRevision.matches(pin, original.copy(iconImage = "b".repeat(64))))
        assertFalse(SiteEditRevision.matches(pin, original.copy(color = 8)))
        assertFalse(SiteEditRevision.matches(pin, original.copy(name = "Different")))
        assertFalse(SiteEditRevision.matches(pin, original.copy(notes = NotePermission.ALLOWED)))
        assertFalse(SiteEditRevision.matches(pin, original.copy(storage = "moved")))
        assertFalse(SiteEditRevision.matches(pin, null))
        assertFalse(SiteEditRevision.matches(null, original))
        val reset = original.copy(storage = "fresh")
        assertEquals(SiteEditRevision.fingerprint(reset), SiteEditRevision.afterReset(original, reset))
        assertNull(SiteEditRevision.afterReset(original, reset.copy(iconImage = "b".repeat(64))))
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

    @Test fun browserPreferenceIsLocalAndCannotComeFromAMaliciousImport() {
        val external = c.copy(externalBrowser = true)
        assertEquals(listOf(external), SiteFile.decode(SiteFile.encode(listOf(external))))
        assertFalse(SiteFile.export(listOf(external)).contains("externalBrowser"))
        assertFalse(SiteFile.sanitizedShare(listOf(external)).text.contains("externalBrowser"))
        val imported = (file("""[{"address":"https://example.com/","externalBrowser":true}]""") as Parsed.Ok).sites.single()
        assertFalse(imported.externalBrowser)
        val replaced = ImportPlan(listOf(external), listOf(c.copy(id = "x"))).replace().single()
        assertTrue(replaced.externalBrowser)
        assertFalse(ImportPlan(emptyList(), listOf(imported)).add().single().externalBrowser)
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

    @Test fun sanitizedCopyIsStrictlyAllowlistedAndDoesNotChangeRecoveryBackup() {
        val original = Site(
            id = "private-storage-id",
            name = "Private label with key",
            group = "Private group label",
            url = "https://example.com:8443/access-path?access=fictional-query#fictional-fragment",
            loginUrl = "https://example.com:8443/login?login=fictional-login",
            feedUrl = "https://example.com:8443/alerts?feed=fictional-feed",
            color = 3,
            pullToRefresh = false,
            alertDown = true,
            alertPrinter = true,
            alertFeed = true,
            storage = "hidden-profile",
            notes = NotePermission.ALLOWED,
            background = true,
            httpAccepted = true,
            identifyApp = true,
        )
        val backupBefore = SiteFile.export(listOf(original))
        val share = SiteFile.sanitizedShare(listOf(original))
        assertEquals(listOf("https://example.com:8443/"), share.origins)
        assertEquals(1, share.sourceCount)
        val root = org.json.JSONObject(share.text)
        assertTrue(root.getBoolean("sanitized"))
        val item = root.getJSONArray("sites").getJSONObject(0)
        assertEquals(1, item.length())
        assertEquals("https://example.com:8443/", item.getString("address"))
        for (privateValue in listOf("access-path", "fictional-query", "fictional-fragment", "fictional-login",
            "fictional-feed", "Private label", "private-storage-id", "hidden-profile", "Private group label")) {
            assertFalse(privateValue, share.text.contains(privateValue))
        }
        val imported = (import(share.text) as Parsed.Ok).sites.single()
        assertEquals(Site("new-1", "https://example.com:8443", "https://example.com:8443/"), imported)
        assertFalse(imported.hasAlerts)
        assertEquals(NotePermission.ASK, imported.notes)
        assertFalse(imported.background)
        assertFalse(imported.httpAccepted)
        assertFalse(imported.identifyApp)
        assertFalse(share.text.contains("identifyApp"))

        // Saving a sharing copy does not change the original sites or their complete backup.
        assertEquals(backupBefore, SiteFile.export(listOf(original)))
        val restored = (import(backupBefore) as Parsed.Ok).sites.single()
        assertEquals(original.url, restored.url)
        assertEquals(original.name, restored.name)
        assertEquals(original.group, restored.group)
        assertEquals(original.loginUrl, restored.loginUrl)
        assertEquals(original.feedUrl, restored.feedUrl)
        assertTrue(restored.alertFeed)
        assertTrue(restored.alertDown)
        assertTrue(restored.alertPrinter)
        assertEquals("", restored.storage)
        assertFalse(restored.httpAccepted)
        assertFalse(restored.identifyApp)
        assertFalse(backupBefore.contains("identifyApp"))
        assertEquals(listOf(original), SiteFile.decode(SiteFile.encode(listOf(original))))
    }

    @Test fun sanitizedCopyCombinesOnlyEqualOriginsAndNeverExposesInvalidAddresses() {
        val sites = listOf(
            c,
            c.copy(url = "HTTPS://EXAMPLE.COM:443/another?key=secret-query#secret-fragment"),
            c.copy(url = "http://example.com:81/admin"),
            c.copy(url = "https://[2001:db8::1]:8443/path"),
            c.copy(url = "http://user:password@example.org/home"),
            c.copy(url = "javascript:alert(1)"),
        )
        val expected = listOf("https://example.com/", "http://example.com:81/", "https://[2001:db8::1]:8443/")
        val share = SiteFile.sanitizedShare(sites)
        assertEquals(expected, share.origins)
        assertEquals(sites.size, share.sourceCount)
        assertEquals(expected, (import(share.text) as Parsed.Ok).sites.map { it.url })
        for (privateValue in listOf("secret-query", "secret-fragment", "/admin", "/path", "password", "javascript")) {
            assertFalse(privateValue, share.text.contains(privateValue))
        }
    }

    @Test fun sanitizedCopyReportsImportLimitsWithoutTruncating() {
        val old = many(SiteFile.MAX_SITES + 1)
        val share = SiteFile.sanitizedShare(old)
        assertEquals(old.size, share.origins.size)
        assertEquals(SiteFile.Limit.COUNT, share.size.limit)
        assertEquals(null, share.size.recoveryLimit)
        assertEquals(share.size, SiteFile.size((import(share.text) as Parsed.Ok).sites))

        val huge = SiteFile.sanitizedShare(many(SiteFile.MAX_RECOVERY_SITES + 1))
        assertEquals(SiteFile.MAX_RECOVERY_SITES + 1, huge.origins.size)
        assertEquals(SiteFile.Limit.COUNT, huge.size.recoveryLimit)
        assertEquals(Parsed.TooLarge, import(huge.text))
    }

    @Test fun refusesOtherFiles() {
        assertEquals(Parsed.NotAList, import(""))
        assertEquals(Parsed.NotAList, import("<html></html>"))
        assertEquals(Parsed.NotAList, import("[]"))
        assertEquals(Parsed.NotAList, import("""{"sites":[]}"""))
        assertEquals(Parsed.NotAList, file("7"))
        assertEquals(Parsed.NotAList, file("[]", """"app":"other","format":1"""))
        assertEquals(Parsed.TooNew, file("[]", """"app":"switchyard","format":2"""))
        assertEquals(Parsed.TooLarge, file((0..SiteFile.MAX_RECOVERY_SITES).joinToString(",", "[", "]") { "{}" }))
        assertEquals(Parsed.TooLarge, import(" ".repeat(SiteFile.MAX_RECOVERY_BYTES + 1)))
    }

    private fun many(count: Int) = (1..count).map { i ->
        Site("site-$i", "Site $i", "https://site-$i.example/")
    }

    private fun atByteLimit(): Site {
        val start = c.copy(url = "https://example.com/")
        val room = SiteFile.MAX_BYTES - SiteFile.size(listOf(start)).bytes
        // A non-ASCII path takes two UTF-8 bytes for each é, not one Kotlin character.
        return start.copy(url = start.url + "é".repeat(room / 2) + "x".repeat(room % 2))
    }

    @Test fun countLimitIncludesCombinedImportsAndManualAdds() {
        val atLimit = many(SiteFile.MAX_SITES)
        assertEquals(null, SiteFile.size(atLimit).limit)
        assertEquals(null, SiteFile.changeLimit(atLimit.dropLast(1), atLimit))
        assertEquals(SiteFile.Limit.COUNT, SiteFile.changeLimit(atLimit, atLimit + c))
        val plan = ImportPlan(atLimit, listOf(c))
        assertEquals(SiteFile.Limit.COUNT, SiteFile.changeLimit(atLimit, plan.add()))
        assertEquals(null, SiteFile.size(plan.replace()).limit)
    }

    @Test fun checkSerializedUtf8BytesNotCharacterCount() {
        val full = atByteLimit()
        val text = SiteFile.export(listOf(full))
        assertTrue(text.length < SiteFile.MAX_BYTES)
        assertEquals(SiteFile.MAX_BYTES, SiteFile.size(listOf(full), text).bytes)
        assertEquals(null, SiteFile.changeLimit(emptyList(), listOf(full)))
        assertTrue(import(text) is Parsed.Ok)
        // Optional display settings still count toward the exact export bound.
        val customized = full.copy(display = SiteDisplay(150, true, true))
        assertEquals(SiteFile.Limit.BYTES, SiteFile.changeLimit(listOf(full), listOf(customized)))
        assertEquals(null, SiteFile.changeLimit(listOf(customized), listOf(full)))

        val over = full.copy(url = full.url + "x")
        assertEquals(SiteFile.MAX_BYTES + 1, SiteFile.size(listOf(over)).bytes)
        assertEquals(SiteFile.Limit.BYTES, SiteFile.changeLimit(listOf(full), listOf(over)))
        // Both pieces separately fit, but a merge would not.
        assertEquals(SiteFile.Limit.BYTES, SiteFile.changeLimit(listOf(full), ImportPlan(listOf(full), listOf(a)).add()))
    }

    @Test fun legacyListsStayIntactAndRequireRecoveryWhenImported() {
        val old = many(SiteFile.MAX_SITES + 1)
        assertEquals(old, SiteFile.decode(SiteFile.encode(old)))
        val recovered = import(SiteFile.export(old)) as Parsed.Ok
        assertEquals(0, recovered.skipped)
        assertEquals(old.map { it.url }, recovered.sites.map { it.url })
        assertEquals(SiteFile.Limit.COUNT, SiteFile.size(recovered.sites).limit)
        assertEquals(null, SiteFile.size(recovered.sites).recoveryLimit)
        assertEquals(null, SiteFile.changeLimit(old, old.reversed()))
        assertEquals(null, SiteFile.changeLimit(old, old.dropLast(1)))
        assertEquals(SiteFile.Limit.COUNT, SiteFile.changeLimit(old, old + c))

        val full = atByteLimit()
        val over = full.copy(url = full.url + "abc")
        assertEquals(SiteFile.Limit.BYTES, SiteFile.size(listOf(over)).limit)
        val smaller = over.copy(url = over.url.dropLast(1))
        assertEquals(null, SiteFile.changeLimit(listOf(over), listOf(smaller)))
        assertEquals(SiteFile.Limit.BYTES, SiteFile.changeLimit(listOf(over), listOf(over.copy(url = over.url + "x"))))
        val bytesRecovered = import(SiteFile.export(listOf(over))) as Parsed.Ok
        assertEquals(over.url, bytesRecovered.sites.single().url)
        assertEquals(SiteFile.Limit.BYTES, SiteFile.size(bytesRecovered.sites).limit)
    }

    @Test fun recoveryBoundIsHardButLargerLegacyExportKeepsEveryEntry() {
        val max = many(SiteFile.MAX_RECOVERY_SITES)
        assertEquals(null, SiteFile.size(max).recoveryLimit)
        assertEquals(max.size, (import(SiteFile.export(max)) as Parsed.Ok).sites.size)

        val bigger = max + c
        assertEquals(SiteFile.Limit.COUNT, SiteFile.size(bigger).recoveryLimit)
        val exported = SiteFile.export(bigger)
        assertEquals(bigger.size, org.json.JSONObject(exported).getJSONArray("sites").length())
        assertEquals(Parsed.TooLarge, import(exported))
        assertEquals(bigger, SiteFile.decode(SiteFile.encode(bigger)))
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
