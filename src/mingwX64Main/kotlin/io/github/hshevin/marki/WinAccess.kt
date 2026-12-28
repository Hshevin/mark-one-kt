@file:OptIn(kotlinx.cinterop.ExperimentalForeignApi::class)

package io.github.hshevin.marki

import io.github.hshevin.marki.system.*
import kotlinx.cinterop.*
import platform.windows.*

/**
 * A single visible region of the client area. The shell forwards WM_GETOBJECT to the front
 * region only. Hiding a tab or opening a modal panel ends the lifetime of all its UIA objects.
 */
class WinAccess(private var window: HWND, private val source: AccessibilitySource) {
    private var area: Rect? = null
    private var density = 1.0
    private var link: AccessLink? = null
    private var lifetime: AccessLifetime? = null
    private var binding: COpaquePointer? = null
    private var sent: Semantics? = null

    internal fun acquireProvider() = marki_win_access_provider(binding)

    fun attach(parent: HWND) {
        hide()
        window = parent
    }

    fun place(box: Rect, scale: Double) {
        if (box.w <= 0 || box.h <= 0) return hide()
        if (box == area && density == scale) return
        area = box
        density = scale
        binding?.let { marki_win_access_place(it, box.x, box.y, box.w, box.h, scale) }
    }

    /** Return null to let the default window procedure serve other accessibility protocols. */
    fun query(w: WPARAM, l: LPARAM): LRESULT? {
        val box = area ?: return null
        if (marki_win_access_request(l) == 0) return null
        if (binding == null) {
            val token = AccessLifetime()
            val owner = AccessLink(object : AccessibilitySource by source {
                override fun perform(serial: Long, act: Act, text: String?) =
                    source.performWhileActive(serial, act, text, token)

                override fun enableSemantics() {
                    source.enableSemantics()
                    // A returning tab or a composite of already-enabled panels can have a
                    // complete frame now, with no subsequent paint scheduled by its children.
                    sync()
                }
            })
            val handle = marki_win_access(window, owner.owner, owner.callback)
            if (handle == null) {
                owner.close()
                return null
            }
            link = owner
            lifetime = token
            binding = handle
            marki_win_access_place(handle, box.x, box.y, box.w, box.h, density)
        }
        return marki_win_access_object(binding, w, l).takeUnless { it == 0L }
    }

    fun sync() {
        val handle = binding ?: return
        val token = lifetime ?: return
        val next = source.semantics
        if (!token() || sent === next) return
        sent = next
        next.withNativeNodes { nodes, count, focus -> marki_win_access_update(handle, nodes, count, focus) }
    }

    fun hide() {
        area = null
        val handle = binding ?: return
        lifetime?.retire()
        lifetime = null
        val owner = link
        binding = null
        link = null
        sent = null
        marki_win_access_close(handle)
        owner?.close()
    }
}
