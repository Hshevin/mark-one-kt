package io.github.hshevin.marki

/** A native filter with one preferred extension and optional aliases, without dots or wildcards. */
class SaveFileType(val name: String, vararg extensions: String) {
    val extensions = extensions.map { it.lowercase() }.distinct()
    init {
        require(name.isNotBlank() && '\u0000' !in name)
        require(this.extensions.isNotEmpty() && this.extensions.all { extension ->
            extension.isNotEmpty() && extension.all { it in 'a'..'z' || it in '0'..'9' }
        }) { "Expected file extensions such as png or jpg" }
    }
}

/** The exact type instance supplied by the application. Its zero-based index is independent of the suffix. */
class SaveFileSelection internal constructor(val path: String, val type: SaveFileType?, val typeIndex: Int?)

/** Clean a display title for use as one suggested basename. Never apply this to a filesystem path. */
fun suggestedFileName(title: String): String {
    val cleaned = buildString {
        for (ch in title) {
            if (length >= 240) break
            append(if (ch.isISOControl() || ch in "<>:\"/\\|?*") '_' else ch)
        }
    }.trim().trimEnd('.', ' ').ifEmpty { "Untitled" }
    val stem = cleaned.substringBefore('.').trimEnd().uppercase()
    val reserved = stem in setOf("CON", "PRN", "AUX", "NUL", "CONIN$", "CONOUT$") ||
        (stem.length == 4 && (stem.startsWith("COM") || stem.startsWith("LPT")) && stem.last() in "123456789¹²³")
    // Leave space for an extension and avoid splitting a surrogate pair at the byte limit.
    val name = if (reserved) "_$cleaned" else cleaned
    val bytes = name.encodeToByteArray()
    if (bytes.size <= 220) return name
    var end = 220
    while ((bytes[end].toInt() and 0xc0) == 0x80) end--
    return bytes.decodeToString(0, end).trimEnd('.', ' ').ifEmpty { "Untitled" }
}

/** Choose a destination only. The host owns the write and rechecks its business target. */
class SaveFileOptions(
    val title: String, suggestedName: String, types: List<SaveFileType> = emptyList(),
) {
    /** Optional absolute directory hint. An unavailable location can be ignored by the native panel. */
    var initialDirectory: String? = null
        private set

    constructor(title: String, suggestedName: String, types: List<SaveFileType> = emptyList(), initialDirectory: String?) :
        this(title, suggestedName, types) {
        if (initialDirectory != null) {
            require('\u0000' !in initialDirectory && (initialDirectory.startsWith("/") || initialDirectory.startsWith("\\\\") ||
                initialDirectory.length >= 3 && initialDirectory[0].isLetter() && initialDirectory[1] == ':' &&
                initialDirectory[2] in "/\\")) { "Expected an absolute directory" }
        }
        this.initialDirectory = initialDirectory
    }

    internal fun selection(path: String, index: Int): SaveFileSelection {
        val type = types.getOrNull(index)
        return SaveFileSelection(path, type, index.takeIf { type != null })
    }

    val types = types.toList()
    val suggestedName: String
    internal val initialType: Int

    init {
        require(this.types.distinctBy { it.name }.size == this.types.size) { "Give each format a distinct name" }
        require(title.isNotBlank() && '\u0000' !in title)
        require(suggestedName.isNotBlank() && suggestedName != "." && suggestedName != ".." &&
            suggestedName.none { it == '/' || it == '\\' || it == ':' || it.isISOControl() }) {
            "Supply a file name, without a directory"
        }
        val suffix = suggestedName.substringAfterLast('.', "").lowercase()
        initialType = this.types.indexOfFirst { suffix in it.extensions }.coerceAtLeast(0)
        this.suggestedName = if (this.types.isEmpty()) suggestedName else nameFor(suggestedName, initialType)
    }

    internal fun nameFor(name: String, index: Int): String {
        val target = types[index].extensions
        val suffix = name.substringAfterLast('.', "").lowercase()
        if (suffix in target) return name
        val stem = if (types.any { suffix in it.extensions }) name.substringBeforeLast('.') else name.trimEnd('.')
        return "$stem.${target.first()}"
    }
}
