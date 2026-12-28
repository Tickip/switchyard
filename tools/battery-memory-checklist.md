# Battery and memory acceptance (#31)

Status: source-only memory policy; no measured battery or memory saving yet.
The alert cadence is unchanged. Do not close this issue on unit-test results.

## Memory/device checks

Use fresh disposable API 29 and API 35 Android devices or emulators, current
multi-profile WebView, and at least six fictional loopback pages with distinct
profiles. No real URL, credential, device inventory or production user data.

1. Open six pages, and switch back and forth. Keep the current WebView object
   and its unsent form alive. Verify at most three eligible idle hidden tabs;
   protected tabs may exceed that cap. On idle eviction, revisit the same
   address/profile and verify cookie isolation and healthy history restoration.
2. Trigger a synthetic memory callback (or invoke the Activity callback in a
   test harness); separately simulate actual low-memory status on a disposable
   device. The oldest eligible hidden tabs are released, current WebView does
   not reload, prior optional saved history can be discarded. Reopen a trimmed
   tab at its last validated page (not a failed navigation or login redirect).
   Its storage and saved credentials remain; unsaved form/scroll/history are
   not promised for an evicted renderer.
3. Repeat with a chosen background site, notification-enabled foreground
   page, pending file chooser (including returning after rotation/theme),
   HTTP login prompt, approved generated-file collection/native transfer,
   pending download confirmation, and print preview. No cache trim cancels
   these owners or delivers a delayed result to another site. Native transfers
   conservatively inhibit all tab eviction until they finish, as the queue
   currently lacks per-owner tracking. Exercise site deletion/reset separately:
   explicit changes still invalidate old owners.
4. API 34+ no longer delivers several older running-low trim levels. Verify
   resume/site-switch samples handle genuine system pressure even without
   callbacks. Verify no added polling job, timer, wake lock or foreground
   service. Record exact build, device/API/WebView, foreground/background
   status, loaded tab counts and PSS using the test device only. MemoryInfo
   is a system pressure signal, not a direct WebView PSS measurement.

## Alert backoff is intentionally deferred

The existing 15-minute periodic JobScheduler and OutageRule distinguish
SILENT/UNSURE from a counted outage only after corroborating reachability.
FeedRule also depends on real inspection times. Skipping a round must never
advance outage counts, recovery, printer state, daily/stale feed observations
or last-checked timestamps. A network transition may not change the default
network identity (e.g. VPN or Wi-Fi routing), so merely slowing the periodic
job would not guarantee prompt checks at home.

A follow-up must define bounded cadence state separate from alert evidence,
reset on configuration/list/network-generation changes, back off only after
complete all-silent rounds, preserve UNSURE/cancelled/partial semantics,
bypass on explicit Check Now, prove prompt foreground/home recovery even on
unchanged default networks, and keep a bounded full-probe fallback. Avoid
SSID/location collection, credential or URL logs, and indefinite background
network monitors. Test the exact scheduler and outage/feed transitions
against controlled silent/answer/return-home sequences before enabling it.

## 24-hour battery measurement (still outstanding)

On the same dedicated physical test phone (or an explicitly labeled emulator
for timing/counts only), compare the verified baseline and candidate with the
same Android/WebView version, brightness, battery state, radio/network setup,
number of synthetic sites and alert switches. Use controlled local responders
for home, and the same controlled unreachable fixture for away; no real
service/credentials. Run each case for 24 hours with an agreed idle/use
schedule, repeat for variation, and record measurement method, start/end
battery percentage or measured energy, screen-on time, scheduled/actual
rounds, request counts from fixture counters, delayed/false/missed alerts,
return-home latency and memory observations. Preserve raw non-identifying
measurements; do not extrapolate emulated battery percentage to physical
power savings. Use Android battery statistics/Battery Historian only on the
disposable test device, with clear measurement authorization.

Official references:
[ComponentCallbacks2](https://developer.android.com/reference/android/content/ComponentCallbacks2),
[ActivityManager.MemoryInfo](https://developer.android.com/reference/android/app/ActivityManager.MemoryInfo),
[Manage app memory](https://developer.android.com/topic/performance/memory/manage-app-memory).
