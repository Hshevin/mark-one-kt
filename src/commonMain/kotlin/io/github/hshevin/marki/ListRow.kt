package io.github.hshevin.marki

class ListRow(
    val id: String, val name: String, val enabled: Boolean = true, val hint: String? = null,
    val subject: String? = null, val choose: () -> Unit,
)
