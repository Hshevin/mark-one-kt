@file:OptIn(kotlinx.cinterop.ExperimentalForeignApi::class, kotlinx.cinterop.BetaInteropApi::class)

package io.github.hshevin.marki

import io.github.hshevin.marki.mac.KitAccessViewProtocol
import io.github.hshevin.marki.mac.KitTabObserverProtocol
import io.github.hshevin.marki.mac.marki_mac_rectangular
import kotlinx.cinterop.*
import platform.AppKit.*
import platform.CoreGraphics.*
import platform.Foundation.*
import platform.darwin.NSObject

internal fun NSEvent.key(): Key? {
    val name = when (keyCode.toInt()) {
        49 -> "space"
        51, 117 -> "delete"
        122 -> "f1"
        120 -> "f2"
        99 -> "f3"
        97 -> "f6"
        101 -> "f9"
        103 -> "f11"
        36, 76 -> "enter"
        48 -> "tab"
        53 -> "escape"
        123 -> "left"
        124 -> "right"
        125 -> "down"
        126 -> "up"
        115 -> "home"
        119 -> "end"
        116 -> "pageUp"
        121 -> "pageDown"
        else -> when (val text = charactersIgnoringModifiers?.lowercase()) {
            null -> return null
            "=" -> "+"
            else -> text
        }
    }
    fun held(bit: ULong) = modifierFlags and bit != 0uL
    return Key(name, held(NSEventModifierFlagCommand), held(NSEventModifierFlagShift),
        held(NSEventModifierFlagControl), held(NSEventModifierFlagOption))
}

internal fun Axis.macResizeCursor(): NSCursor = when (this) {
    Axis.HORIZONTAL -> NSCursor.resizeLeftRightCursor
    Axis.VERTICAL -> NSCursor.resizeUpDownCursor
}

/** The context and its top-left logical coordinates are valid for this frame only. */
typealias MacPaint = (context: CGContextRef, bounds: Rect, density: Double) -> Unit

/** A native content view for an existing AppKit window. It never starts or stops the application. */
class MacView(frame: CValue<NSRect>, private val backing: MacBacking? = null) : NSView(frame), KitAccessViewProtocol, NSDraggingSourceProtocol {
    /** Let the activating click also reach this view. Off by default, as in NSView. */
    var acceptsFirstClick = false
    internal var host: Surface? = null
        private set
    private var paint: MacPaint? = null
    private var active: MacEditor? = null
    private var tabs: TabSelection? = null
    private var access: MacAccess? = null
    internal val editor get() = active?.view
    private var direct = backing != null
    internal val childViews = mutableListOf<MacNativeContainer>()

    internal val peer = object : SurfacePeer {
        override fun startFileDrag(paths: List<String>, image: RasterImage?, ended: (Boolean) -> Unit): Boolean {
            val event = dragEvent ?: return false
            if (dragEnded != null || window == null) return false
            val items = macDragItems(paths, image, point(event)) ?: return false
            dragEnded = ended
            beginDraggingSessionWithItems(items, event, this@MacView)
            return true
        }
        override val composing get() = editor?.hasMarkedText() == true
        override fun semanticsChanged(old: Semantics, next: Semantics) { access?.sync() }
        override fun detachSemantics() {
            access?.detach()
            access = null
        }
        override fun redraw() { needsDisplay = true }
        override fun redrawArea(area: Rect) {
            // An application-provided IOSurface can be a different allocation on every update.
            if (direct) redraw() else setNeedsDisplayInRect(area.native())
        }
        override fun edit(token: Int, field: TextField, box: Rect, style: FieldStyle): Boolean {
            val target = host ?: return false
            if (active != null || window == null) return false
            val input = MacEditor(target, token, field, box)
            active = input
            addSubview(input.container)
            input.place(box, style)
            input.focus(style.selectAll)
            access?.editor = input.element
            return true
        }
        override fun editorLabelChanged(label: String) { active?.element?.setAccessibilityLabel(label) }
        override fun place(box: Rect, style: FieldStyle) { active?.place(box, style) }
        override fun selectAllText() { active?.focus(true) }
        override fun showEditor(visible: Boolean) {
            val input = active ?: return
            val responder = window?.firstResponder
            val focused = responder != null && responder == input.view
            input.container.hidden = !visible
            if (!visible && focused) window?.makeFirstResponder(this@MacView)
            if (visible && (responder == null || responder == this@MacView)) window?.makeFirstResponder(input.target)
            access?.editor = input.element.takeIf { visible }
        }
        override fun endEdit(): String? {
            val input = active ?: return null
            active = null
            access?.editor = null
            return input.end()
        }
        override fun copy(text: String): Boolean = NSPasteboard.generalPasteboard.run {
            clearContents()
            setString(text, NSPasteboardTypeString)
        }
    }

    init {
        if (direct) wantsLayer = true
        addTrackingArea(NSTrackingArea(bounds, NSTrackingCursorUpdate or NSTrackingMouseMoved or NSTrackingMouseEnteredAndExited or
            NSTrackingActiveInKeyWindow or NSTrackingInVisibleRect, this, null))
    }

    fun attach(content: SurfaceContent, draw: MacPaint): Surface =
        Surface(peer, content).also { surface ->
            attach(surface, draw)
            surface.refreshForInput = {
                val owner = window
                if (host === surface && owner != null && owner.visible && !owner.miniaturized &&
                    !hiddenOrHasHiddenAncestor && access?.overlay == null) {
                    // Ask AppKit to borrow a new graphics context, or let the backing
                    // allocate a fresh IOSurface. Never call the last frame's closure.
                    needsDisplay = true
                    displayIfNeeded()
                    if (direct && surface.staleBindings) layer?.displayIfNeeded()
                }
            }
        }

    internal fun attach(surface: Surface, draw: MacPaint) {
        check(host == null)
        host = surface
        surface.cursor.changed = ::applyResizeCursor
        surface.nativeCallbacks = true
        surface.installFrameClock(MacFrameClock(this))
        surface.installNativeViews { MacNativeContainer(this) }
        access = MacAccess(this, surface)
        paint = draw
        needsDisplay = true
    }

    /** While a modal child is up, assistive tools must not interact with controls behind it. */
    fun accessibilityOverlay(child: NSView?) {
        host?.nativeViews?.external(child != null)
        access?.overlay = child
        if (child != null) host?.cursor?.refresh(null)
    }

    override fun isAccessibilityElement() = access != null
    override fun accessibilityRole() = NSAccessibilityGroupRole
    override fun accessibilityAttributeValue(attribute: String) = MacAccess.viewAttribute(this, attribute)
    override fun accessibilityChildren() = access?.children().orEmpty()
    override fun accessibilityVisibleChildren() = access?.children(visible = true).orEmpty()
    override fun accessibilityChildrenInNavigationOrder() = accessibilityChildren()
    override fun accessibilityFocusedUIElement() = access?.focused() ?: this
    override fun accessibilityHitTest(point: CValue<NSPoint>) = access?.hit(point) ?: this

    /** Call when showing or activating a system tab. A detached tab can have a new group. */
    fun watchTabGroup() {
        val surface = host ?: return
        val owner = window ?: return
        val group = owner.tabGroup
        if (tabs?.group == group) return
        tabs?.remove()
        tabs = group?.let { TabSelection(it, owner, surface) }
    }

    /** Disconnect the owner before its NSWindow releases the view. */
    fun detach() {
        tabs?.remove()
        tabs = null
        dragEnded = null
        host?.close()
        host = null
        paint = null
        peer.endEdit()
        layer?.contents = null
    }

    override fun isFlipped() = true
    override fun isOpaque() = backing != null
    override fun acceptsFirstMouse(event: NSEvent?) = acceptsFirstClick || super.acceptsFirstMouse(event)
    // NSWindow can move focus before mouseDown. Keep an active editor until the surface ends the edit.
    override fun acceptsFirstResponder() = active?.container?.hidden != false
    override fun viewDidChangeEffectiveAppearance() { super.viewDidChangeEffectiveAppearance(); needsDisplay = true }
    override fun viewDidChangeBackingProperties() { super.viewDidChangeBackingProperties(); needsDisplay = true }
    override fun viewDidMoveToWindow() { super.viewDidMoveToWindow(); host?.frames?.changed() }
    override fun viewDidHide() {
        super.viewDidHide()
        host?.cursor?.refresh(null)
        host?.frames?.changed()
    }
    override fun viewDidUnhide() { super.viewDidUnhide(); host?.frames?.changed() }

    private val box get() = bounds.useContents { Rect(0.0, 0.0, size.width, size.height) }
    private val density get() = window?.backingScaleFactor ?: 1.0
    override fun wantsUpdateLayer() = direct
    override fun updateLayer() {
        val draw = paint ?: return
        val target = layer ?: return
        host?.frameRecovery?.guard {
            if (backing?.render(target, box, density, draw) == false) {
                direct = false
                needsDisplay = true
            }
        }
    }

    override fun drawRect(dirtyRect: CValue<NSRect>) {
        val draw = paint ?: return
        val surface = host ?: return
        val context = NSGraphicsContext.currentContext?.CGContext ?: return
        val area = dirtyRect.useContents { Rect(origin.x, origin.y, size.width, size.height) }
        surface.frameRecovery.guard {
            CGContextSaveGState(context)
            try { surface.exposing(area, marki_mac_rectangular(this, dirtyRect) != 0) { draw(context, box, density) } }
            finally { CGContextRestoreGState(context) }
        }
    }

    private fun point(event: NSEvent) = convertPoint(event.locationInWindow, fromView = null).useContents { Pt(x, y) }
    private var installedCursor: NSCursor? = null

    private fun applyResizeCursor(axis: Axis?) {
        val previous = installedCursor
        val next = if (window?.isKeyWindow() == true && !hiddenOrHasHiddenAncestor && access?.overlay == null)
            axis?.macResizeCursor() else null
        installedCursor = next
        if (next != null) next.set()
        else if (previous != null && NSCursor.currentCursor == previous) NSCursor.arrowCursor.set()
    }

    override fun cursorUpdate(event: NSEvent) {
        val target = host
        if (target == null || access?.overlay != null) return super.cursorUpdate(event)
        val at = point(event)
        target.cursor.refresh(at)
        // AppKit can request the same cursor again after replacing it on a view boundary.
        val next = target.resizeCursor(at) ?: return super.cursorUpdate(event)
        if (installedCursor == null || NSCursor.currentCursor != installedCursor) applyResizeCursor(next)
    }

    override fun rightMouseDown(event: NSEvent) {
        if (access?.overlay != null) return
        if (host?.context(point(event)) != true) super.rightMouseDown(event)
    }
    override fun mouseDown(event: NSEvent) {
        val target = host ?: return
        val at = point(event)
        if (event.modifierFlags and NSEventModifierFlagControl != 0uL) {
            if (access?.overlay != null || target.context(at) || target.contextBlocked || host !== target) return
        }
        if (editor == null) window?.makeFirstResponder(this)
        target.press(at, event.clickCount.toInt(), event.modifierFlags and NSEventModifierFlagShift != 0uL)
    }
    private var dragEvent: NSEvent? = null
    private var dragEnded: ((Boolean) -> Unit)? = null

    override fun draggingSession(session: NSDraggingSession, sourceOperationMaskForDraggingContext: NSDraggingContext) =
        NSDragOperationCopy

    override fun draggingSession(session: NSDraggingSession, endedAtPoint: CValue<NSPoint>, operation: NSDragOperation) {
        val callback = dragEnded
        dragEnded = null
        callback?.invoke(operation == NSDragOperationCopy)
    }

    override fun mouseDragged(event: NSEvent) {
        val target = host ?: return
        if (!target.pressed) return
        dragEvent = event
        try { target.move(point(event)) } finally { dragEvent = null }
    }
    override fun mouseMoved(event: NSEvent) { host?.move(point(event)) }
    override fun mouseExited(event: NSEvent) { host?.pointerExited() }
    override fun mouseUp(event: NSEvent) { host?.release(point(event)) }
    override fun otherMouseDown(event: NSEvent) {
        if (event.buttonNumber == 2L) host?.press(point(event),
            shift = event.modifierFlags and NSEventModifierFlagShift != 0uL, middle = true)
    }
    override fun otherMouseDragged(event: NSEvent) { if (event.buttonNumber == 2L) mouseDragged(event) }
    override fun otherMouseUp(event: NSEvent) { if (event.buttonNumber == 2L) host?.release(point(event), middle = true) }
    override fun scrollWheel(event: NSEvent) {
        host?.wheel(point(event), -event.scrollingDeltaX, -event.scrollingDeltaY,
            zoom = event.modifierFlags and (NSEventModifierFlagControl or NSEventModifierFlagCommand) != 0uL,
            steps = !event.hasPreciseScrollingDeltas)
    }
    override fun magnifyWithEvent(event: NSEvent) { host?.wheel(point(event), 0.0, -250 * event.magnification, true) }

    // As the editor's parent we precede NSWindow in the responder chain.
    private fun history(redo: Boolean) {
        val responder = window?.firstResponder ?: return
        if (responder == this) host?.key(Key("z", command = true, shift = redo))
        else if (responder == editor) responder.undoManager()?.let { if (redo) it.redo() else it.undo() }
    }
    @ObjCAction fun undo(sender: NSObject?) = history(false)
    @ObjCAction fun redo(sender: NSObject?) = history(true)
    @ObjCAction fun copy(sender: NSObject?) {
        if (window?.firstResponder == this) host?.key(Key("c", command = true))
    }

    override fun keyDown(event: NSEvent) {
        if (event.key()?.let { host?.key(it, editor?.hasMarkedText() == true) } != true) super.keyDown(event)
    }
    override fun keyUp(event: NSEvent) {
        event.key()?.let { host?.keyUp(it) }
        super.keyUp(event)
    }
    override fun performKeyEquivalent(event: NSEvent): Boolean {
        val target = window?.firstResponder
        if (target == this || target != null && target == editor) {
            val input = event.key()
            if (input != null && input.command && host?.key(input, editor?.hasMarkedText() == true) == true) return true
        }
        return super.performKeyEquivalent(event)
    }
}

// A tab may be replaced while neither window is key (for example, in an inactive application).
// Observe the group directly. NSWindow.tabGroup itself does not support KVO.
private const val selectedTab = "selectedWindow"
private class TabSelection(
    val group: NSWindowTabGroup, private val window: NSWindow, private val surface: Surface,
) : NSObject(), KitTabObserverProtocol {
    private var selected = group.selectedWindow == window
    init { group.addObserver(this, selectedTab, 0u, null) }

    override fun observeValueForKeyPath(path: String?, ofObject: Any?, change: Map<Any?, *>?, context: COpaquePointer?) {
        val now = group.selectedWindow == window
        if (selected == now) return
        selected = now
        if (!now) {
            surface.blur()
            surface.finishText()
        }
    }

    fun remove() = group.removeObserver(this, selectedTab)
}
