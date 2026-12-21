#!/usr/bin/env python3
"""Pixel gate for render features: python3 tools/pixdiff.py A.png B.png [--threshold 8] [--crop x,y,w,h] [--exclude x,y,w,h]... [--grid CxR].
--crop compares only that rectangle; --exclude (repeatable) leaves rectangles out (a clock, the HUD, a moving corner); --grid 8x4 also prints
the share of pixels over the threshold per tile, so a region that moves between two stock shots shows up as one hot tile.
Prints the share of pixels whose largest channel difference exceeds the threshold, the mean absolute error per channel (0..255)
and the largest difference. Exit 0 always; the caller compares against the stock-vs-stock noise floor. PNG only, 8-bit RGB/RGBA/gray
without interlace, stdlib only (zlib)."""
import struct, sys, zlib


def read_png(path):
    data = open(path, "rb").read()
    if data[:8] != b"\x89PNG\r\n\x1a\n":
        raise SystemExit(f"{path}: not a PNG")
    pos, idat, w = 8, b"", None
    while pos < len(data):
        n, typ = struct.unpack(">I4s", data[pos:pos + 8])
        body = data[pos + 8:pos + 8 + n]
        if typ == b"IHDR":
            w, h, depth, ctype, _, _, inter = struct.unpack(">IIBBBBB", body)
            if depth != 8 or inter != 0 or ctype not in (0, 2, 4, 6):
                raise SystemExit(f"{path}: only 8-bit non-interlaced gray/RGB/RGBA")
        elif typ == b"IDAT":
            idat += body
        pos += 12 + n
    ch = {0: 1, 2: 3, 4: 2, 6: 4}[ctype]
    raw = zlib.decompress(idat)
    stride = w * ch
    rows, prev = [], bytearray(stride)
    p = 0
    for _ in range(h):
        f = raw[p]; line = bytearray(raw[p + 1:p + 1 + stride]); p += 1 + stride
        for i in range(stride):
            a = line[i - ch] if i >= ch else 0
            b = prev[i]
            c = prev[i - ch] if i >= ch else 0
            if f == 1: line[i] = (line[i] + a) & 255
            elif f == 2: line[i] = (line[i] + b) & 255
            elif f == 3: line[i] = (line[i] + ((a + b) >> 1)) & 255
            elif f == 4:
                pa, pb, pc = abs(b - c), abs(a - c), abs(a + b - 2 * c)
                line[i] = (line[i] + (a if pa <= pb and pa <= pc else b if pb <= pc else c)) & 255
        rows.append(line); prev = line
    return w, h, ch, rows


def rect(v):
    x, y, w, h = (int(t) for t in v.split(","))
    return x, y, w, h


def main(argv):
    thr, crop, excl, grid = 8, None, [], None
    argv = list(argv)
    while True:
        for flag in ("--threshold", "--crop", "--exclude", "--grid"):
            if flag in argv:
                i = argv.index(flag); v = argv[i + 1]; del argv[i:i + 2]
                if flag == "--threshold": thr = int(v)
                elif flag == "--crop": crop = rect(v)
                elif flag == "--exclude": excl.append(rect(v))
                else: grid = tuple(int(t) for t in v.lower().split("x"))
                break
        else:
            break
    if len(argv) != 3:
        raise SystemExit(__doc__)
    w1, h1, c1, r1 = read_png(argv[1]); w2, h2, c2, r2 = read_png(argv[2])
    if (w1, h1, c1) != (w2, h2, c2):
        raise SystemExit(f"size differs: {w1}x{h1}x{c1} vs {w2}x{h2}x{c2}")
    cx, cy, cw, ch = crop if crop else (0, 0, w1, h1)
    over = tot = mx = 0
    s = 0
    n = min(c1, 3)
    gc, gr = grid if grid else (1, 1)
    tile_over = [[0] * gc for _ in range(gr)]
    tile_tot = [[0] * gc for _ in range(gr)]
    for y in range(max(0, cy), min(h1, cy + ch)):
        a, b = r1[y], r2[y]
        ex = [e for e in excl if e[1] <= y < e[1] + e[3]]
        for x in range(max(0, cx), min(w1, cx + cw)):
            if any(e[0] <= x < e[0] + e[2] for e in ex): continue
            m = 0
            for k in range(n):
                d = abs(a[x * c1 + k] - b[x * c1 + k]); s += d
                if d > m: m = d
            tot += 1
            ty, tx = min(gr - 1, y * gr // h1), min(gc - 1, x * gc // w1)
            tile_tot[ty][tx] += 1
            if m > thr: over += 1; tile_over[ty][tx] += 1
            if m > mx: mx = m
    if tot == 0:
        raise SystemExit("nothing left to compare")
    print(f"pixels over {thr}: {100.0 * over / tot:.3f} %  mean abs error {s / (tot * n):.3f}  max diff {mx}  ({w1}x{h1}, {tot} compared)")
    if grid:
        print(f"share over per tile ({gc}x{gr}), %:")
        for row_o, row_t in zip(tile_over, tile_tot):
            print("  " + " ".join(f"{100.0 * o / t:6.2f}" if t else "   -  " for o, t in zip(row_o, row_t)))


if __name__ == "__main__":
    main(sys.argv)
