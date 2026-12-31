package io.github.hshevin.marki.design

import io.github.hshevin.marki.*

/** A single card for both placements. Reserve the scrollbar inside the body only. */
internal class DialogPanel(ids: UiIds, private val theme: Theme) {
    private val padding = theme.space.lg
    private val gap = theme.space.md
    var bar = 0.0
    private val row = Group(Axis.HORIZONTAL, Align.CENTER, theme.space.sm, 0.0, wrap = true).policy
    val heading = Node(ids["heading"], "Row", theme, Size.Natural, Group(LayoutPolicy { scope ->
        if (scope.count == 2) row.measure(scope) else measureActions(scope)
    }))
    val body = Node(ids["content"], "Column", theme, Size.Natural,
        Group(Axis.VERTICAL, Align.STRETCH, gap, 0.0))
    private val view: Group = Group(LayoutPolicy { scope ->
        val natural = scope.measure(0, (scope.width - bar).coerceAtLeast(0.0))
        LayoutResult(natural, 0.0) { place(0, 0.0, -offset()) }
    })
    val viewport = Node(ids["viewport"], "ScrollArea", theme, Size.Natural, view).apply { append(body) }
    private fun offset() = view.scroll?.scroll?.offset ?: 0.0

    private val spacing get() = if (body.childCount == 0) 0.0 else gap
    val minimum get() = heading.height + spacing + minOf(body.height, theme.sizes.row) + 2 * theme.space.xs
    private fun inset(height: Double) = ((height - heading.height - spacing - minOf(body.height, theme.sizes.row)) / 2)
        .coerceIn(0.0, padding)
    private fun visible(height: Double) = (height - heading.height - spacing - 2 * inset(height)).coerceAtLeast(0.0)

    val card = Node(ids["panel"], "Panel", theme, Size.Natural, Group(LayoutPolicy { scope ->
        val inner = (scope.width - 2 * padding).coerceAtLeast(0.0)
        val header = scope.measure(0, inner)
        val content = if (scope.count == 1) 0.0 else scope.measure(1, inner)
        LayoutResult(header + spacing + content + 2 * padding) {
            val top = inset(height)
            place(0, padding, top)
            if (count > 1) place(1, padding, top + header + gap, visible(height))
        }
    }), draw = { _, at, _ ->
        ink {
            outlined(at, theme.palette.surface, theme.palette.divider, theme.shape.panel, theme.shape.border)
            if (view.scroll != null) {
                val y = heading.bounds.bottom + gap / 2
                fill(Rect(heading.bounds.x, y, heading.bounds.w, theme.shape.border), theme.palette.divider)
            }
        }
    })

    fun bind(scroll: ScrollState, action: DialogAction, height: Double) {
        scroll.layout(body.height, visible(height))
        if (scroll.maximum > 0) {
            view.scroll = ScrollPlan(viewport, action.title, scroll, "${action.id}.scroll", body)
            checkNotNull(viewport.controls).scroll = scroll
        }
    }

    private fun measureActions(scope: LayoutMeasure): LayoutResult {
        val actions = 1 until scope.count
        val used = actions.sumOf(scope::preferredWidth)
        if (used > scope.width) return row.measure(scope)
        val space = minOf(theme.space.sm, (scope.width - used) / actions.count())
        val title = (scope.width - used - space * actions.count()).coerceAtLeast(0.0)
        var tall = scope.measure(0, title)
        for (i in actions) tall = maxOf(tall, scope.measure(i, scope.preferredWidth(i)))
        return LayoutResult(tall) {
            var left = 0.0
            for (i in indices) {
                place(i, left, (height - childHeight(i)) / 2)
                left += childWidth(i) + space
            }
        }
    }
}
