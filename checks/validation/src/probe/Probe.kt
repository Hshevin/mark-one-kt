@file:OptIn(kotlinx.cinterop.ExperimentalForeignApi::class)

package validation

import io.github.hshevin.marki.*
import io.github.hshevin.marki.design.*
import kotlin.system.exitProcess
import kotlin.time.TimeSource
import validation.events.*

private const val WARMUP = 12
private const val MEASURED = 96
private const val ROW = 36.0

fun main(args: Array<String>) {
    try {
        run(args)
    } catch (failure: Throwable) {
        println("FAILED $failure")
        exitProcess(1)
    }
}

private fun run(args: Array<String>) {
    val narrow = args.singleOrNull() == "--narrow"
    if (!narrow && args.isNotEmpty()) return measureTile(args)
    val clock = TimeSource.Monotonic.markNow()
    val options = DesignSystem().options("io.github.hshevin.marki.validation", "MarkI validation",
        if (narrow) 360 else 768, if (narrow) 480 else 512)
    lateinit var probe: Probe
    runWindow(options) { window ->
        probe = Probe(window, narrow) { clock.elapsedNow().inWholeNanoseconds }
        probe.attach()
    }
    checkLegacy(options.colors(false))
    probe.report()
}

/** Only main through the first completed paint and the wheel/repaint pairs are timed. */
private class Probe(private val window: Window, private val narrow: Boolean, private val now: () -> Long) : SurfaceContent {
    private val rows = ScrollState()
    private var changes = 0
    private val query = TextField("query", "Filter") { changes++ }
    private var moves = 0
    private var cancels = 0
    private var commits = 0
    private var clicks = 0
    private var keys = 0
    private var selected = -1
    private var closed = 0
    private var stage = 0
    private var blurs = 0
    private var waitingForDark = false
    private var first = 0L
    private var initialPeak = 0L
    private var size = Rect(0.0, 0.0, 0.0, 0.0)
    private var scale = 0.0
    private var listArea = size
    private var scrollSent = 0L
    private var wheels = 0
    private var frames = 0
    private var firstRow = -1
    private var cpu = 0L
    private var lastFinish = 0L
    private val latency = mutableListOf<Long>()
    private val interval = mutableListOf<Long>()
    private val paint = mutableListOf<Long>()
    private var failure: String? = null

    private val action = Rect(12.0, 10.0, 96.0, 32.0)
    private val second = action.translate(108.0, 0.0)
    private val handle = Rect(if (narrow) 228.0 else 448.0, 10.0, 64.0, 32.0)
    private val field = if (narrow) Rect(12.0, 52.0, 280.0, 32.0) else Rect(228.0, 10.0, 200.0, 32.0)

    fun attach(): WindowContent {
        window.appearance = Appearance.LIGHT
        val desk = window.workspace("validation") {
            center(input = this@Probe) { scene, box -> draw(scene, box) }
            panel("status", "Status", if (narrow) Dock.bottom(100.0) else Dock.right(176.0)) { scene, box ->
                scene.label("100,000 rows", box, center = true)
            }
        }
        check(desk.docking == null && !desk.canDetach && !desk.close("status"))
        val fixed = desk.save()
        window.after(30_000) { fail("timeout") }
        return object : WindowContent by desk {
            override fun paint(scene: Scene, bounds: Rect) {
                val start = now()
                if (first == 0L) {
                    val nodes = scene.describeControls { desk.paint(scene, bounds) }
                    first = now()
                    size = bounds
                    scale = scene.density
                    initialPeak = probe_peak_bytes()
                    check(nodes.single { it.id == "pointer" }.name == "Apply")
                    check(nodes.single { it.id == "query" }.let { it.role == Role.FIELD && it.name == "Filter" })
                    check(nodes.single { it.id == "drag" }.name == "Drag")
                    check(nodes.single { it.id == "rows" }.count == 100_000)
                    check((scene.labelWidth("MarkI") ?: 0.0) > 0.0)
                    window.after(80) { interact() }
                } else {
                    desk.paint(scene, bounds)
                    if (wheels > frames) frame(start, now())
                    if (waitingForDark && window.dark) {
                        waitingForDark = false
                        window.post {
                            println("INTERACTION fixed / cancel / click / F6 Tab Space Esc / native edit / dark / select")
                            scroll()
                        }
                    }
                }
            }

            override fun blur() {
                blurs++
                desk.blur()
            }

            override fun closed() {
                check(desk.save() == fixed && !desk.dragging && desk.isOpen("status"))
                desk.closed()
                closed++
            }
        }
    }

    private fun draw(scene: Scene, box: Rect) {
        scene.label("Apply", action, center = true)
        scene.item("pointer", action, "Apply", role = Role.BUTTON) { clicks++ }
        scene.label("Next", second, center = true)
        scene.item("keyboard", second, "Next", role = Role.BUTTON) { keys++ }
        window.field(scene, query, field)
        scene.label("Drag", handle, center = true)
        scene.drag("drag", handle, "Drag", cancel = { cancels++ }, finish = { commits++ }) { moves++ }
        val top = field.bottom + 10.0
        listArea = Rect(12.0, top, box.w - 24.0, box.h - top - 12.0)
        rows.layout(100_000 * ROW, listArea.h)
        firstRow = (rows.offset / ROW).toInt()
        scene.inside(listArea) {
            val area = Rect(0.0, 0.0, listArea.w, listArea.h)
            if (scene.describing) scene.describe(ControlInfo("rows", area, "Documents", Role.LIST, count = 100_000))
            for (i in firstRow until minOf(100_000, kotlin.math.ceil((rows.offset + area.h) / ROW).toInt())) {
                val at = Rect(0.0, i * ROW - rows.offset, area.w - 10.0, ROW)
                scene.item("doc/$i", at, "Document $i", i == selected, parent = "rows", index = i, count = 100_000) { selected = i }
                if (i % 2 == 0 || i == selected) scene.fill(at, if (i == selected) scene.colors.pressed else scene.colors.hover)
                scene.label("Document $i  ·  项目文件  ·  abcdefghijklmnopqrstuvwxyz", at.outset(-6.0))
            }
            rows.bar(scene, "rows-scroll", "Documents", area.copy(x = area.right - 10.0, w = 10.0), window::invalidate)
        }
    }

    private fun send(event: Int, at: Pt = action.center) {
        check(probe_event(event, at.x, at.y, scale) == 1) { "send event $event" }
    }

    private fun click(at: Pt) {
        send(PROBE_DOWN, at)
        send(PROBE_UP, at)
    }

    // Send navigation as one burst. A focus change between F6 and Space would correctly
    // cancel navigation. Separate turns after each burst let Win32 translate posted keys.
    private fun interact() {
        try {
            when (stage++) {
                0 -> {
                    send(PROBE_DOWN, handle.center)
                    check(moves > 0) { "no drag" }
                    send(PROBE_ESC)
                }
                1 -> {
                    send(PROBE_UP, handle.center)
                    check(cancels == 1 && commits == 0) { "cancels=$cancels commits=$commits" }
                    click(action.center)
                    check(clicks == 1) { "clicks=$clicks" }
                }
                2 -> {
                    send(PROBE_F6)
                    send(PROBE_TAB)
                    send(PROBE_SPACE)
                    send(PROBE_ESC)
                }
                3 -> {
                    check(keys == 1 && clicks == 1) { "keys=$keys clicks=$clicks" }
                    send(PROBE_TAB)
                }
                4 -> {
                    check(window.isEditing) { "Tab did not enter the native editor" }
                    send(PROBE_TEXT)
                }
                5 -> {
                    check(changes > 0 && query.text == "probe") { "missing native text change" }
                    send(PROBE_ESC)
                }
                6 -> {
                    check(!window.isEditing) { "Esc did not leave the editor" }
                    click(Pt(listArea.center.x, listArea.y + ROW / 2))
                    check(selected == 0) { "selected=$selected" }
                    waitingForDark = true
                    window.appearance = Appearance.DARK
                    return
                }
            }
            window.after(60) { interact() }
        } catch (e: Throwable) { fail(e.message ?: "interaction") }
    }

    private fun scroll() {
        scrollSent = now()
        send(PROBE_WHEEL, listArea.center)
        if (wheels != frames + 1) fail("wheel not dispatched")
    }

    override fun wheel(at: Pt, dx: Double, dy: Double, zoom: Boolean) {
        if (!listArea.contains(at) || zoom || dx != 0.0 || dy != ROW || !rows.scroll(dy)) {
            fail("unexpected wheel $at ($dx, $dy) zoom=$zoom")
            return
        }
        wheels++
        window.invalidate()
    }

    private fun frame(start: Long, finish: Long) {
        frames++
        if (firstRow != frames || rows.offset != frames * ROW) return fail("wrong row $firstRow")
        if (frames == WARMUP) cpu = probe_cpu_ns().also { check(it >= 0L) }
        if (frames == WARMUP + MEASURED) cpu = probe_cpu_ns() - cpu
        if (frames > WARMUP) {
            latency += finish - scrollSent
            interval += finish - lastFinish
            paint += finish - start
        }
        lastFinish = finish
        // Never dispatch an input from paint. Keep at most one wheel outstanding.
        window.post {
            if (frames < WARMUP + MEASURED) scroll() else window.requestClose()
        }
    }

    private fun fail(message: String) {
        if (failure == null) {
            failure = "stage=$stage blurs=$blurs editing=${window.isEditing} wheels=$wheels frames=$frames $message"
            println("FAILED $failure")
            window.post { window.requestClose() }
        }
    }

    fun report() {
        check(failure == null) { failure.orEmpty() }
        check(closed == 1 && clicks == 1 && keys == 1 && frames == WARMUP + MEASURED && wheels == frames)
        val peak = probe_peak_bytes()
        check(initialPeak > 0L && peak >= initialPeak)
        println("""MARKI {"width":${size.w},"height":${size.h},"scale":$scale,"first_ns":$first,""" +
            """"initial_peak_bytes":$initialPeak,"peak_bytes":$peak,"scroll_cpu_ns":$cpu,""" +
            """"cancels":$cancels,"commits":$commits,"clicks":$clicks,"keys":$keys,"edits":$changes,""" +
            """"closed":$closed,"blurs":$blurs,"wheels":$wheels,"row":$firstRow,"latency_ns":$latency,""" +
            """"interval_ns":$interval,"paint_ns":$paint}""")
    }
}
