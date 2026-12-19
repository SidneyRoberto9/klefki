<div align="center">

<img src="brand/logo/final/svg/klefki-icon.svg" width="96" alt="Klefki icon">

# Klefki

**Two-factor codes on your phone, filled in for you on your PC.**

[![CI](https://github.com/SidneyRoberto9/klefki/actions/workflows/ci.yml/badge.svg)](https://github.com/SidneyRoberto9/klefki/actions/workflows/ci.yml)
[![Release](https://img.shields.io/github/v/release/SidneyRoberto9/klefki?label=release)](https://github.com/SidneyRoberto9/klefki/releases/latest)
[![License: AGPL-3.0-or-later](https://img.shields.io/badge/license-AGPL--3.0--or--later-blue.svg)](LICENSE)

[**Download the latest release**](https://github.com/SidneyRoberto9/klefki/releases/latest) · Android · Chrome, Edge and Firefox

</div>

![A sign-in page asking for a two-factor code on the PC, and Klefki on the phone sending it](docs/screenshots/hero.png)

Klefki is a TOTP authenticator for Android with a companion browser extension. When a site on your computer asks for
a two-factor code, the extension asks your phone. You open Klefki, it shows which site is asking, and the code lands in
the field on the PC. Everything between the two is end-to-end encrypted.

## Why

Two-factor codes protect almost every account worth having, and every one of them ends the same way: pick up the
phone, unlock it, find the account, and type six digits into the computer before the timer runs out. Several times a
day.

The usual ways out make you trade something away. Desktop authenticators put the second factor on the same machine as
the password. Synced authenticators hand your secrets to a vendor's cloud you cannot inspect. Browser autofill of codes
usually means a password manager holding everything.

Klefki keeps the secrets on the phone, where the second factor belongs, and only removes the typing. The bridge to the
PC carries sealed messages through a small relay that can be self-hosted and never sees a code, a site or an account
name. The whole thing is open source.

## Features

- **Fills the code on your PC.** The extension spots the code field, asks the phone, and fills it in once you open
  Klefki. It never submits the form for you.
- **One tap, then none.** The first time a computer asks for a site, you confirm the account. After that, codes for
  that site go to that computer as soon as you unlock.
- **Built against phishing.** The phone always shows the full address of the site asking. Automatic sending only
  happens for the exact origin you confirmed, over HTTPS, from the computer you confirmed it on. Look-alike domains
  start from zero.
- **Biometric lock.** Fingerprint or face unlock, with the device PIN as fallback, and the app locks again after a
  delay you choose.
- **Pairing you can check.** The phone and the extension show the same 6-digit code, and pairing only finishes after
  you confirm it on both.
- **Organized the way you think.** Groups that collapse, accounts pinned to the top, search, nicknames for accounts
  that share a service, and drag to reorder. Service logos for the big names, initials for the rest.
- **Easy to bring your accounts in.** Scan a QR code, read one from a picture, type the key, or import from Google
  Authenticator, Aegis and 2FAS.
- **Deleting is not final.** A deleted account goes to the trash for 90 days. Restore it, or erase it for good.
- **Encrypted backups.** Export everything to one file sealed with AES-256-GCM and a key derived from your password
  (PBKDF2-SHA256, 600,000 rounds).
- **End-to-end encrypted cloud copy.** Optional. The phone seals the vault before it leaves, the server keeps the
  last 10 versions, and a 12-word recovery code brings everything back on a new phone. Edits from
  several phones are merged, never overwritten.
- **Accounts linked to sites.** A site you confirmed once is remembered on the account, so any computer finds it.
- **Private by default.** Screenshots of the app are blocked, copied codes are marked sensitive and cleared from the
  clipboard, and Klefki has no ads, accounts or analytics of its own. The QR scanner uses Google ML Kit, which
  ships its own metrics transport: see [PRIVACY.md](PRIVACY.md) for exactly what leaves your phone.
- **Works in Chrome, Edge and Firefox.**

### Supported codes

TOTP (RFC 6238) with 6 to 10 digits, a period of 15 to 120 seconds, and SHA-1, SHA-256 or SHA-512. HOTP and Steam Guard
codes are not supported: an otpauth link with other digits or periods is refused, and HOTP entries are skipped on
import.

### Which APK

Each release has one APK per architecture. Most phones need `arm64-v8a`; older 32-bit phones need `armeabi-v7a`;
`x86_64` is for the emulator. Check the files against `SHA256SUMS.txt`.

The interface is in Brazilian Portuguese.

### Updating to 0.5.0

Update every phone that shares the same cloud copy. Version 0.5.0 changes the vault format: a phone still on 0.4.0
stops syncing and says the copy comes from a newer version, without overwriting anything, and it cannot open a backup
made by 0.5.0. Computers you already paired keep working; pair them again to get the confirmation code.

## How it works

```mermaid
sequenceDiagram
    participant P as Page on the PC
    participant E as Klefki extension
    participant R as Relay
    participant K as Klefki on the phone
    P->>E: code field appears
    E->>R: sealed request (site, time)
    K->>R: unlock: any requests?
    R-->>K: sealed request
    K->>K: shows the site, you confirm the account
    K->>R: sealed code
    R-->>E: sealed code
    E->>P: fills the field (same site only)
```

Pairing is one QR code: the phone and the browser agree on a key with ECDH P-256, and both show a 6-digit code derived
from it, so you can tell that nobody stepped in between. From then on every message is sealed with AES-256-GCM, bound to
its channel and purpose. The relay only stores those sealed blobs for 60 seconds. The extension's private key cannot be
exported, and it re-checks that the page is still on the same site before filling anything. The full protocol, with test
vectors shared by the app and the extension, is in [protocol/README.md](protocol/README.md).

## Screenshots

<table>
  <tr>
    <td align="center"><img src="docs/screenshots/app-codes.png" width="240" alt="The code list with GitHub, Google, Cloudflare and other accounts"><br><sub>Codes</sub></td>
    <td align="center"><img src="docs/screenshots/app-groups.png" width="240" alt="The code list with an open Google group and a closed Work group"><br><sub>Groups</sub></td>
    <td align="center"><img src="docs/screenshots/app-request.png" width="240" alt="The request sheet sending a GitHub code to a notebook"><br><sub>A computer asks for a code</sub></td>
  </tr>
  <tr>
    <td align="center"><img src="docs/screenshots/app-pick.png" width="240" alt="The request sheet asking which Google account to send"><br><sub>Choose the account once</sub></td>
    <td align="center"><img src="docs/screenshots/app-computers.png" width="240" alt="The list of paired computers"><br><sub>Paired computers</sub></td>
    <td align="center"><img src="docs/screenshots/app-lock.png" width="240" alt="The lock screen asking for biometrics"><br><sub>Biometric lock</sub></td>
  </tr>
  <tr>
    <td align="center"><img src="docs/screenshots/app-pair.png" width="240" alt="The pairing screen showing a 6-digit code to compare with the computer"><br><sub>Same code on both sides</sub></td>
    <td align="center"><img src="docs/screenshots/app-add.png" width="240" alt="The sheet to add an account by QR code, key or backup file"><br><sub>Add an account</sub></td>
    <td align="center"><img src="docs/screenshots/app-trash.png" width="240" alt="The trash with three deleted accounts and the days left for each"><br><sub>90-day trash</sub></td>
  </tr>
</table>

<table>
  <tr>
    <td align="center"><img src="docs/screenshots/browser-filled.png" width="420" alt="The extension popup confirming the code was filled on github.com"><br><sub>Filled on the PC</sub></td>
    <td align="center"><img src="docs/screenshots/browser-pair.png" width="420" alt="The extension popup showing the pairing QR code"><br><sub>Pair with one QR code</sub></td>
  </tr>
</table>

## Roadmap

- **iPhone app**, from the same shared code.

## Privacy

What leaves the device, what never does, and how long the relay keeps it: [PRIVACY.md](PRIVACY.md).

## Building

Build and test commands for the Android app, the extension and the relay are in [docs/BUILDING.md](docs/BUILDING.md).
The release procedure is in [docs/RELEASING.md](docs/RELEASING.md) and the history in [CHANGELOG.md](CHANGELOG.md).

## Contributing

Bug reports, ideas and pull requests are welcome: start with [CONTRIBUTING.md](CONTRIBUTING.md).

## Security

Found a vulnerability? Please report it privately, as described in [SECURITY.md](SECURITY.md).

## License

[AGPL-3.0-or-later](LICENSE). Anyone who distributes Klefki, or runs a modified version of it as a service, must
publish their source under the same license.

Third-party licenses are listed in [NOTICE](NOTICE).

Klefki is the name of a Pokémon, a trademark of Nintendo and Game Freak. This project is not affiliated with them.
