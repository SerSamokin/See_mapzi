package com.alphanav.mapcore

/** Референц-эллипсоид. */
class Ellipsoid(val name: String, val a: Double, val invF: Double) {
    val f: Double = 1.0 / invF
    val e2: Double = f * (2.0 - f)
    val b: Double = a * (1.0 - f)
    override fun toString(): String = name
}

object Ellipsoids {
    val WGS84 = Ellipsoid("WGS 84", 6378137.0, 298.257223563)
    val KRASSOVSKY = Ellipsoid("Krassovsky 1940", 6378245.0, 298.3)
}
