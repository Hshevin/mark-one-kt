@file:OptIn(kotlinx.cinterop.ExperimentalForeignApi::class)

package io.github.hshevin.marki

import io.github.hshevin.marki.design.*
import kotlinx.cinterop.toKString
import platform.posix.getenv
import kotlin.test.*

class GtkDamageTest {
    @Test fun hiddenLaunchRemapsWithLatestContentThenQuitsWhileUnmapped() {
        if (getenv("MARKI_TEST_DAMAGE_GTK")?.toKString() != "1") return
        var version = 0
        val paints = mutableListOf<Int>()
        val reasons = mutableListOf<CloseReason>()
        runWindow(WindowOptions("org.example.background", "Background").startHidden()) { window ->
            window.after(5000) { fail("No remap, paints=$paints") }
            window.post {
                assertFalse(window.visible)
                window.show()
            }
            object : WindowContent {
                override fun paint(scene: Scene, bounds: Rect) {
                    if (paints.lastOrNull() == version) return
                    paints += version
                    window.post {
                        if (version == 0) window.requestClose()
                        else {
                            assertTrue(window.hide())
                            window.requestClose(CloseReason.QUIT)
                        }
                    }
                }
                override fun mayClose(reason: CloseReason): Boolean {
                    reasons += reason
                    if (reason == CloseReason.QUIT) return true
                    assertTrue(window.hide())
                    window.after(50) {
                        version++
                        window.invalidate()
                        window.show()
                    }
                    return false
                }
            }
        }
        assertEquals(listOf(0, 1), paints)
        assertEquals(listOf(CloseReason.WINDOW, CloseReason.QUIT), reasons)
    }

    @Test fun pointerLayoutAndCairoPaintShareTheUnchangedRegion() {
        if (getenv("MARKI_TEST_DAMAGE_GTK")?.toKString() != "1") return
        val count = stateOf(0)
        var left = 0
        var right = 0
        var startLeft = 0
        var startRight = 0
        var layouts = 0
        var started = false
        var result: SurfacePaint? = null
        var live = false
        var before: Any? = null
        var during: Any? = null
        var inputWidths = emptyList<Double?>()
        var paintedWidths = emptyList<Double?>()
        runWindow(options) { window ->
            val surface = window.surface
            val ui = UiState(window, animate = false)
            surface.enableSemantics()
            window.after(5000) { window.requestClose() }
            object : WindowContent {
                override fun paint(scene: Scene, bounds: Rect) {
                    val key = (scene.canvas as? TextMeasurementCanvas)?.textMeasurementKey
                    if (scene.layoutOnly && count.value > 0) {
                        layouts++
                        during = key
                    }
                    if (count.value > 0) {
                        // Bypass the cache to check equivalence without changing its counters.
                        val widths = listOf("A\u0308V　漢字 한글", "កម្ពុជា", "😀 z  ").flatMap {
                            listOf(scene.canvas.labelWidth(it, 14.25, false),
                                scene.canvas.labelWidth(it, 15.5, true), scene.canvas.fixedWidth(it, 13.0))
                        }
                        if (scene.layoutOnly) inputWidths = widths else paintedWidths = widths
                    }
                    ui.paint(scene, bounds, Theme(false)) {
                        region("left", Unit, Size(height = 64.0)) {
                            left++
                            button("apply", "Copies " + count.value) { count.value++ }
                        }
                        spacer()
                        region("right", Unit, Size(height = 64.0)) {
                            right++
                            button("keep", "Notes ö 한글") {}
                        }
                    }
                    if (scene.layoutOnly) return
                    if (count.value == 0) before = key
                    if (!started) {
                        started = true
                        window.after(150) {
                            val point = surface.targets.firstOrNull { it.id == "left/apply" }?.at?.center
                                ?: return@after window.requestClose()
                            startLeft = left
                            startRight = right
                            surface.press(point)
                            surface.release(point)
                            surface.flushRedraw()
                        }
                    } else if (count.value > 0) window.post {
                        result = surface.lastPaint
                        live = surface.semantics.nodes.any { it.info.name == "Copies 1" } &&
                            surface.targets.any { it.id == "right/keep" }
                        window.requestClose()
                    }
                }
            }
        }
        println("GTK regions left=${left-startLeft} right=${right-startRight} layouts=$layouts " +
            "paintKey=$before layoutKey=$during live=$live result=$result")
        assertEquals(1, count.value)
        assertEquals(1, layouts)
        assertEquals(assertNotNull(before), during)
        assertEquals(9, inputWidths.count { it != null && it > 0.0 })
        assertEquals(paintedWidths, inputWidths)
        assertEquals(1, left - startLeft)
        assertEquals(0, right - startRight)
        val local = assertNotNull(result)
        assertTrue(local.partial && local.skipped > 0 && live, local.toString())
        assertEquals(1, local.layoutReusedVisuals)
        assertEquals(1, local.reusedVisuals)
    }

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
