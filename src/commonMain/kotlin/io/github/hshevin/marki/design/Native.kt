package io.github.hshevin.marki.design

import io.github.hshevin.marki.*
import io.github.hshevin.marki.spi.*

private val defaultNativeFallback: (NativeViewState) -> String = NativeViewState::explanation

/** 在布局内放置真实平台子视图。为无宿主、无法创建及暂时不能合成的情况提供替代说明。自定义说明在屏外也可能求值。 */
fun Ui.nativeView(
    id: String, name: String, host: NativeViewHost, size: Size = Size(height = 180.0),
    subject: String? = null, fallback: (NativeViewState) -> String = defaultNativeFallback,
) {
    val key = ids[id]
    require(name.isNotBlank())
    val face = theme.type.body
    add(Node(key, "NativeView", theme, size, measure = {
        Extent(theme.sizes.field, theme.sizes.control, theme.sizes.minField)
    }, draw = { _, box, _ ->
        // Always offer the native attachment, including when it becomes COVERED. Only the
        // placeholder is optional. A retained exit image still needs its full fallback.
        val result = scene.nativeView(key, name, host, box, subject)
        val fill = paintsBox(box)
        // Only the built-in explanation is known to fit the ordinary ink guard. A custom
        // callback can return stacked marks, or defer to an equally unbounded name.
        if ((result != NativeViewState.VISIBLE || scene.recordingLayer) &&
            (fill || fallback !== defaultNativeFallback || paintsLabel(box, face))) {
            val state = if (result == NativeViewState.VISIBLE) NativeViewState.PREVIEW else result
            val description = fallback(state).ifBlank { name }
            val palette = theme.palette
            ink {
                if (fill) outlined(box, palette.surface, palette.outline, theme.shape.corner, theme.shape.border)
                label(key, description, box.outset(-theme.space.sm), face, palette.muted,
                    palette.surface, Overflow.ELLIPSIS, center = true)
            }
            if (fill && result != NativeViewState.VISIBLE && scene.describing) {
                scene.describe(ControlInfo(key, box, name, Role.STATUS, value = description, subject = subject))
            }
        }
    }))
}

private fun NativeViewState.explanation() = when (this) {
    NativeViewState.PREVIEW -> DesignStrings.nativePreview.text
    NativeViewState.TRANSFORMED -> DesignStrings.nativeTransformed.text
    NativeViewState.COVERED -> DesignStrings.nativeCovered.text
    NativeViewState.UNAVAILABLE -> DesignStrings.nativeUnavailable.text
    NativeViewState.CLOSED -> DesignStrings.nativeClosed.text
    else -> DesignStrings.nativePreparing.text
}
