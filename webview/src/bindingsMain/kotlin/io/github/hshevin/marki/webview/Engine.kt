@file:OptIn(kotlinx.cinterop.ExperimentalForeignApi::class)

package io.github.hshevin.marki.webview

import io.github.hshevin.marki.*
import io.github.hshevin.marki.webview.native.*
import kotlinx.cinterop.*

actual fun <T> withWebViewSupport(run: () -> T): T {
    val entered = mw_enter_loop() != 0
    return try { run() } finally { if (entered) mw_leave_loop() }
}

private class Receiver(var target: ((WebEvent, String) -> Unit)?) {
    private var queued = 0

    fun enqueue(code: Int, data: CPointer<ByteVar>?) {
        val event = when (code) {
            MW_READY.toInt() -> WebEvent.READY
            MW_TITLE.toInt() -> WebEvent.TITLE
            MW_ERROR.toInt() -> WebEvent.ERROR
            MW_UNAVAILABLE.toInt() -> WebEvent.UNAVAILABLE
            MW_NAVIGATE.toInt() -> WebEvent.NAVIGATE
            MW_MESSAGE.toInt() -> WebEvent.MESSAGE
            MW_FOCUS.toInt() -> WebEvent.FOCUS
            MW_NOTICE.toInt() -> WebEvent.NOTICE
            else -> return
        }
        if (target == null || queued >= 64 && event in listOf(WebEvent.MESSAGE, WebEvent.TITLE, WebEvent.FOCUS, WebEvent.NAVIGATE)) return
        val value = data?.toKString().orEmpty()
        queued++
        // User code may navigate, close the controller, or destroy the enclosing window immediately.
        MainLoop.post {
            queued--
            target?.invoke(event, value)
        }
    }
}

private val receive = staticCFunction { owner: COpaquePointer?, event: Int, value: CPointer<ByteVar>? ->
    owner?.asStableRef<Receiver>()?.get()?.enqueue(event, value)
    Unit
}

internal actual fun createEngine(
    parent: NativeViewParent, request: Request, deliver: (WebEvent, String) -> Unit,
): Engine? {
    val receiver = Receiver(deliver)
    val ref = StableRef.create(receiver)
    val handle = mw_create(parent.handle, ref.asCPointer(), receive, request.url, request.document, request.bootstrap)
    if (handle == null) {
        receiver.target = null
        ref.dispose()
        return null
    }
    return object : Engine {
        override val focusable = true
        override fun focus() = mw_focus(handle) != 0
        override fun layout(layout: NativeViewLayout) =
            mw_place(handle, layout.width, layout.height, layout.density, layout.name)
        override fun visibility(visible: Boolean) = mw_show(handle, if (visible) 1 else 0)
        override fun send(wire: String) = mw_post(handle, "window.__markiReceive('$wire')") != 0
        override fun close() {
            if (receiver.target == null) return
            receiver.target = null
            mw_close(handle)
            ref.dispose()
        }
    }
}
