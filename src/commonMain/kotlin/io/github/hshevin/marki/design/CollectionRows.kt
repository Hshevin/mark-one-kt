package io.github.hshevin.marki.design

import io.github.hshevin.marki.Rect

/** 按内容坐标放置可见行和相邻行，保留完整滚动高度。每个索引声明一个子项，rowBounds 可与视口和导航共用。 */
fun Ui.collectionRows(
    id: String, height: Double, rows: IntRange, rowBounds: (Int) -> Rect, row: Ui.(Int) -> Unit,
) {
    require(height.isFinite() && height >= 0 && (rows.isEmpty() || rows.first >= 0))
    val boxes = rows.map { index ->
        rowBounds(index).also {
            require(it.x.isFinite() && it.y.isFinite() && it.w.isFinite() && it.h.isFinite() && it.w >= 0 && it.h >= 0)
        }
    }
    layout(id, LayoutPolicy { scope ->
        for (i in scope.indices) scope.measure(i, minOf(boxes[i].w, scope.width))
        LayoutResult(height) {
            for (i in indices) {
                val at = boxes[i]
                place(i, at.x, at.y, at.h)
            }
        }
    }) {
        for (i in rows) {
            val before = childCount
            row(i)
            require(childCount == before + 1) { "Expected one child for row $i in '$id'" }
        }
    }
}
