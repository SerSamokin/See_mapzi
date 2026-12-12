"""
Независимый декодер OZF2 (только чтение, OZF2 без шифрования).

Реализация написана по опубликованному описанию формата и по поведению
открытых декодеров (GDAL OZI driver, Rust crate ozf2, Androzic):
  * 14-байтная сигнатура 78 77 00 00 00 00 40 00 01 00 36 04 00 00;
  * 40-байтное тело заголовка (size=40, width, height, depth=1, bpp=8, 6 x u32);
  * разделитель 0x77777777, число уровней, проценты, снова разделитель;
  * последние 4 байта файла — смещение таблицы уровней;
  * уровень: width, height, tile_columns, tile_rows, палитра 256x4 (B,G,R,A),
    (tiles+1) абсолютных смещений тайлов;
  * тайл — zlib-поток с 64x64 индексированными пикселями, строки хранятся
    снизу вверх (декодер переворачивает).

OZFX3 (0x80 0x77) отвергается: там потайловое шифрование, его здесь нет.

Файл не читается целиком: из файла берутся заголовок, таблица уровней и
только те два смещения тайла, которые нужны для конкретного тайла.
"""
import os
import struct
import zlib

OZF2_MAGIC = bytes([0x78, 0x77, 0x00, 0x00, 0x00, 0x00, 0x40, 0x00,
                    0x01, 0x00, 0x36, 0x04, 0x00, 0x00])
OZFX3_PREFIX = bytes([0x80, 0x77])
SEPARATOR = 0x77777777
TILE_W = 64
TILE_H = 64
TILE_BYTES = TILE_W * TILE_H
PALETTE_ENTRIES = 256


class OzfError(Exception):
    """Ошибка формата/данных OZF2. code — машинный код для отчётов."""

    def __init__(self, code, message):
        super().__init__(f"{code}: {message}")
        self.code = code
        self.message = message


class Ozf2Level:
    __slots__ = ("index", "offset", "width", "height", "cols", "rows",
                 "palette", "offsets_pos", "tile_count")

    def __init__(self, index, offset, width, height, cols, rows, palette, offsets_pos):
        self.index = index
        self.offset = offset
        self.width = width
        self.height = height
        self.cols = cols
        self.rows = rows
        self.palette = palette          # list[tuple(r,g,b)] длиной 256
        self.offsets_pos = offsets_pos  # позиция таблицы смещений тайлов
        self.tile_count = cols * rows

    def __repr__(self):
        return (f"Ozf2Level(index={self.index}, {self.width}x{self.height}, "
                f"tiles={self.cols}x{self.rows}, offset={self.offset})")


class Ozf2File:
    def __init__(self, path):
        self.path = path
        self.size = os.path.getsize(path)
        self._f = open(path, "rb")
        try:
            self._parse()
        except Exception:
            self._f.close()
            raise

    # ---------- разбор ----------
    def _read(self, n):
        data = self._f.read(n)
        if len(data) != n:
            raise OzfError("TRUNCATED", f"недостаточно данных: нужно {n}, есть {len(data)}")
        return data

    def _u16(self):
        return struct.unpack("<H", self._read(2))[0]

    def _u32(self):
        return struct.unpack("<I", self._read(4))[0]

    def _parse(self):
        f = self._f
        f.seek(0)
        prefix = self._read(14)
        if prefix[:2] == OZFX3_PREFIX:
            raise OzfError("OZFX3", "OZFX3 (шифрованные тайлы) этот декодер не поддерживает")
        if prefix != OZF2_MAGIC:
            raise OzfError("BAD_SIGNATURE",
                           "не OZF2: " + " ".join(f"{b:02X}" for b in prefix))

        body = self._read(40)
        (header_size, self.width, self.height,
         depth, bpp) = struct.unpack_from("<IIIHH", body, 0)
        if header_size != 40:
            raise OzfError("BAD_HEADER", f"размер вторичного заголовка {header_size}, ожидался 40")
        if self.width == 0 or self.height == 0:
            raise OzfError("BAD_HEADER", "нулевые размеры изображения")
        if depth != 1:
            raise OzfError("UNSUPPORTED", f"depth={depth}, поддерживается только 1")
        if bpp != 8:
            raise OzfError("UNSUPPORTED", f"bits_per_pixel={bpp}, поддерживается только 8")

        if self._u32() != SEPARATOR:
            raise OzfError("BAD_HEADER", "нет разделителя после заголовка")

        self.zoom_level_count = self._u16()
        if self.zoom_level_count == 0:
            raise OzfError("BAD_HEADER", "нулевое число уровней масштабирования")

        f.seek(self.zoom_level_count * 4, os.SEEK_CUR)   # проценты
        if self._u32() != SEPARATOR:
            self._u32()
            if self._u32() != SEPARATOR:
                raise OzfError("BAD_HEADER", "нет разделителя таблицы уровней")

        f.seek(self.size - 4)
        self.zoom_table_offset = self._u32()
        if self.zoom_table_offset >= self.size:
            raise OzfError("BAD_INDEX",
                           f"смещение таблицы уровней {self.zoom_table_offset} вне файла")

        f.seek(self.zoom_table_offset)
        offsets = [self._u32() for _ in range(self.zoom_level_count)]
        for off in offsets:
            if off >= self.size:
                raise OzfError("BAD_INDEX", f"смещение уровня {off} вне файла")

        self.levels = []
        for index, off in enumerate(offsets):
            f.seek(off)
            width = self._u32()
            height = self._u32()
            cols = self._u16()
            rows = self._u16()
            if index == 0 and (width != self.width or height != self.height):
                raise OzfError("BAD_INDEX",
                               f"базовый уровень {width}x{height} не совпадает с заголовком")
            expected_cols = (width + TILE_W - 1) // TILE_W
            expected_rows = (height + TILE_H - 1) // TILE_H
            # Сетка может быть на тайл больше: уменьшенные уровни округляются
            # от исходного размера (например, 560x704 при 64px даёт 9x12).
            if cols < expected_cols or rows < expected_rows:
                raise OzfError("BAD_INDEX",
                               f"сетка тайлов {cols}x{rows} меньше, чем требует {width}x{height}")
            raw_palette = self._read(PALETTE_ENTRIES * 4)
            palette = [(raw_palette[i * 4 + 2], raw_palette[i * 4 + 1], raw_palette[i * 4])
                       for i in range(PALETTE_ENTRIES)]
            offsets_pos = f.tell()
            self.levels.append(Ozf2Level(index, off, width, height, cols, rows,
                                         palette, offsets_pos))
            f.seek(offsets_pos + (cols * rows + 1) * 4)

        self.header_end = f.tell()

    # ---------- тайлы ----------
    def _tile_range(self, level, tx, ty):
        if not (0 <= tx < level.cols and 0 <= ty < level.rows):
            raise OzfError("TILE_OUT_OF_RANGE",
                           f"тайл ({tx},{ty}) вне сетки {level.cols}x{level.rows}")
        index = ty * level.cols + tx
        pos = level.offsets_pos + index * 4
        self._f.seek(pos)
        start = self._u32()
        end = self._u32()
        if not (start < end <= self.size):
            raise OzfError("BAD_TILE_OFFSET",
                           f"смещения тайла {start}..{end} вне файла {self.size}")
        return start, end

    def tile_indexed(self, level_index, tx, ty):
        """Возвращает 4096 индексированных пикселей (64x64, строки сверху вниз)."""
        if not (0 <= level_index < len(self.levels)):
            raise OzfError("LEVEL_OUT_OF_RANGE", f"уровень {level_index} отсутствует")
        level = self.levels[level_index]
        start, end = self._tile_range(level, tx, ty)
        self._f.seek(start)
        compressed = self._read(end - start)
        try:
            inflated = zlib.decompress(compressed)
        except zlib.error as exc:
            raise OzfError("DECOMPRESS", f"zlib: {exc}") from exc
        if len(inflated) != TILE_BYTES:
            raise OzfError("TILE_SIZE",
                           f"после распаковки {len(inflated)} байт, ожидалось {TILE_BYTES}")
        return bytes(inflated)

    def tile_rgb(self, level_index, tx, ty):
        """Возвращает (width, height, RGB bytes) с правильной ориентацией строк."""
        level = self.levels[level_index]
        indexed = self.tile_indexed(level_index, tx, ty)
        palette = level.palette
        out = bytearray(TILE_W * TILE_H * 3)
        for row in range(TILE_H):
            src_row = TILE_H - 1 - row          # в файле строки снизу вверх
            src_base = src_row * TILE_W
            dst_base = row * TILE_W * 3
            for col in range(TILE_W):
                r, g, b = palette[indexed[src_base + col]]
                d = dst_base + col * 3
                out[d] = r
                out[d + 1] = g
                out[d + 2] = b
        return TILE_W, TILE_H, bytes(out)

    def info(self):
        return {
            "path": self.path,
            "size": self.size,
            "width": self.width,
            "height": self.height,
            "zoom_levels": self.zoom_level_count,
            "zoom_table_offset": self.zoom_table_offset,
            "levels": [
                {
                    "index": lv.index,
                    "width": lv.width,
                    "height": lv.height,
                    "cols": lv.cols,
                    "rows": lv.rows,
                    "tiles": lv.tile_count,
                    "offset": lv.offset,
                }
                for lv in self.levels
            ],
        }

    def close(self):
        self._f.close()

    def __enter__(self):
        return self

    def __exit__(self, *exc):
        self.close()
