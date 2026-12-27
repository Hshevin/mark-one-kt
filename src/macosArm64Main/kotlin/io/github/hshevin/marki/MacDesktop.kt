@file:OptIn(kotlinx.cinterop.ExperimentalForeignApi::class, kotlinx.cinterop.BetaInteropApi::class)

package io.github.hshevin.marki

import kotlinx.cinterop.*
import platform.AppKit.*
import platform.Foundation.*

/** Keep delegates alive until windowWillClose. Only the root MacWindow runs NSApplication. */
internal class MacDesktop(private val host: MacWindow) : DesktopWindow {
    private val children = mutableSetOf<MacWindow>()
    private var parent: MacDesktop? = null
    private val native get() = host.native
    private val screens get() = NSScreen.screens.mapNotNull { it as? NSScreen }
    private val top get() = screens.firstOrNull()?.frame?.useContents { origin.y + size.height } ?: 0.0

    private fun CValue<NSRect>.desktop(): Rect {
        val y = top
        return useContents { Rect(origin.x, y - origin.y - size.height, size.width, size.height) }
    }

    override val frame: DesktopFrame
        get() {
            val bounds = native.contentRectForFrameRect(native.frame).desktop()
            val index = NSApplication.sharedApplication.orderedWindows.indexOf(native)
            return DesktopFrame(bounds, 1.0, native.visible && !native.miniaturized, if (index < 0) Int.MAX_VALUE else index)
        }

    override fun screen(point: Pt): DesktopScreen? = screens.minByOrNull { it.frame.desktop().distanceTo(point) }
        ?.visibleFrame?.desktop()?.let { DesktopScreen(it, 1.0) }

    override fun place(at: Rect): Boolean {
        val screen = screen(at.topLeft) ?: return false
        val client = NSMakeRect(at.x, top - at.y - at.h, at.w, at.h)
        val frame = screen.fit(native.frameRectForContentRect(client).desktop())
        native.setFrame(NSMakeRect(frame.x, top - frame.y - frame.h, frame.w, frame.h), display = true)
        return true
    }

    override fun activate() {
        if (native.miniaturized) native.deminiaturize(null)
        native.makeKeyAndOrderFront(null)
    }

    override fun openChild(options: WindowOptions, at: Rect, create: (Window) -> WindowContent): Window {
        val child = MacWindow(options, create)
        children += child
        child.desktop.parent = this
        child.native.tabbingMode = NSWindowTabbingMode.NSWindowTabbingModeDisallowed
        child.native.alphaValue = native.alphaValue
        child.native.ignoresMouseEvents = native.ignoresMouseEvents
        child.desktop.place(at)
        child.desktop.activate()
        return child.owner
    }

    fun didClose() {
        parent?.children?.remove(host)
        parent = null
        for (child in children.toList()) child.native.close()
        children.clear()
    }
}
