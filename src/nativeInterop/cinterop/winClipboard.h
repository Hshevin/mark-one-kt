#pragma once
#include "drawing.h"

// For eager transfer. Before SetClipboardData succeeds the caller owns these HGLOBALs.
// Prefer the registered PNG for lossless exchange. Also publish a conventional DIBV5.
void *marki_win_clip_png(KitImage *image, int limit, int *over) {
    *over = 0;
    Imaging codec = {};
    IStream *stream = nullptr;
    IWICBitmapEncoder *encoder = nullptr;
    IWICBitmapFrameEncode *frame = nullptr;
    IWICBitmap *bitmap = nullptr;
    STATSTG info = {};
    UINT pitch = image->stride * 4;
    HGLOBAL global = nullptr;
    bool ok = codec.open() &&
        SUCCEEDED(codec.factory->CreateBitmapFromMemory(image->width, image->height,
            image->opaque ? GUID_WICPixelFormat32bppBGR : GUID_WICPixelFormat32bppPBGRA,
            pitch, image->height * pitch, (BYTE *)image->pixels, &bitmap)) &&
        SUCCEEDED(CreateStreamOnHGlobal(nullptr, FALSE, &stream)) &&
        SUCCEEDED(codec.factory->CreateEncoder(GUID_ContainerFormatPng, nullptr, &encoder)) &&
        SUCCEEDED(encoder->Initialize(stream, WICBitmapEncoderNoCache)) &&
        SUCCEEDED(encoder->CreateNewFrame(&frame, nullptr)) && SUCCEEDED(frame->Initialize(nullptr)) &&
        SUCCEEDED(frame->WriteSource(bitmap, nullptr)) &&
        SUCCEEDED(frame->Commit()) && SUCCEEDED(encoder->Commit()) &&
        SUCCEEDED(stream->Stat(&info, STATFLAG_NONAME)) && info.cbSize.QuadPart;
    release(frame);
    release(encoder);
    release(bitmap);
    if (stream) {
        HRESULT status = GetHGlobalFromStream(stream, &global);
        ok = ok && SUCCEEDED(status) && global;
        release(stream);
    }
    codec.close();
    if (ok && info.cbSize.QuadPart > (ULONGLONG)limit) *over = 1;
    if (!ok || *over) {
        if (global) GlobalFree(global);
        return nullptr;
    }
    return global;
}

void *marki_win_clip_dib(KitImage *image) {
    DWORD length = image->width * image->height * 4;
    HGLOBAL global = GlobalAlloc(GMEM_MOVEABLE | GMEM_ZEROINIT, sizeof(BITMAPV5HEADER) + length);
    if (!global) return nullptr;
    auto header = (BITMAPV5HEADER *)GlobalLock(global);
    if (!header) { GlobalFree(global); return nullptr; }
    header->bV5Size = sizeof *header;
    header->bV5Width = image->width;
    header->bV5Height = -image->height;
    header->bV5Planes = 1;
    header->bV5BitCount = 32;
    header->bV5Compression = BI_BITFIELDS;
    header->bV5SizeImage = length;
    header->bV5RedMask = 0x00ff0000;
    header->bV5GreenMask = 0x0000ff00;
    header->bV5BlueMask = 0x000000ff;
    header->bV5AlphaMask = 0xff000000;
    header->bV5CSType = LCS_sRGB;
    header->bV5Intent = LCS_GM_IMAGES;
    auto dst = (DWORD *)(header + 1);
    for (int y = 0; y < image->height; ++y) {
        const int *row = image->pixels + y * image->stride;
        for (int x = 0; x < image->width; ++x) {
            DWORD pixel = row[x];
            unsigned a = image->opaque ? 255 : pixel >> 24;
            if (a == 255) *dst++ = pixel | 0xff000000;
            else if (!a) *dst++ = 0;
            else {
                auto straight = [a](unsigned c) { return ((c & 255) * 255 + a / 2) / a; };
                *dst++ = (a << 24) | (straight(pixel >> 16) << 16) | (straight(pixel >> 8) << 8) | straight(pixel);
            }
        }
    }
    GlobalUnlock(global);
    return global;
}

// Untrusted packed DIB, not a BITMAP handle. Never open linked profiles, palette files or
// embedded document streams. The buffer stays locked only for validation and pixel copying.
KitImage *marki_win_read_dib(const void *data, unsigned long long length, int side, int limit, int *over) {
    *over = 0;
    if (!data || length < sizeof(BITMAPINFOHEADER) || side <= 0 || side > 32767 ||
        limit <= 0 || limit > 134217728) return nullptr;
    BITMAPINFOHEADER info;
    memcpy(&info, data, sizeof info);
    const DWORD size = info.biSize;
    if ((size != 40 && size != 52 && size != 56 && size != 108 && size != 124) || size > length ||
        info.biPlanes != 1 || info.biWidth <= 0 || !info.biHeight ||
        (info.biBitCount != 24 && info.biBitCount != 32)) return nullptr;
    const LONGLONG height = info.biHeight > 0 ? info.biHeight : -(LONGLONG)info.biHeight;
    if (info.biWidth > side || height > side || info.biWidth > limit / height) {
        *over = 1;
        return nullptr;
    }
    const BYTE *src = (const BYTE *)data;
    bool alpha = false;
    ULONGLONG offset = size;
    if (info.biCompression == BI_BITFIELDS) {
        if (info.biBitCount != 32 || length < 52) return nullptr;
        DWORD masks[4] = {};
        memcpy(masks, src + 40, size >= 56 ? 16 : 12);
        if (masks[0] != 0x00ff0000 || masks[1] != 0x0000ff00 || masks[2] != 0x000000ff ||
            (masks[3] && masks[3] != 0xff000000)) return nullptr;
        alpha = masks[3] != 0;
        if (size == 40) offset += 12;
    } else if (info.biCompression != BI_RGB) return nullptr;
    offset += (ULONGLONG)info.biClrUsed * 4;
    const int w = info.biWidth, h = (int)height, step = info.biBitCount / 8;
    const unsigned pitch = (w * step + 3) & ~3u;
    if (offset > length || (length - offset) / pitch < (unsigned)h) return nullptr;
    KitImage *image = marki_image_new(w, h, w * 4, 0);
    if (!image) return nullptr;
    for (int y = 0; y < h; ++y) {
        const BYTE *p = src + offset + (info.biHeight > 0 ? h - 1 - y : y) * pitch;
        int *row = image->pixels + y * w;
        for (int x = 0; x < w; ++x, p += step) {
            unsigned a = alpha ? p[3] : 255;
            row[x] = (int)((a << 24) | (((p[2] * a + 127) / 255) << 16) |
                           (((p[1] * a + 127) / 255) << 8) | ((p[0] * a + 127) / 255));
        }
    }
    return image;
}
