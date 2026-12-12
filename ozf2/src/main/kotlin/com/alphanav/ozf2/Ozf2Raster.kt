package com.alphanav.ozf2

import java.io.Closeable
import java.io.File
import java.io.RandomAccessFile
import java.util.zip.DataFormatException
import java.util.zip.Inflater

/** Ошибка формата или данных OZF2. code — машинный код (для логов и тестов). */
class Ozf2Exception(val code: String, message: String) : Exception("$code: $message")

/** Описание одного уровня масштабирования. */
data class Ozf2LevelInfo(
    val index: Int,
    val offset: Long,
    val width: Int,
    val height: Int,
    val cols: Int,
    val rows: Int
) {
    val tileCount: Int get() = cols * rows
}

/** Декодированный тайл 64x64 в RGB (3 байта на пиксель, строки сверху вниз). */
class Ozf2Tile(val width: Int, val height: Int, val rgb: ByteArray)

/**
 * Декодер OZF2 (только чтение, без шифрования OZFX3).
 *
 * Реализация по опубликованному описанию формата и поведению открытых
 * декодеров (GDAL OZI, Rust crate ozf2, Androzic). Файл не читается
 * целиком: из него берутся заголовок, таблица уровней и два смещения
 * нужного тайла.
 */
class Ozf2Raster private constructor(
    private val raf: RandomAccessFile,
    val fileSize: Long,
    val width: Int,
    val height: Int,
    val zoomLevelCount: Int,
    val zoomTableOffset: Long,
    private val levels: List<Ozf2LevelInfo>,
    private val palettes: List<IntArray>,
    private val offsetsPositions: LongArray
) : Closeable {

    fun levels(): List<Ozf2LevelInfo> = levels

    fun level(index: Int): Ozf2LevelInfo {
        if (index < 0 || index >= levels.size) {
            throw Ozf2Exception("LEVEL_OUT_OF_RANGE", "уровень $index отсутствует (всего ${levels.size})")
        }
        return levels[index]
    }

    /** Декодирует тайл (tx, ty) выбранного уровня. */
    fun decodeTile(levelIndex: Int, tx: Int, ty: Int): Ozf2Tile {
        val level = level(levelIndex)
        if (tx < 0 || ty < 0 || tx >= level.cols || ty >= level.rows) {
            throw Ozf2Exception(
                "TILE_OUT_OF_RANGE",
                "тайл ($tx,$ty) вне сетки ${level.cols}x${level.rows}"
            )
        }
        val index = ty * level.cols + tx
        val startEnd = readTileOffsets(offsetsPositions[levelIndex], index)
        val start = startEnd[0]
        val end = startEnd[1]
        if (start < 0 || end <= start || end > fileSize) {
            throw Ozf2Exception("BAD_TILE_OFFSET", "смещения тайла $start..$end вне файла $fileSize")
        }
        val compressedSize = (end - start).toInt()
        if (compressedSize <= 0 || compressedSize > MAX_TILE_COMPRESSED_BYTES) {
            throw Ozf2Exception("BAD_TILE_OFFSET", "недопустимый размер сжатого тайла $compressedSize")
        }

        val compressed = ByteArray(compressedSize)
        synchronized(raf) {
            raf.seek(start)
            raf.readFully(compressed)
        }

        val indexed = inflate(compressed)
        if (indexed.size != TILE_W * TILE_H) {
            throw Ozf2Exception(
                "TILE_SIZE",
                "после распаковки ${indexed.size} байт, ожидалось ${TILE_W * TILE_H}"
            )
        }

        val palette = palettes[levelIndex]
        val rgb = ByteArray(TILE_W * TILE_H * 3)
        for (row in 0 until TILE_H) {
            val srcRow = TILE_H - 1 - row          // в файле строки снизу вверх
            val srcBase = srcRow * TILE_W
            val dstBase = row * TILE_W * 3
            for (col in 0 until TILE_W) {
                val color = palette[indexed[srcBase + col].toInt() and 0xFF]
                val d = dstBase + col * 3
                rgb[d] = ((color shr 16) and 0xFF).toByte()
                rgb[d + 1] = ((color shr 8) and 0xFF).toByte()
                rgb[d + 2] = (color and 0xFF).toByte()
            }
        }
        return Ozf2Tile(TILE_W, TILE_H, rgb)
    }

    private fun readTileOffsets(offsetsPosition: Long, tileIndex: Int): LongArray {
        val buf = ByteArray(8)
        synchronized(raf) {
            raf.seek(offsetsPosition + tileIndex * 4L)
            raf.readFully(buf)
        }
        return longArrayOf(readU32(buf, 0), readU32(buf, 4))
    }

    private fun inflate(compressed: ByteArray): ByteArray {
        val inflater = Inflater()
        try {
            inflater.setInput(compressed)
            val out = ByteArray(TILE_W * TILE_H)
            var total = 0
            while (total < out.size) {
                val n = inflater.inflate(out, total, out.size - total)
                if (n == 0) {
                    if (inflater.finished() || inflater.needsInput() || inflater.needsDictionary()) break
                }
                total += n
            }
            if (!inflater.finished()) {
                throw Ozf2Exception("DECOMPRESS", "zlib-поток не завершён")
            }
            return if (total == out.size) out else out.copyOf(total)
        } catch (e: DataFormatException) {
            throw Ozf2Exception("DECOMPRESS", "zlib: ${e.message}")
        } finally {
            inflater.end()
        }
    }

    override fun close() {
        runCatching { raf.close() }
    }

    companion object {
        private const val TILE_W = 64
        private const val TILE_H = 64
        private const val MAX_TILE_COMPRESSED_BYTES = 1024 * 1024
        private val MAGIC = byteArrayOf(
            0x78, 0x77, 0x00, 0x00, 0x00, 0x00, 0x40, 0x00,
            0x01.toByte(), 0x00, 0x36, 0x04, 0x00, 0x00
        )
        private val OZFX3_PREFIX = byteArrayOf(0x80.toByte(), 0x77)
        private const val SEPARATOR = 0x77777777L

        fun open(file: File): Ozf2Raster {
            val raf = RandomAccessFile(file, "r")
            try {
                return parse(raf, file.length())
            } catch (e: Throwable) {
                runCatching { raf.close() }
                throw e
            }
        }

        private fun parse(raf: RandomAccessFile, size: Long): Ozf2Raster {
            if (size < 64) throw Ozf2Exception("TRUNCATED", "файл слишком мал: $size байт")

            val prefix = ByteArray(14)
            raf.seek(0)
            raf.readFully(prefix)
            if (prefix[0] == OZFX3_PREFIX[0] && prefix[1] == OZFX3_PREFIX[1]) {
                throw Ozf2Exception("OZFX3", "OZFX3 (шифрованные тайлы) не поддерживается")
            }
            if (!prefix.contentEquals(MAGIC)) {
                val hex = prefix.joinToString(" ") { "%02X".format(it.toInt() and 0xFF) }
                throw Ozf2Exception("BAD_SIGNATURE", "не OZF2: $hex")
            }

            val body = ByteArray(40)
            raf.readFully(body)
            val headerSize = readU32(body, 0)
            val width = readU32(body, 4)
            val height = readU32(body, 8)
            val depth = readU16(body, 12)
            val bpp = readU16(body, 14)

            if (headerSize != 40L) throw Ozf2Exception("BAD_HEADER", "размер вторичного заголовка $headerSize")
            if (width <= 0 || height <= 0) throw Ozf2Exception("BAD_HEADER", "нулевые размеры")
            if (depth != 1) throw Ozf2Exception("UNSUPPORTED", "depth=$depth")
            if (bpp != 8) throw Ozf2Exception("UNSUPPORTED", "bits_per_pixel=$bpp")

            if (readU32At(raf) != SEPARATOR) throw Ozf2Exception("BAD_HEADER", "нет разделителя")

            val zoomLevelCount = readU16At(raf)
            if (zoomLevelCount <= 0) throw Ozf2Exception("BAD_HEADER", "нулевое число уровней")

            raf.seek(raf.filePointer + zoomLevelCount * 4L)
            if (readU32At(raf) != SEPARATOR) {
                readU32At(raf)
                if (readU32At(raf) != SEPARATOR) {
                    throw Ozf2Exception("BAD_HEADER", "нет разделителя таблицы уровней")
                }
            }

            raf.seek(size - 4)
            val zoomTableOffset = readU32At(raf)
            if (zoomTableOffset >= size) {
                throw Ozf2Exception("BAD_INDEX", "смещение таблицы уровней $zoomTableOffset вне файла")
            }

            raf.seek(zoomTableOffset)
            val offsets = LongArray(zoomLevelCount)
            for (i in 0 until zoomLevelCount) offsets[i] = readU32At(raf)
            for (off in offsets) {
                if (off >= size) throw Ozf2Exception("BAD_INDEX", "смещение уровня $off вне файла")
            }

            val levels = ArrayList<Ozf2LevelInfo>(zoomLevelCount)
            val palettes = ArrayList<IntArray>(zoomLevelCount)
            val offsetsPositions = LongArray(zoomLevelCount)

            for (i in 0 until zoomLevelCount) {
                raf.seek(offsets[i])
                val lw = readU32At(raf).toInt()
                val lh = readU32At(raf).toInt()
                val cols = readU16At(raf).toInt()
                val rows = readU16At(raf).toInt()

                if (i == 0 && (lw != width.toInt() || lh != height.toInt())) {
                    throw Ozf2Exception("BAD_INDEX", "базовый уровень ${lw}x$lh не совпадает с заголовком")
                }
                val expectCols = (lw + TILE_W - 1) / TILE_W
                val expectRows = (lh + TILE_H - 1) / TILE_H
                // Сетка может быть на тайл больше: уменьшенные уровни округляются
                // от исходного размера (например, 560x704 при 64px даёт 9x12).
                if (cols < expectCols || rows < expectRows) {
                    throw Ozf2Exception("BAD_INDEX", "сетка ${cols}x$rows меньше, чем требует ${lw}x$lh")
                }

                val paletteBytes = ByteArray(256 * 4)
                raf.readFully(paletteBytes)
                val palette = IntArray(256) { idx ->
                    val b = paletteBytes[idx * 4].toInt() and 0xFF
                    val g = paletteBytes[idx * 4 + 1].toInt() and 0xFF
                    val r = paletteBytes[idx * 4 + 2].toInt() and 0xFF
                    (0xFF shl 24) or (r shl 16) or (g shl 8) or b
                }
                val offsetsPosition = raf.filePointer
                levels.add(Ozf2LevelInfo(i, offsets[i], lw, lh, cols, rows))
                palettes.add(palette)
                offsetsPositions[i] = offsetsPosition
                raf.seek(offsetsPosition + (cols * rows + 1) * 4L)
            }

            return Ozf2Raster(
                raf, size, width.toInt(), height.toInt(),
                zoomLevelCount, zoomTableOffset, levels, palettes, offsetsPositions
            )
        }

        private fun readU32(bytes: ByteArray, at: Int): Long =
            (bytes[at].toLong() and 0xFF) or
                ((bytes[at + 1].toLong() and 0xFF) shl 8) or
                ((bytes[at + 2].toLong() and 0xFF) shl 16) or
                ((bytes[at + 3].toLong() and 0xFF) shl 24)

        private fun readU16(bytes: ByteArray, at: Int): Int =
            (bytes[at].toInt() and 0xFF) or ((bytes[at + 1].toInt() and 0xFF) shl 8)

        private fun readU32At(raf: RandomAccessFile): Long {
            val b = ByteArray(4)
            raf.readFully(b)
            return readU32(b, 0)
        }

        private fun readU16At(raf: RandomAccessFile): Int {
            val b = ByteArray(2)
            raf.readFully(b)
            return readU16(b, 0)
        }
    }
}
