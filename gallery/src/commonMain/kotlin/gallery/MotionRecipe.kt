package gallery

import io.github.hshevin.marki.*
import io.github.hshevin.marki.design.*

internal fun Ui.exampleAnimatedVisibility(model: GalleryModel) {
    switch("show", "显示设置面板", model.panelShown) { model.panelShown = it }
    animatedVisibility("sheet", model.panelShown,
        enter = fadeIn(200) + slideIn(16, spring()), exit = fadeOut(150) + slideOut(12, tween(150))) {
        settingsPanel("preferences", "个人设置") {
            textField(model.name)
            switch("save", "自动保存", model.autoSave) { model.autoSave = it }
            button("hide", "收起") { model.panelShown = false }
        }
    }
}

internal fun Ui.exampleMotionLayer(model: GalleryModel) {
    val progress = model.rotation
    val t = motion.sample(progress)
    fun play() {
        progress.snapTo(0.0)
        progress.animateTo(1.0, tween(1400, cubicBezier(.22, .6, .36, 1.0)))
    }
    row("controls") {
        button("start", "播放", ButtonStyle.PRIMARY) { play() }
        button("pause", if (progress.isPaused) "继续" else "暂停") {
            if (progress.isPaused) progress.resume() else progress.cancel()
        }
        button("reverse", "反向") { progress.reverse() }
    }
    column("stage", padding = Space.LG, align = Align.CENTER) {
        motionLayer("demo", MotionPose(opacity = .64 + t * .36, scale = .8 + t * .2,
            rotationDegrees = 12 * (1 - t)), size = Size(width = 152.0)) {
            button("repeat", "再次播放") { play() }
        }
    }
}

internal fun Ui.exampleAnimatedLayout(model: GalleryModel) {
    val wide = model.widePanel
    val color = motion.color("tint", if (wide) theme.palette.accent else theme.palette.danger, tween(360))
    animatedLayout("preview", tween(360), size = Size(width = if (wide) 344.0 else 168.0)) {
        column("details") {
            custom("bar", Size(height = 10.0)) { box -> rounded(box, color, 5.0) }
            button("resize", if (wide) "收窄" else "展开") { model.widePanel = !wide }
        }
    }
}
