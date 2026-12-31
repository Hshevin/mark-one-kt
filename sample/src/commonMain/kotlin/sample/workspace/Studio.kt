package sample.workspace

import io.github.hshevin.marki.*
import kotlin.math.roundToInt

private fun theme(dark: Boolean): SceneStyle {
    fun color(light: Int, night: Int) = Rgba.fromArgb((if (dark) night else light) or 0xff000000.toInt())
    val base = io.github.hshevin.marki.design.Theme(dark).palette
    return base.copy(
        surface = color(0xffffff, 0x22262e), text = color(0x1b2330, 0xf1f3f8), muted = color(0x586476, 0xaab4c2),
        disabled = color(0xa2abba, 0x7e8896), divider = color(0xdce1e8, 0x383f49), outline = color(0xb9c3d1, 0x586476),
        hover = color(0xf4f6fa, 0x2d323c), pressed = color(0xe7ebf2, 0x16191f), accent = color(0x285cd6, 0x82a9ff),
        onAccent = color(0xffffff, 0x111f3a), danger = color(0xc63932, 0xff9289),
    )
}

private val day = theme(false)
private val night = theme(true)
private val options = WindowOptions("io.github.hshevin.marki.studio", "MarkI Studio", 1160, 756, 860, 560) {
    if (it) night else day
}

private val SceneStyle.tint: Rgba
    get() = Rgba((surface.r * 9 + accent.r) / 10, (surface.g * 9 + accent.g) / 10, (surface.b * 9 + accent.b) / 10)

fun main(args: Array<String>) = runWindow(options) { Studio(it, "--fixed" in args) }

private class Studio(private val main: Window, fixed: Boolean) : WindowContent {
    private val art: Artwork = Artwork(::redraw)
    private val workspace: Workspace = main.workspace("studio", docking = if (fixed) null else DockOptions()) {
        center(340.0, 300.0, input = art) { scene, box -> art.paint(scene, box) }
        panel("tools", "工具", Dock.left(188.0), minWidth = 160.0, minHeight = 398.0) { scene, box ->
            tools(scene, box)
        }
        panel("layers", "图层", Dock.right(268.0), minWidth = 215.0, minHeight = 228.0) { scene, box ->
            layers(scene, box)
        }
        panel("palette", "色板", Dock.Tab("layers"), minWidth = 214.0) { scene, box ->
            palette(scene, box)
        }
        panel("properties", "属性", Dock.bottom(298.0, "layers"), minWidth = 208.0, minHeight = 238.0) { scene, box ->
            properties(checkNotNull(window), scene, box)
        }
    }

    private var preset = "A"
    private var status = if (fixed) "布局固定，可选择标签、编辑图层或拖动画布图形"
        else "拖动面板标题可停靠或拆窗，拖动画布图形可对齐"
    private fun redraw() { workspace.invalidate() }

    init {
        if (!fixed) {
            workspace.savePreset("A")
            workspace.close("tools")
            workspace.dock("properties", Dock.Tab("layers"))
            workspace.show("layers")
            workspace.savePreset("B")
            workspace.reset()
        }
    }

    private fun use(name: String) {
        main.cancelPointer()
        main.finishText()
        if (workspace.restorePreset(name)) {
            preset = name
            status = "已载入工作区 $name"
        }
    }

    private fun toggleTheme() {
        main.appearance = if (main.dark) Appearance.LIGHT else Appearance.DARK
        redraw()
    }

    override fun key(event: Key): Boolean {
        if (workspace.key(event)) return true
        if (event.command || event.alt || event.control) return false
        when (event.name) {
            "space" -> art.bypass = true
            "f3" -> toggleTheme()
            "s" -> art.options = art.options.copy(enabled = !art.options.enabled)
            else -> return art.nudge(event)
        }
        return true
    }

    override fun keyUp(event: Key) {
        workspace.keyUp(event)
        if (event.name == "space") art.bypass = false
    }
    override fun blur() { art.bypass = false; workspace.blur() }
    override fun wheel(at: Pt, dx: Double, dy: Double, zoom: Boolean) = workspace.wheel(at, dx, dy, zoom)
    override fun closed() = workspace.closed()

    override fun paint(scene: Scene, bounds: Rect) = with(scene) {
        fill(bounds, colors.surface)
        rounded(Rect(18.0, 13.0, 28.0, 28.0), colors.accent, 7.0)
        val ink = colors.onAccent
        for (x in listOf(25.0, 33.0)) for (y in listOf(20.0, 28.0))
            rounded(Rect(x, y, 6.0, 6.0), ink, if (x == 33.0 && y == 20.0) 3.0 else 1.0)
        label("MarkI Studio", Rect(56.0, 0.0, 120.0, 54.0), 16.0, strong = true)
        val left = bounds.w - 528
        if (left > 336) {
            line(188.0, 15.0, 1.0, 24.0)
            label("几何构成  /  01", Rect(208.0, 0.0, left - 220, 54.0), color = colors.muted)
        }
        if (workspace.docking != null) layoutControls(this, left)
        else label("固定布局", Rect(left + 350, 11.0, 84.0, 32.0), color = colors.muted, center = true)
        sample.tool(this, "theme", if (main.dark) "浅色" else "深色", Rect(left + 446, 11.0, 64.0, 32.0),
            name = "切换外观", hint = "切换深浅外观 (F3)", action = ::toggleTheme)
        line(0.0, 53.0, bounds.w)
        val bottom = bounds.bottom - 32
        line(0.0, bottom, bounds.w)
        val message = Rect(16.0, bottom, bounds.w - 350, 32.0)
        label(status, message, 12.0, colors.muted)
        if (describing) describe(ControlInfo("status", message, status, Role.STATUS))
        val snap = when {
            art.bypass -> "吸附已暂停"
            art.options.enabled -> "智能吸附开启"
            else -> "自由移动"
        }
        label("$snap   ·   空格暂时释放   ·   Esc 取消", Rect(bounds.right - 317, bottom, 306.0, 32.0),
            12.0, colors.muted, center = true)
        // Last so the built-in modal panel menu also owns keyboard and field navigation.
        workspace.paint(this, Rect(0.0, 54.0, bounds.w, bounds.h - 86))
    }

    private fun layoutControls(scene: Scene, left: Double) = with(scene) {
        val bar = Rect(left, 11.0, 160.0, 32.0)
        rounded(bar, colors.hover)
        for ((i, name) in listOf("A", "B").withIndex()) {
            val title = if (i == 0) "A  双栏" else "B  专注"
            sample.tool(this, "preset-$name", title, Rect(left + 2 + i * 79, 13.0, 77.0, 28.0),
                selected = preset == name, name = "载入工作区 $name") { use(name) }
        }
        sample.tool(this, "save", "保存布局", Rect(left + 166, 11.0, 84.0, 32.0), hint = "保存到工作区 $preset，本次运行有效") {
            workspace.savePreset(preset)
            status = "已在内存中保存工作区 $preset"
            redraw()
        }
        sample.tool(this, "reset", "恢复默认", Rect(left + 250, 11.0, 86.0, 32.0)) {
            workspace.reset()
            preset = "A"
            status = "已恢复默认布局"
        }
        line(left + 345, 16.0, 1.0, 22.0)
        sample.tool(this, "panels", "面板  F2", Rect(left + 356, 11.0, 85.0, 32.0)) { workspace.showPanels() }
    }

    private fun tools(scene: Scene, box: Rect) = with(scene) {
        val options = art.options
        val w = box.w
        val mode = Rect(12.0, 14.0, w - 24, 38.0)
        rounded(mode, colors.tint, 6.0)
        val icon = Pt(31.0, mode.centerY)
        for (axis in listOf(Pt(1.0, 0.0), Pt(0.0, 1.0))) {
            segment(icon - axis * 8.0, icon + axis * 8.0, colors.accent)
            for (d in listOf(-1.0, 1.0)) {
                val tip = icon + axis * (8 * d)
                for (n in listOf(-1.0, 1.0))
                    segment(tip, tip - axis * (d * 3) + axis.perp() * (n * 3), colors.accent)
            }
        }
        label("移动图形", Rect(52.0, 14.0, w - 66, 38.0), color = colors.accent, strong = true)
        label("对齐与测量", Rect(15.0, 65.0, w - 30, 28.0), 12.0, colors.muted, true)
        fun toggle(id: String, label: String, row: Int, checked: Boolean, change: () -> Unit) {
            val at = Rect(10.0, 94.0 + row * 35, w - 20, 32.0)
            val key = "option-$id"
            if (active(key)) rounded(at, colors.hover)
            scene.label(label, at.copy(x = 16.0, w = w - 60), strong = row == 0)
            val track = Rect(w - 45, at.centerY - 8, 29.0, 16.0)
            rounded(track, if (checked) colors.accent else colors.outline, 8.0)
            rounded(Rect(track.x + if (checked) 15 else 2, track.y + 2, 12.0, 12.0), colors.surface, 6.0)
            item(key, at, label, selected = checked, role = Role.CHECK_BOX, action = change)
        }
        toggle("enabled", "智能吸附  S", 0, options.enabled) { art.options = options.copy(enabled = !options.enabled) }
        toggle("edge", "边缘", 1, options.edges) { art.options = options.copy(edges = !options.edges) }
        toggle("center", "中心线", 2, options.centers) { art.options = options.copy(centers = !options.centers) }
        toggle("gap", "等间距", 3, options.equalSpacing) { art.options = options.copy(equalSpacing = !options.equalSpacing) }
        toggle("grid", "网格  24", 4, options.grid != null) {
            art.options = options.copy(grid = if (options.grid == null) SnapGrid(24.0) else null)
        }
        toggle("distance", "距离标注", 5, options.distances) { art.options = options.copy(distances = !options.distances) }
        line(16.0, 316.0, w - 32)
        if (box.h >= 435) {
            label("方向键微调位置", Rect(16.0, 328.0, w - 32, 22.0), 12.0, colors.muted)
            label("按住 Shift 每次移动 10", Rect(16.0, 351.0, w - 32, 22.0), 12.0, colors.muted)
        }
        val reset = Rect(12.0, maxOf(326.0, box.h - 48), w - 24, 34.0)
        rounded(reset, colors.hover)
        sample.tool(this, "art-reset", "重置图形位置", reset) { art.reset() }
    }

    private fun layers(scene: Scene, box: Rect) = with(scene) {
        val row = ((box.h - 22) / art.layers.size).coerceIn(32.0, 47.0)
        art.layers.asReversed().forEachIndexed { index, layer ->
            val at = Rect(9.0, 10 + index * row, box.w - 18, row - 3)
            val key = "select-${layer.id}"
            val selected = art.selected === layer
            if (selected || active(key)) rounded(at, if (selected) colors.tint else colors.hover)
            val sample = Rect(19.0, at.centerY - 11, 22.0, 22.0)
            rounded(sample, if (layer.visible) layer.color else colors.disabled, if (layer.id == "sun") 11.0 else 4.0)
            val name = layer.name.text.ifBlank { "未命名" }
            label(name, Rect(53.0, at.y, box.w - 116, at.h), strong = selected,
                color = if (!layer.visible) colors.disabled else if (selected) colors.accent else colors.text)
            item(key, at, name, selected) { art.select(layer) }
            val eye = Rect(box.right - 45, at.centerY - 14, 28.0, 28.0)
            val ink = if (layer.visible) colors.muted else colors.disabled
            val p = eye.center
            for (d in listOf(-1.0, 1.0)) curve(p - Pt(8.0, 0.0), p + Pt(-4.0, 7.0 * d),
                p + Pt(4.0, 7.0 * d), p + Pt(8.0, 0.0), ink, 1.2)
            if (layer.visible) rounded(Rect(p.x - 2.3, p.y - 2.3, 4.6, 4.6), ink)
            else segment(p - Pt(6.0, 6.0), p + Pt(6.0, 6.0), ink)
            item("visible-${layer.id}", eye, "显示$name", selected = layer.visible, role = Role.CHECK_BOX) {
                layer.visible = !layer.visible
                redraw()
            }
        }
    }

    private fun palette(scene: Scene, box: Rect) = with(scene) {
        val size = (box.w - 54) / 3
        for ((i, color) in swatches.withIndex()) {
            val pos = Rect(16 + i % 3 * (size + 10), 16 + i / 3 * (size + 10), size, size)
            swatch(scene, "palette-$i", pos, color)
        }
        label("将颜色应用到当前图层", Rect(16.0, size * 2 + 36, box.w - 32, 28.0), 12.0, colors.muted)
    }

    private fun swatch(scene: Scene, id: String, box: Rect, ink: Rgba) = with(scene) {
        val layer = art.selected
        val selected = layer.color == ink
        if (selected || active(id)) {
            rounded(box.outset(3.0), if (selected) colors.accent else colors.outline, 7.0)
            rounded(box.outset(2.0), colors.surface, 6.0)
        }
        rounded(box, ink, 4.0)
        val hex = Rgba.toHex(ink).uppercase()
        item(id, box, "填充 $hex", selected = selected, subject = layer.id, hint = hex) {
            layer.color = ink
            redraw()
        }
    }

    private fun properties(host: Window, scene: Scene, box: Rect) = with(scene) {
        val layer = art.selected
        val area = art.selection
        label("图层名称", Rect(16.0, 8.0, box.w - 32, 23.0), 12.0, colors.muted)
        val field = Rect(16.0, 35.0, box.w - 32, 30.0)
        rounded(field.outset(1.0), colors.outline, 5.0)
        host.field(scene, layer.name, field, FieldStyle(host.dark, colors.hover, colors.text, selectAll = true))
        val half = (box.w - 42) / 2
        val metrics = listOf("X" to area.x, "Y" to area.y, "W" to area.w, "H" to area.h)
        metrics.forEachIndexed { index, (name, value) ->
            val at = Rect(16 + index % 2 * (half + 10), 78.0 + index / 2 * 36, half, 29.0)
            rounded(at, colors.hover, 4.0)
            fixed(name, at.copy(x = at.x + 9, w = 16.0), 12.0, colors.muted)
            val number = value.roundToInt().toString()
            fixed(number, at.copy(x = at.x + 35, w = at.w - 42), 12.0)
            if (describing) describe(ControlInfo("metric-$name", at, name, Role.TEXT, value = number, subject = layer.id))
        }
        label("填充颜色", Rect(16.0, 150.0, box.w - 32, 27.0), 12.0, colors.muted)
        val step = (box.w - 24) / swatches.size
        for ((i, color) in swatches.withIndex()) {
            val size = minOf(26.0, step - 9)
            swatch(scene, "color-$i", Rect(17 + step * i, 181.0, size, size), color)
        }
    }
}
