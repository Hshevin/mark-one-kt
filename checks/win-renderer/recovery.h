#pragma once

// Nothing here synthesizes a visibility change or requests a repaint. Distinguish
// a genuine recovery on an active desktop from remaining idle while occluded.
static void observeRecovery(Probe &p) {
    auto &t = p.kit->target;
    const bool covered = t.occluded;
    const unsigned before = p.paints;
    unsigned timers = 0, notices = 0;
    const auto end = GetTickCount64() + 1250;
    for (;;) {
        ULONGLONG now = GetTickCount64();
        if (now >= end) break;
        MSG msg;
        if (!PeekMessageW(&msg, p.kit->window, 0, 0, PM_REMOVE)) {
            MsgWaitForMultipleObjectsEx(0, nullptr, (DWORD)(end - now), QS_ALLINPUT, 0);
            continue;
        }
        if (msg.message == WM_TIMER && msg.wParam == t.timer) ++timers;
        if (msg.message == WinTarget::resumeMessage) ++notices;
        DispatchMessageW(&msg);
    }
    drainBusy(p.kit);
    check(p.kit->drawing.hardware && !t.fallback && SUCCEEDED(t.lastResult), "observed healthy device");
    if (t.occluded) {
        check(!t.valid && t.lastResult == DXGI_STATUS_OCCLUDED, "no false occlusion success");
        check(t.watch ? !t.timer : !!t.timer, "idle subscription or fallback timer");
        if (p.paints == before) check(timers <= (t.watch ? 1u : 6u), "bounded idle status checks");
    } else {
        check(!t.timer && !t.watch && t.lastResult == S_OK, "idle after real presentation");
        if (covered) check(p.paints > before, "real recovery included a new paint");
    }
    printf("observed=1250ms start=%s end=%s paints=%u notifications=%u timers=%u armed=%d watch=%d "
        "result=0x%08lx\n", covered ? "occluded" : "submitted", t.occluded ? "occluded" : "submitted",
        p.paints - before, notices, timers, !!t.timer, !!t.watch, (unsigned long)t.lastResult);
}

// Script status returns only. The window, device, mask copy, timers and (when
// supported) the factory registration are real. No scripted status is counted
// among the actual presentations reported by Probe::frame.
struct ScriptedSwap : IDXGISwapChain {
    IDXGISwapChain *real;
    bool noNotifications, rejectFlag;
    HRESULT submit, test;
    UINT tests, attempts, plain;

    HRESULT STDMETHODCALLTYPE Present(UINT interval, UINT flags) override {
        check(!interval, "immediate submit");
        if (flags == DXGI_PRESENT_TEST) {
            ++tests;
            return test;
        }
        ++attempts;
        if (!flags) ++plain;
        else {
            check(flags == DXGI_PRESENT_DO_NOT_WAIT, "nonblocking submission");
            if (rejectFlag) return DXGI_ERROR_INVALID_CALL;
        }
        return submit;
    }
    HRESULT STDMETHODCALLTYPE GetParent(REFIID id, void **out) override {
        return noNotifications ? E_NOINTERFACE : real->GetParent(id, out);
    }
    HRESULT STDMETHODCALLTYPE GetBuffer(UINT index, REFIID id, void **out) override {
        return real->GetBuffer(index, id, out);
    }
    ULONG STDMETHODCALLTYPE AddRef() override { return 1; }
    ULONG STDMETHODCALLTYPE Release() override { return 1; }
    HRESULT STDMETHODCALLTYPE QueryInterface(REFIID, void **) override { return E_NOINTERFACE; }
    HRESULT STDMETHODCALLTYPE GetDevice(REFIID, void **) override { return E_NOTIMPL; }
    HRESULT STDMETHODCALLTYPE SetPrivateData(REFGUID, UINT, const void *) override { return E_NOTIMPL; }
    HRESULT STDMETHODCALLTYPE SetPrivateDataInterface(REFGUID, const IUnknown *) override { return E_NOTIMPL; }
    HRESULT STDMETHODCALLTYPE GetPrivateData(REFGUID, UINT *, void *) override { return E_NOTIMPL; }
    HRESULT STDMETHODCALLTYPE SetFullscreenState(BOOL, IDXGIOutput *) override { return E_NOTIMPL; }
    HRESULT STDMETHODCALLTYPE GetFullscreenState(BOOL *, IDXGIOutput **) override { return E_NOTIMPL; }
    HRESULT STDMETHODCALLTYPE GetDesc(DXGI_SWAP_CHAIN_DESC *) override { return E_NOTIMPL; }
    HRESULT STDMETHODCALLTYPE ResizeBuffers(UINT, UINT, UINT, DXGI_FORMAT, UINT) override { return E_NOTIMPL; }
    HRESULT STDMETHODCALLTYPE ResizeTarget(const DXGI_MODE_DESC *) override { return E_NOTIMPL; }
    HRESULT STDMETHODCALLTYPE GetContainingOutput(IDXGIOutput **) override { return E_NOTIMPL; }
    HRESULT STDMETHODCALLTYPE GetFrameStatistics(DXGI_FRAME_STATISTICS *) override { return E_NOTIMPL; }
    HRESULT STDMETHODCALLTYPE GetLastPresentCount(UINT *) override { return E_NOTIMPL; }
};

static void checkRecovery(Kit *kit) {
    auto &t = kit->target;
    const HWND window = kit->window;
    const bool legacy = t.legacyPresent;
    const auto generation = t.generation;
    const unsigned paints = ((Probe *)kit->events.owner)->paints;
    t.cancelWait();
    ScriptedSwap script = {};
    script.real = t.swap;
    t.swap = &script;
    t.legacyPresent = false;

    for (int fallback = 0; fallback < 2; ++fallback) {
        ValidateRect(window, nullptr);
        script.noNotifications = fallback;
        script.submit = script.test = DXGI_STATUS_OCCLUDED;
        t.lastResult = t.present();
        const UINT_PTR timer = t.timer;
        const bool notified = !!t.watch;
        check(t.occluded && !t.valid && timer && (!fallback || !notified), "pending occluded update");
        unsigned before = script.tests;
        dispatchTimer(window, timer);
        check(t.occluded && !t.valid && !!t.timer != notified && script.tests == before + 1 &&
            !GetUpdateRect(window, nullptr, FALSE), "occlusion status check does not repaint");
        const auto submits = script.attempts;
        script.test = DXGI_ERROR_WAS_STILL_DRAWING;
        if (notified) SendMessageW(window, WinTarget::resumeMessage, 0, 0);
        else dispatchTimer(window, timer);
        check(t.timer && t.busyUntil && t.occluded && !t.valid, "busy status remains a test");
        script.test = S_OK;
        dispatchTimer(window, t.timer);
        RECT pending = {}, client = {};
        GetClientRect(window, &client);
        check(!t.watch && !t.timer && !t.busyUntil && !t.occluded && !t.valid && t.lastResult == DXGI_STATUS_OCCLUDED &&
            GetUpdateRect(window, &pending, FALSE) && EqualRect(&pending, &client),
            "recovery requests a full redraw without claiming presentation");
        ValidateRect(window, nullptr);
        SendMessageW(window, WM_TIMER, timer, 0);
        SendMessageW(window, WinTarget::resumeMessage, 0, 0);
        check(!GetUpdateRect(window, nullptr, FALSE) && script.tests == before + 3 && script.attempts == submits,
            "stale recovery messages ignored");
        printf("injected=occlusion resume=%s tests=%u fullDamage=%ldx%ld\n",
            notified ? "notification" : "test-timer", script.tests - before, pending.right, pending.bottom);
    }

    // Model a busy first Map. Change the back buffer after enqueuing the copy:
    // retrying by recopying it would incorrectly reject this perfectly good device.
    auto &c = kit->drawing;
    c.target->SetDpi(96, 96);
    c.target->BeginDraw();
    c.target->Clear(D2D1::ColorF(0x0000ffu));
    drawLayerProbe(&c);
    check(SUCCEEDED(c.target->EndDraw()) && SUCCEEDED(t.copyBuffer(2, 1, &t.maskCopy)), "queued mask check");
    c.target->BeginDraw();
    c.target->Clear(D2D1::ColorF(0u));
    check(SUCCEEDED(c.target->EndDraw()), "next drawing after mask copy");
    script.submit = S_OK;
    t.maskResult = DXGI_ERROR_WAS_STILL_DRAWING;
    t.lastResult = t.submitted(t.maskResult);
    drainBusy(kit);
    check(t.maskResult == S_OK && !t.maskCopy && !t.timer && !t.fallback, "same mask copy resumed");

    script.submit = DXGI_ERROR_WAS_STILL_DRAWING;
    unsigned attempts = script.attempts;
    t.lastResult = t.present();
    check(!t.valid && t.busyUntil && t.timer && !t.fallback, "busy submission retained");
    script.submit = S_OK;
    drainBusy(kit);
    check(t.lastResult == S_OK && t.valid && !t.timer && !t.watch && t.generation == generation &&
        script.attempts == attempts + 2 && !script.plain && ((Probe *)kit->events.owner)->paints == paints,
        "same frame submitted on retry without repaint or blocking fallback");

    script.submit = DXGI_ERROR_WAS_STILL_DRAWING;
    t.lastResult = t.present();
    t.busyUntil = GetTickCount64();
    check(t.resume() == HRESULT_FROM_WIN32(ERROR_TIMEOUT), "persistent busy bounded");
    t.cancelWait();
    script.submit = DXGI_ERROR_DEVICE_REMOVED;
    check(t.present() == DXGI_ERROR_DEVICE_REMOVED && !t.timer && !script.plain, "real failure propagated");
    script.submit = S_OK;
    script.rejectFlag = true;
    attempts = script.attempts;
    check(t.present() == S_OK && t.legacyPresent && t.present() == S_OK && script.plain == 2 &&
        script.attempts == attempts + 3, "unsupported flag falls back once per device");
    printf("injected=busy mask=original-copy submit=same-frame timeout=bounded unsupported=legacy\n");
    t.invalidate();
    t.swap = script.real;
    t.legacyPresent = legacy;
}
