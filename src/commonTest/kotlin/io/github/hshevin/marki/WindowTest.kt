package io.github.hshevin.marki

import kotlin.test.*

internal val options = WindowOptions("org.example.kittest", "Kit test", colors = { palette })

class WindowTest {
    private val changes = mutableListOf<String>()
    private val title = TextField("title", "Title") { changes += it }
    private val body = TextField("body", "Body", multiline = true) { changes += it }
    private val at = Rect(5.0, 10.0, 200.0, 26.0)
    private var showTitle = true
    private var redraws = 0
    private var edits = 0
    private var canEdit = true
    private var moved = 0
    private var finishes = 0
    private var closed = 0
    private var accept = false
    private var attempts = 0
    private var duringConfirmation: () -> Unit = {}
    private var observed = ""
    private var token = 0
    private var native = ""
    private var wheel = Pt.ZERO
    private var editorStyle: FieldStyle? = null
    private var select: (String, Boolean) -> String? = { _, _ -> error("unexpected chooser") }
    private var selectFiles: (String) -> List<String>? = { error("unexpected multi-selection") }
    private var printing: (PrintSession) -> PrintResult = { error("unexpected print") }
    private val peer = object : WindowPeer {
        override fun redraw() { redraws++ }
        override fun edit(token: Int, field: TextField, box: Rect, style: FieldStyle): Boolean {
            edits++
            editorStyle = style
            this@WindowTest.token = token
            native = field.text
            return canEdit
        }
        override fun place(box: Rect, style: FieldStyle) { moved++; editorStyle = style }
        override fun endEdit(): String {
            finishes++
            win.surface.changed(token, "stale")
            win.finishText()
            return native
        }
        override fun copy(text: String) = error("unexpected copy")
        override fun paste() = error("unexpected paste")
        override fun print(session: PrintSession) = printing(session)
        override fun chooseSaveDestination(options: SaveFileOptions) =
            select(options.suggestedName, false)?.let { options.selection(it, options.initialType) }
        override fun chooseFile(title: String) = select(title, false)
        override fun chooseFiles(title: String) = selectFiles(title)
        override fun chooseDirectory(title: String) = select(title, true)
        override fun confirm(message: String, accept: String, cancel: String) = error("unexpected dialog")
        override fun requestClose() = error("unexpected close")
    }
    private val win: Window = Window(options, peer) { window ->
        object : WindowContent {
            override fun paint(scene: Scene, bounds: Rect) {
                if (showTitle) window.field(scene, title, at)
                window.field(scene, body, at.translate(0.0, 40.0))
            }
            override fun scroll(at: Pt, by: Pt) { wheel += by }
            override fun mayClose(reason: CloseReason): Boolean {
                attempts++
                assertFalse(window.mayClose(reason))
                observed = title.text
                duringConfirmation()
                return accept
            }
            override fun closed() { closed++ }
        }
    }

    @Test fun hidingDuringCloseRetiresInputAndKeepsTheFrameRequestForRestore() {
        val clock = FakeFrameClock()
        win.surface.installFrameClock(clock)
        win.surface.enableSemantics()
        paint()
        assertTrue(win.surface.semantics.nodes.isNotEmpty())
        win.focus(title)
        native = "committed"
        var ticks = 0
        win.nextFrame { ticks++ }
        duringConfirmation = { assertTrue(win.hide()) }
        assertFalse(win.mayClose(CloseReason.WINDOW))
        assertEquals("committed", title.text)
        assertFalse(win.visible)
        assertTrue(win.surface.semantics.nodes.isEmpty())
        assertNull(clock.pending)
        val before = redraws
        assertTrue(win.hide())
        showTitle = false
        win.invalidate()
        paint()
        assertEquals(before, redraws)
        assertFalse(win.surface.frames.armed)
        win.show()
        win.show()
        assertEquals(before + 1, redraws)
        paint()
        assertEquals(listOf(body.id), win.surface.semantics.nodes.map { it.info.id })
        clock.pulse(100L)
        assertEquals(1, ticks)
        win.closed()
    }

    @Test fun startupAndClosedWindowsIgnorePresentationAndHiddenQuitStillAsks() {
        val reasons = mutableListOf<CloseReason>()
        lateinit var target: Window
        val host = object : WindowPeer by peer {
            override fun requestQuit() {
                if (target.mayClose(CloseReason.QUIT)) target.closed()
            }
        }
        target = Window(WindowOptions("test.background", "Test").startHidden(), host) { window ->
            assertFalse(window.hide())
            window.show()
            window.activate()
            window.requestClose()
            assertFalse(window.visible)
            object : WindowContent {
                override fun paint(scene: Scene, bounds: Rect) = fail("hidden")
                override fun mayClose(reason: CloseReason) = reasons.add(reason)
            }
        }
        assertFailsWith<IllegalArgumentException> { target.requestClose(CloseReason.SESSION_END) }
        target.requestClose(CloseReason.QUIT)
        target.activate()
        target.show()
        target.requestClose()
        assertFalse(target.visible)
        assertFalse(target.hide())
        assertEquals(listOf(CloseReason.QUIT), reasons)
    }

    @Test fun hiddenWindowReturnsWhileAskingAndStaysAfterTheUserCancels() {
        for (foreground in listOf(true, false)) {
            val calls = mutableListOf<String>()
            lateinit var target: Window
            var drawn = 0
            val host = object : WindowPeer by peer {
                override fun redraw() { calls += "redraw" }
                override fun restore(activate: Boolean) {
                    calls += "restore $activate"
                    target.paint(LayoutCanvas, Rect(0.0, 0.0, 400.0, 300.0), 1.0, false)
                }
                override fun confirm(message: String, accept: String, cancel: String): Boolean {
                    assertTrue(target.visible)
                    assertFalse(target.surface.acceptingInput)
                    calls += "confirm"
                    return false
                }
            }
            target = Window(WindowOptions("test.ask", "Test").startHidden(), host) { window ->
                object : WindowContent {
                    override fun paint(scene: Scene, bounds: Rect) { drawn++ }
                    override fun mayClose(reason: CloseReason): Boolean {
                        if (foreground) window.activate() else window.show()
                        return window.confirm("Quit?", "Quit", "Cancel")
                    }
                }
            }
            assertFalse(target.mayClose(CloseReason.QUIT))
            assertEquals(listOf("restore $foreground", "confirm"), calls.filter { it != "redraw" })
            assertTrue(drawn > 0)
            assertTrue(target.visible && target.surface.acceptingInput)
            target.closed()
        }
    }

    @Test fun settingTextReplacesAnActiveEditorWithoutReportingAUserEdit() {
        paint()
        win.focus(title)
        native = "draft"
        val before = edits
        assertTrue(win.setText(title, "a\r\nb"))
        assertEquals("a b", title.text)
        assertEquals("a b", native)
        assertEquals(listOf("draft"), changes.toList())
        assertEquals(before + 1, edits)
        assertSame(title, win.surface.editing)
        win.finishText()
        assertEquals("a b", title.text)
        assertTrue(win.setText(title, ""))
        assertEquals("", title.text)
        assertNull(win.surface.editing)
        val log = TextField("log", "Log", "old", multiline = true, readOnly = true) { fail("A program change") }
        assertTrue(win.setText(log, "one\ntwo"))
        assertEquals("one\ntwo", log.text)
        win.closed()
        assertFalse(win.setText(title, "late"))
        assertEquals("", title.text)
    }

    @Test fun hidingCancelsPointerCaptureButCannotInterruptConfirmation() {
        paint()
        win.surface.press(Pt(300.0, 200.0))
        assertTrue(win.surface.pressed)
        assertTrue(win.hide())
        assertFalse(win.surface.pressed)
        win.closed()

        lateinit var target: Window
        val host = object : WindowPeer by peer {
            override fun confirm(message: String, accept: String, cancel: String): Boolean {
                assertFalse(target.hide())
                return false
            }
        }
        target = Window(options, host) {
            object : WindowContent { override fun paint(scene: Scene, bounds: Rect) {} }
        }
        assertFalse(target.confirm("Confirm", "OK", "Cancel"))
        assertTrue(target.hide())
        target.closed()
    }

    @Test fun childDialogsBlockHidingAndOnlyPresentedChildrenReturn() {
        fun child() = Window(options, peer) {
            object : WindowContent { override fun paint(scene: Scene, bounds: Rect) {} }
        }.also(win::attachChild)
        val first = child()
        val second = child()
        assertTrue(second.hide())
        select = { _, _ ->
            assertFalse(first.hide())
            assertFalse(win.hide())
            null
        }
        first.chooseFile("Open")
        assertTrue(win.hide())
        assertFalse(first.visible)
        val late = child()
        assertFalse(late.visible)
        win.show()
        assertTrue(first.visible && late.visible)
        assertFalse(second.visible)
        listOf(first, second, late, win).forEach { it.closed() }
    }

    @Test fun fileDeliveryIsOptInAndWorksBeforeFirstPaintButNotDuringCloseOrANestedOpen() {
        val batch = listOf("/tmp/one file", "/tmp/二 🌊")
        assertFalse(win.acceptsFiles)
        assertFalse(win.receiveFiles(batch))
        var calls = 0
        val target = Window(options, peer) { window ->
            object : FileWindowContent {
                override fun paint(scene: Scene, bounds: Rect) { fail("unexpected paint") }
                override fun openFiles(paths: List<String>): Boolean {
                    assertEquals(batch, paths)
                    assertFalse(window.receiveFiles(paths))
                    return when (++calls) {
                        1 -> false
                        2 -> error("rejected by host")
                        3 -> true
                        else -> fail("unexpected open")
                    }
                }
                override fun mayClose(reason: CloseReason): Boolean {
                    assertFalse(window.receiveFiles(batch))
                    return true
                }
            }
        }
        assertTrue(target.acceptsFiles)
        assertFalse(target.receiveFiles(emptyList()))
        assertFalse(target.receiveFiles(batch))
        assertFalse(target.receiveFiles(batch))
        assertEquals(0, redraws)
        assertTrue(target.receiveFiles(batch))
        assertEquals(1, redraws)
        assertTrue(target.mayClose(CloseReason.WINDOW))
        assertFalse(target.receiveFiles(batch))
        target.closed()
        assertFalse(target.receiveFiles(batch))
        assertEquals(3, calls)
    }

    internal fun parentDialogs(pump: (() -> Boolean) -> Unit) {
        val options = SaveFileOptions("Save", "draft")
        val document = PrintDocument("Proof", paginate = { 1 }) { _, _ -> fail() }
        var response: ((SaveFileSelection?) -> Unit)? = null
        val borrowed = NativeDialogs(object : DialogPeer {
            override val dialogOwner: Any = peer
            override fun showSave(options: SaveFileOptions, done: (SaveFileSelection?) -> Unit) { response = done }
        })
        val other = NativeDialogs(peer)
        assertTrue(borrowed.chooseSaveFile(options) { fail("Retired owner") })
        assertFalse(win.print(document) { fail() })
        assertFalse(other.chooseSaveFile(options) { fail() })
        assertNull(win.chooseFile("Nested"))
        pump { response != null }
        assertFalse(win.hide())
        borrowed.close()
        assertFalse(other.print(document) { fail() })
        response!!(options.selection("late", -1))
        assertTrue(other.chooseSaveFile(options) { fail() })
        other.close()
        printing = { PrintResult.Cancelled }
        var completed = false
        assertTrue(win.print(document) { completed = it == PrintResult.Cancelled })
        response!!(options.selection("duplicate", -1))
        assertFalse(win.chooseDirectory("nested") { fail() })
        pump { completed }
        win.closed()
    }

    internal fun printCallbacks(pump: (() -> Boolean) -> Unit) {
        val doc = PrintDocument("Test pages", paginate = { 2 }) { _, _ -> fail() }
        var result: PrintResult? = null
        printing = { job ->
            check(job.document === doc)
            check(!win.hide())
            check(!win.chooseFile("busy") { fail() })
            check(!win.print(doc) { fail() })
            PrintResult.Cancelled
        }
        assertTrue(win.print(doc) { result = it })
        assertNull(result)
        assertNull(win.chooseDirectory("busy"))
        pump { result != null }
        assertEquals(PrintResult.Cancelled, result)
        printing = { error("driver unavailable") }
        assertTrue(win.print(doc) { result = it })
        pump { result is PrintResult.Failed }
        assertEquals("driver unavailable", assertIs<PrintResult.Failed>(result).message)
        printing = { job ->
            win.closed()
            check(job.paginate(210.0, 297.0, at) == 0)
            PrintResult.Submitted
        }
        assertTrue(win.print(doc) { fail("Result delivered after window close") })
        var done = false
        MainLoop.post { done = true }
        pump { done }
        assertFalse(win.print(doc) { fail() })
    }

    @Test fun chooseFilesPreservesOrderAndRejectsReentry() {
        val paths = listOf("/目录/z", "/目录/a")
        selectFiles = {
            assertNull(win.chooseFile("busy"))
            assertFalse(win.chooseFiles("nested") { fail() })
            if (it == "open") paths else null
        }
        assertEquals(paths, win.chooseFiles("open"))
        assertNull(win.chooseFiles("cancel"))
    }

    private fun multiPickerCallbacks(pump: (() -> Boolean) -> Unit) {
        val paths = listOf("/目录/z", "/目录/a")
        val results = mutableListOf<List<String>?>()
        selectFiles = {
            check(win.chooseFiles("busy") == null)
            check(!win.chooseFile("busy") { fail() })
            if (it == "close") win.closed()
            if (it == "cancel") null else paths
        }
        assertTrue(win.chooseFiles("open") { results.add(it) })
        assertFalse(win.chooseFiles("queued") { fail() })
        assertNull(win.chooseDirectory("queued"))
        assertTrue(results.isEmpty())
        pump { results.isNotEmpty() }
        assertTrue(win.chooseFiles("cancel") { results.add(it) })
        pump { results.size == 2 }
        assertTrue(win.chooseFiles("close") { results.add(it) })
        var done = false
        MainLoop.post { done = true }
        pump { done }
        assertEquals(listOf(paths, null), results.toList())
        assertFalse(win.chooseFiles("closed") { fail() })
        assertNull(win.chooseFiles("closed"))
    }

    internal fun pickerCallbacks(pump: (() -> Boolean) -> Unit) {
        WindowTest().multiPickerCallbacks(pump)
        val events = mutableListOf<String>()
        var nested = false
        select = { title, directory ->
            events += if (directory) "directory $title" else "file $title"
            nested = win.chooseFile("nested") { events += "nested result" }
            if (directory) "example dir" else null
        }
        assertTrue(win.chooseDirectory("open") { events += "result $it" })
        assertFalse(win.chooseFile("second") { events += "second result" })
        assertNull(win.chooseDirectory("blocked"))
        assertTrue(events.isEmpty())
        pump { events.isNotEmpty() }
        assertFalse(nested)
        assertEquals(listOf("directory open", "result example dir"), events)
        assertTrue(win.chooseFile("cancel") { events += "result $it" })
        pump { events.size > 2 }
        assertEquals(listOf("file cancel", "result null"), events.takeLast(2))
        val save = SaveFileOptions("Save", "文档 1", listOf(SaveFileType("Text", "txt")))
        assertTrue(win.chooseSaveFile(save) { events += "save $it" })
        assertFalse(win.chooseFile("nested") { fail() })
        assertNull(win.chooseSaveFile(save))
        pump { events.size > 4 }
        assertEquals(listOf("file 文档 1.txt", "save null"), events.takeLast(2))
        assertFalse(nested)
        assertTrue(win.chooseDirectory("after close") { events += "stale" })
        win.closed()
        assertFalse(win.chooseFile("closed") { events += "unexpected" })
        var done = false
        MainLoop.post { done = true }
        pump { done }
        assertEquals(6, events.size)

        val closing = WindowTest()
        closing.select = { _, _ -> closing.win.closed(); "expired" }
        assertTrue(closing.win.chooseSaveFile(save) { fail("Save result after close") })
        done = false
        MainLoop.post { done = true }
        pump { done }
        assertFalse(closing.win.chooseSaveFile(save) { fail() })
    }

    @Test fun saveFileProtectsTheChosenNameAcrossNestedModalClose() {
        val file = SaveFileOptions("Save", "a.b", listOf(SaveFileType("Image", "jpg", "jpeg")))
        select = { name, _ ->
            assertEquals("a.b.jpg", name)
            assertNull(win.chooseFile("busy"))
            assertNull(win.chooseSaveFile(file))
            "/tmp/选择.JPEG"
        }
        assertEquals("/tmp/选择.JPEG", win.chooseSaveFile(file))
        select = { _, _ -> win.closed(); "expired" }
        assertNull(win.chooseSaveFile(file))
    }

    @Test fun saveSelectionCarriesTheNativeFormatWithoutInferringItFromThePath() {
        val original = SaveFileType("Editable", "pdf")
        val flat = SaveFileType("Flattened", "pdf")
        val options = SaveFileOptions("Export", "Notes.pdf", listOf(original, flat), initialDirectory = "/tmp/export one")
        val path = "/tmp/export one/chosen:name.PDF"
        assertEquals("/tmp/export one", options.initialDirectory)
        assertSame(flat, options.selection(path, 1).type)
        assertEquals(1, options.selection(path, 1).typeIndex)
        assertNull(options.selection(path, -1).type)
        assertNull(options.selection(path, 2).typeIndex)
        select = { _, _ -> path }
        assertSame(original, win.chooseSaveDestination(options)?.type)
        assertEquals(path, win.chooseSaveFile(options))
        assertFailsWith<IllegalArgumentException> { SaveFileOptions("Save", "a", initialDirectory = "relative") }
    }

    @Test fun saveSuggestionSanitizesBusinessTitlesOnlyAndBoundsUnicodeLength() {
        assertEquals("A_B_C___", suggestedFileName(" A/B:C?*|. "))
        assertEquals("_CON.pdf", suggestedFileName("CON.pdf"))
        assertEquals("_lpt1", suggestedFileName("lpt1"))
        assertEquals("Untitled", suggestedFileName("...  "))
        val clipped = suggestedFileName("z" + "📘".repeat(120))
        assertEquals("z" + "📘".repeat(54), clipped)
        assertEquals("a_b", suggestedFileName("a\u0000b"))
    }

    @Test fun saveTypesSelectAnAliasAndRejectNonBasenamesAndPatterns() {
        val types = mutableListOf(SaveFileType("PNG", "png"), SaveFileType("JPEG", "JPG", "jpeg"))
        val file = SaveFileOptions("Export", "文稿 2.JPEG", types)
        types.clear()
        assertEquals(1, file.initialType)
        assertEquals("文稿 2.JPEG", file.suggestedName)
        assertEquals("文稿 2.png", file.nameFor(file.suggestedName, 0))
        assertEquals("Untitled", SaveFileOptions("Save", "Untitled").suggestedName)
        for (name in listOf("", "..", "dir/file", "C:\\x", "a\u0000b"))
            assertFailsWith<IllegalArgumentException> { SaveFileOptions("Save", name) }
        for (ext in listOf("", ".jpg", "txt;*", "a/b", "foo\u0000"))
            assertFailsWith<IllegalArgumentException> { SaveFileType("Type", ext) }
    }

    private fun paint(scale: Double = 1.0) = win.paint(TestCanvas(), Rect(0.0, 0.0, 500.0, 400.0), scale, false)
    private fun key(name: String, composing: Boolean = false, cmd: Boolean = false) =
        win.surface.key(Key(name, cmd, false, cmd, false), composing)

    @Test fun menuRequestsRefreshStandaloneHitsAndNeverReachBehindAModal() {
        val seen = mutableListOf<String?>()
        var id = "original"
        var modal = false
        val host = Window(options, peer) {
            object : WindowContent {
                override fun paint(scene: Scene, bounds: Rect) {
                    if (modal) scene.modal()
                    scene.item(id, at, id, role = Role.BUTTON) { fail("activated") }
                }
                override fun context(at: Pt, hit: Hit?): Boolean { seen += hit?.id; return true }
            }
        }
        host.paint(TestCanvas(), Rect(0.0, 0.0, 500.0, 400.0), 1.5, false)
        id = "replacement"
        host.invalidate()
        assertTrue(host.surface.context(at.center))
        modal = true
        host.invalidate()
        assertFalse(host.surface.context(at.center))
        assertFalse(host.surface.context(Pt.ZERO))
        modal = false
        host.invalidate()
        assertTrue(host.surface.context(Pt.ZERO))
        assertEquals(listOf("replacement", null), seen)
        host.closed()
    }

    @Test fun openingAModalFocusesOnlyItsOwnFieldsAndRestoresTheUnderlyingOrderAfterDismissal() {
        val calls = mutableListOf<String>()
        val jump = TextField("jump", "Page", "128", onSubmit = { calls += "submit" })
        val other = TextField("second", "Second")
        var visible = false
        val host = Window(options, peer) { window ->
            object : WindowContent {
                override fun paint(scene: Scene, bounds: Rect) {
                    window.field(scene, title, at)
                    if (!visible) return
                    scene.modal()
                    scene.shield("sheet", bounds)
                    window.field(scene, jump, at)
                    window.field(scene, other, at.translate(0.0, 42.0))
                }
                override fun key(event: Key): Boolean {
                    if (event.name != "j") return false
                    visible = true
                    window.invalidate()
                    window.focus(jump, selectAll = true)
                    return true
                }
                override fun fieldKey(field: TextField, event: Key): Boolean {
                    calls += field.id + " " + event.name
                    return event.shift
                }
            }
        }
        val surface = host.surface
        fun draw() = host.paint(TestCanvas(), Rect(0.0, 0.0, 500.0, 320.0), 1.5, false)
        try {
            surface.enableSemantics()
            draw()
            val oldTitle = surface.semantics.nodes.single().serial
            host.focus(title)
            assertTrue(surface.key(Key("j", command = true)))
            assertSame(jump, surface.editing)
            assertTrue(assertNotNull(editorStyle).selectAll)
            assertEquals(2, edits)
            assertFalse(surface.perform(oldTitle, Act.SET_TEXT, "stale"))
            host.focus(title, selectAll = true)
            host.focus(title)
            assertSame(jump, surface.editing)
            assertFalse(surface.key(Key("enter"), composing = true))
            assertTrue(surface.key(Key("enter", shift = true)))
            assertSame(jump, surface.editing)
            assertTrue(surface.key(Key("tab")))
            assertSame(other, surface.editing)
            assertTrue(surface.key(Key("tab", shift = true)))
            assertSame(jump, surface.editing)
            assertTrue(surface.key(Key("enter")))
            assertNull(surface.editing)
            assertTrue(surface.key(Key("tab")))
            assertSame(jump, surface.editing)
            assertTrue(surface.key(Key("escape")))
            assertNull(surface.editing)
            assertEquals(listOf("jump enter", "jump enter", "submit", "jump escape"), calls)
            draw()
            val oldJump = surface.semantics.nodes.single { it.info.id == jump.id }
            visible = false
            host.invalidate()
            assertFalse(surface.perform(oldJump.serial, Act.SET_TEXT, "stale"))
            assertTrue(surface.key(Key("tab")))
            assertSame(title, surface.editing)
            assertEquals("128", jump.text)
        } finally { host.closed() }
    }

    @Test fun fieldCommandsRefreshTheModalAndNeverSubmitARemovedField() {
        var modal = false
        var visible = true
        val field = TextField("search", "Find", onSubmit = { fail("stale submit") })
        val calls = mutableListOf<String>()
        val host = Window(options, peer) { window ->
            object : WindowContent {
                override fun paint(scene: Scene, bounds: Rect) {
                    if (visible) window.field(scene, field, at)
                    if (modal) scene.modal()
                }
                override fun key(event: Key): Boolean { calls += "modal"; return true }
                override fun fieldKey(field: TextField, event: Key): Boolean { calls += field.id; return true }
            }
        }
        host.paint(TestCanvas(), Rect(0.0, 0.0, 500.0, 400.0), 1.0, false)
        host.focus(field)
        assertTrue(host.surface.key(Key("enter")))
        modal = true
        host.invalidate()
        assertTrue(host.surface.key(Key("escape")))
        modal = false
        visible = false
        host.invalidate()
        assertTrue(host.surface.key(Key("enter")))
        assertEquals(listOf("search", "modal"), calls)
        assertFalse(host.isEditing)
        host.closed()
    }

    @Test fun nativeFieldsKeepTheirDescriptionsWhileFocusAndColorsChange() {
        var style = FieldStyle(false, Rgba(33, 33, 33), palette.text, selectAll = true)
        var controls = emptyList<ControlInfo>()
        val host = Window(options, peer) { window ->
            object : WindowContent {
                override fun paint(scene: Scene, bounds: Rect) {
                    controls = scene.describeControls { window.field(scene, title, at, style) }
                }
            }
        }
        fun draw() = host.paint(TestCanvas(), Rect(0.0, 0.0, 500.0, 300.0), 1.0, false)
        draw()
        val field = ControlInfo(title.id, at, title.label, Role.FIELD, value = "")
        assertEquals(field, controls.single())
        assertEquals(title.id, host.surface.targets.single().id)
        host.focus(title)
        assertEquals(style, editorStyle)
        style = style.copy(background = style.foreground, foreground = style.background)
        draw()
        assertEquals(style, editorStyle)
        assertEquals(1, edits)
        assertEquals(1, moved)
        assertTrue(host.surface.targets.isEmpty())
        assertEquals(field.copy(focused = true, nativeEditor = true, acts = setOf(Act.FOCUS, Act.PRESS)), controls.single())
    }

    @Test fun contentCanScheduleWorkDuringConstructionAndFailureClosesTheSurface() {
        lateinit var pending: Window
        assertFailsWith<IllegalArgumentException> {
            Window(options, peer) { window ->
                pending = window
                assertFalse(window.isEditing)
                window.after(0) { error("factory failed") }
                window.post { error("factory failed") }
                throw IllegalArgumentException("construction failed")
            }
        }
        assertTrue(pending.surface.closed)
    }

    @Test fun editingSurvivesRepaintAndLaterEventsCannotEditAnotherField() {
        paint()
        win.surface.press(at.center)
        win.surface.release(at.center)
        assertTrue(win.isEditing)
        repeat(5) { paint() }
        assertEquals(1, edits)
        assertEquals(0, moved)
        win.appearance = Appearance.DARK
        paint()
        assertTrue(win.dark)
        assertEquals(1, moved)
        val old = token
        for (name in listOf("escape", "enter", "tab")) assertFalse(key(name, composing = true))
        assertFalse(key("c", cmd = true))
        assertEquals(0, finishes)
        native = "已确认"
        win.surface.changed(token, native)
        assertTrue(key("tab"))
        assertEquals(listOf("已确认"), changes)
        win.surface.changed(old, "old editor")
        assertEquals("", body.text)
        assertFalse(key("enter"))
        native = "双行\n输入"
        assertTrue(key("enter", cmd = true))
        win.finishText()
        assertFalse(win.isEditing)
        assertEquals(2, finishes)
        assertEquals(listOf("已确认", "双行\n输入"), changes)
    }

    @Test fun inputBeforeTheNextPaintUsesTheCurrentFieldsAndButtons() {
        var current = title
        var picked = ""
        val button = at.translate(0.0, 40.0)
        val host = Window(options, peer) { window ->
            object : WindowContent {
                override fun paint(scene: Scene, bounds: Rect) {
                    val item = current
                    window.field(scene, item, at)
                    scene.item("open", button, "Open", role = Role.BUTTON) { picked = item.id }
                }
            }
        }
        host.paint(TestCanvas(), Rect(0.0, 0.0, 500.0, 300.0), 1.0, false)
        current = body
        host.invalidate()
        host.surface.press(at.center)
        host.surface.release(at.center)
        assertTrue(host.isEditing)
        host.surface.changed(token, "New")
        assertEquals("New", body.text)
        assertEquals("", title.text)
        native = "New"
        host.surface.press(button.center)
        current = title
        host.invalidate()
        host.surface.release(button.center)
        assertEquals(title.id, picked)
    }

    @Test fun hoverAndClickSeeTheSameRowsBeforeTheNextFrame() {
        var rows = listOf("a", "b")
        var hover: String? = null
        var picked: String? = null
        val host = Window(options, peer) {
            object : WindowContent {
                override fun paint(scene: Scene, bounds: Rect) {
                    hover = rows.firstOrNull(scene::active)
                    rows.forEachIndexed { i, id -> scene.hit(id, at.translate(0.0, i * 40.0)) { picked = id } }
                }
            }
        }
        fun draw() = host.paint(TestCanvas(), Rect(0.0, 0.0, 500.0, 300.0), 1.0, false)
        draw()
        rows = listOf("new") + rows
        host.invalidate()
        val second = at.center + Pt(0.0, 40.0)
        host.surface.move(second)
        draw()
        assertEquals("a", hover)
        host.surface.press(second)
        host.surface.release(second)
        assertEquals(hover, picked)
    }

    @Test fun tabMovesToTheRemainingFieldEvenBeforeTheNextPaint() {
        paint()
        win.focus(title)
        native = "last title"
        showTitle = false
        win.invalidate()
        assertTrue(key("tab"))
        assertSame(body, win.surface.editing)
        assertEquals(1, finishes)
        win.surface.changed(token, "first line")
        assertEquals("last title", title.text)
        assertEquals("first line", body.text)
    }

    @Test fun removingAFieldCommitsExactlyOnce() {
        paint()
        win.focus(title)
        native = "draft"
        showTitle = false
        paint()
        paint()
        assertEquals("draft", title.text)
        assertEquals(1, finishes)
        assertFalse(win.isEditing)
    }

    @Test fun exitIsVetoableAndOnlyTheAcceptedCloseCanTearDownTheWindow() {
        paint()
        win.focus(title)
        native = "中文"
        assertFalse(win.mayClose(CloseReason.QUIT))
        assertEquals("中文", observed)
        assertEquals(0, closed)
        paint()
        win.focus(title)
        assertEquals("中文", native)
        native += "草稿"
        accept = true
        assertTrue(win.mayClose(CloseReason.WINDOW))
        assertTrue(win.mayClose(CloseReason.QUIT))
        assertEquals(2, attempts)
        assertEquals("中文草稿", observed)
        win.closed()
        win.closed()
        val frames = redraws
        win.invalidate()
        win.surface.changed(token, "after close")
        assertEquals(1, closed)
        assertEquals(frames, redraws)
        assertEquals(listOf("中文", "中文草稿"), changes)
    }

    @Test fun densityOnlyChangeMovesTheSameNativeEditor() {
        paint()
        win.focus(title)
        native = "草稿"
        paint(1.5)
        paint(1.5)
        assertEquals(1, moved)
        assertEquals(1, edits)
        win.finishText()
        assertEquals("草稿", title.text)
    }

    @Test fun unavailableEditorCanBeRetriedWithoutLosingText() {
        paint()
        title.update("One\r\nTwo")
        canEdit = false
        win.focus(title)
        assertFalse(win.isEditing)
        win.surface.changed(token, "not an editor")
        canEdit = true
        win.focus(title)
        assertEquals("One Two", native)
        assertTrue(win.isEditing)
        assertEquals(0, finishes)
    }

    @Test fun aModalCloseQuestionStillPaintsItsParentButRejectsInput() {
        paint()
        win.focus(title)
        native = "完成输入"
        duringConfirmation = {
            val output = TestCanvas()
            win.paint(output, Rect(0.0, 0.0, 500.0, 400.0), 1.0, false)
            assertEquals(listOf("完成输入", "Body"), output.labels)
            win.surface.press(at.center)
            win.surface.release(at.center)
            assertFalse(key("tab"))
            assertFalse(win.isEditing)
        }
        assertFalse(win.mayClose(CloseReason.WINDOW))
        assertEquals(1, attempts)
        assertEquals(1, finishes)
        assertEquals(listOf("完成输入"), changes)
        assertTrue(key("tab"))
        assertTrue(win.isEditing)
    }

    @Test fun aSessionEndQueryDoesNotPermanentlyAcceptClose() {
        paint()
        win.focus(body)
        native = "一\r\n二"
        accept = true
        assertTrue(win.mayClose(CloseReason.SESSION_END))
        assertEquals("一\n二", body.text)
        accept = false
        assertFalse(win.mayClose(CloseReason.WINDOW))
        win.focus(body)
        assertTrue(win.isEditing)
        assertEquals(2, attempts)
    }

    @Test fun escapeRollsBackAPointerOperationWithoutClosingThePanel() {
        var cancelled = false
        var committed = false
        var dismissed = false
        val host = Window(options, peer) {
            object : WindowContent {
                override fun paint(scene: Scene, bounds: Rect) {
                    scene.drag("marker", at, cancel = { cancelled = true }, finish = { committed = true }) {}
                }
                override fun key(event: Key): Boolean {
                    dismissed = event.name == "escape"
                    return dismissed
                }
            }
        }
        val escape = Key("escape", false, false, false, false)
        host.paint(TestCanvas(), Rect(0.0, 0.0, 500.0, 380.0), 1.0, false)
        host.surface.press(at.center)
        host.surface.move(Pt.ZERO)
        assertTrue(host.surface.key(escape, false))
        host.surface.release(at.center)
        assertTrue(cancelled)
        assertFalse(committed)
        assertFalse(dismissed)
        assertTrue(host.surface.key(escape, false))
        assertTrue(dismissed)
    }

    @Test fun wheelUnitsAreConvertedExactlyOnce() {
        win.surface.wheel(Pt.ZERO, 1.0, -1.0, steps = true)
        win.surface.wheel(Pt.ZERO, .75, 1.5)
        assertEquals(Pt(36.75, -34.5), wheel)
    }
}
