package io.github.hshevin.marki

import kotlin.test.*

class SurfaceDamageTest {
    private val bounds = Rect(0.0, 0.0, 320.0, 160.0)
    private val left = Rect(8.0, 12.0, 48.0, 24.0)
    private val right = Rect(160.0, 12.0, 72.0, 24.0)
    private val white = Rgba(255, 255, 255)
    private val blue = Rgba(16, 52, 145)
    private val red = Rgba(180, 34, 51)
    private val requests = mutableListOf<Rect?>()
    private var token = 0
    private var placed: Rect? = null
    private var starts = 0
    private var layouts = 0
    private var frames = 0
    private var body: Scene.() -> Unit = {}
    private val peer = object : WindowPeer {
        override fun redraw() { requests += null }
        override fun redraw(area: Rect) { requests += area }
        override fun edit(token: Int, field: TextField, box: Rect, style: FieldStyle): Boolean {
            this@SurfaceDamageTest.token = token
            starts++
            placed = box
            return true
        }
        override fun place(box: Rect, style: FieldStyle) { placed = box }
        override fun endEdit(): String? { placed = null; return null }
        override fun copy(text: String) = false
        override fun paste(): String? = null
        override fun chooseFile(title: String): String? = null
        override fun confirm(message: String, accept: String, cancel: String) = false
        override fun requestClose() {}
    }
    private val window = Window(options, peer) {
        object : WindowContent {
            override fun paint(scene: Scene, bounds: Rect) {
                if (scene.layoutOnly) layouts++ else frames++
                scene.fill(bounds, white)
                scene.body()
            }
        }
    }
    private val surface get() = window.surface

    @AfterTest fun close() = window.closed()

    private fun paint(area: Rect? = null, canvas: Canvas = TestCanvas(), scale: Double = 1.0,
                      dark: Boolean = false): SurfacePaint {
        surface.exposing(area) { window.paint(canvas, bounds, scale, dark) }
        return assertNotNull(surface.lastPaint)
    }

    private fun issued(): Rect? {
        surface.flushRedraw()
        val request = requests.single()
        requests.clear()
        return request
    }

    private fun Rect.includes(box: Rect) {
        assertTrue(left <= box.left && top <= box.top && right >= box.right && bottom >= box.bottom,
            "$this does not cover $box")
    }

    @Test fun oldAndNewInkAreRepaintedOnceAndMatchACompleteNativeRaster() {
        for (scale in listOf(1.0, 1.25, 2.0)) {
            val width = (bounds.w * scale).toInt()
            val height = (bounds.h * scale).toInt()
            var moving = Rect(2.25, 3.0, 28.0, 19.5)
            val panel = Rect(5.0, 7.0, 180.0, 80.0)
            val old = moving.translate(panel.x, panel.y)
            var color = red
            body = {
                inside(panel) {
                    rounded(moving, color, 4.0)
                    // Opaque overlapping ink must be replayed on top of the new position.
                    fill(Rect(18.0, 10.0, 88.0, 4.0), blue)
                }
                repeat(30) { fill(Rect(200.0, 8.0 + it * 4, 80.0, 2.0), blue) }
            }
            OffscreenBuffer(width, height, scale).use { buffer ->
                buffer.paint { paint(null, it, scale) }
                val first = assertNotNull(surface.lastPaint)
                val before = buffer.snapshot().use { it.copyRgba() }
                moving = moving.translate(52.5, 5.0)
                color = blue
                repeat(50) { surface.invalidateObserved(old) }
                surface.invalidateObserved(Rect(9.0, 48.0, 1.0, 1.0))
                assertTrue(requests.isEmpty())
                assertTrue(surface.needsFrame)
                val area = assertNotNull(issued())
                area.includes(old)
                area.includes(moving.translate(panel.x, panel.y))
                assertTrue(area.bottom >= 49.0)
                buffer.paint(area) { paint(area, it, scale) }
                val local = assertNotNull(surface.lastPaint)
                assertEquals(1, local.layoutPasses)
                assertTrue(local.partial && local.pixels < first.pixels / 4)
                assertTrue(local.submitted < first.submitted && local.skipped >= 30)
                val actual = buffer.snapshot().use { it.copyRgba() }
                val expected = offscreen(width, height, scale) { paint(null, it, scale) }.use { it.copyRgba() }
                assertContentEquals(expected, actual, "density $scale")
                assertFalse(before.contentEquals(actual))
                println("SurfaceDamage scale=$scale fullPixels=${first.pixels} localPixels=${local.pixels} " +
                    "fullCommands=${first.submitted} localCommands=${local.submitted} " +
                    "layouts=${local.layoutPasses} measurements=${local.layoutMeasurements}")
            }
        }
    }

    @Test fun ordinaryTextChangedByTheSameActionCannotHideBehindAnObservedRect() {
        var sibling = "Aa"
        var local = true
        var calls = 0
        body = {
            labelWidth(sibling)
            item("edit", left, "Edit", role = Role.BUTTON) {
                calls++
                sibling = if (sibling == "Aa") "BB" else "Aa" // same String.hashCode
                if (local) surface.invalidateObserved(left)
                surface.invalidateContent()
            }
            label(sibling, right)
            item("sibling", right, sibling) {}
            label("outside", Rect(20.0, 114.0, 110.0, 28.0))
        }
        surface.enableSemantics()
        paint()
        requests.clear()
        surface.press(left.center)
        surface.release(left.center)
        assertEquals(1, calls)
        val area = assertNotNull(issued())
        area.includes(left)
        area.includes(right)
        val canvas = TestCanvas()
        val report = paint(area, canvas)
        assertEquals(listOf("BB"), canvas.labels)
        assertEquals(1, report.layoutPasses)
        assertEquals(1, report.layoutMeasurements)
        assertEquals("BB", surface.semantics.nodes.single { it.info.id == "sibling" }.info.name)
        assertTrue(surface.key(Key("f6")))
        paint()
        requests.clear()
        assertTrue(surface.key(Key("space")))
        assertNotNull(issued()).includes(right)
        assertEquals(2, calls)
        // A prior queued observation cannot narrow a later action which made no observed write.
        local = false
        assertTrue(surface.key(Key("space")))
        assertNull(issued())
        assertEquals(3, calls)
        paint()
        local = true
        val id = surface.semantics.nodes.single { it.info.id == "edit" }.serial
        assertTrue(surface.perform(id, Act.PRESS))
        assertNotNull(issued()).includes(right)
        assertEquals(4, calls)
    }

    @Test fun inputOnlyLayoutExpandsThePendingRegionWithoutConsumingOrRepeatingIt() {
        var button = left
        var subject = "old"
        var hit: String? = null
        body = {
            val value = subject
            fill(button, blue)
            item("button", button, "Open", subject = value) { hit = value }
        }
        surface.enableSemantics()
        paint()
        requests.clear()
        val original = surface.semantics.nodes.single().serial
        button = right
        subject = "new"
        surface.invalidateObserved(left)
        assertFalse(surface.perform(original, Act.PRESS))
        assertEquals(1, layouts)
        assertNull(surface.targets.hitAt(left.center))
        assertEquals("new", surface.targets.hitAt(right.center)?.subject)
        val area = assertNotNull(issued())
        area.includes(left)
        area.includes(right)
        assertEquals(1, layouts)
        paint(area)
        assertEquals(right, surface.semantics.nodes.single().info.at)
        assertNull(hit)
        surface.press(right.center)
        surface.release(right.center)
        assertEquals("new", hit)
    }

    @Test fun theRealHostExtentWinsAndFeedbackDoesNotRerunLayout() {
        body = {
            item("hover", left, "Hover") {}
            fill(left, if (active("hover")) red else blue)
            fill(right, red)
            fill(Rect(10.0, 110.0, 35.0, 30.0), blue)
        }
        paint()
        surface.move(left.center)
        val asked = assertNotNull(issued())
        val exposed = asked.union(right)
        val stats = paint(exposed)
        assertEquals(exposed, stats.area)
        assertEquals(3, stats.submitted)
        assertEquals(1, stats.skipped)
        assertEquals(0, stats.layoutPasses)
        assertEquals(0, layouts)
        window.invalidate(left)
        window.invalidate(right)
        val both = assertNotNull(issued())
        both.includes(left)
        both.includes(right)
        assertEquals(0, paint(both).layoutPasses)
        assertEquals(3, frames)
    }

    @Test fun editingKeyboardAndUnchangedSiblingHitTargetsSurviveLocalDraws() {
        var fieldAt = left
        var submits = 0
        val field = TextField("name", "Name", onSubmit = {
            submits++
            surface.invalidateObserved(right)
        }) {
            fieldAt = left.translate(24.0, 6.0)
            surface.invalidateObserved(left)
        }
        body = {
            window.field(this, field, fieldAt)
            item("done", right, "Done") {}
            label("Done", right)
        }
        surface.enableSemantics()
        paint()
        window.focus(field)
        paint()
        requests.clear()
        surface.changed(token, "new")
        val area = assertNotNull(issued())
        assertEquals(left, placed, "A lookup must not move the live editor")
        area.includes(left)
        area.includes(fieldAt)
        paint(area)
        assertEquals(fieldAt, placed)
        assertSame(field, surface.editing)
        assertEquals(1, starts)
        assertEquals("done", surface.targets.hitAt(right.center)?.id)
        assertEquals("new", surface.semantics.nodes.single { it.info.id == "name" }.info.value)
        assertTrue(surface.key(Key("enter")))
        val submitted = assertNotNull(issued())
        submitted.includes(fieldAt)
        submitted.includes(right)
        paint(submitted)
        assertEquals(1, submits)
        assertNull(placed)
        assertNull(surface.editing)
    }

    @Test fun aFullInvalidationWinsAndUnsupportedOrLostPixelsAreNeverReused() {
        body = { fill(left, red); fill(right, blue) }
        paint()
        surface.invalidateObserved(left)
        window.invalidate()
        assertNull(issued())
        paint()
        surface.invalidateObserved(left)
        surface.invalidateObserved()
        assertNull(issued())
        paint()
        window.invalidate(Rect(Double.NaN, 0.0, 1.0, 1.0))
        assertNull(issued())
        paint()
        window.invalidate(left)
        assertNotNull(issued())
        val lost = paint(null)
        assertFalse(lost.partial)
        assertEquals(3, lost.submitted)
        assertEquals(0, lost.skipped)
        window.invalidate(left)
        assertFalse(paint(assertNotNull(issued()), scale = 1.5).partial)
        window.invalidate(left)
        assertFalse(paint(assertNotNull(issued()), scale = 1.5, dark = true).partial)
        body = { fill(left, red.withAlpha(100)); fill(left.translate(4.0, 0.0), blue) }
        paint()
        surface.invalidateObserved(left)
        assertNull(issued())
        paint()
        body = { modal(); fill(left, blue) }
        paint()
        window.invalidate(left)
        assertNull(issued())
    }

    @Test fun anEmbeddedHostNeverUsesAPartialUpdateUntilItSuppliesARetainedFrame() {
        val embedded = Surface(peer, object : SurfaceContent {})
        var fill = red
        fun draw(hits: MutableList<Hit>, hover: String?, pressed: String?) {
            val scene = Scene(TestCanvas(), palette, 1.0, hits, hover, pressed)
            embedded.describe(scene, bounds) {
                scene.fill(bounds, white)
                scene.fill(left, fill)
                scene.fill(right, blue)
                scene.hit("persistent", right) {}
            }
        }
        try {
            embedded.frame(1.0, ::draw)
            embedded.invalidate(left)
            embedded.flushRedraw()
            assertNull(requests.single())
            requests.clear()
            embedded.frame(1.0, null, ::draw)
            fill = blue
            embedded.invalidate(left)
            embedded.flushRedraw()
            val update = assertNotNull(requests.single())
            requests.clear()
            embedded.frame(1.0, update, ::draw)
            assertEquals(update, embedded.lastPaint?.area)
            assertEquals(1, embedded.lastPaint?.skipped)
            assertEquals("persistent", embedded.targets.hitAt(right.center)?.id)
            embedded.invalidate(right)
            embedded.flushRedraw()
            assertNotNull(requests.removeLast())
            embedded.frame(1.0, update, ::draw) // another expose got there first
            embedded.flushRedraw()
            assertNull(requests.single(), "Uncovered dirt must get a complete replacement")
        } finally { embedded.close() }
    }
}
