#pragma once
#include "drawing.h"
#include <wincodec.h>

// Keep the immutable, device-independent source outside COM. A window may lose its target
// or be replaced between draws, and the final owner can release these bytes on another thread.
KitImage *marki_image_new(int width, int height, int row_bytes, int opaque) {
    if (width < 1 || width > 32767 || height < 1 || height > 32767 || row_bytes % 4 != 0 ||
        row_bytes < width * 4 || row_bytes > 536870912 / height) return nullptr;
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
    return marki_image_decode_limited(path, bytes, count, max_side, max_pixels, NULL);
}

KitImage *marki_image_decode_limited(const char *path, const void *bytes, int count, int max_side, int max_pixels,
                                     int *too_large) {
    if (too_large) *too_large = 0;
    if (max_side < 1 || max_side > 32767 || max_pixels < 1 || max_pixels > 134217728 ||
        (!path && (!bytes || count < 1))) return nullptr;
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
        UINT w = 0, h = 0;
        bool sized = decoder && SUCCEEDED(decoder->GetFrame(0, &frame)) && SUCCEEDED(frame->GetSize(&w, &h)) && w && h;
        bool over = sized && (w > (UINT)max_side || h > (UINT)max_side || w > (UINT)max_pixels / h);
        if (too_large && over) *too_large = 1;
        if (sized && !over &&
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
    int x, y, width, height;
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

void *marki_bitmap_begin(KitImage *image, double scale, int x, int y, int w, int h, int preserve) {
    Offscreen *frame = (Offscreen *)calloc(1, sizeof(Offscreen));
    if (!frame) return nullptr;
    WinCanvas &canvas = frame->canvas;
    canvas.bitmap = true;
    if (!GetUserDefaultLocaleName(canvas.locale, LOCALE_NAME_MAX_LENGTH)) wcscpy(canvas.locale, L"en-US");
    if (!frame->codec.open() ||
        FAILED(frame->codec.factory->CreateBitmap(w, h, GUID_WICPixelFormat32bppPBGRA,
            WICBitmapCacheOnLoad, &frame->bitmap)) ||
        FAILED(D2D1CreateFactory(D2D1_FACTORY_TYPE_SINGLE_THREADED, &canvas.d2d)) ||
        FAILED(DWriteCreateFactory(DWRITE_FACTORY_TYPE_SHARED, __uuidof(IDWriteFactory), (IUnknown **)&canvas.write)) ||
        FAILED(canvas.d2d->CreateWicBitmapRenderTarget(frame->bitmap,
            D2D1::RenderTargetProperties(D2D1_RENDER_TARGET_TYPE_SOFTWARE), &canvas.target)) ||
        FAILED(canvas.target->CreateSolidColorBrush(D2D1::ColorF(0u), &canvas.brush))) {
        dropOffscreen(frame);
        return nullptr;
    }
    frame->x = x;
    frame->y = y;
    frame->width = w;
    frame->height = h;
    canvas.target->SetDpi((float)(96 * scale), (float)(96 * scale));
    canvas.target->BeginDraw();
    canvas.target->Clear(D2D1::ColorF(0u, 0.f));
    // Direct2D may keep a private copy of the WIC pixels between BeginDraw calls.
    // Restore just the update through Direct2D and never mutate the WIC bitmap behind it.
    if (preserve && !marki_draw_image(&canvas, image, x, y, w, h, 0, 0, w / scale, h / scale, 1, 1)) {
        canvas.target->EndDraw();
        dropOffscreen(frame);
        return nullptr;
    }
    canvas.target->SetTransform(D2D1::Matrix3x2F::Translation((float)(-x / scale), (float)(-y / scale)));
    return &canvas;
}

int marki_bitmap_end(void *canvas, KitImage *image, int keep) {
    Offscreen *frame = (Offscreen *)canvas;
    finishClips(&frame->canvas);
    const UINT pitch = image->stride * 4;
    const UINT bytes = (frame->height - 1) * pitch + frame->width * 4;
    int *dest = image->pixels + frame->y * image->stride + frame->x;
    const bool ok = SUCCEEDED(frame->canvas.target->EndDraw()) && !frame->canvas.failed &&
        (!keep || SUCCEEDED(frame->bitmap->CopyPixels(nullptr, pitch, bytes, (BYTE *)dest)));
    dropOffscreen(frame);
    return ok;
}

// Crop only a device upload. Retain a source pixel on both sides of the visible
// interval for bilinear filtering. The logical destination and sampling phase stay linked.
static bool visibleAxis(double &source, double &span, double &origin, double &extent,
                        double scale, double translate, double limit) {
    if (scale == 0) return false;
    const double a = -translate / scale, b = (limit - translate) / scale;
    const double left = fmax(origin, fmin(a, b));
    const double right = fmin(origin + extent, fmax(a, b));
    if (left >= right) return false;
    if (left == origin && right == origin + extent) return true;
    const double ratio = span / extent;
    const double start = fmax(source, floor(source + (left - origin) * ratio) - 1);
    const double end = fmin(source + span, ceil(source + (right - origin) * ratio) + 1);
    origin += (start - source) / ratio;
    extent = (end - start) / ratio;
    source = start;
    span = end - start;
    return true;
}

// Window paint callbacks cross a C boundary. Defer device failures to the existing
// discard-and-retry path, and never run a masked operation without its clip.
static int failedCommand(WinCanvas *k, bool clip = false) {
    k->failed = true;
    if (clip) {
        k->target->PushAxisAlignedClip(rect(0, 0, 0, 0), D2D1_ANTIALIAS_MODE_ALIASED);
        ++k->clips;
    }
    return k->inWindow;
}

// Use a one-pixel apron for bilinear interpolation. The brush maps each texel to the same
// destination as the whole image. Pixel-aligned coverage is disjoint even with partial opacity.
static bool imageTiles(ID2D1RenderTarget *target, KitImage *image, const D2D1_BITMAP_PROPERTIES &props,
                       int limit, int left, int top, int right, int bottom,
                       double sx, double sy, double sw, double sh, double x, double y, double w, double h,
                       double opacity, bool nearest) {
    if (limit <= 2) return false;
    const int tile = limit > 2050 ? 2048 : limit - 2;
    const double kx = w / sw, ky = h / sh;
    const auto previous = target->GetAntialiasMode();
    target->SetAntialiasMode(D2D1_ANTIALIAS_MODE_ALIASED);
    bool ok = true;
    for (int j = top; j < bottom && ok; j += tile) {
        int j1 = j + tile < bottom ? j + tile : bottom;
        double y0 = j == top ? y : y + (j - sy) * ky;
        double y1 = j1 == bottom ? y + h : y + (j1 - sy) * ky;
        for (int i = left; i < right && ok; i += tile) {
            int i1 = i + tile < right ? i + tile : right;
            double x0 = i == left ? x : x + (i - sx) * kx;
            double x1 = i1 == right ? x + w : x + (i1 - sx) * kx;
            int l = i - (!nearest && i > left), r = i1 + (!nearest && i1 < right);
            int t = j - (!nearest && j > top), b = j1 + (!nearest && j1 < bottom);
            ID2D1Bitmap *bitmap = nullptr;
            ID2D1BitmapBrush *brush = nullptr;
            ok = SUCCEEDED(target->CreateBitmap(D2D1::SizeU(r-l, b-t), image->pixels + t * image->stride + l,
                                                image->stride * 4, props, &bitmap)) &&
                 SUCCEEDED(target->CreateBitmapBrush(bitmap, &brush));
            if (ok) {
                brush->SetOpacity((float)opacity);
                brush->SetInterpolationMode(nearest ? D2D1_BITMAP_INTERPOLATION_MODE_NEAREST_NEIGHBOR :
                                                     D2D1_BITMAP_INTERPOLATION_MODE_LINEAR);
                brush->SetTransform(D2D1::Matrix3x2F((float)kx, 0, 0, (float)ky,
                    (float)(x + (l - sx) * kx), (float)(y + (t - sy) * ky)));
                target->FillRectangle(D2D1::RectF((float)x0, (float)y0, (float)x1, (float)y1), brush);
            }
            release(brush);
            release(bitmap);
        }
    }
    target->SetAntialiasMode(previous);
    return ok;
}

int marki_draw_image(void *canvas, KitImage *image, double sx, double sy, double sw, double sh,
                     double x, double y, double w, double h, double opacity, int nearest) {
    WinCanvas *k = (WinCanvas *)canvas;
    D2D1_MATRIX_3X2_F transform;
    k->target->GetTransform(&transform);
    if (transform._12 == 0 && transform._21 == 0) {
        const auto size = k->target->GetSize();
        if (!visibleAxis(sx, sw, x, w, transform._11, transform._31, size.width) ||
            !visibleAxis(sy, sh, y, h, transform._22, transform._32, size.height)) return 1;
    }
    const int left = (int)floor(sx), top = (int)floor(sy);
    const int width = (int)fmin(image->width, ceil(sx + sw)) - left;
    const int height = (int)fmin(image->height, ceil(sy + sh)) - top;
    if (left < 0 || top < 0 || width <= 0 || height <= 0) return failedCommand(k);
    // The source always uses pixel units. Only the target carries the display DPI.
    const auto props = D2D1::BitmapProperties(D2D1::PixelFormat(DXGI_FORMAT_B8G8R8A8_UNORM,
        image->opaque ? D2D1_ALPHA_MODE_IGNORE : D2D1_ALPHA_MODE_PREMULTIPLIED), 96.f, 96.f);
    const UINT maximum = k->target->GetMaximumBitmapSize();
    const int limit = maximum > 4096 ? 4096 : (int)maximum;
    if (width > limit || height > limit)
        return imageTiles(k->target, image, props, limit, left, top, left + width, top + height,
                          sx, sy, sw, sh, x, y, w, h, opacity, nearest != 0) ? 1 : failedCommand(k);
    ID2D1Bitmap *bitmap = nullptr;
    if (FAILED(k->target->CreateBitmap(D2D1::SizeU(width, height), image->pixels + top * image->stride + left,
        image->stride * 4, props, &bitmap))) return failedCommand(k);
    k->target->DrawBitmap(bitmap, rect(x, y, w, h), (float)opacity, nearest ?
        D2D1_BITMAP_INTERPOLATION_MODE_NEAREST_NEIGHBOR : D2D1_BITMAP_INTERPOLATION_MODE_LINEAR,
        rect(sx - left, sy - top, sw, sh));
    release(bitmap);
    return 1;
}

int marki_gradient(void *canvas, double x, double y, double w, double h,
                   double x0, double y0, double x1, double y1, double radius,
                   const double *stops, const double *rgba, int count) {
    auto target = ((WinCanvas *)canvas)->target;
    auto colors = (D2D1_GRADIENT_STOP *)calloc(count, sizeof(D2D1_GRADIENT_STOP));
    if (!colors) return 0;
    for (int i = 0; i < count; ++i, rgba += 4) {
        colors[i].position = (float)stops[i];
        colors[i].color = D2D1::ColorF((float)rgba[0], (float)rgba[1], (float)rgba[2], (float)rgba[3]);
    }
    ID2D1GradientStopCollection *collection = nullptr;
    HRESULT hr = target->CreateGradientStopCollection(colors, count,
        D2D1_GAMMA_2_2, D2D1_EXTEND_MODE_CLAMP, &collection);
    free(colors);
    if (FAILED(hr)) return 0;
    auto from = D2D1::Point2F((float)x0, (float)y0);
    if (radius > 0) {
        ID2D1RadialGradientBrush *brush = nullptr;
        D2D1_RADIAL_GRADIENT_BRUSH_PROPERTIES props = {from, {0, 0}, (float)radius, (float)radius};
        hr = target->CreateRadialGradientBrush(&props, nullptr, collection, &brush);
        if (SUCCEEDED(hr)) target->FillRectangle(rect(x, y, w, h), brush);
        release(brush);
    } else {
        ID2D1LinearGradientBrush *brush = nullptr;
        D2D1_LINEAR_GRADIENT_BRUSH_PROPERTIES props = {from, D2D1::Point2F((float)x1, (float)y1)};
        hr = target->CreateLinearGradientBrush(&props, nullptr, collection, &brush);
        if (SUCCEEDED(hr)) target->FillRectangle(rect(x, y, w, h), brush);
        release(brush);
    }
    collection->Release();
    return SUCCEEDED(hr);
}

void marki_concat(void *canvas, double a, double b, double c, double d, double tx, double ty) {
    WinCanvas *k = (WinCanvas *)canvas;
    D2D1::Matrix3x2F parent;
    k->target->GetTransform(&parent);
    // Direct2D uses row vectors. Apply the local transform before the parent.
    k->target->SetTransform(D2D1::Matrix3x2F((float)a, (float)b, (float)c, (float)d, (float)tx, (float)ty) * parent);
}

// Some providers accept PushLayer and then ignore its mask. Only the first
// of the two pixels should receive the fill. Test each rendering domain separately.
static void drawLayerProbe(WinCanvas *canvas) {
    ID2D1RectangleGeometry *left = nullptr;
    ID2D1Layer *layer = nullptr;
    if (SUCCEEDED(canvas->d2d->CreateRectangleGeometry(rect(0, 0, 1, 1), &left)) &&
        SUCCEEDED(canvas->target->CreateLayer(&layer))) {
        canvas->target->PushLayer(D2D1::LayerParameters(rect(0, 0, 2, 1), left), layer);
        canvas->target->FillRectangle(rect(0, 0, 2, 1), ink(canvas, 0xffff0000));
        canvas->target->PopLayer();
    }
    release(layer);
    release(left);
}

static bool layersClip() {
    static volatile LONG supported;
    const LONG known = InterlockedCompareExchange(&supported, 0, 0);
    if (known) return known > 0;
    int pixels[2] = {};
    KitImage probe = {2, 1, 2, 0, pixels, nullptr};
    WinCanvas *canvas = (WinCanvas *)marki_bitmap_begin(&probe, 1, 0, 0, 2, 1, 0);
    if (!canvas) return false;
    drawLayerProbe(canvas);
    const bool ok = marki_bitmap_end(canvas, &probe, 1) && (unsigned)pixels[0] == 0xffff0000 && pixels[1] == 0;
    InterlockedCompareExchange(&supported, ok ? 1 : -1, 0);
    return ok;
}

// Render a clipped group to a compatible target, then paint the mask with its bitmap.
// Its origin is aligned to physical pixels and its allocation is bounded by the parent.
static bool beginMaskBitmap(WinCanvas *k, Mask *entry, ID2D1Geometry *mask) {
    D2D1::Matrix3x2F local;
    k->target->GetTransform(&local);
    D2D1_RECT_F bounds;
    if (FAILED(mask->GetBounds(&local, &bounds))) return false;
    float dx, dy;
    k->target->GetDpi(&dx, &dy);
    D2D1_SIZE_U size = k->target->GetPixelSize();
    float x = fmaxf(0, fminf((float)size.width, floorf(bounds.left * dx / 96)));
    float y = fmaxf(0, fminf((float)size.height, floorf(bounds.top * dy / 96)));
    size.width = (UINT)fmaxf(1, fminf(size.width, ceilf(bounds.right * dx / 96)) - x);
    size.height = (UINT)fmaxf(1, fminf(size.height, ceilf(bounds.bottom * dy / 96)) - y);
    local._31 -= x * 96 / dx;
    local._32 -= y * 96 / dy;
    entry->brushTransform = local;
    if (!D2D1InvertMatrix(&entry->brushTransform)) return false;

    ID2D1BitmapRenderTarget *child = nullptr;
    ID2D1SolidColorBrush *brush = nullptr;
    auto format = D2D1::PixelFormat(DXGI_FORMAT_B8G8R8A8_UNORM, D2D1_ALPHA_MODE_PREMULTIPLIED);
    if (FAILED(k->target->CreateCompatibleRenderTarget(nullptr, &size, &format,
            D2D1_COMPATIBLE_RENDER_TARGET_OPTIONS_NONE, &child))) return false;
    if (FAILED(child->CreateSolidColorBrush(D2D1::ColorF(0u), &brush))) {
        release(child);
        return false;
    }
    entry->parent = k->target;
    entry->parentBrush = k->brush;
    mask->AddRef();
    entry->geometry = mask;
    k->target = child;
    k->brush = brush;
    child->SetDpi(dx, dy);
    child->BeginDraw();
    child->Clear(D2D1::ColorF(0u, 0.f));
    child->SetTransform(local);
    return true;
}

static void popMask(WinCanvas *k, Mask *entry) {
    if (entry->layer) {
        k->target->PopLayer();
        release(entry->layer);
        return;
    }
    auto *child = static_cast<ID2D1BitmapRenderTarget *>(k->target);
    ID2D1Bitmap *bitmap = nullptr;
    ID2D1BitmapBrush *brush = nullptr;
    if (SUCCEEDED(child->EndDraw()) && SUCCEEDED(child->GetBitmap(&bitmap)) &&
        SUCCEEDED(entry->parent->CreateBitmapBrush(bitmap, &brush))) {
        brush->SetInterpolationMode(D2D1_BITMAP_INTERPOLATION_MODE_NEAREST_NEIGHBOR);
        brush->SetTransform(entry->brushTransform);
        entry->parent->FillGeometry(entry->geometry, brush);
    } else k->failed = true;
    release(brush);
    release(bitmap);
    release(entry->geometry);
    release(k->brush);
    release(child);
    k->target = entry->parent;
    k->brush = entry->parentBrush;
}

static bool pushMask(WinCanvas *k, ID2D1Geometry *mask) {
    auto *entry = (Mask *)calloc(1, sizeof(Mask));
    if (!entry) return false;
    if ((k->hardware || layersClip()) && SUCCEEDED(k->target->CreateLayer(&entry->layer))) {
        k->target->PushLayer(D2D1::LayerParameters(D2D1::InfiniteRect(), mask), entry->layer);
    } else if (!beginMaskBitmap(k, entry, mask)) {
        free(entry);
        return false;
    }
    entry->depth = ++k->clips;
    entry->previous = k->masks;
    k->masks = entry;
    return true;
}

// A software renderer can return S_OK yet extend the tangent of a line into the
// margin when a cubic starts at its endpoint. Probe pixels on a separate target.
// This never changes the caller's transform, clips or in-progress drawing session.
static bool brokenCurveJoins() {
    static volatile LONG cached;
    const LONG known = InterlockedCompareExchange(&cached, 0, 0);
    if (known) return known < 0;
    int pixels[96 * 96] = {};
    KitImage probe = {96, 96, 96, 0, pixels, nullptr};
    auto *k = (WinCanvas *)marki_bitmap_begin(&probe, 1, 0, 0, 96, 96, 0);
    if (!k) return false;
    ID2D1PathGeometry *path = nullptr;
    ID2D1GeometrySink *sink = nullptr;
    ID2D1StrokeStyle *style = nullptr;
    const auto cap = D2D1_CAP_STYLE_ROUND;
    if (SUCCEEDED(k->d2d->CreatePathGeometry(&path)) && SUCCEEDED(path->Open(&sink))) {
        sink->BeginFigure(D2D1::Point2F(3, 18), D2D1_FIGURE_BEGIN_FILLED);
        sink->AddLine(D2D1::Point2F(3, 6));
        sink->AddBezier(D2D1::BezierSegment(D2D1::Point2F(3, 14.f / 3),
            D2D1::Point2F(11.f / 3, 4), D2D1::Point2F(5, 4)));
        sink->AddLine(D2D1::Point2F(20, 4));
        sink->EndFigure(D2D1_FIGURE_END_OPEN);
        if (SUCCEEDED(sink->Close()) && SUCCEEDED(k->d2d->CreateStrokeStyle(
                D2D1::StrokeStyleProperties(cap, cap, cap, D2D1_LINE_JOIN_ROUND), nullptr, 0, &style))) {
            k->target->SetTransform(D2D1::Matrix3x2F::Translation(36, 36));
            k->target->DrawGeometry(path, ink(k, 0xffffffff), 1.7f, style);
        }
    }
    release(style);
    release(sink);
    release(path);
    if (!marki_bitmap_end(k, &probe, 1)) return false;
    bool inside = false, outside = false;
    for (int y = 0; y < 96; ++y) for (int x = 0; x < 96; ++x) {
        if ((pixels[y * 96 + x] & 255) < 10) continue;
        if (x >= 35 && x < 61 && y >= 35 && y < 61) inside = true;
        else outside = true;
    }
    if (!inside) return false; // Inconclusive. Never cache a device or allocation failure.
    InterlockedCompareExchange(&cached, outside ? -1 : 1, 0);
    return outside;
}

// Preserve one figure, its joins and its round end caps. Bound the flattening
// tolerance in device pixels including zoom, shear, reflection and target DPI.
static ID2D1PathGeometry *linearStroke(WinCanvas *k, ID2D1PathGeometry *path) {
    D2D1_MATRIX_3X2_F m;
    float dx, dy;
    k->target->GetTransform(&m);
    k->target->GetDpi(&dx, &dy);
    const double scale = hypot(hypot(m._11 * (double)dx, m._12 * (double)dy),
                               hypot(m._21 * (double)dx, m._22 * (double)dy)) / 96;
    const float tolerance = (float)(0.15 / fmax(1., scale));
    ID2D1PathGeometry *line = nullptr;
    ID2D1GeometrySink *sink = nullptr;
    if (FAILED(k->d2d->CreatePathGeometry(&line))) return nullptr;
    if (SUCCEEDED(line->Open(&sink))) {
        HRESULT result = path->Simplify(D2D1_GEOMETRY_SIMPLIFICATION_OPTION_LINES, nullptr, tolerance, sink);
        HRESULT closed = sink->Close();
        release(sink);
        if (SUCCEEDED(result) && SUCCEEDED(closed)) return line;
    }
    release(line);
    return nullptr;
}

int marki_path(void *canvas, const double *commands, int count, int even_odd, int mode, int argb, double width) {
    WinCanvas *k = (WinCanvas *)canvas;
    ID2D1PathGeometry *path = nullptr;
    ID2D1GeometrySink *sink = nullptr;
    if (FAILED(k->d2d->CreatePathGeometry(&path))) return failedCommand(k, mode == MARKI_PATH_CLIP);
    if (FAILED(path->Open(&sink))) {
        release(path);
        return failedCommand(k, mode == MARKI_PATH_CLIP);
    }

    sink->SetFillMode(even_odd ? D2D1_FILL_MODE_ALTERNATE : D2D1_FILL_MODE_WINDING);
    const auto end = mode == MARKI_PATH_STROKE ? D2D1_FIGURE_END_OPEN : D2D1_FIGURE_END_CLOSED;
    bool open = false, segment = false, curve = false, joined = false;
    for (int i = 0; i < count;) {
        int op = (int)commands[i++];
        const double *p = commands + i;
        switch (op) {
            case MARKI_MOVE_TO:
                if (open) sink->EndFigure(end);
                sink->BeginFigure(D2D1::Point2F((float)p[0], (float)p[1]), D2D1_FIGURE_BEGIN_FILLED);
                i += 2;
                open = true;
                segment = curve = false;
                break;
            case MARKI_LINE_TO:
                joined |= curve;
                segment = true;
                sink->AddLine(D2D1::Point2F((float)p[0], (float)p[1]));
                i += 2;
                break;
            case MARKI_CUBIC_TO:
                joined |= segment;
                segment = curve = true;
                sink->AddBezier(D2D1::BezierSegment(D2D1::Point2F((float)p[0], (float)p[1]),
                    D2D1::Point2F((float)p[2], (float)p[3]), D2D1::Point2F((float)p[4], (float)p[5])));
                i += 6;
                break;
            case MARKI_CLOSE_PATH:
                joined |= curve;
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
        ID2D1PathGeometry *line = ok && joined && !k->hardware && brokenCurveJoins() ? linearStroke(k, path) : nullptr;
        if (ok) k->target->DrawGeometry(line ? line : path, ink(k, argb), (float)width, style);
        release(line);
        release(style);
    } else if (ok) k->target->FillGeometry(path, ink(k, argb));
    release(path);
    return ok ? 1 : failedCommand(k, mode == MARKI_PATH_CLIP);
}
