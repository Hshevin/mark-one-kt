// A single non-activating HWND. Only the synthetic swap chain is sampled.
#include "../../src/nativeInterop/cinterop/win32.cpp"

static long long nowNs() {
    LARGE_INTEGER t, f;
    QueryPerformanceCounter(&t);
    QueryPerformanceFrequency(&f);
    return t.QuadPart / f.QuadPart * 1000000000LL + t.QuadPart % f.QuadPart * 1000000000LL / f.QuadPart;
}

struct Sample {
    static constexpr int count = 180;
    Kit *kit;
    int signals, paints, partial, accepted, covered, software, failures, other, reads, mismatches;
    bool waiting, unavailable, gpu, patch;
    long long native, arrival;
    unsigned color;
    static constexpr unsigned marker = 0xff61d8b3;
    static void paint(void *owner, void *canvas, double w, double h, double, int) {
        Sample &s = *(Sample *)owner;
        ++s.paints;
        s.gpu = s.kit->drawing.hardware;
        double r[4] = {};
        s.patch = marki_paint_area(canvas, r) && r[0] > 0 && r[1] > 0 &&
            r[0] <= 32 && r[1] <= 88 && r[0]+r[2] >= 352 && r[1]+r[3] >= 112 &&
            r[2] < 324 && r[3] < 28;
        if (s.patch) ++s.partial;
        else {
            marki_fill(canvas, 0, 0, w, h, 0xff11213a);
            marki_fill(canvas, 32, 32, 16, 16, marker);
            marki_text(canvas, 64, 22, 292, 36, "MarkI Render Test", 20, 0xfff5faff, 1, 0, 0);
        }
        s.color = s.signals & 1 ? 0xff539de8 : 0xff579fe9;
        marki_fill(canvas, 32, 88, 320, 24, 0xff243e61);
        marki_fill(canvas, 32, 88, 8 + 312.*s.signals/count, 24, s.color);
    }
    static void signal(void *owner, long long token, long long stamp) {
        Sample &s = *(Sample *)owner;
        if (!s.waiting || token != s.signals + 1) return;
        s.arrival = nowNs();
        s.waiting = false;
        if (stamp <= 0) s.unavailable = true;
        else {
            s.native = stamp;
            ++s.signals;
        }
    }
    void pixels() {
        auto &t = kit->target;
        if (!t.swap) return;
        const double z = kit->scale;
        HRESULT hr = t.readBuffer((UINT)ceil(48*z), (UINT)ceil(108*z), [&](const unsigned *p, UINT stride) {
            auto pixel = [&](int x, int y) {
                return p[(UINT)(y*z)*(stride/4)+(UINT)(x*z)] & 0xffffff;
            };
            ++reads;
            unsigned a = pixel(40,40), b = pixel(36,100);
            if (a != (marker & 0xffffff) || b != (color & 0xffffff)) ++mismatches;
            printf("read=%d marker=%06x patch=%06x expected=%06x mismatches=%d\n",
                signals, a, b, color & 0xffffff, mismatches);
        });
        if (FAILED(hr)) ++failures;
    }
    static LRESULT CALLBACK observe(HWND window, UINT msg, WPARAM w, LPARAM l, UINT_PTR, DWORD_PTR data) {
        if (msg != WM_PAINT) return DefSubclassProc(window,msg,w,l);
        auto &s = *(Sample *)data;
        const int before = s.paints;
        LRESULT result = DefSubclassProc(window,msg,w,l);
        if (s.paints == before) return result;
        auto &t = s.kit->target;
        HRESULT hr = t.lastResult;
        if (FAILED(hr)) ++s.failures;
        else if (!s.gpu) ++s.software;
        else if (hr == S_OK) ++s.accepted;
        else if (hr == DXGI_STATUS_OCCLUDED) ++s.covered;
        else ++s.other;
        printf("paint=%d signal=%d vblankNs=%lld uiNs=%lld finishNs=%lld gpu=%d hr=%08lx partial=%d valid=%d\n",
            s.paints,s.signals,s.native,s.arrival,nowNs(),s.gpu,(unsigned long)hr,s.patch,t.valid);
        return result;
    }
};

int main() {
    const long long start = nowNs();
    marki_prepare_window();
    Sample s = {};
    KitEvents e = {};
    e.owner = &s;
    e.paint = Sample::paint;
    e.pointer = [](void *, int, double, double, double, double, int) {};
    e.blur = [](void *) {};
    e.allow = [](void *, int) { return 1; };
    e.key = [](void *, const char *, int) { return 0; };
    s.kit = (Kit *)marki_create(&e, "io.github.hshevin.marki.presentation", "MarkI Render Test", 384,144,384,144);
    if (!s.kit) return 2;
    HWND window = s.kit->window;
    DWORD pid = 0;
    GetWindowThreadProcessId(window, &pid);
    const LONG_PTR flags = WS_EX_NOACTIVATE | WS_EX_TOOLWINDOW;
    SetWindowLongPtrW(window, GWL_EXSTYLE, GetWindowLongPtrW(window,GWL_EXSTYLE) | flags);
    if (pid != GetCurrentProcessId() || (GetWindowLongPtrW(window,GWL_EXSTYLE) & flags) != flags ||
        !SetWindowSubclass(window, Sample::observe, 1, (DWORD_PTR)&s)) {
        marki_destroy(s.kit);
        return 3;
    }
    ShowWindow(window, SW_SHOWNOACTIVATE);
    UpdateWindow(window);
    auto &t = s.kit->target;
    DXGI_ADAPTER_DESC1 adapter = {};
    const bool hardware = t.device && SUCCEEDED(windowAdapter(t.device,&adapter)) && hardwareAdapter(adapter);
    char *name = utf8(adapter.Description);
    printf("pid=%lu hardware=%d adapter=\"%s\" forced=%d fallback=%d hardwareHr=%08lx maskHr=%08lx scale=%.3f\n",
        pid,hardware,name ? name : "",t.forced,t.fallback,(unsigned long)t.hardwareError,(unsigned long)t.maskResult,s.kit->scale);
    free(name);
    s.pixels();
    fflush(stdout);
    void *clock = marki_frame_open(s.kit,nullptr,&s,Sample::signal);
    while (clock && !s.kit->ended && !s.unavailable && s.signals < Sample::count && nowNs()-start < 6000000000LL) {
        s.waiting = true;
        if (!marki_frame_request(clock,s.signals+1)) break;
        while (s.waiting && !s.kit->ended && nowNs()-start < 6000000000LL) {
            MSG msg;
            if (PeekMessageW(&msg,nullptr,0,0,PM_REMOVE)) DispatchMessageW(&msg);
            else MsgWaitForMultipleObjects(0,nullptr,FALSE,10,QS_ALLINPUT);
        }
        if (s.waiting || s.kit->ended || s.unavailable) break;
        marki_invalidate_area(s.kit,32,88,320,24);
        UpdateWindow(window);
        if (s.signals == 1 || s.signals == Sample::count) s.pixels();
    }
    if (clock) marki_frame_close(clock);
    RemoveWindowSubclass(window,Sample::observe,1);
    marki_destroy(s.kit);
    printf("source=DXGI_WaitForVBlank signals=%d paints=%d presentOK=%d occluded=%d softwareEndDraw=%d "
           "failed=%d other=%d partial=%d reads=%d mismatches=%d elapsedMs=%.2f scanout=unmeasured\n",
           s.signals,s.paints,s.accepted,s.covered,s.software,s.failures,s.other,s.partial,
           s.reads,s.mismatches,(nowNs()-start)/1e6);
    return s.failures || s.mismatches || s.signals != Sample::count || s.paints < s.signals ||
        (s.accepted > 1 && !s.partial) || (s.gpu && (!hardware || s.reads != 3));
}
