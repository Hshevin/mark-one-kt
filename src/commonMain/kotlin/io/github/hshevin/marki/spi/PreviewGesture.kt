package io.github.hshevin.marki.spi

import io.github.hshevin.marki.*

/** A preview can have a second, immediate action on native double-click. Both
 * operations travel together through transformed hits in the registry. */
internal class PreviewFinish(val doubleClick: () -> Unit, private val finish: () -> Unit) : () -> Unit {
    override fun invoke() = finish()
}

@FrameworkApi
fun Scene.previewGesture(
    id: String, area: Rect, name: String, cancel: () -> Unit, finish: () -> Unit,
    resizeAxis: Axis? = null, doubleClick: (() -> Unit)? = null, move: (Pt) -> Unit,
) {
    val action = if (doubleClick == null) finish else PreviewFinish(doubleClick, finish)
    controls.previewDrag(id, area, name, cancel, action, resizeAxis, move)
}
