#!/usr/bin/env python3
"""Check the Uyghur resources against the English base resources, entry by entry.

Usage: python3 tools/uyghur/check.py [values-ug|values-b+ug+Latn] [file.xml ...]
"""
import collections
import pathlib
import re
import sys
import xml.etree.ElementTree as ET

RES = pathlib.Path(__file__).resolve().parents[2] / "app/src/main/res"
ARGS = re.compile(r"%(?:\d+\$)?[a-zA-Z]")
CJK = re.compile(r"[\u3040-\u30ff\u3400-\u9fff\uff00-\uffef\u3000-\u303f]")
UYGHUR = set("ئابپتجچخدرزژسشغفقكگڭلمنھوۇۆۈۋېەىي،؛؟")
ARABIC = re.compile(r"[\u0600-\u06ff\u0750-\u077f\ufb50-\ufdff\ufe70-\ufeff]")
# Religious wording has no place in the interface texts; any hit has to be reworded.
RELIGIOUS = re.compile(
    "ئاللاھ|ئاللا(?![\u0600-\u06ff])|خۇدا|ئىنشائاللا|ماشائاللا|بىسمىللا|ئەسسالام|ئەلەيكۇم|ئىسلام|مۇسۇلمان|ھالال|ھارام|ناماز|دۇئا|مەسچىت|"
    "جىھاد|قۇرئان|ئىمام|پەيغەمبەر|روزا|ھەج(?![\u0600-\u06ff])|دىنىي|شەھىد|كاپىر|ئامىن(?![\u0600-\u06ff])|ئاخىرەت|جەننەت|دوزاخ|گۇناھ|ساۋاب|"
    "شەرىئەت|خەلىپە|ھىجرەت|مازار|تەڭرى|ئىبادەت|ھېيت|رامىزان|"
    "\\b(?:alla|xuda|insha|masha|bismilla|essalam|eleykum|islam|musulman|halal|haram|namaz|du\\\\?'a|meschit|jihad|qur\\\\?'an|imam|"
    "peyghember|roza|hej|diniy|shehid|kapir|amin|axiret|jennet|dozax|gunah|sawab|sheri\\\\?'et|xelipe|hijret|mazar|tengri|ibadet|hëyt|ramizan)\\b",
    re.I,
)
NO_DATE = {"date_month_day", "date_year_month_day"}


def load(path):
    strings, plurals = collections.OrderedDict(), collections.OrderedDict()
    for e in ET.parse(path).getroot():
        if e.get("translatable") == "false":
            continue
        if e.tag == "string":
            strings[e.get("name")] = "".join(e.itertext())
        elif e.tag == "plurals":
            plurals[e.get("name")] = {i.get("quantity"): "".join(i.itertext()) for i in e}
    return strings, plurals


def issues(name, src, ug, latin):
    out = []
    if sorted(ARGS.findall(src)) != sorted(ARGS.findall(ug)) and name not in NO_DATE:
        out.append(f"placeholders {sorted(ARGS.findall(src))} != {sorted(ARGS.findall(ug))}")
    if src.count("\\n") != ug.count("\\n"):
        out.append("line breaks differ")
    if CJK.search(ug):
        out.append(f"CJK left over: {CJK.findall(ug)}")
    if re.search(r"(?<!\\)['\"]", ug) and ug not in ('""',) and not (ug.startswith('"') and ug.endswith('"')):
        out.append("unescaped quote")
    hit = RELIGIOUS.search(ug)
    if hit:
        out.append(f"religious wording: {hit.group()}")
    # Literal identifiers stay Latin: repo URLs, the Slack app handle, the CLI name, folder names and key labels.
    bare = re.sub(r"https?://\S+|@Ezer|Ezer CLI|Ezer دەپ يېزىڭ|«Ezer» ناملىق Key|Music/Ezer|Pictures/Ezer|Download/Ezer", "", ug)
    if not latin and "Ezer" in bare:
        out.append("app name not localized (Arabic script: ئېزېر, Latin: Ezer)")
    if not ug.strip() and src.strip() and src != '""':
        out.append("empty")
    if (src != src.strip()) != (ug != ug.strip()):
        out.append("leading/trailing space differs")
    if latin:
        if ARABIC.search(ug):
            out.append("Arabic script left over")
    else:
        odd = {c for c in ARABIC.findall(ug) if c not in UYGHUR}
        if odd:
            out.append("non-Uyghur letters: " + " ".join(f"{c}(U+{ord(c):04X})" for c in sorted(odd)))
        if re.search(r"(?<![\u0600-\u06ff])[اەوۇۆۈېى]", ug):
            out.append("word starts with a vowel without ئ")
    return out


def main():
    folder = sys.argv[1] if len(sys.argv) > 1 else "values-ug"
    only = set(sys.argv[2:])
    latin = "Latn" in folder
    bad = total = 0
    for zf in sorted((RES / "values").glob("strings*.xml")):
        if only and zf.name not in only:
            continue
        uf = RES / folder / zf.name
        if not uf.exists():
            print(f"MISSING {zf.name}")
            bad += 1
            continue
        try:
            zs, zp = load(zf)
            us, up = load(uf)
        except ET.ParseError as e:
            print(f"{uf.name}: XML error {e}")
            bad += 1
            continue
        if list(zs) != list(us):
            miss, extra = [n for n in zs if n not in us], [n for n in us if n not in zs]
            print(f"{zf.name}: strings differ; missing {miss} extra {extra}" if miss or extra else f"{zf.name}: string order differs")
            bad += 1
        if list(zp) != list(up):
            print(f"{zf.name}: plurals differ: {set(zp) ^ set(up)}")
            bad += 1
        for n, z in zs.items():
            if n not in us:
                continue
            total += 1
            for i in issues(n, z, us[n], latin):
                print(f"{zf.name}:{n}: {i}")
                bad += 1
        for n, forms in zp.items():
            if n not in up:
                continue
            total += 1
            if set(up[n]) != {"one", "other"}:
                print(f"{zf.name}:{n}: plural forms {sorted(up[n])}, expected one+other")
                bad += 1
            for q, v in up[n].items():
                for i in issues(n, forms["other"], v, latin):
                    print(f"{zf.name}:{n}/{q}: {i}")
                    bad += 1
    print(f"{folder}: {total} entries checked, {bad} problems")
    return 1 if bad else 0


if __name__ == "__main__":
    sys.exit(main())
