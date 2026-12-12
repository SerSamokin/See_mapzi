package com.alphanav.mapcore

import kotlin.math.*

/** Семипараметрическое преобразование Гельмерта (позиционный вектор). */
data class Helmert(
    val dx: Double, val dy: Double, val dz: Double,
    val rxSec: Double, val rySec: Double, val rzSec: Double,
    val dsPpm: Double
)

/**
 * Датум карты. Преобразование идёт через ECEF: геодезические координаты
 * в датуме карты <-> WGS84.
 */
class Datum(
    val name: String,
    val ellipsoid: Ellipsoid,
    private val toWgs84: Helmert?
) {
    private val arcSec = PI / 180.0 / 3600.0

    fun mapToWgs84(latDeg: Double, lonDeg: Double): GeoPoint {
        if (toWgs84 == null) return GeoPoint(latDeg, lonDeg)
        val p = geodeticToEcef(latDeg, lonDeg, ellipsoid)
        val s = 1.0 + toWgs84.dsPpm * 1e-6
        val rx = toWgs84.rxSec * arcSec
        val ry = toWgs84.rySec * arcSec
        val rz = toWgs84.rzSec * arcSec
        val x = toWgs84.dx + s * (p[0] - rz * p[1] + ry * p[2])
        val y = toWgs84.dy + s * (rz * p[0] + p[1] - rx * p[2])
        val z = toWgs84.dz + s * (-ry * p[0] + rx * p[1] + p[2])
        val ll = ecefToGeodetic(x, y, z, Ellipsoids.WGS84)
        return GeoPoint(ll[0], ll[1])
    }

    fun wgs84ToMap(latDeg: Double, lonDeg: Double): GeoPoint {
        if (toWgs84 == null) return GeoPoint(latDeg, lonDeg)
        val p = geodeticToEcef(latDeg, lonDeg, Ellipsoids.WGS84)
        val s = 1.0 + toWgs84.dsPpm * 1e-6
        val rx = toWgs84.rxSec * arcSec
        val ry = toWgs84.rySec * arcSec
        val rz = toWgs84.rzSec * arcSec
        // обратное преобразование: X1 = R^-1 (X2 - T) / s
        val x2 = p[0] - toWgs84.dx
        val y2 = p[1] - toWgs84.dy
        val z2 = p[2] - toWgs84.dz
        val x = (x2 + rz * y2 - ry * z2) / s
        val y = (-rz * x2 + y2 + rx * z2) / s
        val z = (ry * x2 - rx * y2 + z2) / s
        val ll = ecefToGeodetic(x, y, z, ellipsoid)
        return GeoPoint(ll[0], ll[1])
    }

    companion object {
        /** Пулково-1942 (SK-42) -> WGS84, параметры EPSG:1267 (7 параметров). */
        val PULKOVO_1942 = Datum(
            "Pulkovo 1942",
            Ellipsoids.KRASSOVSKY,
            Helmert(23.92, -141.27, -80.9, 0.0, -0.35, -0.82, -0.12)
        )
        val WGS84 = Datum("WGS 84", Ellipsoids.WGS84, null)

        fun byName(raw: String): Datum {
            val n = raw.lowercase().replace("_", " ")
            return when {
                n.contains("pulkovo") || n.contains("sk-42") || n.contains("sk42") ||
                    n.contains("krasovsky") || n.contains("krassovsky") -> PULKOVO_1942
                else -> WGS84
            }
        }

        private fun geodeticToEcef(latDeg: Double, lonDeg: Double, e: Ellipsoid): DoubleArray {
            val lat = Math.toRadians(latDeg)
            val lon = Math.toRadians(lonDeg)
            val sinLat = sin(lat)
            val cosLat = cos(lat)
            val n = e.a / sqrt(1.0 - e.e2 * sinLat * sinLat)
            return doubleArrayOf(
                n * cosLat * cos(lon),
                n * cosLat * sin(lon),
                n * (1.0 - e.e2) * sinLat
            )
        }

        private fun ecefToGeodetic(x: Double, y: Double, z: Double, e: Ellipsoid): DoubleArray {
            val lon = atan2(y, x)
            val p = sqrt(x * x + y * y)
            var lat = atan2(z, p * (1.0 - e.e2))
            var h = 0.0
            for (i in 0 until 8) {
                val sinLat = sin(lat)
                val n = e.a / sqrt(1.0 - e.e2 * sinLat * sinLat)
                h = p / cos(lat) - n
                val next = atan2(z, p * (1.0 - e.e2 * n / (n + h)))
                if (abs(next - lat) < 1e-13) { lat = next; break }
                lat = next
            }
            return doubleArrayOf(Math.toDegrees(lat), Math.toDegrees(lon))
        }
    }
}
