package io.github.hshevin.marki.design

import io.github.hshevin.marki.*
import kotlin.math.abs
import kotlin.test.*

class GroupMotionTest {
    private val black = Rgba(0, 0, 0)
    private val white = Rgba(255, 255, 255)
    private val theme = Theme(false, palette = Scheme.light.copy(background = black))
    private val panel = Rect(0.0, 0.0, 144.0, 112.0)
    private val events = mutableListOf<String>()
    private var time = 0L
    private var composing = false
    private val host = Surface(object : SurfacePeer {
        override fun redraw() {}
        override val composing get() = this@GroupMotionTest.composing
        override fun edit(token: Int, field: TextField, box: Rect, style: FieldStyle): Boolean {
            events += "open"
            return true
        }
        override fun place(box: Rect, style: FieldStyle) { events += "place" }
        override fun endEdit(): String? { events += "end"; return null }
        override fun copy(text: String) = false
    }, object : SurfaceContent {})
    private val ui = UiState(MotionClock { time }, host)

    private fun frame(
        density: Int = 1, style: Theme = theme, view: UiState = ui, body: Ui.() -> Unit,
    ): RasterImage {
        host.enableSemantics()
        val scale = density.toDouble()
        return offscreen(144 * density, 112 * density, scale) { canvas ->
            host.frame(scale) { hits, hover, down ->
                val scene = Scene(canvas, style.palette.colors(), scale, hits, hover, down)
                host.describe(scene, panel) { view.paint(scene, panel, style, body = body) }
            }
        }
    }
    private fun node(name: String) = host.semantics.nodes.single { it.info.id == name }
    private fun click(point: Pt) {
        host.press(point)
        host.release(point)
    }

    @Test fun oneAlphaForOverlappingChildrenAndOnlyPixelsSurviveExitAndReversal() {
        var declarations = 0
        var clicks = 0
        fun sheet(open: Boolean) = frame(2) {
            animatedVisibility("card", open, enter = fadeIn(100) + slideIn(16, tween(100)), exit = fadeOut(100)) {
                declarations++
                custom("actions", Size(height = 40.0)) { at ->
                    fill(Rect(0.0, 0.0, 95.0, at.h), white)
                    fill(Rect(50.0, 0.0, 94.0, at.h), white)
                    hit("action", at, "Action") { clicks++ }
                }
            }
        }
        sheet(false).close()
        assertEquals(0, declarations)
        sheet(true).use { assertEquals(black, it.pixel(24, 44)) }
        assertTrue(host.targets.isEmpty())
        assertTrue(host.semantics.nodes.isEmpty())
        time = 50
        sheet(true).use {
            val a = it.pixel(24, 44).r
            assertTrue(a in 125..130, "half opacity $a")
            assertEquals(a, it.pixel(128, 44).r, "overlap must not be composited twice")
            assertEquals(black, it.pixel(24, 10))
        }
        val action = node("action")
        assertEquals(8.0, action.info.at.top)
        val point = Pt(10.0, 40.0)
        click(Pt(10.0, 5.0))
        assertEquals(0, clicks)
        click(point)
        assertEquals(1, clicks)
        host.press(point)
        val count = declarations
        sheet(false).use { assertTrue(it.pixel(24, 44).r in 125..130) }
        host.release(point)
        assertTrue(host.targets.isEmpty())
        assertFalse(host.perform(action.serial, Act.PRESS))
        time = 100
        sheet(false).use { assertTrue(it.pixel(24, 44).r in 61..66) }
        assertEquals(count, declarations)
        assertEquals(1, clicks)
        sheet(true).use { assertTrue(it.pixel(24, 44).r in 61..66) }
        assertNotEquals(action.serial, node("action").serial)
        time = 210
        sheet(true).use { assertEquals(white, it.pixel(24, 44)) }
        assertEquals(0.0, node("action").info.at.top)
        sheet(false).close()
        time += 100
        sheet(false).use { assertEquals(black, it.pixel(24, 44)) }
        assertTrue(host.targets.isEmpty())
        host.close()
    }

    @Test fun rotatedAndNestedControlsUseExactHitsAndLocalDragCoordinates() {
        var invocations = 0
        val dragPoints = mutableListOf<Pt>()
        frame {
            motionLayer("outer", MotionPose(x = 20.0, y = 24.0, scale = .8), Size(width = 80.0)) {
                motionLayer("inner", MotionPose(rotationDegrees = 45.0), Size(width = 80.0)) {
                    custom("tile", Size(height = 40.0)) { at ->
                        fill(at, white)
                        hit("action", at) { invocations++ }
                        drag("grab", Rect(0.0, 0.0, 20.0, 40.0)) { dragPoints += it }
                    }
                }
            }
        }.use { image ->
            assertEquals(white, image.pixel(60, 44))
            assertEquals(black, image.pixel(30, 14))
            for (y in 0 until 100 step 3) for (x in 0 until 120 step 3) {
                val color = image.pixel(x, y).r
                val point = Pt(x + .5, y + .5)
                if (color == 0 || color == 255) {
                    assertEquals(color == 255, host.targets.hitAt(point) != null, "pixel at $point")
                }
            }
        }
        val area = node("action").info.at
        assertEquals(60.0, area.centerX, 1e-6)
        assertEquals(44.0, area.centerY, 1e-6)
        val corner = Pt(area.right - 3.0, area.top + 3.0)
        assertTrue(area.contains(corner))
        assertNull(host.targets.hitAt(corner))
        click(corner)
        click(area.center)
        assertEquals(1, invocations)
        val grab = area.center + Affine.rotation(kotlin.math.PI / 4).map(Pt(-22.0, 8.0)) * .8
        assertEquals("grab", host.targets.hitAt(grab)?.id)
        click(grab)
        assertTrue(dragPoints.size >= 2)
        assertEquals(18.0, dragPoints.first().x, 1e-6)
        assertEquals(28.0, dragPoints.last().y, 1e-6)
        host.close()
    }

    @Test fun layoutUsesIntermediateChildSizeAndRestoresRealEditorWithoutRestartingIme() {
        val field = TextField("name", "Name", "中")
        fun paint(width: Double, pose: MotionPose, show: Boolean = true) = frame {
            animatedVisibility("group", show) {
                motionLayer("layer", pose) {
                    animatedLayout("resize", tween(100), Size(width = width)) { textField(field) }
                }
            }
        }.close()
        paint(96.0, MotionPose.Identity)
        val firstWidth = node("name").info.at.w
        assertTrue(host.perform(node("name").serial, Act.FOCUS))
        composing = true
        val move = MotionPose(.3, x = 4.0, y = 12.0, scale = .9, rotationDegrees = 10.0)
        paint(136.0, move)
        time = 50
        paint(136.0, move)
        val middle = node("name").info.at
        assertEquals(firstWidth + 20, middle.w, 1e-5)
        assertEquals(middle, host.editingBounds)
        assertSame(field, host.editing)
        assertEquals(1, events.count { it == "open" })
        assertFalse("end" in events)
        assertTrue("place" in events)
        paint(136.0, move, false)
        assertEquals(1, events.count { it == "end" })
        assertTrue(host.semantics.nodes.isEmpty())
        assertNull(host.editing)
        host.close()
    }

    @Test fun reducedMotionUnsubscribesHiddenGroupsAndCannotBeOverriddenByAChildTheme() {
        val progress = MotionValue(0.0, MotionClock { time })
        var seen = -1.0
        val reduced = theme.copy(motion = Motion(reduced = true))
        fun draw(open: Boolean, style: Theme) = frame(style = style) {
            themed(theme) {
                animatedVisibility("region", open, animateInitially = true) {
                    seen = motion.sample(progress)
                    button("button", "Visible") {}
                }
            }
        }.close()
        draw(true, theme)
        assertTrue(host.targets.isEmpty())
        assertEquals(1, progress.subscriptions)
        progress.animateTo(1.0)
        draw(true, reduced)
        assertEquals(1.0, seen)
        assertNotNull(node("button"))
        draw(false, reduced)
        assertTrue(host.targets.isEmpty())
        assertEquals(0, progress.subscriptions)
        draw(true, theme)
        assertTrue(abs(seen) < 1e-8)
        assertEquals(1, progress.subscriptions)
        host.close()
        assertEquals(0, progress.subscriptions)
    }

    @Test fun layoutRefreshNeverReplacesTheExitBitmapAndReducedModeDiscardsIt() {
        var show = true
        var ink = white
        val body: Ui.() -> Unit = {
            animatedVisibility("sheet", show) { custom("color", Size(height = 60.0)) { fill(it, ink) } }
        }
        frame(body = body).close()
        ink = Rgba(255, 0, 0)
        host.layout { hits, over, down ->
            val scene = Scene(MeasuredCanvas(), palette, 1.0, hits, over, down)
            scene.layoutOnly = true
            host.describe(scene, panel) { ui.paint(scene, panel, theme, body = body) }
        }
        show = false
        frame(body = body).use { assertEquals(white, it.pixel(8, 8)) }
        frame(style = theme.copy(motion = Motion(reduced = true)), body = body).use {
            assertEquals(black, it.pixel(8, 8))
        }
        frame(body = body).use { assertEquals(black, it.pixel(8, 8)) }
        host.close()
    }

    @Test fun hiddenDragCannotResumeEvenWhenTheSameIdReturnsBeforeRelease() {
        var moves = 0
        var cancels = 0
        var finishes = 0
        fun draw(visible: Boolean) = frame {
            animatedVisibility("sheet", visible, enter = fadeIn(0)) {
                custom("track", Size(height = 48.0)) {
                    drag("handle", it, cancel = { cancels++ }, finish = { finishes++ }) { moves++ }
                }
            }
        }.close()
        val point = Pt(18.0, 16.0)
        draw(true)
        host.press(point)
        assertEquals(1, moves)
        draw(false)
        host.move(point)
        draw(true)
        host.move(point)
        host.release(point)
        assertEquals(1, moves)
        assertEquals(1, cancels)
        assertEquals(0, finishes)
        host.press(point)
        draw(false)
        draw(true)
        host.release(point)
        assertEquals(2, cancels)
        assertEquals(0, finishes)
        host.close()
    }

    @Test fun hiddenExplicitLayerCannotKeepAnEditorAndFailureDisposesDependencies() {
        val field = TextField("native", "Name")
        val progress = MotionValue(1.0, MotionClock { time })
        fun draw(opacity: Double) = frame {
            motionLayer("inner", MotionPose(opacity = opacity)) { textField(field) }
        }.close()
        draw(1.0)
        assertTrue(host.perform(node("native").serial, Act.FOCUS))
        assertSame(field, host.editing)
        draw(0.0)
        assertNull(host.editing)
        assertTrue(host.semantics.nodes.isEmpty())
        assertTrue(host.targets.isEmpty())
        val failure = IllegalStateException("failed drawing")
        val caught = assertFailsWith<IllegalStateException> {
            frame {
                motion.sample(progress)
                animatedVisibility("sheet", true) {
                    custom("bad", Size(height = 32.0)) { throw failure }
                }
            }.close()
        }
        assertSame(failure, caught)
        assertEquals(0, progress.subscriptions)
        assertFailsWith<IllegalStateException> { frame { progress.snapTo(.5) }.close() }
        assertEquals(1.0, progress.value)
        draw(1.0)
        assertNotNull(node("native"))
        host.close()
    }
}
