package starter

import io.github.hshevin.marki.*
import io.github.hshevin.marki.design.*

fun main(args: Array<String>) {
    if ("--native" in args) return nativeStarter("--smoke" in args, "--keys" in args)
    if ("--composition" in args) return compositionStarter("--smoke" in args)
    if ("--motion" in args) return motionStarter("--smoke" in args)
    if ("--data" in args) return dataStarter("--smoke" in args)
    val design = DesignSystem()
    val smoke = "--smoke" in args
    val probe = if (smoke) WindowProbe() else null
    runWindow(design.options("org.example.inbox", "Inbox", width = 640, height = 320)) { window ->
        val query = TextField("query", "搜索邮件")
        var refreshes = 0
        var notifications = true
        val page = design.content(window) {
            toolbar {
                iconButton("back", Icon.BACK, "返回") { window.requestClose() }
                title("heading", "收件箱")
                spacer()
                searchField(query)
                button("refresh", "刷新", ButtonStyle.PRIMARY) { refreshes++ }
            }
            column("body", padding = Space.MD) {
                settingsPanel("inbox", "收件箱设置") {
                    switch("notify", "新邮件通知", notifications) { notifications = it }
                    text("status", "刷新 $refreshes 次 · ${query.text.ifEmpty { "全部邮件" }}", tone = Tone.MUTED)
                }
            }
        }
        probe?.attach(window, query, page) ?: page
    }
    probe?.verify()
}
