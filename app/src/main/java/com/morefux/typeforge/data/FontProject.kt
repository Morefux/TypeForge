package com.morefux.typeforge.data

import com.morefux.typeforge.font.FontSettings
import org.json.JSONObject
import java.util.UUID

data class PreviewStyle(
    val backgroundColor: Int = 0xFFF6F1E8.toInt(),
    val textColor: Int = 0xFF20241F.toInt(),
    val textScale: Int = 100,
    val customBackground: Boolean = false,
    val decorationIds: List<String> = emptyList(),
    val perCharacterDecorations: Boolean = false,
    val decorationScale: Int = 70,
    val decorationX: Int = 82,
    val decorationY: Int = 20,
    val decorationPosition: Int = 1,
    val decorationRotation: Int = 0,
    val decorationAlpha: Int = 100,
    val decorationSeed: Int = 2026,
) {
    fun toJson() = JSONObject().put("backgroundColor", backgroundColor).put("textColor", textColor)
        .put("textScale", textScale).put("customBackground", customBackground)
        .put("decorationIds", org.json.JSONArray(decorationIds)).put("perCharacterDecorations", perCharacterDecorations)
        .put("decorationScale", decorationScale).put("decorationX", decorationX).put("decorationY", decorationY)
        .put("decorationPosition", decorationPosition).put("decorationRotation", decorationRotation)
        .put("decorationAlpha", decorationAlpha).put("decorationSeed", decorationSeed)
    companion object {
        fun fromJson(o: JSONObject?): PreviewStyle {
            val ids = o?.optJSONArray("decorationIds")?.let { array -> List(array.length()) { array.getString(it) } } ?: emptyList()
            return PreviewStyle(
                backgroundColor = o?.optInt("backgroundColor", 0xFFF6F1E8.toInt()) ?: 0xFFF6F1E8.toInt(),
                textColor = o?.optInt("textColor", 0xFF20241F.toInt()) ?: 0xFF20241F.toInt(),
                textScale = o?.optInt("textScale", 100) ?: 100,
                customBackground = o?.optBoolean("customBackground", false) ?: false,
                decorationIds = ids,
                perCharacterDecorations = o?.optBoolean("perCharacterDecorations", false) ?: false,
                decorationScale = o?.optInt("decorationScale", 70) ?: 70,
                decorationX = o?.optInt("decorationX", 82) ?: 82,
                decorationY = o?.optInt("decorationY", 20) ?: 20,
                decorationPosition = o?.optInt("decorationPosition", 1) ?: 1,
                decorationRotation = o?.optInt("decorationRotation", 0) ?: 0,
                decorationAlpha = o?.optInt("decorationAlpha", 100) ?: 100,
                decorationSeed = o?.optInt("decorationSeed", 2026) ?: 2026,
            )
        }
    }
}

data class FontProject(
    val id: String = UUID.randomUUID().toString(),
    val name: String = "未命名字体",
    val createdAt: Long = System.currentTimeMillis(),
    val updatedAt: Long = createdAt,
    val settings: FontSettings = FontSettings(),
    val previewText: String = DEFAULT_PREVIEW,
    val previewStyle: PreviewStyle = PreviewStyle(),
) {
    fun toJson() = JSONObject()
        .put("schema", 1).put("id", id).put("name", name)
        .put("createdAt", createdAt).put("updatedAt", updatedAt)
        .put("previewText", previewText).put("settings", JSONObject(settings.toMap()))
        .put("previewStyle", previewStyle.toJson())

    fun exportJson() = JSONObject().put("format", FORMAT).put("schema", 1)
        .put("exportedAt", System.currentTimeMillis()).put("project", toJson()).toString(2)

    companion object {
        const val FORMAT = "typeforge-project"
        const val DEFAULT_PREVIEW = "字体工坊 TypeForge\n千山万水，落笔生花。\nABCDEFG abcdefg 1234567890"

        fun fromJson(root: JSONObject, imported: Boolean = false): FontProject {
            val source = if (root.optString("format") == FORMAT) root.getJSONObject("project") else root
            require(source.optInt("schema", 1) <= 1) { "配置版本过新，请升级应用后导入" }
            val settingsObject = source.optJSONObject("settings")
            @Suppress("UNCHECKED_CAST")
            val map = settingsObject?.toMap() ?: emptyMap<String, Any?>()
            return FontProject(
                id = if (imported) UUID.randomUUID().toString() else source.optString("id").ifBlank { UUID.randomUUID().toString() },
                name = source.optString("name", "导入的字体").ifBlank { "导入的字体" },
                createdAt = if (imported) System.currentTimeMillis() else source.optLong("createdAt", System.currentTimeMillis()),
                updatedAt = System.currentTimeMillis(),
                settings = FontSettings.fromMap(map),
                previewText = source.optString("previewText", DEFAULT_PREVIEW).ifBlank { DEFAULT_PREVIEW },
                previewStyle = PreviewStyle.fromJson(source.optJSONObject("previewStyle")),
            )
        }

        private fun JSONObject.toMap(): Map<String, Any?> {
            val result = LinkedHashMap<String, Any?>()
            keys().forEach { key -> result[key] = get(key) }
            return result
        }
    }
}
