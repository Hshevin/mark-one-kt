# 用 MarkI 写桌面界面

1. 先读[快速上手](docs/design/README.md)和[组件索引](docs/design/components/README.md)。在仓库根目录运行 `./marki components`、`./marki docs Button`。Windows 用 `.\marki.cmd`。
2. 从[独立应用](checks/design/src/commonMain/kotlin/starter/Main.kt)或[单文件预览](gallery/src/preview/Preview.kt)开始。只需导入 `io.github.hshevin.marki.*` 和 `io.github.hshevin.marki.design.*`。选工具栏、设置页或主从模板，让布局测量系统文字。
3. 字段、选择和业务状态存在声明块外。每个控件用稳定唯一的 ID，图标按钮要有名称。目标可变的操作传 `subject`，执行前核实对象。只在事件中写入数据。文档标签用 `documentTabs`，两栏用 `splitView`，锚定浮层用 `anchoredPopup`。等高列表用 `list`，菜单用 `menuButton` 或 `UiState.showMenu`。自绘用 `custom`，用 `item` 登记操作，完成编辑用 `submitItem`。不要留存 `Scene`。嵌入时将 `theme.palette` 传给场景。
4. 用 `./marki preview SettingsPanel` 操作示例。自己的文件用 `./marki preview --recipe MyScreen.kt`。同一参数可传给 `screenshot`、`inspect --tree` 和 `check --json`。先修复检查报告中的文件和 ID，再复测窄窗、深色、长文本、F6、Tab、空格、Esc 和读屏名称。
5. 维护组件时同步修改公开签名、[Gallery 目录](gallery/src/commonMain/kotlin/gallery/Gallery.kt)和[编译用例](checks/design/src/commonMain/kotlin/starter/Examples.kt)，运行 `./marki generate`、`./marki check` 及[对应平台测试](CONTRIBUTING.md#验证)。设计层不依赖开发工具或停靠系统。

需要嵌入系统控件时，先读[原生视图](docs/native-views.md)。`./marki components --optional` 同时列出独立模块。网页使用[可选 WebView](webview/README.md)和独立消费程序，可用 `./marki docs WebView --json` 查看签名与示例。

迁移自绘应用时先看[旧控件迁移表](docs/design/migration.md)。

需要多面板时，先读[工作区说明](docs/workspace.md)。默认保留固定布局和内容操作。仅在应用明确允许用户调整布局时传入 `DockOptions()`。主题适配和画布吸附均可独立使用。

[框架入口和平台工具链](README.md) · [接入与验证约定](CONTRIBUTING.md) · [布局与交互配方](docs/design/recipes.md)

修改框架分层、布局、输入或状态生命周期时，先看[架构决策](docs/architecture/decisions-2026-12-29.md)和[复核记录](docs/architecture/review-2026-12-29.md)。
