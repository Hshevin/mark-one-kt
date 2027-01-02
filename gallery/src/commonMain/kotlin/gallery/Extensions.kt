package gallery

import io.github.hshevin.marki.*
import io.github.hshevin.marki.design.*

internal fun Ui.exampleControl(model: GalleryModel) {
    val label = "新评论提醒"
    control("notify", label, Role.CHECK_BOX, selected = model.notifications, measure = {
        val labelWidth = textWidth(label, theme.type.label)
        val reserve = 3 * theme.space.md + theme.icons.size
        ControlSize(labelWidth + reserve, theme.sizes.row, reserve)
    }, onPress = { model.notifications = !model.notifications }) {
        val paint = theme.palette.button(ButtonStyle.SECONDARY, state)
        val fill = paint.fill ?: background
        val inset = theme.space.md
        val mark = theme.icons.size
        panel(bounds, fill, paint.focus ?: paint.border)
        val box = Rect(inset, 0.0, mark, bounds.h)
        if (state.selected) icon(Icon.CHECK, box, paint.ink)
        text(label, Rect(box.right + inset, 0.0, (bounds.w - mark - 3 * inset).coerceAtLeast(0.0), bounds.h),
            theme.type.label, paint.ink, fill)
    }
}

internal fun Ui.exampleInputGroup(model: GalleryModel) {
    val query = model.search
    inputGroup("find", onFieldKey = { field, key ->
        when {
            field !== query || key.command || key.control || key.shift || key.alt -> false
            key.name == "enter" -> {
                model.status = "找到 ${model.files.count { query.text in it }} 份文件"
                true
            }
            else -> false
        }
    }) {
        column("search") {
            searchField(query)
            text("feedback", model.status)
        }
    }
}

internal fun Ui.exampleRangeControl(model: GalleryModel) {
    val value = model.brightness
    val input = RangeInput(
        ControlRange(0.0, 100.0, value, 1.0, Axis.HORIZONTAL),
        valueAt = { p, box -> kotlin.math.round((p.x - 12) * 100 / (box.w - 24).coerceAtLeast(1.0)) },
        onChange = { model.brightness = it },
    )
    rangeControl("brightness", "显示亮度", input, measure = {
        val width = textWidth("显示亮度 100%")
        ControlSize(width + 152.0, theme.sizes.row + theme.type.body.lineHeight, width)
    }) {
        val line = theme.type.body.lineHeight
        text("显示亮度 ${value.toInt()}%", bounds.copy(h = line))
        val colors = theme.palette
        val y = line + (bounds.h - line) / 2
        val w = (bounds.w - 24).coerceAtLeast(0.0)
        val x = 12 + value / 100 * w
        fill(Rect(12.0, y - 3, w, 6.0), colors.divider, 3.0)
        if (value > 0) fill(Rect(12.0, y - 3, x - 12, 6.0), colors.accent, 3.0)
        val r = if (state.pressed) 11.0 else 9.0
        fill(Rect(x - r, y - r, r * 2, r * 2), colors.accent, r)
    }
}

private val reverse = LocalKey<ObservableState<Boolean>>("reverse")
private val showReport = LocalKey<ObservableState<Boolean>>("showReport")
private val expanded = LocalKey<ObservableState<Boolean>>("expanded")
private val record = StableKey<String>("record") { it }

internal fun Ui.exampleRemember(model: GalleryModel) {
    val order = remember(reverse) { stateOf(false) }
    val report = remember(showReport) { stateOf(true) }
    val names = if (report.value) listOf("报告", "发票") else listOf("发票")
    column("records") {
        row("tools") {
            button("order", "倒转顺序") { order.value = !order.value }
            button("toggle", if (report.value) "移除报告" else "插入报告") { report.value = !report.value }
        }
        for (name in if (order.value) names.reversed() else names) keyed(record, name) {
            val open = remember(expanded) { stateOf(false) }
            button("details", if (open.value) "收起$name" else "展开$name", selected = open.value) {
                open.value = !open.value
            }
            if (open.value) text("description", "$name · 打印份数 ${if (name == "报告") model.reports.value else model.invoices.value}")
        }
    }
}

internal fun Ui.exampleFileDropTarget(model: GalleryModel) {
    column("devices") {
        for ((key, name) in listOf("tablet" to "平板电脑", "laptop" to "笔记本电脑")) {
            fileDropTarget(key, subject = key, onIncoming = { files ->
                model.resetDrop()
                model.incoming = files
                var received = 0
                var failed = 0
                fun progress() {
                    model.transfer = "$name · 正在接收 ${files.count} 个 · 已收到 $received 个 · 失败 $failed 个"
                }
                progress()
                files.receive(onFile = { _, path ->
                    received++
                    model.dragPath = path
                    model.latest = "已收到：" + path.substringAfterLast('/')
                    progress()
                }, onFailure = { _, _ ->
                    failed++
                    progress()
                }, onComplete = {
                    model.transfer = "$name · 接收完成 · 已收到 $received 个 · 失败 $failed 个"
                })
            }, onDrop = { paths ->
                model.resetDrop()
                model.dragPath = paths.firstOrNull()
                model.status = "已为$name 选择 ${paths.size} 个文件"
                true
            }) { over ->
                val colors = theme.palette
                val highlight = colors.copy(surface = colors.selected, divider = colors.accent)
                themed(if (over) theme.copy(palette = highlight) else theme) {
                    panel("$key.card", gap = Space.SM) {
                        title("$key.name", name, theme.type.heading)
                        button("$key.pick", if (over) "松开以发送" else "选择文件",
                            if (over) ButtonStyle.PRIMARY else ButtonStyle.SECONDARY, subject = key) {
                            model.chooseFiles {
                                model.resetDrop()
                                model.dragPath = it.firstOrNull()
                                model.status = "已为$name 选择 ${it.size} 个文件"
                            }
                        }
                    }
                }
            }
        }
        text("result", model.transfer.ifEmpty { model.status })
        if (model.latest.isNotEmpty()) text("latest", model.latest)
        exampleFileDragSource(model)
    }
}

internal fun Ui.exampleFileDragSource(model: GalleryModel) {
    val path = model.dragPath
    fileDragSource("received", { listOfNotNull(path) }, enabled = path != null, subject = path) {
        button("received.pick", path?.let { "拖出  " + it.substringAfterLast('/').substringAfterLast('\\') }
            ?: "选择要拖出的文件", subject = path) {
            model.chooseFiles { model.dragPath = it.firstOrNull() }
        }
    }
}
