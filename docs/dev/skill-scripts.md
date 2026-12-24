# Sandbox scripts

Skills and website knowledge can include scripts in a `scripts/` folder inside their own directory. After packaging, these directories appear in the sandbox under `/opt/ezer/skills/` and are run in the sandbox by `run_bundled_script`. Parameters:

- `source`: the directory containing the script, i.e. the `scriptSource` given in `knowledge_read` and `skill_read` results, for example `skills/documents`;
- `script`: the script path inside that directory, for example `scripts/extract_pdf.py`;
- `args`: an array of arguments (at most 50), passed to the script as is, without a shell in between;
- `timeoutSec`: time limit, 1 to 600 seconds, 60 by default.

The interpreter is chosen by extension: `.py` uses python3, `.mjs` and `.js` use node, `.cjs` also uses node, `.sh` uses sh, and `.bash` uses bash (`ScriptManifest.interpreterFor`).

## Imported skills

Skills imported from elsewhere (see "Importing skills from elsewhere" in `architecture.md`) are synced to `/opt/ezer/skills/imported/<name>/`, and `source` is `imported/<name>`. They are stored unchanged and have no manifest of their own, so Ezer generates one when importing (`SkillDeps.manifest`, stored only in the sandbox copy; the original is untouched):

- The interpreter is chosen by extension; files without an extension are checked for a shebang (python, node, bash, sh). It is written to the manifest entry's `interpreter`.
- Dependencies are scanned from the scripts: Python imports (excluding the standard library and modules bundled with the skill, with common import names mapped to pip names, such as `PIL` to `pillow`), `requirements.txt`, `package.json` dependencies, JS `require` / `import`, and commands mentioned in the text (such as `markitdown`, `bash`). They are written as `apk:<package>`, `py:<pip name>=<import name>` and `npm:<package>`.
- They are installed the first time any script of the skill runs: `apk add`, preferring the Alpine `py3-<name>` package when it exists, otherwise `pip install --break-system-packages`; npm packages go to `/opt/ezer/node_modules`, which is reachable by walking up from the skill directory. Installed packages are remembered in the process and not installed again during this run; if installation fails it reports what is missing. Installing needs the network and, like any other command, is governed by "Allow scripts to go online" (on by default); when that is off installation fails with a hint to turn it on.

The repository currently has one script:

| Script | Location | What it does | Needs |
|---|---|---|---|
| `scripts/extract_pdf.py` | `skills/documents/` | Extracts text from text-based PDFs, by page, with metadata, or into a file; scanned documents are not handled | Alpine package `py3-pypdf` |

These locations are under `core/src/main/resources/`. Every script supports `--help`, exits non-zero on error and writes a one-line reason to standard error.

## `scripts/manifest.json`

Every directory with scripts has a `scripts/manifest.json`, an array with one entry per script:

```json
[
  {"file": "scripts/extract_pdf.py", "runnable": true, "needs": ["apk:py3-pypdf"]}
]
```

- `file`: the script path relative to the directory; entries that are not relative paths inside the directory are dropped.
- `runnable`: whether it can run in the sandbox. Scripts with `false` only document what is missing, and `run_bundled_script` refuses them.
- `reason`: optional, the reason when `runnable` is `false`.
- `needs`: the dependency list. `apk:<package>` means the Alpine package is required (it must be in `SANDBOX_PACKAGES`); `net` means network access is required.
- `network`: whether network access is needed. When it is `true` and the user turned off "Allow scripts to go online" under Settings › App › Advanced › Runtime (on by default), `run_bundled_script` refuses to run and suggests turning it on.

Parsing and the "can it run right now" check are in `core/.../knowledge/ScriptManifest.kt`; `BundledScriptsManifestTest` checks that scripts named in manifests and docs match the script files.

## Runtime

The sandbox is based on Alpine 3.22. `SANDBOX_PACKAGES` (`core/.../cap/sandbox/SandboxPackages.kt`) lists the packages bundled with the APK and is the authoritative list. Broadly: Python and Node runtimes (with packaging tools such as pip and npm); packages for documents and images (such as py3-pypdf used by the PDF script, poppler-utils, py3-pillow, and CJK-capable fonts); common command-line tools (such as curl, zip, git and jq); and tzdata so commands handle local time in the phone's current time zone.
These packages are installed at build time into the runtime bundled with the APK (`tools/sandbox/build-runtime.py`, see `tools/sandbox/README.md`). When the package set changes, the runtime version changes too, and the phone unpacks it again automatically on start.
