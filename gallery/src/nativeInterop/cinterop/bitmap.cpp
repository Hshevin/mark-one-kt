#define _WIN32_WINNT 0x0A00
#define UNICODE
#define NOMINMAX
#include "bitmap.h"
#include "winCanvas.h"
#include "window.h"
#include <wincodec.h>

template<class T> static void drop(T *ptr) {
    if (ptr) ptr->Release();
}

struct Bitmap {
    WinCanvas drawing;
    IWICImagingFactory *factory;
    IWICBitmap *image;
    bool ownsApartment;
};

static void destroy(Bitmap *bitmap) {
    drop(bitmap->drawing.brush);
    drop(bitmap->drawing.target);
    drop(bitmap->drawing.write);
    drop(bitmap->drawing.d2d);
    drop(bitmap->image);
    drop(bitmap->factory);
    if (bitmap->ownsApartment) CoUninitialize();
    free(bitmap);
}

void *gallery_bitmap(int width, int height, double scale) {
    Bitmap *bitmap = (Bitmap *)calloc(1, sizeof(Bitmap));
    if (!bitmap) return nullptr;
    HRESULT apartment = CoInitializeEx(nullptr, COINIT_APARTMENTTHREADED);
    bitmap->ownsApartment = SUCCEEDED(apartment);
    WinCanvas &canvas = bitmap->drawing;
    if (!GetUserDefaultLocaleName(canvas.locale, LOCALE_NAME_MAX_LENGTH)) wcscpy(canvas.locale, L"en-US");
    if ((FAILED(apartment) && apartment != RPC_E_CHANGED_MODE) ||
        FAILED(CoCreateInstance(CLSID_WICImagingFactory, nullptr, CLSCTX_INPROC_SERVER, IID_PPV_ARGS(&bitmap->factory))) ||
        FAILED(bitmap->factory->CreateBitmap(width, height, GUID_WICPixelFormat32bppPBGRA,
            WICBitmapCacheOnLoad, &bitmap->image)) ||
        FAILED(D2D1CreateFactory(D2D1_FACTORY_TYPE_SINGLE_THREADED, &canvas.d2d)) ||
        FAILED(DWriteCreateFactory(DWRITE_FACTORY_TYPE_SHARED, __uuidof(IDWriteFactory), (IUnknown **)&canvas.write)) ||
        FAILED(canvas.d2d->CreateWicBitmapRenderTarget(bitmap->image,
            D2D1::RenderTargetProperties(D2D1_RENDER_TARGET_TYPE_SOFTWARE), &canvas.target)) ||
        FAILED(canvas.target->CreateSolidColorBrush(D2D1::ColorF(0u), &canvas.brush))) {
        destroy(bitmap);
        return nullptr;
    }
    canvas.target->SetDpi((float)(96 * scale), (float)(96 * scale));
    canvas.target->BeginDraw();
    return bitmap;
}

void *gallery_context(void *bitmap) { return &((Bitmap *)bitmap)->drawing; }

static bool save(Bitmap *bitmap, const char *path) {
    IWICStream *stream = nullptr;
    IWICBitmapEncoder *encoder = nullptr;
    IWICBitmapFrameEncode *frame = nullptr;
    const int n = MultiByteToWideChar(CP_UTF8, MB_ERR_INVALID_CHARS, path, -1, nullptr, 0);
    if (n <= 0) return false;
    wchar_t *name = (wchar_t *)calloc(n, sizeof(wchar_t));
    const bool ok = name && MultiByteToWideChar(CP_UTF8, MB_ERR_INVALID_CHARS, path, -1, name, n)
        && SUCCEEDED(bitmap->factory->CreateStream(&stream))
        && SUCCEEDED(stream->InitializeFromFilename(name, GENERIC_WRITE))
        && SUCCEEDED(bitmap->factory->CreateEncoder(GUID_ContainerFormatPng, nullptr, &encoder))
        && SUCCEEDED(encoder->Initialize(stream, WICBitmapEncoderNoCache))
        && SUCCEEDED(encoder->CreateNewFrame(&frame, nullptr))
        && SUCCEEDED(frame->Initialize(nullptr))
        && SUCCEEDED(frame->WriteSource(bitmap->image, nullptr))
        && SUCCEEDED(frame->Commit()) && SUCCEEDED(encoder->Commit());
    drop(frame);
    drop(encoder);
    drop(stream);
    free(name);
    return ok;
}

int gallery_finish(void *handle, const char *path) {
    Bitmap *bitmap = (Bitmap *)handle;
    WinCanvas &canvas = bitmap->drawing;
    while (canvas.top) marki_restore(&canvas);
    const bool rendered = SUCCEEDED(canvas.target->EndDraw());
    const bool ok = rendered && (!path || save(bitmap, path));
    destroy(bitmap);
    return ok;
}
