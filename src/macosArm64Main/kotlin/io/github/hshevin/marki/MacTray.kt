@file:OptIn(kotlinx.cinterop.ExperimentalForeignApi::class, kotlinx.cinterop.BetaInteropApi::class)

package io.github.hshevin.marki

import kotlinx.cinterop.*
import platform.AppKit.*
import platform.Foundation.*
import platform.darwin.NSObject
import platform.posix.memcpy

internal actual fun trayAvailable(): Boolean {
    check(NSThread.isMainThread)
    return NSApp != null
}

internal actual fun createTrayHost(): TrayHost? = if (trayAvailable()) MacTray() else null

private const val ICON_SIZE = 18

private fun TrayIcon.image(): NSImage {
    val size = NSMakeSize(ICON_SIZE.toDouble(), ICON_SIZE.toDouble())
    val image = NSImage(size)
    for (scale in 1..2) {
        val pixels = ICON_SIZE.toLong() * scale
        val rep = NSBitmapImageRep(null, pixels, pixels, 8, 4, true, false,
            NSDeviceRGBColorSpace, NSBitmapFormatAlphaNonpremultiplied, pixels * 4, 32)
        val bytes = render(ICON_SIZE, scale).use { it.copyRgba() }
        bytes.usePinned { memcpy(rep.bitmapData, it.addressOf(0), bytes.size.toULong()) }
        rep.size = size
        image.addRepresentation(rep)
    }
    image.setTemplate(template)
    return image
}

private fun trackMenu(menu: NSMenu, button: NSStatusBarButton) {
    val y = button.bounds.useContents { if (button.flipped) size.height else 0.0 }
    menu.popUpMenuPositioningItem(null, NSMakePoint(0.0, y), button)
}

private fun NSEvent.opensContext() = type == NSEventTypeRightMouseDown || type == NSEventTypeRightMouseUp ||
    modifierFlags and NSEventModifierFlagControl != 0uL

internal class MacTray(private val track: (NSMenu, NSStatusBarButton) -> Unit = ::trackMenu) : TrayHost {
    private class Target(var host: MacTray?) : NSObject() {
        @ObjCAction fun press(sender: NSStatusBarButton) {
            host?.owner?.click(NSApp?.currentEvent?.opensContext() == true)
        }

        @ObjCAction fun choose(sender: NSMenuItem) {
            val tray = host ?: return
            tray.owner?.choose(tray.active ?: return, tray.actions[sender] ?: return)
        }
    }

    // AppKit holds weak action targets. Break the reverse reference explicitly in close.
    private val target = Target(this)
    internal val item = NSStatusBar.systemStatusBar.statusItemWithLength(NSVariableStatusItemLength)
    private var owner: Tray? = null
    private var tracking: NSMenu? = null
    private var active: TraySession? = null
    private val actions = mutableMapOf<NSMenuItem, MenuEntry>()
    private var monitor: Any? = null

    override fun checkThread() = check(NSThread.isMainThread)

    override fun applyContent(tray: Tray, old: TrayContent?, content: TrayContent) {
        val button = checkNotNull(item.button)
        if (old == null) {
            owner = tray
            button.imagePosition = NSImageLeft
            button.target = target
            button.action = NSSelectorFromString("press:")
            // Accessibility and presses the monitor leaves alone reach the action, after button tracking ends.
            button.sendActionOn(NSEventMaskLeftMouseUp or NSEventMaskRightMouseUp)
            monitor = monitorPresses()
        }
        if (old?.icon != content.icon) button.image = content.icon.image()
        if (old?.tooltip != content.tooltip) {
            button.toolTip = content.tooltip
            button.setAccessibilityLabel(content.tooltip)
        }
        if (old?.title != content.title) button.title = content.title
    }

    /** Handle presses before the button tracks them. A menu or click callback consumes the mouse release,
     * which would leave the button's own tracking loop waiting for it. */
    private fun monitorPresses(): Any? {
        val target = target
        return NSEvent.addLocalMonitorForEventsMatchingMask(
            NSEventMaskLeftMouseDown or NSEventMaskRightMouseDown) { event ->
            val host = target.host
            val window = host?.item?.button?.window
            // Command-drag rearranges status items.
            if (event == null || window == null || event.window != window ||
                event.modifierFlags and NSEventModifierFlagCommand != 0uL) event
            else {
                host.owner?.click(event.opensContext())
                null
            }
        }
    }

    private fun buildMenu(entries: List<TrayEntry>): NSMenu {
        val menu = NSMenu("")
        menu.autoenablesItems = false
        for (row in entries) when (row) {
            TrayEntry.Separator -> menu.addItem(NSMenuItem.separatorItem())
            is TrayEntry.Submenu -> {
                menu.addItem(NSMenuItem(row.label, null, "").apply {
                    submenu = buildMenu(row.entries)
                    enabled = row.enabled
                })
            }
            is TrayEntry.Action -> {
                val entry = row.entry
                val action = NSMenuItem(entry.label, NSSelectorFromString("choose:"), "")
                action.target = target
                action.enabled = entry.enabled
                action.state = if (entry.checked) NSControlStateValueOn else NSControlStateValueOff
                menu.addItem(action)
                actions[action] = entry
            }
        }
        return menu
    }

    override fun showMenu(session: TraySession, entries: List<TrayEntry>) {
        if (tracking != null) return
        val button = item.button ?: return
        try {
            val menu = buildMenu(entries)
            if (owner == null) return
            active = session
            tracking = menu
            button.highlight(true)
            track(menu, button)
        } finally {
            button.highlight(false)
            tracking = null
            active = null
            actions.keys.forEach { it.target = null }
            actions.clear()
        }
    }

    override fun cancelMenu() { tracking?.cancelTracking() }

    override fun close() {
        target.host = null
        owner = null
        cancelMenu()
        monitor?.let { NSEvent.removeMonitor(it) }
        monitor = null
        item.button?.target = null
        item.button?.action = null
        NSStatusBar.systemStatusBar.removeStatusItem(item)
    }
}
