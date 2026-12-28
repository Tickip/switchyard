# Changes

## Unreleased

- Added a native current-page menu, safe copy/share, find in page, and printing (#6, #14, #16), plus confirmation before opening a shared web link or filling the add-site form (#8).
- Made site switching, page notices, progress, and movable controls more accessible and scalable (#27).
- Kept app identification opt-in per site, excluded app data from Android backup and device transfer, and made automatic update checks optional while retaining WebView Safe Browsing (#23, #25, #24).
- Enforced site-list recovery limits without truncating existing lists, warned that complete backups can contain sensitive URLs, and added an explicitly previewed origins-only sharing copy; import cannot grant device-local permissions (#41, #42).
- Added sanitized, local-only crash reports that are reviewed before sharing (#26).
- Added security and contribution guidance, issue forms, and dated Android developer-verification installation guidance (#37, #36).
- Added native fullscreen playback with one-shot accessible authorization, a deliberate browser-only mode for incompatible embedded sign-ins, and per-site page display options (#5, #4, #15).
- Added search, optional groups and drag/accessibility ordering for long site lists. Group and display preferences travel only in the complete backup; browser-only mode remains device-local (#9).
- Added deliberate reset of a dedicated site's saved profile (including shared entries), fail-closed stale callback checks and a document-bound file chooser (#21).
- Prepared an optional F-Droid build without the built-in updater or installer and with confirmation for every website download. Eligibility review, scanner, screenshots and submission remain outstanding (#40).
- Prepared version-specific release archives with verified compatibility updates, a keyless offline preflight, and synthetic failure/concurrent-writer tests; no real publication was performed (#35).
- Added read-only GitHub checks and a local-server Android WebView smoke fixture (#33). Hosted CI setup was repaired after its first attempt failed to locate the SDK; device smoke status remains to be verified.

Validation status: device/emulator and physical backup/transfer checks remain outstanding; the repository's private vulnerability-reporting setting is separate from the committed #37 documentation. No APK has been released or signed.

Future releases use dated sections (for example, `## 0.4.3 - YYYY-MM-DD`); the release tool reads the matching section as release notes. Existing historical releases are not reconstructed.
