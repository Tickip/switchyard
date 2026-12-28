package com.tickip.switchyard

import android.content.Context
import java.util.UUID

/** Everything the app remembers except logins: the site list, the last pages, the button's place and the update check. */
class Prefs(context: Context) {
    private val sp = context.getSharedPreferences("switchyard", Context.MODE_PRIVATE)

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

    fun setLastPage(site: Site, url: String) = sp.edit().putString("last_${site.id}", url).apply()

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

    // ── update check ─────────────────────────────────────────────────

    /** Automatic checks may be disabled without disabling explicit checks or installs. */
    var automaticUpdateChecks: Boolean
        get() = sp.getBoolean("automatic_update_checks", true)
        set(value) = sp.edit().putBoolean("automatic_update_checks", value).apply()

    /** When the app last asked GitHub for a newer version (ms since epoch; 0 = never). */
    var lastUpdateCheck: Long
        get() = sp.getLong("update_checked_at", 0L)
        set(value) = sp.edit().putLong("update_checked_at", value).apply()

    /** The newest version seen on GitHub, kept so the bar can show between checks. */
    var availableVersionCode: Int
        get() = sp.getInt("update_code", 0)
        set(value) = sp.edit().putInt("update_code", value).apply()

    var availableVersionName: String?
        get() = sp.getString("update_name", null)
        set(value) = sp.edit().putString("update_name", value).apply()

    /** The version whose bar was dismissed; it stays hidden until a newer one is posted. */
    var dismissedVersionCode: Int
        get() = sp.getInt("update_dismissed", 0)
        set(value) = sp.edit().putInt("update_dismissed", value).apply()

    companion object {
        /** The origins of all sites in the list; read for every request a page makes, on any thread. */
        @Volatile
        var listedOrigins: Set<String> = emptySet()
            private set

        fun newId(): String = UUID.randomUUID().toString()
    }
}
