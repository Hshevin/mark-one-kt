package checks

import io.github.hshevin.marki.*
import io.github.hshevin.marki.design.*
import io.github.hshevin.marki.webview.*

private const val site = "https://web.marki.test"
private const val attempts = """
    const blocked = 'https://web.marki.test/unexpected';
    const img = new Image();
    img.src = blocked + '-image';
    document.body.appendChild(img);
    const frame = document.createElement('iframe');
    frame.src = blocked + '-frame';
    document.body.appendChild(frame);
    window.open(blocked + '-popup');
    fetch(blocked + '-fetch').then(
        () => marki.post({type:'probe', value:'unexpected'}),
        () => marki.post({type:'probe', value:'restricted'})
    );
"""

/** Used only with the loopback HTTPS fixture in a disposable test machine. */
internal fun policyProbe() {
    val design = DesignSystem()
    var step = 0
    var done = false
    var restricted = false
    val visits = mutableListOf<String>()
    val script = TrustedScript(attempts, setOf("probe")) {
        check(it.value == "restricted" && !restricted && step == 0)
        restricted = true
    }
    val reader = WebViewState(hostile, script, setOf("web.marki.test")) { url ->
        visits.add(url)
        url != "$site/denied"
    }
    runWebWindow(design.options("org.example.web.policy", "MarkI WebView Policy", 700, 460)) { window ->
        val page = design.content(window) { webView("document", reader, "Document") }
        var previous = WebPhase.PENDING
        fun tick() {
            val current = reader.snapshot
            if (current.phase != previous) {
                println("policy step=$step $current")
                previous = current.phase
            }
            when (step) {
                0 -> if (restricted && current.phase == WebPhase.READY) {
                    check(!reader.openHttps("https://outside.marki.test/disallowed"))
                    check(!reader.openHttps("$site/denied"))
                    check(reader.openHttps("$site/document"))
                    step++
                }
                1 -> if (current.phase == WebPhase.READY && current.title == "Allowed") {
                    check(!reader.postMessage(WebMessage("probe", "remote")))
                    step++
                    window.after(600, ::tick)
                    return
                }
                2 -> {
                    check(current.phase == WebPhase.READY && current.title == "Allowed")
                    check(reader.openHttps("$site/redirect"))
                    step++
                }
                3 -> if (current.phase == WebPhase.FAILED) {
                    check(reader.openHttps("$site/download"))
                    step++
                }
                4 -> if (current.phase == WebPhase.FAILED) {
                    check(reader.loadHtml("<title>Local</title><p>done</p>"))
                    step++
                }
                5 -> if (current.phase == WebPhase.READY && current.title == "Local") {
                    check(visits == listOf("$site/denied", "$site/document", "$site/redirect", "$site/download"))
                    check(!reader.postMessage(WebMessage("probe", "late")))
                    done = true
                    window.requestClose()
                    return
                }
            }
            if (current.phase == WebPhase.UNAVAILABLE ||
                current.phase == WebPhase.FAILED && step !in 3..5) {
                window.requestClose()
                return
            }
            window.after(90, ::tick)
        }
        window.after(200, ::tick)
        window.after(80000) { window.requestClose() }
        page
    }
    reader.close()
    println("policy completed=$done step=$step visits=$visits")
    check(done)
}
