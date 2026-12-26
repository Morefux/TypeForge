package com.morefux.typeforge.ui

import android.app.AlertDialog
import android.content.res.ColorStateList
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Color
import android.os.Bundle
import android.view.View
import android.widget.EditText
import android.widget.LinearLayout
import android.widget.TextView
import android.widget.Toast
import androidx.activity.result.contract.ActivityResultContracts
import androidx.appcompat.app.AppCompatActivity
import androidx.core.widget.doAfterTextChanged
import com.google.android.material.appbar.MaterialToolbar
import com.google.android.material.button.MaterialButton
import com.google.android.material.slider.Slider
import com.google.android.material.switchmaterial.SwitchMaterial
import com.google.android.material.textfield.TextInputEditText
import com.morefux.typeforge.R
import com.morefux.typeforge.data.FontProject
import com.morefux.typeforge.data.PreviewStyle
import com.morefux.typeforge.data.ProjectStore
import com.morefux.typeforge.font.BaseFontProvider
import com.morefux.typeforge.font.FontPreviewView
import com.morefux.typeforge.font.PreviewRenderer
import java.util.UUID
import kotlin.math.abs

class PreviewImageActivity : AppCompatActivity() {
    private val store by lazy { ProjectStore(this) }
    private lateinit var project: FontProject
    private var background: Bitmap? = null
    private val decorations = LinkedHashMap<String, Bitmap>()
    private var initializing = false

    private val imageLauncher = registerForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        if (uri == null) return@registerForActivityResult
        runCatching {
            contentResolver.openInputStream(uri)!!.use { input -> store.backgroundFile(project.id).outputStream().use { input.copyTo(it) } }
            background?.recycle()
            background = BitmapFactory.decodeFile(store.backgroundFile(project.id).absolutePath)
            project = project.copy(previewStyle = project.previewStyle.copy(customBackground = true))
            render()
        }.onFailure { toast("图片读取失败：${it.message}") }
    }
    private val decorationLauncher = registerForActivityResult(ActivityResultContracts.OpenMultipleDocuments()) { uris ->
        if (uris.isEmpty()) return@registerForActivityResult
        val selected = uris.take((12 - project.previewStyle.decorationIds.size).coerceAtLeast(0))
        runCatching {
            val added = ArrayList<String>()
            selected.forEach { uri ->
                val id = UUID.randomUUID().toString().replace("-", "")
                contentResolver.openInputStream(uri)!!.use { input ->
                    store.decorationFile(project.id, id).outputStream().use { input.copyTo(it) }
                }
                val bitmap = BitmapFactory.decodeFile(store.decorationFile(project.id, id).absolutePath)
                if (bitmap != null) { decorations[id] = bitmap; added += id }
            }
            project = project.copy(previewStyle = project.previewStyle.copy(decorationIds = project.previewStyle.decorationIds + added))
            if (selected.size < uris.size) toast("最多保留 12 张装饰")
            render()
        }.onFailure { toast("装饰读取失败：${it.message}") }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContentView(R.layout.activity_preview_image)
        val id = intent.getStringExtra(EditorActivity.EXTRA_PROJECT_ID) ?: run { finish(); return }
        project = store.load(id) ?: run { finish(); return }
        findViewById<MaterialToolbar>(R.id.toolbar).setNavigationOnClickListener { finish() }
        if (project.previewStyle.customBackground) background = BitmapFactory.decodeFile(store.backgroundFile(id).absolutePath)
        loadDecorations()
        initializing = true
        findViewById<TextInputEditText>(R.id.text).setText(project.previewText)
        bindSliders()
        initializing = false
        addColors(R.id.backgroundColors, listOf(0xFFF6F1E8.toInt(), 0xFFE7EFE8.toInt(), 0xFF20241F.toInt(), 0xFF355E55.toInt(), 0xFFEBD8C3.toInt()), true)
        addColors(R.id.textColors, listOf(0xFF20241F.toInt(), 0xFFFFFFFF.toInt(), 0xFF355E55.toInt(), 0xFF8B5E3C.toInt(), 0xFFEEE6D8.toInt()), false)
        findViewById<TextInputEditText>(R.id.text).doAfterTextChanged {
            if (!initializing) { project = project.copy(previewText = it?.toString().orEmpty()); render() }
        }
        listen(R.id.textScale) { s, v -> s.copy(textScale = v.toInt()) }
        listen(R.id.decorationScale) { s, v -> s.copy(decorationScale = v.toInt()) }
        listen(R.id.decorationX) { s, v -> s.copy(decorationX = v.toInt()) }
        listen(R.id.decorationY) { s, v -> s.copy(decorationY = v.toInt()) }
        listen(R.id.decorationRotation) { s, v -> s.copy(decorationRotation = v.toInt()) }
        listen(R.id.decorationAlpha) { s, v -> s.copy(decorationAlpha = v.toInt()) }
        findViewById<MaterialButton>(R.id.chooseBackground).setOnClickListener { imageLauncher.launch(arrayOf("image/*")) }
        findViewById<MaterialButton>(R.id.chooseDecoration).setOnClickListener { promptDecorationImport() }
        findViewById<MaterialButton>(R.id.customTextColor).setOnClickListener {
            colorEditor("自定义文字颜色", project.previewStyle.textColor) { color -> updateStyle { it.copy(textColor = color) } }
        }
        findViewById<MaterialButton>(R.id.customBackgroundColor).setOnClickListener {
            colorEditor("自定义背景颜色", project.previewStyle.backgroundColor) { color -> updateStyle { it.copy(backgroundColor = color) } }
        }
        findViewById<SwitchMaterial>(R.id.perCharacter).setOnCheckedChangeListener { _, checked ->
            if (!initializing) updateStyle { it.copy(perCharacterDecorations = checked) }
        }
        listOf(R.id.positionLeft to 0, R.id.positionCenter to 1, R.id.positionRight to 2).forEach { (button, position) ->
            findViewById<MaterialButton>(button).setOnClickListener { updateStyle { it.copy(decorationPosition = position) } }
        }
        findViewById<MaterialButton>(R.id.randomizeDecorations).setOnClickListener {
            updateStyle { it.copy(decorationSeed = abs(it.decorationSeed * 1103515245 + 12345)) }
        }
        findViewById<MaterialButton>(R.id.clearDecorations).setOnClickListener {
            recycleDecorations()
            updateStyle { it.copy(decorationIds = emptyList(), perCharacterDecorations = false) }
            findViewById<SwitchMaterial>(R.id.perCharacter).isChecked = false
        }
        findViewById<MaterialButton>(R.id.useDefault).setOnClickListener {
            recycleDecorations()
            project = project.copy(previewStyle = PreviewStyle())
            initializing = true; bindSliders()
            findViewById<SwitchMaterial>(R.id.perCharacter).isChecked = false; initializing = false
            render()
        }
        findViewById<MaterialButton>(R.id.save).setOnClickListener {
            project = store.save(project)
            PreviewRenderer.savePng(this, project)
            setResult(RESULT_OK)
            toast("预览图已保存")
            finish()
        }
        render()
    }

    private fun bindSliders() {
        val style = project.previewStyle
        findViewById<Slider>(R.id.textScale).value = style.textScale.coerceIn(35, 180).toFloat()
        findViewById<Slider>(R.id.decorationScale).value = style.decorationScale.coerceIn(20, 250).toFloat()
        findViewById<Slider>(R.id.decorationX).value = style.decorationX.coerceIn(0, 100).toFloat()
        findViewById<Slider>(R.id.decorationY).value = style.decorationY.coerceIn(0, 100).toFloat()
        findViewById<Slider>(R.id.decorationRotation).value = style.decorationRotation.coerceIn(-180, 180).toFloat()
        findViewById<Slider>(R.id.decorationAlpha).value = style.decorationAlpha.coerceIn(0, 100).toFloat()
        findViewById<SwitchMaterial>(R.id.perCharacter).isChecked = style.perCharacterDecorations
    }

    private fun listen(id: Int, change: (PreviewStyle, Float) -> PreviewStyle) {
        findViewById<Slider>(id).addOnChangeListener { _, value, fromUser ->
            if (fromUser && !initializing) updateStyle { change(it, value) }
        }
    }

    private fun updateStyle(change: (PreviewStyle) -> PreviewStyle) {
        project = project.copy(previewStyle = change(project.previewStyle)); render()
    }

    private fun promptDecorationImport() {
        AlertDialog.Builder(this).setTitle("添加装饰图片")
            .setMessage("建议优先选择透明底 PNG，叠加到文字和背景上会更干净。JPG 会保留原图背景。\n\n可一次选择多张；开启“每个字上随机使用装饰”后，每字会随机选用其中一张，并按你选择的位置、旋转和缩放显示。")
            .setNegativeButton("取消", null).setPositiveButton("选择图片") { _, _ -> decorationLauncher.launch(arrayOf("image/*")) }.show()
    }

    private fun colorEditor(title: String, initial: Int, apply: (Int) -> Unit) {
        val input = EditText(this).apply {
            setText(String.format("#%08X", initial)); hint = "#AARRGGBB 或 #RRGGBB"; setSingleLine()
        }
        val container = LinearLayout(this).apply { setPadding(48, 30, 48, 10); addView(input) }
        AlertDialog.Builder(this).setTitle(title).setMessage("例如 #FF20241F；八位颜色值前两位是透明度。").setView(container)
            .setNegativeButton("取消", null).setPositiveButton("应用") { _, _ ->
                runCatching {
                    var value = input.text.toString().trim(); if (!value.startsWith("#")) value = "#$value"
                    Color.parseColor(value)
                }.onSuccess(apply).onFailure { toast("颜色格式无效，请输入 #RRGGBB 或 #AARRGGBB") }
            }.show()
    }

    private fun addColors(containerId: Int, colors: List<Int>, backgroundColor: Boolean) {
        val container = findViewById<LinearLayout>(containerId)
        colors.forEach { color ->
            container.addView(MaterialButton(this).apply {
                text = "  "; backgroundTintList = ColorStateList.valueOf(color)
                layoutParams = LinearLayout.LayoutParams(0, 100, 1f).apply { setMargins(5, 8, 5, 8) }
                setOnClickListener {
                    updateStyle { if (backgroundColor) it.copy(backgroundColor = color) else it.copy(textColor = color) }
                }
            })
        }
    }

    private fun loadDecorations() {
        project.previewStyle.decorationIds.forEach { id ->
            runCatching { BitmapFactory.decodeFile(store.decorationFile(project.id, id).absolutePath) }.getOrNull()?.let { decorations[id] = it }
        }
    }

    private fun render() {
        val style = project.previewStyle
        findViewById<FontPreviewView>(R.id.preview).update(
            BaseFontProvider.get(this), project.settings,
            project.previewText.ifBlank { "字体工坊" }, style.backgroundColor, style.textColor,
            style.textScale, if (style.customBackground) background else null,
            style.decorationIds.mapNotNull { decorations[it] }, null, style.perCharacterDecorations,
            style.decorationScale, style.decorationX, style.decorationY, style.decorationPosition,
            style.decorationRotation, style.decorationAlpha, style.decorationSeed,
        )
        findViewById<TextView>(R.id.decorationSummary).text = if (style.decorationIds.isEmpty()) "尚未导入装饰"
        else "已导入 ${style.decorationIds.size} 张装饰 · 旋转 ${style.decorationRotation}° · 缩放 ${style.decorationScale}%"
        findViewById<View>(R.id.decorationControls).visibility = if (style.decorationIds.isEmpty()) View.GONE else View.VISIBLE
        findViewById<View>(R.id.perCharacterControls).visibility = if (style.perCharacterDecorations) View.VISIBLE else View.GONE
        findViewById<View>(R.id.wholePositionControls).visibility = if (style.perCharacterDecorations) View.GONE else View.VISIBLE
        val labels = listOf("左上", "正上方", "右上")
        listOf(R.id.positionLeft, R.id.positionCenter, R.id.positionRight).forEachIndexed { index, id ->
            findViewById<MaterialButton>(id).text = if (style.decorationPosition == index) "✓ ${labels[index]}" else labels[index]
        }
    }

    private fun recycleDecorations() {
        decorations.values.forEach { if (!it.isRecycled) it.recycle() }; decorations.clear()
    }
    private fun toast(message: String) = Toast.makeText(this, message, Toast.LENGTH_LONG).show()
    override fun onDestroy() { background?.recycle(); recycleDecorations(); super.onDestroy() }
}
