package gallery

import io.github.hshevin.marki.design.*

internal fun ToastState.sent(long: Boolean) {
    val device = if (long) "会议室里用于演示季度项目报告的平板电脑，解锁后即可查看完整文件" else "平板电脑"
    show("已发送给$device", "撤销", key = "send") { show("已撤销发送") }
}

internal fun Ui.exampleToast(model: GalleryModel) {
    row("commands") {
        button("send", "模拟发送", ButtonStyle.PRIMARY) { model.toast.sent(model.longText) }
        button("copy", "复制文件名") {
            model.toast.show(if (model.copy("项目报告")) "已复制到剪贴板" else "复制失败")
        }
        button("dismiss", "收起提示", ButtonStyle.QUIET) { model.toast.dismiss() }
    }
    toast("notice", model.toast)
}
