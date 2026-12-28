package checks

import io.github.hshevin.marki.*
import io.github.hshevin.marki.design.*
import io.github.hshevin.marki.webview.*

internal const val hostile = """
    <title>Static</title><h1>Safe</h1><p>offline</p>
    <script>document.title='wrong'; window.open('https://example.org/')</script>
    <base href="file:///"><img src="file:///not-a-real-file" onerror="document.title='image'">
    <link rel="stylesheet" href="https://example.org/style">
    <meta http-equiv=refresh content="0;url=https://example.org/">
    <iframe src="https://example.org/"></iframe><form action="https://example.org/"></form>
"""

private const val program = """
    if (document.title !== 'Static' || document.querySelector('img, iframe, link, base, form, script') ||
        document.querySelector('h1').textContent !== 'Safe') throw new Error('unexpected document');
    if (marki.post({type: 'other', value: 'x'}) ||
        marki.post({type:'ready', value: true}) ||
        marki.post({type:'ready', value:'extra', extra:1}) ||
        marki.post({type:'ready', value:'!'.repeat(4097)})) throw new Error('invalid message accepted');
    marki.onMessage(message => {
        if (message.type === 'echo') {
            marki.post({type:'reply', value: message.value});
            marki.post({type:'reply', value: 'stale'});
        }
    });
    marki.post({type:'ready', value:'ok'});
"""

internal class WebProbe(private val missing: Boolean) {
    var mounted by stateOf(true)
    var narrow by stateOf(false)
    var modal by stateOf(false)
    private var step = 0
    private var messages = 0
    private var completed = false
    private val text = "中文 😃 '\"\\\n</script>"

    fun start(window: Window, note: TextField, reader: WebViewState) {
        val bridge = TrustedScript(program, setOf("ready", "reply")) { message ->
            messages++
            when (messages) {
                1 -> {
                    check(message == WebMessage("ready", "ok"))
                    check(reader.postMessage(WebMessage("echo", text)))
                }
                2 -> {
                    check(message == WebMessage("reply", text))
                    check(reader.loadHtml("<title>After</title><p>after navigation</p>"))
                    check(!reader.postMessage(WebMessage("echo", "late")))
                }
                else -> error("Message survived a visit")
            }
        }
        var last = -1
        var waits = 0
        var diagnostic: String? = null
        fun tick() {
            val page = reader.snapshot
            if (diagnostic != page.notice) {
                diagnostic = page.notice
                if (diagnostic != null) println("web engine notice $diagnostic")
            }
            if (last != step) {
                println("web step=$step phase=" + page.phase + " focus=" + reader.focused + " editor=" + window.isEditing)
                last = step
                waits = 0
            }
            if (step in 1..5 && !missing && ++waits == 80) {
                println("web focus timeout step=$step host=" + reader.viewState + " focus=" + reader.focused +
                    " editor=" + window.isEditing)
                window.requestClose()
                return
            }
            if (missing) {
                if (page.phase == WebPhase.UNAVAILABLE) {
                    check(!reader.requestFocus() && page.error != null)
                    println("unavailable " + page.error)
                    if (step == 0) {
                        step++
                        check(reader.reload())
                    } else {
                        completed = true
                        window.requestClose()
                        return
                    }
                }
            } else if (page.phase == WebPhase.FAILED || page.phase == WebPhase.UNAVAILABLE) {
                println("web failed step=$step $page")
                window.requestClose()
                return
            } else when (step) {
                0 -> if (page.phase == WebPhase.READY && page.title == "Static") {
                    check(!reader.openHttps("file:///not-a-real-file"))
                    check(!reader.openHttps("https://example.org/denied"))
                    check(!reader.postMessage(WebMessage("echo", "early")))
                    check(reader.requestFocus())
                    step++
                }
                1 -> if (reader.focused) { narrow = true; step++ }
                2 -> if (reader.focused) { modal = true; step++ }
                3 -> if (reader.viewState == NativeViewState.COVERED) {
                    check(!reader.focused && !reader.requestFocus())
                    modal = false
                    step++
                }
                4 -> if (reader.viewState == NativeViewState.VISIBLE) {
                    check(reader.requestFocus())
                    window.focus(note)
                    step++
                }
                5 -> if (window.isEditing) {
                    check(!reader.focused && reader.requestFocus() && !window.isEditing)
                    reader.returnFocus()
                    check(reader.loadHtml(hostile, bridge))
                    step++
                }
                6 -> if (page.phase == WebPhase.READY && page.title == "After") {
                    check(messages == 2 && reader.goBack())
                    step++
                }
                7 -> if (page.phase == WebPhase.READY && page.title == "Static") {
                    check(!reader.postMessage(WebMessage("echo", "history")))
                    check(reader.goForward())
                    step++
                }
                8 -> if (page.phase == WebPhase.READY && page.title == "After") { mounted = false; step++ }
                9 -> if (reader.viewState == NativeViewState.DETACHED) { mounted = true; step++ }
                10 -> if (page.phase == WebPhase.READY && page.title == "After") {
                    check(reader.reload())
                    step++
                }
                11 -> if (page.phase == WebPhase.READY && page.title == "After") {
                    check(messages == 2)
                    completed = true
                    window.requestClose()
                    return
                }
            }
            window.after(80, ::tick)
        }
        window.after(120, ::tick)
        window.after(80000) {
            println("web timeout step=$step host=" + reader.viewState + " " + reader.snapshot)
            window.requestClose()
        }
    }

    fun verify() {
        println("web missing=$missing completed=$completed step=$step messages=$messages")
        check(completed)
    }
}
