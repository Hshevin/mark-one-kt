package gallery

import io.github.hshevin.marki.*
import io.github.hshevin.marki.design.*

private val splitRatio = LocalKey<ObservableState<Double>>("ratio")

internal fun Ui.exampleSplitView(model: GalleryModel) {
    var ratio by remember(splitRatio) { stateOf(.5) }
    splitView("compare", "调整文档分栏", ratio, SplitLayout(minFirst = 92.0, minSecond = 92.0),
        size = Size(height = 148.0), onPreview = { ratio = it }, onCommit = { ratio = it },
        first = { panel("page", padding = Space.SM) {
            title("title", "原文")
            text("body", "风吹过窗前，书页轻轻翻动。")
        } }, second = { panel("page", padding = Space.SM) {
            title("title", "批注")
            text("body", "第 12 页 · 第二段")
        } })
    text("ratio", "原文占比 ${(ratio * 100).toInt()}%")
}
