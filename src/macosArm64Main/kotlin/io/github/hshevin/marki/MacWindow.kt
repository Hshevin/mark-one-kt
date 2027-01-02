@file:OptIn(kotlinx.cinterop.ExperimentalForeignApi::class, kotlinx.cinterop.BetaInteropApi::class)

package io.github.hshevin.marki

import kotlinx.cinterop.*
import platform.AppKit.*
import platform.CoreGraphics.*
import platform.Foundation.*
import platform.darwin.NSObject
import kotlin.math.round
import kotlin.native.concurrent.ThreadLocal

internal fun Rect.native() = NSMakeRect(x, y, w, h)
internal fun Rgba.native() = NSColor.colorWithSRGBRed(r / 255.0, g / 255.0, b / 255.0, a / 255.0)

// Keep the exact system faces alive across offscreen autorelease pools. Repeatedly releasing
// the last reference can give a subsequent lookup a default font at a different point size.
@ThreadLocal
private object MacFonts {
    private class Entry(val size: Double, val font: NSFont)

    private class Face(val create: (Double) -> NSFont) {
        private val fonts = ArrayList<Entry>(8)
        private var revision: Any? = null

        fun get(size: Double): NSFont {
            val current = MacTextMeasurement.currentRevision
            if (revision !== current) {
                fonts.clear()
                revision = current
            }
            for (i in fonts.indices) {
                val cached = fonts[i]
                if (cached.size != size) continue
                if (i > 0) {
                    fonts[i] = fonts[0]
                    fonts[0] = cached
                }
                return cached.font
            }
            val requested = create(size)
            if (size <= 0.0 || !size.isFinite()) return requested
            val font = if (requested.pointSize == size) requested else {
                // Derive the requested size from this same system face. Never cache a failed lookup.
                val base = fonts.firstOrNull()?.font ?: create(NSFont.systemFontSize)
                NSFont.fontWithDescriptor(base.fontDescriptor, size) ?: return requested
            }
            if (font.pointSize != size) return font
            if (fonts.size == 8) fonts.removeAt(7)
            fonts.add(0, Entry(size, font))
            return font
        }
    }

    private val regular = Face { NSFont.systemFontOfSize(it) }
    private val bold = Face { NSFont.boldSystemFontOfSize(it) }
    private val mono = Face { NSFont.monospacedSystemFontOfSize(it, NSFontWeightRegular) }
    private val monoBold = Face { NSFont.monospacedSystemFontOfSize(it, NSFontWeightBold) }
    private fun slanted(base: Face) = Face {
        NSFontManager.sharedFontManager.convertFont(base.get(it), toHaveTrait = NSItalicFontMask)
    }
    private val italic = slanted(regular)
    private val boldItalic = slanted(bold)
    private val monoItalic = slanted(mono)
    private val monoBoldItalic = slanted(monoBold)

    fun label(size: Double, strong: Boolean, italic: Boolean = false) = when {
        italic -> if (strong) boldItalic else this.italic
        else -> if (strong) bold else regular
    }.get(size)
    fun fixed(size: Double, strong: Boolean = false, italic: Boolean = false) = when {
        italic -> if (strong) monoBoldItalic else monoItalic
        else -> if (strong) monoBold else mono
    }.get(size)
}

private object MacLayout : Canvas by LayoutCanvas, TextMeasurementCanvas by MacTextMeasurement {
    override fun labelWidth(words: String, size: Double, strong: Boolean, italic: Boolean) =
        width(words, MacFonts.label(size, strong, italic))
    override fun fixedWidth(words: String, size: Double, strong: Boolean, italic: Boolean) =
        width(words, MacFonts.fixed(size, strong, italic))
    override fun labelWidth(words: String, size: Double, strong: Boolean) = width(words, MacFonts.label(size, strong))
    override fun fixedWidth(words: String, size: Double) = width(words, MacFonts.fixed(size))
    private fun width(words: String, font: NSFont): Double =
        NSAttributedString.create(string = words, attributes = mapOf<Any?, Any?>(NSFontAttributeName to font))
            .size().useContents { width }
}

/** Borrow this frame's top-left logical context. AppKit text also uses the current NSGraphicsContext.
 * The caller owns both contexts and must keep them current for the duration of the draw. */
@ExperimentalForeignApi
fun macCanvas(context: CGContextRef): Canvas = MacCanvas(context)

internal class MacCanvas(private val context: CGContextRef) :
    Canvas by MacLayout, TextMeasurementCanvas by MacLayout, DrawingCanvas, VectorPath.Sink {
    override fun concat(transform: Affine) = with(transform) {
        CGContextConcatCTM(context, CGAffineTransformMake(a, b, c, d, tx, ty))
    }

    // Quartz does not include the current path in save/restore. An embedding host may be
    // partway through its own path when it asks MarkI to draw.
    private inline fun isolatedPath(clip: Boolean = false, draw: () -> Unit) {
        val pending = if (CGContextIsPathEmpty(context)) null else CGContextCopyPath(context)
        if (!clip) save()
        try {
            CGContextBeginPath(context)
            draw()
        } finally {
            if (!clip) restore()
            if (pending != null) {
                CGContextBeginPath(context)
                CGContextAddPath(context, pending)
                CGPathRelease(pending)
            }
        }
    }

    override fun drawImage(image: RasterImage, region: ImageRegion) = isolatedPath {
        context.image(image, region)
    }

    override fun moveTo(point: Pt) = CGContextMoveToPoint(context, point.x, point.y)
    override fun lineTo(point: Pt) = CGContextAddLineToPoint(context, point.x, point.y)
    override fun cubicTo(first: Pt, second: Pt, end: Pt) =
        CGContextAddCurveToPoint(context, first.x, first.y, second.x, second.y, end.x, end.y)
    override fun close() = CGContextClosePath(context)

    override fun clipPath(path: VectorPath) = isolatedPath(clip = true) {
        path.replay(this)
        if (path.fillRule == FillRule.EVEN_ODD) CGContextEOClip(context) else CGContextClip(context)
    }

    override fun fillGradient(box: Rect, gradient: Gradient) = isolatedPath {
        clip(box)
        context.gradient(gradient)
    }

    override fun fillPath(path: VectorPath, color: Rgba) = isolatedPath {
        path.replay(this)
        CGContextSetFillColorWithColor(context, color.native().CGColor)
        if (path.fillRule == FillRule.EVEN_ODD) CGContextEOFillPath(context) else CGContextFillPath(context)
    }

    override fun strokePath(path: VectorPath, color: Rgba, width: Double) = isolatedPath {
        path.replay(this)
        CGContextSetLineJoin(context, CGLineJoin.kCGLineJoinRound)
        CGContextSetLineCap(context, CGLineCap.kCGLineCapRound)
        CGContextSetLineWidth(context, width)
        CGContextSetStrokeColorWithColor(context, color.native().CGColor)
        CGContextStrokePath(context)
    }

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
    override fun curve(from: Pt, c1: Pt, c2: Pt, to: Pt, width: Double, color: Rgba) = isolatedPath {
        CGContextMoveToPoint(context, from.x, from.y)
        CGContextAddCurveToPoint(context, c1.x, c1.y, c2.x, c2.y, to.x, to.y)
        CGContextSetLineCap(context, CGLineCap.kCGLineCapRound)
        CGContextSetLineWidth(context, width)
        CGContextSetStrokeColorWithColor(context, color.native().CGColor)
        CGContextStrokePath(context)
    }
    override fun text(words: String, box: Rect, size: Double, color: Rgba, strong: Boolean, center: Boolean, italic: Boolean) =
        glyphs(words, box, color, center, MacFonts.label(size, strong, italic))
    override fun fixed(words: String, box: Rect, size: Double, color: Rgba, center: Boolean, strong: Boolean, italic: Boolean) =
        glyphs(words, box, color, center, MacFonts.fixed(size, strong, italic))
    override fun text(words: String, box: Rect, size: Double, color: Rgba, strong: Boolean, center: Boolean) =
        glyphs(words, box, color, center, MacFonts.label(size, strong))

    override fun fixed(words: String, box: Rect, size: Double, color: Rgba, center: Boolean) =
        glyphs(words, box, color, center, MacFonts.fixed(size))

    private fun glyphs(words: String, box: Rect, color: Rgba, center: Boolean, font: NSFont) {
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

internal class MacWindow(val options: WindowOptions, create: (Window) -> WindowContent) :
    NSObject(), NSWindowDelegateProtocol, NSApplicationDelegateProtocol, NSDraggingDestinationProtocol {
    private val frame = NSMakeRect(0.0, 0.0, options.width.toDouble(), options.height.toDouble())
    val native = NSWindow(frame, NSWindowStyleMaskTitled or NSWindowStyleMaskClosable or
        NSWindowStyleMaskResizable or NSWindowStyleMaskMiniaturizable, NSBackingStoreBuffered, false)
    val surface = MacView(frame)
    val editor get() = surface.editor
    private var running = false
    private var launched = false
    private var openAtLaunch = false
    internal val desktop = MacDesktop(this)
    private val peer = object : WindowPeer, MacDialogPeer, SurfacePeer by surface.peer {
        override val dialogOwner get() = native
        override val nativeCallbacks get() = true
        override val desktop get() = this@MacWindow.desktop
        override val layoutCanvas: Canvas get() = MacLayout
        override fun paste() = NSPasteboard.generalPasteboard.stringForType(NSPasteboardTypeString)
        override fun updateTitle(title: String) { native.title = title }
        override fun chooseFile(title: String) = choose(title, false)?.singleOrNull()
        override fun chooseFiles(title: String) = choose(title, false, multiple = true)
        override fun chooseDirectory(title: String) = choose(title, true)?.singleOrNull()
        private fun choose(title: String, directory: Boolean, multiple: Boolean = false): List<String>? {
            val panel = NSOpenPanel.openPanel()
            panel.title = title
            panel.allowsMultipleSelection = multiple
            panel.canChooseDirectories = directory
            panel.canChooseFiles = !directory
            if (panel.runModal() != NSModalResponseOK) return null
            return panel.URLs.map { (it as? NSURL)?.path ?: return null }.ifEmpty { null }
        }
        override fun confirm(message: String, accept: String, cancel: String): Boolean {
            val sheet = NSAlert()
            sheet.messageText = message
            sheet.addButtonWithTitle(cancel)
            sheet.addButtonWithTitle(accept)
            return sheet.runModal() == NSAlertSecondButtonReturn
        }
        override fun requestClose() = closeIfAllowed(CloseReason.WINDOW)
        override fun requestQuit() = closeIfAllowed(CloseReason.QUIT)
        private var boundFiles = false
        override fun bindFiles() {
            if (boundFiles) return
            native.registerForDraggedTypes(listOf(NSPasteboardTypeFileURL))
            boundFiles = true
        }
        override fun hide() {
            endDrop()
            native.orderOut(null)
        }
        override fun restore(activate: Boolean) {
            val restoring = !native.visible || native.miniaturized
            if (restoring) {
                surface.needsDisplay = true
                surface.displayIfNeeded()
                surface.layer?.displayIfNeeded()
                if (native.miniaturized) native.deminiaturize(null)
                if (!activate) native.orderFront(null)
            }
            if (activate) {
                native.makeKeyAndOrderFront(null)
                NSApplication.sharedApplication.activateIgnoringOtherApps(true)
            }
            // AppKit can report occlusion before ordering the window has finished.
            if (restoring) owner.after(0) { owner.surface.frames.resumeIfNeeded() }
        }
    }
    val owner: Window = Window(options, peer, create)

    init {
        surface.attach(owner.surface) { context, box, density ->
            val theme = surface.effectiveAppearance.bestMatchFromAppearancesWithNames(
                listOf(NSAppearanceNameAqua, NSAppearanceNameDarkAqua))
            owner.paint(MacCanvas(context), box, density, theme == NSAppearanceNameDarkAqua)
        }
        native.title = options.title
        native.releasedWhenClosed = false
        native.contentMinSize = NSMakeSize(options.minWidth.toDouble(), options.minHeight.toDouble())
        native.contentView = surface
        native.delegate = this
        if (owner.acceptsFiles) peer.bindFiles()
        native.initialFirstResponder = surface
        native.acceptsMouseMovedEvents = true
        native.center()
    }

    override fun windowDidResignKey(notification: NSNotification) = owner.surface.blur()
    override fun windowShouldClose(sender: NSWindow) = owner.mayClose(CloseReason.WINDOW)
    override fun windowWillClose(notification: NSNotification) {
        endDrop()
        native.unregisterDraggedTypes()
        owner.closed()
        desktop.didClose()
        surface.detach()
        native.delegate = null
        native.initialFirstResponder = null
        native.contentView = null
        stopRunning()
    }

    private fun stopRunning() {
        if (!running) return
        val app = NSApplication.sharedApplication
        app.stop(null)
        // A timer or the system Quit request can close the last window while -run is
        // blocked in nextEventMatchingMask. Let it observe stop without another click.
        NSEvent.otherEventWithType(NSEventTypeApplicationDefined, NSMakePoint(0.0, 0.0),
            0u, 0.0, 0, null, 0, 0, 0)?.let { app.postEvent(it, atStart = false) }
        // Inside a system panel, stop ends only that nested loop. Ask again until -run returns.
        MainLoop.after(50, ::stopRunning)
    }

    private fun closeIfAllowed(reason: CloseReason) {
        if (owner.mayClose(reason)) native.close()
    }

    override fun applicationShouldHandleReopen(sender: NSApplication, hasVisibleWindows: Boolean): Boolean {
        if (!hasVisibleWindows) owner.activate()
        return true
    }

    override fun applicationShouldTerminate(sender: NSApplication): NSApplicationTerminateReply {
        closeIfAllowed(CloseReason.QUIT)
        return NSTerminateCancel
    }

    // The delegate is installed before NSApplication.run. Finder can send the initial batch
    // between willFinishLaunching and didFinishLaunching, before the content view has drawn.
    override fun application(application: NSApplication, openURLs: List<*>) {
        if (!owner.acceptsFiles) return
        val paths = openURLs.mapNotNull { (it as? NSURL)?.localFile() }
        if (owner.receiveFiles(paths) && owner.acceptsFiles) {
            if (launched) owner.activate() else openAtLaunch = true
        }
    }

    private fun NSURL.localFile(): String? {
        if (!isFileURL() || !host.isNullOrEmpty() && !host.equals("localhost", ignoreCase = true)) return null
        return filePathURL?.path?.takeIf { it.startsWith("/") && !it.startsWith("//") && '\u0000' !in it }
    }

    private fun localFiles(board: NSPasteboard) = board.pasteboardItems.orEmpty().mapNotNull { item ->
        val value = (item as? NSPasteboardItem)?.stringForType(NSPasteboardTypeFileURL) ?: return@mapNotNull null
        NSURL.URLWithString(value)?.localFile()
    }

    private var batch: List<String> = emptyList()
    private var sequence: Long? = null
    private fun endDrop() {
        batch = emptyList()
        sequence = null
        owner.surface.files.exit()
    }

    private fun location(sender: NSDraggingInfoProtocol) =
        surface.convertPoint(sender.draggingLocation, fromView = null).useContents { Pt(x, y) }

    private fun acceptsDrop(sender: NSDraggingInfoProtocol) = owner.visible && owner.surface.open &&
        sender.draggingSourceOperationMask and NSDragOperationCopy != 0uL &&
        (sender.draggingSource !== surface || owner.fileContent?.acceptsOwnFileDrags == true)

    override fun draggingEntered(sender: NSDraggingInfoProtocol): NSDragOperation {
        endDrop()
        if (!acceptsDrop(sender)) return NSDragOperationNone
        sequence = sender.draggingSequenceNumber
        batch = localFiles(sender.draggingPasteboard)
        return draggingUpdated(sender)
    }

    override fun draggingUpdated(sender: NSDraggingInfoProtocol): NSDragOperation {
        if (sequence != sender.draggingSequenceNumber || !acceptsDrop(sender)) {
            owner.surface.files.exit()
            return NSDragOperationNone
        }
        return if (owner.surface.files.update(batch, location(sender), owner.fileContent)) NSDragOperationCopy
            else NSDragOperationNone
    }

    override fun draggingExited(sender: NSDraggingInfoProtocol?) = endDrop()
    override fun draggingEnded(sender: NSDraggingInfoProtocol) = endDrop()
    override fun prepareForDragOperation(sender: NSDraggingInfoProtocol) =
        sequence == sender.draggingSequenceNumber && acceptsDrop(sender) && owner.surface.files.ready

    override fun performDragOperation(sender: NSDraggingInfoProtocol) = try {
        prepareForDragOperation(sender) && owner.dropFiles(batch, location(sender))
    } finally { endDrop() }

    override fun applicationDidFinishLaunching(notification: NSNotification) {
        launched = true
        // A factory post may already have called show() without requesting foreground focus.
        if (openAtLaunch || !options.initiallyHidden && owner.visible) owner.activate()
    }

    fun run() {
        running = true
        val app = NSApplication.sharedApplication
        app.delegate = this
        app.setActivationPolicy(NSApplicationActivationPolicy.NSApplicationActivationPolicyRegular)
        fun localizedMenu(): NSMenu {
            val menu = NSMenu("")
            fun group(title: String, vararg items: Triple<String, String, String>) {
                val child = NSMenu(title)
                for ((name, action, key) in items) child.addItem(NSMenuItem(name, NSSelectorFromString(action), key))
                menu.addItem(NSMenuItem(title, null, "").apply { submenu = child })
            }
            group(options.title, Triple(MarkIStrings.close.text, "performClose:", "w"), Triple(MarkIStrings.quit.text, "terminate:", "q"))
            group(MarkIStrings.edit.text, Triple(MarkIStrings.undo.text, "undo:", "z"), Triple(MarkIStrings.redo.text, "redo:", "Z"),
                Triple(MarkIStrings.cut.text, "cut:", "x"), Triple(MarkIStrings.copy.text, "copy:", "c"), Triple(MarkIStrings.paste.text, "paste:", "v"),
                Triple(MarkIStrings.selectAll.text, "selectAll:", "a"))
            return menu
        }
        try {
            app.withLocalizedMenu(::localizedMenu) { app.run() }
        } finally {
            app.delegate = null
            running = false
        }
    }
}

/** The host may replace our menu at any point, including while a locale update is pending. */
internal fun NSApplication.withLocalizedMenu(create: () -> NSMenu, run: () -> Unit) {
    val previous = mainMenu
    val previousUpdate = MarkILocale.menuChanged
    var installed = create()
    mainMenu = installed
    MarkILocale.menuChanged = {
        if (mainMenu == installed) {
            installed = create()
            mainMenu = installed
        }
    }
    try {
        run()
    } finally {
        MarkILocale.menuChanged = previousUpdate
        if (mainMenu == installed) mainMenu = previous
    }
}

actual fun runWindow(options: WindowOptions, create: (Window) -> WindowContent) {
    NSApplication.sharedApplication
    MacWindow(options, create).run()
}
