# Contributing

Help make Ezer better. The easiest way is to add usage knowledge for an app or website, which needs no code; bug reports and code are welcome too.

## Add app / website knowledge (no code needed)

The easiest contribution: write an `APP.md` for an app or a `SITE.md` for a website, or improve an existing one. They are plain-text Markdown files with a header, under [`core/src/main/resources/knowledge/`](../core/src/main/resources/knowledge/); general how-to skills for a few kinds of tasks live under [`core/src/main/resources/skills/`](../core/src/main/resources/skills/). See [`docs/dev/knowledge-format.md`](../docs/dev/knowledge-format.md) for the format. Knowledge files are written in English.

Ezer can get things done just by looking at the screen; for apps and websites with usage knowledge (where things are, common ways to do things, what to watch out for), it looks the knowledge up when needed and takes fewer wrong turns. The current list is in the collapsed section under "What it can do" in the [README](../README.md).

## Reporting issues

When opening an issue, please include your **phone model, Android version and Ezer version** ("About Ezer" in Settings), what you did, what you expected and what actually happened. Screenshots from "View steps" help a lot (hide anything private first). In the app, About › Send feedback can copy diagnostics for you to paste into the issue; results from Settings › Recovery & repair › Check this phone can be filed as a [device report](https://github.com/shlokkokk/Ezer/issues/new?template=device-report.yml).

## Contributing code

PRs welcome. Start with [`docs/dev/architecture.md`](../docs/dev/architecture.md) (written against the current code, with class names and file paths). Please include unit tests with your changes.

When you open a PR, keep **"Allow edits by maintainers"** checked (on by default for PRs from a personal fork). If a PR is close but needs a few fixes (an edge case, a missing translation, a rebase onto the latest `main`), a maintainer can add commits on top of yours on your PR branch and merge it, instead of you having to iterate on every change. Your commits stay as they are (no force-push), and the merge keeps you as the author. If edits are not allowed, a maintainer has to open a separate PR to make the fixes; you'll still be credited with `Co-authored-by`, but your original PR will be closed in favour of the new one. The `PR policy` check fails while the option is off.

### Build and test

Requires JDK 17 and the Android SDK (`sdk.dir` in `local.properties`, or the `ANDROID_HOME` environment variable). CLI tests also require Python 3.10+; select an interpreter with `-PezerPython=/path/to/python3`.

```bash
./gradlew :app:assembleDebug                  # debug build
./gradlew :app:assemblePerf                   # build for judging smoothness: precompiled and non-debuggable like release, debug-signed, installs over the debug build; with -PdevInstall it updates "Ezer Dev" and keeps the full log
tools/check.sh                                # everything CI runs; or one part: tools/check.sh core|cli|app|relay
./gradlew updateReadme                        # regenerate the built-in knowledge and provider lists in the READMEs
```

The debug build is not precompiled and its UI is several times slower; use the perf build to judge smoothness.

- The repository has two modules: `:core` is pure Kotlin and holds the main loop, tools, prompts and knowledge, and can be run on a computer with unit tests and a fake model; `:app` is the Android host.
- README sections between the `generated` markers are produced by `./gradlew updateReadme`; don't edit them by hand. Unit tests check that they are up to date.
- The README comes in several languages: the English `README.md` at the root is the original and the translations are in `docs/readme/`. When README.md changes, `ReadmeTranslationsTest` lists the stale translations and prints the new fingerprint to put at their top. Native speakers are welcome to improve a translation with a PR.
- The sandbox's native binaries and bundled runtime are checked into the repository; to rebuild them see [`tools/sandbox/README.md`](../tools/sandbox/README.md).
- For translation key checks and a multi-language reference CSV without a JDK or Android SDK, see [`tools/i18n/README.md`](../tools/i18n/README.md). These lightweight checks cover every UI language the resource folders define (Arabic and Persian among them) and report how many they discovered, but do not replace the JVM `StringResourcesTest` checks for exact placeholders, CLDR plural rules and language registration.
- For on-device evaluation see [`eval/README.md`](../eval/README.md).

### CI

Pull requests and pushes to `main` run on GitHub Actions ([`ci.yml`](workflows/ci.yml)); no secrets are required. The `core`, `cli`, `app` and `relay` jobs run the matching parts of [`tools/check.sh`](../tools/check.sh), some split over several machines, so `tools/check.sh` reproduces CI locally. A pull request keeps the build steps it finished, so its next push only builds what changed; tests run every time. Repository rules that can be checked mechanically (where new pages and packages go, manifest component names, vendor lists, provider presets, third-party notices) live in `RepoRulesTest`; its failure messages say what to change.

- `maintainer edits allowed` ([`pr-maintainer-edits.yml`](workflows/pr-maintainer-edits.yml)): PRs from a fork fail until "Allow edits by maintainers" is checked; ticking it doesn't start a new run, so push a commit or ask a maintainer to re-run it. Organization-owned forks, where GitHub doesn't offer the option, only get a warning.

The repository pins text files to LF in `.gitattributes`: goldens, prompts and the README are compared byte-for-byte, so line endings that vary by platform (for example an old Windows checkout with `core.autocrlf=true`) make tests and goldens disagree. If your working tree is not LF, re-checkout or convert it back to LF before running the tests or `-PupdateSnapshots`.

### Model configuration details

- Three roles: the **main model** (does the work; must support tool calling), the **vision model** (describes the UI and locates things in screenshots; off by default on a fresh install, or choose "use main model"), and the **light model** (small jobs like judging outcomes, extracting memories and understanding intent; defaults to the main model).
- “Test and save” saves the provider once its model catalog is listed; if a main model already exists, that list request is the only one sent. If there is no main model yet (initial setup or the first provider), one candidate (the typed model name if any, otherwise the recommended order) is asked to call a test tool once and becomes the main model only if that works; if it fails, the provider is still saved without a main model, the reason is shown and a “Choose main model” link is offered. A typed model ID can also be saved with “Don’t test, save anyway”. Every path that makes a model the main model (the picker, a typed name, “Use as → Main model” in provider details, resolving a legacy conflict) first test-calls exactly that model; a reply without a tool call counts as a failure, and on failure the previous main model stays. Only the current main model skips the test (`verifiedModels` just records a reply, not a tool call); resolving a legacy TTS conflict always tests. Vision, light and fallback picks from the list, and “Speech only” marks, make no test call. Any manually typed model name (any role, any fallback slot, including via “Use as” in provider details) is test-called once first, and a vision model accepts a plain reply; a main-fallback pick from a provider saved without testing is test-called too. Selecting a model group as the main model and an account sign-in setting the main model are not test-called. Speech synthesis is tested by playing a sample in Voice model settings.
- Capability tags on the model list (tool calling, vision, context length) show what the API reports; anything it does not report falls back to the preset's initial values and is marked "unconfirmed". They are for reference only and never block anything. Vision can be set by the user with the "Can see images" switch in a model's "Use as" sheet (stored per provider and model name, and it beats both the list and the initial values); when the vision role uses the main model's own config (including "use main model"), the main model counts as seeing too. That is derived when the config is resolved, not written into the stored flags.
- "Vision grounding verified" lives in "Developer options" in Settings (visible in debug builds) and applies to the current vision model.

### Docs

The developer docs index and reading order are in [`docs/dev/README.md`](../docs/dev/README.md); the user docs index is [`docs/README.md`](../docs/README.md).

- [`docs/dev/architecture.md`](../docs/dev/architecture.md): overall structure.
- [`docs/dev/knowledge-format.md`](../docs/dev/knowledge-format.md): format of app and website knowledge and skills.
- [`docs/dev/skill-scripts.md`](../docs/dev/skill-scripts.md): sandbox scripts that come with knowledge and skills.
- User-facing guides: [features in detail](../docs/features.md), [models and sign-in](../docs/models.md), [Ask and Autonomous](../docs/modes.md), [phone control setup](../docs/setup-guide.md), [FAQ](../docs/faq.md), [use Ezer from a computer](../docs/computer.md), [computer CLI / Skill](../docs/computer-install.md), [computer access (MCP)](../docs/mcp.md), [disclaimer, data and privacy](../docs/disclaimer.md).

### Releases and updates (maintainers)

- Releases are published on GitHub Releases with tags `vX.Y.Z`, with the APK attached to the release.
- Releases are built from the `release` build type and signed with the release key. How to make one, on GitHub or on a computer: [docs/dev/release.md](../docs/dev/release.md). Each release carries two APKs with the same version and signature: `Ezer-vX.Y.Z.apk` (all architectures) and `Ezer-vX.Y.Z-arm64.apk` (arm64-v8a native libraries only, smaller); **upload the all-architecture APK first**. Older app versions take the first `.apk` asset. Current versions take `-arm64.apk` on devices that support arm64-v8a and the all-architecture APK elsewhere. Keep the all-architecture name unchanged; the install-by-computer guide and older app versions look for it.
- Update checks: each time you open the app it queries `https://api.github.com/repos/shlokkokk/Ezer/releases/latest` and no other address.
- After you tap "Download update" on the About page, the system download service fetches the APK in the background; you can watch progress, delete the download or retry after a failure, and it is still there after reopening the app. When it finishes, tap "Install update", allow Ezer to install unknown apps the first time, then confirm on the system installer. Before installing, Ezer checks the APK size, the SHA-256 published with the release asset, the package name, the version and the signing certificate, and the system installer verifies the signature again; a build you compiled and signed yourself cannot be installed over the official one without uninstalling first. A file that was refused is not downloaded by itself again. If a release has no APK, the release page is opened instead.
