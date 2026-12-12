package com.alphanav.mapcore

import java.util.Locale

/** Калибровочная точка .map: пиксель изображения <-> координата в датуме карты. */
data class OziCalibrationPoint(
    val pixelX: Double,
    val pixelY: Double,
    val lat: Double,
    val lon: Double
)

/** Разобранное содержимое .map (OziExplorer Map File). */
data class OziMapInfo(
    val version: String = "",
    val imageFileName: String? = null,
    val width: Int = 0,
    val height: Int = 0,
    val projectionName: String = "",
    val projectionSetup: List<Double?> = emptyList(),
    val datumName: String = "",
    val mmPerPixel: Double? = null,
    val calibrationPoints: List<OziCalibrationPoint> = emptyList()
) {
    val hasCalibration: Boolean get() = calibrationPoints.size >= 2
}

/**
 * Парсер .map. Поддерживает оба формата координат в строках PointNN:
 * десятичные градусы и градусы/минуты/секунды с полушарием.
 * Часть карт в windows-1251 — кодировку декодирует вызывающий код.
 */
object OziMapParser {

    private val imageExt = Regex(""".*\.(jpe?g|png|bmp|gif|tiff?|ecw|ozf2|ozfx3|ozf4)$""", RegexOption.IGNORE_CASE)

    fun parse(text: String): OziMapInfo {
        var version = ""
        var imageName: String? = null
        var width = 0
        var height = 0
        var projection = ""
        var setup: List<Double?> = emptyList()
        var datum = ""
        var mm: Double? = null
        val points = mutableListOf<OziCalibrationPoint>()

        val lines = text.lineSequence().map { it.trim() }.filter { it.isNotEmpty() }.toList()

        for (line in lines) {
            val comma = line.indexOf(',')
            val key = (if (comma >= 0) line.substring(0, comma) else line).trim()
            val rest = if (comma >= 0) line.substring(comma + 1) else ""
            val lower = key.lowercase(Locale.ROOT)

            when {
                lower.startsWith("oziexplorer map data file") -> {
                    version = line.substringAfter("Version", "").trim()
                }
                imageExt.matches(line) && comma < 0 -> {
                    imageName = line.substringAfterLast('/').substringAfterLast('\\')
                }
                lower == "iwh" || lower.startsWith("map image width/height") -> {
                    val v = rest.split(',').mapNotNull { it.trim().toDoubleOrNull() }
                    if (v.size >= 2) {
                        width = v[0].toInt()
                        height = v[1].toInt()
                    }
                }
                lower.startsWith("map projection") -> projection = rest.trim()
                lower.startsWith("projection setup") -> {
                    setup = rest.split(',').map { it.trim().toDoubleOrNull() }
                }
                lower == "datum" || lower.endsWith(" datum") -> datum = rest.trim()
                lower == "mmpll" -> {
                    mm = rest.split(',').mapNotNull { it.trim().toDoubleOrNull() }.firstOrNull()
                }
                lower.startsWith("point") && key.length <= 7 -> {
                    parsePoint(line)?.let { points.add(it) }
                }
            }
        }

        return OziMapInfo(
            version = version,
            imageFileName = imageName,
            width = width,
            height = height,
            projectionName = projection,
            projectionSetup = setup,
            datumName = datum,
            mmPerPixel = mm,
            calibrationPoints = points
        )
    }

    private fun parsePoint(line: String): OziCalibrationPoint? {
        val t = line.split(',')
            .map { it.trim() }
            .filter { it.isNotEmpty() && !it.equals("in", ignoreCase = true) }
        if (t.size < 4) return null

        var idx: Int
        val px: Double
        val py: Double
        if (t[1].equals("xy", ignoreCase = true)) {
            px = t.getOrNull(2)?.toDoubleOrNull() ?: return null
            py = t.getOrNull(3)?.toDoubleOrNull() ?: return null
            idx = 4
        } else {
            px = t[1].toDoubleOrNull() ?: return null
            py = t[2].toDoubleOrNull() ?: return null
            idx = 3
        }

        val lat = readAngle(t, idx) ?: return null
        val lon = readAngle(t, lat.second) ?: return null
        return OziCalibrationPoint(px, py, lat.first, lon.first)
    }

    /** Читает угол: "deg,[d[,m[,s]],H]" либо десятичные градусы. Возвращает значение и позицию после него. */
    private fun readAngle(t: List<String>, start: Int): Pair<Double, Int>? {
        var i = start
        if (i >= t.size) return null

        if (t[i].equals("deg", ignoreCase = true)) {
            i++
            val nums = mutableListOf<Double>()
            while (i < t.size && nums.size < 3) {
                val v = t[i].toDoubleOrNull() ?: break
                nums.add(v)
                i++
            }
            if (nums.isEmpty()) return null
            var sign = 1.0
            val hemi = t.getOrNull(i)
            if (hemi != null) {
                when (hemi.uppercase(Locale.ROOT)) {
                    "S", "W" -> { sign = -1.0; i++ }
                    "N", "E" -> i++
                }
            }
            val deg = nums[0] +
                (nums.getOrNull(1) ?: 0.0) / 60.0 +
                (nums.getOrNull(2) ?: 0.0) / 3600.0
            return Pair(sign * deg, i)
        }

        val v = t[i].toDoubleOrNull() ?: return null
        return Pair(v, i + 1)
    }
}
