@file:OptIn(kotlinx.cinterop.ExperimentalForeignApi::class)

package io.github.hshevin.marki

import kotlinx.cinterop.toKString
import platform.posix.getenv
import kotlin.test.*

class GtkDamageTest {
    /** Run alone under Xvfb. The ordinary Linux suite also tests GTK initialization without DISPLAY. */
    @Test fun gtkCallbackReportsTheActualCairoClip() {
        if (getenv("MARKI_TEST_DAMAGE_GTK")?.toKString() != "1") return
        val tile = Rect(26.25, 28.0, 56.0, 24.0)
        var full: SurfacePaint? = null
        var partial: SurfacePaint? = null
        var attempts = 0
        var started = false
        runWindow(options) { window ->
            fun request() {
                attempts++
                window.surface.invalidateObserved(tile)
            }
            window.after(5000) { window.requestClose() }
            object : WindowContent {
                override fun paint(scene: Scene, bounds: Rect) {
                    scene.fill(bounds, Rgba(255, 255, 255))
                    scene.fill(tile, Rgba(12, attempts, 80))
                    scene.fill(tile.translate(250.0, 45.0), Rgba(120, 85, 40))
                    if (scene.layoutOnly) return
                    if (!started) {
                        started = true
                        window.after(100) {
                            full = window.surface.lastPaint
                            request()
                        }
                    } else if (attempts > 0) window.post {
                        val stats = window.surface.lastPaint ?: return@post
                        if (stats.partial || attempts >= 4) {
                            partial = stats
                            window.requestClose()
                        } else request() // A map or an X11 expose can enlarge an early frame.
                    }
                }
            }
        }
        val local = assertNotNull(partial)
        assertTrue(local.partial && local.area.contains(tile.center), local.toString())
        assertTrue(local.pixels < assertNotNull(full).pixels / 10)
        assertEquals(2, local.submitted)
        assertEquals(1, local.skipped)
        println("GTK fullPixels=${full?.pixels} local=$local")
    }
}
