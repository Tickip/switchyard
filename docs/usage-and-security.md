# Using Switchyard in detail

[Back to the quick-start README](../README.md). This guide describes the features, security behavior and limitations in more detail; the app is not a general-purpose sandbox or network firewall.

## What it does

- **Your own list of sites.** Add a name and an address; edit, delete and
  reorder them. No sites are built in. The app opens on the last one you used.
- **One tap to swap.** A small round button opens the list. Drag it wherever
  it is out of the way; it stays there. If dragging is inconvenient, use the
  screen reader's Move switch button action, or choose a position in Settings.
  The site list identifies the current site in text.
- **Sites stay where you left them.** The four you used last stay loaded. An
  older one is loaded again at the page you left.
- **Logins.** Website logins are kept as in a browser. For sites that ask with
  a pop-up box, the app can remember the username and password. They are
  encrypted with a key from the phone's own keystore, and only used for that
  site's own host and port, and the same login area. On an `http://` site it asks for one
  tap each time the app is started. Forget them under **Edit site** or **Settings**.
- **Login page.** Some sites only say "unauthorized" when you're logged out.
  Fill in the site's **Login page address** and the app opens it for you.
- **Sign-in that needs a full browser.** Google's OAuth policies prohibit
  sign-in inside embedded WebViews. Switchyard recognizes common top-level
  Google Accounts authorization paths and explains the browser alternative
  instead of forwarding the interrupted request. Other providers may also
  refuse embedded sign-in; arbitrary passkeys/WebAuthn are not supported here.
  Android's WebView Credential Manager integration requires a site-owned app
  association and runtime WebView support, not impersonating a different
  browser. See [Google's OAuth policies](https://developers.google.com/identity/protocols/oauth2/policies)
  and [Android's WebView authentication guidance](https://developer.android.com/identity/sign-in/credential-manager-webview).
  Switchyard does not claim to recognize every provider, frame, redirect or
  provider-generated error, and does not change its browser identity to bypass
  their restrictions.
- **Use an external browser** in Edit site keeps an entry in the list but does
  not open or run its in-app page, including from a shortcut, shared link,
  another site or alert. When selected, it shows an **Open browser** choice;
  only your explicit confirmation will send the origin's home page to a
  browser. A separate **Saved address** choice and confirmation can send the
  exact saved path, query or fragment; those may carry private tokens and
  enter the browser's history. An unencrypted HTTP address is clearly warned
  about before opening. Shared/link/alert destinations and interrupted
  authorization URLs are never forwarded by this mode. The browser uses its
  own cookies and logins; no Switchyard credentials, cookies or session are
  transferred and the browser session cannot be imported back. The preference
  stays on this phone and is not in exported lists. In-app page/background
  options are dormant while in browser mode, but independently enabled device
  alerts still run. This mode applies to the saved entry, not every other
  entry on the same origin. Switchyard cannot enforce its page isolation rules
  after a browser takes over.
- **Hold a link or picture.** The native menu shows the exact address before
  copying or sharing a link, and asks before sending its origin or full URL to
  another browser. Known literal Google authorization paths and ambiguous
  addresses are not offered; this is not universal sign-in detection. For
  ordinary same-origin PNG, JPEG, GIF and WebP image URLs
  with a matching file extension, save or save and share through the existing
  download confirmation, site's profile and login rules. The response type and
  file signature must match, with a 20 MiB limit and no redirects to another
  origin. The copy goes to Downloads (the image is fetched again); sharing
  grants the chosen app read access only to that completed copy. If the page,
  site or foreground visit changes before the download completes, the picture
  stays in Downloads and no share chooser opens. Cancelling before final
  storage promotion is claimed discards the pending copy; an already claimed
  provider commit can finish, but cancellation returns immediately and still
  prevents sharing. A network
  request already starting or in flight may return; cancellation is checked
  again before each later redirect or authentication request. Linked-image hit results,
  extensionless and cross-origin images, inline data/blob images and SVG are
  not supported by this menu yet. This is not an image malware scanner.
- **Files.** Upload any kind of file, and download to the phone's Downloads
  folder. The app asks first when a site starts a download by itself, and always
  for files that can install an app. Completed files offer **File options**;
  choose **Open** or **Share**, then choose an app in Android. Recent downloads
  in Settings lists up to 20 verified completed files from this app session.
  It does not send files by itself.
- **Pull down to refresh** at the very top of a page, with a switch per site.
- **Page tools.** See the actual address (including whether it is outside the
  saved site’s origin), copy or share it, or open it in the browser. Addresses
  can contain private information; review them before sharing. Find text on the
  current page, or choose Print to use Android’s print screen or save a PDF.
  Printing uses the currently loaded page; print buttons inside websites are
  not supported by Android WebView itself.
- **Full-screen video.** Use a supported web player's full-screen button on
  the current site's page. App controls and system bars hide; use Back or the
  player's exit button to return. The phone can rotate without rebuilding the
  WebView (orientation changes resize the existing player, rather than forcing
  an orientation). Leaving the app or switching sites exits fullscreen. Hidden
  sites cannot request it, and it needs recent touch or keyboard input on the
  page. If an accessibility service activates a player control without a
  native touch/key event, choose **Page tools > Allow next full-screen request**
  and confirm. The current document of the visible site gets permission to make one
  request for up to 20 seconds; the page could use it before you select the
  player control. New pages, site switches and leaving the app revoke it.
  This does not grant camera, microphone or other web permissions.
- **Theme and font changes.** While the browser screen is alive, changing the
  phone's mode, font size, font weight or language refreshes native controls
  without rebuilding the WebViews or asking them to reload. Sites that supply
  dark styling can follow the phone's mode through WebView's colour-scheme
  support. A website may still choose to reload itself. Transient app dialogs,
  find and fullscreen close on a native theme/text change. If Android must
  recreate the whole activity, compatible browsing history can transfer only
  in memory; after full process death only the existing last address can be
  recovered. Switchyard does not write additional browsing history or form
  contents to a file or saved activity state.
- **Memory pressure.** Switchyard normally retains the current page and up to
  three idle hidden pages. It checks system memory on existing lifecycle and
  site-switch events and Android memory callbacks, not on a new polling timer.
  Pages deliberately running in the background, foreground notification
  pages and pending chooser/login/download/print interactions are protected.
  When memory is short, the oldest eligible hidden WebViews and optional
  in-memory history are released without clearing storage or saved logins.
  Reopening returns to the last validated same-origin page on the same
  profile; unsaved form contents, scroll position and full history are not
  guaranteed after a memory-pressure eviction. Protected work may temporarily
  exceed the usual idle cache size.
- **Long site lists.** Search appears at eight sites and matches names, addresses
  and group names. Change a site's optional group through its three-dot menu;
  select a group or Ungrouped to narrow the list. The filter does not change
  your saved order. With search cleared and All groups selected, hold a site's
  six-dot handle and drag to another row (or tap the handle or use the site's
  menu for Move up / Move down). The complete backup keeps groups; sanitized
  sharing never includes them.
- **International and numeric addresses.** New Unicode host names use
  nontransitional IDNA; IPv6 literals use canonical compressed spelling.
  Enter IPv4 addresses in ordinary dotted decimal, not hex, octal or
  shorthand. Older ambiguous identities remain in the private list and
  backup, but cannot open or transmit credentials until explicitly reviewed.
  Correcting one requires dedicated WebView profiles, durable consent and
  fresh storage without merging another account; stale address-scoped
  grants are erased and must be entered again. Uncertain writes require
  fully restarting Switchyard. See the [address review and migration limits](address-canonicalization.md).
- **Every site on its own.** Each site has its own cookies, logins and stored
  data, also when several run on one machine under different ports.
- **Links** within a site stay there. A link to another site in your list
  asks first, naming both sites and the address. All others open in your
  browser when you tap them. A page can't do either by itself.
- **Share a link to Switchyard** from your browser or another app. The
  confirmation names the saved site and shows the full address. A link not on
  your list can fill in the address on the add-site screen, which still needs
  to be saved. Cancel or leave the confirmation to discard the share. Only a
  single, complete http or https link is accepted. Public plain-http sites
  still need their usual separate security confirmation.
- **Alerts**, off until you switch them on for a site: when it stops answering,
  and for a Prusa printer with PrusaLink when a print finishes or stops, or the
  printer pauses, needs attention or reports an error. Tap one to open the site.
  A site can also [offer its own alerts](#alerts-from-a-site).
- **Website notifications.** A site can show the notifications it also shows in a
  browser, once you allow it, [while it is open in the app](#website-notifications).
- **Run in the background**, off until you switch it on for a site: it goes on after
  you leave the app.
- **Site icons.** Choose a letter/digit, one of ten colours, or a local PNG
  or JPEG in Edit site. The default letter remains the fallback. A picture is
  read only from the native document picker after you choose it, bounded to
  8 MiB, 4096 pixels on a side and 12 million pixels total, cropped to a
  128-pixel square and re-encoded as a small PNG without the original metadata.
  Save applies the choice to the list and any home screen shortcuts. Launcher
  artwork can be visible outside Switchyard; remove cached shortcuts from your
  launcher if needed. Unused local copies are eligible for cleanup at the
  next cold startup, after the saved list is durable; cleanup is best effort
  and the original is not touched. The picker requests local files, but your
  selected document provider may retrieve its own files. The app limits
  processing to a single worker and a 15-second response window (provider
  cancellation is best effort; a blocked provider may prevent another pick
  until it returns). If the saved list is missing or cannot be verified,
  orphan cleanup fails closed. Pictures and custom letters are not exported
  in full or sanitized site lists. Colour remains in the full
  recovery backup. Nothing is fetched from a website for this feature;
  site-provided favicon fetching is still deferred pending same-origin/profile
  and redirect-isolation verification.
- **Home screen icons.** Give a site its own icon that opens the app right there.
- **Save the list to a file** and bring it back, on this phone or another one.
  This private recovery backup holds names, full addresses, login and alert
  addresses, and settings (alert switches too), but not stored passwords,
  login cookies, site alert keys, custom icon letters or pictures. Full URLs
  or names can themselves contain access tokens or other
  sensitive information; keep the file private and use a trusted file destination.
  Settings also offers a separate **sanitized sharing copy**, previewed before
  saving. It includes only distinct normalized origins (scheme, host and port);
  names, paths, queries, fragments, login/alert URLs and settings are omitted.
  New entries imported from this copy receive default names/settings, and pages
  on the same origin become one entry. The normal import confirmation still
  applies, including when replacing existing entries. Even this copy can reveal
  private IP addresses, host names and ports: review every origin before sharing. It is not a recovery backup
  and is saved separately without changing the original list or backup.
  What a site may do on this phone (notifications, running in
  the background, plain `http://` on the internet, sending the app name) isn't in
  it either, so a file from somebody else can't grant that.
  Switchyard opts out of Android cloud backups and device-to-device transfers
  of its app data. To move to a new phone, use **Settings → Save the list to a
  file** on the old phone, then **Settings → Bring in a list from a file** on
  the new one. The file contains your site addresses; keep it somewhere you
  trust. Log in to your sites again and re-enter any alert keys on the new phone.
  Files you saved to Downloads are separate and can be moved by Android.
  New lists are limited to 200 sites and 256 KiB of exported UTF-8 JSON. Existing larger
  lists can still be edited without making either over-limit dimension larger, reduced,
  or exported in full. Older exports up to 2,000 sites and 4 MiB can be recovered with
  an explicit **Recover and replace** confirmation rather than merged into a list.
  If an export exceeds those recovery limits, keep the full saved JSON and prepare a
  smaller copy before importing it; the app never silently cuts the existing list short.
- **Local crash report.** Settings offers the last best-effort report of an
  uncaught app exception. Review, explicitly share as text with Android's chooser,
  or delete it. It records release versions (app, Android/API, and WebView selected
  at app start), a broad exception category and a fixed app-component label.
  There are no site addresses or names, credentials, keys, raw exception messages,
  stack traces, logs, or device identifiers. It stays in private, no-backup storage;
  no automatic report is sent by Switchyard. Native crashes, WebView renderer
  terminations, and forced process stops may not produce a report. Android's
  own normal crash handling is unchanged.
- **Per-site display.** In Edit site, choose a page text size, request a
  desktop-style layout (the real Android WebView identity with its mobile
  indicator removed, not another browser), or allow WebView to darken pages
  without their own dark theme when the phone uses dark mode. Some sites
  ignore the layout request; extra darkening requires a supported WebView.
  These optional preferences are included in the private list backup, not the
  sanitized sharing copy. Default settings leave the existing page behavior
  alone; the app continues to follow the phone's light or dark mode.
- **Language.** English and Spanish interface resources are included. On
  Android 13 or later, choose a language in system App languages settings;
  older devices follow the system language. Other languages use English
  fallback where a translation is unavailable. Website content and saved
  addresses, names and credentials are not translated. See the [translation
  and RTL test guidance](localization.md) to contribute additional locales.

Switchyard keeps your site list and saved logins on the phone; it does not run
an analytics service or upload that list. Network requests come from:

- **Updates (GitHub build only):** the app asks GitHub for release version information by default,
  when opened or brought to the foreground. You can turn this off in
  Settings; checking and downloading an update manually still contacts GitHub
  and any HTTPS destinations to which it redirects (normally release-asset
  servers). See [Updates](../README.md#updates).
- **Alerts:** if enabled for a site, the app contacts it in the background.
  If the monitored sites are silent, it may also try other saved sites to
  tell whether the phone is away from home. See [Alerts](#alerts).
- **Web pages:** opening a site lets Android WebView contact it and fetch
  resources and other requests made by its pages, subject to the app's
  request rules below. Websites may have their own analytics.

WebView also uses Google Safe Browsing on supported devices to verify URLs
and warn about suspected phishing or malware. This protection stays on even
if automatic updates are off. Switchyard opts out of WebView usage statistics
with Android's manifest setting, but that opt-out does not disable WebView
crash reporting. Google may still receive WebView crash diagnostics when
the device's own usage and diagnostics sharing is enabled. See Android's
[WebView reporting privacy](https://developer.android.com/develop/ui/views/layout/webapps/webview-privacy)
and [Safe Browsing documentation](https://developer.android.com/develop/ui/views/layout/webapps/managing-webview#safe-browsing).

Pages can't use the camera, microphone or location. They can show notifications
only when you allow it for that site.

### Security notes

- **Browser identity.** Sites use Android System WebView's normal user-agent by
  default, including sites already in your list: Switchyard does not add its
  own name or version. The optional desktop-view setting changes only the
  layout request, not app identification. Sites can still learn what browser engine and Android
  platform you use, as well as your IP address and other ordinary web signals.
  If a site needs the app's name, choose **Tell the site it is Switchyard** in
  **Edit site**: the WebView adds `SwitchyardApp/<version>`, and the app's
  background alert checks send that marker instead of the platform HTTP
  client's usual user-agent. WebView sets this per page container, not per
  request, so other content loaded by an opted-in site may see it too. App-handled
  downloads only add that marker on requests to the site's own origin.
  The choice stays on this phone, is off for imported new sites, and is cleared
  when the site's scheme, host or port changes. The separate update check still
  identifies the app to GitHub.

- An address typed without `http://` or `https://` gets `https://` when it is on the
  internet, and `http://` when it is private, because most home devices offer nothing
  else. The app never falls back from `https://` to `http://` by itself.
- **Plain `http://` on the internet** needs your explicit yes. When you open such a site
  the app first shows a warning, and nothing is loaded from it or sent to it, alert checks
  included, until you accept. Your yes belongs to the scheme, host and port, and isn't
  in the exported list. Home addresses don't get this warning; use them only on a
  network you trust. The app goes by the address as written, so a home device behind an
  ordinary name counts as on the internet.
- A site with an untrusted, expired or mismatched HTTPS certificate is blocked.
  Switchyard uses the Android system and user CA trust stores; only install a
  CA you independently control or trust. See the [self-hosted HTTPS certificate
  guide](https-certificates.md). Client-certificate (mTLS) authentication is
  not supported; the implementation remains pending.
- **Separate storage.** Each site has its own WebView profile: cookies,
  databases, cache and service workers. Entries with the same scheme, host and
  port are one website and share one. Deleting a site, or moving it to another
  address, removes its data. Android may only allow part of that while the app
  runs; the rest goes the next time it starts.
- **Clear this site's data** under Edit site keeps the entries and their settings,
  but tells you first which saved entries share the origin's browsing profile.
  It closes their pages, discards their history and last-page state, and assigns
  a fresh profile, so cookies, storage and cache start clean without clearing
  other sites. Wait for active downloads to finish first. Saved pop-up logins
  may sign in again: forget them separately if needed. Alert keys, permissions,
  background settings and downloaded files are not removed. Android may need
  a fully stopped and restarted app to retry deletion of the old profile from
  disk. Starting fresh is distinct from confirmed physical deletion. If saving
  the new profile or restoring the previous list fails, the app protects the old
  profile against automatic orphan cleanup and tells you the outcome is
  uncertain. Cleanup can also fail after detachment. If the durable cleanup
  guard cannot be released, restart will not delete that protected orphan;
  inaccessible old data may stay on disk indefinitely. There is no safe
  selective recovery in the app for this case. If removing those bytes is
  necessary, export the site list first and preserve any login/alert
  credentials you need separately (the list does not contain either); then
  manually clear Switchyard's entire
  app storage in Android Settings and restore the list. This erases every
  site's browsing data and all saved settings, not just the affected site's.
  It cannot safely clear one site in shared-storage mode, so that reset is
  refused.
- This needs an up-to-date Android System WebView. With an older one all sites
  share one storage, as browsers do for one machine; the app then says so
  once, and permanently in **Settings**.
- **Requests between your sites.** A page can't load anything (images, frames,
  scripts, background requests, forms) from another site in your list.
- **Requests into your home network.** A site with a public address can't load
  anything from a private one, on your list or not: `10.x`, `172.16–31.x`,
  `192.168.x`, `100.64–127.x`, the phone itself, their IPv6 counterparts, names
  without a dot, and names that end in `.local`, `.lan`, `.home.arpa`, `.internal` or
  `.localhost`. Sites that have a private address themselves work as before.
- **Pop-up logins** only work for a site's own host and port. Android tells the
  app the host but not the port, so the app works the port out from what the
  page loaded. When more than one port of that host is in use, it asks each
  time, says so, and never sends a saved login.
- **Saved logins on `http://` sites** are sent only after you tap **Log in**, in a box
  that names the site and its address and has the login filled in. That goes for the
  site's own downloads too. One tap is enough for that site and login area until
  Android ends the app. Without `https://` nothing proves which device
  answers, and what is sent may be readable on the way, so look at which network you
  are on before you tap. On `https://` sites a saved login is sent without asking.
- **Keys for alerts from a site** are stored encrypted like saved logins, tied to
  that site's address. They are never shown again, exported or logged, and go
  when the site is deleted or moved, or with **Forget all saved logins**. A key
  is sent with every check. Over plain `http://` it travels as readable text, and
  on somebody else's network a device at the same address could receive it. So
  use a key that opens nothing but the alerts.
- **Downloads** use only the cookies and login of the site they started from,
  and stop when they are sent on to another site in your list, or from a public
  site into your home network. For a login they use the Digest method when the site
  offers it. WebView does not identify the request method/body in its download
  callback. Switchyard repeats an HTTP request only when an exact allowed
  main-frame GET was also observed in the current navigation attempt. Missing,
  duplicated, changed, expired or ambiguous observations are refused; form POST
  bodies and unobserved redirect targets are never guessed or reconstructed.
  In those cases, use the explicitly confirmed saved-site browser action.
  Because callbacks lack a request/frame ID, past observed main-frame and
  resource URL fingerprints remain in a bounded, non-persistent history for
  that WebView. A same-address subframe/resource request is ambiguous and
  cannot authorize replay; a non-GET anywhere or history overflow disables
  HTTP replay for that WebView. WebView does not expose every redirected,
  cached or renderer-internal request, so this is conservative evidence,
  not proof that all possible callback associations are visible. Unknown or
  ambiguous links require a browser; explicit native picture saving uses
  its own narrowly validated GET path.
- **Downloads a site starts by itself** ask first, with the file's name, its size when
  known, and the address it comes from. A tap on the page is good for one download in
  the next 10 seconds; any other asks, and so does one from a site that isn't on screen,
  once you go to that site. Boxes come one at a time, for at most five files. **Cancel**
  is for all of them, and for whatever the page tries next until you tap it again.
- **Files that can install an app** (`.apk`, `.apks`, `.apkm`, `.xapk`) always ask, with
  a warning. The app's own updates are separate; see [Updates](../README.md#updates).
- Three downloads run at once and ten more can wait in line. Progress remains
  visible while work is active; Cancel also stops an approved page-generated
  file being collected before it joins the native queue.
- A completed-file action uses only a verified, published row from Android
  Downloads and grants temporary read access to the exact file you choose,
  not to the site's address, browser storage, cookies, or login. The saved row
  is checked again before opening the chooser. Files changed or removed by
  Android or another app cannot be reopened from a stale result. Files in
  Downloads remain under Android/user control and can change after handoff.
  Open is disabled for installable and unrecognized file types; no installer
  is started by this feature. The recent list is kept in memory only.
- The step from 0.1.0 to 0.1.1 removes the old shared cookies, so you log in to
  your sites once more.

What this does not cover:

- After that one tap on an `http://` site, the login keeps working while the app runs,
  also when the phone moves to another network. Swiping the app away may leave it running
  for a while; **Force stop** in Android's settings for the app ends it for certain.
- The app judges a file by its name and the type the site gives, not by what is in it.
- WebSockets, and requests that a server redirects to another of your sites,
  are not seen by the app and so not blocked. They do go out without the other
  site's cookies. The same goes for requests into your home network. (For
  downloads the app does see each redirect.)
- The app goes by the address as written and looks nothing up. An ordinary name that
  leads to a device at home counts as public. So a public site can still reach that
  device by such a name, and a site you open by such a name can't load things from a
  private address.
- For a site at home, addresses that aren't on your list are not blocked, and that
  includes another name for a listed one (`nas.local` and `192.0.2.10`, say). It
  can still reach other devices on your network that way, as in any browser.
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

### Website notifications

Android's web view has no notifications for websites, so the app adds them to the
pages of your sites. When a site asks, the app shows a box with the site's name
and address. Your answer is kept, and you can change it under **Edit site**. It
belongs to the scheme, host and port: when those change, the site has to ask again.

What works:

- `new Notification(…)` with title, body, tag, `silent`, `renotify` and `data`, its
  `click`, `show`, `close` and `error` events, `close()`, `Notification.permission`,
  `requestPermission()` and `navigator.permissions.query()`.
- `showNotification()` and `getNotifications()` of a service worker's registration,
  when the page itself calls them.
- Plain `http://` sites too, which browsers don't allow.

A tap opens the app at that site, where you left it, and tells the page if it is
still loaded.

What doesn't:

- **Nothing arrives while the page is closed.** Web Push needs a push service that a
  web view doesn't have, and the app doesn't pretend otherwise. For news from a site
  that isn't open there are [alerts from a site](#alerts-from-a-site), which the site
  has to offer.
- The page has to be loaded: the four sites you used last are, and those with **Run
  in the background**. Without that switch it stops soon after you leave the app.
- Notifications that a service worker makes by itself, such as in answer to a push
  message, and its `notificationclick` event.
- Pictures, icons and buttons in a notification. Their addresses are never loaded.
- A page that opens a new window when its notification is tapped: the app comes up
  at the site, but the window doesn't.
- Notifications from frames inside a page.
- An outdated Android System WebView: pages are then left as they are.

Pages are not trusted with any of this. Your own name for the site always comes
first, so no site can pose as another. Text is cleaned and cut like that of alerts.
Up to five per site show at once (older ones make room), and more than 20 in a
minute are refused. A page can ask once; after a box you closed without an answer,
it has to be loaded and touched again first.

### Run in the background

Android stops an app soon after it leaves the screen, and the web view stops a page
that is out of sight after about a minute. With this switch on, a site you have
opened goes on. Meanwhile Android shows a permanent, silent notification that names
the sites and has a **Stop** button.

- It lasts until you tap **Stop**, close the app from the list of recent apps, or
  switch it off. After **Stop** the site goes on again when you come back to the app.
  After closing the app or restarting the phone, open the site once.
- It uses more battery: the page runs as if you were looking at it. The page itself is
  told that it is hidden.
- With the screen off for long, the phone sleeps, and what a site has to say can come
  late. Some phones close apps to save battery whatever they do.
- A site with this switch stays loaded separately from the usual idle cache.

### Alerts

While at least one site has an alert switched on, the app checks those sites
about every 15 minutes, using Android's own scheduler. This needs no permanent
notification, and nothing is checked when all alerts are off.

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

- A download stops if Android closes the app; background continuation and
  resumable retries are not yet implemented.
- Files a page makes itself (some "Export" buttons) can be 20 MiB at most.
  The app uses the cleaned suggested name when WebView supplies one; if not,
  a generic name is used. A generated export must remain in its original
  document at the saved site origin, be handed over within 30 seconds, and
  fit the bounded in-memory queue. Once approved, collection can finish while
  the same document is hidden; a changed page cannot complete the old export.
  If the page has revoked the file or its content security policy blocks
  recovery, the app cannot bypass it. When WebView reports the
  failed export, the app offers to open the saved site in a browser after
  confirmation. It never forwards the blob/data address.
- After **Forget**, a site you are logged in to may stay open until the app is
  closed completely.

### Wide windows and device checks

When the measured content width reaches 840dp after system bars and cutouts,
the Sites list stays beside the active page. Search, group, move, edit and add
use the same native controls and saved list as on phones. On smaller widths
the movable button opens the existing dialog. Changing layout width does not
replace or reload the current WebView; fullscreen hides both regular panes.

Device validation still needs tablets, split-screen, rotated phones, and
foldables in different postures, including IME/search, font scaling, TalkBack,
nested site dialogs and fullscreen. The breakpoint does not detect a hinge or
claim support for separating fold features.
