package io.github.hshevin.marki

object MarkIStrings {
    private fun resource(id: String) = LocalizedString(
        "marki.core.$id", coreTranslations.getValue("en").getValue(id),
        coreTranslations.mapValues { (_, texts) -> texts.getValue(id) },
    )

    val closeMenu = resource("closeMenu")
    val scrollBar = resource("scrollBar")
    val closeNamed = resource("closeNamed")
    val open = resource("open")
    val save = resource("save")
    val printing = resource("printing")
    val cancel = resource("cancel")
    val replace = resource("replace")
    val overwrite = resource("overwrite")
    val close = resource("close")
    val quit = resource("quit")
    val edit = resource("edit")
    val undo = resource("undo")
    val redo = resource("redo")
    val cut = resource("cut")
    val copy = resource("copy")
    val paste = resource("paste")
    val selectAll = resource("selectAll")

    /** Stable resource keys and their default texts, for application-provided translations. */
    val entries = listOf(
        closeMenu, scrollBar, closeNamed, open, save, printing,
        cancel, replace, overwrite, close, quit, edit,
        undo, redo, cut, copy, paste, selectAll,
    )
}
