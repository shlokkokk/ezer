#!/usr/bin/env python3
# SPDX-License-Identifier: Apache-2.0
# Copyright (c) 2026 Ezer authors
"""Generate the README button images: a light/dark SVG pair per language, in docs/media/readme/:

  download.<lang>.<light|dark>.svg    the large "Download for Android" button at the top (primary, filled)
  star.<lang>.<light|dark>.svg        the Star button next to it (secondary, outlined)
  star-card.<lang>.<light|dark>.svg   the "give it a star" card above Star History

light is for GitHub's light theme, dark for the dark theme. Colors come from the brand mark,
with Android green for download and gold for Star. Use them in the README like this:
  <picture><source media="(prefers-color-scheme: dark)" srcset="….dark.svg" /><img src="….light.svg" /></picture>
GitHub has no one-click star link, so the Star button and card both link to the repo home and the copy says to tap Star at the top.
The language part of the filename lets ReadmeTranslationsTest treat the same button across languages as one image.
English only for now. To add a language later, add an entry to each table below and rerun: python3 tools/brand/readme_buttons.py
"""

from __future__ import annotations

import math
import unicodedata
from pathlib import Path

ROOT = Path(__file__).resolve().parents[2]
OUT = ROOT / "docs" / "media" / "readme"

INK = "#131317"
CREAM = "#F6F4EF"
ANDROID_GREEN = "#3DDC84"
GOLD_TOP, GOLD_BOTTOM = "#FFD46B", "#F2A626"

FONT = "-apple-system,BlinkMacSystemFont,'Segoe UI','Noto Sans',Tahoma,Helvetica,Arial,sans-serif"

RTL = {"ar", "fa", "ug"}

# Download button: language -> (small top line, large text); the large text is always followed by a muted APK
DOWNLOAD = {
    "en": ("DOWNLOAD FOR", "Android"),
}

# Small top line on the Star button; the large text is always Star (the word on GitHub's own button)
STAR = {
    "en": "ENJOY IT?",
}

# Star card: language -> (title, description)
CARD = {
    "en": ("If Ezer saves you time, give it a star",
           "Tap ★ Star at the top of the repo page so more people can find it"),
}

def esc(text: str) -> str:
    return text.replace("&", "&amp;").replace("<", "&lt;").replace("'", "&#39;")


def text_width(text: str, size: float, bold: bool = False, spacing: float = 0) -> float:
    """Rough text width (no font to measure): full-width characters 1em, capitals 0.68em, others 0.55em, a little wider when bold."""
    em = 0.0
    for ch in text:
        if unicodedata.east_asian_width(ch) in ("W", "F"):
            em += 1.0
        elif ch == " ":
            em += 0.28
        elif ch.isupper():
            em += 0.68
        else:
            em += 0.55
    return em * size * (1.06 if bold else 1) + spacing * len(text)


def spacing_for(lang: str) -> float:
    """Letter spacing for the small line: wide for Latin and Cyrillic capitals, slight for Japanese and Korean, none for Arabic and Persian (spacing breaks their joining)."""
    return 0 if lang in RTL else 1 if lang in ("ja", "ko") else 1.6


def bidi(lang: str) -> str:
    """Arabic and Persian run right to left; the left edge of the text still sits at the given x."""
    return ' direction="rtl" text-anchor="end"' if lang in RTL else ""


def star_path(cx: float, cy: float, outer: float, inner: float | None = None) -> str:
    inner = inner or outer * 0.48
    points = []
    for i in range(10):
        a = -math.pi / 2 + i * math.pi / 5
        r = outer if i % 2 == 0 else inner
        points.append(f"{cx + r * math.cos(a):.2f},{cy + r * math.sin(a):.2f}")
    return "M" + " L".join(points) + " Z"


def gold_star(cx: float, cy: float, outer: float, round_by: float) -> str:
    """Gold gradient five-point star, stroked in the same color to round the points."""
    return (f'<path d="{star_path(cx, cy, outer)}" fill="url(#gold)" stroke="url(#gold)" '
            f'stroke-width="{round_by}" stroke-linejoin="round"/>')


GOLD_DEFS = (f'<linearGradient id="gold" x1="0" y1="0" x2="0" y2="1"><stop offset="0" stop-color="{GOLD_TOP}"/>'
             f'<stop offset="1" stop-color="{GOLD_BOTTOM}"/></linearGradient>')


def arrow_out(cx: float, cy: float, color: str, s: float = 5) -> str:
    """Arrow: go tap Star at the top of the page."""
    return (f'<path fill="none" stroke="{color}" stroke-width="2.4" stroke-linecap="round" stroke-linejoin="round" '
            f'd="M{cx - s},{cy + s} L{cx + s},{cy - s} M{cx - s + 3},{cy - s} H{cx + s} V{cy + s - 3}"/>')


def shadow_filter(color: str, opacity: str, dy: str, blur: str) -> str:
    return (f'<filter id="shadow" x="-10%" y="-20%" width="120%" height="160%"><feDropShadow dx="0" dy="{dy}" '
            f'stdDeviation="{blur}" flood-color="{color}" flood-opacity="{opacity}"/></filter>')


# ---------- Download button ----------

DOWNLOAD_THEMES = {
    "light": dict(top="#26262C", bottom="#0E0E11", edge="rgba(255,255,255,.14)", sheen=".10",
                  text=CREAM, sub_opacity=".62", chip=ANDROID_GREEN, robot="#0E0E11",
                  arrow_bg="rgba(255,255,255,.08)", arrow=CREAM, shadow=("#000", ".28", "6", "7")),
    "dark": dict(top="#FFFFFF", bottom="#E9E5DC", edge="rgba(255,255,255,.9)", sheen="0",
                 text=INK, sub_opacity=".55", chip=INK, robot=ANDROID_GREEN,
                 arrow_bg="rgba(19,19,23,.07)", arrow=INK, shadow=(ANDROID_GREEN, ".30", "0", "9")),
}


def robot(cx: float, cy: float, color: str, eye: str) -> str:
    """Simple Android robot head: half-circle head, two antennae, two eyes."""
    r = 15
    return (f'<path fill="{color}" d="M{cx - r},{cy + 6} a{r},{r} 0 0 1 {2 * r},0 z"/>'
            f'<path stroke="{color}" stroke-width="2.4" stroke-linecap="round" '
            f'd="M{cx - 8},{cy - 10} l-4,-6 M{cx + 8},{cy - 10} l4,-6"/>'
            f'<circle cx="{cx - 6}" cy="{cy - 1}" r="2" fill="{eye}"/>'
            f'<circle cx="{cx + 6}" cy="{cy - 1}" r="2" fill="{eye}"/>')


def download_button(lang: str, theme: str) -> str:
    t = DOWNLOAD_THEMES[theme]
    small, big = DOWNLOAD[lang]
    width, height = 400, 120                 # canvas, with margin for the shadow
    x, y, w, h = 16, 10, 368, 88             # the button itself
    cy = y + h / 2
    return f"""<svg xmlns="http://www.w3.org/2000/svg" width="{width}" height="{height}" viewBox="0 0 {width} {height}" role="img">
  <title>{esc(small)} {esc(big)} APK</title>
  <defs>
    <linearGradient id="bg" x1="0" y1="0" x2="0" y2="1"><stop offset="0" stop-color="{t['top']}"/><stop offset="1" stop-color="{t['bottom']}"/></linearGradient>
    <linearGradient id="sheen" x1="0" y1="0" x2="1" y2="0"><stop offset="0" stop-color="#fff" stop-opacity="0"/><stop offset=".5" stop-color="#fff" stop-opacity="{t['sheen']}"/><stop offset="1" stop-color="#fff" stop-opacity="0"/></linearGradient>
    {shadow_filter(*t['shadow'])}
  </defs>
  <rect x="{x}" y="{y}" width="{w}" height="{h}" rx="22" fill="url(#bg)" filter="url(#shadow)"/>
  <rect x="{x}" y="{y}" width="{w}" height="{h / 2}" rx="22" fill="url(#sheen)"/>
  <rect x="{x + .5}" y="{y + .5}" width="{w - 1}" height="{h - 1}" rx="21.5" fill="none" stroke="{t['edge']}"/>
  <circle cx="{x + 50}" cy="{cy}" r="28" fill="{t['chip']}"/>
  {robot(x + 50, cy + 3, t['robot'], t['chip'])}
  <text x="{x + 96}" y="{cy - 9}" font-family="{FONT}" font-size="12.5" font-weight="600" letter-spacing="{spacing_for(lang)}" fill="{t['text']}" fill-opacity="{t['sub_opacity']}">{esc(small)}</text>
  <text x="{x + 95}" y="{cy + 22}" font-family="{FONT}" font-size="{32 if big == 'Android' else 30}" font-weight="700" letter-spacing="-.4" fill="{t['text']}">{esc(big)}<tspan dx="10" font-size="15" font-weight="600" fill-opacity=".55" letter-spacing=".8">APK</tspan></text>
  <circle cx="{x + w - 44}" cy="{cy}" r="22" fill="{t['arrow_bg']}"/>
  <path fill="none" stroke="{t['arrow']}" stroke-width="2.6" stroke-linecap="round" stroke-linejoin="round" d="M{x + w - 44},{cy - 10} v17 M{x + w - 51},{cy + 1} l7,7 l7,-7 M{x + w - 53},{cy + 12} h18"/>
</svg>
"""


# ---------- Star button ----------

STAR_THEMES = {
    "light": dict(fill="#FFFFFF", edge="#D1D9E0", text=INK, sub_opacity=".55", chip="#FFF4D6",
                  arrow=INK, shadow=("#000", ".10", "4", "6")),
    "dark": dict(fill="#151B23", edge="#3D444D", text=CREAM, sub_opacity=".6", chip="rgba(255,212,107,.14)",
                 arrow=CREAM, shadow=("#000", "0", "0", "0")),
}


def star_button(lang: str, theme: str) -> str:
    """Outlined secondary button as tall as the download button; width follows the small line, and the README scales it by height."""
    t = STAR_THEMES[theme]
    small = STAR[lang]
    sp = spacing_for(lang)
    x, y, h = 8, 10, 88
    w = max(216, round(92 + max(text_width(small, 12.5, True, sp), text_width("Star", 32, True)) + 56))
    width, height = w + 2 * x, 120
    cy = y + h / 2
    return f"""<svg xmlns="http://www.w3.org/2000/svg" width="{width}" height="{height}" viewBox="0 0 {width} {height}" role="img">
  <title>{esc(small)} Star</title>
  <defs>{GOLD_DEFS}{shadow_filter(*t['shadow'])}</defs>
  <rect x="{x + .75}" y="{y + .75}" width="{w - 1.5}" height="{h - 1.5}" rx="21.5" fill="{t['fill']}" stroke="{t['edge']}" stroke-width="1.5" filter="url(#shadow)"/>
  <circle cx="{x + 48}" cy="{cy}" r="28" fill="{t['chip']}"/>
  {gold_star(x + 48, cy + 1.5, 16, 3)}
  <text x="{x + 92}" y="{cy - 9}" font-family="{FONT}" font-size="12.5" font-weight="600" letter-spacing="{sp}" fill="{t['text']}" fill-opacity="{t['sub_opacity']}"{bidi(lang)}>{esc(small)}</text>
  <text x="{x + 91}" y="{cy + 22}" font-family="{FONT}" font-size="32" font-weight="700" letter-spacing="-.4" fill="{t['text']}">Star</text>
  {arrow_out(x + w - 30, cy - 20, t['arrow'])}
</svg>
"""


# ---------- Star card ----------

CARD_THEMES = {
    "light": dict(top="#FFFBF0", bottom="#FBF3DF", edge="#F0E3BF", text=INK, sub="#57534A",
                  pill=INK, pill_text=CREAM, glow=".18"),
    "dark": dict(top="#1A1F27", bottom="#141920", edge="#3A3424", text=CREAM, sub="#B9B4A8",
                 pill=CREAM, pill_text=INK, glow=".22"),
}


def split_two(text: str) -> list[str]:
    """Split the description into two lines of similar length: break at a comma near the middle, else at the nearest space, else in the middle."""
    middle = len(text) / 2
    marks = [i + 1 for i, ch in enumerate(text) if ch in "\u3001," and abs(i - middle) < len(text) * .3]
    spaces = [i for i, ch in enumerate(text) if ch == " "]
    cut = min(marks or spaces or [round(middle)], key=lambda i: abs(i - middle))
    return [text[:cut].strip(), text[cut:].strip()]


def star_card(lang: str, theme: str) -> str:
    t = CARD_THEMES[theme]
    title, sub = CARD[lang]
    width, height = 760, 144
    x, y, w, h = 10, 10, 740, 124
    cy = y + h / 2
    left = x + 136
    right = x + w - 150 - 18                     # Arabic and Persian right-align here, against the pill
    room = (w - 136 - 150 - 18) * .9    # text spans from the star to the pill; widths are estimates, so keep 10% slack
    title_size = 22.0
    while text_width(title, title_size, True) > room and title_size > 17:
        title_size -= .5
    anchor = f'x="{right}" direction="rtl"' if lang in RTL else f'x="{left}"'
    lines = [sub] if text_width(sub, 14.5) <= room else split_two(sub)
    top = cy - 4 - 10 * (len(lines) - 1)
    rows = "".join(
        f'<text {anchor} y="{top + 27 + i * 20}" font-family="{FONT}" font-size="14.5" fill="{t["sub"]}">{esc(line)}</text>'
        for i, line in enumerate(lines))
    sparkles = "".join(
        f'<path d="{star_path(px, py, s, s * .4)}" fill="{GOLD_TOP}" fill-opacity="{o}"/>'
        for px, py, s, o in [(x + 104, y + 26, 5, .9), (x + 34, y + 96, 4, .6), (x + 112, y + 92, 3, .5)])
    pill_x = x + w - 150
    return f"""<svg xmlns="http://www.w3.org/2000/svg" width="{width}" height="{height}" viewBox="0 0 {width} {height}" role="img">
  <title>{esc(title)}</title>
  <defs>{GOLD_DEFS}
    <linearGradient id="bg" x1="0" y1="0" x2="0" y2="1"><stop offset="0" stop-color="{t['top']}"/><stop offset="1" stop-color="{t['bottom']}"/></linearGradient>
    <radialGradient id="glow" cx=".5" cy=".5" r=".5"><stop offset="0" stop-color="{GOLD_BOTTOM}" stop-opacity="{t['glow']}"/><stop offset="1" stop-color="{GOLD_BOTTOM}" stop-opacity="0"/></radialGradient>
    <clipPath id="clip"><rect x="{x}" y="{y}" width="{w}" height="{h}" rx="24"/></clipPath>
  </defs>
  <rect x="{x}" y="{y}" width="{w}" height="{h}" rx="24" fill="url(#bg)"/>
  <g clip-path="url(#clip)"><circle cx="{x + 72}" cy="{cy}" r="90" fill="url(#glow)"/></g>
  <rect x="{x + .5}" y="{y + .5}" width="{w - 1}" height="{h - 1}" rx="23.5" fill="none" stroke="{t['edge']}"/>
  {gold_star(x + 72, cy + 3, 30, 6)}
  {sparkles}
  <text {anchor} y="{top}" font-family="{FONT}" font-size="{title_size}" font-weight="700" letter-spacing="-.2" fill="{t['text']}">{esc(title)}</text>
  {rows}
  <rect x="{pill_x}" y="{cy - 22}" width="124" height="44" rx="22" fill="{t['pill']}"/>
  <path d="{star_path(pill_x + 28, cy, 9)}" fill="url(#gold)" stroke="url(#gold)" stroke-width="2" stroke-linejoin="round"/>
  <text x="{pill_x + 44}" y="{cy + 6.5}" font-family="{FONT}" font-size="17" font-weight="700" fill="{t['pill_text']}">Star</text>
  {arrow_out(pill_x + 102, cy, t['pill_text'])}
</svg>
"""


def main() -> None:
    kinds = {"download": download_button, "star": star_button, "star-card": star_card}
    for lang in DOWNLOAD:
        for theme in ("light", "dark"):
            for kind, draw in kinds.items():
                path = OUT / f"{kind}.{lang}.{theme}.svg"
                path.parent.mkdir(parents=True, exist_ok=True)
                path.write_text(draw(lang, theme), encoding="utf-8")
                print(path.relative_to(ROOT))


if __name__ == "__main__":
    main()
