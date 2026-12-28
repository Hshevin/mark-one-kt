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

/** One declaration pass. Diagnostics include both locations without evaluating callbacks or field contents. */
internal class IdRegistry(root: String, val timeline: Timeline? = null, val reduced: Boolean = timeline == null) {
    var dialog: DialogPlan? = null
    private class Site(val type: String, val parent: String, val index: Int) {
        override fun toString() = "$type in '$parent' at child $index"
    }

    private val nodes = mutableMapOf(root to Site("Root", root, 0), "$root.scroll" to Site("ScrollBar", root, 0))
    private val scopes = mutableMapOf<String, Site>()
    private val fields = mutableMapOf<TextField, String>()

    fun register(id: String, type: String, parent: Node, scope: Boolean = false) {
        val here = Site(type, parent.id, parent.children.size + 1)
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
}

/** 给一组控件添加可嵌套的局部名称，不引入布局容器。子项仍用局部 ID。 */
fun Ui.idScope(id: String, content: Ui.() -> Unit) = scoped(ids.scope(id), "IdScope").content()

/** 用类型明确的业务键标识重复内容。插入或调整顺序后仍绑定同一对象。 */
fun <T : Any> Ui.keyed(key: StableKey<T>, item: T, content: Ui.(T) -> Unit) =
    scoped(ids.keyed(key, item), "Keyed").content(item)
