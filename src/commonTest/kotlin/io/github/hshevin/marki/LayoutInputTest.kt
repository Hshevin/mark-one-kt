package io.github.hshevin.marki

import kotlin.test.*

class LayoutInputTest {
    private val style = FieldStyle(false, palette.surface, palette.text)
    private val field = TextField("name", "Name")
    private val other = TextField("notes", "Notes")
    private val calls = mutableListOf<String>()
    private val peer = object : SurfacePeer {
        override fun redraw() {}
        override fun copy(text: String) = false
        override fun edit(token: Int, field: TextField, box: Rect, style: FieldStyle): Boolean {
            calls += "edit ${field.id}"
            return true
        }
        override fun endEdit(): String { calls += "end"; return "typed" }
        override fun place(box: Rect, style: FieldStyle) { calls += "move" }
        override fun showEditor(visible: Boolean) { calls += if (visible) "show" else "hide" }
    }
    private val surface = Surface(peer, object : SurfaceContent {})
    private val grip = Pt(26.0, 43.0)
    private var origin = Pt(20.0, 30.0)

    @Test fun changingLayersCancelsADragEvenWithoutReaderQueriesOrDifferentIds() {
        val bounds = Rect(0.0, 0.0, 180.0, 80.0)
        fun draw(popup: Boolean) = surface.frame(1.0) { hits, over, down ->
            val scene = Scene(TestCanvas(), palette, 1.0, hits, over, down)
            surface.describe(scene, bounds) {
                if (popup) scene.modal()
                scene.drag("grip", bounds, cancel = { calls += "cancel" }, finish = { calls += "finish" }) {
                    calls += "move"
                }
            }
        }
        draw(false)
        surface.press(grip)
        draw(true)
        surface.move(grip)
        draw(false)
        surface.release(grip)
        assertEquals(listOf("move", "cancel"), calls)
        draw(true)
        surface.press(grip)
        draw(true)
        surface.release(grip)
        assertEquals(listOf("move", "cancel", "move", "move", "finish"), calls)
        surface.close()
    }

    @Test fun modalFocusRequiresADeclarationAndStillRespectsAnExternalHostOverlay() {
        val bounds = Rect(0.0, 0.0, 260.0, 180.0)
        fun draw() = surface.frame(1.0) { hits, over, down ->
            val scene = Scene(TestCanvas(), palette, 1.0, hits, over, down)
            surface.describe(scene, bounds) {
                surface.field(scene, field, bounds, style)
                scene.modal()
                surface.field(scene, other, bounds, style)
            }
        }
        draw()
        surface.focus(field, selectAll = true)
        surface.focus(field, bounds, style)
        assertNull(surface.focused)
        surface.overlay(Controls {})
        surface.focus(other, selectAll = true)
        assertNull(surface.focused)
        surface.overlay(null)
        surface.focus(other, selectAll = true)
        assertSame(other, surface.editing)
        surface.cover(bounds)
        assertFalse(surface.key(Key("escape")))
        assertFalse(surface.key(Key("tab")))
        surface.cover(null)
        assertSame(other, surface.editing)
        assertTrue(surface.key(Key("escape")))
        assertNull(surface.focused)
        surface.close()
    }

    @Test fun aModalLayerKeepsLaterSiblingsDrawingWithoutPublishingTheirInput() {
        val canvas = TestCanvas()
        val hits = mutableListOf<Hit>()
        val scene = object : Scene(canvas, palette, 1.0, hits, null, null) {
            fun custom(box: Rect) = register(Hit("custom", box, "Custom", Role.BUTTON))
        }
        val box = Rect(10.0, 10.0, 180.0, 28.0)
        val info = scene.describeControls {
            scene.inputGroup("group") {
                assertTrue(scene.modalLayer {
                    scene.modal()
                    scene.item("selected", box, "Selected", role = Role.BUTTON) {}
                })
                assertFalse(scene.modalLayer {
                    scene.clearControls()
                    scene.label("Still painted", box)
                    scene.item("paint", box, "Still painted", role = Role.BUTTON) {}
                    scene.shield("shade", box)
                    scene.passiveArea("raw", box)
                    scene.drag("drag", box) {}
                    scene.custom(box)
                    scene.describe(ControlInfo("extra", box, "Extra", Role.TEXT, offscreen = true))
                    val at = assertNotNull(surface.field(scene, field, box, style))
                    scene.controls.fieldHit(field, at) {}
                    assertFalse(surface.declares(field))
                })
            }
            scene.item("host", box, "Host", role = Role.BUTTON) {}
        }
        assertTrue("Still painted" in canvas.labels)
        assertEquals(listOf("selected", "host"), hits.map { it.id })
        assertEquals(listOf("selected", "host"), info.map { it.id })
        assertEquals("group", hits.first().subject)
        assertNull(hits.last().subject)
        surface.close()
    }

    @Test fun aNewModalCanReplaceAPreviousLayerAndAnAbortedGroupRestoresTheHost() {
        val bounds = Rect(0.0, 0.0, 260.0, 190.0)
        val box = bounds.copy(h = 30.0)
        surface.enableSemantics()
        surface.frame(1.0) { hits, hover, down ->
            val scene = Scene(TestCanvas(), palette, 1.0, hits, hover, down)
            surface.describe(scene, bounds) {
                assertFailsWith<IllegalStateException> {
                    scene.inputGroup("outer") {
                        assertTrue(scene.modalLayer {
                            scene.modal()
                            surface.field(scene, field, box, style)
                        })
                        assertTrue(scene.modalLayer {
                            scene.modal()
                            surface.field(scene, other, box, style)
                        })
                        error("abort")
                    }
                }
                scene.item("host", box, "Host", role = Role.BUTTON) {}
            }
        }
        assertFalse(surface.declares(field))
        assertTrue(surface.declares(other))
        assertEquals(listOf(other.id, "host"), surface.semantics.nodes.map { it.info.id })
        surface.close()
    }

    private fun frame(covered: Boolean = false, removed: Boolean = false, subject: String = "one") {
        val outer = Rect(0.0, 0.0, 800.0, 600.0)
        surface.frame(2.0) { hits, over, down ->
            val scene = Scene(TestCanvas(), palette, 2.0, hits, over, down)
            surface.describe(scene, outer) {
                scene.inside(Rect(origin.x, origin.y, 300.0, 200.0)) {
                    assertEquals(origin, scene.offset)
                    scene.scope(subject) {
                        scene.layoutDrag("grip", Rect(0.0, 0.0, 100.0, 24.0), "Move",
                            { calls += "cancel" }, { calls += "finish" }) { calls += it.x.toString() }
                    }
                    scene.drag("plain", Rect(120.0, 0.0, 100.0, 24.0)) {}
                    scene.behind(if (covered) listOf(Rect(90.0, 38.0, 50.0, 60.0)) else emptyList()) {
                        scene.inside(Rect(10.0, 30.0, 200.0, 80.0)) {
                            if (!removed) {
                                val at = surface.field(scene, field, Rect(5.0, 10.0, 90.0, 25.0), style)
                                if (at != null) scene.controls.fieldHit(field, at) { surface.focus(field) }
                            }
                        }
                    }
                    surface.field(scene, other, Rect(15.0, 122.0, 140.0, 24.0), style)
                }
            }
        }
    }

    @Test fun passiveBackgroundIsClippedScopedAndLeavesChildActivationAndSemanticsAlone() {
        val controls = Controls {}.apply { enableSemantics() }
        val scene = controls.scene(TestCanvas(), palette, 2.0)
        val box = Rect(20.0, 30.0, 120.0, 60.0)
        controls.describe(scene, box) {
            scene.shield("behind", box) { fail("lower hit received a click") }
            scene.inside(box) {
                scene.scope("layer") {
                    scene.passiveArea("raw", Rect(-10.0, -5.0, 190.0, 55.0))
                    scene.item("press", Rect(5.0, 5.0, 40.0, 25.0), "Press", role = Role.BUTTON) { calls += "press" }
                }
            }
        }
        val raw = controls.hits.single { it.id == "raw" }
        assertEquals("layer", raw.subject)
        assertEquals(Rect(20.0, 30.0, 120.0, 50.0), raw.at)
        assertTrue(raw.passive)
        assertFalse(controls.press(raw.at.center))
        assertEquals("press", controls.semantics.nodes.single().info.id)
        assertTrue(controls.press(grip))
        controls.release(grip)
        assertEquals(listOf("press"), calls)
    }

    @Test fun registrationIsLocalToThisLayoutAndEvenACoveredFocusIsClearedByAModal() {
        val bounds = Rect(0.0, 0.0, 200.0, 80.0)
        frame()
        assertTrue(surface.declares(field))
        assertFalse(surface.declares(TextField(field.id, field.label)))
        frame(covered = true)
        assertFalse(surface.declares(field))
        frame()
        surface.focus(field)
        frame(covered = true)
        assertTrue(surface.declares(field))
        surface.frame(1.0) { hits, over, down ->
            val scene = Scene(TestCanvas(), palette, 1.0, hits, over, down)
            surface.describe(scene, bounds) {
                assertFalse(surface.declares(field))
                scene.behind(listOf(bounds)) { surface.field(scene, field, bounds, style) }
                surface.field(scene, other, bounds, style)
                assertTrue(surface.declares(field))
                assertTrue(surface.declares(other))
                scene.modal()
                assertFalse(surface.declares(field))
                assertFalse(surface.declares(other))
            }
        }
        assertNull(surface.editing)
        surface.close()
    }

    @Test fun placementIsSurfaceLocalClippedAndOnlyAvailableDuringEditing() {
        val explicit = Rect(70.0, 8.0, 90.0, 20.0)
        surface.focus(field, explicit, style)
        assertEquals(explicit, surface.editingBounds)
        frame()
        assertEquals(Rect(35.0, 70.0, 90.0, 25.0), surface.editingBounds)
        origin = Pt(750.0, 30.0)
        frame()
        assertEquals(Rect(765.0, 70.0, 35.0, 25.0), surface.editingBounds)
        surface.finishText()
        assertNull(surface.editingBounds)
        surface.close()
    }

    @Test fun layoutDragKeepsOriginalCoordinatesAndEditorThroughCancelBlurAndRelease() {
        frame()
        surface.focus(field)
        surface.press(grip)
        origin = Pt(130.0, 20.0)
        frame()
        surface.move(Pt(80.0, 60.0))
        assertTrue(surface.key(Key("escape")))
        surface.release(grip)
        assertSame(field, surface.editing)
        assertEquals(listOf("edit name", "6.0", "move", "60.0", "cancel"), calls)
        calls.clear()
        val next = origin + Pt(4.0, 10.0)
        surface.press(next)
        surface.blur()
        surface.press(next)
        frame(subject = "replacement")
        surface.release(next)
        surface.press(next)
        surface.release(next)
        assertEquals(listOf("4.0", "cancel", "4.0", "cancel", "4.0", "4.0", "finish"), calls)
        assertSame(field, surface.editing)
        surface.press(origin + Pt(150.0, 10.0))
        assertNull(surface.editing)
        assertEquals("end", calls.last())
        surface.close()
    }

    @Test fun overlayMasksEditorAndRetiresActionsWithoutDetachingUntilRealRemoval() {
        surface.enableSemantics()
        frame()
        surface.focus(field)
        frame()
        val old = surface.semantics.nodes.single { it.info.id == "name" }
        assertTrue(old.info.nativeEditor)
        assertEquals(Rect(35.0, 70.0, 90.0, 25.0), old.info.at)
        frame(covered = true)
        frame(covered = true)
        assertSame(field, surface.editing)
        assertFalse(surface.perform(old.serial, Act.FOCUS))
        assertTrue(surface.targets.none { it.id == "name" })
        assertEquals(listOf("plain", "notes"), surface.semantics.nodes.map { it.info.id })
        frame()
        val restored = surface.semantics.nodes.single { it.info.id == "name" }
        assertNotEquals(old.serial, restored.serial)
        assertTrue(restored.info.nativeEditor)
        assertEquals(listOf("edit name", "hide", "show"), calls)
        frame(covered = true)
        frame(covered = true, removed = true)
        assertNull(surface.focused)
        assertEquals("typed", field.text)
        assertEquals(listOf("edit name", "hide", "show", "hide", "end"), calls)
        surface.close()
    }

    @Test fun tabSkipsTheMaskedFieldEvenWhenItWasFocused() {
        frame()
        surface.focus(field)
        frame(covered = true)
        assertTrue(surface.key(Key("tab")))
        assertSame(other, surface.editing)
        frame(covered = true)
        assertTrue(surface.key(Key("tab", shift = true)))
        assertSame(other, surface.editing)
        frame()
        assertTrue(surface.key(Key("tab", shift = true)))
        assertSame(field, surface.editing)
        surface.close()
    }
}
