package io.github.hshevin.marki

import kotlin.test.*

/** Different native desktop grids, multiple surfaces and unavailable positioning without a display. */
class DockWindowsTest {
    private val children = mutableListOf<Peer>()
    private val main = Peer(DesktopFrame(Rect(-1800.0, -300.0, 780.0, 600.0), 2.0, order = 3))
    private var failCreation = false
    private var childLimit = Int.MAX_VALUE
    private var endings = 0
    private var onEnd: () -> Unit = {}
    private val input = TextField("value", "Name", "initial", onEnd = { endings++; onEnd() })
    private lateinit var workspace: Workspace
    private val work = Rect(30.0, 46.0, 720.0, 536.0)

    private inner class Peer(var location: DesktopFrame?) : WindowPeer, DesktopWindow {
        override val desktop get() = this
        var frameReads = 0
        override val frame get() = location.also { frameReads++ }
        lateinit var window: Window
        var activations = 0
        var closes = 0
        var painted = 0
        override fun screen(point: Pt) = when {
            location == null -> null
            point.x < 0 -> DesktopScreen(Rect(-2400.0, -600.0, 2400.0, 1600.0), 2.0)
            else -> DesktopScreen(Rect(0.0, -180.0, 1600.0, 1100.0), 1.25)
        }
        override fun place(at: Rect): Boolean {
            val screen = screen(at.topLeft) ?: return false
            location = DesktopFrame(screen.fit(at), screen.unitsPerPoint)
            return true
        }
        override fun openChild(options: WindowOptions, at: Rect, create: (Window) -> WindowContent): Window? {
            if (failCreation || children.size >= childLimit) return null
            val child = Peer(location)
            child.place(at)
            child.window = Window(options, child, create)
            children += child
            return child.window
        }
        override fun activate() { activations++ }
        override fun redraw() {}
        override fun copy(text: String) = false
        override fun paste() = null
        override fun chooseFile(title: String) = null
        override fun confirm(message: String, accept: String, cancel: String) = false
        override fun edit(token: Int, field: TextField, box: Rect, style: FieldStyle) = true
        override fun place(box: Rect, style: FieldStyle) {}
        override fun endEdit() = "confirmed"
        override fun requestClose() {
            if (window.mayClose(CloseReason.WINDOW)) { closes++; window.closed() }
        }
        fun draw() {
            val box = location?.bounds ?: Rect(0.0, 0.0, 780.0, 600.0)
            window.paint(TestCanvas(), box.copy(x = 0.0, y = 0.0), location?.unitsPerPoint ?: 1.0, false)
            painted++
        }
        fun drag(id: String, to: Pt, finish: Boolean) {
            val at = window.surface.targets.single { it.id.endsWith("/drag/$id") }.at.center
            window.surface.press(at)
            window.surface.move(to)
            draw()
            if (finish) window.surface.release(to)
        }
    }

    @AfterTest fun closeTestWindows() {
        // These peers have no native parent to destroy retired children when the root closes.
        for (child in children.toList()) child.window.closed()
    }

    private fun start(native: Boolean = true, inputEvents: SurfaceContent? = null, other: TextField? = null) {
        main.window = Window(options, main) { window ->
            workspace = window.workspace("desk", docking = DockOptions(nativeWindows = native)) {
                center { _, _ -> }
                panel("tools", "Tools", Dock.left(170.0), input = inputEvents) { scene, _ ->
                    this.window!!.field(scene, input, Rect(5.0, 4.0, 115.0, 25.0))
                }
                panel("layers", "Layers", Dock.right()) { scene, _ ->
                    if (other != null) this.window!!.field(scene, other, Rect(5.0, 4.0, 115.0, 25.0))
                }
                panel("props", "Properties", Dock.Tab("layers")) { _, _ -> }
            }
            object : WindowContent by workspace {
                override fun paint(scene: Scene, bounds: Rect) = workspace.paint(scene, work)
            }
        }
        main.draw()
    }

    @Test fun localMotionDoesNotQueryTheNativeWindowStack() {
        start()
        main.drag("props", Pt(360.0, 250.0), true)
        assertTrue(workspace.isFloating("props"))
        assertEquals(0, main.frameReads)
        main.window.closed()
    }

    @Test fun capturedDragCrossesOriginAndDpiWithoutMovingAnythingUntilRelease() {
        start()
        val point = Pt(1130.0, 270.0)
        val before = workspace.save()
        main.drag("props", point, false)
        assertEquals(before, workspace.save())
        assertEquals("独立窗口", workspace.drag?.preview?.label)
        assertTrue(children.isEmpty())
        main.window.surface.blur()
        assertEquals(before, workspace.save())
        main.drag("props", point, true)
        assertTrue(workspace.isDetached("props"))
        val child = children.single()
        child.draw()
        val global = main.location!!.toDesktop(point)
        assertEquals(1.25, child.location!!.unitsPerPoint)
        val local = child.location!!.toLocal(global)
        assertEquals(16.0, local.y)
        assertTrue(local.x in 0.0..child.location!!.bounds.w)
        val saved = workspace.save()
        val returnPoint = child.location!!.toLocal(main.location!!.toDesktop(Pt(work.x + 2, work.centerY)))
        child.drag("props", returnPoint, false)
        assertEquals("停靠到左侧", workspace.drag?.preview?.label)
        assertEquals(0, workspace.drag?.preview?.window)
        assertEquals(saved, workspace.save())
        assertTrue(child.window.surface.key(Key("escape")))
        assertEquals(saved, workspace.save())
        child.drag("props", returnPoint, true)
        assertFalse(workspace.isDetached("props"))
        assertTrue(main.activations > 0)
        assertEquals(listOf("props"), (workspace.layout.root as DockSplit).pane.panels())
        child.window.requestClose()
        assertTrue(workspace.isOpen("props"), "late close of a retired host must not remove the redocked panel")
        main.window.closed()
    }

    @Test fun movingBackAndForthCanMergeTabsIntoASecondNativeWindow() {
        start()
        assertTrue(workspace.detach("layers"))
        val a = children.single()
        a.place(Rect(100.0, 10.0, 360.0, 300.0))
        a.draw()
        assertTrue(workspace.detach("props"))
        val b = children.last()
        b.place(Rect(800.0, 50.0, 300.0, 240.0))
        b.draw()
        val to = b.location!!.toLocal(a.location!!.toDesktop(Pt(150.0, 120.0)))
        b.drag("props", to, true)
        assertEquals(1, workspace.layout.detached.size)
        assertEquals(listOf("layers", "props"), workspace.layout.tabs("layers")?.ids)
        a.draw()
        assertEquals(1, a.window.surface.targets.count { it.id.endsWith("drag/props") })
        val current = workspace.save()
        assertEquals(a.location!!.bounds, decodeLayout(current)!!.detached.single().bounds)
        a.window.requestClose()
        assertFalse(workspace.isOpen("props"))
        assertFalse(workspace.isOpen("layers"))
        assertTrue(workspace.restore(current))
        assertEquals(3, children.size)
        b.window.requestClose()
        assertTrue(workspace.isDetached("layers"))
        assertTrue(workspace.isDetached("props"))
        main.window.closed()
    }

    @Test fun unsupportedPositionsAndNativeCreationFailureHaveExplicitFallbacks() {
        main.location = null
        start()
        val before = workspace.save()
        failCreation = true
        assertFalse(workspace.detach("tools"))
        assertEquals(before, workspace.save())
        failCreation = false
        main.drag("props", Pt(900.0, 200.0), true)
        assertTrue(workspace.isDetached("props"))
        val saved = workspace.save()
        assertTrue(workspace.dock("props", Dock.Tab("tools")))
        assertFalse(workspace.isDetached("props"))
        val embedded = Workspace("embedded", {}, docking = DockOptions()) {
            panel("props", "Properties") { _, _ -> }
        }
        assertTrue(embedded.restore(saved))
        assertTrue(embedded.isOpen("props"))
        assertFalse(embedded.canDetach)
        assertFalse(embedded.isDetached("props"))
        assertFalse(embedded.isFloating("props"))
        assertFalse(embedded.detach("props"))
        main.window.closed()
    }

    @Test fun commandsActivateTheReceivingHostEvenWithoutGlobalCoordinates() {
        main.location = null
        start()
        assertTrue(workspace.detach("props"))
        val child = children.single()
        assertTrue(workspace.dock("tools", Dock.Tab("props")))
        assertEquals(1, child.activations)
        assertTrue(workspace.dock("tools", Dock.left()))
        assertEquals(1, main.activations)
        assertTrue(workspace.dock("props", Dock.Tab("layers")))
        assertEquals(2, main.activations)
        assertFalse(workspace.isDetached("props"))
        main.window.closed()
    }

    @Test fun reparentingCancelsTheOriginalGestureAndRoutesInputToTheNewClient() {
        val events = mutableListOf<Any>()
        start(inputEvents = object : SurfaceContent {
            override fun press(at: Pt, clicks: Int, shift: Boolean, middle: Boolean, hit: Hit?) { events += at }
            override fun release(at: Pt) { events += "released" }
            override fun cancel() { events += "cancel" }
            override fun blur() { events += "blur" }
            override fun key(event: Key): Boolean { events += event.name; return true }
            override fun wheel(at: Pt, dx: Double, dy: Double, zoom: Boolean) { events.add(listOf(at, dx, dy, zoom)) }
        })
        val down = work.topLeft + Pt(80.0, 120.0)
        main.window.surface.press(down)
        assertTrue(workspace.detach("tools"))
        main.window.surface.release(down)
        val child = children.single()
        child.draw()
        child.window.surface.wheel(Pt(20.0, 150.0), 3.0, 4.0, zoom = true)
        child.window.surface.press(Pt(30.0, 100.0))
        child.window.surface.release(Pt(900.0, -10.0))
        assertTrue(child.window.surface.key(Key("k")))
        assertEquals(listOf<Any>(Pt(80.0, 88.0), "cancel", "blur", listOf(Pt(20.0, 118.0), 3.0, 4.0, true),
            Pt(30.0, 68.0), "released", "k"), events)
        main.window.closed()
    }

    @Test fun fieldCommandsAndContextFollowThePanelIntoItsOwnWindow() {
        val commands = mutableListOf<Key>()
        val menus = mutableListOf<Pt>()
        start(inputEvents = object : SurfaceContent {
            override fun fieldKey(field: TextField, event: Key): Boolean {
                assertSame(input, field)
                commands += event
                return true
            }
            override fun context(at: Pt, hit: Hit?): Boolean { menus += at; return true }
        })
        try {
            main.window.focus(input)
            assertTrue(main.window.surface.key(Key("enter")))
            assertTrue(workspace.detach("tools"))
            val child = children.single()
            child.draw()
            child.window.focus(input, selectAll = true)
            assertFalse(main.window.surface.key(Key("enter")))
            assertTrue(child.window.surface.key(Key("enter", shift = true)))
            assertSame(input, child.window.surface.editing)
            assertTrue(child.window.surface.context(Pt(30.0, 100.0)))
            assertEquals(listOf(Key("enter"), Key("enter", shift = true)), commands)
            assertEquals(listOf(Pt(30.0, 68.0)), menus)
        } finally { main.window.closed() }
    }

    @Test fun windowFactoryDefaultsToLockedEvenWithACapableDesktopPeer() {
        val original = DockLayout(detached = listOf(DockFrame(1, work, DockTabs(listOf("tools"))))).encode()
        main.window = Window(options, main) { window ->
            window.workspace("fixed") {
                panel("tools", "Tools", Dock.left()) { scene, _ ->
                    this.window!!.field(scene, input, Rect(6.0, 6.0, 110.0, 26.0))
                }
            }.also {
                workspace = it
                assertFalse(it.restore(original))
            }
        }
        main.draw()
        assertFalse(workspace.canDetach)
        assertFalse(workspace.detach("tools"))
        assertFalse(workspace.restore(original))
        assertFalse(main.window.surface.key(Key("f2")))
        assertTrue(main.window.surface.key(Key("tab")))
        assertSame(input, main.window.surface.editing)
        assertTrue(main.window.surface.targets.none { it.track != null })
        main.window.surface.press(Pt(50.0, 12.0))
        main.window.surface.move(Pt(1000.0, 400.0))
        main.window.surface.release(Pt(1000.0, 400.0))
        assertTrue(children.isEmpty())
        main.window.closed()
    }

    @Test fun explicitSingleWindowModeNeverCreatesNativeHosts() {
        start(native = false)
        main.drag("layers", Pt(1100.0, 250.0), true)
        assertFalse(workspace.canDetach)
        assertFalse(workspace.isDetached("layers"))
        assertTrue(workspace.isFloating("layers"))
        assertTrue(children.isEmpty())
        main.window.closed()
    }

    @Test fun draggingAnOverlappingPanelOrAnInactiveTabNeverTransfersTheWrongEdit() {
        start()
        main.window.focus(input)
        main.draw()
        assertTrue(workspace.dock("layers", Dock.Floating(Rect(0.0, 0.0, 280.0, 220.0))))
        main.draw()
        assertSame(input, main.window.surface.editing)
        assertTrue(workspace.detach("layers"))
        main.draw()
        assertEquals(0, endings)
        assertSame(input, main.window.surface.editing)
        workspace.dock("props", Dock.Tab("tools"))
        workspace.show("tools")
        main.draw()
        assertTrue(workspace.detach("props"))
        assertEquals(0, endings)
        assertSame(input, main.window.surface.editing)
        main.window.closed()
    }

    @Test fun aFieldEndCallbackCanInvalidateTheMoveBeforeTheNewHostIsCreated() {
        start()
        main.window.focus(input)
        assertSame(input, main.window.surface.editing)
        onEnd = { workspace.close("tools") }
        assertFalse(workspace.detach("tools"))
        assertEquals("confirmed", input.text)
        assertEquals(1, endings)
        assertFalse(workspace.isOpen("tools"))
        assertTrue(children.isEmpty())
        main.window.closed()
    }

    @Test fun resettingTheOriginalLayoutInsideOnEndAlsoCancelsTheMove() {
        start()
        main.window.focus(input)
        onEnd = workspace::reset
        assertFalse(workspace.detach("tools"))
        assertTrue(workspace.isOpen("tools"))
        assertTrue(children.isEmpty())
        main.window.closed()
    }

    @Test fun aModalAfterThePanelClearsTheSourceBeforeAnEditorCanBeTransferred() {
        start()
        val surface = main.window.surface
        main.window.focus(input)
        // An input-only layout refresh does not yet arrange or remove the native editor.
        surface.layout { hits, hover, pressed ->
            val scene = Scene(TestCanvas(), palette, 1.0, hits, hover, pressed)
            surface.describe(scene, work) {
                workspace.paint(scene, work)
                assertTrue(surface.declares(input))
                scene.modal()
            }
        }
        assertSame(input, surface.editing)
        assertFalse(surface.declares(input))
        assertTrue(workspace.detach("tools"))
        assertEquals(0, endings, "The workspace no longer owns this editor")
        children.single().draw()
        main.draw()
        assertEquals(1, endings)
        assertNull(children.single().window.surface.focused)
        main.window.closed()
    }

    internal fun swapEditors(pump: (() -> Boolean) -> Unit) {
        val other = TextField("other", "Layer", "B")
        start(other = other)
        assertTrue(workspace.detach("layers"))
        val child = children.single()
        main.draw()
        child.draw()
        main.window.focus(input)
        child.window.focus(other)
        main.draw()
        child.draw()
        assertSame(input, main.window.surface.editing)
        assertSame(other, child.window.surface.editing)
        val frame = workspace.layout.detached.single()
        val layout = DockLayout(
            root = DockSplit(DockSide.RIGHT, 240.0, DockTabs(listOf("layers")), DockCenter),
            detached = listOf(frame.copy(root = DockTabs(listOf("tools")))), closed = setOf("props"))
        assertTrue(workspace.restore(layout.encode()))
        assertEquals("confirmed", input.text)
        assertEquals("confirmed", other.text)
        assertNull(main.window.surface.editing)
        assertNull(child.window.surface.editing)
        child.draw()
        main.draw()
        pump { main.window.surface.editing === other && child.window.surface.editing === input }
        main.window.closed()
        child.window.closed()
    }

    internal fun restoreDuringCreation(pump: (() -> Boolean) -> Unit) {
        val first = DockFrame(1, work, DockTabs(listOf("tools")))
        val second = DockFrame(2, work, DockTabs(listOf("layers")))
        val single = DockLayout(detached = listOf(first)).encode()
        val both = DockLayout(detached = listOf(first, second)).encode()
        var saved = ""
        fun open(discard: Boolean) {
            main.window = Window(options, main) { window ->
                workspace = window.workspace("startup", docking = DockOptions()) {
                    panel("tools", "Tools", Dock.left()) { _, _ -> }
                    panel("layers", "Layers") { _, _ -> }
                }
                saved = workspace.save()
                assertTrue(workspace.restore(single))
                assertTrue(workspace.restore(both))
                assertTrue(children.isEmpty())
                if (discard) workspace.closed()
                workspace
            }
        }
        open(discard = true)
        var done = false
        main.window.after(20) { done = true }
        pump { done }
        assertTrue(children.isEmpty(), "No late openings for a discarded workspace in a live window")
        main.window.closed()

        childLimit = 1
        open(discard = false)
        pump { children.firstOrNull()?.closes == 1 }
        assertEquals(saved, workspace.save(), "A failed second child must restore a fully hosted layout")
        assertFalse(workspace.isDetached("tools"))
        assertFalse(workspace.isDetached("layers"))
        assertEquals(1, children.size)
        main.window.closed()
    }
}
