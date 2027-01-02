package consumer

import io.github.hshevin.marki.*

internal fun backgroundProbe() {
    val options = WindowOptions("io.github.hshevin.marki.background", "Background", 480, 320).startHidden()
    val reasons = mutableListOf<CloseReason>()
    var closed = 0
    var version = 0
    var painted = -1
    var resumed = false
    runWindow(options) { window ->
        check(!window.visible)
        window.after(10000) { error("Background probe timed out at $version, painted $painted, $reasons") }
        window.post {
            check(!window.visible && painted == -1)
            window.show()
        }
        object : WindowContent {
            override fun paint(scene: Scene, bounds: Rect) {
                check(window.visible)
                scene.fill(bounds, scene.colors.surface)
                scene.label("Version $version", bounds, 18.0, scene.colors.text)
                if (painted == version) return
                painted = version
                if (version == 0) window.post { window.requestClose() }
                else window.nextFrame {
                    check(window.visible && painted == 1 && resumed)
                    window.requestClose(CloseReason.QUIT)
                }
            }

            override fun mayClose(reason: CloseReason): Boolean {
                reasons += reason
                if (reason != CloseReason.WINDOW) return true
                check(window.hide())
                window.nextFrame { resumed = true }
                window.post {
                    check(!window.visible)
                    version++
                    window.invalidate()
                    window.after(150) {
                        check(!window.visible && !resumed && painted == 0)
                        window.activate()
                    }
                }
                return false
            }

            override fun closed() { closed++ }
        }
    }
    check(closed == 1 && resumed && painted == 1)
    check(reasons == listOf(CloseReason.WINDOW, CloseReason.QUIT))
    println("background-probe passed")
}

/** Quit from outside the window, e.g. a status menu, while its system panel runs a nested event loop.
 * This briefly shows a real panel, so it is not part of the unattended checks. */
internal fun quitProbe() {
    var closed = 0
    runWindow(WindowOptions("io.github.hshevin.marki.quit", "Quit", 480, 320)) { window ->
        window.after(600) { window.chooseFiles("Quit probe") { error("A closed window received a result") } }
        window.after(1800) {
            check(!window.hide())
            window.requestClose(CloseReason.QUIT)
        }
        object : WindowContent {
            override fun paint(scene: Scene, bounds: Rect) = scene.fill(bounds, scene.colors.surface)
            override fun closed() { closed++ }
        }
    }
    check(closed == 1)
    println("quit-probe passed")
}
