# Bounded URL identity update (#32)

## Implemented

- New Unicode entry input uses Android ICU UTS #46 nontransitional ToASCII
  with bidi/joiner checks. Existing ordinary ASCII entries do not change.
  On the JVM, Android API stubs cannot prove the platform IDNA algorithm;
  a round-trip fallback refuses potentially lossy Unicode mappings.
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
  No automatic cookie or credential migration/merge.
- Complete private backup retains every original entry. Format-1 import
  with a previously accepted address/endpoint that would be rekeyed or
  refused now is rejected before generating IDs or offering replacement.
  Keep the original and correct a separate private copy. Size/recovery
  limits still apply. Sanitized share omits quarantined origins and includes
  only approved-preview origin strings, never settings or paths.

The historical `Address.origin` remains a stored identity key. Active HTTP(S)
routes, request isolation, downloads, direct app loads and alert probes
require `Address.safeNetworkUrl`. Runtime HTTP origin comparisons operate
only on the accepted canonical subset; untrusted unsupported authority
spellings fail closed instead of bypassing a listed-origin guard.

## Tests and remaining limits

Pure tests check canonicalization, legacy storage retention, no implicit
profile merging, protected numeric aliases and complete import refusal.
`AddressParityTest` uses the actual installed WebView JavaScript `new URL`
on an empty synthetic data document, with network/file/content access
disabled. It compares scheme/host/port for the accepted subset; compares
browser-recognized numeric aliases against protected canonical origins;
and exercises malformed IPv6, Unicode joiners, invalid punycode and malformed
numeric values. It does not connect to the supplied URLs. Run it on API 29
and 35/actual current WebView before claiming device parity. No emulator
or device has been run in the source-only implementation.

On a disposable site list also confirm: old compressed and expanded IPv6
with distinct profiles remain distinct after restart, ordinary unrelated
edits/imports do not move them; quarantine notice and alerts don't issue
network requests; explicit correction warns and refuses collision;
canonical entries continue to retain profile/history/permissions; complete
backup and recovery still preserve/refuse as described. URLs, credentials
or profile data must not be logged during these tests.

This is not full WHATWG URL syntax or a silent migration of all old aliases.
It does not infer user intent, merge profile cookies, carry saved HTTP
credentials to another identity, or restore an invalid address as active.
Exact same-origin independent profiles and multi-address accounts require
the separate #11/#1 architecture and credential-scoping work.

Sources: [WHATWG URL host processing](https://url.spec.whatwg.org/#hosts),
[Android ICU IDNA](https://developer.android.com/reference/android/icu/text/IDNA).
