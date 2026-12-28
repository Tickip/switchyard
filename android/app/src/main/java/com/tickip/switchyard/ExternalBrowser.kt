package com.tickip.switchyard

import android.app.Activity
import android.content.ActivityNotFoundException
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri

/** A confirmed URL, sent only to an app that handles arbitrary web addresses. No extras/referrer/cookies. */
internal object ExternalBrowser {
    fun launch(activity: Activity, url: String): Boolean {
        val checked = SharedLink.url(url) ?: return false
        if (!Address.safeNetworkUrl(checked) || AddressReviews.blocksOrigin(Address.origin(checked))) return false
        val scheme = Address.parse(checked)?.scheme ?: return false
        fun view(address: String) = Intent(Intent.ACTION_VIEW, Uri.parse(address)).addCategory(Intent.CATEGORY_BROWSABLE)
        // Local package resolution only; the reserved .invalid URL is never opened.
        val probe = view("$scheme://example.invalid/")
        return try {
            val pm = activity.packageManager
            val packages = pm.queryIntentActivities(
                probe, PackageManager.MATCH_DEFAULT_ONLY or PackageManager.GET_RESOLVED_FILTER,
            )
                // A handler for one specific web host is not a browser choice.
                .filter { it.filter?.countDataAuthorities() == 0 }
                .map { it.activityInfo.packageName }
                .filter { it != activity.packageName }
                .distinct()
            if (packages.isEmpty()) return false
            val preferred = pm.resolveActivity(probe, PackageManager.MATCH_DEFAULT_ONLY)?.activityInfo?.packageName
            if (preferred != null && preferred in packages) {
                activity.startActivity(view(checked).setPackage(preferred))
            } else {
                val intents = packages.map { view(checked).setPackage(it) }
                if (intents.size == 1) activity.startActivity(intents.single())
                else activity.startActivity(Intent.createChooser(intents.first(), activity.getString(R.string.external_browser_open))
                    .putExtra(Intent.EXTRA_INITIAL_INTENTS, intents.drop(1).toTypedArray()))
            }
            true
        } catch (_: ActivityNotFoundException) {
            false
        } catch (_: SecurityException) {
            false
        }
    }
}
