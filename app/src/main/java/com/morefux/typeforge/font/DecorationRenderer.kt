package com.morefux.typeforge.font

import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.RectF

object DecorationRenderer {
    fun choose(seed: Int, placement: GlyphPlacement, count: Int): Int {
        if (count <= 1) return 0
        var value = seed xor (placement.glyphId * 31) xor (placement.serial * 17)
        value = value xor (value ushr 16)
        return Math.floorMod(value, count)
    }

    fun drawWhole(canvas: Canvas, bitmap: Bitmap, area: RectF, scale: Int, x: Int, y: Int, rotation: Int, alpha: Int) {
        if (bitmap.isRecycled || bitmap.width <= 0) return
        val targetWidth = area.width() * 0.32f * scale.coerceIn(20, 300) / 100f
        val ratio = targetWidth / bitmap.width
        val w = bitmap.width * ratio; val h = bitmap.height * ratio
        val cx = area.left + area.width() * x / 100f; val cy = area.top + area.height() * y / 100f
        draw(canvas, bitmap, cx, cy, w, h, rotation, alpha)
    }

    fun drawAbove(canvas: Canvas, bitmap: Bitmap, placement: GlyphPlacement, scale: Int, position: Int, rotation: Int, alpha: Int) {
        if (bitmap.isRecycled || bitmap.width <= 0) return
        val glyphWidth = (placement.right - placement.left).coerceAtLeast(12f)
        val targetWidth = glyphWidth * scale.coerceIn(20, 300) / 100f
        val ratio = targetWidth / bitmap.width
        val w = bitmap.width * ratio; val h = bitmap.height * ratio
        val cx = when (position.coerceIn(0, 2)) {
            0 -> placement.left
            2 -> placement.right
            else -> (placement.left + placement.right) / 2f
        }
        val cy = placement.top - h / 2f - 4f
        draw(canvas, bitmap, cx, cy, w, h, rotation, alpha)
    }

    private fun draw(canvas: Canvas, bitmap: Bitmap, cx: Float, cy: Float, w: Float, h: Float, rotation: Int, alpha: Int) {
        val paint = Paint(Paint.ANTI_ALIAS_FLAG or Paint.FILTER_BITMAP_FLAG).apply {
            this.alpha = alpha.coerceIn(0, 100) * 255 / 100
        }
        canvas.save()
        canvas.rotate(rotation.toFloat(), cx, cy)
        canvas.drawBitmap(bitmap, null, RectF(cx - w / 2f, cy - h / 2f, cx + w / 2f, cy + h / 2f), paint)
        canvas.restore()
    }
}
