package com.morefux.typeforge.export

import java.io.ByteArrayOutputStream
import java.io.OutputStream
import java.security.SecureRandom
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.UUID
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream

/**
 * Writes vendor-correct theme packages. Deliberately free of Android dependencies so the whole
 * archive layout (entry names, XML roots, font paths, preview names) can be unit-tested on the JVM.
 *
 * References:
 *  - Huawei theme specification: HwTheme description.xml, ASCII-only package name, fonts/DroidSansChinese.ttf
 *  - HONOR theme production standards: HnTheme description.xml (.hnt)
 *  - Xiaomi MIUI/HyperOS font MTZ: theme description with uiVersion, fonts/Roboto-Regular.ttf, preview_fonts_*
 *  - ColorOS: themeInfo.xml (OplusSmartPhoneThemeInfo) with a nested "fonts" module
 *  - OriginOS: 9-digit id/id3/uid, zh_CN/en_US titles, fonts/<display name>.ttf
 */
object ThemePackageWriter {

    const val GENERIC = 0
    const val HUAWEI = 1
    const val HONOR_HNT = 2
    const val HONOR_HWT = 3
    const val XIAOMI_MTZ = 4
    const val HYPEROS_MTZ = 5
    const val COLOROS = 6
    const val ORIGINOS = 7

    fun write(
        kind: Int,
        title: String,
        fontBytes: ByteArray,
        previewPng: ByteArray,
        previewJpeg: ByteArray,
        output: OutputStream,
        editorVersion: String = "16000",
        nowMillis: Long = System.currentTimeMillis(),
    ) {
        when (kind) {
            GENERIC -> output.use { it.write(fontBytes) }
            HUAWEI -> ZipOutputStream(output.buffered()).use { zip ->
                val cn = cleanName(title, "TypeForge 字体")
                val en = englishTitle(title)
                put(zip, "description.xml", huaweiDescription(en, cn).toByteArray(Charsets.UTF_8))
                put(zip, "fonts/DroidSansChinese.ttf", fontBytes)
                put(zip, "fonts/pic_font_default.jpg", previewJpeg)
                put(zip, "preview/preview_fonts_0_50.png", previewPng)
                put(zip, "icons", emptyZip())
                zip.finish()
            }
            HONOR_HNT, HONOR_HWT -> ZipOutputStream(output.buffered()).use { zip ->
                val cn = cleanName(title, "TypeForge 字体")
                val en = englishTitle(title)
                val xml = if (kind == HONOR_HNT) honorHntDescription(en, cn) else honorHwtDescription(en, cn)
                put(zip, "description.xml", xml.toByteArray(Charsets.UTF_8))
                put(zip, "fonts/DroidSansChinese.ttf", fontBytes)
                put(zip, "fonts/pic_font_default.jpg", previewJpeg)
                put(zip, "preview/preview_fonts_0_50.png", previewPng)
                put(zip, "icons", emptyZip())
                zip.finish()
            }
            XIAOMI_MTZ, HYPEROS_MTZ -> ZipOutputStream(output.buffered()).use { zip ->
                val cn = cleanName(title, "TypeForge 字体")
                val en = englishTitle(title)
                put(zip, "description.xml", miuiDescription(en, cn, if (kind == HYPEROS_MTZ) "15" else "12").toByteArray(Charsets.UTF_8))
                // HyperOS reads Roboto-Regular.ttf; MIUI 12-14 reads Arial.ttf; both use DroidSansFallback.ttf.
                put(zip, "fonts/Roboto-Regular.ttf", fontBytes)
                put(zip, "fonts/Arial.ttf", fontBytes)
                put(zip, "fonts/DroidSansFallback.ttf", fontBytes)
                put(zip, "preview/preview_fonts_0.jpg", previewJpeg)
                put(zip, "preview/preview_fonts_small_0.jpg", previewJpeg)
                zip.finish()
            }
            COLOROS -> ZipOutputStream(output.buffered()).use { zip ->
                val cn = cleanName(title, "TypeForge 字体")
                val uuid = UUID.nameUUIDFromBytes("TypeForge:$cn:$nowMillis".toByteArray(Charsets.UTF_8)).toString().replace("-", "").uppercase(Locale.ROOT)
                val editor = if (Regex("[0-9]{4,6}").matches(editorVersion)) editorVersion else "16000"
                put(zip, "themeInfo.xml", colorOsThemeInfo(cn, uuid, editor, nowMillis).toByteArray(Charsets.UTF_8))
                val module = ByteArrayOutputStream().also { bos ->
                    ZipOutputStream(bos).use { inner ->
                        put(inner, "fonts/Roboto.ttf", fontBytes)
                        put(inner, "fonts/Roboto-Regular.ttf", fontBytes)
                        put(inner, "fonts/DroidSansFallback.ttf", fontBytes)
                        inner.finish()
                    }
                }.toByteArray()
                put(zip, "fonts", module)
                put(zip, "picture/res/drawable-xxhdpi/preview_lock.png", previewPng)
                put(zip, "picture/res/drawable-xxhdpi/preview_menu.png", previewPng)
                put(zip, "picture/res/drawable-xxhdpi/preview_third.png", previewPng)
                put(zip, "picture/res/drawable-xxhdpi/thumbnail.png", previewPng)
                zip.finish()
            }
            ORIGINOS -> ZipOutputStream(output.buffered()).use { zip ->
                val cn = cleanName(title, "TypeForge字体")
                val en = englishTitle(title)
                val id = (100_000_000L + Math.floorMod(nowMillis, 899_999_999L)).toString()
                put(zip, "description.xml", originOsDescription(id, en, cn, nowMillis).toByteArray(Charsets.UTF_8))
                // OriginOS requires the font file name to equal the zh_CN display title.
                put(zip, "fonts/$cn.ttf", fontBytes)
                put(zip, "preview/preview_fonts_0.jpg", previewJpeg)
                put(zip, "preview/preview_fonts_small_0.png", previewPng)
                put(zip, "thumb/preview_fonts_small_1.jpg", previewJpeg)
                zip.finish()
            }
            else -> output.use { it.write(fontBytes) }
        }
    }

    /** ASCII, path-safe package stem used for the exported theme file name. */
    fun asciiStem(name: String): String {
        val cleaned = name.replace(Regex("[^A-Za-z0-9]+"), "_").trim('_').take(32)
        return cleaned.ifBlank { "Font_" + Integer.toHexString(name.hashCode()).uppercase(Locale.ROOT) }
    }

    fun exportFileName(title: String, packageTag: String, extension: String): String =
        "TypeForge_${asciiStem(title)}_$packageTag.$extension"

    private fun cleanName(name: String, fallback: String): String =
        name.trim().replace(Regex("[\\\\/:*?\"<>|\\p{Cntrl}]"), "_").trim('.').take(40).ifBlank { fallback }

    private fun englishTitle(name: String): String {
        val ascii = name.map { if (it.code in 32..126 && it != '<' && it != '>' && it != '&') it else ' ' }
            .joinToString("").replace(Regex("\\s+"), " ").trim().take(40)
        return ascii.ifBlank { "TypeForge Font" }
    }

    private fun xml(value: String) = value.replace("&", "&amp;").replace("<", "&lt;").replace(">", "&gt;")
        .replace("\"", "&quot;").replace("'", "&apos;")

    private fun cdata(value: String) = "<![CDATA[" + value.replace("]]>", "]]]]><![CDATA[>") + "]]>"

    internal fun huaweiDescription(en: String, cn: String) = buildString {
        append("<?xml version=\"1.0\" encoding=\"UTF-8\"?>\n<HwTheme>\n")
        append("  <title>").append(xml(en)).append("</title>\n")
        append("  <title-cn>").append(xml(cn)).append("</title-cn>\n")
        append("  <author>TypeForge</author>\n")
        append("  <designer>TypeForge</designer>\n")
        append("  <screen>FHD+</screen>\n")
        append("  <version>11.0.0</version>\n")
        append("  <font>").append(xml(en)).append("</font>\n")
        append("  <font-cn>").append(xml(cn)).append("</font-cn>\n")
        append("  <transition>None</transition>\n")
        append("  <type>font</type>\n")
        append("</HwTheme>\n")
    }

    /** Honor HNT (MagicOS 6+): HnTheme with the current extra JSON used by MagicOS 8/9. */
    internal fun honorHntDescription(en: String, cn: String): String {
        val extra = "{\"extraContentFlag\":\"0\",\"zh\":{\"title\":\"${js(cn, en)}\",\"briefInfo\":\"TypeForge 字体主题\"},\"en\":{\"title\":\"${js(en, en)}\",\"briefInfo\":\"Font theme by TypeForge\"}}"
        return buildString {
            append("<?xml version=\"1.0\" encoding=\"UTF-8\"?>\n<HnTheme>\n")
            append("  <title>").append(xml(cn)).append("</title>\n")
            append("  <designer>TypeForge</designer>\n")
            append("  <version>8.0.0</version>\n")
            append("  <briefInfo>TypeForge 生成的字体主题</briefInfo>\n")
            append("  <extra>").append(xml(extra)).append("</extra>\n")
            append("</HnTheme>\n")
        }
    }

    /** Legacy Honor (Magic UI / MagicOS 6/7) uses the Huawei-derived HWT engine. */
    internal fun honorHwtDescription(en: String, cn: String) = buildString {
        append("<?xml version=\"1.0\" encoding=\"UTF-8\"?>\n<HwTheme>\n")
        append("  <title>").append(xml(en)).append("</title>\n")
        append("  <title-cn>").append(xml(cn)).append("</title-cn>\n")
        append("  <author>TypeForge</author>\n")
        append("  <designer>TypeForge</designer>\n")
        append("  <screen>FHD</screen>\n")
        append("  <version>10.0.0</version>\n")
        append("  <font>").append(xml(en)).append("</font>\n")
        append("  <font-cn>").append(xml(cn)).append("</font-cn>\n")
        append("  <transition>None</transition>\n")
        append("  <type>font</type>\n")
        append("</HwTheme>\n")
    }

    private fun js(value: String, fallback: String): String {
        val v = value.replace("\\", "\\\\").replace("\"", "\\\"").replace("\n", " ")
        return v.ifBlank { fallback }
    }

    internal fun miuiDescription(en: String, cn: String, uiVersion: String) = buildString {
        append("<?xml version=\"1.0\" encoding=\"UTF-8\"?>\n<theme>\n")
        append("  <version>1.0</version>\n")
        append("  <uiVersion>").append(uiVersion).append("</uiVersion>\n")
        append("  <miuiAdapterVersion>3.2</miuiAdapterVersion>\n")
        append("  <author>TypeForge</author>\n")
        append("  <designer>TypeForge</designer>\n")
        append("  <title>").append(cdata(cn)).append("</title>\n")
        append("  <description>").append(cdata("TypeForge 生成的字体主题")).append("</description>\n")
        append("  <titles>\n    <title locale=\"zh_CN\">").append(cdata(cn)).append("</title>\n    <title locale=\"en_US\">").append(cdata(en)).append("</title>\n  </titles>\n")
        append("  <authors>\n    <author locale=\"zh_CN\">TypeForge</author>\n    <author locale=\"en_US\">TypeForge</author>\n  </authors>\n")
        append("  <designers>\n    <designer locale=\"zh_CN\">TypeForge</designer>\n    <designer locale=\"en_US\">TypeForge</designer>\n  </designers>\n")
        append("  <descriptions>\n    <description locale=\"zh_CN\">").append(cdata("TypeForge 生成的字体主题")).append("</description>\n    <description locale=\"en_US\">Font theme generated by TypeForge</description>\n  </descriptions>\n")
        append("</theme>\n")
    }

    internal fun colorOsThemeInfo(title: String, uuid: String, editorVersion: String, nowMillis: Long): String {
        val time = SimpleDateFormat("yyyy-MM-dd HH:mm:ss", Locale.US).format(Date(nowMillis))
        return buildString {
            append("<?xml version=\"1.0\" encoding=\"utf-8\" standalone=\"yes\"?>\n<OplusSmartPhoneThemeInfo>\n")
            append("  <Author>TypeForge</Author>\n")
            append("  <Summary>").append(xml(title)).append("</Summary>\n")
            append("  <Description>").append(xml("TypeForge 生成的字体主题")).append("</Description>\n")
            append("  <EditorVersion>").append(editorVersion).append("</EditorVersion>\n")
            append("  <LastModifyTime>").append(time).append("</LastModifyTime>\n")
            append("  <IsGlobalTheme>0</IsGlobalTheme>\n")
            append("  <UUID>").append(uuid).append("</UUID>\n")
            append("  <PackageName>").append(uuid).append("</PackageName>\n")
            append("  <StandardVersion>1</StandardVersion>\n")
            append("  <VersionName>1.0.0</VersionName>\n")
            append("  <VersionCode>1</VersionCode>\n")
            append("  <disableLockPictorial>1</disableLockPictorial>\n")
            append("  <enableLauncherApplyEffect>1</enableLauncherApplyEffect>\n")
            append("  <packageInfo>\n    <package name=\"fonts\" version=\"001\"/>\n  </packageInfo>\n")
            append("  <resolutionInfo>\n    <resolution>2400*1080</resolution>\n    <resolution>1920*1080</resolution>\n  </resolutionInfo>\n")
            append("  <AutoGenerate>0</AutoGenerate>\n")
            append("</OplusSmartPhoneThemeInfo>\n")
        }
    }

    internal fun originOsDescription(id: String, en: String, cn: String, nowMillis: Long) = buildString {
        append("<?xml version=\"1.0\" encoding=\"UTF-8\"?>\n<theme>\n")
        append("  <id>").append(id).append("</id>\n")
        append("  <id3>").append(id).append("</id3>\n")
        append("  <uid>").append(id).append("</uid>\n")
        append("  <edition>2</edition>\n")
        append("  <version>3.0</version>\n")
        append("  <titles>\n    <title locale=\"zh_CN\">").append(cdata(cn)).append("</title>\n    <title locale=\"en_US\">").append(cdata(en)).append("</title>\n  </titles>\n")
        append("  <authors>\n    <author locale=\"zh_CN\">TypeForge</author>\n    <author locale=\"en_US\">TypeForge</author>\n  </authors>\n")
        append("  <designers>\n    <designer locale=\"zh_CN\">TypeForge</designer>\n    <designer locale=\"en_US\">TypeForge</designer>\n  </designers>\n")
        append("  <descriptions>\n    <description locale=\"zh_CN\">TypeForge 字体主题</description>\n    <description locale=\"en_US\">Font theme generated by TypeForge</description>\n  </descriptions>\n")
        append("  <tool locale=\"zh_CN\">03</tool>\n  <toolversion>03v4.0.0</toolversion>\n")
        append("  <time>").append(nowMillis).append("</time>\n")
        append("</theme>\n")
    }

    private fun put(zip: ZipOutputStream, path: String, bytes: ByteArray) {
        zip.putNextEntry(ZipEntry(path))
        zip.write(bytes)
        zip.closeEntry()
    }

    private fun emptyZip(): ByteArray = ByteArrayOutputStream().also { bos ->
        ZipOutputStream(bos).use { it.finish() }
    }.toByteArray()

    private val random = SecureRandom()

    fun randomHex(bytes: Int): String {
        val data = ByteArray(bytes)
        random.nextBytes(data)
        return data.joinToString("") { String.format("%02X", it) }
    }
}