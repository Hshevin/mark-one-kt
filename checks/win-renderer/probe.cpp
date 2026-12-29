// Standalone, same translation unit as production. No exported diagnostic API,
// desktop capture, keyboard/mouse injection, or graphics-driver changes.
#include "../../src/nativeInterop/cinterop/win32.cpp"
#include <d2d1_1.h>

static bool passed = true;
static void check(bool ok, const char *what) {
    if (ok) return;
    fprintf(stderr, "FAIL %s\n", what);
    passed = false;
}

// Only dispatch timers belonging to this non-activating test window.
static bool dispatchTimer(HWND window, UINT_PTR id) {
    ULONGLONG end = GetTickCount64() + 1000;
    MSG msg;
    while (GetTickCount64() < end) {
        if (PeekMessageW(&msg, window, WM_TIMER, WM_TIMER, PM_REMOVE)) {
            DispatchMessageW(&msg);
            if (msg.wParam == id) return true;
        } else MsgWaitForMultipleObjectsEx(0, nullptr, 20, QS_TIMER, MWMO_INPUTAVAILABLE);
    }
    check(false, "expected window timer");
    return false;
}

static void drainBusy(Kit *k) {
    const auto end = GetTickCount64() + 3000;
    auto &t = k->target;
    while (t.busyUntil && GetTickCount64() < end && dispatchTimer(k->window, t.timer)) {}
    check(!t.busyUntil, "bounded deferred draw");
}

constexpr UINT width = 280, height = 96;
constexpr unsigned paper = 0xff183048, mark = 0xffd8610e;
static const unsigned stripe[] = {0xffd02010, 0xff10b830, 0xff2060e0, 0xffd0c020};

static bool nearRgb(unsigned a, unsigned b) {
    for (int i = 0; i < 24; i += 8)
        if (abs((int)((a >> i) & 255) - (int)((b >> i) & 255)) > 2) return false;
    return true;
}

struct Probe {
    Kit *kit;
    KitImage *source;
    unsigned paints, reads, accepted, occluded, checking, busy;
    bool incremental, retained, partial, nested, rejectImage;
    double scale;

    void pixels(const void *data, UINT pitch, const char *kind) {
        int errors = 0;
        auto compare = [&](int x, int y, unsigned expected) {
            const auto row = (const unsigned *)((const BYTE *)data + pitch * y);
            if (nearRgb(row[x], expected)) return;
            if (!errors++) fprintf(stderr, "FAIL %s at (%d,%d) expected=%08x actual=%08x\n",
                kind, x, y, expected, row[x]);
        };
        // Includes both neighbors of each 2048-texel tile boundary. A missing
        // pixel, overlap or failure to ignore the BGRX byte changes the result.
        for (int i = 0; i < 256; ++i) {
            const unsigned rgb = stripe[i / 64];
            compare(8 + i, 10, rgb);
            compare(8 + i, 26, ((rgb & 0xfefefe) + (paper & 0xfefefe)) >> 1);
        }
        compare(7, 10, paper);
        compare(264, 26, paper);
        compare(15, 51, 0xff09bd82);
        compare(41, 51, paper);
        compare(66, 54, 0xffcc4299);
        compare(84, 54, paper);
        compare(125, 57, incremental ? mark : paper);
        compare(119, 57, paper);
        compare(130, 57, paper);
        compare(146, 52, paper);
        compare(162, 52, 0xff7c3834);
        compare(178, 52, 0xff079ae6);
        check(!errors, "pixel samples");
        ++reads;
    }

    void scene(WinCanvas *canvas, double density, bool partial) {
        marki_save(canvas);
        marki_concat(canvas, 1 / density, 0, 0, 1 / density, 0, 0);
        if (!partial) {
            auto size = canvas->target->GetPixelSize();
            marki_fill(canvas, 0, 0, size.width, size.height, paper);
            for (int i = 0; i < 2; ++i)
                check(marki_draw_image(canvas, source, 0, 0, 8192, 8, 8, 8 + 16*i,
                    256, 8, i ? .5 : 1., !i), "large strided image");
            marki_save(canvas);
            const double path[] = {MARKI_MOVE_TO, 8, 42, MARKI_LINE_TO, 36, 42,
                MARKI_LINE_TO, 36, 64, MARKI_LINE_TO, 8, 64, MARKI_CLOSE_PATH};
            check(marki_path(canvas, path, ARRAYSIZE(path), 0, MARKI_PATH_CLIP, 0, 0), "path mask");
            marki_fill(canvas, 2, 36, 48, 40, 0xff09bd82);
            marki_restore(canvas);

            // Borrow the actual active target. Returning it must leave the host clip,
            // transform and session intact, even with unbalanced local saves.
            marki_save(canvas);
            marki_clip(canvas, 60, 40, 20, 20);
            void *borrow = marki_win_borrow_canvas(canvas->target);
            check(borrow && ((WinCanvas *)borrow)->target == canvas->target, "borrowed target identity");
            if (borrow) {
                marki_save(borrow);
                marki_translate(borrow, 58, 38);
                marki_fill(borrow, 0, 0, 36, 36, 0xffcc4299);
                check(marki_win_return_canvas(borrow), "return canvas");
            }
            marki_restore(canvas);
            int data[] = {0, (int)0x80702010, (int)0xff079ae6, 0};
            KitImage rgba = {3, 1, 4, 0, data, nullptr};
            check(marki_draw_image(canvas, &rgba, 0, 0, 3, 1, 140, 44, 48, 16, 1, 1),
                "premultiplied BGRA");
        }
        if (incremental) {
            marki_clip(canvas, 120, 50, 10, 12);
            marki_fill(canvas, 0, 0, width, height, mark);
        }
        marki_restore(canvas);
    }

    void offscreen() {
        KitImage *image = marki_image_new(width, height, (width + 7) * 4, 0);
        check(image, "WIC output");
        if (!image) return;
        auto *canvas = (WinCanvas *)marki_bitmap_begin(image, 1.25, 0, 0, width, height, 0);
        check(canvas && !canvas->hardware && !canvas->inWindow, "independent software offscreen target");
        if (canvas) {
            scene(canvas, 1.25, false);
            check(marki_bitmap_end(canvas, image, 1), "finish WIC reference");
            pixels(image->pixels, image->stride * 4, "wic");
            printf("phase=offscreen backend=d2d-wic-software dpi=120 source=8192x8 stride=%d "
                "samples=nearest,linear,opacity,BGRX,BGRA,mask,borrow\n", source->stride);
        }
        marki_image_release(image);
        reads = 0;
    }

    // Read a CPU-readable copy of this HWND's own render target while BeginDraw
    // is active. The desktop, other windows and the monitor are never sampled.
    HRESULT readSoftware(WinCanvas *canvas) {
        ID2D1DeviceContext *context = nullptr;
        ID2D1Bitmap1 *bitmap = nullptr;
        D2D1_BITMAP_PROPERTIES1 props = {};
        props.pixelFormat = canvas->target->GetPixelFormat();
        props.dpiX = props.dpiY = 96;
        props.bitmapOptions = (D2D1_BITMAP_OPTIONS)(D2D1_BITMAP_OPTIONS_CPU_READ | D2D1_BITMAP_OPTIONS_CANNOT_DRAW);
        D2D1_RECT_U box = {0, 0, width, height};
        D2D1_MAPPED_RECT map = {};
        HRESULT hr = canvas->target->QueryInterface(IID_PPV_ARGS(&context));
        if (SUCCEEDED(hr)) hr = context->CreateBitmap(D2D1::SizeU(width, height), nullptr, 0, props, &bitmap);
        if (SUCCEEDED(hr)) hr = bitmap->CopyFromRenderTarget(nullptr, canvas->target, &box);
        if (SUCCEEDED(hr)) hr = bitmap->Map(D2D1_MAP_OPTIONS_READ, &map);
        if (SUCCEEDED(hr)) {
            pixels(map.bits, map.pitch, "hwnd");
            hr = bitmap->Unmap();
        }
        release(bitmap);
        release(context);
        return hr;
    }

    HRESULT readHardware() {
        return kit->target.readBuffer(width, height, [&](const unsigned *row, UINT pitch) {
            pixels(row, pitch, "dxgi");
        });
    }

    // An occluded present must not enable partial repaint in the application. Still
    // exercise preservation of the actual GPU buffer independently of presentation.
    void occludedPatch() {
        auto &canvas = kit->drawing;
        check(!kit->target.valid, "occluded frame excluded from damage");
        canvas.target->BeginDraw();
        scene(&canvas, scale, true);
        HRESULT hr = canvas.target->EndDraw();
        if (SUCCEEDED(hr)) hr = readHardware();
        printf("phase=occluded-patch present=not-requested readHR=0x%08lx\n", (unsigned long)hr);
        check(SUCCEEDED(hr) && !canvas.failed, "preserved GPU pixels under occlusion");
    }

    HRESULT readResult;
    static void paint(void *owner, void *drawing, double w, double h, double density, int) {
        auto *p = (Probe *)owner;
        auto *canvas = (WinCanvas *)drawing;
        auto size = canvas->target->GetPixelSize();
        float x, y;
        canvas->target->GetDpi(&x, &y);
        check(x == 96 * density && y == x && fabs(w * density - size.width) < .01 &&
            fabs(h * density - size.height) < .01, "DPI and physical client size");
        p->scale = density;
        ++p->paints;
        if (p->kit->target.maskCopy) {
            ++p->checking;
            check(!p->kit->target.valid, "unchecked surface must start with a full paint");
        }
        p->retained = p->kit->target.valid;
        // A usable target can still receive a full exposure, which clears its pixels.
        // Only the current callback's update rectangle authorizes a partial repaint.
        double area[4] = {};
        p->partial = marki_paint_area(canvas, area) == 1;
        if (p->partial && p->incremental) {
            check(p->retained && area[0] * density <= 120.01 && area[1] * density <= 50.01 &&
                (area[0] + area[2]) * density >= 129.99 && (area[1] + area[3]) * density >= 61.99 &&
                area[2] < w && area[3] < h, "patch inside the retained paint rectangle");
        }
        if (p->rejectImage) {
            // Negative source coordinates exercise the ordinary failed-command
            // path without putting an invalid resource into the driver.
            marki_draw_image(canvas, p->source, -1, 0, 4, 4, 0, 0, 4, 4, 1, 1);
            check(canvas->failed, "drawing failure is deferred until EndDraw");
            return;
        }
        if (p->nested) {
            p->nested = false;
            SendMessageW(p->kit->window, WM_PAINT, 0, 0);
        }
        p->scene(canvas, density, p->incremental && p->partial);
        if (!canvas->hardware) p->readResult = p->readSoftware(canvas);
    }

    bool frame(const char *phase, const RECT *update = nullptr) {
        const unsigned before = paints;
        auto &t = kit->target;
        InvalidateRect(kit->window, update, FALSE);
        SendMessageW(kit->window, WM_PAINT, 0, 0);
        check(paints > before, "WM_PAINT runs the callback synchronously");
        if (t.busyUntil) ++busy;
        drainBusy(kit);
        // A deferred mask mismatch must also trigger the same full software retry.
        if (!kit->drawing.target && t.fallback && GetUpdateRect(kit->window, nullptr, FALSE))
            SendMessageW(kit->window, WM_PAINT, 0, 0);
        const bool gpu = kit->drawing.hardware;
        const bool drawn = paints > before && kit->drawing.target && SUCCEEDED(t.lastResult);
        check(drawn, "window frame completed");
        check(!t.forced || (!gpu && !t.device && !t.swap && !t.runtime && !t.fallback &&
            !t.hardwareError && t.maskResult == S_FALSE), "forced software");
        check(gpu == !!t.swap && gpu == !!t.device, "render target and device agree");
        check(!gpu || t.maskResult == S_OK, "same-device mask verification");
        if (drawn && gpu) {
            if (t.lastResult == S_OK) ++accepted;
            if (t.lastResult == DXGI_STATUS_OCCLUDED) ++occluded;
            readResult = readHardware();
        }
        printf("phase=%s mode=%s backend=%s generation=%u dpi=%.0f retained=%d nextRetained=%d partial=%d "
            "result=0x%08lx gpuError=0x%08lx maskHR=0x%08lx present=%s readback=%s readHR=0x%08lx "
            "submit=%s recovery=%s\n",
            phase, t.forced ? "software" : "auto", !drawn ? "none" : gpu ? "d2d-d3d11" : "d2d-hwnd-software",
            t.generation, 96 * scale, retained, t.valid, partial, (unsigned long)t.lastResult,
            (unsigned long)t.hardwareError, (unsigned long)t.maskResult,
            !drawn ? "failed" : !gpu ? "hwnd-EndDraw" : t.lastResult == S_OK ? "dxgi-accepted" :
                t.lastResult == DXGI_STATUS_OCCLUDED ? "occluded" : "status",
            !drawn || FAILED(readResult) ? "unavailable" : gpu ? "dxgi-staging" : "d2d-cpu",
            (unsigned long)readResult, !gpu ? "hwnd" : t.legacyPresent ? "legacy" : "do-not-wait",
            t.watch ? "notification" : t.occluded ? "test-timer" : "none");
        check(!drawn || SUCCEEDED(readResult), "window readback");
        if (drawn && gpu && !retained) {
            DXGI_ADAPTER_DESC1 adapter = {};
            DXGI_SWAP_CHAIN_DESC desc = {};
            check(SUCCEEDED(windowAdapter(t.device, &adapter)) && hardwareAdapter(adapter), "hardware adapter");
            check(SUCCEEDED(t.swap->GetDesc(&desc)) && desc.OutputWindow == kit->window && desc.Windowed &&
                desc.BufferCount == 1 && desc.SwapEffect == DXGI_SWAP_EFFECT_SEQUENTIAL, "owned sequential swap chain");
            char *name = utf8(adapter.Description);
            printf("device=hardware adapter=\"%s\" vendor=%04x id=%04x flags=%x luid=%08lx%08lx feature=%04x\n",
                name ? name : "", adapter.VendorId, adapter.DeviceId, adapter.Flags,
                (unsigned long)adapter.AdapterLuid.HighPart, adapter.AdapterLuid.LowPart, t.device->GetFeatureLevel());
            free(name);
        }
        fflush(stdout);
        return drawn;
    }
};

#include "recovery.h"

static void monitorMove(Probe &p) {
    auto &t = p.kit->target;
    HWND window = p.kit->window;
    const HMONITOR origin = t.monitor;
    struct Move { HMONITOR from, to; } move = {origin, nullptr};
    EnumDisplayMonitors(nullptr, nullptr, [](HMONITOR screen, HDC, LPRECT, LPARAM param) -> BOOL {
        auto *m = (Move *)param;
        if (screen != m->from) m->to = screen;
        return !m->to;
    }, (LPARAM)&move);
    if (!move.to) {
        printf("phase=move-monitor skipped=no-other-output\n");
        return;
    }
    RECT box;
    GetWindowRect(window, &box);
    MONITORINFO next = {};
    next.cbSize = sizeof(next);
    check(GetMonitorInfoW(move.to, &next), "second output");
    const auto generation = t.generation;
    SetWindowPos(window, nullptr, next.rcWork.left + 8, next.rcWork.top + 8, 0, 0,
        SWP_NOSIZE | SWP_NOZORDER | SWP_NOACTIVATE);
    p.frame("move-monitor");
    check(t.monitor == move.to && t.generation > generation && !p.retained, "changed output");
    SetWindowPos(window, nullptr, box.left, box.top, box.right - box.left, box.bottom - box.top,
        SWP_NOZORDER | SWP_NOACTIVATE);
    p.frame("return-monitor");
    check(t.monitor == origin && !p.retained, "original output");
}

static void exercise(Probe &p, bool requireHardware, bool observe) {
    Kit *k = p.kit;
    auto &t = k->target;
    HWND window = k->window;
    DWORD process = 0;
    GetWindowThreadProcessId(window, &process);
    check(process == GetCurrentProcessId(), "probe owns HWND");
    if (process != GetCurrentProcessId()) return;
    SetWindowLongW(window, GWL_EXSTYLE, GetWindowLongW(window, GWL_EXSTYLE) | WS_EX_NOACTIVATE | WS_EX_TOOLWINDOW);
    ShowWindow(window, SW_SHOWNOACTIVATE);
    if (!p.frame("initial")) return;
    const bool gpu = k->drawing.hardware;
    check(!requireHardware || gpu, "hardware required");
    if (observe) {
        if (gpu) observeRecovery(p);
        return;
    }
    if (gpu) {
        checkRecovery(k);
        if (!p.frame("after-recovery-checks")) return;
    }
    const bool saved = t.valid;
    p.incremental = true;
    if (gpu && t.lastResult == DXGI_STATUS_OCCLUDED) p.occludedPatch();
    const RECT patch = {120, 50, 130, 62};
    p.frame("patch", &patch);
    check(p.retained == saved, "incremental content validity");
    check(p.partial == saved, "incremental exposure matches the available buffer");
    p.frame("full-after-patch");
    check(!p.partial, "full exposure repaints the scene including the patch");
    p.incremental = false;
    const auto calls = p.paints;
    p.nested = true;
    p.frame("nested-paint");
    check(p.paints == calls + 1 && !t.valid, "coalesce recursive WM_PAINT");
    p.frame("deferred-paint");
    check(!p.retained, "retry from recursive paint is full");

    void *plane = marki_child_open(k, nullptr);
    check(plane, "native child");
    if (plane) {
        HWND child = (HWND)marki_child_parent(plane);
        marki_child_place(plane, 8, 8, 90, 32, 20, 8, 83, 40, 1);
        marki_child_visible(plane, 1);
        p.frame("child");
        HRGN region = CreateRectRgn(0, 0, 0, 0);
        check((GetWindowLongW(window, GWL_STYLE) & WS_CLIPCHILDREN) && IsChild(window, child) &&
            IsWindowVisible(child) && GetWindowRgn(child, region) != ERROR &&
            !PtInRegion(region, 8, 5) && PtInRegion(region, 24, 5) && !PtInRegion(region, 80, 5),
            "native child clip");
        DeleteObject(region);
        marki_child_visible(plane, 0);
        check(!IsWindowVisible(child), "hidden child");
        marki_child_close(plane);
        p.frame("uncovered");
    }
    monitorMove(p);
    RECT box;
    GetWindowRect(window, &box);
    SetWindowPos(window, nullptr, box.left + 4, box.top + 4, box.right - box.left + 17,
        box.bottom - box.top + 11, SWP_NOZORDER | SWP_NOACTIVATE);
    p.frame("resize");
    check(!p.retained, "resized buffer is invalid");
    const UINT dpi = (UINT)round(p.scale * 96);
    const UINT other = dpi == 144 ? 120 : 144;
    auto generation = t.generation;
    SendMessageW(window, WM_DPICHANGED, MAKELONG(other, other), (LPARAM)&box);
    p.frame("synthetic-dpi");
    check(!p.retained && t.generation > generation && p.scale == other / 96., "DPI rebuild");
    SendMessageW(window, WM_DPICHANGED, MAKELONG(dpi, dpi), (LPARAM)&box);
    p.frame("dpi-restored");
    check(p.scale == dpi / 96., "restored DPI");

    ShowWindow(window, SW_SHOWMINNOACTIVE);
    const auto before = p.paints;
    SendMessageW(window, WM_PAINT, 0, 0);
    check(IsIconic(window) && before == p.paints, "skip minimized");
    ShowWindow(window, SW_SHOWNOACTIVATE);
    p.frame("restored");
    check(!IsIconic(window) && !p.retained, "restored buffer is invalid");

    // Inject HRESULTs into the same failure path used by EndDraw / Present.
    // This does not remove a physical device or interfere with other applications.
    generation = t.generation;
    failedDraw(k, (HRESULT)D2DERR_RECREATE_TARGET);
    check(t.failure != WinTarget::Failure::None && !t.valid && !k->drawing.target && !k->drawing.brush &&
        !t.device && !t.swap && !t.runtime, "injected loss releases device");
    p.frame("injected-recreate");
    check(!p.retained && t.failure == WinTarget::Failure::None && t.generation > generation, "loss rebuilt target");
    if (k->drawing.hardware) {
        const auto size = k->drawing.target->GetPixelSize();
        failedDraw(k, DXGI_ERROR_DEVICE_REMOVED);
        HRESULT hr = t.prepare(k->drawing, window, size);
        check(SUCCEEDED(hr), "replacement initialization");
        if (SUCCEEDED(hr) && k->drawing.hardware) failedDraw(k, DXGI_ERROR_DEVICE_RESET);
        p.frame("injected-repeat-loss");
        check(!k->drawing.hardware && t.fallback && !p.retained, "repeated loss uses software");
    }
    p.rejectImage = true;
    for (int attempt = 0; attempt < 2; ++attempt) {
        InvalidateRect(window, nullptr, FALSE);
        SendMessageW(window, WM_PAINT, 0, 0);
        const bool retry = GetUpdateRect(window, nullptr, FALSE) != FALSE;
        check(!t.valid && !k->drawing.target && FAILED(t.lastResult) &&
            t.failure == WinTarget::Failure::Software && retry == !attempt, "bounded software retry");
    }
    p.rejectImage = false;
    p.frame("command-recovery");
    check(!p.retained && t.failure == WinTarget::Failure::None, "external redraw after persistent failure");
    generation = t.generation;
    SendMessageW(window, WM_DISPLAYCHANGE, 0, 0);
    p.frame("synthetic-display-change");
    check(!p.retained && t.generation > generation, "display rebuild");
    check(!requireHardware || k->drawing.hardware, "final hardware required");
    printf("final=%s mode=%s paints=%u pixelReads=%u initialGPU=%d dxgiAccepted=%u dxgiOccluded=%u "
        "duringMaskCheck=%u deferred=%u\n",
        !k->drawing.target ? "none" : k->drawing.hardware ? "d2d-d3d11" : "d2d-hwnd-software",
        t.forced ? "software" : "auto", p.paints, p.reads, gpu, p.accepted, p.occluded, p.checking, p.busy);
}

static void run(bool software, bool requireHardware, bool observe = false) {
    check(SetEnvironmentVariableW(L"MARKI_WIN_RENDERER", software ? L"software" : L"auto"), "set process mode");
    Probe p = {};
    p.source = marki_image_new(8192, 8, (8192 + 13) * 4, 1);
    check(p.source, "allocate strided image");
    if (!p.source) return;
    for (int y = 0; y < p.source->height; ++y)
        for (int x = 0; x < p.source->width; ++x)
            p.source->pixels[y*p.source->stride + x] = (stripe[x/2048] & 0xffffff) | ((x & 255u) << 24);
    marki_image_commit(p.source);
    p.offscreen();
    KitEvents events = {};
    events.owner = &p;
    events.paint = Probe::paint;
    events.pointer = [](void *, int, double, double, double, double, int) {};
    events.blur = [](void *) {};
    events.allow = [](void *, int) { return 1; };
    p.kit = (Kit *)marki_create(&events, "io.github.hshevin.marki.win-renderer-probe", "MarkI Direct2D",
        420, 260, 300, 140);
    check(p.kit, "create probe window");
    if (p.kit) {
        check(p.kit->target.forced == software, "renderer selection");
        exercise(p, requireHardware, observe);
        DestroyWindow(p.kit->window);
        auto &t = p.kit->target;
        check(!t.timer && !t.watch && !t.owner && !t.busyUntil && !t.occluded, "cleanup on WM_DESTROY");
        marki_destroy(p.kit);
    }
    marki_image_release(p.source);
}

int main(int argc, char **argv) {
    const bool observe = argc == 2 && !strcmp(argv[1], "--observe-recovery");
    const bool requireHardware = argc == 2 && !strcmp(argv[1], "--require-hardware");
    const bool software = argc == 2 && !strcmp(argv[1], "--software");
    if (argc > 1 && !requireHardware && !software && !observe) {
        fprintf(stderr, "Usage: MarkIWinTarget.exe [--software|--require-hardware|--observe-recovery]\n");
        return 2;
    }
    const bool wine = GetProcAddress(GetModuleHandleW(L"ntdll.dll"), "wine_get_version") != nullptr;
    printf("runtime=%s verification=own-render-target desktopCapture=0\n", wine ? "wine" : "win32");
    marki_prepare_window();
    if (!software) run(false, requireHardware || observe, observe);
    if (!observe) run(true, false);
    printf("result=%s\n", passed ? "PASS" : "FAIL");
    return passed ? 0 : 1;
}
