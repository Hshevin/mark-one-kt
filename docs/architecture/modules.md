# MarkI 的编译模块

现有应用继续使用 `io.github.hshevin:mark-one-kt:0.1.0-SNAPSHOT` 和 `includeBuild`。Kotlin 包名、`include/marki/gtk-host.h`、`include/marki/gtk-documents.h` 及三个原生目标保持不变。根项目发布兼容坐标，通过 Gradle 的 `api` 依赖把同一版功能库交给调用方。组合构建需要同一提交的 `modules`、`src`、`include`、`gradle` 和根构建文件，建议直接使用整个 Git 提交。

## 选择依赖

**应用推荐统一依赖 `io.github.hshevin:mark-one-kt`。** 固定完整 Git 提交，组合构建始终指向同一份源码。下表列出维护和独立验证用的模块，不建议给应用中的不同功能单独升级版本。

| 构件 | 直接依赖 | 职责 |
| --- | --- | --- |
| [marki-core](../../modules/core/build.gradle.kts) | 系统绑定和 Kotlin 标准库 | 画布、原生控件、输入、读屏、窗口、剪贴板和宿主生命周期 |
| [marki-design](../../modules/design/build.gradle.kts) | Core | 主题、控件、布局、动效、状态与组件扩展 |
| [marki-workspace](../../modules/workspace/build.gradle.kts) | Core | 固定工作区、按需停靠、吸附及面板跨窗 |
| [marki-documents](../../modules/documents/build.gradle.kts) | Core | 文档窗口组、标签归属和原生文档窗口适配 |
| [marki-integration](../../modules/integration/build.gradle.kts) | Design、Workspace | 显式使用 `Theme.workspaceStyle()` 时的外观映射 |

`Workspace` 默认保持固定结构。引入工作区或主题映射不会自动开启 `DockOptions`。PDFium、WebView 和 [Scene3D](../../scene3d/README.md) 各自维护独立构建，只有应用显式引入才会参与编译和链接。默认构建不下载 WebView2 SDK。

可选构件 `mark-one-kt-scene3d` 只依赖 Core 公开 API。它使用 Metal、D3D11 或 EGL/OpenGL 离屏渲染，返回可交给 `Scene.image` 的图像。模型解析、手势和静帧复用由应用负责。

每个模块都编译为独立的 Kotlin/Native 库。为了保留包名和文档入口，共用 `src/<目标>Main/kotlin/io/github/hshevin/marki` 目录。`design`、`workspace`、`documents`、`integration` 子目录分别交给对应项目。Core 只包含包根、`drawing` 和 `spi` 下直接放置的 Kotlin 文件。增加目录时先在对应模块声明归属。工作区、文档窗口和 Core 仍可在同一 Kotlin 包下声明类型。编译器按模块区分 `internal`。检查任务核对生产源码的归属，重复或遗漏都会失败。

## 发布版本

发布的 Gradle Module Metadata 对其他 MarkI 库声明相同版本的严格约束。约束不引入额外模块。应用的传递依赖要求互不兼容的版本时，Gradle 会在解析依赖时拒绝组合。保留 `.module` 文件和常规的 Maven 元数据解析方式。直接拼装 KLIB、只读取 POM、强制替换版本或把同一版本号的不同快照放进同一缓存，都可能绕过约束。每份快照使用隔离的仓库，正式发布使用唯一版本。

```sh
./gradlew -Dmaven.repo.local="$PWD/tmp/maven" :publishToMavenLocal
python3 -B tools/validation/layers.py macosArm64 --repository "$PWD/tmp/maven"
```

## 模块之间传递什么

- 设计层的 `ControlLayout` 保存声明顺序和滚动位置。Core 的 `ControlTable` 按需关联当前登记的动作和字段，`SurfaceTraversal` 负责键盘遍历，`SurfaceAccess` 负责读屏请求和通知。
- `Scene` 保留应用自绘入口，命中、描述和模态撤销交给 `ControlRegistry`。设计层控件用不同的作用域登记交互和绘图。
- [RegionBinding](../../src/commonMain/kotlin/io/github/hshevin/marki/spi/RegionBinding.kt) 在 Core 内部完成输入登记和异常撤销。控件层接收挂载身份和有效性，不能编辑表面的命中表。聚焦、重绘和版本判断继续由同一个 `Surface` 维护。
- [绘制作用域](../../src/commonMain/kotlin/io/github/hshevin/marki/spi/PaintGroup.kt) 负责裁剪、变换、离屏上限与回收。可保留已经完成的图像。测量和绘制复用只保存身份及范围。可变画布、原生句柄、登记表和本帧布局节点留在所属层。
- [窗口操作](../../src/commonMain/kotlin/io/github/hshevin/marki/spi/WindowContent.kt) 每次重新检查窗口是否存在。跨屏计算使用不可变几何，字段观察仅覆盖本次绘制的面板。
- 标有 `@FrameworkApi` 的符号只供同版模块配合，使用它们需要显式选择，跨版本可调整。应用扩展使用 [Control、LayoutPolicy 和公开的输入协议](../../checks/extensions/README.md)。不向消费端传递框架的内部编译选项。

## 编译和回归

下例在仓库根目录执行。其他目标替换 `MacosArm64` 为 `LinuxX64` 或 `MingwX64`，脚本参数分别用 `linuxX64` 和 `mingwX64`。交叉编译 Linux 时传 `-PlinuxSysroot=/绝对路径`。只有对应平台能够直接运行目标程序。

```sh
./gradlew :checkMarkIBoundary :linkDebugTestMacosArm64
python3 -B tools/validation/layers.py macosArm64
./gradlew :macosArm64Test --tests '*design.LocalStateTest*' :macosArm64AssemblyTest
./gradlew -p checks/extensions macosArm64Test
```

[编译探针](../../tools/validation/layers.py) 核对实际 KLIB 的目标、版本与依赖，先确认正常调用可编译，再逐项检查相反依赖、同包越层引用、未声明的内部协议和访问内部对象确实在预期位置被拒绝。可用 `--konanc` 指定对应版本的编译器。工具链失败不算验证成功。

- `build/bin/<目标>/debugTest/test` 是原有白盒套件。它使用实际 Core 主库，在标准测试编译范围内加入功能源码，能检查跨层的内部状态。该配置不参与任何生产库的发布。
- `build/bin/<目标>/assemblyTest/test` 运行[组装测试](../../modules/distribution/src/commonTest/kotlin/AssemblyTest.kt)。它只依赖实际分层构件，测试工作区和控件协作、旧动作撤销、跨窗文档归属和关闭否决。它还直接对照两个区域以相反顺序绘制菜单时的像素、命中和读屏，注入重复 ID，核对失败时撤销旧动作及重试后的交互。以上两个程序在 macOS 和 Linux 的后缀为 `.kexe`，Windows 为 `.exe`。
- [独立消费端](../../checks/consumer)、[扩展控件](../../checks/extensions)、Gallery、样例及性能对照都从独立编译的库链接。按[协作指南](../../CONTRIBUTING.md#验证)再次从隔离的 Maven 目录构建旧应用，确保发布的依赖和原生绑定完整。`:publishToMavenLocal` 同时发布各功能库和兼容坐标。
- [三端验证](../validation.md)对旧单库和新分层构件分别导出源码，汇总全部库的公开契约。对新构建单独校验并运行组装测试，保留旧基线的结果格式。
