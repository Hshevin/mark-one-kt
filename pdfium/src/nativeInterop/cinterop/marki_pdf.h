#ifndef MARKI_PDF_H
#define MARKI_PDF_H

/* Only the explicitly loaded variant owns a library reference and its global state. */
typedef struct MarkiPdf MarkiPdf;
MarkiPdf *marki_pdf_load(const char *absolute_path);
MarkiPdf *marki_pdf_attach(void *module);
void marki_pdf_release(MarkiPdf *api);

void *marki_pdf_open(MarkiPdf *api, const char *file, const char *password);
int marki_pdf_error(MarkiPdf *api);
int marki_pdf_count(MarkiPdf *api, void *doc);
void marki_pdf_close(MarkiPdf *api, void *doc);
void *marki_pdf_page(MarkiPdf *api, void *doc, int index);
void marki_pdf_close_page(MarkiPdf *api, void *page);
float marki_pdf_width(MarkiPdf *api, void *page);
float marki_pdf_height(MarkiPdf *api, void *page);

int marki_pdf_paint(MarkiPdf *api, void *page, void *base, int stride, int w, int h,
                    int x, int y, int page_w, int page_h, int rotation, int flags);
#endif
