# Bounded URL identity update (#32)

## Implemented

- New Unicode entry input uses Android ICU UTS #46 nontransitional ToASCII
  with bidi/joiner checks. Existing ordinary ASCII entries do not change.
  On the JVM, Android API stubs cannot prove the platform IDNA algorithm;
  a round-trip fallback refuses potentially lossy Unicode mappings.
  Actual Android runtime failures cannot downgrade to the legacy converter.
- New IPv6 input is validated and serialized to the first longest zero run,
  lower-case hex, and canonical hex representation for embedded IPv4. No
  DNS is used for literal parsing. New IPv4 input must already be dotted
  decimal with four normal components. Browser aliases (hex/octal/shorthand,
  single numbers, trailing dot) are intentionally refused even if a browser
  would accept them.
- Legacy preferences still decode with the old authority rule and preserve
  the written normalized URL, storage key, login and feed endpoint, IDs and
  settings. No canonical migration of stored origin/credential/profile keys.
  Unsafe/alternate authority entries are visibly quarantined from opening,
  background checks and active credentials. The equivalent canonical
  numeric/IPv6 endpoint is still protected from other site's requests.
  Already canonical ordinary valid entries remain usable. A stored
  `fass.example` cannot be identified as previously typed sharp-s text;
  it remains `fass.example`.
- To correct a quarantined entry, Edit site shows old/new identities and
  asks for confirmation. A change of address starts fresh storage without
  moving credentials or old grants. Collisions with another saved profile
  (including a quarantined alias) are refused until the user resolves them.
  No automatic cookie or credential migration/merge. Correction requires
  dedicated WebView profiles; it is refused when the WebView falls back to
  shared storage. An old shared cookie jar may already contain sessions
  obtained through legacy aliases: quarantine is not proof that such
  pre-existing shared sessions were revoked. A reviewed correction reserves
  a verified unused profile name and uses durable cleanup protection and
  commit/rollback before requesting any old-profile cleanup. The exact row
  and both origin spellings are inactive before the write and stay inactive
  until a confirmed result. If commit and rollback are uncertain, the old
  profile stays protected; the process refuses opening, probing, downloads,
  explicit browser handoff or another correction for that identity, and
  list writes/exports until a full restart. This applies even if the candidate
  is already visible in SharedPreferences memory. A feed key typed before
  correction confirmation is discarded; enter it only after the new
  identity is confirmed saved. Before publishing the new identity, clear
  every encrypted alert key for the corrected entry ID (including stale
  keys for previously used destinations) and every app-owned encrypted
  HTTP login at its destination host/port. The existing login scope lacks
  scheme, so any other saved same host/port owner, even on the opposite
  scheme, blocks correction. Unknown overlapping legacy identities are
  refused rather than guessing. Only scoped encrypted values are erased;
  no password is decoded, copied or moved, and no global WebView auth
  database is cleared. Reviewed correction also skips routine unrelated
  orphan/invalid credential sweeps: its exact obsolete source login may
  remain inert under the old key until ordinary startup/list maintenance.
  Only its now-unowned old profile is eligible for retirement; a profile
  still referenced by another entry remains untouched. Both erasures must durably commit first. A confirmed
  list rollback may restore the encrypted snapshots at their original keys;
  an uncertain list write never restores destination credentials because the
  new identity may already be durable. A process interruption can therefore
  leave those credentials erased even while the old entry remains; re-enter
  them only after reviewing the confirmed saved identity. Old profile data
  remains attached/protected; no profile deletion is requested on failure.
- Complete private backup retains every original entry. Format-1 import
  with a previously accepted address/endpoint that would be rekeyed or
  refused now is rejected before generating IDs or offering replacement.
  Keep the original and correct a separate private copy. Size/recovery
  limits still apply. Sanitized share omits quarantined origins and includes
  only approved-preview origin strings, never settings or paths.

The historical `Address.origin` remains a stored identity key. Active HTTP(S)
routes, request isolation, downloads, direct app loads and alert probes
require `Address.safeNetworkUrl` (literal ASCII authority, after user
normalization). The download callback, initial cookie acquisition, every
redirect, HTTP connection and authentication retry require that same
guard, without silently normalizing an incoming authority. Runtime HTTP origin comparisons operate
only on the accepted canonical subset; untrusted unsupported authority
spellings fail closed instead of bypassing a listed-origin guard.

The app-managed HTTP download and probe code checks every controllable
request/redirect hop before cookies or credentials. This is not a guarantee
about all WebView renderer requests: Android documents that
`shouldInterceptRequest` receives the initial resource URL rather than each
redirected subresource URL. The app does not gain per-hop renderer visibility
from this parser; associated renderer redirect restrictions remain a
separate limitation. Synthetic download redirect tests cover the app-managed
path only, not arbitrary subresource redirects inside Chromium.

## Tests and remaining limits

Pure tests check canonicalization, legacy storage retention, no implicit
profile merging, protected numeric aliases and complete import refusal.
`AddressParityTest` uses the actual installed WebView JavaScript `new URL`
on an empty synthetic data document, with network/file/content access
disabled. It compares scheme/host/port for the accepted subset; compares
browser-recognized numeric aliases against protected canonical origins;
and exercises malformed IPv6, Unicode joiners, invalid punycode and malformed
numeric values. Chromium may accept context-invalid joiner sequences or an
empty A-label; the app intentionally refuses these, whether written as raw
Unicode or A-label. Excluded inputs must fail both app entry normalization
and the runtime authority guard, without requiring Chromium to reject them.
The fixture does not connect to the supplied URLs. Run it on API 29 and
35/actual current WebView before claiming device parity; source review alone
cannot establish the runtime behavior of the installed ICU and WebView.

On a disposable site list also confirm: old compressed and expanded IPv6
with distinct profiles remain distinct after restart, ordinary unrelated
edits/imports do not move them; quarantine notice and alerts don't issue
network requests; explicit correction warns and refuses collision;
with a quarantined entry previously permitting notifications and cleartext,
correct it via Check Now, then save again without changing switches and
verify both saved grants remain ASK/false and app-identification is off;
an existing feed key must not appear or be reused (a new typed key may be
saved only for the new committed identity). Refuse correction on shared
storage. Simulate durable write failure using the protected-write test
fixtures; old profile and private backup remain recoverable. Canonical entries continue to retain profile/history/permissions; complete
backup and recovery still preserve/refuse as described. URLs, credentials
or profile data must not be logged during these tests.

This is not full WHATWG URL syntax or a silent migration of all old aliases.
It does not infer user intent, merge profile cookies, carry saved HTTP
credentials to another identity, or restore an invalid address as active.
Exact same-origin independent profiles and multi-address accounts require
the separate #11/#1 architecture and credential-scoping work.

Sources: [WHATWG URL host processing](https://url.spec.whatwg.org/#hosts),
[Android ICU IDNA](https://developer.android.com/reference/android/icu/text/IDNA).
