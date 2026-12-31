package io.github.hshevin.marki.design

import io.github.hshevin.marki.*
import io.github.hshevin.marki.spi.*

/** Geometry only. A saved region can share its branch. Do not retain Node,
 * layout callbacks, painters, input actions or a borrowed Scene for traversal. */
internal open class ControlEntry(
    val id: String, val role: Role? = null, var subject: String? = null, val field: TextField? = null,
    val block: Boolean = false, val parent: String? = null, val revision: Any? = null,
    val enabled: Boolean = true,
) {
    lateinit var box: Rect
    var clips = false
    var hidden = false
    var scroll: ScrollState? = null
    private var children: MutableList<ControlEntry>? = null

    fun append(child: ControlEntry) {
        val list = children ?: mutableListOf<ControlEntry>().also { children = it }
        list += child
    }

    open fun place(at: Rect, layer: GroupLayer?, motion: Boolean) {
        box = at
        clips = layer != null || motion
        hidden = layer?.exiting == true || layer?.pose?.hidden == true
        if (layer != null) subject = layer.subject
    }

    fun visit(port: ScrollPort, prefix: String?, clip: Rect?, fields: Boolean, emit: (TabStop, (Boolean) -> Boolean) -> Unit) {
        if (hidden || !enabled || role == Role.TEXT) return
        val limit = if (!clips) clip else if (clip == null) box else clip.intersection(box) ?: return
        val context = scopedSubject(prefix, subject)
        val at = box
        if (role != null && fields == (field != null) && at.w > 0 && at.h > 0 && (limit == null || at.overlaps(limit))) {
            emit(TabStop(id, role, context, field, port.side(at), block, parent, revision)) { reverse ->
                val height = port.availableHeight
                when {
                    !block || at.h <= height -> port.reveal(at.top, at.bottom)
                    reverse -> port.reveal(at.bottom - height, at.bottom)
                    else -> port.reveal(at.top, at.top + height)
                }
            }
            if (block) return
        }
        val items = children ?: return
        val state = scroll
        if (state == null) {
            for (child in items) child.visit(port, context, limit, fields, emit)
        } else if (at.w > 0 && at.h > 0 && (limit == null || at.overlaps(limit))) {
            val content = items.single()
            // Multiple Tabs can change the live offset before the next arrangement.
            val inner = ScrollPort(state, at, port, content.id, at.y - content.box.y)
            content.visit(inner, context, null, fields, emit)
        }
    }
}

internal class ControlLayout(private val root: ControlEntry, private val page: ScrollPort, private val scope: String?) {
    fun visit(fields: Boolean, emit: (TabStop, (Boolean) -> Boolean) -> Unit) = root.visit(page, scope, null, fields, emit)
}
