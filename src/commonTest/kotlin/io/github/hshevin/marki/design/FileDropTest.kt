package io.github.hshevin.marki.design

import io.github.hshevin.marki.*
import kotlin.test.*

class FileDropTest {
    private val drags = mutableListOf<List<String>>()
    private var completion: ((Boolean) -> Unit)? = null
    private val peer = object : WindowPeer {
        override fun startFileDrag(paths: List<String>, image: RasterImage?, ended: (Boolean) -> Unit): Boolean {
            completion = ended
            return drags.add(paths)
        }
        override fun edit(token: Int, field: TextField, box: Rect, style: FieldStyle) = false
        override fun place(box: Rect, style: FieldStyle) {}
        override fun endEdit() = null
        override fun redraw() {}
        override fun copy(text: String) = false
        override fun paste(): String? = null
        override fun chooseFile(title: String): String? = null
        override fun confirm(message: String, accept: String, cancel: String) = false
        override fun requestClose() {}
    }
    private val paths = listOf("/file")
    private val point = Pt(12.0, 12.0)
    private var body: Ui.() -> Unit = {}
    private val window = Window(options, peer) { DesignSystem().content(it) { body() } }
    private val surface get() = window.surface
    private fun paint() = window.paint(MeasuredCanvas(), Rect(0.0, 0.0, 320.0, 200.0), 1.0, false)
    @AfterTest fun close() = window.closed()

    @Test fun dragThresholdPreservesClicksAndReleasesCapture() {
        var clicks = 0
        var reads = 0
        var finished = false
        var present = true
        body = {
            if (present) fileDragSource("source", paths = { reads++; paths }, onEnd = { finished = it }) {
                button("open", "Open") { clicks++ }
            }
        }
        paint()
        assertFalse(window.startFileDrag(paths))
        surface.press(point)
        surface.move(point + Pt(3.0, 2.0))
        surface.release(point)
        assertEquals(1, clicks)
        surface.press(point, clicks = 2)
        surface.release(point)
        assertEquals(2, clicks)
        assertEquals(0, reads)
        surface.press(point)
        surface.move(point + Pt(6.0, 0.0))
        assertFalse(surface.pressed)
        assertNull(surface.pressedId)
        assertEquals(listOf(paths), drags)
        surface.release(point)
        assertEquals(2, clicks)
        present = false
        paint()
        completion!!(true)
        assertTrue(finished)
        present = true
        paint()
        surface.press(point)
        surface.release(point)
        assertEquals(3, clicks)
    }

    @Test fun changedSourceCannotStartAndClosedSourceIgnoresResult() {
        var key = "one"
        var callbacks = 0
        body = {
            fileDragSource("row", { listOf("/$key") }, subject = key, onEnd = { callbacks++ }) {
                text("name", key)
            }
        }
        paint()
        surface.press(point)
        key = "two"
        window.invalidate()
        surface.move(Pt(24.0, 12.0))
        assertTrue(drags.isEmpty())
        surface.release(point)
        surface.press(point)
        surface.move(Pt(24.0, 12.0))
        assertEquals(listOf("/two"), drags.single())
        window.closed()
        completion!!(false)
        assertEquals(0, callbacks)
    }

    @Test fun windowFallbackOnlyReceivesUnclaimedPositions() {
        val log = mutableListOf<String>()
        val host = Window(options, peer) { owner ->
            val ui = UiState(owner, animate = false)
            object : FileWindowContent {
                override fun openFiles(paths: List<String>) = log.add("window")
                override fun paint(scene: Scene, bounds: Rect) = ui.paint(scene, bounds, Theme(false)) {
                    fileDropTarget("card", onDrop = { log.add("card"); false }) { text("name", "Tablet") }
                }
            }
        }
        try {
            host.paint(MeasuredCanvas(), Rect(0.0, 0.0, 320.0, 200.0), 1.0, false)
            val other = Pt(30.0, 100.0)
            assertTrue(host.surface.files.update(paths, point, host.fileContent))
            assertFalse(host.dropFiles(paths, point))
            assertEquals(listOf("card"), log)
            assertTrue(host.surface.files.update(paths, other, host.fileContent))
            assertTrue(host.dropFiles(paths, other))
            assertTrue(host.dropFiles(paths, other, direct = true))
            assertFalse(host.dropFiles(paths, point, direct = true))
            assertEquals(listOf("card", "window", "window", "card"), log)
        } finally { host.closed() }
    }

    @Test fun nestedDisabledAndModal() {
        var inner = true
        var dialog = false
        val log = mutableListOf<String>()
        body = {
            fileDropTarget("outer", onDrop = { log.add("outer") }) {
                fileDropTarget("inner", enabled = inner, onDrop = { log.add("inner") }) {
                    button("pick", "Choose") {}
                }
            }
            dialog("modal", dialog, "Confirm", onDismiss = {}) { text("wait", "Wait") }
        }
        surface.enableSemantics()
        paint()
        assertFalse(surface.semantics.nodes.any { it.info.id in listOf("inner", "outer") })
        assertTrue(surface.fileDrag(paths, point))
        assertTrue(surface.dropFiles(paths, point))
        inner = false
        paint()
        assertTrue(surface.fileDrag(paths, point))
        assertTrue(surface.dropFiles(paths, point))
        assertEquals(listOf("inner", "outer"), log)
        assertTrue(surface.fileDrag(paths, point))
        surface.overlay(Controls({}))
        assertNull(surface.files.hover)
        assertFalse(surface.fileDrag(paths, point))
        surface.overlay(null)
        dialog = true
        paint()
        assertFalse(surface.fileDrag(paths, point))
    }

    @Test fun replacementExitAndCancel() {
        var device = "a"
        var highlighted = false
        body = {
            region("cards", device) {
                fileDropTarget("slot", subject = device, onDrop = { error("stale") }) { over ->
                    highlighted = over
                    text("name", device)
                }
            }
        }
        paint()
        assertTrue(surface.fileDrag(paths, point))
        paint()
        assertTrue(highlighted)
        device = "b"
        window.invalidate()
        assertFalse(surface.fileDrag(paths, point))
        assertFalse(surface.dropFiles(paths, point))
        paint()
        assertFalse(highlighted)
        assertTrue(surface.fileDrag(paths, point))
        surface.fileDragExited()
        assertNull(surface.files.hover)
        assertTrue(surface.fileDrag(paths, point))
        assertTrue(surface.key(Key("escape")))
        assertFalse(surface.dropFiles(paths, point))
        assertTrue(surface.fileDrag(paths, point))
        surface.cancelPointer()
        assertFalse(surface.dropFiles(paths, point))
        assertNull(surface.files.hover)
    }

    @Test fun clippedScrollUsesVisibleRow() {
        val scroll = ScrollState()
        val rows = mutableListOf<Int>()
        body = {
            scrollArea("list", "Devices", scroll, Size(height = 60.0)) {
                repeat(6) { index ->
                    fileDropTarget("target$index", size = Size(height = 40.0), onDrop = { rows.add(index) }) {
                        text("name$index", "Device $index")
                    }
                }
            }
        }
        paint()
        assertFalse(surface.fileDrag(paths, Pt(12.0, 64.0)))
        assertTrue(surface.fileDrag(paths, point))
        scroll.scrollTo(80.0)
        paint()
        assertNull(surface.files.hover)
        assertFalse(surface.dropFiles(paths, point))
        assertTrue(surface.fileDrag(paths, point))
        assertTrue(surface.dropFiles(paths, point))
        assertEquals(listOf(2), rows)
    }
}
