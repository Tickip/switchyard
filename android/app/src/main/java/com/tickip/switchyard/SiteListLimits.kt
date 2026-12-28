package com.tickip.switchyard

/** User-facing reason for a rejected list change. */
internal fun SiteFile.Limit.messageRes(): Int = when (this) {
    SiteFile.Limit.COUNT -> R.string.site_list_count_limit
    SiteFile.Limit.BYTES -> R.string.site_list_bytes_limit
}
