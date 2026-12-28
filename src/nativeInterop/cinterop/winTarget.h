#pragma once
#include <d3d11.h>
#include <dxgi1_2.h>

static void drawLayerProbe(WinCanvas *canvas);

// Windows SDK dxgi1_2.h, IDXGIFactory2 through UnregisterOcclusionStatus.
// Kotlin/Native's older MinGW swaps the two *Window slots. Calling that header's
// RegisterOcclusionStatusWindow would successfully subscribe to stereo changes.
struct WinOcclusionFactory : IDXGIFactory1 {
    virtual BOOL STDMETHODCALLTYPE IsWindowedStereoEnabled() = 0;
    virtual HRESULT STDMETHODCALLTYPE CreateSwapChainForHwnd(IUnknown *, HWND, const DXGI_SWAP_CHAIN_DESC1 *,
        const DXGI_SWAP_CHAIN_FULLSCREEN_DESC *, IDXGIOutput *, IDXGISwapChain1 **) = 0;
    virtual HRESULT STDMETHODCALLTYPE CreateSwapChainForCoreWindow(IUnknown *, IUnknown *,
        const DXGI_SWAP_CHAIN_DESC1 *, IDXGIOutput *, IDXGISwapChain1 **) = 0;
    virtual HRESULT STDMETHODCALLTYPE GetSharedResourceAdapterLuid(HANDLE, LUID *) = 0;
    virtual HRESULT STDMETHODCALLTYPE RegisterStereoStatusWindow(HWND, UINT, DWORD *) = 0;
    virtual HRESULT STDMETHODCALLTYPE RegisterStereoStatusEvent(HANDLE, DWORD *) = 0;
    virtual void STDMETHODCALLTYPE UnregisterStereoStatus(DWORD) = 0;
    virtual HRESULT STDMETHODCALLTYPE RegisterOcclusionStatusWindow(HWND, UINT, DWORD *) = 0;
    virtual HRESULT STDMETHODCALLTYPE RegisterOcclusionStatusEvent(HANDLE, DWORD *) = 0;
    virtual void STDMETHODCALLTYPE UnregisterOcclusionStatus(DWORD) = 0;
};

// Private to standalone HWNDs. A WIC or borrowed WinCanvas has no presentation state.
static bool forceSoftwareRendering() {
    wchar_t name[16];
    DWORD n = GetEnvironmentVariableW(L"MARKI_WIN_RENDERER", name, ARRAYSIZE(name));
    return n && n < ARRAYSIZE(name) && !_wcsicmp(name, L"software");
}

// Inspect the device that owns the swap chain, not a separately enumerated GPU.
static HRESULT windowAdapter(ID3D11Device *device, DXGI_ADAPTER_DESC1 *out) {
    IDXGIDevice *dxgi = nullptr;
    IDXGIAdapter *base = nullptr;
    IDXGIAdapter1 *adapter = nullptr;
    HRESULT hr = device->QueryInterface(IID_PPV_ARGS(&dxgi));
    if (SUCCEEDED(hr)) hr = dxgi->GetAdapter(&base);
    if (SUCCEEDED(hr)) hr = base->QueryInterface(IID_PPV_ARGS(&adapter));
    if (SUCCEEDED(hr)) hr = adapter->GetDesc1(out);
    release(adapter);
    release(base);
    release(dxgi);
    return hr;
}

static bool hardwareAdapter(const DXGI_ADAPTER_DESC1 &adapter) {
    // DXGI_ADAPTER_FLAG_SOFTWARE is absent in Kotlin/Native's MinGW headers.
    constexpr UINT software = 2;
    return !(adapter.Flags & (DXGI_ADAPTER_FLAG_REMOTE | software)) &&
        (adapter.AdapterLuid.LowPart || adapter.AdapterLuid.HighPart) &&
        !(adapter.VendorId == 0x1414 && adapter.DeviceId == 0x8c); // Microsoft Basic Render Driver
}

struct WinTarget {
    enum class Failure { None, Hardware, Software };
    static constexpr UINT resumeMessage = WM_APP + 0x4b1;
    HMODULE runtime;
    ID3D11Device *device;
    IDXGISwapChain *swap;
    ID3D11Texture2D *maskCopy;
    HWND owner;
    WinOcclusionFactory *watch;
    DWORD cookie;
    UINT_PTR timer;
    ULONGLONG busyUntil;
    HMONITOR monitor;
    bool forced, fallback, reset, retains, valid, painting, repaint;
    bool occluded, legacyPresent;
    HRESULT hardwareError, maskResult, lastResult;
    unsigned generation;
    Failure failure;

    bool arm(UINT delay) {
        // KillTimer does not retract messages already queued for a previous target.
        static volatile LONG next;
        if (timer) return true;
        if (!owner) return false;
        const UINT_PTR id = 0x4d4b000000000000ull | (UINT)InterlockedIncrement(&next);
        if (!SetTimer(owner, id, delay, nullptr)) return false;
        timer = id;
        return true;
    }

    void stopTimer() {
        if (timer) KillTimer(owner, timer);
        timer = 0;
    }

    void cancelWait() {
        stopTimer();
        busyUntil = 0;
        occluded = false;
        if (watch) {
            watch->UnregisterOcclusionStatus(cookie);
            release(watch);
        }
    }

    void discard(WinCanvas &canvas) {
        cancelWait();
        release(maskCopy);
        release(canvas.brush);
        release(canvas.target);
        release(swap);
        release(device);
        if (runtime) FreeLibrary(runtime);
        runtime = nullptr;
        canvas.hardware = retains = valid = legacyPresent = false;
    }

    void invalidate() {
        cancelWait();
        valid = false;
        if (painting) repaint = true;
    }

    void displayChanged() {
        // This can happen inside a callback. Never release an active BeginDraw target.
        reset = true;
        invalidate();
    }

    // Schedule at most one retry on each backend. A failure in the replacement
    // GPU device must not consume the software renderer's recovery opportunity.
    bool failed(WinCanvas &canvas, HRESULT error) {
        lastResult = error;
        const bool retry = canvas.hardware || failure != Failure::Software;
        if (canvas.hardware) {
            const bool lost = error == (HRESULT)D2DERR_RECREATE_TARGET ||
                error == DXGI_ERROR_DEVICE_REMOVED || error == DXGI_ERROR_DEVICE_RESET;
            hardwareError = error;
            fallback = failure == Failure::Hardware || !lost;
        }
        failure = canvas.hardware ? Failure::Hardware : Failure::Software;
        discard(canvas);
        return retry;
    }

    // Submit the copy once. Retries must map this same texture, never recopy a
    // back buffer that may already contain the application's first frame.
    HRESULT copyBuffer(UINT width, UINT height, ID3D11Texture2D **staging) {
        ID3D11Texture2D *buffer = nullptr;
        D3D11_TEXTURE2D_DESC desc = {};
        HRESULT hr = swap->GetBuffer(0, IID_PPV_ARGS(&buffer));
        if (SUCCEEDED(hr)) {
            buffer->GetDesc(&desc);
            if (desc.Width < width || desc.Height < height || desc.SampleDesc.Count != 1 ||
                desc.Format != DXGI_FORMAT_B8G8R8A8_UNORM) hr = DXGI_ERROR_UNSUPPORTED;
        }
        if (SUCCEEDED(hr)) {
            desc.Width = width;
            desc.Height = height;
            desc.Usage = D3D11_USAGE_STAGING;
            desc.BindFlags = desc.MiscFlags = 0;
            desc.CPUAccessFlags = D3D11_CPU_ACCESS_READ;
            hr = device->CreateTexture2D(&desc, nullptr, staging);
        }
        if (SUCCEEDED(hr)) {
            ID3D11DeviceContext *context = nullptr;
            device->GetImmediateContext(&context);
            D3D11_BOX box = {0, 0, 0, width, height, 1};
            context->CopySubresourceRegion(*staging, 0, 0, 0, 0, buffer, 0, &box);
            context->Flush(); // Queue the copy even if no Present follows for a while.
            release(context);
        }
        release(buffer);
        return hr;
    }

    template<class Read> HRESULT mapCopy(ID3D11Texture2D *staging, UINT flags, Read read) {
        ID3D11DeviceContext *context = nullptr;
        device->GetImmediateContext(&context);
        D3D11_MAPPED_SUBRESOURCE map = {};
        HRESULT hr = context->Map(staging, 0, D3D11_MAP_READ, flags, &map);
        if (SUCCEEDED(hr)) {
            read((const unsigned *)map.pData, map.RowPitch);
            context->Unmap(staging, 0);
        }
        release(context);
        return hr;
    }

    // Synchronous snapshots are instantiated only by the standalone pixel probes.
    template<class Read> HRESULT readBuffer(UINT width, UINT height, Read read) {
        ID3D11Texture2D *staging = nullptr;
        HRESULT hr = copyBuffer(width, height, &staging);
        if (SUCCEEDED(hr)) hr = mapCopy(staging, 0, read);
        release(staging);
        return hr;
    }

    HRESULT checkMask() {
        bool clipped = false;
        HRESULT hr = mapCopy(maskCopy, D3D11_MAP_FLAG_DO_NOT_WAIT, [&](const unsigned *row, UINT) {
            clipped = (row[0] & 0xffffff) == 0xff0000 && (row[1] & 0xffffff) == 0x0000ff;
        });
        if (hr != DXGI_ERROR_WAS_STILL_DRAWING) release(maskCopy);
        if (FAILED(hr)) return hr;
        return clipped ? S_OK : HRESULT_FROM_WIN32(ERROR_INVALID_DATA);
    }

    HRESULT verifyMask(WinCanvas &canvas) {
        // Use the actual, still unpresented surface. A compatibility driver can
        // expose a HAL and a LUID yet silently paint through every geometry clip.
        canvas.target->SetDpi(96, 96);
        canvas.target->BeginDraw();
        canvas.brush->SetColor(D2D1::ColorF(0x0000ffu));
        canvas.target->FillRectangle(D2D1::RectF(0, 0, 2, 1), canvas.brush);
        drawLayerProbe(&canvas);
        HRESULT hr = canvas.target->EndDraw();
        if (FAILED(hr)) return hr;
        hr = copyBuffer(2, 1, &maskCopy);
        return FAILED(hr) ? hr : checkMask();
    }

    HRESULT attachBuffer(WinCanvas &canvas) {
        IDXGISurface *buffer = nullptr;
        HRESULT hr = swap->GetBuffer(0, IID_PPV_ARGS(&buffer));
        if (SUCCEEDED(hr)) {
            auto props = D2D1::RenderTargetProperties(D2D1_RENDER_TARGET_TYPE_HARDWARE,
                D2D1::PixelFormat(DXGI_FORMAT_B8G8R8A8_UNORM, D2D1_ALPHA_MODE_IGNORE));
            hr = canvas.d2d->CreateDxgiSurfaceRenderTarget(buffer, props, &canvas.target);
        }
        release(buffer);
        if (SUCCEEDED(hr)) hr = canvas.target->CreateSolidColorBrush(D2D1::ColorF(0u), &canvas.brush);
        return hr;
    }

    HRESULT hardware(WinCanvas &canvas, HWND window, D2D1_SIZE_U size) {
        // A missing D3D11 runtime must not prevent starting the software renderer.
        runtime = LoadLibraryExW(L"d3d11.dll", nullptr, LOAD_LIBRARY_SEARCH_SYSTEM32);
        if (!runtime) {
            const DWORD error = GetLastError();
            const HRESULT hr = HRESULT_FROM_WIN32(error);
            return FAILED(hr) ? hr : E_FAIL;
        }
        auto create = (PFN_D3D11_CREATE_DEVICE_AND_SWAP_CHAIN)(void *)
            GetProcAddress(runtime, "D3D11CreateDeviceAndSwapChain");
        if (!create) return HRESULT_FROM_WIN32(ERROR_PROC_NOT_FOUND);
        DXGI_SWAP_CHAIN_DESC desc = {};
        desc.BufferDesc.Width = size.width;
        desc.BufferDesc.Height = size.height;
        desc.BufferDesc.Format = DXGI_FORMAT_B8G8R8A8_UNORM;
        desc.SampleDesc.Count = 1;
        desc.BufferUsage = DXGI_USAGE_RENDER_TARGET_OUTPUT;
        desc.BufferCount = 1;
        desc.OutputWindow = window;
        desc.Windowed = TRUE;
        // Single-buffer blt preserves the same pixels between presents, including
        // incremental paints. Keep HWND clipping / GDI child controls in the composition.
        desc.SwapEffect = DXGI_SWAP_EFFECT_SEQUENTIAL;
        HRESULT hr = create(nullptr, D3D_DRIVER_TYPE_HARDWARE, nullptr, D3D11_CREATE_DEVICE_BGRA_SUPPORT,
            nullptr, 0, D3D11_SDK_VERSION, &desc, &swap, &device, nullptr, nullptr);
        if (FAILED(hr)) return hr;
        DXGI_ADAPTER_DESC1 adapter = {};
        hr = windowAdapter(device, &adapter);
        if (FAILED(hr)) return hr;
        if (!hardwareAdapter(adapter)) return DXGI_ERROR_UNSUPPORTED;
        IDXGIFactory *factory = nullptr;
        hr = swap->GetParent(IID_PPV_ARGS(&factory));
        if (SUCCEEDED(hr)) {
            // The shell keeps ownership of Alt+Enter and window placement.
            hr = factory->MakeWindowAssociation(window, DXGI_MWA_NO_WINDOW_CHANGES | DXGI_MWA_NO_ALT_ENTER);
        }
        release(factory);
        if (FAILED(hr)) return hr;
        hr = attachBuffer(canvas);
        if (FAILED(hr)) return hr;
        maskResult = verifyMask(canvas);
        if (FAILED(maskResult) && !(maskResult == DXGI_ERROR_WAS_STILL_DRAWING && maskCopy)) return maskResult;
        // A synchronous WM_PAINT must still establish input layout. The candidate
        // can receive drawing commands, but cannot present before checkMask succeeds.
        canvas.hardware = retains = true;
        ++generation;
        return S_OK;
    }

    HRESULT software(WinCanvas &canvas, HWND window, D2D1_SIZE_U size) {
        ID2D1HwndRenderTarget *target = nullptr;
        auto props = D2D1::RenderTargetProperties(D2D1_RENDER_TARGET_TYPE_SOFTWARE);
        auto hwnd = D2D1::HwndRenderTargetProperties(window, size, D2D1_PRESENT_OPTIONS_RETAIN_CONTENTS);
        HRESULT hr = canvas.d2d->CreateHwndRenderTarget(props, hwnd, &target);
        retains = SUCCEEDED(hr);
        if (!retains) {
            hwnd.presentOptions = D2D1_PRESENT_OPTIONS_NONE;
            hr = canvas.d2d->CreateHwndRenderTarget(props, hwnd, &target);
        }
        if (FAILED(hr)) return hr;
        canvas.target = target;
        hr = target->CreateSolidColorBrush(D2D1::ColorF(0u), &canvas.brush);
        if (SUCCEEDED(hr)) ++generation;
        return hr;
    }

    HRESULT resize(WinCanvas &canvas, D2D1_SIZE_U size) {
        valid = false;
        if (!swap) return static_cast<ID2D1HwndRenderTarget *>(canvas.target)->Resize(size);
        // DXGI requires all references to buffer 0 to be dropped before ResizeBuffers.
        release(canvas.brush);
        release(canvas.target);
        ID3D11DeviceContext *context = nullptr;
        device->GetImmediateContext(&context);
        context->ClearState();
        release(context);
        HRESULT hr = swap->ResizeBuffers(0, size.width, size.height, DXGI_FORMAT_UNKNOWN, 0);
        if (SUCCEEDED(hr)) hr = attachBuffer(canvas);
        if (SUCCEEDED(hr)) ++generation;
        return hr;
    }

    HRESULT prepare(WinCanvas &canvas, HWND window, D2D1_SIZE_U size) {
        owner = window;
        HMONITOR current = MonitorFromWindow(window, MONITOR_DEFAULTTONEAREST);
        if (reset || current != monitor) {
            reset = fallback = false;
            failure = Failure::None;
            monitor = current;
            discard(canvas);
        }
        if (canvas.target) {
            const auto old = canvas.target->GetPixelSize();
            if (old.width == size.width && old.height == size.height) return S_OK;
            // A one-pixel startup window cannot yet run the two-pixel check.
            if (swap || forced || fallback || size.width < 2) {
                HRESULT hr = resize(canvas, size);
                if (SUCCEEDED(hr)) return hr;
            }
            discard(canvas);
        }
        if (!fallback || SUCCEEDED(maskResult)) maskResult = S_FALSE;
        if (!forced && !fallback && size.width >= 2) {
            hardwareError = hardware(canvas, window, size);
            if (SUCCEEDED(hardwareError)) return S_OK;
            discard(canvas);
            fallback = true;
        }
        return software(canvas, window, size);
    }

    HRESULT retryBusy(UINT delay) {
        const ULONGLONG now = GetTickCount64();
        if (!busyUntil) busyUntil = now + 2000;
        if (now >= busyUntil) return HRESULT_FROM_WIN32(ERROR_TIMEOUT);
        return arm(delay) ? DXGI_ERROR_WAS_STILL_DRAWING : E_OUTOFMEMORY;
    }

    HRESULT submitted(HRESULT hr) {
        valid = hr == S_OK && retains && !reset && !repaint;
        if (SUCCEEDED(hr)) failure = Failure::None;
        if (!swap || (hr != DXGI_STATUS_OCCLUDED && hr != DXGI_ERROR_WAS_STILL_DRAWING)) {
            cancelWait();
            return hr;
        }
        const HRESULT removed = device->GetDeviceRemovedReason();
        if (FAILED(removed)) return removed;
        if (!owner || !IsWindowVisible(owner) || IsIconic(owner) || reset || repaint) {
            cancelWait(); // Show, restore or the deferred full repaint will resume work.
            return hr;
        }
        if (hr == DXGI_ERROR_WAS_STILL_DRAWING) {
            if (occluded) cancelWait();
            return retryBusy(USER_TIMER_MINIMUM);
        }
        if (!occluded) {
            cancelWait();
            occluded = true;
            WinOcclusionFactory *factory = nullptr;
            if (SUCCEEDED(swap->GetParent(__uuidof(IDXGIFactory2), (void **)&factory))) {
                if (SUCCEEDED(factory->RegisterOcclusionStatusWindow(owner, resumeMessage, &cookie)))
                    watch = factory;
                else release(factory);
            }
            // One status test closes the race between Present and registration.
            // Only a system without notifications keeps the low-frequency timer.
            if (!arm(250) && !watch) return E_OUTOFMEMORY;
        }
        return hr;
    }

    HRESULT presentBuffer(UINT flags) {
        const HRESULT result = swap->Present(0, flags);
#ifdef MARKI_TRACE_PRESENT
        // The isolated probe counts actual calls, including retries outside WM_PAINT.
        if (tracePresent) tracePresent(traceOwner, flags, result);
#endif
        return result;
    }
#ifdef MARKI_TRACE_PRESENT
    void *traceOwner;
    void (*tracePresent)(void *, UINT, HRESULT);
#endif

    HRESULT present() {
        if (maskCopy) {
            maskResult = checkMask();
            if (FAILED(maskResult)) return submitted(maskResult);
        }
        HRESULT hr = presentBuffer(legacyPresent ? 0 : DXGI_PRESENT_DO_NOT_WAIT);
        // Older DXGI runtimes may reject the flag on a blt-model swap chain.
        // Never turn a busy or lost device into a blocking Present.
        if (!legacyPresent && (hr == DXGI_ERROR_INVALID_CALL || hr == DXGI_ERROR_UNSUPPORTED ||
                hr == E_INVALIDARG || hr == E_NOTIMPL)) {
            const HRESULT removed = device->GetDeviceRemovedReason();
            if (FAILED(removed)) return removed;
            legacyPresent = true;
            hr = presentBuffer(0);
        }
        return submitted(hr);
    }

    HRESULT resume() {
        // Retry the completed frame without repeating the application's paint.
        if (!occluded) return busyUntil ? (lastResult = present()) : S_FALSE;
        // A delayed window message might belong to an older registration. Only
        // the current swap chain can tell us when a full repaint is appropriate.
        HRESULT hr = presentBuffer(DXGI_PRESENT_TEST);
        if (hr == DXGI_STATUS_OCCLUDED) {
            busyUntil = 0;
            if (watch) stopTimer();
        } else if (hr == DXGI_ERROR_WAS_STILL_DRAWING) {
            const HRESULT removed = device->GetDeviceRemovedReason();
            if (FAILED(removed)) return removed;
            return retryBusy(250); // Only retry TEST. Never submit the occluded pixels.
        } else if (SUCCEEDED(hr)) {
            cancelWait();
            valid = false;
            if (owner) InvalidateRect(owner, nullptr, FALSE);
        }
        return hr; // A status test is never a presentation.
    }

    HRESULT finish(WinCanvas &canvas) {
        HRESULT hr = canvas.target->EndDraw();
        if (SUCCEEDED(hr) && canvas.failed) {
            // Resource creation can report removal before EndDraw notices it.
            hr = device ? device->GetDeviceRemovedReason() : E_FAIL;
            if (SUCCEEDED(hr)) hr = E_FAIL;
        }
        if (FAILED(hr)) return hr;
        return swap ? present() : submitted(hr);
    }
};
