package io.github.hshevin.marki

import io.github.hshevin.marki.spi.*

/** The order is part of the bridge in window.h. Zero is reserved for the host and first query. */
enum class Role { BUTTON, ITEM, DRAG_HANDLE, TEXT, FIELD, MENU, MENU_ITEM, LIST, SCROLL_BAR, GROUP, STATUS, CHECK_BOX, SPLITTER }
enum class Act { PRESS, FOCUS, SET_TEXT, INCREMENT, DECREMENT, REVEAL, DISMISS, SET_VALUE }

data class ControlRange(
    val minimum: Double, val maximum: Double, val current: Double, val step: Double,
    /** Direction of the visible bar or separator, independent of its clipped bounds. */
    val orientation: Axis = Axis.VERTICAL,
)

private val adjustments = setOf(Act.INCREMENT, Act.DECREMENT, Act.SET_VALUE)
private val sliderActions = adjustments + Act.FOCUS

/** Use the live position for consecutive requests in the same frame. Never retain the scene. */
@FrameworkApi
fun Scene.adjustable(
    id: String, name: String, at: Rect, role: Role, range: ControlRange, parent: String?,
    position: () -> Double, hint: String? = null, change: (Double) -> Unit,
) {
    val acts = if (role == Role.DRAG_HANDLE) sliderActions else adjustments
    describe(ControlInfo(id, at, name, role, parent = parent, range = range, hint = hint, acts = acts)) { act, text ->
        if (act == Act.FOCUS) return@describe Act.FOCUS in acts
        val current = position()
        val next = when (act) {
            Act.INCREMENT -> minOf(current + range.step, range.maximum)
            Act.DECREMENT -> maxOf(current - range.step, range.minimum)
            Act.SET_VALUE -> text?.toDoubleOrNull()?.takeIf { it in range.minimum..range.maximum }
                ?: return@describe false
            else -> return@describe false
        }
        if (current == next) return@describe act == Act.SET_VALUE
        change(next)
        true
    }
}

private val press = setOf(Act.FOCUS, Act.PRESS)
private val edit = press + Act.SET_TEXT

private fun actions(role: Role, enabled: Boolean): Set<Act> = if (!enabled) emptySet() else when (role) {
    Role.BUTTON, Role.ITEM, Role.MENU_ITEM, Role.CHECK_BOX -> press
    Role.FIELD -> edit
    else -> emptySet()
}

/** Local logical coordinates, clipped to the viewport. This value retains no application callbacks. */
data class ControlInfo(
    val id: String, val at: Rect, val name: String, val role: Role,
    val enabled: Boolean = true, val selected: Boolean = false, val focused: Boolean = false,
    val parent: String? = null, val value: String? = null, val hint: String? = null,
    val index: Int = -1, val count: Int = 0, val range: ControlRange? = null,
    val offscreen: Boolean = false, val acts: Set<Act> = actions(role, enabled),
    /** Stable identity of the object an action affects, even if a toolbar or row id is reused. */
    val subject: String? = null, val readOnly: Boolean = false, val password: Boolean = false,
    val multiline: Boolean = false, val nativeEditor: Boolean = false,
)

data class SemanticNode(val serial: Long, val info: ControlInfo, val parent: Long = 0L)

data class Semantics(val revision: Long, val nodes: List<SemanticNode>, val focus: Long?) {
    fun translated(by: Pt): Semantics = if (by == Pt.ZERO || nodes.isEmpty()) this else copy(nodes = nodes.map {
        it.copy(info = it.info.copy(at = it.info.at.translate(by.x, by.y)))
    })

    companion object { val EMPTY = Semantics(0L, emptyList(), null) }
}

/** Queries and actions are delivered on the owner thread. A serial is valid only on this source. */
interface AccessibilitySource {
    fun enableSemantics()
    val semantics: Semantics
    fun perform(serial: Long, act: Act, text: String? = null): Boolean
}

/** Only the current layout owns actions. Native clients receive the immutable description above. */
internal class Binding(
    val info: ControlInfo, val hit: Hit? = null, val field: TextField? = null,
    val onFocus: (() -> Unit)? = null, val action: ((Act, String?) -> Boolean)? = null,
    val identity: Any? = field, val owner: InputOwner? = null, val block: String? = null,
)

internal class SemanticTree {
    // A row may move, but replacing it, its parent or a field instance retires its old serial.
    private data class Identity(
        val id: String, val role: Role, val parent: Long, val subject: String?, val objectKey: Any?, val region: InputOwner?,
    )
    private var next = 0L
    private var identities: Map<Identity, Long> = emptyMap()
    var bindings: Map<Long, Binding> = emptyMap()
        private set
    var snapshot = Semantics.EMPTY
        private set
    var focus: Long? = null
        private set

    fun clear() {
        identities = emptyMap()
        bindings = emptyMap()
        focus = null
        if (snapshot.nodes.isNotEmpty()) snapshot = Semantics(snapshot.revision + 1, emptyList(), null)
    }

    fun retireInputs() {
        if (bindings.values.any { it.owner?.live == false }) {
            publish(bindings.values.filterNot { it.owner?.live == false })
        }
    }

    fun publish(entries: List<Binding>, move: FocusMove? = null) {
        val ids = mutableMapOf<Identity, Long>()
        val parents = mutableMapOf<String, Long>()
        val active = mutableMapOf<Long, Binding>()
        val nodes = ArrayList<SemanticNode>(entries.size)
        // Parents are declared before their children. Drop ambiguous ids instead of picking an action.
        val duplicate = entries.groupingBy { it.info.id }.eachCount().filterValues { it > 1 }.keys
        for (entry in entries) {
            val info = entry.info
            if (info.id in duplicate) continue
            val parent = if (info.parent == null) 0L else parents[info.parent] ?: continue
            val key = Identity(info.id, info.role, parent, info.subject, entry.hit?.submission ?: entry.identity, entry.owner)
            val serial = identities[key]?.takeUnless { bindings[it]?.owner?.live == false } ?: ++next
            ids[key] = serial
            parents[info.id] = serial
            active[serial] = entry
            if (move != null && !move.block && move.id == info.id && entry.owner === move.owner && move.owner.live &&
                (entry.hit != null || info.slider) && info.enabled && !info.offscreen && Act.FOCUS in info.acts) {
                focus = serial
            }
            nodes.add(SemanticNode(serial, info, parent))
        }
        if (move?.block == true && move.id != null && move.owner.live) {
            val run = checkNotNull(move.run)
            val stops = active.filterValues {
                it.owner === move.owner && it.block == move.id && it.info.role != Role.FIELD &&
                    it.info.enabled && !it.info.offscreen && Act.FOCUS in it.info.acts
            }.keys.toList()
            var index = if (run.reverse) stops.lastIndex else 0
            while (run.steps.isNotEmpty()) {
                val next = index + if (run.steps.first()) -1 else 1
                if (next !in stops.indices) break
                run.steps.removeFirst()
                index = next
            }
            focus = stops.getOrNull(index)
        }
        identities = ids
        bindings = active
        val explicit = nodes.lastOrNull { it.info.focused && it.info.enabled && !it.info.offscreen }?.serial
        focus = focus?.takeIf { id ->
            val info = active[id]?.info
            info != null && info.enabled && !info.offscreen && Act.FOCUS in info.acts
        }
        // A reader can move to an action beside the active editor without ending text entry.
        val focused = if (active[explicit]?.info?.role == Role.FIELD) focus ?: explicit else explicit ?: focus
        for ((index, node) in nodes.withIndex()) {
            val here = node.serial == focused
            if (node.info.focused != here) nodes[index] = node.copy(info = node.info.copy(focused = here))
        }
        if (snapshot.focus != focused || snapshot.nodes != nodes) {
            snapshot = Semantics(snapshot.revision + 1, nodes, focused)
        }
    }

    fun target(serial: Long, act: Act): Binding? {
        val entry = bindings[serial] ?: return null
        if (entry.owner?.live == false) return null
        val info = entry.info
        if (!info.enabled || act !in info.acts || (info.offscreen && act != Act.REVEAL)) return null
        if (act == Act.SET_TEXT && (info.readOnly || info.nativeEditor)) return null
        return entry
    }

    fun focus(serial: Long?) { focus = serial }
}
