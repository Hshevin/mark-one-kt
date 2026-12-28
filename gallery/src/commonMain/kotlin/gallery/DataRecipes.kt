package gallery

import io.github.hshevin.marki.*
import io.github.hshevin.marki.design.*

internal const val TABLE_ROWS = 100_000
internal const val TREE_ROWS = 101_100

/** A folder contains ten collections, each with a hundred documents. No per-frame flattening. */
internal class DataExample(val tree: Boolean, private val long: Boolean, start: Int?) {
    data class Document(val key: String, val parent: String?, val name: String, val owner: String, val revision: Int)
    class Reads { var rows = 0; var cells = 0 }
    var reads: Reads? = null
    private val titles = listOf("调研记录", "需求清单", "界面规范", "发布计划", "周会纪要", "验收报告", "用户访谈")
    private val owners = listOf("顾青", "林小满", "Ada Chen", "韩雪", "贺川")
    private val states = listOf("已归档", "待复核", "编写中")
    private val count = if (tree) TREE_ROWS else TABLE_ROWS
    private val rows = IndexedRows(count, { key ->
        key.removePrefix("r").toIntOrNull()?.takeIf { it in 1..count && key == "r$it" }?.minus(1) ?: -1
    }) { i ->
        reads?.let { it.rows++ }
        val folder = i / 1011
        val slot = i % 1011
        val group = (slot - 1).coerceAtLeast(0) / 101
        val file = (slot - 1) % 101
        val root = tree && slot == 0
        val section = tree && file == 0
        val number = if (tree) folder * 1000 + group * 100 + file else i + 1
        val parent = when {
            !tree || root -> null
            section -> "r${folder * 1011 + 1}"
            else -> "r${folder * 1011 + 2 + group * 101}"
        }
        val name = when {
            root -> "项目 ${(folder + 1).toString().padStart(3, '0')}"
            section -> "资料夹 ${(group + 1).toString().padStart(2, '0')}"
            else -> "${titles[(number - 1) % titles.size]} ${number.toString().padStart(6, '0')}"
        }
        val suffix = if (long && i < 10) " · 需要复核的跨团队工作记录".repeat(5) else ""
        Document("r${i + 1}", parent, name + suffix, owners[i % owners.size], 1 + i * 17 % 43)
    }
    private fun cell(text: String): String {
        reads?.let { it.cells++ }
        return text
    }
    private val columns = listOf(
        DataColumn<Document>("name", "名称", width = if (tree) 246.0 else 198.0, weight = 3.0,
            comparator = compareBy { it.name }, edit = { row, text ->
                text.trim().takeIf { it.isNotEmpty() }?.let { row.copy(name = it, revision = row.revision + 1) }
            }) { cell(it.name) },
        DataColumn<Document>("owner", "负责人", width = 118.0, comparator = compareBy { it.owner }) { cell(it.owner) },
        DataColumn<Document>("status", "状态", width = 110.0,
            comparator = compareBy { it.revision % states.size }) { cell(states[it.revision % states.size]) },
        DataColumn<Document>("rev", "修订", width = 92.0, comparator = compareBy { it.revision }) {
            cell("v${it.revision}")
        },
    )
    var notice = "按回车保存，Esc 取消"
    val model = DataModel(rows, columns, Document::key, if (tree) Document::parent else null,
        rowName = Document::name, onEdit = { notice = "已保存 ${it.name}" })
    val query = TextField(if (tree) "tree.search" else "table.search", "搜索名称或负责人") { value ->
        val term = value.trim()
        if (term.isEmpty()) model.filter(null)
        else model.filter { it.name.contains(term, ignoreCase = true) || it.owner.contains(term, ignoreCase = true) }
    }

    init {
        if (tree) model.expandAll()
        val row = start ?: 1
        require(row in 1..model.count) { "Row must be in 1..${model.count}" }
        model.select(model.keyAt(row - 1))
    }

    fun revise(key: String?) {
        if (key == null || key != model.selectedKey || model.indexOf(key) < 0) return
        val current = model.row(key) ?: return
        val next = current.copy(revision = current.revision + 1)
        if (model.update(next)) notice = "已更新 ${next.name} · v${next.revision}"
    }

    fun jump(first: Boolean) {
        if (model.count > 0) model.select(model.keyAt(if (first) 0 else model.count - 1), "name")
    }
}

internal fun Ui.exampleTable(model: GalleryModel) = dataExample(model.tableData)
internal fun Ui.exampleTree(model: GalleryModel) = dataExample(model.treeData)

private fun Ui.dataExample(sample: DataExample) {
    val model = sample.model
    val key = model.selectedKey
    row("data.tools") {
        searchField(sample.query)
        if (sample.tree) {
            menuButton("data.branches", "层级") {
                listOf(
                    MenuEntry("data.expand", "全部展开") { model.expandAll() },
                    MenuEntry("data.collapse", "全部收起") { model.expandAll(false) },
                )
            }
        }
        button("data.refresh", "更新修订", icon = Icon.REFRESH, enabled = model.selectedIndex >= 0, subject = key) {
            sample.revise(key)
        }
        spacer()
        button("data.first", "首行", enabled = model.count > 0) { sample.jump(true) }
        button("data.last", "末行", enabled = model.count > 0) { sample.jump(false) }
    }
    val size = Size(minHeight = theme.sizes.control + theme.sizes.row * 2, weight = 1.0)
    if (sample.tree) tree("archive", "项目档案", model, size, emptyText = "没有匹配的档案")
    else table("documents", "文档记录", model, size, emptyText = "没有匹配的文档")
    val position = model.selectedIndex.takeIf { it >= 0 }?.let { "选中第 ${it + 1} 行" } ?: "未选中"
    text("data.count", "${model.count} 行 / 共 ${model.totalCount} 项 · $position", theme.type.caption, Tone.MUTED)
    text("data.notice", sample.notice, theme.type.caption, Tone.MUTED, Overflow.ELLIPSIS)
}
