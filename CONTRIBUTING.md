# Contributing to Klefki

Thanks for helping. Issues and pull requests can be in English or Portuguese.

## Before you start

- **Found a vulnerability?** Do not open an issue. Report it privately, as described in [SECURITY.md](SECURITY.md).
- **Found a bug?** Open an issue with the bug form. Never paste a secret key, an `otpauth://` link, a QR code, the
  12 words or a backup file, not even an old one.
- **Want a new feature, or a change to the vault, the backup file or the pairing protocol?** Open an issue first, so we
  agree on the direction before you write code. Those formats have to keep opening on every published version.

## Building and testing

[docs/BUILDING.md](docs/BUILDING.md) has the requirements and the commands. Use npm, never another package manager.
Run the tests of the part you changed:

| Part | Command |
|---|---|
| Android app and shared code | `./gradlew :shared:testAndroidHostTest :androidApp:assembleDebug` |
| Extension | `cd extension && npm ci && npm test && npm run typecheck && npm run build` |
| Relay | `cd relay && npm ci && npm test` (with `DATABASE_URL` for the cloud tests) |

## Rules that are easy to miss

- **Vault fields:** a new field raises the schema version and needs a new golden test. Never edit an existing golden.
  Read [docs/compatibilidade.md](docs/compatibilidade.md) first.
- **Protocol:** the app and the extension share the vectors in `protocol/vectors.json`. Both must reproduce them.
- **Interface:** the text is in Brazilian Portuguese, and the visual rules are in [DESIGN.md](DESIGN.md).
- **Privacy:** anything new that leaves the device has to be in [PRIVACY.md](PRIVACY.md).

## Pull requests

- Keep each pull request to one subject, and add a test that fails without your change.
- Write commits in English as [Conventional Commits](https://www.conventionalcommits.org/), for example
  `fix(extension): return focus to the button`.
- Add a line to "Unreleased" in [CHANGELOG.md](CHANGELOG.md) when a user would notice the change.
- The CI has to pass. The iOS job is informative.

By contributing, you agree that your work is licensed under [AGPL-3.0-or-later](LICENSE).
