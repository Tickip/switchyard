# Contributing to Switchyard

Switchyard is a small Android app for collecting and switching between websites,
especially self-hosted dashboards, routers and other local-network services.
See the [README](README.md) for its behavior and known limits.

## Before starting

- Search the [existing issues](https://github.com/Tickip/switchyard/issues) for
  related work. For larger features, discuss the design in an issue first.
- Keep changes focused. Prefer an improvement to the existing site list, WebView,
  downloads, or alerts workflows over turning the app into a general browser.
- Keep private data on the phone. Do not weaken site separation, certificate
  validation, download confirmation, or permission boundaries for convenience.
- Keep user-visible strings in Android string resources. Use plain wording and
  preserve accessibility, light and dark mode, and existing settings and exports.
- Report vulnerabilities privately using the [security policy](SECURITY.md), not
  a public issue. Public examples, screenshots, logs and test fixtures must use
  dummy accounts and fictional addresses.

## Build locally

Use JDK 17 and the Android SDK with platform 35 and build-tools 35.0.0.
Android Studio is optional. The app supports Android 10 (API 29) and newer.

Run from the repository root:

```sh
cd android
./gradlew assembleDebug
./gradlew testDebugUnitTest lintDebug
```

On Windows, use `gradlew.bat` instead of `./gradlew`. If Gradle cannot find your
SDK, set `ANDROID_HOME` or configure the SDK location in `android/local.properties`.
Do not commit machine-specific paths or credentials.

The debug APK is written to
`android/app/build/outputs/apk/debug/app-debug.apk`. Use a test device or emulator
and a disposable test profile. A debug-signed build cannot normally update a
release-signed installation; do not uninstall a real installation merely to test
a patch, as that deletes its local data.

Contributors do not need the release signing key, keystore password, publishing
token, or the release script. Never commit or share them.

## Test your changes

- Add regression tests for behavior changes where possible. JVM unit tests are
  under `android/app/src/test/java/com/tickip/switchyard/`.
- Run `testDebugUnitTest`, `lintDebug` and `assembleDebug`.
- For UI or WebView changes, also try the affected user workflow on an emulator
  or test phone; check Back, site switching, and failure states. Test both light
  and dark modes when relevant.
- For navigation, authentication, permissions, imports or downloads, include
  allowed and refused cases. Check that other sites stay isolated where applicable.
- Use fake sites and credentials. Do not include real private addresses, keys,
  cookies or personal data in tests, logs, or screenshots.
- Record what you ran and any device or scenario you could not verify.

## Open a pull request

Create a branch from the current main branch (fork first if needed), commit your
focused change, and open a pull request. Link the issue, explain the observed
behavior and how the change addresses it, and include your test results.

Avoid unrelated formatting changes, version bumps, releases, or edits to signing
and publishing configuration. The maintainer handles review and releases.
