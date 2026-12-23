"""Resolve Gradle module directories and asset/source paths from settings.gradle.kts.

Shell scripts call it directly: `repo_paths.py src/main/cpp/ezerrun` prints the path in the module that has it.
"""

import os
import re
import sys

_INCLUDE_RE = re.compile(r'include\(([^)]*)\)')
_QUOTED_RE = re.compile(r'"([^"]+)"')
_PROJECT_DIR_RE = re.compile(r'project\("([^"]+)"\)\.projectDir\s*=\s*file\("([^"]+)"\)')


def module_dirs(root):
    settings = os.path.join(root, "settings.gradle.kts")
    dirs = {}
    if os.path.isfile(settings):
        text = open(settings, encoding="utf-8").read()
        for match in _INCLUDE_RE.finditer(text):
            for mod in _QUOTED_RE.findall(match.group(1)):
                rel = mod.lstrip(":").replace(":", os.sep)
                dirs[mod] = os.path.join(root, rel)
        for mod, rel in _PROJECT_DIR_RE.findall(text):
            dirs[mod] = os.path.join(root, rel.replace("/", os.sep))
    if not dirs:
        dirs[":app"] = os.path.join(root, "app")
    ordered = []
    if ":app" in dirs:
        ordered.append(dirs.pop(":app"))
    ordered.extend(dirs[k] for k in sorted(dirs))
    return ordered


def app_dir(root):
    mods = module_dirs(root)
    return mods[0] if mods else os.path.join(root, "app")


def asset_path(root, rel):
    rel_os = rel.replace("/", os.sep)
    for mod in module_dirs(root):
        candidate = os.path.join(mod, "src", "main", "assets", rel_os)
        if os.path.isfile(candidate):
            return candidate
    return os.path.join(app_dir(root), "src", "main", "assets", rel_os)


def assets_root(root, rel):
    path = asset_path(root, rel)
    marker = os.path.join("src", "main", "assets")
    idx = path.rfind(marker)
    return path[: idx + len(marker)] if idx >= 0 else os.path.join(app_dir(root), marker)


def kotlin_path(root, rel):
    rel_os = rel.replace("/", os.sep)
    for mod in module_dirs(root):
        for lang in ("java", "kotlin"):
            candidate = os.path.join(mod, "src", "main", lang, rel_os)
            if os.path.isfile(candidate):
                return candidate
    return os.path.join(app_dir(root), "src", "main", "java", rel_os)


def module_path(root, rel):
    """The file or folder [rel] in the first module that has it, or its place in :app when none does."""
    rel_os = rel.replace("/", os.sep)
    for mod in module_dirs(root):
        candidate = os.path.join(mod, rel_os)
        if os.path.exists(candidate):
            return candidate
    return os.path.join(app_dir(root), rel_os)


if __name__ == "__main__":
    if len(sys.argv) != 2:
        sys.exit("usage: repo_paths.py PATH_INSIDE_A_MODULE")
    print(module_path(os.path.dirname(os.path.dirname(os.path.abspath(__file__))), sys.argv[1]))
