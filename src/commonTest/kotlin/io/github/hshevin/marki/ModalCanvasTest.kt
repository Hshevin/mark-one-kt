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

    @Test fun theProducerMayCloseTheImageDuringDrawEvenWhenReplayFails() {
        for (mode in listOf("ok", "replay", "cancel", "sibling")) {
            val target = Target()
            target.fail = mode == "replay"
            val box = Rect(0.0, 0.0, 200.0, 180.0)
            val scene = Scene(target, palette, 1.0, mutableListOf(), null, null)
            val data = Storage()
            fun render() = scene.collect(box, null) {
                val registration = scene.Registration(InputOwner(null, null))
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
