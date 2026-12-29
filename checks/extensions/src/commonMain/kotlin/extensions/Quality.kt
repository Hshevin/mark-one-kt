package extensions

import io.github.hshevin.marki.*
import io.github.hshevin.marki.design.*
import kotlin.math.round

/** A draggable, keyboard- and reader-adjustable export quality. No raw host input needed. */
fun Ui.quality(
    id: String, value: Double, record: String, enabled: Boolean = true,
    change: (Double) -> Unit, commit: (Double) -> Unit = {},
) {
    val input = RangeInput(
        ControlRange(0.0, 100.0, value, 5.0, Axis.HORIZONTAL),
        valueAt = { point, box -> round((point.x - 10.0) * 20 / (box.w - 20).coerceAtLeast(1.0)) * 5 },
        onChange = change, onCommit = commit,
    )
    rangeControl(id, "导出质量", input, enabled, subject = record, measure = {
        ControlSize(textWidth("导出质量 100%") + 148, theme.sizes.control + theme.type.body.lineHeight, 88.0)
    }) {
        val label = theme.type.body.lineHeight
        text("导出质量 ${value.toInt()}%", bounds.copy(h = label))
        val y = label + (bounds.h - label) * .5
        val width = (bounds.w - 20.0).coerceAtLeast(0.0)
        val colors = theme.palette
        val mark = if (enabled) colors.accent else colors.disabled
        val x = 10 + width * value / 100.0
        fill(Rect(10.0, y - 2, width, 4.0), colors.divider, 2.0)
        if (x > 10) fill(Rect(10.0, y - 2, x - 10, 4.0), mark, 2.0)
        fill(Rect(x - 7, y - 7, 14.0, 14.0), mark, 7.0)
    }
}
