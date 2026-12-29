package io.github.hshevin.marki.design

import io.github.hshevin.marki.*

object DesignStrings {
    private fun resource(id: String) = LocalizedString(
        "marki.design.$id", designTranslations.getValue("en").getValue(id),
        designTranslations.mapValues { (_, texts) -> texts.getValue(id) },
    )

    val selectItem = resource("selectItem")
    val noData = resource("noData")
    val vertical = resource("vertical")
    val horizontal = resource("horizontal")
    val pageScroll = resource("pageScroll")
    val row = resource("row")
    val expanded = resource("expanded")
    val collapsed = resource("collapsed")
    val level = resource("level")
    val sortAscending = resource("sortAscending")
    val sortDescending = resource("sortDescending")
    val sortReset = resource("sortReset")
    val description = resource("description")
    val collapse = resource("collapse")
    val expand = resource("expand")
    val empty = resource("empty")
    val editable = resource("editable")
    val editCell = resource("editCell")
    val hex = resource("hex")
    val red = resource("red")
    val green = resource("green")
    val blue = resource("blue")
    val alpha = resource("alpha")
    val tooSmall = resource("tooSmall")
    val current = resource("current")
    val preview = resource("preview")
    val colorPreview = resource("colorPreview")
    val invalidHex = resource("invalidHex")
    val invalidChannel = resource("invalidChannel")
    val confirm = resource("confirm")
    val nativePreview = resource("nativePreview")
    val nativeTransformed = resource("nativeTransformed")
    val nativeCovered = resource("nativeCovered")
    val nativeUnavailable = resource("nativeUnavailable")
    val nativeClosed = resource("nativeClosed")
    val nativePreparing = resource("nativePreparing")

    /** Stable resource keys and their default texts, for application-provided translations. */
    val entries = listOf(
        selectItem, noData, vertical, horizontal, pageScroll, row,
        expanded, collapsed, level, sortAscending, sortDescending, sortReset,
        description, collapse, expand, empty, editable, editCell,
        hex, red, green, blue, alpha, tooSmall,
        current, preview, colorPreview, invalidHex, invalidChannel, confirm,
        nativePreview, nativeTransformed, nativeCovered, nativeUnavailable, nativeClosed, nativePreparing,
    )
}
