#pragma once
#include "frame.h"
#include <dxgi.h>

// The worker owns only an output and an address for a wake-up message. No pointers to
// Kit, Kotlin or the subclass cross the wait. Closing a view never joins a driver call.
struct VBlankWait {
    LONG refs, busy;
    void *volatile destination;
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
    bool visible, rebind, hooked;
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
    // A view can migrate while the driver is blocked. Only the wake-up address is
    // shared with attach/close. The original token always travels with this result.
    HWND target = (HWND)InterlockedCompareExchangePointer(&wait->destination, nullptr, nullptr);
    if (target) PostMessageW(target, wait->message, wait->cookie, (LPARAM)token);
    releaseWait(wait);
    return 0;
}

static LRESULT CALLBACK frameMessage(HWND, UINT, WPARAM, LPARAM, UINT_PTR, DWORD_PTR);

static void unwatchFrameWindows(WinFrameSource *f) {
    f->pending = 0;
    if (f->wait) InterlockedExchangePointer(&f->wait->destination, nullptr);
    if (f->hooked) RemoveWindowSubclass(f->window, frameMessage, f->cookie);
    f->hooked = false;
    f->root = nullptr;
    while (f->ancestors) {
        FrameAncestor *entry = f->ancestors;
        f->ancestors = entry->next;
        RemoveWindowSubclass(entry->window, frameMessage, f->cookie);
        free(entry);
    }
}

// Store the immediate parent first. A panel can be reparented without changing the
// target HWND or even the root, so comparing only the endpoints misses migrations.
static bool sameFrameWindows(WinFrameSource *f, HWND root) {
    if (!f->hooked || root != f->root) return false;
    HWND child = f->window;
    for (FrameAncestor *p = f->ancestors; p; p = p->next) {
        if (GetAncestor(child, GA_PARENT) != p->window) return false;
        child = p->window;
    }
    return child == root;
}

static void watchFrameWindows(WinFrameSource *f, HWND root, HWND retiring) {
    if (!root || root == retiring || !SetWindowSubclass(f->window, frameMessage, f->cookie, (DWORD_PTR)f)) return;
    f->hooked = true;
    f->root = root;
    FrameAncestor **tail = &f->ancestors;
    for (HWND child = f->window; child != root; ) {
        HWND parent = GetAncestor(child, GA_PARENT);
        FrameAncestor *entry = (FrameAncestor *)calloc(1, sizeof(FrameAncestor));
        if (!entry || !parent || parent == child || parent == retiring ||
            !SetWindowSubclass(parent, frameMessage, f->cookie, (DWORD_PTR)f)) {
            free(entry);
            unwatchFrameWindows(f);
            return;
        }
        entry->window = parent;
        *tail = entry;
        tail = &entry->next;
        child = parent;
    }
    if (f->wait) InterlockedExchangePointer(&f->wait->destination, f->window);
}

int marki_frame_host_visible(void *window, void *hwnd) {
    HWND target = window ? ((Kit *)window)->window : (HWND)hwnd;
    HWND root = target ? GetAncestor(target, GA_ROOT) : nullptr;
    return root && IsWindowVisible(target) && !IsIconic(root);
}

static int refreshFrameBinding(WinFrameSource *f, HWND target, bool retry, HWND retiring = nullptr) {
    bool changed = target || retiring;
    if (target || retiring) {
        unwatchFrameWindows(f);
        if (target) f->window = target;
        if (retiring && f->window == retiring) f->window = nullptr;
    }
    HWND root = f->window ? GetAncestor(f->window, GA_ROOT) : nullptr;
    if (f->hooked && !sameFrameWindows(f, root)) {
        unwatchFrameWindows(f);
        changed = true;
    }
    if (f->window && !f->hooked && (changed || retry)) {
        watchFrameWindows(f, root, retiring);
        changed = true;
    }
    bool visible = root && IsWindowVisible(f->window) && !IsIconic(root);
    HMONITOR monitor = visible ? MonitorFromWindow(f->window, MONITOR_DEFAULTTONEAREST) : nullptr;
    if (changed || f->visible != visible || f->monitor != monitor) {
        changed = true;
        f->pending = 0;
        f->rebind = true;
        f->visible = visible;
        f->monitor = monitor;
    }
    return (visible ? MARKI_FRAME_VISIBLE : 0) | (changed ? MARKI_FRAME_CHANGED : 0) |
           (f->window && !f->hooked ? MARKI_FRAME_UNBOUND : 0);
}

int marki_frame_sync(void *clock, void *hwnd, int retry) {
    return refreshFrameBinding((WinFrameSource *)clock, (HWND)hwnd, retry != 0);
}

int marki_frame_visible(void *clock) {
    return (marki_frame_sync(clock, nullptr, 0) & MARKI_FRAME_VISIBLE) != 0;
}

int marki_frame_request(void *clock, long long token) {
    WinFrameSource *f = (WinFrameSource *)clock;
    if (!f->hooked || !f->monitor) return 0;
    if (!f->wait) {
        VBlankWait *wait = (VBlankWait *)calloc(1, sizeof(VBlankWait));
        if (!wait) return 0;
        wait->refs = 1;
        wait->destination = f->window;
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
    if (requested != token || (refreshFrameBinding(f, nullptr, false) & MARKI_FRAME_CHANGED)) {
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
    if (message == WM_WINDOWPOSCHANGED || message == WM_SHOWWINDOW || message == WM_SIZE ||
        message == WM_DISPLAYCHANGE || message == WM_NCDESTROY || message == WM_PAINT) {
        int state = refreshFrameBinding(f, nullptr, false, message == WM_NCDESTROY ? window : nullptr);
        if ((state & MARKI_FRAME_CHANGED) || message == WM_DISPLAYCHANGE) {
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
    f->message = RegisterWindowMessageW(L"MarkI.Frame.VBlank");
    f->cookie = (UINT_PTR)InterlockedIncrement64(&nextCookie);
    f->owner = owner;
    f->signal = signal;
    if (f->message) refreshFrameBinding(f, nullptr, true);
    if (!f->hooked) {
        marki_frame_close(f);
        return nullptr;
    }
    return f;
}

void marki_frame_close(void *clock) {
    WinFrameSource *f = (WinFrameSource *)clock;
    unwatchFrameWindows(f);
    releaseWait(f->wait);
    free(f);
}
