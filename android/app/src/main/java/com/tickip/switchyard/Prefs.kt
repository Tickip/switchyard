package com.tickip.switchyard

import android.content.Context
import java.util.UUID

/** Everything the app remembers except logins: the site list, the last pages, the button's place. */
class Prefs(context: Context) {
    internal val sp = context.getSharedPreferences("switchyard", Context.MODE_PRIVATE)

    // ── sites ────────────────────────────────────────────────────────

    /** The list in the user's order. Saving also forgets the last page of removed sites and of changed addresses. */
    var sites: List<Site>
        get() = SiteFile.decode(sp.getString("sites", null))
        set(value) {
            // Never make an uncertain in-memory candidate durable through an
            // unrelated reorder, permission, or list write before restart.
            if (AddressReviews.uncertain) return
            val before = sites
            val named = SiteStorage.assign(before, NotePermission.afterChange(before, value)) { UUID.randomUUID().toString().take(8) }
            val edit = sp.edit().putString("sites", SiteFile.encode(named))
            val now = named.associateBy { it.id }
            for (old in before) if (now[old.id]?.url != old.url) edit.remove("last_${old.id}")
            edit.apply()
            listedOrigins = named.flatMap { Address.protectedOrigins(it.url) }.toSet()
        }

    /** Call only on cold startup, before any sites setter can have staged an asynchronous disk write. */
    internal fun startupIconFiles(): Set<String>? =
        try { SiteFile.startupIconFiles(sp.getString("sites", null)) } catch (_: Exception) { null }

    /** At start: names the storage of sites saved by a version that had none, and fills [listedOrigins]. */
    fun fillInStorage() {
        val saved = sites
        if (saved.any { it.storage.isEmpty() }) sites = saved
        else listedOrigins = saved.flatMap { Address.protectedOrigins(it.url) }.toSet()
    }

    fun site(id: String?): Site? = if (id == null) null else sites.firstOrNull { it.id == id }

    /** The site shown last; the app opens on it. */
    var currentId: String?
        get() = sp.getString("current", null)
        set(value) = sp.edit().putString("current", value).apply()

    /** The page to come back to: the last one seen on the site, or its own address. */
    fun lastPage(site: Site): String =
        sp.getString("last_${site.id}", null)?.takeIf { Address.safeNetworkUrl(it) && Address.sameOrigin(it, site.url) } ?: site.url

    fun setLastPage(site: Site, url: String) {
        if (!AddressReviews.blocks(site.id) && SiteStorage.sameRevision(this.site(site.id), site) && Address.safeNetworkUrl(url) && Address.sameOrigin(url, site.url)) sp.edit().putString("last_${site.id}", url).apply()
    }

    /** A failed/uncertain preferences write must not authorize orphan cleanup of a profile. */
    internal val protectedResetStorage: Set<String>
        get() = sp.getStringSet("reset_cleanup_protected", emptySet()).orEmpty().toSet() + processCleanupProtection

    /**
     * Keep a durable cleanup guard through rotation. SharedPreferences.commit can fail
     * after changing process memory. Restore the previous list and last-page values,
     * still guarded, before allowing another operation to proceed.
     */
    internal fun resetBrowsingData(confirmed: List<Site>, fresh: String): ResetWrite.Result {
        if (AddressReviews.uncertain) return ResetWrite.Result.FAILED
        val before = sites
        val reset = SiteStorage.reset(before, confirmed, fresh) ?: return ResetWrite.Result.FAILED
        return writeProtectedList(before, reset, confirmed.map { it.id }, confirmed.first().storage)
    }

    /** A confirmed alias correction must be durable before the old profile can be cleaned up. */
    internal fun correctLegacyAddress(before: List<Site>, after: List<Site>, id: String, fresh: String): ResetWrite.Result {
        if (sites != before || before.map { it.id } != after.map { it.id } ||
            before.filter { it.id != id } != after.filter { it.id != id }) return ResetWrite.Result.FAILED
        val old = before.firstOrNull { it.id == id } ?: return ResetWrite.Result.FAILED
        val new = after.firstOrNull { it.id == id } ?: return ResetWrite.Result.FAILED
        if (!old.requiresAddressReview || old.storage.isEmpty() || old.storage in protectedResetStorage ||
            old.url == new.url || fresh.isEmpty() ||
            before.any { it.id == fresh || it.storage == fresh } ||
            AddressChanges.refusal(before, after, setOf(id), Profiles.supported) != null) return ResetWrite.Result.FAILED
        val corrected = AddressChanges.clearCorrectedGrants(before, after)
        // Other entries were equality-checked above. Do not run origin-based
        // assignment on them; the reviewed entry alone gets its verified fresh name.
        val named = NotePermission.afterChange(before, corrected)
            .map { if (it.id == id) it.copy(storage = fresh) else it }
        return writeProtectedList(before, named, listOf(id), old.storage)
    }

    /** Durable old-profile protection shared by data reset and reviewed identity correction. */
    private fun writeProtectedList(before: List<Site>, replacement: List<Site>, ids: List<String>, old: String): ResetWrite.Result {
        if (sites != before) return ResetWrite.Result.FAILED
        val saved = sp.getString("sites", null)
        val last = ids.associateWith { sp.getString("last_$it", null) }
        val previouslyProtected = protectedResetStorage
        val protected = previouslyProtected + old
        fun guard(names: Set<String>) = sp.edit().putStringSet("reset_cleanup_protected", names).commit()
        val result = ResetWrite.persist(
            protect = { processCleanupProtection += old; guard(protected) },
            rotate = {
                val edit = sp.edit().putString("sites", SiteFile.encode(replacement))
                ids.forEach { edit.remove("last_$it") }
                edit.commit()
            },
            rollback = {
                val edit = sp.edit().putString("sites", saved)
                    .putStringSet("reset_cleanup_protected", protected)
                last.forEach { (id, value) -> edit.putString("last_$id", value) }
                edit.commit()
            },
            unprotect = {
                val released = try { guard(previouslyProtected) } catch (_: Exception) { false }
                if (released && old !in previouslyProtected) processCleanupProtection -= old
                else if (!released) try { guard(protected) } catch (_: Exception) { /* durable guard from before rotation */ }
                released && old !in previouslyProtected
            },
        )
        listedOrigins = sites.flatMap { Address.protectedOrigins(it.url) }.toSet()
        return result
    }

    // ── storage per site ─────────────────────────────────────────────

    /** Whether what older versions kept for all sites together is gone. */
    var sharedStorageWiped: Boolean
        get() = sp.getBoolean("shared_wiped", false)
        set(value) = sp.edit().putBoolean("shared_wiped", value).apply()

    /** Whether the user was told that this phone's WebView can't keep sites apart. */
    var sharedStorageNoticeShown: Boolean
        get() = sp.getBoolean("shared_notice", false)
        set(value) = sp.edit().putBoolean("shared_notice", value).apply()

    // ── the floating button, as a share of the screen ────────────────

    var buttonX: Float
        get() = sp.getFloat("button_x", 1f)
        set(value) = sp.edit().putFloat("button_x", value).apply()

    var buttonY: Float
        get() = sp.getFloat("button_y", 0.92f)
        set(value) = sp.edit().putFloat("button_y", value).apply()

    companion object {
        // Shared by Preferences instances; an uncertain commit cannot release this in-process guard.
        private val processCleanupProtection = mutableSetOf<String>()
        /** The origins of all sites in the list; read for every request a page makes, on any thread. */
        @Volatile
        var listedOrigins: Set<String> = emptySet()
            private set

        fun newId(): String = UUID.randomUUID().toString()
    }
}
