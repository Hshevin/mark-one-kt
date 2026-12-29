# 架构兼容性验证

起点为 `bfb22eea851f46af36fb4b34d5a818e0074b68ca`。比较时冻结同一份旧业务源码、原来公开的 Kotlin 签名与 [GTK C 入口](../../include/marki/gtk-host.h)。使用同一 JDK、Kotlin/Native、系统字体和原生 SDK。所有命令都在本地运行。

## 构建与行为

1. 按[协作与升级](../../CONTRIBUTING.md#验证)运行 `./gradlew checkMarkIBoundary`，然后构建三个目标的测试程序和 `checks/consumer`。按原平台启动独立程序，核实打开、测量、绘制、关闭各一次。Linux 另编译 `checks/consumer/check-gtk.sh` 和运行 `GtkRegionsTest`，Windows 运行 `BorrowedCanvasTest`。组合构建和仅使用本地发布产物的消费端都要验证。
2. 验证输入及撤销时，保留 `EmbeddedGestureTest`、`EmbeddedRefreshTest`、`SurfaceTest`、`LayoutInputTest`、`WorkspaceModalTest`、`CompositionTest`、`NativeViewHostTest` 和 `Region` 系列测试。运行 `MacBackingTest`、`WinEmbeddedPressTest` 和专用 Xvfb 中的 `GtkEmbeddedPressTest`。后者需要 `MARKI_TEST_DAMAGE_GTK=1`，分别设置 `GDK_SCALE=1` 与 `2`。原生 GTK 窗口测试独立于普通套件运行，以保留无显示启动场景。
3. 按[普通界面对照](../../checks/ui-performance/README.md)运行以下命令，冻结基线和候选的同一份探针。逐项比较 39 帧的 RGBA、命中、读屏描述、布局和绘制计数。命令里的 `HEAD` 只包含已提交源码。

```sh
python3 -B checks/ui-performance/run.py "$(git rev-parse HEAD)" \
    --baseline bfb22eea851f46af36fb4b34d5a818e0074b68ca --offline
```

完整的旧消费端冻结、测试宿主构建与跨系统证据要求见[三端验证](../validation.md)。交叉链接成功只证明构建，不算运行通过。GTK、Wine、物理桌面和没有可见窗口时的测试结果分别记录。

## 分层编译

按[模块检查](modules.md)验证实际依赖和反向引用。保留原白盒套件，另执行 `:<目标>AssemblyTest` 和独立消费端。手动比较时，分层候选需把六个库一起交给检查器。下例使用 Bash 或 Zsh。

```sh
T=macosArm64
python3 -B tools/validation/contracts.py "build/classes/kotlin/$T/main/klib/mark-one-kt" \
    modules/{core,design,workspace,documents,integration}/build/classes/kotlin/"$T"/main/klib/marki-* \
    --baseline "$D/$T.json" --out "$D/$T.diff.json"
```

## 公开契约

[契约检查器](../../tools/validation/contracts.py) 使用与编译器配套的 `klib`。先在基线中生成快照，然后在候选中对同一目标运行比较。三个目标分别使用 `macosArm64`、`linuxX64` 和 `mingwX64`。以下以一个未拆分的基线为例。结果存到两次运行均可读的独立目录 `D`。

```sh
T=macosArm64
./gradlew compileKotlinMacosArm64
python3 -B tools/validation/contracts.py "build/classes/kotlin/$T/main/klib/mark-one-kt" \
    --out "$D/$T.json"
```

检查器接受组成分发包的全部 Kotlin 库，以公开限定名汇总。候选命令将每个库的路径依次列入位置参数，并传 `--baseline "$D/$T.json" --out "$D/$T.diff.json"`。它同时检查 ABI、具名参数、默认值、枚举、密封子类和 GTK 头文件。已公开条目消失、变更或给旧契约引入新的抽象要求时返回失败。此检查不能替代对冻结消费端的实际链接、行为测试或源码审查。

## 每个表面的编辑与输入

独立窗口和嵌入宿主都只持有一份 [Surface](../../src/commonMain/kotlin/io/github/hshevin/marki/Surface.kt)。宿主提供布局或绘制回调，应用继续管理业务对象和快捷键，原生视图管理系统编辑器、窗口句柄和绘图上下文。

- [SurfaceUpdates](../../src/commonMain/kotlin/io/github/hshevin/marki/SurfaceUpdates.kt) 管理模型、布局、画面版本和合并重绘。只有本轮成功布局才确认输入，只有完整绘制才确认画面。它复用帧队列与重绘区域记录。
- [SurfaceEditing](../../src/commonMain/kotlin/io/github/hshevin/marki/SurfaceEditing.kt) 管理本轮字段、焦点请求、字段遍历、遮挡和已挂载的编辑器。`focused` 可以早于首次排版，`editing` 要等编辑器挂载。每次重新打开同一对象也获得新会话。系统文本回调只认当前编号，Enter、完成按钮以及结束编辑后的动作还要核对会话、挂载对象与模态层。
- [SurfaceRegions](../../src/commonMain/kotlin/io/github/hshevin/marki/SurfaceRegions.kt) 在本表面内决定弹层、焦点、按键和滚轮的归属。[SurfaceAccess](../../src/commonMain/kotlin/io/github/hshevin/marki/SurfaceAccess.kt) 维护读屏快照、导航和延期的读屏请求。关闭先禁止后续输入，即使某个撤销回调抛错，仍要依次结束编辑、释放其余挂载对象、注销读屏，再报告原错误。

用 `SurfaceEditingLifetimeTest`、`CommitEditingTest`、`SurfaceRegionsTest`、`FrameRecoveryTest` 和 `SurfaceDamageTest` 复验这些边界。GTK 还需运行 `GtkFirstMapTest`，确认切页时即使原生字段已能接收文字，也不会在父容器完成首次分配前强制曝光。

## 嵌入式窗口在下一帧前收到按下事件

按[宿主接入说明](../../README.md)先验证画面失效后立即按下、移动、取消和再次按下。使用默认的 MacView 或 GtkView 时应连接真实的绘制回调。WinView 只向可见窗口请求已有的绘制。窗口隐藏或无法安全重入时，保留对旧目标的拦截。

如果隔离的 Win32 测试宿主本来就通过同步 WM_PAINT 交付新帧，可在装配视图时显式提供相同能力。例如当前标签由宿主管理时，可以这样做。

```kotlin
surface.refreshForInput = {
    if (host.current === tab) SendMessageW(host.window, WM_PAINT.toUInt(), 0uL, 0L)
}
```

这要求宿主能在同一 UI 线程内重新取得绘制目标、交付整个有效帧并释放上下文。切换目标或卸载后应撤销回调。不向其他窗口发消息，不复用旧画布，也不填补无法确认的命中。保留一份完全未改的隐藏窗口对照，以区分默认保护与显式同步路径。
