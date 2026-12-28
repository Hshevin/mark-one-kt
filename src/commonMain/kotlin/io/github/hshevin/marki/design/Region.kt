package io.github.hshevin.marki.design

import io.github.hshevin.marki.*

/** 按稳定 ID 复用纵向子树。块内直接读取 stateOf。普通参数、动作和状态对象的替换放入不可变的 inputs，没有时传 Unit。 */
fun Ui.region(
    id: String, inputs: Any?, size: Size = Size.Natural, content: Ui.() -> Unit,
) {
    val path = ids.scope(id)
    val pass = registry.regions
    val saved = pass?.find(path.prefix, inputs, theme, size)
    val node = saved?.node ?: Node(ids[id], "Region", theme, size,
        Group(Axis.VERTICAL, Align.STRETCH, 0.0, 0.0)).also {
        // Clip drawing, hits and semantics together, including when content outgrows a fixed height.
        it.layer = GroupLayer(MotionPose.Identity)
    }
    add(node)
    val local = child(node).scoped(path, "Region")
    if (pass == null) return local.content()
    val parent = registry.recording
    val entry = saved ?: Region(path.prefix, node, inputs, stretchedColumn && size.height != null)
    if (saved != null) pass.replay(registry, saved)
    else {
        registry.recording = entry
        try {
            regionReads(entry.reads) { local.content() }
        } finally {
            registry.recording = parent
        }
        pass.add(entry)
    }
    parent?.children?.add(entry)
    if (entry.dynamic) parent?.dynamic = true
}

/** A declaration captures only its own reads. A changed nested declaration reopens the path to
 * it so that the parent supplies fresh inputs. Other branches still replay independently. */
internal class Region(val path: String, val node: Node, val inputs: Any?, val bounded: Boolean) {
    val reads = mutableMapOf<ObservableState<*>, Long>()
    val sites = IdSites()
    val children = mutableListOf<Region>()
    var dynamic = false

    fun current(): Boolean = reads.all { (state, revision) -> state.revision == revision } &&
        children.all { it.current() }
}

// The measurement service supplies the same key to equivalent paint and input-only contexts.
// Unidentified canvases may reuse declarations but always run measurement and layout.
internal interface TextMeasurementCanvas {
    val textMeasurementKey: Any?
}

internal fun Scene.regionEnvironment(): Any? {
    val key = (canvas as? TextMeasurementCanvas)?.textMeasurementKey ?: return null
    return key to density
}

// Older surfaces always redraw the entire view.
private fun Surface.expandRegionDamage() {}

/** One successful declaration, independently of the last on-screen geometry. Never retain a
 * Scene, Canvas, registry, or the previous pass through the new one. */
internal class RegionStore {
    var entries: Map<String, Region> = emptyMap()
    var environment: Any? = null
    var painted: Map<String, Rect?> = emptyMap()
    var revision = 0
        private set

    fun clear() {
        revision++
        entries = emptyMap()
        environment = null
        painted = emptyMap()
    }
}

internal class RegionPass(private val store: RegionStore, private val environment: Any?) {
    private val revision = store.revision
    private val active = mutableMapOf<String, Region>()
    private var painted: Map<String, Rect?>? = null
    val cancelled get() = revision != store.revision

    fun find(path: String, inputs: Any?, theme: Theme, size: Size): Region? {
        val old = store.entries[path] ?: return null
        return old.takeIf {
            environment == store.environment && it.node.theme == theme && it.node.size == size &&
                it.inputs == inputs && it.current()
        }
    }

    fun add(region: Region) {
        if (!region.dynamic && environment != null) region.node.regionLayout = RegionLayout()
        active[region.path] = region
    }

    fun replay(registry: IdRegistry, region: Region) {
        registry.replay(region)
        active[region.path] = region
        for (child in region.children) replay(registry, child)
    }

    fun finishProbes(scene: Scene) {
        for (region in active.values) region.node.finishProbe(scene)
    }

    fun placed(scene: Scene, bounds: Rect, host: Surface?, overlay: Boolean) {
        if (active.isEmpty() && store.painted.isEmpty()) return
        val clip = if (overlay || scene.layer != null) null else scene.nativeClip(bounds)
        val origin = scene.offset + bounds.topLeft
        val next = mutableMapOf<String, Rect?>()
        for ((path, region) in active) {
            val at = region.node.bounds.translate(origin.x, origin.y)
            val area = if (region.bounded && !region.dynamic) clip?.intersection(at) else null
            next[path] = area
            val previous = store.painted[path]
            subscribeReads(region.reads.keys, if (scene.layoutOnly && previous != area) null else area)
        }
        if (store.painted != next || environment != store.environment) host?.expandRegionDamage()
        if (!scene.layoutOnly) painted = next
    }

    fun commit() {
        if (cancelled) return
        store.entries = active.filterValues { !it.dynamic }
        store.environment = environment
        painted?.let { store.painted = it }
    }

    fun abort() {
        // A failed reflow can leave wrapped lines at the tentative width. The last successful
        // declarations, reads and damage coordinates stay live. Re-establish geometry before use.
        if (!cancelled && environment != null)
            for (region in store.entries.values) region.node.regionLayout = RegionLayout()
    }
}
