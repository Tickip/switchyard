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
- Added read-only GitHub checks and a local-server Android WebView smoke fixture (#33). Hosted CI setup was repaired after its first attempt failed to locate the SDK; the third integration passed the API 35 theme/browser smoke ([run 52214993633](../../actions/runs/52214993633)). Physical device checks remain.

- Kept loaded WebViews, current documents and native feature owners through live theme/text/locale changes; native controls rebind and transient prompts are dismissed ([#20](../../issues/20)).
- Added Spanish resources for both distributions, Android app-language selection, display-only bidirectional text isolation and translation checks; fluent review and physical RTL/pseudolocale UI checks remain ([#39](../../issues/39)).
- Added held-link actions and scoped native raster-picture save/share, with explicit browser confirmation, same-origin image restrictions and cancellation before publication; linked/inline/cross-origin images remain unsupported by this menu ([#7](../../issues/7)).
- Added private local letter, colour and PNG/JPEG icon choices, bounded picker processing and best-effort durable-list-aware cleanup. Site favicon fetching remains deferred; custom letters/pictures are not exported ([#10](../../issues/10)).
- Added bounded same-document, same-origin blob/data file capture, cleaned suggested names when supplied by WebView, exact byte decoding and saved-site browser fallback; revoked or CSP-blocked files cannot be recovered by the app ([#18](../../issues/18)).
- Pinned the verified Gradle wrapper distribution checksum and documented dependency upgrade/verification and both distribution runtime audits. Full independently verified dependency metadata and upgrades remain pending ([#34](../../issues/34)).
- Shortened the README into a quick start, with detailed usage/security and release guides ([#38](../../issues/38)); documented trusted HTTPS CA setup and limitations, leaving client-certificate authentication unimplemented ([#19](../../issues/19)).


- Prepared inset-aware edge layout and committed platform Back with native modal ownership; physical predictive-gesture and layout checks remain ([#28](../../issues/28)).
- Added session-only completed download choices, verified MediaStore file Open/Share, progress/cancellation across approved generated-file capture and fail-closed HTTP method evidence. Unknown method or ambiguous request callbacks cannot be replayed; use the website's browser fallback instead ([#17](../../issues/17)).
- Added pressure-based idle WebView release and protected pending interactions, active pages, and eligible background alerts. No new background timer/service or periodic polling; actual battery and device memory measurements remain ([#31](../../issues/31)).
- Recorded both exact offline release runtime dependency graphs, licenses and cache scope; full independently trusted artifact verification and packaged notice audit remain pending ([#34](../../issues/34)).
- Prepared an explicitly opted-in synthetic README screenshot capture on the existing isolated hosted emulator, with mandatory tests retained before capture and short-lived reviewed-candidate artifacts. No screenshots are included yet ([#38](../../issues/38)).

- Added strict canonical address validation, quarantined ambiguous legacy identities and explicit durable correction with a fresh isolated profile and separately re-entered credentials. No automatic identity or cookie migration; browser URL parity fixtures are included, with device verification pending ([#32](../../issues/32)).
- Added an optional persistent site pane on wide layouts (840dp minimum), preserving loaded pages, keyboard and Back navigation, and responsive single-pane behavior on smaller windows. Physical tablet/foldable checks remain ([#30](../../issues/30)).

Validation status: the fourth integration passed 565 local tests across both distributions (288/277); its hosted run is pending. Fifth integration emulator/parity and physical device/backup/transfer checks remain outstanding; the repository's private vulnerability-reporting setting is separate from the committed #37 documentation. No production APK has been signed or published.

Future releases use dated sections (for example, `## 0.4.3 - YYYY-MM-DD`); the release tool reads the matching section as release notes. Existing historical releases are not reconstructed.
