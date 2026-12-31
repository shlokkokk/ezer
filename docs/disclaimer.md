# Disclaimer, data and privacy

## What to know first

- Save a backup in Settings before a big update. An update keeps your data, but a backup also helps when a phone is lost.
- So far it has been tried by hand mainly on one phone with Android 17, and by automated tests for older versions. Other phones may hit problems we have not seen yet; [reports are welcome](../.github/CONTRIBUTING.md#reporting-issues).
- Ezer operates third-party apps and websites on your behalf. Please read the disclaimer below first.

## Disclaimer

- Operating third-party apps and websites through automation may violate their terms of service and carries a risk of restricted features or account bans. Use your own judgment, at your own risk.
- You are responsible for actions you approve. For anything important, check the results (for which steps Ezer asks you about first, see [What Ezer asks first](modes.md)).
- The software is provided "as is", without warranty of any kind (see [LICENSE](../LICENSE)).

## Data and privacy

- **There is no Ezer server.** What you say, screen contents and screenshots go to the model provider you configure, and to the other services you connect yourself. The full list is in [Privacy](privacy.md).
- API keys and other secrets are encrypted with the Android Keystore and stored on the phone. Memories, your user profile, conversations, run records and token usage stay on the device; when Android backup or phone transfer is on, they (not the keys) go with it to your backup or new phone.
- Update checks and downloads contact GitHub, and Hugging Face for a voice pack GitHub does not have. Packages are still checked by package name, version and signing certificate before install.
- The built-in browser visits only the sites you send it to; the sandbox is online by default, and you can turn it off in Settings.

## License and third-party components

Ezer is released under the [Apache License 2.0](../LICENSE); see [NOTICE](../NOTICE) for the copyright notice.

Third-party components keep their own licenses; see [THIRD_PARTY_NOTICES.md](../licenses/THIRD_PARTY_NOTICES.md). In particular, the APK contains standalone executables `libproot.so` and `libproot_loader.so` built from PRoot (GPL-2.0-or-later, statically linked with talloc, LGPL-3.0-or-later); Ezer only runs them as child processes. Source locations and checksums are in [`tools/sandbox/sources.lock`](../tools/sandbox/sources.lock), patches are in `tools/sandbox/patches/`, and they can be rebuilt with `tools/sandbox/build-native.sh`. The sandbox runtime (a minimal Alpine Linux 3.22 root filesystem and packages) ships with the APK, and the matching source packages are attached to each release; see [`tools/sandbox/README.md`](../tools/sandbox/README.md) for how.
