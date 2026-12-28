package io.github.hshevin.marki.webview

import io.github.hshevin.marki.*
import io.github.hshevin.marki.design.*
import kotlin.test.*

class StateTest {
    @Test fun offlinePreviewAnnouncesItsFallbackAndDoesNotCreateAnEngine() {
        val theme = Theme(false)
        val ui = UiState()
        val state = WebViewState("<title>Unavailable in a snapshot</title>")
        try {
            offscreen(280, 180) { canvas ->
                val scene = Scene(canvas, theme.palette.colors(), 1.0, mutableListOf(), null, null)
                val nodes = scene.describeControls {
                    ui.paint(scene, Rect(0.0, 0.0, 280.0, 180.0), theme) {
                        webView("help", state, "Documentation", Size(height = 128.0)) { page, host ->
                            assertEquals(WebPhase.PENDING, page.phase)
                            assertEquals(NativeViewState.PREVIEW, host)
                            "Offline preview"
                        }
                    }
                }
                assertEquals(Role.STATUS, nodes.single().role)
                assertEquals("Offline preview", nodes.single().value)
            }.close()
            assertEquals(NativeViewState.DETACHED, state.viewState)
        } finally { ui.clear(); state.close() }
    }

    @Test fun constructionAndVisitsAreLazyAndTheApplicationMayOnlyNarrowPolicy() {
        val hosts = mutableSetOf("EXAMPLE.ORG")
        val decisions = mutableListOf<String>()
        val view = WebViewState(allowedHosts = hosts) { decisions += it; !it.endsWith("/no") }
        hosts.add("example.test")
        assertFalse(view.openHttps("https://example.test"))
        assertFalse(view.openHttps("file:///x"))
        assertFalse(view.openHttps("https://example.org/no"))
        assertEquals(listOf("https://example.org/no"), decisions)
        assertNull(view.snapshot.address)
        assertFalse(view.snapshot.canGoBack)
        assertTrue(view.openHttps("https://EXAMPLE.ORG:443"))
        assertEquals("https://example.org/", view.snapshot.address)
        assertEquals(WebPhase.PENDING, view.snapshot.phase)
        assertEquals(NativeViewState.DETACHED, view.viewState)
        assertFalse(view.requestFocus())
        assertFalse(view.postMessage(WebMessage("wait", "not ready")))
        assertTrue(view.goBack())
        assertNull(view.snapshot.address)
        assertTrue(view.goForward())
        assertTrue(view.reload())
        assertEquals(4, decisions.size)
        view.close()
    }

    @Test fun historyIsBoundedAndNeverReusesAnOldHost() {
        val view = WebViewState()
        val old = view.host
        repeat(20) { assertTrue(view.loadHtml("<p>$it</p>")) }
        assertEquals(NativeViewState.CLOSED, old.state)
        repeat(11) { assertTrue(view.goBack()) }
        assertFalse(view.goBack())
        assertTrue(view.snapshot.canGoForward)
        assertTrue(view.loadHtml("replacement"))
        assertFalse(view.goForward())
        view.stop()
        assertEquals(WebPhase.STOPPED, view.snapshot.phase)
        assertTrue(view.reload())
        assertEquals(WebPhase.PENDING, view.snapshot.phase)
        view.close()
        view.close()
        assertEquals(WebPhase.CLOSED, view.snapshot.phase)
        assertEquals(NativeViewState.CLOSED, view.viewState)
        assertFalse(view.reload())
        assertFalse(view.goBack())
        assertFalse(view.goForward())
        assertFalse(view.loadHtml("closed"))
    }

    @Test fun navigationCanBeRefusedAgainAndCanSynchronouslyClose() {
        var permitted = true
        val view = WebViewState(allowedHosts = setOf("example.org")) { permitted }
        assertTrue(view.openHttps("https://example.org/first"))
        assertTrue(view.loadHtml("second"))
        permitted = false
        assertFalse(view.goBack())
        assertNull(view.snapshot.address)
        view.close()
        lateinit var closing: WebViewState
        closing = WebViewState(allowedHosts = setOf("example.org")) {
            assertFalse(closing.loadHtml("reentrant"))
            closing.close()
            true
        }
        assertFalse(closing.openHttps("https://example.org"))
        assertEquals(WebPhase.CLOSED, closing.snapshot.phase)
    }
}
