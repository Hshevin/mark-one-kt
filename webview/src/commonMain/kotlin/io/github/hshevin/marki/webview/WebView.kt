package io.github.hshevin.marki.webview

import io.github.hshevin.marki.*
import io.github.hshevin.marki.design.*
import kotlin.uuid.ExperimentalUuidApi
import kotlin.uuid.Uuid

enum class WebPhase { PENDING, LOADING, READY, STOPPED, UNAVAILABLE, FAILED, CLOSED }

/** [address] is null for an app-supplied document. The internal origin never enters history. */
data class WebSnapshot(
    val phase: WebPhase, val address: String? = null, val title: String = "",
    val error: String? = null, val canGoBack: Boolean = false, val canGoForward: Boolean = false,
    val notice: String? = null,
)

private data class Page(val html: String?, val url: String?)
internal enum class WebEvent { READY, TITLE, ERROR, UNAVAILABLE, NAVIGATE, MESSAGE, FOCUS, NOTICE }
internal data class Request(val url: String, val document: String?, val bootstrap: String?)
internal interface Engine : NativeView {
    fun send(wire: String): Boolean
}

internal expect fun createEngine(
    parent: NativeViewParent, request: Request, deliver: (WebEvent, String) -> Unit,
): Engine?

/** Reserve the Windows UI thread's STA before creating any native windows. No engine is started. */
expect fun <T> withWebViewSupport(run: () -> T): T

/** Same event loop as [runWindow], with the Windows thread prepared before the first HWND exists. */
fun runWebWindow(options: WindowOptions, create: (Window) -> WindowContent) =
    withWebViewSupport { runWindow(options, create) }

/**
 * Keep one instance per view on the UI thread. Creating it does not load an engine.
 * [allowedHosts] is an exact list of DNS hosts. [decideNavigation] can further restrict
 * each HTTPS visit, including history traversal and reload, but cannot grant new origins.
 */
class WebViewState(
    html: String = "",
    script: TrustedScript? = null,
    allowedHosts: Set<String> = emptySet(),
    private val decideNavigation: (String) -> Boolean = { true },
) : AutoCloseable {
    private val hosts = allowedHosts.map { requireNotNull(canonicalHost(it)) { "Expected an exact DNS host" } }.toSet()
    private val history = mutableListOf(Page(localDocument(html), null))
    private var index = 0
    private var trusted = script
    private var engine: Engine? = null
    private var active: NativeViewParent? = null
    private val early = mutableListOf<WebMessage>()
    private var deciding = false

    var snapshot by stateOf(WebSnapshot(WebPhase.PENDING))
        private set
    internal var host by stateOf(newHost())
        private set
    val viewState get() = host.state
    val focused get() = host.focused

    private fun newHost() = NativeViewHost { parent -> attach(parent) }

    @OptIn(ExperimentalUuidApi::class)
    private fun attach(parent: NativeViewParent): NativeView? {
        val page = history[index]
        val url = page.url ?: "https://" + Uuid.random().toString() + ".marki.invalid/"
        val request = Request(url, page.html, trusted?.bootstrap(url))
        val child = createEngine(parent, request) { event, value ->
            if (parent === active && parent.attached) deliver(event, value)
        }
        if (child == null) {
            snapshot = snapshot.copy(phase = WebPhase.UNAVAILABLE, error = "系统 WebView 运行库或所需接口不可用")
            return null
        }
        engine = child
        active = parent
        snapshot = snapshot.copy(phase = WebPhase.LOADING, title = "", error = null, notice = null)
        return object : NativeView by child {
            override fun close() {
                if (parent === active) {
                    active = null
                    engine = null
                    early.clear()
                    snapshot = snapshot.copy(phase = WebPhase.PENDING, title = "")
                }
                child.close()
            }
        }
    }

    private fun deliver(event: WebEvent, value: String) {
        when (event) {
            WebEvent.NOTICE -> snapshot = snapshot.copy(notice = value)
            WebEvent.TITLE -> snapshot = snapshot.copy(title = value.take(512))
            WebEvent.READY -> {
                snapshot = snapshot.copy(phase = WebPhase.READY)
                val origin = active
                val pending = early.toList()
                early.clear()
                for (message in pending) {
                    if (active !== origin) break
                    trusted?.onMessage?.invoke(message)
                }
            }
            WebEvent.MESSAGE -> {
                val script = trusted ?: return
                val message = script.receive(value) ?: return
                if (snapshot.phase == WebPhase.READY) script.onMessage(message)
                else if (early.size < 16) early.add(message)
            }
            WebEvent.NAVIGATE -> if (snapshot.address != null) openHttps(value)
            // A delayed GotFocus can be delivered after an editor has already taken focus.
            WebEvent.FOCUS -> if (host.focused) active?.didFocus()
            WebEvent.UNAVAILABLE -> end(WebPhase.UNAVAILABLE, value)
            WebEvent.ERROR -> end(WebPhase.FAILED, value)
        }
    }

    /** Replace the page with a new static document, optionally with its own application script. */
    fun loadHtml(html: String, script: TrustedScript? = null): Boolean {
        if (!canVisit()) return false
        push(Page(localDocument(html), null), script)
        return true
    }

    fun openHttps(url: String): Boolean {
        val address = permittedUrl(url, hosts) ?: return false
        if (!canVisit(address)) return false
        push(Page(null, address), null)
        return true
    }

    private fun canVisit(url: String? = null): Boolean {
        if (deciding || snapshot.phase == WebPhase.CLOSED) return false
        if (url == null) return true
        deciding = true
        val origin = host
        return try {
            decideNavigation(url) && host === origin && snapshot.phase != WebPhase.CLOSED
        } finally { deciding = false }
    }

    private fun push(page: Page, script: TrustedScript?) {
        while (history.lastIndex > index) history.removeAt(history.lastIndex)
        if (history.size == 12) history.removeAt(0)
        history.add(page)
        visit(history.lastIndex, script)
    }

    private fun visit(position: Int, script: TrustedScript?) {
        index = position
        val previous = host
        active = null
        engine = null
        early.clear()
        trusted = script
        host = newHost()
        snapshot = WebSnapshot(WebPhase.PENDING, history[index].url, canGoBack = index > 0,
            canGoForward = index < history.lastIndex)
        previous.close()
    }

    // History keeps only the static document or URL. It never restores a message handler.
    private fun move(position: Int): Boolean {
        if (position !in history.indices || !canVisit(history[position].url)) return false
        visit(position, null)
        return true
    }

    fun goBack(): Boolean = move(index - 1)
    fun goForward(): Boolean = move(index + 1)
    fun reload(): Boolean {
        if (!canVisit(snapshot.address)) return false
        visit(index, trusted)
        return true
    }

    fun stop() {
        if (snapshot.phase == WebPhase.LOADING || snapshot.phase == WebPhase.PENDING) end(WebPhase.STOPPED)
    }

    fun requestFocus(): Boolean = snapshot.phase == WebPhase.READY && host.requestFocus()
    fun returnFocus() = host.returnFocus()

    /** True means submitted to the current local engine. The page may choose to ignore it. */
    fun postMessage(message: WebMessage): Boolean =
        trusted != null && snapshot.phase == WebPhase.READY && engine?.send(message.wire()) == true

    private fun end(phase: WebPhase, reason: String? = null) {
        active = null
        engine = null
        early.clear()
        snapshot = if (phase == WebPhase.CLOSED) WebSnapshot(phase)
            else snapshot.copy(phase = phase, error = reason)
        host.close()
    }

    override fun close() {
        if (snapshot.phase == WebPhase.CLOSED) return
        trusted = null
        history.clear()
        end(WebPhase.CLOSED)
    }
}

/** 在有名称的原生区域显示静态 HTML 或明确允许的 HTTPS 页面。离屏预览不创建浏览器。 */
fun Ui.webView(
    id: String, state: WebViewState, name: String = "网页", size: Size = Size(height = 300.0),
    fallback: (WebSnapshot, NativeViewState) -> String = ::webViewFallback,
) {
    val current = state.snapshot
    nativeView(id, name, state.host, size) { fallback(current, it) }
}

private fun webViewFallback(page: WebSnapshot, state: NativeViewState) = when {
    page.error != null -> page.error
    page.phase == WebPhase.STOPPED -> "已停止加载"
    page.phase == WebPhase.CLOSED -> "网页已关闭"
    state == NativeViewState.PREVIEW -> "预览不加载网页"
    state == NativeViewState.TRANSFORMED || state == NativeViewState.COVERED -> "网页已暂时隐藏"
    state == NativeViewState.UNAVAILABLE -> "系统 WebView 不可用"
    else -> "正在加载网页"
}
