#pragma once
#include <d3d11.h>

static void drawLayerProbe(WinCanvas *canvas);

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
    HMODULE runtime;
    ID3D11Device *device;
    IDXGISwapChain *swap;
    HMONITOR monitor;
    bool forced, fallback, reset, retains, valid, painting, repaint;
    HRESULT hardwareError, maskResult, lastResult;
    unsigned generation;
    Failure failure;

    void discard(WinCanvas &canvas) {
        release(canvas.brush);
        release(canvas.target);
        release(swap);
        release(device);
        if (runtime) FreeLibrary(runtime);
        runtime = nullptr;
        canvas.hardware = retains = valid = false;
    }

    void invalidate() {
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

    // A one-time device check and the standalone probe use the same staging path.
    // Never map the back buffer during normal window paints or expose screen pixels.
    template<class Read> HRESULT readBuffer(UINT width, UINT height, Read read) {
        ID3D11DeviceContext *context = nullptr;
        ID3D11Texture2D *buffer = nullptr, *staging = nullptr;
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
            hr = device->CreateTexture2D(&desc, nullptr, &staging);
        }
        if (SUCCEEDED(hr)) {
            device->GetImmediateContext(&context);
            D3D11_BOX box = {0, 0, 0, width, height, 1};
            context->CopySubresourceRegion(staging, 0, 0, 0, 0, buffer, 0, &box);
            D3D11_MAPPED_SUBRESOURCE map = {};
            hr = context->Map(staging, 0, D3D11_MAP_READ, 0, &map);
            if (SUCCEEDED(hr)) {
                read((const unsigned *)map.pData, map.RowPitch);
                context->Unmap(staging, 0);
            }
        }
        release(context);
        release(staging);
        release(buffer);
        return hr;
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
        bool clipped = false;
        hr = readBuffer(2, 1, [&](const unsigned *row, UINT) {
            clipped = (row[0] & 0xffffff) == 0xff0000 && (row[1] & 0xffffff) == 0x0000ff;
        });
        if (FAILED(hr)) return hr;
        return clipped ? S_OK : HRESULT_FROM_WIN32(ERROR_INVALID_DATA);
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
        if (SUCCEEDED(maskResult)) {
            canvas.hardware = retains = true;
            ++generation;
        }
        return maskResult;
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
        maskResult = S_FALSE;
        if (!forced && !fallback && size.width >= 2) {
            hardwareError = hardware(canvas, window, size);
            if (SUCCEEDED(hardwareError)) return S_OK;
            discard(canvas);
            fallback = true;
        }
        return software(canvas, window, size);
    }

    HRESULT finish(WinCanvas &canvas) {
        HRESULT hr = canvas.target->EndDraw();
        if (SUCCEEDED(hr) && canvas.failed) {
            // Resource creation can report removal before EndDraw notices it.
            hr = device ? device->GetDeviceRemovedReason() : E_FAIL;
            if (SUCCEEDED(hr)) hr = E_FAIL;
        }
        if (SUCCEEDED(hr) && swap) hr = swap->Present(0, 0);
        // DXGI_STATUS_OCCLUDED is not a submitted frame. Wait for the next real
        // invalidation instead of manufacturing paints while the HWND is covered.
        valid = hr == S_OK && retains && !reset && !repaint;
        if (SUCCEEDED(hr)) failure = Failure::None;
        return hr;
    }
};
