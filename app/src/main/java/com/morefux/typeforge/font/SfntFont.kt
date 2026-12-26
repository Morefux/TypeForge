package com.morefux.typeforge.font

import kotlin.math.roundToInt

internal fun u16(b: ByteArray, o: Int): Int = ((b[o].toInt() and 255) shl 8) or (b[o + 1].toInt() and 255)
internal fun s16(b: ByteArray, o: Int): Int = u16(b, o).toShort().toInt()
internal fun u32(b: ByteArray, o: Int): Long = ((b[o].toLong() and 255) shl 24) or
    ((b[o + 1].toLong() and 255) shl 16) or ((b[o + 2].toLong() and 255) shl 8) or (b[o + 3].toLong() and 255)
internal fun put16(b: ByteArray, o: Int, v: Int) {
    b[o] = (v ushr 8).toByte(); b[o + 1] = v.toByte()
}
internal fun put32(b: ByteArray, o: Int, v: Long) {
    b[o] = (v ushr 24).toByte(); b[o + 1] = (v ushr 16).toByte()
    b[o + 2] = (v ushr 8).toByte(); b[o + 3] = v.toByte()
}
internal fun put32(b: ByteArray, o: Int, v: Int) = put32(b, o, v.toLong() and 0xffffffffL)

data class GlyphPoint(val x: Double, val y: Double, val onCurve: Boolean)
data class Contour(val points: List<GlyphPoint>)
data class GlyphOutline(val glyphId: Int, val contours: List<Contour>, val advance: Double)
data class GlyphBounds(val minX: Double, val minY: Double, val maxX: Double, val maxY: Double) {
    companion object {
        val EMPTY = GlyphBounds(0.0, 0.0, 0.0, 0.0)
        fun of(contours: List<Contour>): GlyphBounds {
            val points = contours.flatMap { it.points }
            if (points.isEmpty()) return EMPTY
            return GlyphBounds(points.minOf { it.x }, points.minOf { it.y }, points.maxOf { it.x }, points.maxOf { it.y })
        }
    }
}

internal data class TableInfo(val offset: Int, val length: Int)

/** Small, allocation-conscious SFNT reader supporting TrueType simple and composite glyphs. */
class SfntFont(internal val bytes: ByteArray) {
    internal val tables = LinkedHashMap<String, TableInfo>()
    val unitsPerEm: Int
    val numGlyphs: Int
    private val loca = IntArray(0)
    private var locaOffsets = IntArray(0)
    private var numberOfHMetrics = 0
    private var cmapOffset = -1
    private var cmapFormat = -1
    private val outlineCache = object : LinkedHashMap<Int, GlyphOutline>(192, 0.75f, true) {
        override fun removeEldestEntry(eldest: MutableMap.MutableEntry<Int, GlyphOutline>?) = size > 192
    }

    init {
        require(bytes.size >= 12) { "字体文件过短" }
        val count = u16(bytes, 4)
        require(count in 1..128 && bytes.size >= 12 + count * 16) { "字体表目录无效" }
        for (i in 0 until count) {
            val p = 12 + i * 16
            val tag = String(bytes, p, 4, Charsets.US_ASCII)
            val offset = u32(bytes, p + 8).toInt()
            val length = u32(bytes, p + 12).toInt()
            require(offset >= 0 && length >= 0 && offset.toLong() + length <= bytes.size) { "字体表 $tag 越界" }
            tables[tag] = TableInfo(offset, length)
        }
        val head = requireTable("head")
        unitsPerEm = u16(bytes, head.offset + 18)
        require(unitsPerEm in 16..16384) { "unitsPerEm 无效" }
        val maxp = requireTable("maxp")
        numGlyphs = u16(bytes, maxp.offset + 4)
        require(numGlyphs > 0) { "字体不包含字形" }
        val locaTable = requireTable("loca")
        val longLoca = s16(bytes, head.offset + 50) != 0
        locaOffsets = IntArray(numGlyphs + 1)
        for (i in 0..numGlyphs) {
            locaOffsets[i] = if (longLoca) u32(bytes, locaTable.offset + i * 4).toInt()
            else u16(bytes, locaTable.offset + i * 2) * 2
        }
        val hhea = requireTable("hhea")
        numberOfHMetrics = u16(bytes, hhea.offset + 34).coerceAtLeast(1)
        selectCmap()
        @Suppress("UNUSED_EXPRESSION") loca
    }

    fun glyphForCodePoint(codePoint: Int): Int {
        if (codePoint < 0 || codePoint > 0x10ffff || cmapOffset < 0) return 0
        return when (cmapFormat) {
            12 -> glyphFormat12(codePoint)
            4 -> if (codePoint <= 0xffff) glyphFormat4(codePoint) else 0
            6 -> glyphFormat6(codePoint)
            else -> 0
        }
    }

    fun hasCodePoint(codePoint: Int) = glyphForCodePoint(codePoint) != 0

    fun advance(glyphId: Int): Double {
        val hmtx = requireTable("hmtx")
        val index = glyphId.coerceIn(0, numGlyphs - 1).coerceAtMost(numberOfHMetrics - 1)
        return u16(bytes, hmtx.offset + index * 4).toDouble()
    }

    @Synchronized
    fun outline(glyphId: Int): GlyphOutline = outline(glyphId, 0, HashSet())

    private fun outline(glyphId: Int, depth: Int, visiting: MutableSet<Int>): GlyphOutline {
        val advance = advance(glyphId)
        if (glyphId !in 0 until numGlyphs || depth > 6 || !visiting.add(glyphId)) {
            return GlyphOutline(glyphId, emptyList(), advance)
        }
        outlineCache[glyphId]?.let {
            visiting.remove(glyphId)
            return it
        }
        val glyf = requireTable("glyf")
        val start = locaOffsets[glyphId]
        val end = locaOffsets[glyphId + 1]
        if (end <= start) {
            return GlyphOutline(glyphId, emptyList(), advance).also {
                outlineCache[glyphId] = it; visiting.remove(glyphId)
            }
        }
        val base = glyf.offset + start
        val contours = s16(bytes, base)
        val result = if (contours >= 0) readSimpleGlyph(base, contours)
        else readCompositeGlyph(base, depth, visiting)
        val glyph = GlyphOutline(glyphId, result, advance)
        outlineCache[glyphId] = glyph
        visiting.remove(glyphId)
        return glyph
    }

    private fun readSimpleGlyph(base: Int, contourCount: Int): List<Contour> {
        if (contourCount == 0) return emptyList()
        var p = base + 10
        val ends = IntArray(contourCount)
        for (i in ends.indices) { ends[i] = u16(bytes, p); p += 2 }
        val pointCount = ends.last() + 1
        if (pointCount <= 0 || pointCount > 65535) return emptyList()
        val instructionLength = u16(bytes, p); p += 2 + instructionLength
        val flags = IntArray(pointCount)
        var index = 0
        while (index < pointCount) {
            val flag = bytes[p++].toInt() and 255
            flags[index++] = flag
            if (flag and 8 != 0) {
                val repeat = bytes[p++].toInt() and 255
                repeat(repeat.coerceAtMost(pointCount - index)) {
                    flags[index++] = flag
                }
            }
        }
        val xs = IntArray(pointCount)
        var x = 0
        for (i in 0 until pointCount) {
            val flag = flags[i]
            val delta = if (flag and 2 != 0) {
                val value = bytes[p++].toInt() and 255
                if (flag and 16 != 0) value else -value
            } else if (flag and 16 != 0) 0 else { val value = s16(bytes, p); p += 2; value }
            x += delta; xs[i] = x
        }
        val ys = IntArray(pointCount)
        var y = 0
        for (i in 0 until pointCount) {
            val flag = flags[i]
            val delta = if (flag and 4 != 0) {
                val value = bytes[p++].toInt() and 255
                if (flag and 32 != 0) value else -value
            } else if (flag and 32 != 0) 0 else { val value = s16(bytes, p); p += 2; value }
            y += delta; ys[i] = y
        }
        val result = ArrayList<Contour>(contourCount)
        var first = 0
        for (end in ends) {
            val points = ArrayList<GlyphPoint>(end - first + 1)
            for (i in first..end) points += GlyphPoint(xs[i].toDouble(), ys[i].toDouble(), flags[i] and 1 != 0)
            if (points.isNotEmpty()) result += Contour(points)
            first = end + 1
        }
        return result
    }

    private fun readCompositeGlyph(base: Int, depth: Int, visiting: MutableSet<Int>): List<Contour> {
        var p = base + 10
        val result = ArrayList<Contour>()
        var more = true
        var components = 0
        while (more && components++ < 128) {
            val flags = u16(bytes, p)
            val childId = u16(bytes, p + 2); p += 4
            val words = flags and 1 != 0
            val xy = flags and 2 != 0
            var arg1 = 0; var arg2 = 0
            if (words) {
                arg1 = if (xy) s16(bytes, p) else u16(bytes, p)
                arg2 = if (xy) s16(bytes, p + 2) else u16(bytes, p + 2)
                p += 4
            } else {
                arg1 = if (xy) bytes[p].toInt() else bytes[p].toInt() and 255
                arg2 = if (xy) bytes[p + 1].toInt() else bytes[p + 1].toInt() and 255
                p += 2
            }
            var a = 1.0; var b = 0.0; var c = 0.0; var d = 1.0
            when {
                flags and 8 != 0 -> {
                    a = s16(bytes, p) / 16384.0; d = a; p += 2
                }
                flags and 0x40 != 0 -> {
                    a = s16(bytes, p) / 16384.0; d = s16(bytes, p + 2) / 16384.0; p += 4
                }
                flags and 0x80 != 0 -> {
                    a = s16(bytes, p) / 16384.0
                    b = s16(bytes, p + 2) / 16384.0
                    c = s16(bytes, p + 4) / 16384.0
                    d = s16(bytes, p + 6) / 16384.0
                    p += 8
                }
            }
            val child = outline(childId, depth + 1, visiting)
            val dx = if (xy) arg1.toDouble() else 0.0
            val dy = if (xy) arg2.toDouble() else 0.0
            child.contours.forEach { contour ->
                result += Contour(contour.points.map { point ->
                    GlyphPoint(a * point.x + c * point.y + dx, b * point.x + d * point.y + dy, point.onCurve)
                })
            }
            more = flags and 0x20 != 0
        }
        return result
    }

    private fun selectCmap() {
        val cmap = tables["cmap"] ?: return
        val count = u16(bytes, cmap.offset + 2)
        var bestScore = -1
        for (i in 0 until count) {
            val record = cmap.offset + 4 + i * 8
            val platform = u16(bytes, record)
            val encoding = u16(bytes, record + 2)
            val candidate = cmap.offset + u32(bytes, record + 4).toInt()
            val format = u16(bytes, candidate)
            val score = when {
                format == 12 && (platform == 3 && encoding == 10 || platform == 0) -> 5
                format == 4 && platform == 3 && encoding == 1 -> 4
                format == 4 && platform == 0 -> 3
                format == 6 -> 1
                else -> 0
            }
            if (score > bestScore) {
                bestScore = score; cmapOffset = candidate; cmapFormat = format
            }
        }
    }

    private fun glyphFormat12(cp: Int): Int {
        val groups = u32(bytes, cmapOffset + 12).toInt()
        var low = 0; var high = groups - 1
        while (low <= high) {
            val mid = (low + high) ushr 1
            val p = cmapOffset + 16 + mid * 12
            val start = u32(bytes, p).toInt(); val end = u32(bytes, p + 4).toInt()
            when {
                cp < start -> high = mid - 1
                cp > end -> low = mid + 1
                else -> return (u32(bytes, p + 8) + (cp - start).toLong()).toInt()
            }
        }
        return 0
    }

    private fun glyphFormat4(cp: Int): Int {
        val segments = u16(bytes, cmapOffset + 6) / 2
        val endBase = cmapOffset + 14
        val startBase = endBase + segments * 2 + 2
        val deltaBase = startBase + segments * 2
        val rangeBase = deltaBase + segments * 2
        var low = 0; var high = segments - 1
        while (low <= high) {
            val mid = (low + high) ushr 1
            when {
                cp > u16(bytes, endBase + mid * 2) -> low = mid + 1
                cp < u16(bytes, startBase + mid * 2) -> high = mid - 1
                else -> {
                    val start = u16(bytes, startBase + mid * 2)
                    val delta = s16(bytes, deltaBase + mid * 2)
                    val range = u16(bytes, rangeBase + mid * 2)
                    if (range == 0) return (cp + delta) and 0xffff
                    val address = rangeBase + mid * 2 + range + (cp - start) * 2
                    if (address + 1 >= bytes.size) return 0
                    val glyph = u16(bytes, address)
                    return if (glyph == 0) 0 else (glyph + delta) and 0xffff
                }
            }
        }
        return 0
    }

    private fun glyphFormat6(cp: Int): Int {
        val first = u16(bytes, cmapOffset + 6); val count = u16(bytes, cmapOffset + 8)
        return if (cp in first until first + count) u16(bytes, cmapOffset + 10 + (cp - first) * 2) else 0
    }

    internal fun table(tag: String): ByteArray {
        val info = requireTable(tag)
        return bytes.copyOfRange(info.offset, info.offset + info.length)
    }

    internal fun tableOrNull(tag: String): ByteArray? = tables[tag]?.let { bytes.copyOfRange(it.offset, it.offset + it.length) }

    private fun requireTable(tag: String): TableInfo = tables[tag] ?: throw IllegalArgumentException("缺少字体表 $tag")

    companion object {
        fun isSfnt(bytes: ByteArray): Boolean {
            if (bytes.size < 12) return false
            val version = u32(bytes, 0)
            return version == 0x00010000L || version == 0x4f54544fL || version == 0x74727565L
        }
    }
}

internal fun Double.toFontInt(): Int = roundToInt()
internal fun Float.toFontInt(): Int = roundToInt()
internal fun Int.toFontInt(): Int = this.coerceIn(-32768, 32767)
