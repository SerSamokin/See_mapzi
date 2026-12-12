package com.alphanav.mapcore.projection

import com.alphanav.mapcore.Ellipsoid
import com.alphanav.mapcore.Ellipsoids

object Projections {
    /**
     * Выбор проекции по строке .map.
     * Для Transverse Mercator параметры берутся из Projection Setup (если разобраны),
     * иначе — эвристика по калибровочным точкам; качество всегда видно по rms residual.
     */
    fun byName(
        raw: String,
        setup: List<Double?>,
        ellipsoid: Ellipsoid = Ellipsoids.WGS84,
        fallbackLat: Double = 0.0,
        fallbackLon: Double = 0.0
    ): Projection {
        val n = raw.lowercase()
        return when {
            n.contains("transverse") || n.contains("utm") || n.contains("gauss") -> {
                val lat0 = setup.getOrNull(2) ?: setup.getOrNull(0) ?: fallbackLat
                val lon0 = setup.getOrNull(3) ?: setup.getOrNull(1) ?: fallbackLon
                val k0 = setup.getOrNull(4)?.takeIf { it in 0.5..1.5 } ?: 1.0
                val fe = setup.getOrNull(5) ?: 0.0
                val fn = setup.getOrNull(6) ?: 0.0
                TransverseMercatorProjection(lat0, lon0, k0, fe, fn, ellipsoid)
            }
            n.contains("mercator") -> MercatorProjection(ellipsoid.a)
            else -> LatLonProjection()
        }
    }
}
