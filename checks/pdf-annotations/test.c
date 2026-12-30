/* Build a standalone C consumer with synthesized PDFs. Optional PDFium
   comparisons load every page only AFTER the isolated index run. */
#include <marki/pdf-annotations.h>
#include <stdarg.h>
#include <stdio.h>
#ifdef MARKI_CHECK_PDFIUM
#include <fpdfview.h>
#include <fpdf_annot.h>
#endif

#define CHECK(test) do { if (!(test)) { \
    fprintf(stderr, "check failed on line %d: %s\n", __LINE__, #test); exit(1); \
} } while (0)

enum { PAGES = 226, OBJECTS = 1156, IMAGE_BYTES = 16384 };
static char data[5 * 1024 * 1024];
static size_t length, position[OBJECTS], image[PAGES], table, bytes;
static int generation[OBJECTS], calls, fail_on, checks, compared;
static unsigned char pages[PAGES + 1];

static void emit(const char *format, ...) {
    va_list args;
    va_start(args, format);
    int n = vsnprintf(data + length, sizeof(data) - length, format, args);
    va_end(args);
    CHECK(n >= 0 && (size_t)n < sizeof(data) - length);
    length += (size_t)n;
}

static void begin(void) {
    memset(position, 0, sizeof(position));
    memset(generation, 0, sizeof(generation));
    memset(image, 0, sizeof(image));
    length = 0;
    emit("%%PDF-1.6\r\n%%\342\343\317\323\r\n");
}

static void object(int id, int gen, const char *body) {
    position[id] = length;
    generation[id] = gen;
    emit("%d %d obj\r\n%s\r\nendobj\r\n", id, gen, body);
}

static void finish(int size, const char *trailer, const char *eol) {
    table = length;
    emit("xref\r\n");
    for (int first = 0; first < size;) {
        if (first && !position[first]) { ++first; continue; }
        int end = first + 1;
        while (end < size && position[end]) ++end;
        emit("%d %d\r\n", first, end - first);
        for (int i = first; i < end; ++i) {
            if (!i) emit("0000000000 65535 f%s", eol);
            else emit("%010lu %05d n%s", (unsigned long)position[i], generation[i], eol);
        }
        first = end;
    }
    emit("trailer\r\n<< /Size %d /Root 1 0 R %s >>\r\nstartxref\r\n%lu\r\n%%%%EOF\r\n",
         size, trailer, (unsigned long)table);
}

static int read_at(void *ctx, uint64_t at, unsigned char *out, size_t n) {
    CHECK(ctx == data && n > 0 && at < length && n <= length - at);
    ++calls;
    if (calls == fail_on) return 0;
    bytes += n;
    for (int i = 0; i < PAGES && image[i]; ++i) {
        /* Permit a block of read-ahead at the boundary, never bulk image reads. */
        CHECK(at + n <= image[i] + 1024 || at >= image[i] + IMAGE_BYTES);
    }
    memcpy(out, data + at, n);
    return 1;
}

static int probe(int count) {
    ++checks;
    calls = 0;
    bytes = 0;
    memset(pages, 0x55, sizeof(pages));
    int ok = marki_pdf_annotation_pages(data, length, read_at, count, pages);
    CHECK(pages[count] == 0x55);
    if (!ok) for (int i = 0; i < count; ++i) CHECK(pages[i] != 0);
    return ok;
}

#ifdef MARKI_CHECK_PDFIUM
static void compare(int count, int marked) {
    FPDF_DOCUMENT doc = FPDF_LoadMemDocument64(data, length, NULL);
    CHECK(doc && FPDF_DocumentHasValidCrossReferenceTable(doc));
    CHECK(FPDF_GetPageCount(doc) == count);
    int found = 0;
    for (int i = 0; i < count; ++i) {
        FPDF_PAGE page = FPDF_LoadPage(doc, i);
        CHECK(page);
        int n = FPDFPage_GetAnnotCount(page);
        CHECK(n >= 0 && (!n || pages[i]));
        if (n) ++found;
        ++compared;
        FPDF_ClosePage(page);
    }
    CHECK(found == marked);
    FPDF_CloseDocument(doc);
}
#else
static void compare(int count, int marked) { (void)count; (void)marked; }
#endif

static void scan_book(void) {
    begin();
    object(1, 0, "<</Type/Catalog/Pages 3 0 R/Outlines 5 0 R>>");
    position[3] = length;
    emit("3 0 obj\r\n<</Type/Pages/Count %d/Kids[", PAGES);
    for (int i = 0; i < PAGES; ++i) emit(" %d 0 R", 480 + i * 3);
    emit(" ]>>\r\nendobj\r\n");
    object(5, 0, "<</Type/Outlines/First 7 0 R/Last 8 0 R/Count 2>>");
    object(7, 0, "<</Title(one)/Parent 5 0 R/Next 8 0 R>>");
    object(8, 0, "<</Title(two)/Parent 5 0 R/Prev 7 0 R>>");
    for (int i = 12; i < 32; ++i) object(i, 0, "(unused)");
    for (int i = 0; i < PAGES; ++i) {
        int id = 480 + i * 3;
        const char *ops = "q 128 0 0 128 0 0 cm /Im0 Do Q";
        position[id - 2] = length;
        emit("%d 0 obj\r\n<</Length %d>>stream\r\n%s\r\nendstream\r\nendobj\r\n",
             id - 2, (int)strlen(ops), ops);
        position[id - 1] = length;
        emit("%d 0 obj\r\n<</Type/XObject/Subtype/Image/Width 128/Height 128"
             "/ColorSpace/DeviceGray/BitsPerComponent 8/Length %d>>stream\r\n", id - 1, IMAGE_BYTES);
        image[i] = length;
        CHECK(length + IMAGE_BYTES < sizeof(data));
        memset(data + length, 180, IMAGE_BYTES);
        length += IMAGE_BYTES;
        emit("\r\nendstream\r\nendobj\r\n");
        position[id] = length;
        emit("%d 0 obj\r\n<</Type/Page/Parent 3 0 R/MediaBox[0 0 128 128]"
             "/Contents %d 0 R/Resources<</XObject<</Im0 %d 0 R>>>>%s>>\r\nendobj\r\n",
             id, id - 2, id - 1, (i == 0 || i == PAGES - 1) ? "/Annots[]" : "");
    }
    finish(OBJECTS, "/ID[<1234><4321>]", "\r\n");
    CHECK(probe(PAGES));
    for (int i = 0; i < PAGES; ++i) CHECK(pages[i] == 0);
    CHECK(bytes < length / 10);
    printf("scan pages=%d candidates=0 bytes=%lu/%lu reads=%d\n",
           PAGES, (unsigned long)bytes, (unsigned long)length, calls);
    compare(PAGES, 0);

    const int failures[] = { 1, 2, calls / 2, calls };
    for (size_t i = 0; i < sizeof(failures) / sizeof(failures[0]); ++i) {
        fail_on = failures[i];
        CHECK(!probe(PAGES));
    }
    fail_on = 0;
}

static void sample(const char *extra, const char *trailer, int padding) {
    begin();
    object(1, 0, "<</Type/Catalog/Pages 2 0 R/ViewerPreferences<</Prev 9>>>>");
    object(2, 0, "<</Type/Pages/Kids[5 0 R 3 0 R]/Count 3/MediaBox[0 0 72 72]>>");
    object(3, 0, "<</Type/Page/Parent 2 0 R/Annots 6 0 R>>");
    object(4, 0, "<</Type/Page/Parent 5 0 R/Ann#6Fts[7 0 R]>>");
    object(5, 0, "<</Type/Pages/Parent 2 0 R/Kids[8 2 R 4 0 R]/Count 2>>");
    object(6, 0, "[7 0 R]");
    object(7, 0, "<</Type/Annot/Subtype/Text/Rect[0 0 8 8]>>");
    position[8] = length;
    generation[8] = 2;
    emit("8 2 obj\n<< /Type /Page /Parent 5 0 R /Other << /Annots[7 0 R] >>\n"
         "%% /Annots [7 0 R]\n/Note (a \\(b\\) (nested) /Annots [7 0 R] >>%*s)\n"
         "/Values [true false null +0 -.2 4.0 <FFf> /Name] %s >>\nendobj\n", padding, "", extra);
    finish(9, trailer, " \n");
}

static void replace(const char *from, const char *to) {
    char *p = strstr(data, from);
    CHECK(p && strlen(from) == strlen(to));
    memcpy(p, to, strlen(from));
}

int main(void) {
#ifdef MARKI_CHECK_PDFIUM
    FPDF_InitLibrary();
#endif
    scan_book();
    const int pads[] = { 0, 450, 1150, 9010 };
    for (size_t i = 0; i < sizeof(pads) / sizeof(pads[0]); ++i) {
        sample("/Annots [ % empty\n ]", "", pads[i]);
        if (pads[i] == 450) CHECK(length > 1024 && length < 2048);
        CHECK(probe(3) && !pages[0] && pages[1] && pages[2]);
        compare(3, 2);
    }
    sample("/Annots [7 0 R]", "", 0);
    CHECK(probe(3) && pages[0] && pages[1] && pages[2]);
    compare(3, 3);
    sample("", "", 0);
    replace("[7 0 R]\r\nendobj", "[     ]\r\nendobj");
    CHECK(probe(3) && !pages[0] && pages[1] && pages[2]); /* indirect empty: still inspect */
    compare(3, 1);

    const char *trailers[] = { "/Prev 123", "/XRefStm 10", "/Encry#70t 9 0 R", "/Root 8 2 R" };
    for (size_t i = 0; i < sizeof(trailers) / sizeof(trailers[0]); ++i) {
        sample("", trailers[i], 0);
        CHECK(!probe(3));
    }
    const char *extras[] = {
        "/Annots[] /Ann#6fts[7 0 R]", "/Annots[", "/Ann#zzts[]", "/Other (oops",
        "/Type /Page", "/Bad << /Foo", "/Bad <0G>", "/Annots 7",
        "/Deep [[[[[[[[[[[[[[[[[[[[[[[[[[[[[[[[[[0]]]]]]]]]]]]]]]]]]]]]]]]]]]]]]]]]]"
    };
    for (size_t i = 0; i < sizeof(extras) / sizeof(extras[0]); ++i) {
        sample(extras[i], "", 0);
        CHECK(!probe(3));
    }
    const char *bad[][2] = {
        { "8 2 R", "8 0 R" }, { "8 2 obj", "1 2 obj" }, { "/Count 2", "/Count 1" },
        { "8 2 R", "4 0 R" }, { "5 0 R 3 0 R", "2 0 R 3 0 R" },
        { "/Parent 2 0 R", "/Parent 5 0 R" }, { "/Size 9", "/Size 4" },
        { "xref\r\n", "1 0 ob" }, { "65535 f", "65535 n" }, { "%%EOF", "%%BAD" },
        { "%PDF-1.6", "%PDF-2.3" }, { "00002 n", "00001 n" }
    };
    for (size_t i = 0; i < sizeof(bad) / sizeof(bad[0]); ++i) {
        sample("", "", 0);
        replace(bad[i][0], bad[i][1]);
        CHECK(!probe(3));
    }
    sample("", "", 0);
    CHECK(!probe(2) && !probe(4));
    emit("9 0 obj\n<</Type/XRef/Size 10/W[1 2 1]>>\nstream\nendstream\nendobj\n"
         "startxref\n%lu\n%%%%EOF\n", (unsigned long)length);
    CHECK(!probe(3));
    CHECK(!marki_pdf_annotation_pages(data, length, read_at, -1, pages));
    CHECK(!marki_pdf_annotation_pages(data, length, NULL, 3, pages));
    CHECK(!marki_pdf_annotation_pages(data, length, read_at, 3, NULL));
    CHECK(!marki_pdf_annotation_pages(data, UINT64_MAX, read_at, 3, pages));
#ifdef MARKI_CHECK_PDFIUM
    FPDF_DestroyLibrary();
#endif
    printf("ok probes=%d PDFium-pages=%d\n", checks, compared);
    return 0;
}
