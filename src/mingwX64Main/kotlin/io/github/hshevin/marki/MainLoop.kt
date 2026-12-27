@file:OptIn(kotlinx.cinterop.ExperimentalForeignApi::class)

package io.github.hshevin.marki

import kotlinx.cinterop.*
import platform.windows.*

/** One message-only window for the existing application loop. The first start binds it to the UI thread. */
actual object MainLoop {
    private val receiver = lazy {
        memScoped {
            val name = "Kit.MainLoop"
            val instance = GetModuleHandleW(null)
            val kind = cValue<WNDCLASSW> {
                hInstance = instance
                lpszClassName = name.wcstr.ptr
                lpfnWndProc = staticCFunction { hwnd, msg, w, l -> MainLoop.message(hwnd, msg, w, l) }
            }
            check(RegisterClassW(kind.ptr) != 0.toUShort())
            checkNotNull(CreateWindowExW(0u, name, "", 0u, 0, 0, 0, 0, HWND_MESSAGE, null, instance, null))
        }
    }
    private val lock = nativeHeap.alloc<SRWLOCK>().ptr.also { InitializeSRWLock(it) }
    private val waiting = ArrayDeque<() -> Unit>()
    private val timers = mutableMapOf<ULong, () -> Unit>()
    private var next = 1uL

    val isMainThread: Boolean
        get() = receiver.isInitialized() && GetWindowThreadProcessId(receiver.value, null) == GetCurrentThreadId()

    actual fun start() {
        check(GetWindowThreadProcessId(receiver.value, null) == GetCurrentThreadId())
    }

    private inline fun <T> locked(work: () -> T): T {
        AcquireSRWLockExclusive(lock)
        try { return work() } finally { ReleaseSRWLockExclusive(lock) }
    }

    // A message is only a wake-up. Callback pointers never cross the window procedure.
    actual fun post(work: () -> Unit) {
        check(receiver.isInitialized())
        locked {
            waiting.addLast(work)
            if (PostMessageW(receiver.value, WM_APP.toUInt(), 0u, 0) == 0) {
                waiting.removeLast()
                error("PostMessageW failed")
            }
        }
    }

    actual fun after(milliseconds: Int, work: () -> Unit): Cancellation {
        check(isMainThread)
        require(milliseconds >= 0)
        val id = next++
        check(SetTimer(receiver.value, id, milliseconds.toUInt(), null) != 0uL)
        timers[id] = work
        // Retain only the ID so keeping a cancelled token cannot keep its callback alive.
        return Cancellation { removeTimer(id) }
    }

    private fun removeTimer(id: ULong): (() -> Unit)? {
        check(isMainThread)
        // KillTimer leaves already queued WM_TIMER messages in place. Never reuse their IDs.
        val work = timers.remove(id) ?: return null
        KillTimer(receiver.value, id)
        return work
    }

    private fun message(hwnd: HWND?, msg: UINT, w: WPARAM, l: LPARAM): LRESULT {
        when (msg.toInt()) {
            WM_APP -> if (w == 0uL && l == 0L) locked { waiting.removeFirstOrNull() }?.invoke()
            WM_TIMER -> if (l == 0L) removeTimer(w)?.invoke()
            else -> return DefWindowProcW(hwnd, msg, w, l)
        }
        return 0
    }
}
