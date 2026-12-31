# Releasing Ezer

A release is made from `main`. `tools/release/release.py` does the mechanical part, and the workflow **Release** runs it on GitHub, so a release needs no computer once the key is stored there.

## Version

- `versionName` is `MAJOR.MINOR.PATCH`: fixes raise the last number, new features the middle one, a change that breaks saved data or workflows the first one.
- `versionCode` only ever goes up. Android refuses to install a lower one.
- `python3 tools/release/release.py bump` raises both. Commit it in a pull request of its own, together with the notes in `docs/releases/<version>.md`. The notes are what people read in the app before they update.

## Set up once

The release key must be the one whose certificate is in `RELEASE_CERT_SHA256`. Without it installed apps can never be updated, so keep two copies in different places.

1. In the repository settings, open **Environments** and make one called `release`. Allow only the branch `main`, and add yourself as required reviewer. Then every release waits for your approval.
2. Add three secrets **to that environment**, not to the repository:

| Secret | Value |
| --- | --- |
| `EZER_KEYSTORE_BASE64` | The keystore file as base64 text |
| `EZER_KEYSTORE_PASSWORD` | Its password |
| `EZER_KEY_ALIAS` | The name of the key in it |

GitHub never shows a stored secret again. The key is only in the job that signs; the job that builds the app, with everything it downloads, does not get it.

## Release from GitHub

1. Merge the version pull request.
2. **Actions › Release › Run workflow** on `main`, then approve the signing.
3. The workflow builds one APK for all phones, collects the sources the licences ask for, signs, checks package, version, certificate and hashes, and makes a **draft**. Nobody sees a draft.
4. Open the draft, install its APK on a phone and try it. Then press **Publish**. From that moment installed apps find the update.

## Release from a computer

Put `ezerReleaseStoreFile`, `ezerReleaseStorePassword` and `ezerReleaseKeyAlias` into `~/.gradle/gradle.properties`, never into the repository. Then, on a clean and current `main`:

```bash
python3 tools/release/release.py build
tools/release/gpl-sources.sh
python3 tools/release/release.py publish docs/releases/<version>.md build/gpl-sources/ezer-<version>-gpl-sources.tar.gz
```

## What the app does with a release

- It asks GitHub for the latest published release when it is opened, at most every two minutes. A draft or a pre-release is not offered. When GitHub does not answer, nothing is shown.
- It downloads by itself only on Wi-Fi without a data limit. On mobile data or a hotspot it asks once a day, names the size, and stops asking about a version after a no. It always asks before it installs.
- It installs only a file from this repository whose size, hash, package, version and certificate are right. A file that was refused is not downloaded by itself again.
- A build signed with another key, such as a debug or perf build, cannot be updated in place. Back up, uninstall, install, restore.

## When a release is bad

Do not replace its files. Fix the problem, raise the version and release again. Until then, delete the bad release or mark it as a pre-release: the app then offers the version before it, and phones that already updated keep what they have.
