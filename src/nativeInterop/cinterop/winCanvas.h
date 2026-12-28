#pragma once
#include <windows.h>
#include <d2d1.h>
#include <dwrite.h>

// Private ABI of the MarkI drawing functions. No HWND, editor or event lifetime.
struct Saved {
    D2D1_MATRIX_3X2_F transform;
    int clips;
    Saved *previous;
};

// Axis-aligned clips and mask layers must be popped in strict reverse order.
struct Mask {
    ID2D1Layer *layer;
    int depth;
    Mask *previous;
};

struct WinCanvas {
    wchar_t locale[LOCALE_NAME_MAX_LENGTH];
    ID2D1Factory *d2d;
    IDWriteFactory *write;
    ID2D1RenderTarget *target;
    ID2D1SolidColorBrush *brush;
    int clips;
    Saved *top;
    Mask *masks;
};
