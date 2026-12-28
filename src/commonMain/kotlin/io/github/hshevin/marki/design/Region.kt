package io.github.hshevin.marki.design

import io.github.hshevin.marki.*
import kotlin.reflect.KClass

/** 按稳定 ID 复用纵向子树。块内直接读取 stateOf。普通参数、动作和状态对象的替换放入不可变的 inputs，没有时传 Unit。 */
fun Ui.region(
    id: String, inputs: Any?, size: Size = Size.Natural, content: Ui.() -> Unit,
) {
    val path = ids.scope(id)
    val pass = registry.regions
    val bounded = stretchedColumn && size.height != null
    val prior = pass?.find(path.prefix, inputs, theme, size, bounded, content::class)
    val saved = prior?.takeIf { it.current() }
    val node = saved?.node ?: Node(ids[id], "Region", theme, size,
        Group(Axis.VERTICAL, Align.STRETCH, 0.0, 0.0)).also {
        // Clip drawing, hits and semantics together, including when content outgrows a fixed height.
        it.layer = GroupLayer(MotionPose.Identity)
    }
    add(node)
    registry.register(path.prefix, "Region", node, scope = true)
    if (pass == null) return child(node, path).content()
    val parent = registry.recording
    val entry = saved ?: Region(path.prefix, node, inputs, bounded, content::class, prior?.identity ?: Any())
    if (saved != null) pass.replay(registry, saved)
    else {
        registry.recording = entry
        try {
            entry.reads.collect { child(node, path).content() }
        } finally {
            registry.recording = parent
        }
        pass.add(entry)
    }
    parent?.children?.add(entry)
    parent?.restrict(entry.policy)
}

/** A live form must be declared again, but its bounds can remain unchanged. A modal or
 * animated group additionally affects drawing outside the current layout. */
internal enum class RegionPolicy { REUSE, REDECLARE, REDRAW_ALL }

/** A declaration captures only its own reads. A changed nested declaration reopens the path to
 * it so that the parent supplies fresh inputs. Other branches still replay independently. */
internal class Region(
    val path: String, val node: Node, val inputs: Any?, val bounded: Boolean,
    val contentType: KClass<*>, val identity: Any,
) {
    val reads = StateReads()
    val sites = IdSites()
    val children = mutableListOf<Region>()
    var policy = RegionPolicy.REUSE
        private set

    fun restrict(next: RegionPolicy) {
        policy = maxOf(policy, next)
    }

    fun current(): Boolean = reads.current() && node.regionLayout?.valid() != false &&
        children.all { it.current() }
}

// The measurement service supplies the same key to equivalent paint and input-only contexts.
// Unidentified canvases may reuse declarations but always run measurement and layout.
internal interface TextMeasurementCanvas {
    val textMeasurementKey: Any?
}

internal fun Scene.regionEnvironment(host: Surface?): Any? {
    if (nativeSurface !== host || !density.isFinite() || density <= 0.0) return null
    val key = (canvas as? TextMeasurementCanvas)?.textMeasurementKey ?: return null
    return key to density
}

// Older surfaces always redraw the entire view.
private fun Surface.expandRegionDamage() {}

/** The path and bounds identify the live region. Keep only value metadata from its declaration,
 * never its inputs, controls, validation or submit callbacks. */
private data class LiveGeometry(val type: KClass<*>, val theme: Theme, val size: Size, val subject: String?)

internal data class RegionPlacement(val identity: Any, val bounds: Rect, val area: Rect?)

/** One successful declaration, independently of the last on-screen geometry. Never retain a
 * Scene, Canvas, registry, or the previous pass through the new one. */
internal class RegionStore {
    var entries: Map<String, Region> = emptyMap()
    var environment: Any? = null
    var subject: String? = null
    var paintedTheme: Theme? = null
    var painted: Map<String, RegionPlacement> = emptyMap()
    var revision = 0
        private set

    fun clear() {
        revision++
        entries = emptyMap()
        environment = null
        subject = null
        paintedTheme = null
        painted = emptyMap()
    }
}

internal class RegionPass(
    private val store: RegionStore, private val environment: Any?, private val subject: String?,
) {
    private val revision = store.revision
    private val active = mutableMapOf<String, Region>()
    private var paintedTheme: Theme? = null
    private var painted: Map<String, RegionPlacement>? = null
    private var hints: Map<String, RegionPlacement> = emptyMap()
    private var redrawAll = false
    val cancelled get() = revision != store.revision

    fun find(path: String, inputs: Any?, theme: Theme, size: Size, bounded: Boolean, type: KClass<*>): Region? {
        val old = store.entries[path] ?: return null
        return old.takeIf {
            environment == store.environment && subject == store.subject && it.node.theme == theme && it.node.size == size &&
                it.bounded == bounded && it.contentType == type && it.inputs == inputs
        }
    }

    fun add(region: Region) {
        if (region.policy == RegionPolicy.REDRAW_ALL) redrawAll = true
        if (region.policy == RegionPolicy.REUSE && environment != null)
            region.node.regionLayout = RegionLayout(region.children.mapNotNull { it.node.regionLayout })
        active[region.path] = region
    }

    fun replay(registry: IdRegistry, region: Region) {
        registry.replay(region)
        for (child in region.children) replay(registry, child)
        active[region.path] = region
    }

    fun placed(scene: Scene, bounds: Rect, theme: Theme, host: Surface?, overlay: Boolean) {
        if (host == null) return
        // A borrowed or detached scene has no proven coordinates in this Surface. It must not
        // advance the reference frame for the next real paint.
        if (scene.nativeSurface !== host) return host.expandRegionDamage()
        val full = redrawAll || overlay || scene.layer != null || scene.capturesLayer || scene.suspendNative
        if (full || store.paintedTheme != null && store.paintedTheme != theme) host.expandRegionDamage()
        if (!scene.layoutOnly) paintedTheme = theme
        if (active.isEmpty() && store.painted.isEmpty()) return
        val clip = if (full) null else scene.nativeClip(bounds)
        val origin = scene.offset + bounds.topLeft
        val next = mutableMapOf<String, RegionPlacement>()
        for ((path, region) in active) {
            val at = region.node.bounds.translate(origin.x, origin.y)
            val area = if (region.bounded && region.policy == RegionPolicy.REUSE) clip?.intersection(at) else null
            val identity = if (region.policy == RegionPolicy.REDECLARE)
                LiveGeometry(region.contentType, region.node.theme, region.node.size, subject) else region.identity
            next[path] = RegionPlacement(identity, at, area)
        }
        val moved = store.painted != next
        if (moved && !full) host.expandRegionDamage()
        if (!scene.layoutOnly || !moved) hints = next
        if (!scene.layoutOnly) painted = next
    }

    fun commit(finalEnvironment: Any?) {
        if (cancelled) return
        // A platform may have withdrawn its key after an unavailable advance during this pass.
        val stable = finalEnvironment == environment
        for ((path, region) in active) {
            val area = hints[path]?.area
            region.reads.subscribe(area)
            region.node.regionLayout?.subscribe(area)
            if (stable) region.node.regionLayout?.changed = false else region.node.regionLayout = null
        }
        active.values.removeAll { it.policy != RegionPolicy.REUSE }
        store.entries = active
        store.environment = if (active.isEmpty() || !stable) null else environment
        store.subject = if (active.isEmpty()) null else subject
        paintedTheme?.let { store.paintedTheme = it }
        painted?.let { store.painted = it }
    }

    fun abort() {
        if (cancelled) return
        // A failed reflow can leave wrapped lines at the tentative width. Invalidate just those
        // layouts and their ancestors, in child-first order. Measurements and other branches survive.
        for (region in store.entries.values) {
            val layout = region.node.regionLayout ?: continue
            // A replacement parent can write a reused child's x, y or row height even when
            // the child's own width is unchanged and the pass fails before arrange.
            val replaced = active[region.path] !== region
            val changedChild = region.children.any { child ->
                child.node.regionLayout?.changed == true || replaced && active[child.path] === child
            }
            if (layout.changed || changedChild) {
                layout.discardFlow()
                layout.probe = null
            }
        }
    }
}
