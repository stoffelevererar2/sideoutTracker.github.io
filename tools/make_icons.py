"""Writes the app icons: a disc split into a blue and an orange half, like the tracking screen.
Usage: python make_icons.py <output folder>"""
import struct
import sys
import zlib
from pathlib import Path

BG = (11, 11, 11)
US = (23, 87, 172)
THEM = (180, 72, 15)
SS = 3  # supersampling per axis


def pixel(u, v):
    """Colour at a point, with u and v running 0..1 across the icon."""
    dx, dy = u - 0.5, v - 0.5
    if dx * dx + dy * dy > 0.36 * 0.36 or abs(dx) < 0.012:
        return BG
    return US if dx < 0 else THEM


def render(size):
    rows = []
    for py in range(size):
        row = bytearray([0])
        for px in range(size):
            acc = [0, 0, 0]
            for sy in range(SS):
                for sx in range(SS):
                    c = pixel((px + (sx + 0.5) / SS) / size, (py + (sy + 0.5) / SS) / size)
                    acc[0] += c[0]
                    acc[1] += c[1]
                    acc[2] += c[2]
            row += bytes(a // (SS * SS) for a in acc)
        rows.append(bytes(row))
    return b"".join(rows)


def chunk(kind, data):
    body = kind + data
    return struct.pack(">I", len(data)) + body + struct.pack(">I", zlib.crc32(body))


def write_png(path, size):
    header = struct.pack(">IIBBBBB", size, size, 8, 2, 0, 0, 0)
    png = b"\x89PNG\r\n\x1a\n" + chunk(b"IHDR", header) + chunk(b"IDAT", zlib.compress(render(size), 9)) + chunk(b"IEND", b"")
    path.write_bytes(png)


out = Path(sys.argv[1])
for s in (180, 192, 512):
    write_png(out / f"icon-{s}.png", s)
    print("wrote", f"icon-{s}.png")
