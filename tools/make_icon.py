#!/usr/bin/env python3
"""Generates Tessera's mosaic launcher icon.

Writes Android vector drawables (adaptive-icon foreground, background and monochrome
layers, 108x108 viewport) plus SVG previews used to render PNGs with headless Chrome.

  python3 -I tools/make_icon.py svg <variant> <out_dir>      # SVG previews of one variant
  python3 -I tools/make_icon.py android <variant> <res_dir>  # write the drawables

Everything is deterministic (seeded jitter), so re-running gives identical output.
"""
import math
import os
import random
import sys

VIEW = 108.0
C = 54.0


def fmt(v):
    s = f"{v:.2f}".rstrip("0").rstrip(".")
    return "0" if s in ("-0", "") else s


def rounded_poly(pts, r):
    """Closed path through pts with corners rounded by quadratic curves of radius ~r."""
    n = len(pts)

    def toward(a, b, d):
        dx, dy = b[0] - a[0], b[1] - a[1]
        ln = math.hypot(dx, dy)
        k = min(d, ln / 2.5) / ln
        return (a[0] + dx * k, a[1] + dy * k)

    segs = []
    for i in range(n):
        p = pts[i]
        prev = pts[i - 1]
        nxt = pts[(i + 1) % n]
        segs.append((toward(p, prev, r), p, toward(p, nxt, r)))
    out = [f"M{fmt(segs[0][2][0])},{fmt(segs[0][2][1])}"]
    for i in range(1, n + 1):
        a, p, b = segs[i % n]
        out.append(f"L{fmt(a[0])},{fmt(a[1])}")
        out.append(f"Q{fmt(p[0])},{fmt(p[1])} {fmt(b[0])},{fmt(b[1])}")
    out.append("Z")
    return "".join(out)


def jitter_quad(x0, y0, x1, y1, rnd, j):
    pts = [(x0, y0), (x1, y0), (x1, y1), (x0, y1)]
    return [(x + rnd.uniform(-j, j), y + rnd.uniform(-j, j)) for x, y in pts]


class Icon:
    def __init__(self, name, background):
        self.name = name
        self.background = background  # list of (color, path)
        self.fg = []  # (color, path)
        self.mono = []  # (alpha, path)


# ---------------------------------------------------------------- palette
ROSE = "#F43F5E"
CORAL = "#FF6B4A"
ORANGE = "#FB923C"
AMBER = "#FBBF24"
LIME = "#84CC16"
TEAL = "#14B8A6"
SKY = "#0EA5E9"
INDIGO = "#6366F1"
VIOLET = "#A855F7"
INK = "#151A30"
CREAM = "#FFF4E2"


def full_rect(color):
    return [(color, "M0,0h108v108h-108z")]


def variant_grid():
    """A: 3x3 hand-cut tesserae, a diagonal spectrum on dark grout."""
    ic = Icon("grid", full_rect(INK))
    rnd = random.Random(7)
    diag = [ROSE, ORANGE, AMBER, TEAL, INDIGO]
    pitch, tile = 15.2, 13.2
    o = C - 1.5 * pitch + (pitch - tile) / 2
    for row in range(3):
        for col in range(3):
            x0 = o + col * pitch
            y0 = o + row * pitch
            q = jitter_quad(x0, y0, x0 + tile, y0 + tile, rnd, 0.9)
            p = rounded_poly(q, 1.6)
            ic.fg.append((diag[row + col], p))
            ic.mono.append((1.0, p))
    return ic


def wedge(r1, r2, a1, a2, gap):
    """Annular tile between radii r1..r2 and angles a1..a2 (radians), straight-cut."""
    pts = []
    for r, angs in ((r1, (a1, a2)), (r2, (a2, a1))):
        sh = gap / 2 / r
        lo, hi = angs
        if lo < hi:
            lo, hi = lo + sh, hi - sh
        else:
            lo, hi = lo - sh, hi + sh
        for a in (lo, hi):
            pts.append((C + r * math.cos(a), C + r * math.sin(a)))
    return pts


def variant_rosette():
    """B: a rosette of straight-cut tiles running through the spectrum, on plaster cream."""
    ic = Icon("rosette", full_rect(CREAM))
    spectrum = [ROSE, ORANGE, AMBER, LIME, TEAL, SKY, INDIGO, VIOLET]
    gap = 2.2
    # centre octagon
    octo = [(C + 8.0 * math.cos(math.pi / 8 + k * math.pi / 4),
             C + 8.0 * math.sin(math.pi / 8 + k * math.pi / 4)) for k in range(8)]
    p = rounded_poly(octo, 1.4)
    ic.fg.append((INK, p))
    ic.mono.append((1.0, p))
    start = -math.pi / 2 - math.pi / 8
    for k in range(8):
        a1 = start + k * math.pi / 4
        p = rounded_poly(wedge(10.6, 19.4, a1, a1 + math.pi / 4, gap), 1.3)
        ic.fg.append((spectrum[k], p))
        ic.mono.append((0.75, p))
    for k in range(12):
        a1 = start + k * math.pi / 6 - math.pi / 12
        p = rounded_poly(wedge(21.6, 28.6, a1, a1 + math.pi / 6, gap), 1.1)
        ic.fg.append((spectrum[round(k * 8 / 12 + 0.5) % 8], p))
        ic.mono.append((1.0, p))
    return ic


def variant_monogram():
    """C: a T of tesserae over a faint full-bleed mosaic."""
    bg = [("#1B2A4A", "M0,0h108v108h-108z")]
    rnd = random.Random(11)
    pitch, tile = 9.0, 7.6
    for row in range(12):
        for col in range(12):
            x0 = col * pitch + (pitch - tile) / 2
            y0 = row * pitch + (pitch - tile) / 2
            shade = rnd.choice(["#22345A", "#203154", "#26395F", "#1F2E50"])
            bg.append((shade, rounded_poly(jitter_quad(x0, y0, x0 + tile, y0 + tile, rnd, 0.5), 1.0)))
    ic = Icon("monogram", bg)
    pitch, tile = 15.6, 13.8
    cells = [(-1, -1, CORAL), (0, -1, AMBER), (1, -1, TEAL), (0, 0, SKY), (0, 1, VIOLET)]
    for cx, cy, color in cells:
        x0 = C + cx * pitch - tile / 2
        y0 = C + cy * pitch - tile / 2 + 1.0
        # Clean, square-cut tiles for the T (the background stays hand-cut).
        p = rounded_poly([(x0, y0), (x0 + tile, y0), (x0 + tile, y0 + tile), (x0, y0 + tile)], 1.8)
        ic.fg.append((color, p))
        ic.mono.append((1.0, p))
    return ic


VARIANTS = {"grid": variant_grid, "rosette": variant_rosette, "monogram": variant_monogram}


# ---------------------------------------------------------------- output
def vector_xml(paths, alpha_mode=False):
    lines = ['<?xml version="1.0" encoding="utf-8"?>',
             '<vector xmlns:android="http://schemas.android.com/apk/res/android"',
             '    android:width="108dp" android:height="108dp"',
             '    android:viewportWidth="108" android:viewportHeight="108">']
    for a, p in paths:
        if alpha_mode:
            extra = "" if a >= 1.0 else f' android:fillAlpha="{fmt(a)}"'
            lines.append(f'    <path android:fillColor="#FFFFFFFF"{extra} android:pathData="{p}" />')
        else:
            lines.append(f'    <path android:fillColor="{a}" android:pathData="{p}" />')
    lines.append("</vector>")
    return "\n".join(lines) + "\n"


def svg_layers(ic, mode):
    """Inner SVG content in the 108 viewport. mode: normal | themed-light | themed-dark."""
    out = []
    if mode == "normal":
        for c, p in ic.background:
            out.append(f'<path fill="{c}" d="{p}"/>')
        for c, p in ic.fg:
            out.append(f'<path fill="{c}" d="{p}"/>')
    else:
        bgc, fgc = ("#D8E2FF", "#1B3A72") if mode == "themed-light" else ("#2A3348", "#B9C8F2")
        out.append(f'<path fill="{bgc}" d="M0,0h108v108h-108z"/>')
        for a, p in ic.mono:
            out.append(f'<path fill="{fgc}" fill-opacity="{fmt(a)}" d="{p}"/>')
    return "".join(out)


def svg_icon(ic, mode, size, shape="circle"):
    """Standalone SVG of the masked icon at `size` px (72 of 108 units visible)."""
    if shape == "circle":
        clip = '<circle cx="54" cy="54" r="36"/>'
    elif shape == "squircle":
        clip = '<rect x="18" y="18" width="72" height="72" rx="22"/>'
    else:  # full layer, no mask
        clip = '<rect x="0" y="0" width="108" height="108"/>'
    vb = "18 18 72 72" if shape != "full" else "0 0 108 108"
    cid = f"c{shape}"
    return (f'<svg xmlns="http://www.w3.org/2000/svg" width="{size}" height="{size}" viewBox="{vb}">'
            f'<defs><clipPath id="{cid}">{clip}</clipPath></defs>'
            f'<g clip-path="url(#{cid})">{svg_layers(ic, mode)}</g></svg>')


def main():
    cmd, variant, out = sys.argv[1], sys.argv[2], sys.argv[3]
    ic = VARIANTS[variant]()
    os.makedirs(out, exist_ok=True)
    if cmd == "svg":
        for mode in ("normal", "themed-light", "themed-dark"):
            for shape in ("circle", "squircle", "full"):
                with open(os.path.join(out, f"{variant}-{mode}-{shape}.svg"), "w") as f:
                    f.write(svg_icon(ic, mode, 256, shape))
    elif cmd == "android":
        d = os.path.join(out, "drawable")
        os.makedirs(d, exist_ok=True)
        # The background tiles never overlap: one path per colour keeps the drawable small.
        merged = {}
        for c, p in ic.background:
            merged[c] = merged.get(c, "") + p
        with open(os.path.join(d, "ic_launcher_background.xml"), "w") as f:
            f.write(vector_xml(list(merged.items())))
        with open(os.path.join(d, "ic_launcher_foreground.xml"), "w") as f:
            f.write(vector_xml(ic.fg))
        with open(os.path.join(d, "ic_launcher_monochrome.xml"), "w") as f:
            f.write(vector_xml(ic.mono, alpha_mode=True))
    else:
        sys.exit("unknown command")


if __name__ == "__main__":
    main()
