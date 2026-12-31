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

private class Documents(long: Boolean) {
    var items by stateOf(if (long) List(100) { DocumentTab("$it", "第 ${it + 1} 章 · 文档阅读与长标题的排版校对记录") }
        else listOf(DocumentTab("0", "阅读笔记"), DocumentTab("1", "校订稿"), DocumentTab("2", "参考文献")))
    var current by stateOf(items.first().id)
    fun select(id: String) { if (items.any { it.id == id }) current = id }
    fun close(id: String) {
        items = items.filterNot { it.id == id }
        if (current == id) current = items.firstOrNull()?.id.orEmpty()
    }
    fun move(id: String, target: Int) {
        val doc = items.find { it.id == id } ?: return
        if (target in items.indices) items = items.toMutableList().apply { remove(doc); add(target, doc) }
    }
}
private val documents = LocalKey<Documents>("documents")

internal fun Ui.exampleDocumentTabs(model: GalleryModel) {
    val docs = remember(documents) { Documents(model.longText) }
    documentTabs("docs", "全部文档", DocumentTabs(docs.items, docs.current),
        onSelect = docs::select, onClose = docs::close, onMove = docs::move)
    panel("sheet") {
        title("heading", docs.items.find { it.id == docs.current }?.title ?: "没有打开的文档")
        text("total", "共 ${docs.items.size} 份文档", tone = Tone.MUTED)
    }
}

private val commentVisible = LocalKey<ObservableState<Boolean>>("commentVisible")

internal fun Ui.exampleAnchoredPopup(model: GalleryModel) {
    var visible by remember(commentVisible) { stateOf(false) }
    button("show", "查看批注") { visible = true }
    val note = "这段文字描述了校订人对手稿顺序的判断。请对照第二章末尾的注释。".repeat(12)
    anchoredPopup("note", visible, "批注", Rect(64.0, 160.0, 0.0, 0.0), maxHeight = 268.0,
        actions = { button("copy", "复制", ButtonStyle.QUIET) { model.copy(note) } },
        onDismiss = { visible = false }) {
        text("words", note)
    }
}
