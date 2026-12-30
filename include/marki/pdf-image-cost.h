#ifndef MARKI_PDF_IMAGE_COST_H
#define MARKI_PDF_IMAGE_COST_H

#include <stddef.h>
#include <stdint.h>
#include <fpdf_edit.h>

/* Charge all descendants to the same two budgets. Reserve a container's
   children up front so that many small forms cannot bypass the work limit. */
static int marki_pdf_charge_images(FPDF_PAGE page, FPDF_PAGEOBJECT form,
                                   unsigned depth_left, int *objects_left,
                                   uint64_t *bytes_left) {
    int n = form ? FPDFFormObj_CountObjects(form) : FPDFPage_CountObjects(page);
    if (n < 0 || n > *objects_left) return 0;
    *objects_left -= n;
    for (int i = 0; i < n; ++i) {
        FPDF_PAGEOBJECT item = form ? FPDFFormObj_GetObject(form, (unsigned long)i)
                                    : FPDFPage_GetObject(page, i);
        if (!item) return 0;
        switch (FPDFPageObj_GetType(item)) {
            case FPDF_PAGEOBJ_IMAGE: {
                unsigned int width = 0, height = 0;
                /* PDFium exposes signed image dimensions through unsigned
                   outputs. Reject zero or a converted negative dimension. */
                if (!FPDFImageObj_GetImagePixelSize(item, &width, &height) ||
                    !width || !height || width > INT32_MAX || height > INT32_MAX) return 0;
                uint64_t pixels = (uint64_t)width * height;
                if (pixels > *bytes_left / 4) return 0;
                *bytes_left -= pixels * 4;
                if (!*bytes_left) return 0;
                break;
            }
            case FPDF_PAGEOBJ_FORM:
                if (!depth_left || !marki_pdf_charge_images(page, item, depth_left - 1,
                                                            objects_left, bytes_left)) return 0;
                break;
            case FPDF_PAGEOBJ_TEXT:
            case FPDF_PAGEOBJ_PATH:
            case FPDF_PAGEOBJ_SHADING:
                break;
            default:
                return 0;
        }
    }
    return 1;
}

/* Estimate the decoded image cost of an already loaded page on its owner's
   PDFium queue. Each image occurrence costs width * height * 4 bytes, even
   for shared resources. No decoding, rendering or ownership transfer.
   A known image-free page costs zero. The limit also represents unknown
   cost, including failed queries, >4096 objects or >16 nested forms. */
static inline uint64_t marki_pdf_image_bytes(FPDF_PAGE page, uint64_t limit) {
    int objects_left = 4096;
    uint64_t bytes_left = limit;
    if (!page || !limit || !marki_pdf_charge_images(page, NULL, 16, &objects_left, &bytes_left))
        return limit;
    return limit - bytes_left;
}

#endif
