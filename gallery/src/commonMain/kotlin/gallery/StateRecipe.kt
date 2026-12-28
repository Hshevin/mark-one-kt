package gallery

import io.github.hshevin.marki.design.*

internal fun Ui.exampleRegion(model: GalleryModel) {
    val height = Size(height = theme.sizes.row)
    region("report", inputs = model.reports, size = height) {
        button("add", "报告 · ${model.reports.value} 份 · 增加一份") { model.reports.value++ }
    }
    region("invoice", inputs = model.invoices, size = height) {
        button("add", "发票 · ${model.invoices.value} 份 · 增加一份") { model.invoices.value++ }
    }
    text("help", "在区域内读取 value 即可跟踪变化。普通参数或动作发生替换时，需要同步更新 inputs。", tone = Tone.MUTED)
}

internal fun Ui.exampleObserve(model: GalleryModel) {
    switch("other", "切换到第二组", model.alternate) { model.alternate = it }
    val index = if (model.alternate) 1 else 0
    val count = model.counters[index]
    observe(count) { value ->
        panel("counter") {
            title("value", "第 ${index + 1} 组 · $value")
            button("add", "增加三次", subject = index.toString()) { repeat(3) { count.value++ } }
            button("reset", "归零", enabled = value > 0, subject = index.toString()) { count.value = 0 }
        }
    }
}
