package com.morefux.typeforge.font

import java.io.ByteArrayOutputStream
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.min
import kotlin.math.roundToInt
import kotlin.math.sin
import kotlin.math.sqrt
import kotlin.math.tan

class GlyphTransformer(
    private val font: SfntFont,
    settings: FontSettings,
    private val calligraphy: CalligraphyFonts? = null,
) {
    private val config = settings.sanitized()
    private val baseReverse by lazy { CmapMaps.reverse(font) }
    private val connectorGlyphs: Set<Int> by lazy {
        buildSet {
            for (cp in 'A'.code..'Z'.code) add(font.glyphForCodePoint(cp))
            for (cp in 'a'.code..'z'.code) add(font.glyphForCodePoint(cp))
        }.filter { it != 0 }.toSet()
    }
    private val hanGlyphs: Set<Int> get() = hanGlyphCache(font)

    fun transform(glyphId: Int): GlyphOutline {
        val raw = sourceOutlineMorphed(glyphId)
        val em = font.unitsPerEm.toDouble()
        val rotation = random(glyphId, 1) * config.rotationLimit * (config.randomRotation / 100.0)
        val extraSlant = random(glyphId, 2) * config.randomSlant
        val baselineNoise = random(glyphId, 3) * config.baselineJitter / 100.0 * em * 0.08
        val sizeFactor = 1.0 + random(glyphId, 4) * config.sizeJitter / 100.0 * 0.08
        var working = ArrayList<Contour>(raw.contours.size)
        val areas = raw.contours.map { signedArea(it) }
        val outerIndex = areas.indices.maxByOrNull { abs(areas[it]) } ?: -1
        val direction = if (outerIndex >= 0 && areas[outerIndex] > 0) -1.0 else 1.0
        val pressureStroke = (config.pressure - 50) * 0.30f
        val boldAmount = (config.stroke + pressureStroke) / 100.0 * em * 0.035 * direction
        val jitterAmount = config.strokeJitter / 100.0 * em * 0.035
        val smooth = config.jitterSmoothness / 100.0

        raw.contours.forEachIndexed { contourIndex, contour ->
            val phaseX = random(glyphId, 20 + contourIndex * 2) * Math.PI
            val phaseY = random(glyphId, 21 + contourIndex * 2) * Math.PI
            val coherentX = random(glyphId, 200 + contourIndex * 2) * jitterAmount * 0.35
            val coherentY = random(glyphId, 201 + contourIndex * 2) * jitterAmount * 0.35
            val softened = contour.points.mapIndexed { pointIndex, point ->
                var x = point.x; var y = point.y
                if (!point.onCurve && config.roundness > 0 && contour.points.size >= 3) {
                    val previous = contour.points[(pointIndex + contour.points.size - 1) % contour.points.size]
                    val next = contour.points[(pointIndex + 1) % contour.points.size]
                    val amount = config.roundness / 100.0 * 0.22
                    x += ((previous.x + next.x) / 2.0 - x) * amount
                    y += ((previous.y + next.y) / 2.0 - y) * amount
                }
                val waveX = sin(pointIndex * 0.73 + phaseX)
                val waveY = sin(pointIndex * 0.67 + phaseY)
                val randomX = random(glyphId, 1000 + contourIndex, pointIndex * 2)
                val randomY = random(glyphId, 1000 + contourIndex, pointIndex * 2 + 1)
                GlyphPoint(
                    x + coherentX + jitterAmount * (smooth * waveX + (1.0 - smooth) * randomX) * 0.55,
                    y + coherentY + jitterAmount * (smooth * waveY + (1.0 - smooth) * randomY) * 0.55,
                    point.onCurve,
                )
            }
            val thickened = if (abs(boldAmount) < 0.001 || contour.points.size < 2) softened else {
                softened.mapIndexed { index, point ->
                    val previous = softened[(index + softened.size - 1) % softened.size]
                    val next = softened[(index + 1) % softened.size]
                    val tx = next.x - previous.x; val ty = next.y - previous.y
                    val length = sqrt(tx * tx + ty * ty)
                    if (length < 0.001) point else GlyphPoint(
                        point.x - ty / length * boldAmount,
                        point.y + tx / length * boldAmount,
                        point.onCurve,
                    )
                }
            }
            if (thickened.isNotEmpty()) working += Contour(thickened)
        }

        if (config.hairlineEnabled && config.connection > 0 && glyphId in connectorGlyphs && working.isNotEmpty()) {
            val bounds = GlyphBounds.of(working)
            val length = em * (0.08 + config.connection / 100.0 * 0.20)
            val thickness = em * (0.012 + config.stroke.coerceAtLeast(0f) / 100.0 * 0.010)
            val startX = bounds.maxX - em * 0.025
            val startY = em * 0.045
            val endX = raw.advance + length
            val endY = em * 0.035
            val middleX = (startX + endX) / 2.0
            val rise = em * config.connection / 100.0 * 0.055
            working += Contour(listOf(
                GlyphPoint(startX, startY, true),
                GlyphPoint(middleX, startY + rise, false),
                GlyphPoint(endX, endY, true),
                GlyphPoint(endX, endY - thickness, true),
                GlyphPoint(middleX, startY + rise - thickness, false),
                GlyphPoint(startX, startY - thickness, true),
            ))
        }

        val brushed = CalligraphyBrush.shape(working, em, config)

        if (brushed.isEmpty()) {
            val safeAdvance = advance(raw.advance, sizeFactor).let { if (it.isFinite()) it else em }
            return GlyphOutline(glyphId, emptyList(), safeAdvance)
        }
        // Actual calligraphic glyphs come from the bundled OFL source fonts; hairlines are optional extras.
        val shaped = if (glyphId in hanGlyphs) {
            if (!config.hairlineEnabled) brushed
            else CursiveChinese.apply(brushed, em, config, glyphId)
        } else {
            brushed
        }
        val center = GlyphBounds.of(shaped)
        val cx = (center.minX + center.maxX) / 2.0
        val cy = (center.minY + center.maxY) / 2.0
        val xScale = config.width / 100.0 * sizeFactor
        val yScale = config.height / 100.0 * sizeFactor
        val shear = tan(Math.toRadians((config.slant + extraSlant).toDouble()))
        val angle = Math.toRadians(rotation)
        val cosine = cos(angle); val sine = sin(angle)
        val baseline = config.baselineShift / 1000.0 * em + baselineNoise
        val transformed = shaped.map { contour ->
            Contour(contour.points.mapNotNull { point ->
                if (!point.x.isFinite() || !point.y.isFinite()) return@mapNotNull null
                val dx = (point.x - cx) * xScale
                val dy = (point.y - cy) * yScale
                // Slant is applied in the glyph's local coordinate system before rotation.
                val shearedX = dx + dy * shear
                val shearedY = dy
                val rotatedX = cosine * shearedX - sine * shearedY
                val rotatedY = sine * shearedX + cosine * shearedY
                GlyphPoint(
                    cx + rotatedX,
                    cy + rotatedY + baseline,
                    point.onCurve,
                )
            })
        }.filter { it.points.isNotEmpty() }
        val safeAdvance = advance(raw.advance, sizeFactor).let {
            if (it.isFinite()) it else em.toDouble()
        }
        return GlyphOutline(glyphId, transformed, safeAdvance)
    }

    private fun sourceOutlineMorphed(glyphId: Int): GlyphOutline {
        val base = font.outline(glyphId)
        if (calligraphy == null) return base
        return when (config.calligraphyMode) {
            1 -> base
            2 -> scaledSource(glyphId, base, calligraphy.running) ?: base
            3 -> scaledSource(glyphId, base, calligraphy.grass) ?: base
            else -> CalligraphyMorph.morph(
                base = base,
                running = scaledSource(glyphId, base, calligraphy.running),
                grass = scaledSource(glyphId, base, calligraphy.grass),
                amount = config.cursiveAmount / 100.0,
                fineness = config.strokeFineness / 100.0,
            )
        }
    }

    private fun scaledSource(glyphId: Int, base: GlyphOutline, source: SfntFont): GlyphOutline? {
        val codePoint = baseReverse[glyphId] ?: return null
        val sourceGlyphId = source.glyphForCodePoint(codePoint)
        if (sourceGlyphId == 0) return null
        val sourceGlyph = source.outline(sourceGlyphId)
        if (sourceGlyph.contours.isEmpty()) return null
        val scale = font.unitsPerEm.toDouble() / source.unitsPerEm.toDouble()
        return GlyphOutline(
            glyphId,
            sourceGlyph.contours.map { contour ->
                Contour(contour.points.map { point ->
                    GlyphPoint(point.x * scale, point.y * scale, point.onCurve)
                })
            },
            sourceGlyph.advance * scale,
        )
    }

    private fun advance(rawAdvance: Double, sizeFactor: Double): Double {
        val em = font.unitsPerEm.toDouble()
        val safeRaw = if (rawAdvance.isFinite()) rawAdvance else em
        val result = safeRaw * config.width / 100.0 * sizeFactor + config.tracking / 1000.0 * em
            - config.connection / 100.0 * em * 0.15
        return if (result.isFinite()) result.coerceIn(em * 0.05, 65535.0) else em
    }

    private fun signedArea(contour: Contour): Double {
        var area = 0.0
        for (i in contour.points.indices) {
            val a = contour.points[i]; val b = contour.points[(i + 1) % contour.points.size]
            area += a.x * b.y - b.x * a.y
        }
        return area / 2.0
    }

    private fun random(glyph: Int, channel: Int, index: Int = 0): Double {
        var x = config.seed.toLong() and 0xffffffffL
        x = x xor ((glyph + 1).toLong() * -7046029254386353131L)
        x = x xor ((channel + 11).toLong() * -4417276236810530409L)
        x = x xor ((index + 37).toLong() * -7723592293110705685L)
        x = x xor (x ushr 30); x *= -4658895280553007687L
        x = x xor (x ushr 27); x *= -7723592293110705685L
        x = x xor (x ushr 31)
        return ((x ushr 11).toDouble() / 9007199254740992.0) * 2.0 - 1.0
    }

    companion object {
        private val hanCache = java.util.WeakHashMap<SfntFont, Set<Int>>()

        @Synchronized
        internal fun hanGlyphCache(font: SfntFont): Set<Int> = hanCache.getOrPut(font) {
            buildSet {
                for (cp in 0x4E00..0x9FFF) add(font.glyphForCodePoint(cp))
                for (cp in 0x3400..0x4DBF) add(font.glyphForCodePoint(cp))
                for (cp in 0xF900..0xFAFF) add(font.glyphForCodePoint(cp))
            }.filter { it != 0 }.toSet()
        }
    }
}

internal object GlyphTransformCache {
    private data class Key(
        val font: SfntFont,
        val settings: FontSettings,
        val glyphId: Int,
        val calligraphy: CalligraphyFonts?,
    )

    private val lock = Any()
    private val cache = LinkedHashMap<Key, GlyphOutline>(256, 0.75f, true)

    fun get(
        font: SfntFont,
        settings: FontSettings,
        glyphId: Int,
        calligraphy: CalligraphyFonts? = null,
    ): GlyphOutline {
        val safeSettings = settings.sanitized()
        val key = Key(font, safeSettings, glyphId, calligraphy)
        synchronized(lock) {
            cache[key]?.let { return it }
        }
        val outline = GlyphTransformer(font, safeSettings, calligraphy).transform(glyphId)
        synchronized(lock) {
            cache[key] = outline
            while (cache.size > 384) cache.remove(cache.keys.first())
        }
        return outline
    }

    fun clear() = synchronized(lock) { cache.clear() }
}

object FontTransformer {
    fun export(
        font: SfntFont,
        settings: FontSettings,
        fontName: String,
        calligraphy: CalligraphyFonts? = null,
        progress: ((Int, Int) -> Unit)? = null,
    ): ByteArray {
        val config = settings.sanitized()
        val transformer = GlyphTransformer(font, config, calligraphy)
        val em = font.unitsPerEm
        val glyf = ByteArrayOutputStream(font.table("glyf").size + 1024)
        val loca = ByteArrayOutputStream((font.numGlyphs + 1) * 4)
        val hmtx = ByteArrayOutputStream(font.numGlyphs * 4)
        loca.write32(0)
        var globalMinX = 0; var globalMinY = 0; var globalMaxX = 0; var globalMaxY = 0
        var maxPoints = 0; var maxContours = 0; var maxAdvance = 0
        var advanceSum = 0L
        var minLeft = 32767; var minRight = 32767
        for (gid in 0 until font.numGlyphs) {
            val glyph = transformer.transform(gid)
            val encoded = encodeGlyph(glyph)
            glyf.write(encoded.bytes)
            while (glyf.size() and 3 != 0) glyf.write(0)
            loca.write32(glyf.size())
            val advance = glyph.advance.roundToInt().coerceIn(0, 65535)
            val left = if (encoded.bounds == GlyphBounds.EMPTY) 0 else encoded.bounds.minX.roundToInt().coerceIn(-32768, 32767)
            hmtx.write16(advance); hmtx.write16(left)
            advanceSum += advance; maxAdvance = maxOf(maxAdvance, advance)
            minLeft = minOf(minLeft, left)
            minRight = minOf(minRight, advance - encoded.bounds.maxX.roundToInt())
            if (encoded.bounds != GlyphBounds.EMPTY) {
                globalMinX = minOf(globalMinX, encoded.bounds.minX.toFontInt())
                globalMinY = minOf(globalMinY, encoded.bounds.minY.toFontInt())
                globalMaxX = maxOf(globalMaxX, encoded.bounds.maxX.toFontInt())
                globalMaxY = maxOf(globalMaxY, encoded.bounds.maxY.toFontInt())
            }
            maxPoints = maxOf(maxPoints, glyph.contours.maxOfOrNull { it.points.size } ?: 0)
            maxContours = maxOf(maxContours, glyph.contours.size)
            if (gid % 250 == 0 || gid == font.numGlyphs - 1) progress?.invoke(gid + 1, font.numGlyphs)
        }
        if (minLeft == 32767) minLeft = 0
        if (minRight == 32767) minRight = 0

        val head = font.table("head")
        put32(head, 0, 0)
        put16(head, 36, globalMinX); put16(head, 38, globalMinY)
        put16(head, 40, globalMaxX); put16(head, 42, globalMaxY)
        val bold = config.weightClass >= 700
        val italic = config.slant != 0f
        val macStyle = (if (bold) 1 else 0) or (if (italic) 2 else 0)
        put16(head, 44, macStyle)
        put16(head, 50, 1)
        put16(head, 16, u16(head, 16) and 0x0010.inv())

        val maxp = font.table("maxp")
        put16(maxp, 6, maxPoints); put16(maxp, 8, maxContours)
        put16(maxp, 10, 0); put16(maxp, 12, 0); put16(maxp, 26, 0)
        put16(maxp, 28, 0); put16(maxp, 30, 0)

        val sourceHhea = font.table("hhea")
        val lineFactor = config.lineSpacing / 100.0
        val sourceAscender = s16(sourceHhea, 4)
        val sourceDescender = s16(sourceHhea, 6)
        val sourceGap = s16(sourceHhea, 8)
        val ascender = (sourceAscender * config.height / 100.0 * lineFactor).roundToInt().coerceIn(-32768, 32767)
        val descender = (sourceDescender * config.height / 100.0 * lineFactor).roundToInt().coerceIn(-32768, 32767)
        val gap = (sourceGap * lineFactor).roundToInt().coerceIn(0, 32767)
        put16(sourceHhea, 4, ascender); put16(sourceHhea, 6, descender); put16(sourceHhea, 8, gap)
        put16(sourceHhea, 10, maxAdvance); put16(sourceHhea, 12, minLeft); put16(sourceHhea, 14, minRight)
        put16(sourceHhea, 16, globalMaxX)
        put16(sourceHhea, 34, font.numGlyphs)

        val os2 = font.table("OS/2")
        put16(os2, 2, (advanceSum / font.numGlyphs).toInt())
        put16(os2, 4, config.weightClass)
        val widthClass = when {
            config.width < 62.5f -> 1; config.width < 75f -> 2; config.width < 87.5f -> 3
            config.width < 100f -> 4; config.width < 112.5f -> 5; config.width < 125f -> 6
            config.width < 150f -> 7; config.width < 175f -> 8; else -> 9
        }
        put16(os2, 6, widthClass)
        var selection = u16(os2, 62) and 0x3f.inv()
        if (italic) selection = selection or 1
        if (bold) selection = selection or 0x20
        if (!italic && !bold) selection = selection or 0x40
        put16(os2, 62, selection)
        put16(os2, 68, ascender); put16(os2, 70, descender); put16(os2, 72, gap)
        put16(os2, 74, maxOf(ascender, globalMaxY).coerceAtLeast(0))
        put16(os2, 76, maxOf(-descender, -globalMinY).coerceAtLeast(0))
        put16(os2, 26, config.strikeoutThickness.toFontInt())
        put16(os2, 28, config.strikeoutPosition.toFontInt())
        if (u16(os2, 0) >= 2) {
            put16(os2, 86, (s16(os2, 86) * config.height / 100.0).toFontInt())
            put16(os2, 88, (s16(os2, 88) * config.height / 100.0).toFontInt())
        }

        val post = font.table("post")
        put32(post, 4, (-config.slant * 65536).roundToInt())
        put16(post, 8, config.underlinePosition.toFontInt())
        put16(post, 10, config.underlineThickness.toFontInt())

        val outputTables = LinkedHashMap<String, ByteArray>()
        val dropped = setOf("glyf", "loca", "hmtx", "head", "maxp", "hhea", "OS/2", "post", "name",
            "prep", "fpgm", "cvt ", "GPOS", "vhea", "vmtx", "DSIG", "LTSH", "hdmx", "VDMX")
        font.tables.keys.filter { it !in dropped }.forEach { outputTables[it] = font.table(it) }
        outputTables["glyf"] = glyf.toByteArray(); outputTables["loca"] = loca.toByteArray()
        outputTables["hmtx"] = hmtx.toByteArray(); outputTables["head"] = head
        outputTables["maxp"] = maxp; outputTables["hhea"] = sourceHhea
        outputTables["OS/2"] = os2; outputTables["post"] = post
        outputTables["name"] = buildNameTable(font, legalName(fontName), config)
        return assemble(outputTables)
    }

    private data class EncodedGlyph(val bytes: ByteArray, val bounds: GlyphBounds)

    private fun encodeGlyph(glyph: GlyphOutline): EncodedGlyph {
        if (glyph.contours.isEmpty()) return EncodedGlyph(ByteArray(0), GlyphBounds.EMPTY)
        val rounded = glyph.contours.map { contour -> Contour(contour.points.map { GlyphPoint(it.x.toFontInt().toDouble(), it.y.toFontInt().toDouble(), it.onCurve) }) }
        val bounds = GlyphBounds.of(rounded)
        val out = ByteArrayOutputStream()
        out.write16(glyph.contours.size)
        out.write16(bounds.minX.toFontInt()); out.write16(bounds.minY.toFontInt())
        out.write16(bounds.maxX.toFontInt()); out.write16(bounds.maxY.toFontInt())
        var total = 0
        rounded.forEach { contour ->
            total += contour.points.size
            require(total <= 65535) { "单个字形点数过多" }
            out.write16(total - 1)
        }
        out.write16(0)
        rounded.flatMap { it.points }.forEach { out.write(if (it.onCurve) 1 else 0) }
        var previous = 0
        rounded.flatMap { it.points }.forEach { point ->
            val x = point.x.toInt(); out.write16(x - previous); previous = x
        }
        previous = 0
        rounded.flatMap { it.points }.forEach { point ->
            val y = point.y.toInt(); out.write16(y - previous); previous = y
        }
        return EncodedGlyph(out.toByteArray(), bounds)
    }

    private fun legalName(input: String): String {
        var name = input.trim().ifBlank { "TypeForge Custom" }.take(48)
        listOf("LXGW", "霞鹜", "霞鶩", "落霞孤鹜", "落霞孤鶩").forEach { reserved ->
            name = name.replace(reserved, "Custom", ignoreCase = true)
        }
        return name.ifBlank { "TypeForge Custom" }
    }

    private fun buildNameTable(font: SfntFont, name: String, config: FontSettings): ByteArray {
        val copyright = readName(font, 0) ?: "Original font copyright and license are retained."
        val license = readName(font, 13) ?: "This derivative font is licensed under the SIL Open Font License 1.1."
        val licenseUrl = readName(font, 14) ?: "https://openfontlicense.org/"
        val ps = name.map { if (it.isLetterOrDigit() && it.code < 128) it else '-' }.joinToString("")
            .replace(Regex("-+"), "-").trim('-').ifBlank { "TypeForgeCustom" }.take(63)
        val values = linkedMapOf(
            0 to "$copyright\nModified with TypeForge. Reserved font names are not used for this derivative.",
            1 to name, 2 to "Regular", 3 to "$ps;TypeForge;${config.seed}", 4 to name,
            5 to "Version 1.000", 6 to ps, 13 to license, 14 to licenseUrl,
            16 to name, 17 to "Regular",
        )
        val records = values.entries.sortedBy { it.key }
        val strings = ByteArrayOutputStream()
        records.forEach { strings.write(it.value.toByteArray(Charsets.UTF_16BE)) }
        val out = ByteArrayOutputStream()
        out.write16(0); out.write16(records.size); out.write16(6 + records.size * 12)
        var offset = 0
        records.forEach { (id, value) ->
            val bytes = value.toByteArray(Charsets.UTF_16BE)
            out.write16(3); out.write16(1); out.write16(0x409); out.write16(id)
            out.write16(bytes.size); out.write16(offset); offset += bytes.size
        }
        out.write(strings.toByteArray())
        return out.toByteArray()
    }

    private fun readName(font: SfntFont, wantedId: Int): String? {
        val table = font.tableOrNull("name") ?: return null
        if (table.size < 6) return null
        val count = u16(table, 2); val storage = u16(table, 4)
        var fallback: String? = null
        for (i in 0 until count) {
            val p = 6 + i * 12
            if (p + 12 > table.size) break
            val platform = u16(table, p); val encoding = u16(table, p + 2)
            val id = u16(table, p + 6); val length = u16(table, p + 8); val offset = u16(table, p + 10)
            if (id != wantedId || storage + offset + length > table.size) continue
            val value = if (platform == 3 || platform == 0) String(table, storage + offset, length, Charsets.UTF_16BE)
            else String(table, storage + offset, length, Charsets.ISO_8859_1)
            if (platform == 3 && (encoding == 1 || encoding == 10)) return value
            if (fallback == null) fallback = value
        }
        return fallback
    }

    private fun assemble(tables: Map<String, ByteArray>): ByteArray {
        val sorted = tables.entries.sortedBy { it.key }
        val count = sorted.size
        var searchRange = 1; var selector = 0
        while (searchRange * 2 <= count) { searchRange *= 2; selector++ }
        searchRange *= 16
        val rangeShift = count * 16 - searchRange
        val out = ByteArrayOutputStream()
        out.write32(0x00010000); out.write16(count); out.write16(searchRange); out.write16(selector); out.write16(rangeShift)
        var offset = 12 + count * 16
        val records = sorted.map { (tag, data) ->
            val record = intArrayOf(checksum(data), offset, data.size)
            offset += (data.size + 3) and 3.inv()
            Triple(tag, data, record)
        }
        records.forEach { (tag, _, record) ->
            val tagBytes = tag.padEnd(4).take(4).toByteArray(Charsets.US_ASCII)
            out.write(tagBytes); out.write32(record[0]); out.write32(record[1]); out.write32(record[2])
        }
        var headDataOffset = -1
        records.forEach { (tag, data, record) ->
            if (tag == "head") headDataOffset = out.size() + 8
            out.write(data)
            repeat((4 - data.size % 4) % 4) { out.write(0) }
        }
        val result = out.toByteArray()
        if (headDataOffset >= 0) {
            val adjustment = (0xB1B0AFBAL - checksum(result)).toInt()
            put32(result, headDataOffset, adjustment)
        }
        return result
    }

    private fun checksum(data: ByteArray): Int {
        var sum = 0L
        var index = 0
        while (index + 4 <= data.size) { sum = (sum + u32(data, index)) and 0xffffffffL; index += 4 }
        if (index < data.size) {
            var tail = 0L
            for (i in 0 until 4) tail = (tail shl 8) or (if (index + i < data.size) data[index + i].toLong() and 255 else 0)
            sum = (sum + tail) and 0xffffffffL
        }
        return sum.toInt()
    }
}

private fun ByteArrayOutputStream.write16(value: Int) { write((value ushr 8) and 255); write(value and 255) }
private fun ByteArrayOutputStream.write32(value: Int) {
    write((value ushr 24) and 255); write((value ushr 16) and 255)
    write((value ushr 8) and 255); write(value and 255)
}
