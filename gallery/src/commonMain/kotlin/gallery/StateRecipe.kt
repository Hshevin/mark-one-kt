package gallery

import io.github.hshevin.marki.design.*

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
