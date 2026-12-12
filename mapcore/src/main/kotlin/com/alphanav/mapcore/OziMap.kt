package com.alphanav.mapcore

import com.alphanav.mapcore.projection.Projection
import com.alphanav.mapcore.projection.Projections

/**
 * MapCore: карта OziExplorer = растровое изображение + .map.
 * Отвечает за привязку и преобразования WGS84 <-> пиксель изображения.
 * Отображение (Android Bitmap) — в MapImage, UI — в модуле app.
 */
class OziMap(val info: OziMapInfo) {

    val datum: Datum = Datum.byName(info.datumName)

    private val avgLat: Double
    private val avgLon: Double

    init {
        require(info.width > 0 && info.height > 0) { "В .map не указан размер изображения (IWH)" }
        require(info.calibrationPoints.size >= 2) {
            "В .map найдено ${info.calibrationPoints.size} калибровочных точек, нужно минимум 2"
        }
        avgLat = info.calibrationPoints.map { it.lat }.average()
        avgLon = info.calibrationPoints.map { it.lon }.average()
    }

    val projection: Projection = Projections.byName(
        info.projectionName,
        info.projectionSetup,
        datum.ellipsoid,
        avgLat,
        avgLon
    )

    /** Остатки калибровки в пикселях: мера того, насколько модель соответствует карте. */
    val mapper: PixelMapper = PixelMapper.build(info.calibrationPoints) { lat, lon ->
        projection.forward(lat, lon)
    }

    val calibrationRmsPx: Double get() = mapper.rmsResidualPx

    val width: Int get() = info.width
    val height: Int get() = info.height

    /** WGS84 -> пиксель изображения (x, y). */
    fun wgs84ToPixel(point: GeoPoint): DoubleArray {
        val m = datum.wgs84ToMap(point.lat, point.lon)
        val xy = projection.forward(m.lat, m.lon)
        return mapper.projectedToPixel(xy[0], xy[1])
    }

    /** Пиксель изображения -> WGS84. */
    fun pixelToWgs84(px: Double, py: Double): GeoPoint {
        val xy = mapper.pixelToProjected(px, py)
        val ll = projection.inverse(xy[0], xy[1])
        return datum.mapToWgs84(ll[0], ll[1])
    }

    /** Углы изображения в WGS84: TL, TR, BR, BL. */
    fun cornersWgs84(): List<GeoPoint> = listOf(
        pixelToWgs84(0.0, 0.0),
        pixelToWgs84(width.toDouble(), 0.0),
        pixelToWgs84(width.toDouble(), height.toDouble()),
        pixelToWgs84(0.0, height.toDouble())
    )

    /** Метров на пиксель по долготе (для масштабной линейки и радиуса точности GPS). */
    fun metersPerPixel(): Double {
        val a = pixelToWgs84(width / 2.0, height / 2.0)
        val b = pixelToWgs84(width / 2.0 + 1.0, height / 2.0)
        return com.alphanav.mapcore.Geodesy.distanceMeters(a, b)
    }

    fun describe(): String = buildString {
        append("Карта ${info.imageFileName ?: "?"} ${width}x$height\n")
        append("Проекция: ${projection.name}, датум: ${datum.name}\n")
        append("Точек калибровки: ${info.calibrationPoints.size}, ")
        append("остаток: ${"%.2f".format(calibrationRmsPx)} px, ")
        append("масштаб: ${"%.2f".format(metersPerPixel())} м/пиксель")
    }
}
