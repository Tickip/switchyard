# README screenshot capture plan

Status: **opt-in hosted capture implemented, not captured or visually reviewed**. The README intentionally has no image placeholders or fabricated screenshots. Only add genuine, reviewed captures of the current Android app. Screenshots can be reused for store listing review only if that build is actually tested and eligibility/metadata requirements are met.

## Dedicated fixture and safety rules

Use a fresh, disposable Android 35 emulator with a supported, multi-profile Android System WebView and the exact candidate debug build. Do not use a personal phone or reuse a device with saved sites, browser accounts, credentials, photos or notifications. Record the commit, build variant, Android/WebView versions, screen size and theme in a local capture record. Do not publish this record if it contains identifying device details.

The opt-in instrumentation class provides eight tiny HTML/CSS-only pages directly on emulator loopback, each bound to 127.0.0.1 on its own port. These are illustrative local demo dashboards, not real services. They must contain no third-party resources, trackers, remote requests, cookies/credentials, links to real services, or real IP/hostname data. Use only the generated placeholder values below. The fixture servers run inside the disposable emulator test process, so there is no host server, LAN bind or ADB reverse mapping. No emulator/device/network setup or actual screenshot capture has been performed in this worktree.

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

After capture the fixture servers close and the hosted emulator is discarded. The capture script refuses any environment other than an exact trusted main push on a GitHub-hosted runner for this repository with exactly one API 35 emulator. It independently verifies the push event JSON repository/ref/head and case-sensitive marker against the checked-out commit; the event contents are never logged.

## One-time hosted capture and review

The existing Android CI workflow always runs its normal build, unit tests, lint and connected tests first. A deliberately approved main commit with the literal marker [capture-readme-screenshots] in its commit message opts into the capture script after the normal smoke test succeeds. Pull requests, other refs and ordinary pushes do not capture or upload. There is no separate workflow and no new write permission. Do not run the script on a local workstation or personal device.

The script turns off the emulator network, not the runner network; it refuses non-loopback routes and the instrumentation additionally refuses any active Android network or non-loopback interface address before each screenshot. It uses the same existing debug APKs, freshly clears the disposable application, sets 1080 x 2400 portrait dimensions and normal font scale, and uses the actual native add/edit/group/list/menu controls. It does not modify production app behavior or use real logins. If offline status, the actual demo app state, theme, dimensions or the test result cannot be verified, no artifact is uploaded.

The exact five PNGs and a small manifest (commit, APK SHA-256, debug variant, SDK/WebView versions, dimensions and per-image SHA-256/theme) are the only artifact paths. GitHub upload-artifact is pinned to the official v7.0.1 immutable commit 043fb46d1a93c77aae656e7c1c64a875d1fc6a0a ([release](https://github.com/actions/upload-artifact/releases/tag/v7.0.1), [action definition](https://github.com/actions/upload-artifact/blob/043fb46d1a93c77aae656e7c1c64a875d1fc6a0a/action.yml)); retention is three days. No screenshot artifact is exported on failure. Download only the expected named artifact from the successful exact main commit and verify the manifest, archive allowlist and file hashes before viewing every image. If a screen is not useful, accurately rendered or wholly synthetic, discard it. Only after visual review may actual PNGs be added to the README. The marker must not be added to ordinary commits.
