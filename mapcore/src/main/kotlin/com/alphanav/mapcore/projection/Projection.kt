package com.alphanav.mapcore.projection

import com.alphanav.mapcore.Ellipsoid
import com.alphanav.mapcore.Ellipsoids
import kotlin.math.*

/** Картографическая проекция: градусы (датум карты) <-> плоскость (метры или градусы). */
interface Projection {
    val name: String
    fun forward(latDeg: Double, lonDeg: Double): DoubleArray
    fun inverse(x: Double, y: Double): DoubleArray
}

/** Широта/долгота: плоскость совпадает с градусами. */
class LatLonProjection : Projection {
    override val name = "Latitude/Longitude"
    override fun forward(latDeg: Double, lonDeg: Double) = doubleArrayOf(lonDeg, latDeg)
    override fun inverse(x: Double, y: Double) = doubleArrayOf(y, x)
}

/** Сферический Меркатор (как в OziExplorer для проекции "Mercator"). */
class MercatorProjection(
    private val radius: Double = Ellipsoids.WGS84.a
) : Projection {
    override val name = "Mercator"

    override fun forward(latDeg: Double, lonDeg: Double): DoubleArray {
        val lat = Math.toRadians(latDeg.coerceIn(-85.0, 85.0))
        val x = radius * Math.toRadians(lonDeg)
        val y = radius * ln(tan(PI / 4.0 + lat / 2.0))
        return doubleArrayOf(x, y)
    }

    override fun inverse(x: Double, y: Double): DoubleArray {
        val lon = Math.toDegrees(x / radius)
        val lat = Math.toDegrees(2.0 * atan(exp(y / radius)) - PI / 2.0)
        return doubleArrayOf(lat, lon)
    }
}

/**
 * Поперечная Меркатора / UTM (формулы Снайдера).
 * Параметры берутся из .map, при их отсутствии — эвристика,
 * качество затем проверяется по остаткам калибровки (rmsResidualPx).
 */
class TransverseMercatorProjection(
    private val lat0Deg: Double,
    private val lon0Deg: Double,
    private val k0: Double,
    private val falseEasting: Double,
    private val falseNorthing: Double,
    private val ellipsoid: Ellipsoid = Ellipsoids.WGS84
) : Projection {
    override val name = "Transverse Mercator"

    private val e2 = ellipsoid.e2
    private val ep2 = e2 / (1.0 - e2)
    private val e4 = e2 * e2
    private val e6 = e4 * e2

    private fun m(latRad: Double): Double {
        val a = ellipsoid.a
        return a * (
            (1 - e2 / 4 - 3 * e4 / 64 - 5 * e6 / 256) * latRad -
                (3 * e2 / 8 + 3 * e4 / 32 + 45 * e6 / 1024) * sin(2 * latRad) +
                (15 * e4 / 256 + 45 * e6 / 1024) * sin(4 * latRad) -
                (35 * e6 / 3072) * sin(6 * latRad)
        )
    }

    override fun forward(latDeg: Double, lonDeg: Double): DoubleArray {
        val lat = Math.toRadians(latDeg)
        val lon = Math.toRadians(lonDeg)
        val lon0 = Math.toRadians(lon0Deg)
        val lat0 = Math.toRadians(lat0Deg)
        val sinLat = sin(lat)
        val cosLat = cos(lat)
        val tanLat = tan(lat)
        val n = ellipsoid.a / sqrt(1 - e2 * sinLat * sinLat)
        val t = tanLat * tanLat
        val c = ep2 * cosLat * cosLat
        val a = cosLat * (lon - lon0)
        val mVal = m(lat)
        val m0 = m(lat0)

        val x = k0 * n * (
            a + (1 - t + c) * a.pow(3) / 6 +
                (5 - 18 * t + t * t + 72 * c - 58 * ep2) * a.pow(5) / 120
            ) + falseEasting
        val y = k0 * (
            mVal - m0 + n * tanLat * (
                a * a / 2 + (5 - t + 9 * c + 4 * c * c) * a.pow(4) / 24 +
                    (61 - 58 * t + t * t + 600 * c - 330 * ep2) * a.pow(6) / 720
                )
            ) + falseNorthing
        return doubleArrayOf(x, y)
    }

    override fun inverse(x: Double, y: Double): DoubleArray {
        val m0 = m(Math.toRadians(lat0Deg))
        val mVal = m0 + (y - falseNorthing) / k0
        val mu = mVal / (ellipsoid.a * (1 - e2 / 4 - 3 * e4 / 64 - 5 * e6 / 256))
        val e1 = (1 - sqrt(1 - e2)) / (1 + sqrt(1 - e2))
        val j1 = 3 * e1 / 2 - 27 * e1.pow(3) / 32
        val j2 = 21 * e1 * e1 / 16 - 55 * e1.pow(4) / 32
        val j3 = 151 * e1.pow(3) / 96
        val j4 = 1097 * e1.pow(4) / 512
        val fp = mu + j1 * sin(2 * mu) + j2 * sin(4 * mu) + j3 * sin(6 * mu) + j4 * sin(8 * mu)

        val sinFp = sin(fp)
        val cosFp = cos(fp)
        val tanFp = tan(fp)
        val c1 = ep2 * cosFp * cosFp
        val t1 = tanFp * tanFp
        val n1 = ellipsoid.a / sqrt(1 - e2 * sinFp * sinFp)
        val r1 = ellipsoid.a * (1 - e2) / (1 - e2 * sinFp * sinFp).pow(1.5)
        val d = (x - falseEasting) / (n1 * k0)

        val lat = fp - (n1 * tanFp / r1) * (
            d * d / 2 - (5 + 3 * t1 + 10 * c1 - 4 * c1 * c1 - 9 * ep2) * d.pow(4) / 24 +
                (61 + 90 * t1 + 298 * c1 + 45 * t1 * t1 - 252 * ep2 - 3 * c1 * c1) * d.pow(6) / 720
            )
        val lon = Math.toRadians(lon0Deg) + (
            d - (1 + 2 * t1 + c1) * d.pow(3) / 6 +
                (5 - 2 * c1 + 28 * t1 - 3 * c1 * c1 + 8 * ep2 + 24 * t1 * t1) * d.pow(5) / 120
            ) / cosFp
        return doubleArrayOf(Math.toDegrees(lat), Math.toDegrees(lon))
    }
}
