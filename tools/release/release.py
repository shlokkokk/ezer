#!/usr/bin/env python3
"""Cut an Ezer release: the mechanical half of a release (docs/dev/release.md).

  changes            previous tag and the commit subjects since it (input for the release notes)
  bump [VERSION]     raises versionName and versionCode in app/build.gradle.kts, for a pull request of its own
  build              on a clean, current main: builds the APK, signs it with the key of this computer and runs `verify`
  sign               signs the APK that is already built, with the key named in EZER_KEYSTORE, EZER_KEYSTORE_PASSWORD and EZER_KEY_ALIAS
  verify [VERSION]   checks the signed APK: package, version, not debuggable, page size and the release certificate
  publish NOTES SOURCES
                     re-verifies and makes a draft release with the APK, the hashes and the archive of sources that
                     the licences ask for. A person reads it and publishes it; only then the tag exists and phones see it

Every check stops the script with an error. Nothing is pushed to main.
Standard library only; needs git, gh and the Android SDK (local.properties sdk.dir or ANDROID_HOME).
"""

from __future__ import annotations

import argparse
import hashlib
import os
from pathlib import Path
import re
import subprocess
import sys

HERE = Path(__file__).resolve().parent
REPO_ROOT = HERE.parents[1]  # tools/release -> repo root
GRADLE_FILE = REPO_ROOT / "app" / "build.gradle.kts"
APK_DIR = REPO_ROOT / "app" / "build" / "outputs" / "apk" / "release"
GITHUB_REPO = "shlokkokk/ezer"
PACKAGE = "com.shlok.ezer"
# Certificate fingerprint of the release key (CN=Ezer, O=shlokkokk); a different certificate means local signing is misconfigured and existing users could not update
RELEASE_CERT_SHA256 = "bea2dc897baebe9b3f8ac30a842945c1ab038c24ec88fa3ef1fde870efc2724f"
SIGNING_PROPS = ["ezerReleaseStoreFile", "ezerReleaseStorePassword", "ezerReleaseKeyAlias"]
SIGNING_ENV = ["EZER_KEYSTORE", "EZER_KEYSTORE_PASSWORD", "EZER_KEY_ALIAS"]
VERSION = re.compile(r"[0-9]+\.[0-9]+\.[0-9]+")


class ReleaseError(Exception):
    pass


# ---- pure helpers (unit-tested) ----

def read_version(gradle: str) -> tuple[str, int]:
    name = re.search(r'versionName = "([^"]+)"', gradle)
    code = re.search(r"versionCode = ([0-9]+)", gradle)
    if not name or not code:
        raise ReleaseError("versionName/versionCode not found in app/build.gradle.kts")
    return name.group(1), int(code.group(1))


def next_version(version: str) -> str:
    major, minor, patch = version.split(".")
    return f"{major}.{minor}.{int(patch) + 1}"


def bump(gradle: str, version: str) -> tuple[str, int]:
    """Returns the gradle text with versionName = version and versionCode + 1, and the new code."""
    current, code = read_version(gradle)
    if not VERSION.fullmatch(version):
        raise ReleaseError(f"version must look like 1.2.3, got {version!r}")
    if tuple(map(int, version.split("."))) <= tuple(map(int, current.split("."))):
        raise ReleaseError(f"{version} is not newer than the current {current}")
    text = gradle.replace(f'versionName = "{current}"', f'versionName = "{version}"', 1)
    text = re.sub(r"versionCode = [0-9]+", f"versionCode = {code + 1}", text, count=1)
    return text, code + 1


def apk_names(version: str) -> list[str]:
    """One file that installs on every phone, so nobody has to choose."""
    return [f"Ezer-v{version}.apk"]


def parse_badging(text: str) -> dict:
    m = re.search(r"package: name='([^']+)' versionCode='([0-9]+)' versionName='([^']+)'", text)
    if not m:
        raise ReleaseError("cannot read package info from aapt2 output")
    return {"package": m.group(1), "code": int(m.group(2)), "name": m.group(3)}


def is_debuggable(badging: str) -> bool:
    return "application-debuggable" in badging


def hash_lines(files: list[Path]) -> str:
    """The lines `sha256sum --check` reads."""
    lines = []
    for file in files:
        sha = hashlib.sha256()
        with file.open("rb") as f:
            for block in iter(lambda: f.read(1 << 20), b""):
                sha.update(block)
        lines.append(f"{sha.hexdigest()}  {file.name}")
    return "\n".join(lines) + "\n"


def parse_certs(text: str) -> list[str]:
    """Every certificate that signed the APK, each once. Build tools 37 write `V3.0 Signer:` where older ones write `Signer #1`."""
    found = re.findall(r"^(?!Source Stamp).*\bSigner\b.*certificate SHA-256 digest: ([0-9a-f]{64})", text, re.MULTILINE)
    return list(dict.fromkeys(found))


def read_properties(text: str) -> dict:
    props = {}
    for line in text.splitlines():
        line = line.strip()
        if not line or line.startswith("#") or "=" not in line:
            continue
        key, value = line.split("=", 1)
        props[key.strip()] = value.strip()
    return props


# ---- environment ----

def run(*args: str, capture: bool = True) -> str:
    result = subprocess.run(args, cwd=REPO_ROOT, text=True, capture_output=capture)
    if result.returncode != 0:
        detail = (result.stderr or result.stdout or "").strip() if capture else ""
        raise ReleaseError(f"`{' '.join(args)}` failed: {detail}")
    return result.stdout if capture else ""


def sdk_dir() -> Path:
    local = REPO_ROOT / "local.properties"
    if local.exists():
        sdk = read_properties(local.read_text()).get("sdk.dir")
        if sdk:
            return Path(sdk)
    for env in ("ANDROID_HOME", "ANDROID_SDK_ROOT"):
        if os.environ.get(env):
            return Path(os.environ[env])
    raise ReleaseError("Android SDK not found: set sdk.dir in local.properties or ANDROID_HOME")


def build_tool(name: str) -> str:
    # Windows ships aapt2.exe and apksigner.bat.
    tools = sorted(
        (f for d in (sdk_dir() / "build-tools").iterdir() for f in (d / name, d / f"{name}.exe", d / f"{name}.bat") if f.is_file()),
        key=lambda f: [int(p) if p.isdigit() else 0 for p in re.split(r"[.-]", f.parent.name)],
    )
    if not tools:
        raise ReleaseError(f"{name} not found in the SDK's build-tools")
    return str(tools[-1])


def check_signing_config() -> None:
    home = Path(os.environ.get("GRADLE_USER_HOME", Path.home() / ".gradle"))
    path = home / "gradle.properties"
    props = read_properties(path.read_text()) if path.exists() else {}
    missing = [k for k in SIGNING_PROPS if not props.get(k)]
    if missing:
        raise ReleaseError(f"release signing not set up in {path}: missing {', '.join(missing)} (docs/dev/release.md)")
    store = props["ezerReleaseStoreFile"]
    if not Path(store).expanduser().is_file():
        raise ReleaseError(f"ezerReleaseStoreFile points to a missing file: {store}")


def check_main_current() -> None:
    if run("git", "branch", "--show-current").strip() != "main":
        raise ReleaseError("not on main")
    if run("git", "status", "--porcelain").strip():
        raise ReleaseError("working tree has uncommitted changes")
    run("git", "fetch", "-q", "origin", "main", "--tags")
    if run("git", "rev-parse", "HEAD").strip() != run("git", "rev-parse", "origin/main").strip():
        raise ReleaseError("local main differs from origin/main: pull or push first")


def tag_exists(tag: str) -> bool:
    return bool(run("git", "ls-remote", "--tags", "origin", f"refs/tags/{tag}").strip())


# ---- commands ----

def cmd_changes(_args) -> None:
    tags = run("git", "tag", "--merged", "HEAD", "--list", "v[0-9]*", "--sort=-v:refname").split()
    print(f"previous release: {tags[0] if tags else 'none'}")
    print(run("git", "log", f"{tags[0]}..HEAD" if tags else "HEAD", "--no-merges", "--format=%h %s"), end="")


def cmd_bump(args) -> None:
    gradle = GRADLE_FILE.read_text(encoding="utf-8")
    text, code = bump(gradle, args.version or next_version(read_version(gradle)[0]))
    GRADLE_FILE.write_text(text, encoding="utf-8", newline="\n")
    print(f"{read_version(text)[0]} (versionCode {code}): commit it and open a pull request")


def cmd_build(_args) -> None:
    check_main_current()
    check_signing_config()
    version, _ = read_version(GRADLE_FILE.read_text(encoding="utf-8"))
    if tag_exists(f"v{version}"):
        raise ReleaseError(f"v{version} is already published: raise the version with `bump` first")
    run(str(REPO_ROOT / ("gradlew.bat" if os.name == "nt" else "gradlew")), ":app:assembleRelease", capture=False)
    verify(version)


def cmd_sign(_args) -> None:
    keys = {name: os.environ.get(name, "") for name in SIGNING_ENV}
    missing = [name for name, value in keys.items() if not value]
    if missing:
        raise ReleaseError(f"no release key: {', '.join(missing)} not set")
    if not Path(keys["EZER_KEYSTORE"]).is_file():
        raise ReleaseError("EZER_KEYSTORE points to a missing file")
    version, _ = read_version(GRADLE_FILE.read_text(encoding="utf-8"))
    for abi, name in zip(("universal",), apk_names(version)):
        built = APK_DIR / f"app-{abi}-release-unsigned.apk"
        if not built.is_file():
            raise ReleaseError(f"missing {built.name}: run assembleRelease first")
        # The password stays in the environment. On the command line other programs could read it.
        run(build_tool("apksigner"), "sign", "--ks", keys["EZER_KEYSTORE"], "--ks-pass", "env:EZER_KEYSTORE_PASSWORD",
            "--ks-key-alias", keys["EZER_KEY_ALIAS"], "--v4-signing-enabled", "false", "--out", str(APK_DIR / name), str(built))
    verify(version)


def verify(version: str | None = None) -> list[Path]:
    name, code = read_version(GRADLE_FILE.read_text(encoding="utf-8"))
    version = version or name
    if version != name:
        raise ReleaseError(f"app/build.gradle.kts says {name}, not {version}")
    aapt2, apksigner = build_tool("aapt2"), build_tool("apksigner")
    apks = [APK_DIR / n for n in apk_names(version)]
    for apk in apks:
        if not apk.is_file():
            raise ReleaseError(f"missing {apk.relative_to(REPO_ROOT)}: run build first")
        badging = run(aapt2, "dump", "badging", str(apk))
        info = parse_badging(badging)
        if info != {"package": PACKAGE, "code": code, "name": version}:
            raise ReleaseError(f"{apk.name}: expected {PACKAGE} {version} ({code}), got {info}")
        if is_debuggable(badging):
            raise ReleaseError(f"{apk.name} is debuggable")
        run(build_tool("zipalign"), "-c", "-P", "16", "4", str(apk))
        certs = parse_certs(run(apksigner, "verify", "--print-certs", str(apk)))
        if certs != [RELEASE_CERT_SHA256]:
            raise ReleaseError(f"{apk.name} is not signed with the release key: {certs}")
        print(f"ok {apk.name}  {apk.stat().st_size} bytes  {version} ({code})  release key")
    return apks


def cmd_verify(args) -> None:
    verify(args.version)


def cmd_publish(args) -> None:
    notes, sources = Path(args.notes), Path(args.sources)
    if not notes.is_file() or not notes.read_text(encoding="utf-8").strip():
        raise ReleaseError(f"release notes missing or empty: {notes}")
    if not sources.is_file() or sources.stat().st_size == 0:
        raise ReleaseError(f"archive of sources missing or empty: {sources}")
    version, _ = read_version(GRADLE_FILE.read_text(encoding="utf-8"))
    apks = verify(version)
    if run("git", "status", "--porcelain", "--untracked-files=no").strip():
        raise ReleaseError("working tree has uncommitted changes")
    run("git", "fetch", "-q", "origin", "main")
    head = run("git", "rev-parse", "HEAD").strip()
    if head != run("git", "rev-parse", "origin/main").strip():
        raise ReleaseError("this is not the newest main")
    tag = f"v{version}"
    if tag_exists(tag):
        raise ReleaseError(f"{tag} is already published")
    hashes = APK_DIR / "SHA256SUMS.txt"
    hashes.write_text(hash_lines([*apks, sources]), encoding="utf-8", newline="\n")
    files = [*apks, hashes, sources]
    url = run("gh", "release", "create", tag, "--repo", GITHUB_REPO, "--target", head, "--title", f"Ezer {version}",
              "--notes-file", str(notes), "--draft", *map(str, files)).strip()
    uploaded = {}
    for line in run("gh", "release", "view", tag, "--repo", GITHUB_REPO, "--json", "assets",
                    "-q", '.assets[] | "\\(.name) \\(.size) \\(.state)"').splitlines():
        name, size, state = line.split()
        uploaded[name] = (int(size), state)
    for file in files:
        if uploaded.get(file.name) != (file.stat().st_size, "uploaded"):
            raise ReleaseError(f"{file.name} did not upload cleanly: {uploaded.get(file.name)}")
    print(f"draft, nobody sees it yet: {url}")


def main(argv=None) -> int:
    parser = argparse.ArgumentParser(description=__doc__, formatter_class=argparse.RawDescriptionHelpFormatter)
    sub = parser.add_subparsers(dest="command", required=True)
    sub.add_parser("changes").set_defaults(func=cmd_changes)
    p = sub.add_parser("bump")
    p.add_argument("version", nargs="?")
    p.set_defaults(func=cmd_bump)
    sub.add_parser("build").set_defaults(func=cmd_build)
    sub.add_parser("sign").set_defaults(func=cmd_sign)
    p = sub.add_parser("verify")
    p.add_argument("version", nargs="?")
    p.set_defaults(func=cmd_verify)
    p = sub.add_parser("publish")
    p.add_argument("notes")
    p.add_argument("sources")
    p.set_defaults(func=cmd_publish)
    args = parser.parse_args(argv)
    try:
        args.func(args)
    except ReleaseError as e:
        print(f"error: {e}", file=sys.stderr)
        return 1
    return 0


if __name__ == "__main__":
    sys.exit(main())
