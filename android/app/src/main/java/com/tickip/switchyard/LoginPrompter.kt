package com.tickip.switchyard

import android.app.Activity
import android.app.AlertDialog
import android.view.View
import android.widget.CheckBox
import android.widget.EditText
import android.widget.TextView
import android.widget.Toast

/**
 * The username and password box. It works the same for a page and for
 * what a page loads in the background; see [LoginQueue] for how requests share it. When a
 * saved login only needs a yes (see [LoginsInUse.maySend]), it is filled in already.
 */
class LoginPrompter(private val activity: Activity, private val logins: LoginStore) {
    private var dialog: AlertDialog? = null
    val isUp: Boolean get() = dialog != null

    /** Shows the box for the next waiting login of [tab], unless one is up already. */
    fun showNext(tab: SiteTab) {
        if (dialog != null || activity.isFinishing || !tab.isCurrent()) return
        val (key, wasWrong) = tab.popupLogins.next() ?: return
        val scope = key.scope
        val secure = Address.isHttps(tab.site.url)
        val saved = scope?.let { logins.find(it) }
        val filled = saved != null && !wasWrong && !logins.wasRefused(scope)
        // Another entry of the same site got its yes while this one waited.
        if (filled && logins.toSend(scope!!, secure) != null) {
            tab.popupLogins.answer(key).forEach { it.proceed(saved!!.user, saved.password) }
            return showNext(tab)
        }
        val view = View.inflate(activity, R.layout.dialog_login, null)
        val user = view.findViewById<EditText>(R.id.user)
        val password = view.findViewById<EditText>(R.id.password)
        val remember = view.findViewById<CheckBox>(R.id.remember)
        val where = if (scope == null) key.host else "${scope.host}:${scope.port}"
        view.findViewById<TextView>(R.id.message).text =
            if (filled) activity.getString(R.string.login_filled, activity.displayLabel(tab.site.name), activity.displayAddress(Address.parse(tab.site.url)!!.base))
            else activity.getString(if (wasWrong) R.string.login_wrong else if (scope == null) R.string.login_unsure else R.string.login_message, activity.displayAddress(where))
        user.setText(saved?.user ?: "")
        remember.isChecked = scope != null && logins.isRemembered(scope)
        // Without a certain port there is nothing safe to tie the login to.
        if (scope == null) remember.visibility = View.GONE
        if (filled) {
            password.setText(saved!!.password)
            view.importantForAutofill = View.IMPORTANT_FOR_AUTOFILL_NO_EXCLUDE_DESCENDANTS
        } else if (saved != null) password.requestFocus()
        val remembered = remember.isChecked

        dialog = AlertDialog.Builder(activity)
            .setTitle(R.string.login_title)
            .setView(view)
            .setPositiveButton(R.string.login_go) { _, _ ->
                if (!tab.isCurrent()) {
                    dialog = null
                    return@setPositiveButton
                }
                val login = Login(user.text.toString(), password.text.toString())
                if (filled && login == saved && remember.isChecked == remembered) {
                    logins.approve(scope!!, login)
                } else if (scope != null && !logins.save(scope, login, remember.isChecked, secure)) {
                    Toast.makeText(activity, R.string.login_not_saved, Toast.LENGTH_LONG).show()
                }
                dialog = null
                tab.popupLogins.answer(key).forEach { it.proceed(login.user, login.password) }
                showNext(tab)
            }
            .setNegativeButton(R.string.cancel) { d, _ -> d.cancel() }
            .setOnCancelListener {
                dialog = null
                tab.popupLogins.cancel(key).forEach { it.cancel() }
                showNext(tab)
            }
            .show()
        if (filled) dialog?.holdYes()
    }

    /** Takes the box away without answering; it comes back with the site. */
    fun hide() {
        dialog?.dismiss()
        dialog = null
    }
}
