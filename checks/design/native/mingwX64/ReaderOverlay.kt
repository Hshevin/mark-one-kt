@file:OptIn(kotlinx.cinterop.ExperimentalForeignApi::class)

package example

import io.github.hshevin.marki.*
import io.github.hshevin.marki.design.*
import platform.windows.*

/** One window-sized overlay surface above the reader's independently painted document. */
internal class ReaderOverlay(private val view: WinView) : AutoCloseable {
    private val ui = UiState(view.surface, "reader-overlay", animate = false)
    private val note = TextField("note", "批注内容")
    private var anchor: Rect? = null

    fun context(point: Pt): Boolean {
        val at = Rect(point.x, point.y, 0.0, 0.0)
        return ui.showMenu("selection", "选区", at, listOf(MenuEntry("note", "添加批注") { anchor = at }))
    }

    // Give this rectangle to the underlying WinView.paint before drawing the overlay.
    fun cover(viewport: Rect): Rect? = if (anchor != null) viewport else ui.menuBounds(viewport)

    fun paint(scene: Scene, viewport: Rect, theme: Theme) {
        val at = anchor
        ui.paintOverlay(scene, viewport, viewport, theme) {
            anchoredPopup("writer", at != null, "批注", at?.translate(-viewport.x, -viewport.y) ?: viewport,
                initialFocus = note, onDismiss = { anchor = null }) { textField(note) }
        }
    }

    // WM_GETOBJECT and the edit notifications belong to the topmost WinView.
    fun message(msg: Int, w: WPARAM, l: LPARAM): LRESULT? = view.message(msg, w, l)
    override fun close() = ui.clear()
}
