# Local page-generated export fixtures (#18)

Three synthetic pages, no credentials, trackers, or remote services. These
are source fixtures, not a completed device test. On an authorized fresh
disposable Android emulator, serve this folder on a loopback-only HTTP
listener and use a scoped emulator loopback mapping. Do not expose it to
the LAN; do not run on a phone with saved sites. Verify both GitHub and
optional F-Droid debug builds; the latter must always ask before saving.

- normal.html: use both links. Verify exact bytes in Android Downloads.
  When WebView reports the suggested filename in its download callback,
  expect switchyard-example.csv / switchyard-data.txt (or a platform
  collision suffix). If it does not provide a filename, record that
  limitation rather than deriving a false name from the opaque blob ID.
- revoked.html: click once; verify no fabricated empty or partial file is
  reported saved. A WebView may reject the revoked link before it calls
  Switchyard. If Switchyard receives the callback but cannot recover the
  blob, it must report failure and offer an explicit saved-site browser
  confirmation.
- csp.html: do not relax CSP, add a JavaScript bridge, or bypass WebView.
  If the page policy blocks the in-page fetch, verify failure, not a
  successful empty file. The browser action must show the saved site's
  origin, not the blob/data address; choosing the full saved URL requires
  another confirmation.
- While a generated-file confirmation is waiting, navigate/reload or
  leave the original document; an old offer must not save bytes from the
  next document. Exercise decline, repeated taps and deadline expiry.
  With a second site loaded, verify its export cannot displace the
  first pending export; after completion/cancel the next can proceed.

No device or emulator run was performed when these fixtures were added.
