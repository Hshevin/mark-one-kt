package io.github.hshevin.marki.webview

internal const val ADDRESS_LIMIT = 4096
private const val HTML_LIMIT = 1024 * 1024
private val label = Regex("[a-z0-9](?:[a-z0-9-]{0,61}[a-z0-9])?")

/** Accept one unambiguous DNS spelling. There is no wildcard, suffix or implicit port matching. */
internal fun canonicalHost(input: String): String? {
    if (input.length !in 1..253 || input.any { it.code > 127 }) return null
    val host = input.lowercase()
    val parts = host.split('.')
    if (parts.size < 2 || !parts.all(label::matches) || parts.last().first() !in 'a'..'z') return null
    // A document origin is never an eligible network origin.
    if (parts.last() == "invalid" || parts.last() == "localhost") return null
    return host
}

internal fun permittedUrl(input: String, hosts: Set<String>): String? {
    if (input.length !in 9..ADDRESS_LIMIT || !input.startsWith("https://", ignoreCase = true)) return null
    if (input.any { it.code !in 33..126 || it in "\\\"<>\u0060{}|^" }) return null
    val end = input.indexOfAny(charArrayOf('/', '?', '#'), 8).let { if (it < 0) input.length else it }
    val host = canonicalHost(input.substring(8, end).removeSuffix(":443")) ?: return null
    if (host !in hosts) return null
    val tail = input.substring(end)
    val result = "https://$host" + (if (tail.startsWith('/')) tail else "/$tail")
    return result.takeIf { it.length <= ADDRESS_LIMIT }
}

internal fun requireText(input: String, bytes: Int) {
    require(input.length <= bytes && '\u0000' !in input &&
        input.encodeToByteArray(throwOnInvalidSequence = true).size <= bytes) { "Invalid or oversized WebView input" }
}

private val elements = setOf(
    "p", "div", "main", "section", "article", "header", "footer", "aside", "span", "br", "hr",
    "h1", "h2", "h3", "h4", "h5", "h6", "strong", "b", "em", "i", "s", "u", "mark", "small", "sub", "sup",
    "code", "pre", "kbd", "samp", "blockquote", "ol", "ul", "li", "dl", "dt", "dd", "figure", "figcaption",
    "table", "caption", "thead", "tbody", "tfoot", "tr", "th", "td",
)
private val skipped = setOf("script", "style", "template", "iframe", "noscript", "object", "svg", "math")

/**
 * Emit only structural tags from the table above. No input tag, attribute or raw-text block is
 * copied. Even an unmatched quote or a browser-specific parser recovery can only change the text.
 */
internal fun localDocument(input: String): String {
    requireText(input, HTML_LIMIT)
    val body = StringBuilder()
    var title = ""
    var i = 0
    while (i < input.length) {
        if (input[i] != '<') {
            body.append(input[i++])
            continue
        }
        if (input.startsWith("<!--", i)) {
            val end = input.indexOf("-->", i + 4)
            if (end < 0) break
            i = end + 3
            continue
        }
        var name = i + 1
        val closing = input.getOrNull(name) == '/'
        if (closing) name++
        if (input.getOrNull(name)?.lowercaseChar()?.let { it in 'a'..'z' || it == '!' } != true) {
            body.append("&lt;")
            i++
            continue
        }
        var j = name
        while (j < input.length && !input[j].isWhitespace() && input[j] !in "/>") j++
        val tag = input.substring(name, j).lowercase()
        i = afterTag(input, j)
        if (tag in elements) {
            body.append(if (closing) "</" else "<").append(tag).append('>')
        } else if (!closing && (tag == "title" || tag in skipped)) {
            val end = input.indexOf("</$tag", i, ignoreCase = true)
            if (end < 0) break
            if (tag == "title" && title.isEmpty())
                title = input.substring(i, minOf(i + 512, end)).replace("<", "&lt;")
            i = afterTag(input, end + 2 + tag.length)
        }
    }
    return """<!doctype html><html><head><meta charset="utf-8">
        |<meta http-equiv="Content-Security-Policy" content="default-src 'none'; base-uri 'none'; form-action 'none'; object-src 'none'; frame-src 'none'; connect-src 'none'; script-src 'none'; style-src 'unsafe-inline'">
        |<meta name="referrer" content="no-referrer"><title>$title</title>
        |<style>:root{color-scheme:light dark}body{font:16px/1.5 system-ui;margin:1em;overflow-wrap:anywhere}pre{white-space:pre-wrap}th,td{padding:.25em;border:1px solid currentColor}</style>
        |</head><body>""".trimMargin() + body + "</body></html>"
}

private fun afterTag(input: String, start: Int): Int {
    var quote = ' '
    var i = start
    while (i < input.length) {
        val c = input[i++]
        if (quote != ' ') {
            if (c == quote) quote = ' '
        } else if (c == '>') return i
        else if (c == '"' || c == '\'') quote = c
    }
    return i
}
