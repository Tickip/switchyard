# Completed downloads (#17) device checks

Source and pure tests are included, but device checks must run on a fresh
authorized test emulator or phone with fictional loopback fixtures only.

- Save a normal text/PDF/image file and verify exact bytes, actual provider
  name (experiment with duplicate names), MIME, and non-pending row. The
  completed bar must offer File options and never launch an app by itself.
- Select Open and Share separately, inspect the Android chooser, then cancel
  instead of sending real data. The selected test receiver should receive only
  the intended MediaStore URI with transient read permission, never write
  permission, a URL/cookie/header, or another file. Use a synthetic receiver
  under test control if inspecting grants. No actual external recipient needed.
- Create a supported synthetic installable-file name/type and an unknown
  binary type, unknown application MIME, and mismatched extension/MIME; completed
  options must omit Open in both GitHub and F-Droid
  variants. The store build still requires its separate initial download
  confirmation for every file; no installer/provider added.
- Open Recent downloads or File options, then leave the activity, rotate or
  change theme. The dismissed dialog cannot subsequently launch a chooser.
  Only the currently showing, focused dialog can approve its exact row.
- Delete or change a saved fixture in Android Downloads after completion.
  The app must refuse an outdated/missing row and direct you to Downloads.
- Run two transfers in parallel and finish one while another remains active:
  progress and Cancel stay visible. Settings Recent downloads lists verified
  completed files from this process (bounded to 20); after process death the
  list is empty while files remain in Android Downloads.
- Cancel before final MediaStore promotion; no visible file or result action.
  For cancellation concurrent with the provider promotion claim, publication
  may finish, but no automatic picture share or completed-file action is
  delivered. Older completed files are not deleted.
- With the page-generated fixture, cancel an approved blob while collecting,
  before the native queue handoff; no file is published. Concurrent errors
  must not replace the active progress/Cancel bar.
- The local smoke fixture includes a normal GET attachment and a POST
  form attachment. GET must still save exact bytes under the correct profile;
  POST must show the browser fallback, with no speculative GET or saved file.
  Also exercise mixed method/redirect/expired evidence, old POST then fresh
  same-URL GET, repeated same URL, and a subresource at the same URL; an
  unobserved final URL must not be fetched. Non-GET in any observed frame or
  history overflow disables replay for that WebView. If callback ordering cannot establish unambiguous
  GET evidence on a device, fail closed and note the compatibility limit.
- Existing per-site cookie/auth isolation and picture-share context checks
  remain required. Background persistence and retry are not implemented here.
