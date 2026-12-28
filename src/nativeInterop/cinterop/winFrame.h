#pragma once
#include "frame.h"
#include <dxgi.h>

// The worker owns only an output and an address for a wake-up message. No pointers to
// Kit, Kotlin or the subclass cross the wait. Closing a view never joins a driver call.
struct VBlankWait {
    LONG refs, busy;
    HWND window;
    HMONITOR monitor;
    UINT message;
    UINT_PTR cookie;
    long long token;
    volatile LONG64 nanos;
    bool reselect;
    IDXGIFactory1 *factory;
    IDXGIOutput *output;
};

struct FrameAncestor {
    HWND window;
    FrameAncestor *next;
};

struct WinFrameSource {
    HWND window, root;
    FrameAncestor *ancestors;
    HMONITOR monitor;
    UINT message;
    UINT_PTR cookie;
    bool visible, rebind;
    void *owner;
    KitFrameSignal signal;
    long long pending;
    VBlankWait *wait;
};

static void releaseWait(VBlankWait *wait) {
    if (wait && InterlockedDecrement(&wait->refs) == 0) {
        release(wait->output);
        release(wait->factory);
        free(wait);
    }
}

static bool selectOutput(VBlankWait *wait) {
    if (!wait->reselect && wait->output && wait->factory->IsCurrent()) return true;
    release(wait->output);
    release(wait->factory);
    if (FAILED(CreateDXGIFactory1(__uuidof(IDXGIFactory1), (void **)&wait->factory))) return false;
    // A discrete render device and the adapter driving this monitor can differ.
    for (UINT i = 0; ; ++i) {
        IDXGIAdapter1 *adapter = nullptr;
        if (FAILED(wait->factory->EnumAdapters1(i, &adapter))) break;
        for (UINT j = 0; ; ++j) {
            IDXGIOutput *output = nullptr;
            if (FAILED(adapter->EnumOutputs(j, &output))) break;
            DXGI_OUTPUT_DESC desc = {};
            if (SUCCEEDED(output->GetDesc(&desc)) && desc.AttachedToDesktop && desc.Monitor == wait->monitor) {
                wait->output = output;
                break;
            }
            release(output);
        }
        release(adapter);
        if (wait->output) return true;
    }
    return false;
}

static DWORD WINAPI waitForFrame(void *data) {
    VBlankWait *wait = (VBlankWait *)data;
    const long long token = wait->token;
    LARGE_INTEGER frequency, now;
    long long nanos = 0;
    if (selectOutput(wait) && wait->output->WaitForVBlank() == S_OK &&
        QueryPerformanceCounter(&now) && QueryPerformanceFrequency(&frequency)) {
        nanos = (now.QuadPart / frequency.QuadPart) * 1000000000LL +
                (now.QuadPart % frequency.QuadPart) * 1000000000LL / frequency.QuadPart;
    } else {
        release(wait->output);
    }
    InterlockedExchange64(&wait->nanos, nanos);
    InterlockedExchange(&wait->busy, 0);
    PostMessageW(wait->window, wait->message, wait->cookie, (LPARAM)token);
    releaseWait(wait);
    return 0;
}

static bool refreshFrameBinding(WinFrameSource *f, bool checkMonitor) {
    bool visible = f->window && f->root && IsWindowVisible(f->window) && !IsIconic(f->root);
    if (!checkMonitor && visible == f->visible) return false;
    HMONITOR monitor = visible ? MonitorFromWindow(f->window, MONITOR_DEFAULTTONEAREST) : nullptr;
    if (visible == f->visible && monitor == f->monitor) return false;
    f->visible = visible;
    f->monitor = monitor;
    f->rebind = true;
    return true;
}

int marki_frame_visible(void *clock) {
    WinFrameSource *f = (WinFrameSource *)clock;
    // A tick can discover that an ancestor became hidden before any child notification.
    // Remember that observation so the next show or paint can wake the suspended group.
    refreshFrameBinding(f, false);
    return f->visible;
}

int marki_frame_request(void *clock, long long token) {
    WinFrameSource *f = (WinFrameSource *)clock;
    if (!f->monitor) return 0;
    if (!f->wait) {
        VBlankWait *wait = (VBlankWait *)calloc(1, sizeof(VBlankWait));
        if (!wait) return 0;
        wait->refs = 1;
        wait->window = f->window;
        wait->message = f->message;
        wait->cookie = f->cookie;
        f->wait = wait;
    }
    f->pending = token;
    VBlankWait *wait = f->wait;
    // Keep this one slot for the entire source lifetime. While the driver is stalled,
    // visibility and output changes only update the UI's desired binding and token.
    if (InterlockedCompareExchange(&wait->busy, 1, 0)) return 1;
    wait->reselect = f->rebind || wait->monitor != f->monitor;
    wait->monitor = f->monitor;
    wait->token = token;
    InterlockedIncrement(&wait->refs);
    if (QueueUserWorkItem(waitForFrame, wait, WT_EXECUTEDEFAULT)) {
        f->rebind = false;
        return 1;
    }
    f->rebind = true;
    InterlockedExchange(&wait->busy, 0);
    releaseWait(wait);
    f->pending = 0;
    return 0;
}

void marki_frame_cancel(void *clock) { ((WinFrameSource *)clock)->pending = 0; }

static void receiveFrame(WinFrameSource *f, long long token) {
    VBlankWait *wait = f->wait;
    if (!f->pending || !wait || wait->token != token || InterlockedCompareExchange(&wait->busy, 0, 0)) return;
    long long requested = f->pending;
    f->pending = 0;
    if (requested != token) {
        // The cancelled wait is over. Ask the UI to give a fresh native request a full
        // deadline. Never spend a new group on an old output's timestamp.
        f->signal(f->owner, 0, 0);
        return;
    }
    f->signal(f->owner, requested, InterlockedCompareExchange64(&wait->nanos, 0, 0));
}

static LRESULT CALLBACK frameMessage(HWND window, UINT message, WPARAM w, LPARAM l,
                                     UINT_PTR id, DWORD_PTR reference) {
    WinFrameSource *f = (WinFrameSource *)reference;
    if (message == f->message && w == id) {
        receiveFrame(f, (long long)l);
        return 0;
    }
    if (message == WM_NCDESTROY) {
        RemoveWindowSubclass(window, frameMessage, id);
        if (f->window == window) f->window = nullptr;
        if (f->root == window) f->root = nullptr;
        for (FrameAncestor *p = f->ancestors; p; p = p->next)
            if (p->window == window) p->window = nullptr;
    }
    if (message == WM_WINDOWPOSCHANGED || message == WM_SHOWWINDOW || message == WM_SIZE ||
        message == WM_DISPLAYCHANGE || message == WM_NCDESTROY || (message == WM_PAINT && !f->visible)) {
        if (refreshFrameBinding(f, true) || message == WM_DISPLAYCHANGE) {
            f->rebind = true;
            f->signal(f->owner, 0, 0);
        }
    }
    // DefSubclassProc can synchronously close the window and release f.
    return DefSubclassProc(window, message, w, l);
}

void *marki_frame_open(void *window, void *hwnd, void *owner, KitFrameSignal signal) {
    static LONG64 nextCookie;
    WinFrameSource *f = (WinFrameSource *)calloc(1, sizeof(WinFrameSource));
    if (!f) return nullptr;
    f->window = window ? ((Kit *)window)->window : (HWND)hwnd;
    f->root = GetAncestor(f->window, GA_ROOT);
    f->message = RegisterWindowMessageW(L"MarkI.Frame.VBlank");
    f->cookie = (UINT_PTR)InterlockedIncrement64(&nextCookie);
    f->owner = owner;
    f->signal = signal;
    refreshFrameBinding(f, true);
    if (!f->message || !f->root || !SetWindowSubclass(f->window, frameMessage, f->cookie, (DWORD_PTR)f)) {
        marki_frame_close(f);
        return nullptr;
    }
    // A container can show or hide its whole subtree without sending the child a message.
    // Stop at GA_ROOT: owners of top-level popups are not visibility ancestors.
    for (HWND child = f->window; child != f->root; ) {
        HWND parent = GetAncestor(child, GA_PARENT);
        FrameAncestor *entry = (FrameAncestor *)calloc(1, sizeof(FrameAncestor));
        if (!entry || !parent || parent == child ||
            !SetWindowSubclass(parent, frameMessage, f->cookie, (DWORD_PTR)f)) {
            free(entry);
            marki_frame_close(f);
            return nullptr;
        }
        entry->window = parent;
        entry->next = f->ancestors;
        f->ancestors = entry;
        child = parent;
    }
    return f;
}

void marki_frame_close(void *clock) {
    WinFrameSource *f = (WinFrameSource *)clock;
    if (f->window) RemoveWindowSubclass(f->window, frameMessage, f->cookie);
    while (f->ancestors) {
        FrameAncestor *entry = f->ancestors;
        f->ancestors = entry->next;
        if (entry->window) RemoveWindowSubclass(entry->window, frameMessage, f->cookie);
        free(entry);
    }
    releaseWait(f->wait);
    free(f);
}
