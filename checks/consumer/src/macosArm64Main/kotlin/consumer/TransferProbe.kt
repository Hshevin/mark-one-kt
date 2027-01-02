@file:OptIn(kotlinx.cinterop.ExperimentalForeignApi::class)

package consumer

import io.github.hshevin.marki.*
import platform.AppKit.*
import platform.Foundation.*
import platform.posix.usleep
import kotlin.concurrent.AtomicInt

private fun findButton(view: NSView?): NSStatusBarButton? =
    view as? NSStatusBarButton ?: view?.subviews?.firstNotNullOfOrNull { findButton(it as? NSView) }

/** Walk the whole background flow with a real window, status item and menu: close to hide, keep
 * working, restore from the menu, then quit from the menu. Opens the menu twice, so run it by hand. */
internal fun transferProbe() {
    val sent = AtomicInt(0)
    val stop = AtomicInt(0)
    val log = mutableListOf<String>()
    var tray: Tray? = null
    var closed = 0
    lateinit var window: Window

    fun press(code: UShort, text: String) {
        val app = NSApplication.sharedApplication
        for (type in listOf(NSEventTypeKeyDown, NSEventTypeKeyUp)) NSEvent.keyEventWithType(type,
            NSMakePoint(0.0, 0.0), 0uL, NSProcessInfo.processInfo.systemUptime, 0, null, text, text, false, code)
            ?.let { app.postEvent(it, atStart = false) }
    }

    fun pick(steps: Int, mouse: Boolean) {
        val app = NSApplication.sharedApplication
        val button = checkNotNull(app.windows.firstNotNullOfOrNull { findButton((it as? NSWindow)?.contentView) })
        MainLoop.after(300) {
            repeat(steps) { press(125u, "\uF701") }
            press(36u, "\r")
        }
        if (!mouse) button.performClick(null)
        else for (type in listOf(NSEventTypeRightMouseDown, NSEventTypeRightMouseUp)) NSEvent.mouseEventWithType(type,
            NSMakePoint(8.0, 8.0), 0uL, NSProcessInfo.processInfo.systemUptime, checkNotNull(button.window).windowNumber,
            null, 0, 1, 1f)?.let { app.postEvent(it, atStart = false) }
    }

    val options = WindowOptions("io.github.hshevin.marki.transfer", "Transfer", 480, 320)
    runWindow(options) { host ->
        window = host
        val show = { log += "show"; window.activate() }
        val quit = { log += "quit"; window.requestClose(CloseReason.QUIT) }
        val content = TrayContent(TrayIcon { box -> segment(Pt(box.centerX, 3.0), Pt(box.centerX, box.h - 3), colors.text, 2.0) },
            "Transfer") {
            listOf(TrayEntry.Action(MenuEntry("show", "Show", choose = show)), TrayEntry.Separator,
                TrayEntry.Action(MenuEntry("quit", "Quit", choose = quit)))
        }
        tray = Tray(content).also { check(it.isActive) }
        val work = beginActivity("MarkI transfer probe")
        SerialQueue("transfer").post {
            while (stop.value == 0) {
                sent.incrementAndGet()
                MainLoop.post { tray?.update(content.copy(title = "${sent.value}")) }
                usleep(20_000u)
            }
        }
        window.after(15000) { error("Transfer probe timed out: $log, visible ${window.visible}") }
        window.after(500) { window.requestClose() }
        object : WindowContent {
            override fun paint(scene: Scene, bounds: Rect) = scene.fill(bounds, scene.colors.surface)

            override fun mayClose(reason: CloseReason): Boolean {
                log += reason.name
                if (reason != CloseReason.WINDOW || tray?.isActive != true) return true
                check(window.hide())
                val before = sent.value
                window.after(600) {
                    check(!window.visible && sent.value > before + 10) { "Work stalled at ${sent.value - before}" }
                    pick(1, mouse = true)
                    window.after(1500) {
                        check(window.visible) { "The menu did not restore the window: $log" }
                        check(NSRunLoop.currentRunLoop.currentMode == NSDefaultRunLoopMode) { "Mouse tracking outlived the menu" }
                        window.hide()
                        window.after(200) { pick(2, mouse = false) }
                    }
                }
                return false
            }

            override fun closed() {
                closed++
                stop.value = 1
                work.close()
                tray?.close()
            }
        }
    }
    check(closed == 1 && log == listOf("WINDOW", "show", "quit", "QUIT")) { "$log closed $closed" }
    println("transfer-probe passed, ${sent.value} updates")
}
