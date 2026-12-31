package consumer

import io.github.hshevin.marki.*
import io.github.hshevin.marki.design.*

/** An existing host keeps its own painter. Only the current hit list and semantics are needed. */
internal object Layout : Canvas {
    override fun save() {}
    override fun restore() {}
    override fun translate(x: Double, y: Double) {}
    override fun clip(box: Rect) {}
    override fun fill(box: Rect, color: Rgba) {}
    override fun circle(center: Pt, radius: Double, color: Rgba) {}
    override fun text(words: String, box: Rect, size: Double, color: Rgba, strong: Boolean, center: Boolean) {}
}

internal fun checkAccessRegions(colors: SceneStyle) {
    val tabs = Controls {}
    val sidebar = Controls {}
    val merged = AccessRegions()
    val title = AccessRegion("title", tabs)
    val tools = AccessRegion("tools", sidebar, Pt(100.0, 40.0), "doc-2")
    var open = listOf(DocumentTab("doc-1", "Draft"), DocumentTab("doc-2", "Draft"))
    var selected = "doc-2"
    val ui = UiState(onRedraw = tabs::invalidateSemantics)
    fun draw(width: Double) {
        val bar = Rect(0.0, 0.0, width, 30.0)
        val scene = tabs.scene(Layout, colors, 1.0)
        tabs.describe(scene, bar) {
            ui.paintOverlay(scene, bar, bar, Theme(false)) {
                documentTabs("documents", "Documents", DocumentTabs(open, selected), size = Size.Grow,
                    onSelect = { id -> if (open.any { it.id == id }) selected = id },
                    onClose = { id -> open = open.filterNot { it.id == id } })
            }
        }
        val side = sidebar.scene(Layout, colors, 1.0)
        sidebar.describe(side, bar) { side.item("more", bar, "More tools", role = Role.BUTTON) {} }
        merged.update(listOf(title, tools))
    }
    fun node(id: String) = merged.semantics.nodes.single { it.info.id == id }
    draw(300.0)
    check(merged.semantics.nodes.isEmpty())
    merged.enableSemantics()
    draw(300.0)
    val close = node("title/documents/close.doc-1").serial
    val tab = node("title/documents/tab.doc-2")
    check(tab.info.selected && tab.parent == node("title/documents").serial)
    open = open.reversed()
    draw(300.0)
    check(node("title/documents/tab.doc-2").serial == tab.serial && node("title/documents/tab.doc-2").info.index == 0)
    draw(50.0)
    check(!merged.perform(close, Act.PRESS))
    check(merged.perform(node("title/documents/all").serial, Act.PRESS) && ui.menuOpen)
    ui.blur()
    check(node("tools/more").info.at.topLeft == tools.origin)
    draw(300.0)
    check(merged.perform(node("title/documents/close.doc-1").serial, Act.PRESS))
    draw(300.0)
    check(open.single().id == "doc-2")
    ui.clear()
    merged.clear()
}
