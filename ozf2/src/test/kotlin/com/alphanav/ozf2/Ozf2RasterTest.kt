package com.alphanav.ozf2

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

class Ozf2RasterTest {

    private fun resource(name: String): File {
        val url = javaClass.classLoader!!.getResource(name)
            ?: error("нет тестового ресурса $name")
        return File(url.toURI())
    }

    @Test
    fun readsHeaderAndLevels() {
        Ozf2Raster.open(resource("synthetic.ok.ozf2")).use { ozf ->
            assertEquals(128, ozf.width)
            assertEquals(128, ozf.height)
            assertEquals(2, ozf.zoomLevelCount)
            assertEquals(2, ozf.levels().size)
            assertEquals(2, ozf.levels()[0].cols)
            assertEquals(2, ozf.levels()[0].rows)
            assertEquals(64, ozf.levels()[1].width)
        }
    }

    @Test
    fun decodesTileTo64x64Rgb() {
        Ozf2Raster.open(resource("synthetic.ok.ozf2")).use { ozf ->
            val tile = ozf.decodeTile(0, 0, 0)
            assertEquals(64, tile.width)
            assertEquals(64, tile.height)
            assertEquals(64 * 64 * 3, tile.rgb.size)
            val colors = HashSet<Int>()
            var i = 0
            while (i < tile.rgb.size) {
                colors.add(((tile.rgb[i].toInt() and 0xFF) shl 16) or
                    ((tile.rgb[i + 1].toInt() and 0xFF) shl 8) or
                    (tile.rgb[i + 2].toInt() and 0xFF))
                i += 3
            }
            assertTrue("тайл должен содержать много цветов, найдено ${colors.size}", colors.size > 20)
        }
    }

    @Test
    fun topRowMarkerIsOnTop() {
        Ozf2Raster.open(resource("synthetic.ok.ozf2")).use { ozf ->
            val tile = ozf.decodeTile(0, 0, 0)
            val first = tile.rgb[0].toInt() and 0xFF
            var distinct = false
            for (x in 1 until 64) {
                val px = tile.rgb[x * 3].toInt() and 0xFF
                if (px != first) distinct = true
            }
            assertTrue("верхняя строка должна быть однородной", !distinct)
            val secondRow = tile.rgb[64 * 3].toInt() and 0xFF
            assertNotEquals("маркерная строка должна отличаться от второй", first, secondRow)
        }
    }

    @Test(expected = Ozf2Exception::class)
    fun rejectsTileOutOfRange() {
        Ozf2Raster.open(resource("synthetic.ok.ozf2")).use { ozf ->
            ozf.decodeTile(0, 5, 0)
        }
    }

    @Test
    fun rejectsBadSignature() {
        val error = runCatching { Ozf2Raster.open(resource("synthetic.badmagic.ozf2")) }.exceptionOrNull()
        assertTrue("ожидалась Ozf2Exception, получено $error", error is Ozf2Exception)
        assertEquals("BAD_SIGNATURE", (error as Ozf2Exception).code)
    }

    @Test
    fun rejectsCorruptZlib() {
        Ozf2Raster.open(resource("synthetic.badzlib.ozf2")).use { ozf ->
            val error = runCatching { ozf.decodeTile(0, 0, 0) }.exceptionOrNull()
            assertTrue("ожидалась ошибка распаковки, получено $error", error is Ozf2Exception)
            assertEquals("DECOMPRESS", (error as Ozf2Exception).code)
        }
    }

    @Test
    fun rejectsBadTileOffset() {
        Ozf2Raster.open(resource("synthetic.badoffset.ozf2")).use { ozf ->
            val error = runCatching { ozf.decodeTile(0, 0, 0) }.exceptionOrNull()
            assertTrue(error is Ozf2Exception)
            assertEquals("BAD_TILE_OFFSET", (error as Ozf2Exception).code)
        }
    }

    @Test
    fun rejectsTruncatedFile() {
        val error = runCatching { Ozf2Raster.open(resource("synthetic.truncated.ozf2")) }.exceptionOrNull()
        assertTrue("ожидалась ошибка, получено $error", error is Ozf2Exception)
    }

    @Test
    fun opensRealOzf2AndDecodesTile() {
        Ozf2Raster.open(realResource("murino_topoz16.ozf2")).use { ozf ->
            assertEquals(2241, ozf.width)
            assertEquals(2817, ozf.height)
            assertEquals(5, ozf.zoomLevelCount)
            val base = ozf.levels()[0]
            assertEquals(36, base.cols)
            assertEquals(45, base.rows)

            val tile = ozf.decodeTile(0, 0, 0)
            assertEquals(64, tile.width)
            assertEquals(64, tile.height)
            assertEquals(64 * 64 * 3, tile.rgb.size)

            val colors = HashSet<Int>()
            var i = 0
            while (i < tile.rgb.size) {
                colors.add(((tile.rgb[i].toInt() and 0xFF) shl 16) or
                    ((tile.rgb[i + 1].toInt() and 0xFF) shl 8) or
                    (tile.rgb[i + 2].toInt() and 0xFF))
                i += 3
            }
            assertTrue("реальный тайл должен содержать много цветов, найдено ${colors.size}", colors.size > 20)
            assertTrue("тайл не должен быть однотонным", colors.size > 1)
        }
    }

    @Test
    fun decodesLastTileOfRealBaseLevel() {
        Ozf2Raster.open(realResource("murino_topoz16.ozf2")).use { ozf ->
            val base = ozf.levels()[0]
            val tile = ozf.decodeTile(0, base.cols - 1, base.rows - 1)
            assertEquals(64 * 64 * 3, tile.rgb.size)
        }
    }

    private fun realResource(name: String): File {
        val url = javaClass.classLoader!!.getResource("real/$name")
            ?: error("нет тестового ресурса real/$name")
        return File(url.toURI())
    }
}
