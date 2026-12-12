package com.alphanav.mapcore

import kotlin.math.abs
import kotlin.math.sqrt

/**
 * Аффинное преобразование "плоскость проекции <-> пиксель изображения",
 * построенное по калибровочным точкам .map методом наименьших квадратов.
 * При двух точках используется подобие (масштаб + поворот).
 */
class PixelMapper private constructor(
    private val a: Double, private val b: Double, private val c: Double,
    private val d: Double, private val e: Double, private val f: Double,
    val pointsUsed: Int,
    val rmsResidualPx: Double
) {
    fun projectedToPixel(x: Double, y: Double): DoubleArray =
        doubleArrayOf(a * x + b * y + c, d * x + e * y + f)

    fun pixelToProjected(px: Double, py: Double): DoubleArray {
        val det = a * e - b * d
        require(abs(det) > 1e-18) { "Калибровка вырождена: определитель матрицы = 0" }
        val dx = px - c
        val dy = py - f
        return doubleArrayOf((e * dx - b * dy) / det, (-d * dx + a * dy) / det)
    }

    companion object {
        fun build(
            points: List<OziCalibrationPoint>,
            project: (Double, Double) -> DoubleArray
        ): PixelMapper {
            require(points.size >= 2) { "Нужно минимум 2 калибровочные точки, найдено ${points.size}" }

            val px = DoubleArray(points.size)
            val py = DoubleArray(points.size)
            val gx = DoubleArray(points.size)
            val gy = DoubleArray(points.size)
            points.forEachIndexed { i, p ->
                val xy = project(p.lat, p.lon)
                gx[i] = xy[0]
                gy[i] = xy[1]
                px[i] = p.pixelX
                py[i] = p.pixelY
            }

            val coefX: DoubleArray
            val coefY: DoubleArray
            if (points.size >= 3) {
                coefX = leastSquares(gx, gy, px)
                coefY = leastSquares(gx, gy, py)
            } else {
                val sim = similarity(gx, gy, px, py)
                coefX = doubleArrayOf(sim[0], sim[1], sim[2])
                coefY = doubleArrayOf(sim[3], sim[4], sim[5])
            }

            var sum = 0.0
            for (i in points.indices) {
                val ex = coefX[0] * gx[i] + coefX[1] * gy[i] + coefX[2] - px[i]
                val ey = coefY[0] * gx[i] + coefY[1] * gy[i] + coefY[2] - py[i]
                sum += ex * ex + ey * ey
            }
            val rms = sqrt(sum / points.size)

            return PixelMapper(
                coefX[0], coefX[1], coefX[2],
                coefY[0], coefY[1], coefY[2],
                points.size, rms
            )
        }

        private fun leastSquares(x: DoubleArray, y: DoubleArray, v: DoubleArray): DoubleArray {
            var sxx = 0.0; var sxy = 0.0; var syy = 0.0
            var sx = 0.0; var sy = 0.0; var sv = 0.0
            var sxv = 0.0; var syv = 0.0
            val n = x.size
            for (i in 0 until n) {
                sxx += x[i] * x[i]; sxy += x[i] * y[i]; syy += y[i] * y[i]
                sx += x[i]; sy += y[i]; sv += v[i]
                sxv += x[i] * v[i]; syv += y[i] * v[i]
            }
            val m = arrayOf(
                doubleArrayOf(sxx, sxy, sx),
                doubleArrayOf(sxy, syy, sy),
                doubleArrayOf(sx, sy, n.toDouble())
            )
            val rhs = doubleArrayOf(sxv, syv, sv)
            return solve3(m, rhs)
        }

        private fun solve3(m: Array<DoubleArray>, rhs: DoubleArray): DoubleArray {
            val a = Array(3) { m[it].copyOf() }
            val b = rhs.copyOf()
            for (col in 0 until 3) {
                var pivot = col
                for (r in col + 1 until 3) if (abs(a[r][col]) > abs(a[pivot][col])) pivot = r
                require(abs(a[pivot][col]) > 1e-18) { "Калибровочные точки вырождены (нет решения)" }
                if (pivot != col) {
                    val tmp = a[col]; a[col] = a[pivot]; a[pivot] = tmp
                    val tb = b[col]; b[col] = b[pivot]; b[pivot] = tb
                }
                for (r in col + 1 until 3) {
                    val factor = a[r][col] / a[col][col]
                    for (c in col until 3) a[r][c] -= factor * a[col][c]
                    b[r] -= factor * b[col]
                }
            }
            val out = DoubleArray(3)
            for (r in 2 downTo 0) {
                var acc = b[r]
                for (c in r + 1 until 3) acc -= a[r][c] * out[c]
                out[r] = acc / a[r][r]
            }
            return out
        }

        /** Подобие по двум точкам: [a,b,c,d,e,f]. */
        private fun similarity(
            gx: DoubleArray, gy: DoubleArray, px: DoubleArray, py: DoubleArray
        ): DoubleArray {
            val dgx = gx[1] - gx[0]
            val dgy = gy[1] - gy[0]
            val dpx = px[1] - px[0]
            val dpy = py[1] - py[0]
            val lenPix = sqrt(dpx * dpx + dpy * dpy)
            val lenProj = sqrt(dgx * dgx + dgy * dgy)
            require(lenProj > 0.0) { "Калибровочные точки совпадают" }
            val s = lenPix / lenProj
            val theta = kotlin.math.atan2(dpy, dpx) - kotlin.math.atan2(dgy, dgx)
            val cosT = kotlin.math.cos(theta)
            val sinT = kotlin.math.sin(theta)
            val a = s * cosT
            val b = -s * sinT
            val d = s * sinT
            val e = s * cosT
            val c = px[0] - (a * gx[0] + b * gy[0])
            val f = py[0] - (d * gx[0] + e * gy[0])
            return doubleArrayOf(a, b, c, d, e, f)
        }
    }
}
