package com.tickip.switchyard

import org.junit.Assert.*
import org.junit.Test

class SiteGroupsTest {
    private val a = Site("a", "Router", "http://router.lan/", storage = "profile-a", group = "Home")
    private val b = Site("b", "Files", "https://files.example.com/", group = "Work")
    private val c = Site("c", "Printer", "http://printer.lan/", notes = NotePermission.ALLOWED, group = "home")
    private val d = Site("d", "Wiki", "https://wiki.example.com/")
    private val all = listOf(a, b, c, d)

    @Test fun groupAndSearchAreOnlyViewsOfGlobalOrder() {
        assertEquals(listOf("Home", "Work"), SiteList.groupNames(all))
        assertEquals(listOf(a, c), SiteList.visible(all, "", "HOME"))
        assertEquals(listOf(d), SiteList.visible(all, "", ""))
        assertEquals(listOf(c), SiteList.visible(all, "PRINTER", "home"))
        assertEquals(listOf(a, c), SiteList.visible(all, ".lan", null))
        assertEquals(listOf(b), SiteList.visible(all, " work ", null))
        assertEquals(emptyList<Site>(), SiteList.visible(all, "printer", "Work"))
        assertEquals(all, SiteList.visible(all, "", null))
    }

    @Test fun dragMovesOneIdAtTheTargetIndex() {
        assertEquals(listOf(b, c, a, d), SiteList.moveTo(all, a.id, c.id))
        assertEquals(listOf(d, a, b, c), SiteList.moveTo(all, d.id, a.id))
        assertEquals(all, SiteList.moveTo(all, "missing", a.id))
        assertEquals(all, SiteList.moveTo(all, a.id, "missing"))
        assertEquals(all, SiteList.moveTo(all, b.id, b.id))
        assertEquals(listOf(a, c, b, d), SiteList.move(all, c.id, -1))
        val moved = SiteList.moveTo(all, c.id, a.id)
        assertEquals(c, moved.first()) // id, permissions, URL, and group all move together
        assertEquals(all.toSet(), moved.toSet())
        assertEquals(null, SiteFile.changeLimit(all, moved))
    }

    @Test fun labelsAreBoundedPlainAndOptional() {
        assertNull(Site.cleanGroup(null))
        assertNull(Site.cleanGroup(" \n  "))
        assertEquals("My Lab", Site.cleanGroup("  My\t  Lab  "))
        assertEquals("My Lab", Site.cleanGroup("My\u202eLab"))
        assertEquals(Site.MAX_GROUP, Site.cleanGroup("x".repeat(200))!!.length)
    }

    @Test fun groupMetadataDoesNotChangeStorageAssignment() {
        val grouped = a.copy(group = "Work")
        val before = listOf(a, b.copy(storage = "profile-b"))
        val after = listOf(before[1], grouped)
        val saved = SiteStorage.assign(before, after) { error("Must preserve existing storage") }
        assertEquals("profile-a", saved[1].storage)
        assertEquals("Work", saved[1].group)
        assertEquals("profile-b", saved[0].storage)
    }
}
