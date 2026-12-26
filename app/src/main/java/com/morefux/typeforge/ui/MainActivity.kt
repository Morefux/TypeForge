package com.morefux.typeforge.ui

import android.app.AlertDialog
import android.content.Intent
import android.os.Bundle
import android.view.View
import android.widget.TextView
import android.widget.Toast
import androidx.activity.result.contract.ActivityResultContracts
import androidx.appcompat.app.AppCompatActivity
import androidx.recyclerview.widget.LinearLayoutManager
import androidx.recyclerview.widget.RecyclerView
import com.google.android.material.appbar.MaterialToolbar
import com.morefux.typeforge.R
import com.morefux.typeforge.data.FontProject
import com.morefux.typeforge.data.ProjectStore
import com.morefux.typeforge.font.BaseFontProvider
import com.morefux.typeforge.update.UpdateManager
import com.morefux.typeforge.update.UpdateResult

class MainActivity : AppCompatActivity() {
    private lateinit var store: ProjectStore
    private lateinit var adapter: ProjectAdapter
    private val importLauncher = registerForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        if (uri == null) return@registerForActivityResult
        runCatching {
            val text = contentResolver.openInputStream(uri)?.bufferedReader()?.use { reader -> reader.readText() } ?: error("无法读取配置")
            require(text.length <= 32_000_000) { "配置文件过大，请压缩图片后重新导出" }
            val project = store.import(text)
            openEditor(project)
        }.onFailure { toast("导入失败：${it.message}") }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContentView(R.layout.activity_main)
        store = ProjectStore(this)
        val toolbar = findViewById<MaterialToolbar>(R.id.toolbar)
        toolbar.inflateMenu(R.menu.main_menu)
        toolbar.setOnMenuItemClickListener {
            if (it.itemId == R.id.action_settings) startActivity(Intent(this, SettingsActivity::class.java))
            true
        }
        adapter = ProjectAdapter(::openEditor) { project ->
            AlertDialog.Builder(this).setTitle("删除项目？")
                .setMessage("将删除“${project.name}”的本地配置和预览图，已经导出的文件不受影响。")
                .setNegativeButton("取消", null)
                .setPositiveButton("删除") { _, _ -> store.delete(project); reloadProjects() }.show()
        }
        findViewById<RecyclerView>(R.id.projectList).apply {
            layoutManager = LinearLayoutManager(this@MainActivity); adapter = this@MainActivity.adapter
        }
        findViewById<View>(R.id.newProject).setOnClickListener {
            openEditor(store.save(FontProject(name = "字体项目 ${store.list().size + 1}")))
        }
        findViewById<View>(R.id.importProject).setOnClickListener { importLauncher.launch(arrayOf("application/json", "text/plain", "application/octet-stream")) }
        findViewById<View>(R.id.updateCard).setOnClickListener { startActivity(Intent(this, SettingsActivity::class.java)) }
        Thread { BaseFontProvider.get(applicationContext) }.start()
        if (UpdateManager.autoCheck(this)) checkUpdates(false)
    }

    override fun onResume() {
        super.onResume()
        reloadProjects()
        findViewById<TextView>(R.id.updateStatus).text = UpdateManager.lastMessage(this)
    }

    private fun reloadProjects() {
        val projects = store.list()
        adapter.submit(projects)
        findViewById<TextView>(R.id.projectCount).text = "${projects.size} 个"
        findViewById<View>(R.id.emptyState).visibility = if (projects.isEmpty()) View.VISIBLE else View.GONE
        findViewById<View>(R.id.projectList).visibility = if (projects.isEmpty()) View.GONE else View.VISIBLE
    }

    private fun openEditor(project: FontProject) {
        startActivity(Intent(this, EditorActivity::class.java).putExtra(EditorActivity.EXTRA_PROJECT_ID, project.id))
    }

    private fun checkUpdates(manual: Boolean) {
        if (manual) toast("正在检查更新…")
        UpdateManager.checkNow(this) { result ->
            findViewById<TextView>(R.id.updateStatus).text = UpdateManager.lastMessage(this)
            when (result) {
                UpdateResult.UpToDate -> if (manual) AlertDialog.Builder(this).setTitle("已是最新版本").setPositiveButton("好", null).show()
                is UpdateResult.Failure -> if (manual) AlertDialog.Builder(this).setTitle("暂时无法检查").setMessage(result.message).setPositiveButton("好", null).show()
                is UpdateResult.Available -> showAvailable(result)
            }
        }
    }

    private fun showAvailable(result: UpdateResult.Available) {
        val builder = AlertDialog.Builder(this).setTitle("发现 TypeForge ${result.info.versionName}")
            .setMessage("${result.info.notes}\n\n${if (result.downloaded != null) "安装包已下载并通过校验。" else "安装包尚未下载。"}")
            .setNegativeButton("稍后", null)
        if (result.downloaded != null) {
            builder.setPositiveButton("安装") { _, _ ->
                if (!UpdateManager.install(this, result.downloaded)) toast("请允许安装应用，然后再次点击安装")
            }
        } else {
            builder.setPositiveButton("下载") { _, _ -> downloadAndInstall(result) }
        }
        builder.show()
    }

    private fun downloadAndInstall(result: UpdateResult.Available) {
        val waiting = AlertDialog.Builder(this).setTitle("正在下载").setMessage("下载完成后会校验安装包，不会静默安装。").setCancelable(false).show()
        Thread {
            val file = runCatching { UpdateManager.download(this, result.info) }.getOrNull()
            runOnUiThread {
                waiting.dismiss()
                if (file == null) toast("下载或校验失败")
                else showAvailable(result.copy(downloaded = file))
            }
        }.start()
    }

    private fun toast(message: String) = Toast.makeText(this, message, Toast.LENGTH_LONG).show()

    companion object {
        fun checkFromSettings(activity: MainActivity) = activity.checkUpdates(true)
    }
}
