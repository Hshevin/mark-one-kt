<!-- 由 ./marki generate 从公开 API 和独立消费端生成 -->
# WebView · 网页视图（可选）

在有名称的原生区域显示静态 HTML 或明确允许的 HTTPS 页面。离屏预览不创建浏览器。

```kotlin
fun Ui.webView(
    id: String, state: WebViewState, name: String = "网页", size: Size = Size(height = 300.0),
    fallback: (WebSnapshot, NativeViewState) -> String = ::webViewFallback,
)
```

| 参数 | 类型 | 默认值 |
| --- | --- | --- |
| `id` | `String` | 必填 |
| `state` | `WebViewState` | 必填 |
| `name` | `String` | `"网页"` |
| `size` | `Size` | `Size(height = 300.0)` |
| `fallback` | `(WebSnapshot, NativeViewState) -> String` | `::webViewFallback` |

## 独立模块

[接入、运行库和安全边界](../../../webview/README.md)

```kotlin
expect fun <T> withWebViewSupport(run: () -> T): T

fun runWebWindow(options: WindowOptions, create: (Window) -> WindowContent)

enum class WebPhase { PENDING, LOADING, READY, STOPPED, UNAVAILABLE, FAILED, CLOSED }

data class WebSnapshot(
    val phase: WebPhase, val address: String? = null, val title: String = "",
    val error: String? = null, val canGoBack: Boolean = false, val canGoForward: Boolean = false,
    val notice: String? = null,
)

class WebViewState(
    html: String = "",
    script: TrustedScript? = null,
    allowedHosts: Set<String> = emptySet(),
    private val decideNavigation: (String) -> Boolean = { true },
)

data class WebMessage(val type: String, val value: String)

class TrustedScript(
    internal val source: String,
    incomingTypes: Set<String>,
    internal val onMessage: (WebMessage) -> Unit,
)
```

## 可编译用例

```kotlin
import io.github.hshevin.marki.*
import io.github.hshevin.marki.design.*
import io.github.hshevin.marki.webview.*

fun Ui.exampleWebView(reader: WebViewState) {
    val page = reader.snapshot
    row("navigation") {
        button("back", "后退", enabled = page.canGoBack) { reader.goBack() }
        button("forward", "前进", enabled = page.canGoForward) { reader.goForward() }
        button("refresh", "重新加载") { reader.reload() }
        button("local", "另一页") { reader.loadHtml("<title>第二页</title><h2>第二页</h2><p>已更换文档。</p>") }
    }
    text("status", page.error ?: page.title.ifEmpty { page.phase.name })
    webView("reader", reader, "阅读区", Size(weight = 1.0, minHeight = 128.0))
}
```

用 runWebWindow 在创建窗口前准备 Windows 线程。保留同一份 WebViewState，关闭窗口时调用 close()。脚本只接受来自应用的可信源码。

```sh
./gradlew -p webview/checks linkDebugExecutableMacosArm64
webview/checks/build/bin/macosArm64/debugExecutable/WebConsumer.kexe --smoke
```

[实现](../../../webview/src/commonMain/kotlin/io/github/hshevin/marki/webview/WebView.kt#L208) · [消费端用例](../../../webview/checks/src/commonMain/kotlin/checks/Main.kt#L13) · [组件索引](README.md) · [接入指南](../README.md)
