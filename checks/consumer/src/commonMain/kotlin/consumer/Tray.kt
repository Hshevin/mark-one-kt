package consumer

import io.github.hshevin.marki.*
import io.github.hshevin.marki.design.*

internal fun transferTray(show: () -> Unit, quit: () -> Unit): Tray {
    val content = TrayContent(TrayIcon { icon(Icon.SEND, it) }, "文件传输", onClick = show) {
        listOf(
            TrayEntry.Action(MenuEntry("show", "显示窗口", choose = show)),
            TrayEntry.Separator,
            TrayEntry.Action(MenuEntry("quit", "退出", choose = quit)),
        )
    }
    return Tray(content).apply { update(content.copy(title = "3 MB/s")) }
}
