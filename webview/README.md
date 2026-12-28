# MarkI WebView

在 [NativeViewHost](../docs/native-views.md) 的矩形区域里显示系统网页控件。适合离线说明、阅读页和限定站点的静态内容。只有引入 `marki-webview` 的程序才需要浏览器适配代码。Core、Gallery、普通窗口的构建不包含此模块。

从仓库根目录运行 `./marki components --optional` 和 `./marki docs WebView --json`。Windows 使用 `.\marki.cmd`。参数、默认值和示例直接来自[公开声明](src/commonMain/kotlin/io/github/hshevin/marki/webview/WebView.kt)和[独立消费程序](checks/src/commonMain/kotlin/checks/Main.kt)。[生成的组件参考](../docs/design/components/WebView.md)也可离线查阅。

## 在应用中使用

让框架和可选模块固定到同一个 Git 提交。消费端的 `settings.gradle.kts` 引用同一份源码。

```kotlin
includeBuild("vendor/mark-one-kt")
includeBuild("vendor/mark-one-kt/webview")
```

在 `build.gradle.kts` 的 `commonMain.dependencies` 中添加 `implementation("io.github.hshevin:marki-webview:0.1.0-SNAPSHOT")`。该模块通过 `api` 导出 MarkI。组合构建的完整例子见[工程设置](checks/settings.gradle.kts)和[目标配置](checks/build.gradle.kts)。

```kotlin
import io.github.hshevin.marki.*
import io.github.hshevin.marki.design.*
import io.github.hshevin.marki.webview.*

fun main() {
    val design = DesignSystem()
    runWebWindow(design.options("org.example.reader", "阅读器", 720, 480)) { window ->
        val reader = WebViewState("<title>说明</title><h1>欢迎</h1><p>这是离线内容。</p>")
        val content = design.content(window) {
            column("page", padding = Space.LG, size = Size(weight = 1.0)) {
                val page = reader.snapshot
                text("status", page.error ?: page.title.ifEmpty { page.phase.name })
                button("reload", "重新加载") { reader.reload() }
                webView("help", reader, "帮助正文", Size(weight = 1.0, minHeight = 120.0))
            }
        }
        object : WindowContent by content {
            override fun closed() {
                reader.close()
                content.closed()
            }
        }
    }
}
```

使用 `runWebWindow` 启动独立窗口。已有宿主可用 `withWebViewSupport { … }` 包围**整个 UI 事件循环**，在创建窗口和绑定无障碍提供程序前进入。Windows 的 WebView2 需要 [STA 线程和消息循环](https://learn.microsoft.com/en-us/microsoft-edge/webview2/concepts/threading-model)。宿主已采用不兼容的 COM 初始化模式时，框架保留其设置并报告不可用。其他平台沿用现有事件循环。准备线程及创建 `WebViewState` 均不启动浏览器。

每个区域在 UI 线程持有一份状态。声明时读取 `snapshot`，在事件里发起导航。首次在真实窗口挂载时创建引擎，预览和离屏帧只调用 `fallback`。同页重绘、调整大小与密度会复用原生实例。弹窗遮挡和不支持的变换会临时隐藏它。移除声明或跨窗移动会释放旧控件，下次挂载重新加载当前页。保留应用模型，页面内部的滚动位置和选择可能变化。

## 导航、状态和关闭

| 操作 | 约定 |
| --- | --- |
| `loadHtml(html, script = null)` | 提交本地字符串。默认不带脚本。 |
| `openHttps(url)` | 仅在地址和应用决策都允许时排入新访问。返回值表示是否接受操作，加载结果看 `snapshot`。 |
| `goBack()`、`goForward()` | 最近 12 项，按本地静态文档或 HTTPS 地址重建。历史不保存脚本和消息处理器。 |
| `reload()`、`stop()` | 重试或重新装入当前页，或停止待加载、正在加载的页面。显式重载本地脚本会使用新来源和新消息通道。 |
| `requestFocus()`、`returnFocus()` | 页面就绪后请求焦点，或把键盘交还外层。普通字段继续使用 `window.focus(field)`。 |
| `close()` | 结束当前会话并清空历史。可重复调用，关闭后不得重新挂载同一状态。 |

`snapshot` 提供 `title`、`address`、`canGoBack`、`canGoForward`、`phase`、`error` 和 `notice`。本地页的 `address` 为 `null`。`PENDING` 等待挂载，`LOADING` 等待引擎，`READY` 可以交互，`STOPPED` 已停止，`UNAVAILABLE` 表示运行库或所需策略接口不可用，`FAILED` 表示这次加载失败，`CLOSED` 表示永久关闭。单独的 `viewState` 反映承载区域。不可用和错误状态都可用 `reload()` 重试。WebView2 能自行重启的 GPU 或实用程序进程退出会进入 `notice`，浏览器与主渲染进程故障会结束当前访问，见[官方进程事件说明](https://learn.microsoft.com/en-us/microsoft-edge/webview2/concepts/process-related-events)。

## 内容策略

本地输入上限为 1 MiB UTF-8。按[排版标签清单](src/commonMain/kotlin/io/github/hshevin/marki/webview/Policy.kt)重建文档，保留标题、段落、列表、表格、强调和代码块等结构。忽略属性、脚本、样式块、表单、链接目标、图片地址、嵌入框架及跳转指令。应用如需显示图片，可在旁边使用 `Canvas.image`。引擎加载生成的文档时还设置内容安全策略和原生拦截规则。未经允许的子资源、任意本地文件、自动重定向、新窗口、权限请求和下载均被拒绝。

HTTPS 默认关闭。只接受列出的完整 ASCII DNS 主机和标准 HTTPS 端口，地址最长 4096 字符。不接受通配符、带账号的地址、IP 字面量和非标准端口。页面导航、历史和重载都会重新核实应用决策。收到文档内的主框架链接时，先取消引擎的自动导航，再把合规的目标交给应用。外部页面没有本地消息通道，禁用网页脚本，限制额外资源。依赖 JavaScript、外部样式或重定向的站点可能无法使用。

```kotlin
val reader = WebViewState(allowedHosts = setOf("docs.example.org")) { address ->
    address == "https://docs.example.org/help"
}
// 在用户事件中调用
reader.openHttps("https://docs.example.org/help")
```

### 仅给可信的本地代码开通消息

从应用自身提供固定脚本。不要拼入文档、下载内容或用户数据。把动态值放在 `WebMessage` 里。页面只能用 `marki.post({type, value})` 发送，用 `marki.onMessage(handler)` 接收。不要把页面消息直接当成系统指令、文件路径或 URL。

```kotlin
val reader = WebViewState()
val script = TrustedScript(
    source = """
        marki.onMessage(message => {
            if (message.type === 'heading') document.querySelector('h1').textContent = message.value;
        });
        marki.post({type: 'ready', value: 'ok'});
    """.trimIndent(),
    incomingTypes = setOf("ready"),
) { message ->
    if (message.type == "ready" && message.value == "ok") {
        reader.postMessage(WebMessage("heading", "章节一"))
    }
}
reader.loadHtml("<h1>载入中</h1>", script)
```

脚本上限 64 KiB UTF-8。消息仅含两个字符串字段。类型用 ASCII 字母开头，后续可用字母、数字、点、下划线和连字符，最长 48 个字符。应用接收的类型需逐项声明，最多 64 个。值最多 4096 个 UTF-16 单元，拒绝 NUL 和未配对代理项。传给页面的动态值经过十六进制编码。仅当前本地页可以收发。每次访问生成独立的内部来源，核对页面、主框架或隔离脚本环境，并在切页、卸载、报错或关闭时停止旧回调。激活回调可立即换页或关闭窗口。消息用于短通知，队列有上限，请勿用来传输文件。

## 平台和部署

| 平台 | 依赖和行为 |
| --- | --- |
| macOS ARM64 | macOS 12 起使用系统 WKWebView、独立非持久数据存储和受控的脚本环境。先编译[内容规则](https://developer.apple.com/documentation/webkit/wkcontentruleliststore)，再由[导航代理](https://developer.apple.com/documentation/webkit/wknavigationdelegate)核对访问。 |
| Windows x64 | 仅在可选 Windows 构建时读取 [Microsoft.Web.WebView2 1.0.2903.40](https://www.nuget.org/packages/Microsoft.Web.WebView2/1.0.2903.40) 的 SDK。运行时从应用目录加载 x64 Loader，使用已安装的共享 Runtime 和 InPrivate 控件。需要 `ICoreWebView2_22` 等策略接口。参见[分发说明](https://learn.microsoft.com/en-us/microsoft-edge/webview2/concepts/distribution)和[安全建议](https://learn.microsoft.com/en-us/microsoft-edge/webview2/concepts/security)。 |
| Linux x64 | GTK 3。首次创建时动态加载 `libwebkit2gtk-4.1.so.0` 及所需符号，使用独立临时上下文、内容过滤、[导航决策](https://webkitgtk.org/reference/webkit2gtk/2.42.5/signal.WebView.decide-policy.html)和[权限拦截](https://webkitgtk.org/reference/webkit2gtk/2.42.5/signal.WebView.permission-request.html)。需要完整的系统 WebKitGTK 4.1 运行环境，包括其进程沙箱、用户命名空间和系统调用过滤支持。 |

构建不会安装系统依赖或随程序附带 Chromium。缺少引擎、必要接口或内容规则时显示替代状态，禁止绕过权限检查继续加载。Linux 上即使能打开库文件，残缺的系统包或内核缺少沙箱支持也可能让系统引擎启动失败。不要用关闭沙箱的方式部署。

## 在仓库根目录验证

使用 JDK 21 和[平台工具链](../README.md#运行示例)。下列命令只构建所选目标。默认运行使用离线说明页，只有显式加 `--example` 才请求示例站点。日常交互无需任何参数。

```sh
./gradlew -p webview macosArm64Test
./gradlew -p webview/checks linkDebugExecutableMacosArm64
webview/checks/build/bin/macosArm64/debugExecutable/WebConsumer.kexe --smoke

./gradlew -p webview linuxX64Test
./gradlew -p webview/checks linkDebugExecutableLinuxX64
GDK_SCALE=1 webview/checks/build/bin/linuxX64/debugExecutable/WebConsumer.kexe --smoke
GDK_SCALE=2 webview/checks/build/bin/linuxX64/debugExecutable/WebConsumer.kexe --smoke
```

Windows 使用 PowerShell。可选模块首次在线构建会下载对应版本的 NuGet 包并验证 SHA-256。离线时给两条 Gradle 命令传 `-PwebView2Sdk=已下载的包的绝对路径`。校验值固定在[构建脚本](build.gradle.kts)。分发体验程序时保留 Loader 和对应许可。

```powershell
.\gradlew.bat -p webview mingwX64Test
.\gradlew.bat -p webview/checks linkDebugExecutableMingwX64
$bin = "webview\checks\build\bin\mingwX64\debugExecutable"
Copy-Item webview\build\webview2\1.0.2903.40\WebView2Loader.dll $bin
Copy-Item webview\build\webview2\1.0.2903.40\LICENSE.txt "$bin\WebView2-LICENSE.txt"
& "$bin\WebConsumer.exe" --smoke
```

- [公共测试](src/commonTest/kotlin/io/github/hshevin/marki/webview)覆盖域名决策、HTML 重建、消息结构、值长度、历史、重入和关闭。
- [真实窗口验证](checks/src/commonMain/kotlin/checks/WebProbe.kt)的 `--smoke` 要求真实可用的引擎。检查标题、布局变化、焦点与字段切换、模态遮挡、可信脚本、双向消息、回调中同步换页、丢弃旧消息、卸载重建和关闭。若测试运行库缺失，把 `--smoke` 换为 `--missing`，验证错误说明和一次显式重试。两种结果分别记录。
- [回环 HTTPS 验证](checks/loopback.py)只在隔离测试环境使用。预先将 `web.marki.test` 和 `outside.marki.test` 解析到 `127.0.0.1`，使用该测试环境已信任、覆盖这两个名称的临时证书。运行 `python3 checks/loopback.py /path/to/WebConsumer.kexe /path/to/cert.pem /path/to/key.pem`，工作目录为本模块。夹具只绑定回环 443 端口，启动[策略探针](checks/src/commonMain/kotlin/checks/PolicyProbe.kt)。期望只收到主页、重定向入口和下载入口三个请求，均不带上一页 Cookie。重定向目标、图片、样式、脚本请求、子框架和弹出窗口都不能发出额外请求。夹具本身不更改系统证书、主机名映射或代理设置。
