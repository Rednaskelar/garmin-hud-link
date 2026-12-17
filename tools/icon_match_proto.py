"""Offline prototype of the on-device maneuver-icon matcher.

Compares captured Maps largeIcon bitmaps (`icon_*.png`) against rendered
`maneuver_*.png` templates and prints the best template + IoU for each icon.
This is the research prototype behind `IconMatcher.maskOf`; the Kotlin version is
authoritative. The ink alpha gate is 48 so semi-transparent roundabout rings
(alpha 127) are kept — see the 1.4.2 fix.

Usage:
    python tools/icon_match_proto.py path/to/nav-dumps [--templates path/to/templates]

`path/to/nav-dumps` is an extracted diagnostics folder containing `icon_*.png`
(or a folder with both icons and templates). Templates may be in a sibling
`templates/` folder or passed explicitly. Requires Pillow.

Captured icons and route data are personal; do not publish them.
"""
import argparse
import glob
import os

from PIL import Image

N = 32
ALPHA_MIN = 48


def ink_mask(path):
    """Arrow-ink mask with polarity auto-detection.

    Captured icons are bright glyphs on a transparent field; rendered templates are
    dark glyphs on an opaque white field (or the reverse on a dark field).
    """
    im = Image.open(path).convert("RGBA")
    px = im.load()
    w, h = im.size
    corners = [px[x, y] for x, y in [(0, 0), (w - 1, 0), (0, h - 1), (w - 1, h - 1)]]
    opaque_bg = min(c[3] for c in corners) > 128
    if opaque_bg:
        corner_lum = sum(0.299 * c[0] + 0.587 * c[1] + 0.114 * c[2] for c in corners) / 4
        bright_ink = corner_lum <= 128
    else:
        opaque = [c for c in im.getdata() if c[3] > ALPHA_MIN]
        if not opaque:
            return [[0] * w for _ in range(h)]
        bright_ink = sum(0.299 * c[0] + 0.587 * c[1] + 0.114 * c[2] for c in opaque) / len(opaque) > 128

    mask = []
    for y in range(h):
        row = []
        for x in range(w):
            r, g, b, a = px[x, y]
            lum = 0.299 * r + 0.587 * g + 0.114 * b
            if a <= ALPHA_MIN:
                row.append(0)
            elif bright_ink:
                row.append(1 if lum > 128 else 0)
            else:
                row.append(1 if lum <= 128 else 0)
        mask.append(row)
    ys = [y for y in range(h) if any(mask[y])]
    xs = [x for x in range(w) if any(mask[r][x] for r in range(h))]
    if not ys or not xs:
        return [[0] * w for _ in range(h)]
    y0, y1, x0, x1 = min(ys), max(ys), min(xs), max(xs)
    return [row[x0:x1 + 1] for row in mask[y0:y1 + 1]]


def downscale(mask, n):
    h = len(mask)
    w = len(mask[0])
    out = []
    for j in range(n):
        row = []
        for i in range(n):
            y0, y1 = j * h // n, max(j * h // n + 1, (j + 1) * h // n)
            x0, x1 = i * w // n, max(i * w // n + 1, (i + 1) * w // n)
            s = sum(mask[y][x] for y in range(y0, y1) for x in range(x0, x1))
            cnt = (y1 - y0) * (x1 - x0)
            row.append(1 if s / cnt > 0.5 else 0)
        out.append(row)
    return out


def iou(a, b):
    inter = sum(1 for ra, rb in zip(a, b) for va, vb in zip(ra, rb) if va and vb)
    union = sum(1 for ra, rb in zip(a, b) for va, vb in zip(ra, rb) if va or vb)
    return inter / union if union else 0.0


def main():
    ap = argparse.ArgumentParser(description="Offline icon mask/matching prototype")
    ap.add_argument("dumps", help="folder with captured icon_*.png files")
    ap.add_argument("--templates", help="folder with maneuver_*.png (default: dumps or sibling templates/)")
    args = ap.parse_args()

    templates_dir = args.templates
    if not templates_dir:
        sibling = os.path.join(os.path.dirname(os.path.abspath(args.dumps.rstrip("/\\"))), "templates")
        templates_dir = sibling if os.path.isdir(sibling) else args.dumps

    templates = {}
    for p in sorted(glob.glob(os.path.join(templates_dir, "maneuver_*.png"))):
        name = os.path.basename(p)[:-4]
        templates[name] = downscale(ink_mask(p), N)
    if not templates:
        print(f"No maneuver_*.png templates found in {templates_dir}")
        return 1

    print("== best template + IoU per captured icon ==")
    seen = {}
    for p in sorted(glob.glob(os.path.join(args.dumps, "icon_*.png"))):
        f = os.path.basename(p)
        m = downscale(ink_mask(p), N)
        s, n = max((iou(m, t), n) for n, t in templates.items())
        seen.setdefault((n, round(s, 2)), []).append(f)
    for (n, s), fs in sorted(seen.items(), key=lambda kv: -kv[0][1]):
        print(f"{s:.3f}  {n:44s} x{len(fs):3d}  e.g. {fs[0]}")
    return 0


if __name__ == "__main__":
    raise SystemExit(main())
