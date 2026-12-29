# 局部重画与嵌入宿主

在事件中用 `window.invalidateArea(area)` 或 `surface.invalidateArea(area)` 请求重画。矩形使用视图左上角为原点的逻辑坐标。移动时把旧位置和新位置都包含进来。删除时仍要传入原来的位置。没有可靠边界时调用原有的无参 `invalidate()`。

```kotlin
val before = badge
badge = badge.translate(12.0, 0.0)
window.invalidateArea(before.union(badge))
```

视图会立刻标记输入布局过期，在主循环的后续一轮将多个请求合并成一个外接矩形，裁到视图内，再为抗锯齿外扩一个物理像素并向外取整。合并间隔中出现全量请求，按全量处理。悬停反馈与明确指定范围的刷新无需另做预布局。

## 观察到的布局变化

宿主给出的更新矩形同时限制可写范围。即使当前没有刷新请求、已请求全量或内容已切换主题，框架也不能越过这道裁剪。AppKit 和 GTK 检查实际裁剪是否为单个矩形。若外接矩形包含无法写入的空洞，或者新变化还没有送交宿主，当前帧不会成为下一帧的局部刷新基准。框架安排一次全量修复，持续遮挡时不反复请求。

保留画面只比较两次实绘的字体版本。更新范围外有文字而版本已变时，将请求完整重画。GTK 独立窗口使用最近一次实绘的 Pango 上下文进行输入预布局。若字体或窗口环境已经变化，退回单独的控件测量环境。详见[文字测量](design/text-measurement.md)。

可观察区域提供的是上一次显示时的位置。独立窗口在请求系统重画前，复用已有的输入布局流程，以同样的逻辑边界重新声明并测量。若点击或读屏操作已刷新这次布局，直接使用该结果。绘制位置、颜色、文字和原生子视图几何变化都会扩大更新区域。绘制回调中仍需按通常的图层顺序声明整个界面，包括不透明背景。原生裁剪和绘制指令筛选只影响画面，不缩小命中、字段顺序、读屏树或原生子视图的布局范围。

每个视图最多为上次画面保留 4096 条基本绘制记录和 4096 个原生控件矩形。文字只作弱引用比较，被回收时按变更处理。记录不保留 Scene、绘制上下文、图片或业务回调。[稳定区域](design/regions.md)可以按当前帧中的起止位置复用内置控件的记录。预布局不会挂载、移动或销毁原生子视图。中断的布局会撤销刚登记的输入，下一次刷新重建整帧。

遇到以下情况应按全量路径规划开销。

- 首帧、丢失缓冲、设备重建、窗口大小、比例、外观或全局色板变化。
- 缺少覆盖整个视图的不透明底色，使用半透明绘制、模态遮罩、合成变换、图片或任意路径，或超过记录上限。
- 更新范围为空、无效、超出整个视图或已覆盖全屏。原生宿主也可将局部请求合并为整窗更新。

如果新的变更在投递后到达，或者嵌入宿主给出的实际更新范围不足，当前回调可能已有系统裁剪。此时视图不采用这次局部结果作为下次依据，下一轮请求一次全量修复。宿主长期遮挡时不会循环请求重画。嵌入视图无法在输入到来时借用绘图上下文完成重排，模型已失效的按钮不会沿用旧对象执行操作。

## 接入已有窗口

保留 [嵌入窗口的生命周期和输入流程](../README.md#嵌入已有窗口)。原有 `SurfacePeer.redraw()` 和 `surface.frame(density)` 仍可照常使用。未接入区域更新的自定义宿主默认整帧绘制。

| 宿主 | 区域更新 |
| --- | --- |
| AppKit | 普通 `MacView` 自动使用 `setNeedsDisplayInRect` 和系统传回的 `dirtyRect`。使用 `MacBacking` 时由应用逐帧提供 IOSurface，每次都画整帧。 |
| GTK 3 | 独立窗口使用 `gtk_widget_queue_draw_area`。嵌入的 `GtkView` 可设置 `view.requestArea = { area -> view.queueDrawArea(area) }` 或交给原调度器。全量仍由原来的 `requestFrame` 处理。绘制时读取 Cairo 的实际裁剪外接矩形。 |
| Win32 | 独立窗口将区域转换为客户区物理像素，只有渲染目标确认保留上一帧时才使用 `PAINTSTRUCT.rcPaint`。嵌入的 `WinView.requestArea` 给出含视图原点的客户区逻辑坐标。宿主保留目标时调用 `view.paintRetained(canvas, area, scale, overlay, repaint) { … }`，其中 `repaint` 是实际客户区更新的逻辑矩形。移动时宿主同时更新两个客户区位置。重新分配、丢失设备或无法确认时传 `null`。 |
| 自管绘制 | 覆盖 `SurfacePeer.redrawArea(area: Rect)`，在实际回调内使用 `surface.frameRetained(density, repaint) { hits, hover, pressed -> … }`，并把所有声明放在 `surface.describe(scene, bounds) { … }` 中。只有能保留区域外内容时才传入真实更新矩形。首帧、缓冲重建和全量绘制传 `null`。 |

## 如何核对

[公共测试](../src/commonTest/kotlin/io/github/hshevin/marki/SurfaceDamageTest.kt) 用真实离屏画布对照局部更新和从头重建的 RGBA 字节，覆盖 1、1.25、2 倍缩放、移动、删除、透明遮罩与弹窗开关。另测同几何的兄弟标签、旧点击目标、键盘、读屏、编辑器、原生子视图和失败恢复。[AppKit 测试](../src/macosArm64Test/kotlin/io/github/hshevin/marki/MacDamageTest.kt) 同时走真实窗口和嵌入视图。

内部诊断 `Surface.lastPaint` 记录合并前的请求数、绘制裁剪外接矩形及其物理像素面积、实际送往画布与跳过的基本指令数、额外输入布局次数和该布局中的 Scene 文字测量次数。`layoutReusedVisuals` 和 `reusedVisuals` 分别记录在预布局和实绘中跳过绘制计算的内置控件数。系统仍可对裁剪矩形内的遮挡部分进一步裁剪。这些计数不能换算为显示刷新率、GPU 传输量或整树声明次数。

```sh
./gradlew :macosArm64Test --tests '*Damage*'
./gradlew :linkDebugTestLinuxX64 :linkDebugTestMingwX64
```

交叉链接 Linux 时按 [构建说明](../README.md#运行示例) 指定 sysroot。在 Linux 上将 [GTK 真实窗口用例](../src/linuxX64Test/kotlin/io/github/hshevin/marki/GtkDamageTest.kt) 放在独立进程内运行，避免与测试无显示器环境下 GTK 启动失败的用例共用进程。

```sh
for scale in 1 2; do
    MARKI_TEST_DAMAGE_GTK=1 GDK_BACKEND=x11 GDK_SCALE="$scale" NO_AT_BRIDGE=1 \
        xvfb-run -a build/bin/linuxX64/debugTest/test.kexe --ktest_filter='*GtkDamageTest*'
done
```

## 独立窗口和嵌入视图的共享规则

每个 `Surface` 各持有一个 [SurfaceUpdates](../src/commonMain/kotlin/io/github/hshevin/marki/SurfaceUpdates.kt)。它负责合并同一事件中的重绘请求、选择输入刷新方式，并持有本表面的 `FrameQueue` 和 `SurfacePaintState`。平台宿主负责自己的画布、编辑器、显示信号与原生资源。同一应用内的多个窗口、标签和子视图互不共享待办帧或过期标记。

[SurfaceVersions](../src/commonMain/kotlin/io/github/hshevin/marki/SurfaceVersions.kt) 用同一个递增序列标记请求、模型改动、输入布局完成和画面完成。一次布局或绘制只确认它开始时的版本。执行中由回调提出的新请求留给下一次，失败的声明不推进完成版本。已经完成的输入预布局可以更新命中和读屏动作，不能确认像素已经提交。画面完成表示宿主绘制回调已完成。真正的屏幕呈现仍以平台信号为准。

| 变化 | 当前输入与下一次绘制 |
| --- | --- |
| 悬停、原生子视图可见性或缓冲修补 | 请求重画，保留有效命中 |
| 字段焦点改变 | 可更新布局，原指针地图仍有效 |
| 控件内容变动 | 需要重建绑定。已打开的即时菜单仍可先处理导航 |
| 业务模型变动 | 在调用操作前重新校验身份。独立的模型变化也会中止无法核实的拖动预览 |

独立窗口可以只重排。自管宿主可用 `refreshForInput` 同步交付一帧，不能安全出帧时直接返回。两条路径都通过同一处有效性检查。输入法组字期间可以只重排，不能要求宿主借出新画布。原生曝光恰好先完成时，对应的排队请求也随之失效。关闭表面会撤销帧队列和未提交的重绘。
