package starter

import io.github.hshevin.marki.*
import io.github.hshevin.marki.design.*

/** The scene belongs to the host. A BookDraw subclass can use its own text and image renderer here. */
class BookRows(redraw: () -> Unit) {
    val controls = Controls(redraw)
    val ui = UiState(onRedraw = { controls.invalidateSemantics(); redraw() })
    private val scroll = ScrollState()

    fun paint(
        scene: Scene, area: Rect, theme: Theme, ids: List<String>, selected: String?,
        height: Double, box: (Int) -> Rect, open: (String) -> Unit, remove: (String) -> Unit,
        artwork: Scene.(String, Rect) -> Unit,
    ) {
        ui.paintOverlay(scene, area, area, theme) {
            scrollArea("notes", "批注", scroll) { viewport ->
                val visible = viewport.rows(ids.size, extra = 2, rowBounds = box)
                val keys = CollectionNavigation(theme.sizes.row, revision = ids, rowBounds = box) { i ->
                    CollectionTarget("note-${ids[i]}", ids[i])
                }
                navigableCollection("comments", "文档批注", ids.size, keys) {
                    collectionRows("rows", height, visible, box) { i ->
                        val key = ids[i]
                        val item = box(i)
                        val actionWidth = minOf(theme.sizes.control, item.w / 3)
                        collectionItem("note-$key", "批注 ${i + 1}", i, subject = key, selected = selected == key,
                            hit = Rect(0.0, 0.0, item.w - actionWidth, item.h),
                            onPress = { if (ids.getOrNull(i) == key) open(key) }, custom = { row ->
                                artwork(key, row)
                                val button = Rect(row.right - actionWidth, 0.0, actionWidth, row.h)
                                icon(Icon.CLOSE, button, theme.palette.muted, theme.icons)
                                item("remove-$key", button, "删除批注 ${i + 1}", role = Role.BUTTON, subject = key) {
                                    if (ids.getOrNull(i) == key) remove(key)
                                }
                            })
                    }
                }
            }
        }
    }
}
