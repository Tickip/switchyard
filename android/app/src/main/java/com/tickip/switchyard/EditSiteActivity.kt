package com.tickip.switchyard

import android.app.Activity
import android.os.Bundle
import android.view.View
import android.widget.Button
import android.widget.EditText
import android.widget.Switch
import android.widget.TextView
import android.widget.Toast

/** Adds a site, or changes one when given its id. */
class EditSiteActivity : Activity() {
    private lateinit var prefs: Prefs

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContentView(R.layout.activity_edit)
        prefs = Prefs(this)
        val id = intent.getStringExtra(HomeScreen.EXTRA_SITE_ID)
        val site = prefs.site(id)
        if (id != null && site == null) return finish()

        val name = findViewById<EditText>(R.id.name)
        val address = findViewById<EditText>(R.id.address)
        val login = findViewById<EditText>(R.id.login_page)
        val pull = findViewById<Switch>(R.id.pull)
        findViewById<TextView>(R.id.title).setText(if (site == null) R.string.add_site else R.string.edit_site)
        if (prefs.sites.isEmpty()) findViewById<View>(R.id.first_run).visibility = View.VISIBLE
        if (savedInstanceState == null && site != null) {
            name.setText(site.name)
            address.setText(site.url)
            login.setText(site.loginUrl ?: "")
            pull.isChecked = site.pullToRefresh
        }
        findViewById<Button>(R.id.save).setOnClickListener {
            save(site, name.text.toString(), address.text.toString(), login.text.toString(), pull.isChecked)
        }
        if (site != null) setUpExtras(site)
    }

    private fun save(old: Site?, name: String, address: String, login: String, pull: Boolean) {
        val error = findViewById<TextView>(R.id.error)
        fun say(text: String) {
            error.text = text
            error.visibility = View.VISIBLE
        }
        val url = Address.normalize(address) ?: return say(getString(R.string.bad_address))
        val loginUrl = when (val page = Address.loginPage(login, url)) {
            is Address.LoginPage.Ok -> page.url
            Address.LoginPage.Invalid -> return say(getString(R.string.bad_login_page))
            Address.LoginPage.OtherSite -> return say(getString(R.string.login_page_elsewhere, Address.parse(url)!!.base))
        }
        val sites = prefs.sites
        val site = Site(
            id = old?.id ?: Prefs.newId(),
            name = Site.cleanName(name).ifEmpty { Address.display(url).take(Site.MAX_NAME) },
            url = url,
            loginUrl = loginUrl,
            pullToRefresh = pull,
            color = old?.color ?: SiteList.nextColor(sites),
        )
        SiteChanges.listChanged(this, prefs, SiteList.put(sites, site))
        if (old == null) prefs.currentId = site.id
        finish()
    }

    private fun setUpExtras(site: Site) {
        findViewById<View>(R.id.extras).visibility = View.VISIBLE
        findViewById<Button>(R.id.add_to_home).setOnClickListener { HomeScreen.add(this, site) }
        findViewById<Button>(R.id.delete).setOnClickListener { SiteChanges.remove(this, prefs, site) { finish() } }
        val logins = LoginStore(this)
        val forget = findViewById<Button>(R.id.forget_login)
        forget.visibility = if (logins.hasAny { it.isFor(site.url) }) View.VISIBLE else View.GONE
        forget.setOnClickListener {
            logins.forget { it.isFor(site.url) }
            forget.visibility = View.GONE
            Toast.makeText(this, R.string.login_forgotten, Toast.LENGTH_LONG).show()
        }
    }
}
