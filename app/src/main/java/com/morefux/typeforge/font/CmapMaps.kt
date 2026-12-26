package com.morefux.typeforge.font

/**
 * Builds glyph-id -> Unicode maps from the public cmap lookup. The ranges cover the scripts used
 * by TypeForge without scanning the entire Unicode plane on a phone.
 */
object CmapMaps {
    private val ranges = listOf(
        0x0020..0x007E,
        0x00A0..0x024F,
        0x0370..0x052F,
        0x1E00..0x1EFF,
        0x2000..0x2BFF,
        0x2E80..0x9FFF,
        0xF900..0xFAFF,
        0xFE30..0xFE4F,
        0xFF00..0xFFEF,
        0x1F300..0x1FAFF,
    )

    fun reverse(font: SfntFont): Map<Int, Int> {
        val result = HashMap<Int, Int>()
        ranges.forEach { range ->
            for (codePoint in range) {
                val glyphId = font.glyphForCodePoint(codePoint)
                if (glyphId != 0 && glyphId in 0 until font.numGlyphs) result.putIfAbsent(glyphId, codePoint)
            }
        }
        return result
    }
}
