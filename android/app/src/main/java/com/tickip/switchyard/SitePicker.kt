package com.tickip.switchyard

import android.app.Activity
import android.app.AlertDialog
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.view.Menu
import android.view.View
import android.view.ViewGroup
import android.widget.BaseAdapter
import android.widget.PopupMenu
import android.widget.TextView

/** The list of sites: one tap swaps, the three dots hold everything else. */
class SitePicker(private val activity: Activity, private val prefs: Prefs, private val actions: Actions) {
    interface Actions {
        fun pick(site: Site)
        fun startPage(site: Site)
        fun reloadPage()
        fun edit(site: Site?)
        fun delete(site: Site)
        fun settings()
    }

    private var dialog: AlertDialog? = null
    val isUp: Boolean get() = dialog?.isShowing == true

    fun show() {
        if (isUp || activity.isFinishing) return
        val adapter = Rows()
        val builder = AlertDialog.Builder(activity)
            .setTitle(if (adapter.isEmpty) R.string.no_sites_title else R.string.sites_title)
            .setAdapter(adapter) { _, i -> actions.pick(adapter.getItem(i)) }
            .setPositiveButton(R.string.add_site) { _, _ -> actions.edit(null) }
            .setNeutralButton(R.string.settings_title) { _, _ -> actions.settings() }
        if (!adapter.isEmpty) builder.setNegativeButton(R.string.reload_page) { _, _ -> actions.reloadPage() }
        dialog = builder.show()
        dialog?.listView?.apply {
            itemsCanFocus = true
            descendantFocusability = ViewGroup.FOCUS_AFTER_DESCENDANTS
        }
    }

    fun hide() {
        dialog?.dismiss()
        dialog = null
    }

    private inner class Rows : BaseAdapter() {
        private var sites = prefs.sites

        override fun getCount() = sites.size
        override fun getItem(position: Int) = sites[position]
        override fun getItemId(position: Int) = position.toLong()

        override fun getView(position: Int, recycled: View?, parent: ViewGroup): View {
            val view = recycled ?: activity.layoutInflater.inflate(R.layout.row_site, parent, false)
            val site = sites[position]
            val current = site.id == prefs.currentId
            view.findViewById<TextView>(R.id.letter).apply {
                text = site.letter
                background = GradientDrawable().apply { shape = GradientDrawable.OVAL; setColor(site.argb) }
            }
            view.findViewById<TextView>(R.id.name).apply {
                text = site.name
                typeface = if (current) Typeface.DEFAULT_BOLD else Typeface.DEFAULT
            }
            val address = Address.display(site.url)
            view.findViewById<TextView>(R.id.address).text = address
            view.findViewById<View>(R.id.current_site).visibility = if (current) View.VISIBLE else View.GONE
            view.findViewById<View>(R.id.site_details).apply {
                contentDescription = activity.getString(
                    if (current) R.string.site_row_current_label else R.string.site_row_label,
                    site.name, address,
                )
                setOnClickListener { hide(); actions.pick(site) }
            }
            view.findViewById<View>(R.id.more).apply {
                contentDescription = activity.getString(R.string.more_for, site.name)
                setOnClickListener { menu(it, site, position) }
            }
            return view
        }

        private fun menu(anchor: View, site: Site, position: Int) = PopupMenu(activity, anchor).apply {
            fun item(title: Int, act: () -> Unit) =
                menu.add(Menu.NONE, Menu.NONE, Menu.NONE, title).setOnMenuItemClickListener { act(); true }
            item(R.string.start_page) { hide(); actions.startPage(site) }
            item(R.string.edit_site) { hide(); actions.edit(site) }
            item(R.string.add_to_home) { HomeScreen.add(activity, site) }
            if (position > 0) item(R.string.move_up) { move(site, -1) }
            if (position < count - 1) item(R.string.move_down) { move(site, 1) }
            item(R.string.delete_site) { hide(); actions.delete(site) }
        }.show()

        private fun move(site: Site, by: Int) {
            sites = SiteList.move(prefs.sites, site.id, by)
            prefs.sites = sites
            notifyDataSetChanged()
        }
    }
}

/** Changing the list, with everything that hangs on it. Used by the list, the edit screen and import. */
object SiteChanges {
    /** Asks before removing [site]. */
    fun remove(activity: Activity, prefs: Prefs, site: Site, done: () -> Unit) {
        AlertDialog.Builder(activity)
            .setTitle(activity.getString(R.string.delete_title, site.name))
            .setMessage(R.string.delete_message)
            .setPositiveButton(R.string.delete_site) { _, _ ->
                listChanged(activity, prefs, SiteList.remove(prefs.sites, site.id))
                done()
            }
            .setNegativeButton(R.string.cancel, null)
            .show()
    }

    /** Saves a changed list and tidies up what belonged to sites that are gone or moved. */
    fun listChanged(activity: Activity, prefs: Prefs, sites: List<Site>) {
        val before = prefs.sites
        prefs.sites = sites
        val left = before.map { it.url } - sites.map { it.url }.toSet()
        if (left.isNotEmpty()) LoginStore(activity).forget { scope -> left.any { scope.isFor(it) } && sites.none { scope.isFor(it.url) } }
        Profiles.removeUnused(prefs.sites)
        HomeScreen.listChanged(activity, sites)
        FeedKeys(activity).keepOnly(sites)
        Alerts.listChanged(activity, sites)
        WebNotes.listChanged(activity, prefs.sites)
    }
}
