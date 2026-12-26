package com.morefux.typeforge.ui

import android.app.AlertDialog
import android.content.Intent
import android.graphics.Bitmap
import android.graphics.Color
import android.net.Uri
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.provider.DocumentsContract
import android.text.InputType
import android.text.format.DateFormat
import android.view.Gravity
import android.view.ViewGroup
import android.widget.EditText
import android.widget.LinearLayout
import android.widget.ProgressBar
import android.widget.TextView
import android.widget.Toast
import com.google.android.material.switchmaterial.SwitchMaterial
import androidx.activity.result.contract.ActivityResultContracts
import androidx.appcompat.app.AppCompatActivity
import androidx.core.widget.doAfterTextChanged
import com.google.android.material.appbar.MaterialToolbar
import com.google.android.material.button.MaterialButton
import com.google.android.material.slider.Slider
import com.google.android.material.textfield.TextInputEditText
import com.morefux.typeforge.R
import com.morefux.typeforge.data.FontProject
import com.morefux.typeforge.data.ProjectStore
import com.morefux.typeforge.export.ThemeDirectoryExporter
import com.morefux.typeforge.export.ThemeExporter
import com.morefux.typeforge.export.ThemeProfile
import com.morefux.typeforge.font.BaseFontProvider
import com.morefux.typeforge.font.CalligraphyFontProvider
import com.morefux.typeforge.font.CalligraphyFonts
import com.morefux.typeforge.font.FontPreviewView
import com.morefux.typeforge.font.FontSettings
import com.morefux.typeforge.font.FontTransformer
import com.morefux.typeforge.font.GlyphTransformCache
import com.morefux.typeforge.font.PreviewRenderer
import com.morefux.typeforge.font.PreviewPreparation
import com.morefux.typeforge.font.ProjectFontProvider
import com.morefux.typeforge.font.SfntFont
import java.io.FileOutputStream
import java.util.Date
import java.util.Locale
import java.util.concurrent.Executors
import java.util.concurrent.atomic.AtomicInteger
import kotlin.math.abs
import kotlin.math.roundToInt

class EditorActivity : AppCompatActivity() {
    private val store by lazy { ProjectStore(this) }
    private lateinit var project: FontProject
    private lateinit var parameters: LinearLayout
    private var dirty = false
    private var building = false
    private var exporting = false
    private var pendingOtf = false
    private var pendingProfile: ThemeProfile? = null
    private var pendingDirectProfile: ThemeProfile? = null
    private val handler = Handler(Looper.getMainLooper())
    private val autosave = object : Runnable {
        override fun run() { saveProject(false); handler.postDelayed(this, 60_000) }
    }
    private val previewExecutor = Executors.newSingleThreadExecutor()
    private val previewGeneration = AtomicInteger(0)
    private val previewRunnable = Runnable { preparePreview(previewGeneration.get()) }

    private data class SliderSpec(
        val section: String, val label: String, val min: Float, val max: Float, val step: Float,
        val get: (FontSettings) -> Float, val set: (FontSettings, Float) -> FontSettings,
        val suffix: String = "",
        val formatter: ((Float) -> String)? = null,
    )

    private val configLauncher = registerForActivityResult(ActivityResultContracts.CreateDocument("application/json")) { uri ->
        if (uri != null) exportConfig(uri)
    }
    private val fontLauncher = registerForActivityResult(ActivityResultContracts.CreateDocument("application/octet-stream")) { uri ->
        if (uri != null) exportFont(uri, pendingOtf)
    }
    private val importFontLauncher = registerForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        if (uri != null) importFont(uri)
    }
    private val pngLauncher = registerForActivityResult(ActivityResultContracts.CreateDocument("image/png")) { uri ->
        if (uri != null) exportPng(uri)
    }
    private val themeLauncher = registerForActivityResult(ActivityResultContracts.OpenDocumentTree()) { uri ->
        val profile = pendingProfile
        if (uri != null && profile != null) {
            runCatching { contentResolver.takePersistableUriPermission(uri, Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_GRANT_WRITE_URI_PERMISSION) }
            exportTheme(uri, profile)
        }
    }
    private val storagePermissionLauncher = registerForActivityResult(ActivityResultContracts.RequestMultiplePermissions()) { result ->
        val profile = pendingDirectProfile
        if (profile != null && result.values.all { it }) startDirectThemeExport(profile)
        else message("需要存储权限", "没有存储权限，无法自动写入厂商主题目录。你也可以使用手动选择文件夹。")
    }
    private val allFilesLauncher = registerForActivityResult(ActivityResultContracts.StartActivityForResult()) {
        val profile = pendingDirectProfile
        if (profile != null && ThemeDirectoryExporter.hasAccess(this)) startDirectThemeExport(profile)
        else message("需要文件管理权限", "请允许“管理所有文件”，应用才能把主题包写入荣耀、华为、小米等官方目录。")
    }
    private val previewLauncher = registerForActivityResult(ActivityResultContracts.StartActivityForResult()) {
        store.load(project.id)?.let {
            project = it; dirty = false; bindTexts(); renderPreview()
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContentView(R.layout.activity_editor)
        val id = intent.getStringExtra(EXTRA_PROJECT_ID) ?: run { finish(); return }
        project = store.load(id) ?: run { finish(); return }
        findViewById<MaterialToolbar>(R.id.toolbar).apply {
            inflateMenu(R.menu.editor_menu)
            setNavigationOnClickListener { saveProject(false); finish() }
            setOnMenuItemClickListener { item ->
                when (item.itemId) {
                    R.id.action_save -> saveProject(true)
                    R.id.action_import_font -> importFontLauncher.launch(arrayOf("font/ttf", "font/otf", "application/octet-stream"))
                    R.id.action_restore_font -> restoreBaseFont()
                    R.id.action_export_config -> configLauncher.launch("${fileStem()}.tfcfg")
                    R.id.action_export_ttf -> exportTtf()
                    R.id.action_export_otf -> { pendingOtf = true; fontLauncher.launch("${fileStem()}.otf") }
                    R.id.action_export_theme -> chooseThemeProfile()
                    R.id.action_export_preview -> pngLauncher.launch("${fileStem()}-预览.png")
                    R.id.action_edit_preview -> editPreview()
                    R.id.action_reset -> resetParameters()
                }
                true
            }
        }
        parameters = findViewById(R.id.parameters)
        bindTexts()
        buildSliders()
        renderPreview()
        findViewById<TextInputEditText>(R.id.projectName).doAfterTextChanged {
            if (!building) { project = project.copy(name = it?.toString().orEmpty()); dirty = true }
        }
        findViewById<TextInputEditText>(R.id.previewText).doAfterTextChanged {
            if (!building) { project = project.copy(previewText = it?.toString().orEmpty()); dirty = true; renderPreview() }
        }
        findViewById<MaterialButton>(R.id.exportTtf).setOnClickListener { exportTtf() }
        findViewById<MaterialButton>(R.id.exportOtf).setOnClickListener { pendingOtf = true; fontLauncher.launch("${fileStem()}.otf") }
        findViewById<MaterialButton>(R.id.exportTheme).setOnClickListener { chooseThemeProfile() }
        findViewById<MaterialButton>(R.id.editPreview).setOnClickListener { editPreview() }
        findViewById<MaterialButton>(R.id.randomSeed).setOnClickListener {
            val next = ((project.settings.seed * 1664525L + 1013904223L) % 999998L + 1).toInt()
            project = project.copy(settings = project.settings.copy(seed = next)); dirty = true
            buildSliders(); renderPreview(); saveProject(false)
        }
        handler.postDelayed(autosave, 60_000)
    }

    override fun onPause() { super.onPause(); saveProject(false) }
    override fun onDestroy() {
        handler.removeCallbacks(autosave)
        handler.removeCallbacks(previewRunnable)
        previewExecutor.shutdownNow()
        super.onDestroy()
    }

    private fun bindTexts() {
        building = true
        findViewById<TextInputEditText>(R.id.projectName).setText(project.name)
        findViewById<TextInputEditText>(R.id.previewText).setText(project.previewText)
        building = false
    }

    private fun renderPreview() {
        handler.removeCallbacks(previewRunnable)
        previewGeneration.incrementAndGet()
        handler.postDelayed(previewRunnable, 36)
    }

    private fun preparePreview(generation: Int) {
        val snapshot = project
        previewExecutor.execute {
            val baseFont = ProjectFontProvider.get(this, snapshot)
            val calligraphy = CalligraphyFontProvider.get(this)
            val lines = PreviewPreparation.lines(
                baseFont,
                snapshot.settings,
                snapshot.previewText.ifBlank { "输入文字以预览" },
                calligraphy,
            )
            if (generation == previewGeneration.get()) {
                runOnUiThread {
                    findViewById<FontPreviewView>(R.id.fontPreview).update(
                        baseFont,
                        snapshot.settings,
                        snapshot.previewText.ifBlank { "输入文字以预览" },
                        snapshot.previewStyle.backgroundColor,
                        snapshot.previewStyle.textColor,
                        preparedLines = lines,
                    )
                }
            }
        }
    }

    private fun specs(): List<SliderSpec> = listOf(
        SliderSpec("基础字形", "整体倾斜度", -30f, 30f, .5f, { it.slant }, { s, v -> s.copy(slant = v) }, "°"),
        SliderSpec("基础字形", "字宽", 55f, 170f, 1f, { it.width }, { s, v -> s.copy(width = v) }, "%"),
        SliderSpec("基础字形", "字高", 60f, 160f, 1f, { it.height }, { s, v -> s.copy(height = v) }, "%"),
        SliderSpec("基础字形", "字重等级", 100f, 900f, 100f, { it.weightClass.toFloat() }, { s, v -> s.copy(weightClass = v.roundToInt()) }),
        SliderSpec("基础字形", "笔画加粗（负值为减细）", -30f, 120f, 1f, { it.stroke }, { s, v -> s.copy(stroke = v) }),
        SliderSpec("基础字形", "圆角与曲线柔和度", 0f, 100f, 1f, { it.roundness }, { s, v -> s.copy(roundness = v) }),
        SliderSpec("中文连笔（按笔顺）", "连笔程度", 0f, 100f, 1f, { it.connection }, { s, v -> s.copy(connection = v) }),
        SliderSpec("中文连笔（按笔顺）", "潦草程度", 0f, 100f, 1f, { it.cursiveAmount }, { s, v -> s.copy(cursiveAmount = v) }),
        SliderSpec("中文连笔（按笔顺）", "笔画连接处分开程度", 0f, 100f, 1f, { it.junctionSeparation }, { s, v -> s.copy(junctionSeparation = v) }),
        SliderSpec("中文连笔（按笔顺）", "笔画精细度（越高笔画越清晰）", 0f, 100f, 1f, { it.strokeFineness }, { s, v -> s.copy(strokeFineness = v) }),
        SliderSpec("字距与行距", "字间距", -150f, 400f, 5f, { it.tracking }, { s, v -> s.copy(tracking = v) }, "‰ em"),
        SliderSpec("字距与行距", "行距", 70f, 220f, 5f, { it.lineSpacing }, { s, v -> s.copy(lineSpacing = v) }, "%"),
        SliderSpec("字距与行距", "基线整体偏移", -250f, 250f, 5f, { it.baselineShift }, { s, v -> s.copy(baselineShift = v) }, "‰ em"),
        SliderSpec("每笔画随机效果", "每笔画随机抖动", 0f, 100f, 1f, { it.strokeJitter }, { s, v -> s.copy(strokeJitter = v) }),
        SliderSpec("每笔画随机效果", "抖动平滑度", 0f, 100f, 1f, { it.jitterSmoothness }, { s, v -> s.copy(jitterSmoothness = v) }),
        SliderSpec("每笔画随机效果", "随机倾斜（最大角度）", 0f, 30f, .5f, { it.randomSlant }, { s, v -> s.copy(randomSlant = v) }, "°"),
        SliderSpec("每笔画随机效果", "随机旋转强度", 0f, 100f, 1f, { it.randomRotation }, { s, v -> s.copy(randomRotation = v) }),
        SliderSpec("每笔画随机效果", "随机旋转角度限制", 0f, 45f, .5f, { it.rotationLimit }, { s, v -> s.copy(rotationLimit = v) }, "°"),
        SliderSpec("每笔画随机效果", "随机基线起伏", 0f, 100f, 1f, { it.baselineJitter }, { s, v -> s.copy(baselineJitter = v) }),
        SliderSpec("每笔画随机效果", "随机字号变化", 0f, 100f, 1f, { it.sizeJitter }, { s, v -> s.copy(sizeJitter = v) }),
        SliderSpec("每笔画随机效果", "随机种子", 1f, 999999f, 1f, { it.seed.toFloat() }, { s, v -> s.copy(seed = v.roundToInt()) }),
        SliderSpec("下划线与删除线", "下划线位置", -300f, 100f, 5f, { it.underlinePosition }, { s, v -> s.copy(underlinePosition = v) }),
        SliderSpec("下划线与删除线", "下划线粗细", 10f, 200f, 5f, { it.underlineThickness }, { s, v -> s.copy(underlineThickness = v) }),
        SliderSpec("下划线与删除线", "删除线位置", 0f, 800f, 5f, { it.strikeoutPosition }, { s, v -> s.copy(strikeoutPosition = v) }),
        SliderSpec("下划线与删除线", "删除线粗细", 10f, 200f, 5f, { it.strikeoutThickness }, { s, v -> s.copy(strikeoutThickness = v) }),
    )

    private fun buildSliders() {
        building = true
        parameters.removeAllViews()
        var section = ""
        specs().forEach { spec ->
            if (spec.section != section) {
                section = spec.section
                parameters.addView(TextView(this).apply {
                    text = section; setTextAppearance(R.style.Text_TypeForge_Section)
                })
            }
            val value = spec.get(project.settings).coerceIn(spec.min, spec.max)
            val row = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL; setPadding(0, 8, 0, 6) }
            val labels = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL }
            val title = TextView(this).apply {
                text = spec.label; textSize = 15f; layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f)
            }
            val number = TextView(this).apply {
                text = spec.formatter?.invoke(value) ?: format(value, spec.suffix)
                textSize = 14f; setTextColor(0xFF355E55.toInt())
            }
            labels.addView(title); labels.addView(number); row.addView(labels)
            val slider = Slider(this).apply {
                valueFrom = spec.min; valueTo = spec.max; stepSize = spec.step; this.value = value
                setLabelFormatter { format(it, spec.suffix) }
                addOnChangeListener { _, changed, fromUser ->
                    number.text = spec.formatter?.invoke(changed) ?: format(changed, spec.suffix)
                    if (fromUser && !building) {
                        project = project.copy(settings = spec.set(project.settings, changed)); dirty = true; renderPreview()
                    }
                }
            }
            row.addView(slider); parameters.addView(row)
        }
        buildOptionControls()
        building = false
    }

    private fun buildOptionControls() {
        addOptionSection("书法字形选项")
        val modes = listOf("自动平滑", "基础字形", "行楷字形", "草书字形")
        addChoiceRow("书法字形来源", modes[project.settings.calligraphyMode], modes) { index ->
            updateSettings { it.copy(calligraphyMode = index) }
            buildSliders()
        }
        addSwitchRow("额外牵丝连接", project.settings.hairlineEnabled) { checked ->
            updateSettings { it.copy(hairlineEnabled = checked) }
        }
        addSwitchRow("保留书法笔锋", project.settings.brushEdgeEnabled) { checked ->
            updateSettings { it.copy(brushEdgeEnabled = checked) }
        }
        addNumberRow("书法压感", project.settings.pressure.toFloat(), 0f, 100f, true) { value ->
            updateSettings { it.copy(pressure = value.roundToInt()) }
        }
        addNumberRow("起笔角度", project.settings.entryAngle, -45f, 45f, false) { value ->
            updateSettings { it.copy(entryAngle = value) }
        }
        addNumberRow("收笔角度", project.settings.exitAngle, -45f, 45f, false) { value ->
            updateSettings { it.copy(exitAngle = value) }
        }

        addOptionSection("文字渐变（用于预览和 PNG）")
        addSwitchRow("启用文字渐变", project.settings.gradientEnabled) { checked ->
            updateSettings { it.copy(gradientEnabled = checked) }
        }
        addNumberRow("渐变角度", project.settings.gradientAngle, -180f, 180f, false) { value ->
            updateSettings { it.copy(gradientAngle = value) }
        }
        addColorRow("渐变起始颜色", project.settings.gradientStartColor) { color ->
            updateSettings { it.copy(gradientStartColor = color) }
        }
        addColorRow("渐变结束颜色", project.settings.gradientEndColor) { color ->
            updateSettings { it.copy(gradientEndColor = color) }
        }
    }

    private fun addOptionSection(title: String) {
        parameters.addView(TextView(this).apply {
            text = title
            setTextAppearance(R.style.Text_TypeForge_Section)
        })
    }

    private fun addSwitchRow(title: String, checked: Boolean, onChange: (Boolean) -> Unit) {
        val row = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(0, 8, 0, 8)
        }
        row.addView(TextView(this).apply {
            text = title
            textSize = 15f
            layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f)
        })
        row.addView(SwitchMaterial(this).apply {
            isChecked = checked
            setOnCheckedChangeListener { _, value -> if (!building) onChange(value) }
        })
        parameters.addView(row)
    }

    private fun addNumberRow(
        title: String,
        value: Float,
        min: Float,
        max: Float,
        integerOnly: Boolean,
        onChange: (Float) -> Unit,
    ) {
        val row = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(0, 8, 0, 8)
        }
        row.addView(TextView(this).apply {
            text = title
            textSize = 15f
            layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f)
        })
        val input = EditText(this).apply {
            setText(if (integerOnly) value.roundToInt().toString() else String.format(Locale.CHINA, "%.1f", value))
            inputType = InputType.TYPE_CLASS_NUMBER or InputType.TYPE_NUMBER_FLAG_SIGNED or
                (if (integerOnly) 0 else InputType.TYPE_NUMBER_FLAG_DECIMAL)
            layoutParams = LinearLayout.LayoutParams(220, ViewGroup.LayoutParams.WRAP_CONTENT)
        }
        fun commit() {
            val parsed = input.text?.toString()?.toFloatOrNull() ?: return
            onChange(parsed.coerceIn(min, max))
        }
        input.setOnFocusChangeListener { _, hasFocus -> if (!hasFocus) commit() }
        input.setOnEditorActionListener { _, _, _ -> commit(); true }
        row.addView(input)
        parameters.addView(row)
    }

    private fun addChoiceRow(title: String, current: String, choices: List<String>, onChoose: (Int) -> Unit) {
        val row = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(0, 8, 0, 8)
        }
        row.addView(TextView(this).apply {
            text = title
            textSize = 15f
            layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f)
        })
        row.addView(MaterialButton(this).apply {
            text = current
            setOnClickListener {
                AlertDialog.Builder(this@EditorActivity).setTitle(title).setItems(choices.toTypedArray()) { _, index ->
                    onChoose(index)
                }.setNegativeButton("取消", null).show()
            }
        })
        parameters.addView(row)
    }

    private fun addColorRow(title: String, current: Int, onChoose: (Int) -> Unit) {
        val row = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(0, 8, 0, 8)
        }
        row.addView(TextView(this).apply {
            text = title
            textSize = 15f
            layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f)
        })
        row.addView(MaterialButton(this).apply {
            text = String.format("#%08X", current)
            setOnClickListener { colorEditor(title, current, onChoose) }
        })
        parameters.addView(row)
    }

    private fun colorEditor(title: String, initial: Int, onChoose: (Int) -> Unit) {
        val input = EditText(this).apply {
            setText(String.format("#%08X", initial))
            hint = "#AARRGGBB 或 #RRGGBB"
            setSingleLine()
        }
        val container = LinearLayout(this).apply {
            setPadding(48, 30, 48, 10)
            addView(input)
        }
        AlertDialog.Builder(this).setTitle(title).setMessage("例如 #FF20241F；八位颜色前两位是透明度。")
            .setView(container).setNegativeButton("取消", null).setPositiveButton("应用") { _, _ ->
                var value = input.text.toString().trim()
                if (!value.startsWith("#")) value = "#$value"
                runCatching { Color.parseColor(value) }
                    .onSuccess(onChoose)
                    .onFailure { Toast.makeText(this, "颜色格式无效", Toast.LENGTH_SHORT).show() }
            }.show()
    }

    private fun updateSettings(change: (FontSettings) -> FontSettings) {
        project = project.copy(settings = change(project.settings))
        dirty = true
        renderPreview()
    }

    private fun format(value: Float, suffix: String): String {
        val base = if (abs(value - value.roundToInt()) < .01f) value.roundToInt().toString() else String.format(Locale.CHINA, "%.1f", value)
        return if (suffix.isEmpty()) base else "$base $suffix"
    }

    private fun saveProject(manual: Boolean) {
        if (!::project.isInitialized) return
        project = project.copy(name = findViewById<TextInputEditText>(R.id.projectName).text?.toString()?.trim().orEmpty().ifBlank { "未命名字体" })
        project = store.save(project)
        dirty = false
        findViewById<TextView>(R.id.autosaveStatus).text = "${if (manual) "已手动保存" else "已自动保存"} · ${DateFormat.format("HH:mm:ss", Date())}"
        if (manual) Toast.makeText(this, "项目已保存", Toast.LENGTH_SHORT).show()
    }

    private fun importFont(uri: Uri) {
        saveProject(false)
        Thread {
            runCatching {
                val bytes = contentResolver.openInputStream(uri)!!.use { it.readBytes() }
                val parsed = SfntFont(bytes)
                require(parsed.tables.containsKey("glyf")) {
                    "当前支持 TrueType 轮廓的 TTF/OTF；CFF 轮廓 OTF 暂不支持"
                }
                require(parsed.numGlyphs > 0) { "字体中没有可用字形" }
                store.baseFontFile(project.id).writeBytes(bytes)
            }.onSuccess {
                runOnUiThread {
                    GlyphTransformCache.clear()
                    dirty = true
                    renderPreview()
                    saveProject(false)
                    Toast.makeText(this, "基础字体已导入，当前项目将使用该字体", Toast.LENGTH_LONG).show()
                }
            }.onFailure {
                runOnUiThread { message("字体导入失败", it.message ?: "无法解析该字体") }
            }
        }.start()
    }

    private fun restoreBaseFont() {
        val file = store.baseFontFile(project.id)
        if (!file.exists()) {
            Toast.makeText(this, "当前已经是内置基础字体", Toast.LENGTH_SHORT).show()
            return
        }
        file.delete()
        GlyphTransformCache.clear()
        renderPreview()
        Toast.makeText(this, "已恢复内置基础字体", Toast.LENGTH_SHORT).show()
    }

    private fun exportTtf() { pendingOtf = false; fontLauncher.launch("${fileStem()}.ttf") }
    private fun fileStem() = project.name.ifBlank { "TypeForge" }.replace(Regex("[\\\\/:*?\"<>|]"), "_").take(60)
    private fun editPreview() {
        saveProject(false)
        previewLauncher.launch(Intent(this, PreviewImageActivity::class.java).putExtra(EXTRA_PROJECT_ID, project.id))
    }

    private fun resetParameters() {
        AlertDialog.Builder(this).setTitle("恢复空白参数？").setMessage("所有滑块恢复默认值，随机效果全部关闭。预览文字和项目名称保留。")
            .setNegativeButton("取消", null).setPositiveButton("恢复") { _, _ ->
                project = project.copy(settings = FontSettings()); dirty = true; buildSliders(); renderPreview()
            }.show()
    }

    private fun exportConfig(uri: Uri) {
        saveProject(false)
        runCatching { contentResolver.openOutputStream(uri, "wt")!!.bufferedWriter().use { it.write(store.exportConfig(project)) } }
            .onSuccess { message("配置已导出", "可将此 .tfcfg 文件导入其他设备上的字体工坊。") }
            .onFailure { message("导出失败", it.message ?: "无法写入文件") }
    }

    private fun exportFont(uri: Uri, otf: Boolean) {
        saveProject(false)
        val dialog = progressDialog()
        exporting = true
        Thread {
            runCatching {
                val baseFont = ProjectFontProvider.get(this@EditorActivity, project)
                val calligraphy = CalligraphyFontProvider.get(this@EditorActivity)
                val bytes = FontTransformer.export(baseFont, project.settings, project.name, calligraphy) { done, total ->
                    runOnUiThread { dialog.second.max = total; dialog.second.progress = done; dialog.third.text = "正在处理字形 $done / $total" }
                }
                contentResolver.openOutputStream(uri, "wt")!!.use { it.write(bytes) }
            }.onSuccess {
                runOnUiThread { dialog.first.dismiss(); exporting = false; message("字体已导出", if (otf) "已导出 OpenType 容器、TrueType 轮廓的 .otf 文件。" else "标准 TTF 已生成，可安装或用于主题包。") }
            }.onFailure {
                runOnUiThread { dialog.first.dismiss(); exporting = false; message("导出失败", it.message ?: "字体生成错误") }
            }
        }.start()
    }

    private fun exportPng(uri: Uri) {
        saveProject(false)
        Thread {
            runCatching {
                val bitmap = PreviewRenderer.render(this, project)
                contentResolver.openOutputStream(uri, "wt")!!.use { bitmap.compress(Bitmap.CompressFormat.PNG, 100, it) }
                bitmap.recycle()
            }.onSuccess { runOnUiThread { message("预览图已导出", "PNG 尺寸为 1080 × 540。") } }
                .onFailure { runOnUiThread { message("导出失败", it.message ?: "无法写入图片") } }
        }.start()
    }

    private fun chooseThemeProfile() {
        saveProject(false)
        val (auto, reason) = ThemeProfile.automaticWithReason()
        val entries = listOf("自动识别：${auto.label}（检测到 $reason）") + ThemeProfile.values().map { it.label }
        AlertDialog.Builder(this).setTitle("选择主题格式").setItems(entries.toTypedArray()) { _, index ->
            val autoChosen = index == 0
            pendingProfile = if (autoChosen) auto else ThemeProfile.values()[index - 1]
            val profile = pendingProfile!!
            val switched = when {
                autoChosen -> "已按当前系统自动选择 ${profile.label}。\n\n"
                profile == auto -> "当前系统检测结果与本格式一致。\n\n"
                else -> "注意：当前系统检测为 ${auto.label}（$reason），你手动选择了其他格式；仅建议为另一台手机导出时使用。\n\n"
            }
            AlertDialog.Builder(this).setTitle(profile.label).setMessage(switched + profile.note + "\n\n推荐目录：${profile.suggestedFolder}。应用会自动创建该目录并写入文件；也可以手动选择其他文件夹。")
                .setNegativeButton("取消", null)
                .setNeutralButton("手动选择") { _, _ ->
                    val initial = Uri.parse("content://com.android.externalstorage.documents/tree/${Uri.encode("primary:${profile.suggestedFolder}")}")
                    themeLauncher.launch(initial)
                }
                .setPositiveButton("写入推荐目录") { _, _ -> requestDirectThemeExport(profile) }.show()
        }.show()
    }

    private fun requestDirectThemeExport(profile: ThemeProfile) {
        pendingDirectProfile = profile
        if (ThemeDirectoryExporter.hasAccess(this)) {
            startDirectThemeExport(profile)
        } else if (android.os.Build.VERSION.SDK_INT >= android.os.Build.VERSION_CODES.R) {
            allFilesLauncher.launch(ThemeDirectoryExporter.permissionIntent(this))
        } else {
            storagePermissionLauncher.launch(
                arrayOf(
                    android.Manifest.permission.READ_EXTERNAL_STORAGE,
                    android.Manifest.permission.WRITE_EXTERNAL_STORAGE,
                ),
            )
        }
    }

    private fun startDirectThemeExport(profile: ThemeProfile) {
        val dialog = progressDialog()
        Thread {
            runCatching {
                ThemeDirectoryExporter.export(this, project, profile) { done, total ->
                    runOnUiThread {
                        dialog.second.max = total
                        dialog.second.progress = done
                        dialog.third.text = "正在处理字形 $done / $total"
                    }
                }
            }.onSuccess { target ->
                runOnUiThread {
                    dialog.first.dismiss()
                    AlertDialog.Builder(this).setTitle("主题文件已写入推荐目录")
                        .setMessage("文件：${target.name}\n位置：${target.absolutePath}\n\n如果主题应用没有立即显示，请重新打开主题应用或在“我的/字体”中刷新。")
                        .setNegativeButton("完成", null)
                        .setPositiveButton("打开主题") { _, _ -> ThemeExporter.openThemeApp(this) }.show()
                }
            }.onFailure {
                runOnUiThread {
                    dialog.first.dismiss()
                    message("导出失败", it.message ?: "无法写入主题目录")
                }
            }
        }.start()
    }

    private fun exportTheme(tree: Uri, profile: ThemeProfile) {
        val exportName = ThemeExporter.exportFileName(project.name, profile)
        val uri = DocumentsContract.createDocument(contentResolver, tree, "application/octet-stream", exportName)
        if (uri == null) { message("导出失败", "无法在选定目录创建文件"); return }
        val dialog = progressDialog()
        Thread {
            runCatching {
                contentResolver.openOutputStream(uri, "wt")!!.use { output ->
                    ThemeExporter.export(this, project, profile, uri, output) { done, total ->
                        runOnUiThread { dialog.second.max = total; dialog.second.progress = done; dialog.third.text = "正在处理字形 $done / $total" }
                    }
                }
            }.onSuccess {
                runOnUiThread {
                    dialog.first.dismiss()
                    AlertDialog.Builder(this).setTitle("主题文件已导出").setMessage("已生成：$exportName\n\n${profile.note}")
                        .setNegativeButton("完成", null).setPositiveButton("打开主题") { _, _ -> ThemeExporter.openThemeApp(this) }.show()
                }
            }.onFailure { runOnUiThread { dialog.first.dismiss(); message("导出失败", it.message ?: "主题生成错误") } }
        }.start()
    }

    private fun progressDialog(): Triple<AlertDialog, ProgressBar, TextView> {
        val progress = ProgressBar(this, null, android.R.attr.progressBarStyleHorizontal).apply { isIndeterminate = true }
        val text = TextView(this).apply { text = "准备字体轮廓…"; setPadding(0, 0, 0, 18) }
        val content = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL; setPadding(50, 35, 50, 20); addView(text); addView(progress)
        }
        val dialog = AlertDialog.Builder(this).setTitle("正在生成，请稍候").setView(content).setCancelable(false).show()
        return Triple(dialog, progress, text)
    }

    private fun message(title: String, text: String) = AlertDialog.Builder(this).setTitle(title).setMessage(text).setPositiveButton("好", null).show()

    companion object { const val EXTRA_PROJECT_ID = "project_id" }
}
