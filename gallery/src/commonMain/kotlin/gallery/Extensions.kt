package gallery

import io.github.hshevin.marki.*
import io.github.hshevin.marki.design.*

internal fun Ui.exampleControl(model: GalleryModel) {
    val label = "新评论提醒"
    control("notify", label, Role.CHECK_BOX, selected = model.notifications, measure = {
        val labelWidth = textWidth(label, theme.type.label)
        val reserve = 3 * theme.space.md + theme.icons.size
        ControlSize(labelWidth + reserve, theme.sizes.row, reserve)
    }, onPress = { model.notifications = !model.notifications }) {
        val paint = theme.palette.button(ButtonStyle.SECONDARY, state)
        val fill = paint.fill ?: background
        val inset = theme.space.md
        val mark = theme.icons.size
        panel(bounds, fill, paint.focus ?: paint.border)
        val box = Rect(inset, 0.0, mark, bounds.h)
        if (state.selected) icon(Icon.CHECK, box, paint.ink)
        text(label, Rect(box.right + inset, 0.0, (bounds.w - mark - 3 * inset).coerceAtLeast(0.0), bounds.h),
            theme.type.label, paint.ink, fill)
    }
}

internal fun Ui.exampleInputGroup(model: GalleryModel) {
    val query = model.search
    inputGroup("find", onFieldKey = { field, key ->
        when {
            field !== query || key.command || key.control || key.shift || key.alt -> false
            key.name == "enter" -> {
                model.status = "找到 ${model.files.count { query.text in it }} 份文件"
                true
            }
            else -> false
        }
    }) {
        column("search") {
            searchField(query)
            text("feedback", model.status)
        }
    }
}
