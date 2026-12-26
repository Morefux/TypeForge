package com.morefux.typeforge.export

import android.Manifest
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.Build
import android.os.Environment
import android.provider.Settings
import androidx.core.content.ContextCompat
import com.morefux.typeforge.data.FontProject
import java.io.ByteArrayOutputStream
import java.io.File

object ThemeDirectoryExporter {
    fun hasAccess(context: Context): Boolean {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) return Environment.isExternalStorageManager()
        return ContextCompat.checkSelfPermission(
            context,
            Manifest.permission.WRITE_EXTERNAL_STORAGE,
        ) == android.content.pm.PackageManager.PERMISSION_GRANTED
    }

    fun permissionIntent(context: Context): Intent {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
            val appUri = Uri.parse("package:${context.packageName}")
            return runCatching {
                Intent(Settings.ACTION_MANAGE_APP_ALL_FILES_ACCESS_PERMISSION, appUri)
            }.getOrDefault(Intent(Settings.ACTION_MANAGE_ALL_FILES_ACCESS_PERMISSION)).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        }
        val uri = Uri.parse("package:${context.packageName}")
        return Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, uri).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
    }

    fun export(
        context: Context,
        project: FontProject,
        profile: ThemeProfile,
        progress: (Int, Int) -> Unit,
    ): File {
        val directory = File(Environment.getExternalStorageDirectory(), profile.suggestedFolder)
        if (!directory.exists() && !directory.mkdirs()) error("无法创建目录：${profile.suggestedFolder}")
        if (!directory.isDirectory) error("目标路径不可用：${profile.suggestedFolder}")
        val fileName = ThemeExporter.exportFileName(project.name, profile)
        val target = File(directory, fileName)
        val bytes = ByteArrayOutputStream()
        ThemeExporter.export(context, project, profile, Uri.fromFile(target), bytes, progress)
        target.writeBytes(bytes.toByteArray())
        return target
    }
}
