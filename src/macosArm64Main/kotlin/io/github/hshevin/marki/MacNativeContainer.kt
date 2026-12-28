@file:OptIn(kotlinx.cinterop.ExperimentalForeignApi::class, kotlinx.cinterop.BetaInteropApi::class)

package io.github.hshevin.marki

import kotlinx.cinterop.*
import platform.AppKit.*
import platform.Foundation.*

internal class MacChildPlane : NSView(NSMakeRect(0.0, 0.0, 1.0, 1.0)) {
    override fun isFlipped() = true
}

internal class MacNativeContainer(private val owner: MacView) : NativeContainer {
    private val clip = MacChildPlane()
    val content = MacChildPlane()

    init {
        clip.hidden = true
        clip.wantsLayer = true
        clip.layer?.masksToBounds = true
        clip.addSubview(content)
        owner.addSubview(clip)
        owner.childViews.add(this)
    }

    override val platform = NativeViewPlatform.APPKIT
    override val handle get() = checkNotNull(interpretCPointer<CPointed>(content.objcPtr()))
    val visible get() = !clip.hidden
    val elements get() = if (visible) content.subviews.filterIsInstance<NSView>() else emptyList()
    override val focused: Boolean get() {
        val first = owner.window?.firstResponder as? NSView ?: return false
        return visible && (first == content || first.isDescendantOf(content))
    }

    override fun place(area: Rect, visible: Rect, density: Double) {
        clip.setFrame(visible.native())
        content.setFrame(area.translate(-visible.x, -visible.y).native())
    }

    fun hit(point: CValue<NSPoint>): Any? {
        if (!visible) return null
        val windowPoint = owner.window?.convertPointFromScreen(point) ?: return null
        if (!NSPointInRect(clip.convertPoint(windowPoint, fromView = null), clip.bounds)) return null
        return elements.asReversed().firstNotNullOfOrNull { it.accessibilityHitTest(point) } ?: elements.lastOrNull()
    }

    override fun show(visible: Boolean) { clip.hidden = !visible }
    override fun returnFocus() { if (focused) owner.window?.makeFirstResponder(owner) }
    override fun close() {
        owner.childViews.remove(this)
        clip.removeFromSuperview()
    }
}
