@file:OptIn(kotlinx.cinterop.ExperimentalForeignApi::class)

package io.github.hshevin.marki

import io.github.hshevin.marki.design.*
import kotlinx.cinterop.COpaquePointer
import kotlin.test.*

class NativeViewHostTest {
    private val bounds = Rect(0.0, 0.0, 260.0, 160.0)
    private val area = Rect(0.0, 0.0, 130.0, 60.0)
    private var creations = 0
    private var closed = 0
    private var visible = false
    private val sizes = mutableListOf<NativeViewLayout>()
    private val parents = mutableListOf<NativeViewParent>()
    private val planes = mutableListOf<Plane>()

    private class Plane : NativeContainer {
        override val platform = NativeViewPlatform.APPKIT
        override val handle: COpaquePointer get() = error("A fake child never needs the native handle")
        override var focused = false
        var closed = false
        var shown = false
        var moves = 0
        lateinit var full: Rect
        lateinit var part: Rect
        override fun place(area: Rect, visible: Rect, density: Double) {
            assertFalse(closed)
            moves++
            full = area
            part = visible
        }
        override fun show(visible: Boolean) {
            assertFalse(closed)
            shown = visible
        }
        override fun returnFocus() { focused = false }
        override fun close() {
            assertFalse(closed)
            assertFalse(shown)
            assertFalse(focused)
            closed = true
        }
    }

    private val host = NativeViewHost { parent ->
        creations++
        parents += parent
        val plane = planes.last()
        object : NativeView {
            override val focusable = true
            override fun layout(layout: NativeViewLayout) { sizes += layout }
            override fun visibility(visible: Boolean) { this@NativeViewHostTest.visible = visible }
            override fun focus(): Boolean {
                plane.focused = plane.shown
                return plane.focused
            }
            override fun close() {
                assertFalse(plane.closed)
                closed++
            }
        }
    }

    private fun surface() = Surface(object : SurfacePeer {
        override fun redraw() {}
        override fun edit(token: Int, field: TextField, box: Rect, style: FieldStyle) = true
        override fun place(box: Rect, style: FieldStyle) {}
        override fun endEdit(): String? = null
        override fun copy(text: String) = false
    }, object : SurfaceContent {}).also {
        it.installNativeViews { Plane().also(planes::add) }
        it.enableSemantics()
    }

    private fun Surface.draw(scale: Double = 1.0, prelayout: Boolean = false, body: Scene.() -> Unit) {
        val paint = { hits: MutableList<Hit>, hover: String?, down: String? ->
            val scene = Scene(TestCanvas(), palette, scale, hits, hover, down)
            scene.layoutOnly = prelayout
            describe(scene, bounds) { scene.body() }
        }
        if (prelayout) layout(paint) else frame(scale, paint)
    }

    @Test fun aCancelledDeclarationNeverMountsAChildOrHidesAnEarlierSibling() {
        val surface = surface()
        val owner = UiState(surface, animate = false)
        val cancelled = NativeViewHost { fail("a cancelled request reached the native factory") }
        try {
            surface.draw {
                nativeView("earlier", "Earlier", host, area)
                owner.paint(this, bounds, Theme(false)) {
                    nativeView("withdrawn", "Withdrawn", cancelled, Size(height = 50.0))
                    custom("cancel", Size(height = 12.0)) {
                        modal()
                        owner.clear()
                    }
                }
            }
            assertEquals(1, creations)
            assertTrue(visible)
            assertEquals(1, planes.size)
        } finally { owner.clear(); surface.close() }
    }

    @Test fun clearingBetweenFramesDetachesTheLiveChildAndRejectsItsOldReaderAction() {
        val view = surface()
        val owner = UiState(view, animate = false)
        fun draw() = view.draw {
            owner.paint(this, bounds, Theme(false)) {
                nativeView("child", "Child", host, Size(height = 48.0))
            }
        }
        try {
            draw()
            draw()
            val old = view.semantics.nodes.single { it.info.id == "child" }.serial
            assertTrue(host.requestFocus())
            val first = planes.last()
            owner.clear()
            assertFalse(first.focused)
            assertTrue(first.closed)
            assertFalse(parents.last().attached)
            assertEquals(NativeViewState.DETACHED, host.state)
            assertFalse(view.perform(old, Act.FOCUS))
            draw()
            draw()
            assertEquals(NativeViewState.VISIBLE, host.state)
            assertFalse(view.perform(old, Act.FOCUS))
            assertTrue(host.requestFocus())
        } finally { owner.clear(); view.close() }
    }

    @Test fun aFailedFrameMustStillReleaseAnExplicitlyRetiredEditorAndChild() {
        val view = surface()
        val owner = UiState(view, animate = false)
        val field = TextField("editor", "Editor")
        try {
            view.draw {
                owner.paint(this, bounds, Theme(false)) {
                    textField(field)
                    nativeView("child", "Child", host, Size(height = 48.0))
                }
            }
            view.focus(field)
            assertSame(field, view.editing)
            assertEquals(NativeViewState.VISIBLE, host.state)
            assertFailsWith<IllegalArgumentException> {
                view.draw {
                    owner.clear()
                    throw IllegalArgumentException("unrelated page failed")
                }
            }
            assertNull(view.editing)
            assertEquals(NativeViewState.DETACHED, host.state)
            assertTrue(planes.last().closed)
        } finally { owner.clear(); view.close() }
    }

    @Test fun theSourceChildCanWithdrawItsDestinationWhileMovingBetweenSurfaces() {
        val source = surface()
        val target = surface()
        val page = UiState(target, animate = false)
        var attached = 0
        val child = NativeViewHost {
            attached++
            object : NativeView {
                override fun layout(layout: NativeViewLayout) {}
                override fun close() = page.clear()
            }
        }
        try {
            source.draw { nativeView("child", "Child", child, area) }
            assertEquals(NativeViewState.VISIBLE, child.state)
            target.draw {
                page.paint(this, bounds, Theme(false)) {
                    nativeView("child", "Child", child, Size(height = 48.0))
                }
            }
            assertEquals(1, attached)
            assertEquals(NativeViewState.DETACHED, child.state)
            assertTrue(target.semantics.nodes.isEmpty())
            assertTrue(planes.all { it.closed })
        } finally { target.close(); source.close() }
    }

    @Test fun clippingPreservesFullCoordinatesAndOnlyRealFramesCanCreateOrDispose() {
        val view = surface()
        fun draw(scale: Double, left: Double = -16.0, prelayout: Boolean = false) = view.draw(scale, prelayout) {
            inside(Rect(32.0, 20.0, 100.0, 36.0)) {
                nativeView("preview", "Document", host, area.translate(left, -8.0))
            }
        }
        draw(1.0, prelayout = true)
        assertEquals(0, creations)
        draw(1.0)
        val plane = planes.single()
        assertEquals(Rect(16.0, 12.0, 130.0, 60.0), plane.full)
        assertEquals(Rect(32.0, 20.0, 100.0, 36.0), plane.part)
        repeat(10) { draw(1.0) }
        assertEquals(1, creations)
        assertEquals(1, plane.moves)
        assertEquals(1, sizes.size)
        assertEquals(plane.part, view.semantics.nodes.single().info.at)
        draw(1.0, -8.0)
        assertEquals(2, plane.moves)
        assertEquals(1, sizes.size)
        draw(1.5, -8.0)
        assertEquals(NativeViewLayout(130.0, 60.0, 1.5, "Document"), sizes.last())
        assertEquals(2, sizes.size)
        view.draw(prelayout = true) {}
        assertEquals(0, closed)
        draw(1.5, -8.0)
        assertTrue(host.requestFocus())
        assertTrue(host.focused)
        assertFalse(view.key(Key("space")))
        draw(1.5, -300.0)
        assertFalse(host.focused)
        assertFalse(visible)
        assertFalse(host.requestFocus())
        draw(1.5)
        assertEquals(1, creations)
        assertTrue(visible)
        view.draw {}
        assertEquals(1, closed)
        assertFalse(parents.single().attached)
        assertFailsWith<IllegalStateException> { parents.single().handle }
        view.close()
        assertEquals(1, closed)
    }

    @Test fun modalOverlayFloatingPanelAndCoverDisableTheChildAndItsReaderAction() {
        val surface = surface()
        fun Scene.child() = nativeView("view", "Page", host, area)
        repeat(2) { surface.draw { child() } }
        val serial = surface.semantics.nodes.single().serial
        assertTrue(surface.perform(serial, Act.FOCUS))
        assertTrue(host.focused)
        surface.draw {
            child()
            modal()
            item("close", area, "Close") {}
        }
        assertEquals(NativeViewState.COVERED, host.state)
        assertFalse(host.focused)
        assertFalse(visible)
        assertFalse(host.requestFocus())
        assertFalse(surface.perform(serial, Act.FOCUS))
        assertEquals("close", surface.semantics.nodes.single().info.id)
        surface.draw { child() }
        assertTrue(visible)
        surface.draw { behind(listOf(Rect(4.0, 4.0, 8.0, 8.0))) { child() } }
        assertFalse(visible)
        surface.draw { child() }
        surface.cover(Rect(200.0, 0.0, 50.0, 80.0))
        assertTrue(visible)
        surface.cover(area)
        assertFalse(visible)
        surface.cover(null)
        assertTrue(visible)
        surface.overlay(Controls {})
        assertFalse(visible)
        surface.overlay(null)
        assertTrue(visible)
        assertEquals(1, creations)
        surface.close()
        assertEquals(1, closed)
    }

    @Test fun transferringTheSameHostToAnotherSurfaceExpiresOnlyTheOriginalLease() {
        val source = surface()
        val destination = surface()
        fun Surface.mount(subject: String) = draw { nativeView("page", "Document", host, area, subject) }
        source.mount("one")
        assertTrue(host.requestFocus())
        destination.mount("one")
        assertEquals(2, creations)
        assertEquals(1, closed)
        assertFalse(parents.first().attached)
        assertTrue(parents.last().attached)
        assertTrue(planes.first().closed)
        source.close()
        assertTrue(visible)
        destination.mount("two")
        assertEquals(3, creations)
        assertEquals(2, closed)
        host.close()
        host.close()
        destination.mount("two")
        assertEquals(NativeViewState.CLOSED, host.state)
        assertEquals(3, closed)
        assertFalse(host.requestFocus())
        destination.close()
    }

    @Test fun offscreenAndTransformedPassesHavePlaceholdersAndNeverOpenAHiddenRuntime() {
        val theme = Theme(false)
        val preview = UiState()
        var reason: NativeViewState? = null
        val content: Ui.() -> Unit = {
            nativeView("note", "Native note", host, Size(height = 52.0)) { reason = it; "Preview" }
        }
        offscreen(260, 160) {
            val scene = Scene(it, theme.palette.colors(), 1.0, mutableListOf(), null, null)
            val info = scene.describeControls { preview.paint(scene, bounds, theme, body = content) }
            assertEquals(Role.STATUS, info.single().role)
        }.close()
        assertEquals(NativeViewState.PREVIEW, reason)
        assertEquals(NativeViewState.DETACHED, host.state)
        val surface = surface()
        val ui = UiState(surface, animate = false)
        fun frame(angle: Double) = offscreen(260, 160) { canvas ->
            surface.frame(1.0) { hits, hover, down ->
                val scene = Scene(canvas, theme.palette.colors(), 1.0, hits, hover, down)
                surface.describe(scene, bounds) {
                    ui.paint(scene, bounds, theme) {
                        motionLayer("layer", MotionPose(rotationDegrees = angle)) { content() }
                    }
                }
            }
        }.close()
        frame(8.0)
        assertEquals(NativeViewState.TRANSFORMED, reason)
        assertEquals(0, creations)
        frame(0.0)
        assertEquals(1, creations)
        frame(8.0)
        assertFalse(visible)
        assertEquals(NativeViewState.TRANSFORMED, host.state)
        frame(0.0)
        assertTrue(visible)
        assertEquals(1, creations)
        surface.close()
    }

    @Test fun unavailableIsStickyUntilRetryAndDuplicateOwnershipIsRejected() {
        val surface = surface()
        var attempts = 0
        val missing = NativeViewHost { attempts++; null }
        fun draw() = surface.draw { nativeView("missing", "Not installed", missing, area) }
        repeat(5) { draw() }
        assertEquals(1, attempts)
        assertEquals(NativeViewState.UNAVAILABLE, missing.state)
        assertTrue(planes.single().closed)
        missing.retry()
        draw()
        assertEquals(2, attempts)
        assertFailsWith<IllegalArgumentException> {
            surface.draw {
                nativeView("1", "First", host, area)
                nativeView("2", "Other", host, area)
            }
        }
        surface.close()
        assertEquals(0, creations)
    }

    @Test fun factoryFailureAndCloseFailureNeverLeaveAnotherNativePlaneOrParentAlive() {
        val surface = surface()
        val bad = NativeViewHost { error("creation failed") }
        assertFailsWith<IllegalStateException> { surface.draw { nativeView("bad", "Failed", bad, area) } }
        assertTrue(planes.single().closed)
        assertEquals(NativeViewState.DETACHED, bad.state)
        val throwing = NativeViewHost {
            object : NativeView {
                override fun layout(layout: NativeViewLayout) {}
                override fun close() { error("release failed") }
            }
        }
        surface.draw {
            nativeView("one", "Failed release", throwing, area)
            nativeView("two", "Another", host, area.translate(0.0, 70.0))
        }
        assertFailsWith<IllegalStateException> { surface.close() }
        assertEquals(1, closed)
        assertTrue(planes.all { it.closed })
        assertFalse(parents.single().attached)
    }
}
