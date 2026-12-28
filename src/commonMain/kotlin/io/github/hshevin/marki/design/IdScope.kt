package io.github.hshevin.marki.design

import io.github.hshevin.marki.TextField

/** A named type-safe key extractor. Return a stable identifier, never a position or display label. */
class StableKey<T : Any>(val namespace: String, private val value: (T) -> String) {
    init { require(namespace.isNotBlank()) { "StableKey needs a namespace" } }

    internal fun segment(item: T): String {
        val key = value(item)
        require(key.isNotBlank()) { "Empty key in '$namespace'" }
        return encodeId(namespace) + "[" + encodeId(key) + "]"
    }
}

private fun encodeId(id: String) = id.replace("%", "%25").replace("/", "%2F")
    .replace("[", "%5B").replace("]", "%5D")

/** Immutable path for native observers and custom drawings. Normal components accept local IDs. */
class UiIds private constructor(internal val prefix: String) {
    companion object { val Root = UiIds("") }

    /** Resolve without introducing a node. Outside a scope this leaves the string unchanged. */
    operator fun get(local: String): String {
        require(local.isNotBlank()) { "Empty component id under '${prefix.ifEmpty { "<root>" }}'" }
        return if (prefix.isEmpty()) local else prefix + encodeId(local)
    }

    fun scope(name: String): UiIds {
        require(name.isNotBlank()) { "Empty scope under '${prefix.ifEmpty { "<root>" }}'" }
        return UiIds(prefix + encodeId(name) + "/")
    }

    fun <T : Any> keyed(key: StableKey<T>, item: T) = UiIds(prefix + key.segment(item) + "/")
}

/** Keep registration sites, including empty scopes, without retaining any parent nodes. */
internal class IdSites {
    private class Site(val type: String, val parent: String, val index: Int) {
        override fun toString() = "$type in '$parent' at child $index"
    }

    private val nodes = mutableMapOf<String, Site>()
    private val scopes = mutableMapOf<String, Site>()
    private val fields = mutableMapOf<TextField, String>()

    fun register(
        id: String, type: String, parent: String, index: Int, scope: Boolean = false, record: IdSites? = null,
    ) {
        val site = Site(type, parent, index)
        register(id, site, scope)
        record?.register(id, site, scope)
    }

    private fun register(id: String, here: Site, scope: Boolean) {
        val locations = if (scope) scopes else nodes
        val previous = locations.put(id, here)
        require(previous == null) {
            "Duplicate ${if (scope) "scope" else "component id"} '$id' at $here. First declared as $previous. " +
                "Use a different local name or stable key."
        }
    }

    fun field(field: TextField, id: String) {
        val first = fields.put(field, id)
        require(first == null) { "TextField used at both '$first' and '$id'. Keep one instance per field." }
    }

    fun replay(sites: IdSites) {
        for ((id, site) in sites.nodes) register(id, site, false)
        for ((id, site) in sites.scopes) register(id, site, true)
        for ((field, id) in sites.fields) field(field, id)
    }
}

/** One declaration pass. A cached subtree must still collide with current IDs and fields. */
internal class IdRegistry(
    root: String, timeline: Timeline? = null, val reduced: Boolean = timeline == null,
    var regions: RegionPass? = null,
) {
    var dialog: DialogPlan? = null
    var recording: Region? = null
    var timeline = timeline
        get() {
            recording?.restrict(RegionPolicy.REDRAW_ALL)
            return field
        }
        private set
    private var sites: IdSites? = IdSites().apply {
        register(root, "Root", root, 0)
        register("$root.scroll", "ScrollBar", root, 0)
    }

    fun register(id: String, type: String, parent: Node, scope: Boolean = false) {
        checkNotNull(sites).register(id, type, parent.id, parent.children.size + 1, scope, recording?.sites)
        val region = recording ?: return
        // Forms validate live editors during declaration. Dialogs and motion use pass-local plans.
        when (type) {
            "Form" -> region.restrict(RegionPolicy.REDECLARE)
            "Dialog", "AnimatedLayout", "AnimatedVisibility", "MotionLayer" -> region.restrict(RegionPolicy.REDRAW_ALL)
        }
    }

    fun field(field: TextField, id: String) {
        checkNotNull(sites).field(field, id)
        recording?.sites?.field(field, id)
    }

    fun replay(region: Region) = checkNotNull(sites).replay(region.sites)

    /** Some component closures capture their Ui receiver. Never retain another region through it. */
    fun finish() {
        sites = null
        recording = null
        dialog = null
        timeline = null
        regions = null
    }
}

/** 给一组控件添加可嵌套的局部名称，不引入布局容器。子项仍用局部 ID。 */
fun Ui.idScope(id: String, content: Ui.() -> Unit) = scoped(ids.scope(id), "IdScope").content()

/** 用类型明确的业务键标识重复内容。插入或调整顺序后仍绑定同一对象。 */
fun <T : Any> Ui.keyed(key: StableKey<T>, item: T, content: Ui.(T) -> Unit) =
    scoped(ids.keyed(key, item), "Keyed").content(item)
