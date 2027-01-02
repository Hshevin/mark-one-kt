package starter

import io.github.hshevin.marki.*
import io.github.hshevin.marki.design.*

// The component reference includes these complete, public-API-only functions verbatim.

// 在作用域内使用局部名。只有对接外部查看器或自绘命中时才需要用 ids 查询完整标识。
fun Ui.exampleIdScope(save: (String) -> Unit) {
    for (section in listOf("local", "cloud")) idScope(section) {
        button("save", "保存 $section") { save(section) }
    }
}

// 使用不可变的业务键。下标和标题在重排或改名时会改变。
fun Ui.exampleKeyed(records: List<Pair<String, String>>, open: (String) -> Unit) {
    val key = StableKey<Pair<String, String>>("record") { it.first }
    for (record in records) keyed(key, record) { item ->
        button("open", item.second, subject = item.first) { open(item.first) }
    }
}

// 不要用选中状态表达主要操作。删除等操作应设置 subject 并在回调中再次核对目标。
fun Ui.exampleButton(save: () -> Unit) {
    button("save", "保存", ButtonStyle.PRIMARY, action = save)
}

// 不要让读屏只读出图标或资源 ID。name 描述点击后会发生什么。
fun Ui.exampleIconButton(back: () -> Unit) {
    iconButton("back", Icon.BACK, "返回文件列表", action = back)
}

// 不要在声明块中修改业务值。用 onChange 接收下一值。
fun Ui.exampleSwitch(enabled: Boolean, update: (Boolean) -> Unit) {
    switch("auto", "自动保存", enabled, onChange = update)
}

// 每次打开都根据当前数据构建菜单。在 choose 内可用同一 UiState 的 showMenu 直接打开下一菜单。
fun Ui.exampleMenuButton(rename: () -> Unit) {
    menuButton("actions", "操作") {
        listOf(MenuEntry("rename", "重命名", choose = rename))
    }
}

// 在窗口工厂中创建 TextField("query", "搜索文件")，重复绘制时不能重新创建字段。
fun Ui.exampleSearchField(query: TextField) {
    searchField(query)
}

// 不要把保密字段内容放进日志、标题、提示或自定义语义中。
fun Ui.exampleTextField(name: TextField) {
    textField(name, size = Size(maxWidth = theme.sizes.field))
}

// 行标识跟随对象。不要使用排序后可能指向其他对象的下标。
fun Ui.exampleList(files: List<Pair<String, String>>, selected: Int, open: (String) -> Unit) {
    list("files", "文件", files.size, selected) { index ->
        val (key, name) = files[index]
        ListRow("file.$key", name) { open(key) }
    }
}

// 长标题的完整值会保留在语义中。必须显示全文时用 WRAP。
fun Ui.exampleTitle(name: String) {
    title("page", name, overflow = Overflow.WRAP)
}

// 默认按空白和中日韩文字断行。长路径等不可拆分的摘要应显式声明省略。
fun Ui.exampleText(path: String) {
    text("path", path, theme.type.caption.copy(italic = true), Tone.MUTED, Overflow.ELLIPSIS)
}

// gap 管相邻间距，align 管交叉轴。非必要不要关闭窄窗换行。
fun Ui.exampleRow(close: () -> Unit) {
    row("actions", align = Align.CENTER) {
        title("name", "文档", theme.type.heading)
        spacer()
        button("close", "关闭", action = close)
    }
}

// 让列根据内容计算高度。避免给会换行的正文固定高度。
fun Ui.exampleColumn() {
    column("about", gap = Space.SM, padding = Space.MD) {
        title("name", "关于")
        text("version", "开发版", tone = Tone.MUTED)
    }
}

// 面板提供背景和边框，普通垂直分组请用 column。
fun Ui.examplePanel() {
    panel("profile") {
        title("profile.name", "个人资料", theme.type.heading)
        text("profile.status", "已同步")
    }
}

// 弹性空白需要父容器有剩余空间。固定留白选 gap 和 padding。
fun Ui.exampleSpacer(sync: () -> Unit) {
    row("sync.row") {
        text("sync.state", "在线")
        spacer()
        button("sync", "同步", action = sync)
    }
}

// 改变深浅色时也给局部内容提供匹配的背景。局部主题不改变宿主场景的配色。
fun Ui.exampleThemed() {
    themed(Theme(dark = true).withDensity(Density.COMPACT)) {
        panel("example") { text("label", "深色预览") }
    }
}

// 标题和搜索框可以收缩。工具栏中的 ID 必须在同一宿主内唯一。
fun Ui.exampleToolbar(query: TextField, back: () -> Unit, refresh: () -> Unit) {
    toolbar {
        iconButton("back", Icon.BACK, "返回", action = back)
        title("page", "文件")
        spacer()
        searchField(query)
        button("refresh", "刷新", ButtonStyle.PRIMARY, action = refresh)
    }
}

// 设置页会生成 id.title 标题。跨页面替换操作对象时应先结束编辑并取消按压。
fun Ui.exampleSettingsPanel(autoSave: Boolean, update: (Boolean) -> Unit) {
    settingsPanel("general", "通用") {
        switch("save", "自动保存", autoSave, onChange = update)
    }
}

// 主从模板只管内容排布。切换对象时让操作的 subject 与当前项目一同变化。
fun Ui.exampleMasterDetail(id: String, name: String, open: (String) -> Unit) {
    masterDetail("documents", master = {
        text("category", "最近打开")
    }) {
        title("doc.name", name)
        button("open", "打开", subject = id) { open(id) }
    }
}

// 只在绘制回调里使用 Scene。自绘交互仍需名称、角色、稳定 ID 和键盘可执行的动作。
fun Ui.exampleCustom(open: () -> Unit) {
    val ink = theme.palette.accent
    custom("graph", Size(height = theme.sizes.row * 3)) { box ->
        segment(box.topLeft, box.center, ink)
        item("edge", box, "打开连线", role = Role.BUTTON, action = open)
    }
}

// 在窗口工厂创建模型和列。由文档键决定选择，排序后不保存旧下标。名称列的 edit 返回新值或 null 拒绝提交。
fun Ui.exampleTable(documents: DataModel<Pair<String, String>>, query: TextField) {
    searchField(query)
    table("documents", "文档记录", documents, emptyText = "没有匹配的文档")
}

// 在声明块外给 DataModel 传 parent，根项的父键为 null。子项键在整棵树内唯一，收起时才能正确保留身份。
fun Ui.exampleTree(folders: DataModel<Triple<String, String?, String>>) {
    tree("archive", "项目档案", folders, showHeader = true)
}

// 在声明块外分别创建两个 stateOf(1)。inputs 用来识别状态对象是否被替换。
fun Ui.exampleRegion(reports: ObservableState<Int>, invoices: ObservableState<Int>) {
    val height = Size(height = theme.sizes.row)
    region("report", inputs = reports, size = height) {
        button("add", "报告 · ${reports.value} 份 · 增加一份") { reports.value++ }
    }
    region("invoice", inputs = invoices, size = height) {
        button("add", "发票 · ${invoices.value} 份 · 增加一份") { invoices.value++ }
    }
}

// 在声明块外用 stateOf(0) 创建状态。只在事件中赋值。读取 value 或 by 委托也会建立订阅。
fun Ui.exampleObserve(count: ObservableState<Int>) {
    observe(count) { current ->
        text("value", "共 $current 份")
        button("add", "增加") { count.value++ }
    }
}

// 由外部状态控制显示。隐藏时仍声明 animatedVisibility，退出期间不再调用内容。
fun Ui.exampleAnimatedVisibility(open: ObservableState<Boolean>, name: TextField) {
    switch("toggle", "个人设置", open.value) { open.value = it }
    animatedVisibility("profile", open.value, enter = fadeIn(200) + slideIn(16), exit = fadeOut(150)) {
        settingsPanel("settings", "个人设置") { textField(name) }
    }
}

// 在声明块外创建 MotionValue(0.0)。事件控制播放，sample 负责在播放时刷新。
fun Ui.exampleMotionLayer(progress: MotionValue) {
    button("play", "播放") { progress.snapTo(0.0); progress.animateTo(1.0, tween(600)) }
    val t = motion.sample(progress)
    motionLayer("sample", MotionPose(scale = .8 + t * .2, rotationDegrees = 10.0 * (1.0 - t))) {
        button("reset", "复位") { progress.snapTo(0.0) }
    }
}

// 子控件使用当前过渡宽度重新排版。要让相邻项也随宽度移动，可把 motion.value 的结果传入 Size。
fun Ui.exampleAnimatedLayout(wide: ObservableState<Boolean>) {
    animatedLayout("summary", size = Size(width = if (wide.value) 260.0 else 156.0)) {
        button("toggle", if (wide.value) "收窄" else "展开") { wide.value = !wide.value }
    }
}

// 打开时传入希望聚焦的同一个字段。关闭只修改调用方状态，遮罩和退出画面由框架维护。
fun Ui.exampleDialog(open: ObservableState<Boolean>, name: TextField) {
    button("open", "编辑") { open.value = true }
    dialog("editor", open.value, "编辑资料", initialFocus = name, onDismiss = { open.value = false }) {
        textField(name)
        button("done", "完成") { open.value = false }
    }
}

// 校验只返回文字。在事件里保存稳定业务键指向的对象。密码提示中不要包含输入值。
fun Ui.exampleForm(id: String, name: TextField, save: (String, String) -> Unit) {
    menuButton("language", "Language") {
        MarkILocale.availableTags.map { lang ->
            MenuEntry("locale.$lang", lang, checked = MarkILocale.tag == lang) { MarkILocale.use(lang) }
        }
    }
    form("profile", "个人资料", subject = id, onSubmit = { save(id, name.text) }) {
        field(name) { if (it.isBlank()) "请填写名称" else null }
    }
}

// 选择项和列表由宿主持有。详情自动跟随稳定键，使用同一局部名称即可。
fun Ui.exampleNavigation(
    books: List<Pair<String, String>>, selected: Pair<String, String>?, choose: (Pair<String, String>) -> Unit,
) {
    val key = StableKey<Pair<String, String>>("book") { it.first }
    navigation("library", "书架", books, key, selected, label = { it.second }, onSelect = choose) { item ->
        title("book", item.second)
    }
}

// 宿主在窗口工厂里创建，使用同一对象跨帧声明。离屏预览会显示替代文字。
fun Ui.exampleNativeView(host: NativeViewHost) {
    nativeView("notes", "原生备注", host, size = Size(height = 44.0)) { reason ->
        if (reason == NativeViewState.UNAVAILABLE) "当前环境没有此控件" else "原生备注预览"
    }
    button("focus", "编辑备注") { host.requestFocus() }
}

// 在声明块外创建 ColorPickerState。预览只修改草稿，确认后再应用 value。
fun Ui.exampleColorPicker(picker: ColorPickerState) {
    colorPicker("color", picker)
}

// 每一轮对每个直接子项测量和放置一次。只保留计算结果，不跨回调保存 scope。
fun Ui.exampleLayout() {
    val centered = LayoutPolicy { scope ->
        val w = minOf(scope.width, scope.preferredWidth(0))
        val h = scope.measure(0, w)
        LayoutResult(h) { place(0, (width - w) / 2, 0.0) }
    }
    layout("center", centered) { title("heading", "居中的子项") }
}

// 返回自然宽度和最小宽度。收到实际 width 时根据该宽度返回所需高度。
fun Ui.exampleControl(label: String, choose: () -> Unit) {
    control("choose", label, measure = {
        val w = textWidth(label) + theme.space.lg * 2
        ControlSize(w, theme.sizes.control, minOf(w, 72.0))
    }, onPress = { choose() }) {
        val ink = theme.palette.button(ButtonStyle.SECONDARY, state)
        val paper = ink.fill ?: background
        panel(bounds, paper, ink.focus ?: ink.border)
        text(label, bounds.outset(-4.0), color = ink.ink, on = paper, center = true)
    }
}

// 只接管本组单行编辑器的普通回车。其余命令保留系统和外层行为。
fun Ui.exampleInputGroup(query: TextField, search: (String) -> Unit) {
    inputGroup("find", onFieldKey = { field, key ->
        val submit = field === query && key.name == "enter" && !key.command && !key.shift && !key.alt && !key.control
        if (submit) search(query.text)
        submit
    }) { searchField(query) }
}

// 用控件内的原始局部坐标计算数值。拖动可越过裁剪区域，取消时默认恢复按下前的值。
fun Ui.exampleRangeControl(value: Double, change: (Double) -> Unit) {
    val input = RangeInput(
        ControlRange(0.0, 100.0, value, 1.0, Axis.HORIZONTAL),
        valueAt = { point, box -> kotlin.math.round(100 * point.x / box.w) },
        onChange = change,
    )
    rangeControl("brightness", "显示亮度", input, measure = {
        ControlSize(textWidth("显示亮度 100%") + 112, theme.sizes.row, 112.0)
    }) {
        val y = bounds.h - 5
        text("显示亮度 ${value.toInt()}%", bounds.copy(h = y - 2))
        fill(Rect(0.0, y, bounds.w, 4.0), theme.palette.divider)
        fill(Rect(0.0, y, bounds.w * value / 100, 4.0), theme.palette.accent)
    }
}

// LocalKey 在组件声明外创建一次。相同的键在不同记录和不同 UiState 中各有一份状态。
fun Ui.exampleRemember(recordId: String, expanded: LocalKey<ObservableState<Boolean>>) {
    val open = remember(expanded, key = recordId) { stateOf(false) }
    button("details", if (open.value) "收起" else "展开", subject = recordId) {
        open.value = !open.value
    }
    if (open.value) text("note", "仅在此记录挂载时保留")
}

// 对于部分加载的集合，count 传完整数量。仅声明可见行和需要读屏揭示的相邻行。
fun Ui.exampleCollection(files: List<Pair<String, String>>, open: (String) -> Unit) {
    collection("library", "文件", files.size) {
        row("thumbnails", gap = Space.SM) {
            files.forEachIndexed { index, (key, title) ->
                collectionItem("file-$key", title, index, subject = key,
                    measure = { ControlSize(180.0, 64.0, 120.0) }, onPress = { open(key) }) {
                    text(title, center = true)
                }
            }
        }
    }
}

// 用业务键保持控件身份，index 是当前顺序中的位置，从零开始。
fun Ui.exampleCollectionItem(selected: String, select: (String) -> Unit) {
    val formats = listOf("PNG", "JPEG", "WebP")
    collection("formats", "图像格式", formats.size) {
        formats.forEachIndexed { index, format ->
            collectionItem("format-$format", format, index, selected = selected == format,
                measure = { ControlSize(180.0, theme.sizes.row, 80.0) }, onPress = { select(format) }) {
                val paint = buttonPaint()
                val fill = paint.fill ?: background
                panel(bounds, fill, paint.focus ?: paint.border)
                text(format, color = paint.ink, on = fill, center = true)
            }
        }
    }
}

// 只读行用完整名称描述两列，不注册空点击动作。
fun Ui.exampleCollectionText() {
    val commands = listOf("确认" to "Enter", "取消" to "Esc")
    collection("commands", "快捷键", commands.size) {
        commands.forEachIndexed { index, (label, key) ->
            collectionText("key-$key", "$label，$key", index) {
                val half = bounds.w / 2
                text(label, Rect(0.0, 0.0, half, bounds.h))
                text(key, Rect(half, 0.0, half, bounds.h), theme.type.label)
            }
        }
    }
}

// 两栏各用一个持久的 ScrollState，列内标题放在滚动区上方。
fun Ui.exampleScrollArea(left: ScrollState, right: ScrollState) {
    row("columns", align = Align.STRETCH, wrap = false, size = Size.Grow) {
        column("side", size = Size(width = 124.0)) {
            title("folders", "目录")
            scrollArea("left", "目录", left) {
                repeat(15) { i -> text("folder-$i", "第 ${i + 1} 章") }
            }
        }
        scrollArea("right", "正文", right) {
            repeat(60) { i -> text("paragraph-$i", "第 ${i + 1} 段") }
        }
    }
}

// 仅声明可见行和相邻行，布局高度仍是完整集合的高度。排序或筛选变化时更新 revision。
fun Ui.exampleNavigableCollection(files: List<String>, revision: Long, scroll: ScrollState, open: (String) -> Unit) {
    scrollArea("pane", "文件", scroll, Size(height = 240.0)) { viewport ->
        val rows = viewport.rows(files.size, 48.0, extra = 1)
        val nav = CollectionNavigation(48.0, revision = revision) { i -> CollectionTarget("file-${files[i]}") }
        navigableCollection("files", "文件", files.size, nav) {
            layout("rows", LayoutPolicy { m ->
                for (i in m.indices) m.measure(i, m.width)
                LayoutResult(files.size * 48.0) {
                    for (i in indices) place(i, 0.0, (rows.first + i) * 48.0)
                }
            }) {
                for (i in rows) {
                    val file = files[i]
                    collectionItem("file-$file", file, i, measure = { ControlSize(160.0, 48.0) },
                        onPress = { open(file) }) {
                        if (state.focused) panel(bounds, background, theme.palette.focus)
                        text(file)
                    }
                }
            }
        }
    }
}

// 在声明外保留比例，预览只更新画面，提交时再保存。
fun Ui.exampleSplitView(ratio: Double, preview: (Double) -> Unit, save: (Double) -> Unit) {
    splitView("compare", "调整文档分栏", ratio, SplitLayout(minFirst = 96.0, minSecond = 96.0),
        onPreview = preview, onCommit = save,
        first = { title("title", "原文") }, second = { title("title", "译文") })
}

// 原生标题栏与声明共用同一个快照。宿主在处理拖放前重新核对源文档与目标。
fun Ui.exampleDocumentTabs(tabs: DocumentTabs, select: (String) -> Unit, close: (String) -> Unit,
    move: (String, Int) -> Unit, drop: (DocumentDrop) -> Unit, drag: (DocumentDrop?) -> Unit) {
    documentTabs("documents", "全部文档", tabs, onSelect = select, onClose = close, onMove = move,
        onDrop = drop, onDrag = drag)
}

// anchor 使用当前页面视口坐标。批注与聚焦的字段都由应用持有。
fun Ui.exampleAnchoredPopup(open: Boolean, anchor: Rect, note: String, copy: (String) -> Unit, dismiss: () -> Unit) {
    anchoredPopup("comment", open, "批注", anchor,
        actions = { button("copy", "复制", ButtonStyle.QUIET) { copy(note) } },
        onDismiss = dismiss) {
        text("words", note)
    }
}

// 复用同一份行框。custom 可以使用宿主的 Scene，命中区域可与整行绘制范围不同。
fun Ui.exampleCollectionRows(scroll: ScrollState, open: (Int) -> Unit) {
    scrollArea("notes", "批注", scroll) { view ->
        val box = { i: Int -> Rect(0.0, i * 56.0, view.width, 52.0) }
        val keys = CollectionNavigation(52.0, rowBounds = box) { CollectionTarget("note-$it") }
        navigableCollection("comments", "批注列表", 500, keys) {
            collectionRows("rows", 28000.0, view.rows(500, 1, box), box) { i ->
                val title = "第 ${i + 1} 条批注"
                collectionItem("note-$i", title, i, hit = box(i).copy(y = 0.0, h = 40.0),
                    onPress = { open(i) }, custom = { row -> label(title, row, color = theme.palette.text) })
            }
        }
    }
}

// 在窗口工厂中创建 TextField("message", "消息", multiline = true, onSubmit = send)。
fun Ui.exampleTextArea(message: TextField) {
    textArea(message, rows = 4)
}

// 在窗口工厂中创建 val notice = ToastState()，将它传给页面。
fun Ui.exampleToast(notice: ToastState, copy: () -> Boolean, send: () -> (() -> Unit)) {
    button("copy", "复制") {
        if (copy()) notice.show("已复制到剪贴板")
    }
    button("send", "发送") {
        val undo = send()
        notice.show("已发送给平板电脑", "撤销", key = "send", action = undo)
    }
    toast("notice", notice)
}

// 总量未知时传 null。高频更新时将每项放在独立 region 内，只在块内读取该项的状态。
fun Ui.exampleProgressBar(sent: ObservableState<Double>) {
    region("transfer", sent, Size(height = 6.0)) {
        progressBar("send", "发送照片", sent.value / 40.0, "${sent.value} MB / 40 MB", subject = "photos")
    }
}

// 不要用零代替未知总量。启用减少动效后未知进度保持静止。
fun Ui.exampleProgressRing() {
    row("progress") {
        progressRing("waiting", "等待接收", null)
        progressRing("received", "接收照片", 0.75)
    }
}

// 必须用单行文字表达状态，不能只靠红色或警告图标。
fun Ui.exampleBadge() {
    badge("failed", "发送失败", BadgeTone.DANGER, Icon.WARNING)
}

// 使用设备的稳定标识。按钮为键盘和读屏用户提供相同操作。
fun Ui.exampleFileDropTarget(
    device: String, send: (String, List<String>) -> Boolean, choose: (String) -> Unit,
    receive: (String, IncomingFiles) -> Boolean,
) {
    fileDropTarget("device", subject = device, onIncoming = { receive(device, it) },
        onDrop = { paths -> send(device, paths) }) { over ->
        button("choose", if (over) "松开以发送" else "选择文件", subject = device) { choose(device) }
    }
}

// 只提供已写入磁盘的本地文件。点击文件行仍然打开文件。
fun Ui.exampleFileDragSource(path: String, name: String, open: (String) -> Unit) {
    fileDragSource("file", { listOf(path) }, subject = path) {
        button("open", name, subject = path) { open(path) }
    }
}
