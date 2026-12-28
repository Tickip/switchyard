# README screenshot capture plan

Status: **planned, not captured**. The README intentionally has no image placeholders or fabricated screenshots. Only add genuine, reviewed captures of the current Android app. Screenshots can be reused for store listing review only if that build is actually tested and eligibility/metadata requirements are met.

## Dedicated fixture and safety rules

Use a fresh, disposable Android 35 emulator with a supported, multi-profile Android System WebView and the exact candidate debug build. Do not use a personal phone or reuse a device with saved sites, browser accounts, credentials, photos or notifications. Record the commit, build variant, Android/WebView versions, screen size and theme in a local capture record. Do not publish this record if it contains identifying device details.

Provide eight tiny HTML/CSS-only pages on a host loopback HTTP server, each bound to 127.0.0.1 on its own port. These are illustrative local demo dashboards, not real services. They must contain no third-party resources, trackers, remote requests, cookies/credentials, links to real services, or real IP/hostname data. Use only the generated placeholder values below. On the dedicated emulator, use explicit emulator-scoped ADB reverse mappings to reach each loopback service; do not expose a server to the LAN. No emulator/device/network setup or screenshot capture has been performed in this worktree.

| Name in Switchyard | Exact saved address | Group | Visible dummy page |
| --- | --- | --- | --- |
| Home Dashboard | http://127.0.0.1:18760/ | Home | "Demo home", indoor 21°C, three lights off, window closed |
| Documents | http://127.0.0.1:18761/ | Home | "Demo documents", Garden notes, Sample calendar |
| Router | http://127.0.0.1:18762/ | Network | "Demo network", connected 4 devices, status online; no router credentials/control |
| DNS Monitor | http://127.0.0.1:18763/ | Network | "Demo DNS", 24 example queries today, no domains or IPs |
| Greenhouse | http://127.0.0.1:18764/ | Home | "Demo greenhouse", soil moisture 42%, air 19°C |
| Print Queue | http://127.0.0.1:18765/ | Workshop | "Demo print queue", sample cube 38%, no real printer/API |
| Media Library | http://127.0.0.1:18766/ | Home | "Demo media library", Test clip, Sample gallery, no media from users |
| Workshop Notes | http://127.0.0.1:18767/ | Workshop | "Demo workshop", label drawer, sort fasteners |

All pages should state "Illustrative demo data" unobtrusively. Use different colors and simple legible HTML layouts for side-by-side recognition, not replicated product branding or stock dashboards. No fabricated app UI; the Android app renders and operates the pages. Keep fixture links local or omit them. Use the exact saved addresses only in future isolated emulator captures, never as instructions for a real installation.

Disable automatic update checks in the disposable app Settings and ensure the emulator has no internet egress during capture; preserve Safe Browsing/security settings and do not bypass them. Leave background monitoring and website notification permissions off unless a specific planned capture uses an explicitly synthetic fixture. Use no saved logins or alert keys. For the site list, add all eight named sites and assign groups via real UI. Do not manufacture permission states or forge Android system screens.

## Capture sequence

Capture portrait screenshots at a representative phone size (e.g. emulator 1080 × 2400 pixels, normal font scaling) in both light/dark as appropriate. Use a stable non-identifying emulator status bar and genuine app rendering. Capture these in order, and review the resulting images at mobile and README display widths.

| Suggested repository file | Actual app state to capture | Must verify before accepting |
| --- | --- | --- |
| docs/screenshots/home-dashboard-light.png | Home Dashboard opened, round site-switch button visible | Actual page and app navigation controls visible; demo label fits, no overlapping UI. |
| docs/screenshots/site-switcher-dark.png | Open real site list over a loaded page, all groups selected | Current-site indicator readable, eight synthetic names, search and group controls shown. |
| docs/screenshots/site-search-dark.png | Select Network or search "DNS", using real list interactions | The matching rows/selection label are accurate; no unrelated entries or stale text. |
| docs/screenshots/page-tools-light.png | On Home Dashboard, open Page tools with address and actions | Exact test-only address visible; no actual token, query, fragment or external URL. |
| docs/screenshots/edit-site-light.png | Edit Greenhouse; normal display/site options shown | No credentials, alerts key values or fields containing private data. Review visible app version and labels. |

If a particular feature/layout cannot be demonstrated honestly on the tested build, omit that capture and record why. Do not substitute an illustration. Save native PNG captures from the emulator, not generated mockups. Cropping should only remove irrelevant emulator chrome, never hide a warning or alter app behavior. Redaction should be unnecessary; discard and recapture if sensitive data appears.

Once captures have been verified, add only the strongest two or three near the README introduction (with concise descriptive alt text and linked full-size images); larger or additional screenshots can go in a linked gallery. Confirm that relative links resolve in the GitHub README. For accessibility, do not make screenshots the only instructions. For any F-Droid reuse, repeat with the genuine store variant and verify its own metadata and dimensions.

After capture, remove only mappings you created on the identified disposable emulator, stop the loopback fixture, and discard the dedicated demo instance. Do not touch any other device/session.
