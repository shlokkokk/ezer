# Sandbox native binaries: sources, licenses and source releases

The Ezer sandbox ships three executables in `device/src/main/jniLibs/arm64-v8a/`, installed with the APK into `nativeLibraryDir`.
Ezer only runs them as child processes; it never links against them.

| File | What it is | Source | Version | License |
|---|---|---|---|---|
| `libproot.so` | PRoot itself, statically linked with talloc | PRoot: the `proot` tarball in `sources.lock` plus `patches/proot-*.patch`; talloc: the `talloc` tarball in `sources.lock`, only `talloc.c`, unmodified | PRoot 5.4.0, talloc 2.4.3 | GPL-2.0-or-later (PRoot), LGPL-3.0-or-later (talloc) |
| `libproot_loader.so` | PRoot loader (static, `-nostdlib`) | Same PRoot tarball | 5.4.0 | GPL-2.0-or-later |
| `libezerrun.so` | Ezer sandbox launcher (timeouts, network isolation, cleanup, pseudo-terminal) | `device/src/main/cpp/ezerrun/ezerrun.c` | Ships with Ezer | Apache-2.0 |

Full license texts and copyright notices (`licenses/THIRD_PARTY_NOTICES.md`) live in `licenses/` at the repo root.

## Bundled runtime

The runtime (Alpine 3.22 minimal root filesystem plus Python, Node and other packages) ships inside the APK at
`device/src/main/assets/runtime/rootfs.tar.xz`. On first launch Ezer unpacks it in the background into `files/sandbox/rootfs`, offline.

- `runtime/sources.lock`: URL and SHA-256 of the minimal root filesystem, plus each package's repository, version, APKINDEX checksum and `.apk` SHA-256.
- `runtime/pip-requires.lock`: wheels baked into `site-packages` (name, version, filename, URL, SHA-256, license). The build checks every SHA-256
  and unpacks directly without running pip, so offline builds and rebuilds never depend on PyPI; after a Python minor version change, re-resolve
  from each wheel's own tags. Like `sources.lock`, this file is a required build input and the build fails without it. The lock must list every
  runtime dependency of these wheels: the build evaluates each wheel's `METADATA` `Requires-Dist` (without extras) for the runtime's Python and
  platform, and fails on any missing dependency, version mismatch, or duplicate dist-info for one name, because unpacking a wheel does not install
  dependencies the way pip does. Wheels are shipped code too, so `license` is a required field (taken from the wheel's own `METADATA`): for
  GPL/LGPL/MPL wheels, `runtime-sources.py` fetches the sdist of the same version for the source release.
- `build-runtime.py`: downloads and verifies everything in `sources.lock`, then assembles `rootfs.tar.xz`. It never runs apk: packages are
  unpacked using apk's layout and `/lib/apk/db/installed` is written from the packages' signed metadata, so apk inside the runtime sees a
  consistent database. Every `.apk` is checked against the SHA-256 in the lock file, its own RSA signature (public keys from the pinned minimal
  root filesystem), control-section checksum versus APKINDEX, and data section versus the `datahash` in the signed `.PKGINFO`. Install scripts
  and triggers that would run on the phone must each be listed in `SCRIPTS_NOT_RUN` (pinned by content SHA-256, with a reason why skipping
  them is correct), or the build fails.
  It also generates `device/src/main/java/com/shlok/ezer/cap/sandbox/BundledRuntime.kt` (version, SHA-256, size) and
  `device/src/main/assets/runtime/packages.json` (all packages, versions and licenses; the open-source licenses page is generated from it).
- Outputs are byte-for-byte reproducible:

```bash
python3 tools/sandbox/build-runtime.py --resolve   # re-resolve after changing the Alpine minor version or packages; rewrites runtime/sources.lock
python3 tools/sandbox/build-runtime.py             # builds rootfs.tar.xz, BundledRuntime.kt, packages.json
python3 tools/sandbox/build-runtime.py --check     # rebuilds and compares with the committed outputs; exits 1 on mismatch or missing output
```

`WANT` in `build-runtime.py` must match core's `SANDBOX_PACKAGES` (checked by `BundledRuntimeTest`).

`--resolve` computes the dependency closure from the branch index. When the minimal root filesystem is older than the index, a package keeps
the root filesystem's version inside the runtime (an `apk` entry in the lock cannot replace a package the root filesystem already ships), so
`--resolve` fails outright when something needs an exact version of it, and names the minirootfs version to move to.

The runtime includes `tzdata`. On every command launch, `ProcRunner.env` writes the phone's current IANA time zone into `TZ`, so the shell,
Python and Node agree with the phone's local time, including daylight saving and historical offsets; after the phone changes time zone, the
next command follows.

## Files

- `sources.lock`: one line per tarball, `name version url sha256`. Builds and source releases only use the tarballs listed here, and verify SHA-256 after download.
- `patches/`: changes to upstream sources, named `<name>-<number>-<summary>.patch`, applied with `patch -p1` in filename order. Each patch follows the license of the component it modifies.
  - `proot-0001-exitkill.patch`: adds `PTRACE_O_EXITKILL` to PRoot's trace options. When PRoot exits (even via SIGKILL) the kernel kills every traced process, so sandboxed commands never keep running in the background.
  - `proot-0002-seccomp-trap-enosys.patch`: the seccomp policy Android installs for apps sends SIGSYS for newer syscalls (io_uring, clone3, faccessat2, epoll_pwait2, rseq and others), and it takes priority over any filter installed later, so sandboxed programs die as soon as they probe one. At a SIGSYS signal stop with `si_code == SYS_SECCOMP`, PRoot rewrites the return value to `-ENOSYS` and suppresses the signal, so the program takes its own fallback. On arm64, faccessat2 with only `AT_EACCESS` is reissued as faccessat (an app's real and effective ids are always equal, so the two are equivalent) and the kernel still makes the permission decision.
  - `proot-0003-arm64-new-path-syscalls.patch`: PRoot 5.4.0's arm64 syscall table stops at statx (291), so PRoot does not recognize newer calls; when the platform allows them they reach the kernel with untranslated paths and act on host paths (for example musl's `faccessat(..., AT_EACCESS)` tries faccessat2 first and checks the wrong file). This adds those numbers and puts them on PRoot's seccomp trace list: faccessat2 and fchmodat2 get path translation like faccessat and fchmodat; execveat (bypasses execve handling), openat2 (`RESOLVE_*` rules apply to the sandboxed tree), io_uring_setup (path operations skip syscalls), the new mount API (open_tree, move_mount, fspick, mount_setattr, open_tree_attr), setxattrat and the other *xattrat calls, and file_getattr/file_setattr all return `-ENOSYS`, so callers fall back to older calls that PRoot translates normally. It also fixes the table bounds check (`index > length` becomes `>=`).
  - `proot-0004-link2symlink-fstat-nonfile.patch`: on fstat return, the link2symlink extension lstat-ed the descriptor's `/proc` link as a path; for pipes, sockets and the like (`pipe:[...]`) that lstat fails, and the old code then read an uninitialized stat struct, so depending on stack leftovers a successful fstat sometimes became -1 (EPERM). Programs that check their standard descriptors at startup (node aborts outright) failed at random. Now a failed lstat means no rewrite; the `" (deleted)"` suffix is only checked after the link is read; a vanished link target returns -errno instead of -1.
- `build-native.sh`: downloads the sources in `sources.lock`, verifies SHA-256, applies patches and cross-compiles the three binaries with NDK 28.2.13676358 (API 30).

## Reproducing the build

```bash
export ANDROID_NDK_HOME=$ANDROID_HOME/ndk/28.2.13676358
tools/sandbox/build-native.sh           # builds and overwrites the binaries in device/src/main/jniLibs/arm64-v8a/
tools/sandbox/build-native.sh --check   # rebuilds and compares SHA-256 with the committed binaries; exits 1 on mismatch
```

The build maps path prefixes and writes no build-id, so the same NDK produces byte-identical binaries. `--check` confirms the committed binaries really come from these sources.

## Publishing the source release with each APK

Every APK release must include the tarballs listed in `sources.lock`, `patches/`, the build script and the licenses, packed as `ezer-<version>-gpl-sources.tar.gz` on the same release page. From the repo root:

```bash
set -euo pipefail   # stop on any failure so no release ships with missing sources
VERSION=$(sed -n 's/.*versionName = "\(.*\)".*/\1/p' app/build.gradle.kts)
NAME=ezer-$VERSION-gpl-sources
OUT=build/gpl-sources/$NAME
rm -rf "$OUT" && mkdir -p "$OUT"
while read -r name version url sum; do
  case "$name" in ''|'#'*) continue ;; esac
  curl -fsSL "$url" -o "$OUT/$name-$version.tar.gz"
  echo "$sum  $OUT/$name-$version.tar.gz" | shasum -a 256 -c -
done < tools/sandbox/sources.lock
cp -R tools/sandbox/patches tools/sandbox/sources.lock tools/sandbox/build-native.sh tools/sandbox/README.md "$OUT/"
cp licenses/GPL-2.0.txt licenses/GPL-3.0.txt licenses/LGPL-3.0.txt "$OUT/"
# Every GPL/LGPL/MPL package in the runtime: Alpine build recipes (pinned to the aports commit recorded per package) and upstream sources,
# each checked by SHA-512; copyleft wheels baked into site-packages (license recorded in runtime/pip-requires.lock) get the sdist of the
# same version, checked against PyPI's SHA-256
python3 tools/sandbox/runtime-sources.py "$OUT/runtime"
cp tools/sandbox/build-runtime.py tools/sandbox/runtime-sources.py tools/repo_paths.py \
  "$(python3 tools/repo_paths.py src/main/assets/runtime/packages.json)" "$OUT/runtime/"
cp -R tools/sandbox/runtime "$OUT/runtime/lock"
COPYFILE_DISABLE=1 tar -czf "build/gpl-sources/$NAME.tar.gz" -C build/gpl-sources "$NAME"
```

This produces `build/gpl-sources/ezer-<version>-gpl-sources.tar.gz`. Before uploading, check it with `tar -tzf`: it should contain both source
tarballs, `patches/`, and under `runtime/` a directory for every GPL/LGPL/MPL package, every copyleft wheel, and `runtime/SOURCES.txt`
(gcc and friends are large; the whole archive is several hundred MB).
