package com.morefux.typeforge.font

import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.atan2
import kotlin.math.ceil
import kotlin.math.cos
import kotlin.math.max
import kotlin.math.min
import kotlin.math.pow
import kotlin.math.sin
import kotlin.math.sqrt

/**
 * Chinese stroke-order cursive:
 *  - 连笔: connects adjacent stroke contours in stored order with tapered brush ribbons.
 *  - 潦草程度: increases reachable gap and curvature of the connecting ribbons.
 *  - 笔画连接处分开程度: pushes touching contours apart around their closest junction points.
 *  - 笔画精细度: higher keeps sharper, thinner and clearer hairlines; lower smooths and broadens them.
 *
 * Pure geometry, deterministic for a given seed, no Android dependencies.
 */
object CursiveChinese {
    private class Metrics(
        var minX: Double, var minY: Double, var maxX: Double, var maxY: Double,
        var cx: Double, var cy: Double, var area: Double, var perimeter: Double,
        var entryX: Double, var entryY: Double, var exitX: Double, var exitY: Double,
    )

    private data class Link(
        val a: Int,
        val b: Int,
        val gap: Double,
        val ax: Double,
        val ay: Double,
        val bx: Double,
        val by: Double,
        val atx: Double,
        val aty: Double,
        val btx: Double,
        val bty: Double,
    )

    fun shouldApply(settings: FontSettings): Boolean =
        settings.connection > 0.01f || settings.cursiveAmount > 0.01f || settings.junctionSeparation > 0.01f

    fun apply(
        contours: List<Contour>,
        em: Double,
        settings: FontSettings,
        glyphId: Int,
    ): List<Contour> {
        if (contours.isEmpty() || !shouldApply(settings)) return contours
        val c = settings.cursiveAmount / 100.0
        val link = settings.connection / 100.0
        val sep = settings.junctionSeparation / 100.0
        val fine = settings.strokeFineness / 100.0

        val n = contours.size
        val xs = Array(n) { DoubleArray(contours[it].points.size) }
        val ys = Array(n) { DoubleArray(contours[it].points.size) }
        val on = Array(n) { BooleanArray(contours[it].points.size) }
        for (i in 0 until n) {
            contours[i].points.forEachIndexed { j, p -> xs[i][j] = p.x; ys[i][j] = p.y; on[i][j] = p.onCurve }
        }

        val areas = DoubleArray(n) { signedArea(xs[it], ys[it]) }
        val outerIndex = areas.indices.maxByOrNull { abs(areas[it]) } ?: 0
        val outerSign = if (areas[outerIndex] >= 0) 1.0 else -1.0
        // Winding is the reliable hole/stroke distinction in TrueType outlines. Small dots are still strokes.
        val strokes = (0 until n).filter { abs(areas[it]) > 1e-9 && areas[it] * outerSign > 0 }
        if (strokes.size < 2 && sep <= 0.0001 && c <= 0.0001) return contours

        // 1) Open junctions between nearby stroke contours.
        if (sep > 0.0001 && strokes.size > 1) {
            val shiftX = Array(n) { DoubleArray(xs[it].size) }
            val shiftY = Array(n) { DoubleArray(ys[it].size) }
            val radius = em * 0.13
            val maxShift = em * 0.032 * sep
            val bounds = Array(n) { i ->
                val m = rawMetrics(xs[i], ys[i], areas[i])
                doubleArrayOf(m.minX, m.minY, m.maxX, m.maxY, m.cx, m.cy)
            }
            for (a in strokes.indices) {
                val i = strokes[a]
                for (b in a + 1 until strokes.size) {
                    val j = strokes[b]
                    if (bounds[i][2] + radius < bounds[j][0] || bounds[j][2] + radius < bounds[i][0] ||
                        bounds[i][3] + radius < bounds[j][1] || bounds[j][3] + radius < bounds[i][1]
                    ) {
                        continue
                    }
                    var best = radius * radius
                    var bi = -1
                    var bj = -1
                    for (pi in xs[i].indices) for (pj in xs[j].indices) {
                        val dx = xs[i][pi] - xs[j][pj]
                        val dy = ys[i][pi] - ys[j][pj]
                        val d2 = dx * dx + dy * dy
                        if (d2 < best) {
                            best = d2
                            bi = pi
                            bj = pj
                        }
                    }
                    if (bi < 0) continue
                    var dx = xs[i][bi] - xs[j][bj]
                    var dy = ys[i][bi] - ys[j][bj]
                    var dist = sqrt(dx * dx + dy * dy)
                    if (dist < 1e-6) {
                        dx = bounds[i][4] - bounds[j][4]
                        dy = bounds[i][5] - bounds[j][5]
                        dist = sqrt(dx * dx + dy * dy)
                        if (dist < 1e-6) continue
                    }
                    val ux = dx / dist
                    val uy = dy / dist
                    for (pi in xs[i].indices) {
                        val d = hypot(xs[i][pi] - xs[j][bj], ys[i][pi] - ys[j][bj])
                        if (d < radius) {
                            val f = 1.0 - d / radius
                            val w = f * f
                            shiftX[i][pi] += ux * w
                            shiftY[i][pi] += uy * w
                        }
                    }
                    for (pj in xs[j].indices) {
                        val d = hypot(xs[j][pj] - xs[i][bi], ys[j][pj] - ys[i][bi])
                        if (d < radius) {
                            val f = 1.0 - d / radius
                            val w = f * f
                            shiftX[j][pj] -= ux * w
                            shiftY[j][pj] -= uy * w
                        }
                    }
                }
            }
            for (i in strokes) {
                for (j in xs[i].indices) {
                    val sx = shiftX[i][j]
                    val sy = shiftY[i][j]
                    val len = hypot(sx, sy)
                    if (len > 1e-9) {
                        val scale = min(1.0, maxShift / len)
                        xs[i][j] += sx * scale
                        ys[i][j] += sy * scale
                    }
                }
            }
        }

        val result = ArrayList<Contour>(contours.size + strokes.size)
        for (i in 0 until n) {
            result += Contour(List(xs[i].size) { j -> GlyphPoint(xs[i][j], ys[i][j], on[i][j]) })
        }

        // 2) Connect adjacent strokes in contour order with smooth tapered hairlines.
        val fraction = link
        if (fraction > 0.01 && strokes.size > 1) {
            val metrics = Array(n) { i -> metricsFor(xs[i], ys[i], areas[i]) }
            val maxGap = em * (0.12 + 0.34 * c + 0.16 * link)
            val candidates = ArrayList<Link>()
            for (k in 0 until strokes.size - 1) {
                val a = strokes[k]
                val b = strokes[k + 1]
                var best = Double.MAX_VALUE
                var ai = 0
                var bi = 0
                for (i in xs[a].indices) for (j in xs[b].indices) {
                    val dx = xs[a][i] - xs[b][j]
                    val dy = ys[a][i] - ys[b][j]
                    val d2 = dx * dx + dy * dy
                    if (d2 < best) {
                        best = d2
                        ai = i
                        bi = j
                    }
                }
                val gap = sqrt(best)
                if (gap > em * 0.004 && gap < maxGap) {
                    val ta = tangentAt(xs[a], ys[a], ai)
                    val tb = tangentAt(xs[b], ys[b], bi)
                    val tx = (xs[b][bi] - xs[a][ai]) / gap
                    val ty = (ys[b][bi] - ys[a][ai]) / gap
                    if (ta[0] * tx + ta[1] * ty < 0) {
                        ta[0] = -ta[0]
                        ta[1] = -ta[1]
                    }
                    if (tb[0] * tx + tb[1] * ty < 0) {
                        tb[0] = -tb[0]
                        tb[1] = -tb[1]
                    }
                    candidates += Link(
                        a, b, gap,
                        xs[a][ai], ys[a][ai], xs[b][bi], ys[b][bi],
                        ta[0], ta[1], tb[0], tb[1],
                    )
                }
            }
            if (candidates.isNotEmpty()) {
                val targetCount = min(candidates.size, max(1, ceil(candidates.size * fraction).toInt()))
                val gapLimit = maxGap * (0.32 + 0.68 * fraction)
                val selected = candidates.filterTo(ArrayList()) { it.gap <= gapLimit }
                if (selected.size > targetCount) {
                    val kept = selected.sortedBy { it.gap }.take(targetCount)
                    selected.clear()
                    selected.addAll(kept)
                }
                if (selected.size < targetCount) {
                    for (pair in candidates.filterNot { it in selected }.sortedBy { it.gap }) {
                        if (selected.size >= targetCount) break
                        selected += pair
                    }
                }
                selected.sortBy { candidates.indexOf(it) }

                val widths = strokes.map { strokeWidth(metrics[it], em) }.sorted()
                val baseWidth = widths[widths.size / 2]
                val connectorWidth = baseWidth * (0.48 - 0.30 * fine) * (0.88 + 0.28 * c)
                for (pair in selected) {
                    val gap = pair.gap
                    val tx = (pair.bx - pair.ax) / gap
                    val ty = (pair.by - pair.ay) / gap
                    val exit = blend(pair.atx, pair.aty, tx, ty, 0.65)
                    val entry = blend(pair.btx, pair.bty, tx, ty, 0.65)

                    var nx = -ty
                    var ny = tx
                    val radialX = pair.ax - metrics[pair.a].cx
                    val radialY = pair.ay - metrics[pair.a].cy
                    if (nx * radialX + ny * radialY < 0) {
                        nx = -nx
                        ny = -ny
                    }
                    val controlLength = gap * (0.24 + 0.16 * c)
                    val bend = gap * 0.05 * c * (1.15 - fine)
                    val c1x = pair.ax + exit[0] * controlLength + nx * bend
                    val c1y = pair.ay + exit[1] * controlLength + ny * bend
                    val c2x = pair.bx - entry[0] * controlLength + nx * bend
                    val c2y = pair.by - entry[1] * controlLength + ny * bend

                    val steps = min(16, max(8, ceil(gap / (em * 0.055) + fine * 4).toInt()))
                    val leftX = DoubleArray(steps + 1)
                    val leftY = DoubleArray(steps + 1)
                    val rightX = DoubleArray(steps + 1)
                    val rightY = DoubleArray(steps + 1)
                    for (s in 0..steps) {
                        val t = s.toDouble() / steps
                        val u = 1.0 - t
                        val u2 = u * u
                        val t2 = t * t
                        val px = u2 * u * pair.ax + 3.0 * u2 * t * c1x + 3.0 * u * t2 * c2x + t2 * t * pair.bx
                        val py = u2 * u * pair.ay + 3.0 * u2 * t * c1y + 3.0 * u * t2 * c2y + t2 * t * pair.by
                        var dx = 3.0 * u2 * (c1x - pair.ax) + 6.0 * u * t * (c2x - c1x) + 3.0 * t2 * (pair.bx - c2x)
                        var dy = 3.0 * u2 * (c1y - pair.ay) + 6.0 * u * t * (c2y - c1y) + 3.0 * t2 * (pair.by - c2y)
                        val dl = hypot(dx, dy)
                        if (dl < 1e-9) {
                            dx = tx
                            dy = ty
                        } else {
                            dx /= dl
                            dy /= dl
                        }
                        val endScale = 0.22
                        val profile = endScale + (1.0 - endScale) * sin(PI * t).pow(0.75)
                        val w = connectorWidth * profile
                        leftX[s] = px - dy * w
                        leftY[s] = py + dx * w
                        rightX[s] = px + dy * w
                        rightY[s] = py - dx * w
                    }
                    val points = ArrayList<GlyphPoint>((steps + 1) * 2)
                    if (outerSign >= 0) {
                        for (s in 0..steps) points += GlyphPoint(rightX[s], rightY[s], true)
                        for (s in steps downTo 0) points += GlyphPoint(leftX[s], leftY[s], true)
                    } else {
                        for (s in 0..steps) points += GlyphPoint(leftX[s], leftY[s], true)
                        for (s in steps downTo 0) points += GlyphPoint(rightX[s], rightY[s], true)
                    }
                    result += Contour(points)
                }
            }
        }
        return result
    }

    private fun tangentAt(xs: DoubleArray, ys: DoubleArray, point: Int): DoubleArray {
        val size = xs.size
        var p = (point - 1 + size) % size
        var q = (point + 1) % size
        repeat(3) {
            if (hypot(xs[q] - xs[p], ys[q] - ys[p]) < 1e-9) {
                p = (p - 1 + size) % size
                q = (q + 1) % size
            }
        }
        val dx = xs[q] - xs[p]
        val dy = ys[q] - ys[p]
        val length = hypot(dx, dy)
        return if (length < 1e-9) doubleArrayOf(0.0, 0.0) else doubleArrayOf(dx / length, dy / length)
    }

    private fun blend(ux: Double, uy: Double, vx: Double, vy: Double, weight: Double): DoubleArray {
        var dx = ux * weight + vx * (1.0 - weight)
        var dy = uy * weight + vy * (1.0 - weight)
        val length = hypot(dx, dy)
        if (length < 1e-9) {
            dx = vx
            dy = vy
        } else {
            dx /= length
            dy /= length
        }
        return doubleArrayOf(dx, dy)
    }

    private fun strokeWidth(m: Metrics, em: Double): Double {
        if (m.perimeter < 1e-6) return em * 0.04
        return (2.0 * abs(m.area) / m.perimeter).coerceIn(em * 0.016, em * 0.075)
    }

    private fun metricsFor(xs: DoubleArray, ys: DoubleArray, area: Double): Metrics {
        val m = rawMetrics(xs, ys, area)
        val n = xs.size
        if (n == 0) {
            m.entryX = 0.0
            m.entryY = 0.0
            m.exitX = 0.0
            m.exitY = 0.0
            return m
        }
        // Principal axis via 2x2 covariance, then extreme projections give stroke endpoints.
        var sxx = 0.0
        var syy = 0.0
        var sxy = 0.0
        for (i in 0 until n) {
            val dx = xs[i] - m.cx
            val dy = ys[i] - m.cy
            sxx += dx * dx
            syy += dy * dy
            sxy += dx * dy
        }
        val angle = 0.5 * atan2(2.0 * sxy, sxx - syy)
        val ax = cos(angle)
        val ay = sin(angle)
        var minProj = Double.MAX_VALUE
        var maxProj = -Double.MAX_VALUE
        var minI = 0
        var maxI = 0
        for (i in 0 until n) {
            val p = (xs[i] - m.cx) * ax + (ys[i] - m.cy) * ay
            if (p < minProj) {
                minProj = p
                minI = i
            }
            if (p > maxProj) {
                maxProj = p
                maxI = i
            }
        }
        var sx = xs[minI]
        var sy = ys[minI]
        var ex = xs[maxI]
        var ey = ys[maxI]
        val dx = ex - sx
        val dy = ey - sy
        // Chinese stroke direction heuristic: mostly vertical/diagonal strokes start at the top,
        // mostly horizontal strokes start at the left; this matches 横/竖/撇/捺/提/点.
        val topToBottom = abs(dy) >= abs(dx) * 0.55
        val forward = if (topToBottom) sy >= ey else sx <= ex
        if (!forward) {
            val tx = sx
            val ty = sy
            sx = ex
            sy = ey
            ex = tx
            ey = ty
        }
        m.entryX = sx
        m.entryY = sy
        m.exitX = ex
        m.exitY = ey
        return m
    }

    private fun rawMetrics(xs: DoubleArray, ys: DoubleArray, area: Double): Metrics {
        var minX = Double.MAX_VALUE
        var minY = Double.MAX_VALUE
        var maxX = -Double.MAX_VALUE
        var maxY = -Double.MAX_VALUE
        var sx = 0.0
        var sy = 0.0
        var perimeter = 0.0
        for (i in xs.indices) {
            val x = xs[i]
            val y = ys[i]
            if (x < minX) minX = x
            if (x > maxX) maxX = x
            if (y < minY) minY = y
            if (y > maxY) maxY = y
            sx += x
            sy += y
            val j = (i + 1) % xs.size
            perimeter += hypot(xs[j] - x, ys[j] - y)
        }
        val cnt = max(1, xs.size)
        return Metrics(minX, minY, maxX, maxY, sx / cnt, sy / cnt, area, perimeter, sx / cnt, sy / cnt, sx / cnt, sy / cnt)
    }

    private fun rawMetricsAll(xs: Array<DoubleArray>, ys: Array<DoubleArray>): DoubleArray {
        var minX = Double.MAX_VALUE
        var minY = Double.MAX_VALUE
        var maxX = -Double.MAX_VALUE
        var maxY = -Double.MAX_VALUE
        var sx = 0.0
        var sy = 0.0
        var count = 0
        for (i in xs.indices) for (j in xs[i].indices) {
            val x = xs[i][j]
            val y = ys[i][j]
            if (x < minX) minX = x
            if (x > maxX) maxX = x
            if (y < minY) minY = y
            if (y > maxY) maxY = y
            sx += x
            sy += y
            count++
        }
        if (count == 0) return doubleArrayOf(0.0, 0.0, 0.0, 0.0, 0.0, 0.0)
        return doubleArrayOf(minX, minY, maxX, maxY, sx / count, sy / count)
    }

    private fun signedArea(xs: DoubleArray, ys: DoubleArray): Double {
        var area = 0.0
        for (i in xs.indices) {
            val j = (i + 1) % xs.size
            area += xs[i] * ys[j] - xs[j] * ys[i]
        }
        return area / 2.0
    }

    private fun hypot(dx: Double, dy: Double) = sqrt(dx * dx + dy * dy)
}
