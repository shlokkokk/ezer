#!/usr/bin/env bash
# Packs the sources that the licences of the sandbox programs ask for (tools/sandbox/README.md). Run it from anywhere.
# Prints the path of the archive, which goes on the release page next to the APKs.
set -euo pipefail   # stop on any failure so no release ships with missing sources
cd "$(dirname "$0")/../.."
VERSION=$(sed -n 's/.*versionName = "\(.*\)".*/\1/p' app/build.gradle.kts)
NAME=ezer-$VERSION-gpl-sources
OUT=build/gpl-sources/$NAME
rm -rf "$OUT" && mkdir -p "$OUT"
while read -r name version url sum; do
  case "$name" in ''|'#'*) continue ;; esac
  curl -fsSL "$url" -o "$OUT/$name-$version.tar.gz"
  echo "$sum  $OUT/$name-$version.tar.gz" | sha256sum -c - >&2
done < tools/sandbox/sources.lock
cp -R tools/sandbox/patches tools/sandbox/sources.lock tools/sandbox/build-native.sh tools/sandbox/README.md "$OUT/"
cp licenses/GPL-2.0.txt licenses/GPL-3.0.txt licenses/LGPL-3.0.txt "$OUT/"
# Every GPL/LGPL/MPL package in the runtime: Alpine build recipes (pinned to the aports commit recorded per package) and upstream sources,
# each checked by SHA-512; copyleft wheels baked into site-packages (license recorded in runtime/pip-requires.lock) get the sdist of the
# same version, checked against PyPI's SHA-256
python3 tools/sandbox/runtime-sources.py "$OUT/runtime" >&2
cp tools/sandbox/build-runtime.py tools/sandbox/runtime-sources.py tools/repo_paths.py \
  "$(python3 tools/repo_paths.py src/main/assets/runtime/packages.json)" "$OUT/runtime/"
cp -R tools/sandbox/runtime "$OUT/runtime/lock"
COPYFILE_DISABLE=1 tar -czf "build/gpl-sources/$NAME.tar.gz" -C build/gpl-sources "$NAME"
echo "build/gpl-sources/$NAME.tar.gz"
