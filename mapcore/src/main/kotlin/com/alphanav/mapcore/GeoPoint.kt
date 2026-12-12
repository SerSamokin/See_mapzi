package com.alphanav.mapcore

/** Географическая точка в WGS84, градусы. */
data class GeoPoint(val lat: Double, val lon: Double) {
    val isValid: Boolean
        get() = lat.isFinite() && lon.isFinite() && lat in -90.0..90.0 && lon in -180.0..180.0
}
