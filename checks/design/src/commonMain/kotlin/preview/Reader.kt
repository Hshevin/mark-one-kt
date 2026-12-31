package preview

import io.github.hshevin.marki.*
import io.github.hshevin.marki.design.*

private class Chapter(val key: String, val title: String, val body: String, val note: String) {
    val edit = TextField("edit", "补充批注")
}

/** Public artifact consumer and offscreen recipe. Use one instance per window. */
class Reader(private val detach: (String, Pt) -> Unit) {
    private var chapters = listOf(
        Chapter("shore", "沿岸调查", "清晨六点，水位退至石阶下方。沿旧堤向北步行，露出的沙洲上有三种不同深度的足迹。",
            "与五月的记录对照，沙洲的北缘又向外延伸了两米。"),
        Chapter("birds", "候鸟观测", "十七只白鹭在入海口停留。风向转东后，鸟群分成两队，依次飞向芦苇丛。",
            "复核照片的时间戳，第一次起飞发生在日出后十二分钟。"),
        Chapter("tide", "潮汐与水位变化", "同一根标尺在午后已没入水中。靠近桥墩的漩涡消失，漂浮的树叶开始向上游移动。",
            "下一次采样应避开船只靠岸的时段。"),
    )
    private var current = chapters.first().key
    private var ratio = .5
    private var saved = ratio
    private var comment: Chapter? = null
    private val viewport = ScrollState()
    private val pages = List(2) { ScrollState() }

    private fun select(key: String) {
        if (chapters.any { it.key == key }) current = key
    }

    private fun drop(intent: DocumentDrop) {
        val doc = chapters.find { it.key == intent.id } ?: return
        if (intent.outside) return detach(doc.key, intent.point)
    }

    private fun move(id: String, index: Int) {
        val doc = chapters.find { it.key == id } ?: return
        if (index in chapters.indices) chapters = chapters.toMutableList().apply { remove(doc); add(index, doc) }
    }

    private fun Ui.paper(doc: Chapter, index: Int) {
        // scrollArea reserves up to ten units on the trailing edge. Mirror that
        // gutter on the leading edge, including the quarter-width narrow limit.
        layout("paper", LayoutPolicy { scope ->
            val leading = minOf(10.0, scope.width / 5)
            val content = scope.measure(0, scope.width - leading)
            LayoutResult(content, 0.0) { place(0, leading, 0.0, height) }
        }, size = Size.Grow) {
            scrollArea("scroll", doc.title, pages[index]) { view ->
                panel("page", gap = Space.MD, padding = Space.MD, size = Size(minHeight = view.height)) {
                    text("edition", if (index == 0) "野外记录   /   当前文档" else "野外记录   /   对照文档",
                        theme.type.caption, Tone.MUTED)
                    title("title", doc.title)
                    text("paragraph", doc.body)
                    text("note", doc.note, tone = Tone.MUTED)
                    button("read", "查看批注", subject = doc.key) {
                        if (chapters.contains(doc)) comment = doc
                    }
                }
            }
        }
    }

    fun screen(): Ui.() -> Unit = {
        val tabs = DocumentTabs(chapters.map { DocumentTab(it.key, it.title, chapters.size > 1) }, current,
            DocumentTabStyle(minPitch = 120.0, closeVisibility = CloseVisibility.SELECTED_OR_HOVERED))
        column("reader", padding = Space.MD, size = Size.Grow) {
            documentTabs("documents", "全部文档", tabs, onSelect = ::select, onDrop = ::drop, onMove = ::move, onClose = { id ->
                if (chapters.size > 1 && chapters.any { it.key == id }) {
                    chapters = chapters.filterNot { it.key == id }
                    if (current == id) current = chapters.first().key
                }
            }, drawTab = { doc, close ->
                val palette = theme.palette
                val paper = if (state.selected) palette.surface else if (state.hovered) palette.hover else background
                panel(bounds, paper, palette.focus.takeIf { state.focused })
                if (state.selected && !state.focused) {
                    val corner = theme.shape.corner
                    fill(bounds.copy(y = bounds.h - corner, h = corner), paper)
                }
                val pad = theme.space.sm
                val end = close?.bounds?.x ?: bounds.w
                text(doc.title, bounds.copy(x = pad, w = (end - 2 * pad).coerceAtLeast(0.0)),
                    theme.type.label, if (state.selected) palette.text else palette.muted, paper)
                if (close != null) {
                    if (close.state.focused) panel(close.bounds, paper, palette.focus)
                    icon(Icon.CLOSE, close.bounds, if (close.state.hovered) palette.danger else palette.muted)
                }
            })
            scrollArea("workspace", "对照阅读", viewport) { view ->
                val first = chapters.first { it.key == current }
                val other = chapters.firstOrNull { it !== first }
                if (other == null) paper(first, 0)
                else {
                    val axis = if (view.width >= 560) Axis.HORIZONTAL else Axis.VERTICAL
                    splitView("compare", "调整文档分栏", ratio, SplitLayout(axis, minFirst = 120.0, minSecond = 120.0),
                        subject = first.key + "/" + other.key, onPreview = { ratio = it },
                        onCommit = { ratio = it; saved = it },
                        first = { paper(first, 0) }, second = { paper(other, 1) })
                }
            }
            text("status", "河口手记    /    ${chapters.size} 份文档    /    已保存比例 ${(saved * 100).toInt()}%",
                theme.type.caption, Tone.MUTED)
        }
        val note = comment
        anchoredPopup("annotation", note != null, "批注", Rect(32.0, 70.0, 0.0, 0.0), subject = note?.key,
            onDismiss = { if (comment === note) comment = null }) {
            if (note != null) textField(note.edit)
            text("words", note?.note.orEmpty().repeat(24))
        }
    }
}

fun preview(reader: Reader = Reader { _, _ -> }): Ui.() -> Unit = reader.screen()
