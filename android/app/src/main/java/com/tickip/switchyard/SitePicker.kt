package com.tickip.switchyard

import android.app.Activity
import android.app.AlertDialog
import android.content.ClipData
import android.text.Editable
import android.text.InputFilter
import android.text.InputType
import android.text.TextWatcher
import android.view.DragEvent
import android.view.WindowManager
import android.view.inputmethod.EditorInfo
import android.widget.Button
import android.widget.FrameLayout
import android.widget.LinearLayout
import android.view.inputmethod.InputMethodManager
import android.widget.EditText
import android.widget.ImageView
import android.widget.ListView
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
        fun pickerClosed()
    }

    private var dialog: AlertDialog? = null
    private var secondary: AlertDialog? = null
    private var popup: PopupMenu? = null
    private var pane: FrameLayout? = null
    private var paneRows: Rows? = null
    private var paneSearch: EditText? = null
    val isUp: Boolean get() = dialog?.isShowing == true || secondary?.isShowing == true || popup != null
    /** A visible pane alone is not a modal. Focus anywhere in it owns keyboard interaction. */
    val ownsPaneInteraction: Boolean get() = pane?.isShown == true &&
        (pane?.hasFocus() == true || paneRows?.dragging == true)
    val blocksPagePrompts: Boolean get() = isUp || ownsPaneInteraction

    fun belongsToPane(view: View?): Boolean {
        val host = pane ?: return false
        var child = view
        while (child != null) {
            if (child === host) return true
            child = child.parent as? View
        }
        return false
    }

    /** Back ends local pane interaction; MainActivity transfers focus to detail. */
    fun endPaneInteraction() {
        paneRows?.cancelDrag()
        pane?.cancelPendingInputEvents()
        paneSearch?.takeIf { it.hasFocus() }?.let {
            activity.getSystemService(InputMethodManager::class.java).hideSoftInputFromWindow(it.windowToken, 0)
        }
    }

    /** Rebinding native controls never touches the detail hierarchy. */
    fun setPane(host: FrameLayout?) {
        if (pane === host) return
        hide()
        pane?.removeAllViews()
        paneRows = null
        paneSearch = null
        pane = host
        if (host == null) return
        val body = activity.layoutInflater.inflate(R.layout.dialog_sites, host, false) as LinearLayout
        val list = body.findViewById<ListView>(R.id.site_list)
        list.layoutParams = LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f)
        body.findViewById<View>(R.id.sites_empty).layoutParams =
            LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f)
        val header = TextView(activity).apply {
            text = activity.getString(R.string.sites_title)
            textSize = 20f
            setTypeface(typeface, Typeface.BOLD)
            val pad = (16 * resources.displayMetrics.density).toInt()
            setPadding(pad, pad, pad, pad)
            setTextColor(activity.getColor(R.color.text))
            isAccessibilityHeading = true
        }
        body.addView(header, 0)
        fun button(label: Int, act: () -> Unit) = Button(activity).apply {
            setText(label)
            minHeight = (48 * resources.displayMetrics.density).toInt()
            setOnClickListener { hide(); act() }
        }
        val controls = LinearLayout(activity).apply { orientation = LinearLayout.VERTICAL }
        controls.addView(button(R.string.add_site) { actions.edit(null) })
        val footer = LinearLayout(activity).apply { orientation = LinearLayout.HORIZONTAL }
        footer.addView(button(R.string.settings_title) { actions.settings() },
            LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
        footer.addView(button(R.string.reload_page) { actions.reloadPage() },
            LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
        controls.addView(footer)
        body.addView(controls)
        paneRows = bindRows(body)
        paneSearch = body.findViewById(R.id.site_search)
        host.addView(body, FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT))
        refreshPane()
    }

    fun refreshPane() { paneRows?.refresh() }

    fun show() {
        if (isUp || activity.isFinishing) return
        pane?.let { it.findViewById<ListView>(R.id.site_list).requestFocus(); return }
        val body = activity.layoutInflater.inflate(R.layout.dialog_sites, null)
        val rows = bindRows(body)
        val builder = AlertDialog.Builder(activity)
            .setTitle(if (rows.isEmpty) R.string.no_sites_title else R.string.sites_title)
            .setView(body)
            .setPositiveButton(R.string.add_site) { _, _ -> actions.edit(null) }
            .setNeutralButton(R.string.settings_title) { _, _ -> actions.settings() }
        if (!rows.isEmpty) builder.setNegativeButton(R.string.reload_page) { _, _ -> actions.reloadPage() }
        val box = builder.create()
        box.setOnDismissListener {
            rows.endDrag()
            if (dialog === box) {
                dialog = null
                popup?.dismiss()
                popup = null
                secondary?.dismiss()
                secondary = null
            }
            if (!isUp) actions.pickerClosed()
        }
        dialog = box
        box.show()
        box.window?.setSoftInputMode(WindowManager.LayoutParams.SOFT_INPUT_STATE_ALWAYS_HIDDEN or
            WindowManager.LayoutParams.SOFT_INPUT_ADJUST_RESIZE)
        body.requestFocus()
        rows.refresh()
    }

    private fun bindRows(body: View): Rows {
        val list = body.findViewById<ListView>(R.id.site_list)
        val search = body.findViewById<EditText>(R.id.site_search)
        val groups = body.findViewById<Button>(R.id.group_filter)
        val filterNote = body.findViewById<View>(R.id.list_filter_note)
        val rows = Rows(list, groups, filterNote)
        list.adapter = rows
        list.itemsCanFocus = true
        list.emptyView = body.findViewById(R.id.sites_empty)
        list.setOnItemClickListener { _, _, position, _ -> rows.pick(rows.getItem(position)) }
        search.visibility = if (rows.count >= 8) View.VISIBLE else View.GONE
        search.addTextChangedListener(object : TextWatcher {
            override fun beforeTextChanged(s: CharSequence?, start: Int, count: Int, after: Int) = Unit
            override fun onTextChanged(s: CharSequence?, start: Int, before: Int, count: Int) = rows.search(s?.toString().orEmpty())
            override fun afterTextChanged(s: Editable?) = Unit
        })
        groups.setOnClickListener { rows.chooseGroup() }
        return rows
    }

    fun hide() {
        popup?.dismiss()
        popup = null
        paneRows?.cancelDrag()
        paneSearch?.takeIf { it.hasFocus() }?.let {
            activity.getSystemService(InputMethodManager::class.java).hideSoftInputFromWindow(it.windowToken, 0)
            pane?.getChildAt(0)?.requestFocus()
            it.clearFocus()
        }
        secondary?.dismiss()
        secondary = null
        dialog?.dismiss()
        dialog = null
    }

    private fun showSecondary(builder: AlertDialog.Builder): AlertDialog {
        secondary?.dismiss()
        val box = builder.create()
        box.setOnDismissListener {
            if (secondary === box) {
                secondary = null
                actions.pickerClosed()
            }
        }
        secondary = box
        box.show()
        return box
    }

    /** Native, local-only drag state. No external drag can supply a row or an order. */
    private data class Drag(val id: String, val oldOrder: List<String>)

    private inner class Rows(
        private val list: ListView,
        private val groups: Button,
        private val filterNote: View,
    ) : BaseAdapter() {
        private var all = prefs.sites
        private var sites = all
        private var currentId = prefs.currentId
        private var query = ""
        private var group: String? = null
        private var drag: Drag? = null
        private var targetId: String? = null
        private var edge = 0
        private var dragX = 0f
        private var dragY = 0f
        private val dp = activity.resources.displayMetrics.density

        private val edgeScroll = object : Runnable {
            override fun run() {
                if (drag == null || edge == 0 || (!isUp && paneRows !== this@Rows)) return
                list.scrollListBy(edge * (12 * dp).toInt().coerceAtLeast(1))
                markTarget()
                list.postDelayed(this, 50)
            }
        }

        val dragging get() = drag != null
        private val canReorder get() = query.isBlank() && group == null && sites.size > 1
        private val isFiltered get() = query.isNotBlank() || group != null

        init {
            list.setOnDragListener { _, event -> onDrag(event) }
        }

        override fun getCount() = sites.size
        override fun getItem(position: Int) = sites[position]
        override fun getItemId(position: Int) = position.toLong()

        fun search(text: String) {
            query = text
            endDrag()
            refresh()
        }

        fun refresh() {
            all = prefs.sites
            currentId = prefs.currentId
            val names = SiteList.groupNames(all)
            if (!group.isNullOrEmpty() && names.none { it.equals(group, ignoreCase = true) }) group = null
            sites = SiteList.visible(all, query, group)
            groups.visibility = if (names.isEmpty() && group == null) View.GONE else View.VISIBLE
            groups.text = when (val selected = group) {
                null -> activity.getString(R.string.all_groups)
                "" -> activity.getString(R.string.ungrouped_sites)
                else -> activity.getString(R.string.group_filter_label, activity.displayLabel(selected))
            }
            filterNote.visibility = if (isFiltered && all.size > 1) View.VISIBLE else View.GONE
            notifyDataSetChanged()
            if (paneRows === this) paneSearch?.visibility =
                if (all.size >= 8 || query.isNotBlank()) View.VISIBLE else View.GONE
        }

        fun chooseGroup() {
            val values = listOf(null, "") + SiteList.groupNames(all)
            val labels = values.map { when (it) {
                null -> activity.getString(R.string.all_groups)
                "" -> activity.getString(R.string.ungrouped_sites)
                else -> activity.getString(R.string.site_group_label, activity.displayLabel(it))
            } }.toTypedArray()
            showSecondary(AlertDialog.Builder(activity)
                .setTitle(R.string.change_group)
                .setSingleChoiceItems(labels, values.indexOfFirst { it.equals(group, ignoreCase = true) }) { box, which ->
                    group = values[which]
                    endDrag()
                    refresh()
                    box.dismiss()
                }
                .setNegativeButton(R.string.cancel, null))
        }

        override fun getView(position: Int, recycled: View?, parent: ViewGroup): View {
            val view = recycled ?: activity.layoutInflater.inflate(R.layout.row_site, parent, false)
            val site = sites[position]
            val current = site.id == currentId
            view.isActivated = site.id == targetId
            view.findViewById<ImageView>(R.id.letter).apply {
                background = GradientDrawable().apply { shape = GradientDrawable.OVAL; setColor(site.argb) }
                clipToOutline = true
                setImageBitmap(SiteIcons.picture(activity, site, (36 * dp).toInt()))
            }
            view.findViewById<TextView>(R.id.name).apply {
                text = activity.displayLabel(site.name)
                typeface = if (current) Typeface.DEFAULT_BOLD else Typeface.DEFAULT
            }
            val address = when {
                AddressReviews.blocks(site.id) -> activity.getString(R.string.address_review_restart_row, activity.displayAddress(Address.display(site.url)))
                site.requiresAddressReview -> activity.getString(R.string.address_review_row, activity.displayAddress(Address.display(site.url)))
                site.externalBrowser -> activity.getString(R.string.external_browser_row, activity.displayAddress(Address.display(site.url)))
                else -> activity.displayAddress(Address.display(site.url))
            }
            view.findViewById<TextView>(R.id.address).text = address
            view.findViewById<View>(R.id.current_site).visibility = if (current) View.VISIBLE else View.GONE
            view.findViewById<TextView>(R.id.site_group).apply {
                visibility = if (site.group == null) View.GONE else View.VISIBLE
                text = site.group?.let { activity.getString(R.string.site_group_label, activity.displayLabel(it)) }.orEmpty()
            }
            view.findViewById<View>(R.id.site_details).apply {
                val label = activity.getString(
                    if (current) R.string.site_row_current_label else R.string.site_row_label,
                    activity.displayLabel(site.name), address,
                )
                contentDescription = site.group?.let { activity.getString(R.string.site_row_group, label, activity.displayLabel(it)) } ?: label
                setOnClickListener { pick(site) }
            }
            view.findViewById<View>(R.id.drag_site).apply {
                visibility = if (canReorder) View.VISIBLE else View.GONE
                contentDescription = activity.getString(R.string.move_site_label, activity.displayLabel(site.name))
                // A tap/keyboard activation exposes equivalent move controls. Long press starts drag.
                setOnClickListener { moveMenu(it, site) }
                setOnLongClickListener { startDrag(it, view, site) }
            }
            view.findViewById<View>(R.id.more).apply {
                contentDescription = activity.getString(R.string.more_for, activity.displayLabel(site.name))
                setOnClickListener { menu(it, site) }
            }
            return view
        }

        fun pick(site: Site) {
            val latest = prefs.site(site.id) ?: return refresh()
            hide()
            actions.pick(latest)
        }

        private fun showPopup(menu: PopupMenu) {
            popup?.dismiss()
            popup = menu
            menu.setOnDismissListener {
                if (popup === menu) {
                    popup = null
                    actions.pickerClosed()
                }
            }
            menu.show()
        }

        private fun menu(anchor: View, site: Site) = showPopup(PopupMenu(activity, anchor).apply {
            fun item(title: Int, act: () -> Unit) =
                menu.add(Menu.NONE, Menu.NONE, Menu.NONE, title).setOnMenuItemClickListener { act(); true }
            item(R.string.start_page) { hide(); actions.startPage(site) }
            item(R.string.edit_site) { hide(); actions.edit(site) }
            item(R.string.change_group) { editGroup(site) }
            item(R.string.add_to_home) { prefs.site(site.id)?.let { HomeScreen.add(activity, it) } }
            addMoveItems(menu, site)
            item(R.string.delete_site) { hide(); actions.delete(site) }
        })

        private fun moveMenu(anchor: View, site: Site) = showPopup(PopupMenu(activity, anchor).apply {
            addMoveItems(menu, site)
        })

        private fun addMoveItems(menu: Menu, site: Site) {
            if (!canReorder) return
            val position = all.indexOfFirst { it.id == site.id }
            if (position > 0) menu.add(R.string.move_up).setOnMenuItemClickListener { move(site, -1); true }
            if (position in 0 until all.lastIndex) menu.add(R.string.move_down).setOnMenuItemClickListener { move(site, 1); true }
        }

        private fun editGroup(site: Site) {
            val field = EditText(activity).apply {
                hint = activity.getString(R.string.group_name_hint)
                setSingleLine(true)
                inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_FLAG_NO_SUGGESTIONS
                imeOptions = EditorInfo.IME_ACTION_DONE or EditorInfo.IME_FLAG_NO_PERSONALIZED_LEARNING
                filters = arrayOf(InputFilter.LengthFilter(Site.MAX_GROUP))
                setText(site.group.orEmpty())
                setSelection(text.length)
                importantForAutofill = View.IMPORTANT_FOR_AUTOFILL_NO
            }
            val box = showSecondary(AlertDialog.Builder(activity)
                .setTitle(R.string.change_group)
                .setView(field)
                .setPositiveButton(R.string.save, null)
                .setNegativeButton(R.string.cancel, null))
            box.getButton(AlertDialog.BUTTON_POSITIVE).setOnClickListener {
                if (AddressReviews.uncertain) {
                    field.error = activity.getString(R.string.address_review_restart)
                    return@setOnClickListener
                }
                val before = prefs.sites
                val latest = before.firstOrNull { it.id == site.id } ?: run { box.dismiss(); refresh(); return@setOnClickListener }
                val cleaned = Site.cleanGroup(field.text.toString())
                val canonical = SiteList.groupNames(before).firstOrNull { it.equals(cleaned, ignoreCase = true) } ?: cleaned
                val after = SiteList.put(before, latest.copy(group = canonical))
                val limit = SiteFile.changeLimit(before, after)
                if (limit != null) {
                    field.error = activity.getString(limit.messageRes())
                } else {
                    prefs.sites = after
                    box.dismiss()
                    refresh()
                }
            }
        }

        private fun move(site: Site, by: Int) {
            if (!canReorder) return
            val before = prefs.sites
            val after = SiteList.move(before, site.id, by)
            saveOrder(before, after, site.id)
        }

        private fun saveOrder(before: List<Site>, after: List<Site>, id: String) {
            if (before == after) return
            if (AddressReviews.uncertain) {
                android.widget.Toast.makeText(activity, R.string.address_review_restart, android.widget.Toast.LENGTH_LONG).show()
                return
            }
            prefs.sites = after // Order alone cannot increase list size, change ids, or change credentials.
            refresh()
            val position = after.indexOfFirst { it.id == id }
            if (position >= 0) {
                list.announceForAccessibility(activity.getString(R.string.site_order_changed, activity.displayLabel(after[position].name), position + 1))
            }
        }

        private fun startDrag(handle: View, row: View, site: Site): Boolean {
            if (!canReorder || drag != null) return false
            val order = prefs.sites.map { it.id }
            if (order != all.map { it.id } || site.id !in order) return false
            val token = Drag(site.id, order)
            drag = token
            // No address/name in the drag payload, no DRAG_FLAG_GLOBAL or URI grants.
            val started = handle.startDragAndDrop(ClipData.newPlainText("", ""), View.DragShadowBuilder(row), token, 0)
            if (!started) endDrag()
            return started
        }

        private fun onDrag(event: DragEvent): Boolean {
            val token = drag ?: return false
            if (event.localState !== token || !canReorder) return false
            when (event.action) {
                DragEvent.ACTION_DRAG_STARTED -> return true
                DragEvent.ACTION_DRAG_LOCATION -> {
                    dragX = event.x
                    dragY = event.y
                    markTarget()
                    val band = minOf(48 * dp, list.height / 4f)
                    val direction = when {
                        dragY < band -> -1
                        dragY > list.height - band -> 1
                        else -> 0
                    }
                    if (direction != edge) {
                        list.removeCallbacks(edgeScroll)
                        edge = direction
                        if (edge != 0) list.post(edgeScroll)
                    }
                }
                DragEvent.ACTION_DROP -> {
                    dragX = event.x
                    dragY = event.y
                    markTarget()
                    val target = targetId
                    val before = prefs.sites
                    endDrag()
                    if (target != null && before.map { it.id } == token.oldOrder) {
                        val after = SiteList.moveTo(before, token.id, target)
                        saveOrder(before, after, token.id)
                        return true
                    }
                    return false
                }
                DragEvent.ACTION_DRAG_EXITED -> {
                    list.removeCallbacks(edgeScroll)
                    edge = 0
                    highlight(null)
                }
                DragEvent.ACTION_DRAG_ENDED -> endDrag()
            }
            return true
        }

        private fun markTarget() {
            val position = list.pointToPosition(dragX.toInt(), dragY.toInt())
            highlight(sites.getOrNull(position)?.id)
        }

        private fun highlight(id: String?) {
            if (targetId == id) return
            targetId = id
            for (i in 0 until list.childCount) {
                list.getChildAt(i)?.isActivated = sites.getOrNull(list.firstVisiblePosition + i)?.id == id
            }
        }

        fun cancelDrag() {
            val active = drag != null
            // Clear native token before cancellation so a late drop cannot reorder.
            endDrag()
            if (active) list.cancelDragAndDrop()
        }

        fun endDrag() {
            list.removeCallbacks(edgeScroll)
            edge = 0
            val wasDragging = drag != null
            drag = null
            highlight(null)
            if (wasDragging) actions.pickerClosed()
        }
    }

}

/** Changing the list, with everything that hangs on it. Used by the list, the edit screen and import. */
object SiteChanges {
    // Owned by the live MainActivity; browser-mode changes can close a paused
    // background page immediately, even if the user stays in the editor.
    internal var closeBrowserTabs: ((Set<String>) -> Unit)? = null

    /** Asks before removing [site]. */
    fun remove(activity: Activity, prefs: Prefs, site: Site, done: () -> Unit) {
        AlertDialog.Builder(activity)
            .setTitle(activity.getString(R.string.delete_title, activity.displayLabel(site.name)))
            .setMessage(R.string.delete_message)
            .setPositiveButton(R.string.delete_site) { _, _ ->
                val current = prefs.sites
                if (current.firstOrNull { it.id == site.id } != site) {
                    android.widget.Toast.makeText(activity, R.string.site_icon_changed, android.widget.Toast.LENGTH_LONG).show()
                } else {
                    if (listChanged(activity, prefs, SiteList.remove(current, site.id))) done()
                }
            }
            .setNegativeButton(R.string.cancel, null)
            .show()
    }

    /** The sole origin-changing write path. Validate before storage or credential side effects. */
    fun listChanged(activity: Activity, prefs: Prefs, sites: List<Site>, reviewed: Set<String> = emptySet()): Boolean {
        val before = prefs.sites
        fun refuse(message: Int): Boolean {
            android.widget.Toast.makeText(activity, message, android.widget.Toast.LENGTH_LONG).show()
            return false
        }
        if (AddressReviews.uncertain) return refuse(R.string.address_review_restart)
        AddressChanges.refusal(before, sites, reviewed, Profiles.supported)?.let { return refuse(it.messageRes()) }
        val previous = before.associateBy { it.id }
        val correcting = sites.filter { candidate ->
            previous[candidate.id]?.let { it.requiresAddressReview && it.url != candidate.url } == true
        }
        if (correcting.size > 1) return refuse(R.string.address_review_text)
        if (correcting.isNotEmpty()) {
            val id = correcting.single().id
            // Don't rotate or clean up an old profile until the new identity is durable.
            val fresh = try { Profiles.freshStorage(before) } catch (_: Exception) { null }
                ?: return refuse(R.string.address_review_save_failed)
            val old = previous.getValue(id)
            val new = correcting.single()
            if (!AddressReviews.begin(id, Address.protectedOrigins(old.url) + Address.protectedOrigins(new.url)))
                return refuse(R.string.address_review_restart)
            // Block before the SharedPreferences memory snapshot can change. If
            // transaction/rollback is uncertain, keep this tombstone until restart.
            val erases = try {
                val destination = requireNotNull(Address.parse(new.url))
                val feed = FeedKeys(activity).prepareAddressCorrection(id)
                val login = LoginStore(activity).prepareDestinationCorrection(destination)
                if (feed != null && login != null) CorrectionErases(listOf(feed, login)) else null
            } catch (_: Exception) { null }
            val result = if (erases == null) ResetWrite.Result.FAILED else when (erases.clear()) {
                CorrectionErases.Result.FAILED -> ResetWrite.Result.FAILED
                CorrectionErases.Result.UNCERTAIN -> ResetWrite.Result.UNCERTAIN
                CorrectionErases.Result.CLEARED -> {
                    val saved = try { prefs.correctLegacyAddress(before, sites, id, fresh) }
                        catch (_: Exception) { ResetWrite.Result.UNCERTAIN }
                    // Never restore destination grants after an uncertain list write:
                    // it may already have published the corrected identity. The old
                    // ciphertext is restored only when the list rollback is confirmed.
                    if (saved == ResetWrite.Result.FAILED && !erases.restore()) ResetWrite.Result.UNCERTAIN
                    else saved
                }
            }
            AddressReviews.finish(id, result)
            if (result == ResetWrite.Result.UNCERTAIN) closeBrowserTabs?.invoke(setOf(id))
            when (result) {
                ResetWrite.Result.FAILED -> return refuse(R.string.address_review_save_failed)
                ResetWrite.Result.UNCERTAIN -> return refuse(R.string.address_review_save_uncertain)
                ResetWrite.Result.ROTATED_PROTECTED -> android.widget.Toast.makeText(
                    activity, R.string.address_review_cleanup_later, android.widget.Toast.LENGTH_LONG).show()
                ResetWrite.Result.ROTATED -> Unit
            }
        } else prefs.sites = sites
        val persisted = prefs.sites
        closeBrowserTabs?.invoke(persisted.filter { it.externalBrowser || it.addressInactive }.mapTo(mutableSetOf()) { it.id })
        val cleanup = PostCorrectionCleanup.plan(correcting.singleOrNull()?.let { previous.getValue(it.id) }, persisted)
        if (cleanup.normalMaintenance) {
            // Preserve the normal edit/import/delete maintenance behavior.
            val left = before.map { it.url } - persisted.map { it.url }.toSet()
            if (left.isNotEmpty()) LoginStore(activity).forget { scope -> left.any { scope.isFor(it) } && persisted.none { scope.isFor(it.url) } }
            Profiles.removeUnused(prefs)
        } else cleanup.retireProfile?.let { storage ->
            // Corrected ID feed keys and destination HTTP login scopes were
            // already erased durably before publication. Leave any old-source
            // orphan encrypted under its obsolete scope for normal maintenance.
            // Do not clear the global WebView auth DB or sweep other profiles.
            val cleanupAllowed = storage !in prefs.protectedResetStorage
            val retired = Profiles.retireStorage(storage, persisted, cleanupAllowed)
            if (cleanupAllowed && retired != Profiles.Retirement.REQUESTED) android.widget.Toast.makeText(
                activity, R.string.address_review_cleanup_pending, android.widget.Toast.LENGTH_LONG).show()
        }
        // Do not delete image files after asynchronous preferences apply; cold startup reconciles.
        HomeScreen.listChanged(activity, persisted)
        if (cleanup.normalMaintenance) FeedKeys(activity).keepOnly(persisted)
        Alerts.listChanged(activity, persisted)
        WebNotes.listChanged(activity, persisted)
        return true
    }
}
