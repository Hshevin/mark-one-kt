# 动效与减少动态效果

运行 `./marki preview AnimatedVisibility`，打开后点「收起」，再快速切换两次开关。也可以把这段代码保存到 `Panel.kt`，运行 `./marki preview --recipe Panel.kt`。状态和编辑器跟随窗口，进度跟随声明位置的稳定 ID。

```kotlin
package preview

import io.github.hshevin.marki.*
import io.github.hshevin.marki.design.*

fun preview(): Ui.() -> Unit {
    var show by stateOf(true)
    val name = TextField("name", "显示名称", "Mira")
    return {
        column("page", padding = Space.LG) {
            switch("show", "显示面板", show) { show = it }
            animatedVisibility("profile", visible = show,
                enter = fadeIn(200) + slideIn(16), exit = fadeOut(150)) {
                settingsPanel("preferences", "个人设置") {
                    textField(name)
                    button("hide", "收起") { show = false }
                }
            }
        }
    }
}
```

## 选择组件

独立应用用 `./gradlew -p checks/design linkDebugExecutableMacosArm64` 构建，在 `checks/design/build/bin/macosArm64/debugExecutable` 执行 `./MarkIStarter.kexe --motion`。Linux 选 `LinuxX64`，Windows 选 `MingwX64` 并运行 `MarkIStarter.exe`。追加 `--smoke` 后会在真实窗口内自动聚焦、平移、退出、反向返回和关窗。见[完整源码](../../checks/design/src/commonMain/kotlin/starter/MotionStarter.kt)。

- [AnimatedVisibility](components/AnimatedVisibility.md) 组合整组进出场。保持这一行声明，改 `visible` 即可。首次显示默认直接到位。需要首次入场时传 `animateInitially = true`。切换方向从正在显示的状态接续。移除整个声明、切换 `subject` 或启用减少动态效果时立即丢弃旧画面。
- [MotionLayer](components/MotionLayer.md) 接受 `MotionPose(opacity, x, y, scale, rotationDegrees)`。用 `motion.sample(progress)` 或业务进度控制姿态。也可传 `(fadeIn(240) + scaleIn(.9)).at(t)`，其中 `t` 是 0 到 1 的时间。位移使用逻辑单位，缩放和顺时针旋转以组中心为轴。手动传入的静态姿态原样显示。
- [AnimatedLayout](components/AnimatedLayout.md) 在原布局与新布局的矩形之间过渡。重新测量当前宽度，按过渡边界裁剪内容。父容器预留目标位置。需要相邻控件也逐帧让出空间时，直接把 `motion.value("width", if (open) 280.0 else 144.0)` 传给 `Size(width = ...)`。
- `motion.color("ink", target, tween(240))` 对 RGBA 分量插值。任意不可变值可用 `motion.animate("point", target, spring()) { a, b, t -> a + (b - a) * t }`，例如两个 `Pt` 之间的过渡。插值函数保持纯计算，弹簧与关键帧可以越过终点。使用相同具体类型与稳定 ID。重复组件参见[局部标识和类型化键](identity.md)。
- 应用逻辑继续使用 `Theme.motion` 设置悬停、开关和 `reduced`。传 `Theme(..., motion = Motion(reduced = true))` 后，自动过渡直接显示目标，隐藏内容立即移除。子主题无法取消外层的减少动态效果。无宿主的 `UiState()` 与 `UiState(window, animate = false)` 默认静态，适用于检查和截图。

## 时间、组合和中断

`fadeIn`、`fadeOut` 的整数参数是毫秒。`slideIn(16)` 从下方 16 个逻辑单位进入，水平移动用 `slideIn(x = -16.0)`。还可用 `scaleIn`、`scaleOut`、`rotateIn`、`rotateOut`。不同属性用 `+` 并行，用 `then` 串行，用 `delayed(80)` 延时。同一属性多次变化用关键帧。

```kotlin
val open = (fadeIn(160) + slideIn(16, spring())).then(rotateIn(-4.0, tween(120)))
val close = fadeOut(tween(160, cubicBezier(.2, 0.0, .4, 1.0))) + scaleOut(.94, tween(160))
val bounce = keyframes(Keyframe(0, 0.0), Keyframe(240, 1.1), Keyframe(360, 1.0))
```

[时间函数](../../src/commonMain/kotlin/io/github/hshevin/marki/design/motion/Timing.kt) 都有明确时长，端点为 0 和 1。`tween` 默认平滑缓动，也能传 `Easing.Linear` 或 `Easing { t -> t * t }`。贝塞尔曲线按时间轴求值。弹簧使用单位质量、刚度和阻尼比，可在改目标时继承标量速度。`inertia` 的速度按指数衰减。关键帧的时间严格递增，每个点的缓动作用到下一点。

需要由事件控制播放时，在声明块外保留 `val p = MotionValue(0.0)`。声明中用 `val t = motion.sample(p)` 读取。按钮或手势中使用以下操作。

| 事件 | 调用 |
| --- | --- |
| 播放或改目标 | `p.animateTo(1.0, tween(800))` |
| 冻结在当前值，沿原曲线继续 | `p.cancel()` 和 `p.resume()` |
| 从当前值反向 | `p.reverse()` |
| 立即结束 | `p.snapTo(0.0)` |
| 根据当前速度惯性滑行 | `p.fling(velocity = 240.0, friction = 6.0)` |

速度单位为每秒的数值变化量。只在 UI 线程使用。同一个 Surface 的动效共享[下一帧请求](../frame-clock.md)，空闲、隐藏或关闭时停止派发。无法获得原生信号时才用定时器补帧。测试可传 `val clock = MotionClock { now }` 给 `UiState(clock, host)` 和 `MotionValue(0.0, clock)`，推进毫秒数后显式绘制。替换一个仍有宿主的区域时调用 `ui.clear()`。

## 绘制和输入边界

整组先合成为一张透明位图，再应用一次透明度。只为选择进出场的组保留上一张图。单层通常按屏幕倍率绘制，大尺寸会降低采样密度，目标约为八百万像素。避免把整份长文档放入同一层。退出时在原位置保留画面和空间，立即移除控件、输入、订阅和读屏动作。输入预布局不会覆盖末帧。普通 `Scene.transformed` 的语义保持不变。

平移和布局直接移动控件。缩放和旋转时按逆变换命中，读屏使用裁剪后的包围盒。零透明度或零缩放不登记操作。原生编辑器有自己的输入法候选窗口。已有焦点的组保留真实编辑器和位移，跳过透明度、缩放和旋转，退出时结束编辑。未聚焦编辑器在缩放或旋转期间只绘制外观，回到正常姿态再接收输入。只支持基本 Canvas 的自定义宿主可绘制内容，但需要 [DrawingCanvas](../drawing.md) 才支持组合图层。
