package com.tickip.switchyard

import android.content.Context
import android.content.Intent
import android.content.pm.ShortcutInfo
import android.content.pm.ShortcutManager
import android.graphics.drawable.Icon
import android.widget.Toast

/** Home screen icons that open the app at one site. They carry only the site's id, never an address. */
object HomeScreen {
    const val ACTION_OPEN_SITE = "com.tickip.switchyard.OPEN_SITE"
    const val EXTRA_SITE_ID = "site_id"

    /** With an alert of the site's own: which one. The app looks up what it stored for it; this is never an address. */
    const val EXTRA_ITEM_ID = "item_id"

    /** With a notification a website made: which one. */
    const val EXTRA_NOTE_KEY = "note_key"

    private const val PREFIX = "site-"

    /** Android shows its own box to confirm and place the icon. */
    fun add(context: Context, site: Site) {
        val manager = context.getSystemService(ShortcutManager::class.java)
        val asked = manager != null && manager.isRequestPinShortcutSupported && try {
            manager.requestPinShortcut(info(context, site), null)
        } catch (_: RuntimeException) {
            false
        }
        if (!asked) Toast.makeText(context, R.string.home_not_supported, Toast.LENGTH_LONG).show()
    }

    /** Brings existing icons in line with a changed list: new names and letters, and removed sites greyed out. */
    fun listChanged(context: Context, sites: List<Site>) {
        val manager = context.getSystemService(ShortcutManager::class.java) ?: return
        try {
            val pinned = manager.pinnedShortcuts.map { it.id }.filter { it.startsWith(PREFIX) }
            val byKey = sites.associateBy { PREFIX + it.id }
            val removed = pinned.filter { it !in byKey }
            manager.updateShortcuts(pinned.mapNotNull { byKey[it] }.map { info(context, it) })
            // Ask the launcher to remove the selected artwork from disabled shortcuts too.
            // Launchers may cache old artwork; the user can remove that shortcut manually.
            try {
                manager.updateShortcuts(removed.map { id ->
                    ShortcutInfo.Builder(context, id)
                        .setShortLabel(context.getString(R.string.site_gone))
                        .setIcon(Icon.createWithResource(context, R.mipmap.ic_launcher))
                        .setIntent(Intent(context, MainActivity::class.java).setAction(ACTION_OPEN_SITE)
                            .putExtra(EXTRA_SITE_ID, id.removePrefix(PREFIX)))
                        .build()
                })
            } catch (_: RuntimeException) { /* Still disable the removed shortcuts. */ }
            manager.disableShortcuts(removed, context.getString(R.string.site_gone))
        } catch (_: RuntimeException) {
            // Not vital: an icon of a removed site still opens the app, which says so.
        }
    }

    private fun info(context: Context, site: Site) = ShortcutInfo.Builder(context, PREFIX + site.id)
        .setShortLabel(site.name)
        .setLongLabel(site.name)
        .setIcon(Icon.createWithAdaptiveBitmap(picture(context, site)))
        .setIntent(
            Intent(context, MainActivity::class.java)
                .setAction(ACTION_OPEN_SITE)
                .putExtra(EXTRA_SITE_ID, site.id),
        )
        .build()

    /** Use the same local choice as the list, with padding for launcher adaptive masks. */
    private fun picture(context: Context, site: Site) = SiteIcons.picture(
        context, site, (108 * context.resources.displayMetrics.density).toInt(), adaptive = true
    )
}
