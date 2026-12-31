package consumer

import io.github.hshevin.marki.*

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
    var open = listOf(TabItem("doc-1", "Draft"), TabItem("doc-2", "Draft"))
    var selected = "doc-2"
    var listed = false
    fun draw(width: Double) {
        val bar = Rect(0.0, 0.0, width, 30.0)
        val strip = TabStrip(bar, open, selected)
        val scene = tabs.scene(Layout, colors, 1.0)
        tabs.describe(scene, bar) {
            scene.describe(ControlInfo("documents", bar, "Documents", Role.LIST))
            for (slot in strip.visible) {
                val item = slot.item
                scene.item("tab/${item.id}", slot.bounds, item.title, slot.selected, parent = "documents",
                    index = open.indexOf(item), count = open.size, subject = item.id) {
                    if (open.any { it.id == item.id }) selected = item.id
                }
                slot.close?.let { box ->
                    scene.item("close/${item.id}", box, "Close ${item.title}", role = Role.BUTTON, subject = item.id) {
                        open = open.filterNot { it.id == item.id }
                    }
                }
            }
            strip.overflow?.let { scene.item("more", it, "All documents", role = Role.BUTTON) { listed = true } }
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
    val close = node("title/close/doc-1").serial
    val tab = node("title/tab/doc-2")
    check(tab.info.selected && tab.parent == node("title/documents").serial)
    open = open.reversed()
    draw(300.0)
    check(node("title/tab/doc-2").serial == tab.serial && node("title/tab/doc-2").info.index == 0)
    draw(50.0)
    check(!merged.perform(close, Act.PRESS))
    check(merged.perform(node("title/more").serial, Act.PRESS) && listed)
    check(node("tools/more").info.at.topLeft == tools.origin)
    draw(300.0)
    check(merged.perform(node("title/close/doc-1").serial, Act.PRESS))
    draw(300.0)
    check(open.single().id == "doc-2")
    merged.clear()
}
