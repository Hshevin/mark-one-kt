package gallery

import io.github.hshevin.marki.*
import io.github.hshevin.marki.design.*

internal class Example(
    val id: String, val title: String, val introduction: String, val draw: Ui.(GalleryModel) -> Unit,
)

// The CLI resolves these same ids. Each entry links to a compiled recipe.
internal val examples = listOf(
    Example("Gallery", "组件概览", "实际操作下方控件，或从目录进入单个示例。", Ui::exampleGallery),
    Example("ThemeEditor", "主题编辑器", "调整品牌色、布局与动态效果，在当前窗口即时预览。", Ui::exampleThemeEditor),
    Example("Toolbar", "工具栏", "缩小窗口，查看标题、搜索框和操作按钮如何让出空间。", Ui::exampleToolbar),
    Example("SettingsPanel", "设置页", "把相关选项放在同一组，开关和按钮直接更新本地状态。", Ui::exampleSettingsPanel),
    Example("MasterDetail", "主从布局", "选择文件查看详情。窗口变窄时，两栏按阅读顺序排列。", Ui::exampleMasterDetail),
    Example("Button", "按钮", "试用主要、次要、弱化和危险操作，禁用按钮不能执行。", Ui::exampleButton),
    Example("IdScope", "局部标识", "两组设置复用相同的局部名称，分别操作互不影响。", Ui::exampleIdScope),
    Example("Keyed", "稳定键", "交换两项的位置，再操作同一项，确认它仍对应原来的记录。", Ui::exampleKeyed),
    Example("IconButton", "图标按钮", "图标使用矢量路径。悬停显示名称，读屏也会读出此名称。", Ui::exampleIconButton),
    Example("Switch", "开关", "开关按复选框发布选中状态，按空格也能切换。", Ui::exampleSwitch),
    Example("MenuButton", "菜单", "选择“移动到”打开位置菜单。用方向键移动，回车确认，Esc 关闭。", Ui::exampleMenuButton),
    Example("SearchField", "搜索框", "输入文件名的一部分，查看筛选结果。", Ui::exampleSearchField),
    Example("TextField", "单行输入", "点击或按 Tab 进入系统编辑器，编辑时可使用输入法和撤销。", Ui::exampleTextField),
    Example("TextArea", "多行输入", "回车换行，⌘/Ctrl+回车发送，Tab 切换字段，Esc 结束编辑。", Ui::exampleTextArea),
    Example("List", "虚拟列表", "试用翻页键与 Home、End。仅访问视口附近的行。", Ui::exampleList),
    Example("Table", "数据表格", "十万条文档记录。点列标题排序，选中名称后按 F2 编辑，左右键换列。", Ui::exampleTable),
    Example("Tree", "树形控件", "按名称查找并保留上级目录。左右键展开或收起，Shift 加左右键换列。", Ui::exampleTree),
    Example("Observe", "可观察状态", "切换两组计数，试用同一事件中的多次更新。", Ui::exampleObserve),
    Example("Remember", "局部状态", "展开一条记录，再倒转顺序。展开状态跟随记录，移除再插入时重新创建。", Ui::exampleRemember),
    Example("Region", "局部更新", "分别增加两份文件的打印份数。每组直接读取自己的状态，另一组可复用之前的布局。", Ui::exampleRegion),
    Example("AnimatedVisibility", "面板进出场", "快速切换两次，观察整组控件如何从当前进度返回。", Ui::exampleAnimatedVisibility),
    Example("MotionLayer", "组合动效", "播放、暂停、继续或反向运行。旋转后的按钮仍可点击。", Ui::exampleMotionLayer),
    Example("AnimatedLayout", "布局过渡", "切换宽度和强调色，观察内容与命中区域的位置。", Ui::exampleAnimatedLayout),
    Example("Dialog", "编辑别名", "按 Esc 或关闭按钮收起，重新打开后可继续编辑。", Ui::exampleDialog),
    Example("Toast", "轻提示", "试着连续发送两次，或把鼠标停在提示上，稍后再撤销。", Ui::exampleToast),
    Example("AnchoredPopup", "锚定浮层", "打开长批注，用滚轮或翻页键阅读，点外侧或按 Esc 关闭。", Ui::exampleAnchoredPopup),
    Example("NativeView", "原生子视图", "用系统输入框编辑备注。打开弹窗再返回，保留原来的内容。", Ui::exampleNativeView),
    Example("Form", "表单", "切换内置按钮语言，保留两组草稿。清空名称查看提示，回车提交。", Ui::exampleForm),
    Example("Navigation", "导航与详情", "选择一组资料，或按方向键切换。缩窄窗口可切换为单列。", Ui::exampleNavigation),
    Example("Title", "标题", "默认保留完整的读屏名称，长标题可在尾部省略。", Ui::exampleTitle),
    Example("Text", "正文", "常规、斜体和粗斜体按实际字形测量并换行。", Ui::exampleText),
    Example("Row", "行", "同一行可对齐不同高度的内容，空间不足时换行。", Ui::exampleRow),
    Example("Column", "列", "列在可用宽度内依次放置子项。", Ui::exampleColumn),
    Example("Panel", "内容分组", "表面色和边框随主题变化。", Ui::examplePanel),
    Example("Spacer", "弹性空白", "左右操作之间的间距随窗口宽度变化。", Ui::exampleSpacer),
    Example("Themed", "局部主题", "同一页面可混用独立的浅色和深色区域。", Ui::exampleThemed),
    Example("ColorPicker", "颜色选择器", "拖动滑杆或输入颜色值。确认保存预览，取消还原当前颜色。", Ui::exampleColorPicker),
    Example("Layout", "自定义布局", "面板根据可用宽度并排或堆叠，子控件保留自己的输入和读屏操作。", Ui::exampleLayout),
    Example("Collection", "自定义集合", "按窗口宽度排列文件卡片。点按卡片更改选择，读屏保留条目的位置和总数。", Ui::exampleCollection),
    Example("NavigableCollection", "集合键盘导航", "用 F6 和 Tab 进入文件区，试用方向键和翻页键。回车或空格打开当前项。", Ui::exampleNavigableCollection),
    Example("ScrollArea", "独立滚动区", "将鼠标放在任一列上滚动。两栏独立滚动，标题固定在顶部。", Ui::exampleScrollArea),
    Example("CollectionItem", "集合项", "用方向明确的焦点边框和勾选标记区分当前焦点与选择。", Ui::exampleCollectionItem),
    Example("CollectionRows", "按行框布局", "每行容纳不同数量的摘录。左右按顺序移动，上下选择相邻行中水平最近的一项。", Ui::exampleCollectionRows),
    Example("CollectionText", "只读集合行", "左右两列组成一条读屏名称。滚动浏览，Tab 会跳过这些说明行。", Ui::exampleCollectionText),
    Example("Control", "自定义控件", "按实际字宽测量的提醒开关。点按或按空格切换，读屏可查询当前状态。", Ui::exampleControl),
    Example("RangeControl", "拖动数值", "拖动调整显示亮度，Esc 还原。按 F6 后用方向键微调，Home 和 End 跳到两端。", Ui::exampleRangeControl),
    Example("SplitView", "可调分栏", "拖动分隔条，按 Esc 取消，双击等分。按 F6 后用方向键微调。", Ui::exampleSplitView),
    Example("DocumentTabs", "文档标签栏", "拖动标签调整顺序。窄窗用右侧菜单切换文档，跨窗拖动可用 insertion 标出落点。", Ui::exampleDocumentTabs),
    Example("FileDropTarget", "文件投放", "将文件或 macOS 照片拖到设备卡片上。可从下方拖出收到的文件。示例不发送文件。", Ui::exampleFileDropTarget),
    Example("FileDragSource", "拖出文件", "选择一个已有文件，再把文件行拖到访达。仅支持复制。", Ui::exampleFileDragSource),
    Example("InputGroup", "输入分组", "在搜索框按回车提交，按 Esc 结束编辑。未处理的操作继续交给外层。", Ui::exampleInputGroup),
    Example("Custom", "自绘区域", "用局部 Scene 继续绘制路径，并注册自己的命中区域。", Ui::exampleCustom),
    Example("ProgressBar", "进度条", "更改已发送的字节数，或重试以回到起点。下方展示未知总量的进度。", Ui::exampleProgressBar),
    Example("ProgressRing", "环形进度", "从顶部顺时针显示进度。最后一项正在等待对方响应。", Ui::exampleProgressRing),
    Example("Badge", "状态标签", "文字说明传输状态，颜色和图标补充提示。", Ui::exampleBadge),
)

private fun Ui.header(model: GalleryModel, width: Double) {
    row("header", gap = Space.SM) {
        custom("emblem", Size(width = theme.sizes.control, height = theme.sizes.control)) { box ->
            val ink = theme.palette.onAccent
            rounded(box, theme.palette.accent, theme.shape.corner)
            fun p(x: Double, y: Double) = Pt(box.w * x, box.h * y)
            val points = listOf(p(.24, .72), p(.24, .28), p(.50, .57), p(.76, .28), p(.76, .72))
            points.zipWithNext { from, to -> segment(from, to, ink, box.w * .075) }
        }
        title("brand", if (width < 380) "MarkI" else "MarkI Gallery", style = theme.type.heading)
        spacer()
        if (width < 780 && model.browsing) {
            menuButton("browse", "目录") {
                examples.map { item ->
                    MenuEntry("browse.${item.id}", item.title, checked = item.id == model.page) { model.page = item.id }
                }
            }
        }
        if (width < 540) {
            menuButton("appearance", "外观") {
                listOf(
                    MenuEntry("light", "浅色", model.appearance == Appearance.LIGHT) { model.appearance(Appearance.LIGHT) },
                    MenuEntry("dark", "深色", model.appearance == Appearance.DARK) { model.appearance(Appearance.DARK) },
                    MenuEntry("system", "跟随系统", model.appearance == Appearance.SYSTEM) { model.appearance(Appearance.SYSTEM) },
                    MenuEntry("density", "紧凑", model.density == Density.COMPACT) { model.toggleDensity() },
                    MenuEntry("motion", "减少动态效果", model.reduced) { model.reduced = !model.reduced },
                )
            }
            return@row
        }
        iconButton("light", Icon.SUN, "浅色", selected = model.appearance == Appearance.LIGHT) {
            model.appearance(Appearance.LIGHT)
        }
        iconButton("dark", Icon.MOON, "深色", selected = model.appearance == Appearance.DARK) {
            model.appearance(Appearance.DARK)
        }
        button("system", "跟随系统", ButtonStyle.QUIET, selected = model.appearance == Appearance.SYSTEM) {
            model.appearance(Appearance.SYSTEM)
        }
        button("density", "紧凑", icon = Icon.SLIDERS, selected = model.density == Density.COMPACT) {
            model.toggleDensity()
        }
    }
}

private fun Ui.navigation(model: GalleryModel) {
    panel("catalog", gap = Space.SM, padding = Space.MD) {
        text("catalog.label", "示例目录", style = theme.type.label, tone = Tone.MUTED)
        val selected = examples.indexOfFirst { it.id == model.page }
        list("catalog.list", "示例目录", examples.size, selected, Size(height = theme.sizes.row * 11)) { index ->
            val item = examples[index]
            ListRow("catalog.${item.id}", item.title, hint = item.id) { model.page = item.id }
        }
    }
    text("keyboard", "F6 导航控件 · Tab 换焦", theme.type.caption, Tone.MUTED)
}

internal fun Ui.gallery(model: GalleryModel, width: Double) {
    if (model.page == "Local") return model.local(this)
    val narrow = width < 780
    column("shell", gap = Space.LG, padding = if (width < 500) Space.MD else Space.XL) {
        header(model, width)
        val story = examples.single { it.id == model.page }
        val show: Ui.() -> Unit = {
            column("intro", gap = Space.XS) {
                title("page.title", story.title)
                text("page.intro", story.introduction, tone = Tone.MUTED)
            }
            story.draw(this, model)
        }
        if (model.browsing && !narrow) {
            masterDetail("gallery", sideWidth = 198.0, stackBelow = 680.0,
                master = { navigation(model) }, detail = show)
        } else show()
    }
}
