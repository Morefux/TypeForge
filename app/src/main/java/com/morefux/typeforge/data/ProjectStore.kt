package com.morefux.typeforge.data

import android.content.Context
import android.util.Base64
import org.json.JSONObject
import java.io.File

class ProjectStore(private val context: Context) {
    private val root by lazy { File(context.filesDir, "projects").apply { mkdirs() } }

    fun list(): List<FontProject> = root.listFiles { f -> f.extension == "json" }
        ?.mapNotNull { file -> runCatching { FontProject.fromJson(JSONObject(file.readText())) }.getOrNull() }
        ?.sortedByDescending { it.updatedAt } ?: emptyList()

    fun load(id: String): FontProject? = runCatching {
        FontProject.fromJson(JSONObject(file(id).readText()))
    }.getOrNull()

    fun save(project: FontProject): FontProject {
        val saved = project.copy(updatedAt = System.currentTimeMillis())
        val target = file(saved.id)
        val temporary = File(root, "${saved.id}.tmp")
        temporary.writeText(saved.toJson().toString(2))
        if (target.exists() && !target.delete()) error("无法更新旧配置")
        if (!temporary.renameTo(target)) {
            target.writeText(temporary.readText())
            temporary.delete()
        }
        return saved
    }

    fun exportConfig(project: FontProject): String {
        val root = JSONObject(project.exportJson())
        val assets = JSONObject()
        if (project.previewStyle.customBackground && backgroundFile(project.id).isFile) {
            assets.put("background", Base64.encodeToString(backgroundFile(project.id).readBytes(), Base64.DEFAULT))
        }
        val decorations = JSONObject()
        project.previewStyle.decorationIds.forEach { id ->
            val file = decorationFile(project.id, id)
            if (file.isFile) decorations.put(id, Base64.encodeToString(file.readBytes(), Base64.DEFAULT))
        }
        assets.put("decorations", decorations)
        root.put("assets", assets)
        return root.toString(2)
    }

    fun import(text: String): FontProject {
        val root = JSONObject(text)
        val imported = FontProject.fromJson(root, imported = true)
        val assets = root.optJSONObject("assets")
        val hasBackground = assets?.optString("background")?.isNotBlank() == true
        if (hasBackground) {
            backgroundFile(imported.id).writeBytes(Base64.decode(assets?.getString("background").orEmpty(), Base64.DEFAULT))
        }
        val decorationAssets = assets?.optJSONObject("decorations")
        val validIds = imported.previewStyle.decorationIds.filter { id ->
            val encoded = decorationAssets?.optString(id).orEmpty()
            if (encoded.isBlank()) false else runCatching {
                decorationFile(imported.id, id).writeBytes(Base64.decode(encoded, Base64.DEFAULT)); true
            }.getOrDefault(false)
        }
        val project = imported.copy(previewStyle = imported.previewStyle.copy(
            customBackground = hasBackground, decorationIds = validIds,
            perCharacterDecorations = imported.previewStyle.perCharacterDecorations && validIds.isNotEmpty()))
        return save(project)
    }

    fun delete(project: FontProject) {
        file(project.id).delete()
        baseFontFile(project.id).delete()
        previewFile(project.id).delete()
        backgroundFile(project.id).delete()
        decorationDirectory(project.id).deleteRecursively()
    }

    fun previewFile(id: String) = File(root, "$id-preview.png")
    fun baseFontFile(id: String) = File(root, "$id-base.font")
    fun backgroundFile(id: String) = File(root, "$id-background.img")
    fun decorationDirectory(id: String) = File(root, "$id-decorations").apply { mkdirs() }
    fun decorationFile(id: String, assetId: String) = File(decorationDirectory(id), "$assetId.img")
    fun clearDecorations(id: String) { decorationDirectory(id).deleteRecursively() }
    private fun file(id: String) = File(root, "$id.json")
}
