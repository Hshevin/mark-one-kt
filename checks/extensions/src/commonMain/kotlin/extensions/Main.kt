package extensions

import io.github.hshevin.marki.*
import io.github.hshevin.marki.design.*

val formats = listOf(Choice("pdf", "PDF"), Choice("paper", "打印机未连接", false), Choice("png", "PNG 图片"))

private val filter = LocalKey<TextField>("filter")

fun main() {
    val design = DesignSystem()
    runWindow(design.options("org.example.export", "导出选项", 760, 420)) { window ->
        val quality = stateOf(75.0)
        val selection = stateOf("pdf")
        val note = stateOf("选择导出格式")
        design.content(window) {
            val query = remember(filter) { TextField("filter", "搜索文件") }
            column("page", gap = Space.LG, padding = Space.LG) {
                title("heading", "导出选项")
                inputGroup("search", onFieldKey = { field, key ->
                    if (field === query && key.name == "enter") {
                        note.value = "搜索 ${query.text}"
                        true
                    } else false
                }) { searchField(query) }
                layout("grid", Grid(180.0, theme.space.sm)) {
                    dropDown("format", "格式", formats, selection.value, "export") { selection.value = it }
                    dropDown("archive", "归档", formats, "pdf", "archive", enabled = false) {}
                    button("export", "确认格式", ButtonStyle.PRIMARY) {
                        note.value = "已选择 ${formats.single { it.id == selection.value }.label}"
                    }
                    text("hint", "缩窄窗口，观察文字重新换行和控件重新排列。")
                    text("keyboard", "按 F6 和 Tab 移动焦点，空格展开，Esc 取消。")
                }
                quality("quality", quality.value, "export", change = { quality.value = it }) {
                    note.value = "已设置导出质量 $it%"
                }
                text("status", note.value)
            }
        }
    }
}
