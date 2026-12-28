package performance

import io.github.hshevin.marki.*
import io.github.hshevin.marki.design.*

internal enum class Page(val rows: Int, val component: String) {
    FORM(128, "TextField"), ROWS(256, "Row"), TEXT(16, "Text"),
}

internal data class View(
    val width: Int = 512, val height: Int = 320, val scale: Double = 1.0,
    val dark: Boolean = false, val density: Density = Density.COMFORTABLE,
    val body: TextStyle = Typography().body, val edited: Boolean = false,
) {
    val bounds = Rect(0.0, 0.0, width.toDouble(), height.toDouble())
    val theme = Theme(dark, type = Typography(body = body)).withDensity(density)
}

// Reuse the same client, surface and field models while changing layout and text inputs.
internal fun views(page: Page): List<Pair<String, View>> {
    val initial = View()
    val narrow = initial.copy(width = 312)
    val dark = narrow.copy(dark = true)
    val compact = dark.copy(density = Density.COMPACT)
    val body = compact.theme.type.body
    val large = compact.copy(body = body.copy(size = body.size + 4.0, lineHeight = body.lineHeight + 4.0))
    val bold = large.copy(body = large.body.copy(weight = Weight.BOLD))
    val scaled = bold.copy(scale = 1.25)
    return buildList {
        add("first" to initial)
        add("repeat" to initial)
        if (page != Page.TEXT) {
            add("middle" to initial)
            add("wheel" to initial)
            add("end" to initial)
            add("home" to initial)
            add("tall" to initial.copy(height = 640))
        }
        add("narrow" to narrow)
        add("dark" to dark)
        add("compact" to compact)
        add("large" to large)
        add("bold" to bold)
        add("scaled" to scaled)
        if (page == Page.TEXT) {
            add("edited" to scaled.copy(edited = true))
            add("undo" to scaled)
        }
        add("restore" to initial)
    }
}

private const val NOTE = "离线时保留最近的修订，重新连接后自动合并。Keep a local copy for offline work."
private const val MIXED = "Café · e\u0301 / かな / 中文 👩‍💻 — Save the local revision before switching devices."

internal class Content(val page: Page) {
    private val fields = if (page == Page.FORM) List(page.rows) { i ->
        TextField("folder-$i", "同步目录 $i", "Project $i")
    } else emptyList()

    fun draw(ui: Ui, view: View) = with(ui) {
        when (page) {
            Page.FORM -> form("folders", "同步设置", onSubmit = {}) {
                fields.forEachIndexed { index, editor ->
                    field(editor, hint = if (index % 3 == 0) NOTE else null)
                }
            }
            Page.ROWS -> column("revisions", gap = Space.SM, padding = Space.MD) {
                repeat(page.rows) { i ->
                    row("revision-$i") {
                        column("details-$i", gap = Space.XS, size = Size.Grow) {
                            text("name-$i", "修订记录 $i", style = theme.type.heading)
                            if (i % 3 != 1) text("note-$i", if (i % 3 == 0) NOTE else "已同步")
                        }
                        button("edit-$i", "编辑", subject = "revision-$i") {}
                    }
                }
            }
            Page.TEXT -> column("paragraphs", gap = Space.SM, padding = Space.MD) {
                repeat(page.rows) { i ->
                    val words = when {
                        view.edited && i == 0 -> "本地版本已更新。$MIXED"
                        i % 2 == 0 -> MIXED
                        else -> NOTE
                    }
                    text("paragraph-$i", words)
                }
            }
        }
    }
}
