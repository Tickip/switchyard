# Build and release Switchyard

[Back to the quick-start README](../README.md). Release verification and publication are separate, explicitly authorized operations.

## Build

Edge-to-edge and Back migration is staged under the existing target SDK; see
[device acceptance checklist](../tools/edge-back-checklist.md) before changing
the target.

Needs JDK 17 and the Android SDK (platform 35, build-tools 35.0.0).

```
cd android
./gradlew assembleDebug          # app/build/outputs/apk/debug/app-debug.apk
./gradlew testDebugUnitTest lintDebug
```

The GitHub Actions **Android CI** workflow builds the debug APK, runs JVM
tests and lint, and runs an emulator test of opening, switching and deleting
sites, separate cookies, pop-up logins and downloads. It does not use release
signing credentials. To run the emulator check locally, start a fresh Android 35
emulator with an up-to-date WebView (multi-profile support), then run
`./gradlew connectedDebugAndroidTest` from `android/`. The test uses generated
loopback fixtures only; don't run it on a device with saved sites.

The version is set once, in `android/app/build.gradle.kts`. The app's rules
(what a link does, how sites are kept apart, when an alert is due, which sites stay loaded, when a login is used, when a download starts, what a list
file may contain, what a page may show as a notification) are plain Kotlin with tests that need no phone.

The opt-in F-Droid preparation build uses `-Pfdroid=true assembleFdroidDebug`
and omits the built-in updater. The normal GitHub build is unchanged. See
[readiness and outstanding checks](fdroid-readiness.md) before considering
a store submission.

For localization changes, validate both shared and GitHub updater resources
with the checker and run both debug variants. See [translator instructions
and the RTL/device checklist](localization.md).

### Release signing

`assembleRelease` signs with the release key when these environment variables
are set, and with the Android debug key otherwise:

- `SWITCHYARD_KEYSTORE`: path to the PKCS12 keystore (key alias `switchyard`)
- `SWITCHYARD_KEYSTORE_PASSWORD`: its password (store and key)

### Publish a release

Before publishing, recheck the official verification timeline and FAQ linked
in [Android developer verification](../README.md#android-developer-verification).
Update the dated guidance if
the rollout or requirements have changed.

Bump `versionCode` and `versionName`, move the release notes from
Unreleased in [CHANGELOG.md](../CHANGELOG.md) into a dated section such as
`## 0.4.3 - YYYY-MM-DD`, commit, push, then run:

```
export JAVA_HOME=$HOME/jdk-17 ANDROID_HOME=$HOME/android-sdk
tools/release.sh --dry-run         # offline metadata preflight; no key or build
tools/release.sh --verify-signed   # explicit local signed verification, no GitHub
tools/release.sh                   # explicitly authorized publication
```

Explicit publication reads `keystore-b64.txt`, `keystore-password.txt` and `github-token.txt`
from `~/.config/switchyard-app/`, outside the repository, and never prints
them. It checks that the APK carries the release certificate (SHA-256
`ac0135ec1d7dbd7efe2ddc814335e7c341022e018b97f010cad79904da5dbaed`), and the compiled package/version identity, then
publishes a complete version-specific release (e.g. `v0.4.3`) with the APK,
`version.json`, SHA-256 checksums and the dated changelog notes. Then it
refreshes the rolling `android-latest` APK and version metadata without
changing the URLs installed clients use. The dry run only checks local
release metadata: it never reads credentials, builds, signs or uses the
network. Only the separate signed verification mode runs offline Gradle
and requires its wrapper and dependencies to be cached. See [release history and recovery](../tools/release-history.md).
