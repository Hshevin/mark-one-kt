#pragma once

struct PrintTarget {
    HDC dc;
    int width, height;
};

int marki_win_print_bitmap(void *context, KitImage *image) {
    auto out = (PrintTarget *)context;
    if (!image || image->stride != image->width) return 0;
    BITMAPINFO info = {};
    info.bmiHeader.biSize = sizeof(BITMAPINFOHEADER);
    info.bmiHeader.biWidth = image->width;
    info.bmiHeader.biHeight = -image->height;
    info.bmiHeader.biPlanes = 1;
    info.bmiHeader.biBitCount = 32;
    info.bmiHeader.biCompression = BI_RGB;
    SetStretchBltMode(out->dc, HALFTONE);
    SetBrushOrgEx(out->dc, 0, 0, nullptr);
    int lines = StretchDIBits(out->dc, 0, 0, out->width, out->height, 0, 0, image->width, image->height,
                              image->pixels, &info, DIB_RGB_COLORS, SRCCOPY);
    return lines > 0;
}

// File-only verification uses an enhanced metafile DC. It cannot resolve a default printer
// or reach StartDoc. The page renderer and bitmap transfer are shared with a real printer DC.
static int printMetafiles(void *owner, KitPaginate paginate, KitPrintPage draw, const char *output,
                          int paper, int landscape) {
    const int sheets[][2] = {{21000,29700}, {21590,27940}, {21590,35560}, {29700,42000}};
    if (paper < 0 || paper > 3) paper = 0;
    int w = sheets[paper][landscape == 1], h = sheets[paper][landscape != 1];
    const double points = 72.0 / 2540;
    int pages = paginate(owner, w * points, h * points, 18, 18, w * points - 36, h * points - 36);
    if (pages <= 0) return -1;
    Wide path(output);
    RECT bounds = {0, 0, w, h};
    for (int index = 0; index < pages; ++index) {
        wchar_t name[32768];
        if (swprintf(name, 32768, L"%ls-%d.emf", path.text, index + 1) < 0) return -1;
        HDC dc = CreateEnhMetaFileW(nullptr, name, &bounds, nullptr);
        if (!dc) return -1;
        PrintTarget target = {dc, (int)((w * points - 36) * 2), (int)((h * points - 36) * 2)};
        int ok = draw(owner, &target, index + 1);
        HENHMETAFILE file = CloseEnhMetaFile(dc);
        if (file) DeleteEnhMetaFile(file);
        if (!file || !ok) return -1;
    }
    return 1;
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

static int spoolPages(PRINTDLGW &dialog, const char *title, void *owner, KitPaginate paginate, KitPrintPage draw) {
    HDC dc = dialog.hDC;
    const int dx = GetDeviceCaps(dc, LOGPIXELSX), dy = GetDeviceCaps(dc, LOGPIXELSY);
    if (dx <= 0 || dy <= 0) return -1;
    PrintTarget target = {dc, GetDeviceCaps(dc, HORZRES), GetDeviceCaps(dc, VERTRES)};
    const double sx = 72.0 / dx, sy = 72.0 / dy;
    const int pages = paginate(owner, GetDeviceCaps(dc, PHYSICALWIDTH) * sx, GetDeviceCaps(dc, PHYSICALHEIGHT) * sy,
        GetDeviceCaps(dc, PHYSICALOFFSETX) * sx, GetDeviceCaps(dc, PHYSICALOFFSETY) * sy,
        target.width * sx, target.height * sy);
    if (pages <= 0) return -1;
    int first = 1, last = pages;
    if (dialog.Flags & PD_PAGENUMS) {
        first = dialog.nFromPage;
        if (dialog.nToPage < last) last = dialog.nToPage;
    }
    if (first < 1 || first > last) { SetLastError(ERROR_INVALID_PARAMETER); return -1; }

    Wide name(title);
    DOCINFOW doc = {};
    doc.cbSize = sizeof(doc);
    doc.lpszDocName = name.text;
    if (dialog.Flags & PD_PRINTTOFILE) doc.lpszOutput = L"FILE:";
    SetLastError(ERROR_SUCCESS);
    if (StartDocW(dc, &doc) <= 0) return GetLastError() == ERROR_CANCELLED ? 0 : -1;
    for (int page = first; ; ++page) {
        if (StartPage(dc) <= 0 || !draw(owner, &target, page) || EndPage(dc) <= 0) {
            DWORD code = GetLastError();
            AbortDoc(dc);
            SetLastError(code);
            return code == ERROR_CANCELLED ? 0 : -1;
        }
        if (page == last) break;
    }
    if (EndDoc(dc) <= 0) return GetLastError() == ERROR_CANCELLED ? 0 : -1;
    return 1;
}

int marki_print(void *window, void *owner, const char *title, int paper, int landscape, KitPaginate paginate,
                KitPrintPage draw, const char *output, char **error) {
    if (output) return printMetafiles(owner, paginate, draw, output, paper, landscape);
    if (!window || !((Kit *)window)->window) return -1;
    PRINTDLGW dialog = {};
    dialog.lStructSize = sizeof(dialog);
    dialog.hwndOwner = ((Kit *)window)->window;
    suggestPaper(dialog, paper, landscape);
    dialog.Flags = PD_RETURNDC | PD_NOSELECTION | PD_USEDEVMODECOPIESANDCOLLATE;
    dialog.nMinPage = dialog.nFromPage = 1;
    dialog.nMaxPage = dialog.nToPage = 65535;
    dialog.nCopies = 1;
    int status;
    DWORD code;
    if (!PrintDlgW(&dialog)) {
        code = CommDlgExtendedError();
        status = code ? -1 : 0;
    } else {
        status = dialog.hDC ? spoolPages(dialog, title, owner, paginate, draw) : -1;
        code = GetLastError();
    }
    if (status < 0) {
        wchar_t message[96];
        swprintf(message, 96, L"Windows printing failed (0x%08lx)", (unsigned long)code);
        *error = utf8(message);
    }
    if (dialog.hDC) DeleteDC(dialog.hDC);
    if (dialog.hDevMode) GlobalFree(dialog.hDevMode);
    if (dialog.hDevNames) GlobalFree(dialog.hDevNames);
    return status;
}
