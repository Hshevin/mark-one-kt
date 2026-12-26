@file:OptIn(kotlinx.cinterop.ExperimentalForeignApi::class, kotlinx.cinterop.BetaInteropApi::class)

package com.rheniumnote.kit

import com.rheniumnote.core.geometry.Pt
import com.rheniumnote.core.geometry.Rect
import com.rheniumnote.core.model.Rgba
import kotlinx.cinterop.*
import platform.AppKit.*
import platform.CoreGraphics.*
import platform.Foundation.*
import platform.darwin.NSObject
import kotlin.math.round

private fun Rect.native() = NSMakeRect(x, y, w, h)
private fun Rgba.native() = NSColor.colorWithSRGBRed(r / 255.0, g / 255.0, b / 255.0, a / 255.0)

private class MacCanvas(private val context: CGContextRef) : Canvas {
    override fun save() = CGContextSaveGState(context)
    override fun restore() = CGContextRestoreGState(context)
    override fun translate(x: Double, y: Double) = CGContextTranslateCTM(context, x, y)
    override fun clip(box: Rect) = CGContextClipToRect(context, box.native())
    override fun fill(box: Rect, color: Rgba) {
        CGContextSetFillColorWithColor(context, color.native().CGColor)
        CGContextFillRect(context, box.native())
    }
    override fun circle(center: Pt, radius: Double, color: Rgba) {
        CGContextSetFillColorWithColor(context, color.native().CGColor)
        CGContextFillEllipseInRect(context, NSMakeRect(center.x - radius, center.y - radius, 2 * radius, 2 * radius))
    }
    override fun text(words: String, box: Rect, size: Double, color: Rgba, strong: Boolean, center: Boolean) {
        val font = if (strong) NSFont.boldSystemFontOfSize(size) else NSFont.systemFontOfSize(size)
        val style = NSMutableParagraphStyle().apply {
            setLineBreakMode(NSLineBreakByTruncatingTail)
            setAlignment(if (center) NSTextAlignmentCenter else NSTextAlignmentLeft)
        }
        val string = NSAttributedString.create(string = words, attributes = mapOf<Any?, Any?>(
            NSFontAttributeName to font, NSForegroundColorAttributeName to color.native(), NSParagraphStyleAttributeName to style))
        val h = string.size().useContents { height }
        string.drawInRect(NSMakeRect(box.x, round(box.centerY - h / 2), box.w, h))
    }
}

private fun NSEvent.key(): Key? {
    val name = when (keyCode.toInt()) {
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
        else -> charactersIgnoringModifiers?.lowercase() ?: return null
    }
    fun held(bit: ULong) = modifierFlags and bit != 0uL
    return Key(name, held(NSEventModifierFlagCommand), held(NSEventModifierFlagShift),
        held(NSEventModifierFlagControl), held(NSEventModifierFlagOption))
}

internal class MacSurface(var host: MacWindow?, frame: CValue<NSRect>) : NSView(frame) {
    private val owner get() = host?.owner
    init {
        addTrackingArea(NSTrackingArea(bounds, NSTrackingMouseMoved or NSTrackingMouseEnteredAndExited or
            NSTrackingActiveInKeyWindow or NSTrackingInVisibleRect, this, null))
    }
    override fun isFlipped() = true
    override fun acceptsFirstResponder() = true
    override fun viewDidChangeEffectiveAppearance() { super.viewDidChangeEffectiveAppearance(); needsDisplay = true }
    override fun viewDidChangeBackingProperties() { super.viewDidChangeBackingProperties(); needsDisplay = true }
    override fun drawRect(dirtyRect: CValue<NSRect>) {
        val context = NSGraphicsContext.currentContext?.CGContext ?: return
        val box = bounds.useContents { Rect(0.0, 0.0, size.width, size.height) }
        val theme = effectiveAppearance.bestMatchFromAppearancesWithNames(listOf(NSAppearanceNameAqua, NSAppearanceNameDarkAqua))
        owner?.paint(MacCanvas(context), box, window?.backingScaleFactor ?: 1.0, theme == NSAppearanceNameDarkAqua)
    }
    private fun point(event: NSEvent) = convertPoint(event.locationInWindow, fromView = null).useContents { Pt(x, y) }
    override fun mouseDown(event: NSEvent) { owner?.press(point(event)) }
    override fun mouseDragged(event: NSEvent) { owner?.move(point(event)) }
    override fun mouseMoved(event: NSEvent) { owner?.move(point(event)) }
    override fun mouseExited(event: NSEvent) { owner?.move(Pt(-1.0, -1.0)) }
    override fun mouseUp(event: NSEvent) { owner?.release(point(event)) }
    override fun scrollWheel(event: NSEvent) {
        owner?.scroll(point(event), Pt(-event.scrollingDeltaX, -event.scrollingDeltaY), !event.hasPreciseScrollingDeltas)
    }
    override fun keyDown(event: NSEvent) {
        if (event.key()?.let { owner?.key(it, false) } != true) super.keyDown(event)
    }
    override fun performKeyEquivalent(event: NSEvent): Boolean {
        val input = event.key()
        if (input != null && input.command && owner?.key(input, host?.editor?.hasMarkedText() == true) == true) return true
        return super.performKeyEquivalent(event)
    }
}

internal class MacWindow(val options: WindowOptions, create: (Window) -> WindowContent) :
    NSObject(), NSWindowDelegateProtocol, NSTextViewDelegateProtocol, NSApplicationDelegateProtocol {
    private val frame = NSMakeRect(0.0, 0.0, options.width.toDouble(), options.height.toDouble())
    val native = NSWindow(frame, NSWindowStyleMaskTitled or NSWindowStyleMaskClosable or
        NSWindowStyleMaskResizable or NSWindowStyleMaskMiniaturizable, NSBackingStoreBuffered, false)
    val surface = MacSurface(this, frame)
    private var input: NSScrollView? = null
    val editor get() = input?.documentView as? NSTextView
    private var token = 0
    private var running = false
    private val peer = object : WindowPeer {
        override fun redraw() { surface.needsDisplay = true }
        override fun edit(token: Int, field: TextField, box: Rect, dark: Boolean): Boolean {
            this@MacWindow.token = token
            val view = inputView(box, field.multiline).apply {
                richText = false
                allowsUndo = true
                drawsBackground = false
                font = NSFont.systemFontOfSize(14.0)
                autoresizingMask = NSViewWidthSizable
                verticallyResizable = true
                string = field.text
                setAccessibilityLabel(field.label)
                delegate = this@MacWindow
            }
            input = NSScrollView(box.native()).also {
                it.drawsBackground = false
                it.hasVerticalScroller = field.multiline
                it.autohidesScrollers = true
                it.documentView = view
                surface.addSubview(it)
            }
            place(box, dark)
            native.makeFirstResponder(view)
            view.setSelectedRange(NSMakeRange(view.string.length.toULong(), 0u))
            return true
        }
        override fun place(box: Rect, dark: Boolean) {
            input?.setFrame(box.native())
            editor?.let {
                it.appearance = NSAppearance.appearanceNamed(if (dark) NSAppearanceNameDarkAqua else NSAppearanceNameAqua)
                val ink = options.colors(dark).text.native()
                it.textColor = ink
                it.insertionPointColor = ink
            }
        }
        override fun endEdit(): String? {
            val view = editor ?: return null
            view.delegate = null
            view.unmarkText()
            val final = view.string
            native.makeFirstResponder(surface)
            input?.documentView = null
            input?.removeFromSuperview()
            input = null
            return final
        }
        override fun copy(text: String) = NSPasteboard.generalPasteboard.run {
            clearContents()
            setString(text, NSPasteboardTypeString)
        }
        override fun paste() = NSPasteboard.generalPasteboard.stringForType(NSPasteboardTypeString)
        override fun chooseFile(title: String): String? {
            val panel = NSOpenPanel.openPanel()
            panel.title = title
            panel.allowsMultipleSelection = false
            panel.canChooseDirectories = false
            return if (panel.runModal() == NSModalResponseOK) panel.URL?.path else null
        }
        override fun confirm(message: String, accept: String, cancel: String): Boolean {
            val sheet = NSAlert()
            sheet.messageText = message
            sheet.addButtonWithTitle(cancel)
            sheet.addButtonWithTitle(accept)
            return sheet.runModal() == NSAlertSecondButtonReturn
        }
        override fun requestClose() = native.performClose(null)
    }
    val owner = Window(options, peer, create)

    init {
        native.title = options.title
        native.releasedWhenClosed = false
        native.contentMinSize = NSMakeSize(options.minWidth.toDouble(), options.minHeight.toDouble())
        native.contentView = surface
        native.delegate = this
        native.initialFirstResponder = surface
        native.acceptsMouseMovedEvents = true
        native.center()
    }

    override fun textDidChange(notification: NSNotification) {
        val view = editor ?: return
        if (notification.`object` == view && !view.hasMarkedText()) owner.changed(token, view.string)
    }

    override fun textView(textView: NSTextView, doCommandBySelector: COpaquePointer?): Boolean {
        if (textView != editor || textView.hasMarkedText()) return false
        val key = when (doCommandBySelector) {
            NSSelectorFromString("cancelOperation:") -> "escape"
            NSSelectorFromString("insertNewline:") -> "enter"
            NSSelectorFromString("insertTab:"), NSSelectorFromString("insertBacktab:") -> "tab"
            else -> return false
        }
        val event = NSApplication.sharedApplication.currentEvent?.key() ?: return false
        return owner.key(event.copy(name = key), false)
    }

    override fun windowDidResignKey(notification: NSNotification) = owner.cancelPointer()
    override fun windowShouldClose(sender: NSWindow) = owner.mayClose(CloseReason.WINDOW)
    override fun windowWillClose(notification: NSNotification) {
        peer.endEdit()
        owner.closed()
        native.delegate = null
        native.initialFirstResponder = null
        native.contentView = null
        surface.host = null
        if (running) NSApplication.sharedApplication.stop(null)
    }
    override fun applicationShouldTerminate(sender: NSApplication): NSApplicationTerminateReply {
        if (owner.mayClose(CloseReason.QUIT)) native.close()
        return NSTerminateCancel
    }
    override fun applicationDidFinishLaunching(notification: NSNotification) {
        native.makeKeyAndOrderFront(null)
        NSApplication.sharedApplication.activateIgnoringOtherApps(true)
    }

    fun run() {
        running = true
        val app = NSApplication.sharedApplication
        app.delegate = this
        app.setActivationPolicy(NSApplicationActivationPolicy.NSApplicationActivationPolicyRegular)
        val menu = NSMenu("")
        fun group(title: String, vararg items: Triple<String, String, String>) {
            val child = NSMenu(title)
            for ((name, action, key) in items) child.addItem(NSMenuItem(name, NSSelectorFromString(action), key))
            menu.addItem(NSMenuItem(title, null, "").apply { submenu = child })
        }
        group(options.title, Triple("Close", "performClose:", "w"), Triple("Quit", "terminate:", "q"))
        group("Edit", Triple("Undo", "undo:", "z"), Triple("Redo", "redo:", "Z"),
            Triple("Cut", "cut:", "x"), Triple("Copy", "copy:", "c"), Triple("Paste", "paste:", "v"),
            Triple("Select All", "selectAll:", "a"))
        app.mainMenu = menu
        try { app.run() } finally { app.delegate = null; app.mainMenu = null; running = false }
    }
}

private fun inputView(box: Rect, multiline: Boolean) = NSTextView(NSMakeRect(0.0, 0.0, box.w, box.h)).apply {
    if (!multiline) {
        textContainer?.maximumNumberOfLines = 1u
        textContainer?.widthTracksTextView = false
        horizontallyResizable = true
    }
}

actual fun runWindow(options: WindowOptions, create: (Window) -> WindowContent) {
    NSApplication.sharedApplication
    MacWindow(options, create).run()
}
