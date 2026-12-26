package com.morefux.typeforge.font

/** Precomputes preview glyphs off the UI thread so slider dragging does not block the editor. */
object PreviewPreparation {
    fun lines(
        font: SfntFont,
        settings: FontSettings,
        text: String,
        calligraphy: CalligraphyFonts?,
    ): List<List<GlyphOutline>> {
        val safeSettings = settings.sanitized()
        return text.replace("\r", "").split('\n').take(8).map { line ->
            val result = ArrayList<GlyphOutline>()
            var index = 0
            while (index < line.length) {
                val codePoint = line.codePointAt(index)
                index += Character.charCount(codePoint)
                result += GlyphTransformCache.get(
                    font = font,
                    settings = safeSettings,
                    glyphId = font.glyphForCodePoint(codePoint),
                    calligraphy = calligraphy,
                )
            }
            result
        }
    }
}
