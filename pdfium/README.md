# MarkI PDFium

这是一个独立的 Kotlin/Native 只读 PDF 渲染模块。支持 macOS ARM64、Windows x64 和 Linux x64。它和 MarkI 的界面框架各自构建，能单独使用。

- 只需要窗口、控件或画布时，沿用原来的 MarkI 依赖。Core 不编译此模块，也不打包或加载 PDFium。
- 新应用可用 `Pdfium.load` 显式加载指定的原生库，再打开文档。库不可用时可关闭 PDF 入口。
- 已有 PDFium 宿主可用 `Pdfium.attach` 复用同一个运行库和页面，直接填充宿主的像素。宿主管理队列、文档和页面缓存、选择、可编辑批注与保存。

## 按需接入

在应用的 `settings.gradle.kts` 中加入第二个组合构建。目录与 [MarkI 的源码接入](../README.md#在另一个应用里使用)相同，固定到同一个提交。

```kotlin
includeBuild("vendor/mark-one-kt/pdfium")
```

在应用的 `build.gradle.kts` 中给需要 PDF 的原生目标增加依赖。图形界面继续使用原有的 MarkI 依赖。

```kotlin
kotlin {
    sourceSets {
        nativeMain.dependencies {
            implementation("io.github.hshevin:mark-one-kt-pdfium:0.1.0-SNAPSHOT")
        }
    }
}
```

模块不下载原生库，不要求 PDFium 头文件或导入库。应用选择与目标架构匹配的 `libpdfium.dylib`、`pdfium.dll` 或 `libpdfium.so`。请从受控的安装目录传入可信的绝对库路径，不从输入文档或当前工作目录查找动态库。已有宿主不需要再带第二份库。

## 应用自己打开 PDF

下例在调用方的串行 PDF 队列执行。屏幕上的渲染结果可按需保留，页面数量和索引以文档为准，第一页为 0。示例只取第一页。

```kotlin
import io.github.hshevin.marki.pdf.*

fun firstPage(library: String, file: String): ByteArray? {
    val engine = Pdfium.load(library) ?: return null
    return engine.use {
        it.open(file).use { doc ->
            require(doc.pageCount > 0)
            val page = doc.pageSize(0)
            val height = (800 * page.height / page.width).toInt().coerceAtLeast(1)
            doc.render(0, PdfTile(width = 800, height = height))
        }
    }
}
```

- `load` 适用于由本模块独占初始化和销毁的场景。库缺失、相对路径或缺少需要的符号时返回 `null`。符号存在无法证明宿主已经初始化 PDFium，宿主应明确选择借用模式。
- `open(path, password)` 接受 UTF-8 文件路径和可选密码。打不开文件时抛出 `PdfException`，可通过 `code` 区分文件、格式和密码错误。调用方负责在文档使用期间保持原件稳定。
- 一个进程内共用一个绑定，可打开多个文档。先关文档，再关绑定。重复关闭安全。用 `use` 确保异常时也释放资源。请在同一串行队列调用所有 PDFium API，包括宿主已有的调用。模块会拒绝并发或重入，不会替应用调度线程。
- `pageSize` 使用 PDF 点。输出按从上到下的 BGRx 字节排列，第四字节忽略。普通 `render` 分配一份连续的字节数组。需要直接写到已有的缓冲区时使用 `renderInto`。

## 已有阅读器借用页面

宿主初始化完 PDFium 后，调用一次 `Pdfium.attach()` 并复用结果。macOS 和 Linux 从进程可见的符号解析，Windows 使用已加载的 `pdfium.dll`。若宿主私有加载了库或存在多个版本，使用 `Pdfium.attach(module)`，传入与这张页面相同的 `dlopen` 句柄或 `HMODULE`。找不到符号时返回 `null`，可以沿用原来的路径。此模式不加载库，也不调用初始化、销毁或卸载函数。宿主卸载库前先关闭借用绑定。

下例的 `page` 是宿主仍然持有的有效 `FPDF_PAGE`。应当在宿主隐藏已接管批注的作用域内调用，作用域结束后由宿主正常恢复批注。页面、库和输出缓冲区都必须在调用期间保持有效。

```kotlin
import io.github.hshevin.marki.pdf.*
import kotlinx.cinterop.*

@OptIn(ExperimentalForeignApi::class)
fun paintPart(
    engine: Pdfium, page: COpaquePointer, base: CPointer<UByteVar>,
    stride: Int, capacity: Int, w: Int, h: Int,
    x: Int, y: Int, wide: Int, high: Int, turn: Int,
) {
    val tile = PdfTile(w, h, pageWidth = wide, pageHeight = high,
        x = x, y = y, quarterTurns = turn, flags = PdfTile.ANNOTATIONS)
    engine.renderBorrowed(page, tile, base, stride, capacity)
}
```

- `w` 和 `h` 是目标区域的物理像素尺寸。`base` 从目标区域左上角开始，按四字节对齐。`stride` 是两行起点之间的字节数。传入从这个地址起实际还可写的 `capacity`，至少为 `(h - 1) * stride + w * 4`。调用方须保证指针及容量真实有效。模块仅把目标区域填白，保留相邻像素。
- `wide` 和 `high` 是旋转后完整页面的像素尺寸。`x` 和 `y` 表示整页左上角相对图块的坐标，裁切时通常为负。`turn` 是顺时针旋转的四分之一圈数，取 0 至 3。默认绘制 PDF 批注，传入 `flags = 0` 可省略。请勿设置反转字节序的标志。
- 借用调用只在本次绘制中创建并销毁临时 `FPDF_BITMAP`，不另开文档、不关闭页面或保存指针。接口使用外部内存，避免中间的 RGBA 数组。具体显示后端仍可能需要拷贝或上传像素。

## 与通用绘图结合

以下适用于已有 `RasterImage.fromNative` 的 MarkI 绘图版本。仅作应用侧适配，可选模块本身不依赖绘图版本。图像可以交给界面线程绘制，最后一次使用后关闭。

```kotlin
import io.github.hshevin.marki.*
import io.github.hshevin.marki.pdf.*
import kotlinx.cinterop.ExperimentalForeignApi

@OptIn(ExperimentalForeignApi::class)
fun PdfDocument.image(index: Int, tile: PdfTile): RasterImage =
    RasterImage.fromNative(tile.width, tile.height, RasterFormat.BGRX) { pixels, stride ->
        renderInto(index, tile, pixels, stride, stride * tile.height)
    }
```

## 验证

从 MarkI 仓库根目录使用 JDK 21。以下示例以 Mac 为例，Linux 和 Windows 可换用 `linuxX64Test` 或 `mingwX64Test`。未提供原生库时只运行参数和可选性测试。显式启用后，测试需要真实 PDFium，缺少原生库会失败。

```sh
./gradlew -p pdfium macosArm64Test
export MARKI_PDFIUM=/absolute/path/to/libpdfium.dylib
export MARKI_TEST_PDF="$PWD/pdfium/src/withPdfiumTest/sample.pdf"
./gradlew -p pdfium -PwithPdfiumTests macosArm64Test --rerun-tasks
./gradlew -p pdfium/checks linkDebugExecutableMacosArm64
pdfium/checks/build/bin/macosArm64/debugExecutable/PdfConsumer.kexe
pdfium/checks/build/bin/macosArm64/debugExecutable/PdfConsumer.kexe "$MARKI_PDFIUM" "$MARKI_TEST_PDF"
```

[独立消费端](checks/src/nativeMain/kotlin/consumer/Main.kt)只依赖公开接口。测试样本是两页无文字的几何图形，第一页有可选显示的批注。[渲染测试](src/withPdfiumTest/kotlin/PdfiumTest.kt)还检查公开和私有句柄的借用、关闭顺序、旋转、负偏移与带行填充的子区域。

## 来源与分发

绑定按 PDFium 的[公开 C 接口](https://pdfium.googlesource.com/pdfium/+/refs/heads/main/public/fpdfview.h)编写，保留 [PDFium 许可](LICENSE-PDFium)。测试使用 pypdfium2 5.16.0 所带的 PDFium 161.0.8216.0。仓库不含 PDFium 二进制。随应用提供库时，请同时携带所选构建的 PDFium 及其第三方声明。
