package io.github.hshevin.marki.design

import io.github.hshevin.marki.*

/** 在当前页面的锚点旁展示可滚动内容。anchor 相对页面视口，支持零面积的点。actions 固定在标题与关闭按钮之间。点击外侧或按 Esc 请求关闭。 */
fun Ui.anchoredPopup(
    id: String, open: Boolean, title: String, anchor: Rect, width: Double = 340.0,
    maxHeight: Double = 444.0, subject: String? = null, initialFocus: TextField? = null,
    restoreFocus: TextField? = null, actions: Ui.() -> Unit = {}, onDismiss: () -> Unit, content: Ui.() -> Unit,
) {
    require(anchor.w >= 0 && anchor.h >= 0 && anchor.right.isFinite() && anchor.bottom.isFinite())
    require(maxHeight.isFinite() && maxHeight > 0)
    dialog(id, open, title, width, subject, initialFocus, restoreFocus, dismissOnOutside = true,
        enter = fadeIn(0), exit = fadeOut(0), actions = actions, onDismiss = onDismiss, content = content)
    val plan = registry.dialog ?: return
    if (plan.action.id == ids[id]) registry.dialog = plan.copy(placement = PopupPlacement(anchor, maxHeight))
}

/** 保留已有签名及位置参数。 */
public fun Ui.anchoredPopup(
    id: String, open: Boolean, title: String, anchor: Rect, width: Double = 340.0,
    maxHeight: Double = 444.0, subject: String? = null, initialFocus: TextField? = null,
    restoreFocus: TextField? = null, onDismiss: () -> Unit, content: Ui.() -> Unit,
) = anchoredPopup(
    id, open, title, anchor, width, maxHeight, subject, initialFocus, restoreFocus,
    actions = {}, onDismiss = onDismiss, content = content,
)

internal class PopupPlacement(private val anchor: Rect, val maxHeight: Double) {
    fun place(area: Rect, margin: Double, gap: Double, width: Double, height: Double): Rect {
        val below = anchor.bottom + gap
        val above = anchor.top - gap - height
        val y = when {
            below + height <= area.h - margin -> below
            above >= margin -> above
            area.h - anchor.bottom >= anchor.top -> below
            else -> above
        }
        fun fit(value: Double, end: Double) = value.coerceIn(margin, maxOf(margin, end - margin))
        return Rect(fit(anchor.x, area.w - width), fit(y, area.h - height), width, height)
    }
}
