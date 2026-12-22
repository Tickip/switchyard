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
 * what a page loads in the background; see [LoginQueue] for how requests share it.
 */
class LoginPrompter(private val activity: Activity, private val logins: LoginStore) {
    private var dialog: AlertDialog? = null
    val isUp: Boolean get() = dialog != null

    /** Shows the box for the next waiting login of [tab], unless one is up already. */
    fun showNext(tab: SiteTab) {
        if (dialog != null || activity.isFinishing) return
        val (key, wasWrong) = tab.popupLogins.next() ?: return
        val scope = key.scope
        val saved = scope?.let { logins.find(it) }
        val view = View.inflate(activity, R.layout.dialog_login, null)
        val user = view.findViewById<EditText>(R.id.user)
        val password = view.findViewById<EditText>(R.id.password)
        val remember = view.findViewById<CheckBox>(R.id.remember)
        val where = if (scope == null) key.host else "${scope.host}:${scope.port}"
        view.findViewById<TextView>(R.id.message).text = activity.getString(
            if (wasWrong) R.string.login_wrong else if (scope == null) R.string.login_unsure else R.string.login_message, where,
        )
        user.setText(saved?.user ?: "")
        remember.isChecked = scope != null && logins.isRemembered(scope)
        // Without a certain port there is nothing safe to tie the login to.
        if (scope == null) remember.visibility = View.GONE
        if (saved != null) password.requestFocus()

        dialog = AlertDialog.Builder(activity)
            .setTitle(R.string.login_title)
            .setView(view)
            .setPositiveButton(R.string.login_go) { _, _ ->
                val login = Login(user.text.toString(), password.text.toString())
                if (scope != null && !logins.save(scope, login, remember.isChecked)) {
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
    }

    /** Takes the box away without answering; it comes back with the site. */
    fun hide() {
        dialog?.dismiss()
        dialog = null
    }
}
