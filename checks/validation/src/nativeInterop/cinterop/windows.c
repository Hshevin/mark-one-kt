#define PSAPI_VERSION 1
#include <windows.h>
#include <psapi.h>
#include <math.h>
#include "events.h"

long long probe_peak_bytes(void) {
    PROCESS_MEMORY_COUNTERS usage;
    return GetProcessMemoryInfo(GetCurrentProcess(), &usage, sizeof(usage)) ? (long long)usage.PeakWorkingSetSize : -1;
}

int probe_event(int event, double x, double y, double scale) {
    HWND window = FindWindowW(L"io.github.hshevin.marki.validation", L"MarkI validation");
    if (!window || GetWindowThreadProcessId(window, NULL) != GetCurrentThreadId()) return 0;
    POINT p = { (LONG)round(x * scale), (LONG)round(y * scale) };
    if (event == PROBE_TEXT) {
        HWND field = GetFocus();
        return field && IsChild(window, field) && SetWindowTextW(field, L"probe");
    }
    if (event == PROBE_WHEEL) {
        if (!ClientToScreen(window, &p)) return 0;
        SendMessageW(window, WM_MOUSEWHEEL, MAKEWPARAM(0, -WHEEL_DELTA), MAKELPARAM(p.x, p.y));
    } else if (event == PROBE_DOWN || event == PROBE_UP) {
        SendMessageW(window, event == PROBE_DOWN ? WM_LBUTTONDOWN : WM_LBUTTONUP,
                     event == PROBE_DOWN ? MK_LBUTTON : 0, MAKELPARAM(p.x, p.y));
    } else {
        int vk = event == PROBE_F6 ? VK_F6 : event == PROBE_TAB ? VK_TAB : event == PROBE_SPACE ? VK_SPACE : VK_ESCAPE;
        // The MarkI message loop translates key events before DispatchMessage.
        HWND receiver = GetFocus();
        if (!receiver || (receiver != window && !IsChild(window, receiver))) receiver = window;
        return PostMessageW(receiver, WM_KEYDOWN, vk, 1) && PostMessageW(receiver, WM_KEYUP, vk, 0xc0000001);
    }
    return 1;
}

static long long ticks(FILETIME t) {
    return ((long long)t.dwHighDateTime << 32) | t.dwLowDateTime;
}

long long probe_cpu_ns(void) {
    FILETIME start, end, kernel, user;
    if (!GetProcessTimes(GetCurrentProcess(), &start, &end, &kernel, &user)) return -1;
    return (ticks(kernel) + ticks(user)) * 100;
}

long long probe_resident_bytes(void) {
    PROCESS_MEMORY_COUNTERS usage;
    return GetProcessMemoryInfo(GetCurrentProcess(), &usage, sizeof(usage)) ? (long long)usage.WorkingSetSize : -1;
}
