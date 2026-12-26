package com.morefux.typeforge.font

import android.content.Context
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.RectF
import android.util.AttributeSet
import android.view.View

class FontPreviewView @JvmOverloads constructor(context: Context, attrs: AttributeSet? = null) : View(context, attrs) {
    private var font: SfntFont? = null
    private var settings = FontSettings()
    private var text = "字体工坊 TypeForge"
    private var backgroundColor = 0xFFF6F1E8.toInt()
    private var textColor = 0xFF20241F.toInt()
    private var textScale = 100
    private var background: Bitmap? = null
    private var decorations: List<Bitmap> = emptyList()
    private var preparedLines: List<List<GlyphOutline>>? = null
    private var perCharacter = false
    private var decorationScale = 70
    private var decorationX = 82
    private var decorationY = 20
    private var decorationPosition = 1
    private var decorationRotation = 0
    private var decorationAlpha = 100
    private var decorationSeed = 2026

    fun update(
        font: SfntFont,
        settings: FontSettings,
        text: String,
        backgroundColor: Int = this.backgroundColor,
        textColor: Int = this.textColor,
        textScale: Int = this.textScale,
        background: Bitmap? = null,
        decorations: List<Bitmap> = emptyList(),
        preparedLines: List<List<GlyphOutline>>? = null,
        perCharacter: Boolean = false,
        decorationScale: Int = this.decorationScale,
        decorationX: Int = this.decorationX,
        decorationY: Int = this.decorationY,
        decorationPosition: Int = this.decorationPosition,
        decorationRotation: Int = this.decorationRotation,
        decorationAlpha: Int = this.decorationAlpha,
        decorationSeed: Int = this.decorationSeed,
    ) {
        this.font = font; this.settings = settings; this.text = text
        this.backgroundColor = backgroundColor; this.textColor = textColor
        this.textScale = textScale; this.background = background
        this.decorations = decorations; this.preparedLines = preparedLines
        this.perCharacter = perCharacter
        this.decorationScale = decorationScale; this.decorationX = decorationX; this.decorationY = decorationY
        this.decorationPosition = decorationPosition; this.decorationRotation = decorationRotation
        this.decorationAlpha = decorationAlpha; this.decorationSeed = decorationSeed
        invalidate()
    }

    override fun onDraw(canvas: Canvas) {
        super.onDraw(canvas)
        canvas.drawColor(backgroundColor)
        background?.let { bitmap ->
            if (!bitmap.isRecycled) {
                val scale = maxOf(width.toFloat() / bitmap.width, height.toFloat() / bitmap.height)
                val w = bitmap.width * scale; val h = bitmap.height * scale
                canvas.drawBitmap(bitmap, null, RectF((width - w) / 2f, (height - h) / 2f, (width + w) / 2f, (height + h) / 2f), null)
                canvas.drawColor(0x18000000)
            }
        }
        val area = RectF(0f, 0f, width.toFloat(), height.toFloat())
        if (!perCharacter && decorations.isNotEmpty()) {
            DecorationRenderer.drawWhole(canvas, decorations.first(), area, decorationScale, decorationX,
                decorationY, decorationRotation, decorationAlpha)
        }
        val current = font ?: return
        val pad = paddingLeft.coerceAtLeast(18)
        val callback: ((GlyphPlacement) -> Unit)? = if (perCharacter && decorations.isNotEmpty()) {
            { placement ->
                val bitmap = decorations[DecorationRenderer.choose(decorationSeed, placement, decorations.size)]
                DecorationRenderer.drawAbove(canvas, bitmap, placement, decorationScale,
                    decorationPosition, decorationRotation, decorationAlpha)
            }
        } else null
        FontCanvasRenderer.draw(canvas, current, settings, text, textColor,
            RectF(pad.toFloat(), paddingTop + 12f, width - pad.toFloat(), height - paddingBottom - 12f),
            textScale, CalligraphyFontProvider.get(context), preparedLines, callback)
    }
}
