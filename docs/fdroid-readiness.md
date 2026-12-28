# F-Droid preparation — not a submission

Policy reviewed 2026-12-27 against the [Inclusion Policy](https://f-droid.org/en/docs/Inclusion_Policy/), [submission guide](https://f-droid.org/en/docs/Submitting_to_F-Droid_Quick_Start_Guide/), [metadata guide](https://f-droid.org/en/docs/All_About_Descriptions_Graphics_and_Screenshots/), and [Anti-Features](https://f-droid.org/docs/Anti-Features/). Re-read before submission; acceptance is not assured.

## Eligibility and outstanding checks

| Requirement | Assessment |
| --- | --- |
| Active public development for at least six months | **Blocking.** Public source history inspected starts 2026-12-22. The policy allows exceptions for demonstrable existing users, maintainers of existing F-Droid apps, and event-specific apps. None is established here. Revisit after at least six months of active public history (no earlier than June 2027 based on this history), or with evidence of a genuine exception. |
| Maintained, functional and useful app, not merely a web wrapper; suitable content | Native site list, isolated site profiles, login controls, download prompts, shortcuts, notifications and optional monitoring provide functionality beyond opening a site in a browser. Maintainer must confirm continued support; reviewer must determine suitability. |
| Public FLOSS source, license and assets | MIT source, AndroidX and Gradle notices in THIRD_PARTY_NOTICES.md. Tracked app graphics are source XML. Check all license notices, asset provenance, dependency graph, and scanner findings at the exact tagged revision. No proprietary binary should be required. |
| FLOSS dependencies and build tooling | Declared dependencies: AndroidX SwipeRefreshLayout 1.1.0 and WebKit 1.14.0 (core also transitive; explicitly declared for GitHub only). Unit tests use JUnit 4.13.2 and org.json 20240303. AGP 8.7.3, Kotlin 2.0.21, Gradle wrapper 8.14.3, JDK 17, Android SDK 35; Android SDK prebuilts permitted by policy. Google Maven, Maven Central and plugin portal in build configuration. Verify every resolved artifact/plugin and transitive license/provenance against eligible repositories and FLOSS tools, including the wrapper. Repository inspection is not a clean F-Droid build or scanner run. |
| No proprietary services, required private API keys, analytics, or advertisements | No analytics service or ad SDK declared. User-entered site addresses and optional site-alert keys are local; no service account needed for build or normal app use. Platform WebView, user-selected websites and optional system Safe Browsing/diagnostics may communicate independently of Switchyard. Review implementation and scanner findings for applicable anti-features; do not claim absence of all third-party network traffic. See README privacy details. |
| App ID and rights | Retains com.tickip.switchyard. Confirm unique package ID, maintainer's authority over name/branding and any third-party assets before listing. No upstream donation link added. |
| No self-update/install bypass; additional executable downloads | Dedicated opt-in store source set excludes the updater, its preferences, install intent, provider, update UI and package-install permission. Site file downloads remain useful but every store-build download requires an explicit confirmation with decline option and warning that website files have not been checked by F-Droid. Verify device behavior including unknown file types, taps, page-initiated downloads and cancellation. |
| Rebuildable, immutable source versions | Only mutable android-latest tag was present at inspection. Before submission, maintainer must publish immutable version-specific tags matching versionCode/versionName, prove a clean FLOSS build, run F-Droid source/license scanner, and resolve any build or scanner complaints. |
| Releases, metadata, and signing | Maintainer consent and active contact required before submission. Draft English fastlane text is included; actual app icon and genuine screenshots from the store flavor, version changelog and any translations are outstanding. F-Droid review/build/signing have not taken place. |

## Independent store build

The original GitHub release remains the default: `cd android && ./gradlew assembleRelease` retains its task, output path, application ID, version and key configuration. No release script changes are needed. The opt-in F-Droid flavor is:

```sh
cd android
./gradlew -Pfdroid=true assembleFdroidDebug testFdroidDebugUnitTest lintFdroidDebug
./gradlew -Pfdroid=true assembleFdroidRelease
```

The last task creates an unsigned release under app/build/outputs/apk/fdroid/release. F-Droid packaging would specify subdir android/app or android according to the verified build layout and use gradle: [fdroid] with gradleprops: [fdroid=true]. Confirm this using fdroidserver against a specific immutable tag. No deployment or submission made here.

Release signing: F-Droid normally signs its own builds; that certificate will not be the existing GitHub release certificate. Do not promise either build can update the other in place. A migration would require saving the site list, uninstalling the conflicting package, and reinstalling/restoring the list; saved logins and site storage are not exported. A reproducible upstream-signed release is a separate, unverified option, not assumed.

## Validation before submission

- Build and test default and store variants from a clean source tree with a FLOSS JDK and the supported Android SDK; compare baseline GitHub application ID, version, output, upgrade/signature behavior and tests.
- Inspect merged store manifest and APK contents for absence of REQUEST_INSTALL_PACKAGES, update provider, updater classes/resources/endpoints. Check Settings and home screen on a phone: no update controls, banner or network request; version visible.
- Exercise download confirmation and cancel/approve paths for ordinary files, unknown types, APKs, tapped links and unsolicited downloads; no installer launched by the app.
- Capture genuine store-build screenshots with fictional/local demo data only (no real credentials or private addresses); add icon and metadata under fastlane/metadata/android/en-US and per-version changelog.
- Confirm eligibility and all policy requirements against the then-current rules; establish maintainer approval. Submit only after explicit authorization.
