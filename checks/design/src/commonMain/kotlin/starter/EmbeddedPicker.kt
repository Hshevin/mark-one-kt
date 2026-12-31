package starter

import io.github.hshevin.marki.*
import io.github.hshevin.marki.design.*

/**
 * One overlay in a host which owns drawing, pointer capture and text input.
 * openEditor selects the initial text. Forward confirmed changes to changed(), and end
 * composition before sending Enter/Esc. endEditor detaches only this overlay's editor.
 */
class EmbeddedPicker(
    val picker: ColorPickerState,
    private val repaint: () -> Unit,
    private val openEditor: (ColorInput, Rect, String) -> Unit,
    private val endEditor: () -> Unit,
) {
    private val controls = Controls(repaint)
    val accessibility: AccessibilitySource get() = controls
    private var editing: ColorInput? = null

    fun draw(canvas: Canvas, colors: SceneStyle, density: Double, bounds: Rect, panel: Rect) {
        val scene = controls.scene(canvas, colors, density)
        controls.describe(scene, bounds) {
            scene.colorPicker("ink", panel, picker) { input, rect ->
                editing = input
                openEditor(input, rect, picker.text(input))
            }
        }
    }

    fun changed(input: ColorInput, text: String) {
        if (editing != input) return
        picker.edit(input, text)
        repaint()
    }

    private fun finish() {
        if (editing == null) return
        endEditor()
        editing = null
    }

    // Capture only an accepted press. Keep forwarding motion and release outside the panel.
    fun down(point: Pt): Boolean {
        if (controls.hits.hitAt(point) == null) return false
        finish()
        return controls.press(point)
    }

    fun move(point: Pt) = controls.move(point)
    fun up(point: Pt) = controls.release(point)
    fun lostCapture() = controls.cancel()

    fun key(event: Key, composing: Boolean): Boolean {
        if (composing) return false
        if (controls.pressed) {
            if (event.name == "escape") controls.cancel()
            return event.name == "escape" || event.name == "enter"
        }
        if (event.name != "escape" && event.name != "enter" ||
            event.command || event.alt || event.control || event.shift) return false
        finish()
        return picker.key(event).also { if (it) repaint() }
    }

    fun unmount() {
        controls.clear()
        finish()
    }
}
