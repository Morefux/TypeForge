package com.morefux.typeforge.font

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

class FontTransformerTest {
    private fun source(): SfntFont {
        val file = File("src/main/assets/fonts/base.ttf")
        return SfntFont(file.readBytes())
    }

    private fun calligraphy(): CalligraphyFonts = CalligraphyFonts(
        running = SfntFont(File("src/main/assets/fonts/xing.ttf").readBytes()),
        grass = SfntFont(File("src/main/assets/fonts/cao.ttf").readBytes()),
    )

    @Test
    fun chineseAndCompositeGlyphsAreReadable() {
        val font = source()
        val chinese = font.glyphForCodePoint('字'.code)
        val latin = font.glyphForCodePoint('A'.code)
        assertTrue("Chinese cmap should be available", chinese > 0)
        assertTrue(latin > 0)
        assertTrue(font.outline(chinese).contours.isNotEmpty())
        assertTrue(font.outline(latin).contours.isNotEmpty())
    }

    @Test
    fun disabledRandomEffectsKeepOriginalOutline() {
        val font = source()
        val gid = font.glyphForCodePoint('字'.code)
        val original = font.outline(gid)
        val transformed = GlyphTransformer(font, FontSettings()).transform(gid)
        assertEquals(original.advance, transformed.advance, 0.0)
        assertEquals(original.contours.size, transformed.contours.size)
        original.contours.zip(transformed.contours).forEach { (a, b) ->
            assertEquals(a.points.size, b.points.size)
            a.points.zip(b.points).forEach { point ->
                assertEquals(point.first.x, point.second.x, 0.0001)
                assertEquals(point.first.y, point.second.y, 0.0001)
                assertEquals(point.first.onCurve, point.second.onCurve)
            }
        }
    }

    @Test
    fun userRandomSlidersAreDeterministicAndChangeOutlines() {
        val font = source()
        val settings = FontSettings(
            strokeJitter = 45f, jitterSmoothness = 70f,
            randomSlant = 8f, randomRotation = 75f, rotationLimit = 15f, seed = 2468,
        )
        val gid = font.glyphForCodePoint('字'.code)
        val first = GlyphTransformer(font, settings).transform(gid)
        val second = GlyphTransformer(font, settings).transform(gid)
        assertEquals(first, second)
        assertNotEquals(font.outline(gid), first)
        val map = settings.toMap()
        assertEquals(settings, FontSettings.fromMap(map))
    }

    @Test
    fun individualRandomControlsAreEffective() {
        val font = source()
        val glyphIds = listOf('字', 'A', '永', '体').map { font.glyphForCodePoint(it.code) }
        val cases = listOf(
            FontSettings(randomRotation = 100f, rotationLimit = 15f, seed = 2468),
            FontSettings(randomSlant = 20f, seed = 2468),
            FontSettings(baselineJitter = 100f, seed = 2468),
            FontSettings(sizeJitter = 100f, seed = 2468),
            FontSettings(strokeJitter = 100f, jitterSmoothness = 0f, seed = 2468),
        )
        cases.forEach { settings ->
            val changed = glyphIds.any { gid ->
                font.outline(gid) != GlyphTransformer(font, settings).transform(gid)
            }
            assertTrue("random control should change at least one glyph: $settings", changed)
        }
    }

    @Test
    fun chineseCursiveConnectsStrokesInOrderAndIsDeterministic() {
        val font = source()
        val calligraphy = calligraphy()
        val gid = font.glyphForCodePoint('永'.code)
        val settings = FontSettings(
            connection = 85f, cursiveAmount = 80f,
            junctionSeparation = 35f, strokeFineness = 75f, seed = 2026,
        )
        val first = GlyphTransformer(font, settings, calligraphy).transform(gid)
        val second = GlyphTransformer(font, settings, calligraphy).transform(gid)
        assertEquals(first, second)
        assertTrue(first.contours.size > font.outline(gid).contours.size)
        assertTrue(first.contours.any { contour ->
            contour.points.size >= 18 && contour.points.size % 2 == 0 && contour.points.all { it.onCurve }
        })

        val regular = GlyphTransformer(font, settings.copy(cursiveAmount = 0f), calligraphy).transform(gid)
        val wild = GlyphTransformer(font, settings.copy(cursiveAmount = 100f), calligraphy).transform(gid)
        assertNotEquals(regular, wild)

        val coarse = GlyphTransformer(font, settings.copy(strokeFineness = 10f), calligraphy).transform(gid)
        val sharp = GlyphTransformer(font, settings.copy(strokeFineness = 100f), calligraphy).transform(gid)
        assertNotEquals(coarse, sharp)

        val joined = GlyphTransformer(font, settings.copy(junctionSeparation = 0f), calligraphy).transform(gid)
        val split = GlyphTransformer(font, settings.copy(junctionSeparation = 90f), calligraphy).transform(gid)
        assertNotEquals(joined, split)
    }

    @Test
    fun calligraphyChangesContinuouslyWithoutThresholdJumps() {
        val font = source()
        val calligraphy = calligraphy()
        val gid = font.glyphForCodePoint('永'.code)
        val outlines = (0..100).map { value ->
            GlyphTransformer(
                font,
                FontSettings(cursiveAmount = value.toFloat(), hairlineEnabled = false),
                calligraphy,
            ).transform(gid)
        }
        assertEquals(font.outline(gid).contours.size, outlines.first().contours.size)
        outlines.zipWithNext().forEach { (a, b) ->
            assertEquals(a.contours.size, b.contours.size)
            val pa = a.contours.flatMap { it.points }
            val pb = b.contours.flatMap { it.points }
            val largestMove = pa.zip(pb).maxOf { point ->
                kotlin.math.hypot(point.first.x - point.second.x, point.first.y - point.second.y)
            }
            println("adjacent move at ${outlines.indexOf(a)}: $largestMove")
            assertTrue("adjacent values must not jump: $largestMove", largestMove < font.unitsPerEm * 0.18)
        }
    }

    @Test
    fun connectionFinenessAndSeparationAloneAreEffective() {
        val font = source()
        val calligraphy = calligraphy()
        val gid = font.glyphForCodePoint('永'.code)
        val base = font.outline(gid)

        val connected = GlyphTransformer(
            font,
            FontSettings(connection = 70f, hairlineEnabled = true),
            calligraphy,
        ).transform(gid)
        assertTrue(connected.contours.size > base.contours.size)

        val defaultFineness = GlyphTransformer(font, FontSettings(), calligraphy).transform(gid)
        val coarse = GlyphTransformer(font, FontSettings(strokeFineness = 10f), calligraphy).transform(gid)
        val sharp = GlyphTransformer(font, FontSettings(strokeFineness = 100f), calligraphy).transform(gid)
        val defaultBounds = GlyphBounds.of(defaultFineness.contours)
        val baseBounds = GlyphBounds.of(base.contours)
        assertEquals(base.contours.size, defaultFineness.contours.size)
        assertEquals(base.advance, defaultFineness.advance, 1.0)
        assertEquals(baseBounds.minX, defaultBounds.minX, 30.0)
        assertEquals(baseBounds.minY, defaultBounds.minY, 30.0)
        assertEquals(baseBounds.maxX, defaultBounds.maxX, 30.0)
        assertEquals(baseBounds.maxY, defaultBounds.maxY, 30.0)
        assertNotEquals(defaultFineness, coarse)
        assertNotEquals(coarse, sharp)

        val joined = GlyphTransformer(font, FontSettings(junctionSeparation = 0f), calligraphy).transform(gid)
        val split = GlyphTransformer(font, FontSettings(junctionSeparation = 90f), calligraphy).transform(gid)
        assertNotEquals(joined, split)
    }

    @Test
    fun bundledCalligraphySourcesAreDeterministicAndManualModeLocksSource() {
        val font = source()
        val calligraphy = calligraphy()
        val gid = font.glyphForCodePoint('永'.code)
        val runningSettings = FontSettings(cursiveAmount = 50f, hairlineEnabled = false)
        val first = GlyphTransformer(font, runningSettings, calligraphy).transform(gid)
        val second = GlyphTransformer(font, runningSettings, calligraphy).transform(gid)
        assertEquals(first, second)
        assertNotEquals(font.outline(gid), first)

        val grassSettings = FontSettings(cursiveAmount = 90f, hairlineEnabled = false)
        val grass = GlyphTransformer(font, grassSettings, calligraphy).transform(gid)
        assertNotEquals(first, grass)

        val manual = FontSettings(calligraphyMode = 3, cursiveAmount = 0f, hairlineEnabled = false)
        val expectedSource = GlyphTransformer(font, manual, calligraphy).transform(gid)
        assertEquals(expectedSource, GlyphTransformer(font, manual, calligraphy).transform(gid))
    }

    @Test
    fun exportedFontCanBeParsedAgain() {
        val font = source()
        val settings = FontSettings(
            slant = 7f, width = 94f, stroke = 12f, connection = 100f,
            cursiveAmount = 100f, junctionSeparation = 30f, strokeFineness = 80f,
            strokeJitter = 18f, randomSlant = 4f, randomRotation = 60f, rotationLimit = 12f,
            baselineJitter = 15f, sizeJitter = 12f, seed = 2026,
        )
        val output = FontTransformer.export(font, settings, "TypeForge 测试字体", calligraphy())
        assertTrue(output.size > 1_000_000)
        assertTrue(SfntFont.isSfnt(output))
        val generated = SfntFont(output)
        assertEquals(font.numGlyphs, generated.numGlyphs)
        assertEquals(font.unitsPerEm, generated.unitsPerEm)
        for (text in listOf("字", "体", "A", "g", "1", "，")) {
            val cp = text.codePointAt(0)
            val gid = generated.glyphForCodePoint(cp)
            assertTrue("missing $text", gid > 0)
            generated.outline(gid)
        }
        val target = File("build/test-output/TypeForge-random.ttf")
        target.parentFile.mkdirs()
        target.writeBytes(output)
        println("Validated font: ${target.absolutePath} (${output.size} bytes)")
    }
}
