#pragma once

void marki_invalidate_area(void *window, double x, double y, double width, double height) {
    Kit *k = (Kit *)window;
    if (!k->window) return;
    RECT client;
    if (!GetClientRect(k->window, &client)) return marki_invalidate(window);
    const double l = fmax(0., floor(x * k->scale)), t = fmax(0., floor(y * k->scale));
    const double r = fmin(client.right, ceil((x + width) * k->scale));
    const double b = fmin(client.bottom, ceil((y + height) * k->scale));
    if (!(l < r && t < b)) return marki_invalidate(window);
    RECT area = {(LONG)l, (LONG)t, (LONG)r, (LONG)b};
    InvalidateRect(k->window, &area, FALSE);
}

// Borrow BeginPaint's update rectangle only inside the window paint callback. Preserve the
// previous scope when another window paints in a nested loop. Borrowed/offscreen targets never
// imply retention, even if their dimensions happen to match a window's.
struct WinDamageScope;
static thread_local WinDamageScope *currentDamage;
struct WinDamageScope {
    WinDamageScope *previous;
    WinCanvas *canvas;
    RECT area;
    double scale;
    WinDamageScope(WinCanvas *target, const RECT &update, double density, bool retained)
        : previous(currentDamage), canvas(retained ? target : nullptr), area(update), scale(density) {
        currentDamage = this;
    }
    ~WinDamageScope() { currentDamage = previous; }
};

int marki_paint_area(void *canvas, double *xywh) {
    const auto *scope = currentDamage;
    if (!scope || scope->canvas != canvas || IsRectEmpty(&scope->area)) return 0;
    const RECT &r = scope->area;
    xywh[0] = r.left / scope->scale;
    xywh[1] = r.top / scope->scale;
    xywh[2] = (r.right - r.left) / scope->scale;
    xywh[3] = (r.bottom - r.top) / scope->scale;
    return 1;
}
