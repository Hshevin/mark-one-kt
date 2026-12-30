package gallery

import io.github.hshevin.marki.*
import io.github.hshevin.marki.design.*

internal fun Ui.exampleCollectionText(model: GalleryModel) {
    val shortcuts = listOf("控件导航" to "F6", "下一个控件" to "Tab", "上一个控件" to "Shift+Tab",
        "确认" to "Enter", "激活" to "Space", "取消" to "Esc", "首项" to "Home", "末项" to "End")
    scrollArea("guide", "快捷键", model.shortcuts, Size(height = 196.0)) {
        collection("commands", "命令", shortcuts.size) {
            shortcuts.forEachIndexed { i, (name, chord) ->
                collectionText("key-$chord", "$name，$chord", i, size = Size(height = theme.sizes.control)) {
                    val w = bounds.w * .55
                    text(name, Rect(0.0, 0.0, w, bounds.h))
                    text(chord, Rect(w, 0.0, bounds.w - w, bounds.h), theme.type.label, theme.palette.muted)
                }
            }
        }
    }
}

internal fun Ui.exampleScrollArea(model: GalleryModel) {
    row("panes", gap = Space.SM, align = Align.STRETCH, wrap = false, size = Size(height = 248.0)) {
        column("side", gap = Space.XS, size = Size(width = 87.0)) {
            text("side.title", "目录", style = theme.type.label)
            scrollArea("folders", "目录", model.folders) {
                repeat(24) { i ->
                    button("group-$i", "组 ${i + 1}", ButtonStyle.QUIET, selected = i == model.selection,
                        size = Size(height = 40.0, minWidth = 0.0)) { model.selection = i }
                }
            }
        }
        column("main", gap = Space.XS, size = Size.Grow) {
            text("main.title", "组 ${model.selection + 1} 的内容", style = theme.type.label)
            scrollArea("documents", "内容", model.documents) {
                repeat(24) { i ->
                    text("title-$i", model.files[i % model.files.size], style = theme.type.label)
                    text("body-$i", "记录 ${i + 1} · 随手笔记", tone = Tone.MUTED, size = Size(minHeight = 38.0))
                }
            }
        }
    }
}

internal fun Ui.exampleNavigableCollection(model: GalleryModel) {
    text("opened", "最近打开 · 第 ${model.selection + 1} 项", size = Size(minHeight = 36.0))
    scrollArea("shelf", "文件", model.grid, Size(height = 232.0)) { viewport ->
        val columns = (viewport.width / 128).toInt().coerceIn(1, 4)
        val count = 100_000
        val total = (count + columns - 1) / columns
        val gap = theme.space.xs
        val rowHeight = theme.sizes.control + theme.space.md
        val stride = rowHeight + gap
        val rows = viewport.rows(total, rowHeight, gap, extra = 1)
        val nav = CollectionNavigation(rowHeight, columns, rowGap = gap) {
            CollectionTarget("item-$it", enabled = it != 4)
        }
        navigableCollection("library", "文件", count, nav) {
            layout("grid", LayoutPolicy { m ->
                val w = m.width / columns
                for (i in m.indices) m.measure(i, (w - gap).coerceAtLeast(0.0))
                LayoutResult(total * stride - gap) {
                    for (i in indices) place(i, i % columns * w, (rows.first + i / columns) * stride)
                }
            }) {
                for (r in rows) for (col in 0 until columns) {
                    val i = r * columns + col
                    if (i >= count) continue
                    val name = "文件 ${i + 1}"
                    collectionItem("item-$i", name, i, enabled = i != 4, selected = i == model.selection,
                        measure = { ControlSize(120.0, rowHeight, 64.0) }, onPress = { model.selection = i }) {
                        val paint = buttonPaint()
                        val fill = paint.fill ?: background
                        panel(bounds, fill, paint.focus ?: paint.border)
                        text(name, style = theme.type.label, color = paint.ink, on = fill, center = true)
                    }
                }
            }
        }
    }
}
