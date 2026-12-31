package io.github.hshevin.marki.design

import io.github.hshevin.marki.*
import io.github.hshevin.marki.spi.*

/** 为条目提供读屏集合和总数。子项按无间距纵列排列，可嵌套 layout。保留原有 ID 和页面滚动。 */
fun Ui.collection(
    id: String, name: String, count: Int, size: Size = Size.Natural, content: Ui.() -> Unit,
) = declareCollection(id, name, count, null, size, content)

internal fun Ui.declareCollection(
    id: String, name: String, count: Int, navigation: CollectionNavigation?, size: Size, content: Ui.() -> Unit,
) {
    require(name.isNotBlank() && count >= 0)
    val list = ItemCollection(ids[id], name, count)
    val group = Group(Axis.VERTICAL, Align.STRETCH, 0.0, 0.0)
    group.collection = list
    val node = Node(list.id, "Collection", theme, size, group)
    if (navigation != null) {
        val block = ControlEntry(node.id, Role.GROUP, block = true, revision = navigation.revision)
        node.controls = block
        val path = ids
        node.register = { _, _ ->
            bind(list.id, block.box, CollectionInput(state, list, navigation, path, scoped(null), block, port))
        }
    }
    node.layer = GroupLayer(MotionPose.Identity)
    add(node)
    val outer = registry.collection
    registry.collection = CollectionScope(list, registry.recording)
    try { child(node).content() } finally { registry.collection = outer }
}

/** index 是全局零基索引。hit 是行内局部命中框。custom 在整行的 Scene 中自绘并可注册子操作，draw 只绘制。声明可见行和相邻行以支持读屏滚动。 */
fun Ui.collectionItem(
    id: String, name: String, index: Int, enabled: Boolean = true, selected: Boolean = false,
    hint: String? = null, subject: String? = null, size: Size = Size.Natural,
    measure: ControlMeasure.() -> ControlSize = { ControlSize(0.0, 0.0) }, onPress: ControlAction.() -> Unit,
    onKey: (ControlAction.(Key) -> Boolean)? = null, onWheel: ((dx: Double, dy: Double) -> Boolean)? = null,
    hit: Rect? = null, custom: (Scene.(Rect) -> Unit)? = null, draw: ControlDraw.() -> Unit = {},
) {
    require(hit == null || hit.right.isFinite() && hit.bottom.isFinite() && hit.w > 0 && hit.h > 0)
    val member = member(id, name, index, Role.ITEM, enabled, selected, hint, subject, hit)
    measuredControl(id, "CollectionItem", name, null, Role.ITEM, enabled, selected, subject, size, measure,
        draw, member, custom) { entry, at ->
        action(entry, at, name, selected, hint, member, onPress, onKey, onWheel)
    }
}

/** 自行测量并绘制整行。保留测量、事件和绘图参数的位置，局部命中与宿主自绘使用上方的完整签名。 */
public fun Ui.collectionItem(
    id: String, name: String, index: Int, enabled: Boolean = true, selected: Boolean = false,
    hint: String? = null, subject: String? = null, size: Size = Size.Natural,
    measure: ControlMeasure.() -> ControlSize, onPress: ControlAction.() -> Unit,
    onKey: (ControlAction.(Key) -> Boolean)? = null, onWheel: ((dx: Double, dy: Double) -> Boolean)? = null,
    draw: ControlDraw.() -> Unit,
) = collectionItem(id, name, index, enabled, selected, hint, subject, size, measure, onPress, onKey, onWheel,
    hit = null, custom = null, draw = draw)

/** 只读集合行。可分列绘制，读屏只描述一条完整名称。行不参与点击和焦点遍历，屏外相邻行只提供滚入操作。 */
fun Ui.collectionText(
    id: String, name: String, index: Int, hint: String? = null, subject: String? = null, size: Size = Size.Natural,
    measure: ControlMeasure.() -> ControlSize = { ControlSize(textWidth(name), theme.sizes.row, 0.0) },
    draw: ControlDraw.() -> Unit = { text(name) },
) {
    val item = member(id, name, index, Role.TEXT, true, false, hint, subject)
    measuredControl(id, "CollectionText", name, null, Role.TEXT, true, false, subject, size,
        measure, draw, item) { entry, at ->
        if (describing) describe(ControlInfo(entry.id, at, name, Role.TEXT, parent = item.parent,
            hint = hint, index = index, count = item.count, subject = subject))
    }
}

private fun Ui.member(
    id: String, name: String, index: Int, role: Role, enabled: Boolean,
    selected: Boolean, hint: String?, subject: String?, hit: Rect? = null,
): CollectionMember {
    require(name.isNotBlank()) { "Give the item a readable name" }
    val scope = requireNotNull(registry.collection) { "Declare an item inside a collection" }
    // A cached collection can replay as a whole. A cached child of a freshly declared
    // collection needs to register its membership and total against that new parent.
    if (scope.region !== registry.recording) registry.recording?.restrict(RegionPolicy.REDECLARE)
    val list = scope.list
    require(index in 0 until list.count && scope.indices.add(index)) {
        "Invalid or duplicate index $index in '${list.id}' (count ${list.count})"
    }
    val member = CollectionMember(ids[id], list.id, index, list.count, name, role, enabled, selected, hint, subject, hit)
    list.items[member.id] = member
    return member
}

internal class CollectionScope(val list: ItemCollection, val region: Region?) {
    val indices = mutableSetOf<Int>()
}

/** Only value metadata, never the painter, action or item model. */
internal class CollectionMember(
    id: String, parent: String, val index: Int, val count: Int, val name: String, role: Role, enabled: Boolean,
    val selected: Boolean, val hint: String?, subject: String?,
    private val hit: Rect? = null,
) : ControlEntry(id, role, subject, parent = parent, enabled = enabled) {
    override fun place(at: Rect, layer: GroupLayer?, motion: Boolean) {
        // Traversal, pointer activation, menu anchors and reader neighbors use the same clip.
        val target = if (hit == null) at else hit.translate(at.x, at.y).intersection(at)
            ?: Rect(at.x, at.y, 0.0, 0.0)
        super.place(target, layer, motion)
    }
}

internal class ItemCollection(val id: String, private val name: String, val count: Int) {
    val items = mutableMapOf<String, CollectionMember>()

    /** The normal paint index skips offscreen subtrees. Only reader queries need this
     * walk, bounded by the declared window of rows, independent of the provider's count. */
    fun describe(frame: Frame, root: Node): NeighborRow? {
        val scene = frame.scene
        val visible = scene.nativeClip(root.bounds) ?: return null
        scene.describe(ControlInfo(id, root.bounds, name, Role.LIST, count = count))
        if (scene.inputProjection != null || !frame.port.scrollable ||
            items.isEmpty()) return null
        val left = visible.left - scene.offset.x
        val right = visible.right - scene.offset.x
        val above = NeighborRow(above = true)
        val below = NeighborRow(above = false)
        fun visit(node: Node, clip: Rect) {
            val layer = node.layer
            // A moving/captured child can have a different transform or subject at paint.
            if (node.layoutMotion != null || node.group?.collection != null ||
                layer != null && (layer.exiting || layer.slot != null || layer.subject != null ||
                    layer.pose != MotionPose.Identity)) return
            val member = items[node.id]
            if (member != null) {
                val at = member.box.intersection(clip) ?: return
                if (at.right <= left || at.left >= right) return
                when {
                    at.bottom <= visible.top - scene.offset.y -> above.include(node.id, member, at)
                    at.top >= visible.bottom - scene.offset.y -> below.include(node.id, member, at)
                }
            } else if (node.childCount > 0) {
                val childClip = if (layer == null) clip else clip.intersection(node.bounds) ?: return
                for (child in node.children) visit(child, childClip)
            }
        }
        for (child in root.children) visit(child, root.bounds)
        above.publish(frame)
        return below
    }
}

/** Publish the closest row on each side in declaration order. Keep every column in it. */
internal class NeighborRow(private val above: Boolean) {
    private var top = if (above) Double.NEGATIVE_INFINITY else Double.POSITIVE_INFINITY
    private val cells = mutableListOf<ControlInfo>()

    fun include(id: String, item: CollectionMember, at: Rect) {
        if (if (above) at.top < top else at.top > top) return
        if (at.top != top) {
            top = at.top
            cells.clear()
        }
        cells += ControlInfo(id, at, item.name, checkNotNull(item.role), item.enabled, item.selected, parent = item.parent,
            index = item.index, count = item.count, hint = item.hint, subject = item.subject,
            offscreen = true, acts = setOf(Act.REVEAL))
    }

    fun publish(frame: Frame) {
        val owner = frame.state
        val port = frame.port
        for (cell in cells) {
            val top = cell.at.top
            val bottom = cell.at.bottom
            frame.scene.describe(cell) { act, _ ->
                if (act != Act.REVEAL || !owner.liveInputs || !port.reveal(top, bottom)) false
                else {
                    owner.invalidate()
                    true
                }
            }
        }
    }
}
