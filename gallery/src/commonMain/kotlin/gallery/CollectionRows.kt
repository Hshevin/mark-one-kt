package gallery

import io.github.hshevin.marki.*
import io.github.hshevin.marki.design.*

internal fun Ui.exampleCollectionRows(model: GalleryModel) {
    text("selection", "当前摘录 · ${model.selection + 1}")
    scrollArea("shelf", "摘录", model.grid, Size(height = 252.0)) { view ->
        val gap = theme.space.sm
        val height = theme.sizes.row + theme.space.md
        val stride = height + gap
        val boxes = buildList {
            repeat(100) { line ->
                val count = if (view.width < 220) 1 else if (line % 2 == 0) 2 else 3
                val unit = (view.width - (count - 1) * gap) / (count + 1)
                var x = 0.0
                repeat(count) { col ->
                    val width = if (col == line % count) 2 * unit else unit
                    add(Rect(x, line * stride, width, height))
                    x += width + gap
                }
            }
        }
        val box = boxes::get
        val rows = view.rows(boxes.size, 3, box)
        val nav = CollectionNavigation(height, rowBounds = box) { CollectionTarget("clip-$it") }
        navigableCollection("clips", "摘录箱", boxes.size, nav) {
            collectionRows("tiles", 100 * stride, rows, box) { i ->
                val name = "摘录 ${i + 1}"
                collectionItem("clip-$i", name, i, selected = model.selection == i, onPress = { model.selection = i }) {
                    val paint = buttonPaint()
                    val fill = paint.fill ?: background
                    panel(bounds, fill, paint.focus ?: paint.border)
                    text(name, color = paint.ink, on = fill, center = true)
                }
            }
        }
    }
}
