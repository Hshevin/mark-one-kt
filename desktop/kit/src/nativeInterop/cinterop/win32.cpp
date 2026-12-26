#define _WIN32_WINNT 0x0A00
#define UNICODE
#define NOMINMAX
#include <windows.h>
#include <windowsx.h>
#include <commdlg.h>
#include <commctrl.h>
#include <imm.h>
#include <d2d1.h>
#include <dwrite.h>
#include <math.h>
#include <wchar.h>
#include "window.h"

template<class T> static void release(T *&ptr) {
    if (ptr) ptr->Release();
    ptr = nullptr;
}

struct Wide {
    wchar_t *text;
    explicit Wide(const char *utf8, bool crlf = false) {
        int n = MultiByteToWideChar(CP_UTF8, 0, utf8, -1, nullptr, 0);
        if (n <= 0) abort();
        text = (wchar_t *)calloc(crlf ? (size_t)n * 2 : n, sizeof(wchar_t));
        if (!text || !MultiByteToWideChar(CP_UTF8, 0, utf8, -1, text, n)) abort();
        if (crlf) {
            int count = 0;
            for (int i = 0; i < n; ++i) if (text[i] == L'\n' && (!i || text[i-1] != L'\r')) ++count;
            for (int i = n - 1; i >= 0 && count; --i) {
                text[i + count] = text[i];
                if (text[i] == L'\n' && (!i || text[i-1] != L'\r')) text[i + --count] = L'\r';
            }
        }
    }
    ~Wide() { free(text); }
};

static char *utf8(const wchar_t *text) {
    int n = WideCharToMultiByte(CP_UTF8, 0, text, -1, nullptr, 0, nullptr, nullptr);
    if (n <= 0) return nullptr;
    char *out = (char *)malloc(n);
    if (!out) return nullptr;
    WideCharToMultiByte(CP_UTF8, 0, text, -1, out, n, nullptr, nullptr);
    char *dest = out;
    for (const char *p = out; *p; ++p) if (*p != '\r' || p[1] != '\n') *dest++ = *p;
    *dest = 0;
    return out;
}
void kit_dispose(char *value) { free(value); }

struct Saved {
    D2D1_MATRIX_3X2_F transform;
    int clips;
    Saved *previous;
};

struct Kit {
    KitEvents events;
    HWND window, editor;
    ATOM kind;
    int minWidth, minHeight, token, clips;
    double scale;
    bool composing, night, ended, retry, captured;
    wchar_t locale[LOCALE_NAME_MAX_LENGTH];
    HFONT font;
    ID2D1Factory *d2d;
    IDWriteFactory *write;
    ID2D1HwndRenderTarget *target;
    ID2D1SolidColorBrush *brush;
    Saved *top;
};

static bool systemDark() {
    DWORD light = 1, size = sizeof(light);
    RegGetValueW(HKEY_CURRENT_USER, L"Software\\Microsoft\\Windows\\CurrentVersion\\Themes\\Personalize",
                 L"AppsUseLightTheme", RRF_RT_REG_DWORD, nullptr, &light, &size);
    return !light;
}

static D2D1_RECT_F rect(double x, double y, double w, double h) {
    return D2D1::RectF((float)x, (float)y, (float)(x+w), (float)(y+h));
}
static ID2D1SolidColorBrush *ink(Kit *k, unsigned argb) {
    k->brush->SetColor(D2D1::ColorF(argb & 0xffffff, (argb >> 24) / 255.f));
    return k->brush;
}
void kit_save(void *canvas) {
    Kit *k = (Kit *)canvas;
    Saved *item = (Saved *)malloc(sizeof(Saved));
    if (!item) abort();
    k->target->GetTransform(&item->transform);
    item->clips = k->clips;
    item->previous = k->top;
    k->top = item;
}
void kit_restore(void *canvas) {
    Kit *k = (Kit *)canvas;
    Saved *item = k->top;
    if (!item) return;
    while (k->clips > item->clips) {
        k->target->PopAxisAlignedClip();
        --k->clips;
    }
    k->target->SetTransform(item->transform);
    k->top = item->previous;
    free(item);
}
void kit_translate(void *canvas, double x, double y) {
    Kit *k = (Kit *)canvas;
    D2D1_MATRIX_3X2_F matrix;
    k->target->GetTransform(&matrix);
    matrix._31 += (float)x;
    matrix._32 += (float)y;
    k->target->SetTransform(matrix);
}
void kit_clip(void *canvas, double x, double y, double w, double h) {
    Kit *k = (Kit *)canvas;
    k->target->PushAxisAlignedClip(rect(x, y, w, h), D2D1_ANTIALIAS_MODE_ALIASED);
    ++k->clips;
}
void kit_fill(void *canvas, double x, double y, double w, double h, int color) {
    Kit *k = (Kit *)canvas;
    k->target->FillRectangle(rect(x, y, w, h), ink(k, color));
}
void kit_circle(void *canvas, double x, double y, double radius, int color) {
    Kit *k = (Kit *)canvas;
    k->target->FillEllipse(D2D1::Ellipse(D2D1::Point2F((float)x,(float)y), (float)radius, (float)radius), ink(k, color));
}
void kit_text(void *canvas, double x, double y, double w, double h, const char *words,
              double size, int color, int strong, int center) {
    Kit *k = (Kit *)canvas;
    IDWriteTextFormat *format = nullptr;
    if (FAILED(k->write->CreateTextFormat(L"Segoe UI", nullptr, strong ? DWRITE_FONT_WEIGHT_BOLD : DWRITE_FONT_WEIGHT_NORMAL,
        DWRITE_FONT_STYLE_NORMAL, DWRITE_FONT_STRETCH_NORMAL, (float)size, k->locale, &format))) return;
    format->SetWordWrapping(DWRITE_WORD_WRAPPING_NO_WRAP);
    format->SetParagraphAlignment(DWRITE_PARAGRAPH_ALIGNMENT_CENTER);
    if (center) format->SetTextAlignment(DWRITE_TEXT_ALIGNMENT_CENTER);
    IDWriteInlineObject *dots = nullptr;
    if (SUCCEEDED(k->write->CreateEllipsisTrimmingSign(format, &dots))) {
        DWRITE_TRIMMING trim = {DWRITE_TRIMMING_GRANULARITY_CHARACTER, 0, 0};
        format->SetTrimming(&trim, dots);
        dots->Release();
    }
    Wide line(words);
    k->target->DrawText(line.text, (UINT32)wcslen(line.text), format, rect(x, y, w, h), ink(k, color), D2D1_DRAW_TEXT_OPTIONS_CLIP);
    format->Release();
}

static void discardTarget(Kit *k) {
    release(k->brush);
    release(k->target);
}

static void failedDraw(Kit *k) {
    discardTarget(k);
    // Recreate a lost surface on the next paint without spinning on a persistent failure.
    if (!k->retry) kit_invalidate(k);
    k->retry = true;
}

static void draw(Kit *k) {
    RECT box;
    GetClientRect(k->window, &box);
    if (box.right <= 0 || box.bottom <= 0 || IsIconic(k->window)) return;
    D2D1_SIZE_U pixels = D2D1::SizeU(box.right, box.bottom);
    if (k->target) {
        D2D1_SIZE_U old = k->target->GetPixelSize();
        if ((old.width != pixels.width || old.height != pixels.height) && FAILED(k->target->Resize(pixels))) discardTarget(k);
    }
    if (!k->target) {
        if (FAILED(k->d2d->CreateHwndRenderTarget(D2D1::RenderTargetProperties(D2D1_RENDER_TARGET_TYPE_SOFTWARE),
            D2D1::HwndRenderTargetProperties(k->window, pixels), &k->target))) return failedDraw(k);
        if (FAILED(k->target->CreateSolidColorBrush(D2D1::ColorF(0u), &k->brush))) return failedDraw(k);
    }
    k->target->SetDpi((float)(96 * k->scale), (float)(96 * k->scale));
    k->target->BeginDraw();
    k->target->SetTransform(D2D1::Matrix3x2F::Identity());
    k->events.paint(k->events.owner, k, box.right / k->scale, box.bottom / k->scale, k->scale, systemDark());
    while (k->top) kit_restore(k);
    if (FAILED(k->target->EndDraw())) return failedDraw(k);
    k->retry = false;
}

static char *contents(HWND editor) {
    int n = GetWindowTextLengthW(editor) + 1;
    wchar_t *text = (wchar_t *)calloc(n, sizeof(wchar_t));
    if (!text) return nullptr;
    GetWindowTextW(editor, text, n);
    char *result = utf8(text);
    free(text);
    return result;
}
static void changed(Kit *k) {
    if (!k->editor || k->composing) return;
    char *text = contents(k->editor);
    if (text) k->events.change(k->events.owner, k->token, text);
    free(text);
}
static LRESULT CALLBACK editMessage(HWND window, UINT message, WPARAM wp, LPARAM lp, UINT_PTR id, DWORD_PTR ref) {
    Kit *k = (Kit *)ref;
    if (message == WM_IME_STARTCOMPOSITION) k->composing = true;
    if (message == WM_NCDESTROY) RemoveWindowSubclass(window, editMessage, id);
    LRESULT result = DefSubclassProc(window, message, wp, lp);
    if (message == WM_IME_ENDCOMPOSITION && k->editor == window) { k->composing = false; changed(k); }
    return result;
}

static void font(Kit *k) {
    HFONT old = k->font;
    k->font = CreateFontW(-(int)round(14 * k->scale), 0, 0, 0, FW_NORMAL, 0, 0, 0, DEFAULT_CHARSET,
                          0, 0, CLEARTYPE_QUALITY, 0, L"Segoe UI");
    SendMessageW(k->editor, WM_SETFONT, (WPARAM)k->font, TRUE);
    if (old) DeleteObject(old);
}
int kit_edit(void *window, int token, const char *label, const char *value, int multiline) {
    Kit *k = (Kit *)window;
    k->token = token;
    Wide text(value, true);
    DWORD style = WS_CHILD | (multiline ? ES_MULTILINE | ES_AUTOVSCROLL | ES_WANTRETURN | WS_VSCROLL : ES_AUTOHSCROLL);
    k->editor = CreateWindowExW(0, L"EDIT", text.text, style, 0, 0, 1, 1, k->window, nullptr, GetModuleHandleW(nullptr), nullptr);
    if (!k->editor) return 0;
    if (!SetWindowSubclass(k->editor, editMessage, 1, (DWORD_PTR)k)) {
        DestroyWindow(k->editor);
        k->editor = nullptr;
        return 0;
    }
    SendMessageW(k->editor, EM_SETLIMITTEXT, 0, 0);
    Wide cue(label);
    SendMessageW(k->editor, EM_SETCUEBANNER, TRUE, (LPARAM)cue.text);
    font(k);
    return 1;
}
void kit_place(void *window, double x, double y, double w, double h, int dark) {
    Kit *k = (Kit *)window;
    if (!k->editor) return;
    k->night = dark != 0;
    double d = k->scale;
    MoveWindow(k->editor, (int)round(x*d), (int)round(y*d), (int)round(w*d), (int)round(h*d), TRUE);
    if (!IsWindowVisible(k->editor)) {
        ShowWindow(k->editor, SW_SHOWNA);
        SetFocus(k->editor);
        SendMessageW(k->editor, EM_SETSEL, INT_MAX, INT_MAX);
    }
    InvalidateRect(k->editor, nullptr, TRUE);
}
char *kit_end_edit(void *window) {
    Kit *k = (Kit *)window;
    HWND editor = k->editor;
    if (!editor) return nullptr;
    if (k->composing) {
        HIMC ctx = ImmGetContext(editor);
        if (ctx) {
            ImmNotifyIME(ctx, NI_COMPOSITIONSTR, CPS_COMPLETE, 0);
            ImmReleaseContext(editor, ctx);
        }
    }
    k->editor = nullptr;
    if (GetFocus() == editor) SetFocus(k->window);
    char *value = contents(editor);
    DestroyWindow(editor);
    if (k->font) { DeleteObject(k->font); k->font = nullptr; }
    k->composing = false;
    return value;
}

static bool key(Kit *k, HWND receiver, int vk) {
    bool ctrl = GetKeyState(VK_CONTROL) < 0;
    bool alt = GetKeyState(VK_MENU) < 0;
    if (k->composing || (ctrl && alt)) return false;
    bool shift = GetKeyState(VK_SHIFT) < 0;
    if (ctrl && (vk == 'W' || vk == 'Q')) {
        PostMessageW(k->window, WM_CLOSE, vk == 'Q' ? KIT_QUIT : KIT_CLOSE, 0);
        return true;
    }
    if (receiver == k->editor && ctrl && vk == 'A') {
        SendMessageW(receiver, EM_SETSEL, 0, -1);
        return true;
    }
    const char *name;
    char ascii[2] = {};
    switch (vk) {
        case VK_RETURN: name = "enter"; break;
        case VK_ESCAPE: name = "escape"; break;
        case VK_TAB: name = "tab"; break;
        case VK_LEFT: name = "left"; break;
        case VK_RIGHT: name = "right"; break;
        case VK_UP: name = "up"; break;
        case VK_DOWN: name = "down"; break;
        case VK_HOME: name = "home"; break;
        case VK_END: name = "end"; break;
        case VK_PRIOR: name = "pageUp"; break;
        case VK_NEXT: name = "pageDown"; break;
        case VK_SPACE: name = " "; break;
        default:
            if (vk >= 'A' && vk <= 'Z') ascii[0] = (char)(vk + ('a' - 'A'));
            else if (vk >= '0' && vk <= '9') ascii[0] = (char)vk;
            else return false;
            name = ascii;
    }
    return k->events.key(k->events.owner, name, (ctrl ? KIT_CTRL : 0) | (shift ? KIT_SHIFT : 0) | (alt ? KIT_ALT : 0));
}

static LRESULT CALLBACK message(HWND window, UINT msg, WPARAM wp, LPARAM lp) {
    Kit *k = (Kit *)GetWindowLongPtrW(window, GWLP_USERDATA);
    if (msg == WM_NCCREATE) {
        k = (Kit *)((CREATESTRUCTW *)lp)->lpCreateParams;
        k->window = window;
        SetWindowLongPtrW(window, GWLP_USERDATA, (LONG_PTR)k);
    }
    if (!k) return DefWindowProcW(window, msg, wp, lp);
    KitEvents &events = k->events;
    switch (msg) {
        case WM_PAINT: {
            PAINTSTRUCT ps;
            BeginPaint(window, &ps);
            draw(k);
            EndPaint(window, &ps);
            return 0;
        }
        case WM_ERASEBKGND: return 1;
        case WM_GETMINMAXINFO: {
            auto area = (MINMAXINFO *)lp;
            RECT box = {0, 0, (LONG)ceil(k->minWidth * k->scale), (LONG)ceil(k->minHeight * k->scale)};
            AdjustWindowRect(&box, WS_OVERLAPPEDWINDOW, FALSE);
            area->ptMinTrackSize = {box.right - box.left, box.bottom - box.top};
            return 0;
        }
        case WM_SIZE: case WM_SETTINGCHANGE: case WM_THEMECHANGED:
            if (msg == WM_SIZE && wp == SIZE_MINIMIZED) events.pointer(events.owner, KIT_CANCEL, 0, 0);
            kit_invalidate(k);
            return 0;
        case WM_DPICHANGED: {
            k->scale = LOWORD(wp) / 96.;
            auto next = (RECT *)lp;
            SetWindowPos(window, nullptr, next->left, next->top, next->right - next->left,
                         next->bottom - next->top, SWP_NOZORDER | SWP_NOACTIVATE);
            if (k->editor) font(k);
            kit_invalidate(k);
            return 0;
        }
        case WM_COMMAND:
            if ((HWND)lp == k->editor && HIWORD(wp) == EN_CHANGE) changed(k);
            break;
        case WM_CTLCOLOREDIT:
            if ((HWND)lp == k->editor) {
                SetBkColor((HDC)wp, k->night ? 0 : 0xffffff);
                SetTextColor((HDC)wp, k->night ? 0xffffff : 0);
                return (LRESULT)GetStockObject(k->night ? BLACK_BRUSH : WHITE_BRUSH);
            }
            break;
        case WM_LBUTTONDOWN:
            SetCapture(window);
            k->captured = true;
            events.pointer(events.owner, KIT_PRESS, GET_X_LPARAM(lp) / k->scale, GET_Y_LPARAM(lp) / k->scale);
            return 0;
        case WM_MOUSEMOVE: {
            TRACKMOUSEEVENT tracking = {sizeof(TRACKMOUSEEVENT), TME_LEAVE, window, 0};
            TrackMouseEvent(&tracking);
            events.pointer(events.owner, KIT_MOVE, GET_X_LPARAM(lp) / k->scale, GET_Y_LPARAM(lp) / k->scale);
            return 0;
        }
        case WM_MOUSELEAVE:
            if (GetCapture() != window) events.pointer(events.owner, KIT_MOVE, -1, -1);
            return 0;
        case WM_LBUTTONUP:
            // ReleaseCapture synchronously sends WM_CAPTURECHANGED. End our grab before opening a modal panel.
            k->captured = false;
            if (GetCapture() == window) ReleaseCapture();
            events.pointer(events.owner, KIT_RELEASE, GET_X_LPARAM(lp) / k->scale, GET_Y_LPARAM(lp) / k->scale);
            return 0;
        case WM_CAPTURECHANGED:
            if (!k->captured) break;
            k->captured = false;
            events.pointer(events.owner, KIT_CANCEL, 0, 0);
            break;
        case WM_CANCELMODE:
            k->captured = false;
            events.pointer(events.owner, KIT_CANCEL, 0, 0);
            break;
        case WM_ACTIVATE:
            if (LOWORD(wp) == WA_INACTIVE) events.pointer(events.owner, KIT_CANCEL, 0, 0);
            else if (k->editor) SetFocus(k->editor);
            break;
        case WM_MOUSEWHEEL: case WM_MOUSEHWHEEL: {
            POINT p = {GET_X_LPARAM(lp), GET_Y_LPARAM(lp)};
            ScreenToClient(window, &p);
            double by = GET_WHEEL_DELTA_WPARAM(wp) / (double)WHEEL_DELTA;
            events.wheel(events.owner, p.x/k->scale, p.y/k->scale, msg == WM_MOUSEHWHEEL ? by : 0,
                         msg == WM_MOUSEWHEEL ? -by : 0, 1);
            return 0;
        }
        case WM_CLOSE:
            if (events.allow(events.owner, wp == KIT_QUIT ? KIT_QUIT : KIT_CLOSE)) DestroyWindow(window);
            return 0;
        case WM_QUERYENDSESSION: return events.allow(events.owner, KIT_SESSION_END);
        case WM_ENDSESSION: if (wp) DestroyWindow(window); return 0;
        case WM_DESTROY: k->ended = true; return 0;
        case WM_NCDESTROY:
            SetWindowLongPtrW(window, GWLP_USERDATA, 0);
            k->window = nullptr;
            break;
    }
    return DefWindowProcW(window, msg, wp, lp);
}

void *kit_create(const KitEvents *events, const char *id, const char *title, int width, int height, int min_w, int min_h) {
    HMODULE user = GetModuleHandleW(L"user32");
    auto setDpi = (BOOL (WINAPI *)(HANDLE))GetProcAddress(user, "SetProcessDpiAwarenessContext");
    if (setDpi) setDpi((HANDLE)-4);
    auto systemDpi = (UINT (WINAPI *)())GetProcAddress(user, "GetDpiForSystem");
    Wide name(id);
    Wide caption(title);
    Kit *k = (Kit *)calloc(1, sizeof(Kit));
    if (!k) return nullptr;
    k->events = *events;
    if (!GetUserDefaultLocaleName(k->locale, LOCALE_NAME_MAX_LENGTH)) wcscpy(k->locale, L"en-US");
    k->scale = systemDpi ? systemDpi() / 96. : 1.;
    k->minWidth = min_w;
    k->minHeight = min_h;
    WNDCLASSW cls = {};
    cls.style = CS_HREDRAW | CS_VREDRAW;
    cls.hInstance = GetModuleHandleW(nullptr);
    cls.hCursor = LoadCursorW(nullptr, IDC_ARROW);
    cls.lpfnWndProc = message;
    cls.lpszClassName = name.text;
    k->kind = RegisterClassW(&cls);
    RECT frame = {0, 0, (LONG)round(width * k->scale), (LONG)round(height * k->scale)};
    AdjustWindowRect(&frame, WS_OVERLAPPEDWINDOW, FALSE);
    if (!k->kind || FAILED(D2D1CreateFactory(D2D1_FACTORY_TYPE_SINGLE_THREADED, &k->d2d)) ||
        FAILED(DWriteCreateFactory(DWRITE_FACTORY_TYPE_SHARED, __uuidof(IDWriteFactory), (IUnknown **)&k->write)) ||
        !CreateWindowExW(0, name.text, caption.text, WS_OVERLAPPEDWINDOW | WS_CLIPCHILDREN, CW_USEDEFAULT, CW_USEDEFAULT,
            frame.right - frame.left, frame.bottom - frame.top, nullptr, nullptr, cls.hInstance, k)) {
        kit_destroy(k);
        return nullptr;
    }
    return k;
}

void kit_run(void *window) {
    Kit *k = (Kit *)window;
    ShowWindow(k->window, SW_SHOW);
    UpdateWindow(k->window);
    MSG m;
    while (!k->ended && GetMessageW(&m, nullptr, 0, 0) > 0) {
        if ((m.message == WM_KEYDOWN || m.message == WM_SYSKEYDOWN) && key(k, m.hwnd, (int)m.wParam)) continue;
        TranslateMessage(&m);
        DispatchMessageW(&m);
    }
}
void kit_destroy(void *window) {
    Kit *k = (Kit *)window;
    if (k->window) DestroyWindow(k->window);
    if (k->kind) UnregisterClassW(MAKEINTATOM(k->kind), GetModuleHandleW(nullptr));
    if (k->font) DeleteObject(k->font);
    discardTarget(k);
    release(k->d2d);
    release(k->write);
    free(k);
}
void kit_invalidate(void *window) {
    Kit *k = (Kit *)window;
    if (k->window) InvalidateRect(k->window, nullptr, FALSE);
}
void kit_close(void *window) {
    Kit *k = (Kit *)window;
    if (k->window) PostMessageW(k->window, WM_CLOSE, KIT_CLOSE, 0);
}
int kit_copy(void *window, const char *value) {
    Kit *k = (Kit *)window;
    Wide text(value, true);
    size_t n = sizeof(wchar_t) * (1 + wcslen(text.text));
    HGLOBAL transfer = GlobalAlloc(GMEM_MOVEABLE, n);
    if (!transfer) return 0;
    void *data = GlobalLock(transfer);
    if (!data) { GlobalFree(transfer); return 0; }
    memcpy(data, text.text, n);
    GlobalUnlock(transfer);
    BOOL ok = FALSE;
    if (OpenClipboard(k->window)) {
        ok = EmptyClipboard() && SetClipboardData(CF_UNICODETEXT, transfer);
        CloseClipboard();
    }
    if (!ok) GlobalFree(transfer);
    return ok;
}
char *kit_paste(void *window) {
    Kit *k = (Kit *)window;
    if (!OpenClipboard(k->window)) return nullptr;
    HANDLE data = GetClipboardData(CF_UNICODETEXT);
    auto text = data ? (const wchar_t *)GlobalLock(data) : nullptr;
    char *result = nullptr;
    if (text) {
        const size_t limit = GlobalSize(data) / sizeof(wchar_t);
        if (wcsnlen(text, limit) < limit) result = utf8(text);
        GlobalUnlock(data);
    }
    CloseClipboard();
    return result;
}
char *kit_choose(void *window, const char *title) {
    Kit *k = (Kit *)window;
    Wide caption(title);
    wchar_t path[32768] = {};
    OPENFILENAMEW info = {};
    info.lStructSize = sizeof(info);
    info.hwndOwner = k->window;
    info.lpstrTitle = caption.text;
    info.lpstrFile = path;
    info.nMaxFile = 32768;
    info.Flags = OFN_FILEMUSTEXIST | OFN_NOCHANGEDIR | OFN_PATHMUSTEXIST;
    return GetOpenFileNameW(&info) ? utf8(path) : nullptr;
}
int kit_confirm(void *window, const char *message, const char *accept, const char *cancel) {
    Kit *k = (Kit *)window;
    Wide text(message), yes(accept), no(cancel);
    TASKDIALOG_BUTTON buttons[] = {{IDCANCEL, no.text}, {IDOK, yes.text}};
    TASKDIALOGCONFIG dialog = {};
    dialog.cbSize = sizeof(dialog);
    dialog.hwndParent = k->window;
    dialog.pszContent = text.text;
    dialog.dwFlags = TDF_ALLOW_DIALOG_CANCELLATION;
    dialog.pButtons = buttons;
    dialog.cButtons = 2;
    dialog.nDefaultButton = IDCANCEL;
    int answer = IDCANCEL;
    auto show = (HRESULT (WINAPI *)(const TASKDIALOGCONFIG *, int *, int *, BOOL *))
        GetProcAddress(GetModuleHandleW(L"comctl32"), "TaskDialogIndirect");
    if (show && SUCCEEDED(show(&dialog, &answer, nullptr, nullptr))) return answer == IDOK;
    return MessageBoxW(k->window, text.text, nullptr, MB_OKCANCEL | MB_DEFBUTTON2) == IDOK;
}
