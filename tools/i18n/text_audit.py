#!/usr/bin/env python3
"""Find texts in a `strings/en.yaml` that no code shows. Every one of them would be translated for nothing.

    python3 tools/i18n/text_audit.py --check
"""

import argparse
import re
import sys
from pathlib import Path
from typing import List, Set, Tuple

REPO_ROOT = Path(__file__).resolve().parents[2]
sys.path.insert(0, str(REPO_ROOT / "tools"))
from repo_paths import module_dirs  # noqa: E402

ENTRY = re.compile(r"^(\w+):\n((?:[ #].*\n?|\n)*)", flags=re.M)


def unused(root: Path) -> List[str]:
    """Texts that no `S.group.text` asks for. Tests do not count. Android reads those with `android:` by itself."""
    camel = lambda name: re.sub("_(.)", lambda m: m.group(1).upper(), name)
    used: Set[Tuple[str, str]] = set()
    texts: List[Tuple[str, str, str]] = []
    for module in (Path(m) for m in module_dirs(str(root))):
        for file in (module / "src").glob("*/**/*.kt"):
            if "est/" not in file.as_posix().split("/src/")[1]:
                used.update(re.findall(r"\bS\.(\w+)(?:\)?::|\s*\.)(\w+)", file.read_text(encoding="utf-8")))
        file = module / "strings/en.yaml"
        if file.is_file():
            path = module.relative_to(root).as_posix()
            name = path + "Engine" if path in ("task", "voice") else module.name
            for key, fields in ENTRY.findall(file.read_text(encoding="utf-8")):
                if not re.search(r"^  android:", fields, flags=re.M):
                    texts.append((name, camel(key), f"{path}/{key}"))
    return [shown for group, key, shown in texts if (group, key) not in used]


def main() -> int:
    parser = argparse.ArgumentParser(description=__doc__, formatter_class=argparse.RawDescriptionHelpFormatter)
    parser.add_argument("--root", type=Path, default=REPO_ROOT)
    parser.add_argument("--check", action="store_true", help="fail when there is one")
    options = parser.parse_args()
    found = unused(options.root)
    print("not used anywhere: " + ", ".join(found) if found else "every text is used")
    return 1 if options.check and found else 0


if __name__ == "__main__":
    sys.exit(main())
