package io.github.hshevin.marki.design

import io.github.hshevin.marki.ListRow

/** 用稳定键连接导航列表与详情，宽窗分栏，窄窗依次排列。选中项和数据由调用方持有。 */
fun <T : Any> Ui.navigation(
    id: String, name: String, items: List<T>, key: StableKey<T>, selected: T?,
    label: (T) -> String, onSelect: (T) -> Unit, emptyText: String = DesignStrings.selectItem.text,
    sideWidth: Double = 224.0, stackBelow: Double = 620.0, size: Size = Size.Natural,
    detail: Ui.(T) -> Unit,
) {
    require(name.isNotBlank() && emptyText.isNotBlank())
    val positions = mutableMapOf<String, Int>()
    val entries = items.mapIndexed { index, item ->
        val segment = key.segment(item)
        val previous = positions.put(segment, index)
        require(previous == null) { "Duplicate navigation key '$segment' in '${ids[id]}' at $previous and $index" }
        val title = label(item)
        require(title.isNotBlank()) { "Empty navigation label for '$segment'" }
        ListRow(segment, title, subject = segment) {
            items.singleOrNull { key.segment(it) == segment }?.let(onSelect)
        }
    }
    val index = selected?.let { positions[key.segment(it)] } ?: -1
    val current = items.getOrNull(index)
    idScope(id) {
        masterDetail("layout", sideWidth, stackBelow, size, master = {
            title("title", name)
            val height = maxOf(theme.sizes.row, theme.type.body.lineHeight)
            list("sections", name, entries.size, index, Size(height = height * entries.size.coerceIn(1, 6))) {
                entries[it]
            }
        }, detail = {
            if (current == null) text("empty", emptyText, tone = Tone.MUTED)
            else keyed(key, current, detail)
        })
    }
}
