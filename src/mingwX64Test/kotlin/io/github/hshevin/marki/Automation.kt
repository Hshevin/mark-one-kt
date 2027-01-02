@file:OptIn(kotlinx.cinterop.ExperimentalForeignApi::class)

package io.github.hshevin.marki

import kotlinx.cinterop.*
import kotlin.test.*
import platform.posix._GUID
import platform.windows.*

// Kotlin/Native's MinGW headers omit the UIA client interfaces. Use the Windows SDK
// UIAutomationClient.idl method slots, including the three methods inherited from IUnknown.
private fun COpaquePointer.method(index: Int) =
    reinterpret<CPointerVar<COpaquePointerVar>>().pointed.value!![index]!!

private fun COpaquePointer.release() = method(2).reinterpret<CFunction<(COpaquePointer?) -> UInt>>()(this)

private fun Int.checkResult(operation: String) {
    if (this < 0) fail("$operation returned HRESULT 0x${toUInt().toString(16)}")
}

private fun COpaquePointer.get(slot: Int, out: COpaquePointer) =
    method(slot).reinterpret<CFunction<(COpaquePointer?, COpaquePointer?) -> Int>>()(this, out)

private fun COpaquePointer.get(slot: Int, input: COpaquePointer, out: COpaquePointer) =
    method(slot).reinterpret<CFunction<(COpaquePointer?, COpaquePointer?, COpaquePointer?) -> Int>>()(this, input, out)

/** Real CUIAutomation client plus direct calls to the returned COM provider. */
internal class Automation(private val scope: MemScope, window: HWND) {
    private fun guid(value: String) = with(scope) {
        alloc<_GUID>().ptr.also { IIDFromString(value.wcstr.ptr, it).checkResult("IIDFromString") }
    }

    private fun acquire(name: String, get: (COpaquePointer) -> Int): COpaquePointer? = with(scope) {
        val out = alloc<COpaquePointerVar>()
        out.value = null
        get(out.ptr).checkResult(name)
        out.value?.also { handle -> defer { handle.release() } }
    }

    private val client = assertNotNull(acquire("CoCreateInstance(CUIAutomation)") {
        CoCreateInstance(guid("{ff48dba4-60ef-4201-aa87-54103eef594e}"), null, CLSCTX_INPROC_SERVER.toUInt(),
            guid("{30cbe57d-d9d0-452a-ab13-7ac5ac4825ee}"), it.reinterpret())
    })
    private val root = assertNotNull(acquire("ElementFromHandle") { client.get(6, window, it) })
    private val condition = assertNotNull(acquire("CreateTrueCondition") { client.get(21, it) })
    private val walker = assertNotNull(acquire("CreateTreeWalker") { client.get(13, condition, it) })
    fun windowName() = name(root)

    fun name(element: COpaquePointer): String = memScoped {
        val text = alloc<BSTRVar>()
        element.get(23, text.ptr).checkResult("get_CurrentName")
        try { text.value?.toKString().orEmpty() } finally { SysFreeString(text.value) }
    }

    fun find(expected: String): COpaquePointer {
        // The first WM_GETOBJECT requests a frame. A top-level window may also have a title bar.
        val until = GetTickCount64() + 5_000uL
        do {
            var child = acquire("GetFirstChildElement") { walker.get(4, root, it) }
            while (child != null) {
                val current = child
                if (name(current) == expected) return current
                child = acquire("GetNextSiblingElement") { walker.get(6, current, it) }
            }
            Sleep(10u)
        } while (GetTickCount64() < until)
        fail("UI Automation could not find $expected")
    }

    fun type(element: COpaquePointer) = memScoped {
        val result = alloc<IntVar>()
        element.get(21, result.ptr).checkResult("get_CurrentControlType")
        result.value
    }

    fun bounds(element: COpaquePointer) = memScoped {
        val r = alloc<RECT>()
        element.get(43, r.ptr).checkResult("get_CurrentBoundingRectangle")
        listOf(r.left, r.top, r.right, r.bottom)
    }

    fun invokePattern(element: COpaquePointer): COpaquePointer = assertNotNull(acquire("GetCurrentPatternAs(Invoke)") {
        val call = element.method(14).reinterpret<CFunction<(COpaquePointer?, Int, COpaquePointer?, COpaquePointer?) -> Int>>()
        call(element, 10000, guid("{fb377fbe-8ea6-46d5-9c73-6499642d3059}"), it)
    })

    fun invoke(pattern: COpaquePointer): Int = pattern.method(3).reinterpret<CFunction<(COpaquePointer?) -> Int>>()(pattern)

    // Only the test client waits. The application thread continues to dispatch real messages.
    fun <T> onWindow(work: () -> T): T {
        val done = assertNotNull(CreateEventW(null, 0, 0, null))
        var result: Result<T>? = null
        try {
            MainLoop.post {
                result = runCatching(work)
                SetEvent(done)
            }
            assertEquals(0u, WaitForSingleObject(done, 5_000u))
            return result!!.getOrThrow()
        } finally { CloseHandle(done) }
    }

    private fun query(element: COpaquePointer, iid: String) =
        assertNotNull(acquire("QueryInterface($iid)") { element.get(0, guid(iid), it) })

    fun fragment(access: WinAccess): COpaquePointer {
        val provider = onWindow { assertNotNull(access.acquireProvider()) }
        try { return query(provider, "{f7063da8-8359-439c-9297-bbc5299a7d87}") }
        finally { provider.release() }
    }

    private fun byId(element: COpaquePointer, slot: Int, id: Int, out: COpaquePointer): Int {
        val call = element.method(slot).reinterpret<CFunction<(COpaquePointer?, Int, COpaquePointer?) -> Int>>()
        return call(element, id, out)
    }

    fun first(fragment: COpaquePointer) = assertNotNull(acquire("FirstChild") { byId(fragment, 3, 3, it) })
    fun next(fragment: COpaquePointer) = acquire("NextSibling") { byId(fragment, 3, 1, it) }

    fun orientation(fragment: COpaquePointer): Int = memScoped {
        val simple = query(fragment, "{d6dd68d1-86fd-4332-8666-9abedea2d24c}")
        val result = alloc<VARIANT>()
        VariantInit(result.ptr)
        try {
            byId(simple, 5, 30023, result.ptr).checkResult("GetPropertyValue(Orientation)")
            assertEquals(VT_I4.toInt(), result.vt.toInt())
            result.lVal
        } finally { VariantClear(result.ptr) }
    }

    fun pattern(fragment: COpaquePointer, id: Int) = assertNotNull(optionalPattern(fragment, id))

    fun optionalPattern(fragment: COpaquePointer, id: Int): COpaquePointer? {
        val simple = query(fragment, "{d6dd68d1-86fd-4332-8666-9abedea2d24c}")
        return acquire("GetPatternProvider($id)") { byId(simple, 4, id, it) }
    }

    fun assertProgress(fragment: COpaquePointer) = memScoped {
        val simple = query(fragment, "{d6dd68d1-86fd-4332-8666-9abedea2d24c}")
        val live = alloc<VARIANT>()
        VariantInit(live.ptr)
        try {
            byId(simple, 5, 30135, live.ptr).checkResult("GetPropertyValue(LiveSetting)")
            assertEquals(VT_EMPTY.toInt(), live.vt.toInt())
        } finally { VariantClear(live.ptr) }
        val provider = pattern(fragment, 10003)
        val flag = alloc<IntVar>()
        provider.get(5, flag.ptr).checkResult("get_IsReadOnly")
        assertTrue(flag.value != 0)
        val number = alloc<DoubleVar>()
        provider.get(4, number.ptr).checkResult("get_Value")
        assertEquals(.5, number.value)
        assertTrue(setRange(provider, .8) < 0)
    }

    fun selected(item: COpaquePointer): Boolean = memScoped {
        val value = alloc<IntVar>()
        item.get(6, value.ptr).checkResult("get_IsSelected")
        value.value != 0
    }

    fun setRange(bar: COpaquePointer, value: Double): Int =
        bar.method(3).reinterpret<CFunction<(COpaquePointer?, Double) -> Int>>()(bar, value)

    fun setText(field: COpaquePointer, value: String) = memScoped { field.get(3, value.wcstr.ptr) }

    fun assertProtected(field: COpaquePointer) = memScoped {
        val value = alloc<BSTRVar>()
        value.value = null
        try {
            assertEquals(E_ACCESSDENIED.toInt(), field.get(4, value.ptr))
            assertNull(value.value)
        } finally { SysFreeString(value.value) }
    }
}

/** The client lives in a separate MTA thread. Keep dispatching the application's real window messages. */
internal fun automation(window: HWND, check: Automation.() -> Unit) = memScoped {
    val worker = SerialQueue("Kit.UIAutomation")
    var finished: Result<Unit>? = null
    worker.post {
        val outcome = runCatching {
            CoInitializeEx(null, COINIT_MULTITHREADED).checkResult("CoInitializeEx")
            try { memScoped { Automation(this, window).check() } } finally { CoUninitialize() }
        }
        MainLoop.post { finished = outcome }
    }
    val message = alloc<MSG>()
    val deadline = GetTickCount64() + 15_000uL
    while (finished == null) {
        if (GetTickCount64() >= deadline) fail("Timed out waiting for the UI Automation client")
        if (PeekMessageW(message.ptr, null, 0u, 0u, PM_REMOVE.toUInt()) == 0) Sleep(1u)
        else {
            TranslateMessage(message.ptr)
            DispatchMessageW(message.ptr)
        }
    }
    finished!!.getOrThrow()
}
