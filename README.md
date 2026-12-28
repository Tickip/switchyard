# Switchyard

**Your home-network websites, one tap away.**

Switchyard is a free, open-source Android app for the websites you already
use: a router, home dashboard, printer, media server or anything else you
open in a browser tab. Build your own list, switch between sites without
hunting through tabs, and return to the page you left.

Requires **Android 10 or newer**. No account or Switchyard server is needed.

[Install the APK](#install) · [What it does](#what-it-does) ·
[FAQ](#faq) · [Build from source](#build) · [Changelog](CHANGELOG.md)

## Install

1. On your phone, open the
   [`android-latest` release](../../releases/tag/android-latest) and download
   `switchyard-android.apk`.
2. Open the downloaded file. If Android asks, allow installs from the browser
   (or file manager) that opened the APK, then return to the installation screen.
   Check that the app is Switchyard before tapping **Install**. Only use the
   APK from the linked GitHub release.
3. Open **Switchyard** and add your first site, for example `example.com`,
   or `nas.local:8080` for a device at home. These are examples; use the address
   you already use in your browser.

### Android developer verification

*Last checked: December 27, 2026.*

Google is introducing an extra Android check that links an app's package
name and signing key to a developer's verified identity. The check is
separate from the usual permission to install apps from your browser or
file manager.

From September 30, 2026, the first phase applies to participating app
stores in Brazil, Indonesia, Singapore and Thailand on certified phones
and tablets running Android 8 or newer. Installations directly from a
website, including Switchyard's GitHub APK, are outside that first phase.
Google plans to extend verification worldwide in 2027; the exact timing for
additional regions and distribution methods can change.

If verification applies on your device and an app is not registered,
Android may refuse both a new installation and an update. This README
does not confirm Switchyard's registration status. If Android refuses the APK,
leave its security protections enabled, check the official
[Android verification timeline](https://developer.android.com/developer-verification)
and [FAQ](https://developer.android.com/developer-verification/guides/faq),
and check the project's releases for current guidance. Don't uninstall an
existing copy just to retry an update.

### Updates

These instructions are for the GitHub APK. A separate store build without the
updater is being prepared; it is not available from F-Droid yet.

By default, the app checks GitHub for a new version when you open it or
return to it, at most once an hour. To stop automatic checks, turn off
**Automatically check for updates** in **Settings**. A check already in
progress may finish; a previously found update can still be offered without
a new check. You can check explicitly with **Check for updates**, regardless
of this setting.

If there is a newer version, a bar at the bottom offers **Update**. Only
when you choose it does the app download the APK, check that it is Switchyard,
newer, and signed with the same key, and open Android's install screen.
The first time, Android asks you to allow Switchyard to install apps.
Your sites and logins stay across successful updates. Android
still makes the final decision about installation, including developer
verification where applicable. If it refuses an update, see the
[verification guidance above](#android-developer-verification).

## What it does

- **Keep your own site list.** Add addresses and names; group, search (from eight
  sites), reorder and pin shortcuts to the home screen.
- **Switch without losing your place.** Open the movable round button to find
  the current site and jump to another. Wide windows (840dp or more after
  insets) keep the same site list beside the current page instead. The current page and up to three idle
  hidden pages normally stay loaded; background sites and pending user work
  can stay loaded separately. When memory is short, idle hidden pages release
  their WebViews and return to their last saved page on reopening. Changing
  phone theme or text settings leaves loaded pages in place.
- **Keep browsing data apart.** On supported Android System WebView versions,
  sites at different origins have separate cookies, storage and logins.
- **Make everyday browsing easier.** Pull to refresh, find text, print or save
  a PDF, upload/download files, use supported fullscreen video and adjust site
  display settings.
- **Hear from the devices you care about.** Optional website notifications,
  availability alerts, Prusa printer alerts, and alerts supplied by your own
  site.
- **Move your list to another phone.** Export a private recovery file and
  re-import it. There is also a separate origins-only sharing copy.
- **English and Spanish interface.** Choose a language in Android 13 or newer's
  system App languages settings; older devices follow the system language.

Completed files offer **Open** and **Share** after you choose the file and
then its destination app; Settings also has session-only Recent downloads.

[Full feature and usage guide](docs/usage-and-security.md#what-it-does).

[International, numeric and older saved address review](docs/address-canonicalization.md).

## FAQ

### Can I use any website?

Use home-network and public HTTP/HTTPS sites you already trust. Switchyard
uses Android System WebView, not a separate browser engine. Some sites,
including Google sign-in and certain passkey flows, require a full browser.
Choose **Use an external browser** in Edit site if needed. Opening the browser
requires confirmation; its own cookies and login session remain separate.
Switchyard does not transfer saved credentials or resume interrupted
authorization flows. [More about sign-in and browser mode](docs/usage-and-security.md#what-it-does).

### Can I customize my site's icon?

In **Edit site**, choose a letter/digit, colour, or a local PNG/JPEG.
Switchyard copies and resizes the chosen picture; it does not fetch icons from
websites. Home screen shortcuts display the artwork outside the app. Custom
letters and pictures are not exported in site-list backups.
[Icon choices and privacy limits](docs/usage-and-security.md#what-it-does).

### Can I save a picture or share a link?

Hold an ordinary link or supported same-origin raster picture to see native
actions. Review addresses before copying, sharing or opening them outside
Switchyard. A picture is downloaded again, verified for its expected type and
size, then saved to Downloads; sharing requires a current page and explicit
confirmation. [Supported types and limits](docs/usage-and-security.md#what-it-does).

### Can I keep my login?

Sites can keep cookies as in a browser. For sites that use a login pop-up,
you can optionally save the login on this phone; it is encrypted using
Android's keystore. For plain HTTP you must confirm before sending a saved
login, then it remains available while the app runs. HTTP is unencrypted:
use it only on a trusted network, and force-stop the app in Android Settings
if you need to end the current login authorization.
[Login and HTTP details](docs/usage-and-security.md#security-notes).

### Is my data private?

Switchyard keeps the site list and saved logins on the phone, does not run
an analytics service, and does not upload your list. The GitHub build checks
for updates by default (you can turn this off). Sites, enabled alerts,
WebView, Safe Browsing and the operating system may still communicate with
their own destinations; websites can have their own analytics. Safe Browsing
remains enabled even when automatic update checks are off. WebView statistics
are opted out, but device-controlled crash diagnostics may still be sent.
[Exact network and privacy details](docs/usage-and-security.md#what-it-does).

### Security notes

Switchyard helps keep listed sites apart, but **it is not a browser sandbox,
firewall or guarantee of network isolation**. Older WebView versions may share
storage, and the app cannot see all WebSocket traffic, redirects or address
aliases. Use trusted sites/networks, keep WebView up to date, check HTTP
warnings and review addresses before sharing them.

[Full security behavior and known limitations](docs/usage-and-security.md#security-notes).

### What about HTTPS certificates for my own devices?

Switchyard blocks untrusted, expired or mismatched HTTPS certificates. It uses
Android's system and user CA trust stores; only add a CA you independently
control or trust. [Self-hosted HTTPS certificate setup](docs/https-certificates.md)
explains safe trust configuration. Client-certificate (mTLS) authentication is
not supported in Switchyard; that feature remains pending.

### How do I move to a new phone, or share my list?

In **Settings**, save the list to a private file and import it on the new
phone. Android automatic cloud/phone-transfer backup is intentionally
disabled. The file keeps full addresses and settings but not saved passwords,
login cookies, alert keys, custom icon letters or pictures; sign in and re-enter
keys again. Full addresses
and names can themselves contain access tokens. Keep recovery files private.

For sharing instead, choose the **sanitized sharing copy** and review the
distinct origins before saving it. It omits names, paths, queries, fragments
and settings, but can still expose private IPs, hostnames and ports. It is
not a recovery backup. [Export, recovery limits and permissions](docs/usage-and-security.md#what-it-does).

### Website notifications

Sites can show notifications while their page is loaded, after you allow
them. Web Push and notifications from a closed page are not supported.
[Supported website notification features](docs/usage-and-security.md#website-notifications).

### Run in the background

This is off until you enable it for a site. A loaded page can continue
running, with a persistent Android notification; this uses more battery and
Android may still stop it. [Background behavior](docs/usage-and-security.md#run-in-the-background).

### Alerts

Optional checks run roughly every 15 minutes. They can be late or silent
when every site at home is unreachable; a printer alert is not proof of
successful completion. [Alert behavior and limits](docs/usage-and-security.md#alerts).

### Alerts from a site

Own a site that can report changes? It can optionally send structured JSON
alerts through an address and key you configure. Never use an alert key with
broader access, especially over HTTP.
[Protocol and examples](docs/usage-and-security.md#alerts-from-a-site).

### Limits

Downloads stop if Android ends the app; page-generated files are limited
to 20 MiB, must remain in their source document and may fail if revoked or
blocked by site policy. Forgetting a saved login may not end an existing page session
until Switchyard is completely closed. [Full limits](docs/usage-and-security.md#limits).

## Build

JDK 17 and Android SDK platform/build-tools 35.0.0:

```sh
cd android
./gradlew assembleDebug
./gradlew testDebugUnitTest lintDebug
```

[Build, test and F-Droid preparation](docs/build-and-release.md#build).
[Contributing](CONTRIBUTING.md) · [Translate Switchyard](docs/localization.md) · [Security reporting](SECURITY.md).

### Release signing

The GitHub APK uses an existing release signing key, not a debug key.
[Signing setup](docs/build-and-release.md#release-signing).

### Publish a release

Publication is separate from normal builds. Do not publish just to test a
change. [Full release procedure, offline keyless dry-run and recovery](docs/build-and-release.md#publish-a-release).

## License

The app's code is under the [MIT License](LICENSE). Libraries it ships with
are listed in [THIRD_PARTY_NOTICES.md](THIRD_PARTY_NOTICES.md).
