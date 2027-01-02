package gallery

import io.github.hshevin.marki.*
import io.github.hshevin.marki.design.*

import kotlin.system.exitProcess

private fun options(args: List<String>): Options {
    var out = Options()
    var i = 0
    while (i < args.size) {
        val key = args[i++]
        fun next() = args.getOrNull(i++) ?: throw IllegalArgumentException("Missing value for $key")
        out = when (key) {
            "--width" -> out.copy(width = next().toInt())
            "--height" -> out.copy(height = next().toInt())
            "--row" -> out.copy(row = next().toInt())
            "--scale" -> out.copy(scale = next().toDouble())
            "--theme" -> out.copy(appearance = Appearance.valueOf(next().uppercase()))
            "--density" -> out.copy(density = Density.valueOf(next().uppercase()))
            "--accent" -> out.copy(accent = requireNotNull(Rgba.fromHex(next())?.takeIf { it.a == 255 }))
            "--output" -> out.copy(output = next())
            "--state" -> out.copy(state = next())
            "--target" -> out.copy(target = next())
            "--reduced-motion" -> out.copy(reduced = true)
            "--smoke" -> out.copy(smoke = true)
            else -> {
                require(i == 1 && !key.startsWith('-')) { "Unknown option: $key" }
                out.copy(page = key)
            }
        }
    }
    require(out.width in 120..8192 && out.height in 120..8192 && out.scale in 0.5..4.0)
    require(out.width * out.height * out.scale * out.scale <= 32_000_000) { "Bitmap exceeds 32 million pixels" }
    require(out.page == "Local" || examples.any { it.id == out.page } || out.page in fixtures) {
        "Unknown example: ${out.page}"
    }
    // Reject bad input before entering a native draw callback or constructing the large tree.
    out.row?.let { row ->
        val count = when (out.page) {
            "Table" -> TABLE_ROWS
            "Tree" -> TREE_ROWS
            else -> throw IllegalArgumentException("--row requires Table or Tree")
        }
        require(row in 1..count) { "--row must be in 1..$count" }
    }
    require(out.state in setOf("normal", "long", "hover", "pressed", "focus", "menu") ||
        out.page == "FileDropTarget" && out.state in setOf("receiving", "received"))
    return out
}

private fun preview(options: Options) {
    require(options.page !in fixtures)
    require(options.state == "normal" || options.state == "long") { "Use render for interaction snapshots" }
    val model = GalleryModel(options)
    val system = DesignSystem(model::resolve)
    var painted = false
    runWindow(system.options("io.github.hshevin.marki.gallery", "MarkI Gallery",
        options.width, options.height, minOf(options.width, 320), minOf(options.height, 240))) { window ->
        window.appearance = model.appearance
        model.appearanceChanged = { window.appearance = it }
        model.copy = window::copy
        model.chooseFiles = { selected ->
            window.chooseFiles("选择文件") { paths ->
                if (paths != null) {
                    selected(paths)
                    window.invalidate()
                }
            }
        }
        val state = UiState(window)
        val menuAnchor = object : LayoutObserver {
            var box: Rect? = null
            override fun placed(item: Placement) {
                if (item.id == "actions") box = item.bounds.intersection(item.viewport)
            }
        }
        model.destinations = { entries ->
            menuAnchor.box?.let { state.showMenu("destinations", "移动到", it, entries) } == true
        }
        if (options.smoke) window.after(600) { window.requestClose() }
        object : WindowContent {
            override fun paint(scene: Scene, bounds: Rect) {
                menuAnchor.box = null
                val observer = menuAnchor.takeIf { model.page == "MenuButton" }
                state.paint(scene, bounds, model.resolve(window.dark), observer) { gallery(model, bounds.w) }
                painted = true
            }
            override fun key(event: Key) = state.key(event)
            override fun fieldKey(field: TextField, event: Key) = state.fieldKey(field, event)
            override fun wheel(at: Pt, dx: Double, dy: Double, zoom: Boolean) = state.wheel(at, dx, dy, zoom)
            override fun blur() = state.blur()
            override fun closed() = state.clear()
        }
    }
    if (options.smoke) check(painted) { "Window closed before the first frame" }
}

fun main(args: Array<String>) {
    try {
        val command = args.firstOrNull() ?: "preview"
        val config = options(args.drop(1))
        when (command) {
            "preview" -> preview(config)
            "render" -> println(render(config).json())
            "catalog" -> examples.forEach { println(it.id) }
            else -> throw IllegalArgumentException("Expected preview, render or catalog")
        }
    } catch (failure: Exception) {
        println(failure.message ?: "Gallery failed")
        exitProcess(2)
    }
}
