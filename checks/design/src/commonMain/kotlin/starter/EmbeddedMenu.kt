package starter

import io.github.hshevin.marki.*
import io.github.hshevin.marki.design.*

/**
 * One per mounted toolbar. Draw in the same surface.describe as the document.
 * Surface owns region routing. The host keeps application commands and the native context.
 */
class EmbeddedMenu(surface: Surface) : AutoCloseable {
    private val ui = UiState(surface, "tools", animate = false)
    val menuOpen: Boolean get() = ui.menuOpen

    fun paint(
        scene: Scene, slot: Rect, viewport: Rect, theme: Theme, subject: String,
        selected: Int, available: Boolean, choose: (String, Int) -> Unit,
    ) {
        scene.scope(subject) {
            ui.paintOverlay(scene, slot, viewport, theme) {
                menuButton("density", "行间距", size = Size(height = slot.h)) {
                    entries(subject, selected, available, choose)
                }
            }
        }
    }

    // SurfaceContent.context receives a surface point, independent of the toolbar's local origin.
    fun context(
        at: Pt, subject: String, selected: Int, available: Boolean, choose: (String, Int) -> Unit,
    ) = ui.showMenu("density", "行间距", Rect(at.x, at.y, 0.0, 0.0), entries(subject, selected, available, choose))

    fun more(anchor: Rect, subject: String, selected: Int, available: Boolean, choose: (String, Int) -> Unit) =
        ui.showMenu("more", "更多", anchor, listOf(MenuEntry("spacing", "行间距") {
            ui.showMenu("density", "行间距", anchor, entries(subject, selected, available, choose))
        }))

    private fun entries(subject: String, selected: Int, available: Boolean, choose: (String, Int) -> Unit) =
        listOf("紧凑", "标准", "宽松").mapIndexed { index, name ->
            MenuEntry("spacing-$index", name, checked = selected == index,
                enabled = available || index == 1) { choose(subject, index) }
        }

    fun dismiss() = ui.blur()
    override fun close() = ui.clear()
}
