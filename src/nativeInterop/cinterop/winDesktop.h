#pragma once

static UINT desktopDpi(HMONITOR monitor, double fallback) {
    // Query effective, not raw panel DPI. Older systems may have only system-wide scaling.
    HMODULE shcore = LoadLibraryExW(L"shcore.dll", nullptr, LOAD_LIBRARY_SEARCH_SYSTEM32);
    UINT x = 0, y = 0;
    if (shcore) {
        auto dpi = (HRESULT (WINAPI *)(HMONITOR, int, UINT *, UINT *))GetProcAddress(shcore, "GetDpiForMonitor");
        if (!dpi || FAILED(dpi(monitor, 0, &x, &y))) x = 0;
        FreeLibrary(shcore);
    }
    return x ? x : (UINT)round(fallback * 96.);
}

static void desktopDecorations(RECT *box, UINT dpi) {
    auto adjust = (BOOL (WINAPI *)(LPRECT, DWORD, BOOL, DWORD, UINT))
        GetProcAddress(GetModuleHandleW(L"user32"), "AdjustWindowRectExForDpi");
    if (!adjust || !adjust(box, WS_OVERLAPPEDWINDOW, FALSE, 0, dpi))
        AdjustWindowRect(box, WS_OVERLAPPEDWINDOW, FALSE);
}

int marki_desktop_frame(void *window, KitDesktopFrame *out) {
    Kit *k = (Kit *)window;
    RECT area;
    POINT origin = {};
    if (!k->window || !GetClientRect(k->window, &area) || !ClientToScreen(k->window, &origin)) return 0;
    int order = 0;
    for (HWND prev = k->window; order < 4096 && (prev = GetWindow(prev, GW_HWNDPREV)); ) ++order;
    *out = {(double)origin.x, (double)origin.y, (area.right - area.left) / k->scale,
        (area.bottom - area.top) / k->scale, k->scale, IsWindowVisible(k->window) && !IsIconic(k->window), order};
    return 1;
}

int marki_desktop_screen(void *window, double x, double y, KitDesktopFrame *out) {
    Kit *k = (Kit *)window;
    POINT point = {(LONG)round(x), (LONG)round(y)};
    HMONITOR monitor = MonitorFromPoint(point, MONITOR_DEFAULTTONEAREST);
    MONITORINFO info = {};
    info.cbSize = sizeof(info);
    if (!monitor || !GetMonitorInfoW(monitor, &info)) return 0;
    RECT r = info.rcWork;
    if (r.left >= r.right || r.top >= r.bottom) return 0;
    *out = {(double)r.left, (double)r.top, (double)(r.right - r.left), (double)(r.bottom - r.top),
        desktopDpi(monitor, k->scale) / 96., 1, 0};
    return 1;
}

int marki_desktop_place(void *window, double x, double y, double width, double height) {
    Kit *k = (Kit *)window;
    KitDesktopFrame screen;
    if (!k->window || !marki_desktop_screen(window, x, y, &screen)) return 0;
    RECT r = {0, 0, (LONG)round(width * screen.units), (LONG)round(height * screen.units)};
    desktopDecorations(&r, (UINT)round(screen.units * 96.));
    int w = (int)fmin(screen.width, r.right - r.left), h = (int)fmin(screen.height, r.bottom - r.top);
    int left = (int)fmax(screen.x, fmin(round(x) + r.left, screen.x + screen.width - w));
    int top = (int)fmax(screen.y, fmin(round(y) + r.top, screen.y + screen.height - h));
    if (IsIconic(k->window) || IsZoomed(k->window)) ShowWindow(k->window, SW_RESTORE);
    return SetWindowPos(k->window, nullptr, left, top, w, h, SWP_NOZORDER | SWP_NOACTIVATE);
}

void marki_desktop_show(void *parent, void *child, int visible, void (*closed)(void *)) {
    Kit *k = (Kit *)child;
    k->childClosed = closed;
    SetWindowLongPtrW(k->window, GWLP_HWNDPARENT, (LONG_PTR)((Kit *)parent)->window);
    k->hidden = !visible;
    if (!visible) return;
    ShowWindow(k->window, SW_SHOW);
    UpdateWindow(k->window);
}

void marki_desktop_activate(void *window) {
    Kit *k = (Kit *)window;
    if (!k->window) return;
    if (IsIconic(k->window)) ShowWindow(k->window, SW_RESTORE);
    SetForegroundWindow(k->window);
}
