@file:OptIn(kotlinx.cinterop.ExperimentalForeignApi::class)

package io.github.hshevin.marki

import io.github.hshevin.marki.system.*
import kotlinx.cinterop.*

internal class SystemDesktop(private val host: SystemWindow) : DesktopWindow {
    private val children = mutableSetOf<SystemWindow>()
    private var parent: SystemDesktop? = null

    override val frame: DesktopFrame?
        get() = memScoped {
            val out = alloc<KitDesktopFrame>()
            if (marki_desktop_frame(host.handle, out.ptr) == 0) null
            else DesktopFrame(Rect(out.x, out.y, out.width, out.height), out.units, out.visible != 0, out.order)
        }

    override fun screen(point: Pt): DesktopScreen? = memScoped {
        val out = alloc<KitDesktopFrame>()
        if (marki_desktop_screen(host.handle, point.x, point.y, out.ptr) == 0) null
        else DesktopScreen(Rect(out.x, out.y, out.width, out.height), out.units)
    }

    override fun place(at: Rect) = marki_desktop_place(host.handle, at.x, at.y, at.w, at.h) != 0
    override fun activate() = marki_desktop_activate(host.handle)

    override fun openChild(options: WindowOptions, at: Rect, create: (Window) -> WindowContent): Window? {
        val child = createSystemWindow(options, create) ?: return null
        children += child
        val desktop = checkNotNull(child.desktop)
        desktop.parent = this
        desktop.place(at)
        host.window.attachChild(child.window)
        marki_desktop_show(host.handle, child.handle, if (child.window.visible) 1 else 0, staticCFunction { owner ->
            val window = owner!!.asStableRef<Window>().get()
            (window.desktop as? SystemDesktop)?.didClose()
        })
        return child.window
    }

    private fun didClose() {
        // Mark closed immediately, but only release Kit and its callback after the native
        // destroy signal / window procedure returns. The root may leave its loop first.
        host.window.closed()
        // Parent disposal also releases a child whose deferred cleanup has not run yet.
        parent?.host?.window?.after(0) { host.dispose() }
    }

    fun dispose() {
        parent?.children?.remove(host)
        parent = null
        for (child in children.toList()) child.dispose()
        children.clear()
    }
}
