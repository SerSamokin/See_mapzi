#!/usr/bin/env python3
"""
Генерирует синтетическую тестовую карту OziExplorer: PNG + .map.
Это НЕ реальная топографическая карта, а схематичное проверочное изображение
с корректной геопривязкой (Lat/Lon, WGS84). Нужна для программной проверки MapCore.

PNG пишется встроенным кодировщиком (zlib + struct): на этом устройстве нет
рабочего PIL, а ставить пакеты в проекте запрещено.
"""
import os
import struct
import zlib

W, H = 1200, 1000
LAT_TOP, LAT_BOTTOM = 54.65, 54.55
LON_LEFT, LON_RIGHT = 36.20, 36.32
SCHOOL = (54.597256, 36.263763)  # контрольная точка SCHOOL29

BG = (243, 238, 222)
GRID = (180, 170, 150)
ROAD_EDGE = (200, 170, 90)
ROAD = (240, 220, 140)
FOREST = (205, 220, 190)
FOREST_EDGE = (120, 150, 110)
TOWN = (215, 200, 185)
TOWN_EDGE = (140, 120, 100)
RED = (200, 30, 30)
BLACK = (20, 20, 20)


def px(lat, lon):
    x = (lon - LON_LEFT) / (LON_RIGHT - LON_LEFT) * W
    y = (LAT_TOP - lat) / (LAT_TOP - LAT_BOTTOM) * H
    return int(round(x)), int(round(y))


class Canvas:
    def __init__(self, w, h, color):
        self.w, self.h = w, h
        row = bytes(color) * w
        self.buf = bytearray(row * h)

    def set(self, x, y, c):
        if 0 <= x < self.w and 0 <= y < self.h:
            i = (y * self.w + x) * 3
            self.buf[i:i + 3] = bytes(c)

    def rect(self, x0, y0, x1, y1, c):
        for y in range(max(0, min(y0, y1)), min(self.h, max(y0, y1) + 1)):
            for x in range(max(0, min(x0, x1)), min(self.w, max(x0, x1) + 1)):
                self.set(x, y, c)

    def frame(self, x0, y0, x1, y1, c):
        for x in range(min(x0, x1), max(x0, x1) + 1):
            self.set(x, y0, c)
            self.set(x, y1, c)
        for y in range(min(y0, y1), max(y0, y1) + 1):
            self.set(x0, y, c)
            self.set(x1, y, c)

    def line(self, x0, y0, x1, y1, c, width=1):
        dx, dy = abs(x1 - x0), abs(y1 - y0)
        sx = 1 if x0 < x1 else -1
        sy = 1 if y0 < y1 else -1
        err = dx - dy
        half = width // 2
        while True:
            for ox in range(-half, half + 1):
                for oy in range(-half, half + 1):
                    self.set(x0 + ox, y0 + oy, c)
            if x0 == x1 and y0 == y1:
                break
            e2 = 2 * err
            if e2 > -dy:
                err -= dy
                x0 += sx
            if e2 < dx:
                err += dx
                y0 += sy

    def disc(self, cx, cy, r, c):
        for y in range(cy - r, cy + r + 1):
            for x in range(cx - r, cx + r + 1):
                if (x - cx) ** 2 + (y - cy) ** 2 <= r * r:
                    self.set(x, y, c)

    def png(self, path):
        raw = bytearray()
        stride = self.w * 3
        for y in range(self.h):
            raw.append(0)
            raw += self.buf[y * stride:(y + 1) * stride]

        def chunk(tag, data):
            return (struct.pack(">I", len(data)) + tag + data +
                    struct.pack(">I", zlib.crc32(tag + data) & 0xFFFFFFFF))

        ihdr = struct.pack(">IIBBBBB", self.w, self.h, 8, 2, 0, 0, 0)
        with open(path, "wb") as f:
            f.write(b"\x89PNG\r\n\x1a\n")
            f.write(chunk(b"IHDR", ihdr))
            f.write(chunk(b"IDAT", zlib.compress(bytes(raw), 9)))
            f.write(chunk(b"IEND", b""))


def main():
    out = os.path.join(os.path.dirname(os.path.abspath(__file__)), "..", "testdata")
    os.makedirs(out, exist_ok=True)

    c = Canvas(W, H, BG)

    lat = LAT_BOTTOM
    while lat <= LAT_TOP + 1e-9:
        _, y = px(lat, LON_LEFT)
        c.line(0, y, W - 1, y, GRID)
        lat = round(lat + 0.01, 4)

    lon = LON_LEFT
    while lon <= LON_RIGHT + 1e-9:
        x, _ = px(LAT_TOP, lon)
        c.line(x, 0, x, H - 1, GRID)
        lon = round(lon + 0.01, 4)

    fx0, fy0 = px(54.62, 36.22)
    fx1, fy1 = px(54.60, 36.25)
    c.rect(fx0, fy0, fx1, fy1, FOREST)
    c.frame(fx0, fy0, fx1, fy1, FOREST_EDGE)
    for k in range(0, max(1, fx1 - fx0), 18):
        c.line(fx0 + k, fy0 + 4, fx0 + k + 10, fy1 - 4, FOREST_EDGE)

    x0, y0 = px(54.64, 36.21)
    x1, y1 = px(54.58, 36.30)
    c.line(x0, y0, x1, y1, ROAD_EDGE, width=9)
    c.line(x0, y0, x1, y1, ROAD, width=5)

    tx0, ty0 = px(54.605, 36.255)
    tx1, ty1 = px(54.59, 36.275)
    c.rect(tx0, ty0, tx1, ty1, TOWN)
    c.frame(tx0, ty0, tx1, ty1, TOWN_EDGE)
    for k in range(ty0 + 8, ty1 - 8, 14):
        c.line(tx0 + 6, k, tx1 - 6, k, TOWN_EDGE)

    sx, sy = px(*SCHOOL)
    c.disc(sx, sy, 9, RED)
    c.frame(sx - 16, sy - 16, sx + 16, sy + 16, RED)

    c.frame(2, 2, W - 3, H - 3, BLACK)
    c.line(W - 60, 60, W - 60, 20, BLACK, width=3)
    c.line(W - 60, 20, W - 68, 36, BLACK, width=3)
    c.line(W - 60, 20, W - 52, 36, BLACK, width=3)

    png_name = "test_map.png"
    c.png(os.path.join(out, png_name))

    points = [
        (0, 0, LAT_TOP, LON_LEFT),
        (W, 0, LAT_TOP, LON_RIGHT),
        (W, H, LAT_BOTTOM, LON_RIGHT),
        (0, H, LAT_BOTTOM, LON_LEFT),
    ]
    lines = [
        "OziExplorer Map Data File Version 2.2",
        png_name,
        "Synthetic test map (not a real topographic map)",
        "1 ,Map Code,",
        "WGS 84,Latitude,Longitude",
        " 1.000000,1.000000",
        f"IWH,{W},{H}",
        "Map Projection,Latitude/Longitude",
        "Projection Setup,,,,,,,,,,",
        "Map Datum,WGS 84",
        "MMPLL,1,0.0001000,0.0001000",
        "",
    ]
    for i, (x, y, la, lo) in enumerate(points, start=1):
        lines.append(f"Point{i:02d},xy, {x}, {y},in, {la:.6f}, {lo:.6f}")
    lines += [
        "",
        f"# SCHOOL29: {SCHOOL[0]:.6f}, {SCHOOL[1]:.6f}",
        f"# approx meters per pixel: {(111320 * 0.579 * (LON_RIGHT - LON_LEFT)) / W:.2f}",
    ]

    with open(os.path.join(out, "test_map.map"), "w", encoding="ascii") as f:
        f.write("\n".join(lines) + "\n")

    print("written:", os.path.join(out, png_name))
    print("written:", os.path.join(out, "test_map.map"))


if __name__ == "__main__":
    main()
