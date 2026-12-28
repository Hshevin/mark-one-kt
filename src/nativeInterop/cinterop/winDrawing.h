#pragma once
#include "drawing.h"
#include <wincodec.h>

// Keep the immutable, device-independent source outside COM. A window may lose its target
// or be replaced between draws, and the final owner can release these bytes on another thread.
KitImage *marki_image_new(int width, int height, int row_bytes, int opaque) {
    KitImage *image = (KitImage *)calloc(1, sizeof(KitImage));
    if (!image) return nullptr;
    image->pixels = (int *)calloc(height, row_bytes);
    if (!image->pixels) {
        free(image);
        return nullptr;
    }
    image->width = width;
    image->height = height;
    image->stride = row_bytes / 4;
    image->opaque = opaque;
    return image;
}

void marki_image_commit(KitImage *) {}

void marki_image_release(KitImage *image) {
    free(image->pixels);
    free(image);
}

struct Imaging {
    HRESULT apartment;
    IWICImagingFactory *factory;

    bool open() {
        apartment = CoInitializeEx(nullptr, COINIT_APARTMENTTHREADED);
        return (SUCCEEDED(apartment) || apartment == RPC_E_CHANGED_MODE) &&
            SUCCEEDED(CoCreateInstance(CLSID_WICImagingFactory, nullptr, CLSCTX_INPROC_SERVER, IID_PPV_ARGS(&factory)));
    }

    void close() {
        release(factory);
        if (SUCCEEDED(apartment)) CoUninitialize();
    }
};

KitImage *marki_image_decode(const char *path, const void *bytes, int count, int max_side, int max_pixels) {
    Imaging codec = {};
    KitImage *image = nullptr;
    IWICStream *stream = nullptr;
    IWICBitmapDecoder *decoder = nullptr;
    IWICBitmapFrameDecode *frame = nullptr;
    IWICFormatConverter *converter = nullptr;
    if (codec.open()) {
        if (path) {
            Wide file(path);
            codec.factory->CreateDecoderFromFilename(file.text, nullptr, GENERIC_READ, WICDecodeMetadataCacheOnDemand, &decoder);
        } else if (SUCCEEDED(codec.factory->CreateStream(&stream)) &&
                   SUCCEEDED(stream->InitializeFromMemory((BYTE *)bytes, count))) {
            codec.factory->CreateDecoderFromStream(stream, nullptr, WICDecodeMetadataCacheOnDemand, &decoder);
        }
        UINT w, h;
        if (decoder && SUCCEEDED(decoder->GetFrame(0, &frame)) && SUCCEEDED(frame->GetSize(&w, &h)) &&
            w > 0 && h > 0 && w <= (UINT)max_side && h <= (UINT)max_side && w <= (UINT)max_pixels / h &&
            SUCCEEDED(codec.factory->CreateFormatConverter(&converter)) &&
            SUCCEEDED(converter->Initialize(frame, GUID_WICPixelFormat32bppPBGRA, WICBitmapDitherTypeNone,
                                            nullptr, 0, WICBitmapPaletteTypeCustom))) {
            image = marki_image_new(w, h, w * 4, 0);
            if (image && FAILED(converter->CopyPixels(nullptr, w * 4, w * h * 4, (BYTE *)image->pixels))) {
                marki_image_release(image);
                image = nullptr;
            }
        }
    }
    release(converter);
    release(frame);
    release(decoder);
    release(stream);
    codec.close();
    return image;
}

int marki_image_png(KitImage *image, const char *path) {
    Imaging codec = {};
    IWICStream *stream = nullptr;
    IWICBitmapEncoder *encoder = nullptr;
    IWICBitmapFrameEncode *frame = nullptr;
    IWICBitmap *bitmap = nullptr;
    Wide name(path);
    UINT pitch = image->stride * 4;
    const bool ok = codec.open() &&
        SUCCEEDED(codec.factory->CreateBitmapFromMemory(image->width, image->height,
            image->opaque ? GUID_WICPixelFormat32bppBGR : GUID_WICPixelFormat32bppPBGRA,
            pitch, image->height * pitch, (BYTE *)image->pixels, &bitmap)) &&
        SUCCEEDED(codec.factory->CreateStream(&stream)) &&
        SUCCEEDED(stream->InitializeFromFilename(name.text, GENERIC_WRITE)) &&
        SUCCEEDED(codec.factory->CreateEncoder(GUID_ContainerFormatPng, nullptr, &encoder)) &&
        SUCCEEDED(encoder->Initialize(stream, WICBitmapEncoderNoCache)) &&
        SUCCEEDED(encoder->CreateNewFrame(&frame, nullptr)) && SUCCEEDED(frame->Initialize(nullptr)) &&
        SUCCEEDED(frame->WriteSource(bitmap, nullptr)) &&
        SUCCEEDED(frame->Commit()) && SUCCEEDED(encoder->Commit());
    release(frame);
    release(encoder);
    release(stream);
    release(bitmap);
    codec.close();
    return ok;
}

struct Offscreen {
    WinCanvas canvas;
    Imaging codec;
    IWICBitmap *bitmap;
};

static void dropOffscreen(Offscreen *frame) {
    release(frame->canvas.brush);
    release(frame->canvas.target);
    release(frame->canvas.write);
    release(frame->canvas.d2d);
    release(frame->bitmap);
    frame->codec.close();
    free(frame);
}

void *marki_bitmap_begin(KitImage *image, double scale) {
    Offscreen *frame = (Offscreen *)calloc(1, sizeof(Offscreen));
    if (!frame) return nullptr;
    WinCanvas &canvas = frame->canvas;
    if (!GetUserDefaultLocaleName(canvas.locale, LOCALE_NAME_MAX_LENGTH)) wcscpy(canvas.locale, L"en-US");
    if (!frame->codec.open() ||
        FAILED(frame->codec.factory->CreateBitmap(image->width, image->height, GUID_WICPixelFormat32bppPBGRA,
            WICBitmapCacheOnLoad, &frame->bitmap)) ||
        FAILED(D2D1CreateFactory(D2D1_FACTORY_TYPE_SINGLE_THREADED, &canvas.d2d)) ||
        FAILED(DWriteCreateFactory(DWRITE_FACTORY_TYPE_SHARED, __uuidof(IDWriteFactory), (IUnknown **)&canvas.write)) ||
        FAILED(canvas.d2d->CreateWicBitmapRenderTarget(frame->bitmap,
            D2D1::RenderTargetProperties(D2D1_RENDER_TARGET_TYPE_SOFTWARE), &canvas.target)) ||
        FAILED(canvas.target->CreateSolidColorBrush(D2D1::ColorF(0u), &canvas.brush))) {
        dropOffscreen(frame);
        return nullptr;
    }
    canvas.target->SetDpi((float)(96 * scale), (float)(96 * scale));
    canvas.target->BeginDraw();
    canvas.target->Clear(D2D1::ColorF(0u, 0.f));
    return &canvas;
}

int marki_bitmap_end(void *canvas, KitImage *image, int keep) {
    Offscreen *frame = (Offscreen *)canvas;
    finishClips(&frame->canvas);
    const UINT pitch = image->stride * 4;
    const bool ok = SUCCEEDED(frame->canvas.target->EndDraw()) &&
        (!keep || SUCCEEDED(frame->bitmap->CopyPixels(nullptr, pitch, pitch * image->height, (BYTE *)image->pixels)));
    dropOffscreen(frame);
    return ok;
}

int marki_draw_image(void *canvas, KitImage *image, double sx, double sy, double sw, double sh,
                     double x, double y, double w, double h, double opacity, int nearest) {
    WinCanvas *k = (WinCanvas *)canvas;
    const int left = (int)floor(sx), top = (int)floor(sy);
    const int width = (int)ceil(sx + sw) - left, height = (int)ceil(sy + sh) - top;
    if (left < 0 || top < 0 || width <= 0 || height <= 0 ||
        width > image->width - left || height > image->height - top) return 0;
    // The source always uses pixel units. Only the target carries the display DPI.
    const auto props = D2D1::BitmapProperties(D2D1::PixelFormat(DXGI_FORMAT_B8G8R8A8_UNORM,
        image->opaque ? D2D1_ALPHA_MODE_IGNORE : D2D1_ALPHA_MODE_PREMULTIPLIED), 96.f, 96.f);
    ID2D1Bitmap *bitmap = nullptr;
    if (FAILED(k->target->CreateBitmap(D2D1::SizeU(width, height), image->pixels + top * image->stride + left,
        image->stride * 4, props, &bitmap))) return 0;
    k->target->DrawBitmap(bitmap, rect(x, y, w, h), (float)opacity, nearest ?
        D2D1_BITMAP_INTERPOLATION_MODE_NEAREST_NEIGHBOR : D2D1_BITMAP_INTERPOLATION_MODE_LINEAR,
        rect(sx - left, sy - top, sw, sh));
    release(bitmap);
    return 1;
}

void marki_concat(void *canvas, double a, double b, double c, double d, double tx, double ty) {
    WinCanvas *k = (WinCanvas *)canvas;
    D2D1::Matrix3x2F parent;
    k->target->GetTransform(&parent);
    // Direct2D uses row vectors. Apply the local transform before the parent.
    k->target->SetTransform(D2D1::Matrix3x2F((float)a, (float)b, (float)c, (float)d, (float)tx, (float)ty) * parent);
}

static bool pushMask(WinCanvas *k, ID2D1Geometry *mask) {
    auto *entry = (Mask *)malloc(sizeof(Mask));
    if (!entry) return false;
    if (FAILED(k->target->CreateLayer(nullptr, &entry->layer))) {
        free(entry);
        return false;
    }
    k->target->PushLayer(D2D1::LayerParameters(D2D1::InfiniteRect(), mask), entry->layer);
    entry->depth = ++k->clips;
    entry->previous = k->masks;
    k->masks = entry;
    return true;
}

int marki_path(void *canvas, const double *commands, int count, int even_odd, int mode, int argb, double width) {
    WinCanvas *k = (WinCanvas *)canvas;
    ID2D1PathGeometry *path = nullptr;
    ID2D1GeometrySink *sink = nullptr;
    if (FAILED(k->d2d->CreatePathGeometry(&path))) return 0;
    if (FAILED(path->Open(&sink))) {
        release(path);
        return 0;
    }

    sink->SetFillMode(even_odd ? D2D1_FILL_MODE_ALTERNATE : D2D1_FILL_MODE_WINDING);
    const auto end = mode == MARKI_PATH_STROKE ? D2D1_FIGURE_END_OPEN : D2D1_FIGURE_END_CLOSED;
    bool open = false;
    for (int i = 0; i < count;) {
        int op = (int)commands[i++];
        const double *p = commands + i;
        switch (op) {
            case MARKI_MOVE_TO:
                if (open) sink->EndFigure(end);
                sink->BeginFigure(D2D1::Point2F((float)p[0], (float)p[1]), D2D1_FIGURE_BEGIN_FILLED);
                i += 2;
                open = true;
                break;
            case MARKI_LINE_TO:
                sink->AddLine(D2D1::Point2F((float)p[0], (float)p[1]));
                i += 2;
                break;
            case MARKI_CUBIC_TO:
                sink->AddBezier(D2D1::BezierSegment(D2D1::Point2F((float)p[0], (float)p[1]),
                    D2D1::Point2F((float)p[2], (float)p[3]), D2D1::Point2F((float)p[4], (float)p[5])));
                i += 6;
                break;
            case MARKI_CLOSE_PATH:
                sink->EndFigure(D2D1_FIGURE_END_CLOSED);
                open = false;
                break;
        }
    }
    if (open) sink->EndFigure(end);
    bool ok = SUCCEEDED(sink->Close());
    release(sink);
    if (ok && mode == MARKI_PATH_CLIP) {
        ok = pushMask(k, path);
    } else if (ok && mode == MARKI_PATH_STROKE) {
        ID2D1StrokeStyle *style = nullptr;
        const auto round = D2D1_CAP_STYLE_ROUND;
        ok = SUCCEEDED(k->d2d->CreateStrokeStyle(D2D1::StrokeStyleProperties(round, round, round,
            D2D1_LINE_JOIN_ROUND), nullptr, 0, &style));
        if (ok) k->target->DrawGeometry(path, ink(k, argb), (float)width, style);
        release(style);
    } else if (ok) k->target->FillGeometry(path, ink(k, argb));
    release(path);
    return ok;
}
