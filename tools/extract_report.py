#!/usr/bin/env python3
"""Unpack a Tessera feedback composite PNG (stdlib only).

The composite carries the full report: zTXt chunks `tessera:report.md`, `tessera:logcat.txt` and,
for crash reports, `tessera:crash.txt` (zlib-compressed UTF-8), plus a tEXt chunk
`tessera:screenshot-rect` = `x,y,w,h`: the screenshot is drawn unscaled at that rectangle, so
screenshot.png is cropped out of the image itself (pixel for pixel). Reports sent before that carry
the screenshot in a private chunk `tsRf` (`tessera:screenshot.png\\0<png bytes>`); that is still read.
Every `tessera:` text entry is written out, so new ones need no change here.
See logic/src/main/kotlin/app/tessera/logic/feedback/ReportPng.kt.

Usage: extract_report.py <composite.png> [outDir]   (default outDir: <composite>-report/)
"""
import os
import struct
import sys
import zlib

SIGNATURE = b"\x89PNG\r\n\x1a\n"


def chunks(data):
    if data[:8] != SIGNATURE:
        raise ValueError("not a PNG")
    pos = 8
    while pos + 12 <= len(data):
        (length,) = struct.unpack(">I", data[pos:pos + 4])
        ctype = data[pos + 4:pos + 8]
        body = data[pos + 8:pos + 8 + length]
        (crc,) = struct.unpack(">I", data[pos + 8 + length:pos + 12 + length])
        if zlib.crc32(ctype + body) & 0xFFFFFFFF != crc:
            raise ValueError("CRC mismatch in %r" % ctype)
        yield ctype.decode("latin-1"), body
        pos += 12 + length
        if ctype == b"IEND":
            break


def _paeth(a, b, c):
    p = a + b - c
    pa, pb, pc = abs(p - a), abs(p - b), abs(p - c)
    if pa <= pb and pa <= pc:
        return a
    return b if pb <= pc else c


def decode_rows(data):
    """8-bit, non-interlaced RGB/RGBA/grey(+alpha) PNG -> (width, height, bytes per pixel, rows)."""
    ihdr, idat = None, b""
    for ctype, body in chunks(data):
        if ctype == "IHDR":
            ihdr = struct.unpack(">IIBBBBB", body)
        elif ctype == "IDAT":
            idat += body
    width, height, depth, color, _, _, interlace = ihdr
    bpp = {0: 1, 2: 3, 4: 2, 6: 4}.get(color)
    if depth != 8 or bpp is None or interlace:
        raise ValueError("unsupported PNG layout (depth %d, color %d, interlace %d)" % (depth, color, interlace))
    raw = zlib.decompress(idat)
    stride = width * bpp
    rows, prev, pos = [], bytearray(stride), 0
    for _ in range(height):
        ftype, line = raw[pos], bytearray(raw[pos + 1:pos + 1 + stride])
        pos += 1 + stride
        for i in range(stride):
            a = line[i - bpp] if i >= bpp else 0
            b = prev[i]
            c = prev[i - bpp] if i >= bpp else 0
            if ftype == 1:
                line[i] = (line[i] + a) & 0xFF
            elif ftype == 2:
                line[i] = (line[i] + b) & 0xFF
            elif ftype == 3:
                line[i] = (line[i] + ((a + b) >> 1)) & 0xFF
            elif ftype == 4:
                line[i] = (line[i] + _paeth(a, b, c)) & 0xFF
        rows.append(line)
        prev = line
    return width, height, color, bpp, rows


def encode_png(width, height, color, rows):
    def chunk(t, body):
        return struct.pack(">I", len(body)) + t + body + struct.pack(">I", zlib.crc32(t + body) & 0xFFFFFFFF)
    raw = b"".join(b"\x00" + bytes(r) for r in rows)
    return (SIGNATURE + chunk(b"IHDR", struct.pack(">IIBBBBB", width, height, 8, color, 0, 0, 0))
            + chunk(b"IDAT", zlib.compress(raw, 9)) + chunk(b"IEND", b""))


def crop(data, x, y, w, h):
    width, height, color, bpp, rows = decode_rows(data)
    if x < 0 or y < 0 or x + w > width or y + h > height:
        raise ValueError("screenshot rect outside the image")
    return encode_png(w, h, color, [r[x * bpp:(x + w) * bpp] for r in rows[y:y + h]])


def extract(data):
    out, rect = {}, None
    for ctype, body in chunks(data):
        if ctype not in ("zTXt", "tsRf", "tEXt"):
            continue
        key, _, rest = body.partition(b"\x00")
        key = key.decode("latin-1")
        if not key.startswith("tessera:"):
            continue
        name = os.path.basename(key[len("tessera:"):])  # no path traversal
        if ctype == "zTXt":
            out[name] = zlib.decompress(rest[1:])
        elif ctype == "tsRf":
            out[name] = rest  # old reports: the original screenshot PNG
        elif name == "screenshot-rect":
            rect = [int(v) for v in rest.decode("latin-1").split(",")]
    if rect and "screenshot.png" not in out:
        out["screenshot.png"] = crop(data, *rect)
    return out


def main(argv):
    if len(argv) not in (2, 3):
        print(__doc__)
        return 2
    src = argv[1]
    dst = argv[2] if len(argv) == 3 else os.path.splitext(src)[0] + "-report"
    with open(src, "rb") as f:
        files = extract(f.read())
    if not files:
        print("no Tessera report inside", src)
        return 1
    os.makedirs(dst, exist_ok=True)
    for name, data in files.items():
        path = os.path.join(dst, name)
        with open(path, "wb") as f:
            f.write(data)
        print("%s (%d bytes)" % (path, len(data)))
    return 0


if __name__ == "__main__":
    sys.exit(main(sys.argv))
