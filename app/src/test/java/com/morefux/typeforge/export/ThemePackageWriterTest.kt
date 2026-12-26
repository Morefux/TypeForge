package com.morefux.typeforge.export

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.util.zip.ZipEntry
import java.util.zip.ZipInputStream

class ThemePackageWriterTest {

    private val font = "FAKEFONT".toByteArray()
    private val png = "FAKEPNG".toByteArray()
    private val jpg = "FAKEJPG".toByteArray()
    private val time = 1_700_000_000_000L

    private fun zipEntries(bytes: ByteArray): Map<String, ByteArray> {
        val map = linkedMapOf<String, ByteArray>()
        ZipInputStream(ByteArrayInputStream(bytes)).use { input ->
            while (true) {
                val entry: ZipEntry = input.nextEntry ?: break
                map[entry.name] = input.readBytes()
                input.closeEntry()
            }
        }
        return map
    }

    private fun build(kind: Int, title: String = "测试字体 Test"): Map<String, ByteArray> {
        val out = ByteArrayOutputStream()
        ThemePackageWriter.write(kind, title, font, png, jpg, out, "16000", time)
        return zipEntries(out.toByteArray())
    }

    @Test
    fun huaweiFollowsOfficialLayout() {
        val entries = build(ThemePackageWriter.HUAWEI)
        assertTrue(entries.containsKey("description.xml"))
        assertTrue(entries.containsKey("fonts/DroidSansChinese.ttf"))
        assertTrue(entries.containsKey("fonts/pic_font_default.jpg"))
        assertTrue(entries.containsKey("preview/preview_fonts_0_50.png"))
        assertTrue(entries.containsKey("icons"))
        entries.keys.forEach { assertTrue("non-ASCII entry: $it", it.all { c -> c.code in 32..126 }) }
        val xml = String(entries.getValue("description.xml"), Charsets.UTF_8)
        assertTrue(xml.contains("<HwTheme>"))
        assertTrue(xml.contains("<type>font</type>"))
        assertTrue(xml.contains("<font-cn>测试字体 Test</font-cn>"))
        assertTrue(xml.contains("<screen>FHD+</screen>"))
    }

    @Test
    fun honorHntUsesHnThemeAndExtra() {
        val entries = build(ThemePackageWriter.HONOR_HNT)
        assertTrue(entries.containsKey("fonts/DroidSansChinese.ttf"))
        val xml = String(entries.getValue("description.xml"), Charsets.UTF_8)
        assertTrue(xml.contains("<HnTheme>"))
        assertFalse(xml.contains("<HwTheme>"))
        assertTrue(xml.contains("<extra>"))
        assertTrue(xml.contains("extraContentFlag"))
        assertTrue(xml.contains("<title>测试字体 Test</title>"))
        val extra = xml.substringAfter("<extra>").substringBefore("</extra>").replace("&quot;", "\"")
        assertTrue("zh title in extra must be the Chinese title", extra.contains("\"zh\":{\"title\":\"测试字体 Test\""))
    }

    @Test
    fun honorLegacyUsesHwTheme() {
        val xml = String(build(ThemePackageWriter.HONOR_HWT).getValue("description.xml"), Charsets.UTF_8)
        assertTrue(xml.contains("<HwTheme>"))
        assertTrue(xml.contains("<type>font</type>"))
    }

    @Test
    fun xiaomiMtzContainsRobotoAndBothPreviews() {
        for (kind in listOf(ThemePackageWriter.XIAOMI_MTZ, ThemePackageWriter.HYPEROS_MTZ)) {
            val entries = build(kind)
            assertTrue(entries.containsKey("description.xml"))
            assertTrue(entries.containsKey("fonts/Roboto-Regular.ttf"))
            assertTrue(entries.containsKey("fonts/DroidSansFallback.ttf"))
            assertTrue(entries.containsKey("preview/preview_fonts_0.jpg"))
            assertTrue(entries.containsKey("preview/preview_fonts_small_0.jpg"))
            val xml = String(entries.getValue("description.xml"), Charsets.UTF_8)
            assertTrue(xml.contains("<theme>"))
            assertTrue(xml.contains("<uiVersion>15</uiVersion>") xor xml.contains("<uiVersion>12</uiVersion>"))
            assertTrue(xml.contains("miuiAdapterVersion"))
            assertTrue(xml.contains("locale=\"zh_CN\""))
        }
    }

    @Test
    fun colorOsUsesThemeInfoAndNestedFontsModule() {
        val entries = build(ThemePackageWriter.COLOROS)
        assertFalse(entries.containsKey("description.xml"))
        assertTrue(entries.containsKey("themeInfo.xml"))
        assertTrue(entries.containsKey("fonts"))
        val inner = zipEntries(entries.getValue("fonts"))
        assertTrue(inner.containsKey("fonts/Roboto.ttf"))
        assertTrue(inner.containsKey("fonts/Roboto-Regular.ttf"))
        assertTrue(inner.containsKey("fonts/DroidSansFallback.ttf"))
        assertTrue(entries.containsKey("picture/res/drawable-xxhdpi/preview_lock.png"))
        assertTrue(entries.containsKey("picture/res/drawable-xxhdpi/preview_menu.png"))
        assertTrue(entries.containsKey("picture/res/drawable-xxhdpi/preview_third.png"))
        val xml = String(entries.getValue("themeInfo.xml"), Charsets.UTF_8)
        assertTrue(xml.contains("<OplusSmartPhoneThemeInfo>"))
        assertTrue(xml.contains("<EditorVersion>16000</EditorVersion>"))
        assertTrue(xml.contains("<package name=\"fonts\" version=\"001\"/>"))
        val uuid = Regex("<UUID>([0-9A-F]{32})</UUID>").find(xml)!!.groupValues[1]
        assertTrue(xml.contains("<PackageName>$uuid</PackageName>"))
        assertTrue(xml.contains("<resolutionInfo>"))
    }

    @Test
    fun originOsRequiresMatchingIdsBilingualTitlesAndMatchingFontName() {
        val entries = build(ThemePackageWriter.ORIGINOS)
        assertTrue(entries.containsKey("fonts/测试字体 Test.ttf"))
        assertTrue(entries.containsKey("preview/preview_fonts_0.jpg"))
        assertTrue(entries.containsKey("preview/preview_fonts_small_0.png"))
        assertTrue(entries.containsKey("thumb/preview_fonts_small_1.jpg"))
        val xml = String(entries.getValue("description.xml"), Charsets.UTF_8)
        val id = Regex("<id>(\\d{9})</id>").find(xml)!!.groupValues[1]
        assertTrue(xml.contains("<id3>$id</id3>"))
        assertTrue(xml.contains("<uid>$id</uid>"))
        assertFalse(xml.contains("DroidSansChinese"))
        assertTrue(xml.contains("<edition>2</edition>"))
        assertTrue(xml.contains("<title locale=\"zh_CN\"><![CDATA[测试字体 Test]]></title>"))
        assertTrue(xml.contains("<title locale=\"en_US\"><![CDATA[Test]]></title>"))
    }

    @Test
    fun fileNamesAreAsciiAndDifferPerBrand() {
        val names = ThemeProfile.values().map { ThemeExporter.exportFileName("测试字体 Test", it) }
        names.forEach { assertTrue("non-ASCII: $it", it.all { c -> c.code in 32..126 }) }
        assertEquals(names.size, names.toSet().size)
        assertEquals("TypeForge_Test_Huawei_HWT.hwt", ThemeExporter.exportFileName("测试字体 Test", ThemeProfile.HUAWEI))
        assertEquals("TypeForge_Test_Xiaomi_HyperOS_MTZ.mtz", ThemeExporter.exportFileName("测试字体 Test", ThemeProfile.HYPEROS))
        assertEquals("TypeForge_Test_vivo_OriginOS_ITZ.itz", ThemeExporter.exportFileName("测试字体 Test", ThemeProfile.VIVO))
        assertTrue(names.none { it.contains("..") || it.contains("/") })
    }

    @Test
    fun chineseOnlyNameFallsBackToStableAsciiStem() {
        val name = ThemeExporter.exportFileName("纯中文名字", ThemeProfile.HUAWEI)
        assertTrue(name.startsWith("TypeForge_Font_"))
        assertEquals(name, ThemeExporter.exportFileName("纯中文名字", ThemeProfile.HUAWEI))
    }

    @Test
    fun honorSwitchesFormatByMagicOsVersionAndAndroidApi() {
        // MagicUI 2-5 (Android 8-11) and pre-MagicUI Honor EMUI all stay on HWT.
        assertEquals(ThemeProfile.HONOR_HWT, ThemeVersionPolicy.honor(26, "2.0"))
        assertEquals(ThemeProfile.HONOR_HWT, ThemeVersionPolicy.honor(28, "3.1.0"))
        assertEquals(ThemeProfile.HONOR_HWT, ThemeVersionPolicy.honor(29, "4.0"))
        assertEquals(ThemeProfile.HONOR_HWT, ThemeVersionPolicy.honor(30, "5.0"))
        assertEquals(ThemeProfile.HONOR_HWT, ThemeVersionPolicy.honor(28, ""))
        assertEquals(ThemeProfile.HONOR_HWT, ThemeVersionPolicy.honor(31, "6.0"))
        assertEquals(ThemeProfile.HONOR_HWT, ThemeVersionPolicy.honor(33, "7.0"))
        assertEquals(ThemeProfile.HONOR_HNT, ThemeVersionPolicy.honor(34, "8.0.0"))
        assertEquals(ThemeProfile.HONOR_HNT, ThemeVersionPolicy.honor(35, "9.0"))
        // Explicit vendor version wins over the Android API fallback.
        assertEquals(ThemeProfile.HONOR_HWT, ThemeVersionPolicy.honor(34, "7.0"))
        assertEquals(ThemeProfile.HONOR_HNT, ThemeVersionPolicy.honor(33, "8.0"))
        // Property unavailable: Android 14+ means HNT, Android 13 and below means HWT.
        assertEquals(ThemeProfile.HONOR_HWT, ThemeVersionPolicy.honor(33, ""))
        assertEquals(ThemeProfile.HONOR_HNT, ThemeVersionPolicy.honor(34, ""))
    }

    @Test
    fun xiaomiSwitchesFormatByHyperOsOrMiuiVersion() {
        assertEquals(ThemeProfile.HYPEROS, ThemeVersionPolicy.xiaomi(33, "OS1.0", "V14"))
        assertEquals(ThemeProfile.HYPEROS, ThemeVersionPolicy.xiaomi(31, "OS2.0", ""))
        assertEquals(ThemeProfile.XIAOMI, ThemeVersionPolicy.xiaomi(33, "", "V14"))
        assertEquals(ThemeProfile.XIAOMI, ThemeVersionPolicy.xiaomi(34, "", "V14"))
        assertEquals(ThemeProfile.XIAOMI, ThemeVersionPolicy.xiaomi(33, "", ""))
        assertEquals(ThemeProfile.HYPEROS, ThemeVersionPolicy.xiaomi(34, "", ""))
    }
}