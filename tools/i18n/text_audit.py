#!/usr/bin/env python3
"""Sort every English text by how it moves to the typed language system.

    python3 tools/i18n/text_audit.py            # totals and one line per module
    python3 tools/i18n/text_audit.py --list     # every text that a person has to look at
    python3 tools/i18n/text_audit.py --check    # fails when a text fits no category
"""

import argparse
import re
import sys
import xml.etree.ElementTree as ET
from collections import Counter
from dataclasses import dataclass, field
from pathlib import Path
from typing import List, Set, Tuple

REPO_ROOT = Path(__file__).resolve().parents[2]
sys.path.insert(0, str(REPO_ROOT / "tools"))
from repo_paths import module_dirs  # noqa: E402

ARGUMENT = re.compile(r"%%|%(?:(\d+)\$)?([-#+ 0,(<]*\d*(?:\.\d+)?)([a-zA-Z])")
IN_CODE = re.compile(r"R\.(string|plurals)\.(\w+)")
IN_XML = re.compile(r"@(string|plurals)/(\w+)")

# In the order they are decided: the first that fits is the category of a text.
CATEGORIES = {
    "system": "Android reads it without starting the app. Stays an Android resource",
    "hand": "shows a % or a tag as text, or has inserted values without a number. Convert by hand",
    "plural": "one form for one and one for more. Becomes a count",
    "number": "inserts a number. A person decides between count, id and number",
    "text": "inserts text only. Its names come from the code",
    "plain": "no inserted values. Copied as it is",
}


@dataclass
class Text:
    module: str
    file: Path
    kind: str
    name: str
    forms: List[str]
    category: str = ""
    notes: Set[str] = field(default_factory=set)


def notes_of(form: str) -> Set[str]:
    """What the converter must keep: these are the places where a text could change by accident."""
    notes = set()
    if re.search(r"""\\['"@?]""", form):
        notes.add("escaped sign")
    if re.search(r"\\u[0-9a-fA-F]{4}", form):
        notes.add("escaped letter")
    if "\\n" in form:
        notes.add("line break")
    if form != form.strip() or form.startswith('"'):
        notes.add("space at the edge")
    if re.search(r"[{}#]", form):
        notes.add("sign that is special in the new system")
    if "'" in form:
        notes.add("apostrophe")
    if "%%" in form:
        notes.add("percent sign")
    return notes


def category_of(text: Text, system: Set[str], formatted: bool, tags: bool) -> str:
    arguments = [m for form in text.forms for m in ARGUMENT.finditer(form) if m.group() != "%%"]
    unknown = [m for m in arguments if m.group(3) not in "sdf"]
    if text.name in system:
        return "system"
    if tags or not formatted or unknown or any(not m.group(1) for m in arguments):
        return "hand"
    if text.kind == "plurals":
        return "plural"
    if any(m.group(3) in "df" for m in arguments):
        return "number"
    return "text" if arguments else "plain"


def read(root: Path) -> List[Text]:
    modules = [Path(m) for m in module_dirs(str(root))]
    system: Set[str] = set()
    used: Set[str] = set()
    for module in modules:
        for file in (module / "src").glob("*/**/*"):
            if file.suffix not in (".kt", ".xml") or "est/" in file.as_posix().split("/src/")[1]:
                continue
            content = file.read_text(encoding="utf-8")
            used.update(name for _, name in IN_CODE.findall(content))
            if file.suffix == ".xml":
                system.update(name for _, name in IN_XML.findall(content))
    texts = []
    for module in modules:
        for file in sorted((module / "src").glob("*/res/values/*.xml")):
            for entry in ET.parse(file).getroot():
                if entry.tag not in ("string", "plurals"):
                    continue
                forms = ["".join(e.itertext()) for e in (entry if entry.tag == "plurals" else [entry])]
                text = Text(str(module.relative_to(root)), file.relative_to(root), entry.tag, entry.get("name"), forms)
                text.notes = set().union(*map(notes_of, forms)) if forms else set()
                if text.name not in used | system:
                    text.notes.add("not used")
                if entry.get("translatable") == "false":
                    text.notes.add("not translated")
                text.category = category_of(text, system, entry.get("formatted") != "false",
                                            entry.tag == "string" and len(entry) > 0)
                texts.append(text)
    return texts


def unused_typed(root: Path) -> List[str]:
    """Texts in a `strings/en.yaml` that no `S.group.text` asks for. Tests do not count."""
    camel = lambda name: re.sub("_(.)", lambda m: m.group(1).upper(), name)
    used: Set[Tuple[str, str]] = set()
    texts: List[Tuple[str, str, str]] = []
    for module in (Path(m) for m in module_dirs(str(root))):
        for file in (module / "src").glob("*/**/*.kt"):
            if "est/" not in file.as_posix().split("/src/")[1]:
                used.update(re.findall(r"\bS\.(\w+)(?:\)?::|\s*\.)(\w+)", file.read_text(encoding="utf-8")))
        file = module / "strings/en.yaml"
        if file.is_file():
            name = module.name + "Engine" if module.relative_to(root).as_posix() in ("task", "voice") else module.name
            keys = re.findall(r"^(\w+):$", file.read_text(encoding="utf-8"), flags=re.M)
            texts += [(name, camel(key), f"{module.relative_to(root).as_posix()}/{key}") for key in keys]
    return [shown for group, key, shown in texts if (group, key) not in used]


def main() -> int:
    parser = argparse.ArgumentParser(description=__doc__, formatter_class=argparse.RawDescriptionHelpFormatter)
    parser.add_argument("--root", type=Path, default=REPO_ROOT)
    parser.add_argument("--list", action="store_true")
    parser.add_argument("--check", action="store_true")
    options = parser.parse_args()
    texts = read(options.root)
    if not texts:
        print("no texts found", file=sys.stderr)
        return 1
    if options.list:
        for text in texts:
            if text.category in ("system", "hand", "number"):
                print(f"{text.category:7} {text.file} {text.name}: {text.forms[0]}")
        return 0
    totals = Counter(text.category for text in texts)
    print(f"{len(texts)} texts")
    for name, meaning in CATEGORIES.items():
        print(f"  {totals[name]:5} {name:7} {meaning}")
    print("Kept exactly as they are:")
    for note, count in Counter(n for text in texts for n in text.notes).most_common():
        print(f"  {count:5} {note}")
    print("Per module:")
    for module in sorted({text.module for text in texts}):
        mine = Counter(text.category for text in texts if text.module == module)
        print(f"  {sum(mine.values()):5} {module}: " + ", ".join(f"{mine[c]} {c}" for c in CATEGORIES if mine[c]))
    unused = [text.name for text in texts if "not used" in text.notes] + unused_typed(options.root)
    if options.check and unused:
        print("not used anywhere: " + ", ".join(unused), file=sys.stderr)
        return 1
    return 0


if __name__ == "__main__":
    sys.exit(main())
