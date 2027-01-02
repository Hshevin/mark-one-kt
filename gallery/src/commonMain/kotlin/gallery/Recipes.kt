package gallery

import io.github.hshevin.marki.*
import io.github.hshevin.marki.design.*

internal fun Ui.exampleIdScope(model: GalleryModel) {
    for (part in listOf("本机", "云端")) idScope(part) {
        panel("options") {
            title("name", part, style = theme.type.heading)
            button("save", "保存$part") { model.status = "已保存$part" }
        }
    }
    text("scope.result", model.status)
}

private val recordKey = StableKey<String>("record") { it }

internal fun Ui.exampleKeyed(model: GalleryModel) {
    button("swap", "交换顺序") { model.pinned = !model.pinned }
    val records = listOf("笔记", "归档")
    for (record in if (model.pinned) records.asReversed() else records) keyed(recordKey, record) { name ->
        button("open", "打开$name", subject = name) { model.status = "已打开$name" }
    }
    text("key.result", model.status)
}

internal fun Ui.exampleToolbar(model: GalleryModel) {
    toolbar {
        iconButton("back", Icon.BACK, "返回") { model.status = "已返回文件列表" }
        title("folder", model.displayName)
        spacer()
        searchField(model.search)
        button("refresh", "刷新", ButtonStyle.PRIMARY, icon = Icon.REFRESH) {
            model.status = "已刷新 ${++model.clicks} 次"
        }
    }
    text("result", model.search.text.ifBlank { model.status }, theme.type.caption, Tone.MUTED, Overflow.ELLIPSIS)
}

internal fun Ui.exampleButton(model: GalleryModel) {
    panel("actions") {
        row("buttons") {
            button("save", "保存更改", ButtonStyle.PRIMARY) { model.status = "已保存" }
            button("cancel", "取消") { model.status = "操作已取消" }
            button("quiet", "稍后处理", ButtonStyle.QUIET) { model.status = "已推迟" }
            button("remove", "移除", ButtonStyle.DANGER, subject = "sample") { model.status = "已移除示例" }
            button("locked", "不可用", enabled = false) {}
        }
        text("status", model.status, tone = Tone.MUTED)
    }
}

internal fun Ui.exampleIconButton(model: GalleryModel) {
    panel("icons") {
        row("icon.actions") {
            iconButton("previous", Icon.BACK, "上一个") { model.status = "上一个" }
            iconButton("next", Icon.NEXT, "下一个") { model.status = "下一个" }
            iconButton("new", Icon.ADD, "添加", ButtonStyle.PRIMARY) { model.status = "新建项目" }
            iconButton("pin", Icon.CHECK, "固定", selected = model.pinned) { model.pinned = !model.pinned }
            iconButton("unavailable", Icon.CLOSE, "关闭", enabled = false) {}
        }
        text("icon.status", model.status, tone = Tone.MUTED)
        val actions = listOf(
            Icon.PHONE to "手机", Icon.COMPUTER to "电脑", Icon.FOLDER to "文件夹", Icon.FILE to "文件",
            Icon.SEND to "发送", Icon.RECEIVE to "接收", Icon.COPY to "复制", Icon.PAUSE to "暂停",
            Icon.PLAY to "继续", Icon.QR_CODE to "二维码", Icon.SETTINGS to "设置", Icon.TRASH to "删除",
            Icon.WARNING to "警告", Icon.INFO to "信息",
        )
        for (pixels in listOf(16, 20, 24)) themed(theme.copy(icons = IconStyle(pixels.toDouble(), pixels / 10.0))) {
            row("icons.$pixels", gap = Space.XS) {
                for ((icon, name) in actions) iconButton("icon.$pixels.$icon", icon, name) { model.status = name }
            }
        }
    }
}

internal fun Ui.exampleSwitch(model: GalleryModel) {
    panel("toggles") {
        switch("autosave", "自动保存", model.autoSave) { model.autoSave = it }
        switch("badges", "显示标记", model.badges) { model.badges = it }
        switch("locked", "由管理员管理", checked = true, enabled = false) {}
    }
}

internal fun Ui.exampleMenuButton(model: GalleryModel) {
    row("menu.actions") {
        menuButton("actions", "文件操作") {
            listOf(
                MenuEntry("pin", "固定到顶部", checked = model.pinned) { model.pinned = !model.pinned },
                MenuEntry("share", "共享", enabled = false) {},
                MenuEntry("duplicate", "创建副本") { model.status = "已创建副本" },
                MenuEntry("move", "移动到") {
                    model.destinations(listOf("收件箱", "归档").mapIndexed { index, folder ->
                        MenuEntry("folder.$index", folder) { model.status = "已移至$folder" }
                    })
                },
                MenuEntry("delete", "移至废纸篓", danger = true) { model.status = "已移除示例" },
            )
        }
        text("action.status", if (model.pinned) "已固定" else model.status, tone = Tone.MUTED)
    }
}

internal fun Ui.exampleSearchField(model: GalleryModel) {
    panel("finder") {
        searchField(model.search)
        val results = model.files.filter { it.contains(model.search.text, ignoreCase = true) }
        if (results.isEmpty()) text("empty", "没有匹配的文件", tone = Tone.MUTED)
        else list("matches", "搜索结果", results.size, results.indexOf(model.files[model.selection])) { index ->
            val name = results[index]
            ListRow("file.$name", name) { model.selection = model.files.indexOf(name) }
        }
    }
}

internal fun Ui.exampleTextField(model: GalleryModel) {
    panel("profile") {
        text("profile.label", "显示名称", theme.type.label)
        textField(model.name)
        text("greeting", "你好，${model.name.text}", overflow = Overflow.ELLIPSIS)
    }
}

internal fun Ui.exampleTextArea(model: GalleryModel) {
    panel("composer") {
        text("message.label", "消息与代码", theme.type.label)
        textArea(model.message)
        text("sent", "已模拟发送 ${model.sent} 次", tone = Tone.MUTED)
        text("transcript.label", "只读记录", theme.type.label)
        textArea(model.transcript, rows = 2)
    }
}

internal fun Ui.exampleList(model: GalleryModel) {
    panel("history") {
        list("history.items", "变更记录", count = 10_000, selected = model.revision,
            size = Size(height = theme.sizes.row * 8)) { index ->
            ListRow("revision.$index", "第 ${index + 1} 版", enabled = index != 2) { model.revision = index }
        }
        text("history.status", "已选第 ${model.revision + 1} 版", tone = Tone.MUTED)
    }
}

internal fun Ui.exampleSettingsPanel(model: GalleryModel) {
    settingsPanel("preferences", "编辑与保存") {
        switch("autosave", "自动保存修改", model.autoSave) { model.autoSave = it }
        switch("notifications", "完成时通知我", model.notifications) { model.notifications = it }
        switch("badges", "在侧栏显示未读标记", model.badges) { model.badges = it }
        text("preferences.note", "仅对当前窗口生效。关闭窗口后恢复默认设置。", theme.type.caption, Tone.MUTED)
    }
    row("preferences.actions") {
        text("preferences.status", model.status, theme.type.caption, Tone.MUTED)
        spacer()
        button("reset", "还原") {
            model.autoSave = true
            model.notifications = true
            model.badges = false
            model.status = "已还原"
        }
        button("apply", "应用设置", ButtonStyle.PRIMARY) { model.status = "设置已应用" }
    }
}

internal fun Ui.exampleMasterDetail(model: GalleryModel) {
    val selected = model.files[model.selection]
    masterDetail("browser", master = {
        panel("files", padding = Space.SM) {
            list("documents", "文件", model.files.size, model.selection) { index ->
                val name = model.files[index]
                ListRow("file.$name", name) { model.selection = index }
            }
        }
    }) {
        panel("detail") {
            title("document", selected)
            text("summary", "此处可放置文件详情或应用自己的绘制区域。", tone = Tone.MUTED)
            row("detail.actions") {
                button("open", "打开", ButtonStyle.PRIMARY, subject = selected) { model.status = "已打开 $selected" }
                text("detail.status", model.status, tone = Tone.MUTED)
            }
        }
    }
}

internal fun Ui.exampleTitle(model: GalleryModel) {
    panel("titles") {
        title("primary", model.displayName)
        title("section", "章节标题", style = theme.type.heading)
    }
}

internal fun Ui.exampleText(model: GalleryModel) {
    panel("writing") {
        text("sample", "MarkI 使用系统字体。中文、英文和数字 123 都会用当前画布测量。")
        text("italic", "Italic · Résumé", theme.type.body.copy(italic = true))
        text("boldItalic", "Bold italic · Résumé", theme.type.body.copy(weight = Weight.BOLD, italic = true))
        text("caption", "补充说明 · ${model.displayName}", theme.type.caption, Tone.MUTED)
        text("warning", "移除后无法恢复", tone = Tone.DANGER)
    }
}

internal fun Ui.exampleRow(model: GalleryModel) {
    row("row", gap = Space.MD, align = Align.CENTER) {
        title("label", "快捷操作", theme.type.heading)
        button("create", "新建", ButtonStyle.PRIMARY, icon = Icon.ADD) { model.clicks++ }
        text("count", "已创建 ${model.clicks} 项", tone = Tone.MUTED)
    }
}

internal fun Ui.exampleColumn(model: GalleryModel) {
    column("stack", gap = Space.SM, align = Align.START) {
        title("stack.title", "个人资料", theme.type.heading)
        textField(model.name)
        button("update", "更新资料") { model.status = "资料已更新" }
        text("update.status", model.status, tone = Tone.MUTED)
    }
}

internal fun Ui.examplePanel(model: GalleryModel) {
    panel("account", padding = Space.LG) {
        title("name", model.name.text.ifBlank { "未命名" }, style = theme.type.heading)
        switch("visible", "显示在线状态", model.badges) { model.badges = it }
    }
}

internal fun Ui.exampleSpacer(model: GalleryModel) {
    row("line") {
        text("count", "已选择 ${model.selection + 1} 项")
        spacer()
        button("more", "全选") { model.selection = model.files.lastIndex }
    }
}

internal fun Ui.exampleThemed(model: GalleryModel) {
    for (dark in listOf(false, true)) {
        themed(model.resolve(dark)) {
            panel("sample.$dark") {
                title("label.$dark", if (dark) "深色区域" else "浅色区域", theme.type.heading)
                row("actions.$dark") {
                    button("accept.$dark", "继续", ButtonStyle.PRIMARY) { model.clicks++ }
                    text("counter.$dark", "已点击 ${model.clicks} 次", tone = Tone.MUTED)
                }
            }
        }
    }
}

internal fun Ui.exampleCustom(model: GalleryModel) {
    val colors = theme.palette
    panel("paths") {
        custom("drawing", Size(height = theme.sizes.row * 3)) { area ->
            val left = Pt(area.w * .10, area.h * .72)
            val right = Pt(area.w * .90, area.h * .28)
            curve(left, Pt(area.centerX, left.y), Pt(area.centerX, right.y), right, colors.accent, 3.0)
            for (point in listOf(left, right)) {
                rounded(Rect(point.x - 6, point.y - 6, 12.0, 12.0), colors.accent, 6.0)
            }
            item("path", area, "选择路径", selected = model.pinned, role = Role.BUTTON) { model.pinned = !model.pinned }
        }
        text("path.status", if (model.pinned) "已选择路径" else "选择路径以查看状态", tone = Tone.MUTED)
    }
}

private fun Ui.transferActions(model: GalleryModel) {
    row("transfer.actions") {
        button("advance", "发送 4 MB", enabled = model.transferred < 40, icon = Icon.SEND) { model.transferred += 4 }
        button("retry", "重试", icon = Icon.REFRESH) { model.transferred = 0 }
    }
}

internal fun Ui.exampleProgressBar(model: GalleryModel) {
    panel("transfer") {
        val amount = "${model.transferred} MB / 40 MB"
        text("amount", amount)
        progressBar("sending", "发送照片", model.transferred / 40.0, amount)
        transferActions(model)
        text("waiting", "正在连接手机", tone = Tone.MUTED)
        progressBar("connecting", "连接手机", null)
    }
}

internal fun Ui.exampleProgressRing(model: GalleryModel) {
    panel("transfer") {
        row("stages") {
            progressRing("start", "尚未开始", 0.0)
            progressRing("sending", "发送照片", model.transferred / 40.0)
            progressRing("done", "发送完成", 1.0)
            progressRing("waiting", "等待响应", null)
        }
        transferActions(model)
    }
}

internal fun Ui.exampleBadge(model: GalleryModel) {
    row("states") {
        badge("queued", "排队中")
        badge("sending", "发送中", BadgeTone.ACCENT, Icon.SEND)
        badge("done", "已完成", BadgeTone.SUCCESS, Icon.CHECK)
        badge("waiting", if (model.longText) "等待对方在手机上确认接收文件" else "等待确认", BadgeTone.WARNING, Icon.INFO)
        badge("failed", "失败", BadgeTone.DANGER, Icon.WARNING)
    }
}
