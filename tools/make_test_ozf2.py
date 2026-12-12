#!/usr/bin/env python3
"""
Генератор СИНТЕТИЧЕСКОГО OZF2 для тестов декодера.

Это не карта: изображение-узор, нужно только чтобы проверить структуру
файла и математику тайлов без настоящего файла OZF2.
"""
import os
import struct
import sys
import zlib

TILE = 64
SEP = 0x77777777
MAGIC = bytes([0x78, 0x77, 0x00, 0x00, 0x00, 0x00, 0x40, 0x00,
               0x01, 0x00, 0x36, 0x04, 0x00, 0x00])


def palette():
    out = bytearray()
    for i in range(256):
        # BGRA в файле
        out += bytes([(i * 3) % 256, (i * 5) % 256, (i * 7) % 256, 255])
    return bytes(out)


def tile_indexed(level_seed, tx, ty, marker=False):
    data = bytearray(TILE * TILE)
    for y in range(TILE):
        for x in range(TILE):
            v = (tx * 31 + ty * 17 + x * 2 + y + level_seed) % 200
            data[y * TILE + x] = v
    if marker and level_seed == 0 and tx == 0 and ty == 0:
        # верхняя строка тайла — сплошной цвет 255: проверка ориентации строк
        for x in range(TILE):
            data[x] = 255
    flipped = bytearray()
    for row in range(TILE - 1, -1, -1):
        flipped += data[row * TILE:(row + 1) * TILE]
    return bytes(flipped)


def build(path, width=128, height=128, levels=2, corrupt=None):
    """corrupt: None | 'magic' | 'zlib' | 'offset' | 'header' | 'truncate'."""
    level_specs = []
    w, h = width, height
    for i in range(levels):
        cols = (w + TILE - 1) // TILE
        rows = (h + TILE - 1) // TILE
        level_specs.append((w, h, cols, rows))
        w = max(TILE, w // 2)
        h = max(TILE, h // 2)

    # заголовок файла
    head = bytearray()
    head += MAGIC
    body = struct.pack("<IIIHH", 40, width, height, 1, 8) + struct.pack("<IIIIII", 0, 0, 0, 0, 0, 0)
    head += body
    head += struct.pack("<I", SEP)
    head += struct.pack("<H", levels)
    head += b"".join(struct.pack("<I", 100 - i * 20) for i in range(levels))
    head += struct.pack("<I", SEP)

    # данные уровней
    payload = bytearray()
    offsets = []
    for idx, (lw, lh, cols, rows) in enumerate(level_specs):
        offsets.append(len(head) + len(payload))
        payload += struct.pack("<IIHH", lw, lh, cols, rows)
        payload += palette()
        tile_count = cols * rows
        base = len(head) + len(payload) + (tile_count + 1) * 4
        tile_offsets = []
        blobs = []
        pos = base
        for ty in range(rows):
            for tx in range(cols):
                raw = tile_indexed(idx, tx, ty, marker=True)
                if corrupt == "zlib" and idx == 0 and tx == 0 and ty == 0:
                    blob = b"\x78\xda" + b"\x00" * 32          # битый поток
                else:
                    blob = zlib.compress(raw, 6)
                tile_offsets.append(pos)
                blobs.append(blob)
                pos += len(blob)
        tile_offsets.append(pos)
        payload += b"".join(struct.pack("<I", o) for o in tile_offsets)
        payload += b"".join(blobs)

    table_offset = len(head) + len(payload)
    out = bytearray(head) + payload
    out += b"".join(struct.pack("<I", o) for o in offsets)
    out += struct.pack("<I", table_offset)

    if corrupt == "magic":
        out[0] = 0x00
    elif corrupt == "header":
        out[14:18] = struct.pack("<I", 99)
    elif corrupt == "offset":
        # первый тайл указывает за конец файла
        first_offsets_pos = offsets[0] + 12 + 1024
        out[first_offsets_pos:first_offsets_pos + 4] = struct.pack("<I", len(out) + 1000)

    if corrupt == "truncate":
        out = out[:120]

    with open(path, "wb") as f:
        f.write(out)
    return path


if __name__ == "__main__":
    out = sys.argv[1] if len(sys.argv) > 1 else "test_ozf2.ozf2"
    build(out)
    print("written", out, os.path.getsize(out), "bytes")
