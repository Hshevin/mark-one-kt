#pragma once

// Own a single clipped child HWND. Its descendants (including WebView controllers)
// always receive coordinates relative to the full view rather than the visible area.
struct NativePlane {
    HWND plane, owner;
    bool placed;
};

static LRESULT CALLBACK childPlaneMessage(HWND hwnd, UINT message, WPARAM w, LPARAM l, UINT_PTR key, DWORD_PTR data) {
    auto *p = (NativePlane *)data;
    if (message == WM_NCDESTROY) {
        p->plane = nullptr;
        RemoveWindowSubclass(hwnd, childPlaneMessage, key);
    }
    return DefSubclassProc(hwnd, message, w, l);
}

int marki_child_win32(void) { return 1; }
void *marki_child_open(void *window, void *hwnd) {
    HWND root = hwnd ? (HWND)hwnd : (window ? ((Kit *)window)->window : nullptr);
    if (!root) return nullptr;
    auto *p = (NativePlane *)calloc(1, sizeof(NativePlane));
    if (!p) return nullptr;
    p->owner = root;
    p->plane = CreateWindowExW(WS_EX_CONTROLPARENT, L"STATIC", L"",
        WS_CHILD | WS_CLIPSIBLINGS | WS_CLIPCHILDREN | SS_NOTIFY, 0, 0, 1, 1,
        root, nullptr, GetModuleHandleW(nullptr), nullptr);
    if (!p->plane || !SetWindowSubclass(p->plane, childPlaneMessage, 1, (DWORD_PTR)p)) {
        if (p->plane) DestroyWindow(p->plane);
        free(p);
        return nullptr;
    }
    return p;
}

void *marki_child_parent(void *plane) { return ((NativePlane *)plane)->plane; }

int marki_child_focused(void *plane) {
    auto *p = (NativePlane *)plane;
    HWND current = GetFocus();
    return current && p->plane && (current == p->plane || IsChild(p->plane, current));
}

void marki_child_return_focus(void *plane) {
    auto *p = (NativePlane *)plane;
    if (marki_child_focused(p)) SetFocus(p->owner);
}

void marki_child_place(void *plane, double x, double y, double w, double h,
                       double left, double top, double right, double bottom, double density) {
    auto *p = (NativePlane *)plane;
    if (!p->plane) return;
    int a = (int)round(x * density), b = (int)round(y * density);
    HRGN clip = CreateRectRgn((int)ceil(left * density) - a, (int)ceil(top * density) - b,
                              (int)floor(right * density) - a, (int)floor(bottom * density) - b);
    const bool previous = p->placed;
    p->placed = false;
    if (clip && SetWindowRgn(p->plane, clip, FALSE)) {
        // SetWindowRgn transfers ownership only on success.
        p->placed = SetWindowPos(p->plane, nullptr, a, b, (int)ceil(w * density), (int)ceil(h * density),
            SWP_NOZORDER | SWP_NOACTIVATE) != FALSE;
    } else if (clip) DeleteObject(clip);
    if (!p->placed) ShowWindow(p->plane, SW_HIDE);
    else if (previous) RedrawWindow(p->plane, nullptr, nullptr, RDW_INVALIDATE | RDW_ALLCHILDREN);
}

void marki_child_visible(void *plane, int visible) {
    auto *p = (NativePlane *)plane;
    if (!p->plane) return;
    if (!visible) marki_child_return_focus(p);
    EnableWindow(p->plane, visible && p->placed);
    ShowWindow(p->plane, visible && p->placed ? SW_SHOWNOACTIVATE : SW_HIDE);
}

void marki_child_close(void *plane) {
    auto *p = (NativePlane *)plane;
    if (p->plane) {
        RemoveWindowSubclass(p->plane, childPlaneMessage, 1);
        DestroyWindow(p->plane);
    }
    free(p);
}
