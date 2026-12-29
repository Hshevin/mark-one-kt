# 系统打印

`Window.print` 让用户在系统面板选择打印机、纸张和页码。应用负责分页与页面内容，框架负责把页面送给系统。只需原有 MarkI 依赖。示例使用合成数据，不读取文件，也不依赖 PDFium。

## 提交一份文档

在按钮、菜单或快捷键回调里创建文档快照，给每页绘制独立的内容。[MarkI Notes 的分页示例](../sample/src/commonMain/kotlin/sample/PrintExample.kt) 按可打印高度分配行数并画出页眉、正文和原始页码。通过「打印分页示例」可在系统面板检查纸张并取消。

```kotlin
import io.github.hshevin.marki.*

fun printCards(window: Window, titles: List<String>, report: (PrintResult) -> Unit): Boolean {
    val snapshot = titles.toList()
    val job = PrintDocument("Cards", paper = PrintPaper.A4, paginate = { snapshot.size }) { page, canvas ->
        val box = page.layout.printable.outset(-18.0)
        val ink = Rgba(30, 48, 63)
        canvas.text(snapshot[page.number - 1], box, 22.0, ink, true, true)
        canvas.text("${page.number} / ${page.count}", box.copy(y = box.bottom - 16, h = 16.0),
            11.0, ink, false, true)
    }
    return window.print(job, report)
}
```

- 与文件面板共用窗口的排队保护。窗口已关闭或正在选择文件、打印时返回 `false`，没有回调。返回 `true` 表示请求已经排队，系统面板在事件返回后打开。窗口关闭后丢弃排队请求和迟到的结果。
- 在 UI 线程同步分页、绘制，不要阻塞等待后台任务。把数据和图片的使用期限覆盖到操作结束。宿主若允许关闭窗口，还需在关闭时释放自己持有的资源。不要留存页面的 `Canvas`，不要依赖绘制次数、页序或页面之间的绘图状态。
- `PrintResult.Submitted` 表示系统已接收，设备的最终交付由打印系统负责。用户取消或在渲染回调中调用 `page.cancel()` 会得到 `Cancelled`。设备和设置不可用、页数无效或回调抛错时得到 `Failed`。应用异常保存在 `cause`。应用决定如何记录和显示错误。取消不能撤回已经送达设备的纸张。

## 纸张、边距和范围

- `paper` 可建议 A4、Letter、Legal 或 A3，`landscape` 可建议横向或纵向。留空使用平台默认值。系统面板与设备可以调整建议值。用 `PrintLayout.paper` 和 `printable` 的实测尺寸分页，原点是纸张左上角，向右、向下为正，每英寸 72 磅。可打印区域已限制在纸张内，绘制时自动裁剪。希望留更多白边时用 `printable.outset(-margin)`。
- `paginate` 返回完整文档页数，必须大于零。文档的 `pages = 2..5` 选取原文第 2 至 5 页。若原文只有 4 页，则此次任务有 3 页，系统面板的第 1 页对应原文第 2 页。没有交集会报告错误。渲染收到的 `page.number` 从 1 开始，`page.count` 始终是完整文档的总页数。
- macOS 使用私有 NSPrintInfo、NSPrintPanel 和 NSPrintOperation。GTK 3 使用 GtkPrintOperation 和 Cairo，未提供硬件边距时采用页面设置中的边距。Windows 使用 PrintDlgW 及 GDI，根据设备 DPI、物理偏移和可打印像素换算。Windows 每次栅格化一页，白底，目标 300 dpi，超大纸张会降低分辨率。系统页码输入框受 Win32 的 16 位范围限制。框架不设默认打印机，不保存打印偏好。

## 不接触真实打印机的测试

[公共测试](../src/commonTest/kotlin/io/github/hshevin/marki/PrintingTest.kt) 验证分页、非连续调用、纸张裁剪、取消、错误和过期画布。三端主循环测试验证排队互斥、窗口关闭与回调。[隔离输出测试](../src/nativeTest/kotlin/io/github/hshevin/marki/PrintFileTest.kt) 只在指定空目录时生成输出。macOS 的 Core Graphics PDF 目标、GTK 的导出模式和 Windows 的增强型图元文件 DC 均不打开打印机。测试分别请求横向 Letter 原文第 2 和 3 页、主动取消及渲染抛错。

```sh
./gradlew :linkDebugTestMacosArm64
mkdir -p tmp
MARKI_PRINT_TEST_DIR="$(mktemp -d "$PWD/tmp/print.XXXXXX")" \
  build/bin/macosArm64/debugTest/test.kexe '--ktest_filter=*PrintFileTest.*:*PrintingTest.*:*MainLoopTest.printing*'
```

Linux 使用 `linkDebugTestLinuxX64` 和 `linuxX64/debugTest/test.kexe`，在私有 Xvfb 下运行。Windows 使用 `linkDebugTestMingwX64` 和 `mingwX64/debugTest/test.exe`，以 `MARKI_PRINT_TEST_DIR` 指向新建的空目录。上述文件验证不覆盖原生打印机选择、驱动、队列或物理输出。

### GTK 的方向与边距

GTK 3 的整页宽高已经跟随方向。[页面设置](https://github.com/GNOME/gtk/blob/3.24.38/gtk/gtkprintcontext.c#L301-L344)和 [CUPS 的硬件边距](https://github.com/GNOME/gtk/blob/3.24.38/modules/printbackends/cups/gtkprintbackendcups.c#L6535-L6570)按物理纸边提供，MarkI 将其换算到当前页的坐标。横向的左、上边分别取原纸的下、左边。反向的设备旋转由 GTK 负责。应用直接使用回调给出的矩形。

[四向回归](../src/linuxX64Test/print-margins.c) 在 GTK 3 的导出模式比较系统自动留边、MarkI 整页回退和模拟硬件边距三种画法。用 37、11、53、23 磅的左、上、右、下边距逐项核对可打印矩形及 Cairo 设备落点。横向 Letter 应得到 `Rect(23.0, 37.0, 758.0, 522.0)`。在 Linux 上运行以下命令，输出保留在新目录中。

```sh
mkdir -p tmp
out=$(mktemp -d "$PWD/tmp/gtk-print.XXXXXX")
cc -Isrc/nativeInterop/cinterop src/linuxX64Test/print-margins.c $(pkg-config --cflags --libs gtk+-3.0) -lm -o "$out/check"
(cd "$out" && xvfb-run -a ./check)
```

## 自建窗口

[原生父窗口绑定](save-file.md#应用自管的原生窗口) 提供相同的 `dialogs.print(document) { result -> … }`。同一父窗口的保存和打印请求互斥。关闭父窗口或绑定后不再回调，后续打印页也会停止。AppKit 在 macOS 14 起把打印面板作为父窗口的表单显示，较老版本使用应用模态面板。

```kotlin
val dialogs = nativeDialogs(parent) // 窗口创建时绑定一次
// 「另存为」事件
dialogs.chooseSaveDestination(options) { choice -> choice?.let { saveCopy(it.path, it.type) } }
// 「打印」事件
dialogs.print(PrintDocument("Cards", paginate = { cards.size }) { page, canvas ->
    drawCard(cards[page.number - 1], canvas, page.layout.printable)
}) { result -> report(result) }
```

两段事件代码分别在用户操作时执行。保存、打印通过同一绑定异步返回。按钮可根据返回的布尔值处理窗口忙碌或已关闭的情况。

[独立 GTK 宿主测试](../checks/consumer/src/linuxX64Test/kotlin/consumer/GtkDialogsTest.kt) 在私有英文 Xvfb 环境中，以 `MARKI_TEST_PRINT_DIR` 指定新建空目录的绝对路径。测试在本进程只加载 GTK 文件后端，核对父窗口、虚拟设备、输出 URI 和 PDF 格式后才确认。它通过公开入口选取原文四页中的第 2 和第 3 页，分别画红色和蓝色标记，并验证同窗互斥及销毁后丢弃排队任务。另设 `MARKI_TEST_SAVE_DIR` 可以验证选择第二种 PDF 和取消保存。

## Windows 长文档

**提交前先固定文档快照。** 用户在送印期间仍可操作父窗口，例如修改正文、切换标签或关闭文档。分页和每次绘制都应读取提交时的同一份数据。将图片等资源保留到最后一次使用，避免回调重新查找当前标签或读取仍在编辑的文档。

用户确认后，进度窗显示本次选取范围的当前页和总页数。点「取消」、按 Esc 或关闭进度窗会请求停止。窗口消息在分页后、每页之间和等候驱动时处理。同一父窗口不能再次开启保存或打印，嵌套消息也不能在同一 UI 线程启动另一次系统打印。文档快照需能跨越这些消息处理，父窗口关闭后不会继续请求新页或通知宿主。

GDI 的建单、送页、结束和中止在单独的工作线程执行。每次只借用当前页位图，驱动退出后才释放。正在进行的驱动调用可能延迟停止，已经发送的页不能撤回。应用的分页和绘制仍在 UI 线程。分页应尽量简短。若单页渲染很慢，可在绘制批次之间调用 `page.checkCancelled()`，让 Windows 处理消息并在必要时中止本页。检查期间可能收到关窗消息，不能继续使用已释放的业务对象。

[Windows 进度测试](../src/mingwX64Test/kotlin/io/github/hshevin/marki/WinPrintProgressTest.kt) 使用上文的临时目录和私有显示环境，模拟 200 页任务，在第二页点击原生按钮、关闭父窗或显式检查取消。仅使用增强型图元文件，不打开打印机。文件测试不能代表真实驱动的阻塞或中止时延。
