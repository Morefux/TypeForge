package com.morefux.typeforge.export

import android.content.Context
import android.content.Intent
import android.graphics.Bitmap
import android.net.Uri
import android.os.Build
import android.provider.Settings
import com.morefux.typeforge.data.FontProject
import com.morefux.typeforge.font.CalligraphyFontProvider
import com.morefux.typeforge.font.FontTransformer
import com.morefux.typeforge.font.PreviewRenderer
import com.morefux.typeforge.font.ProjectFontProvider
import java.io.ByteArrayOutputStream
import java.io.OutputStream
import java.util.Locale

/**
 * Vendor theme targets. Every entry has its own package-name tag so files generated for different
 * brands/generations never share a name, and each folder is the one the corresponding theme app scans.
 */
enum class ThemeProfile(
    val label: String,
    val extension: String,
    val suggestedFolder: String,
    val note: String,
    val themePackages: List<String>,
    val packageTag: String,
    val writerKind: Int,
) {
    HUAWEI(
        "华为 EMUI / HarmonyOS · HWT", "hwt", "Huawei/Themes",
        "按华为主题规范生成：HwTheme 描述文件、fonts/DroidSansChinese.ttf、fonts/pic_font_default.jpg、preview/preview_fonts_0_50.png，包名为纯英文。\n\n保存到 Huawei/Themes（旧系统也可用 HWThemes）后，在主题 → 我的 → 字体中查找；未出现时可重启主题应用。",
        listOf("com.huawei.android.thememanager"), "Huawei_HWT", ThemePackageWriter.HUAWEI,
    ),
    HONOR_HNT(
        "荣耀 MagicOS 8+ · HNT", "hnt", "Honor/Themes",
        "按荣耀新版主题引擎生成：HnTheme 描述文件（title、designer、version、briefInfo、extra）、fonts/DroidSansChinese.ttf、pic_font_default.jpg、preview_fonts_0_50.png。\n\nMagicOS 8 及以上自动选用本格式。保存到 Honor/Themes 后，在主题 → 我的中查找；MagicOS 7 及更早版本（含 MagicUI 2–5）请使用“自动识别”或手动选择 HWT。",
        listOf("com.hihonor.android.thememanager", "com.hihonor.android.totemtheme"), "Honor_HNT", ThemePackageWriter.HONOR_HNT,
    ),
    HONOR_HWT(
        "荣耀旧版 MagicUI / MagicOS ≤7 · HWT", "hwt", "Honor/Themes",
        "适用于 MagicUI 2–5、MagicOS 6/7 等旧版荣耀主题引擎（HwTheme）。\n\n保存到 Honor/Themes 后，在主题 → 我的 → 字体中查找。更早的荣耀 EMUI 机型（系统只显示 EMUI、读不到 MagicUI 版本）请改选“华为 EMUI / HarmonyOS · HWT”，目录用 Huawei/Themes。",
        listOf("com.hihonor.android.thememanager"), "Honor_Legacy_HWT", ThemePackageWriter.HONOR_HWT,
    ),
    XIAOMI(
        "小米 / Redmi MIUI 12–14 · MTZ", "mtz", "MIUI/theme",
        "按 MIUI 字体主题生成：theme 描述文件（uiVersion 12、miuiAdapterVersion 3.2）、fonts/Arial.ttf、fonts/Roboto-Regular.ttf、fonts/DroidSansFallback.ttf、preview_fonts_0.jpg 与 preview_fonts_small_0.jpg。\n\n保存到 MIUI/theme 后，在主题壁纸 → 我的 → 字体中查找；也可以直接在文件管理中点开 .mtz 选择主题壁纸。",
        listOf("com.android.thememanager"), "Xiaomi_MIUI12_MTZ", ThemePackageWriter.XIAOMI_MTZ,
    ),
    HYPEROS(
        "小米 / Redmi HyperOS · MTZ", "mtz", "MIUI/theme",
        "按 HyperOS 字体主题生成：theme 描述文件（uiVersion 15、miuiAdapterVersion 3.2）、fonts/Roboto-Regular.ttf、fonts/Arial.ttf、fonts/DroidSansFallback.ttf、preview_fonts_0.jpg 与 preview_fonts_small_0.jpg。\n\n保存到 MIUI/theme 后，在主题壁纸 → 我的 → 字体中查找；也可以直接在文件管理中点开 .mtz 选择主题壁纸。",
        listOf("com.android.thememanager"), "Xiaomi_HyperOS_MTZ", ThemePackageWriter.HYPEROS_MTZ,
    ),
    OPPO(
        "OPPO ColorOS · THEME", "theme", "Themes",
        "按 ColorOS 结构生成：themeInfo.xml（OplusSmartPhoneThemeInfo、UUID、EditorVersion、resolutionInfo）、内嵌 fonts 模块与 picture 预览。\n\n保存后请在文件管理中直接点开 .theme，用主题商店打开；ColorOS 11 及以上不再自动扫描 Themes 文件夹。",
        listOf("com.heytap.themestore", "com.oplus.themestore"), "OPPO_ColorOS_THEME", ThemePackageWriter.COLOROS,
    ),
    ONEPLUS(
        "一加 OnePlus ColorOS · THEME", "theme", "Themes",
        "按一加 ColorOS 结构生成：themeInfo.xml（OplusSmartPhoneThemeInfo、UUID、EditorVersion）、内嵌 fonts 模块与 picture 预览。\n\n保存后请在文件管理中直接点开 .theme，用主题商店打开。",
        listOf("com.heytap.themestore", "com.oplus.themestore", "com.oneplus.themestore"), "OnePlus_ColorOS_THEME", ThemePackageWriter.COLOROS,
    ),
    REALME(
        "realme realme UI · THEME", "theme", "Themes",
        "按 realme UI 结构生成：themeInfo.xml（OplusSmartPhoneThemeInfo、UUID、EditorVersion）、内嵌 fonts 模块与 picture 预览。\n\n保存后请在文件管理中直接点开 .theme，用主题商店打开。",
        listOf("com.heytap.themestore", "com.oplus.themestore"), "realme_UI_THEME", ThemePackageWriter.COLOROS,
    ),
    VIVO(
        "vivo OriginOS · ITZ", "itz", "Themes",
        "按 OriginOS 字体包规范生成：9 位一致的 id/id3/uid、zh_CN/en_US 双语标题、fonts/字体名.ttf（文件名与中文显示名一致）、preview_fonts_0.jpg 与 preview_fonts_small_0.png。\n\n保存后在 i主题 → 我的 → 字体 → 本地字体中查找；若系统限制第三方导入，请在 i主题 内使用本地导入选择该文件。",
        listOf("com.bbk.theme", "com.bbk.themestore"), "vivo_OriginOS_ITZ", ThemePackageWriter.ORIGINOS,
    ),
    IQOO(
        "iQOO OriginOS · ITZ", "itz", "Themes",
        "按 OriginOS 字体包规范生成：9 位一致的 id/id3/uid、zh_CN/en_US 双语标题、fonts/字体名.ttf（文件名与中文显示名一致）、preview_fonts_0.jpg 与 preview_fonts_small_0.png。\n\n保存后在 i主题 → 我的 → 字体 → 本地字体中查找；若系统限制第三方导入，请在 i主题 内使用本地导入选择该文件。",
        listOf("com.bbk.theme", "com.bbk.themestore"), "iQOO_OriginOS_ITZ", ThemePackageWriter.ORIGINOS,
    ),
    GENERIC(
        "通用 TTF · 三星及其他", "ttf", "Download/TypeForge",
        "保留标准 TTF，使用系统或官方主题工具提供的导入能力。",
        listOf("com.samsung.android.themestore", "com.meizu.customizecenter"), "Generic_TTF", ThemePackageWriter.GENERIC,
    );

    companion object {
        /** Returns the profile and a short human-readable reason describing the version check. */
        fun automaticWithReason(): Pair<ThemeProfile, String> {
            val maker = (Build.MANUFACTURER + " " + Build.BRAND).lowercase(Locale.ROOT)
            val release = "Android ${Build.VERSION.RELEASE}"
            return when {
                "honor" in maker -> {
                    val magic = systemProperty("ro.build.version.magic").trim()
                    val profile = ThemeVersionPolicy.honor(Build.VERSION.SDK_INT, magic)
                    val reason = if (magic.isNotBlank()) "MagicOS $magic · $release" else "Android API ${Build.VERSION.SDK_INT}（未读到 MagicOS 版本）"
                    profile to reason
                }
                "huawei" in maker -> HUAWEI to "华为设备 · $release"
                "oneplus" in maker -> ONEPLUS to "一加设备 · $release"
                "realme" in maker -> REALME to "realme 设备 · $release"
                "oppo" in maker -> OPPO to "OPPO 设备 · $release"
                "iqoo" in maker -> IQOO to "iQOO 设备 · $release"
                "vivo" in maker -> VIVO to "vivo 设备 · $release"
                "xiaomi" in maker || "redmi" in maker || "poco" in maker -> {
                    val hyper = systemProperty("ro.mi.os.version.name").trim()
                    val miui = systemProperty("ro.miui.ui.version.name").trim()
                    val profile = ThemeVersionPolicy.xiaomi(Build.VERSION.SDK_INT, hyper, miui)
                    val reason = when {
                        hyper.isNotBlank() -> "HyperOS $hyper · $release"
                        miui.isNotBlank() -> "MIUI $miui · $release"
                        else -> "Android API ${Build.VERSION.SDK_INT}（未读到 MIUI/HyperOS 版本）"
                    }
                    profile to reason
                }
                else -> GENERIC to "未匹配到厂商主题格式 · $release"
            }
        }

        fun automatic(): ThemeProfile = automaticWithReason().first
    }
}

object ThemeExporter {
    fun export(
        context: Context,
        project: FontProject,
        profile: ThemeProfile,
        destination: Uri,
        output: OutputStream,
        progress: (Int, Int) -> Unit,
    ) {
        val fontName = project.name.trim().ifBlank { "TypeForge Custom" }
        val baseFont = ProjectFontProvider.get(context, project)
        val calligraphy = CalligraphyFontProvider.get(context)
        val fontBytes = FontTransformer.export(baseFont, project.settings, fontName, calligraphy, progress)
        if (profile == ThemeProfile.GENERIC) {
            output.use { it.write(fontBytes) }
            return
        }
        val preview = PreviewRenderer.render(context, project)
        val png = ByteArrayOutputStream().also { preview.compress(Bitmap.CompressFormat.PNG, 100, it) }.toByteArray()
        val jpeg = ByteArrayOutputStream().also { preview.compress(Bitmap.CompressFormat.JPEG, 92, it) }.toByteArray()
        preview.recycle()
        ThemePackageWriter.write(
            kind = profile.writerKind,
            title = fontName,
            fontBytes = fontBytes,
            previewPng = png,
            previewJpeg = jpeg,
            output = output,
            editorVersion = colorOsEditorVersion(),
        )
    }

    /** Brand-specific ASCII file name, e.g. TypeForge_MyFont_Xiaomi_HyperOS_MTZ.mtz */
    fun exportFileName(projectName: String, profile: ThemeProfile): String =
        ThemePackageWriter.exportFileName(projectName.trim().ifBlank { "TypeForge Font" }, profile.packageTag, profile.extension)

    fun openThemeApp(context: Context): Boolean {
        val profiles = listOf(ThemeProfile.automatic()) + ThemeProfile.values()
        for (packageName in profiles.flatMap { it.themePackages }.distinct()) {
            val intent = context.packageManager.getLaunchIntentForPackage(packageName) ?: continue
            intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            val launchResult = runCatching { context.startActivity(intent) }
            if (launchResult.isFailure) continue
            return true
        }
        return runCatching {
            context.startActivity(Intent(Settings.ACTION_DISPLAY_SETTINGS).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
        }.isSuccess
    }

    /** ColorOS expects EditorVersion to match ro.oplus.theme.version of the target device. */
    private fun colorOsEditorVersion(): String {
        val value = systemProperty("ro.oplus.theme.version").trim()
        return if (Regex("[0-9]{4,6}").matches(value)) value else "16000"
    }
}

@Suppress("PrivateApi")
private fun systemProperty(key: String): String = runCatching {
    val clazz = Class.forName("android.os.SystemProperties")
    val getter = clazz.getMethod("get", String::class.java)
    getter.invoke(null, key) as? String ?: ""
}.getOrDefault("")