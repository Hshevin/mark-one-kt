package io.github.hshevin.marki.design

import io.github.hshevin.marki.*

/** The cross axis of a row or column. */
enum class Align { START, CENTER, END, STRETCH }

/** Surplus follows [weight] along the parent axis. A fixed dimension never grows. */
data class Size(
    val width: Double? = null, val height: Double? = null,
    val minWidth: Double = 0.0, val maxWidth: Double = Double.POSITIVE_INFINITY,
    val minHeight: Double = 0.0, val maxHeight: Double = Double.POSITIVE_INFINITY,
    val weight: Double = 0.0,
) {
    init {
        require(minWidth.isFinite() && minWidth >= 0 && maxWidth >= minWidth)
        require(minHeight.isFinite() && minHeight >= 0 && maxHeight >= minHeight)
        require(width == null || width.isFinite() && width in minWidth..maxWidth)
        require(height == null || height.isFinite() && height in minHeight..maxHeight)
        require(weight.isFinite() && weight >= 0)
    }

    internal fun width(value: Double) = width ?: value.coerceIn(minWidth, maxWidth)
    internal fun height(value: Double) = height ?: value.coerceIn(minHeight, maxHeight)

    companion object {
        val Natural = Size()
        val Grow = Size(weight = 1.0)
    }
}

enum class Overflow { WRAP, ELLIPSIS, ERROR }

/** Optional one-frame observations. No callbacks, field values or Scene references are retained. */
data class Placement(
    val id: String, val parent: String?, val component: String,
    val bounds: Rect, val viewport: Rect, val minimumWidth: Double, val minimumHeight: Double,
    val layer: Layer = Layer.CONTENT,
)

enum class Layer { CONTENT, SCROLL, OVERLAY, CUSTOM }

data class LabelMetrics(
    val id: String, val bounds: Rect, val advance: Double?, val style: TextStyle,
    val foreground: Rgba, val background: Rgba, val overflow: Overflow, val enabled: Boolean,
)

interface LayoutObserver {
    fun placed(item: Placement)
    fun label(item: LabelMetrics) {}
}

internal data class Extent(val width: Double, val height: Double, val minimum: Double = width)

/** Only explicit regions have a memo. A scrollbar probe needs aggregate sizes only. The live
 * children (including wrapped lines in text declarations) belong to exactly one width. */
internal class RegionLayout(private val nested: List<RegionLayout>) {
    class Flow(val width: Double, val height: Double, val minHeight: Double, val reads: StateReads)

    val intrinsic = StateReads()
    var placement = StateReads()
    var measured = false
    var current: Flow? = null
    var probe: Flow? = null
    var arranged: Rect? = null
    var changed = false

    fun valid() = intrinsic.current() && placement.current() && current?.reads?.current() != false &&
        (probe === current || probe?.reads?.current() != false)

    /** The previous content width can become the next full width. Reuse the corresponding
     * subtree reads before the narrower pass replaces them, even across ordinary containers. */
    fun probeCurrent() {
        if (probe === current) return
        changed = true
        probe = current
        for (child in nested) child.probeCurrent()
    }

    fun subscribe(area: Rect?) {
        intrinsic.subscribe(area)
        placement.subscribe(area)
        current?.reads?.subscribe(area)
        if (probe !== current) probe?.reads?.subscribe(area)
    }

    fun discardFlow() {
        changed = true
        current = null
        arranged = null
    }
}

private val unplaced = Rect(0.0, 0.0, 0.0, 0.0)

/** Row breaks are computed from measured minima before distributing width. Height is resolved
 * afterwards, including wrapped text. Only an explicit [Ui.region] can outlive a paint. */
internal class Node(
    val id: String, val component: String, val theme: Theme, val size: Size,
    val group: Group? = null, val measure: (Scene) -> Extent = { Extent(0.0, 0.0) },
    val heightAt: ((Scene, Double) -> Double)? = null,
    val unboundedInk: Boolean = false,
    val ink: InkBounds? = null,
    val wrapsAfter: Boolean = false,
    val customDrawing: Boolean = false,
    val draw: Frame.(Node, Rect, Rgba) -> Unit = { _, _, _ -> },
) {
    private var descendants: MutableList<Node>? = null
    val children get() = descendants ?: mutableListOf<Node>().also { descendants = it }
    val childCount get() = descendants?.size ?: 0
    fun append(node: Node) {
        children += node
        node.controls?.let { controls?.append(it) }
    }

    var layoutMotion: LayoutMotion? = null
    var layer: GroupLayer? = null
    var controls: ControlEntry? = when {
        customDrawing -> ControlEntry(id, Role.GROUP, block = true)
        group != null -> ControlEntry(id)
        else -> null
    }
    val field get() = controls?.field
    var register: (ControlRegistration.(Node, Rect) -> Unit)? = null
    var regionLayout: RegionLayout? = null

    fun fieldBox(target: TextField): Rect? = if (field === target) bounds
        else descendants?.firstNotNullOfOrNull { it.fieldBox(target) }

    fun ownsEditor(editor: TextField, state: UiState): Boolean =
        field === editor || state.input[id]?.owns(editor) == true || descendants?.any { it.ownsEditor(editor, state) } == true
    var preferred = 0.0
        private set
    var minimum = 0.0
        private set
    var height = 0.0
        private set
    var minHeight = 0.0
        private set
    private var measured = 0.0
    private var contentHeight = 0.0
    var width = 0.0
        private set
    private var arrangement: LayoutResult? = null
    var bounds = unplaced
        private set
    var paintBounds: Rect? = null
    var paintIndex: PaintIndex? = null

    fun measureTree(scene: Scene) {
        val layout = regionLayout ?: return measureContent(scene)
        if (layout.measured) return
        layout.intrinsic.collect { measureContent(scene) }
        layout.measured = true
    }

    private fun measureContent(scene: Scene) {
        val g = group
        if (g == null) {
            val content = measure(scene)
            measured = content.height
            preferred = size.width(content.width)
            minimum = size.width(content.minimum).coerceAtMost(preferred)
            return
        }
        children.forEach { it.measureTree(scene) }
        val scope = LayoutChildren(children)
        val widths = try { g.policy.intrinsic(scope) } finally { scope.finish() }
        minimum = size.width(widths.minimum)
        preferred = size.width(widths.preferred).coerceAtLeast(minimum)
    }

    /** Each scroll owner chooses its final width independently. Only nodes that borrowed
     * aggregate heights from a different width can need materialization after that choice. */
    fun measurePage(
        scene: Scene, available: Double, viewport: Double, reserveInside: ((Double) -> Unit)? = null,
    ): Double {
        measureTree(scene)
        val deferred = mutableListOf<Node>()
        reflow(scene, available, deferred)
        val bar = if (minHeight > viewport) minOf(10.0, available / 4) else 0.0
        if (bar > 0) {
            reserveInside?.invoke(bar)
            reflow(scene, if (reserveInside == null) available - bar else available)
        }
        for (node in deferred) {
            if (node.regionLayout?.current?.width != node.width) node.reflow(scene, node.width)
        }
        return bar
    }

    fun reflow(scene: Scene, available: Double) = reflow(scene, available, null)

    private fun reflow(scene: Scene, available: Double, probe: MutableList<Node>?) {
        width = available
        val layout = regionLayout ?: return flowContent(scene, probe)
        val known = if (layout.current?.width == available) layout.current else if (probe != null) layout.probe else null
        if (known?.width == available) {
            height = known.height
            minHeight = known.minHeight
            if (probe != null) {
                if (known === layout.current) layout.probeCurrent() else probe.add(this)
            }
            return
        }
        layout.discardFlow()
        val reads = StateReads()
        reads.collect { flowContent(scene, probe) }
        layout.current = RegionLayout.Flow(width, height, minHeight, reads)
        if (probe != null || layout.probe?.width == available) layout.probe = layout.current
    }

    private fun flowContent(scene: Scene, probe: MutableList<Node>?) {
        val g = group
        if (g == null) {
            contentHeight = heightAt?.invoke(scene, width) ?: measured
            height = size.height(contentHeight)
            minHeight = if (size.weight > 0) size.height(0.0) else height
            return
        }
        val flow = LayoutMeasure(children, width) { child, w -> child.reflow(scene, w, probe) }
        val result = flow.run(g.policy)
        arrangement = result
        height = size.height(result.height)
        minHeight = size.height(result.minimumHeight)
    }

    fun arrange(at: Rect) {
        if (regionLayout?.arranged == at) return
        val memo = regionLayout
        memo?.changed = true
        memo?.arranged = null
        bounds = at
        controls?.place(at, layer, layoutMotion != null)
        val result = arrangement
        if (result != null) {
            val scope = LayoutPlacement(children, at)
            if (memo == null) scope.run(result) else {
                val reads = StateReads()
                reads.collect { scope.run(result) }
                memo.placement = reads
            }
        }
        indexPaint(measured, contentHeight)
        memo?.arranged = at
    }
}
