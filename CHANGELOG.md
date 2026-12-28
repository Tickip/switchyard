# Changes

## Unreleased

- Added a native current-page menu, safe copy/share, find in page, and printing (#6, #14, #16), plus confirmation before opening a shared web link or filling the add-site form (#8).
- Made site switching, page notices, progress, and movable controls more accessible and scalable (#27).
- Kept app identification opt-in per site, excluded app data from Android backup and device transfer, and made automatic update checks optional while retaining WebView Safe Browsing (#23, #25, #24).
- Enforced site-list recovery limits without truncating existing lists, warned that complete backups can contain sensitive URLs, and added an explicitly previewed origins-only sharing copy; import cannot grant device-local permissions (#41, #42).
- Added sanitized, local-only crash reports that are reviewed before sharing (#26).
- Added security and contribution guidance, issue forms, and dated Android developer-verification installation guidance (#37, #36).
- Prepared an optional F-Droid build without the built-in updater or installer and with confirmation for every website download. Eligibility review, scanner, screenshots and submission remain outstanding (#40).
- Added read-only GitHub checks and a local-server Android WebView smoke fixture (#33). The workflow has not yet run on a hosted emulator.

Validation status: device/emulator and physical backup/transfer checks remain outstanding; the repository's private vulnerability-reporting setting is separate from the committed #37 documentation. No release or signing change is included.
