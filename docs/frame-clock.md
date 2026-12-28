# Surface 的下一帧

自动动效由窗口所属的 [Surface](../src/commonMain/kotlin/io/github/hshevin/marki/Surface.kt) 请求。每个 Surface 只等待一个信号，同一回调重复登记只执行一次。一次派发结束后请求一次重绘。派发中新增的请求留到下一帧，取消和关闭可阻止尚未调用的回调。最后一个请求取消后，同步撤掉超时保护。

[帧队列](../src/commonMain/kotlin/io/github/hshevin/marki/FrameClock.kt) 在 UI 线程工作。动画进度仍以单调时间计算，漏帧不会延长动画。开启减少动效时，设计层立即显示目标状态并撤销对应请求。手动播放仍使用 [MotionClock](design/motion.md#时间组合和中断) 和显式绘制。

| 探针记录 | 信号及时间戳 |
| --- | --- |
| `APPKIT_DISPLAY_LINK` | macOS 14 及以上使用 [NSView 的 CADisplayLink](../src/macosArm64Main/kotlin/io/github/hshevin/marki/MacFrameClock.kt)，跟随视图所在屏幕，使用链路的 `timestamp`。 |
| `CORE_VIDEO_DISPLAY_LINK` | 较早的 macOS 使用当前屏幕的 [CVDisplayLink](../src/macosArm64Main/kotlin/io/github/hshevin/marki/CoreVideoFrameClock.kt)，将回调时的主机时钟换算为纳秒。启动、停止和释放由后台串行队列负责。 |
| `GTK_FRAME_CLOCK` | [GTK 3 绘图区](../src/nativeInterop/cinterop/gtkFrame.h) 的一次性 tick，读取本次 `GdkFrameClock` 的帧时间。合成器、后端或虚拟显示器决定节奏。 |
| `DXGI_VBLANK` | [Win32 后台任务](../src/nativeInterop/cinterop/winFrame.h) 跨适配器匹配当前 `HMONITOR`，在 `IDXGIOutput::WaitForVBlank` 成功返回后读取性能计数器，发消息回窗口线程。 |
| `TIMER_TIMEOUT` | 已请求原生信号但未及时收到。首次等待上限为 80 毫秒，连续缺失时用 17 毫秒的单次定时器保护下一次请求。 |
| `TIMER_UNAVAILABLE` | 无原生连接的自定义宿主、系统缺少接口、注册失败或驱动报告失败时使用单次定时器。等待明确失败后，500 毫秒内避免逐帧重新枚举适配器。 |

隐藏或最小化时保留未完成请求，停止派发和超时定时器。恢复或更换输出后重新等待，过期的回调不会触发新一组请求。Windows 驱动内部已经开始的垂直消隐等待不能同步取消。关闭窗口会断开回调，后台只保留独立等待所需的数据，UI 线程不等它返回。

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

只测嵌入式窗口的帧信号可筛选 `*borrowedWindowWithoutDirect2D`，只测独立窗口用 `*outputVerticalBlank`。前者用一个标准 Win32 窗口统计 12 次重绘请求，后者绘制 90 帧并验证隐藏和最小化。

Linux x64，使用桌面会话或带窗口管理器的 Xvfb。为避免影响无显示器测试，真实 GTK 探针在单独进程中显式开启。若窗口管理器没有执行最小化，探针明确报告 `skipped`。

```sh
./gradlew :linkDebugTestLinuxX64
MARKI_FRAME_PROBE=1 NO_AT_BRIDGE=1 G_DEBUG=fatal-criticals \
  build/bin/linuxX64/debugTest/test.kexe '--ktest_filter=*FrameClock*'
```

## 读日志

- `frame` 逐行输出回调来源、原生单调时间 `signal_ns`、相对探针启动的 UI 单调时间 `ui_ns`、相邻 UI 回调间隔 `delta_ns` 及累计绘制次数 `paints`。两种时钟的起点不同，各自取相邻差值。定时器没有原生时间戳，`signal_ns` 为 0。
- `frame-summary` 区分原生信号、超时和无法注册。重复登记的回调和另一区域的回调应各收到一次。只有计时器时输出 `signal=NONE`。测试同时核实取消、停止请求和恢复。最后的 `frame-fallback injected=silent` 单独注入静默帧源验证超时。
- 原生信号间隔、回调到达间隔、完成绘制和实际可见呈现是不同的测量。显卡驱动、合成器、窗口遮挡和虚拟桌面都可能影响结果。即使拿到 360 Hz 输出的垂直消隐信号，也不能据此断言窗口以 360 FPS 显示。
