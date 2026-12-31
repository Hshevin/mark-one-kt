package io.github.hshevin.marki

import kotlin.test.*

class ModalCanvasTest {
    private class Storage : ImagePixels {
        override val width = 1
        override val height = 1
        var releases = 0
        override fun get(x: Int, y: Int): Int { check(releases == 0); return 0xff663322.toInt() }
        override fun set(x: Int, y: Int, argb: Int) = error("Unexpected write")
        override fun writePng(path: String) = false
        override fun close() { releases++ }
    }
    private class Target : DrawingCanvas, Canvas by LayoutCanvas {
        var depth = 0
        var images = 0
        var fail = false
        override fun save() { depth++ }
        override fun restore() { check(--depth >= 0) }
        override fun drawImage(image: RasterImage, region: ImageRegion) {
            check(!fail)
            assertEquals(Rgba(102, 51, 34), image.pixel(0, 0))
            images++
        }
        override fun fillPath(path: VectorPath, color: Rgba) {}
        override fun strokePath(path: VectorPath, color: Rgba, width: Double) {}
        override fun clipPath(path: VectorPath) {}
        override fun concat(transform: Affine) {}
    }

    @Test fun hostDrawingKeepsItsClipOrderAndLifetimeThroughTheModal() {
        val host = TestCanvas()
        val colors = mutableListOf<Rgba>()
        val origins = mutableListOf<Pt>()
        val target = object : Canvas by host {
            override fun fill(box: Rect, color: Rgba) { colors += color; origins += host.origin }
        }
        val scene = Scene(target, palette, 1.0, mutableListOf(), null, null)
        val box = Rect(0.0, 0.0, 320.0, 240.0)
        val red = Rgba(230, 0, 0)
        val blue = Rgba(0, 10, 200)
        val paper = Rgba(220, 220, 220)
        val green = Rgba(0, 200, 80)
        val local = Rect(63.5, 44.25, 110.0, 96.0)
        for (mode in listOf("normal", "cancelled", "failure", "measure")) {
            colors.clear()
            origins.clear()
            scene.layoutOnly = mode == "measure"
            fun paint() = scene.collect(box, null) {
                val reg = scene.controls.Registration(InputOwner(null, null), scene)
                scene.inside(local) {
                    scene.foreground {
                        scene.fill(box, red)
                        scene.drawNative {
                            assertEquals(listOf(blue, red), colors)
                            assertTrue(local in host.clips)
                            target.fill(box, green)
                            target.translate(40.0, 40.0)
                            if (mode == "failure") error("native")
                        }
                        scene.fill(box, paper)
                    }
                }
                reg.finish(mode != "cancelled")
                scene.fill(box, blue)
            }
            if (mode == "failure") assertFailsWith<IllegalStateException> { paint() } else paint()
            if (mode == "normal") {
                assertEquals(listOf(blue, red, green, paper), colors)
                assertEquals(listOf(Pt.ZERO, local.topLeft, local.topLeft, local.topLeft), origins)
            }
            if (mode == "failure") assertEquals(listOf(blue, red, green), colors)
            if (mode == "cancelled" || mode == "measure") assertFalse(green in colors)
            assertEquals(Pt.ZERO, host.origin)
            assertEquals(0, host.depth)
        }
    }

    @Test fun theProducerMayCloseTheImageDuringDrawEvenWhenReplayFails() {
        for (mode in listOf("ok", "replay", "cancel", "sibling")) {
            val target = Target()
            target.fail = mode == "replay"
            val box = Rect(0.0, 0.0, 200.0, 180.0)
            val scene = Scene(target, palette, 1.0, mutableListOf(), null, null)
            val data = Storage()
            fun render() = scene.collect(box, null) {
                val registration = scene.controls.Registration(InputOwner(null, null), scene)
                scene.foreground {
                    scene.modal()
                    RasterImage(data).use { image ->
                        scene.inside(box) {
                            scene.image(image, box)
                            scene.image(image, box)
                        }
                    }
                    assertEquals(0, data.releases)
                    assertEquals(0, target.images)
                }
                registration.finish(mode != "cancel")
                if (mode == "sibling") error("sibling failed")
            }
            if (mode == "replay" || mode == "sibling") assertFailsWith<IllegalStateException> { render() }
            else render()
            assertEquals(0, target.depth, mode)
            assertEquals(1, data.releases, mode)
            assertEquals(if (mode == "ok") 2 else 0, target.images, mode)
            assertSame(target, scene.canvas)
            assertTrue(scene.acceptsInput)
        }
    }
}
