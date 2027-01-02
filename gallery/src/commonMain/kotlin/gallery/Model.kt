package gallery

import io.github.hshevin.marki.*
import io.github.hshevin.marki.design.*

internal data class Options(
    val page: String = "Gallery", val width: Int = 1080, val height: Int = 760, val scale: Double = 1.0,
    val appearance: Appearance = Appearance.SYSTEM, val density: Density = Density.COMFORTABLE,
    val reduced: Boolean = false, val accent: Rgba? = null, val state: String = "normal", val target: String? = null,
    val output: String? = null, val smoke: Boolean = false, val row: Int? = null,
)

internal class GalleryModel(private val options: Options) {
    val picker by lazy { ColorPickerState(Scheme.light.accent.withAlpha(192)) }
    val counters = listOf(stateOf(0), stateOf(0))
    var transferred by stateOf(12)
    var brightness by stateOf(65.0)
    val reports = stateOf(1)
    val invoices = stateOf(1)
    var alternate by stateOf(false)
    var panelShown by stateOf(true)
    var widePanel by stateOf(false)
    val rotation = MotionValue(0.0)
    val profiles = Profiles()
    val note = example.NativeEntry("在系统控件中输入")
    var covered by stateOf(false)
    val local by lazy { preview.preview() }
    var page = options.page
    val browsing = options.page == "Gallery"
    var appearance = options.appearance
    var density = options.density
    var reduced = options.reduced
    var square = false
    var accent = options.accent
    val presets = listOf("蓝" to Scheme.light.accent, "绿" to Rgba(0, 120, 94), "紫" to Rgba(104, 68, 186))
    var invalidColor = false
    var brand = colorField()
    val search = TextField("query", "搜索文件")
    val name = TextField("profile.name", "显示名称", "Ada Chen")
    var sent by stateOf(0)
    val message = TextField("message", "输入消息或粘贴代码",
        "这段代码会逐行发送消息，保留空行和缩进。\nfun send(lines: List<String>) {\n\tlines.forEach(::println)\n}",
        multiline = true, onSubmit = { sent++ })
    val transcript = TextField("transcript", "只读记录", "已连接\n准备发送\n等待输入\n连接正常",
        multiline = true, readOnly = true)
    var selection = 0
    val folders = ScrollState()
    val documents = ScrollState()
    val grid = ScrollState()
    val shortcuts = ScrollState()
    var revision = 0
    var autoSave = true
    var notifications = true
    var badges = false
    var pinned = false
    var clicks = 0
    var status = "尚未执行操作"
    var appearanceChanged: (Appearance) -> Unit = {}
    var incoming: IncomingFiles? = null
    var transfer by stateOf("")
    var latest by stateOf("")
    fun resetDrop() {
        incoming?.close()
        incoming = null
        transfer = ""
        latest = ""
        dragPath = null
    }

    var dragPath by stateOf<String?>(null)
    var chooseFiles: ((List<String>) -> Unit) -> Unit = {}
    var copy: (String) -> Boolean = { false }
    var destinations: (List<MenuEntry>) -> Boolean = { false }
    val longText = options.state == "long"
    val toast = ToastState().apply { if (options.page == "Toast") sent(longText) }
    val tableData by lazy { DataExample(false, longText, options.row) }
    val treeData by lazy { DataExample(true, longText, options.row) }
    val displayName get() = if (longText) "一个需要在很窄的窗口下仍可操作的项目名称".repeat(3) else "工作文件"
    val files = listOf("调研记录", "周会提纲", "界面规范", "发布清单", "阅读笔记", "路线图", "讨论纪要", "问题跟踪")

    fun resolve(dark: Boolean): Theme {
        val base = Theme(dark).withDensity(density)
        val themed = accent?.let { base.branded(it) } ?: base
        return themed.copy(
            shape = if (square) Shape(2.0, 4.0) else themed.shape,
            motion = themed.motion.copy(reduced = reduced),
        )
    }

    fun appearance(mode: Appearance) {
        appearance = mode
        appearanceChanged(mode)
    }

    fun toggleDensity() {
        density = if (density == Density.COMPACT) Density.COMFORTABLE else Density.COMPACT
    }

    private fun colorField() = TextField("brand.hex", "品牌色 #RRGGBB", accent?.let(Rgba::toHex).orEmpty()) { raw ->
        val value = raw.trim().removePrefix("#")
        val color = if (value.length == 6 && value.all { it.isDigit() || it.lowercaseChar() in 'a'..'f' })
            Rgba.fromHex(value) else null
        invalidColor = raw.isNotBlank() && color == null
        if (!invalidColor) accent = color
    }

    fun preset(value: Rgba?) {
        accent = value
        invalidColor = false
        brand = colorField()
    }

    fun restore() {
        preset(null)
        density = Density.COMFORTABLE
        square = false
        reduced = false
        appearance(Appearance.SYSTEM)
    }

    fun snippet(): String = buildString {
        appendLine("val design = DesignSystem { dark ->")
        append("    val base = Theme(dark).withDensity(Density.$density)")
        accent?.let { append(".branded(Rgba(${it.r}, ${it.g}, ${it.b}))") }
        appendLine()
        append("    base.copy(motion = Motion(reduced = $reduced)")
        if (square) append(", shape = Shape(2.0, 4.0)")
        appendLine(")")
        append("}")
    }
}
