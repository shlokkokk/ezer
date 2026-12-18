#!/usr/bin/env python3
"""Package every plugin under plugins/ into an installable zip (manifest.json at the zip root, skills/scripts/docs copied as is)."""
import json
import os
import sys
import zipfile

ROOT = os.path.dirname(os.path.abspath(__file__))
DIST = os.path.join(ROOT, "dist")

# Not part of a package: Python bytecode caches and the records Finder leaves in folders.
SKIP_DIRS = ("__pycache__",)
SKIP_FILES = (".DS_Store",)


def entry_name(rel: str) -> str:
    """Turn a relative path into a zip entry name, always with `/`.

    On Windows os.path.relpath returns backslashes, and the app installer treats entries with a backslash (or colon)
    as unsafe and rejects the whole package (PluginInstaller.checkName), so they are replaced before writing the zip.
    """
    return rel.replace("\\", "/")


def plugin_entries(src: str):
    """Yield (zip entry name, disk path) pairs; __pycache__, .pyc and .DS_Store are left out."""
    for dirpath, dirnames, filenames in os.walk(src):
        dirnames[:] = sorted(d for d in dirnames if d not in SKIP_DIRS)
        for fn in sorted(filenames):
            if fn.endswith(".pyc") or fn in SKIP_FILES:
                continue
            full = os.path.join(dirpath, fn)
            yield entry_name(os.path.relpath(full, src)), full


# The two manifest fields that decide the output filename. Without them there is no package, so say which one is missing.
REQUIRED_KEYS = ("id", "version")


def read_manifest(p: str, src: str) -> dict:
    """Read the plugin manifest; if it cannot be read, stop and say which plugin and why, without a Python traceback.

    manifest.json is hand-written JSON, so trailing commas, missing fields and arrays instead of objects are expected input;
    the app's PluginManifest rejects the same manifests fail-closed. So report it in plain words
    instead of handing a json.decoder / KeyError traceback to whoever is packaging.
    """
    path = os.path.join(src, "manifest.json")
    try:
        with open(path, encoding="utf-8") as f:
            m = json.load(f)
    except (OSError, ValueError) as e:  # json.JSONDecodeError is a subclass of ValueError
        raise SystemExit(f"{p}: manifest.json cannot be read: {e}")
    if not isinstance(m, dict):
        raise SystemExit(f"{p}: manifest.json must be a JSON object, got {type(m).__name__}")
    missing = [k for k in REQUIRED_KEYS if not m.get(k)]
    if missing:
        raise SystemExit(f"{p}: manifest.json is missing {', '.join(missing)}")
    return m


def build() -> int:
    os.makedirs(DIST, exist_ok=True)
    plugins = [d for d in os.listdir(ROOT)
               if os.path.isdir(os.path.join(ROOT, d)) and not d.startswith(".") and d not in ("dist", "examples")]
    for p in sorted(plugins):
        src = os.path.join(ROOT, p)
        manifest_path = os.path.join(src, "manifest.json")
        if not os.path.isfile(manifest_path):
            print(f"skip {p}: no manifest.json", file=sys.stderr)
            continue
        m = read_manifest(p, src)
        out = os.path.join(DIST, f"{m['id']}-{m['version']}.zip")
        with zipfile.ZipFile(out, "w", zipfile.ZIP_DEFLATED) as zf:
            for arcname, full in plugin_entries(src):
                zf.write(full, arcname)
        print(f"built {os.path.relpath(out, ROOT)}")
    return 0


if __name__ == "__main__":
    sys.exit(build())
