# 自定义布局与控件

先用已有组件组合。要改变子控件的测量或排列，可以实现 [LayoutPolicy](../../src/commonMain/kotlin/io/github/hshevin/marki/design/LayoutPolicy.kt)。按钮、原生字段、列表等继续负责自己的绘制和交互。只绘制一幅固定尺寸的图时，用 [custom](components/Custom.md)。

## 按可用宽度排版

以下容器把一组子项居中排列。标题和按钮都参与测量，每项只占一行布局空间，标题内部仍可换行。宽度、位置和高度均为逻辑单位。

```kotlin
val centered = LayoutPolicy { measure ->
    val offsets = DoubleArray(measure.count)
    var top = 0.0
    for (i in measure.indices) {
        offsets[i] = top
        val w = minOf(measure.width, measure.preferredWidth(i))
        top += measure.measure(i, w)
    }
    LayoutResult(top) {
        for (i in indices) place(i, (width - childWidth(i)) / 2, offsets[i])
    }
}
layout("actions", centered) {
    title("heading", "准备导出报告")
    button("export", "导出") { exportReport() }
}
```

1. `intrinsic` 返回首选宽度和最小宽度。默认取各自最宽的子项。需要横向并排的容器可以重写此方法。`size(i)` 包含用户指定的固定值、上下界和权重。
2. `measure` 接收本轮可用宽度。按声明顺序从零编号，给每个直接子项分配一个介于零和可用宽度之间的有限值，调用一次 `measure(i, w)`。返回值是子项在这个宽度下的高度。调用后可以读取 `minimumHeight(i)`。`LayoutResult` 返回整组的首选和最小高度。默认两者相等。
3. `LayoutResult` 的末尾函数在父项分配最终高度后执行。用 `place(i, x, y)` 逐项放置，原点是容器左上角。第四个参数可以调整子项高度。放置顺序不改变绘制顺序或 Tab 顺序。框外的绘制、命中和读屏范围受容器裁剪。
4. 页面出现滚动条时可能用较小的宽度重测。输入预布局和区域复用也会改变调用次数。测量和放置都应无副作用。每次进入一个回调只使用它自己的作用域。保存数组或数字即可，跨回调访问子项、从子项重入父项、遗漏或重复放置都会使本次布局失败。

用 `./marki preview Layout` 打开[响应式双栏样例](../../gallery/src/commonMain/kotlin/gallery/Policies.kt)，调窄至 480 个逻辑单位以下检查堆叠。只需一个子项时，可直接复制[最小消费端用例](components/Layout.md)。
