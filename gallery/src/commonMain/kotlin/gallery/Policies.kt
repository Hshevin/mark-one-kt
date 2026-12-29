package gallery

import io.github.hshevin.marki.design.*

internal fun Ui.exampleLayout(model: GalleryModel) {
    val gap = theme.space.md
    val columns = LayoutPolicy { scope ->
        val across = scope.width >= 480.0
        val cell = if (across) (scope.width - gap) / 2 else scope.width
        val first = scope.measure(0, cell)
        val second = scope.measure(1, cell)
        val h = if (across) maxOf(first, second) else first + gap + second
        LayoutResult(h) {
            place(0, 0.0, 0.0, if (across) height else first)
            place(1, if (across) cell + gap else 0.0, if (across) 0.0 else first + gap,
                if (across) height else second)
        }
    }
    layout("columns", columns) {
        settingsPanel("left", "文档") {
            text("copies", "已打印 ${model.reports.value} 份报告")
            button("add", "再打印一份", ButtonStyle.PRIMARY) { model.reports.value++ }
        }
        settingsPanel("right", "通知") {
            switch("notify", "打印完成后提醒", model.notifications) { model.notifications = it }
        }
    }
}
