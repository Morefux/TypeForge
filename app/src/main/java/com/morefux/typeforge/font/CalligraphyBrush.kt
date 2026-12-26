package com.morefux.typeforge.font

import kotlin.math.abs
import kotlin.math.tan

/**
 * Brush-level adjustments applied to the selected calligraphic source outline.
 * These are deterministic geometry controls, not a replacement for the source font's brushwork.
 */
object CalligraphyBrush {
    fun shape(contours: List<Contour>, em: Double, settings: FontSettings): List<Contour> {
        var result = if (settings.brushEdgeEnabled) contours else smooth(contours, settings.strokeFineness / 100.0)
        if (abs(settings.entryAngle) > 0.01f || abs(settings.exitAngle) > 0.01f) {
            result = angleEnds(result, em, settings)
        }
        return result
    }

    private fun smooth(contours: List<Contour>, fineness: Double): List<Contour> {
        val amount = (1.0 - fineness) * 0.22
        if (amount <= 0.001) return contours
        return contours.map { contour ->
            Contour(contour.points.mapIndexed { index, point ->
                if (point.onCurve) {
                    point
                } else {
                    val previous = contour.points[(index + contour.points.size - 1) % contour.points.size]
                    val next = contour.points[(index + 1) % contour.points.size]
                    GlyphPoint(
                        point.x + ((previous.x + next.x) / 2.0 - point.x) * amount,
                        point.y + ((previous.y + next.y) / 2.0 - point.y) * amount,
                        point.onCurve,
                    )
                }
            })
        }
    }

    private fun angleEnds(contours: List<Contour>, em: Double, settings: FontSettings): List<Contour> {
        val bounds = GlyphBounds.of(contours)
        val entry = tan(Math.toRadians(settings.entryAngle.toDouble()))
        val exit = tan(Math.toRadians(settings.exitAngle.toDouble()))
        return contours.map { contour ->
            Contour(contour.points.map { point ->
                val dx = (point.y - bounds.maxY) * entry + (point.y - bounds.minY) * exit
                GlyphPoint(point.x + dx, point.y, point.onCurve)
            })
        }
    }
}
