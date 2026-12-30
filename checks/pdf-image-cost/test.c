/* Independent consumer of the installed PDFium API and one public MarkI header. */
#include <marki/pdf-image-cost.h>
#include <stdarg.h>
#include <stdio.h>
#include <stdlib.h>
#include <string.h>

#define CHECK(test) do { if (!(test)) { \
    fprintf(stderr, "check failed on line %d: %s\n", __LINE__, #test); exit(1); \
} } while (0)

static unsigned char file[65536];
static size_t used, offsets[14], jpeg_start, jpeg_size;

static void emit(const char *format, ...) {
    va_list args;
    va_start(args, format);
    int n = vsnprintf((char *)file + used, sizeof(file) - used, format, args);
    va_end(args);
    CHECK(n >= 0 && (size_t)n < sizeof(file) - used);
    used += (size_t)n;
}

static void object(int id) {
    offsets[id] = used;
    emit("%d 0 obj\n", id);
}

static void stream(int id, const char *fields, const char *body) {
    object(id);
    emit("<<%s /Length %lu>>\nstream\n%s\nendstream\nendobj\n",
         fields, (unsigned long)strlen(body), body);
}

/* A uniform 4000 x 1000 grayscale JPEG. Both one-bit Huffman codes are
   zero: DC difference 0, then end-of-block, for each of 500 x 125 blocks. */
static void jpeg(void) {
    unsigned char *p = file + used;
    const unsigned char prefix[] = { 0xff,0xd8, 0xff,0xdb,0,67,0 };
    const unsigned char frame[] = {
        0xff,0xc0,0,11,8, 3,232,15,160, 1,1,0x11,0,
        0xff,0xc4,0,38
    };
    const unsigned char scan[] = { 0xff,0xda,0,8,1,1,0,0,63,0 };
    memcpy(p, prefix, sizeof(prefix)); p += sizeof(prefix);
    memset(p, 1, 64); p += 64;
    memcpy(p, frame, sizeof(frame)); p += sizeof(frame);
    for (int t = 0; t < 2; ++t) {
        *p++ = (unsigned char)(t * 16);
        *p++ = 1;
        memset(p, 0, 16); p += 16;
    }
    memcpy(p, scan, sizeof(scan)); p += sizeof(scan);
    memset(p, 0, 15625); p += 15625;
    *p++ = 0xff;
    *p++ = 0xd9;
    used = (size_t)(p - file);
}

static void document(void) {
    emit("%%PDF-1.6\n");
    object(1);
    emit("<</Type/Catalog/Pages 2 0 R>>\nendobj\n");
    object(2);
    emit("<</Type/Pages/Count 4/Kids[3 0 R 4 0 R 5 0 R 6 0 R]/MediaBox[0 0 500 500]"
         "/Resources<</XObject<</Im 12 0 R/F 10 0 R>>>>>>\nendobj\n");
    for (int i = 0; i < 4; ++i) {
        object(3 + i);
        emit("<</Type/Page/Parent 2 0 R/Contents %d 0 R>>\nendobj\n", i == 3 ? 13 : 7 + i);
    }
    stream(7, "", "0 0 20 30 re f"); /* No image despite the inherited resource. */
    stream(8, "", "q 10 0 0 9 0 0 cm /Im Do /Im Do /Im Do /Im Do /Im Do "
                  "/Im Do /Im Do /Im Do /Im Do /Im Do Q");
    stream(9, "", "q 2 0 0 3 0 0 cm /F Do /F Do /Im Do Q");
    stream(10, "/Type/XObject/Subtype/Form/BBox[0 0 50 50]/Resources<</XObject<</G 11 0 R>>>>", "/G Do");
    stream(11, "/Type/XObject/Subtype/Form/BBox[0 0 50 50]/Resources<</XObject<</Im 12 0 R>>>>", "/Im Do");
    object(12);
    emit("<</Type/XObject/Subtype/Image/Width 4000/Height 1000/ColorSpace/DeviceGray"
         "/BitsPerComponent 8/Filter/DCTDecode/Length 00000>>\nstream\n");
    jpeg_start = used;
    jpeg();
    jpeg_size = used - jpeg_start;
    char length[6];
    CHECK(snprintf(length, sizeof(length), "%05lu", (unsigned long)jpeg_size) == 5);
    memcpy(file + jpeg_start - strlen("00000>>\nstream\n"), length, 5);
    emit("\nendstream\nendobj\n");
    stream(13, "", "q BI /W 3 /H 2 /BPC 8 /CS /G ID abcdef EI Q");
    unsigned long table = (unsigned long)used;
    emit("xref\n0 14\n0000000000 65535 f \n");
    for (int i = 1; i < 14; ++i) emit("%010lu 00000 n \n", (unsigned long)offsets[i]);
    emit("trailer\n<< /Size 14 /Root 1 0 R >>\nstartxref\n%lu\n%%%%EOF\n", table);
}

struct source {
    const unsigned char *data;
    size_t length;
    unsigned reads, tail_reads;
};

static int read_at(void *context, unsigned long at, unsigned char *out, unsigned long size) {
    struct source *src = context;
    CHECK(at < src->length && size <= src->length - at);
    ++src->reads;
    if (at + size == src->length) ++src->tail_reads;
    memcpy(out, src->data + at, size);
    return 1;
}

static void loaded_pages(void) {
    struct source pdf = { file, used, 0, 0 };
    FPDF_FILEACCESS access = { (unsigned long)used, read_at, &pdf };
    FPDF_DOCUMENT doc = FPDF_LoadCustomDocument(&access, NULL);
    CHECK(doc && FPDF_GetPageCount(doc) == 4 && FPDF_DocumentHasValidCrossReferenceTable(doc));
    const uint64_t expected[] = { 0, 160000000, 48000000, 24 };
    FPDF_PAGE pages[4];
    for (int i = 0; i < 4; ++i) {
        FPDF_PAGE page = FPDF_LoadPage(doc, i);
        CHECK(page);
        pages[i] = page;
        unsigned before = pdf.reads;
        uint64_t cost = marki_pdf_image_bytes(page, UINT64_MAX);
        CHECK(cost == expected[i]);
        CHECK(marki_pdf_image_bytes(page, cost) == cost);
        CHECK(marki_pdf_image_bytes(page, cost + 1) == cost);
        if (cost) CHECK(marki_pdf_image_bytes(page, cost - 1) == cost - 1);
        CHECK(marki_pdf_image_bytes(page, 0) == 0);
        CHECK(marki_pdf_image_bytes(page, UINT64_MAX) == cost);
        CHECK(pdf.reads == before);
        printf("page=%d bytes=%lu estimate-reads=%u\n", i, (unsigned long)cost, pdf.reads - before);
    }
    FPDF_PAGEOBJECT outer = FPDFPage_GetObject(pages[2], 0);
    CHECK(outer && FPDFPageObj_GetType(outer) == FPDF_PAGEOBJ_FORM);
    CHECK(FPDFPageObj_GetType(FPDFFormObj_GetObject(outer, 0)) == FPDF_PAGEOBJ_FORM);
    for (int i = 0; i < 4; ++i) FPDF_ClosePage(pages[i]);
    FPDF_CloseDocument(doc);
}

/* Loading a PDF page can already buffer its streams. Supply a second
   image through the non-inline JPEG API to observe lazy data access. */
static void lazy_jpeg(void) {
    struct source src = { file + jpeg_start, jpeg_size, 0, 0 };
    FPDF_FILEACCESS access = { (unsigned long)jpeg_size, read_at, &src };
    FPDF_DOCUMENT doc = FPDF_CreateNewDocument();
    CHECK(doc);
    FPDF_PAGE page = FPDFPage_New(doc, 0, 500, 500);
    FPDF_PAGEOBJECT image = FPDFPageObj_NewImageObj(doc);
    CHECK(page && image && FPDFImageObj_LoadJpegFile(NULL, 0, image, &access));
    FPDFPage_InsertObject(page, image);
    CHECK(src.reads && !src.tail_reads);
    unsigned before = src.reads;
    CHECK(marki_pdf_image_bytes(page, UINT64_MAX) == 16000000);
    CHECK(src.reads == before && !src.tail_reads);

    /* This PDFium build fetches the whole stream even for a raw length
       query. Only the control may request data beyond the JPEG header. */
    CHECK(FPDFImageObj_GetImageDataRaw(image, NULL, 0) == jpeg_size);
    CHECK(src.tail_reads && src.reads > before);
    printf("lazy JPEG: initial reads=%u estimate-reads=0 raw control reads=%u\n",
           before, src.reads - before);
    FPDF_ClosePage(page);
    FPDF_CloseDocument(doc);
}

int main(void) {
    document();
    FPDF_InitLibrary();
    loaded_pages();
    lazy_jpeg();
    FPDF_DestroyLibrary();
    return 0;
}
