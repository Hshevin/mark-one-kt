package io.github.hshevin.marki

import kotlin.test.*

/** A modal belongs to one panel on one surface, independent of the order of the dock leaves. */
class WorkspaceModalTest {
    private val bounds = Rect(0.0, 0.0, 840.0, 600.0)

    private class Peer : WindowPeer {
        override fun redraw() {}
        override fun edit(token: Int, field: TextField, box: Rect, style: FieldStyle) = true
        override fun place(box: Rect, style: FieldStyle) {}
        override fun endEdit() = null
        override fun copy(text: String) = false
        override fun paste() = null
        override fun chooseFile(title: String) = null
        override fun confirm(message: String, accept: String, cancel: String) = false
        override fun requestClose() {}
    }

    private inner class Desk(dock: Dock, customizable: Boolean, toolsInput: Boolean = true) {
        var calls = 0
        var chosen = 0
        var menu: MenuSession? = null
        var modalField: TextField? = null
        var toolsPaints = 0
        var centerPaints = 0
        val field = TextField("outside-field", "Outside field")
        val events = mutableListOf<String>()
        lateinit var workspace: Workspace
        val window = Window(options, Peer()) { host ->
            workspace = host.workspace("editor", docking = if (customizable) DockOptions() else null) {
                center(input = Input("center")) { scene, box ->
                    centerPaints++
                    scene.item("outside", box.copy(h = 46.0), "Run", role = Role.BUTTON) { calls++ }
                    host.field(scene, field, Rect(15.0, 60.0, 140.0, 30.0))
                }
                panel("tools", "Tools", dock, input = if (toolsInput) Input("tools") else null) { scene, box ->
                    toolsPaints++
                    val anchor = box.copy(h = 32.0)
                    scene.item("actions", anchor, "Actions", role = Role.BUTTON, action = ::show)
                    modalField?.let {
                        scene.modal()
                        host.field(scene, it, anchor)
                    }
                    menu?.paint(scene, "popup", "Options", anchor, box, { menu = null }, host::invalidate)
                }
            }
            workspace
        }
        val surface get() = window.surface

        fun show() {
            menu = MenuSession(listOf(MenuEntry("choice", "Choose") { chosen++ }))
            window.invalidate()
        }

        private inner class Input(val id: String) : SurfaceContent {
            override fun fieldKey(field: TextField, event: Key): Boolean {
                events += "field $id ${field.id} ${event.name}"
                return true
            }
            override fun key(event: Key): Boolean {
                events += "key $id ${event.name}"
                if (id == "tools") menu?.let { return it.key(event, { menu = null }, window::invalidate) }
                return true
            }
            override fun keyUp(event: Key) { events += "up $id ${event.name}" }
            override fun press(at: Pt, clicks: Int, shift: Boolean, middle: Boolean, hit: Hit?) { events += "press $id" }
            override fun drag(at: Pt) { events += "drag $id" }
            override fun release(at: Pt) { events += "release $id" }
            override fun cancel() { events += "cancel $id" }
            override fun blur() { events += "blur $id" }
            override fun wheel(at: Pt, dx: Double, dy: Double, zoom: Boolean) { events += "wheel $id" }
        }

        fun draw() {
            val a = toolsPaints
            val b = centerPaints
            window.paint(TestCanvas(), bounds, 1.5, false)
            assertEquals(a + 1, toolsPaints)
            assertEquals(b + 1, centerPaints)
        }

        fun node(id: String) = surface.semantics.nodes.single { it.info.id == id }

        fun click(point: Pt) {
            surface.press(point)
            surface.release(point)
        }

        fun open() {
            click(node("actions").info.at.center)
            draw()
            assertTrue(surface.semantics.nodes.any { it.info.role == Role.MENU })
        }
    }

    @Test fun onlyTheModalPanelReceivesItsOwnFieldCommands() {
        for (customizable in listOf(false, true)) for (dock in listOf(Dock.left(260.0), Dock.right(260.0))) {
            val desk = Desk(dock, customizable)
            try {
                with(desk) {
                    draw()
                    val page = TextField("page", "Page", "1")
                    modalField = page
                    window.invalidate()
                    window.focus(page, selectAll = true)
                    assertSame(page, surface.editing)
                    window.focus(field, selectAll = true)
                    assertSame(page, surface.editing)
                    assertTrue(surface.key(Key("enter")))
                    assertEquals(listOf("field tools page enter"), events)
                    show()
                    assertTrue(surface.key(Key("escape")))
                    assertNull(menu)
                    assertEquals(1, events.count { it.startsWith("field ") })
                }
            } finally { desk.window.closed() }
        }
    }

    @Test fun aProgrammaticallyFocusedFieldUsesItsOwnPanelAndNeverHandlesAnOpenMenuKey() {
        for (customizable in listOf(false, true)) {
            val desk = Desk(Dock.right(260.0), customizable)
            try {
                with(desk) {
                    draw()
                    window.focus(field)
                    assertTrue(surface.key(Key("enter", shift = true)))
                    assertEquals(listOf("field center outside-field enter"), events)
                    assertSame(field, surface.editing)
                    show()
                    assertTrue(surface.key(Key("escape")))
                    assertNull(menu)
                    assertEquals(1, events.count { it.startsWith("field ") })
                }
            } finally { desk.window.closed() }
        }
    }

    @Test fun neitherThePreviousSerialNorCoordinatesCanInvokeASiblingUnderAMenu() {
        for (mode in listOf(false, true)) for (dock in listOf(Dock.left(260.0), Dock.right(260.0))) {
            val desk = Desk(dock, mode)
            try {
                with(desk) {
                    surface.enableSemantics()
                    draw()
                    val outside = node("outside")
                    val oldField = node(field.id)
                    open()
                    val pressed = surface.perform(outside.serial, Act.PRESS)
                    click(outside.info.at.center)
                    assertEquals(0, calls, "customizable=$mode dock=$dock")
                    assertFalse(pressed)
                    assertFalse(surface.perform(oldField.serial, Act.SET_TEXT, "stale"))
                    assertFalse(surface.declares(field))
                    assertTrue(surface.targets.none { it.id == "outside" || it.id == field.id || "/dock/" in it.id })
                    assertEquals(setOf("popup", "popup-close", "choice"), surface.semantics.nodes.map { it.info.id }.toSet())
                    assertTrue(surface.key(Key("escape")))
                    draw()
                    assertNull(menu)
                    assertTrue(surface.declares(field))
                    assertNotEquals(outside.serial, node("outside").serial)
                    assertFalse(surface.perform(outside.serial, Act.PRESS))
                    click(outside.info.at.center)
                    assertEquals(1, calls)
                }
            } finally { desk.window.closed() }
        }
    }

    @Test fun middleWheelKeysAndAnOutsideGestureRespectTheModalOwnerAndResumeAfterDismissal() {
        val desk = Desk(Dock.right(260.0), true)
        try {
            with(desk) {
                surface.enableSemantics()
                draw()
                val outside = Pt(120.0, 220.0)
                val inside = Pt(690.0, 174.0)
                open()
                events.clear()
                for (middle in listOf(false, true)) {
                    surface.press(outside, middle = middle)
                    surface.move(inside)
                    surface.release(inside, middle)
                }
                surface.wheel(outside, 1.0, 2.0, true)
                assertTrue(events.isEmpty())
                surface.wheel(inside, 0.0, 1.0)
                assertTrue(surface.key(Key("f2")))
                surface.keyUp(Key("f2"))
                assertEquals(listOf("wheel tools", "key tools f2", "up tools f2"), events)
                draw()
                assertNotNull(node("popup"))
                assertTrue(surface.key(Key("down")))
                assertTrue(surface.key(Key("enter")))
                assertEquals(1, chosen)
                draw()
                events.clear()
                surface.press(outside, middle = true)
                surface.move(inside)
                surface.release(inside, middle = true)
                surface.wheel(outside, 3.0, 4.0)
                assertEquals(listOf("press center", "drag center", "release center", "wheel center"), events)
            }
        } finally { desk.window.closed() }
    }

    @Test fun appearingModalRevokesACapturedGestureAndPressedKeysWithoutNeedingSemantics() {
        val desk = Desk(Dock.left(260.0), false)
        try {
            with(desk) {
                draw()
                val p = Pt(550.0, 220.0)
                surface.press(p)
                assertTrue(surface.key(Key("q")))
                show()
                draw()
                surface.move(p)
                surface.release(p)
                surface.keyUp(Key("q"))
                assertEquals(listOf("press center", "key center q", "cancel center", "blur center"), events)
                assertTrue(surface.key(Key("escape")))
                assertEquals("key tools escape", events.last())
                draw()
                click(p)
                assertEquals("release center", events.last())
            }
        } finally { desk.window.closed() }
    }

    @Test fun aModalWithoutAnInputDelegateNeverFallsThroughToAnotherPanel() {
        val desk = Desk(Dock.left(260.0), true, toolsInput = false)
        try {
            with(desk) {
                surface.enableSemantics()
                draw()
                window.focus(field)
                assertSame(field, surface.editing)
                show()
                draw()
                assertNull(surface.editing)
                assertFalse(surface.declares(field))
                window.focus(field)
                assertNull(surface.focused)
                surface.key(Key("f2"))
                surface.key(Key("tab"))
                surface.wheel(Pt(600.0, 260.0), 3.0, 4.0)
                assertTrue(events.isEmpty())
                assertTrue(surface.perform(node("popup").serial, Act.DISMISS))
                draw()
                assertTrue(surface.key(Key("tab")))
                assertSame(field, surface.editing)
            }
        } finally { desk.window.closed() }
    }

    @Test fun openingAModalDuringATabDragRetiresTheCaptureWithoutCommittingThePreview() {
        val desk = Desk(Dock.left(260.0), true)
        try {
            with(desk) {
                draw()
                val before = workspace.save()
                val handle = surface.targets.single { it.id == "editor/dock/drag/tools" }
                val point = Pt(560.0, 250.0)
                surface.press(handle.at.center)
                surface.move(point)
                assertTrue(workspace.dragging)
                show()
                draw()
                assertFalse(surface.pressed)
                assertFalse(workspace.dragging)
                surface.release(point)
                assertEquals(before, workspace.save())
                assertTrue(surface.key(Key("escape")))
                assertNull(menu)
            }
        } finally { desk.window.closed() }
    }

    @Test fun inputBeforeTheNextFrameCannotOpenADockMenuOrScrollTheNeighbor() {
        val desk = Desk(Dock.left(260.0), true)
        try {
            with(desk) {
                surface.enableSemantics()
                draw()
                click(node("actions").info.at.center)
                surface.wheel(Pt(570.0, 340.0), 1.0, 2.0)
                assertTrue(surface.key(Key("f2")))
                draw()
                assertEquals(listOf("key tools f2"), events)
                assertNotNull(node("popup"))
                click(node("choice").info.at.center)
                assertEquals(1, chosen)
            }
        } finally { desk.window.closed() }
    }

    @Test fun anEmbeddedCenterModalAlsoBlocksFloatingChromeAndYieldsToAHigherModal() {
        val calls = mutableListOf<String>()
        var centerModal = true
        var floatModal = false
        class Receiver(val name: String) : SurfaceContent {
            override fun key(event: Key): Boolean { calls += "key $name"; return true }
            override fun wheel(at: Pt, dx: Double, dy: Double, zoom: Boolean) { calls += "wheel $name" }
        }
        val workspace = Workspace("view", {}, docking = DockOptions()) {
            center(input = Receiver("center")) { scene, _ ->
                if (centerModal) scene.modal()
                scene.item("canvas", Rect(18.0, 18.0, 100.0, 42.0), "Canvas", role = Role.BUTTON) {}
            }
            panel("a", "A", Dock.Floating(Rect(300.0, 40.0, 260.0, 210.0)), input = Receiver("floating")) { scene, box ->
                if (floatModal) scene.modal()
                scene.item("floating", box.copy(h = 40.0), "Floating", role = Role.BUTTON) {}
            }
        }
        val surface = Surface(Peer(), workspace)
        fun draw() {
            surface.frame(1.0) { hits, hover, pressed ->
                val scene = Scene(TestCanvas(), palette, 1.0, hits, hover, pressed)
                surface.describe(scene, bounds) { workspace.paint(scene, bounds) }
            }
        }
        try {
            draw()
            assertEquals(listOf("canvas"), surface.targets.map { it.id })
            val point = Pt(360.0, 150.0)
            surface.wheel(point, 1.0, 2.0)
            surface.key(Key("escape"))
            assertEquals(listOf("key center"), calls)
            floatModal = true
            draw()
            assertEquals(listOf("floating"), surface.targets.map { it.id })
            surface.wheel(point, 1.0, 2.0)
            surface.key(Key("f2"))
            assertEquals(listOf("key center", "wheel floating", "key floating"), calls)
            floatModal = false
            centerModal = false
            draw()
            assertTrue(surface.targets.any { it.id.endsWith("/drag/a") })
            assertTrue(surface.targets.any { it.id.endsWith("/size/1") })
            assertTrue(surface.targets.any { it.id == "canvas" })
        } finally {
            surface.close()
            workspace.closed()
        }
    }
}
