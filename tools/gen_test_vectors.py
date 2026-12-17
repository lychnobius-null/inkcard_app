#!/usr/bin/env python3
"""Generate cross-check vectors for :core:protocol from inkcard_sixcolor.py.

Output (core/protocol/src/test/resources/vectors/):
  <W>x<H>.rgb.gz       input pixels, row-major RGB, gzip
  <W>x<H>.bin.gz       expected encode_six_color() output, gzip
  <W>x<H>.packets.txt  first/last packet hex and packet count for packet sizes 192 and 432

Run from the repo root:  python3 tools/gen_test_vectors.py
"""

import gzip
import os
import random
import sys

sys.path.insert(0, os.path.join(os.path.dirname(__file__), ".."))
import inkcard_sixcolor as ref  # noqa: E402

OUT = os.path.join(os.path.dirname(__file__), "..", "core", "protocol", "src", "test", "resources", "vectors")

SPECIAL = [
    (0, 0, 0), (255, 255, 255), (255, 255, 0), (255, 0, 0), (0, 0, 255), (0, 255, 0),
    (128, 0, 128),   # red/blue tie -> red (strict <)
    (128, 128, 128), (127, 127, 127), (200, 50, 50), (30, 200, 220), (250, 250, 130),
]


def make_image(w, h, seed):
    rnd = random.Random(seed)
    buf = bytearray(w * h * 3)
    for y in range(h):
        for x in range(w):
            o = (y * w + x) * 3
            band = y * 4 // h
            if band == 0:
                c = SPECIAL[(x // 8 + y // 8) % len(SPECIAL)]
            elif band == 1:
                c = (x * 255 // (w - 1), y * 255 // (h - 1), (x + y) & 0xFF)
            else:
                c = (rnd.randrange(256), rnd.randrange(256), rnd.randrange(256))
            buf[o:o + 3] = bytes(c)
    return bytes(buf)


def main():
    os.makedirs(OUT, exist_ok=True)
    for (w, h), seed in (((528, 792), 1), ((300, 400), 2)):
        rgb = make_image(w, h, seed)
        data = ref.encode_six_color(rgb, w, h)
        with gzip.GzipFile(os.path.join(OUT, f"{w}x{h}.rgb.gz"), "wb", mtime=0) as f:
            f.write(rgb)
        with gzip.GzipFile(os.path.join(OUT, f"{w}x{h}.bin.gz"), "wb", mtime=0) as f:
            f.write(data)
        with open(os.path.join(OUT, f"{w}x{h}.packets.txt"), "w") as f:
            for size in (192, 432):
                pk = ref.build_image_packets(data, size)
                f.write(f"{size} {len(pk)} {pk[0].hex()} {pk[-1].hex()}\n")
        print(f"{w}x{h}: {len(data)} bytes")


if __name__ == "__main__":
    main()
