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

/** Choose a destination only. The host owns the write and rechecks its business target. */
class SaveFileOptions(
    val title: String, suggestedName: String, types: List<SaveFileType> = emptyList(),
) {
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
