package io.github.hshevin.marki

/** Normalize common OS spellings without consulting a fixed list of languages. */
internal fun languageTag(value: String): String? {
    val raw = value.trim()
    val parts = raw.substringBefore('@').substringBefore('.').lowercase().split('-', '_').toMutableList()
    val language = parts.first()
    if (language == "posix" || (language == "x" && parts.size < 2) ||
        (language != "x" && (language.length !in 2..8 || language.any { it !in 'a'..'z' })) ||
        parts.any { part -> part.length !in 1..8 || part.any { it !in 'a'..'z' && it !in '0'..'9' } }) return null
    if (language == "x") return parts.joinToString("-")
    val script = when (raw.substringAfter('@', "").lowercase()) {
        "latin", "latn" -> "latn"
        "cyrillic", "cyrl" -> "cyrl"
        else -> null
    }
    if (script != null && parts.getOrNull(1)?.length != 4) parts.add(1, script)
    for (i in 1..parts.lastIndex) {
        val part = parts[i]
        if (part.length == 1) {
            if (i == parts.lastIndex) return null
            break // Extensions and private use retain lowercase, including two-letter subtags.
        }
        if (part.all { it in 'a'..'z' }) parts[i] = when (part.length) {
            4 -> part.replaceFirstChar { it.uppercaseChar() }
            2 -> part.uppercase()
            else -> part
        }
    }
    return parts.joinToString("-")
}

internal fun requireLanguageTag(value: String) = requireNotNull(languageTag(value)) { "Invalid language tag: $value" }

/** Exact regional resources win. Never substitute simplified Chinese for a traditional request. */
internal fun candidates(tag: String): List<String> {
    val parts = tag.split('-')
    if (parts.first() == "x") return listOf(tag)
    val base = parts.takeWhile { it.length != 1 }
    val result = linkedSetOf(tag)
    if (base.first() == "zh") {
        val region = base.firstOrNull { it.length == 2 && it != "zh" || it.length == 3 && it.all(Char::isDigit) }
        val script = base.firstOrNull { it.length == 4 && it.first().isUpperCase() }
        val implied = if (region in listOf("TW", "HK", "MO")) "Hant" else "Hans"
        val writing = script ?: implied
        if (base.size > 1) result += base.joinToString("-")
        if (region != null) {
            result += "zh-$writing-$region"
            if (writing == implied) result += "zh-$region"
        }
        result += "zh-$writing"
        if (writing == "Hans") result += "zh"
    } else {
        for (size in base.size downTo 1) result += base.take(size).joinToString("-")
    }
    return result.toList()
}
