#!/usr/bin/env python3
"""
Builds the bundled country-flag artwork and palettes from the vendored flag-icons release.

    python3 tools/build_flags.py

Inputs : vendor/flag-icons/<VERSION>/flags/4x3/*.svg + country.json (MIT, (c) 2013 Panayiotis Lipiridis)
Outputs: app/src/main/assets/flags/<cc>.webp  (640x480, lossy WebP, alpha only where needed; not for the hand-drawn flags)
         app/src/main/assets/flags/palette.json  {"CC": ["#RRGGBB", ...]}  up to 4 colours, largest area first

Needs `rsvg-convert` (Homebrew librsvg) and Pillow with WebP support. Re-running is deterministic
for the same tool versions, so the assets only change when the vendored release does.
"""
import json
import os
import subprocess
import sys
import tempfile

from PIL import Image

VERSION = "v7.6.0"
ROOT = os.path.dirname(os.path.dirname(os.path.abspath(__file__)))
SRC = os.path.join(ROOT, "vendor", "flag-icons", VERSION)
OUT = os.path.join(ROOT, "app", "src", "main", "assets", "flags")

WIDTH, HEIGHT = 640, 480
QUALITY = 80
# Drawn (and animated) in Kotlin, see ui/Occasions.kt drawFlag; they only need a palette entry.
HAND_DRAWN = {"AE", "SA", "PK", "IN", "EG", "JO", "PH", "GB", "US", "TR", "DE", "FR"}
# Non-ISO entries worth having: the EU flag and Kosovo (user-assigned XK, used by Android's ICU too).
EXTRAS = {"eu", "xk"}

# Palette extraction: colours closer than this (RGB distance) merge into one cluster; clusters
# smaller than MIN_SHARE of the flag are anti-alias fringes or emblem detail and are dropped.
MERGE_DIST = 56
MIN_SHARE = 0.035
MAX_COLOURS = 4


def rasterise(svg: str, png: str, w: int, h: int) -> None:
    subprocess.run(["rsvg-convert", "-w", str(w), "-h", str(h), "-f", "png", "-o", png, svg], check=True)


def palette(img: Image.Image) -> list:
    px = img.convert("RGBA")
    # Transparent pixels (Nepal's non-rectangular flag) are not part of the flag.
    counts = sorted(((n, c[:3]) for n, c in px.getcolors(px.width * px.height) if c[3] >= 128), reverse=True)
    total = sum(n for n, _ in counts)
    clusters = []  # [representative colour, pixel count]
    for n, c in counts:
        for cl in clusters:
            r = cl[0]
            if (r[0] - c[0]) ** 2 + (r[1] - c[1]) ** 2 + (r[2] - c[2]) ** 2 < MERGE_DIST ** 2:
                cl[1] += n
                break
        else:
            clusters.append([c, n])
    clusters.sort(key=lambda cl: -cl[1])
    kept = [cl[0] for cl in clusters if cl[1] / total >= MIN_SHARE][:MAX_COLOURS] or [clusters[0][0]]
    return ["#%02X%02X%02X" % c for c in kept]


def main() -> int:
    countries = json.load(open(os.path.join(SRC, "country.json"), encoding="utf-8"))
    codes = sorted(c["code"] for c in countries if c.get("iso") or c["code"] in EXTRAS)
    os.makedirs(OUT, exist_ok=True)
    pal = {}
    with tempfile.TemporaryDirectory() as tmp:
        for code in codes:
            cc = code.upper()
            svg = os.path.join(SRC, "flags", "4x3", code + ".svg")
            png = os.path.join(tmp, code + ".png")
            rasterise(svg, png, WIDTH, HEIGHT)
            img = Image.open(png)
            img.load()
            # Palette from a smaller, opaque copy: fast, and the dominant colours don't change with size.
            pal[cc] = palette(img.convert("RGBA").resize((200, 150), Image.NEAREST))
            if cc not in HAND_DRAWN:
                # Alpha is kept only where the flag's shape needs it (Nepal). Elsewhere it's a faint
                # anti-aliased fringe at the canvas edge, which would show as a dark seam on the HUD.
                alpha = img.convert("RGBA").getchannel("A")
                opaque = sum(alpha.histogram()[:128]) < 0.01 * alpha.width * alpha.height
                img.convert("RGB" if opaque else "RGBA").save(os.path.join(OUT, code + ".webp"), "WEBP", quality=QUALITY, method=6)
    with open(os.path.join(OUT, "palette.json"), "w", encoding="utf-8") as f:
        f.write("{\n" + ",\n".join('"%s":[%s]' % (k, ",".join('"%s"' % c for c in v)) for k, v in sorted(pal.items())) + "\n}\n")
    total = sum(os.path.getsize(os.path.join(OUT, f)) for f in os.listdir(OUT))
    print("flag-icons %s: %d countries, %d rasters, %.2f MB" % (VERSION, len(pal), len(pal) - len(HAND_DRAWN & set(pal)), total / 1e6))
    return 0


if __name__ == "__main__":
    sys.exit(main())
