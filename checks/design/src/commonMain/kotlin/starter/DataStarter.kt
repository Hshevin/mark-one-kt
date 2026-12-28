package starter

import io.github.hshevin.marki.*
import io.github.hshevin.marki.design.*

/** A separate application using the public artifact only. Run with --data, optionally --smoke. */
internal fun dataStarter(smoke: Boolean) {
    val design = DesignSystem()
    val probe = if (smoke) DataProbe() else null
    runWindow(design.options("org.example.library", "MarkI Library", width = 760, height = 540)) { window ->
        val library = Library()
        val ui = UiState(window)
        if (probe != null) window.after(15000) { window.requestClose() }
        object : WindowContent {
            override fun paint(scene: Scene, bounds: Rect) {
                val page: Ui.() -> Unit = { library.paint(this) }
                val theme = design.theme(window.dark)
                if (probe == null) return ui.paint(scene, bounds, theme, body = page)
                val counts = Counts()
                library.reads = counts
                val controls = scene.describeControls { ui.paint(scene, bounds, theme, counts, page) }
                library.reads = null
                probe.frame(window, ui, library, counts, controls)
            }

            override fun key(event: Key) = ui.key(event)
            override fun wheel(at: Pt, dx: Double, dy: Double, zoom: Boolean) = ui.wheel(at, dx, dy, zoom)
            override fun blur() = ui.blur()
            override fun closed() {
                ui.clear()
                probe?.close()
            }
        }
    }
    probe?.verify()
}

private data class Book(val number: Int, val title: String, val revision: Int = 1) {
    val id get() = "book$number"
}

private class Library {
    var reads: Counts? = null
    var folders = false
    private fun rows(count: Int) = IndexedRows(count, { id ->
        id.removePrefix("book").toIntOrNull()?.takeIf { it in 1..count && id == "book$it" }?.minus(1) ?: -1
    }) { index ->
        reads?.let { it.rows++ }
        Book(index + 1, "资料 ${index + 1}")
    }

    private fun label(value: String): String {
        reads?.let { it.cells++ }
        return value
    }

    private val columns = listOf(
        DataColumn<Book>("title", "标题", width = 240.0, weight = 2.0, comparator = compareBy { it.title },
            edit = { row, name -> name.trim().takeIf { it.isNotEmpty() }?.let {
                row.copy(title = it, revision = row.revision + 1)
            } }) { label(it.title) },
        DataColumn<Book>("number", "编号", comparator = compareBy { it.number }) { label(it.number.toString()) },
        DataColumn<Book>("revision", "修订", comparator = compareBy { it.revision }) { label("v${it.revision}") },
    )
    private val table = DataModel(rows(1_000_000), columns, Book::id, rowName = Book::title)
    private val tree = DataModel(rows(100_000), columns, Book::id, parent = { book ->
        val offset = (book.number - 1) % 100
        if (offset == 0) null else "book${book.number - offset}"
    }, rowName = Book::title).apply { expandAll() }

    val current get() = if (folders) tree else table

    fun paint(ui: Ui) = with(ui) {
        val data = current
        toolbar {
            title("library", "资料库")
            spacer()
            button("show.table", "表格", selected = !folders) { folders = false }
            button("show.tree", "目录树", selected = folders) { folders = true }
        }
        column("content", gap = Space.SM, padding = Space.MD, size = Size.Grow) {
            row("actions") {
                button("first", "首行") { data.select(data.keyAt(0)) }
                button("last", "末行") { data.select(data.keyAt(data.count - 1)) }
                text("total", "共 ${data.count} 行", tone = Tone.MUTED)
            }
            val size = Size(minHeight = theme.sizes.row * 3, weight = 1.0)
            if (folders) tree("folders", "资料目录", data, size)
            else table("books", "全部资料", data, size)
            text("tip", "方向键选择 · F2 编辑标题 · 回车保存 · Esc 取消", theme.type.caption, Tone.MUTED)
        }
    }
}

private class Counts : LayoutObserver {
    var rows = 0
    var cells = 0
    var layout = 0
    var labels = 0

    override fun placed(item: Placement) {
        if (item.component == "DataCell") layout++
    }

    override fun label(item: LabelMetrics) {
        if (".cell." in item.id) labels++
    }
}

/** Drive the real window in stages. Never mutate application data inside the paint callback. */
private class DataProbe {
    private var stage = 0
    private var pending = false
    private var closed = 0

    fun frame(window: Window, ui: UiState, data: Library, counts: Counts, controls: List<ControlInfo>) {
        if (pending || stage == 5) return
        val expected = if (data.folders) 100_000 else 1_000_000
        val root = controls.single { it.role == Role.LIST }
        val rows = controls.filter { it.role == Role.ITEM }
        check(root.count == expected && rows.size in 2..16 && counts.rows == rows.size)
        val editors = controls.count { it.nativeEditor }
        check(counts.layout == counts.cells && counts.labels + editors == counts.cells && counts.cells in 3..45)
        val last = rows.last { !it.offscreen }.index
        println("MarkI ${root.id} count=$expected last=${last + 1} reads=${counts.rows} " +
            "cells=${counts.cells} layout=${counts.layout} labels=${counts.labels} editors=$editors")
        when (stage) {
            0 -> check(rows.first().index == 0)
            1, 4 -> check(last == expected - 1 && rows.single { it.selected }.index == last)
            2 -> check(window.isEditing && controls.single { it.role == Role.FIELD }.nativeEditor)
            3 -> check(data.folders && controls.any { it.name.startsWith("收起") })
        }
        pending = true
        window.after(40) {
            when (stage) {
                0, 3 -> check(ui.key(Key("end")))
                1 -> check(ui.key(Key("f2")))
                2 -> {
                    window.finishText()
                    data.folders = true
                }
                4 -> window.requestClose()
            }
            stage++
            pending = false
            window.invalidate()
        }
    }

    fun close() { closed++ }
    fun verify() {
        check(stage == 5 && closed == 1) { "Data smoke stopped at stage $stage" }
        println("MarkI data starter passed (virtual table, native field, virtual tree, close)")
    }
}
