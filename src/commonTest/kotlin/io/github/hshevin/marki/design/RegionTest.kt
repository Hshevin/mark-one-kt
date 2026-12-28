package io.github.hshevin.marki.design

import io.github.hshevin.marki.*
import kotlin.test.*

class RegionTest {
    private val measured = MeasuredCanvas()
    private val canvas = object : Canvas by measured, TextMeasurementCanvas {
        override var textMeasurementKey: Any? = Any()
    }
    private val peer = object : WindowPeer {
        override val layoutCanvas get() = canvas
        override fun edit(token: Int, field: TextField, box: Rect, style: FieldStyle) = true
        override fun place(box: Rect, style: FieldStyle) {}
        override fun endEdit() = null
        override fun redraw() {}
        override fun copy(text: String) = false
        override fun paste(): String? = null
        override fun chooseFile(title: String): String? = null
        override fun confirm(message: String, accept: String, cancel: String) = false
        override fun requestClose() {}
    }
    private var theme = Theme(false)
    private var body: Ui.() -> Unit = {}
    private var passes = 0
    private lateinit var ui: UiState
    private val window = Window(DesignSystem().options("tests.region", "Region"), peer) { host ->
        ui = UiState(host, animate = false)
        object : WindowContent {
            override fun paint(scene: Scene, bounds: Rect) {
                passes++
                ui.paint(scene, bounds, theme, body = body)
            }
        }
    }
    private val surface get() = window.surface

    @AfterTest fun close() = window.closed()

    private fun paint(width: Double = 440.0, height: Double = 360.0, scale: Double = 1.0) {
        window.paint(canvas, Rect(0.0, 0.0, width, height), scale, false)
        assertEquals(0, measured.recording.depth)
    }

    private fun hit(id: String) = surface.targets.single { it.id == id }
    private fun node(id: String) = surface.semantics.nodes.single { it.info.id == id }

    /** A real leaf: measure/heightAt are called only by layout. arrange passes a new Rect each
     * time, including a move with otherwise identical constraints. Drawing runs independently. */
    private class Work {
        var declared = 0
        var measured = 0
        var flowed = 0
        var arranged = 0
        var draws = 0
        var at: Rect? = null
        fun counts() = listOf(declared, measured, flowed, arranged)
    }

    private fun Ui.probe(work: Work) {
        work.declared++
        add(Node(ids["probe"], "Probe", theme, Size.Natural, measure = {
            work.measured++
            Extent(100.0, 8.0)
        }, heightAt = { _, _ ->
            work.flowed++
            8.0
        }, draw = { _, at, _ ->
            if (work.at !== at) work.arranged++
            work.at = at
            work.draws++
        }))
    }

    @Test fun clickPrelayoutAndPaintOnlyRebuildTheReader() {
        val copies = stateOf(0)
        var status by stateOf("Ready")
        val left = Work()
        val right = Work()
        surface.enableSemantics()
        body = {
            region("first", Unit, Size(height = 48.0)) {
                probe(left)
                button("add", "Copies " + copies.value) { repeat(50) { copies.value++ } }
            }
            region("second", Unit, Size(height = 48.0)) {
                probe(right)
                button("status", status) { status = "Done" }
            }
        }
        paint()
        val serial = node("second/status").serial
        val initial = listOf(1, 1, 1, 1)
        assertEquals(initial, left.counts())
        assertEquals(initial, right.counts())
        measured.calls.clear()
        val point = hit("first/add").at.center
        surface.press(point)
        surface.release(point)
        assertEquals(50, copies.value)
        assertTrue(surface.refreshActions())
        assertEquals("Copies 50", hit("first/add").name)
        paint()
        assertTrue(passes >= 3)
        assertEquals(listOf(2, 2, 2, 2), left.counts())
        assertEquals(initial, right.counts())
        assertEquals(passes, right.draws)
        assertTrue(measured.calls.none { it.first == "Ready" })
        assertEquals(1, copies.observerCount)
        assertEquals(serial, node("second/status").serial)
        assertTrue(surface.perform(serial, Act.PRESS))
        paint()
        assertEquals("Done", hit("second/status").name)
        assertEquals(listOf(2, 2, 2, 2), right.counts())
        assertEquals(listOf(2, 2, 2, 2), left.counts())
    }

    @Test fun geometryFollowsStableKeysAndRetiredControlsCannotAct() {
        val values = listOf(stateOf(1), stateOf(2))
        val work = listOf(Work(), Work())
        var order = listOf(0, 1)
        val key = StableKey<Int>("item") { it.toString() }
        surface.enableSemantics()
        body = {
            for (item in order) keyed(key, item) { index ->
                region("card", index) {
                    probe(work[index])
                    observe(values[index]) { value ->
                        button("add", "Value $value") { values[index].value++ }
                    }
                }
            }
        }
        paint()
        val saved = node("item[0]/card/add")
        order = listOf(1, 0)
        paint()
        val moved = node("item[0]/card/add")
        assertEquals(saved.serial, moved.serial)
        assertTrue(moved.info.at.y > saved.info.at.y)
        for (entry in work) assertEquals(listOf(1, 1, 1, 2), entry.counts())
        assertTrue(surface.perform(moved.serial, Act.PRESS))
        assertEquals(2, values[0].value)
        order = listOf(1)
        paint()
        assertEquals(0, values[0].observerCount)
        assertFalse(surface.perform(saved.serial, Act.PRESS))
        values[0].value++
        assertFalse(surface.needsFrame)
        order = listOf(0, 1)
        paint()
        assertEquals(2, work[0].declared)
        assertEquals("Value 3", hit("item[0]/card/add").name)
        assertNotEquals(saved.serial, node("item[0]/card/add").serial)
        window.closed()
        assertTrue(values.all { it.observerCount == 0 })
    }

    @Test fun nestedDependenciesSwitchOnlyAfterTheWholePaintSucceeds() {
        val a = stateOf("A")
        val b = stateOf("B")
        var showA by stateOf(true)
        val other = Work()
        var failPaint = false
        body = {
            region("outer", Unit) {
                region("label", Unit) {
                    text("value", if (showA) a.value else b.value)
                }
                region("other", Unit) { probe(other) }
            }
            custom("tail", Size(height = 80.0)) { if (failPaint) error("abort") }
        }
        paint()
        showA = false
        failPaint = true
        assertFailsWith<IllegalStateException> { paint(110.0, 48.0) }
        assertEquals(1, a.observerCount)
        assertEquals(0, b.observerCount)
        assertEquals(360.0, ui.scroll.viewport)
        failPaint = false
        paint()
        assertEquals(0, a.observerCount)
        assertEquals(1, b.observerCount)
        assertEquals(1, other.declared)
        assertEquals("B", measured.recording.labels.last())
        ui.clear()
        assertEquals(0, b.observerCount)
        paint()
        assertEquals(2, other.declared)
    }

    @Test fun explicitInputsReplaceCallbacksSubjectsAndStateObjectsBeforeRelease() {
        val events = mutableListOf<String>()
        val first = stateOf("First")
        val next = stateOf("Second")
        var source = first
        var action: (String) -> Unit = { events += "old $it" }
        var subject = "a"
        surface.enableSemantics()
        body = {
            val capture = action
            val target = subject
            region("row", Triple(source, capture, target)) {
                button("save", source.value, subject = target) { capture(target) }
            }
        }
        paint()
        val old = node("row/save")
        surface.press(old.info.at.center)
        action = { events += "new $it" }
        source = next
        window.invalidate()
        surface.release(old.info.at.center)
        assertEquals(listOf("new a"), events)
        assertEquals(0, first.observerCount)
        assertEquals(1, next.observerCount)
        assertEquals("Second", hit("row/save").name)
        surface.press(old.info.at.center)
        subject = "b"
        window.invalidate()
        surface.release(old.info.at.center)
        assertEquals(listOf("new a"), events)
        assertFalse(surface.perform(old.serial, Act.PRESS))
        assertTrue(surface.perform(node("row/save").serial, Act.PRESS))
        assertEquals(listOf("new a", "new b"), events)
    }

    @Test fun legacyReadsStayLiveAndChangingTheDeclaringBranchReplacesTheBody() {
        var useFirst = true
        var ordinary = "old"
        val direct = stateOf(0)
        val drawn = stateOf("draw")
        val shared = stateOf("shared")
        val branch = Work()
        var customTitle = ""
        body = {
            button("ordinary", ordinary + direct.value) {}
            keyed(StableKey<String>("plain") { it }, "one") { button("item", ordinary) {} }
            if (useFirst) region("card", Unit) {
                probe(branch)
                button("pick", "first " + shared.value) {}
            } else region("card", Unit) {
                probe(branch)
                button("pick", "second " + shared.value) {}
            }
            region("dynamic", Unit) {
                custom("canvas", Size(height = 32.0)) { customTitle = drawn.value }
            }
        }
        paint()
        ordinary = "new"
        direct.value++
        drawn.value = "current"
        paint()
        assertEquals("new1", hit("ordinary").name)
        assertEquals("new", hit("plain[one]/item").name)
        assertEquals("current", customTitle)
        assertEquals(1, branch.declared)
        assertEquals(1, drawn.observerCount)
        useFirst = false
        paint()
        assertEquals("second shared", hit("card/pick").name)
        assertEquals(2, branch.declared)
        shared.value = "updated"
        paint()
        assertEquals("second updated", hit("card/pick").name)
    }

    @Test fun typographyCanvasDensityAndWidthInvalidateTheNecessaryWork() {
        val current = Work()
        var local = theme
        var size = Size.Natural
        body = {
            themed(local) {
                region("article", Unit, size) {
                    probe(current)
                    text("paragraph", "文字排版".repeat(8))
                }
            }
        }
        paint()
        paint()
        assertEquals(listOf(1, 1, 1, 1), current.counts())
        paint(210.0)
        assertEquals(listOf(1, 1, 2, 2), current.counts())
        assertEquals(210.0, current.at?.w)
        local = local.copy(type = local.type.copy(body = TextStyle(16.0, 24.0)))
        paint(210.0)
        assertEquals(listOf(2, 2, 3, 3), current.counts())
        local = Theme(true)
        paint(210.0, scale = 1.25)
        paint(210.0, scale = 2.0)
        canvas.textMeasurementKey = Any()
        paint(210.0, scale = 2.0)
        size = Size(width = 160.0)
        paint(210.0, scale = 2.0)
        assertEquals(160.0, current.at?.w)
        assertEquals(listOf(6, 6, 7, 7), current.counts())
        canvas.textMeasurementKey = null
        repeat(2) { paint(210.0) }
        assertEquals(8, current.measured)
        assertEquals(9, current.arranged)
    }

    @Test fun scrollbarProbesDoNotRewrapUnchangedColumnsOrLeaveLinesAtTheWrongWidth() {
        val work = Work()
        val lines = "字".repeat(22)
        var tall = true
        body = {
            region("summary", Unit) {
                probe(work)
                text("copy", lines)
            }
            if (tall) custom("extra", Size(height = 400.0)) {}
        }
        fun frame(): List<String> {
            measured.recording.labels.clear()
            paint(101.0, 224.0)
            return measured.recording.labels.toList()
        }
        val narrow = frame()
        assertEquals(listOf(1, 1, 2, 1), work.counts())
        repeat(4) { assertEquals(narrow, frame()) }
        assertEquals(listOf(1, 1, 2, 1), work.counts())
        assertEquals(91.0, work.at?.w)
        tall = false
        val wide = frame()
        assertEquals(101.0, work.at?.w)
        assertNotEquals(narrow, wide)
        assertEquals(lines, wide.joinToString(""))
        assertEquals(listOf(1, 1, 3, 2), work.counts())
        tall = true
        assertEquals(narrow, frame())
        assertEquals(91.0, work.at?.w)
        assertEquals(listOf(1, 1, 4, 3), work.counts())
    }

    @Test fun aCachedDeclarationReplaysAllFieldAndIdChecksWithoutLosingItsReads() {
        val title = stateOf("Name")
        val editor = TextField("entry", "Name")
        val work = Work()
        var conflict = ""
        body = {
            region("form", editor) {
                probe(work)
                text("name", title.value)
                textField(editor)
                idScope("extra") {}
            }
            when (conflict) {
                "field" -> textField(editor)
                "name" -> button("form/name", "Duplicate") {}
                "scope" -> idScope("form") {}
                "region" -> region("form", Unit) {}
                "write" -> region("bad", Unit) { title.value = "invalid" }
            }
        }
        paint()
        for (bad in listOf("field", "name", "scope", "region")) {
            conflict = bad
            assertFailsWith<IllegalArgumentException> { paint() }
        }
        conflict = "write"
        assertFailsWith<IllegalStateException> { paint() }
        assertEquals(1, title.observerCount)
        assertEquals("Name", title.value)
        conflict = ""
        paint()
        assertEquals(listOf(1, 1, 1, 1), work.counts())
    }

    @Test fun aBatchRebuildsOnlyTheTwoReadersOfOneSharedValueAcross128VisibleRegions() {
        val counters = List(128) { Work() }
        val change = stateOf(0)
        val fixed = stateOf(1)
        val readers = setOf(7, 105)
        val pageHeight = counters.size * 48.0
        body = {
            for ((index, work) in counters.withIndex()) {
                val source = if (index in readers) change else fixed
                region("line$index", source, Size(height = 48.0)) {
                    probe(work)
                    button("plus", "$index / " + source.value) { source.value++ }
                }
            }
        }
        paint(height = pageHeight)
        assertEquals(1, change.observerCount)
        assertEquals(1, fixed.observerCount)
        repeat(100) { change.value++ }
        assertTrue(surface.refreshActions())
        paint(height = pageHeight)
        for ((index, work) in counters.withIndex()) {
            val expected = if (index in readers) 2 else 1
            assertEquals(List(4) { expected }, work.counts(), "line $index")
            assertEquals(passes, work.draws)
        }
        assertEquals(128, surface.targets.size)
        assertEquals("105 / 100", hit("line105/plus").name)
        assertEquals("7 / 100", hit("line7/plus").name)
        assertEquals("8 / 1", hit("line8/plus").name)
    }

    @Test fun clearAndZeroSizeNeverRepublishAnInFlightCapture() {
        val value = stateOf("record")
        var mounts = 0
        var unmount = false
        body = {
            region("pane", value) {
                mounts++
                text("text", value.value)
                custom("finish", Size(height = 30.0)) { if (unmount) ui.clear() }
            }
        }
        paint()
        assertEquals(1, value.observerCount)
        unmount = true
        paint()
        assertEquals(0, value.observerCount)
        unmount = false
        paint()
        assertEquals(2, mounts)
        ui.paint(Scene(canvas, theme.palette.colors(), 1.0, mutableListOf(), null, null),
            Rect(0.0, 0.0, 0.0, 0.0), theme) { fail("No declarations when the region has no area") }
        assertEquals(0, value.observerCount)
        paint()
        assertEquals(3, mounts)
    }

    @Test fun failedReflowCannotLeaveAChildAtTheOffsetOfAnUncommittedParent() {
        var padding = Space.NONE
        var top = 0.0
        var abort = false
        val child = Work()
        body = {
            custom("top", Size(height = top)) {}
            region("outer", padding) {
                column("column", padding = padding) {
                    region("inner", Unit, Size(width = 120.0, height = 50.0)) {
                        probe(child)
                        button("run", "Run") {}
                    }
                }
            }
            if (abort) add(Node("bad", "Probe", theme, Size.Natural, heightAt = { _, _ -> error("stop") }))
        }
        paint()
        val initial = hit("outer/inner/run").at
        padding = Space.LG
        abort = true
        assertFailsWith<IllegalStateException> { paint() }
        padding = Space.NONE
        top = 12.0
        abort = false
        paint()
        assertEquals(initial.translate(0.0, top), hit("outer/inner/run").at)
        assertEquals(1, child.declared)
    }

    @Test fun damageUsesSurfaceCoordinatesUnionsReadersAndNeverUsesAPreviewAsThePaintedBase() {
        val shared = stateOf(0)
        val observer = assertNotNull(ui.observation)
        fun draw(y: Double, layout: Boolean = false, outside: Boolean = false, abort: Boolean = false) {
            val render = { hits: MutableList<Hit>, hover: String?, down: String? ->
                val scene = Scene(canvas, theme.palette.colors(), 1.0, hits, hover, down)
                scene.layoutOnly = layout
                surface.describe(scene, Rect(0.0, 0.0, 680.0, 500.0)) {
                    scene.inside(Rect(11.0, 17.0, 380.0, 300.0)) {
                        ui.paint(scene, Rect(7.0, y, 230.0, 140.0), theme) {
                            if (outside) shared.value
                            region("a", Unit, Size(height = 40.0)) { text("value", shared.value.toString()) }
                            custom("gap", Size(height = 20.0)) {}
                            region("b", Unit, Size(height = 60.0)) { text("value", shared.value.toString()) }
                            if (abort) custom("bad", Size(height = 8.0)) { error("discard") }
                        }
                    }
                }
            }
            if (layout) surface.layout(render) else surface.frame(1.0, render)
        }
        val first = Rect(18.0, 26.0, 230.0, 120.0)
        draw(9.0)
        assertEquals(first, observer.areaFor(shared))
        assertFailsWith<IllegalStateException> { draw(19.0, abort = true) }
        assertEquals(first, observer.areaFor(shared))
        draw(19.0, layout = true)
        assertNull(observer.areaFor(shared))
        draw(9.0, layout = true)
        assertEquals(first, observer.areaFor(shared))
        draw(9.0, outside = true)
        assertNull(observer.areaFor(shared))
        draw(19.0)
        assertEquals(first.translate(0.0, 10.0), observer.areaFor(shared))
        val borrowed = Scene(canvas, theme.palette.colors(), 1.0, mutableListOf(), null, null)
        ui.paint(borrowed, Rect(0.0, 0.0, 200.0, 80.0), theme) {
            region("detached", Unit, Size(height = 40.0)) { text("count", shared.value.toString()) }
        }
        assertEquals(1, shared.observerCount)
        assertNull(observer.areaFor(shared))
    }

    @Test fun measurementsAndBothScrollbarWidthsContributeTheirOwnDependencies() {
        val intrinsicWidth = stateOf(90.0)
        val wide = stateOf(28.0)
        val narrow = stateOf(40.0)
        val sibling = Work()
        var measures = 0
        var flows = 0
        var tall = true
        var height = 0.0
        body = {
            region("dependent", Unit) {
                add(Node(ids["item"], "Measured", theme, Size.Natural, measure = {
                    measures++
                    Extent(intrinsicWidth.value, 1.0)
                }, heightAt = { _, w ->
                    flows++
                    if (w > 195.0) wide.value else narrow.value
                }, draw = { _, box, _ -> height = box.h }))
            }
            region("steady", Unit) { probe(sibling) }
            if (tall) custom("footer", Size(height = 400.0)) {}
        }
        repeat(3) { paint(200.0) }
        assertEquals(1, measures)
        assertEquals(2, flows)
        assertEquals(40.0, height)
        assertEquals(1, intrinsicWidth.observerCount)
        assertEquals(1, wide.observerCount)
        assertEquals(1, narrow.observerCount)
        narrow.value = 52.0
        paint(200.0)
        assertEquals(52.0, height)
        assertEquals(1, sibling.measured)
        tall = false
        paint(200.0)
        assertEquals(28.0, height)
        assertEquals(0, narrow.observerCount)
        wide.value = 34.0
        intrinsicWidth.value = 105.0
        val before = measures
        paint(200.0)
        assertEquals(34.0, height)
        assertEquals(before + 1, measures)
        assertEquals(1, sibling.measured)
    }

    @Test fun focusNavigationAndSpaceStillUseLiveActionsInRetainedRegions() {
        val buttons = Work()
        val state = Work()
        var sync by stateOf(false)
        body = {
            region("commands", Unit) {
                probe(buttons)
                iconButton("close", Icon.CLOSE, "Close panel") { fail("Wrong control activated") }
            }
            region("settings", Unit) {
                probe(state)
                switch("sync", "Sync files", sync) { sync = it }
            }
        }
        paint()
        assertTrue(surface.key(Key("f6")))
        paint()
        val close = node("commands/close")
        assertEquals("Close panel", close.info.name)
        assertEquals(close.serial, surface.semantics.focus)
        assertTrue(surface.key(Key("tab")))
        paint()
        val toggle = node("settings/sync")
        assertEquals(toggle.serial, surface.semantics.focus)
        assertTrue(surface.key(Key("space")))
        paint()
        assertTrue(sync)
        assertEquals(toggle.serial, node("settings/sync").serial)
        assertTrue(node("settings/sync").info.selected)
        assertTrue(surface.key(Key("escape")))
        paint()
        assertNull(surface.semantics.focus)
        assertEquals(listOf(1, 1, 1, 1), buttons.counts())
        assertEquals(listOf(2, 2, 2, 2), state.counts())
    }

    @Test fun timelineSamplesRemainLiveAndDoNotDefeatAnIndependentRegion() {
        val progress = MotionValue(0.0)
        val steady = Work()
        body = {
            region("clock", progress) {
                button("sample", motion.sample(progress).toString()) {}
            }
            region("unchanged", Unit) { probe(steady) }
        }
        paint()
        progress.snapTo(.75)
        paint()
        assertEquals("0.75", hit("clock/sample").name)
        assertEquals(1, progress.subscriptions)
        assertEquals(listOf(1, 1, 1, 1), steady.counts())
        ui.clear()
        assertEquals(0, progress.subscriptions)
    }

    @Test fun nestedProbeSwitchesAllReadSetsWhenTheOldContentWidthBecomesTheNewProbe() {
        val wide = stateOf(160.0)
        val middle = stateOf(160.0)
        val narrow = stateOf(160.0)
        var flows = 0
        var abort = false
        body = {
            region("outer", Unit) {
                column("column") {
                    region("middle", Unit) {
                        region("inner", Unit) {
                            add(Node(ids["height"], "Probe", theme, Size.Natural, heightAt = { _, width ->
                                flows++
                                when (width) {
                                    200.0 -> wide.value
                                    190.0 -> middle.value
                                    180.0 -> narrow.value
                                    else -> error("Unexpected width $width")
                                }
                            }, draw = { _, _, _ -> if (abort) error("failed paint") }))
                        }
                    }
                }
            }
        }
        fun counts() = listOf(wide.observerCount, middle.observerCount, narrow.observerCount)
        paint(200.0, 100.0)
        assertEquals(listOf(1, 1, 0), counts())
        paint(190.0, 100.0)
        paint(190.0, 100.0)
        assertEquals(3, flows)
        assertEquals(listOf(0, 1, 1), counts())
        assertEquals(60.0, ui.scroll.maximum)
        wide.value = 75.0
        assertFalse(surface.needsFrame)
        middle.value = 80.0
        assertTrue(surface.needsFrame)
        abort = true
        assertFailsWith<IllegalStateException> { paint(190.0, 100.0) }
        assertEquals(listOf(0, 1, 1), counts())
        assertEquals(60.0, ui.scroll.maximum)
        abort = false
        paint(190.0, 100.0)
        assertEquals(listOf(0, 1, 0), counts())
        assertEquals(0.0, ui.scroll.maximum)
    }

    @Test fun dialogProbesKeepTheirReadsIndependentlyOfThePageScrollbar() {
        val wide = stateOf(300.0)
        val narrow = stateOf(300.0)
        var pageHeight = 10.0
        var flows = 0
        var abort = false
        body = {
            custom("page", Size(height = pageHeight)) {}
            dialog("rename", true, "Rename", width = 380.0, onDismiss = {}) {
                region("outer", Unit) {
                    region("content", Unit) {
                        add(Node(ids["size"], "Probe", theme, Size.Natural, heightAt = { _, w ->
                            flows++
                            when (w) {
                                340.0 -> wide.value
                                330.0 -> narrow.value
                                else -> error("Unexpected dialog width $w")
                            }
                        }, draw = { _, _, _ -> if (abort) error("failed dialog") }))
                    }
                }
            }
        }
        fun draw() = paint(470.0, 250.0)
        draw()
        assertEquals(1, wide.observerCount)
        assertEquals(1, narrow.observerCount)
        assertTrue(surface.targets.any { it.id == "rename.scroll" })
        draw()
        pageHeight = 380.0
        draw()
        assertEquals(2, flows)
        wide.value = 50.0
        assertTrue(surface.needsFrame)
        abort = true
        assertFailsWith<IllegalStateException> { draw() }
        assertEquals(1, narrow.observerCount)
        abort = false
        draw()
        assertEquals(1, wide.observerCount)
        assertEquals(0, narrow.observerCount)
        assertFalse(surface.targets.any { it.id == "rename.scroll" })
        assertTrue(ui.scroll.maximum > 0)
    }

    @Test fun aLiveFormDoesNotExpandTheRequestOfItsStationarySibling() {
        val value = stateOf(0)
        val calls = mutableListOf<String>()
        val editor = TextField("name", "Name", "Ada")
        var formDeclarations = 0
        var action: () -> Unit = { calls += "old" }
        body = {
            region("count", Unit, Size(height = 41.0)) {
                button("add", value.value.toString()) { value.value++ }
            }
            region("profile", action, Size(height = 210.0)) {
                formDeclarations++
                form("save", "Name", onSubmit = action) { field(editor) }
            }
        }
        paint(420.0)
        val area = Rect(0.0, 0.0, 420.0, 41.0)
        assertEquals(area, ui.observation?.areaFor(value))
        value.value++
        assertTrue(surface.refreshActions())
        assertEquals(area, ui.observation?.areaFor(value))
        assertEquals(2, formDeclarations)
        val oldSubmit = hit("profile/save/submit")
        action = { calls += "new" }
        window.invalidate()
        assertTrue(surface.refreshActions())
        oldSubmit.run()
        assertTrue(calls.isEmpty())
        assertTrue(ui.fieldKey(editor, Key("enter")))
        assertEquals(listOf("new"), calls)
    }

    @Test fun popupAndNestedMotionStillRequireFullDamageBesideALiveForm() {
        val value = stateOf(0)
        var animated = false
        val observer = assertNotNull(ui.observation)
        val editor = TextField("name", "Name", "Ada")
        body = {
            region("count", Unit, Size(height = 41.0)) {
                button("add", value.value.toString()) { value.value++ }
            }
            region("outer", animated, Size(height = 280.0)) {
                if (animated) region("moving", Unit) {
                    motionLayer("offset", MotionPose(x = 5.0)) { text("label", "Moved") }
                }
                form("entry", "Entry", onSubmit = {}) { field(editor) }
                menuButton("more", "More") { listOf(MenuEntry("dismiss", "Dismiss") {}) }
            }
        }
        val first = Rect(0.0, 0.0, 420.0, 41.0)
        paint(420.0)
        assertEquals(first, observer.areaFor(value))
        hit("outer/more").run()
        paint(420.0)
        assertNotNull(ui.popup)
        assertNull(observer.areaFor(value))
        assertTrue(ui.key(Key("escape")))
        paint(420.0)
        assertEquals(first, observer.areaFor(value))
        animated = true
        paint(420.0)
        value.value++
        assertTrue(surface.refreshActions())
        assertNull(observer.areaFor(value))
        animated = false
        paint(420.0)
        assertEquals(first, observer.areaFor(value))
    }
}
