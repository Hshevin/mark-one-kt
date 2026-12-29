@file:OptIn(kotlinx.cinterop.ExperimentalForeignApi::class)

package io.github.hshevin.marki

import io.github.hshevin.marki.system.*
import kotlinx.cinterop.*
import platform.windows.*

/**
 * One embedded region in a Win32 window. The shell owns the message loop, mouse capture
 * and render target. Coordinates passed to this view are in logical client units.
 * Close [surface] before destroying the parent HWND.
 */
class WinView(private var window: HWND, content: SurfaceContent, private val redraw: () -> Unit) {
    companion object {
        /** Keep the host's EDIT, its selection and its IME. Windows removes the hook when the EDIT dies. */
        fun observeEditor(editor: HWND, label: String) = marki_win_observe_editor(editor, label) != 0
        fun isComposing(editor: HWND?) = marki_win_composing(editor) != 0
        fun keyName(vk: Int) = marki_win_key(vk)?.toKString()
    }

    private var origin = Pt.ZERO
    private var region: Rect? = null
    private var density = 1.0
    private var painting = false
    private var cover: Rect? = null
    private var callback: StableRef<Surface>? = null
    /** Optional scheduler for a host that retains its client pixels. Areas include this view's
     * origin, in logical client coordinates. The original callback still requests a full draw. */
    var requestArea: ((Rect) -> Unit)? = null
    var editor: HWND? = null
        private set
    val composing get() = isComposing(editor)

    private val peer = object : SurfacePeer {
        override fun redraw() = this@WinView.redraw()
        override fun redrawArea(area: Rect) {
            val schedule = requestArea
            if (schedule == null || cover != null || region == null) redraw()
            else schedule(area.translate(origin.x, origin.y))
        }
        override fun copy(text: String) = marki_win_copy(window, text) != 0
        override val composing get() = this@WinView.composing
        override fun semanticsChanged(old: Semantics, next: Semantics) = access.sync()
        override fun detachSemantics() = access.hide()

        override fun edit(token: Int, field: TextField, box: Rect, style: FieldStyle): Boolean {
            val ref = StableRef.create(surface)
            val handle = marki_win_edit(window, ref.asCPointer(), staticCFunction { target, id, value ->
                target!!.asStableRef<Surface>().get().changed(id, value!!.toKString())
            }, token, field.label, field.text, if (field.multiline) 1 else 0, if (style.selectAll) 1 else 0,
                if (field.readOnly) 1 else 0, if (field.password) 1 else 0)
            if (handle == null) {
                ref.dispose()
                return false
            }
            callback = ref
            editor = handle.reinterpret()
            place(box, style)
            if (cover?.intersects(box) != true) showEditor(true)
            return true
        }

        override fun editorLabelChanged(label: String) = marki_win_label(editor, label)

        override fun place(box: Rect, style: FieldStyle) {
            marki_win_place(editor, box.x + origin.x, box.y + origin.y, box.w, box.h, density,
                style.background.toArgb(), style.foreground.toArgb())
        }

        override fun showEditor(visible: Boolean) {
            editor?.let { marki_win_show(it, if (visible) 1 else 0) }
        }

        override fun selectAllText() {
            val input = editor ?: return
            val focus = GetFocus()
            // An explicit Find Again may follow a panel that returned focus to its host.
            // Never show a hidden EDIT or move focus away from a sibling or another window.
            if ((focus == window || focus == null) && IsWindowVisible(input) != 0 &&
                IsWindowEnabled(input) != 0 && IsWindowEnabled(window) != 0 && !composing) {
                val root = GetAncestor(input, GA_ROOT.toUInt())
                if (root != null && root == GetActiveWindow() && IsIconic(root) == 0) SetFocus(input)
            }
            // SetFocus synchronously notifies the shell, which can end or replace this edit.
            if (editor == input && !composing) SendMessageW(input, EM_SETSEL.toUInt(), 0uL, -1L)
        }

        override fun endEdit(): String? {
            val handle = editor ?: return null
            val ref = callback
            editor = null
            callback = null
            try {
                val text = marki_win_end_edit(handle) ?: return null
                try { return text.toKString() } finally { marki_dispose(text) }
            } finally { ref?.dispose() }
        }
    }
    val surface: Surface = Surface(peer, content)
    val access: WinAccess = WinAccess(window, surface)
    private val frameClock = SystemFrameClock(hwnd = window)

    init {
        surface.nativeCallbacks = true
        surface.refreshForInput = {
            // The shell owns BeginPaint and the drawing target. Dispatch its pending
            // WM_PAINT only. A deferred or hidden tab cannot lend a stale canvas.
            val owner = window
            val area = region
            val scale = density
            if (!painting && area != null && cover == null && IsWindowVisible(owner) != 0 &&
                IsIconic(owner) == 0 && GetWindowThreadProcessId(owner, null) == GetCurrentThreadId()) {
                UpdateWindow(owner)
                // The incoming press used the old client transform.
                if (owner != window || area != region || scale != density) surface.requestLayout()
            }
        }
        surface.installFrameClock(frameClock)
        surface.installNativeViews { systemNativeContainer(hwnd = window) { origin } }
    }

    /** A tab can migrate after its old shell has ended editing and cancelled input. */
    fun attach(parent: HWND) {
        check(!surface.pressed && surface.focused == null)
        surface.nativeViews?.clear()
        access.attach(parent)
        window = parent
        frameClock.attach(window)
        region = null
    }

    /** Borrow the current frame, including its DPI transform. Never open a second drawing session. */
    fun paint(canvas: Canvas, area: Rect, scale: Double, overlay: Rect?, draw: () -> Unit) {
        region = area.takeIf { !surface.closed && it.w > 0 && it.h > 0 }
        if (region == null) {
            surface.nativeViews?.clear()
            return access.hide()
        }
        surface.frames.resumeIfNeeded()
        val moved = origin.x != area.x || origin.y != area.y
        if (moved) origin = area.topLeft
        density = scale
        cover = overlay?.translate(-origin.x, -origin.y)
        if (overlay == null) access.place(area, scale) else access.hide()
        surface.cover(cover)
        if (moved) surface.reposition()
        val previous = painting
        painting = true
        try {
            canvas.save()
            try {
                canvas.clip(area)
                canvas.translate(area.x, area.y)
                draw()
            } finally { canvas.restore() }
        } finally { painting = previous }
    }

    /** Retained-target variant. [repaint] is the real update in logical client coordinates.
     * Pass null after allocation or device loss. A move, resize, overlay or DPI change requires
     * a full region draw. The host must invalidate both client locations on a move. */
    fun paintRetained(canvas: Canvas, area: Rect, scale: Double, overlay: Rect?, repaint: Rect?, draw: () -> Unit) {
        val same = area == region && density == scale && overlay == null && cover == null
        if (same && repaint != null && repaint.intersection(area) == null) return
        val local = repaint?.translate(-area.x, -area.y)
        if (!same && local != null) surface.expandDamage()
        val covers = local == null || local.left <= 0 && local.top <= 0 && local.right >= area.w && local.bottom >= area.h
        paint(canvas, area, scale, overlay) { surface.exposing(local, same || covers, draw) }
    }

    /** The parent forwards WM_GETOBJECT only to its currently visible view. */
    fun accessibility(w: WPARAM, l: LPARAM): LRESULT? = if (surface.closed) null else access.query(w, l)

    /** Only handle messages sent by this view's EDIT. Other controls remain with the shell. */
    fun message(message: Int, w: WPARAM, l: LPARAM): LRESULT? {
        if (message == WM_GETOBJECT) return accessibility(w, l)
        val handle = editor ?: return null
        if (l != handle.toLong()) return null
        return when (message) {
            WM_COMMAND -> {
                if ((w shr 16).toInt() == EN_CHANGE) marki_win_changed(handle)
                0L
            }
            WM_CTLCOLOREDIT, WM_CTLCOLORSTATIC -> marki_win_color(handle, w.toLong().toCPointer<CPointed>()).toLong()
            else -> null
        }
    }

    /** Query after translating an HTCLIENT pointer to logical client units. The shell
     * owns WM_SETCURSOR, capture and the fallback cursor outside this view. */
    fun resizeCursor(at: Pt): Axis? {
        val area = region ?: return null
        if (!surface.pressed && !area.contains(at)) return null
        return surface.resizeCursor(at - origin)
    }

    /** Forward a pointer menu request in host logical coordinates, excluding the native EDIT. */
    fun context(at: Pt): Boolean = region?.contains(at) == true && surface.context(at - origin)
    fun press(at: Pt, clicks: Int, shift: Boolean, middle: Boolean) =
        surface.press(at - origin, clicks, shift, middle)
    fun move(at: Pt) = surface.move(at - origin)
    fun release(at: Pt, middle: Boolean) = surface.release(at - origin, middle)
    fun wheel(at: Pt, steps: Double, ctrl: Boolean, shift: Boolean, horizontal: Boolean) {
        val delta = steps * if (horizontal) 72.0 else if (ctrl) -36.0 else -72.0
        val sideways = horizontal || (shift && !ctrl)
        surface.wheel(at - origin, if (sideways) delta else 0.0, if (sideways) 0.0 else delta, ctrl && !horizontal)
    }

    private fun event(vk: Int, ctrl: Boolean, shift: Boolean, alt: Boolean) =
        keyName(vk)?.let { Key(it, ctrl, shift, control = ctrl, alt = alt) }

    fun key(vk: Int, ctrl: Boolean, shift: Boolean, alt: Boolean): Boolean {
        if (alt || composing) return false
        if (ctrl && vk == 'A'.code && editor != null && GetFocus() == editor) {
            peer.selectAllText()
            return true
        }
        return surface.key(event(vk, ctrl, shift, alt) ?: return false)
    }

    fun keyUp(vk: Int) {
        event(vk, GetKeyState(VK_CONTROL) < 0, GetKeyState(VK_SHIFT) < 0, GetKeyState(VK_MENU) < 0)?.let(surface::keyUp)
    }
}
