#pragma once

// A job owns a single worker for all spooling. Events hand over at most one borrowed
// bitmap at a time. No Kotlin or window callbacks ever run on the spooler thread.
struct PrintTransfer {
    HDC dc;
    DOCINFOW doc;
    int width, height, page;
    RECT bounds;
    const wchar_t *file;
    KitImage *image;
    HANDLE ready, done;
    enum Action { Start, Page, Finish, Stop } action;
    LONG cancelled;
    bool ok;
    DWORD error;
    bool stopped() { return InterlockedCompareExchange(&cancelled, 0, 0) != 0; }
    void cancel() { InterlockedExchange(&cancelled, 1); }
};

static thread_local PrintTransfer *currentSpool;
static BOOL CALLBACK keepPrinting(HDC, int) { return currentSpool && !currentSpool->stopped(); }

static bool transferPixels(PrintTransfer &out, HDC dc) {
    KitImage *image = out.image;
    BITMAPINFO info = {};
    info.bmiHeader.biSize = sizeof(BITMAPINFOHEADER);
    info.bmiHeader.biWidth = image->width;
    info.bmiHeader.biHeight = -image->height;
    info.bmiHeader.biPlanes = 1;
    info.bmiHeader.biBitCount = 32;
    info.bmiHeader.biCompression = BI_RGB;
    SetStretchBltMode(dc, HALFTONE);
    SetBrushOrgEx(dc, 0, 0, nullptr);
    return StretchDIBits(dc, 0, 0, out.width, out.height, 0, 0, image->width, image->height,
                         image->pixels, &info, DIB_RGB_COLORS, SRCCOPY) > 0;
}

// Verification uses only a file DC. Never resolve or open a printer on this path.
static bool saveMetafile(PrintTransfer &out) {
    wchar_t name[32768];
    if (swprintf(name, 32768, L"%ls-%d.emf", out.file, out.page) < 0) return false;
    HDC dc = CreateEnhMetaFileW(nullptr, name, &out.bounds, nullptr);
    if (!dc) return false;
    bool ok = transferPixels(out, dc);
    HENHMETAFILE file = CloseEnhMetaFile(dc);
    if (file) DeleteEnhMetaFile(file);
    return ok && file;
}

static DWORD WINAPI runSpool(void *data) {
    auto &out = *(PrintTransfer *)data;
    currentSpool = &out;
    bool begun = false;
    while (WaitForSingleObject(out.ready, INFINITE) == WAIT_OBJECT_0) {
        if (out.action == PrintTransfer::Stop) break;
        SetLastError(ERROR_SUCCESS);
        if (out.stopped()) out.ok = false;
        else if (out.file) out.ok = out.action != PrintTransfer::Page || saveMetafile(out);
        else if (out.action == PrintTransfer::Start) {
            SetAbortProc(out.dc, keepPrinting);
            out.ok = begun = StartDocW(out.dc, &out.doc) > 0;
        } else if (out.action == PrintTransfer::Page) {
            out.ok = StartPage(out.dc) > 0 && !out.stopped() && transferPixels(out, out.dc) &&
                     !out.stopped() && EndPage(out.dc) > 0;
        } else {
            out.ok = EndDoc(out.dc) > 0;
            if (out.ok) begun = false;
        }
        out.error = GetLastError();
        SetEvent(out.done);
    }
    if (begun) AbortDoc(out.dc);
    currentSpool = nullptr;
    return 0;
}

struct PrintTarget {
    PrintTransfer out;
    HWND parent, panel, label;
    void *owner;
    int (*active)(void *);
    const wchar_t *status;
    bool quit;
    int exitCode;

    static LRESULT CALLBACK message(HWND hwnd, UINT msg, WPARAM wp, LPARAM lp, UINT_PTR, DWORD_PTR data) {
        auto job = (PrintTarget *)data;
        if (msg == WM_CLOSE || (msg == WM_COMMAND && LOWORD(wp) == IDCANCEL)) {
            job->out.cancel();
            EnableWindow(GetDlgItem(hwnd, IDCANCEL), FALSE);
            return 0;
        }
        if (msg == WM_NCDESTROY) {
            job->panel = job->label = nullptr;
            job->out.cancel();
        }
        return DefSubclassProc(hwnd, msg, wp, lp);
    }

    bool open(const wchar_t *title, const wchar_t *cancel) {
        if (!parent) return true; // headless, file-only verification
        if (!IsWindow(parent) || !active(owner)) return false;
        HINSTANCE app = GetModuleHandleW(nullptr);
        RECT r;
        GetWindowRect(parent, &r);
        auto dpi = (UINT (WINAPI *)(HWND))(void *)GetProcAddress(GetModuleHandleW(L"user32"), "GetDpiForWindow");
        const int unit = dpi ? dpi(parent) : 96;
        const int width = MulDiv(352, unit, 96), height = MulDiv(152, unit, 96);
        panel = CreateWindowExW(WS_EX_DLGMODALFRAME, L"#32770", title, WS_POPUP | WS_CAPTION | WS_SYSMENU,
            (r.left + r.right - width) / 2, (r.top + r.bottom - height) / 2, width, height, parent, nullptr, app, nullptr);
        if (!panel || !SetWindowSubclass(panel, message, 1, (DWORD_PTR)this)) return false;
        GetClientRect(panel, &r);
        label = CreateWindowExW(0, L"STATIC", status, WS_CHILD | WS_VISIBLE | SS_CENTER | SS_NOPREFIX,
            0, r.bottom / 7, r.right, r.bottom / 3, panel, (HMENU)100, app, nullptr);
        HWND button = CreateWindowExW(0, L"BUTTON", cancel, WS_CHILD | WS_VISIBLE | WS_TABSTOP | BS_PUSHBUTTON,
            r.right / 3, r.bottom / 2, r.right / 3, r.bottom / 3, panel, (HMENU)IDCANCEL, app, nullptr);
        if (!button || !label) return false;
        WPARAM font = (WPARAM)GetStockObject(DEFAULT_GUI_FONT);
        SendMessageW(label, WM_SETFONT, font, FALSE);
        SendMessageW(button, WM_SETFONT, font, FALSE);
        ShowWindow(panel, SW_SHOW);
        SetFocus(button);
        return true;
    }

    bool pump() {
        MSG msg;
        for (int i = 0; i < 64 && PeekMessageW(&msg, nullptr, 0, 0, PM_REMOVE); ++i) {
            if (msg.message == WM_QUIT) {
                quit = true;
                exitCode = (int)msg.wParam;
                out.cancel();
                break;
            }
            if (panel && (msg.hwnd == panel || IsChild(panel, msg.hwnd)) && IsDialogMessageW(panel, &msg)) continue;
            TranslateMessage(&msg);
            DispatchMessageW(&msg);
        }
        if (!active(owner) || (parent && !IsWindow(parent))) out.cancel();
        return !out.stopped();
    }

    // Do not release a borrowed image or a DC until the worker has acknowledged it,
    // including when cancellation or window destruction arrives inside a driver call.
    void wait(HANDLE handle) {
        while (MsgWaitForMultipleObjectsEx(1, &handle, INFINITE, QS_ALLINPUT, MWMO_INPUTAVAILABLE) != WAIT_OBJECT_0)
            pump();
    }

    bool submit(PrintTransfer::Action action) {
        if (!pump()) return false;
        out.action = action;
        SetEvent(out.ready);
        wait(out.done);
        if (!out.ok && out.error == ERROR_CANCELLED) out.cancel();
        return out.ok && !out.stopped();
    }

    int run(KitPrintPage draw, int first, int last) {
        out.ready = CreateEventW(nullptr, FALSE, FALSE, nullptr);
        out.done = CreateEventW(nullptr, FALSE, FALSE, nullptr);
        HANDLE thread = out.ready && out.done ? CreateThread(nullptr, 0, runSpool, &out, 0, nullptr) : nullptr;
        if (!thread) out.error = GetLastError();
        bool ok = thread && submit(PrintTransfer::Start);
        for (int page = first; ok; ++page) {
            if (label) {
                wchar_t text[256];
                swprintf(text, 256, L"%.220ls  %d / %d", status, page - first + 1, last - first + 1);
                SetWindowTextW(label, text);
                UpdateWindow(label);
            }
            out.page = page;
            ok = pump() && draw(owner, this, page);
            if (page == last) break;
        }
        if (ok) ok = submit(PrintTransfer::Finish);
        if (thread) {
            out.action = PrintTransfer::Stop;
            SetEvent(out.ready);
            wait(thread);
            CloseHandle(thread);
        }
        if (out.ready) CloseHandle(out.ready);
        if (out.done) CloseHandle(out.done);
        if (quit) PostQuitMessage(exitCode);
        SetLastError(out.error);
        return out.stopped() ? 0 : ok ? 1 : -1;
    }
};

int marki_win_print_continue(void *context) {
    return ((PrintTarget *)context)->pump();
}

int marki_win_print_bitmap(void *context, KitImage *image) {
    auto &target = *(PrintTarget *)context;
    if (!image || image->stride != image->width) return -1;
    target.out.image = image;
    bool ok = target.submit(PrintTransfer::Page);
    target.out.image = nullptr;
    return target.out.stopped() ? 0 : ok ? 1 : -1;
}

static void suggestPaper(PRINTDLGW &dialog, int paper, int landscape) {
    if (paper < 0 && landscape < 0) return;
    // Modify only the private DEVMODE returned for this dialog.
    dialog.Flags = PD_RETURNDEFAULT;
    if (!PrintDlgW(&dialog) || !dialog.hDevMode) return;
    auto mode = (DEVMODEW *)GlobalLock(dialog.hDevMode);
    if (!mode) return;
    const short sizes[] = {DMPAPER_A4, DMPAPER_LETTER, DMPAPER_LEGAL, DMPAPER_A3};
    if (paper >= 0 && paper < 4) {
        mode->dmFields &= ~(DM_PAPERLENGTH | DM_PAPERWIDTH | DM_FORMNAME);
        mode->dmFields |= DM_PAPERSIZE;
        mode->dmPaperSize = sizes[paper];
    }
    if (landscape >= 0) {
        mode->dmFields |= DM_ORIENTATION;
        mode->dmOrientation = landscape ? DMORIENT_LANDSCAPE : DMORIENT_PORTRAIT;
    }
    GlobalUnlock(dialog.hDevMode);
}

static int printPages(PrintTarget &job, PRINTDLGW &dialog, KitPaginate paginate, KitPrintPage draw,
                      int paper, int landscape) {
    auto &out = job.out;
    int pages;
    if (out.file) {
        const int sheets[][2] = {{21000,29700}, {21590,27940}, {21590,35560}, {29700,42000}};
        if (paper < 0 || paper > 3) paper = 0;
        int w = sheets[paper][landscape == 1], h = sheets[paper][landscape != 1];
        const double points = 72.0 / 2540;
        out.bounds = {0, 0, w, h};
        out.width = (int)((w * points - 36) * 2);
        out.height = (int)((h * points - 36) * 2);
        pages = paginate(job.owner, w * points, h * points, 18, 18, w * points - 36, h * points - 36);
    } else {
        HDC dc = dialog.hDC;
        const int dx = GetDeviceCaps(dc, LOGPIXELSX), dy = GetDeviceCaps(dc, LOGPIXELSY);
        if (dx <= 0 || dy <= 0) return -1;
        out.dc = dc;
        out.width = GetDeviceCaps(dc, HORZRES);
        out.height = GetDeviceCaps(dc, VERTRES);
        const double sx = 72.0 / dx, sy = 72.0 / dy;
        pages = paginate(job.owner, GetDeviceCaps(dc, PHYSICALWIDTH) * sx, GetDeviceCaps(dc, PHYSICALHEIGHT) * sy,
            GetDeviceCaps(dc, PHYSICALOFFSETX) * sx, GetDeviceCaps(dc, PHYSICALOFFSETY) * sy,
            out.width * sx, out.height * sy);
    }
    if (pages <= 0) return -1;
    int first = 1, last = pages;
    if (dialog.Flags & PD_PAGENUMS) {
        first = dialog.nFromPage;
        if (dialog.nToPage < last) last = dialog.nToPage;
    }
    if (first < 1 || first > last) { SetLastError(ERROR_INVALID_PARAMETER); return -1; }
    return job.run(draw, first, last);
}

int marki_print(void *window, void *owner, const char *title, int paper, int landscape, KitPaginate paginate,
                KitPrintPage draw, int (*active)(void *), const char *progress, const char *cancel,
                const char *output, char **error) {
    // Nested message dispatch must not start another job on this UI thread.
    static thread_local bool printing;
    if (printing || (!output && !IsWindow((HWND)window))) return -1;
    printing = true;
    PRINTDLGW dialog = {};
    dialog.lStructSize = sizeof(dialog);
    dialog.hwndOwner = (HWND)window;
    if (!output) {
        suggestPaper(dialog, paper, landscape);
        dialog.Flags = PD_RETURNDC | PD_NOSELECTION | PD_USEDEVMODECOPIESANDCOLLATE;
        dialog.nMinPage = dialog.nFromPage = 1;
        dialog.nMaxPage = dialog.nToPage = 65535;
        dialog.nCopies = 1;
    }
    int status;
    DWORD code;
    if (!output && !PrintDlgW(&dialog)) {
        code = CommDlgExtendedError();
        status = code ? -1 : 0;
    } else {
        Wide name(title), path(output ? output : ""), label(progress), button(cancel);
        PrintTarget job = {};
        job.parent = dialog.hwndOwner;
        job.owner = owner;
        job.active = active;
        job.status = label.text;
        job.out.doc.cbSize = sizeof(DOCINFOW);
        job.out.doc.lpszDocName = name.text;
        if (dialog.Flags & PD_PRINTTOFILE) job.out.doc.lpszOutput = L"FILE:";
        job.out.file = output ? path.text : nullptr;
        status = (output || dialog.hDC) && job.open(name.text, button.text)
            ? printPages(job, dialog, paginate, draw, paper, landscape) : -1;
        code = GetLastError();
        if (job.panel) DestroyWindow(job.panel);
    }
    if (status < 0) {
        wchar_t message[96];
        swprintf(message, 96, L"Windows printing failed (0x%08lx)", (unsigned long)code);
        *error = utf8(message);
    }
    if (dialog.hDC) DeleteDC(dialog.hDC);
    if (dialog.hDevMode) GlobalFree(dialog.hDevMode);
    if (dialog.hDevNames) GlobalFree(dialog.hDevNames);
    printing = false;
    return status;
}
