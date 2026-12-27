package gallery

import io.github.hshevin.marki.*
import io.github.hshevin.marki.design.*

internal fun Ui.exampleGallery(model: GalleryModel) {
    exampleToolbar(model)
    panel("controls") {
        title("controls.title", "按钮与菜单", theme.type.heading)
        row("controls.actions") {
            button("create", "新建文件", ButtonStyle.PRIMARY, icon = Icon.ADD) {
                model.status = "已创建文件 ${++model.clicks}"
            }
            button("pin", "固定", icon = Icon.CHECK, selected = model.pinned) { model.pinned = !model.pinned }
            menuButton("more", "更多") {
                listOf(MenuEntry("duplicate", "创建副本") { model.status = "已创建副本" },
                    MenuEntry("archive", "归档", enabled = false) {},
                    MenuEntry("delete", "删除", danger = true) { model.status = "已删除示例" })
            }
            button("unavailable", "同步中", enabled = false) {}
            spacer()
            button("remove", "移除", ButtonStyle.DANGER, subject = "sample") { model.status = "已移除" }
        }
    }
    settingsPanel("settings", "外观与交互") {
        switch("autosave", "自动保存", model.autoSave) { model.autoSave = it }
        switch("reduce", "减少动态效果", model.reduced) { model.reduced = it }
        row("theme.bar") {
            custom("swatches", Size(width = theme.sizes.control * 4, height = theme.sizes.control)) { box ->
                val palette = theme.palette
                val colors = listOf(palette.accent, palette.selected, palette.text, palette.muted, palette.danger)
                val unit = box.w / colors.size
                for ((index, color) in colors.withIndex()) {
                    rounded(Rect(index * unit, (box.h - unit) / 2, unit - theme.space.xs, unit - theme.space.xs),
                        color, theme.shape.corner)
                }
            }
            text("brand.value", Rgba.toHex(theme.palette.accent).uppercase(), theme.type.caption, Tone.MUTED)
            spacer()
            button("edit", "编辑主题", icon = Icon.SLIDERS) { model.page = "ThemeEditor" }
        }
    }
}

internal fun Ui.exampleThemeEditor(model: GalleryModel) {
    panel("editor") {
        text("brand.label", "品牌色", theme.type.label)
        row("brand.row") {
            textField(model.brand)
            for ((name, color) in listOf("蓝" to Scheme.light.accent, "绿" to Rgba(0, 120, 94),
                "紫" to Rgba(104, 68, 186))) {
                themed(theme.branded(color)) {
                    button("preset.$name", name, ButtonStyle.PRIMARY, selected = model.accent == color) {
                        model.preset(color)
                    }
                }
            }
        }
        if (model.invalidColor) text("brand.error", "请输入 6 位十六进制颜色。暂时保留上一次有效值。", tone = Tone.DANGER)
        else text("brand.hint", "输入 #RRGGBB 或选择预设。留空时使用默认品牌色。", theme.type.caption, Tone.MUTED)
        switch("corners", "小圆角", model.square) { model.square = it }
        switch("reduce", "减少动态效果", model.reduced) { model.reduced = it }
    }
    panel("preview") {
        row("preview.row") {
            title("preview.title", "实时预览", theme.type.heading)
            spacer()
            val palette = theme.palette
            val ratio = (contrastRatio(palette.onAccent, palette.accent) * 100).toInt() / 100.0
            text("preview.contrast", "按钮文字对比度 $ratio ∶ 1", theme.type.caption, Tone.MUTED)
        }
        row("preview.actions") {
            button("example.save", "保存", ButtonStyle.PRIMARY) { model.status = "已保存示例" }
            button("example.more", "更多") { model.status = "已选择更多" }
            button("example.disabled", "不可用", enabled = false) {}
        }
    }
    row("editor.actions") {
        text("editor.status", model.status, theme.type.caption, Tone.MUTED)
        spacer()
        button("restore", "恢复默认") { model.restore() }
        button("export", "复制 Kotlin", ButtonStyle.PRIMARY, enabled = !model.invalidColor) {
            model.status = if (model.copy(model.snippet())) "已复制主题代码" else "无法写入剪贴板"
        }
    }
}
