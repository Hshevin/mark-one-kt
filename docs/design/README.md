# MarkI 设计系统

已有平台控件时，参见[原生子视图](../native-views.md)中的三端输入框、焦点和降级规则。

要组合多个可编辑对象、确认弹窗和主从页面，可直接从[弹窗、表单与导航](composition.md)的联系人示例开始。

希望数据变化自动触发更新时，参见[可观察状态](state.md)。用[局部更新](components/Region.md)让同一页内的区域分别复用声明与布局。查看[文字测量](text-measurement.md)了解字体或缩放变化时的处理。

要自己决定子项占用的宽度和位置，参见[自定义布局与控件](extensions.md)。可重复使用的控件需要自己的展开状态或临时输入时，参见[局部状态](local-state.md)。

在同一页固定标题、分别滚动目录和正文，或让键盘焦点跨行、跨页移动，参见[页内滚动与集合键盘导航](collection-navigation.md)。

要为整组内容加进出场、手动控制进度或改变排版，参见[动效与减少动态效果](motion.md)。

从[组件索引](components/README.md)选控件，用[界面配方](recipes.md)组合。需要自己绘制图形时仍可直接使用 [Scene](../../src/commonMain/kotlin/io/github/hshevin/marki/Scene.kt)。窗口、输入、滚动、键盘、系统读屏和取消由原有 MarkI 负责。设计包与旧 API 使用同一个框架依赖。

需要固定侧栏或可停靠面板时，参见[工作区的可选主题适配](../workspace.md#可选主题适配)。布局默认固定，只有应用显式传入 `DockOptions()` 才允许用户调整面板结构。

需要多列、树形目录或大数据浏览时，参见[表格与树](data.md)。文档包含原生单元格编辑、滚动与读屏操作、百万行消费端和可重跑的可视区计数。

需要复用带输入框的组件时，先看[局部标识与稳定键](identity.md)。用局部名称描述子控件，用业务键标识重复出现的对象。

需要输入 HEX、精确设置 RGBA 或在宿主自己的画布上编辑颜色时，参见[颜色选择器](color-picker.md)。

## 先跑一个页面

使用 [MarkI 平台工具链](../../README.md#运行示例) 和 JDK 21。开发命令另需 Python 3.9 或更新版本，无第三方 Python 依赖。以下命令在仓库根目录执行。macOS 和 Linux 用 `./marki`，Windows PowerShell 用 `.\marki.cmd`。首次预览会通过 Gradle Wrapper 编译本机目标。

```sh
./marki components
./marki docs Button
./marki preview
./marki preview SettingsPanel
./marki preview Table
./marki preview Tree --row 101100
```

`preview` 打开可交互的应用，关窗后返回。Gallery 左侧目录可滚动，窄窗改用「目录」菜单。在「主题编辑器」输入品牌色、切换密度和圆角或开启「减少动态效果」。无效颜色会保留上一个可用值。点击「复制 Kotlin」可取走主题代码。窗口跟随系统或强制深浅色由 `window.appearance` 单独设置。

## 在自己的窗口中使用

按[应用接入说明](../../README.md#在另一个应用里使用)固定框架提交。下面的 `main` 可放进应用的 `commonMain`。输入字段在窗口工厂创建一次。重绘前的输入布局也会执行声明块，业务操作放入回调。

```kotlin
import io.github.hshevin.marki.*
import io.github.hshevin.marki.design.*

fun main() {
    val design = DesignSystem()
    runWindow(design.options("org.example.files", "文件")) { window ->
        val query = TextField("query", "搜索文件")
        var refreshes = 0
        design.content(window) {
            toolbar {
                iconButton("back", Icon.BACK, "返回") { window.requestClose() }
                title("folder", "工作文件")
                spacer()
                searchField(query)
                button("reload", "刷新", ButtonStyle.PRIMARY) { refreshes++ }
            }
            column("content", padding = Space.LG) {
                text("info", "已刷新 $refreshes 次", tone = Tone.MUTED)
            }
        }
    }
}
```

有同样结构的[独立工程](../../checks/design/src/commonMain/kotlin/starter/Main.kt)还演示了设置页。它通过组合构建只依赖公开产物。可交互运行，也可以加 `--smoke` 自动验证文字测量、语义、原生编辑、换色和关闭。

| 主机 | 构建 | 运行 |
| --- | --- | --- |
| macOS ARM64 | `./gradlew -p checks/design linkDebugExecutableMacosArm64` | `checks/design/build/bin/macosArm64/debugExecutable/MarkIStarter.kexe --smoke` |
| Linux x64 | `./gradlew -p checks/design linkDebugExecutableLinuxX64` | `checks/design/build/bin/linuxX64/debugExecutable/MarkIStarter.kexe --smoke` |
| Windows x64 | `.\gradlew.bat -p checks/design linkDebugExecutableMingwX64` | `.\checks\design\build\bin\mingwX64\debugExecutable\MarkIStarter.exe --smoke` |

独立消费端另有 `--data` 模式，可在百万行表格与十万节点树之间切换。用 `--data --smoke` 自动跳转至末行、打开原生编辑器、切换到树并输出每帧取值和绘制计数。

## 预览自己的声明

复制[单文件模板](../../gallery/src/preview/Preview.kt)，保留 `package preview` 和 `fun preview(): Ui.() -> Unit`。工厂创建跨帧状态，返回的声明块可直接移入 `design.content(window)`。只将自己信任的 Kotlin 源码传给 `--recipe`，该选项会编译和执行指定文件。仅检查源码样式用 `--source-only`。

```sh
mkdir -p tmp
cp gallery/src/preview/Preview.kt tmp/MyScreen.kt
./marki preview --recipe tmp/MyScreen.kt
./marki screenshot --recipe tmp/MyScreen.kt --width 360 --height 480 --theme dark --output tmp/screen.png
./marki inspect --recipe tmp/MyScreen.kt --tree
./marki check --recipe tmp/MyScreen.kt --json
```

先用报告中的 `location` 和 `id` 找声明，查看 `bounds`、`advance`、`actions` 和 `name`。优先放宽固定尺寸、拆行、补全名称或改用语义色。只有明确允许省略的内容才用 `Overflow.ELLIPSIS`。用相同宽度、缩放和状态重跑失败场景，再跑完整矩阵。

## 开发命令

| 命令 | 行为 |
| --- | --- |
| `./marki components --json` | 直接从 Kotlin 声明读取组件、参数类型、默认值、提示及独立用例 |
| `./marki docs Toolbar` | 查看当前签名和可编译用例。目录与文档不需要启动 Gradle |
| `./marki preview ThemeEditor` | 打开原生窗口。加 `--smoke` 自动关闭，加 `--output tmp/example.png` 则仅离屏绘制 |
| `./marki screenshot --theme dark` | 生成 `build/marki/Gallery.png`。可传组件名和 `--output` |
| `./marki inspect Button --tree` | 查看按父子关系缩进的布局与语义。加 `--json` 输出矩形、字形宽度、真实配色与对比度、动作和命中信息 |
| `./marki check` | 比对生成文档和编译后的目录，编译消费端用例，检查设计声明并在本机绘制全部示例 |
| `./marki check Toolbar --width 320 --height 480 --state long` | 只绘制指定示例，用显式配置复现问题 |
| `./marki check --source-only --source path/to/ui` | 扫描指定 Kotlin 文件或目录，不运行它们。可重复传 `--source` |
| `./marki check --snapshot tmp/frame.json` | 复查已导出的 `inspect --json` 数据，适合异机产物 |
| `./marki generate` 和 `./marki check --docs-only` | 更新或只检查生成的组件参考。手写指南不会被覆盖 |

可交互预览接受 `--theme system|light|dark`。离屏命令默认浅色，固定用 `light` 或 `dark`。宽高为逻辑尺寸，默认 1080 × 760。离屏 `--scale` 支持 0.5 到 4 倍，物理像素数限制为 3200 万。真实窗口使用显示器缩放。还有 `--density compact|comfortable`、`--accent '#16745B'` 和 `--reduced-motion`。

```sh
./marki screenshot Toolbar --width 320 --height 360 --scale 1.25 --state long
./marki screenshot Button --state pressed --target save --output tmp/down.png
./marki inspect MenuButton --state menu --json > tmp/frame.json
./marki check --snapshot tmp/frame.json
```

`normal` 与 `long` 选择示例数据。交互快照支持 `hover`、`pressed`、`focus` 和 `menu`，用 `--target` 指向可见的可操作 ID，默认取示例区首个合适的控件。离屏绘制通过临时 Surface 和平台画布运行，不访问用户桌面，不创建系统编辑器。相同环境下可重复生成，但系统字体、字形回退和像素栅格在不同主机之间会有差异。

## 如何判断检查结果

- 退出码 0 表示通过，1 表示发现问题，2 表示参数、构建或运行失败。加 `--json` 后，检查返回 `ok`、`frames` 和 `issues`。运行错误返回 `ok=false` 和 `error`。
- 默认矩阵覆盖每个示例的 1080 × 760 浅色舒适 1 倍、360 × 640 深色舒适 1.25 倍和 720 × 560 浅色紧凑 2 倍，另测长标题、悬停、按压、焦点、菜单、主动裁剪和窄窗末行。显式参数覆盖对应维度。指定单个内置页面只运行一次。单文件用例默认检查三组尺寸。
- 检查比较实际的文字宽度、行高、容器尺寸、同级重叠、可见操作区域和读屏名称。普通文字对比度下限为 4.5，大字为 3，禁用态单独保留在记录中。按缩放取整后不足一像素的命中区会报告。菜单打开时只检查上层交互。虚拟列表、表格和树的局部裁剪、相邻隐藏行、声明的省略和自绘像素允许越过内容边界。自绘区域的外框和注册动作仍受检查。
- 源码规则识别常见的颜色、字号、间距和边框字面量，跳过注释、字符串和 `custom` 绘制体。它不做跨文件类型推断。自绘的颜色语义、任意变换、真实输入法或读屏软件实际播报仍需人工或平台测试。
- 已知坏例 `./marki check Broken` 必须返回 1，正常对照 `./marki check Intentional` 返回 0。`./marki check Subpixel --scale 1` 命中区过小，改为 `--scale 2` 可见。可以直接截图这些场景核对。

## 维护与验证

参考[协作说明](../../CONTRIBUTING.md)。Gallery 是独立构建。正常应用只需要 MarkI 依赖，不会编译 Gallery、WIC 截图器、检查器、文档生成器或 Python 命令。直接构建 Gallery 用 `./gradlew -p gallery linkDebugExecutableMacosArm64`，其他目标替换任务后缀。交叉构建 Linux 时传 `-PlinuxSysroot=/绝对路径`。在本机执行适用的检查。

```sh
./gradlew :checkMarkIBoundary :macosArm64Test :sample:linkDebugExecutableMacosArm64
./gradlew -p gallery macosArm64Test
python3 -B -m unittest discover -s tools/design -v
./marki check --json
```

Linux 的外部读屏验证还需要 C 编译器、pkg-config、libatspi2.0-dev、at-spi2-core、dbus-x11、xvfb、xauth、xdotool 和可显示中文的系统字体。先构建 `./gradlew -p gallery linkDebugExecutableLinuxX64`，再运行 `gallery/check-access-linux.sh` 和 `GDK_SCALE=2 gallery/check-access-linux.sh`。脚本使用私有 X 服务器和 D-Bus。
