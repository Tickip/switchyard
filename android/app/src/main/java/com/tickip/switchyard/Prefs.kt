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
            val before = sites
            val named = SiteStorage.assign(before, NotePermission.afterChange(before, value)) { UUID.randomUUID().toString().take(8) }
            val edit = sp.edit().putString("sites", SiteFile.encode(named))
            val now = named.associateBy { it.id }
            for (old in before) if (now[old.id]?.url != old.url) edit.remove("last_${old.id}")
            edit.apply()
            listedOrigins = named.mapNotNull { Address.origin(it.url) }.toSet()
        }

    /** At start: names the storage of sites saved by a version that had none, and fills [listedOrigins]. */
    fun fillInStorage() {
        val saved = sites
        if (saved.any { it.storage.isEmpty() }) sites = saved
        else listedOrigins = saved.mapNotNull { Address.origin(it.url) }.toSet()
    }

    fun site(id: String?): Site? = if (id == null) null else sites.firstOrNull { it.id == id }

    /** The site shown last; the app opens on it. */
    var currentId: String?
        get() = sp.getString("current", null)
        set(value) = sp.edit().putString("current", value).apply()

    /** The page to come back to: the last one seen on the site, or its own address. */
    fun lastPage(site: Site): String =
        sp.getString("last_${site.id}", null)?.takeIf { Address.sameOrigin(it, site.url) } ?: site.url

    fun setLastPage(site: Site, url: String) {
        if (SiteStorage.sameRevision(this.site(site.id), site)) sp.edit().putString("last_${site.id}", url).apply()
    }

    /**
     * Persist the fresh profile and forget every affected last page in the same edit.
     * The normal sites setter deliberately preserves a matching origin's old profile.
     * A failed commit never authorizes deleting that old profile.
     */
    internal fun resetBrowsingData(confirmed: List<Site>, fresh: String): Boolean {
        val reset = SiteStorage.reset(sites, confirmed, fresh) ?: return false
        val edit = sp.edit().putString("sites", SiteFile.encode(reset))
        confirmed.forEach { edit.remove("last_${it.id}") }
        return edit.commit()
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
        /** The origins of all sites in the list; read for every request a page makes, on any thread. */
        @Volatile
        var listedOrigins: Set<String> = emptySet()
            private set

        fun newId(): String = UUID.randomUUID().toString()
    }
}
