package com.morefux.typeforge.ui

import android.app.AlertDialog
import android.os.Bundle
import android.widget.TextView
import android.widget.Toast
import androidx.appcompat.app.AppCompatActivity
import com.google.android.material.appbar.MaterialToolbar
import com.google.android.material.button.MaterialButton
import com.google.android.material.switchmaterial.SwitchMaterial
import com.google.android.material.textfield.TextInputEditText
import com.morefux.typeforge.R
import com.morefux.typeforge.update.UpdateManager
import com.morefux.typeforge.update.UpdateResult

class SettingsActivity : AppCompatActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContentView(R.layout.activity_settings)
        findViewById<MaterialToolbar>(R.id.toolbar).setNavigationOnClickListener { finish() }
        val check = findViewById<SwitchMaterial>(R.id.autoCheck)
        val download = findViewById<SwitchMaterial>(R.id.autoDownload)
        val url = findViewById<TextInputEditText>(R.id.updateUrl)
        check.isChecked = UpdateManager.autoCheck(this)
        download.isChecked = UpdateManager.autoDownload(this)
        url.setText(UpdateManager.manifestUrl(this))
        findViewById<TextInputEditText>(R.id.mirrorPrefix).setText(UpdateManager.mirrorPrefix(this))
        findViewById<TextView>(R.id.status).text = UpdateManager.lastMessage(this)
        findViewById<MaterialButton>(R.id.saveSettings).setOnClickListener {
            save(); Toast.makeText(this, "设置已保存", Toast.LENGTH_SHORT).show()
        }
        findViewById<MaterialButton>(R.id.checkNow).setOnClickListener {
            save()
            if (!UpdateManager.manifestUrl(this).startsWith("https://")) {
                Toast.makeText(this, "请使用 HTTPS 更新地址", Toast.LENGTH_LONG).show(); return@setOnClickListener
            }
            findViewById<TextView>(R.id.status).text = "正在检查…"
            UpdateManager.checkNow(this) { result ->
                findViewById<TextView>(R.id.status).text = UpdateManager.lastMessage(this)
                when (result) {
                    UpdateResult.UpToDate -> message("已是最新版本", "当前无需更新。")
                    is UpdateResult.Failure -> message("暂时无法检查", result.message)
                    is UpdateResult.Available -> available(result)
                }
            }
        }
    }

    private fun save() {
        UpdateManager.saveSettings(this, findViewById<SwitchMaterial>(R.id.autoCheck).isChecked,
            findViewById<SwitchMaterial>(R.id.autoDownload).isChecked,
            findViewById<TextInputEditText>(R.id.updateUrl).text?.toString().orEmpty(),
            findViewById<TextInputEditText>(R.id.mirrorPrefix).text?.toString().orEmpty())
    }

    private fun available(result: UpdateResult.Available) {
        val builder = AlertDialog.Builder(this).setTitle("发现 ${result.info.versionName}").setMessage(result.info.notes).setNegativeButton("稍后", null)
        if (result.downloaded != null) builder.setPositiveButton("安装") { _, _ -> UpdateManager.install(this, result.downloaded) }
        else builder.setPositiveButton("下载") { _, _ ->
            Thread {
                val file = runCatching { UpdateManager.download(this, result.info) }.getOrNull()
                runOnUiThread { if (file == null) message("下载失败", "请检查网络、链接和 SHA-256。") else available(result.copy(downloaded = file)) }
            }.start()
        }
        builder.show()
    }

    private fun message(title: String, text: String) = AlertDialog.Builder(this).setTitle(title).setMessage(text).setPositiveButton("好", null).show()
}
