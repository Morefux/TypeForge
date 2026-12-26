package com.morefux.typeforge.export

/**
 * Picks the new/old vendor theme format from the running system version.
 * Kept pure so the decision table is unit-testable on the JVM.
 *
 *  - HONOR: MagicOS 8+ (Android 14+) -> HNT; every older engine -> legacy HWT,
 *    including MagicUI 2/3/4/5, MagicOS 6/7, and pre-MagicUI Honor EMUI devices
 *    (where the property is empty and Android API < 34).
 *  - Xiaomi/Redmi/POCO: HyperOS -> HyperOS MTZ (uiVersion 15); MIUI -> MIUI MTZ (uiVersion 12).
 */
object ThemeVersionPolicy {
    fun honor(androidSdk: Int, magicOsVersion: String): ThemeProfile {
        val major = Regex("(\\d+)(?:\\.|$)").find(magicOsVersion.trim())?.groupValues?.get(1)?.toIntOrNull()
        val useNew = when {
            major != null -> major >= 8
            else -> androidSdk >= 34
        }
        return if (useNew) ThemeProfile.HONOR_HNT else ThemeProfile.HONOR_HWT
    }

    fun xiaomi(androidSdk: Int, hyperOsVersion: String, miuiVersion: String): ThemeProfile {
        if (hyperOsVersion.isNotBlank()) return ThemeProfile.HYPEROS
        if (miuiVersion.isNotBlank()) return ThemeProfile.XIAOMI
        return if (androidSdk >= 34) ThemeProfile.HYPEROS else ThemeProfile.XIAOMI
    }
}