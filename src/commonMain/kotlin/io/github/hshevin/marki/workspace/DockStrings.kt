package io.github.hshevin.marki

object DockStrings {
    private fun resource(id: String) = LocalizedString(
        "marki.dock.$id", dockTranslations.getValue("en").getValue(id),
        dockTranslations.mapValues { (_, texts) -> texts.getValue(id) },
    )

    val panels = resource("panels")
    val left = resource("left")
    val right = resource("right")
    val top = resource("top")
    val bottom = resource("bottom")
    val reorder = resource("reorder")
    val merge = resource("merge")
    val free = resource("free")
    val expand = resource("expand")
    val collapse = resource("collapse")
    val moveGroup = resource("moveGroup")
    val selectDrag = resource("selectDrag")
    val move = resource("move")
    val options = resource("options")
    val tabHint = resource("tabHint")
    val closeHint = resource("closeHint")
    val select = resource("select")
    val resize = resource("resize")
    val resizeFloating = resource("resizeFloating")
    val show = resource("show")
    val reset = resource("reset")
    val floatPanel = resource("floatPanel")
    val detach = resource("detach")
    val adjust = resource("adjust")
    val mergeWith = resource("mergeWith")
    val all = resource("all")
    val previous = resource("previous")
    val next = resource("next")
    val splitRight = resource("splitRight")
    val splitBelow = resource("splitBelow")
    val increaseWidth = resource("increaseWidth")
    val decreaseWidth = resource("decreaseWidth")
    val increaseHeight = resource("increaseHeight")
    val decreaseHeight = resource("decreaseHeight")
    val moveLeft = resource("moveLeft")
    val moveRight = resource("moveRight")
    val moveUp = resource("moveUp")
    val moveDown = resource("moveDown")
    val wider = resource("wider")
    val narrower = resource("narrower")
    val taller = resource("taller")
    val shorter = resource("shorter")
    val separate = resource("separate")
    val panel = resource("panel")
    val widenPane = resource("widenPane")
    val narrowPane = resource("narrowPane")
    val raisePane = resource("raisePane")
    val lowerPane = resource("lowerPane")

    /** Stable resource keys and their default texts, for application-provided translations. */
    val entries = listOf(
        panels, left, right, top, bottom, reorder,
        merge, free, expand, collapse, moveGroup, selectDrag,
        move, options, tabHint, closeHint, select, resize,
        resizeFloating, show, reset, floatPanel, detach, adjust,
        mergeWith, all, previous, next, splitRight, splitBelow,
        increaseWidth, decreaseWidth, increaseHeight, decreaseHeight, moveLeft, moveRight,
        moveUp, moveDown, wider, narrower, taller, shorter,
        separate, panel, widenPane, narrowPane, raisePane, lowerPane,
    )
}
