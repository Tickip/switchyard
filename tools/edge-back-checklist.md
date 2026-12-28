# Edge-to-edge and Back migration — stage A (#28)

This is a bounded compatibility change, not a target SDK upgrade.
Current compile SDK 35, target SDK 34, minimum SDK 29, Gradle and AGP/Kotlin
versions, app ID, permissions, signing and release task paths are unchanged.

## What this stage does

- API 30+ platform Activities opt into a full-window layout. The stable
  MainActivity root paints behind bars using the current theme. Only the
  normal content is padded, taking the maximum of system bars, display cutout
  and visible keyboard (IME) insets rather than adding overlapping sizes.
  The fullscreen surface is a separate, unpadded sibling and can continue to
  use the existing immersive system-bar controller. API 29 retains the
  original system-fitted window.
- The draggable switch button uses the remaining system/mandatory gesture
  margins in its stage, with no global gesture exclusion. Existing saved
  normalized fractions, accessibility position presets and tap behavior stay
  the same. A too-small split-screen stage falls back to the available center.
- Edit and Settings scroll containers use the same safe inset policy; platform
  floating dialogs retain their own window fitting. On MainActivity theme,
  locale, font or density changes, the inset listener remains on the same
  root/content views while only native child controls are rebound. WebViews
  are not moved or reloaded by the inset helper.
- API 33+ MainActivity uses a platform OnBackInvokedCallback registered while
  resumed. A committed Back runs the existing ordered actions: leave
  fullscreen, close find, go back in live WebView history, or background the
  task at its root. API 29–32 still use Activity.onBackPressed. This stage
  preserves explicit root backgrounding (including shortcut/share starts),
  rather than changing app exit semantics to get a predictive-to-home
  animation. There is no custom predictive preview. Dialogs and the keyboard
  retain their own Back handling; a paused/unfocused/rebinding Activity or
  competing modal cannot consume page history. Back on a native notice
  backgrounds the task rather than interacting with the covered page.

## Validation required before targeting API 35

Pure tests: geometry max/remaining margins, clamped/asymmetric tracks,
unchanged legacy fractions and one-action Back ordering. The existing
synthetic local SiteFlows instrumentation fixture additionally inspects real
dispatched insets, the button bounds, unpadded fullscreen sibling, and
committed Back through a synthetic history entry, including dismissal of a native site-list modal without changing that history; repeats insets after the
theme continuity check. No production sites, credentials or remote services.
These tests were authored but not run while preparing this branch.

Use disposable emulators/devices only, both GitHub and optional F-Droid debug
builds (never a production key or live site). Record API level, navigation
mode, device form factor, WebView version, theme and screenshot of actual
behavior when helpful.

| Matrix | Acceptance |
| --- | --- |
| API 29, API 34, API 35 | No regression from legacy layout; API 30+ safe content; status/navigation icons contrast in both themes. |
| Gesture and 3-button navigation; portrait/landscape; display cutout; split-screen/large layout | Toolbar/find/progress/notices/bottom bars and draggable button reachable, no doubled padding, no controls obscured by cutout/gestures. |
| IME in add/edit, site search/group, HTTP login and page find/web form | Last fields and Save/buttons reachable; keyboard does not introduce double bottom padding or impossible scroll. |
| Font 200%, RTL and TalkBack; native theme/text/locale/density rebind | Same loaded WebViews, cookies, form drafts and history; newly inflated controls and theme colors, inset listener remains stable. |
| Fullscreen video + transient bars + rotation | Fullscreen surface unpadded; Back/player exit restores safe normal bounds and themed bars; no stale prompt or hidden overlay. |
| Back gesture cancel/commit, 3-button Back, native dialog/IME, history/find, root from launcher/shortcut/share | Cancel causes no navigation; one committed action in order; dialog/IME consumes its own Back, root backgrounds rather than destroys existing page. |

The hosted CI fixture is only one API/navigation configuration, not this
complete matrix. No API 35 targeting, API 36/37 toolchain migration, or Android
17 local-network permission implementation is included. Re-review the
official behavior changes before each subsequent SDK target bump.

Official sources:
[Views edge-to-edge](https://developer.android.com/develop/ui/views/layout/edge-to-edge),
[Android 15 changes](https://developer.android.com/about/versions/15/behavior-changes-15),
[Android 16 changes](https://developer.android.com/about/versions/16/behavior-changes-16),
[system Back migration](https://developer.android.com/guide/navigation/custom-back/predictive-back-gesture).
