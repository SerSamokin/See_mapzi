package com.alphanav.mapcore

import com.alphanav.mapcore.projection.MercatorProjection
import com.alphanav.mapcore.projection.TransverseMercatorProjection
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.math.abs

class OziMapTest {

    private val latLonMap = """
        OziExplorer Map Data File Version 2.2
        testmap.png
        1 ,Map Code,
        WGS 84,Latitude,Longitude
         1.000000,1.000000
        IWH,2000,1500
        Map Projection,Latitude/Longitude
        Projection Setup,,,,,,,,,,
        Map Datum,WGS 84
        MMPLL,1,0.0001000,0.0001000

        Point01,xy,    0,    0,in, deg,   54, 40.0000, N, deg,  36, 10.0000, E
        Point02,xy, 2000,    0,in, deg,   54, 40.0000, N, deg,  36, 20.0000, E
        Point03,xy, 2000, 1500,in, deg,   54, 35.0000, N, deg,  36, 20.0000, E
        Point04,xy,    0, 1500,in, deg,   54, 35.0000, N, deg,  36, 10.0000, E
    """.trimIndent()

    @Test
    fun parsesHeaderAndCalibration() {
        val info = OziMapParser.parse(latLonMap)
        assertEquals(2000, info.width)
        assertEquals(1500, info.height)
        assertEquals("WGS 84", info.datumName)
        assertTrue(info.projectionName.contains("Latitude", ignoreCase = true))
        assertNotNull(info.imageFileName)
        assertEquals("testmap.png", info.imageFileName)
        assertEquals(4, info.calibrationPoints.size)
    }

    @Test
    fun parsesDegreesMinutesSeconds() {
        val info = OziMapParser.parse(latLonMap)
        val p = info.calibrationPoints.first()
        // 54°40' N
        assertEquals(54.0 + 40.0 / 60.0, p.lat, 1e-9)
        // 36°10' E
        assertEquals(36.0 + 10.0 / 60.0, p.lon, 1e-9)
    }

    @Test
    fun wgs84ToPixelMatchesCalibrationPoints() {
        val map = OziMap(OziMapParser.parse(latLonMap))
        assertTrue("остаток калибровки ${map.calibrationRmsPx} px", map.calibrationRmsPx < 0.5)

        val topLeft = map.info.calibrationPoints[0]
        val px = map.wgs84ToPixel(GeoPoint(topLeft.lat, topLeft.lon))
        assertEquals(0.0, px[0], 0.5)
        assertEquals(0.0, px[1], 0.5)

        val bottomRight = map.info.calibrationPoints[2]
        val px2 = map.wgs84ToPixel(GeoPoint(bottomRight.lat, bottomRight.lon))
        assertEquals(2000.0, px2[0], 0.5)
        assertEquals(1500.0, px2[1], 0.5)
    }

    @Test
    fun centerPixelIsHalfSize() {
        val map = OziMap(OziMapParser.parse(latLonMap))
        val px = map.wgs84ToPixel(GeoPoint(54.625, 36.25)) // ровно центр рамки
        assertEquals(1000.0, px[0], 1.0)
        assertEquals(750.0, px[1], 1.0)
    }

    @Test
    fun pixelToWgs84RoundTrip() {
        val map = OziMap(OziMapParser.parse(latLonMap))
        listOf(GeoPoint(54.597256, 36.263763), GeoPoint(54.60, 36.22), GeoPoint(54.64, 36.30)).forEach { p ->
            val px = map.wgs84ToPixel(p)
            val back = map.pixelToWgs84(px[0], px[1])
            assertEquals(p.lat, back.lat, 1e-7)
            assertEquals(p.lon, back.lon, 1e-7)
        }
    }

    @Test
    fun mercatorProjectionRoundTrip() {
        val m = MercatorProjection()
        listOf(54.0, 54.6, 60.0, -33.0).forEach { lat ->
            listOf(36.0, 36.3, -120.0).forEach { lon ->
                val xy = m.forward(lat, lon)
                val ll = m.inverse(xy[0], xy[1])
                assertEquals(lat, ll[0], 1e-9)
                assertEquals(lon, ll[1], 1e-9)
            }
        }
    }

    @Test
    fun transverseMercatorRoundTrip() {
        val p = TransverseMercatorProjection(0.0, 36.0, 0.9996, 500000.0, 0.0)
        listOf(54.5, 54.6, 55.0).forEach { lat ->
            listOf(35.9, 36.0, 36.3).forEach { lon ->
                val xy = p.forward(lat, lon)
                val ll = p.inverse(xy[0], xy[1])
                assertEquals(lat, ll[0], 1e-8)
                assertEquals(lon, ll[1], 1e-8)
            }
        }
    }

    @Test
    fun pulkovoDatumShiftIsRealistic() {
        val p = GeoPoint(54.597256, 36.263763)
        val wgs = Datum.PULKOVO_1942.mapToWgs84(p.lat, p.lon)
        val shift = Geodesy.distanceMeters(p, wgs)
        assertTrue("сдвиг Пулково-1942 должен быть десятки-сотни метров, получено $shift", shift in 20.0..800.0)

        val back = Datum.PULKOVO_1942.wgs84ToMap(wgs.lat, wgs.lon)
        assertEquals(p.lat, back.lat, 1e-8)
        assertEquals(p.lon, back.lon, 1e-8)
    }

    @Test
    fun geodesyDistanceAndBearing() {
        val a = GeoPoint(54.60, 36.20)
        val b = GeoPoint(54.61, 36.20)
        assertEquals(1112.0, Geodesy.distanceMeters(a, b), 15.0)
        assertEquals(0.0, Geodesy.bearingDegrees(a, b), 0.5)

        val east = GeoPoint(54.60, 36.21)
        assertTrue(Geodesy.bearingDegrees(a, east) in 88.0..92.0)
    }

    @Test
    fun mapWithoutCalibrationFails() {
        val broken = """
            OziExplorer Map Data File Version 2.2
            IWH,100,100
            Map Datum,WGS 84
            Point01,xy, 0, 0,in, 54.0, 36.0
        """.trimIndent()
        val info = OziMapParser.parse(broken)
        var thrown = false
        try {
            OziMap(info)
        } catch (e: IllegalArgumentException) {
            thrown = true
        }
        assertTrue("карта без калибровки должна отвергаться", thrown)
    }

    @Test
    fun metersPerPixelIsPositive() {
        val map = OziMap(OziMapParser.parse(latLonMap))
        val mpp = map.metersPerPixel()
        assertTrue("м/пиксель = $mpp", mpp > 0.1 && mpp < 1000.0)
        // 2000 px по долготе = 10' на широте 54.6 ≈ 10.8 км -> ~5.4 м/px
        assertEquals(5.4, mpp, 1.0)
    }
}
