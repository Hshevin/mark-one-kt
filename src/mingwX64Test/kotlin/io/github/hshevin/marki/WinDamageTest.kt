@file:OptIn(kotlinx.cinterop.ExperimentalForeignApi::class)

package io.github.hshevin.marki

import platform.windows.*
import kotlin.test.*

class WinDamageTest {
    @Test fun retainedClientCoordinatesAreTranslatedOnceAndTheLegacyTargetStaysWhole() {
        val hwnd = assertNotNull(CreateWindowExW(0u, "STATIC", "", WS_POPUP.toUInt(),
            0, 0, 800, 600, null, null, GetModuleHandleW(null), null))
        val requested = mutableListOf<Rect?>()
        val view = WinView(hwnd, object : SurfaceContent {}) { requested += null }
        val canvas = TestCanvas()
        val box = Rect(0.0, 0.0, 300.0, 200.0)
        val tile = Rect(8.0, 8.0, 50.0, 22.0)
        var client = box.translate(76.0, 38.0)
        val surface = view.surface
        fun draw() = surface.frame(2.0) { hits, hover, pressed ->
            val scene = Scene(canvas, palette, 2.0, hits, hover, pressed)
            surface.describe(scene, box) {
                scene.fill(box, palette.surface)
                scene.fill(tile, palette.accent)
                scene.fill(tile.translate(200.0, 100.0), palette.hover)
            }
        }
        fun retained(area: Rect?) = view.paintRetained(canvas, client, 2.0, null, area, ::draw)
        fun request(): Rect? {
            surface.invalidateArea(tile)
            surface.flushRedraw()
            return requested.single().also { requested.clear() }
        }
        try {
            view.requestArea = { requested += it }
            view.paint(canvas, client, 2.0, null, ::draw)
            assertNull(request())
            retained(null)
            val update = assertNotNull(request())
            assertEquals(tile.outset(0.5).translate(client.x, client.y), update)
            view.paintRetained(canvas, client, 2.0, null, Rect(0.0, 0.0, 18.0, 32.0)) {
                fail("a sibling's update consumed the pending region")
            }
            retained(update)
            assertEquals(tile.outset(0.5), surface.lastPaint?.area)
            assertEquals(1, surface.lastPaint?.skipped)
            assertEquals(update, canvas.clips.last())
            assertEquals(0, canvas.depth)
            val old = assertNotNull(request())
            client = client.translate(20.0, 12.0)
            retained(old)
            assertFalse(assertNotNull(surface.lastPaint).partial)
            assertEquals(assertNotNull(old.intersection(client)), canvas.clips.last())
            assertNull(request(), "the old client clip cannot cover the new position")
            retained(null)
            assertFalse(assertNotNull(surface.lastPaint).partial)
            view.requestArea = null
            assertNull(request())
        } finally {
            surface.close()
            DestroyWindow(hwnd)
        }
    }
}
