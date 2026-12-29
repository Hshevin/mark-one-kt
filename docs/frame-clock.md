# Surface 的下一帧

自动动效由窗口所属的 [Surface](../src/commonMain/kotlin/io/github/hshevin/marki/Surface.kt) 请求。每个 Surface 只等待一个信号，同一回调重复登记只执行一次。一次派发结束后请求一次重绘。派发中新增的请求留到下一帧，取消和关闭可阻止尚未调用的回调。最后一个请求取消后，同步撤掉超时保护。

`Window.nextFrame(ready)` 和 `Surface.nextFrame(ready)` 都返回 `Cancellation`。每次只申请一帧，持续动画可以在回调中登记下一帧。直接在绘制函数中反复调用 `invalidate()` 会把正在建立的输入布局标为过期，调试版首次遇到时会写出提示。模型、命中或语义发生变化，仍须在事件中更新所观察的状态或显式通知布局失效。

```kotlin
var pending: Cancellation? = null
fun advance() {
    updateVisuals()
    pending = if (running) surface.nextFrame(::advance) else null
}
pending = surface.nextFrame(::advance)
// 卸载时可提前调用 pending?.cancel()
```

[帧队列](../src/commonMain/kotlin/io/github/hshevin/marki/FrameClock.kt) 在 UI 线程工作。动画进度仍以单调时间计算，漏帧不会延长动画。开启减少动效时，设计层立即显示目标状态并撤销对应请求。手动播放仍使用 [MotionClock](design/motion.md#时间组合和中断) 和显式绘制。

| 探针记录 | 信号及时间戳 |
| --- | --- |
| `APPKIT_DISPLAY_LINK` | macOS 14 及以上使用 [NSView 的 CADisplayLink](../src/macosArm64Main/kotlin/io/github/hshevin/marki/MacFrameClock.kt)，跟随视图所在屏幕，使用链路的 `timestamp`。 |
| `CORE_VIDEO_DISPLAY_LINK` | 较早的 macOS 使用当前屏幕的 [CVDisplayLink](../src/macosArm64Main/kotlin/io/github/hshevin/marki/CoreVideoFrameClock.kt)，将回调时的主机时钟换算为纳秒。启动、停止和释放由后台串行队列负责。 |
| `GTK_FRAME_CLOCK` | [GTK 3 绘图区](../src/nativeInterop/cinterop/gtkFrame.h) 的一次性 tick，读取本次 `GdkFrameClock` 的帧时间。合成器、后端或虚拟显示器决定节奏。 |
| `DXGI_VBLANK` | [Win32 后台任务](../src/nativeInterop/cinterop/winFrame.h) 跨适配器匹配当前 `HMONITOR`，在 `IDXGIOutput::WaitForVBlank` 成功返回后读取性能计数器，发消息回窗口线程。 |
| `TIMER_TIMEOUT` | 已请求原生信号但未及时收到。初始超时设为 80 毫秒。随后 500 毫秒内用 17 毫秒的单次定时器补帧，再给低刷新率输出一个完整等待窗口。 |
| `TIMER_UNAVAILABLE` | 无原生连接的自定义宿主、系统缺少接口、注册失败或驱动报告失败时使用单次定时器。等待明确失败后，500 毫秒内避免逐帧重新枚举适配器。 |

隐藏或最小化时保留未完成请求，停止派发和超时定时器。恢复或更换输出后重新等待。嵌入式 Windows 视图监听自身到根窗口之间的所有容器。即使根窗口相同，中间容器改变时也要重新挂接。宿主直接恢复绘制时会检查这条父子链。

窗口挂接失败时，帧源释放未成功注册的引用，直接查询窗口可见性。仍有请求且隐藏时，按 50、100、200、400 毫秒逐步延长重试间隔，上限 500 毫秒。重试只检查可见性并尝试恢复绑定，不派发隐藏窗口的动画。最后一个请求取消或窗口关闭时停止重试。

Windows 驱动内部已经开始的垂直消隐等待不能同步取消。每个帧源最多保留一个在途等待，反复隐藏、恢复和更换输出只更新最后需要的绑定。旧等待返回后，仍有需求时重新请求一次完整周期，旧时间戳不会作为新帧派发。即使没有提前收到窗口消息，新请求或补帧定时器一旦发现输出更换，也会清除旧输出的失败等待时间。关闭窗口会断开回调，后台只保留独立等待所需的数据，UI 线程不等它返回。

## 在自有窗口重跑

使用 JDK 21 和仓库的 Gradle Wrapper。测试仅操作自己创建的窗口，无需按键或鼠标输入。运行时保持 Mac 探针窗口可见。单独选择 `*marki.FrameClockTest.*` 只运行可独立推进显示与超时的假时钟用例。

macOS ARM64

```sh
./gradlew :linkDebugTestMacosArm64
build/bin/macosArm64/debugTest/test.kexe '--ktest_filter=*FrameClock*'
```

默认路径采样 90 帧。另一个用例强制使用 Core Video 采样 24 帧，便于在新系统上检查旧路径。两者都验证隐藏视图、隐藏窗口和最小化后的恢复。

Windows x64，PowerShell

```powershell
.\gradlew.bat :linkDebugTestMingwX64
.\build\bin\mingwX64\debugTest\test.exe '--ktest_filter=*FrameClock*'
```

只测嵌入式窗口的帧信号可筛选 `*borrowedWindowWithoutDirect2D`，只测独立窗口用 `*outputVerticalBlank`。前者用一个标准 Win32 窗口统计 12 次重绘请求，后者采样 90 次回调并验证隐藏和最小化。用 `*embeddedFrameResumesWhenAnIntermediateAncestorIsShown` 复测两层中间容器，覆盖等待中隐藏和隐藏后请求。

用 `*migrationKeepsOneRequestAndReparentingSurvivesOldRootDestruction` 在两个 HWND 之间连续迁移 101 次，再把容器移至另一个根窗口并销毁旧根窗口。检查 `frame-migration` 只派发一次，`frame-reparent` 恢复一次。两行都记录真实来源。计时器回退只证明请求仍然有效。

Linux x64，使用桌面会话或带窗口管理器的 Xvfb。为避免影响无显示器测试，真实 GTK 探针在单独进程中显式开启。若窗口管理器没有执行最小化，探针明确报告 `skipped`。

```sh
./gradlew :linkDebugTestLinuxX64
MARKI_FRAME_PROBE=1 NO_AT_BRIDGE=1 G_DEBUG=fatal-criticals \
  build/bin/linuxX64/debugTest/test.kexe '--ktest_filter=*FrameClock*'
```

## 复现迟到信号和驱动挂起

在 macOS 把项目所用 Kotlin/Native 的 `bin` 目录加入 `PATH`，运行 [src/mingwX64Test/frameClock/check.sh](../src/mingwX64Test/frameClock/check.sh)。它将生产帧队列、平台绑定和 Windows 等待代码与可控驱动一起编译，离线检查挂接失败后的资源释放、迁移期间只有一个等待、迟到通知失效，以及旧父窗口销毁后仍能恢复。该模拟不测量真实显示器刷新率。

筛选 `*aSlowOutputRetakesTheClockAfterAMissedFirstRefresh`，用假时钟将第一次信号推迟到 100 毫秒，再分别按 24、30、50 Hz 投递。即使 17 毫秒的定时器被取整到 31 毫秒，最终也应回到原生信号。该测试独立推进两条时间线，无需等待真实显示器。

在装有 Clang 的 Mac 或 Linux 主机上，还可将生产用的 `winFrame.h` 与[测试驱动](../src/mingwX64Test/frameClock/Driver.cpp)一起编译。测试使第一个工作项无法完成，执行 100 次容器隐藏和恢复，再切换 100 次输出。期间只能提交一个工作项。随后放行旧任务，检查新等待选择最后的显示器、关闭后释放资源，以及部分窗口挂接失败时能否清理。测试专用的 `dxgi.h` 只加入下列命令的头文件搜索路径。

```sh
mkdir -p tmp
clang++ -std=c++17 -O1 -g -Wall -Wextra -Werror -fsanitize=address,undefined \
  -Isrc/mingwX64Test/frameClock -Isrc/nativeInterop/cinterop \
  src/mingwX64Test/frameClock/Driver.cpp -o tmp/frame-driver
tmp/frame-driver
```

## 读日志

- `frame` 逐行输出回调来源、原生单调时间 `signal_ns`、相对探针启动的 UI 单调时间 `ui_ns`、相邻 UI 回调间隔 `delta_ns` 及累计绘制次数 `paints`。两种时钟的起点不同，各自取相邻差值。定时器没有原生时间戳，`signal_ns` 为 0。
- `frame-summary` 区分原生信号、超时和无法注册。重复登记的回调和另一区域的回调应各收到一次。只有计时器时输出 `signal=NONE`。测试同时核实取消、停止请求和恢复。最后的 `frame-fallback injected=silent` 单独注入静默帧源验证超时。
- 原生信号间隔、回调到达间隔、完成绘制和实际可见呈现是不同的测量。显卡驱动、合成器、窗口遮挡和虚拟桌面都可能影响结果。即使拿到 360 Hz 输出的垂直消隐信号，也不能据此断言窗口以 360 FPS 显示。
