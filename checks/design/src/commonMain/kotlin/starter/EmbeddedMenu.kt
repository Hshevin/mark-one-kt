package starter

import io.github.hshevin.marki.*
import io.github.hshevin.marki.design.*

/**
 * One per mounted toolbar. The host draws the document first and calls paint last
 * from the same surface.describe block. Neither the scene nor a context is stored.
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
                    listOf("紧凑", "标准", "宽松").mapIndexed { index, name ->
                        MenuEntry("spacing-$index", name, checked = selected == index,
                            enabled = available || index == 1) { choose(subject, index) }
                    }
                }
            }
        }
    }

    // Forward the host's unclaimed keys. A modified shortcut dismisses the popup
    // before returning false so the application can continue handling it.
    fun key(event: Key): Boolean = ui.key(event)
    fun wheel(at: Pt, dx: Double, dy: Double, zoom: Boolean): Boolean {
        if (!menuOpen) return false
        ui.wheel(at, dx, dy, zoom)
        return true
    }
    fun blur() = ui.blur()
    override fun close() = ui.clear()
}
