package com.morefux.typeforge.update

import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.provider.Settings
import androidx.core.content.FileProvider
import com.morefux.typeforge.BuildConfig
import org.json.JSONObject
import java.io.File
import java.net.HttpURLConnection
import java.net.URL
import java.security.MessageDigest
import java.util.zip.ZipFile

data class UpdateInfo(
    val versionCode: Int,
    val versionName: String,
    val apkUrl: String,
    val sha256: String,
    val notes: String,
    val mandatory: Boolean,
)

sealed class UpdateResult {
    object UpToDate : UpdateResult()
    data class Available(val info: UpdateInfo, val downloaded: File?) : UpdateResult()
    data class Failure(val message: String) : UpdateResult()
}

object UpdateManager {
    private const val PREFS = "update_settings"
    private const val KEY_AUTO_CHECK = "auto_check"
    private const val KEY_AUTO_DOWNLOAD = "auto_download"
    private const val KEY_URL = "manifest_url"
    private const val KEY_MIRROR = "mirror_prefix"
    private const val KEY_MIRROR_USED = "mirror_used"
    private const val KEY_LAST = "last_message"
    const val DEFAULT_MIRROR = "https://ghproxy.net/"
    private val main = Handler(Looper.getMainLooper())

    fun preferences(context: Context) = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)!!
    fun autoCheck(context: Context) = preferences(context).getBoolean(KEY_AUTO_CHECK, true)
    fun autoDownload(context: Context) = preferences(context).getBoolean(KEY_AUTO_DOWNLOAD, true)
    fun manifestUrl(context: Context) = preferences(context).getString(KEY_URL, BuildConfig.DEFAULT_UPDATE_URL) ?: BuildConfig.DEFAULT_UPDATE_URL
    fun mirrorPrefix(context: Context) = preferences(context).getString(KEY_MIRROR, DEFAULT_MIRROR) ?: DEFAULT_MIRROR
    fun lastMessage(context: Context) = preferences(context).getString(KEY_LAST, "尚未检查") ?: "尚未检查"

    fun saveSettings(context: Context, check: Boolean, download: Boolean, url: String, mirror: String = DEFAULT_MIRROR) {
        preferences(context).edit().putBoolean(KEY_AUTO_CHECK, check).putBoolean(KEY_AUTO_DOWNLOAD, download)
            .putString(KEY_URL, url.trim().ifBlank { BuildConfig.DEFAULT_UPDATE_URL })
            .putString(KEY_MIRROR, mirror.trim().ifBlank { DEFAULT_MIRROR }).apply()
    }

    fun checkNow(context: Context, callback: (UpdateResult) -> Unit) {
        val app = context.applicationContext
        Thread({
            val result = try {
                val manifest = getTextWithMirror(app, manifestUrl(app), 1024 * 1024)
                val json = JSONObject(manifest)
                val info = UpdateInfo(
                    versionCode = json.getInt("versionCode"),
                    versionName = json.getString("versionName"),
                    apkUrl = json.getString("apkUrl"),
                    sha256 = json.getString("sha256").lowercase(),
                    notes = json.optString("notes", "修复与功能更新"),
                    mandatory = json.optBoolean("mandatory", false),
                )
                require(info.versionCode > 0 && info.apkUrl.startsWith("https://")) { "更新清单格式无效" }
                require(Regex("[0-9a-f]{64}").matches(info.sha256)) { "更新清单缺少有效的 SHA-256" }
                if (info.versionCode <= BuildConfig.VERSION_CODE) UpdateResult.UpToDate
                else {
                    val file = if (autoDownload(app)) download(app, info) else null
                    UpdateResult.Available(info, file)
                }
            } catch (error: Exception) {
                UpdateResult.Failure(error.message ?: "网络或更新清单错误")
            }
            val route = if (preferences(app).getBoolean(KEY_MIRROR_USED, false)) "国内镜像 · " else "GitHub · "
            preferences(app).edit().putString(KEY_LAST, route + when (result) {
                UpdateResult.UpToDate -> "已是最新版本"
                is UpdateResult.Available -> if (result.downloaded != null) "新版本 ${result.info.versionName} 已下载" else "发现新版本 ${result.info.versionName}"
                is UpdateResult.Failure -> "检查失败：${result.message}"
            }).apply()
            main.post { callback(result) }
        }, "typeforge-update-check").start()
    }

    fun download(context: Context, info: UpdateInfo): File {
        val directory = File(context.getExternalFilesDir(null), "updates").apply { mkdirs() }
        val target = File(directory, "TypeForge-${info.versionCode}.apk")
        if (target.isFile && sha256(target).equals(info.sha256, true) && validApk(context, target, info)) return target
        var lastError: Exception? = null
        candidateUrls(context, info.apkUrl).forEachIndexed { index, url ->
            val temporary = File(directory, "TypeForge-${info.versionCode}.part.apk")
            try {
                val file = downloadFrom(context, url, target, temporary, info)
                preferences(context).edit().putBoolean(KEY_MIRROR_USED, index > 0).apply()
                return file
            } catch (error: Exception) {
                lastError = error
                temporary.delete()
            }
        }
        error("主线路与国内镜像均下载失败：${lastError?.message ?: "未知网络错误"}")
    }

    private fun downloadFrom(context: Context, url: String, target: File, temporary: File, info: UpdateInfo): File {
        val connection = connect(url)
        try {
            if (connection.responseCode !in 200..299) error("HTTP ${connection.responseCode}")
            temporary.outputStream().buffered().use { output ->
                connection.inputStream.buffered().use { input -> input.copyTo(output) }
            }
            if (!sha256(temporary).equals(info.sha256, true)) error("安装包校验失败，已阻止安装")
            if (!validApk(context, temporary, info)) error("安装包包名或版本不匹配，已阻止安装")
            if (target.exists() && !target.delete()) error("无法替换旧安装包")
            if (!temporary.renameTo(target)) {
                temporary.copyTo(target, overwrite = true)
                temporary.delete()
            }
            return target
        } finally {
            connection.disconnect()
            if (temporary.exists()) temporary.delete()
        }
    }

    fun install(context: Context, apk: File): Boolean {
        if (Build.VERSION.SDK_INT >= 26 && !context.packageManager.canRequestPackageInstalls()) {
            val intent = Intent(Settings.ACTION_MANAGE_UNKNOWN_APP_SOURCES, Uri.parse("package:${context.packageName}"))
            intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            context.startActivity(intent)
            return false
        }
        val uri = FileProvider.getUriForFile(context, BuildConfig.APPLICATION_ID + ".fileprovider", apk)
        val intent = Intent(Intent.ACTION_VIEW).setDataAndType(uri, "application/vnd.android.package-archive")
            .addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_ACTIVITY_NEW_TASK)
        context.startActivity(intent)
        return true
    }

    private fun getTextWithMirror(context: Context, url: String, limit: Int): String {
        var lastError: Exception? = null
        candidateUrls(context, url).forEachIndexed { index, candidate ->
            try {
                val text = getText(candidate, limit)
                preferences(context).edit().putBoolean(KEY_MIRROR_USED, index > 0).apply()
                return text
            } catch (error: Exception) { lastError = error }
        }
        error("主线路与国内镜像均不可用：${lastError?.message ?: "未知网络错误"}")
    }

    private fun candidateUrls(context: Context, url: String): List<String> {
        val mirror = mirrorPrefix(context).trim().let { if (it.endsWith("/")) it else "$it/" }
        val isGithub = url.startsWith("https://raw.githubusercontent.com/") || url.startsWith("https://github.com/")
        val mirrored = if (isGithub && mirror.startsWith("https://") && !url.startsWith(mirror)) "$mirror$url" else null
        return listOfNotNull(url, mirrored).distinct()
    }

    private fun getText(url: String, limit: Int): String {
        val connection = connect(url)
        return try {
            if (connection.responseCode !in 200..299) error("HTTP ${connection.responseCode}")
            val bytes = connection.inputStream.buffered().use { input ->
                val output = java.io.ByteArrayOutputStream()
                val buffer = ByteArray(8192)
                while (true) {
                    val count = input.read(buffer)
                    if (count < 0) break
                    if (output.size() + count > limit) error("更新清单过大")
                    output.write(buffer, 0, count)
                }
                output.toByteArray()
            }
            String(bytes, Charsets.UTF_8)
        } finally { connection.disconnect() }
    }

    private fun connect(url: String): HttpURLConnection {
        val connection = URL(url).openConnection() as HttpURLConnection
        connection.instanceFollowRedirects = true
        connection.connectTimeout = 12000; connection.readTimeout = 30000
        connection.setRequestProperty("User-Agent", "TypeForge/${BuildConfig.VERSION_NAME}")
        connection.useCaches = false
        return connection
    }

    private fun sha256(file: File): String {
        val digest = MessageDigest.getInstance("SHA-256")
        file.inputStream().buffered().use { input ->
            val buffer = ByteArray(64 * 1024)
            while (true) {
                val count = input.read(buffer)
                if (count < 0) break
                digest.update(buffer, 0, count)
            }
        }
        return digest.digest().joinToString("") { "%02x".format(it) }
    }

    private fun validApk(context: Context, file: File, info: UpdateInfo): Boolean {
        val isZip = runCatching { ZipFile(file).use { it.getEntry("AndroidManifest.xml") != null } }.getOrDefault(false)
        if (!isZip) return false
        val packageInfo = context.packageManager.getPackageArchiveInfo(file.absolutePath, 0) ?: return false
        val remoteCode = if (Build.VERSION.SDK_INT >= 28) packageInfo.longVersionCode else packageInfo.versionCode.toLong()
        return packageInfo.packageName == context.packageName && remoteCode == info.versionCode.toLong()
    }
}
