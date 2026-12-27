package preview

import io.github.hshevin.marki.*
import io.github.hshevin.marki.design.*

/** Copy this file into your own project and pass it to ./marki preview --recipe. */
fun preview(): Ui.() -> Unit {
    val query = TextField("query", "搜索资料")
    var refreshes = 0
    var notice = "未刷新"
    return {
        toolbar {
            iconButton("back", Icon.BACK, "返回") { notice = "已返回" }
            title("title", "资料库")
            spacer()
            searchField(query)
            button("refresh", "刷新", ButtonStyle.PRIMARY) { notice = "已刷新 ${++refreshes} 次" }
        }
        column("content", padding = Space.LG) {
            text("notice", query.text.ifEmpty { notice }, tone = Tone.MUTED, overflow = Overflow.ELLIPSIS)
        }
    }
}
