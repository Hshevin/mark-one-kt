@file:OptIn(kotlinx.cinterop.ExperimentalForeignApi::class)

package io.github.hshevin.marki

import kotlinx.cinterop.COpaquePointer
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
        override fun redrawArea(area: Rect) { requests += area }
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

    @Test fun nativeExposureConstrainsWritesEvenWhenTheHostDidNotReceiveALocalRequest() {
        body = { fill(left, red) }
        OffscreenBuffer(320, 160).use { buffer ->
            fun marker() = buffer.snapshot().use { it.pixel(right.centerX.toInt(), right.centerY.toInt()) }
            for (forceFull in listOf(false, true)) {
                buffer.paint { output ->
                    paint(null, output)
                    output.fill(right, blue)
                }
                assertEquals(blue, marker())
                if (forceFull) {
                    window.invalidate()
                    assertNull(issued())
                }
                buffer.paint { output -> paint(left.outset(1.0), output) }
                assertEquals(blue, marker(), "the host only exposed the left edge")
                if (forceFull) {
                    assertFalse(assertNotNull(surface.lastPaint).complete)
                    assertNull(issued())
                    buffer.paint { paint(null, it) }
                    assertEquals(white, marker())
                } else assertTrue(requests.isEmpty())
            }
        }
    }

    @Test fun queuedRepairSurvivesRepeatedExposuresAndDoesNotSpinOnceDelivered() {
        var color = red
        body = { fill(right, color) }
        OffscreenBuffer(320, 160).use { buffer ->
            fun sample() = buffer.snapshot().use { it.pixel(right.centerX.toInt(), right.centerY.toInt()) }
            buffer.paint { paint(null, it) }
            for (before in 1..4) {
                val old = color
                color = if (old == red) blue else red
                surface.invalidateArea(right)
                repeat(before) {
                    buffer.paint { assertFalse(paint(left, it).complete) }
                    assertTrue(requests.isEmpty())
                }
                assertEquals(old, sample())
                assertNull(issued())
                repeat(3) {
                    buffer.paint { assertFalse(paint(left, it).complete) }
                    surface.flushRedraw()
                }
                assertTrue(requests.isEmpty(), "a permanently covered view must not spin")
                buffer.paint { assertTrue(paint(null, it).complete) }
                assertEquals(color, sample())
            }
            repeat(2) { surface.unwritableExposure() }
            assertNull(surface.lastPaint)
            assertNull(issued())
            surface.unwritableExposure()
            surface.flushRedraw()
            assertTrue(requests.isEmpty())
            buffer.paint { assertTrue(paint(null, it).complete) }
        }
    }

    @Test fun evenAFullNativeExposureProtectsAdjacentHostPixels() {
        body = { fill(Rect(308.0, 5.0, 38.0, 21.0), red) }
        OffscreenBuffer(360, 160).use { buffer ->
            for (width in listOf(320.0, 360.0)) {
                buffer.paint {
                    it.fill(Rect(0.0, 0.0, 360.0, 160.0), blue)
                    assertTrue(paint(bounds.copy(w = width), it).complete)
                }
                buffer.snapshot().use {
                    assertEquals(red, it.pixel(316, 15))
                    assertEquals(blue, it.pixel(321, 15))
                }
            }
        }
    }

    @Test fun fractionalHostClipsNeverBlendTheSameBorderTwice() {
        for (scale in listOf(1.0, 1.25, 2.0)) {
            val edge = 40.5 / scale
            body = { fill(Rect(0.0, 0.0, 90.0, edge), red) }
            OffscreenBuffer((320 * scale).toInt(), (160 * scale).toInt(), scale).use { buffer ->
                fun sample() = buffer.snapshot().use { it.pixel(15, 40) }
                buffer.paint { paint(null, it, scale) }
                val reference = sample()
                buffer.paint {
                    val coverage = Rect(0.0, edge, 80.0, 32.0)
                    val actual = paint(coverage, it, scale)
                    assertFalse(actual.complete)
                    assertTrue(actual.area.top >= edge)
                }
                assertEquals(reference, sample())
                assertNull(issued())
                buffer.paint { assertTrue(paint(null, it, scale).complete) }
                assertEquals(reference, sample())
            }
        }
    }

    @Test fun combiningSequencesUseTheirClipWhenEstimatingInk() {
        var words = "A" + "\u0301".repeat(8)
        val line = Rect(5.0, 88.0, 60.0, 22.0)
        val parent = Rect(4.0, 6.0, 118.0, 138.0)
        body = { inside(parent) { label(words, line, 14.0, red) } }
        paint()
        val output = TestCanvas()
        paint(Rect(4.0, 6.0, 118.0, 14.0), output)
        assertEquals(listOf(words), output.labels)
        words = "B"
        surface.invalidateObserved(line)
        assertNotNull(issued()).includes(parent)
    }

    @Test fun glyphOverhangSurvivesBothAnExposedEdgeAndTheDamageComparison() {
        val box = Rect(40.0, 64.0, 48.0, 4.0)
        var text = "A"
        body = { label(text, box, 12.0, red); fixed("B", box, 12.0, blue) }
        paint()
        for (edge in listOf(Rect(41.0, 41.0, 1.0, 1.0), Rect(41.0, 90.0, 1.0, 1.0),
                Rect(28.0, 65.0, 1.0, 1.0), Rect(99.0, 65.0, 1.0, 1.0))) {
            val output = TestCanvas()
            paint(edge, output)
            assertEquals(listOf("A", "B"), output.labels, edge.toString())
        }
        text = "C"
        surface.invalidateObserved(box)
        assertNotNull(issued()).includes(Rect(28.0, 41.0, 72.0, 50.0))
    }

    @Test fun exposureWithoutAPendingRequestStillChecksThemeAndFontVersion() {
        var fonts = Any()
        val canvas = object : Canvas by TestCanvas(), TextMeasurementCanvas {
            override val textMeasurementKey get() = fonts
        }
        body = { fill(left, red); label("Caption", right) }
        paint(null, canvas)
        assertFalse(paint(left, canvas, dark = true).complete)
        assertNull(issued())
        paint(null, canvas, dark = true)
        surface.invalidateArea(left)
        val update = assertNotNull(issued())
        fonts = Any()
        assertFalse(paint(update, canvas, dark = true).complete)
        assertNull(issued(), "a queued crop cannot display a new glyph outside that crop")
        assertTrue(paint(null, canvas, dark = true).complete)
    }

    @Test fun disjointClipAndUnsentChangeCannotConsumeTheMiddleOfTheBoundingBox() {
        val middle = Rect(92.0, 15.0, 20.0, 22.0)
        val outside = Rect(252.0, 8.0, 68.0, 142.0)
        var color = red
        body = { fill(left, red); fill(middle, color); fill(outside, red) }
        val clip = VectorPath {
            for (r in listOf(Rect(0.0, 0.0, 80.0, 160.0), Rect(208.0, 0.0, 112.0, 160.0))) {
                moveTo(r.topLeft)
                lineTo(Pt(r.right, r.y))
                lineTo(Pt(r.right, r.bottom))
                lineTo(Pt(r.x, r.bottom))
                close()
            }
        }
        OffscreenBuffer(320, 160).use { buffer ->
            for (queued in listOf(false, true)) {
                color = red
                buffer.paint { paint(null, it) }
                surface.invalidateArea(left)
                assertNotNull(issued())
                color = blue
                if (queued) surface.invalidateArea(middle)
                buffer.paint { output ->
                    output.clipped(clip) {
                        surface.exposing(bounds, rectangular = queued) { window.paint(output, bounds, 1.0, false) }
                    }
                }
                assertEquals(red, buffer.snapshot().use { it.pixel(100, 24) })
                assertFalse(assertNotNull(surface.lastPaint).complete)
                assertNull(issued())
                buffer.paint { paint(null, it) }
                assertEquals(blue, buffer.snapshot().use { it.pixel(100, 24) })
                assertTrue(assertNotNull(surface.lastPaint).complete)
            }
        }
    }

    @Test fun integerPixelCoverageSurvivesTheRoundTripThroughLogicalCoordinates() {
        body = { fill(left, red) }
        paint(scale = 1.25)
        val area = Rect(4 / 1.25, 0.0, 37 / 1.25, 20 / 1.25)
        assertEquals(740L, paint(area, scale = 1.25).pixels)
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
                assertEquals(51, local.requests)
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

    @Test fun theSurfaceClipsAnOtherwiseUnrestrictedRetainedTargetAndRestoresTheHostState() {
        var tile = red
        val sentinel = Rgba(44, 150, 70)
        val marker = Rect(272.0, 124.0, 4.0, 4.0)
        val after = marker.translate(12.0, 0.0)
        body = { fill(left, tile); fill(right, red) }
        OffscreenBuffer(400, 200, 1.25).use { buffer ->
            buffer.paint {
                paint(null, it, 1.25)
                it.fill(marker, sentinel)
            }
            window.invalidateArea(left)
            tile = blue
            val local = assertNotNull(issued())
            // No OffscreenBuffer dirty argument here. The outer canvas can write anywhere.
            buffer.paint {
                paint(local, it, 1.25)
                it.fill(after, sentinel)
            }
            buffer.snapshot().use { result ->
                fun center(box: Rect) = result.pixel((box.centerX * 1.25).toInt(), (box.centerY * 1.25).toInt())
                assertEquals(blue, center(left))
                assertEquals(red, center(right))
                assertEquals(sentinel, center(marker), "the whole-window background escaped the update")
                assertEquals(sentinel, center(after), "the surface leaked its clip into the shell")
            }
        }
    }

    @Test fun unknownInkAndOversizedScenesDoNotReusePreviousPixels() {
        body = { fill(left, red) }
        paint()
        body = { transformed(Affine.translation(2.0, 5.0)) { fill(left, red) } }
        surface.invalidateObserved(left)
        assertNull(issued(), "a transform appearing in the input pass cannot use the old clip")
        paint()
        body = { repeat(4097) { fill(left, red) } }
        paint()
        window.invalidateArea(left)
        assertNull(issued(), "bounded recording must not trust a truncated suffix")
        val embedded = Surface(peer, object : SurfaceContent {})
        try {
            embedded.frameRetained(1.0, null) { hits, hover, down ->
                val scene = Scene(TestCanvas(), palette, 1.0, hits, hover, down)
                embedded.describe(scene, bounds) { scene.fill(left, blue) }
            }
            embedded.invalidateArea(left)
            embedded.flushRedraw()
            assertNull(requests.single(), "an uncovered backing is not an opaque base")
        } finally { embedded.close() }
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
        window.invalidateArea(left)
        window.invalidateArea(right)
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
        window.invalidateArea(Rect(Double.NaN, 0.0, 1.0, 1.0))
        assertNull(issued())
        paint()
        window.invalidateArea(left)
        assertNotNull(issued())
        val lost = paint(null)
        assertFalse(lost.partial)
        assertEquals(3, lost.submitted)
        assertEquals(0, lost.skipped)
        window.invalidateArea(left)
        assertFalse(paint(assertNotNull(issued()), scale = 1.5).partial)
        assertNull(issued(), "A previously queued native clip cannot cover a new pixel scale")
        paint(scale = 1.5)
        window.invalidateArea(left)
        assertFalse(paint(assertNotNull(issued()), scale = 1.5, dark = true).partial)
        assertNull(issued())
        body = { fill(left, red.withAlpha(100)); fill(left.translate(4.0, 0.0), blue) }
        paint()
        surface.invalidateObserved(left)
        assertNull(issued())
        paint()
        body = { modal(); fill(left, blue) }
        paint()
        window.invalidateArea(left)
        assertNull(issued())
    }

    @Test fun explicitFullInsideAnActionIsNotDowngradedOrDuplicated() {
        body = {
            fill(left, red)
            item("toggle", left, "Toggle") {
                surface.invalidateObserved(left)
                window.invalidate()
                surface.invalidateObserved(right)
                surface.invalidateContent()
            }
        }
        paint()
        surface.press(left.center)
        surface.release(left.center)
        assertNull(issued())
        assertFalse(paint().partial)
        assertEquals(0, layouts)
    }

    @Test fun failedLayoutsRevokeIncompleteInputAndCannotNarrowTheRecoveryFrame() {
        val field = TextField("temporary", "Temporary")
        var broken = false
        body = {
            if (broken) {
                window.field(this, field, left)
                hit("incomplete", right) { fail("partial action escaped") }
                error("interrupted")
            }
            hit("ready", right) {}
        }
        surface.enableSemantics()
        paint()
        requests.clear()
        broken = true
        surface.invalidateObserved(left)
        assertFailsWith<IllegalStateException> { surface.flushRedraw() }
        assertTrue(surface.targets.isEmpty())
        assertFalse(surface.declares(field))
        assertTrue(surface.needsFrame)
        broken = false
        surface.invalidateObserved(left)
        assertNull(issued())
        paint()
        assertEquals("ready", surface.targets.single().id)
        assertEquals("ready", surface.semantics.nodes.single().info.id)
    }

    @Test fun hidingAnObjectAndEnteringAndLeavingAModalLeaveNoOldPixels() {
        val overlay = Rect(70.0, 12.0, 130.0, 104.0)
        var show = true
        var modal = false
        body = {
            if (show) {
                fill(left, red)
                hit("remove", left) {}
            }
            fill(right, blue)
            hit("behind", right) {}
            if (modal) {
                modal()
                fill(bounds, blue.withAlpha(96))
                fill(overlay, white)
                hit("close", overlay) {}
            }
        }
        val width = bounds.w.toInt()
        val height = bounds.h.toInt()
        OffscreenBuffer(width, height).use { pixels ->
            fun update(area: Rect?) {
                pixels.paint(area ?: bounds) { paint(area, it) }
                val reference = offscreen(width, height) {
                    val scene = Scene(it, palette, 1.0, mutableListOf(), null, null)
                    scene.fill(bounds, white)
                    scene.body()
                }.use { it.copyRgba() }
                assertContentEquals(reference, pixels.snapshot().use { it.copyRgba() })
            }
            update(null)
            show = false
            surface.invalidateObserved(left)
            update(assertNotNull(issued()))
            assertNull(surface.targets.hitAt(left.center))
            modal = true
            surface.invalidateObserved(overlay)
            assertNull(issued())
            update(null)
            assertEquals("close", surface.targets.single().id)
            modal = false
            surface.invalidateObserved(overlay)
            assertNull(issued())
            update(null)
            assertEquals("behind", surface.targets.single().id)
        }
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
            embedded.invalidateArea(left)
            embedded.flushRedraw()
            assertNull(requests.single())
            requests.clear()
            embedded.frameRetained(1.0, null, ::draw)
            fill = blue
            embedded.invalidateArea(left)
            embedded.flushRedraw()
            val update = assertNotNull(requests.single())
            requests.clear()
            embedded.frameRetained(1.0, update, ::draw)
            assertEquals(update, embedded.lastPaint?.area)
            assertEquals(1, embedded.lastPaint?.skipped)
            assertEquals("persistent", embedded.targets.hitAt(right.center)?.id)
            embedded.invalidateArea(right)
            embedded.flushRedraw()
            assertNotNull(requests.removeLast())
            embedded.frameRetained(1.0, update, ::draw) // another expose got there first
            embedded.flushRedraw()
            assertNull(requests.single(), "Uncovered dirt must get a complete replacement")
        } finally { embedded.close() }
    }

    @Test fun movingOrRemovingAChildWithoutACanvasPlaceholderIncludesItsOldAndNewPlane() {
        var box: Rect? = left
        var shown = false
        var moves = 0
        var disposals = 0
        surface.installNativeViews {
            object : NativeContainer {
                override val platform = NativeViewPlatform.APPKIT
                override val handle: COpaquePointer get() = error("fake plane")
                override val focused = false
                override fun place(area: Rect, visible: Rect, density: Double) {
                    assertEquals(box, visible)
                    moves++
                }
                override fun show(visible: Boolean) { shown = visible }
                override fun returnFocus() {}
                override fun close() { assertFalse(shown) }
            }
        }
        val child = NativeViewHost {
            object : NativeView {
                override fun layout(layout: NativeViewLayout) {}
                override fun close() { disposals++ }
            }
        }
        body = { box?.let { nativeView("child", "Child", child, it) } }
        surface.enableSemantics()
        paint()
        paint()
        requests.clear()
        assertTrue(shown)
        assertEquals(1, moves)
        box = right
        surface.invalidateObserved(left)
        val area = assertNotNull(issued())
        area.includes(left)
        area.includes(right)
        assertEquals(1, moves)
        paint(area)
        assertEquals(2, moves)
        assertEquals(right, surface.semantics.nodes.single().info.at)
        assertEquals("child", surface.targets.hitAt(right.center)?.id)
        box = null
        surface.invalidateObserved(left)
        val removed = assertNotNull(issued())
        removed.includes(right)
        assertTrue(shown)
        paint(removed)
        assertFalse(shown)
        assertTrue(surface.targets.isEmpty())
        assertTrue(surface.semantics.nodes.isEmpty())
        assertEquals(1, disposals)
        child.close()
    }

    @Test fun anObserverCanBroadenBeforeSubmissionAndANewWriteDuringPaintIsNotLost() {
        var broaden = false
        var duringPaint = false
        body = {
            if (layoutOnly) {
                if (broaden) surface.expandDamage() else surface.expandDamage(right)
            } else if (duringPaint) {
                duringPaint = false
                surface.invalidateObserved(right)
            }
            fill(left, red)
            fill(right, blue)
        }
        paint()
        surface.invalidateObserved(left)
        val update = assertNotNull(issued())
        update.includes(left)
        update.includes(right)
        duringPaint = true
        paint(update)
        assertTrue(surface.needsFrame)
        broaden = true
        assertNull(issued())
        paint()
        assertFalse(surface.needsFrame)
        surface.invalidateObserved(left)
        window.closed()
        surface.flushRedraw()
        assertTrue(requests.isEmpty())
        assertNull(surface.lastPaint)
    }

    @Test fun anEmbeddedClickCannotUseTheOldSubjectBetweenAnObservationAndItsPaint() {
        val calls = mutableListOf<String>()
        val embedded = Surface(peer, object : SurfaceContent {
            override fun release(at: Pt) { fail("unpaired document release") }
        })
        fun draw(value: String) = embedded.frameRetained(1.0, null) { hits, hover, down ->
            val scene = Scene(TestCanvas(), palette, 1.0, hits, hover, down)
            embedded.describe(scene, bounds) {
                scene.fill(bounds, white)
                scene.item("item", left, "Open", subject = value) { calls += value }
            }
        }
        try {
            draw("old")
            embedded.press(left.center)
            embedded.invalidateObserved(left)
            embedded.release(left.center)
            assertFalse(embedded.pressed)
            embedded.press(left.center)
            draw("new")
            embedded.release(left.center)
            assertTrue(calls.isEmpty())
            embedded.press(left.center)
            embedded.release(left.center)
            assertEquals(listOf("new"), calls)
        } finally { embedded.close() }
    }

    @Test fun readerFieldWritesCanRefreshAnotherObservedRegion() {
        val field = TextField("editable", "Editable") { surface.invalidateObserved(right) }
        body = {
            window.field(this, field, left)
            label(field.text, right)
        }
        surface.enableSemantics()
        paint()
        requests.clear()
        val node = surface.semantics.nodes.single()
        assertTrue(surface.perform(node.serial, Act.SET_TEXT, "new value"))
        val local = assertNotNull(issued())
        local.includes(left)
        local.includes(right)
        assertTrue(paint(local).partial)
        assertEquals("new value", surface.semantics.nodes.single().info.value)
        assertNull(surface.editing)
    }
}
