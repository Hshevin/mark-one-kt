package io.github.hshevin.marki

import io.github.hshevin.marki.spi.PreviewFinish

internal fun Hit.matchesButton(next: Hit) = id == next.id && role == next.role &&
    subject == next.subject && owner === next.owner && owner?.live != false &&
    editor === next.editor && submission === next.submission && next.track == null && !next.passive

/** One independent pointer capture and hit list per surface. Host callbacks run on the UI thread. */
class Controls(private val invalidate: () -> Unit, private val feedback: ((Rect) -> Unit)?) : AccessibilitySource {
    constructor(invalidate: () -> Unit) : this(invalidate, null)

    internal val targets = mutableListOf<Hit>()
    private var over: String? = null
    private var held: Hit? = null
    private var interrupted = false
    val pressed get() = held != null
    internal val pressedId get() = if (interrupted) null else held?.id
    internal val capturedLayer get() = held?.inLayer == true
    private var updatingPreview: Hit? = null
    internal val previewTrack get() = held?.previewTrack == true && !interrupted
    internal val lostPreview get() = held?.let { it.previewTrack && (interrupted || missingTrackedTarget(it)) } == true
    internal val previewChange get() = updatingPreview != null && held === updatingPreview
    internal val retiredPress get() = held?.owner?.live == false
    val hovering get() = over != null
    val hits: List<Hit> get() = targets

    private var tree: SemanticTree? = null
    private var modalDepth = 0
    private var current = false
    /** A platform panel can request a fresh paint on the first system query. */
    var requestFrame: (() -> Unit)? = null
    override val semantics get() = tree?.snapshot ?: Semantics.EMPTY
    internal val describing get() = tree != null
    internal val bindings get() = if (current && !pressed) tree?.bindings else null
    internal val focusedSerial get() = tree?.focus
    internal var focusVersion = 0L
        private set

    override fun enableSemantics() {
        if (tree != null) return
        tree = SemanticTree()
        (requestFrame ?: invalidate)()
    }

    /** Retain node identities across redraws, but never run the actions of an invalidated panel. */
    fun invalidateSemantics() { current = false }

    fun describe(scene: Scene, bounds: Rect, draw: () -> Unit) = describe(scene, bounds, null, draw)

    internal fun describe(scene: Scene, bounds: Rect, move: FocusMove?, draw: () -> Unit) {
        val live = tree
        val entries = if (live != null) mutableListOf<Binding>() else null
        current = false
        scene.collect(bounds, entries, draw)
        // A modal and the underlying page can use identical IDs. Compare the final layer
        // once per frame so repainting the same dialog preserves its live objects.
        if (modalDepth != scene.controls.modalDepth) {
            modalDepth = scene.controls.modalDepth
            live?.clear()
            over = null
            if (held != null) interrupted = true
        }
        if (live == null || entries == null || tree !== live) return
        live.publish(entries, move?.let { it::resolve })
        if (move != null && live.focus != null) focusVersion++
        current = true
        live.focus?.let { id ->
            live.snapshot.nodes.firstOrNull { it.serial == id && it.info.focused }?.let {
                scene.focusRing(it.info.at)
            }
        }
    }

    /** A panel painted over this canvas shares its native root but has its own action lifetime. */
    internal fun showPanel(panel: Controls?, origin: Pt = Pt.ZERO) {
        val live = tree ?: return
        if (panel == null) {
            current = false
            live.clear()
            return
        }
        panel.enableSemantics()
        val entries = panel.semantics.translated(origin).nodes.map { node ->
            Binding(node.info.copy(subject = node.serial.toString()), action = { act, value ->
                panel.perform(node.serial, act, value)
            })
        }
        live.publish(entries)
        current = true
    }

    internal fun target(serial: Long, act: Act): Binding? =
        if (current && !pressed) tree?.target(serial, act) else null

    internal fun unfocus() {
        val live = tree ?: return
        if (live.focus == null) return
        live.focus(null)
        invalidate()
    }

    override fun perform(serial: Long, act: Act, text: String?): Boolean =
        dispatch(serial, act, text) { it.run() }

    internal fun dispatch(
        serial: Long, act: Act, text: String?, active: (() -> Boolean)? = null, activate: (Hit) -> Unit,
    ): Boolean {
        val entry = target(serial, act) ?: return false
        val custom = entry.action
        if (custom != null) {
            val accepted = custom(act, text)
            if (accepted && act == Act.FOCUS && entry.info.slider && target(serial, act) === entry)
                focus(serial, entry)
            return accepted
        }
        val hit = entry.hit ?: return false
        if (hit.passive || hit.track != null || hit !in targets) return false
        when (act) {
            Act.FOCUS -> focus(serial, entry)
            Act.PRESS -> {
                current = false
                invalidate()
                if (active?.invoke() == false) return false
                activate(hit)
            }
            else -> return false
        }
        return true
    }

    private fun focus(serial: Long, entry: Binding) {
        tree?.focus(serial)
        focusVersion++
        entry.onFocus?.invoke()
        invalidate()
    }

    internal fun detach() {
        requestFrame = null
        tree = null
        clear()
    }

    internal fun retireInputs() {
        targets.removeAll { it.owner?.live == false }
        if (over != null && targets.none { it.id == over }) over = null
        tree?.retireInputs()
    }

    /** Discard a removed panel and cancel any gesture that belonged to it. */
    fun clear() {
        current = false
        tree?.clear()
        targets.clear()
        cancel()
    }

    /** Begin a frame. Discard the old targets while preserving the current gesture. */
    fun scene(canvas: Canvas, colors: SceneStyle = SceneStyle.light, density: Double = 1.0): Scene {
        return begin { hits, hover, pressed -> Scene(canvas, colors, density, hits, hover, pressed) }
    }

    /** Build a custom scene. A snapshot borrows hover and press state without replacing live targets. */
    fun <S : Scene> scene(snapshot: Boolean = false, make: (MutableList<Hit>, String?, String?) -> S): S =
        if (snapshot) make(mutableListOf(), over, pressedId) else begin(make)

    internal inline fun <T> begin(draw: (MutableList<Hit>, String?, String?) -> T): T {
        // The previous live frame is complete here, including for hosts that draw after scene().
        // Keep capture until release, but a vanished button cannot resume an earlier click.
        val first = held
        if (first != null && !interrupted && (
                first.track == null && targets.none { first.matchesButton(it) } || missingTrackedTarget(first))) {
            interrupted = true
            if (over == first.id) over = null
        }
        current = false
        targets.clear()
        return draw(targets, over, pressedId)
    }

    // Keep the original coordinates while the exact preview or transformed target is present.
    private fun missingTrackedTarget(first: Hit) = (first.inLayer || first.previewTrack) && first.track != null && targets.none {
        it.inLayer == first.inLayer && it.previewTrack == first.previewTrack &&
            it.id == first.id && it.role == first.role && it.subject == first.subject &&
            it.owner === first.owner && it.track != null
    }

    /** Direction of the active splitter drag or the topmost grip at [at]. On null, restore
     * the host's usual cursor. Hosts driving Controls directly can query after each event/frame. */
    fun resizeCursor(at: Pt): Axis? = resizeCursor(targets.hitAt(at))

    internal fun resizeCursor(under: Hit?): Axis? {
        val capture = held
        if (capture != null && !interrupted && capture.owner?.live != false) {
            if (capture.resizeAxis == null || !missingTrackedTarget(capture)) return capture.resizeAxis
        }
        return under?.resizeAxis?.takeIf { under.owner?.live != false }
    }

    private fun highlight(previous: String?, next: Hit?) {
        val repaint = feedback ?: return invalidate()
        val old = previous?.let { id -> targets.lastOrNull { it.id == id }?.at }
        val area = if (old != null && next != null) old.union(next.at) else old ?: next?.at
        if (area == null) invalidate() else repaint(area)
    }

    /** Return true when a control took this press. Other gestures belong to the content. */
    fun press(point: Pt): Boolean = press(point, 1)

    fun press(point: Pt, clicks: Int): Boolean {
        if (held != null) cancel()
        unfocus()
        val target = targets.hitAt(point)
        val capture = target?.takeUnless { it.passive }
        val preview = capture?.run as? PreviewFinish
        if (clicks == 2 && preview != null) {
            preview.doubleClick()
            invalidate()
            return true
        }
        held = capture
        val previous = over
        over = target?.id
        if (capture?.track != null) {
            track(capture, point)
            invalidate()
        } else if (previous != over || capture != null) highlight(previous, target)
        return capture != null
    }

    fun move(point: Pt) { hover(point) }

    private fun track(capture: Hit, point: Pt) {
        val move = capture.track ?: return
        if (!capture.previewTrack) return move(point)
        val previous = updatingPreview
        updatingPreview = capture
        try { move(point) } finally { updatingPreview = previous }
    }

    internal fun hover(point: Pt): Hit? {
        val capture = held
        if (capture != null && !interrupted) {
            if (missingTrackedTarget(capture)) interrupted = true else track(capture, point)
        }
        val next = targets.hitAt(point)
        val previous = over
        over = next?.id
        if (held?.track != null) invalidate()
        else if (previous != over) highlight(previous, next)
        return next
    }

    fun release(point: Pt) = release(point) { it.run() }

    internal inline fun release(point: Pt, activate: (Hit) -> Unit) {
        val first = held ?: return
        val valid = !interrupted && !missingTrackedTarget(first)
        interrupted = false
        held = null
        val last = targets.hitAt(point)
        over = last?.id
        invalidate()
        // Keep the drag's initial coordinate system, but use the current button's action.
        if (first.track != null) {
            if (!valid || targets.none {
                    it.id == first.id && it.role == first.role && it.subject == first.subject &&
                        it.owner === first.owner && it.track != null && !it.passive
                }) {
                first.cancel()
                return
            }
            first.track.invoke(point)
            // The final preview callback may have unmounted this control after capture ended.
            if (first.owner?.live == false) first.cancel() else first.run()
        } else if (valid && last != null && first.matchesButton(last)) activate(last)
    }

    fun cancel() {
        val previous = held
        if (previous == null && over == null) return
        over = null
        interrupted = false
        held = null
        previous?.cancel?.invoke()
        invalidate()
    }
}
