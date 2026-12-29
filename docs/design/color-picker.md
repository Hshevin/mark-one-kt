# 颜色选择器

应用决定何时开关面板、怎样保存常用色、是否让当前对象跟随预览。控件只绘制和处理输入，不访问剪贴板，不创建窗口，不处理宿主失焦或退出。

## 设计系统

在窗口工厂或应用模型中创建一份状态，跨帧复用。在声明块里调用 `colorPicker("ink", picker)`。

```kotlin
val picker = ColorPickerState(
    initial = Rgba(32, 93, 198, 192),
    onPreview = { color -> previewInk(color) },
    onCancel = { closePalette() },
    onConfirm = { color -> applyInk(color) },
)
```

- `value` 是已确认颜色，`draft` 是最近一次有效预览。使用 `preview(color)` 接入应用自己的色板。切换对象前先结束旧输入和指针捕获，再调用 `reset(color)` 废弃旧交互。重置不会触发回调。
- R、G、B、A 各用 0 到 255 的十进制整数，A 等于 0 时完全透明。HEX 允许可选的 `#`。六位 `RRGGBB` 保留当前 A，八位按 MarkI `Rgba.fromHex` 的顺序 `AARRGGBB`。例如 `#80123456` 是半透明的 `Rgba(18, 52, 86, 128)`。
- `edit(input, text)` 接收编辑器确认后的整行，返回该字段是否合法。`invalid(input)` 和 `valid` 分别报告字段和整组状态。无效字段保持可编辑。`confirm()` 在有错误时返回 `false`，不会调用保存。`cancel()` 清空输入错误，颜色变化时先把原值交还预览，再调用取消回调。
- 拖动滑杆只预览，松开保留草稿。取消指针捕获只撤销这一次拖动。原生编辑器输入时 Esc 还原整份草稿，Enter 请求确认。Tab 切换字段，F6 可进入窗口的控件导航。读屏可按名称调节通道，或编辑数值。
- 推荐给面板 356 × 344 逻辑单位，窄窗可缩到 212 宽。控件在自身矩形内裁剪，最大绘制宽度 480。使用 `region` 时请将可能替换的选择器对象或业务键加入 `inputs`。

## 借用画布

[独立编译示例](../../checks/design/src/commonMain/kotlin/starter/EmbeddedPicker.kt) 只使用公共接口，不启动 `runWindow`。每个面板持有一份 `Controls` 和 `ColorPickerState`。在 UI 线程把本帧借用的 `Canvas` 交给 `controls.scene`，用 `controls.describe(scene, bounds)` 包住下列绘制。

```kotlin
scene.colorPicker("ink", panel, picker) { input, rect ->
    openEditor(input, rect, picker.text(input))
}
```

`panel` 使用当前场景的局部坐标。`onEdit` 只在事件中触发，给出裁剪后可见的宿主矩形。宿主叠放自己的原生编辑器，选中初始文字，把输入法确认的最终文本交给 `picker.edit(input, text)` 并请求一帧。编辑器被移动或销毁时由宿主重新定位或结束输入，忽略已退出编辑器的迟到通知。画布与 `Scene` 在回调返回后立即失效。

1. 按下时用 `controls.hits.hitAt(point)` 判断归属。只把命中的按下交给 `controls.press`，其返回真时捕获后续移动与释放，跨出矩形也继续转交。
2. 调用 `controls.move`、`controls.release` 或在失去捕获时调用 `controls.cancel()`。未命中时保留宿主手势。
3. 输入法组字中让输入法先处理。拖动时的 Esc 只取消指针捕获。其余情况下仅在面板拥有键盘时结束自己的编辑，再调用 `picker.key(event)`，消费已处理的事件并请求绘制。勿将同一次 Esc 再传给外层窗口。
4. 可将 `Controls` 作为 `AccessibilitySource` 接到现有宿主。读屏修改值后同样要刷新。撤掉面板时 `controls.clear()` 并结束该面板的输入。

若已有 `Surface`，在 `Surface.describe` 内省略 `onEdit` 即可使用系统字段。直接绘制的宿主可在 `SurfaceContent.fieldKey` 先调用 `picker.fieldKey(surface, field, event)`，返回真时停止转发。使用 `UiState` 时这一步已经接好。离屏预览和不提供编辑回调的普通画布不会自行打开原生编辑器。

[组件参考](components/ColorPicker.md) · [独立用例](../../checks/design/src/commonMain/kotlin/starter/Examples.kt)
