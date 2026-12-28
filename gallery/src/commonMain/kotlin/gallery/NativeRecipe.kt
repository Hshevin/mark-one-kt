package gallery

import io.github.hshevin.marki.design.*

internal fun Ui.exampleNativeView(model: GalleryModel) {
    val host = model.note.host
    nativeView("entry", "原生备注", host, Size(height = 44.0))
    row("operations") {
        button("focus", "编辑备注") { host.requestFocus() }
        button("cover", "打开弹窗") { model.covered = true }
    }
    dialog("coverNote", model.covered, "备注暂时隐藏", onDismiss = { model.covered = false }) {
        text("description", "关闭弹窗后继续使用同一个输入框。")
        button("done", "返回") { model.covered = false }
    }
}
