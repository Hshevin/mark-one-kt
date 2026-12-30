# MarkI 协作与升级

## 改动放在哪里

| 场景 | 实现与验证 |
| --- | --- |
| 选择文件夹、绘图、测量文字、分栏、滚动、焦点和系统读屏 | 改 MarkI。公共规则放在 commonMain，平台只连接系统 API。补对应的公共测试或平台测试，并让示例或独立接入检查覆盖公开入口 |
| Git 查询、提交图的排布、差异解析、搜索结果和历史导航 | 改 Git 查看器。把能独立复现的通用能力需求交给 MarkI |
| 可复用的 PDFium 只读打开、页面尺寸和像素输出 | 改独立的 [PDFium 模块](pdfium/README.md)。Core 不链接 PDFium，宿主可传入已有页面 |
| 从不可变快照排除确定无批注的页面 | 维护[独立 C 头文件](include/marki/pdf-annotations.h)，使用[合成文档检查](docs/pdf-annotations.md#验证)对照原引擎 |
| 估算已加载 PDF 页的图片成本 | 维护[独立 C 头文件](include/marki/pdf-image-cost.h)，用[独立消费端](docs/pdf-image-cost.md#验证)核对真实 PDFium 的读取次数和超限处理 |
| PDF 阅读与缓存策略、画布、批注、命令、保存和文档锁 | 改 Rhenium。应用自己核实操作对象和数据生命周期 |
| 一个需求需要同时改框架和应用 | 先商定最小接口和一个能复现的场景。两个仓库分别提交，框架推送后应用再升级 |

应用开发者可用已有版本继续开发，在应用仓库内单独提交接入修改。应用里的依赖目录只用于构建和锁定版本，框架补丁回到本仓库处理。

### 框架内的接口分工

参见[架构决策](docs/architecture/decisions-2026-12-29.md)与[复核记录](docs/architecture/review-2026-12-29.md)。分层改动应同时检查旧消费端、公开签名和可运行的反例，见[架构兼容性验证](docs/architecture/compatibility.md)。

| 维护方 | 职责 |
| --- | --- |
| Core 主线 | 维护 `Canvas`、`Colors`、`Scene`、`Hit`、`Controls`、`Surface`、`Window`、`SplitPane`、语义、输入和原生宿主。保证旧调用方式、`Scene` 子类、配色传递和默认行为兼容。 |
| 工作区与停靠 | 维护 `Workspace`、`Dock`、`WorkspaceStyle`、布局树与快照、标签、跨窗面板、拖动、吸附和参考线。负责尺寸、预览、命中与交互阈值，向面板内容提供现有 `Scene`、局部 `Rect` 和当前宿主。 |
| 设计系统 | 维护 `design` 包的 `Theme`、`Scheme`、排版、间距、图标、动效、通用组件与面板内部自动布局，复用 Core 的绘制、输入和语义。负责 Gallery 及其构建接入、CLI 和检查工具。 |

[编译模块与验证](docs/architecture/modules.md)说明了源码归属、同版模块协议和依赖选择。工作区和设计系统分别依赖 Core。Core 不导入这两个功能包，功能分支不引用对方未合并的代码。旧应用可单独使用 `Colors`。公共主题只在 `design` 包中定义，通过 `Scheme.colors()` 提供原有色板。工作区默认使用 `Scene.colors`。主线在独立的 [integration 包](src/commonMain/kotlin/io/github/hshevin/marki/integration/WorkspaceTheme.kt)中维护可选的 `Theme.workspaceStyle()`。它只映射外观。布局默认固定，应用显式传入 `DockOptions()` 后才能调整结构。接入示例见[工作区说明](docs/workspace.md#可选主题适配)。

各功能在独立工作树中开发，新增源码、测试、示例和文档各用独立路径。改共享入口或公共签名前，向主线说明文件、符号、最小签名、兼容性和验证范围。主线与相关分支确定唯一实现方，共享改动单独提交，由主线复核兼容性。跨窗宿主接口由停靠侧先提出最小方案。根构建脚本和 README 只改必要部分，其他工作可并行推进。

## 固定版本和本机联调

推荐在应用仓库固定 MarkI 的完整 Git 提交。可用 Git 子模块，也可在应用中保存一份只含完整提交号的锁文件，在构建前取到独立的依赖目录。回退时还原应用的依赖提交和与之配套的接入修改。不同应用独立升级。正常构建不跟踪远端分支最新状态。

[消费端示例](checks/consumer/settings.gradle.kts) 使用 Gradle 组合构建，根项目坐标为 `io.github.hshevin:mark-one-kt`。要允许临时使用本机开发版本，可以在应用的 `settings.gradle.kts` 中配置

```kotlin
val source = providers.gradleProperty("markiSource").orNull
includeBuild(source ?: "vendor/mark-one-kt")
```

平时使用固定依赖。联调时传 `-PmarkiSource=/绝对路径/mark-one-kt`，不要将机器路径写进项目。若多个工程同时构建同一份框架，请使用各自的依赖检出目录和项目缓存，避免共享增量构建输出。合入应用前去掉本机覆盖，用已推送的提交再构建一次。仓库是私有的，构建机需要读取权限。

从早期内嵌版本迁移时，移除原有 `:kit` 源码依赖，保留应用自身的目标、图标、打包和系统库链接参数。把框架和几何、颜色类型的导入合并为 `io.github.hshevin.marki.*`。若应用仍在使用自己的同名类型，在应用侧的接口边界显式转换。原生 C 接口的符号前缀已改为 `marki_`。普通窗口只需要 Kotlin 接口。

## 交接清单

1. 应用报告复现方式、系统及缩放、预期效果和当前框架提交。能用短数据或临时文件演示就不提交用户资料。
2. 框架维护者交付仓库地址、完整提交号、改动的接口、迁移示例和实际验证范围。应用开发者先确认该提交已可从远端拉取。
3. 应用在自己的仓库更新锁定提交并验证真实操作。涉及拖动或输入时同时验证取消、失焦或关闭。升级失败时保留上一版依赖，把最小复现发回框架。
4. 只有确认多个应用都需要相同的行为时，才收拢新的业务抽象。独立仓库不改变已有产品的交付与许可安排。

## 验证

跨版本验收按[三端验证指南](docs/validation.md)导出基线和候选提交。使用相同的旧消费端、工具链和探针。改动图像路径时，候选构建加 `--tiles`，同时核对原生步幅、缩放和局部重绘。单次开发检查可按下文只运行相关平台与示例。

构建要求和各平台命令见 [README](README.md#运行示例)。独立消费端不加入主构建的子项目，避免它在编译时意外访问内部接口。可用两种方式检查。下面以 macOS 为例，在 MarkI 根目录使用 JDK 21。

```sh
./gradlew :checkMarkIBoundary :macosArm64Test :macosArm64AssemblyTest :sample:linkDebugExecutableMacosArm64
python3 -B tools/validation/layers.py macosArm64
./gradlew -p checks/consumer linkDebugExecutableMacosArm64
checks/consumer/build/bin/macosArm64/debugExecutable/Consumer.kexe
```

再用独立目录模拟 Maven 仓库，确保消费端可以只依赖产物。命令不会向公共服务器发布。

```sh
./gradlew -Dmaven.repo.local="$PWD/tmp/maven" publishToMavenLocal
./gradlew -p checks/consumer -PmarkiRepo="$PWD/tmp/maven" clean linkDebugExecutableMacosArm64
checks/consumer/build/bin/macosArm64/debugExecutable/Consumer.kexe
```

Linux 与 Windows 的消费端链接任务分别是 `linkDebugExecutableLinuxX64` 和 `linkDebugExecutableMingwX64`。从 Mac 交叉编译 Linux 时，框架和应用两边都传入绝对的 `-PlinuxSysroot`。实际运行会开窗、绘图、自动关闭并检查关闭通知只执行一次。

[GTK 宿主和外部 AT-SPI 客户端](README.md#自管-gtk-3-事件的-c-宿主) 另有独立的 C 编译检查。脚本将 `include` 单独复制到临时目录，分别用 GTK 3 和 AT-SPI 的编译参数生成目标文件。Linux 本机需安装 `pkg-config`、`libgtk-3-dev` 和 `libatspi2.0-dev`。交叉编译时传入包含两套开发头文件的 x86_64 Linux sysroot。选用以下一条命令。

```sh
checks/consumer/check-gtk.sh
checks/consumer/check-gtk.sh /绝对路径/linux-sysroot
```

这项检查无需显示器或 D-Bus。实际窗口和跨进程读屏行为由 Linux 上的 `sample/check-access-linux.sh` 验证。

独立消费端的 [GTK 多区域测试](checks/consumer/src/linuxX64Test/kotlin/consumer/GtkRegionsTest.kt) 使用真实窗口和 ATK 控件引用，覆盖首次查询、位置偏移、复用源、同步关闭侧栏和模态切换。[自管绘图区测试](checks/consumer/src/linuxX64Test/kotlin/consumer/GtkRefreshTest.kt) 在退出导航、翻页后立即按 F6 和 Enter，检查新页面激活、旧动作失效、空闲回调仍在排队，以及重新映射后须先完成首帧。

Linux 本机可运行以下命令。交叉编译时先在 `checks/consumer` 构建 `linkDebugTestLinuxX64`，再将 `build/bin/linuxX64/debugTest/test.kexe` 放入 Linux，以相同环境运行。

```sh
./gradlew -p checks/consumer linkDebugTestLinuxX64
for scale in 1 2; do
    GDK_BACKEND=x11 GDK_SCALE="$scale" NO_AT_BRIDGE=1 G_DEBUG=fatal-criticals \
        xvfb-run -a checks/consumer/build/bin/linuxX64/debugTest/test.kexe
done
```

### 独立窗口的模态字段

构建 [Consumer](checks/consumer) 后运行 `Consumer.kexe --modal-probe` 或 `Consumer.exe --modal-probe`。依次按 J、7、Tab、Enter，再按 J、2、Esc。全程无需鼠标，窗口自动核对两次字段内容、按键归属和下层字段。Linux 可用 `checks/consumer/check-modal-linux.sh` 和 `GDK_SCALE=2 checks/consumer/check-modal-linux.sh` 在私有 Xvfb 中追加 GTK 组字提交与取消，需安装 `xdotool` 和 `xauth`。macOS 的 `MacWindowTest` 还会检查首次输入前的原生选区及系统无障碍焦点。

### 独立窗口的文件接收

先构建对应平台的 [Consumer](checks/consumer)。macOS 用 `checks/consumer/check-files-macos.sh` 创建临时签名的测试应用，分别向首次启动和运行中的实例发送打开请求。Linux 用 `checks/consumer/check-files-linux.sh` 和 `GDK_SCALE=2 checks/consumer/check-files-linux.sh`，两个进程在私有 Xvfb 中拖放，需 GTK 3 开发包、`pkg-config`、`xauth` 和 `xdotool`。这两个脚本都可接收已编译的消费程序路径。Windows 在 `mingwX64Test` 中通过真实窗体消息投递 Unicode 文件列表，检查未启用窗口、长路径、网络共享和列表生存期。

### 绘图、表格与树

按[绘图示例](docs/drawing.md#运行示例)运行独立的 MarkI Lens 并重新加载导出的 PNG。维护数据控件时，用[表格与树](docs/design/data.md)中的命令核对滚动、排序、筛选和单元格编辑。下面以 macOS 为例。独立应用跳到百万行表格末尾，切换原生编辑器，再跳到十万节点树末尾。

```sh
./gradlew -p gallery macosArm64Test
./gradlew -p checks/design linkDebugExecutableMacosArm64
checks/design/build/bin/macosArm64/debugExecutable/MarkIStarter.kexe --data --smoke
./marki check Table --row 100000 --width 340 --height 440 --theme dark --scale 1.25
./marki inspect Tree --row 50550 --width 720 --height 540 --scale 2 --json
python3 -B -m unittest discover -s tools/design
```

在 Linux 上构建 Gallery 后，运行 `gallery/check-data-linux.sh` 和 `GDK_SCALE=2 gallery/check-data-linux.sh`，从外部 AT-SPI 客户端操作表格和树。检查布局计数时，区分读屏预读的邻行和实际绘制的单元格。前后至多各一条邻行，只提供滚动到该行的操作。

### 图块和可选 PDF 渲染

按 [图块示例](docs/tiles.md) 在各平台分别运行 `--check` 与 `--smoke`。该示例不依赖 PDFium。

需要验证 PDF 像素接入时，另行运行[联合检查](checks/pdf-drawing/src/nativeMain/kotlin/verification/Main.kt)。只有该工程同时引用 Core 和独立的 PDFium 组合构建。准备与目标架构匹配的原生库，将 `MARKI_PDFIUM` 设为可信的绝对路径。以 macOS 为例。

```sh
./gradlew -p checks/pdf-drawing linkDebugExecutableMacosArm64
checks/pdf-drawing/build/bin/macosArm64/debugExecutable/PdfDrawing.kexe \
    "$MARKI_PDFIUM" "$PWD/pdfium/src/withPdfiumTest/sample.pdf"
```

Linux 用 `linkDebugExecutableLinuxX64` 和 `linuxX64/debugExecutable/PdfDrawing.kexe`，Windows 用 `linkDebugExecutableMingwX64` 和 `mingwX64/debugExecutable/PdfDrawing.exe`。传入同一份样本。检查在后台直接填充带步幅的子区域，关闭文档和库后用源矩形绘图，释放源图再局部重绘。四种旋转分别启用和关闭批注。验证子区域外的行填充及邻像素保持不变，并与独立渲染结果逐像素比对。

## 来源

初次导入从 Rhenium 的 `6ccc5d0ad922ff8589c03365a204659d54f5b60e` 提取 `desktop/kit` 的 22 次相关提交。筛选历史会改变提交号，提取后的末次提交是 `217c4c6`。同一版本的 `Pt`、`Rect`、`Rgba`、Gradle Wrapper 及许可单独导入。历史中早期提交用于溯源，独立构建从 `b5675f1` 起可用。

随后按路径引入 Git 查看器的通用改动，来源提交包括 `651c5ec`（目录、曲线和等宽绘制）、`395472b`（文字测量）、`f752837`（平台图标与按键）和 `0f47b6d`（AppKit 最后一个窗口退出）。Git 的执行、解析、测试仓库和应用资源均留在原项目。

## 首次拆仓验收

源码提交 `dbcc984` 的调试构建使用 JDK 21、Gradle 8.13 和 Kotlin/Native 2.2.21。公共用例在每个目标上分别计入。所有新增的测试通过。

| 环境 | 框架用例 | 独立消费应用 |
| --- | ---: | --- |
| macOS ARM64，AppKit | 108/108 | 打开、测量、绘制、定时关窗和退出通过 |
| Debian 12 虚拟机，Rosetta 执行 Linux x64，Xvfb | 87/87 | 同上 |
| 同一虚拟机，Wine 11 执行 Windows x64 | 97/99 | 同上 |

两个依赖路径都已链接三端调试程序。组合构建在上述三种环境运行，临时 Maven 目录中的产物另在 Mac 运行。GTK 在 1 倍和 2 倍缩放下通过键鼠输入、独立 ATK 和外部 AT-SPI 检查，包括分栏、横向滚动、路径中带中文和空格的目录选择及取消。读屏测试使用一个连续的客户端会话。另在测试期间反复连接外部客户端时，系统 ATK 桥接库曾发出状态集告警，仅含 GTK 的对照程序也能复现。

Wine 的临时字体只放在隔离测试环境。两条未通过的原有测试分别涉及系统 UI Automation 客户端的 `GetCurrentPatternAs(Invoke)` 返回未实现，以及原生多行输入框名称读成正文。UI Automation 提供程序的直接调用、方向查询和范围调整已通过。保留原始断言，仍需在 Windows 实机复验。实际读屏软件、Wayland、真实输入法和多显示器未在本轮验收。
