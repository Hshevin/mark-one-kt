package io.github.hshevin.marki.design

import io.github.hshevin.marki.Axis

/** 为整个控件组组合进出场。退出时仅保留末帧像素和布局位置，立即移除输入与读屏操作。 */
fun Ui.animatedVisibility(
    id: String, visible: Boolean, enter: MotionEffect = fadeIn(), exit: MotionEffect = fadeOut(),
    animateInitially: Boolean = false, size: Size = Size.Natural, subject: String? = null,
    content: Ui.() -> Unit,
) {
    require(enter.entering && !exit.entering) { "Use an enter effect for enter and an exit effect for exit" }
    registry.recording?.restrict(RegionPolicy.REDRAW_ALL)
    val key = ids[id]
    val timeline = activeTimeline
    val layer = timeline?.track("visibility/$key") { Visibility() }
    val pose = if (timeline == null) null
        else layer!!.resolve(timeline, visible, enter, exit, animateInitially, subject)
    val last = layer?.last
    if (!visible && (pose == null || last == null)) {
        reserve(key, "AnimatedVisibility")
        return
    }
    val node = if (visible) motionGroup(key, "AnimatedVisibility", size)
        else Node(key, "AnimatedVisibility", theme, size, measure = { checkNotNull(last) })
    if (pose != null || subject != null) node.layer = GroupLayer(pose ?: MotionPose.Identity, layer, !visible, subject)
    add(node)
    if (visible) child(node).content()
}

/** 以自定义进度控制整组的透明度、位移、缩放与旋转。透明度为零时组内不接收输入。 */
fun Ui.motionLayer(
    id: String, pose: MotionPose, size: Size = Size.Natural, content: Ui.() -> Unit,
) {
    registry.recording?.restrict(RegionPolicy.REDRAW_ALL)
    val node = motionGroup(ids[id], "MotionLayer", size)
    node.layer = GroupLayer(pose)
    add(node)
    child(node).content()
}

/** 在新旧排版矩形间平滑过渡。按当前宽度重新布局子控件，命中和读屏边界随之移动。 */
fun Ui.animatedLayout(
    id: String, spec: MotionSpec = tween(), size: Size = Size.Natural, content: Ui.() -> Unit,
) {
    registry.recording?.restrict(RegionPolicy.REDRAW_ALL)
    val node = motionGroup(ids[id], "AnimatedLayout", size)
    node.layoutMotion = activeTimeline?.let { LayoutMotion(it, spec) }
    add(node)
    child(node).content()
}

private fun Ui.motionGroup(key: String, type: String, size: Size) =
    Node(key, type, theme, size, Group(Axis.VERTICAL, Align.STRETCH, 0.0, 0.0))
