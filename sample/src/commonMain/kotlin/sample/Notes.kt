package sample

import io.github.hshevin.marki.*

private fun gray(value: Int) = Rgba(value, value, value)
private fun palette(dark: Boolean): Colors {
    fun tone(level: Int) = gray(if (dark) 255 - level else level)
    return Colors(tone(255), tone(24), tone(100), tone(158), tone(230), tone(132), tone(242),
        tone(224), tone(40), tone(255), if (dark) Rgba(242, 147, 140) else Rgba(179, 38, 30))
}

private val day = palette(false)
private val night = palette(true)
private val sample = WindowOptions("io.github.hshevin.marki.notes", "MarkI Notes", 860, 560, 660, 450) {
    if (it) night else day
}

private const val ROW = 58.0
private const val HANDLE = 22.0

private fun Scene.caption(
    id: String, words: String, at: Rect, size: Double = 13.0, role: Role = Role.TEXT, subject: String? = null,
) {
    label(words, at, size, colors.secondary)
    if (describing) describe(ControlInfo(id, at, words, role, subject = subject))
}

private class InputExample(private val window: Window, private val back: () -> Unit) : WindowContent {
    private val list = ListView()
    private var rail = Rect(0.0, 0.0, 0.0, 0.0)
    private var selected = 0
    private var value = readOnly(0)
    private var sidebar = 218.0
    private var directory: String? = null
    private val pan = ScrollState()
    private var preview = Rect(0.0, 0.0, 0.0, 0.0)
    private val ruler = (1..24).joinToString("   ") { it.toString().padStart(3, '0') }
    private val password = TextField("password", "安全输入", password = true)

    private fun title(index: Int) = "第 ${index + 1} 行"
    private fun enabled(index: Int) = index != 1
    private fun readOnly(index: Int) = TextField("number", "只读内容", title(index), readOnly = true)

    private fun row(index: Int) = ListRow("line-$index", title(index), enabled = enabled(index)) {
        window.cancelPointer()
        window.finishText()
        if (selected != index) {
            selected = index
            value = readOnly(index)
        }
        window.invalidate()
    }

    override fun key(event: Key): Boolean {
        if (event.name == "escape") { back(); return true }
        return list.key(event, COUNT, HEIGHT, selected, ::row)
    }

    override fun scroll(at: Pt, by: Pt) {
        if (rail.contains(at) && list.scroll.scroll(by.y)) window.invalidate()
        if (preview.contains(at) && pan.scroll(if (by.x != 0.0) by.x else by.y)) window.invalidate()
    }

    override fun paint(scene: Scene, bounds: Rect) = with(scene) {
        val panes = SplitPane(bounds, Axis.HORIZONTAL, sidebar, minFirst = 180.0, minSecond = 370.0)
        val side = panes.position
        val x = side + 28
        val width = bounds.w - x - 28
        fill(bounds, colors.paper)
        label("一万行", Rect(21.0, 12.0, 90.0, 36.0), 20.0, strong = true)
        button("back", "返回便笺", Rect(side - 98, 14.0, 84.0, 32.0), hint = "返回便笺并清空安全输入 (Esc)", action = back)
        rail = Rect(9.0, 60.0, side - 18, bounds.h - 70)
        list.paint(scene, "lines", "一万行", rail, COUNT, HEIGHT, selected, ::row, window::invalidate) { i, at ->
            if (i == selected || active("line-$i")) rounded(at.copy(h = HEIGHT - 2),
                if (i == selected) colors.pressed else colors.hover)
            label(title(i), Rect(12.0, at.y, at.w - 22, HEIGHT), 14.0, if (enabled(i)) colors.text else colors.disabled)
        }
        label("输入示例", Rect(x, 12.0, width - 116, 36.0), 20.0, strong = true)
        button("directory", "选择文件夹…", Rect(x + width - 110, 14.0, 110.0, 32.0)) {
            window.chooseDirectory("选择示例文件夹") { path ->
                if (path != null) { directory = path; window.invalidate() }
            }
        }
        line(x, 59.0, width)
        label("只读内容", Rect(x, 82.0, width, 25.0), strong = true)
        window.field(scene, value, Rect(x, 111.0, width, 34.0))
        line(x, 147.0, width)
        caption("copy-number", "选中左侧一行后，可以在这里复制行号。", Rect(x, 154.0, width, 24.0))
        label("安全输入", Rect(x, 212.0, width, 25.0), strong = true)
        caption("password-help", "返回便笺时清空。请勿输入真实密码。", Rect(x, 284.0, width, 24.0))
        window.field(scene, password, Rect(x, 241.0, width, 34.0))
        line(x, 277.0, width)
        caption("directory-name", directory ?: "只显示所选文件夹的路径。", Rect(x, 319.0, width, 23.0))
        preview = Rect(x, 352.0, width, 69.0)
        val advance = fixedWidth(ruler, 13.0) ?: 0.0
        val content = 56.0 + advance
        pan.layout(content, width)
        inside(preview) {
            val left = -pan.offset
            curve(Pt(left + 2, 32.0), Pt(left + 21, 32.0), Pt(left + 21, 10.0), Pt(left + 44, 10.0), colors.text)
            segment(Pt(left + 44, 10.0), Pt(left + content, 10.0), colors.secondary, 1.0)
            fixed(ruler, Rect(left + 50, 17.0, advance + 4, 30.0), 13.0)
        }
        pan.bar(scene, "ruler", "横向滚动刻度", Rect(x, preview.bottom - 14, width, 14.0),
            Axis.HORIZONTAL, window::invalidate)
        panes.handle(scene, "divider", "调整列表宽度") { sidebar = it; window.invalidate() }
    }

    private companion object {
        const val COUNT = 10_000
        const val HEIGHT = 36.0
    }
}

private class Note(id: Int, title: String, body: String, private val edit: () -> Unit) {
    val key = "note-$id"
    val title = TextField("$key-title", "标题", title) { edit() }
    var body = text(body)
    var file: String? = null
    var position = Pt(.23, .48)

    private fun text(value: String) = TextField("$key-body", "写点什么…", value, multiline = true) { edit() }
    fun append(value: String) {
        body = text(if (body.text.isBlank()) value else body.text + "\n" + value)
        edit()
    }
}

private class Notes(private val window: Window) : WindowContent {
    private var dirty = false
    private var status = ""
    private var serial = 0
    private fun dirty() { dirty = true; status = ""; window.invalidate() }
    private fun note(title: String, body: String) = Note(++serial, title, body, ::dirty)
    private val items = mutableListOf(
        note("旅途清单", "带上相机、胶卷和笔记本。\n周六傍晚去海边，拍一张日落。\n\n下方的小方块可以拖动，按 Esc 取消。"),
        note("读书摘记", "记下喜欢的句子，或从剪贴板追加一段文字。"),
        note("周末计划", "去旧书店，再沿着河堤走一圈。"),
        note("文件参考", "选择本机文件只会显示路径，不会打开或修改文件。"),
        note("快捷操作", "按 Tab 切换输入框。按住主修饰键再按 Enter 可以结束多行输入。"),
        note("草稿", "这些便笺只保留到关闭窗口。重要的内容请先复制到别处。"),
        note("展览", "留出半天时间，看看新馆的常设展。"),
        note("晚餐", "蘑菇、番茄、罗勒和意面。"),
        note("灵感", "用一周记录每天同一扇窗的光线。"),
        note("待办", ""),
    )
    private var selected = 0
    private val current get() = items[selected]
    private val list = ListView()
    private var rail = Rect(0.0, 0.0, 0.0, 0.0)
    private var preview: Pt? = null
    private var menu: MenuState? = null
    private var example: InputExample? = null

    private fun row(index: Int): ListRow {
        val note = items[index]
        return ListRow(note.key, note.title.text.ifBlank { "新便笺" }) { select(index) }
    }

    private fun select(index: Int) {
        window.cancelPointer()
        window.finishText()
        selected = index
        preview = null
        status = ""
        window.invalidate()
    }

    private fun add() {
        window.cancelPointer()
        window.finishText()
        items.add(0, note("", ""))
        selected = 0
        list.scroll.scrollTo(0.0)
        dirty()
    }

    private fun showMenu() {
        window.cancelPointer()
        window.finishText()
        val note = current
        fun appearance(id: String, label: String, mode: Appearance) =
            MenuEntry(id, label, checked = mode == window.appearance) { window.appearance = mode }
        menu = MenuState(listOf(
            appearance("system", "跟随系统", Appearance.SYSTEM),
            appearance("light", "浅色", Appearance.LIGHT),
            appearance("dark", "深色", Appearance.DARK),
            MenuEntry("example", "输入与列表", detail = "一万行") {
                example = InputExample(window) {
                    window.cancelPointer()
                    window.finishText()
                    example = null
                    window.invalidate()
                }
            },
            MenuEntry("saveAs", "选择另存位置…", detail = "只看路径") {
                window.chooseSaveFile(noteDestination()) { path ->
                    if (current === note && path != null) {
                        status = path
                        window.invalidate()
                    }
                }
            },
            MenuEntry("print", "打印分页示例…", detail = "模拟数据") {
                window.print(printExample()) { result ->
                    status = when (result) {
                        PrintResult.Submitted -> "系统已接收打印工作"
                        PrintResult.Cancelled -> "已取消打印"
                        is PrintResult.Failed -> "打印失败 · ${result.message}"
                    }
                    window.invalidate()
                }
            },
            MenuEntry("clear", "清除参考路径", enabled = note.file != null, danger = true) {
                note.file = null
                dirty()
            },
        ))
        window.invalidate()
    }

    private fun dismiss() {
        window.cancelPointer()
        menu = null
    }

    override fun blur() {
        if (menu != null) { dismiss(); window.invalidate() }
    }

    override fun closed() {
        menu = null
        example = null
    }

    private fun choose() {
        window.finishText()
        val note = current
        window.chooseFile("选择参考文件") { path ->
            if (path != null && current === note) {
                note.file = path
                dirty()
            }
        }
    }

    private fun copy() {
        window.finishText()
        status = if (window.copy(current.body.text)) "正文已复制" else "无法复制"
        window.invalidate()
    }

    override fun key(event: Key): Boolean {
        example?.let { return it.key(event) }
        menu?.let { return it.key(event, ::dismiss, window::invalidate) }
        if (event.name == "f1") { showMenu(); return true }
        if (event.command && !event.alt && !event.shift) {
            when (event.name) {
                "n" -> add()
                "o" -> choose()
                "c" -> if (current.body.text.isNotEmpty()) copy() else return false
                else -> return false
            }
            return true
        }
        return list.key(event, items.size, ROW, selected, ::row)
    }

    override fun scroll(at: Pt, by: Pt) {
        example?.let { return it.scroll(at, by) }
        val changed = menu?.scroll(by.y) ?: (rail.contains(at) && list.scroll.scroll(by.y))
        if (changed) window.invalidate()
    }

    override fun mayClose(reason: CloseReason) = !dirty || reason == CloseReason.SESSION_END ||
        window.confirm("关闭后所有便笺都会清空。仍要退出吗？", "退出", "继续编辑")

    override fun paint(scene: Scene, bounds: Rect): Unit = with(scene) {
        example?.let { return@with it.paint(scene, bounds) }
        val w = bounds.w
        val h = bounds.h
        val side = (w * .27).coerceIn(190.0, 256.0)
        val c = colors
        fill(bounds, c.paper)
        label("便笺", Rect(21.0, 12.0, side - 108, 36.0), 20.0, strong = true)
        button("new", "＋ 新建", Rect(side - 86, 14.0, 72.0, 32.0), on = true,
            name = "新建便笺", hint = "新建便笺后按 Tab 输入标题") { add() }
        rail = Rect(9.0, 60.0, side - 18, h - 70)
        list.paint(scene, "notes", "便笺", rail, items.size, ROW, selected, ::row, window::invalidate) { i, at ->
            val note = items[i]
            if (note === current || active(note.key)) rounded(at.copy(h = ROW - 4), if (note === current) c.pressed else c.hover)
            label(note.title.text.ifBlank { "新便笺" }, Rect(12.0, at.y + 5, at.w - 22, 23.0), 14.0, strong = true)
            label(note.body.text.ifBlank { "空白" }, Rect(12.0, at.y + 28, at.w - 22, 21.0), 12.0, c.secondary)
        }
        line(side, 0.0, 1.0, h)
        val x = side + 24
        val right = w - 24
        val width = right - x
        button("copy", "复制正文", Rect(x - 6, 14.0, 78.0, 32.0), enabled = current.body.text.isNotEmpty(),
            subject = current.key, hint = "复制整篇便笺的正文") { copy() }
        button("paste", "追加粘贴", Rect(x + 75, 14.0, 78.0, 32.0), subject = current.key, hint = "粘贴到正文末尾") {
            val value = window.paste()
            if (value.isNullOrEmpty()) { status = "剪贴板中没有文字"; window.invalidate() } else current.append(value)
        }
        button("open", "选择文件…", Rect(x + 156, 14.0, 89.0, 32.0), subject = current.key, hint = "只记录文件路径") { choose() }
        val theme = when (window.appearance) {
            Appearance.SYSTEM -> "跟随系统"
            Appearance.LIGHT -> "浅色"
            Appearance.DARK -> "深色"
        }
        val anchor = Rect(right - 111, 14.0, 111.0, 32.0)
        button("theme", "外观 · $theme", anchor, name = "外观与示例 · $theme", hint = "外观与示例 (F1)", action = ::showMenu)
        line(x, 59.0, width)
        window.field(this, current.title, Rect(x, 74.0, width, 30.0))
        line(x, 113.0, width)
        window.field(this, current.body, Rect(x, 126.0, width, h - 314.0))
        caption("file", current.file ?: "未关联文件", Rect(x, h - 180, width, 28.0), 12.0, subject = current.key)
        val area = Rect(x, h - 145, width, 82.0)
        rounded(area, c.hover)
        label("拖动方块", Rect(area.right - 84, area.bottom - 29, 70.0, 24.0), 12.0, c.secondary, center = true)
        val note = current
        val pos = preview ?: note.position
        val dx = area.w - HANDLE
        val dy = area.h - HANDLE
        val square = Rect(area.x + dx * pos.x, area.y + dy * pos.y, HANDLE, HANDLE)
        rounded(square, c.strong, 4.0)
        var start: Pt? = null
        drag("marker-${note.key}", square, "便笺标记", cancel = { preview = null; window.invalidate() }, finish = {
            val end = preview
            preview = null
            if (end != null && end != note.position) { note.position = end; dirty() }
        }) { point ->
            val from = start ?: point.also { start = it }
            preview = Pt((pos.x + (point.x - from.x) / dx).coerceIn(0.0, 1.0),
                (pos.y + (point.y - from.y) / dy).coerceIn(0.0, 1.0))
            window.invalidate()
        }
        caption("status", status.ifEmpty { "示例仅在内存中保留内容" },
            Rect(x, h - 50, width - 202, 36.0), 12.0, Role.STATUS)
        button("dirty", if (dirty) "退出前确认 · 开" else "退出前确认 · 关", Rect(right - 193, h - 48, 118.0, 32.0),
            selected = dirty, role = Role.CHECK_BOX, name = "退出前确认") {
            dirty = !dirty
            window.invalidate()
        }
        button("quit", "退出", Rect(right - 65, h - 48, 65.0, 32.0)) { window.requestClose() }
        menu?.paint(this, "menu", "外观与示例", anchor, bounds, ::dismiss, window::invalidate)
    }
}

private fun noteDestination() = SaveFileOptions("MarkI Save", "Note 1",
    listOf(SaveFileType("Text", "txt"), SaveFileType("Markdown", "md")))

fun main(args: Array<String>) {
    val directory = args.takeIf { it.size == 2 && it[0] == "--save-type-probe" }?.get(1)
    if (directory == null && args.singleOrNull() != "--save-probe") return runWindow(sample, ::Notes)
    runWindow(sample) { window ->
        window.after(200) {
            if (directory == null) {
                check(window.chooseSaveFile(noteDestination()) { path ->
                    println("MARKI_SAVE=${path ?: "<cancel>"}")
                    window.requestClose()
                })
            } else {
                val editable = SaveFileType("Editable", "pdf")
                val flat = SaveFileType("Flattened", "pdf")
                val request = SaveFileOptions("MarkI Save", suggestedFileName("Sample:2026"),
                    listOf(editable, flat), initialDirectory = directory)
                check(window.chooseSaveDestination(request) { choice ->
                    println("MARKI_SAVE=${choice?.path} index=${choice?.typeIndex} flat=${choice?.type === flat}")
                    window.requestClose()
                })
            }
        }
        object : WindowContent {
            override fun paint(scene: Scene, bounds: Rect) = scene.fill(bounds, scene.colors.paper)
        }
    }
}
