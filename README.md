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
  site's own host and port, and the same login area. Forget them under **Edit site** or
  **Settings**.
- **Login page.** Some sites only say "unauthorized" when you're logged out.
  Fill in the site's **Login page address** and the app opens it for you.
- **Files.** Upload any kind of file, and download to the phone's Downloads
  folder.
- **Pull down to refresh** at the very top of a page, with a switch per site.
- **Every site on its own.** Each site has its own cookies, logins and stored
  data, also when several run on one machine under different ports.
- **Links** within a site stay there. A link to another site in your list
  asks first, naming both sites and the address. All others open in your
  browser when you tap them. A page can't do either by itself.
- **Alerts**, off until you switch them on for a site: when it stops answering,
  and for a Prusa printer with PrusaLink when a print finishes or stops, or the
  printer pauses, needs attention or reports an error. Tap one to open the site.
  A site can also [offer its own alerts](#alerts-from-a-site).
- **Home screen icons.** Give a site its own icon that opens the app right there.
- **Save the list to a file** and bring it back, on this phone or another one.
  The file holds names, addresses and settings (alert switches too), never
  passwords or logins.
- Follows the phone's light or dark mode.

Everything you enter stays on the phone. By itself the app
contacts only GitHub, to look for a new version, and the sites you switched
alerts on for (see [Alerts](#alerts)). Pages can't use the camera, microphone or
location, or send notifications.

### Security notes

- Plain `http://` addresses work, because most home devices offer nothing
  else. Use them only on a network you trust.
- A site with a certificate the phone doesn't trust is blocked. If you made
  the certificate yourself, install it in the phone's security settings; the
  app accepts those.
- **Separate storage.** Each site has its own WebView profile: cookies,
  databases, cache and service workers. Entries with the same scheme, host and
  port are one website and share one. Deleting a site, or moving it to another
  address, removes its data. Android may only allow part of that while the app
  runs; the rest goes the next time it starts.
- This needs an up-to-date Android System WebView. With an older one all sites
  share one storage, as browsers do for one machine; the app then says so
  once, and permanently in **Settings**.
- **Requests between your sites.** A page can't load anything (images, frames,
  scripts, background requests, forms) from another site in your list.
- **Pop-up logins** only work for a site's own host and port. Android tells the
  app the host but not the port, so the app works the port out from what the
  page loaded. When more than one port of that host is in use, it asks each
  time, says so, and never sends a saved login.
- **Keys for alerts from a site** are stored encrypted like saved logins, tied to
  that site's address. They are never shown again, exported or logged, and go
  when the site is deleted or moved, or with **Forget all saved logins**. A key
  is sent with every check. Over plain `http://` it travels as readable text, and
  on somebody else's network a device at the same address could receive it. So
  use a key that opens nothing but the alerts.
- **Downloads** use only the cookies and login of the site they started from,
  and stop when they are sent on to another site in your list.
- The step from 0.1.0 to 0.1.1 removes the old shared cookies, so you log in to
  your sites once more.

What this does not cover:

- WebSockets, and requests that a server redirects to another of your sites,
  are not seen by the app and so not blocked. They do go out without the other
  site's cookies.
- Addresses that aren't on your list are not blocked, and that includes another
  name for a listed one (`nas.local` and `192.0.2.10`, say). A site can still
  reach other devices on your network that way, as in any browser.
- Cookies don't know about ports. When a page loads something from another port
  of its own host that isn't on your list, its own cookies go along.
- Because of redirects the app can't see, the port it works out for a pop-up
  login can be wrong when a site itself passes requests on to another port.
- A form that a page sends to an address that isn't on your list opens inside
  the app rather than in your browser.
- The sites may share one browser process. Separate storage guards against what
  pages are normally able to do, not against a flaw in the browser engine
  itself, so keep Android System WebView up to date.
- A password manager fills in by host, and may offer one site's password on
  another port of the same machine.

### Alerts

While at least one site has an alert switched on, the app checks those sites
about every 15 minutes, using Android's own scheduler. There is no permanent
notification, and nothing runs when all alerts are off.

- **Stops answering.** Any answer counts as alive, also "not logged in". You get
  one alert after two failed checks in a row, and a quiet one when it is back.
- **Away from home.** A failed check only counts when another site in the same
  kind of place (home network, VPN, internet) did answer. If none of the sites
  you watch does, the app tries up to twelve others on your list. If those are
  silent too, it takes it that the phone is somewhere else and says nothing. So
  when everything at home fails at once, you hear nothing.
- On somebody else's network, a device that happens to have the same address as
  one of yours can fool this, and cause a wrong alert.
- **Printers.** The app reads the printer's status and compares it with the last
  one, so you hear about a print that ended between two checks, once. The
  printer doesn't always say how: after "print over" have a look yourself. If the
  printer still showed "finished" from an earlier print, a short one that starts
  and ends between two checks goes unnoticed.
- **Printer login.** Alerts use the pop-up login you chose to remember for that
  site. It is sent only to the site's own address and only by the Digest method,
  so never readable on the way. If the printer refuses it, the app doesn't try
  again by itself, and tells you.
- **Alerts from a site** are described [below](#alerts-from-a-site).
- The checks use no cookies and follow no redirects.
- Alerts can be late. Battery saving can delay them, they need the phone to reach
  the site, and Android may skip checks on Wi-Fi without internet.
- Names of files come from the printer, so they are cut short and cleaned before
  they are shown. If your lock screen hides private content, it shows only the
  kind of alert.

### Alerts from a site

A site you run yourself can tell the app what to alert you about. Under **Edit
site**, switch on **Alerts from this site** and fill in the address (on the site
itself, `/alerts` will do) and the key that the site gave you. **Save and check
now** shows what came out.

The app sends a `GET` to that address with the header `X-Alerts-Key: <key>`, in
the background check described above. The answer is JSON, 64 KB at most:

```json
{
  "format": 1,
  "checked_at": "2030-05-01T07:30:00Z",
  "level": "needs",
  "unread": ["garage"],
  "items": [
    {
      "id": "greenhouse.too-cold",
      "level": "needs",
      "title": "The greenhouse is 2 °C",
      "body": "The heater has been off since 5:10.",
      "url": "/greenhouse#heater",
      "since": "2030-05-01T05:10:00Z"
    }
  ],
  "daily": {
    "id": "2030-05-01",
    "title": "Good morning",
    "body": "Tomatoes watered, two windows open."
  }
}
```

- `level` is `ok`, `watch` or `needs`. Only items with `needs` alert, once for
  each `id`. If the title or text changes, the notification changes without a
  sound. One you swiped away or opened doesn't come back.
- The part of an `id` before the first dot is its area. An item is taken as solved
  once it is missing from two answers in a row, neither of which lists its area in
  `unread` (parts the site couldn't read this time). Its notification then goes,
  and the same `id` alerts again if it ever returns.
- `daily` is a message without sound, shown once for each `id`; a newer one takes
  its place. Use `null` for none.
- `url` is the page to open. It counts only on the site's own scheme, host and
  port; with anything else, the site just opens.
- `unread`, `since`, `body`, `url` and `daily` can be left out or `null`. Fields the
  app doesn't know are ignored. An item without an `id` makes the whole answer
  unusable.
- Answer `401` for a wrong key, `404` when alerts aren't set up, and `503` when
  there is no fresh reading. After about an hour of only `503` you get one alert
  about that. For the other two the app tells you once, and keeps trying.
- Titles are cut at 60 characters and texts at 300. Up to five alerts per site get
  their own notification; the rest share one. With more than 50 at once, the app
  only counts the ones beyond that.
- No answer at all changes nothing here. For that there is **Tell me when it stops
  answering**.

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
(what a link does, how sites are kept apart, when an alert is due, which sites stay loaded, when a login is used, what a list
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
