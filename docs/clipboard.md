# 显式复制与粘贴

[Clipboard](../src/commonMain/kotlin/io/github/hshevin/marki/Clipboard.kt) 可以直接接入已有原生窗口。仅在用户点按复制、粘贴或打开粘贴选项时，在 UI 线程发起对应操作。构造对象、绘制界面、聚焦和失焦均不会读写剪贴板。现有 `Window.copy`、`Window.paste` 和宿主文本接口继续可用。

```kotlin
val board = Clipboard.system()
val offered = board.formats()
val result = board.readImage { panelIsOpen && target == currentTarget }
when (result) {
    is ClipboardResult.Success -> result.value.use { image -> drawOnce(image) }
    is ClipboardResult.Failure -> showPasteStatus(result)
}
```

`formats()` 只请求支持的类型集合。`readText()`、`readHtml()`、`readFiles()`、`readImage()` 每次只请求指定内容，直接返回结果。类型查询反映调用时刻，后续粘贴会重新查看当时的剪贴板。若已知要粘贴图片，可直接调用 `readImage()`。不会后台监听、投递延迟读取、自动重试或自动降级到其他内容。

系统供数可能暂时阻塞或运行嵌套事件循环。可向读取传入只检查当前请求的 `active`，宿主撤下对象时让它返回 `false`。MarkI 会放弃过期结果并释放已创建的图片。同一实例正在处理请求时，再入调用返回 `UNAVAILABLE`。GTK 等待目标或内容时若收到所有者变化，当前请求返回 `CHANGED`。如需重新粘贴，由用户再次触发。

## 一次写入多个格式

```kotlin
val content = ClipboardContent(
    text = title,
    html = htmlFragment,
    files = localPaths,
    image = thumbnail,
)
val copied = board.write(content)
```

各格式可单独或组合提供，省略不需要的参数。`files` 有值时提供非空列表。图片写入只借用到返回，调用方可立即关闭原图。GTK 的延迟供数保留独立的格式数据，写入进程应继续运行 GTK 事件循环。读取成功后，宿主独占一张新的 `RasterImage`，最后一次使用后必须 `close()`。加载新图时，旧图仍由应用决定何时释放。参见[编译用例](../checks/design/src/commonMain/kotlin/starter/ClipboardActions.kt)。

- 文本、HTML 和路径不能含 NUL。HTML 按源码传递，框架不渲染内容，不下载、展开或净化链接。
- 文件列表只传递本地绝对路径，不访问文件，不解析符号链接或远程地址。写入时拒绝非本地路径，读入时跳过远程和非文件 URL。普通文本不会自动解释成文件列表。路径是否来自实际可用、可信的本地卷仍由应用判断。
- 输入验证、图片编码和原生数据准备在替换旧内容前完成。若实际系统发布过程中失败，原生平台可能已经替换了部分或全部格式，无法保证跨格式事务回滚。

## 预算与结果

传入 `Clipboard.system(ClipboardLimits(maxPixels = RasterImage.LARGE_IMAGE_PIXELS))` 可以单独提高图片预算。保持默认值即可沿用普通导入的 3,200 万像素限制。

| 参数 | 默认值 | 用途 |
| --- | ---: | --- |
| `maxPixels` | 32,000,000 | 单图最大像素数，可显式提高到 134,217,728 |
| `maxSide` | 32,767 | 单边物理像素数，只可收紧 |
| `maxEncodedBytes` | 128 MiB | 单个压缩图片表示的字节数 |
| `maxTextBytes` | 8 MiB | 文本、HTML、文件列表分别受限，URL 转义和列表分隔也可能计入 |
| `maxFiles` | 4,096 | 文件列表条数 |

图片复用原有受限原生解码器，按尺寸预算检查首帧。Win32 原始 DIB 单独核对头、行距、可用字节、方向、颜色掩码和像素上限。系统可能在交付前先分配原始表示，编码器也可能需要临时存储。以上预算并非进程峰值内存承诺。

| `ClipboardResult.Failure` | 含义 |
| --- | --- |
| `EMPTY` | 未提供所需格式、没有本地文件或没有待写内容。空字符串可作为有效文本 |
| `UNAVAILABLE` | 剪贴板忙、显示不可用、句柄无效或正在重入 |
| `TOO_LARGE` | 超出本实例的预算 |
| `CHANGED` | 请求失效，或原生侧检测到供数期间的内容变更 |
| `FAILED` | 格式损坏、编码不支持、原图已关闭、参数不合法或系统操作失败 |

## 三端入口和边界

- macOS 可传 `macClipboard(pasteboard, limits)`。使用 AppKit 的字符串、HTML、多个 `public.file-url`，图片写 PNG，读 PNG、JPEG、TIFF。使用私有 `NSPasteboard.pasteboardWithUniqueName()` 时由创建方调用 `releaseGlobally()`。
- Windows 可传 `winClipboard(controllerHwnd, limits)`，只借用 UI 线程的有效窗口。在 HWND 销毁前停用该实例。通用入口写入时临时使用自己的隐藏窗口。支持 Unicode 文本、[HTML Format](https://learn.microsoft.com/en-us/windows/win32/dataxchg/html-clipboard-format)、宽字符 CF_HDROP、注册的 PNG 及常用 24/32 位 DIB。发布 PNG 和带明确 alpha 掩码的 CF_DIBV5。无 alpha 掩码的 BI_RGB 保持不透明。已成功[交给系统的内存](https://learn.microsoft.com/en-us/windows/win32/api/winuser/nf-winuser-setclipboarddata)由系统拥有。
- GTK 3 按实际 GDK 显示运行。支持 UTF-8 文本、UTF-8 HTML、`text/uri-list`、PNG 和 JPEG 读取，图片写入 PNG。原生 Wayland 由宿主先取得前台焦点和用户授权，再调用通用入口。X11 或 XWayland 可用 `gtkClipboard(selection, limits)` 指定独立命名选择区。该入口在原生 Wayland 返回不可用。参考 [GTK 等待语义](https://docs.gtk.org/gtk3/method.Clipboard.wait_for_contents.html)和[按需供数](https://docs.gtk.org/gtk3/method.Clipboard.set_with_data.html)。

## 验证

测试过滤器为 `--ktest_filter=*ClipboardTest*:*NativeImageTest*`。macOS 测试只用私有板。Linux 默认用 X11 专用选择区。涉及系统剪贴板的 Win32、GTK 测试必须在可丢弃的独立桌面或虚拟机中显式设置 `MARKI_ISOLATED_CLIPBOARD=1`，否则不会写系统板。另加 `MARKI_CLIPBOARD_STRESS=1` 可验证 8,192 × 4,096 像素图片的默认拒绝、显式放行和最后一像素。不要在用户日常桌面打开系统板测试。
