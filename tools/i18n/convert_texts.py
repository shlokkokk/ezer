#!/usr/bin/env python3
"""Move the English texts of one module from Android resources to strings/en.yaml.

    python3 tools/i18n/convert_texts.py feature/about --plan names.json     # proposes a name and a kind for every inserted value
    python3 tools/i18n/convert_texts.py feature/about --apply names.json    # after a person has read and corrected names.json
    python3 tools/i18n/convert_texts.py feature/about --prove names.json --base origin/main   # every text still reads the same

Texts that Android reads without starting the app stay where they are. Code the script does not understand is listed and left alone.
"""

import argparse
import json
import re
import subprocess
import sys
import xml.etree.ElementTree as ET
from pathlib import Path
from typing import Dict, List, Optional, Tuple

sys.path.insert(0, str(Path(__file__).resolve().parent))
from text_audit import ARGUMENT, REPO_ROOT, module_dirs, read  # noqa: E402

FORM_ORDER = ["zero", "one", "two", "few", "many", "other"]
CALLS = re.compile(r"(?<![\w.])(?:\w+\??\.)*(?:getString|getQuantityString|stringResource|tr|trPlural|pluralStringResource|str)\(")
USE = re.compile(r"(?<![\w.])(\w*R)\.(?:string|plurals)\.(\w+)")
ONE_USE = re.compile(r"(?:id = )?(\w*R)\.(?:string|plurals)\.(\w+)")
SIMPLE_NAME = re.compile(r"(?:.*\.)?([a-z][A-Za-z0-9]*)(?:\(\))?$")


def unescape(raw: str) -> str:
    """The words Android shows for a resource: spaces fold outside quotes, a backslash protects the next sign."""
    out, quoted, space, i = [], False, False, 0
    while i < len(raw):
        c = raw[i]
        if c == "\\" and i + 1 < len(raw):
            n = raw[i + 1]
            if n == "u":
                out.append(chr(int(raw[i + 2:i + 6], 16)))
                i += 6
            else:
                out.append({"n": "\n", "t": "\t"}.get(n, n))
                i += 2
            space = False
            continue
        if c == '"':
            quoted = not quoted
        elif not quoted and c in " \t\r\n":
            if not space:
                out.append(" ")
            space = True
            i += 1
            continue
        else:
            out.append(c)
        space = False
        i += 1
    text = "".join(out)
    return text if raw.strip().startswith('"') else text.strip(" ")


def quote(words: str, plural: bool) -> str:
    """Words as a pattern that shows exactly these words."""
    special = "{}#" if plural else "{}"

    def run(m: "re.Match") -> str:
        signs = m.group()
        if any(c in special for c in signs):
            return "'" + signs.replace("'", "''") + "'"
        # One quote before an ordinary letter is just a quote. At the end a value could follow, so it is doubled there.
        return signs if signs == "'" and m.end() < len(words) else "''" * len(signs)

    return re.sub(f"[{special}']+", run, words)


def pieces(form: str) -> List:
    """Words and positions of inserted values: "Hi %1$s" is ["Hi ", 1]."""
    out, end = [], 0
    for m in ARGUMENT.finditer(form):
        out.append(form[end:m.start()])
        if m.group() == "%%":
            out.append("%")
        else:
            if not m.group(1) or m.group(2):
                raise ValueError(f"needs a person: {form}")
            out.append(int(m.group(1)))
        end = m.end()
    out.append(form[end:])
    merged: List = []
    for part in out:
        if isinstance(part, str) and merged and isinstance(merged[-1], str):
            merged[-1] += part
        elif part != "":
            merged.append(part)
    return merged


def pattern_of(entry: Dict) -> str:
    """The new pattern of one planned text."""
    names = [a["name"] for a in entry["args"]]
    if "forms" not in entry:
        if not entry["args"]:
            return quote(entry["old"], False)
        return "".join(quote(p, False) if isinstance(p, str) else "{%s}" % names[p - 1] for p in pieces(entry["old"]))
    counted = next(a["name"] for a in entry["args"] if a["kind"] == "count")
    forms = []
    for form in FORM_ORDER:
        if form in entry["forms"]:
            words = "".join(quote(p, True) if isinstance(p, str) else "#" if names[p - 1] == counted else "{%s}" % names[p - 1] for p in pieces(entry["forms"][form]))
            forms.append(f"{form} {{{words}}}")
    return "{%s, plural, %s}" % (counted, " ".join(forms))


def camel(key: str) -> str:
    first, *rest = key.split("_")
    return first + "".join(w[:1].upper() + w[1:] for w in rest)


NOTICE = re.compile(r"(?<=\bshowNotice\()(\w*R)\.string\.(\w+)")


def split_arguments(code: str, start: int) -> Tuple[List[str], int]:
    """The arguments of a call whose ( is at [start], and the place after its )."""
    depth, parts, begin, i, text = 0, [], start + 1, start, None
    while i < len(code):
        c = code[i]
        if text:
            if c == "\\":
                i += 1
            elif code.startswith(text, i):
                i += len(text) - 1
                text = None
        elif code.startswith('"""', i):
            text, i = '"""', i + 2
        elif c in "\"'":
            text = c
        elif c in "([{":
            depth += 1
        elif c in ")]}":
            depth -= 1
            if depth == 0:
                parts.append(code[begin:i].strip())
                return [p for p in parts if p], i + 1
        elif c == "," and depth == 1:
            parts.append(code[begin:i].strip())
            begin = i + 1
        i += 1
    raise ValueError("a call without its end")


def namespace_of(folder: Path) -> str:
    return re.search(r'namespace = "([\w.]+)"', (folder / "build.gradle.kts").read_text(encoding="utf-8")).group(1)


def resource_names(code: str, namespace: str) -> set:
    """What this file calls the R class of the module with [namespace]."""
    package = re.search(r"^package ([\w.]+)", code, flags=re.M)
    names = {m.group(2) or "R" for m in re.finditer(r"^import ([\w.]+)\.R(?: as (\w+))?$", code, flags=re.M) if m.group(1) == namespace}
    if package and package.group(1) == namespace and not re.search(r"^import [\w.]+\.R$", code, flags=re.M):
        names.add("R")
    return names


def calls(code: str, resources: set):
    """(start, end, name, arguments, plural) of every plain use of a text. The name is None for a choice between texts."""
    for m in CALLS.finditer(code):
        arguments, end = split_arguments(code, m.end() - 1)
        if not arguments:
            continue
        one = ONE_USE.fullmatch(arguments[0])
        if one and one.group(1) in resources:
            yield m.start(), end, one.group(2), arguments[1:], "lural" in m.group() or "Quantity" in m.group()
        elif not one and re.match(r"(if|when)\b", arguments[0]) and {u.group(1) for u in USE.finditer(arguments[0])} & resources:
            yield m.start(), end, None, arguments, False


def group_of(module: str) -> str:
    """The same names as `textsName` in build-logic."""
    return module + "_engine" if module in ("task", "voice") else module.split("/")[-1]


def every_source(root: Path) -> List[Path]:
    return sorted(f for m in module_dirs(str(root)) for f in (Path(m) / "src").glob("**/*.kt"))


def plan(root: Path, module: str) -> Dict:
    used: Dict[str, List[List[str]]] = {}
    namespace = namespace_of(root / module)
    for file in every_source(root):
        code = file.read_text(encoding="utf-8")
        for _, _, name, arguments, plural in calls(code, resource_names(code, namespace)):
            used.setdefault(name, []).append(arguments[1:] or arguments[:1] if plural else arguments)
    prefix = module.split("/")[-1] + "_"
    out = {}
    for text in read(root):
        if text.module != module:
            continue
        entry: Dict = {"key": text.name.removeprefix(prefix)}
        if text.category in ("system", "hand"):
            entry["stays"] = text.category
            out[text.name] = entry
            continue
        element = next(e for e in ET.parse(root / text.file).getroot() if e.get("name") == text.name and e.tag == text.kind)
        if text.kind == "plurals":
            entry["forms"] = {item.get("quantity"): unescape("".join(item.itertext())) for item in element}
            shown = " ".join(entry["forms"].values())
        else:
            entry["old"] = shown = unescape("".join(element.itertext()))
        kinds: Dict[int, str] = {}
        for m in ARGUMENT.finditer(shown):
            if m.group() != "%%":
                kinds[int(m.group(1))] = "text" if m.group(3) == "s" else "?"
        entry["args"] = []
        for n in range(1, max(kinds, default=0) + 1):
            code = next((a[n - 1] for a in used.get(text.name, []) if len(a) >= n), "")
            guess = SIMPLE_NAME.match(code)
            kind = kinds.get(n, "unused")
            if text.kind == "plurals" and n == 1 and kind == "?":
                kind = "count"
            entry["args"].append({"name": guess.group(1) if guess else "?", "kind": kind, "code": code})
        out[text.name] = entry
    return out


def check(names: Dict) -> List[str]:
    problems = []
    keys: Dict[str, str] = {}
    for old, entry in names.items():
        if "stays" in entry:
            continue
        other = keys.setdefault(camel(entry["key"]), old)
        if other != old:
            problems.append(f"{old} and {other} get the same name")
        seen = set()
        for a in entry["args"]:
            if not re.fullmatch(r"[a-z][A-Za-z0-9]*", a["name"]) or re.fullmatch(r"arg\d*|value\d*|it", a["name"]):
                problems.append(f"{old}: {a['name']} is not a good name for {a['code'] or 'a value'}")
            if a["kind"] not in ("text", "id", "count", "number"):
                problems.append(f"{old}: say what {a['name']} is: text, id, count or number")
            if a["name"] in seen:
                problems.append(f"{old}: {a['name']} is there twice")
            seen.add(a["name"])
    return problems


def yaml_of(names: Dict) -> str:
    lines = []
    for entry in names.values():
        if "stays" in entry:
            continue
        lines.append(f"{entry['key']}:")
        lines.append(f"  text: {yaml_text(pattern_of(entry))}")
        if entry.get("note"):
            lines.append(f"  note: {yaml_text(entry['note'])}")
        told = [a for a in entry["args"] if a["kind"] != "count" or "forms" not in entry]
        if told:
            lines.append("  args: { " + ", ".join(f"{a['name']}: {a['kind']}" for a in told) + " }")
        if entry.get("critical"):
            lines.append("  critical: true")
    return "\n".join(lines) + "\n"


def yaml_text(text: str) -> str:
    """JSON quoting is YAML quoting. Letters stay readable, signs nobody can see are written out."""
    out = json.dumps(text, ensure_ascii=False)
    return "".join(c if c == " " or c.isprintable() else "\\u%04x" % ord(c) for c in out)


def replace_calls(code: str, names: Dict, group: str, resources: set) -> str:
    out, end = [], 0

    def moved(name: str) -> bool:
        return name in names and "stays" not in names[name]

    def again(part: str) -> str:
        # A call inside an argument is a text too.
        return replace_calls(part, names, group, resources)

    for start, stop, name, arguments, plural in calls(code, resources):
        if start < end:
            continue
        if name is None:
            uses = [u for u in USE.finditer(arguments[0]) if u.group(1) in resources and moved(u.group(2))]
            if not uses or any(len(names[u.group(2)]["args"]) != len(arguments) - 1 for u in uses):
                continue
            # A text of another module, or one that stays, keeps its old call.
            old_call = code[start:code.index("(", start)]
            rest = "".join(f", {again(a)}" for a in arguments[1:])

            def one_text(u) -> str:
                if u.group(1) not in resources or not moved(u.group(2)):
                    return f"{old_call}({u.group()}{rest})"
                entry = names[u.group(2)]
                inside = ", ".join(f"{a['name']} = {again(v)}" for a, v in zip(entry["args"], arguments[1:]))
                return f"S.{group}.{camel(entry['key'])}" + (f"({inside})" if inside else "")

            choice = USE.sub(one_text, again(arguments[0]))
            alone = code[:start].rstrip()[-1:] in ("(", ",") and code[stop:].lstrip()[:1] in (")", ",")
            new = choice if alone else f"({choice})"
        elif not moved(name):
            continue
        else:
            entry = names[name]
            if plural:
                arguments = arguments[1:] or arguments[:1]
            if len(arguments) != len(entry["args"]) or any(a.startswith("*") for a in arguments):
                continue
            inside = [f"{a['name']} = {again(argument)}" for a, argument in zip(entry["args"], arguments)]
            new = f"S.{group}.{camel(entry['key'])}" + (f"({', '.join(inside)})" if inside else "")
        out.append(code[end:start] + new)
        end = stop
    return "".join(out) + code[end:]


def with_imports(code: str, group: str) -> str:
    wanted = [f"import com.shlok.ezer.strings.{n}" for n in ("S", group)]
    lines = code.split("\n")
    missing = [w for w in wanted if w not in lines]
    if missing:
        last = max((i for i, line in enumerate(lines) if line.startswith("import ")), default=None)
        if last is None:
            last = next(i for i, line in enumerate(lines) if line.startswith("package "))
            missing = ["", *missing]
        lines[last + 1:last + 1] = missing
    body = "\n".join(line for line in lines if not line.startswith("import "))

    def unused(line: str) -> bool:
        m = re.fullmatch(r"import [\w.]+\.(?:R as (\w*R)|(R|stringResource|pluralStringResource|tr|trPlural))", line)
        return bool(m) and not re.search(rf"(?<![\w.]){m.group(1) or m.group(2)}\b", body)

    return "\n".join(line for line in lines if not unused(line))


def apply(root: Path, module: str, names: Dict) -> List[str]:
    group = camel(group_of(module))
    folder = root / module / "strings"
    folder.mkdir(exist_ok=True)
    (folder / "en.yaml").write_text(yaml_of(names), encoding="utf-8")
    namespace = namespace_of(root / module)
    left = []
    for file in every_source(root):
        code = file.read_text(encoding="utf-8")
        resources = resource_names(code, namespace)
        if not resources:
            continue
        new = NOTICE.sub(
            lambda m: f"S.{group}.{camel(names[m.group(2)]['key'])}" if m.group(1) in resources and "stays" not in names.get(m.group(2), {"stays": 1}) else m.group(),
            replace_calls(code, names, group, resources),
        )
        if new != code:
            new = with_imports(new, group)
            file.write_text(new, encoding="utf-8")
        for number, line in enumerate(new.split("\n"), 1):
            for use in USE.finditer(line):
                if use.group(1) in resources and use.group(2) in names and "stays" not in names[use.group(2)]:
                    left.append(f"{file.relative_to(root)}:{number}: {use.group(2)}")
    moved = {n for n, e in names.items() if "stays" not in e}
    for file in sorted((root / module / "src").glob("main/res/values/*.xml")):
        raw = file.read_text(encoding="utf-8")
        new = re.sub(r"[ \t]*<(string|plurals) name=\"(\w+)\".*?</\1>[ \t]*\n", lambda m: "" if m.group(2) in moved else m.group(), raw, flags=re.S)
        if not list(ET.fromstring(new)):
            file.unlink()
        else:
            file.write_text(new, encoding="utf-8")
    return left


def show_old(entry: Dict, values: List, count: Optional[int]) -> str:
    form = entry["old"] if "forms" not in entry else entry["forms"].get("one" if count == 1 else "other", entry["forms"]["other"])
    if not entry["args"]:
        return form
    return "".join(p if isinstance(p, str) else str(values[p - 1]) for p in pieces(form))


def show_new(pattern: str, values: Dict[str, object]) -> str:
    """Our part of the ICU syntax, written a second time on purpose: the proof must not trust the code it checks."""
    def run(i: int, count: Optional[object]) -> Tuple[str, int]:
        out = []
        while i < len(pattern):
            c = pattern[i]
            if c == "'":
                after = pattern[i + 1:i + 2]
                if after == "'":
                    out.append("'")
                    i += 2
                elif after and (after in "{}" or after == "#" and count is not None):
                    i += 1
                    while pattern[i] != "'" or pattern[i + 1:i + 2] == "'":
                        out.append(pattern[i])
                        i += 2 if pattern[i] == "'" else 1
                    i += 1
                else:
                    out.append(c)
                    i += 1
            elif c == "}":
                return "".join(out), i
            elif c == "#" and count is not None:
                out.append(str(count))
                i += 1
            elif c == "{":
                m = re.compile(r"\{(\w+)(, plural, )?").match(pattern, i)
                value, i = values[m.group(1)], m.end()
                if m.group(2):
                    forms = {}
                    while pattern[i] != "}":
                        word = re.compile(r" *(\w+) \{").match(pattern, i)
                        forms[word.group(1)], i = run(word.end(), value)
                        i += 1
                    out.append(forms["one"] if value == 1 and "one" in forms else forms["other"])
                else:
                    out.append(str(value))
                i += 1
            else:
                out.append(c)
                i += 1
        return "".join(out), i
    return run(0, None)[0]


def prove(root: Path, module: str, names: Dict, base: str) -> List[str]:
    """Compares the resources at [base] with en.yaml of now. The plan is used only to know which name is which."""
    old_texts: Dict[str, ET.Element] = {}
    files = subprocess.run(["git", "ls-tree", "-r", "--name-only", base, "--", f"{module}/src/main/res/values", f"{module}/src/debug/res/values"], cwd=root, check=True, capture_output=True, text=True).stdout.split()
    for file in files:
        raw = subprocess.run(["git", "show", f"{base}:{file}"], cwd=root, check=True, capture_output=True).stdout
        old_texts.update({e.get("name"): e for e in ET.fromstring(raw) if e.tag in ("string", "plurals")})
    new_texts = dict(re.findall(r'^(\w+):\n  text: (".*")$', (root / module / "strings/en.yaml").read_text(encoding="utf-8"), flags=re.M))
    problems = [f"{name} is lost" for name in old_texts if name not in names]
    compared = 0
    for name, entry in names.items():
        if "stays" in entry:
            continue
        if entry["key"] not in new_texts:
            problems.append(f"{name} was removed")
            continue
        element = old_texts[name]
        fresh = dict(entry)
        if element.tag == "plurals":
            fresh["forms"] = {i.get("quantity"): unescape("".join(i.itertext())) for i in element}
        else:
            fresh["old"] = unescape("".join(element.itertext()))
        pattern = json.loads(new_texts.pop(entry["key"]))
        for count in (0, 1, 2, 7, 100):
            values = [count if a["kind"] in ("count", "number") else f"<{i} it's {{x}} # %s>" for i, a in enumerate(entry["args"])]
            before = show_old(fresh, values, count)
            after = show_new(pattern, {a["name"]: v for a, v in zip(entry["args"], values)})
            compared += 1
            if before != after:
                problems.append(f"{name} with {count}:\n  before {before!r}\n  now    {after!r}")
    problems += [f"{key} is new" for key in new_texts]
    print(f"{len(names)} texts, {compared} comparisons, {len(problems)} differences")
    return problems


def main() -> int:
    parser = argparse.ArgumentParser(description=__doc__, formatter_class=argparse.RawDescriptionHelpFormatter)
    parser.add_argument("module")
    parser.add_argument("--root", type=Path, default=REPO_ROOT)
    parser.add_argument("--base", default="origin/main")
    what = parser.add_mutually_exclusive_group(required=True)
    for name in ("plan", "apply", "prove"):
        what.add_argument(f"--{name}", type=Path, metavar="NAMES")
    options = parser.parse_args()
    if options.plan:
        names = plan(options.root, options.module)
        options.plan.write_text(json.dumps(names, ensure_ascii=False, indent=1) + "\n", encoding="utf-8")
        problems = check(names)
        print(f"{len(names)} texts. To decide: {len(problems)}", *problems, sep="\n  ")
        return 0
    names = json.loads((options.apply or options.prove).read_text(encoding="utf-8"))
    problems = check(names)
    if options.prove:
        problems = problems or prove(options.root, options.module, names, options.base)
    elif not problems:
        left = apply(options.root, options.module, names)
        print(f"Moved. Left for a person: {len(left)}", *left, sep="\n  ")
    print(*problems, sep="\n", file=sys.stderr)
    return 1 if problems else 0


if __name__ == "__main__":
    sys.exit(main())
