package io.github.hshevin.marki.webview

import kotlin.test.*

class PolicyTest {
    private val hosts = setOf("example.org", "www.example.org")

    @Test fun exactHostsOnly() {
        assertEquals("https://example.org/", permittedUrl("HTTPS://ExAMPle.Org:443", hosts))
        assertEquals("https://www.example.org/?q=a%20b#title", permittedUrl("https://www.example.org?q=a%20b#title", hosts))
        for (address in listOf(
            "http://example.org", "ftp://example.org", "file:///etc/passwd", "about:blank",
            "javascript:1", "blob:https://example.org/a", "data:text/html,x", "//example.org",
            "https://example.org.evil.test", "https://notexample.org", "https://sub.example.org",
            "https://example.org.", "https://example.org:0443", "https://example.org:8443",
            "https://example.org@else.test", "https://evil@example.org", "https://example.org\\@test",
            "https://example.org%2f.test", "https://example.org?x=\n", "https://example.org/ x",
            "https://example。org", "https://example.org/" + "x".repeat(4096),
        )) assertNull(permittedUrl(address, hosts), address)
        for (host in listOf("*", "*.example.org", "example.org.", "-x.test", "example..org", "a-.test",
            "127.0.0.1", "127.1", "[::1]", "localhost", "a.localhost", "a.marki.invalid", "example.org:443"))
            assertNull(canonicalHost(host), host)
    }

    @Test fun noRawAttributesOrActiveContent() {
        val doc = localDocument("""
            <html><title>A &amp; B</title><h1 id=test>Header</h1>
            <script src="https://bad.example/">window.open('/')</script>
            <meta http-equiv=refresh content="1;url=file:///etc/passwd">
            <iframe srcdoc="<script>go()</script>">nested</iframe>
            <svg><foreignObject>blocked</foreignObject></svg>
            <style>@import 'http://bad.example';</style>
            <a href='javascript:run()'>link</a><p onmouseover=run()>visible</p>
            <img src=x onerror="bad > code"><form action='file:'><input></form>
            <b onclick="unclosed > <img src=x>
        """.trimIndent())
        assertTrue(doc.contains("<title>A &amp; B</title>"))
        assertTrue(doc.contains("<h1>Header</h1>"))
        assertTrue(doc.contains("link<p>visible</p>"))
        for (fragment in listOf("javascript:", "file:", "bad.example", "window.open", "run()", "<img",
            "<script", "<input", "onerror", "blocked", "unclosed", "nested", "refresh", "id=test", "<svg"))
            assertFalse(doc.contains(fragment), fragment)
        assertContains(doc, "default-src 'none'")
        assertContains(doc, "script-src 'none'")
        assertContains(doc, "connect-src 'none'")
    }

    @Test fun malformedMarkupStillUsesOnlyTheFixedVocabulary() {
        val doc = localDocument("2 < 4 <<img onerror=x><B CLASS=x>hi</b><i/x=1>i</i>" +
            "<title><img src=x></title><ScRiPt>draft</SCRIPT><p id=q>bye</p><!--<img>")
        assertContains(doc, "&lt; 4 &lt;<b>hi</b><i>i</i>")
        assertContains(doc, "<title>&lt;img src=x></title>")
        assertContains(doc, "<p>bye</p>")
        assertFalse(doc.contains("<img"))
        assertFalse(doc.contains("draft"))
        assertFailsWith<IllegalArgumentException> { localDocument("a\u0000b") }
        assertFailsWith<IllegalArgumentException> { localDocument("汉".repeat(350000)) }
    }

    @Test fun structuredMessagesAreLengthBoundedAndKeepAllTextOutOfCode() {
        val kinds = mutableSetOf("ack")
        val script = TrustedScript("void 0", kinds) {}
        kinds += "other"
        for (value in listOf("", "🍎中e\u0301'\n\\</script>", "x".repeat(4096))) {
            val message = WebMessage("ack", value)
            assertEquals(message, script.receive(message.wire()))
            assertTrue(message.wire().matches(Regex("ack:[0-9a-f]*")))
        }
        for (wire in listOf("ack", "other:0001", "ack:0", "ack:0000", "ack:00xx", "ack:dc00", "ack:d800",
            "ack:d8000061", ":0001", "ack:0001:0002", "ack:" + "0020".repeat(4097)))
            assertNull(script.receive(wire))
        for (type in listOf("", "*", "x y", "X".repeat(49), "t'")) {
            assertFailsWith<IllegalArgumentException> { TrustedScript("ok", setOf(type)) {} }
            assertFailsWith<IllegalArgumentException> { WebMessage(type, "ok") }
        }
        for (payload in listOf("\u0000", "\uD800", "\uDC00", "a".repeat(4097)))
            assertFailsWith<IllegalArgumentException> { WebMessage("ack", payload) }
        assertFailsWith<IllegalArgumentException> { TrustedScript("x".repeat(65537), setOf("ok")) {} }
    }
}
