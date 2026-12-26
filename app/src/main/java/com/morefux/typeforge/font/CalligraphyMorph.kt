package com.morefux.typeforge.font

import kotlin.math.abs
import kotlin.math.ceil
import kotlin.math.ln
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt
import kotlin.math.sqrt

/**
 * Continuous morphing between unrelated TrueType outlines.
 *
 * The three source fonts do not share compatible glyph points, so every contour is flattened to an
 * arc-length sampled polyline. Contours are clustered by their position and size, then interpolated
 * by continuously changing weights instead of switching at fixed thresholds.
 */
object CalligraphyMorph {
    private data class FlatContour(
        val points: List<GlyphPoint>,
        val centroidX: Double,
        val centroidY: Double,
        val area: Double,
        val perimeter: Double,
    )

    private data class Cluster(
        val members: MutableMap<Int, FlatContour> = LinkedHashMap(),
    )

    fun morph(
        base: GlyphOutline,
        running: GlyphOutline?,
        grass: GlyphOutline?,
        amount: Double,
        fineness: Double,
    ): GlyphOutline {
        val t = amount.coerceIn(0.0, 1.0)
        val detail = fineness.coerceIn(0.0, 1.0)
        val defaultDetail = 0.60
        val validRunning = running?.takeIf { it.contours.isNotEmpty() }
        val validGrass = grass?.takeIf { it.contours.isNotEmpty() }

        if (validRunning == null && validGrass == null && abs(detail - defaultDetail) < 0.00001) return base

        val rawWeights = weights(t)
        val weightBase = rawWeights[0]
        val weightRunning = if (validRunning != null) rawWeights[1] else 0.0
        val weightGrass = if (validGrass != null) rawWeights[2] else 0.0
        val weightSum = weightBase + weightRunning + weightGrass
        val wb = weightBase / weightSum
        val wr = weightRunning / weightSum
        val wg = weightGrass / weightSum

        val em = max(1.0, base.advance * 0.0 + estimateEm(base))
        val baseFlats = base.contours.mapNotNull { flatten(it, em, detail).takeIf(::valid) }
        val runningFlats = validRunning?.contours?.mapNotNull { flatten(it, em, detail).takeIf(::valid) }.orEmpty()
        val grassFlats = validGrass?.contours?.mapNotNull { flatten(it, em, detail).takeIf(::valid) }.orEmpty()

        val clusters = buildClusters(baseFlats, runningFlats, grassFlats, em)
        val output = ArrayList<Contour>(clusters.size)
        for (cluster in clusters) {
            val targetN = cluster.members.values.maxOf { recommendedPointCount(it, detail) }
            val sampled = ArrayList<List<GlyphPoint>>()
            val weightsForSource = listOf(wb, wr, wg)
            for ((sourceId, flat) in cluster.members.entries.sortedBy { it.key }) {
                val reference = sampled.firstOrNull()
                sampled += resampleAligned(flat, targetN, reference)
            }
            val points = ArrayList<GlyphPoint>(targetN)
            for (i in 0 until targetN) {
                var x = 0.0
                var y = 0.0
                cluster.members.keys.forEachIndexed { index, sourceId ->
                    val w = weightsForSource[sourceId]
                    val p = sampled[index][i]
                    x += p.x * w
                    y += p.y * w
                }
                points += GlyphPoint(x, y, true)
            }
            if (points.all { it.x.isFinite() && it.y.isFinite() }) {
                output += Contour(points)
            }
        }

        val advance = base.advance * wb +
            (validRunning?.advance ?: base.advance) * wr +
            (validGrass?.advance ?: base.advance) * wg
        return GlyphOutline(base.glyphId, output, advance)
    }

    private fun weights(t: Double): DoubleArray {
        val a = smoothStep(0.0, 1.0, t * 2.0)
        val b = smoothStep(0.0, 1.0, max(0.0, t * 2.0 - 1.0))
        return doubleArrayOf(1.0 - a, a - b, b)
    }

    private fun smoothStep(edge0: Double, edge1: Double, x: Double): Double {
        val v = ((x - edge0) / (edge1 - edge0)).coerceIn(0.0, 1.0)
        return v * v * (3.0 - 2.0 * v)
    }

    private fun buildClusters(
        base: List<FlatContour>,
        running: List<FlatContour>,
        grass: List<FlatContour>,
        em: Double,
    ): List<Cluster> {
        val clusters = base.mapTo(ArrayList()) { Cluster(mutableMapOf(0 to it)) }
        assignSource(clusters, 1, running, em)
        assignSource(clusters, 2, grass, em)
        fillMissing(clusters, 0, base, em)
        fillMissing(clusters, 1, running, em)
        fillMissing(clusters, 2, grass, em)
        return clusters
    }

    private fun assignSource(
        clusters: MutableList<Cluster>,
        sourceId: Int,
        contours: List<FlatContour>,
        em: Double,
    ) {
        if (clusters.isEmpty() || contours.isEmpty()) return
        val assignments = contours.map { contour ->
            val best = clusters.minByOrNull { cluster ->
                cluster.members.values.minOf { matchingCost(contour, it, em) }
            } ?: clusters.first()
            contour to best
        }.sortedBy { (contour, cluster) ->
            cluster.members.values.minOf { matchingCost(contour, it, em) }
        }
        val used = HashSet<Cluster>()
        for ((contour, cluster) in assignments) {
            val existing = cluster.members[sourceId]
            if (existing == null && !used.contains(cluster)) {
                cluster.members[sourceId] = contour
                used += cluster
            } else {
                cluster.members[sourceId] = merge(existing, contour)
                used += cluster
            }
        }
    }

    private fun fillMissing(
        clusters: List<Cluster>,
        sourceId: Int,
        source: List<FlatContour>,
        em: Double,
    ) {
        if (source.isEmpty()) return
        for (cluster in clusters) {
            if (!cluster.members.containsKey(sourceId)) {
                val representative = cluster.members.values.first()
                val nearest = source.minByOrNull { matchingCost(representative, it, em) } ?: source.first()
                val anchorX = nearest.centroidX
                val anchorY = nearest.centroidY
                val n = recommendedPointCount(representative, 0.6)
                val points = List(n) { GlyphPoint(anchorX, anchorY, true) }
                cluster.members[sourceId] = FlatContour(points, anchorX, anchorY, 0.0, 0.0)
            }
        }
    }

    private fun merge(first: FlatContour?, second: FlatContour): FlatContour {
        val points = (first?.points.orEmpty() + second.points).filter {
            it.x.isFinite() && it.y.isFinite()
        }
        if (points.isEmpty()) return second
        var area = 0.0
        var perimeter = 0.0
        var sx = 0.0
        var sy = 0.0
        for (i in points.indices) {
            val a = points[i]
            val b = points[(i + 1) % points.size]
            area += a.x * b.y - b.x * a.y
            perimeter += hypot(a.x - b.x, a.y - b.y)
            sx += a.x
            sy += a.y
        }
        return FlatContour(points, sx / points.size, sy / points.size, area / 2.0, perimeter)
    }

    private fun matchingCost(a: FlatContour, b: FlatContour, em: Double): Double {
        val centroidDistance = hypot(a.centroidX - b.centroidX, a.centroidY - b.centroidY) / em
        val areaCost = abs(ln((abs(a.area) + 1.0) / (abs(b.area) + 1.0))) * 0.45
        val perimeterCost = abs(a.perimeter - b.perimeter) / em * 0.35
        return centroidDistance * 3.0 + areaCost + perimeterCost
    }

    private fun flatten(source: Contour, em: Double, detail: Double): FlatContour {
        val startIndex = source.points.indexOfFirst { it.onCurve }.let { if (it < 0) 0 else it }
        val ordered = source.points.drop(startIndex) + source.points.take(startIndex)
        val flattened = ArrayList<GlyphPoint>()
        if (ordered.isEmpty()) return FlatContour(emptyList(), 0.0, 0.0, 0.0, 0.0)

        val start = ordered.first()
        flattened += start
        var current = start
        val controls = ArrayList<GlyphPoint>()
        val subdivisions = ceil(3.0 + detail * 3.0).toInt()

        for (index in 1 until ordered.size) {
            val point = ordered[index]
            if (point.onCurve) {
                addSegment(flattened, current, controls, point, subdivisions)
                current = point
                controls.clear()
            } else {
                controls += point
            }
        }
        addSegment(flattened, current, controls, start, subdivisions)
        if (flattened.size > 1 && flattened.last() == start) flattened.removeAt(flattened.lastIndex)

        var area = 0.0
        var perimeter = 0.0
        var sx = 0.0
        var sy = 0.0
        for (i in flattened.indices) {
            val a = flattened[i]
            val b = flattened[(i + 1) % flattened.size]
            area += a.x * b.y - b.x * a.y
            perimeter += hypot(a.x - b.x, a.y - b.y)
            sx += a.x
            sy += a.y
        }
        val count = max(1, flattened.size)
        return FlatContour(flattened, sx / count, sy / count, area / 2.0, perimeter)
    }

    private fun addSegment(
        output: MutableList<GlyphPoint>,
        start: GlyphPoint,
        controls: List<GlyphPoint>,
        end: GlyphPoint,
        subdivisions: Int,
    ) {
        if (controls.isEmpty()) {
            if (end != start) output += end
            return
        }
        var current = start
        for (i in controls.indices) {
            val control = controls[i]
            val segmentEnd = if (i == controls.lastIndex) end
            else GlyphPoint((control.x + controls[i + 1].x) / 2.0, (control.y + controls[i + 1].y) / 2.0, true)
            for (s in 1..subdivisions) {
                val t = s.toDouble() / subdivisions
                val u = 1.0 - t
                output += GlyphPoint(
                    u * u * current.x + 2.0 * u * t * control.x + t * t * segmentEnd.x,
                    u * u * current.y + 2.0 * u * t * control.y + t * t * segmentEnd.y,
                    true,
                )
            }
            current = segmentEnd
        }
    }

    private fun recommendedPointCount(contour: FlatContour, detail: Double): Int {
        val perimeterFactor = if (contour.perimeter <= 0.0) 0.0 else contour.perimeter / 1000.0 * 5.0
        val value = 8.0 + detail * 20.0 + perimeterFactor
        return min(32, max(8, value.round()))
    }

    private fun resampleAligned(
        contour: FlatContour,
        n: Int,
        reference: List<GlyphPoint>?,
    ): List<GlyphPoint> {
        if (contour.points.isEmpty()) return List(n) { GlyphPoint(0.0, 0.0, true) }
        var sampled = resample(contour.points, n)
        val referenceSign = reference?.let { signedArea(it) }
        val ownSign = signedArea(sampled)
        if (referenceSign != null && ownSign != 0.0 && referenceSign * ownSign < 0.0) {
            sampled = listOf(sampled.first()) + sampled.drop(1).reversed()
        }
        if (reference == null) return alignToTop(sampled)
        var bestShift = 0
        var bestCost = Double.MAX_VALUE
        for (shift in 0 until n) {
            var cost = 0.0
            for (i in 0 until n) {
                val p = sampled[(i + shift) % n]
                val r = reference[i]
                cost += (p.x - r.x).squared() + (p.y - r.y).squared()
            }
            if (cost < bestCost) {
                bestCost = cost
                bestShift = shift
            }
        }
        return List(n) { sampled[(it + bestShift) % n] }
    }

    private fun alignToTop(points: List<GlyphPoint>): List<GlyphPoint> {
        var best = 0
        for (i in 1 until points.size) {
            if (points[i].y < points[best].y ||
                (points[i].y == points[best].y && points[i].x < points[best].x)
            ) best = i
        }
        return List(points.size) { points[(it + best) % points.size] }
    }

    private fun resample(points: List<GlyphPoint>, n: Int): List<GlyphPoint> {
        if (points.isEmpty()) return emptyList()
        val cumulative = DoubleArray(points.size + 1)
        for (i in points.indices) {
            val next = points[(i + 1) % points.size]
            cumulative[i + 1] = cumulative[i] + hypot(points[i].x - next.x, points[i].y - next.y)
        }
        val total = cumulative.last()
        if (total <= 0.0) return List(n) { points.first() }
        val result = ArrayList<GlyphPoint>(n)
        var segment = 0
        for (k in 0 until n) {
            val target = total * k / n
            while (segment < points.lastIndex && cumulative[segment + 1] < target) segment++
            val a = points[segment]
            val b = points[(segment + 1) % points.size]
            val segmentLength = cumulative[segment + 1] - cumulative[segment]
            val ratio = if (segmentLength <= 0.0) 0.0 else (target - cumulative[segment]) / segmentLength
            result += GlyphPoint(a.x + (b.x - a.x) * ratio, a.y + (b.y - a.y) * ratio, true)
        }
        return result
    }

    private fun estimateEm(outline: GlyphOutline): Double {
        if (outline.contours.isEmpty()) return 1000.0
        val bounds = GlyphBounds.of(outline.contours)
        return max(100.0, max(bounds.maxX - bounds.minX, bounds.maxY - bounds.minY))
    }

    private fun signedArea(points: List<GlyphPoint>): Double {
        var area = 0.0
        for (i in points.indices) {
            val a = points[i]
            val b = points[(i + 1) % points.size]
            area += a.x * b.y - b.x * a.y
        }
        return area
    }

    private fun valid(contour: FlatContour): Boolean =
        contour.points.isNotEmpty() && contour.points.all { it.x.isFinite() && it.y.isFinite() }

    private fun hypot(x: Double, y: Double) = sqrt(x * x + y * y)
    private fun Double.squared() = this * this
    private fun Double.round() = roundToInt()
}
