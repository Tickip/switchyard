package com.tickip.switchyard

import android.app.Activity
import android.app.AlertDialog
import android.content.ActivityNotFoundException
import android.content.ClipData
import android.content.ClipboardManager
import android.content.Intent
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.os.CancellationSignal
import android.os.ParcelFileDescriptor
import android.os.PersistableBundle
import android.print.PageRange
import android.print.PrintAttributes
import android.print.PrintDocumentAdapter
import android.print.PrintManager
import android.text.Editable
import android.text.TextWatcher
import android.view.View
import android.view.inputmethod.EditorInfo
import android.view.inputmethod.InputMethodManager
import android.widget.EditText
import android.widget.LinearLayout
import android.widget.TextView
import android.widget.Toast

/** Native controls for the visible, loaded page. No web script can invoke these actions. */
class PageTools(
    private val activity: Activity,
    private val current: () -> SiteTab?,
    private val openOutside: (Uri) -> Unit,
    private val confirmFullscreen: (SiteTab, Long, String) -> Boolean,
) {
    private data class Page(val tab: SiteTab, val address: PageAddress, val generation: Long)

    private lateinit var toolbar: LinearLayout
    private lateinit var name: TextView
    private lateinit var menuButton: View
    private lateinit var panel: View
    private lateinit var query: EditText
    private lateinit var count: TextView
    private lateinit var previous: View
    private lateinit var next: View
    private val input = activity.getSystemService(InputMethodManager::class.java)
    private var menu: AlertDialog? = null
    private var menuPage: Page? = null
    private var contextMenuStamp: ContextStamp? = null
    private var findPage: Page? = null
    private var printToken: Any? = null
    private var printPage: Page? = null
    // Keep the actual adapter owner through onFinish even when navigation invalidates its data.
    private var printOwner: SiteTab? = null
    fun ownsPrint(tab: SiteTab): Boolean = printToken != null && printOwner === tab
    private var printAdapter: PrintDocumentAdapter? = null

    val isMenuUp: Boolean get() = menu?.isShowing == true

    init { bind() }

    /** Native controls are reinflated, but an active print job still owns the same WebView. */
    fun rebind() {
        dismiss()
        bind()
        update()
    }

    private fun bind() {
        toolbar = activity.findViewById(R.id.page_toolbar)
        name = activity.findViewById(R.id.page_site_name)
        menuButton = activity.findViewById(R.id.page_menu)
        panel = activity.findViewById(R.id.find_panel)
        query = panel.findViewById(R.id.find_query)
        count = panel.findViewById(R.id.find_count)
        previous = panel.findViewById(R.id.find_previous)
        next = panel.findViewById(R.id.find_next)
        // At large text sizes the site name and menu should not fight for a narrow row.
        if (activity.resources.configuration.fontScale >= 1.5f) {
            toolbar.orientation = LinearLayout.VERTICAL
            name.layoutParams = LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT)
            menuButton.layoutParams = LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT)
        }
        menuButton.setOnClickListener { showMenu() }
        panel.findViewById<View>(R.id.find_close).setOnClickListener { closeFind() }
        previous.setOnClickListener { moveMatch(false) }
        next.setOnClickListener { moveMatch(true) }
        query.setOnEditorActionListener { _, action, _ ->
            if (action != EditorInfo.IME_ACTION_SEARCH) false
            else {
                input?.hideSoftInputFromWindow(query.windowToken, 0)
                true
            }
        }
        query.addTextChangedListener(object : TextWatcher {
            override fun beforeTextChanged(s: CharSequence?, start: Int, count: Int, after: Int) = Unit
            override fun onTextChanged(s: CharSequence?, start: Int, before: Int, count: Int) = search(s?.toString().orEmpty())
            override fun afterTextChanged(s: Editable?) = Unit
        })
    }

    private fun snapshot(): Page? {
        val tab = current()?.takeIf { it.pageToolsReady && it.isCurrent() } ?: return null
        return Page(tab, PageAddress.from(tab.web.url, tab.site.url) ?: return null, tab.pageToolsGeneration)
    }

    fun update() {
        val tab = current()
        val page = snapshot()
        toolbar.visibility = if (tab == null) View.GONE else View.VISIBLE
        name.text = activity.displayLabel(tab?.site?.name)
        menuButton.isEnabled = page != null
        if (menuPage != null && (menuPage != page ||
                contextMenuStamp?.let { it != page?.tab?.contextStamp() } == true)) dismissMenu()
        if (findPage != null && findPage != page) closeFind()
        if (printPage != page) printPage = null
    }

    fun dismissMenu() {
        menuPage = null
        contextMenuStamp = null
        menu?.dismiss()
        menu = null
    }

    fun dismiss() {
        dismissMenu()
        closeFind()
    }

    private fun showMenu() {
        if (activity.isFinishing || isMenuUp) return
        val page = snapshot() ?: return
        val view = activity.layoutInflater.inflate(R.layout.dialog_page_tools, null)
        view.findViewById<TextView>(R.id.page_url).text = page.address.url
        view.findViewById<View>(R.id.page_other_address).visibility =
            if (page.address.otherOrigin) View.VISIBLE else View.GONE
        menuPage = page
        val box = AlertDialog.Builder(activity)
            .setTitle(R.string.page_tools)
            .setView(view)
            .setNegativeButton(R.string.close, null)
            .create()
        box.setOnDismissListener {
            if (menu === box) { menu = null; menuPage = null; contextMenuStamp = null }
        }
        menu = box

        fun action(id: Int, run: () -> Unit) {
            view.findViewById<View>(id).setOnClickListener {
                val stillCurrent = (snapshot() == page)
                dismissMenu()
                if (stillCurrent) run() else say(R.string.page_address_changed)
            }
        }
        action(R.id.page_copy) { copy(page.address.url) }
        action(R.id.page_share) { share(page.address.url) }
        action(R.id.page_browser) { openOutside(Uri.parse(page.address.url)) }
        action(R.id.page_find) { startFind(page) }
        action(R.id.page_print) { print(page) }
        // Assistive technologies can invoke WebView virtual controls without native touch/key events.
        // A native confirmation gives one tightly scoped grant instead of weakening the gate.
        view.findViewById<View>(R.id.page_allow_fullscreen).isEnabled = !page.address.otherOrigin
        action(R.id.page_allow_fullscreen) { askFullscreen(page) }
        box.show()
    }

    /** A native long-press menu, bound to the exact hit and foreground document. */
    fun showContext(tab: SiteTab, target: ContextTarget): Boolean {
        if (activity.isFinishing || activity.isDestroyed || isMenuUp) return false
        val page = snapshot()?.takeIf { it.tab === tab } ?: return false
        val stamp = tab.contextStamp() ?: return false
        val view = activity.layoutInflater.inflate(R.layout.dialog_context_tools, null)
        view.findViewById<TextView>(R.id.context_url).text = target.url
        view.findViewById<View>(R.id.context_other).visibility =
            if (!Address.sameOrigin(target.url, stamp.site.url)) View.VISIBLE else View.GONE
        val isLink = target is ContextTarget.Link
        for (id in listOf(R.id.context_copy, R.id.context_share, R.id.context_browser))
            view.findViewById<View>(id).visibility = if (isLink) View.VISIBLE else View.GONE
        for (id in listOf(R.id.context_save_image, R.id.context_share_image))
            view.findViewById<View>(id).visibility = if (isLink) View.GONE else View.VISIBLE
        menuPage = page
        contextMenuStamp = stamp
        val box = AlertDialog.Builder(activity)
            .setTitle(if (isLink) R.string.context_link else R.string.context_picture)
            .setView(view)
            .setNegativeButton(R.string.cancel, null)
            .create()
        box.setOnDismissListener { if (menu === box) { menu = null; menuPage = null; contextMenuStamp = null } }
        menu = box
        fun action(id: Int, run: () -> Unit) {
            view.findViewById<View>(id).apply {
                filterTouchesWhenObscured = true
                isEnabled = false
                postDelayed({ if (menu === box) isEnabled = true }, 700)
                setOnClickListener {
                    val valid = menu === box && contextCurrent(page, stamp)
                    dismissMenu()
                    if (valid) run() else say(R.string.context_changed)
                }
            }
        }
        if (target is ContextTarget.Link) {
            action(R.id.context_copy) { copy(target.url) }
            action(R.id.context_share) { share(target.url) }
            action(R.id.context_browser) { confirmContextBrowser(page, stamp, target) }
        } else if (target is ContextTarget.Picture) {
            action(R.id.context_save_image) { tab.offerPicture(target, stamp, share = false) }
            action(R.id.context_share_image) { tab.offerPicture(target, stamp, share = true) }
        }
        box.show()
        return true
    }

    private fun contextCurrent(page: Page, stamp: ContextStamp): Boolean =
        !activity.isFinishing && !activity.isDestroyed && snapshot() == page && page.tab.contextStamp() == stamp

    /** Default to the hit link origin; sending its path/query/fragment is a distinct confirmation. */
    private fun confirmContextBrowser(page: Page, stamp: ContextStamp, target: ContextTarget.Link) {
        if (!contextCurrent(page, stamp)) return say(R.string.context_changed)
        val offer = BrowserOpening.offer(stamp.site.copy(url = target.url))
            ?: return say(R.string.external_browser_invalid)
        fun send(url: String) {
            val valid = menuPage == page && menu?.isShowing == true && contextCurrent(page, stamp)
            dismissMenu()
            if (!valid) say(R.string.context_changed)
            else if (!ExternalBrowser.launch(activity, url)) say(R.string.external_browser_missing)
        }
        fun text(url: String, exact: Boolean) = buildString {
            append(activity.getString(R.string.external_browser_address, activity.displayAddress(url)))
            append("\n\n").append(activity.getString(R.string.external_browser_privacy))
            if (exact) append("\n\n").append(activity.getString(R.string.context_exact_warning))
            if (!Address.isHttps(url)) append("\n\n").append(activity.getString(R.string.external_browser_http_warning))
        }
        fun confirm(url: String, exact: Boolean) {
            if (!contextCurrent(page, stamp)) return say(R.string.context_changed)
            menuPage = page
            contextMenuStamp = stamp
            val builder = AlertDialog.Builder(activity)
                .setTitle(if (exact) R.string.context_exact_title else R.string.context_browser_title)
                .setMessage(text(url, exact))
                .setPositiveButton(R.string.external_browser_open) { _, _ -> send(url) }
                .setNegativeButton(R.string.cancel, null)
            if (!exact) offer.saved?.let { full ->
                builder.setNeutralButton(R.string.context_exact) { _, _ -> confirm(full, true) }
            }
            val box = builder.create()
            box.setOnDismissListener { if (menu === box) { menu = null; menuPage = null; contextMenuStamp = null } }
            menu = box
            box.show()
            box.holdYes()
            box.getButton(AlertDialog.BUTTON_POSITIVE)?.filterTouchesWhenObscured = true
            box.getButton(AlertDialog.BUTTON_NEUTRAL)?.filterTouchesWhenObscured = true
        }
        confirm(offer.root, false)
    }

    private fun askFullscreen(page: Page) {
        if (page.address.otherOrigin || snapshot() != page) return say(R.string.page_address_changed)
        closeFind()
        menuPage = page
        val box = AlertDialog.Builder(activity)
            .setTitle(R.string.fullscreen_allow_title)
            .setMessage(R.string.fullscreen_allow_message)
            .setPositiveButton(R.string.fullscreen_allow_confirm) { _, _ ->
                val stillCurrent = menuPage == page && snapshot() == page
                dismissMenu()
                if (stillCurrent && confirmFullscreen(page.tab, page.generation, page.address.url)) {
                    page.tab.web.requestFocus()
                    say(R.string.fullscreen_allow_ready)
                } else say(R.string.page_address_changed)
            }
            .setNegativeButton(R.string.cancel, null)
            .create()
        box.setOnDismissListener {
            if (menu === box) { menu = null; menuPage = null; contextMenuStamp = null }
        }
        menu = box
        box.show()
    }

    private fun copy(url: String) {
        val clipboard = activity.getSystemService(ClipboardManager::class.java) ?: return
        val clip = ClipData.newPlainText(activity.getString(R.string.address_label), url)
        // Query strings and fragments can contain tokens. Don't show a system clipboard preview.
        clip.description.extras = PersistableBundle().apply { putBoolean("android.content.extra.IS_SENSITIVE", true) }
        clipboard.setPrimaryClip(clip)
        if (Build.VERSION.SDK_INT < 33) say(R.string.page_copied)
    }

    private fun share(url: String) {
        val share = Intent(Intent.ACTION_SEND).setType("text/plain").putExtra(Intent.EXTRA_TEXT, url)
        try {
            activity.startActivity(Intent.createChooser(share, activity.getString(R.string.page_share)))
        } catch (_: ActivityNotFoundException) {
            say(R.string.page_share_failed)
        } catch (_: SecurityException) {
            say(R.string.page_share_failed)
        }
    }

    private fun startFind(page: Page) {
        closeFind()
        if (snapshot() != page) return
        findPage = page
        panel.visibility = View.VISIBLE
        previous.isEnabled = false
        next.isEnabled = false
        count.text = ""
        query.requestFocus()
        query.post { if (findPage == page) input?.showSoftInput(query, InputMethodManager.SHOW_IMPLICIT) }
    }

    private fun search(text: String) {
        val page = findPage ?: return
        if (snapshot() != page) { closeFind(); return }
        val web = page.tab.web
        web.setFindListener(null)
        web.clearMatches()
        previous.isEnabled = false
        next.isEnabled = false
        if (text.isEmpty()) { count.text = ""; return }
        count.setText(R.string.page_find_searching)
        web.setFindListener { active, matches, done ->
            if (findPage == page && query.text.toString() == text && snapshot() == page && done) {
                count.text = if (matches == 0) activity.getString(R.string.page_find_none)
                    else activity.getString(R.string.page_find_count, active + 1, matches)
                previous.isEnabled = matches > 0
                next.isEnabled = matches > 0
            }
        }
        web.findAllAsync(text)
    }

    private fun moveMatch(forward: Boolean) {
        val page = findPage ?: return
        if (snapshot() != page) { closeFind(); return }
        input?.hideSoftInputFromWindow(query.windowToken, 0)
        page.tab.web.findNext(forward)
    }

    /** A crashed WebView must not receive any further find API calls. */
    fun dismissDeadPage() {
        dismissMenu()
        closeFind(clearWeb = false)
        printPage = null
    }

    fun closeFind(clearWeb: Boolean = true): Boolean {
        val page = findPage ?: return false
        findPage = null
        if (clearWeb) {
            page.tab.web.setFindListener(null)
            page.tab.web.clearMatches()
        }
        query.setText("")
        count.text = ""
        input?.hideSoftInputFromWindow(query.windowToken, 0)
        query.clearFocus()
        panel.visibility = View.GONE
        if (clearWeb && current() === page.tab) page.tab.web.requestFocus()
        return true
    }

    /** Use the same loaded WebView, including the user's signed-in session and current form.
     * Do not load a second copy of the URL, or inject a window.print bridge into a website.
     * Abort a preview if navigation or a site switch invalidates the selected document. */
    private fun print(page: Page) {
        closeFind()
        if (snapshot() != page) { say(R.string.page_address_changed); return }
        if (printToken != null) { say(R.string.page_print_busy); return }
        val manager = activity.getSystemService(PrintManager::class.java) ?: return say(R.string.page_print_failed)
        val jobName = activity.getString(R.string.page_print_name)
        val token = Any()
        printToken = token
        printPage = page
        printOwner = page.tab
        fun valid() = printPage == page && snapshot() == page
        try {
            val delegate = page.tab.web.createPrintDocumentAdapter(jobName)
            val adapter = object : PrintDocumentAdapter() {
                override fun onStart() = delegate.onStart()
                override fun onLayout(old: PrintAttributes?, new: PrintAttributes, signal: CancellationSignal,
                                      result: LayoutResultCallback, extras: Bundle?) {
                    when {
                        signal.isCanceled -> result.onLayoutCancelled()
                        !valid() -> result.onLayoutFailed(activity.getString(R.string.page_address_changed))
                        else -> delegate.onLayout(old, new, signal, result, extras)
                    }
                }

                override fun onWrite(pages: Array<out PageRange>, destination: ParcelFileDescriptor,
                                     signal: CancellationSignal, result: WriteResultCallback) {
                    if (valid() && !signal.isCanceled) delegate.onWrite(pages, destination, signal, result)
                    else {
                        runCatching { destination.close() }
                        if (signal.isCanceled) result.onWriteCancelled()
                        else result.onWriteFailed(activity.getString(R.string.page_address_changed))
                    }
                }

                override fun onFinish() {
                    try { delegate.onFinish() } finally {
                        if (printToken === token) { printToken = null; printPage = null; printOwner = null; printAdapter = null }
                    }
                }
            }
            printAdapter = adapter // Retain the adapter while Android renders the print preview.
            if (manager.print(jobName, adapter, PrintAttributes.Builder().build()) == null) {
                printToken = null
                printPage = null
                printOwner = null
                printAdapter = null
                say(R.string.page_print_failed)
            }
        } catch (_: RuntimeException) {
            printToken = null
            printPage = null
            printOwner = null
            printAdapter = null
            say(R.string.page_print_failed)
        }
    }

    private fun say(message: Int) = Toast.makeText(activity, message, Toast.LENGTH_SHORT).show()
}
