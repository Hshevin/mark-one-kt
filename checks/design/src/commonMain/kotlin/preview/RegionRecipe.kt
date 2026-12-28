package preview

import io.github.hshevin.marki.*
import io.github.hshevin.marki.design.*

/** Standalone consumer. This file can also be passed directly to the Gallery's --recipe option. */
fun preview(): Ui.() -> Unit {
    val copies = stateOf(1)
    val collate = stateOf(true)
    val reset: () -> Unit = { copies.value = 1 }
    return {
        column("print", padding = Space.MD) {
            title("title", "打印选项")
            region("quantity", inputs = copies to reset) {
                text("count", "共 ${copies.value} 份")
                row("actions") {
                    button("add", "增加三份") { repeat(3) { copies.value++ } }
                    button("reset", "重置", enabled = copies.value > 1, action = reset)
                }
            }
            region("order", inputs = collate, size = Size(height = theme.sizes.row)) {
                switch("collate", "逐份打印", collate.value) { collate.value = it }
            }
        }
    }
}
