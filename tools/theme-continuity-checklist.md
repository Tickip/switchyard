# Configuration continuity device acceptance (#20)

Use two disposable local pages, one with a form and a CSS dark/light media
query. The existing smoke uses the app-specific night-mode API on API 31+
and asserts same Activity/WebView, new native controls/colour, DOM draft
and no additional HTTP page load. No real credentials, private pages or
external services are needed.

- On API 29 and API 35, type but do not submit a form. Toggle system dark
  mode and light mode (including a scheduled change). The form remains in
  the existing document; the native toolbar, site switcher, status/nav
  bars, notices and page CSS follow the new mode. Check both per-site dark
  page setting states and that the default respects the supported WebView.
- Change the system font size (including 200%), font weight and language,
  including a right-to-left locale. Verify that the two open sites retain
  form contents, their independent cookies/login states and navigation
  history; switch between them and use Back. Controls use the new resources
  and remain reachable by TalkBack and keyboard. Rotate during each mode.
- Open an actual native error notice and change mode. Its text and colours
  update; covered WebView stays excluded from screen-reader traversal.
- While a prompt/find/fullscreen is open, change mode. Transient native
  controls close safely; no stale confirmation is reused and page remains.
  A pending download/update state still has its button/action; existing
  timer dismissal remains bounded. Verify both GitHub and store variants.
- Open file chooser and cause a mode change before returning: if the same
  document/profile survives, the chooser still belongs to it. Change/reset
  the document and confirm stale results are rejected. Print preview keeps
  the original document reference, not a new site.
- Leave the app or trigger a configuration the Activity does not handle.
  Compatible history can be restored for an unavoidable recreation in the
  same process; do not claim form values survive renderer or process death.
  After full process death, the already remembered last URL is restored;
  there is deliberately no new serialized history or form/cookie recovery.
- Verify no page reload caused by Switchyard on mode/font/language change.
  A site may independently reload on a configuration/media-query event;
  Switchyard cannot promise to retain form contents when the site does that.

Android reference: [configuration state for WebViews](https://developer.android.com/develop/ui/views/layout/webapps/managing-webview)
and [WebView dark themes](https://developer.android.com/develop/ui/views/layout/webapps/dark-theme).
