# 文字测量与换行缓存

使用 [设计系统](README.md) 的 `DesignSystem.content` 或 `UiState.paint` 即可。和滚动位置一样，每个区域保留自己的 `UiState`，移除时调用 `clear()`。带宿主的区域在同一 `Surface.describe` 内绘制。独立窗口已处理这一步。无需全局开关或应用提供字体版本。

## 斜体与粗斜体

```kotlin
text("author", "Émile", theme.type.body.copy(italic = true))
text("title", "Présentation", theme.type.title.copy(weight = Weight.BOLD, italic = true))
```

自绘时同时给测量与绘制传入相同的粗细、字号和 `italic`。

```kotlin
val width = scene.labelWidth("MarkI", 16.0, strong = true, italic = true)
scene.label("MarkI", bounds, 16.0, strong = true, italic = true)
```

`fixed` 与 `fixedWidth` 也可指定 `strong`、`italic`。旧调用保持正体。自管 Canvas 可实现新增重载，默认复用旧接口的字形和测量。平台字体和后备字体决定每个字符是否具有独立斜体字形。样例见 `./marki preview Text`。

## 字宽复用

[标题和正文](../../src/commonMain/kotlin/io/github/hshevin/marki/design/Text.kt)、按钮、菜单按钮和开关在布局时按系统字宽向上取整。同一内容、字号、粗细和倾斜样式可以共用这个宽度。正文换行还要求可用逻辑宽度精确相等，保留最近两种计算结果，覆盖有无滚动条的两次排版。字体颜色不影响宽度，行高仍用本次样式。截断仍将原文和本次矩形交给系统画布，读屏名称、空白处理、换行规则和无法测量时的原有估算都保持不变。

## 多行输入

[多行输入框](components/TextArea.md)使用持久的 `TextField(multiline = true)`，也支持只读字段。失焦时按编辑区宽度从开头逐行测量，只探查当前行附近的断点。长代码标识符可以在字符之间折行，空行和末尾换行各占一行。最后一行的省略号表示还有内容。字段原文和测量片段都不进入正文缓存，下一次绘制直接使用当前文字、宽度和字体。

编辑时由系统负责折行、选择和滚动。制表位、字体回退和滚动条占用的宽度随平台变化，断行位置可能稍有不同。编辑器打开时会滚动到插入点，结束编辑后重新显示开头。

## 范围与释放

- [每个区域](../../src/commonMain/kotlin/io/github/hshevin/marki/design/TextMeasurements.kt)最多 512 项，分成 128 组。每组最多检查 4 项，比较完整字符串和字形样式，优先淘汰组内最久未用的一项。哈希冲突不能替代相等比较。
- 单项最多 256 个 UTF-16 单元。更长的输入整段直测，包括换行搜索中的短片段。每项只弱引用文本，换行只存结束位置。每个区域的两组断点合计不超过 262,144 个整数，最多占 1 MiB，另有表和对象开销。回收临时字符串后允许重新测量。
- 输入框、搜索框、编辑器、密码掩码和布局检查器直接走原有路径。单字符输入也不会进入此缓存。业务代码仍应避免把口令放进标签、校验信息或读屏名称。
- 只在本次绘制作用域内借用画布。嵌套区域退出后恢复外层，切换到不同图层画布时直测。未知自定义画布、宿主不匹配、字体版本不可用或无效缩放时放弃复用。区域清空、零面积、宿主关闭、测量失败或本次绘制抛错会丢弃旧结果。
- [内部测量环境](../../src/commonMain/kotlin/io/github/hshevin/marki/TextMeasurementCanvas.kt)和线程、`Scene.density` 一起参与比较。只有同一区域的两个非空环境相等时才可跨帧使用。控件自身状态、约束和样式仍需单独判断。不要跨线程并发使用界面状态。

| 平台 | 判断测量环境的依据 |
| --- | --- |
| [AppKit](../../src/macosArm64Main/kotlin/io/github/hshevin/marki/MacTextMeasurement.kt) | 系统字体集、Core Text 注册变化和地区通知更新版本。预布局和绘制复用相同系统字体。每个线程按比例或等宽、粗细和倾斜样式分别保留至多 8 个字号，版本改变后重新获取。 |
| [GTK](../../src/nativeInterop/cinterop/gtkTextMeasurement.h) | 独立窗口从实际画布[创建 Pango 上下文](https://docs.gtk.org/PangoCairo/func.create_context.html)，供下一次输入预布局使用。检查窗口比例、语言、字体映射和上下文序列号，失效时使用控件的独立测量环境。实绘还比较分辨率、设备比例、Cairo 线性变换及合并的字体选项。只保留一个上下文，不保留画布或已排版的文字。 |
| [DirectWrite](../../src/nativeInterop/cinterop/win32.cpp) | 比较系统字体集合、实际排版使用的地区和字体设置变更版本。每线程只保留一份可比较的系统字体集合引用，不持有渲染目标、窗口或文本布局。 |

## 复验

在仓库根目录使用 JDK 21。其他平台将测试任务换为 `linuxX64Test` 或 `mingwX64Test`。交叉链接后也可在目标环境单独运行测试程序，传入 `--ktest_filter='*TextMeasure*'`。

```sh
./gradlew --no-build-cache --max-workers=2 --project-cache-dir "$PWD/tmp/gradle-text" macosArm64Test --tests '*TextMeasure*'
./marki preview SettingsPanel --smoke
./marki check --json
```

[公共用例](../../src/commonTest/kotlin/io/github/hshevin/marki/design/TextMeasurementsTest.kt)覆盖相同哈希但实际宽度不同的字符串、容量和长度边界、分数宽度、短字段和异常恢复。[生命周期用例](../../src/nativeTest/kotlin/io/github/hshevin/marki/design/TextMeasurementLifetimeTest.kt)强制回收并检查临时文字、场景、画布和字段，再在独立线程上核对相同字体标识不会带来旧字宽。

[原生用例](../../src/nativeTest/kotlin/io/github/hshevin/marki/design/NativeTextMeasurementsTest.kt)在系统离屏画布上统计测量调用。对照组隐藏字体标识以强制直测，实验组透传原生标识。两组都关闭动画，并省去会额外测宽的布局检查器。12 个文档各声明一个标题、一个单行状态、一个按钮和一个开关。每帧 48 次查找，共 16 种文本与字形样式。冷帧测量 16 次，命中 32/48（66.7%）。原样重绘测量 0 次，命中 48/48（100%）。改一个标题后测量 1 次，命中 47/48（97.9%）。

另一个用例混合小数字号、粗体、组合字符、中日韩文字、Emoji、自动换行和尾部省略。下表记录一次三端验证的 `Canvas.labelWidth` 调用数。每格依次为直测、冷帧、热帧。冷帧和热帧的绘制文字、逻辑矩形及 RGBA 均与同机直测逐项相同。

| 逻辑宽度与缩放 | macOS ARM64 | Debian 12 x64 | Wine 11 x64 |
| --- | ---: | ---: | ---: |
| 164，1 倍 | 49 / 45 / 0 | 100 / 94 / 0 | 48 / 44 / 0 |
| 216，1.25 倍 | 41 / 37 / 0 | 49 / 45 / 0 | 44 / 40 / 0 |
| 360，2 倍 | 33 / 29 / 0 | 36 / 32 / 0 | 34 / 30 / 0 |

混合用例的换行搜索会额外直测若干片段。断点命中后可省去整段搜索，因此表中调用数不能直接换算为查找命中率。安装的字体和回退规则会影响换行及调用数。这里统计设计层显式请求的测量，系统画字时仍需排版和栅格化。Wine 结果只代表该兼容环境。
