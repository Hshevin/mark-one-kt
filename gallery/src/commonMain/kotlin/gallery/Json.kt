package gallery

import io.github.hshevin.marki.*
import io.github.hshevin.marki.design.*

private fun String.quoted() = buildString {
    append('"')
    for (c in this@quoted) {
        when (c) {
            '"', '\\' -> { append('\\'); append(c) }
            '\n' -> append("\\n")
            '\r' -> append("\\r")
            '\t' -> append("\\t")
            else -> if (c < ' ') append("\\u" + c.code.toString(16).padStart(4, '0')) else append(c)
        }
    }
    append('"')
}

private fun json(value: Any?): String = when (value) {
    null -> "null"
    is String -> value.quoted()
    is Boolean, is Int, is Double -> value.toString()
    is Enum<*> -> value.name.quoted()
    is Rect -> "[${value.x},${value.y},${value.w},${value.h}]"
    is Rgba -> json(value.toList())
    is Iterable<*> -> value.joinToString(",", "[", "]") { json(it) }
    is Map<*, *> -> value.entries.joinToString(",", "{", "}") { json(it.key) + ":" + json(it.value) }
    else -> error("Unsupported report type")
}

internal fun Snapshot.json(): String = json(mapOf(
    "page" to options.page, "width" to options.width, "height" to options.height,
    "scale" to options.scale, "theme" to options.appearance.name.lowercase(),
    "density" to options.density.name.lowercase(), "state" to options.state,
    "layout" to placements.map {
        mapOf("id" to it.id, "parent" to it.parent, "component" to it.component, "bounds" to it.bounds,
            "viewport" to it.viewport, "minimum" to listOf(it.minimumWidth, it.minimumHeight), "layer" to it.layer)
    },
    "labels" to labels.map {
        mapOf("id" to it.id, "bounds" to it.bounds, "advance" to it.advance, "size" to it.style.size,
            "lineHeight" to it.style.lineHeight, "weight" to it.style.weight, "italic" to it.style.italic, "enabled" to it.enabled,
            "foreground" to it.foreground, "background" to it.background,
            "contrast" to contrastRatio(it.foreground, it.background), "overflow" to it.overflow)
    },
    "accessibility" to nodes.map { item ->
        mapOf("id" to item.id, "parent" to item.parent, "role" to item.role, "name" to item.name,
            "bounds" to item.at, "enabled" to item.enabled, "selected" to item.selected,
            "focused" to item.focused, "offscreen" to item.offscreen, "actions" to item.acts,
            "hint" to item.hint, "readOnly" to item.readOnly, "password" to item.password,
            "index" to item.index, "count" to item.count,
            "range" to item.range?.let { listOf(it.minimum, it.current, it.maximum) })
    },
    "hits" to hits.map { (id, box) -> mapOf("id" to id, "bounds" to box) },
) + data?.let { mapOf("data" to it) }.orEmpty())
