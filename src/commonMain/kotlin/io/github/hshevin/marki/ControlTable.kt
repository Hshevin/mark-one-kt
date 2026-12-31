package io.github.hshevin.marki

import io.github.hshevin.marki.spi.*

/** A layout supplies the order. Native placements and active bindings supply
 * the live endpoints, including host controls and the children of dynamic
 * blocks. Never take order from the reader snapshot or keep old actions. */
internal class ControlTable(private val regions: SurfaceRegions, private val controls: Controls) {
    data class Placement(
        val box: Rect, val style: FieldStyle, val density: Double, val id: String,
        val owner: InputOwner? = null, val subject: String? = null, val label: String,
    )

    val fields = linkedMapOf<TextField, Placement>()
    fun field(field: TextField): TabEntry? {
        var result: TabEntry? = null
        regions.visitControls(true) { owner, stop, reveal ->
            if (stop.field === field) result = TabEntry(owner, stop.id, field, stop = stop, reveal = reveal)
        }
        return result
    }

    fun order(fieldsOnly: Boolean = false): List<TabEntry> {
        val order = Order()
        if (fieldsOnly) {
            for ((field, placement) in fields) order.endpoint(TabEntry(placement.owner, placement.id, field))
        } else controls.bindings?.forEach { (serial, binding) ->
            val info = binding.info
            if (info.role != Role.FIELD && info.enabled && !info.offscreen && Act.FOCUS in info.acts &&
                binding.owner?.live != false)
                order.endpoint(TabEntry(binding.owner, info.id, serial = serial, block = binding.block))
        }
        regions.visitControls(fieldsOnly, order::declare)
        return order.finish()
    }

    /** One forward pass through the declaration. Scene-only controls keep
     * their position before the next named anchor. A block consumes exactly
     * the members published by this owner, even when drawing was clipped. */
    private class Order {
        private val live = mutableListOf<TabEntry>()
        private val positions = mutableMapOf<InputOwner, MutableMap<String, Int>>()
        private val ordered = mutableListOf<TabEntry>()
        private var cursor = 0

        fun endpoint(entry: TabEntry) {
            entry.owner?.let { owner ->
                positions.getOrPut(owner) { mutableMapOf() }.getOrPut(entry.block ?: entry.id) { live.size }
            }
            live += entry
        }

        fun declare(owner: InputOwner, stop: TabStop, reveal: (Boolean) -> Boolean) {
            val start = positions[owner]?.get(stop.id)
            if (start == null) {
                ordered += TabEntry(owner, stop.id, stop.field, stop = stop, reveal = reveal)
                return
            }
            if (start < cursor) return
            while (cursor < start) ordered += live[cursor++]
            do {
                val entry = live[cursor++]
                entry.stop = stop
                entry.reveal = reveal
                ordered += entry
            } while (stop.block && cursor < live.size && live[cursor].owner === owner && live[cursor].block == stop.id)
        }

        fun finish(): List<TabEntry> {
            while (cursor < live.size) ordered += live[cursor++]
            return ordered
        }
    }
}
