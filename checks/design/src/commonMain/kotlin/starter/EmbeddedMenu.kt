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
                    listOf("紧凑", "标准", "宽松").mapIndexed { index, name ->
                        MenuEntry("spacing-$index", name, checked = selected == index,
                            enabled = available || index == 1) { choose(subject, index) }
                    }
                }
            }
        }
    }

    override fun close() = ui.clear()
}
