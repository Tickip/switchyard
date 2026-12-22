# Switchyard

Switchyard is an Android app that keeps the websites on your home network in
one place and lets you swap between them with one tap. Routers, servers,
dashboards, cameras: anything you would otherwise open in a browser tab.

It needs Android 10 or newer. This repository is public and holds no secrets:
no signing key, password or token is stored in it or its history.

## What it does

- **Your own list of sites.** Add a name and an address; edit, delete and
  reorder them. No sites are built in. The app opens on the last one you used.
- **One tap to swap.** A small round button opens the list. Drag it wherever
  it is out of the way; it stays there.
- **Sites stay where you left them.** The four you used last stay loaded. An
  older one is loaded again at the page you left.
- **Logins.** Website logins are kept as in a browser. For sites that ask with
  a pop-up box, the app can remember the username and password. They are
  encrypted with a key from the phone's own keystore, and only used for that
  same host, port and login area. Forget them under **Edit site** or
  **Settings**.
- **Login page.** Some sites only say "unauthorized" when you're logged out.
  Fill in the site's **Login page address** and the app opens it for you.
- **Files.** Upload any kind of file, and download to the phone's Downloads
  folder.
- **Pull down to refresh** at the very top of a page, with a switch per site.
- **Links** within a site stay there. A link to another site in your list
  swaps to that site. All others open in your browser.
- **Home screen icons.** Give a site its own icon that opens the app right there.
- **Save the list to a file** and bring it back, on this phone or another one.
  The file holds names, addresses and settings, never passwords or logins.
- Follows the phone's light or dark mode.

Everything you enter stays on the phone. The only address the app contacts by
itself is GitHub, to look for a new version. It has no alerts, and pages can't
use the camera, microphone or location through it.

### Security notes

- Plain `http://` addresses work, because most home devices offer nothing
  else. Use them only on a network you trust.
- A site with a certificate the phone doesn't trust is blocked. If you made
  the certificate yourself, install it in the phone's security settings; the
  app accepts those.
- For a pop-up login, Android tells the app the host but not the port. The
  app works the port out from what the page loaded. When more than one port of
  that host is in use, it asks each time and doesn't offer to remember.

### Limits

- A download stops if Android closes the app.
- Files a page makes itself (some "Export" buttons) can be 20 MB at most, and
  get a general name such as `download.csv`.
- After **Forget**, a site you are logged in to may stay open until the app is
  closed completely.

## Install

1. On your phone, open the
   [`android-latest` release](../../releases/tag/android-latest) and download
   `switchyard-android.apk`.
2. Open the downloaded file. Android asks you to allow installs from your
   browser. Allow it, go back and tap **Install**.
3. Open **Switchyard** and add your first site, for example `192.0.2.10:8080`.

### Updates

The app looks for a new version when you open it, at most once an hour. If
there is one, a bar at the bottom offers **Update**: the app downloads it,
checks that it is Switchyard, newer, and signed with the same key, and then
opens Android's install screen. The first time, Android asks you to allow
Switchyard to install apps. You can also tap **Check for updates** in
**Settings**. Your sites and logins stay across updates.

## Build

Needs JDK 17 and the Android SDK (platform 35, build-tools 35.0.0).

```
cd android
./gradlew assembleDebug          # app/build/outputs/apk/debug/app-debug.apk
./gradlew testDebugUnitTest lintDebug
```

The version is set once, in `android/app/build.gradle.kts`. The app's rules
(what a link does, which sites stay loaded, when a login is used, what a list
file may contain) are plain Kotlin with tests that need no phone.

### Release signing

`assembleRelease` signs with the release key when these environment variables
are set, and with the Android debug key otherwise:

- `SWITCHYARD_KEYSTORE`: path to the PKCS12 keystore (key alias `switchyard`)
- `SWITCHYARD_KEYSTORE_PASSWORD`: its password (store and key)

### Publish a release

Bump `versionCode` and `versionName`, commit, push, then run:

```
export JAVA_HOME=$HOME/jdk-17 ANDROID_HOME=$HOME/android-sdk
tools/release.sh --dry-run   # build and check the signature only
tools/release.sh             # build, check, publish
```

It reads `keystore-b64.txt`, `keystore-password.txt` and `github-token.txt`
from `~/.config/switchyard-app/`, outside the repository, and never prints
them. It checks that the APK carries the release certificate (SHA-256
`ac0135ec1d7dbd7efe2ddc814335e7c341022e018b97f010cad79904da5dbaed`), then
replaces the `android-latest` release with a fresh one holding
`switchyard-android.apk` and `version.json`. The dry run needs no token and
contacts nobody.

## License

The app's code is under the [MIT License](LICENSE). Libraries it ships with
are listed in [THIRD_PARTY_NOTICES.md](THIRD_PARTY_NOTICES.md).
