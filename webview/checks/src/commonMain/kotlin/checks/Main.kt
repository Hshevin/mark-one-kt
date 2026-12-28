package checks

import io.github.hshevin.marki.*
import io.github.hshevin.marki.design.*
import io.github.hshevin.marki.webview.*

private const val welcome = """
    <title>MarkI · Offline</title>
    <h1>本地文档</h1><p>这个示例不需要网络。可以切换页面，返回，或把焦点交给下方输入框。</p>
    <ol><li>用系统浏览器控件排版。</li><li>关闭窗口时释放控件。</li></ol>
"""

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

fun main(args: Array<String>) {
    if ("--policy-check" in args) return policyProbe()
    val smoke = "--smoke" in args
    val missing = "--missing" in args
    val probe = if (smoke || missing) WebProbe(missing) else null
    val reader = WebViewState(if (smoke) hostile else welcome, allowedHosts = setOf("example.org")) { url ->
        url == "https://example.org/"
    }
    if ("--example" in args) check(reader.openHttps("https://example.org/"))
    val design = DesignSystem()
    runWebWindow(design.options("org.example.web", "MarkI WebView", width = 704, height = 512)) { window ->
        val note = TextField("note", "笔记")
        val page = design.content(window) {
            column("page", padding = Space.LG, size = Size(weight = 1.0)) {
                if (probe?.mounted != false) exampleWebView(reader)
                if (probe?.narrow == true) text("extra", "Resize")
                textField(note)
            }
            dialog("cover", probe?.modal == true, "模态窗口", onDismiss = { probe?.modal = false }) {
                button("dismiss", "返回") { probe?.modal = false }
            }
        }
        probe?.start(window, note, reader)
        object : WindowContent by page {
            override fun closed() {
                reader.close()
                page.closed()
            }
        }
    }
    check(reader.snapshot.phase == WebPhase.CLOSED && reader.viewState == NativeViewState.CLOSED)
    probe?.verify()
}
