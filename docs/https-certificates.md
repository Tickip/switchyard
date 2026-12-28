# HTTPS certificates for self-hosted sites

Switchyard uses Android System WebView for pages and Android's HTTPS connections
for downloads and background checks. This guide describes the current code as of
December 27, 2026, not a new certificate-import feature.

## Which certificate do I need?

- **Server certificate:** proves the identity of the HTTPS site. A correctly
  configured certificate from a CA Android already trusts needs no extra setup.
- **Private CA certificate:** if you run your own HTTPS CA, this public
  certificate lets Android validate servers that the CA signs. It is not the
  server's private key. Prefer a publicly trusted certificate for a DNS name
  you control where practical; there is no need to expose your service to the
  internet just to use HTTPS.
- **Client certificate (mutual TLS / mTLS):** a separate certificate and
  private key used to identify the connecting client. Installing a CA certificate
  does not provide a client certificate or enable mTLS.

Switchyard explicitly trusts both Android's system CA store and user-added CA
store throughout the app, via its [network security configuration](../android/app/src/main/res/xml/network_security_config.xml).
It does not have a per-site CA store, certificate picker, or trust exception.
WebView cancels certificate validation errors; app-managed downloads use Android's
normal HTTPS validation and fail on TLS errors. A background availability check
with an SSL error is inconclusive, not proof that the site is down or reachable.
A browser or another app can have different trust rules.

## If you administer a site with your own CA

Only consider adding a CA on an Android device and profile you own or administer,
and only for a CA you control or independently trust. Adding a CA is a broad trust
decision: Switchyard and other apps that opt into the Android user CA store can
trust certificates it signs for other domains, not just the home site.

1. Obtain the public CA certificate directly from your own CA or trusted
   administrator over a known safe route. Verify its identity and SHA-256
   fingerprint against the administrator's independent record. **Do not install
   a certificate offered by a failing website, an unsolicited download, or an
   unknown source.** Never copy a CA private key or a server private key to
   your phone, into Switchyard, or into an issue report.
2. In Android Settings, look for **Encryption & credentials** or search for
   **Install a certificate**. On devices with that option, choose **CA
   certificate** (not a Wi-Fi or VPN/user client credential). Select only the
   verified public CA certificate, review the operating system's warning, and
   authenticate to Android if required. Paths, names and restrictions vary by
   Android version, manufacturer and managed profile. If your device does not
   present the appropriate option, consult its official instructions or the
   administrator rather than weakening security. A self-signed server leaf is
   not necessarily accepted as a CA; prefer a properly configured private CA
   and server certificate chain.
3. Confirm the server presents a currently valid certificate and necessary
   intermediates for the exact hostname you saved. An IP address must be
   covered by the certificate's IP-address subject alternative name; a DNS name
   on the certificate is not an IP match. Retry the HTTPS site in Switchyard.
   If the trust store changed but the old TLS failure remains, fully stop and
   reopen the app and check the Android System WebView version.
4. If you no longer need that CA, review and remove that specific user CA
   through Android's credential settings. Avoid clearing all credentials, which
   can break other applications and networks. Removing a CA affects all
   applications using that trust anchor.

## If HTTPS still fails

| Symptom | Safe next check |
| --- | --- |
| Certificate expired or not yet valid | Check the Android clock, then verify and renew the server certificate as needed. |
| Certificate issued for another address | Use the correct HTTPS hostname or configure a certificate matching the intended DNS name/IP. Do not accept the mismatch. |
| Issuer not trusted | Verify that the server sends its correct chain and the expected CA is installed in the same Android user/work profile as Switchyard. |
| Page works but download or alert fails | Downloads and alerts use separate HTTPS requests. Verify the exact endpoint, its certificate chain, and whether it requires special authentication. An external browser session is not transferred to Switchyard. |
| TLS handshake fails or server asks for a client certificate | Check whether the server requires mTLS. The current app does not provide a client certificate. |

Do not switch to plain HTTP, turn off validation, install a trust-all certificate
handler, or grant a new CA just to dismiss an unexplained warning. Do not share
private keys, PKCS#12/PFX files, passwords, or actual authorization URLs while
troubleshooting; a sanitized error message and certificate type are sufficient.

## Client certificates: not implemented (#19 remains open)

The current app does not choose or authorize Android KeyChain client keys and
does not override WebView's client-certificate request callback (whose default
is to decline). Its separate download and background HTTPS clients also do not
select a client key. Installing a client certificate into Android does not make
Switchyard use it. There is no app-side import of PEM private keys or PKCS#12
files. If you already use a browser that supports your mTLS credentials,
Switchyard's explicit external-browser mode can open the site in that browser
without transferring Switchyard sessions or credentials; independent background
checks/downloads still have no mTLS support. Disable optional Switchyard alerts
for a site if its required client authentication prevents those checks.

A future implementation would need explicit, per-origin consent, Android's
KeyChain selection and revocation handling, and verified isolation of WebView's
host/port certificate-choice cache and any separate HTTPS clients. Do not
interpret this guide as a commitment that those paths work today.

Official references (checked December 27, 2026):
[Android network security configuration](https://developer.android.com/privacy-and-security/security-config),
[Android WebViewClient certificate callbacks](https://developer.android.com/reference/android/webkit/WebViewClient),
[Android ClientCertRequest](https://developer.android.com/reference/android/webkit/ClientCertRequest),
[Android KeyChain](https://developer.android.com/reference/android/security/KeyChain),
and [Google Pixel credential settings](https://support.google.com/pixelphone/answer/2844832?hl=en)
(the exact menus depend on the device and credential type).
