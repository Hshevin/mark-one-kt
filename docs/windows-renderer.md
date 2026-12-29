# Windows 独立窗口的 Direct2D 后端

[独立窗口](../src/nativeInterop/cinterop/win32.cpp)默认按窗口选择后端。正常运行无需设置参数。排查驱动、远程会话或像素差异时，在启动进程前设置 `MARKI_WIN_RENDERER`。每个新窗口创建时读取一次，已创建的窗口沿用原策略。

| 值 | 选择规则 |
| --- | --- |
| `auto`、未设置或无法识别的值 | 尝试经设备和像素检查的 Direct2D 硬件目标。创建失败时直接建立软件目标，延后校验失败时请求完整的软件重绘。 |
| `software`，不区分大小写 | 跳过硬件尝试，直接使用 Direct2D 软件 HWND 目标。重建和跨屏后仍强制软件。 |

例如使用 [MarkI 示例](../README.md#windows-x64)对照同一台 Windows 机器上的两条路径。下面的 PowerShell 命令在退出后恢复原有设置。

```powershell
$old = $env:MARKI_WIN_RENDERER
try {
    foreach ($mode in 'auto', 'software') {
        $env:MARKI_WIN_RENDERER = $mode
        Start-Process .\sample\build\bin\mingwX64\releaseExecutable\MarkISample.exe -Wait
    }
} finally {
    $env:MARKI_WIN_RENDERER = $old
}
```

`offscreen`、`OffscreenBuffer` 与图像解码继续走 WIC 和软件绘制。[withWinCanvas](drawing.md#借用-windows-宿主的原生画布)始终借用宿主交付的同一个目标。宿主负责设备、DPI、裁剪、绘制会话、提交和恢复。环境变量只控制 MarkI 自己的窗口。

## 怎么判定硬件实际可用

[窗口目标](../src/nativeInterop/cinterop/winTarget.h)从系统目录动态加载 D3D11，指定硬件驱动和 BGRA 支持。它查询实际创建设备的 DXGI 适配器，拒绝软件和远程标志、缺失的 LUID 以及 Microsoft Basic Render Driver。由系统选择适配器，多显卡机器上不预先指定某张卡。

Direct2D 的硬件目标直接绑定到这个窗口的 [DXGI 表面](https://learn.microsoft.com/windows/win32/direct2d/direct2d-and-direct3d-interoperation-overview)。每个新设备在首次提交前，先对这个表面中的两个蓝色像素做一次只覆盖左侧的红色遮罩绘制。读回结果须为左红右蓝。这样能发现 `PushLayer` 返回正常但忽略几何遮罩的实现。校验失败会释放设备资源，改用保留原有遮罩和曲线兼容处理的软件目标。初始客户区宽度不足两个像素时先用软件，扩大后再尝试硬件。

两像素只复制一次。提交复制命令后，用 [D3D11_MAP_FLAG_DO_NOT_WAIT](https://learn.microsoft.com/windows/win32/api/d3d11/ne-d3d11-d3d11_map_flag) 检查读回纹理。GPU 繁忙时仍同步执行首次 `WM_PAINT` 的应用回调，建立当前命中和输入布局。后续只读原来的校验副本，校验通过才允许提交窗口内容。常规绘制和同设备调整窗口大小均不重复校验。

## 像素保留与恢复

- 硬件使用单缓冲 [DXGI_SWAP_EFFECT_SEQUENTIAL](https://learn.microsoft.com/windows/win32/api/dxgi/ne-dxgi-dxgi_swap_effect) 窗口交换链。保留 `WS_CLIPCHILDREN` 和原生编辑器、子视图各自的窗口与裁剪。软件目标请求 [D2D1_PRESENT_OPTIONS_RETAIN_CONTENTS](https://learn.microsoft.com/windows/win32/api/d2d1/ne-d2d1-d2d1_present_options)，不支持时用普通软件目标并整窗重画。
- 只有上一帧成功、像素可保留且客户区和显示条件未变时，才允许按脏区绘制。首帧、尺寸改变、最小化恢复、失效或重建后整窗重画。尺寸为零和最小化时不绘制。DPI、显示配置或所在监视器改变后，在下次绘制前重新选择和校验设备。原生回调重入绘制时合并为下一次完整重绘。
- 在 `EndDraw` 或 [Present](https://learn.microsoft.com/windows/win32/api/dxgi/nf-dxgi-idxgiswapchain-present) 发现设备丢失时，释放画刷、目标、交换链和设备。下一次绘制重建一次硬件设备。连续丢失或其他硬件绘制失败则改用软件，等显示条件改变再重试硬件。软件连续失败只自行请求一次重画，后续等外部失效请求。

### 提交繁忙或窗口被遮挡

硬件提交使用 [DXGI_PRESENT_DO_NOT_WAIT](https://learn.microsoft.com/windows/win32/direct3ddxgi/dxgi-present)。该标志从 Windows 8 的 D3D11 开始支持。运行库明确拒绝标志时，先检查设备状态，再在当前交换链上改用普通提交。普通提交可能等待驱动。非阻塞标志也不能保证创建设备、`EndDraw` 或驱动内的其他操作在指定时限内完成。

校验或提交返回 `DXGI_ERROR_WAS_STILL_DRAWING` 时，框架保留原帧并将控制交还消息循环。窗口定时器稍后重试，成功后即撤销。重试同一帧不再次调用应用绘制。期间收到新的重绘请求时，以更新后的完整画面为准。设备移除立即走恢复流程。连续繁忙达到 2 秒后仍无法完成时，按硬件失败处理。

收到 `DXGI_STATUS_OCCLUDED` 时，该帧不计入成功提交。窗口订阅 [DXGI 遮挡状态通知](https://learn.microsoft.com/windows/win32/direct3ddxgi/waiting-when-occluded)，并在注册后安排一次状态复查，覆盖注册期间恢复可见的情形。持续遮挡且订阅成功时只保留通知。无法订阅时每 250 毫秒调用一次 `DXGI_PRESENT_TEST`，不重画窗口。状态检测本身繁忙时限时重试检测。确认恢复后撤销等待并请求整窗重绘，静态页面无需依赖输入或动画补交。隐藏、最小化、切换目标和销毁也会清理等待，重新显示时整窗重绘。

Kotlin/Native 随附的旧 MinGW 头文件对调了立体显示和遮挡通知两个窗口注册方法。[私有声明](../src/nativeInterop/cinterop/winTarget.h)按 [Windows SDK 的 IDXGIFactory2 顺序](https://github.com/microsoft/win32metadata/blob/main/generation/WinSDK/RecompiledIdlHeaders/shared/dxgi1_2.h#L1602-L1674)调用，不改变公开绑定。

## 运行独立探针

[探针](../checks/win-renderer/probe.cpp)与生产窗口编译在同一 C++ 翻译单元中，无需 Kotlin 应用或额外 DLL。它只操作自己的非激活窗口，不发送全局输入，不截取桌面。可在 macOS / Linux 用本仓库的 JDK 21 和 Kotlin/Native 工具链交叉构建。执行目录为仓库根目录。

```sh
./gradlew --project-cache-dir "$PWD/tmp/renderer-gradle" --no-build-cache --max-workers=2 :cinteropKitWindowMingwX64
./checks/win-renderer/build.sh
```

已有 x64 MinGW 工具链时也可在 MSYS2 等兼容 shell 中运行 `CXX=x86_64-w64-mingw32-g++ ./checks/win-renderer/build.sh`。把生成的 `build/win-renderer/MarkIWinTarget.exe` 放到目标 Windows 会话，按需运行以下命令。

```powershell
.\MarkIWinTarget.exe
.\MarkIWinTarget.exe --require-hardware
.\MarkIWinTarget.exe --software
.\MarkIWinTarget.exe --observe-recovery
```

默认依次检查自动选择和强制软件。探针仅在自己的进程内设置变量。`--require-hardware` 还要求自动模式的首帧和最终重建都成功建立硬件目标。`--software` 只检查强制软件。退出码 0 表示通过，1 表示断言失败，2 表示参数错误。

`--observe-recovery` 要求硬件目标。首帧后只分发自有窗口的真实消息，观察 1.25 秒，不注入状态或主动切换桌面。查看 `start`、`end`、`paints`、`notifications`、`timers`、`armed` 和 `watch`。例如持续遮挡、无额外绘制、`armed=0 watch=1` 表示只保留通知订阅。只有实际从遮挡变为已提交，才能据此确认真实恢复。

| 日志字段 | 如何读取 |
| --- | --- |
| `mode`、`backend`、`final` | 请求策略、该帧实际使用的目标、该轮最后一帧的后端。 |
| `device`、`adapter`、`vendor`、`id`、`flags`、`luid`、`feature` | 实际设备的适配器及特性级别。Wine 等兼容层可能模拟这些信息，运行环境单独记录。 |
| `generation`、`dpi`、`retained`、`nextRetained` | 目标创建序号、当前 DPI、进入和离开绘制回调时目标的保留能力。软件 HWND 就地调整大小可保持同一序号。 |
| `partial` | 本次回调实际收到可保留的局部更新范围。探针先请求 10 × 12 物理像素的 `patch`，再用相同内容请求整窗 `full-after-patch`。即使目标已有有效画面，整窗回调也要重画背景和图像。两次都检查补丁及其周围像素。 |
| `gpuError`、`maskHR` | 硬件失败的 HRESULT。遮罩检查返回 0 表示通过，1 表示该目标未检查，`0x8007000d` 表示像素不符。 |
| `readback`、`readHR`、`pixelReads` | 硬件从交换链复制至可读纹理，软件从活动的 Direct2D 目标复制到可读位图。按真实行距核对像素，读回成功但颜色错误仍会令探针失败。计数只包含窗口目标，WIC 对照另列。 |
| `present`、`dxgiAccepted`、`dxgiOccluded` | 分别记录 DXGI 接受、遮挡或软件 `EndDraw`。遮挡时额外直接验证 GPU 缓冲的局部绘制，记为 `not-requested`，不计入提交。 |
| `submit`、`recovery` | 当前提交路径和恢复方式。硬件标明 `do-not-wait` 或 `legacy`，恢复方式标明通知、低频状态检测或无等待。 |
| `duringMaskCheck`、`deferred` | 校验尚未完成时执行的绘制回调数，以及需要延后校验或提交的窗口绘制次数。 |

探针用带行尾填充的 8192 × 8 BGRX 图检查跨块最近邻、线性采样及半透明合成，另测预乘 BGRA、几何遮罩、局部更新邻像素、宿主借用、WIC 离屏、递归重绘、窗口缩放、最小化恢复和裁剪的原生子窗口。

设备丢失通过向实际恢复入口注入 HRESULT 复现。探针还会故意提交两次无效的图像源矩形，检查软件目标不会一直重试。这两次会计入绘制回调数 `paints`，没有成功图面可供读回。DPI 和显示配置使用合成窗口消息，均不改系统设置。有第二块监视器时还会移动自有窗口并移回，单屏记录 `skipped=no-other-output`。

硬件模式另用[受控返回值](../checks/win-renderer/recovery.h)覆盖遮挡通知、注册不可用、繁忙时复查原副本和原帧、超时与不支持提交标志的路径。这些记录带 `injected` 标记，使用真实窗口定时器，不计入实际呈现次数。探针为逐像素断言会额外同步读取图面，不能据此测量应用绘制用时。

`--require-hardware` 可在遮挡的私有桌面上核实设备和绘制结果。核实可见呈现仍需在可见会话查看 `dxgiAccepted` 并检查原生子视图的合成效果。探针不测显示器实际显示的帧率。
