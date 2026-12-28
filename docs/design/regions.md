# 复用独立声明区域

当一页里有几组各自更新的控件时，可以把它们分别放进 `region`。例如，增加份数时，“逐份打印”这组控件仍会绘制、登记命中和提供读屏操作，但可以跳过声明、测量和排版。

[完整单文件示例](../../checks/design/src/commonMain/kotlin/preview/RegionRecipe.kt) 也在独立消费工程中编译。

```sh
./marki preview --recipe checks/design/src/commonMain/kotlin/preview/RegionRecipe.kt
./marki inspect --recipe checks/design/src/commonMain/kotlin/preview/RegionRecipe.kt --tree
./marki check --recipe checks/design/src/commonMain/kotlin/preview/RegionRecipe.kt --json
```

## 把读操作放在对应的区域

在窗口工厂里创建状态和需要复用的动作。已有的 `DesignSystem.content` 与 `UiState.paint` 都能直接使用区域。

```kotlin
val copies = stateOf(1)
val collate = stateOf(true)
val reset: () -> Unit = { copies.value = 1 }

design.content(window) {
    column("print", padding = Space.MD) {
        region("quantity", inputs = copies to reset) {
            text("count", "共 ${copies.value} 份")
            row("actions") {
                button("add", "增加三份") { repeat(3) { copies.value++ } }
                button("reset", "重置", enabled = copies.value > 1, action = reset)
            }
        }
        region("order", inputs = collate, size = Size(height = theme.sizes.row)) {
            switch("collate", "逐份打印", collate.value) { collate.value = it }
        }
    }
}
```

一个 `region` 是纵向排列、横向伸展、默认没有间距和内边距的容器。绘制、命中和语义受容器裁剪。通常使用自然高度。固定高度要为长文本、窄窗换行和大字号预留足够空间。

## 选择稳定身份和输入

- `id` 和外层的 [idScope 或 keyed](identity.md) 路径标识区域。区域会自动给子控件增加一层局部路径。示例中的重置按钮可通过 `UiIds.Root.scope("quantity")["reset"]` 查询。在重复内容外层用业务键，移动时控件仍属于原来的对象。
- `inputs` 必填。把所有可能更换的普通参数、动作、编辑器和状态对象放入不可变值，框架按 `==` 比较。没有会变化的外部输入可传 `Unit`。用 `Pair`、`Triple` 或数据类组合多个值。原地修改同一个列表或对象无法检测变化。
- 在区域内使用 `value`、`by` 或 `observe` 都会记录实际读取的状态。同一个状态对象无需再传它的当前值。假如先在外层取出 `val title = name.value`，内层只收到普通字符串，就应当用 `region("card", inputs = title)`。嵌套区域也遵循这条规则。
- 普通变量改变后仍须请求刷新，并更新相应的 `inputs`。仅调用 `window.invalidate()` 不会强制重建输入未变的区域。动作目标可变时还要传 `subject` 并在事件里重新核对目标。不要在输入或回调中保存 `Ui`、`Scene` 或借用的画布。
- 区域外的声明每遍照常执行。原有 `observe`、`idScope` 和 `keyed` 的行为不变。逐帧采样的动效、弹窗计划和需要实时校验编辑器的表单会重新声明。自绘、列表行提供器等绘制阶段读取的值继续按实际执行情况订阅。

## 更新、排版和清理

同一事件内的多次赋值在下一遍声明时读取最终值。多个区域读取同一个状态时，每个 `UiState` 只订阅一次。嵌套子区域变更时会重新执行通向它的外层声明，其他分支可继续复用。事件中的读取不订阅，声明和绘制中仍然禁止赋值。

稳定的排版结果要求字体测量环境、缩放和主题一致。无法确认测量环境时重新测量。可用宽度变化会重新计算行高，移动时按新位置安排控件。声明、初次测量、全宽试排和为滚动条留出宽度后的排版分别记录依赖。滚动条消失后，只在较窄宽度下读取的状态会解除订阅。输入预布局也会使用最新状态并重建操作。

沿纵向排列并横向伸展的布局中，能安全裁剪且高度固定的区域可以提供局部刷新提示。位置或范围变化、整页主题变化等情况可以扩大为全量刷新。预布局不会覆盖上一次实绘的几何基准。宿主可以始终整页重绘。

一次成功的 `paint` 会替换旧的读集合、声明和动作。移除区域、以空尺寸绘制、调用 `UiState.clear()` 或关闭宿主都会释放对应的订阅。出错时保留上次成功的依赖和输入绑定，受影响的排版在重试时重新计算。无宿主的预览可以在下一次显式绘制时识别状态变化，不会订阅或自行请求重绘。

## 验证

在 macOS ARM64 上运行以下命令。其他目标可替换 Gradle 任务后缀。

```sh
./gradlew :macosArm64Test --tests '*design.Region*'
```

[区域测试](../../src/commonTest/kotlin/io/github/hshevin/marki/design/RegionTest.kt) 使用真实的点击和输入预布局。测试节点分别计数声明、测量、按宽度计算高度，以及 `arrange` 交付的新矩形。每次绘制单独计数。

- 一次点击连续增加 50 份。经过输入预布局和正式绘制，计数区域的四项计数各增加 1，另一个区域各增加 0。读屏仍能激活另一个区域的按钮。
- 将 128 个区域全部放在可见范围，给其中两个区域读取的同一个状态连续赋值 100 次。只有这两个区域的四项计数各增加 1。全部区域仍有绘制记录和命中目标。

另有[原生像素和语义对照](../../src/commonTest/kotlin/io/github/hshevin/marki/design/RegionRasterTest.kt)、[失败后的动作检查](../../src/commonTest/kotlin/io/github/hshevin/marki/design/RegionRollbackTest.kt)和[弱引用回收检查](../../src/nativeTest/kotlin/io/github/hshevin/marki/design/RegionLifetimeTest.kt)。
