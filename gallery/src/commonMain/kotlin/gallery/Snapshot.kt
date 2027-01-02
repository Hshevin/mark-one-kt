package gallery

import io.github.hshevin.marki.*
import io.github.hshevin.marki.design.*

import kotlin.math.ceil

/** A throwaway Surface. Use the ordinary controls, action dispatcher, modal layer and focus ring.
 * No window, editor, screen or clipboard access is involved. */
internal object PreviewPeer : SurfacePeer {
    override fun redraw() {}
    override fun edit(token: Int, field: TextField, box: Rect, style: FieldStyle) = false
    override fun place(box: Rect, style: FieldStyle) {}
    override fun endEdit(): String? = null
    override fun copy(text: String) = false
}

internal class Snapshot(val options: Options) : LayoutObserver {
    val placements = mutableListOf<Placement>()
    val labels = mutableListOf<LabelMetrics>()
    var nodes = emptyList<ControlInfo>()
    var hits = emptyList<Pair<String, Rect>>()
    var data: Map<String, Int>? = null

    fun dataCounts(sample: DataExample, reads: DataExample.Reads) {
        val rows = nodes.filter { it.role == Role.ITEM && !it.offscreen }
        val cells = placements.filter { it.component == "DataCell" }.mapTo(mutableSetOf()) { it.id }
        data = mapOf(
            "totalRows" to sample.model.totalCount, "projectedRows" to sample.model.count,
            "firstRow" to ((rows.firstOrNull()?.index ?: -1) + 1), "lastRow" to ((rows.lastOrNull()?.index ?: -1) + 1),
            "rowReads" to reads.rows, "cellReads" to reads.cells, "neighbors" to nodes.count { it.offscreen },
            "layoutRows" to placements.count { it.component == "TableRow" || it.component == "TreeRow" },
            "layoutCells" to cells.size, "labels" to labels.count { it.id in cells },
        )
    }
    override fun placed(item: Placement) { placements += item }
    override fun label(item: LabelMetrics) { labels += item }
}

internal fun render(options: Options): Snapshot {
    val width = ceil(options.width * options.scale).toInt()
    val height = ceil(options.height * options.scale).toInt()
    val bounds = Rect(0.0, 0.0, options.width.toDouble(), options.height.toDouble())
    val model = GalleryModel(options)
    if (options.state == "receiving" || options.state == "received") {
        model.transfer = if (options.state == "receiving") "平板电脑 · 正在接收 3 个 · 已收到 1 个 · 失败 0 个"
            else "平板电脑 · 接收完成 · 已收到 2 个 · 失败 1 个"
        model.dragPath = "海边的日落.heic"
        model.latest = "已收到：" + model.dragPath
    }
    val theme = model.resolve(options.appearance == Appearance.DARK)
    var snapshot = Snapshot(options)
    bitmap(width, height, options.scale, options.output) { canvas ->
        val surface = Surface(PreviewPeer, object : SurfaceContent {})
        val state = UiState(surface, animate = false)
        val sample = when (model.page) {
            "Table" -> model.tableData
            "Tree" -> model.treeData
            else -> null
        }
        fun frame() {
            snapshot = Snapshot(options)
            val reads = DataExample.Reads()
            sample?.reads = reads
            surface.frame(options.scale) { targets, over, down ->
                val scene = Scene(canvas, theme.palette, options.scale, targets, over, down)
                surface.describe(scene, bounds) {
                    if (model.page in fixtures) fixture(model.page, scene, state, bounds, theme, snapshot)
                    else state.paint(scene, bounds, theme, snapshot) { gallery(model, bounds.w) }
                }
            }
            snapshot.nodes = surface.semantics.nodes.map { it.info }
            snapshot.hits = surface.targets.map { it.id to it.at }
            if (sample != null) {
                sample.reads = null
                snapshot.dataCounts(sample, reads)
            }
            // The menu publishes the visible modal layer.
            if (snapshot.nodes.any { it.role == Role.MENU }) {
                for (item in snapshot.nodes.filterNot { it.offscreen }) {
                    snapshot.placed(Placement(item.id, item.parent, item.role.name, item.at,
                        bounds, 0.0, 0.0, Layer.OVERLAY))
                }
            }
        }
        try {
            surface.enableSemantics()
            frame()
            val drop = snapshot.placements.firstOrNull {
                it.component == "FileDropTarget" && (options.target == null || options.target == it.id)
            }
            if (options.state == "hover" && drop != null) {
                check(surface.fileDrag(listOf("/sample.txt"), drop.bounds.center))
                frame()
                surface.fileDragExited()
            } else if (options.state !in listOf("normal", "long", "receiving", "received")) {
                val candidates = snapshot.placements.filter { item ->
                    val action = if (options.state == "menu") {
                        // A named custom control can open a menu via ControlAction.openMenu.
                        item.component == "MenuButton" || item.component == "Control" && item.id == options.target
                    } else item.component in listOf("Button", "IconButton", "Switch", "MenuButton", "ListRow",
                        "ColumnHeader", "Disclosure", "DataCell")
                    action && (item.id == options.target || item.parent != "header" && item.parent != "catalog.list")
                }
                val id = options.target ?: candidates.firstOrNull { p ->
                    snapshot.nodes.any { it.id == p.id && it.enabled && !it.offscreen }
                }?.id ?: candidates.firstOrNull()?.id ?: throw IllegalArgumentException(
                    "No ${options.state} target in ${options.page}. Specify --target with an actionable id.")
                val box = candidates.firstOrNull { it.id == id }?.bounds
                if (box != null && state.scroll.reveal(box.top, box.bottom)) frame()
                val target = requireNotNull(surface.semantics.nodes.firstOrNull { it.info.id == id &&
                    it.info.enabled && !it.info.offscreen }) { "No available interaction target: $id" }
                val point = target.info.at.center
                when (options.state) {
                    "hover", "pressed" -> {
                        require(surface.targets.hitAt(point)?.id == id) { "No pointer hit for $id" }
                        if (options.state == "hover") surface.move(point) else surface.press(point)
                    }
                    "focus" -> check(surface.perform(target.serial, Act.FOCUS)) { "Cannot focus $id" }
                    "menu" -> {
                        check(candidates.any { it.id == id } && surface.perform(target.serial, Act.PRESS) && state.menuOpen) {
                            "Cannot open menu $id"
                        }
                        state.key(Key("down"))
                    }
                }
                frame()
            }
        } finally {
            state.clear()
            surface.close()
        }
    }
    return snapshot
}

internal val fixtures = setOf("Broken", "Intentional", "Subpixel")

/** These are rendered failure cases, never edits to the observation stream. */
private fun fixture(
    name: String, scene: Scene, state: UiState, bounds: Rect, theme: Theme, observer: LayoutObserver,
) {
    if (name == "Subpixel") {
        scene.fill(bounds, theme.palette.surface)
        scene.item("tiny", Rect(8.0, 8.0, 0.4, 24.0), "Small target", role = Role.BUTTON) {}
        return
    }
    if (name == "Intentional") {
        state.paint(scene, bounds, theme, observer) {
            title("abbreviated", "Example ".repeat(120), overflow = Overflow.ELLIPSIS)
            custom("chart", Size(height = 64.0)) { box ->
                fill(box.outset(20.0), theme.palette.selected)
                label("Chart edge", box.translate(-10.0, 0.0))
            }
            list("log", "History", 800) { i -> ListRow("line.$i", "Entry $i") {} }
        }
        return
    }
    val poor = theme.copy(palette = theme.palette.copy(muted = theme.palette.surface))
    state.paint(scene, bounds, poor, observer) {
        panel("bad") {
            text("low-contrast", "Is this visible?", tone = Tone.MUTED)
            button("too-short", "Save changes", size = Size(width = 52.0)) {}
            iconButton("unnamed", Icon.ADD, "") {}
            column("too-small", padding = Space.LG, size = Size(height = 8.0)) {
                text("outside", "Outside")
            }
        }
    }
    val area = Rect(8.0, bounds.bottom - 44, 100.0, 36.0)
    scene.item("first", area, "First", role = Role.BUTTON) {}
    scene.item("second", area.translate(58.0, 0.0), "Second", role = Role.BUTTON) {}
}
