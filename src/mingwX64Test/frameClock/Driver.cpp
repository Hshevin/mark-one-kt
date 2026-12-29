// Compile the production header against a deliberately stalled work queue. No desktop,
// graphics driver, Windows SDK, network connection, system input or timing assumptions.
#include <cstdint>
#include <cstdio>
#include <cstdlib>

#define CHECK(test) do { if (!(test)) { std::fprintf(stderr, "line %d: %s\n", __LINE__, #test); std::exit(1); } } while (0)

using DWORD = unsigned;
using UINT = unsigned;
using LONG = int;
using LONG64 = long long;
using WPARAM = uintptr_t;
using LPARAM = intptr_t;
using LRESULT = intptr_t;
using UINT_PTR = uintptr_t;
using DWORD_PTR = uintptr_t;
struct LARGE_INTEGER { LONG64 QuadPart; };
struct Window;
using HWND = Window *;
struct Kit { HWND window; };
using Procedure = LRESULT (*)(HWND, UINT, WPARAM, LPARAM, UINT_PTR, DWORD_PTR);
#define WINAPI
#define CALLBACK
#define __uuidof(type) 1
#define FAILED(result) ((result) < 0)
#define SUCCEEDED(result) ((result) >= 0)
#define InterlockedIncrement(p) __sync_add_and_fetch(p, 1)
#define InterlockedIncrement64 InterlockedIncrement
#define InterlockedDecrement(p) __sync_sub_and_fetch(p, 1)
#define InterlockedExchange(p, v) __atomic_exchange_n(p, v, __ATOMIC_SEQ_CST)
#define InterlockedExchange64 InterlockedExchange
#define InterlockedExchangePointer InterlockedExchange
#define InterlockedCompareExchange(p, v, old) __sync_val_compare_and_swap(p, old, v)
#define InterlockedCompareExchange64 InterlockedCompareExchange
#define InterlockedCompareExchangePointer InterlockedCompareExchange
enum { S_OK, GA_PARENT, GA_ROOT, WM_PAINT, WM_WINDOWPOSCHANGED, WM_SHOWWINDOW, WM_SIZE,
       WM_DISPLAYCHANGE, WM_NCDESTROY, WT_EXECUTEDEFAULT, MONITOR_DEFAULTTONEAREST };

#include <dxgi.h>

struct Window {
    HWND parent;
    bool shown = true;
    bool allowHook = true;
    Procedure hook = nullptr;
    UINT_PTR id = 0;
    DWORD_PTR reference = 0;
    void send(UINT message, WPARAM w = 0, LPARAM l = 0) {
        if (hook) hook(this, message, w, l, id, reference);
    }
};

static HMONITOR screen = firstMonitor;
static int hookAttempts;
static HMONITOR MonitorFromWindow(HWND, int) { return screen; }
static bool IsIconic(HWND) { return false; }
static bool IsWindowVisible(HWND w) {
    for (; w; w = w->parent) if (!w->shown) return false;
    return true;
}
static HWND GetAncestor(HWND w, int kind) {
    if (kind == GA_PARENT) return w->parent;
    while (w->parent) w = w->parent;
    return w;
}
static UINT RegisterWindowMessageW(const wchar_t *) { return 0xc000; }
static bool SetWindowSubclass(HWND w, Procedure hook, UINT_PTR id, DWORD_PTR reference) {
    ++hookAttempts;
    if (!w->allowHook) return false;
    CHECK(!w->hook);
    w->hook = hook;
    w->id = id;
    w->reference = reference;
    return true;
}
static void RemoveWindowSubclass(HWND w, Procedure, UINT_PTR id) {
    if (w->id == id) w->hook = nullptr;
}
static LRESULT DefSubclassProc(HWND, UINT, WPARAM, LPARAM) { return 0; }
static LONG64 ticks;
static bool QueryPerformanceCounter(LARGE_INTEGER *value) { value->QuadPart = ++ticks; return true; }
static bool QueryPerformanceFrequency(LARGE_INTEGER *value) { value->QuadPart = 1; return true; }
template<class T> static void release(T *&object) {
    if (object) object->Release();
    object = nullptr;
}

static struct { HWND window; UINT message; WPARAM w; LPARAM l; } notice;
static struct { DWORD (*run)(void *); void *context; } work;
static int submissions;
static bool acceptWork = true, acceptPost = true;
static bool PostMessageW(HWND target, UINT message, WPARAM w, LPARAM l) {
    if (!acceptPost) return false;
    CHECK(!notice.window);
    notice = { target, message, w, l };
    return true;
}
static bool QueueUserWorkItem(DWORD (*run)(void *), void *context, int) {
    CHECK(!work.run && "The previous wait is still pending");
    if (!acceptWork) return false;
    work = { run, context };
    ++submissions;
    return true;
}
static void finishWorker() {
    CHECK(work.run);
    work.run(work.context);
    work = {};
}
static void dispatchNotice() {
    const auto result = notice;
    notice = {};
    if (result.window) result.window->send(result.message, result.w, result.l);
}

#include "winFrame.h"

#ifdef MARKI_CLOCK_BRIDGE
// Host-only entry points for the deterministic Kotlin/Native binding tests.
static Window left{nullptr}, right{nullptr}, leftPanel{&left}, rightPanel{&right};
static Window first{&leftPanel}, second{&rightPanel}, sibling{&right};
extern "C" {
void *driver_window(int index) {
    HWND handles[] = { &left, &right, &leftPanel, &rightPanel, &first, &second, &sibling };
    return handles[index];
}
void driver_parent(void *window, void *parent) { ((HWND)window)->parent = (HWND)parent; }
void driver_visible(void *window, int value) { ((HWND)window)->shown = value; }
void driver_allow(void *window, int value) { ((HWND)window)->allowHook = value; }
void driver_retire(void *window) { ((HWND)window)->send(WM_NCDESTROY); }
void driver_move(void *window) { ((HWND)window)->send(WM_WINDOWPOSCHANGED); }
void driver_output(int index, int available) {
    screen = index ? secondMonitor : firstMonitor;
    failedMonitor = available ? nullptr : screen;
}
int driver_hooked(void *window) { return ((HWND)window)->hook != nullptr; }
int driver_attempts() { return hookAttempts; }
int driver_submissions() { return submissions; }
int driver_pending() { return work.run != nullptr; }
int driver_live() { return liveObjects; }
void driver_accept(int submit, int post) { acceptWork = submit; acceptPost = post; }
void driver_finish() { finishWorker(); }
void driver_dispatch() { dispatchNotice(); }
}
#else
static void completeWait() {
    finishWorker();
    dispatchNotice();
}

struct Client {
    void *source;
    long long ticket = 0;
    int deliveries = 0;

    void arm() {
        marki_frame_cancel(source);
        if (marki_frame_visible(source)) CHECK(marki_frame_request(source, ++ticket));
    }
    static void signal(void *data, long long ticket, long long nanos) {
        auto *client = static_cast<Client *>(data);
        if (!ticket) return client->arm();
        CHECK(ticket == client->ticket && nanos > 0);
        if (marki_frame_visible(client->source)) ++client->deliveries;
    }
};

int main() {
    Window root{nullptr}, panel{&root}, group{&panel}, child{&group};
    Client client{};
    client.source = marki_frame_open(nullptr, &child, &client, Client::signal);
    CHECK(client.source);
    client.arm();

    for (int i = 0; i < 100; ++i) {
        panel.shown = false;
        panel.send(WM_SHOWWINDOW);
        panel.shown = true;
        panel.send(WM_SHOWWINDOW);
    }
    for (int i = 0; i < 100; ++i) {
        screen = i % 2 ? secondMonitor : firstMonitor;
        root.send(WM_DISPLAYCHANGE);
    }
    CHECK(submissions == 1);
    completeWait();
    CHECK(lastWait == firstMonitor && client.deliveries == 0 && submissions == 2);
    completeWait();
    CHECK(lastWait == secondMonitor && client.deliveries == 1 && !work.run);

    CHECK(root.hook && panel.hook && group.hook && child.hook);

    // Only a middle ancestor gets a visibility notification.
    client.arm();
    group.shown = false;
    group.send(WM_WINDOWPOSCHANGED);
    completeWait();
    CHECK(!work.run && client.deliveries == 1);
    group.shown = true;
    group.send(WM_WINDOWPOSCHANGED);
    completeWait();
    CHECK(client.deliveries == 2);

    // A signal discovers the hide. Only a child paint reports recovery.
    client.arm();
    panel.shown = false;
    completeWait();
    CHECK(client.deliveries == 2 && !work.run);
    panel.shown = true;
    child.send(WM_PAINT);
    completeWait();
    CHECK(client.deliveries == 3);

    client.arm();
    marki_frame_close(client.source);
    CHECK(!root.hook && !panel.hook && !group.hook && !child.hook);
    completeWait();
    CHECK(!work.run && liveObjects == 0 && client.deliveries == 3);
    // Rolling back a partially installed chain must not leave a hook with dangling data.
    panel.allowHook = false;
    CHECK(!marki_frame_open(nullptr, &child, &client, Client::signal));
    CHECK(!root.hook && !panel.hook && !group.hook && !child.hook);
    std::puts("Passed stalled wait, latest monitor, ancestor show, paint recovery, close and hook rollback");
}
#endif
