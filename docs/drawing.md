# 图像、路径和离屏绘制

[MarkI Lens](../checks/drawing/src/commonMain/kotlin/drawing/Main.kt) 是只依赖公开产物的独立应用。启动时[绘制一张湖景图](../checks/drawing/src/commonMain/kotlin/drawing/Lake.kt)，或用 `--input` 读取本地图片。拖动放大镜或按方向键查看细节。L 切换镜圈，M 镜像，Esc 取消拖动或关闭窗口。放大镜和镜像复用同一张图。[窗口和 PNG 导出](../checks/drawing/src/commonMain/kotlin/drawing/Viewer.kt) 调用同一段 `Scene` 绘制代码。

## 线性与径向渐变

`Canvas` 和 `Scene` 的 `fill` 可填充矩形或矢量路径。坐标沿用当前局部空间，渐变轴不会因裁剪或只重画脏区而缩短。范围外延续两端颜色。把下面的代码放在 `offscreen` 或真实窗口的绘制回调中。

```kotlin
val sky = LinearGradient(Pt.ZERO, Pt(0.0, 200.0), listOf(
    GradientStop(0.0, Rgba(42, 82, 125)),
    GradientStop(0.7, Rgba(226, 137, 101)),
    GradientStop(1.0, Rgba(255, 225, 151)),
))
val light = Rgba(255, 238, 179)
val glow = RadialGradient(Pt(150.0, 112.0), 80.0, light, light.withAlpha(0))
val bounds = Rect(0.0, 0.0, 320.0, 200.0)
canvas.fill(bounds, sky)
canvas.fill(bounds, glow)
```

- 在 `Scene` 中，矩形渐变和路径渐变与其他矢量路径一样，会让当前帧回退到整窗重画。裁剪与局部坐标仍有效。不要依赖局部损伤优化来降低整窗渐变的绘制成本。
- 每个渐变至少有两个颜色点。在 `0.0..1.0` 内按偏移量严格递增。颜色是非预乘 RGBA，透明度也会插值。线性轴两端须不同，径向半径为正。几何和偏移量应在原生单精度下可区分。
- `canvas.fill(path, sky)` 遵循路径填充规则。可用 `clipped` 和 `transformed` 叠加裁剪、平移、旋转和非等比缩放。非等比缩放可将径向渐变画成椭圆。
- AppKit、Cairo、Direct2D 在当前绘制目标上渲染，颜色插值和边缘抗锯齿会有平台差异。旧自管画布需要实现 `DrawingCanvas.fillGradient` 才能绘制渐变。预布局不画渐变。
- [湖景示例](../checks/drawing/src/commonMain/kotlin/drawing/Lake.kt) 使用两段线性渐变和半透明径向光晕。[像素回归](../src/commonTest/kotlin/io/github/hshevin/marki/drawing/GradientTest.kt) 检查多档缩放、路径孔洞、变换、局部重绘与弹层回放。

## 运行示例

按[平台工具链说明](../README.md#运行示例)准备 JDK 21 和本机系统库。在仓库根目录执行对应命令。省略 `--smoke` 可交互操作。`--output` 只离屏导出，写入指定文件并重新读取核对，不打开窗口。`--dark` 和 `--mirror` 可单独使用。

```sh
# macOS ARM64
./gradlew -p checks/drawing macosArm64Test linkDebugExecutableMacosArm64
app=checks/drawing/build/bin/macosArm64/debugExecutable/MarkIDrawing.kexe
"$app" --smoke
"$app" --dark --mirror --output lake.png
"$app" --input lake.png

# Linux x64
./gradlew -p checks/drawing linuxX64Test linkDebugExecutableLinuxX64
app=checks/drawing/build/bin/linuxX64/debugExecutable/MarkIDrawing.kexe
"$app" --output lake.png
GDK_SCALE=2 "$app" --smoke --input lake.png
```

```powershell
# Windows x64
.\gradlew.bat -p checks/drawing mingwX64Test linkDebugExecutableMingwX64
$app = ".\checks\drawing\build\bin\mingwX64\debugExecutable\MarkIDrawing.exe"
& $app --output lake.png
& $app --input lake.png --smoke
```

交叉构建 Linux x64 时，根构建与独立工程均传 `-PlinuxSysroot=/绝对路径`。独立工程通过 `includeBuild` 解析框架。传入 `-PmarkiRepo` 可以改用已有本地 Maven 仓库。

## 曲线接缝

二次曲线在路径中等价提升为三次曲线。Windows 软件绘制首次描边含相接曲线的路径时，在独立目标检查一次圆角外的像素。检测到切线向外延伸时，仅对此类描边调用 Direct2D 的几何简化。容差随当前变换和设备缩放调整，路径仍按原来的线宽、端点和连接方式一次描边。正常后端、单段曲线、直线、填充和裁剪保留原有实现。可用 `JoinedStrokeTest` 在 1、1.25、2 倍下复验。

## 图像和坐标

只需 `import io.github.hshevin.marki.*`。`Canvas.image` 与 `Scene.image` 的参数相同。`source` 用**源图物理像素**，默认整张图。`destination` 用**当前画布逻辑单位**，窗口或离屏画布会应用设备缩放。原点在左上，向右、向下为正。输入文件的 DPI 元数据不改变源像素坐标。

```kotlin
fun exportDetail(input: String, output: String) {
    val image = RasterImage.load(input) ?: error("无法解码图片")
    image.use { source ->
        val crop = Rect(0.0, 0.0, source.width / 2.0, source.height / 2.0)
        offscreen(640, 400, scale = 2.0) { canvas ->
            canvas.fill(Rect(0.0, 0.0, 320.0, 200.0), Rgba(247, 245, 235))
            canvas.image(source, Rect(20.0, 20.0, 280.0, 160.0), crop, opacity = 0.85)
        }.use { result ->
            check(result.writePng(output))
        }
    }
}
```

- `RasterImage.load(path)` 读取文件，`RasterImage.decode(bytes)` 读取编码数据。使用系统解码器的第一帧，三端支持 PNG 和 JPEG。文件不存在、解码失败或尺寸超限时返回 `null`。按原始像素方向绘制，旋转和镜像由调用方指定。
- `opacity` 在 0 到 1 之间，与原透明度相乘。默认 `ImageSampling.LINEAR` 用于连续图像，`NEAREST` 适合像素画。源矩形越界时，目标对应一侧按相同比例缩短。空矩形、完全越界的源或零透明度不绘制。借助 `Affine.scale(-1.0, 1.0)` 做水平镜像。
- `pixel(x, y)` 读取单个物理像素。`copyRgba()` 返回从左上逐行排列的紧密 RGBA8 副本。两者给出非预乘颜色。内部预乘会使低透明度颜色有取整误差。全透明像素读为透明黑。
- `writePng(path)` 返回是否写入成功。失败后仍可使用图像。调用方负责目录、覆盖策略和临时文件。图像可跨帧复用。将加载放在绘制回调外，淘汰或窗口关闭时调用 `close()`，也可像示例那样用 `use` 管理整个窗口生命周期。

## 原生像素接入

已有未预乘 RGBA8 数据时用 `RasterImage.fromRgba(width, height, bytes, rowBytes)`。它拷贝并预乘一次。`rowBytes` 默认为 `width * 4`，可以包含行尾填充。最后一行只须提供有效像素，最小长度为 `(height - 1L) * rowBytes + width * 4L`。

外部原生生产者可用 Kotlin/Native 的 `RasterImage.fromNative` 直接填充框架分配的内存，无须中转 `ByteArray`。同步回调在调用线程执行一次，返回后图像只读。以下代码演示如何传递子区域地址，同时保留整图行距。

```kotlin
import io.github.hshevin.marki.*
import kotlinx.cinterop.*

@OptIn(ExperimentalForeignApi::class)
fun makeImage(): RasterImage =
    RasterImage.fromNative(13, 9, RasterFormat.BGRX, rowBytes = 64) { base, stride ->
        val first = checkNotNull(base + 3L * stride + 7L * 4)
        for (y in 0..5) for (x in 0..5) {
            val pixel = checkNotNull(first + y.toLong() * stride + x * 4L)
            pixel[0] = 255u
            pixel[1] = 0u
            pixel[2] = 0u
            pixel[3] = 0u
        }
    }
```

| 格式 | 递增地址中的四字节 | 约定 |
| --- | --- | --- |
| `RasterFormat.BGRX` | 蓝、绿、红、忽略 | 始终不透明，第四字节为零仍能显示蓝色 |
| `RasterFormat.BGRA_PREMULTIPLIED` | 蓝、绿、红、透明度 | 每个颜色分量已经乘以透明度。半透明蓝写作 `128, 0, 0, 128` |
| `fromRgba` | 红、绿、蓝、透明度 | 输入未预乘。半透明蓝写作 `0, 0, 255, 128` |

`base` 是 `CPointer<UByteVar>`。每行从左向右，行距是正的**字节数**。原生缓冲要求行距为 4 的倍数，且至少 `width * 4`。每行只写像素区。偏移和地址加法用 `Long`，计算子矩形最后一行结束位置时须包含左、上偏移。禁止释放、留存这个地址或把写入排到回调之后。生产者抛异常时框架释放半成品并重抛原异常。

可以在后台完成解码或原生填充，再把成品串行交给窗口线程。不要并发访问同一图，也不要把 `Canvas` 或 `Scene` 交给后台。迟到或不再需要的结果也要关闭。需要确保清理执行时，按[异步任务约定](../README.md#主线程和后台队列)用 `MainLoop.post` 回主线程后再核实对象。`close()` 可重复调用，遇到正在借用的原生像素时会推迟到底层调用退出后释放。关闭后读取、绘制或导出会抛 `IllegalStateException`。

## 可复用路径与变换

`VectorPath` 保存不可变的几何数据，可在多个帧和画布复用。每条子路径从 `moveTo` 开始。用 `lineTo`、`quadTo` 或 `cubicTo` 追加直线、二次或三次贝塞尔曲线。`close()` 连接回起点，之后可用 `moveTo` 开始下一条子路径。填充和裁剪会隐式闭合，描边保留开放端点。默认填充规则是 `FillRule.NON_ZERO`。使用 `EVEN_ODD` 可以在同向轮廓中挖孔。

```kotlin
import io.github.hshevin.marki.*

private val shape = VectorPath(FillRule.EVEN_ODD) {
    moveTo(Pt(0.0, 0.0))
    lineTo(Pt(112.0, 0.0))
    quadTo(Pt(144.0, 32.0), Pt(112.0, 64.0))
    lineTo(Pt(0.0, 64.0))
    close()
    moveTo(Pt(24.0, 24.0))
    lineTo(Pt(40.0, 24.0))
    lineTo(Pt(32.0, 40.0))
    close()
}

fun Scene.badge(photo: RasterImage) {
    val local = Affine.translation(36.0, 18.0) * Affine.rotation(0.12)
    transformed(local) {
        fill(shape, colors.surface)
        clipped(shape) {
            image(photo, Rect(0.0, 0.0, 128.0, 64.0), opacity = 0.8)
        }
        stroke(shape, colors.text, width = 2.0)
    }
}
```

`Affine(a, b, c, d, tx, ty)` 将点映射为 `(a*x + c*y + tx, b*x + d*y + ty)`。`parent * local` 先应用局部变换。`rotation` 的参数为弧度，正数在左上坐标系中顺时针旋转。`scale` 支持非等比缩放和镜像。矩阵必须有限且可逆，在单精度原生后端也须成立。`map(point)` 和 `inverted()` 可以在绘制与手势坐标之间换算。描边以局部逻辑单位指定宽度，使用圆端和圆角连接。

`transformed`、`clipped` 只影响绘制。多次裁剪取交集，返回或抛异常都会恢复画布状态。先用 `Scene.inside` 建立布局和命中区域，在内部对绘制做变换。按钮、编辑器、读屏描述和手势注册放在绘制专用块外。绘制与输入布局会分别执行，应用自行决定非矩形区域如何命中。

嵌套 `Scene.inside` 的矩形相对上一层的原点，命中和读屏位置由这些逻辑偏移累加。Windows 将轴对齐裁剪的两个角变换到目标逻辑坐标，再由 Direct2D 应用一次 DPI。旋转或倾斜的裁剪继续用几何蒙版。无需为内层矩形、窗口倍率或局部重绘原点再补一次偏移。

## 局部重绘

一次性绘制用 `offscreen`。需要跨帧保存像素时，用 `OffscreenBuffer`。两者的宽高均为物理像素，`scale` 为每个逻辑单位对应的像素数。以下例子只更新逻辑宽 320、高 24 的顶栏，下部保持原样。

```kotlin
fun updateHeader(photo: RasterImage): RasterImage =
    OffscreenBuffer(640, 400, scale = 2.0).use { buffer ->
        buffer.paint { canvas -> canvas.image(photo, buffer.bounds) }
        val header = Rect(0.0, 0.0, 320.0, 24.0)
        buffer.paint(header) { canvas ->
            canvas.fill(header, Rgba(18, 38, 44, 180))
        }
        buffer.finish()
    }
```

- 缓冲区初始透明。`paint(dirty)` 将逻辑更新区和 `bounds` 相交，向外取整到完整设备像素。空区域跳过回调。每次绘制有独立的状态，逻辑原点始终位于整个缓冲区左上。未覆盖的像素保留，半透明绘制与原内容做源覆盖合成。
- `snapshot()` 复制一份独立图像，之后可继续绘制。`finish()` 关闭缓冲区并把原像素所有权直接交给新图。两种返回值都由调用方关闭。丢弃未完成的缓冲区用 `close()`。
- 同一缓冲区的操作必须串行。绘制失败会释放当前工作缓冲区，原异常传给调用方，先前的快照仍可用。回调内借用的 `Canvas` 和使用它创建的 `Scene` 均不可跨帧留存。若手动使用 `save`，请在 `finally` 中配对 `restore`。

## 在 macOS 嵌入宿主中绘制文字

使用 `MacView` 提供的绘制回调时，直接用 `macCanvas(context)`。选择 `MacBacking` 和 IOSurface 后，框架会在回调期间将当前 AppKit 文字上下文切换到同一张位图，结束或抛错时恢复外层上下文。自行创建其他 CGContext 的宿主仍需在调用 `macCanvas` 时设置匹配的、以左上角为原点的 `NSGraphicsContext`，并在 `finally` 中恢复图形状态。

## 借用 Windows 宿主的原生画布

在 `mingwX64Main` 中，使用 [withWinCanvas](../src/mingwX64Main/kotlin/io/github/hshevin/marki/WinCanvas.kt) 借用正在绘制的 `ID2D1RenderTarget*`。宿主在拥有该目标的线程上先调用 `BeginDraw`，设置原点、缩放和裁剪。在以下函数返回后继续绘制其他区域，最后由宿主调用一次 `EndDraw` 并处理包括设备丢失在内的返回值。

```kotlin
import io.github.hshevin.marki.*
import kotlinx.cinterop.*

@OptIn(ExperimentalForeignApi::class)
fun paintRegion(target: COpaquePointer, picture: RasterImage, box: Rect) {
    withWinCanvas(target) { canvas ->
        canvas.clip(box)
        canvas.image(picture, box)
    }
}
```

传入真实的 COM 接口指针。避免将指针地址的地址、窗口句柄或 `systemCanvas` 接收的内部上下文传入。借用继承宿主当前的变换、DPI 和裁剪。如果矩阵已经包括缩放和标签原点，直接使用局部逻辑坐标。框架只弹出本次添加的裁剪，恢复原有变换，释放借用时创建的资源。返回或抛错后，回调拿到的画布及衍生的 Scene 都失效。宿主应在整个回调期间持有目标，并避免通过另一个入口修改它。

运行 `.\gradlew.bat -p checks/consumer mingwX64Test` 验证[独立 WIC 宿主](../checks/consumer/src/mingwX64Test/kotlin/consumer/BorrowedCanvasTest.kt)。测试按四档倍率逐像素核对矩阵缩放与目标 DPI 两套约定，检查借用中途抛错、单独的宿主裁剪和继续绘制。

## 后端、资源与旧宿主

Windows 独立窗口默认检查实际 D3D11 设备和目标像素，硬件路径不可用时自动选择软件。可在创建窗口前设置 `MARKI_WIN_RENDERER=software` 强制软件绘制。查看[后端选择、设备恢复与独立探针](windows-renderer.md)核对实际结果。离屏与借用目标不受此设置影响。

| 平台 | 图像、绘制与复制 |
| --- | --- |
| macOS ARM64 | ImageIO 解码到 sRGB 位图，Core Graphics 绘制。原生 BGRX 在交付时只遍历有效像素一次，原地将 X 写为 255，避免每次裁切都生成格式转换副本。首次画图或导出后复用 CGImage 快照。离屏回调结束时恢复 AppKit 当前上下文，临时包装对象在原生自动释放池内回收 |
| Linux x64 | GdkPixbuf 解码，Cairo 的 RGB24 或 ARGB32 表面直接使用框架持有的像素。原生写入后标记内容更新，读回前刷新表面 |
| Windows x64 | WIC 解码，Direct2D 使用设备无关的原始图像创建当前目标的位图。每次绘制会上传源矩形覆盖的像素。轴对齐时还会按当前目标的可见范围缩小上传区域，为滤波保留邻接像素。离屏局部绘制使用更新区大小的 WIC 目标，经 Direct2D 恢复原像素，`EndDraw` 后读回有效行。软件绘制首次使用遮罩时检查两像素实际结果，提供程序忽略遮罩时改用兼容位图合成 |

2048 × 2048 紧密排列的四通道图像占 16 MiB。`fromNative` 直接接收生产者的写入，`fromRgba` 要拷贝和预乘，`copyRgba` 和 `snapshot` 都会分配整张图的副本。单边始终限 32,767 像素。默认导入和离屏画布限 32,000,000 像素，默认原生写入含行尾填充最多 128,000,000 字节。

### 显式导入大图

需要时只对这一次导入传 `maxPixels`。范围为 1 到 `RasterImage.LARGE_IMAGE_PIXELS`（134,217,728），不改变同进程的其他导入或离屏分配。例如读取一张 16,384 × 8,192 的全景图并只显示可见区域。

```kotlin
val panorama = RasterImage.load(path, maxPixels = RasterImage.LARGE_IMAGE_PIXELS)
    ?: error("无法解码图片或图像超出预算")
// 保存图像直到不再绘制，换图或关窗时调用 panorama.close()
canvas.image(panorama, destination, source = visiblePixels)
```

`decode(bytes, maxPixels = …)`、`fromRgba(width, height, bytes, rowBytes, maxPixels = …)` 和 `fromNative(width, height, format, rowBytes, maxPixels = …) { base, stride -> … }` 使用同一预算。`fromNative` 把行填充也计入预算，`rowBytes × height` 不得超过 `4 × maxPixels`。`fromRgba` 只分配紧密排列的目标。512 MiB 是单份最大像素缓冲区的大小。解码、缩放、上传、新旧图交接和导出都会增加峰值，避免同时保留多份原图。

无效预算、手动写入时的非法尺寸和行距会抛 `IllegalArgumentException`。解码器拒绝图片或无法创建目标时返回 `null`，原生写入分配失败时不会调用 `fill`，`fill` 抛错时回收未发布的图像。设备资源不足时绘制仍可能失败。Direct2D 会依据目标的位图上限分块上传大源区，在线性采样的内边缘多取一个相邻像素。应用仍应只提交可见的源区。

需要复验上限时，在有足够空闲内存的机器上运行[独立消费测试](../checks/drawing/src/largeTest/kotlin/drawing/LargeRasterCheck.kt)。它生成 16,384 × 8,192 的四色全景图，逐次验证原生写入、文件、编码字节、缩放、旋转、最后一列及默认预算拒绝。会产生临时 PNG，结束时删除。默认构建不包含这项压力测试。

```sh
./gradlew -p checks/drawing -PlargeImageCheck=true macosArm64Test
# Linux x64 使用 linuxX64Test。Windows x64 使用 gradlew.bat 和 mingwX64Test。
```

[Canvas](../src/commonMain/kotlin/io/github/hshevin/marki/Canvas.kt) 原有必需方法和 `Scene` 构造方式不变。MarkI 原生画布实现 [DrawingCanvas](../src/commonMain/kotlin/io/github/hshevin/marki/drawing/Drawing.kt)。旧宿主和仅用于输入布局的画布上，`scene.supportsDrawing` 为假，新增图像和路径操作不绘制，变换与路径裁剪跳过整块，避免意外绘制未裁剪的内容。要支持新能力，自定义后端可实现 `DrawingCanvas`，用 `VectorPath.replay` 读取命令，按 `ImageRegion` 的有效源、目标矩形及透明度绘制，保存并恢复裁剪和变换。

[公共像素与状态测试](../src/commonTest/kotlin/io/github/hshevin/marki/drawing)、[原生行距与文件测试](../src/nativeTest/kotlin/io/github/hshevin/marki/drawing) 和[独立宿主测试](../checks/drawing/src/commonTest/kotlin/drawing/ConsumerTest.kt) 分别检查框架实现与公开接入。在对应平台运行 `./gradlew :macosArm64Test`、`./gradlew :linuxX64Test` 或 `.\gradlew.bat :mingwX64Test`。独立工程的命令见本页开头。Gallery 的离屏渲染也走同一条公开路径，可用 `./marki check --json` 回归。

还可以在 Linux 下直接核对借用的 Cairo 上下文。这个框架内部测试需要 GCC、pkg-config 和 GTK 3 开发包。它先建立宿主路径，再插入 MarkI 裁剪和图像操作，最后让宿主完成路径并检查原始像素。

```sh
mkdir -p tmp
gcc -O2 -Wall -Wextra -Werror -Iinclude -Isrc/nativeInterop/cinterop \
    src/linuxX64Test/drawing/borrowed.c src/nativeInterop/cinterop/gtk.c \
    $(pkg-config --cflags --libs gtk+-3.0) -lm -o tmp/check-borrowed
G_DEBUG=fatal-criticals tmp/check-borrowed
```
