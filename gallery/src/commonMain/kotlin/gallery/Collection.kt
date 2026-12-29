package gallery

import io.github.hshevin.marki.*
import io.github.hshevin.marki.design.*

internal fun Ui.exampleCollection(model: GalleryModel) {
    collection("library", "文件", model.files.size) {
        row("cards", gap = Space.SM) {
            for ((index, file) in model.files.withIndex()) {
                collectionItem("card-$file", file, index, selected = index == model.selection,
                    size = Size(weight = 1.0, minHeight = 84.0), measure = {
                        ControlSize(196.0, 96.0, 138.0)
                    }, onPress = { model.selection = index }) {
                    val paint = buttonPaint()
                    val fill = paint.fill ?: background
                    panel(bounds, fill, paint.focus ?: paint.border)
                    val cover = Rect(12.0, 12.0, 32.0, 38.0)
                    panel(cover, theme.palette.accent, null)
                    val paper = theme.palette.onAccent
                    for (y in listOf(23.0, 30.0, 37.0)) segment(Pt(19.0, y), Pt(36.0, y), paper, 2.0)
                    if (state.selected) icon(Icon.CHECK, Rect(bounds.w - 36.0, 12.0, 24.0, 24.0), paint.ink)
                    text(file, Rect(12.0, 52.0, bounds.w - 24.0, 34.0), theme.type.label, paint.ink, fill)
                }
            }
        }
    }
}

internal fun Ui.exampleCollectionItem(model: GalleryModel) {
    val names = listOf("紧凑", "舒适", "宽松")
    collection("spacing", "段落间距", names.size) {
        column("choices", gap = Space.SM) {
            for ((index, name) in names.withIndex()) {
                collectionItem("spacing-$name", name, index, selected = index == model.selection,
                    measure = { ControlSize(180.0, theme.sizes.row, 104.0) },
                    onPress = { model.selection = index }) {
                    val paint = buttonPaint(ButtonStyle.QUIET)
                    val fill = paint.fill ?: background
                    panel(bounds, fill, paint.focus ?: paint.border)
                    val size = theme.icons.size
                    if (state.selected) icon(Icon.CHECK, Rect(10.0, 0.0, size, bounds.h), paint.ink)
                    text(name, Rect(20.0 + size, 0.0, bounds.w - size - 30.0, bounds.h),
                        theme.type.body, paint.ink, fill)
                }
            }
        }
    }
}
