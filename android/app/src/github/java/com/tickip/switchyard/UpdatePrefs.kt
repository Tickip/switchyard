package com.tickip.switchyard

// ── update check ─────────────────────────────────────────────────

/** Automatic checks may be disabled without disabling explicit checks or installs. */
internal var Prefs.automaticUpdateChecks: Boolean
    get() = sp.getBoolean("automatic_update_checks", true)
    set(value) = sp.edit().putBoolean("automatic_update_checks", value).apply()

/** When the app last asked GitHub for a newer version (ms since epoch; 0 = never). */
internal var Prefs.lastUpdateCheck: Long
    get() = sp.getLong("update_checked_at", 0L)
    set(value) = sp.edit().putLong("update_checked_at", value).apply()

/** The newest version seen on GitHub, kept so the bar can show between checks. */
internal var Prefs.availableVersionCode: Int
    get() = sp.getInt("update_code", 0)
    set(value) = sp.edit().putInt("update_code", value).apply()

internal var Prefs.availableVersionName: String?
    get() = sp.getString("update_name", null)
    set(value) = sp.edit().putString("update_name", value).apply()

/** The version whose bar was dismissed; it stays hidden until a newer one is posted. */
internal var Prefs.dismissedVersionCode: Int
    get() = sp.getInt("update_dismissed", 0)
    set(value) = sp.edit().putInt("update_dismissed", value).apply()
