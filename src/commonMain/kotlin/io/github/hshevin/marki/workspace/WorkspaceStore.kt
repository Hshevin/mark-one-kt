package io.github.hshevin.marki

/** The host chooses the backing store and when to save. Keys are scoped to a workspace. */
interface WorkspaceStore {
    fun read(workspace: String, preset: String): String?
    fun write(workspace: String, preset: String, layout: String)
}

/** Default store for the lifetime of a workspace. Share an instance to keep presets across views. */
class MemoryWorkspaceStore : WorkspaceStore {
    private val data = mutableMapOf<Pair<String, String>, String>()
    override fun read(workspace: String, preset: String) = data[workspace to preset]
    override fun write(workspace: String, preset: String, layout: String) {
        data[workspace to preset] = layout
    }
}

private const val VERSION = "MarkI/1 "

// Numbers and tags end in a space. Panel ids are length-prefixed UTF-16, never split on punctuation.
internal fun DockLayout.encode() = buildString {
    append(VERSION)
    fun token(value: Any) { append(value).append(' ') }
    fun id(value: String) { token(value.length); append(value) }

    fun tree(node: DockNode) {
        when (node) {
            DockCenter -> token("C")
            is DockSplit -> {
                token("S")
                token(node.side.name)
                token(node.size)
                tree(node.pane)
                tree(node.rest)
            }
            is DockTabs -> {
                token("T")
                token(node.ids.size)
                token(node.ids.indexOf(node.active))
                token(if (node.collapsed) 1 else 0)
                node.ids.forEach(::id)
            }
        }
    }

    fun frames(list: List<DockFrame>) {
        token(list.size)
        for (frame in list) {
            token(frame.key)
            token(frame.bounds.x)
            token(frame.bounds.y)
            token(frame.bounds.w)
            token(frame.bounds.h)
            tree(frame.root)
        }
    }

    tree(root)
    frames(floating)
    frames(detached)
    token(closed.size)
    closed.forEach(::id)
}

internal fun decodeLayout(value: String): DockLayout? {
    if (!value.startsWith(VERSION) || value.length > 200_000) return null
    return try { LayoutReader(value).read() } catch (_: IllegalArgumentException) { null }
}

private class LayoutReader(private val input: String) {
    private var offset = VERSION.length
    private val ids = mutableSetOf<String>()
    private val keys = mutableSetOf<Int>()
    private var remaining = 2 * MAX_PANELS + 1

    private fun token(): String {
        val end = input.indexOf(' ', offset)
        require(end - offset in 1..32)
        val result = input.substring(offset, end)
        offset = end + 1
        return result
    }

    private fun number(min: Int = 0, max: Int = MAX_PANELS) = token().toInt().also { require(it in min..max) }

    private fun id(): String {
        val length = number(1, MAX_PANEL_ID)
        val end = offset + length
        require(end <= input.length)
        val result = input.substring(offset, end)
        require(result.isNotBlank() && ids.size < MAX_PANELS && ids.add(result))
        offset = end
        return result
    }

    private fun tree(center: Boolean): DockNode {
        require(remaining-- > 0)
        return when (token()) {
            "C" -> {
                require(center)
                DockCenter
            }
            "S" -> {
                val side = DockSide.valueOf(token())
                val size = token().toDouble()
                require(size.validSize())
                DockSplit(side, size, tree(false), tree(center))
            }
            "T" -> {
                require(!center)
                val count = number(1)
                val selected = number(0, count - 1)
                val collapsed = number(0, 1) == 1
                val members = List(count) { id() }
                DockTabs(members, members[selected], collapsed)
            }
            else -> throw IllegalArgumentException()
        }
    }

    private fun frames(): List<DockFrame> = List(number()) {
        val key = number(1)
        require(keys.add(key))
        val bounds = Rect(token().toDouble(), token().toDouble(), token().toDouble(), token().toDouble())
        require(bounds.validPlacement())
        DockFrame(key, bounds, tree(false))
    }

    fun read(): DockLayout {
        val result = DockLayout(tree(true), frames(), frames(), List(number()) { id() }.toSet())
        require(offset == input.length)
        return result
    }
}
