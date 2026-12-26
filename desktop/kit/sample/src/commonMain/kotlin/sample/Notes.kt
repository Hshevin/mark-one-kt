package sample

import com.rheniumnote.core.geometry.Pt
import com.rheniumnote.core.geometry.Rect
import com.rheniumnote.core.model.Rgba
import com.rheniumnote.kit.*
import kotlin.math.max
import kotlin.math.min

private fun gray(value: Int) = Rgba(value, value, value)
private fun palette(dark: Boolean): Colors {
    fun tone(level: Int) = gray(if (dark) 255 - level else level)
    return Colors(tone(255), tone(24), tone(100), tone(158), tone(230), tone(132), tone(242),
        tone(224), tone(40), tone(255), if (dark) Rgba(242, 147, 140) else Rgba(179, 38, 30))
}

private val day = palette(false)
private val night = palette(true)
private val sample = WindowOptions("org.example.kit.notes", "Kit Notes", 860, 560, 660, 450) {
    if (it) night else day
}

private const val ROW = 58.0
private const val HANDLE = 22.0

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
    private var current = items.first()
    private var rail = Rect(0.0, 0.0, 0.0, 0.0)
    private var offset = 0.0
    private var preview: Pt? = null
    private val maximum get() = max(0.0, items.size * ROW - rail.h)

    private fun select(note: Note) {
        window.cancelPointer()
        window.finishText()
        current = note
        preview = null
        status = ""
        window.invalidate()
    }

    private fun add() {
        val entry = note("", "")
        items.add(0, entry)
        offset = 0.0
        select(entry)
        dirty()
    }

    private fun choose() {
        window.finishText()
        val path = window.chooseFile("选择参考文件") ?: return
        current.file = path
        dirty()
    }

    private fun copy() {
        window.finishText()
        status = if (window.copy(current.body.text)) "正文已复制" else "无法复制"
        window.invalidate()
    }

    override fun key(event: Key): Boolean {
        if (event.command && !event.alt && !event.shift) {
            when (event.name) {
                "n" -> add()
                "o" -> choose()
                "c" -> if (current.body.text.isNotEmpty()) copy() else return false
                else -> return false
            }
            return true
        }
        return false
    }

    override fun scroll(at: Pt, by: Pt) {
        if (!rail.contains(at)) return
        val next = (offset + by.y).coerceIn(0.0, maximum)
        if (next != offset) { offset = next; window.invalidate() }
    }

    override fun mayClose(reason: CloseReason) = !dirty || reason == CloseReason.SESSION_END ||
        window.confirm("关闭后所有便笺都会清空。仍要退出吗？", "退出", "继续编辑")

    override fun paint(scene: Scene, bounds: Rect) = with(scene) {
        val w = bounds.w
        val h = bounds.h
        val side = (w * .27).coerceIn(190.0, 256.0)
        val c = colors
        fill(bounds, c.paper)
        label("便笺", Rect(21.0, 12.0, side - 108, 36.0), 20.0, strong = true)
        button("new", "＋ 新建", Rect(side - 86, 14.0, 72.0, 32.0), on = true) { add() }
        rail = Rect(9.0, 60.0, side - 18, h - 70)
        offset = offset.coerceIn(0.0, maximum)
        inside(rail) {
            val first = (offset / ROW).toInt()
            val last = min(items.lastIndex, ((offset + rail.h) / ROW).toInt())
            for (i in first..last) {
                val note = items[i]
                val y = i * ROW - offset
                val row = Rect(0.0, y, rail.w - 5, ROW - 4)
                if (note === current || active(note.key)) rounded(row, if (note === current) c.pressed else c.hover)
                val title = note.title.text.ifBlank { "新便笺" }
                label(title, Rect(12.0, y + 5, row.w - 22, 23.0), 14.0, strong = true)
                label(note.body.text.ifBlank { "空白" }, Rect(12.0, y + 28, row.w - 22, 21.0), 12.0, c.secondary)
                item(note.key, row, title, selected = note === current) { select(note) }
            }
            if (maximum > 0) {
                val thumb = rail.h * rail.h / (items.size * ROW)
                rounded(Rect(rail.w - 3, offset * (rail.h - thumb) / maximum, 3.0, thumb), c.outline)
            }
        }
        line(side, 0.0, 1.0, h)
        val x = side + 24
        val right = w - 24
        val width = right - x
        button("copy", "复制正文", Rect(x - 6, 14.0, 78.0, 32.0), enabled = current.body.text.isNotEmpty()) { copy() }
        button("paste", "追加粘贴", Rect(x + 75, 14.0, 78.0, 32.0)) {
            val value = window.paste()
            if (value.isNullOrEmpty()) { status = "剪贴板中没有文字"; window.invalidate() } else current.append(value)
        }
        button("open", "选择文件…", Rect(x + 156, 14.0, 89.0, 32.0)) { choose() }
        val theme = when (window.appearance) {
            Appearance.SYSTEM -> "跟随系统"
            Appearance.LIGHT -> "浅色"
            Appearance.DARK -> "深色"
        }
        button("theme", "外观 · $theme", Rect(right - 111, 14.0, 111.0, 32.0)) {
            window.appearance = when (window.appearance) {
                Appearance.SYSTEM -> Appearance.DARK
                Appearance.DARK -> Appearance.LIGHT
                Appearance.LIGHT -> Appearance.SYSTEM
            }
        }
        line(x, 59.0, width)
        window.field(this, current.title, Rect(x, 74.0, width, 30.0))
        line(x, 113.0, width)
        window.field(this, current.body, Rect(x, 126.0, width, h - 314.0))
        label(current.file ?: "未关联文件", Rect(x, h - 180, width, 28.0), 12.0, c.secondary)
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
        label(status.ifEmpty { "示例仅在内存中保留内容" }, Rect(x, h - 50, width - 202, 36.0), 12.0, c.secondary)
        button("dirty", if (dirty) "退出前确认 · 开" else "退出前确认 · 关", Rect(right - 193, h - 48, 118.0, 32.0), on = dirty) {
            dirty = !dirty
            window.invalidate()
        }
        button("quit", "退出", Rect(right - 65, h - 48, 65.0, 32.0)) { window.requestClose() }
    }
}

fun main() = runWindow(sample, ::Notes)
