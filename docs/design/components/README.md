<!-- 由 ./marki generate 生成 -->
# 组件索引

参数和默认值取自 Kotlin 签名。所有用例均在独立消费工程内编译。

| 组件 | 用途 |
| --- | --- |
| [Toolbar · 工具栏](Toolbar.md) | 窄窗中先缩短标题和搜索框，再将放不下的操作移到下一行。 |
| [SettingsPanel · 设置页](SettingsPanel.md) | 设置区域自动添加标题。注入开关与操作，应用保留每个值和保存策略。 |
| [MasterDetail · 主从布局](MasterDetail.md) | 宽窗显示两列，窄窗按声明顺序纵向堆叠。用稳定行 ID 保存选择。 |
| [Button · 按钮](Button.md) | 普通操作默认次按钮。主要操作用 PRIMARY，破坏性操作用 DANGER 并传 subject 绑定目标。 |
| [IdScope · 局部标识](IdScope.md) | 给一组控件添加可嵌套的局部名称，不引入布局容器。子项仍用局部 ID。 |
| [Keyed · 稳定键](Keyed.md) | 用类型明确的业务键标识重复内容。插入或调整顺序后仍绑定同一对象。 |
| [IconButton · 图标按钮](IconButton.md) | 纯图标操作必须有可读名称，默认也将名称用作悬停提示。 |
| [Switch · 开关](Switch.md) | 开关使用 CHECK_BOX 语义。checked 由宿主提供，回调只提交下一值。 |
| [MenuButton · 菜单](MenuButton.md) | 每次打开时创建菜单项。支持方向键、Esc、焦点与滚动。 |
| [SearchField · 搜索框](SearchField.md) | 单行搜索框。跨帧保留 TextField，在 onChange 或 onSubmit 中处理业务。 |
| [TextField · 单行输入](TextField.md) | 单行原生编辑器，支持只读和保密字段。密码在非编辑状态只绘制掩码。 |
| [TextArea · 多行输入](TextArea.md) | 多行原生编辑器。rows 指定自然高度的行数。回车换行，⌘/Ctrl+回车提交，Tab 移动焦点，Esc 结束编辑。 |
| [List · 虚拟列表](List.md) | 等高虚拟列表。按内容给行分配稳定 ID，不能用排序后可能改变的下标作身份。 |
| [Table · 数据表格](Table.md) | 固定表头、双向滚动的虚拟表格。选择跟随数据键，点可排序列切换顺序，按 F2 编辑。 |
| [Tree · 树形控件](Tree.md) | 按层级缩进首列的虚拟树。左右键展开或返回父项，筛选保留匹配路径，支持多列与原生编辑。 |
| [Observe · 可观察状态](Observe.md) | 将 stateOf 创建的值交给声明块。直接读取 value 或使用 by 委托也会自动跟踪。 |
| [Remember · 局部状态](Remember.md) | 按所在作用域保留组件自己的状态。把 LocalKey 放在声明外，key 改变或组件移除时释放旧值。 |
| [Region · 局部更新](Region.md) | 按稳定 ID 复用纵向子树。块内直接读取 stateOf。普通参数、动作和状态对象的替换放入不可变的 inputs，没有时传 Unit。 |
| [AnimatedVisibility · 面板进出场](AnimatedVisibility.md) | 为整个控件组组合进出场。退出时仅保留末帧像素和布局位置，立即移除输入与读屏操作。 |
| [MotionLayer · 组合动效](MotionLayer.md) | 以自定义进度控制整组的透明度、位移、缩放与旋转。透明度为零时组内不接收输入。 |
| [AnimatedLayout · 布局过渡](AnimatedLayout.md) | 在新旧排版矩形间平滑过渡。按当前宽度重新布局子控件，命中和读屏边界随之移动。 |
| [Dialog · 编辑别名](Dialog.md) | 在页面之上展示一个模态对话框。保留声明并切换 open，遮罩持续到退出动画结束。actions 固定在标题与关闭按钮之间。 |
| [Toast · 轻提示](Toast.md) | 在视口底部显示一条非模态轻提示。悬停、聚焦、按住操作按钮或打开模态浮层时暂停计时。 |
| [AnchoredPopup · 锚定浮层](AnchoredPopup.md) | 在当前页面的锚点旁展示可滚动内容。anchor 相对页面视口，支持零面积的点。actions 固定在标题与关闭按钮之间。点击外侧或按 Esc 请求关闭。 |
| [NativeView · 原生子视图](NativeView.md) | 在布局内放置真实平台子视图。为无宿主、无法创建及暂时不能合成的情况提供替代说明。自定义说明在屏外也可能求值。 |
| [Form · 表单](Form.md) | 把已有的单行原生字段组成表单。显示校验提示，提交按钮和字段回车都重新检查当前对象。 |
| [Navigation · 导航与详情](Navigation.md) | 用稳定键连接导航列表与详情，宽窗分栏，窄窗依次排列。选中项和数据由调用方持有。 |
| [Title · 标题](Title.md) | 标题保留完整的读屏名称。可收缩标题默认允许尾部省略。 |
| [Text · 正文](Text.md) | 正文按系统字体测量。允许省略的单行摘要需显式选择 ELLIPSIS。 |
| [Row · 行](Row.md) | 沿横向分配宽度，按子项最小宽度换行。关闭 wrap 前先检查窄窗。 |
| [Column · 列](Column.md) | 从上到下排列，默认撑满可用宽度。用 align 指定短内容的水平位置。 |
| [Panel · 内容分组](Panel.md) | 带主题表面色与边框的列。嵌套时优先用普通 column 减少视觉层次。 |
| [Spacer · 弹性空白](Spacer.md) | 沿父容器主轴按权重分掉剩余空间。固定留白用 gap 或 padding。 |
| [Themed · 局部主题](Themed.md) | 局部替换主题。只影响此块内的声明，跨深浅色时用 panel 同时提供背景。 |
| [ColorPicker · 颜色选择器](ColorPicker.md) | 可嵌入的 RGBA 选择器。状态保存在声明块外，确认后读取 value，取消还原草稿。 |
| [Layout · 自定义布局](Layout.md) | 按自定义策略测量并放置真实子控件。坐标相对容器，内容、命中和读屏范围一起裁剪。 |
| [Collection · 自定义集合](Collection.md) | 为条目提供读屏集合和总数。子项按无间距纵列排列，可嵌套 layout。保留原有 ID 和页面滚动。 |
| [NavigableCollection · 集合键盘导航](NavigableCollection.md) | 为列表或多列网格提供方向键、整行翻页和焦点揭示。只需声明可见行和相邻行，激活复用 collectionItem 的 onPress。嵌入宿主需开启 Surface.keyboardNavigation 并转交按键。 |
| [ScrollArea · 独立滚动区](ScrollArea.md) | 在页内建立纵向滚动区。按最终可用宽高声明内容，保留子项 ID。每个区域单独持有 ScrollState。只读宿主可转交 UiState.key 和 wheel 并主动重画。 |
| [CollectionItem · 集合项](CollectionItem.md) | index 是全局零基索引。hit 是行内局部命中框。custom 在整行的 Scene 中自绘并可注册子操作，draw 只绘制。声明可见行和相邻行以支持读屏滚动。 |
| [CollectionRows · 按行框布局](CollectionRows.md) | 按内容坐标放置可见行和相邻行，保留完整滚动高度。每个索引声明一个子项，rowBounds 可与视口和导航共用。 |
| [CollectionText · 只读集合行](CollectionText.md) | 只读集合行。可分列绘制，读屏只描述一条完整名称。行不参与点击和焦点遍历，屏外相邻行只提供滚入操作。 |
| [Control · 自定义控件](Control.md) | 自定义可操作控件。按分配宽度测高，在局部坐标绘制，点击、回车、空格和读屏使用同一个 onPress。 |
| [RangeControl · 拖动数值](RangeControl.md) | 自定义可拖动数值控件。按起始局部坐标预览，松开提交，Esc 取消。提供键盘与读屏调节。 |
| [SplitView · 可调分栏](SplitView.md) | 两栏共用扣除分隔条后的空间。拖动调用 onPreview，取消时传回原比例，松开、双击复位和键盘调节调用 onCommit。 |
| [DocumentTabs · 文档标签栏](DocumentTabs.md) | 显示文档和关闭操作。窄窗列出当前文档和全部文档菜单。方向键移动焦点，空格选择，拖动时 onMove 报告目标索引，取消时回报原索引。onDrag 报告拖动位置，结束时在 onDrop 前传回 null。drawTab 只绘制，关闭按钮隐藏时仍可用键盘和读屏操作。 |
| [FileDropTarget · 文件投放](FileDropTarget.md) | 包裹可接收文件的内容。目标可变时传稳定的 subject，投放前再次核对业务对象。 |
| [FileDragSource · 拖出文件](FileDragSource.md) | 拖动超过阈值时读取现有本地文件路径。普通点击仍交给内容。 |
| [InputGroup · 输入分组](InputGroup.md) | 按焦点或命中接收子项未处理的按键、字段命令和滚轮。返回 false 可传给外层，子项按无间距纵列排列。 |
| [Custom · 自绘区域](Custom.md) | 在裁剪后的局部坐标绘制画布。内部的语义和命中由绘制者通过 Scene 注册。 |
| [ProgressBar · 进度条](ProgressBar.md) | 水平进度条。value 为 0 到 1，越界时截到端点，非有限值会抛出 IllegalArgumentException。null 表示总量未知。valueText 可提供读屏说明。 |
| [ProgressRing · 环形进度](ProgressRing.md) | 从顶部顺时针绘制进度。value 为 0 到 1，越界时截到端点，非有限值会抛出 IllegalArgumentException。null 表示总量未知。减少动效时显示静止弧线。 |
| [Badge · 状态标签](Badge.md) | 只读状态标签。用非空文字说明状态，图标和颜色只作补充。 |

[WebView · 网页视图（可选）](WebView.md) 使用独立构建和消费程序。
