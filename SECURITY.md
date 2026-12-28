# Security policy

## Reporting a vulnerability

Switchyard handles home-network addresses, website data, saved credentials and
alert keys. Please report suspected vulnerabilities privately, not in public
issues, pull requests, comments or discussions.

1. Open the repository's [Security advisories](https://github.com/Tickip/switchyard/security/advisories).
2. Choose **Report a vulnerability**, if available, and submit your report there.
   GitHub shares the report privately with the maintainers.
3. If that button is unavailable, open a public issue asking for a private
   security contact. Do not include the vulnerability details or proof of concept
   in that issue; wait until a private channel has been arranged.

Useful information in a private report:

- Switchyard version, Android version and Android System WebView version.
- The affected feature, what you expected and what occurred, and any prerequisites.
- Steps to reproduce with a test site and dummy credentials, if possible.
- What data or permissions could be affected.
- A proposed fix, if you have one.

Use only systems you own or are authorized to test. Even in a private report,
remove real passwords, session cookies, tokens, alert keys, private addresses
and other personal information. Please coordinate disclosure with maintainers
before publishing the details.

## Versions

Please check the [latest published release](https://github.com/Tickip/switchyard/releases/tag/android-latest)
when safe to do so. Include the version actually affected, even if it is older.
There is no published fixed support window or response-time guarantee.

## Ordinary bugs

For crashes or feature problems that do not have a security impact, use the
[bug report form](https://github.com/Tickip/switchyard/issues/new/choose).
The [security notes](docs/usage-and-security.md#security-notes) explain known limitations
and the app's current security model.
