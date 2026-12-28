package com.tickip.switchyard

import org.junit.Assert.*
import org.junit.Test

class AddressChangesTest {
    private val legacy = Site("old", "Old alias", "http://[0:0:0:0:0:0:0:1]/", storage = "old-profile",
        notes = NotePermission.ALLOWED, httpAccepted = true, identifyApp = true)
    private val canonical = legacy.copy(url = "http://[::1]/")
    private val ordinary = Site("other", "Other", "http://[::1]:81/", storage = "other-profile")
    private val approval = setOf(legacy.id)

    @Test fun correctionNeedsExplicitReviewAndDedicatedProfiles() {
        assertEquals(AddressChanges.Refusal.REVIEW_REQUIRED,
            AddressChanges.refusal(listOf(legacy), listOf(canonical), emptySet(), true))
        assertEquals(AddressChanges.Refusal.SHARED_STORAGE,
            AddressChanges.refusal(listOf(legacy), listOf(canonical), approval, false))
        assertNull(AddressChanges.refusal(listOf(legacy), listOf(canonical), approval, true))
        assertEquals(legacy, SiteFile.decode(SiteFile.encode(listOf(legacy))).single())
    }

    @Test fun correctionThenCheckNowThenSaveUsesActualResetGrants() {
        // Editor controls may have been ALLOWED/true before the correction.
        val corrected = AddressChanges.clearCorrectedGrants(listOf(legacy), listOf(canonical)).single().copy(storage = "fresh")
        assertEquals(NotePermission.ASK, corrected.notes)
        assertFalse(corrected.httpAccepted)
        assertFalse(corrected.identifyApp)
        // The editor reloads the committed entry and resets its visible switches
        // after Check Now, then a second same-origin Save cannot resurrect the old values.
        val persisted = SiteFile.decode(SiteFile.encode(listOf(corrected))).single()
        val secondSave = NotePermission.afterChange(listOf(persisted), listOf(persisted.copy(name = "Renamed"))).single()
        assertEquals(NotePermission.ASK, secondSave.notes)
        assertFalse(secondSave.httpAccepted)
        assertFalse(secondSave.identifyApp)
        assertEquals("fresh", secondSave.storage)
        assertEquals(NotePermission.ALLOWED, legacy.notes)
        assertTrue(legacy.httpAccepted)
    }

    @Test fun everyNewOriginIncludingRedirectAndImportRefusesLegacyCollision() {
        val before = listOf(legacy, ordinary)
        val moved = ordinary.copy(url = "http://[::1]/") // e.g. Use new address after redirect
        assertEquals(AddressChanges.Refusal.COLLISION,
            AddressChanges.refusal(before, listOf(legacy, moved), emptySet(), true))
        val new = moved.copy(id = "new")
        assertEquals(AddressChanges.Refusal.COLLISION,
            AddressChanges.refusal(before, before + new, emptySet(), true))
        assertEquals(AddressChanges.Refusal.COLLISION,
            AddressChanges.refusal(before, listOf(ordinary, new), emptySet(), true))
        assertTrue(AddressChanges.importCollision(before, listOf(new)))
        assertTrue(AddressChanges.importTransitionCollision(before, listOf(ordinary, new)))
        // Explicit deletion or unrelated edit does not implicitly create another identity.
        assertNull(AddressChanges.refusal(before, listOf(ordinary), emptySet(), true))
        assertNull(AddressChanges.refusal(before, listOf(legacy, ordinary.copy(name = "New")), emptySet(), true))
        val already = moved.copy(id = "existing", storage = "existing-profile")
        assertNull(AddressChanges.refusal(listOf(legacy, already), listOf(legacy, already.copy(name = "New")), emptySet(), true))
        assertEquals(AddressChanges.Refusal.COLLISION,
            AddressChanges.refusal(listOf(legacy, already), listOf(canonical, already), approval, true))
    }

    @Test fun destinationLoginScopeCannotShareHostAndPortAcrossSchemes() {
        val wrongScheme = Site("opposite", "Other account", "https://[::1]:80/", storage = "different")
        assertFalse(Address.sameOrigin(canonical.url, wrongScheme.url))
        assertEquals(AddressChanges.Refusal.COLLISION, AddressChanges.refusal(
            listOf(legacy, wrongScheme), listOf(canonical, wrongScheme), approval, true))
        val otherLegacy = wrongScheme.copy(url = "https://[0:0:0:0:0:0:0:1]:80/")
        assertEquals(AddressChanges.Refusal.COLLISION, AddressChanges.refusal(
            listOf(legacy, otherLegacy), listOf(canonical, otherLegacy), approval, true))
        val otherPort = wrongScheme.copy(url = "https://[::1]:81/")
        assertNull(AddressChanges.refusal(listOf(legacy, otherPort), listOf(canonical, otherPort), approval, true))
        val unknownAlias = wrongScheme.copy(url = "http://[1:2]/")
        assertEquals(AddressChanges.Refusal.AMBIGUOUS_CREDENTIAL, AddressChanges.refusal(
            listOf(legacy, unknownAlias), listOf(canonical, unknownAlias), approval, true))
        val ambiguous = ordinary.copy(id = legacy.id + "|different")
        assertEquals(AddressChanges.Refusal.AMBIGUOUS_CREDENTIAL, AddressChanges.refusal(
            listOf(legacy, ambiguous), listOf(canonical, ambiguous), approval, true))
    }

    @Test fun priorTypedFeedKeyIsNeverBoundByAddressCorrection() {
        assertNull(AddressChanges.keyForSave(correcting = true, typed = "old-typed-value"))
        assertNull(AddressChanges.keyForSave(correcting = false, typed = null))
        // Only a subsequent, deliberate edit after confirmed persistence can supply a key.
        assertEquals("freshly-entered", AddressChanges.keyForSave(correcting = false, typed = "freshly-entered"))
    }

    @Test fun cannotIntroduceAnUnreviewedAliasAsANewSite() {
        assertEquals(AddressChanges.Refusal.UNSAFE, AddressChanges.refusal(emptyList(), listOf(legacy), emptySet(), true))
        // Reordering/grouping a valid existing quarantine remains possible without opening it.
        assertNull(AddressChanges.refusal(listOf(legacy), listOf(legacy.copy(group = "Later")), emptySet(), false))
    }
}
