package com.morefux.typeforge.font

import android.graphics.Canvas
import android.graphics.LinearGradient
import android.graphics.Paint
import android.graphics.Path
import android.graphics.RectF
import android.graphics.Shader
import kotlin.math.cos
import kotlin.math.min
import kotlin.math.sin

data class GlyphPlacement(
    val left: Float, val top: Float, val right: Float, val bottom: Float,
    val glyphId: Int, val serial: Int,
)

object FontCanvasRenderer {
    fun draw(
        canvas: Canvas,
        font: SfntFont,
        settings: FontSettings,
        text: String,
        color: Int,
        bounds: RectF,
        textScalePercent: Int = 100,
        calligraphy: CalligraphyFonts? = null,
        preparedLines: List<List<GlyphOutline>>? = null,
        decoration: ((GlyphPlacement) -> Unit)? = null,
    ) {
        if (bounds.width() <= 0 || bounds.height() <= 0) return
        val paint = Paint(Paint.ANTI_ALIAS_FLAG or Paint.SUBPIXEL_TEXT_FLAG).apply {
            if (settings.gradientEnabled) {
                val angle = Math.toRadians(settings.gradientAngle.toDouble())
                val dx = cos(angle)
                val dy = sin(angle)
                val cx = bounds.centerX()
                val cy = bounds.centerY()
                val radius = (kotlin.math.abs(dx) * bounds.width() + kotlin.math.abs(dy) * bounds.height()) / 2.0
                shader = LinearGradient(
                    (cx - dx * radius).toFloat(),
                    (cy - dy * radius).toFloat(),
                    (cx + dx * radius).toFloat(),
                    (cy + dy * radius).toFloat(),
                    settings.gradientStartColor,
                    settings.gradientEndColor,
                    Shader.TileMode.CLAMP,
                )
            } else {
                this.color = color
            }
            style = Paint.Style.FILL
        }
        val lines = preparedLines ?: text.replace("\r", "").split('\n').take(8).map { line ->
            val result = ArrayList<GlyphOutline>()
            var index = 0
            while (index < line.length) {
                val cp = line.codePointAt(index)
                index += Character.charCount(cp)
                result += GlyphTransformCache.get(font, settings, font.glyphForCodePoint(cp), calligraphy)
            }
            result
        }
        if (lines.isEmpty()) return
        val em = font.unitsPerEm.toFloat()
        val lineAdvance = lines.map { glyphs -> glyphs.sumOf { it.advance }.toFloat() }
        val lineHeight = em * 1.28f * settings.lineSpacing / 100f
        val maxAdvance = lineAdvance.maxOrNull()?.coerceAtLeast(em * 0.5f) ?: em
        val decorationSpace = if (decoration != null) em * 0.55f else 0f
        val totalHeight = lineHeight * lines.size + decorationSpace
        val fit = min(bounds.width() / (maxAdvance + em * 0.18f), bounds.height() / (totalHeight + em * 0.12f))
        val scale = fit * textScalePercent.coerceIn(35, 200) / 100f
        val finalScale = if (scale * maxAdvance > bounds.width()) bounds.width() / maxAdvance else scale
        val actualHeight = totalHeight * finalScale
        val top = bounds.centerY() - actualHeight / 2f
        canvas.save()
        canvas.clipRect(bounds)
        lines.forEachIndexed { lineIndex, glyphs ->
            val width = lineAdvance[lineIndex] * finalScale
            var penX = bounds.centerX() - width / 2f
            val baseline = top + (decorationSpace + lineHeight * (lineIndex + 0.78f)) * finalScale
            glyphs.forEachIndexed { glyphIndex, glyph ->
                if (glyph.contours.isNotEmpty()) {
                    if (decoration != null) {
                        val box = GlyphBounds.of(glyph.contours)
                        decoration.invoke(GlyphPlacement(
                            left = penX + box.minX.toFloat() * finalScale,
                            top = baseline - box.maxY.toFloat() * finalScale,
                            right = penX + box.maxX.toFloat() * finalScale,
                            bottom = baseline - box.minY.toFloat() * finalScale,
                            glyphId = glyph.glyphId,
                            serial = lineIndex * 10000 + glyphIndex,
                        ))
                    }
                    val path = glyph.toPath()
                    canvas.save()
                    canvas.translate(penX, baseline)
                    canvas.scale(finalScale, -finalScale)
                    canvas.drawPath(path, paint)
                    canvas.restore()
                }
                penX += glyph.advance.toFloat() * finalScale
            }
        }
        canvas.restore()
    }

    private fun GlyphOutline.toPath(): Path {
        val path = Path().apply { fillType = Path.FillType.WINDING }
        contours.forEach { contour ->
            val points = contour.points
            if (points.isEmpty()) return@forEach
            val first = points.first(); val last = points.last()
            val start = when {
                first.onCurve -> first
                last.onCurve -> last
                else -> GlyphPoint((first.x + last.x) / 2.0, (first.y + last.y) / 2.0, true)
            }
            path.moveTo(start.x.toFloat(), start.y.toFloat())
            var pending: GlyphPoint? = null
            val sequence = if (first.onCurve) points.drop(1) + first else points + start
            sequence.forEach { point ->
                if (point.onCurve) {
                    val control = pending
                    if (control == null) {
                        if (point != start) path.lineTo(point.x.toFloat(), point.y.toFloat())
                    } else {
                        path.quadTo(control.x.toFloat(), control.y.toFloat(), point.x.toFloat(), point.y.toFloat())
                        pending = null
                    }
                } else {
                    val previous = pending
                    if (previous != null) {
                        val middle = GlyphPoint((previous.x + point.x) / 2.0, (previous.y + point.y) / 2.0, true)
                        path.quadTo(previous.x.toFloat(), previous.y.toFloat(), middle.x.toFloat(), middle.y.toFloat())
                    }
                    pending = point
                }
            }
            pending?.let { path.quadTo(it.x.toFloat(), it.y.toFloat(), start.x.toFloat(), start.y.toFloat()) }
            path.close()
        }
        return path
    }
}
