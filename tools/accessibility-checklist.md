# Accessibility review checklist (#27)

Use fictional sites and a local test page. The app controls these native surfaces;
the site's own WebView content depends on the site's accessibility.

- With TalkBack enabled, focus the round Switch site button. Open its actions and
  select **Move switch button**. Choose several positions, rotate the phone, and
  confirm the choice stays on screen. Ordinary double-tap still opens Sites.
- With a hardware keyboard alone, focus Switch site and activate it, then use
  Settings > Move switch button. Tab/arrow through all nine choices; select one,
  return to the page and confirm the new position. Cancel must not move it.
- Add two sample sites. In Sites, verify the current site is spoken and visibly
  labeled, and both its main action and its separate More menu are reachable by
  keyboard and TalkBack; open, reorder, then edit a site. Check recycled rows
  after scrolling: only the current site is labeled.
- Trigger an unreachable site or a public HTTP warning. TalkBack should announce
  the notice pane, read its title/text, and navigate its buttons rather than
  hidden WebView links. Tab/arrow should skip the hidden page as well. Retry or
  resolve the problem and verify the page is reachable again. Check that
  repeated progress callbacks do not keep announcing the same notice.
- On a slowly loading page, focus the native progress indicator and check its
  Loading page description and native progress value. It disappears on completion.
- Repeat with Android font size set to 200%, in portrait and landscape, in light
  and dark modes, and with keyboard input. Check Sites, site edit, Settings,
  position picker, login dialogs, notices, update/download bars and Page tools
  (including find and its previous/next/close controls). Long labels should be
  readable, actionable controls visible or reachable by scrolling, and no
  required gesture should be drag-only.
- Verify page tools still copy/share/print only the chosen page, find closes
  correctly on change of page or site, and the site switcher works as before.

The JVM regression validates the nine preset coordinates and existing clamping
logic. This checklist requires TalkBack and physical/emulator UI verification;
a successful Gradle build and unit tests alone do not establish that it passes.
