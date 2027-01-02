@file:OptIn(kotlinx.cinterop.ExperimentalForeignApi::class)

package io.github.hshevin.marki

import io.github.hshevin.marki.system.*
import kotlinx.cinterop.*

/** Disconnect the native side before releasing this link. Native calls arrive on the UI thread. */
internal class AccessLink(source: AccessibilitySource) {
    private val ref = StableRef.create(source)
    val owner = ref.asCPointer()
    val callback = staticCFunction { owner: COpaquePointer?, serial: Long, action: Int, text: CPointer<ByteVar>? ->
        dispatchAccess(owner, serial, action, text)
    }

    fun close() = ref.dispose()
}

private fun dispatchAccess(owner: COpaquePointer?, serial: Long, action: Int, text: CPointer<ByteVar>?): Int {
    val source = owner?.asStableRef<AccessibilitySource>()?.get() ?: return 0
    return try {
        if (action == MARKI_ACT_ENABLE) {
            source.enableSemantics()
            1
        } else {
            val act = Act.entries.getOrNull(action - 1) ?: return 0
            if (source.perform(serial, act, text?.toKString())) 1 else 0
        }
    } catch (_: Exception) {
        // Do not unwind an application callback through a system accessibility provider.
        0
    }
}

private fun Boolean.bit() = if (this) 1 else 0

/** Native backends copy these strings and coordinates before returning. */
internal fun Semantics.withNativeNodes(send: (CPointer<KitAccessNode>?, Int, Long) -> Unit) {
    if (nodes.isEmpty()) return send(null, 0, 0L)
    memScoped {
        val array = allocArray<KitAccessNode>(nodes.size)
        nodes.forEachIndexed { index, node ->
            val info = node.info
            val slot = array[index]
            slot.serial = node.serial
            slot.parent = node.parent
            slot.name = info.name.cstr.ptr
            slot.value = if (info.password) null else info.value?.cstr?.ptr
            slot.hint = info.hint.orEmpty().cstr.ptr
            slot.role = when {
                info.slider -> MARKI_ROLE_SLIDER
                info.role == Role.STATUS && info.range != null -> MARKI_ROLE_PROGRESS
                else -> info.role.ordinal + 1
            }
            slot.actions = info.acts.fold(0) { bits, act -> bits or (1 shl (act.ordinal + 1)) }
            slot.enabled = info.enabled.bit()
            slot.selected = info.selected.bit()
            slot.focused = info.focused.bit()
            slot.offscreen = info.offscreen.bit()
            slot.read_only = info.readOnly.bit()
            slot.password = info.password.bit()
            slot.multiline = info.multiline.bit()
            slot.native_editor = info.nativeEditor.bit()
            slot.index = info.index
            slot.count = info.count
            slot.x = info.at.x
            slot.y = info.at.y
            slot.w = info.at.w
            slot.h = info.at.h
            slot.orientation = when (info.range?.orientation) {
                Axis.HORIZONTAL -> MARKI_HORIZONTAL
                Axis.VERTICAL -> MARKI_VERTICAL
                null -> 0
            }
            slot.minimum = info.range?.minimum ?: 0.0
            slot.maximum = info.range?.maximum ?: 0.0
            slot.current = info.range?.current ?: 0.0
            slot.step = info.range?.step ?: 0.0
        }
        send(array, nodes.size, focus ?: 0L)
    }
}
