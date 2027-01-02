package io.github.hshevin.marki

/** Draw into transparent logical bounds. Template icons use only the alpha channel. */
data class TrayIcon(val template: Boolean = true, val draw: Scene.(Rect) -> Unit) {
    internal fun render(size: Int, scale: Int): RasterImage =
        OffscreenBuffer(size * scale, size * scale, scale.toDouble()).use { buffer ->
            buffer.paint { draw(Scene(it, SceneStyle.light, buffer.scale, mutableListOf(), null, null), buffer.bounds) }
            buffer.finish()
        }
}

sealed interface TrayEntry {
    /** Only actions and separators can appear inside a submenu. */
    sealed interface Leaf : TrayEntry
    class Action(val entry: MenuEntry) : Leaf
    object Separator : Leaf
    class Submenu(val label: String, val entries: List<Leaf>, val enabled: Boolean = true) : TrayEntry
}

/** [menu] is evaluated at each opening. Reuse it across title updates to keep tracking intact. */
data class TrayContent(
    val icon: TrayIcon, val tooltip: String, val title: String = "",
    val onClick: (() -> Unit)? = null, val menu: (() -> List<TrayEntry>)? = null,
)

/** Own on the UI thread and close before stopping the host event loop. */
class Tray internal constructor(initial: TrayContent, private var host: TrayHost?) : AutoCloseable {
    constructor(content: TrayContent) : this(content, createTrayHost())

    companion object {
        /** Query on the UI thread after initializing the host application. */
        val isAvailable: Boolean get() = trayAvailable()
    }

    private var current: TrayContent? = null
    private var session: TraySession? = null
    /** False after close or when the platform was unavailable at construction. */
    val isActive get() = host != null

    init {
        try {
            update(initial)
        } catch (failure: Throwable) {
            close()
            throw failure
        }
    }

    fun update(content: TrayContent) {
        val target = host ?: return
        target.checkThread()
        val old = current
        if (old == content) return
        target.applyContent(this, old, content)
        if (host == null) return
        current = content
        if (old?.menu != content.menu) {
            session = null
            target.cancelMenu()
        }
    }

    internal fun click(context: Boolean) {
        val content = current ?: return
        if (!context && content.onClick != null) content.onClick.invoke()
        else if (content.menu != null && session == null) {
            val opened = TraySession()
            session = opened
            try {
                val entries = content.menu.invoke()
                if (session === opened && entries.isNotEmpty()) {
                    opened.collect(entries)
                    host?.showMenu(opened, entries)
                }
            } finally {
                if (session === opened) session = null
            }
        }
    }

    internal fun choose(opened: TraySession, entry: MenuEntry) {
        if (session !== opened || !entry.enabled || entry !in opened.actions) return
        session = null
        entry.choose()
    }

    override fun close() {
        val target = host ?: return
        target.checkThread()
        host = null
        current = null
        session = null
        target.close()
    }
}

internal class TraySession {
    val actions = mutableSetOf<MenuEntry>()

    fun collect(entries: List<TrayEntry>) {
        for (row in entries) when (row) {
            TrayEntry.Separator -> Unit
            is TrayEntry.Action -> if (row.entry.enabled) actions.add(row.entry)
            is TrayEntry.Submenu -> if (row.enabled) collect(row.entries)
        }
    }
}

internal interface TrayHost : AutoCloseable {
    fun checkThread()
    fun applyContent(tray: Tray, old: TrayContent?, content: TrayContent)
    fun showMenu(session: TraySession, entries: List<TrayEntry>)
    fun cancelMenu()
}

internal expect fun trayAvailable(): Boolean
internal expect fun createTrayHost(): TrayHost?
