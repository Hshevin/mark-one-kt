#define _WIN32_WINNT 0x0A00
#define NOMINMAX
#include <windows.h>
#include <d2d1.h>
#include <wincodec.h>
#include "host.h"

// Deliberately independent of all MarkI headers, handles and resource factories.
struct Host {
    ID2D1Factory *factory;
    IWICImagingFactory *codec;
    IWICBitmap *bitmap;
    ID2D1RenderTarget *target;
    ID2D1SolidColorBrush *brush;
    D2D1_MATRIX_3X2_F transform;
    UINT side;
    float dpi;
    bool uninitialize, active;
};

void host_close(void *host) {
    auto *h = (Host *)host;
    if (h->active) {
        h->target->PopAxisAlignedClip();
        h->target->EndDraw();
    }
    if (h->brush) h->brush->Release();
    if (h->target) h->target->Release();
    if (h->bitmap) h->bitmap->Release();
    if (h->codec) h->codec->Release();
    if (h->factory) h->factory->Release();
    if (h->uninitialize) CoUninitialize();
    free(h);
}

void *host_open(double scale, int matrix) {
    auto *h = (Host *)calloc(1, sizeof(Host));
    if (!h) return nullptr;
    h->side = (UINT)(scale * 96);
    h->dpi = matrix ? 96 : (float)h->side;
    float unit = matrix ? (float)scale : 1;
    auto init = CoInitializeEx(nullptr, COINIT_APARTMENTTHREADED);
    h->uninitialize = SUCCEEDED(init);
    if ((FAILED(init) && init != RPC_E_CHANGED_MODE) ||
        FAILED(D2D1CreateFactory(D2D1_FACTORY_TYPE_SINGLE_THREADED, &h->factory)) ||
        FAILED(CoCreateInstance(CLSID_WICImagingFactory, nullptr, CLSCTX_INPROC_SERVER, IID_PPV_ARGS(&h->codec))) ||
        FAILED(h->codec->CreateBitmap(h->side, h->side, GUID_WICPixelFormat32bppPBGRA,
            WICBitmapCacheOnLoad, &h->bitmap)) ||
        FAILED(h->factory->CreateWicBitmapRenderTarget(h->bitmap,
            D2D1::RenderTargetProperties(D2D1_RENDER_TARGET_TYPE_SOFTWARE), &h->target)) ||
        FAILED(h->target->CreateSolidColorBrush(D2D1::ColorF(0x00FF00u), &h->brush))) {
        host_close(h);
        return nullptr;
    }
    auto *target = h->target;
    target->SetDpi(h->dpi, h->dpi);
    target->BeginDraw();
    target->Clear(D2D1::ColorF(0u));
    target->PushAxisAlignedClip(D2D1::RectF(12 * unit, 16 * unit, 84 * unit, 80 * unit),
        D2D1_ANTIALIAS_MODE_ALIASED);
    h->transform = D2D1::Matrix3x2F(unit, 0, 0, unit, 8 * unit, 12 * unit);
    target->SetTransform(h->transform);
    h->active = true;
    return h;
}

void *host_target(void *host) { return ((Host *)host)->target; }

int host_unchanged(void *host) {
    auto *h = (Host *)host;
    D2D1_MATRIX_3X2_F current;
    h->target->GetTransform(&current);
    float x, y;
    h->target->GetDpi(&x, &y);
    return x == h->dpi && y == h->dpi && !memcmp(&current, &h->transform, sizeof(current));
}

int host_finish(void *host, void *output, int bytes) {
    auto *h = (Host *)host;
    // A leaked child clip hides the green. A lost host clip spills over its right and bottom.
    h->target->FillRectangle(D2D1::RectF(64, 56, 88, 88), h->brush);
    h->target->PopAxisAlignedClip();
    h->active = false;
    return SUCCEEDED(h->target->EndDraw()) &&
        SUCCEEDED(h->bitmap->CopyPixels(nullptr, h->side * 4, bytes, (BYTE *)output));
}
