package com.morefux.typeforge.font

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Canvas
import android.graphics.RectF
import com.morefux.typeforge.data.FontProject
import com.morefux.typeforge.data.ProjectStore
import java.io.File
import java.io.FileOutputStream

object PreviewRenderer {
    fun render(context: Context, project: FontProject, width: Int = 1080, height: Int = 540): Bitmap {
        val bitmap = Bitmap.createBitmap(width, height, Bitmap.Config.ARGB_8888)
        val canvas = Canvas(bitmap)
        val store = ProjectStore(context)
        val style = project.previewStyle
        canvas.drawColor(style.backgroundColor)
        if (style.customBackground) {
            val background = runCatching { BitmapFactory.decodeFile(store.backgroundFile(project.id).absolutePath) }.getOrNull()
            if (background != null) {
                val scale = maxOf(width.toFloat() / background.width, height.toFloat() / background.height)
                val w = background.width * scale; val h = background.height * scale
                canvas.drawBitmap(background, null, RectF((width - w) / 2f, (height - h) / 2f, (width + w) / 2f, (height + h) / 2f), null)
                canvas.drawColor(0x18000000)
                background.recycle()
            }
        }
        val decorations = style.decorationIds.mapNotNull { id ->
            runCatching { BitmapFactory.decodeFile(store.decorationFile(project.id, id).absolutePath) }.getOrNull()
        }
        val wholeArea = RectF(0f, 0f, width.toFloat(), height.toFloat())
        if (!style.perCharacterDecorations && decorations.isNotEmpty()) {
            DecorationRenderer.drawWhole(canvas, decorations.first(), wholeArea, style.decorationScale,
                style.decorationX, style.decorationY, style.decorationRotation, style.decorationAlpha)
        }
        val callback: ((GlyphPlacement) -> Unit)? = if (style.perCharacterDecorations && decorations.isNotEmpty()) {
            { placement ->
                val decoration = decorations[DecorationRenderer.choose(style.decorationSeed, placement, decorations.size)]
                DecorationRenderer.drawAbove(canvas, decoration, placement, style.decorationScale,
                    style.decorationPosition, style.decorationRotation, style.decorationAlpha)
            }
        } else null
        val baseFont = ProjectFontProvider.get(context, project)
        val calligraphy = CalligraphyFontProvider.get(context)
        FontCanvasRenderer.draw(canvas, baseFont, project.settings, project.previewText,
            style.textColor, RectF(width * 0.06f, height * 0.08f, width * 0.94f, height * 0.92f),
            style.textScale, calligraphy, decoration = callback)
        decorations.forEach { if (!it.isRecycled) it.recycle() }
        return bitmap
    }

    fun savePng(context: Context, project: FontProject, file: File = ProjectStore(context).previewFile(project.id)) {
        val bitmap = render(context, project)
        FileOutputStream(file).use { bitmap.compress(Bitmap.CompressFormat.PNG, 100, it) }
        bitmap.recycle()
    }
}
